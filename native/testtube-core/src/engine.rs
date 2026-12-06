//! A QuickJS engine that keeps YouTube's deobfuscation functions compiled between calls.
//!
//! Rhino (what the extractor used before) started a fresh context and re-parsed the whole
//! function source on every call, in interpreted mode: one full parse per stream URL, dozens per
//! video. Here each distinct source is evaluated once into its own context and the function is
//! kept, so a call is just the call. Big sources are also kept compiled on disk (see
//! [`bytecode`](crate::bytecode)), so the next app start skips parsing them.

use std::ffi::CString;
use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Instant;

use rquickjs::convert::Coerced;
use rquickjs::function::Rest;
use rquickjs::{CatchResultExt, CaughtError, Context, Ctx, Function, Runtime, Value, qjs};

use crate::bytecode;

/// Sources kept compiled. YouTube has one sig and one n source per player version (the n one is
/// the whole player, a few MB, ~20-40 MB once evaluated); two spare slots cover a player change
/// mid-session.
pub const MAX_SOURCES: usize = 4;
/// Room for two evaluated players at once; stops a runaway script.
const MEMORY_LIMIT: usize = 256 * 1024 * 1024;
/// Below the 1 MB of Android's worker threads, so QuickJS throws before the thread overflows.
const STACK_LIMIT: usize = 512 * 1024;
/// A call that takes longer than this is stuck (the real ones take microseconds).
const CALL_TIMEOUT_MS: u64 = 3_000;
/// Parsing and running a whole player file: a few hundred ms on a slow phone, so this only stops
/// a stuck one, without failing a slow but healthy load over to Rhino.
const LOAD_TIMEOUT_MS: u64 = 20_000;
/// [`Engine::run_isolated`]: yt-dlp's solver parsing a whole player in JavaScript takes seconds
/// on a desktop and several times that on a slow phone; this only stops a stuck one.
const ISOLATED_TIMEOUT_MS: u64 = 180_000;
/// The solver's parser recurses deeply; its own runtime gets more room than the shared one. The
/// Java thread that calls it asks for a bigger stack to match.
const ISOLATED_STACK_LIMIT: usize = 2 * 1024 * 1024;

#[derive(Debug)]
pub struct JsError(pub String);

impl std::fmt::Display for JsError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for JsError {}

pub type JsResult<T> = Result<T, JsError>;

struct Source {
    id: u64,
    code: Box<str>,
    context: Context,
}

pub struct Engine {
    runtime: Runtime,
    /// Most recently used last.
    sources: Vec<Source>,
    /// Deadline of the call in progress, in ms since `epoch`; 0 when idle.
    deadline: Arc<AtomicU64>,
    epoch: Instant,
    next_id: u64,
}

impl Engine {
    pub fn new() -> JsResult<Self> {
        Self::with_stack_limit(STACK_LIMIT)
    }

    fn with_stack_limit(stack_limit: usize) -> JsResult<Self> {
        let runtime = Runtime::new().map_err(err)?;
        runtime.set_memory_limit(MEMORY_LIMIT);
        runtime.set_max_stack_size(stack_limit);
        let deadline = Arc::new(AtomicU64::new(0));
        let epoch = Instant::now();
        let watched = deadline.clone();
        runtime.set_interrupt_handler(Some(Box::new(move || {
            let until = watched.load(Ordering::Relaxed);
            until != 0 && epoch.elapsed().as_millis() as u64 > until
        })));
        Ok(Self { runtime, sources: Vec::with_capacity(MAX_SOURCES), deadline, epoch, next_id: 1 })
    }

    /// Evaluates `code` (if it isn't loaded yet), so a later [`run`](Self::run) only calls.
    /// Fails on a syntax error or an exception at the top level, like Rhino's compile check.
    /// Returns a handle for [`call`](Self::call); the same code gets the same handle while it
    /// stays loaded.
    pub fn load(&mut self, code: &str) -> JsResult<u64> {
        let index = self.source_index(code)?;
        Ok(self.sources[index].id)
    }

    /// Calls a function of code loaded with [`load`](Self::load). `Ok(None)` if that code has
    /// been dropped since (more than [`MAX_SOURCES`] others loaded after it): load it again.
    pub fn call(&mut self, handle: u64, function_name: &str, args: &[String]) -> JsResult<Option<String>> {
        let Some(index) = self.sources.iter().rposition(|s| s.id == handle) else {
            return Ok(None);
        };
        self.touch(index);
        let index = self.sources.len() - 1;
        self.arm(CALL_TIMEOUT_MS);
        let result = Self::call_in(&self.sources[index], function_name, args);
        self.disarm();
        result.map(Some)
    }

    /// Syntax check without running anything or keeping the code (Rhino's compile check).
    pub fn check(&mut self, code: &str) -> JsResult<()> {
        // `Function(code)` parses code as a function body and doesn't run it
        let context = Context::full(&self.runtime).map_err(err)?;
        self.arm(LOAD_TIMEOUT_MS);
        let checked = context.with(|ctx| {
            let constructor: Function = ctx.globals().get("Function").map_err(err)?;
            constructor.call::<_, rquickjs::Value>((code,)).catch(&ctx).map(|_| ()).map_err(err)
        });
        self.disarm();
        checked
    }

    /// Calls `function_name` defined by `code` with string `args`; the result is turned into a
    /// string the way JavaScript's `String(x)` does (Rhino's `toString()` did the same).
    pub fn run(&mut self, code: &str, function_name: &str, args: &[String]) -> JsResult<String> {
        let index = self.source_index(code)?;
        self.arm(CALL_TIMEOUT_MS);
        let result = Self::call_in(&self.sources[index], function_name, args);
        self.disarm();
        result
    }

    /// A one-off run too slow for the shared engine (yt-dlp's solver parsing a whole player): its
    /// own runtime, dropped right after, so it neither waits for nor blocks the shared one and
    /// its memory is freed at once. Big code is still kept compiled on disk like any other.
    pub fn run_isolated(code: &str, function_name: &str, args: &[String]) -> JsResult<String> {
        let mut engine = Self::with_stack_limit(ISOLATED_STACK_LIMIT)?;
        let index = engine.source_index(code)?;
        engine.arm(ISOLATED_TIMEOUT_MS);
        let result = Self::call_in(&engine.sources[index], function_name, args);
        engine.disarm();
        result
    }

    /// Number of sources currently compiled (for tests).
    pub fn loaded(&self) -> usize {
        self.sources.len()
    }

    pub fn clear(&mut self) {
        self.sources.clear();
        self.runtime.run_gc();
    }

    fn call_in(source: &Source, function_name: &str, args: &[String]) -> JsResult<String> {
        source.context.with(|ctx| {
            // a property lookup on the global object: far below a microsecond
            let function: Function =
                ctx.globals().get(function_name).map_err(|_| JsError(format!("{function_name} is not a function")))?;
            let args: Vec<&str> = args.iter().map(String::as_str).collect();
            let value: Coerced<String> = function.call((Rest(args),)).catch(&ctx).map_err(err)?;
            Ok(value.0)
        })
    }

    fn source_index(&mut self, code: &str) -> JsResult<usize> {
        // newest first: the n code is several MB, but a memcmp of that is ~0.1 ms, and Java only
        // sends it again after the engine dropped it
        if let Some(found) = self.sources.iter().rposition(|s| s.code.len() == code.len() && &*s.code == code) {
            self.touch(found);
            return Ok(self.sources.len() - 1);
        }
        let context = self.evaluate(code)?;
        if self.sources.len() == MAX_SOURCES {
            self.sources.remove(0);
        }
        let id = self.next_id;
        self.next_id += 1;
        self.sources.push(Source { id, code: code.into(), context });
        Ok(self.sources.len() - 1)
    }

    /// A new context with `code` run in it: from the bytecode saved last time if there is a good
    /// copy, otherwise parsed, and then saved for next time if it's big.
    fn evaluate(&self, code: &str) -> JsResult<Context> {
        let key = (code.len() >= bytecode::MIN_SOURCE_LEN).then(|| bytecode::key(code));
        if let Some(key) = &key
            && let Some(compiled) = bytecode::read(key)
        {
            let context = Context::full(&self.runtime).map_err(err)?;
            self.arm(LOAD_TIMEOUT_MS);
            let ran = context.with(|ctx| run_bytecode(&ctx, &compiled));
            self.disarm();
            if ran.is_ok() {
                return Ok(context);
            }
            // a context that failed half way may hold half the globals: start over from source
            bytecode::remove(key);
        }
        let context = Context::full(&self.runtime).map_err(err)?;
        self.arm(LOAD_TIMEOUT_MS);
        let ran = context.with(|ctx| compile_and_run(&ctx, code, key.is_some()));
        self.disarm();
        if let (Some(key), Some(compiled)) = (key, ran?) {
            bytecode::write(&key, &compiled);
        }
        Ok(context)
    }

    /// Moves a source to the back: most recently used.
    fn touch(&mut self, index: usize) {
        if index + 1 != self.sources.len() {
            let source = self.sources.remove(index);
            self.sources.push(source);
        }
    }

    fn arm(&self, timeout_ms: u64) {
        let until = self.epoch.elapsed().as_millis() as u64 + timeout_ms;
        self.deadline.store(until.max(1), Ordering::Relaxed);
    }

    fn disarm(&self) {
        self.deadline.store(0, Ordering::Relaxed);
    }
}

impl Drop for Engine {
    fn drop(&mut self) {
        // contexts go before the runtime
        self.sources.clear();
    }
}

/// Flags of `Ctx::eval` (global, strict), so code behaves the same compiled or not.
const EVAL_FLAGS: u32 = qjs::JS_EVAL_TYPE_GLOBAL | qjs::JS_EVAL_FLAG_STRICT;

/// The pending exception as an error, worded like rquickjs words it.
fn exception(ctx: &Ctx) -> JsError {
    err(CaughtError::from_error(ctx, rquickjs::Error::Exception))
}

/// Compiles `code` as a global script and runs it, like `Ctx::eval`. With `keep`, also returns
/// the compiled bytecode (`None` if QuickJS couldn't write it, which only costs the disk copy).
fn compile_and_run(ctx: &Ctx, code: &str, keep: bool) -> JsResult<Option<Vec<u8>>> {
    let source = CString::new(code).map_err(err)?;
    let raw = ctx.as_raw().as_ptr();
    // SAFETY: `raw` is this context's live pointer; JS_Eval reads `code.len()` bytes plus the NUL
    // CString adds. Every returned value is owned and either handed on (JS_EvalFunction takes
    // the function) or wrapped in a `Value`, which frees it.
    unsafe {
        qjs::JS_UpdateStackTop(qjs::JS_GetRuntime(raw));
        let function = qjs::JS_Eval(
            raw,
            source.as_ptr(),
            code.len() as _,
            c"eval_script".as_ptr(),
            (EVAL_FLAGS | qjs::JS_EVAL_FLAG_COMPILE_ONLY) as i32,
        );
        if qjs::JS_IsException(function) {
            return Err(exception(ctx));
        }
        let compiled = if keep { write_object(ctx, function) } else { None };
        let result = qjs::JS_EvalFunction(raw, function);
        if qjs::JS_IsException(result) {
            return Err(exception(ctx));
        }
        drop(Value::from_raw(ctx.clone(), result));
        Ok(compiled)
    }
}

/// QuickJS bytecode of a compiled function; `None` (and no pending exception) if it can't.
///
/// # Safety
/// `function` must be a live value of `ctx`; it's only read.
unsafe fn write_object(ctx: &Ctx, function: qjs::JSValue) -> Option<Vec<u8>> {
    let raw = ctx.as_raw().as_ptr();
    let mut len: qjs::size_t = 0;
    // SAFETY: per this function's contract; the buffer QuickJS returns is copied, then freed
    unsafe {
        let buffer = qjs::JS_WriteObject(raw, &raw mut len, function, qjs::JS_WRITE_OBJ_BYTECODE as i32);
        if buffer.is_null() {
            drop(ctx.catch());
            return None;
        }
        let bytes = std::slice::from_raw_parts(buffer, len as usize).to_vec();
        qjs::js_free(raw, buffer.cast());
        Some(bytes)
    }
}

/// Runs bytecode from [`compile_and_run`], like running the source again.
fn run_bytecode(ctx: &Ctx, compiled: &[u8]) -> JsResult<()> {
    let raw = ctx.as_raw().as_ptr();
    // SAFETY: `compiled` passed bytecode's checksum and build check, so it's exactly what this
    // library's QuickJS wrote; JS_ReadObject copies it. Values are owned as in compile_and_run.
    unsafe {
        qjs::JS_UpdateStackTop(qjs::JS_GetRuntime(raw));
        let function =
            qjs::JS_ReadObject(raw, compiled.as_ptr(), compiled.len() as _, qjs::JS_READ_OBJ_BYTECODE as i32);
        if qjs::JS_IsException(function) {
            return Err(exception(ctx));
        }
        let result = qjs::JS_EvalFunction(raw, function);
        if qjs::JS_IsException(result) {
            return Err(exception(ctx));
        }
        drop(Value::from_raw(ctx.clone(), result));
    }
    Ok(())
}

fn err(e: impl std::fmt::Display) -> JsError {
    JsError(e.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn isolated_run_returns_the_result() {
        let out = Engine::run_isolated("function f(a, b) { return a + '-' + b; }", "f", &["x".into(), "y".into()]);
        assert_eq!(out.unwrap(), "x-y");
    }

    #[test]
    fn isolated_run_reports_exceptions() {
        let out = Engine::run_isolated("function f() { throw new Error('nope'); }", "f", &[]);
        assert!(out.unwrap_err().0.contains("nope"));
    }

    #[test]
    fn isolated_run_leaves_the_shared_engine_alone() {
        let mut shared = Engine::new().unwrap();
        shared.load("function g() { return 'shared'; }").unwrap();
        Engine::run_isolated("function f() { return 1; }", "f", &[]).unwrap();
        assert_eq!(shared.loaded(), 1);
        assert_eq!(shared.run("function g() { return 'shared'; }", "g", &[]).unwrap(), "shared");
    }

    #[test]
    fn isolated_run_allows_deep_recursion() {
        // deeper than the shared engine's stack allows, like the solver's parser on a big player;
        // on a thread with room to spare, as Java gives it
        let code = "function d(n) { return n === 0 ? 0 : 1 + d(n - 1); } function f(n) { return d(+n); }";
        let (depth, isolated) = std::thread::Builder::new()
            .stack_size(16 * 1024 * 1024)
            .spawn(move || {
                let mut shared = Engine::new().unwrap();
                // the first depth the shared engine refuses (frame sizes differ by build)
                let mut depth = 250;
                while depth < 1_000_000 && shared.run(code, "f", &[depth.to_string()]).is_ok() {
                    depth *= 2;
                }
                (depth, Engine::run_isolated(code, "f", &[depth.to_string()]))
            })
            .unwrap()
            .join()
            .unwrap();
        assert_eq!(isolated.unwrap(), depth.to_string());
    }
}

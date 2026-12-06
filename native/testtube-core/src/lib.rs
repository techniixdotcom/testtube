//! TestTube's native core: runs YouTube's signature and n-parameter functions in QuickJS
//! instead of Rhino, and finds regex matches in big texts (the player file, HTML pages) for
//! the extractor (see `regex_scan`). Loaded by `org.schabi.newpipe.extractor.utils.NativeJavaScript`,
//! which falls back to Rhino if this library is missing or fails.

pub mod bytecode;
pub mod engine;
pub mod regex_scan;

use std::sync::{Mutex, MutexGuard, OnceLock};

use jni::errors::ThrowRuntimeExAndDefault;
use jni::objects::{JClass, JObjectArray, JString};
use jni::sys::{jint, jlong};
use jni::{Env, EnvUnowned};

pub use engine::{Engine, JsError, JsResult};

static ENGINE: OnceLock<Mutex<Option<Engine>>> = OnceLock::new();
/// Separate from the engine so a regex search never waits for JavaScript and the other way round.
static SCANNER: OnceLock<Mutex<regex_scan::Scanner>> = OnceLock::new();

fn scanner() -> MutexGuard<'static, regex_scan::Scanner> {
    let lock = SCANNER.get_or_init(|| Mutex::new(regex_scan::Scanner::new()));
    match lock.lock() {
        Ok(guard) => guard,
        Err(poisoned) => {
            let mut guard = poisoned.into_inner();
            guard.clear();
            lock.clear_poison();
            guard
        }
    }
}

/// The shared engine. QuickJS is single-threaded; the extractor's callers are already
/// `synchronized`, the lock just makes that a guarantee.
fn engine() -> JsResult<MutexGuard<'static, Option<Engine>>> {
    let lock = ENGINE.get_or_init(|| Mutex::new(None));
    // a panic mid-call leaves the engine in an unknown state: start a new one
    let mut guard = match lock.lock() {
        Ok(guard) => guard,
        Err(poisoned) => {
            let mut guard = poisoned.into_inner();
            *guard = None;
            lock.clear_poison();
            guard
        }
    };
    if guard.is_none() {
        *guard = Some(Engine::new()?);
    }
    Ok(guard)
}

pub fn load(code: &str) -> JsResult<u64> {
    engine()?.as_mut().expect("engine").load(code)
}

pub fn call(handle: u64, function_name: &str, args: &[String]) -> JsResult<Option<String>> {
    engine()?.as_mut().expect("engine").call(handle, function_name, args)
}

pub fn check(code: &str) -> JsResult<()> {
    engine()?.as_mut().expect("engine").check(code)
}

pub fn run(code: &str, function_name: &str, args: &[String]) -> JsResult<String> {
    engine()?.as_mut().expect("engine").run(code, function_name, args)
}

/// See [`Engine::run_isolated`]; doesn't touch the shared engine or its lock.
pub fn run_isolated(code: &str, function_name: &str, args: &[String]) -> JsResult<String> {
    Engine::run_isolated(code, function_name, args)
}

/// Where compiled player code is kept between app starts (see [`bytecode`]); `None` turns it off.
pub fn set_cache_dir(dir: Option<std::path::PathBuf>) {
    bytecode::set_dir(dir);
}

pub fn clear() {
    let Ok(mut guard) = engine() else { return };
    if let Some(engine) = guard.as_mut() {
        engine.clear();
    }
}

// ---- JNI ------------------------------------------------------------------------------------
//
// Every entry point goes through `EnvUnowned::with_env`, which catches panics, and resolves
// errors and panics into a RuntimeException for Java (which then falls back to Rhino).

/// An error for Java: a JavaScript one, or a JNI one.
#[derive(Debug)]
struct CoreError(String);

impl std::fmt::Display for CoreError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for CoreError {}

impl From<jni::errors::Error> for CoreError {
    fn from(e: jni::errors::Error) -> Self {
        CoreError(e.to_string())
    }
}

impl From<JsError> for CoreError {
    fn from(e: JsError) -> Self {
        CoreError(e.0)
    }
}

type CoreResult<T> = Result<T, CoreError>;

fn string(env: &Env, value: &JString) -> CoreResult<String> {
    Ok(value.mutf8_chars(env)?.into())
}

fn string_array(env: &mut Env, array: &JObjectArray<JString>) -> CoreResult<Vec<String>> {
    let count = array.len(env)?;
    let mut values = Vec::with_capacity(count);
    for i in 0..count {
        let item = array.get_element(env, i)?;
        // Rhino passed a Java null as JavaScript null; String(null) is "null" either way
        let value = if item.is_null() { "null".to_string() } else { string(env, &item)? };
        env.delete_local_ref(item);
        values.push(value);
    }
    Ok(values)
}

/// `static native long nativeLoad(String code)`: evaluates code once and returns its handle.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_schabi_newpipe_extractor_utils_NativeJavaScript_nativeLoad<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    code: JString<'caller>,
) -> jlong {
    unowned_env
        .with_env(|env| -> CoreResult<jlong> {
            let code = string(env, &code)?;
            Ok(load(&code)? as jlong)
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `static native String nativeCall(long handle, String functionName, String[] args)`:
/// the result, or null if the handle's code was dropped (load it again).
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_schabi_newpipe_extractor_utils_NativeJavaScript_nativeCall<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    handle: jlong,
    function_name: JString<'caller>,
    args: JObjectArray<'caller, JString<'caller>>,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| -> CoreResult<JString<'caller>> {
            let function_name = string(env, &function_name)?;
            let values = string_array(env, &args)?;
            match call(handle as u64, &function_name, &values)? {
                Some(result) => Ok(env.new_string(result)?),
                None => Ok(JString::null()),
            }
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `static native String nativeRunIsolated(String code, String functionName, String[] args)`:
/// a slow one-off run in its own runtime (see [`Engine::run_isolated`]).
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_schabi_newpipe_extractor_utils_NativeJavaScript_nativeRunIsolated<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    code: JString<'caller>,
    function_name: JString<'caller>,
    args: JObjectArray<'caller, JString<'caller>>,
) -> JString<'caller> {
    unowned_env
        .with_env(|env| -> CoreResult<JString<'caller>> {
            let code = string(env, &code)?;
            let function_name = string(env, &function_name)?;
            let values = string_array(env, &args)?;
            let result = run_isolated(&code, &function_name, &values)?;
            Ok(env.new_string(result)?)
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `static native void nativeCheck(String code)`: throws on a syntax error.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_schabi_newpipe_extractor_utils_NativeJavaScript_nativeCheck<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    code: JString<'caller>,
) {
    unowned_env
        .with_env(|env| -> CoreResult<()> {
            let code = string(env, &code)?;
            Ok(check(&code)?)
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `static native void nativeClear()`
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_schabi_newpipe_extractor_utils_NativeJavaScript_nativeClear<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
) {
    unowned_env
        .with_env(|_| -> CoreResult<()> {
            clear();
            Ok(())
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `static native long nativeLoadText(String text)`: keeps a big text for `nativeFind`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_schabi_newpipe_extractor_utils_NativeRegex_nativeLoadText<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    text: JString<'caller>,
) -> jlong {
    unowned_env
        .with_env(|env| -> CoreResult<jlong> {
            let text = string(env, &text)?;
            Ok(scanner().load(text) as jlong)
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `static native long nativeFind(long text, String pattern, int flags, int from)`: see
/// [`regex_scan::Scanner::find`].
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_schabi_newpipe_extractor_utils_NativeRegex_nativeFind<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    text: jlong,
    pattern: JString<'caller>,
    flags: jint,
    from: jint,
) -> jlong {
    unowned_env
        .with_env(|env| -> CoreResult<jlong> {
            let pattern = string(env, &pattern)?;
            Ok(scanner().find(text as u64, &pattern, flags, from.max(0) as usize))
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `static native void nativeSetCacheDir(String path)`: folder for compiled player code, empty
/// for none.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_schabi_newpipe_extractor_utils_NativeJavaScript_nativeSetCacheDir<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
    path: JString<'caller>,
) {
    unowned_env
        .with_env(|env| -> CoreResult<()> {
            let path = string(env, &path)?;
            set_cache_dir((!path.is_empty()).then(|| std::path::PathBuf::from(path)));
            Ok(())
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `static native void nativeClear()` (NativeRegex)
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_schabi_newpipe_extractor_utils_NativeRegex_nativeClear<'caller>(
    mut unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
) {
    unowned_env
        .with_env(|_| -> CoreResult<()> {
            scanner().clear();
            Ok(())
        })
        .resolve::<ThrowRuntimeExAndDefault>()
}

/// `static native int nativeVersion()`: lets Java check it has the library it was built with.
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_schabi_newpipe_extractor_utils_NativeJavaScript_nativeVersion<'caller>(
    _unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
) -> jint {
    // 2: nativeSetCacheDir, 3: nativeRunIsolated
    3
}

/// `static native int nativeVersion()` (NativeRegex)
#[unsafe(no_mangle)]
pub extern "system" fn Java_org_schabi_newpipe_extractor_utils_NativeRegex_nativeVersion<'caller>(
    _unowned_env: EnvUnowned<'caller>,
    _class: JClass<'caller>,
) -> jint {
    1
}

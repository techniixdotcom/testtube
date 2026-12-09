use std::fs;
use std::path::PathBuf;
use std::sync::Mutex;
use std::time::Instant;

use testtube_core::bytecode;
use testtube_core::engine::Engine;

static SERIAL: Mutex<()> = Mutex::new(());

fn big_source() -> String {
    let mut code = String::from("var n;(function(){var t={};");
    for i in 0..40_000 {
        code.push_str(&format!("t.f{i}=function(a){{var b=a.split('');b.reverse();return b.join('')+{i}}};"));
    }
    code.push_str(
        "var strict=(function(){return this===undefined})();\
         n=function(a){return t.f39999(a)+(strict?'s':'x')+t.f7.toString().length};})();",
    );
    code
}

fn fresh_dir(name: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("testtube-bytecode-{name}-{}", std::process::id()));
    let _ = fs::remove_dir_all(&dir);
    dir
}

fn files(dir: &PathBuf) -> Vec<PathBuf> {
    let mut found: Vec<PathBuf> =
        fs::read_dir(dir).map(|entries| entries.filter_map(Result::ok).map(|e| e.path()).collect()).unwrap_or_default();
    found.sort();
    found
}

fn run(code: &str) -> String {
    let mut engine = Engine::new().unwrap();
    engine.run(code, "n", &["ab".to_string()]).unwrap()
}

#[test]
fn compiled_copy_is_saved_reused_and_replaced_when_damaged() {
    let _serial = SERIAL.lock().unwrap_or_else(|e| e.into_inner());
    let code = big_source();
    let dir = fresh_dir("cycle");

    bytecode::set_dir(None);
    let started = Instant::now();
    let expected = run(&code);
    let parsed = started.elapsed();

    bytecode::set_dir(Some(dir.clone()));
    assert_eq!(run(&code), expected, "first run with the cache on");
    let saved = files(&dir);
    assert_eq!(saved.len(), 1, "one file per source: {saved:?}");

    let started = Instant::now();
    assert_eq!(run(&code), expected, "from the saved bytecode");
    let loaded = started.elapsed();
    println!(
        "{} KB source, {} KB on disk: parsed {parsed:?}, from bytecode {loaded:?}",
        code.len() / 1024,
        fs::metadata(&saved[0]).unwrap().len() / 1024
    );

    let mut data = fs::read(&saved[0]).unwrap();
    let middle = data.len() / 2;
    data[middle] ^= 0x55;
    fs::write(&saved[0], &data).unwrap();
    assert_eq!(run(&code), expected, "damaged file is ignored");
    assert_eq!(fs::read(&saved[0]).unwrap().len(), data.len(), "and rewritten");
    assert_ne!(fs::read(&saved[0]).unwrap(), data);

    fs::write(&saved[0], &data[..data.len() / 3]).unwrap();
    assert_eq!(run(&code), expected, "truncated file is ignored");

    fs::write(&saved[0], b"not bytecode at all").unwrap();
    assert_eq!(run(&code), expected, "garbage is ignored");

    bytecode::set_dir(None);
    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn small_sources_and_failing_code_leave_nothing_behind() {
    let _serial = SERIAL.lock().unwrap_or_else(|e| e.into_inner());
    let dir = fresh_dir("small");
    bytecode::set_dir(Some(dir.clone()));
    let mut engine = Engine::new().unwrap();
    assert_eq!(engine.run("function s(a){return a+'!'}", "s", &["x".to_string()]).unwrap(), "x!");
    let failing = format!("{}\nthrow new Error('top level')", big_source());
    assert!(engine.run(&failing, "n", &[]).is_err());
    assert!(files(&dir).is_empty(), "{:?}", files(&dir));
    bytecode::set_dir(None);
    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn only_the_three_newest_sources_are_kept() {
    let _serial = SERIAL.lock().unwrap_or_else(|e| e.into_inner());
    let dir = fresh_dir("prune");
    bytecode::set_dir(Some(dir.clone()));
    for version in 0..4 {
        let code = format!("{}\nvar version={version};", big_source());
        run(&code);
        std::thread::sleep(std::time::Duration::from_millis(20));
    }
    assert_eq!(files(&dir).len(), 3, "{:?}", files(&dir));
    bytecode::set_dir(None);
    let _ = fs::remove_dir_all(&dir);
}

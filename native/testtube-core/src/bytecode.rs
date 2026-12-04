//! Compiled player code kept on disk, so a cold start loads YouTube's player (several MB of
//! JavaScript) from QuickJS bytecode instead of parsing it again.
//!
//! One file per source, named after the source's SHA-256. QuickJS doesn't check bytecode it
//! reads, so a file is only used when its header matches this exact library and QuickJS build and
//! the SHA-256 of its bytes is still right; anything else is deleted and the source is parsed as
//! before. Only the app writes there (its own no-backup folder).

use std::ffi::CStr;
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard};
use std::time::SystemTime;

use sha2::{Digest, Sha256};

/// Smaller sources compile in well under a millisecond, not worth a file.
pub const MIN_SOURCE_LEN: usize = 32 * 1024;
/// The current player and the one before. A file is about three times its source (debug info
/// stays: without it functions' toString changes, and the player code could notice).
const MAX_FILES: usize = 2;
/// Larger than any player compiles to; a bigger file is damaged.
const MAX_FILE_LEN: u64 = 128 * 1024 * 1024;
const MAGIC: &[u8; 8] = b"TTQJSBC\x01";
const EXTENSION: &str = "qjsc";

static DIR: Mutex<Option<PathBuf>> = Mutex::new(None);

fn dir() -> MutexGuard<'static, Option<PathBuf>> {
    DIR.lock().unwrap_or_else(|poisoned| {
        DIR.clear_poison();
        poisoned.into_inner()
    })
}

/// Where the files go; `None` turns the cache off. Creates the folder.
pub fn set_dir(path: Option<PathBuf>) {
    if let Some(path) = &path {
        let _ = fs::create_dir_all(path);
    }
    *dir() = path;
}

pub type Key = [u8; 32];

pub fn key(source: &str) -> Key {
    Sha256::digest(source.as_bytes()).into()
}

fn hex(bytes: &[u8]) -> String {
    const DIGITS: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(char::from(DIGITS[usize::from(b >> 4)]));
        out.push(char::from(DIGITS[usize::from(b & 0x0f)]));
    }
    out
}

fn path_of(dir: &Path, key: &Key) -> PathBuf {
    dir.join(format!("{}.{EXTENSION}", hex(key)))
}

/// What the bytecode depends on: this library's version, the QuickJS build and the CPU.
fn build_id() -> Vec<u8> {
    // SAFETY: JS_GetVersion returns a static NUL-terminated string
    let quickjs = unsafe { CStr::from_ptr(rquickjs::qjs::JS_GetVersion()) };
    format!(
        "{}|{}|{}|{}|{}",
        env!("CARGO_PKG_VERSION"),
        quickjs.to_string_lossy(),
        std::env::consts::ARCH,
        usize::BITS,
        if cfg!(target_endian = "little") { "le" } else { "be" },
    )
    .into_bytes()
}

/// The bytecode for `key`, if a good file is there. A bad one is deleted.
pub fn read(key: &Key) -> Option<Vec<u8>> {
    let path = path_of(dir().as_ref()?, key);
    let mut file = File::open(&path).ok()?;
    let len = file.metadata().ok()?.len();
    if len > MAX_FILE_LEN {
        let _ = fs::remove_file(&path);
        return None;
    }
    let mut data = Vec::with_capacity(usize::try_from(len).ok()?);
    if file.read_to_end(&mut data).is_err() {
        return None;
    }
    match payload(&data, key) {
        Some(range) => {
            // newest use first when old files are dropped
            let _ = file.set_modified(SystemTime::now());
            data.truncate(range.end);
            data.drain(..range.start);
            Some(data)
        }
        None => {
            let _ = fs::remove_file(&path);
            None
        }
    }
}

/// Where the bytecode sits in a file, if the header and checksum are right.
fn payload(data: &[u8], key: &Key) -> Option<std::ops::Range<usize>> {
    let id = build_id();
    let id_at = MAGIC.len() + 2;
    let key_at = id_at + id.len();
    let checksum_at = key_at + 32;
    let len_at = checksum_at + 32;
    let start = len_at + 8;
    if data.get(..MAGIC.len())? != MAGIC
        || usize::from(u16::from_le_bytes(data.get(MAGIC.len()..id_at)?.try_into().ok()?)) != id.len()
        || data.get(id_at..key_at)? != id.as_slice()
        || data.get(key_at..checksum_at)? != key
    {
        return None;
    }
    let len = u64::from_le_bytes(data.get(len_at..start)?.try_into().ok()?);
    if u64::try_from(data.len() - start).ok()? != len {
        return None;
    }
    let checksum: Key = Sha256::digest(&data[start..]).into();
    (data.get(checksum_at..len_at)? == checksum).then_some(start..data.len())
}

/// Saves the bytecode for `key` (written to a temporary file, then renamed, so a crash never
/// leaves half a file), then drops the oldest files over [`MAX_FILES`]. Failing just means the
/// next start parses the source.
pub fn write(key: &Key, bytecode: &[u8]) {
    let Some(dir) = dir().clone() else { return };
    let id = build_id();
    let Ok(id_len) = u16::try_from(id.len()) else {
        return;
    };
    let path = path_of(&dir, key);
    let temp = path.with_extension("tmp");
    let written = (|| -> std::io::Result<()> {
        // the app's cache clearing may have taken the folder
        fs::create_dir_all(&dir)?;
        let mut file = OpenOptions::new().write(true).create(true).truncate(true).open(&temp)?;
        file.write_all(MAGIC)?;
        file.write_all(&id_len.to_le_bytes())?;
        file.write_all(&id)?;
        file.write_all(key)?;
        file.write_all(&Sha256::digest(bytecode))?;
        file.write_all(&(bytecode.len() as u64).to_le_bytes())?;
        file.write_all(bytecode)?;
        file.sync_all()?;
        fs::rename(&temp, &path)
    })();
    if written.is_err() {
        let _ = fs::remove_file(&temp);
        return;
    }
    prune(&dir);
}

/// Deletes the file for `key`, after QuickJS failed to run it.
pub fn remove(key: &Key) {
    if let Some(dir) = dir().as_ref() {
        let _ = fs::remove_file(path_of(dir, key));
    }
}

fn prune(dir: &Path) {
    let Ok(entries) = fs::read_dir(dir) else {
        return;
    };
    let mut files: Vec<(SystemTime, PathBuf)> = entries
        .filter_map(Result::ok)
        .map(|entry| entry.path())
        .filter(|path| {
            // a .tmp here is left from a write that was cut off
            if path.extension().is_some_and(|e| e == "tmp") {
                let _ = fs::remove_file(path);
                return false;
            }
            path.extension().is_some_and(|e| e == EXTENSION)
        })
        .filter_map(|path| Some((fs::metadata(&path).ok()?.modified().ok()?, path)))
        .collect();
    if files.len() <= MAX_FILES {
        return;
    }
    // newest first
    files.sort_by_key(|(modified, _)| std::cmp::Reverse(*modified));
    for (_, path) in files.into_iter().skip(MAX_FILES) {
        let _ = fs::remove_file(path);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hex_names_match_formatted_bytes() {
        let bytes: Vec<u8> = (0..=255).collect();
        let expected: String = bytes.iter().map(|b| format!("{b:02x}")).collect();
        assert_eq!(hex(&bytes), expected);
    }

    #[test]
    fn checked_payload_round_trips_and_damage_is_refused() {
        let key = key("source");
        let body = b"bytecode bytes".to_vec();
        let id = build_id();
        let mut data = Vec::new();
        data.extend_from_slice(MAGIC);
        data.extend_from_slice(&(id.len() as u16).to_le_bytes());
        data.extend_from_slice(&id);
        data.extend_from_slice(&key);
        data.extend_from_slice(&Sha256::digest(&body));
        data.extend_from_slice(&(body.len() as u64).to_le_bytes());
        data.extend_from_slice(&body);
        let range = payload(&data, &key).expect("good file");
        assert_eq!(&data[range], body.as_slice());

        let mut flipped = data.clone();
        *flipped.last_mut().unwrap() ^= 1;
        assert!(payload(&flipped, &key).is_none(), "checksum");
        assert!(payload(&data[..data.len() - 1], &key).is_none(), "truncated");
        let mut longer = data.clone();
        longer.push(0);
        assert!(payload(&longer, &key).is_none(), "trailing bytes");
        assert!(payload(&data, &super::key("other")).is_none(), "other source");
        let mut other_build = data.clone();
        other_build[10] ^= 1;
        assert!(payload(&other_build, &key).is_none(), "other build");
    }
}

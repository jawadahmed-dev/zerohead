//! One bounded request. The app keeps stdin open for the lifetime of the request. A
//! supervisor owns the profile and the deadline even when native code hangs or crashes.
//!
//! With `--updating <file>` it is the small window that stands in for the app while an update is put in
//! place. The updater (`crates/update/desktop/main.rs`) starts a copy of it from outside of the app.
#![cfg_attr(windows, windows_subsystem = "windows")]
#![allow(unsafe_code)]

use base64::{Engine as _, engine::general_purpose::STANDARD};
use std::io::{self, BufRead, Read, Write};
use std::path::PathBuf;
use std::process::{Command, Stdio};
use std::sync::mpsc;
use std::time::{Duration, Instant};

const LIMIT: u64 = 16 * 1024 * 1024;

fn main() {
    let mut words = std::env::args_os().skip(1);
    let first = words.next();
    if first.as_deref() == Some("--updating".as_ref()) {
        if let Some(mark) = words.next() {
            updating(PathBuf::from(mark));
        }
    } else if first.as_deref() == Some("--draw".as_ref()) {
        let _ = draw();
    } else if let Some(bytes) = supervise() {
        let _ = io::stdout().write_all(&bytes);
    }
}

/// Shown until the new app takes `mark` away, which it does once it is drawn. An app that never gets there
/// must not leave this on the screen.
fn updating(mark: PathBuf) {
    std::thread::spawn(move || {
        let until = Instant::now() + Duration::from_secs(60);
        while mark.exists() && Instant::now() < until {
            std::thread::sleep(Duration::from_millis(50));
        }
        // At once, while the other thread still draws.
        #[cfg(unix)]
        // SAFETY: nothing of this process has to be written or cleaned up.
        unsafe {
            libc::_exit(0);
        }
        #[cfg(not(unix))]
        std::process::exit(0);
    });
    #[cfg(system_view)]
    {
        let icon = include_bytes!("../../../mobile/desktopApp/icons/128x128@2x.png");
        // SAFETY: the picture is static, and the native side only reads it.
        unsafe {
            loader(icon.as_ptr(), icon.len() as i32);
        }
    }
}

fn supervise() -> Option<Vec<u8>> {
    let profile = tempfile::Builder::new()
        .prefix("zerohead-page-")
        .tempdir()
        .ok()?;
    let mut command = Command::new(std::env::current_exe().ok()?);
    command
        .arg("--draw")
        .current_dir(profile.path())
        .stdin(Stdio::piped())
        .stdout(Stdio::piped());
    #[cfg(unix)]
    {
        use std::os::unix::process::CommandExt;
        command
            .process_group(0)
            .env("HOME", profile.path())
            .env("XDG_CACHE_HOME", profile.path())
            .env("XDG_DATA_HOME", profile.path());
    }
    let mut child = command.spawn().ok()?;
    #[cfg(all(windows, system_view))]
    let job = {
        use std::os::windows::io::AsRawHandle;
        // SAFETY: the child handle remains valid until wait. No page is sent before assignment.
        let job = unsafe { watch(child.as_raw_handle()) };
        if job.is_null() {
            let _ = child.kill();
            let _ = child.wait();
            return None;
        }
        job
    };
    let (send, receive) = mpsc::channel();
    let ended = send.clone();
    let mut input = child.stdin.take()?;
    let output = child.stdout.take()?;
    std::thread::spawn(move || {
        let _ = io::copy(&mut io::stdin().take(524_416), &mut input);
        let _ = ended.send(None);
    });
    std::thread::spawn(move || {
        let mut bytes = Vec::new();
        let result = output.take(LIMIT + 1).read_to_end(&mut bytes);
        let _ = send.send((result.is_ok() && bytes.len() as u64 <= LIMIT).then_some(bytes));
    });
    let answer = receive.recv_timeout(Duration::from_millis(9500));
    #[cfg(unix)]
    // SAFETY: child's process group was created above. The unreaped PID cannot be reused.
    unsafe {
        libc::kill(-(child.id() as i32), libc::SIGKILL);
    }
    #[cfg(all(windows, system_view))]
    // SAFETY: watch returned a non-null job owned by this supervisor.
    unsafe {
        finish(job);
    }
    let _ = child.kill();
    let _ = child.wait();
    profile.close().ok()?;
    answer.ok()?
}

#[cfg(system_view)]
unsafe extern "C" {
    fn loader(png: *const u8, length: i32);
    fn snapshot(html: *const std::ffi::c_char, width: i32, pixels: i32);
    #[cfg(windows)]
    fn watch(child: *mut std::ffi::c_void) -> *mut std::ffi::c_void;
    #[cfg(windows)]
    fn finish(job: *mut std::ffi::c_void);
}

fn draw() -> Option<()> {
    let mut input = io::stdin().lock();
    let mut header = String::new();
    input.by_ref().take(96).read_line(&mut header).ok()?;
    let fields: Vec<usize> = header
        .split_whitespace()
        .map(str::parse)
        .collect::<Result<_, _>>()
        .ok()?;
    let [
        width @ 1..=4096,
        pixels @ 1..=4096,
        text @ 6..=75,
        dark @ 0..=1,
        print @ 0..=1,
        len @ 1..=524288,
    ] = fields[..]
    else {
        return None;
    };
    let mut source = vec![0; len];
    input.read_exact(&mut source).ok()?;
    let html = include_str!("../../../contract/page.html")
        .replace("%TOKENS%", include_str!("../../../design/tokens.css"))
        .replace(
            "%FONTS%",
            include_str!(concat!(env!("OUT_DIR"), "/fonts.css")),
        )
        .replace("%LOOK%", if print == 1 { "photocopy" } else { "ashfall" })
        .replace("%THEME%", if dark == 1 { "dark" } else { "light" })
        .replace("%WIDTH%", &width.to_string())
        .replace("%TEXT%", &text.to_string())
        .replace("%AUTHOR%", "")
        .replace("%SOURCE%", &STANDARD.encode(source));
    #[cfg(system_view)]
    {
        let html = std::ffi::CString::new(html).ok()?;
        // SAFETY: the native main loop ends before this owned C string goes out of scope.
        unsafe {
            snapshot(html.as_ptr(), width as i32, pixels as i32);
        }
    }
    #[cfg(not(system_view))]
    let _ = (html, pixels);
    Some(())
}

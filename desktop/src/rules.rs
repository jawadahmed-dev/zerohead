//! Where the window may go, and the few scripts the app runs in zerohead's page. The page can show
//! words written by agents, so everything here is decided from the address alone.

use std::path::{Path, PathBuf};

use tauri::Url;

/// A page of the server that is no screen. The credential is handed over here, before the app
/// itself loads and would ask for a pairing code.
pub const DOORSTEP: &str = "/api/health";

const MAX_NAME: usize = 120;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Place {
    /// zerohead's own address.
    Here,
    /// Another website: the person's own browser.
    Browser,
    /// Nothing the app opens, such as `file:` or `javascript:`.
    Nowhere,
}

pub fn place(url: &Url, home: &Url) -> Place {
    match url.scheme() {
        // A blob belongs to the page that made it, which its origin says.
        "http" | "https" | "blob" if url.origin() == home.origin() => Place::Here,
        "http" | "https" => Place::Browser,
        "about" if matches!(url.path(), "blank" | "srcdoc") => Place::Here,
        _ => Place::Nowhere,
    }
}

/// The path of a screen, or `/` for anything else (the rules of `web/public/push-sw.js`).
pub fn screen(path: &str, home: &Url) -> String {
    let fine = path.starts_with('/')
        && !path.starts_with("//")
        && !path.contains('\\')
        && !path.chars().any(char::is_control)
        && home.join(path).is_ok_and(|url| {
            let first = url.path().split('/').nth(1).unwrap_or_default();
            url.origin() == home.origin() && !matches!(first, "api" | "ws" | "mcp" | "pair")
        });
    if fine {
        path.to_owned()
    } else {
        "/".to_owned()
    }
}

/// Says which app the page is in. It runs before the page's own code and in the top frame only.
pub fn identity(home: &Url, version: &str) -> String {
    let platform = match std::env::consts::OS {
        "macos" => "macos",
        "windows" => "windows",
        _ => "linux",
    };
    let app = serde_json::json!({ "version": version, "platform": platform });
    format!(
        "if (window.top === window && location.origin === {origin}) \
         Object.defineProperty(window, \"__ZEROHEAD_DESKTOP__\", {{ value: Object.freeze({app}) }});",
        origin = quoted(&home.origin().ascii_serialization()),
    )
}

/// Gives the page its credential, under the names of `web/src/api/storage.ts`. Its value is
/// `true` only when the page has it.
pub fn hand_over(home: &Url, token: &str, device_id: &str) -> String {
    format!(
        "(function (origin, token, device) {{ \
           try {{ \
             if (window.top !== window || location.origin !== origin) return false; \
             localStorage.setItem(\"zerohead.device_token\", token); \
             localStorage.setItem(\"zerohead.device_id\", device); \
             localStorage.removeItem(\"zerohead.active_computer\"); \
             return localStorage.getItem(\"zerohead.device_token\") === token; \
           }} catch (error) {{ return false; }} \
         }})({}, {}, {})",
        quoted(&home.origin().ascii_serialization()),
        quoted(token),
        quoted(device_id),
    )
}

/// Whether the page is still signed in. A page whose storage cannot be read counts as signed in.
pub const SIGNED_IN: &str = "(function () { \
    try { return localStorage.getItem(\"zerohead.device_token\") !== null; } \
    catch (error) { return true; } })()";

/// Goes to a screen without loading the page again, when the page answers.
pub fn go_to(path: &str) -> String {
    let path = quoted(path);
    format!(
        "if (window.dispatchEvent(new CustomEvent(\"zerohead:navigate\", \
         {{ detail: {path}, cancelable: true }}))) location.assign({path});"
    )
}

fn quoted(text: &str) -> String {
    serde_json::Value::from(text).to_string()
}

/// A free file in `folder` for a download the page calls `name`: never outside the folder, and
/// never one that is there already or that another download is writing.
pub fn free_file(folder: &Path, name: &str, taken: impl Fn(&Path) -> bool) -> PathBuf {
    let name = file_name(name);
    let (stem, ending) = match name.rfind('.') {
        Some(at) if at > 0 => name.split_at(at),
        _ => (name.as_str(), ""),
    };
    let mut path = folder.join(&name);
    let mut number = 1;
    while path.symlink_metadata().is_ok() || taken(&path) {
        path = folder.join(format!("{stem} ({number}){ending}"));
        number += 1;
    }
    path
}

fn file_name(name: &str) -> String {
    let clean: String = name
        .chars()
        .map(|c| match c {
            '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|' => '_',
            c if c.is_control() => '_',
            c => c,
        })
        .collect();
    let clean = clean.trim_matches([' ', '.']);
    let stem = clean.split('.').next().unwrap_or_default().to_uppercase();
    let device = matches!(stem.as_str(), "CON" | "PRN" | "AUX" | "NUL")
        || (stem.len() == 4
            && (stem.starts_with("COM") || stem.starts_with("LPT"))
            && stem.ends_with(|c: char| c.is_ascii_digit()));
    match clean {
        "" => "download".to_owned(),
        name if device => format!("_{name}"),
        name if name.chars().count() > MAX_NAME => {
            // The end holds what kind of file it is.
            let skip = name.chars().count() - MAX_NAME;
            name.chars().skip(skip).collect()
        }
        name => name.to_owned(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn home() -> Url {
        Url::parse("http://localhost:4747").unwrap()
    }

    #[test]
    fn the_window_stays_on_its_own_address() {
        for (url, expected) in [
            ("http://localhost:4747/tasks/1", Place::Here),
            ("http://LOCALHOST:4747/", Place::Here),
            ("blob:http://localhost:4747/0f-1", Place::Here),
            ("about:blank", Place::Here),
            ("http://localhost:4748/", Place::Browser),
            ("https://localhost:4747/", Place::Browser),
            ("http://localhost:4747@evil.example/", Place::Browser),
            ("http://localhost.evil.example:4747/", Place::Browser),
            ("https://github.com/a/b/pull/1", Place::Browser),
            ("blob:https://evil.example/0f-1", Place::Nowhere),
            ("file:///etc/passwd", Place::Nowhere),
            ("javascript:alert(1)", Place::Nowhere),
            ("data:text/html,hi", Place::Nowhere),
            ("vscode://file/x", Place::Nowhere),
            ("ms-settings:about", Place::Nowhere),
        ] {
            assert_eq!(place(&Url::parse(url).unwrap(), &home()), expected, "{url}");
        }
    }

    #[test]
    fn a_notice_opens_a_screen_of_the_app_and_nothing_else() {
        for path in ["/", "/tasks/t-1", "/chats/a/b?m=1#x", "/approvals/1"] {
            assert_eq!(screen(path, &home()), path);
        }
        for path in [
            "",
            "tasks",
            "//evil.example",
            "/\\evil.example",
            "https://evil.example",
            "javascript:alert(1)",
            "/a\nb",
            "/api/health",
            "/x/../api/attachments/1",
            "/pair#code=1",
        ] {
            assert_eq!(screen(path, &home()), "/", "{path:?}");
        }
    }

    #[test]
    fn words_cannot_leave_their_quotes_in_a_script() {
        let script = go_to("/a\"); alert(\"1");
        assert!(script.contains(r#"location.assign("/a\"); alert(\"1");"#));
        let script = hand_over(&home(), "tok\"en", "d-1");
        assert!(script.ends_with(r#"("http://localhost:4747", "tok\"en", "d-1")"#));
        let script = identity(&home(), "0.1.0");
        assert!(script.contains(r#"location.origin === "http://localhost:4747""#));
        assert!(script.contains(r#""version":"0.1.0""#));
    }

    #[test]
    fn a_download_never_replaces_a_file_or_leaves_its_folder() {
        let folder = tempfile::tempdir().unwrap();
        let free = |name: &str| free_file(folder.path(), name, |_| false);
        assert_eq!(free("report.v2.pdf"), folder.path().join("report.v2.pdf"));
        std::fs::write(folder.path().join("report.v2.pdf"), "x").unwrap();
        assert_eq!(
            free("report.v2.pdf"),
            folder.path().join("report.v2 (1).pdf")
        );
        let writing = folder.path().join("report.v2 (1).pdf");
        assert_eq!(
            free_file(folder.path(), "report.v2.pdf", |path| path == writing),
            folder.path().join("report.v2 (2).pdf")
        );
        for name in [
            "../../x",
            "..",
            "/etc/passwd",
            "C:\\x",
            "a\0b",
            "",
            ".bashrc",
        ] {
            let path = free(name);
            assert_eq!(path.parent(), Some(folder.path()), "{name:?}");
            assert!(!path.ends_with(".."), "{name:?}");
        }
        assert_eq!(free("con.txt"), folder.path().join("_con.txt"));
        assert!(
            free(&format!("{}.png", "é".repeat(300)))
                .to_string_lossy()
                .ends_with("é.png")
        );
    }
}

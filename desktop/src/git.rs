//! Installing Git with one button (`plan/55` §3).

#[derive(Debug, PartialEq, Eq)]
pub enum Outcome {
    /// It is there now.
    #[cfg_attr(not(windows), allow(dead_code))]
    Installed,
    /// The person goes on somewhere else. The words say where.
    Elsewhere(&'static str),
}

/// For this user only, so that Windows asks for no administrator.
#[cfg(windows)]
pub async fn install() -> Outcome {
    const WINGET: [&str; 12] = [
        "install",
        "--id",
        "Git.Git",
        "--exact",
        "--source",
        "winget",
        "--scope",
        "user",
        "--silent",
        "--accept-package-agreements",
        "--accept-source-agreements",
        "--disable-interactivity",
    ];
    let limit = std::time::Duration::from_secs(15 * 60);
    let done = crate::program::run(std::path::Path::new("winget.exe"), &WINGET, limit).await;
    if done.is_ok_and(|output| output.ok) {
        return Outcome::Installed;
    }
    crate::browser::open(&tauri::Url::parse(crate::browser::GIT_WEBSITE).expect("a fixed address"));
    Outcome::Elsewhere(
        "Windows could not install Git by itself. Git's website is open in your browser. Install it from there. This page goes on by itself.",
    )
}

/// Apple's own installer, which asks the person itself.
#[cfg(target_os = "macos")]
pub async fn install() -> Outcome {
    let limit = std::time::Duration::from_secs(60);
    let _ = crate::program::run(
        std::path::Path::new("/usr/bin/xcode-select"),
        &["--install"],
        limit,
    )
    .await;
    Outcome::Elsewhere(
        "Apple's installer is open. Press Install there. It takes some minutes, and this page goes on by itself.",
    )
}

/// Every Linux has another way, so the page names the package and offers no button.
#[cfg(target_os = "linux")]
pub async fn install() -> Outcome {
    Outcome::Elsewhere("Install the package named “git” with your software app.")
}

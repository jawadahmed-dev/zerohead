use super::*;

#[test]
fn only_a_local_sandboxed_browser() {
    assert!(
        check_platform(true, "/mnt/c/chrome.exe")
            .unwrap_err()
            .contains("Managed browser")
    );
    assert!(check_platform(false, "chrome.exe").is_ok());
    assert!(check_platform(true, "/usr/bin/chromium").is_ok());
    sandbox_switches(&json!({"arguments":launch_args("example")})).unwrap();
    for flag in [
        "--no-sandbox",
        "--disable-setuid-sandbox",
        "--disable-seccomp-filter-sandbox",
        "--single-process",
    ] {
        assert!(sandbox_switches(&json!({"arguments":["chrome",flag]})).is_err());
    }
    assert!(sandbox_switches(&json!({})).is_err());
}

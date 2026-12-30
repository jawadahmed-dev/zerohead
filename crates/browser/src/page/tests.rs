use super::*;

// A test-only observer in the browser. The shipped viewer exposes no DOM bridge.
tokio::task_local! { static TABS: (); }

pub(super) fn instrument(viewer: &str) -> String {
    if TABS.try_with(|_| ()).is_err() {
        return viewer.to_owned();
    }
    let outer = r#"
      window.checked = new Promise(resolve => addEventListener('message',e => {
        if (e.data?.checked) resolve(e.data.checked);
      }));
    "#;
    let inner = r#"
      // Simulate a clock's next tick with no sleeping. The later press must start a fresh
      // allowance too, even though the clock stands still after that first second.
      let now = 0;
      Object.defineProperty(performance, 'now', {value: () => now});
      const check = () => {
        if (document.querySelector('#tick')?.textContent === 'advance') now = 1001;
        const list = document.querySelector('#items');
        if (list?.classList.contains('delivered')) {
          const result = [list.children.length, list.firstElementChild.textContent, list.style.color,
            list.getAttribute('aria-label'), document.querySelector('#before').hidden,
            document.querySelector('#bad').hasAttribute('src'),document.querySelector('#ok').naturalWidth,
            document.querySelector('#bad').style.backgroundImage,document.querySelector('#ok').style.backgroundImage.startsWith('url('),
            document.querySelector('#items script') === null,Array.from(document.fonts).some(f=>f.family.includes('Figtree') && f.status==='loaded')];
          parent.postMessage({checked:result}, '*');
        }
      };
      new MutationObserver(check).observe(document,{attributes:true,childList:true,subtree:true});
    "#;
    viewer.replace(
        "function draw(source) {",
        &format!("{outer}\nfunction draw(source) {{\n{inner}"),
    )
}

pub(super) async fn press(cdp: &CdpClient, session: &str, value: &serde_json::Value) -> Result<()> {
    if TABS.try_with(|_| ()).is_err() {
        return Ok(());
    }
    assert_eq!(value["errors"].as_array().unwrap().len(), 3, "{value}");
    for kind in ["mousePressed", "mouseReleased"] {
        cdp.send_to_session(
            session,
            "Input.dispatchMouseEvent",
            json!({"type":kind,"button":"left","clickCount":1,"x":178,"y":98}),
        )
        .await?;
    }
    let read = cdp
        .send_to_session(
            session,
            "Runtime.evaluate",
            json!({"expression":"window.checked","awaitPromise":true,"returnByValue":true}),
        )
        .await?;
    assert_eq!(
        read["result"]["value"],
        json!([
            3,
            "Print the labels",
            "var(--text)",
            "Packed orders",
            true,
            false,
            1,
            "",
            true,
            true,
            true
        ])
    );
    Ok(())
}

#[tokio::test]
async fn tabs_built_by_a_worker_respond_to_a_real_press() {
    if !cfg!(target_os = "linux") || std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let page = include_str!("../../tests/page-tabs.html");
    let result = TABS.scope((), pictures(page, None)).await.unwrap();
    for p in result {
        assert!(
            p.errors
                .iter()
                .all(|e| e.contains("base64") || e.contains("original page")),
            "{:?}",
            p.errors
        );
        for (i, line) in STANDARD.encode(&p.png).as_bytes().chunks(6000).enumerate() {
            println!(
                "TABS-{}-{}-{i}:{}",
                p.size.width,
                if p.size.dark { "dark" } else { "light" },
                std::str::from_utf8(line).unwrap()
            );
        }
    }
}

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

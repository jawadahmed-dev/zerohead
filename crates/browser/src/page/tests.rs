use super::*;

// A test-only observer in the browser. The shipped viewer exposes no DOM bridge.
tokio::task_local! { static TABS: (); }
tokio::task_local! { static DIAGRAM: (); }

pub(super) fn instrument(viewer: &str) -> String {
    if DIAGRAM.try_with(|_| ()).is_ok() {
        let probe = r##"
        const checks = [];
        function expect(ok, name) { if (!ok) checks.push(name); }
        expect(errors.length === 0, errors.join('; '));
        for (const entry of ['marker','linearGradient','radialGradient','clipPath','pattern','use']) {
          expect(document.querySelector(entry),entry);
        }
        expect(document.querySelector('use').getAttribute('href') === '#box', 'use href');
        expect(document.querySelector('#flow').getAttribute('marker-mid') === 'url(#point)', 'marker-mid');
        expect(getComputedStyle(document.querySelector('#flow')).markerEnd.includes('#arrow'), 'marker-end');
        expect(getComputedStyle(document.querySelector('#flow')).markerStart.includes('#point'), 'marker-start');
        expect(getComputedStyle(document.querySelector('#wash')).fill.includes('#fade'), 'gradient');
        expect(getComputedStyle(document.querySelector('.step'),'::before').content.includes('•'), 'bullet');
        expect(css('url( "#a" )') === 'url( "#a" )', 'quoted fragment');
        expect(css(`url( '#a' )`) === `url( '#a' )`, 'single quoted fragment');
        expect(css('"/*text*/"') === '"/*text*/"', 'literal comment');
        expect(css(String.raw`"\2022"`) === String.raw`"\2022"`, 'quoted escape');
        expect(css('color:red;/*x*/padding:4px','declarations').includes('padding:4px'), 'comment');
        for (const bad of [String.raw`u\72l(//host)`, 'url(//host)', 'url( "//host" )', 'url(#a/b)',
            'url(/**/#a)', 'u/**/rl(//host)', 'url/**/(//host)', 'url("#a/**/")',
            'image-set("//host" 1x)', '-webkit-image-set("//host" 1x)', 'image/**/-set("//host" 1x)',
            String.raw`url("\23 a")`, 'url(data:image/svg+xml;base64,PHN2Zy8+)', 'src("//host")']) {
          errors.length = 0;
          const safe = css('a{color:red;background:' + bad + ';margin:1px}b{display:block}', 'sheet');
          expect(errors.length && !safe.includes('background') && safe.includes('color:red') &&
            safe.includes('margin:1px') && safe.includes('display:block'), bad);
        }
        for (const bad of ['@import "//host";', '@im/**/port "//host";', '@font-face{src:url(//host)}']) {
          errors.length = 0;
          const safe = css(bad + 'p{color:red}', 'sheet');
          expect(errors.length && !safe.includes('host') && safe.includes('color:red'), bad);
        }
        errors.length = 0;
        expect(css('a{color:red;content:"never ends;url(//host)}','sheet') === 'a{color:red;}' && errors.length, 'unclosed string');
        const external = document.createElementNS('http://www.w3.org/2000/svg','use');
        attribute(external,'href','https://example.org/#box');
        expect(!external.hasAttribute('href'), 'external use');
        errors.length = 0;
        for (const name of checks) problem('Failed: ' + name);
        "##;
        return viewer.replace(
            "  initial = false;",
            &format!("  initial = false;\n{probe}"),
        );
    }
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

#[tokio::test]
async fn diagram_styles_keep_only_local_references() {
    if !cfg!(target_os = "linux") || std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let page = include_str!("../../tests/page-diagram.html");
    let shots = DIAGRAM.scope((), pictures(page, None)).await.unwrap();
    assert_eq!(shots.len(), 4);
    for shot in shots {
        assert!(shot.errors.is_empty(), "{:?}", shot.errors);
        let theme = if shot.size.dark { "dark" } else { "light" };
        for (i, line) in STANDARD
            .encode(&shot.png)
            .as_bytes()
            .chunks(6000)
            .enumerate()
        {
            println!(
                "BOXES-{}-{theme}-{i}:{}",
                shot.size.width,
                std::str::from_utf8(line).unwrap()
            );
        }
    }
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
        if let Some(dir) = std::env::var_os("ZEROHEAD_SCREENSHOTS") {
            let theme = if p.size.dark { "dark" } else { "light" };
            let name = format!("tabs-{}-{theme}.png", p.size.width);
            std::fs::write(std::path::Path::new(&dir).join(name), &p.png).unwrap();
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

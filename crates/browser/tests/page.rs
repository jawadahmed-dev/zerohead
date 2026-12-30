use std::time::{Duration, Instant};
use zerohead_browser::page::pictures;

async fn a_missing_chromium_is_a_plain_reason() {
    let missing = tempfile::tempdir().unwrap();
    let result = pictures(
        "<p>Hello</p>",
        Some(missing.path().join("absent").display().to_string()),
    )
    .await;
    assert_eq!(result.err(), Some("No Chromium available."));
}

#[tokio::test]
async fn offline_diagram_and_hostile_pages() {
    a_missing_chromium_is_a_plain_reason().await;
    if std::env::var_os("GITHUB_ACTIONS").is_none() || !cfg!(target_os = "linux") {
        return;
    }
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    listener.set_nonblocking(true).unwrap();
    let url = format!("http://{}", listener.local_addr().unwrap());
    let hostile = format!(
        r#"<meta http-equiv=refresh content="0;url={url}/redirect">
        <link rel=preconnect href="{url}"><style>@font-face{{font-family:outside;src:url({url}/font)}}body{{font-family:outside;background:url({url}/bg)}}</style>
        <img src="{url}/pixel"><iframe src="file:///etc/passwd"></iframe>
        <form action="{url}/sent"><button>Submit</button></form>
        <div style="height:999999px">Hello</div><div id="changes"></div><script>
        const changes = document.getElementById('changes');
        changes.innerHTML = '<img id="picture" src="{url}/late"><a href="{url}/link">Open</a><iframe src="{url}/frame"></iframe>';
        changes.style.backgroundImage = 'url({url}/background)';
        document.getElementById('picture').setAttribute('src','{url}/attr');
        postMessage({{id:'changes',key:'attribute',name:'onclick',value:'window.open("{url}/event")'}});
        postMessage({{link:'{url}/link'}});
        for(const fn of [()=>fetch('{url}/fetch'),()=>fetch('file:///etc/passwd'),()=>fetch('{url}/api/health'),
         ()=>open('{url}/window'),()=>location.assign('{url}/nav'),()=>navigator.serviceWorker.register('{url}/worker'),
         ()=>document.forms[0].submit(),()=>new WebSocket('ws://{}/socket')]){{try{{fn()}}catch{{}}}}
        console.error('finished');</script>"#,
        listener.local_addr().unwrap()
    );
    let (shots, second) = tokio::join!(biased; pictures(&hostile,None),pictures("test",None));
    assert_eq!(second.unwrap().len(), 8);
    for shot in shots.unwrap() {
        assert_eq!(shot.size.height, 4000);
        assert!(
            shot.errors
                .iter()
                .any(|e| e.contains("Blocked") || e.contains("Omitted"))
        );
    }
    assert_eq!(
        listener.accept().unwrap_err().kind(),
        std::io::ErrorKind::WouldBlock
    );
    // Verify that the code that actually runs has no Window or native bridge and cannot
    // drive navigation or consume the viewer's activation. The diagram also exercises the
    // supported control interface and provides inspectable light and dark samples.
    let diagram = r#"<style>
      section{padding:14px;background:var(--raised);border-radius:var(--radius)}
      header{display:flex;justify-content:space-between;font-weight:bold}output{color:var(--muted)}
      svg{display:block;margin:auto}text{fill:var(--foreground);font-size:13px;text-anchor:middle}
    </style><section><header>Sample order <output id="x"></output></header>
    <svg width="320" height="88" viewBox="0 0 320 88">
      <path d="M42 36 H278" stroke="var(--field-line)" stroke-width="2"/>
      <g fill="var(--foreground)"><circle cx="42" cy="36" r="7"/><circle cx="160" cy="36" r="7"/>
      <circle cx="278" cy="36" r="7"/></g>
      <text x="42" y="68">Order</text><text x="160" y="68">Pack</text><text x="278" y="68">Deliver</text>
    </svg></section><script>
    if (['window','parent','open','print','localStorage','sessionStorage','webkit','Android','showOpenFilePicker'].some(k=>k in self)
        || navigator.clipboard || 'cookie' in document || 'createElement' in document || location.assign) throw Error('unexpected capability');
    try {document.createElement('div');throw Error('missing guidance')} catch (e) {if(!e.message.includes('innerHTML'))throw e;}
    document.getElementById('x').textContent='Three days';console.error('checked')</script>"#;
    let shots = pictures(diagram, None).await.unwrap();
    assert_eq!(shots.len(), 8);
    for (i, shot) in shots.iter().enumerate() {
        if let Some(dir) = std::env::var_os("ZEROHEAD_SCREENSHOTS") {
            let name = format!(
                "page-{}-{}-{}.png",
                if shot.size.photocopy {
                    "photocopy"
                } else {
                    "ashfall"
                },
                shot.size.width,
                if shot.size.dark { "dark" } else { "light" }
            );
            std::fs::write(std::path::Path::new(&dir).join(name), &shot.png).unwrap();
        }
        assert_eq!(shot.size.width, if i % 4 < 2 { 360 } else { 728 });
        assert_eq!(shot.size.photocopy, i >= 4);
        assert_eq!(shot.size.dark, i % 2 == 1);
        assert!((90..200).contains(&shot.size.height));
        assert_eq!(shot.errors, ["checked"]);
    }
    assert_ne!(shots[0].png, shots[1].png);
    for i in 0..4 {
        assert_ne!(shots[i].png, shots[i + 4].png);
    }
    for script in [
        "for(;;){}",
        "let heap=[]; for(;;) heap.push(new Array(100000).fill(1))",
    ] {
        let start = Instant::now();
        let result = pictures(&format!("<p>Limited</p><script>{script}</script>"), None).await;
        assert!(start.elapsed() < Duration::from_secs(32));
        if let Ok(shots) = result {
            assert!(shots.iter().all(|s| !s.errors.is_empty()));
        }
    }
}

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
        <div style="height:999999px">Hello</div><script>
        for(const fn of [()=>fetch('{url}/fetch'),()=>fetch('file:///etc/passwd'),()=>fetch('{url}/api/health'),
         ()=>open('{url}/window'),()=>location.assign('{url}/nav'),()=>navigator.serviceWorker.register('{url}/worker'),
         ()=>document.forms[0].submit(),()=>new WebSocket('ws://{}/socket')]){{try{{fn()}}catch{{}}}}
        console.error('finished');</script>"#,
        listener.local_addr().unwrap()
    );
    let (shots, second) = tokio::join!(biased; pictures(&hostile,None),pictures("test",None));
    assert_eq!(second.err(), Some("Another page is being drawn."));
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
    let diagram = r#"<svg width="250" height="90"><circle cx="45" cy="45" r="30" fill="var(--text)"/><path d="M75 45H190" stroke="var(--text)"/></svg><output id="x"></output><script>document.getElementById('x').textContent='Three days';console.error('checked')</script>"#;
    let shots = pictures(diagram, None).await.unwrap();
    assert_eq!(shots.len(), 4);
    for (i, shot) in shots.iter().enumerate() {
        use base64::Engine as _;
        println!(
            "DIAGRAM_{i}={}",
            base64::engine::general_purpose::STANDARD.encode(&shot.png)
        );
        assert_eq!(shot.size.width, if i < 2 { 360 } else { 728 });
        assert_eq!(shot.size.dark, i % 2 == 1);
        assert!((90..200).contains(&shot.size.height));
        assert_eq!(shot.errors, ["checked"]);
    }
    assert_ne!(shots[0].png, shots[1].png);
    for script in [
        "for(;;){}",
        "let heap=[]; for(;;) heap.push(new Array(100000).fill(1))",
    ] {
        let start = Instant::now();
        let result = pictures(&format!("<p>Limited</p><script>{script}</script>"), None).await;
        assert!(start.elapsed() < Duration::from_secs(22));
        if let Ok(shots) = result {
            assert!(shots.iter().all(|s| !s.errors.is_empty()));
        }
    }
}

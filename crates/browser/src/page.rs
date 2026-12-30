//! A throwaway renderer, never a BrowserManager session. The same offline viewer is shipped
//! with the apps. Its only substitutions are trusted constants and a base64 string.
use crate::{
    BrowserError, CdpClient, LaunchOptions, Result, build_chromium_launch_args,
    detect_browser_binary,
};
use base64::{Engine as _, engine::general_purpose::STANDARD};
use process_wrap::tokio::{CommandWrap, KillOnDrop};
use serde_json::json;
use std::{collections::HashSet, process::Stdio, time::Duration};
use sysinfo::{Pid, ProcessRefreshKind, ProcessesToUpdate, System};
use tokio::{
    io::{AsyncBufReadExt, BufReader},
    process::Command,
    sync::Semaphore,
    time::timeout,
};
use zerohead_core::PagePicture;

mod lifetime;
pub use lifetime::recover;

static SLOT: Semaphore = Semaphore::const_new(1);
const HEIGHT: u64 = 4000;
const VIEWER: &str = "https://page.invalid/";
// Summing RSS counts shared libraries once for each Chrome process.
const MAX_RSS: u64 = 2 * 1024 * 1024 * 1024;

pub struct Picture {
    pub size: PagePicture,
    pub png: Vec<u8>,
    pub errors: Vec<String>,
}

fn document(html: &str, dark: bool, photocopy: bool) -> String {
    let viewer = include_str!("../../../contract/page.html");
    #[cfg(test)]
    let viewer = tests::instrument(viewer);
    viewer
        .replace("%TOKENS%", include_str!("../../../design/tokens.css"))
        .replace(
            "%FONTS%",
            include_str!(concat!(env!("OUT_DIR"), "/page-fonts.css")),
        )
        .replace("%THEME%", if dark { "dark" } else { "light" })
        .replace("%LOOK%", if photocopy { "photocopy" } else { "ashfall" })
        .replace("%AUTHOR%", "")
        .replace("%SOURCE%", &STANDARD.encode(html))
}

fn failed() -> BrowserError {
    BrowserError::LaunchFailed("Cannot make a page picture.".into())
}

/// Bound total resident memory as well as the heaps (a canvas is not a JS allocation).
async fn watch_memory(pid: u32) -> Result<Vec<Picture>> {
    let mut clock = tokio::time::interval(Duration::from_millis(150));
    let mut system = System::new().map_err(|_| failed())?;
    loop {
        clock.tick().await;
        system = tokio::task::spawn_blocking(move || {
            system.refresh_processes_specifics(
                ProcessesToUpdate::All,
                true,
                // On Linux a task repeats its process's entire resident set.
                ProcessRefreshKind::nothing().without_tasks().with_memory(),
            );
            system
        })
        .await
        .map_err(|_| failed())?;
        let mut family = HashSet::from([Pid::from_u32(pid)]);
        loop {
            let before = family.len();
            for (id, p) in system.processes() {
                if p.parent().is_some_and(|parent| family.contains(&parent)) {
                    family.insert(*id);
                }
            }
            if before == family.len() {
                break;
            }
        }
        if family
            .iter()
            .filter_map(|id| system.process(*id))
            .map(|p| p.memory())
            .sum::<u64>()
            > MAX_RSS
        {
            return Err(BrowserError::PageMemoryLimit);
        }
    }
}

pub async fn pictures(
    html: &str,
    configured: Option<String>,
) -> std::result::Result<Vec<Picture>, &'static str> {
    let _slot = turn().await?;
    render(None, html, configured).await
}

pub struct Turn {
    _permit: tokio::sync::SemaphorePermit<'static>,
}

pub async fn turn() -> std::result::Result<Turn, &'static str> {
    timeout(Duration::from_secs(40), SLOT.acquire())
        .await
        .map_err(|_| "Waited 40 seconds for another page to finish drawing.")?
        .map(|permit| Turn { _permit: permit })
        .map_err(|_| "The page renderer stopped.")
}

impl Turn {
    pub async fn pictures(
        &self,
        home: &std::path::Path,
        html: &str,
        configured: Option<String>,
    ) -> std::result::Result<Vec<Picture>, &'static str> {
        render(Some(home), html, configured).await
    }
}

async fn render(
    home: Option<&std::path::Path>,
    html: &str,
    configured: Option<String>,
) -> std::result::Result<Vec<Picture>, &'static str> {
    timeout(Duration::from_secs(30), async {
        let binary =
            tokio::task::spawn_blocking(move || detect_browser_binary(configured.as_deref()))
                .await
                .ok()
                .and_then(std::result::Result::ok)
                .ok_or("No Chromium available.")?;
        check_platform(crate::discovery::is_wsl(), &binary.path)?;
        launch(home, &binary.path, html).await.map_err(|e| match e {
            BrowserError::PageProfile => {
                "Chromium did not use the private folder for this picture."
            }
            BrowserError::PageSandbox => "Chromium needs its sandbox to draw a page.",
            BrowserError::LaunchFailed(_) => "Chromium could not start.",
            BrowserError::PageMemoryLimit => "Chromium used too much memory.",
            BrowserError::InvalidArgument(_) => "Chromium did not measure the page.",
            BrowserError::CdpProtocol { .. } => "Chromium refused the offline viewer settings.",
            BrowserError::ConnectionClosed { .. } => "Chromium stopped before it finished drawing.",
            _ => "Chromium could not make a picture.",
        })
    })
    .await
    .unwrap_or(Err("Drawing the page took too long."))
}

fn check_platform(wsl: bool, binary: &str) -> std::result::Result<(), &'static str> {
    // A WSL path is not a Windows profile directory. Never risk a fallback profile.
    if wsl && crate::discovery::is_windows_exe(binary.as_ref()) {
        return Err(
            "A Windows browser cannot draw pages in WSL. Install Chromium in Linux or set its Linux path under Managed browser.",
        );
    }
    Ok(())
}

fn launch_args(profile: &str) -> Vec<String> {
    let options = LaunchOptions { headless:true, extra_args:[
        "--enable-automation", "--host-resolver-rules=MAP * ~NOTFOUND", "--disable-background-timer-throttling",
        "--proxy-server=http://0.0.0.0:0", "--proxy-bypass-list=<-loopback>",
        "--disable-quic", "--disable-notifications", "--disable-gpu", "--disable-breakpad",
        "--deny-permission-prompts", "--no-pings",
        "--disable-client-side-phishing-detection", "--disable-domain-reliability",
        "--disable-features=MediaRouter,OptimizationHints,AutofillServerCommunication,Translate",
        "--js-flags=--max-old-space-size=128", "--disable-dev-shm-usage",
    ].into_iter().map(String::from).collect() };
    build_chromium_launch_args(profile, &options)
}

fn sandbox_switches(args: &serde_json::Value) -> Result<()> {
    let flags = args["arguments"]
        .as_array()
        .ok_or(BrowserError::PageSandbox)?;
    if flags.is_empty()
        || flags.iter().any(|arg| {
            let Some(arg) = arg.as_str() else { return true };
            let flag = arg
                .trim_start_matches(['-', '/'])
                .split('=')
                .next()
                .unwrap_or_default();
            matches!(
                flag,
                "single-process" | "no-zygote" | "in-process-gpu" | "disable-web-security"
            ) || (flag.contains("sandbox")
                && (flag.starts_with("disable-") || flag.starts_with("no-")))
        })
    {
        return Err(BrowserError::PageSandbox);
    }
    Ok(())
}

async fn launch(home: Option<&std::path::Path>, binary: &str, html: &str) -> Result<Vec<Picture>> {
    let work = lifetime::Workspace::new(home)?;
    let mut cmd = Command::new(binary);
    cmd.args(launch_args(work.profile.to_str().ok_or_else(failed)?))
        .env("TMPDIR", &work.temp)
        .env("TEMP", &work.temp)
        .env("TMP", &work.temp)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::piped());
    #[cfg(windows)]
    cmd.creation_flags(0x0800_0000);
    let mut wrap = CommandWrap::from(cmd);
    wrap.wrap(KillOnDrop);
    #[cfg(unix)]
    wrap.wrap(process_wrap::tokio::ProcessGroup::leader());
    #[cfg(target_os = "linux")]
    wrap.wrap(process_wrap::tokio::PropagateThreadDeath::default());
    #[cfg(windows)]
    wrap.wrap(process_wrap::tokio::JobObject);
    let mut owned = lifetime::Child(wrap.spawn()?);
    let child = &mut owned.0;
    let pid = child.id().ok_or_else(failed)?;
    if home.is_some() {
        work.track(pid)?;
    }
    let stderr = child.inner_mut().stderr().take().ok_or_else(failed)?;
    let mut lines = BufReader::new(stderr).lines();
    let mut connection = None;
    let capture = async {
        let url = loop {
            let line = lines.next_line().await?.ok_or_else(failed)?;
            if let Some(url) = line
                .trim()
                .strip_prefix("DevTools listening on ws://127.0.0.1:")
            {
                break format!("ws://127.0.0.1:{url}");
            }
        };
        // Chrome announces the endpoint on stderr before flushing DevToolsActivePort.
        // Require both to agree before connecting, even on a policy-managed computer.
        timeout(Duration::from_secs(2), async {
            let mut check = tokio::time::interval(Duration::from_millis(25));
            while !work.matches(&url) {
                check.tick().await;
            }
        })
        .await
        .map_err(|_| BrowserError::PageProfile)?;
        // Keep the pipe flowing without collecting diagnostics from an untrusted page.
        let drain = async { while let Ok(Some(_)) = lines.next_line().await {} };
        let cdp = connection.insert(CdpClient::connect(&url).await?);
        tokio::select! {
            result = draw(cdp,html) => result,
            () = drain => Err(failed()),
        }
    };
    let result = tokio::select! {
        result = timeout(Duration::from_secs(26),capture) => result.unwrap_or_else(|_| Err(BrowserError::CdpTimeout{method:"draw".into()})),
        result = watch_memory(pid) => result,
    };
    if let Some(cdp) = connection {
        let _ = timeout(
            Duration::from_millis(500),
            cdp.send("Browser.close", json!({})),
        )
        .await;
        cdp.close().await;
        if let Ok(Ok(_)) = timeout(Duration::from_millis(750), child.wait()).await {
            return result;
        }
    }
    if child.id().is_some() {
        let _ = child.start_kill();
    }
    let _ = timeout(Duration::from_secs(1), child.wait()).await;
    result
}

async fn draw(cdp: &CdpClient, html: &str) -> Result<Vec<Picture>> {
    // Check the actual launch, including flags inserted by a distribution's wrapper.
    sandbox_switches(&cdp.send("Browser.getBrowserCommandLine", json!({})).await?)?;
    #[cfg(target_os = "linux")]
    check_linux_sandbox(cdp)
        .await
        .map_err(|_| BrowserError::PageSandbox)?;
    cdp.send("Browser.setDownloadBehavior", json!({"behavior":"deny"}))
        .await?;
    cdp.send("Browser.grantPermissions", json!({"permissions":[]}))
        .await?;
    let mut output = vec![];
    let mut previous: Option<serde_json::Value> = None;
    let initial = cdp.send("Target.getTargets", json!({})).await?;
    let mut first = initial["targetInfos"]
        .as_array()
        .and_then(|ts| {
            ts.iter()
                .find(|t| t["type"] == "page" && t["url"] == "about:blank")
        })
        .map(|t| t["targetId"].clone());
    for (photocopy, width) in [(false, 360), (false, 728), (true, 360), (true, 728)] {
        for dark in [false, true] {
            let target = if let Some(id) = first.take() {
                id
            } else {
                cdp.send("Target.createTarget", json!({"url":"about:blank"}))
                    .await?["targetId"]
                    .clone()
            };
            if let Some(old) = previous.replace(target.clone()) {
                cdp.send("Target.closeTarget", json!({"targetId":old}))
                    .await?;
            }
            let attached = cdp
                .send(
                    "Target.attachToTarget",
                    json!({"targetId":target,"flatten":true}),
                )
                .await?;
            let session = attached["sessionId"].as_str().ok_or_else(failed)?;
            let mut events = cdp.subscribe();
            let guard = async {
                let mut initial = true;
                loop {
                    let e = events.recv().await.map_err(|_| failed())?;
                    if e.session_id.as_deref() != Some(session) {
                        continue;
                    }
                    match e.method.as_str() {
                        // Give the outer viewer a committed site before it creates an opaque
                        // iframe. No request is ever continued, not even this navigation.
                        "Fetch.requestPaused"
                            if initial
                                && e.params["resourceType"] == "Document"
                                && e.params["request"]["url"] == VIEWER =>
                        {
                            initial = false;
                            cdp.send_to_session(session, "Fetch.fulfillRequest", json!({
                                "requestId": e.params["requestId"], "responseCode": 200,
                                "responseHeaders": [{"name":"Content-Type","value":"text/html; charset=utf-8"},{"name":"Cache-Control","value":"no-store"}],
                                "body": STANDARD.encode(document(html,dark,photocopy))
                            })).await?;
                        }
                        "Fetch.requestPaused" => {
                            cdp.send_to_session(session,"Fetch.failRequest", json!({"requestId":e.params["requestId"],"errorReason":"BlockedByClient"})).await?;
                        }
                        "Page.javascriptDialogOpening" | "Page.windowOpen" => return Err(failed()),
                        _ => {}
                    }
                }
            };
            let picture = tokio::select! { p = shot(cdp,session,width,dark,photocopy) => p?, err = guard => err? };
            output.push(picture);
        }
    }
    Ok(output)
}

// Linux Chromium publishes a positive assessment of the namespace/setuid and seccomp
// layers. Read it in its own tab before handing any document to the browser.
#[cfg(target_os = "linux")]
async fn check_linux_sandbox(cdp: &CdpClient) -> Result<()> {
    let target = cdp
        .send("Target.createTarget", json!({"url":"about:blank"}))
        .await?["targetId"]
        .clone();
    let attached = cdp
        .send(
            "Target.attachToTarget",
            json!({"targetId":target,"flatten":true}),
        )
        .await?;
    let session = attached["sessionId"].as_str().ok_or_else(failed)?;
    cdp.send_to_session(session, "Page.enable", json!({}))
        .await?;
    navigate(cdp, session, "chrome://sandbox/").await?;
    let assessment = cdp
        .send_to_session(
            session,
            "Runtime.evaluate",
            json!({
                "expression":"document.body.innerText.includes('You are adequately sandboxed')",
                "returnByValue":true
            }),
        )
        .await?;
    if assessment["result"]["value"] != true {
        return Err(BrowserError::PageSandbox);
    }
    cdp.send("Target.closeTarget", json!({"targetId":target}))
        .await?;
    Ok(())
}

async fn navigate(cdp: &CdpClient, session: &str, address: &str) -> Result<()> {
    let mut events = cdp.subscribe();
    let nav = cdp
        .send_to_session(session, "Page.navigate", json!({"url":address}))
        .await?;
    if nav.get("errorText").is_some() {
        return Err(failed());
    }
    loop {
        let event = events.recv().await.map_err(|_| failed())?;
        if event.session_id.as_deref() == Some(session) && event.method == "Page.loadEventFired" {
            return Ok(());
        }
    }
}

async fn shot(
    cdp: &CdpClient,
    session: &str,
    width: u32,
    dark: bool,
    photocopy: bool,
) -> Result<Picture> {
    let send = |method: &'static str, params| cdp.send_to_session(session, method, params);
    send("Page.enable", json!({})).await?;
    send("Network.enable", json!({})).await?;
    send("Network.setBypassServiceWorker", json!({"bypass":true})).await?;
    send(
        "Network.emulateNetworkConditions",
        json!({"offline":true,"latency":0,"downloadThroughput":0,"uploadThroughput":0}),
    )
    .await?;
    send("Fetch.enable", json!({"patterns":[{"urlPattern":"*"}]})).await?;
    let resize = |height| {
        send(
            "Emulation.setDeviceMetricsOverride",
            json!({"width":width,"height":height,"deviceScaleFactor":1,"mobile":false}),
        )
    };
    resize(480).await?;
    send(
        "Emulation.setDefaultBackgroundColorOverride",
        json!({"color":{"r":0,"g":0,"b":0,"a":0}}),
    )
    .await?;
    send("Emulation.setEmulatedMedia",json!({"features":[{"name":"prefers-color-scheme","value":if dark {"dark"} else {"light"}}]})).await?;
    navigate(cdp, session, VIEWER).await?;
    let ready = send(
        "Runtime.evaluate",
        json!({"expression":"window.pageReady","awaitPromise":true,"returnByValue":true}),
    )
    .await?;
    let value = &ready["result"]["value"];
    #[cfg(test)]
    tests::press(cdp, session, value).await?;
    let height = value["height"]
        .as_u64()
        .ok_or_else(|| BrowserError::InvalidArgument("height".into()))?
        .clamp(1, HEIGHT) as u32;
    let errors = serde_json::from_value(value["errors"].clone())?;
    resize(height).await?;
    let result = send(
        "Page.captureScreenshot",
        json!({"format":"png","fromSurface":true,"captureBeyondViewport":true,"clip":{"x":0,"y":0,"width":width,"height":height,"scale":1}}),
    )
    .await?;
    let png = STANDARD
        .decode(result["data"].as_str().ok_or_else(failed)?)
        .map_err(|_| failed())?;
    if png.len() > 12 * 1024 * 1024 || crate::image_dimensions(&png) != Some((width, height)) {
        return Err(BrowserError::InvalidArgument("picture size".into()));
    }
    Ok(Picture {
        size: PagePicture {
            width,
            height,
            dark,
            photocopy,
        },
        png,
        errors,
    })
}

#[cfg(test)]
mod tests;

use super::*;

// A test-only observer in the browser. The shipped viewer exposes no DOM bridge.
tokio::task_local! { static TABS: (); }
tokio::task_local! { static DIAGRAM: (); }
tokio::task_local! { static TAPPED: (); }
tokio::task_local! { static SHIPPING: std::cell::RefCell<Vec<serde_json::Value>>; }
tokio::task_local! { static QUESTION: (bool, std::cell::RefCell<Vec<serde_json::Value>>); }

pub(super) fn instrument(viewer: &str) -> String {
    if QUESTION.try_with(|_| ()).is_ok() {
        // Stay on the viewer and only note what it would have opened.
        let noted = viewer.replace("location.assign(url.href)", "window.went = url.href");
        assert_ne!(noted, viewer);
        return noted;
    }
    if SHIPPING.try_with(|_| ()).is_ok() {
        let outer = r#"
          window.quote = new Promise(resolve => addEventListener('message', e => {
            if (e.data?.quote) resolve(e.data.quote);
          }));
        "#;
        let inner = r#"
          const field = id => document.getElementById(id);
          new MutationObserver(() => {
            if (field('total')?.textContent) parent.postMessage({quote:[
              field('regular').checked, field('rush').checked, field('total').textContent,
              field('rush').name === 'zerohead-choice-delivery', !field('total').hasAttribute('name')
            ]}, '*');
          }).observe(document, {childList:true, subtree:true});
        "#;
        return viewer.replace(
            "function draw(source) {",
            &format!("{outer}\nfunction draw(source) {{\n{inner}"),
        );
    }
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
    assert_eq!(shots.len(), 8);
    for shot in shots {
        assert!(shot.errors.is_empty(), "{:?}", shot.errors);
        if let Some(dir) = std::env::var_os("ZEROHEAD_SCREENSHOTS") {
            let theme = if shot.size.dark { "dark" } else { "light" };
            let look = if shot.size.photocopy {
                "photocopy"
            } else {
                "ashfall"
            };
            let name = format!("diagram-{look}-{}-{theme}.png", shot.size.width);
            std::fs::write(std::path::Path::new(&dir).join(name), &shot.png).unwrap();
        }
    }
}

pub(super) async fn press(cdp: &CdpClient, session: &str, value: &serde_json::Value) -> Result<()> {
    if QUESTION.try_with(|_| ()).is_ok() {
        let seen = if TAPPED.try_with(|_| ()).is_ok() {
            tapped(cdp, session).await?
        } else {
            question(cdp, session).await?
        };
        QUESTION.with(|(_, all)| all.borrow_mut().push(seen));
        return Ok(());
    }
    if SHIPPING.try_with(|_| ()).is_ok() {
        for kind in ["mousePressed", "mouseReleased"] {
            cdp.send_to_session(
                session,
                "Input.dispatchMouseEvent",
                json!({"type":kind,"button":"left","clickCount":1,"x":16,"y":16}),
            )
            .await?;
        }
        let quote = cdp
            .send_to_session(
                session,
                "Runtime.evaluate",
                json!({"expression":"window.quote","awaitPromise":true,"returnByValue":true}),
            )
            .await?;
        SHIPPING.with(|values| values.borrow_mut().push(quote["result"]["value"].clone()));
        return Ok(());
    }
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

// F1: an ordinary choice of delivery speed should change the price, not select both speeds.
#[tokio::test]
async fn review_page_radio_group_and_price_follow_the_same_press() {
    if !cfg!(target_os = "linux") || std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let page = r#"<style>input{margin:0;width:32px;height:32px;vertical-align:top}</style>
      <label><input type="radio" name="delivery" id="rush">Rush</label>
      <label><input type="radio" name="delivery" id="regular" checked>Regular</label>
      <output id="total" name="body"></output><script>
        const el = id => document.getElementById(id);
        el('rush').onchange = () => {
          el('total').textContent = el('regular').checked ? '5' : '15';
        };
      </script>"#;
    SHIPPING
        .scope(Default::default(), async {
            let shots = pictures(page, None).await.unwrap();
            assert_eq!(shots.len(), 8);
            for shot in shots {
                assert!(shot.errors.is_empty(), "{:?}", shot.errors);
            }
            SHIPPING.with(|values| {
                assert_eq!(
                    *values.borrow(),
                    vec![json!([false, true, "15", true, true]); 8]
                );
            });
        })
        .await;
}

// F2: when options are rebuilt the selected price is immediately used to calculate the total.
#[tokio::test]
async fn review_page_price_uses_the_selected_option_after_rebuilding_the_menu() {
    if !cfg!(target_os = "linux") || std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let page = r#"<select id="price"><option value="5">Regular</option></select>
      <div id="holder"><button id="old">Old choice</button></div><output id="total"></output><script>
        const price = document.getElementById('price');
        price.innerHTML = '<option value="15" selected>Rush</option>';
        const total = Number(price.value) * 2;
        document.getElementById('total').textContent = total;
        if (total !== 30) console.error('Two rush orders should cost 30, got ' + total);
        price.value = '999';
        if (price.value !== '') console.error('An unknown option retained the old value');
        price.innerHTML = '<option>Small</option><option>Large</option>';
        if (price.value !== 'Small') console.error('Expected first option text');
        price.textContent = '';
        if (price.value !== '') console.error('Cleared menu retained a price');
        const el = id => document.getElementById(id);
        const old = el('old');
        old.onclick = () => console.error('Stale listener');
        el('holder').innerHTML = '<select id="size"><option value="10">Small</option><option selected value="20">Large</option></select><input type="checkbox" checked id="extra" value="7"><input id="qty" type="range" min="1" max="5" value="9" disabled><button id="old">New choice</button>';
        old.textContent = 'Detached';
        if (el('old') === old || el('old').onclick || el('old').textContent !== 'New choice') console.error('Reused an old control');
        if (el('size').value !== '20' || !el('extra').checked || el('extra').value !== '7') console.error('Wrong rebuilt price');
        const qty = el('qty');
        if (qty.value !== '5' || !qty.disabled) console.error('Initial range');
        qty.disabled = false; qty.max = 3;
        if (qty.value !== '3' || qty.disabled) console.error('Updated range');
        qty.value = '-1'; qty.setAttribute('min','2');
        if (qty.value !== '2') console.error('Lower bound');
        el('holder').innerHTML = '<select id="size"><option>New</option></select>';
        if (el('size').value !== 'New' || el('qty')) console.error('Retained removed children');
      </script>"#;
    let shots = pictures(page, None).await.unwrap();
    assert_eq!(shots.len(), 8);
    for shot in shots {
        assert!(shot.errors.is_empty(), "{:?}", shot.errors);
    }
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
            let look = if p.size.photocopy {
                "photocopy"
            } else {
                "ashfall"
            };
            let name = format!("tabs-{look}-{}-{theme}.png", p.size.width);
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

/// Where the question about an address stands, once it is open and drawn with its own letters.
const ASKED: &str = r#"new Promise(done => {
  const box = document.querySelector('dialog');
  setTimeout(() => done({late:'no question'}), 3000);
  const look = async () => {
    if (!box.open) return;
    await document.fonts.ready;
    await new Promise(drawn => requestAnimationFrame(() => requestAnimationFrame(drawn)));
    const at = box.getBoundingClientRect(), address = box.querySelector('[dir]').getBoundingClientRect();
    const open = box.querySelectorAll('button')[1].getBoundingClientRect();
    done({x:open.x+open.width/2, y:open.y+open.height/2, above:Math.max(0,Math.round(at.top-address.top)),
      host:box.querySelector('strong').textContent, scroll:box.querySelector('[dir]').scrollTop,
      disabled:box.querySelectorAll('button')[1].disabled,
      hidden:(host => {
        // How far the last letters of the host are below its box.
        const end = document.createRange();
        end.setStart(host.firstChild, host.textContent.length - 1);
        end.setEnd(host.firstChild, host.textContent.length);
        return Math.round(end.getBoundingClientRect().top - host.getBoundingClientRect().bottom);
      })(box.querySelector('strong')),
      box:[Math.round(at.top),Math.round(at.bottom)], address:Math.round(address.height), high:innerHeight});
  };
  look();
  new MutationObserver(look).observe(box,{attributes:true});
})"#;

/// Two frames, or the end of a second. A hand needs far longer between two presses.
const DRAWN: &str = r#"new Promise(done => {
  setTimeout(done, 1000);
  requestAnimationFrame(() => requestAnimationFrame(done));
}).then(() => null)"#;

/// On a phone of 360 by 640: presses the link and reads the question. For a double press it then
/// goes back and presses twice where the question has its second button.
async fn question(cdp: &CdpClient, session: &str) -> Result<serde_json::Value> {
    let evaluate = async |expression: &str| -> Result<serde_json::Value> {
        let params = json!({"expression":expression,"awaitPromise":true,"returnByValue":true});
        let read = cdp
            .send_to_session(session, "Runtime.evaluate", params)
            .await?;
        Ok(read["result"]["value"].clone())
    };
    let click = async |x: &serde_json::Value, y: &serde_json::Value, count: u32| -> Result<()> {
        for kind in ["mousePressed", "mouseReleased"] {
            let params = json!({"type":kind,"button":"left","clickCount":count,"x":x,"y":y});
            cdp.send_to_session(session, "Input.dispatchMouseEvent", params)
                .await?;
        }
        Ok(())
    };
    let phone = json!({"width":360,"height":640,"deviceScaleFactor":1,"mobile":false});
    cdp.send_to_session(session, "Emulation.setDeviceMetricsOverride", phone)
        .await?;
    click(&json!(10), &json!(10), 1).await?;
    let asked = evaluate(ASKED).await?;
    if !QUESTION.with(|(twice, _)| *twice) {
        return Ok(asked);
    }
    evaluate("document.querySelector('dialog').close()").await?;
    evaluate(DRAWN).await?;
    click(&asked["x"], &asked["y"], 1).await?;
    let again = evaluate(ASKED).await?;
    click(&asked["x"], &asked["y"], 2).await?;
    evaluate(DRAWN).await?;
    let went = evaluate("window.went ?? null").await?;
    evaluate("document.querySelector('dialog').close()").await?;
    Ok(json!({"asked":asked,"again":again,"went":went}))
}

async fn asked_about(address: &str, twice: bool) -> Vec<serde_json::Value> {
    let page = format!(
        r#"<a style="position:fixed;inset:0;width:100%;height:100%" href="{address}">Press twice to start</a>"#
    );
    QUESTION
        .scope((twice, Default::default()), async {
            pictures(&page, None).await.unwrap();
            QUESTION.with(|(_, all)| all.borrow().clone())
        })
        .await
}

// PAGE2-1: a page asks for a double click where the question will stand. The second half of it
// answers a question that nobody has read.
#[tokio::test]
async fn review2_the_second_half_of_a_double_press_opens_no_address() {
    if !cfg!(target_os = "linux") || std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let seen = asked_about("https://example.org/", true).await;
    assert!(!seen.is_empty());
    for one in seen {
        assert!(one["again"]["late"].is_null(), "no question: {one}");
        assert_eq!(one["again"]["disabled"], true);
        assert_eq!(one["went"], json!(null), "opened without being read: {one}");
    }
}

// PAGE2-2: the question puts the focus on its first button, which scrolls a long address up. What
// stands on a phone then is its middle: neither the question nor where the address leads.
#[tokio::test]
async fn review2_a_long_address_is_shown_from_its_beginning() {
    if !cfg!(target_os = "linux") || std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let address = format!(
        "https://example.org/{}/https://www.zerohead.app/",
        "-".repeat(1900)
    );
    let seen = asked_about(&address, false).await;
    assert!(!seen.is_empty());
    for one in seen {
        assert!(one["late"].is_null(), "no question: {one}");
        assert_eq!(one["host"], "example.org");
        assert_eq!(one["scroll"], 0);
        assert!(one["box"][1].as_f64().unwrap() <= 640.0);
        assert_eq!(
            one["above"], 0,
            "pixels of the address above the box: {one}"
        );
    }
}

// PAGE3-3: the host has a line of its own, which scrolls when it is long. It starts at its
// beginning, but whose address it is stands at its end, and a phone shows no scroll bar.
#[tokio::test]
async fn review3_the_end_of_a_long_host_is_on_the_screen() {
    if !cfg!(target_os = "linux") || std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    // As long as a name on the internet can be: 253 letters, and at most 63 in one part.
    let part = "w".repeat(55);
    let host = format!("www.zerohead.app.{part}.{part}.{part}.{part}.example.org");
    assert!(host.len() <= 253, "{}", host.len());
    let seen = asked_about(&format!("https://{host}/"), false).await;
    assert!(!seen.is_empty());
    for one in seen {
        assert!(one["late"].is_null(), "no question: {one}");
        assert_eq!(one["host"], json!(host));
        println!("{one}");
        assert!(
            one["hidden"].as_f64().unwrap() < 0.0,
            "the last letters start below the box of the host: {one}"
        );
    }
}

/// On a phone: presses the link once, and then goes on tapping where the second button stands.
async fn tapped(cdp: &CdpClient, session: &str) -> Result<serde_json::Value> {
    let evaluate = async |expression: &str| -> Result<serde_json::Value> {
        let params = json!({"expression":expression,"awaitPromise":true,"returnByValue":true});
        let read = cdp
            .send_to_session(session, "Runtime.evaluate", params)
            .await?;
        Ok(read["result"]["value"].clone())
    };
    let tap = async |x: &serde_json::Value, y: &serde_json::Value| -> Result<()> {
        for (kind, points) in [
            ("touchStart", json!([{"x":x,"y":y}])),
            ("touchEnd", json!([])),
        ] {
            let params = json!({"type":kind,"touchPoints":points});
            cdp.send_to_session(session, "Input.dispatchTouchEvent", params)
                .await?;
        }
        Ok(())
    };
    let phone = json!({"width":360,"height":640,"deviceScaleFactor":1,"mobile":true});
    cdp.send_to_session(session, "Emulation.setDeviceMetricsOverride", phone)
        .await?;
    let touch = json!({"enabled":true,"maxTouchPoints":1});
    cdp.send_to_session(session, "Emulation.setTouchEmulationEnabled", touch)
        .await?;
    tap(&json!(10), &json!(10)).await?;
    let asked = evaluate(ASKED).await?;
    let mut taps = 0;
    let mut went = evaluate("window.asked = performance.now(), window.went ?? null").await?;
    // At most two seconds of taps, one in about eight frames.
    while went.is_null() && evaluate("performance.now() - asked < 2000").await? == json!(true) {
        tap(&asked["x"], &asked["y"]).await?;
        taps += 1;
        for _ in 0..4 {
            evaluate(DRAWN).await?;
        }
        went = evaluate("window.went ?? null").await?;
    }
    let after = evaluate("Math.round(performance.now() - asked)").await?;
    evaluate("document.querySelector('dialog').close()").await?;
    Ok(json!({"asked":asked,"taps":taps,"after":after,"went":went}))
}

// PAGE3-1: the button is ready 700 ms after the question was drawn, also while somebody is still
// tapping there. A page that asks for quick taps ("tap as fast as you can") gets its address opened.
#[tokio::test]
async fn review3_quick_taps_that_go_on_open_no_address() {
    if !cfg!(target_os = "linux") || std::env::var_os("GITHUB_ACTIONS").is_none() {
        return;
    }
    let seen = TAPPED
        .scope((), asked_about("https://example.org/", false))
        .await;
    assert!(!seen.is_empty());
    for one in &seen {
        assert!(one["asked"]["late"].is_null(), "no question: {one}");
        assert!(one["taps"].as_u64().unwrap() > 3, "{one}");
    }
    assert!(
        seen.iter().all(|one| one["went"].is_null()),
        "opened while the taps went on: {seen:#?}"
    );
}

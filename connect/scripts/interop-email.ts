import { createHmac, randomBytes, randomUUID } from "node:crypto";
import fs from "node:fs";
import { mkdtemp, rm } from "node:fs/promises";
import http from "node:http";
import { createRequire } from "node:module";
import { tmpdir } from "node:os";
import path from "node:path";
import {
  assert,
  bearerFromCookie,
  connectDir,
  repoRoot,
  startResendStandIn,
  startService,
  until,
} from "./interop-support.js";

/* eslint-disable @typescript-eslint/no-explicit-any */
type Page = any;
const { chromium } = createRequire(path.join(repoRoot, "site", "package.json"))("playwright") as {
  chromium: { launch(options: object): Promise<any> };
};

const VIEWPORTS = [
  { name: "phone", width: 360, height: 740 },
  { name: "desktop", width: 1280, height: 800 },
] as const;

const SCREENSHOT_DIRS = [
  path.join(connectDir, "interop-screenshots"),
  ...(process.env["ZEROHEAD_E2E_SCREENSHOT_COPY_DIR"] ? [process.env["ZEROHEAD_E2E_SCREENSHOT_COPY_DIR"]] : []),
];

const REPORT_VIOLATIONS = `
  document.addEventListener("securitypolicyviolation", (event) => {
    window.__reportViolation(location.pathname + ": " + event.violatedDirective + " blocked " + (event.blockedURI || "inline"));
  });
`;

const passed: string[] = [];
const watched: Array<{ name: string; page: Page }> = [];
async function check(name: string, step: () => Promise<void>): Promise<void> {
  try {
    await step();
  } catch (err) {
    let seen = "";
    for (const { name: who, page } of watched) {
      const text = await page.evaluate("document.body.innerText.slice(0, 600)").catch(() => "");
      const buffer = await page.screenshot({}).catch(() => null);
      if (buffer) fs.writeFileSync(path.join(SCREENSHOT_DIRS[0]!, `FAILED-email-${who}.png`), buffer);
      seen += `\n  ${who} page text: ${String(text).replace(/\s+/g, " ")}`;
    }
    throw new Error(`FAILED: ${name}\n  ${err instanceof Error ? err.message : String(err)}${seen}`);
  }
  passed.push(name);
  console.log(`  ok  ${name}`);
}

const LINK = /\/confirm-email#t=([A-Za-z0-9_-]{43})/;

async function main(): Promise<void> {
  const tmp = await mkdtemp(path.join(tmpdir(), "zerohead-connect-email-"));
  const cleanups: Array<() => Promise<void>> = [() => rm(tmp, { recursive: true, force: true })];
  const cleanup = async () => {
    for (const step of cleanups.splice(0).reverse()) await step().catch(() => undefined);
  };
  for (const signal of ["SIGINT", "SIGTERM"] as const) {
    process.once(signal, () => void cleanup().finally(() => process.exit(130)));
  }
  for (const dir of SCREENSHOT_DIRS) fs.mkdirSync(dir, { recursive: true });
  try {
    await scenario(tmp, cleanups);
  } finally {
    await cleanup();
  }
  console.log(`\nemail stage: all ${passed.length} checks passed, everything stopped`);
}

async function scenario(tmp: string, cleanups: Array<() => Promise<void>>): Promise<void> {
  // Made up now, and gone with this run.
  const apiKey = ["made", "up", "key", randomUUID()].join("-");
  const webhookSecret = `whsec_${randomBytes(24).toString("base64")}`;
  const segmentId = randomUUID();
  const from = "zerohead <news@interop.test>";
  const resend = await startResendStandIn(apiKey, cleanups);

  console.log("starting the service in the local Workers runtime, with the stand-in as Resend");
  const { origin, proxy } = await startService(tmp, cleanups, [
    `RESEND_API_KEY=${apiKey}`,
    `RESEND_WEBHOOK_SECRET=${webhookSecret}`,
    `RESEND_FROM='${from}'`,
    `RESEND_SEGMENT_ID=${segmentId}`,
    `RESEND_API_URL=${resend.url}`,
  ]);

  const browser = await chromium.launch({ headless: true, channel: "chromium" });
  cleanups.push(() => browser.close());
  let addresses = 0;
  const speaksFor = () => ({ "cf-connecting-ip": `198.51.100.${(addresses += 1)}` });

  /** What the stand-in got about one address. */
  const emailsTo = (email: string) => resend.calls.filter((c) => c.method === "POST" && c.path === "/emails" && c.body?.to === email);
  const contactCalls = (email: string) =>
    resend.calls.filter((c) => (c.path === "/contacts" && c.body?.email === email) || c.path.startsWith(`/contacts/${email}`));

  for (const viewport of VIEWPORTS) await pass(viewport);
  await webhook();

  async function pass({ name, width, height }: typeof VIEWPORTS[number]) {
    const email = `reader-${randomUUID()}@interop.test`, password = randomUUID();
    const headers = { origin, "content-type": "application/json", ...speaksFor() };
    const signup = await fetch(`${origin}/api/auth/sign-up/email`, {
      method: "POST", headers, body: JSON.stringify({ name: "Owner", email, password, marketing_opt_in: true }),
    });
    assert(signup.ok, `sign-up: ${signup.status}`);
    const session = { ...headers, authorization: `Bearer ${bearerFromCookie(signup)}` };
    const choice = async () => (await (await fetch(`${origin}/v1/me/marketing`, { headers: session })).json() as {marketing: {status: string}}).marketing.status;
    const page: Page = await browser.newPage({ viewport: { width, height } });
    watched.push({ name, page });
    const problems: string[] = [];
    await page.exposeFunction("__reportViolation", (what: string) => problems.push(what));
    await page.addInitScript(REPORT_VIOLATIONS);
    page.on("pageerror", (err: Error) => problems.push(err.message));
    await page.route("**/*", (route: any) => {
      if (new URL(route.request().url()).origin === origin) return route.continue();
      problems.push("foreign request");
      return route.abort();
    });
    await check(`${name}: the old mail link asks first, works once and permits opting out`, async () => {
      await until("the confirmation email", 30_000, () => emailsTo(email).length > 0);
      const mail = emailsTo(email)[0]!;
      const token = LINK.exec(String(mail.body.text))?.[1];
      assert(token && mail.idempotencyKey && mail.body.from === from, "missing email details");
      const resendAgain = await fetch(`${origin}/v1/me/marketing/resend`, { method: "POST", headers: session, body: "{}" });
      assert(resendAgain.status === 429 && emailsTo(email).length === 1, "the email was sent twice");
      const link = `${origin}/confirm-email#t=${token}`;
      const confirmations = () => proxy.requests.filter(r => r.path === "/v1/marketing/confirm" && r.requestBody.includes(token));
      for (const again of [false, true]) {
        await page.goto(link);
        const button = page.getByRole("button", { name: "Yes, email me news" });
        await button.waitFor();
        assert(page.url() === `${origin}/confirm-email`, "the fragment remained in the address");
        if (!again) {
          assert(await choice() === "pending" && !contactCalls(email).length && !confirmations().length, "opening confirmed the email");
          await page.screenshot({ path: path.join(SCREENSHOT_DIRS[0]!, `confirm-${name}.png`) });
        }
        await button.click();
        await page.getByRole("status").filter({ hasText: again ? "already confirmed" : "get news about zerohead" }).waitFor();
        assert(confirmations().length === (again ? 2 : 1) && await choice() === "on", "unexpected confirmation");
      }
      await until("one contact", 30_000, () => contactCalls(email).some(c => c.method === "POST"));
      const posts = contactCalls(email).filter(c => c.method === "POST");
      assert(posts.length === 1 && posts[0]!.body.unsubscribed === false && JSON.stringify(posts[0]!.body).includes(segmentId), "wrong contact");
      const off = await fetch(`${origin}/v1/me/marketing`, { method: "PUT", headers: session, body: JSON.stringify({ opt_in: false }) });
      assert(off.ok && await choice() === "off", "opt-out failed");
      await until("contact removal", 30_000, () => contactCalls(email).some(c => c.method === "DELETE"));
    });
    await check(`${name}: browser sign-in and device-code approval`, async () => {
      const code = await fetch(`${origin}/api/auth/device/code`, { method: "POST", headers, body: JSON.stringify({client_id:"zerohead-server", scope:"computer:link"}) });
      const {user_code} = await code.json() as {user_code: string};
      assert(user_code, "no device code");
      await page.goto(`${origin}/device?user_code=${user_code}`);
      await page.fill("#email", email);
      await page.fill("#password", password);
      await page.click("#signin-form button");
      await page.click("#lookup-form button");
      await page.getByText(/Status: pending/).waitFor();
      const answer = await page.evaluate("fetch('/api/auth/get-session').then(r=>r.text())");
      assert(answer.includes(email) && !answer.includes('"token"'), "bad browser session");
      await page.click("#approve-btn");
      await page.getByText("Approved. You can return").waitFor();
      await page.goto(`${origin}/chats/older/thread`);
      await page.getByRole("link", {name: "Download zerohead"}).waitFor();
      assert(!problems.length, problems.join("; "));
    });
    await page.close();
    watched.length = 0;
  }

  await check("a cached window releases its cache and reloads without losing its draft", async () => {
    // Simulate one pre-upgrade visit. After it takes control, serve the real
    // Worker's responses including all headers, without intercepting SW requests in Playwright.
    let old = true;
    const fixture = process.env["ZEROHEAD_HOSTED_FIXTURE"];
    const assets = new Map<string, Buffer>();
    if (fixture) {
      for (const name of fs.readdirSync(fixture, { recursive: true, encoding: "utf8" })) {
        const file = path.join(fixture, name);
        if (fs.statSync(file).isFile()) assets.set(`/${name}`, fs.readFileSync(file));
      }
      assert(assets.has("/sw.js") && assets.has("/index.html"), "missing 0.41.0 hosted files");
    }
    const site = http.createServer(async (req, res) => {
      if (old && fixture) {
        const pathname = new URL(req.url!, "http://localhost").pathname;
        const name = pathname === "/" || pathname === "/tasks" ? "/index.html" : pathname;
        const bytes = assets.get(name);
        if (!bytes) return void res.writeHead(404).end();
        const types: Record<string, string> = {
          ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".woff2": "font/woff2",
          ".webp": "image/webp", ".png": "image/png", ".svg": "image/svg+xml", ".webmanifest": "application/manifest+json",
        };
        res.writeHead(200, {"content-type": types[path.extname(name)] ?? "application/octet-stream", "cache-control":"no-store"}).end(bytes);
      } else if (old && req.url === "/sw.js") {
        res.writeHead(200, {"content-type":"text/javascript", "cache-control":"no-store"}).end(`
          self.addEventListener('install', e=>e.waitUntil(caches.open('old-app').then(c=>c.put('/tasks',new Response('cached app',{headers:{'content-type':'text/html'}})))));
          self.addEventListener('activate',e=>e.waitUntil(self.clients.claim()));
          self.addEventListener('fetch',e=>e.respondWith(caches.match(e.request).then(hit=>hit||fetch(e.request))));`);
      } else if (old) res.writeHead(200, {"content-type":"text/html"}).end("<title>Old app</title>");
      else {
        const response = await fetch(`${origin}${req.url}`, { headers: { "accept-encoding": "identity" } });
        const headers: Record<string, string> = {};
        response.headers.forEach((value, key) => { headers[key] = value; });
        delete headers["transfer-encoding"];
        delete headers["content-encoding"];
        delete headers["content-length"];
        res.writeHead(response.status, headers).end(await response.text());
      }
    });
    await new Promise<void>(done => site.listen(0, "127.0.0.1", done));
    cleanups.push(async () => { site.closeAllConnections(); site.close(); });
    const local = `http://127.0.0.1:${(site.address() as import("node:net").AddressInfo).port}`;
    const page = await browser.newPage();
    await page.goto(local);
    await page.evaluate(`localStorage.setItem('draft','keep'); navigator.serviceWorker.register('/sw.js').then(()=>navigator.serviceWorker.ready).then(()=>true)`);
    await page.goto(`${local}/tasks`);
    if (fixture) {
      await page.waitForFunction(`async () => navigator.serviceWorker.controller && (await caches.keys()).length > 0`);
      assert(await page.evaluate(`caches.match('/index.html', {ignoreSearch:true}).then(hit=>!hit)`), "hosted HTML was precached");
    } else await page.getByText("cached app").waitFor();
    old = false;
    if (fixture) await page.reload({ waitUntil: "commit" });
    else await page.evaluate("navigator.serviceWorker.ready.then(r=>{void r.update()})");
    await page.getByText("zerohead has a new app").waitFor();
    await page.waitForFunction(`async () => !(await caches.keys()).length`);
    if (!fixture) assert(await page.evaluate(`navigator.serviceWorker.getRegistration().then(r=>!r)`), "worker survived");
    assert(await page.evaluate(`localStorage.getItem('draft')==='keep'`), "draft disappeared");
    if (fixture) console.log("  ok  0.41.0 hosted app: download page after one reload, cache cleared, draft kept");
    await page.close();
  });

  /** An unsubscribe at Resend, signed the way Svix signs, unticks the box; a wrong signature does nothing. */
  async function webhook() {
    console.log("\n== the webhook ==");
    watched.length = 0;
    const email = `reader-${randomUUID()}@interop.test`;
    // This runtime's fetch sends Fetch Metadata, as a browser does, so it gives the service's Origin.
    const harness = { "content-type": "application/json", "x-interop-harness": "1", origin };
    const signUp = await fetch(`${origin}/api/auth/sign-up/email`, {
      method: "POST",
      headers: { ...harness, ...speaksFor() },
      body: JSON.stringify({ name: "Reader", email, password: randomUUID(), marketing_opt_in: true }),
    });
    assert(signUp.status === 200, `the sign-up answered ${signUp.status}`);
    const session = { ...harness, authorization: `Bearer ${bearerFromCookie(signUp)}` };
    const choice = async () =>
      ((await (await fetch(`${origin}/v1/me/marketing`, { headers: session })).json()) as { marketing: { status: string } }).marketing.status;
    /** A webhook call as a server makes it: no Origin, no Fetch Metadata, only the signature. */
    const send = (id: string, body: string, secret: string) => {
      const timestamp = String(Math.floor(Date.now() / 1000));
      const key = Buffer.from(secret.replace(/^whsec_/, ""), "base64");
      const signature = createHmac("sha256", key).update(`${id}.${timestamp}.${body}`).digest("base64");
      return new Promise<{ status: number; body: any }>((resolve, reject) => {
        const request = http.request(
          `${origin}/webhooks/resend`,
          {
            method: "POST",
            headers: {
              "content-type": "application/json",
              "content-length": Buffer.byteLength(body),
              "x-interop-harness": "1",
              "svix-id": id,
              "svix-timestamp": timestamp,
              "svix-signature": `v1,${signature}`,
            },
          },
          (response) => {
            const chunks: Buffer[] = [];
            response.on("data", (chunk: Buffer) => chunks.push(chunk));
            response.on("end", () => {
              const text = Buffer.concat(chunks).toString("utf8");
              let parsed: unknown = null;
              try {
                parsed = JSON.parse(text);
              } catch {
                parsed = text;
              }
              resolve({ status: response.statusCode ?? 0, body: parsed });
            });
          },
        );
        request.once("error", reject);
        request.end(body);
      });
    };

    await check("the webhook: an account that confirmed is on, and has a contact", async () => {
      await until("the confirmation email", 30_000, async () => emailsTo(email).length > 0);
      const found = LINK.exec(String(emailsTo(email)[0]!.body.text));
      assert(found, "the email has no link");
      assert((await choice()) === "pending", "a ticked sign-up is not pending");
      const confirmed = await fetch(`${origin}/v1/marketing/confirm`, { method: "POST", headers: harness, body: JSON.stringify({ token: found[1] }) });
      assert(confirmed.status === 200, `confirm answered ${confirmed.status}`);
      assert((await choice()) === "on", "the confirmed choice is not on");
      await until("the contact at Resend", 30_000, async () => contactCalls(email).some((c) => c.method === "POST"));
    });

    const event = JSON.stringify({ type: "contact.updated", created_at: new Date(Date.now() + 1_000).toISOString(), data: { email, unsubscribed: true } });
    await check("the webhook: a wrongly signed unsubscribe is refused and changes nothing", async () => {
      const refused = await send(`msg_${randomUUID()}`, event, `whsec_${randomBytes(24).toString("base64")}`);
      assert(refused.status === 401, `a wrong signature answered ${refused.status}`);
      assert((await choice()) === "on", "a wrongly signed call changed the choice");
    });

    await check("the webhook: a signed unsubscribe unticks the box and removes the contact, once", async () => {
      const id = `msg_${randomUUID()}`;
      const taken = await send(id, event, webhookSecret);
      assert(taken.status === 200, `the signed call answered ${taken.status}`);
      assert((await choice()) === "off", "the unsubscribe did not turn the choice off");
      await until("the contact to be removed", 30_000, async () => contactCalls(email).some((c) => c.method === "DELETE"));
      const again = await send(id, event, webhookSecret);
      assert(again.status === 200 && again.body?.duplicate === true, "the same message was acted on twice");
    });

    await check("every call to Resend carried the key and a User-Agent", async () => {
      const bad = resend.calls.filter((c) => c.authorization !== `Bearer ${apiKey}` || !c.userAgent);
      assert(bad.length === 0, `${bad.length} calls came without them`);
    });
  }
}

main().catch((err) => {
  console.error(err instanceof Error ? err.message : err);
  process.exit(1);
});

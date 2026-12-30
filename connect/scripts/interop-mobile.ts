/**
 * The phone stage of the end-to-end run: the shared code of the phone apps (`mobile/shared`)
 * against the real `zerohead serve` and the service in the local Workers runtime.
 *
 *   pnpm --dir connect interop:mobile          runs `LiveTest` of the shared code
 *   pnpm --dir connect interop:mobile --hold   keeps both running, to try an app by hand:
 *                                              sign in to the test account, Ctrl-C to stop.
 *
 * The bots' browser is part of it when the site's Playwright and Chromium are installed.
 *
 * Needs, for the first, what `mobile/README.md` lists. Local only, not part of CI.
 * Nothing is deployed, nothing outside this machine is contacted, and no real agent runs: every
 * agent is the stand-in program, in a home folder of its own.
 */
import { spawn } from "node:child_process";
import { createHmac, randomBytes, randomUUID } from "node:crypto";
import fs from "node:fs";
import { createServer } from "node:http";
import { mkdtemp, rm } from "node:fs/promises";
import { createRequire } from "node:module";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import path from "node:path";
import { linkedBefore } from "./interop-before.js";
import WebSocket from "ws";
import { assert, exited, freePort, isolatedPath, repoRoot, run, sleep, startService, until } from "./interop-support.js";

type Json = Record<string, unknown>;

/** A direct session with the computer that wrote the test home's access file. */
class Local {
  private next = 0;
  private readonly waiting = new Map<string, { resolve: (value: Json) => void; reject: (error: Error) => void }>();

  private constructor(private readonly socket: WebSocket) {
    socket.on("message", (data) => {
      const answer = JSON.parse(String(data)) as { id?: string; ok?: boolean; result?: Json; error?: { message: string } };
      const call = answer.id ? this.waiting.get(answer.id) : undefined;
      if (!call) return;
      this.waiting.delete(answer.id!);
      if (answer.ok) call.resolve(answer.result ?? {});
      else call.reject(new Error(answer.error?.message ?? "refused"));
    });
  }

  static async open(url: string, home: string): Promise<Local> {
    const access = JSON.parse(fs.readFileSync(path.join(home, "access.json"), "utf8")) as { url: string; token: string; proof_key: string };
    const socket = new WebSocket(`${url.replace("http", "ws")}/ws`);
    await new Promise<void>((resolve, reject) => {
      socket.once("open", () => resolve());
      socket.once("error", reject);
    });
    const local = new Local(socket);
    const nonce = randomBytes(32).toString("base64url");
    const shown = await local.call("auth.challenge", { nonce });
    assert(shown["proof"] === createHmac("sha256", access.proof_key).update(`zerohead-access-v1\n${access.url}\n${nonce}`).digest("hex"), "wrong computer");
    await local.call("auth.login", { token: access.token });
    return local;
  }

  call(method: string, params?: Json): Promise<Json> {
    const id = String((this.next += 1));
    return new Promise((resolve, reject) => {
      this.waiting.set(id, { resolve, reject });
      this.socket.send(JSON.stringify({ id, method, ...(params ? { params } : {}) }));
    });
  }

  close(): void {
    this.socket.close();
  }
}

/** Playwright's Chromium, or nothing when it is not installed. */
function chromium(): string | undefined {
  const site = path.join(repoRoot, "site");
  if (!fs.existsSync(path.join(site, "node_modules/playwright"))) return undefined;
  const { chromium } = createRequire(path.join(site, "package.json"))("playwright") as { chromium: { executablePath(): string } };
  const file = chromium.executablePath();
  return fs.existsSync(file) ? file : undefined;
}

/** A page with a form, and the one it leads to. What is done on them is told at `/said`. */
async function signInPage(cleanups: Array<() => Promise<void>>): Promise<string> {
  const said: string[] = [];
  const page = (title: string, body: string) => `<!doctype html><title>${title}</title>
    <script>const say = (words) => fetch("/say?" + encodeURIComponent(words))</script>${body}`;
  const site = createServer((request, response) => {
    const url = new URL(request.url ?? "/", "http://localhost");
    response.setHeader("content-type", "text/html; charset=utf-8");
    if (url.pathname === "/say") said.push(decodeURIComponent(url.search.slice(1)));
    if (url.pathname === "/say" || url.pathname === "/said") return void response.end(said.join("\n"));
    response.end(url.pathname === "/in"
      ? page("Signed in", `<body style="height:5000px"><script>say("signed in"); onscroll = () => say("scrolled")</script>`)
      : page("Sign in", `<form action="/in"><input name="code" oninput="say('typed ' + this.value)"
          style="position:fixed;left:100px;top:100px;width:200px;height:40px"></form>`));
  });
  await new Promise<void>((done) => site.listen(0, "127.0.0.1", done));
  cleanups.push(async () => {
    site.closeAllConnections();
    site.close();
  });
  return `http://127.0.0.1:${(site.address() as AddressInfo).port}/`;
}

async function scenario(tmp: string, cleanups: Array<() => Promise<void>>, hold: boolean): Promise<void> {
  console.log("building zerohead and the stand-in agent");
  await run("cargo", ["build", "-p", "zerohead", "-p", "zerohead-fake-agent"], {
    cwd: repoRoot,
    env: { CARGO_BUILD_JOBS: "4", ...process.env },
  });
  const target = process.env["CARGO_TARGET_DIR"] ?? path.join(repoRoot, "target");
  const zhBin = path.join(target, "debug", "zerohead");
  const fakeAgent = path.join(target, "debug", "zerohead-fake-agent");

  console.log("starting the service and the computer");
  const { origin } = await startService(tmp, cleanups, ["ALLOW_UNCONFIRMED_EMAIL=1"]);
  const home = path.join(tmp, "zerohead-home");
  const userHome = path.join(tmp, "user-home");
  fs.mkdirSync(userHome, { recursive: true });
  const port = await freePort();
  const env: NodeJS.ProcessEnv = {
    ...process.env,
    HOME: userHome,
    USERPROFILE: userHome,
    PATH: isolatedPath(tmp),
    ZEROHEAD_COMPUTER_NAME: "Studio Mac",
    ZEROHEAD_CONNECT_URL: origin,
  };
  const args = (...rest: string[]) => ["--home", home, "--port", String(port), ...rest];
  const zerohead = (...rest: string[]) => run(zhBin, args(...rest), { cwd: tmp, env });
  await zerohead("harness", "connect", "claude_code", "--path", fakeAgent);
  const email = `owner-${randomUUID()}@interop.test`;
  const password = randomUUID();
  if (!hold) await linkedBefore(origin, home, "Studio Mac", email, password);
  let log = "";
  const serve = spawn(zhBin, args("serve", "--tick-ms", "200"), { cwd: tmp, env, stdio: ["ignore", "pipe", "pipe"] });
  serve.stdout.on("data", (chunk: Buffer) => (log += chunk));
  serve.stderr.on("data", (chunk: Buffer) => (log += chunk));
  cleanups.push(async () => {
    serve.kill("SIGINT");
    await Promise.race([exited(serve), sleep(15_000)]);
    serve.kill("SIGKILL");
    await exited(serve);
  });
  const url = `http://127.0.0.1:${port}`;
  await until("zerohead serve to start", 60_000, () => {
    assert(serve.exitCode === null, `zerohead serve exited early\n${log}`);
    return fetch(`${url}/api/health`).then((r) => r.ok, () => false);
  });

  const local = await Local.open(url, home);
  cleanups.push(async () => local.close());

  const company = ((await local.call("companies.create", { name: "Acme Robotics" }))["company"] as { id: string }).id;
  const agent = (name: string, title: string, scenarioName: string, command = fakeAgent, more: Json = {}) =>
    local.call("agents.create", {
      company_id: company,
      name,
      title,
      adapter: "claude_code",
      adapter_config: { command, env: { ZEROHEAD_FAKE_SCENARIO: scenarioName } },
      ...more,
    });
  await agent("Ada", "Writes and answers", "text_only");
  await agent("Bo", "Asks before it acts", "ask_approval");
  const browser = chromium();
  const page = browser ? await signInPage(cleanups) : undefined;
  if (browser) {
    // Opens a page and asks the owner to take over, then answers as the others do.
    const command = path.join(tmp, "opens-a-page.sh");
    const asks = `"$ZEROHEAD_BIN" agent browser`;
    fs.writeFileSync(command, `#!/bin/sh
{ ${asks} open '${page}' && ${asks} request-takeover 'The shop asks for a code'; } </dev/null >'${tmp}/browser.log' 2>&1
exec '${fakeAgent}' "$@"
`, { mode: 0o755 });
    await local.call("browser.config_set", { binary_path: browser });
    await local.call("browser.policy_set", { company_id: company, allow_localhost: true });
    await agent("Cy", "Uses the browser", "text_only", command, { browser_enabled: true });
  } else {
    console.log("Playwright's Chromium is not installed, so the bots' browser is left out");
  }
  if (hold) {
    const signup = await fetch(`${origin}/api/auth/sign-up/email`, {
      method: "POST", headers: { origin, "content-type": "application/json" }, body: JSON.stringify({ name: "Owner", email, password }),
    });
    assert(signup.ok, "test account not created");
    console.log(`\nservice    ${origin}\naccount    ${email}\npassword   ${password}`);
    const signIn = spawn(zhBin, args("sign-in", "--url", origin), { cwd: tmp, env, stdio: "inherit" });
    cleanups.push(async () => { signIn.kill(); });
    await exited(signIn);
    assert(signIn.exitCode === 0, "computer sign-in failed");
    console.log("Sign in on the phone. Run the devices command in this test home to approve it. Ctrl-C stops the service.");
    console.log(`${zhBin} --home ${home} --port ${port} devices approve --may-approve`);
    await exited(serve);
    return;
  }

  await until("the computer to reach the relay", 60_000, async () => {
    const status = (await local.call("connect.status"))["status"] as { relay: string };
    return status.relay === "online";
  });

  console.log("running LiveTest of mobile/shared");
  const gradle = spawn(
    path.join(repoRoot, "mobile", process.platform === "win32" ? "gradlew.bat" : "gradlew"),
    [":shared:jvmTest", "--tests", "*LiveTest", "--rerun", "--no-configuration-cache"],
    {
      cwd: path.join(repoRoot, "mobile"),
      stdio: "inherit",
      env: {
        ...process.env,
        ZEROHEAD_LIVE_URL: origin,
        ZEROHEAD_LIVE_EMAIL: email,
        ZEROHEAD_LIVE_PASSWORD: password,
        ...(page ? { ZEROHEAD_LIVE_BROWSER: page } : {}),
      },
    },
  );
  await exited(gradle);
  const asked = path.join(tmp, "browser.log");
  if (gradle.exitCode !== 0 && fs.existsSync(asked)) console.log(`The agent's browser said:\n${fs.readFileSync(asked, "utf8")}`);
  assert(gradle.exitCode === 0, `LiveTest failed. The computer's log ends with:\n${log.slice(-2_000)}`);
}

async function main(): Promise<void> {
  const tmp = await mkdtemp(path.join(tmpdir(), "zerohead-connect-mobile-"));
  const cleanups: Array<() => Promise<void>> = [() => rm(tmp, { recursive: true, force: true })];
  const cleanup = async () => {
    for (const step of cleanups.splice(0).reverse()) await step().catch(() => undefined);
  };
  for (const signal of ["SIGINT", "SIGTERM"] as const) {
    process.once(signal, () => void cleanup().finally(() => process.exit(130)));
  }
  try {
    await scenario(tmp, cleanups, process.argv.includes("--hold"));
  } finally {
    await cleanup();
  }
}

await main();

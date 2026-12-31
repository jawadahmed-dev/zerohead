/**
 * The accounts stage of the end-to-end run (`plan/61`, PROTOCOL.md §17 and §18): the account code
 * that the phone and desktop apps share (`mobile/shared`), the real `zerohead serve` and its real
 * commands, and the service in the local Workers runtime, with a stand-in for Resend on loopback.
 *
 *   pnpm --dir connect interop:accounts            every step
 *   pnpm --dir connect interop:accounts step07     those whose name begins like this
 *   pnpm --dir connect interop:accounts journey    the journeys, which are not among "every step"
 *
 * `AccountsEndToEndTest` plays the people and their devices, one test for each step. What it cannot
 * do itself it asks this script for, as `POST <stage>/<what>` with JSON: another computer, the
 * digits of an email, a command and what is typed into it, an outage, days that pass. Each step has
 * accounts, computers and a network address of its own, so none can spoil another.
 *
 * `JourneysEndToEndTest` goes the whole way of a person once: the desktop app's own window, what is packed
 * with it, zerohead as a real background service, and the release that people have today
 * (`interop-homes.ts`).
 *
 * Needs the Rust toolchain and what `mobile/README.md` lists for the tests. Nothing is deployed, and
 * nothing outside this machine is contacted. Every agent is the stand-in program, in a home folder
 * of its own, and every address, password and key is made up when this runs.
 */
import { spawn, type ChildProcess } from "node:child_process";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { linkedBefore } from "./interop-before.js";
import fs from "node:fs";
import { mkdtemp, rm } from "node:fs/promises";
import http from "node:http";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import path from "node:path";
import { DatabaseSync, type SQLInputValue } from "node:sqlite";
import { WebSocketServer } from "ws";
import { Homes } from "./interop-homes.js";
import type { Interference } from "./interop-proxy.js";
import {
  assert,
  bearerFromCookie,
  exited,
  freePort,
  isolatedPath,
  repoRoot,
  run,
  sleep,
  startResendStandIn,
  startService,
  until,
} from "./interop-support.js";

type Json = Record<string, unknown>;

const DAY = 86_400_000;
const PATIENCE = 90_000;

/** One zerohead with a data folder and a user of its own, as on one computer. */
interface Server {
  name: string;
  home: string;
  user: string;
  port: number;
  child: ChildProcess | null;
  log: string;
  /** Something else that listens at its address, and what it was sent. */
  impostor?: { heard: string[]; close(): Promise<void> };
}

/**
 * Takes the address of a server that is gone, as any program could. It has not written the access
 * file, so it cannot prove that it did: it says something `wrong`, that it is `refused`, or `nothing`.
 */
async function impostorAt(port: number, says: string): Promise<NonNullable<Server["impostor"]>> {
  const heard: string[] = [];
  const page = http.createServer((req, res) => {
    heard.push(`${req.method} ${req.url} ${JSON.stringify(req.headers)}`);
    req.on("data", (chunk: Buffer) => heard.push(chunk.toString("utf8")));
    req.on("end", () => res.writeHead(200, { "content-type": "application/json" }).end('{"status":"ok"}'));
  });
  const sockets = new WebSocketServer({ server: page });
  sockets.on("connection", (socket, req) => {
    heard.push(`${req.url} ${JSON.stringify(req.headers)}`);
    socket.on("error", () => undefined);
    socket.on("message", (data) => {
      const text = data.toString();
      heard.push(text);
      const { id } = JSON.parse(text) as { id: unknown };
      if (says === "wrong") socket.send(JSON.stringify({ id, ok: true, result: { proof: "0".repeat(64) } }));
      if (says === "refused") socket.send(JSON.stringify({ id, ok: false, error: { code: "invalid_params", message: "unknown method" } }));
    });
  });
  await new Promise<void>((resolve, reject) => page.once("error", reject).listen(port, "127.0.0.1", resolve));
  return {
    heard,
    close: () =>
      new Promise((resolve) => {
        for (const socket of sockets.clients) socket.terminate();
        page.closeAllConnections();
        page.close(() => resolve());
      }),
  };
}

/** A command while it runs: what it has said, and how far that was heard. */
class Command {
  said = "";
  private heard = 0;
  private readonly child: ChildProcess;

  constructor(program: string, readonly args: string[], options: { cwd: string; env: NodeJS.ProcessEnv }) {
    this.child = spawn(program, args, { ...options, stdio: ["pipe", "pipe", "pipe"] });
    for (const stream of [this.child.stdout!, this.child.stderr!]) stream.on("data", (chunk: Buffer) => (this.said += chunk));
    // It can end before somebody has answered it.
    this.child.stdin!.on("error", () => undefined);
  }

  /** Waits for `words`, and gives what came before them since the last time. */
  async hear(words: string): Promise<string> {
    const at = () => this.said.indexOf(words, this.heard);
    const deadline = Date.now() + PATIENCE;
    while (at() < 0) {
      const over = this.child.exitCode !== null;
      // What it said last may still be on its way.
      if (over) await sleep(200);
      assert(at() >= 0 || !over, `it ended before it said "${words}":\n${this.said}`);
      assert(at() >= 0 || Date.now() < deadline, `it never said "${words}":\n${this.said}`);
      await sleep(50);
    }
    const before = this.said.slice(this.heard, at());
    this.heard = at() + words.length;
    return before;
  }

  say(line: string): void {
    this.child.stdin!.write(`${line}\n`);
  }

  async end(): Promise<{ code: number | null; said: string }> {
    const deadline = Date.now() + PATIENCE;
    while (this.child.exitCode === null) {
      assert(Date.now() < deadline, `it does not end:\n${this.said}`);
      await sleep(50);
    }
    await sleep(100);
    return { code: this.child.exitCode, said: this.said };
  }

  async kill(): Promise<void> {
    this.child.kill("SIGKILL");
    await exited(this.child);
  }
}

/** Words of an email with digits, by what the digits are for (PROTOCOL.md §15 and §18.6). */
const DIGITS: Record<string, string> = {
  confirm: " is your zerohead code",
  password: " is your code for a new zerohead password",
  restart: " is your code to start again",
  delete: " is your code to delete your zerohead account",
};

/** The service's own database, beside the running service. Only for what a clock or an owner's hand does. */
class Database {
  private readonly file: string;

  constructor(persist: string) {
    const folder = path.join(persist, "v3", "d1", "miniflare-D1DatabaseObject");
    const found = fs.readdirSync(folder).filter((name) => name.endsWith(".sqlite")).map((name) => path.join(folder, name)).filter((file) => {
      const db = new DatabaseSync(file, { readOnly: true });
      try {
        return db.prepare("SELECT 1 FROM sqlite_master WHERE name = 'trust_heads'").get() !== undefined;
      } finally {
        db.close();
      }
    });
    assert(found.length === 1, `the service's database is not where it was expected: ${folder}`);
    this.file = found[0]!;
  }

  run(sql: string, ...values: SQLInputValue[]): Json[] {
    const db = new DatabaseSync(this.file);
    try {
      db.exec("PRAGMA busy_timeout = 10000");
      return db.prepare(sql).all(...values) as Json[];
    } finally {
      db.close();
    }
  }
}

async function scenario(tmp: string, cleanups: Array<() => Promise<void>>, only: string | undefined): Promise<void> {
  console.log("building zerohead, the stand-in agent and the test");
  const mobile = path.join(repoRoot, "mobile");
  const gradlew = path.join(mobile, process.platform === "win32" ? "gradlew.bat" : "gradlew");
  const journeys = only?.startsWith("journey") === true;
  const suite = journeys ? "JourneysEndToEndTest" : "AccountsEndToEndTest";
  await Promise.all([
    // Theirs is another build, with the updater in it.
    journeys ? null : run("cargo", ["build", "-p", "zerohead", "-p", "zerohead-fake-agent"], { cwd: repoRoot }),
    run(gradlew, [":shared:jvmTestClasses", "--console=plain"], { cwd: mobile }),
  ]);
  const target = process.env["CARGO_TARGET_DIR"] ?? path.join(repoRoot, "target");
  const program = path.join(target, "debug", "zerohead");
  const agent = path.join(target, "debug", "zerohead-fake-agent");

  console.log("starting the service in the local Workers runtime, with the stand-in as Resend");
  const apiKey = ["made", "up", "key", randomUUID()].join("-");
  const resend = await startResendStandIn(apiKey, cleanups);
  const { origin, proxy, servicePort, persist, log: serviceLog } = await startService(
    tmp,
    cleanups,
    [`RESEND_API_KEY=${apiKey}`, "RESEND_FROM='zerohead <account@interop.test>'", `RESEND_API_URL=${resend.url}`],
    ["--test-scheduled"],
  );
  const database = new Database(persist);
  const bin = isolatedPath(tmp);
  const homes = journeys ? await Homes.prepare(tmp, origin, bin, cleanups) : null;

  // What belongs to the step that runs now.
  const servers = new Map<string, Server>();
  const commands = new Map<string, Command>();
  const rules: Array<{ at: RegExp; times: number; what: Interference }> = [];
  /** What must never reach the service, whoever sends it. */
  const secrets = new Set<string>();
  const heardEmails = new Set<unknown>();
  let steps = 0;
  let began = Date.now();
  let requestsBefore = 0;
  let step = "";

  proxy.interfere = (method, where) => {
    const rule = rules.find((one) => one.times > 0 && one.at.test(`${method} ${where}`));
    if (!rule) return null;
    rule.times -= 1;
    return rule.what;
  };

  const envOf = (server: Server): NodeJS.ProcessEnv => {
    const env: NodeJS.ProcessEnv = {
      ...process.env,
      HOME: server.user,
      USERPROFILE: server.user,
      PATH: bin,
      ZEROHEAD_COMPUTER_NAME: server.name,
      ZEROHEAD_CONNECT_URL: origin,
      TZ: "UTC",
    };
    for (const name of ["ZEROHEAD_HOME", "ZEROHEAD_AGENT_SESSION", "XDG_DATA_HOME", "XDG_CONFIG_HOME"]) delete env[name];
    return env;
  };
  const argsOf = (server: Server, ...rest: string[]) => ["--home", server.home, "--port", String(server.port), ...rest];

  const start = async (server: Server) => {
    assert(!server.child, `${server.name} runs already`);
    const child = spawn(program, argsOf(server, "serve", "--tick-ms", "200"), { cwd: tmp, env: envOf(server), stdio: ["ignore", "pipe", "pipe"] });
    server.child = child;
    for (const stream of [child.stdout!, child.stderr!]) stream.on("data", (chunk: Buffer) => (server.log += chunk));
    await until(`${server.name} to start`, 60_000, () => {
      assert(child.exitCode === null, `${server.name} ended early\n${server.log.slice(-4_000)}`);
      return fetch(`http://127.0.0.1:${server.port}/api/health`).then((r) => r.ok, () => false);
    });
  };
  const stop = async (server: Server, signal: NodeJS.Signals) => {
    const child = server.child;
    if (!child) return;
    child.kill(signal);
    await Promise.race([exited(child), sleep(20_000)]);
    const late = child.exitCode === null && child.signalCode === null;
    child.kill("SIGKILL");
    await exited(child);
    server.child = null;
    assert(!late, `${server.name} did not stop\n${server.log.slice(-4_000)}`);
  };
  const clear = async () => {
    rules.length = 0;
    proxy.down = false;
    for (const command of commands.values()) await command.kill();
    commands.clear();
    // Nothing of a step goes on in the next one.
    for (const server of servers.values()) {
      await server.impostor?.close();
      await stop(server, "SIGKILL");
    }
    servers.clear();
    await homes?.clear();
  };
  cleanups.push(clear);

  const word = (body: Json, name: string): string => {
    const value = body[name];
    assert(typeof value === "string" && value !== "", `${name} is missing`);
    return value;
  };
  const serverOf = (body: Json) => {
    const server = servers.get(word(body, "server"));
    assert(server, `there is no computer ${String(body["server"])}`);
    return server;
  };
  const commandOf = (body: Json) => {
    const command = commands.get(word(body, "command"));
    assert(command, "there is no such command");
    return command;
  };
  const browser = async (where: string, body: Json, cookie?: string) =>
    fetch(`${origin}${where}`, {
      method: "POST",
      headers: { "content-type": "application/json", origin, "sec-fetch-site": "same-origin", ...(cookie ? { authorization: `Bearer ${cookie}` } : {}) },
      body: JSON.stringify(body),
    });

  const requests = () => proxy.requests.slice(requestsBefore).map((r) => `${r.method} ${r.path} ${r.status}`);

  const does: Record<string, (body: Json) => Promise<Json> | Json> = {
    /** A new step begins. */
    begin: async (body) => {
      await clear();
      steps += 1;
      step = word(body, "name");
      began = Date.now();
      requestsBefore = proxy.requests.length;
      // Limits for a network address are not what this run is about, except within one step.
      proxy.stamp["cf-connecting-ip"] = `198.51.100.${steps}`;
      console.log(`\n== ${step}`);
      return { service: origin };
    },
    end: async (body) => {
      const wrong = body["error"];
      if (typeof wrong === "string") {
        console.log(`  FAILED ${step} after ${((Date.now() - began) / 1000).toFixed(1)} s\n${wrong}`);
        console.log(`\n--- the devices\n${(body["devices"] as string[]).join("\n")}`);
        for (const [id, command] of commands) console.log(`\n--- ${id}: zerohead ${command.args.slice(4).join(" ")}\n${command.said.slice(-3_000)}`);
        for (const server of servers.values()) console.log(`\n--- ${server.name}\n${server.log.slice(-6_000)}`);
        if (homes) console.log(await homes.logs());
        console.log(`\n--- the service was asked\n${requests().slice(-80).join("\n")}\n--- it said\n${serviceLog().slice(-2_000)}`);
      } else console.log(`  ok  ${step} (${((Date.now() - began) / 1000).toFixed(1)} s)`);
      await clear();
      return {};
    },
    said: (body) => {
      console.log(`      ${word(body, "words")}`);
      return {};
    },

    // Computers

    server: async (body) => {
      const name = word(body, "server");
      const folder = path.join(tmp, `${steps}-${name.replace(/[^A-Za-z0-9]/g, "")}`);
      const server: Server = { name, home: path.join(folder, "data"), user: path.join(folder, "user"), port: await freePort(), child: null, log: "" };
      fs.mkdirSync(server.user, { recursive: true });
      await run(program, argsOf(server, "harness", "connect", "claude_code", "--path", agent), { cwd: tmp, env: envOf(server) });
      servers.set(name, server);
      if (body["email"]) await linkedBefore(origin, server.home, name, word(body, "email"), word(body, "password"));
      await start(server);
      return { home: server.home, agent };
    },
    start: async (body) => {
      const home = homes?.get(body["server"]);
      await (home ? homes!.start(home) : start(serverOf(body)));
      return {};
    },
    /** `killed`: as when the power goes, so it cleans nothing up. */
    stop: async (body) => {
      const home = homes?.get(body["server"]);
      if (home) {
        await homes!.stop(home);
        return {};
      }
      await stop(serverOf(body), body["killed"] === true ? "SIGKILL" : "SIGINT");
      return {};
    },
    log: (body) => ({ log: serverOf(body).log }),
    impostor: async (body) => {
      const server = serverOf(body);
      assert(!server.child && !server.impostor, `${server.name} is still there`);
      server.impostor = await impostorAt(server.port, word(body, "says"));
      return {};
    },
    /** It goes away. What it was sent. */
    heard: async (body) => {
      const server = serverOf(body);
      const { impostor } = server;
      assert(impostor, "there was nobody else");
      await impostor.close();
      delete server.impostor;
      return { heard: impostor.heard };
    },

    // Commands

    run: (body) => {
      const home = homes?.get(body["server"]);
      const args = body["args"] as string[];
      const command = home
        ? new Command(program, ["--home", home.data, "--port", String(home.port), ...args], { cwd: home.user, env: home.env })
        : new Command(program, argsOf(serverOf(body), ...args), { cwd: tmp, env: envOf(serverOf(body)) });
      const id = `command-${commands.size + 1}`;
      commands.set(id, command);
      return { command: id };
    },
    hear: async (body) => ({ before: await commandOf(body).hear(word(body, "words")) }),
    say: (body) => {
      commandOf(body).say(String(body["line"] ?? ""));
      return {};
    },
    ended: async (body) => ({ ...(await commandOf(body).end()) }),

    /** The page that `zerohead sign-in` names: somebody signs in there, types the code and approves. */
    approve_code: async (body) => {
      const signedIn = await browser("/api/auth/sign-in/email", { email: word(body, "email"), password: word(body, "password") });
      assert(signedIn.ok, `the page did not sign in: ${signedIn.status} ${await signedIn.clone().text()}`);
      const cookie = bearerFromCookie(signedIn);
      const seen = await browser("/api/auth/device/verify", { userCode: word(body, "code") }, cookie);
      assert(seen.ok, `the page does not know the code: ${seen.status} ${await seen.clone().text()}`);
      const approved = await browser("/api/auth/device/approve", { userCode: word(body, "code") }, cookie);
      assert(approved.ok, `the page did not approve: ${approved.status} ${await approved.clone().text()}`);
      // Nobody stays signed in there.
      const out = await browser("/api/auth/sign-out", {}, cookie);
      assert(out.ok, `the page did not sign out: ${out.status}`);
      return {};
    },

    // Emails

    digits: async (body) => {
      const email = word(body, "email");
      const ends = DIGITS[word(body, "what")];
      assert(ends, "there are no such digits");
      const next = () => resend.calls.find((call) => !heardEmails.has(call) && call.path === "/emails" && call.body?.to === email && String(call.body.subject).endsWith(ends));
      await until(`an email to ${email} that ends with "${ends}"`, 20_000, () => next() !== undefined);
      const found = next()!;
      heardEmails.add(found);
      return { digits: String(found.body.subject).slice(0, -ends.length) };
    },
    letters: (body) => ({
      subjects: resend.calls.filter((call) => call.path === "/emails" && call.body?.to === word(body, "email")).map((call) => String(call.body.subject)),
    }),

    // What goes wrong on the way

    /** `at` is a pattern for `METHOD /path`, and `SOCKET /path` for a relay socket. */
    fault: (body) => {
      const { arrives, down, status, code } = body;
      rules.push({
        at: new RegExp(`^${word(body, "at")}$`),
        times: Number(body["times"] ?? 1),
        what: {
          ...(arrives === true ? { arrives: true } : {}),
          ...(down === true ? { thenDown: true } : {}),
          ...(typeof status === "number" ? { answer: { status, body: { error: { code: code ?? "somehow", message: "Not now" } } } } : {}),
        },
      });
      return {};
    },
    /** Rules that did not happen are an error of the test. */
    faults_over: () => {
      const open = rules.filter((rule) => rule.times > 0).map((rule) => String(rule.at));
      rules.length = 0;
      return { left: open };
    },
    service: (body) => {
      proxy.down = body["down"] === true;
      return {};
    },
    /** How often somebody asked for nothing since the run began. */
    dropped: () => ({ requests: proxy.dropped }),
    asked: () => ({ requests: requests() }),
    secret: (body) => {
      secrets.add(word(body, "words"));
      return {};
    },

    // The service's clock, and what its owner does by hand

    /** Restore the record a paired phone already had, before the first list. No pairing route. */
    before: (body) => {
      const key = word(body, "key");
      const id = randomUUID();
      const token = `zhd_${randomBytes(32).toString("base64url")}`;
      const [computer] = database.run(`INSERT INTO devices
        (id, user_id, name, public_key, public_key_hash, computer_id, credential_hash, created_at, updated_at)
        SELECT ?, c.user_id, ?, ?, ?, c.id, ?, ?, ? FROM computers c JOIN user u ON u.id = c.user_id
        WHERE u.email = ? AND NOT EXISTS (SELECT 1 FROM trust_heads WHERE user_id = c.user_id)
        RETURNING computer_id`, id, word(body, "name"), key,
        createHash("sha256").update(Buffer.from(key, "base64url")).digest("base64url"),
        createHash("sha256").update(token).digest("hex"), Date.now(), Date.now(), word(body, "email"));
      assert(computer, "no legacy computer");
      return { id, token, ...computer };
    },
    /** What the service has of an account, in its own words. */
    account: (body) => {
      const email = word(body, "email");
      const user = database.run("SELECT id, emailVerified FROM user WHERE email = ?", email)[0];
      if (!user) return { exists: false };
      const id = String(user["id"]);
      const list = (sql: string) => database.run(sql, id);
      return {
        exists: true,
        sessions: list("SELECT id FROM session WHERE userId = ?").length,
        head: list("SELECT list_id, head, count, installations, trusted FROM trust_heads WHERE user_id = ?")[0] ?? null,
        entries: list("SELECT number FROM trust_entries WHERE user_id = ?").length,
        devices: list("SELECT name, may_approve, from_before, key_id, credential_hash IS NOT NULL AS signed_in FROM devices WHERE user_id = ? ORDER BY created_at"),
        computers: list("SELECT id, name, state, server_id FROM computers WHERE user_id = ? ORDER BY created_at"),
        requests: list("SELECT state FROM trust_approvals WHERE user_id = ? AND active = 1"),
        waits: list("SELECT kind, at FROM trust_waits WHERE user_id = ?"),
      };
    },
    /** Nobody of the account was there for this long. */
    unseen: (body) => {
      database.run("UPDATE devices SET last_seen_at = last_seen_at - ? WHERE user_id = (SELECT id FROM user WHERE email = ?)", Number(body["days"]) * DAY, word(body, "email"));
      return {};
    },
    /** A restart or a deletion that waits is due, and the service's own clock work runs. */
    week: async (body) => {
      database.run("UPDATE trust_waits SET at = at - ?1, asked_at = asked_at - ?1 WHERE user_id = (SELECT id FROM user WHERE email = ?2)", 7 * DAY, word(body, "email"));
      const answer = await fetch(`http://127.0.0.1:${servicePort}/__scheduled?cron=*/5+*+*+*+*`);
      assert(answer.ok, `the clock work answered ${answer.status}`);
      return {};
    },
    plan: (body) => {
      database.run(
        `INSERT INTO account_plans (user_id, plan_id, updated_at) SELECT id, ?1, unixepoch() * 1000 FROM user WHERE email = ?2
           ON CONFLICT (user_id) DO UPDATE SET plan_id = ?1, updated_at = excluded.updated_at`,
        word(body, "plan"),
        word(body, "email"),
      );
      return {};
    },
    ...homes?.does,
  };

  const stage = http.createServer((req, res) => {
    const chunks: Buffer[] = [];
    req.on("data", (chunk: Buffer) => chunks.push(chunk));
    req.on("end", () => {
      const answer = (status: number, body: Json) => res.writeHead(status, { "content-type": "application/json" }).end(JSON.stringify(body));
      const what = does[(req.url ?? "/").slice(1)];
      if (!what) return void answer(404, { error: `the stage cannot do ${req.url}` });
      Promise.resolve()
        .then(() => what(JSON.parse(Buffer.concat(chunks).toString("utf8") || "{}") as Json))
        .then((result) => answer(200, result), (error: unknown) => answer(500, { error: error instanceof Error ? error.message : String(error) }));
    });
  });
  // A step can take minutes until it asks again.
  stage.keepAliveTimeout = 600_000;
  await new Promise<void>((resolve) => stage.listen(0, "127.0.0.1", resolve));
  cleanups.push(async () => {
    stage.closeAllConnections();
    stage.close();
  });

  console.log(`running ${suite} of mobile/shared`);
  const test = spawn(
    gradlew,
    [":shared:jvmTest", "--tests", `*${suite}${only ? `.${only}*` : ""}`, "--rerun", "--no-configuration-cache", "--console=plain"],
    {
      cwd: mobile,
      stdio: "inherit",
      env: {
        ...process.env,
        ZEROHEAD_LIVE_STAGE: `http://127.0.0.1:${(stage.address() as AddressInfo).port}`,
        // Whatever of the app looks for zerohead's own folder by itself finds none.
        ZEROHEAD_HOME: path.join(tmp, "nobody"),
        ZEROHEAD_APP_HOME: path.join(tmp, "nobody"),
      },
    },
  );
  await exited(test);
  assert(test.exitCode === 0, `${suite} failed. What went wrong is above, beside its step.`);
  assert(steps > 0, "no step ran");

  // Of the whole run: what was shown only on a screen was never sent anywhere.
  for (const secret of secrets) {
    const met = proxy.requests.some((r) => [r.requestBody, r.responseBody].some((body) => body.includes(secret))) || proxy.frames.some((frame) => frame.data.includes(secret));
    assert(!met, "the service was sent a recovery code");
  }
  console.log(`\naccounts: ${steps} steps passed. The service saw none of ${secrets.size} recovery codes.`);
}

async function main(): Promise<void> {
  const tmp = await mkdtemp(path.join(tmpdir(), "zerohead-connect-accounts-"));
  const cleanups: Array<() => Promise<void>> = [() => rm(tmp, { recursive: true, force: true })];
  const cleanup = async () => {
    for (const step of cleanups.splice(0).reverse()) await step().catch(() => undefined);
  };
  for (const signal of ["SIGINT", "SIGTERM"] as const) {
    process.once(signal, () => void cleanup().finally(() => process.exit(130)));
  }
  const began = Date.now();
  try {
    await scenario(tmp, cleanups, process.argv[2]);
  } finally {
    await cleanup();
  }
  console.log(`accounts: ${Math.round((Date.now() - began) / 1000)} s, builds included, and everything stopped`);
}

await main();

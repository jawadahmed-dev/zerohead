/** The disposable account service for the two device trials. Never load the normal Wrangler project. */
import { spawn } from "node:child_process";
import { strict as check } from "node:assert";
import { randomBytes, randomUUID } from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { assert, connectDir, es256PrivateJwk, exited, run, until } from "./interop-support.js";

const name = "zerohead-connect-trial";
const receipt = path.join(os.homedir(), ".zerohead-trial-service.json");
const local = "http://127.0.0.1:47936";
const [action, flag, ...extra] = process.argv.slice(2);
const dry = flag === "--dry-run";
const test = action === "test";
const remote = !dry && !test;
const account = remote ? process.env.CLOUDFLARE_ACCOUNT_ID : undefined;
const token = remote ? process.env.CLOUDFLARE_API_TOKEN : undefined;
type Saved = { account: string; name: string; database: string; tag?: string; removed?: boolean };

function checked(id: string) {
  assert(/^[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}$/.test(id) &&
    id !== "1a58386c-b88e-4ea8-8bcb-c7e2f4af2f37", "Not a trial database");
  return id;
}

async function api<T>(suffix: string, method = "GET", body?: object, absent = false): Promise<T> {
  assert(remote && account && token && /^[0-9a-f]{32}$/.test(account), "Set the account and its deployment access first.");
  const answer = await fetch(`https://api.cloudflare.com/client/v4/accounts/${account}/${suffix}`, {
    method, redirect: "error", headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
    body: body ? JSON.stringify(body) : undefined,
  });
  if (absent && answer.status === 404) return null as T;
  const result = await answer.json() as { success: boolean; result: T };
  assert(answer.ok && result.success, `${method} ${suffix} failed (${answer.status})`);
  return result.result;
}

function save(state: Saved) {
  const next = `${receipt}.${randomUUID()}`;
  fs.writeFileSync(next, JSON.stringify(state), { mode: 0o600, flag: "wx" });
  fs.renameSync(next, receipt);
}

const worker = () => api<{ id: string; default_environment: { script: { tag: string } } } | null>(`workers/services/${name}`, "GET", undefined, true);

// Publishing may have created the script before failing to enable workers.dev.
// Take its immutable tag even on that path. A later removal still compares it.
async function publish(state: Saved, upload: () => Promise<string>, look = worker, record = save) {
  assert(!await look(), "Another trial appeared");
  let recorded = false;
  try {
    await upload();
  } finally {
    const created = await look();
    if (created?.id === name && created.default_environment?.script?.tag) {
      record({ ...state, tag: created.default_environment.script.tag });
      recorded = true;
    }
  }
  assert(recorded, "Cannot identify the trial Worker");
}

async function interruptedUpload() {
  const state = { account: "local", name, database: randomUUID() };
  const tag = randomUUID();
  const written: Saved[] = [];
  let created = false;
  await check.rejects(publish(state, async () => {
    created = true;
    throw new Error("interrupted after upload");
  }, async () => created ? { id: name, default_environment: { script: { tag } } } : null,
  saved => written.push(saved)), /interrupted after upload/);
  check.deepEqual(written, [{ ...state, tag }]);
  await check.rejects(publish(state, async () => { throw new Error("must not upload"); },
    async () => ({ id: name, default_environment: { script: { tag } } }), saved => written.push(saved)), /Another trial/);
  check.equal(written.length, 1);
  console.log("An interrupted upload kept its tag. An existing Worker was refused.");
}

async function verify(state: Saved) {
  assert(state.account === account && state.name === name, "Not the saved trial account");
  const db = await api<{ uuid: string; name: string }>(`d1/database/${checked(state.database)}`);
  assert(db.name === name && db.uuid === state.database, "Not the saved trial database");
}

async function remove() {
  const state: Saved = JSON.parse(fs.readFileSync(receipt, "utf8"));
  await verify(state);
  const found = await worker();
  if (found) {
    assert(!state.removed && state.tag && found.id === name && found.default_environment.script.tag === state.tag, "The Worker isn't the saved trial. Nothing removed.");
    await api(`workers/scripts/${name}?force=true`, "DELETE");
    save({ ...state, removed: true });
  }
  await api(`d1/database/${checked(state.database)}`, "DELETE");
  fs.unlinkSync(receipt);
  console.log("Removed the trial service and database.");
}

async function prepare(dir: string) {
  let address = local;
  let state: Saved | undefined;
  if (remote) {
    assert(!fs.existsSync(receipt) && !await worker(), "There is already a trial. Remove it before starting another.");
    const { subdomain } = await api<{ subdomain: string }>("workers/subdomain");
    assert(/^[a-z0-9-]+$/.test(subdomain), "Set up workers.dev on this account first.");
    address = `https://${name}.${subdomain}.workers.dev`;
    const db = await api<{ name: string; uuid: string }>("d1/database", "POST", { name });
    assert(db.name === name, "Not the trial database");
    state = { account: account!, name, database: checked(db.uuid) };
    fs.writeFileSync(receipt, JSON.stringify(state), { mode: 0o600, flag: "wx" });
    await verify(state);
  }
  const config = {
    name, main: "src/index.ts", compatibility_date: "2026-11-28", compatibility_flags: ["nodejs_compat"],
    workers_dev: true, preview_urls: false,
    triggers: { crons: ["*/5 * * * *"] },
    assets: { directory: "public", binding: "ASSETS", run_worker_first: true },
    d1_databases: [{ binding: "DB", database_name: name, database_id: state?.database ?? randomUUID(), migrations_dir: "migrations" }],
    durable_objects: { bindings: [{ name: "COMPUTER_RELAY", class_name: "ComputerRelay" }] },
    migrations: [{ tag: "v1", new_sqlite_classes: ["ComputerRelay"] }],
    vars: { BETTER_AUTH_URL: address, ALLOW_UNCONFIRMED_EMAIL: "1", VAPID_SUBJECT: "mailto:trial@zerohead.example" },
  };
  const keys = {
    BETTER_AUTH_SECRET: randomBytes(32).toString("hex"),
    ACCESS_PASS_PRIVATE_KEY_JWK: await es256PrivateJwk(`trial-${randomUUID()}`), VAPID_PRIVATE_KEY_JWK: await es256PrivateJwk(),
  };
  const file = path.join(dir, "trial.jsonc");
  fs.writeFileSync(file, JSON.stringify(config));
  fs.writeFileSync(path.join(dir, "keys.json"), JSON.stringify(keys), { mode: 0o600 });
  fs.writeFileSync(path.join(dir, "local.env"), Object.entries(keys).map(([key, value]) => `${key}='${value}'\n`).join(""), { mode: 0o600 });
  fs.cpSync(path.join(connectDir, "src"), path.join(dir, "src"), { recursive: true });
  fs.cpSync(path.join(connectDir, "migrations"), path.join(dir, "migrations"), { recursive: true });
  fs.symlinkSync(path.join(connectDir, "node_modules"), path.join(dir, "node_modules"), "dir");
  fs.mkdirSync(path.join(dir, "public"));
  fs.writeFileSync(path.join(dir, "public/index.html"), "Open zerohead trial on your Mac or phone.");
  const env = { PATH: process.env.PATH, HOME: dir, XDG_CONFIG_HOME: dir, CI: "true", WRANGLER_SEND_METRICS: "false",
    ...(remote ? { CLOUDFLARE_ACCOUNT_ID: account, CLOUDFLARE_API_TOKEN: token } : {}) };
  const args = [path.join(dir, "node_modules/wrangler/bin/wrangler.js"), "--config", file];
  const wrangler = (...words: string[]) => run(process.execPath, [...args, ...words], { cwd: dir, env });
  await wrangler("d1", "migrations", "apply", name, remote ? "--remote" : "--local");
  if (test) {
    await interruptedUpload();
    const child = spawn(process.execPath, [...args, "dev", "--local", "--ip", "127.0.0.1", "--port", "47936", "--env-file", "local.env", "--show-interactive-dev-session=false"],
      { cwd: dir, env, detached: true, stdio: "ignore" });
    try {
      await until("trial sign-in", 60000, async () => {
        assert(child.exitCode === null, "The trial service stopped");
        return fetch(`${local}/health`).then(r => r.ok, () => false);
      });
      const options = await (await fetch(`${local}/v1/sign-in-options`)).json() as { email_codes: boolean; google: boolean };
      assert(options.email_codes === false && options.google === false, "Unexpected sign-in options");
      const signed = await fetch(`${local}/api/auth/sign-up/email`, { method: "POST", headers: { "Content-Type": "application/json", origin: local },
        body: JSON.stringify({ email: `${randomUUID()}@trial.test`, name: "Trial", password: randomUUID() }) });
      assert(signed.ok && signed.headers.has("set-cookie"), `Sign-up failed: ${signed.status}`);
      console.log("Signed up on the local trial without email.");
      if (flag === "--run") {
        const command = process.argv.slice(4);
        const journey = spawn(command[0]!, command.slice(1), { stdio: "inherit" });
        await exited(journey);
        assert(journey.exitCode === 0, "Trial journey failed");
      }
    } finally {
      if (child.exitCode === null) process.kill(-child.pid!, "SIGTERM");
      await exited(child);
    }
    return;
  }
  if (state) {
    await verify(state);
    await publish(state, () => wrangler("deploy", "--secrets-file", "keys.json"));
    console.log(`Use this exact address for both apps: ${address}`);
  } else {
    await wrangler("deploy", "--secrets-file", "keys.json", "--dry-run");
    console.log("Trial package checked locally.");
  }
}

assert((action === "deploy" && (!flag || dry) && !extra.length) || (action === "remove" && !flag) ||
  (test && (!flag || (flag === "--run" && extra.length))), "Use deploy [--dry-run], remove or test");
if (action === "remove") await remove();
else {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "zerohead-trial-service-"));
  try { await prepare(dir); } finally { fs.rmSync(dir, { recursive: true, force: true }); }
}

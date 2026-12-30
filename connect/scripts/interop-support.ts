/**
 * Pieces of the end-to-end run that the browser stage shares with nobody else: starting the
 * service behind the recording proxy, small process helpers, and a check runner. The main run
 * (`interop.ts`) has its own copies of the small helpers; this file is only for the browser stage.
 */
import { spawn, type ChildProcess } from "node:child_process";
import { randomBytes, randomUUID } from "node:crypto";
import fs from "node:fs";
import { writeFile } from "node:fs/promises";
import http from "node:http";
import net, { type AddressInfo } from "node:net";
import { createRequire } from "node:module";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { RecordingProxy } from "./interop-proxy.js";

export const connectDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
export const repoRoot = path.resolve(connectDir, "..");
export const webDir = path.join(repoRoot, "web");

export function assert(condition: unknown, message: string): asserts condition {
  if (!condition) throw new Error(message);
}

export const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

export function within<T>(promise: Promise<T>, ms: number, what: string): Promise<T> {
  let timer: NodeJS.Timeout;
  const timeout = new Promise<never>((_, reject) => {
    timer = setTimeout(() => reject(new Error(`timed out after ${ms} ms waiting for ${what}`)), ms);
  });
  return Promise.race([promise, timeout]).finally(() => clearTimeout(timer));
}

export async function until(what: string, ms: number, probe: () => boolean | Promise<boolean>): Promise<void> {
  const deadline = Date.now() + ms;
  while (!(await probe())) {
    assert(Date.now() < deadline, `timed out after ${ms} ms waiting for ${what}`);
    await sleep(100);
  }
}

export async function freePort(): Promise<number> {
  const probe = net.createServer();
  await new Promise<void>((resolve) => probe.listen(0, "127.0.0.1", resolve));
  const { port } = probe.address() as AddressInfo;
  await new Promise((resolve) => probe.close(resolve));
  return port;
}

/** Runs a command to completion and returns its stdout; throws with its output on failure. */
export function run(command: string, args: string[], options: { cwd: string; env?: NodeJS.ProcessEnv }) {
  return new Promise<string>((resolve, reject) => {
    const child = spawn(command, args, { ...options, stdio: ["ignore", "pipe", "pipe"] });
    let stdout = "";
    let stderr = "";
    child.stdout.on("data", (chunk: Buffer) => (stdout += chunk));
    child.stderr.on("data", (chunk: Buffer) => (stderr += chunk));
    child.on("error", reject);
    child.on("exit", (code) => {
      if (code === 0) resolve(stdout);
      else reject(new Error(`${command} ${args.join(" ")} exited ${code}\n${stderr || stdout}`));
    });
  });
}

export function exited(child: ChildProcess): Promise<void> {
  if (child.exitCode !== null || child.signalCode !== null) return Promise.resolve();
  return new Promise((resolve) => child.once("exit", () => resolve()));
}

/** A `PATH` with only what the server needs, so no real agent tool of this machine is found or run. */
export function isolatedPath(tmp: string): string {
  const bin = path.join(tmp, "bin");
  fs.mkdirSync(bin, { recursive: true });
  for (const program of ["git", "sh", "bash", "env"]) {
    const found = (process.env["PATH"] ?? "").split(path.delimiter).map((dir) => path.join(dir, program)).find((file) => fs.existsSync(file));
    if (found) fs.symlinkSync(found, path.join(bin, program));
  }
  return bin;
}

/** One call the service made to the stand-in for Resend. */
export interface ResendCall {
  method: string;
  path: string;
  authorization: string;
  userAgent: string;
  idempotencyKey: string;
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  body: any;
}

/** Resend, as far as the service calls it: takes every call that carries the key, and keeps it. */
export async function startResendStandIn(apiKey: string, cleanups: Array<() => Promise<void>>) {
  const calls: ResendCall[] = [];
  const server = http.createServer((req, res) => {
    const chunks: Buffer[] = [];
    req.on("data", (chunk: Buffer) => chunks.push(chunk));
    req.on("end", () => {
      const text = Buffer.concat(chunks).toString("utf8");
      let body: unknown = null;
      try {
        body = text ? JSON.parse(text) : null;
      } catch {
        body = text;
      }
      const authorization = String(req.headers["authorization"] ?? "");
      calls.push({
        method: req.method ?? "",
        path: req.url ?? "",
        authorization,
        userAgent: String(req.headers["user-agent"] ?? ""),
        idempotencyKey: String(req.headers["idempotency-key"] ?? ""),
        body,
      });
      const status = authorization !== `Bearer ${apiKey}` ? 401 : req.headers["user-agent"] ? 200 : 403;
      res.writeHead(status, { "content-type": "application/json" }).end(JSON.stringify({ id: randomUUID() }));
    });
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  cleanups.push(() => new Promise<void>((resolve) => server.close(() => resolve())));
  server.unref();
  return { url: `http://127.0.0.1:${(server.address() as AddressInfo).port}`, calls };
}

export async function es256PrivateJwk(kid?: string): Promise<string> {
  const pair = (await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, [
    "sign",
    "verify",
  ])) as CryptoKeyPair;
  const jwk = (await crypto.subtle.exportKey("jwk", pair.privateKey)) as JsonWebKey;
  return JSON.stringify({
    kty: "EC",
    crv: "P-256",
    ...(kid ? { alg: "ES256", use: "sig", kid } : {}),
    x: jwk.x,
    y: jwk.y,
    d: jwk.d,
  });
}

export interface RunningService {
  /** The service's address as everything reaches it: the recording proxy. */
  origin: string;
  proxy: RecordingProxy;
  servicePort: number;
  log: () => string;
  /** Where the runtime keeps the database and the relay's state. */
  persist: string;
}

/**
 * The service in the local Workers runtime (`wrangler dev`), serving the hosted app from
 * `web/dist-hosted`, with a fresh database and fresh keys in `tmp`, behind a recording proxy.
 * Nothing is read from or written to `connect/.dev.vars`, the user's wrangler login or their
 * Cloudflare account.
 */
export async function startService(
  tmp: string,
  cleanups: Array<() => Promise<void>>,
  /** More `NAME=value` lines for the service's environment (the email stage's Resend settings). */
  extraEnv: string[] = [],
  /** More arguments for `wrangler dev`. */
  extraArgs: string[] = [],
): Promise<RunningService> {
  const wranglerBin = path.join(
    path.dirname(createRequire(import.meta.url).resolve("wrangler/package.json")),
    "bin",
    "wrangler.js",
  );
  const servicePort = await freePort();
  const proxy = new RecordingProxy(servicePort);
  const origin = `http://127.0.0.1:${await proxy.listen()}`;
  cleanups.push(() => proxy.close());

  const envFile = path.join(tmp, "service.env");
  await writeFile(
    envFile,
    [
      `BETTER_AUTH_SECRET=${randomBytes(32).toString("hex")}`,
      `BETTER_AUTH_URL=${origin}`,
      `ACCESS_PASS_PRIVATE_KEY_JWK='${await es256PrivateJwk(`interop-${randomUUID()}`)}'`,
      `VAPID_PRIVATE_KEY_JWK='${await es256PrivateJwk()}'`,
      "VAPID_SUBJECT=mailto:interop@zerohead.example",
      "DEVICE_AUTH_POLL_INTERVAL=1s",
      "PUSH_ALLOW_LOOPBACK=1",
      ...extraEnv,
      "",
    ].join("\n"),
    { mode: 0o600 },
  );
  const wranglerEnv: NodeJS.ProcessEnv = {
    ...process.env,
    CI: "true",
    WRANGLER_SEND_METRICS: "false",
    WRANGLER_HIDE_BANNER: "true",
    WRANGLER_LOG_PATH: path.join(tmp, "wrangler-logs"),
    XDG_CONFIG_HOME: path.join(tmp, "config"),
    CLOUDFLARE_API_TOKEN: "",
    CLOUDFLARE_ACCOUNT_ID: "",
  };
  const persist = path.join(tmp, "state");
  await run(
    process.execPath,
    [wranglerBin, "d1", "migrations", "apply", "zerohead-connect", "--local", "--persist-to", persist],
    { cwd: connectDir, env: wranglerEnv },
  );
  let serviceLog = "";
  const service = spawn(
    process.execPath,
    [
      wranglerBin,
      "dev",
      "--local",
      "--ip",
      "127.0.0.1",
      "--port",
      String(servicePort),
      "--inspector-port",
      String(await freePort()),
      "--persist-to",
      persist,
      "--env-file",
      envFile,
      "--show-interactive-dev-session=false",
      "--log-level",
      "warn",
      ...extraArgs,
    ],
    // Its own process group, so the runtime it starts is stopped with it.
    { cwd: connectDir, env: wranglerEnv, stdio: ["ignore", "pipe", "pipe"], detached: true },
  );
  service.stdout.on("data", (chunk: Buffer) => (serviceLog += chunk));
  service.stderr.on("data", (chunk: Buffer) => (serviceLog += chunk));
  cleanups.push(async () => {
    const signal = (name: NodeJS.Signals) => {
      try {
        process.kill(-service.pid!, name);
      } catch {
        service.kill(name);
      }
    };
    signal("SIGTERM");
    await Promise.race([exited(service), sleep(5_000)]);
    signal("SIGKILL");
    await exited(service);
  });
  for (let attempt = 0; ; attempt++) {
    assert(service.exitCode === null, `the service exited early\n${serviceLog}`);
    assert(attempt < 240, `the service did not become healthy\n${serviceLog}`);
    const healthy = await fetch(`http://127.0.0.1:${servicePort}/health`).then(
      (response) => response.ok,
      () => false,
    );
    if (healthy) break;
    await sleep(250);
  }
  return { origin, proxy, servicePort, log: () => serviceLog, persist };
}

/**
 * The session token of a sign-in a browser would make. The service does not hand the token to a
 * request that says it comes from a browser (an `Origin` header), so the run takes it from the
 * session cookie, whose value is the same credential.
 */
export function bearerFromCookie(response: Response): string {
  const found = /session_token=([^;]+)/.exec(response.headers.getSetCookie().join("|"));
  assert(found, "the answer set no session cookie");
  return decodeURIComponent(found[1]!);
}

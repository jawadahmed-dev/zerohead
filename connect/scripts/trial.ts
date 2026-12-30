/** Local mail and the trial's browser setting. Runs in a private copy of connect/, without a proxy. */
import { createHmac, randomBytes, randomUUID } from "node:crypto";
import fs from "node:fs";
import http from "node:http";
import type { AddressInfo } from "node:net";
import { WebSocket } from "ws";
import { assert, es256PrivateJwk } from "./interop-support.js";

const random = () => randomBytes(32).toString("hex");

async function mail() {
  const key = random();
  const page = `/${random()}`;
  let latest = "Waiting for a code. Create your account in zerohead trial.";
  let expires = Infinity;
  const server = http.createServer((req, res) => {
    if (req.headers.host !== host) return void res.writeHead(403).end();
    if (req.method === "GET" && req.url === page) {
      res.writeHead(200, {
        "content-type": "text/plain; charset=utf-8", "cache-control": "no-store", refresh: "3",
        "content-security-policy": "default-src 'none'; frame-ancestors 'none'", "referrer-policy": "no-referrer",
      }).end(Date.now() < expires ? latest : "Ask for a fresh code in zerohead trial.");
      return;
    }
    if (req.method !== "POST" || req.headers.authorization !== `Bearer ${key}`) return void res.writeHead(404).end();
    let text = "";
    req.setEncoding("utf8").on("data", (part: string) => { text += part; if (text.length > 65536) req.destroy(); });
    req.on("end", () => {
      try {
        const digits = /^(\d{6}) is your /.exec(String(JSON.parse(text).subject))?.[1];
        if (req.url === "/emails" && digits) {
          latest = `Your zerohead trial code is ${digits}.`;
          expires = Date.now() + 600_000;
          // Only the terminal that opened the trial. No addresses, messages or codes in logs.
          if (process.stdout.isTTY) console.log(`\n${latest}`);
        }
        res.writeHead(200, { "content-type": "application/json" }).end(JSON.stringify({ id: randomUUID() }));
      } catch { res.writeHead(400).end(); }
    });
  });
  await new Promise<void>((done) => server.listen(0, "127.0.0.1", done));
  const host = `127.0.0.1:${(server.address() as AddressInfo).port}`;
  const keys = "../keys";
  if (!fs.existsSync(keys)) fs.writeFileSync(keys, [
    `BETTER_AUTH_SECRET=${random()}`,
    `ACCESS_PASS_PRIVATE_KEY_JWK='${await es256PrivateJwk(`trial-${randomUUID()}`)}'`,
    `VAPID_PRIVATE_KEY_JWK='${await es256PrivateJwk()}'`,
  ].join("\n"), { mode: 0o600, flag: "wx" });
  fs.writeFileSync("../service.env", [
    fs.readFileSync(keys, "utf8"), "BETTER_AUTH_URL=http://127.0.0.1:47932",
    "VAPID_SUBJECT=mailto:trial@zerohead.example", `RESEND_API_KEY=${key}`,
    "RESEND_FROM='zerohead <account@trial.test>'", `RESEND_API_URL=http://${host}`, "",
  ].join("\n"), { mode: 0o600 });
  fs.writeFileSync("../mail.url", `http://${host}${page}`, { mode: 0o600 });
}

/** Ask only the process just started, and only after it proved it wrote this trial's access file. */
async function browser() {
  const [, , , port, pid, path] = process.argv;
  const access = JSON.parse(fs.readFileSync("../data/access.json", "utf8"));
  assert(Number(port) > 1024 && port !== "4747" && access.pid === Number(pid) && access.url === `http://127.0.0.1:${port}`, "wrong computer");
  const socket = new WebSocket(`ws://127.0.0.1:${port}/ws`);
  const timeout = setTimeout(() => process.exit(1), 20_000);
  const nonce = random();
  const proof = createHmac("sha256", access.proof_key).update(`zerohead-access-v1\n${access.url}\n${nonce}`).digest("hex");
  function call(method: string, params = {}) { socket.send(JSON.stringify({ id: method, method, params })); }
  socket.on("open", () => call("auth.challenge", { nonce }));
  socket.on("message", (data) => {
    const { id, ok, result } = JSON.parse(data.toString());
    if (!id) return;
    assert(ok, "computer refused");
    if (id === "auth.challenge") {
      assert(result.proof === proof, "wrong computer");
      call("auth.login", { token: access.token });
    } else if (id === "auth.login" && path) call("browser.config_set", { binary_path: path });
    else if (id === "browser.status") {
      // General discovery also accepts Windows browsers under WSL. Page pictures need Linux.
      const binary = result.binary?.path;
      console.log(result.ready && typeof binary === "string" && !/\.exe$/i.test(binary) ? "ready" : "missing");
      clearTimeout(timeout);
      socket.close();
    } else call("browser.status");
  });
}

if (process.argv[2] === "mail") await mail();
else await browser();

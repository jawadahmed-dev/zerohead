import { createHmac, randomBytes } from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import WebSocket from "ws";
import { assert } from "./interop-support.js";

type Json = Record<string, unknown>;

/** A direct session with the computer that wrote the test home's access file. */
export class Local {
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

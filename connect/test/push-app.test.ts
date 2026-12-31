import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { createApp } from "../src/app.js";
import { notify } from "../src/trust/notify.js";
import { base64UrlDecode, base64UrlEncode, toArrayBuffer } from "../src/crypto/encoding.js";
import type { Env } from "../src/env.js";
import type { PushFetch } from "../src/push/relay.js";
import { BASE_URL, apiFetch, generateP256PublicKey, signUpUser } from "./helpers.js";

const FID = "dQw4w9WgXcQ_aBcDeFgHiJ";
const RSA = { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256", modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]) };

async function setup() {
  const pair = (await crypto.subtle.generateKey(RSA, true, ["sign", "verify"])) as CryptoKeyPair;
  const der = new Uint8Array((await crypto.subtle.exportKey("pkcs8", pair.privateKey)) as ArrayBuffer);
  const label = "PRIVATE KEY";
  const account = {
    project_id: "zerohead-test",
    client_email: `sender-${crypto.randomUUID()}@zerohead-test.example`,
    private_key: `-----BEGIN ${label}-----\n${btoa(String.fromCharCode(...der))}\n-----END ${label}-----\n`,
  };
  const withGoogle: Env = { ...env, FCM_SERVICE_ACCOUNT: JSON.stringify(account) };

  const owner = await signUpUser(`app-push-${crypto.randomUUID()}@example.com`);
  const post = async (path: string, name: string) =>
    (await (
      await apiFetch(path, {
        method: "POST",
        headers: { "Content-Type": "application/json", Cookie: owner.cookie },
        body: JSON.stringify({ name, public_key: (await generateP256PublicKey()).base64url }),
      })
    ).json()) as { credential: string; device: { id: string } };
  const { credential } = await post("/v1/computers", "Mac");
  const { device } = await post("/v1/devices", "Phone");

  const calls: Array<{ url: string; auth: string | null; body: string }> = [];
  const answers: Response[] = [];
  const pushFetch: PushFetch = async (input, init) => {
    expect(init?.redirect).toBe("manual");
    const url = String(input);
    calls.push({ url, auth: new Headers(init?.headers).get("authorization"), body: String(init?.body) });
    if (url === "https://oauth2.googleapis.com/token") {
      return Response.json({ access_token: `token-${calls.length}`, expires_in: 3600 });
    }
    return answers.shift() ?? Response.json({ name: "projects/zerohead-test/messages/1" });
  };
  const app = createApp({ pushFetch });
  const register = (body: unknown, service: Env = withGoogle) =>
    app.fetch(
      new Request(`${BASE_URL}/v1/devices/${device.id}/push-subscription`, {
        method: "PUT",
        headers: { "Content-Type": "application/json", Cookie: owner.cookie, Origin: BASE_URL },
        body: JSON.stringify(body),
      }),
      service,
    );
  const send = (body: Record<string, unknown> = {}) =>
    app.fetch(
      new Request(`${BASE_URL}/v1/push/send`, {
        method: "POST",
        headers: { "Content-Type": "application/json", Authorization: `Bearer ${credential}` },
        body: JSON.stringify({ device_id: device.id, ciphertext: base64UrlEncode(new Uint8Array([1, 2, 3])), ttl: 60, ...body }),
      }),
      withGoogle,
    );
  const stored = () => env.DB.prepare("SELECT endpoint FROM push_subscriptions WHERE device_id = ?").bind(device.id).first("endpoint");
  const messages = () => calls.filter(({ url }) => url.includes("messages:send")).map(({ body }) => JSON.parse(body).message);
  return { account, publicKey: pair.publicKey, register, send, stored, calls, answers, messages,
    device, withGoogle, owner, pushFetch };
}

const code = async (response: Response) => ((await response.json()) as { error: { code: string } }).error.code;

describe("Notifications for the Android app (FCM)", () => {
  it("refuses cached browser enrollments, never delivers a stale URL and still takes the phone", async () => {
    const { owner, device, register, stored, send, calls, messages } = await setup();
    expect((await apiFetch("/v1/push/vapid-public-key")).status).toBe(404);
    for (const endpoint of ["https://fcm.googleapis.com/send/old", "https://updates.push.services.mozilla.com/old", "http://127.0.0.1:1234/old"]) {
      expect((await register({ endpoint })).status).toBe(400);
      expect((await register({ endpoint, fid: FID })).status).toBe(400);
      await env.DB.prepare(`INSERT OR REPLACE INTO push_subscriptions(device_id,user_id,endpoint,created_at,updated_at)
        VALUES(?,?,?,1,1)`).bind(device.id, owner.user.id, endpoint).run();
      expect(await code(await send())).toBe("push_subscription_not_found");
      expect(await stored()).toBeNull();
    }
    expect(calls).toHaveLength(0);
    expect((await register({ fid: FID })).status).toBe(200);
    expect((await send()).status).toBe(200);
    expect(messages()[0].fid).toBe(FID);
    expect((await apiFetch(`/v1/devices/${device.id}/push-subscription`, { method: "DELETE", headers: { Cookie: owner.cookie } })).status).toBe(200);
    expect(await code(await send())).toBe("push_subscription_not_found");
    expect(messages()).toHaveLength(1);
  });

  it("checks ownership, limits and redirects before delivering", async () => {
    const a = await setup(), b = await setup();
    await a.register({ fid: FID });
    expect((await b.send({ device_id: a.device.id })).status).toBe(404);
    expect(b.calls).toHaveLength(0);
    for (const bad of [{ ttl: -1 }, { ttl: 2419201 }, { urgency: "unknown" }, { ciphertext: base64UrlEncode(new Uint8Array(4097)) }]) {
      expect((await a.send(bad)).status).toBe(400);
    }
    expect(a.calls).toHaveLength(0);
    a.answers.push(Response.redirect("https://other.example/"));
    expect((await a.send()).status).toBe(502);
    expect(a.calls).toHaveLength(2);
    expect(await a.stored()).toBe(`fcm:${FID}`);
  });
  it("sends only an account hint and gives approval requests high priority", async () => {
    const { owner, register, device, withGoogle, pushFetch, messages } = await setup();
    await register({ fid: FID });
    await env.DB.prepare(`UPDATE devices SET key_id = ?, credential_hash = ?, may_approve = 1 WHERE id = ?`)
      .bind(crypto.randomUUID(), crypto.randomUUID(), device.id).run();
    await notify(withGoogle, owner.user.id, "request", { pushFetch });
    await notify(withGoogle, owner.user.id, "changed", { pushFetch });
    expect(messages()).toEqual(["HIGH", "NORMAL"].map(priority => ({ fid: FID, data: { account: "1" }, android: { priority, ttl: "600s" } })));
  });
  it("signs in at Google with the service account and passes the ciphertext on as data", async () => {
    const { account, publicKey, register, send, calls, messages } = await setup();
    expect((await register({ fid: FID })).status).toBe(200);
    expect(await (await send()).json()).toEqual({ delivered: true, status: 200 });

    const [signIn, message] = calls;
    const assertion = new URLSearchParams(signIn!.body).get("assertion")!.split(".");
    const claims = JSON.parse(new TextDecoder().decode(base64UrlDecode(assertion[1]!)));
    expect(claims).toMatchObject({ iss: account.client_email, scope: "https://www.googleapis.com/auth/firebase.messaging" });
    const signed = new TextEncoder().encode(`${assertion[0]}.${assertion[1]}`);
    expect(await crypto.subtle.verify(RSA.name, publicKey, toArrayBuffer(base64UrlDecode(assertion[2]!)), signed)).toBe(true);

    expect(message!.url).toBe("https://fcm.googleapis.com/v1/projects/zerohead-test/messages:send");
    expect(message!.auth).toBe("Bearer token-1");
    expect(messages()).toEqual([{ fid: FID, data: { m: "AQID" }, android: { priority: "HIGH", ttl: "60s" } }]);

    // The next one uses the same token. A live status takes the place of the one before.
    await send({ urgency: "normal", replaces: true });
    expect(calls.filter(({ url }) => url.includes("oauth2"))).toHaveLength(1);
    expect(messages()[1].android).toEqual({ priority: "NORMAL", ttl: "60s", collapse_key: "live" });
  });

  it("sends a message without its words when Google could not carry them", async () => {
    const { register, send, messages } = await setup();
    await register({ fid: FID });
    expect((await send({ ciphertext: base64UrlEncode(new Uint8Array(3_500)) })).status).toBe(200);
    expect(messages()[0].data).toEqual({ long: "1" });
  });

  it("asks for a new token once when Google refuses the kept one", async () => {
    const { register, send, calls, answers } = await setup();
    await register({ fid: FID });
    answers.push(new Response(null, { status: 401 }));
    expect((await send()).status).toBe(200);
    expect(calls.map(({ url }) => url.includes("oauth2"))).toEqual([true, false, true, false]);
  });

  it("forgets a phone only when Google says that the app is gone", async () => {
    const { register, send, stored, answers } = await setup();
    await register({ fid: FID });
    answers.push(Response.json({ error: { status: "NOT_FOUND" } }, { status: 404 }));
    const failed = await send();
    expect([failed.status, await code(failed)]).toEqual([502, "push_delivery_failed"]);
    expect(await stored()).toBe(`fcm:${FID}`);

    answers.push(Response.json({ error: { status: "NOT_FOUND", details: [{ errorCode: "UNREGISTERED" }] } }, { status: 404 }));
    const gone = await send();
    expect([gone.status, await code(gone)]).toEqual([410, "push_subscription_gone"]);
    expect(await stored()).toBeNull();
  });

  it("refuses a wrong ID, an app address given as an endpoint, and a service without Google", async () => {
    const { register, stored } = await setup();
    for (const body of [{ fid: "short" }, { fid: `${FID}/../x` }, { fid: 5 }, { endpoint: `fcm:${FID}` }]) {
      const refused = await register(body);
      expect([refused.status, await code(refused)]).toEqual([400, "invalid_push_endpoint"]);
    }
    for (const FCM_SERVICE_ACCOUNT of [undefined, "", "not json", "{}"]) {
      const refused = await register({ fid: FID }, { ...env, FCM_SERVICE_ACCOUNT });
      expect([refused.status, await code(refused)]).toEqual([503, "app_push_unavailable"]);
    }
    expect(await stored()).toBeNull();
  });
});

# zerohead Connect Protocol Specification (v1, revision 7)

Revision 2 adds pairing by code (§10), revision 3 hook deliveries for Composio triggers (§12), revision 4 email about zerohead (§13), revision 5 signing in to an app (§14), revision 6 codes by email for an account (§15) and signing in with Google (§16), and revision 7 the trust list (§17) with approvals (§18). Revisions 2 to 6 only add. Revision 7 changes who a computer lets in, for an account that has a list (§11).

This document specifies the complete wire protocol for **zerohead Connect**: the hosted account service, WebSocket relay, offline-verifiable access passes, end-to-end encryption (E2EE), and Web Push relay.

It is the single contract for:
- the hosted Connect service (`connect/`, TypeScript on Cloudflare Workers),
- the computer client (`crates/link`, Rust),
- the phone/browser device library (`connect/device/`, TypeScript; the web app calls it), and
- the Android and iPhone apps (`mobile/shared`, Kotlin), a client that is not a browser.

---

## 1. Conventions

- **Base URL:** `<CONNECT_URL>` (e.g., `https://connect.zerohead.example`, or `http://127.0.0.1:8787` locally). No trailing slash when used as JWT `iss`.
- **JSON field names:** `snake_case` on all `/v1/*` routes and JWT custom claims. (Better Auth `/api/auth/*` routes follow Better Auth's conventions as noted in §2–§3.)
- **Timestamps:**
  - `/v1/*` JSON fields ending in `_at`: Unix milliseconds (`integer`, UTC).
  - JWT `iat` / `exp` claims: Unix seconds (`integer`, UTC), per RFC 7519.
- **Binary encoding in JSON:** URL-safe Base64 without padding (`base64url`, RFC 4648 §5: alphabet `A-Z a-z 0-9 - _`, no `=`).
- **P-256 public keys:** Raw uncompressed SEC1 format: **65 bytes**, `0x04 || X (32-byte big-endian) || Y (32-byte big-endian)`, encoded as an 87-character unpadded `base64url` string in JSON.
- **Public key hash (`device_pub_hash`):** `base64url_nopad(SHA-256(raw_65_byte_p256_public_key))` (always 43 characters).
- **IDs:** Lowercase hyphenated UUID strings.
- **Error envelope on `/v1/*` and Connect-handled routes:**
  ```json
  {
    "error": {
      "code": "string_error_code",
      "message": "Human-readable description",
      "details": {}
    }
  }
  ```
  `details` is omitted when not applicable. Common error codes: `invalid_json` (400), `invalid_request` (400), `invalid_public_key` (400), `invalid_push_endpoint` (400), `unauthenticated` (401), `invalid_origin` (403), `invalid_pairing_code` (400), `plan_limit_exceeded` (403), `device_not_registered` (403), `computer_not_found` (404), `device_not_found` (404), `pairing_not_found` (404), `push_subscription_not_found` (404), `method_not_allowed` (405), `too_many_paired_devices` (403), `rate_limited` (429), `push_subscription_gone` (410), `upgrade_required` (426), `push_delivery_failed` (502), `internal_error` (500).

---

## 2. Authentication Methods

| Auth Type | How it is sent | Who uses it |
|---|---|---|
| **Account device** | `Authorization: Bearer zhd_…` (made by the app; §18.1) | The listed app itself. Only the methods in §18; never a Better Auth session or a computer credential |
| **Approval ticket** | `Authorization: Bearer zhr_…` | Only the `/v1/approvals/mine` routes of §18.5 |
| **Account Session** | Better Auth session cookie (`Cookie`) **or** `Authorization: Bearer <session_token>` | Browser/phone PWA; computer during initial linking right after device-code flow |
| **Computer Credential** | `Authorization: Bearer <credential>` (prefix `zhc_`, returned once by `POST /v1/computers`) | Active computer for relay socket, `GET /v1/computers/me`, `GET /v1/computers/me/devices`, push, hooks and app sign-in. §18.1–5 govern trust reads, approvals and unlinking. Pairing (§10.1) is only for accounts without a list. |
| **Device Credential** | `Authorization: Bearer <credential>` (prefix `zhd_`, returned once by `POST /v1/pairing/redeem`), or, in a browser, the `HttpOnly` cookie `zh_device` (`__Host-zh_device` over https) that the same call sets | A device paired to one computer with a code (§10): the access pass and relay socket for that computer, its own push subscription, `GET /v1/pairing/session` and `DELETE /v1/devices/me`. Nothing else: never an account route, never another computer |
| **Public (none)** | No credentials required | `GET /health`, `POST /v1/pairing/redeem`, `GET /v1/pairing/session`, `GET /.well-known/jwks.json`, `GET /v1/push/vapid-public-key`, `GET /device`, sign-up/sign-in/device-code initiation |

**Important:** Better Auth's session-JWT endpoint (`/api/auth/token`) is disabled and Better Auth's JWT plugin is not mounted. Account session tokens are opaque Better Auth tokens and can never be verified as access passes.

---

## 3. Accounts and Device-Code Flow

Connect accepts only the exact `/api/auth/` methods and paths in §3.1, the computer and browser calls of §3.2, `POST /api/auth/change-password` (§15.3) and `GET /api/auth/callback/google` (§16). All others, including `POST /api/auth/verify-password`, return `404`. The complete list is in `README.md`. Connect handles the browser device-authorization steps itself.

### 3.1 Email/Password Sign-Up and Sign-In

| Method | Path | Auth | Request JSON | Response |
|---|---|---|---|---|
| `POST` | `/api/auth/sign-up/email` | Public | `{"email","password","name"}` | `200` `{token, user}` + `Set-Cookie` + `set-auth-token` header |
| `POST` | `/api/auth/sign-in/email` | Public | `{"email","password"}` | `200` `{token, user}` + `Set-Cookie` + `set-auth-token` header |
| `GET` | `/api/auth/get-session` | Session | — | `200` `{session, user}` or `null` |
| `POST` | `/api/auth/sign-out` | Session | `{}` | `200` `{success: true}` |

Non-browser clients may store the opaque `token` from the JSON response (or `set-auth-token` header) and send `Authorization: Bearer <token>` on subsequent requests.

`POST /api/auth/sign-in/email` counts wrong email/password answers in D1. A foreign origin or cross-site request is refused before taking a place. An in-flight request reserves a place for at most one minute. A success, malformed request or service error releases it. A wrong password keeps its place for the applicable rolling windows:

- Every network and email address pair: 10 failures in 15 minutes and 30 in a day. Email addresses are trimmed and lowercased.
- On an unknown network only: 20 failures in 10 minutes and 100 in a day for the network (§10.4), and 100 in a day for the email address across unknown networks. **Known networks skip all three shared limits**, never the pair limits.
- Connect remembers each account's 10 most recent networks used to sign in or reset its password for 90 days as keyed hashes. A successful reset forgets earlier networks, remembers only the network that completed the reset, and clears the failures of that network and address, so the owner can sign in at once, also after trying a forgotten password too often. A full window answers `429` with `Retry-After` in seconds until all blocking limits have room, based on the current attempts. `/api/auth/list-sessions` is disabled (`404`).

**Sign-ups** have a limit of 20 an hour and 60 a day for each network (§10.4), refused ones included, because each costs a password hash. `429` with `Retry-After`. A request from another origin is refused before it is counted.

**Where a request comes from.** The service refuses a browser request that does not come from `<CONNECT_URL>`. It decides this on the server, from the request's own headers, and does not rely on cookie attributes such as `SameSite`. Three rules apply:

1. **Sign-up and sign-in.** A request to `POST /api/auth/sign-up/email` or `POST /api/auth/sign-in/email` that carries a cookie, an `Origin` or `Referer` header, or any Fetch Metadata header (`Sec-Fetch-Site`, `Sec-Fetch-Mode`, `Sec-Fetch-Dest`) MUST have an `Origin` whose origin equals that of `<CONNECT_URL>` (when there is no `Origin`, the `Referer` is used instead). Otherwise the service answers `403` in Better Auth's error shape, `{"message": "...", "code": "..."}`, with one of three codes: `MISSING_OR_NULL_ORIGIN` when neither header is present, `INVALID_ORIGIN` when the origin is another one, and `CROSS_SITE_NAVIGATION_LOGIN_BLOCKED` when the request is a cross-site navigation (`Sec-Fetch-Site: cross-site` with `Sec-Fetch-Mode: navigate`).
2. **The other `/api/auth/*` routes** handled by Better Auth apply the same Origin check to any state-changing request that carries a cookie. The device-code approval routes have their own stricter rule (§3.2).
3. **Every `/v1/*` route**, whatever its method and including the relay WebSocket upgrades, is refused with `403 invalid_origin` (in the `/v1` error envelope of §1) when the request has an `Origin` header that is not exactly the origin of `<CONNECT_URL>` (`null` included), or a `Sec-Fetch-Site` header other than `same-origin` or `none`. A browser attaches `Origin` to every request that changes state and to every WebSocket, so a page on another site, or on a sibling subdomain, cannot register a device, unlink a computer, fetch an access pass or open a relay socket with the owner's cookie.

Every browser sends these headers, so the pages that sign up, sign in and use `/v1/*` have to be served from `<CONNECT_URL>`; no other origin is trusted. A client that is not a browser, such as the computer or a script, sends none of these headers and is not affected: it is authenticated by its bearer token or computer credential alone.

### 3.2 Device-Code Flow for Computers (RFC 8628)

Allowed `client_id` values: `"zerohead-cli"`, `"zerohead-server"`.

**CSRF & phishing invariants:**
- `GET /device` (with or without `?user_code=`) NEVER mutates server state—it never claims, approves, or denies a code on page load.
- Better Auth's state-changing `GET /api/auth/device` endpoint is **blocked at the router** (`404 not_found`). A poll that sees a live unclaimed code returns `400 authorization_pending` without consuming it, even if approval arrives during that poll.
- All browser device-code inspection, approval, and denial endpoints are `POST` handlers that require BOTH a valid Account Session AND an `Origin` header strictly matching `<CONNECT_URL>`'s origin (and `Sec-Fetch-Site: same-origin` if that header is present). Cross-origin or missing-`Origin` requests are rejected with `403 invalid_origin`.
- Claiming a pending code to the signed-in account happens **only** inside `POST /api/auth/device/approve` and `POST /api/auth/device/deny` upon explicit user action.

1. **Computer requests a device code:**
   - `POST /api/auth/device/code` (Public, `application/json` or `application/x-www-form-urlencoded`)
   - Request:
     ```json
     { "client_id": "zerohead-server", "scope": "computer:link" }
     ```
   - Response `200` (`Cache-Control: no-store`):
     ```json
     {
       "device_code": "<40-char opaque secret>",
       "user_code": "ABCD1234",
       "verification_uri": "<CONNECT_URL>/device",
       "verification_uri_complete": "<CONNECT_URL>/device?user_code=ABCD1234",
       "expires_in": 900,
       "interval": 5
     }
     ```
   - The computer displays `verification_uri` (or `verification_uri_complete`) and `user_code` to the owner.

2. **Owner opens the approval page in a browser:**
   - `GET /device` or `GET /device?user_code=ABCD1234` serves the minimal HTML approval UI (`Cache-Control: no-store`).
   - Loading the page performs no state-changing requests.
   - If the owner is not signed in, the page signs them in via `POST /api/auth/sign-in/email`.
   - The page displays the code and a prominent warning asking the owner to confirm it matches the code shown on their own computer, and instructing them to approve only a sign-in they started themselves and never approve a code someone sent them.

3. **Optional read-only code inspection (does not claim or mutate state):**
   - `POST /api/auth/device/verify` (Account Session + mandatory same-origin `Origin: <CONNECT_URL>`)
   - Request: `{"userCode": "ABCD1234"}`
   - Response `200` (`Cache-Control: no-store`):
     ```json
     {
       "user_code": "ABCD1234",
       "status": "pending",
       "client_id": "zerohead-server",
       "scope": "computer:link"
     }
     ```
   - Errors: `400 invalid_request` / `expired_token`, `401 unauthenticated`, `403 invalid_origin` / `access_denied`.

4. **Owner explicitly approves or denies (claims and completes atomically):**
   - Approve: `POST /api/auth/device/approve` (Account Session + mandatory same-origin `Origin: <CONNECT_URL>`)
     - Request: `{"userCode": "ABCD1234"}` *(camelCase `userCode` per Better Auth)*
     - Response `200`: `{"success": true}`
   - Deny: `POST /api/auth/device/deny` (Account Session + mandatory same-origin `Origin: <CONNECT_URL>`)
     - Request: `{"userCode": "ABCD1234"}`
     - Response `200`: `{"success": true}`
   - Errors: `400 invalid_request` / `expired_token`, `401 unauthenticated`, `403 invalid_origin` / `access_denied` (another user claimed the code).

5. **Computer polls for the token:**
   - `POST /api/auth/device/token` (Public). The service answers `slow_down` when a poll reaches it less than `interval` seconds after it handled the previous one. The computer therefore waits at least `interval` seconds **after receiving the previous answer** before it sends the next poll; counting from when it sent the previous request is not enough, because that request may have been slow to arrive.
   - Request:
     ```json
     {
       "grant_type": "urn:ietf:params:oauth:grant-type:device_code",
       "device_code": "<device_code>",
       "client_id": "zerohead-server"
     }
     ```
   - While pending (`400`): `{"error": "authorization_pending", "error_description": "..."}`.
   - If polled too fast (`400`): `{"error": "slow_down", "error_description": "..."}`.
   - If denied (`400`): `{"error": "access_denied", ...}`.
   - If expired (`400`): `{"error": "expired_token", ...}`.
   - On approval (`200`, `Cache-Control: no-store`, one-time consumption):
     ```json
     {
       "access_token": "<Better Auth session token>",
       "token_type": "Bearer",
       "expires_in": 604800,
       "scope": "computer:link"
     }
     ```

6. **Computer links itself:**
   - Using `Authorization: Bearer <access_token>`, the computer calls `POST /v1/computers` (§4.3) to register its long-lived P-256 public key and obtain its `computer_id` and long-lived `credential` (`zhc_...`).
   - After storing `(computer_id, credential)` locally, the computer should discard `<access_token>` (and optionally call `POST /api/auth/sign-out` with it).

---

## 4. HTTP API Routes (`/v1/*` and Discovery)

### 4.1 Discovery & Health

#### `GET /health`
- **Auth:** Public
- **Response `200`:** `{"ok": true, "service": "zerohead-connect"}`

#### `GET /.well-known/jwks.json`
- **Auth:** Public (`Cache-Control: public, max-age=300`)
- **Response `200`:**
  ```json
  {
    "keys": [
      {
        "kty": "EC",
        "crv": "P-256",
        "alg": "ES256",
        "use": "sig",
        "kid": "key-2026-11",
        "x": "<base64url 32 bytes>",
        "y": "<base64url 32 bytes>"
      }
    ]
  }
  ```

#### `GET /v1/push/vapid-public-key`
- **Auth:** Public (`Cache-Control: public, max-age=300`)
- **Response `200`:**
  ```json
  { "vapid_public_key": "<base64url 65-byte uncompressed P-256 public key>" }
  ```

### 4.2 Account & Plan

#### `GET /v1/me`
- **Auth:** Account Session or Account device
- **Response `200`:**
  ```json
  {
    "user": { "id": "...", "email": "alice@example.com", "name": "Alice", "email_confirmed": true },
     "plan": { "id": "free", "max_computers": 1, "max_devices": 3, "max_trusted": 3 },
     "usage": { "computers": 1, "devices": 1, "trusted": 1 }
  }
  ```

**Plans:** `free` (3 installations; every account starts on it) and `unlimited` (1,000,000, `migrations/0004_unlimited_plan.sql`). Without a list, `free` permits 1 computer and 3 account devices. With a list, only installations count (§18.4); `max_computers` no longer applies. Both plans permit at most 3 approvers. An account's plan is its row in `account_plans`, set by hand in the database; no route changes it. A device paired by code (§10) counts toward neither.

**Plan limit error (`403`):** Exceeding `max_computers` on `POST /v1/computers` or `max_devices` on `POST /v1/devices` returns:
```json
{
  "error": {
    "code": "plan_limit_exceeded",
    "message": "Your free plan allows at most 1 computer(s)",
    "details": {
      "resource": "computer",
      "plan": "free",
      "limit": 1,
      "current": 1
    }
  }
}
```
(`details.resource` is `"computer"` or `"device"`.)

### 4.3 Computers

#### `POST /v1/computers`
- **Auth:** Account Session or Account device. For an account with a list, include `server_id`; registration reserves a waiting computer only (§18.5).
- **Request:**
  ```json
  {
    "name": "MacBook Pro",
    "public_key": "<base64url 65-byte uncompressed P-256 HPKE public key>"
  }
  ```
- **Validation:** `name` trimmed 1–100 chars; `public_key` must decode to a valid 65-byte uncompressed point on NIST P-256.
- **Response `201`:**
  ```json
  {
    "computer": {
      "id": "uuid",
      "user_id": "user-id",
      "name": "MacBook Pro",
      "public_key": "<normalized base64url>",
      "created_at": 1764350000000,
      "updated_at": 1764350000000,
      "last_seen_at": null
    },
    "credential": "zhc_<43-char random base64url>"
  }
  ```
  `credential` is returned **once** and stored only as a SHA-256 hash on the server.
- **Errors:** `400 invalid_json` / `invalid_request` / `invalid_public_key`, `401 unauthenticated`, `403 plan_limit_exceeded`.

#### `GET /v1/computers`
- **Auth:** Account Session or Account device. Only active computers are listed.
- **Response `200`:**
  ```json
  {
    "computers": [
      {
        "id": "uuid",
        "user_id": "user-id",
        "name": "MacBook Pro",
        "public_key": "<base64url>",
        "created_at": 1764350000000,
        "updated_at": 1764350000000,
        "last_seen_at": 1764350100000,
        "online": true
      }
    ]
  }
  ```

#### `GET /v1/computers/me`
- **Auth:** Computer Credential
- **Response `200`:** `{"computer": { ... }}` (without `online`).

#### `DELETE /v1/computers/me`
- **Auth:** Computer Credential, only for a computer from before or a waiting reservation. A listed computer needs a signed removal (§18.4).
- **Behavior:** The computer unlinks itself: the same as `DELETE /v1/computers/:computerId` for its own ID (the computer is deleted from D1, its credential stops working, its plan slot is freed, and its Durable Object closes the computer socket and every device socket with `4003` `computer_unlinked`).
- **Response `200`:** `{"unlinked": true, "computer_id": "uuid"}`
- **Errors:** `401 unauthenticated` (also when the computer was already unlinked).
- **Why it exists:** the owner must be able to unlink a computer from that computer alone. After linking, the computer keeps only its credential and discards the account session (§3.2 step 6), so it cannot call the account-session route. A holder of the credential can already take over the computer's relay socket (§6.1), so letting it delete the computer adds no power beyond ending that computer's link.

#### `GET /v1/computers/me/devices`
- **Auth:** Computer Credential
- **Response `200`:** `{"devices": [{"id": "uuid", "name": "Alice's iPhone"}]}`: every device registered to the computer's account, oldest first, and the devices paired to this computer with a code (§10). A device paired to another computer of the account is not listed.
- **Errors:** `401 unauthenticated`.
- **Why it exists:** the access pass names a device by ID only, and the computer shows the owner each device under the name it was registered with. The computer calls it after it has accepted a session, never to decide whether to accept one.

#### `GET /v1/computers/:computerId/status`
- **Auth:** Account Session (must own `computerId`)
- **Response `200`:**
  ```json
  { "computer_id": "uuid", "online": true, "device_connections": 1 }
  ```
- **Errors:** `401 unauthenticated`, `404 computer_not_found`.

#### `PATCH /v1/computers/:computerId`
- **Auth:** Account Session (must own `computerId`), only for an active legacy computer. `409 approval_needed` for a listed, waiting or rejoining computer.
- **Request:** `{"name": "Workstation"}`
- **Response `200`:** `{"computer": { ... }}`
- **Errors:** `400 invalid_request`, `401 unauthenticated`, `404 computer_not_found`.

#### `DELETE /v1/computers/:computerId`
- **Auth:** Account Session (must own `computerId`), only before first trust. After that, only a trusted device discarding a waiting or rejoining computer (§18.5). Listed hosts require signed removal (§18.4).
- **Behavior:** Deletes the computer from D1 (invalidating its credential and freeing its plan slot) and immediately invokes the computer's Durable Object to close the computer socket and all connected device sockets with close code `4003` (`computer_unlinked`).
- **Response `200`:** `{"unlinked": true, "computer_id": "uuid"}`
- **Errors:** `401 unauthenticated`, `404 computer_not_found`.

### 4.4 Devices

#### `POST /v1/devices`
- **Auth:** Account Session. With a list this returns `409 approval_needed` (§18.5).
- **Request:**
  ```json
  {
    "name": "Alice's iPhone",
    "public_key": "<base64url 65-byte uncompressed P-256 ECDH HPKE sender public key>"
  }
  ```
  The device's `public_key` MUST be the raw 65-byte uncompressed public key of the device's long-lived NIST P-256 **ECDH** key pair used for HPKE auth mode (`mode_auth`, §7.1). Web clients MUST generate this key pair as non-extractable and store the `CryptoKeyPair` in IndexedDB (§7.1).
- **Response `201`:**
  ```json
  {
    "device": {
      "id": "uuid",
      "user_id": "user-id",
      "name": "Alice's iPhone",
      "public_key": "<normalized base64url>",
      "public_key_hash": "<43-char base64url SHA-256>",
      "computer_id": null,
      "created_at": 1764350000000,
      "updated_at": 1764350000000
    }
  }
  ```
  `computer_id` (revision 2) is `null` for a device registered from an account session. It names a computer only for a device paired with a code (§10), which `POST /v1/devices` never creates.
- **Errors:** `400 invalid_request` / `invalid_public_key`, `401 unauthenticated`, `403 plan_limit_exceeded`.

#### `GET /v1/devices`
- **Auth:** Account Session or Account device (the latter also sees devices from before, §18.4).
- **Response `200`:** `{"devices": [ ... ]}`: the account's own devices. A device paired to a computer with a code (§10) is not listed and does not count against `max_devices`.

#### `DELETE /v1/devices/:deviceId`
- **Auth:** Account Session (must own `deviceId`), only for devices from before. Listed devices need a signed entry (§18.4).
- **Behavior:** Deletes the device and its push subscription from D1, and immediately notifies all of the account's computer Durable Objects to close any active sockets for `deviceId` with close code `4004` (`device_removed`).
- **Response `200`:** `{"removed": true, "device_id": "uuid"}`
- **Errors:** `401 unauthenticated`, `404 device_not_found`.

### 4.5 Access Passes

#### `POST /v1/computers/:computerId/access-pass`
- **Auth:** Account device for itself and an active computer of the account, Account Session for a device from before (must own both `computerId` and `device_id`), or a paired Device Credential for its own device and computer only (§10).
- **Request:** `{"device_id": "uuid"}`
- **Response `200`** (`Cache-Control: no-store`):
  ```json
  {
    "token": "<compact ES256 JWS>",
    "expires_at": 1764350060000,
    "computer_id": "uuid",
    "computer_public_key": "<base64url 65-byte P-256 key>",
    "device_id": "uuid"
  }
  ```
- **Errors:** `400 invalid_request`, `401 unauthenticated`, `404 computer_not_found`, `404 device_not_found`. A device paired to one computer (§10) gets `404` for any other computer, and an account session gets `404 device_not_found` when it asks for a pass for that device on another computer.

The pass is the same for a paired device as for any other: `sub` is the user ID of the account that owns the computer, so the computer verifies it exactly as in §5.2, with no new rule.

---

## 5. Access Pass Format & Offline Verification

The computer verifies access passes **offline** using cached keys from `GET /.well-known/jwks.json`. The Connect service never sees the local session the computer subsequently issues to the phone.

### 5.1 Token Structure (JWS Compact Serialization, RFC 7515)

- **Protected Header:**
  ```json
  {
    "alg": "ES256",
    "typ": "zerohead-access-pass+jwt",
    "kid": "<key id present in /.well-known/jwks.json>"
  }
  ```
- **Payload Claims:**
  ```json
  {
    "iss": "<CONNECT_URL>",
    "aud": "<computer_id>",
    "sub": "<account user_id>",
    "device_id": "<device_id>",
    "device_pub_hash": "<base64url_nopad(SHA-256(device_raw_65_byte_pubkey))>",
    "scope": "computer:connect",
    "jti": "<unique UUID>",
    "iat": 1764350000,
    "exp": 1764350060
  }
  ```
- **Signature:** ES256 (ECDSA P-256 with SHA-256), raw 64-byte IEEE P1363 `(r || s)` encoded as `base64url`.
- **Lifetime:** 60 seconds (`exp - iat == 60`).

### 5.2 Mandatory Computer Verification Rules

Every access-pass verifier **MUST** require ALL FIVE expected identity bindings as non-optional inputs—there MUST NOT be a mode that skips any of them:
- `expected_issuer`: configured `<CONNECT_URL>` (no trailing slash)
- `expected_computer_id`: this computer's own `computer_id`
- `expected_user_id`: the account `user_id` this computer is linked to
- `expected_device_id`: the `device_id` received from the relay in the `OPEN` frame for this `conn_id`
- `expected_device_pub_hash`: `base64url_nopad(SHA-256(pkS))` (43 chars) computed from the 65-byte `pkS` used to authenticate the HPKE `mode_auth` handshake (§7.3)

The verifier **MUST** perform every step below in order and reject the pass on the first failure:

1. **Require all expected bindings:** Reject immediately if any of `expected_issuer`, `expected_computer_id`, `expected_user_id`, `expected_device_id` is missing/empty, or if `expected_device_pub_hash` is not a 43-character string.
2. **Compact 3-part JWS:** Split on `.` and require exactly 3 non-empty segments (`header_b64`, `payload_b64`, `signature_b64`). Immediately rejects opaque Better Auth session tokens.
3. **Decode segments:** Base64url-decode (no padding) and UTF-8 JSON-parse the header and payload as JSON objects; base64url-decode the signature and require exact length **64 bytes**.
4. **Protected header checks:**
   - `alg` MUST equal `"ES256"` (reject `"none"` or any other algorithm).
   - `typ` MUST equal `"zerohead-access-pass+jwt"` (reject `"JWT"`, missing `typ`, or any session JWT).
   - `kid` MUST be a non-empty string.
5. **JWKS key lookup & ES256 signature verification:**
   - Find a JWK in the cached JWKS matching `kid`, `kty == "EC"`, `crv == "P-256"`, `use == "sig"` (if present), and `alg == "ES256"` (if present).
   - If `kid` is unknown, refresh `/.well-known/jwks.json` at most once (rate-limited) before rejecting.
   - Verify the 64-byte IEEE P1363 `(r || s)` ECDSA P-256 SHA-256 signature over `ASCII(header_b64 + "." + payload_b64)`.
6. **Issuer check:** `iss` MUST be a string strictly equal to `expected_issuer`.
7. **Audience check:** `aud` MUST be a string (NOT an array) strictly equal to `expected_computer_id`.
8. **Subject check:** `sub` MUST be a non-empty string strictly equal to `expected_user_id`.
9. **Device ID check:** `device_id` MUST be a non-empty string strictly equal to `expected_device_id`.
10. **Device public-key hash check:** `device_pub_hash` MUST be a 43-character string strictly equal to `expected_device_pub_hash`.
11. **Scope check:** `scope` MUST strictly equal `"computer:connect"`.
12. **Integer timestamp checks:** `iat` and `exp` MUST BOTH be JSON numbers that are **finite integers** (reject floats/fractional numbers such as `1764350000.5`, strings, `NaN`, or infinities), with `exp > iat` and `exp - iat <= 300`.
13. **Validity window checks:** With `now = current_unix_seconds` and `clock_skew` (default `0`, recommended maximum `30` seconds):
    - Require `now < exp + clock_skew` (otherwise reject as expired).
    - Require `iat <= now + clock_skew` (otherwise reject as not yet valid).
14. **Token ID (`jti`) check and replay cache (do this last):** `jti` MUST be a non-empty string. The computer MUST keep a replay cache of the `jti` values it has accepted and MUST reject a pass whose `jti` is already in it.
    - Run this check only after every other rule in this list has passed, as one atomic check-and-insert, so two connections racing with the same pass cannot both succeed.
    - Keep each `jti` until `exp + clock_skew` has passed. After that the pass is rejected as expired anyway.
    - The cache may live in memory only. To stay safe across a restart, the computer MUST also reject any pass whose `iat` is earlier than the start time of its current process minus `clock_skew`. The device then requests a fresh pass and retries.
    - This is REQUIRED, not optional: without it a relay can replay a recorded Message 0 (§7.3) on a second connection, which recreates the same HPKE context there.
    - The computer MAY release a `jti` it has just reserved in one case only: it abandons that handshake before the session exists. That means it has not opened or sealed any message under that HPKE context other than Message 0, and has not handed the session to its application (for example because the application's queue of new sessions is full, or exporting the reply key failed). The same pass can then be presented again. Nothing was encrypted under the abandoned context, so accepting the same Message 0 later is no different from the relay having delivered it late. In every other case, including a pinned-key mismatch (§7.3 step 4), the `jti` stays in the cache.
    - The stateless reference verifier in `connect/src/crypto/access-pass.ts` implements rules 1–13 only; the replay cache belongs to the computer.

---

## 6. WebSocket Relay

One Cloudflare Durable Object (`ComputerRelay`) is instantiated per `computer_id` using the WebSocket Hibernation API. The relay never inspects E2EE payloads.

### 6.1 Computer Connection

- **URL:** `GET /v1/relay/computer` (WebSocket upgrade, `wss://...`)
- **Auth:** `Authorization: Bearer <computer_credential>`
- **Multiplicity:** Exactly one active computer connection per `computer_id`.
  - If a second computer WebSocket connects for the same `computer_id`, the relay closes the previous computer socket with `4001` (`replaced_by_new_connection`) and closes any device sockets tied to the old session with `4005` (`computer_reconnected`).
- **Errors before upgrade:** `401 unauthenticated`, `426 upgrade_required`.

### 6.2 Device Connection

The same credential and membership checks as §4.5 apply, including §18.1 for listed devices.

- **URL:** `GET /v1/relay/device/:computerId?device_id=<device_id>` (WebSocket upgrade, `wss://...`)
  - Non-browser clients may alternatively pass `X-Zerohead-Device-Id: <device_id>`.
- **Auth:** Account Session (`Cookie` or `Authorization: Bearer <session_token>`), or the Device Credential of the device named by `device_id` (`Authorization: Bearer zhd_...`, or the device cookie in a browser; §10).
- **Authorization checks:** The Worker verifies that both `:computerId` and `device_id` exist and belong to the authenticated account. A device paired with a code (§10) is accepted for its own computer only (`404 computer_not_found` for any other).
- **Errors before upgrade:** `400 invalid_request`, `401 unauthenticated`, `403 invalid_origin` (§3.1), `403 device_not_registered`, `404 computer_not_found`, `426 upgrade_required`.
- **Presence & `conn_id` allocation on connect:**
  - If the computer is **offline**, the relay completes the upgrade and immediately closes the device socket with close code **`4002`** (`computer_offline`). (Completing the upgrade ensures browser `WebSocket` clients receive the exact code and reason in `onclose`.)
  - If the concurrent device connection cap is reached, the relay closes the new device socket with **`4008`** (`too_many_connections`).
  - Otherwise, the relay allocates a non-zero `u32` `conn_id` (`1..0xffffffff`, cursor persisted in DO SQLite across hibernation). **A `conn_id` MUST NEVER be reused while another live device socket holds that ID:** when the counter wraps from `0xffffffff` to `1`, the relay skips any `conn_id` currently in use by a live device socket.
  - **Exhaustion behavior:** If every allocatable `conn_id` is currently in use (for instance, if a configured ID cap is exhausted), the relay refuses allocation, sends no `OPEN` frame, leaves existing connections undisturbed, and immediately closes the new device socket with **`4010`** (`conn_id_exhausted`). The device may retry once an existing connection closes or the computer reconnects.
  - Once allocated, the relay sends an `OPEN` frame to the computer containing `UTF8(device_id)`, and begins piping binary messages.

### 6.3 Binary Framing

#### Device ↔ Relay WebSocket
- Every binary WebSocket message carries a raw, opaque E2EE payload (`0` to `1,048,576` bytes). There is **no** relay header on the device socket.

#### Computer ↔ Relay WebSocket
Every binary WebSocket message uses a **5-byte big-endian header**:

```text
 0                   1                   2                   3                   4
+-------------------+-------------------+-------------------+-------------------+-------------------+
|   type (u8)       |                     conn_id (u32, big-endian)                                 |
+-------------------+-------------------+-------------------+-------------------+-------------------+
|                                  payload (0 .. 1,048,576 bytes)                                   |
+---------------------------------------------------------------------------------------------------+
```

| `type` | Name | Direction | `payload` |
|---|---|---|---|
| `0x01` | `OPEN` | Relay → Computer | UTF-8 bytes of `device_id` (e.g. 36-byte UUID). Sent once when a device socket opens. Computer MUST NOT send `OPEN`. |
| `0x02` | `DATA` | Bidirectional | Opaque binary E2EE frame forwarded verbatim to/from device socket `conn_id`. |
| `0x06` | `ACCOUNT` | Relay → Computer | Empty, `conn_id` 1. Only when the computer sent `X-Zerohead-Account: 1`. Read the list (§18.8). A computer sending this frame is a protocol error. |
| `0x03` | `CLOSE` | Bidirectional | Optional: `[code: u16 big-endian][reason: UTF-8, max 123 bytes]`. Empty payload means code `1000`, empty reason. Relay → Computer notifies device closure (sent at most once per `conn_id`, and not echoed when the computer itself sent `CLOSE`); Computer → Relay instructs relay to close device socket `conn_id`. |

`conn_id` is always `>= 1`. A computer frame whose header cannot be decoded, whose `conn_id` is `0`, or whose `type` is `OPEN` (the computer must not send `OPEN`) is malformed and closes that computer socket with `1002`. A `DATA` or `CLOSE` frame for a `conn_id` that has no live device socket is not malformed: the relay drops it and leaves the computer socket open. The computer does the same for a `DATA` frame whose `conn_id` is unknown or already closed, so one stale frame does not drop every other device.

### 6.4 Keepalive Pings (Hibernation-Safe)

- The Durable Object configures `setWebSocketAutoResponse("ping", "pong")`.
- Either side may send the UTF-8 **text** frame `"ping"` and will receive the UTF-8 text frame `"pong"` from Cloudflare's edge **without waking a hibernated Durable Object**.
- Standard RFC 6455 control Ping/Pong frames are also answered by the edge without waking the DO.
- Any other text frame is rejected and closes the socket with `1003` (`unsupported_data`); the computer also takes `"pong"`, the answer to its own ping.
- **The computer keeps its socket alive.** It sends `"ping"` every 30 seconds, and a socket on which it has heard nothing at all (no frame, no `"pong"`) for 90 seconds is treated as dead: the computer drops it and connects again at once. A socket can die without a close reaching the computer (the machine slept, the network changed), and without this the computer would go on showing itself online while the relay has it offline.

### 6.5 Limits

| Limit | Default | Enforcement |
|---|---|---|
| Max E2EE payload per message | `1,048,576` bytes (1 MiB) | Device frame > 1 MiB or computer frame > `1,048,581` bytes closes the offending socket with `1009` (`message_too_big`). The platform that hosts the relay must therefore allow WebSocket messages of `1,048,581` bytes: a full-size payload plus the 5-byte header on the computer socket. |
| Max concurrent device sockets per computer | `16` (`RELAY_MAX_DEVICES_PER_COMPUTER`) | Excess device connections close immediately with `4008` (`too_many_connections`). |
| Allocatable `conn_id` space | `1..0xffffffff` (`RELAY_MAX_CONN_ID` optional cap) | Live IDs are never reused on wraparound; if no free ID exists, new device socket closes with `4010` (`conn_id_exhausted`). |
| Device message rate limit | `120` msgs / `10s` (`RELAY_DEVICE_RATE_LIMIT_*`) | Closes device socket with `4009` (`rate_limited`) and sends `CLOSE` to computer. |
| Computer message rate limit | `600` msgs / `10s` (`RELAY_COMPUTER_RATE_LIMIT_*`) | Closes computer socket with `4009` (`rate_limited`) and closes devices with `4002`. |

### 6.6 Close Codes

| Code | Reason | Meaning |
|---|---|---|
| `1000` | `normal_closure` | Clean shutdown |
| `1002` | `protocol_error` | Malformed binary relay frame (undecodable header, `conn_id` 0, or a computer-sent `OPEN`). `DATA` or `CLOSE` for an unknown or already-closed `conn_id` is ignored (§6.3) |
| `1003` | `unsupported_data` | Unexpected text frame (anything other than `"ping"`). Sent by the relay and the computer; a device reports it but cannot send it (§9) |
| `1009` | `message_too_big` | Payload exceeded 1 MiB limit. Sent by the relay and the computer; a device reports it but cannot send it (§9) |
| `4001` | `replaced_by_new_connection` | Sent to old computer socket when a new computer socket connects |
| `4002` | `computer_offline` | Sent to device when computer is offline or disconnects |
| `4003` | `computer_unlinked` | Sent to computer and all devices when computer is unlinked via `DELETE /v1/computers/:id` |
| `4004` | `device_removed` | Sent to device (and `CLOSE` to computer) when device is removed via `DELETE /v1/devices/:id` |
| `4005` | `computer_reconnected` | Sent to devices tied to a replaced computer session; devices should reconnect and establish a fresh E2EE session |
| `4008` | `too_many_connections` | Concurrent device socket cap reached for this computer |
| `4009` | `rate_limited` | WebSocket message rate limit exceeded |
| `4010` | `conn_id_exhausted` | No unused `conn_id` available to allocate for a new device connection |
| `4400` | `decryption_failed` | E2EE handshake/decryption or sequence-number verification failed |
| `4401` | `device_refused` | The owner refused this device on the computer, or revoked it there (§7.3, "Before Message 0"). Decided from the device's ID alone, so it tells nobody anything new. Also the reason when an open session is ended because the device was just refused or revoked. Do not retry until the owner allows the device again |
| `4401` | `unauthorized` | Every other refusal: the computer rejected the access pass (expired, not yet valid, issued before the computer started, used before), the device key binding or the device identity, or the handshake did not arrive within 10 seconds (§7.3). A fresh pass may succeed |

---

## 7. End-to-End Encryption (HPKE, RFC 9180)

> **Security Review Notice:** **This end-to-end encryption design has not been security reviewed.** Do not treat it as audited cryptography until an independent cryptographic review is completed.

The Connect relay never implements, holds keys for, or inspects this layer. Encryption and decryption occur exclusively in the device library (`connect/device/`) and the computer (`crates/link`).

### 7.1 Cipher Suite, Mode & Key Management

RFC 9180 HPKE **Auth Mode** (`mode_auth = 0x02`):

| Component | Algorithm | RFC 9180 ID | Key / Output Sizes |
|---|---|---|---|
| KEM | `DHKEM(P-256, HKDF-SHA256)` | `0x0010` | `Nsecret = 32`, `Nenc = 65`, `Npk = 65`, `Nsk = 32` |
| KDF | `HKDF-SHA256` | `0x0001` | `Nh = 32` |
| AEAD | `AES-256-GCM` | `0x0002` | `Nk = 32`, `Nn = 12`, `Nt = 16` |
| Mode | `mode_auth` (asymmetric sender auth) | `0x02` | Authenticates sender `skS` to recipient `skR` |

- **Protocol version byte:** `0x01`.
- **Long-lived computer key pair (`skR`, `pkR`):** Generated on the computer as a NIST P-256 ECDH/DHKEM key pair. Its 65-byte uncompressed public key `pkR` is registered with Connect (`POST /v1/computers`) and pinned by the device on first link. `skR` MUST be stored in OS-protected or 0600-permissioned local storage and never transmitted. zerohead keeps it in `connect-link.json` in its data folder. On Linux and macOS that file is owner-only (mode 0600). On Windows zerohead sets no access list of its own: the file's privacy rests on the access list of the folder it is in. The default data folder there is the user's local profile folder (`%LOCALAPPDATA%\zerohead`), and `zerohead connect` warns when the data folder is outside the user's profile folder.
- **Long-lived device key pair (`skS`, `pkS`):** The device's registered key is a NIST P-256 **ECDH** key pair used as the HPKE `mode_auth` sender key:
  - **Web client creation & storage requirements:**
    1. Generate with WebCrypto as **non-extractable**:
       ```ts
       const deviceKeyPair = await crypto.subtle.generateKey(
         { name: "ECDH", namedCurve: "P-256" },
         false, // privateKey MUST be non-extractable
         ["deriveBits"],
       );
       ```
    2. Export the 65-byte uncompressed public key (`publicKey` is always exportable even when the private key is non-extractable):
       ```ts
       const pkS = new Uint8Array(
         await crypto.subtle.exportKey("raw", deviceKeyPair.publicKey),
       );
       ```
       Encode `pkS` as unpadded `base64url` (87 chars) and register it via `POST /v1/devices`.
    3. Persist the full `CryptoKeyPair` (`{ privateKey, publicKey }`) in **IndexedDB** (structured cloning preserves non-extractable `CryptoKey` objects). Never store raw private key material in `localStorage` or `sessionStorage`.
    4. When calling `@hpke/core`, pass the full `CryptoKeyPair` as `senderKey` (`suite.createSenderContext({ recipientPublicKey, senderKey: deviceKeyPair, info })`). Passing only `deviceKeyPair.privateKey` will fail on a non-extractable key because `@hpke/core` would attempt to derive/export `publicKey` from `privateKey`; passing the `CryptoKeyPair` reads `deviceKeyPair.publicKey` directly.
- **HPKE `info` parameter:**
  ```text
  info = UTF8("zerohead-connect-e2ee-v1:" || computer_id)
  ```
  Example for `computer_id = "01950000-0000-7000-8000-000000000001"`:
  `"zerohead-connect-e2ee-v1:01950000-0000-7000-8000-000000000001"` (61 bytes).

### 7.2 Session Setup & Response Key Export

1. The device fetches an access pass (`POST /v1/computers/:computerId/access-pass`), opens a relay WebSocket (`GET /v1/relay/device/:computerId?device_id=...`), and calls RFC 9180 Auth Mode sender setup:
   ```text
   (enc, sender_ctx) = SetupAuthS(
     pkR = computer_public_key,
     info,
     skS = device_private_key
   )
   ```
   `enc` is the 65-byte uncompressed ephemeral P-256 public key. Internally, `AuthEncap` computes `DH(skE, pkR) || DH(skS, pkR)` and binds `enc || pkR || pkS` into `kem_context`.
2. When the computer receives handshake message 0 (§7.3), it extracts `enc` and `pkS` from the message header and calls RFC 9180 Auth Mode recipient setup:
   ```text
   recipient_ctx = SetupAuthR(
     enc,
     skR = computer_private_key,
     info,
     pkS = device_public_key
   )
   ```
   A sender that does not hold the private key `skS` matching `pkS` cannot produce a `sender_ctx` whose `Seal` decrypts under `recipient_ctx`.
3. **Computer → Device response channel (Oblivious HTTP exporter pattern):** Both sides export a dedicated AES-256-GCM key and 12-byte base nonce directly from the HPKE auth-mode context using RFC 9180 `Context.Export(exporter_context, L)`:

| Exported Value | `exporter_context` (ASCII/UTF-8) | Length `L` (bytes) |
|---|---|---|
| `c2d_key` | `"zerohead-connect-e2ee-v1-c2d-key"` | `32` |
| `c2d_base_nonce` | `"zerohead-connect-e2ee-v1-c2d-nonce"` | `12` |

### 7.3 Message 0: Handshake (Device → Computer, HPKE `seq = 0`)

Because the computer verifies access passes offline and may not have previously seen a newly registered device's public key, Message 0 carries the device's 65-byte uncompressed public key `pkS` in the authenticated header so the computer can run `SetupAuthR` before decrypting `pt_0`, and then cryptographically binds `pkS` to the signed `access_pass` via `SHA-256(pkS) == device_pub_hash`.

The very first binary message sent by the device on a new relay connection **MUST** be the handshake frame:

```text
+---------------+---------------------------+---------------------------+-------------------------------------------+
| version (1 B) |      enc (65 bytes)       |      pkS (65 bytes)       |    ciphertext_0 (len(pt_0) + 16 bytes)    |
|     0x01      |  uncompressed P-256 eph   |  uncompressed P-256 dev   |      sender_ctx.Seal(aad_0, pt_0)         |
+---------------+---------------------------+---------------------------+-------------------------------------------+
```

- **Minimum valid length:** `1 + 65 + 65 + 16 = 147` bytes.
- **Maximum plaintext length:** `1,048,576 - 147 = 1,048,429` bytes.
- **AAD (`aad_0`):** `0x01 || enc || pkS` (131 bytes).
- **Plaintext (`pt_0`):** UTF-8 JSON object:
  ```json
  {
    "access_pass": "<ES256 access pass JWT>"
  }
  ```
- Sealing `pt_0` uses HPKE context sequence number `0` and advances the HPKE context to `seq = 1`.

#### Before Message 0 (computer-local rules)

- **Local refusal.** The owner can refuse a device on the computer itself. When the relay's `OPEN` names a refused `device_id`, the computer sends `CLOSE(conn_id, 4401, "device_refused")` at once and reads nothing that arrives for that `conn_id`. Only the device named in `OPEN` can be accepted on a connection (step 3), so this turns away every session of that device whatever the service says.
- **Handshake deadline.** A connection whose Message 0 has not arrived 10 seconds after its `OPEN` is closed with `CLOSE(conn_id, 4401, "unauthorized")`, so sockets that never authenticate cannot hold the computer's connection slots.

#### Mandatory Order of Checks on the Computer (Message 0)

Before receiving Message 0, the computer has already received `OPEN(conn_id, UTF8(relay_device_id))` from the relay and recorded `relay_device_id` for `conn_id`. On receiving Message 0, the computer **MUST** execute these steps in exact order:

1. **Frame & key structure check:**
   - Require `len(frame) >= 147` and `frame[0] == 0x01`.
   - Slice `enc = frame[1..66]` (65 bytes), `pkS = frame[66..131]` (65 bytes), `aad_0 = frame[0..131]` (131 bytes), and `ct_0 = frame[131..]`.
   - Require `enc[0] == 0x04` and `pkS[0] == 0x04`, and deserialize `pkS` as a valid NIST P-256 point (RFC 9180 `DeserializePublicKey`).
   - Compute `computed_device_pub_hash = base64url_nopad(SHA-256(pkS))` (43 chars).
   - **On failure:** Abort immediately and send relay `CLOSE(conn_id, 4400, "decryption_failed")`.
2. **HPKE `mode_auth` setup & decryption (proves possession of `skS`):**
   - Run `recipient_ctx = SetupAuthR(enc, skR, info, pkS)` and `pt_0 = recipient_ctx.Open(aad_0, ct_0)` (HPKE `seq = 0`).
   - **On failure:** The sender does not hold the private key matching `pkS`, or `enc`/`pkS`/`ct_0` was tampered. Abort immediately, discard/zeroize state, and send relay `CLOSE(conn_id, 4400, "decryption_failed")`.
3. **Parse `pt_0` and verify `access_pass` offline against JWKS (binds `pkS`, `relay_device_id`, `user_id`, and `computer_id`):**
   - Parse `pt_0` as a UTF-8 JSON object and require `access_pass` to be a non-empty string.
   - Run the complete offline access-pass verifier (§5.2) with ALL FIVE mandatory expected bindings:
     - `expected_issuer = <CONNECT_URL>`
     - `expected_computer_id = this computer's computer_id`
     - `expected_user_id = this computer's linked account user_id`
     - `expected_device_id = relay_device_id` (from the relay `OPEN` frame for this `conn_id`)
     - `expected_device_pub_hash = computed_device_pub_hash`
   - The verifier's last rule is the mandatory `jti` replay cache (§5.2 rule 14): the `jti` is reserved atomically at this point, and a pass whose `jti` was already accepted is rejected. Without it, a relay could replay the whole of Message 0 on another connection.
   - **On ANY failure (including `device_pub_hash` mismatch when an attacker uses their own `skS`/`pkS` with another device's pass, or `device_id` mismatch with the relay `OPEN` frame):** Abort immediately, discard/zeroize `recipient_ctx`, and send relay `CLOSE(conn_id, 4401, "unauthorized")`.
4. **Local device-key consistency check:**
   - If the computer already has a pinned `pkS` stored locally for `relay_device_id`, require `pkS` to match byte-for-byte. (Re-registering a device on Connect assigns a new `device_id`.)
   - **On mismatch:** Discard/zeroize `recipient_ctx` and send relay `CLOSE(conn_id, 4401, "unauthorized")`.
5. **Channel ready:**
   - Export `(c2d_key, c2d_base_nonce)` from `recipient_ctx` (§7.2).
   - Set `expected_d2c_seq = 1` and `next_c2d_seq = 0`.
   - Accept subsequent application messages (and issue the computer-local session over the E2EE channel).

### 7.4 Subsequent Messages: Device → Computer (`seq = 1, 2, 3, ...`)

```text
+-----------------------------+---------------------------------------------+
|   seq (u64, 8 B big-endian) |      ciphertext (len(pt) + 16 bytes)        |
|        1, 2, 3, ...         |         sender_ctx.Seal(aad, pt)            |
+-----------------------------+---------------------------------------------+
```

- **AAD:** `[0x01, 0x00] || uint64_be(seq)` (10 bytes; `0x00` = Device → Computer direction).
- **Encryption:** `sender_ctx.Seal(aad, pt)` using the HPKE auth-mode sender context (whose internal sequence number matches `seq`).
- **Maximum plaintext length:** `1,048,576 - 8 - 16 = 1,048,552` bytes.

### 7.5 Messages: Computer → Device (`seq = 0, 1, 2, ...`)

```text
+-----------------------------+---------------------------------------------+
|   seq (u64, 8 B big-endian) |      ciphertext (len(pt) + 16 bytes)        |
|        0, 1, 2, ...         |   AES-256-GCM-Seal(c2d_key, nonce, aad, pt) |
+-----------------------------+---------------------------------------------+
```

- **Nonce computation (12 bytes):**
  ```text
  seq_12 = 0x00 0x00 0x00 0x00 || uint64_be(seq)
  nonce  = c2d_base_nonce XOR seq_12
  ```
- **AAD:** `[0x01, 0x01] || uint64_be(seq)` (10 bytes; `0x01` = Computer → Device direction).
- **Encryption:** Standard AES-256-GCM with 128-bit authentication tag appended to the ciphertext (`ciphertext || tag`).
- **Maximum plaintext length:** `1,048,576 - 8 - 16 = 1,048,552` bytes.

### 7.6 Sequence-Number Rules & Failure Handling

- **Strict monotonicity:** Each direction maintains an independent `u64` counter (`expected_seq`: starts at `1` after message 0 for D→C; starts at `0` for C→D). Because the underlying transport is an ordered reliable WebSocket stream, every arriving message MUST have `msg.seq == expected_seq`. Gaps, duplicates, or out-of-order sequence numbers MUST be rejected before decryption.
- **No wraparound:** Senders MUST NOT wrap `seq` past `2^64 - 1` (and SHOULD reconnect to rekey well before that, e.g., after `2^32` messages).
- **Decryption or sequence failure (fail closed):**
  - Immediately abort the session and discard/zeroize the HPKE context, `c2d_key`, and `c2d_base_nonce`.
  - Never advance `expected_seq` or attempt to decrypt further frames on that connection.
  - Close the connection with code `4400` (`decryption_failed`) — computer sends relay `CLOSE(conn_id, 4400, "decryption_failed")`; device closes its WebSocket with `4400`.
  - Recovery requires opening a brand-new relay WebSocket and performing a fresh `SetupAuthS` handshake.

### 7.7 Threat Model: What This Design Does and Does Not Protect Against

**Protected:**
- **Confidentiality & integrity against the relay and network observers:** Once the computer's public key `pkR` is pinned, neither the Connect relay nor passive/active network attackers can read or modify application messages.
- **Cryptographic proof of device key possession:** Because HPKE `mode_auth` mixes `DH(skS, pkR)` into the KEM shared secret and the computer verifies `SHA-256(pkS) == access_pass.device_pub_hash`, an attacker who steals an access pass (or an account session token) cannot impersonate an existing registered device without possessing its private key `skS`.
- **Direction & replay protection:** Separate keys and direction bytes in AAD prevent cross-direction reflection; strictly monotonic `seq` bound in AAD prevents replay, drop, or reorder within a connection; the computer's mandatory `jti` replay cache (§5.2 rule 14) stops a recorded Message 0 from being replayed on another connection.
- **Audience & identity binding:** Access passes are bound to `iss`, `computer_id` (`aud`), `user_id` (`sub`), `device_id`, and `device_pub_hash`, and `info` binds `computer_id`, preventing cross-computer or cross-device confusion.

**NOT protected (known limitations):**
- **Still no forward secrecy if the computer's long-lived private key `skR` leaks:** In RFC 9180 HPKE `mode_auth`, both DH operations (`DH(skE, pkR)` and `DH(skS, pkR)`) rely on the computer's static private key `skR`, while `enc` and `pkS` are sent in the Message 0 header. An adversary who records relay ciphertext and later compromises `skR` can recompute `SetupAuthR` and decrypt all past recorded sessions.
- **What a stolen computer private key `skR` allows:** Decrypting all past recorded sessions and all future sessions for that computer, and impersonating the computer to devices (if combined with relay or network control). Additionally, as a standard property of RFC 9180 `mode_auth`, `skR` does not provide third-party non-repudiation (the holder of `skR` can compute the same shared secret as the sender).
- **Device impersonation after the computer's key leaks (key-compromise impersonation):** In `mode_auth` the sender-authentication term is `DH(skS, pkR)`, and the holder of the computer's private key can compute the same value as `DH(skR, pkS)`. An attacker who has stolen `skR` can therefore build a Message 0 that claims any registered device's `pkS` without knowing that device's `skS`. The access pass still limits this: the attacker also needs a currently valid pass bound to that device and this computer that the computer has not yet accepted, for example one taken from a Message 0 they intercepted and withheld (which `skR` lets them decrypt). So `mode_auth` proves possession of the device key only to a computer whose own key has not leaked. If `skR` may have leaked, unlink and re-link the computer to create a new key pair.
- **What a stolen device private key `skS` allows:** Impersonating that registered device to the computer **if** the attacker also obtains a valid access pass (e.g., via a stolen account session or a stolen 60-second pass). On its own, `skS` does **not** decrypt past recorded sessions from that device (each session uses a fresh ephemeral key `skE`, and `skS` alone cannot compute `DH(skE, pkR)`), and does not bypass Connect account authentication required to mint new access passes.
- **Whoever reads the account's email** can set a new password (§15.3) and then do what the next point says.
- **Account compromise (registering a new device):** An attacker with the account's password/session cannot impersonate an *existing* registered device (no `skS`), but can register a *new* attacker-controlled device with their own key pair (if plan quota allows, or after deleting an existing device, which immediately disconnects it with `4004` and is visible in the device list).
- **Owner settings from a device:** A lost paired device or a stolen account can change the computer's setup until access is revoked. Remove a lost device. After account theft, secure the account and remove devices you do not recognize.
- **Trust in the Connect service for first-use key distribution and hosted PWA code:** The phone learns `computer_public_key` from the Connect API on first link (pinning detects later substitution, not initial MITM), and the hosted PWA JavaScript is served by zerohead.
- **What the computer's credential reveals:** its holder can list the ID and name of every device registered to the account (`GET /v1/computers/me/devices`), including devices that never connected to this computer.
- **Metadata & traffic analysis:** The relay observes `computer_id`, `device_id`, `pkS`, connection timestamps, message counts, and ciphertext lengths.
- **Endpoint compromise:** Compromise of either the computer or the phone exposes plaintext and credentials.
- **Non-browser (local server) device client (`connect-remotes.json`):** When a local `zerohead` server acts as a code-paired device to another computer (`plan/08-host-and-client.md`), its device private key `skS` and pairing credential (`zhd_...`) are stored together on disk in `<data dir>/connect-remotes.json` (mode `0o600` on Unix; profile folder permissions on Windows) rather than in a browser's non-extractable WebCrypto store. Any process running as the same OS user — including an unsandboxed local AI agent with shell access — can read both and open owner-level control-plane sessions to the remembered remote computer (subject to the relay and proxy restrictions in §9.3). Because pairing is by code only, no Connect account session or password is stored on disk, past recorded sessions remain protected by fresh per-session ephemeral `skE`, and host (`connect-link.json`) and client (`connect-remotes.json`) keys stay separate. End-to-end encryption terminates at the local `zerohead` server; the final hop to the local browser or terminal client is loopback `/ws` (protected by loopback binding and `Host`/`Origin` checks). Inbound remote sessions cannot call `remotes.*` or bind `auth.login { remote_id }` (blocking direct relay-to-relay chaining), though full OS-user compromise on Computer A still exposes Computer A's `connect-remotes.json`. Revocation works from either side: `connect.refuse` / `connect.remove_device` / `zerohead disconnect` on the target computer, or `remotes.remove` (`DELETE /v1/devices/me`) on the client computer.
- **Phone apps (`mobile/`):** the device private key is made in the phone's key hardware (Android Keystore, or the Secure Enclave) for key agreement only and cannot be exported. The account session or device credential and the pinned computer keys are encrypted with a key of the same store (Android) or kept in the Keychain (iPhone), and are in no backup. The shared secrets of an open session are in the app's memory.
- **Not independently audited:** As stated above, **this design has not been security reviewed.**

### 7.8 Interoperability Test Vectors

Committed test vectors generated with `@hpke/core` live in:
- `connect/protocol/vectors/key-generation.json` — deterministic RFC 9180 `DeriveKeyPair` outputs, raw/base64url public keys, and `device_pub_hash` (`mode_auth = 0x02`).
- `connect/protocol/vectors/session-roundtrip.json` — complete HPKE `mode_auth` session setup (`skR`/`pkR`, `skS`/`pkS`, `enc`), exported `c2d_key` & `c2d_base_nonce`, handshake message 0 (`0x01 || enc || pkS || ct_0`), two Device → Computer messages (`seq = 1, 2`), and two Computer → Device messages (`seq = 0, 1`).

- `connect/protocol/vectors/device-session.json` — a session whose Message 0 and Device → Computer messages were produced by the device library (`connect/device`) with a recorded ephemeral seed (`ephemeral_ikm_hex`, the `ikm` of RFC 9180 `DeriveKeyPair`), plus three Computer → Device messages. The device library reproduces its frames byte for byte; `crates/link` opens them and must seal the same Computer → Device frames.

- `connect/protocol/vectors/trust-list.json` — over 100 lists, right and wrong ones, approval numbers and recovery keys (§17). `crates/trust` writes it, and Rust, Kotlin and TypeScript read it.

Both `crates/link` (Rust) and `connect/device` (TypeScript) MUST verify against these exact vectors in CI. The phone apps reproduce `device-session.json` byte for byte in `VectorTest` (`mobile/`).

---

## 8. Web Push Relay

The Connect service forwards end-to-end encrypted Web Push notifications (RFC 8291 `aes128gcm`) using RFC 8292 VAPID authentication. Connect holds **only** the device's push endpoint URL—never the browser's `p256dh` or `auth` secrets (which the phone sends directly to the computer over the E2EE channel).

### 8.1 Allowed Push Service Endpoints & Registration (Device → Connect)

To prevent SSRF and outbound-proxy abuse, Connect accepts a push subscription `endpoint` **only** if:
- it is a valid `https:` URL (max 2048 chars),
- it has no embedded `username`/`password` credentials,
- it uses the default HTTPS port (`443`, i.e., no custom `:port`), and
- its hostname matches the push-service allowlist:
  - exact hosts: `fcm.googleapis.com`, `updates.push.services.mozilla.com`
  - host suffixes (subdomains only): `.push.apple.com`, `.notify.windows.com`
  - (for local/automated testing only, extra hosts/suffixes may be configured via `PUSH_ALLOWED_EXTRA_HOSTS`)
  - For the local end-to-end run only (`connect/README.md`): when `PUSH_ALLOW_LOOPBACK` is exactly `1` or `true`, Connect also accepts `http://127.0.0.1`, `http://localhost` and `http://[::1]` with an explicit port and no userinfo, so a stand-in push service can listen on loopback. `https://127.0.0.1` stays rejected, and an endpoint with userinfo is rejected before this exception is considered. Any other value, including unset, leaves only the public https allowlist. **Never set this on a deployed service:** it would let an account holder make the service send requests to its own loopback interface.

1. Device fetches Connect's VAPID public key via `GET /v1/push/vapid-public-key` and passes it as `applicationServerKey` to `PushManager.subscribe({ userVisibleOnly: true, applicationServerKey })`.
2. Device registers only the resulting `subscription.endpoint` URL with Connect:
   - **`PUT /v1/devices/:deviceId/push-subscription`** (Account Session, or the Device Credential of `deviceId`)
   - Request: `{"endpoint": "https://fcm.googleapis.com/fcm/send/..."}`
   - Response `200`: `{"device_id": "uuid", "endpoint": "https://...", "updated_at": 1764350000000}`.
   - Errors: `400 invalid_push_endpoint`, `401 unauthenticated`, `404 device_not_found`.
3. Device may remove its subscription via **`DELETE /v1/devices/:deviceId/push-subscription`** (Account Session, or the Device Credential of `deviceId`) -> `200 {"removed": true, "device_id": "uuid"}`.
4. Device sends its `(endpoint, p256dh, auth)` keys to the computer over the E2EE WebSocket channel so the computer can encrypt RFC 8291 payloads itself.

### 8.2 Sending a Push Notification (Computer → Connect → Push Service)

- **`POST /v1/push/send`**
- **Auth:** Computer Credential (`Authorization: Bearer <credential>`)
- **Request:**
  ```json
  {
    "device_id": "uuid",
    "ciphertext": "<base64url RFC 8291 aes128gcm ciphertext, 1..4096 bytes decoded>",
    "ttl": 86400,
    "urgency": "high"
  }
  ```
  - `ttl`: integer seconds `0..2419200` (defaults to `86400` if omitted).
  - `urgency`: `"very-low" | "low" | "normal" | "high"` (defaults to `"normal"` if omitted).
- **Server action:**
  1. Verifies `device_id` has a push subscription belonging to the computer's account (`user_id`), and that the device is not paired (§10) to another computer.
  2. **Re-validates** the stored `endpoint` against the push-service allowlist (§8.1). If the stored endpoint is not allowed, refuses immediately with `400 invalid_push_endpoint` without signing VAPID or making any outbound request.
  3. Signs an RFC 8292 VAPID JWT (`alg: "ES256"`, `typ: "JWT"`, `aud: origin(endpoint)`, `exp: now + 43200`, `sub: VAPID_SUBJECT`) using Connect's VAPID P-256 private key.
  4. Sends `POST <endpoint>` with `redirect: "manual"` (redirects are NEVER followed) and headers:
     - `Authorization: vapid t=<jwt>, k=<base64url 65-byte uncompressed VAPID public key>`
     - `Content-Encoding: aes128gcm`
     - `Content-Type: application/octet-stream`
     - `TTL: <ttl>`
     - `Urgency: <urgency>`
     - Body: raw decoded `ciphertext` bytes.
- **Responses:**
  - Upstream `2xx`: `200 {"delivered": true, "status": 201}`
  - Upstream `3xx` redirect: NOT followed; returns `502 push_delivery_failed` with `details.upstream_status`.
  - Upstream `404` or `410`: Connect **deletes** the stored subscription row from D1 and returns `410 {"error": {"code": "push_subscription_gone", "message": "...", "details": {"upstream_status": 410}}}`.
  - Disallowed stored endpoint: `400 invalid_push_endpoint`.
  - Missing subscription: `404 push_subscription_not_found`.
  - Other upstream failures: `502 push_delivery_failed` with `details.upstream_status`.

A computer may add `"replaces": true` for a message that takes the place of the one before, such as the live status. It changes nothing for a browser (§8.3 for the app). An older computer leaves it out.

### 8.3 The Android app (Firebase Cloud Messaging)

An Android app has no Web Push endpoint. It uses the same encryption (RFC 8291) with a key pair and an `auth` secret of its own, and another address:

1. The app gets a Firebase installation ID (FID) from Google and registers it with **`PUT /v1/devices/:deviceId/push-subscription`** and `{"fid": "<16..64 characters of A-Z a-z 0-9 _ ->"}` in place of `endpoint`. The answer is the same as in §8.1, with `endpoint` as `fcm:<fid>`. An `endpoint` that starts with `fcm:` is refused.
   - `400 invalid_push_endpoint`: not an installation ID. `503 app_push_unavailable`: this service has no `FCM_SERVICE_ACCOUNT`.
2. Over the E2EE channel it sends the computer `push.subscribe` with its `p256dh` and `auth`. The `endpoint` there is `<CONNECT_URL>/v1/devices/<device_id>`: the computer never contacts it and only needs it to stay the same when Google gives the app another FID. The computer never learns the FID.
3. For `POST /v1/push/send` the service signs in at Google with its service account (`https://oauth2.googleapis.com/token`, scope `firebase.messaging`, the token kept in memory only) and calls FCM's `messages:send` with `data: {"m": "<ciphertext, base64url>"}`.
   - `android.priority` is `HIGH`, so that a sleeping phone gets an alert at once. It is `NORMAL` for urgency `low` or `very-low` and with `replaces`.
   - `replaces` also sets one `collapse_key`: only the newest live status waits for a phone that is away. Google drops everything that waits once more than 100 messages do, and the app then says that something needs attention.
   - A ciphertext of more than 3900 base64url characters does not fit. The app then gets `data: {"long": "1"}` and says that something needs attention.
4. The subscription is deleted, with `410 push_subscription_gone`, only when Google's answer has the `errorCode` `UNREGISTERED` or `SENDER_ID_MISMATCH`. Any other failure is `502`, also a plain `404`, which a wrong project gives too.
5. §18.8 account hints contain only `data: { "account": "1" }`, without a message from a computer. Google can see that this was an account hint.

Google sees the service's project, the FID, the time and the size of each message, and whether it is a live status. It cannot read it.

---

## 9. Device

The device library in `connect/device/` does the phone's part of this document. It has no UI and uses only WebCrypto, `fetch` and the standard `WebSocket`, so the same code runs in a browser and in Node 22 or newer. Its API is described in `connect/device/README.md`. This section states what a device MUST do; a different implementation has to do the same.

### 9.1 Key and account

1. The device creates its key pair as in §7.1: P-256 ECDH, private key non-extractable, usage `deriveBits`. It keeps the `CryptoKeyPair` itself (in a browser, in IndexedDB) and MUST refuse to use a stored key whose private half is extractable.
2. It registers the 65-byte public key with `POST /v1/devices` and keeps the returned device `id`.
3. It lists computers with `GET /v1/computers` and asks for an access pass with `POST /v1/computers/:computerId/access-pass`.
4. A pass is valid for 60 seconds and the computer accepts it once (§5.2 rule 14). The device MUST fetch a new pass for every connection and MUST NOT present a pass a second time.

### 9.2 The computer's public key

The access-pass response carries `computer_public_key`, which is **not** inside the signed pass. The device:

1. requires it to decode to 65 bytes that are an uncompressed point on P-256, and otherwise opens nothing;
2. remembers (pins) the key per `computer_id` the first time a relay socket for that computer opens;
3. on every later connection compares the key in the response with the pin, byte for byte. If they differ it MUST NOT open a socket or build Message 0, and it reports close code `4400` with reason `computer_key_mismatch`. Unlinking and linking a computer again gives it a new `computer_id`, so a pin is never legitimately replaced.

The pin detects a later substitution, not a wrong key on first use: the first connection trusts the service (§7.7).

### 9.3 Opening a channel

1. The device builds Message 0 (§7.3) with a fresh ephemeral key, then opens `GET /v1/relay/device/:computerId?device_id=<device_id>` and sends Message 0 as the first binary frame.
2. A browser authenticates that socket with its session cookie, and the page that opens it must be served from `<CONNECT_URL>`: the service refuses a socket whose `Origin` is any other (§3.1). A non-browser client sends `Authorization: Bearer <session_token>` and no `Origin`.
3. **The computer sends no acknowledgement.** If it accepts the handshake, nothing happens until either side sends a message. If it refuses, the relay closes the socket with `4400` (the handshake did not decrypt) or `4401` (the pass, the device key or the device identity was refused). After `4401` the device MUST NOT send the same pass again.
4. When the service refuses the upgrade itself (`401`, `403 device_not_registered`, `404 computer_not_found`), a browser reports only an abnormal close (`1006`) with no detail. The device can learn the reason from the access-pass route, which fails with the matching error.

**Owner settings (API level 80).** A verified relayed device has owner access to settings,
including run limits, updates, OpenRouter and Composio, command refresh and `/mode`,
voice, browser, project trackers, Chat Bridge, Operator, folders and linked skills,
worktrees, cooldowns and sandbox checks. Older computers keep their original limits.

Only a direct session can call `connect.account` or `connect.pair_start`, manage
remembered computers with `remotes.*`, or import or export a company bundle by a
path on the host. A relayed session receives attachment content through the attachment
API. Its attachment responses omit local file paths, and errors hide host paths.
Saved credentials stay on the computer. The remembered-computer proxy also refuses
`auth.login` and the proxy’s blocked `push.*` calls.

### 9.4 Messages

- Device → computer frames are sealed as in §7.4, with `seq` starting at `1`. The device MUST seal and send them one at a time, in order: the HPKE context and the sequence number advance together.
- Computer → device frames are opened as in §7.5, in arrival order, one at a time. The expected `seq` starts at `0`, is compared before decryption, and advances only after a frame decrypts.
- The largest plaintext in either direction is `1,048,552` bytes. The device refuses to send a larger one without ending the channel.
- Sequence numbers never wrap (§7.6). The device accepts computer frames up to the one numbered `2^64 - 1` and none after it. It seals device frames up to the one numbered `2^53 - 1`: the device library's HPKE implementation counts in a JavaScript number, and that is far inside the protocol's limit. Past either point the device ends the channel with `4400`; a new channel starts both counters again.
- If the socket refuses a frame the device has already sealed, the device ends the channel (`1006`, reason `send_failed`). That frame's sequence number is spent, so no later frame may follow it on that channel.
- What the messages mean is the application's. zerohead's own (its framing in pieces, and batches) is in `plan/05-technical-design.md` §9: towards the device a message is one envelope or a batch, and the computer may hold a session's messages for up to 50 ms to gather a batch. Measured there: a steady stream of 100 events a second for 13 s took 254 frames, at most 53 ms late, where one frame per event took 597 frames and fell 11 s behind once the computer's budget (§6.5) was spent.

### 9.5 What a device refuses

On each of these the device stops, discards the session keys, opens no further frame on that socket, and tells the application the code below:

| What arrived | Code reported |
|---|---|
| A binary frame shorter than 24 bytes, with a `seq` other than the expected one (replayed, skipped or reordered), or that does not decrypt (altered ciphertext or tag, another protocol version, the other direction's AAD) | `4400` `decryption_failed` |
| A binary frame longer than `1,048,576` bytes | `1009` `message_too_big` |
| A text frame other than `"ping"` or `"pong"` | `1003` `unsupported_data` |

A device answers the text frame `"ping"` with `"pong"` and ignores `"pong"` (§6.4).

**Close code on the wire.** A browser `WebSocket` may only send close code `1000` or a code from `3000` to `4999`. A device therefore cannot send `1003` or `1009`. For those two refusals it closes the socket with code `4400` and the documented reason string (`unsupported_data` or `message_too_big`); the computer learns of the close through the relay `CLOSE` frame as usual. `4400` and `1000` are sent as they are.

### 9.6 When a channel closes

The device reports the code and reason of every close, its own or the peer's, and does not reconnect by itself. When the other side closes, the device first opens and delivers, in order, every frame that arrived before the close; only then does it discard the session keys and report the close. If one of those frames does not open, the channel ends with `4400` instead. Codes from §6.6 that a device sees from the relay or the computer:

| Code | What the device should do |
|---|---|
| `1000` | Nothing: one side closed the channel on purpose |
| `4002` `computer_offline` | The computer is not connected, or its connection dropped. Try again later with a new pass |
| `4003` `computer_unlinked` | The computer no longer exists on this account. Stop |
| `4004` `device_removed` | This device was removed from the account. Stop; it has to be registered again |
| `4005` `computer_reconnected` | The computer opened a new relay connection. Connect again with a new pass |
| `4008`, `4009`, `4010` | A limit was hit. Wait before trying again |
| `4400` | The session failed. Connect again with a new pass |
| `4401` | The computer refused the pass or the device. Do not resend that pass. Reason `device_refused`: the owner refused this device on the computer; stop until the owner allows it. Reason `unauthorized`: the pass, key or handshake was not taken; a fresh pass may succeed |
| `1006` | The socket dropped, could not be opened in time, or refused a write, or the service refused the upgrade (§9.3) |

Codes `4001`, `1002`, `1003` and `1009` are sent to the computer or by the relay in answer to a misbehaving client; a correct device does not normally receive them, and reports them like any other code if it does.

---

## 10. Pairing by Code (revision 2)

A computer that is linked can show a short code. Another device enters it at the service and becomes a device of that computer, with no account on the device and no sign-in. It is the same device as any other from the computer's side (the same access pass, the same relay socket, the same end-to-end encryption and the computer's own refusal list, §7.3); only how it is registered and how it proves who it is differ.

The flow:

1. The computer asks for a code (§10.1) and shows it with the service's address.
2. The person opens the service in a browser on the other device, enters the code, and the page sends it with the device's public key (§10.2).
3. The service answers with a **device credential**. The device is now a device of that computer. It keeps the credential, and with it fetches an access pass for that computer whenever it wants (§4.5), until it or the computer removes it.
4. The computer asks the service what became of its code (§10.1) and shows who paired. The device reaches it through the relay like any device.

### 10.1 The computer's side (Computer Credential)

#### `POST /v1/computers/me/pairing-codes`
- **Response `201`** (`Cache-Control: no-store`):
  ```json
  { "pairing": { "id": "uuid", "code": "ABCDE-FGHJK", "expires_at": 1764350600000 } }
  ```
  The code is shown to the computer here and never again; the service keeps only a keyed hash of it. A new code makes the computer's earlier unused codes stop working, so a computer has one live code. A code lives 10 minutes and works once.
- **Errors:** `401 unauthenticated`; `403 too_many_paired_devices` when the computer already has its limit of paired devices (default 8); `429 rate_limited` after 10 codes in an hour.

#### `GET /v1/computers/me/pairing-codes/:pairingId`
- **Response `200`:**
  ```json
  {
    "pairing": {
      "id": "uuid",
      "status": "pending",
      "expires_at": 1764350600000,
      "redeemed_at": null,
      "device": null
    }
  }
  ```
  `status` is `pending`, `redeemed` or `expired`. When `redeemed`, `device` is `{"id": "uuid", "name": "Chrome on Mac"}` (`null` if the device was removed since).
- **Errors:** `401 unauthenticated`, `404 pairing_not_found` (also for another computer's code).

#### `DELETE /v1/computers/me/pairing-codes/:pairingId`
- Cancels an unused code. **Response `200`:** `{"cancelled": true}` (`false` when there was nothing to cancel).

#### `DELETE /v1/computers/me/devices/:deviceId`
- Removes a device paired to this computer: the device row and its credential go at once, and its relay sockets close with `4004` (`device_removed`). **Response `200`:** `{"removed": true, "device_id": "uuid"}`.
- **Errors:** `401 unauthenticated`, `404 device_not_found` for any device that is not paired to this computer (an account device or another computer's device is not the computer's to remove).

### 10.2 The device's side (public)

#### `POST /v1/pairing/redeem`
- **Auth:** none. Like every `/v1/*` route it is refused with `403 invalid_origin` when it carries an `Origin` other than the service's (§3.1 rule 3), so a page on another site cannot pair a browser.
- **Request:**
  ```json
  { "code": "ABCDE-FGHJK", "name": "Chrome on Mac", "public_key": "<base64url 65-byte P-256 ECDH key, as §4.4>" }
  ```
  The code is read without case, spaces or hyphens. `name` is 1–100 characters; `public_key` is validated as in §4.4. These two are checked before the code, so a bad key never says anything about a code.
- **Response `201`** (`Cache-Control: no-store`):
  ```json
  {
    "device": { "id": "uuid", "name": "Chrome on Mac", "public_key": "...", "public_key_hash": "...", "computer_id": "uuid", "created_at": 1764350000000, "updated_at": 1764350000000 },
    "computer": { "id": "uuid", "name": "Desk", "public_key": "<base64url>", "last_seen_at": 1764350000000, "online": true },
    "credential": "zhd_<43-char random base64url>"
  }
  ```
  The **credential** is returned once and stored only as a SHA-256 hash. A request that looks like it comes from a browser (it carries `Origin`, a Fetch Metadata header or a cookie, as in §3.1) is not given it: the service sets the `HttpOnly` cookie instead, `__Host-zh_device=zhd_...; Path=/; HttpOnly; SameSite=Strict; Secure; Max-Age=31536000` (`zh_device`, without `Secure` and the prefix, on a service at `http://`), and the page's scripts never see it. Any other client keeps `credential`.
- **Errors:**
  - `400 invalid_pairing_code`: the code is wrong, used, expired, malformed, or its computer was unlinked. **One answer for all of them**: nothing tells which, or that any code exists.
  - `400 invalid_request` / `invalid_public_key`, `403 invalid_origin`.
  - `403 too_many_paired_devices`: the code was right, but the computer is full. The code is not used up.
  - `429 rate_limited` with a `Retry-After` header (seconds) and `details.retry_after_s`: see §10.4. A code is not tried while the answer is `429`, so a right code is not used up by it either.

#### `GET /v1/pairing/session`
- **Auth:** the Device Credential, if there is one. **Always `200`** (`Cache-Control: no-store`), so a page that is not paired makes no failed request: `{"paired": null}`, or `{"paired": {"device": {...}, "computer": {...}}}` shaped as above. A browser whose cookie no longer means anything (the device was removed) is told to drop it.

#### `DELETE /v1/devices/me`
- **Auth:** Device Credential. A paired device removes itself, as the computer can (§10.1): the row, its credential, its push subscription, and its relay sockets (`4004`). The cookie is cleared. **Response `200`:** `{"removed": true, "device_id": "uuid"}`. Registered before `/v1/devices/:deviceId`; an account session takes the latter.

### 10.3 What a device credential is, and is not

It names **one device of one computer**. With it, and only it:

- `POST /v1/computers/:computerId/access-pass` and `GET /v1/relay/device/:computerId` for that computer and that device (§4.5, §6.2). For any other computer, including another computer of the same account, the answer is `404`.
- `PUT` and `DELETE /v1/devices/:deviceId/push-subscription` for that device (§8.1).
- `GET /v1/pairing/session` and `DELETE /v1/devices/me`.

It is **never** an account session and never a computer credential: every route that takes an account session (`/v1/me`, `/v1/computers`, `/v1/devices`, `/api/auth/*`, ...) and every route that takes a computer credential answers `401`. It has no account name and no password, and nothing in it identifies a person.

The credential does not expire. It stops working when the device is removed (by the device, by the computer, or by an account session `DELETE /v1/devices/:deviceId`), when the computer is unlinked (the device is deleted with it), or when the computer refuses the device locally (§7.3, which the service does not see and cannot override).

A device paired with a code is a device of the computer's account (`user_id` is the account that owns the computer, so the pass verifies as in §5.2). It does not count against `max_devices`; a computer may have at most `PAIRED_DEVICES_PER_COMPUTER` (8) of them.

### 10.4 Guessing

A code is 10 characters from a 31-character alphabet without `0 1 I L O` (31^10, about 8 × 10^14, 49.5 bits), live for 10 minutes, and good once.

- **Per address:** an address may make 10 wrong attempts in 10 minutes. The 11th and every one after, wrong or right, are answered `429` until the window ends. The address is the `CF-Connecting-IP` the platform reports, reduced to the client it stands for and stored only as a keyed hash: an IPv4 address as it is, an IPv4-mapped IPv6 address (`::ffff:a.b.c.d`) as that IPv4 address, and any other IPv6 address as its /64 (the first four groups of the expanded address), because one host owns a whole /64 and could otherwise use a new address for every try.
- **The increment is the check.** A try is counted (one atomic `INSERT ... ON CONFLICT DO UPDATE ... RETURNING count`, in the address's bucket and then the service's) **before** the code is looked up, and refused when the count is over the limit, so requests that start together are counted one by one and no more than the limit get past. A try that is refused, and a try with a right code, are given back; only wrong guesses stay counted. A blocked address therefore cannot use up the service's budget.
- **Across the service:** all addresses together may make 3000 wrong attempts in 10 minutes (`PAIRING_ATTEMPTS_GLOBAL`), so a swarm of addresses does not multiply the rate. At most 3000 guesses against 8 × 10^14 per window, with a handful of codes live, is far below any chance worth the name; the cost is that a swarm that burns the whole budget can hold pairing off for the rest of the window (it cannot pair anything).
- **Per code:** a wrong guess is not tied to a code (a wrong code is no code), so no count can be kept per code. A code is instead used up by its first right use, replaced by the computer's next code, and gone after 10 minutes; one computer may ask for 10 codes an hour. That count lives in a row of its own (`codes:<computer>`, a one-hour window) because the computer's earlier codes are deleted when it asks for a new one and could not be counted.
- Codes are stored under HMAC-SHA-256 keyed with a service secret, so a copy of the database cannot be searched for them; credentials, being 256 random bits, as SHA-256. Comparisons of stored hashes are constant-time. No log line carries a code, a credential or an address; the service logs events with the computer, pairing and device IDs only.

A device that pairs again with the **same key** (a browser that lost its cookie but kept its key) replaces its old row in the same batch, so it does not fill the computer's limit, and the old credential stops working. If anything fails after a code was taken, the code is given back: a right code is not burnt by a failure of the service's or by a computer that is full.

### 10.5 What this does not protect against

- **Anyone who sees the code in its ten minutes and enters it first** becomes a device of that computer. The computer's pairing screen shows the name of the device that used the code, so a surprise is visible at once, and the owner can refuse or remove it. A code that is read out loud or sent in a message should be treated as the key it is.
- **A link that carries the code** (`<CONNECT_URL>/#code=ABCDE-FGHJK`) only fills the code in; the page uses it when the person presses a button, never on load. The code is in the fragment, not the query: a browser never sends a fragment to the service, so the code is in no request and no log there. The page takes it out of the address once it is used. A person who is sent such a link by someone else should not use it.
- The service is trusted for the computer's public key at first use, as in §7.7 (a pairing makes no difference to that).
- **A device that came through the relay cannot mint access.** On the computer, `connect.pair_start` and `connect.account` answer "Do this on the computer itself." to a session that arrived through the relay (paired with a code or not); only a session on the computer itself may make a code or link the computer. `connect.pair_cancel` and `connect.remove_device` stay open to it, since taking access away from a distance is safe. Otherwise a phone that was lost and then removed could already have paired a second device that the removal does not reach.
- A stolen credential (the cookie of a browser that is not locked, for instance) is a device of that computer until it is removed. It still needs the device's private key to open a channel (§7.7): in a browser the key is non-extractable; on a local `zerohead` server acting as a client (`connect-remotes.json`, §7.7) both the credential and `skS` live on disk at mode `0o600`, so OS-user compromise yields both.

---

## 12. Hook Deliveries (revision 3)

A computer at home has no public address, but Composio (`plan/11` §6) delivers trigger events by HTTPS POST to one. The service gives a linked computer one: a POST there is sealed to the computer at once and queued until the computer takes it over its relay socket. The service never keeps a delivery in the clear and cannot forge one (it never has the webhook signing secret, which stays on the computer).

### 12.1 The computer's side (Computer Credential)

#### `POST /v1/computers/me/hook`
- **Response `201`** (`Cache-Control: no-store`): `{"hook": {"url": "<CONNECT_URL>/hooks/<computer_id>/<token>", "created_at": 1764350000000}}`. `token` is 32 random bytes, `base64url`. The address is answered here once; the service keeps only the SHA-256 of the token (D1 `hooks`, migration `0005_hooks.sql`). A new address replaces the computer's old one at once (one hook per computer); what is queued stays queued.
- **Errors:** `401 unauthenticated`.

#### `DELETE /v1/computers/me/hook`
- Removes the address and drops every queued delivery. **Response `200`:** `{"removed": true}` (`false` when there was none). Unlinking the computer does the same.

### 12.2 `POST /hooks/:computerId/:token` (public)

- Whoever holds the address may post to it; nothing else is checked by the service. Any method other than `POST`, and any address that is not a live one, is `404 hook_not_found` (one answer for a wrong token, an unknown computer and a removed hook).
- **The body is never parsed.** It is read up to **1,000,000 bytes** (`413 payload_too_large` beyond; the cap leaves room for the header and the seal inside one 1 MiB relay frame, §6.5). The headers `webhook-id`, `webhook-timestamp` and `webhook-signature` are taken as they are, each at most 1,024 bytes (`400 invalid_request` beyond); a missing one is sealed as `null` and the computer refuses the delivery.
- The service seals them at once (§12.3) with the arrival time and hands the result to the computer's Durable Object, which keeps it in its own SQLite: **at most 1,000 deliveries** per computer (`429 queue_full`, `Retry-After: 60`, when full: the delivery is not kept, and the sender may try again), each for **72 hours** (an alarm removes older ones).
- **Response `200`:** `{"received": true}`.

### 12.3 Sealing

HPKE (RFC 9180) **base mode** (`mode_base = 0x00`), the suite of §7.1 (`DHKEM(P-256, HKDF-SHA256)`, `HKDF-SHA256`, `AES-256-GCM`), single shot, to the computer's registered public key `pkR` (the one of §4.3):

```text
info      = UTF8("zerohead-connect-hook-v1:" || computer_id)
plaintext = header_len (u32, big-endian) || header (UTF-8 JSON) || raw body
header    = {"received_at": <ms>, "webhook_id": s|null, "webhook_timestamp": s|null, "webhook_signature": s|null}
sealed    = 0x01 || enc (65 bytes) || Seal(aad = 0x01, plaintext)
```

`received_at` is when the service read the request (Unix milliseconds). It is inside the ciphertext, so a queued delivery cannot be given a new one without the service sealing it again, which it can only do while it still has the plaintext (at arrival). `connect/protocol/vectors/hook-delivery.json` is one delivery sealed by the service's code with a fixed ephemeral seed (`ephemeral_ikm_hex`); the service's tests reproduce it byte for byte and `crates/link` opens it.

### 12.4 Handing deliveries over the relay

- A computer that takes deliveries says so when it opens its relay socket (§6.1) with the header `X-Zerohead-Hooks: 1`. A socket opened without it never gets a hook frame, so a computer running an older `zerohead` (one that closes on an unknown frame type) keeps working and its deliveries wait.
- Two frame types are added to the computer socket's framing (§6.3):

| `type` | Name | Direction | `conn_id` | `payload` |
|---|---|---|---|---|
| `0x04` | `HOOK` | Relay → Computer | The delivery's queue ID (`>= 1`) | The sealed delivery (§12.3) |
| `0x05` | `HOOK_ACK` | Computer → Relay | The queue ID of a `HOOK` it was given | Empty |

- The relay hands over deliveries oldest first, at most **16 unacknowledged** at a time, and the next one when one is acknowledged. A `HOOK_ACK` removes that delivery; one for an ID that was not handed to this socket is ignored (not malformed). When the computer socket is replaced or reconnects, everything handed over and not acknowledged is handed over again. A computer that sends `HOOK` is malformed (`1002`, as for `OPEN`).
- **The computer acknowledges a delivery once it has dealt with it for good:** recorded, or refused for a reason that will not change (it cannot be opened, its signature or time is wrong, it was seen before). It does not acknowledge one it could not record because of a passing fault (its database), so the relay hands it over again on the next connection. A delivery is therefore handled at least once, and the computer drops repeats by `webhook-id`.
- `HOOK_ACK` frames count against the computer's rate limit (§6.5) like any frame; the computer's pacing covers them.

### 12.5 What this does and does not protect against

- **The service** sees that deliveries arrive, from where, how big they are and when; never their content or headers in the clear after the request has been read. It cannot forge a delivery the computer accepts (no signing secret), and it cannot replay one: the computer checks `webhook-timestamp` against `received_at` (300 seconds), refuses one that arrived more than 7 days before (it remembers `webhook-id`s for 30 days), and drops a repeated `webhook-id`.
- **The address is a bearer secret.** Anyone who learns it can fill the queue (1,000 deliveries, then `429`) and so delay real deliveries, but cannot make the computer accept anything. The computer replaces it with a new one whenever triggers are turned off and on.
- A compromised service at the moment of arrival sees that delivery's plaintext, as any HTTPS endpoint would.

### 12.6 Separate WhatsApp Cloud API hook (`plan/35`)

WhatsApp Cloud API webhooks use their own hook slot (`whatsapp_hooks`, migration `0007_whatsapp_hooks.sql`) so enabling the WhatsApp chat bridge never overwrites a computer's Composio trigger hook.

- `POST /v1/computers/me/hooks/whatsapp` (Computer Credential, JSON body `{"verify_token": "<token>"}`): creates or replaces the computer's WhatsApp hook and stores only SHA-256 hashes of the URL token and `verify_token`. Returns `201` (`Cache-Control: no-store`) with `{"hook": {"url": "<CONNECT_URL>/hooks/whatsapp/<computer_id>/<token>", "created_at": ...}}`.
- `DELETE /v1/computers/me/hooks/whatsapp` (Computer Credential): removes the WhatsApp hook address without clearing queued Composio deliveries. Returns `200` `{"removed": true|false}`.
- `GET /hooks/whatsapp/:computerId/:token` (public): answers Meta's webhook verification challenge (`hub.mode=subscribe`, `hub.verify_token`, `hub.challenge`) with `200 text/plain` carrying `hub.challenge` when the hashed `verify_token` matches in constant time, `403 invalid_verify_token` on mismatch, and `404 hook_not_found` for unknown or removed hooks.
- `POST /hooks/whatsapp/:computerId/:token` (public): seals the raw body (capped at 1,000,000 bytes) together with `x-hub-signature-256` (carried in `webhook_signature`) and `received_at` using the same HPKE sealing (§12.3) and relay delivery (§12.4). The computer verifies `x-hub-signature-256` locally against its Meta App Secret and rejects deliveries older than 7 days or when the WhatsApp bridge is disabled.

---

## 13. Email About zerohead (revision 4)

An account may ask for news about zerohead by email (`plan/18`). Nobody is emailed who did not ask, and asking is confirmed from the address itself (double opt-in). The choice is `off`, `pending` (asked, not confirmed) or `on`, kept with the time it last changed (D1 `marketing_choices`, migration `0006_marketing.sql`). **An account with no row is `off`.**

### 13.1 At sign-up

`POST /api/auth/sign-up/email` takes one more optional field, `marketing_opt_in`. Only the boolean `true` asks; a missing field, `false` and any other value are `off`. The service takes the field out of the body before the account library reads it and writes the choice for the account that request made: `pending` or `off`, never `on`. A client that does not know the field sends none, and a service that does not know it ignores it.

### 13.2 The account's own choice (User Session, or a device in the account's list)

All three take an account session or the credential of a device that is in the account's list now (§18.1), whether or not it may approve others. Anything else is `401 unauthenticated`: a device paired with a code (§10.3), a computer and an unknown credential. A device that was removed gets `401 device_removed`.

#### `GET /v1/me/marketing`
- **Response `200`** (`Cache-Control: no-store`): `{"marketing": {"status": "off"|"pending"|"on", "changed_at": 1764350000000|null, "can_send": true|false}}`. `changed_at` is `null` for an account that never chose. `can_send` is `false` while the service has no email settings (§13.5).

#### `PUT /v1/me/marketing`
- **Request body:** `{"opt_in": true|false}` (anything else is `400 invalid_request`).
- `true` makes `off` into `pending` and sends one confirmation email (§13.3); an account that is already `pending` or `on` is left as it is and no email is sent. `false` is immediate from any state: the choice is `off`, every confirmation link of the account stops working, and an account that was `on` is removed from the email service (§13.5).
- **Response `200`:** `{"marketing": {...}, "confirmation": "sent"|"limited"|"unavailable"|"failed"|null}`. `confirmation` is `null` when no email was due (also when the account opted out again before the email was made, §13.3); `limited` when a limit of §13.3 refused it; `unavailable` when the service cannot send email; `failed` when the email service did not take it. In all four the choice is stored.

#### `POST /v1/me/marketing/resend`
- A new confirmation email for a choice that is `pending`, under the same limits. **Response `200`:** as `PUT`. **Errors:** `409 not_pending`; `429 rate_limited` with `Retry-After` and `retry_after_s`.

### 13.3 The confirmation email and its link

- The email carries one link, `<service>/confirm-email#t=<token>`. `token` is 32 random bytes, `base64url` (43 characters). The service keeps only its SHA-256 (D1 `marketing_confirmations`). It works **once**, for **48 hours**. A newer link, or opting out, ends the account's older ones. The email holds nothing a person typed.
- The token is in the fragment, so no request carries it until the person acts. `/confirm-email` is a screen of the hosted app (§ "The hosted app" in `plan/05`), under its Content-Security-Policy, that needs no session. **Opening the link changes nothing** (mail scanners open links): the screen's one button posts the token.
- **Limits:** for one account, 1 confirmation email in 5 minutes and 3 in 24 hours; for one network address (§10.4's rule: a keyed hash of `CF-Connecting-IP`, an IPv6 /64 as one), 5 in 24 hours, sign-ups included. An email the email service did not take does not count.
- **A link is made, and its email sent, only for a choice that is `pending` at that moment.** The statement that stores the link checks the choice, so an opt-out that came first (a sign-up's email goes after the answer) leaves no link and no email, and counts for no limit. An opt-out that comes while the email is on its way deletes the link, so that email's link is `not_valid`.
- The email is tried once and never again by itself: the link's token is not kept, and a late email is worse than none.

#### `POST /v1/marketing/confirm` (public)
- **Request body:** `{"token": "<43 characters>"}` (`400 invalid_request` for any other shape).
- **Response `200`** (`Cache-Control: no-store`): `{"result": "confirmed"|"already_confirmed"|"expired"|"not_valid"}`. `confirmed`: in one transaction the link is used up, the choice goes from `pending` to `on` with the time, and the address is queued for the email service. `already_confirmed`: this link was used and the account is still `on`. `expired`: the link ran out. `not_valid`: anything else (an unknown or replaced link, or an account that has opted out since). Only `confirmed` changes anything.

### 13.4 `POST /webhooks/resend` (public, signed)

The email service calls this when a contact changes there, which is how an unsubscribe link in an email reaches the account's choice.

- Without the email settings the route is `404 not_found`.
- The body is read raw, at most **256 KiB** (`413 payload_too_large`), and the signature is checked before anything is parsed: headers `svix-id`, `svix-timestamp` (seconds) and `svix-signature` (space-separated `v1,<base64>` entries); a valid entry is HMAC-SHA256 of `<svix-id>.<svix-timestamp>.<raw body>` under the base64 part of the signing secret. A missing header, a signature that does not match or a time more than **5 minutes** from now is `401 invalid_signature`.
- **It can only turn a choice off.** `contact.updated` with `data.unsubscribed: true`, `contact.deleted`, and `contact.topics.updated` with any topic `opt_out`, for an account whose address is `data.email` (compared in lower case), whose choice is `on` and did not change after the event's `created_at`: the choice becomes `off`, the account's links end and the address is queued for removal. Every other message is answered and does nothing, the echoes of the service's own calls included.
- A message is acted on once: its `svix-id` is recorded in the same transaction as the change. **Response `200`:** `{"received": true}`, with `"duplicate": true` for a message seen before (a refusal would make the sender try again and, in the end, switch the endpoint off).

### 13.5 The email service

- Email is sent, and contacts kept, at Resend (`https://api.resend.com`). News needs four settings, **all or none** (the emails of §15 need only the key and the sender): `RESEND_API_KEY`, `RESEND_WEBHOOK_SECRET`, `RESEND_FROM` and `RESEND_SEGMENT_ID`. With any missing it is dormant: choices are stored, a tick stays `pending`, nothing is sent, the queue waits and the webhook is `404`.
- **Only an account that is `on` is ever a contact.** A change that must reach Resend is a row in D1 `marketing_outbox`, one per address, which says only "sync this address". When it is tried the choice is read again: `on` → the contact is created with the account's name in the segment (or, when it is already there, set subscribed and added to the segment); anything else, a deleted account included → the contact is deleted (`404` is success). So a late try of an old opt-in can never undo a newer opt-out.
- A row is tried at once and by a Cron Trigger every 5 minutes, with a wait that doubles from 1 minute to 6 hours. It is removed only when Resend took the call and the row did not change meanwhile. It is never dropped, so **an opt-out always arrives**.
- Deleting a `user` row whose choice is `on` queues its address (a D1 trigger), so the contact goes with the account.

---

## 14. Signing In to an App (revision 5)

A computer signs in to an app's own MCP server with OAuth 2.1 and PKCE (`plan/52`). When the owner's browser is on the computer, it comes back to the computer's own address and Connect has no part in the way back. From any other device it comes back here, and the service passes the answer on, sealed. **The service cannot use an answer**: the PKCE verifier is made on the computer and never sent here.

### 14.1 `GET /app-sign-in/client.json` (public)

Who zerohead is, as a client ID metadata document. **In production its address is `https://connect.zerohead.app/app-sign-in/client.json`, and that address is the client ID. It is final**: apps keep sign-ins under it, so it can never move or be answered by anything else, and it must be live before a computer can sign in with it.

- **Response `200`** (`Cache-Control: public, max-age=3600`): `client_id` (its own address), `client_name`, `client_uri`, `logo_uri`, `policy_uri`, `redirect_uris`, `application_type: "native"`, `grant_types: ["authorization_code", "refresh_token"]`, `response_types: ["code"]`, `token_endpoint_auth_method: "none"`.
- `redirect_uris` holds `<CONNECT_URL>/app-sign-in/return` and the computer's own `/api/app-sign-in/return` under `127.0.0.1`, `localhost` and `[::1]`, each with no port (RFC 8252 §7.3: an app accepts any port) and with zerohead's usual port. A return address may be added, never removed.
- An app that does not take such a document is introduced to by dynamic registration (RFC 7591), which the computer does itself.

### 14.2 `POST /v1/computers/me/app-sign-ins` (Computer Credential)

- **Request body:** `{"state_hash": "<64 lowercase hex characters>"}`: the SHA-256 of the `state` the computer made (32 random bytes, `base64url`). Anything else is `400 invalid_request`.
- **Response `201`** (`Cache-Control: no-store`): `{"app_sign_in": {"return_url": "<CONNECT_URL>/app-sign-in/return", "expires_at": 1764350000000}}`.
- The service keeps the hash, the computer's ID and the time (D1 `app_sign_ins`, migration `0008_app_sign_ins.sql`). It counts for **10 minutes**. The row goes when its answer comes, or with the Cron Trigger (every 5 minutes) after its time is up, so it is kept for at most about 15 minutes. At most **20** wait for one computer (a new one ends the oldest). It is not told which app it is for. Unlinking the computer removes them.
- **Errors:** `401 unauthenticated`. A service of an earlier revision answers `404`.

### 14.3 `GET /app-sign-in/return` (public)

- The app's page sends the browser here with `state` and either `code` or `error`. The service reads only `state`, and uses the waiting sign-in up in one statement, so an answer is passed on once. Then it seals the **whole query as it came** (at most 8,192 characters) as a hook delivery (§12.3) whose header has one more field, `"kind": "app_sign_in"`, with the three webhook fields `null`. It goes through the same queue and relay (§12.4).
- **Only the service sets `kind`.** Whoever may post to a hook address cannot make a delivery look like an answer, and the computer never treats one with a `kind` as a webhook. A computer acknowledges a `kind` it does not know.
- The answer is a small page with no script, under `default-src 'none'`, `no-store` and `Referrer-Policy: no-referrer`: "You can close this window" (`200`), "Your computer is not connected" (`200`, the answer waits in the queue), "This page is no longer open" (`400`: no `state`, an unknown, used or old one), or "Your computer could not take the answer" (`429`, the queue is full). It never repeats anything of the query.
- Any other method is `405`, so a link check does not use a sign-in up.

### 14.4 What this does and does not protect against

- **The service** sees, for the length of one request, an app's one-time code and the `state`. The code needs the verifier, which only the computer has. It could keep an answer back, or put another in its place, but the computer accepts only one with the `state` it made, checks the `iss` where the app sends it, and trades the code with its own verifier. The service never sees a token.
- **Logs.** Cloudflare's request logs of the service can hold the address with the code in it. It is worth nothing without the verifier, works once and ends in minutes.
- **An answer from the wrong person.** Somebody who can start a sign-in on their own computer can send its page to another person. If that person agrees at the app, the sender's zerohead is connected to that person's account. Any sign-in that ends on another device has this, a device code included. The app's page names zerohead and asks before it agrees; nothing here can tell the two people apart. The loopback way back does not have it.

---

## 15. Codes by Email (revision 6)

Two emails that an account needs and nobody has to ask for in advance: a code that confirms its address, and a code for a new password. Both are digits that a person types into an app, so no page and no link is needed.

### 15.1 The codes

- Confirming takes **6 digits** and an account session. A new password takes **8 digits** and the request that asked for them (§15.3).
- A code works **once**, for **10 minutes**, and ends after **5 wrong tries**. A newer confirmation code ends the one before; password reset requests are independent. A code of one kind is worth nothing for the other. The service keeps only a keyed hash and deletes expired codes every 5 minutes.
- **Limits**, for confirmation, restart and deletion, per kind and email address: 2 codes in 5 minutes and 6 in 24 hours. For one network address (§10.4's rule) 20 in 24 hours. An email that did not go does not count. `429 rate_limited` with `Retry-After` and `retry_after_s`. Reset email limits are below.
- Spaces and hyphens in a code are ignored. The email holds nothing a person typed.
- `503 email_unavailable`: this service has no `RESEND_API_KEY` or `RESEND_FROM`.
- The routes of the library that makes the codes (`/api/auth/email-otp/*`, `/api/auth/sign-in/email-otp`) are not there: `404`. A code never signs anyone in.

### 15.2 Confirming the address (User Session)

`GET /v1/me` says `user.email_confirmed`. An account that is not confirmed can do all that it could before this revision.

#### `POST /v1/me/email/code`
- Sends a code to the account's address. **Response `200`** (`Cache-Control: no-store`): `{"sent": true, "email_confirmed": false}`, or `{"sent": false, "email_confirmed": true}` when there is nothing to do.
- **Errors:** `401`, `429`, `502 email_failed` (try again), `503`.

#### `POST /v1/me/email/confirm`
- **Request body:** `{"code": "123456"}`. **Response `200`:** `{"email_confirmed": true}`.
- **Errors:** `400 invalid_code` for a wrong, used, old and missing code alike, `401`.

### 15.3 A new password (public)

The code request itself does not say whether an account exists. This is not a promise of account privacy across sign-in routes: sign-up can tell a caller that an address is already in use.

#### `POST /v1/password/code`
- **Request body:** `{"email": "..."}`. **Response `200`:** `{"sent": true, "request": "<43 base64url characters>"}`. Keep this random request in memory for the matching reset. The response is the same whether the account exists or not and even if a limit prevents sending. Delivery happens after the response. Only the hash of the request is kept.
- Optional: the account's own device credential or session (§2). It counts as known even on a new network and has its own email allowance. A missing, invalid or other account's credential is ignored. The answer never indicates which allowance applied.
- Per account, at most **3 live requests from unknown networks** and **3 from known networks**, including authenticated requests in the latter. A new request never ends an earlier one. A fourth live request in a group sends no email and spends no allowance. A try is reserved before comparison; only wrong codes spend one of that request's five tries.
- Per email address, **4 emails per 4 hours** in each of three separate groups: unknown networks, known networks, and matching account credentials or sessions. Across accounts, a network can send up to **20 reset emails per day**, or **60** when known to the requested account. Both thresholds use the same network total. The answer never reveals whether mail was sent.
- **Errors:** `400 invalid_request` / `invalid_email`, `503 email_unavailable`.

#### `POST /v1/password/reset`
- **Request body:** `{"email": "...", "request": "...", "code": "1234 5678", "password": "..."}`. **Response `200`:** `{"reset": true, "cleared": {"computers": 0, "devices": 0}}`. **Every session of the account ends**, earlier known networks are replaced by the network that completed the reset, and the address is confirmed. It signs nobody in. An account with no password gets one. An earlier sign-up, password sign-in, device-code exchange or Google flow cannot establish a session after reset. A stale device-code exchange returns `400 invalid_grant`; a stale Google app exchange returns `400 invalid_code`.
- Both resetting and changing a password cancel waiting restarts, deletions and pending approvals. They end session reservations, clear the session request count, invalidate the other reset requests and end every device code that was approved and not exchanged yet, whether or not `revokeOtherSessions` was asked for. Approve the computer again after changing the password. Signed lists and their device credentials stay. When a reset first confirms the email of an account created after migration 0009 that has no signed list, provisional computers, devices and the legacy mark are cleared. The counts in `cleared` are those provisional registrations, paired devices included. When nonzero tell the owner to link again. Older accounts keep those records (§18.3). The new app confirms before linking; older apps may still link while unconfirmed.
- **Limit:** A live `request` has its own five tries, independent of the network. Missing, unknown, used, expired or exhausted requests share 30 per minute per network (§10.4). They answer `400 invalid_code`, then `429 invalid_code` with `Retry-After` and `details.retry_after_s`.
- **Errors:** `400 invalid_code` (also for an unknown or missing request, or an address without an account), `400 password_too_short` (under 8) / `password_too_long` (over 128), which use up no code. If the transaction cannot be confirmed after up to three tries, including when a retry finds the request gone after a lost answer, `500 reset_incomplete`: “Ask for a new code and set the password again.” The password might already have changed.

Changing a password that is known is `POST /api/auth/change-password` with `{"currentPassword", "newPassword", "revokeOtherSessions"}` and an account session. Limit: 5 failures per account in 15 minutes (`429`). A reset that wins before the change is written prevents that write and any session revocation. A reset after the change also invalidates its replacement session. On `401`, sign in again.

---

## 16. Signing In With Google (revision 6)

The app opens the person's browser at this service, Google asks them, and the browser goes back to the app with a code. The app swaps the code for a session. The service has the Google client, so an app holds no key and no library of Google's. **Never open these addresses inside an app's own web view**: Google refuses that.

Off without `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET`.

#### `GET /v1/sign-in-options` (public)
- **Response `200`:** `{"password": true, "google": false, "email_codes": true}`. An app offers Google only when `google` is `true`.

#### `GET /sign-in/google` (the browser)
- **Query:** `to` is `desktop` (with `port`, 1024–65535), `android`, `iphone` or `device` (with `user_code`, for the page of §3.2). Except for `device`: `challenge`, the `base64url` SHA-256 of a secret `verifier`, and `state`, both 43 characters. The app makes `verifier` and `state` from 32 random bytes each, new for every sign-in.
- Anything else is a page with `400`, and nothing is ever sent to an address from the query.
- It leads to Google with the scopes `openid email profile` and PKCE of its own.

**Back to the app**, with `code` and `state`, or `error` (`cancelled`, `not_linked`, `failed`) and `state`:

| `to` | Address |
|---|---|
| `desktop` | `http://127.0.0.1:<port>/signed-in` |
| `android` | `<CONNECT_URL>/app/signed-in`, which the app has verified as its own (`/.well-known/assetlinks.json`) |
| `iphone` | `app.zerohead.mobile:/signed-in` |

The app drops an answer whose `state` is not the one it made.

#### `POST /v1/sign-in/exchange` (public)
- **Request body:** `{"code": "...", "verifier": "..."}`. **Response `200`** (`Cache-Control: no-store`): `{"token": "<session token>", "user": {"id", "email", "name", "email_confirmed"}}`.
- A code works for 2 minutes and is used up by the first try, right or wrong. `400 invalid_code` for everything else.

**What holds:**
- The code alone is worth nothing, so a browser history, a log or another program that sees the address gets no session.
- Every way back leads to the device whose browser finished the sign-in. A link sent to someone else can therefore not bring their account to the sender.
- The browser is not signed in to this service afterwards, except for `device`.
- Google's tokens are never stored. The account keeps Google's user ID, the name and the address.
- **Google opens an account that is there already only when both sides confirmed the address**: Google, and the account itself (§15). Otherwise `not_linked`. Without this, someone could make an account with your address first and wait for you to sign in to it.
- `/api/auth/sign-in/social` is not there (`404`).

---

## 17. The Trust List (revision 7)

One signed, append-only chain per account says which apps and computers belong together. The service keeps a copy and hands it out. It cannot sign an entry, and nobody takes its word for one. The rules are in `crates/trust` (Rust), `mobile/shared/…/trust/` (Kotlin) and `connect/src/trust/` (TypeScript), all held to `protocol/vectors/trust-list.json`. **This design has not been security reviewed.**

### 17.1 Parts

- An **app** (desktop or phone) has two P-256 key pairs: the agreement key of §7.1, and a **signing key** (ES256) that signs entries and nothing else. The SHA-256 of the 65-byte signing key is its **key ID**.
- A **host** is a zerohead server. It has a `server_id` that belongs to its data, a host key (the computer key of §7), and the `computer_id` the service gave it. A host never signs and never approves.
- At most **3** devices may approve others. Every verifier enforces it.

### 17.2 An entry as bytes

`entry = payload || signature`, where `signature` is the 64-byte `r || s` of ES256 over `"zerohead-trust-v1" || 0x00 || payload`. The **hash** of an entry is the SHA-256 of what was signed, without the signature: a signature can be written in two ways, and both are the same entry. A verifier reads the bytes it received and MUST NOT encode an entry again to check it. An entry has at most 8192 bytes.

Numbers are big-endian. `text` is a `u16` length (1 to 128 bytes) and UTF-8 with no control characters (Unicode category Cc). `ascii` is a `text` of visible ASCII only (`0x21` to `0x7E`). `point` is an uncompressed P-256 point on the curve. `flag` is the byte 0 or 1. `optional id` is a `flag`, then the 32 bytes when it is 1.

```text
payload   = version (u8, 1) | kind (u8) | number (u32) | previous (32) | at (u64, Unix ms, < 2^53) | signer (32) | body
device    = sign_key point | agree_key point | name text | platform ascii
host      = server_id ascii | host_key point | computer_id ascii | epoch (u32) | name text | platform ascii | app optional id
```

| Kind | Body |
|---|---|
| 1 `start` | `account_id ascii`, `service ascii`, `device`, `recovery_key point` |
| 2 `device` | `device`, `may_approve flag`, `replaces optional id` |
| 3 `host` | `host` |
| 4 `right` | `device id (32)`, `may_approve flag` |
| 5 `remove` | `1` and `device id (32)`, or `2`, `computer_id ascii` and `stop_agents flag` |
| 6 `recovery` | `recovery_key point` |
| 7 `recover` | `device`, a count (u8), as many `device id (32)`, `recovery_key point` |
| 8 `close` | `stop_agents flag` |

Nothing may follow the body. `at` is the signer's clock. It is shown and never decides anything.

### 17.3 Rules

A list begins with a `start` whose `number` is 0, whose `previous` is zeros, and which the device in it signed. The caller compares its `account_id` and `service` with its own. The hash of `start` is the **ID of the list**. Every later entry:

1. has the next `number` and the hash of the newest entry as `previous`;
2. is signed by a device that is in the list and may approve. Two exceptions: a device without the right may `remove` itself and a host whose `app` it is, and `recover` is signed by the recovery key and by nothing else, which signs nothing else;
3. names only devices and computers that are in the list (`right`, `remove`, `replaces`, `app`, the devices of `recover`), and changes something;
4. adds only keys (signing, agreement, host and recovery keys alike) and `computer_id`s that were never in the list before;
5. gives a `server_id` that the list knows the epoch after its last one. The entry then takes the place of the one before. A `server_id` that is new may begin with any epoch but 0. **One exception to 4 and 5:** a `host` whose `server_id`, `computer_id`, `host_key` and `epoch` are all those of a computer in the list changes its `name`, `platform` or `app` and nothing else. The `app` changes only when it was empty or is no longer in the list;
6. leaves 1 to 3 devices that may approve.

Nothing follows a `close`. A verifier keeps the ID and the newest entry it has seen and only moves forward. An entry in a place where it knows another one is a **branch**: it is refused, and the person is told.

**A branch at a computer.** Two entries for one place mean that a signature was held back, or that a device signed after it was removed. The computer cannot know which branch is true. When the other branch verifies from the same `start`, the computer keeps both and, until a person **at the computer** chooses one, accepts from afar only devices that are in **both**, with the same two keys. Nothing else it holds or runs changes.

**Signing.** `at` protects nothing, so an entry that was signed and never published stays valid at its place. Therefore a signer

- adds the entry to its own list first, which refuses what no one would take, has the service check it without a signature (§18.4), and sends only what passed both;
- saves the signed entry before it sends it, and sends the same bytes again while it does not know the outcome;
- signs nothing else for the same `previous` until it knows the outcome.

### 17.4 The recovery key

The code is 30 characters of `0123456789ABCDEFGHJKMNPQRSTVWXYZ`, from 150 random bits, shown in groups of five. When it is typed, case, white space and dashes of any kind do not matter, `O` is `0`, and `I` and `L` are `1`. The private key is the first valid P-256 scalar of `HKDF-SHA256(salt = "zerohead-recovery-v1", ikm = the 30 characters, info = account_id || 0x00 || first || n)` for the bytes `n = 0, 1, …`. `first` is the 32-byte ID of the device that signed `start`, also after that device has left. The code and the private key never leave the device.

**Why `first`.** The public recovery key is in the list, so the service knows it and could begin a list of its own with it. That list is sound to every verifier. The code of the person must not fit it, or a new device would join the service's list, with the service's devices in it. A `start` with the same `first` can only be signed by the person's own first device. So an app compares the key it makes from the typed code with the one in the list before it shows or signs anything, and says that the code is not the one of this account when they differ. The recovery key can only be made once the signing key of the first device exists.

### 17.5 The number

What asks to be let in (N) makes an **offer**: `1 (u8) | flag, device | flag, host`, with at least one of the two, and at most 2048 bytes. A desktop that also runs a zerohead offers both, a computer without a screen only the host. An app that is in the list already offers itself again with the host it adds.

1. N sends `commitment = SHA-256("zerohead-approve-v1-commit" || 0x00 || random_N (32) || offer)`.
2. The approving device (T) sends `random_T (32)`, the list's ID, its newest hash and its key ID.
3. N reads the chain (§18.2), checks that it verifies and that the ID and the hash of step 2 are in it, and shows since when the list exists and which device approves. Then it sends the offer and `random_N`. T MUST check the commitment.
4. Both show `SHA-256("zerohead-approve-v1-number" || 0x00 || random_N || random_T || list_id || head || key ID of T || offer)`: its first 8 bytes as a number, modulo 1,000,000, with six digits.
5. Both people press **They match**. Only after N's press does T sign: `device` when the offer has one that is not in the list yet, then `host` when it has one. T signs the host with the epoch its list asks for when the list knows the `server_id`, and with the offered one otherwise.
6. N gets the whole chain and MUST check that it verifies, that its `account_id` and `service` are the ones N signed in to, that its ID is the one from step 2, that it has been at the head from step 2, that N's own keys are in it, and that T's key ID signed the entry that added them. Only then does N keep the list.

**Which copy counts.** The service carries all of this and may change its answers. The number protects only when each side uses the values it saw first:

- T MUST keep the commitment before it sends `random_T`, send one `random_T` for a request, and compute the number from its own random, list ID, head and key ID, never from an answer of the service.
- N MUST keep the first answer with `random_T`, list ID, head and approver before it reveals, and compute from that one.
- When an answer later differs, or the app was closed in between, that side refuses the request and a new one begins. Different numbers are an alarm ("Someone may be between your devices"), not something to try again.

**What T checks and shows.** The name and platform from the offer, never from the request, without control and formatting characters (Unicode Cc and Cf). A host's `app` MUST be empty or the offered device. When the list knows the `server_id`, T says which computer the new one takes the place of.

### 17.6 What a computer checks

Once a computer has a list, step 4 of §7.3 is replaced, and the computer never goes back, also not after it left the account:

- `pkS` MUST be the agreement key of a device in **its own copy** of the list. A valid pass alone opens nothing.
- Message 0 may carry more than the pass: `"trust_head"` (the hex hash of the newest entry the app has) and `"trust_entries"` (a list of entries, base64url, from the start).
- If the computer does not know `trust_head` or the key, it follows `trust_entries` when they are there, and otherwise asks the service (§18.2) once, for at most 3 seconds. If it then still does not know the **head**, or the key, it closes with `4401` `trust_behind` when no entries came, also when it knows the key. With entries, a key that is still unknown is closed with `4401` `device_not_approved`. After `trust_behind` an app connects once more, with its entries. The service can therefore not hide an entry from a computer that an honest device reaches.
- An app gives every computer it can reach each new entry over the open channel (`trust.follow`), at once when it signed a removal.
- After each new entry the computer ends the open sessions of every device that is no longer in the list, before it does anything else.
- **From before.** When a computer takes its first list, it notes the devices it knew then, by their ID and agreement key as it had pinned them. Exactly those keep working. They are removed at the computer or by a device in the list, and the note only gets shorter. The service cannot add to it.
- A device that was turned away at the computer is known by its key, not only by the ID the service gives it, and no answer of the service lifts that.
- After a person chose between two versions (§17.3), another version counts only when its first entry is signed by a key that may approve in the chosen one, at that moment or now, or by the recovery key.
- An app takes the host key from the list, never from the answer of §4.5, and refuses a computer that is not in its list. A computer that is ahead gives the app its entries over the open channel (`trust.entries`).

---

## 18. Accounts with a Trust List (revision 7)

Everything here is JSON over the routes of §4, with `Cache-Control: no-store`. Entries, offers and random values are base64url. Hashes, key IDs and list IDs are lowercase hex.

### 18.1 Credentials

An app **must not erase its keys on a plain `401`**. Erase them only when an entry that it verified itself removes this device or closes the account, or on its own sign-out. `device_removed` without such an entry is only the service's word: the app says that it is signed out, and keeps its list and keys until it is let in again. The service never accepts a computer's credential hash as a new device's hash. A retired device stays removed even if the account later closes. A discarded or expired waiting reservation leaves no credential record.

After `recover` or `restart` only the requesting session can remain. When one device removes or replaces another, the joining session of the removed device ends; sessions not associated with any remaining signed-in device end too. **A phone from before the list that signed in to the account has only such a session**, and the service does not know which one is its own, so this signs it out: `401 unauthenticated` for its next access pass or connection, while one that is open lasts until it closes. It is still a device from before, keeps its keys and what it knows, and signs in again. A device that was paired with a code has a credential of its own (§10) and stays signed in. These changes also end outstanding device-code authorizations. `GET /api/auth/list-sessions` is disabled. A device credential cannot identify a separate session that the caller may also have. After a password reset, a removal can therefore end the caller's new session too: sign in again when a session is needed, keeping the device's keys and credential.

Ending a session cancels its open approval (including `confirmed`) and drops its waiting computer reservations. Dropping a reservation cancels the computer's request too. `/mine` then says `cancelled` and another request can begin immediately. On removal of another device, all session reservations go; on recovery only those of the recovering session can stay. A computer already approved no longer depends on the session that reserved it.

- **Device credential of an account.** The app makes it itself: `zhd_` and 32 random bytes in base64url. It gives the service only `credential_hash`, the hex SHA-256 of the whole string, at the moment it is let in. So no answer ever carries it and a lost answer loses nothing. Send it in `Authorization: Bearer`, never as a cookie. It works for `GET /v1/me`, the account's choice about news (`/v1/me/marketing`, §13.2), `GET /v1/computers`, access passes and relay sockets of its account, its own push address, and the routes below that explicitly take it. It does not expire. A changed password does not touch it.
- **Ticket** (`zhr_…`): what an approval request is followed with. Returned once.
- For an account with a list, `POST /v1/devices` and new pairing codes answer `409 approval_needed`, and outstanding pairing codes cannot be redeemed. A listed device needs its own credential for passes, relay and its push address. The old session and paired-device paths keep working for devices from before, with their existing keys, until they are removed themselves. One with only a session may have to sign in again before that (above). A computer still applies §17.6 independently. Only a signed entry can change a listed device or host's membership. `DELETE /v1/computers/me` may discard a waiting reservation or unlink a computer from before; it cannot delete a listed host.
- **Signed-out and removed.** A credential of a device that was removed answers `401` with the code `device_removed`. Removal also ends the account session the device joined with. A removed computer's credential works only for `GET /v1/trust`, for 400 days. Its list, head and entries end at the entry that removed or replaced it, even if the account later starts again or closes. It sees no pending account changes.

### 18.2 Reading the list

**`GET /v1/trust?after=<n>`** (session, device or computer credential). `n` is the number of the newest entry the caller has, left out for all.

```json
{ "list": { "id": "…", "head": "…", "count": 7 }, "entries": ["…"], "more": false, "account_id": "…",
  "restart": null, "deletion": null }
```

`list` is `null` when the account has none. `count` includes entry 0. At most 200 entries come at once. A waiting or detached computer may read this route with its credential. When the list ID changes, read from entry 0 without using the old `after`. `restart` and `deletion` are `{ "at": <when it happens>, "asked_at": …, "device_name": <name or null> }` while one waits (§18.6, §18.7); `device_name` is null when the caller was only a session. N reads the list with its account session **before revealing**, and checks the list ID, head and approving key against it.

For 400 days after deletion a computer or device gets `410 account_closed` with `details: { "entries": [ … ], "more": false }`, paged by `after` just as above. A signed deletion ends in `close`. To acknowledge receipt after verifying it, a computer reads once more with `after` equal to the number of `close`. Once every computer still in that list has acknowledged, only `close` is retained. An unsigned deletion gives an empty array. Missing or unverifiable entries are no order: the computer treats that like an outage.

### 18.3 The first device

**`POST /v1/trust/start`** (session with a confirmed address, else `403 email_not_confirmed`): `{ "entry", "credential_hash", "computer_credential"? }` → `201 { "device": { "id", "key_id", … }, "list": … }`.

- `409 list_exists` when there is a list. The same entry again with the same `credential_hash` answers as the first time.
- An account that has had a computer but no list needs an existing computer credential (`403 computer_credential_needed`). Only computers already linked at migration, or the initial legacy computer registered afterwards, can prove first trust. A password holder cannot create another eligible computer or erase this requirement by unlinking. On a self-hosted service only, `ALLOW_UNCONFIRMED_EMAIL=1` can waive confirmation for this route; it never waives the computer proof.
- Devices and paired devices from before stay, shown as such, and do not count.
- On an older account, show the linked computers (`GET /v1/computers`) for the owner to check before making the first list. An email reset on an older account does not erase them.

### 18.4 Entries

**Check before signing.** `POST /v1/trust/check` with the same credential as the intended change, `{ "for": "entries" | "approve" | "recover" | "close", "approval_id"?, "payloads": [ … ], "session_token"? }`. Send the base64url payloads without the final 64 signature bytes, `approval_id` for `approve`, and the fresh `session_token` for `close`. `recover` may also supply `credential_hash` to check availability. Checks the proposed change with the same rules except signature verification. Returns `200 { "ok": true }` or the intended route's error; stores no proposal, makes no reservation and uses no recovery try. A signed entry refused later could still be published: check first, then sign exactly those bytes. The actual request repeats every check.

**`POST /v1/trust/entries`** (device credential): `{ "entries": [1 to 8] }` → `{ "list": … }`, or `409 list_moved` with the newest `list` in `details.list` when they do not follow the newest one: the app reads on and signs again. All or none are added. The signer has to be the calling device. `400 entry_refused` has the reason of §17.3 in `details.reason`. Allowed here: `host` (for a waiting reservation made by the calling device, or the existing computer that proved first trust), `right`, `remove`, `recovery`. Other hosts join via approval. A `device` comes only through an approval, `recover` and `close` through their own routes (`400 entry_not_here`). A host entry must match the registered account and public key, and the registered `server_id` when non-null. On a legacy computer without `server_id`, the first signed host entry sets it.

- `remove` of a device ends its credential, its sockets (`4004`) and its push address at once. `remove` of a host closes its sockets (`4003`).
- **The limit** counts installations when one is added. An app and **one** host whose `app` it is count as one. Each further host counts as one more, as does each host with no remaining app. Equivalently, count every host plus every app without a host. PC A and PC B with an app and zerohead each, plus a phone, count as 3. Connections never count. `403 plan_limit_exceeded` with `resource: "device"`, `limit` and `current`. The check uses the final count of the batch and allows a count that did not grow, even over the limit. A lost app's host still counts. On a full account send its signed `remove` or a `host` entry joining the replacement app to it (§18.5) in the same batch. `GET /v1/me` has `usage.devices`, `usage.trusted` and `plan.max_trusted` (3). `free` has `max_devices` 3. `max_computers` is no longer checked for an account with a list.
- A list takes **1,000 entries** including `start`. Only `remove`, `recover` and `close` may be at number 1000 or later. Other entries give `400 entry_refused` with `details.reason: "list_full"`. All checks apply at preflight and when written.
- **A new list is new.** `POST /v1/trust/start` and `POST /v1/trust/restart` refuse a `start` whose `at` is more than 7 days before the service's clock or a day after it: `400 entry_refused` with `details.reason: "clock"`. An app shows this date to a person who joins the list, and a thief who began it wrote it. For every other verifier `at` stays no rule (§17.2).

**`GET /v1/devices`** also takes a device credential and answers, for the list, `devices: [{ id, key_id, name, last_seen_at, from_before, may_approve, … }]`, including the legacy paired devices when the caller has an account device credential. **`PATCH /v1/devices/me`** (account device credential, `{ "name": "…" }` → `{ "device": … }`) and the names in the list are separate things: a name in the list is what was approved. **`DELETE /v1/devices/me`** signs the last approver out of the service without an entry (`409 entry_needed` for other listed devices). This revokes its credential and drops its push address, but the signed entry remains in the list.

The app then wipes its own keys. Signing out alone does not withdraw a key's rights at a computer. Only `remove` or `recover` does that.

### 18.5 Being let in

**`POST /v1/computers`** also takes a device credential. For an account with a list, include `server_id` (visible ASCII, 1–128 bytes). The response is §4.3 with `computer.server_id`, `computer.attached_device_id` and `computer.state` (`waiting`, `active` or `rejoin`). A new computer waits: it opens no relay socket (`403 approval_needed`) until a `host` entry names it, and goes after 24 hours. At most 5 wait per requester and 20 across all sessions of the account (`409 too_many_waiting_computers`). Each device has its own five outside the 20. Session reservations and their requests end as in §18.1. A reserved computer's credential can read the list, ask for host approval or discard the reservation, but cannot use the relay, push, hooks or app sign-in until approved. Computers left by a restart have `state: "rejoin"` and do not expire. Lists of reachable computers omit both states.

Registration and trust routes count each request once against each applicable limit (`429 rate_limited`). Each credential, session or ticket has 240 a minute; callers without one share 240 per network. A listed device or computer spends only its own allowance. Its reservations and tickets share a further 240 per minute for that requester, including tickets requested through a waiting computer. Only sessions and the reservations and tickets made through them share the account's 600 a minute. This keeps recovery and removal available from another device.

**`GET /v1/computers?waiting=1`** (device that may approve) → `200 { "computers": [ … ] }`, both `waiting` and `rejoin`. **`DELETE /v1/computers/:id`** (device that may approve) → `200 { "unlinked": true, "computer_id": "…" }` discards either, including its hook addresses. `404 computer_not_found` for any other target. A computer in either state can also give up its own place, with **`DELETE /v1/computers/me`** and its own credential: one that signs in again after a restart gets a new place, and the old one is in no list. A listed computer cannot (`409 approval_needed`), because only a signed entry removes it.

**`POST /v1/computers/me/app`** (active listed computer credential) `{ "app": "<key ID>" }` → `204` with no body. The computer vouches for the app beside it for 10 minutes. Only the newest grant counts. The `host` entry that joins the app to an already listed computer (§17.3) consumes the matching grant; preflight checks without consuming it. Missing, expired, or different grant: `400 entry_refused` with `details.reason: "computer_did_not_agree"`. A waiting, rejoining or unlisted computer gets `403 approval_needed`.

Only a change to a different, nonempty `app` requires this grant. A signed `host` entry that only changes the name or platform (§17.3) needs no grant and spends none. The stored computer name follows the signed entry.

| Route | Who | What |
|---|---|---|
| `POST /v1/approvals` `{ commitment, kind: "device" \| "host", name, platform }` | Session, device or computer credential | `201 { "approval": { "id", "expires_at" }, "ticket" }` |
| `GET /v1/approvals/mine` | Ticket | `{ "approval": { "id", "state", "kind", "expires_at", … } }`. After `open` it includes `random`, `list_id`, `head`, `approver` (key ID) and `approver_name`. When approved it includes `device` (a device record or null), `computer_id` (or null) and `list`; N then reads and verifies the chain with §18.2 |
| `POST /v1/approvals/mine/reveal` `{ offer, random, credential_hash }` | Ticket | Checked against the commitment. `credential_hash` only with a device |
| `POST /v1/approvals/mine/confirm` | Ticket | N's **They match** |
| `DELETE /v1/approvals/mine` | Ticket | N gives up |
| `GET /v1/approvals` | Device that may approve | `{ "approval": null }`, or `{ "approval": { "id", "kind", "name", "platform", "state", "expires_at", "commitment", … } }`. After opening it includes `list_id`, `head`, `approver`, `approver_name`, `approver_random`; after reveal it also includes `offer` and N's `random` |
| `POST /v1/approvals/:id/open` `{ random, list_id, head }` | Device that may approve | T begins. `409 approval_taken` when another one did |
| `POST /v1/approvals/:id/approve` `{ entries }` | The device that opened it | `device` and `host` entries, all or none, with the rules of §18.4 → `{ "list": … }`. A replacement batch may also include signed `remove` entries for hosts attached to the device named by `replaces`, up to eight entries total. `409 not_confirmed` before N's press |
| `POST /v1/approvals/:id/refuse` | Device that may approve | **This was not me**. Ends the session that asked, and every device code of the account that was approved and not exchanged yet |

States, in order: `waiting`, `opened`, `revealed`, `confirmed`, `approved`, and at any point before approval `refused`, `cancelled` or `expired`. A request lives 10 minutes. An approval committed in time stays `approved` on `/mine` for the rest of the hour from creation, even if the next poll comes after expiry. An account has one request at a time (`409 approval_waiting` with `details.expires_at`). The same session, device or computer replaces its own, and a device or computer may replace one made by a session. `refuse` also ends the asking session. Limit: 5 per hour for each requester; all sessions of an account together get 20 per hour excluding explicit owner refusals and 60 including them (`429 rate_limited`). Device and computer requests spend neither session limit. Whoever waits for the other side asks again every 2 seconds. Each `random` is exactly 32 bytes and an offer is at most 2048 bytes. Commitment, both random values, list ID, head and approver are immutable once set.

Use `Authorization: Bearer <ticket>` on `/mine`. The other ticket routes and `open`/`refuse` return the same `approval` envelope as their respective reads. Unknown tickets answer `401`, other accounts' request IDs `404 approval_not_found`, out-of-order transitions `409 approval_state`, and ticket writes after expiry `409 approval_expired`. A mismatched reveal answers `400 commitment_mismatch` and ends that request. A `device` request offers a new app and optionally its host; a `host` request offers a host and optionally an existing app. For a host request with an existing app, N authenticates with that app's credential and supplies no `credential_hash`. Only a new device supplies `credential_hash`. A computer credential may ask only to add that computer. The entries must match the offer, including names, platform and keys (`400 entry_refused`, `details.reason: "offer_mismatch"`); for `host`, the epoch may be corrected as in §17.5. If the head moved within the same list, the opener may read on and sign against the newest head if still allowed. A restart invalidates all outstanding approvals.

### 18.6 Getting back in

- **`POST /v1/me/code`** (session with a confirmed address) `{ "purpose": "restart" | "delete" }` → `{ "sent": true }`, sends 8 digits by email under the limits of §15. The code is good for 10 minutes and 5 tries, for that purpose alone. Codes never sign anyone in.
- **`POST /v1/trust/recover`** (session with a confirmed address) `{ "entries": [recover, then up to seven host or remove entries], "credential_hash" }` → `{ "device": …, "list": … }`, with the rules and errors of §18.4. The recovered device signs all following entries. Each host must be attached to that app and be either a waiting reservation of the recovering session or a listed computer that agreed (§18.5). On a full account, replacing an app alone may increase the count: include a `remove` of its old computer or the agreed `host` entry in the same batch. At the list length limit only `recover` and removals fit. 10 correctly signed attempts per session a day; an invalid signature never uses one.
- **`POST /v1/trust/restart`** (session with a confirmed address) `{ "code", "entry": <a new start>, "credential_hash" }` → `200 { "restart": { "at", … } | null }`. It happens at once when no device of the list was seen in the last 30 days, and otherwise after **7 days**. Until then **`DELETE /v1/trust/restart`** (a device that may approve, or the session that asked) stops it and returns `{ "cancelled": <bool> }`. A second pending request answers `409 restart_waiting`. When it happens the new list takes the place of the old one and old devices, including legacy devices, are signed out. Computers keep their credential and refuse the new list until a person at the computer accepts it. They then join with an approval of the kind `host`; a host in `rejoin` must request approval with its own computer credential. Read the new device record with `GET /v1/devices` using the new credential, matching the key ID from `start`.

Without a list `restart` answers `409 no_list`, except if the account has had a linked computer but no computer left that can prove first trust. In that case a confirmed session and restart code request the first list after **7 days**. Any confirmed session of the account may cancel that first start with `DELETE /v1/trust/restart`. A new password cancels any waiting restart, deletion and open approval (§15.3). The service keeps previous list IDs until account deletion and refuses an earlier `start` (`400 entry_refused`, `details.reason: "used_before"`). If a due restart no longer satisfies the admission rules, its wait is discarded without replacing the list or sending a further notice. Read the list ID to confirm the outcome. A processing error defers the wait by an hour.

### 18.7 Deleting the account

- **`DELETE /v1/me`** (device credential of one that may approve) `{ "session_token", "entry": <close> }` → `{ "deleted": true }`: at once. The session has to be of this account, from direct email sign-up, password sign-in or the Google exchange, and at most 10 minutes old (`403 fresh_session_needed`). A device-code session never qualifies, regardless of when it was issued. This applies to `trust/check` too.
- **`POST /v1/me/deletion`** (session with a confirmed address) `{ "code" }` → `{ "deletion": { "at", … } | null }`: for someone without a trusted device. After 7 days, in which **`DELETE /v1/me/deletion`** (any device of the list, or an account session) stops it and returns `{ "cancelled": <bool> }`. At once when the account has no list and no history of linked computers. A second pending request answers `409 deletion_waiting`.
- The calling device must have signed `close`. Check only the session supplied in the body, never a cookie. Every session ends with the account. Credential hashes and `close` stay for 400 days. To let computers verify the order, keep the signed chain (including device names) until all the computers in it acknowledge the end (§18.2), at most 400 days. A previously removed computer has only its own earlier prefix (§18.1), never the later chain.

### 18.8 Being told

The service tells an account's devices that something changed, never what: a new entry, a request, a restart or a deletion that waits. The app then asks.

- To a phone with an address of §8.3: `data: { "account": "1" }`, with high priority for a request.
- To a computer that opened its socket with `X-Zerohead-Account: 1`: a frame of the type `0x06` `ACCOUNT` with `conn_id` 1 and no payload. The computer reads the list and tells its own open apps (`account.changed`).
- An open app also asks `GET /v1/account/changes` (device credential) every 60 seconds: `{ "head", "approval": <id or null>, "restart": <bool>, "deletion": <bool> }`.
- By email, to a confirmed address, with fixed words and no name anyone typed: a device was added, a recovery code was used, a restart or a deletion was asked for.

---

## 11. Revisions

- **Revision 1:** the protocol as of §1–§9: accounts, device-code linking, devices registered from an account session, access passes, the relay, end-to-end encryption, Web Push.
- **Revision 2:** pairing by code (§10). Only additions: the Device Credential, the routes of §10, a `computer_id` field on device records (always `null` for a device an account session registered), the codes `invalid_pairing_code`, `pairing_not_found`, `too_many_paired_devices` and `rate_limited`, and the device cookie. Nothing a revision-1 client sends or reads changes: it ignores `computer_id`, never meets a credential, and `GET /v1/devices` and plan counts are what they were for its devices. The service reports no revision number; a client finds out by calling the route (a service without it answers `404`). The computer's `API_LEVEL` 5 (the server's own, not this protocol's) is what tells an app that the computer can show a code.
- **Revision 3:** hook deliveries (§12). Only additions: the routes of §12.1 and §12.2, the codes `hook_not_found`, `payload_too_large` and `queue_full`, the `X-Zerohead-Hooks` header and the frame types `HOOK` and `HOOK_ACK`, which only a computer that sent that header ever sees. A revision 1 or 2 computer sends no such header and sees nothing new.
- **Revision 4:** email about zerohead (§13). Only additions: the optional `marketing_opt_in` on the sign-up, the routes of §13.2–§13.4, and the codes `not_pending` and `invalid_signature`. A client of an earlier revision sends no such field and calls no such route, and its accounts are `off`. The computer's `API_LEVEL` 15 (the server's own) tells an app that the computer passes the field on.
- **Revision 5:** signing in to an app (§14). Only additions: the routes of §14 and the `kind` field in a sealed delivery's header, which is left out for a webhook. Only a computer that called §14.2 is ever sent a delivery with a `kind`. The computer's `API_LEVEL` 76 (the server's own) tells an app that the computer can sign in to apps.
- **Revision 6:** codes by email (§15) and signing in with Google (§16). Only additions: the routes of §15 and §16, `user.email_confirmed` in `GET /v1/me`, and the codes `invalid_code`, `invalid_email`, `password_too_short`, `password_too_long`, `email_unavailable` and `email_failed`. A client finds out by calling the route (a service without it answers `404`).
- **Revision 7:** the trust list (§17) and accounts with one (§18). Password reset changed for **all accounts** (§15.3): `/v1/password/code` returns `sent` and `request` instead of `accepted`, and optionally takes an account session or device credential. `/v1/password/reset` requires that `request` and returns `cleared` counts. See §3.1 for sign-in limits. Accounts without a list keep the earlier linking and pairing flows. Once a computer has a list it accepts only the devices in it and those it knew before. New: the routes of §18, `usage.trusted` and `plan.max_trusted`, the frame `ACCOUNT` for a computer that asks for it, the close reasons `trust_behind` and `device_not_approved`, and the error codes named in §18.

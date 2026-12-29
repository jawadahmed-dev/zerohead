# zerohead Connect (`connect/`)

The hosted **zerohead Connect** service: accounts (Better Auth on Cloudflare D1), offline-verifiable ES256 access passes (JWKS), an end-to-end encrypted WebSocket relay (Cloudflare Durable Objects with WebSocket hibernation), and an RFC 8291/8292 Web Push relay.

See [PROTOCOL.md](./PROTOCOL.md) for the full wire specification (HTTP routes, RFC 8628 device-code flow, WebSocket binary framing, access-pass verification, HPKE E2EE, Web Push, and pairing by code).

---

## Requirements

- Node.js 22+ (tested on Node 24)
- `pnpm` 10+

---

## Local Development

1. **Install dependencies:**
   ```bash
   cd connect
   pnpm install
   ```

2. **Generate local secrets (`.dev.vars`, git-ignored):**
   ```bash
   pnpm run generate:dev-vars
   ```
   Or copy `.dev.vars.example` to `.dev.vars` and fill in your own local values. Never commit `.dev.vars`.

3. **Apply D1 migrations locally:**
   ```bash
   pnpm run db:migrate:local
   ```

4. **Build the hosted web app** (the Worker serves it from `../web/dist-hosted`, and `wrangler dev` refuses to start without that folder):
   ```bash
   pnpm --dir ../web install --frozen-lockfile
   pnpm --dir ../web build:hosted
   ```

5. **Start the local Worker + D1 + Durable Objects server:**
   ```bash
   pnpm run dev
   ```
   The service listens on `http://127.0.0.1:8787`. Open it for the app, or visit `/health`, `/.well-known/jwks.json`, `/v1/push/vapid-public-key`, or `/device`.

---

## Hook deliveries (Composio triggers)

A linked computer that turns Composio triggers on asks for a hook address (`POST /v1/computers/me/hook`) and gives it to Composio as its webhook address: `/hooks/<computer id>/<random token>`. The Worker takes a `POST` there only on the live token, reads at most 1,000,000 bytes, and at once seals the raw body, the three signature headers (`webhook-id`, `webhook-timestamp`, `webhook-signature`) and the time it received them to the computer's public key (HPKE base mode, the keys the relay already uses). Only the ciphertext is stored, in the computer's Durable Object: at most 1,000 deliveries for 72 hours (`HOOK_QUEUE_MAX`, `HOOK_QUEUE_TTL_MS`); a full queue answers `429`. The computer receives them as `HOOK` frames when its socket says `X-Zerohead-Hooks: 1` and removes each with `HOOK_ACK`. The service has no signing secret, so it can neither read nor forge an event; it sees that events arrive, their size and when. `DELETE /v1/computers/me/hook` and unlinking the computer drop the address and the queue. The wire contract is `PROTOCOL.md` §12; D1 migration `0005_hooks.sql`; tests in `test/hooks.test.ts`.

## Signing in to an app

A computer signs in to Linear, ClickUp, Notion and Granola itself (`plan/52`). The service has two small parts in it (PROTOCOL.md §14): it publishes who zerohead is (`src/app-sign-in/client.ts`, at a final address), and it takes the browser back when it is not on the computer (`src/app-sign-in/db.ts`, `src/pages/app-sign-in.ts`), sealing the answer to the computer as a hook delivery. The Cron Trigger removes sign-ins nobody finished. It never has a token and cannot use the answer. D1 migration `0008_app_sign_ins.sql`; tests in `test/app-sign-in.test.ts`.

## Signing in with Google

`src/account/google.ts`, PROTOCOL.md §16. Tests: `test/google.test.ts`, with a stand-in for Google. It is off until the client is set, and `/device` then shows no button.

**Turning it on (the owner, once):**

1. At [console.cloud.google.com](https://console.cloud.google.com), choose a project (the one of Firebase will do) and fill in **Google Auth Platform**: the app's name, a support email, `https://zerohead.app`, `https://zerohead.app/privacy` and the domain `zerohead.app`. Choose **External**.
2. Under **Clients**, create one of the type **Web application** with the redirect address `https://connect.zerohead.app/api/auth/callback/google`.
3. Upload both values. The button is there at once:
   ```bash
   pnpm --dir connect exec wrangler secret put GOOGLE_CLIENT_ID
   pnpm --dir connect exec wrangler secret put GOOGLE_CLIENT_SECRET
   ```
4. Publish the app (**Audience**, **Publish app**), or only the test users named there can sign in.

## Email about zerohead

An account can ask for news about zerohead by email, and nobody else is ever emailed (`plan/18`, PROTOCOL.md §13). The pieces here:

- `migrations/0006_marketing.sql`: the choice of each account (`off`, `pending`, `on`, with its date; no row is `off`), the confirmation links (hashes only), the outbox, the webhook messages already seen, and a trigger that queues a deleted account's address.
- `src/marketing/record.ts`: the choice, the links and the limits. `src/marketing/resend.ts`: the settings, the confirmation email, the outbox and the webhook's check. `src/app.ts`: the routes, and the sign-up's `marketing_opt_in`. `src/index.ts`: `scheduled`, which the Cron Trigger in `wrangler.jsonc` runs every 5 minutes.
- **Double opt-in.** A ticked box is `pending` and sends one email with a link (`/confirm-email#t=…`, a screen of the hosted app). Only the button on that screen makes the choice `on` and adds the contact at Resend. Opting out is immediate and is tried again until Resend takes it.
- **Dormant without its settings.** With any of the four missing, choices are stored, nothing is sent, and `/webhooks/resend` answers `404`. Merging and deploying this changes nothing a person can see beyond the box.
- **Codes for an account** (PROTOCOL.md §15, `src/account/codes.ts`) need only `RESEND_API_KEY` and `RESEND_FROM`. Tests: `test/account-codes.test.ts`.
- **Settings for news** (all four): `RESEND_API_KEY`, `RESEND_WEBHOOK_SECRET`, `RESEND_FROM`, `RESEND_SEGMENT_ID`. `RESEND_API_URL` is only for a local run against a stand-in and takes a loopback `http` address; any other value is ignored.
- Tests: `test/marketing.test.ts` (the choice, dormant) and `test/marketing-resend.test.ts` (the email, the link, the limits, the outbox, the webhook), with a stand-in for Resend given as `fetch` and settings made up when they run. Nothing contacts Resend.

### Turning it on (the owner, once)

1. **In Resend, verify the domain** the email is sent from (Domains → Add domain), and add the DNS records it shows.
2. **Create an API key** with **Full access**. A key with sending access only cannot create or delete contacts.
3. **Create a segment** for the news (Audience → Segments) and copy its id.
4. **Add a webhook** to `https://connect.zerohead.app/webhooks/resend` for the events `contact.updated`, `contact.deleted` and `contact.topics.updated`, and copy its signing secret.
5. **Set the four settings as Worker secrets** (secrets are kept across deploys; a plain variable set in the dashboard is dropped by the next one):
   ```sh
   pnpm --dir connect exec wrangler secret put RESEND_API_KEY
   pnpm --dir connect exec wrangler secret put RESEND_WEBHOOK_SECRET
   pnpm --dir connect exec wrangler secret put RESEND_FROM        # for example: zerohead <news@zerohead.app>
   pnpm --dir connect exec wrangler secret put RESEND_SEGMENT_ID
   ```
6. **Try it with your own account:** tick the box in Settings, press the link in the email, and see the contact in the segment. Then untick it and see the contact go.
7. **Every broadcast** is sent to that segment and carries Resend's unsubscribe link, so an unsubscribe comes back through the webhook and unticks the box.

## Public account routes

`PUBLIC_AUTH` in `src/app.ts` checks the exact HTTP method and path before dispatch. Everything else under `/api/auth/` is `404`, including `verify-password`, `list-sessions`, the library's `GET /device` and its OTP and social sign-in routes. `test/auth-boundary.test.ts` enumerates the library's endpoints, including the plugins used only internally, and checks the negative cases. When adding a route, change the independent list in that test and both tables here.

| Method and path | Caller |
|---|---|
| `GET /api/auth/get-session` | Hosted web app, `/device` page and browser interop |
| `POST /api/auth/sign-up/email` | Hosted web app, computer (`crates/link`) and interop |
| `POST /api/auth/sign-in/email` | Hosted web app, phone, computer, `/device` page and interop |
| `POST /api/auth/sign-out` | Hosted web app, phone and computer |
| `POST /api/auth/change-password` | Signed-in account settings (protocol §15.3) |
| `POST /api/auth/device/code` | Computer requesting a browser sign-in |
| `POST /api/auth/device/token` | Computer polling for the result |
| `POST /api/auth/device/verify` | `/device` page and interop; Connect's read-only inspection |
| `POST /api/auth/device/approve` | `/device` page and interop; Connect checks the session and origin before claiming the code |
| `POST /api/auth/device/deny` | `/device` page; same checks as approval |
| `GET /api/auth/callback/google` | Browser returning from Google; Connect finishes the flow of §16 |

The device library uses the session supplied by its caller. It has no separate sign-in route. The internal `GET /device`, Google start and email confirmation calls use a new request made inside the Worker. They are not public handler fallbacks.

### Which operation wins when a password is reset

Migration 0009 increments `user.password_version` when a password is inserted or changed. A reset also advances `reset_clock` and writes that number to the account's `last_reset` in the same D1 batch. This ordering works when requests happen in the same millisecond. Tests below use the local Workers runtime. `boundary` means `test/auth-boundary.test.ts`, `password` means `test/password-safety.test.ts` and `Google` means `test/google.test.ts`.

| Operation | What it checks first | If a reset commits in between | Regression test |
|---|---|---|---|
| Email sign-up | Better Auth creates a new user and its first credential. `one_password` prevents a second credential. | Only password version 1 and no reset can finish this session. Otherwise it is discarded. | boundary: `sign-up cannot finish` |
| Email sign-in | Reserve an attempt and read the account ID and password version before password verification. | Session admission checks both again and removes the stale session. A late network record also needs that version. | boundary: `rejects an email sign-in`; password: `rejects an in-flight sign-in` |
| Device-code approval and exchange | A same-origin approval needs a session; a poll snapshots the claimed account, its version and `sessions_ended`. An unclaimed code stays pending. | Reset and a password change delete the claimed codes. A removal, a recovery, a restart and **This was not me** delete them too and raise `user.sessions_ended`. A late exchange loses its new session and returns `invalid_grant`. A device-code session never counts as fresh. | boundary: `rejects a claimed device code`, `a code approved before a password change`, `a code that is exchanged while a device is removed`, `"This was not me"`, `a poll that first sees`; password: `rejects a device grant` |
| Google start and callback | Before the account is known, put the current reset sequence in the stored callback URL. Better Auth verifies Google's answer and the sign-in state. | A later reset of this account invalidates the callback. The browser receives neither a new session nor an app code. A different account's reset has no effect. | Google: `rejects a Google return or exchange` |
| Google app exchange | Consume the short-lived code, check its verifier and use the account and password version saved with the code. | A late session must still match the saved account and version, otherwise `invalid_code`. | Google: `rejects a Google return or exchange` |
| Change password | Check the session, reserve an attempt, read the version and verify the current password. | The guarded batch needs the original session and version for both the write and optional revocation. The write also ends approved device codes. A replacement session must match the version **after** that write. | boundary: `password changes lose`, `rejects a replacement session`, `rotates a session` |
| Reset password | Look up the random request, reserve one of five tries and check the email code. | An earlier reset loses its request. Password, confirmation, clearing and ending sessions commit together. A lost result gives `reset_incomplete`. Reset creates no session. | password: `an earlier reset`, `does not report invalid_code`, `reports an incomplete reset` |
| Confirm address | The account session and its confirmation code. Automatic sign-in is off. | Reset invalidates the session and confirmation code and already confirms the address. A confirmation that passed its checks can only confirm the same address, never set a password or make a session. | boundary: `an address confirmation issued before reset` |
| Session lookup, refresh and sign-out | An existing session row. | These update or delete existing rows only. They cannot re-create a session removed by reset. | `test/account-codes.test.ts`: `is set with eight digits`; boundary: `rotates a session` |

## Trust lists

**Never deploy the Worker by hand without applying `migrations/0009_trust.sql` first.** Sign-up and sign-in depend on its columns and triggers. Accounts with a list use the signed entries and two-device approval in `PROTOCOL.md` §§17–18. Keep `BETTER_AUTH_URL` stable: a list is signed for that exact address, without the trailing slash. The free plan allows three installations. Accounts without a list still have a separate one-computer limit and can pair by code.

The account emails use the same `RESEND_API_KEY` and `RESEND_FROM` as §15. A self-hosted service without mail can set `ALLOW_UNCONFIRMED_EMAIL=1` for first trust. This does not enable email recovery, or work on `zerohead.app` or its subdomains. Keep the five-minute Cron Trigger enabled: it applies pending restarts and deletions, retries disconnects and expires reservations, requests, codes and old credential hashes. Tests: `pnpm --dir connect exec vitest run test/trust.test.ts test/trust-account.test.ts`.

The Worker counts wrong passwords in D1 independently of `NODE_ENV` (limits in `PROTOCOL.md` §3.1). Use the platform's `CF-Connecting-IP`. The 10 most recent networks used to sign in or reset the password are keyed hashes, kept for 90 days. Reset forgets earlier networks and remembers the network that completed it. Known networks still have a limit per email and network pair. Password reset emails have separate allowances for known networks, unknown networks and requests with a matching account session or device credential. Keep the reset `request` alongside the email address until the owner enters the digits. A successful reset reports how many provisional computers and devices it cleared (§15.3). The password write uses Better Auth's configured password hasher and its `credential` account schema; check both when updating Better Auth. Tests: `test/password-safety.test.ts`.

A direct sign-in is required to close the account immediately. A new password cancels waiting restarts, deletions, approvals and session reservations. On an older account, check the linked computers before first trust. After migration, fix forward: earlier Workers do not enforce the waiting and rejoining states.

An app and one host share one installation; each extra host counts separately. A lost app's computer still counts. Before joining an already listed host, have that computer call `POST /v1/computers/me/app` with the app's key ID (§18.5). Renaming alone needs no grant. The list stops accepting ordinary additions at 1,000 entries; removal, recovery and closing remain available. Regression tests: `pnpm --dir connect exec vitest run test/trust-lifecycle.test.ts`.

## Pairing by code

A linked computer shows a short code (Settings → Pair a device in the app it serves). A person types it at this service on another device and that device becomes a device of that computer, with no account and no sign-in (PROTOCOL.md §10, revision 2). The pieces here:

- `migrations/0003_pairing.sql`: `computer_id` and `credential_hash` on `devices` (a paired device is a device row that belongs to one computer), the `pairing_codes` table (codes stored only as keyed hashes) and `pairing_attempts` (failed tries per address and across the service). **Deploying this needs the migration applied to the production D1 database before the new Worker serves**: every `devices` query now selects `computer_id`, so the Worker without the migration would break the account flow too. The deploy workflow's token needs the D1 permission for that. This change deploys nothing.
- `migrations/0004_unlimited_plan.sql`: a plan `unlimited` with no practical limit on computers or account devices. Which account is on it is set by hand in the live database and never written in this repository:

  ```sh
  pnpm --dir connect exec wrangler d1 execute zerohead-connect --remote --command \
    "INSERT INTO account_plans (user_id, plan_id, updated_at) SELECT id, 'unlimited', unixepoch() * 1000 FROM user WHERE email = '<the account's email>' ON CONFLICT (user_id) DO UPDATE SET plan_id = 'unlimited', updated_at = excluded.updated_at"
  ```

  Setting `plan_id` back to `free` undoes it (computers and devices already linked stay).
- `src/db/pairing.ts`: making, using and checking codes, the device credential (`zhd_...`, stored only as a SHA-256 hash), and the limits. `src/app.ts`: the routes, and how a paired device is told from an account (the credential in `Authorization: Bearer`, or, in a browser, the `HttpOnly` cookie the redeem call sets).
- A device credential is for one device of one computer: its own access pass and relay socket, its own push subscription, and `DELETE /v1/devices/me`. Every account route answers it with `401`, and so does every computer route.
- Optional variables (defaults are right for production): `PAIRING_ATTEMPTS_PER_ADDRESS` (10 wrong tries per address in 10 minutes), `PAIRING_ATTEMPTS_GLOBAL` (3000 across the service), `PAIRED_DEVICES_PER_COMPUTER` (8). The tests lower the last two.
- The address limits use `CF-Connecting-IP`, which Cloudflare sets (an IPv6 client counts by its /64). Behind anything else every client counts as one address.
- Tests: `test/pairing.test.ts` (the flow, a wrong, used, expired and malformed code answered the same way, the limits, a device that cannot see an account or another computer, a removed device kept out), `test/device/pairing.test.ts`, and the pairing stage of the end-to-end run (below).

---

## The hosted web app

The Worker serves the hosted build of `web/` (`pnpm --dir web build:hosted` → `web/dist-hosted`) from its own address, with `assets` in `wrangler.jsonc` and `src/hosted-app.ts`. The Worker runs first for every request, so the service's own routes (`/v1/*`, `/api/auth/*`, the relay socket, `/device`, `/health`, `/.well-known/*`) can never be shadowed by a file or by the app's page; an unknown address under `/v1/`, `/api/` or `/.well-known/` is the service's JSON `404`. Every response that carries the app has a strict Content-Security-Policy (nothing but the service's own address, no inline script or style, no `eval`, no framing), `nosniff`, `Referrer-Policy: no-referrer` and `X-Frame-Options: DENY`; the page, the manifest and the service worker are `no-store`, and files with a hash in their name are cached for a year. The exact policy and the reasons are in `plan/05` §9 ("The hosted app"). The page for approving a computer's code (`/device`) is on the same address and has its own policy, with hashes of its script and style computed from the same constants the page is built from. For a request that comes from a browser, the session token is taken out of the answers that carry it (sign-up, sign-in, the session lookup), so a script cannot read a bearer credential. On `https` every response also carries `Strict-Transport-Security`. **Deploy it on one custom domain**: the platform's default host name (`*.workers.dev`) must not serve the app, because the service refuses browser sign-in from any origin other than its own `BETTER_AUTH_URL`; disable the default host name in the Worker's settings. The tests (`test/hosted-app.test.ts`, `test/device-page.test.ts`) serve a small fixture (`test/app-fixture/`), so they do not need the web build.

---

## Running Tests and Checks

The service's tests run locally inside the Cloudflare Workers runtime (`workerd` via `@cloudflare/vitest-plugin`), and the device library's tests (`test/device/`) run in Node. Nothing leaves the machine; ephemeral keys are generated at test startup and push delivery uses an injectable `fetch`.

```bash
cd connect
pnpm run typecheck
pnpm test
```

### Regenerating HPKE Test Vectors

Committed vectors live in `protocol/vectors/`:
- `protocol/vectors/key-generation.json`
- `protocol/vectors/session-roundtrip.json`
- `protocol/vectors/device-session.json`, produced by the device library with a recorded ephemeral seed, so the library reproduces it byte for byte and the Rust client checks it

To regenerate them (not normally needed unless changing the E2EE spec):
```bash
pnpm run generate:vectors          # the first two
pnpm run generate:device-vector    # the third
```

---

## End-to-end check

```bash
pnpm --dir connect interop
```

One command, on this machine only, not part of CI. It needs the Rust toolchain (it builds `crates/link` and `zerohead`) and takes about four minutes, one of which is spent waiting for a 60-second pass to expire.

It runs the three real parts against each other over loopback:

- **the service**: this Worker in the local Workers runtime (`wrangler dev`), with a fresh database (migrations applied), fresh relay state and fresh keys, all in a temporary folder;
- **the computer**: the Rust client `zerohead-link`, as the example program `crates/link/examples/interop_computer.rs`, linked through the real device-code flow;
- **the device**: the library in [`device/`](./device/README.md);
- **zerohead itself**: the `zerohead` binary (`serve`, `connect`, `disconnect`), in the last stage.
- **a browser** (the browser stage, below): Playwright's Chromium drives the hosted web app, served by this Worker, against the real `zerohead serve`.

Both clients reach the service through a recording proxy (`scripts/interop-proxy.ts`). The proxy sees every HTTP body and every WebSocket frame that enters or leaves the service, tells the computer's requests from the run's own, and can alter a frame in transit the way a hostile relay could. A small local listener stands in for the browser push service.

### What it checks

| Check | How |
|---|---|
| Sign-up, linking, registering | An account is made through the real sign-up route; the Rust client links itself with a device code the run approves; the device library registers a device and lists the computer as online. |
| Where a request comes from | A sign-up with no `Origin` or a foreign one is refused, and so is a `/v1` request with a foreign `Origin` (PROTOCOL.md §3.1). The Rust client's requests reach the service with no `Origin`, no Fetch Metadata and no cookie, and work. |
| A session works | The device sends a request and gets the computer's answer, receives a message the computer sends on its own, and a message of the largest allowed size (1,048,552 bytes) crosses in both directions. |
| The relay only handles ciphertext | No frame and no HTTP body that passed through the service contains the text of any request, answer, notice or push. The proxy first shows it is on the wire: each device frame reaches the computer byte for byte, and a value that is sent in the clear is found by the same search. |
| Tampering | One bit flipped in a device frame, in a computer frame, and in the handshake. The receiving end rejects it and the session closes with `4400`. |
| Replay | The recorded first handshake message, sent again while its pass is still valid, is refused with `4401`. |
| Access passes | A pass that was already used, one issued for another computer (by the real service to a second account, and one differing only in the computer id), one with a forged signature, one with an unknown key id, and an expired one are each refused with `4401`, and the computer makes no request to the service while refusing them. The one exception is the unknown key id, where PROTOCOL.md §5.2 rule 5 allows the computer to re-read the public key list once; a second unknown key id causes no request. |
| Removed device | Its open session closes with `4004`; it gets no pass (`404 device_not_found`) and the relay refuses its socket (`403 device_not_registered`) even with a pass obtained earlier; its push subscription is gone. |
| Free plan | A second computer (asked directly, and by a second Rust client) and a second device are refused with `plan_limit_exceeded`. |
| Replacement | A second relay connection for the same computer closes the first with `4001`; the replaced client stops and does not connect again; the device's session closes with `4005`; the new connection serves devices. |
| Offline and unlinked | A device connecting to a computer that is not connected gets `4002`. Unlinking the computer closes the device's session and the computer's connection with `4003`, and the client stops for good. |
| Pacing against the relay | The computer sends three windows of data at its full budget (1,500 messages) while the proxy holds its frames back by up to 5 seconds: one window's frames held 5 seconds and the next window's let straight through (the worst case for that spread), then a bunch every 5 seconds. The relay keeps the computer connected, every message arrives, and the relay receives at most 590 frames in any 10 seconds (PROTOCOL.md §6.5 closes a computer past 600). |
| Push | The computer encrypts a notification for the device's push subscription and asks the service to deliver it. The stand-in receives it with a VAPID signature that verifies against the service's published key, and it decrypts with the subscription's keys. The service only ever held the ciphertext and the endpoint URL. |
| The real zerohead server | `zerohead serve` with a fresh data directory starts unlinked (that it contacts no service holds by construction: it starts a link only from its link file). `zerohead connect` refuses a plain `http` address, then links the running server through the device-code flow (and says so instead of linking twice). The device library calls zerohead's API through the relay (`companies.list`, `companies.create`, `events.subscribe`, `projects.create`, `connect.status`, `devices.list`) and receives its events; none of that text reaches the service. `push.test` arrives at the stand-in push service through the service, and decrypts. `zerohead connect refuse` closes the device's session with `4401` and turns its next one away until `zerohead connect allow`. After `zerohead disconnect` the session closes with `4003`, the server does not connect again, and the service no longer lists the computer or issues passes for it. The server stops cleanly. |
| Cleanup | Every process the run started has exited and nothing answers on the service's port. This also happens when a check fails. |

### The browser stage

`scripts/interop-browser.ts` runs after the stages above, once everything has stopped, with its own service, proxy, computer and browser. The run builds the hosted app (`pnpm --dir web build:hosted`) before its first stage, because the service will not start without it; this stage starts the Worker serving it, links a fresh `zerohead serve`, and drives the app in Chromium (the new headless mode of the full browser, which is what lets a notification permission be granted) at 360×740 and 1280×800: a pass for each size, each with its own account.

| Check | How |
|---|---|
| The app and its headers | The page, a deep link and the service's own pages (`/device`, `/health`) are served as they should be; every response that carries the app has the policy, `nosniff`, no referrer, no framing, and the page is `no-store`. |
| Account, device, computer | An account is created in the app; this browser is registered once (its key is checked to be non-extractable and no session is in `localStorage`, `sessionStorage` or a script-readable cookie); `zerohead connect` links the computer, and the app opens it without a tap. |
| Through the channel | A company is created and shown; a task created by another client on `/ws` appears live. Their text never appears in any frame or body the service handled. |
| A message larger than one frame | A 1.3 MB comment leaves the app in two channel messages and comes back, in the answer and in the event, in two each; the page shows all of it, and the text is not in anything the service handled. |
| The service's own approval page | The computer's code is approved on `/device` in the browser (signed in already in the phone pass; signing in through the page's own form in the desktop pass), with its policy (hashes of its script and style) and no framing, and no violation. |
| The session token | A script on the page can read the session lookup, and it carries no token; the cookie still works. `/health/` and `/device/` with a trailing slash are the service's. |
| A busy run | The fake agent prints 1,300 lines at 100 a second. The run is opened in the app while it prints (**Stop** is on its page), and its raw log is opened by the link on the page: the session is not closed and not made again, the raw log ends up holding every line with none missing inside them, ending at the last line, the page shows the end within two seconds of the computer's own client, and the computer sent the events in batches (far fewer relay frames than events; the stage prints both numbers). No violation. |
| A pass the computer will not take | The access-pass answer of the open connection is played back for the next attempt (the computer has used that pass, so it closes with `4401 unauthorized`, not `device_refused`): the app asks for a fresh pass and gets in, with exactly two attempts and no problem screen. No check of the service, the computer or the library is weakened. |
| Remote access | Linked, online, with this device listed and marked. |
| Notifications | Turned on (the service's key, the endpoint at the service, the keys at the computer); a test arrives at the stand-in push service through the service, is decrypted with the subscription's keys, and is shown by the app's service worker. A tap's message opens the right screen, and so does a cold start at that path. Turned off removes both. Headless Chromium cannot subscribe (that needs Google's push service), so the page gets a `PushManager` that hands out a subscription whose endpoint is the stand-in on loopback; everything after that is the real code. |
| States | The computer stopped: the app says it is offline and retries slowly (at most 4 attempts in 12 s) and comes back by itself. The device refused on the computer: the app says so, makes at most one more attempt in 10 s, and returns once allowed and the owner presses Try again. A fourth device on the free plan: the limit is explained; removing the other device shows "removed from your account" on the first browser and lets it register again. |
| Sign out | The account session ends at the service; the device and its key stay. |
| Menus and dialogs | A company is created through the app's menu and dialog (the part of the app that adds a `<style>` element, which the policy allows only with the page's nonce). Every other screen is visited too (a rendered Markdown memory page, the sheets for a new agent and a new project, runs, activity, spending), with the policy still unviolated. |
| Revoking itself | Revoking this device from its own Settings ends the session with the refused screen (never the pairing page); the computer's `connect allow` and Try again bring it back. |
| Forget this device | Signing in again reuses the device (no second registration); forgetting it removes the registration and the key; registering again makes a new key that matches the registration, and a reload still finds it (no plan limit against the browser's own orphan). |
| Layout | Every screen only the hosted app has has nothing wider than the screen, fields at 16 px and, on a phone, buttons, tabs and fields at least 44 px tall. |
| Connectors | The connectors screens and their sheet for adding one run under the policy too. |
| Throughout | Violations are collected in the test process (they survive page loads, on every page, `/device` included); no console error or warning in any page or in the service worker, no Content-Security-Policy violation, no request to any address but the service's, every app response with the policy and headers, and the right cache header. |

Screenshots of every screen and state are written to `connect/interop-screenshots/` (git-ignored) and, if `ZEROHEAD_E2E_SCREENSHOT_COPY_DIR` is set, to that folder too. `ZEROHEAD_INTEROP_PASS=phone` (or `desktop`) runs one size; run the stage alone with `node node_modules/tsx/dist/cli.mjs scripts/interop-browser.ts` from `connect/`.

### The pairing stage

`scripts/interop-pairing.ts` runs after the browser stage (or alone: `pnpm --dir connect exec tsx scripts/interop-pairing.ts` from the repository root, or `node node_modules/tsx/dist/cli.mjs scripts/interop-pairing.ts` from `connect/`), with its own service, computer and two browsers. It builds both apps (`pnpm --dir web build` and `build:hosted`), starts a `zerohead serve` that is not linked and is offered the local service as its Connect service (`ZEROHEAD_CONNECT_URL`), and walks the flow at 360×740 and 1280×800:

| Check | How |
|---|---|
| Pair a device, on the computer | The owner's browser, a paired device of the local app, opens Settings → Pair a device, creates an account there, and a code appears. The password reached the service once, from the server, with no `Origin` header (PROTOCOL.md §3.1); it is not on the page, in the page's storage, in the link file, in the server's log or in `connect status`. |
| The other device | A second browser with nothing of the owner's opens the service: "Enter your pairing code" is first, sign-in below it. It types the code (lower case, no hyphen) and a name and is in the computer's app, with no call to an account route, the credential in an `HttpOnly`, `SameSite=Strict` cookie the page cannot read and not in any body. |
| The loop | The computer's screen says "Paired: Chrome on Mac", then "connected now", and lists the device in Remote access, with the code gone from the screen. |
| Coming back | The device reloads and opens with no code; its Settings say it was paired with a code and offer no account actions. No console problem and no Content-Security-Policy violation. |
| Refused, allowed, removed | Refused on the computer, the device is turned away, and still is after a reload; allowed, it is in again. Removed on the computer, the service deletes it and the device has to pair again. |
| Guessing | A wrong code is told in words; ten wrong ones from one address and the next is held off with `429`. Each browser speaks for an address of its own (`CF-Connecting-IP`), so one browser's guesses do not hold up another. |

Screenshots go to `connect/interop-screenshots/` as `pair-code-<phone|desktop>-<screen>.png` (and to `ZEROHEAD_E2E_SCREENSHOT_COPY_DIR`).

### The email stage

`scripts/interop-email.ts` runs after the pairing stage (or alone: `pnpm --dir connect exec tsx scripts/interop-email.ts`), with its own service, computer and browsers, and a stand-in for Resend: a small listener on loopback that the service is pointed at with `RESEND_API_URL`, with a key, a webhook secret, a sender and a segment made up when the stage runs. The real Resend is never contacted. At 360×740 and 1280×800:

| Step | What is checked |
|---|---|
| The computer's sign-up | Settings → Pair a device has the box, unticked. A sign-up with it ticked links the computer, and the card then says where the choice is changed. |
| The email | Exactly one `POST /emails` reaches the stand-in, with the key, a `User-Agent` and an idempotency key, from the sender that was set, with a link to this service's `/confirm-email#t=…`. No contact is made. |
| The service's forms | Create account has the box, unticked. Settings → News by email shows the choice ticked with "Check your email to confirm." and **Send it again**, and a second email inside five minutes is refused in words and not sent. |
| The link | Opening it asks the service nothing and confirms nothing, and takes the token out of the address. Pressing **Yes, email me news** confirms; then `POST /contacts` arrives, unsubscribed `false`, in the segment. Opened again, the link changes nothing. |
| Opting out | Unticking in Settings sends `DELETE /contacts/<email>`. |
| The webhook | For a second account: a wrongly signed unsubscribe is `401` and changes nothing; a signed one (Svix's scheme, sent as a server sends it) turns the choice off and removes the contact, and the same message again does nothing. |

No console error and no Content-Security-Policy violation on the hosted screens. Screenshots go to `connect/interop-screenshots/` as `email-<screen>-<phone|desktop>-<dark|light>.png` (and to `ZEROHEAD_E2E_SCREENSHOT_COPY_DIR`).

### What it does not prove

Nothing is deployed. No Cloudflare account, no real email and no real push service are involved, and the run contacts nothing outside this machine. So it says nothing about the deployed platform: its WebSocket size limits, hibernation in production, real push services, or TLS. The device library runs in Node in the stages above, and in Chromium in the browser stage; no Safari, Firefox or phone is involved. The end-to-end encryption design itself has not had a security review (PROTOCOL.md §7).

### What the run changes

`PUSH_ALLOW_LOOPBACK=1` is set for this run only, so the stand-in push service can be an `http://127.0.0.1` address (PROTOCOL.md §8.1). Never set it on a deployed service.

The run does not read or write `connect/.dev.vars`: its keys are generated for the run and kept in the temporary folder, which is deleted at the end. Wrangler's own files for the run are kept there too.

## Deploying

**Live at `https://connect.zerohead.app`** since 2026-12-01: the Worker `zerohead-connect`, the D1 database
`zerohead-connect`, the Durable Object `ComputerRelay`, and its three keys (`BETTER_AUTH_SECRET`,
`ACCESS_PASS_PRIVATE_KEY_JWK`, `VAPID_PRIVATE_KEY_JWK`) as Cloudflare secrets, generated once and kept nowhere
else. `wrangler.jsonc` holds the production address, the database id and the custom domain; local development
and the tests override the address (`.dev.vars`, the test bindings). Sign-up is open to anyone.

**Later deploys are automatic:** `.github/workflows/deploy-connect.yml` runs on every push to `main` that changes
`connect/`, `web/`, `contract/` or `design/` (and by its button). It applies new migrations, then deploys. The repository's
`CLOUDFLARE_API_TOKEN` needs the permission **Account, D1, Edit** besides the template "Edit Cloudflare
Workers" (Cloudflare dashboard, My Profile, API Tokens, edit the token, add the permission).

**Notifications for the Android app** need one more secret, `FCM_SERVICE_ACCOUNT`: the JSON of a Google service
account of the Firebase project that the app is built with (`mobile/README.md`, PROTOCOL.md §8.3). Without it
the app says that it cannot get notifications yet, and browsers are not affected. Give it from the file, so that it is
in no command line: `pnpm --dir connect exec wrangler secret put FCM_SERVICE_ACCOUNT < service-account.json`. To
replace it, make a new key in the Firebase console, put it, and delete the old one there.

**To link a computer:** `zerohead connect --url https://connect.zerohead.app`, then approve the code at
`https://connect.zerohead.app/device`.

### Setting it up from nothing (done once)

The steps used for the first deploy, kept for a new account or a rebuild:

1. **Authenticate Wrangler:**
   ```bash
   pnpm exec wrangler login
   ```

2. **Create the production D1 database:**
   ```bash
   pnpm exec wrangler d1 create zerohead-connect
   ```
   Copy the returned `database_id` into `connect/wrangler.jsonc` under `d1_databases[0].database_id`.

3. **Apply D1 migrations remotely:**
   ```bash
   pnpm exec wrangler d1 migrations apply zerohead-connect --remote
   ```

4. **Pick your domain and configure `BETTER_AUTH_URL` and `VAPID_SUBJECT`:**
   - Update `vars.BETTER_AUTH_URL` in `wrangler.jsonc` to your production HTTPS origin (e.g., `https://connect.<your-domain>`), with no trailing slash.
   - Update `vars.VAPID_SUBJECT` to your contact URI (e.g., `mailto:ops@<your-domain>`).
   - Add a `routes` entry (custom domain) in `wrangler.jsonc` or bind the custom domain in the Cloudflare dashboard.

5. **Build the hosted web app** the Worker serves: `pnpm --dir ../web install --frozen-lockfile && pnpm --dir ../web build:hosted`.

6. **Generate and upload production secrets:**
   Generate strong production values locally (e.g. using `pnpm run generate:dev-vars` into a temporary file, or `openssl` / WebCrypto) and upload each secret via Wrangler (never commit them):
   ```bash
   pnpm exec wrangler secret put BETTER_AUTH_SECRET
   pnpm exec wrangler secret put ACCESS_PASS_PRIVATE_KEY_JWK
   pnpm exec wrangler secret put VAPID_PRIVATE_KEY_JWK
   ```
   - To rotate the access-pass signing key without invalidating existing passes, set `ACCESS_PASS_EXTRA_PUBLIC_JWKS` to a JSON array containing the previous public JWK(s) before rotating `ACCESS_PASS_PRIVATE_KEY_JWK`.

7. **Deploy the Worker:**
   ```bash
   pnpm exec wrangler deploy
   ```

8. **Verify post-deploy:**
   - `GET https://connect.<your-domain>/health` -> `{"ok":true,"service":"zerohead-connect"}`
   - `GET https://connect.<your-domain>/.well-known/jwks.json` -> verify public key only (no `"d"` field)
   - `GET https://connect.<your-domain>/v1/push/vapid-public-key` -> verify 87-char base64url VAPID public key

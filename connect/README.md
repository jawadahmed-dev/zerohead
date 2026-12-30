# zerohead Connect (`connect/`)

Accounts, signed device lists, access passes, an encrypted relay and Android notifications. The service runs on Cloudflare Workers with Better Auth, D1 and a Durable Object per computer. See [PROTOCOL.md](./PROTOCOL.md) for the wire contract and revision history.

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

4. **Start the local Worker + D1 + Durable Objects server:**
   ```bash
   pnpm run dev
   ```
   The service listens on `http://127.0.0.1:8787`. Visit `/health`, `/.well-known/jwks.json`, `/device` or the download notice at `/`. No static assets or app build are needed.

## Old addresses and devices

`src/pages/public.ts` serves the download link at the root and former navigation paths. Missing assets and unknown API routes return 404. `/sw.js` stays available for installed copies: the replacement takes over, clears Cache Storage, unregisters and reloads controlled windows. It never clears drafts, IndexedDB or cookies. The pages and worker are `no-store`, with a restrictive Content-Security-Policy and no third-party resources. `/device` and the sign-in returns keep their own policies. Use only the configured custom domain; browser sign-in checks the origin against `BETTER_AUTH_URL`.

An older computer or cached app requesting a pairing code, its status, redemption or the browser pairing session gets `410 update_required`. Update zerohead on the computer and sign in. This change ends no session. Already paired devices keep their own keys and one-computer credentials (§10); the computer separately checks its pins (§17.6). `src/db/credentials.ts` reads legacy and listed credentials. Keep migration 0003: `pairing_attempts` is still used by `src/db/attempts.ts` for account, email and trust limits. The scheduled cleanup drains obsolete codes in batches. Browser push addresses are refused and never contacted; a send to an old address drops it. Tests: `pages.test.ts`, `legacy-devices.test.ts`, `push-app.test.ts`.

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

An account can ask for news about zerohead by email (`plan/18`, PROTOCOL.md §13). Account codes and notices are separate. The pieces here:

- `migrations/0006_marketing.sql`: the choice of each account (`off`, `pending`, `on`, with its date; no row is `off`), the confirmation links (hashes only), the outbox, the webhook messages already seen, and a trigger that queues a deleted account's address.
- `src/marketing/record.ts`: the choice, the links and the limits. `src/marketing/resend.ts`: the settings, the confirmation email, the outbox and the webhook's check. `src/app.ts`: the routes, and the sign-up's `marketing_opt_in`. `src/index.ts`: `scheduled`, which the Cron Trigger in `wrangler.jsonc` runs every 5 minutes.
- **Double opt-in.** A ticked box is `pending` and sends one link (`/confirm-email#t=…`). The page removes the fragment. Only its button sends the confirmation and adds the contact at Resend. Opting out is immediate and is tried again until Resend takes it.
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
| `GET /api/auth/get-session` | `/device` and browser interop |
| `POST /api/auth/sign-up/email` | Apps, older computers and interop |
| `POST /api/auth/sign-in/email` | Apps, older computers, `/device` and interop |
| `POST /api/auth/sign-out` | Apps and computers |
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

**Apply `migrations/0009_trust.sql` before deploying the Worker.** Sign-up and sign-in depend on its columns and triggers. Accounts with a list use the signed entries and two-device approval in `PROTOCOL.md` §§17–18. Keep `BETTER_AUTH_URL` stable: a list is signed for that exact address, without the trailing slash. The free plan allows three installations. Accounts without a list still have a separate one-computer limit.

The account emails use the same `RESEND_API_KEY` and `RESEND_FROM` as §15. A self-hosted service without mail can set `ALLOW_UNCONFIRMED_EMAIL=1` for first trust. This does not enable email recovery, or work on `zerohead.app` or its subdomains. Keep the five-minute Cron Trigger enabled: it applies pending restarts and deletions, retries disconnects and expires reservations, requests, codes and old credential hashes. Tests: `pnpm --dir connect exec vitest run test/trust.test.ts test/trust-account.test.ts`.

The Worker counts wrong passwords in D1 independently of `NODE_ENV` (limits in `PROTOCOL.md` §3.1). Use the platform's `CF-Connecting-IP`. The 10 most recent networks used to sign in or reset the password are keyed hashes, kept for 90 days. Reset forgets earlier networks and remembers the network that completed it. Known networks still have a limit per email and network pair. Password reset emails have separate allowances for known networks, unknown networks and requests with a matching account session or device credential. Keep the reset `request` alongside the email address until the owner enters the digits. A successful reset reports how many provisional computers and devices it cleared (§15.3). The password write uses Better Auth's configured password hasher and its `credential` account schema; check both when updating Better Auth. Tests: `test/password-safety.test.ts`.

A direct sign-in is required to close the account immediately. A new password cancels waiting restarts, deletions, approvals and session reservations. On an older account, check the linked computers before first trust. After migration, fix forward: earlier Workers do not enforce the waiting and rejoining states.

An app and one host share one installation; each extra host counts separately. A lost app's computer still counts. Before joining an already listed host, have that computer call `POST /v1/computers/me/app` with the app's key ID (§18.5). Renaming alone needs no grant. The list stops accepting ordinary additions at 1,000 entries; removal, recovery and closing remain available. Regression tests: `pnpm --dir connect exec vitest run test/trust-lifecycle.test.ts`.

- `migrations/0004_unlimited_plan.sql`: a plan `unlimited` with no practical limit on computers or account devices. Which account is on it is set by hand in the live database and never written in this repository:

  ```sh
  pnpm --dir connect exec wrangler d1 execute zerohead-connect --remote --command \
    "INSERT INTO account_plans (user_id, plan_id, updated_at) SELECT id, 'unlimited', unixepoch() * 1000 FROM user WHERE email = '<the account's email>' ON CONFLICT (user_id) DO UPDATE SET plan_id = 'unlimited', updated_at = excluded.updated_at"
  ```

  Setting `plan_id` back to `free` undoes it (computers and devices already linked stay).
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

With the Rust toolchain and Node 24, from the repository root:

```bash
pnpm --dir site install --frozen-lockfile
pnpm --dir site exec playwright install chromium
pnpm --dir connect interop
```

It runs the three real parts against each other over loopback:

- **the service**: this Worker in the local Workers runtime (`wrangler dev`), with a fresh database (migrations applied), fresh relay state and fresh keys, all in a temporary folder;
- **the computer**: the Rust client `zerohead-link`, as the example program `crates/link/examples/interop_computer.rs`, linked through the real device-code flow;
- **the device**: the Node test peer in [`device/`](./device/README.md).

It also starts `zerohead serve` with a legacy link in a private home. The recording proxy sees both directions. Only `scripts/interop-worker.ts` substitutes loopback for Firebase. The public pages run in the site's Playwright Chromium with a Resend stand-in.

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
| Free plan | A second computer (asked directly, and by a second Rust client) and a fourth device are refused with `plan_limit_exceeded`. |
| Replacement | A second relay connection for the same computer closes the first with `4001`; the replaced client stops and does not connect again; the device's session closes with `4005`; the new connection serves devices. |
| Offline and unlinked | A device connecting to a computer that is not connected gets `4002`. Unlinking the computer closes the device's session and the computer's connection with `4003`, and the client stops for good. |
| Pacing against the relay | The computer sends three windows of data at its full budget (1,500 messages) while the proxy holds its frames back by up to 5 seconds: one window's frames held 5 seconds and the next window's let straight through (the worst case for that spread), then a bunch every 5 seconds. The relay keeps the computer connected, every message arrives, and the relay receives at most 590 frames in any 10 seconds (PROTOCOL.md §6.5 closes a computer past 600). |
| Server | Local access proof, company and project events, a local task, a 1.3 MB comment in both directions, batched run events, refusal and re-admission. |
| Push | The Rust client and server send encrypted messages to a phone. The stand-in receives the ciphertext, which the test opens with the phone's keys. |
| Pages | `scripts/interop-email.ts`: a cached worker and fresh visit, approval at `/device`, confirmation on a press only, duplicate, opt-out and signed unsubscribe at 360 and 1280 px (webhook once). |
| Cleanup | Every process the run started has exited and nothing answers on the service's port. This also happens when a check fails. |

With the prerequisites in `mobile/README.md`, `pnpm --dir connect interop:mobile` runs the shared phone client against a saved link. `--hold` starts a fresh account for manual sign-in. `pnpm --dir connect interop:accounts` exercises signed approval, legacy devices, removal and recovery. In `branch-tests.yml`, `interop=true` runs relay, pages and mobile; `interop_accounts=mobile` runs the phone alone, `true` runs account steps, `journey2` exercises released programs including 0.41.0 (verified archives), and `before` runs today's clients against the pre-removal Worker handlers. The old local `/api/pair` in `interop-homes.ts` is only for those released binaries.

The run does not read or write `connect/.dev.vars`: its keys are generated for the run and kept in the temporary folder, which is deleted at the end. Wrangler's own files for the run are kept there too.

## Deploying

**Live at `https://connect.zerohead.app`** since 2026-12-01: the Worker `zerohead-connect`, the D1 database
`zerohead-connect`, the Durable Object `ComputerRelay`, and the secrets `BETTER_AUTH_SECRET` and
`ACCESS_PASS_PRIVATE_KEY_JWK`. `wrangler.jsonc` holds the production address, database id and custom domain; local development
and the tests override the address (`.dev.vars`, the test bindings). Sign-up is open to anyone.

**Later deploys are automatic:** `.github/workflows/deploy-connect.yml` runs on every push to `main` that changes
`connect/` (and by its button). It applies new migrations, then deploys. The repository's
`CLOUDFLARE_API_TOKEN` needs the permission **Account, D1, Edit** besides the template "Edit Cloudflare
Workers" (Cloudflare dashboard, My Profile, API Tokens, edit the token, add the permission).

**Notifications for the Android app** need one more secret, `FCM_SERVICE_ACCOUNT`: the JSON of a Google service
account of the Firebase project that the app is built with (`mobile/README.md`, PROTOCOL.md §8.3). Without it
the app says that it cannot get notifications. Give it from the file, so that it is
in no command line: `pnpm --dir connect exec wrangler secret put FCM_SERVICE_ACCOUNT < service-account.json`. To
replace it, make a new key in the Firebase console, put it, and delete the old one there.

**To link a computer:** sign in in the desktop app. Without a window, use `zerohead sign-in` and follow the instructions at `/device`.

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

4. **Set `BETTER_AUTH_URL`** to your HTTPS origin with no trailing slash. Add a `routes` entry (custom domain) in `wrangler.jsonc` or bind the custom domain in the Cloudflare dashboard.

5. **Generate and upload production secrets:**
   Generate strong production values locally (e.g. using `pnpm run generate:dev-vars` into a temporary file, or `openssl` / WebCrypto) and upload each secret via Wrangler (never commit them):
   ```bash
   pnpm exec wrangler secret put BETTER_AUTH_SECRET
   pnpm exec wrangler secret put ACCESS_PASS_PRIVATE_KEY_JWK
   ```
   - To rotate the access-pass signing key without invalidating existing passes, set `ACCESS_PASS_EXTRA_PUBLIC_JWKS` to a JSON array containing the previous public JWK(s) before rotating `ACCESS_PASS_PRIVATE_KEY_JWK`.

6. **Deploy the Worker:**
   ```bash
   pnpm exec wrangler deploy
   ```

7. **Verify post-deploy:**
   - `GET https://connect.<your-domain>/health` -> `{"ok":true,"service":"zerohead-connect"}`
   - `GET https://connect.<your-domain>/.well-known/jwks.json` -> verify public key only (no `"d"` field)

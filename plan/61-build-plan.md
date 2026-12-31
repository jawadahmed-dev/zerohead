# Plan 61: how it is built

The work of [`61-three-apps-and-sign-in.md`](61-three-apps-and-sign-in.md), split into packages that can be written side by side. The plan wins where they differ. `connect/PROTOCOL.md` §17 and §18 are the contract with Connect, and §2 below is the one between a zerohead server and the app beside it.

## 1. Rules for every package

- **Nothing is released until everything is built** (the owner, 2026-12-29). All of it goes to the branch `feature/three-apps`, never to `main`, because a merge to `main` deploys Connect and the website. No version is changed.
- Stay inside the files of your package. When you need something of another one, use the contract, and say in your report what is missing.
- Write the whole package first, then compile, then fix. **What GitHub can build or test is not built on the owner's computer** (the owner, 2026-12-29), a compile alone included: push your own branch and start `gh workflow run branch-tests.yml --ref feature/three-apps -f ref=<your branch> …` (AGENTS.md, "Branch tests"). `~/.cache/zerohead-three-apps/build.sh` takes only what GitHub cannot do, with `ZEROHEAD_LOCAL="<why>"`. Run only the tests that belong to the change, once, and again only what failed.
- No emulator, no real agent, no call to Connect, Google or Resend, and never the owner's own service, port 4747 or `~/.local/share/zerohead`.
- New screens and features go to `mobile/shared`. `web/` and `desktop/` get nothing new.
- Commit on your branch in signed commits with plain messages. Push only your own branch, which is public: no secret and no personal data. Do not open a pull request or edit `AGENTS.md`: put the lines it needs in your report.

## 2. The app and the zerohead beside it

**The access file.** At each start the server writes `<data dir>/access.json` for this user alone (`platform::private`), and takes it away when it stops:

```json
{ "version": 1, "url": "http://127.0.0.1:4747", "token": "zha_…", "proof_key": "…", "server_id": "…", "pid": 1234 }
```

The token is new at each start and is only in memory otherwise. `auth.login { "token": "zha_…" }` makes a **local** session with every right that `zerohead tui` has now. `zerohead access --json` prints the file's content for the app on Windows, which runs it with `wsl.exe` in the distribution where zerohead is.

**The proof comes first.** A server that was killed leaves its file, and then another program or another user can take its port. So nobody sends the token, or anything else, before whoever is there has shown that it wrote the file. On every new connection, also when it is made again:

1. Make 16 to 128 random visible ASCII characters (32 random bytes as base64url are good). They are new for each connection.
2. Send `auth.challenge { "nonce": "…" }` as the first message. It needs no sign-in. The answer is `{ "proof": "…" }`.
3. Compute HMAC-SHA-256. The key is the text of `proof_key` as UTF-8, not decoded. The message is `zerohead-access-v1`, a line feed (`0x0A`), the `url` exactly as the file has it, a line feed, and the nonce. No line feed at the end. The result is 64 lowercase hex characters.
4. Compare it with `proof` in constant time. Only when both are the same, send `auth.login` with the token on this same connection.
5. With anything else, also an error or no answer in 15 seconds: close the connection, read the file again once, and then say that something else answers at that address. Never send the token, and never offer to go on anyway.

To check an implementation: key `key`, url `http://127.0.0.1:4747`, nonce `0123456789abcdef` give `650d3c0b3608781d02b778e17890f9af8cbadce01eff86cf208762860692099f`. A file without `proof_key` counts as no file. `zerohead tui` and the commands do the same and have no other way in: they do not pair themselves any more, and `tui-device.json` is not used.

The same token works together with `remote_id` in `auth.login`. A refused token after a right proof means that the server started again meanwhile: read the file again. The token is this computer's own, so an export leaves out `access.json`, and also `cli-device.json`, the keys of the commands when they are a trusted device.

**New methods** (API level 90, only from a local session unless it says otherwise). Generated types are in `contract/generated`.

| Method | Does |
|---|---|
| `account.status` (also from afar) | `{ state: "none" \| "attached" \| "branch" \| "removed" \| "new_list" \| "closed", service, account_id, email, list_id, head, computer_id, server_id, host_key, name, platform, epoch, runs_elsewhere, agents_held, new_list_id, belongs_to, branches, devices_from_before, commands_may_approve, link_problem }`. `belongs_to` is the account and list the data was used with last: another one needs `account.trust_new_list` first. `branches` has both versions while `state` is `branch`, the one the server goes by first, each with `head`, `count`, `devices`, `computers`, and what choosing it means here: `account_closed`, `computer_removed`, `runs_elsewhere`, `stops_agents`. Say that before the choice. `devices_from_before` (`{ connect_device_id, name }`) still use this computer with every right, so show them, with a way to turn each away (`connect.refuse`, with the ID exactly as it came). They keep the name they had when the list began, because nobody signed another one. They lose their place for good when this server is signed out. `commands_may_approve`: every program of this user could approve devices, see "The commands' keys". `link_problem` is `left_over` (signed out, and the file with the old sign-in could not be deleted, or the computer stopped while it took its first list; the file lets nobody in, `account.detach` tries to delete it again, and signing in helps too) or `missing` (in the account, but its own sign-in is gone; signing in again helps) |
| `account.host_offer { service, app?, anew? }` | The host record to offer or to sign, without a `computer_id`: `{ server_id, host_key, epoch, name, platform }`. Makes the key when there is none for this service. When this server is in the list already, the answer is its record there, with its `computer_id`, so that an app that comes later can join it (`PROTOCOL.md` §17.3, the exception in 5) and both count as one device (each further computer of the same app is one more). With `app`, the key ID of the app that asks, the server first tells Connect with its own credential that this app is on it (`POST /v1/computers/me/app`, good for 10 minutes). Without that Connect refuses the join with `computer_did_not_agree`, so ask with `app` right before the approval. When Connect cannot be reached this is a conflict in plain words. While the data comes from a saved file (`restored`), or when the list let go of the key, the answer has a new key, no `computer_id` and the next epoch. `anew: true` means that the person at this computer said that another account may use what is here. The answer is then an offer for that account, also while this server is still in the one before: no `computer_id`, a key that was never in a list, the same `server_id`, and the epoch this data has now. Nothing else changes. The account before goes on until `account.trust_new_list` and `account.attach`, and an ask without `anew` still answers with its record. Asking again gives the same key until it is withdrawn or used. With `app` it is refused, because Connect knows this computer only in the account before |
| `account.withdraw_offer { service, anew? }` | What this server offered is over for good: the next offer has a new key, and no list with the old one is ever taken. See "When a number is needed". A conflict when this server is in the account already. With `anew: true`, as it was in `account.host_offer`, it takes back the offer for another account and leaves the one before alone |
| `account.attach { service, account_id, email, computer_id, credential, entries }` | Checks the whole chain, that the account and service are the ones named, and that it has a host entry with this `server_id`, key and `computer_id`. Then keeps it and connects. Ends the holds `signed_out`, `removed`, `closed` and `elsewhere`, never `restored` or `export`. A conflict while there are two versions of the list |
| `account.detach { stop_agents }` | Signs this server out: holds the agents or lets them work, drops the link and the list. Data stays |
| `account.trust_new_list { account_id, list_id }` | The person at this computer accepts another account or list. The server then waits for `account.attach` |
| `account.link_credential` | The `zhc_…` of a link from before, for the first list of an old account (`PROTOCOL.md` §18.3) |
| `account.sync` (also from afar) | Reads the list from Connect now and answers as `account.status` |
| `trust.entries { after }` (also from afar) | The entries this server has, base64url: `{ entries, more }`, at most 200 in one answer |
| `trust.follow { entries }` (also from afar) | Gives this server entries it may not have. Answers `{ head, count }`, or a conflict whose message is `branch` |
| `account.choose_branch { head }` | The person at this computer chooses one of two branches (`PROTOCOL.md` §17.3) |
| `agents.hold_status` (also from afar), `agents.release_hold { reason }` | See "Agents on hold" |
| `account.changed` (event, install-wide) | Something about the account, the list or a request changed. Nothing else in it |

`state` is `new_list` when Connect has another list for the account, and `closed` or `removed` only after an entry that verifies says so. An outage changes nothing.

**Agents on hold.** `instance.sqlite` keeps the reason (`signed_out`, `removed`, `closed`, `elsewhere`, `restored`, `export`). While there is one the scheduler starts nothing, also after a restart. There can be several reasons, and agents start again when the last one ends. `agents.hold_status` (also from afar) answers `{ holds: [{ reason, since, detail }] }`. `agents.release_hold { reason }` answers the same and ends `signed_out`, `removed` and `closed`. The others have a way of their own: `restored` ends with **Start agents here**, `export` when the file is written, and `elsewhere` when this computer takes part again with a newer epoch.

`signed_out`, `removed`, `closed` and `elsewhere` also end the runs that are going, again at every pass of the scheduler, so a stop that was cut short is finished. After a start the agents and the chat bridge of a computer with a list wait for the first look at it, for at most 10 seconds, so an outage never holds them. While anything holds the agents, the chat bridge reads nothing from Telegram and Slack and sends nothing: another computer may read the same messages. WhatsApp's messages come through Connect, so this computer takes them and keeps those of the owner in `chat_kept_hooks` until the hold is over, for at most 7 days. When it ends, the bridge handles them in order and sends every open question that was not delivered.

**What another version is.** Only what `account/versions.rs` says: the same start, the whole chain true, and the first difference in the place of an entry this server has. A start of another list anywhere in what is sent refuses all of it. A choice between two versions holds after signing out and in again, as long as the list has the version that was chosen.

**A list that cannot be read.** When the stored entries do not verify, `state` stays `attached` with a `list_id` and no `head`. Nobody comes in from afar then, and there are no versions to choose from. Signing in again gets the list anew, and `account.detach` works without one.

**When a number is needed.** Always, before this server is attached to a list. Nothing that Connect answers takes its place, not the list, not that this server is in it already, not an earlier try. Only these two need none:

- the first entry of the list is the one this app signed itself and kept (compare the hash with the list's ID), and this app signs the entry for the server;
- the server is in the list already with `account.host_offer` answering its `computer_id`, so an app only joins it.

An app that approves others also has to go by its own list: keep the ID and the newest head it saw, and refuse a list with another ID or without that head before it shows or signs anything. A list with this app's public keys in it is no sign that it is the right one, because anybody can write them into a list of his own.

When the person says that the numbers do not match, when the approval fails after the offer was revealed, and when the list has the offered key although nobody here pressed **They match**: call `account.withdraw_offer`, give back the reserved computer, and begin again with a new offer. Call `account.trust_new_list` only right before `account.attach`, after the number, never when the person only looked at the list. A server that is attached and sees a `new_list` needs both.

**The commands' keys.** `zerohead sign-in` on a computer that was linked before lists makes the commands the first trusted device, with keys in `cli-device.json` that every program of this user can read. As soon as another device in the list may approve, the server signs them out of it, and deletes them when its own list shows that. It signs only when Connect's list has the newest entry the server knows, because another entry for a place that is taken would be a second version. Otherwise it waits and tries again. Until then `account.status` has `commands_may_approve: true`, and an app should ask the person to add a phone or this app.

**A limit that is accepted.** The proof shows that whoever answers can ask the server that wrote the file, not that it is that server. The address is part of the proof, so this matters only where a second program has the same address in front of the server, as one on Windows can in front of a server in WSL. Such a program could pass question and answer on, and then sees what the app sends. It is taken for a program of the same person on the same computer, which could read the file itself (decided 2026-12-29).

**A list for an old link.** A server that is linked the way it was before has `state: "none"` with the `service`, `account_id` and `computer_id` of the link. Once it had a list, `connect.account` and `connect.pair_start` are conflicts, because only a trusted device lets another one in. That stays so after signing out, and a link without a list counts for nothing then. `connect-link.json` has the list's ID, and a server whose database does not know that list refuses the file.

**Where the app is.** At each start the app writes `<data dir>/app.json` for this user alone, and only where it set up the service itself:

```json
{ "version": 1, "kind": "mac_app", "path": "/Applications/zerohead.app" }
```

`kind` is `mac_app`, `deb`, `rpm` or `appimage`. `path` is the bundle, the AppImage or the installed program. Windows has an uninstaller and writes nothing. The server looks at it every minute, only when `service install --from-app` made the service. A Mac's bookmark, which follows an app that was moved, is made and kept by the server, so the app only ever writes the path. An export leaves the file out, because it is about this computer.

**Removing zerohead.** The app asks its questions, saves the file when the person wants that (`backup.*`), signs the `remove` entry for this computer when it can, and then runs the copy it carries:

| Command | Does |
|---|---|
| `service uninstall --from-app --json` | As today: the service, the installed program and what updates left. Answers `{ ok, home }`, the data that stays |
| `service uninstall --from-app --delete-data --json` | The same, and then the data. Deletes only what `crates/backup`'s catalog knows in a folder that is a zerohead data folder, and never follows a link out of it. Answers `{ ok, home, left }`, where `left` names what it did not know and left. Never the default anywhere |

`zerohead --remove` (the app's own argument) opens that screen. The Windows uninstaller starts it, unless it is silent: then nothing is asked and the data stays.

**A service from before.** One that was set up by command or by an older desktop app has no `ZEROHEAD_SERVICE_FROM_APP`, and the new app does not add it, so it never removes itself. It goes with **Remove zerohead**, with the Windows uninstaller, or by command. The app takes over only what it set up itself, because it cannot know whether somebody counts on that service without the app.

## 3. Packages

| | What | Owns | Needs |
|---|---|---|---|
| **P1** Connect | A4: §18 on the service | `connect/` | §17, §18 |
| **P2** Server | A5: access file, `account.*`, §17.6, `zerohead sign-in`, `sign-out`, `access`, `devices` | `crates/link`, `crates/server/src/{connect,account}*`, `crates/cli`, `crates/core/src/account.rs`, the instance migration for both | §17, §18, §2 |
| **P3** Phones | A6: sign up and in, approve, Account and devices, recovery, start again, delete, in screens that also fit a desktop | `mobile/shared` (`connect/`, `data/`, new `account/` and `screens/account/`), `mobile/androidApp`, `mobile/iosApp` | §17, §18 |
| **P4** Desktop shell | B2 to B5: the window, local connection, WSL, sidebar, two panes, keys, drag and paste, board | `mobile/desktopApp` (new), `mobile/shared/src/jvmMain`, new `mobile/shared/…/desktop/` | §2 |
| **P5** Data | D1, D2: the lasting hold, `server_id` and `epoch`, export and restore | `crates/backup` (new), `crates/engine` (hold), `crates/store` (their part) | §2 |
| **P6** Shared code | B1: `contract/`, `crates/client` | `contract/` (new), `crates/client` (new), `crates/tui/src/client*`, `.cargo/config.toml` | – |
| **P7** Approval key on a desktop | Windows Hello, Touch ID, approval password: a signing key that needs the person for every use | `crates/presence` (new), new files in `mobile/shared/src/jvmMain/…/presence/` | §17 |
| **P8** Commands | D4, D5: the owner's commands, and `zerohead bridge` | `crates/cli/src/owner/` (new) | `crates/client` |
| **P9** ACP | I1, I2: one adapter for every tool that speaks the Agent Client Protocol (the plan, §16) | `crates/runner/src/acp*` (new), `harness*`, `crates/fake-agent`, one new `AdapterKind` with its company migration, Agent tools in `mobile/shared` | P2 and P5 merged: they change the same core types and migrations |
| **P10** The service without its app | D3, the server's part: notices that the app is gone, holds, waits, removes itself. `--delete-data` | `crates/runner/src/platform/`, `crates/cli/src/app.rs`, new `crates/server/src/app_gone.rs` | §2 |
| **P11** Data in the app | D2, D3, the app's part: Save everything, set up from a file with its checklist, Start my agents here, Remove zerohead, `app.json` | new `mobile/shared/…/screens/data/`, new files in `mobile/shared/src/jvmMain/…/removal/` | §2, P4, P5 |
| **P12** Installers and updates | C13: `.exe`, `.dmg`, `.deb`, `.rpm`, AppImage, the updater for the app, taking over from the Tauri app, the workflows | `mobile/desktopApp/build.gradle.kts` and its `bundle/`, `crates/update`, `scripts/`, `.github/workflows/{desktop-build,release}.yml` | P4, P7 |
| **P13** Website, docs, privacy | E1: every page that says or implies that no account is needed, the new app, the new commands | `site/`, `README.md`, `PRODUCT.md` | The plan, §13 |

After these: the end-to-end run for accounts (`connect/scripts/`), and the removal (F). F waits on its own branch until the owner has used the new app.

## 4. The security review of 2026-12-29

By an AI model, not by a person who works in this field. It read §17, §18 (`35877ba6`), the plan and the three verifiers, and found the verifiers, the recovery key and the P-256 code sound, and the approval exchange with the first change below. What was changed because of it:

| Finding | Answer |
|---|---|
| The number could be forged if an app takes values from later answers of the service | §17.5 "Which copy counts" |
| A computer that is behind stays behind although a known device connects | §17.6: `trust_behind` for an unknown head, `trust.follow`, sessions end on removal |
| On a branch the first entry wins, also one by a removed device | §17.3 "A branch at a computer" and "Signing" |
| A thief with a trusted device can replace the recovery key | Kept, and the plan now says so. The other way (the old code stays valid) would make a stolen code impossible to switch off |
| Any approved device can reach a trusted desktop's key through an agent | Windows Hello, Touch ID or an approval password for every signature (P7), and a warning on the page for removing |
| A stolen password can use up requests and waiting computers | §18: limits for each asker, a trusted device can clear them, "This was not me" ends the asking session |
| First trust could be locked out, and `restart` without a list | §18: `409 no_list`, and 7 days when no old computer is left to prove it |
| A computer that is behind cannot verify the end of an account | §18: the chain is kept until every computer has read it, at most 400 days |
| N refuses a right list when T replaced itself | §17.5 step 6 |
| Someone with password and email can start a new list after 24 hours | 7 days instead (the owner), and N shows since when the list exists |
| "From before" was not exact | §17.6 |
| A removed computer could read on | §18: only up to its own removal |

A second model compared the three verifiers byte for byte and found that they agree, and that `P256.kt` is right for every key it can see. It named the forged number as well. From it come the check of `account_id` and `service` by N, explicit bounds for signatures and offers, and bounds where Kotlin writes an entry. It also noted that the waiting times and notices of **Start again** depend on an honest Connect. That is so, and it is why computers never take a new list by themselves.

**The code of Connect** was reviewed after that, and its fixes again after each round until nothing was left that should stop a release (`8f106f9e`; `connect/README.md` has the table of every way that makes a session or writes a password, and a new way goes in there with a test). No way was found to get a forged entry stored or to mix up two accounts. Decided because of it, all in §15 to §18:

- One account cannot hold up another one's waiting restart or deletion.
- A new password ends every sign-in, request, reserved computer, waiting restart and waiting deletion of the account. Its code belongs to the request that asked for it, so nobody else can use it up.
- Removing a device, recovery and Start again end the other sign-ins. Listed devices keep working with their own credential.
- Sign-in, codes, requests and computers have limits that a stranger cannot use to lock the owner out.
- An app joins a computer in the list only when that computer says that the app is on it.
- Every computer in the list counts, plus every app without one. A list has at most 1,000 entries.
- A plain `401` never makes a device, a computer or a command forget its keys.

**After that** (2026-12-29, also by AI models): the account on the computer, export and restore, the approval key, and sign-in and approvals in the apps. Their findings are fixed or being fixed, and each part is read once more by a fresh reviewer after its fixes. What they changed in the rules:

| Finding | Answer |
|---|---|
| Connect knows the public recovery key and could begin a list of its own with it, which the person's code would fit | The key is made from the code and the list's first device (`PROTOCOL.md` §17.4) |
| Connect alone said whether an account has a list, and without one an app opened a computer with nothing compared | An app goes the old way only back to a computer it knew before there were lists. Everybody else is sent to their computer first |
| A plain `401` or another list could delete the keys of a trusted device | Nothing is deleted before the device is in again, a removal verifies, or the person signs out |
| A thief could date a new list back | Connect refuses a `start` that is more than 7 days old or a day ahead (§18.4) |
| A new app in place of an old one also signed the old one's other computers out | They stay, and the page names them |
| Any program that takes the port of a zerohead that was killed got the desktop app's token | The app asks for the proof first (§2, `auth.challenge`) |
| Devices from before the lists came in without being shown when their computer had got a new ID | Every one that can still come in is shown, and signing out ends their access |
| A list that begins with another start was stored as a second version of ours | Only `account/versions.rs` says what a version of our list is: the same start, the whole chain checked, a fork in the place of an entry we have |
| A tool's question in ask mode was approved without all of it on the screen, or for a call that had changed | The whole request first, and an answer counts only for exactly what was shown |

Not reviewed or tried yet: anything on a real iPhone, Android phone, Mac or Windows PC, and all of it by a person who works in this field.

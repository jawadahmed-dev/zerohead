# Plan 61: how it is built

The work of [`61-three-apps-and-sign-in.md`](61-three-apps-and-sign-in.md), split into packages that can be written side by side. The plan wins where they differ. `connect/PROTOCOL.md` §17 and §18 are the contract with Connect, and §2 below is the one between a zerohead server and the app beside it.

## 1. Rules for every package

- **Nothing is released until everything is built** (the owner, 2026-12-29). All of it goes to the branch `feature/three-apps`, never to `main`, because a merge to `main` deploys Connect and the website. No version is changed.
- Stay inside the files of your package. When you need something of another one, use the contract, and say in your report what is missing.
- Write the whole package first, then compile, then fix. Every heavy build goes through one lock, because the machine has 17 GB: `flock /tmp/opencode/build.lock <command>`. Run only the tests that belong to the change, once, and again only what failed.
- Compile only for this computer. No emulator, no real agent, no call to Connect, Google or Resend, and never the owner's own service, port 4747 or `~/.local/share/zerohead`.
- New screens and features go to `mobile/shared`. `web/` and `desktop/` get nothing new.
- Commit on your branch in signed commits with plain messages. Do not push, open a pull request or edit `AGENTS.md`: put the lines it needs in your report.

## 2. The app and the zerohead beside it

**The access file.** At each start the server writes `<data dir>/access.json` for this user alone (`platform::private`), and takes it away when it stops:

```json
{ "version": 1, "url": "http://127.0.0.1:4747", "token": "zha_…", "server_id": "…", "pid": 1234 }
```

The token is new at each start and is only in memory otherwise. `auth.login { "token": "zha_…" }` makes a **local** session with every right that `zerohead tui` has now. `zerohead access --json` prints the file's content for the app on Windows, which runs it with `wsl.exe` in the distribution where zerohead is.

**New methods** (API level 90, only from a local session unless it says otherwise). Generated types are in `web/src/api/generated` until they move to `contract/`.

| Method | Does |
|---|---|
| `account.status` (also from afar) | `{ state: "none" \| "attached" \| "removed" \| "new_list" \| "closed", service, account_id, email, list_id, head, computer_id, server_id, host_key, name, platform, epoch, runs_elsewhere, agents_held }` |
| `account.host_offer { service }` | The host record to offer or to sign, without a `computer_id`: `{ server_id, host_key, epoch, name, platform }`. Makes the key when there is none for this service |
| `account.attach { service, account_id, email, computer_id, credential, entries }` | Checks the whole chain, that the account and service are the ones named, and that it has a host entry with this `server_id`, key and `computer_id`. Then keeps it and connects |
| `account.detach { stop_agents }` | Signs this server out: holds the agents or lets them work, drops the link and the list. Data stays |
| `account.trust_new_list { account_id, list_id }` | The person at this computer accepts another account or list. The server then waits for `account.attach` |
| `account.link_credential` | The `zhc_…` of a link from before, for the first list of an old account (`PROTOCOL.md` §18.3) |
| `account.sync` (also from afar) | Reads the list from Connect now |
| `trust.entries { after }` (also from afar) | The entries this server has, base64url |
| `account.changed` (event, install-wide) | Something about the account, the list or a request changed. Nothing else in it |

`state` is `new_list` when Connect has another list for the account, and `closed` or `removed` only after an entry that verifies says so. An outage changes nothing.

**Agents on hold.** `instance.sqlite` keeps the reason (`signed_out`, `removed`, `closed`, `elsewhere`, `restored`, `export`). While there is one the scheduler starts nothing, also after a restart. `agents.hold_status` says it, `agents.release_hold` ends it where a person may.

## 3. Packages

| | What | Owns | Needs |
|---|---|---|---|
| **P1** Connect | A4: §18 on the service | `connect/` | §17, §18 |
| **P2** Server | A5: access file, `account.*`, §17.6, `zerohead sign-in`, `sign-out`, `access`, `devices` | `crates/link`, `crates/server/src/{connect,account}*`, `crates/cli`, `crates/core/src/account.rs`, the instance migration for both | §17, §18, §2 |
| **P3** Phones | A6: sign up and in, approve, Account and devices, recovery, start again, delete, in screens that also fit a desktop | `mobile/shared` (`connect/`, `data/`, new `account/` and `screens/account/`), `mobile/androidApp`, `mobile/iosApp` | §17, §18 |
| **P4** Desktop shell | B2 to B5: the window, local connection, WSL, sidebar, two panes, keys, drag and paste, board | `mobile/desktopApp` (new), `mobile/shared/src/jvmMain`, new `mobile/shared/…/desktop/` | §2 |
| **P5** Data | D1, D2: the lasting hold, `server_id` and `epoch`, export and restore | `crates/backup` (new), `crates/engine` (hold), `crates/store` (their part) | §2 |
| **P6** Shared code | B1: `contract/`, `crates/client` | `contract/` (new), `crates/client` (new), `crates/tui/src/client*`, `.cargo/config.toml` | – |

After these: the rest of the desktop screens (C), commands that read and act (D4, D5), removing itself and the installers (C13, D3), the website and docs (E1), and the removal (F). F waits on its own branch until the owner has used the new app.

# zerohead for the desktop (`desktop/`)

A small native window around the web app the server serves, for Windows, macOS and Linux. It sets up the background service on its first start, signs itself in, shows notices and sits in the tray. Agents never run inside it. Why it is built like this: [`plan/55-desktop-apps.md`](../plan/55-desktop-apps.md). Its §13 is the contract with the server program.

It is a Cargo workspace of its own (Tauri 2), because the server's build must not need GTK and WebKit.

| File in `src/` | What it does |
|---|---|
| `flow.rs`, `view.rs` | Every start, signing in again and removing. `view.rs` has all the words of the setup page (`ui/`), which only draws them |
| `program.rs`, `look.rs` | Asking the server program, and what is done with the answer |
| `server.rs`, `notices.rs` | Pairing, and the app's own connection for notices |
| `window.rs`, `rules.rs` | The windows, and where they may go |
| `tray.rs`, `notify/`, `updates.rs` | The tray, the system's notifications, the app's own updates |
| `store.rs`, `private.rs` | Settings and the credential, in the app's own data folder |

## Rules

- zerohead's page can show words written by agents. It gets `window.__ZEROHEAD_DESKTOP__` and no command. Only the window `setup` has commands (`capabilities/setup.json`), and it shows only the app's own files.
- The app never opens zerohead's database. It asks the installed program, or the server.
- The credential goes into the page once, on zerohead's own address, and never into a log, an error or an address.
- Signing out holds. Only the person signs the app in again.
- A step the person did not ask for must not cut a run short.

## Build and test

On Linux you need the packages Tauri names (`libwebkit2gtk-4.1-dev` and what comes with it). The tray needs no library.

```sh
cargo test                                  # no window needed
cargo clippy --all-targets -- -D warnings
```

The app looks for the server program in its resources. A debug build takes `ZEROHEAD_DESKTOP_PROGRAM` instead. **Do not just run it on a computer where you use zerohead:** it would use that one and start at your login. `tests/try.sh` gives it a temporary home, a screen and a D-Bus of its own:

```sh
cargo build && (cd .. && cargo build -p zerohead && pnpm --dir web build)
tests/try.sh /var/tmp/try &                 # --no-tray for a desktop without one
/var/tmp/try/app &
echo tray > /var/tmp/try/desk               # what tests/desk.py understands
/var/tmp/try/on scrot /var/tmp/try/now.png
```

Files in `/var/tmp/try/standin` say how that computer is, such as `no-git` or `broken` (`tests/standin.py`).

Updates are off without `ZEROHEAD_DESKTOP_UPDATE_KEY`, the public key, at build time. A debug build takes the address of the update file from `ZEROHEAD_DESKTOP_UPDATE_URL`.

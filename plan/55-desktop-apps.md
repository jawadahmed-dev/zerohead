# 55 — Desktop apps for Windows, macOS and Linux

> [Plan 61](61-three-apps-and-sign-in.md) replaces the Tauri window with the Kotlin desktop app. See [the update from 0.41.0](61-removal.md).

> **Status (2026-12-28):** approved by the owner, with his answers in §11. Milestones 0 to 4 are built, and so are the release jobs and the website's words. No release has the app yet: that starts when the updater's key is set (§9), and the website's switch `desktop` goes on after the first release that has it. §13 has the interfaces between the parts. It replaces "Desktop app: deferred" in `plan/03`.

A person downloads one file, opens it, and has zerohead in a window of its own, signed in, with the background service running. No terminal, no pairing code, no address to type.

## 1. Decisions

| Question | Answer |
|---|---|
| What the app is | A small native shell around the web app. It adds what a browser tab cannot do: setup, a tray icon, native notifications, starting at login. No second set of screens. |
| Technology | Tauri 2 (2.13), in Rust. It uses the system's own web view, so the download stays small. |
| Where the screens come from | The window opens `http://localhost:<port>`, the web app the server already serves. The screens always match the server and update with it. |
| Where the server runs | In the same per-user background service as today, not inside the app. Closing or quitting the app never stops an agent. |
| Where the server is installed | Exactly where `install.sh` and `install.ps1` put it. The app and the commands are two doors to one install. |
| Systems | The ones released today: Windows 10/11 x64, macOS on Apple Silicon, Linux x86_64. |
| The install commands | They stay, for servers and for people who like a terminal. |

**Why not something else.** Electron ships its own Chromium, so it looks the same everywhere, but it is a much larger download and adds a Node runtime to keep secure. It is the fallback if §10's first milestone fails. Compose for desktop would reuse `mobile/`, but it would mean keeping a second full set of desktop screens.

## 2. What the person sees

1. The website offers **Download for Windows / Mac / Linux**, chosen from their system.
2. They open the file:
   - **Windows:** a setup program, for this user only, with no administrator question. Its last step opens zerohead.
   - **macOS:** a disk image. They drag zerohead to Applications and open it.
   - **Linux:** a `.deb` or `.rpm` that opens in the software centre, or an AppImage.
3. The first start shows one window, "Setting up zerohead", with a line per step: installing, starting, checking for Git, signing in.
4. The window becomes the app, at today's first start (one press makes a company and a bot).

If a step fails, the window says in plain words what happened, with **Try again** and **Show details**. Details hold the raw output.

## 3. Installing the service

**The app sets up the service, not the installer.** A `.deb` or `.rpm` installs as root, and a disk image runs nothing at all, so neither can make a per-user service. Doing it on the first start gives one code path on all three systems, and the same path repairs a broken install later.

The app carries a copy of the server program. At each start it looks first, then acts:

| What it finds | What it does |
|---|---|
| No server | Copies its own to today's folder, then runs `zerohead service install` |
| The same version or a newer one | Uses it. Never goes back to an older version |
| An older one | Uses it, and leaves updating to the updater, which waits for runs to end |
| Installed but stopped | Starts it, and says so if it does not answer |
| Another folder or port | Uses the settings the service has |
| Something else answers on the port | Asks. This is what a Windows PC with zerohead inside WSL looks like: **Use the zerohead that is already running**, or stop |

**Why the server is not run from inside the app:**

- The updater replaces the server's file. Inside a signed Mac app that breaks the app's signature.
- Moving or deleting the app would break the service.
- Two places for one program would mean two versions fighting over one database.

**The app never opens the database.** Opening it migrates it, and an older program then refuses it. The app only runs the installed program and talks to the server.

### Three traps

- **`PATH`.** An app opened from Finder or a Linux menu gets a bare `PATH`. `service install` writes the `PATH` it was given into the service, and updates pass it on. Claude Code from Homebrew or nvm would then never be found, and a good `PATH` from an earlier terminal install would be overwritten. The app has to read the login shell's `PATH` and add it to what the service already has. Windows is not affected.
- **The Windows folder.** For a per-user install, Tauri's installer defaults to `%LOCALAPPDATA%\<product name>`. For us that is `%LOCALAPPDATA%\zerohead`, **the data folder**. The app must go to `%LOCALAPPDATA%\Programs\zerohead-desktop`, and a test must prove that installing and uninstalling leave the data folder untouched.
- **Git.** Company memory needs it, and many people who are not developers do not have it. The first start checks, and offers one button: on Windows it installs Git for Windows, on macOS it opens Apple's own installer. The Linux packages depend on it.

## 4. Signing in

`zerohead tui` already pairs itself on the same computer. The app does the same:

1. It asks the installed program for a one-time code (`zerohead pair --json`, new).
2. It exchanges the code at `/api/pair` and keeps the credential in a file only this user can read.
3. It gives the credential to its window, for zerohead's own address only.

Settings → Paired devices shows one entry, "Desktop app". If it is revoked, the app shows **Sign in again** and does not do it by itself.

## 5. What a web view lacks

| Thing | What the app does |
|---|---|
| Notifications | WebView2 does not implement push, and we should not count on it in the other two. The app gets notices from the server over its own connection (§6) |
| Links to other sites | Always open in the person's browser. Google refuses sign-in inside a web view |
| Attachments and files zerohead serves | Stay in the app or are saved, because the browser is not signed in to them |
| Downloads | Go to Downloads, with a notice |
| Microphone | macOS needs a permission text and an entitlement. Linux has to be tried |
| Service worker | May be missing. The app must work without one, including the reload after an update |

**Security:**

- The page gets no access to Tauri's native commands. The server's page can show words written by agents, so it must not be able to reach the system. Everything native is in the shell's Rust code.
- The window goes nowhere but zerohead's own address.

## 6. Notifications, tray and login

- **Notices.** The server already decides what deserves a notification (`crates/server/src/live.rs`) and only knows how to send it as Web Push. A paired device on this computer gets a second way: the same notices over `/ws` (a new API level). The words, the limits and the settings stay the same, and nothing about it can wake an agent.
- **Clicking** a notice opens the thing itself. Nothing is approved from a notice.
- **Tray or menu bar:** a mark when something needs the owner, then Open, Start at login, Update zerohead, Remove, Quit.
- **Closing the window** keeps the app in the tray, so notices keep coming. The first time, it says so.
- **Quit** ends the app and says that agents keep working in the background.
- Opening the app twice shows the window that is already there.
- Some Linux desktops show no tray. There, closing the window quits the app.

## 7. Removing it

Deleting the app must not leave a service running that nobody can see.

- **Windows:** uninstalling from Settings also removes the service and the server.
- **macOS and Linux:** the system tells the app nothing, so the tray menu and Settings have **Remove zerohead from this computer**. The docs give the command for people who only deleted the app.
- **Data is always kept**, and the last screen says where it is. Deleting it is a separate choice.

## 8. Updates

- **The server** updates itself as today (`plan/10`), and brings the screens with it. Most releases therefore need nothing from the app.
- **The app** has its own version, which rises only when the shell changes. It uses Tauri's updater, with a signing key of its own in the `release` environment.
- **One update for the owner** (2026-12-29): the server's mode (off, notify, automatic) rules zerohead, and the app follows it. `latest/desktop-<system>.json` names the zerohead inside (`zerohead`), and the app takes a new version by itself, with no notice, only once the service runs that zerohead or a newer one, in every mode. In off it looks only when the service changed version.
- **An app newer than the service** asks the service for `update.apply` once per start of the app (`updates::bring_service`), instead of leaving it to the mode. The menu's **Update zerohead** installs a new app the service is ready for, or else opens Settings → Updates and calls `update.apply`.
- **Installers** are built with every zerohead release, so a new download carries the current server.
- A `.deb` or `.rpm` belongs to the system, so there the app says that a new version exists and links to it. A package repository can come later.

## 9. Signing and releases

This part needs the owner, and can take the longest.

| System | What happens unsigned | What is needed |
|---|---|---|
| macOS | macOS blocks a downloaded app until the person allows it in System Settings | Apple Developer Program, 99 USD a year. The iPhone app needs the same account (`plan/53`) |
| Windows | "Windows protected your PC". With Smart App Control on, unsigned programs are blocked outright unless they have a good reputation | A code-signing certificate, see below |
| Linux | Nothing | Nothing |

The owner chose to publish unsigned for now (§11). The rest of this section is for when that changes.

**Windows from Malaysia.** `plan/19` §8 asked whether Microsoft's own service (Azure Artifact Signing, 9.99 USD a month) takes individuals in Malaysia. It does not: individuals must be in the USA or Canada, and Malaysia is not on the list for organisations either. What is left:

| Way | Cost | Catch |
|---|---|---|
| SignPath Foundation | Free for open source | They decide whether to accept us. Every release needs a manual approval, which ends hands-off releases. Windows shows them as the publisher |
| OV certificate | About 150–300 USD a year | Checks who you are, and the key lives in a hardware or cloud vault |
| Microsoft Store | Free signing, worldwide | Needs a package format (MSIX) that may not suit our service. Worth its own look later |

No certificate removes the first warning at once. Reputation grows over several weeks and hundreds of installs.

**The server program is signed too**, not only the app. Smart App Control checks every program that runs, so it can already block today's `install.ps1` installs. On macOS a steady signature should also keep folder permissions from being asked again after each update.

**In the release workflow:**

- Apple's and Windows' signatures change the file, so they come before zerohead's own signed statement, which covers the file's SHA-256.
- They run in jobs of their own. Build jobs still hold no secret.
- New files in the bucket: `zerohead-desktop-<version>-…` and `latest/desktop-<platform>`. The download Worker has to learn the names, or they are not counted.
- One platform failing still does not hold back the others.
- **The updater's key, once, by the owner:** `tauri signer generate` makes a pair. The private key and its password go into the environment `release` as `TAURI_SIGNING_PRIVATE_KEY` and `TAURI_SIGNING_PRIVATE_KEY_PASSWORD`, the public key into the repository variable `ZEROHEAD_DESKTOP_UPDATE_KEY`. Until the variable is set, a release has no desktop app, because an app built without it could never update itself. Keep a copy of the private key: without it no installed app can be updated again.

## 10. Milestones

Each is a branch and a pull request.

| | Contents | Done when |
|---|---|---|
| **0. Try it** | A throwaway window on all three systems. The web app's browser tests in WebKit | We know whether Tauri holds, or switch to Electron |
| **1. Server side** | `service status --json`, `pair --json`, the login shell's `PATH`, a check for Git | The commands pass on all three systems. Useful without the app |
| **2. The app** | `desktop/`: first start, signing in, links, downloads, microphone, Remove | A clean computer goes from opening the app to a working company |
| **3. Being an app** | Notices over `/ws`, tray, start at login | An approval shows up with the window closed |
| **4. Installers** | Setup program, disk image, `.deb`, `.rpm`, AppImage, as test builds in GitHub | Install, use and remove work on all three, with the data kept |
| **5. Release** | Updates of the app, the release workflow, unsigned (§11). Apple's signature when the account exists | A release updates itself to the next one |
| **6. Website** | Download buttons, docs, privacy page. The commands move under "Use a terminal instead" | A person who is not a developer gets through it alone |

**Milestone 0, what came out (2026-12-28): Tauri holds, so far.**

- **The browser tests in WebKit** (Playwright's build for Linux): 95 tests of 19 files, 63 passed at once. Of the 32 others, two fail in Chromium too (`appearance.spec.ts` and one in `chats-server.spec.ts`, broken on `main`). Most of the rest are the tests' own: Playwright adds a style for its screenshots, which the strict policy reports, or they steer the browser in a way only Chromium has.
- **One real fault, fixed:** nobody could scroll back in a chat while a bot was writing. WebKit reports the wheel before it moves the page, and following the end cancelled the move (`useKeptPlace.ts`). It concerned Safari on the hosted app too. By touch on an iPhone it is not tried.
- **Left as they are:** with older messages loading under a fast wheel, a line can jump by about 40 px for one frame. At 200 percent text on a phone, two rows of the bot list are cut. The circle that opens when the theme changes was not confirmed.
- **A real window on Linux** with the versions Tauri 2.13 uses (wry 0.58, WebKitGTK 2.52): pairing by a link works, it is still signed in after a restart, the service worker is there, push is not. It can record voice in every format we use, but it refuses the microphone until the shell answers its question, so the shell has to.
- **Real windows on macOS and Windows**, in GitHub's runners, with the published 0.34.0: both pair by a link, are still signed in after a restart, load the fonts and have the recorder. The Mac recorded from its microphone. Push is missing on the Mac.

**Repository.** `desktop/` is a Cargo workspace of its own. In the main one, `cargo clippy --workspace` would need GTK and WebKit on every Linux machine and in CI.

**Tests.** They use a test service name, a temporary home and a free port, as `scripts/test-install.sh` does. Never the owner's service, his real folders or port 4747.

## 11. The owner's answers (2026-12-28)

1. **Windows signing:** none. The installer is published unsigned.
2. **Apple account:** yes, later. Until then the Mac app has only an ad-hoc signature.
3. **Waiting for signing:** no. All three systems are built and published unsigned.
4. **Staying in the tray and starting at login:** both on, each with a switch.
5. **Git:** a button that installs it on the first start.

What unsigned means for the person, which the download page has to say in plain steps:

- **Windows:** "Windows protected your PC", then **More info** and **Run anyway**. Where Smart App Control is on, there is no such button and the app cannot be installed. Company computers can forbid it too.
- **macOS:** the first opening is refused. Then System Settings, Privacy & Security, **Open Anyway**.

zerohead's own signature on updates stays, on all three.

## 12. Not in this plan

**Moving the phone apps to Tauri.** The owner decided on 2026-12-28 to keep them native.

- They are built, with nearly every screen of the web app. Tauri would replace them with the web app in a frame, which a phone already has by adding the hosted app to its Home Screen.
- What they have beyond that is native: the key in the phone's own key hardware, sealed notifications through Firebase, and the check that an approval is on the screen completely. Tauri has no push of its own for phones, so these parts would be written again as Swift and Kotlin plugins.
- Apple can refuse an app that is little more than a website (App Store rule 4.2).
- What speaks for it is real: every new screen is made twice. If keeping them level costs more than it gives, making the phone apps smaller (chats, Inbox, approvals, tasks) is the cheaper way out.

Also not here: Intel Macs, Windows and Linux on ARM, the Mac App Store, the Microsoft Store, Homebrew and winget, working offline from the server, and a window for a computer elsewhere that runs no zerohead here (the hosted app does that).

## 13. The interfaces between the parts

**What the app asks of the server program** (`crates/cli`). The app always runs the copy it carries for `service install` and `service uninstall`, and the installed one for the rest. Each command prints one JSON object as its last line of stdout. It ends with 0, or with another code and `{"ok":false,"error":"<a sentence for the person>"}`.

| Command | Answer |
|---|---|
| `service status --json` | `ok`, `version` (of the program asked), `service` (`installed`, `not_installed`, `no_manager`), `reason` (why there is no manager, or null), `running`, `ours` (this service's own process holds the port), `answers` (the version that answers at the address, or null), `address` (`http://localhost:4747`), `port`, `home`, `program` (`{path, version}` in the usual folder, or null), `runs` (`{path, version}`, the program that the service runs, or null), `git` (`{found, path}`, as the service would find it; the stub in `/usr/bin/git` of a Mac without the developer tools is not found) |
| `service install --from-app --json` | Puts itself in the usual folder unless the same or a newer version is there, adds the login shell's `PATH` to the one the service has, installs and starts the service, and answers as `status` does |
| `service uninstall --from-app --json` | Removes the service, the installed program, what updates left beside it, and on Windows its `PATH` entry. Answers `ok` and `home`, the data that stays |
| `pair --json --home <home> --port <port>` | `ok`, `code`, `url`, `port`, `expires_in_s` |

`service status --json` opens no database for writing. A test service is named with `ZEROHEAD_SERVICE_NAME` and `ZEROHEAD_SERVICE_RUNTIME`, and the usual folder can be moved with `ZEROHEAD_INSTALL_DIR`, as `install.sh` allows.

**Notices over `/ws`** (API level 84). `notices.listen {}` turns them on for that connection, only on this computer: a session through the relay is refused. From then on the connection gets the install event `notice.posted`:

- An alert: `{"kind":"alert","title","body","navigate"}`, for everything that is sent as an alert by push.
- The live status of a company: `{"kind":"live","company_id","state","title","body","navigate"}`, where `state` is `quiet`, `working`, `needs` or `stopped`. It is sent once for each company at the start, and then when it changes.

**Alerts on or off** (API level 85). The server keeps the choice for each device, and the app and its page are one device, so the page needs no command of the app. `notices.update {"alerts": false}` keeps alerts from every connection of that device, and the live status still comes. `notices.test {}` sends an alert to that device only, and fails when its app does not listen. `notices.status {}` answers `{"alerts", "listening"}`. All three are refused through the relay.

**The app and its page.** The page gets `window.__ZEROHEAD_DESKTOP__ = {version, platform}` and nothing else. With it, Settings → Notifications has **Show notifications** and **Send a test** for the app and offers no push.

**Files of a release.** `releases/<zerohead version>/zerohead-desktop-<zerohead version>-<name>`, with `windows-x86_64-setup.exe`, `macos-aarch64.dmg`, `linux-x86_64.deb`, `linux-x86_64.rpm` and `linux-x86_64.AppImage` as names. `latest/desktop-<system>` (`windows-x86_64`, `macos-aarch64`, `linux-x86_64`) names them in the form of the other `latest/` files. `https://zerohead.app/download/desktop/<windows|macos|linux-deb|linux-rpm|linux-appimage>` leads to the newest one. The updater reads `latest/desktop-<system>.json`.

**Names.** Product `zerohead`, identifier `app.zerohead.desktop`, program `zerohead-desktop`, the carried server `zerohead` (`zerohead.exe`) in the app's resources. On Windows it is installed in `%LOCALAPPDATA%\Programs\zerohead-desktop`.

## Sources

Read on 2026-12-28.

- Tauri: [Windows installer](https://v2.tauri.app/distribute/windows-installer/), [its NSIS template](https://github.com/tauri-apps/tauri/blob/dev/crates/tauri-bundler/src/bundle/windows/nsis/installer.nsi) (the default folder), [Debian](https://v2.tauri.app/distribute/debian/) (`PATH`, the oldest base system), [updater](https://v2.tauri.app/plugin/updater/), [macOS signing](https://v2.tauri.app/distribute/sign/macos/), [capabilities](https://v2.tauri.app/security/capabilities/)
- WebView2: [differences from Edge](https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/browser-features) (no push, no Google sign-in)
- Windows signing: [options](https://learn.microsoft.com/en-us/windows/apps/package-and-deploy/code-signing-options), [SmartScreen and Smart App Control](https://learn.microsoft.com/en-us/windows/apps/package-and-deploy/smartscreen-reputation), [Artifact Signing's countries](https://learn.microsoft.com/en-us/azure/artifact-signing/quickstart), [SignPath's conditions](https://signpath.org/terms)

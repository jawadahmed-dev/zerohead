# 53 — Mobile apps for Android and iPhone

> [Plan 61](61-three-apps-and-sign-in.md) replaces pairing and the web parity list. Phone and desktop now share the screens in `mobile/shared/`.

> **Status (2026-12-28):** the apps have the web app's screens (`mobile/`), up to 0.34.0, and every change of the web app comes to them in the same pull request (`AGENTS.md`). Android gets notifications. Nothing is in a store. The owner chose Kotlin Multiplatform with shared Compose screens. This replaces "Native mobile apps: deferred" in `plan/03`.

## 1. Decisions

| Question | Answer |
|---|---|
| Technology | Kotlin Multiplatform, and Compose Multiplatform for the screens of both. One code base. On an iPhone Compose draws the controls itself, so they are zerohead's and not Apple's. |
| How it reaches the computer | Only through zerohead Connect, as a device like the hosted web app. No protocol change: PROTOCOL.md already has clients that are not browsers. |
| Getting in | A pairing code from the computer first, because it needs no account. Or an account that is there already. |
| Making an account | Not in the app. Accounts are made on the computer. An app that makes accounts also has to delete them (App Store rule 5.1.1), and Connect has no way to do that yet. |
| The device key | Made in the phone's key hardware (Android Keystore, Secure Enclave), for key agreement only. It cannot be read out, also not by the app. The sign-in and the remembered computer keys are encrypted on the phone, and are in no backup. |
| Oldest systems | Android 12 (API 31, the first whose Keystore does key agreement) and iOS 17. |
| Oldest computer | API level 78. An older one is told to update. |
| Look | The web app's two looks (`plan/60`), light and dark with the system or as chosen. The colours are held to `design/tokens.css` by a test. |

## 2. What is built

- **Getting in:** pairing by code, account sign-in, the list of computers, signing out and forgetting. Both remove the phone at the service. The first company or bot can be made on the phone.
- **The channel:** HPKE, framing, pacing, the pinned computer key, reconnecting with the same waits and words as the web app. A request that changes something is never sent twice.
- **The web app's screens:** Today, Team with its chats, Tasks with Every week, the Library, Inbox, Approvals, Runs, agents, Routines, Projects, Spending, Memory, Skills, Connectors, Media, Graph, Views, Activity, search, Quick Capture and the Operator. They follow the web's phone layout and its one look, light and dark.
- **Approvals:** Approve appears only when everything it allows is on the screen (`canApprove`). For an outside action that is every word from `approvals.payload`.
- **Chats:** replies while they are written, threads, the tool and model of a chat, Answer only, files, dictation, and the cards agents show, which are answered in place.
- **Settings:** all five sections. The computer's own settings can be changed from any paired device from API level 80. On an older computer they are read-only. Connect account, starting a pairing code, other computers and company bundles by path stay on the computer.
- **The bots' browser:** a task, a run, the Inbox and a chat lead to it. It has a screen of its own, because the page of a computer needs all of a phone. Two fingers zoom. After taking over, a press is a click, a drag scrolls, and holding first drags something in the page. Leaving the screen ends the picture and not the takeover.
- **Notifications on Android:** the web app's alerts and live status (`connect/PROTOCOL.md` §8.3). The computer seals them for a key of the app's own, Connect hands them to Firebase Cloud Messaging, and only the app can open them. Settings turns them on. A press opens the thing itself, in whichever company it is in. Nothing is decided from a notification.

## 3. What was found while building

- The computer sends one event for what happened, not one for each thing that follows. A new approval is also in the Inbox, and only `approval.requested` says so. The `…Changes` object at the end of each file in `data/` holds these connections and has to stay in step with `web/src/api/events.ts`.
- A computer needs nothing new to reach the app: it seals for whatever key a device gave it. Only the live status got a mark (`Urgency::Status`), so that one and not a hundred waits for a phone that is away.
- Google replaced registration tokens with installation IDs (`fid`) in 2026. The app uses only the new ones.
- Compose 1.13 needs Android SDK 37.1 to compile. The app still targets 36.

## 4. What is next

| Milestone | Contents | Needs from the owner |
|---|---|---|
| 2. Notifications on the iPhone | The same as Android has, through Apple (APNs), with a notification service extension that opens them. | An Apple Developer account with a push key |
| 3. Stores | Store pages, signing, the answers about encryption and privacy, `site/content/privacy.md`, a release workflow | A Google Play account, the Apple account, the upload key |

**Not in the phone apps yet:** dragging an agent to another place or onto another team. The arrows under **Rearrange** (Team tab, and Teams and settings) move it inside its team, and its own page changes the team.

A pull request that changes the web app and leaves something out here says so in this place.

Files picked for a message are dropped when its screen closes.

**Stays on the computer:** updating zerohead (Settings → Updates only reads: no Update now, Check now or mode, the owner's decision of 2026-12-29: a phone updates itself, through the stores later), the Connect account, starting a pairing code, other computers, and company bundles by path. **Belongs to a browser:** installing the web app, its reload notice, keyboard shortcuts, dropping and pasting files. **Belongs to the desktop app:** its own switch for notifications (`notices.*`).

Until milestone 2 an iPhone gets notifications only from the web app on its Home Screen.

## 5. Not checked

- The encryption has had no security review by a person, as everywhere in Connect (PROTOCOL.md §7.7).
- On a real phone (Galaxy S25 Ultra, Android 17) the first version was used for signing in, chats and tasks. The one with all screens was installed over it, kept the sign-in and opened Home. Notifications and answering an approval were tried there too, against a private service and computer. The bots' browser was tried through a real service, computer and Chromium with the app's code alone (`interop:mobile`), and not by hand. The microphone, the pickers, opening files and changing between Wi-Fi and mobile data were not tried.
- The iPhone app was only started in the simulator, in CI. There the device key and the Keychain are checked too. No real iPhone was used.

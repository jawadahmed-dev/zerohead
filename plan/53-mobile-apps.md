# 53 — Mobile apps for Android and iPhone

> **Status (2026-12-27):** the apps have the web app's screens (`mobile/`). Notifications are next. Nothing is in a store. The owner chose Kotlin Multiplatform with shared Compose screens. This replaces "Native mobile apps: deferred" in `plan/03`.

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
| Look | Classic, light and dark with the system. The colours are held to `design/tokens.css` by a test. |

## 2. What is built

- **Getting in:** pairing by code, account sign-in, the list of computers, signing out and forgetting. Both remove the phone at the service. The first company or bot can be made on the phone.
- **The channel:** HPKE, framing, pacing, the pinned computer key, reconnecting with the same waits and words as the web app. A request that changes something is never sent twice.
- **The web app's screens:** Home, Inbox, Approvals, Chats, Tasks and Runs, Team and agents, Routines, Projects, Spending, Memory, Skills, Connectors, Media, Graph, Views, Activity, search, Quick Capture and the Operator. They follow the web's phone layout, in Classic and Alpine, light and dark.
- **Approvals:** Approve appears only when everything it allows is on the screen (`canApprove`). For an outside action that is every word from `approvals.payload`.
- **Chats:** replies while they are written, threads, the tool and model of a chat, Answer only, files, dictation, and the cards agents show, which are answered in place.
- **Settings:** all five sections. The computer's own settings can be changed from any paired device from API level 80. On an older computer they are read-only. Connect account, starting a pairing code, other computers and company bundles by path stay on the computer.

## 3. What was found while building

- The computer sends one event for what happened, not one for each thing that follows. A new approval is also in the Inbox, and only `approval.requested` says so. The `…Changes` object at the end of each file in `data/` holds these connections and has to stay in step with `web/src/api/events.ts`.
- Compose 1.13 needs Android SDK 37.1 to compile. The app still targets 36.

## 4. What is next

| Milestone | Contents | Needs from the owner |
|---|---|---|
| 2. Notifications | Android and iPhone do not take the web's push. Connect has to deliver through Google (FCM) and Apple (APNs), and the computer has to encrypt for the app's own key, so that neither they nor Connect can read a notification. A protocol revision, a Connect migration and an API level. | A Firebase project, and an Apple Developer account with a push key |
| 3. Stores | Store pages, signing, the answers about encryption and privacy, `site/content/privacy.md`, a release workflow | A Google Play account, the Apple account, the upload key |

Smaller things the web app has and these apps do not: taking over a bot's browser, subtask and blocker lines in Graph, and what a hand-off came from in Team's delegation flow. Files picked for a message are dropped when its screen closes.

Until milestone 2 the web app on the Home Screen has notifications and these apps do not.

## 5. Not checked

- The encryption has had no security review by a person, as everywhere in Connect (PROTOCOL.md §7.7).
- On a real phone (Galaxy S25 Ultra, Android 17) the first version was used for signing in, chats and tasks. The one with all screens was installed over it, kept the sign-in and opened Home. The microphone, the pickers, opening files, answering an approval and changing between Wi-Fi and mobile data were not.
- The iPhone app was only started in the simulator, in CI. There the device key and the Keychain are checked too. No real iPhone was used.

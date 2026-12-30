# 61 — Three apps, and signing in instead of pairing codes

> **Status (2026-12-29):** approved by the owner, being built. It comes after 0.41.0. It replaces the web app, the hosted web app, the Tauri app (`plan/55`), the terminal app (`plan/09`) and pairing by code (`connect/PROTOCOL.md` §10). It also reverses `plan/55` §1, which turned down a Kotlin desktop app because it would mean a second full set of desktop screens. With the web app gone, it is the only set.

Sections 1 to 8 are for the owner. The technical part starts at section 9.

## 1. The plan in short

zerohead becomes three things:

- **A desktop app** for Windows, Mac and Linux, rebuilt with the code of the phone apps.
- **The phone apps** that exist today.
- **Commands** (`zerohead …`) for everyday things, and for a computer without a screen.

The background program that runs the agents stays. So does zerohead Connect, which carries encrypted messages between your devices.

Everyone signs in, with Google or with email and password. A new device then has to be approved on a device you already trust. There are no pairing codes any more.

The order: 0.41.0, then sign-in, then a **trial** of the new desktop app that can still be stopped, then the rest of it. The old apps go in the same release (the owner, 2026-12-30: "the webapp goes away right away with this release, no need for intermediary step"). Until then you keep today's app.

**Two things to know:**

1. **iPhone.** The browser is the only way in from an iPhone today. When the web app goes, an iPhone has no way in until there is an iPhone app. Nobody uses zerohead on one now, so this holds nothing up.
2. **The trial is a real decision.** Text selection, long chats and starting speed are where this kind of app can feel worse than a web page. If it does, we stop there. You keep the new sign-in and the current app.

## 2. What is decided, and what I recommend

| Decided by the owner on 2026-12-29 |
|---|
| Three products. The web app, hosted web app, Tauri app, terminal app and pairing codes go. Connect's relay stays |
| ~~An account is required, on every computer. There is no "use without an account"~~ Replaced on 2026-12-30: an account is needed only to use zerohead from another device ("Without an account" in §3) |
| Google, or email and password, with password reset |
| The device that creates the account is trusted at once. Every later sign-in is approved by a trusted device |
| At most 3 trusted devices, meaning devices that can approve others. The free account has at most 3 devices in total |
| A stolen password, a password reset or a break-in at Connect must not by itself open a computer |
| One screen, "Account and devices", with one Remove button |
| A second computer can use the first one, or also run its own zerohead. Moving everything over in one go comes later |
| A full export ships with the first version of the new desktop app |
| No gradual retirement and no support for old installs, but always a working app for the owner |

| My recommendations | Where |
|---|---|
| Sign-in is needed once. Agents and the desktop app keep working when Connect or the internet is down | §3 |
| The email address is confirmed before an account can be used | §3 |
| Signing out keeps the data, locks the app, and asks about the agents | §3 |
| Both screens show the same number, and both ask you to compare it | §3 |
| A recovery code, shown when the account is made | §4 |
| Deleting the account never deletes anything on a computer | §3 |
| New features go only into the Kotlin code from the start of this work. The web app gets fixes only | §13 |

## 3. Signing in

### The first time

1. Install zerohead and open it.
2. Choose **Continue with Google**, or type an email address and a password.
3. With email, type the 6 digits we send you. This proves that the address is yours.
4. Save your **recovery code** (§4).
5. zerohead sets itself up and opens.

This device is now trusted. It may be a phone: then the app says to install zerohead on a computer next, because phones cannot run agents.

### The next device

1. Sign in on it. It says: "Approve this computer on Pixel 9 or Office PC."
2. Your trusted devices get a notice: "New sign-in: Laptop, Windows. Is this you?"
3. Both screens show the same 6-digit number. If they match, press **They match** on both.
4. Done. The new device sees your computers by itself.

You type no code. The number protects you if someone else signs in at the same moment, or if our own service is broken into. **This was not me** refuses the device and offers to change the password.

When you approve, you can also tick **This device may approve others**. It is off by default.

### Trusted devices, and the limit of three

- A **trusted device** can approve other devices, remove them and make a new recovery code. There are at most 3. The first one is the device that created the account. A trusted device can give this right to another one, or take it back.
- An **approved device** can use everything on your computers. It only cannot let others in.
- The **free account has 3 devices in total**. A phone counts as one. So does a desktop, also when it runs its own zerohead, and so does a computer without a screen.

**Only devices count, never connections.** An example:

| Device | What runs on it | Counts |
|---|---|---|
| PC A | The app and its own agents | 1 |
| PC B | The app and its own agents. It also opens PC A | 1 |
| Phone | The app. It opens PC A and PC B | 1 |
| | **In total** | **3 of 3** |

Each of them can switch between PC A and PC B. The limit belongs to your account, not to each computer, so the phone is not counted again at every computer it opens. zerohead in WSL and the Windows app on the same PC are one device, also when one of them was there first. A second phone would be the fourth.

**A fourth device** says: "Your account has 3 devices, the most it can have. Approve this one on a trusted device and choose which one it replaces." The trusted device lists the three, and the swap is one step. The new device cannot remove anything itself, because a stolen password must not be able to throw you out. There is no upgrade button until there is something to buy.

**Your own account** is not locked out. The limit is checked only when a device is added, so having more changes nothing for the ones you have. The entries from old sign-ins and codes go away when each device signs in the new way. As a safety net, your account is put on the existing `unlimited` plan before the limit changes. The limit of 3 trusted devices holds for you too.

Paid plans can stay undecided. They would only change a number.

### Setting up a second computer

After the approval, PC B asks one question:

> **Where are your agents?**
>
> **Use Office PC.** Your agents keep working there, and you see and steer them from here. Office PC has to be on.
>
> **Also run zerohead on this computer.** This computer gets its own agents and companies, beside those on Office PC. You switch between the two at the top left.
>
> *Do you have a saved file? Set up from it.*

- With the first choice nothing runs in the background on PC B, except the app itself for notices.
- You can add the second later, in Settings.
- If the account has no computer yet, there is nothing to choose, and zerohead sets up this one.
- "Move everything from Office PC to this computer" is built later (§6). Until then it is not shown.

### Without an account

The owner's idea of 2026-12-30: "the account should only become necessary if the user wants to use connect". It replaces "an account is required" everywhere in this plan. The background program never needed one. Only the desktop app's first page did.

**The first start shows the sign-up form** (the owner, 2026-12-30), with **New account** chosen, **I have one** beside it, and one small button under it: **Skip sign-up**. It is a plain text button, and nothing asks "are you sure".

- **Skip sign-up** is kept on this computer, so the form comes once and never again by itself. It leads to **Set up zerohead here** and **Open a saved file**. Whoever has the agents on another computer goes back to the form from there.
- **A zerohead that is on this computer already**, also one from before accounts: the new app shows the same form once. After the skip it opens at once. Its agents go on working meanwhile, whatever is pressed.

**After that first form an account is asked for only where it is of use, and never by itself:** to open this computer from a phone or another computer, to open another computer from here, and for what reaches this computer through Connect (WhatsApp, events from Composio). Each place says in one sentence why, with one button to sign in. The way there is also in Settings and in the menu with the name of the computer. After an account was made here, this computer is in it without another question. With an account that had devices before, the question of today stays.

**A phone always needs one**, because it only shows what a computer does.

**Signing out** no longer locks the companies away from the person at the computer. After it the app shows the form again, with **I have one** chosen and the same small button to go on without an account. If the agents were stopped, going on asks whether they may work again. The same holds after the account was deleted. **A computer that another device removed stays locked until somebody signs in**, without the small button, because that is what one does with a lost or sold computer.

Nothing changes for accounts, devices, approvals and the recovery code. Without an account only this computer's user can open zerohead, as before.

### Without the internet

You sign in once. After that:

- Agents, routines and the desktop app on that computer work without Connect and without the internet, as far as the AI tools themselves do.
- A sign-in that runs out, a changed password or an outage never stops an agent.
- Only this needs Connect: reaching another computer, approving or removing devices, and changes to the account.

### Signing out

**Sign out this computer** first asks: "Your agents are still working. What should they do?" **Stop them and sign out**, or **Sign out and let them work**.

- Your data stays. The app locks until you sign in again, and the computer leaves your account.
- Locked does not mean encrypted. Whoever can use your Windows, Mac or Linux user can read the files.
- Signing in again needs an approval, like any new sign-in. Someone at the computer can still reach what is stored on it.
- On your only trusted device it also says: "You will need your recovery code to get back in", and offers to make a new one first.

### Deleting the account

Settings → Account and devices → **Delete account**, on a trusted device, after signing in once more. It says what goes (the account, the list of devices, our copy of your email address) and what stays: everything on your computers. It asks whether agents on your computers should stop.

A computer whose account is gone keeps its data. The app says: "The account of this computer no longer exists. Sign in with another one." You then confirm **at that computer** that the new account may use what is on it. That is never automatic.

If the account disappears without an order signed by one of your trusted devices, the computer treats it like an outage. A break-in at Connect can therefore not stop your agents.

### The screen "Account and devices"

It replaces Remote access, Pair a device, Other computers, Paired devices, and the cards Connection and This device.

- **Your account:** email, how you sign in, **Change password**, **Recovery code** ("saved on 29 December" or "not saved yet").
- **Devices, 2 of 3:** each with its name, when it was last seen, "This device", "Can approve others" and "Runs agents". One button: **Remove**.
- **Waiting for you:** a new sign-in to approve.
- **Sign out this computer.**
- **Advanced:** service address, computer ID, **Delete account**.

Removing a computer that runs agents asks: "If it comes online again, should its agents stop?" The answer yes is chosen already, because this is what you want for a lost or sold computer. We cannot delete the files on it.

### Computers without a screen

`zerohead sign-in` prints an address and a short code. You open the address on another device, sign in, and approve as above. The code only says which sign-in this is. It lets nobody in without the approval.

## 4. Getting back in

**The recovery code** is 30 letters and digits, shown once when the account is made, with **Save as a file**, **Print** and **I will do this later**. If you skipped it, the app reminds you after a week, and always before you sign out or remove zerohead. We never have it and cannot send it to you.

| What happened | What you do |
|---|---|
| New computer, and you still have a trusted phone or computer | Sign in and approve it there |
| All trusted devices are lost, and you have the code | Sign in, type the code, tick the devices you lost. The new device takes their place, also when the account is full. The old code stops working and you get a new one. Every remaining device gets a notice |
| All trusted devices are lost, and there is no code | Sign in and confirm by email, then **Start again**. You get a new, empty list of devices. **Your old computers do not accept it.** Someone has to sit at each one and press **Trust the new list** |
| The old computer is dead, stolen or was wiped | It stays in the list as "last seen 3 weeks ago" until a trusted device removes it |

**Start again** waits 7 days (the owner, 2026-12-29; it was 24 hours) if another device of the account was seen in the last 30 days. Every device and your email get a notice, and each trusted device can stop it. You can use zerohead on the new computer in the meantime. It just cannot see the others.

**Three things that sound alike:**

| | What it gives back | What it does not do |
|---|---|---|
| **Forgot password** (we email 8 digits) | Your sign-in | Approve a device |
| **Google's own account recovery** | Your Google account, and so your sign-in | Approve a device. We have no part in it |
| **Recovery code** | A trusted device | Replace the sign-in. You need both |

## 5. Your data: saving it, and taking it along

**What happens to your data today when zerohead is removed: nothing is deleted.** I checked each way in the code:

| How it is removed | Today |
|---|---|
| Windows, in Settings → Apps | The background service, the program and the app's sign-in go. The data stays |
| **Remove zerohead** in the Mac or Linux app | The same |
| Mac app dragged to the Bin; `.deb` or `.rpm` removed; AppImage deleted | Only the window goes. **The background service and the agents keep running** |
| `install.sh --uninstall`, `install.ps1 -Uninstall` | The service and program go. The data stays |

**Today's company bundles are not a full copy.** They leave out chats, tasks, runs, costs, attachments, notes and people, connected apps, keys and folders. They are templates, and stay that.

### Save everything to a file

New in the first version of the new desktop app: **Settings → Save everything to a file…**

- **In it:** all companies with their agents, teams, chats, tasks, history, costs, routines, memory, skills, attachments, the agents' own folders and settings, and the keys of connected apps.
- **Locked with a password** you choose, because it holds keys and private words. When you choose it, the app says: "We cannot open this file without the password. If you forget it, the file is lost." You type it twice.
- **Works while agents run:** it lets running work finish, or you stop it. New work waits until the file is written. The app shows how large the file will be and how long it has to go.

**It cannot take along**, and says so on the last page with a list for your case:

- The sign-ins of Claude Code, Codex and the other AI tools. You sign in again on the new computer.
- Project folders outside zerohead's own data. The list shows each one with its path. Copy them yourself, or get them from Git again.
- Websites the agents' browser was signed in to.
- Some app connections, which ask you to sign in again.

### Set up from a saved file

On the first screen of a new computer, or in Settings of one that has no companies yet. Choose the file and type the password. Then:

1. Everything is there, and **all agents and routines are on hold**.
2. A checklist: which AI tools to connect, which project folders to choose, which apps to sign in to again.
3. **Start my agents here** asks: "Is zerohead still running on Office PC? Then the same work would be done, and paid for, twice." When Office PC next comes online with the same account, it notices that its companies now run elsewhere, puts its agents on hold and says so.

### Changing computers until the move exists

| You can | You cannot |
|---|---|
| Keep Office PC on and use it from the new computer | Move everything over with one press |
| Save everything on Office PC, and set up the new one from the file. This also works between Windows, Mac and Linux | Get anything back from a dead disk without a saved file. Then the companies are gone |
| Start with new companies on the new computer | Join the companies of two computers into one zerohead |

### Removing zerohead

**Remove zerohead from this computer…** in the app: "Save everything to a file first?", then **Remove**. It also takes the computer off your account, stops the service, and says where the data stays. **Also delete my companies from this computer** is a separate choice that is never ticked for you, and asks once more if no file was saved.

- **Windows:** the uninstaller opens this same screen. A silent uninstall asks nothing and keeps the data.
- **Mac and Linux:** the system does not tell an app that it is being removed, but the background service can see that its app is gone. It then:
  1. starts no new work at once;
  2. waits 10 minutes, in case the app is only being moved, updated or installed again;
  3. stops the agents, removes itself and its program, and says so in a system notice: "zerohead was removed. Your companies are still in …".

  The data stays. Whoever installs the app again finds everything as it was. This only happens where the app set up the service, never for an install by command.

**Saving by itself** (every night, to a folder you choose, which can be in OneDrive or on a USB disk) comes right after the first version, with the same file. I do not recommend keeping copies in Connect for now. The storage is cheap: 3.5 GB is about 6 US cents a month at Cloudflare's price from 2027. But we would then hold everyone's companies, even if locked, with the privacy, deletion and abuse questions that brings.

## 6. Later: moving to another computer in one go

Built after the old apps are gone. The person picks **Move everything from Office PC to this computer**. The new computer fetches it directly and encrypted, checks it, and takes over. Office PC keeps its copy and stops working on it.

§12 has the design, so that nothing built before gets in its way. What it adds to the saved file is comfort: no file to carry, and no password.

## 7. The new desktop app

**What moves over.** The phone apps already have nearly every screen, 36,000 lines of shared code. The rules, words, requests and encryption can be used as they are. What a desktop adds is mostly around the screens: a sidebar, chat and panel side by side, keyboard, dragging, pasting, and text you can select.

**The trial** has Today, one chat, Tasks and the sidebar, as a second app beside yours, on Windows. I measure both apps on your PC, five times each, and you use it for real work:

| | Stop if |
|---|---|
| Start until Today can be used | It takes over 3 seconds, or over 1 second longer than now |
| Memory after an hour, with everything the app starts | Over 150 MB more than now |
| Download | Over 250 MB (the owner, 2026-12-30: size matters less than a smooth and fast app) |
| Typing in a chat of 2,000 messages | You notice a delay, or it is over 50 ms |
| Selecting and copying text | You cannot select across paragraphs of a message, or copying loses the text's structure |
| Scrolling back in a long chat while a bot writes | The text jumps |
| Your own feeling after two days | It is worse than now |

The numbers are my proposal. The first two come from comparing, so I measure your current app before I build.

**If it fails**, I say so with the numbers. Choices then: fix what is wrong and try once more, or keep the current desktop app and the web screens in it, with the new sign-in.

## 8. The owner's answers (2026-12-29)

1. **Two computers that both run agents can open each other:** yes. The price is that a computer that is taken over, for example by an agent that was tricked, can reach the other one. A computer without a screen only lets others in and opens nobody.
2. **Apple Developer Program:** yes, and building does not wait for it. Until it is there, the Mac app has only an ad-hoc signature, and there is no iPhone app.
3. **His own zerohead stays inside Linux on Windows (WSL).** The new Windows app uses it directly, without the internet. This has to work in the first trial.
4. **When signing out, "Stop them" stands first.**

He also asked why screen readers matter. They are how blind people use an app. Nobody needs them in zerohead today, so they are no reason to stop the trial. Buttons and fields still get proper names, because that costs next to nothing and the tests find them by these names. The keyboard has to work everywhere in any case. What is not supported: Linux, and Windows until its Java helper is turned on. `PRODUCT.md` has to say so at the changeover.

**What only you can do**, and when:

| What | Needed for |
|---|---|
| Later, when you like: a Google Cloud project with a sign-in page: app name, support email, links to the website and the privacy page, and zerohead.app confirmed as yours. Your Firebase project can be used | Google sign-in. It is built before that, and its button stays off until the project is there |
| Resend: done, all four settings are in Connect | Every sign-up. Email becomes essential |
| Windows signing: nothing new. It stays unsigned as you decided in `plan/55` §11 | – |
| Register as an Android developer at Google. From 2027 Android checks this worldwide, also for apps from a website | The Android app |
| Someone who knows encryption, to read §10 before other people rely on it | Before advertising it |

---

# Technical part

## 9. What is there today

### Checked claims

- **Password reset and Google sign-in do not exist.** `connect/src/auth.ts` turns on `emailAndPassword` and nothing else: no `sendResetPassword`, no `socialProviders`, no email verification. There is no route to delete an account, and `site/content/privacy.md` asks people to write to support.
- **Sign-up exists only in what is being removed:** the hosted app, `PairDeviceCard` and the terminal app. The phones and `/device` only sign in.
- **A stolen password opens a computer today.** `PROTOCOL.md` §7.7, "Account compromise", says so: it can register a new device, and the computer accepts any device with a valid pass (§7.3 pins a key only for a device ID it knows).
- **The computer's key is trusted on first use** (§9.2), from Connect.
- **Limits exist:** `plans.max_computers` and `plans.max_devices`, both 1 on `free`. They are checked inside the `INSERT` (`connect/src/db/repository.ts`), and answer `plan_limit_exceeded`. Devices paired by code are not counted and have their own limit of 8. There is a plan `unlimited`.
- **Sessions:** Connect sets no lifetime of its own, so Better Auth's default applies. A phone signed in with an account depends on that session for every connection. A computer does not: it keeps its credential and gives the session back.
- **The owner's zerohead runs in WSL:** the machine this was written on has its service unit and its data folder (3.5 GB of companies) there.
- **An agent that may run commands is already as powerful as the owner on its computer.** It can run `zerohead pair`, or read a token file. This plan does not change that (§10, "What this does not protect against").

### Screens

"Same" means the phone has the functions, laid out for a phone. The comparison was by request names and by reading both sides, not line by line.

| Web screen | Phone | What the desktop still needs |
|---|---|---|
| First start, templates, import | Same | Dropping a file on it |
| Today | Same | Wide layout |
| Inbox, Approvals | Same. One text sends people to the web app (`ON_THE_WEB`) | List beside detail. That text and case |
| Tasks: list, board | Same. Cards move by a menu | Dragging cards, adding in a column |
| Tasks: every week | Same, days below each other | 7 columns |
| One task | Same, but no `/` commands when writing, no "Links", plain diffs | History beside the answer, dropping and pasting files |
| Runs, one run | Same. The raw log does not follow the newest line | A log that follows, table columns |
| Chats, threads, bot panel | Same. No kept draft and no outbox | List, chat and panel side by side. Enter sends. Drafts survive a restart |
| Team, one agent | Same. Order by buttons, edits in sheets | Dragging, editing in place |
| Memory, skills | Same, without coloured diffs and search highlights | Those, a wide editor, a warning about unsaved text |
| Library, media, documents | Same. Everything but pictures opens in another app | Grid, viewer with next and previous, PDF and text preview (later: until then the system's app) |
| Graph | Same, circles of one size | Wheel, hover, keyboard, dragging circles, size by links |
| Views, projects, routines, activity, spending | Same | Real tables, better time and zone fields |
| Connectors, triggers | Same | Local return after signing in to an app |
| Search and Operator (Ctrl+K), Quick Capture | Same. Operator plans show raw data | Arrow keys, readable plans |
| The agents' browser | Same, by touch | Mouse, wheel, real keys, beside a task |
| Old chats | Read and delete | None |
| `/assistants`, writing in old chats, `/pair` | Not there | Not carried over |

| Settings | Phone | Desktop |
|---|---|---|
| Updates | Reads only | All: check, update, mode |
| Notifications | Android push | `notices.*` over the local connection |
| Pair a device, Remote access, Other computers, Paired devices, Connection, This device | Partly text only | Replaced by Account and devices |
| News by email | Not there (hosted app only) | New, in Account and devices, also on phones |
| All others | Same | Save dialogs instead of the share sheet |

**Keyboard, mouse and window** (from `web/src`, none of it is in the phone code): Ctrl/Cmd+K, quick capture (Ctrl/Cmd+. and C), Ctrl/Cmd+1 to 4 in the model picker, Enter and Shift+Enter, Ctrl/Cmd+Enter in forms, the slash menu's keys, Alt+arrows to reorder agents, arrow keys on panel edges and in the graph, Esc everywhere; dropping files in five places; pasting files; the board and the team by dragging; two panel edges to drag, with a remembered width; the unsaved-text warning; the reading place in a chat (`useKeptPlace`) and on going back (`useKeptScroll`); window title and badge; links to a place in the app. There is no collapsible sidebar and no context menu today. Finding text on the page is the browser's own, so the new app needs a find in a chat and in a page of its own.

**Only in the terminal app:** using zerohead without a browser, which the commands take over. The website also tells people to create script and web-service agents there, because no other app offers it. That moves to a command. Its client for the local connection is used by `zerohead tracker` and has to move first.

**Only in the Tauri app** (`desktop/src`): the setup steps, repair, Git, the login shell's `PATH` (mostly in `crates/cli/src/app.rs` already), "another zerohead answers here" (WSL), tray and its amber dot, notices, start at login, one window only, remembered size, downloads, the microphone question, updates of the app, and Remove.

**Only as a web page:** opening zerohead on any computer without installing anything. This is lost.

## 10. Sign-in and trust

### Parts

| Part | Has | Role |
|---|---|---|
| **App** (desktop or phone) | A device ID, an agreement key (P-256, as today) and a **signing key** (P-256, new) | A client. Can be trusted |
| **Host** (the background server) | A `server_id` that belongs to the data, a host key, a `computer_id` and credential at Connect | Runs agents. Never approves anything |
| **Trust list** | A chain of signed entries, one per account | Says which apps and hosts belong together |
| **Connect** | Accounts, limits, the relay, a copy of the list | Carries. Cannot sign |

**The desktop app is a device of its own, like a phone, and the server is a host.** They are two identities also when they are on one computer. The alternative was to let the local server hold the app's identity and carry it to other computers, as `remotes.*` does today. It would leave PC B with a server even when it only uses PC A, and tie a server to its computer, which the later move must not have. The shared Kotlin code already speaks the relay protocol on the JVM, so this also lets `remotes.*`, the proxy and `connect-remotes.json` go.

### The trust list

An append-only chain. Each entry is a byte string with a fixed encoding, the hash of the entry before it, and an ES256 signature under the label `zerohead-trust-v1`. Verifiers check the bytes they received and never re-encode them.

| Entry | Signed by | Effect |
|---|---|---|
| `start` | The first device | Its keys, the recovery public key, the account ID, the service's address. Its hash is the list's ID |
| `device` | A trusted device | Adds an app with both keys and `may_approve`. May remove another one in the same entry |
| `host` | A trusted device | Adds a server: `server_id`, host key, `computer_id`, `epoch` |
| `right` | A trusted device | Gives or takes `may_approve` |
| `remove` | A trusted device, or the device itself | Removes an app or host. For a host: whether its agents stop |
| `recovery` | A trusted device | A new recovery public key |
| `recover` | The recovery key | Adds one trusted device, removes any others, and sets a new recovery key, all in one |
| `close` | A trusted device | The account is being deleted, and whether agents stop |

**Rules every verifier applies** (Rust, Kotlin, and Connect as a check):

- An entry is valid only if its signer had the right at that point of the chain.
- An entry that would leave more than 3 devices with `may_approve`, or none, is invalid. **This is how computers enforce the limit themselves.** A host is not a device and does not count here.
- The recovery key is made from the code's 30 characters (150 random bits) with HKDF, on the device. Only its public half leaves it. The ID of the list's first device is mixed in, so that Connect cannot use the public half for a list of its own that the code would fit. `recover` is the only entry it can sign. It must remove enough devices to keep the limit of 3.
- A host or app keeps the list's ID and the newest entry it has seen, and only ever moves forward along one chain. A second branch is refused and shown as a warning.
- Connect adds an entry only if it follows the newest one (compare and swap). The loser of two entries at once signs again.

**The limit of 3 in total** is Connect's. In the same transaction as an entry it counts installations: every computer in the list, plus every app that has none. So an app and the zerohead beside it are one (`computers.attached_device_id`), and each further computer of the same app is one more: otherwise one app could bring in any number. An app that comes later to a computer with a zerohead joins it with a `host` entry that changes only the `app`, after that computer has told Connect that the app is on it (`PROTOCOL.md` §18). `plans.max_devices` becomes the total, 3 on `free`. `max_computers` stops being checked. `GET /v1/me` answers `usage.devices` and `plan.max_devices` as before, plus `usage.trusted` and `max_trusted`. The error stays `plan_limit_exceeded` with `resource: "device"`. An entry that swaps devices passes on a full account. An account over the limit can swap and remove, and not add.

### What a host checks

`PROTOCOL.md` §7.3 step 4 is replaced. After the pass has been verified (§5.2 unchanged), the host requires that `pkS` belongs to an app that is in **its own copy** of the list and not removed. Otherwise it closes with `4401 device_not_approved`. The pass alone never opens a session.

- The app sends the hash of its newest entry inside the encrypted channel. If the host is behind, it takes the missing entries from the app. So Connect cannot hide a removal from a host for longer than until one honest device connects. If two entries claim the same place, the host accepts from afar only devices that both versions have, until someone at the computer chooses.
- A removal also goes directly to every host the remover can reach.
- An app takes the host's key from the list, not from the pass's answer (§9.2). Trust on first use is gone for hosts.
- Entries need no expiry date. A host that was off for a year verifies the chain from where it was.
- A host that has a list never goes back to the old rules.

### Approving a device

1. The new device N signs in and asks to join. It sends Connect a commitment `H(keys of N, random)`.
2. Each trusted device gets a notice. One, T, opens it and sends its own random value, the list's ID and the newest hash.
3. N reveals its keys and random value. Both compute the number: 6 digits from the hash of everything exchanged. Because N committed first, Connect gets one guess in a million for each try and cannot search for a match.
4. Both people press **They match**. T signs `device`. N verifies the chain up to that entry and keeps its ID. For a desktop that runs its own zerohead, T signs `host` in the same step.

**N has to confirm too.** Without it, a broken Connect could show a new computer a false list, "approve" it, and the attacker would own the new computer.

A request lives 10 minutes. There can be one at a time per account and 5 an hour, so nobody can be worn down with requests. On a phone, approving asks for the fingerprint or the screen lock (the signing key in the Android Keystore or Secure Enclave needs it). On a desktop it asks for Windows Hello or Touch ID, in the first version (the owner, 2026-12-29). Where there is neither, as on Linux, it asks for an approval password that the person chose. On a phone the sandbox holds the key away from other apps. On a computer it stops silent signing from the file alone, though another program running as the same user can still tamper with the app, log keys, or prompt the person itself (see "What this does not protect against").

### First trust, and the owner's account

- **New account:** the app makes its keys, the recovery key and `start` itself, and sends them with the confirmed sign-up. Connect accepts `start` only for an account that has none, or after **Start again** (§4).
- **Email first.** `start` needs a confirmed address. An existing account is asked for it at this step, and today's sign-in keeps working until then. Without this rule someone could register your address, wait until you sign in with Google, and be the "trusted device" that your new computer asks. An account that was never confirmed is dropped when its real owner signs in, and Google is linked only to a confirmed account.
- **The owner's account exists already, with no list.** A password must not be enough to write the first entry there. So for an account from before the change, Connect accepts `start` only together with the credential of a computer that is already linked (`zhc_…`), and the server gives it out only to a local session. The steps for his PC:
  1. Update to the release with the new sign-in. Nothing changes yet.
  2. Run `zerohead sign-in` where zerohead runs. It uses the existing link, asks for the sign-in and the email digits, and writes `start` with this computer as the first trusted device and host. It shows the recovery code. A command is fine here, because this step exists for one person and the new desktop app does not yet.
  3. Sign in on the Android phone and approve it there, with **may approve**.
  4. When the desktop trial comes, approve it on the phone. The desktop app then takes the trusted place. Until then the command line keeps a device identity of its own for this one purpose, apart from the host's, and gives it up here. It is the only time a command can approve.
- From step 2 on, that computer makes no more pairing codes and accepts no new device without an entry. Devices it knew before keep working and are shown as "From before", with Remove, until the old apps go. The local web app, the Tauri app and the terminal app on the computer itself do not use Connect and are not affected.

### Signing in

- **Sessions are only for signing in and account changes.** A device gets a credential of its own when it is approved, as paired devices have today (`zhd_…`), but for the account and not for one computer. It gets passes, reads the list and sends push addresses with it. It does not expire and ends with the device. That is what makes "sign in once" true for phones too. A password reset ends all sessions and touches no device.
- **Codes in emails, not links:** 6 digits for confirming and 8 for a reset, 10 minutes, 5 tries, limits per address and per network. Typed into the app, so no web page and no app links are needed for them.
- **Google goes through Connect.** The app opens the system browser at Connect, Connect does the exchange with Google, and the browser comes back with a one-time code that only works with a secret the app kept (PKCE).
  - Desktop: back to `http://127.0.0.1:<port>`, which the app opens for this. Phones: Custom Tabs with a verified link on Android, `ASWebAuthenticationSession` on the iPhone. Never a web view, which Google refuses.
  - The way back is bound to the same device on purpose. A sign-in that is finished on another device could be started by someone else and sent to you as a link.
  - The app holds no Google ID or library. One Google client of the type "Web application" is enough, also for people who run Connect themselves. Its secret is a Worker secret.
  - Scopes: `openid email profile`. Google's tokens are dropped after the sign-in: only the stable user ID, name and email address stay.
- **Without a screen:** today's device-code flow on `/device`, with a Google button, and then the approval. The number appears in the terminal.
- **App Store:** an app that offers Google must also offer a sign-in that can hide the email address (rule 4.8). In practice that is Sign in with Apple. It is part of the iPhone stage.

### The local connection

The app on the same computer reads an access file that the server writes for the same user only (0600, or an access list on Windows) and logs in with `auth.login`, as now. `/api/pair`, the table `pairing_codes` and `zerohead pair` go. The server refuses owner calls until it has an account. **An install that has companies keeps running its agents and routines without one**, and only the app asks for the sign-in.

**WSL:** the Windows app cannot read a file inside Linux. It asks the zerohead there with `wsl.exe` for access, once, and then talks to `localhost`. Without this, the owner's PC would reach itself through the internet. A Windows user who can start `wsl.exe` can read those files anyway.

### What Connect is still trusted for

| It can | It cannot |
|---|---|
| Refuse service, or delete accounts and its copy of the list | Add a device, or make one trusted |
| Delay a new entry, also a removal, until an honest device connects | Hide it for good once an honest device has reached the computer, or make a computer go back |
| See names of devices, when they connect and how much they send | Read what they send |
| Say wrongly who is signed in | Open a computer with that |
| Receive the outside events of `PROTOCOL.md` §12 before it seals them | Read what is sealed |

Installers and updates come from another place and carry their own signatures. Whoever controls those controls everything, as with any program.

### What this does not protect against

- **An agent that can run commands** can read the desktop's keys, because it is the same user. So whoever has *any* approved device, also one that may not approve others, could make an agent on a trusted desktop hand over its key. Removing that device is then not enough, and the page for removing says so: "If someone else may have used it, also renew the trusted computers it could reach." On a trusted desktop it could approve a device for all your computers. Today it can reach its own computer and the ones remembered there. Windows Hello, Touch ID or the approval password stop this from happening silently. Such a program can still show a prompt of its own, or change the app. Approving on a phone is therefore the safer place, and a second desktop is not trusted by default. No tool of an agent can approve or sign anything.
- **A stolen, unlocked trusted phone** can approve and remove. The fingerprint slows that down. The removal page lists the devices it approved, so they go in the same step. If it was the only trusted device, its thief can also stop **Start again**. The recovery code beats that only if the thief has not made a new one first, which on a phone needs your fingerprint or screen lock. Otherwise it takes a new account and **Trust the new list** at each computer. This is the strongest reason to save the code or to trust a second device, and the app says so while there is only one.
- **Someone at the computer**, signed in as you, has everything.
- **The recovery code and the sign-in together** open everything. That is their purpose.
- Everything in `PROTOCOL.md` §7.7 about a stolen host key stays true. **The design has not been reviewed by a security expert**, like the encryption below it.

### Threats, one by one

| Attack | What stops it |
|---|---|
| Stolen password, or a password reset by someone who reads your email | No approval, so no session with a computer |
| Stolen password and "I lost everything" | It also needs a code from your email. Then it is a new list, which existing computers refuse. Your devices are told and can stop it. If nobody does, a device you add later would be asked to join that list: its screen names who approves, and you press **They match** only for a device of yours |
| Connect is broken into and adds a device | The entry has no valid signature |
| Connect swaps keys during an approval | The numbers differ |
| Connect sends an old list | Devices and hosts only move forward |
| Someone fills your account to lock you out | Adding needs an approval |
| Someone deletes your account with a password | Needs a trusted device. Without one: a code by email, then 7 days in which each device can stop it |

### Protocol and database

- **`PROTOCOL.md` revision 7** (A1 and A2 used 6): a new section for the list and approvals. §2, §3, §4.2, §4.4, §5 (only who may ask for a pass), §7.3, §7.7 and §9.2 change. §9.3's owner rules lose `connect.account`, `connect.pair_start` and `remotes.*`, and gain "only a local session may attach this server to an account, trust a new list, or restore". §10 goes. §10.5 forbade a device from afar to let others in. That is now allowed for trusted ones, and the removal page covers the case it was about. §8.1's browser push goes, §8.3 stays.
- **Connect:** a D1 migration for the list, approval requests, `devices.sign_public_key`, one row for each key, `computers.attached_device_id`, and `plans`. The table `pairing_attempts` and its helpers stay, because email limits use them.
- **Server:** an instance migration for the list and the account, and a new API level. No company migration.

### The public source

- Anyone can build zerohead or change it. The account rule is how our builds work, not a lock, and the docs say that.
- The service's address stays a setting: `ZEROHEAD_CONNECT_URL` for the server and commands, a build setting on phones, and **Advanced** on the sign-in page of the desktop app. A list belongs to one address. Changing it means a new account and, on the computer, a confirmation.
- A Connect of one's own works without Google and without email. The Google button is off when no client is set (`GET /v1/sign-in-options` says so), as it is on ours until the owner's project is there. Sign-up without a confirmed address needs `ALLOW_UNCONFIRMED_EMAIL=1`, which our deployment refuses.

### Tests without the real service

- Test vectors for the list and the number, in `connect/protocol/vectors/`, checked by Rust, Kotlin and TypeScript. They include entries that must be refused.
- Rust: `zerohead_link::testing::FakeService` learns accounts and the list. Server tests start with an account made in memory.
- Connect: its Workers tests, with a stand-in for Google on loopback and the existing `RESEND_API_URL`.
- Kotlin: the existing test computer and `MemoryPlatform`. `interop:mobile` runs the whole flow against a local service, and gets a desktop client.
- Whatever makes tests possible is a Cargo feature that `scripts/check-release-features.sh` refuses in a release. No test and no CI job contacts Connect, Google or Resend.

## 11. The export file

**Contents** (sizes from the owner's installation, 3.5 GB in all):

| In | Out |
|---|---|
| `instance.sqlite` and each `company.sqlite` (20 MB) | `connect-link.json`, access files, push addresses, device lists |
| Memory repositories, bot files, personal skills | Search indexes, which are rebuilt |
| Attachments (81 MB), run logs (34 MB), old chats | The managed browser's profile (87 MB): its cookies belong to one computer |
| Agents' own folders, `companies/<id>/agents/` (3.2 GB) | `node_modules`, `target`, `.venv` only with a package, build or environment marker. The last page names each |
| `connector.key`, so sealed keys still open | Voice programs and models, updates, `tmp`, logs of the service |
| `server_id` and `epoch` | The host key. A restored server makes a new one |

- **Format:** a tar of files and folders with a manifest (format version, zerohead version, system, computer, date, companies, `server_id`, epoch, SHA-256 of each file), encrypted with the Rust [age](https://age-encryption.org) library (`crates/backup/src/lib.rs` records the review). Choose at least 12 characters. `backup.suggest_password` makes six groups with 120 random bits. The encrypted file alone may be on a disk without private file permissions. Check space first, write beside the destination, read back to authenticated EOF, publish without replacing another file and sync the folder on Unix.
- **Consistent:** hold `export` waits for runs, or stops them on request. Only a process holding `server.lock` may clear an abandoned export and sweep its private `.saving-*` folders. SQLite's backup API copies each database including changes in the journal. Each managed memory or skills repository travels with the objects of a fixed set of refs, plus working files. Ordinary agent files that change or cannot be read are named as left out. A lost database, key or managed repository stops the save. The list includes other unknown entries, linked skills, outside folders and renamed files. An install with no companies cannot be exported.
- **Inventory:** [The data directory catalog](../contract/data-names.txt) supplies the names for export, removal and the apps. Previous installations and recovery copies stay here and are reported with their sizes. Offline export migrates only the private SQLite copies. Restoring restarts the 30 days for archived agents and the automatic sweep waits until the restore hold ends.
- **Worktrees:** include changes in every remaining task worktree, even after Done or Cancel. List the project and task, the patch of staged, unstaged and new files and a Git bundle when the branch has commits outside the base. These files stay under `patches/`; nothing applies them automatically. Name a missing repository. Report ignored files and changes inside submodules by folder and count; they stay behind.
- **Restoring** needs a server of the same or a newer version with no companies, or a previous restore whose agents have never been started here. `restore.check` shows the source, its contents and what would be replaced here. Existing data needs `replace: true`. After the first confirmed start, signing out or any other hold never permits a second restore. `zerohead restore <file>` asks first; `--yes` confirms the restore only. Export and restore both check the finished file: each hash, each database schema against its migration version, integrity, migrations, managed Git repositories and a read-back of the new hold. Nested Git metadata is listed and left out on export and rejected on restore. Projects lose their paths. Tool connections and arguments, browser and voice programs come from the destination only. The checklist names projects, linked skills, sign-ins, addresses, programs, environment names, waiting work and routines. [The column inventory](../contract/backup-columns.md) covers both databases.
- **Restart:** `.restore-ready` blocks ordinary database opens. With the server lock, finish the swap or its undo before opening the store. Keep this computer's account, trust list, link and access. `had_list` remains set if either side had one. The incoming data supplies the server ID and epoch. A failed first start puts the old data back, keeps the newer files for recovery and reports it once in `restore.checklist`. Before serving, `.restore-accepted` ends the undo independently of moving the previous files to `before-restore-<date>`. Those folders stay until the owner removes them and never travel. The update mode travels; the usage statistics ID, process IDs and queued WhatsApp deliveries do not.
- **Between systems:** memory pages already refuse names that Windows cannot store. Attachments and agents' folders may contain them. Such files get a safe name and are listed.
- **Outside connections:** set up Composio triggers and WhatsApp again and pair the owner again on every chat bridge. Telegram and Slack follow the hold. Direct app connections require a new sign-in: the old renewal might have been used since the save (`crates/connectors/DESIGN.md` §14).

**Never twice.** Either the database hold `restored` or the independent `.restore-hold` file keeps all agents stopped. Only `restore.start_here` releases them. With an account, first approve a host entry for the restored `server_id`, with the next epoch and a new key. The existing sign-in alone cannot authorize that start. Another host that sees the higher epoch holds its work. Without an account, advance the epoch locally. `zerohead restore --start-here` asks whether the previous computer stopped, then warns that waiting work starts immediately and each computer counts its monthly budget separately. An offline computer or another account cannot see the handover.

**Measurement (Linux, release, synthetic):** `cargo run --release -p zerohead-backup --example measure` creates and deletes its own temporary installation. 150,000 files totalling 3,500,000,000 bytes produced a 3,802,355,206-byte file. Export including read-back took 249.46 s, restore including checks and swap 114.66 s, peak resident memory 226,604 KiB (`/usr/bin/time -v` on the built example). These times exclude fixture creation and deletion and the optional preview pass.

## 12. The move, so that nothing blocks it

It is the export as a stream, plus a handover.

1. PC B, approved, opens a channel to PC A's host and asks to take over. PC A asks on its screen, or on a trusted device.
2. PC A holds runs, and sends the parts in pieces with hashes. An interruption goes on where it stopped. The relay's limit is 1 MiB for each message and 600 messages in 10 seconds from a computer, so it is not the bottleneck.
3. PC B checks and unpacks everything, on hold, and says it is ready.
4. PC A first writes "handed over to B, epoch n+1" to its disk. From then on it runs nothing. Then it tells B, and the `host` entry follows.
5. PC B starts.

If the connection breaks between 4 and 5, **neither** runs. PC A can take it back only after PC B says that it has not started. If PC A is gone, the person at PC B can start it with the warning of §5. Two that run is the one result that must not happen. None that runs is a notice.

**What earlier stages must do for this:** keep `server_id` apart from `computer_id` and from the app; never derive anything lasting from the host key; keep one `connector.key` for each server, which can travel or be replaced by re-sealing; keep the hold across restarts; let the list say where a server runs. All are in stages A and D.

## 13. Code

### Layout

```text
contract/              new: generated types, method kinds, API levels, event fixtures
crates/trust/          new: the list and its rules, pure, no network
crates/client/         new: local access and the /ws client, taken out of crates/tui
mobile/
  shared/              as now. commonMain: model, data, lib, rpc, crypto, connect, parts, screens
                       jvmMain: real desktop versions instead of today's stubs
  desktopApp/          new: window, sidebar, panes, keys, tray, setup, updates, packaging
  androidApp/, iosApp/ as now
```

`mobile/` is then the wrong name. Renaming it to `apps/` is the last, purely mechanical pull request, because release workflows and hundreds of comments name it.

**Moves without a change:** `model/`, `lib/`, nearly all of `data/`, `crypto/`, `connect/`, `character/`, `icons/`, `theme/`. `RpcClient` already takes a function that opens a `MessageChannel`, so the local connection is a second implementation of that interface.

**Has to change:** `data/Account.kt` (one relay computer and nothing else), `shell/` (bottom bar), sheets that should be popovers, sizes for a finger, about 35 texts with "this phone", and the 11 `expect` declarations, of which the JVM has only stubs or test versions for most. All calls time out after 20 seconds. The web app gives a voice recording 130 (`web/src/api/ws.ts`), so long dictations fail on phones today. That is fixed with this.

**Rule for the time of the work:** new features go into `mobile/shared` first. The web app gets fixes only. AGENTS.md's "the phone apps keep up with the web app" turns around in stage A, and goes in stage F.

### Packaging and updates

- Compose's Gradle plugin makes the app with its own Java runtime, on each system for itself. It makes `.exe`, `.msi`, `.dmg`, `.deb` and `.rpm`, but no AppImage and no updates.
- **One version** for the app and the server, released together. The app carries the server, as today.
- **Windows:** keep our own `installer.nsi`, its folder and its entry under Apps, with other files in it. It never touches the data folder, which a generic installer might.
- **Updates:** the existing Rust updater (`crates/update`, signed statements) also fetches the app and swaps its folder while it is closed. This leaves one updater and one signing key. `.deb` and `.rpm` stay with the system, with a notice. *Conveyor* is a ready-made alternative, free for open source, but it would be a second updater with its own formats.
- **Signing:** as in `plan/55` §9 and §11. Compose's documentation says that an unsigned Mac app is shown as damaged, so the ad-hoc signature has to be tried on a real Mac early.
- **From the Tauri app:** the trial has its own name, folder and identifier, so both can be installed. The final app takes over product name, identifier `app.zerohead.desktop`, folder and uninstall entry. The last update that the Tauri app accepts (its own key and `latest/desktop-<system>.json`) is the new installer on Windows, the new bundle on a Mac and the new AppImage if we still make one. Otherwise people download it once. The data folder is not touched at all. Unsent words in chats are in the web view and are lost, so the last Tauri version sends or shows them first.
- **Order:** the app changes in stage E, while the server still has the web app, so it does not matter which of the two updates first. The server loses the web app only in stage F. From then on its address shows a short page: "zerohead has a new app", with the download.

### A service that notices its app is gone

At each start the app writes where it is into the data folder. The server looks there every minute, only when `service install --from-app` made the service. On a Mac it also follows the app when it was moved, through a file bookmark, and counts the Bin as gone. Then it holds runs, waits, stops them, and runs what `service uninstall --from-app` runs today from a helper outside the service, like the updater. The LaunchAgent restarts the server only after a failure (`KeepAlive`, `SuccessfulExit` false), so a clean end stays ended. The same code serves `.deb`, `.rpm` and AppImage. Windows has its uninstaller.

### What happens to the rest

| Part | Change |
|---|---|
| `design/` | Stays. The website uses all of it, and `TokensTest` holds the apps to `tokens.css`. The names only the web app used go |
| Generated TypeScript | The phone tests read it, and Rust writes it. It moves to `contract/`. Method kinds, API levels and event fixtures, which are hand-written in `web/src` today, move too, and the first two are generated from Rust. Later a Kotlin or JSON form can replace TypeScript |
| Web tests (about 2,660 unit tests, 53 browser specs) | Go with the web app. Before that, a list says for each group of `web/src/lib` tests which Kotlin test covers it. What has none is ported first |
| CI | `ci.yml` loses the web job. `mobile.yml` builds and tests the desktop on three systems. The three release builds lose `web-dist` and `embedded-web`. `serves-web-app.sh` becomes a check that the server answers |
| Releases | `desktop-build.yml` is rewritten for Gradle. Server file names in `latest/` stay, because installed updaters read them. The desktop's version must not be in `mobile/gradle.properties`, which publishes the Android app |
| Connect | `wrangler.jsonc` loses the app's files. `deploy-connect.yml` builds no web app. The address shows a short page with the downloads. `/device`, `/confirm-email` (today a page of the hosted app) and the return pages stay as plain pages. Merging a change there deploys it at once, so it goes in one pull request with the workflow |
| Old installations | `serve --no-pairing-code` and `service install --no-pairing-link` stay as options that do nothing, because the updater of an old version calls the new program with them |
| AGENTS.md | About half of the table and the status text describe what goes. Each stage changes its part, and the last one cleans up |
| `PRODUCT.md`, `plan/03`, `plan/08`, `plan/09`, `plan/53`, `plan/55` | A line at the top says what this plan replaced |

### Website, docs and privacy page

These say or imply that no account is needed, and change **in the release that requires one**:

- `docs/…/6.remote-access.md` ("No account and no sign-in", "Until you link it, your server makes no connection"), `2.pair-a-browser.md` (goes, with a redirect), `use-cases/phone-and-telegram-approvals.md`, all install pages, `4.reference/2.command-line.md`, `1.settings.md`.
- `home.yml`, `install/*.yml` and `lib/seo.ts` ("Pair your phone", "Optional …"), `lib/content/feeds.ts`, `compare/local-control-plane-vs-cloud-agent-platforms.md` ("Optional … relay"), `README.md`, `PRODUCT.md`.
- `plan/03` promised a way without an account over the home network. It goes. A phone at home also uses Connect.
- The website should say plainly: an account is needed, agents and data stay on your computer, and it keeps working when our service is down.

**`privacy.md`** changes in the same pull request as each part: Connect is no longer "optional"; Google as a sign-in (what we get, what we keep); emails about the account, which the page rules out today ("We send no other email"); Resend for these; the list of devices and its signing keys; codes in emails; deleting the account in the app; pairing codes and browser push go; the saved file stays on the person's computer.

## 14. Order and milestones

Each line is one pull request, unless it says otherwise. "Checked" names the related tests only, as AGENTS.md asks.

**Stage A: sign-in** (Connect, server, phones)

| | Contents | Checked |
|---|---|---|
| A1 | Account email: confirm, reset, change password. Codes, limits. Sign-in pages of today keep working | Connect tests with the Resend stand-in. One real email to the owner |
| A2 | Google through Connect. `/device` with it. Returns for desktop, Android, iPhone | Connect tests with a stand-in. One real sign-in |
| A3 | `PROTOCOL.md` revision 7 (§17, §18) and `crates/trust`, Kotlin and TypeScript versions, vectors. **Read by someone who knows encryption, if possible here** | Vectors in all three. Mutation tests of the rules |
| A4 | Connect keeps the list, requests, device credentials, the limits, deletion. Owner's account to `unlimited` first | Connect tests: two entries at once, full account, swap, over the limit |
| A5 | Server: account, list, new check for devices, first trust from an existing link, `zerohead sign-in` and `sign-out`, access file | `cargo test -p zerohead-server --test connect` and a new `account` test: every row of "Threats" that a server can see |
| A6 | Phones: sign up, sign in, approve, Account and devices, recovery code, start again, delete | `:shared:jvmTest`, `interop:mobile` |
| A7 | The owner's PC and phone change over, with a release. Not a pull request | He opens his computer from the phone. An old password-only sign-in is refused |

**Stage B: the trial** (ends with the decision)

| | Contents | Checked |
|---|---|---|
| B1 | `contract/` and `crates/client`. Moves only | Generated files are the same. `zerohead tracker` works |
| B2 | Desktop window, local connection, WSL, real system parts, keys and focus. The current app is measured | Kotlin tests. Starts on three systems in CI |
| B3 | Sidebar and Today | Kotlin tests, pictures in both looks |
| B4 | One chat: writing, selecting, long history, files by drop and paste | Kotlin tests with 2,000 messages |
| B5 | Tasks: list, board with dragging, one task | Kotlin tests |
| B6 | A package for Windows beside the current app, with sign-in | The table of §7. **Decision by the owner** |

**Stage C: the rest of the desktop app**

| | Contents |
|---|---|
| C1 | Setup: sign-in, recovery code, "Where are your agents?", service, Git, repair |
| C2 | Account and devices, switching between computers |
| C3 | Inbox, approvals, runs |
| C4 | Threads, bot panel, hand-offs, drafts that stay |
| C5 | Team and one agent |
| C6 | Memory, skills, library, media |
| C7 | Week, routines, projects, views, activity, spending |
| C8 | Graph, and the agents' browser |
| C9 | Settings and connectors (two pull requests) |
| C10 | Search, Operator, Quick Capture, dictation |
| C11 | Tray, notices, start at login, one window, links into the app |
| C12 | Keyboard and focus over the whole app, and a name for every button and field |
| C13 | Installers, updates, taking over from the Tauri app, on three systems |

Each: Kotlin tests for the desktop layout, pictures in both looks, and a use against a real server with the stand-in agent. C13 also: install, update and remove on fresh runners, with the data folder compared before and after.

**Stage D: data and commands** (before the changeover)

| | Contents | Checked |
|---|---|---|
| D1 | The lasting hold, `server_id` and `epoch`, the export | Export while the stand-in agent works. A cut-off write leaves no file that looks finished |
| D2 | Set up from a saved file, checklist, start here | Linux file on Windows and Mac runners. A wrong password, a damaged and a newer file. Two servers with one `server_id`: only one runs |
| D3 | Save in Settings, Remove zerohead, the Windows uninstaller, and the service that removes itself on Mac and Linux when its app is gone | Remove on three systems. A silent uninstall keeps the data. The app moved, updated or put back within 10 minutes removes nothing |
| D4 | Commands that read: `agents`, `tasks`, `task`, `inbox`, `replies`, `running`, `devices` | `cargo test -p zerohead` with a test server |
| D5 | Commands that act: `ask`, `reply`, `approve`, `stop`, `export`, `restore`, `trust-new-list` (the button of §4 for a computer without a screen), and script agents. No command approves a device. The chat bridge's `zerohead chat` becomes `zerohead bridge` | The same. `approve` shows every word first |

The commands use the local connection. They refuse inside a run (`ZEROHEAD_AGENT_SESSION`). That stops accidents, not an agent that wants to get around it.

**Stage I: more AI tools through ACP** (§16, the owner, 2026-12-29). It needs nothing of the stages above and holds up none of them. It is built once the server work of A5 and D1 is merged, because it changes the same files.

| | Contents | Checked |
|---|---|---|
| I1 | The shared adapter in `crates/runner`, with a stand-in ACP agent | Every line of "What the adapter does" in §16 against the stand-in. The tests of the six adapters of today are unchanged |
| I2 | The tools as buttons under Agent tools and in the New agent steps, in the desktop and phone apps, `zerohead harness` and the docs | Kotlin tests. Install, sign-in and check with the stand-in |
| I3 | The list of tools: how each is installed, started and signed in to, from the registry and the maker's own docs. **No real run is needed before a release** (the owner, 2026-12-29) | The stand-in, started the way each tool on the list is |

**Stage E: the changeover.** On 2026-12-30 the owner decided that there is no release in between: E and F go out together. E2 is dropped. Before the release he tries the new apps on his own devices (`plan/61-release.md`).

| | Contents |
|---|---|
| E1 | A release in which the new app is the desktop app. Website and docs. ~~The web app is still served as a way back~~ |
| ~~E2~~ | ~~The owner uses it for a day or two~~ |

**Stage F: removal.** Three branches, merged together into `feature/three-apps`, in the same release as E:

| | Contents |
|---|---|
| F1 | Connect and the hosted app: pairing, hosted build, browser push, workflow |
| F2 | `web/`, `desktop/`, `crates/tui`, `zerohead pair`, `/api/pair`, `remotes.*`, the proxy, embedded files, old chat and assistant methods |
| F3 | Website, privacy page, AGENTS.md, plans |

Before it, a command goes over the repository for each name that is gone. After it: a fresh install on three systems, and an update from 0.41.0, also of its desktop app (`plan/61-removal.md`, "The installed desktop app").

**Stage G: after.** Automatic saving to a folder. The move (§12). Document preview. `mobile/` becomes `apps/`. Ideas that nobody has approved yet are in [plan 62](62-future-ideas.md).

**Stage H: iPhone**, as soon as there is an Apple account, also earlier: Sign in with Apple, TestFlight for the owner, notifications through APNs with an extension that opens them, and Connect as sender, then the App Store. Its review needs an account with a computer behind it, already approved, and answers about privacy and encryption. Until then the website says that there is no iPhone app.

## 15. Risks

| Risk | What we do |
|---|---|
| The owner locks himself out in the changeover | The computer itself always works locally. The old rules hold until his PC writes the first entry. A4 lifts his limit first |
| A mistake in the trust rules | One small crate, vectors in three languages, a written threat table with a test for each row, an outside reader |
| Email does not arrive, so nobody can sign up | Checked before A1 is merged. Google works without it. Sending again, and a hint about spam |
| The desktop feels worse than the web page | Measured in stage B, before most of the work is done |
| Blind people can use less than in the web app | Accepted for now (§8). Names and keyboard are there, so better support can follow when Compose has it |
| No way in from an iPhone | Accepted: nobody uses one. Said on the website until stage H |
| Work is done twice after a restore | Hold, epoch, question. The one case left open is named in §11 |
| A forgotten export password | Said when it is chosen, and typed twice |
| A desktop trusted by a computer where agents run commands | Phones are the better approver. Not trusted by default. Windows Hello, Touch ID or an approval password for every approval |
| The service removes itself although the app is still there, for example on a disk that is not connected | Only when the app's own folder is there and the app is not in it, or it is in the Bin. The place is written down at each start of the app, and an update sets a mark first. The data is never touched |
| Two sets of screens during the work | Web app frozen except for fixes |
| Installed Tauri apps or phones left behind | One user today. The last releases carry him over, and are tested from the versions he has |

**Not checked by me:** whether the Compose app behaves well in any of the points of §7, on any system; how the updater of today's Tauri app takes the new installer; which plan the owner's account is on; whether Compose works with NVDA; and the Google and Apple steps, which I know only from their documentation.

## 16. More AI tools through ACP

The owner asked for this on 2026-12-29. The [Agent Client Protocol](https://agentclientprotocol.com) is an open standard with which one program drives an AI tool on the same computer: JSON-RPC over the tool's input and output. About fifty tools speak it, among them Gemini CLI, GitHub Copilot, goose, Qwen Code, Kimi Code, Mistral Vibe and Grok Build. One adapter in zerohead then reaches all of them, and nobody has to write a parser for each.

**What there is today:** nothing in the code. `plan/38` looked at `agy acp` and chose another way. What can be used again is around it: finding, installing and signing in to tools (`crates/runner/src/harness*`), the run's own tool address (`/mcp`), the event model, cutting secrets out, ending a whole process tree.

**What does not change:** Claude Code, Codex, OpenCode, Cursor, Pi and Antigravity keep the adapters they have. Those know each tool's plan limits, prices and strict modes, which the standard does not carry. Some of them can also be driven through ACP. zerohead does not offer that twice.

### For the person

- **Agent tools** gets more tools in the same list, each with **Install**, **Sign in** and **Connect**. No key, command or protocol name is on that way.
- The list comes with zerohead. It is made from the public ACP registry and the makers' docs. zerohead does not fetch the registry while it runs, so no new address is contacted and nobody else can put a program into the list.
- Under **Advanced**, any other program that speaks ACP can be connected by its path. It says that zerohead does not know this program.
- What a tool cannot do is said before it is chosen: "Gemini CLI does not tell zerohead what a run costs. zerohead then counts an estimate."

### What the adapter does

| | How |
|---|---|
| **Version** | Offers the stable version (1). Another answer ends the check with "needs a newer zerohead" or "needs a newer version of the tool". Version 2 is a preview and comes later |
| **What a tool can do** | Read from `initialize` and the session's options at every check, kept with the check: models, effort levels, pictures, going on with a session, sign-in ways. Never guessed from the tool's name. A check sends no prompt and costs nothing |
| **zerohead's own tools** | The run's `/mcp` address with its token, when the tool can use HTTP. Otherwise a small bridge that the zerohead program itself is, started by the tool. The standard says that every tool has to accept such a bridge. The token goes in its environment, never in an argument |
| **Instructions** | As the system prompt where the tool offers it, otherwise at the start of the prompt, as for Cursor |
| **Replies** | Message, thought, tool and plan updates become the run's events of today, so chats, tasks and "What happened" need no change. An unknown kind of update is passed over, never an error |
| **Going on** | `session/resume` or `session/load` where offered. Otherwise a fresh session with the history that zerohead puts into every prompt |
| **Asking for permission** | See below |
| **Stop** | `session/cancel`, open questions are answered as cancelled, and after 5 seconds the whole process tree ends. The same for the time limit |
| **Files and terminals through zerohead** | Not offered. The tool uses its own, in the run's folder |

**Permission questions.** A tool may ask before it does something. What happens follows the agent's own permission setting, with the same default as for the other tools. When the setting is "ask me", the question becomes a normal approval in the Inbox with every word of what will be done. The run waits for it for up to 9 minutes, and lets go at least a minute before its own time limit. After that it ends, and the answer starts it once more, for exactly that action. zerohead never chooses "always allow" by itself. An action in an app outside still goes through zerohead's connectors and their rules, and a tool that runs commands can get around a question, as today.

**Money.** The standard has one optional number: what the session has cost so far. zerohead takes the difference to the last one. No number, or one in another unit than US dollars, is unpriced usage: never $0, and the run is charged the estimate, as for every run without a report. Plan limits are not in the standard, so the fallback to another tool starts only from an error that says so plainly. Nothing new can start a run.

**Where it is refused.** Runs that must be answer only, and summaries: the standard gives no way to enforce that no tool is used. Sandboxes and SSH, until somebody needs them.

### Tests

A stand-in agent (`zerohead-fake-agent` speaking ACP) with each of these: streams, asks, resumes, reports a cost or none or credits, answers with another version, ignores a stop, dies in the middle, sends nonsense and very long lines. No test or CI job starts a real tool. The official Rust library (`agent-client-protocol`, 5.10 on 2026-12-29) is looked at first: licence, size, and whether its types alone can be used.

### Built on 2026-12-29, and what turned out differently

- **No library.** Its types turn on an option of `serde_json` for the whole program that changes how the digests of approvals come out. The adapter reads the few messages itself (`crates/runner/src/acp/`).
- **All seven tools are on the list.** What is known about each, from where, and what is only guessed is in `crates/runner/ADAPTER-NOTES.md`.
- **A sign-in without a terminal** for Gemini CLI, Grok Build, GitHub Copilot, Kimi Code and Mistral Vibe. Gemini's page opens in the browser of the computer itself, so a phone cannot finish it. goose and Qwen Code are set up in a terminal once, and that is said before they are chosen.
- **"Ask me" depends on the tool.** Gemini CLI, Qwen Code, Kimi Code, goose and Mistral Vibe have a mode for it. If the tool does not offer it, the run does not start. Grok Build and GitHub Copilot decide themselves what they ask about, and that is said too.
- **An agent that asks never falls back to a tool that cannot ask**, and an agent cannot change this setting, also not for the agents below it.
- **After the safety review of 2026-12-29:** the mode in which a tool asks is set last and watched to the end, and a tool that leaves it or acts before the answer is stopped. A yes counts only for what the owner read: a request that changes is asked anew, and a late yes only for the same action in the same task. A tool that offers several answers that allow it gets a no. Falling back is only to tools with a mode in which they ask. A task whose run got a no, or no answer, waits in review and is not marked done.
- **After the second review of 2026-12-30:** a yes counts for everything the owner read, with one exception: the words a model writes about a command of the tool's own shell, and only in the exact form a tool is known to send. Any other form is asked about again. The question shows the name the program gives its tool, and says so when there is none. Gemini CLI leaves words out of long requests, and those can only be refused. What the owner allowed is finished before the run ends for another question, or the run says what was cut. A question the tool changed is no no of his. A tool that takes back or changes more than ten questions in a run is stopped. A routine whose task waits in review says which task it waits for.
- **After the third review of 2026-12-30:** what a tool says is only taken for whole when its source shows that. Gemini CLI cuts long web requests and does not say what it tells another agent, its browser or a skill. A helper of Kimi Code shows only the start of an address. Such a question can only be refused, and says what the person can do instead. zerohead's own tools pass without a question only when their exact name is on the list this run was given, and never when a command stands beside the name.
- **After the fourth review of 2026-12-30:** a title is only taken for whole when it shows the value the tool really uses. Gemini CLI can name one web address and get another, so that question can only be refused. Every command of Gemini CLI says that it may use the internet and other folders, because nothing in the question tells when it does. What a tool did without an answer is named in the result, also when it says so last. A call of zerohead's own tools with a field the tool does not have is asked about, and zerohead's server has another name in each run, so that no server of a project can pass for it.
- **A waiting question keeps its place** among the runs that go at once. The protocol does not say whether a tool only waits: it can do other things and spend money meanwhile, so more would run than the owner allows. And with its place gone, a yes would have to wait for a free one while the run's time goes on.
- **A question is answered in zerohead**, not in Telegram, Slack or WhatsApp, because those cut long words.
- **The old web app and the terminal app** only name these tools and show the questions. Their settings are in the phone and desktop apps.
- **Usage statistics:** the website refuses a message with a tool it does not know, so it is deployed before the release.

### Decided by the owner on 2026-12-29

- **The first list:** Gemini CLI, Grok Build, GitHub Copilot, goose, Qwen Code, Kimi Code and Mistral Vibe. He has accounts for Gemini and Grok only.
- **No tool waits for a real run.** The list ships on the registry, the makers' docs and the stand-in. So a first real run can still show something they do not say. It must then end with a plain message and never start again by itself. A tool whose docs do not say how to install it, start it or sign in stays off the list.

## Sources

Read on 2026-12-29.

- Google: [sign-in from installed apps](https://developers.google.com/identity/protocols/oauth2/native-app) (system browser, loopback for desktops only, PKCE, no web view)
- Apple: [App Review Guidelines](https://developer.apple.com/app-store/review/guidelines/), 4.8 (another sign-in beside Google) and 5.1.1(v) (deleting the account in the app)
- Android: [developer verification](https://developer.android.com/developer-verification)
- Compose: [packages](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html) (formats, one system at a time, starting faster, unsigned Mac apps, Conveyor), [accessibility on the desktop](https://kotlinlang.org/docs/multiplatform/compose-desktop-accessibility.html)
- Better Auth: [email and password](https://www.better-auth.com/docs/authentication/email-password), [accounts, linking and deletion](https://www.better-auth.com/docs/concepts/users-accounts)
- Cloudflare: [R2 prices](https://developers.cloudflare.com/r2/pricing/)
- Agent Client Protocol: [prompt turn](https://agentclientprotocol.com/protocol/v1/prompt-turn.md) (updates, permission, usage, stopping), [initialization](https://agentclientprotocol.com/protocol/v1/initialization.md), [session setup](https://agentclientprotocol.com/protocol/v1/session-setup.md), [registry](https://agentclientprotocol.com/get-started/registry.md)

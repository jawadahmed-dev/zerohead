# Product

> [Plan 61](plan/61-three-apps-and-sign-in.md) replaces the earlier browser, desktop and terminal interfaces. The desktop and Android apps share screens. Local commands work without an account.

<!-- impeccable:product-schema 1 -->

## Platform

desktop, phone and web (the website)

## Users

The first user is a solo technical founder who runs a small company of AI agents from their own computer. They check in from a desk and from a phone, often between other work, and want to know in seconds whether anything needs them.

zerohead is a general platform: an agent can hold any role (engineer, designer, researcher, support), so later users are anyone who wants agents to work as a team under their control.

**Most users are not developers** (the owner, 2026-12-24). They do not know what an API key, a token, a webhook or a terminal is. The main way to set anything up is a button and a sign-in. Anything that needs a key or a command is under Advanced, and never the only way when a sign-in exists.

## Product Purpose

zerohead is a control plane for a company of AI agents. Agents work as employees in an org tree. Each has a role, a manager and instructions. They pick up tasks, work in short runs that always end, write what they learn into a shared company memory, and stay inside the budgets and approvals the owner sets. The owner watches and steers from an app on their computer and on their phone.

Success means the owner hands real work to agents and trusts the result. They decide only what needs a decision, and they never lose money to a runaway agent.

## Positioning

- **Setup is easy.** Download the app, sign in to an AI tool you already use, and name a bot. Say this with the control over spending, and say that Windows and Mac warn the first time. Do not say "no terminal" for every tool: some have no installer on Windows (`install_windows` in `crates/runner/src/harness.rs`).
- **It runs on the owner's computer.** One Rust server, and an app for Windows, macOS, Linux and Android. Every company lives in its own SQLite file and git repository in the owner's data folder. Agents use the owner's own command-line tools and subscriptions.
- **It cannot run away with the owner's money.** Nothing retries by itself. A run whose budget cannot be checked does not start. Reports and notifications never wake an agent; only the owner's decision on an approval does, once, and an app event the owner set a trigger to turn into a task, one open task at a time and within the trigger's caps. A bot that asks another bot for work starts work too, only where the owner lets it, at most three bots deep and within the twelve runs of the message or task it began with. Usage with an unknown price is never counted as free.
- **Company memory is alive.** Markdown pages in git that agents read and write through tools. Every change is a commit the owner can undo, and changes by agents the owner trusts less wait for approval.

## Operating Context

- The owner works in the desktop app at the computer that runs the server, from another computer or from a phone through zerohead Connect, or through the optional Chat bridge (Telegram, Slack, or WhatsApp).
- One computer needs no account. The desktop remembers **Skip sign-up**. A free account connects up to three devices and lets Connect deliver WhatsApp messages and Composio events. It holds an email address and a signed list of devices. Approve a new device by comparing six digits on both screens. When Connect is down, the agents and the app on the same computer go on.
- Agents are driven through their own command-line tools (Claude Code, Codex, OpenCode, Cursor, Pi, Antigravity, and seven more through the Agent Client Protocol) or as a script or an HTTP service. Each run spends the owner's subscription or API budget.
- What reaches the owner: approvals (a risky step, an outside tool call), memory proposals waiting for review, agents held by a budget, failed runs, and a company stopped because spend could not be recorded or its budget is used up. A full usage window pauses agents until it resets; the owner is told, but there is nothing to decide.

## Capabilities and Constraints

- Built: the server, the agent adapters, company memory, budgets and usage windows, approvals, notifications, connectors to outside MCP servers, the desktop and phone apps, and zerohead Connect (hosted at `connect.zerohead.app`). `plan/06-build-log.md` lists what is verified and what is not.
- Users download the desktop app, which sets up the background service. A server without a screen uses one command (`install.sh`, `install.ps1`). Use `zerohead sign-in` to open it from another device. The Windows and Mac apps are not signed, so the system warns once. There is no iPhone app. Building from source is for contributors only.
- The way devices are let in, and the encryption between them, were designed and reviewed with AI models and not by a person who works in that field. Never advertise them as audited.
- Everything can be saved to one file that only its password opens, and another computer can be set up from it. Nobody can open a file whose password is lost.
- In work one bot asked another for, every action outside through zerohead waits for the owner. A bot that can run commands on the computer can still reach the outside by itself, so never promise more.
- Secrets never reach a client: an agent's `env` and `headers` values show as "set".
- Terminology: company, agent, task, run, company memory (pages), approval, budget, usage window, connector, the owner, chat, thread.
- Every agent that can talk has one main chat that never ends, and threads beside it for one subject each. The owner always sees all of it. The agent is given the newest messages and a summary of the older ones. **Start fresh** makes it forget the talk and keeps the messages and its memory. What is said in a thread stays there until the owner brings it over. A bot can start threads and work of its own from its chat. The chat shows what each does and costs, with **Stop**. The result of a thread waits for the owner, who can also let final answers come over by themselves.
- The app and the website have two looks, Ashfall and Photocopy, each in light and dark, chosen in Settings and in the website's top bar. Undecided: paid tiers.

## Brand Commitments

- The name is **zerohead**, always lower case.
- Voice: plain sentences, short words, the product's own terms. States are said in words ("Waiting on you", "Held, budget used up"), never as codes. Raw data (logs, JSON, event names) is one click away and never on a main screen.
- No hype, no claims that are not verified. Unfinished things are labelled as unfinished.
- The two looks are set in `DESIGN.md`: dark and gritty, and still calm, an app whose first page is a path out of the mountains, where only what needs the owner stands out.
- The reference system zerohead was designed after is never named, anywhere in the product or the repository.
- License: MIT.

## Evidence on Hand

- Real screens: mockups in `plan/07-mockups/` and screenshots of the current app.
- There are no users, testimonials, customer logos, usage numbers or press. Never invent any.

## Product Principles

1. **Only what needs the owner stands out.** Everything else is calm and can wait.
2. **Safety over convenience.** When something cannot be checked, nothing runs.
3. **Show states, not settings.** Say what each agent is doing now, in a sentence.
4. **The owner's computer, the owner's data.** Nothing leaves it unless the owner turns it on. The owner approved two exceptions. The first (2026-12-07) is the daily update check: a plain request for the release file (and a second for its signed statement when a newer version is listed), which sends nothing about the owner, the computer or its companies, and is made in every mode, because a zerohead that is 5 versions behind updates by itself (2027-01-01). The second (2026-12-28) is usage statistics (`plan/54`): one message a day with counts, the version, the system and a random install ID, never names, words, paths or keys. They are on by default, sent only after a notice, and off with one press. When the owner opts in to the Chat bridge (Telegram, Slack, or WhatsApp), company names, agent names, Inbox titles, and (unless **Titles only** is on) short snippets leave the computer through those third-party chat servers without end-to-end encryption.
5. **Plain words first, raw data one click away.**

## Accessibility & Inclusion

WCAG 2.2 AA: text contrast at least 4.5:1 against what it actually sits on, full keyboard use with visible focus, state never carried by colour alone (always a word too), touch targets of at least 44 px on a phone, and every animation off when the system asks for less motion. The keyboard reaches everything in the desktop app, and every button and field has a name. Screen readers do not work with the desktop app on Linux, nor on Windows until Java's helper for them is turned on.

One exception, asked for by the owner (2026-12-24): the thread rows under a bot in Chats are 22 px on a computer and 28 px on a phone. WCAG 2.2 AA allows less than 24 px when the same action has a bigger target on the page: the bot's panel lists the same threads in rows of 28 px, and of 44 px on a phone.

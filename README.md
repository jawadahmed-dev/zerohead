# zerohead

zerohead is an open-source control plane for running a company of AI agents on your own computer.

Agents work as employees in an org tree. Each one has a role, a manager and instructions. They pick up tasks, work in short runs that always end, write what they learn into a shared company memory, and stay inside the budgets and approvals you set. You watch and steer from an app on your computer or your phone.

| Ashfall | Photocopy |
|---|---|
| ![Today, in Ashfall: the team in front of a ridge, and one thing that needs the owner](.github/screenshots/today-ashfall.png) | ![The same screen in Photocopy: the team in black and white, and only the one who needs the owner in red](.github/screenshots/today-photocopy.png) |

## What it does

- **Agents as employees.** A company has an org tree of agents. You give an agent a task; an agent can also create tasks for itself and for the agents that report to it.
- **Runs that always end.** The server starts an agent for one run, shows its log live, and stops it at a time limit. A task that reaches the limit can continue once before it asks you.
- **Company memory.** Markdown pages in a git repository for each company. Agents read and write them through tools. Every change is a commit you can undo, and the changes of an agent you trust less wait for your approval.
- **Budgets and approvals.** Monthly dollar budgets and subscription usage windows hold agents when they are reached. Agents ask for approval before risky steps, you decide in the app, and the app can notify your phone.
- **Connectors.** Connect 50 apps such as Gmail, Slack or GitHub with a button, through Composio, or any outside MCP server. An agent can ask for an app it needs. Agents use only the tools you grant. A tool can need your approval for every call, and every call leaves a record.
- **Your computer, your data.** Your agents and everything they make stay on your own computer, in SQLite files and git repositories in your data folder.
- **No account needed on one computer.** Use a free account for other devices, WhatsApp messages or Composio events. Approve a new device by comparing six digits on both screens. What passes between your devices goes through zerohead Connect (`https://connect.zerohead.app`), which cannot read it. When Connect is down, zerohead on your computer keeps working.

## Agents it can drive

| Agent | How |
|---|---|
| Claude Code | its command-line tool, with your sign-in |
| Codex | its command-line tool, with your sign-in |
| OpenCode | its command-line tool |
| Cursor | its command-line tool, with your sign-in |
| Pi | its command-line tool, with API keys |
| Antigravity | its command-line tool, with your sign-in |
| Gemini CLI, Grok Build, GitHub Copilot, goose, Qwen Code, Kimi Code, Mistral Vibe | their command-line tools, through the Agent Client Protocol |
| Any script or program | started as a process; the prompt arrives on its input |
| Any HTTP service | called at an address you give |

## Install

Download the app for Windows, Mac or Linux from [zerohead.app](https://zerohead.app/docs/get-started/install). Sign up, or choose **Skip sign-up**. Select **Set up zerohead here**. You can add your phone later under **Settings → Account and devices**. The Android app is on the same page.

**[Moving from 0.41.0](https://zerohead.app/docs/get-started/install#moving-from-0410)?** Send your drafts before updating. Close the old desktop window after the update. If you use a `.deb` or `.rpm`, download the new package once. The desktop app and Android app replace the web app. Paired Android phones keep working. Sign in to add a device instead of using a pairing code. On iPhone, use Telegram, Slack or WhatsApp. The [owner’s commands](https://zerohead.app/docs/reference/owner-commands) replace the terminal app.

### On a server

On Linux (x86_64) or macOS (Apple Silicon):

```sh
curl -fsSL https://zerohead.app/install.sh | sh
```

On Windows 10/11 (x64), in PowerShell:

```powershell
irm https://zerohead.app/install.ps1 | iex
```

On Windows, install Git for Windows (needed for company memory and Claude Code). By default, zerohead adds no OS sandbox around agent runs on any platform (Claude Code has no built-in sandbox on Windows); see [Worktrees and sandboxes](https://zerohead.app/docs/using-zerohead/worktrees) for optional Docker or SSH project isolation.

It installs the `zerohead` program for your user and starts it in the background as your own service (a `systemd --user` unit on Linux, a LaunchAgent on macOS, a task that starts when you log on on Windows). Local commands need no account. On a server, use `zerohead sign-in` for access from another device. Run the installer again to update, or let zerohead update itself (below). To remove it and keep your data, add `-s -- --uninstall` after `sh` on Linux or macOS. On Windows, see the docs.

Every release is signed and published at `zerohead.app`.

**Updating itself.** A zerohead built with the updater (every release after 0.1.4) asks `zerohead.app` once a day for a newer release, checks that it is signed by zerohead, and installs it between runs: no run is cut short, new runs wait, and the old version comes back if the new one does not start. The check is a plain GET of the release file (and of its signed statement when a newer version is listed) and sends nothing about you. `zerohead update --mode notify` makes it tell you instead and `--mode off` waits until you ask (also Settings → Updates). In every mode it updates by itself once it is 5 versions behind; `zerohead update` updates now. 0.1.4 and older have no updater, so run the install command once more to get it; from then on it updates itself.

**Usage statistics.** Once a day zerohead sends counts, its version, its system and a random install ID to `zerohead.app`, after the app has told you so. It never sends names, prompts, memory, paths or keys. Turn it off in Settings → General or with `zerohead telemetry off`. A build from source sends nothing. [Every field](https://zerohead.app/docs/reference/usage-statistics).

You also need git (Git for Windows on Windows), which company memory uses, and at least one supported agent's command-line tool, installed and signed in. The docs: [Install](https://zerohead.app/docs/get-started/install).

## How it guards your money

Every run spends your subscription or your API budget, so these rules hold everywhere in the code:

- A bug must never make agents run in a loop. A bot can retry a failed task at most twice before asking you.
- When a budget or usage check cannot be made, the run does not start.
- Reports, events and notifications never wake an agent. Only your decision on an approval does, once, and an app event you set a Composio trigger to turn into a task: one open task per trigger, later events added to it as notes, at most 6 tasks an hour and 30 a day unless you change it (never more than 60 a day).
- Usage with an unknown price is never counted as free.
- Spend that cannot be recorded stops that company until you acknowledge it.

## What is in this repository

| Path | Contents |
|---|---|
| `crates/` | The Rust server: the API, the scheduler, the agent adapters, company memory, connectors, the Connect client, and the `zerohead` command |
| `mobile/` | The apps for Windows, macOS, Linux and Android, and the iPhone app that is not published (Kotlin, one shared code base). See [`mobile/README.md`](mobile/README.md) |
| `contract/` | What the server and the apps agree on: the generated TypeScript types, API levels, method kinds and shared words |
| `design/` | The design tokens and fonts the apps and the website share |
| `site/` | The website and its docs (Next.js static export and the Worker that serves downloads), at https://zerohead.app. See [`site/README.md`](site/README.md) |
| `connect/` | The hosted Connect service: accounts, the list of devices and the relay (TypeScript, for Cloudflare Workers) |
| `plan/` | How zerohead is designed and built. Start with [`plan/04-first-build.md`](plan/04-first-build.md) and [`plan/05-technical-design.md`](plan/05-technical-design.md) |
| `docs/` | Background specifications written before the build |
| `scripts/` | Developer scripts |

## Development

To work on zerohead itself, build it from source. You need [Rust](https://rustup.rs) (the toolchain version the project pins installs itself), Java 17 for the apps, Node 24 and [pnpm](https://pnpm.io) for Connect and the website, and git.

```sh
cargo run -p zerohead -- serve
```

If an installed zerohead is running, give this one another `--port` and `--home`. [`mobile/README.md`](mobile/README.md) says how to run the desktop app against it. Settings are environment variables: `ZEROHEAD_HOME` (the data folder), `ZEROHEAD_BIND` and `ZEROHEAD_PORT`; the full list is in [`plan/05-technical-design.md`](plan/05-technical-design.md).

Run these from the repository root.

| Do | Command |
|---|---|
| Test the server | `cargo test --workspace` |
| Lint | `cargo clippy --workspace --all-targets -- -D warnings` |
| Lint for macOS and Windows, from Linux | `scripts/cross-lint.sh` |
| Format | `cargo fmt --all` |
| Test the apps | `./gradlew :shared:jvmTest` in `mobile/` |
| Check and test the Connect service | `pnpm --dir connect install`, then `pnpm --dir connect typecheck && pnpm --dir connect test` |
| Run Connect end to end locally | `pnpm --dir connect interop` |
| Build a Linux release (uploads nothing) | `scripts/release-linux.sh <folder>` |
| Test the installer against that release | `scripts/test-install.sh <folder>` |

Tests never start a real agent. They use a test agent that ships in `crates/fake-agent`.

[`AGENTS.md`](AGENTS.md) has every command, the layout in detail, and the rules the code follows. Every change goes on its own branch with a pull request.

## License

MIT. See [`LICENSE`](LICENSE).

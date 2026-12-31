import type { Manifest, Page } from './load.ts'
import { formatFeedMarkdown } from './markdown.ts'

const localAccount = 'Each company lives in its own SQLite file and git repository on your computer. Sign up, or choose Skip sign-up. You need a free account only to open zerohead from your phone or another computer. zerohead Connect (`https://connect.zerohead.app`) keeps your email address and device list. Your devices communicate through it with end-to-end encryption. WhatsApp and Composio events also use Connect. The optional Chat bridge sends messages through Telegram, Slack or WhatsApp without end-to-end encryption with zerohead. Choose **Titles only** to omit snippets.'

function xml(value: string) {
  return value.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')
}

export function sitemap({ siteUrl, paths }: Manifest) {
  const urls = paths.map(path => `  <url><loc>${xml(siteUrl + path)}</loc></url>`)
  return `<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n${urls.join('\n')}\n</urlset>\n`
}

export function robots({ siteUrl }: Manifest) {
  return `User-agent: *\nAllow: /\n\nSitemap: ${siteUrl}/sitemap.xml\n`
}

// The desktop app's files as list lines, or none while its switch is off.
export function downloadLines({ siteUrl, install }: Pick<Manifest, 'siteUrl' | 'install'>) {
  if (!install.app) return []
  const { downloads, phones: { android } } = install.app
  return [...downloads.map(({ heading, needs, files }) =>
    `- **${heading}** (${needs}): ${files.map(file => files.length > 1 ? `${file.short} ${siteUrl}${file.href}` : siteUrl + file.href).join(', ')}`),
  `- **${android.name}** (${android.needs}), for a phone beside the computer: ${siteUrl}/download/android`]
}

export function conciseFeed({ siteUrl: site, repoUrl: repo, version: appVersion, installer, install }: Manifest) {
  const { ready: installerReady, macos_windows: macosWindowsReady } = installer
  const summary = repo
    ? '> MIT-licensed, local-first control plane for running a company of AI agents on your own computer.'
    : '> Local-first control plane for running a company of AI agents on your own computer.'

  const downloads = downloadLines({ siteUrl: site, install })
  const app = downloads.length
    ? `- **Desktop app:** zerohead in a window of its own, which sets up everything on its first start. Downloads:\n${downloads.map(line => '  ' + line).join('\n')}\n`
    : ''
  const optional = [
    `- [Complete LLM documentation bundle](${site}/llms-full.txt): Single-file plain-text export of zerohead docs, use cases, architectural comparisons, changelog, and privacy policy.`,
    `- [Changelog](${site}/changelog): Release history and shipped changes through v${appVersion}.`,
    `- [Build from source](${site}/docs/contributing/build-from-source): Build the Rust server and the apps from source and run tests.`,
    `- [Privacy policy](${site}/privacy): What zerohead, zerohead.app, and zerohead Connect store and why.`
  ]
  if (repo) {
    optional.push(
      `- [GitHub repository](${repo}): Public MIT-licensed source code on GitHub.`,
      `- [README](${repo}/blob/main/README.md): Repository overview and development commands.`,
      `- [MIT License](${repo}/blob/main/LICENSE): Full license text.`
    )
  }
  if (installerReady) {
    optional.push(`- [Linux and macOS install script](${site}/install.sh): Inspectable shell installer.`)
  }
  if (macosWindowsReady) {
    optional.push(`- [Windows PowerShell install script](${site}/install.ps1): Inspectable PowerShell installer.`)
  }

  return `# zerohead

${summary}

zerohead runs agents on your computer, with apps for Windows, macOS, Linux and Android. Give an agent a task in its chat and follow the parts it hands to teammates. Results come back to the chat. Agents share company memory and skills. The Inbox collects questions, approvals and reports.

- **Current release:** \`v${appVersion}\` (MIT license).
- **Supported systems:** Linux (\`x86_64\`), macOS on Apple Silicon (Intel Macs are not supported), and 64-bit Windows 10/11 (\`x64\`).
${app}- **Prerequisites:** \`git\` (Git for Windows on Windows) and at least one supported agent CLI installed and signed in.
- **Agent adapters:** Built-in adapters for Claude Code, Antigravity (\`agy\`), Codex, OpenCode, Cursor (\`cursor-agent\`), Pi, seven more tools through the Agent Client Protocol (Gemini CLI, Grok Build, GitHub Copilot, goose, Qwen Code, Kimi Code, Mistral Vibe), local Process scripts, and HTTP services.
- **Sandboxing:** zerohead adds no OS sandbox around agent processes by default (Claude Code has no built-in sandbox on Windows). Optional per-project Docker container and SSH sandboxes are supported, plus adapter-level sandbox flags where available (Codex, Antigravity).
- **Local storage & account:** ${localAccount}

## Get started

- [Home](${site}/): Product overview, ${app ? 'downloads' : 'install commands'}, spend-safety rules, and use cases.
- [Install](${site}/docs/get-started/install): ${app ? 'Download the desktop app for Windows 10/11 (\`x64\`), Apple Silicon macOS or Linux (\`x86_64\`), what to press the first time, where things are, updates, removal, and the install commands.' : 'Install zerohead on Linux (\`x86_64\`), Apple Silicon macOS, or Windows 10/11 (\`x64\`), prerequisites, service setup, updates, and uninstall.'}
- [Sign in](${site}/docs/get-started/sign-in): Make the account, save the recovery code, and let the next phone or computer in by comparing two numbers.
- [Your first task](${site}/docs/get-started/your-first-task): Connect an agent CLI, create a company and agent, assign a task, and set a monthly spending budget.

## Use cases

- [Use cases overview](${site}/use-cases): Practical ways founders and engineers run AI agents locally with zerohead.
- [Solo founders](${site}/use-cases/solo-founders): Run a small team of agents for engineering, research, and operations from one computer.
- [Coding teams with Git worktrees](${site}/use-cases/coding-teams-with-git-worktrees): Isolate parallel coding tasks on per-task Git branches with diff review, merge actions, and optional Docker or SSH sandboxes.
- [Phone and Telegram approvals](${site}/use-cases/phone-and-telegram-approvals): Decide approvals, answer questions, and create quick tasks from your phone with the zerohead app or a single-owner Chat bridge.
- [Budget-safe agent runs](${site}/use-cases/budget-safe-agent-runs): Bound subscription usage and API spend with finite runs, fail-closed monthly budgets, per-call approvals, and fallback models.

## Comparisons

- [Comparisons overview](${site}/compare): How zerohead compares with other AI agent apps and other ways to work.
- [Grok Bot alternatives](${site}/compare/grok-bot-alternatives): Three free apps that run a team of AI bots on your own computer, and which one to pick.
- [zerohead and Grok Bot](${site}/compare/zerohead-vs-grok-bot): Whose computer the bots work on, who picks the AI, price and limits.
- [zerohead and OpenBot](${site}/compare/zerohead-vs-openbot): Use at work, spending limits, phones and sharing.
- [zerohead and MausBot](${site}/compare/zerohead-vs-mausbot): Approvals, spending limits, cloud and license.
- [Local control plane vs. cloud-hosted agent platforms](${site}/compare/local-control-plane-vs-cloud-agent-platforms): Tradeoffs between running agents locally with zerohead and delegating to a cloud-hosted agent platform.
- [Zerohead vs. raw terminal tabs and cron scripts](${site}/compare/zerohead-vs-terminal-tabs-and-cron-scripts): When ad-hoc terminal sessions and shell cron jobs are enough, and when a local control plane pays off.

## Agent adapters

- [Claude Code](${site}/docs/agents/claude-code): Built-in adapter for Claude Code CLI with permission modes, tool allow/block lists, and 5-hour/7-day usage windows.
- [Antigravity](${site}/docs/agents/antigravity): Built-in adapter for Google Antigravity CLI (\`agy\`) with model discovery, effort levels, and optional \`--sandbox\`.
- [Codex](${site}/docs/agents/codex): Built-in adapter for Codex CLI with workspace-write sandbox settings.
- [OpenCode](${site}/docs/agents/opencode): Built-in adapter for OpenCode CLI with provider/model discovery and OpenRouter support.
- [Cursor](${site}/docs/agents/cursor): Built-in adapter for \`cursor-agent\` and how zerohead configures its MCP entry.
- [Pi](${site}/docs/agents/pi): Built-in adapter for Pi CLI signed in via provider API keys or OpenRouter.
- [Scripts and HTTP](${site}/docs/agents/scripts-and-http): Use any local script, program, or HTTP service as a zerohead agent.
- [More AI tools](${site}/docs/agents/more-tools): Gemini CLI, Grok Build, GitHub Copilot, goose, Qwen Code, Kimi Code, Mistral Vibe, or another program that speaks the Agent Client Protocol.
- [The zerohead CLI inside a run](${site}/docs/agents/the-cli-inside-a-run): Call zerohead task, memory, and approval tools from a shell inside a run.

## Using zerohead

- [Companies and agents](${site}/docs/using-zerohead/companies-and-agents): Companies, org trees, projects, and per-agent settings.
- [Move from Grok Bot](${site}/docs/using-zerohead/move-from-grok-bot): Bring a bot's instructions, skills, routines and notes over, paused.
- [Company graph](${site}/docs/using-zerohead/company-graph): A read-only map of teams, agents, projects and tasks with their real links.
- [Interactive cards and saved views](${site}/docs/using-zerohead/agentic-gui) covers charts, interactive pages, decisions, reviewed changes and live views.
- [Command bar and Operator](${site}/docs/using-zerohead/operator) explains local search, optional inspection and costs.
- [Tasks and runs](${site}/docs/using-zerohead/tasks-and-runs): Start a task in chat, follow its conversation and understand automatic retries and limits.
- [Company memory](${site}/docs/using-zerohead/company-memory): Shared Markdown pages in a git repository with reversible commits and trust-based approval.
- [Budgets and approvals](${site}/docs/using-zerohead/budgets-and-approvals): Monthly dollar limits, subscription usage windows, fail-closed budget checks, and human approvals.
- [Worktrees and sandboxes](${site}/docs/using-zerohead/worktrees): Per-task Git worktrees, diff review, merge/PR actions, and optional Docker or SSH sandboxes.
- [Connectors](${site}/docs/using-zerohead/connectors): Grant outside MCP servers and Composio apps to agents with per-tool enable/disable switches, per-call approval gates, and audit logs.
- [Project trackers](${site}/docs/using-zerohead/project-trackers): Direct two-way sync between company work tasks and Linear or ClickUp with approval-gated writes, local-first polling, and optional signed webhooks.
- [Composio](${site}/docs/using-zerohead/composio): Connect Gmail, Google Calendar, Slack, GitHub, Linear, Notion, and event triggers through your own Composio project.
- [OpenRouter](${site}/docs/using-zerohead/openrouter): Run Pi and OpenCode agents on OpenRouter models with one locally sealed key.
- [Fallback models](${site}/docs/using-zerohead/fallback-models): Automatically fall back to a backup model when a primary tool hits a usage window, signs out, or is rate-limited.
- [Routines](${site}/docs/using-zerohead/routines): Schedule recurring tasks on daily, weekday, or hourly intervals, one at a time.
- [Teams](${site}/docs/using-zerohead/teams): Group agents into nested teams under a manager.
- [Hiring and instructions](${site}/docs/using-zerohead/hiring-and-instructions): Let agents request new hires for your approval and maintain their own instructions.
- [Skills](${site}/docs/using-zerohead/skills): Store reusable Personal and Company Skills in git-backed Markdown, link local folders, invoke them with \`/\` commands, and improve them from run feedback.
- [Slash commands](${site}/docs/using-zerohead/slash-commands): Inline \`/\` autocomplete for zerohead control commands, Personal and Company Skills, and zero-token discovered harness commands with per-surface safety rules.
- [Inbox and reporting up](${site}/docs/using-zerohead/inbox): Single read/unread, decision-only Inbox for questions, decisions, approvals, reviews, and manager escalations.
- [Agents on their own](${site}/docs/using-zerohead/agents-on-their-own): Run independent agents outside the team with isolated private memory.
- [Chats](${site}/docs/using-zerohead/chats): One lasting chat with each agent, threads for separate subjects, and what a bot remembers.
- [Personal Assistants](${site}/docs/using-zerohead/assistants): Where Assistants went in the app.
- [Old chats](${site}/docs/using-zerohead/chat): Read or delete earlier conversations and continue one with a bot.
- [Library](${site}/docs/using-zerohead/library): Find pages, files and skills. Search documents by name and open the original task or chat.
- [Media attachments](${site}/docs/using-zerohead/media-attachments): Pictures, video, audio, links and documents (PDF, XLSX, CSV, TXT or Markdown up to 25 MiB) on tasks, comments and chats.
- [Voice dictation](${site}/docs/using-zerohead/voice-dictation): App-wide voice dictation, local \`whisper-cli\` checks and managed installs, and OpenAI-compatible HTTPS API mode.
- [Managed browser](${site}/docs/using-zerohead/managed-browser): Isolated per-company local Chromium browsing with SSRF and domain guardrails, write approvals, governed browser tools, and remote Human Takeover.
- [Templates and Export](${site}/docs/using-zerohead/templates): Start from built-in company templates and export/import portable secret-stripped bundles paused-first.
- [Account and devices](${site}/docs/using-zerohead/account-and-devices): Who is in your account and who may let others in, the recovery code, starting again, signing out, and deleting the account.
- [Several computers](${site}/docs/using-zerohead/several-computers): Use one computer's agents from another, or give each its own.
- [Save everything to a file](${site}/docs/using-zerohead/save-and-restore): One locked file with everything, and setting up another computer from it.
- [Chat bridge](${site}/docs/using-zerohead/chat-bridge): Act on approvals, questions, and quick tasks from Telegram, Slack, or WhatsApp without opening inbound ports.
- [Notifications](${site}/docs/using-zerohead/notifications): What your computer and your phone tell you, and the live status of running agents.
- [Updates](${site}/docs/using-zerohead/updates): Signed automatic updates between runs, signed release notes, and how to switch to notify-only or off.

## Reference

- [Settings](${site}/docs/reference/settings): Server environment variables, CLI flags, data folder layout, and defaults.
- [Command line](${site}/docs/reference/command-line): Complete \`zerohead\` CLI commands and flags.
- [Working from the command line](${site}/docs/reference/owner-commands): Read replies, answer the Inbox, approve requests and stop runs from a terminal.
- [Usage statistics](${site}/docs/reference/usage-statistics): What zerohead sends about its use once a day, and how to turn it off.

## Optional

${optional.join('\n')}
`
}

export function fullFeed({ siteUrl: site, repoUrl: repo, version: appVersion, installer, install, clone, docs, guides, pages, home }: Manifest) {
  const { ready: installerReady } = installer
  const downloads = downloadLines({ siteUrl: site, install })
  const headerLines = [
    '# zerohead — Complete Documentation & Reference',
    '',
    '> Local-first control plane for running a company of AI agents on your own computer.',
    '',
    `- Canonical site: ${site}`,
    `- Version: ${appVersion}`,
    '- License: MIT'
  ]
  if (repo) headerLines.push(`- Source repository: ${repo}`)
  headerLines.push(
    `- Concise index: ${site}/llms.txt`,
    `- Sitemap: ${site}/sitemap.xml`
  )

  const summarySection = [
    '## 1. Product Summary & Verified Constraints',
    '',
    'zerohead runs on your computer, with apps for Windows, macOS, Linux and Android. Give tasks to agents in chat. They can hand parts to teammates, share company memory and skills, and bring the results back to the chat.',
    '',
    `- **Current release:** \`v${appVersion}\` (MIT license).`,
    '- **Supported systems:** Linux (`x86_64`), macOS on Apple Silicon (Intel Macs are not supported), and 64-bit Windows 10/11 (`x64`).',
    '- **Prerequisites:** `git` (Git for Windows on Windows) and at least one supported agent CLI installed and signed in.',
    '- **Agent adapters:** Claude Code, Antigravity, Codex, OpenCode, Cursor and Pi. Seven more work through the Agent Client Protocol (Gemini CLI, Grok Build, GitHub Copilot, goose, Qwen Code, Kimi Code, Mistral Vibe). Scripts and HTTP services can also take tasks.',
    '- **Sandboxing:** zerohead adds no OS sandbox around agent processes by default (Claude Code has no built-in sandbox on Windows). Optional per-project Docker container and SSH sandboxes are supported, plus adapter-level sandbox flags where available (Codex, Antigravity).',
    '- **Run limits:** A task can continue once after a timeout. After three consecutive failures an agent needs the owner before another try. Budget and usage checks apply to new runs. Unpriced usage does not count towards a dollar budget.',
    `- **Local storage & account:** ${localAccount}`
  ].join('\n')

  const installLines = ['## 2. Installation Overview', '']
  if (!installerReady) {
    installLines.push(`The installer is not yet enabled in this build. See ${site}/docs/get-started/install.`)
  } else {
    const start = install.start
    if (downloads.length) installLines.push('The desktop app:', '', ...downloads, '', 'With a terminal instead:', '')
    const activeCommands = start?.commands?.length
      ? start.commands
      : start?.code
        ? [{ label: 'Linux (x86_64)', code: start.code, note: undefined }]
        : []
    for (const cmd of activeCommands) {
      if (cmd.label) installLines.push(`- **${cmd.label}:** \`${cmd.code}\``)
      else installLines.push(`- \`${cmd.code}\``)
      if (cmd.note) installLines.push(`  - ${cmd.note}`)
    }
    const scripts = start?.scripts ?? []
    const allowedScripts = scripts
    if (allowedScripts.length) {
      installLines.push(
        `- **Inspectable installer scripts:** ${allowedScripts.map(s => `${site}${s.href}`).join(', ')}`
      )
    }
    if (start?.requires) installLines.push(`- **Requirements:** ${start.requires}`)
    installLines.push(`- **Full guide:** ${site}/docs/get-started/install`)
  }

  const format = (page: Page) => [
    '---',
    `### ${page.title}`,
    `Source: ${site}${page.path}`,
    `Description: ${page.description}`,
    '',
    formatFeedMarkdown(page.body, page.file, clone, downloads),
  ].join('\n')

  const guidePages = (index: Page, links: { to: string }[]) => [
    index,
    ...links.filter(link => link.to !== index.path).map(link => {
      const page = pages.get(link.to)
      if (!page) throw new Error(`Missing guide ${link.to}`)
      return page
    }),
  ]
  const parts = [
    headerLines.join('\n'),
    summarySection,
    installLines.join('\n'),
    ['## 3. Documentation', ...docs.filter(doc => repo || !doc.path.startsWith('/docs/contributing/')).map(format)].join('\n\n'),
    ['## 4. Use Cases', ...guidePages(guides[0].index, home.guides.useCases).map(format)].join('\n\n'),
    ['## 5. Comparisons', ...guidePages(guides[1].index, home.guides.comparisons).map(format)].join('\n\n'),
    ['## 6. Changelog', format(pages.get('/changelog')!)].join('\n\n'),
    ['## 7. Privacy Policy', format(pages.get('/privacy')!)].join('\n\n'),
  ]
  return parts.join('\n\n') + '\n'
}

---
title: Solo founders
description: Run a small team of AI agents for engineering, research, and operations on your own computer with shared git memory, starter templates, and a decision-only Inbox.
seo:
  title: Run an AI agent team as a solo founder · zerohead
---

Ask Ada to prepare a launch. She can give Bo the website changes and Cy the announcement. Follow both parts in Ada’s chat and read her answer there when they finish.

## Start from a template instead of a blank slate

On the first screen select **Use a template**. Choose from four starting points:

- **Solo SaaS Founder:** Ada, Bo and Cy, with routines, skills and notes for a launch.
- **Software Engineering Team (`software-eng-team`):** An engineering lead with specialist builders, team memory, and monthly team budget structure.
- **Growth & Outreach Studio (`growth-outreach-studio`):** Growth lead, content writer, and research assistant with content guidelines and skills.

- **Personal Notes & Actions:** one assistant to organise notes and follow up on them.

Choose a connected tool for each agent. Agents and routines start paused. Set a budget, check the notes and attach your working folders in **More → Projects** before you resume the agents.

## Separate ongoing company work from quick side questions

Founders switch constantly between durable product tasks and quick 1-on-1 thinking. zerohead keeps those lanes separate so your task board stays clean:

- **Company tasks:** open the agent’s chat, select **+ → Create task** and describe the job. **Tasks** shows work across the company. Its own box adds a todo for you.
- **[Chats](/docs/using-zerohead/chats):** One lasting chat with each of your agents, and threads for separate subjects. Any message can become a tracked task.
- **[Old chats](/docs/using-zerohead/chat):** Read earlier conversations and continue one with a bot in a thread of its own.

## Build institutional memory that survives across sessions

Prompting agents from scratch every morning wastes time and money. In zerohead, durable knowledge lives in plain Markdown files inside a git repository per company:

- **[Company memory](/docs/using-zerohead/company-memory):** Decisions (`decisions/`), reusable playbooks (`skills/`), and verified facts (`knowledge/`). Every write is a git commit you can diff or undo in one click, and low-trust agents submit proposals for your approval before anything commits.
- **[Company Skills](/docs/using-zerohead/skills):** Reusable playbooks with optional YAML frontmatter (`when_to_use`, `triggers`, `applies_to`) loaded via a compact prompt index so agents read full skills only when relevant. After any finished run, you can rate it (`👍`/`👎`), save the workflow as a new skill, or fix an existing skill.
- **[Company bundles](/docs/using-zerohead/templates):** reuse a company’s setup. To move your work and history too, [save everything to a file](/docs/using-zerohead/save-and-restore).

## Check in on decisions, not status noise

Instead of scrolling through logs across five terminals, zerohead's **Today** and **[Inbox](/docs/using-zerohead/inbox)** separate what needs your attention from what can wait:

- **Needs you** surfaces only pending approvals, questions, 2-to-4-option decisions, and unassigned team tasks.
- **Employee escalation (`report_up`)** sends questions from sub-agents to their manager agent first, waking the manager without interrupting your Inbox.
- **Scheduled [Routines](/docs/using-zerohead/routines)** run recurring checks (daily, chosen weekdays, or every few hours) one open task at a time, with per-routine notification controls (`Each time`, `Only when it needs me`, or `Never`).
- **Inline [media attachments](/docs/using-zerohead/media-attachments)** let agents attach screenshots, short videos, or links directly to a task answer or a chat reply so you inspect visual work without hunting through `/tmp`.

## Practical boundaries to keep in mind

- **Runs happen while your computer is on and logged in:** zerohead runs as your user's background service (`systemd --user` on Linux, LaunchAgent on macOS, scheduled task on Windows). If your laptop sleeps or shuts down, scheduled routines are skipped rather than piled up into a burst when you wake it. On Linux, `loginctl enable-linger` keeps the service running after SSH logout if you choose.
- **No default OS sandbox:** By default, agents run with your user's permissions on your machine. Use per-task [Git worktrees and optional Docker or SSH sandboxes](/docs/using-zerohead/worktrees) when isolating code changes.

## Next steps

- [Install zerohead](/docs/get-started/install) on Linux (`x86_64`), Apple Silicon macOS, or Windows 10/11 (`x64`)
- [Templates and Export](/docs/using-zerohead/templates)
- [Phone and Telegram approvals](/use-cases/phone-and-telegram-approvals)
- [Budget-safe agent runs](/use-cases/budget-safe-agent-runs)

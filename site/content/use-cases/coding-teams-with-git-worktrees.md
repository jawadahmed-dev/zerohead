---
title: Coding teams with Git worktrees
description: Run parallel coding agents on isolated Git branches and worktrees, inspect unified diffs, merge or open pull requests cleanly, and isolate projects in Docker or SSH sandboxes.
seo:
  title: Parallel AI coding agents with Git worktrees · zerohead
---

Running two coding agents in the same working directory breaks quickly: untracked files collide, half-finished edits bleed across branches, and your own editor state gets overwritten mid-task.

zerohead solves this with first-class per-task **[Git worktrees](/docs/using-zerohead/worktrees)** and optional **Docker** or **SSH** project sandboxes, built directly into the task lifecycle in the app.

## One branch and worktree per task

Newly added Git projects default to **Worktree** mode (existing projects keep **In place** until you switch them, and you can override workspace mode per agent or per task).

When an agent starts work on a Worktree-mode task:

1. **Isolated checkout:** Before the first run begins, zerohead creates `<company dir>/worktrees/<task-id>` on a dedicated branch named `zerohead/<task-slug>-<short-id>` off the project's base branch.
2. **State persists across rounds:** Follow-up comments, approval resumes, and manual re-runs reuse the same worktree and branch so the agent keeps its commits and in-progress edits.
3. **Fail-closed Git checks:** If a project is configured for **Worktree** mode and its `.git` directory is missing or unreadable, zerohead stops the run cleanly before starting the agent rather than silently falling back to running in place.

## Review diffs, merge, or open pull requests from the task page

Open the task from its card in chat. Select **Details → Worktree changes** to see the branch and file counts.

- **Show changes:** select a file to read what changed.
- **Clean merges:** Choose **Squash & merge** (default, prefilled with `Task #<n>: <title>`), **Merge commit**, or **Fast-forward only**. zerohead verifies that both the worktree and your main checkout are clean before merging, and aborts cleanly with the conflicting file list if a conflict occurs.
- **Open PR:** Push the task branch to `origin` and open a pull request when the GitHub CLI is installed and signed in, or get a direct compare link for your Git host.
- **Open in your editor:** Copy the branch name or local worktree path in one click if you want to inspect or finish a change locally.
- **Safe cleanup:** Merged or empty clean worktrees on finished tasks are cleaned up automatically after 24 hours (or immediately on merge). Worktrees with uncommitted files or unmerged commits are **never** deleted without your explicit confirmation — they are kept for 30 days and surfaced as a single Inbox notice.

## Add Docker or SSH sandboxes when you need process isolation

By default, zerohead adds **no OS sandbox** around agent processes on any platform — agents run with your local user permissions (on Windows specifically, Claude Code also has no built-in sandbox and requires Git for Windows).

When you want stronger filesystem, network, or process boundaries on a repository, edit the project under **More → Projects** and select an execution sandbox:

- **Docker container:** Runs each agent invocation inside a locked-down container with a read-only root filesystem, dropped Linux capabilities, and CPU, memory, and process limits. Each run works on an isolated copy of the task branch and syncs commits and edits back when the run finishes. Local repository hooks and Git configuration are never mounted into the container, and zerohead exposes only its tool endpoint with a single-run token.
- **SSH machine:** Runs the agent non-interactively on a remote host over SSH with reverse local port forwarding so the remote agent reaches zerohead's tool endpoint without opening any public inbound port.

Open **Advanced** on the project form and select **Test connection** before saving. Under **Settings → Your team’s rules → Worktrees and sandboxes**, you can turn on **Require a Docker or SSH sandbox for low-trust agents**.

## Pair worktrees with org structure and fallback models

For an engineering team of agents (for example, a tech lead delegating independent bug fixes or features to specialist builders):

- **Run limits:** start with two runs at once, plus one place for your messages. Check [automatic retries and timeouts](/docs/using-zerohead/tasks-and-runs#when-work-fails) before scheduling work.
- **Tools:** [connect a tool](/docs/get-started/your-first-task#connect-an-agent-tool) for each agent. Tools that use the Agent Client Protocol cannot run in a sandbox.
- **Fallback models:** choose [backup models](/docs/using-zerohead/fallback-models) for when your usual tool reaches a usage limit.

## Next steps

- [Worktrees and sandboxes documentation](/docs/using-zerohead/worktrees)
- [Tasks and runs](/docs/using-zerohead/tasks-and-runs)
- [Zerohead vs. raw terminal tabs and cron scripts](/compare/zerohead-vs-terminal-tabs-and-cron-scripts)
- [Install zerohead](/docs/get-started/install)

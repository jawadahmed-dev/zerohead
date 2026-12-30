# 61. Commits co-authored by zerohead

**Status:** a note for later (the owner, 2026-12-30). Not designed in detail, not built.

## What the owner asked for

Every GitHub commit made through zerohead also names zerohead as a co-author, with the email
`no-reply@zerohead.app`. The commit ends with this trailer:

```
Co-authored-by: zerohead <no-reply@zerohead.app>
```

It is added to the credit that is there already. The author stays who it is today, and a trailer from
the agent's own tool (Claude Code, for example) stays too.

## Where commits come from today

- **An agent in a run.** It runs `git commit` itself, in the project's folder, a task's worktree or a
  sandbox. zerohead does not touch the message. These are most of the commits.
- **zerohead's own merge of a task's branch** (squash or merge commit):
  `git_commit_with_fallback_author` in `crates/engine/src/worktrees.rs`. A fast-forward makes no commit.
- **Memory and skill repositories** (`crates/memory`). They stay on the computer, so they are
  probably out of scope.

`git_with_author` in the same file falls back to `zerohead@localhost` when git has no email set. Use
`no-reply@zerohead.app` there too, so zerohead has one address.

## To work out

- **How to reach an agent's commits.** A line in the prompt is easy, but an agent can forget it. A
  `prepare-commit-msg` hook for the run is reliable, but setting `core.hooksPath` turns off the
  repository's own hooks unless ours calls them. It must also work in worktrees, Docker and SSH, and on
  Windows. Never change the owner's global git settings or leave a hook in his repository.
- **No doubles.** Amend, rebase and squash must leave one trailer. `git interpret-trailers
  --if-exists addIfDifferent` can do this.
- **Commits made on GitHub.** A pull request squashed there, or a commit made through a connector,
  never passes through local git.
- **The name and picture on GitHub.** GitHub links a co-author to a profile only when the email belongs
  to a GitHub account. That needs an account for zerohead with `no-reply@zerohead.app` added and
  verified, so the address must be able to receive that one email.
- **A switch.** Should the owner of a company be able to turn it off? Some repositories have rules
  about commit messages. If so, it needs a setting in the web, terminal and phone apps.
- **Words.** The website's docs should say that zerohead adds this line.

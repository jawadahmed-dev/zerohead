# 57. Work that runs out of time goes on once

Approved by the owner on 2026-12-29 and built the same day. API level 87, no migration.

27 of his runs had reached the 30 minutes, he had typed "continue" 17 times, and he had asked for no message about a timeout. So the first one is nobody's business, and the second one is a question.

## What happens

| The time limit ends a run | What zerohead does |
|---|---|
| The first time for this piece of work | One more run of the same agent on the same task. No Inbox item and no push. The task says "Ran out of time, continuing" |
| Again, or the switch is off | One Inbox item (`time_limit`) with **Continue** |
| The task is closed, blocked, somebody else's, or waits for an answer or approval | Nothing starts. It is told like a failed run |
| Something else already starts the next run | Nothing more starts |
| Talk in a chat, a summary, an operator turn | As before. They have limits of their own |
| A script or a web service | It is never started again by itself, because it cannot be told to go on from where it was |

**Once** is counted from the owner's last word or press, or the last run that ended well. It is read from what woke the runs (`wake_causes`), never from a counter, so timeouts cannot follow each other.

**Continue** is the owner's press. It starts one run, once for each press, and that work may then go on by itself once again.

## Spending

The follow-up is an ordinary wake-up of the kind `time_limit`, written in the transaction that ends the run (`time_limit::after_run`). A restart neither loses nor doubles it. It belongs to the same root, and budgets, usage windows, holds, pauses, `runs_per_hour`, `max_runs`, an update and the run limit are checked when it is admitted. When a check cannot be made, nothing starts.

The next run is told that time ran out, that its files are as they were, to look first at what is done, and not to repeat anything sent outside (`OUT_OF_TIME_NOTE`).

## Settings

**Time limit of one run** (`run_minutes`, 5 to 240, 30 by default) and **Continue by itself when time runs out** (`continue_after_time_limit`, on) are install-wide, beside **Runs at once**. `--run-timeout-s` and `ZEROHEAD_RUN_TIMEOUT_S` win for their process. A run keeps the limit it was admitted with (`runs.time_limit_ms`). The terminal has no page for the run limits, so it has none for these. It has **Continue** in its Inbox (`c`).

## Tests

`cargo test -p zerohead-store --lib time_limit`, `cargo test -p zerohead-engine --test time_limit` (every run times out: two runs and no more), `cargo test -p zerohead-server --test instance_settings`, `web/src/components/TimeLimitCards.test.tsx`, `InboxTest.kt`.

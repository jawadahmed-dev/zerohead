# 59. Steps that follow each other

Approved by the owner on 2026-12-29 (`plan/56` §3) and built the same day. API level 89, company migration `steps`.

"Every evening Ada writes a post, then Bo checks it, then Cy publishes it." A routine, or a trigger that creates a task, names up to **five** more steps: who, and what in words. When the task of one step is done, zerohead makes the task of the next.

It is a straight line. There are no branches, conditions, loops or parallel steps, and a step never starts a routine or a trigger.

## 1. Words

- A **step** is an agent and what it should do. The routine's own task is step 1.
- An **occasion** is one time the line runs: one due time, one press of Run now, or one event. It is kept only when there are steps. Its steps are kept as they were when it began.

## 2. Rules

| What happens | What zerohead does |
|---|---|
| A step's task is done | It makes the next one, in the transaction that closes the task. If a run of that task still goes, in the transaction that ends the run, because the answer is there only then |
| Blocked or in review | It waits |
| Cancelled | The line stops, the owner gets one Inbox item, and nobody is woken |
| The agent of the next step is archived or deleted | The same, before that step's task is made |
| The task is opened again and closed again | The next step is not made a second time |
| The routine or trigger is paused, changed or deleted | The step that is open goes on, and those after it do not start. A change of who is told, of how a limit ends, or a resume is no change of the work |
| A due time comes while a step is open | Nothing is made: "Skipped: the last one is still at step 2 of 3." |
| An event comes while a later step is open | It is listed with that reason, and is not put into another agent's task |

**Go on** (`steps.go_on`) lets a stopped occasion go on where it stopped, by the owner only, with another agent for the next step when its own is gone. It works for the newest occasion of a routine or trigger. Opening a cancelled step's task again takes the line up as well.

Only the last step's result goes to the Inbox as the routine's result.

## 3. Spending

- **One start.** A step's task begins from the task before it (`Start::TaskEdge`), so all runs of an occasion belong to one root. Whatever limits that root limits every step: at a run limit the next step's task is there and waits, and **Go on** and **Continue** do not reset it.
- **One occasion counts once** toward 24 a day, one an hour, and a trigger's caps. So the most tasks a day is six times what it was, all named by the owner.
- **Exactly once.** `occasions.position` only goes up, by compare and swap. A step has at most one task. An occasion is open at most once for each source, by a unique index.
- **Nothing is lost.** Making the next step runs in a savepoint and never fails the change that closed the task. The recovery at start and every pass of the scheduler look for an occasion whose turn has come.
- The new task wakes its agent like any other, so a pause, a budget, a usage limit and a tool that is not connected hold it.

## 4. What is handed on

The next task's description has what the step should do, then the answer of the step before it as outside words: the last successful run's result, or else the agent's last comment, at most 8,000 characters. Up to ten of its files are copied.

**Low trust.** The words of an agent with low trust never go to another agent. Saving such a line is refused, and it is checked again when the step starts, for whoever wrote the words and the files. Such an agent can be the last step, or be followed by itself.

**Work one bot asked another for** (`plan/51` §5). A routine with steps cannot be run from it, because the line would hand words on around those rules. The settings about bots asking each other do not apply to steps: the owner set each of them himself.

## 5. Agents

An agent can ask for steps with `routine_*` and `trigger_*`, for itself and agents below it. The owner's approval shows every word. Running, resuming or deleting needs every step's agent in reach. Pausing does not. What the owner wrote for an agent outside its reach is not shown to it.

## 6. Where it is

- **Web and phone:** **What follows** in New routine, on a routine's page and at a trigger. The last occasion stands under it with each step's state and task, and **Go on**. A step's task shows the same line. Every week still has a routine once a day.
- **Terminal:** a trigger's steps and its last occasion are shown, not changed. The terminal has no routines.
- **Company files:** a routine's steps go along whole, or not at all with a warning.
- A computer below level 89 is asked for nothing of this.

## 7. Tests

`cargo test -p zerohead-engine --test steps` (fixed clock), `--test triggers`, `cargo test -p zerohead-server --test mcp`, `web/src/pages/Steps.test.tsx`, `web/src/lib/steps.test.ts`, and `StepsTest.kt` and `StepsScreensTest.kt` in `mobile/`.

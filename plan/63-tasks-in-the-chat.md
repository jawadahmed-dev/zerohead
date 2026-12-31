# 63. Tasks in the chat

Status: the owner's idea of 2026-12-30, being built for the new apps (plan 61), before their first release. The web app goes, so it stays as it is.

## 1. Why

In his words: once an agent has an answer for a task, it stays in the Tasks view. It should come to the chat, so that there is one place to go back and forth with the agent, which makes tasks by itself and comes back with their results. A task can be opened from there, and one can go back and forth inside it too.

And a fault: after he writes to a task, the page does not change to the new part. It keeps the last answer on the screen until the next one is there (`answer` in `TaskScreens.kt`, `lastAnswer` in `TaskDetailPage.tsx`), so it looks as if nothing happened.

What is there already: work a bot starts from its chat is a card in that chat, and its result comes back there (plan 51 §4.2). What a person, a routine, a trigger or a manager gives an agent never shows up in its chat.

## 2. A task is a conversation (part A, apps only)

* What was asked, the agent's answers, the owner's messages, requests, questions, cards and files stand one below the other in the order of time, the newest at the bottom, with the box to write in below. It looks and scrolls as a chat does and uses its parts (`screens/chats`), also the live step, the Markdown and the keys.
* After **Send** his message is there at once, and under it "Ada is working" with the step. When nothing starts, it says why (held, paused, a place to run is missing, the tool is not connected). The answers before it stay above, as in a chat. Nothing says "round" or "History" any more.
* What an agent did between two messages is one closed line under its answer ("What Ada did · 4 min · $0.32"), with the run and the raw log behind it.
* The top has the title, the state in words, **Stop**, **Mark as done** and a button for everything that is not talk: details, links, files changed, subtasks and what it waits for, worktree, trackers, steps, cost. In a wide window that is a panel at the side, which can be closed; on a phone a sheet.
* What needs the owner stands at the bottom, right above the box, and is there without scrolling when the task is opened.
* A long task is drawn in parts, as a long chat is. A task that is opened again stands where new things begin.
* Personal todos keep their simple page.

## 3. Every task comes to its agent's chat (part B, server and apps)

* A task of an agent that can chat has **one card** in that agent's main chat: from its start with the live step and **Stop**, and when it is over with the beginning of the result, **Open** and **Reply**. When it ends, a `result` entry is written at the end of the chat, so it is where one looks, and the card further up becomes one line. A task that waits for the owner says so on its card, with the question or the request itself.
* Which: work given by the owner (New task, Tasks, capture, a message in another app), by a trigger, a routine, a step or a manager. Not: personal todos, chats, what already belongs to a conversation (`origin_chat_id`: it stays in its thread or chat), and what another bot asked for with `ask_bot`, which has its own card.
* **Routines** write no card when they start, only the result, and only as their **Tell me** says: each time, only when the owner is needed, or never. Results of one routine that follow each other without a message between them are one card with "3 earlier".
* A task that gets another agent goes to the other one's chat. The first card says "Given to Milo". A task without an agent, or with one that cannot chat, is only in Tasks.
* **Nothing starts by it,** unless the task itself asked for it (§3c). An entry wakes nobody and is no cause of a run. A **Reply** to a result in the chat is a message in the chat, which starts one reply as every message does, and the bot is told which task it is about. What is written inside the task goes to the task, as today.
* **What the bot knows.** Its next reply in the main chat gets the results that came since, short (1,500 characters each, the newest 5), quoted as what they are. A result of an agent with low trust never becomes an instruction. The rules of `sight_of_task` stay: nothing from a thread gets in.
* **Unread and notifications.** A result counts as unread in that chat. There is no second push: the one for the task's end or its question opens the chat at that card. Reading it in one place (chat, task or Inbox) counts everywhere.
* Tasks and Inbox stay as the overview. A task opens to the same conversation from everywhere, and in a wide window beside the chat it was opened from.
* Tasks from before get no card. There is no filling in.

## 3a. An agent's task is started in its chat, and nowhere else (part C, apps)

The owner, 2026-12-30: tasks cannot be started from the Tasks view. Only in a chat, with a slash command or the plus in its box, where **Create task** opens a dialog for the agent of that chat only.

* **In the chat's box** the plus opens a small menu: **Add files** and **Create task**. `/task` does the same as **Create task**, and words behind it, or words that are in the box already, are filled in.
* **The dialog** is for this agent ("New task for Ada", with its face) and has no choice of another one, no team and no todo: title, what to do, files, and under **More options** priority, project, model, a parent task and what it waits for. After **Create task** one stays in the chat, and the card stands there. In a thread the card and the result stand in the thread.
* **Gone from everywhere else:** **New task** in Tasks and its box, the plus in the sidebar and in the phone's top bar, the shortcut outside of a chat (in a chat it opens the dialog), the line in Search, the box on an agent's page, and **Add subtask** on a task (one writes it to the agent, or picks the parent in the dialog). The setup step on Today opens the chat of the lead with the dialog.
* **Quick Capture** gives words for an agent to its chat and makes no task by itself.
* **Tasks** can only add a todo for the owner himself, which never runs an agent.
* **Stay as they are:** routines, triggers, steps, agents that make tasks, messages from connected chat apps, the commands, and "make a skill of this" on a finished run. An agent that has no chat (a program or a web service) keeps **Create task** on its own page. A task that is there can still be changed, given to somebody else and opened again.
* The server refuses nothing new: this is a rule of the screens.

## 3b. Who works for whom stays visible, and handing work on works as before

The owner, 2026-12-30: the hierarchy must not get lost, and delegation has to work as expected.

* **A task made in a main chat is the same ordinary task as one made in Tasks today:** no `origin_chat_id`, no limit of 12 runs, the same start, the same rights. Only its card tells that it began there. So a manager can hand on as many parts as before, and everybody sees what they saw before. Only a task made in a **thread** belongs to that conversation.
* **What an agent gives to somebody else while it works on a task is a part of that task,** unless it says that it is separate (the owner, 2026-12-30). `task_create` in a run on an ordinary task, for another agent or a team and without `parent_task_id`, takes the task of the run. `parent_task_id: null` means separate. The answer of the tool says which of the two it became, and the prompt says the rule in one sentence. Runs in a chat and tasks an agent makes for itself stay as they are.
* **What an agent hands on from its chat comes back to that chat.** When Ada gives Milo work with `task_create` while she talks with the owner, and not inside a task, nothing says so today: it has no card in her chat, its result shows up in neither chat, and she never goes on. It works as `start_work` does (plan 51 §4.2): a card in the conversation it was handed on in, with Milo's face, his result there, and one reply of Ada once everything she handed on in that reply is over, under the 12 runs of the owner's message. `null` for `parent_task_id` changes nothing here.
* **A part that an agent makes for itself starts nothing,** because no agent wakes itself. The tool says so and that it has to be done in this run. When such a part is still open and nothing runs any more, the card of the whole says that it needs the owner ("Ada left this open: …"), and not that it waits.
* **The card of a task with parts shows them:** each with the agent's face, its title and state, "2 of 5 done", a part that waits for the owner with its question, and the parts of a part folded below it. The same on the result, and it goes on live.
* **Inside the task** a line stands in the conversation where a part was handed on ("Ada gave Milo: Write the text"), with its live state and its result, folded, when it is there. At the top: "Part of Launch page, for Ada" with the way up.
* **In the chat of the agent that got the part** its card says who gave it and for what ("From Ada, for Launch page"). Its result stands there too, but does not count as unread and sends no notification: the owner hears from Ada, once, with the whole. A part that needs him does count, in the chat of the agent he gave the task to, and in the Inbox once.
* **When all parts are over, the one who handed them on goes on by itself, once,** as today (`ChildrenDone`), also when one failed or was stopped. A part whose run failed is still open, so its agent above goes on for it by §3c. Then its result comes to the owner's chat.
* **Stop** on a task with open parts asks whether they stop too. Marking it as done asks as today.
* Teams, "Reports to", the order of the team, giving a task to a team (its manager is asked), and the filter for parent tasks and subtasks in Tasks stay as they are. In the chat with a manager the panel at the side lists who works for it, with what they do now.

## 3c. A task can let its agent go on in the chat

The owner, 2026-12-30: a task has to be able to start the main chat again, and decides by itself whether to, with a tool for it.

* **The tool `go_on_in_chat`** (one field, `why`: at most 600 characters, what is to be done there) is for a run on a task. It starts nothing at once. It is a note on this turn of the task, and the newest call counts. When the turn ends with an answer (done or in review), the result comes to the chat as always, and **then the agent gets one reply there**, with the result and its own note in front of it. It can answer the owner, put several results together, or start the next thing. When it was stopped, nothing follows. When it failed, see below.
* **By default nothing follows.** The result stands in the chat by itself. The prompt says when to use the tool: something was promised in the chat that hangs on this result, the next step is the agent's own, or several results make one answer. Not to say that it is done, and not to ask something: for that there are the answer itself and `flag_for_owner`.
* **Where:** the chat in which the task is told (§3, §3a): the agent's main chat, or the thread the owner made the task in. **A part cannot use it.** Its result goes to the agent that handed it on, which goes on with the whole (§3b), and only the whole can go on in the chat. So the owner hears one voice. Work that came from a chat comes back there anyway (plan 51), so the tool says that and does nothing. The same for an agent without a chat, and for a routine whose **Tell me** says that this end is not told: his setting wins.
* **It cannot go round for ever.** The reply belongs to the start of the task. When that start is bounded, the reply is one of its runs. When it is not (a task made by the owner, a routine, a trigger), the first reply makes **one bounded start of 12 runs for that start**, and everything it leads to is counted there: another reply of a task it spawned, a task the reply writes to and that comes back again, everything. The last of the 12 only answers, then the owner is asked (**Continue** in the Inbox), as for every start in a chat. His next message or task is a new start. It counts as automatic for the hourly limit, and a pause, a budget, a usage limit and **Stop** hold it as any run.
* **Once for each end.** Two devices, a restart or a sweep never make two. Results that end while the chat waits or works make one reply together.
* **The note is the agent's own** and is quoted as that: not the owner's word, it allows nothing, and what a page or a mail wrote into the task does not become an instruction in the chat.
* **One notification,** not two, for the result and the reply that follows it.
* What happened in the task says it in plain words ("Goes on in the chat: …"). There is no setting for it.

**When a task failed, the agent always answers** (the owner, the same day: above all for models that do not work). A run that broke off could call no tool any more, so this needs none.

* The reply comes in the same chat, with the same limits and once for each end. It is given how the run failed (the error in its words, quoted), with which tool and model, and which other ones are set up for this agent. It runs with the chat's own model and the agent's fallback models, so it can answer although the model of the task cannot.
* It says in plain words what happened, and goes on when it can: it tries the task again, with another model or in another way, does it differently, or says what it needs from the owner.
* **The tool `task_try_again`** (the task, a note about what to do differently, and optionally a model and a level) starts a task again whose last run failed and that is still open: one of the agent's own, or one of those below it. Until now an agent could not start its own task again. The new run belongs to the start of the reply, so all tries together end at the 12 runs. A routine or a budget is not changed by it. **The same task is tried again at most twice** without a word of the owner. After its third failure in a row the agent only says what it needs.
* Not for a failure that has a question or a **Continue** for the owner already (a time limit, plan 57), nor when nothing ran. When the same routine or trigger fails several times in a row, only the first failure gets a reply, until one works or the owner writes.
* When the reply cannot run now (a usage limit, a budget, a pause), it waits as any run does. When it fails itself, nothing follows, and the owner hears of the failed task as today.
* **A part that failed** goes to the agent that handed it on, and not to the owner's chat: once no other part of it runs any more, that agent goes on once, with what failed and why, and can try it again, give it to somebody else or do without it. It is told once for each failure, after the fallback models are used up, never for a part that was stopped. It has the same limit of 12 for the start. When that is used up, when the same part failed three times in a row, when that agent fails too, or when its turn ends and the part is still open and at rest (it did not try it again, give it to somebody else, close it or finish the whole), the owner is asked, once, in the chat of the agent he gave the whole to. This asks him and starts no run. Until then the part does not count as waiting for him. A failure must never end with nobody told: when it cannot go to the agent above any more (the whole has another agent now, or one without a chat), it counts for the owner as it did before this rule.

## 4. How

* Company migration `0061_task_entries.sql`. The entries come from one place in the store, in the transaction that makes, gives, starts, ends or reopens a task, as for `handoffs::settle` (`crates/store/src/company/handoffs.rs`, whose list of such places holds for this too), and a sweep in the scheduler's pass catches what was missed. State moves by compare and swap, so a result comes once for each time a task ends.
* `BotEntryKind::Work` and `Result` with a reference to the task. API level 90 is not released yet, so it stays 90.
* Part A changes nothing on the server. The two parts touch different files: A `screens/tasks`, B `crates/`, `screens/chats` and `data/BotChatsApi.kt`.

## 5. Checks

A: every kind of task in every look, phone and window; Send shows the message and the work before any answer from the computer; keyboard (`KeyboardTest`); a task with 300 messages. B: one card and one result for each way a task can begin and end, also twice, after a restart and with two devices; no run starts by any of them (count the runs); **Tell me**; reassigning; low trust; privacy (`bot_privacy`); an hourly routine over a week makes one card.

Delegation, with the fake agent and real runs, in `crates/engine/tests` and once through the server: the owner makes a task in Ada's chat, Ada hands parts to Milo and Nia, and Nia one to Tom below her. Every one runs once, Nia goes on once after Tom, Ada once after both, and one result comes to Ada's chat. The same with a part that fails, one that asks the owner, one that is given to somebody else, one whose agent is archived, more than 12 runs in all, a task given to a team, and Stop with and without the parts. Beside each the same task made as in Tasks today: the same runs in the same order.

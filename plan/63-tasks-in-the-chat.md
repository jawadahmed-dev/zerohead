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
* **Nothing starts by it.** An entry wakes nobody and is no cause of a run. A **Reply** to a result in the chat is a message in the chat, which starts one reply as every message does, and the bot is told which task it is about. What is written inside the task goes to the task, as today.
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

## 4. How

* Company migration `0061_task_entries.sql`. The entries come from one place in the store, in the transaction that makes, gives, starts, ends or reopens a task, as for `handoffs::settle` (`crates/store/src/company/handoffs.rs`, whose list of such places holds for this too), and a sweep in the scheduler's pass catches what was missed. State moves by compare and swap, so a result comes once for each time a task ends.
* `BotEntryKind::Work` and `Result` with a reference to the task. API level 90 is not released yet, so it stays 90.
* Part A changes nothing on the server. The two parts touch different files: A `screens/tasks`, B `crates/`, `screens/chats` and `data/BotChatsApi.kt`.

## 5. Checks

A: every kind of task in every look, phone and window; Send shows the message and the work before any answer from the computer; keyboard (`KeyboardTest`); a task with 300 messages. B: one card and one result for each way a task can begin and end, also twice, after a restart and with two devices; no run starts by any of them (count the runs); **Tell me**; reassigning; low trust; privacy (`bot_privacy`); an hourly routine over a week makes one card.

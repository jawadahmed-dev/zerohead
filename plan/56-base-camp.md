# 56. Base camp: one app, one look

Status: approved by the owner and built in the web app and on the website on 2026-12-28, on `improvement/redesign-app-interface`: the direction (one app in place of Chats and Workspace, one look in place of Classic and Alpine) and everything in §2, with one request in full and the others as lines on Today. No migration and no API level. §4 says what is left.

## 1. The direction

- Today, Tasks, Library, then the team. A teammate opens its chat. Settings is at the foot of the sidebar.
- The team stands in the landscape on Today, each doing what it does now.
- The sun, and its orange in the app's own controls, is only for what needs the owner, always with a number or words.

## 2. Changes made after looking at a competitor

Inspiration only: no layout, picture, character or wording is copied.

| Change | Where | What it needs |
|---|---|---|
| The role beside each name | Sidebar, chat | App only |
| One request in full, the others as one line with both answers | Today | App only. An action outside still shows its exact words before it can be approved |
| Shared work as one card with who does what, and who is still working above the message box | Chat | Mostly app. Hand-offs and threads exist, one card over both is new |
| Regular work as a week | Tasks | Routines exist. The app works out the week, or a new method does |
| Everything together, filtered by kind and by teammate | Library | Pages, pictures, video, sound and skills exist. One list over all of them is new |
| Settings as single lines with their value, and a search | Settings | App only |
| What is left of a subscription | Sidebar, Settings | Usage windows exist, only for tools that report them |

Not taken: a sidebar of icons without words, number tiles and charts on the first screen, a second list beside the sidebar, and dark as the only theme.

## 3. Features for later

Ideas seen in the same place. None is approved or designed. Each needs its own plan, and anything that starts runs has to keep the spending rules of `AGENTS.md`.

| Idea | What it would be here | Today |
|---|---|---|
| Group chat | One chat with several teammates | Bots ask each other, but there is no shared chat. Needs limits on who answers, so it cannot loop |
| Steps that follow each other | "When an order comes in, Bo checks it, then Ada answers", set up in sentences | Routines and app triggers start one task each |
| Documents in the Library | PDF, spreadsheets and text files with a preview | Only pictures, video, sound and links can be attached |
| Folders in the Library | Sort files by subject | Memory has folders, media has none |
| Customers | A list of people and companies the team keeps up to date | `people/` pages in memory |
| Email inside zerohead | Read and answer mail, with drafts by a teammate | Mail apps can be connected, with no mail screen |
| Make a small app or page | Describe it, see it, share it | A teammate can write code, with no preview or sharing |
| Reactions | A thumbs up on a message as a quick answer | Feedback exists on runs |
| Several chats open as tabs | Switch between chats on a computer | One at a time |
| Pin what you use | Choose what stands in the sidebar | Fixed |
| What takes up space | Size by teammate, and a clean-up | Not shown |
| More starters | A gallery of ready teammates and companies | Four starter templates |
| More people | Invite a colleague, with rights | One owner |
| Learn from the owner's browsing | A teammate sees how the owner uses a site in its browser | The owner can take over the browser, nothing is learned from it |

Suggested order: documents in the Library, steps that follow each other, group chat. The first two help every owner early. Group chat is the most visible and needs the most care with spending.

## 4. Left to do, and decided while building

- **The phone apps** have the same shape and look (`mobile/`). Team is the list of chats there, and Teams and settings is in its menu.
- **The website** has the same look since the same day, without the Classic and Alpine switch. Its home page shows a notebook shop as the sample company, in plain words, and leaves the technical details to the docs. The characters are drawn by `design/character/` in both.
- **Classic and Alpine** are used by nothing any more. They are still in `design/tokens.css`, `DESIGN.md` and `design/scripts/check.mjs`, and can be removed.
- **The live notification** (`crates/server/src/live.rs`) does not count questions from the Inbox in "N things need you". Today does, so the two numbers can differ.
- **No box on Today.** The approved picture had a box for new work. The owner decided on 2026-12-28 that Today has none: new work starts in a chat or with **New task**.
- **Approving** stays in its dialog, also from a line on Today, because the exact words must be seen first.
- **The week** is worked out in the app, from each routine's own zone, and shown in the time of the device (`web/src/lib/week.ts`). What was due earlier today is shown only where the computer kept a record.
- **The Library** merges pages and files in the app. Files come in parts, so pages older than the last file are held back until the next part (`web/src/lib/library.ts`).
- **Subscriptions** show only what a tool reports. No line is made up for one that says nothing.

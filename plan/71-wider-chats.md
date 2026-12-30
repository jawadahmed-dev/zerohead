# 71. Wider chats

**Status:** a note for later (the owner, 2026-12-30). Not designed in detail, not built.

In a large window, more than half of the chat area is empty. The messages and the box to write in should
use more of it, as in openbot.run.

## The idea

- **The chat and the message box:** about 960 wide instead of 700, and always as wide as each other. With
  less room they take what there is.
- **Normal text:** at most about 720, because long lines are hard to read.
- **Tables, charts, code, pictures and task cards:** the whole column.
- **The owner's own messages:** on the right, as wide as their text, as now.
- **A setting, Chat width:** **Normal** (the default) and **Full**, which uses the whole window.

## Today

The new desktop app has a column of 700 (`COLUMN` in `mobile/shared/…/screens/chats/DeskChat.kt`), and an
agent's message takes 88% of it (`ChatEntries.kt`). A task's page uses the same frame (`TalkFrame`).

openbot.run (its public code, 2026-12-30) has a chat width setting: narrow is 960, normal at least 1,440
with messages up to 1,200, and full is the whole width.

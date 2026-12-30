# 70. A softer edge where chat messages are cut off

**Status:** a note for later (the owner, 2026-12-30). Not designed, not built.

When a chat is scrolled, the messages end hard under the row with the agent's name, in the middle of a
line of text. The owner finds that this looks strange. They could fade out there instead.

His picture is of the web app, which has no line at that place. The new desktop app has a thin line
under the row (`Hairline()` in `mobile/shared/…/screens/chats/ChatScreen.kt`), but the text is still cut
hard at it. A task's page looks the same.

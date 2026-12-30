# 66. Memory in the Library

**Status:** a note for later (the owner, 2026-12-30). Both changes are decided, not built.

## What the owner asked for

He looked for memory in the Library and thought it was missing. It is there, under another name. He
said yes to two changes:

1. **The Library's tab "Pages" is called "Memory".**
2. **In that tab he chooses whose memory he sees:** the company's, or one agent's.

## What is there today

- **Company memory** is the tab **Pages**. The word "memory" shows only once the tab is open ("Five
  pages in memory.").
- **An agent's own memory** cannot be opened from the Library. The ways there are the agent's page
  (**Open its memory**) and the panel of its chat (**Files and memory**, then **Notes, people, skills**).
- **Everything** and its search hold only the company's pages.

## Where to change it

- **Desktop and phone apps:** `parts` in `screens/library/LibraryScreen.kt` (`mobile/`), where "pages"
  opens `MemoryScreen(here, null)`. That screen already takes an agent (`MemoryRoute(agent)`), so the
  second change is mainly a choice above the list. The new desktop app shares these screens.
- **Web app:** `web/src/components/LibraryTabs.tsx`. It is planned to go, so change it only if it is
  still there.
- **Website:** `32.library.md` and `3.company-memory.md` in `site/content/docs/2.using-zerohead/`.

The tab **Pages** inside memory, beside **Changes**, keeps its name.

## To work out

- **Everything and its search.** Should they also hold the agents' own pages? Ask the owner. If yes,
  each page has to say whose memory it is in.
- **Archived agents.** Their memory can be read and not changed. Are they in the choice?
- **What waits for review.** A page can wait in an agent's own memory. The choice should show where one
  waits, or it is easy to miss.
- **Links.** **Open its memory** should open this tab with that agent chosen, so there is one place and
  not two.

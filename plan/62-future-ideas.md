# Plan 62: ideas for later

**Not approved and not being built.** The owner asked on 2026-12-29 to keep these. They come from a look at [OpenMausBot](https://github.com/milind-soni/OpenMausBot) (Apache-2.0), another app for AI agents, by its README and docs only. Nobody has tried it for this. They are ideas, and no code is taken from it.

The order is a suggestion. An idea needs the owner's yes and a plan of its own before anyone starts. Driving more AI tools through ACP came from the same look and is planned already: [plan 61](61-three-apps-and-sign-in.md) §16.

| | Idea | What it would give | What there is already |
|---|---|---|---|
| **P0** | **One sidebar for all computers.** The team grouped by the computer it lives on, with a filter for one computer | All agents in one place, without switching | One account for several computers, and a switcher (plan 61 §3). A list in groups by team |
| **P0** | **The state of each computer.** Online, last seen, and how much waits for you there | You see which computer needs you or is off | Each computer sends its own notices. "Account and devices" shows when each was last seen (plan 61 §3) |
| **P1** | **Agents that ask agents on another computer** | Teams on two computers work together | On one computer: `ask_bot`, with limits and questions to the owner (`plan/51` §5) |
| **P1** | **A chat with several agents**, with @names | One conversation instead of several | Left out of the first version of Chats on purpose: "They need their own rules for who speaks" (`plan/51`) |
| **P1** | **Charts and tables you can work with, in a chat** | A report you can sort and read where you asked for it | Cards with values, tables and checklists (`plan/46`). Files in the Library (`plan/58`) |
| **P2** | **How full a memory is**, shown per agent | You see what an agent really has in mind | Company, team and agent memory with history (`plan/04`, `plan/51` §6) |
| **P2** | **Memory that is tidied by itself, and a daily journal** | Old notes do not crowd out the important ones | A weekly reflection as a paused routine in the starter templates. Chat summaries (`plan/51` §7) |
| **P2** | **A desktop of its own for an agent**, which you can watch and take over | Work in programs that are not a website, apart from your own screen | The same for a browser: watching, taking over and handing back (`plan/49`). Docker and SSH for commands (`plan/34`) |
| **P2** | **Computer use: agents work in normal programs**, such as Excel. The owner, 2026-12-30: "for later" | Work in programs that have no website and no connector | The browser for websites (`plan/49`). [Cua Driver](https://github.com/trycua/cua) (MIT) does this on Windows, Mac and Linux. Its browser part steers an installed Chrome, Edge or Brave, as ours does. Not tried. Open: approvals for clicks on the owner's own desktop, and a zerohead inside WSL |
| **P2** | **Talking with an agent** | Hands-free | Dictation, and voice notes over the chat bridge. Nothing speaks yet |
| **P2** | **Other AI tools can give your agents work** (an MCP server for the outside) | Ask Ada from Claude or an editor | The tool address `/mcp` is only for zerohead's own runs. The commands of plan 61 §8 come close |
| **P3** | **Lending a computer.** An agent elsewhere may use chosen things on this one | A server agent reads one folder on your PC | – |

## What each has to solve first

- **All computers in one place:** the app holds a connection to each computer at once, and computers can have different versions. Companies stay separate. A computer that is off shows what was last seen, marked as old.
- **Across computers** (asking, lending): each side has its own budget, approvals and memory. Without shared limits two computers can keep each other working, which costs money. Needed are one start for the whole chain, a limit on both sides, the owner's yes on the computer that does the work, and words from the other side treated as from outside. The trust list says which computers belong together. It does not say that their agents may order each other about.
- **Several agents in one chat:** who answers, how often, and that every answer is a paid run.
- **Work from outside:** a caller is not the owner. It needs its own permission, its own budget and a list of whom it may ask.
- **Memory that tidies itself:** each tidying is a run that costs money, and nothing may be lost without a way back.

## What plan 61 should not make harder

The desktop and phone apps should keep what they know apart for each computer (its connection, company, open page and drafts), and not hold one "current computer" in places where a list could come later. That is all. Nothing here adds to plan 61.

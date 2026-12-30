# 64. Charts and displays in the conversation

Status: asked for by the owner on 2026-12-30 ("charts and GUI displays are built in, check how T3 Code does it"), being built for the new apps (plan 61), before their first release.

## 1. How T3 Code does it (MIT, read at github.com/pingdotgg/t3code)

An agent calls `html_render` with a whole HTML page. T3 keeps the page as a file, opens it once in a headless Chromium to measure its height at nine widths, and shows it in the thread in a sandboxed frame (a web view on phones). A base sheet gives the page the app's own colours, fonts and radius as CSS variables, also when the theme changes. The frame is as high as the page, a button opens it large, and links leave through the app. `html_preview` gives the agent a picture and the console first, so it can check itself. So charts, diagrams, mockups and small tools are all one thing there: a page.

## 2. What zerohead gets

There are cards already (`present_ui`: decisions, proposals, snapshots, tables of up to 20 rows, checklists). Two kinds are new. They stand in chats, threads and tasks, at the place where the agent showed them, on phones and in the window.

**A chart** (`chart`), drawn by the app itself. Most of what is asked for is a trend or a comparison, and then it is there at once, sharp, in the look of the app, and works on every computer.
* Line, area, bars, stacked bars, ring. Up to 6 series of up to 200 points, gaps allowed. Numbers, money (with its currency) or percent. A title, what the axes are, one line below it.
* Hover, touch and the arrow keys show the values of one point. **Show as a table** has all of them, also for a screen reader. Colours are new tokens in `design/tokens.css` (`--chart-1` to `--chart-6`) for both looks, light and dark, 3 to 1 on every surface, and series differ in more than colour.

**A page** (`page`): one HTML document of up to 512 KB with its styles and scripts inside, for diagrams, mockups, a timeline, a small calculator.
* The page gets the app's colours, fonts and radius as CSS variables with a base sheet, and no background of its own, so it looks like a part of the chat.
* **What stands in the chat is a picture of it**, made once on the computer that runs zerohead with the Chromium the managed browser finds (`crates/browser`), for a phone's and a window's width, light and dark. Scrolling stays smooth, it comes through Connect as any picture does, and nothing of an agent runs inside the app.
* **Open** shows the live page: on a phone in a web view inside the app, in the window in the person's own browser. Without a Chromium on that computer the card has the title, the agent's one line about it, and **Open**.
* The agent gets the errors of the page, its height and the path of the picture back, so that it can look at it before it says that it is done.

## 3. Safe

A page is written by an agent, which may have read something bad on the way. So: no network at all, also for pictures and fonts, when the picture is made and when it is opened; no files, no cookies, nothing kept; its own origin and never one of zerohead's; no way into the app but its height; a link opens in the browser only after a press and with its whole address shown. The Chromium that makes the picture has a new empty profile, no access to the managed browser's sign-ins, a time limit and a limit of memory. The words of a page never count as the owner's words, and a page can never answer a question, approve or start anything. Those stay cards of the app.

A chart or a page starts no run. At most 4 cards in one run, as today. They are kept, exported and deleted with their company.

On a desktop the app serves its last 12 openings from memory on loopback. The random address is private to whoever knows it, not to an operating system account: another user of the same computer who can read the browser's command line may see it and open that page while it is still held.

## 4. Order

1. `chart` in `crates/core`, the tool with its words, the apps, tokens, docs. 2. `page`: storing, the picture, the card. 3. **Open** on phones and in the window. 4. A security review by somebody else. The old web app, the terminal and other chat apps show a chart as its table or as text and a page as its title.

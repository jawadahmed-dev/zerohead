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
* **What stands in the chat is a picture of it, drawn by the app that shows it** (the owner, 2026-12-30: "let's go with app using webview"), with the web view that belongs to the system: WebView2 on Windows, WebKit on a Mac and an iPhone, the Android web view, and WebKitGTK on Linux where it is there. Nobody installs or chooses a browser, and it works for a zerohead inside WSL. It is drawn when the card comes into view, one page at a time, in the app's look, light or dark, for the width it has there. This replaces the picture that the computer made with a hidden Chromium.
* **Open** shows the live page: on a phone in a web view inside the app, in the window in the person's own browser. Where no picture can be drawn, the card has the title, the agent's one line about it, and **Open**. Nothing asks for a browser.
* The agent hears that the card is there, and what in its page can never work, such as an address on the internet. It gets no picture and no errors of the page back.

The browser with which agents use websites (`plan/49`) is something else and stays as it is.

## 3. Safe

A page is written by an agent, which may have read something bad on the way. So: no network at all, also for pictures and fonts, when the picture is drawn and when it is opened; no files, no cookies, nothing kept; its own origin and never one of zerohead's; no way into the app but its height; a link opens in the browser only after a press and with its whole address shown. The picture is drawn without a press, so the page's own script runs on every device that shows the card. It therefore runs in the same offline viewer as **Open**, in a process apart from the app, with an empty profile that is gone afterwards, a time limit, and nothing given to it but the page. When it hangs or crashes, the app goes on and the card has no picture. The words of a page never count as the owner's words, and a page can never answer a question, approve or start anything. Those stay cards of the app.

A chart or a page starts no run. At most 4 cards in one run, as today. They are kept, exported and deleted with their company.

On a desktop the app serves its last 12 openings from memory on loopback. The random address is private to whoever knows it, not to an operating system account: another user of the same computer who can read the browser's command line may see it and open that page while it is still held.

## 4. Order

1. `chart` in `crates/core`, the tool with its words, the apps, tokens, docs. 2. `page`: storing, the card, the picture drawn by the app. 3. **Open** on phones and in the window. 4. A security review by somebody else. The old web app, the terminal and other chat apps show a chart as its table or as text and a page as its title.

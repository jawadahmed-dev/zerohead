# 73. Fifty apps, one button

Requested by the owner on 2027-01-02: all integrations through Composio's own program, also on Windows; only apps he approves; a list that does not overwhelm; and bots that can ask for a sign-in.

## The list

`crates/connectors/src/composio_apps.rs` is the only list. Taking an app away or adding one is one line there. The server refuses to connect any other app, whoever asks. What was connected before keeps working and can sign in again.

Bold apps are shown first. All 50 sign in with a button: on 2027-01-02 Composio's list said it provides their sign-in. Nobody has signed in to all of them.

| Group | Apps |
|---|---|
| Email, chat and meetings | **Gmail**, **Google Calendar**, **Slack**, Outlook, Microsoft Teams, Discord, Zoom, Calendly |
| Files and notes | **Google Drive**, **Notion**, Google Docs, Google Sheets, Google Slides, OneDrive, Excel, SharePoint, Dropbox, Confluence, Airtable |
| Tasks and projects | **Linear**, Trello, Asana, ClickUp, Jira, monday.com, Todoist, Google Tasks |
| Customers and money | **HubSpot**, Salesforce, Pipedrive, Attio, Intercom, Zendesk, Stripe, QuickBooks |
| Marketing and social | LinkedIn, Instagram, Facebook, YouTube, Reddit, Mailchimp, Google Analytics, Google Search Console, Typeform |
| Design and software | **GitHub**, Figma, Canva, Miro, GitLab, Sentry |

Left out, because Composio provides no sign-in for them, so each user would have to register an app or paste a key: X, Shopify, Xero, Telegram, WordPress, Webflow, Klaviyo, Apollo, Buffer, DocuSign, Spotify, PostHog, Fireflies. Granola is not at Composio at all.

## How others list theirs

| | What it does | What we take |
|---|---|---|
| Claude | Your connectors on one page, a directory with search and categories on another. It suggests one in the chat when the work needs it | The bot's card in the chat |
| ChatGPT | A directory with search, and a page for each app before you connect | One line on what each app does |
| Grok Bot | The chat comes first | The card needs no visit to the list |

## The three looks

`AppsLook` in `mobile/…/screens/connectors/Apps.kt`. Changing `appsLook` changes the app.

- **GROUPS**: eight popular apps, and the others folded by what they are for. The one in this release: it shows least, needs no second page and reads the same on a phone.
- **TILES**: the popular ones as tiles, with the groups to pick from above them.
- **BUTTON**: only what is connected, and one button that opens the list.

Marks are in the colour of the words. Fifty coloured logos would be the loudest thing in the app.

## Connecting

One press does what is missing: Composio's program, the sign-in to Composio, the sign-in to the app. Each step is asked for once, so a failed install or an unfinished sign-in stops and says so. An account that is signed in at Composio already is used without a browser.

On Windows the program comes from `install.ps1` of the release's tag, which checks the download against the release's checksums. Tried on GitHub's Windows on 2027-01-02: the install, `--version`, `login --no-wait`, and the answers without a sign-in. Composio calls its Windows program experimental.

## A bot asks for an app

`connect_app` puts a card in the conversation. Nothing else makes that card. It starts nothing and wakes nobody. **Go on** is the owner's answer to the bot and works only when the server sees the app connected. A task waits meanwhile, with an item in the Inbox. Where apps are given one by one, **Go on** gives the app to the bot that asked.

## Not in this

- **Triggers** still need a project key, under Settings. Composio's program can listen for events, but it loses those that come while the computer is off, Composio advises against building on it, and an open report says that its Gmail events never arrived. A trigger starts paid work, so it waits for a test with a real account.
- **Google's rule of 1 February 2027** (agents must use Google's own servers) is Composio's to meet. It had not said how on 2027-01-02.

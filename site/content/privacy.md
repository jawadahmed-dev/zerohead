---
title: Privacy policy
description: What zerohead, this website and your zerohead account keep about you, why, and for how long.
---

Updated 1 January 2027.

zerohead runs on your own computer. It stores your companies there. The AI tools and apps you use can receive messages, files and other parts of your work.

You can use zerohead on one computer without an account. A free **account** lets you open it from your phone or another computer. **Usage statistics** are counts that zerohead sends once a day. You can turn them off.

When the sign-up form opens, it asks zerohead Connect which ways to sign in are available. This request reaches us even if you choose **Skip sign-up**. It sends no email address or company data. Your computer remembers the choice. Update checks and usage statistics work without an account too. Below we explain what reaches us when you use zerohead, visit the site or connect another service.

Questions or requests: [support@zerohead.app](mailto:support@zerohead.app).

## zerohead on your computer

The data folder on your computer holds your companies, tasks, runs, chats, company memory, each agent’s files and notes, budgets and decisions. zerohead encrypts saved sign-ins for connected apps with a key on that computer. A file you save to move your companies includes private information and keys.

If you add the computer to an account, it keeps its own sign-in and a copy of the list of your devices, so it can check by itself who may open it.

Your computer keeps the time zone of your desktop and any time zone you choose in Settings. Each time an agent runs, zerohead tells it your time zone and the date and time there. The company that provides the agent’s AI model gets that information too. Your time zone is not part of usage statistics.

When zerohead asks for your fingerprint, your face, a PIN or an approval password before it lets a new device in, that stays on the device. We never get it.

If you [save everything to a file](/docs/using-zerohead/save-and-restore), the file stays where you put it. We get no copy, and we cannot open it.

Your computer keeps a copy of documents and other files you or your agents attach to tasks, comments and chats. Agents working on them can read those files. Previews are made on your device. If you open a document in another app on your phone, that app receives a copy.

Your computer keeps each page with the company. When the card comes into view, your device gets the page and runs it offline to draw a picture. The app keeps the picture in memory only. On Windows, WebView2 collects required diagnostic data for Microsoft. Your Windows settings control optional reports.

The desktop app keeps the last 12 pages you opened in memory until you quit. Anyone on that computer who knows a page’s local address can open it while it is there. Your browser may keep the address in its history. The page itself has no network access. If you choose to follow a link, your browser visits that address.

Once a day, zerohead asks our download server for the latest version for your system. The server sees the network address and time of the request. In version 0.45.0 and older you can turn the check off in **Settings → General → Updates**. Later versions keep it in every mode, to update a zerohead that is 5 versions behind.

### Usage statistics

Once a day, zerohead sends us a small message about how it is used. This is on by default. The app tells you before the first message is sent, and you can turn it off there, in **Settings → General → Usage statistics**, or with `zerohead telemetry off`. A zerohead built from source sends none.

The message holds:

- a random ID made on your computer for this install
- the version of zerohead and the system it runs on
- whether you opened zerohead since the last message
- how many companies and agents you have, how many tasks and messages you wrote, and how many runs ended or failed
- which kinds of agent tool ran, and which parts of zerohead are set up

It never holds names, titles, messages, prompts, memory, files or their paths, email addresses, account IDs or keys. [Usage statistics](/docs/reference/usage-statistics) shows a whole message.

Our server adds the country Cloudflare reads from the connection and does not store your IP address. We keep the messages in Cloudflare D1, use them only to improve zerohead, share them with no analytics company, and delete each one after 400 days. Turning statistics off deletes the ID from your computer. To have messages that already arrived deleted, email us the ID, which Settings shows, before you turn them off.

## This website

zerohead.app is a static site hosted by Cloudflare. Your browser stores your choice of light or dark locally. Change it with the button at the top of the page.

::unless-analytics
The site sets no cookies.

::end-if
Cloudflare Web Analytics counts visits to the site. It sets no cookie and does not follow you to other sites. Cloudflare also keeps request logs, which include your IP address, as part of running the site. Downloads of zerohead come from Cloudflare's storage in the same way. When the installer or zerohead's updater downloads a release archive, or you press a download button on this site, our download server adds one to a daily count in Cloudflare D1. Each count is for one release version, platform, country (the code Cloudflare attaches to the request) and way of downloading. No IP address, cookie or identifier is stored in those counts. The site shows only the total.

A browser that sends Do Not Track or Global Privacy Control is not counted when you press a button. We also count how often visitors copy an install command, press **Get started** or open GitHub: one daily number for each, by country, in the same database, with no IP address, cookie or identifier. To stop floods, Cloudflare counts requests from an address for a minute and keeps nothing after that.

::if-analytics
### Analytics cookies

The site asks whether it may use Google Analytics. Until you press **Allow**, nothing is loaded from Google, nothing is sent to it and no cookie is set. If you press **No thanks**, it stays that way, and the site works the same.

If you allow it, Google Analytics sets two cookies, `_ga` and one that starts with `_ga_`. They hold a random ID, so that we can tell a new visitor from one who came back, and last 13 months at most. Google then receives the pages you open, the site you came from, how far you scroll, the links and download buttons you press, your kind of browser and device, and your IP address, from which it works out your rough location. We use this to see how people find zerohead and where they stop. The advertising features are off. Google handles the data for us as described in [how Google uses information from sites that use its services](https://policies.google.com/technologies/partner-sites), and may do so outside your country.

Change your mind at any time with **Cookie settings** at the bottom of every page. Saying no there also deletes the cookies and stops the measuring. Something you did in the seconds before may still be sent. Your choice is kept in your browser, not by us. If your browser sends Do Not Track or Global Privacy Control, the site does not ask and uses no analytics cookies.

This is about the website only. The zerohead you install, the phone app and zerohead Connect have no Google Analytics. Because Connect's address is part of zerohead.app, your browser sends it these cookies too. Connect does not use or keep them.

::end-if
::if-desktop
## The desktop app

When the background service is newer, the desktop app asks our download server for a matching update. This can happen after a manual update too. The request carries no account or install ID.

The desktop app has its own local settings. It keeps its sign-in, device keys and unsent drafts on your computer. Signing out clears those drafts. If you let it install Git on Windows, your computer downloads Git for Windows, which is not ours.

Downloads of the desktop app and of the Android app are counted like the other downloads, as described under "This website".

::end-if
## Your account

If you make an account, **zerohead Connect**, at connect.zerohead.app, keeps the account and the list of your devices. It carries what your devices say to each other. That is encrypted from one end to the other. Connect cannot read it and does not keep it.

### What we keep

- **Your account:** its ID, email address, whether you confirmed it, name, plan and limits, and when the account was created or changed. For email sign-up the name comes from your email address. We keep a hash of your password and counters for password changes and ended sign-ins. We never keep the password itself.
::if-google
- **If you sign in with Google:** Google tells us your name, email address and Google ID and learns that you signed in to zerohead. We keep those three details. We also keep temporary details to return you to the right app, including a hash of a one-use code valid for two minutes. We do not keep your picture or access to your Google account.
::end-if
- **Your sign-ins:** the session ID and secret, when it started and expires, whether you signed in directly, the browser or app, and which device joined with that session. Signing in from a computer without a screen also uses temporary codes. We keep the codes, who approved the sign-in, its status and times.
- **Your devices and computers:** names, systems, IDs, public keys, hashes of sign-in secrets, when they were added and last connected, and which app belongs to which computer. We record which computers are waiting to join, who asked to add them and which were linked before device approval began.
- **The signed list of your devices:** each change, its time, signature and signer, who can approve others and whether agents should stop after removal or deletion. We keep counts, the ID of the data on each computer and which copy of it is current. The history lets your devices check changes. Starting again replaces the list. We keep previous list IDs to prevent reuse.
- **Your recovery code:** only the public half of its key. We never get the code, or any private key of your devices.
- **Requests:** who asked, when, the outcome, and when the request expires. For device approval we keep the proposed device and computer details, the approving device, a hash of the request ticket and the values both devices use to make the six digits. A request to start again includes the proposed first entry of the new list.
- **Notifications on Android:** if you turn them on, Google's Firebase service gives the app an ID, and we keep that ID. Your computer encrypts each message. Google delivers it, and sees the ID and when it was sent, but not what it says. A short notice that something about your account changed, or that a new device waits, goes the same way and has no name or details in it. The app does not contact Firebase before you turn them on, and gives the ID back when you turn them off.
- **News by email:** your choice and when it changed, a hash of the confirmation link and when it was used, and delivery records described under [Email from us](#email-from-us).

### Network addresses

To limit guesses and unwanted email, Connect counts requests, failed sign-ins, emails and new accounts. It uses the account or device, a hash of the email address or a keyed hash of the network address. It keeps times, counts and whether it recognised the network for about a day. The account database does not store the network address itself.

To let you in when somebody else is guessing your password, Connect remembers the 10 newest networks you signed in from as keyed hashes for up to 90 days. Resetting a forgotten password replaces them with the network you reset it from.

Cloudflare runs Connect for us. Its logs of requests, which include the network address and the kind of browser or app, are kept for up to 7 days.

### How long we keep it

| What | How long |
|---|---|
| Account and current signed list | The account lasts until deletion. The list includes removed devices until you start again or delete the account, subject to the records below. Computers waiting to rejoin after a restart stay until removed or the account is deleted. |
| Sign-in sessions and computer codes | Sessions until ended or expired. The codes for signing in through a browser work for 15 minutes. Leftover records are cleared about a day after expiry. |
| A device or computer you removed | A hash of its sign-in secret for 400 days. For a removed computer we also keep the signed history through its removal, including names, for up to 400 days even after account deletion. It can check whether its agents should stop. |
| After account deletion | Hashes of sign-in secrets for 400 days. If a device signed the deletion, we keep that instruction for 400 days and the signed history until the remaining computers acknowledge it, for up to 400 days. |
| The digits we email you | We keep a hash, the purpose, expiry and try count. A password reset also has a request hash. Codes last 10 minutes or five wrong tries. We clear expired records every few minutes. |
| A request to let a device in | It lasts 10 minutes, and a record of it stays for about an hour |
| A new computer that nobody approved | 24 hours. A computer’s permission for a local app to join it lasts 10 minutes. |
| A request to start again or to delete the account | Until completed or cancelled. The waiting period is normally 7 days. Some changes take effect immediately. |

### What else passes through Connect

- **Composio triggers and WhatsApp:** Connect keeps the computer ID, hashes of the secrets used to check deliveries and when they were set up. Connect receives each event, encrypts it for your computer and queues it for up to 72 hours.
- **Signing in to an app** such as Linear or Notion from a device that is not your computer: the app sends your browser back through Connect, which seals the answer to your computer's key and passes it on in the same way. The answer holds a code that works once and that only your computer can use. Cloudflare's request logs can include it. Until the answer comes, Connect keeps a hash that says which computer it belongs to, and not which app, for at most about 15 minutes. Connect never gets access to your account in the app.

### Before zerohead had its own apps

For devices you paired before, Connect keeps the device name, public key, a hash of the sign-in secret, the computer ID, connection times and any saved notification address. We no longer send browser notifications. Removing the device under **Account and devices → From before** ends its access and deletes its notification address.

Your old browser can still hold unsent drafts and sign-in details until you clear its site data. A saved pairing cookie expires within a year of issue. The download page does not read it. Your computer keeps a record of devices you paired locally so the old desktop app can check for its replacement.

## Chat apps

If you turn on the **Chat bridge** for Telegram, Slack, or WhatsApp, your computer connects to those services using your own bot or app credentials (sealed locally on your computer). Messages carried by the Telegram Bot API, Slack, or the WhatsApp Cloud API are **not end-to-end encrypted** with zerohead and are readable by those platforms' servers under their own privacy policies. By default zerohead sends company names, agent names, Inbox titles, and short body snippets (plus any replies or commands you send back). **Titles only** limits outbound messages to 120-character headlines without body snippets. For WhatsApp, your computer checks each delivery against your Meta App Secret. If you opt in to transcription of voice notes by an outside service instead of on your computer, the audio goes directly from your computer to the service you chose, with your own key.

## Email from us

Every email goes through [Resend](https://resend.com), so Resend sees your address and what the email says. Resend keeps its own record of the email it sends, under [its privacy policy](https://resend.com/legal/privacy-policy).

**About your account.** You get these whether or not you want news:

- digits to confirm your address, to set a new password, to start again or to delete the account
- a short message when a device joins, when your recovery code is used, and when someone asks to start again or to delete the account

**News.** Turn on **Email me news about zerohead** in **Account and devices** and confirm through the email to subscribe. We give Resend your name and email address. Turn it off there or unsubscribe in any news email. We record your choice at once and ask Resend to remove your contact.

The confirmation link works once for 48 hours. We clear its record about a week after expiry. We keep IDs of unsubscribe notices for two days to avoid processing one twice. We queue the address, retry times, attempt count and last error until Resend accepts the change.

## Services you choose to use

**AI tools.** Your tools use your accounts. Their providers can receive your requests, instructions, memory, files and tool results. Your computer checks what a tool supports when you connect it, choose **Check again**, refresh its models or leave zerohead running for its daily check. These checks send no prompt. zerohead keeps model choices, effort levels and the plan label when available. It fetches OpenRouter’s public model list without sending your key.

**Connected apps.** Linear, ClickUp, Notion and Granola connections made before version 0.51.0 grant your computer access directly. Your computer encrypts that sign-in, renews it and asks the app to end it when you remove the connection, where supported. For ClickUp, also end access in ClickUp’s own settings. If you set up a project tracker, the sync settings determine which tickets, comments and status changes travel between the tracker and your computer.

**Composio.** With a project key saved, zerohead reads your connected accounts at startup, once an hour and when you select **Import from Composio**. It keeps their IDs and connection status in your company’s database. When you connect an app, you sign in through Composio’s own program on your computer, and zerohead does not keep that program’s key. What agents read and send in those apps passes through Composio.

**Voice.** With local transcription, your computer converts the recording to text. If you choose an outside transcription service, your computer sends the recording there. Review the text before sending it to an agent.

Each outside service handles what it receives under its own privacy policy.

## What we don't do

We don't sell your data, share it for advertising or use it to train AI models. We keep what is listed here only to run zerohead and your account and, if you asked for it, to email you news about zerohead.

## Deleting your data

**On your computer.** The data there is yours. Tick **Also delete my companies from this computer** when you [remove zerohead](/docs/get-started/install#remove-zerohead), or delete the data folder.

**A device.** Remove it under [Account and devices](/docs/using-zerohead/account-and-devices#remove-a-device). Its access ends, and we delete its address for notifications.

**Your account.** [Delete it](/docs/using-zerohead/account-and-devices#delete-your-account) in the app. That removes your account and ends every sign-in. What stays for a while, and why, is in the table above. Your files stay on your computers. If you were getting news, we keep your address in a queue until Resend has removed your contact.
::if-google
If you used Google, zerohead can still be in the list of apps in your Google account. You can remove it there.
::end-if

For help deleting your account, a copy of what we hold or a correction, email [support@zerohead.app](mailto:support@zerohead.app) from the address you signed up with.

## Changes

If this policy changes, this page will say so, with a new date at the top.

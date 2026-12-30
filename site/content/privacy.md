---
title: Privacy policy
description: What zerohead, this website and your zerohead account keep about you, why, and for how long.
---

Updated [RELEASE DATE].

zerohead runs on your own computer. Your companies, agents, tasks, memory and keys stay there, and we cannot see them.

Two things reach us. Your **account** says who you are and which devices are yours, and zerohead needs one. **Usage statistics** are counts that zerohead sends once a day, and you can turn them off. This page says exactly what that is, how long we keep it and what you can do about it.

Questions or requests: [support@zerohead.app](mailto:support@zerohead.app).

## zerohead on your computer

Everything zerohead keeps is in its data folder on your computer: your companies, tasks, runs, chats, company memory, each agent's own files and notes, budgets, your decisions, and the keys you enter. Keys and connector credentials are sealed with a key that never leaves your computer, except in a file you save yourself.

Your computer also keeps its own sign-in to your account and a copy of the list of your devices, so it can check by itself who may open it.

Your computer keeps the time zone of your desktop and any time zone you choose in Settings. Each time an agent runs, zerohead tells it your time zone and the date and time there. The company that provides the agent’s AI model gets that information too. Your time zone is not part of usage statistics.

When zerohead asks for your fingerprint, your face, a PIN or an approval password before it lets a new device in, that stays on the device. We never get it.

If you [save everything to a file](/docs/using-zerohead/save-and-restore), the file stays where you put it. We get no copy, and we cannot open it.

Your computer keeps a copy of documents and other files you or your agents attach to tasks, comments and chats. Agents working on them can read those files. Previews are made on your device. If you open a document in another app on your phone, that app receives a copy.

Your computer keeps a page an agent makes and its preview pictures with the company. Your device receives the picture when you view the card and the page when you open it. The desktop app holds the last 12 pages you opened in memory for your browser until you quit the app. The page works offline. If you choose to follow a link, your browser visits that address.

Once a day, zerohead checks for a new version. It asks our download server which version is the newest and sends nothing about you. You can turn the check off in Settings → Updates, or with `zerohead update --mode off`.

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
Cloudflare Web Analytics counts visits to the site. It sets no cookie and does not follow you to other sites. Cloudflare also keeps request logs, which include your IP address, as part of running the site. Downloads of zerohead come from Cloudflare's storage in the same way. When the installer, zerohead's updater or your browser downloads a release archive, our download server adds one to a daily count in Cloudflare D1. Each count is for one release version, platform, country (the code Cloudflare attaches to the request) and way of downloading. No IP address, cookie or identifier is stored in those counts. The site shows only the total.

We also count how often visitors copy an install command, press **Get started** or open GitHub: one daily number for each, by country, in the same database, with no IP address, cookie or identifier. A browser that sends Do Not Track or Global Privacy Control is not counted. To stop floods, Cloudflare counts requests from an address for a minute and keeps nothing after that.

::if-analytics
### Analytics cookies

The site asks whether it may use Google Analytics. Until you press **Allow**, nothing is loaded from Google, nothing is sent to it and no cookie is set. If you press **No thanks**, it stays that way, and the site works the same.

If you allow it, Google Analytics sets two cookies, `_ga` and one that starts with `_ga_`. They hold a random ID, so that we can tell a new visitor from one who came back, and last 13 months at most. Google then receives the pages you open, the site you came from, how far you scroll, the links and download buttons you press, your kind of browser and device, and your IP address, from which it works out your rough location. We use this to see how people find zerohead and where they stop. The advertising features are off. Google handles the data for us as described in [how Google uses information from sites that use its services](https://policies.google.com/technologies/partner-sites), and may do so outside your country.

Change your mind at any time with **Cookie settings** at the bottom of every page. Saying no there also deletes the cookies and stops the measuring. Something you did in the seconds before may still be sent. Your choice is kept in your browser, not by us. If your browser sends Do Not Track or Global Privacy Control, the site does not ask and uses no analytics cookies.

This is about the website only. The zerohead you install, the phone app and zerohead Connect have no Google Analytics. Because Connect's address is part of zerohead.app, your browser sends it these cookies too. Connect does not use or keep them.

::end-if
::if-desktop
## The desktop app

The desktop app has a version of its own and asks our download server which one is the newest. That request carries no account and no ID. The setting in Settings → Updates is for both, so **Off** stops this check too.

The app keeps your device's keys and its sign-in in files on your computer that only your user can read. If you let it install Git on Windows, your computer downloads Git for Windows, which is not ours.

Downloads of the desktop app and of the Android app are counted like the other downloads, as described under "This website".

::end-if
## Your account

zerohead needs an account. Our service for it is **zerohead Connect**, at connect.zerohead.app. It keeps the account and the list of your devices, and carries what your devices say to each other. That is encrypted from one end to the other. Connect cannot read it and does not keep it.

### What we keep

- **You:** your email address, a name and a hash of your password. The name is the start of your email address. We never keep the password itself.
::if-google
- **If you sign in with Google:** Google tells us your name, your email address and an ID for you, and learns that you signed in to zerohead. We keep those three. We do not keep your picture, and nothing that would let us into your Google account.
::end-if
- **Your sign-ins:** when you signed in, whether you did it directly, and which browser or app you used, so that a sign-in can be checked and ended.
- **Your devices and computers:** the name you or the system gave each one, its system, its public keys, when it was added and when it last connected.
- **The signed list of your devices:** who was added, removed or changed, when, by which device, and who can let others in. Each step is signed by one of your devices. Earlier steps stay, so that your devices can check the whole list and nobody can put an old one back. When you start again, we keep the ID of the earlier list for the same reason.
- **Your recovery code:** only the public half of its key. We never get the code, or any private key of your devices.
- **Requests that wait:** a new device that wants to be let in, with its name, its system and the numbers the two devices use to check that they agree, and a request to start again or to delete the account.
- **Notifications on Android:** if you turn them on, Google's Firebase service gives the app an ID, and we keep that ID. Your computer encrypts each message. Google delivers it, and sees the ID and when it was sent, but not what it says. A short notice that something about your account changed, or that a new device waits, goes the same way and has no name or details in it. The app does not contact Firebase before you turn them on, and gives the ID back when you turn them off.
- **News by email:** whether you asked for it, and the date you last changed that. See [Email from us](#email-from-us).

### Network addresses

So that nobody can guess your password, flood you with email or make accounts in bulk, Connect counts attempts, emails and new accounts. It counts them by a hash of the email address and a keyed hash of the network address, for up to a day. We do not store the network address itself.

To let you in when somebody else is guessing your password, Connect remembers the 10 newest networks you signed in from, also only as keyed hashes, for up to 90 days. A new password removes them, except for the network you set it from.

Cloudflare runs Connect for us. Its logs of requests, which include the network address and the kind of browser or app, are kept for up to 7 days.

### How long we keep it

| What | How long |
|---|---|
| Your account, your devices and the signed list | Until you delete the account |
| A device or computer you removed | A hash of its sign-in secret for 400 days, so we can tell it that it was removed. A removed computer can read the list up to its own removal for that time, to know whether its agents should stop |
| After you deleted the account | Hashes of the sign-in secrets, and the signed instruction to delete, for 400 days. The signed list with its device names until each of your computers has read the end of it, for at most 400 days |
| The digits we email you | Only a hash, for the 10 minutes they work. It is deleted within minutes after that |
| A request to let a device in | It lasts 10 minutes, and a record of it stays for about an hour |
| A new computer that nobody approved | 24 hours |
| A request to start again or to delete the account | Until it is done or stopped, at most 7 days |

### What else passes through Connect

- **Composio triggers and WhatsApp:** events from these reach your computer through Connect. Each one is sealed to your computer's key as soon as it arrives, and waits for your computer for at most 72 hours.
- **Signing in to an app** such as Linear or Notion from a device that is not your computer: the app sends your browser back through Connect, which seals the answer to your computer's key and passes it on in the same way. The answer holds a code that works once and that only your computer can use. Cloudflare's request logs can include it. Until the answer comes, Connect keeps a hash that says which computer it belongs to, and not which app, for at most about 15 minutes. Connect never gets access to your account in the app.

### Left from an older zerohead

Before zerohead had its own apps, a browser could be let in with a pairing code. As long as you still have such a browser, Connect keeps its name, its public key, when it last connected, and the address the browser gave for notifications. A pairing code is kept only as a hash, and wrong codes are counted by a keyed hash of the network address. Remove such a browser under **From before** in **Account and devices**.

## Chat apps

If you turn on the **Chat bridge** for Telegram, Slack, or WhatsApp, your computer connects to those services using your own bot or app credentials (sealed locally on your computer). Messages carried by the Telegram Bot API, Slack, or the WhatsApp Cloud API are **not end-to-end encrypted** with zerohead and are readable by those platforms' servers under their own privacy policies. By default zerohead sends company names, agent names, Inbox titles, and short body snippets (plus any replies or commands you send back). **Titles only** limits outbound messages to 120-character headlines without body snippets. For WhatsApp, your computer checks each delivery against your Meta App Secret. If you opt in to transcription of voice notes by an outside service instead of on your computer, the audio goes directly from your computer to the service you chose, with your own key.

## Email from us

Every email goes through [Resend](https://resend.com), so Resend sees your address and what the email says. Resend keeps its own record of the email it sends, under [its privacy policy](https://resend.com/legal/privacy-policy).

**About your account.** You get these whether or not you want news:

- digits to confirm your address, to set a new password, to start again or to delete the account
- a short message when a device joins, when your recovery code is used, and when someone asks to start again or to delete the account

**News.** We send news only if you asked for it and confirmed it with the link in an email. The zerohead app does not ask. When you confirmed, we gave your name and your email address to Resend so it can send you news about zerohead. To stop it, use the unsubscribe link in any news email. You are then opted out at once, and we delete your contact at Resend.

## Services you choose to use

zerohead can work with outside services you turn on: the AI tools your agents run on (such as Claude Code, Codex or Gemini CLI), OpenRouter, Composio and the connectors you add. Your computer talks to them directly, with your own accounts and keys. When you sign in to Linear, ClickUp, Notion or Granola from zerohead, that app gives your computer its own access to your account. Your computer keeps it sealed, renews it, and asks the app to end it when you remove the connection, if the app has a way to do that. ClickUp does not, so end it in ClickUp's own settings. When you connect an AI tool, run **Check**, refresh its models or once a day while zerohead runs, your computer asks that tool locally for the models and effort levels your account can use, without sending a prompt or spending tokens; zerohead keeps only the plan label if the tool reports one (such as "Claude Max" or "ChatGPT Free"), never your email address or account ID. When you use OpenRouter, zerohead fetches OpenRouter's public model list from `https://openrouter.ai/api/v1/models` without sending your key. With a Composio key saved, your computer reads the list of accounts connected in your Composio project when zerohead starts, once an hour, and when you press **Import from Composio**, so they appear as connectors. You can instead sign in through Composio's CLI on your computer. zerohead runs that program locally, signed in to your Composio account, and does not keep the CLI's key. Nothing from that sign-in goes through zerohead's services. Their IDs and states are kept in your company's database on your computer, and nowhere else. What you send outside services is covered by their own privacy policies, not this one.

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

---
title: Privacy policy
description: What zerohead, this website and zerohead Connect keep about you, and why.
---

Updated 29 December 2026.

zerohead runs on your own computer. Your companies, agents, tasks, memory and keys stay there, and we cannot see them. Once a day it sends us usage statistics, which you can turn off. This page says what reaches us and what you can do about it.

Questions or requests: [support@zerohead.app](mailto:support@zerohead.app).

## zerohead on your computer

Your computer keeps a record of which runs belong to the same request, when you allow more runs, and changes agents propose to routines, triggers and check-ins. It keeps your decisions with those requests.

Everything zerohead keeps is in its data folder on your computer: your companies, tasks, runs, company memory, each agent's own files and notes, budgets and the keys you enter. Keys and connector credentials are sealed with a key that never leaves your computer.

Your computer keeps a copy of documents and other files you or your agents attach to tasks, comments and chats. Agents working on them can read those files. Web previews run on your device. If you open a document in another app on your phone, that app receives a copy.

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

This is about the website only. The zerohead you install, the phone apps and zerohead Connect have no Google Analytics. Because Connect's address is part of zerohead.app, your browser sends it these cookies too. Connect does not use or keep them.

::end-if
::if-desktop
## The desktop app

The desktop app has a version of its own and asks our download server which one is the newest. That request carries no account and no ID. The setting in Settings → Updates is for both, so **Off** stops this check too.

The app keeps what signs it in to zerohead in a file on your computer that only your user can read. If you let it install Git on Windows, your computer downloads Git for Windows, which is not ours.

Downloads of the desktop app and of the Android app are counted like the other downloads, as described under "This website".

::end-if
## zerohead Connect

Connect is the optional service that lets you reach your computer from another device. You only use it if you sign up or pair a device. It keeps:

- **Your account:** your name, your email address and a hash of your password. We never see the password itself. If you choose to sign in with Google, Google tells us your name, your email address and an ID for you, and learns that you signed in to zerohead. We keep those three, and nothing that would let us into your Google account.
- **Your sessions:** when you sign in, whether you signed in directly and which browser you used, so a session can be checked and ended. To help you sign in when someone else is trying to guess your password, Connect remembers the 10 most recent networks you sign in or reset your password from for up to 90 days. It keeps only a keyed hash of each network address. A reset replaces the earlier networks with the one you reset your password from. Deleting your account removes them all. Connect also keeps counts of attempts by hashes of email and network addresses for up to a day. To stop someone making accounts in bulk, Connect also counts new sign-ups for a day by a keyed hash of the network address they come from.
- **Your computers and devices:** their names, public keys and when each last connected. A computer may start with the name its system gives it. Once it is on your signed list, a trusted device must sign a change to its name.
- **Your signed list of devices:** the names and systems you approved, public keys, IDs, dates, which devices can approve others, and records of additions, removals and changes. Earlier entries stay so your devices can check the history, even after a device leaves. When you start again, Connect keeps the IDs of earlier lists until you delete your account so nobody can put an old list back. A computer confirming the app beside it gives Connect the app's public key ID for a 10-minute check. Connect holds the public key for recovery. It never receives your recovery code or private keys.
- **Sign-in requests:** the name, system, public keys and numbers the devices use to check that they agree. A request lasts 10 minutes. We keep a record for an hour to limit requests. A new computer waiting for approval expires after 24 hours. We keep only hashes of the secrets a computer or device uses to connect and of the ticket for a request.
- **Changes to your account:** we keep a request to start a new list, including the proposed first entry, or to delete your account for up to seven days. If a device on your list was seen in the last 30 days, or you lost your linked computer before making your first list, we wait seven days before starting again. You can cancel a pending change. On Android, Firebase also delivers a short notice that something about your account changed. It contains no name, code or details of the change.
- **Pairing codes:** only as a hash. A code works for 10 minutes and its record is deleted a day later. To stop someone guessing a code, Connect counts wrong codes by a hash of the address they came from. Its logs record that a code was made, used or refused, with the computer's and device's IDs.
- **Notifications:** the address your browser gives for push notifications. The message itself is encrypted on your computer, and Connect cannot read it. That includes a live notification, which names the agents and what they are doing and is replaced in place until they are quiet. It goes straight from your computer to the push service, or encrypted through Connect. Connect keeps the address, not the message. zerohead's Android app has no such address. If you turn on notifications there, Google's Firebase service gives the app an ID, and Connect keeps that ID instead. Google delivers the encrypted messages and sees the ID and when each one is sent, but not what it says. The app does not contact Firebase before you turn them on, and gives the ID back when you turn them off.
- **News by email:** whether you asked for news about zerohead by email, and the date you last changed that. See "Email from us" below.

Everything that passes between your devices and your computer through Connect is encrypted end to end. Connect carries it and cannot read it.

If you turn on Composio triggers, events from your apps reach your computer through Connect. Each event is sealed to your computer's key as soon as it arrives. Connect holds it until your computer takes it, for at most 72 hours.

If you sign in to an app such as Linear or Notion from a device that is not your computer, the app sends your browser back through Connect. Connect seals the app's answer to your computer's key and passes it on, in the same queue as triggers. The answer holds a code that works once and that only your computer can use. Cloudflare's request logs for Connect can include it. Until the answer comes, Connect keeps a hash that says which computer it belongs to, and not which app. If no answer comes, it stops counting after 10 minutes and is deleted within about 15. Connect never gets access to your account in the app.

If you turn on the **Chat bridge** for Telegram, Slack, or WhatsApp, your computer connects to those services using your own bot or app credentials (sealed locally on your computer). Unlike Connect, messages carried by Telegram Bot API, Slack, or WhatsApp Cloud API are **not end-to-end encrypted** with zerohead and are readable by those platforms' servers under their own privacy policies. By default zerohead sends company names, agent names, Inbox titles, and short body snippets (plus any replies or commands you send back); turning on **Titles only** limits outbound messages to 120-character headlines without body snippets. For WhatsApp, Meta's webhook deliveries pass through Connect sealed to your computer's key (the same 72-hour queue as triggers) and are verified locally against your Meta App Secret. If you opt in to API-based voice-note transcription instead of a local whisper binary, voice audio is sent directly from your computer to your chosen transcription provider using your own key.

## Email from us

**About your account.** We send you a code to confirm your address, set a new password, start a new list of devices or request deletion. It works for 10 minutes. Connect keeps only hashes of the code and the request that asked for a new password. If resetting your password confirms your address for the first time on a new account without a signed list, Connect removes any computers and devices linked before confirmation. You can link them again. We also tell you when a device joins, someone uses your recovery code, or someone asks to start again or delete your account. These notices go to your confirmed address whether or not you want news.

**News.** We send news only if you asked. When you create a Connect account, the box **Email me news about zerohead** is unticked, and an account made before the box existed is not opted in.

If you tick the box, at sign-up or later in Settings at connect.zerohead.app:

1. Connect sends one email to your address asking you to confirm. Its link works once, for 48 hours, and Connect keeps it only as a hash. Until you press the link and confirm, you are not on any list.
2. When you confirm, we give your name and your email address to [Resend](https://resend.com), the service that sends our email, so it can send you news about zerohead.

Every email goes through Resend, also the codes, so Resend sees your address and what the email says. Resend keeps its own record of the email it sends, under [its privacy policy](https://resend.com/legal/privacy-policy).

So that nobody can use us to flood someone with email, Connect counts these emails for a day: by account or a hash of the email address, and by a hash of the network address the request came from.

To stop the news, untick the box in Settings at connect.zerohead.app, or use the unsubscribe link in any news email. Either way you are opted out at once, the box becomes unticked, and we delete your contact at Resend.

## Services you choose to use

zerohead can work with outside services you turn on: the AI tools your agents run on (such as Claude Code, Codex, Cursor or Antigravity), OpenRouter, Composio and the connectors you add. Your computer talks to them directly, with your own accounts and keys. When you sign in to Linear, ClickUp, Notion or Granola from zerohead, that app gives your computer its own access to your account. Your computer keeps it sealed, renews it, and asks the app to end it when you remove the connection, if the app has a way to do that. ClickUp does not, so end it in ClickUp's own settings. When you connect an AI tool, run **Check**, refresh its models or once a day while zerohead runs, your computer asks that tool locally for the models and effort levels your account can use, without sending a prompt or spending tokens; zerohead keeps only the plan label if the tool reports one (such as "Claude Max" or "ChatGPT Free"), never your email address or account ID. When you use OpenRouter, zerohead fetches OpenRouter's public model list from `https://openrouter.ai/api/v1/models` without sending your key. With a Composio key saved, your computer reads the list of accounts connected in your Composio project when zerohead starts, once an hour, and when you press **Import from Composio**, so they appear as connectors. You can instead sign in through Composio's CLI on your computer. zerohead runs that program locally, signed in to your Composio account, and does not keep the CLI's key. Nothing from that sign-in goes through zerohead's services. Their IDs and states are kept in your company's database on your computer, and nowhere else. What you send outside services is covered by their own privacy policies, not this one.

## What we don't do

We don't sell your data, share it for advertising or use it to train AI models. We keep what is listed here only to run zerohead and Connect and, if you asked for it, to email you news about zerohead.

## Deleting your data

The data on your computer is yours. Removing zerohead's data folder deletes it.

You can remove a paired device in Settings → Remote access. With a signed list, use Account and devices to remove a device or delete your account. Removing a device ends its access and removes its notification address. Connect keeps a hash of its sign-in secret for 400 days so it can tell the device it was removed. A removed computer can still read the signed list during that time to check whether its agents should stop.

Deleting your account removes your account and ends your sessions. For 400 days we keep hashes of sign-in secrets and, if a trusted device signed the deletion, that signed instruction. Computers that were offline need the earlier signed entries to check the instruction. We keep those entries, including device names, until every computer on the list confirms it has read the end, for at most 400 days. A computer removed earlier can read only the history up to its removal, which we keep for 400 days from that removal. Your files stay on your computers. If you were getting news, we keep your address in a queue until Resend removes your contact. For help deleting your account, a copy of what we hold or a correction, email [support@zerohead.app](mailto:support@zerohead.app) from the address you signed up with.

## Changes

If this policy changes, this page will say so, with a new date at the top.

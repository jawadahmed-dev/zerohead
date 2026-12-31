---
title: Phone and Telegram approvals
description: Watch running agents, approve risky actions, pick decision options, and create quick tasks from your phone, with the zerohead app or in Telegram, Slack or WhatsApp.
seo:
  title: Approve AI agent actions from your phone or Telegram · zerohead
---

If Ada needs your approval while you’re away, open the request on Android or use a connected chat app. Leave the computer running your agents on and online.

## Option 1: the zerohead app on your phone

The [Android app](/docs/get-started/install#on-your-phone) shows the same company as your computer: Today, your chats, tasks, the Inbox and the settings. It reaches your computer through zerohead Connect, the service behind [your account](/docs/using-zerohead/account-and-devices).

- **Encrypted from one end to the other:** tasks, approvals, memory and [files](/docs/using-zerohead/media-attachments) go from your phone to your computer, and Connect cannot read them.
- **No inbound ports:** your computer keeps one connection to Connect. You open nothing on your network.
- **Set up once:** if you skipped sign-up on your computer, choose **Use on other devices** in the menu under the company’s name there. Sign in to the same free account on your phone. On your computer, choose **Look at it**. Compare all six digits. Select **They match** on both only if the numbers agree.
- **Notifications:** turn on **[Notifications](/docs/using-zerohead/notifications)** for approvals, blocked questions, budget warnings, failed runs and routine results, plus one quiet notification that follows the agents while they work. A notification never wakes an agent.

A free account has 3 devices in total. Your computer is one and your phone is one.

There is no iPhone app. On an iPhone, use a chat app as below.

## Option 2: Chat bridge (Telegram, Slack, or WhatsApp)

If you prefer answering from a chat app you already check all day, turn on the optional **[Chat bridge](/docs/using-zerohead/chat-bridge)** for **Telegram**, **Slack**, or **WhatsApp**:

| Platform | How it connects | Inbound port or Connect needed? |
|---|---|---|
| **Telegram** | Local outbound HTTPS long-polling (`getUpdates`) straight from `zerohead serve` | Neither (outbound HTTPS only) |
| **Slack** | Outbound Slack Socket Mode (WebSocket + HTTPS) | Neither (outbound WSS + HTTPS only) |
| **WhatsApp** | Meta Cloud API webhook sealed through Connect's queue and verified locally against your Meta App Secret | Your computer has to be in your account (no open port on your computer) |

### Single-owner allowlist and safety controls

- **Strict single-owner pairing:** You generate a 10-minute pairing code on your local computer and DM `/pair <CODE>` to your bot from one private chat. Group chats, channels, and every other user are silently dropped with no reply.
- **One-tap approvals and decisions:** Standard approvals (`external_action`, `hire_agent`) show **Approve** and **Reject** buttons (or typed `APPROVE <code>` / `REJECT <code>` when **Require typed confirmation for approvals** is on). Decision items show one button per option, and swiping to reply on a question answers the task directly.
- **Deleting an agent requires confirmation** in the zerohead app. You can set up, pause or disconnect a channel in Settings, also from another device of yours.
- **In-place sync:** When you decide an approval in the app or in chat, zerohead edits the original chat message to remove stale buttons and record the outcome.
- **Quick tasks and commands:** Send `/status`, `/inbox`, `/companies`, `/use <name>`, `/pause <agent>`, `/resume <agent>`, or plain text (`@Agent ...`, `@Team ...`, or routed to your default intake agent, rate-limited to 10 tasks/hour by default).
- **Telegram voice notes:** turn them on to choose **Save note**, **Create task** or **Cancel** after transcription. You can turn confirmation off.

## What the two can read

Be explicit about what leaves your computer:

- **The zerohead app** is **end-to-end encrypted** between your phone and your computer. Connect cannot read your content.
- **Chat bridge (Telegram, Slack, WhatsApp)** sends messages through those third-party chat servers **without end-to-end encryption** with zerohead, so those platforms can read the messages under their own privacy policies.
- To leave body snippets out of alerts, turn on **Titles only** in **Settings → Notifications → Chat bridge**. The provider can still read names, headlines and your replies.

## Next steps

- [Sign in and add your phone](/docs/get-started/sign-in#add-your-next-phone-or-computer)
- [Account and devices](/docs/using-zerohead/account-and-devices)
- [Chat bridge documentation](/docs/using-zerohead/chat-bridge)
- [Notifications](/docs/using-zerohead/notifications)
- [Inbox and reporting up](/docs/using-zerohead/inbox)

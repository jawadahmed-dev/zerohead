---
title: Phone and Telegram approvals
description: Watch running agents, approve risky actions, pick decision options, and create quick tasks from your phone, with the zerohead app or in Telegram, Slack or WhatsApp.
seo:
  title: Approve AI agent actions from your phone or Telegram · zerohead
---

Local-first should not mean chained to your desk. When an agent pauses to ask for approval before sending an email, opening a pull request, or choosing between two options, you should be able to review the details and unblock it from your phone without exposing your computer on the public internet.

zerohead gives you two ways to steer your local server from a phone — both require **zero inbound ports** on your computer and let you choose the exact privacy tradeoff you want.

## Option 1: the zerohead app on your phone

The [Android app](/docs/get-started/install#on-your-phone) shows the same company as your computer: Today, your chats, tasks, the Inbox and the settings. It reaches your computer through zerohead Connect, the service behind [your account](/docs/using-zerohead/account-and-devices).

- **Encrypted from one end to the other:** tasks, approvals, memory and [files](/docs/using-zerohead/media-attachments) go from your phone to your computer, and Connect cannot read them.
- **No inbound ports:** your computer keeps one connection to Connect. You open nothing on your network.
- **Set up once:** sign in on the phone with the account of your computer. Both show the same 6 digits, and you press **They match** on both. A password alone lets nobody in.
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
- **Optional Telegram voice notes:** Off by default. When enabled, zerohead transcribes Telegram voice notes locally (`whisper-cli`) or through an opt-in OpenAI-compatible transcription API, and asks for **Create task / Cancel** confirmation before starting work.

## What the two can read

Be explicit about what leaves your computer:

- **The zerohead app** is **end-to-end encrypted** between your phone and your computer. Connect cannot read your content.
- **Chat bridge (Telegram, Slack, WhatsApp)** sends messages through those third-party chat servers **without end-to-end encryption** with zerohead, so those platforms can read the messages under their own privacy policies.
- If you want chat alerts without sending task bodies through a chat provider, enable **Titles only (no body snippets)** in **Settings → Chat bridge**. zerohead then sends only the company name, agent name, item kind, and a 120-character headline. Open the zerohead app when you want to read the rest.

## Next steps

- [Sign in and add your phone](/docs/get-started/sign-in#add-your-next-phone-or-computer)
- [Account and devices](/docs/using-zerohead/account-and-devices)
- [Chat bridge documentation](/docs/using-zerohead/chat-bridge)
- [Notifications](/docs/using-zerohead/notifications)
- [Inbox and reporting up](/docs/using-zerohead/inbox)

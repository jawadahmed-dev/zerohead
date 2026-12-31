# 54. Usage statistics

Decided by the owner on 2026-12-28 and built the same day (API level 82, no app migration, D1 migration `0004_usage_statistics.sql`).

## 1. Decisions

- **On by default**, with a notice and a switch. `TELEMETRY_ON_BY_DEFAULT` in `crates/core/src/telemetry.rs` is the one place that says so. A default that is on, with an ID kept on the computer, carries a risk under EU and UK privacy law (ePrivacy Art. 5(3), GDPR). The owner knows this. Never write that the statistics are anonymous, have no ID or need no consent.
- **Nothing is sent before the notice was on a screen.** This also holds for installs that update to this version.
- **Our own database only:** the website's Worker and its D1 database. No third-party service.
- **One message a day** made of counts from the local databases, instead of an event for each press. The app has no tracking code in its screens.
- **A random install ID** (UUID version 4). It answers how many installs are used and come back. Off deletes it from the computer, and **Make a new ID** replaces it.

## 2. The message

`TelemetryMessage` in `crates/core/src/telemetry.rs`. The Worker (`site/worker/telemetry.js`) refuses a message with any other field or value. The docs page `3.usage-statistics.md` lists the fields. Change the three together, and `site/content/privacy.md` with them.

Never add names, titles, prompts, memory, paths, email addresses, account IDs, keys or free text. The Worker adds the country from Cloudflare, and stores no IP address and no user agent. Rows are deleted after 400 days.

A new field or value needs the website deployed first, because an older Worker refuses the message.

## 3. When it is sent

`crates/server/src/telemetry.rs` looks 10 minutes after the start and then every hour, and sends when none was sent today (UTC). A message covers the time since the last one that arrived. One that failed is made again at the next look. It starts, wakes and stops no run.

It sends nothing when statistics are off, before the notice, from a build without the `updater` feature, or when the server's own environment has `ZEROHEAD_TELEMETRY=0`, `DO_NOT_TRACK` or `CI`. A background service does not get the variables of a terminal, so the docs name the switch first.

## 4. The website

`POST /api/count` counts four presses by day and country: copying either install command, **Get started** and GitHub. There is no ID and no cookie, and nothing is counted for a browser that sends Do Not Track or Global Privacy Control. A press on a download button goes the same way and is counted as a direct download.

## 5. What the owner sees

`/stats`, behind Cloudflare Access: installs used in 7 and 30 days, how many had a run succeed, how many came back after a week, agent tools, what is set up, versions, countries, platforms and the presses. The answer holds sums and no install ID.

"Used" is a day on which an app connected or the owner wrote something. A tab that stays connected for days counts only when something is written.

## 6. Where the notice and the switch are

| App | Notice | Switch and the exact message |
|---|---|---|
| Web app | A line at the top | Settings → General → Usage statistics |
| Phone apps | The same line, on every screen | The same card |
| Terminal UI | Home, `T` Turn off, `O` OK | Settings, `s`: `o` Off, `n` On, `v` the message, `i` a new ID |
| Command line | None | `zerohead telemetry status`, `on` or `off` |

Each reports `shown` only once a person can see it: not from a browser tab in the background, a phone app in the background, or a terminal that has not drawn Home. The first one to report starts the messages for that computer, and the notice stays everywhere until it is answered in one place. A remembered computer that is older than level 80 cannot be changed from another device, so its notice is not shown there.

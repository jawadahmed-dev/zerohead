# 65. The owner's time zone, and routines that run several times a day

Status: built for the new apps (plan 61), API 90, 2026-12-30.

In his words: a time zone setting that starts with the zone of his own desktop and can be changed by hand later. Agents are told it, so that whenever they say something they use it as their reference, and know where he is based. And one routine runs several times a day, such as every 2 hours from 9 AM to 6 PM, without making a routine for each.

## 1. The time zone

* **One setting for the installation:** `instance.settings` has `time_zone` (an IANA name), `time_zone_source` (`automatic` or `chosen`) and what automatic would give. `instance.update_settings` takes a name, or `null` for automatic. It lives in the `settings` table of `instance.sqlite`, so it needs no migration. A name that `jiff` does not know, or `Factory`, is refused in words.
* **Automatic** is the zone of the person's desktop: the desktop app tells it when it connects to the zerohead on its own computer, and again when it changed. This matters in WSL, whose own zone can be another one than that of Windows. It is kept, so it also holds while the app is closed. Until an app told one, it is the zone of the system zerohead runs on, and UTC when that has no name. A phone and a remote session never change automatic, because a phone travels. `chosen` always wins.
* **Agents** (every run of an agent with a prompt, in chats, threads, tasks and routines) are told, beside what else changes with each run: the zone with its offset now, the weekday, date and time there, that times they say or write are in this zone, and that it is about where the owner is based, for working days, seasons and what is near, but not his exact place, which they ask for when it matters. Every time zerohead writes into a prompt is in this zone and no longer in UTC. A tool answer that has a time in words says its zone.
* Programs an agent starts see the same clock: `TZ` on Linux and macOS when the zone is another one than the system's and the agent's own `env` has none. Never on Windows, whose programs read `TZ` in another way.
* **New routines** start with it, also those an agent suggests (`time_zone` is optional for the tool then) and those of a template. **A routine that is there keeps its own zone.** Its page can change it, as today.
* **In the apps:** Settings → General → **Time zone**: "Automatic, Kuala Lumpur (UTC+8)", and a list to search by city or name. Under it what it is for, and that routines keep theirs. The apps go on showing the time of a message in the zone of the device they run on.
* It is no part of usage statistics. The privacy policy says that agents, and so the companies whose models they use, are told the time zone.

## 2. Several times a day

* `daily` and `weekdays` get `also`: more clock times on the same days, beside `at`, which is the first. All of them together: at most 24, each once, in order, and at least an hour apart, also across midnight. `every_hours` stays as it is. Company migration `0062_routine_times.sql`.
* **In the apps** a routine that runs every day or on chosen days has **Once a day**, **Every few hours** (from, until, every 1, 2, 3, 4, 6, 8 or 12 hours) and **At times I choose**. Every few hours only fills in the times: every 2 hours from 09:00 to 18:00 is 09:00, 11:00, 13:00, 15:00 and 17:00. The times are shown before saving, with how many runs a week that makes, because each one costs money. Times that lie evenly are said as "Every 2 hours from 09:00 to 17:00", others one by one.
* **Nothing else changes about spending:** one open task for each routine (a time that comes while the last one is still open is skipped and says so), no time is made up for, at most 24 a day and one an hour, nothing for an agent that cannot run. In the hour that the clocks skip or repeat no time makes two tasks.
* Every place that says or works out when a routine runs knows all its times: its page, the list, Week, the agent's page, the approval of a routine an agent suggests (a yes must show every time), saved views, templates and exports, `routine_create` and `routine_update`, action proposals, `zerohead agent routine`.
* The old web app and the terminal only get the right words where they show a schedule, because one can still say yes there.
* **Clock changes:** resolve a missing time with the offset before the change, and a repeated time at its first occurrence. In real time keep the first slot, then only slots at least an hour after the last kept one, even if the computer slept. That leaves at most 24 in any 24 hours. The store still checks both limits, including a press of Run now.
* **Approval:** the proposed schedule and the one before it name every time with its zone. `routine_times` repeats the proposed schedule for a change from or to several times. An older app sees an unknown field and offers no yes.

## 3. Checks

Time zone: a computer in UTC with an app in another zone; chosen and back to automatic; an unknown name; a restart; a phone that connects; the prompt of a chat, a task and a routine; summer time. Routines: every number of hours; days and times together; the night the clocks change, both ways, in two zones; a time while the last task is open; a computer that slept over two times; changing the times in the middle of a day; the count of runs over a week with a fixed clock.

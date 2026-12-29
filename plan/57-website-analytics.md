# 57. Website analytics

**Status:** the website's part is built (2026-12-29) and off until the owner sets the repository
variable `GA_MEASUREMENT_ID`. Following people into the installed zerohead is not built.

## What it answers

Where visitors come from, what they do on `zerohead.app`, and whether they download. Before this we
had separate totals: Cloudflare Web Analytics (visits, no `utm_` tags), daily presses and downloads,
and the daily message of an installed zerohead (`plan/54`). The owner asked for a ready-made tool
instead of building more of our own (2026-12-29).

## Decisions

- **Google Analytics 4, loaded directly.** Google Tag Manager only loads other tags and stores
  nothing. Cloudflare Zaraz (free up to 1,000,000 events a month) sends events on to a tool and has a
  cookie question of its own, but the reports still need GA4 behind it, and its setup would live in the
  dashboard instead of here. With one tool, neither is worth it.
- **Asked first, everywhere.** Nothing is loaded from Google and no cookie is set before **Allow**.
  Both answers look the same. **Cookie settings** in the footer changes the answer, and a no deletes
  the cookies. Do Not Track and Global Privacy Control count as a no.
- **The website only.** The app, the phone apps and Connect have none. Google sets the
  cookies for the whole domain, so a browser also sends them to Connect, which does not read them. Advertising features are off.
- **Off without an ID.** Then there is no question and no cookie, Google is not in the policy, and
  the privacy page says so.

`site/README.md` has the events and the settings of the property.

## To know when reading the numbers

People who say no are not in Google Analytics, so use it for shares (which source leads to downloads)
and `/stats` for totals. An install command runs in a terminal, so a copied command is the last thing
the website sees of it.

## Turning it on

1. At `analytics.google.com`, create an account and a property, with a web stream for
   `https://zerohead.app`. Keep Enhanced measurement on: it counts the pages opened inside the site.
2. Set the repository variable `GA_MEASUREMENT_ID` to the stream's `G-…`, set the date at the top of
   `site/content/privacy.md` to that day, and run **Deploy website**.
3. In the property: mark `app_download`, `copy_install_unix` and `copy_install_windows` as key events,
   add an event-scoped custom dimension for `file`, and set data retention to 14 months.

## Not built

Knowing which source leads to an install that is used. The simplest way is a question at the first
start, "Where did you hear about us?".

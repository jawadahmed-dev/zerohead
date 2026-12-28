# 56. Tracking the user flow from end to end

**Status:** a note for later (the owner, 2026-12-28). Nothing is decided or built.

## What we want

See how people move from their first visit to regular use, and where they stop. The owner's
first idea for the tool is Google Tag Manager (GTM).

A first guess at the steps: visit to `zerohead.app`, install command copied or download, first
start, first company and bot, an agent tool connected, first finished run, still used a week later.

## What we have today

- **Website:** Cloudflare Web Analytics, and daily counts of downloads, copied install commands,
  **Get started** and GitHub presses.
- **Installed zerohead:** one message of counts a day (`plan/54`).

These are separate totals. Nothing connects a website visit to an install.

## To settle before building

- **Is GTM the right tool?** It loads and fires tags but stores and reports nothing itself, so it
  also needs an analytics tool such as GA4.
- **Where does it run?** GTM fits the website. The app's screens have no tracking code (`plan/54`),
  and the hosted app's Content-Security-Policy allows nothing from another address. The website's
  policy would need to allow Google's addresses.
- **How do we connect a visit to an install?** The install command runs in a terminal, outside
  the browser, so GTM alone cannot follow it.
- **What do we promise people?** `site/content/privacy.md` says the site sets no cookies, and that
  usage statistics go to no analytics company. GA4 normally sets cookies, so the policy would
  change first, and visitors in some countries would have to be asked for consent.
- **Is there a simpler way?** Extending our own counts may answer enough without Google.

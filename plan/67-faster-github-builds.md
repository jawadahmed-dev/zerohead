# 67. Faster GitHub builds with Blacksmith

**Status:** a note for later (the owner, 2026-12-30). Not designed in detail, not built. Look at it after
the release of `plan/61-three-apps-and-sign-in.md`.

## The idea

Run some GitHub Actions jobs on Blacksmith's faster machines, inside its free minutes. When those are
used up, run them on GitHub's own machines again, as today.

## What we have today

- The repository is public and uses GitHub's standard machines, so builds are free with no minute limit.
  Blacksmith would save no money. The gain is speed (it says about twice as fast, not measured by us) and
  less waiting for a Mac, which GitHub sometimes cannot find within 15 minutes.
- Minutes used from 2026-11-30 to 2026-12-13: Linux 1,662, Windows 909, Mac 381. Later runs were not
  counted, and there were many more of them.

## What Blacksmith gives (looked up on 2026-12-30)

- 3,000 free minutes a month for each organization, counted in minutes of its smallest Linux x64 machine.
  A minute of its smallest Windows machine counts as 2, and one of its smallest Mac as 20, so the
  allowance is 150 Mac minutes. Use it for the Linux tests of the apps, not for Macs.
- It has no fallback. At a spend limit that blocks, new jobs fail and are not sent to GitHub.
- With a limit of $0 set to **Block new work**, runner minutes are never charged.

## How the fallback could work

A small job on GitHub runs first, reads the minutes used (`blacksmith usage`, with an organization
token) and picks the machine for the other jobs through `runs-on`. It picks GitHub when little is left or
when Blacksmith does not answer. The $0 limit stays on as a safety stop.

## To work out

- **An organization.** Blacksmith does not work with personal repositories, and `jawadahmedtaj/zerohead`
  is one. Moving it affects links, secrets, deployments and releases.
- **Trust.** Blacksmith would run our code and builds. Signing and publishing stay on GitHub, so the
  release keys never go there.
- **Jobs at the limit.** Several jobs that start together can still pass the limit, and then need to be
  started again.

## First step

Time one Linux test on Blacksmith in a separate test organization. Go on only if it is really about twice
as fast.

Sources: [machines and free minutes](https://docs.blacksmith.sh/blacksmith-runners/overview.md),
[spend limits](https://docs.blacksmith.sh/blacksmith-administration/spend-limits.md),
[organizations only](https://docs.blacksmith.sh/introduction/quickstart.md),
[GitHub's billing](https://docs.github.com/en/billing/concepts/product-billing/github-actions).

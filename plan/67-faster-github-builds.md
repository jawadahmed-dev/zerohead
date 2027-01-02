# 67. Faster GitHub builds with Blacksmith

**Status:** the iPhone job can run on a Blacksmith Mac when asked (2027-01-02). The rest is a note for later
(the owner, 2026-12-30).

## The iPhone job, measured on 2027-01-02

The same commit, once on each machine, both without a saved Kotlin/Native cache:

| | GitHub `macos-latest` | `blacksmith-6vcpu-macos-latest` |
|---|---|---|
| Waiting for a Mac | 4 s | 29 s |
| Tests in the simulator | 493 s | 181 s |
| Build the app | 216 s | 65 s |
| The app starts | 303 s | 68 s |
| The whole job | 18 min 42 s | 6 min 2 s |

Blacksmith bills that as 7 Mac minutes, which is 140 free minutes. The organization has 10,000 a month through
the open-source program (the owner, 2027-01-02), enough for about 71 such runs. GitHub stays the default:
`gh workflow run mobile.yml --ref <branch> -f iphone_only=true -f iphone_on=blacksmith`.

## When GitHub has no Mac (the owner, 2027-01-02)

GitHub stays first. When it gives up on a Mac job after 15 minutes, `mac-retry.yml` runs that job again in the
same run, on Blacksmith, once. A job that ran and failed, a run that someone cancelled and the code of a fork
never go there. It covers Mobile, Tests, Branch tests and Desktop build, except the bridge test and the
measured starts, which stay on GitHub's machines. Releases stay there too, with `release-retry.yml`.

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
  allowance is 150 Mac minutes. With the 10,000 of the open-source program it is 500.
- It has no fallback. At a spend limit that blocks, new jobs fail and are not sent to GitHub.
- With a limit of $0 set to **Block new work**, runner minutes are never charged.

## How the fallback could work

A small job on GitHub runs first, reads the minutes used (`blacksmith usage`, with an organization
token) and picks the machine for the other jobs through `runs-on`. It picks GitHub when little is left or
when Blacksmith does not answer. The $0 limit stays on as a safety stop.

## To work out

- **An organization.** Blacksmith does not work with personal repositories. `jawadahmed-dev/zerohead`
  belongs to an organization, so this no longer stands in the way.
- **Trust.** Blacksmith would run our code and builds. Signing and publishing stay on GitHub, so the
  release keys never go there.
- **Jobs at the limit.** Several jobs that start together can still pass the limit, and then need to be
  started again.

## Next step

Time one Linux test and one Windows build on Blacksmith, with machines of 4 cores or more: GitHub gives
public repositories 4. Go on only if they are really about twice as fast.

Sources: [machines and free minutes](https://docs.blacksmith.sh/blacksmith-runners/overview.md),
[spend limits](https://docs.blacksmith.sh/blacksmith-administration/spend-limits.md),
[organizations only](https://docs.blacksmith.sh/introduction/quickstart.md),
[GitHub's billing](https://docs.github.com/en/billing/concepts/product-billing/github-actions).

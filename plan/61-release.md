# Going out: the first release with the new apps (plan 61, stage E)

Written on 2026-12-30. **Nothing here is approved by being written down: the owner says when.** The old web app, the old desktop app, the terminal app and pairing codes go in this same release (the owner, 2026-12-30).

## Before

| | Who | Done |
|---|---|---|
| The owner tries the new app on Windows with a copy of his company | Owner | 2026-12-30: "looks good". One company with 23 agents and 635 tasks came over from 0.41.0, on hold, with no run. Windows Hello protects the key |
| He sees one agent work in it | Owner | Skipped by him on 2026-12-30 |
| Start time and memory on a real Mac, Touch ID, the unsigned app after a download | Owner, on his Mac, which has the older app. With "zerohead trial" from `feature/trial-devices` beside it | GitHub's Mac: 5.4 s until Today (the old app 6.5 s), the first start 14.5 s. The limit is 3 s |
| The phone app on a real Android phone: sign in, approve a device, open a page of an agent once | Owner, on his phone, which has today's app. With "zerohead trial" beside it | |
| An account only for other devices (`plan/61` §3, "Without an account"), in the app, on the website and in the release notes | `feature/account-optional` | Merged on 2026-12-30. All tests of the apps, the accounts and the journeys were green |
| The trial copy of Connect for these two, `zerohead-connect-trial` in the owner's Cloudflare account, deployed and deleted with `connect/scripts/trial-service.ts` of that branch | He said yes on 2026-12-30 | |
| The removal of the old apps in `feature/three-apps`, with everything tested on the result | `feature/remove-old-apps` | Merged in the night of 2026-12-30 |
| The desktop app of 0.41.0 finds the new one after the server was updated, and replaces itself (`plan/61-removal.md`, "The installed desktop app") | Tested on GitHub | 2026-12-30: 15 of 15, five situations on each of the three systems, with the real 0.41.0 app |
| Pictures of pages drawn by the app with the system's web view, without a hidden Chromium (`plan/64` §2). On Android only a real phone can show whether it works, so it is in the test apps | `feature/page-webview` | |
| The rules for the list of devices read by somebody who knows encryption (`PROTOCOL.md` §17, §18) | If possible | |
| Google sign-in | Owner, can come later | Off until its two settings are there (`connect/README.md`), then `google: true` in `site/content/connect.yml` |

`feature/trial-devices` is never merged. It serves this one test, and its special cases don't belong in the program that people get. Its apps are built after `feature/account-optional` was merged here and from here into it, so he tries what goes out.

The iPhone app is not published, so nothing of it holds up this release, and it is not tested now (the owner, 2026-12-30). Its code still has to compile. Before it is published, a page of an agent has to be opened once on a real iPhone.

## On the day

1. ~~The owner's account to `unlimited`~~ It is already. Checked on 2026-12-31, only by reading and counting: migrations 0001 to 0008 are applied, no row is without its account, no account has two passwords, and the settings for sending email are there. So migration 0009 meets nothing it was not made for.
2. **One pull request from `feature/three-apps` to `main`** with, in a commit of its own:
   - `version` in `Cargo.toml`, then `cargo update --workspace`. `NEXT` in `connect/scripts/interop-homes.ts` is the version after it.
   - `zerohead.version` and `zerohead.build` in `mobile/gradle.properties`. This publishes the Android app.
   - `[RELEASE DATE]` in `site/content/privacy.md`.
   - `CHANGELOG.md`: **Unreleased** becomes the version with its date. At most 200 lines and 16 KB are shown.
3. **Run on that commit:** whole server and engine, `gradle=all`, accounts, journeys, service, move, the three installers, the website, lint with `cross`.
4. **Merging starts four things at once:** Connect with migration 0009, the website, the release and the Android app. Connect and the website are there after minutes, the programs after about an hour, each system's desktop app before its server (`plan/61-removal.md`, "The order of publishing"). This order is right: today's apps work with the new Connect (journey 2), the new apps need it, and the website has to know the new tools before the first usage message comes. For that hour the website describes an app that is not there yet, and whoever used zerohead in the browser of a phone sees the page with the download.
5. **After migration 0009 there is no way back to the old Connect.** A fault is fixed forward.

## After

- `https://connect.zerohead.app/health` answers, a sign-in with an address of the owner gets its six digits by email, and the installed zerohead still connects.
- Each `latest/desktop-<system>.json` names the new app and carries its signature. Its publication gates that system's server. Linux also waits for Windows for WSL (`plan/61-removal.md`). When GitHub has no runner and no job ran and failed, `release-retry.yml` tries again.
- The owner's PC updates by itself, he signs in, and lets his phone in.
- There is no old web app to go back to. A version that does not start is taken back by the updater. Any other fault is fixed with a new version.
- PRs #342, #346 and #347 are contained in this one and are closed.

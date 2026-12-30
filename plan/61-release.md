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
| Pictures of pages drawn by the app with the system's web view, without a hidden Chromium (`plan/64` §2). On Android only a real phone can show whether it works, so it is in the test apps | `feature/page-webview` | Merged on 2026-12-31. Green on Windows, Mac and Linux |
| The rules for the list of devices read by somebody who knows encryption (`PROTOCOL.md` §17, §18) | If possible | |
| Google sign-in | Owner, can come later | Off until its two settings are there (`connect/README.md`), then `google: true` in `site/content/connect.yml` |

`feature/trial-devices` is never merged. It serves this one test, and its special cases don't belong in the program that people get. Its apps are built after `feature/account-optional` was merged here and from here into it, so he tries what goes out.

The iPhone app is not published, so nothing of it holds up this release, and it is not tested now (the owner, 2026-12-30). Its code still has to compile. Before it is published, a page of an agent has to be opened once on a real iPhone.

## On the day

1. ~~The owner's account to `unlimited`~~ It is already. Checked on 2026-12-31, only by reading and counting: migrations 0001 to 0008 are applied, no row is without its account, no account has two passwords, and the settings for sending email are there. So migration 0009 meets nothing it was not made for.
2. **One pull request from `release/0.42.0` (off the integrated `feature/three-apps`) to `main`** with, in a commit of its own:
   - `version` in `Cargo.toml`, then `cargo update --workspace`. `NEXT` in `connect/scripts/interop-homes.ts` is the version after it.
   - `zerohead.version` and `zerohead.build` in `mobile/gradle.properties`. This publishes the Android app.
   - `[RELEASE DATE]` in `site/content/privacy.md`.
   - `CHANGELOG.md`: **Unreleased** becomes the version with its date. At most 200 lines and 16 KB are shown.
3. **Run on that commit:** whole server and engine, `gradle=all`, accounts, journeys, service, move, the three installers, the website, lint with `cross`.
4. **Stage and rehearse before asking for go.** Merging starts four things at once: Connect with migration 0009, the website, the release and the Android app. Today's apps work with the new Connect (journey 2), the new apps need it, and the website has to know the new tools before the first usage message comes. Follow the commands below.
5. **After migration 0009 there is no way back to the old Connect.** A fault is fixed forward.

### Before go

Use a branch containing the latest main, the final version changes and all the work to publish. Keep main quiet through publication. Check the tests above, the owner's device checks and the account change. Check that the original Android keystore and password, release key and both Tauri secrets are still in `release`, the public update key is set, and the repository has the Firebase configuration, bucket and deployment credentials. Keep GitHub runners free. An approval wait in `release` counts against the five minutes.

```sh
branch=release/0.42.0
git fetch origin main "$branch"
git merge-base --is-ancestor origin/main "origin/$branch" || exit 1
head=$(git rev-parse "origin/$branch")
pr=$(gh pr view "$branch" --json number --jq .number)
gh pr view "$pr" --json baseRefName,headRefOid,mergeable,isDraft
gh workflow run release-build.yml --ref "$branch" -f stage=true
gh run list -w release-build.yml --branch "$branch" --commit "$head" --limit 5
```

Use the ID from **Stage release**, not an ordinary Release build. Each installer takes its own tested server. Android needs the Firebase project. The final check binds all seven artifact IDs and digests to the commit, both versions and Android build number. Artifacts last 21 days. A stage is eligible for **less than 14 days from the original dispatch**, even on a retry.

```sh
read -r stage  # paste the staging run ID
gh run view "$stage" --exit-status
scripts/release-status.sh "$branch" "$stage"
gh workflow run release-build.yml --ref "$branch" -f rehearse="$stage"
gh run list -w release-build.yml --branch "$branch" --limit 5
read -r rehearsal  # paste the Rehearse release ID
gh run view "$rehearsal" --exit-status
gh run view "$rehearsal" --web  # job times and 7/7 in the summary
```

The rehearsal uses read-only GitHub access, disposable keys, a directory per upload and simulated deployment times. Allow for two successive real uploads (desktop then server). If the branch changes, check again: only `site/content/**`, `plan/**` and `CHANGELOG.md` may differ. Notes always come from the merge. Any other change, including a workflow change, needs another stage. Automatic lookup considers the last 100 manual Release builds; the status command without an ID must find the intended stage too. A failed lookup on main logs the reason and starts normal builds, which take longer than five minutes.

**The release itself, in the night of 2026-12-30.** Stage `52803162473`, 7/7. Rehearsal `52820223931` finished its last upload at +123s, so **about 2m45s** with real uploads. The pull request is #357. Run `scripts/release-status.sh` from `feature/three-apps`: Cloudflare turns away the one on the release branch (fixed after the stage, and a change of `scripts/` there would need a new one).

**Timing on the workflow branch, before the version changes.** Stage `52790134217` took 22m30s. Rehearsal `52794249214` finished the last local upload job at +134s (the pointer at +132s), down from +178s in `52788952728`. The first Linux installer download after the gate took 29s. Downloads now overlap the deploys. Connect and site stood in at +100s and +98s, from `52464736217` and `52465762426`. Adding the longest real desktop and server upload steps in `52465544654` (24s and 15s) gives **about 2m53s** to the last upload job. Allow for larger installers, runner queues, live checks, approvals and network delays. Use the new stage and rehearsal on the versioned branch for the decision.

### Only after the owner says go

Check **main**, **MERGEABLE**, the exact head, green checks and `7/7 ready` for the stage above. Stop if a check is missing. Merge once; never push a tag. These commands assume the same shell as above.

```sh
git fetch origin main "$branch"
git merge-base --is-ancestor origin/main "$head" || exit 1
test "$(git rev-parse "origin/$branch")" = "$head" || exit 1
gh pr checks "$pr" || exit 1
scripts/release-status.sh "$branch" || exit 1
gh pr ready "$pr" || exit 1  # it is a draft until go, so nobody merges it by accident
gh pr merge "$pr" --merge --match-head-commit "$head" || exit 1
sha=$(gh pr view "$pr" --json mergeCommit --jq .mergeCommit.oid)
gh run list --branch main --commit "$sha" --json databaseId,workflowName,status,conclusion,url
```

Repeat the last command to watch **Deploy Connect**, **Deploy website**, **Release**, **Release Android**. Open a run with `gh run view ID --web`. Signing overlaps deployment. Each changed service must finish and pass its named live check at that SHA within the ten-minute gate. A service whose tree did not change is skipped. Then Android and the three desktops can publish independently. Each desktop publishes the signed updater JSON and plain pointer before its server; Linux also needs the Windows desktop for WSL. The GitHub release lists the successful systems.

```sh
scripts/release-status.sh main "$stage"
git fetch origin main
gh release view "v$(git show "${sha}:Cargo.toml" | sed -n 's/^version = "\([0-9.]*\)"$/\1/p')"
curl -fsS https://connect.zerohead.app/health
curl -fsSI https://zerohead.app/ | grep -i x-zerohead-build
```

Check the public column against the branch, including Android and all three JSON rows. The status command checks readiness separately from the live versions. Then do the checks below.

### If one part fails

* `gh run view ID --log-failed` shows the fault. For missing machines or transient errors use `gh run rerun ID --failed` on the **same run**. Before go this rebuilds failed parts and their dependants, including the final check. A missing Mac holds staging. A source fix needs a fresh stage and rehearsal.
* If a deployment fails, times out or skips its live check, no pointers move. Rerun the failed deployment at the same SHA first. For a skipped check, correct the setting and dispatch the affected deploy only while main still names that exact commit. After both live checks pass, rerun failed jobs on **each** affected release. Never bypass the gate.
* For a missing runner during publication, Release retry tries up to eight attempts when no job actually ran and failed. For a failed signature or upload correct the setting or transient fault and rerun failed jobs. If a selected artifact disappeared, rerun **all** jobs of the affected release (`gh run rerun ID`) to select again or rebuild. Keep published files and signatures. An actual program fault needs a newer version. Never roll back Connect or a pointer.

## After

- `https://connect.zerohead.app/health` answers, a sign-in with an address of the owner gets its six digits by email, and the installed zerohead still connects.
- Each `latest/desktop-<system>.json` names the new app and carries its signature. Its publication gates that system's server. Linux also waits for Windows for WSL (`plan/61-removal.md`). When GitHub has no runner and no job ran and failed, `release-retry.yml` tries again.
- The owner's PC updates by itself, he signs in, and lets his phone in.
- There is no old web app to go back to. A version that does not start is taken back by the updater. Any other fault is fixed with a new version.
- PRs #342, #346 and #347 are contained in this one and are closed.

# zerohead website

The public website and docs use the Next.js App Router and React. Cloudflare Workers serves the
static export, and the download Worker handles `/download/*`, `/api/downloads`, `/api/stats`, `/api/telemetry` and `/api/count`. Styles use the shared
tokens and fonts in `../design`. Content lives in Markdown and YAML under `content/`.

Use Node 24 and pnpm 12. Run these commands from the repository root.

## Run, check, build

| Do | Command |
|---|---|
| Install | `pnpm --dir site install --frozen-lockfile` |
| Develop | `pnpm --dir site dev` (http://localhost:3000) |
| Typecheck | `pnpm --dir site typecheck` |
| Build | `pnpm --dir site generate` (exports to `site/out`, verifies CSP and stages the files in `site/.output/public`) |
| Verify links and CSP | `pnpm --dir site links` and `node site/scripts/csp.mjs --verify site/out` |
| Preview the export | `pnpm --dir site preview` after generating (local Wrangler at http://localhost:8788) |
| Unit tests | `pnpm --dir site test` covers content, export parity, CSP and the download Worker |
| Browser checks and screenshots | `pnpm --dir site exec playwright install chromium` once, then `pnpm --dir site check [screenshot folder]` after generating |
| Remake the generated artwork | `pnpm --dir site assets` regenerates `public/favicon.svg` from the tokens, and `public/og.png` and `public/today.png` from the generated site. Commit them and generate again |

The browser suite runs the unit tests and uses local Wrangler with disposable D1 and R2 fixtures.
It checks the CSP and subresources of every exported page, light and dark,
appearance before hydration, responsive header geometry, keyboard navigation, search, installer
visibility and stats. Use Wrangler preview to test deployment behavior such as redirects and
response headers. See `../plan/48-site-nextjs-migration.md` §8 for export parity and local smoke checks.

## Where things are

| Path | What |
|---|---|
| `app/(site)/` | Home, docs, guides, comparison pages, changelog, privacy and downloads |
| `app/` | Root layout, error pages and static route handlers for search, sitemap, robots and text feeds |
| `app/assets/css/main.css`, `home.css` | Site styles and imports from the design package, and the home page |
| `components/`, `hooks/` | Navigation, search, light and dark, the sample company and pictures of Home, code blocks and download stats |
| `lib/content/`, `lib/seo.ts` | Content validation, Markdown rendering, navigation, feeds, search and metadata |
| `content/home.yml`, `content/source/` | Shared Home words and the public/private source variants |
| `content/installer.yml`, `content/install/` | Installer flags and Home copy for the four release states |
| `content/connect.yml` | Whether signing in with Google is offered (`google`), for the `::if-google` parts of the sign-in and privacy pages |
| `content/docs/` | Numbered docs groups and pages. `.navigation.yml` names the group. The install flags select one of four source files for the same Install URL |
| `public/` | Installer scripts, artwork, the pre-paint appearance script, `_redirects` and `.assetsignore` |
| `scripts/` | Export and staging, links and CSP verification, unit and browser checks, artwork and live deployment checks |
| `worker/download.js`, `worker/telemetry.js`, `wrangler.jsonc`, `migrations/` | Static assets deployment, downloads from R2, and download counts and usage statistics in D1 (`plan/54`) |

## Settings

These variables are read at build time and retain their existing names.

| Variable | Default | What it does |
|---|---|---|
| `NUXT_PUBLIC_SITE_URL` | `https://zerohead.app` | Sets the site's canonical address in metadata and feeds |
| `NUXT_PUBLIC_REPO_URL` | empty | Loads the private source copy when empty. A public GitHub URL selects the public copy and enables GitHub links, **Edit this page** links and the clone command on Build from source |
| `GA_MEASUREMENT_ID` | empty | The ID of the Google Analytics property (`G-…`). Turns on the question about cookies, the privacy page's part about them and Google's addresses in the policy. Empty, the site has none of these |

## Analytics and cookies

`components/CookieChoice.tsx` asks, and `lib/analytics.ts` loads Google's `gtag.js` only after **Allow**. The
answer is kept in `localStorage` (`zerohead.analytics`), and **Cookie settings** in the footer changes it. A no
deletes the cookies. A browser that sends Do Not Track or Global Privacy Control is not asked. The
cookies are for all of `zerohead.app` (Google allows no less), so a browser also sends them to Connect, which does not read them. `/stats` is left out.

Google Analytics counts pages by itself, with Enhanced measurement on in the property. The site adds these events: `app_download` (with `file`: `windows`,
`macos`, `linux-deb`, `linux-rpm`, `linux-appimage` or `android`), `copy_install_unix`, `copy_install_windows`,
`get_started` and `github`. In the property, mark `app_download` and the two `copy_install_…` as key events, and
add an event-scoped custom dimension for `file`. Use links with `?utm_source=…` when sharing the site.

In a page, lines between `::if-analytics` or `::unless-analytics` and `::end-if` work like the ones for `desktop`.

## Google sign-in, the privacy date and pictures

- **Google:** `google` in `content/connect.yml` is off until Connect has its Google settings. Turn it on together with them. Lines between `::if-google` or `::unless-google` and `::end-if` belong to one state.
- **Date of the privacy page:** `[RELEASE DATE]` stands for the day the new apps ship. Write the day in before that release.
- **Pictures of the app:** a line such as `![What it shows](/pictures/sign-in.png)` stays out of the build until `public/pictures/sign-in.png` is there. Add the file and the picture appears. `grep -rn '(/pictures/' content` lists them.
  Run `branch-tests.yml` with `-f gradle=":shared:jvmTest --tests *SignedInTest.sitePictures -PsitePictures=true"`.
  Copy the four PNGs from `_temp/pictures/` in the `apps` artifact into `site/public/pictures/`. Check them with `-f site=true`.

## The installer switch

The flags in `content/installer.yml` select the Home copy and the page served at
`/docs/get-started/install`. The export removes disabled scripts from `out/` and checks each enabled
script against the file in `public/`.

| `ready` | `macos_windows` | `desktop` | Exported scripts |
|---|---|---|---|
| false | false | false | None |
| true | false | false | `/install.sh` |
| true | true | false | `/install.sh` and `/install.ps1` |
| true | true | true | `/install.sh`, `/install.ps1` and `/system.js` |

With `desktop` on, Home and Install lead with a download button for the visitor's system
(`components/DownloadApp.tsx`). `public/system.js` names that system before the first paint, and the
page shows every download without JavaScript. In any page, lines between `::if-desktop` or
`::unless-desktop` and `::end-if` belong to one state of the switch. Put an empty line inside the part, before
`::end-if`, and none after it, so that the other state is not changed.

All three are on. After changing them, generate the site and run the link and browser checks.

## The Content-Security-Policy

The export moves each recognized Next.js Flight payload into a SHA-256-named JavaScript file
under `/_next/static/flight/`. Its blocking script tag stays in the original position and executes
in the original order. The verifier checks the Flight file bytes against their names and checks
that the HTML references the complete set of assets.

One `/*` rule in `site/out/_headers` covers every static page and the 404 document. The script
policy hashes the two shared Next.js bootstrap scripts. The longest line is 395 characters.
Growth in page count or Flight payloads leaves the rule count and policy length unchanged.
The build rejects unknown inline scripts, inline CSS, event attributes, and `javascript:` URLs.
When upgrading Next.js, recheck the recognized output forms and run the browser suite. Cloudflare
Workers allows 100 rules and 2,000 characters per line.

The policy allows same-origin resources and the two path forms of Cloudflare's analytics beacon at
`static.cloudflareinsights.com/beacon.min.js`. The live zone injects the beacon and sends reports
to the site's own `/cdn-cgi/rum`. The browser suite checks that the versioned beacon path is allowed,
a sibling path is blocked, and an unrecognized inline script is blocked. Use
`curl -sI http://localhost:8788/docs/get-started/install` during local preview to inspect the docs policy.

## Downloads

`https://zerohead.app/download/<key>` serves the object `<key>` of the private R2 bucket
`zerohead-downloads` through `worker/download.js`. The release workflow
(`../.github/workflows/release.yml`) writes it:

| Key | What | Cache |
|---|---|---|
| `releases/<version>/zerohead-<version>-linux-x86_64.tar.gz` | The program, `LICENSE` and a `README` | a year, immutable |
| `releases/<version>/zerohead-<version>-linux-x86_64.tar.gz.sha256` | Its SHA-256 | a year, immutable |
| `latest/linux-x86_64` | `version=`, `file=` and `sha256=` lines, read by `install.sh` | 5 minutes |

The Worker answers `GET` and `HEAD` only (405 otherwise), with the content type, `Content-Length`,
`ETag`, a single range (206), and 404 for anything missing. A range R2 cannot use (past the end, two
ranges, another unit) comes back from R2 as the whole file, which the Worker answers with a plain
200; 416 only when R2 refuses a range, and 502 for any other fault of the bucket. Cloudflare routes `/download/*`, `/api/downloads`, `/api/stats`, `/api/telemetry` and `/api/count` to the Worker through `assets.run_worker_first`.

Archive downloads are counted in D1 by who asked, from the `User-Agent`: `zerohead-install`
(`install.sh`, `install.ps1`) is an install, `zerohead` an update. Every other request for a file counts as nothing, because many crawlers call themselves
a browser and follow every download link. A direct download is a press on the site's button instead:
`PressCounter.tsx` tells `/api/count`, and the browser must run on the system the file is for. Browsers that send
Do Not Track or Global Privacy Control and links from elsewhere are not counted. `/api/downloads` is the public total.
`/stats` and its data `/api/stats` are the owner's: the Cloudflare Access application "zerohead
download stats" asks for an email code, and the Worker checks Access's token again with
`ACCESS_TEAM` and `ACCESS_AUD` (`wrangler.jsonc`). A new Access application has a new `ACCESS_AUD`.
Locally `/api/stats` answers 403. The page lists the 10 newest versions. Its totals count all of them.

To try it locally with a stand-in bucket (never the real one: `--local` writes only to the folder
given):

```sh
cd site
pnpm exec wrangler r2 object put zerohead-downloads/latest/linux-x86_64 --file <release>/latest/linux-x86_64 --local --persist-to .wrangler/state
pnpm exec wrangler dev --local --port 8788 --persist-to .wrangler/state
curl -i http://localhost:8788/download/latest/linux-x86_64
```

`scripts/release-linux.sh <folder>` at the repository root makes such a release folder.

## Editing content

Edit Markdown or YAML in `content/`, preview with `pnpm --dir site dev`, and submit the change
in a pull request. Public builds link to the corresponding Markdown file on GitHub through
**Edit this page**. Markdown supports the existing `::note` and `::clone-command` blocks.

## Deploying

`.github/workflows/deploy-site.yml` deploys changes under `site/` or `design/` when they reach
`main`. The **Deploy website** action can also run on `main` or on a version tag. The build job
sets `NUXT_PUBLIC_REPO_URL` from `SITE_REPO_URL`, verifies links and CSP, and uploads `site/out`
including hidden files. The deploy job restores it directly to `site/.output/public`, installs
the pinned Wrangler alone, applies D1 migrations and deploys. It uses
`CLOUDFLARE_API_TOKEN` and `CLOUDFLARE_ACCOUNT_ID`.

For a manual deploy, generate the export with the public repository URL. From `site/`, apply
`pnpm exec wrangler d1 migrations apply zerohead-site-stats --remote` before
`pnpm exec wrangler deploy` using the owner's Cloudflare access.

`site/scripts/live.sh` checks six cache-busted Home responses for the CSP and `X-Zerohead-Build`
headers in the restored artifact. The build header comes from the exported Next.js build manifest
directory. The script also checks both headers on the Install docs and a nested 404, compares
the served installer files with the artifact, and probes downloads and stats.

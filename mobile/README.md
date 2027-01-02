# zerohead for phones and computers (`mobile/`)

The Android, iPhone and desktop apps share one Kotlin Multiplatform code base and one set of Compose screens. They reach other computers through zerohead Connect, end-to-end encrypted ([`connect/PROTOCOL.md`](../connect/PROTOCOL.md)). See [`plan/61-three-apps-and-sign-in.md`](../plan/61-three-apps-and-sign-in.md).

The desktop app reaches zerohead on the same computer without the internet.

| Folder | Contents |
|---|---|
| `shared/` | Everything the apps share, which is nearly all of it |
| `androidApp/` | The Android app: one activity, the manifest, the icon |
| `iosApp/` | The Xcode project: one Swift file, the icon, the settings |
| `desktopApp/` | The desktop app for Windows, macOS and Linux: `main`, its window, the tray, one app at a time, the installers. What it draws is in `shared/` |

Inside `shared/src/commonMain`: `crypto/` and `connect/` (the encrypted channel and the service), `trust/` and `account/` (the list of devices and who may join it), `rpc/` (requests, events, reconnecting), and what the screens stand on. **Read [`FOUNDATION.md`](FOUNDATION.md) before you change or add a screen.** `androidMain` and `iosMain` hold only what each phone does in its own way: key and secret storage, settings, the bars.

## Try it on Android

You need Java 17 or newer and the Android SDK (Android Studio brings both). The build fetches the rest.

1. On the phone, turn on **Developer options → USB debugging**, and connect it.
2. Run `./gradlew :androidApp:installDebug` here. Or open this folder in Android Studio and press Run.
3. In the app, make an account or sign in. The first device begins the account's list of devices, and each other one is approved on it. For an older computer, update zerohead and sign in there first. An already paired phone keeps its sign-in.

It needs Android 12 or newer, and zerohead 0.32 or newer on the computer. The debug app is called "zerohead debug" and can stand beside the released one.

## Try it on an iPhone

You need a Mac with Xcode 16.2 or newer and Java 17 or newer.

1. Write `DEVELOPMENT_TEAM = <your team ID>` into `iosApp/Configuration/Local.xcconfig`. Git ignores that file. The simulator does not need it.
2. Open `iosApp/iosApp.xcodeproj`, pick your iPhone and press Run. The first build takes several minutes.
3. Sign in as above.

It needs iOS 17 or newer.

## The desktop app

Development builds are called "zerohead trial" and use their own settings folder (`DesktopProduct` in `shared/`). The release build uses `-PdesktopShipping=true`. Its icons are in `desktopApp/icons/`.

- **Where it finds zerohead:** `<data folder>/access.json`, which a running server writes and removes (`plan/61-build-plan.md` §2). On Windows it also asks the zerohead inside each running WSL distribution with `zerohead access --json`. It never opens the database. A server that was killed leaves its file, so whoever answers there first has to prove that it wrote it, and is told nothing before (`LocalChannel.kt`).
- **Run it:** `ZEROHEAD_HOME=<folder> ZEROHEAD_APP_HOME=<folder> ./gradlew :desktopApp:run`. Set both to folders of a test server on a computer where you use zerohead: without them it opens your own.
- **Pack it:** `./gradlew :desktopApp:createDistributable` makes the program, and `:desktopApp:packageDistributionForCurrentOS` the installer of this system (`.msi`, `.dmg` or `.deb`). Neither is signed.
- **Is what was packed complete?** Start the packed program with `--check` and the two folders above. It uses a key, TLS and sound, draws its window and says "check passed". GitHub does this on all three systems.
- **Programs beside the app** (such as one for Windows Hello) go into `desktopApp/helpers/` before packing (its README). `DesktopHelpers.find` gives the path and `DesktopWindow.handle()` the native window.
- **Links:** `--open /tasks/<id>` opens a place in the app, also in one that runs already. On a Mac `zerohead-trial://tasks/<id>` does too.

## Try everything beside your own zerohead

On Windows 11, open Ubuntu in WSL with mirrored networking. From the top of this checkout, type
`scripts/trial.sh start`. The first time takes a few minutes. It gets the latest portable trial from
GitHub, starts sign-in on this computer and opens **zerohead trial**. Your everyday app can stay open.

**To try your own companies**, use `scripts/trial.sh start --copy` for the first start instead.
It reads the usual Linux folder and prints just the counts. Make room for several copies. Your work
stays on hold in the trial. The copy leaves out project folders and disconnects outside apps, message
services and AI tools. Agents and routines start paused. **Leave “Start here” alone while your usual
zerohead is working.** Starting work in both places can cost you twice.

Create a separate account, for example with `trial@example.com` and a new password. The six digits
appear in Ubuntu and on the page it gives you. No email goes out. Follow the steps to approve this
device, save your trial recovery code and add this computer. Windows draws the pictures of pages.

To see an agent work, open **Settings → Agent tools**, choose a tool you have in Linux and sign in
again for the trial. Runs use your subscription. Try a new bot in a fresh trial if your usual agents
are still working. The copy skips generated folders and links in the agents’ working folders.

- `scripts/trial.sh status` shows what is running and where to see your code.
- `scripts/trial.sh stop` closes the trial. `scripts/trial.sh start` opens it again with the same data.
- `scripts/trial.sh remove` asks before deleting the trial, including its account and both trial folders.

The first start needs Python 3.10+, Git, Node 24, pnpm and GitHub CLI signed in in Ubuntu. If you
already have the two downloads from **Desktop build → trial**, unpack both into one folder and add
`--from /path/to/folder` to the first start instead of using GitHub CLI. Keep `windows.zip` inside it
packed. The trial lives in `~/zerohead-trial` and its own folder under `%LOCALAPPDATA%` on Windows.

## Checks

| Do | Command |
|---|---|
| Tests: encryption vectors, requests, every screen | `./gradlew :shared:jvmTest` (pictures of the screens: set `ZEROHEAD_SCREENSHOTS=<folder>`) |
| Only the desktop app's | `./gradlew :shared:jvmTest --tests '*mobile.desktop.*'` |
| Update from 0.41.0 on clean GitHub runners | Run `desktop-build.yml` for all three systems. Give its run ID to `branch-tests.yml` as `bridge`. This also tests open and reopened tabs in Chromium. `bridge=tabs` runs those alone. |
| The same code against a real service and computer | `pnpm --dir connect interop:mobile`, from the repository's root. For the managed browser stage first run `pnpm --dir site install --frozen-lockfile` and `pnpm --dir site exec playwright install chromium` |
| Accounts from end to end: the apps' account code, `zerohead serve` with its commands, and the real service | `pnpm --dir connect interop:accounts`, or with the beginning of a step's name, such as `step07` |
| The whole way of a person, with the desktop app's own screens, a real background service and the last releases (Linux with `systemd --user`) | `pnpm --dir connect interop:accounts journey`, or one of them, such as `journey3` |
| A real service and computer to try an app on | `pnpm --dir connect interop:mobile --hold`, then build with `-Pzerohead.connectUrl=<the address it prints>` and run `adb reverse tcp:<port> tcp:<port>` |
| Does the iPhone code compile (works on Linux) | `./gradlew :shared:compileKotlinIosSimulatorArm64` |

The tests in `contract/` fail when a field, method, event, level or colour used here is not in `contract/` or `design/tokens.css` any more.

## Notifications (Android)

`androidApp/google-services.json` names the Firebase project for both app IDs. Git ignores it: get it from the Firebase console (Project settings, Your apps), and never commit it. Without it the app builds and has no notifications, so check that it is there before a release. GitHub builds with the repository secret `GOOGLE_SERVICES_JSON`. The key that may *send* is another file, a secret of the Connect service (`connect/README.md`). Never put it here.

Each computer seals with a secret of its own (`SavedPush.auths` in `data/Notifications.kt`), so the phone knows which one a message is from without the message, Connect or Google saying it. With several computers its name stands on the notification. A press opens that computer first (`Account.openSender`), and `shell/Opening.kt` covers what was open until the place is there.

`pnpm --dir connect interop:mobile --hold` uses a temporary account. Follow the computer's sign-in, then sign in on the phone with the printed details and use the approval command it prints. Notifications are off in this fixture. `pnpm --dir connect interop` checks encrypted delivery with a local Firebase stand-in.

## Release builds

- **Version:** `zerohead.version` and `zerohead.build` in `gradle.properties`, and the same two in `iosApp/Configuration/Config.xcconfig`. The build number goes up with every upload.
- **Android:** `./gradlew :androidApp:bundleRelease` signs with your upload key when `ZEROHEAD_ANDROID_KEYSTORE`, `ZEROHEAD_ANDROID_KEYSTORE_PASSWORD`, `ZEROHEAD_ANDROID_KEY_ALIAS` and `ZEROHEAD_ANDROID_KEY_PASSWORD` are set. Keep the key outside the repository. For Google Play, `gh workflow run mobile.yml --ref main -f bundle=true` builds `android-bundle-unsigned` with the Firebase project. Sign it with `jarsigner` and the key `zerohead` in `~/.zerohead-android/`. In Play App Signing choose that same key as the app signing key, or Google Play and the website's download cannot update each other.
- **The website's download** (`https://zerohead.app/download/android`): `.github/workflows/release-android.yml` builds, signs and publishes the app when `gradle.properties` changes on `main`. A published version is never replaced, so raise both numbers for a new one. Its key is in the GitHub environment `release` and, with its password, on the owner's computer in `~/.zerohead-android/`. Without that key no phone can be updated. The app does not update itself yet: people download the new one.
- **iPhone:** Product → Archive in Xcode.

The fonts are Bricolage Grotesque, Anton, Figtree and IBM Plex Mono under the SIL Open Font License (`design/fonts/LICENSES/`). The icons are Lucide (ISC).

# zerohead for phones (`mobile/`)

The Android and iPhone apps. One Kotlin Multiplatform code base with one set of Compose screens. They reach the computer the way the hosted web app does: through zerohead Connect, end-to-end encrypted ([`connect/PROTOCOL.md`](../connect/PROTOCOL.md)). Why it is built like this, and what is still to do: [`plan/53-mobile-apps.md`](../plan/53-mobile-apps.md).

| Folder | Contents |
|---|---|
| `shared/` | Everything the two apps share, which is nearly all of it |
| `androidApp/` | The Android app: one activity, the manifest, the icon |
| `iosApp/` | The Xcode project: one Swift file, the icon, the settings |

Inside `shared/src/commonMain`: `crypto/` and `connect/` (the encrypted channel and the service), `trust/` and `account/` (the list of devices and who may join it), `rpc/` (requests, events, reconnecting), and what the screens stand on. **Read [`FOUNDATION.md`](FOUNDATION.md) before you change or add a screen.** `androidMain` and `iosMain` hold only what each phone does in its own way: key and secret storage, settings, the bars.

## Try it on Android

You need Java 17 or newer and the Android SDK (Android Studio brings both). The build fetches the rest.

1. On the phone, turn on **Developer options → USB debugging**, and connect it.
2. Run `./gradlew :androidApp:installDebug` here. Or open this folder in Android Studio and press Run.
3. In the app, make an account or sign in. The first device begins the account's list of devices, and each other one is approved on it. For a computer whose zerohead is from before accounts were needed, choose **I have one**, then **I have a pairing code from an older zerohead**.

It needs Android 12 or newer, and zerohead 0.32 or newer on the computer. The debug app is called "zerohead debug" and can stand beside the released one.

## Try it on an iPhone

You need a Mac with Xcode 16.2 or newer and Java 17 or newer.

1. Write `DEVELOPMENT_TEAM = <your team ID>` into `iosApp/Configuration/Local.xcconfig`. Git ignores that file. The simulator does not need it.
2. Open `iosApp/iosApp.xcodeproj`, pick your iPhone and press Run. The first build takes several minutes.
3. Sign in as above.

It needs iOS 17 or newer.

## Checks

| Do | Command |
|---|---|
| Tests: encryption vectors, requests, every screen | `./gradlew :shared:jvmTest` (pictures of the screens: set `ZEROHEAD_SCREENSHOTS=<folder>`) |
| The same code against a real service and computer | `pnpm --dir connect interop:mobile`, from the repository's root. For the managed browser stage first run `pnpm --dir site install --frozen-lockfile` and `pnpm --dir site exec playwright install chromium` |
| A real service and computer to try an app on | `pnpm --dir connect interop:mobile --hold`, then build with `-Pzerohead.connectUrl=<the address it prints>` and run `adb reverse tcp:<port> tcp:<port>` |
| Does the iPhone code compile (works on Linux) | `./gradlew :shared:compileKotlinIosSimulatorArm64` |

The tests in `contract/` fail when a field, method, event, level or colour used here is not in `contract/` or `design/tokens.css` any more.

## Notifications (Android)

`androidApp/google-services.json` names the Firebase project for both app IDs. Git ignores it: get it from the Firebase console (Project settings, Your apps), and never commit it. Without it the app builds and has no notifications, so check that it is there before a release. GitHub builds with the repository secret `GOOGLE_SERVICES_JSON`. The key that may *send* is another file, a secret of the Connect service (`connect/README.md`). Never put it here.

An emulator needs a system image with Google Play. `pnpm --dir connect interop:mobile --hold` sends real ones when `ZEROHEAD_FCM_SERVICE_ACCOUNT_FILE` names a service account file. Without it, turning them on there says that it is not possible yet.

## Release builds

- **Version:** `zerohead.version` and `zerohead.build` in `gradle.properties`, and the same two in `iosApp/Configuration/Config.xcconfig`. The build number goes up with every upload.
- **Android:** `./gradlew :androidApp:bundleRelease` signs with your upload key when `ZEROHEAD_ANDROID_KEYSTORE`, `ZEROHEAD_ANDROID_KEYSTORE_PASSWORD`, `ZEROHEAD_ANDROID_KEY_ALIAS` and `ZEROHEAD_ANDROID_KEY_PASSWORD` are set. Keep the key outside the repository.
- **The website's download** (`https://zerohead.app/download/android`): `.github/workflows/release-android.yml` builds, signs and publishes the app when `gradle.properties` changes on `main`. A published version is never replaced, so raise both numbers for a new one. Its key is in the GitHub environment `release` and, with its password, on the owner's computer in `~/.zerohead-android/`. Without that key no phone can be updated. The app does not update itself yet: people download the new one.
- **iPhone:** Product → Archive in Xcode.

The fonts are Bricolage Grotesque, Anton, Figtree and IBM Plex Mono under the SIL Open Font License (`design/fonts/LICENSES/`). The icons are Lucide (ISC).

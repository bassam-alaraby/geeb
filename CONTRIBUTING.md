# Contributing to Geeb

Thanks for helping improve Geeb. Geeb is a free, offline Android wallet for looking up bank card details at checkout. All documentation, issues, and pull requests are in English.

Please read [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md), [GLOSSARY.md](GLOSSARY.md), [docs/adr/0001-offline-only.md](docs/adr/0001-offline-only.md), [docs/adr/0002-device-bound-access.md](docs/adr/0002-device-bound-access.md), and [docs/adr/0003-update-only-network-access.md](docs/adr/0003-update-only-network-access.md) before contributing.

## Prerequisites

- **JDK 17** (`JAVA_HOME` pointing to a JDK 17 installation)
- **Android SDK** with **platform 37** and **build-tools 36.0.0** installed, and `ANDROID_HOME` set to your SDK directory
- **Gradle wrapper**: use `./gradlew` from the repository root (no global Gradle install needed)
- A connected Android device or emulator only if you run instrumentation tests

## Fictitious card data only

Never put real card numbers, expiry dates, CVVs, cardholder names, or real wallet exports in code, test fixtures, screenshots, logs, issues, or pull requests. Use fictitious card data everywhere. A **Card** in examples should use a clearly made-up **Card label**, **Card back** values, and **Tag** names.

## Offline and privacy constraints

The wallet must work offline. Keep analytics, crash reporting, backends,
cloud sync, WebViews and store SDKs out of all builds. Keep backups and
device transfer disabled with `android:allowBackup="false"` and data extraction rules.

Builds without an updater omit internet and network-state permissions
([ADR-0001](docs/adr/0001-offline-only.md)). Builds with in-app updates
request `INTERNET` and `REQUEST_INSTALL_PACKAGES`, plus optional
`POST_NOTIFICATIONS` (requested on the first visit to **Updates**) and
`ACCESS_NETWORK_STATE` (along with WorkManager's `WAKE_LOCK`,
`RECEIVE_BOOT_COMPLETED`, and `FOREGROUND_SERVICE` declarations) for
roughly daily checks (default on) and opt-in unmetered Wi-Fi downloads
(default off). Network use remains limited to public HTTPS GitHub Releases
checks and verified APK downloads without credentials, wallet data, or
identifiers ([ADR-0003](docs/adr/0003-update-only-network-access.md)).

The optional **Support link** opens the device browser from an explicit user action; it does not give Geeb network access. Supporting Geeb unlocks no features.

## Support / funding

Support via [https://paypal.me/BsamAlAraby](https://paypal.me/BsamAlAraby) is completely optional and unlocks no features; Geeb stays free and offline for everyone.

## Build, test, and verification

GitHub Actions uses path-filtered workflows so unrelated changes skip unnecessary checks. **Android checks** runs unit tests, lint, the debug build, and the APK privacy verifier on pull requests and pushes to `main` that touch Android, Gradle, or APK-verification files. **Landing page check** runs the site checker on pull requests that touch `site/` or `scripts/check-site.py`; on pushes to `main`, **Deploy Pages** runs the same check before deploying. Open a check in GitHub to see which step failed and read its output.

Successful Android builds on `main` save Gradle dependencies and cacheable task outputs. Pull requests can restore that cache.

Run from the repository root:

```bash
# Unit tests
./gradlew testDebugUnitTest

# Lint
./gradlew lintDebug

# Debug APK
./gradlew assembleDebug

# Offline/privacy verification of the debug APK
./scripts/verify-apk.sh app/build/outputs/apk/debug/app-debug.apk
```

Instrumentation tests require a connected device or emulator:

```bash
./gradlew connectedDebugAndroidTest
```

For a signed release build, see [docs/RELEASE.md](docs/RELEASE.md) (requires your own signing credentials kept outside git):

```bash
./gradlew assembleRelease
./scripts/verify-apk.sh app/build/outputs/apk/release/app-release.apk
```

`scripts/verify-apk.sh` fails the build check if permissions fall outside the ADR-0002/ADR-0003 allowlist (including `ACCESS_WIFI_STATE` or Play Services), if `FileProvider` is exported, if backups or device-transfer exclusions are missing or weakened, or if forbidden analytics/networking SDK components appear in the APK. Never weaken this script to make a change pass.

Run `python3 -m unittest scripts/test_release_metadata.py scripts/test_publish_release.py scripts/test_verify_apk.py` after editing release or APK-verification scripts.

Run `python3 scripts/check-site.py` after editing the static landing page in `site/`. The check uses Python’s standard library and verifies local files and anchors, the expected outbound links, and local-only assets. For GitHub Pages, upload `site/` as the Pages artifact.

## Language and domain terms

Write interface text, documentation and code comments in English. Use the terms in [GLOSSARY.md](GLOSSARY.md) consistently.

## Pull-request process

1. Create a focused branch from `main` for one change.
2. Keep the change small and consistent with the existing Kotlin/Jetpack Compose structure and conventions.
3. Do not add secrets, real keystores, passwords, signing files, or real card data.
4. Run `./gradlew testDebugUnitTest`, `./gradlew lintDebug`, `./gradlew assembleDebug`, and `./scripts/verify-apk.sh app/build/outputs/apk/debug/app-debug.apk`.
5. Fill in [.github/pull_request_template.md](.github/pull_request_template.md), describing what changed and why, and confirm the privacy checks.
6. Update documentation when behaviour or commands change, then open a pull request for review.

Questions and proposals belong in issues (bug report or feature request forms); Discussions are disabled.

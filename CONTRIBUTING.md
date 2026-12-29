# Contributing to Geeb

Thanks for helping improve Geeb. Geeb is a free, offline Android wallet for looking up bank card details at checkout. All documentation, issues, and pull requests are in English.

Please read [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md), [GLOSSARY.md](GLOSSARY.md), and [docs/adr/0001-offline-only.md](docs/adr/0001-offline-only.md) before contributing.

## Prerequisites

- **JDK 17** (`JAVA_HOME` pointing to a JDK 17 installation)
- **Android SDK** with **platform 37** and **build-tools 36.0.0** installed, and `ANDROID_HOME` set to your SDK directory
- **Gradle wrapper**: use `./gradlew` from the repository root (no global Gradle install needed)
- A connected Android device or emulator only if you run instrumentation tests

## Fictitious card data only

Never put real card numbers, expiry dates, CVVs, cardholder names, or real wallet exports in code, test fixtures, screenshots, logs, issues, or pull requests. Use fictitious card data everywhere. A **Card** in examples should use a clearly made-up **Card label**, **Card back** values, and **Tag** names.

## Offline and privacy constraints

Geeb must stay offline ([ADR-0001](docs/adr/0001-offline-only.md)):

- No `android.permission.INTERNET` permission (and no network-state or store permissions)
- No analytics, crash reporting, backend, or cloud sync
- No `WebView` or networking libraries
- `android:allowBackup="false"`, `android:dataExtractionRules`, and no backup of card data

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

`scripts/verify-apk.sh` fails the build check if forbidden permissions, backup enabled, or online/analytics SDK components appear in the APK. Never weaken this script to make a change pass.

Run `python3 scripts/check-site.py` after editing the static landing page in `site/`. The check uses Python’s standard library and verifies local files and anchors, the expected outbound links, and local-only assets. For GitHub Pages, upload `site/` as the Pages artifact.

## Language and domain terms

Write documentation and code comments in English. Use the terms in [GLOSSARY.md](GLOSSARY.md) consistently: **Card**, **Card label**, **Card front**, **Card back**, **Card network**, **Card type**, **Tag**, **Cardholder name**, **CVV**, **Return window**, and **Support link**.

## Pull-request process

1. Create a focused branch from `main` for one change.
2. Keep the change small and consistent with the existing Kotlin/Jetpack Compose structure and conventions.
3. Do not add secrets, real keystores, passwords, signing files, or real card data.
4. Run `./gradlew testDebugUnitTest`, `./gradlew lintDebug`, `./gradlew assembleDebug`, and `./scripts/verify-apk.sh app/build/outputs/apk/debug/app-debug.apk`.
5. Fill in [.github/pull_request_template.md](.github/pull_request_template.md), describing what changed and why, and confirm the privacy checks.
6. Update documentation when behaviour or commands change, then open a pull request for review.

Questions and proposals belong in issues (bug report or feature request forms); Discussions are disabled.

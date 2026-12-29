# Geeb

Geeb is a free, open-source, offline Android wallet for looking up bank
card details at checkout. Browse a stack of card fronts, tap **Flip Card**,
authenticate with biometrics or your device credential, and read or copy the
card back — all locally, with no account and no network.

- **Landing page:** <https://bassam-alaraby.github.io/geeb/>
- **Download:** [latest signed `geeb.apk`](https://github.com/bassam-alaraby/geeb/releases/latest/download/geeb.apk)
- **License:** [GPL-3.0](LICENSE)

## Features

- Card stack: center a card to inspect its front, respecting your
  Card Visibility settings, with no authentication needed to browse.
- Authenticated reveal: flip a card only after strong biometric or device
  credential authentication; the full number, expiry, CVV, and cardholder
  name appear together on the back. Copy individual values (marked
  sensitive, with a cleanup attempt after 30 seconds).
- Tags: create, reuse, rename, and delete tags; filter the stack by tag.
- Reordering: long-press and drag cards into your preferred order.
- Themes: System, Light, and Dark, preserved across launches.
- Card Visibility: authenticated settings controlling which front elements
  (Card Label, Cardholder Name, Network Logo, Chip, Tags) are shown.
- Local encryption: payment details are encrypted on-device (AES-256-GCM,
  Android Keystore); the front display data stays separate so browsing
  never needs decryption.

## Offline and privacy

Geeb is offline by design ([ADR-0001](docs/adr/0001-offline-only.md),
[ADR-0002](docs/adr/0002-device-bound-access.md)):

- No `INTERNET` permission, backend, analytics, crash reporting, WebView,
  or cloud sync.
- Backups and device transfers are disabled (`allowBackup="false"`), so
  uninstalling Geeb, replacing your phone, or losing the payment protection
  key means re-entering your cards.
- Screenshots are blocked and sensitive content is concealed in Recents
  where supported.
- The optional **Support link** opens your device browser from an explicit
  user action; it does not give Geeb network access.

Please use fictitious card data only in examples, tests, screenshots,
issues, and pull requests.

## Install and update

1. Download the signed [`geeb.apk`](https://github.com/bassam-alaraby/geeb/releases/latest/download/geeb.apk)
   from the latest GitHub Release and install it on your phone.
2. Updates install over the existing app with the same signing key;
   your cards, order, tags, visibility settings, and theme are preserved.
   See [Release and installation](docs/RELEASE.md) for verification steps,
   the signed-release workflow, and the switching-from-a-debug-build warning.

## Support Geeb

Supporting Geeb is completely optional and unlocks no features; Geeb stays
free and offline for everyone. If you find it useful, you can
[support the maintainer on PayPal](https://paypal.me/BsamAlAraby) — the same
optional Support link used in the app's Settings and via the repository's
Sponsor button.

## Build and test

Prerequisites: JDK 17, Android SDK platform 37 with build-tools 36.0.0,
and `ANDROID_HOME` set. Run from the repository root:

```bash
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
./scripts/verify-apk.sh app/build/outputs/apk/debug/app-debug.apk
```

`scripts/verify-apk.sh` checks the APK has no network/analytics
permissions or SDKs and that backups are disabled. See
[CONTRIBUTING.md](CONTRIBUTING.md) for the full contributor guide and
[docs/RELEASE.md](docs/RELEASE.md) for signed release builds.

## Project guide

- [Release and installation](docs/RELEASE.md) — GitHub Releases flow,
  signed `geeb.apk`, verification, and same-key updates.
- [Verification summary](docs/VERIFICATION.md) — checks performed for
  v0.1.0 and the manual hardware checks that remain.
- [MVP specification](docs/MVP.md) — wallet behaviour and acceptance checks.
- [Glossary](GLOSSARY.md) — the terms used throughout Geeb.
- [Offline operation](docs/adr/0001-offline-only.md) and
  [device authentication and recovery](docs/adr/0002-device-bound-access.md).
- [Contributing](CONTRIBUTING.md), [Code of Conduct](CODE_OF_CONDUCT.md),
  and [Security Policy](SECURITY.md) — report vulnerabilities privately as
  described there, never with real card data.

## License

Geeb is free software released under the GNU General Public License
version 3 — see [LICENSE](LICENSE) (`Copyright (C) 2026 Bassam Tarek Al Araby`).

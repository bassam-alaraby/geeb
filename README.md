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
- Authenticate with strong biometrics or your device credential to see the
  full card number and expiry date. The card back also shows the CVV and
  cardholder name when saved. Individual copied values are marked sensitive,
  with a cleanup attempt after 30 seconds.
- Tags: create, reuse, rename, and delete tags; filter the stack by tag.
- Reordering: long-press and drag cards into your preferred order.
- Themes: System, Light, and Dark, preserved across launches.
- Card Visibility: authenticated settings controlling which front elements
  (Card Label, Cardholder Name, Network Logo, Chip, Tags) are shown.
- Local encryption: payment details are encrypted on-device (AES-256-GCM,
  Android Keystore); the front display data stays separate so browsing
  never needs decryption.

## Offline and privacy

The wallet works offline. The published v0.1.0 APK follows
[ADR-0001](docs/adr/0001-offline-only.md) and
[ADR-0002](docs/adr/0002-device-bound-access.md). Builds with in-app updates
follow [ADR-0003](docs/adr/0003-update-only-network-access.md):

- The `INTERNET` permission is used only for HTTPS checks and APK downloads
  from public GitHub Releases (`api.github.com` and `github.com` release
  assets), with no credentials, wallet data, or user/device/installation
  identifiers. `ACCESS_NETWORK_STATE` (plus WorkManager's `WAKE_LOCK`,
  `RECEIVE_BOOT_COMPLETED`, and `FOREGROUND_SERVICE` declarations) supports
  roughly daily background checks and unmetered Wi-Fi auto-downloads that
  stop on Wi-Fi loss. Automatic checks default on and can be turned off;
  Wi-Fi auto-downloads default off. `POST_NOTIFICATIONS` is optional and
  requested only on the first visit to **Updates**.
  `REQUEST_INSTALL_PACKAGES` is used only when the owner taps **Install update**
  to confirm a verified APK in Android's installer.
- No backend, analytics, crash reporting, WebView, or cloud sync.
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

1. On Android 8.0 or later, download and open the signed APK from the latest
   GitHub Release. [Download `geeb.apk`](https://github.com/bassam-alaraby/geeb/releases/latest/download/geeb.apk)
2. Install updates over your existing Geeb installation to keep your cards
   and settings. Updates require the same signing key. See the
   [installation and verification steps](docs/RELEASE.md#install).

## Support Geeb

Supporting Geeb is completely optional and unlocks no features; Geeb stays
free and offline for everyone. If you find it useful, you can
[support the maintainer on PayPal](https://paypal.me/BsamAlAraby) — the same
optional Support link used in the app's Settings and via the repository's
Sponsor button.

## Build and test

Install JDK 17, Android SDK platform 37 with Build Tools 36.0.0, and Python 3.
Set `ANDROID_HOME` to the SDK directory and run these commands from the
repository root.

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
- [Release checklist](docs/RELEASE.md#release-checklist) — device, privacy
  and upgrade checks.
- [v1.0.0 scope](https://github.com/bassam-alaraby/geeb/issues/25) — in-app
  updates, settings and card interactions.
- [Glossary](GLOSSARY.md) — the terms used throughout Geeb.
- [Offline operation](docs/adr/0001-offline-only.md) and
  [device authentication and recovery](docs/adr/0002-device-bound-access.md).
- [Contributing](CONTRIBUTING.md), [Code of Conduct](CODE_OF_CONDUCT.md),
  and [Security Policy](SECURITY.md) — report vulnerabilities privately as
  described there, never with real card data.

## License

Geeb is free software released under the GNU General Public License
version 3 — see [LICENSE](LICENSE) (`Copyright (C) 2026 Bassam Tarek Al Araby`).

# Release and installation

## Install

On Android 8.0 or later, [download the signed APK](https://github.com/bassam-alaraby/geeb/releases/latest/download/geeb.apk)
and open it. If prompted, allow installation from that browser or file manager.
You can also run `adb install -r geeb.apk` from a connected computer.

## Same-key updates

If you use v0.1.0 or Geeb v1.0.0 closes on launch, install the signed
v1.0.1 APK (`versionCode = 3`) or later **over the existing app** to preserve
cards and settings. You can then use Settings → Updates for future releases.
**Uninstalling erases the wallet.** Backups and device transfer are disabled.

### Trying Geeb Debug

Current debug builds install as **Geeb Debug** (`dev.geeb.wallet.debug`)
alongside **Geeb** (`dev.geeb.wallet`). The debug wallet starts empty and
uses separate storage. Use fictitious cards only. If Android asks to replace
or uninstall the regular Geeb app, cancel. Older debug APKs shared the
release application ID.

To test an in-place upgrade, use two builds with the same application ID
and signing key on a dedicated test device. A public APK cannot update
Geeb Debug.

To check a download, compare the signing certificate SHA-256 digest with a
trusted previous release. Use Android SDK Build Tools with `ANDROID_HOME` set.

```bash
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs geeb.apk
```

## Public releases on GitHub

Keep `dev.geeb.wallet` and the original signing key. Increase `versionCode`
and set `versionName` in `app/build.gradle.kts` before tagging.
Pushing a `v*` tag publishes a release. The **Release APK** workflow can
also run from `main` against an existing tag. Both paths build the tagged commit, run unit tests and lint, sign the
optimized APK, verify it, generate matching `geeb-update.json` metadata
with `scripts/generate-release-metadata.py`, verify the pair, and publish
both assets together via `scripts/publish-release.sh`. New releases are
created as drafts until both assets are verified. Rerunning a failed draft
re-uploads both verified assets and publishes only after verification.
Rerunning an already-published tag fails safely without modifying the
release so a mismatched APK/metadata pair is never exposed.

Before tagging, update `updates_installed_notes` in `app/src/main/res/values/strings.xml`
for readers who have already installed the release. Add a shorter summary to
`docs/releases/<tag>.txt` for the update preview. A nonempty summary entered
when running the workflow manually overrides the preview.

Keep `GEEB_KEYSTORE_BASE64` and `GEEB_STORE_PASSWORD` in the protected
`release` environment, restricted to `main` and `v*` tags. The workflow
decodes the keystore temporarily and uses the `geeb-release` alias with
the store password.

## Release signing (local maintainer builds)

Keep your keystore and passwords outside the repository (for example in
`~/.config/geeb/`). `.gitignore` excludes `keystore.properties`, `*.jks`,
`*.keystore`, `*.p12`, `*.pfx`, `*.apk`, and `*.aab`.

Use the existing Geeb release keystore when building an official release.

### Create a keystore for an independent build

```bash
mkdir -p ~/.config/geeb
chmod 700 ~/.config/geeb

keytool -genkeypair \
  -v \
  -storetype PKCS12 \
  -keystore ~/.config/geeb/geeb-release.jks \
  -alias geeb-release \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000

chmod 600 ~/.config/geeb/geeb-release.jks
```

Back up the keystore file, its alias, and its password in your password
manager. Losing the signing key prevents future same-key updates (Android
requires uninstalling and re-entering cards if the signing key changes).

### Provide signing credentials at build time

Prefer environment variables to keep passwords out of the project directory.

```bash
export GEEB_STORE_FILE="$HOME/.config/geeb/geeb-release.jks"
export GEEB_KEY_ALIAS="geeb-release"
read -rs GEEB_STORE_PASSWORD && export GEEB_STORE_PASSWORD
```

`GEEB_KEY_PASSWORD` is optional and defaults to `GEEB_STORE_PASSWORD`
(standard for PKCS12 keystores).

Alternatively, use the ignored `keystore.properties` file in the repository root
with permissions set to `600`.

```properties
storeFile=/home/<you>/.config/geeb/geeb-release.jks
storePassword=<password from your password manager>
keyAlias=geeb-release
keyPassword=<password from your password manager>
```

Leading `~/` in `storeFile` is expanded automatically. If any signing
input is supplied while required fields are missing or the keystore file
does not exist, Gradle fails instead of silently producing an unsigned APK.

## Build and verify the release APK

```bash
./gradlew assembleRelease
./scripts/verify-apk.sh app/build/outputs/apk/release/app-release.apk
python3 scripts/generate-release-metadata.py generate \
  --apk app/build/outputs/apk/release/app-release.apk \
  --tag "v<versionName>" \
  --output app/build/outputs/apk/release/geeb-update.json \
  --require-signature
python3 scripts/generate-release-metadata.py verify \
  --apk app/build/outputs/apk/release/app-release.apk \
  --metadata app/build/outputs/apk/release/geeb-update.json \
  --tag "v<versionName>" \
  --require-signature
APKSIGNER="$(find "${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools" -maxdepth 2 -name apksigner -type f | sort -V | tail -n 1)"
"$APKSIGNER" verify --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

Without credentials, Gradle produces an unsigned APK. Never distribute an
unsigned or test-signed APK; only distribute a build signed with the original
Geeb release keystore after verification passes.

## Release checklist

Run these checks on each candidate using fictitious cards. Record results
and any untested cases in the release issue and verification record (see
[VERIFICATION-v1.0.0.md](VERIFICATION-v1.0.0.md)). Use a disposable profile or
device for destructive checks.

- [ ] Run [unit tests, lint and device tests](../CONTRIBUTING.md#build-test-and-verification).
  Verify the signed APK above and cold-launch it on an older supported
  Android version and a current one.
- [ ] In airplane mode, add, edit and reorder cards. Check suggested and manual
  networks, Meeza without CVV, expiry after the printed month, colors,
  tag creation, filtering, rename and deletion, and System, Light and Dark
  themes after restart.
- [ ] Inspect the first, middle and last cards, including after scrolling.
  Interrupt a lift or flip. Check smooth return to the same slot, immediate
  concealment on close and no exposure on cancelled authentication.
  Check visibility on stacked and centered fronts after applying and cancelling.
- [ ] Check biometrics, device credential fallback and cancellation. Verify
  the same-card return window just below and at 30 seconds, 60-second idle
  lock (including 50 seconds idle plus 11 away), screen-off, switching cards
  and process restart. Leaving the editor must discard unsaved edits.
  Verify deletion needs fresh authentication and cancellation preserves the card.
- [ ] Check screenshot blocking, Recents, logs, copy feedback, sensitive
  clipboard previews and the 30-second cleanup attempt. Replacement text
  must survive. Inspect encrypted storage and backup exclusions.
- [ ] Upgrade between two different version codes signed with the same key.
  Verify cards, order, tags, visibility and theme after restart.
  For [in-app updates](https://github.com/bassam-alaraby/geeb/issues/25),
  test matching release metadata, interrupted downloads, rejection of invalid
  APKs, permission denial, installer cancellation and retry on both Android versions.
- [ ] On a disposable device or profile, confirm key loss, uninstall and
  reinstall cannot recover protected data or restore a wallet from backup.

## Offline, privacy, and recovery limitations

Wallet use stays offline. The [original offline policy](adr/0001-offline-only.md)
applies to v0.1.0. [ADR-0003](adr/0003-update-only-network-access.md) permits
network access only for update checks and downloads in builds with an updater.
[Device-bound access](adr/0002-device-bound-access.md) means losing the key
or removing the secure screen lock can permanently prevent access.

Anyone holding the unlocked phone can read visible card front fields and may
resume a revealed card during its return window. Clipboard cleanup is best
effort. Another app may read the value first and Android may restrict cleanup
in the background.

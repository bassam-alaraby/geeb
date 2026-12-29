# Release and Installation

Geeb is published as a free, open-source Android app. Releases are signed
APKs attached to [GitHub Releases](https://github.com/bassam-alaraby/geeb/releases);
the asset to download and install is always named `geeb.apk`. The latest
release can be fetched directly at:

<https://github.com/bassam-alaraby/geeb/releases/latest/download/geeb.apk>

## Release identity

| Field | Value |
| --- | --- |
| Application ID | `dev.geeb.wallet` |
| App name | `Geeb` (English) |
| Version | `0.1.0` (`versionCode = 1`) |
| SDK levels | `minSdk = 26`, `targetSdk = 37`, `compileSdk = 37` |
| Optimization | R8 minification and resource shrinking enabled |
| Release asset | `geeb.apk` (signed) |

## Public releases on GitHub

A maintainer publishes a release by pushing a version tag such as `v0.1.0`
(or by manually dispatching the signed release workflow for a chosen tag,
for example to retry a failed run). The workflow:

1. Runs the unit tests and lint.
2. Builds the signed R8 release APK using signing credentials supplied
   from GitHub Actions secrets (below).
3. Runs `scripts/verify-apk.sh` and `apksigner verify` on the APK.
4. Copies the verified APK to `geeb.apk`, uploads it as a workflow
   artifact, and creates or updates the GitHub Release for the tag with
   that asset attached. Re-running the workflow replaces the asset.

Signing inputs come only from repository Actions secrets — never from git,
and never printed in logs:

- `GEEB_KEYSTORE_BASE64` — the release keystore, base64-encoded; the
  workflow decodes it to a temporary file and removes it afterwards.
- `GEEB_STORE_PASSWORD` — the keystore store password. The key alias is
  fixed as `geeb-release`, and the key password falls back to the store
  password (standard for PKCS12 keystores).

## Install

Download the signed `geeb.apk` from the
[latest release](https://github.com/bassam-alaraby/geeb/releases/latest/download/geeb.apk)
and install it through the system package installer, or with:

```bash
adb install -r geeb.apk
```

> **Switching from a debug build:** A debug-signed `dev.geeb.wallet` build
> and a release-signed `dev.geeb.wallet` build have different signatures.
> Android will reject an in-place update (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`).
> Uninstall the debug build first only when you are ready to lose its
> local data, because backups are disabled by design.

## Release signing (local maintainer builds)

Release signing is optional in `app/build.gradle.kts` so unconfigured
builds never require committed secrets.

Keep your keystore and passwords outside the repository (for example in
`~/.config/geeb/`). `.gitignore` excludes `keystore.properties`, `*.jks`,
`*.keystore`, `*.p12`, `*.pfx`, `*.apk`, and `*.aab`.

### Create a release keystore (one time)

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

Option A — **Environment variables** (preferred; leaves no plaintext
password in the repo directory):

```bash
export GEEB_STORE_FILE="$HOME/.config/geeb/geeb-release.jks"
export GEEB_KEY_ALIAS="geeb-release"
read -rs GEEB_STORE_PASSWORD && export GEEB_STORE_PASSWORD
```

`GEEB_KEY_PASSWORD` is optional and defaults to `GEEB_STORE_PASSWORD`
(standard for PKCS12 keystores).

Option B — **Gitignored `keystore.properties`** in the repo root
(`chmod 600 keystore.properties`):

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
APKSIGNER="$(find "${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools" -maxdepth 2 -name apksigner -type f | sort -V | tail -n 1)"
"$APKSIGNER" verify --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

Expected signed output artifact: `app/build/outputs/apk/release/app-release.apk`.

If no signing credentials are configured, Gradle emits
`app/build/outputs/apk/release/app-release-unsigned.apk`, which
`apksigner` and `adb install` will reject.

`scripts/verify-apk.sh` checks that:

- `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, and
  store/GMS permissions are absent.
- `android:allowBackup="false"` is explicitly set and
  `android:dataExtractionRules` is configured.
- No online or analytics SDKs appear in the merged manifest or compiled
  DEX files.

## Same-key updates

1. Keep using the exact same release signing keystore and key alias —
   for GitHub Releases this is the keystore behind the
   `GEEB_KEYSTORE_BASE64` secret; never replace it with a new key.
2. Increment `versionCode` (and update `versionName` as appropriate) in
   `app/build.gradle.kts`.
3. Publish by pushing the new version tag (or manually dispatching the
   release workflow for that tag), or build and verify locally:

   ```bash
   ./gradlew assembleRelease
   ./scripts/verify-apk.sh app/build/outputs/apk/release/app-release.apk
   APKSIGNER="$(find "${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools" -maxdepth 2 -name apksigner -type f | sort -V | tail -n 1)"
   "$APKSIGNER" verify --print-certs \
     app/build/outputs/apk/release/app-release.apk
   ```

4. Confirm the signing certificate SHA-256 digest matches the previous
   release.
5. Install over the existing app **without uninstalling**:

   ```bash
   adb install -r geeb.apk
   ```

Saved cards, card order, tags, visibility settings, and theme preference
remain intact across same-key updates.

## Offline, privacy, and recovery limitations

- Geeb has no internet permission, backend, analytics, or cloud sync
  ([ADR-0001](adr/0001-offline-only.md)). The optional Support link opens
  the device browser from an explicit user action and gives Geeb no
  network access.
- Payment details are encrypted locally with AES-256-GCM and protected by
  an Android Keystore payment protection key that requires strong
  biometric or device credential authentication
  ([ADR-0002](adr/0002-device-bound-access.md)).
- Backups and device transfers are excluded (`allowBackup="false"`,
  `backup_rules.xml`, and `data_extraction_rules.xml`). Uninstalling Geeb,
  replacing the phone, or losing the payment protection key requires
  re-entering cards.
- Removing the secure screen lock can permanently invalidate the payment
  protection key.
- Visible card front fields are readable by anyone holding the unlocked
  phone. During the 30-second return window, someone holding the unlocked
  phone may resume the active card.
- Copying a payment value places it on the system clipboard marked
  sensitive with an independent 30-second cleanup attempt. Another app or
  keyboard may read it before cleanup, and Android may restrict
  background cleanup.
- Use fictitious card data only for testing, demos, and verification.

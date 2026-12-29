# Release and Installation

Geeb's public Android releases use a signed APK named `geeb.apk`. Once the
first release is published, you can download the APK from
[GitHub Releases](https://github.com/bassam-alaraby/geeb/releases).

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

A maintainer can publish by pushing a `v*` tag such as `v0.1.0` or by
running **Release APK** from `main` and entering an existing `v*` tag.
Both triggers build the commit at the selected tag. Increase
`versionCode` in `app/build.gradle.kts` before tagging a new version, and
use the same release signing key for every update. The workflow runs these
steps.

1. Runs the unit tests and lint.
2. Builds the signed R8 release APK using signing credentials supplied
   from GitHub Actions secrets (below).
3. Runs `scripts/verify-apk.sh` and `apksigner verify` on the APK.
4. Copies the verified APK to `geeb.apk`, uploads it as a workflow
   artifact, and creates or updates the GitHub Release for the tag with
   that asset attached. Re-running the workflow replaces the asset.

Signing inputs are GitHub Actions secrets in the protected `release`
environment. The environment allows deployments from the `main` branch
and `v*` tags. Keep both secrets scoped to that environment.

- `GEEB_KEYSTORE_BASE64` — the release keystore, base64-encoded; the
  workflow decodes it to a temporary file and removes it afterwards.
- `GEEB_STORE_PASSWORD` — the keystore store password. The key alias is
  fixed as `geeb-release`, and the key password falls back to the store
  password (standard for PKCS12 keystores).

## Install

On Android 8.0 or later, download the signed APK and open it. If Android
prompts you, allow the browser or file manager you used to open the APK to
install apps from that source.
[Download the latest `geeb.apk`](https://github.com/bassam-alaraby/geeb/releases/latest/download/geeb.apk)

To verify a downloaded APK on a computer with Android SDK Build Tools
36.0.0 installed, set `ANDROID_HOME` and run this command in the download
directory. [Android's `apksigner` reference](https://developer.android.com/tools/apksigner)

```bash
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs geeb.apk
```

You can also install the downloaded APK from that directory with `adb`
from Android SDK Platform Tools and a connected device.

```bash
adb install -r geeb.apk
```

> **Switching from a debug build:** A debug-signed `dev.geeb.wallet` build
> and a release-signed `dev.geeb.wallet` build have different signatures.
> Android will reject an in-place update (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`).
> Uninstall the debug build first only when you are ready to lose its
> local data, because backups are disabled by design.

## Same-key updates

Download the new `geeb.apk` and install it over your existing Geeb
installation to keep your cards, order, tags, visibility settings, and
theme. Android checks that the APK has the same signing key. If you verify
the signature manually, compare the signing certificate SHA-256 digest
with the digest of a previous Geeb APK you trust.

## Release signing (local maintainer builds)

Release signing is optional in `app/build.gradle.kts` so unconfigured
builds never require committed secrets.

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

To install a local build, use the same APK you just verified. For an
in-place update, confirm its signing certificate matches your installed
build's signing certificate before running this command.

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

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

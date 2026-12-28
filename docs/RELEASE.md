# Private Release & Installation

Geeb is distributed as a privately installed, offline Android APK — never published to an app store.

## Release identity

| Field | Value |
| --- | --- |
| Application ID | `dev.geeb.wallet` |
| App name | `Geeb` (English) |
| Version | `0.1.0` (`versionCode = 1`) |
| SDK levels | `minSdk = 26`, `targetSdk = 37`, `compileSdk = 37` |
| Optimization | R8 minification and resource shrinking enabled |

## Release signing

Release signing is optional in `app/build.gradle.kts` so unconfigured builds never require committed secrets.

Keep your keystore and passwords outside the repository (for example in `~/.config/geeb/`). `.gitignore` excludes `keystore.properties`, `*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `*.apk`, and `*.aab`.

### Create a private release keystore (one time)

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

Back up `~/.config/geeb/geeb-release.jks`, its alias, and its password in your password manager. Losing the signing key prevents future same-key updates (Android requires uninstalling and re-entering cards if the signing key changes).

### Provide signing credentials at build time

Option A — **Environment variables** (preferred; leaves no plaintext password in the repo directory):

```bash
export GEEB_STORE_FILE="$HOME/.config/geeb/geeb-release.jks"
export GEEB_KEY_ALIAS="geeb-release"
read -rs GEEB_STORE_PASSWORD && export GEEB_STORE_PASSWORD
```

`GEEB_KEY_PASSWORD` is optional and defaults to `GEEB_STORE_PASSWORD` (standard for PKCS12 keystores).

Option B — **Gitignored `keystore.properties`** in the repo root (`chmod 600 keystore.properties`):

```properties
storeFile=/home/<you>/.config/geeb/geeb-release.jks
storePassword=<your-password>
keyAlias=geeb-release
keyPassword=<your-password>
```

Leading `~/` in `storeFile` is expanded automatically. If any signing input is supplied while required fields are missing or the keystore file does not exist, Gradle fails instead of silently producing an unsigned APK.

## Build and verify the release APK

```bash
./gradlew assembleRelease
./scripts/verify-apk.sh app/build/outputs/apk/release/app-release.apk
APKSIGNER="$(find "${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools" -maxdepth 2 -name apksigner -type f | sort -V | tail -n 1)"
"$APKSIGNER" verify --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

Expected signed output artifact: `app/build/outputs/apk/release/app-release.apk`.

If no signing credentials are configured, Gradle emits `app/build/outputs/apk/release/app-release-unsigned.apk`, which `apksigner` and `adb install` will reject.

`scripts/verify-apk.sh` checks that:
- `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, and store/GMS permissions are absent.
- `android:allowBackup="false"` is explicitly set and `android:dataExtractionRules` is configured.
- No online or analytics SDKs appear in the merged manifest or compiled DEX files.

## Private installation

Transfer the APK privately (USB cable / `adb`, or encrypted local transfer) and install it:

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

Or copy the APK to the phone and install it through the system package installer.

> **Switching from a debug build:** A debug-signed `dev.geeb.wallet` build and a release-signed `dev.geeb.wallet` build have different signatures. Android will reject an in-place update (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Uninstall the debug build first only when you are ready to lose its local data, because backups are disabled by design.

## Same-key updates

1. Keep using the exact same release signing keystore and key alias.
2. Increment `versionCode` (and update `versionName` as appropriate) in `app/build.gradle.kts`.
3. Rebuild and verify the signed release APK:
   ```bash
   ./gradlew assembleRelease
   ./scripts/verify-apk.sh app/build/outputs/apk/release/app-release.apk
   APKSIGNER="$(find "${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools" -maxdepth 2 -name apksigner -type f | sort -V | tail -n 1)"
   "$APKSIGNER" verify --print-certs \
     app/build/outputs/apk/release/app-release.apk
   ```
4. Confirm the signing certificate SHA-256 digest matches the previous release.
5. Install over the existing app **without uninstalling**:
   ```bash
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```

Saved cards, card order, tags, visibility settings, and theme preference remain intact across same-key updates.

## Offline, privacy, and recovery limitations

- Geeb has no internet permission, backend, analytics, or cloud sync ([ADR-0001](adr/0001-offline-only.md)).
- Payment details are encrypted locally with AES-256-GCM and protected by an Android Keystore payment protection key that requires strong biometric or device credential authentication ([ADR-0002](adr/0002-device-bound-access.md)).
- Backups and device transfers are excluded (`allowBackup="false"`, `backup_rules.xml`, and `data_extraction_rules.xml`). Uninstalling Geeb, replacing the phone, or losing the payment protection key requires re-entering cards.
- Removing the secure screen lock can permanently invalidate the payment protection key.
- Visible card front fields are readable by anyone holding the unlocked phone. During the 30-second return window, someone holding the unlocked phone may resume the active card.
- Copying a payment value places it on the system clipboard marked sensitive with an independent 30-second cleanup attempt. Another app or keyboard may read it before cleanup, and Android may restrict background cleanup.
- Use fictitious card data only for testing, demos, and verification.

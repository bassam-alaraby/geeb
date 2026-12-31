# Geeb v1.0.0 Verification Record

This record captures the host-only pre-release verification performed for Geeb
`v1.0.0` (issue #31, parent spec #25). It contains no real card data, device
identifiers, or signing secrets. Preparing this record does **not** authorize
publishing a tag, GitHub Release, or public APK.

## Candidate identity

- **Base integration commit:** `539b094` (`integration/geeb-v1.0.0`, includes #26–#30)
- **Production package:** `dev.geeb.wallet` (`Geeb`), `versionName = "1.0.0"`, `versionCode = 2`
- **Minimum / target SDK:** `minSdk = 26` (Android 8.0), `targetSdk = 37`, `compileSdk = 37`
- **Debug split preserved:** `dev.geeb.wallet.debug` (`Geeb Debug`), `versionName = "1.0.0-debug"`, `versionCode = 2`
- **Date:** 2026-12-31
- **Host toolchain:** Temurin JDK `17.0.21.1+2`, Android SDK `platforms/android-37.0`, Build Tools `36.0.0`, Python 3

## Host verification results (executed)

| Check | Command / scope | Result |
| --- | --- | --- |
| Unit tests | `./gradlew --no-daemon testDebugUnitTest` | PASS — 120 tests, 0 failures, 0 errors, 0 skipped |
| Android lint | `./gradlew --no-daemon lintDebug` | PASS — 0 errors (19 warnings, 2 hints; pre-existing) |
| Debug APK build | `./gradlew --no-daemon assembleDebug` | PASS — `dev.geeb.wallet.debug`, `versionCode='2'`, `versionName='1.0.0-debug'`, `Geeb Debug` |
| Instrumentation test compilation | `./gradlew --no-daemon compileDebugAndroidTestKotlin` | PASS — compiles cleanly (not executed on a device) |
| Landing page check | `python3 scripts/check-site.py` | PASS — local files, anchors, outbound links, and local-only assets verified |
| Release & verifier script tests | `python3 -m unittest scripts/test_release_metadata.py scripts/test_publish_release.py scripts/test_verify_apk.py` | PASS — 15 tests, 0 failures |
| Debug APK privacy check | `./scripts/verify-apk.sh app/build/outputs/apk/debug/app-debug.apk` | PASS — allowlisted permissions only, `FileProvider` non-exported, backup/transfer exclusions complete, 12 DEX files scanned, no forbidden SDKs |
| Optimized release build (test-only key) | `./gradlew --no-daemon assembleRelease` (R8 minify + resource shrink) | PASS — `dev.geeb.wallet`, `versionCode='2'`, `versionName='1.0.0'`, `minSdkVersion='26'`, `targetSdkVersion='37'`, `Geeb`, non-debuggable, ~2.3 MB |
| Release APK privacy & component check | `./scripts/verify-apk.sh` + `aapt2 dump xmltree` | PASS — allowlisted permissions only, `FileProvider` non-exported, `allowBackup="false"`, `fullBackupContent` and `dataExtractionRules` (`cloud-backup` and `device-transfer`) exclude `root`, `file`, `database`, `sharedpref`, and `external` (`path="."`), 1 minified DEX scanned, no forbidden SDKs, no debug `PreviewActivity`/`ComponentActivity` |
| Release exported components | `aapt2 dump xmltree` on merged release manifest | PASS — only `dev.geeb.wallet.MainActivity`, `androidx.work.impl.background.systemjob.SystemJobService`, `androidx.work.impl.diagnostics.DiagnosticsReceiver`, and `androidx.profileinstaller.ProfileInstallReceiver` |
| Test-only signature & metadata pair | `apksigner verify --verbose --print-certs` + `scripts/generate-release-metadata.py` (`generate` & `verify --require-signature`) | PASS (TEST-ONLY) — APK Signature Scheme v2 verified; matching `geeb-update.json` generated and verified; mismatched SHA-256 metadata rejected |

### Test-only signing disclosure

Original Geeb release signing credentials were **not** accessed and the signing
identity was **not** changed. To exercise the optimized `assembleRelease` build,
`apksigner`, and `generate-release-metadata.py --require-signature` pair
verification locally, a disposable RSA-2048 PKCS12 keystore was created outside
the repository (`CN=Geeb Host Verification Test-Only`). Immediately after
verification, the temporary keystore, test-signed APK, metadata JSON, and
`app/build/outputs/apk/release/` directory were deleted. No APK was retained or
distributed.

## Pending official signing and hardware acceptance (not executed)

No `adb`, connected Android device, emulator, or system image was used during
this host-only run. All items below remain **pending** before tagging or
publishing `v1.0.0`:

- [ ] **Official release signing:** Build and verify the candidate with the original Geeb release keystore (kept outside git) in the protected release environment, confirm the signing certificate SHA-256 matches `v0.1.0`, and verify the official `geeb.apk` + `geeb-update.json` pair together.
- [ ] **Instrumentation / device suite:** Run `./gradlew connectedDebugAndroidTest` (Compose UI, `PackagePrivacyTest`, `AndroidKeystoreWalletTest`, card motion, return window, tags, visibility, reorder, theme, updates) on both an older supported Android version (Android 8.0+) and a current Android version.
- [ ] **One-time manual upgrade from v0.1.0:** On both Android versions, install the officially signed `v1.0.0` APK **over** `v0.1.0` (do not uninstall). Confirm cards, order, tags, Card Visibility, and theme are preserved across restart.
- [ ] **In-app upgrade path:** Between two updater-enabled builds with the same official signing key and increasing `versionCode`, test source permission denial, installer cancellation, retry, and successful installation. Confirm saved state persists across restart.
- [ ] **Live updater behaviors:** Exercise the integrated **Updates** screen, periodic WorkManager scheduling, Wi-Fi disconnect mid-download (no cellular fallback), disabling automatic checks mid-transfer (zero background requests, manual check/download still work, Wi-Fi preference restored when re-enabled), denied `POST_NOTIFICATIONS` on Android 13+, single notification updated in place and deep-linking to Updates, and recovery from invalid/incomplete/malformed releases.
- [ ] **Hardware UI, motion & privacy checklist:** Using fictitious cards only, verify final Settings layout and card lift/flip (380 ms) / return motion in both Light and Dark themes and with reduced/disabled system motion; airplane-mode checkout; interrupted flips and immediate concealment; cancelled authentication; screen-off lock; same-card 30-second return window; 60-second idle lock (including 50 s idle + 11 s away); clipboard cleanup (and replacement survival); edit discard on exit; authenticated deletion; screenshot blocking and Recents concealment; and live HTTP inspection confirming zero wallet data or identifiers in update requests.
- [ ] **Destructive recovery check (disposable device/profile only):** Confirm key loss, uninstall, and reinstall cannot recover protected data or restore a wallet from backup or device transfer.

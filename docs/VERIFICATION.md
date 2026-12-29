# Verification Summary — Geeb v0.1.0

Public summary of the verification performed for v0.1.0. It reports the
tested version/configuration, automated checks and results, and the manual
hardware checks that remain. It intentionally omits device identifiers,
build identifiers, signing-certificate details, APK hashes, keystore
locations, install timestamps, and local paths.

## Tested version and configuration

| Field | Value |
| --- | --- |
| Application ID | `dev.geeb.wallet` |
| Version | `0.1.0` (`versionCode = 1`) |
| SDK levels | `minSdk = 26`, `targetSdk = 37`, `compileSdk = 37` |
| Build tools | `36.0.0` (AGP `9.5.3`, R8 + `isShrinkResources = true`) |
| Permissions declared | `USE_BIOMETRIC`, `USE_FINGERPRINT`, `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` |

## Automated checks

| Check | Result |
| --- | --- |
| `./gradlew testDebugUnitTest` | PASS — 13 suites, 71 tests, 0 failures, 0 errors, 0 skipped |
| `./gradlew connectedDebugAndroidTest` on a physical device | PASS — 31 tests, 0 failures, 0 errors, 0 skipped |
| `./gradlew assembleRelease` (signed, R8, `lintVitalRelease`) | PASS — 0 errors; partial signing config fails `preReleaseBuild` clearly without breaking `testDebugUnitTest` |
| `./scripts/verify-apk.sh` on the release APK | PASS — 1 DEX file; no internet/network/store permissions; no analytics/network SDKs; `allowBackup="false"`; `dataExtractionRules` configured |
| Signature verification of the release APK | PASS — APK Signature Scheme v2 verified with a single signer |
| Compiled manifest & backup XMLs in release APK | PASS — `android:allowBackup="false"` set; backup and data-extraction rules exclude the root, file, database, shared-pref, and external-file domains for cloud backup and device transfer |
| R8 persistence token check (release DEX) | PASS — card-network, theme, keystore-alias, and storage-filename tokens present |
| Static logging/reflection scan (`app/src/main/`) | PASS — 0 `Log.*`, `println`, `printStackTrace`, `System.out`, `System.err`, or reflection calls found |
| `logcat` scan for fictitious test card numbers | PASS — 0 matches across the fictitious card numbers used in `androidTest` |

## Device checks completed

- **Install signed release APK:** installation succeeded (`versionCode=1`,
  `versionName=0.1.0`, neither `DEBUGGABLE` nor `ALLOW_BACKUP` set).
- **Cold launch (R8 release):** `MainActivity` launched cleanly, with no
  crashes or exceptions in `logcat`.
- **Window protection:** `FLAG_SECURE` confirmed on `MainActivity`.
- **Same-key reinstall:** reinstalling the same signed APK over the existing
  installation succeeded with the unchanged signature, and the app relaunched
  cleanly with no crashes in `logcat`.

## Manual hardware checks remaining

These checks require human interaction on a physical device (or a disposable
test profile/device) and are not marked passed:

- [ ] **Airplane-mode full checkout flow** on the installed release APK with
  fictitious data: manual entry, network detection and override (including
  Meeza without CVV), tags (create/reuse/filter/rename/delete),
  default/preset/custom colors, reordering, themes (System/Light/Dark across
  restart), Card Visibility switches (including cancelled auth), edits, expiry
  badge during/after printed month, and authenticated deletion (cancel
  confirmation, cancel auth, succeed).
- [ ] **No pre-auth exposure:** confirm no payment detail is visible while
  browsing the stack, inspecting centered card fronts, during cancelled flip
  animations, or in Recents/logs before authentication.
- [ ] **Authentication boundaries** on hardware: biometric success, device
  credential fallback, cancelled flip (no sensitive value shown during
  animation), per-card return window (<30s resumes, >=30s locks), 60s idle
  timeout, overlapping timer (50s idle + 11s away locks), screen-off immediate
  lock, switching cards, and process restart locking.
- [ ] **Capture & clipboard privacy** on hardware: blocked screenshots,
  concealed Recents thumbnail, sensitive clipboard preview suppression, light
  haptics, independent 30s cleanup attempt, and replacement clipboard text
  surviving cleanup.
- [ ] **Same-key upgrade preserving saved data** across a `versionCode`
  increment (`1` -> `2`). Only an identical-version reinstall was tested
  non-destructively.
- [ ] **Release-build live storage & backup inspection** after entering
  fictitious cards (encrypted disk storage was verified by
  `AndroidKeystoreWalletTest` on the debug build; the release APK is
  non-debuggable, so a live backup-content check was not run on the device).
- [ ] **Key loss, uninstall, and reinstall non-recovery** on a disposable test
  profile or device (confirming no recovery bypass and no automatic
  restoration).

## Known platform limitations

See [Offline, privacy, and recovery limitations](RELEASE.md#offline-privacy-and-recovery-limitations)
in `docs/RELEASE.md`.

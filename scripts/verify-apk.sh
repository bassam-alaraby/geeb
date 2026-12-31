#!/usr/bin/env bash
set -euo pipefail

APK_PATH="${1:-app/build/outputs/apk/debug/app-debug.apk}"
SDK_DIR="${ANDROID_HOME:-${HOME}/Android/Sdk}"

if [[ ! -f "$APK_PATH" ]]; then
  echo "ERROR: APK not found at $APK_PATH" >&2
  exit 1
fi

AAPT2="$(find "$SDK_DIR/build-tools" -maxdepth 2 -name aapt2 -type f 2>/dev/null | sort -V | tail -n 1 || true)"
if [[ -z "$AAPT2" ]]; then
  echo "ERROR: aapt2 not found under $SDK_DIR/build-tools" >&2
  exit 1
fi

echo "Checking APK: $APK_PATH"
echo "Using aapt2: $AAPT2"

PERMISSIONS="$("$AAPT2" dump permissions "$APK_PATH")"
echo "--- Declared permissions ---"
echo "$PERMISSIONS"

for FORBIDDEN in \
  "android.permission.ACCESS_WIFI_STATE" \
  "com.google.android.gms" \
  "com.google.android.finsky"; do
  if echo "$PERMISSIONS" | grep -q "$FORBIDDEN"; then
    echo "FAIL: Forbidden permission found: $FORBIDDEN" >&2
    exit 1
  fi
done

PACKAGE_NAME="$(echo "$PERMISSIONS" | sed -n 's/^package: //p' | head -n 1)"
UNEXPECTED_PERMISSIONS="$(echo "$PERMISSIONS" | grep -E "^uses-permission:" \
  | grep -vxF "uses-permission: name='android.permission.INTERNET'" \
  | grep -vxF "uses-permission: name='android.permission.REQUEST_INSTALL_PACKAGES'" \
  | grep -vxF "uses-permission: name='android.permission.POST_NOTIFICATIONS'" \
  | grep -vxF "uses-permission: name='android.permission.ACCESS_NETWORK_STATE'" \
  | grep -vxF "uses-permission: name='android.permission.WAKE_LOCK'" \
  | grep -vxF "uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'" \
  | grep -vxF "uses-permission: name='android.permission.FOREGROUND_SERVICE'" \
  | grep -vxF "uses-permission: name='android.permission.USE_BIOMETRIC'" \
  | grep -vxF "uses-permission: name='android.permission.USE_FINGERPRINT'" \
  | grep -vxF "uses-permission: name='${PACKAGE_NAME}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'" || true)"
if [[ -n "$UNEXPECTED_PERMISSIONS" ]]; then
  echo "FAIL: Unexpected permission(s) outside ADR-0002/ADR-0003 allowlist:" >&2
  echo "$UNEXPECTED_PERMISSIONS" >&2
  exit 1
fi

MANIFEST_XML="$("$AAPT2" dump xmltree --file AndroidManifest.xml "$APK_PATH")"

if echo "$MANIFEST_XML" | grep -qE 'allowBackup.*=0xffffffff|allowBackup.*=true'; then
  echo "FAIL: android:allowBackup must be false" >&2
  exit 1
fi

if ! echo "$MANIFEST_XML" | grep -q 'allowBackup'; then
  echo 'FAIL: android:allowBackup="false" must be explicitly set' >&2
  exit 1
fi

if ! echo "$MANIFEST_XML" | grep -q 'dataExtractionRules'; then
  echo "FAIL: android:dataExtractionRules must be configured" >&2
  exit 1
fi

for FORBIDDEN_TOKEN in \
  "firebase" \
  "com.google.android.gms" \
  "analytics" \
  "crashlytics" \
  "sentry" \
  "okhttp" \
  "retrofit"; do
  if echo "$MANIFEST_XML" | grep -iq "$FORBIDDEN_TOKEN"; then
    echo "FAIL: Unexpected online/analytics component in manifest: $FORBIDDEN_TOKEN" >&2
    exit 1
  fi
done

echo "--- Scanning compiled DEX files for forbidden analytics/network SDKs ---"
python3 - "$APK_PATH" <<'PY'
import sys, zipfile

apk_path = sys.argv[1]
forbidden_prefixes = (
    b"Lcom/google/firebase/",
    b"Lcom/google/android/gms/",
    b"Lcom/google/android/datatransport/",
    b"Lcom/amplitude/",
    b"Lcom/mixpanel/",
    b"Lio/sentry/",
    b"Lokhttp3/",
    b"Lretrofit2/",
    b"Lio/ktor/",
)
with zipfile.ZipFile(apk_path) as zf:
    dex_files = [name for name in zf.namelist() if name.endswith(".dex")]
    if not dex_files:
        print("FAIL: No DEX files found in APK", file=sys.stderr)
        sys.exit(1)
    for dex in dex_files:
        data = zf.read(dex)
        for prefix in forbidden_prefixes:
            if prefix in data:
                print(f"FAIL: Forbidden SDK class prefix {prefix.decode()} found in {dex}", file=sys.stderr)
                sys.exit(1)
print(f"Scanned {len(dex_files)} DEX file(s): no analytics or networking SDKs found.")
PY

echo "--- APK badging summary ---"
"$AAPT2" dump badging "$APK_PATH" | grep -E '^(package:|application-label:|application-icon-|launchable-activity:|sdkVersion:|targetSdkVersion:)'

echo "PASS: Package restricts permissions to ADR-0003 update checks, WorkManager Wi-Fi scheduling, optional notifications and owner-confirmed installation, backup is disabled, and no analytics/networking SDKs were found."

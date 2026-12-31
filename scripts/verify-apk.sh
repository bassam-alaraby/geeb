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

if ! echo "$MANIFEST_XML" | grep -q 'fullBackupContent'; then
  echo "FAIL: android:fullBackupContent must be configured" >&2
  exit 1
fi

python3 - "$AAPT2" "$APK_PATH" <<'PY'
import re
import subprocess
import sys

aapt2, apk_path = sys.argv[1:3]
required_domains = {"root", "file", "database", "sharedpref", "external"}

def fail(message: str) -> None:
    print(f"FAIL: {message}", file=sys.stderr)
    sys.exit(1)

def run_aapt2(*args: str) -> str:
    return subprocess.run(
        [aapt2, *args],
        capture_output=True,
        text=True,
        check=True,
    ).stdout

manifest_xml = run_aapt2("dump", "xmltree", "--file", "AndroidManifest.xml", apk_path)
resources_dump = run_aapt2("dump", "resources", apk_path)

def parse_elements(xmltree: str):
    stack = []
    current = None
    elements = []
    for line in xmltree.splitlines():
        indent = len(line) - len(line.lstrip(" "))
        stripped = line.strip()
        if stripped.startswith("E: "):
            tag = stripped[3:].split(" ", 1)[0]
            while stack and stack[-1][0] >= indent:
                stack.pop()
            parent = stack[-1][1] if stack else None
            node = {"tag": tag, "attrs": {}, "parent": parent}
            stack.append((indent, node))
            elements.append(node)
            current = node
        elif stripped.startswith("A: ") and current is not None:
            match = re.match(r'^A:\s+(?:https?://[^:]+:)?([^(=\s]+)(?:\([^)]*\))?=(.+)$', stripped)
            if match:
                key, value = match.group(1), match.group(2).strip()
                raw_match = re.search(r'\(Raw: "([^"]*)"\)', value)
                current["attrs"][key] = raw_match.group(1) if raw_match else value

    return elements

manifest_elements = parse_elements(manifest_xml)
app_nodes = [n for n in manifest_elements if n["tag"] == "application"]
if len(app_nodes) != 1:
    fail(f"Expected 1 application element in manifest, found {len(app_nodes)}")
app_attrs = app_nodes[0]["attrs"]

file_providers = [
    n for n in manifest_elements
    if n["tag"] == "provider" and n["attrs"].get("name") == "androidx.core.content.FileProvider"
]
if len(file_providers) != 1:
    fail(f"Expected exactly 1 FileProvider in manifest, found {len(file_providers)}")
exported = file_providers[0]["attrs"].get("exported", "")
if exported not in {"false", "(type 0x12)0x0"}:
    fail(f"FileProvider must have android:exported=\"false\", got {exported!r}")

def resolve_xml_path(res_ref: str, label: str) -> str:
    match = re.fullmatch(r"@(0x[0-9a-fA-F]+)", res_ref)
    if not match:
        fail(f"Could not parse resource ID for {label}: {res_ref!r}")
    res_id = match.group(1).lower()
    block_match = re.search(rf"resource {re.escape(res_id)}\b.*?\n((?:[ \t]+\(.*\n)*)", resources_dump)
    if not block_match:
        fail(f"Could not find resource {res_id} for {label} in APK")
    file_match = re.search(r"\(file\)\s+(\S+)", block_match.group(1))
    if not file_match:
        fail(f"Could not resolve file path for {label} ({res_id})")
    return file_match.group(1)

def dump_xml(path: str) -> list[dict]:
    proc = subprocess.run(
        [aapt2, "dump", "xmltree", "--file", path, apk_path],
        capture_output=True,
        text=True,
        check=True,
    )
    return parse_elements(proc.stdout)

def excluded_domains(elements: list[dict], parent_tag: str) -> set[str]:
    return {
        n["attrs"].get("domain", "")
        for n in elements
        if n["tag"] == "exclude"
        and n["parent"] is not None
        and n["parent"]["tag"] == parent_tag
        and n["attrs"].get("path") == "."
    }

backup_path = resolve_xml_path(app_attrs.get("fullBackupContent", ""), "fullBackupContent")
backup_elements = dump_xml(backup_path)
missing_full = sorted(required_domains - excluded_domains(backup_elements, "full-backup-content"))
if missing_full:
    fail(f"full-backup-content is missing path=\".\" excludes for: {', '.join(missing_full)}")

extraction_path = resolve_xml_path(app_attrs.get("dataExtractionRules", ""), "dataExtractionRules")
extraction_elements = dump_xml(extraction_path)
for section in ("cloud-backup", "device-transfer"):
    missing = sorted(required_domains - excluded_domains(extraction_elements, section))
    if missing:
        fail(f"data-extraction-rules {section} is missing path=\".\" excludes for: {', '.join(missing)}")
PY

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

# Room instantiates WorkManager's database reflectively before MainActivity starts.
# Inspect the packaged code so this also catches constructors removed by R8.
DEXDUMP="$(dirname "$AAPT2")/dexdump"
if ! "$DEXDUMP" "$APK_PATH" | awk -F"'" '
  /Class descriptor/ { db = ($2 == "Landroidx/work/impl/WorkDatabase_Impl;") }
  db && $1 ~ /^ +name +:/ { ctor = ($2 == "<init>") }
  db && ctor && $1 ~ /^ +type +:/ { noargs = ($2 == "()V") }
  db && ctor && noargs && /access +: .*PUBLIC/ { found = 1 }
  END { exit !found }
'; then
  echo "FAIL: Could not verify the public no-argument constructor of WorkDatabase_Impl" >&2
  exit 1
fi

echo "--- APK badging summary ---"
"$AAPT2" dump badging "$APK_PATH" | grep -E '^(package:|application-label:|application-icon-|launchable-activity:|sdkVersion:|minSdkVersion:|targetSdkVersion:)'

echo "PASS: Package restricts permissions to ADR-0003 update checks, WorkManager Wi-Fi scheduling, optional notifications and owner-confirmed installation, FileProvider is non-exported, backup and transfer exclusions are complete, and no analytics/networking SDKs were found."

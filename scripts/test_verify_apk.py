#!/usr/bin/env python3
"""Tests for scripts/verify-apk.sh packaging checks."""

import os
import stat
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent / "verify-apk.sh"

BASE_PERMISSIONS = """\
package: dev.geeb.wallet
uses-permission: name='android.permission.INTERNET'
uses-permission: name='android.permission.REQUEST_INSTALL_PACKAGES'
uses-permission: name='android.permission.POST_NOTIFICATIONS'
uses-permission: name='android.permission.ACCESS_NETWORK_STATE'
uses-permission: name='android.permission.WAKE_LOCK'
uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'
uses-permission: name='android.permission.FOREGROUND_SERVICE'
uses-permission: name='android.permission.USE_BIOMETRIC'
uses-permission: name='android.permission.USE_FINGERPRINT'
uses-permission: name='dev.geeb.wallet.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'
"""

BASE_BADGING = """\
package: name='dev.geeb.wallet' versionCode='2' versionName='1.0.0' platformBuildVersionName='17' platformBuildVersionCode='37'
minSdkVersion:'26'
targetSdkVersion:'37'
application-label:'Geeb'
launchable-activity: name='dev.geeb.wallet.MainActivity'  label='' icon=''
"""

BASE_RESOURCES = """\
Package name=dev.geeb.wallet id=7f
  type xml id=12 entryCount=3
    resource 0x7f120000 xml/backup_rules
      () (file) res/xml/backup_rules.xml type=XML
    resource 0x7f120001 xml/data_extraction_rules
      () (file) res/xml/data_extraction_rules.xml type=XML
    resource 0x7f120002 xml/file_provider_paths
      () (file) res/xml/file_provider_paths.xml type=XML
"""

ALL_EXCLUDES = """\
      E: exclude (line=4)
        A: domain="root" (Raw: "root")
        A: path="." (Raw: ".")
      E: exclude (line=5)
        A: domain="file" (Raw: "file")
        A: path="." (Raw: ".")
      E: exclude (line=6)
        A: domain="database" (Raw: "database")
        A: path="." (Raw: ".")
      E: exclude (line=7)
        A: domain="sharedpref" (Raw: "sharedpref")
        A: path="." (Raw: ".")
      E: exclude (line=8)
        A: domain="external" (Raw: "external")
        A: path="." (Raw: ".")
"""

BASE_BACKUP_RULES = f"""\
E: full-backup-content (line=2)
{ALL_EXCLUDES}"""

BASE_DATA_EXTRACTION_RULES = f"""\
E: data-extraction-rules (line=2)
    E: cloud-backup (line=3)
{ALL_EXCLUDES}    E: device-transfer (line=10)
{ALL_EXCLUDES}"""


def make_manifest(
    allow_backup: str = "false",
    full_backup_ref: str | None = "@0x7f120000",
    data_extraction_ref: str | None = "@0x7f120001",
    file_provider_exported: str = "false",
) -> str:
    full_backup_line = (
        f'        A: http://schemas.android.com/apk/res/android:fullBackupContent(0x010104eb)={full_backup_ref}\n'
        if full_backup_ref is not None
        else ""
    )
    data_extraction_line = (
        f'        A: http://schemas.android.com/apk/res/android:dataExtractionRules(0x0101063e)={data_extraction_ref}\n'
        if data_extraction_ref is not None
        else ""
    )
    return f"""\
E: manifest (line=2)
      E: application (line=30)
        A: http://schemas.android.com/apk/res/android:allowBackup(0x01010280)={allow_backup}
{full_backup_line}{data_extraction_line}          E: provider (line=54)
            A: http://schemas.android.com/apk/res/android:name(0x01010003)="androidx.core.content.FileProvider" (Raw: "androidx.core.content.FileProvider")
            A: http://schemas.android.com/apk/res/android:exported(0x01010010)={file_provider_exported}
            A: http://schemas.android.com/apk/res/android:authorities(0x01010018)="dev.geeb.wallet.fileprovider" (Raw: "dev.geeb.wallet.fileprovider")
"""


class VerifyApkTest(unittest.TestCase):
    def setUp(self):
        self.tmpdir = tempfile.TemporaryDirectory()
        self.tmp = Path(self.tmpdir.name)
        self.sdk = self.tmp / "sdk"
        self.bt = self.sdk / "build-tools" / "36.0.0"
        self.bt.mkdir(parents=True)
        self.apk = self.tmp / "app-release.apk"
        self.write_apk(self.apk, dex_bytes=b"dex\n035\x00Ldev/geeb/wallet/MainActivity;")
        self.install_fake_dexdump()

    def tearDown(self):
        self.tmpdir.cleanup()

    def write_apk(self, path: Path, dex_bytes: bytes) -> None:
        with zipfile.ZipFile(path, "w") as zf:
            zf.writestr("classes.dex", dex_bytes)

    def install_fake_dexdump(self, signature: str = "()V") -> None:
        script = self.bt / "dexdump"
        script.write_text(f"""#!/bin/sh
cat <<'DEX'
  Class descriptor  : 'Landroidx/work/impl/WorkDatabase_Impl;'
      name          : '<init>'
      type          : '{signature}'
      access        : 0x10001 (PUBLIC CONSTRUCTOR)
  Class descriptor  : 'Lother/Database;'
      name          : '<init>'
      type          : '()V'
      access        : 0x10001 (PUBLIC CONSTRUCTOR)
DEX
""", encoding="utf-8")
        script.chmod(script.stat().st_mode | stat.S_IEXEC)

    def install_fake_aapt2(
        self,
        permissions: str = BASE_PERMISSIONS,
        manifest: str | None = None,
        backup_rules: str = BASE_BACKUP_RULES,
        data_extraction_rules: str = BASE_DATA_EXTRACTION_RULES,
        resources: str = BASE_RESOURCES,
        badging: str = BASE_BADGING,
    ) -> None:
        manifest_text = manifest if manifest is not None else make_manifest()
        files = {
            "permissions.txt": permissions,
            "manifest.txt": manifest_text,
            "backup_rules.txt": backup_rules,
            "data_extraction_rules.txt": data_extraction_rules,
            "resources.txt": resources,
            "badging.txt": badging,
        }
        for name, content in files.items():
            (self.tmp / name).write_text(content, encoding="utf-8")

        script = self.bt / "aapt2"
        script.write_text(
            f"""#!/usr/bin/env bash
set -euo pipefail
cmd="${{2:-}}"
if [[ "$cmd" == "permissions" ]]; then
  cat {str(self.tmp / 'permissions.txt')!r}
elif [[ "$cmd" == "badging" ]]; then
  cat {str(self.tmp / 'badging.txt')!r}
elif [[ "$cmd" == "resources" ]]; then
  cat {str(self.tmp / 'resources.txt')!r}
elif [[ "$cmd" == "xmltree" ]]; then
  file="${{4:-}}"
  case "$file" in
    AndroidManifest.xml) cat {str(self.tmp / 'manifest.txt')!r} ;;
    res/xml/backup_rules.xml) cat {str(self.tmp / 'backup_rules.txt')!r} ;;
    res/xml/data_extraction_rules.xml) cat {str(self.tmp / 'data_extraction_rules.txt')!r} ;;
    *) echo "Unknown xml file: $file" >&2; exit 1 ;;
  esac
else
  echo "Unknown aapt2 subcommand: $*" >&2
  exit 1
fi
""",
            encoding="utf-8",
        )
        script.chmod(script.stat().st_mode | stat.S_IEXEC)

    def run_verify(self) -> subprocess.CompletedProcess:
        env = os.environ.copy()
        env["ANDROID_HOME"] = str(self.sdk)
        return subprocess.run(
            ["bash", str(SCRIPT), str(self.apk)],
            capture_output=True,
            text=True,
            env=env,
        )

    def test_passes_valid_apk_and_prints_min_sdk(self):
        self.install_fake_aapt2()
        result = self.run_verify()
        self.assertEqual(result.returncode, 0, msg=result.stderr)
        self.assertIn("minSdkVersion:'26'", result.stdout)

    def test_rejects_exported_file_provider(self):
        self.install_fake_aapt2(manifest=make_manifest(file_provider_exported="true"))
        result = self.run_verify()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("FileProvider", result.stderr)

    def test_rejects_missing_work_database_no_arg_constructor(self):
        self.install_fake_aapt2()
        self.install_fake_dexdump(signature="(I)V")
        result = self.run_verify()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("WorkDatabase_Impl", result.stderr)

    def test_rejects_missing_device_transfer_exclusion(self):
        incomplete = f"""\
E: data-extraction-rules (line=2)
    E: cloud-backup (line=3)
{ALL_EXCLUDES}    E: device-transfer (line=10)
      E: exclude (line=11)
        A: domain="root" (Raw: "root")
        A: path="." (Raw: ".")
"""
        self.install_fake_aapt2(data_extraction_rules=incomplete)
        result = self.run_verify()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("device-transfer", result.stderr)

    def test_rejects_missing_full_backup_content_exclusion(self):
        incomplete = """\
E: full-backup-content (line=2)
      E: exclude (line=3)
        A: domain="file" (Raw: "file")
        A: path="." (Raw: ".")
"""
        self.install_fake_aapt2(backup_rules=incomplete)
        result = self.run_verify()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("full-backup-content", result.stderr)


if __name__ == "__main__":
    unittest.main()

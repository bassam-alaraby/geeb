#!/usr/bin/env python3
"""Tests for scripts/generate-release-metadata.py."""

import hashlib
import json
import os
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent / "generate-release-metadata.py"


def make_fake_aapt2(directory: Path, package: str, version_code: int, version_name: str) -> Path:
    script = directory / "aapt2"
    script.write_text(
        "#!/usr/bin/env bash\n"
        f"echo \"package: name='{package}' versionCode='{version_code}' versionName='{version_name}' platformBuildVersionName='16'\"\n"
        "echo \"sdkVersion:'26'\"\n"
        "echo \"targetSdkVersion:'37'\"\n",
        encoding="utf-8",
    )
    script.chmod(script.stat().st_mode | stat.S_IEXEC)
    return script


class ReleaseMetadataTest(unittest.TestCase):
    def setUp(self):
        self.tmpdir = tempfile.TemporaryDirectory()
        self.tmp = Path(self.tmpdir.name)
        self.apk = self.tmp / "geeb.apk"
        self.apk.write_bytes(b"fake-signed-apk-content-for-metadata-test")
        self.expected_size = self.apk.stat().st_size
        self.expected_sha256 = hashlib.sha256(self.apk.read_bytes()).hexdigest()
        self.aapt2 = make_fake_aapt2(self.tmp, "dev.geeb.wallet", 2, "1.0.0")
        self.out = self.tmp / "geeb-update.json"

    def tearDown(self):
        self.tmpdir.cleanup()

    def run_cli(self, *args: str) -> subprocess.CompletedProcess:
        return subprocess.run(
            [sys.executable, str(SCRIPT), *args],
            capture_output=True,
            text=True,
        )

    def test_generates_and_verifies_metadata_with_summary(self):
        url = "https://github.com/bassam-alaraby/geeb/releases/download/v1.0.0/geeb.apk"
        result = self.run_cli(
            "generate",
            "--apk", str(self.apk),
            "--tag", "v1.0.0",
            "--output", str(self.out),
            "--summary", "  Check for stable releases from Settings.  ",
            "--aapt2", str(self.aapt2),
        )
        self.assertEqual(result.returncode, 0, msg=result.stderr)

        data = json.loads(self.out.read_text(encoding="utf-8"))
        self.assertEqual(
            data,
            {
                "schemaVersion": 1,
                "packageName": "dev.geeb.wallet",
                "versionCode": 2,
                "versionName": "1.0.0",
                "downloadUrl": url,
                "sizeBytes": self.expected_size,
                "sha256": self.expected_sha256,
                "summary": "Check for stable releases from Settings.",
            },
        )

        verify = self.run_cli(
            "verify",
            "--apk", str(self.apk),
            "--metadata", str(self.out),
            "--tag", "v1.0.0",
            "--aapt2", str(self.aapt2),
        )
        self.assertEqual(verify.returncode, 0, msg=verify.stderr)

    def test_rejects_tag_that_does_not_match_apk_version_name(self):
        result = self.run_cli(
            "generate",
            "--apk", str(self.apk),
            "--tag", "v2.0.0",
            "--output", str(self.out),
            "--aapt2", str(self.aapt2),
        )
        self.assertNotEqual(result.returncode, 0)

    def test_omits_summary_when_blank_or_absent(self):
        result = self.run_cli(
            "generate",
            "--apk", str(self.apk),
            "--tag", "v1.0.0",
            "--output", str(self.out),
            "--summary", "   ",
            "--aapt2", str(self.aapt2),
        )
        self.assertEqual(result.returncode, 0, msg=result.stderr)
        data = json.loads(self.out.read_text(encoding="utf-8"))
        self.assertNotIn("summary", data)

    def test_rejects_mismatched_sha256_size_version_or_latest_url(self):
        good = {
            "schemaVersion": 1,
            "packageName": "dev.geeb.wallet",
            "versionCode": 2,
            "versionName": "1.0.0",
            "downloadUrl": "https://github.com/bassam-alaraby/geeb/releases/download/v1.0.0/geeb.apk",
            "sizeBytes": self.expected_size,
            "sha256": self.expected_sha256,
        }
        mutations = [
            ("sha256", "0" * 64),
            ("sizeBytes", self.expected_size + 1),
            ("versionCode", 3),
            ("versionName", "1.0.1"),
            ("packageName", "com.example.other"),
            ("downloadUrl", "https://github.com/bassam-alaraby/geeb/releases/latest/download/geeb.apk"),
            ("downloadUrl", "http://github.com/bassam-alaraby/geeb/releases/download/v1.0.0/geeb.apk"),
            ("downloadUrl", "https://evil.example/bassam-alaraby/geeb/releases/download/v1.0.0/geeb.apk"),
            ("downloadUrl", "https://github.com/bassam-alaraby/geeb/releases/download/v1.0.0/geeb.apk?track=1"),
        ]
        for key, value in mutations:
            with self.subTest(key=key, value=value):
                bad = dict(good)
                bad[key] = value
                self.out.write_text(json.dumps(bad), encoding="utf-8")
                verify = self.run_cli(
                    "verify",
                    "--apk", str(self.apk),
                    "--metadata", str(self.out),
                    "--tag", "v1.0.0",
                    "--aapt2", str(self.aapt2),
                )
                self.assertNotEqual(verify.returncode, 0, msg=f"Expected failure for {key}={value}")


if __name__ == "__main__":
    unittest.main()

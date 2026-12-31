#!/usr/bin/env python3
"""Regression tests for scripts/publish-release.sh."""

import json
import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent / "publish-release.sh"


def install_fake_gh(bin_dir: Path, log_file: Path, scenario: dict) -> None:
    gh = bin_dir / "gh"
    scenario_file = bin_dir / "scenario.json"
    scenario_file.write_text(json.dumps(scenario), encoding="utf-8")
    gh.write_text(
        f"""#!/usr/bin/env python3
import json, os, sys
args = sys.argv[1:]
with open({str(log_file)!r}, "a", encoding="utf-8") as log:
    log.write(json.dumps(args) + "\\n")
with open({str(scenario_file)!r}, "r", encoding="utf-8") as fh:
    scenario = json.load(fh)

if args[:2] == ["release", "view"]:
    if "--json" in args:
        field = args[args.index("--json") + 1]
        if field == "isDraft,isPrerelease":
            view = scenario.get("view")
            if view is None:
                sys.stderr.write(scenario.get("view_stderr", "release not found\\n"))
                sys.exit(scenario.get("view_exit", 1))
            print(json.dumps(view))
            sys.exit(0)
        if field == "assets":
            assets = scenario.get("assets_after", ["geeb.apk", "geeb-update.json"])
            print("\\n".join(assets))
            sys.exit(0)
sys.exit(0)
""",
        encoding="utf-8",
    )
    gh.chmod(gh.stat().st_mode | stat.S_IEXEC)


class PublishReleaseTest(unittest.TestCase):
    def setUp(self):
        self.tmpdir = tempfile.TemporaryDirectory()
        self.tmp = Path(self.tmpdir.name)
        self.bin_dir = self.tmp / "bin"
        self.bin_dir.mkdir()
        self.log_file = self.tmp / "gh-calls.jsonl"
        self.apk = self.tmp / "geeb.apk"
        self.apk.write_bytes(b"fake-apk")
        self.meta = self.tmp / "geeb-update.json"
        self.meta.write_text("{}", encoding="utf-8")

    def tearDown(self):
        self.tmpdir.cleanup()

    def run_publish(self, tag: str, scenario: dict, apk: Path | None = None, meta: Path | None = None):
        install_fake_gh(self.bin_dir, self.log_file, scenario)
        env = os.environ.copy()
        env["PATH"] = f"{self.bin_dir}:{env['PATH']}"
        env["GITHUB_REPOSITORY"] = "bassam-alaraby/geeb"
        env["GH_TOKEN"] = "fake-token"
        proc = subprocess.run(
            ["bash", str(SCRIPT), tag, str(apk or self.apk), str(meta or self.meta)],
            capture_output=True,
            text=True,
            env=env,
        )
        calls = []
        if self.log_file.exists():
            calls = [json.loads(line) for line in self.log_file.read_text(encoding="utf-8").splitlines() if line]
        return proc, calls

    def test_creates_draft_verifies_both_assets_and_publishes_new_stable_release(self):
        proc, calls = self.run_publish("v1.0.0", {"view": None})
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertEqual(calls[0][:2], ["release", "view"])
        self.assertEqual(calls[1][:2], ["release", "create"])
        self.assertIn("--draft", calls[1])
        self.assertNotIn("--prerelease", calls[1])
        self.assertIn(str(self.apk), calls[1])
        self.assertIn(str(self.meta), calls[1])
        self.assertEqual(calls[2][:2], ["release", "view"])
        self.assertEqual(calls[3][:2], ["release", "edit"])
        self.assertIn("--draft=false", calls[3])
        self.assertIn("--prerelease=false", calls[3])

    def test_creates_draft_and_publishes_prerelease_tag_as_prerelease(self):
        proc, calls = self.run_publish("v1.1.0-beta.1", {"view": None})
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        create = next(c for c in calls if c[:2] == ["release", "create"])
        edit = next(c for c in calls if c[:2] == ["release", "edit"])
        self.assertIn("--prerelease", create)
        self.assertIn("--draft=false", edit)
        self.assertIn("--prerelease", edit)

    def test_retries_existing_draft_by_uploading_both_assets_then_publishing(self):
        proc, calls = self.run_publish(
            "v1.0.0",
            {"view": {"isDraft": True, "isPrerelease": False}},
        )
        self.assertEqual(proc.returncode, 0, msg=proc.stderr)
        self.assertFalse(any(c[:2] == ["release", "create"] for c in calls))
        upload = next(c for c in calls if c[:2] == ["release", "upload"])
        self.assertIn("--clobber", upload)
        self.assertIn(str(self.apk), upload)
        self.assertIn(str(self.meta), upload)
        edit = next(c for c in calls if c[:2] == ["release", "edit"])
        self.assertIn("--draft=false", edit)
        self.assertIn("--prerelease=false", edit)

    def test_refuses_to_publish_draft_when_assets_are_incomplete(self):
        proc, calls = self.run_publish(
            "v1.0.0",
            {"view": {"isDraft": True, "isPrerelease": False}, "assets_after": ["geeb.apk"]},
        )
        self.assertNotEqual(proc.returncode, 0)
        self.assertFalse(any(c[:2] == ["release", "edit"] for c in calls))

    def test_fails_safely_on_already_published_release_without_mutating(self):
        proc, calls = self.run_publish(
            "v1.0.0",
            {"view": {"isDraft": False, "isPrerelease": False}},
        )
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("already published", proc.stderr.lower())
        mutating = [c for c in calls if c[:2] in (["release", "create"], ["release", "upload"], ["release", "edit"])]
        self.assertEqual([], mutating)

    def test_fails_safely_on_unexpected_view_error_without_creating_release(self):
        proc, calls = self.run_publish(
            "v1.0.0",
            {"view": None, "view_stderr": "HTTP 500: server error\n", "view_exit": 1},
        )
        self.assertNotEqual(proc.returncode, 0)
        mutating = [c for c in calls if c[:2] in (["release", "create"], ["release", "upload"], ["release", "edit"])]
        self.assertEqual([], mutating)

    def test_fails_safely_when_local_files_missing(self):
        proc, calls = self.run_publish(
            "v1.0.0",
            {"view": None},
            meta=self.tmp / "missing.json",
        )
        self.assertNotEqual(proc.returncode, 0)
        self.assertEqual([], calls)


if __name__ == "__main__":
    unittest.main()

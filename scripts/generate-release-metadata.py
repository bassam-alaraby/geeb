#!/usr/bin/env python3
"""Generate and verify Geeb release update metadata from a signed APK."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
from pathlib import Path
from urllib.parse import urlsplit

SCHEMA_VERSION = 1
EXPECTED_PACKAGE = "dev.geeb.wallet"
EXPECTED_REPO = "bassam-alaraby/geeb"
ASSET_APK_NAME = "geeb.apk"
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
TAG_RE = re.compile(r"^v[0-9]+\.[0-9]+\.[0-9]+([+-][0-9A-Za-z.-]+)?$")
PACKAGE_LINE_RE = re.compile(
    r"^package:\s+name='([^']+)'\s+versionCode='([0-9]+)'\s+versionName='([^']+)'",
    re.MULTILINE,
)


def find_sdk_tool(name: str, explicit: str | None) -> Path:
    if explicit:
        path = Path(explicit)
        if not path.is_file():
            raise SystemExit(f"ERROR: {name} not found at {path}")
        return path
    sdk_dir = Path(os.environ.get("ANDROID_HOME") or (Path.home() / "Android" / "Sdk"))
    build_tools = sdk_dir / "build-tools"
    candidates = sorted(
        (p for p in build_tools.glob(f"*/{name}") if p.is_file()),
        key=lambda p: [int(part) if part.isdigit() else part for part in re.split(r"(\d+)", p.parent.name)],
    )
    if not candidates:
        raise SystemExit(f"ERROR: {name} not found under {build_tools}")
    return candidates[-1]


def read_apk_identity(apk: Path, aapt2: Path) -> tuple[str, int, str]:
    proc = subprocess.run(
        [str(aapt2), "dump", "badging", str(apk)],
        capture_output=True,
        text=True,
        check=True,
    )
    match = PACKAGE_LINE_RE.search(proc.stdout)
    if not match:
        raise SystemExit(f"ERROR: Could not parse package identity from aapt2 output for {apk}")
    package_name, version_code_str, version_name = match.groups()
    version_code = int(version_code_str)
    if version_code <= 0:
        raise SystemExit(f"ERROR: versionCode must be positive, got {version_code}")
    return package_name, version_code, version_name


def compute_sha256_and_size(apk: Path) -> tuple[str, int]:
    digest = hashlib.sha256()
    total = 0
    with apk.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            digest.update(chunk)
            total += len(chunk)
    return digest.hexdigest(), total


def build_download_url(repo: str, tag: str) -> str:
    if not TAG_RE.match(tag):
        raise SystemExit(f"ERROR: Invalid release tag: {tag}")
    return f"https://github.com/{repo}/releases/download/{tag}/{ASSET_APK_NAME}"


def validate_download_url(url: object, repo: str, tag: str) -> None:
    if not isinstance(url, str):
        raise SystemExit("ERROR: downloadUrl must be a string")
    parsed = urlsplit(url)
    expected = build_download_url(repo, tag)
    if parsed.scheme != "https" or parsed.query or parsed.fragment or url != expected:
        raise SystemExit(f"ERROR: downloadUrl must be exactly {expected}, got {url}")


def normalize_summary(raw: str | None) -> str | None:
    if raw is None:
        return None
    cleaned = " ".join(raw.split())
    return cleaned if cleaned else None


def verify_signature(apk: Path, apksigner: Path) -> None:
    subprocess.run(
        [str(apksigner), "verify", str(apk)],
        check=True,
    )


def cmd_generate(args: argparse.Namespace) -> None:
    apk = Path(args.apk)
    if not apk.is_file():
        raise SystemExit(f"ERROR: APK not found at {apk}")
    aapt2 = find_sdk_tool("aapt2", args.aapt2)
    if args.require_signature:
        verify_signature(apk, find_sdk_tool("apksigner", args.apksigner))

    package_name, version_code, version_name = read_apk_identity(apk, aapt2)
    if package_name != EXPECTED_PACKAGE:
        raise SystemExit(f"ERROR: Expected package {EXPECTED_PACKAGE}, got {package_name}")
    if args.tag != f"v{version_name}":
        raise SystemExit(f"ERROR: Release tag {args.tag} does not match APK versionName v{version_name}")

    sha256, size_bytes = compute_sha256_and_size(apk)
    download_url = build_download_url(args.repo, args.tag)

    raw_summary = args.summary
    if args.summary_file:
        raw_summary = Path(args.summary_file).read_text(encoding="utf-8")
    summary = normalize_summary(raw_summary)

    payload: dict[str, object] = {
        "schemaVersion": SCHEMA_VERSION,
        "packageName": package_name,
        "versionCode": version_code,
        "versionName": version_name,
        "downloadUrl": download_url,
        "sizeBytes": size_bytes,
        "sha256": sha256,
    }
    if summary is not None:
        payload["summary"] = summary

    out = Path(args.output)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote release metadata to {out} ({package_name} {version_name} / code {version_code}, {size_bytes} bytes)")


def cmd_verify(args: argparse.Namespace) -> None:
    apk = Path(args.apk)
    metadata_path = Path(args.metadata)
    if not apk.is_file():
        raise SystemExit(f"ERROR: APK not found at {apk}")
    if not metadata_path.is_file():
        raise SystemExit(f"ERROR: Metadata file not found at {metadata_path}")

    aapt2 = find_sdk_tool("aapt2", args.aapt2)
    if args.require_signature:
        verify_signature(apk, find_sdk_tool("apksigner", args.apksigner))

    try:
        data = json.loads(metadata_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        raise SystemExit(f"ERROR: Invalid metadata JSON: {exc}") from exc

    if not isinstance(data, dict):
        raise SystemExit("ERROR: Metadata JSON root must be an object")

    if data.get("schemaVersion") != SCHEMA_VERSION:
        raise SystemExit(f"ERROR: schemaVersion must be {SCHEMA_VERSION}")

    package_name, version_code, version_name = read_apk_identity(apk, aapt2)
    sha256, size_bytes = compute_sha256_and_size(apk)

    if package_name != EXPECTED_PACKAGE or data.get("packageName") != package_name:
        raise SystemExit(f"ERROR: packageName mismatch (apk={package_name}, metadata={data.get('packageName')})")
    if data.get("versionCode") != version_code:
        raise SystemExit(f"ERROR: versionCode mismatch (apk={version_code}, metadata={data.get('versionCode')})")
    if data.get("versionName") != version_name:
        raise SystemExit(f"ERROR: versionName mismatch (apk={version_name}, metadata={data.get('versionName')})")
    if args.tag != f"v{version_name}":
        raise SystemExit(f"ERROR: Release tag {args.tag} does not match APK versionName v{version_name}")
    if data.get("sizeBytes") != size_bytes:
        raise SystemExit(f"ERROR: sizeBytes mismatch (apk={size_bytes}, metadata={data.get('sizeBytes')})")
    meta_sha = data.get("sha256")
    if not isinstance(meta_sha, str) or not SHA256_RE.match(meta_sha) or meta_sha != sha256:
        raise SystemExit(f"ERROR: sha256 mismatch (apk={sha256}, metadata={meta_sha})")

    validate_download_url(data.get("downloadUrl"), args.repo, args.tag)

    if "summary" in data and data["summary"] is not None and not isinstance(data["summary"], str):
        raise SystemExit("ERROR: summary must be a string when present")

    print(f"PASS: Metadata matches APK ({package_name} {version_name} / code {version_code}, {size_bytes} bytes).")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    subparsers = parser.add_subparsers(dest="command", required=True)

    gen = subparsers.add_parser("generate", help="Generate geeb-update.json from an APK")
    gen.add_argument("--apk", required=True)
    gen.add_argument("--tag", required=True)
    gen.add_argument("--output", required=True)
    gen.add_argument("--repo", default=EXPECTED_REPO)
    gen.add_argument("--summary")
    gen.add_argument("--summary-file")
    gen.add_argument("--aapt2")
    gen.add_argument("--apksigner")
    gen.add_argument("--require-signature", action="store_true")
    gen.set_defaults(func=cmd_generate)

    ver = subparsers.add_parser("verify", help="Verify geeb-update.json against an APK")
    ver.add_argument("--apk", required=True)
    ver.add_argument("--metadata", required=True)
    ver.add_argument("--tag", required=True)
    ver.add_argument("--repo", default=EXPECTED_REPO)
    ver.add_argument("--aapt2")
    ver.add_argument("--apksigner")
    ver.add_argument("--require-signature", action="store_true")
    ver.set_defaults(func=cmd_verify)

    args = parser.parse_args()
    args.func(args)


if __name__ == "__main__":
    main()

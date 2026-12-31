#!/usr/bin/env bash
set -euo pipefail

RELEASE_TAG="${1:?Release tag is required}"
APK_PATH="${2:?APK path is required}"
METADATA_PATH="${3:?Metadata path is required}"
REPO="${GITHUB_REPOSITORY:?GITHUB_REPOSITORY is required}"

if [[ ! -f "$APK_PATH" ]]; then
  echo "ERROR: APK not found at $APK_PATH" >&2
  exit 1
fi
if [[ ! -f "$METADATA_PATH" ]]; then
  echo "ERROR: Metadata file not found at $METADATA_PATH" >&2
  exit 1
fi

is_prerelease=false
prerelease_create_flag=()
prerelease_edit_flag=(--prerelease=false)
if [[ "$RELEASE_TAG" == *-* ]]; then
  is_prerelease=true
  prerelease_create_flag=(--prerelease)
  prerelease_edit_flag=(--prerelease)
fi

view_err_file="$(mktemp)"
trap 'rm -f -- "$view_err_file"' EXIT

if view_json="$(gh release view --repo "$REPO" --json isDraft,isPrerelease -- "$RELEASE_TAG" 2>"$view_err_file")"; then
  is_draft="$(jq -r '.isDraft' <<< "$view_json")"
  if [[ "$is_draft" != "true" ]]; then
    echo "ERROR: Release $RELEASE_TAG is already published; refusing to overwrite assets in place to avoid exposing a mismatched APK/metadata pair." >&2
    exit 1
  fi
  echo "Retrying draft release $RELEASE_TAG: uploading both verified assets before publishing."
  gh release upload --repo "$REPO" --clobber -- "$RELEASE_TAG" "$APK_PATH" "$METADATA_PATH"
else
  view_err="$(cat "$view_err_file")"
  if [[ "${view_err,,}" != *"release not found"* ]]; then
    echo "ERROR: Could not inspect release $RELEASE_TAG: $view_err" >&2
    exit 1
  fi
  echo "Creating draft release $RELEASE_TAG (prerelease=$is_prerelease) with both verified assets."
  gh release create --repo "$REPO" --draft --verify-tag --generate-notes \
    "${prerelease_create_flag[@]}" -- "$RELEASE_TAG" \
    "$APK_PATH" "$METADATA_PATH"
fi

assets="$(gh release view --repo "$REPO" --json assets --jq '.assets[].name' -- "$RELEASE_TAG")"
if ! grep -Fxq "geeb.apk" <<< "$assets" || ! grep -Fxq "geeb-update.json" <<< "$assets"; then
  echo "ERROR: Draft release $RELEASE_TAG is missing geeb.apk or geeb-update.json; refusing to publish." >&2
  exit 1
fi

gh release edit --repo "$REPO" --draft=false "${prerelease_edit_flag[@]}" -- "$RELEASE_TAG"
echo "Published release $RELEASE_TAG with verified geeb.apk and geeb-update.json."

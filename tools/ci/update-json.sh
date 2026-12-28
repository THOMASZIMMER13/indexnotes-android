#!/bin/bash
# The file that the app reads to find an update. Usage: update-json.sh <version> <APK> <notes file>
set -eu
jq -n \
  --arg version "$1" \
  --rawfile notes "$3" \
  --arg url "https://github.com/THOMASZIMMER13/indexnotes-android/releases/download/v$1/IndexNotes.apk" \
  --argjson size "$(stat -c %s "$2")" \
  --arg sha256 "$(sha256sum "$2" | cut -d' ' -f1)" \
  '{version: $version, notes: $notes, url: $url, size: $size, sha256: $sha256}'

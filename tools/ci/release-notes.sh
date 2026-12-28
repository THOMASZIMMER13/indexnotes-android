#!/bin/bash
# The part of NOUVEAUTES.md about a version, for its release. Usage: release-notes.sh <version>
# Fails if the version is not the one of gradle.properties, or has no news.
set -eu
cd "$(dirname "$0")/../.."
declared=$(sed -n 's/^indexnotes\.version=//p' gradle.properties)
if [ "$1" != "$declared" ]; then
  echo "The tag says $1, gradle.properties says $declared" >&2
  exit 1
fi
notes=$(awk -v title="## $1" '$0 == title { on = 1; next } /^## / { on = 0 } on' NOUVEAUTES.md | sed '/^$/d')
if [ -z "$notes" ]; then
  echo "NOUVEAUTES.md says nothing about $1" >&2
  exit 1
fi
echo "$notes"

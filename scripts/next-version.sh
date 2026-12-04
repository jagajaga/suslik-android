#!/bin/sh
# Prints the version of the next release ("2.1.5"): one patch above the latest GitHub release, and never below the
# VERSION file (owner, 2026-11-16: "normal numbers for versions"; raise the major or minor by editing VERSION).
#   next-version.sh android|mac
set -eu
base=$(tr -d ' \n' < "$(dirname "$0")/../VERSION")
case "$base" in *[!0-9.]*|"") echo "next-version: VERSION must be like 2.1.4, got '$base'" >&2; exit 1;; esac
case "${1:-}" in android|mac) ;; *) echo "usage: next-version.sh android|mac" >&2; exit 1 ;; esac
# The published version is the tag of this repository's latest GitHub release (v2.1.4; drafts never count), read with
# GITHUB_TOKEN from GITHUB_REPOSITORY (both set in CI). Without them (a local build): VERSION as it is.
[ -n "${GITHUB_TOKEN:-}" ] && [ -n "${GITHUB_REPOSITORY:-}" ] || { echo "$base"; exit 0; }
api=${GITHUB_API_URL:-https://api.github.com}
body=$(mktemp); trap 'rm -f "$body"' EXIT
code=$(curl -sS --max-time 20 -o "$body" -w '%{http_code}' -H "Authorization: Bearer $GITHUB_TOKEN" \
  -H 'Accept: application/vnd.github+json' "$api/repos/$GITHUB_REPOSITORY/releases/latest") || code=000
# No release yet: VERSION as it is. Any other failure stops the build rather than reuse a released number.
[ "$code" = 404 ] && { echo "$base"; exit 0; }
[ "$code" = 200 ] || { echo "next-version: reading the latest release failed (HTTP $code)" >&2; exit 1; }
pub=$(tr -d '\n' < "$body" | sed -n 's/.*"tag_name" *: *"v\([0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*\)".*/\1/p')
[ -n "$pub" ] || { echo "next-version: the latest release has no v<major>.<minor>.<patch> tag" >&2; exit 1; }
next="${pub%.*}.$(( ${pub##*.} + 1 ))"
# The higher of the two.
printf '%s\n%s\n' "$base" "$next" | sort -t. -k1,1n -k2,2n -k3,3n | tail -1

#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Refresh the vendored copy of the front desk's shared test vectors (jagajaga/suslik frontdesk/vectors/*.json) in
# sus/src/test/resources/circles/vectors, and its SOURCE file (the ref and each file's sha256, which
# CirclesVectorsTest checks). The app's crypto core (sus/…/core/circles) is tested against every file there.
#   scripts/sync-circles-vectors.sh            fetch and write the copy
#   scripts/sync-circles-vectors.sh --check    only compare; exit 1 when the copy differs, 2 when unreachable
# Source, first that works: $SUSLIK_SERVER_DIR (a local jagajaga/suslik checkout's working tree), `gh api`, curl with
# $GITHUB_TOKEN / $GH_TOKEN. Ref: $SUSLIK_VECTORS_REF (default: the ref named in SOURCE); a `from <file> <ref>` line in
# SOURCE takes that one file from another branch (a vector that has not reached the main ref yet), until it has.
set -u
cd "$(dirname "$0")/.."
REPO=jagajaga/suslik
DEST=sus/src/test/resources/circles/vectors
REF=${SUSLIK_VECTORS_REF:-$(awk '$1 == "ref" {print $2}' "$DEST/SOURCE")}
DIR=${SUSLIK_SERVER_DIR:-}
check=0; [ "${1:-}" = "--check" ] && check=1
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT

names() {
  if [ -n "$DIR" ] && [ -d "$DIR/frontdesk/vectors" ]; then (cd "$DIR/frontdesk/vectors" && ls -1 ./*.json | sed 's#^\./##'); return; fi
  if command -v gh >/dev/null 2>&1 && gh api "repos/$REPO/contents/frontdesk/vectors?ref=$REF" --jq '.[].name' 2>/dev/null | grep '\.json$'; then return; fi
  awk '$1 == "sha256" {print $2}' "$DEST/SOURCE"
}
FROM=$(awk '$1 == "from" {print $2 " " $3}' "$DEST/SOURCE")
refof() { r=$(echo "$FROM" | awk -v f="$1" '$1 == f {print $2}'); echo "${r:-$REF}"; }
fetch() { # <name> <out>
  local at; at=$(refof "$1")
  if [ -n "$DIR" ] && [ "$at" = "$REF" ] && [ -f "$DIR/frontdesk/vectors/$1" ]; then cp "$DIR/frontdesk/vectors/$1" "$2"; return; fi
  if command -v gh >/dev/null 2>&1 && gh api -H 'Accept: application/vnd.github.raw' "repos/$REPO/contents/frontdesk/vectors/$1?ref=$at" >"$2" 2>/dev/null; then return; fi
  tok=${GITHUB_TOKEN:-${GH_TOKEN:-}}
  [ -n "$tok" ] && curl -fsS -m 20 -H "Authorization: Bearer $tok" -H 'Accept: application/vnd.github.raw' \
    "https://api.github.com/repos/$REPO/contents/frontdesk/vectors/$1?ref=$at" -o "$2" 2>/dev/null
}
list=$( (names; echo "$FROM" | awk 'NF {print $1}') | sort -u)
[ -n "$list" ] || { echo "sync-circles-vectors: no vector files listed"; exit 2; }
for n in $list; do
  fetch "$n" "$tmp/$n" || { echo "sync-circles-vectors: cannot fetch frontdesk/vectors/$n from $REPO@$REF"; exit 2; }
done
if [ $check = 1 ]; then
  rc=0
  for n in $list; do cmp -s "$tmp/$n" "$DEST/$n" || { echo "::error::$DEST/$n differs from $REPO@$REF (run scripts/sync-circles-vectors.sh)"; rc=1; }; done
  for f in "$DEST"/*.json; do n=$(basename "$f"); [ -f "$tmp/$n" ] || { echo "::error::$DEST/$n is not in $REPO@$REF"; rc=1; }; done
  [ $rc = 0 ] && echo "sync-circles-vectors: the copy matches $REPO@$REF"
  exit $rc
fi
rm -f "$DEST"/*.json
cp "$tmp"/*.json "$DEST/"
sha=$( { [ -n "$DIR" ] && git -C "$DIR" rev-parse --short=8 HEAD 2>/dev/null; } || { command -v gh >/dev/null 2>&1 && gh api "repos/$REPO/commits/$REF" --jq '.sha[0:8]' 2>/dev/null; } || echo "?")
{
  echo "# The front desk's shared test vectors, copied byte for byte from jagajaga/suslik frontdesk/vectors/"
  echo "# (scripts/sync-circles-vectors.sh writes this file; CirclesVectorsTest fails when a copy differs from its sha256)."
  echo "ref $REF $sha"
  [ -n "$FROM" ] && echo "$FROM" | awk 'NF {print "from " $1 " " $2}'
  (cd "$DEST" && sha256sum ./*.json | sed 's#\./##' | awk '{print "sha256 " $2 " " $1}')
} >"$DEST/SOURCE"
echo "sync-circles-vectors: $(echo "$list" | wc -w) files from $REPO@$REF ($sha)"
git status --short "$DEST"

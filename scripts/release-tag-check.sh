#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# May ci.yml's release job create the GitHub release <tag> at <sha>? (GITHUB_REPOSITORY names the repository.)
#   release-tag-check.sh <tag> <sha>
# Prints "new" (no release by that tag, and no tag or a bare tag at <sha>) or "rerun" (already released from <sha>).
# Anything else exits non-zero with an ::error:: line on stderr: a release or a tag at another commit, and any GitHub API failure
# but a 404. Only a 404 means "not there"; a 5xx, a rate limit or a network error must never read as "no tag" (a bare
# tag at another commit would then take the release: "gh release create --target" attaches to an existing tag).
# GH (default gh) is the command run as "$GH api ...": the tests put a fake there.
set -u
tag=${1:?usage: release-tag-check.sh <tag> <sha>}
sha=${2:?usage: release-tag-check.sh <tag> <sha>}
: "${GITHUB_REPOSITORY:?GITHUB_REPOSITORY is not set}"
GH=${GH:-gh}
err=$(mktemp)
trap 'rm -f "$err"' EXIT

# api <path> <jq>: the filtered answer on stdout; status 0 found, 4 a 404, 1 any other failure (its message in $err).
# Called as x=$(api ...) || rc=$?: an "exit" in there would only leave the subshell.
api() {
  $GH api "repos/$GITHUB_REPOSITORY/$1" --jq "$2" 2>"$err" && return 0
  grep -q '(HTTP 404)' "$err" && return 4
  return 1
}
# found <rc> <path>: true for 0, false for 4; anything else ends the job here
found() {
  case $1 in
    0) return 0 ;;
    4) return 1 ;;
    *) echo "::error::GitHub API failed for $2 ($(tr '\n' ' ' < "$err")); not creating the release" >&2; exit 1 ;;
  esac
}

rc=0; existing=$(api "releases/tags/$tag" .target_commitish) || rc=$?
if found "$rc" "releases/tags/$tag"; then
  if [ "$existing" = "$sha" ]; then echo rerun; exit 0; fi
  echo "::error::$tag already released from another commit ($existing)" >&2; exit 1
fi
rc=0; ref=$(api "git/ref/tags/$tag" '.object.type + " " + .object.sha') || rc=$?
if found "$rc" "git/ref/tags/$tag"; then
  type=${ref% *}; at=${ref#* }
  if [ "$type" = tag ]; then
    # an annotated tag: the commit is what the tag object points at (a 404 here is an error too)
    rc=0; at=$(api "git/tags/$at" .object.sha) || rc=$?
    found "$rc" "git/tags/$at" || { echo "::error::tag $tag names a tag object that is not there" >&2; exit 1; }
  fi
  [ "$at" = "$sha" ] || { echo "::error::tag $tag exists and points at $at, not this commit" >&2; exit 1; }
fi
echo new

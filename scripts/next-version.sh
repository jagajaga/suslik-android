#!/bin/sh
# Prints the version of the next release ("2.1.5"): one patch above the highest vX.Y.Z this repository has published
# (its GitHub releases, prereleases included, and its tags; drafts never count), and never below the VERSION file
# (owner: "normal numbers for versions"; raise the major or minor by editing VERSION).
#   next-version.sh android|android-exp|mac
# android-exp: Suslik Exp (the experimental branch, released as exp-X.Y.Z): one above the highest of the vX.Y.Z and the
# exp-X.Y.Z, so each experimental build has a number of its own, never below the upstream build it was merged from. The
# plain android numbers never count exp-X.Y.Z: the experimental app does not move Suslik's own.
# Not "releases/latest": that is the newest stable release only, and every CI build is a prerelease (upstream) until
# promote.yml makes it stable, so counting from it would hand out a number a prerelease already has.
# CURL (default curl) is the command run for the API calls: the tests put a fake there.
set -eu
base=$(tr -d ' \n' < "$(dirname "$0")/../VERSION")
case "$base" in *[!0-9.]*|"") echo "next-version: VERSION must be like 2.1.4, got '$base'" >&2; exit 1;; esac
case "${1:-}" in android|android-exp|mac) ;; *) echo "usage: next-version.sh android|android-exp|mac" >&2; exit 1 ;; esac
app=$1
# Read with GITHUB_TOKEN from GITHUB_REPOSITORY (both set in CI). Without them (a local build): VERSION as it is.
[ -n "${GITHUB_TOKEN:-}" ] && [ -n "${GITHUB_REPOSITORY:-}" ] || { echo "$base"; exit 0; }
api=${GITHUB_API_URL:-https://api.github.com}
CURL=${CURL:-curl}
dir=$(mktemp -d); trap 'rm -rf "$dir"' EXIT

# get <url> <file>: the answer's status code on stdout ("000" when there was none)
get() {
  $CURL -sS --max-time 20 -o "$2" -w '%{http_code}' -H "Authorization: Bearer $GITHUB_TOKEN" \
    -H 'Accept: application/vnd.github+json' "$1" || echo 000
}

# Every release, 100 a page (at most 20 pages). Any failure stops the build rather than reuse a released number.
page=1
while :; do
  code=$(get "$api/repos/$GITHUB_REPOSITORY/releases?per_page=100&page=$page" "$dir/releases-$page.json")
  [ "$code" = 200 ] || { echo "next-version: listing the releases failed (HTTP $code)" >&2; exit 1; }
  n=$(python3 -I -c 'import json,sys; print(len(json.load(open(sys.argv[1]))))' "$dir/releases-$page.json")
  [ "$n" -ge 100 ] && [ "$page" -lt 20 ] || break
  page=$((page + 1))
done
# The v-tags, and for android-exp the exp-tags too (a 404: no tag yet).
prefixes=v
[ "$app" != android-exp ] || prefixes="v exp-"
for p in $prefixes; do
  code=$(get "$api/repos/$GITHUB_REPOSITORY/git/matching-refs/tags/$p" "$dir/tags-$p.json")
  case "$code" in
    200) ;;
    404) echo '[]' > "$dir/tags-$p.json" ;;
    *) echo "next-version: listing the tags failed (HTTP $code)" >&2; exit 1 ;;
  esac
done

python3 -I - "$base" "$dir" "$app" <<'EOF'
import glob, json, os, re, sys
base, d, app = sys.argv[1], sys.argv[2], sys.argv[3]
V = re.compile(r"^(?:v|exp-)(\d+)\.(\d+)\.(\d+)$" if app == "android-exp" else r"^v(\d+)\.(\d+)\.(\d+)$")
found = []
for f in sorted(glob.glob(os.path.join(d, "releases-*.json"))):
    for r in json.load(open(f)):
        if not r.get("draft"):
            m = V.match(r.get("tag_name") or "")
            if m:
                found.append(tuple(map(int, m.groups())))
for f in sorted(glob.glob(os.path.join(d, "tags-*.json"))):
    for t in json.load(open(f)):
        m = V.match((t.get("ref") or "").replace("refs/tags/", "", 1))
        if m:
            found.append(tuple(map(int, m.groups())))
want = tuple(int(x) for x in base.split("."))
if found:
    top = max(found)
    want = max(want, top[:2] + (top[2] + 1,))
print(".".join(map(str, want)))
EOF

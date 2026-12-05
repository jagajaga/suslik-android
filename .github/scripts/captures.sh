#!/usr/bin/env bash
# Captures of a branch's newest build-server APK on the hosted emulator, at 1080 and 720 px, light and dark.
#   .github/scripts/captures.sh <branch> "<pages>" [outdir]     e.g. captures.sh feat/deep-glass "chats settings" /tmp/shots
# Starts emulator.yml, waits for it and unpacks the screenshots (capture-<width>-<theme>-<page>.png) into outdir.
set -eu
REPO=jagajaga/suslik-android
branch=$1; pages=${2:-chats settings}; out=${3:-captures-$(echo "$branch" | tr -c 'a-zA-Z0-9\n' '-')}
ref=${CAPTURES_REF:-spike} # whose emulator.yml and scripts to run
# Runs start in parallel: find this one by its title (run-name in emulator.yml), not as the newest.
title="Emulator $branch"
before=$(gh run list -R $REPO --workflow emulator.yml --limit 1 --json databaseId -q '.[0].databaseId // 0')
gh workflow run emulator.yml -R $REPO --ref "$ref" -f branch="$branch" -f pages="$pages"
run=""
for _ in $(seq 30); do
  sleep 4
  run=$(gh run list -R $REPO --workflow emulator.yml --limit 20 --json databaseId,displayTitle \
    -q "[.[]|select(.databaseId > $before and .displayTitle == \"$title\")]|last|.databaseId // empty")
  [ -n "$run" ] && break
done
[ -n "$run" ] || { echo "the run did not appear" >&2; exit 1; }
echo "run $run: https://github.com/$REPO/actions/runs/$run"
# Polling, not "gh run watch": one 500 from the API ends that.
while [ "$(gh run view "$run" -R $REPO --json status -q .status 2>/dev/null || echo unknown)" != completed ]; do sleep 30; done
code=0; [ "$(gh run view "$run" -R $REPO --json conclusion -q .conclusion)" = success ] || code=1
name="captures-$(echo "$branch" | tr -c 'a-zA-Z0-9\n' '-')"
aid=$(gh api --paginate "repos/$REPO/releases?per_page=100" --jq ".[]|select(.name==\"$name\")|.assets[0].id" | head -1)
mkdir -p "$out"
if [ -n "$aid" ]; then
  gh api -H 'Accept: application/octet-stream' "repos/$REPO/releases/assets/$aid" > "$out/.shots.zip"
  (cd "$out" && unzip -qoj .shots.zip && rm -f .shots.zip)
fi
echo "screenshots in $out; run exit $code"
exit "$code"

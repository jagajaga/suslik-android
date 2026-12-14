#!/usr/bin/env bash
# Guard: this app has every feature the Mac and iPhone apps have, or the registry says why not (an app-specific
# feature with its reason, or a gap with its open issue). Checks the vendored registry (features.yml, from
# jagajaga/suslik suslik/) against this repo (scripts/features.py check): `// feature: <id>` markers in screen code,
# the gateway routes the app calls (gateway-calls.txt), tests tagged with the feature id (a warning for now);
# then that every deferral's issue is open, and that the vendored copy agrees with jagajaga/suslik's main.
#   scripts/check-features.sh     exit 1 with ::error:: lines when a rule breaks (suslik/docs/FEATURES.md)
# SUSLIK_FEATURES_STRICT=0 turns "main cannot be read" into a warning (offline work); CI leaves it strict.
# SUSLIK_FEATURES_STRICT_TESTS=1 makes an untested done feature an error.
# SUSLIK_FEATURES_REF: the jagajaga/suslik branch the vendored copy is checked against (default main; CI sets
# experimental for experimental's pull requests and pushes, whose features land in jagajaga/suslik's experimental first).
set -u
cd "$(dirname "$0")/.."
rc=0
tests=(); [ "${SUSLIK_FEATURES_STRICT_TESTS:-0}" = 1 ] && tests=(--strict-tests)
for PLATFORM in android; do
  python3 scripts/features.py check --platform "$PLATFORM" --registry features.yml --calls gateway-calls.txt "${tests[@]}" || rc=1
done
python3 scripts/features.py issues --platform android --registry features.yml || rc=1
# The vendored copy against jagajaga/suslik's main: features.py byte for byte; features.yml may differ only in this
# repository's columns (features.py vendored). A row main marks done that this branch's copy does not is pending (a
# warning) on a pull request or a local run, and an error on a push to spike.
up=$(mktemp -d)
scripts/sync-features.sh --fetch "$up" >"$up/log" 2>&1; s=$?
if [ $s != 0 ]; then
  cat "$up/log"
  what="jagajaga/suslik's ${SUSLIK_FEATURES_REF:-main} could not be read, so the vendored copy is unchecked"
  if [ "${SUSLIK_FEATURES_STRICT:-1}" = 0 ]; then echo "::warning::$what"; else echo "::error::$what"; rc=1; fi
else
  if ! cmp -s "$up/features.py" scripts/features.py; then
    echo "::error::scripts/features.py differs from jagajaga/suslik's ${SUSLIK_FEATURES_REF:-main}: run SUSLIK_FEATURES_REF=${SUSLIK_FEATURES_REF:-main} scripts/sync-features.sh"; rc=1
  fi
  pr=(--pull-request)
  [ "${GITHUB_EVENT_NAME:-}" = push ] && [ "${GITHUB_REF:-}" = refs/heads/spike ] && pr=()
  python3 "$up/features.py" vendored --registry features.yml --upstream "$up/features.yml" --platform android \
    ${pr[@]+"${pr[@]}"} || rc=1
fi
rm -rf "$up"
exit $rc

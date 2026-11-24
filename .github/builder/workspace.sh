#!/usr/bin/env bash
# Takes a persistent build workspace (a slot) for this job and holds it until the job ends.
#
#   workspace.sh BRANCH    prints the slot's directory; the slot stays locked by a background process
#                          (its pid in <slot>.pid) that the job kills at its end (the runner also kills it, as it
#                          kills every process a job leaves behind)
#
# The slots are ~/suslik-android-build/ws/<n> (SUSLIK_SLOTS of them, default 2: one per runner). A build takes, in
# this order, a free slot that last built its branch, then one that last built spike, then any free one; when all
# are busy it waits. So each branch keeps building incrementally in its own checkout, and a new branch starts from
# spike's build instead of from nothing.
set -euo pipefail
branch=${1:?usage: workspace.sh BRANCH}
ws=${SUSLIK_BUILD_ROOT:?}/ws
slots=${SUSLIK_SLOTS:-2}
mkdir -p "$ws"

order() {
  local n b
  for want in "$branch" spike ""; do
    for n in $(seq 1 "$slots"); do
      b=$(cat "$ws/$n.branch" 2>/dev/null || true)
      if [ -z "$want" ] || [ "$b" = "$want" ]; then echo "$n"; fi
    done
  done | awk '!seen[$0]++'
}

# Lock slot $1 with a background holder; 0 when this job got it.
take() {
  local mark pid
  mark=$(mktemp "$ws/.take.XXXXXX"); rm -f "$mark"
  # One process holds the lock (the subshell becomes the sleep): killing it frees the slot.
  ( exec 9>>"$ws/$1.lock"; flock -n 9 || exit 1; echo held > "$mark"; exec sleep 14400 ) </dev/null >/dev/null 2>&1 &
  pid=$!
  while kill -0 "$pid" 2>/dev/null; do
    if [ -s "$mark" ]; then rm -f "$mark"; echo "$pid" > "$ws/$1.pid"; return 0; fi
    sleep 0.1
  done
  rm -f "$mark"
  return 1
}

start=$(date +%s)
while :; do
  for n in $(order); do
    if take "$n"; then
      mkdir -p "$ws/$n"
      prev=$(cat "$ws/$n.branch" 2>/dev/null || echo nothing)
      echo "$branch" > "$ws/$n.branch"
      echo "slot $n (last built: $prev), waited $(( $(date +%s) - start ))s" >&2
      echo "$ws/$n"
      exit 0
    fi
  done
  [ $(( $(date +%s) - start )) -lt 3600 ] || { echo "workspace: no free slot in an hour" >&2; exit 1; }
  sleep 5
done

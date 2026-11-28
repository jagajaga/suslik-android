#!/usr/bin/env bash
# One emulator per CI runner, apart from every other emulator on the host. Run as a step before
# reactivecircus/android-emulator-runner (id: slot); scripts/check_workflows.py checks the wiring.
#
# The four runners on the CI build server (<host>-suslik-android-1..4) are one Unix user. With the action's defaults every job
# started its emulator on port 5554, reached it as emulator-5554 through the user's one adb server (5037), and
# recreated the same AVD (~/.android/avd/test.avd: the action exports ANDROID_AVD_HOME=$HOME/.android/avd over ours).
# Two overlapping jobs drove one emulator: the gate waited for the other job's boot, installed on it, and that job's
# force-stop, reinstall, emu kill and adb teardown broke the gate's sent-photo check (spike, 2026-11-25: every red
# gate overlapped another emulator job, every green one ran alone).
#
# Slot n is the runner name's number (…-android-3 → 3): emulator port 5554+2n, serial emulator-<port>, its own adb
# server on 15037+n, its own AVD suslik-slot<n>. A runner name without a number gets slot 0 (the action's defaults
# but the AVD name), which is what a host with one runner had anyway.
set -eu
n=$(printf '%s' "${RUNNER_NAME:-}" | sed -n 's/.*-\([0-9][0-9]*\)$/\1/p')
if [ -z "$n" ] || [ "$n" -gt 15 ]; then
  echo "::warning::runner '${RUNNER_NAME:-}' has no slot number: slot 0 (port 5554, adb 5037), shared with any other slot-0 job"
  n=0
fi
port=$((5554 + 2 * n))
adb_port=$([ "$n" -eq 0 ] && echo 5037 || echo $((15037 + n)))
avd="suslik-slot$n"
{
  echo "ANDROID_SERIAL=emulator-$port"
  echo "ANDROID_ADB_SERVER_PORT=$adb_port"
  echo "SUSLIK_AVD=$avd"
} >> "$GITHUB_ENV"
# The slot's boot snapshot (made by emulator-snapshot.sh, kept in the AVD between jobs): a boot from it takes seconds
# instead of a cold boot's ~25 s and the minute the system takes to settle. It counts only for the emulator, system
# image and AVD settings it was taken with (SNAPSHOT_CONFIG: the emulator step's inputs); anything else makes it again.
avd_dir="${ANDROID_AVD_HOME:-$HOME/.android/avd}/$avd.avd"
stamp="$(cat "${ANDROID_HOME:-/nonexistent}/emulator/source.properties" "${ANDROID_HOME:-/nonexistent}/system-images/${SNAPSHOT_IMAGE:-none}/source.properties" 2>/dev/null | grep -i revision | tr '\n' ' ') ${SNAPSHOT_CONFIG:-}"
snapshot=none
if [ -n "${SNAPSHOT_CONFIG:-}" ] && [ -f "$avd_dir/snapshots/default_boot/snapshot.pb" ] && [ "$(cat "$avd_dir/suslik-snapshot.ok" 2>/dev/null)" = "$stamp" ]; then
  snapshot=ok
fi
{
  echo "SUSLIK_SNAPSHOT_STAMP=$stamp"
  echo "SUSLIK_AVD_DIR=$avd_dir"
} >> "$GITHUB_ENV"
{
  echo "port=$port"
  echo "avd=$avd"
  echo "snapshot=$snapshot"
} >> "$GITHUB_OUTPUT"
echo "emulator slot $n on ${RUNNER_NAME:-?}: emulator-$port, adb server $adb_port, AVD $avd, boot snapshot: $snapshot"

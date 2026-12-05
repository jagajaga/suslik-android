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
# server on 15037+n, its own AVD suslik-slot<n>. A runner name without a number from 1 to 15 (slot 0: the action's
# shared defaults) stops the job here.
#
# The job also stops here, before the emulator action, when something already listens on the slot's console or adb
# port (5554+2n and the next one), or when that cannot be read: the action could otherwise reach that emulator
# instead of its own. It only reads /proc/net/tcp and tcp6 (every user's listeners in this network namespace; no root,
# no ss or other tool, no adb). The slot's adb server port (15037+n) is not checked: an idle server there is normal.
# This is one look at one moment: it says nothing about a listener that starts later or in another namespace.
set -eu
n=$(printf '%s' "${RUNNER_NAME:-}" | sed -n 's/.*-\([0-9][0-9]*\)$/\1/p')
case "$n" in
  [1-9] | 1[0-5]) ;;
  *)
    echo "::error::runner '${RUNNER_NAME:-}' has no slot number from 1 to 15, so it would share port 5554 and adb server 5037 (slot 0). Stopped before the emulator step."
    exit 1 ;;
esac
port=$((5554 + 2 * n))
adb_port=$((15037 + n))
avd="suslik-slot$n"

# Whether anything listens (state 0A) on TCP port $1 or $2, over IPv4 or IPv6: 0 yes, 1 none seen, 2 cannot tell (a
# table that is missing, empty or not in the kernel's format).
listener_on() {
  local first second table head name address state found=1
  first=$(printf '%04X' "$1"); second=$(printf '%04X' "$2")
  for table in /proc/net/tcp /proc/net/tcp6; do
    table=$(cat "$table" 2>/dev/null) || return 2
    {
      read -r head name _ && [ "$head $name" = "sl local_address" ] || return 2
      while read -r _ address _ state _; do
        [[ "$address" =~ ^([0-9A-F]{8}|[0-9A-F]{32}):[0-9A-F]{4}$ && "$state" =~ ^[0-9A-F]{2}$ ]] || return 2
        [ "$state" = 0A ] || continue
        case "${address##*:}" in "$first" | "$second") found=0 ;; esac
      done
    } <<< "$table" || return 2
  done
  return "$found"
}
listening=0
listener_on "$port" "$((port + 1))" || listening=$?
case "$listening" in
  1) ;;
  0)
    echo "::error::something already listens on this slot's emulator ports ($port, $((port + 1))). It may be an emulator an earlier job of ours left behind, or somebody else's: this check cannot tell. Stopped before the emulator step. This script changed nothing. Do not stop it unless it is proved to be ours."
    exit 1 ;;
  *)
    echo "::error::cannot read whether anything listens on this slot's emulator ports ($port, $((port + 1))): /proc/net/tcp or /proc/net/tcp6 is missing or not in the expected format. Stopped before the emulator step. This script changed nothing."
    exit 1 ;;
esac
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

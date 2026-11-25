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
{
  echo "port=$port"
  echo "avd=$avd"
} >> "$GITHUB_OUTPUT"
echo "emulator slot $n on ${RUNNER_NAME:-?}: emulator-$port, adb server $adb_port, AVD $avd"

#!/usr/bin/env bash
# The script of the step that makes a slot's boot snapshot (ci.yml, when emulator-slot.sh says snapshot=none): the
# freshly made AVD boots cold and settles (up 60 s), then the emulator saves its state as the quickboot snapshot
# (default_boot) through its console, while it runs: the save on exit gets 20 s before the action kills the emulator,
# and on a busy host a 3 GB save took longer (a partial snapshot, which the next boot could not load). The stamp
# (emulator-slot.sh compares it) is written only after the emulator lists the snapshot as saved.
set -u
for _ in $(seq 1 60); do
  up=$(adb shell cut -d. -f1 /proc/uptime 2>/dev/null | tr -d '\r')
  [ "${up:-0}" -ge 60 ] 2>/dev/null && break
  sleep 2
done
# The same check as smoke.sh's own_emulator, right before this script's first change; without a name to expect it fails.
got=$(adb emu avd name 2>/dev/null | head -1 | tr -d '\r')
if [ -z "${SUSLIK_AVD:-}" ] || [ "$got" != "$SUSLIK_AVD" ]; then
  echo "::error::before the boot snapshot: adb (${ANDROID_SERIAL:-no serial}, server ${ANDROID_ADB_SERVER_PORT:-5037}) does not reach this job's ${SUSLIK_AVD:-AVD (SUSLIK_AVD is not set)}: another emulator, or none. This script changed nothing."
  exit 1
fi
adb shell settings put global window_animation_scale 0 2>/dev/null
adb shell settings put secure anr_show_background 0 2>/dev/null
adb shell settings put global hide_error_dialogs 1 2>/dev/null
rm -f "$SUSLIK_AVD_DIR/suslik-snapshot.ok"
echo "emulator up for ${up:-?} s: saving the boot snapshot"
t0=$(date +%s)
out=$(timeout 300 adb emu avd snapshot save default_boot 2>&1 | tr -d '\r')
echo "$out" | sed 's/^/  /'
echo "$out" | grep -q '^OK' || { echo "::warning::the boot snapshot was not saved: the next job on this slot boots cold and tries again"; exit 0; }
adb emu avd snapshot list 2>&1 | tr -d '\r' | grep -q default_boot || { echo "::warning::the boot snapshot is not listed after the save"; exit 0; }
printf '%s' "$SUSLIK_SNAPSHOT_STAMP" > "$SUSLIK_AVD_DIR/suslik-snapshot.ok"
echo "boot snapshot saved in $(( $(date +%s) - t0 )) s"

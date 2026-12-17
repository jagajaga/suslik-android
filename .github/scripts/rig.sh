#!/usr/bin/env bash
# The trial run: the app as the owner gets it, tapped through circles against a server beside this job (rig.py says what
# it does). CAPTURE_PAGES says which parts: "pair" (connects the app and stops), "demo" (the same taps on the app's own
# demo, with no server), "cards" (two people with questions, one of them on hold; then it waits), else all of them.
set -u
APK=$1; OUT=$2; HERE=$(cd "$(dirname "$0")" && pwd)
eval "$(sed -n '/^mkdir -p/,/^shot 01-login/p' "$HERE/smoke.sh" | grep -v '^HERE=')"
LIVE=$!
. "$HERE/rig-trust.sh"
W=$(mktemp -d "$RUNNER_TEMP/rig.XXXX"); chmod 700 "$W"
case "${CAPTURE_PAGES:-all}" in pair) PART=pair ;; demo) PART=demo ;; cards) PART=cards ;; *) PART=all ;; esac
if [ $PART != demo ]; then
  # the server's files: the newest token beside this runner's own folder, and its authority
  for _ in $(seq "${RIG_WAIT:-120}"); do
    T=$(ls -t "$RUNNER_TEMP"/../../../*/_work/_temp/circles-rig/rig-token 2>/dev/null | head -1)
    # one that a server answers to: an earlier run may have left its own behind
    [ -n "$T" ] && printf 'header = "X-Rig-Token: %s"\n' "$(cat "$T")" | curl -fsS -m 10 -K - -o /dev/null http://127.0.0.1:28895/status 2>/dev/null && break
    T=; sleep 10
  done
  [ -n "$T" ] || { fail "no server to try the app against"; exit 1; }
  cp "$T" "$W/token"; cp "$(dirname "$T")/rig-ca.pem" "$W/ca.pem" || { fail "no authority beside the server's token"; exit 1; }
  trust_ca "$W/ca.pem" || { fail "the server's authority could not be added"; exit 1; }
  adb reverse tcp:28891 tcp:28891 >/dev/null
fi
# a newer build of the branch, put into the draft release while this runs: for the end of the run
if [ $PART = all ]; then
  export RIG_NEW_APK="$W/new.apk"
  ( T=$RIG_RELEASES; unset RIG_RELEASES
    name="emulator-apk-$(echo "$BRANCH" | tr -c 'a-zA-Z0-9\n' '-')"
    for _ in $(seq 60); do
      sleep 60
      aid=$(TOKEN=$T python3 -I "$HERE/drafts.py" asset "$name" 2>/dev/null) || continue
      curl -fsSL --retry 2 -H "Authorization: Bearer $T" -H 'Accept: application/octet-stream' \
        "https://api.github.com/repos/$GITHUB_REPOSITORY/releases/assets/$aid" -o "$W/part.apk" 2>/dev/null || continue
      cmp -s "$W/part.apk" "$APK" || { mv "$W/part.apk" "$RIG_NEW_APK"; echo "  a newer build is here"; break; }
    done ) & FETCH=$!
fi
unset RIG_RELEASES
adb shell setprop log.tag.SuslikTaps DEBUG
adb shell svc power stayon true
adb shell cmd alarm set-timezone Europe/Lisbon 2>/dev/null || adb shell setprop persist.sys.timezone Europe/Lisbon
adb shell locksettings set-pin 2580 >/dev/null
adb shell am force-stop "$PKG"; front
python3 -I "$HERE/rig.py" $PART "$PKG" "$OUT" "$W" || FAIL=1
kill "$LIVE" ${FETCH:-} 2>/dev/null; sleep 1
python3 -I "$HERE/rig.py" scrub "$PKG" "$OUT" "$W" || FAIL=1
rm -rf "$W"
exit $FAIL

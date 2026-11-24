#!/usr/bin/env bash
# How soon a new recording on this phone reaches the uploader (page token "uploads" in smoke.sh, demo mode).
# A WAV is written into Recordings/Voice Recorder and published in MediaStore (is_pending 1 -> 0, as a recorder does
# when it saves). The time to the uploader's first request ("upload request" in logcat, meetingsync-core) is
# measured on the device's clock. The demo's real watcher sends to a closed local port, so every request fails at
# once (nothing leaves the phone).
#   open:  the app stopped (am force-stop) while the recording is saved, then opened: time from the launch.
#   again: the same upload, now waiting in WorkManager's backoff after its failure, app stopped and opened again.
#   doze A-D: the app in the background, screen off, Doze forced; battery optimised (process alive / killed),
#   battery exemption, "Upload instantly". Time from the recording being published.
# Usage: upload-latency.sh <outdir>
set -u
OUT=$1
PKG=me.jagajaga.suslik
DIR="/sdcard/Recordings/Voice Recorder"
link() { adb shell am start -a android.intent.action.VIEW -d "'suslik://settings/$1'" $PKG >/dev/null; }
now_ms() { adb shell date +%s%3N | tr -d '\r'; }
home() { adb shell input keyevent 3; }
open_app() { adb shell monkey --pct-syskeys 0 -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null; }
wav() { # $1 = host path: 3 s of 16 kHz mono silence
  python3 - "$1" <<'PY'
import struct, sys
n = 16000 * 3
with open(sys.argv[1], "wb") as f:
    f.write(b"RIFF" + struct.pack("<I", 36 + n * 2) + b"WAVEfmt " + struct.pack("<IHHIIHH", 16, 1, 1, 16000, 32000, 2, 16))
    f.write(b"data" + struct.pack("<I", n * 2) + b"\0" * (n * 2))
PY
}
SEQ=0
FRESH=""
RESULTS=()
# Writes and publishes a recording; prints the device time it was published.
save_recording() {
  SEQ=$((SEQ + 1))
  local f="/tmp/latency-$SEQ.wav" name id
  wav "$f"
  name="Voice $(adb shell 'date +%y%m%d_%H%M%S' | tr -d '\r')_$SEQ.wav"
  # Written through the shell's FUSE view (as an app writes it): MediaStore gets a pending row ...
  adb push "$f" /data/local/tmp/rec.wav >/dev/null
  adb shell cp /data/local/tmp/rec.wav "'$DIR/$name'"
  sleep 1
  id=$(adb shell content query --uri content://media/external/audio/media --projection _id --where "\"_display_name='$name'\"" \
    | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1)
  # ... which is published (is_pending 0) the way a recorder does when it saves; else a scan publishes it.
  if [ -n "$id" ]; then adb shell content update --uri "content://media/external/audio/media/$id" --bind is_pending:i:0 2>&1 | head -1; fi
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "'file://$DIR/$name'" >/dev/null
  sleep 1
  adb shell content query --uri content://media/external/audio/media --projection relative_path:is_pending:mime_type:_size \
    --where "\"_display_name='$name'\"" | sed 's/^/  MediaStore: /' | head -2
}
# $1 = label, $2 = device ms to measure from, $3 = seconds to wait
measure() {
  local label=$1 t0=$2 limit=$3 line at secs
  line=""
  for _ in $(seq 1 $((limit * 2))); do
    # This recording's request: its age at the request ("N s after ... saved") is no more than the time since t0
    # (older uploads still retrying against the closed port log requests too).
    line=$(adb logcat -d -v epoch -s MeetingSync:I | awk -v t="$t0" -v fresh="$FRESH" '$1 * 1000 >= t && /upload request/ {
      for (i = 1; i <= NF; i++) if ($i == "request") age = $(i + 1)
      if (fresh == "" || age <= $1 - t / 1000 + 3) print }' | head -1)
    [ -n "$line" ] && break
    sleep 0.5
  done
  adb logcat -d -v epoch -s MeetingSync:I | awk -v t="$t0" '$1 * 1000 >= t && /wake:|scan \(|upload request/' \
    | awk -v t="$t0" '{ printf "  +%6.1f s  %s\n", $1 - t / 1000, substr($0, index($0, $6)) }' | head -12
  if [ -n "$line" ]; then
    at=$(echo "$line" | awk '{print $1}')
    secs=$(awk -v a="$at" -v t="$t0" 'BEGIN { printf "%.1f", a - t / 1000 }')
    echo "[$label] first upload request after ${secs} s"
    RESULTS+=("$label: ${secs} s")
  else
    echo "[$label] no upload request within ${limit} s"
    RESULTS+=("$label: none within ${limit} s")
  fi
}

adb shell pm grant $PKG android.permission.READ_MEDIA_AUDIO
adb shell mkdir -p "'$DIR'"
link demo-upload-watch; sleep 6
home; sleep 3

# open: the app is stopped while the recording is saved and sits there; then the owner opens the app.
adb shell am force-stop $PKG; sleep 2
save_recording
sleep 75 # older than the 60 s settle time, as a recording made a while ago
echo "process before opening: '$(adb shell pidof $PKG | tr -d '\r')'"
t0=$(now_ms); open_app
measure "open (app stopped, recording saved 75 s before)" "$t0" 30
sleep 10

# again: that upload failed (closed port) and waits in WorkManager's backoff; stop the app, open it again.
home; sleep 2; adb shell am force-stop $PKG; sleep 3
t0=$(now_ms); open_app
measure "again (upload in backoff, app stopped)" "$t0" 30
sleep 5

# In the background with the screen off and Doze forced (dumpsys deviceidle force-idle): time from the recording
# being published to the first request (it includes the 60 s settle time).
screen_off() { adb shell input keyevent 223; }
screen_on() { adb shell input keyevent 224; sleep 1; adb shell wm dismiss-keyguard 2>/dev/null; }
idle() { adb shell dumpsys battery unplug >/dev/null; adb shell dumpsys deviceidle force-idle | tr -d '\r'; }
unidle() { adb shell dumpsys deviceidle unforce >/dev/null; adb shell dumpsys battery reset >/dev/null; }
background() { # $1 = label, $2 = seconds
  local t0
  screen_off; idle
  t0=$(now_ms); save_recording # from before the write: an upper bound
  measure "$1" "$t0" "$2"
  unidle; screen_on
}
home; sleep 15
echo "standby bucket: $(adb shell am get-standby-bucket $PKG | tr -d '\r')"
FRESH=1 # from here on, a request counts only for the recording just saved
background "doze A: battery optimised, process alive" 120
# Android killing the cached process (root on the google_apis image; am kill refuses while work runs).
home; sleep 3; adb root >/dev/null 2>&1; sleep 4; adb wait-for-device; adb shell kill -9 "$(adb shell pidof $PKG | tr -d '\r')"
adb unroot >/dev/null 2>&1; sleep 4; adb wait-for-device; sleep 2
echo "process after kill: '$(adb shell pidof $PKG | tr -d '\r')'"
background "doze B: battery optimised, process killed" 120
adb shell dumpsys deviceidle whitelist +$PKG >/dev/null
open_app; sleep 8; home; sleep 10
background "doze C: battery exemption" 120
adb shell dumpsys deviceidle whitelist -$PKG >/dev/null
link demo-upload-watch-instant; sleep 5
home; sleep 8
adb shell cmd statusbar expand-notifications; sleep 2
adb exec-out screencap -p > "$OUT/uploads-instant-notification.png"
adb shell cmd statusbar collapse; sleep 1
background "doze D: Upload instantly, battery optimised" 120
link demo-upload-instant-off; sleep 2
link demo-upload-timeline; sleep 2
adb logcat -d -s Suslik:I | grep "upload timeline:" | tail -1 | sed 's/.*upload timeline: /timeline: /'
link uploads; sleep 4
adb exec-out screencap -p > "$OUT/uploads-sent-after-open.png"
home

echo "upload latency (opening the app -> first upload request):"
for r in "${RESULTS[@]}"; do echo "  $r"; done
printf '%s\n' "${RESULTS[@]}" > "$OUT/upload-latency.txt"

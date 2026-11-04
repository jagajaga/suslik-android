#!/usr/bin/env bash
# How soon a new recording on this phone reaches the uploader (page token "uploads" in smoke.sh, demo mode).
# A WAV is written into Recordings/Voice Recorder and published in MediaStore (is_pending 1 -> 0, as a recorder does
# when it saves). The time to the uploader's first request ("upload request" in logcat, meetingsync-core) is
# measured on the device's clock. The demo's real watcher sends to a closed local port, so every request fails at
# once (nothing leaves the phone).
#   open:  the app stopped (am force-stop) while the recording is saved, then opened: time from the launch.
#   again: the same upload, now waiting in WorkManager's backoff after its failure, app stopped and opened again.
# Usage: upload-latency.sh <outdir>
set -u
OUT=$1
PKG=me.jagajaga.suslik
DIR="/sdcard/Recordings/Voice Recorder"
link() { adb shell am start -a android.intent.action.VIEW -d "'suslik://settings/$1'" $PKG >/dev/null; }
now_ms() { adb shell date +%s%3N | tr -d '\r'; }
home() { adb shell input keyevent 3; }
open_app() { adb shell monkey -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null; }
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
RESULTS=()
# Writes and publishes a recording; prints the device time it was published.
save_recording() {
  SEQ=$((SEQ + 1))
  local f="/tmp/latency-$SEQ.wav" name
  wav "$f"
  name="Voice $(adb shell 'date +%y%m%d_%H%M%S' | tr -d '\r')_$SEQ.wav"
  adb push "$f" /data/local/tmp/rec.wav >/dev/null
  adb shell cp /data/local/tmp/rec.wav "'$DIR/$name'"
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "'file://$DIR/$name'" >/dev/null
  sleep 2
  # A row the shell created through FUSE stays pending: publish it the way a recorder does on save.
  adb shell content update --uri content://media/external/audio/media --bind is_pending:i:0 --where "\"_display_name='$name'\"" 2>&1 | head -2
  adb shell content query --uri content://media/external/audio/media --projection relative_path:is_pending:mime_type:_size \
    --where "\"_display_name='$name'\"" | sed 's/^/  MediaStore: /' | head -2 >&2
}
# $1 = label, $2 = device ms to measure from, $3 = seconds to wait
measure() {
  local label=$1 t0=$2 limit=$3 line at secs
  line=""
  for _ in $(seq 1 $((limit * 2))); do
    line=$(adb logcat -d -v epoch -s MeetingSync:I | awk -v t="$t0" '$1 * 1000 >= t && /upload request/' | head -1)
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
link demo-upload-timeline; sleep 2
adb logcat -d -s Suslik:I | grep "upload timeline:" | tail -1 | sed 's/.*upload timeline: /timeline: /'
link uploads; sleep 4
adb exec-out screencap -p > "$OUT/uploads-sent-after-open.png"
home

echo "upload latency (opening the app -> first upload request):"
for r in "${RESULTS[@]}"; do echo "  $r"; done
printf '%s\n' "${RESULTS[@]}" > "$OUT/upload-latency.txt"

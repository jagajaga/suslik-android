# Sourced by smoke.sh (needs adb, ui, dump, tap, fail, OUT, HERE, PKG; the demo signed in).
#
# A sent photo must show its picture (owner, 11-03, 11-15, 11-16, 11-22: "I sent the picture again and
# it's not showing"; each time a tall empty bubble of the right size). sent_photo <WxH> <density> <theme> <route> sends
# the owner's kind of file, a 1440x3120 JPEG screenshot of about 1 MB named with spaces (sent-photo.jpg), through the
# real UI and reads the bubble's pixels at every moment the owner can look at it:
#   sending      right after Send, while it uploads (the phone's own copy)
#   sent         after the server confirmed it (the bubble becomes the server's message)
#   reopened     after leaving the chat and opening it again
#   client       after Telegram X restarts its TDLib client in the same process
#   restarted    after the app process is killed and started again
#   reconnected  after the live connection dropped in the background and came back (catch-up)
# Routes: paste (clipboard + the field's Paste, as from the screenshot toolbar), keyboard (a keyboard's screenshot
# suggestion, commitContent). Both copy into the app's cache and put the picture into the composer; its Send is a real tap.
# Every check: the app logs where the newest sent photo is (demo-photo-where), a raw screencap, photo-check.py.
# Prints "sent photo <pass> <moment>: ok|FAILED …" and calls fail on any miss.

SP_NAME="Screenshot_20261121_190814_Telegram Beta.jpg"

sp_push() {
  # A fresh copy each pass, into the app's own files folder: the app reads no other app's pictures (no storage
  # permission), so the demo link adds it to the phone's Screenshots itself (newest first) and hands that over.
  local dir="/sdcard/Android/data/$PKG/files/sent-photo"
  adb shell "rm -rf '$dir'; mkdir -p '$dir'" >/dev/null 2>&1
  adb push "$HERE/sent-photo.jpg" "$dir/$SP_NAME" >/dev/null || return 1
  adb shell ls "'$dir/$SP_NAME'" >/dev/null 2>&1
}

# "id l t r b clear top bottom sending=… receiver=… file=… local=…" of the newest sent photo, or nothing.
sp_where() {
  local n0 line
  n0=$(adb logcat -d -s Suslik:I | grep -c "sent photo: " || true)
  adb shell am start -a android.intent.action.VIEW -d "'suslik://settings/demo-photo-where'" $PKG >/dev/null
  for _ in 1 2 3 4 5 6; do
    sleep 0.7
    line=$(adb logcat -d -s Suslik:I | grep "sent photo: " | tail -n +$((n0 + 1)) | grep -v "screenshot\|keyboard" | tail -1 | sed 's/.*sent photo: //')
    [ -n "$line" ] && { echo "$line"; return 0; }
  done
  return 1
}

# sp_look <pass> <moment> [deadline seconds]: the bubble shows the sent picture (retries until the deadline: the first
# decode of a 1440x3120 JPEG takes a moment on the CI emulator). With "sending" as the moment the bubble must still be
# sending when it passes.
sp_look() {
  local pass=$1 moment=$2 deadline=$(( $(date +%s) + ${3:-12} )) w w2 res raw="$OUT/.sp.raw" last=""
  while :; do
    w=$(sp_where)
    adb exec-out screencap > "$raw"
    w2=$(sp_where)
    # The same place before and after the screenshot (the list did not move); the flags are from the first reading (the
    # screenshot was taken after it): a send can be confirmed in between on the slow emulator.
    if [ -n "$w" ] && [ "$(echo "$w" | cut -d' ' -f2-8)" = "$(echo "$w2" | cut -d' ' -f2-8)" ]; then
      set -- $w
      # id l t r b clear top bottom flags…
      if [ "$2" != none ] && [ "$#" -ge 8 ]; then
        res=$(python3 "$HERE/photo-check.py" "$raw" "$2" "$3" "$4" "$5" "$7" "$8")
        if [ $? -eq 0 ]; then
          case "$moment" in
            *sending) echo "$w" | grep -q "sending=true" || { fail "sent photo $pass $moment: confirmed before the picture was seen while sending [$w]"; adb exec-out screencap -p > "$OUT/sent-photo-$pass-$moment.png"; return 1; } ;;
            # After confirmation the bubble must be the server's message, not the sending one.
            *) if echo "$w" | grep -q "sending=true"; then last="still sending [$w]"; sleep 1; [ "$(date +%s)" -lt "$deadline" ] && continue; fail "sent photo $pass $moment: never confirmed [$w]"; return 1; fi ;;
          esac
          echo "sent photo $pass $moment: ok — $res [$w]"
          adb exec-out screencap -p > "$OUT/sent-photo-$pass-$moment.png"
          return 0
        fi
        last="$res [$w]"
      else
        last="no sent photo on screen [$w]"
      fi
    else
      last="the list moved or no geometry [${w:-none}]"
    fi
    if [ "$(date +%s)" -ge "$deadline" ]; then
      adb exec-out screencap -p > "$OUT/sent-photo-$pass-$moment.png"
      fail "sent photo $pass $moment: the bubble does not show the sent picture — $last"
      adb logcat -d -s Suslik:I | grep -E "media send|sent copy|file [0-9]+:|sent photo|image read|live stream|catch-up" | tail -16 | sed "s/^/sent photo $pass log: /"
      # An input that waited 5 s is an ANR, and headless that kills the app: say so instead of "no chat open" later.
      adb logcat -d | grep -E "ANR in $PKG|Killing [0-9]+:$PKG" | tail -4 | sed "s/^/sent photo $pass ANR: /"
      return 1
    fi
    sleep 1
  done
}

sp_open_chat() { adb shell am start -a android.intent.action.VIEW -d "'suslik://settings/demo-sent-photo-chat'" $PKG >/dev/null; sleep "${1:-6}"; }

sp_kb_down() { adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent 4; sleep 1; }; true; }

# sent_photo <WxH> <density> <theme> <route>
sent_photo() {
  local size=$1 density=$2 theme=$3 route=$4 pass W H xy="" i
  pass="${size%%x*}-$theme-$route"
  adb shell wm size "$size"; adb shell wm density "$density"; sleep 2
  adb shell am start -a android.intent.action.VIEW -d "'suslik://settings/theme-$theme'" $PKG >/dev/null; sleep 3
  read -r W H < <(adb shell wm size | tail -1 | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p')
  sp_push || { fail "sent photo $pass: the screenshot did not reach the phone"; return 1; }
  # The first open after a cold start can land before the chat list is there: open again until the field shows.
  for i in 1 2 3 4; do
    sp_open_chat 7
    dump "$OUT/.sp.xml"
    xy=$(ui "$OUT/.sp.xml" edit 0) && break
    adb shell input keyevent 4; sleep 2
  done
  [ -n "$xy" ] || { adb exec-out screencap -p > "$OUT/sent-photo-$pass-0-nochat.png"; fail "sent photo $pass: no message field"; return 1; }
  # The route, then the picture in the composer (a row above the field, ui/SusPaste: "attach: 1 into the composer") and
  # the composer's own Send, which sends it with the field's text as one message. The field must have the focus for a
  # keyboard's commitContent: tapped again and retried when nothing came.
  local tries n0 got=""
  for tries in 1 2 3; do
    adb shell input tap $xy; sleep 2
    n0=$(adb logcat -d -s Suslik:I | grep -c "attach: [0-9]* into the composer" || true)
    case "$route" in
      paste)
        adb shell am start -a android.intent.action.VIEW -d "'suslik://settings/demo-sent-photo-clip'" $PKG >/dev/null; sleep 2
        # The field's own Paste (the keyboard's Paste key / the system menu's Paste end in the same call).
        adb shell input keyevent 279 ;;
      keyboard)
        adb shell am start -a android.intent.action.VIEW -d "'suslik://settings/demo-sent-photo-keyboard'" $PKG >/dev/null ;;
    esac
    for i in 1 2 3 4 5 6; do
      sleep 2
      got=$(adb logcat -d -s Suslik:I | grep "attach: [0-9]* into the composer" | tail -n +$((n0 + 1)) | tail -1)
      [ -n "$got" ] && break
    done
    [ -n "$got" ] && break
    echo "sent photo $pass: nothing reached the composer after the $route (try $tries)"
    sp_kb_down; dump "$OUT/.sp.xml"; xy=$(ui "$OUT/.sp.xml" edit 0) || { sp_open_chat 6; dump "$OUT/.sp.xml"; xy=$(ui "$OUT/.sp.xml" edit 0); }
  done
  [ -n "$got" ] || { adb exec-out screencap -p > "$OUT/sent-photo-$pass-0-nopreview.png"; fail "sent photo $pass: the $route put nothing into the composer"; return 1; }
  sleep 2; sp_kb_down
  adb exec-out screencap -p > "$OUT/sent-photo-$pass-0-composer.png"
  dump "$OUT/.sp.xml"
  local sxy
  sxy=$(ui "$OUT/.sp.xml" send) || { fail "sent photo $pass: no Send in the composer with the picture"; return 1; }
  adb shell input tap $sxy
  sleep 1.5; sp_kb_down
  # The demo keeps the photo sending for 20 s (demo-sent-photo-chat): look for up to 16 of them (9 was shorter than
  # the CI emulator's multi-second frames; a send confirmed first still fails, it never passes by waiting).
  sp_look "$pass" 1-sending 16
  sp_look "$pass" 2-sent 30
  adb shell input keyevent 4; sleep 3
  sp_open_chat 6
  sp_look "$pass" 3-reopened 12
  adb shell am start -a android.intent.action.VIEW -d "'suslik://settings/demo-photo-restart'" $PKG >/dev/null; sleep 10
  sp_open_chat 8
  sp_look "$pass" 4-client 15
  adb shell am force-stop $PKG; sleep 2
  adb shell monkey --pct-syskeys 0 -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 15
  adb shell am start -a android.intent.action.VIEW -d "'suslik://settings/glass-keep'" $PKG >/dev/null; sleep 1
  sp_open_chat 8
  sp_look "$pass" 5-restarted 20
  adb shell am start -a android.intent.action.VIEW -d "'suslik://settings/demo-sent-photo-pause'" $PKG >/dev/null; sleep 1
  adb shell input keyevent 3; sleep 6
  adb shell monkey --pct-syskeys 0 -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 8
  sp_open_chat 6
  sp_look "$pass" 6-reconnected 15
  adb logcat -d -s Suslik:I | grep -E "live stream (paused|back)" | tail -2 | sed "s/^/sent photo $pass: /"
}

# One of the four passes (1-4): each width with each theme, each route twice. The launch gate deals them out to
# emulators side by side (smoke.sh's SUSLIK_GATE_PARTS photo1..photo4).
sent_photo_pass() {
  case "$1" in
    1) sent_photo 1080x2400 420 light paste ;;
    2) sent_photo 1080x2400 420 night keyboard ;;
    3) sent_photo 720x1600 320 light keyboard ;;
    4) sent_photo 720x1600 320 night paste ;;
  esac
}

# The whole check: both widths, both themes, both routes.
sent_photo_all() {
  local n
  for n in 1 2 3 4; do sent_photo_pass "$n"; done
  adb shell wm size reset; adb shell wm density reset; sleep 2
}

# Sourced by smoke.sh (demo mode, page token "resume"): a reply that lands while the app is away must show in the open
# chat when the app comes back (sus CatchUp). Uses smoke.sh's helpers (shot, front, front_link, fail) and the demo's
# links suslik://settings/demo-resume-wait|stream|hidden (FakeBackend pauses its live stream 2 s after the app leaves, as the
# gateway client does with Google push, so every event in between is lost).
#
# wait:   send, Home before the bot starts (it answers 20 s later), come back after 30 s.
# stream: send, Home once the reply is streaming, so the stream is cut mid-reply; come back after 30 s.
# screen: send, screen off before the bot starts, screen on after 30 s.
# hidden: no send; once the stream is paused the demo server hides the chat's newest bot reply with no event (as the
#         gateway's merge-duplicates did, #10); back in front, the catch-up must take it off the open chat.
# The shot before leaving is a bare screencap: smoke.sh's shot waits for UI dumps (10-20 s on the CI emulator).
# Each: a shot right after sending and one 6 s after coming back; logcat lines of the pause and the catch-up.
resume_log() { adb logcat -d -s Suslik:I | grep -E "live stream (paused|back)|catch-up chat=|bot message |demo: message " | tail -n +$(( ${1:-0} + 1 )); }
# The log without the run of streaming deltas: first and last "bot message" line of each run, the rest as is.
resume_summary() { resume_log "$1" | awk '/bot message/ { if (!inrun) { print; n=0 } inrun=1; n++; last=$0; next } { if (inrun && n > 1) print last; inrun=0; print } END { if (inrun && n > 1) print last }'; }
resume_count() { adb logcat -d -s Suslik:I | grep -cE "live stream (paused|back)|catch-up chat=|bot message |demo: message "; }
for size in "1080x2400 420" "720x1600 320"; do
  set -- $size
  adb shell wm size "$1"; adb shell wm density "$2"; sleep 3
  front_link settings/theme-light; sleep 3
  for mode in wait stream screen hidden; do
    R="resume-${1%%x*}-$mode"
    link=wait; [ "$mode" = stream ] && link=stream; [ "$mode" = hidden ] && link=hidden
    mark=$(resume_count)
    front_link "settings/demo-resume-$link"; sleep 5
    if [ "$mode" = stream ]; then
      for _ in $(seq 1 30); do resume_log "$mark" | grep -q "streaming=true" && break; sleep 0.5; done
    fi
    adb exec-out screencap -p > "$OUT/$R-1-sent.png"; echo "shot $R-1-sent"
    if [ "$mode" = screen ]; then adb shell input keyevent 26; else adb shell input keyevent 3; fi
    sleep 30
    if [ "$mode" = screen ]; then
      adb shell input keyevent 224; sleep 1; adb shell wm dismiss-keyguard; sleep 1
    else
      front
    fi
    sleep 6
    shot "$R-2-back"
    echo "resume $R:"; resume_summary "$mark" | sed 's/^/  /'
    resume_log "$mark" | grep -q "live stream paused" || echo "::warning::resume $R: the demo stream was not paused (the case was not exercised)"
    if [ "$mode" = hidden ]; then
      resume_log "$mark" | grep -q "demo: message .* hidden on the server" || echo "::warning::resume $R: the demo server hid nothing (the case was not exercised)"
      resume_log "$mark" | grep -q "catch-up chat=.*: 1 gone on the server" || fail "resume $R: the reply hidden on the server stayed after coming back"
    else
      resume_log "$mark" | grep -q "catch-up chat=.*applied=[1-9]" || fail "resume $R: nothing caught up after coming back"
    fi
    adb shell input keyevent 4; sleep 2
  done
done
adb shell wm size reset; adb shell wm density reset; sleep 2

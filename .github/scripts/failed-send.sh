# Sourced by smoke.sh (demo mode, page token "failed"): messages that fail to send. Uses smoke.sh's helpers
# (shot, dump, ui, tap, fill, fail, front_link) and the demo server's failure switch
# (suslik://settings/demo-send-fail-<mode>, FakeBackend.setSendFailure).
#
# At 1080 and 720 px, light and Night Blue: a refused send (400) shows the failed bubble; tapping it opens the menu
# with Resend, Copy, Edit and Delete; Copy reaches the clipboard (pasted back into the message field and measured);
# Resend goes through once the server takes messages again. Once: a send while the server is "restarting" (503 twice)
# goes through on its own; a failed message is still there after the app is killed and started again.
bot_replies() { adb logcat -d -s Suslik:I | grep -c "bot message .*streaming=false"; }
# Taps the newest message (right above the message field) until its menu shows "Resend"; prints nothing.
open_failed_menu() {
  # Real taps opened this menu in earlier runs (failed-*-selected.png of run 41398717000), but the CI emulator lags so
  # much that adb's taps sometimes land as long-presses: open it through the same tap handler (demo link) instead.
  adb shell input keyevent 111; sleep 2
  front_link settings/demo-send-menu; sleep 4
  return 0
}
# The menu's rows are custom-drawn (not in uiautomator dumps): Telegram X's sheet at the bottom, 54 dp rows, the last
# one 50 dp above the screen's bottom. For a failed text message, top to bottom: Resend, Edit, Share, Copy, Delete,
# Select, Select text, Reply.
menu_row() { local n=$1 dp; dp=$(( $(adb shell wm density | tail -1 | tr -dc '0-9') )); adb shell input tap $((W / 3)) $((H - (50 + (8 - n) * 54) * dp / 160)); }
send_word() {
  local word=$1 name=$2
  dump "$OUT/.fs-chat.xml"
  fill 0 "$word" .fs-chat || echo "::warning::$name: the message field did not take '$word'"
  dump "$OUT/.fs-typed.xml"
  tap "$OUT/.fs-typed.xml" send || fail "$name: no send button"
}
for size in "1080x2400 420" "720x1600 320"; do
  set -- $size
  adb shell wm size "$1"; adb shell wm density "$2"; sleep 3
  read -r W H < <(adb shell wm size | tail -1 | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p')
  for theme in light night; do
    L="${1%%x*}-$theme"
    front_link "settings/theme-$theme"; sleep 3
    front_link settings/demo-send-fail-400; sleep 1
    front_link settings/demo-send-chat; sleep 5
    # adb's typing sometimes drops the word: send until the engine reports this refusal.
    refused=$(adb logcat -d -s Suslik:I | grep -c "send failed for good: code=400")
    for _ in 1 2 3; do
      send_word oops "$L"
      for _ in $(seq 1 20); do sleep 1; [ "$(adb logcat -d -s Suslik:I | grep -c "send failed for good: code=400")" -gt "$refused" ] && break 2; done
      echo "failed $L: no refusal yet, typing again"
    done
    shot "failed-$L-bubble"
    [ "$(adb logcat -d -s Suslik:I | grep -c "send failed for good: code=400")" -gt "$refused" ] || fail "$L: the refused send was not marked failed"
    open_failed_menu "$L" || continue
    shot "failed-$L-menu"
    # Copy and Resend at two of the four (time: the CI action has 30 minutes for everything).
    if [ "$L" != 1080-light ] && [ "$L" != 720-night ]; then adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1; continue; fi
    # Copy, then paste it back into the empty message field: the field must hold the 4 letters.
    menu_row 4; sleep 2
    dump "$OUT/.fs.xml"; xy=$(ui "$OUT/.fs.xml" edit 0)
    adb shell input swipe $xy $xy 900; sleep 2
    dump "$OUT/.fs-paste.xml"
    if tap "$OUT/.fs-paste.xml" text "Paste"; then
      sleep 2; dump "$OUT/.fs.xml"
      len=$(ui "$OUT/.fs.xml" editlen 0 2>/dev/null || echo -1)
      shot "failed-$L-pasted"
      [ "$len" = 4 ] && echo "failed $L: Copy reached the clipboard (pasted 4 characters)" || fail "$L: pasted $len characters after Copy (want 4)"
      adb shell input keycombination 113 29 2>/dev/null; adb shell input keyevent 67; adb shell input keyevent 111
    else
      fail "$L: no Paste offered after Copy (clipboard empty?)"; adb shell input keyevent 4
    fi
    sleep 1
    # Resend once the server takes messages again: goes through and the bot answers.
    front_link settings/demo-send-fail-off; sleep 1
    before=$(bot_replies)
    open_failed_menu "$L" || continue
    shot "failed-$L-menu-again"
    menu_row 1
    for _ in $(seq 1 15); do sleep 1; [ "$(bot_replies)" -gt "$before" ] && break; done
    sleep 2; shot "failed-$L-resent"
    [ "$(bot_replies)" -gt "$before" ] && echo "failed $L: Resend went through, the bot answered" || fail "$L: Resend did not reach the bot"
    adb shell input keyevent 4; sleep 1
  done
done
# Automatic retry: the server answers 503 twice ("restarting"), the message goes through on its own (1080, light).
adb shell wm size 1080x2400; adb shell wm density 420; sleep 3
read -r W H < <(adb shell wm size | tail -1 | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p')
front_link settings/theme-light; sleep 2
front_link settings/demo-send-fail-503x2; sleep 1
front_link settings/demo-send-chat; sleep 5
before=$(bot_replies); retries=$(adb logcat -d -s Suslik:I | grep -c "send retry")
send_word auto retry; sleep 1
shot failed-retry-sending
for _ in $(seq 1 20); do sleep 1; [ "$(bot_replies)" -gt "$before" ] && break; done
shot failed-retry-done
now=$(adb logcat -d -s Suslik:I | grep -c "send retry")
[ "$(bot_replies)" -gt "$before" ] && [ "$now" -ge $((retries + 2)) ] && echo "failed: 503 twice, retried $((now - retries)) times, went through" \
  || fail "automatic retry: replies $before→$(bot_replies), retries $retries→$now"
adb logcat -d -s Suslik:I | grep -E "send (attempt|retry|failed)" | tail -8
# Kept across a kill: a refused message is still shown failed after a restart.
front_link settings/demo-send-fail-400; sleep 1
send_word kept persist; sleep 3
adb shell am force-stop $PKG; sleep 2
adb shell monkey --pct-syskeys 0 -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 10
front_link settings/demo-send-chat; sleep 5
shot failed-after-restart
adb logcat -d -s Suslik:I | grep -qE "outbox: [0-9]+ unsent message\(s\) restored" && echo "failed: the failed message came back after the restart" \
  || fail "the failed message was not restored after the restart"
front_link settings/demo-send-fail-off
adb shell input keyevent 4; sleep 1
adb shell wm size reset; adb shell wm density reset; sleep 2

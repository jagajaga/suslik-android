# Sourced by smoke.sh (demo mode, page token "links"): links open the right chat (feature deeplinks, sus OpenOrder,
# ui/SusLinks, ui/SusOpenNotice). Uses smoke.sh's helpers (shot, dump, ui, tap, fail, front_link) and the demo's links
# suslik://settings/demo-open-late|typed|wait, demo-tap-later, demo-notify-chat|unsent, demo-leave. At 1080 px, light.
# The app's own log says what each link did ("link CHAT: waits|route|chats|notice", "open chat: moved|notice").
#
# 1. Cold start: a chat notification's tap (it carries its sign-in) on a fresh process opens its chat.
# 2. A link that comes while a screen is still moving (animations on) waits and opens; it isn't lost.
# 3. The kept "Reply not sent" tap after leaving the demo and signing in again (a new sign-in) opens the chat list.
# 4. A late Inbox answer (1.7 s after a notification's tap) leaves him in his chat with "Week plan is ready · Open";
#    Open goes there.
# 5. Typing on the soft keyboard (the keyboard's own window: no touch reaches the app) makes an answer late.
# 6. The activity recreated while an answer is on its way: the answer still opens, in the new one.
# 7. A notification's tap while the voice recorder is open waits for it, and past its time becomes the notice.
links_n() { adb logcat -d -s Suslik:I | grep -c "$1"; }
# Waits up to $3 s for more than $2 lines saying $1.
links_wait() { local i; for i in $(seq 1 "$3"); do [ "$(links_n "$1")" -gt "$2" ] && return 0; sleep 1; done; return 1; }
# Taps the notification saying $1 in the shade ($2: the shot's name).
# Android bundles the app's notifications (with "Suslik connected") into a group: a tap on a collapsed group only
# expands it, so its count chip (the first "2") is tapped first.
links_shade_tap() {
  adb shell cmd statusbar expand-notifications; sleep 3
  shot "$2"
  tap "$OUT/$2.xml" exact "2" && { sleep 2; shot "$2-open"; cp "$OUT/$2-open.xml" "$OUT/$2.xml"; }
  tap "$OUT/$2.xml" text "$1" && return 0
  adb shell cmd statusbar collapse; return 1
}
adb shell wm size 1080x2400; adb shell wm density 420; sleep 3
read -r W H < <(adb shell wm size | tail -1 | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p')
front_link settings/theme-light; sleep 3
adb shell pm grant $PKG android.permission.RECORD_AUDIO 2>/dev/null || true

# 1. Cold start from a notification's tap.
front_link chats; sleep 2
front_link settings/demo-notify-chat; sleep 3
adb shell input keyevent 3; sleep 2
adb shell cmd statusbar expand-notifications; sleep 3; shot links-1-shown; adb shell cmd statusbar collapse; sleep 1
pid=$(adb shell pidof $PKG | tr -d '\r')
[ -n "$pid" ] && adb shell su 0 kill -9 "$pid"; sleep 3
[ -z "$(adb shell pidof $PKG | tr -d '\r')" ] || echo "links 1: the connection service started the process again; the activity starts fresh"
n=$(links_n "link CHAT: route")
if links_shade_tap "Answer 1: Company A" links-1-shade; then
  links_wait "link CHAT: route" "$n" 30 && echo "links 1: a cold start opened the notification's chat" || fail "links 1: the notification's chat did not open on a cold start"
  sleep 3; shot links-1-cold-start
else
  fail "links 1: no Chat A notification in the shade"; adb shell input keyevent 4
fi

# 2. A link during a navigation animation: the second link comes ~0.1 s after the first started moving.
adb shell settings put global animator_duration_scale 1; adb shell settings put global transition_animation_scale 1
front_link chats; sleep 3
w=$(links_n "link CHAT: waits"); n=$(links_n "link CHAT: route")
adb shell "am start -a android.intent.action.VIEW -d suslik://settings/demo-chat $PKG >/dev/null; am start -a android.intent.action.VIEW -d suslik://chat/101 $PKG >/dev/null"
links_wait "link CHAT: route" "$n" 10 && echo "links 2: the link during the animation opened" || fail "links 2: a link during a navigation animation was lost"
[ "$(links_n "link CHAT: waits")" -gt "$w" ] && echo "links 2: it waited for the animation" || echo "::warning::links 2: the link did not have to wait (the animation was already over)"
sleep 2; shot links-2-during-animation
adb shell settings put global animator_duration_scale 0; adb shell settings put global transition_animation_scale 0

# 3. "Reply not sent" of the first sign-in, tapped after a second one.
front_link chats; sleep 2
front_link settings/demo-notify-unsent; sleep 2
front_link settings/demo-leave; sleep 5
shot links-3-signed-out
adb shell am start -a android.intent.action.VIEW -d "suslik://demo-sign-in" $PKG >/dev/null; sleep 10
shot links-3-signed-in
n=$(links_n "link CHAT: chats")
if links_shade_tap "Reply not sent" links-3-shade; then
  links_wait "link CHAT: chats" "$n" 15 && echo "links 3: an earlier sign-in's tap opened the chat list" || fail "links 3: the earlier sign-in's tap did not open the chat list"
  sleep 2; shot links-3-other-sign-in
else
  fail "links 3: no \"Reply not sent\" in the shade"; adb shell input keyevent 4
fi

# 4. A late Inbox answer: the notice, and its Open.
front_link chats; sleep 2
n=$(links_n "open chat: notice"); moved=$(links_n "open chat: moved")
front_link settings/demo-open-late
links_wait "open chat: notice" "$n" 10 || fail "links 4: the late answer offered nothing"
sleep 1; shot links-4-notice
grep -q 'Week plan is ready' "$OUT/links-4-notice.xml" && echo "links 4: \"Week plan is ready\" offered" || fail "links 4: no \"Week plan is ready\" on screen"
[ "$(links_n "open chat: moved")" -gt "$moved" ] && fail "links 4: the late answer moved him"
r=$(links_n "link CHAT: route")
tap "$OUT/links-4-notice.xml" exact "open" && links_wait "link CHAT: route" "$r" 10 && echo "links 4: Open opened the chat" || fail "links 4: Open did not open the chat"
sleep 2; shot links-4-opened

# 5. Soft-keyboard typing makes an answer late (taps on the keyboard's window never reach the app's onUserInteraction).
# The field is tapped before the Inbox tap's ticket (3 s after the link), the keyboard's keys after it.
front_link settings/demo-send-chat; sleep 3
dump "$OUT/.links-5.xml"; xy=$(ui "$OUT/.links-5.xml" edit 0 2>/dev/null || true)
moved=$(links_n "open chat: moved"); n=$(links_n "open chat: notice")
front_link settings/demo-open-typed; sleep 0.5
[ -n "$xy" ] && adb shell input tap $xy
sleep 4
if [ -n "$xy" ] && adb shell dumpsys input_method | grep -q "mInputShown=true"; then
  for x in 3 5 7; do adb shell input tap $((W * x / 10)) $((H * 86 / 100)); sleep 0.4; done
  links_wait "open chat: notice" "$n" 12 && echo "links 5: typing made the answer late" || fail "links 5: typing on the keyboard did not make the answer late"
  [ "$(links_n "open chat: moved")" -gt "$moved" ] && fail "links 5: the answer moved him while he typed"
  dump "$OUT/.links-5b.xml"; echo "links 5: the field holds $(ui "$OUT/.links-5b.xml" editlen 0 2>/dev/null || echo ?) characters"
  shot links-5-typed
else
  echo "::warning::links 5: no soft keyboard came up (not exercised)"; sleep 8
fi
adb shell input keyevent 111; adb shell input keyevent 4; sleep 1

# 6. The activity recreated while the answer is on its way (a font size change): it opens in the new one.
front_link chats; sleep 2
moved=$(links_n "open chat: moved")
front_link settings/demo-open-wait; sleep 1
adb shell settings put system font_scale 1.15
links_wait "open chat: moved" "$moved" 12 && echo "links 6: the answer opened in the recreated activity" || fail "links 6: the answer was lost when the activity was recreated"
sleep 2; shot links-6-recreated
adb shell settings put system font_scale 1.0; sleep 3

# 7. A notification's tap while the recorder is open: it waits, and the recorder closing 5 s later makes it a notice.
front_link settings/demo-send-chat; sleep 3
dump "$OUT/.links-7.xml"
xy=$(ui "$OUT/.links-7.xml" edit 0 2>/dev/null || true)
if [ -n "$xy" ]; then
  y=${xy#* }; dp=$(( $(adb shell wm density | tail -1 | tr -dc '0-9') ))
  w=$(links_n "link CHAT: waits"); n=$(links_n "link CHAT: notice")
  front_link settings/demo-tap-later; sleep 0.5
  adb shell input swipe $((W - 28 * dp / 160)) "$y" $((W - 28 * dp / 160)) "$y" 5000
  sleep 1
  if [ "$(links_n "link CHAT: waits")" -gt "$w" ]; then
    links_wait "link CHAT: notice" "$n" 8 && echo "links 7: the tap held by the recorder became a notice" || fail "links 7: the tap held by the recorder did not become a notice"
  else
    echo "::warning::links 7: the tap did not wait (the recorder was not open when it came; not exercised)"
  fi
  shot links-7-recorder
else
  echo "::warning::links 7: no message field (not exercised)"
fi
adb shell input keyevent 4; sleep 1
adb shell wm size reset; adb shell wm density reset; sleep 2

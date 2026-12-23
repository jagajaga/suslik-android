#!/usr/bin/env bash
# Installs the APK on the running emulator and drives it end to end, recording screenshots,
# UI dumps and logcat into <outdir>. Usage: smoke.sh <apk> <outdir>
#   With SUSLIK_TEST_SERVER + SUSLIK_TEST_PASSWORD + SUSLIK_TEST_TOTP: signs in to that disposable test server (the app has no
#   built-in server) with the TEST account, creates a chat, sends "ping" and waits for the bot's reply.
#   Without them: signs in to the built-in offline demo ("demo" server).
set -u
APK=$1; OUT=$2
mkdir -p "$OUT"
HERE=$(cd "$(dirname "$0")" && pwd)
PKG=${SUSLIK_PKG:-me.jagajaga.suslik}   # Suslik Exp (experimental's APK): me.jagajaga.suslik.exp
FAIL=0
ui() { python3 "$HERE/ui.py" "$@"; }
# Bring the app back to the front (stray back presses must not leave us tapping the launcher).
# --pct-syskeys 0: the arm64 emulator (pixel_6, no hardware keys) makes monkey abort with "SYS_KEYS has no physical
# keys" before it launches anything unless system keys are off.
front() { adb shell monkey --pct-syskeys 0 -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 3; }
# A fresh UI dump or none: a failed "uiautomator dump" (a screen that never goes idle, e.g. a glass animation) left the
# previous /sdcard/ui.xml, and checks read a stale screen (the side menu "did not open" with the menu open on the
# screenshot, 2026-11-08). The old files go first, and a dump is retried up to 3 times.
dump() {
  local i
  rm -f "$1"
  for i in 1 2 3; do
    adb shell rm -f /sdcard/ui.xml >/dev/null 2>&1
    timeout 25 adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    timeout 15 adb pull /sdcard/ui.xml "$1" >/dev/null 2>&1 && [ -s "$1" ] && return 0
    sleep 1
  done
  rm -f "$1"; return 1
}
# The emulator's own apps (launcher) sometimes show "isn't responding"; answer "Wait".
calm() {
  for _ in 1 2 3; do
    dump "$OUT/.calm.xml"
    # A dialog of the app itself (anything with a lone OK button): accept it.
    if ui "$OUT/.calm.xml" text "Caution" >/dev/null 2>&1 && xy=$(ui "$OUT/.calm.xml" text "OK"); then
      adb shell input tap $xy; echo "dismissed an app dialog"; sleep 1; continue
    fi
    if ui "$OUT/.calm.xml" text "isn't responding" >/dev/null 2>&1; then
      xy=$(ui "$OUT/.calm.xml" text "Wait") && adb shell input tap $xy && echo "dismissed a system ANR dialog"
      sleep 1
    else
      return 0
    fi
  done
}
# Until a sheet's, alert's or the drawer's blurred backdrop is in (GlassBackdrop.Snapshot): it copies the window when the
# sheet opens, blurs the copy off the main thread and fades it in, and a screenshot landing before that shows the plain
# dim or a half-faded blur (the circles captures, 2026-12-14). The app logs "backdrop <id>: copying", then "in" on the
# frame after the copy is drawn fully faded in ("none" when the copy failed, "dropped" when the sheet went first);
# this waits while the newest copy is still "copying", up to 10 s.
backdrop_in() {
  local i st
  for ((i = 0; i < ${BACKDROP_TRIES:-40}; i++)); do
    st=$(adb logcat -d -s SusGlass:I 2>/dev/null | awk '{ sub(/\r$/, "") } / backdrop [0-9a-f]+: /{ split($0, a, " backdrop "); split(a[2], b, ": "); last[b[1]] = b[2]; if (b[2] == "copying") newest = b[1] }
      END { if (newest != "") print last[newest] }')
    [ "$st" = copying ] || { [ "$st" = none ] && echo "::warning::a sheet's backdrop was not blurred (PixelCopy failed): the shot has the plain dim"; return 0; }
    sleep 0.25
  done
  echo "::warning::a sheet's blurred backdrop never came in (10 s): the shot may have the plain dim"
}
# A screenshot of the finished screen: every capture goes through this, not a bare screencap (but the frames of an
# animation, grabbed as fast as screencap goes, and the launcher at the end).
cap() { backdrop_in; adb exec-out screencap -p > "$1"; }
shot() { sleep 0.5; calm; cap "$OUT/$1.png"; dump "$OUT/$1.xml"; echo "shot $1"; }
tap() { local xy; xy=$(ui "$@") || { echo "::warning::not found on screen: $*"; return 1; }; adb shell input tap $xy; }
fail() { echo "::error::$1"; FAIL=1; }
# The device adb reaches must be the emulator this job started (SUSLIK_AVD, .github/scripts/emulator-slot.sh). The
# host's runners once shared one port and adb server, and a gate drove another job's emulator, which that job
# force-stopped, reinstalled and killed under it (2026-11-25). Checked before the first step and after the last.
own_emulator() {
  [ -n "${SUSLIK_AVD:-}" ] || return 0
  local got
  got=$(adb emu avd name 2>/dev/null | head -1 | tr -d '\r')
  [ "$got" = "$SUSLIK_AVD" ] && return 0
  echo "::error::$1: adb (${ANDROID_SERIAL:-no serial}, server ${ANDROID_ADB_SERVER_PORT:-5037}) reaches AVD '${got:-none}', not this job's $SUSLIK_AVD: another job's emulator, or none"
  return 1
}
own_emulator "before the smoke" || exit 1
trap 'rc=$?; own_emulator "after the smoke" || rc=1; exit $rc' EXIT

# Let the freshly booted emulator settle before the app starts and hide background ANR dialogs.
# The launcher stays enabled: disabling it crashed SystemUI (OverviewProxyService NPE on the package change), which
# then restarted for minutes, failing UI dumps and stealing input during sign-in.
adb shell settings put global window_animation_scale 0 2>/dev/null
adb shell settings put secure anr_show_background 0 2>/dev/null
adb shell settings put global hide_error_dialogs 1 2>/dev/null
# Settled = up for 45 s (a cold boot finishes at about 25 s, then the launcher and system services keep starting). A
# boot from the slot's snapshot (emulator-slot.sh), taken after that, is settled at once.
for _ in $(seq 1 30); do
  up=$(adb shell cut -d. -f1 /proc/uptime 2>/dev/null | tr -d '\r')
  [ "${up:-0}" -ge 45 ] 2>/dev/null && break
  sleep 2
done
echo "emulator up for ${up:-?} s"
calm
adb logcat -c
# Continuous capture: survives a hang or an emulator crash later in the run.
adb logcat -v time > "$OUT/logcat-live.txt" 2>&1 &
# A clean install, as on a fresh AVD: a snapshot boot must not inherit an earlier run's app or data.
adb uninstall $PKG >/dev/null 2>&1 || true
adb install -r "$APK" || exit 1
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell monkey --pct-syskeys 0 -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null
# The sign-in screen is up when its first field is (up to 30 s; the shot shows whatever is there after).
for _ in $(seq 1 10); do sleep 2; dump "$OUT/.start.xml" && ui "$OUT/.start.xml" edit 0 >/dev/null 2>&1 && break; done
shot 01-login

# Fields in screen order: server, username, password, code.
fill() {
  # Types into the idx-th field and checks the length (adb drops characters on a busy
  # emulator); types in small chunks and retries until the field holds the whole text.
  local idx=$1 text=$2 dump=$3 attempt len chunk i
  for attempt in 1 2 3 4; do
    tap "$OUT/$dump.xml" edit "$idx" || return 1
    sleep 1
    adb shell input keycombination 113 29 2>/dev/null; adb shell input keyevent 67
    for ((i = 0; i < ${#text}; i += 4)); do
      chunk=${text:i:4}
      adb shell input text "$chunk"; sleep 0.3
    done
    sleep 1
    dump "$OUT/.fill.xml"
    len=$(ui "$OUT/.fill.xml" editlen "$idx" 2>/dev/null || echo -1)
    [ "$len" = "${#text}" ] && return 0
    echo "field $idx has $len of ${#text} characters, retyping"
  done
  return 1
}
if [ -n "${SUSLIK_TEST_PASSWORD:-}" ]; then
  MODE=gateway
  [ -n "${SUSLIK_TEST_SERVER:-}" ] || { echo "::error::gateway mode needs SUSLIK_TEST_SERVER (the app has no built-in server)"; exit 1; }
  case " ${CAPTURE_PAGES:-} " in *" pair "*) echo "::warning::the pair page runs against the demo server only: skipped in gateway mode" ;; esac
  fill 0 "$SUSLIK_TEST_SERVER" 01-login
  fill 1 "${SUSLIK_TEST_USERNAME:-}" 01-login
  fill 2 "$SUSLIK_TEST_PASSWORD" 01-login
  fill 3 "000000" 01-login
  adb shell input keyevent 111
  shot 02-filled
  DONE_XY=$(ui "$OUT/02-filled.xml" done)
  # The code goes in last, right before Done: screenshots take long enough for it to expire.
  while [ $(( $(date +%s) % 30 )) -gt 20 ]; do sleep 1; done
  fill 3 "$(python3 "$HERE/totp.py")" 01-login
  adb shell input keyevent 111
  [ -n "$DONE_XY" ] && adb shell input tap $DONE_XY
else
  MODE=demo
  # "pair" in the page list: sign in with the demo's setup codes (feature: auth.pair) instead of suslik://demo-sign-in.
  case " ${CAPTURE_PAGES:-} " in *" pair "*) PAIR=1 ;; *) PAIR="" ;; esac
fi
if [ "$MODE" = demo ] && [ -n "$PAIR" ]; then
  # Setup links (feature: auth.pair) against the demo server: FakeBackend.DEMO_PAIR_CODE signs in, BUSY2345 is rate
  # limited, any other code is invalid. Opened links ask first ("Connect this phone to …?"); the answer shows as a red
  # row under the hint. At 1080 and 720 px; then a cold start signs in, and the run goes on as the signed-in demo.
  # The landing page's own hand-off (intent:// through Chrome) needs Chrome, which CI's image lacks: the same links are
  # started for the app's package instead.
  plink() { adb shell am start -a android.intent.action.VIEW -d "'$1'" "${@:2}" $PKG >/dev/null; sleep 2; calm; }
  # Polls the screen (up to 60 s) for: ui.py's arguments ("text <s>", "exact <s>") or "!edit" (no field on screen).
  pwait() {
    local n
    for ((n = 0; n < 20; n++)); do
      dump "$OUT/.pair.xml"
      if [ "$1" = "!edit" ]; then
        [ -s "$OUT/.pair.xml" ] && ! ui "$OUT/.pair.xml" edit 0 >/dev/null 2>&1 && return 0
      else
        ui "$OUT/.pair.xml" "$@" >/dev/null 2>&1 && return 0
      fi
      sleep 2
    done
    return 1
  }
  # The confirm is an options sheet, which the UI dump misses: the sign-in screen logs its text ("menus info|…") and
  # where its rows are ("menus option|Connect|x1|y1|x2|y2|…"), then "menus options end" (ViewController.showOptions).
  pslog() { adb logcat -d -s Suslik:I | grep -E "menus (info|option|options end)" | sed 's/^.*menus /menus /'; }
  psheets() { pslog | grep -c "^menus options end" || true; }
  # Waits (up to 60 s) for a sheet after $1 earlier ones whose text is $2; its lines go to $OUT/.sheet.
  psheet() {
    local n
    for ((n = 0; n < 30; n++)); do
      if [ "$(psheets)" -gt "$1" ]; then
        pslog | awk -v k="$1" '/^menus options end/ { c++; next } c == k' > "$OUT/.sheet"
        grep -qxF "menus info|$2" "$OUT/.sheet" && return 0
        echo "pair: a sheet, not \"$2\": $(tr '\n' ' ' < "$OUT/.sheet")"; return 1
      fi
      sleep 2
    done
    return 1
  }
  # Taps a row of the sheet in $OUT/.sheet.
  psheet_tap() {
    local xy
    xy=$(awk -F'|' -v t="$1" '$1 == "menus option" && $2 == t { print int(($3 + $5) / 2), int(($4 + $6) / 2); exit }' "$OUT/.sheet")
    [ -n "$xy" ] && adb shell input tap $xy
  }
  # $1 width, $2 link, $3 host it names, $4 text the result shows, $5 result shot, [$6 confirm shot].
  pair_try() {
    local b; b=$(psheets)
    plink "$2"
    psheet "$b" "Connect this phone to $3?" || { fail "pair ($1): no confirm for $2"; return 1; }
    [ -n "${6:-}" ] && shot "$6"
    psheet_tap Connect || { fail "pair ($1): no Connect on the confirm"; return 1; }
    pwait text "$4" || { fail "pair ($1): no \"$4\" after $2"; shot "$5"; return 1; }
    shot "$5"
  }
  adb logcat -G 16M 2>/dev/null
  # The sign-in screen logs its sheets only while this page runs (SusDemo.pairChecks, kept across the force-stops).
  # Only adb may turn it on (DemoLinkSource): the same link with a referrer extra, as a web page's intent:// link can
  # add, is refused.
  plink "suslik://demo-pair-checks/on" --es android.intent.extra.REFERRER_NAME android-app://com.android.shell; sleep 1
  adb logcat -d -s Suslik:I | grep -q "demo pair checks: refused" || fail "pair: a link with a referrer extra was not refused"
  adb logcat -d -s Suslik:I | grep -q "demo pair checks: true" && fail "pair: a link with a referrer extra turned the sheet log on"
  plink "suslik://demo-pair-checks/on"; sleep 1
  adb logcat -d -s Suslik:I | grep -q "demo pair checks: true" || fail "pair: suslik://demo-pair-checks/on did not turn the sheet log on"
  for size in "1080x2400 420" "720x1600 320"; do
    set -- $size; PW=${1%%x*}
    adb shell wm size "$1"; adb shell wm density "$2"; sleep 3
    # A fresh sign-in screen at each width (no error row left from the last one).
    adb shell am force-stop $PKG; sleep 2; front
    pwait text "Open the setup page's code" || fail "pair ($PW): no setup-code hint on the sign-in screen"
    shot "pair-$PW-1-login"
    pair_try "$PW" "suslik://pair?server=demo&code=WRNG2345" demo "didn't work" "pair-$PW-3-invalid" "pair-$PW-2-confirm"
    pair_try "$PW" "suslik://pair?server=demo&code=BUSY2345" demo "Wait 2 min" "pair-$PW-4-limited"
    pair_try "$PW" "suslik://pair?server=https%3A%2F%2Foffline.invalid&code=AB2C3D4E" offline.invalid \
      "Can't reach offline.invalid" "pair-$PW-5-offline"
    # What the landing page hands over: the app link, and the landing link itself (plink starts each for the app's package).
    b=$(psheets); plink "suslik://pair?server=demo&code=WRNG2345"
    if psheet "$b" "Connect this phone to demo?"; then adb shell input keyevent 4; sleep 2
    else fail "pair ($PW): the app link for the package did not reach the confirm"; fi
    b=$(psheets); plink "https://203-0-113-7.sslip.io/pair?code=WRNG2345"
    if psheet "$b" "Connect this phone to 203-0-113-7.sslip.io?"; then shot "pair-$PW-6-landing"; adb shell input keyevent 4; sleep 2
    else fail "pair ($PW): the landing link did not reach the confirm"; shot "pair-$PW-6-landing"; fi
  done
  # Cold start: a setup link that starts the app signed out signs in.
  adb shell am force-stop $PKG; sleep 2
  b=$(psheets); plink "suslik://pair?server=demo&code=DEMA2345"
  signed=""
  # signed in = the chat list shows (a blank or crashed screen also has no field)
  if psheet "$b" "Connect this phone to demo?" && psheet_tap Connect && pwait "!edit" && pwait firstrow; then signed=1; fi
  shot pair-7-chats
  [ -n "$signed" ] || fail "pair: the setup link did not sign in"
  plink "suslik://demo-pair-checks/off"
  adb shell wm size reset; adb shell wm density reset; sleep 3
elif [ "$MODE" = demo ]; then
  # No typing: adb text input on the CI emulator drops and reorders characters (characters went missing from the server
  # address, "demo" was appended to it). suslik://demo-sign-in fills the demo account on the sign-in screen and
  # presses Done; the sign-in screen is gone when it worked (no EditText left on screen).
  signed=""
  for attempt in 1 2 3 4 5; do
    adb shell am start -a android.intent.action.VIEW -d "suslik://demo-sign-in" $PKG >/dev/null
    # Up to 8 s for the sign-in screen to go, looked at every 2 s.
    for _ in 1 2 3 4; do
      sleep 2
      dump "$OUT/.signin.xml"
      if [ -s "$OUT/.signin.xml" ] && ! ui "$OUT/.signin.xml" edit 0 >/dev/null 2>&1; then signed=1; break; fi
    done
    [ -n "$signed" ] && break
    echo "demo sign-in attempt $attempt: still on the sign-in screen"; calm; front
  done
  shot 02-filled
  [ -n "$signed" ] || fail "demo sign-in did not leave the sign-in screen"
fi
# The chat list: up to 20 s for its first row (the gate's own check below waits longer before it fails).
for _ in $(seq 1 10); do sleep 2; dump "$OUT/.list.xml" && ui "$OUT/.list.xml" firstrow >/dev/null 2>&1 && break; done
shot 03-chats
if [ -n "${SUSLIK_GATE:-}" ]; then
  # A check retries its UI dump: on the busy emulator one dump in a while comes back empty or stale.
  # For up to 3 minutes: it ends as soon as the row shows, and a hung screen never shows it, so that still fails.
  SEEN_TRIES=12; SEEN_WAIT=15
  seen() { local name=$1; shift; for ((n = 0; n < SEEN_TRIES; n++)); do ui "$OUT/$name.xml" "$@" >/dev/null 2>&1 && return 0; sleep $SEEN_WAIT; calm; cap "$OUT/$name.png"; dump "$OUT/$name.xml"; done; return 1; }
  # Publish gate (ci.yml): the app must reach the chat list and open a chat, without an ANR or a crash.
  # 0.29.1.46563 hung on start (blank screen) and was published anyway: version.json now waits for this.
  seen 03-chats firstrow || fail "gate: no chat list after sign-in (blank or hung screen)"
  # SUSLIK_GATE_PARTS: the parts this emulator runs (ci.yml deals them out to emulators side by side); unset: all of
  # them, one after the other. Every part starts from the signed-in chat list above.
  GATE_PARTS=" ${SUSLIK_GATE_PARTS:-launch photo1 photo2 photo3 photo4 offline1 offline2} "
  part() { case "$GATE_PARTS" in *" $1 "*) return 0 ;; esac; return 1; }
  for p in $GATE_PARTS; do case "$p" in launch|photo[1-4]|offline[12]) ;; *) echo "::error::unknown gate part: $p"; exit 1 ;; esac; done
  echo "gate parts:$GATE_PARTS"
  # The cold starts measure the host as much as the app once the CI build server is oversubscribed: on spike, 7 Dec, a
  # 1-minute load of 140 on 20 cores, the emulator up in 190 s instead of 68 and every cold start 2-3x its budget, while
  # the same commits passed on a quiet host. The box runs at most three emulators now (ci-slot.sh in ci.yml), but the
  # load of its other jobs remains; waiting for it to drop did not help (still 6 per core after 8 minutes). So on a host
  # over QUIET_LOAD per core the cold-start budgets grow with the load, by at most OFF_SCALE_MAX, and the run says so:
  # 14.4 s worst, below the 15 s a screen takes when it waits for the network, so that still fails. (From #7.)
  QUIET_LOAD=${QUIET_LOAD:-1.5}; OFF_SCALE_MAX=${OFF_SCALE_MAX:-1.8}
  loaded_host() {
    local load scale
    load=$(awk -v n="$(nproc)" '{ printf "%.2f", $1 / n }' /proc/loadavg)
    echo "host: load $load per core"
    awk -v l="$load" -v q="$QUIET_LOAD" 'BEGIN { exit !(l > q) }' || return 0
    scale=$(awk -v l="$load" -v q="$QUIET_LOAD" -v m="$OFF_SCALE_MAX" 'BEGIN { s = l / q; if (s > m) s = m; printf "%.2f", s }')
    OFF_BUDGET_MS=$(awk -v b="${OFF_BUDGET_MS:-8000}" -v s="$scale" 'BEGIN { printf "%d", b * s }')
    OFF_MEDIAN_MS=$(awk -v b="${OFF_MEDIAN_MS:-4000}" -v s="$scale" 'BEGIN { printf "%d", b * s }')
    export OFF_BUDGET_MS OFF_MEDIAN_MS
    echo "::warning::the CI host is loaded ($load per core): cold-start budgets x$scale (${OFF_BUDGET_MS} ms, median ${OFF_MEDIAN_MS} ms)"
  }
  if part offline1 || part offline2; then loaded_host; fi
  if part launch; then
  # No Telegram X promo sheet over the first open (UpstreamPromos: "Folders are here!" covered Settings, 2026-11-28).
  # The chat list offers its sheets once connected, so look a few seconds after the list shows: any open popup layer
  # (sheets, menus, alerts) in the activity's view tree fails.
  sleep 5
  if adb shell dumpsys activity top | grep -q 'PopupLayout'; then shot 03-popup; fail "gate: a sheet is open over the first chat list (a Telegram X promo?)"; fi
  tap "$OUT/03-chats.xml" firstrow; sleep 6
  shot 04-chat
  seen 04-chat edit 0 || fail "gate: the first chat did not open (no message field)"
  adb shell input keyevent 4; sleep 3
  shot 05-chats-again
  seen 05-chats-again firstrow || fail "gate: no chat list after leaving the chat"
  adb logcat -d > "$OUT/logcat.txt"
  grep -E "ANR in $PKG" "$OUT/logcat.txt" && fail "gate: the app did not respond (ANR)"
  if grep -A2 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -q "Process: $PKG"; then fail "gate: the app crashed"; grep -A30 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -A30 "Process: $PKG" | head -40; fi
  # Second start with the frosted bar forced on (the emulator's slow first frame trips the 2 s startup watchdog,
  # which turns the bar off): the bar's own start path has to pass too.
  adb shell am start -a android.intent.action.VIEW -d "suslik://settings/glass-keep" $PKG >/dev/null; sleep 2
  adb shell am force-stop $PKG; sleep 2
  adb shell monkey --pct-syskeys 0 -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null; sleep 20
  shot 06-restart-glass
  seen 06-restart-glass firstrow || fail "gate: no chat list after a restart with the frosted bar on"
  tap "$OUT/06-restart-glass.xml" firstrow; sleep 6
  shot 07-chat-glass
  seen 07-chat-glass edit 0 || fail "gate: the first chat did not open with the frosted bar on"
  adb logcat -d > "$OUT/logcat.txt"
  grep -E "ANR in $PKG" "$OUT/logcat.txt" && fail "gate: the app did not respond (ANR) with the frosted bar on"
  if grep -A2 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -q "Process: $PKG"; then fail "gate: the app crashed with the frosted bar on"; fi
  grep -h "SusGlass" "$OUT/logcat.txt" | tail -20
  fi
  # A sent photo shows its picture (owner's report 5 times, last 2026-11-22): sent through the real UI at 1080 and 720,
  # light and night, read from the screen's pixels while sending, sent, reopened, after a client restart, an app
  # restart and a reconnect (sent-photo.sh).
  . "$HERE/sent-photo.sh"
  if part photo1 || part photo2 || part photo3 || part photo4; then
    for n in 1 2 3 4; do part "photo$n" && sent_photo_pass "$n"; done
    adb shell wm size reset; adb shell wm density reset; sleep 2
    adb logcat -d > "$OUT/logcat.txt"
    if grep -A2 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -q "Process: $PKG"; then fail "gate: the app crashed while sending a photo"; grep -A30 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -A30 "Process: $PKG" | head -40; fi
  fi
  # Offline first (feature cache.offline): every main screen from the phone's copy with the network down (fails at
  # once / hangs until the timeout), with the one freshness indicator, within the cold-start budget (offline.sh).
  . "$HERE/offline.sh"
  front() { adb shell monkey --pct-syskeys 0 -p $PKG -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 3; }
  front_link() { adb shell am start -a android.intent.action.VIEW -d "'suslik://$1'" $PKG >/dev/null; }
  # Its screens in two halves (offline.sh's OFF_PAGES): offline1 the first OFF_SPLIT, offline2 the rest.
  if part offline1 && part offline2; then offline_gate
  elif part offline1; then offline_gate 1 "$OFF_SPLIT"
  elif part offline2; then offline_gate $((OFF_SPLIT + 1)) 99
  fi
  if part offline1 || part offline2; then
    adb logcat -d > "$OUT/logcat.txt"
    if grep -A2 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -q "Process: $PKG"; then fail "gate: the app crashed in the offline checks"; grep -A30 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -A30 "Process: $PKG" | head -40; fi
  fi
  echo "gate finished (fail=$FAIL)"
  exit $FAIL
fi
if [ "$MODE" = gateway ] && [ "${CAPTURE_PAGES:-}" = live-widget ]; then
  # The live gateway's newest chat holds a real widget (a throwaway account asked the real bot for a sudoku, before this
  # run). Nothing in the page reports here: the screenshots are the evidence, with real taps on the board.
  front() { :; }
  adb logcat -c
  tap "$OUT/03-chats.xml" firstrow; sleep 25
  live_at() { adb shell am start -a android.intent.action.VIEW -d "'suslik://settings/demo-widget-where'" $PKG >/dev/null; sleep 1.5; adb logcat -d -s SusWidget:I > "$OUT/live-log.txt"; grep 'page at' "$OUT/live-log.txt" | tail -1; }
  shot live-1-chat
  L=$(live_at); echo "live: $L; $(grep -c 'page created' "$OUT/live-log.txt") pages created"
  read -r PX PY PW PH < <(echo "$L" | sed -n 's/.*page at \(-\?[0-9]*\) \(-\?[0-9]*\) \([0-9]*\) \([0-9]*\).*/\1 \2 \3 \4/p')
  if [ -n "${PH:-}" ]; then
    adb shell input tap $((PX + PW / 2)) $((PY + PH / 2)); sleep 2; shot live-2-tapped
    adb shell input swipe $((PX + PW / 2)) $((PY + PH * 3 / 4)) $((PX + PW / 2)) $((PY + PH / 4)) 700; sleep 2; shot live-3-dragged
    adb shell input tap $((PX + PW - 58)) $((PY - 58)); sleep 5; shot live-4-full
    adb shell input keyevent 4; sleep 3; shot live-5-back
  else
    fail "live: no page on the live gateway's widget"
  fi
  adb logcat -d > "$OUT/logcat.txt"
  exit $FAIL
fi
if [ "$MODE" = demo ]; then
  # Every native screen, by deep link: <width>/<theme>/<page>.png.
  front_link() { adb shell am start -a android.intent.action.VIEW -d "'suslik://$1'" "${PKG:-me.jagajaga.suslik}" >/dev/null; }
  # Finding a file in Files (owner: "in files make sort, search etc"), on the open Files list: a real tap on
  # the Kind chip opens Telegram X's radio sheet; Sort by (the header ⋮'s sheet); sort by name orders the list; kind +
  # sender + date chips narrow it and show their values; search finds a name and a chat at once and the boarding pass
  # by the text inside it (the demo's find); then everything back to newest first and no filters. $1: capture prefix.
  files_find() {
    local FF=$1 l n0 xy
    flf() { adb logcat -d -s Suslik:I | grep "files $1" | tail -n +$((${2:-0} + 1)) | tail -1 | sed "s/.*files //"; }
    flc() { adb logcat -d -s Suslik:I | grep -c "files $1" || true; }
    front_link settings/demo-files-set-clear; sleep 3
    dump "$OUT/.fi.xml"; n0=$(flc "chip type pick")
    xy=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" chip Kind) && adb shell input tap $xy; sleep 3
    [ "$(flc "chip type pick")" -gt "${n0:-0}" ] && echo "files: a tap on Kind opened its sheet" || fail "files ($FF): a tap on the Kind chip did nothing"
    shot "$FF-13-kind-sheet"; adb shell input keyevent 4; sleep 2
    front_link settings/demo-files-set-sheet=sort; sleep 3; shot "$FF-14-sort-sheet"; adb shell input keyevent 4; sleep 2
    n0=$(flc "all:")
    front_link settings/demo-files-set-sort=name; sleep 4
    l=$(flf "all:" "$n0")
    names=$(echo "${l%% || *}" | tr '|' '\n' | sed 's/ @.*//; s/^ *//' | grep -v '^$')
    # The app's order (core/FileQuery.natural): case and ё folded, digit runs by value.
    sorted=$(echo "$names" | python3 -c 'import sys,re
k=lambda s:[(48,int(t)) if t.isdigit() else (ord(t),0) for t in re.findall(r"\d+|\D",s.lower().replace("ё","е"))]
print("\n".join(sorted(sys.stdin.read().splitlines(),key=k)))')
    if [ -n "$names" ] && [ "$names" = "$sorted" ] && echo "$l" | grep -q 'sort=name'; then echo "files: sorted by name ($(echo "$names" | head -3 | tr '\n' ',')…)"; else fail "files ($FF): not sorted by name (${l:-nothing})"; fi
    dump "$OUT/.fi.xml"; shot "$FF-15-by-name"
    front_link settings/demo-files-set-sort=newest; sleep 2
    front_link settings/demo-files-set-type=pdf; sleep 2; front_link settings/demo-files-set-from=bot; sleep 2
    n0=$(flc "pdf:"); front_link settings/demo-files-set-date=month; sleep 4
    l=$(flf "pdf:" "$n0")
    if echo "$l" | grep -q 'from=bot date=month' && ! echo "${l%% || *}" | tr '|' '\n' | grep '@' | grep -viq '\.pdf @'; then echo "files: PDF + from Suslik + this month ($l)"; else fail "files ($FF): the chips did not combine (${l:-nothing})"; fi
    dump "$OUT/.fi.xml"; shot "$FF-16-chips"
    front_link settings/demo-files-set-clear; sleep 3
    n0=$(flc "all:"); front_link "settings/demo-files-set-q=varmond"; sleep 6
    l=$(flf "all:" "$n0"); case "$l" in *"Trip to Varmond"*"q=varmond"*) echo "files: varmond matched names and the chat (${l:0:160}…)" ;; *) fail "files ($FF): search 'varmond' gave (${l:-nothing})" ;; esac
    dump "$OUT/.fi.xml"; shot "$FF-17-search-names"
    n0=$(flc "all:"); front_link "settings/demo-files-set-q=seat%2012A"; sleep 6
    l=$(adb logcat -d -s Suslik:I | grep "files all:" | tail -n +$((n0 + 1)) | grep "server=" | tail -1 | sed "s/.*files //")
    case "$l" in *boarding-pass.pdf*«*12A*»*) echo "files: the boarding pass found by what is in it ($l)" ;; *) fail "files ($FF): 'seat 12A' did not find the boarding pass by its text (${l:-nothing})" ;; esac
    dump "$OUT/.fi.xml"; shot "$FF-18-search-content"
    adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 2
    front_link settings/demo-files-set-clear; sleep 2
  }
  # Swipe-to-reply as a finger does it: on the topmost whole bot message (where the app says it is, demo-reply-where),
  # 85 % to 30 % of its width in 450 ms. The app logs what it did (demo only): "message swipe" (started), "message swipe
  # released" (let go past the threshold), "reply bar: <id>". One retry, as a warning: on this emulator an adb swipe
  # sometimes reaches the app as a tap (no move at all: the message menu, or nothing on a bubble-less message's margin).
  # Returns 0 once a reply bar opened. $1: the capture's name.
  susnav() { adb logcat -d -s SusNav:I | grep -E "message swipe|reply bar" | sed 's/.*SusNav *: //'; }
  reply_swipe() {
    local try before said g x1 y1 x2 y2
    for try in 1 2; do
      before=$(adb logcat -d -s Suslik:I | grep -c "reply geometry: in " || true)
      front_link settings/demo-reply-where; sleep 4
      g=""; [ "$(adb logcat -d -s Suslik:I | grep -c "reply geometry: in " || true)" -gt "$before" ] && g=$(adb logcat -d -s Suslik:I | grep "reply geometry: in " | tail -1 | sed 's/.*reply geometry: in //')
      read -r _ x1 y1 x2 y2 <<< "$g"
      [ -n "${y2:-}" ] || { echo "$1 swipe $try: no whole bot message on screen"; return 1; }
      before=$(susnav | wc -l)
      adb shell input swipe $(( x1 + (x2 - x1) * 85 / 100 )) $(( (y1 + y2) / 2 )) $(( x1 + (x2 - x1) * 30 / 100 )) $(( (y1 + y2) / 2 )) 450; sleep 2
      said=$(susnav | tail -n +$((before + 1)) | tr '\n' ';')
      echo "$1 swipe $try at y=$(( (y1 + y2) / 2 )): ${said:-nothing}"
      case "$said" in *"reply bar"*) return 0 ;; esac
      [ "$try" = 2 ] && return 1
      echo "::warning::$1: swipe $try opened no reply bar (app: ${said:-nothing}), swiping again"
      shot "$1-swipe-miss"
      # Back closes a message menu or selection; with neither it leaves the chat, so then the chat is opened again.
      adb shell input keyevent 4; sleep 2
      dump "$OUT/.swp.xml"; grep -q 'id/msg_input' "$OUT/.swp.xml" || { front_link settings/demo-surface-chat; sleep 8; }
    done
  }
  # Widgets (widget-where.py): the WebView isn't in a UI dump, so the app logs where the live page is and the demo page
  # logs what it holds. These are real taps and drags, and the checks read the board the page itself reports. Waits poll
  # that report, with limits: the build server's software emulator is about 20x slower than a phone.
  if [ -n "${SUSLIK_SLOW:-}" ]; then W_POLL=60; W_DRAG=1500; W_NAP=4; else W_POLL=30; W_DRAG=1500; W_NAP=1; fi # a shorter drag reaches the app as one late move on this emulator
  # Until the app has answered this request (a new "page" line), not just for a while: a late answer read as "no page".
  widget_look() {
    local n0 n i
    n0=$(adb logcat -d -s SusWidget:I | grep -c 'I SusWidget: page \(at\|none\)\|SusWidget( *[0-9]*): page \(at\|none\)')
    front_link settings/demo-widget-where
    for i in 1 2 3 4 5 6 7 8 9 10; do
      sleep 1; adb logcat -d -s SusWidget:I > "$OUT/.wl.txt"
      n=$(grep -c 'I SusWidget: page \(at\|none\)\|SusWidget( *[0-9]*): page \(at\|none\)' "$OUT/.wl.txt"); [ "$n" -gt "$n0" ] && return 0
    done
  }
  wu() { WU_HEIGHT=${WH:-0} WU_BOTTOM=$WBOTTOM python3 "$HERE/widget-where.py" "$OUT/.wl.txt" "$@"; }
  WBOTTOM=100000
  widget_screen() { local w h; read -r w h < <(adb shell wm size | tail -1 | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p'); WBOTTOM=$((h * 9 / 10)); WH=$h; WW=$w; }
  # Drags the chat (never the live page: a drag that starts there is the page's) by its largest strip of chat on screen:
  # above the card or below it. $1 down: content moves down (older messages come); up: back towards the newest.
  widget_chat_drag() {
    local px py pw ph rest top=300 bottom=$WBOTTOM a1 a2 b1 b2 y1 y2
    if read -r px py pw ph rest < <(wu at); then
      a1=$top; a2=$((py - 20)); b1=$((py + ph + 20)); b2=$bottom
      if [ $((a2 - a1)) -ge $((b2 - b1)) ]; then y1=$a1; y2=$a2; else y1=$b1; y2=$b2; fi
      [ $y2 -gt $y1 ] || { y1=$top; y2=$top; }
    else y1=$top; y2=$bottom; fi
    if [ "$1" = down ]; then adb shell input swipe $((WW / 2)) $((y1 + 10)) $((WW / 2)) $((WH - 260)) "$W_DRAG"
    else adb shell input swipe $((WW / 2)) $((y2 - 10)) $((WW / 2)) 290 "$W_DRAG"; fi
    sleep $((W_NAP * 2)); widget_look
  }
  # Moves the chat up, by what is above the card, until the composer no longer covers what we need.
  widget_chat_up() {
    local px py pw ph rest y1
    read -r px py pw ph rest < <(wu at) || return 1
    y1=$((py - 200)); [ $y1 -lt 320 ] && y1=320
    adb shell input swipe $((WW / 2)) $y1 $((WW / 2)) $((y1 - WH / 5 > 280 ? y1 - WH / 5 : 280)) "$W_DRAG"; sleep $((W_NAP * 2)); widget_look
  }
  # Guest-side capture (root in this image): it sees every interface, which the emulator's -tcpdump does not after Wi-Fi.
  guest_pcap_start() { adb shell "su 0 sh -c 'nohup tcpdump -i any -n -s 256 -U -w /data/local/tmp/guest.pcap >/dev/null 2>&1 &'" 2>/dev/null; sleep 2; adb shell "su 0 pidof tcpdump" | tr -d '\r' | grep -q . && echo "guest capture on" || echo "::warning::no tcpdump in the guest"; }
  guest_pcap_stop() {
    adb shell "ping -c 1 -W 2 control-$RANDOM$RANDOM.suslik-canary.example.com" >/dev/null 2>&1; sleep 2 # the control: a name this capture must see, new each time (a cached one asks nobody)
    adb shell "su 0 pkill -INT tcpdump" 2>/dev/null; sleep 2; adb shell "su 0 cat /data/local/tmp/guest.pcap" > "$1" 2>/dev/null; ls -l "$1"
    python3 "$HERE/widget-pcap.py" "$1" | cut -c1-600; case "${PIPESTATUS[0]}" in 0) ;; 1) fail "a DNS name of the probe left the phone ($1)" ;; *) fail "the guest capture saw no control name ($1)" ;; esac
  }
  # The screen only: the page isn't in a UI dump, and a dump takes a minute on the slow emulator.
  wshot() { cap "$OUT/$1.png"; echo "shot $1"; }
  # Until page $1 is live and reporting.
  widget_wait() { local i; for ((i = 0; i < W_POLL; i++)); do widget_look; [ "$(wu at | cut -d' ' -f6)" = "$1" ] && wu cells >/dev/null && return 0; grep -q 'widget renderer gone' "$OUT/.wl.txt" && { echo "::warning::the widget's renderer crashed"; return 1; }; sleep "$W_NAP"; done; return 1; }
  # Starts the canary with its control heard, or fails: its silence must mean something. Sets CANARY.
  canary_up() {
    python3 "$HERE/widget-canary.py" "$1" & CANARY=$!
    sleep 1
    adb shell svc wifi enable 2>/dev/null; adb shell svc data enable 2>/dev/null
    for _ in 1 2 3 4 5 6 7 8 9 10; do
      adb shell "echo 'GET /control-from-shell HTTP/1.0

' | nc -w 3 10.0.2.2 8765" >/dev/null 2>&1
      grep -q control-from-shell "$1" && break
      sleep 6
    done
  }
  # Until the demo page says done or its renderer is gone, then what it and the canary got. $2 name.
  probe_verdict() {
    local log=$1 name=$2
    echo "== $name: $(grep -c 'SUSPROBE blocked' "$log") blocked, $(grep -c 'SUSPROBE LEAK' "$log") leaks, renderer gone $(grep -c 'widget renderer gone' "$log")"; grep 'SUSPROBE LEAK\|SUSPROBE done' "$log" | cut -c1-150
    echo "== canary:"; cat "$3"
    grep -q 'SUSPROBE LEAK' "$log" && fail "$name: a way out of the sandbox"
    grep -q 'control-from-shell' "$3" || fail "$name: the canary heard no control, so its silence proves nothing"
    grep -v 'control-from-shell' "$3" | grep -q . && fail "$name: the canary heard the page"
  }
  # Drags inside the live page by $1 px (positive: the page's content moves up).
  widget_drag() {
    local px py pw ph rest x y1 y2
    read -r px py pw ph rest < <(wu at) || return 1
    x=$((px + pw / 2))
    if [ "$1" -ge 0 ]; then y1=$((py + ph * 9 / 10)); y2=$((y1 - $1)); [ $y2 -lt $((py + 10)) ] && y2=$((py + 10))
    else y1=$((py + ph / 10)); y2=$((y1 - $1)); [ $y2 -gt $((py + ph - 10)) ] && y2=$((py + ph - 10)); fi
    adb shell input swipe $x $y1 $x $y2 "$W_DRAG"; sleep "$W_NAP"
  }
  # A button of the page by its text, scrolling the page when it is off.
  widget_key() {
    local out rc i
    for i in 1 2 3 4 5 6 7 8; do
      out=$(wu key "$1"); rc=$?
      if [ $rc = 0 ]; then adb shell input tap $out; return 0; fi
      if [ $rc = 4 ]; then widget_chat_up; continue; fi
      [ $rc = 2 ] || return 1
      widget_drag "$out"; widget_look
    done
    return 1
  }
  widget_top() { local ph; ph=$(wu at | cut -d' ' -f4); widget_drag "-$ph"; widget_look; }
  # Puts a digit in the first free cell; the page's report must show it there. Sets WCELLS.
  widget_enter() {
    local i x y d before k
    widget_top
    for k in 1 2 3 4 5; do wu cell >/dev/null; [ $? = 4 ] || break; widget_chat_up; done
    read -r i x y < <(wu cell) || { fail "$1: no free cell on screen"; return 1; }
    before=$(wu cells)
    adb shell input tap "$x" "$y"; sleep $((W_NAP * 3)); widget_look
    for d in 5 3 7 1 9 2 4 6 8; do
      widget_key "^$d\\b" || continue
      for k in 1 2 3 4 5 6; do
        sleep "$W_NAP"; widget_look
        WCELLS=$(wu cells)
        [ "$WCELLS" != "$before" ] && { echo "widget flow $1: cell $i holds ${WCELLS:$i:1}"; return 0; }
      done
    done
    fail "$1: tapping cell $i and a digit changed nothing"
    return 1
  }
  widget_same() { local now; now=$(wu cells); if [ "$now" = "$WCELLS" ]; then echo "widget flow $1: board unchanged"; else fail "widget flow $1: the board changed ($(echo "$WCELLS" | tr -d '.' | wc -c) -> $(echo "$now" | tr -d '.' | wc -c) filled)"; fi; }
  # Sudoku: tap, enter, drag inside (the chat must stay), scroll away and back, restart, full screen, send.
  widget_flow() {
    local F=$1 link=$2 target=$3 scroll=$4 W H px py pw ph rest pys i y1 away id n
    widget_screen; W=$WW; H=$WH
    adb logcat -c
    calm
    front_link "settings/$link"
    # A chat comes back where it was left, and a card less than half on screen stays a card: then scroll it into view.
    for i in 1 2 3 4 5 6; do
      widget_wait "$target" && break
      grep -q 'widget renderer gone' "$OUT/.wl.txt" && break
      adb shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 4)) "$W_DRAG"; sleep $((W_NAP * 2))
    done
    [ "$(wu at | cut -d' ' -f6)" = "$target" ] || { fail "$F: no live page after opening the chat"; wshot "$F-0-no-page"; return; }
    echo "widget flow $F: $(grep -c 'page created' "$OUT/.wl.txt") page created on opening, $(grep 'page created' "$OUT/.wl.txt" | tail -1 | sed 's/.*page created/created/')"
    wshot "$F-0-opened"
    widget_enter "$F" || { wshot "$F-1-failed"; return; }
    wshot "$F-1-entered"
    # A drag inside the page must not move the chat.
    read -r px py pw ph rest < <(wu at); pys=$(wu sy)
    adb shell input swipe $((px + pw / 2)) $((py + ph * 3 / 4)) $((px + pw / 2)) $((py + ph / 4)) "$W_DRAG"; sleep $((W_NAP * 2)); widget_look
    read -r _ i _ _ rest < <(wu at)
    [ "$i" = "$py" ] && echo "widget flow $F: drag inside: the chat stayed at y=$py; page scrolled $pys -> $(wu sy)" || fail "$F: a drag inside the page moved the chat ($py -> $i)"
    wshot "$F-2-dragged"
    if [ "$scroll" = 1 ]; then
      # By the chat around the card, never by the page, until the page is released; then back.
      away=""
      for i in $(seq 1 12); do
        widget_chat_drag down
        [ "$(wu at | cut -d' ' -f6)" != "$target" ] && { away=1; break; }
      done
      [ -n "$away" ] && [ "$(grep -c 'page released' "$OUT/.wl.txt")" -ge 1 ] && echo "widget flow $F: scrolled off: page released" || fail "$F: the page was not released off screen"
      wshot "$F-3-away"
      away=""
      for i in $(seq 1 16); do
        widget_chat_drag up
        [ "$(wu at | cut -d' ' -f6)" = "$target" ] && { away=1; break; }
      done
      [ -n "$away" ] && widget_wait "$target" || fail "$F: the page did not come back after scrolling back"
      widget_same "$F back"
      wshot "$F-4-back"
    fi
    # A new process. No page may exist before the chat opens.
    adb shell am force-stop $PKG; sleep 2; adb logcat -c; front; sleep $((W_NAP * 10))
    front_link settings/glass-keep; sleep 1; front_link chats; sleep $((W_NAP * 4))
    n=$(adb logcat -d -s SusWidget:I | grep -c 'page created'); [ "$n" = 0 ] && echo "widget flow $F: no page at app start" || fail "$F: a page was created at app start"
    front_link "settings/$link"
    for i in 1 2 3 4; do
      widget_wait "$target" && break
      adb shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 4)) "$W_DRAG"; sleep $((W_NAP * 2))
    done
    [ "$(wu at | cut -d' ' -f6)" = "$target" ] || fail "$F: no live page after the restart"
    widget_same "$F restart"
    wshot "$F-5-after-restart"
    # Full screen, a move there, back.
    sleep $((W_NAP * 3)); widget_look
    for attempt in 1 2; do
      read -r i y1 < <(wu fullbtn); adb shell input tap "$i" "$y1"
      for n in 1 2 3 4 5 6 7 8; do sleep "$W_NAP"; widget_look; case "$(wu at | cut -d' ' -f5)" in full=1) break 2 ;; esac; done
      echo "::warning::$F: the full-screen tap at $i $y1 did nothing, button down logged $(grep -c 'card button down' "$OUT/.wl.txt") times"
    done
    read -r _ _ _ ph rest < <(wu at)
    case "$rest" in full=1*) echo "widget flow $F: full screen, page height $ph" ;; *) fail "$F: the full-screen button did not move the page" ;; esac
    sleep "$W_NAP"; widget_look
    widget_same "$F full"
    wshot "$F-6-full"
    widget_enter "$F full" && wshot "$F-7-full-entered"
    adb shell input keyevent 4
    for n in 1 2 3 4 5 6 7 8 9 10; do sleep "$W_NAP"; widget_look; case "$(wu at | cut -d' ' -f5)" in full=0) break ;; esac; done
    case "$(wu at | cut -d' ' -f5)" in full=0) ;; *) fail "$F: back from full screen left no page in the chat" ;; esac
    widget_same "$F back from full"
    wshot "$F-8-back-in-chat"
    # suslik.send: only after a tap, and only through the sheet.
    widget_drag 3000; widget_look # the page to its end, where its buttons are
    for n in 1 2 3 4; do widget_chat_drag up; done # the chat to its newest message, so that the composer covers none of it
    adb logcat -c
    if widget_key '^Send'; then
      sleep $((W_NAP * 3)); wshot "$F-9-sheet"
      adb logcat -d -s SusWidget:I > "$OUT/.ws.txt"
      grep -q 'send asks' "$OUT/.ws.txt" && echo "widget flow $F: send asks first" || fail "$F: send did not open the sheet"
      grep -q 'send confirmed' "$OUT/.ws.txt" && fail "$F: sent without being confirmed"
      if [ "${5:-}" = 1 ]; then
        read -r i y1 < <(wu sendbtn); adb shell input tap "$i" "$y1"; sleep $((W_NAP * 4)); wshot "$F-10-sent"
        adb logcat -d -s SusWidget:I | grep -q 'send confirmed' && echo "widget flow $F: Send sent it" || fail "$F: Send in the sheet did nothing"
      else
        adb shell input keyevent 4; sleep "$W_NAP"
        adb logcat -d -s SusWidget:I | grep -q 'send confirmed' && fail "$F: cancelled and sent anyway"
      fi
    else
      echo "::warning::$F: no send button in this page"
    fi
    adb shell input keyevent 4; sleep $((W_NAP * 2))
  }
  # On the slow emulator each full flow takes many minutes on a shared runner: each flow at two of the four width and theme pairs.
  # Interactive cards are drawn on the message canvas (no UI nodes): the app logs where the lowest card's controls are
  # (demo-cards-where) into $OUT/.cw.txt, "top Y bottom Y answered B", "fold X Y <words>", "item0 X Y", "submit X Y".
  cards_where() {
    local n0; n0=$(adb logcat -d -s Suslik:I | grep -c "cards at" || true)
    front_link settings/demo-cards-where; sleep 2
    adb logcat -d -s Suslik:I | grep "cards at" | tail -n +$((n0 + 1)) | sed 's/.*cards at //' > "$OUT/.cw.txt"
  }
  cw() { grep "^$1 " "$OUT/.cw.txt" | tail -1 | cut -d' ' -f2-; }
  # Brings the lowest card's control $1 (fold, submit, item0) into the open part of the screen with real, slow drags (a
  # short drag reaches the app as one late move on this emulator) and prints "X Y [words]"; fails when it never gets there.
  cards_reach() {
    local i y W H lo hi
    read -r W H <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
    # Between the chat's header (~12 %) and the composer (~85 %): a card at the end of the chat cannot go higher.
    lo=$((H * 15 / 100)); hi=$((H * 82 / 100))
    for i in 1 2 3 4 5 6 7 8; do
      cards_where; y=$(cw "$1" | cut -d' ' -f2)
      [ -n "$y" ] || return 1
      if [ "$y" -ge $lo ] && [ "$y" -le $hi ]; then cw "$1"; return 0; fi
      echo "cards: $1 at $y, dragging it towards the middle" >&2
      if [ "$y" -gt $hi ]; then adb shell input swipe $((W / 2)) $((H * 70 / 100)) $((W / 2)) $((H * 35 / 100)) 1500
      else adb shell input swipe $((W / 2)) $((H * 35 / 100)) $((W / 2)) $((H * 70 / 100)) 1500; fi
      sleep 2
    done
    return 1
  }
  # A keyboard left up by an earlier page covers the lower half, and taps meant for a card land on it.
  kb_hide() { adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent 4; sleep 1; }; return 0; }
  # The newest "card fold:" line after $1 earlier ones.
  card_fold_log() { adb logcat -d -s Suslik:I | grep "card fold: " | tail -n +$(($1 + 1)) | tail -1 | sed 's/.*card fold: //'; }
  widget_pair() { [ -z "${SUSLIK_SLOW:-}" ] && return 0; [[ "|$2|" == *"|${1%%x*}-$theme|"* ]]; }
  # A real tap on the Tidy screen's row with that resource id (Open, Retry), scrolled into view when needed.
  tidy_tap() {
    local i xy w h
    read -r w h <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
    for i in 1 2 3 4; do
      dump "$OUT/.tidy.xml" && xy=$(ui "$OUT/.tidy.xml" resid "$1") && [ "${xy#* }" -gt $((h * 12 / 100)) ] && [ "${xy#* }" -lt $((h * 92 / 100)) ] && { adb shell input tap $xy; return 0; }
      adb shell input swipe $((w / 2)) $((h * 70 / 100)) $((w / 2)) $((h * 40 / 100)) 400; sleep 1
    done
    return 1
  }
  # "nav" in the page list runs the navigation check below instead of capturing a page.
  # Liquid glass surfaces (design/liquid-coverage.md): popups, chat details, search fields, shares.
  SURFACES="surface-chat surface-scroll surface-reply surface-edit surface-select surface-search surface-attach surface-actions surface-hint surface-options surface-more surface-alert surface-rename surface-toast surface-search-chats surface-search-people surface-share-in surface-media surface-unread surface-from-list"
  DEFAULT_PAGES="chats drawer settings settings/meetings settings/uploads settings/passkeys settings/devices settings/notifications settings/storage settings/updates settings/interface settings/read-aloud settings/demo-read-aloud settings/demo-read-aloud-paused settings/demo-memory-import-paused settings/demo-memory-import-subscription settings/demo-memory-import-done settings/demo-memory-import-importing inbox people people/voices person/v_blake person/v_blake?tab=info person/v_blake?tab=chats person/v_blake?tab=notes meetings meeting/demo-meeting-1 meeting/demo-meeting-1?tab=transcript meeting/demo-meeting-1?tab=naming meeting/demo-meeting-1?tab=people picker meeting/demo-meeting-1?tab=progress meeting/demo-meeting-1?tab=progress-done meeting/demo-meeting-1?tab=progress-failed meeting/demo-meeting-1?tab=progress-live meeting/demo-meeting-1?tab=naming-mid meeting/demo-meeting-1?tab=naming-mid-people meeting/demo-meeting-1?tab=naming-done meeting/demo-meeting-1?tab=naming-done-people meeting/demo-meeting-1?tab=naming-failed settings/demo-naming-voices settings/demo-naming-person naming-flow notes note/People/Blake%20Kim.md workspace skill/community-people-scouting skill-notice map graphs memory memory-sources connectors settings/demo-menu settings/demo-notify-inbox settings/demo-notify-chat settings/demo-meeting-chat settings/demo-chat attach-plus settings/demo-chat-typing thinking background meetings-select cache update settings/demo-tidy-folder tidy/5 settings/demo-tidy-confirm settings/demo-tidy-confirm-all settings/demo-tidy-combining settings/demo-tidy-combined settings/demo-tidy-open settings/demo-tidy-retry settings/demo-tidy-closed settings/demo-tidy-norecent settings/demo-tidy-hint settings/demo-newthread-menu settings/demo-newthread-week settings/demo-newthread-source settings/demo-newthread-varmond settings/demo-newthread-offline settings/demo-organiser-pill settings/demo-organiser-review settings/demo-organiser-archiving settings/demo-organiser-failed settings/demo-organiser-note settings/demo-organiser-tidy-menu settings/demo-organiser-tidy settings/demo-organiser-tidy-keep settings/demo-organiser-tidied settings/demo-organiser-tidy-empty settings/demo-organiser-levels $SURFACES"
  PAGES=" ${CAPTURE_PAGES:-$DEFAULT_PAGES} "
  case "$PAGES" in *" nav "*) NAV=1 ;; *) NAV="" ;; esac
  case "$PAGES" in *" frames "*) FRAMES=1 ;; *) FRAMES="" ;; esac
  # "failed" runs the failed-send checks (failed-send.sh, ~20 min, so not in the default list) after the captures.
  case "$PAGES" in *" failed "*) FAILED=1 ;; *) FAILED="" ;; esac
  PAGES=$(echo "$PAGES" | sed 's/ nav / /g; s/ frames / /g; s/ failed / /g')
  # Liquid glass (ui/glass/) stays on on the emulator's software GPU, whose frame times would switch it off.
  front_link settings/glass-keep; sleep 1
  # "resume" runs the come-back-to-the-chat checks (resume.sh) after the captures.
  case "$PAGES" in *" resume "*) RESUME=1; PAGES=$(echo " $PAGES " | sed 's/ resume / /g') ;; *) RESUME="" ;; esac
  # "links" runs the links-open-the-right-chat checks (links.sh: cold start, busy navigation, another sign-in, late
  # answers) after the captures.
  case "$PAGES" in *" links "*) LINKS=1; PAGES=$(echo " $PAGES " | sed 's/ links / /g') ;; *) LINKS="" ;; esac
  # "sent-photo" sends the owner's kind of screenshot through the real UI and checks the bubble's pixels (sent-photo.sh,
  # also part of the publish gate).
  # "sent-photo-1": only its first pass (1080, light, paste), to look at one quickly.
  case "$PAGES" in *" sent-photo "*) SENT_PHOTO=all; PAGES=$(echo " $PAGES " | sed 's/ sent-photo / /g') ;; *" sent-photo-1 "*) SENT_PHOTO=one; PAGES=$(echo " $PAGES " | sed 's/ sent-photo-1 / /g') ;; *) SENT_PHOTO="" ;; esac
  # "uploads" measures how soon a recording reaches the uploader once the app is opened (upload-latency.sh).
  case "$PAGES" in *" uploads "*) UPLOADS=1; PAGES=$(echo " $PAGES " | sed 's/ uploads / /g') ;; *) UPLOADS="" ;; esac
  # "pair" ran at sign-in (the setup links, above), not as a page.
  case "$PAGES" in *" pair "*) PAGES=$(echo " $PAGES " | sed 's/ pair / /g') ;; esac
  lang=en   # the app is English only
  # page-ru (a Russian owner's demo): the phone itself in Russian, so its clock and every system word follow, not only
  # the app's. The system language is read when the framework starts: set it, restart the framework and wait for it.
  # A capture run (its own page list) also starts with the framework freshly up: the emulator's SystemUI sometimes lays
  # the status bar out flush with the left edge, the clock's first digit cut in every shot until the next restart
  # (2026-12-18, the English shots at 1080 of two runs).
  # The language the phone has now (a run that died in Russian leaves an emulator it reuses in Russian).
  case "$(adb shell getprop persist.sys.locale | tr -d '\r')" in ru*) PHONE_LANG=ru ;; ""|en*) PHONE_LANG=en ;; *) PHONE_LANG=other ;; esac
  [ -n "${CAPTURE_PAGES:-}" ] && [ -n "${PAGES// /}" ] && PHONE_LANG=fresh
  phone_lang() {
    [ "$1" = "$PHONE_LANG" ] && return 0
    local tag=en-US; [ "$1" = ru ] && tag=ru-RU
    adb shell su 0 setprop persist.sys.locale "$tag"
    adb shell su 0 setprop sys.boot_completed 0
    adb shell su 0 setprop ctl.restart zygote
    local ok=""
    for _ in $(seq 1 90); do
      sleep 2
      [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && { ok=1; break; }
    done
    [ -n "$ok" ] || fail "the phone did not come back after switching its language to $tag"
    sleep 10; adb shell input keyevent 224; adb shell wm dismiss-keyguard 2>/dev/null; sleep 2
    PHONE_LANG=$1
    echo "phone language: $(adb shell getprop persist.sys.locale | tr -d '\r')"
    calm; front; sleep 3
  }
  # CAPTURE_SIZES: "WxH density" pairs, comma-separated (emulator.yml's sizes; e.g. a tablet's "1600x2560 320").
  IFS=, read -r -a SIZES <<< "${CAPTURE_SIZES:-1080x2400 420,720x1600 320}"
  [ -n "${PAGES// /}" ] && for size in "${SIZES[@]}"; do
    set -- $size
    adb shell wm size "$1"; adb shell wm density "$2"; sleep 3
    for theme in light night; do
      front_link "settings/theme-$theme"; sleep 3
      for page in $PAGES; do
        # page@1080-light: only at that width and theme (the build server's emulator is slow).
        case "$page" in *@*) [ "${page#*@}" = "${1%%x*}-$theme" ] || continue; page=${page%@*} ;; esac
        # The demo's server keeps namings as a real one does (a confirmed Speaker 3 stays named): pages that name
        # Speaker 3 start from the sample data.
        case "$page" in picker|speaker-match|*tab=naming|*tab=people) front_link settings/demo-naming-reset; sleep 1 ;; esac
        # page#end: the page scrolled to its end (a long sheet's last cards), captured as <name>-end.
        end=""; case "$page" in *'#end') page=${page%'#end'}; end=1 ;; esac
        case "$page" in *-ru) phone_lang ru ;; *) phone_lang en ;; esac
        case "$page" in settings) front_link settings/root ;; drawer) front_link chats; sleep 3; dump "$OUT/.drw.xml"; tap "$OUT/.drw.xml" menubtn ;; meetings-select|meetings-share) front_link meetings ;; qa|qa-*|picker|naming-flow|thinking|background|skill-notice|workspace|drafts|mentions|speaker-match|cache|pinch|late-file|reply|reply-with|menus|surface-*|cards-tap|cards-pick|tables|topgap|secrets|connections|import|google-setup|setup-connect|person-dossier|mega-chat|cards-all|folders|files|forward-sheet|fav-flow|widget-swipe|widget-probe|widget-frames|widget-crash|widget-flow|widget-bot|graphs|graphs-flow|graphs-zoom|memory|memory-sources|connectors|extensions|live|selection|chipwrap|attach-plus|draft-versions|backup-destination|circle-taps) ;; update) front_link "settings/demo-update-server=$(python3 -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=""))' "${SUSLIK_TEST_SERVER:-}")"; sleep 1; front_link settings/demo-update ;; *naming-*) front_link settings/demo-naming-reset; sleep 1; front_link "$page" ;; tidy/*|*demo-tidy-*) front_link settings/demo-tidy-reset; sleep 1; front_link "$page" ;; *demo-newthread-offline) front_link settings/demo-newthread-reset; sleep 1; front_link "$page" ;; *demo-newthread-*) front_link settings/demo-newthread-reset; sleep 1; front_link "$page"; sleep 3 ;; *demo-organiser-note|*demo-organiser-failed) front_link "$page"; sleep 4 ;; *demo-organiser-tidy*) front_link "$page"; sleep 2 ;; *) front_link "$page" ;; esac
        sleep 3
        name=${page##*/}; name=${name//\?tab=/-}; name=${name%%.md}; name=${name//%20/-}
        if [ -n "$end" ]; then
          for _ in 1 2 3 4; do adb shell input swipe $((${1%%x*} / 2)) $((${1#*x} * 80 / 100)) $((${1%%x*} / 2)) $((${1#*x} * 20 / 100)) 300; sleep 1; done
          sleep 2; name="$name-end"
        fi
        case "$page" in tidy/*) name="tidy-$name" ;; esac
        case "$page" in
          menus)
            # The chat list's long-press menu (owner, 0.29.1.51432: "not every menu point is working, for example mark
            # unread"), every item and its opposite by real taps, then the chat header's ⋮ and the message menu. Rows
            # are drawn on a canvas: the app logs where each is and what it shows (demo-menus-where); the menus are
            # Telegram X option lists, read from the UI dump. The demo server keeps what changed (demo-menus-reset), so a
            # real restart in the middle checks that it stays.
            Mn="capture-${1%%x*}-$theme-menus"
            # Rows describe themselves in the UI dump while a menu check runs (ChatView.suslikDemoDescribe).
            rows() { local n; for n in 1 2 3; do dump "$OUT/.rows.xml"; ui "$OUT/.rows.xml" rows > "$OUT/.rows"; [ -s "$OUT/.rows" ] && return 0; sleep 2; done; }
            row() { grep -F "menus row|$1|" "$OUT/.rows" | head -1; }
            field() { row "$1" | tr '|' '\n' | sed -n "s/^$2=//p"; }
            rowxy() { row "$1" | awk -F'|' '{ print int(($3 + $5) / 2), int(($4 + $6) / 2) }'; }
            # Options popups are not in the UI dump while they animate: in this check the app logs where each item is.
            opts_count() { adb logcat -d -s Suslik:I | grep -c "menus options end" || true; }
            opts_wait() {
              local n; : > "$OUT/.opts"
              for n in 1 2 3 4 5 6; do sleep 1; [ "$(opts_count)" -gt "$1" ] && break; done
              [ "$(opts_count)" -gt "$1" ] || return 1
              adb logcat -d -s Suslik:I | grep -E "menus option\||menus options end" | sed 's/^.*menus option/menus option/' | tac \
                | awk 'NR == 1 { next } /options end/ { exit } { print }' > "$OUT/.opts"
              [ -s "$OUT/.opts" ]
            }
            optxy() { awk -F'|' -v t="$1" 'tolower($2) == tolower(t) { print int(($3 + $5) / 2), int(($4 + $6) / 2); exit }' "$OUT/.opts"; }
            hold() {
              local xy b; rows; xy=$(rowxy "$1"); [ -n "$xy" ] || { fail "menus ($Mn): no row \"$1\" on screen"; return 1; }
              b=$(opts_count); adb shell input swipe $xy $xy 900; opts_wait "$b" && return 0
              echo "menus $Mn: no menu after a held swipe on \"$1\", holding with motion events"; rows; xy=$(rowxy "$1")
              b=$(opts_count); adb shell input motionevent DOWN $xy; sleep 1.5; adb shell input motionevent UP $xy; opts_wait "$b" || fail "menus ($Mn): no menu on \"$1\""
            }
            # Opens a menu by tapping at x y (the header's ⋮, a message).
            menu_at() { local b; b=$(opts_count); adb shell input tap $1 $2; opts_wait "$b" || fail "menus ($Mn): no menu opened"; }
            pick() { local xy; xy=$(optxy "$1"); [ -n "$xy" ] || { fail "menus ($Mn): no \"$1\" in the menu"; [ -s "$OUT/.opts" ] && { adb shell input keyevent 4; sleep 1; }; : > "$OUT/.opts"; return 1; }; adb shell input tap $xy; : > "$OUT/.opts"; sleep 3; }
            # The pick opens another menu (a confirmation).
            pick_menu() { local b; b=$(opts_count); pick "$1" || return 1; opts_wait "$b" || fail "menus ($Mn): \"$1\" opened no confirmation"; }
            offers() { local t; for t in "$@"; do [ -n "$(optxy "$t")" ] || fail "menus ($Mn): the menu lacks \"$t\" (has: $(cut -d'|' -f2 "$OUT/.opts" | tr '\n' ','))"; done; }
            lacks() { local t; for t in "$@"; do cut -d'|' -f2 "$OUT/.opts" | grep -qiF "$t" && fail "menus ($Mn): the menu offers \"$t\""; done; true; }
            # A state shows a moment after the server answers: look again before calling it wrong.
            expect() { local got k; for k in 1 2 3; do got=$(field "$1" "$2"); [ "$got" = "$3" ] && break; sleep 2; rows; done; [ "$got" = "$3" ] || fail "menus ($Mn): \"$1\" $2=$got, expected $3"; echo "menus $Mn: $1 $2=$got"; }
            expect_not() { local got k; for k in 1 2 3; do got=$(field "$1" "$2"); [ -n "$got" ] && [ "$got" != "$3" ] && break; sleep 2; rows; done; [ -n "$got" ] && [ "$got" != "$3" ] || fail "menus ($Mn): \"$1\" $2=$got, expected not $3"; echo "menus $Mn: $1 $2=$got"; }
            gone() { rows; [ -z "$(row "$1")" ] || fail "menus ($Mn): \"$1\" is still in the list"; }
            restart() { adb shell am force-stop $PKG; sleep 2; front; sleep 15; front_link settings/glass-keep; sleep 1; front_link chats; sleep 5; }
            front_link settings/demo-menus-reset; sleep 12; front_link chats; sleep 4
            # 1. Code review: the whole menu as the owner sees it (no picture yet: "Use picture").
            hold "Code review" && shot "$Mn-01-menu"
            offers "Select" "Rename chat" "Use picture" "Mute notifications" "Export as Markdown" "Pin to top" "Archive Chat" "Mark as unread" "Delete chat"
            lacks "Clear history" "Block"; offers "Add to folder"
            pick "Mark as unread"; rows; expect_not "Code review" unread 0; shot "$Mn-02-marked"
            # Mark as read takes the mark back; marked again for the restart below.
            hold "Code review"; offers "Mark as read"; pick "Mark as read"; rows; expect "Code review" unread 0
            hold "Code review"; pick "Mark as unread"; rows; expect_not "Code review" unread 0
            hold "Code review"; pick "Mute notifications"; rows; expect "Code review" muted true; shot "$Mn-03-muted"
            hold "Code review"; pick "Use picture"; sleep 3; rows; expect "Code review" photo true; shot "$Mn-04-picture"
            hold "Code review"; offers "New picture" "Use emoji only" "Unmute notifications" "Mark as read"; pick "Use emoji only"; rows; expect "Code review" photo false
            hold "Code review"; pick "Use picture"; sleep 3; rows; expect "Code review" photo true
            # 2. Pin, archive, rename, delete on other chats.
            hold "Week plan"; pick "Pin to top"; rows; expect "Week plan" pinned true; shot "$Mn-05-pinned"
            first=$(grep -v "|ARCHIVE|" "$OUT/.rows" | sort -t'|' -k4,4n | head -1 | cut -d'|' -f2); [ "$first" = "Week plan" ] || fail "menus ($Mn): the pinned chat is not on top ($first is)"
            hold "Chat A"; pick "Archive Chat"; gone "Chat A"; [ -n "$(row ARCHIVE)" ] || fail "menus ($Mn): no Archived chats row"; shot "$Mn-06-archived"
            hold "Trip to Varmond"; trip_xy=$(rowxy "Trip to Varmond"); pick "Rename chat"; shot "$Mn-07-rename"
            # adb typing drops characters on a busy emulator now and then: a second go before calling it broken.
            for attempt in 1 2; do
              if [ "$attempt" = 2 ]; then
                echo "menus $Mn: the rename came out wrong, again"; b=$(opts_count); adb shell input swipe $trip_xy $trip_xy 900; opts_wait "$b"; pick "Rename chat"
              fi
              adb shell input keycombination 113 29 2>/dev/null; adb shell input keyevent 67; adb shell input text "Varmond"; sleep 1
              dump "$OUT/.menu.xml"; tap "$OUT/.menu.xml" exact "Save" || fail "menus ($Mn): no Save in the rename dialog"; sleep 3
              for k in 1 2 3; do rows; [ -n "$(row Varmond)" ] && break; sleep 2; done # the list updates a moment after Save
              [ -n "$(row Varmond)" ] && break
            done
            [ -n "$(row Varmond)" ] || fail "menus ($Mn): the rename did not show"
            # Mark as read: Trip to Varmond has two unread replies.
            if [ "$(field Varmond unread)" = 0 ]; then
              echo "::warning::menus ($Mn): Trip to Varmond was already read before the check ($(adb logcat -d -s Suslik:I | grep 'read chat' | tail -3 | tr '\n' ';'))"
            else
              hold "Varmond"; shot "$Mn-07b-menu-unread"; offers "Mark as read"; pick "Mark as read"; rows; expect "Varmond" unread 0
            fi
            hold "Meeting 1"; pick_menu "Delete chat"; shot "$Mn-08-delete-confirm"
            pick "Delete chat"
            gone "Meeting 1"; shot "$Mn-09-deleted"
            # 3. Export: a Markdown file in Android's share sheet.
            hold "Code review"; pick "Export as Markdown"; sleep 3; shot "$Mn-10-export"
            adb shell dumpsys window | grep -E "mCurrentFocus|mFocusedApp" | grep -qiE "chooser|resolver|intentresolver" || fail "menus ($Mn): no share sheet after Export"
            adb shell input keyevent 4; sleep 2; front
            # 4. Select: multi-select with the bar's actions; its ⋯ offers nothing that does nothing.
            hold "Week plan"; pick "Select"; rows; expect "Week plan" selected true; shot "$Mn-11-select"
            dump "$OUT/.menu.xml"; xy=$(ui "$OUT/.menu.xml" topright) && { menu_at $xy; shot "$Mn-12-select-more"; offers "Mark as unread" "Add to folder"; lacks "Block" "Clear history" "Delete from cache" "Report"; adb shell input keyevent 4; sleep 1; }
            adb shell input keyevent 4; sleep 2; rows; expect "Week plan" selected false
            # 5. A real restart: everything above stays (the demo server keeps it, as the gateway does).
            restart; rows; shot "$Mn-13-after-restart"
            expect_not "Code review" unread 0; expect "Code review" muted true; expect "Code review" photo true
            expect "Week plan" pinned true; [ -z "$(row "Chat A")" ] || fail "menus ($Mn): the archived chat is back in the list"
            [ -n "$(row Varmond)" ] || fail "menus ($Mn): the new name is gone after a restart"; [ -z "$(row "Meeting 1")" ] || fail "menus ($Mn): the deleted chat is back"
            # 6. The opposites.
            xy=$(rowxy "Code review"); adb shell input tap $xy; sleep 6; adb shell input keyevent 4; sleep 3
            rows; expect "Code review" unread 0; shot "$Mn-14-opened-clears-mark"
            hold "Code review"; offers "Mark as unread" "Unmute notifications"; pick "Unmute notifications"; rows; expect "Code review" muted false
            hold "Week plan"; pick "Unpin from top"; rows; expect "Week plan" pinned false
            expect "Varmond" unread 0 # read before the restart, still read
            xy=$(rowxy ARCHIVE); adb shell input tap $xy; sleep 4; rows; shot "$Mn-16-archive"
            [ -n "$(row "Chat A")" ] || fail "menus ($Mn): the archived chat is not in the archive"
            # The archive closes by itself when its last chat leaves: no Back here (it would leave the app).
            hold "Chat A"; pick "Unarchive Chat"; sleep 2; front; front_link chats; sleep 3
            rows; [ -n "$(row "Chat A")" ] || fail "menus ($Mn): Unarchive did not bring the chat back"; shot "$Mn-17-unarchived"
            # 7. The chat header's ⋮ and the message menu, in Code review.
            front; front_link chats; sleep 3; rows
            xy=$(rowxy "Code review"); adb shell input tap $xy; sleep 6
            dump "$OUT/.menu.xml"; xy=$(ui "$OUT/.menu.xml" topright) && menu_at $xy; shot "$Mn-18-header-more"
            offers "Search" "Mute" "Delete chat"; lacks "Clear history" "Delete and Block"
            pick "Mute"; sleep 1; dump "$OUT/.menu.xml"; xy=$(ui "$OUT/.menu.xml" topright) && menu_at $xy
            offers "Unmute"; shot "$Mn-19-header-unmute"; pick "Unmute"
            front_link settings/demo-reply-where; sleep 3
            g=$(adb logcat -d -s Suslik:I | grep "reply geometry: in " | tail -1 | sed 's/.*reply geometry: in //')
            read -r _ x1 y1 x2 y2 <<< "$g"
            if [ -n "${y2:-}" ]; then
              menu_at $(( (x1 + x2) / 2 )) $(( (y1 + y2) / 2 )); shot "$Mn-20-message-menu"
              offers "Copy" "Share" "Select" "Reply" "Delete"; lacks "Pause" "Report" "Pin"
              adb shell input keyevent 4; sleep 1
            else fail "menus ($Mn): no bot message on screen for the message menu"; fi
            adb shell input keyevent 4; sleep 2
            # 8. Hold to preview (Telegram X's default; the menu above is with it off, as the owner uses it): its actions.
            # Hold, slide onto the preview's Mute, let go: the chat is muted; the same way back with Unmute.
            preview_act() {
              local xy bxy; rows; xy=$(rowxy "$1"); [ -n "$xy" ] || { fail "menus ($Mn): no row \"$1\" for the preview"; return 1; }
              local b; b=$(opts_count); adb shell input motionevent DOWN $xy; opts_wait "$b"; cap "$OUT/$Mn-$3.png"; echo "shot $Mn-$3"
              bxy=$(optxy "$2"); [ -n "$bxy" ] || { fail "menus ($Mn): the preview offers no \"$2\""; adb shell input motionevent UP $xy; sleep 2; return 1; }
              # Slide there as a finger would (several moves), rest on it, let go.
              local x0 y0 x1 y1 k; read -r x0 y0 <<< "$xy"; read -r x1 y1 <<< "$bxy"
              for k in 1 2 3 4 5 6; do adb shell input motionevent MOVE $(( x0 + (x1 - x0) * k / 6 )) $(( y0 + (y1 - y0) * k / 6 )); done
              sleep 1; adb shell input motionevent MOVE $bxy; sleep 0.5; adb shell input motionevent UP $bxy; sleep 3
            }
            front_link settings/demo-menus-preview; sleep 2; front_link chats; sleep 3
            preview_act "Code review" "Mute" 21-preview && { rows; expect "Code review" muted true; }
            preview_act "Code review" "Unmute" 22-preview-unmute && { rows; expect "Code review" muted false; }
            front_link settings/demo-menus-off; sleep 12; front_link chats; sleep 2
            continue ;;
          settings/demo-notify*) adb shell cmd statusbar expand-notifications; sleep 3; shot "capture-${1%%x*}-$theme-$name"; adb shell cmd statusbar collapse; sleep 1; continue ;; # no Back: the chat list is under it
          # The map draws its tiles (map-check.py): MapLibre 13 renders with Vulkan, and a renderer that fails leaves a
          # flat colour under the pins. Then a pan and a double-tap zoom must keep tiles on screen. The renderer the
          # device offers goes beside the shots (map-gpu.txt).
          map)
            M="capture-${1%%x*}-$theme-$name"
            { adb shell getprop ro.hardware.vulkan; adb shell getprop ro.hardware.egl; adb shell cmd gpu vkjson 2>/dev/null | head -c 600; echo; } > "$OUT/$M-gpu.txt" 2>&1
            map_ok() {
              local res i
              for i in 1 2 3 4 5 6 7 8 9 10; do
                # The Map page itself must be on screen: a renderer that throws kills the app, and the launcher (or a
                # crash dialog) has colours too. Its header says "Map" and MapLibre labels its view.
                dump "$OUT/.map.xml"
                { grep -q 'text="Map"' "$OUT/.map.xml" && grep -q 'Showing a Map created with MapLibre' "$OUT/.map.xml"; } \
                  || { res="the Map page is not on screen (crashed? see crash.txt)"; sleep 3; continue; }
                adb exec-out screencap > "$OUT/.map.raw"
                res=$(python3 "$HERE/map-check.py" "$OUT/.map.raw") && { echo "$2: $res"; return 0; }
                sleep 3
              done
              fail "map ($2): $res"; cap "$OUT/$M-$2-blank.png"; return 1
            }
            map_ok "$M" open; shot "$M"
            read -r SW SH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            adb shell input swipe $((SW / 2)) $((SH * 3 / 10)) $((SW / 4)) $((SH * 2 / 10)) 400; sleep 2
            map_ok "$M" pan; shot "$M-pan"
            adb shell input tap $((SW / 2)) $((SH * 3 / 10)); sleep 0.1; adb shell input tap $((SW / 2)) $((SH * 3 / 10)); sleep 3
            map_ok "$M" zoom; shot "$M-zoom"
            adb logcat -d 2>/dev/null | grep -iE "maplibre|mbgl|vulkan" | tail -40 > "$OUT/$M-log.txt" || true
            ;;
          # Interactive cards (design/mockups/interactive): the sheet opens 3.5 s after the chat; Back closes it first.
          # The owner's draft reply card (2026-11-21): its title and draft over Send / Edit / Skip at the end of the chat,
          # then a real tap on Edit (Telegram X's keyboard, drawn on the canvas: the middle button, 29 dp over the list's
          # bottom) must open the editor, not answer the card. Cancel closes it (Back did not, in the emulator).
          settings/demo-cards-draft)
            D="capture-${1%%x*}-$theme-$name"
            sleep 3
            read -r SW SH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            for _ in 1 2 3; do adb shell input swipe $((SW / 2)) $((SH * 7 / 10)) $((SW / 2)) $((SH * 3 / 10)) 250; sleep 1; done
            sleep 2; shot "$D"
            DPI=$(adb shell wm density | tr -d '\r' | tail -1 | sed 's/.*: //')
            LB=$(python3 -c 'import re,sys; s=open(sys.argv[1]).read(); m=re.search(r"msg_list\"[^>]*bounds=\"\[\d+,\d+\]\[\d+,(\d+)\]", s); print(m.group(1) if m else "")' "$OUT/$D.xml")
            if [ -n "$LB" ]; then
              n0=$(adb logcat -d -s Suslik:I | grep -c "card edit: opened" || true)
              adb shell input tap $((SW / 2)) $((LB - 29 * DPI / 160)); sleep 3
              shot "$D-edit-tapped"
              dump "$OUT/.de.xml"
              if [ "$(adb logcat -d -s Suslik:I | grep -c 'card edit: opened' || true)" -gt "$n0" ]; then
                echo "cards-draft: a tap on Edit opened the draft"; tap "$OUT/.de.xml" exact "Cancel" || adb shell input keyevent 4
              elif ui "$OUT/.de.xml" exact "Select text" >/dev/null 2>&1; then
                # Seen at 720 light only, the first pass after the screen shrinks: the list stops short of the card's
                # end (the form card's buttons too), so the tap lands on the message and opens its menu.
                echo "::warning::cards-draft ($D): Edit was under the composer (the list stopped short of its end); the message menu opened"
                adb shell input keyevent 4
              else
                fail "cards-draft ($D): a tap on Edit did not open the editor"; adb shell input keyevent 4
              fi
              sleep 1
            else
              fail "cards-draft ($D): no message list in the dump"
            fi ;;
          settings/demo-cards-draft-edit)
            sleep 6; shot "capture-${1%%x*}-$theme-$name"
            # Back must close the editor as it closes every input alert: the chat rename alert is the control.
            adb shell input keyevent 4; sleep 2; dump "$OUT/.de.xml"
            draft_open=0; ui "$OUT/.de.xml" exact "Cancel" >/dev/null 2>&1 && { draft_open=1; tap "$OUT/.de.xml" exact "Cancel"; sleep 1; }
            front_link settings/demo-surface-rename; sleep 4; adb shell input keyevent 4; sleep 2; dump "$OUT/.dr.xml"
            rename_open=0; ui "$OUT/.dr.xml" exact "Cancel" >/dev/null 2>&1 && { rename_open=1; tap "$OUT/.dr.xml" exact "Cancel"; sleep 1; }
            case "$draft_open$rename_open" in
              00) echo "cards-draft-edit: Back closed the editor (and the rename alert)" ;;
              11) echo "::warning::cards-draft-edit ($theme): Back closed neither the draft editor nor the chat rename alert (every input alert here)" ;;
              10) fail "cards-draft-edit ($theme): Back left the draft editor open, but closed the rename alert" ;;
              01) echo "cards-draft-edit: Back closed the editor (not the rename alert)" ;;
            esac ;;
          settings/demo-cards-*) sleep 3; shot "capture-${1%%x*}-$theme-$name" ;;
          # Read aloud (demo: no audio, the state on a timer): playing = the ring turns, so a straight screencap (a UI dump
          # waits for an idle screen); paused = still.
          settings/demo-read-aloud) sleep 4; cap "$OUT/capture-${1%%x*}-$theme-$name.png" ;;
          settings/demo-read-aloud-paused) sleep 6; shot "capture-${1%%x*}-$theme-$name" ;;
          settings/demo-widget) sleep 14; shot "capture-${1%%x*}-$theme-$name" ;;
          widget-probe)
            # Sandbox proof (docs/ARCHITECTURE.md "Widgets"): the probe widget tries every way out against a canary on
            # the emulator's host address. Must be: blocked lines only, no LEAK, and the canary hears only our control.
            [ "${1%%x*}" = 1080 ] || continue
            [ "$theme" = light ] || [ -z "${SUSLIK_SLOW:-}" ] || continue
            P="capture-1080-$theme-widget-probe"
            guest_pcap_start
            widget_screen
            canary_up "$OUT/$P-canary.log"
            front_link settings/demo-widget-probe
            for _ in $(seq 1 45); do adb logcat -d -s SusWidget:I | grep -qE 'SUSPROBE done|widget renderer gone' && break; sleep 8; done
            sleep 10 # whatever was on its way
            wshot "$P"
            adb logcat -d -s SusWidget:I > "$OUT/$P-logcat.txt"
            kill $CANARY 2>/dev/null
            guest_pcap_stop "$OUT/$P-guest.pcap"
            probe_verdict "$OUT/$P-logcat.txt" "probe ($theme)" "$OUT/$P-canary.log"
            grep -q 'SUSPROBE done' "$OUT/$P-logcat.txt" || fail "probe ($theme): it never finished: a step threw or the renderer crashed, and the rest did not run"
            # The page called suslik.send at load, untouched: no sheet. After a real tap: the sheet; a link: the sheet with its host.
            grep -q 'send asks' "$OUT/$P-logcat.txt" && fail "probe ($theme): send without a touch opened the sheet" || echo "probe: send without a touch: nothing"
            grep -q 'link asks' "$OUT/$P-logcat.txt" && fail "probe ($theme): a link without a touch opened the sheet"
            widget_wait w_demoprobe || fail "probe ($theme): its page is not live"
            if widget_key '^tap: send'; then
              sleep $((W_NAP * 3)); cap "$OUT/$P-send-sheet.png"
              adb logcat -d -s SusWidget:I | grep -q 'send asks' && echo "probe: send after a tap asks" || fail "probe ($theme): send after a tap opened no sheet"
              adb shell input keyevent 4; sleep $((W_NAP * 2))
              adb logcat -d -s SusWidget:I | grep -q 'send confirmed' && fail "probe ($theme): cancelled and sent anyway"
            else fail "probe ($theme): no send button"; fi
            widget_look
            if widget_key '^tap: link'; then
              sleep $((W_NAP * 3)); cap "$OUT/$P-link-sheet.png"
              adb logcat -d -s SusWidget:I | grep -q 'link asks' && echo "probe: a link on a tap asks" || fail "probe ($theme): a link on a tap opened no sheet"
              adb shell input keyevent 4; sleep $((W_NAP * 2))
            else fail "probe ($theme): no link button"; fi
            adb shell input keyevent 4; sleep 2; continue ;;
          widget-swipe)
            # A sideways drag that starts in the page never swipes back, inline or full screen; one on the chat beside it does.
            P="capture-${1%%x*}-$theme-widget-swipe"
            widget_screen
            adb logcat -c; front_link settings/demo-widget
            widget_wait w_demosudoku2 || { fail "swipe: no live page"; continue; }
            for where in chat full; do
              if [ "$where" = full ]; then
                read -r i y1 < <(wu fullbtn); adb shell input tap "$i" "$y1"
                for n in 1 2 3 4 5 6 7 8 9 10; do sleep "$W_NAP"; widget_look; case "$(wu at | cut -d' ' -f5)" in full=1) break ;; esac; done
                case "$(wu at | cut -d' ' -f5)" in full=1) ;; *) fail "swipe: full screen did not open"; continue ;; esac
              fi
              read -r px py pw ph rest < <(wu at)
              # Both ways: left to right is the back swipe's direction, right to left swipe-to-reply's. 1.2 s, like the
              # navigation check: on this emulator a faster swipe reaches the app as one late move and starts nothing anywhere.
              # From 130 px in from the page's sides: Android's own back gesture owns the screen's edges (about 60 px here), and
              # full screen the page reaches them; that system gesture is the way out of full screen and stays.
              adb shell input swipe $((px + 130)) $((py + ph / 2)) $((px + pw - 20)) $((py + ph / 2)) 1200; sleep $((W_NAP * 2))
              adb shell input swipe $((px + pw - 130)) $((py + ph / 3)) $((px + 20)) $((py + ph / 3)) 1200; sleep $((W_NAP * 2))
              # And as the reply check swipes a bubble (85 % to 30 % of its width, 450 ms), which is what starts swipe-to-reply.
              adb shell input swipe $((px + pw * 85 / 100)) $((py + ph * 2 / 3)) $((px + pw * 30 / 100)) $((py + ph * 2 / 3)) 450; sleep $((W_NAP * 3))
              adb logcat -d -s SusNav:I > "$OUT/.sw.txt"; widget_look
              grep -q 'message swipe *$' "$OUT/.sw.txt" && fail "swipe $where: a sideways drag in the page started swipe-to-reply" || echo "swipe $where: no swipe-to-reply from the page"
              grep -q 'swipe back on' "$OUT/.sw.txt" && fail "swipe $where: a sideways drag in the page started a back swipe" || echo "swipe $where: no back swipe started from the page"
              case "$(wu at | cut -d' ' -f5-6)" in "full=$([ $where = full ] && echo 1 || echo 0) w_demosudoku2") echo "swipe $where: a sideways drag in the page left it where it was" ;; *) fail "swipe $where: a sideways drag in the page navigated away" ;; esac
              if grep -q 'in widget' "$OUT/.sw.txt"; then echo "swipe $where: the touch was seen as the page's"; else echo "::warning::swipe $where: no 'in widget' line"; fi
              wshot "$P-$where"
            done
            adb shell input keyevent 4; sleep $((W_NAP * 3)); widget_look
            # The controls, without a page under the finger. Back: the same slow drag on a whole message of this chat, where
            # the app says it is (demo-reply-where: the topmost whole bot message, else our newest), must start the back
            # swipe. Under Deep glass the card fills most of the screen, so a fixed offset above it lands on the header or
            # the page: the line is taken only clear of the header (top fifth), the composer ($WBOTTOM) and the live page
            # (with a margin), else the chat is dragged to older messages and asked again. Reply: the reply check's own swipe
            # on a bot bubble of "Trip to Varmond" must start swipe-to-reply. Either failing would make the checks above prove
            # nothing.
            BY=""; BWHAT=""
            for try in 1 2 3 4; do
              widget_look
              PG=""; read -r px py pw ph rest < <(wu at) && PG=1
              before=$(adb logcat -d -s Suslik:I | grep -c "reply geometry: " || true)
              front_link settings/demo-reply-where; sleep 3
              while read -r kind id x1 y1 x2 y2 _; do
                [ -n "${y2:-}" ] || continue
                y=$(( (y1 + y2) / 2 ))
                [ "$y1" -ge $((WH / 5)) ] && [ "$y2" -le "$WBOTTOM" ] || continue
                [ -n "$PG" ] && [ "$y" -ge $((py - 40)) ] && [ "$y" -le $((py + ph + 40)) ] && continue
                BY=$y; BWHAT="$kind message $id ($y1-$y2)"; break
              done < <(adb logcat -d -s Suslik:I | grep "reply geometry: " | tail -n +$((before + 1)) | sed 's/.*reply geometry: //')
              [ -n "$BY" ] && break
              echo "swipe control $try: no whole message clear of the page$([ -n "$PG" ] && echo " (page $py+$ph)"), dragging the chat to older ones"
              widget_chat_drag down
            done
            if [ -n "$BY" ]; then
              adb shell input swipe 140 $BY $((WW - 20)) $BY 1200; sleep $((W_NAP * 3))
              adb logcat -d -s SusNav:I > "$OUT/.swc.txt"
              grep -q 'in widget' "$OUT/.swc.txt" && fail "swipe control: the drag at y=$BY landed in the page"
              grep -q 'swipe back on' "$OUT/.swc.txt" && echo "swipe control: a sideways drag on the chat ($BWHAT, y=$BY) started the back swipe" || fail "swipe control: a sideways drag on the chat ($BWHAT, y=$BY) started no back swipe, so the check above proves nothing"
              wshot "$P-control"
            else fail "swipe control: no whole message clear of the page and the composer, after 4 tries"; fi
            # As the reply check does it (smoke page reply): drafts cleared, the chat opened until a dump shows it, then the bubble.
            front_link chats; sleep 4 # a clean stack, whatever the back control left half done
            front_link settings/demo-drafts-clear; sleep 2
            for _ in 1 2 3; do front_link settings/demo-surface-chat; sleep 8; dump "$OUT/.rep.xml"; grep -q 'text="Settings"' "$OUT/.rep.xml" || break; done
            # The reply check's own swipe (reply_swipe): it must open the reply bar, or 'no swipe-to-reply from the page' above
            # proves nothing. A page that is not on screen must not refuse it either.
            REPLY_SWIPE=""
            before=$(adb logcat -d -s SusNav:I | grep -c 'message swipe refused' || true)
            reply_swipe "$P-reply-control" && REPLY_SWIPE=1
            [ "$(adb logcat -d -s SusNav:I | grep -c 'message swipe refused' || true)" -gt "$before" ] && fail "swipe control: a page that is not on screen refused the reply swipe"
            [ -n "$REPLY_SWIPE" ] && echo "swipe control: the reply check's swipe on a bot message opened the reply bar" || fail "swipe control: the reply check's swipe on a bot message opened no reply bar, so 'no swipe-to-reply from the page' is not proven"
            wshot "$P-reply-control"
            front_link settings/demo-reply-clear-input; sleep 1
            adb shell input keyevent 4; sleep 2
            continue ;;
          widget-crash)
            # A renderer crash costs the widget, not the app: same process, no fatal, the card says so, a tap brings the page
            # back with its board. In the chat, and full screen (back to the card).
            [ "${1%%x*}-$theme" = 1080-light ] || continue
            P="capture-1080-$theme-widget-crash"
            widget_screen
            adb logcat -c; front_link settings/demo-widget
            widget_wait w_demosudoku2 || { fail "crash: no live page"; continue; }
            widget_enter "crash"
            pid0=$(adb shell pidof $PKG | tr -d '\r')
            for where in chat full; do
              if [ "$where" = full ]; then
                read -r i y1 < <(wu fullbtn); adb shell input tap "$i" "$y1"
                for n in 1 2 3 4 5 6 7 8 9 10; do sleep "$W_NAP"; widget_look; case "$(wu at | cut -d' ' -f5)" in full=1) break ;; esac; done
                case "$(wu at | cut -d' ' -f5)" in full=1) ;; *) fail "crash: full screen did not open"; continue ;; esac
              fi
              read -r px py pw ph rest < <(wu at)
              adb logcat -c; front_link settings/demo-widget-crash
              for n in $(seq 1 30); do sleep "$W_NAP"; adb logcat -d -s SusWidget:I | grep -q 'page released' && break; done
              sleep $((W_NAP * 3))
              adb logcat -d > "$OUT/$P-$where-logcat.txt"; wshot "$P-$where-1-stopped"
              grep -q 'widget renderer gone' "$OUT/$P-$where-logcat.txt" && echo "crash $where: renderer gone, page released" || fail "crash $where: no renderer gone in the log"
              if grep -A2 'FATAL EXCEPTION' "$OUT/$P-$where-logcat.txt" | grep -q "Process: $PKG"; then fail "crash $where: the app crashed"; fi
              pid1=$(adb shell pidof $PKG | tr -d '\r')
              [ -n "$pid1" ] && [ "$pid1" = "$pid0" ] && echo "crash $where: the app lived, pid $pid1" || fail "crash $where: the app's process changed ($pid0 -> $pid1)"
              widget_look; wu at >/dev/null && fail "crash $where: a page went live by itself after a crash"
              # The card is in the chat again, at its old place when it was the chat's; the tap restarts it.
              if [ "$where" = full ]; then sleep $((W_NAP * 3)); fi
              adb shell input tap $((px + pw / 2)) "$([ "$where" = full ] && echo "$WPY" || echo $((py + ph / 2)))"
              widget_wait w_demosudoku2 && echo "crash $where: a tap restarted the page" || fail "crash $where: a tap did not restart the page"
              widget_same "crash $where restarted"
              wshot "$P-$where-2-restarted"
              WPY=$((py + ph / 2))
            done
            adb shell input keyevent 4; sleep $((W_NAP * 2)); continue ;;
          widget-frames)
            # The frame half: whatever frames the page makes, nothing may reach the canary, by TCP or UDP. A renderer that
            # crashes on it has shown nothing either, but is reported.
            [ "${1%%x*}-$theme" = 1080-light ] || continue
            P="capture-1080-$theme-widget-frames"
            guest_pcap_start
            canary_up "$OUT/$P-canary.log"
            front_link settings/demo-widget-frames
            for _ in $(seq 1 45); do adb logcat -d -s SusWidget:I | grep -qE 'SUSPROBE done|widget renderer gone' && break; sleep 8; done
            sleep 30 # STUN goes out over seconds
            wshot "$P"
            adb logcat -d -s SusWidget:I > "$OUT/$P-logcat.txt"
            kill $CANARY 2>/dev/null
            guest_pcap_stop "$OUT/$P-guest.pcap"
            probe_verdict "$OUT/$P-logcat.txt" "frames" "$OUT/$P-canary.log"
            grep -q 'widget renderer gone' "$OUT/$P-logcat.txt" && echo "::warning::frames: the renderer crashed on this page"
            adb shell input keyevent 4; sleep 2; continue ;;
          widget-flow) widget_pair "$1" '1080-light|720-night' && widget_flow "capture-${1%%x*}-$theme-widget-flow" demo-widget w_demosudoku2 1 "$([ "${1%%x*}-$theme" = 1080-light ] && echo 1)"; continue ;;
          widget-bot) widget_pair "$1" '1080-night|720-light' && widget_flow "capture-${1%%x*}-$theme-widget-bot" demo-widget-bot w_demobot 0 ""; continue ;;
          files)
            # Files (owner: "all files on left menu — see all files from all chats; in each chat press on the
            # header and there see files from that chat"). Real taps: side menu → Files lists every demo file; the Photos
            # kind keeps photos; a photo opens in the media viewer; PDF, a PDF opens with the app chooser; a long
            # press shows the file in its chat; a chat's header lists that chat's files. Kinds are set by demo link (the
            # kind sheet is Telegram X's radio sheet, drawn rows); finding (sort, filter chips, search) is checked after.
            FI="capture-${1%%x*}-$theme-files"
            flog() { adb logcat -d -s Suslik:I | grep "files $1" | tail -n +$((${2:-0} + 1)) | tail -1 | sed "s/.*files //"; }
            fcount() { adb logcat -d -s Suslik:I | grep -c "files $1" || true; }
            front_link chats; sleep 3; dump "$OUT/.fi.xml"; tap "$OUT/.fi.xml" menubtn; sleep 2
            n0=$(fcount "all:")
            dump "$OUT/.fi.xml"; tap "$OUT/.fi.xml" drawerrow 8 || fail "files ($FI): no Files row in the side menu"; sleep 5
            # Thumbnails arriving redraw their own rows only (owner: "each loading of the preview is refreshing the screen"):
            # after the first list, no more whole-list rebuilds while the photos' pictures come in.
            sleep 4; r=$(adb logcat -d -s Suslik:I | grep "files rebuild" | tail -1 | sed 's/.*files rebuild //'); th=$(adb logcat -d -s Suslik:I | grep -c "files thumb " || true)
            [ "${th:-0}" -ge 1 ] && [ "${r:-0}" -le 1 ] && echo "files: $th thumbnails in place, $r whole-list draw" || fail "files ($FI): thumbnails rebuilt the list ($r rebuilds for $th thumbnails)"
            dump "$OUT/.fi.xml"; shot "$FI-1-all"
            t=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" title 2>/dev/null); [ "$t" = Files ] && echo "files: the side menu opened Files" || fail "files ($FI): the side menu row opened '$t'"
            l=$(flog "all:" "$n0"); n=$(echo "$l" | tr '|' '\n' | grep -c '@' || true)
            [ "${n:-0}" -ge 11 ] && echo "files: $n files from every chat" || fail "files ($FI): $n files listed (${l:-nothing})"
            n0=$(fcount "image:")
            front_link settings/demo-files-set-type=image; sleep 4
            l=$(flog "image:" "$n0"); l=${l%% || *}
            if [ -n "$l" ] && ! echo "$l" | tr '|' '\n' | grep -v '^\s*$' | grep -viqE '\.(png|jpe?g|webp|gif|heic)\s*@'; then echo "files: Photos keeps photos ($l)"; else fail "files ($FI): the Photos chip did not keep photos (${l:-nothing})"; fi
            dump "$OUT/.fi.xml"; shot "$FI-2-photos"
            n0=$(fcount "open")
            xy=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" filerow) && adb shell input tap $xy; sleep 4
            l=$(flog "open" "$n0"); case "$l" in *"as media"*) echo "files: a photo opened in the media viewer ($l)" ;; *) fail "files ($FI): a photo did not open in the media viewer (${l:-nothing})" ;; esac
            shot "$FI-3-photo-open"; adb shell input keyevent 4; sleep 2
            front_link settings/demo-files-set-type=pdf; sleep 4
            dump "$OUT/.fi.xml"; shot "$FI-4-documents"
            n0=$(fcount "open")
            xy=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" filerow) && adb shell input tap $xy; sleep 5
            l=$(flog "open" "$n0"); case "$l" in *"as document"*) echo "files: a document opened with the chooser ($l)" ;; *) fail "files ($FI): a document did not open (${l:-nothing})" ;; esac
            shot "$FI-5-document-open"; adb shell input keyevent 4; sleep 2
            # Select several (owner: "select multiple and share or zip"): a long press selects, taps add, the
            # header shares all three and zips all three (real taps; the header's buttons are found by their labels).
            front_link settings/demo-files-set-clear; sleep 4
            dump "$OUT/.fi.xml"; xy0=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" filerow 0); xy1=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" filerow 1); xy2=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" filerow 2)
            if [ -n "$xy2" ]; then
              adb shell input swipe $xy0 $xy0 900; sleep 2; adb shell input tap $xy1; sleep 1; adb shell input tap $xy2; sleep 2
              s=$(flog "selected"); [ "$s" = "selected 3" ] && echo "files: a long press and two taps selected 3" || fail "files ($FI): selection is '${s:-none}', not 3"
              dump "$OUT/.fi.xml"; shot "$FI-6-selected"
              hb() { grep -o "content-desc=\"$1\"[^>]*bounds=\"\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]\"" "$OUT/.fi.xml" | head -1 | sed 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]"/\1 \2 \3 \4/' | awk '{ print int(($1 + $3) / 2), int(($2 + $4) / 2) }'; }
              n0=$(fcount "share "); xy=$(hb Share); [ -n "$xy" ] && adb shell input tap $xy; sleep 6
              l=$(flog "share " "$n0"); [ "$l" = "share 3" ] && echo "files: Share handed 3 files to the share sheet" || fail "files ($FI): Share did not share 3 (${l:-nothing})"
              dump "$OUT/.fi.xml"; shot "$FI-7-share-sheet"; adb shell input keyevent 4; sleep 2
              # Share left selection: select again for Zip.
              dump "$OUT/.fi.xml"; xy0=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" filerow 0); xy1=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" filerow 1); xy2=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" filerow 2)
              adb shell input swipe $xy0 $xy0 900; sleep 2; adb shell input tap $xy1; sleep 1; adb shell input tap $xy2; sleep 2
              dump "$OUT/.fi.xml"; n0=$(fcount "zip "); xy=$(hb Zip); [ -n "$xy" ] && adb shell input tap $xy; sleep 8
              l=$(flog "zip " "$n0"); case "$l" in "zip 3 entries"*) echo "files: Zip made one zip of 3 ($l)" ;; *) fail "files ($FI): Zip did not zip 3 (${l:-nothing})" ;; esac
              shot "$FI-8-zip-offer"; adb shell input keyevent 4; sleep 2
            else fail "files ($FI): fewer than 3 file rows on screen"; fi
            # Meeting transcripts (owner: "in files we should also be able to see meeting transcripts (not audio)"):
            # the Transcripts chip lists only them; a tap opens the meeting at its Transcript tab; a transcript picked
            # there and a document picked under Docs zip together (2 entries).
            dump "$OUT/.fi.xml"; n0=$(fcount "transcript:")
            front_link settings/demo-files-set-type=transcript; sleep 5
            l=$(flog "transcript:" "$n0"); nt=$(echo "$l" | tr '|' '\n' | grep -c '@transcript' || true); no=$(echo "$l" | tr '|' '\n' | grep '@' | grep -vc '@transcript' || true)
            [ "${nt:-0}" -ge 1 ] && [ "${no:-0}" = 0 ] && echo "files: Transcripts lists $nt meeting transcripts" || fail "files ($FI): the Transcripts chip did not list only transcripts (${l:-nothing})"
            dump "$OUT/.fi.xml"; shot "$FI-10-transcripts"
            n0=$(fcount "open"); xy=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" filerow 0) && adb shell input tap $xy; sleep 6
            l=$(flog "open" "$n0"); case "$l" in *"as transcript"*) echo "files: a transcript opened its meeting ($l)" ;; *) fail "files ($FI): a transcript did not open (${l:-nothing})" ;; esac
            shot "$FI-11-transcript-open"; adb shell input keyevent 4; sleep 3
            dump "$OUT/.fi.xml"; xy=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" filerow 0) && adb shell input swipe $xy $xy 900; sleep 2
            front_link settings/demo-files-set-type=pdf; sleep 4
            dump "$OUT/.fi.xml"; xy=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" filerow 0) && adb shell input tap $xy; sleep 2
            s=$(flog "selected"); [ "$s" = "selected 2" ] && echo "files: a transcript and a document selected across filters" || fail "files ($FI): selection across filters is '${s:-none}', not 2"
            dump "$OUT/.fi.xml"; shot "$FI-12-transcript-and-doc"
            n0=$(fcount "zip "); xy=$(hb Zip); [ -n "$xy" ] && adb shell input tap $xy; sleep 8
            l=$(flog "zip " "$n0"); case "$l" in "zip 2 entries"*) echo "files: the transcript and the document zipped together ($l)" ;; *) fail "files ($FI): Zip of a transcript and a document gave (${l:-nothing})" ;; esac
            adb shell input keyevent 4; sleep 2
            files_find "$FI"
            # A chat's header: its own files.
            front_link settings/demo-chat; sleep 6; dump "$OUT/.fi.xml"
            n0=$(fcount "all chat=")
            # The title pill is drawn (not in the dump): its middle, level with the back button.
            read -r FW _ <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            by=$(python3 "$HERE/ui.py" "$OUT/.fi.xml" menubtn | cut -d' ' -f2); [ -n "$by" ] && adb shell input tap $((FW / 2)) $by; sleep 5
            dump "$OUT/.fi.xml"; shot "$FI-9-chat-files"
            l=$(flog "all chat=" "$n0")
            case "$l" in *resumable.py*upload-flow.png*|*upload-flow.png*resumable.py*) if echo "$l" | grep -q "Trip to Varmond"; then fail "files ($FI): the chat's files list other chats ($l)"; else echo "files: the header lists this chat's files ($l)"; fi ;; *) fail "files ($FI): the chat header did not list its files (${l:-nothing})" ;; esac
            adb shell input keyevent 4; sleep 2; adb shell input keyevent 4; sleep 1 ;;
          cards-all)
            # An answered checklist is compact (owner): its title, "✓ answer · date" and "Show the list (40)",
            # which unfolds the whole list in place, read-only (a real tap where the app says it is). No sheet.
            A="capture-${1%%x*}-$theme-cards-all"
            kb_hide; front_link settings/demo-cards-answered; sleep 6
            cards_where; shot "$A-1-card"
            case "$(cw top)" in *"answered true"*) ;; *) fail "cards-all ($A): the lowest card is not the answered one ($(cw top))" ;; esac
            if f=$(cards_reach fold); then
              read -r x y _ <<< "$f"
              k0=$(adb logcat -d -s Suslik:I | grep -c "card fold: " || true)
              adb shell input tap "$x" "$y"; sleep 3; shot "$A-2-list"
              l=$(card_fold_log "$k0")
              case "$l" in "unfolded, 40 of 40 rows"*) echo "cards-all: Show the list unfolded all 40 in place ($l)" ;; *) fail "cards-all ($A): a tap on Show the list did not unfold 40 rows (got: ${l:-nothing})" ;; esac
              f=$(cards_reach fold) && { read -r x y _ <<< "$f"; adb shell input tap "$x" "$y"; sleep 2; }
            else
              fail "cards-all ($A): no Show the list on the answered card ($(tr '\n' ';' < "$OUT/.cw.txt"))"
            fi
            ;;
          cards-pick)
            # The owner's 24-row pick card (2026-11-18: "this must be extended in the chat, not a popup"). A message in
            # the chat at full height: 8 whole rows and "Show all 24"; a real tap unfolds the rest in place with the card's
            # top still; "Show less" folds it back with the row under the finger; a real tap on the button answers it and
            # the card becomes "✓ answer · date" with "Show the list (24)", which unfolds read-only.
            P="capture-${1%%x*}-$theme-cards-pick"
            kb_hide; front_link settings/demo-cards-reset; sleep 12
            front_link settings/demo-cards-pick; sleep 6
            cards_where; shot "$P-1-folded"
            if f=$(cards_reach fold); then
              read -r x y words <<< "$f"
              case "$words" in "Show all 24") echo "cards-pick: 8 rows and '$words'" ;; *) fail "cards-pick ($P): no 'Show all 24' fold row ($f)" ;; esac
              shot "$P-1b-folded-end"
              k0=$(adb logcat -d -s Suslik:I | grep -c "card fold: " || true)
              adb shell input tap "$x" "$y"; sleep 3; shot "$P-2-unfolded"
              l=$(card_fold_log "$k0")
              # "unfolded, 24 of 24 rows, top A -> B (wanted A), fold row …": the card stays where it was.
              read -r t0 t1 <<< "$(echo "$l" | sed -n 's/.*top \(-\?[0-9]*\) -> \(-\?[0-9]*\) .*/\1 \2/p')"
              case "$l" in "unfolded, 24 of 24 rows"*) ;; *) fail "cards-pick ($P): the tap did not unfold 24 rows (got: ${l:-nothing})" ;; esac
              if [ -n "$t0" ] && [ $(( t1 > t0 ? t1 - t0 : t0 - t1 )) -le 2 ]; then echo "cards-pick: unfolded in place, card top $t0 -> $t1"; else fail "cards-pick ($P): the card moved when unfolding ($l)"; fi
              # Down to the end of the card by drags on it: "Show less" and the button on screen.
              if f=$(cards_reach fold); then
                read -r x y words <<< "$f"
                shot "$P-3-unfolded-end"
                case "$words" in "Show less") ;; *) fail "cards-pick ($P): no 'Show less' at the end of the unfolded card ($words)" ;; esac
                k0=$(adb logcat -d -s Suslik:I | grep -c "card fold: " || true)
                adb shell input tap "$x" "$y"; sleep 3; shot "$P-4-folded-again"
                l=$(card_fold_log "$k0")
                read -r r0 r1 <<< "$(echo "$l" | sed -n 's/.*fold row \(-\?[0-9]*\) -> \(-\?[0-9]*\).*/\1 \2/p')"
                case "$l" in "folded, 8 of 24 rows"*) ;; *) fail "cards-pick ($P): Show less did not fold back to 8 rows (got: ${l:-nothing})" ;; esac
                if [ -n "$r0" ] && [ $(( r1 > r0 ? r1 - r0 : r0 - r1 )) -le 2 ]; then echo "cards-pick: folded with the row under the finger ($r0 -> $r1)"; else fail "cards-pick ($P): the fold row jumped when folding ($l)"; fi
              else
                fail "cards-pick ($P): drags on the unfolded card never brought 'Show less' on screen ($(tr '\n' ';' < "$OUT/.cw.txt"))"; shot "$P-3-unfolded-end"
              fi
            else
              fail "cards-pick ($P): no 'Show all 24' reachable ($(tr '\n' ';' < "$OUT/.cw.txt"))"
            fi
            if f=$(cards_reach submit); then
              read -r x y <<< "$f"
              adb shell input tap "$x" "$y"; sleep 5
              cards_where; shot "$P-5-answered"
              case "$(cw top)" in *"answered true"*) echo "cards-pick: answered by a real tap" ;; *) fail "cards-pick ($P): the card is not answered after the tap ($(cw top))" ;; esac
              if f=$(cards_reach fold); then
                read -r x y words <<< "$f"
                case "$words" in "Show the list (24)") ;; *) fail "cards-pick ($P): the answered card has no 'Show the list (24)' ($words)" ;; esac
                k0=$(adb logcat -d -s Suslik:I | grep -c "card fold: " || true)
                adb shell input tap "$x" "$y"; sleep 3; shot "$P-6-answered-list"
                case "$(card_fold_log "$k0")" in "unfolded, 24 of 24 rows"*) ;; *) fail "cards-pick ($P): Show the list did not unfold the answered card" ;; esac
              else
                fail "cards-pick ($P): no fold row on the answered card ($(tr '\n' ';' < "$OUT/.cw.txt"))"
              fi
            else
              fail "cards-pick ($P): the button never came on screen ($(tr '\n' ';' < "$OUT/.cw.txt"))"
            fi
            ;;
          forward-sheet)
            # "Forward to" (owner: "allow to forward to itself, and chat selection there must be like a regular
            # chat list"): the regular chat list in picker mode, titled "Forward to…"; a real tap on this very chat (the
            # first row) forwards into it and comes back to it.
            F="capture-${1%%x*}-$theme-forward-sheet"
            # The demo bot's greeting lands a few seconds after start and moves its chat to the top: wait until the list's
            # first row stops changing, so "this chat" is the picker's first row too.
            front_link chats; prev=""; for _ in 1 2 3 4 5 6; do sleep 3; dump "$OUT/.fw.xml"; cur=$(python3 "$HERE/ui.py" "$OUT/.fw.xml" firstrow 2>/dev/null; grep -o 'text="[^"]*"' "$OUT/.fw.xml" | head -12 | tr -d '\n'); [ -n "$prev" ] && [ "$cur" = "$prev" ] && break; prev=$cur; done
            tap "$OUT/.fw.xml" firstrow; sleep 5
            n0=$(adb logcat -d -s Suslik:I | grep -c "forward " || true)
            front_link settings/demo-forward; sleep 4
            dump "$OUT/.fw.xml"; shot "$F-1-picker"
            t=$(python3 "$HERE/ui.py" "$OUT/.fw.xml" title 2>/dev/null)
            case "$t" in "Forward to"*) echo "forward-sheet: the picker is the chat list titled '$t'" ;; *) fail "forward-sheet ($F): no 'Forward to…' chat list (title '$t')" ;; esac
            tap "$OUT/.fw.xml" firstrow; sleep 5; shot "$F-2-forwarded"
            L=$(adb logcat -d -s Suslik:I | grep "forward " | tail -n +$((n0 + 1)))
            p=$(echo "$L" | grep -o "forward picked chat=[0-9-]* from=[0-9-]*" | tail -1)
            to=${p#*chat=}; to=${to%% *}; from=${p##*from=}
            [ -n "$p" ] && [ "$to" = "$from" ] && echo "forward-sheet: picked this chat ($to)" || fail "forward-sheet ($F): a tap on this chat did not pick it (log: ${p:-none})"
            echo "$L" | grep -q "forward done to=$to" && echo "forward-sheet: forwarded into this chat" || fail "forward-sheet ($F): no forward into this chat"
            dump "$OUT/.fw.xml"; python3 "$HERE/ui.py" "$OUT/.fw.xml" edit 0 >/dev/null && echo "forward-sheet: back in the chat" || fail "forward-sheet ($F): not back in the chat after forwarding"
            adb shell input keyevent 4; sleep 1 ;;
          mega-chat)
            # "Chat about these" (owner: "select multiple chats and create a mega chat — with context from
            # all the selected ones"): real taps: long-press one chat, tap another, the header's button; the new chat
            # opens titled after both, with the "From 2 chats" bar, and its first line links both.
            M="capture-${1%%x*}-$theme-mega-chat"
            # The long-press menu is a preview the UI dump misses: with the menu checks' demo state on, the app logs
            # where each action is (and the rows where each chat is). It is switched off again at the end.
            front_link settings/demo-menus-reset; sleep 12; front_link chats; sleep 4
            n0=$(adb logcat -d -s Suslik:I | grep -c "menus row" || true)
            front_link settings/demo-menus-where; sleep 2
            R=$(adb logcat -d -s Suslik:I | grep "menus row|" | tail -n +$((n0 + 1)) | sed 's/.*menus row|/menus row|/')
            mxy() { echo "$R" | grep -F "menus row|$1|" | tail -1 | awk -F'|' '{ print int(($3 + $5) / 2), int(($4 + $6) / 2) }'; }
            # The first two chats on screen (the archive row aside).
            A=$(echo "$R" | cut -d'|' -f2 | grep -v '^ARCHIVE$' | sed -n 1p); B=$(echo "$R" | cut -d'|' -f2 | grep -v '^ARCHIVE$' | sed -n 2p)
            a=$(mxy "$A"); b=$(mxy "$B")
            if [ -z "$a" ] || [ -z "$b" ]; then fail "mega-chat ($M): rows not found ($A: '$a', $B: '$b')"
            else
              # A long-press opens the chat's menu; "Select" starts selecting; a tap adds the second chat.
              o0=$(adb logcat -d -s Suslik:I | grep -c "menus options end" || true)
              adb shell input swipe $a $a 900
              for _ in 1 2 3 4 5 6 7 8; do sleep 1; [ "$(adb logcat -d -s Suslik:I | grep -c "menus options end" || true)" -gt "$o0" ] && break; done
              O=$(adb logcat -d -s Suslik:I | grep -E "menus option\||menus options end" | sed 's/^.*menus option/menus option/')
              sxy=$(echo "$O" | awk -F'|' 'tolower($2) == "select" { x = int(($3 + $5) / 2); y = int(($4 + $6) / 2) } END { if (x) print x, y }')
              if [ "$(adb logcat -d -s Suslik:I | grep -c "menus options end" || true)" -gt "$o0" ] && [ -n "$sxy" ]; then adb shell input tap $sxy
              else fail "mega-chat ($M): no Select in the chat's menu"; fi
              sleep 3; adb shell input tap $b; sleep 2
              # No links while selecting (an intent brings the app forward and ends the selection): the button, labelled
              # "Chat about these", shows only with two chats selected; a tap during the menu's closing is tried again.
              dump "$OUT/.mc.xml"; xy=$(python3 "$HERE/ui.py" "$OUT/.mc.xml" text "Chat about these")
              [ -n "$xy" ] || { echo "mega-chat: no button after the second tap, tapping again"; adb shell input tap $b; sleep 2; dump "$OUT/.mc.xml"; xy=$(python3 "$HERE/ui.py" "$OUT/.mc.xml" text "Chat about these"); }
              shot "$M-1-selected"
              g=""; [ -n "$xy" ] && g=" at $xy"
              case "$g" in
                " at "*)
                  read -r _ x y <<< "$g"
                  m0=$(adb logcat -d -s Suslik:I | grep -c "chat merge: made\|sources bar" || true)
                  adb shell input tap "$x" "$y"; sleep 8
                  L=$(adb logcat -d -s Suslik:I | grep "chat merge: made\|sources bar" | tail -n +$((m0 + 1)))
                  shot "$M-2-chat"
                  echo "$L" | grep -q "chat merge: made" && echo "mega-chat: $(echo "$L" | grep -o 'made [0-9]* from [0-9,]*' | tail -1)" || fail "mega-chat ($M): the button made no chat"
                  echo "$L" | grep -q "sources bar: From 2 chats" && echo "mega-chat: the new chat shows 'From 2 chats'" || fail "mega-chat ($M): no 'From 2 chats' bar (log: $L)"
                  # The chat on screen is the new one about exactly those two (its bar names their ids; the title sits in
                  # the header's avatar pill, which the dump does not read).
                  made=$(echo "$L" | grep -o 'made [0-9]* from [0-9,]*' | tail -1); src=${made##* from }
                  echo "$L" | grep -q "sources bar: From 2 chats ($src)" && echo "mega-chat: the open chat is the one about $src" || fail "mega-chat ($M): the open chat is not the one made from $src"
                  adb shell input keyevent 4; sleep 2 ;;
                *) fail "mega-chat ($M): no 'Chat about these' button with two chats selected (got: ${g:-nothing})"; adb shell input keyevent 4; sleep 1 ;;
              esac
            fi
            front_link settings/demo-menus-off; sleep 12; front_link chats; sleep 2
            ;;
          folders)
            # Chat folders (owner: AI folders, a chat in several, automatic + suggestions + manual): the demo
            # server's folders as tabs; a real swipe moves between them and each shows only its chats ("Week plan" is
            # in two); "Add to folder" from a chat's long-press (real taps, the folder picked in Telegram X's chooser);
            # a suggestion accepted from the tab menu; a folder renamed in Telegram X's folder editor.
            Fo="capture-${1%%x*}-$theme-folders"
            read -r FW FH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            rows() { local n; for n in 1 2 3; do dump "$OUT/.rows.xml"; python3 "$HERE/ui.py" "$OUT/.rows.xml" rows | awk -F'|' -v w="$FW" '$3 >= 0 && $3 < w' > "$OUT/.rows"; [ -s "$OUT/.rows" ] && return 0; sleep 2; done; }
            row() { grep -F "menus row|$1|" "$OUT/.rows" | head -1; }
            rowxy() { row "$1" | awk -F'|' '{ print int(($3 + $5) / 2), int(($4 + $6) / 2) }'; }
            titles() { cut -d'|' -f2 "$OUT/.rows" | grep -v ARCHIVE | sort | tr '\n' ',' ; }
            opts_count() { adb logcat -d -s Suslik:I | grep -c "menus options end" || true; }
            opts_wait() {
              local n; : > "$OUT/.opts"
              for n in 1 2 3 4 5 6; do sleep 1; [ "$(opts_count)" -gt "$1" ] && break; done
              [ "$(opts_count)" -gt "$1" ] || return 1
              adb logcat -d -s Suslik:I | grep -E "menus option\||menus options end" | sed 's/^.*menus option/menus option/' | tac \
                | awk 'NR == 1 { next } /options end/ { exit } { print }' > "$OUT/.opts"
              [ -s "$OUT/.opts" ]
            }
            optxy() { awk -F'|' -v t="$1" 'tolower($2) == tolower(t) { print int(($3 + $5) / 2), int(($4 + $6) / 2); exit }' "$OUT/.opts"; }
            pick() { local xy; xy=$(optxy "$1"); [ -n "$xy" ] || { fail "folders ($Fo): no \"$1\" in the menu (has: $(cut -d'|' -f2 "$OUT/.opts" | tr '\n' ','))"; adb shell input keyevent 4; sleep 1; return 1; }; adb shell input tap $xy; sleep 3; }
            hold() { local xy b; rows; xy=$(rowxy "$1"); [ -n "$xy" ] || { fail "folders ($Fo): no row \"$1\""; return 1; }; b=$(opts_count); adb shell input swipe $xy $xy 900; opts_wait "$b" || fail "folders ($Fo): no menu on \"$1\""; }
            tabs() { local b; b=$(adb logcat -d -s Suslik:I | grep -c "folders tabs:" || true); front_link settings/demo-folders-tabs; sleep 2; adb logcat -d -s Suslik:I | grep "folders tabs:" | tail -n +$((b + 1)) | tail -1 | sed 's/.*folders tabs: //'; }
            # Real taps on tab i (0 = All) where the app says each tab is. The strip scrolls with the selected tab and a
            # deep link puts the list back on All (strip at its start): positions are read just before each tap or hold.
            tabxy() { local t; t=$(tabs); sleep 1; echo "${t##* at=}" | tr ';' '\n' | sed -n "$(( $1 + 1 ))p" | tr ',' ' '; }
            # Tab 1 is tapped for real where the app says it is; the others are selected by link (on the emulator the
            # scrolled strip's positions went stale between reading and tapping).
            tab() { if [ "$1" = 1 ]; then local xy; xy=$(tabxy 1); [ -n "$xy" ] && adb shell input tap $xy; else front_link "settings/demo-folders-tab-$1"; fi; sleep 3; }
            tabhold() { local b; front_link "settings/demo-folders-tab-$1"; sleep 2; b=$(opts_count); front_link settings/demo-folders-tabmenu; opts_wait "$b" || fail "folders ($Fo): no menu on tab $1"; }
            DP=$(( $(adb shell wm density | tr -d '\r' | tail -1 | sed 's/.*: //') ))
            front_link settings/demo-menus-reset; sleep 12; front_link chats; sleep 5
            t=$(tabs); TABS_AT=${t##* at=}; echo "folders: tabs ${t% at=*}"
            case "$t" in "ALL|📁 Folder 1|📧 Mail|🗓️ Plans|💻 Work"[" |"]*) ;; *) fail "folders ($Fo): tabs are '$t'" ;; esac
            rows; shot "$Fo-1-all"; all=$(titles)
            # The first tap right after the list opens is sometimes lost on the emulator: once more if All is still showing.
            tab 1; rows; case "$(titles)" in *"Mail triage,"*) echo "folders: the first tab tap was lost, tapping again"; tab 1; rows ;; esac
            shot "$Fo-2-folder-1"; f=$(titles)
            [ "$f" = "Chat A,Follow-up with Blake,Meeting 1," ] && echo "folders: Folder 1 shows its 3 chats" || fail "folders ($Fo): Folder 1 shows '$f'"
            tab 3; rows; p=$(titles); tab 4; rows; shot "$Fo-3-work"; w=$(titles)
            case "$p" in *"Week plan,"*) ;; *) fail "folders ($Fo): Plans lacks Week plan ($p)" ;; esac
            case "$w" in *"Code review,"*"Week plan,"*) echo "folders: Week plan is in Plans and in Work" ;; *) fail "folders ($Fo): Work shows '$w'" ;; esac
            case "$w" in *"Trip to Varmond"*) fail "folders ($Fo): Varmond in Work before it was added" ;; esac
            # The folders dropdown (owner: "in tabs where there are folders, I need a dropdown list with them"):
            # from All, a real tap on the round button left of search, then Work (last, off the strip at 720 px): Work's tab
            # is selected and in view, and the list is Work's.
            tab 0; rows; dump "$OUT/.fo.xml"
            dxy=$(python3 "$HERE/ui.py" "$OUT/.fo.xml" text "All folders" 2>/dev/null); b=$(opts_count)
            if [ -n "$dxy" ]; then
              adb shell input tap $dxy
              if opts_wait "$b"; then
                shot "$Fo-2b-dropdown"
                echo "folders: dropdown rows: $(cut -d'|' -f2 "$OUT/.opts" | tr '\n' ',')"
                wxy=$(awk -F'|' 'index(tolower($2), "💻 work") == 1 { print int(($3 + $5) / 2), int(($4 + $6) / 2); exit }' "$OUT/.opts")
                if [ -n "$wxy" ]; then adb shell input tap $wxy; sleep 3
                  t=$(tabs); cur=$(echo "$t" | sed -n 's/.* current=\([0-9]*\).*/\1/p'); wx=$(echo "${t##* at=}" | tr ';' '\n' | sed -n '5p' | cut -d, -f1)
                  rows; shot "$Fo-2c-dropdown-work"; w2=$(titles)
                  [ "$cur" = 4 ] && echo "folders: the dropdown selected Work" || fail "folders ($Fo): after the dropdown the current tab is $cur, not Work (4)"
                  [ -n "$wx" ] && [ "$wx" -gt $((DP * 50 / 160)) ] && [ "$wx" -lt $((FW - DP * 100 / 160)) ] && echo "folders: Work's tab is in view (x=$wx)" || fail "folders ($Fo): Work's tab is not in the strip's view (x=$wx)"
                  case "$w2" in *"Code review,"*) echo "folders: the list is Work's" ;; *) fail "folders ($Fo): after the dropdown the list shows '$w2'" ;; esac
                else fail "folders ($Fo): no Work in the dropdown"; adb shell input keyevent 4; fi
              else fail "folders ($Fo): the dropdown button opened nothing"; fi
            else fail "folders ($Fo): no folders dropdown button"; fi
            # Add to folder: back to All, hold the chat, "Add to folder", pick Work (4th) under "Choose folder".
            tab 0; rows
            # The one glass folder sheet (2026-11-11 polish): a tick per folder; tap Work where the app says it is.
            r0=$(adb logcat -d -s Suslik:I | grep -c "chat folders row|" || true)
            hold "Trip to Varmond" && pick "Add to folder"
            sleep 2; dump "$OUT/.fo.xml"; shot "$Fo-4-chooser"
            xy=$(adb logcat -d -s Suslik:I | grep "chat folders row|" | tail -n +$((r0 + 1)) | grep "|💻 Work|" | tail -1 | awk -F'|' '{ print $3, $4 }')
            a0=$(adb logcat -d -s Suslik:I | grep -c "chat folders: added to" || true)
            if [ -n "$xy" ]; then adb shell input tap $xy; sleep 3; shot "$Fo-4b-chooser"
              [ "$(adb logcat -d -s Suslik:I | grep -c "chat folders: added to" || true)" -gt "$a0" ] && echo "folders: ticked Work in the glass sheet" || fail "folders ($Fo): the tap on Work in the sheet did not add"
            else fail "folders ($Fo): Add to folder opened no glass folder sheet"; fi
            adb shell input keyevent 4; sleep 2
            tab 4; rows; shot "$Fo-5-added"; w=$(titles)
            case "$w" in *"Trip to Varmond,"*) echo "folders: Add to folder put Varmond in Work" ;; *) fail "folders ($Fo): Work after adding shows '$w'" ;; esac
            # The suggestions (Week plan for Folder 1, Trip to Varmond for Trips, each with its reason), from the glass pill at the bottom of the chat
            # list (a real tap on it): their list opens, one row per chat. Several at once (owner: "multi
            # select suggestions and do batch actions"): a long press on a row selects it, Select all in the header takes
            # the other, Accept adds both; the pill goes once none wait. The rows say where they are in the log.
            tab 0; sleep 1; dump "$OUT/.fo.xml"; shot "$Fo-6-banner"
            # The pill counts the rows the list will show (one per chat), not the server's suggestion objects.
            bxy=$(python3 "$HERE/ui.py" "$OUT/.fo.xml" text "2 folder suggestions" 2>/dev/null)
            sg_n() { adb logcat -d -s Suslik:I | grep -c "folder suggestions rows end" || true; }
            sg_wait() { local n; for n in 1 2 3 4 5 6; do sleep 1; [ "$(sg_n)" -gt "$1" ] && return 0; done; return 1; }
            sg_rows() { adb logcat -d -s Suslik:I | grep -E "folder suggestions row\||folder suggestions rows end" | sed 's/^.*folder suggestions row/row/' | tac | awk 'NR == 1 { print; next } /rows end/ { exit } { print }' | tac > "$OUT/.sg"; }
            sg_sel() { grep "rows end" "$OUT/.sg" | sed 's/.*selected=//'; }
            sg_hb() { grep -o "content-desc=\"$1\"[^>]*bounds=\"\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]\"" "$OUT/.fo.xml" | head -1 | sed 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]"/\1 \2 \3 \4/' | awk '{ print int(($1 + $3) / 2), int(($2 + $4) / 2) }'; }
            b=$(sg_n)
            if [ -n "$bxy" ]; then adb shell input tap $bxy; sg_wait "$b" && echo "folders: the banner opened the suggestions" || fail "folders ($Fo): a tap on the banner opened no suggestions list"
            else fail "folders ($Fo): no '2 folder suggestions' banner on the chat list"; fi
            sg_rows; dump "$OUT/.fo.xml"; shot "$Fo-6a-suggestions"
            # Each row says why, in the server's words, under where the chat goes.
            grep -qE 'content-desc="Week plan, → [^"]*Folder 1, Items for Blake, like Follow-up with Blake"' "$OUT/.fo.xml" && grep -qE 'content-desc="Trip to Varmond, → [^"]*Trips, Suslik would file this · A trip, like your Golvik chats"' "$OUT/.fo.xml" && echo "folders: each row shows its reason" || fail "folders ($Fo): a row has no reason line"
            # Nothing in a row is cut (the owner: reasons readable in full): the reason wraps and the row grows.
            if grep -q '|cut=yes|' "$OUT/.sg"; then fail "folders ($Fo): a suggestion row's text is cut: $(grep '|cut=yes|' "$OUT/.sg" | cut -d'|' -f2 | tr '\n' ',')"
            elif grep -q '|cut=no|' "$OUT/.sg"; then echo "folders: no suggestion row is cut ($(grep -o 'lines=[0-9]*' "$OUT/.sg" | tr '\n' ' '))"
            else fail "folders ($Fo): the suggestion rows did not say whether they are cut"; fi
            [ "$(grep -c '^row|' "$OUT/.sg")" = 2 ] && echo "folders: one row per suggested chat (2)" || fail "folders ($Fo): the suggestions list has $(grep -c '^row|' "$OUT/.sg") rows, not 2"
            xy=$(grep -F "row|Week plan|" "$OUT/.sg" | head -1 | awk -F'|' '{ print $3, $4 }')
            if [ -n "$xy" ]; then
              b=$(sg_n); adb shell input swipe $xy $xy 900; sg_wait "$b"; sleep 1; sg_rows
              [ "$(sg_sel)" = 1 ] && grep -qF "row|Week plan|" "$OUT/.sg" && grep -F "row|Week plan|" "$OUT/.sg" | grep -q '|on$' && echo "folders: a long press selected the suggestion" || fail "folders ($Fo): after a long press the selection is '$(sg_sel)'"
              dump "$OUT/.fo.xml"; shot "$Fo-6b-suggestions-selected"
              for d in "Select all" "Accept" "Move to folder…" "New folder…" "Dismiss"; do [ -n "$(sg_hb "$d")" ] || fail "folders ($Fo): the selection bar has no \"$d\""; done
              b=$(sg_n); xy=$(sg_hb "Select all"); [ -n "$xy" ] && adb shell input tap $xy; sg_wait "$b"; sleep 1; sg_rows
              [ "$(sg_sel)" = 2 ] && echo "folders: Select all took both" || fail "folders ($Fo): after Select all the selection is '$(sg_sel)', not 2"
              shot "$Fo-6c-suggestions-all"
              n0=$(adb logcat -d -s Suslik:I | grep -c "folder suggestions: batch of" || true)
              xy=$(sg_hb "Accept"); [ -n "$xy" ] && adb shell input tap $xy; sleep 4
              l=$(adb logcat -d -s Suslik:I | grep "folder suggestions: batch of" | tail -n +$((n0 + 1)) | tail -1 | sed 's/.*folder suggestions: //')
              [ "$l" = "batch of 2, refused 0" ] && echo "folders: Accept sent both, none refused" || fail "folders ($Fo): Accept of the selection: '${l:-nothing sent}'"
              dump "$OUT/.fo.xml"; shot "$Fo-6d-suggestions-accepted"
              grep -q 'content-desc="Accept"' "$OUT/.fo.xml" && fail "folders ($Fo): the selection bar stayed after Accept" || echo "folders: the selection closed after Accept"
            else fail "folders ($Fo): no Week plan row in the suggestions"; fi
            adb shell input keyevent 4; sleep 2
            dump "$OUT/.fo.xml"; python3 "$HERE/ui.py" "$OUT/.fo.xml" text "folder suggestion" >/dev/null 2>&1 && fail "folders ($Fo): the banner stayed after accepting the last suggestion" || echo "folders: the banner went with the last suggestion"
            tab 1; rows; w=$(titles)
            case "$w" in *"Week plan,"*) echo "folders: the accepted suggestion added Week plan to Folder 1" ;; *) fail "folders ($Fo): after accepting, Folder 1 shows '$w'" ;; esac
            # A chat's ⋮ → "Folders…" (owner): Code review is in Work only; untick Work by a real tap; the
            # Work tab stops listing it.
            front_link settings/demo-chat; sleep 6
            dump "$OUT/.fo.xml"; xy=$(python3 "$HERE/ui.py" "$OUT/.fo.xml" topright); b=$(opts_count)
            if [ -n "$xy" ]; then adb shell input tap $xy; opts_wait "$b" || fail "folders ($Fo): no ⋮ menu in the chat"; fi
            s0=$(adb logcat -d -s Suslik:I | grep -c "chat folders sheet:" || true)
            pick "Folders…"; sleep 2
            sh=$(adb logcat -d -s Suslik:I | grep "chat folders sheet:" | tail -n +$((s0 + 1)) | tail -1 | sed 's/.*chat folders sheet: //')
            echo "folders: Code review's sheet: $sh"
            case "$sh" in "💻 Work=on;"*) case "$sh" in *"=on;"*"=on"*) fail "folders ($Fo): Code review ticked in more than Work ($sh)" ;; *) echo "folders: the ticks match (Work only)" ;; esac ;;
              *) fail "folders ($Fo): the sheet does not show Code review in Work first ($sh)" ;; esac
            dump "$OUT/.fo.xml"; shot "$Fo-6b-chat-folders"
            xy=$(adb logcat -d -s Suslik:I | grep "chat folders row|💻 Work|" | tail -1 | awk -F'|' '{ print $3, $4 }')
            if [ -n "$xy" ]; then
              r0=$(adb logcat -d -s Suslik:I | grep -c "chat folders: removed" || true)
              adb shell input tap $xy; sleep 3
              [ "$(adb logcat -d -s Suslik:I | grep -c "chat folders: removed" || true)" -gt "$r0" ] && echo "folders: unticked Work" || fail "folders ($Fo): the tap on Work did not untick it"
            else fail "folders ($Fo): no Folders sheet"; fi
            adb shell input keyevent 4; sleep 1; front_link chats; sleep 3
            tab 4; rows; w=$(titles); shot "$Fo-6c-unticked"
            case "$w" in *"Code review,"*) fail "folders ($Fo): Work still lists Code review ($w)" ;; *) echo "folders: Work no longer lists Code review" ;; esac
            # Rename Work in Telegram X's folder editor (its name field is a real EditText).
            tabhold 4; pick "Edit Folder"; sleep 3
            exy=""; for _ in 1 2 3 4; do dump "$OUT/.fo.xml"; exy=$(python3 "$HERE/ui.py" "$OUT/.fo.xml" edit 0 2>/dev/null) && [ -n "$exy" ] && break; sleep 2; done
            shot "$Fo-7-editor"
            grep -qiE 'text="[^"]*(Invite|Excluded)' "$OUT/.fo.xml" && fail "folders ($Fo): the folder editor still has Telegram-only rows (invite links / exclusions)" || echo "folders: the editor has no invite links or exclusions"
            # ("Add chats" and the chat rows are drawn on a canvas, not in the dump: the screenshot shows them.)
            if [ -n "$exy" ]; then
              adb shell input tap $exy; sleep 1; adb shell input keyevent KEYCODE_MOVE_END
              for _ in $(seq 1 12); do adb shell input keyevent KEYCODE_DEL; done
              adb shell input text "Projects"; sleep 1
              # Keyboard down, then Telegram X's round done button where the screen has it (ui.py done): on a tablet a
              # taskbar takes the screen's bottom, so a place worked out from the screen's size (16 dp over a phone's
              # navigation bar) fell below the button and the rename was never saved. That place only if none is found.
              adb shell input keyevent 111; sleep 1; dump "$OUT/.fo.xml"; shot "$Fo-7b-typed"
              sxy=$(python3 "$HERE/ui.py" "$OUT/.fo.xml" done 2>/dev/null) || sxy=""
              [ -n "$sxy" ] && echo "folders: the editor's done button is at $sxy" || { sxy="$((FW - DP * 44 / 160)) $((FH - DP * 67 / 160))"; echo "folders: no done button in the dump, tapping $sxy"; }
              [ -n "$sxy" ] && adb shell input tap $sxy; sleep 4
              t=$(tabs); case "${t% at=*}" in *"💻 Project"*) echo "folders: renamed: ${t% at=*}" ;; *) fail "folders ($Fo): after renaming, tabs are '${t% at=*}'" ;; esac
            else fail "folders ($Fo): no name field in the folder editor"; adb shell input keyevent 4; fi
            shot "$Fo-8-renamed"
            front_link settings/demo-menus-off; sleep 12 ;;
          person-dossier)
            # A person's Info is what we know about them (owner: "in info must be what we know about the
            # person"): who, sourced facts, recent, open threads, contacts, sources; the voice folded at the bottom. Real taps:
            # long-press a fact → "Not right" strikes it; the Voice row opens the clips.
            PD="capture-${1%%x*}-$theme-person-dossier"
            front_link "person/v_blake?tab=info"; sleep 7
            dump "$OUT/.pd.xml"; shot "$PD-1-info"
            for want in "works at Company A" "Fact 1"; do
              grep -q "$want" "$OUT/.pd.xml" && echo "person-dossier: shows '$want'" || fail "person-dossier ($PD): no '$want' on Info"
            done
            grep -q 'text="Built from"' "$OUT/.pd.xml" && fail "person-dossier ($PD): the voice clips are open before the Voice row is tapped"
            xy=$(python3 "$HERE/ui.py" "$OUT/.pd.xml" text "Fact 1")
            if [ -n "$xy" ]; then
              # A held press (an `input swipe` in place can land as a tap on a busy emulator).
              # The options popup is drawn (not in the UI dump): in demo mode the app logs where each item is.
              n0=$(adb logcat -d -s Suslik:I | grep -c "menus options end" || true)
              adb shell input motionevent DOWN $xy; sleep 1.5; adb shell input motionevent UP $xy
              for _ in 1 2 3 4 5 6; do sleep 1; [ "$(adb logcat -d -s Suslik:I | grep -c "menus options end" || true)" -gt "$n0" ] && break; done
              shot "$PD-2-not-right"
              oxy=$(adb logcat -d -s Suslik:I | grep "menus option|Not right" | tail -1 | sed 's/^.*menus option/menus option/' | awk -F'|' '{ print int(($3 + $5) / 2), int(($4 + $6) / 2) }')
              if [ -n "$oxy" ]; then adb shell input tap $oxy; else fail "person-dossier ($PD): no 'Not right' on a long-pressed fact"; adb shell input keyevent 4; fi
              sleep 2; dump "$OUT/.pd.xml"
              grep -q 'Not right' "$OUT/.pd.xml" && fail "person-dossier ($PD): the menu is still open"
              grep -q "Fact 1" "$OUT/.pd.xml" && fail "person-dossier ($PD): the struck fact is still there" || echo "person-dossier: 'Not right' struck the fact"
              grep -q "works at Company A" "$OUT/.pd.xml" || fail "person-dossier ($PD): the strike left the Info tab"
              adb logcat -d -s Suslik:I | grep -q "dossier not right: Fact 1" && echo "person-dossier: the strike went to the server" || fail "person-dossier ($PD): the strike was not sent"
            else fail "person-dossier ($PD): no fact to long-press"; fi
            # Scroll down through the rest, collecting what was on screen.
            read -r PW PH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            : > "$OUT/.pd-all.xml"
            for i in 1 2 3 4 5 6 7 8 9 10 11 12; do
              adb shell input swipe $((PW / 2)) $((PH * 75 / 100)) $((PW / 2)) $((PH * 35 / 100)) 400; sleep 1
              dump "$OUT/.pd.xml"; cat "$OUT/.pd.xml" >> "$OUT/.pd-all.xml"
              [ "$i" = 3 ] && shot "$PD-3-middle"
              grep -q "9 clips" "$OUT/.pd.xml" && { adb shell input swipe $((PW / 2)) $((PH * 75 / 100)) $((PW / 2)) $((PH * 35 / 100)) 400; sleep 1; dump "$OUT/.pd.xml"; cat "$OUT/.pd.xml" >> "$OUT/.pd-all.xml"; break; }
            done
            shot "$PD-4-bottom"
            for want in "Thread 1" "2 meetings" "Updated"; do
              grep -q "$want" "$OUT/.pd-all.xml" && echo "person-dossier: shows '$want'" || fail "person-dossier ($PD): no '$want' on Info"
            done
            if tap "$OUT/.pd.xml" text "9 clips"; then
              sleep 2; for _ in 1 2; do adb shell input swipe $((PW / 2)) $((PH * 80 / 100)) $((PW / 2)) $((PH * 30 / 100)) 400; sleep 1; done
              dump "$OUT/.pd.xml"; shot "$PD-5-voice-open"
              grep -q 'text="Built from"' "$OUT/.pd.xml" && echo "person-dossier: the Voice row opened the clips" || fail "person-dossier ($PD): the Voice row did not open the clips"
            else fail "person-dossier ($PD): no Voice row at the bottom"; fi
            adb shell input keyevent 4; sleep 1 ;;
          secrets)
            # Settings → Secrets (the gateway web panel's secrets, editable on the phone too): set the phone up with the code, a key refused as typed then
            # set (field emptied, staged → applied), Google, Slack, a code change with its diff approved, a payment with
            # its screenshot denied (no fingerprint), lock and unlock, the card, the limits, payments off. Real taps on
            # rows (resource ids, or the text a row describes itself with) and on the sheets (where the app logs their
            # items); in the demo the fingerprint prompt is the glass "Touch to confirm" sheet. Values come from demo
            # links (adb typing drops characters). Every check reads only log lines after its mark.
            S="capture-${1%%x*}-$theme-secrets"
            read -r SW SH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            slog() { adb logcat -d -s Suslik:I | grep "$1" | tail -n +$(( $2 + 1 )); }
            smark() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            sans() { # sans <op> <mark>: the host's answer to op after the mark, waiting up to 10 s
              local i a; for i in 1 2 3 4 5 6 7 8 9 10; do a=$(slog "secrets answer" "$2" | grep "secrets answer $1 " | tail -1); [ -n "$a" ] && break; sleep 1; done; echo "${a#*secrets answer }"
            }
            slast() { local i r; for i in 1 2 3 4 5 6; do r=$(slog "$1" "$2" | tail -1); [ -n "$r" ] && break; sleep 1; done; echo "${r#*$1 }"; }
            swipe_up() { adb shell input swipe $((SW / 2)) $((SH * 70 / 100)) $((SW / 2)) $((SH * 40 / 100)) 400; sleep 1; }
            rid() { # rid <id>: a real tap on the row with that resource id, scrolling down to it when needed
              local i
              for i in 1 2 3 4 5 6; do
                dump "$OUT/.sec.xml"
                xy=$(ui "$OUT/.sec.xml" resid "$1") && { adb shell input tap $xy; return 0; }
                swipe_up
              done
              fail "secrets ($S): no row $1 on screen"; return 1
            }
            rtext() { # rtext <text>: a real tap on the row showing that text, scrolling down to it when needed
              local i
              for i in 1 2 3 4 5 6 7 8; do
                dump "$OUT/.sec.xml"
                # Only a row well inside the list (not half under the bar or the gesture area).
                xy=$(ui "$OUT/.sec.xml" text "$1") && [ "${xy#* }" -gt $((SH * 18 / 100)) ] && [ "${xy#* }" -lt $((SH * 82 / 100)) ] && { adb shell input tap $xy; return 0; }
                swipe_up
              done
              fail "secrets ($S): no row \"$1\" on screen"; return 1
            }
            sheet_pick() { # sheet_pick <mark> <title> <shot>: a real tap on a sheet item where the app drew it
              local n xy
              for n in 1 2 3 4 5 6 7 8; do sleep 1; [ "$(smark "menus options end")" -gt "$1" ] && break; done
              [ -n "$3" ] && shot "$S-$3"
              xy=$(slog "menus option|" "$OM" | grep "menus option|$2|" | tail -1 | sed 's/^.*menus option|[^|]*|//' | awk -F'|' '{ print int(($1 + $3) / 2), int(($2 + $4) / 2) }')
              [ -n "$xy" ] || { fail "secrets ($S): no \"$2\" in the sheet ($3)"; return 1; }
              OB=$(smark "menus options end"); OM=$(smark "menus option|") # a sheet this tap opens is read after this
              adb shell input tap $xy; sleep 2
            }
            T_TOUCH="Touch to confirm"; T_UNLINK="Unlink"; T_DONE="Done"
            touch_ok() { sheet_pick "$1" "$T_TOUCH" "$2"; }
            step() { A=$(smark "secrets answer"); OB=$(smark "menus options end"); OM=$(smark "menus option|"); }
            back() { adb shell input keyevent 4; sleep 2; }
            R=$(smark "secrets root:")
            front_link settings/demo-secrets-reset; sleep 1
            front_link settings/secrets; sleep 5
            shot "$S-01-root"
            case "$(slast "secrets root:" "$R")" in *"enrolled=false"*) echo "secrets: a fresh phone is not set up" ;; *) fail "secrets ($S): root says $(slast "secrets root:" "$R")" ;; esac
            # Set up with the code (the demo fills it in), confirmed by the key itself.
            step; R=$(smark "secrets root:"); rid btn_suslikSecureSetup; sleep 2
            shot "$S-02-code"
            dump "$OUT/.sec.xml"; xy=$(ui "$OUT/.sec.xml" exact "$T_DONE") && adb shell input tap $xy || adb shell input keyevent 66
            touch_ok "$OB" 03-confirm-setup
            case "$(sans device.enroll "$A")" in *"ok=true"*) echo "secrets: set up with the code" ;; *) fail "secrets ($S): set-up answered '$(sans device.enroll "$A")'" ;; esac
            sleep 2; shot "$S-04-set-up"
            case "$(slast "secrets root:" "$R")" in *"enrolled=true"*) ;; *) fail "secrets ($S): still not set up ($(slast "secrets root:" "$R"))" ;; esac
            # A key: refused as typed (the wrong kind of Slack token), then set; the field is empty once confirmed.
            K=$(smark "secrets keys:"); rid btn_suslikSecretsKeys; sleep 3
            shot "$S-05-keys"
            case "$(slast "secrets keys:" "$K")" in *"TEST_DUMMY_KEY=unset"*) ;; *) fail "secrets ($S): keys say $(slast "secrets keys:" "$K")" ;; esac
            # The last of 12 rows: opened by its link (a row found by text near the list's end was tapped unreliably).
            front_link settings/secrets-key-TEST_DUMMY_KEY; sleep 3
            C=$(smark "secrets check:"); front_link settings/demo-secrets-fill-bad; sleep 2
            shot "$S-06-key-refused-as-typed"
            case "$(slast "secrets check:" "$C")" in "slack_token_elsewhere") echo "secrets: a Slack token in another key is caught as typed" ;; *) fail "secrets ($S): the check said '$(slast "secrets check:" "$C")'" ;; esac
            C=$(smark "secrets check:"); front_link settings/demo-secrets-fill-value; sleep 2
            case "$(slast "secrets check:" "$C")" in ok) ;; *) fail "secrets ($S): a good value was checked '$(slast "secrets check:" "$C")'" ;; esac
            shot "$S-07-key-typed"
            step; P=$(smark "secrets apply"); rid btn_suslikSecureSet && touch_ok "$OB" 08-confirm-set
            case "$(sans secret.set "$A")" in *"ok=true STAGED"*) echo "secrets: set, staged" ;; *) fail "secrets ($S): set answered '$(sans secret.set "$A")'" ;; esac
            dump "$OUT/.sec.xml"; n=$(ui "$OUT/.sec.xml" editlen 0)
            [ "$n" = 0 ] && echo "secrets: the field is empty once sent" || fail "secrets ($S): the field still holds $n characters after sending"
            for i in 1 2 3 4 5 6 7 8 9 10; do slog "secrets apply" "$P" | grep -q "secrets apply secret.set APPLIED" && break; sleep 1; done
            slog "secrets apply" "$P" | grep -q "secrets apply secret.set APPLYING" && echo "secrets: applying" || fail "secrets ($S): no applying step"
            slog "secrets apply" "$P" | grep -q "secrets apply secret.set APPLIED" && echo "secrets: applied" || fail "secrets ($S): not applied ($(slog "secrets apply" "$P" | tail -1))"
            sleep 1; shot "$S-09-key-applied"
            K=$(smark "secrets keys:"); back; sleep 1
            case "$(slast "secrets keys:" "$K")" in *"TEST_DUMMY_KEY=set:WXYZ"*) echo "secrets: the list shows it set, last 4 WXYZ" ;; *) fail "secrets ($S): keys say $(slast "secrets keys:" "$K")" ;; esac
            back
            # Google: unlink the second account (signed); Connect opens the browser (light only: it leaves the app).
            G=$(smark "secrets google:"); rid btn_suslikSecretsGoogle; sleep 3
            shot "$S-10-google"
            step; rid btn_suslikSecureGoogle; sheet_pick "$OB" "$T_UNLINK" "" && sheet_pick "$OB" "$T_UNLINK" "" && touch_ok "$OB" 11-confirm-unlink
            case "$(sans google.unlink "$A")" in *"ok=true"*) echo "secrets: Google account unlinked" ;; *) fail "secrets ($S): unlink answered '$(sans google.unlink "$A")'" ;; esac
            case "$(slast "secrets google:" "$G")" in "personal=linked") ;; *) fail "secrets ($S): google says $(slast "secrets google:" "$G")" ;; esac
            if [ "$theme" = light ]; then
              B=$(smark "secrets browser"); rid btn_suslikSecretConnect; sleep 2
              adb shell input text work; sleep 1; shot "$S-12-google-nickname"
              dump "$OUT/.sec.xml"; xy=$(ui "$OUT/.sec.xml" exact "$T_DONE") && adb shell input tap $xy || adb shell input keyevent 66
              sleep 3
              case "$(slast "secrets browser" "$B")" in "suslik.example.com/secure/secrets/") echo "secrets: Connect opens the panel's Google consent in the browser" ;; *) fail "secrets ($S): browser got '$(slast "secrets browser" "$B")'" ;; esac
              front; sleep 3
            fi
            front_link settings/secrets; sleep 3
            # Slack
            L=$(smark "secrets slack:"); rid btn_suslikSecretsSlack; sleep 3
            shot "$S-13-slack"
            case "$(slast "secrets slack:" "$L")" in *"lakeside=linked"*) ;; *) fail "secrets ($S): slack says $(slast "secrets slack:" "$L")" ;; esac
            swipe_up; swipe_up; shot "$S-14-slack-steps"
            back
            # Self-administration: the code change with its diff, approved; the payment with its screenshot, denied.
            rid btn_suslikSecretsSelfadmin; sleep 3
            shot "$S-15-selfadmin"
            rid btn_suslikSecureFirst; sleep 3
            shot "$S-16-request-code"
            V=$(smark "mono viewer: code"); rid btn_suslikSecureDiff; sleep 3
            shot "$S-17-diff"
            [ "$(smark "mono viewer: code")" -gt "$V" ] && echo "secrets: the full diff opened" || fail "secrets ($S): the diff did not open"
            back
            step; rid btn_suslikSecureApprove && touch_ok "$OB" 18-confirm-approve
            case "$(sans approval.approve "$A")" in *"ok=true"*) echo "secrets: approved" ;; *) fail "secrets ($S): approve answered '$(sans approval.approve "$A")'" ;; esac
            sleep 2; rid btn_suslikSecureFirst; sleep 3
            shot "$S-19-request-payment"
            H=$(smark "secrets shot:"); rid btn_suslikSecretShot; sleep 3
            shot "$S-20-screenshot"
            case "$(slast "secrets shot:" "$H")" in "720x790") echo "secrets: the host's screenshot shows" ;; *) fail "secrets ($S): shot '$(slast "secrets shot:" "$H")'" ;; esac
            back
            step; rid btn_suslikSecureDeny; sleep 4
            [ "$(smark "menus options end")" = "$OB" ] || fail "secrets ($S): denying asked for a confirmation"
            case "$(sans approval.deny "$A")" in *"ok=true"*) echo "secrets: denied without a fingerprint" ;; *) fail "secrets ($S): deny answered '$(sans approval.deny "$A")'" ;; esac
            sleep 2
            step; rid btn_suslikSecretLock; sleep 3
            [ "$(smark "menus options end")" = "$OB" ] || fail "secrets ($S): locking asked for a confirmation"
            case "$(sans selfadmin.lock "$A")" in *"ok=true"*) ;; *) fail "secrets ($S): lock answered '$(sans selfadmin.lock "$A")'" ;; esac
            shot "$S-21-locked"
            step; rid btn_suslikSecretLock && touch_ok "$OB" 22-confirm-unlock
            case "$(sans selfadmin.unlock "$A")" in *"ok=true"*) echo "secrets: locked without, unlocked with a fingerprint" ;; *) fail "secrets ($S): unlock answered '$(sans selfadmin.lock "$A")'" ;; esac
            back
            # Payments: a new card, the limits, payments off (no fingerprint).
            Y=$(smark "secrets payments:"); rid btn_suslikSecretsPayments; sleep 3
            shot "$S-23-payments"
            rid btn_suslikSecureCard; sleep 3
            front_link settings/demo-secrets-fill-card; sleep 2
            shot "$S-24-card"
            step; Y=$(smark "secrets payments:"); rid btn_suslikSecureSave && touch_ok "$OB" 25-confirm-card
            case "$(sans card.save "$A")" in *"ok=true"*) echo "secrets: card saved" ;; *) fail "secrets ($S): card answered '$(sans card.save "$A")'" ;; esac
            sleep 2
            case "$(slast "secrets payments:" "$Y")" in *"card=Mastercard •••• 4444"*) echo "secrets: the page shows the new card" ;; *) fail "secrets ($S): payments say $(slast "secrets payments:" "$Y")" ;; esac
            rid btn_suslikSecureLimits; sleep 3
            front_link settings/demo-secrets-fill-limits; sleep 2
            shot "$S-26-limits"
            step; Y=$(smark "secrets payments:"); rid btn_suslikSecureSave && touch_ok "$OB" 27-confirm-limits
            case "$(sans pay.limits "$A")" in *"ok=true"*) ;; *) fail "secrets ($S): limits answered '$(sans pay.limits "$A")'" ;; esac
            sleep 2
            case "$(slast "secrets payments:" "$Y")" in *"limits=400.00/900.00"*) echo "secrets: the page shows the new limits" ;; *) fail "secrets ($S): payments say $(slast "secrets payments:" "$Y")" ;; esac
            step; Y=$(smark "secrets payments:"); rid btn_suslikSecurePayOn; sleep 3
            [ "$(smark "menus options end")" = "$OB" ] || fail "secrets ($S): switching off asked for a confirmation"
            case "$(sans pay.off "$A")" in *"ok=true"*) echo "secrets: payments off without a fingerprint" ;; *) fail "secrets ($S): off answered '$(sans pay.off "$A")'" ;; esac
            case "$(slast "secrets payments:" "$Y")" in *"enabled=false"*) ;; *) fail "secrets ($S): payments still on ($(slast "secrets payments:" "$Y"))" ;; esac
            shot "$S-28-payments-off"
            swipe_up; swipe_up; shot "$S-29-attempts"
            back
            shot "$S-30-root-after"
            ;;
          google-setup)
            # The guided Google setup (connect/SusGoogleSetup.kt, docs/API.md "Google setup") on the demo server, from a
            # server where Google was never set up: Connections ▸ Google opens it; one account (Personal mode): Google's
            # page, the client refused (a secret Google does not take), then saved; the APIs; Link account through the
            # server (the demo plays Google's answer); the live check; the result told to the caller. Then several accounts:
            # the External steps and the unverified-app warning; a disabled API found by the check. Real taps by resource id.
            C="capture-${1%%x*}-$theme-google"
            read -r CW CH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            glog() { adb logcat -d -s Suslik:I | grep "$1" | tail -n +$(( $2 + 1 )); }
            gmark() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            gwait() { # gwait <pattern> <mark> <glob> [seconds]: the newest line after the mark matches the glob
              local i r; for i in $(seq 1 "${4:-12}"); do r=$(glog "$1" "$2" | tail -1); r=${r#*$1}; case "$r" in $3) echo "google-setup: $1$r"; return 0 ;; esac; sleep 1; done
              fail "google-setup ($C): '$1' is '$r', not $3"; return 1
            }
            grid() { # grid <id>: a real tap on the row with that resource id, scrolling down to it when needed
              local i xy
              for i in 1 2 3 4 5 6; do
                dump "$OUT/.gs.xml"
                # below the header and above the gesture bar: the page's last card sits low once scrolled to the end
                xy=$(ui "$OUT/.gs.xml" resid "$1") && [ "${xy#* }" -gt $((CH * 12 / 100)) ] && [ "${xy#* }" -lt $((CH * 95 / 100)) ] && { adb shell input tap $xy; return 0; }
                adb shell input swipe $((CW / 2)) $((CH * 70 / 100)) $((CW / 2)) $((CH * 40 / 100)) 400; sleep 1
              done
              fail "google-setup ($C): no row $1 on screen"; return 1
            }
            gtop() { adb shell input swipe $((CW / 2)) $((CH * 30 / 100)) $((CW / 2)) $((CH * 90 / 100)) 200; adb shell input swipe $((CW / 2)) $((CH * 30 / 100)) $((CW / 2)) $((CH * 90 / 100)) 200; sleep 1; }
            gdown() { adb shell input swipe $((CW / 2)) $((CH * 80 / 100)) $((CW / 2)) $((CH * 25 / 100)) 500; sleep 2; }
            G_TOUCH="Touch to confirm"; G_DONE="Done"
            gtouch() { # gtouch <mark>: a real tap on "Touch to confirm" where the sheet drew it
              local n xy; for n in $(seq 1 8); do sleep 1; [ "$(gmark "menus options end")" -gt "$1" ] && break; done
              xy=$(adb logcat -d -s Suslik:I | grep "menus option|$G_TOUCH|" | tail -1 | sed 's/^.*menus option|[^|]*|//' | awk -F'|' '{ print int(($1 + $3) / 2), int(($2 + $4) / 2) }')
              [ -n "$xy" ] || { fail "google-setup ($C): no \"$G_TOUCH\" in the sheet"; return 1; }
              adb shell input tap $xy; sleep 2
            }
            front_link settings/demo-connect-reset; front_link settings/demo-secrets-reset; front_link settings/demo-google-fresh; sleep 1
            # This phone set up for changes once (Settings ▸ Secrets): a one-time step of any change.
            front_link settings/secrets; sleep 4
            dump "$OUT/.gs.xml"
            if ui "$OUT/.gs.xml" resid btn_suslikSecureSetup >/dev/null; then
              OB=$(gmark "menus options end"); grid btn_suslikSecureSetup
              sleep 2; dump "$OUT/.gs.xml"; xy=$(ui "$OUT/.gs.xml" exact "$G_DONE") && adb shell input tap $xy || adb shell input keyevent 66
              gtouch "$OB"
            fi
            adb shell input keyevent 4; sleep 2
            # One account: Connections ▸ Google opens the wizard at its question.
            front_link settings/connections; sleep 4
            M=$(gmark "google setup: "); grid btn_suslikConnectGoogle; sleep 3
            gwait "google setup: " "$M" "step=choose*"
            shot "$C-00-choose"
            M=$(gmark "connect screen: "); grid btn_suslikGoogleOne; sleep 3
            gwait "connect screen: " "$M" "google-setup-personal"
            shot "$C-01-personal"
            gdown; shot "$C-02-personal-client"
            M=$(gmark "secrets answer google.client"); front_link settings/demo-google-fill-wrong; sleep 1
            OB=$(gmark "menus options end"); grid btn_suslikGoogleSave; gtouch "$OB"
            gwait "secrets answer google.client " "$M" "ok=false*"
            M=$(gmark "secrets answer google.client"); front_link settings/demo-google-fill; sleep 1
            OB=$(gmark "menus options end"); grid btn_suslikGoogleSave; gtouch "$OB"
            gwait "secrets answer google.client " "$M" "ok=true*"
            sleep 3; gtop; shot "$C-03-client-saved"
            gdown; shot "$C-04-client-saved-bottom"
            M=$(gmark "connect screen: "); grid btn_suslikGoogleNext; sleep 2
            gwait "connect screen: " "$M" "google-setup-apis"
            gtop; shot "$C-05-apis"
            M=$(gmark "connect screen: "); grid btn_suslikGoogleNext; sleep 2
            gwait "connect screen: " "$M" "google-setup-link"
            gtop; shot "$C-06-link"
            gdown; shot "$C-07-link-bottom"
            M=$(gmark "google setup: "); grid btn_suslikGoogleLink; sleep 1
            gwait "google setup: " "$M" "*login=open_url*"
            gtop; shot "$C-08-link-waiting"
            M=$(gmark "google setup: "); gwait "google setup: " "$M" "step=check*check=true*" 20
            sleep 2; gtop; shot "$C-09-check"
            gdown; shot "$C-10-check-bottom"
            M=$(gmark "google setup result"); grid btn_suslikGoogleDone; sleep 2
            gwait "google setup result " "$M" "DONE"
            # Several accounts: the External steps, the warning Google shows; a disabled API found by the check.
            front_link settings/demo-connect-reset; front_link settings/demo-google-fresh; sleep 1
            M=$(gmark "google setup: "); front_link settings/google-setup; sleep 4
            gwait "google setup: " "$M" "step=choose*"
            M=$(gmark "connect screen: "); grid btn_suslikGoogleSeveral; sleep 3
            gwait "connect screen: " "$M" "google-setup-project"
            shot "$C-11-project"
            for st in consent publish client apis; do front_link "settings/demo-google-step-$st"; sleep 2; gtop; shot "$C-12-$st"; done
            front_link settings/demo-google-step-link; sleep 2; gdown; gdown; shot "$C-13-link-warning"
            adb shell input keyevent 4; sleep 1
            front_link settings/demo-secrets-reset; front_link settings/demo-connect-reset; front_link settings/demo-google-calendar-off; sleep 1
            M=$(gmark "google setup: "); front_link settings/google-setup; sleep 4
            front_link settings/demo-google-step-check; sleep 2
            M=$(gmark "google setup: "); grid btn_suslikGoogleCheck; gwait "google setup: " "$M" "*check=false*"
            sleep 1; gtop; shot "$C-14-check-problem"
            front_link settings/demo-connect-reset; front_link settings/demo-secrets-reset
            adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1
            ;;
          connections|import)
            # Settings ▸ Connections (connect/, docs/API.md "Connections") on the demo connector: the six rows and their
            # states; the Telegram QR (drawn pixel-exact: the app logs the bitmap and the view sizes), the two-step password,
            # done; the bot token checked as typed, the t.me link, the first message, done; Google through the real loopback
            # listener (the demo plays the browser's redirect), a second account; WhatsApp's key missing, then its form and
            # the sign-in; meeting notes switched on; Tailscale's sign-in; Secrets on a set-up server (API keys only). Real
            # taps on rows by resource id; values from demo links (adb typing drops characters).
            C="capture-${1%%x*}-$theme-connections"
            read -r CW CH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            clog() { adb logcat -d -s Suslik:I | grep "$1" | tail -n +$(( $2 + 1 )); }
            cmark() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            cwait() { # cwait <pattern> <mark> [seconds]: the newest line matching after the mark, waiting for it
              local i r; for i in $(seq 1 "${3:-10}"); do r=$(clog "$1" "$2" | tail -1); [ -n "$r" ] && break; sleep 1; done; echo "${r#*$1}"
            }
            crid() { # crid <id>: a real tap on the row with that resource id, scrolling down to it when needed
              local i xy
              for i in 1 2 3 4 5; do
                dump "$OUT/.con.xml"
                xy=$(ui "$OUT/.con.xml" resid "$1") && [ "${xy#* }" -gt $((CH * 12 / 100)) ] && [ "${xy#* }" -lt $((CH * 88 / 100)) ] && { adb shell input tap $xy; return 0; }
                adb shell input swipe $((CW / 2)) $((CH * 70 / 100)) $((CW / 2)) $((CH * 40 / 100)) 400; sleep 1
              done
              fail "connections ($C): no row $1 on screen"; return 1
            }
            cstate() { # cstate <id> <mark> <expected glob>: the page's last "connect <id>:" line after the mark
              local i r; for i in $(seq 1 12); do r=$(clog "connect $1: " "$2" | tail -1); r=${r#*connect $1: }; case "$r" in $3) echo "connections: $1 $r"; return 0 ;; esac; sleep 1; done
              fail "connections ($C): $1 is '$r', not $3"; return 1
            }
            cback() { adb shell input keyevent 4; sleep 2; }
            canswer() { # canswer <mark> <expected>: the newest "connect answer" after the mark
              local r; r=$(cwait "connect answer " "$1"); [ "$r" = "$2" ] || fail "connections ($C): answered '$r', not '$2'"
            }
            if [ "$page" = import ]; then
            # Import my history (owner: setup "as one click as possible"; Telegram and WhatsApp are opt-in, nothing imports
            # until turned on). From the way in to "importing", every tap in the app is a real tap and is counted, every
            # screen the app shows is logged; the counts are pinned here so a flow cannot grow a step unnoticed. What a
            # person does elsewhere is played by demo links and not counted: Yes in Telegram, copying the key in WhatsApp,
            # typing the number, Google's own sign-in pages (on a phone, one more screen: the in-app Google sign-in).
            TG_TAPS=2; TG_SCREENS="import connection-telegram"
            WA_TAPS=5; WA_SCREENS="import connection-whatsapp"
            TAPS=0
            itap() { crid "$1" && TAPS=$((TAPS + 1)); }
            iscreens() { clog "connect screen: " "$1" | sed 's/^.*connect screen: //' | uniq | tr '\n' ' ' | sed 's/ $//'; }
            ihist() { # ihist <id> <mark> <state>: the page's history line for <id> reached <state>
              local i; for i in $(seq 1 15); do clog "connect $1 history: " "$2" | grep -q "history: $3" && { echo "import: $1 history $3"; return 0; }; sleep 1; done
              fail "import ($C): $1 history never $3 ($(clog "connect $1 history: " "$2" | tail -1))"; return 1
            }
            T_TOUCH="Touch to confirm"; T_DONE="Done"
            itouch() { # itouch <mark>: a real tap on "Touch to confirm" where the sheet drew it
              local n xy; for n in $(seq 1 8); do sleep 1; [ "$(cmark "menus options end")" -gt "$1" ] && break; done
              xy=$(adb logcat -d -s Suslik:I | grep "menus option|$T_TOUCH|" | tail -1 | sed 's/^.*menus option|[^|]*|//' | awk -F'|' '{ print int(($1 + $3) / 2), int(($2 + $4) / 2) }')
              [ -n "$xy" ] || { fail "import ($C): no \"$T_TOUCH\" in the sheet"; return 1; }
              adb shell input tap $xy; sleep 2
            }
            front_link settings/demo-connect-reset; front_link settings/demo-secrets-reset; sleep 1
            # Memory (the side menu's page; its old link settings/memory-import goes there): each source is opt-in (both
            # off on a new server), as Import my history's own rows.
            front_link settings/connections; sleep 3; cback
            front_link settings/memory-import; sleep 5
            dump "$OUT/.con.xml"
            [ "$(ui "$OUT/.con.xml" title 2>/dev/null)" = "Memory" ] && echo "import: settings/memory-import opens Memory" \
              || fail "import ($C): settings/memory-import opened '$(ui "$OUT/.con.xml" title 2>/dev/null)', not Memory"
            ui "$OUT/.con.xml" resid btn_suslikImportTelegram >/dev/null && ui "$OUT/.con.xml" resid btn_suslikImportWhatsapp >/dev/null \
              && echo "import: Memory offers Telegram and WhatsApp as opt-ins" || fail "import ($C): Memory shows no opt-in rows"
            shot "$C-00-memory"
            front_link chats; sleep 2
            # This phone set up for changes once (Settings ▸ Secrets), before counting: a one-time step of any change.
            front_link settings/secrets; sleep 4
            dump "$OUT/.con.xml"
            if ui "$OUT/.con.xml" resid btn_suslikSecureSetup >/dev/null; then
              OB=$(cmark "menus options end"); crid btn_suslikSecureSetup
              sleep 2; dump "$OUT/.con.xml"; xy=$(ui "$OUT/.con.xml" exact "$T_DONE") && adb shell input tap $xy || adb shell input keyevent 66
              itouch "$OB"
            fi
            cback
            # First run: the chat list's pill offers it.
            # The pill on screen (its log line comes only when its mode changes: once per run, not per capture pass).
            front_link settings/demo-import-offer; front_link chats; sleep 5
            dump "$OUT/.con.xml"
            if ui "$OUT/.con.xml" resid btn_suslikFolderSuggestionsBanner >/dev/null && ui "$OUT/.con.xml" text "Import my history" >/dev/null; then
              echo "import: the chat list offers Import my history"
            else fail "import ($C): no first-run offer on the chat list"; fi
            shot "$C-01-first-run"
            # Telegram: the pill (1), Telegram (2): the app opens Telegram's login link; Yes in Telegram; importing.
            S=$(cmark "connect screen:"); O=$(cmark "connect telegram opens:"); M=$(cmark "connect telegram history:"); TAPS=0
            dump "$OUT/.con.xml"; xy=$(ui "$OUT/.con.xml" resid btn_suslikFolderSuggestionsBanner) && { adb shell input tap $xy; TAPS=1; } || fail "import ($C): no pill to tap"
            sleep 3; shot "$C-02-import"
            itap btn_suslikImportTelegram; sleep 4
            case "$(cwait "connect telegram opens: " "$O")" in "tg://login intent=VIEW"*) echo "import: Open in Telegram fires the tg://login intent ($(cwait "connect telegram opens: " "$O"))" ;;
              *) fail "import ($C): no tg://login intent ('$(cwait "connect telegram opens: " "$O")')" ;; esac
            shot "$C-03-telegram-waiting"
            front_link settings/demo-connect-telegram-yes; sleep 2
            ihist telegram "$M" importing
            shot "$C-04-telegram-importing"
            [ "$TAPS" = "$TG_TAPS" ] && [ "$(iscreens "$S")" = "$TG_SCREENS" ] && echo "import: Telegram took $TAPS taps, screens: $(iscreens "$S")" \
              || fail "import ($C): Telegram took $TAPS taps (pinned $TG_TAPS), screens '$(iscreens "$S")' (pinned '$TG_SCREENS')"
            cback; sleep 2; shot "$C-05-import-telegram-on"
            # WhatsApp: Connections ▸ Import my history (1), WhatsApp (2), Paste the key (3), Touch to confirm (4),
            # Continue (5, the email filled in from the linked Google account, the number typed); Google's sign-in; importing.
            cback; front_link settings/connections; sleep 3
            S=$(cmark "connect screen:"); M=$(cmark "connect whatsapp history:"); W=$(cmark "connect whatsapp:"); TAPS=0
            itap btn_suslikImportHistory; sleep 3
            itap btn_suslikImportWhatsapp; sleep 3
            shot "$C-06-whatsapp-key"
            front_link settings/demo-connect-copy-key; sleep 1
            P=$(cmark "connect whatsapp paste:"); OB=$(cmark "menus options end")
            itap btn_suslikConnectPasteKey
            case "$(cwait "connect whatsapp paste: " "$P")" in "digits=64 ok=true") echo "import: the pasted key (spaces, a line break) gave its 64 digits" ;;
              *) fail "import ($C): paste said '$(cwait "connect whatsapp paste: " "$P")'" ;; esac
            itouch "$OB" && TAPS=$((TAPS + 1))
            cstate whatsapp "$W" "state=off*"
            dump "$OUT/.con.xml"; ui "$OUT/.con.xml" text "adrian@example.com" >/dev/null && echo "import: the email came from the linked Google account" \
              || fail "import ($C): the email was not filled in"
            shot "$C-07-whatsapp-form"
            front_link settings/demo-connect-fill; sleep 1
            shot "$C-08-whatsapp-number"
            itap btn_suslikConnectStart; sleep 3
            ihist whatsapp "$M" importing
            shot "$C-09-whatsapp-importing"
            [ "$TAPS" = "$WA_TAPS" ] && [ "$(iscreens "$S")" = "$WA_SCREENS" ] && echo "import: WhatsApp took $TAPS taps, screens: $(iscreens "$S")" \
              || fail "import ($C): WhatsApp took $TAPS taps (pinned $WA_TAPS), screens '$(iscreens "$S")' (pinned '$WA_SCREENS')"
            cback; sleep 2; shot "$C-10-import-both-on"
            front_link settings/demo-connect-reset; front_link settings/demo-secrets-reset; cback; cback
            else
            front_link settings/demo-connect-reset; front_link settings/demo-secrets-reset; sleep 1
            M=$(cmark "connect root:"); front_link settings/connections; sleep 4
            shot "$C-01-root"
            case "$(cwait "connect root: " "$M")" in
              "google=connected whatsapp=needs_keys telegram=ready bot=ready meetings=off tailnet=switching busy=tailnet") echo "connections: the six rows in their demo states" ;;
              *) fail "connections ($C): root says '$(cwait "connect root: " "$M")'" ;;
            esac
            dump "$OUT/.con.xml"
            # The rows draw their titles on a canvas (no text for uiautomator): found by resource id.
            for t in Google Whatsapp Telegram Bot Meetings Tailnet; do ui "$OUT/.con.xml" resid "btn_suslikConnect$t" >/dev/null || fail "connections ($C): no $t row"; done
            # Telegram account: its page (Open in Telegram first), the QR code for another device, the cloud password, done.
            M=$(cmark "connect telegram:"); crid btn_suslikConnectTelegram; sleep 3
            shot "$C-02-telegram"
            Q=$(cmark "connect qr:"); crid btn_suslikConnectQrInstead; sleep 4
            cstate telegram "$M" "state=ready login=qr*qr=25"
            shot "$C-03-telegram-qr"
            case "$(cwait "connect qr: " "$Q")" in *" exact") echo "connections: the QR is drawn 1:1 ($(cwait "connect qr: " "$Q"))" ;; *) fail "connections ($C): QR '$(cwait "connect qr: " "$Q")'" ;; esac
            M=$(cmark "connect telegram:"); front_link settings/demo-connect-telegram-password; sleep 3
            cstate telegram "$M" "*login=password*"
            front_link settings/demo-connect-fill; sleep 1
            shot "$C-04-telegram-password"
            A=$(cmark "connect answer"); crid btn_suslikConnectSend; sleep 1
            case "$(cwait "connect answer " "$A")" in "telegram/password waiting") ;; *) fail "connections ($C): password answered '$(cwait "connect answer " "$A")'" ;; esac
            dump "$OUT/.con.xml"; n=$(ui "$OUT/.con.xml" editlen 0 2>/dev/null || echo 0)
            [ "$n" = 0 ] && echo "connections: the password field is empty once sent" || fail "connections ($C): the password field holds $n characters after sending"
            cstate telegram "$M" "state=connected login=done*"
            shot "$C-05-telegram-done"
            cback
            # Telegram bot: a bad token is caught as typed, a good one is sent, the bot's link, the first message.
            M=$(cmark "connect bot:"); crid btn_suslikConnectBot; sleep 3
            shot "$C-06-bot"
            K=$(cmark "connect token check:"); front_link settings/demo-connect-fill; sleep 2
            case "$(cwait "connect token check: " "$K")" in ok) ;; *) fail "connections ($C): the token was checked '$(cwait "connect token check: " "$K")'" ;; esac
            shot "$C-07-bot-token"
            A=$(cmark "connect answer"); crid btn_suslikConnectStart; sleep 2
            case "$(cwait "connect answer " "$A")" in "bot/login waiting") echo "connections: the bot's token taken" ;; *) fail "connections ($C): bot answered '$(cwait "connect answer " "$A")'" ;; esac
            cstate bot "$M" "*login=waiting*"
            shot "$C-08-bot-waiting"
            O=$(cmark "connect open"); crid btn_suslikConnectOpen; sleep 1
            case "$(cwait "connect open " "$O")" in "t.me/suslik_demo_bot") echo "connections: the bot's link opens" ;; *) fail "connections ($C): opened '$(cwait "connect open " "$O")'" ;; esac
            front_link settings/demo-connect-bot-message; sleep 1
            cstate bot "$M" "state=connected login=done*"
            cback
            # Gmail and Calendar: a second account through the loopback listener.
            M=$(cmark "connect google:"); crid btn_suslikConnectGoogle; sleep 3
            front_link settings/demo-connect-fill; sleep 1
            shot "$C-09-google"
            B=$(cmark "connect browser"); L=$(cmark "connect loopback answered"); A=$(cmark "connect answer"); crid btn_suslikConnectStart; sleep 3
            case "$(cwait "connect browser " "$B")" in "accounts.google.com/o/oauth2/v2/auth") ;; *) fail "connections ($C): browser got '$(cwait "connect browser " "$B")'" ;; esac
            case "$(cwait "connect loopback answered " "$L")" in 200) echo "connections: the loopback page answered the browser" ;; *) fail "connections ($C): loopback '$(cwait "connect loopback answered " "$L")'" ;; esac
            case "$(clog "connect answer " "$A" | tr '\n' ' ')" in *"google/login open_url"*"google/code waiting"*) echo "connections: the code went to the server with its state" ;; *) fail "connections ($C): google answers '$(clog "connect answer " "$A" | tr '\n' ' ')'" ;; esac
            cstate google "$M" "state=connected login=done accounts=2*"
            shot "$C-10-google-done"
            cback
            # WhatsApp: its key missing is asked on its own page (where WhatsApp shows it, Paste); then the key set (as on
            # the server), the form, the sign-in.
            M=$(cmark "connect whatsapp:"); crid btn_suslikConnectWhatsapp; sleep 3
            cstate whatsapp "$M" "state=needs_keys*"
            dump "$OUT/.con.xml"
            ui "$OUT/.con.xml" resid btn_suslikConnectPasteKey >/dev/null && echo "connections: WhatsApp asks for its key on its own page" \
              || fail "connections ($C): WhatsApp's row did not open its key step"
            shot "$C-11-whatsapp-needs-key"
            front_link settings/demo-connect-whatsapp-key; cback; sleep 1
            M=$(cmark "connect whatsapp:"); crid btn_suslikConnectWhatsapp; sleep 3
            cstate whatsapp "$M" "state=off*"
            front_link settings/demo-connect-fill; sleep 1
            shot "$C-12-whatsapp-form"
            crid btn_suslikConnectStart; sleep 2
            cstate whatsapp "$M" "state=connected login=done*"
            shot "$C-13-whatsapp-done"
            cback
            # Meeting notes on (Tailscale's switch is over by now), then Tailscale's sign-in.
            for i in $(seq 1 30); do clog "connect root: " "$(( $(cmark "connect root:") - 1 ))" | grep -q "tailnet=ready" && break; sleep 1; done
            M=$(cmark "connect root:"); S=$(cmark "connect switch"); crid btn_suslikConnectMeetings; sleep 1
            shot "$C-14-switching"
            case "$(cwait "connect switch " "$S")" in "meetings on=true ok=true "*) ;; *) fail "connections ($C): switch '$(cwait "connect switch " "$S")'" ;; esac
            for i in $(seq 1 12); do clog "connect root: " "$M" | grep -q "meetings=connected" && break; sleep 1; done
            clog "connect root: " "$M" | grep -q "meetings=connected" && echo "connections: meeting notes on" || fail "connections ($C): meetings not on ($(clog "connect root: " "$M" | tail -1))"
            M=$(cmark "connect tailnet:"); B=$(cmark "connect browser"); crid btn_suslikConnectTailnetSignIn; sleep 4
            case "$(cwait "connect browser " "$B")" in "login.tailscale.com/a/1f2e3d4c5b6a") ;; *) fail "connections ($C): Tailscale opened '$(cwait "connect browser " "$B")'" ;; esac
            cstate tailnet "$M" "state=connected login=done*"
            cback
            sleep 2; shot "$C-15-root-after"
            # Secrets on a server set up from the setup page: only the API keys.
            R=$(cmark "secrets root:"); front_link settings/demo-secrets-only-keys; front_link settings/secrets; sleep 4
            shot "$C-16-secrets-only-keys"
            case "$(cwait "secrets root: " "$R")" in *"only=keys") echo "connections: Secrets shows only the keys" ;; *) fail "connections ($C): secrets root '$(cwait "secrets root: " "$R")'" ;; esac
            dump "$OUT/.con.xml"
            ui "$OUT/.con.xml" resid btn_suslikSecretsKeys >/dev/null || fail "connections ($C): no keys row on a set-up server"
            ui "$OUT/.con.xml" resid btn_suslikSecretsPayments >/dev/null && fail "connections ($C): payments shown on a set-up server"
            crid btn_suslikSecretsKeys; sleep 3
            shot "$C-17-secrets-keys-subscription"
            dump "$OUT/.con.xml"; ui "$OUT/.con.xml" text "Required by your setup" >/dev/null && fail "connections ($C): a subscription server shows required keys"
            cback
            front_link settings/demo-secrets-reset; cback
            # The web panel's server (an Anthropic key): its key list starts with what the server marks required.
            K=$(cmark "secrets keys:"); front_link settings/secrets; sleep 3; crid btn_suslikSecretsKeys; sleep 3
            shot "$C-18-secrets-keys-required"
            dump "$OUT/.con.xml"; ui "$OUT/.con.xml" text "Required by your setup" >/dev/null && echo "connections: the key list has the server's required section" \
              || fail "connections ($C): no required section on an Anthropic-key server"
            cback; cback
            fi
            ;;
          topgap)
            # Every glass-header page scrolled to its very top: the first row starts at or below the header's bottom, as
            # the app measures it (coordinator, 2026-11-12: a long chat's first message stayed under the bar).
            G="capture-${1%%x*}-$theme-topgap"
            for tp in chats meetings people notes inbox favourites settings/demo-open-files settings/root settings/demo-tables settings/demo-short-chat; do
              front_link "$tp"; sleep 5
              n0=$(adb logcat -d -s Suslik:I | grep -c "top gap " || true)
              front_link settings/demo-top-gap; sleep 4
              g=$(adb logcat -d -s Suslik:I | grep "top gap " | tail -n +$((n0 + 1)) | tail -1 | sed 's/.*top gap //')
              nm=$(echo "$tp" | sed 's|settings/||; s|demo-||; s|/|-|g')
              shot "$G-$nm"
              case "$g" in
                *" first "*" header "*)
                  f=$(echo "$g" | sed 's/.* first \([-0-9]*\) header.*/\1/'); h=$(echo "$g" | sed 's/.* header \([-0-9]*\).*/\1/')
                  [ "$f" -ge "$h" ] && echo "topgap: $nm ok ($g)" || fail "topgap ($G): $nm first row under the header ($g)" ;;
                *) fail "topgap ($G): $nm not measured ($g)" ;;
              esac
              adb shell input keyevent 4; sleep 2
            done ;;
          workspace)
            # Links to the assistant's workspace documents (owner: a tap on a link in a reply said "Can't open
            # this note — bad note path"). In "Mutual connections", ONE real tap on the link written as chat 123's message
            # 456 (suslik://note/../../../home/node/.openclaw/workspace/…) opens the report as a workspace document; then
            # by link a PDF (kind file) with a real tap on its Open chip, and a document that is gone ("File not found").
            K="capture-${1%%x*}-$theme-workspace"
            wsl() { adb logcat -d -s Suslik:I | grep "$1" | tail -n +$((${2:-0} + 1)) | tail -1; }
            wsc() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            front_link settings/demo-workspace-chat; sleep 6; shot "$K-1-chat"
            px=; py=; g=
            for i in 1 2 3 4 5 6; do
              n0=$(wsc "tables link mutual")
              front_link settings/demo-tables-where-report; sleep 1
              g=$(wsl "tables link mutual" "$n0" | grep -v skipped)
              case "$g" in *" idle at "*) read -r x y <<< "${g##* at }"; [ "$x $y" = "$px $py" ] && break; px=$x; py=$y ;; esac
              sleep 1
            done
            case "$g" in
              *" idle at "*)
                s0=$(wsc "note page: ")
                adb shell input tap "$x" "$y"; sleep 4; shot "$K-2-report"
                v=$(wsl "note page: " "$s0" | sed 's/.*note page: //')
                case "$v" in "workspace markdown research/supplier-intros-2026-03-14.md"*) echo "workspace: the tap at $x $y opened $v" ;;
                  *) fail "workspace ($K): the tap at $x $y on message 456's link opened no workspace report ($v)" ;; esac
                adb shell input swipe $((${1%%x*} / 2)) $((${1#*x} * 70 / 100)) $((${1%%x*} / 2)) $((${1#*x} * 30 / 100)) 400; sleep 2
                shot "$K-3-report-end"
                adb shell input keyevent 4; sleep 2 ;;
              *) fail "workspace ($K): message 456's link is not on screen ($g)" ;;
            esac
            s0=$(wsc "note page: ")
            front_link workspace/research/supplier-intros-graph.pdf; sleep 4; shot "$K-4-file"
            case "$(wsl "note page: " "$s0")" in *"workspace file research/supplier-intros-graph.pdf"*) ;; *) fail "workspace ($K): the PDF's link opened no file page" ;; esac
            o0=$(wsc "workspace file opened: ")
            if tap "$OUT/$K-4-file.xml" chip Open; then
              sleep 4; shot "$K-5-open"
              [ "$(wsc "workspace file opened: ")" -gt "$o0" ] && echo "workspace: $(wsl "workspace file opened: " "$o0" | sed 's/.*Suslik: //')" \
                || fail "workspace ($K): Open fetched no file"
              adb shell input keyevent 4; sleep 2
            else
              fail "workspace ($K): no Open chip on the file page"
            fi
            adb shell input keyevent 4; sleep 2
            s0=$(wsc "note page: ")
            front_link workspace/research/old-intro-draft.md; sleep 4; shot "$K-6-gone"
            case "$(wsl "note page: " "$s0")" in *"workspace gone research/old-intro-draft.md"*) ;; *) fail "workspace ($K): a gone document showed no File not found page" ;; esac
            adb shell input keyevent 4; sleep 1
            continue ;;
          skill-notice)
            # A "💾 Learned: updated `x`" notice (owner: "I want to be able to click and see it"): in Code
            # review, ONE real tap on the skill's name where the app draws it opens the skill page.
            K="capture-${1%%x*}-$theme-skill-notice"
            front_link settings/demo-short-chat; sleep 6; shot "$K-1-chat"
            px=; py=; g=
            for i in 1 2 3 4 5 6; do
              n0=$(adb logcat -d -s Suslik:I | grep -c "tables link community" || true)
              front_link settings/demo-tables-where-skill; sleep 1
              g=$(adb logcat -d -s Suslik:I | grep "tables link community" | tail -n +$((n0 + 1)) | grep -v skipped | tail -1)
              case "$g" in *" idle at "*) read -r x y <<< "${g##* at }"; [ "$x $y" = "$px $py" ] && break; px=$x; py=$y ;; esac
              sleep 1
            done
            case "$g" in
              *" idle at "*)
                s0=$(adb logcat -d -s Suslik:I | grep -c "skill page: " || true)
                adb shell input tap "$x" "$y"; sleep 4; shot "$K-2-skill"
                v=$(adb logcat -d -s Suslik:I | grep "skill page: " | tail -n +$((s0 + 1)) | tail -1 | sed 's/.*skill page: //')
                case "$v" in community-people-scouting*) echo "skill-notice: the tap at $x $y opened $v" ;; *) fail "skill-notice ($K): the tap at $x $y opened no skill page ($v)" ;; esac
                adb shell input keyevent 4; sleep 2 ;;
              *) fail "skill-notice ($K): the skill's name is not on screen ($g)" ;;
            esac
            continue ;;
          tables)
            # Tables and code at the bubble's real width (owner: "fix monospace things, they always поехавшие"):
            # a table that fits is aligned columns, the trip table that does not is stacked rows with "Open table", a
            # build log with long lines and an ASCII diagram are never wrapped, "Full width" opens them. Real taps on the
            # links at the place the app reports (they are drawn on the bubble).
            T="capture-${1%%x*}-$theme-tables"
            read -r TW TH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            front_link settings/demo-tables; sleep 7
            front_link settings/demo-tables-bottom; sleep 2 # it reopens where the last pass left it
            adb logcat -d -s Suslik:I | grep "mono columns" | tail -1
            shot "$T-1-code"
            tlink() { # tlink open|full name: ONE real tap on the link where the app draws it, once the list is idle and
              # the link has not moved for a second; it must open the viewer on that first tap
              local n0 g x y px py v0 v i
              px=; py=
              for i in 1 2 3 4 5 6; do
                n0=$(adb logcat -d -s Suslik:I | grep -c "tables link" || true)
                front_link "settings/demo-tables-where-$1"; sleep 1
                g=$(adb logcat -d -s Suslik:I | grep "tables link" | tail -n +$((n0 + 1)) | grep -v skipped | tail -1)
                case "$g" in *" idle at "*) read -r x y <<< "${g##* at }"; [ "$x $y" = "$px $py" ] && break; px=$x; py=$y ;; esac
                sleep 1
              done
              case "$g" in *" idle at "*) ;; *) fail "tables ($T): no still $1 link on screen ($g)"; return 1 ;; esac
              v0=$(adb logcat -d -s Suslik:I | grep -c "mono viewer:" || true)
              adb shell input tap "$x" "$y"; sleep 4; shot "$T-$2"
              v=$(adb logcat -d -s Suslik:I | grep "mono viewer:" | tail -n +$((v0 + 1)) | tail -1 | sed 's/.*mono viewer: //')
              [ -n "$v" ] && echo "tables: first tap on the $1 link at $x $y opened the viewer ($v)" || fail "tables ($T): the first tap on the $1 link at $x $y opened no viewer"
              adb shell input keyevent 4; sleep 2
            }
            # Both links are on the first screen at 1080 and 720; no swipes (an adb swipe over a bubble was taken as a
            # tap on it and opened the message menu, which then ate the next tap).
            tlink full 2-code-viewer
            shot "$T-3-stacked"
            tlink open 4-table-viewer
            # Long press on the cut build-log line, then Copy (the message menu's, or the selection toolbar's): the
            # clipboard gets the whole line, not the "…" cut shown (the app logs what it copied, demo only).
            n0=$(adb logcat -d -s Suslik:I | grep -c "tables link gradle" || true)
            front_link settings/demo-tables-where-gradle; sleep 2
            g=$(adb logcat -d -s Suslik:I | grep "tables link gradle" | tail -n +$((n0 + 1)) | grep -v skipped | tail -1)
            case "$g" in *" idle at "*|*" moving at "*)
              read -r x y <<< "${g##* at }"
              c0=$(adb logcat -d -s Suslik:I | grep -c "copied " || true)
              m0=$(adb logcat -d -s Suslik:I | grep -c "menus option|" || true)
              adb shell input swipe "$x" "$y" "$x" "$y" 900; sleep 3
              shot "$T-6-copy-menu"
              # The menu's rows are drawn, not views: the app logs each row's bounds (menus option|label|l|t|r|b).
              mc=$(adb logcat -d -s Suslik:I | grep "menus option|" | tail -n +$((m0 + 1)) | grep "|Copy|" | tail -1 | sed 's/.*menus option|Copy|//')
              if [ -n "$mc" ]; then
                IFS='|' read -r l t r b <<< "$mc"
                adb shell input tap $(((l + r) / 2)) $(((t + b) / 2))
                sleep 2
                cp=$(adb logcat -d -s Suslik:I | grep "copied " | tail -n +$((c0 + 1)) | tail -1 | sed 's/.*copied //')
                case "$cp" in
                  *"--stacktrace -Pabi=arm64 (took 6m 12s, 412 tasks, 3 from cache)"*) echo "tables: Copy on the cut line gave the whole line ($cp)" ;;
                  *) fail "tables ($T): Copy on the cut line gave ($cp)" ;;
                esac
              else fail "tables ($T): no Copy after a long press on the cut line"; adb shell input keyevent 4; fi
              adb shell input keyevent 4; sleep 1 ;;
            *) fail "tables ($T): no cut line on screen ($g)" ;;
            esac
            front_link settings/demo-tables-top; sleep 4; shot "$T-5-fits"
            # A real 400 px vertical drag over a bot bubble in a chat that cannot scroll opens no message menu (the
            # coordinator, 2026-11-12: an adb swipe over a bubble had opened it).
            front_link settings/demo-short-chat; sleep 5
            shot "$T-6-short"
            n0=$(adb logcat -d -s Suslik:I | grep -c "bot bubble" || true)
            front_link settings/demo-where-bot; sleep 2
            g=$(adb logcat -d -s Suslik:I | grep "bot bubble" | tail -n +$((n0 + 1)) | tail -1)
            case "$g" in *" text at "*)
              read -r x y _ <<< "${g##* text at }"
              m0=$(adb logcat -d -s Suslik:I | grep -c "menus options end" || true)
              if [ "$y" -gt $((TH / 2)) ]; then y2=$((y - 400)); else y2=$((y + 400)); fi
              adb shell input swipe "$x" "$y" "$x" "$y2" 300; sleep 3
              shot "$T-7-drag"
              m=$(adb logcat -d -s Suslik:I | grep -c "menus options end" || true)
              [ "$m" = "$m0" ] && echo "tables: a 400 px drag over the bot bubble at $x $y opened no menu (${g##*(})" \
                || { fail "tables ($T): a 400 px drag over the bot bubble opened the message menu"; adb shell input keyevent 4; sleep 1; } ;;
            *) fail "tables ($T): no bot bubble on screen ($g)" ;;
            esac
            ;;
          cards-tap)
            # Real taps on the cards (drawn on the message canvas: positions from the app, demo-cards-where). Untick the
            # first mail, then the button → frozen card + the owner's "✓ Archive 30 of 40"; then "Yes" on the keyboard.
            [ "${1%%x*}" = 1080 ] || continue
            C="capture-1080-$theme-cards-tap"
            kb_hide; front_link settings/demo-cards-reset; sleep 12
            front_link settings/demo-cards-checklist; sleep 6
            f=$(cards_reach item0) && { read -r x y <<< "$f"; adb shell input tap "$x" "$y"; }; sleep 1; shot "$C-1-unticked"
            f=$(cards_reach submit) && { read -r x y <<< "$f"; adb shell input tap "$x" "$y"; }; sleep 4; cards_where; shot "$C-2-answered"
            case "$(cw top)" in *"answered true"*) echo "cards-tap: answered by a real tap" ;; *) fail "cards-tap ($C): the checklist is not answered after the tap ($(tr '\n' ';' < "$OUT/.cw.txt"))" ;; esac
            adb shell input keyevent 4; sleep 2
            front_link settings/demo-cards-choice; sleep 6
            adb shell input tap 256 1350; sleep 4; shot "$C-3-yes" ;;
          surface-*)
            # One liquid glass surface each (demo links settings/demo-surface-*). Toasts and tooltips go away: those
            # are grabbed straight away, without waiting for an idle screen.
            S="capture-${1%%x*}-$theme-$name"; w=${page#surface-}
            case "$w" in
              more) front_link settings/root; sleep 3; front_link settings/demo-surface-more ;;
              search-chats) front_link chats; sleep 3; front_link settings/demo-surface-searchhere ;;
              search-people) front_link people; sleep 3; front_link settings/demo-surface-searchhere ;;
              share-in) adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "'Tram 12 before 8'" "${PKG:-me.jagajaga.suslik}" >/dev/null ;;
              media) front_link settings/demo-surface-scroll; sleep 7; front_link settings/demo-surface-media ;; # scrolled up to the photo, then opens it
              from-list) front_link chats; sleep 3; dump "$OUT/.fl.xml"; tap "$OUT/.fl.xml" text "Trip to Varmond" ;; # a chat opened by a tap, not a link
              options|alert|rename|toast) front_link chats; sleep 3; front_link "settings/demo-surface-$w" ;; # act on the screen in front
              *) front_link "settings/demo-surface-$w" ;;
            esac
            case "$w" in
              toast) sleep 1.5; cap "$OUT/$S.png"; echo "shot $S" ;;
              hint) sleep 5; cap "$OUT/$S.png"; echo "shot $S" ;;
              *) sleep 7; shot "$S" ;;
            esac
            # Close what the surface opened; never press Back on the chat list (it leaves the app, and the next link
            # then lands in a recreated, empty window).
            case "$w" in
              rename)
                # Cancel, never Back: on hosted runners two Backs left the dialog open over every later page
                # (runs 42078151794, 42097602950). Then make sure it is gone.
                closed=""
                for _ in 1 2 3; do
                  dump "$OUT/.rn.xml"
                  if ! ui "$OUT/.rn.xml" exact "Rename chat" >/dev/null && ! ui "$OUT/.rn.xml" edit 0 >/dev/null; then closed=1; break; fi
                  tap "$OUT/.rn.xml" exact "Cancel" || true
                  sleep 2
                done
                if [ -z "$closed" ]; then
                  fail "surface-rename ($S): the Rename chat dialog is still open after Cancel"
                  adb shell am force-stop $PKG; sleep 2; front; sleep 12; front_link settings/glass-keep; sleep 1 # later pages must not sit under it
                fi
                continue ;;
              from-list) adb shell input keyevent 4; sleep 1; continue ;; # back to the list, not out of the app
              options|more|alert|toast|search-chats|search-people|share-in) adb shell input keyevent 4; sleep 1; continue ;;
            esac
            adb shell input keyevent 4; sleep 1 ;;
          qa|qa-*)
            # Visual QA (2026-11-16): the screens of features that shipped while no emulator ran, each as its real taps
            # open it, for looking at (and a few cheap checks). "qa" runs every part, "qa-search" one. Menu items are
            # picked by their id (the app logs it with each item) or by label in either language.
            Q="capture-${1%%x*}-$theme-qa"
            read -r QW QH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            QD=$(( $(adb shell wm density | tr -d '\r' | tail -1 | sed 's/.*: //') ))
            q_n() { adb logcat -d -s Suslik:I | grep -c "menus options end" || true; }
            q_opts() {
              local n; : > "$OUT/.qopts"
              for n in 1 2 3 4 5 6; do sleep 1; [ "$(q_n)" -gt "$1" ] && break; done
              [ "$(q_n)" -gt "$1" ] || return 1
              adb logcat -d -s Suslik:I | grep -E "menus option\||menus options end" | sed 's/^.*menus option/menus option/' | tac \
                | awk 'NR == 1 { next } /options end/ { exit } { print }' > "$OUT/.qopts"
              [ -s "$OUT/.qopts" ]
            }
            q_xy() { local t; for t in "$@"; do awk -F'|' -v t="$t" '$7 == t || tolower($2) == tolower(t) { print int(($3 + $5) / 2), int(($4 + $6) / 2); f = 1; exit } END { exit !f }' "$OUT/.qopts" && return 0; done; return 1; }
            q_has() { q_xy "$@" >/dev/null || fail "qa ($Q): the menu lacks \"$1\" (has: $(cut -d'|' -f2 "$OUT/.qopts" | tr '\n' ','))"; }
            q_pick() { local xy; xy=$(q_xy "$@") || { fail "qa ($Q): no \"$1\" in the menu (has: $(cut -d'|' -f2 "$OUT/.qopts" | tr '\n' ','))"; adb shell input keyevent 4; sleep 1; return 1; }; adb shell input tap $xy; sleep 3; }
            q_hold() { local b; b=$(q_n); adb shell input swipe $1 $2 $1 $2 900; q_opts "$b"; }
            # A second more once the options are there: the popup's blurred backdrop lands a frame or more later on the
            # emulator, and a shot before it showed the sheet over the sharp list (qa-select-03, runs 2 and 3).
            q_menu() { local b; b=$(q_n); adb shell input tap $1 $2; q_opts "$b" || return 1; sleep 1; }
            q_rows() { local n; for n in 1 2 3; do dump "$OUT/.qrows.xml"; ui "$OUT/.qrows.xml" rows | awk -F'|' -v w="$QW" '$3 >= 0 && $3 < w' > "$OUT/.qrows"; [ -s "$OUT/.qrows" ] && return 0; sleep 2; done; return 1; }
            q_rowxy() { grep -F "menus row|$1|" "$OUT/.qrows" | head -1 | awk -F'|' '{ print int(($3 + $5) / 2), int(($4 + $6) / 2) }'; }
            q_text() { local f=$1 t; shift; for t in "$@"; do ui "$f" text "$t" 2>/dev/null && return 0; done; return 1; }
            q_up() { adb shell input swipe $((QW / 2)) $((QH * 70 / 100)) $((QW / 2)) $((QH * 30 / 100)) 700; sleep 2; }
            # The keyboard down (Back takes it down while it is up, and only then: Back without it would leave the search).
            q_kbd() { adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent 4; sleep 2; }; true; }
            # No call UI anywhere (feature calls.none): no node of the screen names a call.
            q_nocalls() { grep -oiE '(text|content-desc)="[^"]*(\bcall\b|\bcalls\b)[^"]*"' "$OUT/$1.xml" | head -3 | grep . && echo "::warning::qa ($1): the screen names calls"; true; }
            # Out of a search field or a selection, never out of the app: Back only while the screen is not the plain chat list.
            q_home() { front_link chats; sleep 3; }
            if [ "$page" = qa ]; then parts="search select inbox share review similar chatinfo chat pages"; else parts=${page#qa-}; fi
            front_link settings/demo-menus-reset; sleep 12; front_link chats; sleep 4
            for part in $parts; do
              echo "qa: $part (${1%%x*} $theme $lang)"
              case "$part" in
                search)
                  # Universal search: the empty field, a name (top hit, people, chats, meetings with a moment, messages),
                  # Show all, a typo, filters as chips, nothing found, recent searches. The keyboard
                  # is up in the first shot of a query (as while typing) and put down for the rest: a swipe over it types.
                  q_home; front_link settings/demo-find; sleep 4; shot "$Q-search-01-empty"
                  front_link settings/demo-find-blake; sleep 5; shot "$Q-search-02-results-typing"
                  q_kbd; shot "$Q-search-03-results"
                  # The first row is under the search field, not behind it (the frosted bar hid the top hit, 2026-11-16).
                  ui "$OUT/$Q-search-03-results.xml" below "Top hit" || fail "qa ($Q): the top hit is not below the search field (hidden behind the bar, or not there)"
                  q_up; shot "$Q-search-04-scrolled"; q_up; shot "$Q-search-05-scrolled"
                  # Messages only: the group's Show all is the last row on screen.
                  front_link "settings/demo-find-the%20type%3Amessage"; sleep 5; q_kbd; dump "$OUT/.q.xml"; shot "$Q-search-06-messages"
                  xy=$(ui "$OUT/.q.xml" bigrow -1) && { adb shell input tap $xy; sleep 4; shot "$Q-search-07-show-all"; q_up; q_up; shot "$Q-search-07b-show-all-end"; }
                  front_link settings/demo-find-brian; sleep 5; q_kbd; shot "$Q-search-08-typo"
                  front_link "settings/demo-find-checkpoint%20type%3Ameeting%20from%3Abryan"; sleep 5; q_kbd; shot "$Q-search-10-chips"
                  front_link "settings/demo-find-file%20has%3Afile%20in%3Aplans%20after%3A2026-10"; sleep 5; shot "$Q-search-11-chips-many-typing"
                  front_link settings/demo-find-zzzzzz; sleep 5; q_kbd; shot "$Q-search-12-nothing"
                  # Recent searches: two results opened by a tap, then the field emptied.
                  for q in varmond "blake%20kim"; do
                    front_link "settings/demo-find-$q"; sleep 5; q_kbd; dump "$OUT/.q.xml"
                    xy=$(ui "$OUT/.q.xml" bigrow 0) && { adb shell input tap $xy; sleep 6; adb shell input keyevent 4; sleep 3; }
                  done
                  front_link settings/demo-find; sleep 4; q_kbd; shot "$Q-search-13-recents"
                  ui "$OUT/$Q-search-13-recents.xml" below "Recent searches" || fail "qa ($Q): no recent searches below the search field after opening two results"
                  grep -qE 'text="[^"]*(folder suggestion)' "$OUT/$Q-search-13-recents.xml" && fail "qa ($Q): the folder suggestions pill lies over the search"
                  # Leave the search: Back while its field is there.
                  for _ in 1 2 3; do dump "$OUT/.q.xml"; ui "$OUT/.q.xml" edit 0 >/dev/null 2>&1 || break; adb shell input keyevent 4; sleep 2; done
                  front ;;
                select)
                  # The chat list's selection bar (two chats: Chat about these, pin, mute, delete, ⋮) and the one delete sheet.
                  q_home; q_rows; xy=$(q_rowxy "Week plan")
                  if [ -n "$xy" ] && q_hold $xy && q_pick btn_selectChat "Select"; then
                    q_rows; xy=$(q_rowxy "Code review"); [ -n "$xy" ] && adb shell input tap $xy; sleep 2
                    shot "$Q-select-01-bar"
                    xy=$(ui "$OUT/$Q-select-01-bar.xml" topright) && q_menu $xy && { shot "$Q-select-02-more"; adb shell input keyevent 4; sleep 2; }
                    dump "$OUT/.q.xml"; xy=$(ui "$OUT/.q.xml" topbtn 1) && q_menu $xy && {
                      shot "$Q-select-03-delete-sheet"
                      [ "$(grep -c . "$OUT/.qopts")" = 2 ] || fail "qa ($Q): the delete sheet of a selection has $(grep -c . "$OUT/.qopts") items, not Delete and Cancel"
                      q_pick btn_cancel "Cancel"
                    } || fail "qa ($Q): the selection bar's delete opened no sheet"
                    adb shell input keyevent 4; sleep 2 # leaves the selection, not the app
                  else fail "qa ($Q): no selection from Week plan's menu"; fi
                  front ;;
                inbox)
                  # Inbox: a long press selects (the counter bar: Select all, Mark as read, Dismiss); ⋮ → Mark all as read.
                  front_link inbox; sleep 5; shot "$Q-inbox-01"
                  xy=$(ui "$OUT/$Q-inbox-01.xml" bigrow 0) && adb shell input swipe $xy $xy 900; sleep 2
                  xy=$(ui "$OUT/$Q-inbox-01.xml" bigrow 2) && adb shell input tap $xy; sleep 2
                  shot "$Q-inbox-02-selected"
                  for d in "Select all" "Mark as read" "Dismiss"; do
                    grep -qE "content-desc=\"(${d})\"" "$OUT/$Q-inbox-02-selected.xml" || fail "qa ($Q): the Inbox selection bar has no \"${d%%|*}\""
                  done
                  adb shell input keyevent 4; sleep 2 # leaves the selection
                  dump "$OUT/.q.xml"; xy=$(ui "$OUT/.q.xml" topright) && q_menu $xy && {
                    shot "$Q-inbox-03-more"; q_has btn_suslikInboxMarkAllRead "Mark all as read"; adb shell input keyevent 4; sleep 2
                  } || fail "qa ($Q): the Inbox ⋮ opened no menu"
                  q_home ;;
                share)
                  # Text shared in from another app: the chat picker with its "New chat" row.
                  adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "'Tram 12 before 8'" $PKG >/dev/null
                  sleep 8; shot "$Q-share-01-sheet"
                  # Its "New chat" row leads the list (it never showed on first opening, and the first row of chats broke, 2026-11-16).
                  grep -qE 'content-desc="New chat"' "$OUT/$Q-share-01-sheet.xml" || fail "qa ($Q): the share sheet has no New chat row"
                  adb shell input keyevent 4; sleep 2; front ;;
                review)
                  # A folder suggestion reviewed in its chat: the bar under the header (ADD · FOLDER ▾ · DISMISS · CREATE),
                  # the other-folder sheet and the new-folder dialog. All four buttons must lie inside the screen.
                  q_home; dump "$OUT/.q.xml"; shot "$Q-review-01-pill"
                  # The pill's close button keeps its width beside the label (Russian squeezed it to half at 360 dp).
                  cw=$(grep -oE 'content-desc="Hide"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' "$OUT/.q.xml" | head -1 | sed -E 's/.*bounds="\[([0-9]+),[0-9]+\]\[([0-9]+),.*/\1 \2/' | awk '{ print $2 - $1 }')
                  [ -n "$cw" ] && [ "$cw" -ge $((QD * 34 / 160)) ] && echo "qa: the pill's close button is $cw px wide" || fail "qa ($Q): the suggestions pill's close button is ${cw:-not there} px wide, not 36 dp, at ${1%%x*} px in $lang"
                  r0=$(adb logcat -d -s Suslik:I | grep -c "folder suggestions rows end" || true)
                  xy=$(q_text "$OUT/.q.xml" "folder suggestion") && adb shell input tap $xy || fail "qa ($Q): no folder suggestions pill on the chat list"
                  for _ in 1 2 3 4 5 6; do sleep 1; [ "$(adb logcat -d -s Suslik:I | grep -c "folder suggestions rows end" || true)" -gt "$r0" ] && break; done
                  shot "$Q-review-02-list"
                  xy=$(adb logcat -d -s Suslik:I | grep "folder suggestions row|" | tail -1 | awk -F'|' '{ print $3, $4 }')
                  if [ -n "$xy" ]; then
                    adb shell input tap $xy; sleep 7; shot "$Q-review-03-bar"
                    # The app says how each button of the bar was laid out: its label whole ("ok") or cut with "…" ("cut").
                    tb=$(adb logcat -d -s Suslik:I | grep "top bar: " | tail -1 | sed 's/.*top bar: //')
                    case "$tb" in *=cut*) fail "qa ($Q): the review bar cuts a button's label at ${1%%x*} px in $lang ($tb)" ;; *=ok*=ok*=ok*=ok*) echo "qa: the review bar's four labels are whole ($tb)" ;; *) fail "qa ($Q): the review bar has not four buttons ($tb)" ;; esac
                    xy=$(q_text "$OUT/$Q-review-03-bar.xml" "▾") && q_menu $xy && { shot "$Q-review-04-folder-sheet"; adb shell input keyevent 4; sleep 2; }
                    xy=$(q_text "$OUT/$Q-review-03-bar.xml" "Create") && { adb shell input tap $xy; sleep 3; shot "$Q-review-05-new-folder"; dump "$OUT/.q.xml"; xy=$(q_text "$OUT/.q.xml" "Cancel") && adb shell input tap $xy; sleep 2; adb shell input keyevent 111; sleep 1; }
                    adb shell input keyevent 4; sleep 3 # the chat → the suggestions list
                  else fail "qa ($Q): the suggestions list logged no row"; fi
                  adb shell input keyevent 4; sleep 2; front ;;
                similar)
                  # A folder tab's long-press menu with "Find similar chats", and what it opens.
                  q_home; front_link settings/demo-folders-tab-4; sleep 2
                  b=$(q_n); front_link settings/demo-folders-tabmenu
                  if q_opts "$b"; then
                    shot "$Q-similar-01-tab-menu"; q_has btn_suslikFolderSimilar "Find similar chats"
                    q_pick btn_suslikFolderSimilar "Find similar chats" && { sleep 1; cap "$OUT/$Q-similar-02-toast.png"; sleep 6; shot "$Q-similar-03-found"; dump "$OUT/.q.xml"; q_text "$OUT/.q.xml" "▾" >/dev/null && { adb shell input keyevent 4; sleep 2; }; }
                  else fail "qa ($Q): no menu on the Work tab"; fi
                  front; front_link settings/demo-folders-tab-0; sleep 2 ;;
                chatinfo)
                  # The chat info page (a tap on the chat's header): About of a chat about a meeting, About and Files of a
                  # chat with files. Its tabs are drawn: they are tapped where their strip is.
                  front_link settings/demo-meeting-chat; sleep 7; dump "$OUT/.q.xml"
                  xy=$(ui "$OUT/.q.xml" topright) && { read -r _ y <<< "$xy"; adb shell input tap $((QW * 2 / 5)) $y; sleep 5; shot "$Q-chatinfo-01-about"; q_nocalls "$Q-chatinfo-01-about"
                    ui "$OUT/$Q-chatinfo-01-about.xml" tabstrip 0 2 >/dev/null || fail "qa ($Q): a tap on the chat's header opened no page with tabs"
                    adb shell input keyevent 4; sleep 2; }
                  adb shell input keyevent 4; sleep 2
                  front_link settings/demo-surface-chat; sleep 7; dump "$OUT/.q.xml"
                  xy=$(ui "$OUT/.q.xml" topright) && { read -r _ y <<< "$xy"; adb shell input tap $((QW * 2 / 5)) $y; sleep 5; shot "$Q-chatinfo-02-about-plain"
                    xy=$(ui "$OUT/$Q-chatinfo-02-about-plain.xml" tabstrip 1 2) && adb shell input tap $xy
                    sleep 6; shot "$Q-chatinfo-03-files"
                    # Back on About, a swipe towards Files let go early: the header is whole again, the tabs where they were.
                    tf=$(ui "$OUT/$Q-chatinfo-03-files.xml" tabstrip 0 2 | cut -d' ' -f2)
                    xy=$(ui "$OUT/$Q-chatinfo-03-files.xml" tabstrip 0 2) && adb shell input tap $xy; sleep 3; dump "$OUT/.q.xml"; t0=$(ui "$OUT/.q.xml" tabstrip 0 2 | cut -d' ' -f2)
                    adb shell input swipe $((QW * 85 / 100)) $((QH * 6 / 10)) $((QW * 15 / 100)) $((QH * 6 / 10)) 250; sleep 4; shot "$Q-chatinfo-04-after-swipe"
                    t1=$(ui "$OUT/$Q-chatinfo-04-after-swipe.xml" tabstrip 0 2 | cut -d' ' -f2)
                    # Wherever the swipe ended (About again, or Files), the header is that tab's: never in between.
                    if [ -n "$t1" ] && { [ "$t1" = "$t0" ] || [ "$t1" = "$tf" ]; }; then echo "qa: after a swipe the tabs are at y=$t1 (About $t0, Files $tf)"; else fail "qa ($Q): after a swipe the chat info tabs are at y=${t1:-?}, neither About's ($t0) nor Files' ($tf)"; fi
                    adb shell input keyevent 4; sleep 2; }
                  adb shell input keyevent 4; sleep 2; front ;;
                chat)
                  # In a chat: "Bot offline" under the title, ⋮ with "Edit last message" and what it does, a message's
                  # menu with Export, its two ways, and the picture it makes.
                  front_link settings/demo-chat; sleep 7; front_link settings/demo-bot-offline; sleep 3; shot "$Q-chat-01-bot-offline"
                  grep -qE 'text="Bot offline"' "$OUT/$Q-chat-01-bot-offline.xml" || echo "::warning::qa ($Q): no Bot offline in the dump (the subtitle may be drawn)"
                  xy=$(ui "$OUT/$Q-chat-01-bot-offline.xml" topright) && q_menu $xy && {
                    shot "$Q-chat-02-more"; q_has btn_suslikEditLast "Edit last message"
                    grep -iE 'call' "$OUT/.qopts" && fail "qa ($Q): the chat's ⋮ offers a call"
                    q_pick btn_suslikEditLast "Edit last message" && { sleep 1; cap "$OUT/$Q-chat-03-edit-last.png"; echo "shot $Q-chat-03-edit-last"; sleep 3; front_link settings/demo-reply-clear-input; sleep 1; adb shell input keyevent 111; sleep 1; }
                  } || fail "qa ($Q): the chat's ⋮ opened no menu"
                  front_link settings/demo-bot-online; sleep 2
                  front_link settings/demo-reply-where; sleep 3
                  g=$(adb logcat -d -s Suslik:I | grep "reply geometry: in " | tail -1 | sed 's/.*reply geometry: in //'); read -r _ x1 y1 x2 y2 <<< "$g"
                  if [ -n "${y2:-}" ] && q_menu $(( (x1 + x2) / 2 )) $(( (y1 + y2) / 2 )); then
                    shot "$Q-chat-04-message-menu"
                    b=$(q_n)
                    if q_pick btn_suslikExportMessage "Export" && q_opts "$b"; then
                      shot "$Q-chat-05-export-ways"
                      q_pick btn_suslikExportPicture "As a picture" && { sleep 4; shot "$Q-chat-06-export-share"
                        adb exec-out su 0 sh -c "cat /data/data/$PKG/files/media/share/*.png" > "$OUT/$Q-chat-07-exported.png" 2>/dev/null; [ -s "$OUT/$Q-chat-07-exported.png" ] || rm -f "$OUT/$Q-chat-07-exported.png"
                        adb shell input keyevent 4; sleep 2; front; }
                    else fail "qa ($Q): Export opened no choice of text or picture"; fi
                  else fail "qa ($Q): no menu on a bot message"; fi
                  adb shell input keyevent 4; sleep 2; front ;;
                pages)
                  # The side menu, Settings (its end: the version), a person: no call anywhere, the version as 2.x.
                  q_home; dump "$OUT/.q.xml"; tap "$OUT/.q.xml" menubtn; sleep 3; shot "$Q-pages-01-drawer"; q_nocalls "$Q-pages-01-drawer"; adb shell input keyevent 4; sleep 2
                  front_link settings/root; sleep 4; shot "$Q-pages-02-settings"; q_nocalls "$Q-pages-02-settings"
                  q_up; shot "$Q-pages-03-settings"; q_up; shot "$Q-pages-04-settings-end"
                  # The version Settings shows under Updates is the package's (the row is drawn, not in the dump): 2.x.y.
                  ver=$(adb shell dumpsys package $PKG | sed -n 's/.*versionName=//p' | head -1 | tr -d '\r'); case "$ver" in 2.[0-9]*.[0-9]*) echo "qa: version $ver" ;; *) fail "qa ($Q): the app's version is '$ver', not 2.x.y" ;; esac
                  front_link person/v_blake; sleep 5; shot "$Q-pages-05-person"; q_nocalls "$Q-pages-05-person"; adb shell input keyevent 4; sleep 2
                  q_home ;;
              esac
            done
            front_link settings/demo-menus-off; sleep 12; front_link chats; sleep 2
            continue ;;
          chats) shot "capture-${1%%x*}-$theme-$name"; continue ;; # Back on the chat list would leave the app
          settings/glass-*) shot "capture-${1%%x*}-$theme-$name"; continue ;; # a switch, no screen: Back would leave the app
          update)
            # The update download (SusUpdater, demo: the real published APK at 600 KB/s): mid-way in Settings → Updates
            # and in the notification; cut at 35 % → stopped with Retry; retry → resumes with a range; done → Install.
            U="capture-${1%%x*}-$theme-update"
            sleep 6; shot "$U-1-progress"
            adb shell cmd statusbar expand-notifications; sleep 2; shot "$U-2-notification"; adb shell cmd statusbar collapse; sleep 1
            front_link settings/demo-update-cut; sleep 24; shot "$U-3-stopped"
            adb shell cmd statusbar expand-notifications; sleep 2; shot "$U-4-stopped-notification"; adb shell cmd statusbar collapse; sleep 1
            before=$(adb logcat -d -s SusUpdater:I | grep -c "downloaded " || true)
            front_link settings/demo-update-retry; sleep 5; shot "$U-5-resumed"
            for _ in $(seq 1 30); do [ "$(adb logcat -d -s SusUpdater:I | grep -c "downloaded " || true)" -gt "$before" ] && break; sleep 2; done
            last=$(adb logcat -d -s SusUpdater:I | grep "downloaded " | tail -1); echo "update $U: $last"
            echo "$last" | grep -q "HTTP 206, resumed from [1-9]" || echo "::warning::update ($U): the retry did not resume with a range"
            sleep 2; shot "$U-6-ready" ;;
          meetings-select)
            # Long-press a meeting (selection opens), tap two more, then Ask Suslik: a chat with them as its context.
            dump "$OUT/.meet.xml"
            xy=$(ui "$OUT/.meet.xml" text "Meeting 1") && adb shell input swipe $xy $xy 900; sleep 1.5
            tap "$OUT/.meet.xml" text "Meeting 3"; sleep 1
            tap "$OUT/.meet.xml" text "Kestrel growth"; sleep 1.5
            shot "capture-${1%%x*}-$theme-meetings-selected"
            tap "$OUT/capture-${1%%x*}-$theme-meetings-selected.xml" text "Ask Suslik" || fail "no Ask Suslik button in the selection header"
            sleep 6
            shot "capture-${1%%x*}-$theme-meetings-context-chat"
            # Bubbles are drawn on a canvas (not in the UI dump): the screenshot shows the context message.
            adb shell input keyevent 4; sleep 2 ;; # the chat opened over Meetings; the loop's Back leaves Meetings
          meetings-share)
            # Meetings as Markdown files (feature: meetings.export): select three, Share in the header -> the option sheet
            # (Summary and transcript / Summary only / Transcript only; One file per meeting / All in one file), Share ->
            # Android's share sheet with the files. Then Transcript only + All in one file -> one file. Then one meeting's
            # ⋮ -> Share as files…: the sheet without the Files choice. The app logs what it handed over.
            S="capture-${1%%x*}-$theme-meetings-share"
            mshare() { adb logcat -d -s Suslik:I | grep "meetings share: " | tail -1; }
            # Telegram X's option sheet is a window of its own: dumped with --windows to see it.
            wdump() { adb shell rm -f /sdcard/ui.xml; timeout 30 adb shell uiautomator dump --windows /sdcard/ui.xml >/dev/null 2>&1; timeout 15 adb pull /sdcard/ui.xml "$1" >/dev/null 2>&1; }
            mexpect() { # <what> <expected part of the log line>
              local l; l=$(mshare); [ "$l" != "$MSH0" ] && case "$l" in *"$2"*) echo "meetings-share $1: ${l#*meetings share: }"; return 0 ;; esac
              fail "meetings-share $1 ($theme): expected '$2', log: ${l:-none}"; }
            dump "$OUT/.msh.xml"
            xy=$(ui "$OUT/.msh.xml" text "Meeting 1") && adb shell input swipe $xy $xy 900; sleep 1.5
            tap "$OUT/.msh.xml" text "Meeting 3"; sleep 1
            tap "$OUT/.msh.xml" text "Kestrel growth"; sleep 1.5
            dump "$OUT/.msh.xml"
            tap "$OUT/.msh.xml" text "Share the selected meetings" || fail "meetings-share: no Share button in the selection header"
            sleep 2
            shot "$S-0-options"; wdump "$OUT/.msw.xml"
            MSH0=$(mshare)
            tap "$OUT/.msw.xml" exact Share || fail "meetings-share: no Share button in the option sheet"
            sleep 7
            shot "$S-1-chooser"; wdump "$OUT/$S-1-chooser-windows.xml"
            mexpect "default" "both perMeeting, 3 of 3 meetings, 3 files"
            adb shell input keyevent 4; sleep 2
            dump "$OUT/.msh.xml"
            tap "$OUT/.msh.xml" text "Share the selected meetings" || fail "meetings-share: the selection did not stay after sharing"
            sleep 2; wdump "$OUT/.msw.xml"
            tap "$OUT/.msw.xml" text "Transcript only" || fail "meetings-share: no 'Transcript only' row"; sleep 0.7
            tap "$OUT/.msw.xml" text "All in one file" || fail "meetings-share: no 'All in one file' row"; sleep 0.7
            shot "$S-2-options-picked"
            MSH0=$(mshare)
            tap "$OUT/.msw.xml" exact Share; sleep 7
            shot "$S-3-chooser-one-file"
            mexpect "one file" "transcript oneFile, 3 of 3 meetings, 1 files"
            adb shell input keyevent 4; sleep 2
            adb shell input keyevent 4; sleep 1 # leaves the selection
            front_link meeting/demo-meeting-1; sleep 5
            dump "$OUT/.msh.xml"; tap "$OUT/.msh.xml" topright; sleep 1.5
            dump "$OUT/.msh.xml"; tap "$OUT/.msh.xml" text "Share as files" || fail "meetings-share: no 'Share as files…' in the meeting's menu"
            sleep 2
            shot "$S-4-one-meeting-options"; wdump "$OUT/.msw.xml"
            grep -q 'Transcript only' "$OUT/.msw.xml" || fail "meetings-share: the one-meeting sheet is not in the dump"
            grep -q 'All in one file' "$OUT/.msw.xml" && fail "meetings-share: one meeting offers the Files choice"
            MSH0=$(mshare)
            tap "$OUT/.msw.xml" exact Share; sleep 6
            shot "$S-5-one-meeting-chooser"
            mexpect "one meeting" "both perMeeting, 1 of 1 meetings, 1 files"
            adb shell input keyevent 4; sleep 2 ;;
          mentions)
            # @-mentions (gateway docs/MENTIONS.md, sus Mentions, ui/SusMentions): "@" in the composer opens the picker (the
            # demo's people, meetings, chats, files…), typing filters it, a type chip or "@m:" narrows it, a tap inserts the
            # token, Backspace takes the whole token, and the sent bubble shows it as a link the demo server got as a mention.
            M="capture-${1%%x*}-$theme-mentions"
            kb_down() { adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent 4; sleep 1; }; true; }
            # The picker's rows (Telegram X result views) top to bottom: "x y" of the n-th (0 = the type chips).
            mrow() { dump "$OUT/.men.xml"; python3 - "$OUT/.men.xml" "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
rows = []
for n in ET.parse(sys.argv[1]).getroot().iter('node'):
    if n.get('resource-id', '').endswith(':id/result'):
        m = re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', n.get('bounds', ''))
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            rows.append((y1, x1, x2, y2))
rows.sort()
i = int(sys.argv[2])
if i >= len(rows):
    sys.exit(1)
y1, x1, x2, y2 = rows[i]
print((x1 + x2) // 2, (y1 + y2) // 2, x1, y1, x2, y2, len(rows))
PY
            }
            mlog() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            front_link settings/demo-drafts-clear; sleep 2
            front_link settings/demo-chat; sleep 6
            front_link settings/demo-reply-clear-input; sleep 1
            dump "$OUT/.men.xml"; tap "$OUT/.men.xml" edit 0; sleep 1
            adb shell input text "Prep%sme%sfor"; sleep 1; adb shell input keyevent 62; sleep 1
            adb shell input text "@"; sleep 3
            shot "$M-0-at"
            n0=$(mlog "mentions: "); adb shell input text "bla"; sleep 4
            [ "$(mlog "mentions: ")" -gt "$n0" ] || fail "mentions ($M): typing after @ asked nothing"
            shot "$M-1-query"
            r=$(mrow 0) || fail "mentions ($M): no picker rows on screen"
            echo "mentions $M: chips row $r"
            r1=$(mrow 1) || fail "mentions ($M): no result row under the chips"
            ins=$(mlog "mention inserted")
            read -r x y _ <<< "$r1"; adb shell input tap "$x" "$y"; sleep 3
            [ "$(mlog "mention inserted")" -gt "$ins" ] || fail "mentions ($M): the tap inserted no token"
            shot "$M-2-token"
            # One Backspace takes the whole token back out, a second @ brings the picker again.
            adb shell input keyevent 67; sleep 2; adb shell input keyevent 67; sleep 2
            shot "$M-3-backspace"
            left=$(grep -o 'text="[^"]*"[^>]*class="android.widget.EditText"' "$OUT/$M-3-backspace.xml" | head -1 | sed 's/^text="\([^"]*\)".*/\1/')
            # Against what the field said with the token (adb's typing on this emulator sometimes drops a word before it).
            had=$(grep -o 'text="[^"]*"[^>]*class="android.widget.EditText"' "$OUT/$M-2-token.xml" | head -1 | sed 's/^text="\([^"]*\)".*/\1/')
            want=${had%"@Blake Ito "}
            if [ "$had" != "$want" ] && [ "${left% }" = "${want% }" ]; then echo "mentions $M: one Backspace took the whole token ('$had' -> '$left')"
            else fail "mentions ($M): after Backspace the field says '$left' (with the token: '$had')"; fi
            adb shell input text "@m:"; sleep 4
            shot "$M-4-type-meetings"
            r1=$(mrow 1) && { read -r x y _ <<< "$r1"; adb shell input tap "$x" "$y"; sleep 3; }
            adb shell input text "and"; sleep 1; adb shell input keyevent 62; sleep 1; adb shell input text "@"; sleep 3
            r1=$(mrow 1) && { read -r x y _ <<< "$r1"; adb shell input tap "$x" "$y"; sleep 3; }
            shot "$M-5-two-tokens"
            sends=$(mlog "send [0-9]* mention")
            dump "$OUT/.men.xml"; tap "$OUT/.men.xml" send; sleep 3
            kb_down; sleep 6
            [ "$(mlog "send [0-9]* mention")" -gt "$sends" ] || fail "mentions ($M): the message went without mentions"
            shot "$M-6-sent"
            adb logcat -d -s Suslik:I | grep -E "mention|mentions:" | tail -8
            front_link settings/demo-reply-clear-input; sleep 1
            continue ;;
          drafts)
            # Per-chat drafts (sus Drafts): text typed and not sent stays when the chat is left (red "Draft:" in the
            # chat list), comes back in the composer when the chat opens again, and after the app restarts; a reply
            # draft keeps its reply bar. Typed through Telegram X's own composer (adb), left with Back.
            kb_down() { adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent 4; sleep 1; }; true; }
            leave() { kb_down; adb shell input keyevent 4; sleep 3; } # keyboard if up, then Back out of the chat
            # adb types slowly on the CI emulator (the first pass got 2 of 5 words before Back): a word at a time.
            say() { local first=1; for w in "$@"; do [ -n "$first" ] || adb shell input keyevent 62; first=""; adb shell input text "$w"; sleep 1; done; sleep 2; }
            D="capture-${1%%x*}-$theme-drafts"
            front_link settings/demo-drafts-clear; sleep 2
            front_link settings/demo-chat; sleep 6
            dump "$OUT/.drf.xml"; tap "$OUT/.drf.xml" edit 0; sleep 1
            say Half a thought for later
            shot "$D-0-typed"
            leave
            front_link settings/demo-surface-reply; sleep 8 # "Trip to Varmond", Reply on the newest bot message
            dump "$OUT/.drf.xml"; tap "$OUT/.drf.xml" edit 0; sleep 1
            say Book the tram
            shot "$D-1-reply-typed"
            leave
            front_link chats; sleep 4
            shot "$D-2-list"
            front_link settings/demo-chat; sleep 6
            shot "$D-3-restored"
            leave
            front_link settings/demo-surface-chat; sleep 7
            shot "$D-4-reply-restored"
            leave
            # A new process: the drafts come from the file next to the session.
            adb shell am force-stop $PKG; sleep 2; front; sleep 15
            front_link settings/glass-keep; sleep 1; front_link chats; sleep 4
            shot "$D-5-list-after-restart"
            front_link settings/demo-surface-chat; sleep 8
            shot "$D-6-reply-after-restart"
            adb logcat -d | grep -E "drafts: [0-9]+ restored" | tail -1
            leave
            front_link chats; sleep 2
            continue ;;
          draft-versions)
            # A draft changed here and on another device, both kept (sus DraftConflicts, ui/SusDraftVersions): the
            # tray's row with Compare, the keyboard up, the Compare sheet with short, long and sent copies and files on
            # the other device, the chat list's "Draft (2 versions)". Invented drafts from the demo links; the
            # invariant: the tray is on screen above the composer.
            V="capture-${1%%x*}-$theme-draft-versions"
            vkb_down() { adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent 4; sleep 1; }; true; }
            vwhere() { front_link settings/demo-draft-versions-where; sleep 2; adb logcat -d -s Suslik:I | grep "draft versions geometry:" | tail -1 | sed 's/.*geometry: //'; }
            front_link settings/demo-draft-versions-chat; sleep 7
            front_link settings/demo-draft-versions-seed; sleep 4
            shot "$V-1-bar"
            g=$(vwhere); echo "draft-versions $V: $g"
            case "$g" in *"shown true"*"visible true"*) ;; *) fail "draft-versions ($V): no tray for two versions: $g" ;; esac
            dump "$OUT/.dv.xml"; tap "$OUT/.dv.xml" edit 0; sleep 2
            shot "$V-2-keyboard"
            vkb_down
            front_link settings/demo-draft-versions-sheet; sleep 3
            shot "$V-3-sheet"
            adb shell input keyevent 4; sleep 2
            front_link settings/demo-draft-versions-seed-long; sleep 4
            front_link settings/demo-draft-versions-sheet; sleep 3
            shot "$V-4-sheet-long"
            adb shell input keyevent 4; sleep 2
            front_link settings/demo-draft-versions-seed-files; sleep 4
            front_link settings/demo-draft-versions-sheet; sleep 3
            shot "$V-5-sheet-files"
            adb shell input keyevent 4; sleep 2
            front_link settings/demo-draft-versions-seed-sent; sleep 4
            shot "$V-6-bar-sent"
            front_link settings/demo-draft-versions-sheet; sleep 3
            shot "$V-7-sheet-sent"
            adb shell input keyevent 4; sleep 2
            front_link settings/demo-draft-versions-seed; sleep 4 # text here again: the row moves up with its draft
            adb shell input keyevent 4; sleep 3
            shot "$V-8-chat-list"
            continue ;;
          comments|comments-720-night)
            # "comments-720-night": only that pass, for a frame missing from a full run.
            if [ "$page" != comments ] && { [ "${1%%x*}" != 720 ] || [ "$theme" != night ]; }; then continue; fi
            # Comments on selected text (ui/comments, sus TextComments): the selection's toolbar, the glass input, the
            # highlight and tray, a tap on a highlight, the list, the draft line in Chats, a restart, then both ways of
            # sending. Real taps and typing wherever the system can reach it; bubbles are drawn on a canvas, so the
            # selection comes from a demo link and the geometry from the app's log. The invariant: nothing of the newest
            # bubble is under the tray.
            C="capture-${1%%x*}-$theme-comments"
            # A frame is a screenshot alone, and the whole flow runs once. The other passes capture what looks different there.
            CS=1
            cfull=""; [ "$page" = comments ] && [ "${1%%x*}" = 1080 ] && [ "$theme" = light ] && cfull=1
            cz() { sleep $(( $1 * CS )); }
            cshot() { sleep 1; cap "$OUT/$1.png"; echo "shot $1"; }
            kbc_down() { adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent 4; cz 1; }; true; }
            csay() { local first=1; for w in "$@"; do [ -n "$first" ] || adb shell input keyevent 62; first=""; adb shell input text "$w"; cz 1; done; cz 2; }
            cgeo() {
              local before; before=$(adb logcat -d -s Suslik:I | grep -c "comments geometry:" || true)
              front_link settings/demo-comments-where; cz 3
              [ "$(adb logcat -d -s Suslik:I | grep -c "comments geometry:" || true)" -gt "$before" ] || return 0
              adb logcat -d -s Suslik:I | grep "comments geometry:" | tail -1 | sed 's/.*comments geometry: //'
            }
            cfield() { echo "$2" | sed -n "s/.* $1 \\([0-9]*\\) \\([0-9]*\\).*/\\1 \\2/p"; }
            ccover() { # $1 = geometry: the newest bubble must end above the tray
              local top low
              top=$(echo "$1" | sed -n 's/.* tray [0-9]* \([0-9]*\) .*/\1/p'); low=$(echo "$1" | sed -n 's/.* lowest \([0-9]*\).*/\1/p')
              if [ -n "$top" ] && [ -n "$low" ] && [ "$low" -gt "$top" ]; then fail "comments ($C): the tray (top $top) covers the last message (bottom $low)"; fi
            }
            # A dump of a busy screen often comes back empty, or not at all (the old file must not pass for it): keep asking.
            # With --windows it reads every window: the selection's toolbar, dialogs and option sheets are not the one a plain dump reads.
            cdump() { # [--windows]
              local i
              for i in 1 2 3 4 5 6; do
                rm -f "$OUT/.com.xml"; adb shell rm -f /sdcard/ui.xml
                timeout $(( 25 * CS )) adb shell uiautomator dump ${1:-} /sdcard/ui.xml >/dev/null 2>&1
                timeout 15 adb pull /sdcard/ui.xml "$OUT/.com.xml" >/dev/null 2>&1
                grep -q 'text="[^"]' "$OUT/.com.xml" 2>/dev/null && return 0
                cz 2
              done
              return 1
            }
            ctap() { cdump --windows; tap "$OUT/.com.xml" text "$1"; }
            front_link settings/demo-comments-chat; cz 9
            front_link settings/demo-comments-clear; cz 2
            front_link settings/demo-reply-clear-input; cz 1
            front_link settings/demo-comments-select; cz 4
            cshot "$C-01-toolbar"
            if [ -n "$cfull" ]; then
              ctap "Comment" && echo "comments $C: tapped Comment on the toolbar" || { fail "comments ($C): Comment not on the toolbar"; front_link settings/demo-comments-compose; }
              cz 4
              cshot "$C-02-input"
              csay is it crowded then
              ctap "Save" || fail "comments ($C): no Save"
              cz 4; kbc_down
              cshot "$C-04-one-comment"
              g=$(cgeo); case "$g" in *"count 1"*) ;; *) fail "comments ($C): Save did not add the comment: $g" ;; esac
            else
              front_link settings/demo-comments-compose; cz 4
              cshot "$C-02-input"
              kbc_down; ctap "Cancel" || fail "comments ($C): no Cancel"; cz 2; kbc_down
            fi
            front_link settings/demo-comments-seed; cz 4
            cshot "$C-05-tray"
            g=$(cgeo); echo "comments $C: $g"; ccover "$g"
            case "$g" in *"count 2"*) ;; *) fail "comments ($C): the demo comments did not save" ;; esac
            if [ -n "$cfull" ]; then
              hl=$(cfield highlight "$g")
              if [ -n "$hl" ]; then
                adb shell input tap $hl; cz 4; kbc_down; cshot "$C-06-tap-highlight"
                if ctap "Cancel"; then grep -qi 'text="Delete"' "$OUT/.com.xml" || fail "comments ($C): the editor from a highlight has no Delete"; else fail "comments ($C): a tap on the highlight did not open the comment"; fi
                cz 2; kbc_down
              else fail "comments ($C): no highlight on screen"; fi
            fi
            ctap "2 comments" || fail "comments ($C): no tray to open"
            cz 4
            cshot "$C-07-list"
            if [ -n "$cfull" ]; then
              ctap "1. «" || fail "comments ($C): no row in the list"
              cz 3
              cshot "$C-08-options"
              if ctap "Jump to the message"; then cz 3; cshot "$C-09-jumped"; else fail "comments ($C): no Jump"; adb shell input keyevent 4; cz 2; adb shell input keyevent 4; cz 2; fi
            else
              adb shell input keyevent 4; cz 2
            fi
            adb shell input keyevent 4; cz 3
            cshot "$C-10-chat-list"
            front_link settings/demo-comments-chat; cz 7
            if [ -n "$cfull" ]; then
              # A new process: the comments come from the file next to the session.
              adb shell am force-stop $PKG; sleep 2; adb logcat -c; front
              for _ in $(seq 40); do adb logcat -d | grep -qE "comments: [0-9]+ restored" && break; sleep 10; done
              cz 8
              front_link settings/glass-keep; cz 1; front_link chats; cz 4
              cshot "$C-11-chats-after-restart"
              adb logcat -d | grep -E "comments: [0-9]+ restored" | tail -1 | grep . || fail "comments ($C): nothing restored after a restart"
              front_link settings/demo-comments-chat; cz 8
              cshot "$C-12-chat-after-restart"
              # The chat opens where it was left, which the jump above scrolled up: no check of the tray against its end here.
              g=$(cgeo); echo "comments $C after restart: $g"
              # Sending the composer normally takes them along, with the text as the overall note.
              cdump; tap "$OUT/.com.xml" edit 0; cz 1
              csay please keep it short
              cshot "$C-13-note"
              cdump; tap "$OUT/.com.xml" send; cz 3; kbc_down
              cz 8
              cshot "$C-14-sent"
              adb logcat -d -s Suslik:I | grep -q "send comments" || fail "comments ($C): the composer's send did not take the comments"
              front_link settings/demo-comments-seed; cz 4
            fi
            g=$(cgeo); snd=$(cfield send "$g")
            if [ -n "$snd" ]; then adb shell input tap $snd; cz 9; cshot "$C-15-sent-from-tray"; else fail "comments ($C): no tray to send from"; fi
            g=$(cgeo); echo "comments $C sent: $g"; case "$g" in *"count 0"*) ;; *) fail "comments ($C): comments left after sending" ;; esac
            adb shell input keyevent 4; cz 2
            cshot "$C-17-chats-after-send"
            continue ;;
          attach-plus)
            # The composer's "+" with real taps (ui/SusAttach; owner: Media and Files, the system's pickers,
            # and voice messages only): the composer, the "+" menu (Telegram X's option sheet, exactly Media and Files),
            # the system photo picker with a picture picked (a row with its thumbnail above the field), the system file
            # picker with a PDF (a second row), text typed and Send: one message with both files and the text. Then a tap
            # on the mic (a hint, never video mode), the mic held (recording) and let go (a voice message sent). What the
            # demo server got is the check ("demo: the server got").
            A="capture-${1%%x*}-$theme-attach-plus"
            read -r W H < <(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')
            D=${2:-420}
            ap_kb_down() { adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent 4; sleep 2; }; true; }
            ap_snap() { cap "$OUT/$1.png"; echo "shot $1"; }
            ap_got() { adb logcat -d -s Suslik:I | grep "demo: the server got" | tail -n +$(($1 + 1)) | grep -c "$2" || true; }
            ap_count() { adb logcat -d -s Suslik:I | grep -c "demo: the server got" || true; }
            ap_plus() { dump "$OUT/.ap.xml"; tap "$OUT/.ap.xml" text "Attach" || { fail "attach-plus ($A): no \"+\" in the composer"; return 1; }; sleep 3; }
            front_link settings/demo-attach-seed; sleep 3
            front_link settings/demo-chat; sleep 10; ap_kb_down
            shot "$A-1-composer"
            # 1. The menu: exactly Media and Files (the sheet logs its rows: "menus option|<title>|…").
            before=$(adb logcat -d -s Suslik:I | grep -c "menus option|" || true)
            ap_plus || continue
            ap_snap "$A-2-menu"
            opts=$(adb logcat -d -s Suslik:I | grep "menus option|" | tail -n +$((before + 1)) | cut -d'|' -f2 | tr '\n' ' ')
            echo "attach-plus $A: the \"+\" offers: $opts"
            [ "$opts" = "Media Files " ] || fail "attach-plus ($A): the \"+\" offers \"$opts\", not Media and Files"
            # 2. Media: the system photo picker, a picture: a row with its thumbnail above the field, nothing sent.
            n=$(ap_count)
            dump "$OUT/.ap.xml"; tap "$OUT/.ap.xml" textis "Media" || adb shell input tap $(( W / 4 )) $(( H - (360 * D / 420) ))
            for _ in 1 2 3 4 5 6; do sleep 4; dump "$OUT/.ap.xml" && grep -q 'package="com[^"]*providers.media' "$OUT/.ap.xml" && break; done
            grep -q 'package="com[^"]*providers.media' "$OUT/.ap.xml" || fail "attach-plus ($A): Media did not open the system photo picker"
            sleep 2; ap_snap "$A-3-photo-picker"
            tap "$OUT/.ap.xml" text "Photo taken" || fail "attach-plus ($A): no picture in the photo picker"
            sleep 2; dump "$OUT/.ap.xml"; ap_snap "$A-4-photo-picked"
            tap "$OUT/.ap.xml" text "Add (" || tap "$OUT/.ap.xml" textis "Add" || fail "attach-plus ($A): no Add in the photo picker"
            sleep 12; ap_kb_down; ap_snap "$A-5-photo-row"
            [ "$(ap_got "$n" "file(s)")" -eq 0 ] || fail "attach-plus ($A): the picture went before Send"
            # 3. Files: the system file picker, the seeded PDF: a second row under the picture's, still nothing sent.
            ap_plus || continue
            dump "$OUT/.ap.xml"; tap "$OUT/.ap.xml" textis "Files" || adb shell input tap $(( W / 4 )) $(( H - (220 * D / 420) ))
            for _ in 1 2 3 4 5 6; do sleep 4; dump "$OUT/.ap.xml" && grep -q 'package="com[^"]*documentsui' "$OUT/.ap.xml" && break; done
            grep -q 'package="com[^"]*documentsui' "$OUT/.ap.xml" || fail "attach-plus ($A): Files did not open the system file picker"
            if ! ui "$OUT/.ap.xml" text "suslik-plus-report" >/dev/null; then
              # Not among the recent files: the side list's Downloads.
              tap "$OUT/.ap.xml" text "Show roots"; sleep 3; dump "$OUT/.ap.xml"; tap "$OUT/.ap.xml" textis "Downloads"; sleep 5; dump "$OUT/.ap.xml"
            fi
            ap_snap "$A-6-file-picker"
            tap "$OUT/.ap.xml" text "suslik-plus-report" || fail "attach-plus ($A): the seeded PDF is not in the file picker"
            sleep 12; ap_kb_down; ap_snap "$A-7-two-rows"
            [ "$(ap_got "$n" "file(s)")" -eq 0 ] || fail "attach-plus ($A): a file went before Send"
            # The text, then Send: the picture, the PDF and the text are one message (one turn for the bot).
            dump "$OUT/.ap.xml"; exy=$(ui "$OUT/.ap.xml" edit 0) && adb shell input tap $exy; sleep 1
            adb shell input text "What%sis%sin%sthese%stwo?"; sleep 2
            ap_snap "$A-8-composer-with-text"; ap_kb_down
            dump "$OUT/.ap.xml"; tap "$OUT/.ap.xml" send; sleep 20; ap_kb_down
            ap_snap "$A-9-one-message-sent"
            [ "$(ap_got "$n" "file(s)")" -eq 1 ] || fail "attach-plus ($A): the server got $(ap_got "$n" "file(s)") messages with files, not one"
            [ "$(ap_got "$n" "2 file(s) and 2[0-9] chars of text in one message: .*image/.*suslik-plus-report.pdf (application/pdf)")" -eq 1 ] \
              || fail "attach-plus ($A): the picture, the PDF and the text did not arrive as one message"
            # And it is drawn as one: one bubble with the picture on top, the PDF's row and the text (MessagesController
            # suslikDemoBubbleGeometry), not a photo bubble and a file bubble.
            adb shell am start -a android.intent.action.VIEW -d "'suslik://settings/demo-bubble-where'" $PKG >/dev/null; sleep 2
            bw=$(adb logcat -d -s Suslik:I | grep "bubble: " | tail -1 | sed 's/.*bubble: //')
            echo "attach-plus $A: $bw"
            case "$bw" in *" bubbles=1 pictures=1 files=1 text=true class=TGMessageMedia") ;; *) fail "attach-plus ($A): the picture, the PDF and the text are not one bubble [$bw]" ;; esac
            # 4. The mic: a tap only says to hold it (never video mode); held, it records; let go, a voice message goes.
            n=$(ap_count)
            adb shell pm grant $PKG android.permission.RECORD_AUDIO 2>/dev/null || true
            mx=$(( W - (87 * D / 160) )); my=$(( H - (34 * D / 160) ))
            adb shell input tap $mx $my; sleep 1; ap_snap "$A-10-mic-tapped"
            adb shell input swipe $mx $my $mx $my 8000 &
            hold=$!
            sleep 4; ap_snap "$A-11-recording"
            wait $hold
            sleep 15; ap_snap "$A-12-voice-sent"
            [ "$(ap_got "$n" "audio/ogg")" -ge 1 ] || fail "attach-plus ($A): the server got no voice message"
            [ "$(adb logcat -d -s Suslik:I | grep -c 'send refused: a video message' || true)" -eq 0 ] || fail "attach-plus ($A): something tried to send a video message"
            adb logcat -d -s Suslik:I | grep -E "attach: |demo: the server got" | tail -6 | sed "s/^/$A log: /"
            adb shell input keyevent 4; sleep 2 ;;
          voice-hold)
            # Deep glass moved the mic beside the send circle: a real long press has to start a recording there.
            V="capture-${1%%x*}-$theme-voice"
            [ "${1%%x*}" = 1080 ] && [ "$theme" = light ] || continue
            adb shell pm grant $PKG android.permission.RECORD_AUDIO 2>/dev/null || true
            front_link settings/demo-reading; sleep 12
            w=${1%%x*}; d=$2; h=${1##*x}
            x=$(( w - (87 * d / 160) )); y=$(( h - (34 * d / 160) ))
            adb shell input swipe $x $y $x $y 9000 &
            hold=$!
            sleep 5; shot "$V-1-holding"
            wait $hold # only this job: a bare wait would wait for the logcat capture too
            sleep 3; shot "$V-2-released"
            adb shell input keyevent 4; sleep 2 ;;
          reply-with)
            # Swipe-to-reply together with what else the composer holds: pending comments on selected text (their tray
            # above the reply bar; the send takes both) and a picture a keyboard commits (a row in the composer; the sent
            # picture carries the reply). Same swipe as the reply check; the engine's log and the sent bubble's header are the check.
            R="capture-${1%%x*}-$theme-reply-with"
            read -r W H < <(adb shell wm size | tail -1 | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p')
            kb_down() { adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent 4; sleep 1; }; true; }
            say() { local first=1; for w in "$@"; do [ -n "$first" ] || adb shell input keyevent 62; first=""; adb shell input text "$w"; sleep 1; done; sleep 2; }
            count() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            geo() {
              local before link=settings/demo-reply-where; [ "$1" = out ] && link=settings/demo-reply-where-newest
              before=$(count "reply geometry: $1 ")
              front_link $link; sleep 4
              [ "$(count "reply geometry: $1 ")" -gt "$before" ] || return 0
              adb logcat -d -s Suslik:I | grep "reply geometry: $1 " | tail -1 | sed 's/.*reply geometry: //'
            }
            header() { local out; out=$(geo out); echo "reply-with $R $1: $out"; case "$out" in *"header none"*|"") fail "reply-with ($R): the $1 has no quote header" ;; esac; }
            front_link settings/demo-drafts-clear; sleep 2
            front_link settings/demo-surface-chat; sleep 8
            # 1. With pending comments.
            front_link settings/demo-comments-seed; sleep 4
            sends=$(count "send reply to"); coms=$(count "send comments")
            reply_swipe "$R-comments" || fail "reply-with ($R): no reply bar after the swipe"
            shot "$R-1-comments-swiped"
            dump "$OUT/.rw.xml"; tap "$OUT/.rw.xml" edit 0; sleep 1
            front_link settings/demo-reply-clear-input; sleep 1
            say about these
            shot "$R-2-comments-typed"
            dump "$OUT/.rw.xml"; tap "$OUT/.rw.xml" send; sleep 3
            dump "$OUT/.rw.xml"; grep -q 'text="about these"[^>]*class="android.widget.EditText"' "$OUT/.rw.xml" && { echo "::warning::reply-with ($R): text still in the field after send, tapping send again"; tap "$OUT/.rw.xml" send; sleep 2; }
            kb_down; sleep 8
            shot "$R-3-comments-sent"
            [ "$(count "send reply to")" -gt "$sends" ] || fail "reply-with ($R): the send with comments carried no reply"
            [ "$(count "send comments")" -gt "$coms" ] || fail "reply-with ($R): the send with a reply did not take the comments"
            header "comments' send"
            front_link settings/demo-comments-clear; sleep 2
            # 2. With a picture from the keyboard.
            front_link settings/demo-reply-clear-input; sleep 1
            sends=$(count "send reply to")
            reply_swipe "$R-picture" || fail "reply-with ($R): no reply bar after the swipe for the picture"
            shot "$R-4-picture-swiped"
            dump "$OUT/.rw.xml"; tap "$OUT/.rw.xml" edit 0; sleep 3
            front_link settings/demo-attach-keyboard; sleep 12
            kb_down; sleep 2 # the picture is a row in the composer, under the reply bar; the composer's Send takes both
            shot "$R-5-picture-row"
            dump "$OUT/.rw.xml"; tap "$OUT/.rw.xml" send; sleep 22
            kb_down
            shot "$R-6-picture-sent"
            [ "$(count "send reply to")" -gt "$sends" ] || fail "reply-with ($R): the picture carried no reply"
            header "picture"
            adb shell input keyevent 4; sleep 2
            continue ;;
          pinch)
            # Text size by two-finger pinch (owner: "increase font by two fingers pinching, with threshold"). Real
            # multi-touch through the emulator's touchscreen (sendevent: adb input has one finger). What he sees is
            # measured: the newest outgoing bubble in Code review, by the app's own geometry (demo-reply-where-newest),
            # must get taller after a pinch out and come back after a pinch in; fingers resting with a small wiggle (under
            # the threshold) change nothing.
            PN="capture-${1%%x*}-$theme-pinch"
            front_link settings/demo-chat; sleep 6
            pgeo() {
              local before; before=$(adb logcat -d -s Suslik:I | grep -c "reply geometry: out " || true)
              front_link settings/demo-reply-where-newest; sleep 3
              [ "$(adb logcat -d -s Suslik:I | grep -c "reply geometry: out " || true)" -gt "$before" ] || return 0
              adb logcat -d -s Suslik:I | grep "reply geometry: out " | tail -1 | sed 's/.*reply geometry: out //' | awk '{ print $1, $5 - $3 }'
            }
            # The touchscreen: the device with multi-touch positions, and their range (screen = 0..max).
            # The emulator lists several (one per possible display); the main display's is virtio_input_multi_touch_1.
            TS=$(adb shell getevent -pl 2>/dev/null | tr -d '\r' | awk '/^add device/ { d = $4 } /name:/ && /"virtio_input_multi_touch_1"/ { print d; exit }')
            [ -n "$TS" ] || TS=$(adb shell getevent -pl 2>/dev/null | tr -d '\r' | awk '/^add device/ { d = $4 } /ABS_MT_POSITION_X/ { print d; exit }')
            echo "pinch: touchscreen $TS"; adb shell getevent -pl "$TS" | tr -d "\r" | head -30
            TMX=$(adb shell getevent -pl "$TS" 2>/dev/null | tr -d '\r' | awk '/ABS_MT_POSITION_X/ { for (i = 1; i <= NF; i++) if ($i == "max") { gsub(",", "", $(i+1)); print $(i+1) } }')
            TMY=$(adb shell getevent -pl "$TS" 2>/dev/null | tr -d '\r' | awk '/ABS_MT_POSITION_Y/ { for (i = 1; i <= NF; i++) if ($i == "max") { gsub(",", "", $(i+1)); print $(i+1) } }')
            read -r SW SH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            # Pressure and contact size on every report: with a pressure axis, a contact without one is a hover, not a touch.
            # pinch <from half-gap px> <to half-gap px> <steps>: two fingers on a vertical line through the list's middle.
            pinch() {
              local cx=$((SW / 2)) cy=$((SH * 55 / 100)) f=/data/local/tmp/pinch.sh k g y1 y2
              {
                echo "S() { sendevent $TS \$1 \$2 \$3; }"
                for k in $(seq 0 "$3"); do
                  g=$(( $1 + ($2 - $1) * k / $3 )); y1=$(( (cy - g) * TMY / SH )); y2=$(( (cy + g) * TMY / SH ))
                  echo "S 3 47 0"; [ "$k" = 0 ] && echo "S 3 57 701"; echo "S 3 53 $(( cx * TMX / SW ))"; echo "S 3 54 $y1"; echo "S 3 58 50"; echo "S 3 48 6"
                  echo "S 3 47 1"; [ "$k" = 0 ] && echo "S 3 57 702"; echo "S 3 53 $(( cx * TMX / SW ))"; echo "S 3 54 $y2"; echo "S 3 58 50"; echo "S 3 48 6"
                  [ "$k" = 0 ] && echo "S 1 330 1"; echo "S 0 0 0"
                done
                echo "S 3 47 0"; echo "S 3 57 -1"; echo "S 3 47 1"; echo "S 3 57 -1"; echo "S 1 330 0"; echo "S 0 0 0"
              } > "$OUT/.pinch.sh"
              adb push "$OUT/.pinch.sh" $f >/dev/null
              # The input device is root's (google_apis has su); a denied write must fail the check, not pass a no-op.
              local o; o=$(adb shell su 0 sh $f 2>&1 | head -3); [ -n "$o" ] && echo "pinch: sendevent said: $o"
              echo "$o" | grep -qi "denied\|not found\|invalid" && fail "pinch ($PN): could not send touches"; sleep 3
              adb logcat -d -s Suslik:I | grep "pinch " | tail -4
            }
            if [ -z "$TS" ] || [ -z "$TMX" ] || [ -z "$TMY" ]; then fail "pinch ($PN): no multi-touch screen on the emulator"
            else
              read -r id0 h0 <<< "$(pgeo)"; shot "$PN-1-before"
              if [ -z "${h0:-}" ]; then fail "pinch ($PN): no outgoing bubble on screen"
              else
                pinch $((SH / 10)) $((SH / 10 + SH / 200)) 2; read -r id1 h1 <<< "$(pgeo)"
                [ "$id1" = "$id0" ] && [ "$h1" = "$h0" ] && echo "pinch: resting fingers kept the size ($h0 px)" || fail "pinch ($PN): a wiggle under the threshold changed the bubble ($id0 $h0 -> $id1 $h1)"
                pinch $((SH / 12)) $((SH / 4)) 14; read -r id2 h2 <<< "$(pgeo)"; shot "$PN-2-bigger"
                [ "$id2" = "$id0" ] && [ "${h2:-0}" -gt "$h0" ] && echo "pinch: out made the bubble taller ($h0 -> $h2 px)" || fail "pinch ($PN): a pinch out did not make the bubble taller ($id0 $h0 -> $id2 $h2)"
                pinch $((SH / 4)) $((SH / 12)) 14; read -r id3 h3 <<< "$(pgeo)"; shot "$PN-3-back"
                [ "$id3" = "$id0" ] && [ "$h3" = "$h0" ] && echo "pinch: in brought it back ($h3 px)" || fail "pinch ($PN): a pinch in did not bring the size back ($id0 $h0 -> $id3 $h3)"
                adb logcat -d -s Suslik:I | grep "pinch font" | tail -6
              fi
            fi
            ;;
          late-file)
            # A bot file that lands after its text (owner: "I see no file on the interface to download"):
            # the gateway first shows the streamed reply, then the transcript row adds the PDF to the same message.
            # The bubble must become the file (TGMessageFile with MessageDocument), not stay text.
            LF="capture-${1%%x*}-$theme-late-file"
            front_link settings/demo-late-file; sleep 14
            b=$(adb logcat -d -s Suslik:I | grep "late file bubble: " | tail -1 | sed 's/.*late file bubble: //')
            shot "$LF"
            case "$b" in "TGMessageFile MessageDocument") echo "late-file: the reply became its file ($b)" ;; *) fail "late-file ($LF): the reply did not show its file (got: ${b:-nothing})" ;; esac
            ;;
          reply)
            # Replies (owner: "reply to message is not working"): swipe a bot message in "Trip to Varmond" (a real adb
            # swipe at the bubble the app reports, demo-reply-where), type, send; the sent bubble must have the quote
            # header, tapping it jumps to the original, and it is still there after a client restart. Then the menu's
            # Reply and a quoted part (Quote on selected text) open the same reply bar. Bubbles are drawn on a canvas:
            # the screenshots and the engine's log are the check.
            R="capture-${1%%x*}-$theme-reply"
            kb_down() { adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent 4; sleep 1; }; true; }
            say() { local first=1; for w in "$@"; do [ -n "$first" ] || adb shell input keyevent 62; first=""; adb shell input text "$w"; sleep 1; done; sleep 2; }
            # Only a line logged by this request counts (a screen without the chat logs nothing).
            geo() {
              local before link=settings/demo-reply-where; [ "$1" = out ] && link=settings/demo-reply-where-newest
              before=$(adb logcat -d -s Suslik:I | grep -c "reply geometry: $1 " || true)
              front_link $link; sleep 4
              [ "$(adb logcat -d -s Suslik:I | grep -c "reply geometry: $1 " || true)" -gt "$before" ] || return 0
              adb logcat -d -s Suslik:I | grep "reply geometry: $1 " | tail -1 | sed 's/.*reply geometry: //'
            }
            # The send button where it is with the keyboard down (it moves when the keyboard comes or goes).
            # With the keyboard up, as typed (a tap after the keyboard went down sometimes arrived as a long-press).
            # A tap on send while the keyboard still composes the last word sometimes sends nothing (the text stays in the
            # field): one more tap then, as a warning.
            field() { dump "$OUT/.rep.xml"; grep -o 'text="[^"]*"[^>]*class="android.widget.EditText"' "$OUT/.rep.xml" | head -1 | sed 's/^text="\([^"]*\)".*/\1/'; }
            send_now() {
              dump "$OUT/.rep.xml"; tap "$OUT/.rep.xml" send || return 1; sleep 3
              local left; left=$(field)
              case "$left" in ""|Message) ;; *) echo "::warning::reply ($R): '$left' still in the field after send, tapping send again"; dump "$OUT/.rep.xml"; tap "$OUT/.rep.xml" send; sleep 2 ;; esac
              kb_down
            }
            # The chat on screen (after a client restart the first link can land before the chats are back).
            # (UI dumps of a busy screen come back empty: only a dump showing Settings counts as "not there".)
            open_chat() { for _ in 1 2 3; do front_link settings/demo-surface-chat; sleep 8; dump "$OUT/.rep.xml"; grep -q 'text="Settings"' "$OUT/.rep.xml" || return 0; done; return 1; }
            front_link settings/demo-drafts-clear; sleep 2
            open_chat || fail "reply ($R): the chat did not open"
            front_link settings/demo-comments-clear; sleep 2 # comments left pending would make the send a comments send
            sends=$(adb logcat -d -s Suslik:I | grep -c "send reply to" || true)
            reply_swipe "$R" || fail "reply ($R): no reply bar after the swipe"
            shot "$R-1-swiped"
            dump "$OUT/.rep.xml"; tap "$OUT/.rep.xml" edit 0; sleep 1
            front_link settings/demo-reply-clear-input; sleep 1
            say what did you mean here
            shot "$R-2-typed"
            send_now || fail "reply ($R): no send button"
            sleep 8
            shot "$R-3-sent"
            [ "$(adb logcat -d -s Suslik:I | grep -c "send reply to" || true)" -gt "$sends" ] || fail "reply ($R): the send carried no reply (swipe did not open the reply bar?)"
            out=$(geo out); echo "reply $R: $out"
            case "$out" in *"header none"*|"") fail "reply ($R): the sent bubble has no quote header" ;; esac
            read -r hx hy < <(echo "$out" | sed -n 's/.* header \([0-9]*\) \([0-9]*\)$/\1 \2/p')
            if [ -n "${hy:-}" ]; then adb shell input tap "$hx" "$hy"; sleep 1.2; cap "$OUT/$R-4-jumped.png"; echo "shot $R-4-jumped"; sleep 3; fi
            # A new TDLib client in the same process (Telegram X does this after a pause): the reply comes back from
            # the server's copy (the demo server keeps its messages, like the gateway).
            front_link settings/demo-photo-restart; sleep 12
            open_chat || fail "reply ($R): the chat did not open after the restart"
            shot "$R-5-after-restart"
            out=$(geo out); echo "reply $R after restart: $out"
            case "$out" in *"header none"*|"") fail "reply ($R): no quote header after a restart" ;; esac
            front_link settings/demo-surface-reply-menu; sleep 4; kb_down
            shot "$R-6-menu-reply-bar"
            front_link settings/demo-surface-reply-quote; sleep 4
            front_link settings/demo-reply-clear-input; sleep 1
            say and this part
            shot "$R-7-quote-typed"
            q=$(adb logcat -d -s Suslik:I | grep -c "send reply to .*(quote [1-9]" || true)
            send_now || fail "reply ($R): no send button for the quote"
            sleep 8
            out=$(geo out); echo "reply $R quote: $out"
            shot "$R-8-quote-sent"
            [ "$(adb logcat -d -s Suslik:I | grep -c "send reply to .*(quote [1-9]" || true)" -gt "$q" ] || fail "reply ($R): the quote send carried no quote"
            adb logcat -d -s Suslik:I | grep "send reply to" | tail -2 | sed "s/^/$R: /"
            adb shell input keyevent 4; sleep 2
            front_link settings/demo-drafts-clear; sleep 1
            continue ;;
          cache)
            # People and Meetings open from what the phone saved (owner: "not loading + we need cache for
            # meetings and people"): filled once with real taps, then the app restarted with every read slow (8 s) and
            # then with no network. The rows are on screen at once from disk, "Updating…" after a second, "Offline ·
            # updated …" when the read failed offline, the saved rows staying; never an empty screen with a spinner.
            C="capture-${1%%x*}-$theme-cache"
            cl() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            front_link settings/demo-net-normal; sleep 1
            front_link people; sleep 4
            dump "$OUT/.ca.xml"; tap "$OUT/.ca.xml" text "Blake Ito · " || fail "cache ($C): no Blake Ito row to open"
            sleep 4; adb shell input keyevent 4; sleep 1
            front_link meetings; sleep 4
            dump "$OUT/.ca.xml"; tap "$OUT/.ca.xml" text "Meeting 1" || fail "cache ($C): no Meeting 1 row to open"
            sleep 5; adb shell input keyevent 4; sleep 1
            for net in slow offline; do
              n0=$(cl "demo network: $net")
              for _ in 1 2 3; do # the link can land while the app is still busy starting: until the app says it took
                front_link "settings/demo-net-$net"; sleep 2
                [ "$(cl "demo network: $net")" -gt "$n0" ] && break
              done
              [ "$(cl "demo network: $net")" -gt "$n0" ] || fail "cache ($C): the demo network did not turn $net"
              adb shell am force-stop $PKG; sleep 2; adb logcat -c
              front_link people
              if [ $net = slow ]; then # the shot while the 8 s read is still out: the app says when the capsule shows
                for _ in $(seq 20); do [ "$(cl 'sync people: updating shown')" -ge 1 ] && break; sleep 0.5; done
                [ "$(cl 'sync people: updating shown')" -ge 1 ] && echo "cache slow: Updating… shown over the saved People" || fail "cache ($C slow): no Updating… while the read takes 8 s"
              else sleep 3; fi
              dump "$OUT/.ca.xml"; shot "$C-$net-1-people"
              grep -q 'content-desc="Blake Ito · ' "$OUT/.ca.xml" && echo "cache $net: People drawn from the phone" || fail "cache ($C $net): People empty while reading"
              [ "$(cl 'people: from cache')" -ge 1 ] || fail "cache ($C $net): People did not read its cache"
              if [ $net = slow ]; then
                grep -q 'content-desc="sync · Updating…"' "$OUT/.ca.xml" || echo "::warning::cache slow: the capsule was gone by the dump"
                for _ in $(seq 24); do [ "$(cl 'sync people: fresh')" -ge 1 ] && break; sleep 0.5; done
                [ "$(cl 'sync people: fresh')" -ge 1 ] && echo "cache slow: People refreshed in place" || fail "cache ($C slow): People never refreshed"
                dump "$OUT/.ca.xml"; shot "$C-$net-1b-people-fresh"
                grep -q 'content-desc="sync · ' "$OUT/.ca.xml" && fail "cache ($C slow): the status stayed after the fresh list came"
              else
                grep -q 'content-desc="sync · Offline · updated ' "$OUT/.ca.xml" && echo "cache offline: Offline · updated … over the saved rows" \
                  || fail "cache ($C offline): no Offline · updated … over the saved People"
              fi
              tap "$OUT/.ca.xml" text "Blake Ito · " || fail "cache ($C $net): could not tap Blake Ito"
              sleep 3; dump "$OUT/.ca.xml"; shot "$C-$net-2-person"
              grep -q 'Meeting 1' "$OUT/.ca.xml" && echo "cache $net: Blake's page drawn from the phone" || fail "cache ($C $net): Blake's meetings missing"
              adb shell input keyevent 4; sleep 1
              front_link meetings; sleep 3
              dump "$OUT/.ca.xml"; shot "$C-$net-3-meetings"
              grep -q 'Meeting 1' "$OUT/.ca.xml" && echo "cache $net: Meetings drawn from the phone" || fail "cache ($C $net): Meetings empty while reading"
              tap "$OUT/.ca.xml" text "Meeting 1" || fail "cache ($C $net): could not tap the recording"
              sleep 3; dump "$OUT/.ca.xml"; shot "$C-$net-4-recording"
              grep -q 'text="Key points"' "$OUT/.ca.xml" && echo "cache $net: the summary drawn from the phone" || fail "cache ($C $net): the recording's summary missing"
              [ "$(cl 'recording: from cache')" -ge 1 ] || fail "cache ($C $net): the recording did not read its cache"
              adb shell input keyevent 4; sleep 1
            done
            front_link settings/demo-net-normal; sleep 1 ;;
          speaker-match)
            # Who is Speaker N, from the transcript (owner: 24 "Name this voice" rows while the transcript
            # names them): the People tab says "Speaker 3 · Likely Lydia Haven · 88% sure", one "You" (a split owner voice
            # merged), Lydia no longer under "Also invited"; a real tap opens the naming sheet with Lydia Haven first.
            S="capture-${1%%x*}-$theme-speaker-match"
            front_link "meeting/demo-meeting-1?tab=people"; sleep 6
            dump "$OUT/.sm.xml"; shot "$S-1-people"
            yous=$(grep -o 'content-desc="You · [^"]*"' "$OUT/.sm.xml" | wc -l)
            [ "$yous" = 1 ] && echo "speaker-match: one You row" || fail "speaker-match ($S): $yous You rows"
            grep -q 'content-desc="Speaker 3 · Likely Lydia Haven · [^"]*88% sure' "$OUT/.sm.xml" && echo "speaker-match: Speaker 3 · Likely Lydia Haven · 88% sure" \
              || fail "speaker-match ($S): no 'Speaker 3 · Likely Lydia Haven' row"
            grep -o 'content-desc="[^"]*"' "$OUT/.sm.xml" | grep -q "Lydia Haven · From the calendar" && fail "speaker-match ($S): Lydia still listed as not heard"
            tap "$OUT/.sm.xml" text "Likely Lydia Haven" || fail "speaker-match ($S): could not tap the row"
            sleep 4; dump "$OUT/.sm2.xml"; shot "$S-2-sheet"
            first=$(grep -o 'content-desc="suggestion · [^·"]*' "$OUT/.sm2.xml" | head -1 | sed 's/.*suggestion · //; s/ *$//')
            [ "$first" = "Lydia Haven" ] && echo "speaker-match: the sheet suggests Lydia Haven first" || fail "speaker-match ($S): first suggestion '$first'"
            # Confirming names the voice linked to the matched person (the registry person of a Telegram contact).
            n0=$(adb logcat -d -s Suslik:I | grep -c "demo naming" || true)
            tap "$OUT/.sm2.xml" text "suggestion · Lydia Haven" || fail "speaker-match ($S): could not tap Lydia Haven"
            sleep 4; shot "$S-3-confirmed"
            sent=$(adb logcat -d -s Suslik:I | grep "demo naming" | tail -n +$((n0 + 1)) | tail -1)
            case "$sent" in *'"name":"Lydia Haven"'*'"person_id":"demo-lydia"'*|*'"person_id":"demo-lydia"'*'"name":"Lydia Haven"'*) echo "speaker-match: confirming named Lydia Haven linked to demo-lydia" ;;
              *) fail "speaker-match ($S): confirming sent '${sent#*demo naming }'" ;; esac
            adb shell input keyevent 4; sleep 1 ;;
          picker)
            # Naming a voice end to end: the transcript, the sheet a speaker tap opens (the naming link does the same
            # tap), "Someone else…" → the person picker, search, pick.
            P="capture-${1%%x*}-$theme-picker"
            front_link "meeting/demo-meeting-1?tab=naming"; sleep 5
            shot "$P-0-sheet"
            dump "$OUT/.pick.xml"; tap "$OUT/.pick.xml" text "Someone else" || fail "picker: no Someone else… row"
            sleep 3; shot "$P-1-open"
            adb shell input text "bla"; sleep 3
            shot "$P-2-search"
            dump "$OUT/.pick.xml"; tap "$OUT/.pick.xml" text "Blake Ito" || fail "picker: Blake Ito not found by \"bla\""
            sleep 1; shot "$P-3-picked"
            dump "$OUT/.pick.xml"; ui "$OUT/.pick.xml" edit 0 >/dev/null && fail "picker: still open after picking"
            ;;
          thinking)
            # Thinking steps (ui/SusThinking*), demo turn in "Code review": mid-steps collapsed, expanded, the live element
            # turning into the "Thought for" pill (animations slowed 8x, frames grabbed as fast as screencap goes), the
            # final pill above the reply, the steps sheet; frame stats of the live turn. Straight screencaps: a UI dump
            # waits for an idle screen, and the shimmer never is.
            T="capture-${1%%x*}-$theme-thinking"
            snap() { adb exec-out screencap -p > "$OUT/$1.png"; echo "shot $1"; }
            field_text() { dump "$OUT/.att.xml"; echo "attach: field after $1: $(grep -o 'text="[^"]*"[^>]*class="[^"]*EditText"' "$OUT/.att.xml" | head -1 | cut -c1-60)"; }
            front_link settings/demo-thinking-at-6000; sleep 12; snap "$T-1-collapsed"; adb shell input keyevent 4; sleep 2; snap "$T-1-chats"
            front_link settings/demo-thinking-expanded-at-7600; sleep 12; snap "$T-2-expanded"; adb shell input keyevent 4; sleep 1
            adb shell dumpsys gfxinfo "${PKG:-me.jagajaga.suslik}" reset >/dev/null
            adb shell settings put global animator_duration_scale 8
            front_link settings/demo-thinking; sleep 12
            for f in 1 2 3 4 5 6 7 8; do snap "$T-3-leaving-$f"; done
            adb shell settings put global animator_duration_scale 1
            sleep 6; snap "$T-4-final"
            adb shell dumpsys gfxinfo "${PKG:-me.jagajaga.suslik}" > "$OUT/$T-gfxinfo.txt"
            grep -E "Total frames rendered|Janky frames|50th percentile|90th percentile|95th percentile|99th percentile" "$OUT/$T-gfxinfo.txt" | sed "s/^/frames $T: /"
            adb shell input keyevent 4; sleep 1
            front_link settings/demo-thinking-sheet-at-13000; sleep 7; shot "$T-5-sheet"
            adb shell input keyevent 4; sleep 1
            ;;
          background)
            # Background work (ui/SusBackgroundCards): in "Chat A" the owner's ask, the bot's "started it",
            # a done and a failed task's lines and the running task's card (clock, shimmering step, model line); the chat
            # list's "working in background…" and the header's "working · 6 min"; the card opened (steps, Stop); the done
            # task's sheet. Straight screencaps: the shimmer never idles.
            T="capture-${1%%x*}-$theme-background"
            snap() { cap "$OUT/$1.png"; echo "shot $1"; }
            front_link settings/demo-background; sleep 10; snap "$T-1-chat"; adb shell input keyevent 4; sleep 2; snap "$T-2-chats"
            front_link settings/demo-background-expanded; sleep 10; snap "$T-3-expanded"; adb shell input keyevent 4; sleep 1
            front_link settings/demo-background-sheet; sleep 9; snap "$T-4-sheet"; adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 1
            ;;
          settings/demo-attach|settings/demo-attach-files|settings/demo-attach-limits)
            # Attaching (ui/SusPaste, sus AlbumPlan), split in three as the build server's emulator is slow. Bubbles are drawn on
            # a canvas: the screenshots are the check, plus the engine's log of sends. Frames with snap: no UI dump, much quicker.
            #   demo-attach: a real long-press + the system's Paste of a screenshot (a row in the composer), text, Send (one
            #   message); a text paste; a keyboard's picture into the composer, sent with text.
            #   demo-attach-files: the real system picker with 3 pictures and a PDF, the composer's rows, Send, the bot naming all four, a restart.
            #   demo-attach-limits: a file over the size limit, then 22 files (20 go, 2 failed with the error).
            P="capture-${1%%x*}-$theme-attach"
            snap() { cap "$OUT/$1.png"; echo "shot $1"; }
            field_text() { dump "$OUT/.att.xml"; echo "attach: field after $1: $(grep -o 'text="[^"]*"[^>]*class="[^"]*EditText"' "$OUT/.att.xml" | head -1 | cut -c1-60)"; }
            kb_down() { adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent 4; sleep 2; }; true; }
            say() { local first=1; for w in "$@"; do [ -n "$first" ] || adb shell input keyevent 62; first=""; adb shell input text "$w"; sleep 2; done; sleep 3; }
            read -r W H < <(adb shell wm size | tail -1 | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p')
            # The floating Paste chip is another window, not in the app's UI dump: tap it where it opens (just above the
            # field's start), else the keyboard's Paste key; both end in the field's own paste. $3: text that shows it worked.
            system_paste() {
              # The keyboard rising moves the field and the chip: where the field is now. A tap that missed the chip opens a
              # bubble's menu: close it, or it takes the key below and the frame shows the menu.
              local fy=$2 at; dump "$OUT/.att.xml"; if at=$(ui "$OUT/.att.xml" edit 0); then fy=${at##* }; fi
              adb shell input tap $(( W * 13 / 100 )) $(( fy - H * 35 / 1000 )); sleep 8; dump "$OUT/.att.xml"
              if ui "$OUT/.att.xml" text "$3" >/dev/null; then echo "attach: pasted with the system's menu"; return 0; fi
              if ! ui "$OUT/.att.xml" edit 0 >/dev/null; then echo "attach: the tap missed the chip"; adb shell input keyevent 4; sleep 3; fi
              adb shell input keyevent 279; sleep 8; dump "$OUT/.att.xml"
              if ui "$OUT/.att.xml" text "$3" >/dev/null; then echo "attach: pasted with the Paste key"; return 0; fi
              return 1
            }
            # Rows reached the composer (ui/SusPaste logs "attach: N into the composer"); $1: the count before.
            rows_in() { [ "$(adb logcat -d -s Suslik:I | grep -c 'attach: [0-9]* into the composer' || true)" -gt "$1" ]; }
            rows_seen() { adb logcat -d -s Suslik:I | grep -c 'attach: [0-9]* into the composer' || true; }
            composer_send() { dump "$OUT/.att.xml"; tap "$OUT/.att.xml" send; }
            sleep 15
            dump "$OUT/.att.xml"
            case "$page" in
              settings/demo-attach)
                r0=$(rows_seen)
                if xy=$(ui "$OUT/.att.xml" edit 0); then
                  read -r ex ey <<<"$xy"
                  adb shell input swipe "$ex" "$ey" "$ex" "$ey" 1200; sleep 3
                  # The Paste chip where it opens (just above the field's start), else the keyboard's Paste key.
                  adb shell input tap $(( W * 13 / 100 )) $(( ey - H * 35 / 1000 )); sleep 8
                  rows_in "$r0" || { adb shell input keyevent 279; sleep 8; }
                  rows_in "$r0" || { echo "attach: the system's Paste put nothing into the composer"; adb shell input keyevent 4; front_link settings/demo-attach-paste; sleep 8; }
                else
                  fail "attach ($P): no message field"
                  front_link settings/demo-attach-paste; sleep 8
                fi
                rows_in "$r0" || fail "attach ($P): the pasted picture is not in the composer"
                kb_down; snap "$P-2-paste-row"
                dump "$OUT/.att.xml"
                if tap "$OUT/.att.xml" edit 0; then sleep 2; say what is this; kb_down; fi
                snap "$P-3-paste-with-text"
                composer_send; sleep 22; kb_down; snap "$P-5-paste-sent"
                front_link settings/demo-attach-text; sleep 3
                dump "$OUT/.att.xml"
                if xy=$(ui "$OUT/.att.xml" edit 0); then
                  read -r ex ey <<<"$xy"
                  adb shell input swipe "$ex" "$ey" "$ex" "$ey" 1200; sleep 3
                  system_paste "$ex" "$ey" "plain text from" || fail "attach ($P): the text paste did not reach the field"
                  snap "$P-6-text-paste"
                  adb shell input keycombination 113 29 2>/dev/null; adb shell input keyevent 67; sleep 2
                  field_text "clearing the text"
                fi
                # A keyboard commits into the focused field, with the keyboard up: a row, then text, then Send.
                r0=$(rows_seen)
                dump "$OUT/.att.xml"; tap "$OUT/.att.xml" edit 0; sleep 3
                front_link settings/demo-attach-keyboard; sleep 12
                rows_in "$r0" || fail "attach ($P): the keyboard's picture is not in the composer"
                dump "$OUT/.att.xml"; if tap "$OUT/.att.xml" edit 0; then sleep 2; say and this; fi
                kb_down; snap "$P-7-keyboard-row"
                composer_send; sleep 22; kb_down; snap "$P-8-keyboard-sent"
                field_text "the keyboard's send"
                ;;
              settings/demo-attach-files)
                front_link settings/demo-attach-picker; sleep 20
                # The system's picker took 27 s to appear on the build server's emulator.
                for _ in 1 2 3 4 5 6 7 8; do dump "$OUT/.att.xml"; ui "$OUT/.att.xml" text "suslik-pick-1.jpg" >/dev/null && break; sleep 10; done
                cp "$OUT/.att.xml" "$OUT/$P-9-picker.xml"
                if xy=$(ui "$OUT/.att.xml" text "suslik-pick-1.jpg"); then
                  read -r ex ey <<<"$xy"
                  adb shell input swipe "$ex" "$ey" "$ex" "$ey" 1200; sleep 3
                  for f in suslik-pick-2.png suslik-pick-3.webp .pdf; do
                    dump "$OUT/.att.xml"; tap "$OUT/.att.xml" text "$f" ; sleep 2
                  done
                  snap "$P-10-picker-selected"
                  dump "$OUT/.att.xml"; xy=$(ui "$OUT/.att.xml" textis "Select") && adb shell input tap $xy || fail "attach ($P): no Select in the picker"
                else
                  fail "attach ($P): the picked files are not in the system picker"; adb shell input keyevent 4
                fi
                sleep 25; kb_down; snap "$P-11-composer-rows"
                dump "$OUT/.att.xml"; if tap "$OUT/.att.xml" edit 0; then sleep 2; say four files; fi
                dump "$OUT/.att.xml"; tap "$OUT/.att.xml" send; sleep 3; kb_down; snap "$P-12-files-sending"; sleep 28; snap "$P-13-files-sent"
                front_link settings/demo-photo-restart; sleep 25
                front_link settings/demo-chat; sleep 40; snap "$P-16-restarted"
                ;;
              settings/demo-attach-limits)
                front_link settings/demo-attach-big; sleep 12; dump "$OUT/.att.xml"; kb_down; snap "$P-14a-big-rows"; tap "$OUT/.att.xml" send; sleep 8; snap "$P-14-toolarge-toast"; sleep 12; kb_down; snap "$P-15-toolarge"
                front_link settings/demo-attach-nolimit; sleep 2
                front_link settings/demo-attach-many; sleep 25; kb_down; snap "$P-15a-many-rows"; dump "$OUT/.att.xml"; tap "$OUT/.att.xml" send; sleep 8; snap "$P-15b-many-toast"
                # A tap on the failed group, right above the field until the bot answers: its error and Resend.
                adb shell input tap $(( W * 70 / 100 )) $(( H * 82 / 100 )); sleep 3; snap "$P-15d-many-error"
                dump "$OUT/.att.xml"; if xy=$(ui "$OUT/.att.xml" textis "Resend"); then adb shell input tap $xy; else echo "attach: Resend is drawn in the menu, not in the UI dump: menu closed"; adb shell input keyevent 4; fi
                sleep 35; kb_down; snap "$P-15c-many"
                ;;
            esac
            adb shell input keyevent 4; sleep 2
            adb logcat -d -s Suslik:I | grep -E "demo attach|media send" | tail -12 | sed "s/^/$P log: /"
            ;;
          settings/demo-photo|settings/demo-photo-share)
            # A sent photo (owner's report, 0.29.1.46714): uploading with progress, sent, the bot's photo, after a client
            # restart in the same process, and after the phone lost its copies (must be downloaded again). Bubbles are
            # drawn on a canvas: the screenshots are the check (the demo photo is orange/purple/teal bands, the bot's
            # green/yellow/teal), plus the engine's file log.
            P="capture-${1%%x*}-$theme-${page##*/}"
            snap() { cap "$OUT/$1.png"; echo "shot $1"; }
            field_text() { dump "$OUT/.att.xml"; echo "attach: field after $1: $(grep -o 'text="[^"]*"[^>]*class="[^"]*EditText"' "$OUT/.att.xml" | head -1 | cut -c1-60)"; }
            [ "$page" = settings/demo-photo-share ] && sleep 3.5
            sleep 3; snap "$P-1-uploading-a"; sleep 1.5; snap "$P-1-uploading-b"
            sleep 10; shot "$P-2-sent"
            front_link settings/demo-photo-bot; sleep 6; shot "$P-3-bot"
            front_link settings/demo-photo-restart; sleep 10
            front_link settings/demo-chat; sleep 8; shot "$P-4-restarted"
            adb shell input keyevent 4; sleep 1
            front_link settings/demo-photo-gone; sleep 2
            front_link settings/demo-photo-restart; sleep 10
            front_link settings/demo-chat; sleep 12; shot "$P-5-downloaded"
            adb logcat -d -s Suslik:I | grep -E "demo photo|demo bot photo|file [0-9]+: download|media send|download [0-9]+ failed|sent copy|generat" | tail -40 | sed "s/^/$P: /"
            ;;
          *naming-mid|*naming-mid-people|*naming-failed|*demo-naming-voices|*demo-naming-person)
            # A naming in progress (SusNaming) frozen mid-way, or failed: the spinner never lets the UI go idle, so a
            # straight screencap; what the bar says is in the log ("naming bar <id> <status>").
            sleep 4; cap "$OUT/capture-${1%%x*}-$theme-$name.png"; echo "shot capture-${1%%x*}-$theme-$name"
            adb logcat -d -s Suslik:I | grep -E "naming: |naming bar " | tail -3 | sed "s/^/$name: /"
            case "$name" in *failed) adb logcat -d -s Suslik:I | grep -q "naming: .* failed · Couldn't name" \
              || fail "naming ($name): no failure reported" ;; esac
            front_link settings/demo-naming-reset; sleep 1
            ;;
          naming-flow)
            # Naming a speaker end to end with real taps (owner: "When I select a person for the voice, I
            # don't see the progress"): the transcript scrolled up from the end, the naming sheet over it, a suggestion
            # tapped; the row and the bar under the player show the person and the steps at once, the transcript keeps
            # its line when the names change, then "Named in 3 meetings" with Review (the sheet) and Undo.
            NF="capture-${1%%x*}-$theme-naming-flow"
            read -r W H < <(adb shell wm size | tail -1 | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p')
            front_link settings/demo-naming-reset; sleep 1
            front_link "meeting/demo-meeting-1?tab=transcript"; sleep 6
            for _ in 1 2; do adb shell input swipe $((W / 2)) $((H * 40 / 100)) $((W / 2)) $((H * 75 / 100)) 400; sleep 1; done
            sleep 2; cap "$OUT/$NF-0-scrolled.png"
            front_link "meeting/demo-meeting-1?tab=naming"; sleep 4
            dump "$OUT/.nf.xml"; cap "$OUT/$NF-1-sheet.png"
            n0=$(adb logcat -d -s Suslik:I | grep -c "transcript: after the rebuild" || true)
            # The suggestions arrive with the voice: look again if they were not there yet.
            for _ in 1 2 3; do ui "$OUT/.nf.xml" text "suggestion · Conrad Doyle" >/dev/null 2>&1 && break; sleep 3; dump "$OUT/.nf.xml"; done
            tap "$OUT/.nf.xml" text "suggestion · Conrad Doyle" || fail "naming-flow ($NF): no Conrad Doyle suggestion"
            # The progress sheet opens after the pick as it always did; closed, the row and the bar carry the steps.
            sleep 3; cap "$OUT/$NF-2-sheet-progress.png"
            adb shell input keyevent 4; sleep 1.5; cap "$OUT/$NF-3-running.png"
            adb logcat -d -s Suslik:I | grep -E "naming: start|naming bar .* running" | tail -2 | sed "s/^/naming-flow: /"
            adb logcat -d -s Suslik:I | grep -q "naming: start .* \"Conrad Doyle\" (was \"Speaker 3\")" || fail "naming-flow ($NF): the pick did not start a naming"
            for _ in $(seq 20); do adb logcat -d -s Suslik:I | grep -q "naming: vt-demo-[0-9]* done" && break; sleep 1; done
            sleep 3; shot "$NF-4-done"
            grep -q 'content-desc="naming · Named in 3 meetings' "$OUT/$NF-4-done.xml" \
              && echo "naming-flow: the bar says Named in 3 meetings" || fail "naming-flow ($NF): no done bar"
            grep -q 'content-desc="[^"]*Conrad Doyle[^"]*similar voices' "$OUT/$NF-4-done.xml" \
              && echo "naming-flow: the bar says what else changed" || fail "naming-flow ($NF): the bar does not say what else changed"
            # What must not move: the line the reader sees at the bottom stays at the same height on the screen.
            rb=$(adb logcat -d -s Suslik:I | grep "transcript: after the rebuild" | tail -n +$((n0 + 1)) | head -1 | sed 's/.*after the rebuild, //')
            echo "naming-flow: transcript after the rebuild: $rb"
            case "$rb" in "") fail "naming-flow ($NF): the transcript was not rebuilt with the new name" ;;
              *) a=$(echo "$rb" | sed -n 's/.* at y=\(-*[0-9]*\) (was.*/\1/p'); b=$(echo "$rb" | sed -n 's/.*(was y=\(-*[0-9]*\)).*/\1/p')
                 if [ -n "$a" ] && [ "$a" -ge 0 ] && [ "$b" -ge 0 ] && [ $(( a > b ? a - b : b - a )) -le 3 ]; then echo "naming-flow: the transcript kept its place ($rb)"
                 else fail "naming-flow ($NF): the transcript moved ($rb)"; fi ;; esac
            where=$(adb logcat -d -s Suslik:I | grep "naming bar vt-demo-[0-9]* done: " | tail -1)
            xy=$(echo "$where" | grep -o 'review=[0-9]*,[0-9]*' | head -1 | cut -d= -f2 | tr , ' ')
            if [ -n "$xy" ]; then adb shell input tap $xy; sleep 3; cap "$OUT/$NF-5-review.png"; adb shell input keyevent 4; sleep 2
            else fail "naming-flow ($NF): no Review on the done bar"; fi
            where=$(adb logcat -d -s Suslik:I | grep "naming bar vt-demo-[0-9]* done: " | tail -1)
            xy=$(echo "$where" | grep -o 'undo=[0-9]*,[0-9]*' | head -1 | cut -d= -f2 | tr , ' ')
            if [ -n "$xy" ]; then
              adb shell input tap $xy; sleep 1.5; cap "$OUT/$NF-6-undoing.png"
              for _ in $(seq 20); do adb logcat -d -s Suslik:I | grep -q "naming: vt-demo-[0-9]* done · Undone" && break; sleep 1; done
              sleep 3; shot "$NF-7-undone"
              adb logcat -d -s Suslik:I | grep -q "naming: vt-demo-[0-9]* done · Undone" && echo "naming-flow: Undo took the name back" || fail "naming-flow ($NF): Undo did not finish"
            else fail "naming-flow ($NF): no Undo on the done bar"; fi
            front_link settings/demo-naming-reset; sleep 1
            ;;
          *progress-live)
            # The naming progress sheet following the (demo) task live: mid-way, then collapsed to its summary.
            # Straight screencap: a UI dump waits for the screen to be idle, which the spinning step never is.
            cap "$OUT/capture-${1%%x*}-$theme-$name-a.png"
            sleep 16; shot "capture-${1%%x*}-$theme-$name-b"
            grep -q "Named Conrad Doyle" "$OUT/capture-${1%%x*}-$theme-$name-b.xml" \
              || fail "progress: the live sheet did not reach its summary"
            ;;
          *naming-done|*naming-done-people) sleep 3; shot "capture-${1%%x*}-$theme-$name"; front_link settings/demo-naming-reset; sleep 1 ;;
          graphs)
            # Graphs (owner: "a new tab on the left with graphs … help me to debug the db"):
            # each view by link (demo data, DemoGraphs), its first screen and the one under it. The second screen is reached
            # by a real drag that starts ON the graph at its fitted size: the page must scroll (the graph keeps only sideways
            # drags and drags once zoomed), measured by where the graph's box is before and after (demo-graph-where).
            GP="capture-${1%%x*}-$theme-graphs"
            read -r GW GH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            gwhere() { local n0; n0=$(adb logcat -d -s Suslik:I | grep -c "graph where" || true); front_link settings/demo-graph-where; sleep 2
              adb logcat -d -s Suslik:I | grep "graph where\|graph node" | awk -v n="$n0" '/graph where/ { c++ } c > n' | sed -E 's/.*Suslik[^:]*: //' > "$OUT/.gw.txt"; }
            gbox() { grep "^graph where: view" "$OUT/.gw.txt" | tail -1 | awk '{ print $6, $7, $8, $9 }'; }
            for gv in circles person/v_blake intro/v_blake pulse meetings; do
              gn=${gv%%/*}
              front_link "graphs/$gv"; sleep 6
              shot "$GP-$gn"
              case "$gn" in circles|person|intro|meetings)
                gwhere; read -r bl bt br bb <<< "$(gbox)"
                if [ -z "${bt:-}" ]; then fail "graphs $gn ($GP): no graph on screen"; continue; fi
                nn=$(grep -c "^graph node" "$OUT/.gw.txt"); nl=$(grep -c "^graph node .* named" "$OUT/.gw.txt")
                echo "graphs $gn: box $bl $bt $br $bb, $nn dots on screen, $nl named"
                [ "$nn" -ge 3 ] || fail "graphs $gn ($GP): only $nn dots drawn"
                [ "$nl" -ge 2 ] || fail "graphs $gn ($GP): only $nl names drawn"
                # A slow upward drag starting inside the graph, away from the dots' middle.
                sy=$(( bt + (bb - bt) * 3 / 4 )); [ "$sy" -gt $((GH * 85 / 100)) ] && sy=$((GH * 80 / 100))
                adb shell input swipe $((GW / 2)) "$sy" $((GW / 2)) $((sy - GH / 3)) 900; sleep 2
                gwhere; read -r _ bt2 _ _ <<< "$(gbox)"
                if [ -n "${bt2:-}" ] && [ "$bt2" -lt "$bt" ]; then echo "graphs $gn: a drag on the graph scrolled the page ($bt -> $bt2)"
                elif [ -z "${bt2:-}" ]; then echo "graphs $gn: the drag scrolled the graph off screen"
                else fail "graphs $gn ($GP): a vertical drag on the graph did not scroll the page ($bt -> $bt2)"; fi
                ;;
              *) adb shell input swipe $((GW / 2)) $((GH * 75 / 100)) $((GW / 2)) $((GH * 35 / 100)) 900; sleep 2 ;;
              esac
              shot "$GP-$gn-2"
            done
            # Data health is not a Graphs view any more: no chip for it, and its old link opens Memory.
            front_link graphs/circles; sleep 4; dump "$OUT/.gs.xml"
            ui "$OUT/.gs.xml" chip "Data health" >/dev/null 2>&1 && fail "graphs ($GP): a Data health chip is still on Graphs" || echo "graphs: no Data health chip"
            front_link graphs/health; sleep 5; dump "$OUT/.gs.xml"
            [ "$(ui "$OUT/.gs.xml" title 2>/dev/null)" = "Memory" ] && echo "graphs: graphs/health opens Memory" \
              || fail "graphs ($GP): graphs/health opened '$(ui "$OUT/.gs.xml" title 2>/dev/null)', not Memory"
            ;;
          memory)
            # Memory (owner: "Memory etc must be a separate point on the left"; memory/SusMemoryController): its
            # own row in the side menu, with a "!" badge when something there needs him (sus MemoryPage: a paused import,
            # a key missing for a source that is on, a stale source). Calm demo (importing, every source fresh): the row,
            # no badge. Attention demo (paused by its cap, Telegram behind): the badge, said in the row's description; a
            # real tap on the row opens the page with every section, scrolled through: what needs him, the import's
            # status, the sources (Telegram and WhatsApp as their opt-in rows, Gmail's count, the way to Connections), the
            # AI use, data health (the sources' freshness, WhatsApp's sheet, the data problems). Connections opens from
            # its row. Back to the demo's start after.
            MP="capture-${1%%x*}-$theme-memory"
            read -r MW MH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            M_TITLE="Memory"; M_NEEDS="Needs you: "; M_NEEDS_HEADER="Needs you"; M_CONN="Connections"
            mlast() { adb logcat -d -s Suslik:I | grep "$1" | tail -n +$(( $2 + 1 )) | tail -1 | sed "s/^.*$1//"; }
            mcount() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            mbadge() { # mbadge <mark> <want glob>: the side menu's badge after the mark, waiting for the server's answers
              local i r; for i in $(seq 1 12); do r=$(mlast "memory badge: " "$1"); case "$r" in $2) echo "$r"; return 0 ;; esac; sleep 1; done
              echo "$r"; return 1
            }
            mdrawer() { # opens the side menu from the chat list; the Memory row's resource id must be in it
              front_link chats; sleep 3; dump "$OUT/.mem.xml"; tap "$OUT/.mem.xml" menubtn; sleep 3
              dump "$OUT/.mem.xml"; ui "$OUT/.mem.xml" drawer || { fail "memory ($MP): the side menu did not open"; return 1; }
              ui "$OUT/.mem.xml" resid btn_suslikMemory >/dev/null || { fail "memory ($MP): no Memory row in the side menu"; return 1; }
            }
            mdesc() { python3 - "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
for n in ET.parse(sys.argv[1]).getroot().iter('node'):
    if n.get('resource-id', '').endswith(':id/btn_suslikMemory'):
        print(n.get('content-desc', ''))
        break
PY
            }
            # 1. Calm: the row, no badge.
            B=$(mcount "memory badge: "); front_link settings/demo-memory-calm; sleep 1
            if mdrawer; then
              # the side menu asked the server when it opened: its three answers are in after a few seconds
              sleep 5; r=$(mlast "memory badge: " "$B")
              case "$r" in "off -") echo "memory: calm, the badge is off ($r)" ;; *) fail "memory ($MP): calm demo, the badge says '$r'" ;; esac
              sleep 1; shot "$MP-1-drawer"
              case "$(mdesc "$OUT/$MP-1-drawer.xml")" in *"$M_NEEDS"*) fail "memory ($MP): calm, the row still says it needs attention" ;; *) echo "memory: the row is '$(mdesc "$OUT/$MP-1-drawer.xml")'" ;; esac
            fi
            # 1b. Paused by its cap, Telegram behind only because of it: the page has no row for that (the status line
            # says it), so no badge either (owner, 2.1.117: a badge on Memory and nothing on the page that explains it).
            B=$(mcount "memory badge: "); front_link settings/demo-memory-paused; sleep 1
            if mdrawer; then
              sleep 6; r=$(mlast "memory badge: " "$B")
              case "$r" in "off -") echo "memory: paused, no badge ($r)" ;; *) fail "memory ($MP): paused demo, the badge says '$r'" ;; esac
            fi
            # 2. Attention: the badge, and why (the page's own row: Telegram behind).
            B=$(mcount "memory badge: "); front_link settings/demo-memory-attention; sleep 1
            if mdrawer; then
              r=$(mbadge "$B" "on telegram") && echo "memory: the badge is on ($r)" || fail "memory ($MP): attention demo, the badge says '$r'"
              sleep 2; shot "$MP-2-drawer-badge"
              case "$(mdesc "$OUT/$MP-2-drawer-badge.xml")" in *"$M_NEEDS"*) echo "memory: the row says '$(mdesc "$OUT/$MP-2-drawer-badge.xml")'" ;;
                *) fail "memory ($MP): the row does not say why it has a badge ('$(mdesc "$OUT/$MP-2-drawer-badge.xml")')" ;; esac
              # 3. A real tap on the row: the page (owner: "so overloaded and impossible to understand"), simple now:
              # is memory working (one status row), what it knows, Ask, what needs him (each a count, never the
              # problems themselves), each source once, Connections, one Details row. No Data health list, no counters.
              P=$(mcount "memory page: ")
              tap "$OUT/$MP-2-drawer-badge.xml" resid btn_suslikMemory; sleep 5
              dump "$OUT/.mem.xml"
              [ "$(ui "$OUT/.mem.xml" title 2>/dev/null)" = "$M_TITLE" ] && echo "memory: the row opened Memory" || fail "memory ($MP): the row opened '$(ui "$OUT/.mem.xml" title 2>/dev/null)'"
              for _ in $(seq 1 10); do case "$(mlast "memory page: " "$P")" in *bad_date*) break ;; esac; sleep 1; done
              # the badge's row first (Telegram behind), then the review kinds
              case "$(mlast "memory page: " "$P")" in "import=IMPORTING needs=source,duplicate,junk_person,bad_date") echo "memory: $(mlast "memory page: " "$P")" ;;
                *) fail "memory ($MP): the page shows '$(mlast "memory page: " "$P")'" ;; esac
              grep -q "text=\"$M_NEEDS_HEADER\"" "$OUT/.mem.xml" && echo "memory: the page says what needs him" || fail "memory ($MP): no '$M_NEEDS_HEADER' on the page"
              # Scrolled through: each part's rows by resource id (rows draw their text on a canvas).
              seen=" "
              for k in $(seq 1 8); do
                shot "$MP-3-page-$k"
                for id in btn_suslikMemoryStatus btn_suslikMemoryKnows btn_suslikMemoryAsk btn_suslikMemoryNeed btn_suslikMemorySource btn_suslikMemoryConnections btn_suslikMemoryDetails btn_suslikDataHealthRow btn_suslikDataHealthCount; do
                  case "$seen" in *" $id "*) ;; *) ui "$OUT/$MP-3-page-$k.xml" resid "$id" >/dev/null && seen="$seen$id " ;; esac
                done
                case "$seen" in *btn_suslikMemoryDetails*) break ;; esac
                adb shell input swipe $((MW / 12)) $((MH * 80 / 100)) $((MW / 12)) $((MH * 35 / 100)) 1200; sleep 2
              done
              for id in btn_suslikMemoryStatus btn_suslikMemoryKnows btn_suslikMemoryAsk btn_suslikMemoryNeed btn_suslikMemorySource btn_suslikMemoryConnections btn_suslikMemoryDetails; do
                case "$seen" in *" $id "*) ;; *) fail "memory ($MP): $id never came on screen" ;; esac
              done
              # the old wall: no problem rows and no counters on the page
              case "$seen" in *btn_suslikDataHealth*) fail "memory ($MP): the page lists data problems or counters ($seen)" ;; esac
              echo "memory: seen$seen"
              # A source's row opens its setup page (memory/SusSourceController). (a row under the frosted header is in
              # the dump too: only one well below the header is tapped)
              for _ in $(seq 1 12); do dump "$OUT/.mem.xml"; xy=$(ui "$OUT/.mem.xml" text "WhatsApp. " 2>/dev/null) && [ "${xy#* }" -gt $((MH * 20 / 100)) ] && break; xy=""; adb shell input swipe $((MW / 12)) $((MH * 40 / 100)) $((MW / 12)) $((MH * 70 / 100)) 900; sleep 1; done
              c0=$(mcount "memory source page whatsapp")
              if [ -n "$xy" ] && adb shell input tap $xy; then
                sleep 3; shot "$MP-4-whatsapp-page"
                [ "$(mcount "memory source page whatsapp")" -gt "$c0" ] && echo "memory: the WhatsApp row opens its setup page" || fail "memory ($MP): the WhatsApp row opened no setup page"
                [ "$(ui "$OUT/$MP-4-whatsapp-page.xml" title 2>/dev/null)" = "WhatsApp" ] || fail "memory ($MP): the WhatsApp row opened '$(ui "$OUT/$MP-4-whatsapp-page.xml" title 2>/dev/null)'"
                adb shell input keyevent 4; sleep 2
              else fail "memory ($MP): no WhatsApp row among the sources"; fi
              # Connections, from its row: the page from its top, scrolled down to it.
              mfind() { # mfind <ui query...>: the page from its top, scrolled down until the row is well on screen
                # back to the page's top (a link to the page it is on keeps its place), then down
                front_link memory; sleep 2; xy=""
                for _ in 1 2 3 4 5; do adb shell input swipe $((MW / 12)) $((MH * 30 / 100)) $((MW / 12)) $((MH * 90 / 100)) 250; done; sleep 1
                for _ in $(seq 1 10); do dump "$OUT/.mem.xml"; xy=$(ui "$OUT/.mem.xml" "$@" 2>/dev/null) && [ "${xy#* }" -gt $((MH * 20 / 100)) ] && [ "${xy#* }" -lt $((MH * 85 / 100)) ] && return 0; xy=""; adb shell input swipe $((MW / 12)) $((MH * 75 / 100)) $((MW / 12)) $((MH * 40 / 100)) 900; sleep 1; done
                return 1
              }
              mfind resid btn_suslikMemoryConnections
              if [ -n "$xy" ] && adb shell input tap $xy; then
                sleep 4; dump "$OUT/.mem.xml"
                [ "$(ui "$OUT/.mem.xml" title 2>/dev/null)" = "$M_CONN" ] && echo "memory: the Connections row opens Settings ▸ Connections" || fail "memory ($MP): the Connections row opened '$(ui "$OUT/.mem.xml" title 2>/dev/null)'"
                adb shell input keyevent 4; sleep 2
              else fail "memory ($MP): no Connections row"; fi
              # The dates that look wrong: their row opens the review screen; Keep as is takes a card away.
              mfind text "2 facts with dates that look wrong"
              if [ -n "$xy" ] && adb shell input tap $xy; then
                sleep 4; shot "$MP-5-review-dates"
                [ "$(ui "$OUT/$MP-5-review-dates.xml" title 2>/dev/null)" = "Dates that look wrong" ] && echo "memory: the dates row opens their review" || fail "memory ($MP): the dates row opened '$(ui "$OUT/$MP-5-review-dates.xml" title 2>/dev/null)'"
                R0=$(mcount "memory review fine ")
                if tap "$OUT/$MP-5-review-dates.xml" exact "Keep as is"; then
                  sleep 3; [ "$(mcount "memory review fine ")" -gt "$R0" ] && echo "memory: Keep as is was sent" || fail "memory ($MP): Keep as is sent nothing"
                  shot "$MP-6-review-kept"
                else fail "memory ($MP): no Keep as is on the review"; fi
                adb shell input keyevent 4; sleep 2
              else fail "memory ($MP): no dates row in Needs you"; fi
              # Details: the numbers, each said in words with what it means.
              front_link memory/details; sleep 4
              shot "$MP-7-details"
              [ "$(ui "$OUT/$MP-7-details.xml" title 2>/dev/null)" = "Details" ] && echo "memory: memory/details opens Details" || fail "memory ($MP): memory/details opened '$(ui "$OUT/$MP-7-details.xml" title 2>/dev/null)'"
              adb shell input swipe $((MW / 12)) $((MH * 80 / 100)) $((MW / 12)) $((MH * 30 / 100)) 1200; sleep 2
              shot "$MP-8-details-2"
              adb shell input keyevent 4; sleep 2
            fi
            # 4. Your cap (owner: "in memory let me control cap in apps"): a subscription's share, with the time left at
            # each choice, saved by picking it. Memory ▸ Your cap (1) ▸ 35% (2): the taps are pinned. Then an API key's
            # Per month and the dollars, the hint showing the time left as the amount is typed.
            CAP_TAPS=2; TAPS=0
            mopt() { # mopt <title prefix> <ends before>: a real tap on that item of the sheet the app logged
              local xy
              for _ in 1 2 3 4 5 6 7 8; do [ "$(mcount "menus options end")" -gt "$2" ] && break; sleep 1; done
              xy=$(adb logcat -d -s Suslik:I | grep -F "menus option|$1" | tail -1 | sed 's/^.*menus option|//' | awk -F'|' '{ print int(($2 + $4) / 2), int(($3 + $5) / 2) }')
              [ -n "$xy" ] || return 1
              adb shell input tap $xy
            }
            minfo() { # minfo <lines before> <which>: the sheet's question as laid out, no line of it a single word ("use?"
              # was left alone at 1080 px); the app logs its lines (the text is drawn on a canvas)
              local r
              for _ in 1 2 3 4 5 6 7 8; do [ "$(mcount "menus info lines")" -gt "$1" ] && break; sleep 1; done
              r=$(adb logcat -d -s Suslik:I | grep -F "menus info lines|" | tail -1 | sed 's/^.*menus info lines|//')
              if [ "$(mcount "menus info lines")" -le "$1" ] || [ -z "$r" ]; then fail "memory ($MP): no lines of the $2 sheet's question"
              elif echo "$r" | tr '|' '\n' | awk 'NF < 2 { bad = 1 } END { exit bad }'; then echo "memory: the $2 sheet's question, line by line: $r"
              else fail "memory ($MP): a word alone on a line of the $2 sheet's question: $r"; fi
            }
            mcap() { # Memory ▸ Details, scrolled to Your cap, which it taps
              local xy
              front_link memory/details; sleep 4
              for _ in $(seq 1 8); do dump "$OUT/.mem.xml"; xy=$(ui "$OUT/.mem.xml" resid btn_suslikMemoryCap) && [ "${xy#* }" -gt $((MH * 20 / 100)) ] && [ "${xy#* }" -lt $((MH * 85 / 100)) ] && break; xy=""; adb shell input swipe $((MW / 12)) $((MH * 75 / 100)) $((MW / 12)) $((MH * 45 / 100)) 900; sleep 1; done
              [ -n "$xy" ] && adb shell input tap $xy
            }
            front_link settings/demo-memory-import-subscription-week; sleep 6
            O=$(mcount "menus options end"); S=$(mcount "memory cap: saved"); I=$(mcount "menus info lines")
            if mcap; then
              TAPS=1; sleep 2; shot "$MP-9-cap-sheet"
              minfo "$I" subscription
              if mopt "35%" "$O"; then
                TAPS=2
                for _ in $(seq 1 10); do [ "$(mcount "memory cap: saved")" -gt "$S" ] && break; sleep 1; done
                r=$(mlast "memory cap: saved " "$S")
                case "$r" in '{"share":0.35} -> about 5 weeks left') echo "memory: the cap is 35% now, about 5 weeks left" ;; *) fail "memory ($MP): the cap was saved as '$r'" ;; esac
                sleep 3
                shot "$MP-10-cap-saved"
              else fail "memory ($MP): no 35% in the cap's sheet"; fi
            else fail "memory ($MP): no Your cap row"; fi
            [ "$TAPS" = "$CAP_TAPS" ] && echo "memory: the cap took $TAPS taps" || fail "memory ($MP): the cap took $TAPS taps (pinned $CAP_TAPS)"
            front_link settings/demo-memory-import-importing; sleep 6
            O=$(mcount "menus options end"); T=$(mcount "memory cap: typed"); I=$(mcount "menus info lines")
            if mcap; then
              sleep 2; shot "$MP-11-cap-period"
              minfo "$I" "API key"
              if mopt "Per month" "$O"; then
                sleep 2; shot "$MP-12-cap-dollars"
                adb shell input text 300; sleep 2
                r=$(mlast "memory cap: typed " "$T")
                case "$r" in *"'300' -> about 4 weeks left"*) echo "memory: \$300 a month shows about 4 weeks left as typed" ;; *) fail "memory ($MP): typing 300 a month showed '$r'" ;; esac
                shot "$MP-13-cap-typed"
                # Cancel by its button (Back first hides the keyboard, if there is one, and a second Back would leave
                # the page for the side menu): nothing saved, the alert gone.
                tap "$OUT/$MP-13-cap-typed.xml" exact "Cancel" || adb shell input keyevent 4
                sleep 2; dump "$OUT/.mem.xml"
                grep -q 'text="300"' "$OUT/.mem.xml" && { fail "memory ($MP): the cap's alert stayed open"; adb shell input keyevent 4; sleep 1; }
              else fail "memory ($MP): no Per month in the API key's sheet"; fi
            fi
            front_link settings/demo-memory-reset; front_link chats; sleep 2
            ;;
          memory-sources)
            # A source's setup page (owner; memory/SusSourceController, sus MemorySources): each source
            # offers only what its answer says. Telegram behind (the attention demo): why and its fix, memory (switch,
            # start date, priority, last run, Feed now), the backup, what it includes, its sign-in, its notes, the
            # danger zone; a real tap on the switch pauses feeding ("off") and another turns it back on; Remove from
            # memory asks first, naming the episodes the page shows. Gmail's mail filter as its own part; WhatsApp's
            # phones; other's namespaces; the location's Timeline export; a source read directly. Scrolled through,
            # each one: <width>-<theme>-memory-sources-<id>-<n>.png. Back to the demo's start after.
            SP="capture-${1%%x*}-$theme-memory-sources"
            read -r SW SH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            slast() { adb logcat -d -s Suslik:I | grep "$1" | tail -n +$(( $2 + 1 )) | tail -1 | sed "s/^.*$1//"; }
            scount() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            sopen() { # sopen <id>: the page by its demo link, its sections logged
              local c i; c=$(scount "memory source page $1: ")
              front_link "settings/demo-memory-source-$1"
              for i in $(seq 1 12); do [ "$(scount "memory source page $1: ")" -gt "$c" ] && break; sleep 1; done
              sleep 2; slast "memory source page $1: " "$c"
            }
            sscroll() { # sscroll <id>: shots top to bottom, until the page stops moving
              local k prev=""
              for k in $(seq 1 10); do
                shot "$SP-$1-$k"
                cur=$(grep -o 'content-desc="[^"]*"' "$OUT/$SP-$1-$k.xml" | md5sum)
                [ "$cur" = "$prev" ] && { rm -f "$OUT/$SP-$1-$k.png" "$OUT/$SP-$1-$k.xml"; break; }
                prev=$cur
                adb shell input swipe $((SW / 12)) $((SH * 80 / 100)) $((SW / 12)) $((SH * 30 / 100)) 1200; sleep 2
              done
            }
            sback() { adb shell input keyevent 4; sleep 2; }
            front_link settings/demo-memory-reset; sleep 1; front_link settings/demo-memory-paused; sleep 2
            r=$(sopen telegram)
            case "$r" in "HEADER,BEHIND,MEMORY,BACKUP,SCOPE,CONNECTION,NOTES,DANGER status=stale"*) echo "memory-sources: telegram $r" ;; *) fail "memory-sources ($SP): Telegram's page shows '$r'" ;; esac
            dump "$OUT/.src.xml"
            [ "$(ui "$OUT/.src.xml" title 2>/dev/null)" = "Telegram" ] || fail "memory-sources ($SP): Telegram's page is titled '$(ui "$OUT/.src.xml" title 2>/dev/null)'"
            # feeding off and on again, by real taps on the switch
            S=$(scount "memory source shown telegram")
            if tap "$OUT/.src.xml" resid btn_suslikSourceMemory; then
              for _ in $(seq 1 8); do [ "$(scount "memory source shown telegram")" -gt "$S" ] && break; sleep 1; done
              r=$(slast "memory source shown telegram " "$S")
              case "$r" in "status=off memory=false"*) echo "memory-sources: the switch paused feeding ($r)" ;; *) fail "memory-sources ($SP): the switch gave '$r'" ;; esac
              sleep 1; shot "$SP-telegram-paused"
              S=$(scount "memory source shown telegram"); dump "$OUT/.src.xml"; tap "$OUT/.src.xml" resid btn_suslikSourceMemory
              for _ in $(seq 1 8); do [ "$(scount "memory source shown telegram")" -gt "$S" ] && break; sleep 1; done
              case "$(slast "memory source shown telegram " "$S")" in *"memory=true"*) echo "memory-sources: and on again" ;; *) fail "memory-sources ($SP): the switch did not turn feeding back on" ;; esac
            else fail "memory-sources ($SP): no Feed into memory switch"; fi
            sleep 1; sscroll telegram
            # the danger zone: its confirmation names what goes (entries, never "episodes"), red; cancelled
            C=$(scount "memory source confirm telegram: ")
            dump "$OUT/.src.xml"
            if tap "$OUT/.src.xml" resid btn_suslikSourceRemove; then
              sleep 2; shot "$SP-telegram-confirm"
              r=$(slast "memory source confirm telegram: " "$C")
              case "$r" in "Remove "*" conversations of Telegram from memory? Feeding stops. The backup is kept"*) echo "memory-sources: $r" ;; *) fail "memory-sources ($SP): the confirmation says '$r'" ;; esac
              sback
            else fail "memory-sources ($SP): no Remove from memory at the bottom"; fi
            sback
            # Offline (owner: "all apps must be fast and work offline with cache"): the page opens from what the phone
            # kept and says so; a switch flipped offline is drawn at once and waits ("waiting to send"); Remove from
            # memory is off (no confirmation); back online, what waited is sent by itself and the mark goes.
            front_link settings/demo-memory-sources-offline; sleep 1
            r=$(sopen telegram)
            case "$r" in *" offline"*) echo "memory-sources: offline, from the kept answer: $r" ;; *) fail "memory-sources ($SP): offline, Telegram's page shows '$r'" ;; esac
            shot "$SP-telegram-offline"
            P=$(scount "memory source page telegram: "); dump "$OUT/.src.xml"
            if tap "$OUT/.src.xml" resid btn_suslikSourceMemory; then
              for _ in $(seq 1 8); do [ "$(scount "memory source page telegram: ")" -gt "$P" ] && break; sleep 1; done
              sleep 2
              case "$(slast "memory source page telegram: " "$P")" in *"waiting=memory"*) echo "memory-sources: the switch waits to be sent" ;; *) fail "memory-sources ($SP): offline, the switch shows '$(slast "memory source page telegram: " "$P")'" ;; esac
              shot "$SP-telegram-waiting"
            else fail "memory-sources ($SP): offline, no Feed into memory switch"; fi
            for _ in $(seq 1 10); do dump "$OUT/.src.xml"; ui "$OUT/.src.xml" resid btn_suslikSourceRemove >/dev/null && break; adb shell input swipe $((SW / 12)) $((SH * 80 / 100)) $((SW / 12)) $((SH * 30 / 100)) 900; sleep 1; done
            C=$(scount "memory source confirm telegram: ")
            tap "$OUT/.src.xml" resid btn_suslikSourceRemove && sleep 2
            shot "$SP-telegram-offline-remove"
            [ "$(scount "memory source confirm telegram: ")" = "$C" ] && echo "memory-sources: offline, Remove from memory asks nothing (needs the server)" || { fail "memory-sources ($SP): offline, Remove from memory opened its confirmation"; sback; }
            S=$(scount "memory source shown telegram"); front_link settings/demo-memory-sources-online
            for _ in $(seq 1 25); do [ "$(scount "memory source shown telegram")" -gt "$S" ] && break; sleep 1; done
            case "$(slast "memory source shown telegram " "$S")" in "status=off memory=false"*) echo "memory-sources: back online, the waiting change was sent" ;; *) fail "memory-sources ($SP): back online, nothing was sent ('$(slast "memory source shown telegram " "$S")')" ;; esac
            sleep 2; shot "$SP-telegram-sent"
            sback
            front_link settings/demo-memory-reset; sleep 1
            for id in gmail whatsapp other location calendar; do
              r=$(sopen $id)
              case "$id:$r" in
                gmail:*FILTER*|whatsapp:*BACKUP*|other:*NAMESPACES*|location:*UPLOAD*|calendar:"HEADER,BACKUP,CONNECTION,NOTES"*) echo "memory-sources: $id $r" ;;
                *) fail "memory-sources ($SP): $id's page shows '$r'" ;;
              esac
              sscroll $id
              sback
            done
            front_link settings/demo-memory-reset; front_link chats; sleep 2
            ;;
          live)
            # The live meeting assistant (owner: "Can we do the same with android?"):
            # nothing live (start, language, speech packs), a phone call on (why the phone can't hear it), the room with a
            # fed transcript and an answered question with its quote, the transcript under it, a real hold on "Hold to
            # ask aloud" (the demo hears a question and asks it), the notification with Stop, Stop → Saving → the meeting
            # opens, then the Mac on a call followed here. Demo data (sus DemoLive: the gateway's live socket offline).
            LP="capture-${1%%x*}-$theme-live"
            read -r LW LH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            lup() { adb shell input swipe $((LW / 2)) $((LH * 75 / 100)) $((LW / 2)) $((LH * 30 / 100)) 900; sleep 2; }
            lmark() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            # The microphone foreground service needs the permission granted (the screen asks for it on a phone).
            adb shell pm grant "${PKG:-me.jagajaga.suslik}" android.permission.RECORD_AUDIO 2>/dev/null || true
            adb shell pm grant "${PKG:-me.jagajaga.suslik}" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
            front_link settings/demo-live-idle; sleep 5; shot "$LP-1-idle"
            lup; shot "$LP-1-idle-2"
            front_link settings/demo-live-call; sleep 4; shot "$LP-2-call"
            front_link settings/demo-live-idle; sleep 2
            r0=$(lmark "live: room started")
            front_link settings/demo-live-room; sleep 7
            [ "$(lmark "live: room started")" -gt "$r0" ] && echo "live: the room started" || fail "live ($LP): the room did not start"
            shot "$LP-3-room"
            dump "$OUT/.live.xml"
            if grep -qiE "two million" "$OUT/.live.xml"; then echo "live: the fed transcript and the answer are on screen"; else fail "live ($LP): no transcript / answer text on screen"; fi
            grep -qiE "You asked" "$OUT/.live.xml" && echo "live: an answer card" || fail "live ($LP): no answer card"
            # Quick actions (feature live.quick; owner, after Fireflies' Live Assist): four chips two by two at
            # the top of Ask; a real tap on Catch up sends live.ask action catchup and its card streams in under them.
            lquick() { # <shot> <chip label> <card title regex>
              dump "$OUT/.live.xml"
              grep -q 'content-desc="chips|' "$OUT/.live.xml" && echo "live: quick action chips on screen" || { fail "live ($LP): no quick action chips"; return; }
              local xy
              if xy=$(ui "$OUT/.live.xml" chip "$2"); then
                adb shell input tap $xy; sleep 3; shot "$1"
                grep -qiE "$3" "$OUT/$1.xml" && grep -qiE "Quick action" "$OUT/$1.xml" && echo "live: the quick action has its card" || fail "live ($LP): tapping $2 made no card"
                grep -q "•" "$OUT/$1.xml" && echo "live: its answer streamed in" || fail "live ($LP): $2 has no answer"
              else fail "live ($LP): no $2 chip"; fi
            }
            lquick "$LP-3b-catch-up" "Catch up" "Catch up \\(last 1 min\\)"
            lup; shot "$LP-4-room-2"
            lup; shot "$LP-5-room-3"
            # Hold to ask: a real 2.5 s press on the row; the demo hears "What did they say about the price?" and asks it.
            # Back to the top first (the quick actions' card made the page taller than two swipes), and only a row clear
            # of the header is pressed (one under it was pressed through to the header and left the page).
            for _ in 1 2 3 4; do adb shell input swipe $((LW / 2)) $((LH * 40 / 100)) $((LW / 2)) $((LH * 75 / 100)) 600; sleep 1; done
            dump "$OUT/.live.xml"
            if xy=$(ui "$OUT/.live.xml" resid btn_suslikLiveHold) && [ "${xy#* }" -gt $((LH * 15 / 100)) ]; then
              adb shell input swipe $xy $xy 2500; sleep 3
              shot "$LP-6-asked-aloud"
              grep -qiE "about the price" "$OUT/$LP-6-asked-aloud.xml" && echo "live: the question asked aloud has its card" || fail "live ($LP): holding the mic row asked nothing"
            else fail "live ($LP): no Hold to ask row"; fi
            adb shell cmd statusbar expand-notifications; sleep 2; shot "$LP-7-notification"; adb shell cmd statusbar collapse; sleep 1
            front_link settings/demo-live-stop; sleep 1; shot "$LP-8-saving"
            sleep 6; shot "$LP-9-saved-meeting"
            t=$(ui "$OUT/$LP-9-saved-meeting.xml" title 2>/dev/null || true)
            echo "live: after Stop the screen is '$t'"
            front_link settings/demo-live-mac; sleep 6; shot "$LP-10-mac"
            dump "$OUT/.live.xml"
            grep -qiE "Your Mac is listening" "$OUT/.live.xml" && echo "live: following the Mac" || fail "live ($LP): the Mac's call is not shown"
            lquick "$LP-10b-mac-actions" "Action items" "Action items"
            lup; shot "$LP-11-mac-2"
            front_link settings/demo-live-idle; sleep 2
            adb shell input keyevent 4; sleep 1
            # What this emulator offers for real (not the demo): Android's on-device recognizer and its packs.
            adb logcat -d -s Suslik:I | grep "live ears:" | sort | uniq | tail -8
            ;;
          graphs-zoom)
            # Circles with semantic zoom (owner: "show lines, make it more interactive and if I zoom in show
            # more people"): the fitted picture, then zoom 2.2 and 4 (more people and names,
            # never fewer; nobody moves), a circle focused (all its people named, its rows and Rename under the graph), a
            # person tapped (their ties lit), and a rename through the input alert (en only: it taps English labels).
            GZ="capture-${1%%x*}-$theme-graphs-zoom"
            read -r GW GH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            gwhere() { local n0; n0=$(adb logcat -d -s Suslik:I | grep -c "graph where" || true); front_link settings/demo-graph-where; sleep 2
              adb logcat -d -s Suslik:I | grep "graph where\|graph node" | awk -v n="$n0" '/graph where/ { c++ } c > n' | sed -E 's/.*Suslik[^:]*: //' > "$OUT/.gw.txt"; }
            gfield() { grep "^graph where: view" "$OUT/.gw.txt" | tail -1 | awk -v k="$1" '{ for (i = 1; i < NF; i++) if ($i == k) { print $(i + 1); exit } }'; }
            front_link graphs/circles; sleep 7
            pv=0; pl=0; first=""
            for z in 1 2.2 4; do
              front_link "settings/demo-graph-zoom-$z"; sleep 2
              gwhere
              v=$(gfield visible); l=$(gfield labels); ln=$(gfield lines); sc=$(gfield scale)
              echo "graphs-zoom $z: scale ${sc:-?}, ${v:-?} people, ${l:-?} names, ${ln:-?} lines"
              shot "$GZ-zoom-$z"
              [ -n "${v:-}" ] || { fail "graphs-zoom ($GZ): no graph at zoom $z"; continue; }
              [ "$v" -ge "$pv" ] || fail "graphs-zoom ($GZ): zoom $z shows fewer people ($pv -> $v)"
              [ "${ln:-0}" -ge 1 ] || fail "graphs-zoom ($GZ): no lines at zoom $z"
              [ "$z" = 1 ] && { first=$(grep "^graph node" "$OUT/.gw.txt" | head -1 | awk '{ print $3 }'); v1=$v; l1=$l; }
              pv=$v; pl=$l
            done
            [ "${pv:-0}" -gt "${v1:-0}" ] || fail "graphs-zoom ($GZ): zooming in revealed nobody (${v1:-?} -> ${pv:-?})"
            # Zoom back out: the extra people hide again.
            front_link settings/demo-graph-zoom-1; sleep 2; gwhere
            [ "$(gfield visible)" = "${v1:-x}" ] && echo "graphs-zoom: back at 1x the same ${v1} people" || fail "graphs-zoom ($GZ): back at 1x $(gfield visible) people, not ${v1:-?}"
            # A circle focused: zoomed to it, its people named, its rows under the graph.
            front_link settings/demo-graph-focus-6; sleep 3; gwhere
            echo "graphs-zoom focus: scale $(gfield scale), $(gfield visible) people, $(gfield labels) names, focus $(gfield focus)"
            [ "$(gfield focus)" = 6 ] || fail "graphs-zoom ($GZ): circle 6 not focused"
            shot "$GZ-focus"
            # A person tapped: their ties lit, the rest dim (the sheet is the dot's own; graphs-flow taps for real).
            if [ -n "$first" ]; then
              front_link settings/demo-graph-clear; sleep 1; front_link "settings/demo-graph-select-$first"; sleep 2
              shot "$GZ-select"
              front_link settings/demo-graph-clear; sleep 1
            fi
            if [ "$lang" = en ]; then
              # Focused, then back to the fitted size: a vertical drag scrolls the page down to the circle's rows.
              front_link settings/demo-graph-focus-6; sleep 3; front_link settings/demo-graph-zoom-1; sleep 2
              # Setting rows are drawn (no text in the dump): found by their id, tapped once well on screen.
              rxy=""
              for s in 1 2 3 4 5 6; do dump "$OUT/.gz.xml"; rxy=$(ui "$OUT/.gz.xml" resid btn_suslikGraphsRename 2>/dev/null || true)
                [ -n "$rxy" ] && [ "${rxy#* }" -lt $((GH * 82 / 100)) ] && break
                adb shell input swipe $((GW / 2)) $((GH * 80 / 100)) $((GW / 2)) $((GH * 62 / 100)) 900; sleep 2
                dump "$OUT/.gz.xml"; rxy=$(ui "$OUT/.gz.xml" resid btn_suslikGraphsRename 2>/dev/null || true); done
              shot "$GZ-focus-rows"
              if [ -n "$rxy" ] && [ "${rxy#* }" -lt $((GH * 82 / 100)) ]; then
                adb shell input tap $rxy
                sleep 2; adb shell input keyevent 123; for _ in $(seq 1 30); do adb shell input keyevent 67; done
                adb shell input text "Classmates"; sleep 1; shot "$GZ-rename"
                tap "$OUT/$GZ-rename.xml" text "Save" || tap "$OUT/$GZ-rename.xml" text "SAVE"
                sleep 3; dump "$OUT/.gz2.xml"
                grep -q "Classmates" "$OUT/.gz2.xml" && echo "graphs-zoom: the circle is renamed" || fail "graphs-zoom ($GZ): the new name is not shown"
                shot "$GZ-renamed"
              else fail "graphs-zoom ($GZ): no Rename circle row under the focused circle"; fi
              front_link settings/demo-graph-clear; sleep 1
            fi
            ;;
          graphs-flow)
            # Graphs by hand (en only: it taps English labels): a tap on a dot opens its sheet, "Their network" opens that
            # person's graph; a sideways drag from inside the graph neither opens the side menu nor leaves; a real
            # two-finger pinch zooms (the app's scale > 1.3) and more names fit; a drag then pans; Data health: a problem's
            # sheet names what cannot be done yet, "Different people" (confirmed) fixes a likely duplicate and it leaves the
            # list, "Ask Suslik" opens a new chat with the question as an unsent draft.
            [ "$lang" = en ] || { echo "graphs-flow: en only"; continue; }
            GF="capture-${1%%x*}-$theme-graphs-flow"
            read -r GW GH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            gwhere() { local n0; n0=$(adb logcat -d -s Suslik:I | grep -c "graph where" || true); front_link settings/demo-graph-where; sleep 2
              adb logcat -d -s Suslik:I | grep "graph where\|graph node" | awk -v n="$n0" '/graph where/ { c++ } c > n' | sed -E 's/.*Suslik[^:]*: //' > "$OUT/.gw.txt"; }
            gnode() { grep "^graph node $1 " "$OUT/.gw.txt" | tail -1 | awk '{ print $4, $5 }'; }
            gbox() { grep "^graph where: view" "$OUT/.gw.txt" | tail -1 | awk '{ print $6, $7, $8, $9, $11, $13 }'; }
            glog() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            # Option sheets are drawn (not in the UI dump): the demo logs each item ("menus option|title|x1|y1|x2|y2|id")
            # once the sheet is up ("menus options end"). gopt <title> <ends before>: taps that item.
            gopt() {
              local xy
              for _ in 1 2 3 4 5 6 7 8; do [ "$(glog "menus options end")" -gt "$2" ] && break; sleep 1; done
              xy=$(adb logcat -d -s Suslik:I | grep -F "menus option|$1" | tail -1 | sed 's/^.*menus option|//' | awk -F'|' '{ print int(($2 + $4) / 2), int(($3 + $5) / 2) }')
              [ -n "$xy" ] || return 1
              adb shell input tap $xy
            }
            front_link graphs/circles; sleep 6
            gwhere; read -r bl bt br bb sc0 lb0 <<< "$(gbox)"
            # 1. A tap on Blake Ito's dot: his sheet, then his network.
            read -r nx ny <<< "$(gnode v_blake)"
            if [ -z "${nx:-}" ]; then fail "graphs-flow ($GF): Blake Ito's dot is not on screen"
            else
              t0=$(glog "graph tap node v_blake"); o0=$(glog "menus options end")
              adb shell input tap "$nx" "$ny"; sleep 3
              shot "$GF-1-sheet"
              [ "$(glog "graph tap node v_blake")" -gt "$t0" ] || fail "graphs-flow ($GF): the tap on the dot hit nothing"
              if gopt "Their network" "$o0"; then
                sleep 5; shot "$GF-2-network"
                grep -q "Blake Ito" "$OUT/$GF-2-network.xml" && grep -q "Strongest ties" "$OUT/$GF-2-network.xml" && grep -q "selected=1" "$OUT/$GF-2-network.xml" && echo "graphs-flow: Their network opened Blake Ito's ties" \
                  || fail "graphs-flow ($GF): Their network did not open Blake Ito's graph"
              else fail "graphs-flow ($GF): no 'Their network' in the dot's sheet"; fi
            fi
            # 2. Sideways from 15 % in, inside the graph: not the side menu, still Graphs.
            front_link graphs/circles; sleep 4
            gwhere; read -r bl bt br bb sc0 lb0 <<< "$(gbox)"
            # The middle of the part of the graph on screen (at 720 px its bottom is below the navigation bar).
            vb=$bb; [ "$vb" -gt $((GH * 85 / 100)) ] && vb=$((GH * 85 / 100))
            my=$(( (bt + vb) / 2 ))
            adb shell input swipe $((GW * 15 / 100)) "$my" $((GW - 4)) "$my" 1200; sleep 2
            shot "$GF-3-sideways"
            if ui "$OUT/$GF-3-sideways.xml" drawer >/dev/null 2>&1; then fail "graphs-flow ($GF): a sideways drag in the graph opened the side menu"; adb shell input keyevent 4; sleep 2
            else echo "graphs-flow: a sideways drag in the graph stayed in the graph"; fi
            [ "$(ui "$OUT/$GF-3-sideways.xml" title 2>/dev/null)" = Graphs ] || fail "graphs-flow ($GF): left Graphs after a sideways drag ('$(ui "$OUT/$GF-3-sideways.xml" title 2>/dev/null)')"
            # 3. A real pinch out in the graph's middle (sendevent: two fingers on a vertical line).
            TS=$(adb shell getevent -pl 2>/dev/null | tr -d '\r' | awk '/^add device/ { d = $4 } /name:/ && /"virtio_input_multi_touch_1"/ { print d; exit }')
            [ -n "$TS" ] || TS=$(adb shell getevent -pl 2>/dev/null | tr -d '\r' | awk '/^add device/ { d = $4 } /ABS_MT_POSITION_X/ { print d; exit }')
            TMX=$(adb shell getevent -pl "$TS" 2>/dev/null | tr -d '\r' | awk '/ABS_MT_POSITION_X/ { for (i = 1; i <= NF; i++) if ($i == "max") { gsub(",", "", $(i+1)); print $(i+1) } }')
            TMY=$(adb shell getevent -pl "$TS" 2>/dev/null | tr -d '\r' | awk '/ABS_MT_POSITION_Y/ { for (i = 1; i <= NF; i++) if ($i == "max") { gsub(",", "", $(i+1)); print $(i+1) } }')
            if [ -z "$TS" ] || [ -z "$TMX" ] || [ -z "$TMY" ]; then fail "graphs-flow ($GF): no multi-touch screen"
            else
              cx=$(( (bl + br) / 2 )); cy=$my; f=/data/local/tmp/gpinch.sh
              {
                echo "S() { sendevent $TS \$1 \$2 \$3; }"
                for k in $(seq 0 14); do
                  g=$(( GH / 30 + ((vb - bt) * 4 / 10 - GH / 30) * k / 14 )); y1=$(( (cy - g) * TMY / GH )); y2=$(( (cy + g) * TMY / GH ))
                  echo "S 3 47 0"; [ "$k" = 0 ] && echo "S 3 57 801"; echo "S 3 53 $(( cx * TMX / GW ))"; echo "S 3 54 $y1"; echo "S 3 58 50"; echo "S 3 48 6"
                  echo "S 3 47 1"; [ "$k" = 0 ] && echo "S 3 57 802"; echo "S 3 53 $(( cx * TMX / GW ))"; echo "S 3 54 $y2"; echo "S 3 58 50"; echo "S 3 48 6"
                  [ "$k" = 0 ] && echo "S 1 330 1"; echo "S 0 0 0"
                done
                echo "S 3 47 0"; echo "S 3 57 -1"; echo "S 3 47 1"; echo "S 3 57 -1"; echo "S 1 330 0"; echo "S 0 0 0"
              } > "$OUT/.gpinch.sh"
              adb push "$OUT/.gpinch.sh" $f >/dev/null; adb shell su 0 sh $f >/dev/null 2>&1; sleep 3
              gwhere; read -r _ _ _ _ sc1 lb1 <<< "$(gbox)"
              shot "$GF-4-pinched"
              echo "graphs-flow: pinch scale ${sc0:-?} -> ${sc1:-?}, names ${lb0:-?} -> ${lb1:-?}"
              awk -v s="${sc1:-0}" 'BEGIN { exit !(s > 1.15) }' || fail "graphs-flow ($GF): a pinch out did not zoom (scale ${sc1:-none})"
              # A drag once zoomed pans: the dots move with the finger.
              before=$(grep "^graph node" "$OUT/.gw.txt" | head -1)
              adb shell input swipe $((cx + GW / 6)) "$cy" $((cx - GW / 6)) "$cy" 700; sleep 2
              gwhere; read -r _ _ _ _ sc2 _ <<< "$(gbox)"
              shot "$GF-5-panned"
              id1=$(echo "$before" | awk '{ print $3 }'); x1=$(echo "$before" | awk '{ print $4 }')
              x2=$(grep "^graph node $id1 " "$OUT/.gw.txt" | awk '{ print $4 }')
              if [ -z "$x2" ] || [ "$x2" -lt "$x1" ]; then echo "graphs-flow: a drag when zoomed panned the graph ($id1 $x1 -> ${x2:-off screen})"
              else fail "graphs-flow ($GF): a drag when zoomed did not pan ($id1 $x1 -> $x2)"; fi
            fi
            # 3b. A tie in "How you know Blake Ito": a tap on the line from Lydia Haven to him shows its evidence, and the
            # meeting they attended together opens from it; someone only named together is listed apart and opens their meeting.
            front_link graphs/intro/v_blake; sleep 6
            gwhere
            read -r ax ay <<< "$(gnode p_lydia)"; read -r bx by <<< "$(gnode v_blake)"
            if [ -n "${ax:-}" ] && [ -n "${bx:-}" ]; then
              o0=$(glog "menus options end"); e0=$(glog "graphs edge sheet")
              # A point on the line a quarter of the way from Lydia, clear of both dots.
              adb shell input tap $(( ax + (bx - ax) / 4 )) $(( ay + (by - ay) / 4 )); sleep 3
              shot "$GF-12-tie"
              if [ "$(glog "graphs edge sheet")" -gt "$e0" ]; then
                adb logcat -d -s Suslik:I | grep "graphs edge sheet" | tail -1 | grep -q "Open «Meeting 1»" \
                  && echo "graphs-flow: the tie's sheet lists the meeting they attended" || fail "graphs-flow ($GF): the tie's sheet has no evidence link"
                if gopt "Open «Meeting 1»" "$o0"; then
                  sleep 6; shot "$GF-13-tie-meeting"
                  [ "$(ui "$OUT/$GF-13-tie-meeting.xml" title 2>/dev/null)" != Graphs ] && echo "graphs-flow: the evidence link opened the meeting" || fail "graphs-flow ($GF): the evidence link did not open the meeting"
                  adb shell input keyevent 4; sleep 3
                fi
              else fail "graphs-flow ($GF): a tap on a line opened no sheet"; fi
            else fail "graphs-flow ($GF): Lydia Haven or Blake Ito not on the intro graph"; fi
            front_link graphs/intro/v_blake; sleep 4
            # Slow drags from low on the screen (a short or quick one reaches the app late on this emulator and barely scrolls).
            for s in 1 2 3 4 5 6 7 8 9 10; do dump "$OUT/.gi.xml"; ui "$OUT/.gi.xml" text "Алексей Гордеев" >/dev/null 2>&1 && break; adb shell input swipe $((GW / 12)) $((GH * 85 / 100)) $((GW / 12)) $((GH * 30 / 100)) 1500; sleep 2; done
            shot "$GF-14-named-together"
            grep -q "Only named together" "$OUT/$GF-14-named-together.xml" || fail "graphs-flow ($GF): no 'Only named together' section"
            o0=$(glog "menus options end")
            if tap "$OUT/.gi.xml" text "Алексей Гордеев"; then
              sleep 3
              adb logcat -d -s Suslik:I | grep "graphs evidence sheet Алексей Гордеев" | tail -1 | grep -q "Weak:" && echo "graphs-flow: the named-together person's sheet says weak" \
                || fail "graphs-flow ($GF): the named-together sheet does not say the tie is weak"
              gopt "Open «The future of small bookshops" "$o0" && { sleep 6; shot "$GF-15-named-meeting"; adb shell input keyevent 4; sleep 3; } || fail "graphs-flow ($GF): no meeting link for the named-together person"
            else fail "graphs-flow ($GF): no named-together row"; fi
            # 4. Data health (on the Memory page): a junk person's sheet offers Not a person (runnable, nothing "not possible
            # yet"); Ask Suslik drafts a chat; Not a person takes another one out of the list in one tap; Different people
            # fixes a duplicate.
            front_link memory; sleep 6
            shot "$GF-6-health"
            for s in $(seq 1 40); do dump "$OUT/.gh.xml"; ui "$OUT/.gh.xml" text "is listed as a person" >/dev/null 2>&1 && break; adb shell input swipe $((GW / 12)) $((GH * 85 / 100)) $((GW / 12)) $((GH * 45 / 100)) 1500; sleep 2; done
            o0=$(glog "menus options end")
            if tap "$OUT/.gh.xml" text "is listed as a person"; then
              sleep 3; shot "$GF-7-junk"
              adb logcat -d -s Suslik:I | grep "graphs issue sheet junk_person:p_nv" | tail -1 | grep -E "open,not_person,rename,ask \|" | grep -vq "not possible yet" \
                && echo "graphs-flow: the junk person's sheet offers Not a person, nothing 'not possible yet'" \
                || fail "graphs-flow ($GF): the junk person's sheet has no runnable Not a person"
              if gopt "Ask Suslik" "$o0"; then
                sleep 7; shot "$GF-8-ask"
                grep -q "is not a real person" "$OUT/$GF-8-ask.xml" && echo "graphs-flow: Ask Suslik opened a chat with the question as a draft" \
                  || fail "graphs-flow ($GF): Ask Suslik did not leave the question in a new chat's composer"
                adb shell input keyevent 4; sleep 2; front_link memory; sleep 4
              else fail "graphs-flow ($GF): no Ask Suslik in the junk person's sheet"; fi
            else fail "graphs-flow ($GF): no junk person in Data health"; fi
            # A fix the server says is not possible yet (naming a group: only the web People page can) is never a button,
            # greyed or not: the unnamed group's sheet offers Ask Suslik only and says the reason as a plain line.
            for s in $(seq 1 40); do dump "$OUT/.gh.xml"; ui "$OUT/.gh.xml" text "A Telegram group has no name" >/dev/null 2>&1 && break; adb shell input swipe $((GW / 12)) $((GH * 85 / 100)) $((GW / 12)) $((GH * 45 / 100)) 1500; sleep 2; done
            if tap "$OUT/.gh.xml" text "A Telegram group has no name"; then
              sleep 3; shot "$GF-7b-unnamed-group"
              adb logcat -d -s Suslik:I | grep "graphs issue sheet unnamed_group:tgchat_1000000001" | tail -1 | grep -E ": ask \|" | grep -q "Only the web People page can name a group for now\." \
                && echo "graphs-flow: the unnamed group's sheet offers Ask Suslik and says why it cannot be named here" \
                || fail "graphs-flow ($GF): the unnamed group's sheet offers a fix it cannot do, or says no reason"
              adb shell input keyevent 4; sleep 2
            else fail "graphs-flow ($GF): no unnamed group in Data health"; fi
            front_link memory; sleep 4
            for s in $(seq 1 40); do dump "$OUT/.gh.xml"; ui "$OUT/.gh.xml" text "Tennis Club Bot" >/dev/null 2>&1 && break; adb shell input swipe $((GW / 12)) $((GH * 85 / 100)) $((GW / 12)) $((GH * 45 / 100)) 1500; sleep 2; done
            # Offline (owner: "all apps must be fast and work offline with cache"): the tap is taken at once, the bot
            # leaves the list, the fix waits on the phone ("waiting to sync", no spinner) and is sent once back online.
            # The loop stops as the row comes up from the bottom edge: a little further, so it and its state are in view.
            adb shell input swipe $((GW / 12)) $((GH * 70 / 100)) $((GW / 12)) $((GH * 45 / 100)) 1500; sleep 2
            front_link settings/demo-people-offline; sleep 2; dump "$OUT/.gh.xml"
            o0=$(glog "menus options end")
            if tap "$OUT/.gh.xml" text "Tennis Club Bot"; then
              sleep 3; shot "$GF-7b-not-a-person"
              f0=$(glog "graphs fix not_person /api/v1/meetings/v1/people/p_tennis/not-person")
              w0=$(glog "graphs fix waiting not_person"); s0=$(glog "graphs fix synced not_person")
              if gopt "Not a person" "$o0"; then
                sleep 3; shot "$GF-7c-waiting"
                [ "$(glog "graphs fix not_person /api/v1/meetings/v1/people/p_tennis/not-person")" -gt "$f0" ] || fail "graphs-flow ($GF): Not a person did nothing"
                # The row stays where he tapped it and says what is pending (no spinner, the page does not jump).
                [ "$(glog "graphs fix waiting not_person")" -gt "$w0" ] && grep -q "Tennis Club Bot.*Not a person · waiting to sync" "$OUT/$GF-7c-waiting.xml" \
                  && echo "graphs-flow: offline, the bot's row says Not a person · waiting to sync" || fail "graphs-flow ($GF): the offline fix shows no waiting state in its row"
                front_link settings/demo-people-online
                for s in $(seq 1 30); do [ "$(glog "graphs fix synced not_person")" -gt "$s0" ] && break; sleep 1; done
                sleep 3; shot "$GF-7d-synced"
                [ "$(glog "graphs fix synced not_person")" -gt "$s0" ] && echo "graphs-flow: back online, the waiting fix was sent" || fail "graphs-flow ($GF): the waiting fix was never sent"
                grep -q "waiting to sync" "$OUT/$GF-7d-synced.xml" && fail "graphs-flow ($GF): still waiting to sync after it was sent" || true
                grep -q "Tennis Club Bot" "$OUT/$GF-7d-synced.xml" && fail "graphs-flow ($GF): the bot is still listed after the sync" || echo "graphs-flow: synced, the bot left the list"
                grep -q "is listed as a person\|may be one person" "$OUT/$GF-7d-synced.xml" && echo "graphs-flow: the page stayed at the problems (no jump to the top)" || fail "graphs-flow ($GF): the page jumped away from the problems"
              else fail "graphs-flow ($GF): no Not a person in the bot's sheet"; front_link settings/demo-people-online; fi
            else fail "graphs-flow ($GF): no Tennis Club Bot in Data health"; fi
            for s in $(seq 1 40); do dump "$OUT/.gh.xml"; ui "$OUT/.gh.xml" text "Samuel Patel" >/dev/null 2>&1 && break; adb shell input swipe $((GW / 12)) $((GH * 85 / 100)) $((GW / 12)) $((GH * 45 / 100)) 1500; sleep 2; done
            o0=$(glog "menus options end")
            if tap "$OUT/.gh.xml" text "Samuel Patel"; then
              sleep 3; shot "$GF-9-duplicate"
              f0=$(glog "graphs fix different /api/v1/meetings/v1/people/p_sam/different")
              if gopt "Different people" "$o0"; then
                o1=$(glog "menus options end"); sleep 2; shot "$GF-10-confirm"
                gopt "Different people" "$o1" || fail "graphs-flow ($GF): no confirmation"
                sleep 4; shot "$GF-11-fixed"
                [ "$(glog "graphs fix different /api/v1/meetings/v1/people/p_sam/different")" -gt "$f0" ] || fail "graphs-flow ($GF): Different people sent nothing"
                grep -q "Samuel Patel" "$OUT/$GF-11-fixed.xml" && fail "graphs-flow ($GF): the fixed duplicate is still listed" || echo "graphs-flow: the fixed duplicate left the list"
              else fail "graphs-flow ($GF): no Different people in the duplicate's sheet"; fi
            else fail "graphs-flow ($GF): no duplicate in Data health"; fi
            adb logcat -d -s Suslik:I | grep "graph\|graphs" | tail -30
            ;;
          selection)
            # Text selection in a long reply: real long-presses and a handle drag at three text sizes, measured from the
            # screenshots (selection.sh, selection_check.py).
            . "$HERE/selection.sh"
            front_link settings/demo-select-font-15; sleep 2
            ;;
          chipwrap)
            # Inline chips at the end of a line: every line starts at the text's edge, a chip that fits is one pill
            # (chipwrap.sh, chipwrap_check.py).
            . "$HERE/chipwrap.sh"
            ;;
          connectors)
            # The connector framework (docs/API.md "Connector framework"; connect/SusConnectors.kt,
            # SusConnectorApproval.kt) on the demo connector: "Add a service" (Built in, Services, Your own with Ask
            # Suslik), Oura's sheet connected (last run, Add to memory) and signed out (the browser's sign-in and the
            # personal token; a real tap on "Sign in with Oura" follows the demo's callback to connected), the proposed
            # Air quality and Withings connectors' approval sheets (the server's summary; Approve, Reject), Settings ▸ Connections ▸ Your
            # connectors (Oura in memory, Weather waiting for approval, + Add a service), and the connectors' sources on
            # Memory (Oura's row in Data health, its source page). Shots: <width>-<theme>-connectors-<page>.png.
            X="capture-${1%%x*}-$theme-connectors"
            read -r XW XH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            xlog() { adb logcat -d -s Suslik:I | grep "$1" | tail -n +$(( $2 + 1 )); }
            xmark() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            xwait() { local i r; for i in $(seq 1 "${3:-10}"); do r=$(xlog "$1" "$2" | tail -1); [ -n "$r" ] && break; sleep 1; done; echo "${r#*$1}"; }
            xup() { adb shell input swipe $((XW / 12)) $((XH * 80 / 100)) $((XW / 12)) $((XH * 30 / 100)) 900; sleep 2; }
            xscroll() { # xscroll <name>: shots top to bottom until the page stops moving (<name>, <name>-2, …)
              local k prev="" cur
              for k in 1 2 3 4 5 6; do
                local n="$X-$1"; [ "$k" -gt 1 ] && n="$X-$1-$k"
                shot "$n"
                cur=$(grep -o 'content-desc="[^"]*"\|text="[^"]*"' "$OUT/$n.xml" | md5sum)
                [ "$cur" = "$prev" ] && { rm -f "$OUT/$n.png" "$OUT/$n.xml"; break; }
                prev=$cur; xup
              done
            }
            front_link settings/demo-connect-online; front_link settings/demo-connect-reset; front_link settings/demo-secrets-reset; front_link settings/demo-memory-reset; sleep 1
            front_link chats; sleep 2
            M=$(xmark "connect catalog: "); front_link settings/connectors; sleep 5
            case "$(xwait "connect catalog: " "$M")" in *"oura=connected"*"cached=false offline=false") echo "connectors: the catalog lists Oura from the server" ;; *) fail "connectors ($X): catalog '$(xwait "connect catalog: " "$M")'" ;; esac
            xscroll catalog
            front_link chats; sleep 2
            M=$(xmark "connect connector oura: "); front_link settings/connector-oura; sleep 4
            case "$(xwait "connect connector oura: " "$M")" in "state=connected"*"memory=true"*) echo "connectors: Oura connected, memory on" ;; *) fail "connectors ($X): Oura '$(xwait "connect connector oura: " "$M")'" ;; esac
            xscroll oura
            front_link chats; sleep 2
            front_link settings/demo-connector-oura-off
            M=$(xmark "connect connector oura: "); front_link settings/connector-oura; sleep 4
            case "$(xwait "connect connector oura: " "$M")" in "state=off"*"ways=oauth2,token"*) echo "connectors: Oura signed out offers the browser and a token" ;; *) fail "connectors ($X): Oura signed out '$(xwait "connect connector oura: " "$M")'" ;; esac
            xscroll oura-signin
            # A real tap on "Sign in with Oura": the server's page (not opened in the demo), followed until connected.
            for _ in 1 2 3 4; do adb shell input swipe $((XW / 12)) $((XH * 30 / 100)) $((XW / 12)) $((XH * 80 / 100)) 400; done; sleep 1
            dump "$OUT/.cx.xml"; A=$(xmark "connect connector oauth oura"); M=$(xmark "state=connected")
            if tap "$OUT/.cx.xml" resid btn_suslikConnectorOauth; then
              case "$(xwait "connect connector oauth oura " "$A")" in "ok=true"*) echo "connectors: the server gave Oura's sign-in page" ;; *) fail "connectors ($X): no sign-in page" ;; esac
              sleep 1; shot "$X-oura-waiting"
              for _ in $(seq 1 10); do [ "$(xmark "state=connected")" -gt "$M" ] && break; sleep 1; done
              [ "$(xmark "state=connected")" -gt "$M" ] && echo "connectors: the browser's sign-in finished: connected" || fail "connectors ($X): the sign-in never finished"
            else fail "connectors ($X): no Sign in with Oura button"; fi
            front_link chats; sleep 2
            M=$(xmark "connect proposal air-quality: "); front_link settings/connector-proposal-air-quality; sleep 4
            case "$(xwait "connect proposal air-quality: " "$M")" in "state=new fetches=1 domains=air-quality-api.open-meteo.com token=false script=-1") echo "connectors: the Air quality proposal's summary" ;; *) fail "connectors ($X): proposal '$(xwait "connect proposal air-quality: " "$M")'" ;; esac
            xscroll proposal
            front_link chats; sleep 2
            # Withings needs a token: the sheet's secure field (the token is never typed here; the field is what is looked at)
            M=$(xmark "connect proposal withings: "); front_link settings/connector-proposal-withings; sleep 4
            case "$(xwait "connect proposal withings: " "$M")" in "state=new fetches=1 domains=wbsapi.withings.net token=true script=-1") echo "connectors: the Withings proposal asks for its token" ;; *) fail "connectors ($X): Withings proposal '$(xwait "connect proposal withings: " "$M")'" ;; esac
            xscroll proposal-withings
            front_link chats; sleep 2
            front_link settings/connections; sleep 4
            for _ in $(seq 1 8); do dump "$OUT/.cx.xml"; xy=$(ui "$OUT/.cx.xml" resid btn_suslikMoreAdd) && [ "${xy#* }" -lt $((XH * 88 / 100)) ] && break; xup; done
            ui "$OUT/.cx.xml" resid btn_suslikMoreAdd >/dev/null && echo "connectors: Your connectors ends with + Add a service" || fail "connectors ($X): no + Add a service on Connections"
            grep -q 'content-desc="Air quality, Waiting for your approval"' "$OUT/.cx.xml" && echo "connectors: the proposal waits in Your connectors" || fail "connectors ($X): no Air quality proposal row in Your connectors"
            shot "$X-connections-end"
            # and back up to the section's header: "Your connectors" with its first rows
            for _ in $(seq 1 12); do
              dump "$OUT/.cx.xml"; xy=$(ui "$OUT/.cx.xml" text "Your connectors" 2>/dev/null) && [ "${xy#* }" -gt $((XH * 14 / 100)) ] && break
              adb shell input swipe $((XW / 12)) $((XH * 40 / 100)) $((XW / 12)) $((XH * 62 / 100)) 700; sleep 2
            done
            ui "$OUT/.cx.xml" text "Your connectors" >/dev/null 2>&1 && echo "connectors: Your connectors has its header" || fail "connectors ($X): no Your connectors header on Connections"
            shot "$X-connections"
            front_link chats; sleep 2
            # Weather, his own connector (approved earlier in the demo, memory off), is among the sources beside Oura.
            front_link memory; sleep 6
            # The sources card: Oura (its count, switch on) and the approved Weather (what is ready, switch off) in the
            # same row as every source, scrolled until both are on screen with the card's header above them.
            xsmall() { adb shell input swipe $((XW / 12)) $((XH * 70 / 100)) $((XW / 12)) $((XH * 50 / 100)) 700; sleep 2; }
            # (each row leads with its state: Oura "Feeding now · 412 of 1,240 days in memory", Weather "Off: nothing goes into memory")
            for _ in $(seq 1 24); do dump "$OUT/.cx.xml"; grep -q 'Weather, Off: nothing goes into memory' "$OUT/.cx.xml" && break; xsmall; done
            if grep -q 'Oura, Feeding now · 412 of ' "$OUT/.cx.xml" && grep -q 'Weather, Off: nothing goes into memory' "$OUT/.cx.xml"; then
              xsmall; dump "$OUT/.cx.xml"; shot "$X-memory"; echo "connectors: Oura (importing) and Weather (off) are sources on Memory"
            else fail "connectors ($X): no Oura and Weather rows among the sources on Memory"; shot "$X-memory-debug"; adb logcat -d -s Suslik:I | grep "memory page" | tail -3; fi
            # A real tap on Weather's switch: it is imported (memory on), as the sources' own switch does.
            A=$(xmark "memory connector my-weather on=true")
            if tap "$OUT/.cx.xml" text "Weather, "; then
              for _ in $(seq 1 8); do [ "$(xmark "memory connector my-weather on=true")" -gt "$A" ] && break; sleep 1; done
              [ "$(xmark "memory connector my-weather on=true")" -gt "$A" ] && echo "connectors: Weather's row turned its memory on" || fail "connectors ($X): Weather's row did not turn memory on"
            else fail "connectors ($X): no Weather row to tap"; fi
            M=$(xmark "memory source page cx-oura: "); front_link settings/demo-memory-source-cx-oura; sleep 5
            case "$(xwait "memory source page cx-oura: " "$M")" in *MEMORY*CONNECTION*) echo "connectors: Oura's source page" ;; *) fail "connectors ($X): Oura's source page '$(xwait "memory source page cx-oura: " "$M")'" ;; esac
            xscroll memory-source
            front_link settings/demo-connect-reset; front_link settings/demo-memory-reset
            front_link chats; sleep 2
            ;;
          extensions)
            # The extension standard's screens (connect/SusExtensions.kt; docs/API.md "Extensions"), for looking at:
            # the catalogue's sheets by their links (ext-<id>: oura, garmin, slack, flights, fireflies), Add a service
            # with the demo's one extension per sign-in kind, and each demo-<kind> sheet as the server has them (device
            # link and embedded web unbuilt: a tap answers 501, "not available yet" on that block) and with every kind
            # built (-built: the QR, the web sign-in, the guided checks). Then Memory's and Data health's source rows
            # and pages for Garmin and Slack (their catalogue icons). Shots: <width>-<theme>-ext-<what>[-n].png.
            E="capture-${1%%x*}-$theme-ext"
            read -r EW EH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            elog() { adb logcat -d -s Suslik:I | grep "$1" | tail -n +$(( $2 + 1 )); }
            emark() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            ewait() { local i r; for i in $(seq 1 "${3:-10}"); do r=$(elog "$1" "$2" | tail -1); [ -n "$r" ] && break; sleep 1; done; echo "${r#*$1}"; }
            eup() { adb shell input swipe $((EW / 12)) $((EH * 80 / 100)) $((EW / 12)) $((EH * 30 / 100)) 900; sleep 2; }
            etop() { local i; for i in 1 2 3 4; do adb shell input swipe $((EW / 12)) $((EH * 30 / 100)) $((EW / 12)) $((EH * 80 / 100)) 400; done; sleep 1; }
            escroll() { # escroll <name>: shots top to bottom until the page stops moving (<name>, <name>-2, …)
              local k prev="" cur n
              for k in 1 2 3 4 5 6 7; do
                n="$E-$1"; [ "$k" -gt 1 ] && n="$E-$1-$k"
                shot "$n"
                # with the rows' bounds: a short scroll keeps the same rows laid out, only moved
                cur=$(grep -o 'content-desc="[^"]*"\|text="[^"]*"\|bounds="[^"]*"' "$OUT/$n.xml" | md5sum)
                [ "$cur" = "$prev" ] && { rm -f "$OUT/$n.png" "$OUT/$n.xml"; break; }
                prev=$cur; eup
              done
            }
            erid() { # erid <resid>: a real tap on that row, scrolling down to it when needed
              local i xy
              for i in 1 2 3 4 5 6; do
                dump "$OUT/.ext.xml"
                xy=$(ui "$OUT/.ext.xml" resid "$1") && [ "${xy#* }" -gt $((EH * 14 / 100)) ] && [ "${xy#* }" -lt $((EH * 90 / 100)) ] && { adb shell input tap $xy; return 0; }
                adb shell input swipe $((EW / 12)) $((EH * 70 / 100)) $((EW / 12)) $((EH * 40 / 100)) 500; sleep 1
              done
              return 1
            }
            esheet() { # esheet <id>: its sheet by its link, once the sheet has drawn the server's answer
              local M; M=$(emark "connect connector $1: ")
              front_link chats; sleep 2; front_link "settings/ext-$1"
              [ -n "$(ewait "connect connector $1: " "$M" 12)" ] || fail "extensions ($E): no sheet for $1"
              sleep 2
            }
            front_link settings/demo-connect-online; front_link settings/demo-connect-reset; front_link settings/demo-secrets-reset; front_link settings/demo-memory-reset; front_link settings/demo-every-kind-off; sleep 1
            for id in oura garmin slack flights fireflies; do
              esheet "$id"; echo "extensions: $id $(ewait "connect connector $id: " 0 1 | cut -c1-160)"; escroll "$id"
            done
            front_link chats; sleep 2; front_link settings/connections; sleep 5; escroll connections
            for b in off built; do
              [ "$b" = built ] && front_link settings/demo-every-kind-built || front_link settings/demo-every-kind; sleep 1
              front_link chats; sleep 2; front_link settings/connectors; sleep 5; escroll "catalog-$b"
              for k in none keys token form oauth2 device-link embedded-web oauth2-owner; do
                esheet "demo-$k"; escroll "demo-$k-$b"
              done
              # Each start a real tap: unbuilt, its block says so (501); built, the block goes on (the QR, waiting, connected).
              for k in device-link embedded-web; do
                esheet "demo-$k"; A=$(emark "connect connector answer demo-$k")
                if erid btn_suslikExtStart; then
                  r=$(ewait "connect connector answer demo-$k " "$A" 8)
                  # at once (no UI dump, which waits for a calm screen): the demo's next step comes 3 s after the answer
                  sleep 0.6; cap "$OUT/$E-demo-$k-$b-started.png"; echo "shot $E-demo-$k-$b-started"
                  case "$b:$r" in off:not_enabled|built:*) echo "extensions: $k $b started: $r" ;; *) fail "extensions ($E): $k ($b) answered '$r'" ;; esac
                  sleep 1; shot "$E-demo-$k-$b-next"; etop; escroll "demo-$k-$b-after"
                else fail "extensions ($E): no start row on demo-$k"; fi
              done
              esheet demo-oauth2-owner; A=$(emark "connect ext check demo-oauth2-owner")
              if erid btn_suslikExtSetupCheck; then
                sleep 3; echo "extensions: owner-client check $b: $(ewait "connect ext check demo-oauth2-owner " "$A" 6)"
                shot "$E-demo-oauth2-owner-$b-checked"
              else fail "extensions ($E): no setup check on demo-oauth2-owner"; fi
            done
            front_link settings/demo-every-kind-off; front_link settings/demo-connect-reset; sleep 1
            # Memory's sources and Data health with the catalogue's icons: Garmin's and Slack's rows, and their pages.
            front_link chats; sleep 2; front_link memory; sleep 6
            for k in $(seq 1 14); do
              dump "$OUT/.ext.xml"
              grep -q 'Garmin\|Slack' "$OUT/.ext.xml" && shot "$E-memory-$k"
              grep -q 'btn_suslikDataHealthCount' "$OUT/.ext.xml" && break
              eup
            done
            for id in garmin slack; do
              front_link chats; sleep 2; front_link "settings/demo-memory-source-$id"; sleep 5; escroll "memory-source-$id"
            done
            front_link settings/demo-connect-reset; front_link settings/demo-memory-reset; front_link settings/demo-secrets-reset
            front_link chats; sleep 2
            ;;
          backup-destination)
            # Where backups go (settings/SusBackupDestinationController.kt, core BackupDestination) on the demo server:
            # the Backups page's "Where backups go" row and its button, the form at each of its three storages, as it
            # looks while the server checks, then a real Check and save with the access key "wrong" (the demo storage's
            # refusal, said under the button, the secret key blanked) and with good test values (the page then shows the
            # new place and the first backup running). Values come from demo links (adb typing drops characters).
            D="capture-${1%%x*}-$theme-backupdest"
            read -r DW DH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            dlog() { adb logcat -d -s Suslik:I | grep "$1" | tail -n +$(( $2 + 1 )); }
            dmark() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            dwait() { local i r; for i in $(seq 1 "${3:-10}"); do r=$(dlog "$1" "$2" | tail -1); [ -n "$r" ] && break; sleep 1; done; echo "${r#*$1}"; }
            dup() { adb shell input swipe $((DW / 2)) $((DH * 75 / 100)) $((DW / 2)) $((DH * 25 / 100)) 500; sleep 2; }
            drid() { # a real tap on the row with that resource id, scrolling down to it when needed
              local i xy
              for i in 1 2 3 4 5 6; do
                dump "$OUT/.bd.xml"
                xy=$(ui "$OUT/.bd.xml" resid "$1") && [ "${xy#* }" -gt $((DH * 12 / 100)) ] && [ "${xy#* }" -lt $((DH * 92 / 100)) ] && { adb shell input tap $xy; return 0; }
                adb shell input swipe $((DW / 2)) $((DH * 70 / 100)) $((DW / 2)) $((DH * 40 / 100)) 400; sleep 1
              done
              fail "backup-destination ($D): no row $1 on screen"; return 1
            }
            dtouch() { # a real tap on the demo's "Touch to confirm" where the sheet drew it
              local n xy; for n in $(seq 1 8); do sleep 1; [ "$(dmark "menus options end")" -gt "$1" ] && break; done
              xy=$(adb logcat -d -s Suslik:I | grep "menus option|Touch to confirm|" | tail -1 | sed 's/^.*menus option|[^|]*|//' | awk -F'|' '{ print int(($1 + $3) / 2), int(($2 + $4) / 2) }')
              [ -n "$xy" ] || { fail "backup-destination ($D): no \"Touch to confirm\" in the sheet"; return 1; }
              adb shell input tap $xy; sleep 2
            }
            front_link chats; sleep 2
            M=$(dmark "backups shown"); front_link settings/demo-backups-working; sleep 4
            case "$(dwait "backups shown " "$M")" in *"destination=Hetzner Object Storage, bucket "*) echo "backup-destination: the page says where backups go" ;; *) fail "backup-destination ($D): the page shows '$(dwait "backups shown " "$M")'" ;; esac
            dup; shot "$D-01-page"
            front_link chats; sleep 2
            front_link settings/demo-backups-not-set-up; sleep 4; dup; shot "$D-02-page-not-set-up"
            front_link chats; sleep 2
            front_link settings/demo-backups-storagebox; sleep 4; dup; shot "$D-02-page-storagebox"
            front_link chats; sleep 2
            for step in hetzner digitalocean other; do
              front_link "settings/demo-backups-dest-$step"; sleep 4
              shot "$D-03-$step"; dup; shot "$D-04-$step-bottom"
              front_link chats; sleep 2
            done
            front_link settings/demo-backups-dest-other; sleep 4
            front_link settings/demo-backups-dest-checking; sleep 2; dup; dup; shot "$D-05-checking"
            front_link chats; sleep 2
            # The storage refuses the keys: its sentence under the button, the form kept, the secret key blanked.
            front_link settings/demo-backups-dest-other; sleep 4
            front_link settings/demo-backups-dest-fill-wrong; sleep 2
            A=$(dmark "backups destination answer"); OB=$(dmark "menus options end"); drid btn_suslikBackupDestSave
            dtouch "$OB"
            case "$(dwait "backups destination answer " "$A" 10)" in refused) echo "backup-destination: the demo storage refused the keys" ;; *) fail "backup-destination ($D): the answer was '$(dwait "backups destination answer " "$A")'" ;; esac
            sleep 1; shot "$D-06-error"
            # Good values: taken, back on the page, which shows the new place and the first backup there running.
            front_link settings/demo-backups-dest-fill; sleep 2
            A=$(dmark "backups destination answer"); M=$(dmark "backups shown"); OB=$(dmark "menus options end"); drid btn_suslikBackupDestSave
            dtouch "$OB"
            case "$(dwait "backups destination answer " "$A" 10)" in ok) echo "backup-destination: taken" ;; *) fail "backup-destination ($D): the answer was '$(dwait "backups destination answer " "$A")'" ;; esac
            sleep 4
            case "$(dwait "backups shown " "$M")" in *"running="[0-9]*"destination=s3.storage.example, bucket demo-backups") echo "backup-destination: the page shows the new place" ;; *) fail "backup-destination ($D): the page shows '$(dwait "backups shown " "$M")'" ;; esac
            shot "$D-07-after"
            front_link chats; sleep 2
            ;;
          setup-connect)
            # The first run's optional "Connect your sources" step and Your connectors (connect/SusSetup.kt,
            # SusConnectors.kt; docs/API.md "More connectors") on the demo connector: the step's states (connected,
            # skipped, a sign-in running, needs a key), the catalog, Slack's form, Garmin's emailed-code form, his own MCP
            # server (checking, then the server's refusal), Settings ▸ Connections ▸ Your connectors, and the server out
            # of reach (the step and the catalog drawn from the phone's copy, one line saying so). Real taps by resource
            # id; values from demo links (adb typing drops characters).
            K="capture-${1%%x*}-$theme-setup"
            read -r KW KH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            klog() { adb logcat -d -s Suslik:I | grep "$1" | tail -n +$(( $2 + 1 )); }
            kmark() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
            kwait() { local i r; for i in $(seq 1 "${3:-10}"); do r=$(klog "$1" "$2" | tail -1); [ -n "$r" ] && break; sleep 1; done; echo "${r#*$1}"; }
            kup() { adb shell input swipe $((KW / 2)) $((KH * 75 / 100)) $((KW / 2)) $((KH * 25 / 100)) 500; sleep 2; }
            krid() { # a real tap on the row with that resource id, scrolling down to it when needed
              local i xy
              for i in 1 2 3 4 5; do
                dump "$OUT/.set.xml"
                xy=$(ui "$OUT/.set.xml" resid "$1") && [ "${xy#* }" -gt $((KH * 12 / 100)) ] && [ "${xy#* }" -lt $((KH * 95 / 100)) ] && { adb shell input tap $xy; return 0; }
                adb shell input swipe $((KW / 2)) $((KH * 70 / 100)) $((KW / 2)) $((KH * 40 / 100)) 400; sleep 1
              done
              fail "setup ($K): no row $1 on screen"; return 1
            }
            kback() { adb shell input keyevent 4; sleep 2; }
            front_link settings/demo-connect-online; front_link settings/demo-connect-reset; front_link settings/demo-secrets-reset; front_link settings/demo-setup-reset; sleep 1
            front_link chats; sleep 2
            M=$(kmark "setup: "); front_link settings/setup-connections; sleep 4
            case "$(kwait "setup: " "$M")" in "google=connected telegram=off whatsapp=needs"*) echo "setup: the step's demo states" ;; *) fail "setup ($K): states '$(kwait "setup: " "$M")'" ;; esac
            shot "$K-01-step"
            M=$(kmark "setup: skipped"); krid btn_suslikSetupSkipWhatsapp; sleep 2
            [ -n "$(kwait "setup: skipped" "$M" 10)" ] && echo "setup: Skip on WhatsApp" || fail "setup ($K): Skip did nothing"
            # Telegram's Connect is its Connections row's page; Open in Telegram there starts the sign-in, which keeps running.
            S=$(kmark "connect screen: connection-telegram"); krid btn_suslikSetupConnectTelegram; sleep 3
            [ "$(kmark "connect screen: connection-telegram")" -gt "$S" ] && echo "setup: Connect opened Telegram's own page" || fail "setup ($K): Connect did not open Telegram's page"
            shot "$K-02-telegram-page"
            krid btn_suslikConnectStart; sleep 3; kback; sleep 2
            M=$(kmark "setup: "); sleep 2
            case "$(kwait "setup: " "$M" 6)" in *"telegram=moving whatsapp=skipped"*) echo "setup: connected, signing in, skipped" ;; *) fail "setup ($K): states '$(kwait "setup: " "$M")'" ;; esac
            shot "$K-03-step-states"
            kup; shot "$K-04-step-bottom"
            krid btn_suslikSetupAdd; sleep 3
            shot "$K-05-catalog"
            kup; shot "$K-06-catalog-bottom"
            front_link chats; sleep 2
            front_link settings/connector-slack; sleep 3
            shot "$K-07-slack"
            front_link settings/demo-connector-fill; sleep 2; kup
            shot "$K-08-slack-filled"
            front_link chats; sleep 2
            front_link settings/connector-garmin; sleep 3
            front_link settings/demo-connector-fill; sleep 1
            A=$(kmark "connect connector answer garmin"); krid btn_suslikConnectorConnect; sleep 3
            case "$(kwait "connect connector answer garmin " "$A")" in waiting) echo "setup: Garmin asks for the emailed code" ;; *) fail "setup ($K): Garmin answered '$(kwait "connect connector answer garmin " "$A")'" ;; esac
            dump "$OUT/.set.xml"; n=$(ui "$OUT/.set.xml" editlen 0 2>/dev/null || echo 0)
            [ "$n" = 0 ] && echo "setup: the new form starts empty" || fail "setup ($K): the code field holds $n characters"
            shot "$K-09-garmin-code"
            front_link chats; sleep 2
            front_link settings/connector-custom; sleep 3
            shot "$K-10-custom"
            front_link settings/demo-connector-fill-down; sleep 1
            A=$(kmark "connect custom answer"); krid btn_suslikCustomAdd; sleep 1
            shot "$K-11-custom-checking"
            case "$(kwait "connect custom answer " "$A" 15)" in unreachable) echo "setup: his own server refused with the server's sentence" ;; *) fail "setup ($K): custom answered '$(kwait "connect custom answer " "$A")'" ;; esac
            sleep 1; shot "$K-12-custom-failed"
            front_link chats; sleep 2
            front_link settings/connections; sleep 4; kup; kup
            shot "$K-13-connections-more"
            front_link chats; sleep 2
            # Out of reach: drawn at once from the phone's copy, one line says so; Skip and Continue still work.
            front_link settings/demo-connect-offline; sleep 1
            M=$(kmark "setup: "); front_link settings/setup-connections; sleep 6
            case "$(kwait "setup: " "$M")" in *"cached=true offline=true") echo "setup: offline, drawn from the phone's copy" ;; *) fail "setup ($K): offline said '$(kwait "setup: " "$M")'" ;; esac
            shot "$K-14-step-offline"
            M=$(kmark "setup: continue"); krid btn_suslikSetupContinue; sleep 3
            [ "$(kmark "setup: continue")" -gt "$M" ] && echo "setup: Continue works offline" || fail "setup ($K): Continue did nothing offline"
            front_link settings/connectors; sleep 6
            shot "$K-15-catalog-offline"
            front_link settings/demo-connect-online; front_link settings/demo-connect-reset; front_link settings/demo-setup-reset
            front_link chats; sleep 2
            ;;
          # Tidy up's jobs held at "summarising": Telegram X's progress circle never stops turning, and a UI dump waits
          # for an idle screen, so the screen is captured without one.
          # A second frame 0.7 s later ("-b"): the progress circles must have moved between the two.
          *demo-tidy-combining|*demo-tidy-closed) sleep 2; cap "$OUT/capture-${1%%x*}-$theme-$name.png"; sleep 0.7; cap "$OUT/capture-${1%%x*}-$theme-$name-b.png"; echo "shot capture-${1%%x*}-$theme-$name (+b)" ;;
          # Combine all in the background: Golvik's job (~4 s), then the cabin's, which fails once (~3.5 s).
          *demo-tidy-combined) sleep 9; shot "capture-${1%%x*}-$theme-$name" ;;
          # Then Open on Golvik's done card, pressed: the new chat. Back on the Trips tab, it is read (no unread badge).
          *demo-tidy-open) sleep 9; T="capture-${1%%x*}-$theme-$name"
            if tidy_tap btn_suslikTidyOpen; then sleep 4; shot "$T"; else fail "tidy ($T): no Open row on the done card"; fi
            front_link settings/demo-tidy-folder; sleep 4; shot "$T-list" ;;
          # Then Retry on the cabin's failed card, pressed: running at once (its progress circle turns, so no UI dump,
          # and a second frame), then done ("Combined into “Lake cabin weekend”").
          *demo-tidy-retry) sleep 9; T="capture-${1%%x*}-$theme-$name"
            if tidy_tap btn_suslikTidyRetry; then
              sleep 1.5; cap "$OUT/$T.png"; sleep 0.7; cap "$OUT/$T-b.png"; echo "shot $T (+b)"
              sleep 6; shot "$T-done"
            else fail "tidy ($T): no Retry row on the failed card"; fi ;;
          # The offline refusal is a toast (3.5 s): captured at once, before calm's UI dumps.
          *demo-newthread-offline) cap "$OUT/capture-${1%%x*}-$theme-$name.png"; echo "shot capture-${1%%x*}-$theme-$name" ;;
          circle-taps)
            # Real taps on a circle's topics (circles as selections of facts, the demo's Close friends: Family and Tennis
            # ticked, Work not). A tap on the rest of Work's row opens its facts: none ticked, none tappable while Work is
            # off; a tap on its box ticks it and the page stays, with Save; its facts then are ticked and tappable.
            T="capture-${1%%x*}-$theme-circle-taps"
            read -r TW TH <<< "$(adb shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //; s/x/ /')"
            # the Work rows' nodes: "<desc>|<selected>|<enabled>|x1,y1,x2,y2"
            tnodes() { python3 -c 'import re,sys
for m in re.finditer(r"<node [^>]*>", open(sys.argv[1]).read()):
  n=m.group(0); d=re.search(r"content-desc=\"([^\"]*)\"", n); b=re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", n)
  if d and b and d.group(1): print(d.group(1)+"|"+re.search(r"selected=\"(\w+)\"", n).group(1)+"|"+re.search(r"enabled=\"(\w+)\"", n).group(1)+"|"+",".join(b.groups()))' "$1"; }
            tmid() { awk -F'|' -v d="$2" '$1 == d { split($4, b, ","); print int((b[1] + b[3]) / 2), int((b[2] + b[4]) / 2); exit }' "$1"; }
            front_link settings/demo-circles-open-circle-in-facts; sleep 6
            # the first page of a run may still be loading its answer: a few looks before it counts as missing
            for _ in 1 2 3 4; do
              dump "$OUT/.ct.xml"; tnodes "$OUT/.ct.xml" > "$OUT/.ct.txt"
              WROW=$(grep -m1 '^Work, ' "$OUT/.ct.txt" | cut -d'|' -f1); [ -n "$WROW" ] && break; sleep 3
            done
            [ -n "$WROW" ] || { fail "circle-taps ($T): no Work row on the circle"; continue; }
            grep -q '^Work|false|' "$OUT/.ct.txt" || fail "circle-taps ($T): Work's box is not there, or ticked already ($(grep '^Work' "$OUT/.ct.txt" | tr '\n' ';'))"
            # the row, right of its box: its facts
            read -r x y <<< "$(tmid "$OUT/.ct.txt" "$WROW")"; adb shell input tap $((TW * 70 / 100)) "$y"; sleep 4
            dump "$OUT/.ct.xml"; tnodes "$OUT/.ct.xml" > "$OUT/.ct.txt"; shot "$T-1-facts-off"
            if grep -q '^A note in this topic|' "$OUT/.ct.txt"; then echo "circle-taps: the row opened Work's facts"; else fail "circle-taps ($T): a tap on Work's row did not open its facts"; fi
            grep -q '^A note in this topic|[a-z]*|false|' "$OUT/.ct.txt" && echo "circle-taps: Work off, its fact not tappable" || fail "circle-taps ($T): a fact of the unticked Work is tappable"
            adb shell input keyevent 4; sleep 3
            # the box: Work ticked, the page stays
            dump "$OUT/.ct.xml"; tnodes "$OUT/.ct.xml" > "$OUT/.ct.txt"
            read -r x y <<< "$(tmid "$OUT/.ct.txt" Work)"; [ -n "$x" ] && adb shell input tap "$x" "$y"; sleep 3
            dump "$OUT/.ct.xml"; tnodes "$OUT/.ct.xml" > "$OUT/.ct.txt"; shot "$T-2-ticked"
            if grep -q '^Work|true|' "$OUT/.ct.txt" && grep -q "^$WROW|" "$OUT/.ct.txt"; then echo "circle-taps: the box ticked Work, the page stayed"; else fail "circle-taps ($T): a tap on Work's box did not tick it in place ($(grep '^Work' "$OUT/.ct.txt" | tr '\n' ';'))"; fi
            for _ in 1 2 3 4; do adb shell input swipe $((TW / 2)) $((TH * 80 / 100)) $((TW / 2)) $((TH * 20 / 100)) 300; sleep 1; done; sleep 2
            dump "$OUT/.ct.xml"; tnodes "$OUT/.ct.xml" > "$OUT/.ct.txt"; shot "$T-3-save"
            grep -q '^Save|' "$OUT/.ct.txt" && echo "circle-taps: Save is there" || fail "circle-taps ($T): no Save after ticking Work"
            grep -qi '^Answer automatically|' "$OUT/.ct.txt" && fail "circle-taps ($T): the circle still offers Answer automatically"
            # its facts now: ticked and tappable
            for _ in 1 2 3 4; do adb shell input swipe $((TW / 2)) $((TH * 20 / 100)) $((TW / 2)) $((TH * 80 / 100)) 300; sleep 1; done; sleep 2
            dump "$OUT/.ct.xml"; tnodes "$OUT/.ct.xml" > "$OUT/.ct.txt"
            read -r x y <<< "$(tmid "$OUT/.ct.txt" "$WROW")"; [ -n "$y" ] && adb shell input tap $((TW * 70 / 100)) "$y"; sleep 4
            dump "$OUT/.ct.xml"; tnodes "$OUT/.ct.xml" > "$OUT/.ct.txt"; shot "$T-4-facts-on"
            grep -q '^A note in this topic|[a-z]*|true|' "$OUT/.ct.txt" && echo "circle-taps: Work on, its fact tappable" || fail "circle-taps ($T): Work ticked, its fact still not tappable"
            adb shell input keyevent 4; sleep 2 ;;
          *) shot "capture-${1%%x*}-$theme-$name" ;;
        esac
        adb shell input keyevent 4; sleep 1
      done
    done
  done
  phone_lang en
  adb shell wm size reset; adb shell wm density reset; sleep 2
  if [ -n "$RESUME" ]; then . "$HERE/resume.sh"; fi
  if [ -n "$LINKS" ]; then . "$HERE/links.sh"; fi
  if [ -n "$SENT_PHOTO" ]; then . "$HERE/sent-photo.sh"; if [ "$SENT_PHOTO" = one ]; then sent_photo 1080x2400 420 light paste; else sent_photo_all; fi; fi
  if [ -n "$FRAMES" ]; then
    # Frame times (dumpsys gfxinfo) while flinging the chat list, a long chat (a meeting's transcript) and People,
    # with liquid glass off (Telegram X's opaque look) and on. The emulator's GPU is software: compare the two runs,
    # not the numbers with a phone.
    read -r W H < <(adb shell wm size | tail -1 | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p')
    fling() { for _ in 1 2 3 4; do adb shell input swipe $((W / 2)) $((H * 80 / 100)) $((W / 2)) $((H * 25 / 100)) 120; sleep 0.7; adb shell input swipe $((W / 2)) $((H * 25 / 100)) $((W / 2)) $((H * 80 / 100)) 120; sleep 0.7; done; }
    for glass in off on; do
      front_link "settings/glass-$glass"; sleep 2
      for page in chats "meeting/demo-meeting-1?tab=transcript" people; do
        front_link "$page"; sleep 4
        adb shell dumpsys gfxinfo $PKG reset >/dev/null
        fling; sleep 1
        stats=$(adb shell dumpsys gfxinfo $PKG | grep -E "Total frames rendered|Janky frames:|50th percentile|90th percentile|95th percentile|99th percentile" | head -6 | tr -s ' ' | tr '\n' ';')
        echo "frames glass=$glass page=$page: $stats" | tee -a "$OUT/frames.txt"
        shot "frames-glass-$glass-${page//[?\/=]/-}"
        [ "$page" = chats ] || { adb shell input keyevent 4; sleep 1; }
      done
    done
    front_link settings/glass-on; sleep 1
    adb logcat -d -s SusGlass:I SusGlass:W | tail -20 | tee -a "$OUT/frames.txt"
  fi
  [ -n "$FAILED" ] && . "$HERE/failed-send.sh"
  if [ -n "$UPLOADS" ]; then adb logcat -G 16M 2>/dev/null; bash "$HERE/upload-latency.sh" "$OUT"; fi
  if [ -n "$NAV" ]; then
    # Navigation (ui/SusNavigation.kt): every section from the side menu has a menu button that opens the menu; an
    # edge swipe on a section never leaves it (it may open the menu); in a chat the swipe goes back to the chat list;
    # a page in the stack goes back with its arrow and does not swipe. Gesture navigation at 1080 px (the left edge
    # is the system Back there), 3-button navigation at 720 px (the edge goes to the app). Swipes start at the very edge
    # and 15 % in, beyond the system Back zone, where only Telegram X's own swipe can act. They run to the right edge:
    # Telegram X completes a back swipe only past 67 % of the width, measured from where it recognised the swipe, so the
    # swipe is slow (1.2 s): on the emulator's ARM translation a fast one is recognised only at its last move event.
    navshot() { shot "nav-$L-$1"; }
    menu_open() { dump "$OUT/.nav.xml"; ui "$OUT/.nav.xml" drawer; }
    title() { dump "$OUT/.nav.xml"; ui "$OUT/.nav.xml" title 2>/dev/null; }
    close_menu() { menu_open && { adb shell input keyevent 4; sleep 2; }; menu_open && fail "$L: Back did not close the side menu"; return 0; }
    tap_menu() { dump "$OUT/.nav.xml"; tap "$OUT/.nav.xml" menubtn && sleep 2; }
    for setup in "1080x2400 420 gestural" "720x1600 320 threebutton"; do
      set -- $setup
      adb shell wm size "$1"; adb shell wm density "$2"
      adb shell cmd overlay enable-exclusive --category "com.android.internal.systemui.navbar.$3" >/dev/null 2>&1
      want=2; [ "$3" = threebutton ] && want=0
      for _ in $(seq 1 15); do [ "$(adb shell settings get secure navigation_mode | tr -d '\r')" = "$want" ] && break; sleep 2; done
      sleep 4
      L="${1%%x*}-$3"
      echo "nav $L: navigation_mode=$(adb shell settings get secure navigation_mode | tr -d '\r') (want $want)"
      read -r W H < <(adb shell wm size | tail -1 | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p')
      front_link settings/theme-light; sleep 2
      front_link chats; sleep 3
      navshot chats
      tap_menu; menu_open || fail "$L: the menu button on Chats did not open the side menu"
      i=1
      for name in Meetings People Graphs Memory Notes Inbox Favourites Files Settings; do
        menu_open || { tap_menu; menu_open; } || { fail "$L: no side menu before opening $name"; break; }
        dump "$OUT/.nav.xml"; tap "$OUT/.nav.xml" drawerrow $i || fail "$L: no side menu row $i ($name)"
        i=$((i + 1)); sleep 4
        navshot "$name"
        t=$(title); [ "$t" = "$name" ] || fail "$L: the side menu row for $name opened '$t'"
        tap_menu; navshot "$name-menu"
        menu_open && echo "nav $L $name: menu button opened the side menu" || fail "$L $name: the menu button did not open the side menu"
        close_menu
        for x in 2 $((W * 15 / 100)); do
          adb shell input swipe $x $((H / 2)) $((W - 4)) $((H / 2)) 1200; sleep 2
          navshot "$name-swipe$x"
          menu_open && echo "nav $L $name: swipe from x=$x opened the side menu" || echo "nav $L $name: swipe from x=$x did nothing"
          close_menu
          t=$(title); [ "$t" = "$name" ] && echo "nav $L $name: still on $name after the swipe from x=$x" || fail "$L $name: the swipe from x=$x navigated to '$t'"
        done
        if [ "$name" = People ]; then
          # A page in the stack: "Voices to name" (first row) has a back arrow and no swipe.
          dump "$OUT/.nav.xml"; tap "$OUT/.nav.xml" firstrow; sleep 4
          navshot people-voices; sub=$(title)
          adb shell input swipe $((W * 15 / 100)) $((H / 2)) $((W - 4)) $((H / 2)) 1200; sleep 2
          t=$(title); [ "$t" = "$sub" ] && echo "nav $L: '$sub' did not swipe back" || fail "$L: '$sub' swiped back to '$t'"
          tap_menu; t=$(title); navshot people-voices-back
          [ "$t" = People ] && echo "nav $L: back arrow on '$sub' returned to People" || fail "$L: back arrow on '$sub' went to '$t'"
          menu_open && { fail "$L: back arrow on '$sub' opened the side menu"; close_menu; }
        fi
        tap_menu
      done
      # A conversation swipes back: from the very edge and from 6 % in.
      close_menu; front_link chats; sleep 3
      for x in 2 $((W * 15 / 100)); do
        dump "$OUT/.nav.xml"; tap "$OUT/.nav.xml" firstrow; sleep 5
        dump "$OUT/.nav.xml"; ui "$OUT/.nav.xml" edit 0 >/dev/null || fail "$L: the first chat did not open (no message field)"
        navshot "chat-$x"
        adb shell input swipe $x $((H / 2)) $((W - 4)) $((H / 2)) 1200; sleep 3
        navshot "chat-swipe$x"
        dump "$OUT/.nav.xml"
        if ui "$OUT/.nav.xml" edit 0 >/dev/null; then fail "$L: the swipe from x=$x in a chat did not go back"; adb shell input keyevent 4; sleep 2
        else echo "nav $L: the swipe from x=$x in a chat went back to '$(ui "$OUT/.nav.xml" title)'"; fi
      done
    done
    adb shell wm size reset; adb shell wm density reset; sleep 2
    adb logcat -d -s SusNav:I | tail -60
  fi
  adb logcat -d -b crash > "$OUT/crash.txt" 2>/dev/null || true
fi

# The demo's job is captures (the gate exits above): its sample bot does not answer a test message, so stop here.
if [ "$MODE" = demo ]; then
  adb logcat -d > "$OUT/logcat.txt"
  if grep -A2 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -q "Process: $PKG"; then fail "app crashed"; fi
  adb shell pidof $PKG >/dev/null || fail "app is not running"
  echo "captures finished (fail=$FAIL)"
  exit $FAIL
fi
if [ "$MODE" = gateway ]; then
  # Existing chats of the test account (seeded through the API): a Markdown-heavy bot reply
  # and a photo + PDF the bot acknowledged. Newest first.
  read -r W H < <(adb shell wm size | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p')
  ROW1=$((H * 16 / 100)); ROW2=$((ROW1 + H * 79 / 1000))
  adb shell input tap $((W / 2)) $ROW1; sleep 6
  shot 10-markdown
  adb shell input swipe $((W / 2)) $((H * 40 / 100)) $((W / 2)) $((H * 70 / 100)) 400; sleep 2
  shot 11-markdown-top
  # Long-press the bot's reply: our message menu with Share / Open table.
  adb shell input tap $((W / 3)) $((H * 55 / 100)); sleep 2
  shot 12-message-menu
  if tap "$OUT/12-message-menu.xml" text "Share"; then
    sleep 3; shot 13-share-sheet; adb shell input keyevent 4; sleep 2
  fi
  adb shell input keyevent 4; sleep 2
  adb shell input keyevent 4; sleep 2; front
  adb shell input tap $((W / 2)) $ROW2; sleep 6
  shot 14-photo-pdf
  adb shell input keyevent 4; sleep 2; front
  # Drawer and our settings screen.
  adb shell input tap $((W * 7 / 100)) $((H * 6 / 100)); sleep 2
  shot 15-drawer
  tap "$OUT/15-drawer.xml" text "Settings" || adb shell input tap $((W / 3)) $((H * 31 / 100))
  sleep 4
  shot 16-settings
  adb shell input swipe $((W / 2)) $((H * 75 / 100)) $((W / 2)) $((H * 25 / 100)) 400; sleep 2
  shot 17-settings-bottom
  adb shell input keyevent 4; sleep 2; front
  shot 18-chats-again
  # Open a new chat and leave it at once: nothing must be left behind in the list.
  tap "$OUT/18-chats-again.xml" fab && sleep 4 && adb shell input keyevent 4 && sleep 1 && adb shell input keyevent 4
  sleep 3; front
  shot 19-after-new-and-back
  # New chat: the floating compose button, then send "ping".
  tap "$OUT/18-chats-again.xml" fab || tap "$OUT/03-chats.xml" fab
  sleep 6
  shot 04-new-chat
else
  tap "$OUT/03-chats.xml" firstrow
  sleep 5
  shot 04-new-chat
fi
# One short word, length-checked and retyped if adb dropped characters (multi-word text came out garbled).
fill 0 "ping" 04-new-chat || echo "::warning::the message field did not take the text"
sleep 1
shot 05-typed
# The send arrow, else the right end of the message field's row (the arrow is drawn there).
tap "$OUT/05-typed.xml" send || { xy=$(ui "$OUT/05-typed.xml" edit 0) && read -r _ EY <<<"$xy" && read -r W _ < <(adb shell wm size | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p') && adb shell input tap $((W - W / 14)) "$EY"; }
sleep 3
shot 06-sent
# Wait for the reply (the bot can take a while). Message bubbles are drawn on a canvas, so the
# engine's log says when a finished bot message arrived; screenshots show it.
got=""
for i in $(seq 1 30); do
  sleep 2
  if adb logcat -d -s Suslik:I | grep -q "bot message .*streaming=true" && [ -z "${streamshot:-}" ]; then shot 07-streaming; streamshot=1; fi
  if adb logcat -d -s Suslik:I | grep -q "bot message .*streaming=false"; then got=1; break; fi
done
sleep 2
shot 07-reply
[ -n "$got" ] || fail "no finished bot reply within 2 minutes"
adb logcat -d -s Suslik:I | grep "bot message" | tail -5
adb shell input keyevent 4
sleep 3
shot 08-chats-after

# The launcher icon: switch the home screen back on and open the app list.
adb shell pm enable com.android.launcher3 >/dev/null 2>&1
adb shell input keyevent 3; sleep 8
read -r W H < <(adb shell wm size | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p')
adb shell input swipe $((W / 2)) $((H * 85 / 100)) $((W / 2)) $((H * 20 / 100)) 300; sleep 4
adb exec-out screencap -p > "$OUT/30-launcher.png" 2>/dev/null
adb devices > "$OUT/devices.txt" 2>&1
adb logcat -d > "$OUT/logcat.txt"
grep -n "Suslik" "$OUT/logcat.txt" | head -400 > "$OUT/suslik-log.txt" || true
# Only our crashes count (the emulator's own Gmail / Play services crash now and then).
if grep -A2 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -q "Process: $PKG"; then
  fail "app crashed"; grep -A40 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -A40 "Process: $PKG" | head -80
fi
adb shell pidof $PKG >/dev/null || fail "app is not running"
echo "smoke test finished (mode $MODE, fail=$FAIL)"
exit $FAIL

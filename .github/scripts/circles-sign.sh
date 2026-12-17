#!/usr/bin/env bash
# What circles signs, by real taps in the offline demo (sourced by smoke.sh: front_link, dump, cap, shot, fail, OUT, PKG).
# The sheets before a signature, a cancelled one, and Stop all offline: kept through a force-stop, then sent with no tap.
# CS_LANG: en or ru (light runs en, night ru).
CS_LANG=en; [ "$theme" = night ] && CS_LANG=ru
ru=""; [ "$CS_LANG" = ru ] && ru="-ru"
CS="circ-${1%%x*}-$theme-$CS_LANG"
CW=${1%%x*}; CH=${1#*x}
word() { python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1]))[sys.argv[2]][sys.argv[3]])' "$HERE/core_words.json" "$CS_LANG" "$1"; }
cu() { python3 "$HERE/circles_ui.py" "$OUT/.cs.xml" "$@"; }
csdump() { dump "$OUT/.cs.xml"; }
csend() { adb logcat -d -s Suslik:I | grep -c "menus options end" || true; }
# The newest options sheet's rows, once it is in: $1 sheets before it.
sheet() {
  local n; : > "$OUT/.opts"
  for n in 1 2 3 4 5 6 7 8; do sleep 1; [ "$(csend)" -gt "$1" ] && break; done
  [ "$(csend)" -gt "$1" ] || return 1
  adb logcat -d -s Suslik:I | grep -E "menus option\||menus options end" | sed 's/^.*menus option/menus option/' | tac | awk 'NR == 1 { next } /options end/ { exit } { print }' > "$OUT/.opts"
  [ -s "$OUT/.opts" ]
}
pick() { local xy; xy=$(awk -F'|' -v t="$1" '$2 == t { print int(($3 + $5) / 2), int(($4 + $6) / 2); exit }' "$OUT/.opts"); [ -n "$xy" ] || { echo "no \"$1\" in: $(cut -d'|' -f2 "$OUT/.opts" | tr '\n' ',')"; return 1; }; adb shell input tap $xy; }
up() { adb shell input swipe $((CW / 2)) $((CH * 70 / 100)) $((CW / 2)) $((CH * 35 / 100)) 500; sleep 1; }
down() { adb shell input swipe $((CW / 2)) $((CH * 30 / 100)) $((CW / 2)) $((CH * 80 / 100)) 300; sleep 0.5; }
# Scrolls until a chip (or row) is on screen, away from the edges; prints where.
find_it() {
  local n xy
  for n in 1 2 3 4 5 6 7 8 9 10 11 12; do
    csdump; xy=$(cu "$@") && [ "${xy#* }" -gt $((CH * 12 / 100)) ] && [ "${xy#* }" -lt $((CH * 90 / 100)) ] && { echo "$xy"; return 0; }
    up
  done
  return 1
}
now() { cap "$OUT/$CS-$1.png"; echo "shot $CS-$1"; }   # at once (a toast is 3.5 s), no dump
reset_asks() { front_link "settings/demo-circles-open-asks$ru"; sleep 6; }

# 1. More on a card that has both: the parts he can answer, and a polite no, each read on a sheet before the fingerprint.
for what in sendPartsICan politeNo; do
  found=""
  for k in 0 1 2 3 4; do
    reset_asks
    xy=$(find_it chip "$(word more)" $k) || continue
    b=$(csend); adb shell input tap $xy; sheet "$b" || continue
    if grep -qF "|$(word $what)|" "$OUT/.opts"; then found=1; break; fi
    adb shell input keyevent 4; sleep 1
  done
  [ -n "$found" ] || { fail "$CS: no card offers $what"; continue; }
  now "$what-1-menu"
  b=$(csend); pick "$(word $what)"; sleep 3; shot "$CS-$what-2-sheet"
  [ "$(csend)" = "$b" ] || fail "$CS: $what went to the fingerprint with no sheet before it"
  # the sheet's own button, bottom right
  csdump; xy=$(cu row "$(word $what)") ; adb shell input tap $((CW * 75 / 100)) $((CH - CH * 4 / 100)); sheet "$b" || { fail "$CS: no fingerprint prompt after the sheet ($what)"; shot "$CS-$what-3-none"; adb shell input keyevent 4; sleep 1; continue; }
  now "$what-3-prompt"
  adb shell input keyevent 4; sleep 0.7; now "$what-4-cancelled"
  sleep 3; n=$(adb logcat -d -s Suslik:I | grep -c "circles POST /api/v1/asks/decisions" || true)
  [ "$n" = "${CS_SENT:-0}" ] || fail "$CS: a cancelled $what was sent"
done
CS_SENT=$(adb logcat -d -s Suslik:I | grep -c "circles POST /api/v1/asks/decisions" || true)

# 2. The digest with its questions, "Seen all" a row each, and the one that does not check out.
reset_asks; shot "$CS-digest-1"; up; shot "$CS-digest-2"; up; shot "$CS-digest-3"
front_link "settings/demo-circles-show-forged$ru"; sleep 6; shot "$CS-digest-forged"
csdump; cu has "$(word digest.unverified)" >/dev/null || fail "$CS: the question that failed is not said"

# 3. Stop all with no network: kept, said "not sent yet", through a force-stop, then both ways with no tap.
front_link "settings/demo-circles-open-settings$ru"; sleep 6
front_link settings/demo-net-offline; sleep 2
adb logcat -c
if xy=$(find_it row "$(word stopAll)"); then
  b=0; adb shell input tap $xy; sheet "$b" || fail "$CS: Stop all asked nothing"
  now stop-1-asks
  # a confirm first, then the fingerprint's stand-in: both have the word on their button
  pick "$(word stopAll)"; b=$(csend)
  if sheet "$b"; then now stop-2-prompt; pick "$(word stopAll)"; fi
  sleep 2; for _ in 1 2 3 4 5 6 7 8; do down; done
  shot "$CS-stop-3-offline"; csdump
  cu has "$(word narrow.waiting)" >/dev/null || fail "$CS: Stop all offline does not say it is not sent yet"
  cu has "$(word narrow.server)" >/dev/null && fail "$CS: the server has a Stop all nobody sent"
  adb shell am force-stop $PKG; sleep 2; adb logcat -c
  CS_LANG=en   # a fresh start is in the phone's own language
  front; sleep 8; front_link settings/circles; sleep 6
  shot "$CS-stop-4-after-kill"; csdump
  cu has "$(word narrow.waiting)" >/dev/null || fail "$CS: the Stop all is gone after the app was stopped"
  adb logcat -c; front_link settings/demo-net-normal; sleep 5
  adb logcat -d -s Suslik:I | grep "circles " | sed 's/^.*Suslik *: //' | tee "$OUT/$CS-stop-sent.txt"
  grep -q "circles POST /api/v1/circles/changes" "$OUT/$CS-stop-sent.txt" || fail "$CS: the kept Stop all did not go to the server once the network was back"
  grep -q "circles direct narrow to .*[^e]$" "$OUT/$CS-stop-sent.txt" || fail "$CS: the kept Stop all did not go to the asker page"
  shot "$CS-stop-5-sent"; csdump
  cu has "$(word narrow.server)" >/dev/null || fail "$CS: it does not say the server has it"
  cu has "$(word narrow.page)" >/dev/null || fail "$CS: it does not say the asker page has it"
else fail "$CS: no Stop all on the page"; fi
front_link settings/demo-net-normal; sleep 1

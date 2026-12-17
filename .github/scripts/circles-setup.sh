#!/usr/bin/env bash
# The first set-up of circles, by real taps in the offline demo (sourced by smoke.sh: front_link, dump, cap, shot, fail,
# OUT, PKG): the terminal's code runs out while he writes the recovery code down, a new one goes on with the same
# recovery code; then the page closed in the middle, and the code typed off his paper. Light runs en, night ru
# (circles-setup-swap: the other way round).
CS_LANG=en; [ "$theme" = night ] && CS_LANG=ru
[ "$page" = circles-setup-swap ] && { [ "$CS_LANG" = ru ] && CS_LANG=en || CS_LANG=ru; }
ru=""; [ "$CS_LANG" = ru ] && ru="-ru"
CS="setup-${1%%x*}-$theme-$CS_LANG"
CW=${1%%x*}; CH=${1#*x}
word() { python3 -I - "$HERE" "$CS_LANG" "$1" <<'P'
import json, sys
for f in ("core_words.json", "setup_words.json"):
    w = json.load(open(sys.argv[1] + "/" + f)); w = w.get("langs", w)[sys.argv[2]]
    if sys.argv[3] in w: print(w[sys.argv[3]]); break
else: sys.exit("no word " + sys.argv[3])
P
}
cu() { python3 "$HERE/circles_ui.py" "$OUT/.cs.xml" "$@"; }
csdump() { dump "$OUT/.cs.xml"; }
now() { cap "$OUT/$CS-$1.png"; echo "shot $CS-$1"; }
has() { csdump; cu has "$(word "$1")" >/dev/null || fail "$CS: $2 does not say $1"; }
hasnt() { cu has "$(word "$1")" >/dev/null && fail "$CS: $2 says $1"; true; }
taprow() { local xy; csdump; xy=$(cu row "$(word "$1")") || { fail "$CS: no row $1"; return 1; }; adb shell input tap $xy; sleep 2; }
# row $1 opens the code field: types $2 and saves; $3 names a shot of the filled field. A slow emulator drops typed
# characters, so what the field holds is read back first, and typed again in a new field when it is not that.
ask() {
  local xy
  for _ in 1 2 3 4; do
    taprow "$1" || return 1
    adb shell input text "${2:0:13}"; sleep 1; adb shell input text "${2:13}"; sleep 2; csdump
    if [ "$(cu field -)" = "$2" ]; then
      [ -z "${3:-}" ] || now "$3"
      xy=$(cu id button1) && adb shell input tap $xy; return 0
    fi
    xy=$(cu id button2) && adb shell input tap $xy; sleep 2
  done
  fail "$CS: $1 would not take what was typed"; return 1
}
cancel() { local xy; csdump; xy=$(cu id button2) && adb shell input tap $xy; sleep 2; }
# until the page says $1, at most $2 times 2 s (keys take a slow emulator long)
till() { for _ in $(seq "${2:-20}"); do csdump; cu has "$(word "$1")" >/dev/null && return 0; sleep 1; done; fail "$CS: the page never said $1"; return 1; }
TERMINAL=$(python3 -I -c 'import hashlib
n = int.from_bytes(hashlib.sha256(b"suslik-demo-circles:enrol").digest()[:16], "big") << 2
print("".join("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"[n >> 5 * (25 - i) & 31] for i in range(26)))')

front_link "settings/demo-circles-show-enrol$ru"; till genesis.typeCode
shot "$CS-01-start"; hasnt genesis.sameRecovery start
ask genesis.typeCode "$TERMINAL" 02-typing; sleep 1; now 02-making
till recoveryShown; shot "$CS-03-code"
CODE=$(cu code -) || fail "$CS: no recovery code on screen"
front_link settings/demo-circles-enrolEnded; sleep 2
ask recoveryTypeBack AAAAAAAAAAAAAAAAAAAAAAAAAA; sleep 1; now 04-not-that-code; cancel
ask recoveryTypeBack "$CODE"
till genesis.codeEnded; shot "$CS-05-ended"; has genesis.sameRecovery ended
front_link settings/demo-circles-enrolAgain; sleep 2
ask genesis.typeCode "$TERMINAL"; sleep 1; for i in 1 2 3 4 5 6; do now "06-sent-$i"; done
shot "$CS-06-sent"
n=$(adb logcat -d -s Suslik:I | grep -c "circles POST /api/v1/circles/genesis" || true); [ "$n" = "$((${CS_POSTS:-0} + 1))" ] || fail "$CS: the bundle was sent $n times"
CS_POSTS=$n
sleep 10; shot "$CS-07-done"; has displayName done

# the page closed with the code on paper: back over Settings > Circles, whose button must be there before the set-up
front_link "settings/demo-circles-show-enrol$ru"; till genesis.typeCode
ask genesis.typeCode "$TERMINAL"; till recoveryShown
CODE=$(cu code -) || fail "$CS: no recovery code on screen (second)"
adb shell input keyevent 4; sleep 2
front_link settings/circles; till enrol; sleep 8; shot "$CS-08-circles"
! adb logcat -d -s Suslik | tail -40 | grep -q "sync circles: failed shown" || fail "$CS: Circles says it couldn't update before the set-up"
taprow enrol
till genesis.sameRecovery; shot "$CS-08-enrol"; hasnt recoveryShown back
ask genesis.typeCode "$TERMINAL"; till genesis.typeWritten
shot "$CS-09-paper"; has genesis.makeNew paper; has genesis.oldVoid paper
ask genesis.typeWritten AAAAAAAAAAAAAAAAAAAAAAAAAA
for i in 1 2 3 4; do now "10-wrong-code-$i"; sleep 1; done
till genesis.typeWritten; ask genesis.typeWritten "$CODE"; sleep 1; for i in 1 2 3 4 5 6; do now "11-sent-$i"; done
shot "$CS-11-sent"
n=$(adb logcat -d -s Suslik:I | grep -c "circles POST /api/v1/circles/genesis" || true); CS_POSTS=$n
sleep 10; shot "$CS-12-done"

# a server that takes another genesis than this app makes: said on opening, with no code to scan
for s in enrolOldServer:genesis.updateServer enrolNewServer:genesis.updateApp; do
  front_link "settings/demo-circles-show-${s%%:*}$ru"; sleep 6
  shot "$CS-13-${s%%:*}"; has "${s#*:}" "${s%%:*}"; hasnt genesis.typeCode "${s%%:*}"
done

# a phone he removed: it says so, and offers the way back in
front_link "settings/demo-circles-show-removed-settings$ru"; till banner.revoked
shot "$CS-14-removed"; has addDevice removed

#!/usr/bin/env bash
# The first set-up of circles, by real taps in the offline demo (sourced by smoke.sh: front_link, dump, cap, shot, fail,
# OUT, PKG): the terminal's code runs out while he writes the recovery code down, a new one goes on with the same
# recovery code; then the page closed in the middle, and the code typed off his paper. Light runs en, night ru.
CS_LANG=en; [ "$theme" = night ] && CS_LANG=ru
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
# types into the open field and saves; $2 names a shot of the filled field
typein() { local xy; adb shell input text "$1"; sleep 1; [ -z "${2:-}" ] || now "$2"; csdump; xy=$(cu id button1) || { fail "$CS: no field open"; return 1; }; adb shell input tap $xy; sleep 1; }
TERMINAL=$(python3 -I -c 'import hashlib
n = int.from_bytes(hashlib.sha256(b"suslik-demo-circles:enrol").digest()[:16], "big") << 2
print("".join("ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"[n >> 5 * (25 - i) & 31] for i in range(26)))')
TERMINAL_CODE() { taprow typeCode && typein "$TERMINAL" "$@"; }

front_link "settings/demo-circles-show-enrol$ru"; sleep 6
shot "$CS-01-start"; has typeCode start
TERMINAL_CODE 02-typing; sleep 8
shot "$CS-03-code"; has recoveryShown code
CODE=$(cu code -) || fail "$CS: no recovery code on screen"
front_link settings/demo-circles-enrolEnded; sleep 2
taprow recoveryTypeBack; typein AAAAAAAAAAAAAAAAAAAAAAAAAA; now 04-not-that-code
for _ in $(seq 26); do adb shell input keyevent 67; done
typein "$CODE"; sleep 3
shot "$CS-05-ended"; has genesis.codeEnded ended; has genesis.sameRecovery ended
front_link settings/demo-circles-enrolAgain; sleep 1
taprow typeCode; typein "$TERMINAL"; sleep 1
shot "$CS-06-sent"
n=$(adb logcat -d -s Suslik:I | grep -c "circles POST /api/v1/circles/genesis" || true); [ "$n" = "$((${CS_POSTS:-0} + 1))" ] || fail "$CS: the bundle was sent $n times"
CS_POSTS=$n
sleep 8; shot "$CS-07-done"

# the page closed with the code on paper
front_link "settings/demo-circles-show-enrol$ru"; sleep 6
TERMINAL_CODE; sleep 8; csdump
CODE=$(cu code -) || fail "$CS: no recovery code on screen (second)"
adb shell input keyevent 4; sleep 2
front_link settings/circles; sleep 5; taprow enrol; sleep 3
shot "$CS-08-back"; has genesis.sameRecovery back; hasnt recoveryShown back
TERMINAL_CODE; sleep 4
shot "$CS-09-paper"; has genesis.typeWritten paper; has genesis.makeNew paper; has genesis.oldVoid paper
taprow genesis.typeWritten; typein AAAAAAAAAAAAAAAAAAAAAAAAAA; sleep 3; now 10-wrong-code
sleep 4; taprow genesis.typeWritten; typein "$CODE"; sleep 5
shot "$CS-11-sent"
sleep 8; shot "$CS-12-done"

# a server that takes another genesis than this app makes: said on opening, with no code to scan
for s in enrolOldServer:genesis.updateServer enrolNewServer:genesis.updateApp; do
  front_link "settings/demo-circles-show-${s%%:*}$ru"; sleep 6
  shot "$CS-13-${s%%:*}"; has "${s#*:}" "${s%%:*}"; hasnt typeCode "${s%%:*}"
done

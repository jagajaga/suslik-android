# Sourced by smoke.sh for the page "selection", once per width and theme ($1 = WxH, $2 = dpi, $theme).
# Text selection in a long reply (owner, 2026-11-22: "selection on android is not showing correctly what is
# selected", the highlight and handles two letters left of "живой"; demo chat "Тим или Лена": bullets, bold runs,
# paragraphs, a card quote, "Thought for 20 s"). Real long-presses and a real handle drag at three chat text sizes.
# What the user sees is measured from the screenshots by selection_check.py (glyphs, highlight, handles); the app only
# says which rows a line takes, where it starts and its text. Invariants:
#   - the first long-press selects the message; a second one on its text selects the word under the finger, and once
#     the finger lifts the message selection ends (one thing at a time); Back ends the text selection, in the chat;
#   - the highlight covers that word's glyphs and no other's, on its line only, and the handles hang from the line at
#     its start and end: while the finger is still down (the message still selected, its text moved right for the
#     check circle: the owner's case) and after it lifts;
#   - after dragging the end handle over the next word, the highlight covers both and Copy gives exactly those words.
SW=${1%%x*}
DP=$(python3 -c "print($2 / 160)")
DPI=${DP%.*}
SEL="capture-$SW-$theme-selection"
python3 -c 'import PIL' 2>/dev/null || pip3 install -q --user --break-system-packages pillow >/dev/null 2>&1 || pip3 install -q --user pillow >/dev/null 2>&1 || true
python3 -c 'import PIL' 2>/dev/null && echo "selection: measuring with Pillow" || echo "selection: measuring with the plain PNG reader (slow)"
scount() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
# The newest line with $1 after $2 earlier ones, from $1 on.
slog() { adb logcat -d -s Suslik:I | grep "$1" | tail -n +$((${2:-0} + 1)) | tail -1 | sed "s/.*$1/$1/"; }
sshot() { sleep 0.5; adb exec-out screencap -p > "$OUT/$1.png"; echo "shot $1" >&2; }
sdump() { local i; for i in 1 2 3; do rm -f "$OUT/$1.xml"; adb shell rm -f /sdcard/ui.xml; timeout 25 adb shell uiautomator dump --windows /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/$1.xml" >/dev/null 2>&1 && grep -q 'text="Copy"' "$OUT/$1.xml" && return 0; sleep 1; done; return 1; }
scheck() { python3 "$HERE/selection_check.py" "$@"; }
# Two seconds: on the software emulator a 1 s hold reached the app as a tap now and then (the long-press runs on a main
# thread that is still drawing), which toggled the message selection instead.
shold() { adb shell input swipe "$1" "$2" "$1" "$2" 2000; }
# swhere <word>: "TOP BOTTOM K N L0 L1 R|<line text>" of the word's line, scrolled into view by the app. L0 / L1: 2 dp
# left of where the line starts on screen, with the message not selected / selected (not the check circle).
swhere() {
  local n0 g q
  n0=$(scount "selection where $1:")
  q=$(python3 -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1]))' "$1")
  front_link "settings/demo-select-where-$q"; sleep 5
  g=$(slog "selection where $1:" "$n0")
  echo "$g" | sed -n 's/^selection where [^:]*: line \([0-9]*\) \([0-9]*\) word \([0-9]*\) of \([0-9]*\) view \([0-9-]*\) \([0-9]*\) text \([0-9-]*\) shift \([0-9-]*\) visible [0-9]* [0-9]* | \(.*\)$/\1 \2 \3 \4 \7 \8 \6|\9/p' \
    | awk -v d="$DP" -F'|' '{ split($1, a, " "); printf "%d %d %d %d %d %d %d|%s\n", a[1], a[2], a[3], a[4], a[5] - 2 * d, a[5] + a[6] - 2 * d, a[7], $2 }'
}
# sselect <prefix> <top> <bottom> <k> <n> <l0> <l1> <right>: long-press the word (selects the message), then again on
# the word where it moved to (selects the word), with a shot while the finger is still down. Leaves
# <prefix>-1-message.png (selected message) and <prefix>-1b-holding.png; prints the app's "selection shown" line.
sselect() {
  local P=$1 xy n0 hp
  sshot "$P-0"
  # FIRST="top bottom k n left": where the first long-press goes, when not on the word itself (a long-press on a quote
  # opens Telegram X's copy sheet for the quote instead of selecting the message)
  if [ -n "${FIRST:-}" ]; then xy=$(scheck target "$OUT/$P-0.png" $FIRST "$8") || { echo "$xy"; return 1; }
  else xy=$(scheck target "$OUT/$P-0.png" "$2" "$3" "$4" "$5" "$6" "$8") || { echo "$xy"; return 1; }; fi
  shold $xy; sleep 2
  sshot "$P-1-message"
  xy=$(scheck target "$OUT/$P-1-message.png" "$2" "$3" "$4" "$5" "$7" "$8") || { echo "$xy"; return 1; }
  n0=$(scount "selection shown:")
  set -- $xy
  adb shell input swipe "$1" "$2" "$1" "$2" 5000 & hp=$!
  sleep 3.5; adb exec-out screencap -p > "$OUT/$P-1b-holding.png"
  wait $hp; sleep 3
  slog "selection shown:" "$n0"
}
# ssteady <name>: a screenshot once two in a row are the same (the toolbar and selection mode have settled).
ssteady() {
  local i
  for i in 1 2 3 4; do
    adb exec-out screencap -p > "$OUT/.$1.a.png"; sleep 0.7; adb exec-out screencap -p > "$OUT/.$1.b.png"
    cmp -s "$OUT/.$1.a.png" "$OUT/.$1.b.png" && break
  done
  mv "$OUT/.$1.b.png" "$OUT/$1.png"; rm -f "$OUT/.$1.a.png"; echo "shot $1"
}
# After a failed step: the chat again, nothing selected (Back with nothing selected would leave the chat).
sreset() { front_link settings/demo-select-chat; sleep 6; }
# sgeo <what> <with> <without> <k1> <k2> <left> [toolbar.xml]: the measurement, failing the run when it fails.
sgeo() {
  local c r
  c=$(scheck check "$OUT/$2.png" "$OUT/$3.png" "$TOP" "$BOT" "$4" "$5" "$N" "$6" "$R" "$DP" ${7:+"$OUT/$7.xml"}); r=$?
  echo "$c" | sed "s/^/selection $T $1: /"
  [ $r = 0 ] || fail "selection ($T): $1: the highlight or handles are not on the selected words ($(echo "$c" | grep FAIL | tr '\n' ';'))"
  GEO=$c
}

front_link settings/demo-select-chat; sleep 9
for fs in 13 15 20; do
  sreset
  front_link "settings/demo-select-font-$fs"; sleep 3
  T="$SEL-$fs"
  g=$(swhere "живой")
  if [ -z "$g" ]; then fail "selection ($T): the app did not say where \"живой\" is"; continue; fi
  read -r TOP BOT K N L0 L1 R <<< "${g%%|*}"; LINE=${g#*|}
  echo "selection $T: \"живой\" is word $K of $N on rows $TOP..$BOT from x $L0 ($L1 selected): $LINE"
  # 1. One word: while the finger is down, after it lifts, then Back.
  s=$(sselect "$T-a" "$TOP" "$BOT" "$K" "$N" "$L0" "$L1" "$R")
  echo "selection $T: $s"
  case "$s" in
    "selection shown: selectMode false selected 0 text живой") echo "selection: \"живой\" selected, the message selection ended" ;;
    *) fail "selection ($T): after two long-presses on \"живой\": '${s:-no text selection}'"; sshot "$T-a-2-failed"; continue ;;
  esac
  sgeo "finger down" "$T-a-1b-holding" "$T-a-1-message" "$K" "$K" "$L1"
  ssteady "$T-a-2-word"; sdump "$T-a-2-word" || echo "selection $T: no toolbar in the dump"
  n0=$(scount "selection dismissed:")
  adb shell input keyevent 4; sleep 2
  d=$(slog "selection dismissed:" "$n0")
  [ "$d" = "selection dismissed: selectMode false selected 0" ] && echo "selection: Back ended it, nothing selected" || fail "selection ($T): Back: '${d:-the text selection stayed}'"
  ssteady "$T-a-3-none"
  sgeo word "$T-a-2-word" "$T-a-3-none" "$K" "$K" "$L0" "$T-a-2-word"
  # 2. Again, then the end handle dragged past the next word, then Copy.
  EH=$(echo "$GEO" | sed -n 's/^end-handle //p')
  NX=$(echo "$GEO" | sed -n 's/^words \([^(]*\) (.*/\1/p' | tr ' ' '\n' | sed -n "$((K + 2))p" | cut -d- -f2)
  WANT=$(echo "$LINE" | python3 -c 'import sys; t = sys.stdin.read().split(); k = int(sys.argv[1]); print(t[k] + " " + t[k + 1])' "$K")
  if [ -z "$EH" ] || [ -z "$NX" ] || [ $((K + 1)) -ge "$N" ]; then fail "selection ($T): no end handle or next word to drag to"; continue; fi
  s=$(sselect "$T-b" "$TOP" "$BOT" "$K" "$N" "$L0" "$L1" "$R")
  [ "$s" = "selection shown: selectMode false selected 0 text живой" ] || { fail "selection ($T): second selection: '${s:-none}'"; sshot "$T-b-2-failed"; continue; }
  # The finger keeps its distance from the caret (EX - CX): it ends that far right of the next word's last glyph.
  read -r EX EY CX <<< "$EH"
  n0=$(scount "selection shown:")
  adb shell input swipe "$EX" "$EY" $((NX + EX - CX + DPI)) "$EY" 900; sleep 3
  s=$(slog "selection shown:" "$n0")
  case "$s" in
    "selection shown: selectMode false selected 0 text $WANT") echo "selection: the end handle dragged to \"$WANT\"" ;;
    *) fail "selection ($T): after dragging the end handle to x $NX: '${s:-nothing}', not \"$WANT\"" ;;
  esac
  ssteady "$T-b-2-dragged"
  if sdump "$T-b-2-dragged"; then
    xy=$(python3 "$HERE/ui.py" "$OUT/$T-b-2-dragged.xml" text "Copy")
    c0=$(scount "copied ")
    adb shell input tap $xy; sleep 2
    cp=$(slog "copied " "$c0" | sed 's/^copied [0-9]* chars: //')
    [ "$cp" = "$WANT" ] && echo "selection: Copy gave \"$cp\"" || fail "selection ($T): Copy gave '${cp:-nothing}', the selection shows \"$WANT\""
  else fail "selection ($T): no toolbar after the drag"; adb shell input keyevent 4; fi
  sleep 1; ssteady "$T-b-3-none"
  sgeo drag "$T-b-2-dragged" "$T-b-3-none" "$K" $((K + 1)) "$L0" "$T-b-2-dragged"
done
# A word in the card's quote at the end of the message (sus CardText), at the default size.
sreset; front_link settings/demo-select-font-15; sleep 3
T="$SEL-15-card"
FIRST=""
g=$(swhere "городе")
f=$(swhere "Orlova?")  # the card's title just above the quote: the first long-press selects the message there
[ -n "$f" ] && { read -r a b c d e _ <<< "${f%%|*}"; FIRST="$a $b $c $d $e"; }
if [ -z "$g" ]; then fail "selection ($T): the app did not say where \"городе\" is"
else
  read -r TOP BOT K N L0 L1 R <<< "${g%%|*}"; LINE=${g#*|}
  echo "selection $T: \"городе\" is word $K of $N on rows $TOP..$BOT from x $L0 ($L1 selected): $LINE"
  s=$(sselect "$T" "$TOP" "$BOT" "$K" "$N" "$L0" "$L1" "$R")
  if [ "$s" = "selection shown: selectMode false selected 0 text городе" ]; then
    echo "selection: \"городе\" selected in the card quote"
    sgeo "finger down" "$T-1b-holding" "$T-1-message" "$K" "$K" "$L1"
    ssteady "$T-2-word"; sdump "$T-2-word" || true
    adb shell input keyevent 4; sleep 2
    ssteady "$T-3-none"
    sgeo word "$T-2-word" "$T-3-none" "$K" "$K" "$L0" "$T-2-word"
  else fail "selection ($T): '${s:-no text selection}'"; sreset; fi
fi
FIRST=""
adb logcat -d -s Suslik:I | grep "selection " | tail -40

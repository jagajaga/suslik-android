# Sourced by smoke.sh for the page "chipwrap", once per width and theme ($1 = WxH, $2 = dpi, $theme).
# Inline chips at the end of a line (owner, 2026-11-25: a note chip that wrapped onto a second line left an icon-wide
# gap before it). Demo chat "Chips at the line end" (sus DemoCards.CHIP_WRAP): one paragraph per kind of chip (note,
# meeting, mail, person, workspace document, chat, inline code), each where it has to wrap, then a source chip longer
# than a line. Measured from the screenshots by chipwrap_check.py; the app only says where the reply's lines are.
# Invariants: every line starts at the text's left edge; a chip that fits a line is one pill, moved whole to the next
# line; only the long chip is split, one pill per line.
CW="capture-${1%%x*}-$theme-chipwrap"
CDP=$(python3 -c "print($2 / 160)")
python3 -c 'import PIL' 2>/dev/null || pip3 install -q --user --break-system-packages pillow >/dev/null 2>&1 || pip3 install -q --user pillow >/dev/null 2>&1 || true
cwcount() { adb logcat -d -s Suslik:I | grep -c "chipwrap where $1:" || true; }
cwlog() { adb logcat -d -s Suslik:I | grep "chipwrap where $1:" | tail -n +$(($2 + 1)) | tail -1 | sed "s/.*chipwrap where $1: //"; }
front_link settings/demo-chipwrap-chat; sleep 8
SEEN=""
for end in top bottom; do
  n0=$(cwcount "$end")
  front_link "settings/demo-chipwrap-where-$end"; sleep 7
  w=$(cwlog "$end" "$n0")
  sleep 0.5; adb exec-out screencap -p > "$OUT/$CW-$end.png"; echo "shot $CW-$end"
  if [ -z "$w" ]; then fail "chipwrap ($CW): the app did not say where the reply is ($end)"; continue; fi
  echo "chipwrap $CW $end: $w"
  c=$(python3 "$HERE/chipwrap_check.py" check "$OUT/$CW-$end.png" "$CDP" "$w"); r=$?
  echo "$c" | sed "s/^/chipwrap $CW $end: /"
  [ $r = 0 ] || fail "chipwrap ($CW $end): $(echo "$c" | grep FAIL | tr '\n' ';')"
  SEEN="$SEEN,$(echo "$c" | sed -n 's/^lines checked: \([0-9,]*\) of .*/\1/p')"
  ALL=$(echo "$c" | sed -n 's/^lines checked: .* of \([0-9]*\)$/\1/p')
done
# The two shots together show every line of the reply.
if [ -n "${ALL:-}" ]; then
  miss=$(python3 -c 'import sys; seen = {int(s) for s in sys.argv[1].split(",") if s}; print(" ".join(str(i) for i in range(int(sys.argv[2])) if i not in seen))' "$SEEN" "$ALL")
  [ -z "$miss" ] && echo "chipwrap $CW: all $ALL lines checked" || fail "chipwrap ($CW): lines $miss of the reply were on neither shot"
fi

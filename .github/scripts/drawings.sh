# Sourced by smoke.sh for the page "drawings", once per width and theme ($1 = WxH, $2 = dpi, $theme).
# Bot answers with drawings (ui/DrawingBlock, sus DemoDrawings): each demo answer from its end up to its start
# (<width>-<theme>-drawings-<name>-<n>, n counts upwards from the end), one answer caught at several points while it is
# being written, a drawing opened in the viewer, its menu. Once (1080, light): how long reading and laying out takes, and
# the frames while an answer with drawings is flung, next to those of a chat with text only.
# DRAWINGS: which answers, e.g. "moon kant" (default: all).
DR="capture-${1%%x*}-$theme-drawings"
DW=${1%%x*}; DH=${1#*x}
dsnap() { adb exec-out screencap -p > "$OUT/$1.png"; echo "shot $1"; }
dlines() { adb logcat -d -s Suslik:I | grep -c "$1" || true; }
dwait() { local i; for i in $(seq 1 "$3"); do [ "$(dlines "$1")" -gt "$2" ] && return 0; sleep 1; done; fail "drawings ($DR): no \"$1\" in $3 s"; return 1; }
for d in ${DRAWINGS:-sources hike borscht chord kant moon phen sort}; do
  front_link "settings/demo-drawing-$d"; sleep 6
  # A chat opens where it was left: to its end first.
  for _ in 1 2 3 4; do adb shell input swipe $((DW / 2)) $((DH * 72 / 100)) $((DW / 2)) $((DH * 20 / 100)) 120; sleep 0.5; done; sleep 2
  prev=""
  for n in 1 2 3 4 5 6 7 8 9; do
    adb exec-out screencap -p > "$OUT/$DR-$d-$n.png"
    cur=$(python3 -c 'import sys, zlib
from PIL import Image
i = Image.open(sys.argv[1]).convert("L"); w, h = i.size
print(zlib.crc32(i.crop((0, h * 15 // 100, w * 9 // 10, h * 80 // 100)).tobytes()))' "$OUT/$DR-$d-$n.png" 2>/dev/null || md5sum < "$OUT/$DR-$d-$n.png")
    [ "$cur" = "$prev" ] && { rm -f "$OUT/$DR-$d-$n.png"; break; }
    prev=$cur; echo "shot $DR-$d-$n"
    # Well inside: at the edge it would be the system's Back.
    adb shell input swipe $((DW / 2)) $((DH * 25 / 100)) $((DW / 2)) $((DH * 72 / 100)) 1200; sleep 2
  done
  adb shell input keyevent 4; sleep 1
done
# Being written: caught at a few points, then whole.
for p in 12 20 30 40 50 62 100; do
  front_link "settings/demo-drawing-live-moon-$p"; sleep $((6 + p / 7)); dsnap "$DR-live-$p"
  adb shell input keyevent 4; sleep 1
done
# The viewer and the menu, by real touches on the drawing that shows most.
front_link settings/demo-drawing-kant; sleep 6
n0=$(dlines "drawing where done"); front_link settings/demo-drawing-where
if dwait "drawing where done" "$n0" 10; then
  read -r dx dy dw dh < <(adb logcat -d -s Suslik:I | grep "drawing at " | tail -1 | sed 's/.*drawing at //')
  dy=$((dy + dh / 2)); [ "$dy" -lt $((DH * 25 / 100)) ] && dy=$((DH * 25 / 100)); [ "$dy" -gt $((DH * 75 / 100)) ] && dy=$((DH * 75 / 100))
  echo "drawings $DR: touching $((dx + dw / 2)) $dy"
  adb shell input swipe $((dx + dw / 2)) "$dy" $((dx + dw / 2)) "$dy" 900; sleep 2; dsnap "$DR-menu"
  adb shell input keyevent 4; sleep 1
  adb shell input tap $((dx + dw / 2)) "$dy"; sleep 4; dsnap "$DR-viewer"
  adb shell input keyevent 4; sleep 2; dsnap "$DR-after-viewer"
fi
adb shell input keyevent 4; sleep 1
# A link in a drawing (the last line of this one) opens as any link, not the viewer.
if [ "$DW-$theme" = 1080-light ]; then
  front_link settings/demo-drawing-hike; sleep 6
  for _ in 1 2 3 4; do adb shell input swipe $((DW / 2)) $((DH * 72 / 100)) $((DW / 2)) $((DH * 20 / 100)) 120; sleep 0.5; done; sleep 2
  n0=$(dlines "drawing where done"); front_link settings/demo-drawing-where
  if dwait "drawing where done" "$n0" 10; then
    read -r dx dy dw dh < <(adb logcat -d -s Suslik:I | grep "drawing at " | tail -1 | sed 's/.*drawing at //')
    adb shell input tap $((dx + dw * 55 / 100)) $((dy + dh - 26)); sleep 3; dsnap "$DR-link"
    adb shell input keyevent 4; sleep 1
  fi
  front_link settings/demo-drawing-hike; sleep 3; adb shell input keyevent 4; sleep 1
fi
if [ "$DW-$theme" = 1080-light ]; then
  n0=$(dlines "drawing bench done"); front_link settings/demo-drawing-bench; dwait "drawing bench done" "$n0" 120
  adb logcat -d -s Suslik:I | grep "drawing bench .*:" | sed 's/.*drawing bench /drawings bench /' | tee -a "$OUT/drawings.txt"
  adb logcat -d -s Suslik:I | grep "drawing laid out" | sed 's/.* on \([^:]*\):.*/\1/' | sort | uniq -c | sed 's/^/drawings laid out on thread: /' | tee -a "$OUT/drawings.txt"
  dfling() { for _ in 1 2 3 4 5 6; do adb shell input swipe $((DW / 2)) $((DH * 30 / 100)) $((DW / 2)) $((DH * 78 / 100)) 120; sleep 0.8; adb shell input swipe $((DW / 2)) $((DH * 78 / 100)) $((DW / 2)) $((DH * 30 / 100)) 120; sleep 0.8; done; }
  for p in "settings/demo-drawing-moon" "settings/demo-drawing-kant" "settings/demo-chipwrap-chat"; do
    front_link "$p"; sleep 6; dfling # once to have everything drawn
    adb shell dumpsys gfxinfo "$PKG" reset >/dev/null; dfling
    echo "drawings frames ${p##*/}: $(adb shell dumpsys gfxinfo "$PKG" | grep -E "Total frames rendered|Janky frames:|50th percentile|90th percentile|95th percentile|99th percentile" | head -6 | tr -s ' ' | tr '\n' ';')" | tee -a "$OUT/drawings.txt"
    adb shell input keyevent 4; sleep 1
  done
fi

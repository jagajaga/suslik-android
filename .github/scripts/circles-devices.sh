#!/usr/bin/env bash
# Settings > Circles > Approving devices: a tap on a device opens its "Remove device" (sourced by smoke.sh), en and ru.
for CS_LANG in en ru; do
  ru=""; [ "$CS_LANG" = ru ] && ru="-ru"
  CS="devices-${1%%x*}-$theme-$CS_LANG"
  front_link "settings/demo-circles-open-approvers$ru"; sleep 6
  dump "$OUT/.cs.xml"; xy=$(python3 "$HERE/circles_ui.py" "$OUT/.cs.xml" row "Pixel") && adb shell input tap $xy || fail "$CS: no device row"
  sleep 2; shot "$CS-remove"
  adb shell input keyevent 4; sleep 1
  # "Add a device": how the other device's code comes in, then the field it is typed in
  add=$(python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1]))[sys.argv[2]]["addDevice"])' "$HERE/core_words.json" "$CS_LANG")
  dump "$OUT/.cs.xml"; xy=$(python3 "$HERE/circles_ui.py" "$OUT/.cs.xml" row "$add") && adb shell input tap $xy || fail "$CS: no row $add"
  sleep 2; shot "$CS-add"
  adb shell input keyevent 4; sleep 1
done

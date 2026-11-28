#!/usr/bin/env bash
# Offline first (feature cache.offline; owner, 2026-11-26: "all apps must be fast and work offline with cache"), a part
# of the launch gate, sourced by smoke.sh (uses its front_link, dump, ui, shot, fail, calm, PKG, OUT). Each main
# screen is opened once with the demo's network up (the phone saves what it shows), then cold-started with the network
# down two ways: "offline" (every call fails at once, as in airplane mode) and "hang" (the server never answers; the
# calls time out after 15 s). Every screen must show its saved content at once (its "content <screen>: phone" line),
# no "Loading…" and no "nothing saved" page, and say how fresh it is with the one indicator: "Offline · updated …"
# offline, "Updating…" while the server hangs. A chat (no capsule; its subtitle says the connection) only needs its
# saved messages. Then the cold-start budget: each screen's first content from the phone within OFF_BUDGET_MS.

# page link | the screen's name in "content <name>:" | whether it has the capsule
OFF_PAGES="chats:chats:1 chat/101:chat:0 meetings:meetings:1 meeting/demo-meeting-1:recording:1 people:people:1
person/v_blake:person:1 graphs:graphs:1 memory:memory:1 notes:notes:1 note/Projects%2FNote%202.md:note:0
inbox:inbox:1 favourites:favourites:1 files:files:1 settings:settings:1 settings/connections:connections:1"
# The gate's two halves (smoke.sh: offline1 the first OFF_SPLIT pages, offline2 the rest), about the same time each:
# the first four's fill waits out its 15 s (no content line while online).
OFF_SPLIT=6
# The hanging server: the screens it checks (each waits a cold start, not the 15 s).
OFF_HANG="chats meetings graphs inbox settings"
# Cold start to first content from the phone (ms after the process started). Measured 2026-11-26 on this gate: 0.35-1.3 s,
# median 0.62 s; by hand on the same emulators while the host was loaded: 1.4-3.8 s, median 2.4 s, one 6.4 s. Any screen
# over OFF_BUDGET_MS, or the median over OFF_MEDIAN_MS, fails: a screen that waits for the network again takes the 15 s
# timeout on the hanging server.
OFF_BUDGET_MS=${OFF_BUDGET_MS:-8000}
OFF_MEDIAN_MS=${OFF_MEDIAN_MS:-4000}

off_log() { adb logcat -d -s Suslik:I 2>/dev/null; }
# Waits (up to $2 s) for "content $1: phone"; prints its ms after start.
off_content() {
  local n line
  for ((n = 0; n < $2 * 2; n++)); do
    line=$(off_log | grep -m1 "content $1: " || true)
    [ -n "$line" ] && { echo "$line"; return 0; }
    sleep 0.5
  done
  return 1
}

# offline_gate [FIRST LAST]: OFF_PAGES' entries FIRST..LAST (1-based; default all of them).
offline_gate() {
  local mode page name capsule line ms worst=0 all= first=${1:-1} last=${2:-99} i=0 pages=""
  for entry in $OFF_PAGES; do i=$((i + 1)); [ "$i" -ge "$first" ] && [ "$i" -le "$last" ] && pages="$pages $entry"; done
  echo "offline: filling the phone's copy with the network up (pages $first-$last:$(echo "$pages" | sed 's/:[^ ]*//g'))"
  front_link settings/demo-net-normal; sleep 2
  for entry in $pages; do
    IFS=: read -r page name capsule <<<"$entry"
    adb shell am force-stop $PKG; sleep 1; adb logcat -c; front_link "$page"
    line=$(off_content "$name" 15) || { echo "::warning::offline fill: no content line for $name online"; continue; }
    echo "online $name: $(echo "$line" | sed 's/.*content [a-z]*: //')"
    sleep 2 # the refresh saved
  done
  # The engine writes the chats 8 s after a change, and at once when the app leaves the screen.
  adb shell input keyevent 3; sleep 3
  for mode in offline hang; do
    front_link "settings/demo-net-$mode"; sleep 2
    off_log | grep -q "demo network: $mode" || fail "offline ($mode): the demo network did not switch"
    for entry in $pages; do
      IFS=: read -r page name capsule <<<"$entry"
      [ "$mode" = hang ] && ! printf '%s\n' $OFF_HANG | grep -qx "$name" && continue
      adb shell am force-stop $PKG; sleep 1; adb logcat -c
      front_link "$page"
      line=$(off_content "$name" 15) || { shot "offline-$mode-$name"; fail "offline ($mode): $name is blank after a cold start (no content from the phone)"; continue; }
      case "$line" in *": phone,"*) ;; *) fail "offline ($mode): $name's first content did not come from the phone: $line" ;; esac
      ms=$(echo "$line" | sed -n 's/.* \([0-9][0-9]*\) ms after start.*/\1/p')
      [ -n "$ms" ] && { echo "offline $mode $name: first content ${ms} ms after start"; all="$all $ms"; [ "$ms" -gt "$worst" ] && worst=$ms; }
      if [ -n "$ms" ] && [ "$ms" -gt "$OFF_BUDGET_MS" ]; then fail "offline ($mode): $name took ${ms} ms to its first content (budget ${OFF_BUDGET_MS} ms)"; fi
      sleep 2.5 # past the indicator's 1 s
      # Its own dump first, then the shot: the hang's "Updating…" lasts until the calls time out (15 s), and on a busy
      # emulator the shot's dump came too late for it (2026-11-28: "no Updating…" twice).
      dump "$OUT/.off.xml"; shot "offline-$mode-$name"
      if grep -qE 'text="Loading…"' "$OUT/.off.xml"; then fail "offline ($mode): $name shows Loading… over saved data"; fi
      if grep -q 'content-desc="sync problem' "$OUT/.off.xml"; then fail "offline ($mode): $name says nothing is saved"; fi
      [ "$capsule" = 1 ] || continue
      # The indicator waits a second before it says Updating (the chat list checks every second): a few more looks.
      if [ "$mode" = offline ]; then want='content-desc="sync · Offline · updated '; else want='content-desc="sync · Updating…"'; fi
      for _ in 1 2 3 4; do grep -q "$want" "$OUT/.off.xml" && break; sleep 1; dump "$OUT/.off.xml"; done
      if [ "$mode" = offline ]; then
        grep -q "$want" "$OUT/.off.xml" || fail "offline: $name has no \"Offline · updated …\""
      else
        grep -q "$want" "$OUT/.off.xml" || fail "offline (hang): $name has no \"Updating…\" while the server hangs"
      fi
    done
  done
  front_link settings/demo-net-normal; sleep 2
  local median
  median=$(printf '%s\n' $all | sort -n | awk '{a[NR]=$1} END {print NR ? a[int((NR+1)/2)] : 0}')
  echo "offline: first content from the phone: median ${median} ms (budget ${OFF_MEDIAN_MS}), worst ${worst} ms (budget ${OFF_BUDGET_MS})"
  [ "$median" -gt "$OFF_MEDIAN_MS" ] && fail "offline: the median cold start to first content is ${median} ms (budget ${OFF_MEDIAN_MS} ms)"
  return 0
}

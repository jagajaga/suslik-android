#!/usr/bin/env bash
# The Android emulator on the build server (runner "suslik-emu-runner", label suslik-emu, a build user,
# build.slice; a build on the sibling runner shares the slice and can run next to it).
#
# The server has no KVM, so this is plain software emulation (TCG). Userspace only: everything lives in
# /var/lib/build/emu, nothing needs root and nothing on the host changes. One virtual CPU on purpose: this emulator's
# TCG runs every virtual CPU on one host thread, so more of them only add scheduling and lock waits (4 boot no faster
# and got system_server killed by its watchdog), and multi-threaded TCG (-accel tcg,thread=multi) never reaches adbd.
# Measured: first boot of a new image 11 min, boot of the prepared image below 3.5 min, qemu RSS 3.8-4.6 GB.
#
#   emu-server.sh golden             builds the prepared image (once, about 20 minutes; run does it when it is missing)
#   emu-server.sh run <apk> <outdir> boots a fresh copy of it, runs smoke.sh, always stops the emulator
#   emu-server.sh stop               stops whatever is left over, unless a run holds the lock
#
# Why the image is prepared (same arm64 APK, same Android 14 google_apis image with ARM translation as the hosted runner):
#  - ro.hw_timeout_multiplier=10 scales Android's own ANR timeouts: the guest runs about 20x slower than on KVM, and with
#    the normal 5 s the system's own apps time out, get killed and restart in a loop that eats the whole CPU. An app whose
#    main thread hangs still fails the gate: no chat list on screen, and the ANR after 50 s.
#  - the Google apps nothing here uses are disabled (mail, maps, YouTube...). Google Play services stay on, as on a phone.
set -u
ROOT=/var/lib/build/emu
SDK=$ROOT/sdk
AVD=suslik
SYSIMG="system-images;android-34;google_apis;x86_64"
export HOME=/var/lib/build ANDROID_HOME=$SDK ANDROID_SDK_ROOT=$SDK ANDROID_AVD_HOME=$ROOT/avd ANDROID_EMULATOR_HOME=$ROOT/home
export TMPDIR=$ROOT/tmp ANDROID_TMP=$ROOT/tmp LD_LIBRARY_PATH=$ROOT/hostlibs/usr/lib/x86_64-linux-gnu
export PATH=$SDK/platform-tools:$SDK/emulator:$PATH
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
mkdir -p "$ANDROID_AVD_HOME" "$ANDROID_EMULATOR_HOME" "$TMPDIR"

log() { echo "[emu $(date +%H:%M:%S)] $*"; }

install_tools() {
  if [ ! -x "$SDK/emulator/emulator" ] || [ ! -d "$SDK/${SYSIMG//;//}" ] || [ ! -x "$SDK/platform-tools/adb" ]; then
    log "installing the emulator and the system image"
    mkdir -p "$SDK"; cp -r /var/lib/build/android-sdk/licenses "$SDK/"
    /var/lib/build/android-sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root="$SDK" emulator platform-tools "$SYSIMG" >/dev/null || return 1
  fi
  # X11 libraries the emulator links against even with -no-window; unpacked here, not installed on the host.
  if [ ! -e "$ROOT/hostlibs/usr/lib/x86_64-linux-gnu/libX11-xcb.so.1" ]; then
    log "unpacking the emulator's libraries"
    mkdir -p "$ROOT/debs" "$ROOT/hostlibs"
    (cd "$ROOT/debs" && apt-get download libx11-6 libx11-xcb1 libxcb1 libxau6 libxdmcp6 libbsd0 libmd0 libxext6 libxrender1 libxfixes3 libxi6 \
      libsm6 libice6 libxkbfile1 libgl1 libglvnd0 libglx0 libnuma1 libpulse0 libxcb-shm0 libxcb-xfixes0 libxcb-render0 libxcb-shape0 \
      libxcb-randr0 libxcb-sync1 libxcb-present0 libxcb-dri3-0 libxcb-glx0 libxcb-util1 libxcb-image0 libxcb-icccm4 libxcb-keysyms1 \
      libxcb-xkb1 libxkbcommon-x11-0 libxcursor1 libxrandr2 libxtst6 >/dev/null 2>&1 && for d in *.deb; do dpkg -x "$d" "$ROOT/hostlibs"; done) || return 1
  fi
}

write_avd() {
  local d=$ANDROID_AVD_HOME/$AVD.avd
  rm -rf "$d"; mkdir -p "$d"
  printf 'avd.ini.encoding=UTF-8\npath=%s\npath.rel=avd/%s.avd\ntarget=android-34\n' "$d" "$AVD" > "$ANDROID_AVD_HOME/$AVD.ini"
  # The pixel_6 profile of the hosted runner, with one CPU and less memory (hosted: 4 CPUs, 3072 MB).
  cat > "$d/config.ini" <<EOF
AvdId=$AVD
avd.ini.displayname=$AVD
abi.type=x86_64
hw.cpu.arch=x86_64
hw.cpu.ncore=1
hw.ramSize=2560
vm.heapSize=512
disk.dataPartition.size=6G
hw.lcd.density=420
hw.lcd.width=1080
hw.lcd.height=2400
hw.gpu.enabled=yes
hw.gpu.mode=swangle_indirect
hw.keyboard=yes
hw.audioInput=no
hw.audioOutput=no
hw.camera.back=none
hw.camera.front=none
hw.sensors.proximity=no
hw.gps=no
image.sysdir.1=${SYSIMG//;//}/
tag.id=google_apis
tag.display=google_apis
fastboot.forceColdBoot=yes
showDeviceFrame=no
EOF
}

# Everything of this user's emulator, including what a cancelled job left behind. Never anything else on the host.
stop_emulator() {
  timeout 15 adb -s emulator-5554 emu kill >/dev/null 2>&1
  for _ in 1 2 3 4 5 6 7 8 9 10; do pgrep -u "$(id -u)" -f "$SDK/emulator/qemu/" >/dev/null || break; sleep 2; done
  pkill -KILL -u "$(id -u)" -f "$SDK/emulator/" 2>/dev/null
  pkill -KILL -u "$(id -u)" -x netsimd 2>/dev/null
  timeout 10 adb kill-server >/dev/null 2>&1
  pkill -KILL -u "$(id -u)" -f "$SDK/platform-tools/adb" 2>/dev/null
  return 0
}

# Low priority, first in line for the kernel's OOM killer, no core dumps: builds and the rest of the host come first.
start_emulator() {
  local logfile=$1
  (
    ulimit -c 0
    echo 800 > /proc/self/oom_score_adj
    exec 9>&-
    exec nice -n 15 emulator -avd "$AVD" -no-window -gpu swangle_indirect -accel off -no-audio -no-boot-anim -no-snapshot -no-metrics \
      -camera-back none -camera-front none
  ) > "$logfile" 2>&1 &
  EMU_PID=$!
}

# Booted = the system answers, not just the property: system_server restarting keeps sys.boot_completed set.
wait_booted() {
  local limit=$1 start now
  start=$(date +%s)
  while :; do
    now=$(( $(date +%s) - start ))
    kill -0 "$EMU_PID" 2>/dev/null || { log "the emulator exited after ${now}s"; return 1; }
    [ "$now" -lt "$limit" ] || { log "no boot in ${limit}s"; return 1; }
    if [ "$(timeout 10 adb -s emulator-5554 shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] \
      && timeout 20 adb -s emulator-5554 shell pm path android 2>/dev/null | grep -q package:; then
      log "booted in ${now}s"; return 0
    fi
    sleep 10
  done
}

golden() {
  install_tools || return 1
  stop_emulator
  rm -rf "$ROOT/golden.avd"
  write_avd
  start_emulator "$ROOT/golden-boot.log"
  wait_booted 1500 || { stop_emulator; return 1; }
  timeout 30 adb root >/dev/null; sleep 5; adb wait-for-device
  sleep 120 # the first boot's background work: the settings below stick better on a calmer system
  local p
  for p in com.google.android.apps.docs com.google.android.apps.maps com.google.android.apps.messaging com.google.android.apps.photos \
    com.google.android.apps.wellbeing com.google.android.apps.youtube.music com.google.android.youtube com.google.android.calendar \
    com.google.android.contacts com.google.android.deskclock com.google.android.dialer com.google.android.gm \
    com.google.android.googlequicksearchbox com.google.android.projection.gearhead com.google.android.marvin.talkback \
    com.google.android.tts com.google.android.settings.intelligence com.google.android.feedback com.google.android.partnersetup \
    com.google.android.printservice.recommendation com.google.android.odad com.google.android.federatedcompute \
    com.google.android.ondevicepersonalization.services com.google.android.devicelockcontroller \
    com.google.android.cellbroadcastreceiver com.google.android.nearby.halfsheet com.google.android.apps.restore com.android.chrome \
    com.google.android.adservices.api com.google.android.as com.google.android.as.oss com.google.android.apps.customization.pixel \
    com.google.android.tag com.android.stk com.android.vending com.google.android.onetimeinitializer com.google.android.apps.wallpaper.nexus; do
    timeout 40 adb shell pm disable-user --user 0 "$p" >/dev/null 2>&1
  done
  adb shell "settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0
    settings put secure anr_show_background 0; settings put global hide_error_dialogs 1
    settings put global package_verifier_enable 0; settings put global verifier_verify_adb_installs 0; settings put global ota_disable_automatic_update 1
    settings put global wifi_on 0; settings put global bluetooth_on 0; settings put global ble_scan_always_enabled 0
    settings put global stay_on_while_plugged_in 7; settings put system screen_off_timeout 1800000
    settings put global system_server_watchdog_timeout_ms 600000
    echo ro.hw_timeout_multiplier=10 >> /data/local.prop; chmod 644 /data/local.prop; chown root:root /data/local.prop; sync; sync"
  stop_emulator
  cp -a "$ANDROID_AVD_HOME/$AVD.avd" "$ROOT/golden.avd"
  log "prepared image ready: $(du -sh "$ROOT/golden.avd" | cut -f1)"
}

run() {
  local apk=$1 out=$2 code
  case "$apk" in /*) ;; *) apk=$PWD/$apk ;; esac
  case "$out" in /*) ;; *) out=$PWD/$out ;; esac
  # One emulator at a time on this server, whoever asks (a job and a manual run).
  exec 9> "$ROOT/.lock"
  log "waiting for the emulator lock"
  flock -w 3000 9 || { echo "::error::another emulator run held the lock for 50 minutes"; return 1; }
  install_tools || { echo "::error::could not install the emulator"; return 1; }
  [ -d "$ROOT/golden.avd" ] || golden || { echo "::error::could not prepare the emulator image"; return 1; }
  trap 'stop_emulator' EXIT
  trap 'exit 143' TERM INT
  stop_emulator
  rm -rf "$ANDROID_AVD_HOME/$AVD.avd"; cp -a "$ROOT/golden.avd" "$ANDROID_AVD_HOME/$AVD.avd"
  printf 'avd.ini.encoding=UTF-8\npath=%s\npath.rel=avd/%s.avd\ntarget=android-34\n' "$ANDROID_AVD_HOME/$AVD.avd" "$AVD" > "$ANDROID_AVD_HOME/$AVD.ini"
  mkdir -p "$out"
  local t0; t0=$(date +%s)
  start_emulator "$out/emulator.log"
  # Once more if it dies on the way up: "stop" in a job still on the old script kills any emulator of this user, and such
  # a job can reach that step just after giving up this lock. No APK has run yet, so a second try hides nothing.
  if ! wait_booted 900; then
    stop_emulator
    start_emulator "$out/emulator.log"
    wait_booted 900 || { echo "::error::the emulator did not boot"; return 1; }
  fi
  SUSLIK_SLOW=1 bash "$HERE/smoke.sh" "$apk" "$out"; code=$?
  log "smoke exit $code after $(( $(date +%s) - t0 ))s, qemu RSS $(ps -o rss= -C qemu-system-x86_64-headless 2>/dev/null | awk '{print int($1/1024)}') MB"
  stop_emulator
  rm -f "$out/.calm.xml" "$out/.signin.xml" "$out/.fill.xml" "$out/.drw.xml"
  return "$code"
}

case "${1:-}" in
  golden) exec 9> "$ROOT/.lock"; flock -w 3000 9 || exit 1; golden ;;
  run) shift; run "$@" ;;
  # Only with the lock free: a job that gave up waiting for it (or was cancelled while waiting) must not kill the emulator
  # of the run holding it, on the other runner say. What is left behind by a dead job: its lock goes with the job's last
  # process, and the next run stops the emulator first.
  stop) exec 9> "$ROOT/.lock"; flock -n 9 || { log "another run holds the emulator lock: leaving its emulator alone"; exit 0; }; stop_emulator ;;
  *) echo "usage: emu-server.sh golden | run <apk> <outdir> | stop" >&2; exit 2 ;;
esac

# Sourced. trust_ca <ca.pem>: makes the test emulator's system trust this run's certificate authority, as a server with
# a real certificate would be trusted. Only on the emulator this job started, gone when it stops. The app is unchanged:
# it trusts the system's authorities alone.
trust_ca() {
  local h rc
  adb root >/dev/null 2>&1; sleep 2; adb wait-for-device
  [ "$(adb shell id -u | tr -d '\r')" = 0 ] || { echo "::error::no root on this emulator image"; return 1; }
  h=$(openssl x509 -in "$1" -noout -subject_hash_old) || return 1
  adb push "$1" "/data/local/tmp/$h.0" >/dev/null || return 1
  cat > "$RUNNER_TEMP/trust.sh" <<IN
set -e
S=/system/etc/security/cacerts; A=/apex/com.android.conscrypt/cacerts; T=/data/local/tmp/cacopy
rm -rf \$T; mkdir -p \$T
if [ -d \$A ]; then cp \$A/* \$T/; else cp \$S/* \$T/; fi
cp /data/local/tmp/$h.0 \$T/
mount -t tmpfs tmpfs \$S
cp \$T/* \$S/; rm -rf \$T
chown root:root \$S/*; chmod 644 \$S/*; chcon u:object_r:system_file:s0 \$S/* \$S
[ -d \$A ] || exit 0
# from Android 14 on the authorities live in a module: the same folder over it, for this shell, for each zygote (which
# every app started later copies) and for the apps already running
mount --bind \$S \$A
for z in \$(pidof zygote64) \$(pidof zygote); do
  nsenter --mount=/proc/\$z/ns/mnt -- /system/bin/mount --bind \$S \$A
  for p in \$(ps -o PID= -P \$z); do nsenter --mount=/proc/\$p/ns/mnt -- /system/bin/mount --bind \$S \$A 2>/dev/null || true; done
done
IN
  adb push "$RUNNER_TEMP/trust.sh" /data/local/tmp/trust.sh >/dev/null
  adb shell sh /data/local/tmp/trust.sh; rc=$?
  adb shell ls "/apex/com.android.conscrypt/cacerts/$h.0" >/dev/null 2>&1 || rc=1
  echo "authority in the system's store: $([ $rc = 0 ] && echo yes || echo no)"
  return $rc
}

#!/usr/bin/env bash
# One-time setup of a dedicated Suslik build server (Ubuntu 24.04+,
# >= 8 cores, 32 GB RAM, 150 GB disk).
#
#   sudo RUNNER_TOKEN=<token from: gh api -X POST repos/jagajaga/suslik-android/actions/runners/registration-token -q .token> \
#     bash setup-builder.sh
#
# Then set the repository variable USE_BUILDER=true (gh variable set USE_BUILDER -b true -R jagajaga/suslik-android)
# and pushes build on this machine (.github/workflows/android-builder.yml) instead of GitHub's runners.
set -euo pipefail
: "${RUNNER_TOKEN:?set RUNNER_TOKEN}"
USER_NAME=builder
SDK=/opt/android-sdk
NDK_VERSION=$(curl -fsSL https://raw.githubusercontent.com/jagajaga/suslik-android/spike/version.properties 2>/dev/null | sed -n 's/^version.ndk_primary=//p' || true)

apt-get update -qq
apt-get install -y -qq curl unzip git ccache python3 build-essential >/dev/null
# JDK 25 (Temurin)
if ! command -v java >/dev/null || ! java -version 2>&1 | grep -q '"25'; then
  mkdir -p /opt/jdk && curl -fsSL "https://api.adoptium.net/v3/binary/latest/25/ga/linux/x64/jdk/hotspot/normal/eclipse" | tar -xz -C /opt/jdk --strip-components=1
  ln -sf /opt/jdk/bin/* /usr/local/bin/
fi
id -u $USER_NAME >/dev/null 2>&1 || useradd -m -s /bin/bash $USER_NAME

# Android SDK (packages are installed on demand by the workflow; NDK pre-fetched here)
mkdir -p $SDK/cmdline-tools && chown -R $USER_NAME $SDK
if [ ! -x $SDK/cmdline-tools/latest/bin/sdkmanager ]; then
  curl -fsSL -o /tmp/clt.zip https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip
  sudo -u $USER_NAME unzip -q /tmp/clt.zip -d $SDK/cmdline-tools && sudo -u $USER_NAME mv $SDK/cmdline-tools/cmdline-tools $SDK/cmdline-tools/latest
fi
yes | sudo -u $USER_NAME $SDK/cmdline-tools/latest/bin/sdkmanager --licenses >/dev/null || true
[ -n "$NDK_VERSION" ] && sudo -u $USER_NAME $SDK/cmdline-tools/latest/bin/sdkmanager --install "ndk;$NDK_VERSION" >/dev/null

# Warm Gradle: daemon kept alive between jobs, build cache + configuration cache on local disk
sudo -u $USER_NAME mkdir -p /home/$USER_NAME/.gradle
cat > /home/$USER_NAME/.gradle/gradle.properties <<'PROPS'
org.gradle.daemon=true
org.gradle.daemon.idletimeout=86400000
org.gradle.caching=true
org.gradle.configuration-cache=true
org.gradle.parallel=true
org.gradle.jvmargs=-Xmx12G -Dkotlin.daemon.jvm.options="-Xmx8G" -Dfile.encoding=UTF-8
PROPS
chown $USER_NAME /home/$USER_NAME/.gradle/gradle.properties
sudo -u $USER_NAME ccache -M 5G >/dev/null

# GitHub Actions runner, labels self-hosted + suslik-builder, as a service
RUNNER_DIR=/home/$USER_NAME/actions-runner
if [ ! -f $RUNNER_DIR/.runner ]; then
  sudo -u $USER_NAME mkdir -p $RUNNER_DIR
  V=$(curl -fsSL https://api.github.com/repos/actions/runner/releases/latest | python3 -c 'import json,sys; print(json.load(sys.stdin)["tag_name"][1:])')
  curl -fsSL "https://github.com/actions/runner/releases/download/v$V/actions-runner-linux-x64-$V.tar.gz" | sudo -u $USER_NAME tar -xz -C $RUNNER_DIR
  sudo -u $USER_NAME bash -c "cd $RUNNER_DIR && ./config.sh --unattended --url https://github.com/jagajaga/suslik-android --token $RUNNER_TOKEN --labels suslik-builder --name suslik-builder --work _work"
  (cd $RUNNER_DIR && ./svc.sh install $USER_NAME && ./svc.sh start)
fi
echo "ANDROID_HOME=$SDK" >> /etc/environment
echo "builder ready: set repo variable USE_BUILDER=true to route builds here"

#!/usr/bin/env bash
# One-time setup of the Linux CI build server for Android builds (x86_64 Ubuntu, the runners run as one user in a
# memory-capped slice). Runs as the runners' user,
# everything under that user's home; no sudo.
#
#   bash .github/builder/setup-builder-linux.sh
#
# Copy the repo's .github/builder/ and version.properties to the machine first (the script reads the pinned versions
# from ../../version.properties). Safe to re-run: every step skips what is already there.
#
# Layout (the paths are also in .github/workflows/android-builder.yml):
#   ~/suslik-android-build/jdk      Temurin JDK 25 (JAVA_HOME)
#   ~/suslik-android-build/sdk      Android SDK: cmdline-tools, platform, build-tools, NDK, CMake (ANDROID_HOME)
#   ~/suslik-android-build/ccache   ccache binary and its cache (10 GB)
#   ~/suslik-android-build/gradle   GRADLE_USER_HOME (the workflow writes its gradle.properties): build cache, daemons
#   ~/suslik-android-build/ws/<n>   the persistent checkouts (incremental builds), one per build slot; a build takes
#                                   the free slot that last built its branch (.github/builder/workspace.sh)
# The runners themselves are the repository's runners on that machine (label suslik-linux, ~/runners/suslik-android-<n>, systemd
# one unit each); the builder needs no runner of its own.
set -euo pipefail
[ "$(uname -s)/$(uname -m)" = Linux/x86_64 ] || { echo "setup-builder-linux: for an x86_64 Linux machine" >&2; exit 1; }
[ "$(id -u)" != 0 ] || { echo "setup-builder-linux: run as the runners' user, not root" >&2; exit 1; }

PROPS=$(cd "$(dirname "$0")/../.." && pwd)/version.properties
[ -f "$PROPS" ] || { echo "setup-builder-linux: no $PROPS" >&2; exit 1; }
prop() { sed -n "s/^$1=//p" "$PROPS"; }
NDK=$(prop version.ndk_primary); CMAKE=$(prop version.cmake); PLATFORM=$(prop version.sdk_package)
BUILD_TOOLS=$(prop version.build_tools); CLT=$(prop version.cmdline_tools)

ROOT=$HOME/suslik-android-build
SDK=$ROOT/sdk
mkdir -p "$ROOT"/{jdk,sdk,ccache,gradle,tmp,ws}
dl() { curl -fL --retry 3 -sS -o "$2" "$1"; }

# JDK 25 (Temurin), as the build's Java toolchain asks (buildSrc: JavaLanguageVersion.of(25)).
if ! "$ROOT/jdk/bin/java" -version 2>&1 | grep -q '"25'; then
  rm -rf "$ROOT/jdk" && mkdir -p "$ROOT/jdk"
  dl "https://api.adoptium.net/v3/binary/latest/25/ga/linux/x64/jdk/hotspot/normal/eclipse" "$ROOT/tmp/jdk.tar.gz"
  tar -xzf "$ROOT/tmp/jdk.tar.gz" -C "$ROOT/jdk" --strip-components=1 && rm "$ROOT/tmp/jdk.tar.gz"
fi
export JAVA_HOME=$ROOT/jdk

# Android cmdline-tools: the build pinned in version.properties (only sdkmanager comes from it).
SDKM=$SDK/cmdline-tools/latest/bin/sdkmanager
if [ ! -x "$SDKM" ]; then
  url=https://dl.google.com/android/repository/commandlinetools-linux-${CLT}_latest.zip
  if ! curl -fsIo /dev/null "$url"; then
    clt=$(curl -fsS https://dl.google.com/android/repository/repository2-3.xml | grep -o 'commandlinetools-linux-[0-9]*_latest.zip' | sort -t- -k3 -n | tail -1)
    url=https://dl.google.com/android/repository/$clt
  fi
  dl "$url" "$ROOT/tmp/clt.zip"
  rm -rf "$SDK/cmdline-tools" && mkdir -p "$SDK/cmdline-tools"
  unzip -q "$ROOT/tmp/clt.zip" -d "$SDK/cmdline-tools" && mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
  rm "$ROOT/tmp/clt.zip"
fi
yes | "$SDKM" --sdk_root="$SDK" --licenses >/dev/null || true
"$SDKM" --sdk_root="$SDK" --install platform-tools "platforms;$PLATFORM" "build-tools;$BUILD_TOOLS" "ndk;$NDK" "cmake;$CMAKE" >/dev/null

# ccache (native code): the upstream static binary, no apt needed.
if [ ! -x "$ROOT/ccache/bin/ccache" ]; then
  v=$(curl -fsS https://api.github.com/repos/ccache/ccache/releases/latest | python3 -c 'import json,sys; print(json.load(sys.stdin)["tag_name"][1:])')
  dl "https://github.com/ccache/ccache/releases/download/v$v/ccache-$v-linux-x86_64-musl-static.tar.xz" "$ROOT/tmp/ccache.tar.xz"
  mkdir -p "$ROOT/ccache/bin" && tar -xJf "$ROOT/tmp/ccache.tar.xz" -C "$ROOT/tmp" && mv "$ROOT/tmp/ccache-$v-linux-x86_64-musl-static/ccache" "$ROOT/ccache/bin/"
  rm -rf "$ROOT/tmp/ccache.tar.xz" "$ROOT/tmp/ccache-$v-linux-x86_64-musl-static"
fi
CCACHE_DIR=$ROOT/ccache/cache "$ROOT/ccache/bin/ccache" -M 10G >/dev/null

echo "Linux Android builder ready (JDK $("$JAVA_HOME/bin/java" -version 2>&1 | head -1), NDK $NDK, ccache $("$ROOT/ccache/bin/ccache" --version | head -1))"

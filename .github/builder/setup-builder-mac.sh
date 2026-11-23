#!/usr/bin/env bash
# One-time setup of the Mac build server for Android builds (Apple silicon).
# Runs as the runner's user, everything under that user's home; sudo only to install the launchd daemon.
#
#   RUNNER_TOKEN=<from this repo: gh api -X POST repos/jagajaga/suslik-android/actions/runners/registration-token -q .token> \
#     bash .github/builder/setup-builder-mac.sh
#
# Copy the repo's .github/builder/ and version.properties to the Mac first (the script reads the pinned versions
# from ../../version.properties). Safe to re-run: every step skips what is already there; without RUNNER_TOKEN it
# only (re)installs the toolchain.
#
# Layout (the paths are also in .github/workflows/android-builder.yml):
#   ~/suslik-android-build/jdk      Temurin JDK 25 (JAVA_HOME = jdk/Contents/Home)
#   ~/suslik-android-build/sdk      Android SDK: cmdline-tools, platform, build-tools, NDK, CMake (ANDROID_HOME)
#   ~/suslik-android-build/ccache   ccache binary and its cache (5 GB)
#   ~/suslik-android-build/gradle   GRADLE_USER_HOME (the workflow writes its gradle.properties)
#   ~/actions-runner-android        GitHub runner "suslik-mac-android", labels self-hosted, macOS, ARM64, suslik-builder-mac;
#                                   launchd daemon me.jagajaga.suslik-android-runner (log: launchd.log in that dir);
#                                   its _work/suslik-android/suslik-android is the persistent checkout (incremental builds)
# Kept apart from ~/actions-runner (suslik-mac's runner, daemon me.jagajaga.suslik-mac-runner): a personal
# account's runner serves one repository, so each repo has its own.
#
# Then set the repository variable USE_BUILDER=true (gh variable set USE_BUILDER -b true -R jagajaga/suslik-android):
# pushes build on this machine (android-builder.yml) instead of GitHub's runners (ci.yml's "APK (GitHub's runners)").
set -euo pipefail
[ "$(uname -s)/$(uname -m)" = Darwin/arm64 ] || { echo "setup-builder-mac: for an Apple silicon Mac" >&2; exit 1; }
[ "$(id -u)" != 0 ] || { echo "setup-builder-mac: run as the runner's user, not root" >&2; exit 1; }

PROPS=$(cd "$(dirname "$0")/../.." && pwd)/version.properties
[ -f "$PROPS" ] || { echo "setup-builder-mac: no $PROPS" >&2; exit 1; }
prop() { sed -n "s/^$1=//p" "$PROPS"; }
NDK=$(prop version.ndk_primary); CMAKE=$(prop version.cmake); PLATFORM=$(prop version.sdk_package)
BUILD_TOOLS=$(prop version.build_tools); CLT=$(prop version.cmdline_tools)

ROOT=$HOME/suslik-android-build
SDK=$ROOT/sdk
RUNNER_DIR=$HOME/actions-runner-android
RUNNER_NAME=suslik-mac-android
LABELS=macOS,ARM64,suslik-builder-mac   # config.sh adds self-hosted
DAEMON=me.jagajaga.suslik-android-runner
mkdir -p "$ROOT"/{jdk,sdk,ccache,gradle,tmp}
dl() { curl -fL --retry 3 -sS -o "$2" "$1"; }

# Rosetta: for any x86_64-only host tool (the NDK's prebuilt dir is darwin-x86_64; most of it is universal).
arch -x86_64 /usr/bin/true 2>/dev/null || sudo softwareupdate --install-rosetta --agree-to-license

# JDK 25 (Temurin), as the build's Java toolchain asks (buildSrc: JavaLanguageVersion.of(25)).
if ! "$ROOT/jdk/Contents/Home/bin/java" -version 2>&1 | grep -q '"25'; then
  rm -rf "$ROOT/jdk" && mkdir -p "$ROOT/jdk"
  dl "https://api.adoptium.net/v3/binary/latest/25/ga/mac/aarch64/jdk/hotspot/normal/eclipse" "$ROOT/tmp/jdk.tar.gz"
  tar -xzf "$ROOT/tmp/jdk.tar.gz" -C "$ROOT/jdk" --strip-components=1 && rm "$ROOT/tmp/jdk.tar.gz"
fi
export JAVA_HOME=$ROOT/jdk/Contents/Home

# Android cmdline-tools: the build pinned in version.properties, or (Google does not publish every build for
# the Mac) the newest Mac build; only sdkmanager comes from it, nothing that goes into the APK.
SDKM=$SDK/cmdline-tools/latest/bin/sdkmanager
if [ ! -x "$SDKM" ]; then
  url=https://dl.google.com/android/repository/commandlinetools-mac-${CLT}_latest.zip
  if ! curl -fsIo /dev/null "$url"; then
    clt=$(curl -fsS https://dl.google.com/android/repository/repository2-3.xml | grep -o 'commandlinetools-mac-[0-9]*_latest.zip' | sort -t- -k3 -n | tail -1)
    url=https://dl.google.com/android/repository/$clt
  fi
  dl "$url" "$ROOT/tmp/clt.zip"
  rm -rf "$SDK/cmdline-tools" && mkdir -p "$SDK/cmdline-tools"
  unzip -q "$ROOT/tmp/clt.zip" -d "$SDK/cmdline-tools" && mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
  rm "$ROOT/tmp/clt.zip"
fi
yes | "$SDKM" --sdk_root="$SDK" --licenses >/dev/null || true
"$SDKM" --sdk_root="$SDK" --install platform-tools "platforms;$PLATFORM" "build-tools;$BUILD_TOOLS" "ndk;$NDK" "cmake;$CMAKE" >/dev/null

# ccache (native code): the upstream universal binary, no Homebrew needed.
if [ ! -x "$ROOT/ccache/bin/ccache" ]; then
  v=$(curl -fsS https://api.github.com/repos/ccache/ccache/releases/latest | python3 -c 'import json,sys; print(json.load(sys.stdin)["tag_name"][1:])')
  dl "https://github.com/ccache/ccache/releases/download/v$v/ccache-$v-darwin.tar.gz" "$ROOT/tmp/ccache.tar.gz"
  mkdir -p "$ROOT/ccache/bin" && tar -xzf "$ROOT/tmp/ccache.tar.gz" -C "$ROOT/tmp" && mv "$ROOT/tmp/ccache-$v-darwin/ccache" "$ROOT/ccache/bin/"
  rm -rf "$ROOT/tmp/ccache.tar.gz" "$ROOT/tmp/ccache-$v-darwin"
fi
CCACHE_DIR=$ROOT/ccache/cache "$ROOT/ccache/bin/ccache" -M 5G >/dev/null

# GitHub Actions runner as a launchd daemon (starts at boot, no login session needed).
if [ -n "${RUNNER_TOKEN:-}" ] && [ ! -f "$RUNNER_DIR/.runner" ]; then
  mkdir -p "$RUNNER_DIR"
  v=$(curl -fsS https://api.github.com/repos/actions/runner/releases/latest | python3 -c 'import json,sys; print(json.load(sys.stdin)["tag_name"][1:])')
  curl -fsSL "https://github.com/actions/runner/releases/download/v$v/actions-runner-osx-arm64-$v.tar.gz" | tar -xz -C "$RUNNER_DIR"
  (cd "$RUNNER_DIR" && ./config.sh --unattended --url https://github.com/jagajaga/suslik-android --token "$RUNNER_TOKEN" \
    --name "$RUNNER_NAME" --labels "$LABELS" --work _work --replace)
fi
if [ -f "$RUNNER_DIR/.runner" ]; then
  plist=/Library/LaunchDaemons/$DAEMON.plist
  sudo tee "$plist" >/dev/null <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>Label</key><string>$DAEMON</string>
<key>ProgramArguments</key><array><string>$RUNNER_DIR/run.sh</string></array>
<key>UserName</key><string>$(id -un)</string>
<key>WorkingDirectory</key><string>$RUNNER_DIR</string>
<key>EnvironmentVariables</key><dict><key>HOME</key><string>$HOME</string><key>PATH</key><string>/run/current-system/sw/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin</string></dict>
<key>RunAtLoad</key><true/>
<key>KeepAlive</key><true/>
<key>ProcessType</key><string>Standard</string>
<key>StandardOutPath</key><string>$RUNNER_DIR/launchd.log</string>
<key>StandardErrorPath</key><string>$RUNNER_DIR/launchd.log</string>
</dict></plist>
PLIST
  sudo chown root:wheel "$plist" && sudo chmod 644 "$plist"
  sudo launchctl bootout "system/$DAEMON" 2>/dev/null || true
  sudo launchctl bootstrap system "$plist"
fi
echo "Mac Android builder ready (JDK $("$JAVA_HOME/bin/java" -version 2>&1 | head -1), NDK $NDK, runner $RUNNER_NAME / $DAEMON)"

#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# The :sus engine's unit tests without Gradle or the Android SDK: plain javac and JUnit, the tests split over
# SHARDS JVMs side by side (scripts/EngineTestShard.java). CI's "Engine unit tests" runs exactly this.
#
#   scripts/engine-tests.sh --fetch DIR          download the test jars into DIR
#   JARS=DIR scripts/engine-tests.sh [Class...]  compile and run (default: every *Test class)
#
# SHARDS (default 6): JVMs at once; most of the suite's time is waiting, so more than the cores is fine.
# OUT (default a temporary directory): classes and one log per shard. JAVA_HOME's javac/java if set.
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)

if [ "${1:-}" = "--fetch" ]; then
  mkdir -p "$2" && cd "$2"
  m=https://repo1.maven.org/maven2
  for u in $m/junit/junit/4.13.2/junit-4.13.2.jar \
           $m/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar \
           $m/org/json/json/20250517/json-20250517.jar \
           https://dl.google.com/android/maven2/androidx/annotation/annotation-jvm/1.9.1/annotation-jvm-1.9.1.jar \
           $m/com/squareup/okhttp3/okhttp-jvm/5.5.0/okhttp-jvm-5.5.0.jar \
           $m/com/squareup/okio/okio-jvm/3.16.0/okio-jvm-3.16.0.jar \
           $m/org/jetbrains/kotlin/kotlin-stdlib/2.2.0/kotlin-stdlib-2.2.0.jar \
           $m/com/ibm/icu/icu4j/79.1/icu4j-79.1.jar \
           $m/org/bouncycastle/bcprov-jdk18on/1.83/bcprov-jdk18on-1.83.jar; do
    [ -f "$(basename "$u")" ] || curl -fsSLO --retry 3 "$u"
  done
  exit 0
fi

: "${JARS:?JARS=directory of the test jars (scripts/engine-tests.sh --fetch DIR)}"
SHARDS=${SHARDS:-6}
OUT=${OUT:-$(mktemp -d)}
bin=${JAVA_HOME:+$JAVA_HOME/bin/}
CP=$(ls "$JARS"/*.jar | tr '\n' ':')
mkdir -p "$OUT/tdapi" "$OUT/main" "$OUT/test" "$OUT/runner"
start=$(date +%s)
# TdApi is one 160k-line file and changes rarely: compiled once per OUT.
stamp=$(cat "$ROOT"/tdlib/src/main/java/org/drinkless/tdlib/*.java | cksum | cut -d' ' -f1)
if [ "$(cat "$OUT/tdapi/.stamp" 2>/dev/null)" != "$stamp" ]; then
  rm -rf "$OUT/tdapi" && mkdir -p "$OUT/tdapi"
  "${bin}javac" -nowarn -J-Xmx3g -cp "$CP" -d "$OUT/tdapi" "$ROOT"/tdlib/src/main/java/org/drinkless/tdlib/*.java
  echo "$stamp" > "$OUT/tdapi/.stamp"
fi
rm -rf "$OUT/main" "$OUT/test" && mkdir -p "$OUT/main" "$OUT/test"
# meetingsync-core's plain Java (pure rules, e.g. UploadOwner) is compiled with the engine so its tests run here too.
"${bin}javac" -nowarn -d "$OUT/main" -cp "$OUT/tdapi:$CP" $(find "$ROOT/sus/src/main/java" "$ROOT/meetingsync/core/src/main/java" -name '*.java')
"${bin}javac" -nowarn -d "$OUT/test" -cp "$OUT/main:$OUT/tdapi:$CP" $(find "$ROOT/sus/src/test/java" -name '*.java')
"${bin}javac" -nowarn -d "$OUT/runner" -cp "$CP" "$ROOT/scripts/EngineTestShard.java"
echo "compiled in $(( $(date +%s) - start ))s"

if [ $# -gt 0 ]; then TESTS="$*"; else
  TESTS=$(cd "$OUT/test" && find . -name '*Test.class' | sed 's#^\./##; s#\.class$##; s#/#.#g' | sort)
fi
# From sus/, as Gradle runs them: some tests read sources by module-relative paths. Each shard has its own
# java.io.tmpdir: the demo server keeps its files in a fixed directory there (FakeBackend.serverDir).
cd "$ROOT/sus"
i=1
while [ "$i" -le "$SHARDS" ]; do
  mkdir -p "$OUT/tmp-$i"
  # shellcheck disable=SC2086
  "${bin}java" -Djava.io.tmpdir="$OUT/tmp-$i" -cp "$OUT/runner:$OUT/test:src/test/resources:$OUT/main:src/main/resources:$OUT/tdapi:$CP" \
    EngineTestShard "$i" "$SHARDS" $TESTS > "$OUT/shard-$i.log" 2>&1 &
  eval "pid_$i=$!"
  i=$((i + 1))
done
failed=0
i=1
while [ "$i" -le "$SHARDS" ]; do
  if ! wait "$(eval echo "\$pid_$i")"; then
    failed=1
    echo "::group::shard $i failed: its whole log"
    cat "$OUT/shard-$i.log"
    echo "::endgroup::"
  fi
  i=$((i + 1))
done
for i in $(seq 1 "$SHARDS"); do grep -h '^shard ' "$OUT/shard-$i.log" || echo "shard $i: no summary (crashed?)"; done
for i in $(seq 1 "$SHARDS"); do sed -n '/^shard /,$p' "$OUT/shard-$i.log" | grep -v '^shard ' || true; done
echo "engine tests: $(( $(date +%s) - start ))s in all"
exit "$failed"

#!/usr/bin/env bash
# Guard: Suslik's screens are built from Telegram X's own components (docs/ARCHITECTURE.md, "Native screens").
# Fails when Compose or meeting-sync's Compose module comes back, when Suslik code builds its own list adapter
# (rows must be Telegram X's ListItem rows through SettingsAdapter), its own toolbar/header, or a custom View
# that is not on the reviewed list in scripts/native-views.txt.
#   scripts/check-native.sh            check the sources and build files
#   scripts/check-native.sh <apk>      also check the APK's classes (needs dexdump from build-tools)
# Run by the build server before Gradle and by CI; exits non-zero with ::error:: lines.
set -u
cd "$(dirname "$0")/.."
SRC=app/src/main/java/me/jagajaga
fail=0
err() { echo "::error::$1"; fail=1; }

# 1. Compose: no sources, no plugin, no dependencies, no meetingsync-ui.
if hits=$(grep -rnE '^import androidx\.compose|androidx\.activity\.compose|^import me\.jagajaga\.meetingsync\.ui\b' app/src/main/java 2>/dev/null) && [ -n "$hits" ]; then
  err "Compose is back in the app sources (Telegram X components only):"; echo "$hits" | head -20
fi
if grep -nE 'kotlin\.plugin\.compose|compose\.(bom|ui|material|icons)|navigation\.compose|lifecycle\.runtime\.compose|activity\.compose|meetingsync-ui' app/build.gradle.kts; then
  err "app/build.gradle.kts brings Compose or :meetingsync-ui back"
fi
if grep -nE '"?:meetingsync-ui"?' settings.gradle.kts; then
  err "settings.gradle.kts includes :meetingsync-ui again"
fi

# 2. Rows and headers: Telegram X's, not hand-made.
if hits=$(grep -rnE '(: *RecyclerView\.Adapter<|extends RecyclerView\.Adapter<|: *ListAdapter<|extends ListAdapter<|: *BaseAdapter\(|extends BaseAdapter\b)' "$SRC" 2>/dev/null) && [ -n "$hits" ]; then
  err "own list adapter in Suslik code: rows are ListItem rows through Telegram X's SettingsAdapter:"; echo "$hits"
fi
if hits=$(grep -rnE '(androidx\.appcompat\.widget\.Toolbar|android\.widget\.Toolbar|ActionBar\b|: *HeaderView\(|extends HeaderView\b)' "$SRC" 2>/dev/null) && [ -n "$hits" ]; then
  err "own toolbar/header in Suslik code: use the controller's HeaderView (getName, DoubleHeaderView, menus):"; echo "$hits"
fi
# Profile-style pages (person, recording): one component, ui/SusProfilePager.kt. A third big header fails here.
if hits=$(grep -rnE '(ComplexHeaderView\(|ComplexRecyclerView\(|override fun getMaximumHeaderHeight|: *ViewPagerController<|ViewPagerHeaderView(Compact)?\()' "$SRC" 2>/dev/null | grep -v '/ui/SusProfilePager.kt:') && [ -n "$hits" ]; then
  err "own profile header / tab pager in Suslik code: extend ui/SusProfilePager (the person and recording pages do):"; echo "$hits"
fi
# Custom View classes: only the reviewed ones.
allowed=$(grep -vE '^\s*(#|$)' scripts/native-views.txt | awk '{print $1}')
while IFS= read -r line; do
  [ -z "$line" ] && continue
  file=${line%%:*}
  name=$(echo "$line" | sed -nE 's/.*class ([A-Za-z0-9_]+).*/\1/p')
  [ -z "$name" ] && continue
  echo "$allowed" | grep -qx "$name" || err "custom View $name ($file) is not in scripts/native-views.txt: use a Telegram X row/view, or add it there with the reason it has to exist"
done < <(grep -rnE 'class [A-Za-z0-9_]+(\([^)]*\))? *(: *|extends +)(android\.view\.)?(View|ViewGroup|TextView|ImageView|LinearLayout|FrameLayout|RelativeLayout|FrameLayoutFix)\b' "$SRC" 2>/dev/null)

# 3. The APK itself.
if [ $# -ge 1 ] && [ -f "$1" ]; then
  DEXDUMP=${DEXDUMP:-$(ls -d "${ANDROID_HOME:-/nonexistent}"/build-tools/*/dexdump 2>/dev/null | sort -V | tail -1)}
  if [ -n "$DEXDUMP" ]; then
    tmp=$(mktemp -d); (cd "$tmp" && unzip -q "$OLDPWD/$1" 'classes*.dex')
    found=$(for f in "$tmp"/classes*.dex; do "$DEXDUMP" "$f" 2>/dev/null | sed -nE "s/^ *Class descriptor *: 'L((androidx\/compose\/|me\/jagajaga\/meetingsync\/ui\/)[^;]*);'/\1/p"; done)
    rm -rf "$tmp"
    # AndroidX libraries (collection, lifecycle) carry Compose's stability annotations; those are not Compose.
    found=$(echo "$found" | grep -vE '^androidx/compose/runtime/(Immutable|Stable|StableMarker|annotation/.*)$' | grep . || true)
    if [ -n "$found" ]; then
      err "the APK contains $(echo "$found" | wc -l) Compose / meetingsync-ui classes:"; echo "$found" | head -20
    fi
  else
    echo "check-native: no dexdump, APK classes not checked"
  fi
fi

[ $fail -eq 0 ] && echo "check-native: ok (Telegram X components only, no Compose)"
exit $fail

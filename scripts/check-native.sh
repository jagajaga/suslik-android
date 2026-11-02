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

# Navigation (ui/SusNavigation.kt): top-level sections get the menu button from SusDrawer.openSection, never by
# hard-coding it (a hard-coded menu button had no side menu behind it); swipe-back is decided by SusNavigation
# (conversations only, list pinned by SusNavigationTest), so Telegram X's gesture/back hooks must keep asking it.
if hits=$(grep -rnE 'BackHeaderButton\.TYPE_MENU' "$SRC" 2>/dev/null) && [ -n "$hits" ]; then
  err "Suslik code hard-codes the menu button: open the section with SusDrawer.openSection (it marks it top-level):"; echo "$hits"
fi
NAVD=app/src/main/java/org/thunderdog/challegram/navigation
[ "$(grep -c 'suslikSwipe(' $NAVD/NavigationGestureController.java)" -ge 3 ] || err "NavigationGestureController no longer asks SusNavigation (suslikSwipe) before swiping back"
grep -q 'isSuslikTopLevel()' $NAVD/HeaderView.java || err "HeaderView no longer gives top-level sections the menu button"
grep -q 'isSuslikTopLevel()' $NAVD/NavigationController.java || err "Back on a top-level section no longer opens the side menu (NavigationController)"

# 4. Liquid glass (design/mockups/liquid): one component, ui/glass/ (Glass, GlassDrawable, GlassBackdrop, GlassPress).
# Blur, backdrop copies and soft glass-looking surfaces built anywhere else are hand-rolled glass: no dither, no opaque
# fallback (battery saver, low RAM, slow frames, the Interface switch), no single look. Fails on them.
GLASS=app/src/main/java/me/jagajaga/suslik/ui/glass/
if hits=$(grep -rnE 'RenderEffect|createBlurEffect|setRenderEffect|PixelCopy|BlurMaskFilter|new RenderNode|RenderNode\(' app/src/main/java 2>/dev/null | grep -v "^$GLASS") && [ -n "$hits" ]; then
  err "blur outside the shared glass component: use GlassBackdrop (ui/glass/), one live blur at a time:"; echo "$hits"
fi
if hits=$(grep -rnE 'GradientDrawable|RadialGradient|LinearGradient|SweepGradient|setShadowLayer|setOutlineSpotShadowColor' "$SRC" 2>/dev/null | grep -v "^$GLASS" | grep -v '/ui/SusTableController.java:.*GradientDrawable') && [ -n "$hits" ]; then
  err "glass-looking drawing in Suslik code (gradients, soft shadows): use GlassDrawable (ui/glass/):"; echo "$hits"
fi
if hits=$(grep -rnE '(class|object) [A-Za-z0-9_]*Glass[A-Za-z0-9_]*' app/src/main/java 2>/dev/null | grep -v "^$GLASS") && [ -n "$hits" ]; then
  err "a glass class outside ui/glass/: glass is GlassDrawable, GlassBackdrop and GlassPress only:"; echo "$hits"
fi
# Cards: one decoration (GlassCards). A list decoration or rounded background of Suslik's own is a second card style
# (allowed: SusChipsView chips, SusThinkingDecoration's live "thinking" pill in a chat: not list sections).
if hits=$(grep -rnE 'ItemDecoration\(\)|extends RecyclerView\.ItemDecoration|drawRoundRect' "$SRC" 2>/dev/null | grep -v "^$GLASS" | grep -v '/ui/SusChipsView.kt:' | grep -v '/ui/SusThinkingDecoration.kt:') && [ -n "$hits" ]; then
  err "own card / list decoration in Suslik code: sections are GlassCards (ui/glass/), attached by RecyclerViewController and SusProfilePager:"; echo "$hits"
fi
grep -q 'GlassCards.attach' app/src/main/java/org/thunderdog/challegram/ui/RecyclerViewController.java || err "Telegram X lists no longer get the shared rounded cards (RecyclerViewController → GlassCards)"
# The Telegram X components glass hooks into must keep asking the shared component.
TGX=app/src/main/java/org/thunderdog/challegram
grep -q 'GlassDrawable.circleSelector' $TGX/theme/Theme.java || err "Theme.circleSelector no longer builds glass circle buttons (GlassDrawable.circleSelector)"
grep -q 'GlassDrawable.headerButton()' $TGX/navigation/HeaderButton.java || err "HeaderButton no longer draws the round glass button"
grep -q 'setSuslikGlassThumb' app/src/main/java/me/jagajaga/suslik/ui/SusProfilePager.kt || err "SusProfilePager no longer has glass pill tabs"
grep -q 'GlassBackdrop.Snapshot' $TGX/navigation/DrawerController.java || err "DrawerController is no longer a glass panel"
grep -q 'glassBlur.drawBar' $TGX/navigation/HeaderFilling.java || err "the header is no longer the frosted glass bar (HeaderFilling → GlassLiveBlur)"
grep -q 'Glass.outlineAlpha' $TGX/tool/Views.java || err "circle buttons keep Telegram X's elevation shadow under glass (Views.initCircleButton)"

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

#!/usr/bin/env bash
# Guard: Suslik's screens are built from Telegram X's own components (docs/ARCHITECTURE.md, "Native screens").
# Fails when Compose or meeting-sync's Compose module comes back, when Suslik code builds its own list adapter
# (rows must be Telegram X's ListItem rows through SettingsAdapter), its own toolbar/header, or a custom View
# that is not on the reviewed list in scripts/native-views.txt.
#   scripts/check-native.sh            check the sources and build files
#   scripts/check-native.sh <apk>      also check the APK's classes (needs dexdump from build-tools)
# Run by CI ("Source guards"; with the APK, by the build server); exits non-zero with ::error:: lines.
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
# The Memory page (memory/ and the Data health rows it hosts, graphs/SusDataHealth.kt): one row look, SettingView rows
# with the square icon tile (setSuslikIconTile). A chat row with a round avatar there was the odd one out (owner,
# 2026-11-26); a Data health row that is not tiled fails too.
MEM="$SRC/suslik/memory $SRC/suslik/graphs/SusDataHealth.kt"
if hits=$(grep -rnE '(TYPE_CHAT_BETTER|BetterChatView|AvatarPlaceholder|\.setAvatar\()' $MEM 2>/dev/null) && [ -n "$hits" ]; then
  err "round-avatar chat rows on the Memory page: its rows are SettingView rows with the square icon tile (setSuslikIconTile):"; echo "$hits"
fi
grep -q 'TYPE_INFO_MULTILINE, R.id.btn_suslikDataHealthRow' $SRC/suslik/graphs/SusDataHealth.kt && grep -q 'setSuslikIconTile(' $SRC/suslik/graphs/SusDataHealth.kt \
  || err "Data health rows are no longer the Memory page's tiled SettingView rows (graphs/SusDataHealth.kt)"
# Custom View classes: only the reviewed ones.
allowed=$(grep -vE '^\s*(#|$)' scripts/native-views.txt | awk '{print $1}')
while IFS= read -r line; do
  [ -z "$line" ] && continue
  file=${line%%:*}
  name=$(echo "$line" | sed -nE 's/.*class ([A-Za-z0-9_]+).*/\1/p')
  [ -z "$name" ] && continue
  echo "$allowed" | grep -qx "$name" || err "custom View $name ($file) is not in scripts/native-views.txt: use a Telegram X row/view, or add it there with the reason it has to exist"
done < <(grep -rnE 'class [A-Za-z0-9_]+(\([^)]*\))? *(: *|extends +)(android\.view\.)?(View|ViewGroup|TextView|ImageView|LinearLayout|FrameLayout|RelativeLayout|FrameLayoutFix|WebView|android\.webkit\.WebView)\b' "$SRC" 2>/dev/null)

# Navigation (ui/SusNavigation.kt): the four tabs get the bottom bar (ui/SusTabBar) from SusDrawer.openSection; there is
# no side menu and no menu button; swipe-back is decided by SusNavigation
# (conversations only, list pinned by SusNavigationTest), so Telegram X's gesture/back hooks must keep asking it.
if hits=$(grep -rnE 'BackHeaderButton\.TYPE_MENU' "$SRC" 2>/dev/null) && [ -n "$hits" ]; then
  err "a menu button, but there is no side menu: open the section with SusDrawer.openSection:"; echo "$hits"
fi
NAVD=app/src/main/java/org/thunderdog/challegram/navigation
[ "$(grep -c 'suslikSwipe(' $NAVD/NavigationGestureController.java)" -ge 3 ] || err "NavigationGestureController no longer asks SusNavigation (suslikSwipe) before swiping back"
grep -q 'isSuslikTopLevel()' $NAVD/HeaderView.java || err "HeaderView no longer leaves the back button off the tabs"
for f in NavigationController TelegramViewController; do  # the second one hands on insets that change while a tab is open
  grep -q 'SusTabBar.setInsets' $NAVD/$f.java || err "the tabs no longer get the bottom bar's inset ($f → SusTabBar.setInsets)"
done

# 4. Surfaces: one component, ui/glass/. The app's own look is flat (Expressive: Material, or One UI): colours, corners, row
# heights, icons and switches come from there. The blurred glass below it is only for the themes that are not the app's own.
# Blur, backdrop copies and soft glass-looking surfaces built anywhere else are hand-rolled glass: no dither, no opaque
# fallback (battery saver, low RAM, slow frames, the Interface switch), no single look. Fails on them.
GLASS=app/src/main/java/me/jagajaga/suslik/ui/glass/
if hits=$(grep -rnE 'RenderEffect|createBlurEffect|setRenderEffect|PixelCopy|BlurMaskFilter|new RenderNode|RenderNode\(' app/src/main/java 2>/dev/null | grep -v "^$GLASS") && [ -n "$hits" ]; then
  err "blur outside the shared glass component: use GlassBackdrop (ui/glass/), one live blur at a time:"; echo "$hits"
fi
if hits=$(grep -rnE 'GradientDrawable|RadialGradient|LinearGradient|SweepGradient|setShadowLayer|setOutlineSpotShadowColor' "$SRC" 2>/dev/null | grep -v "^$GLASS" | grep -v '/ui/SusTableController.java:.*GradientDrawable' | grep -v '/ui/DrawingBlock.kt:') && [ -n "$hits" ]; then
  err "glass-looking drawing in Suslik code (gradients, soft shadows): use GlassDrawable (ui/glass/):"; echo "$hits"
fi
if hits=$(grep -rnE '(class|object) [A-Za-z0-9_]*Glass[A-Za-z0-9_]*' app/src/main/java 2>/dev/null | grep -v "^$GLASS") && [ -n "$hits" ]; then
  err "a glass class outside ui/glass/: glass is GlassDrawable, GlassBackdrop and GlassPress only:"; echo "$hits"
fi
# Cards: one decoration (GlassCards). A list decoration or rounded background of Suslik's own is a second card style
# (allowed: SusChipsView chips, SusThinkingDecoration's live elements in a chat (thinking steps, background work: one
# painter, SusLivePainter), SusCardBlock's form field boxes
# inside an interactive card in a chat (the card itself is GlassDrawable), SusComments' highlighter over commented
# text in a bubble, DrawingBlock's boxes of a drawing a bot wrote: not list sections).
if hits=$(grep -rnE 'ItemDecoration\(\)|extends RecyclerView\.ItemDecoration|drawRoundRect' "$SRC" 2>/dev/null | grep -v "^$GLASS" | grep -v '/ui/SusChipsView.kt:' | grep -v '/ui/comments/SusComments.kt:.*drawRoundRect' | grep -v '/ui/SusThinkingDecoration.kt:' | grep -v '/ui/cards/SusCardBlock.kt:.*drawRoundRect(r, rad, rad' | grep -v '/ui/DrawingBlock.kt:') && [ -n "$hits" ]; then
  err "own card / list decoration in Suslik code: sections are GlassCards (ui/glass/), attached by RecyclerViewController and SusProfilePager:"; echo "$hits"
fi
# Drawings in answers: one painter (ui/DrawingBlock), in the one text of a message (util/text/TextPart); a second one would
# have its own colours, limits and cache. Source pills: one chip for our own links and for web pages (ui/SusSources).
if hits=$(grep -rnE '\bDrawingLayout\b' app/src/main/java 2>/dev/null | grep -v '/ui/DrawingBlock.kt:') && [ -n "$hits" ]; then
  err "a drawing of an answer painted outside the shared component: use DrawingBlock (ui/DrawingBlock.kt):"; echo "$hits"
fi
# What a drawing is made of is the look's, in one file: the painter holds no colour, corner or font of its own.
if hits=$(grep -nE 'Theme\.|ColorId|DeepGlass|Color\.|0x[0-9A-Fa-f]{6}|Fonts\.|Typeface|_DP\b' app/src/main/java/me/jagajaga/suslik/ui/DrawingBlock.kt) && [ -n "$hits" ]; then
  err "a colour, corner or font in DrawingBlock: it belongs to ui/ViewLook.kt:"; echo "$hits"
fi
# ColorUtils throws on a ground that is not quite opaque, and blends of opaque colours are such: only contrast() may ask it.
[ "$(grep -c 'ColorUtils.calculateContrast(' app/src/main/java/me/jagajaga/suslik/ui/ViewLook.kt)" = 1 ] || err "ViewLook asks ColorUtils.calculateContrast itself: use its contrast(), which takes any ground"
grep -q 'suslikDrawing.draw(' app/src/main/java/org/thunderdog/challegram/util/text/TextPart.java || err "drawings are no longer part of the message's text (TextPart → DrawingBlock)"
# Tables, code and details in answers are one box (util/text/SuslikBox) with one look (ui/AnswerBox): it says where things
# are, and every colour, corner and line of it, and the check boxes of lists, come from there.
if hits=$(grep -nE 'Theme\.|ColorId|Expressive|DeepGlass|Color\.|0x[0-9A-Fa-f]{6}|Fonts\.|Typeface|Paints\.|c\.draw' app/src/main/java/org/thunderdog/challegram/util/text/SuslikBox.java) && [ -n "$hits" ]; then
  err "a colour, font or shape in SuslikBox: it belongs to ui/AnswerBox.kt:"; echo "$hits"
fi
if hits=$(grep -rnE 'AnswerBox\.(surface|hairline|check)\(|Symbols\.CHECK_BOX' app/src/main/java 2>/dev/null | grep -v '/ui/AnswerBox.kt:' | grep -vE '/util/text/(SuslikBox|Text).java:') && [ -n "$hits" ]; then
  err "a box or a check box of an answer painted outside the message's text: use SuslikBox (util/text/):"; echo "$hits"
fi
for k in TABLE CODE DETAILS; do grep -q "case $k:" app/src/main/java/org/thunderdog/challegram/util/text/SuslikBox.java || err "$k of an answer is no longer a SuslikBox"; done
grep -q 'suslikBox.draw(' app/src/main/java/org/thunderdog/challegram/util/text/TextPart.java || err "tables, code and details are no longer part of the message's text (TextPart → SuslikBox)"
if hits=$(grep -rn 'SiteIcons\.of(' app/src/main/java 2>/dev/null | grep -v '/ui/SusSources.kt:') && [ -n "$hits" ]; then
  err "a site's icon outside the shared source chip: use SusSources.drawDisc:"; echo "$hits"
fi
grep -q 'GlassCards.attach' app/src/main/java/org/thunderdog/challegram/ui/RecyclerViewController.java || err "Telegram X lists no longer get the shared rounded cards (RecyclerViewController → GlassCards)"
# The Telegram X components glass hooks into must keep asking the shared component.
TGX=app/src/main/java/org/thunderdog/challegram
grep -q 'GlassDrawable.circleSelector' $TGX/theme/Theme.java || err "Theme.circleSelector no longer builds glass circle buttons (GlassDrawable.circleSelector)"
grep -q 'GlassDrawable.headerButton()' $TGX/navigation/HeaderButton.java || err "HeaderButton no longer draws the round glass button"
grep -q 'setSuslikGlassThumb' app/src/main/java/me/jagajaga/suslik/ui/SusProfilePager.kt || err "SusProfilePager no longer has glass pill tabs"
grep -q 'glassBlur.drawBar' $TGX/navigation/HeaderFilling.java || err "the header is no longer the frosted glass bar (HeaderFilling → GlassLiveBlur)"
grep -q 'Glass.outlineAlpha' $TGX/tool/Views.java || err "circle buttons keep Telegram X's elevation shadow under glass (Views.initCircleButton)"

# The flat look: no gradient, shader, blur or shadow in the files that draw it, and everything that can blur asks Glass.blurs()
# first (false in the app's own themes), so neither Material nor One UI gets glass back by accident.
FLAT="Expressive ExpressiveRows ExpressiveCover LookRow SusLook"
for n in $FLAT; do
  [ -f "$GLASS$n.kt" ] || { err "$GLASS$n.kt is gone: update the flat look's guard"; continue; }
  if hits=$(grep -nE 'LinearGradient|RadialGradient|SweepGradient|BitmapShader|RuntimeShader|RenderEffect|BlurMaskFilter|setShadowLayer|GlassShadow|GlassBackdrop' "$GLASS$n.kt") && [ -n "$hits" ]; then
    err "$n draws a gradient, a blur or a shadow: the look is flat:"; echo "$hits"
  fi
done
grep -q 'if (!Glass.blurs()) return false' "${GLASS}GlassScrim.kt" && grep -q 'activity != null && Glass.blurs()' "${GLASS}GlassScrim.kt" || err "popups blur the screen behind them without asking Glass.blurs() (GlassScrim)"
grep -q 'if (!Glass.blurs()) {' "${GLASS}GlassDialogs.kt" || err "alerts blur the screen behind them without asking Glass.blurs() (GlassDialogs)"
grep -q 'if (Glass.blurs()) backdrop' "${GLASS}GlassDrawable.kt" || err "surfaces draw a blurred backdrop without asking Glass.blurs() (GlassDrawable)"
# One row, one switch, one icon: Telegram X's row views and its switch are drawn by ExpressiveRows.
for f in component/base/SettingView.java widget/BetterChatView.java; do
  grep -q 'ExpressiveRows' $TGX/$f || err "$f no longer takes its sizes and icons from ExpressiveRows"
done
[ "$(grep -c 'ExpressiveRows.drawSwitch(' $TGX/component/base/TogglerView.java)" -ge 2 ] || err "TogglerView no longer draws the one switch (ExpressiveRows.drawSwitch)"
# A list sheet's title and note: GlassSheet.title / note, not sizes of its own.
if hits=$(grep -rnE 'setTextSize\((android\.util\.)?TypedValue\.COMPLEX_UNIT_DIP, 20f\)' "$SRC" | grep -E 'Sheet|Naming|Progress|ChatFolders') && [ -n "$hits" ]; then
  err "a sheet sizes its own title: use GlassSheet.title / GlassSheet.note:"; echo "$hits"
fi

# 5. The shared surfaces everywhere: every screen (ViewController subclass, found through the
# class hierarchy) and every popup type (a file that builds a PopupLayout, a toast or an alert) is in
# scripts/glass-surfaces.txt as glass (it, a listed glass base class, or its file uses ui/glass) or as exempt with the
# reason. A new screen or popup without glass fails here until it is glass or listed with a reason; a listed one that
# no longer exists fails too (the list stays the inventory).
GS=scripts/glass-surfaces.txt
pairs=$(find app/src/main/java \( -name '*.java' -o -name '*.kt' \) -print0 | xargs -0 perl -e '
  local $/;
  for my $f (@ARGV) {
    open(my $h, "<", $f) or next; my $s = <$h>; close $h;
    $s =~ s{//[^\n]*}{}g; $s =~ s{/\*.*?\*/}{}gs;
    while ($s =~ /\bclass\s+([A-Za-z0-9_]+)\s*(?:<[^{]*?>)?\s*(?:\((?:[^()]|\([^()]*\))*\))?\s*(?:extends|:)\s*([A-Za-z0-9_.]+)/g) {
      my ($c, $p) = ($1, $2); $p =~ s/.*\.//; print "$c $p $f\n";
    }
  }')
controllers=$(echo "$pairs" | awk '{p[$1]=$2; f[$1]=$3} END { s["ViewController"]=1; do { ch=0; for (c in p) if (!(c in s) && (p[c] in s)) { s[c]=1; ch=1 } } while (ch); for (c in s) if (c != "ViewController") print c, f[c] }' | sort)
listed() { grep -E "^$1 +$2 +(glass|exempt) +[^ ]" "$GS" | head -1; }
glass_bases=$(awk '$1=="base"{print $2}' "$GS")
# Each glass base must still carry its hook (the token after the file).
while read -r _ name file token; do
  [ -z "$name" ] && continue
  grep -q -- "$token" "$file" 2>/dev/null || err "glass base $name: $file no longer has '$token' (scripts/glass-surfaces.txt)"
done < <(awk '$1=="base"{print $1, $2, $3, $4}' "$GS")
ancestors() { echo "$pairs" | awk -v c="$1" '{p[$1]=$2} END { while (c in p) { c = p[c]; print c } }'; }
while read -r name file; do
  [ -z "$name" ] && continue
  line=$(listed controller "$name")
  if [ -z "$line" ]; then
    err "screen $name ($file) is not in $GS: give it the shared surfaces (a glass base, or ui/glass in its file) or list it as exempt with the reason"
    continue
  fi
  if echo "$line" | grep -qE "^controller +$name +glass "; then
    ok=""
    for a in $(ancestors "$name") $name; do echo "$glass_bases" | grep -qx "$a" && ok=1; done
    grep -qiE 'ui\.glass|Glass[A-Z(.]|setSuslikScrollUnder|setSuslikUnderHeader' "$file" && ok=1
    # "via X": the glass is drawn by the screen that hosts it (a pager page, a popup's content), whose file uses ui/glass.
    via=$(echo "$line" | sed -nE 's/.* via ([A-Za-z0-9_]+).*/\1/p')
    if [ -n "$via" ]; then vf=$(echo "$pairs" | awk -v c="$via" '$1==c{print $3; exit}'); [ -n "$vf" ] && grep -qiE 'ui\.glass|Glass[A-Z(.]' "$vf" && ok=1; fi
    [ -n "$ok" ] || err "screen $name is listed as glass but neither it nor a glass base uses ui/glass ($file)"
  fi
done <<< "$controllers"
for name in $(awk '$1=="controller"{print $2}' "$GS"); do
  echo "$controllers" | grep -q "^$name " || err "$GS lists screen $name, which no longer exists"
done
# Settings pages: every screen in Suslik's settings package is a SusList (the card and frosted-bar base), and no screen
# anywhere turns the cards or the frosted bar off for itself (Settings → Meetings was reported in the old look).
while read -r name file; do
  case "$file" in */me/jagajaga/suslik/settings/*)
    ancestors "$name" | grep -qx SusList || [ "$name" = SusList ] || err "settings page $name ($file) does not extend SusList: no inset cards or frosted bar" ;;
  esac
done <<< "$controllers"
if hits=$(grep -rnE 'override fun needSuslik(Cards|ScrollUnder)|boolean needSuslik(Cards|ScrollUnder) \(' app/src/main/java | grep -v '/ui/RecyclerViewController.java:') && [ -n "$hits" ]; then
  err "a screen turns its glass cards or frosted bar off: list pages all get them (RecyclerViewController):"; echo "$hits"
fi
# Popup types: files building a PopupLayout, a raw toast or a raw AlertDialog (the shared paths are PopupLayout's
# blurred backdrop, OptionsLayout's glass card, GlassSheet, BaseActivity.modifyAlert → GlassDialogs, UIHandler → GlassToast).
popups=$(grep -rlE 'new PopupLayout\(|[^A-Za-z.]PopupLayout\((ctx|context|c|activity|owner)\b|Toast\.makeText|new Toast\(|AlertDialog\.Builder\(' app/src/main/java | sort)
for f in $popups; do
  line=$(listed popup "$f")
  if [ -z "$line" ]; then
    err "popup source $f is not in $GS: a glass sheet/menu/alert/toast (ui/glass), or list it as exempt with the reason"
  elif echo "$line" | grep -qE "^popup +[^ ]+ +glass "; then
    # "via <file>": the popup's surfaces are drawn by that file (its pages, its bar), which must use ui/glass.
    via=$(echo "$line" | sed -nE 's/.* via (app\/[^ ]+).*/\1/p')
    if ! grep -qiE 'ui\.glass|Glass[A-Z(.]|showOptions|showAlert|modifyAlert|showSimplePopupView|MenuMoreWrap|showMoreView' "$f" &&
       ! { [ -n "$via" ] && grep -qiE 'ui\.glass|Glass[A-Z(.]' "$via"; }; then
      err "popup source $f is listed as glass but builds its popup without the glass paths"
    fi
  fi
done
for f in $(awk '$1=="popup"{print $2}' "$GS"); do
  echo "$popups" | grep -qx "$f" || err "$GS lists popup source $f, which no longer builds a popup"
done
TGX=app/src/main/java/org/thunderdog/challegram
grep -q 'glassScrim.capture' $TGX/widget/PopupLayout.java || err "popups lost their blurred backdrop (PopupLayout → GlassScrim)"
grep -q 'suslikGlassCard' $TGX/navigation/OptionsLayout.java || err "option sheets are no longer glass cards (OptionsLayout)"
grep -q 'ui.glass.GlassDrawable' $TGX/navigation/MenuMoreWrap.java || err "the ⋮ menu is no longer glass (MenuMoreWrap)"
grep -q 'GlassDialogs.apply' $TGX/BaseActivity.java || err "alerts are no longer glass (BaseActivity.modifyAlert → GlassDialogs)"
grep -q 'GlassToast.show' $TGX/tool/UIHandler.java || err "toasts are no longer glass (UIHandler → GlassToast)"
grep -q 'Glass.drawPath' $TGX/navigation/TooltipOverlayView.java || err "tooltips are no longer glass (TooltipOverlayView)"
grep -q 'Glass.drawPill' $TGX/data/TGMessage.java || err "date pills / the unread chip are no longer glass (TGMessage)"
grep -q 'SusCardBlock' $TGX/data/TGMessage.java || err "interactive cards are no longer drawn under their bubble (TGMessage → SusCardBlock)"
grep -q 'GlassComposer' $TGX/ui/MessagesController.java || err "the composer and its mic circle are no longer glass (MessagesController → GlassComposer)"
grep -q 'hasSuslikLargeTitle' $TGX/navigation/HeaderView.java || err "top-level sections lost the large title (HeaderView)"
# Deep glass (ui/glass/DeepGlass): one picture behind every page and chat, no noise overlay, one no-bubble rule for bot text.
grep -q 'GlassPages.drawFilling' $TGX/FillingDrawable.java || err "page backgrounds no longer ask for the Deep glass wallpaper (FillingDrawable → GlassPages)"
grep -q 'GlassWallpaper.draw' $TGX/component/chat/WallpaperView.java || err "chats no longer draw the Deep glass wallpaper (WallpaperView → GlassWallpaper)"
grep -q 'isSuslikPlain' $TGX/data/TGMessageText.java || err "bot text is no longer plain on the wallpaper in Deep glass (TGMessageText)"
grep -q 'GlassPages.drawBubble' $TGX/data/TGMessage.java || err "bubbles lost their Deep glass lift (TGMessage → GlassPages.drawBubble)"
if hits=$(grep -nE 'Random|nextFloat|nextInt|setRenderEffect|RuntimeShader' app/src/main/java/me/jagajaga/suslik/ui/glass/WallpaperPixels.kt app/src/main/java/me/jagajaga/suslik/ui/glass/GlassWallpaper.kt) && [ -n "$hits" ]; then
  err "the wallpaper must stay a pre-rendered bitmap with an invisible ordered dither: no random noise, no shader:"; echo "$hits"
fi

# 6. WebViews. Exactly one is Suslik's own, the widget sandbox (docs/ARCHITECTURE.md "Widgets"), and it stays locked
# down. Telegram X's existing ones are listed as `webview <file> <why>` in scripts/native-views.txt; any other file using
# a WebView fails here, and a listed file that no longer uses one too (the list stays the inventory).
WV=app/src/main/java/me/jagajaga/suslik/ui/widgets/SusWidgetWebView.kt
WV_RE='\bWebView\b|\bWebViewClient\b|\bWebChromeClient\b|\bWebSettings\b|android\.webkit\.(WebView|WebChromeClient|WebSettings|CookieManager|JavascriptInterface)|JavascriptInterface|\bWebViewAssetLoader\b|androidx\.webkit'
# The second exception: the WhatsApp backup's Google sign-in (docs/API.md "Connections", whatsapp). Google offers no
# consent screen to other apps for it, only the sign-in an Android phone itself does (accounts.google.com/EmbeddedSetup),
# so it is Google's page in a web view: one small class, pinned below (empty cookie store before and after, Google's
# https pages only, no JavaScript bridge, files or content). The same class is the embedded-web sign-in
# kind of an extension (docs/API.md "Extensions"): its start page's https host only, the cookie its sign-in names.
GW=app/src/main/java/me/jagajaga/suslik/connect/SusGoogleWebSignIn.kt
if hits=$(grep -rnE "$WV_RE" app/src/main/java/me sus/src/main/java 2>/dev/null | grep -v "^$WV:" | grep -v "^$GW:") && [ -n "$hits" ]; then
  err "a WebView in Suslik code outside ui/widgets/SusWidgetWebView.kt and connect/SusGoogleWebSignIn.kt (the two exceptions; screens are native):"; echo "$hits"
fi
[ -f "$GW" ] || err "$GW is gone: update this guard and scripts/native-views.txt"
if grep -nE 'addJavascriptInterface|@JavascriptInterface|evaluateJavascript|addDocumentStartJavaScript|Log\.' "$GW"; then
  err "the Google sign-in web view must have no JavaScript bridge, run no script of ours and log nothing ($GW)"
fi
[ "$(grep -c 'removeAllCookies(null)' "$GW")" = 1 ] && [ "$(grep -c 'wipe()' "$GW")" -ge 4 ] || err "the Google sign-in must wipe the cookie store in one wipe(), called before loading, once the token is found and on destroy ($GW)"
for needle in 'WebStorage.getInstance().deleteAllData()' 'allowFileAccess = false' 'allowContentAccess = false' 'javaScriptCanOpenWindowsAutomatically = false' \
  'setSupportMultipleWindows(false)' '!argumentsStrict.allows(request.url.toString())' 'if (argumentsStrict.allows(url) && argumentsStrict.cookieUrl.isNotEmpty()) w.loadUrl(url)' \
  'ExtensionSheet.cookie(CookieManager.getInstance().getCookie(args.cookieUrl), args.cookie)' \
  'Args(url, "Google sign-in", "oauth_token", "https://accounts.google.com", { Connect.googlePage(it) }, onToken)' \
  'Args(url, title, cookie, ExtensionSheet.origin(url).orEmpty(), { ExtensionSheet.webPage(it, url) }, onToken)' \
  'setAcceptThirdPartyCookies(w, false)' 'it.destroy()'; do
  grep -qF "$needle" "$GW" || err "the Google sign-in web view lost '$needle' ($GW)"
done
wv_listed=$(awk '$1=="webview"{print $2}' scripts/native-views.txt)
wv_used=$(grep -rlE "$WV_RE" app/src/main/java/org 2>/dev/null | sort)
for f in $wv_used; do echo "$wv_listed" | grep -qx "$f" || err "$f uses a WebView and is not a listed Telegram X one in scripts/native-views.txt: screens are native; a mini-app goes through SusWidgetWebView"; done
for f in $wv_listed; do echo "$wv_used" | grep -qx "$f" || err "scripts/native-views.txt lists $f as using a WebView, and it no longer does: remove the line"; done
if hits=$(grep -rn 'addJavascriptInterface\|@JavascriptInterface' app/src/main/java/org 2>/dev/null) && [ -n "$(echo "$hits" | grep -vE '^app/src/main/java/org/thunderdog/challegram/(ui/GameController|widget/PageBlockWrapView|v/WebViewProxy)\.java:')" ]; then
  err "a JavaScript bridge in a Telegram X file:"; echo "$hits"
fi
# A renderer crash must cost one widget, not the app: returning false from onRenderProcessGone kills the whole process.
grep -A3 'override fun onRenderProcessGone' "$WV" | grep -q 'callbacks.onGone' || err "$WV: onRenderProcessGone must hand over to the host, which destroys the page"
grep -A4 'override fun onRenderProcessGone' "$WV" | grep -q 'return true' || err "$WV: onRenderProcessGone must return true, or a renderer crash takes the whole app down"
[ -f "$WV" ] || err "$WV is gone: update this guard and native-views.txt"
[ "$(grep -o '@JavascriptInterface' "$WV" | wc -l | tr -d ' ')" = 3 ] || err "the widget bridge must expose exactly save, load and send (three @JavascriptInterface in $WV): audit any other first"
[ "$(grep -o 'addJavascriptInterface' "$WV" | wc -l | tr -d ' ')" = 1 ] || err "the widget WebView must add exactly one JavaScript interface"
for needle in 'addDocumentStartJavaScript(this, WidgetPolicy.GUARD' '"Permissions-Policy" to WidgetPolicy.PERMISSIONS' '"Content-Security-Policy" to WidgetPolicy.CSP' 'javaScriptCanOpenWindowsAutomatically = false' 'allowFileAccess = false' 'allowContentAccess = false' 'blockNetworkLoads = true' 'domStorageEnabled = false' 'setGeolocationEnabled(false)' 'request.deny()' 'WidgetPolicy.isDocument' 'WidgetPolicy.CSP' 'WidgetPolicy.navigation' 'onRenderProcessGone' 'requestDisallowInterceptTouchEvent(true)'; do
  grep -qF "$needle" "$WV" || err "the widget sandbox lost '$needle' ($WV)"
done
if grep -qE 'SusWidget' app/src/main/java/me/jagajaga/suslik/ui/SusStartup.kt 2>/dev/null; then err "SusStartup touches widgets: a widget must not delay app start"; fi
grep -q 'SusWidgetBlock' $TGX/data/TGMessage.java || err "widgets are no longer drawn under their bubble (TGMessage → SusWidgetBlock)"
grep -q 'SusWidgetHost.ownsTouch(.*findParentRecyclerView())' $TGX/component/chat/MessageView.java || err "a sideways drag in a widget page could start swipe-to-reply again (MessageView → SusWidgetHost.ownsTouch)"
grep -q 'SusWidgetHost.ownsTouch(.*c.getValue())' $TGX/navigation/NavigationGestureController.java || err "a sideways drag in a widget page could swipe back again (NavigationGestureController → SusWidgetHost.ownsTouch)"
grep -q 'setSuslikWidgetView' $TGX/component/chat/MessageViewGroup.java || err "the widget's live page lost its place in the message row (MessageViewGroup)"

# 3. The APK itself.
if [ $# -ge 1 ] && [ -f "$1" ]; then
  DEXDUMP=${DEXDUMP:-$(ls -d "${ANDROID_HOME:-/nonexistent}"/build-tools/*/dexdump 2>/dev/null | sort -V | tail -1)}
  if [ -n "$DEXDUMP" ]; then
    # Dex strings are not UTF-8 throughout: in a UTF-8 locale BSD sed (macOS) stops on them and nothing is checked.
    export LC_ALL=C
    tmp=$(mktemp -d); (cd "$tmp" && unzip -q "$OLDPWD/$1" 'classes*.dex')
    found=$(for f in "$tmp"/classes*.dex; do "$DEXDUMP" "$f" 2>/dev/null | sed -nE "s/^ *Class descriptor *: 'L((androidx\/compose\/|me\/jagajaga\/meetingsync\/ui\/)[^;]*);'/\1/p"; done)
    rm -rf "$tmp"
    # AndroidX libraries (collection, lifecycle) carry Compose's stability annotations; those are not Compose.
    found=$(echo "$found" | grep -vE '^androidx/compose/runtime/(Immutable|Stable|StableMarker|annotation/.*)$' | grep . || true)
    if [ -n "$found" ]; then
      err "the APK contains $(echo "$found" | wc -l | tr -d ' ') Compose / meetingsync-ui classes:"; echo "$found" | head -20
    fi
  else
    echo "check-native: no dexdump, APK classes not checked"
  fi
fi

[ $fail -eq 0 ] && echo "check-native: ok (Telegram X components only, no Compose)"
exit $fail

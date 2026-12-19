/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager.widget.PagerAdapter
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.loader.AvatarReceiver
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.navigation.ComplexHeaderView
import org.thunderdog.challegram.navigation.HeaderButton
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.MoreDelegate
import org.thunderdog.challegram.navigation.NavigationController
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.navigation.ViewPagerHeaderViewCompact
import org.thunderdog.challegram.navigation.ViewPagerTopView
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibAccentColor
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.SettingHolder
import org.thunderdog.challegram.ui.SettingsAdapter
import org.thunderdog.challegram.unsorted.Size
import org.thunderdog.challegram.util.text.Counter
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.ShadowView
import org.thunderdog.challegram.widget.rtl.RtlViewPager
import me.vkryl.android.widget.FrameLayoutFix
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.GlassDrawable

/**
 * The one profile-style page of Suslik (person, design 09; recording, design 04-07), built like Telegram X's profile:
 * ComplexHeaderView in the subject's colour (big, collapsing into the bar as the visible tab scrolls) with title and
 * subtitle, Telegram X's floating button inside the coloured header, and tabs swiped like shared media. A tab is a
 * Telegram X list (ListItem rows through SettingsAdapter) or a whole Telegram X screen (a recording's transcript
 * chat), which keeps the header collapsed. Switching tabs never moves the header: lists follow the visible one.
 * A section with tabs (Circles: Questions, Circles) is the same page with [plainHeader]: the app's usual bar with the
 * page's own title, no profile header, the same tabs under it; its tabs are screens.
 */
abstract class SusProfilePager(context: Context, tdlib: Tdlib) : ViewController<Void>(context, tdlib), Menu, MoreDelegate,
  View.OnClickListener, androidx.viewpager.widget.ViewPager.OnPageChangeListener, ViewPagerTopView.OnItemClickListener {

  /** Tab titles (shown upper-case). */
  protected abstract fun tabTitles(): List<String>
  /** The tab shown first. */
  protected open fun startTab(): Int = 0
  /** Whether the page opens with the header already collapsed (a recording opened on its People tab, design 07). */
  protected open fun startCollapsed(): Boolean = false
  /** A tab that is a Telegram X screen instead of a list (its view and controller), or null. Asked again on [refreshTab]. */
  protected open fun screenTab(tab: Int): Pair<View, ViewController<*>>? = null
  protected open fun bindSetting(item: ListItem, view: SettingView) {}
  protected open fun createRow(type: Int): View = throw UnsupportedOperationException()
  protected open fun bindRow(item: ListItem, view: View) {}
  /** Height of a row not laid out yet, for short pages' footers; null = Telegram X's own measure. */
  protected open fun rowHeight(item: ListItem): Int? = null
  protected open fun onTabSelected(tab: Int) {}
  protected open fun onHeaderFactor(factor: Float) {}
  /** A tab's count (Telegram X's counter beside its title, the side menu's badge), or null. */
  protected open fun tabCounter(tab: Int): Counter? = null
  /**
   * A section, not a profile: the bar is the app's usual one with [getName] as its title (no cover, no avatar, never
   * expanded), and every tab is a [screenTab].
   */
  protected open fun plainHeader(): Boolean = false

  override fun getBackButton(): Int = BackHeaderButton.TYPE_BACK
  override fun getCustomHeaderCell(): View? = if (plainHeader()) null else headerCell
  /** The floating button sits inside the coloured header, clear of the tabs under it. */
  override fun getFloatingButtonOffsetY(): Int = -Screen.dp(40f)

  protected lateinit var headerCell: ComplexHeaderView
    private set
  protected lateinit var pager: RtlViewPager
    private set
  private lateinit var tabsWrap: FrameLayoutFix
  private lateinit var tabs: ViewPagerHeaderViewCompact
  private val pages = ArrayList<Page>()

  protected val sizeDiff: Int get() = Size.getHeaderSizeDifference(true)
  /** Glass pill tabs (design/mockups/liquid): decided when the page is built; the opaque strip otherwise. */
  private val glassTabs = Glass.on()
  /** Room above the glass strip for its shadow (hidden under the header) and below it. */
  private val stripRoomTop: Int get() = if (glassTabs) Screen.dp(16f) else 0
  private val stripRoomBottom: Int get() = if (glassTabs) Screen.dp(32f) else Screen.dp(6f)
  /** A section's glass strip stands a little below its bar, not on the bar's edge (there is no cover for it to lie on). */
  private val sectionGap: Int get() = if (glassTabs && plainHeader()) Screen.dp(8f) else 0
  private var stripExtension: android.graphics.drawable.ColorDrawable? = null
  /** What the glass strip shows through it while it lies on the cover's edge: the cover above, the page below. */
  private val stripBackdrop = me.jagajaga.suslik.ui.glass.GlassBackdrop.Edge()
  protected val tabsHeight: Int get() = Size.getHeaderDrawerSize()
  protected var factor = 1f
    private set
  private var focused = false
  /** Opened collapsed and the user has not scrolled or switched tabs yet: the start tab stays scrolled past the header. */
  private var collapseStart = false

  override fun getHeaderHeight(): Int = (Size.getHeaderPortraitSize() + sizeDiff * factor).toInt()
  override fun getMaximumHeaderHeight(): Int = if (plainHeader()) Size.getHeaderPortraitSize() else Size.getHeaderBigPortraitSize(true)
  /** Header glass buttons are white "cover" glass while the cover shows (see HeaderButton). */
  override fun getSuslikGlassCover(): Float {
    if (!::headerCell.isInitialized || plainHeader()) return -1f
    val bar = headerView?.filling?.color?.let { Glass.coverFactor(it) } ?: 0f
    return maxOf(headerCell.avatarExpandFactor, bar)
  }

  override fun getHeaderIconColorId(): Int = if (::headerCell.isInitialized && !plainHeader() && !headerCell.isCollapsed) ColorId.white else ColorId.headerIcon

  val currentTab: Int get() = if (::pager.isInitialized) pager.currentItem else startTab()

  /** The tab on screen is a conversation (the transcript chat): swiping back works there (see [SusNavigation]). */
  fun showsConversation(): Boolean =
    ::pager.isInitialized && SusNavigation.isConversationScreen(pages.getOrNull(pager.currentItem)?.screen?.second?.javaClass)

  // ---------------------------------------------------------------- header

  private var coverAccent: TdlibAccentColor? = null
  private var coverLetters: Letters? = null
  private var avatarExpanded: Boolean? = null

  /** Title and subtitle; [expandedSubtitle] (when given) is what the big header shows instead. */
  protected fun setHeader(title: String, subtitle: CharSequence, expandedSubtitle: CharSequence? = null) {
    headerCell.setText(title, subtitle)
    if (expandedSubtitle != null) headerCell.setExpandedSubtitle(expandedSubtitle)
  }

  /** The header's colour; [letters] (initials or an emoji) show in the small round avatar once collapsed. */
  protected fun setCover(accent: TdlibAccentColor, letters: Letters?) {
    coverAccent = accent
    coverLetters = letters
    avatarExpanded = null
    showAvatar()
    headerCell.post { showAvatar() }
  }

  private fun showAvatar() {
    val accent = coverAccent ?: return
    // Fully collapsed (a screen tab, or opened collapsed) always shows the letters, whatever ComplexHeaderView's own
    // collapse state says before its first layout (it left an empty circle in the bar).
    val expanded = factor > 0f && !headerCell.isCollapsed
    if (avatarExpanded == expanded) return
    avatarExpanded = expanded
    // AvatarReceiver ignores a placeholder with the same accent and options as the one it shows (it compares ids, not
    // letters), so going from the expanded block (no letters) to the collapsed circle kept the empty circle — the
    // transcript tab's bar. Clear it first so the new placeholder is taken.
    headerCell.avatarReceiver.requestPlaceholder(tdlib, null, AvatarReceiver.Options.FULL_SIZE)
    headerCell.avatarReceiver.requestPlaceholder(tdlib, if (expanded) AvatarPlaceholder.Metadata(accent, null as Letters?, 0, 0)
      else AvatarPlaceholder.Metadata(accent, coverLetters), AvatarReceiver.Options.FULL_SIZE)
    headerCell.invalidate()
  }

  private var allowanceSet = false

  private fun applyFactor(to: Float) {
    // a section's bar never expands
    val f = if (plainHeader()) 0f else to
    factor = f
    if (!allowanceSet) {
      // Not "by scroll" once: ComplexHeaderView then allows its full-colour expanded block (the profile's big header);
      // later scroll changes collapse it into the round avatar and back, animated.
      allowanceSet = true
      headerCell.setScaleFactor(if (f == 0f) 0.001f else f, 0f, f, false)
    }
    headerCell.setScaleFactor(f, f, f, true)
    tabsWrap.translationY = sizeDiff * f - stripRoomTop + sectionGap
    // The cover reaches down behind the top half of the glass strip, so the strip sits on its edge.
    stripExtension?.color = coverAccent?.let { ColorUtils.setAlphaComponent(it.primaryBigColor, (255 * f).toInt()) } ?: 0
    coverAccent?.let { stripBackdrop.top = it.primaryBigColor }
    stripBackdrop.bottom = Theme.getColor(ColorId.background)
    stripBackdrop.edgeY = tabsHeight / 2f
    stripBackdrop.alpha = f
    // The bar's drop shadow would draw a line across the cover where the glass strip meets it.
    if (glassTabs && focused) headerView?.filling?.setShadowAlpha(1f - f)
    if (::tabsWrap.isInitialized) tabsWrap.invalidate()
    showAvatar()
    if (focused) {
      // Only a page that has a floating button moves it: setHeightFactor also shows it, so the chat info page (no
      // button) brought back the last screen's one, and it stayed over every screen after (visual QA 2026-11-16).
      if (floatingButtonId != 0) navigationController?.floatingButton?.setHeightFactor(f, 0f, true)
      headerView?.setBackgroundHeight(getHeaderHeight())
    }
    onHeaderFactor(f)
  }

  private fun updateButtonsColor() {
    val h = headerView ?: return
    h.backButton.setColor(ColorUtils.blendARGB(Theme.headerBackColor(), Color.WHITE, headerCell.avatarExpandFactor))
    h.updateButtonsTransform(menuId, this, transformFactor)
  }

  override fun applyHeaderMenuTransform(menu: LinearLayout, factor: Float) {
    super.applyHeaderMenuTransform(menu, factor)
    for (i in 0 until menu.childCount) {
      (menu.getChildAt(i) as? HeaderButton)?.setThemeColorId(ColorId.headerIcon, ColorId.white, headerCell.avatarExpandFactor)
    }
  }

  override fun onFocus() {
    super.onFocus()
    focused = true
    if (floatingButtonId != 0) navigationController?.floatingButton?.setOffsetY(floatingButtonOffsetY.toFloat())
    applyFactor(factor)
    pages.getOrNull(pager.currentItem)?.screen?.second?.onFocus()
  }

  override fun onBlur() {
    super.onBlur()
    focused = false
    if (glassTabs) headerView?.filling?.setShadowAlpha(1f)
    navigationController?.floatingButton?.setOffsetY(0f)
    pages.forEach { p -> p.screen?.second?.takeIf { it.isFocused }?.onBlur() }
  }

  override fun attachNavigationController(navigationController: NavigationController) {
    super.attachNavigationController(navigationController)
    // screen tabs made with the page, before it was on the stack, are attached now
    if (::pager.isInitialized) pages.forEach { p -> p.screen?.second?.onAttachStateChanged(navigationController, true) }
    if (focused && floatingButtonId != 0) navigationController.floatingButton?.setHeightFactor(factor, 0f, false)
  }

  // ---------------------------------------------------------------- layout

  override fun onCreateView(context: Context): View {
    headerCell = ComplexHeaderView(context, tdlib, this)
    headerCell.setAvatarExpandListener { _, _, _, _, _ ->
      updateButtonsColor()
      showAvatar()
    }
    // Right room: the menu buttons when collapsed, the floating button (inside the header) when expanded.
    val menuRoom = Screen.dp(49f) * (if (menuId != 0) 2 else 1)
    headerCell.setInnerMargins(Screen.dp(56f), if (floatingButtonId != 0) maxOf(menuRoom, Screen.dp(56f + 16f + 16f)) else menuRoom)
    // The expanded title (bigger, full width in Telegram X) stops short of the floating button at narrow widths too.
    if (floatingButtonId != 0) headerCell.setSuslikExpandedRightRoom(Screen.dp(16f + 56f + 8f))
    headerCell.initWithController(this, true)
    headerCell.setPhotoOpenDisabled(true)
    headerCell.setText("", "")

    val content = FrameLayoutFix(context)
    ViewSupport.setThemedBackground(content, ColorId.background, this)
    content.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    val titles = tabTitles()
    for (i in titles.indices) pages += Page(i)
    pager = RtlViewPager(context)
    pager.overScrollMode = View.OVER_SCROLL_NEVER
    pager.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    pager.adapter = object : PagerAdapter() {
      override fun getCount() = pages.size
      override fun isViewFromObject(view: View, o: Any) = view === o
      override fun getItemPosition(o: Any): Int = pages.indexOfFirst { it.view === o }.takeIf { it >= 0 } ?: POSITION_NONE
      override fun instantiateItem(container: ViewGroup, position: Int): Any = pages[position].view.also {
        (it.parent as? ViewGroup)?.removeView(it)
        container.addView(it)
      }
      override fun destroyItem(container: ViewGroup, position: Int, o: Any) = container.removeView(o as View)
    }
    pager.addOnPageChangeListener(this)
    content.addView(pager)

    tabsWrap = FrameLayoutFix(context)
    tabsWrap.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, stripRoomTop + tabsHeight + stripRoomBottom)
    tabs = ViewPagerHeaderViewCompact(context)
    val top = tabs.topView
    if (glassTabs) {
      // A glass capsule 12 dp from the edges, the selected tab a glass thumb 4 dp inside it, tabs in title case.
      val strip = GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_DENSE, ColorId.headerBackground)
      strip.shadow = true
      strip.backdrop = stripBackdrop
      val ext = android.graphics.drawable.ColorDrawable(0)
      stripExtension = ext
      val layers = android.graphics.drawable.LayerDrawable(arrayOf(ext, strip))
      layers.setLayerInset(0, 0, 0, 0, tabsHeight - tabsHeight / 2 + stripRoomBottom)
      layers.setLayerInset(1, Screen.dp(12f), stripRoomTop, Screen.dp(12f), stripRoomBottom)
      tabsWrap.background = layers
      tabs.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, tabsHeight).also {
        it.topMargin = stripRoomTop
        it.leftMargin = Screen.dp(16f); it.rightMargin = Screen.dp(16f)
      }
      top.setSuslikGlassThumb(true)
      top.setTextFromToColorId(ColorId.textLight, ColorId.textNeutral)
    } else {
      ViewSupport.setThemedBackground(tabs, ColorId.headerBackground, this)
      tabs.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, tabsHeight)
    }
    tabs.recyclerView.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    top.setFitsParentWidth(true)
    top.setItems(titles.mapIndexed { i, t ->
      val title = if (glassTabs) t.lowercase().replaceFirstChar { c -> c.uppercase() } else t.uppercase()
      tabCounter(i)?.let { ViewPagerTopView.Item(title, it) } ?: ViewPagerTopView.Item(title)
    })
    top.setOnItemClickListener(this)
    top.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
    addThemeInvalidateListener(top)
    // Tabs fill the width as in designs 04/07/09, and all four still fit at 360 dp (no tab cut at the edges).
    tabs.addOnLayoutChangeListener { _, l, _, r, _, ol, _, orr, _ -> if (r - l != orr - ol) top.post { top.suslikFitPadding(r - l, Screen.dp(8f)) } }
    tabsWrap.addView(tabs)
    if (!glassTabs) {
      val shadow = ShadowView(context)
      shadow.setSimpleBottomTransparentShadow(false)
      shadow.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(6f)).also { it.topMargin = tabsHeight }
      addThemeInvalidateListener(shadow)
      tabsWrap.addView(shadow)
    } else {
      addThemeInvalidateListener(tabsWrap)
    }
    content.addView(tabsWrap)

    val first = startTab().coerceIn(0, pages.size - 1)
    pager.setCurrentItem(first, false)
    top.setSelectionFactor(first.toFloat())
    collapseStart = startCollapsed() && pages[first].screen == null
    applyFactor(if (pages[first].screen != null || collapseStart) 0f else 1f)
    onViewReady(content)
    return content
  }

  /** The view exists; load data here. */
  protected open fun onViewReady(content: FrameLayoutFix) {}

  /** Swipe back from the header, from the first tab, or from the screen edge (as on a Telegram X profile). */
  override fun canSlideBackFrom(navigationController: NavigationController, x: Float, y: Float): Boolean {
    val tabsTop = HeaderView.getSize(true) + tabsWrap.translationY + stripRoomTop
    return y < tabsTop || (pager.currentItem == 0 && pagerOffset == 0f) || x <= Screen.dp(12f)
  }

  override fun destroy() {
    super.destroy()
    headerCell.performDestroy()
    pages.forEach { p ->
      p.list.adapter = null
      p.screen?.second?.destroy()
    }
  }

  // ---------------------------------------------------------------- tabs and pages

  /** A [tabCounter] changed: its tab is drawn again (laid out again when its width changed). */
  protected fun tabCounterChanged(tab: Int, sizeChanged: Boolean) {
    if (!::tabs.isInitialized) return
    if (sizeChanged) tabs.topView.requestItemLayoutAt(tab)
    tabs.topView.invalidate()
  }

  /** Shows these rows in a list tab. */
  protected fun setRows(tab: Int, rows: List<ListItem>) = pages.getOrNull(tab)?.set(rows)

  /** A screen tab changed (e.g. the transcript chat arrived): asks [screenTab] again. */
  protected fun refreshTab(tab: Int) {
    val p = pages.getOrNull(tab) ?: return
    p.screen?.second?.let { if (it.isFocused) it.onBlur() }
    p.attachScreen()
    pager.adapter?.notifyDataSetChanged()
    if (tab == pager.currentItem) {
      if (p.screen != null) applyFactor(0f)
      if (focused) p.screen?.second?.onFocus()
    }
  }

  protected fun selectTab(index: Int, animated: Boolean) {
    if (!::pager.isInitialized || pager.currentItem == index) return
    collapseStart = false
    tabs.topView.setFromTo(pager.currentItem, index)
    align(index)
    pager.setCurrentItem(index, animated)
    if (!animated) tabs.topView.setSelectionFactor(index.toFloat())
  }

  /** How far a list is scrolled into its header spacer (more than [sizeDiff] = header collapsed); a screen tab is collapsed. */
  private fun scrollOf(p: Page): Int {
    if (p.screen != null) return sizeDiff
    val first = (p.list.layoutManager as LinearLayoutManager).findViewByPosition(0) ?: return Int.MAX_VALUE / 2
    return -first.top
  }

  private fun factorOf(p: Page) = (1f - minOf(scrollOf(p), sizeDiff).toFloat() / sizeDiff).coerceIn(0f, 1f)

  /** Brings [target] to the current page's header position, so switching tabs never moves the header. */
  private fun align(target: Int) {
    val t = pages.getOrNull(target) ?: return
    if (t.screen != null) return
    val cur = pages[pager.currentItem]
    if (t === cur) return
    val s = minOf(scrollOf(cur), sizeDiff)
    val ts = scrollOf(t)
    if ((s < sizeDiff || ts < sizeDiff) && ts != s) (t.list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(0, -s)
  }

  private var pagerOffset = 0f
  private var aligned = -1

  override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
    val wasSwiping = pagerOffset != 0f
    pagerOffset = positionOffset
    if (positionOffset != 0f) {
      val other = if (position == pager.currentItem) position + 1 else position
      if (aligned != other) {
        aligned = other
        align(other)
      }
      // A screen tab coming in takes the header down with the swipe.
      val a = factorOf(pages[position])
      val b = pages.getOrNull(position + 1)?.let { factorOf(it) } ?: a
      applyFactor(a + (b - a) * positionOffset)
    } else {
      aligned = -1
      // Settled on a page (also back on the one a swipe started from, which selects nothing): the header is that page's,
      // not where the last frame of the swipe left it (a swipe towards Files let go early left the header part folded
      // over a gap, capture qa-chatinfo-03 of 2026-11-16). Only after a swipe: the pager's first call, before any list is
      // laid out, folded the header of every page as it opened (no cover, the avatar in the corner, 2026-11-16 run 3).
      if (wasSwiping) pages.getOrNull(position)?.let { applyFactor(factorOf(it)) }
    }
    tabs.topView.setSelectionFactor(position + positionOffset)
  }

  override fun onPageSelected(position: Int) {
    collapseStart = false
    applyFactor(factorOf(pages[position]))
    pages.forEachIndexed { i, p ->
      val c = p.screen?.second ?: return@forEachIndexed
      if (i == position && focused && !c.isFocused) c.onFocus() else if (i != position && c.isFocused) c.onBlur()
    }
    onTabSelected(position)
  }

  override fun onPageScrollStateChanged(state: Int) {}

  override fun onPagerItemClick(index: Int) = selectTab(index, true)

  private inner class Page(val index: Int) {
    val adapter: SettingsAdapter
    val list = CustomRecyclerView(context())
    var screen: Pair<View, ViewController<*>>? = null
    private val screenWrap = FrameLayoutFix(context())
    val view: View get() = if (screen != null) screenWrap else list
    private val footer = ListItem(ListItem.TYPE_PADDING).setHeight(0)

    init {
      list.layoutManager = LinearLayoutManager(context(), RecyclerView.VERTICAL, false)
      list.itemAnimator = null
      list.overScrollMode = View.OVER_SCROLL_NEVER
      list.isVerticalScrollBarEnabled = false
      list.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
      screenWrap.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
      adapter = object : SettingsAdapter(this@SusProfilePager) {
        override fun setValuedSetting(item: ListItem, view: SettingView, isUpdate: Boolean) = bindSetting(item, view)
        override fun initCustom(parent: ViewGroup, customViewType: Int): SettingHolder = SettingHolder(createRow(customViewType))
        override fun modifyCustom(holder: SettingHolder, position: Int, item: ListItem, customViewType: Int, view: View, isUpdate: Boolean) =
          bindRow(item, view)
        override fun setHeaderText(item: ListItem, view: android.widget.TextView, isUpdate: Boolean) {
          super.setHeaderText(item, view, isUpdate)
          filledHeader(view)
        }
      }
      list.adapter = adapter
      me.jagajaga.suslik.ui.glass.GlassCards.attachUnderCover(list) // rounded inset cards (design/mockups/liquid)
      // Page blocks (a recording's summary) drawn as on an Instant View page: filling, list indents and bullets.
      list.addItemDecoration(org.thunderdog.challegram.ui.InstantViewController.newPageDecoration(list, this@SusProfilePager) { v ->
        // Section headers join the page block they head. Not a title of a Deep glass card, inside it (right after its top
        // shadow) or above it (right before): its square filling was a pale band over the card's rounded top or across
        // the page between two cards (chat info "Meeting", person "What we know", visual QA 2026-11-16).
        (v.tag as? ListItem)?.viewType == ListItem.TYPE_HEADER && !(me.jagajaga.suslik.ui.glass.GlassPages.cardsOn() &&
          list.getChildAdapterPosition(v).let { at ->
            at >= 0 && (adapter.items.getOrNull(at - 1)?.viewType == ListItem.TYPE_SHADOW_TOP || adapter.items.getOrNull(at + 1)?.viewType == ListItem.TYPE_SHADOW_TOP)
          })
      })
      list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
          if (newState == RecyclerView.SCROLL_STATE_DRAGGING) collapseStart = false
        }
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
          if (collapseStart && index == pager.currentItem) {
            keepCollapsed()
            return
          }
          if (index == pager.currentItem && pagerOffset == 0f) {
            val f = factorOf(this@Page)
            if (f != factor) applyFactor(f)
          }
        }
      })
      list.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom -> if (bottom - top != oldBottom - oldTop) list.post { fitFooter() } }
      attachScreen()
      set(emptyList())
    }

    fun attachScreen() {
      val s = screenTab(index)
      if (s?.second === screen?.second) return
      screen?.second?.destroy()
      screenWrap.removeAllViews()
      screen = s
      if (s != null) {
        val c = s.second
        c.setParentWrapper(this@SusProfilePager)
        c.bindThemeListeners(this@SusProfilePager)
        (s.first.parent as? ViewGroup)?.removeView(s.first)
        // Under the tabs; the header above is collapsed while this tab shows.
        screenWrap.addView(s.first, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).also { it.topMargin = tabsHeight + sectionGap })
        navigationController?.let { c.onAttachStateChanged(it, true) }
      }
    }

    fun set(rows: List<ListItem>) {
      val items = ArrayList<ListItem>(rows.size + 2)
      items += ListItem(ListItem.TYPE_PADDING).setHeight(sizeDiff + tabsHeight)
      items += rows
      items += footer
      // A reload in place (a section folded open, a line struck) keeps the reader where they were.
      val lm = list.layoutManager as LinearLayoutManager
      val at = lm.findFirstVisibleItemPosition()
      val top = lm.findViewByPosition(at)?.top
      adapter.setItems(items, false)
      if (at >= 0 && top != null && at < items.size) lm.scrollToPositionWithOffset(at, top)
      list.post { fitFooter() }
    }

    /** A blank tail on short pages, so every page can scroll the header away like the profile's. */
    fun fitFooter() {
      if (list.height == 0) return
      val lm = list.layoutManager as LinearLayoutManager
      val content = (0 until adapter.itemCount - 1).sumOf { i -> lm.findViewByPosition(i)?.height ?: heightOf(adapter.items[i]) }
      val need = maxOf(0, list.height + sizeDiff - content)
      if (need != footer.height) {
        footer.setHeight(need)
        adapter.notifyItemChanged(adapter.itemCount - 1)
      }
      if (collapseStart && index == pager.currentItem) list.post { keepCollapsed() }
    }

    /** Opened collapsed: the list scrolled exactly past the header spacer, header at its compact size. */
    fun keepCollapsed() {
      if (!collapseStart) return
      if (scrollOf(this) != sizeDiff) (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(0, -sizeDiff)
      if (factor != 0f) applyFactor(0f)
    }
  }

  private fun heightOf(item: ListItem): Int = rowHeight(item)
    ?: if (item.viewType == ListItem.TYPE_DESCRIPTION_CENTERED) Screen.dp(56f)
    else runCatching { SettingHolder.measureHeightForType(item) }.getOrElse { Screen.dp(56f) }

  /** Section headers on the page's filling, as on a Telegram X profile (no grey band). */
  protected open fun filledHeader(view: android.widget.TextView) {}

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {}
  override fun onMenuItemPressed(id: Int, view: View) {}
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.ExpressiveFrost
import me.jagajaga.suslik.ui.glass.ExpressiveShell
import me.jagajaga.suslik.ui.glass.GlassShadow
import me.jagajaga.suslik.ui.glass.Symbols
import org.thunderdog.challegram.BaseActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MainController
import org.thunderdog.challegram.ui.RecyclerViewController

/** A tab whose round button does something else than start a new chat. */
interface SusTabAction {
  /** A symbol of [Symbols] on the button. */
  val tabActionSymbol: Int
  val tabActionLabel: String
  fun onTabAction(view: View)
}

/**
 * The floating bar at the bottom of the four tabs ([SusDrawer.TABS]) and the button beside it (a new chat; on Agents a new
 * agent). It is part of each tab's own screen, so it leaves with the screen when a page opens over it and comes back under
 * the finger on a swipe back; between tabs the screens fade, and the bar stays where it is.
 *
 * NavigationController puts it in ([attach]) and lets the tab's content end above it: the bar's height is part of the
 * screen's bottom inset. It goes while the tab searches or selects ([setCovered]).
 */
@SuppressLint("ViewConstructor")
class SusTabBar private constructor(private val screen: ViewController<*>) : FrameLayout(screen.context() as Context) {
  private val activeId = SusDrawer.activeTab(screen)
  private val tabs = SusDrawer.TABS.map { SusTabBarItem(this, it, it == activeId) }
  private val fab = SusTabBarItem(this, R.id.btn_suslikTabFab, false)
  /** The bar itself takes the touches between its tabs: they never reach the list under it. */
  private val plate = View(context).also { it.isClickable = true; it.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
  private val bar = RectF()
  private val fabRect = RectF()
  private val shadowPaint = Paint(Paint.FILTER_BITMAP_FLAG)
  private val frost = ExpressiveFrost(this)
  private val onCounts: () -> Unit = { update() }
  /** The system's own bar under this one, in px. */
  private var inset = 0

  init {
    id = R.id.view_suslikTabBar
    setWillNotDraw(false)
    clipChildren = false
    addView(plate)
    for (t in tabs) addView(t)
    addView(fab)
    tabs.forEach { t -> t.setOnClickListener { onTab(t.id) } }
    fab.setOnClickListener { onFab() }
    update()
    // The other look has another height: the lists under it end elsewhere too.
    ExpressiveShell.restyle(this, { (screen.context() as? BaseActivity)?.navigation()?.applyBottomInset(screen) }, { ExpressiveShell.repaint(this) })
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    frost.attach()
    SusDrawer.listen(onCounts)
    (screen.context() as? BaseActivity)?.let { SusDrawer.refresh(it) }
    update()
  }

  override fun onDetachedFromWindow() {
    SusDrawer.unlisten(onCounts)
    frost.detach()
    super.onDetachedFromWindow()
  }

  private fun update() {
    for (t in tabs) t.update(titleOf(t.id), symbolOf(t.id), SusDrawer.unreadCount(t.id))
    val own = screen as? SusTabAction
    val agents = activeId == R.id.btn_suslikAgents
    fab.update(own?.tabActionLabel ?: if (agents) "New agent" else "New chat", own?.tabActionSymbol ?: if (agents) Symbols.ADD else Symbols.EDIT, 0)
  }

  private fun onTab(id: Int) {
    val activity = screen.context() as? BaseActivity ?: return
    if (activity.navigation().isAnimating || activity.navigation().currentStackItem !== screen) return
    if (id == activeId) scrollToTop() else SusDrawer.onClick(activity, id)
  }

  private fun scrollToTop() {
    when (val s = screen) {
      is MainController -> s.onPagerItemClickToTop()
      is RecyclerViewController<*> -> s.onScrollToTopRequested()
    }
  }

  private fun onFab() {
    val activity = screen.context() as? BaseActivity ?: return
    if (activity.navigation().isAnimating || activity.navigation().currentStackItem !== screen) return
    val s: Any = screen
    when {
      s is SusTabAction -> s.onTabAction(fab)
      activeId == R.id.btn_suslikAgents && s is Menu -> s.onMenuItemPressed(R.id.menu_btn_suslikNewAgent, fab)
      else -> SusActions.newChat(screen)
    }
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    val h = (Expressive.dp(Expressive.BAR_HEIGHT) + bottom(inset) + room()).toInt()
    place(w.toFloat())
    fun View.fit(ww: Float, hh: Float) = measure(MeasureSpec.makeMeasureSpec(ww.toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(hh.toInt(), MeasureSpec.EXACTLY))
    plate.fit(bar.width(), bar.height())
    fab.fit(fabRect.width(), fabRect.height())
    val widths = widths()
    tabs.forEachIndexed { i, t -> t.fit(widths[i], itemHeight()) }
    setMeasuredDimension(w, h)
  }

  /** The bar and the button; on a wide screen they stay together in the middle. */
  private fun place(w: Float) {
    val m = Expressive.dp(Expressive.BAR_MARGIN); val size = Expressive.dp(Expressive.BAR_HEIGHT)
    val whole = minOf(w - m * 2, Expressive.dp(MAX_WIDTH))
    val l = (w - whole) / 2f; val top = room()
    bar.set(l, top, l + whole - size - Expressive.dp(fabGap()), top + size)
    fabRect.set(l + whole - size, top, l + whole, top + size)
    if (Lang.rtl()) {
      bar.set(w - bar.right, bar.top, w - bar.left, bar.bottom)
      fabRect.set(w - fabRect.right, fabRect.top, w - fabRect.left, fabRect.bottom)
    }
  }

  /** The open tab is as wide as its name needs; the name goes when the bar is too narrow for it. */
  private fun widths(): List<Float> {
    val room = bar.width() - Expressive.dp(itemPad()) * 2
    if (Expressive.oneUi()) return tabs.map { (room - Expressive.dp(2f) * (tabs.size - 1)) / tabs.size }
    val small = Expressive.dp(ITEM_WIDTH)
    val open = tabs.firstOrNull { it.open }
    open?.named = true
    if (open != null && open.wanted() + small * (tabs.size - 1) > room) open.named = false
    val sum = tabs.sumOf { (if (it.open) maxOf(small, it.wanted()) else small).toDouble() }.toFloat()
    val fit = if (sum > room) room / sum else 1f
    return tabs.map { (if (it.open) maxOf(small, it.wanted()) else small) * fit }
  }

  override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
    place(width.toFloat())
    plate.layout(bar.left.toInt(), bar.top.toInt(), bar.left.toInt() + plate.measuredWidth, bar.top.toInt() + plate.measuredHeight)
    fab.layout(fabRect.left.toInt(), fabRect.top.toInt(), fabRect.left.toInt() + fab.measuredWidth, fabRect.top.toInt() + fab.measuredHeight)
    val pad = Expressive.dp(itemPad())
    val gap = (bar.width() - pad * 2 - tabs.sumOf { it.measuredWidth }) / (tabs.size - 1)
    var x = bar.left + pad
    val y = (bar.centerY() - itemHeight() / 2f).toInt()
    for (t in if (Lang.rtl()) tabs.asReversed() else tabs) {
      t.layout(x.toInt(), y, x.toInt() + t.measuredWidth, y + t.measuredHeight)
      x += t.measuredWidth + gap
    }
  }

  /** Over the bar: for its shadow, and for the page's colour that rises behind it. */
  private fun room(): Float = maxOf(Expressive.dp(24f), Expressive.dp(if (Expressive.oneUi()) 120f else 96f) - Expressive.dp(Expressive.BAR_HEIGHT) - bottom(inset))

  override fun onDraw(c: Canvas) {
    val r = Expressive.roles()
    val w = width.toFloat(); val h = height.toFloat()
    val fabRadius = Expressive.dp(Expressive.FAB_RADIUS)
    val fade = { on: Canvas -> ExpressiveShell.fade(on, w, 0f, h) }
    if (Expressive.oneUi()) {
      frost.record(c, bar.top, bar.bottom, fade)
      fade(c)
      for ((box, corner) in listOf(bar to bar.height() / 2f, fabRect to fabRadius)) {
        GlassShadow.drawNine(c, box, corner, Expressive.dp(18f), Expressive.dp(4f), if (Expressive.isDark()) 0x59000000 else 0x210A0E1E, shadowPaint)
        frost.draw(c, box, corner)
      }
      return
    }
    fade(c)
    val shadow = if (Expressive.isDark()) 0x66000000 else 0x33000000
    GlassShadow.drawNine(c, bar, bar.height() / 2f, Expressive.dp(18f), Expressive.dp(6f), shadow, shadowPaint)
    GlassShadow.drawNine(c, fabRect, fabRadius, Expressive.dp(18f), Expressive.dp(6f), shadow, shadowPaint)
    ExpressiveShell.pill(c, bar, bar.height() / 2f, r.surfaceContainerHighest)
    ExpressiveShell.pill(c, fabRect, fabRadius, r.primary)
  }

  private var covered = false

  private fun cover(on: Boolean) {
    if (covered == on) return
    covered = on
    animate().cancel()
    if (!on) visibility = VISIBLE
    animate().alpha(if (on) 0f else 1f).setDuration(150L).withEndAction { if (covered) visibility = GONE }.start()
  }

  companion object {
    private const val MAX_WIDTH = 560f
    private const val ITEM_WIDTH = 46f
    private fun fabGap() = if (Expressive.oneUi()) 12f else 8f
    private fun itemPad() = if (Expressive.oneUi()) 5f else 6f
    private fun itemHeight() = Expressive.dp(if (Expressive.oneUi()) 48f else 40f)

    /** From the screen's bottom to the bar: clear of the gesture line and not lower than the design has it, clear of the three buttons. */
    private fun bottom(inset: Int): Float = if (inset <= Expressive.dp(32f)) maxOf(Expressive.dp(20f), inset.toFloat()) else inset + Expressive.dp(8f)

    /** The one way to tell a tab its insets: its content ends above the floating bar, unless the keyboard covers it. */
    @JvmStatic fun setInsets(screen: ViewController<*>, bottom: Int, withoutIme: Int) {
      val bar = attach(screen, withoutIme)
      screen.setBottomInset(if (bottom > withoutIme) bottom else bottom + bar, withoutIme + bar)
    }

    /**
     * Puts the bar into a tab's screen, over the system's own of [inset] px. Returns what the bar takes from the bottom of
     * the tab beyond it, with a little air: the last row can be scrolled clear of it.
     */
    private fun attach(screen: ViewController<*>, inset: Int): Int {
      val root = screen.getValue() as? FrameLayout ?: return 0
      val bar = of(root) ?: SusTabBar(screen).also {
        // Over the page, under what floats on it (the chat list's suggestions, the "offline" capsule).
        root.addView(it, if (screen is MainController) 1 else -1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
      }
      if (bar.inset != inset) {
        bar.inset = inset
        bar.requestLayout()
      }
      return (bottom(inset) - inset + Expressive.dp(Expressive.BAR_HEIGHT + 8f)).toInt()
    }

    private fun of(root: ViewGroup): SusTabBar? {
      for (i in root.childCount - 1 downTo 0) (root.getChildAt(i) as? SusTabBar)?.let { return it }
      return null
    }

    /** The tab searches or selects ([on]): the bar makes room for the keyboard, the results and the selection's own buttons. */
    @JvmStatic fun setCovered(screen: ViewController<*>, on: Boolean) {
      if (!screen.isSuslikTopLevel) return
      (screen.wrapUnchecked as? ViewGroup)?.let { of(it) }?.cover(on)
    }

    private fun titleOf(id: Int): String = when (id) {
      R.id.btn_suslikChats -> "Chats"
      R.id.btn_suslikInbox -> SusStrings.get(SusStrings.INBOX)
      R.id.btn_suslikAgents -> "Agents"
      else -> "More"
    }

    private fun symbolOf(id: Int): Int = when (id) {
      R.id.btn_suslikChats -> Symbols.CHAT_BUBBLE
      R.id.btn_suslikInbox -> Symbols.INBOX
      R.id.btn_suslikAgents -> Symbols.BOLT
      else -> Symbols.APPS
    }
  }
}

/** One tab of [SusTabBar], or its round button: a symbol, the open tab's name on its pill, a count on the corner. */
@SuppressLint("ViewConstructor")
class SusTabBarItem(parent: SusTabBar, id: Int, val open: Boolean) : View(parent.context) {
  private val button = id == R.id.btn_suslikTabFab
  private var title = ""
  private var symbol = 0
  private var count = 0
  /** Whether the open tab shows its name (there is room). */
  var named = true
  private val rect = RectF()
  private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)

  init {
    this.id = id
    isClickable = true
    isSelected = open
  }

  override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name
  override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
    super.onInitializeAccessibilityNodeInfo(info)
    if (!button) androidx.core.view.accessibility.AccessibilityNodeInfoCompat.wrap(info).roleDescription = "Tab"
  }

  fun update(title: String, symbol: Int, count: Int) {
    contentDescription = if (button) title else SusDrawer.describe(id, title)
    if (this.title == title && this.symbol == symbol && this.count == count) return
    val resize = this.title != title || open
    this.title = title
    this.symbol = symbol
    this.count = count
    if (resize) requestLayout()
    invalidate()
  }

  private fun titlePaint(): Paint = text.also {
    it.typeface = Fonts.getRobotoMedium()
    it.textSize = Expressive.dp(13.5f)
    it.textAlign = Paint.Align.LEFT
  }

  fun wanted(): Float = if (open && named) Expressive.dp(14f) * 2 + Expressive.dp(SYMBOL) + nameGap() + titlePaint().measureText(title) else 0f

  /** Between the symbol and the name: more when a count stands on the symbol's corner. */
  private fun nameGap(): Float = Expressive.dp(6f) + if (count > 0) maxOf(0f, countWidth() / 2f - Expressive.dp(3f)) else 0f

  private fun countText() = if (count > 99) "99+" else count.toString()

  private fun countWidth(): Float {
    text.typeface = Fonts.getRobotoBold()
    text.textSize = Expressive.dp(10f)
    return maxOf(Expressive.dp(15f), text.measureText(countText()) + Expressive.dp(8f))
  }

  override fun drawableStateChanged() {
    super.drawableStateChanged()
    invalidate()
  }

  override fun onDraw(c: Canvas) {
    val r = Expressive.roles()
    val w = width.toFloat(); val h = height.toFloat()
    rect.set(0f, 0f, w, h)
    val one = Expressive.oneUi()
    val on = if (one) r.onSurface else if (button) r.onPrimary else if (open) r.onSecondaryContainer else r.onSurfaceVariant
    val radius = if (button) Expressive.dp(Expressive.FAB_RADIUS) else h / 2f
    if (open) ExpressiveShell.pill(c, rect, radius, if (one) Expressive.highlight() else r.secondaryContainer)
    if (isPressed) ExpressiveShell.pill(c, rect, radius, Expressive.fade(on, .12f))
    val size = Expressive.dp(if (one) (if (button) 24f else 22f) else if (button) 22f else SYMBOL)
    val rtl = Lang.rtl()
    var cx = w / 2f
    var cy = h / 2f
    if (one && !button) { // the name under every symbol
      cy = h / 2f - Expressive.dp(7f)
      ExpressiveShell.centred(c, title, cx, h / 2f + Expressive.dp(11.5f), 11f, if (open) ExpressiveShell.Weight.BOLD else ExpressiveShell.Weight.MEDIUM, on)
    } else if (open && named) {
      val gap = nameGap()
      val content = size + gap + titlePaint().measureText(title)
      val l = (w - content) / 2f
      cx = if (rtl) w - l - size / 2f else l + size / 2f
      text.color = on
      val fm = text.fontMetrics
      c.drawText(title, if (rtl) l else l + size + gap, h / 2f - (fm.ascent + fm.descent) / 2f, text)
    }
    Expressive.drawSymbol(c, symbol, cx, cy, size, on, open || button && !one)
    if (count > 0) drawCount(c, cx + (if (rtl) -1 else 1) * size / 2f, cy - size / 2f + Expressive.dp(if (one) 3f else 1f), if (one) 0 else if (open) r.secondaryContainer else r.surfaceContainerHighest)
  }

  /** The count on the symbol's corner, parted from it by a ring of what is [under] it (none on glass). */
  private fun drawCount(c: Canvas, cx: Float, cy: Float, under: Int) {
    val s = countText()
    val hw = countWidth() / 2f
    val hh = Expressive.dp(7.5f)
    text.textAlign = Paint.Align.CENTER
    val ring = Expressive.dp(1.5f)
    rect.set(cx - hw - ring, cy - hh - ring, cx + hw + ring, cy + hh + ring)
    ExpressiveShell.pill(c, rect, hh + ring, under)
    rect.inset(ring, ring)
    ExpressiveShell.pill(c, rect, hh, Expressive.badge())
    text.color = Expressive.onBadge()
    val fm = text.fontMetrics
    c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, text)
  }

  private companion object {
    const val SYMBOL = 21f
  }
}

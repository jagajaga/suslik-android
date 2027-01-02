/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.ChatGroups
import org.thunderdog.challegram.R
import org.thunderdog.challegram.core.Lang

private fun px(v: Float) = Expressive.dp(v).toInt()

/**
 * The chat list's header. Material: one search field with the owner's picture and a microphone in it. One UI: the page's
 * title, and a pill with the search and the picture at its end. A tap on it searches, on the picture opens More, on the
 * microphone starts a spoken message in a new chat.
 */
// feature: chats.list
@SuppressLint("ViewConstructor")
class ExpressiveChatsHeader(context: Context) : FrameLayout(context) {
  private val one get() = Expressive.oneUi()
  private val pictureSize get() = if (one) 32f else 35f

  /** The field (One UI: the pill) itself. */
  private inner class Field : ExpressiveButton(context) {
    init { contentDescription = HINT }
    override fun onDraw(c: Canvas) {
      val r = Expressive.roles()
      val w = width.toFloat(); val h = height.toFloat()
      ExpressiveShell.raised(c, 0f, 0f, w, h, h / 2f)
      if (isPressed) ExpressiveShell.pill(c, 0f, 0f, w, h, h / 2f, ExpressiveShell.pressed(r.onSurface))
      val rtl = Lang.rtl()
      if (one) {
        val x = Expressive.dp(13f + 11f)
        Expressive.drawSymbol(c, Symbols.SEARCH, if (rtl) w - x else x, h / 2f, Expressive.dp(22f), r.onSurface, false)
        return
      }
      val a = Expressive.dp(5f + 35f + 10f); val b = Expressive.dp(15f + 21f + 10f)
      ExpressiveShell.line(c, HINT, if (rtl) b else a, w - if (rtl) a else b, ExpressiveShell.baseline(h / 2f, 15f, ExpressiveShell.Weight.REGULAR), 15f, ExpressiveShell.Weight.REGULAR, r.onSurfaceVariant)
    }
  }

  private inner class Mic : ExpressiveButton(context) {
    init { contentDescription = "Speak to Suslik" }
    override fun onDraw(c: Canvas) {
      val r = Expressive.roles()
      if (isPressed) ExpressiveShell.pill(c, width / 2f - Expressive.dp(18f), height / 2f - Expressive.dp(18f), width / 2f + Expressive.dp(18f), height / 2f + Expressive.dp(18f), Expressive.dp(18f), ExpressiveShell.pressed(r.onSurface))
      Expressive.drawSymbol(c, Symbols.MIC, width / 2f, height / 2f, Expressive.dp(21f), r.onSurfaceVariant, false)
    }
  }

  val field: View = Field()
  val mic: View = Mic()
  val picture = ExpressiveOwner(context, { pictureSize }, "More")

  init {
    setWillNotDraw(false)
    clipChildren = false
    layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(56f), Gravity.TOP)
    addView(field); addView(mic); addView(picture)
    ExpressiveShell.restyle(this)
  }

  override fun onMeasure(w: Int, h: Int) {
    val width = MeasureSpec.getSize(w)
    setMeasuredDimension(width, px(56f))
    val speaks = if (one) GONE else VISIBLE
    if (mic.visibility != speaks) mic.visibility = speaks
    fun View.fit(ww: Int, hh: Int) = measure(MeasureSpec.makeMeasureSpec(ww, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY))
    if (one) field.fit(px(13f + 22f + 13f + 32f + 5f), px(42f)) else field.fit(width - px(10f) * 2, px(44f))
    picture.fit(px(44f), px(44f))
    mic.fit(px(44f), px(44f))
  }

  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    val rtl = Lang.rtl()
    /** Puts [v] with its middle [x] from the start (or the end) of the header. */
    fun View.at(x: Float, y: Float, end: Boolean) {
      val cx = if (end != rtl) width() - x else x
      val a = Math.round(cx - measuredWidth / 2f); val top = Math.round(y - measuredHeight / 2f)
      layout(a, top, a + measuredWidth, top + measuredHeight)
    }
    if (one) {
      field.at(Expressive.dp(12f) + field.measuredWidth / 2f, Expressive.dp(27f), true)
      picture.at(Expressive.dp(12f + 5f + 16f), Expressive.dp(27f), true)
    } else {
      field.at(width / 2f, Expressive.dp(26f), false)
      picture.at(Expressive.dp(10f + 5f + 17.5f), Expressive.dp(26f), false)
      mic.at(Expressive.dp(10f + 15f + 10.5f), Expressive.dp(26f), true)
    }
  }

  private fun width() = measuredWidth

  override fun onDraw(c: Canvas) {
    if (!one) return
    val a = Expressive.dp(20f); val b = Expressive.dp(12f) + field.measuredWidth + Expressive.dp(10f)
    ExpressiveShell.line(c, "Chats", if (Lang.rtl()) b else a, width - if (Lang.rtl()) a else b, ExpressiveShell.baseline(Expressive.dp(27f), 27f, ExpressiveShell.Weight.BOLD), 27f, ExpressiveShell.Weight.BOLD, Expressive.roles().onSurface)
  }

  private companion object { const val HINT = "Search or ask Suslik" }
}

/** One folder on a chip: its words, the symbol before them (or an emoji with none), its unread chats. */
data class FolderChip(val title: String, val symbol: Int, val count: Int)

/**
 * The chat folders as chips in one scrolling line over the list; the open one is filled and the fill moves with the
 * finger between pages. When they do not all fit, a round button at the end lists them.
 */
// feature: chats.folders
@SuppressLint("ViewConstructor")
class ExpressiveFolders(context: Context, private val pick: (Int) -> Unit, private val hold: (Int) -> Unit, private val all: (View) -> Unit) : FrameLayout(context) {
  private var chips = listOf<FolderChip>()
  private var at = 0f
  /** The open chip has yet to be brought into view. */
  private var due = true

  private class Row(context: Context) : ViewGroup(context) {
    override fun onMeasure(w: Int, h: Int) {
      val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
      for (i in 0 until childCount) getChildAt(i).measure(free, free)
      setMeasuredDimension(wanted(), px(TOP + 32f + BOTTOM))
    }
    fun wanted(): Int = px(10f) * 2 + (0 until childCount).sumOf { getChildAt(it).measuredWidth } + px(GAP) * maxOf(0, childCount - 1)
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
      var x = px(10f)
      val order = if (Lang.rtl()) (childCount - 1 downTo 0) else (0 until childCount)
      for (i in order) {
        val v = getChildAt(i)
        v.layout(x, px(TOP), x + v.measuredWidth, px(TOP) + v.measuredHeight)
        x += v.measuredWidth + px(GAP)
      }
    }
  }

  private inner class Chip(val index: Int) : ExpressiveButton(context) {
    private val chip get() = chips[index]
    /** How much it is the open one, 0..1. */
    val on get() = maxOf(0f, 1f - Math.abs(at - index))
    init {
      setOnClickListener { pick(index) }
      setOnLongClickListener { hold(index); true }
      describe()
    }
    /** The name, cut when it is long so that one folder never fills the line, and its count, always whole. */
    private fun text(): String {
      val key = Triple(chip, Expressive.oneUi(), px(NAME))
      if (key != fitFor) { fitFor = key; fit = fitted() }
      return fit
    }
    private var fitFor: Any? = null
    private var fit = ""
    private fun fitted(): String {
      val weight = if (Expressive.oneUi()) ExpressiveShell.Weight.BOLD else ExpressiveShell.Weight.MEDIUM
      val whole = ChatGroups.withCount(chip.title, chip.count)
      if (ExpressiveShell.width(whole, size(), weight) <= px(NAME)) return whole
      var n = chip.title.length
      while (n > 1) {
        n = chip.title.offsetByCodePoints(n, -1)
        val cut = ChatGroups.withCount(chip.title.substring(0, n).trimEnd() + "…", chip.count)
        if (ExpressiveShell.width(cut, size(), weight) <= px(NAME)) return cut
      }
      return whole
    }
    private fun size() = if (Expressive.oneUi()) 14f else 13.5f
    private fun pad() = if (Expressive.oneUi()) 13f else 12f
    private fun weight() = if (Expressive.oneUi() && on > .5f) ExpressiveShell.Weight.BOLD else ExpressiveShell.Weight.MEDIUM
    private fun icon() = chip.symbol != 0 && !Expressive.oneUi()
    fun describe() { contentDescription = chip.title + if (chip.count > 0) ", ${chip.count} unread" else ""; isSelected = on > .5f }
    override fun onMeasure(w: Int, h: Int) {
      // As wide as its bold words, so that nothing moves when it is picked.
      val words = ExpressiveShell.width(text(), size(), if (Expressive.oneUi()) ExpressiveShell.Weight.BOLD else ExpressiveShell.Weight.MEDIUM)
      setMeasuredDimension(Math.ceil((Expressive.dp(pad()) * 2 + words + if (icon()) Expressive.dp(16f + 5f) else 0f).toDouble()).toInt(), px(32f))
    }
    override fun onDraw(c: Canvas) {
      val r = Expressive.roles()
      val w = width.toFloat(); val h = height.toFloat()
      val color: Int
      if (Expressive.oneUi()) {
        if (on > 0f) ExpressiveShell.pill(c, 0f, 0f, w, h, h / 2f, Expressive.fade(Expressive.highlight(), on))
        color = mix(r.onSurfaceVariant, r.onSurface, on)
        if (isPressed) ExpressiveShell.pill(c, 0f, 0f, w, h, h / 2f, ExpressiveShell.pressed(r.onSurface))
      } else {
        val radius = Expressive.dp(16f - 6f * on)
        ExpressiveShell.pill(c, 0f, 0f, w, h, radius, mix(r.surfaceContainerHigh, r.primary, on))
        color = mix(r.onSurface, r.onPrimary, on)
        if (isPressed) ExpressiveShell.pill(c, 0f, 0f, w, h, radius, ExpressiveShell.pressed(color))
      }
      if (!icon()) { ExpressiveShell.centred(c, text(), w / 2f, h / 2f, size(), weight(), color); return }
      val rtl = Lang.rtl()
      val cx = Expressive.dp(pad() + 8f)
      Expressive.drawSymbol(c, chip.symbol, if (rtl) w - cx else cx, h / 2f, Expressive.dp(16f), color, on > .5f)
      val a = Expressive.dp(pad() + 16f + 5f); val b = Expressive.dp(pad()) - 2f
      ExpressiveShell.line(c, text(), if (rtl) b else a, w - if (rtl) a else b, ExpressiveShell.baseline(h / 2f, size(), weight()), size(), weight(), color)
    }
  }

  private val row = Row(context)
  private val scroll = object : HorizontalScrollView(context) {
    override fun getSolidColor() = Expressive.roles().surface
  }.also {
    it.isHorizontalScrollBarEnabled = false
    it.overScrollMode = OVER_SCROLL_NEVER
    it.isHorizontalFadingEdgeEnabled = true
    it.setFadingEdgeLength(px(14f))
    it.addView(row)
  }
  private val more: View = object : ExpressiveButton(context) {
    override fun onDraw(c: Canvas) {
      val r = Expressive.roles()
      val y = Expressive.dp(TOP + 16f); val x = width / 2f; val rad = Expressive.dp(16f)
      if (!Expressive.oneUi()) ExpressiveShell.pill(c, x - rad, y - rad, x + rad, y + rad, rad, r.surfaceContainerHigh)
      if (isPressed) ExpressiveShell.pill(c, x - rad, y - rad, x + rad, y + rad, rad, ExpressiveShell.pressed(r.onSurface))
      Expressive.drawSymbol(c, Symbols.EXPAND_MORE, x, y, Expressive.dp(20f), r.onSurfaceVariant, false)
    }
  }.also {
    it.id = R.id.menu_btn_suslikFolders
    it.contentDescription = "All folders"
    it.setOnClickListener { v -> all(v) }
  }

  init { addView(scroll); addView(more) }

  fun set(now: List<FolderChip>) {
    if (now == chips) return
    val same = now.size == chips.size
    // Only other folders bring the open one into view again: a new count must not take the line from under a finger.
    if (now.map { it.title } != chips.map { it.title }) due = true
    chips = now
    if (!same) {
      row.removeAllViews()
      for (i in now.indices) row.addView(Chip(i))
    }
    each { it.describe(); it.requestLayout(); it.invalidate() }
  }

  private fun each(f: (Chip) -> Unit) { for (i in 0 until row.childCount) f(row.getChildAt(i) as Chip) }

  /** Page [position] is on screen, between two while a finger moves them. */
  fun select(position: Float) {
    if (at == position) return
    due = true
    at = position
    each { it.isSelected = it.on > .5f; it.invalidate() }
    reveal()
  }

  /** The open chip in the middle, as far as the line's ends allow; between two pages between their chips, so it moves with them. */
  private fun reveal() {
    val i = at.toInt()
    val v = row.getChildAt(i) ?: return
    // Not isLaidOut: that is lost while the chats are out of the window, and nothing lays them out again on the way back.
    if (!due || v.width == 0 || scroll.width == 0) return
    due = v.isLayoutRequested // about to change its width: once more after that
    fun middle(c: View) = (c.left + c.right) / 2f
    val next = row.getChildAt(i + 1) ?: v
    val x = middle(v) + (middle(next) - middle(v)) * (at - i)
    scroll.scrollTo((x - scroll.width / 2f).toInt(), 0)
  }

  /** Chip [i] in this view, for a tooltip; false when it is not there. */
  fun boundsOf(i: Int, out: Rect): Boolean {
    val v = row.getChildAt(i) ?: return false
    out.set(v.left - scroll.scrollX, v.top, v.right - scroll.scrollX, v.bottom)
    return true
  }

  override fun onMeasure(w: Int, h: Int) {
    val width = MeasureSpec.getSize(w)
    val height = px(TOP + 32f + BOTTOM)
    val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
    row.measure(free, free)
    val over = row.measuredWidth > width
    more.visibility = if (over) VISIBLE else GONE
    scroll.measure(MeasureSpec.makeMeasureSpec(if (over) width - px(MORE) else width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    more.measure(MeasureSpec.makeMeasureSpec(px(MORE), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    setMeasuredDimension(width, height)
  }

  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    val rtl = Lang.rtl()
    val a = if (rtl && more.visibility == VISIBLE) more.measuredWidth else 0
    scroll.layout(a, 0, a + scroll.measuredWidth, scroll.measuredHeight)
    val m = if (rtl) 0 else measuredWidth - more.measuredWidth
    more.layout(m, 0, m + more.measuredWidth, more.measuredHeight)
    if (changed) due = true
    reveal()
  }

  private companion object {
    val TOP: Float get() = if (Expressive.oneUi()) 2f else 8f
    val BOTTOM: Float get() = if (Expressive.oneUi()) 8f else 6f
    val GAP: Float get() = if (Expressive.oneUi()) 2f else 5f
    const val MORE = 46f
    /** The longest a chip's words get. */
    const val NAME = 150f
    fun mix(a: Int, b: Int, f: Float) = androidx.core.graphics.ColorUtils.blendARGB(a, b, f)
  }
}

/**
 * A line over the chats that wants something: a symbol, a few words, a button and, when it can be put away, ✕. Both of
 * them are this one: "2 things need you" and, under it, what the folders and the organiser have to say
 * (ui/SusFolderSuggestionsBanner).
 */
class ExpressiveStrip(context: Context, private val onHide: (() -> Unit)? = null) : ViewGroup(context) {
  /**
   * [words]: longest first, the first that fits is shown (the last on two lines when even that does not); [action]: the
   * button, null for none; [busy]: a turning circle in the symbol's place.
   */
  data class Content(val words: List<String>, val described: String, val symbol: Int, val tone: Expressive.Tone, val action: String?, val busy: Boolean = false)

  private var content: Content? = null
  private val hide = onHide?.let { f ->
    object : ExpressiveButton(context) {
      override fun onDraw(c: Canvas) {
        val color = content?.tone?.onCardSoft() ?: return
        val cx = width / 2f; val cy = (height + top0()) / 2f
        if (isPressed) ExpressiveShell.pill(c, cx - px(16f), cy - px(16f), cx + px(16f), cy + px(16f), Expressive.dp(16f), ExpressiveShell.pressed(color))
        Expressive.drawSymbol(c, Symbols.CLOSE, cx, cy, Expressive.dp(18f), color, false)
      }
    }.also { it.contentDescription = "Hide"; it.setOnClickListener { f() }; addView(it) }
  }
  private var turning: org.thunderdog.challegram.widget.ProgressComponentView? = null

  init {
    setWillNotDraw(false)
    isClickable = true
    visibility = GONE
  }

  fun set(now: Content?) {
    if (now == content) return
    content = now
    visibility = if (now == null) GONE else VISIBLE
    if (now == null) return
    contentDescription = now.described
    if (now.busy && turning == null) turning = org.thunderdog.challegram.widget.ProgressComponentView(context).also {
      it.id = R.id.btn_suslikTidyActivity
      it.initBig(1f)
      it.setUseStupidInvalidate()
      addView(it)
    }
    turning?.visibility = if (now.busy) VISIBLE else GONE
    turning?.setProgressColor(now.tone.onCard())
    requestLayout()
    invalidate()
  }

  override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name
  override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
  override fun dispatchSetPressed(pressed: Boolean) {} // ✕ is its own button

  /** The air over the strip, a part of its height. */
  private fun top0() = if (Expressive.oneUi()) 0f else Expressive.dp(2f)
  private fun closeWidth() = if (hide != null) Expressive.dp(36f) else 0f
  private fun iconX() = Expressive.dp(Expressive.MARGIN + (if (Expressive.oneUi()) 14f else 8f) + 15f)

  override fun onMeasure(w: Int, h: Int) {
    val height = px(if (Expressive.oneUi()) 50f else 2f + 42f)
    fun exactly(v: Int) = MeasureSpec.makeMeasureSpec(v, MeasureSpec.EXACTLY)
    hide?.measure(exactly(closeWidth().toInt()), exactly(height))
    turning?.measure(exactly(px(24f)), exactly(px(24f)))
    setMeasuredDimension(MeasureSpec.getSize(w), height)
  }

  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    val w = r - l; val rtl = Lang.rtl()
    hide?.let {
      val end = w - px(Expressive.MARGIN) - px(if (Expressive.oneUi()) 4f else 2f)
      val x = if (rtl) w - end else end - it.measuredWidth
      it.layout(x, 0, x + it.measuredWidth, it.measuredHeight)
    }
    turning?.let {
      val cx = if (rtl) w - iconX() else iconX()
      val x = (cx - it.measuredWidth / 2f).toInt(); val y = ((b - t + top0() - it.measuredHeight) / 2f).toInt()
      it.layout(x, y, x + it.measuredWidth, y + it.measuredHeight)
    }
  }

  override fun onDraw(c: Canvas) {
    val now = content ?: return
    val one = Expressive.oneUi()
    val tone = now.tone
    val m = Expressive.dp(Expressive.MARGIN)
    val t = top0(); val b = height.toFloat(); val cy = (t + b) / 2f
    val l = m; val r = width - m
    val radius = if (one) Expressive.dp(24f) else (b - t) / 2f
    ExpressiveShell.pill(c, l, t, r, b, radius, tone.card())
    val rtl = Lang.rtl()
    fun x(v: Float) = if (rtl) width - v else v
    val icon = iconX()
    if (!now.busy) {
      Expressive.drawShape(c, Expressive.Shape.SUN, x(icon), cy, Expressive.dp(15f), tone.deep())
      Expressive.drawSymbol(c, now.symbol, x(icon), cy, Expressive.dp(17f), tone.on())
    }
    val close = closeWidth()
    var z = r - Expressive.dp(if (one) 8f else 5f) - close
    now.action?.let { action ->
      val size = if (one) 13.5f else 13f
      val ba = z - ExpressiveShell.width(action, size, ExpressiveShell.Weight.BOLD) - Expressive.dp(28f); val half = Expressive.dp(16f)
      ExpressiveShell.pill(c, minOf(x(ba), x(z)), cy - half, maxOf(x(ba), x(z)), cy + half, half, if (one) tone.button2() else tone.button())
      ExpressiveShell.centred(c, action, x((ba + z) / 2f), cy, size, ExpressiveShell.Weight.BOLD, if (one) tone.onButton2() else tone.onButton())
      z = ba - Expressive.dp(9f)
    }
    val a = icon + Expressive.dp(15f + if (one) 12f else 9f)
    val medium = ExpressiveShell.Weight.MEDIUM
    val words = now.words.firstOrNull { ExpressiveShell.width(it, TEXT, medium) <= z - a }
    val from = minOf(x(a), x(z)); val to = maxOf(x(a), x(z))
    if (words != null) ExpressiveShell.line(c, words, from, to, ExpressiveShell.baseline(cy, TEXT, medium), TEXT, medium, tone.onCard())
    else {
      // Even the shortest words are too long here (a failure and its reason at 320 dp): two smaller lines.
      val (first, second) = halves(now.words.last(), z - a)
      ExpressiveShell.line(c, first, from, to, ExpressiveShell.baseline(cy - Expressive.dp(8f), SMALL, medium), SMALL, medium, tone.onCard())
      ExpressiveShell.line(c, second, from, to, ExpressiveShell.baseline(cy + Expressive.dp(8f), SMALL, medium), SMALL, medium, tone.onCard())
    }
    if (isPressed) ExpressiveShell.pill(c, l, t, r, b, radius, ExpressiveShell.pressed(tone.onCard()))
  }

  /** [s] broken at the last space that keeps the first line within [width]. */
  private fun halves(s: String, width: Float): Pair<String, String> {
    var at = -1
    for (i in s.indices) if (s[i] == ' ') { if (ExpressiveShell.width(s.substring(0, i), SMALL, ExpressiveShell.Weight.MEDIUM) <= width) at = i else break }
    return if (at < 0) s to "" else s.substring(0, at) to s.substring(at + 1)
  }

  private companion object { const val TEXT = 14.5f; const val SMALL = 12.5f }
}

/** The folders' chips and the strips ([ExpressiveStrip]), on the page's own colour, and under them the [pages] of chats. */
class ExpressiveChatsTop(context: Context, private val folders: View, private val needs: View, private val offer: View, private val pages: View) : ViewGroup(context) {
  init {
    setWillNotDraw(false)
    addView(pages); addView(folders); addView(needs); addView(offer)
    ExpressiveShell.restyle(this, colours = { invalidate(); over().forEach { ExpressiveShell.repaint(it) } })
  }
  private fun over() = arrayOf(folders, needs, offer).filter { it.visibility != GONE }
  /** One UI's strips have air between them; Material's have it in their own height. */
  private fun between() = if (Expressive.oneUi() && needs.visibility != GONE && offer.visibility != GONE) px(6f) else 0

  /** Chats are being selected: nothing over them answers, and it looks so. */
  fun setQuiet(quiet: Boolean) {
    for (v in arrayOf(folders, needs, offer)) v.alpha = if (quiet) .38f else 1f
    this.quiet = quiet
  }
  private var quiet = false
  override fun onInterceptTouchEvent(e: android.view.MotionEvent) = quiet && e.actionMasked == android.view.MotionEvent.ACTION_DOWN && e.y < pages.top
  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(e: android.view.MotionEvent) = quiet

  /** On a wide screen (a phone on its side, where height is dear) both strips share one line. */
  private fun beside(width: Int) = width >= px(600f) && needs.visibility != GONE && offer.visibility != GONE

  override fun onMeasure(w: Int, h: Int) {
    val width = MeasureSpec.getSize(w); val high = MeasureSpec.getSize(h)
    val one = beside(width)
    fun exactly(v: Int) = MeasureSpec.makeMeasureSpec(v, MeasureSpec.EXACTLY)
    for (v in over()) v.measure(exactly(if (one && v !== folders) (width + px(Expressive.MARGIN)) / 2 else width), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
    val top = over().sumOf { it.measuredHeight } + if (one) -offer.measuredHeight else between()
    pages.measure(exactly(width), exactly(maxOf(0, high - top)))
    setMeasuredDimension(width, high)
  }
  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    var y = 0
    val w = r - l; val one = beside(w)
    for (v in over() + pages) {
      if (one && v === offer) y -= needs.measuredHeight else if (v === offer) y += between()
      val x = if (one && (v === offer) != Lang.rtl() && v !== folders && v !== pages) w - v.measuredWidth else 0
      v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
      y += v.measuredHeight
    }
  }
  override fun onDraw(c: Canvas) {
    val r = Expressive.roles()
    c.save()
    c.clipRect(0, 0, width, pages.top)
    c.drawColor(r.surface)
    c.restore()
  }
}

/**
 * The chat list's rows as groups (Archive, Pinned, Today, Earlier): a title over each, the rows' shared shape under them.
 * It knows nothing of chats: [groupAt] says which group a row belongs to ([ChatGroups.NONE]: not a chat).
 */
class ChatGroupRows(private val groupAt: (Int) -> Int, private val hidden: (Int) -> Boolean) : RecyclerView.ItemDecoration() {
  /** The space over row [position]: its group's title, or the gap between two rows. */
  fun above(position: Int): Int {
    val g = groupAt(position)
    if (g == ChatGroups.NONE) return 0
    if (hidden(position)) return -px(Expressive.ROW_HEIGHT) // the Archive above the list, pulled down to see it
    if (position > 0 && groupAt(position - 1) == g) return px(Expressive.ROW_GAP)
    return if (ChatGroups.title(g) != null) px(ExpressiveHeading.HEIGHT) else px(if (Expressive.oneUi()) 8f else 6f)
  }

  override fun getItemOffsets(out: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
    val p = parent.getChildAdapterPosition(view)
    if (!GlassPages.cardsOn() || p == RecyclerView.NO_POSITION || groupAt(p) == ChatGroups.NONE) return
    out.left = px(Expressive.MARGIN); out.right = out.left
    out.top = above(p)
  }

  override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
    if (!GlassPages.cardsOn()) return
    val r = Expressive.roles()
    for (i in 0 until parent.childCount) {
      val v = parent.getChildAt(i)
      val p = parent.getChildAdapterPosition(v)
      if (p == RecyclerView.NO_POSITION) continue
      val g = groupAt(p)
      if (g == ChatGroups.NONE) continue
      val first = p == 0 || groupAt(p - 1) != g; val last = groupAt(p + 1) != g
      val t = v.top + v.translationY; val b = v.bottom + v.translationY
      val title = ChatGroups.title(g)
      if (first && title != null && !hidden(p)) {
        val side = Expressive.dp(ExpressiveHeading.side())
        ExpressiveHeading.drawTitle(c, title, v.left + side, v.right - side, v.top - Expressive.dp(ExpressiveHeading.HEIGHT))
      }
      Expressive.drawGroupRow(c, v.left.toFloat(), t, v.right.toFloat(), b, first, last, r.surfaceContainer)
      if (v.isPressed) Expressive.drawGroupRow(c, v.left.toFloat(), t, v.right.toFloat(), b, first, last, ExpressiveShell.pressed(r.onSurface))
    }
  }
}

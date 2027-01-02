/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.loader.AvatarReceiver
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.Fonts

/**
 * The pieces of the app's first screens in [Expressive]'s look: what the floating bar, the chat list's header, its
 * "needs you" strip and the More page are drawn with. Each is one View with its text in contentDescription (TalkBack and
 * the emulator checks read that).
 */
object ExpressiveShell {
  private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
  private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
  private val rect = RectF()

  /** 400, 500 or 700. */
  enum class Weight { REGULAR, MEDIUM, BOLD }

  private fun set(size: Float, weight: Weight, color: Int): TextPaint = text.also {
    it.typeface = when (weight) { Weight.REGULAR -> Fonts.getRobotoRegular(); Weight.MEDIUM -> Fonts.getRobotoMedium(); Weight.BOLD -> Fonts.getRobotoBold() }
    it.textSize = Expressive.dp(size)
    it.color = color
  }

  @JvmStatic fun width(s: String, size: Float, weight: Weight): Float = set(size, weight, 0).measureText(s)

  /** One line of [s] from [l] to [r] (cut with an ellipsis), its baseline on [y]; from the right edge in a right-to-left language or with [end]. */
  @JvmStatic @JvmOverloads fun line(c: Canvas, s: String, l: Float, r: Float, y: Float, size: Float, weight: Weight, color: Int, end: Boolean = false) {
    if (s.isEmpty() || r <= l) return
    val p = set(size, weight, color)
    val cut = if (p.measureText(s) <= r - l) s else TextUtils.ellipsize(s, p, r - l, TextUtils.TruncateAt.END).toString()
    val right = end != Lang.rtl()
    p.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
    c.drawText(cut, if (right) r else l, y, p)
  }

  /** [s] centred in [l]..[r] around [cy]. */
  @JvmStatic fun centred(c: Canvas, s: String, cx: Float, cy: Float, size: Float, weight: Weight, color: Int) {
    val p = set(size, weight, color)
    p.textAlign = Paint.Align.CENTER
    val fm = p.fontMetrics
    c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, p)
  }

  /** The baseline that centres text of [size] on [cy]. */
  @JvmStatic fun baseline(cy: Float, size: Float, weight: Weight): Float = set(size, weight, 0).fontMetrics.let { cy - (it.ascent + it.descent) / 2f }

  @JvmStatic fun pill(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
    fill.color = color
    rect.set(l, t, r, b)
    val rad = minOf(radius, (b - t) / 2f, (r - l) / 2f)
    c.drawRoundRect(rect, rad, rad, fill)
  }

  @JvmStatic fun pill(c: Canvas, box: RectF, radius: Float, color: Int) = pill(c, box.left, box.top, box.right, box.bottom, radius, color)

  /** A count on its round badge, at least as wide as high, [height] dp high, its right edge on [right] (left edge in a right-to-left language). */
  @JvmStatic fun badge(c: Canvas, count: String, right: Float, cy: Float, height: Float, size: Float, color: Int, on: Int) {
    val h = Expressive.dp(height)
    val w = maxOf(h, width(count, size, Weight.BOLD) + Expressive.dp(10f))
    val l = if (Lang.rtl()) right else right - w
    pill(c, l, cy - h / 2f, l + w, cy + h / 2f, h / 2f, color)
    centred(c, count, l + w / 2f, cy, size, Weight.BOLD, on)
  }

  private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE }
  private val shadow = Paint(Paint.FILTER_BITMAP_FLAG)

  /** A header's button or field: flat in Material; in One UI white with a hairline edge and a soft shadow. */
  @JvmStatic fun raised(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float) {
    val roles = Expressive.roles()
    if (!Expressive.oneUi()) { pill(c, l, t, r, b, radius, roles.surfaceContainerHigh); return }
    rect.set(l, t, r, b)
    GlassShadow.drawNine(c, rect, radius, Expressive.dp(10f), Expressive.dp(2f), if (Expressive.isDark()) 0x33000000 else 0x14000000, shadow)
    pill(c, l, t, r, b, radius, roles.surfaceContainerHigh)
    edge(c, l, t, r, b, radius)
  }

  /** One UI's light edge just inside a white or frosted shape. */
  @JvmStatic fun edge(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float) {
    val w = maxOf(1f, Expressive.dp(.8f))
    stroke.strokeWidth = w
    stroke.color = Expressive.frostEdge()
    rect.set(l + w / 2, t + w / 2, r - w / 2, b - w / 2)
    c.drawRoundRect(rect, radius - w / 2, radius - w / 2, stroke)
  }

  private val fade = Paint(Paint.DITHER_FLAG)
  private var fadeKey = 0L

  /** The page's colour rising from nothing at [top] to full near [bottom]: what scrolls leaves quietly under the floating bar. */
  @JvmStatic fun fade(c: Canvas, w: Float, top: Float, bottom: Float) {
    val color = Expressive.roles().surface
    val key = (color.toLong() shl 32) or (Math.round(top).toLong() and 0xFFFF shl 16) or (Math.round(bottom).toLong() and 0xFFFF)
    if (key != fadeKey) {
      fadeKey = key
      val full = if (Expressive.oneUi()) Expressive.fade(color, .97f) else color
      fade.shader = android.graphics.LinearGradient(0f, top, 0f, bottom, intArrayOf(color and 0xFFFFFF, full, full), floatArrayOf(0f, .78f, 1f), android.graphics.Shader.TileMode.CLAMP)
    }
    c.drawRect(0f, top, w, bottom, fade)
  }

  /**
   * Measures [view] and all in it again when the theme changes while it is on screen: the two looks differ in sizes, and
   * a theme change alone only redraws. [then] runs after it, for what depends on those sizes elsewhere; [colours] each
   * time the colours change, also while one theme fades into another.
   */
  @JvmStatic @JvmOverloads fun restyle(view: View, then: Runnable? = null, colours: Runnable? = null) {
    var look = Expressive.oneUi()
    fun again(v: View) {
      v.forceLayout()
      v.invalidate()
      if (v is android.view.ViewGroup) for (i in 0 until v.childCount) again(v.getChildAt(i))
    }
    fun check() {
      if (look == Expressive.oneUi()) return
      look = Expressive.oneUi()
      again(view)
      view.requestLayout()
      then?.run()
    }
    val listener = object : org.thunderdog.challegram.theme.ThemeChangeListener {
      override fun needsTempUpdates() = colours != null
      override fun onThemeColorsChanged(areTemp: Boolean, state: org.thunderdog.challegram.theme.ColorState?) { check(); colours?.run() }
      override fun onThemeChanged(fromTheme: org.thunderdog.challegram.theme.ThemeDelegate, toTheme: org.thunderdog.challegram.theme.ThemeDelegate) { view.post { check(); colours?.run() } }
    }
    view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
      override fun onViewAttachedToWindow(v: View) { org.thunderdog.challegram.theme.ThemeManager.instance().addThemeListener(listener); check() }
      override fun onViewDetachedFromWindow(v: View) { org.thunderdog.challegram.theme.ThemeManager.instance().removeThemeListener(listener) }
    })
  }

  /** Draws [view] and all in it again. */
  @JvmStatic fun repaint(view: View) {
    view.invalidate()
    if (view is android.view.ViewGroup) for (i in 0 until view.childCount) repaint(view.getChildAt(i))
  }

  /** A group row's shape as the background of a view that draws only its content. */
  @JvmStatic fun rowBackground(first: Boolean, last: Boolean): android.graphics.drawable.Drawable = object : android.graphics.drawable.Drawable() {
    override fun draw(c: Canvas) = Expressive.drawGroupRow(c, bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), first, last, Expressive.roles().surfaceContainer)
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: android.graphics.ColorFilter?) {}
    @Deprecated("the platform still asks")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
  }

  /** What a pressed surface of [on]-coloured content gets over it. */
  @JvmStatic fun pressed(on: Int): Int = Expressive.fade(on, .10f)
}

/** A view that is a button: pressed state drawn by itself, its name read by TalkBack. */
abstract class ExpressiveButton(context: Context) : View(context) {
  init {
    isClickable = true
  }
  override fun drawableStateChanged() {
    super.drawableStateChanged()
    invalidate()
  }
  override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name
}

/** A round 38 dp button with a symbol, in a 48 dp touch square. */
@SuppressLint("ViewConstructor")
class ExpressiveRoundButton(context: Context, private val symbol: Int, label: String) : ExpressiveButton(context) {
  init { contentDescription = label }

  override fun onDraw(c: Canvas) {
    val r = Expressive.roles()
    val cx = width / 2f; val cy = height / 2f; val rad = Expressive.dp(19f)
    ExpressiveShell.raised(c, cx - rad, cy - rad, cx + rad, cy + rad, rad)
    if (isPressed) ExpressiveShell.pill(c, cx - rad, cy - rad, cx + rad, cy + rad, rad, ExpressiveShell.pressed(r.onSurface))
    Expressive.drawSymbol(c, symbol, cx, cy, Expressive.dp(21f), r.onSurface, false)
  }
}

/** The signed-in person's picture, always a cookie, [sizeOf] dp in the middle of the view (read when measured: it may differ between the looks). */
@SuppressLint("ViewConstructor")
class ExpressiveOwner(context: Context, private val sizeOf: () -> Float, label: String) : ExpressiveButton(context) {
  private val picture = org.thunderdog.challegram.loader.ImageReceiver(this, 0)
  private var path: String? = null
  private val shape = android.graphics.Path()
  private val size get() = sizeOf()

  init { contentDescription = label }

  /** Asks again for the picture: it arrives after the first screen on a cold start. */
  fun update() {
    val now = me.jagajaga.suslik.core.SusEngine.ownerPhotoPath
    if (now == path) return
    path = now
    if (now == null) { // signed out: never the last account's face
      picture.clear()
      invalidate()
      return
    }
    picture.requestFile(org.thunderdog.challegram.loader.ImageFileLocal(now).also {
      it.setSize(Expressive.dp(size * 1.5f).toInt())
      it.scaleType = org.thunderdog.challegram.loader.ImageFile.CENTER_CROP
    })
  }

  override fun onAttachedToWindow() { super.onAttachedToWindow(); picture.attach(); update() }
  override fun onDetachedFromWindow() { picture.detach(); super.onDetachedFromWindow() }

  override fun onMeasure(w: Int, h: Int) {
    super.onMeasure(w, h)
    val s = Expressive.dp(size).toInt()
    val l = (measuredWidth - s) / 2; val t = (measuredHeight - s) / 2
    picture.setBounds(l, t, l + s, t + s)
    Expressive.Shape.COOKIE.into(shape, l + s / 2f, t + s / 2f, s / 2f)
  }

  override fun onDraw(c: Canvas) {
    val tone = Expressive.Tone.SKY
    val cx = width / 2f; val cy = height / 2f
    if (path == null || picture.needPlaceholder()) {
      Expressive.drawShape(c, Expressive.Shape.COOKIE, cx, cy, Expressive.dp(size / 2f), tone.container())
      Expressive.drawSymbol(c, Symbols.PERSON, cx, cy, Expressive.dp(size * .56f), tone.on())
    }
    if (path == null) return
    val save = c.save()
    c.clipPath(shape)
    picture.draw(c)
    c.restoreToCount(save)
  }
}

/** A heading over a group: 13.5 bold in the accent colour (One UI: 13 medium, grey); [action] is a word on its other side that opens the whole list. */
class ExpressiveHeading(context: Context) : ExpressiveButton(context) {
  private var title = ""
  private var action: String? = null

  fun set(title: String, action: String?) {
    this.title = title
    this.action = action
    isClickable = action != null
    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    contentDescription = if (action == null) title else "$title, $action"
    invalidate()
  }

  override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), Expressive.dp(HEIGHT).toInt())

  override fun onDraw(c: Canvas) {
    val r = Expressive.roles()
    drawTitle(c, title, Expressive.dp(side()), width - Expressive.dp(side()) - (action?.let { ExpressiveShell.width(it, 13f, ExpressiveShell.Weight.MEDIUM) + Expressive.dp(12f) } ?: 0f), 0f)
    action?.let {
      ExpressiveShell.line(c, it, Expressive.dp(side()), width - Expressive.dp(side()), Expressive.dp(BASELINE), 13f, ExpressiveShell.Weight.MEDIUM, if (isPressed) r.primary else r.onSurfaceVariant, true)
    }
  }

  companion object {
    const val HEIGHT = 32f
    /** From the group's own edge. */
    fun side(): Float = if (Expressive.oneUi()) 12f else 8f
    private const val BASELINE = 22.5f
    /** A heading drawn by a list itself (the chat list's Today and Earlier), its top at [top]. */
    @JvmStatic fun drawTitle(c: Canvas, title: String, l: Float, r: Float, top: Float) =
      ExpressiveShell.line(c, title, l, r, top + Expressive.dp(BASELINE), if (Expressive.oneUi()) 13f else 13.5f, if (Expressive.oneUi()) ExpressiveShell.Weight.MEDIUM else ExpressiveShell.Weight.BOLD, Expressive.header())
  }
}

/** One big button of a grid: a tone, a symbol on its shape, a title and a line, the same shape large in the corner. */
@SuppressLint("ViewConstructor")
class ExpressiveTile(context: Context, private val tone: Expressive.Tone, private val shape: Expressive.Shape, private val symbol: Int, private val title: String) : ExpressiveButton(context) {
  private var line = ""
  private var mark = false
  private val clip = android.graphics.Path()

  /** [mark]: something here needs its owner. */
  fun set(line: String, mark: Boolean, described: CharSequence?) {
    this.line = line
    this.mark = mark
    contentDescription = described ?: "$title, $line"
    invalidate()
  }

  override fun onMeasure(w: Int, h: Int) {
    setMeasuredDimension(MeasureSpec.getSize(w), Expressive.dp(HEIGHT).toInt())
    clip.reset()
    clip.addRoundRect(0f, 0f, measuredWidth.toFloat(), measuredHeight.toFloat(), Expressive.dp(Expressive.CARD_RADIUS), Expressive.dp(Expressive.CARD_RADIUS), android.graphics.Path.Direction.CW)
  }

  override fun onDraw(c: Canvas) {
    val w = width.toFloat(); val h = height.toFloat()
    val rad = Expressive.dp(Expressive.CARD_RADIUS)
    val rtl = Lang.rtl()
    fun x(v: Float) = if (rtl) w - v else v
    ExpressiveShell.pill(c, 0f, 0f, w, h, rad, tone.card())
    if (!Expressive.oneUi()) {
      val save = c.save()
      c.clipPath(clip)
      Expressive.drawShape(c, shape, x(w + Expressive.dp(26f - 46f)), h + Expressive.dp(34f - 46f), Expressive.dp(46f), tone.deep(), .45f)
      c.restoreToCount(save)
    }
    val cx = x(Expressive.dp(12f + 18f))
    Expressive.drawShape(c, shape, cx, h / 2f, Expressive.dp(18f), tone.deep())
    Expressive.drawSymbol(c, symbol, cx, h / 2f, Expressive.dp(19f), tone.on())
    val l = Expressive.dp(12f + 36f + 10f); val end = w - Expressive.dp(if (mark) 34f else 10f)
    val a = if (rtl) w - end else l; val b = if (rtl) w - l else end
    ExpressiveShell.line(c, title, a, b, Expressive.dp(26.5f), 16f, ExpressiveShell.Weight.MEDIUM, tone.onCard())
    ExpressiveShell.line(c, line, a, b, Expressive.dp(44f), 12.5f, ExpressiveShell.Weight.REGULAR, tone.onCardSoft())
    if (mark) {
      val mx = x(w - Expressive.dp(20f)); val m = Expressive.dp(10f)
      ExpressiveShell.pill(c, mx - m, h / 2f - m, mx + m, h / 2f + m, m, if (Expressive.oneUi()) Expressive.badge() else tone.on())
      ExpressiveShell.centred(c, "!", mx, h / 2f, 13f, ExpressiveShell.Weight.BOLD, if (Expressive.oneUi()) Expressive.onBadge() else tone.container())
    }
    if (isPressed) ExpressiveShell.pill(c, 0f, 0f, w, h, rad, ExpressiveShell.pressed(tone.onCard()))
  }

  companion object { const val HEIGHT = 60f }
}

/** A row of a group: an icon in its shape (or a chat's own picture), a title, a line, and at its end a time, a symbol or a button. */
class ExpressiveRow(context: Context) : ExpressiveButton(context) {
  /** What the end of a row shows. */
  sealed class End {
    data class Note(val text: String) : End()
    data class Mark(val symbol: Int) : End()
    /** A tonal button with its own click ([onEnd]). */
    data class Action(val text: String) : End()
  }

  private var title = ""
  private var line = ""
  private var end: End? = null
  private var first = true
  private var last = true
  private var symbol = 0
  private var tone = Expressive.Tone.SKY
  private var shape = Expressive.Shape.COOKIE
  private var chat = 0L
  private val picture = AvatarReceiver(this)
  /** The end button's click. */
  var onEnd: (() -> Unit)? = null
  private var endDown = false

  fun set(title: String, line: String, end: End?, first: Boolean, last: Boolean) {
    this.title = title
    this.line = line
    this.end = end
    val resize = this.first != first
    this.first = first
    this.last = last
    contentDescription = listOf(title, line, (end as? End.Note)?.text.orEmpty()).filter { it.isNotEmpty() }.joinToString(", ")
    if (resize) requestLayout()
    invalidate()
  }

  fun symbol(symbol: Int, tone: Expressive.Tone, shape: Expressive.Shape) {
    chat = 0L
    picture.clear()
    this.symbol = symbol
    this.tone = tone
    this.shape = shape
    invalidate()
  }

  /** The icon a chat has in the chat list. */
  fun chat(tdlib: Tdlib, chatId: Long) {
    chat = chatId
    picture.requestChat(tdlib, chatId, AvatarReceiver.Options.NONE)
    invalidate()
  }

  override fun onAttachedToWindow() { super.onAttachedToWindow(); picture.attach() }
  override fun onDetachedFromWindow() { picture.detach(); super.onDetachedFromWindow() }

  private fun top() = if (first) 0f else Expressive.dp(Expressive.ROW_GAP)

  override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (top() + Expressive.dp(Expressive.ROW_HEIGHT)).toInt())

  private val button = RectF()

  override fun onDraw(c: Canvas) {
    val r = Expressive.roles()
    val rtl = Lang.rtl()
    val t = top(); val b = height.toFloat()
    val m = 0f // the list's margin is around it (GlassCards)
    val w = width.toFloat()
    fun x(v: Float) = if (rtl) w - v else v
    Expressive.drawGroupRow(c, m, t, w - m, b, first, last, r.surfaceContainer)
    if (isPressed && !endDown) Expressive.drawGroupRow(c, m, t, w - m, b, first, last, ExpressiveShell.pressed(r.onSurface))
    val cx = x(m + Expressive.dp(Expressive.ROW_PAD + Expressive.ICON / 2f)); val cy = (t + b) / 2f
    val rad = Expressive.dp(Expressive.ICON / 2f)
    if (chat != 0L) {
      picture.setBounds((cx - rad).toInt(), (cy - rad).toInt(), (cx - rad).toInt() + (rad * 2).toInt(), (cy - rad).toInt() + (rad * 2).toInt())
      if (picture.needPlaceholder()) picture.drawPlaceholder(c)
      picture.draw(c)
    } else {
      Expressive.drawShape(c, shape, cx, cy, rad, tone.container())
      Expressive.drawSymbol(c, symbol, cx, cy, Expressive.dp(19f), tone.on())
    }
    val l = m + Expressive.dp(Expressive.TEXT_START)
    var e = w - m - Expressive.dp(12f)
    button.setEmpty()
    when (val at = end) {
      is End.Note -> {
        val tw = ExpressiveShell.width(at.text, 11.5f, ExpressiveShell.Weight.REGULAR)
        val y = ExpressiveShell.baseline(cy, 11.5f, ExpressiveShell.Weight.REGULAR)
        ExpressiveShell.line(c, at.text, minOf(x(e), x(e - tw)) - 1f, maxOf(x(e), x(e - tw)) + 1f, y, 11.5f, ExpressiveShell.Weight.REGULAR, r.onSurfaceVariant, true)
        e -= tw + Expressive.dp(8f)
      }
      is End.Mark -> {
        Expressive.drawSymbol(c, at.symbol, x(e - Expressive.dp(9.5f)), cy, Expressive.dp(19f), r.primary)
        e -= Expressive.dp(19f + 8f)
      }
      is End.Action -> {
        val bw = ExpressiveShell.width(at.text, 13f, ExpressiveShell.Weight.BOLD) + Expressive.dp(28f); val hh = Expressive.dp(17f)
        val right = w - m - Expressive.dp(10f)
        button.set(minOf(x(right), x(right - bw)), cy - hh, maxOf(x(right), x(right - bw)), cy + hh)
        ExpressiveShell.pill(c, button, hh, r.secondaryContainer)
        if (endDown) ExpressiveShell.pill(c, button, hh, ExpressiveShell.pressed(r.onSecondaryContainer))
        ExpressiveShell.centred(c, at.text, button.centerX(), cy, 13f, ExpressiveShell.Weight.BOLD, r.onSecondaryContainer)
        e = right - bw - Expressive.dp(8f)
      }
      null -> {}
    }
    val a = if (rtl) w - e else l; val z = if (rtl) w - l else e
    val single = line.isEmpty()
    val ty = if (single) ExpressiveShell.baseline(cy, Expressive.TITLE_SP, ExpressiveShell.Weight.MEDIUM) else t + Expressive.dp(20.5f)
    ExpressiveShell.line(c, title, a, z, ty, Expressive.TITLE_SP, ExpressiveShell.Weight.MEDIUM, r.onSurface)
    if (!single) ExpressiveShell.line(c, line, a, z, t + Expressive.dp(37.5f), Expressive.LINE_SP, ExpressiveShell.Weight.REGULAR, r.onSurfaceVariant)
  }

  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(e: MotionEvent): Boolean {
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> endDown = !button.isEmpty && e.x >= button.left - Expressive.dp(6f) && e.x <= button.right + Expressive.dp(6f)
      MotionEvent.ACTION_CANCEL -> endDown = false
    }
    return super.onTouchEvent(e)
  }

  override fun performClick(): Boolean {
    if (endDown) {
      endDown = false
      onEnd?.let { playSoundEffect(android.view.SoundEffectConstants.CLICK); it() }
      return true
    }
    return super.performClick()
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import me.jagajaga.suslik.ui.glass.Expressive.dp
import org.thunderdog.challegram.tool.Fonts
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The rows, buttons and cards of the work pages (Inbox, Agents, an agent's own page), drawn with [Expressive]'s roles,
 * shapes and sizes. Text follows the phone's font size; rows grow with it.
 */
// feature: look.glass
object ExpressiveText {
  /** [v] scaled by the phone's font size, px. */
  @JvmStatic fun sp(context: Context, v: Float): Float = dp(v) * context.resources.configuration.fontScale.coerceIn(.85f, 1.6f)

  fun paint(context: Context, size: Float, color: Int, medium: Boolean = false, bold: Boolean = false) =
    TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).also {
      it.textSize = sp(context, size)
      it.color = color
      it.typeface = if (bold) Fonts.getRobotoBold() else if (medium) Fonts.getRobotoMedium() else Fonts.getRobotoRegular()
    }

  /** Gives [view] the page's text style: lines [height] of the letters' size apart, no room of the font's own around them. */
  fun style(view: TextView, size: Float, color: Int, medium: Boolean = false, bold: Boolean = false, height: Float = 1.3f) {
    view.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp(view.context, size))
    view.setTextColor(color)
    view.typeface = if (bold) Fonts.getRobotoBold() else if (medium) Fonts.getRobotoMedium() else Fonts.getRobotoRegular()
    view.includeFontPadding = false
    val fm = view.paint.fontMetrics
    view.setLineSpacing(view.textSize * height - (fm.descent - fm.ascent), 1f)
  }

  /** A section's header ("Done today") over its group: a list's own header row in this look. */
  fun header(view: TextView) {
    val one = Expressive.oneUi()
    style(view, if (one) 13f else 13.5f, Expressive.header(), medium = one, bold = !one)
    val from = if (one) 22f else 16f
    val side = dp(if (Glass.on()) from - Expressive.MARGIN else from).toInt() // the list's cards add their margin
    view.setPadding(side, dp(3f).toInt(), side, 0)
  }

  /** What is written over an error's or a deletion's colour. */
  @JvmStatic fun danger(): Int = if (Expressive.isDark()) 0xFFFFB4AB.toInt() else 0xFFBA1A1A.toInt()

  /** The tone an emoji always has: by what it stands for, else by turns. */
  @JvmStatic fun toneOf(emoji: String): Expressive.Tone = when (Symbols.of(emoji)) {
    Symbols.HOME, Symbols.APARTMENT, Symbols.MENU_BOOK, Symbols.LOCAL_CAFE -> Expressive.Tone.CLAY
    Symbols.FLIGHT, Symbols.TRAIN, Symbols.MAP, Symbols.PUBLIC, Symbols.SEARCH -> Expressive.Tone.SKY
    Symbols.DESCRIPTION, Symbols.EVENT, Symbols.EDIT_NOTE, Symbols.PSYCHOLOGY -> Expressive.Tone.VIOLET
    Symbols.RESTAURANT, Symbols.MUSIC_NOTE, Symbols.REDEEM, Symbols.FAVORITE -> Expressive.Tone.ROSE
    Symbols.RECEIPT_LONG, Symbols.NEWSPAPER, Symbols.PAYMENTS, Symbols.SCHEDULE -> Expressive.Tone.AMBER
    Symbols.POTTED_PLANT, Symbols.PARK, Symbols.SHOPPING_CART, Symbols.MAIL -> Expressive.Tone.LEAF
    Symbols.TRENDING_DOWN, Symbols.TRENDING_UP, Symbols.HEALTH_AND_SAFETY, Symbols.PEDAL_BIKE -> Expressive.Tone.TEAL
    else -> Expressive.Tone.entries[Math.floorMod(emoji.hashCode(), Expressive.Tone.entries.size)]
  }

  @JvmStatic fun shapeOf(key: String): Expressive.Shape = Expressive.shapeOf(key.hashCode().toLong())
}

/** [Expressive.drawWave] while it travels: work going on. One UI's bar stands still, or slides when nobody knows how long. */
object ExpressiveWave {
  private const val PERIOD = 30f
  private const val AMPLITUDE = 2.6f
  private const val STROKE = 3.5f
  private const val TURN_MS = 1900L
  private val cap = Paint(Paint.ANTI_ALIAS_FLAG)

  /** Whether a line at [progress] moves at all in this look, with the phone's animations on. */
  fun moves(progress: Float) = ValueAnimator.areAnimatorsEnabled() && (!Expressive.oneUi() || progress >= 1f)

  /** Where the wave is now, 0..1 of a period; 0 when it stands still. */
  fun phase(progress: Float): Float = if (moves(progress)) (SystemClock.uptimeMillis() % TURN_MS) / TURN_MS.toFloat() else 0f

  fun draw(c: Canvas, l: Float, r: Float, cy: Float, progress: Float, phase: Float, color: Int, track: Int) {
    if (Expressive.oneUi() && phase > 0f && progress >= 1f) {
      val part = (r - l) * .35f
      val at = l - part + (r - l + part) * phase
      val from = max(l, at); val to = min(r, at + part)
      Expressive.drawWave(c, l, r, cy, 0f, color, track)
      if (to - from > dp(5f)) Expressive.drawWave(c, from, to, cy, 1f, color, track)
      return
    }
    if (phase <= 0f || progress <= 0f) {
      Expressive.drawWave(c, l, r, cy, progress, color, track)
      return
    }
    // The same line begun [phase] earlier and cut where it should start, with its round end put back.
    val half = dp(STROKE) / 2f
    val back = phase * dp(PERIOD)
    val from = l + half
    val to = from + (r - half - from) * progress.coerceIn(0f, 1f)
    val begin = l - back
    val saved = c.save()
    c.clipRect(from, cy - dp(8f), r, cy + dp(8f))
    Expressive.drawWave(c, begin, r, cy, (to - begin - half) / (r - half - begin - half), color, track)
    c.restoreToCount(saved)
    cap.color = color
    c.drawCircle(from, cy + dp(AMPLITUDE) * sin(phase * 2 * PI).toFloat(), half, cap)
  }
}

/** A filled rounded shape, its colour and corners asked for at each draw (the look can change); [radii]: dp, null for a capsule. */
class ExpressiveFill(private val radii: (() -> FloatArray)? = null, private val color: () -> Int) : Drawable() {
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val path = Path()
  private val rect = RectF()
  private val corners = FloatArray(8)
  override fun draw(canvas: Canvas) {
    rect.set(bounds)
    val most = rect.height() / 2f
    val own = radii?.invoke()
    for (i in corners.indices) corners[i] = own?.let { dp(it[i / 2]).coerceAtMost(most) } ?: most
    path.rewind()
    path.addRoundRect(rect, corners, Path.Direction.CW)
    paint.color = color()
    canvas.drawPath(path, paint)
  }
  override fun setAlpha(alpha: Int) {}
  override fun setColorFilter(filter: android.graphics.ColorFilter?) {}
  @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT

  companion object {
    /** A group's own surface, its corners those of the look. */
    fun group(color: () -> Int) = ExpressiveFill({ FloatArray(4) { Expressive.GROUP_RADIUS } }, color)
  }
}

/** One of [Symbols] as a drawable (an icon beside a button's words). */
class ExpressiveSymbol(private val symbol: Int, size: Float, private val color: Int, private val fill: Boolean = true) : Drawable() {
  private val px = size.toInt()
  init { setBounds(0, 0, px, px) }
  override fun getIntrinsicWidth() = px
  override fun getIntrinsicHeight() = px
  override fun draw(canvas: Canvas) = Expressive.drawSymbol(canvas, symbol, bounds.exactCenterX(), bounds.exactCenterY(), px.toFloat(), color, fill)
  override fun setAlpha(alpha: Int) {}
  override fun setColorFilter(filter: android.graphics.ColorFilter?) {}
  @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** A button: [symbol] and [label] on [fill], written in [ink]. */
@SuppressLint("ViewConstructor")
class ExpressiveWorkButton(context: Context, label: String, symbol: Int, fill: Int, ink: Int,
                       height: Float = Expressive.BUTTON_HEIGHT, radii: FloatArray? = null, fire: () -> Unit) : LinearLayout(context) {
  init {
    gravity = Gravity.CENTER
    minimumHeight = max(dp(height), ExpressiveText.sp(context, 14f) * 1.3f + dp(12f)).toInt()
    setPadding(dp(8f).toInt(), dp(5f).toInt(), dp(8f).toInt(), dp(5f).toInt())
    val corners = radii?.let { r -> { r } }
    background = RippleDrawable(ColorStateList.valueOf(Expressive.fade(ink, .16f)), ExpressiveFill(corners) { fill }, ExpressiveFill(corners) { -1 })
    addView(TextView(context).apply {
      ExpressiveText.style(this, 14f, ink, medium = Expressive.oneUi(), bold = !Expressive.oneUi())
      text = label
      gravity = Gravity.CENTER
      maxLines = 2
      ellipsize = TextUtils.TruncateAt.END
      if (symbol != 0) {
        compoundDrawablePadding = dp(5f).toInt()
        setCompoundDrawablesRelative(ExpressiveSymbol(symbol, ExpressiveText.sp(context, 18f), ink), null, null, null)
      }
    }, LayoutParams(-2, -2))
    isFocusable = true
    contentDescription = label
    setOnClickListener { fire() }
  }

  override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"
}

/** The icon of a row or a card: an emoji's symbol in its shape, [size] dp. */
@SuppressLint("ViewConstructor")
class ExpressiveIcon(context: Context, private val emoji: String, private val shape: Expressive.Shape, private val size: Float,
                     private val fill: Int, private val ink: Int) : View(context) {
  override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(size).toInt(), dp(size).toInt())
  override fun onDraw(canvas: Canvas) {
    val half = width / 2f
    Expressive.drawShape(canvas, shape, half, half, half, fill)
    Expressive.drawMark(canvas, emoji, half, half, half, ink, 1f)
  }
}

/** A page's title with a few words beside it ("Inbox  2 waiting"): the page's own header cell. */
@SuppressLint("ViewConstructor")
class ExpressiveTitle(context: Context, private val title: String, private val start: () -> Float) : View(context) {
  /** The header's buttons on the right, dp: nothing is written under them. */
  var end = 0f
  var note = ""
    set(value) {
      if (field == value) return
      field = value
      contentDescription = if (value.isEmpty()) title else "$title, $value"
      invalidate()
    }
  /** [note] in fewer words, for a narrow screen or large letters. */
  var short = ""
  init { contentDescription = title }

  override fun onDraw(canvas: Canvas) {
    val x = Expressive.roles()
    val big = (if (Expressive.oneUi()) ExpressiveText.paint(context, 27f, x.onSurface, bold = true) else ExpressiveText.paint(context, 24f, x.onSurface, medium = true))
      .also { it.letterSpacing = -.0165f }
    val small = ExpressiveText.paint(context, 13.5f, x.onSurfaceVariant)
    val right = width - dp(end) - dp(8f)
    var at = dp(start())
    val base = height / 2f - (big.ascent() + big.descent()) / 2f
    val head = TextUtils.ellipsize(title, big, right - at, TextUtils.TruncateAt.END).toString()
    canvas.drawText(head, at, base, big)
    at += big.measureText(head) + dp(10f)
    // Words that do not fit are left out whole rather than cut.
    val words = if (at + small.measureText(note) <= right) note else short
    if (words.isNotEmpty() && at + small.measureText(words) <= right) canvas.drawText(words, at, base, small)
  }
}

/** One row of a group: icon, title, line, and what is at its end. */
@SuppressLint("ViewConstructor")
class ExpressiveWorkRow(context: Context) : View(context) {
  class Model(
    val emoji: String, val tone: Expressive.Tone, val shape: Expressive.Shape, val title: String, val line: String,
    /** How many lines [line] may take. */
    val lines: Int = 1,
    /** At the end: a bold value with a few words under it, a time, or a symbol with what it says aloud. */
    val value: String = "", val under: String = "", val time: String = "", val symbol: Int = 0, val spoken: String = "",
    /** A small button at the end (a tap anywhere on the row does the same). */
    val button: String = "",
    /** The wavy line under the text: how far, or below 0 for none; [moving] while work goes on. */
    val progress: Float = -1f, val moving: Boolean = false,
    /** A tap on [symbol] does this rather than open the row. */
    val act: (() -> Unit)? = null,
  )

  private var model: Model? = null
  private var first = true
  private var last = true
  private var checked = false
  private var checkedF = 0f
  private var checkAnim: ValueAnimator? = null
  private var title: StaticLayout? = null
  private var line: StaticLayout? = null
  private var end = 0f
  private var actDown = false

  private val inset get() = if (Glass.on()) 0f else dp(Expressive.MARGIN) // the list's cards keep the margin otherwise
  private val gap get() = if (last) 0f else dp(Expressive.ROW_GAP)

  init {
    isFocusable = true
    foreground = RippleDrawable(ColorStateList.valueOf(Expressive.fade(Expressive.roles().onSurface, .1f)), null, object : Drawable() {
      override fun draw(canvas: Canvas) = Expressive.drawGroupRow(canvas, inset, 0f, width - inset, height - gap, first, last, -1)
      override fun setAlpha(alpha: Int) {}
      override fun setColorFilter(filter: android.graphics.ColorFilter?) {}
      @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    })
  }

  fun bind(model: Model, first: Boolean, last: Boolean) {
    this.model = model
    this.first = first
    this.last = last
    (foreground as RippleDrawable).setColor(ColorStateList.valueOf(Expressive.fade(Expressive.roles().onSurface, .1f)))
    contentDescription = listOf(model.title, model.line, model.value, model.under, model.time, model.spoken.takeIf { model.act == null }.orEmpty(), model.button)
      .filter { it.isNotBlank() }.joinToString(", ")
    title = null
    requestLayout()
    invalidate()
  }

  fun setChecked(on: Boolean, animated: Boolean) {
    if (checked == on && (animated || checkAnim == null)) return
    checked = on
    isSelected = on
    checkAnim?.cancel()
    checkAnim = null
    val to = if (on) 1f else 0f
    if (!animated || !isAttachedToWindow) { checkedF = to; invalidate(); return }
    checkAnim = ValueAnimator.ofFloat(checkedF, to).setDuration(160).also {
      it.addUpdateListener { a -> checkedF = a.animatedValue as Float; invalidate() }
      it.start()
    }
  }

  private fun small() = ExpressiveText.paint(context, 11.5f, Expressive.roles().onSurfaceVariant)
  private fun strong() = ExpressiveText.paint(context, 13f, Expressive.roles().onSurface, medium = true)
  private fun quiet() = ExpressiveText.paint(context, Expressive.LINE_SP, Expressive.roles().onSurfaceVariant)
  private fun buttonText() = ExpressiveText.paint(context, 13f, Expressive.roles().onSecondaryContainer, medium = Expressive.oneUi(), bold = !Expressive.oneUi())

  private fun layout(text: String, paint: TextPaint, width: Float, lines: Int): StaticLayout {
    val fm = paint.fontMetrics
    val want = paint.textSize * if (lines == 0) 1.25f else 1.3f
    return StaticLayout.Builder.obtain(text, 0, text.length, paint, max(1, width.toInt()))
      .setMaxLines(max(1, lines)).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false)
      .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(want - (fm.descent - fm.ascent), 1f).build()
  }

  private fun textHeight(l: StaticLayout?, factor: Float): Float = if (l == null) 0f else l.lineCount * l.paint.textSize * factor

  private val wavy get() = (model?.progress ?: -1f) >= 0f
  private fun waveRoom() = if (wavy) dp(16f) else 0f

  override fun onMeasure(widthSpec: Int, heightSpec: Int) {
    val w = MeasureSpec.getSize(widthSpec)
    val m = model ?: return setMeasuredDimension(w, dp(Expressive.ROW_HEIGHT).toInt())
    val right = w - inset - dp(ExpressiveRows.END)
    end = when {
      m.button.isNotEmpty() -> buttonText().measureText(m.button) + dp(28f)
      m.value.isNotEmpty() || m.under.isNotEmpty() -> max(strong().measureText(m.value), quiet().measureText(m.under))
      m.time.isNotEmpty() -> small().measureText(m.time)
      m.symbol != 0 -> dp(20f)
      else -> 0f
    }
    val x = inset + dp(Expressive.TEXT_START)
    val room = right - x
    val x0 = Expressive.roles()
    val spare = { used: Float -> room - if (used > 0f) used + dp(8f) else 0f }
    // A value and the words under it are beside the title and the line each: each gives way only to its own.
    val split = m.value.isNotEmpty() || m.under.isNotEmpty()
    title = layout(m.title, ExpressiveText.paint(context, Expressive.TITLE_SP, x0.onSurface, medium = true), spare(if (split) strong().measureText(m.value) else end), 1)
    line = if (m.line.isBlank()) null else layout(m.line, quiet(), spare(if (split) quiet().measureText(m.under) else end), m.lines)
    val pad = if (wavy) dp(8f) else dp(6f)
    val content = textHeight(title, 1.25f) + textHeight(line, 1.3f) + waveRoom()
    setMeasuredDimension(w, (max(dp(Expressive.ROW_HEIGHT), content + 2 * pad) + gap).toInt())
  }

  /** Draws [l] with each line centred in its box, as the design's line heights are; returns where it ends. */
  private fun drawText(c: Canvas, l: StaticLayout, x: Float, y: Float, factor: Float): Float {
    val fm = l.paint.fontMetrics
    val save = c.save()
    c.translate(x, y + (l.paint.textSize * factor - (fm.descent - fm.ascent)) / 2f)
    l.draw(c)
    c.restoreToCount(save)
    return y + textHeight(l, factor)
  }

  override fun onDraw(c: Canvas) {
    val m = model ?: return
    val x = Expressive.roles()
    val h = height - gap
    val l = inset
    val r = width - inset
    Expressive.drawGroupRow(c, l, 0f, r, h, first, last, androidx.core.graphics.ColorUtils.blendARGB(x.surfaceContainer, x.secondaryContainer, checkedF))
    val half = dp(Expressive.ICON) / 2f
    val cx = l + dp(Expressive.ROW_PAD) + half
    val cy = h / 2f
    if (checkedF < 1f) {
      Expressive.drawShape(c, m.shape, cx, cy, half, m.tone.container())
      Expressive.drawMark(c, m.emoji, cx, cy, half, m.tone.on(), 1f)
    }
    if (checkedF > 0f) {
      Expressive.drawShape(c, m.shape, cx, cy, half * checkedF, x.primary)
      Expressive.drawSymbol(c, Symbols.CHECK, cx, cy, dp(20f) * checkedF, x.onPrimary)
    }
    val tx = l + dp(Expressive.TEXT_START)
    val right = r - dp(ExpressiveRows.END)
    val t = title ?: return
    val titleH = textHeight(t, 1.25f)
    val content = titleH + textHeight(line, 1.3f) + waveRoom()
    val top = (h - content) / 2f
    var y = drawText(c, t, tx, top, 1.25f)
    line?.let { y = drawText(c, it, tx, y, 1.3f) }
    fun centred(p: TextPaint, mid: Float) = mid - (p.ascent() + p.descent()) / 2f
    when {
      m.button.isNotEmpty() -> {
        val p = buttonText()
        val bh = max(dp(34f), p.textSize * 1.3f + dp(10f)) / 2f
        fill.color = x.secondaryContainer
        c.drawRoundRect(right - end, cy - bh, right, cy + bh, bh, bh, fill)
        c.drawText(m.button, right - end + dp(14f), centred(p, cy), p)
      }
      m.value.isNotEmpty() || m.under.isNotEmpty() -> {
        val p = strong()
        c.drawText(m.value, right - p.measureText(m.value), centred(p, top + titleH / 2f), p)
        val q = quiet()
        c.drawText(m.under, right - q.measureText(m.under), centred(q, top + titleH + q.textSize * .65f), q)
      }
      m.time.isNotEmpty() -> small().let { c.drawText(m.time, right - it.measureText(m.time), centred(it, cy), it) }
      m.symbol != 0 -> Expressive.drawSymbol(c, m.symbol, right - dp(10f), cy, dp(19f), x.primary)
    }
    if (wavy) {
      val moving = m.moving && ExpressiveWave.moves(m.progress)
      ExpressiveWave.draw(c, tx, right, y + dp(9f), m.progress, if (moving) ExpressiveWave.phase(m.progress) else 0f, x.primary, x.outlineVariant)
      // Only what is drawn asks for the next frame: off screen, behind another page or with the screen off it stops.
      if (moving && isShown && windowVisibility == VISIBLE && hasWindowFocus()) postInvalidateDelayed(FRAME_MS)
    }
  }

  override fun onWindowFocusChanged(focus: Boolean) {
    super.onWindowFocusChanged(focus)
    if (focus && model?.moving == true) invalidate()
  }

  private fun onAct(e: MotionEvent) = model?.act != null && e.x > width - inset - dp(48f)

  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(e: MotionEvent): Boolean {
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> actDown = onAct(e)
      MotionEvent.ACTION_CANCEL -> actDown = false
      MotionEvent.ACTION_UP -> if (!onAct(e)) actDown = false
    }
    return super.onTouchEvent(e)
  }

  override fun performClick(): Boolean {
    val act = model?.act
    if (actDown && act != null) {
      actDown = false
      act()
      return true
    }
    return super.performClick()
  }

  override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
    super.onInitializeAccessibilityNodeInfo(info)
    val m = model ?: return
    if (m.act != null) info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACT, m.spoken))
  }

  override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
    if (action == ACT) { model?.act?.invoke(); return true }
    return super.performAccessibilityAction(action, arguments)
  }

  override fun onDetachedFromWindow() {
    super.onDetachedFromWindow()
    checkAnim?.end()
    checkAnim = null
  }

  private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

  private companion object {
    const val FRAME_MS = 33L
    const val ACT = 0x01020600
  }
}

/** A toned card with a big soft shape in its corner; One UI: the plain card. */
class ExpressiveCardFill(private val tone: Expressive.Tone, private val shape: Expressive.Shape, private val inset: Float = 0f) : Drawable() {
  private val card = Path()
  private val big = Path()
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
  override fun onBoundsChange(b: Rect) {
    val r = dp(Expressive.CARD_RADIUS)
    val right = b.right - inset
    card.reset()
    card.addRoundRect(RectF(b.left + inset, b.top.toFloat(), right, b.bottom.toFloat()), r, r, Path.Direction.CW)
    big.reset()
    shape.into(big, right + dp(30f - 65f), b.top + dp(-40f + 65f), dp(65f))
    big.op(card, Path.Op.INTERSECT) // cut by the card's own corner, its edge stays smooth
  }
  override fun draw(canvas: Canvas) {
    paint.color = tone.card()
    canvas.drawPath(card, paint)
    if (Expressive.oneUi()) return
    paint.color = Expressive.fade(tone.deep(), .45f)
    canvas.drawPath(big, paint)
  }
  override fun setAlpha(alpha: Int) {}
  override fun setColorFilter(filter: android.graphics.ColorFilter?) {}
  @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** What the assistant asks him to approve: whose it is, the words themselves, and the answers, the first one leading. */
@SuppressLint("ViewConstructor")
class ExpressiveApproval(context: Context) : LinearLayout(context) {
  init { orientation = VERTICAL }

  /** [busy]: the answer being sent (its words stand in the buttons' place). */
  fun bind(emoji: String, tone: Expressive.Tone, title: String, line: String, body: String, answers: List<Pair<String, () -> Unit>>,
           busy: String, selected: Boolean) {
    removeAllViews()
    val inset = if (Glass.on()) 0f else dp(Expressive.MARGIN)
    background = ExpressiveCardFill(tone, Expressive.Shape.SUN, inset)
    val one = Expressive.oneUi()
    val side = (inset + dp(if (one) 15f else 12f)).toInt()
    setPadding(side, dp(if (one) 13f else 10f).toInt(), side, dp(if (one) 13f else 12f).toInt())
    isFocusable = true
    isSelected = selected
    fun words(text: String, size: Float, medium: Boolean, factor: Float, color: Int = tone.onCard()) = TextView(context).apply {
      ExpressiveText.style(this, size, color, medium = medium, height = factor)
      this.text = text
    }
    val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    head.addView(if (selected) ExpressiveIcon(context, "", Expressive.Shape.COOKIE, Expressive.ICON, tone.button(), tone.onButton()).apply {
      foreground = ExpressiveSymbol(Symbols.CHECK, dp(20f), tone.onButton()).let { s -> android.graphics.drawable.LayerDrawable(arrayOf(s)).apply { setLayerGravity(0, Gravity.CENTER) } }
    } else ExpressiveIcon(context, emoji, Expressive.Shape.COOKIE, Expressive.ICON, tone.deep(), tone.on()))
    val names = LinearLayout(context).apply { orientation = VERTICAL }
    names.addView(words(title, 16.5f, true, 1.25f))
    if (line.isNotBlank()) names.addView(words(line, 12.5f, false, 1.4f, tone.onCardSoft()))
    head.addView(names, LayoutParams(0, -2, 1f).apply { marginStart = dp(9f).toInt() })
    addView(head, LayoutParams(-1, -2))
    if (body.isNotBlank()) addView(words(body, 14.5f, false, 1.4f).apply { maxLines = 12; ellipsize = TextUtils.TruncateAt.END },
      LayoutParams(-1, -2).apply { topMargin = dp(8f).toInt() })
    val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    if (busy.isNotEmpty()) row.addView(words(busy, 14f, true, 1.3f).apply { gravity = Gravity.CENTER; minHeight = dp(40f).toInt() }, LayoutParams(-1, -2))
    else answers.forEachIndexed { i, (label, fire) ->
      val lead = i == 0
      row.addView(ExpressiveWorkButton(context, label, if (lead) Symbols.CHECK else 0, if (lead) tone.button() else tone.button2(), if (lead) tone.onButton() else tone.onButton2(),
        40f, if (lead || one) null else floatArrayOf(14f, 14f, 14f, 14f), fire), LayoutParams(0, -1, if (lead) 1.6f else 1f).apply { if (!lead) marginStart = dp(6f).toInt() })
    }
    addView(row, LayoutParams(-1, -2).apply { topMargin = dp(10f).toInt() })
  }
}

/** A page with nothing in it: a shape with its symbol, a title, a sentence, maybe a button. */
@SuppressLint("ViewConstructor")
class ExpressiveEmpty(context: Context) : LinearLayout(context) {
  init { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }

  fun bind(emoji: String, tone: Expressive.Tone, title: String, text: String, button: String = "", fire: () -> Unit = {}) {
    removeAllViews()
    val x = Expressive.roles()
    setPadding(dp(32f).toInt(), dp(72f).toInt(), dp(32f).toInt(), dp(24f).toInt())
    addView(ExpressiveIcon(context, emoji, Expressive.Shape.SUN, 96f, tone.container(), tone.on()))
    fun words(s: String, size: Float, color: Int, medium: Boolean, top: Float) = addView(TextView(context).apply {
      ExpressiveText.style(this, size, color, medium = medium)
      this.text = s
      gravity = Gravity.CENTER
    }, LayoutParams(-2, -2).apply { topMargin = dp(top).toInt() })
    words(title, 18f, x.onSurface, true, 16f)
    if (text.isNotBlank()) words(text, 14f, x.onSurfaceVariant, false, 4f)
    if (button.isNotEmpty()) addView(ExpressiveWorkButton(context, button, Symbols.ADD, x.primary, x.onPrimary, fire = fire).apply {
      setPadding(dp(18f).toInt(), 0, dp(18f).toInt(), 0)
    }, LayoutParams(-2, -2).apply { topMargin = dp(16f).toInt() })
  }
}

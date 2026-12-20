/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import org.thunderdog.challegram.R
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Drawables
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen

/**
 * Static text in a card: a grey label over white text, at the card's text column (where a tile row's title starts),
 * and a quieter note under it (design rule R2: a question, a draft, a note or a step is plain text in the card, never a
 * tile row, which reads as a button). Nothing on it is tappable and it has no ripple; a card's actions are its chips.
 *
 * With [Block.quoted] the text is someone else's words (an asker's question, §15.1): a quote mark stands in the icon
 * column beside it, so it never reads as the app speaking, and the text is drawn as written (no line-breaking help).
 * [Block.icon] stands in that column the same way, in the same grey, for a line that says what something is (an
 * invite's "Joined on …"): it fills the column the rows around it have, and is no tile, so it reads as no button.
 *
 * With a [Block.step] it is a numbered step instead (design 03, the set-up's progress): the number in a ring left of
 * the text column, ticked when done, grey while later, turning only while it runs ([Step.BUSY]).
 *
 * [Block.wide]: a card with no icon column at all (design 02's three paragraphs, 05's code), its text from the card's
 * own inset ([CARD_INSET]). [Block.style]: [Style.HEADING] makes the text a short heading over its note (design 02),
 * [Style.CODE] a code to copy or compare, in the monospace face and larger (design 05).
 */
class SusTextBlock(context: Context) : View(context) {
  /** The label's or note's colour: the description's grey, the app's accent green, or red. */
  enum class Tone { PLAIN, GOOD, BAD }

  enum class Step { DONE, NOW, LATER, BUSY }

  /** How the text itself is set: running text, a heading over its note, or a code. */
  enum class Style { PLAIN, HEADING, CODE }

  /**
   * [label] over [text], then [note] (each but the text may be null). [step] with its [number]: a numbered step.
   * [first] / [last]: the block opens or closes its card (its outer gap is the card's 16 dp, not half of two blocks' gap).
   * [wide]: in a card with no icon column at all (design 07b: what Suslik worked out), the text from the card's own
   * inset ([CARD_INSET]), not beside an empty column.
   */
  data class Block(
    val label: String?, val text: String, val note: String? = null,
    val labelTone: Tone = Tone.PLAIN, val noteTone: Tone = Tone.PLAIN,
    val step: Step? = null, val number: Int = 0, val quoted: Boolean = false,
    val wide: Boolean = false, val style: Style = Style.PLAIN, val icon: Int = 0,
  )

  /** Where this block's text starts: the card's text column, or its own inset when [Block.wide]. */
  private fun column(): Float = if (block?.wide == true) CARD_INSET else TEXT_COLUMN

  var block: Block? = null
    set(value) {
      field = value
      contentDescription = value?.let { listOfNotNull(it.label, it.text, it.note).filter { s -> s.isNotEmpty() }.joinToString(". ") }
      laidFor = -1
      requestLayout()
      invalidate()
    }

  /** Whether the block opens / closes its card: the outer gap is then the card's own. */
  var first = false
    set(value) { if (field != value) { field = value; requestLayout() } }
  /** Whether it stands right under a row: that row's own room below its lines is the gap (design: .row + .ctext). */
  var afterRow = false
    set(value) { if (field != value) { field = value; requestLayout() } }
  var last = false
    set(value) { if (field != value) { field = value; requestLayout() } }

  private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.getRobotoRegular(); textSize = Screen.dp(LABEL_SP).toFloat() }
  private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.getRobotoRegular(); textSize = Screen.dp(TEXT_SP).toFloat() }
  private val notePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.getRobotoRegular(); textSize = Screen.dp(LABEL_SP).toFloat() }
  private val numberPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.getRobotoBold(); textSize = Screen.dp(13f).toFloat(); textAlign = Paint.Align.CENTER }
  private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = Screen.dp(2f).toFloat() }
  private val disc = Paint(Paint.ANTI_ALIAS_FLAG)

  private var labelLayout: StaticLayout? = null
  private var textLayout: StaticLayout? = null
  private var noteLayout: StaticLayout? = null
  private var laidFor = -1

  init {
    layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT)
    // static: no click, no ripple, nothing for TalkBack to press
    isClickable = false
    isFocusable = false
    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
  }

  private fun layout(s: String?, paint: TextPaint, width: Int, lineDp: Float): StaticLayout? = s?.takeIf { it.isNotEmpty() }?.let {
    // the design's line heights (13 / 17, 16 / 21): the font's own line plus the rest, added between lines
    val fm = paint.fontMetricsInt
    val add = (Screen.dp(lineDp) - (fm.descent - fm.ascent)).coerceAtLeast(0).toFloat()
    StaticLayout.Builder.obtain(it, 0, it.length, paint, width)
      .setAlignment(Layout.Alignment.ALIGN_NORMAL)
      .setLineSpacing(add, 1f)
      .setIncludePad(false)
      .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
      .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
      .build()
  }

  private fun build(width: Int) {
    if (laidFor == width) return
    laidFor = width
    val b = block
    val w = (width - Screen.dp(column()) - Screen.dp(RIGHT)).coerceAtLeast(Screen.dp(48f))
    labelLayout = layout(b?.label, labelPaint, w, LABEL_LINE)
    val style = b?.style ?: Style.PLAIN
    textPaint.typeface = when (style) {
      Style.PLAIN -> Fonts.getRobotoRegular()
      Style.HEADING -> Fonts.getRobotoMedium()
      Style.CODE -> Fonts.getRobotoMono()
    }
    textPaint.textSize = Screen.dp(when (style) { Style.PLAIN -> TEXT_SP; Style.HEADING -> HEADING_SP; Style.CODE -> CODE_SP }).toFloat()
    val line = when (style) { Style.PLAIN -> TEXT_LINE; Style.HEADING -> HEADING_LINE; Style.CODE -> CODE_LINE }
    // its last word never alone on the last line, its dates whole (the Memory rows' rule)
    // someone else's words stay as they wrote them
    // a code is drawn as it is: its groups are where the code says
    textLayout = layout(b?.text?.let { if (b.quoted || style == Style.CODE) it else me.jagajaga.suslik.core.MemorySources.note(it) }, textPaint, w, line)
    noteLayout = layout(b?.note?.let { me.jagajaga.suslik.core.MemorySources.note(it) }, notePaint, w, LABEL_LINE)
  }

  private fun top() = if (afterRow) 0 else Screen.dp(if (first) OUTER else INNER)
  private fun bottom() = Screen.dp(if (last) OUTER else INNER)

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val width = MeasureSpec.getSize(widthMeasureSpec)
    build(width)
    var h = top() + bottom()
    // a label alone (the line under a field, design 06) has no gap under it: there is nothing to keep it from
    labelLayout?.let { h += it.height + if (textLayout != null) Screen.dp(LABEL_GAP) else 0 }
    textLayout?.let { h += it.height }
    // a note alone (a reason, a warning) has no gap above it: the block's own top is its room
    noteLayout?.let { h += (if (labelLayout != null || textLayout != null) Screen.dp(NOTE_GAP) else 0) + it.height }
    if (block?.step != null) h = h.coerceAtLeast(top() + Screen.dp(RING) + bottom())
    setMeasuredDimension(width, if (block == null) 0 else h)
  }

  private fun color(t: Tone) = Theme.getColor(when (t) {
    Tone.PLAIN -> ColorId.textLight
    Tone.GOOD -> ColorId.textNeutral
    Tone.BAD -> ColorId.textNegative
  })

  override fun onDraw(c: Canvas) {
    val b = block ?: return
    build(width)
    val rtl = Lang.rtl()
    var y = top().toFloat()
    fun draw(l: StaticLayout?, paint: TextPaint, color: Int) {
      l ?: return
      paint.color = color
      c.save()
      c.translate(if (rtl) (width - Screen.dp(column()) - l.width).toFloat() else Screen.dp(column()).toFloat(), y)
      l.draw(c)
      c.restore()
      y += l.height
    }
    draw(labelLayout, labelPaint, color(b.labelTone))
    if (labelLayout != null && textLayout != null) y += Screen.dp(LABEL_GAP)
    val textTop = y
    draw(textLayout, textPaint, Theme.getColor(ColorId.text))
    if (noteLayout != null && (labelLayout != null || textLayout != null)) y += Screen.dp(NOTE_GAP)
    draw(noteLayout, notePaint, color(b.noteTone))
    b.step?.let { drawStep(c, it, b.number, textTop, rtl) }
    if (b.quoted) drawMark(c, R.drawable.baseline_format_quote_close_24, textTop, rtl)
    else if (b.icon != 0 && !b.wide) drawMark(c, b.icon, textTop, rtl)
  }

  /**
   * Someone else's words (the quote mark) or [Block.icon]: in the description's grey, centred where a row's icon is,
   * on the text's first line.
   */
  private fun drawMark(c: Canvas, icon: Int, textTop: Float, rtl: Boolean) {
    val first = textLayout ?: return
    val d = Drawables.get(resources, icon) ?: return
    val size = Screen.dp(QUOTE)
    val fm = textPaint.fontMetrics
    val cy = textTop + first.getLineBaseline(0) + (fm.ascent + fm.descent) / 2f
    val cx = if (rtl) width - Screen.dp(QUOTE_CENTRE).toFloat() else Screen.dp(QUOTE_CENTRE).toFloat()
    c.save()
    c.translate(cx - size / 2f, cy - size / 2f)
    c.scale(size.toFloat() / d.minimumWidth, size.toFloat() / d.minimumHeight)
    Drawables.draw(c, d, 0f, 0f, Paints.getPorterDuffPaint(Theme.getColor(ColorId.textLight)))
    c.restore()
  }

  /** The step's ring, centred on the text's first line, in the gap left of the text column. */
  private fun drawStep(c: Canvas, step: Step, number: Int, textTop: Float, rtl: Boolean) {
    val first = textLayout ?: return
    val r = Screen.dp(RING) / 2f
    val cx = if (rtl) width - Screen.dp(RING_LEFT) - r else Screen.dp(RING_LEFT) + r
    val fm = textPaint.fontMetrics
    val cy = textTop + first.getLineBaseline(0) + (fm.ascent + fm.descent) / 2f
    val accent = Theme.getColor(ColorId.iconActive)
    val stroke = ring.strokeWidth / 2f
    when (step) {
      Step.DONE -> {
        disc.color = accent
        c.drawCircle(cx, cy, r, disc)
        val d = Drawables.get(resources, R.drawable.baseline_check_18) ?: return
        val size = Screen.dp(16f)
        c.save()
        c.translate(cx - size / 2f, cy - size / 2f)
        c.scale(size.toFloat() / d.minimumWidth, size.toFloat() / d.minimumHeight)
        Drawables.draw(c, d, 0f, 0f, Paints.getPorterDuffPaint(onAccent(accent)))
        c.restore()
      }
      Step.NOW, Step.LATER -> {
        val col = if (step == Step.NOW) accent else Theme.getColor(ColorId.textLight)
        ring.color = col
        c.drawCircle(cx, cy, r - stroke, ring)
        numberPaint.color = col
        val nm = numberPaint.fontMetrics
        c.drawText(number.toString(), cx, cy - (nm.ascent + nm.descent) / 2f, numberPaint)
      }
      Step.BUSY -> {
        // turning only while the step runs: the page shows BUSY only while its request is open (rule R4)
        ring.color = accent
        val a = (SystemClock.uptimeMillis() % 1000L) * 360f / 1000f
        val o = r - stroke
        c.drawArc(cx - o, cy - o, cx + o, cy + o, a, 270f, false, ring)
        postInvalidateOnAnimation()
      }
    }
  }

  /** White or near-black on the accent, whichever reads (as [SusChipsView]'s chosen chip). */
  private fun onAccent(accent: Int): Int = SusChipsView.onAccent(accent)

  companion object {
    /** Where text starts in a card: a tile row's title column (Telegram X's 73 dp with an icon). */
    const val TEXT_COLUMN = 73f
    /** A card's own inset, where its chips start: the text of a card with no icon column ([Block.wide]). */
    const val CARD_INSET = 16f
    /** The quote mark's size and centre (dp): where a tile row's icon stands. */
    private const val QUOTE = 20f
    private const val QUOTE_CENTRE = 30f
    private const val RIGHT = 16f
    private const val LABEL_SP = 13f
    private const val TEXT_SP = 16f
    private const val LABEL_LINE = 17f
    private const val TEXT_LINE = 21f
    private const val HEADING_SP = 17f
    private const val HEADING_LINE = 22f
    private const val CODE_SP = 20f
    private const val CODE_LINE = 28f
    private const val LABEL_GAP = 4f
    private const val NOTE_GAP = 6f
    /** Half the gap between two blocks; a card's own inset above its first and under its last. */
    private const val INNER = 8f
    private const val OUTER = 16f
    private const val RING = 22f
    /** The ring's left edge: centred where a tile row's tile is (19 + 22 + 32 = the text column). */
    private const val RING_LEFT = 19f
  }
}

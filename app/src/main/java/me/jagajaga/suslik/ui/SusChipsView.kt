/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import androidx.recyclerview.widget.RecyclerView
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Drawables
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen

/**
 * A row of action chips (design 11: "Person page", "Last meeting"): an accent icon and a label on Telegram X's
 * active filling, in theme colours. Taps call [onChip] with the chip's index. As a filter ([selected] >= 0) the chosen
 * chip is the accent with its own readable text; a chip without an icon ([Chip.icon] 0) is its label alone.
 * With [columns] set, the chips are a grid of equal cells (the live screen's quick actions, two by two) instead of a
 * row that wraps where it runs out.
 *
 * Each chip is a 48 dp touch target (its row's whole height, and half the gap beside it), however small it is drawn, and
 * a button of its own for TalkBack ([ExploreByTouchHelper]): Send, Edit and Decline are read and pressed one by one.
 */
class SusChipsView(context: Context) : View(context) {
  /**
   * [dot]: a colour drawn as a dot in the icon's place (a legend: Graphs' circles), or null. [hint]: a quieter word
   * after the label ("Catch up  1 min"), left out when the cell has no room for it. [off]: drawn pale, and a tap does nothing.
   * [primary]: the card's one next step (design rule R5: Send, Confirm, Yes), filled with the theme's own green (the
   * colour an on switch fills its track with) and its label and icon in the colour that reads on it; only the first
   * primary chip of a row is filled, so a card never offers two.
   * [link]: a quiet second thought drawn as a text link, not a pill (design 07b: "Not right?"): its label alone in the
   * accent green, medium, on no filling, with the same 48 dp target and TalkBack button; a row of links alone starts
   * its text at [linkColumn] (the card's text column, or its inset in a card with no icon column), under the text it is about.
   */
  data class Chip(val icon: Int, val label: String, val dot: Int? = null, val hint: String? = null, val off: Boolean = false, val primary: Boolean = false,
                  val link: Boolean = false) {
    val hasIcon: Boolean get() = !link && (icon != 0 || dot != null)
  }

  var chips: List<Chip> = emptyList()
    set(value) {
      field = value
      icons = value.map { if (it.icon != 0 && !it.link) Drawables.get(resources, it.icon) else null }
      requestLayout()
      invalidate()
      a11y.invalidateRoot()
    }
  var onChip: ((Int) -> Unit)? = null

  /** Where a row of links alone starts its text (dp): the text it is about's column ([SusTextBlock.TEXT_COLUMN] or [SusTextBlock.CARD_INSET]). */
  var linkColumn: Float = SusTextBlock.TEXT_COLUMN
    set(value) {
      field = value
      requestLayout()
      invalidate()
    }

  /** Cells per row of a grid (equal widths), or 0: a row that wraps. */
  var columns: Int = 0
    set(value) {
      field = value
      requestLayout()
      invalidate()
    }

  /** The chosen chip of a filter row, or -1 (action chips). */
  var selected: Int = -1
    set(value) {
      field = value
      invalidate()
    }

  /** Chips drawn as chosen besides [selected]: the filters that are set (Files: "PDF ×", "This week ×"). */
  var marked: Set<Int> = emptySet()
    set(value) {
      field = value
      invalidate()
    }

  private var icons: List<Drawable?> = emptyList()
  private var textPad = 0f
  private var pressed = -1
  private val bounds = ArrayList<android.graphics.RectF>()

  init {
    layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, Screen.dp(TOUCH))
  }

  /**
   * The chip under ([x], [y]), or -1: each chip's target is [TOUCH] dp tall around it, rows a whole target apart (the
   * first row's from the top of the view, the last row's to its bottom), and half the gap wider on each side
   * ([me.jagajaga.suslik.core.ChipTargets]).
   */
  internal fun hitAt(x: Float, y: Float): Int =
    me.jagajaga.suslik.core.ChipTargets.hit(Array(bounds.size) { floatArrayOf(bounds[it].left, bounds[it].top, bounds[it].right, bounds[it].bottom) },
      x, y, Screen.dp(TOUCH / 2f).toFloat(), Screen.dp(GAP / 2f).toFloat())

  /** TalkBack's view of the chips: one button each, with its label (and hint), enabled unless [Chip.off]. */
  private val a11y = object : ExploreByTouchHelper(this) {
    override fun getVirtualViewAt(x: Float, y: Float): Int = hitAt(x, y).takeIf { it >= 0 } ?: INVALID_ID

    override fun getVisibleVirtualViews(ids: MutableList<Int>) {
      for (i in chips.indices) ids.add(i)
    }

    @Suppress("DEPRECATION")
    override fun onPopulateNodeForVirtualView(id: Int, node: AccessibilityNodeInfoCompat) {
      val chip = chips.getOrNull(id)
      node.contentDescription = listOfNotNull(chip?.label, chip?.hint).joinToString(" ")
      node.className = android.widget.Button::class.java.name
      val r = bounds.getOrNull(id)
      // a node needs bounds: before the first layout, a pixel
      node.setBoundsInParent(if (r == null || r.isEmpty) android.graphics.Rect(0, 0, 1, 1) else android.graphics.Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()))
      node.isEnabled = chip?.off != true
      if (id == selected || id in marked) {
        node.isCheckable = true
        node.isChecked = true
      }
      if (chip?.off != true) node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
    }

    override fun onPerformActionForVirtualView(id: Int, action: Int, arguments: android.os.Bundle?): Boolean {
      if (action != AccessibilityNodeInfoCompat.ACTION_CLICK || chips.getOrNull(id)?.off != false) return false
      onChip?.invoke(id)
      sendEventForVirtualView(id, android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED)
      return true
    }
  }

  init {
    // after [a11y] is made (Kotlin initialises in the order written)
    ViewCompat.setAccessibilityDelegate(this, a11y)
  }

  override fun dispatchHoverEvent(event: MotionEvent): Boolean = a11y.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

  /** 15 sp, less (down to 12) only when a text-only filter row would not fit even at its narrowest padding. */
  private var textSp = 15f

  private fun textPaint() = Paints.getRegularTextPaint(textSp, Theme.getColor(ColorId.text))

  /** A link's label: medium, in the accent green the cards' "Suslik wrote this" label has ([SusTextBlock.Tone.GOOD]). */
  private fun linkPaint() = Paints.getMediumTextPaint(textSp, Theme.getColor(ColorId.textNeutral), false)

  /** Rows the chips took at the last layout: icon chips that do not fit go on to the next row, not cut to a stub. */
  private var rows = 1

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val width = MeasureSpec.getSize(widthMeasureSpec)
    if (chips.isNotEmpty()) layoutChips(width)
    setMeasuredDimension(width, if (chips.isEmpty()) 0 else Screen.dp(TOUCH) + (rows - 1) * Screen.dp(CHIP_HEIGHT + ROW_GAP))
  }

  private fun layoutChips(width: Int = measuredWidth) {
    bounds.clear()
    // links alone: their text at the card's text column, the pressed veil reaching LINK_PAD to its left
    val links = chips.isNotEmpty() && chips.all { it.link }
    val left = if (links) Screen.dp(linkColumn - LINK_PAD).toFloat() else Screen.dp(16f).toFloat()
    var x = left
    var top = Screen.dp(4f).toFloat()
    rows = 1
    val maxRight = width - Screen.dp(16f).toFloat()
    // Text-only chips (a filter row) narrow their padding before anything is cut: "Audio" fits at 720 px.
    val gap = Screen.dp(GAP)
    val textOnly = chips.isNotEmpty() && chips.all { !it.hasIcon && !it.link }
    var pad = Screen.dp(14f).toFloat()
    if (textOnly) {
      textSp = 15f
      val min = Screen.dp(8f).toFloat()
      while (textSp > 12f) {
        val t = chips.sumOf { textPaint().measureText(it.label).toDouble() }.toFloat()
        if (x + t + gap * (chips.size - 1) + 2 * min * chips.size <= maxRight) break
        textSp -= 0.5f
      }
      val text = chips.sumOf { textPaint().measureText(it.label).toDouble() }.toFloat()
      val room = maxRight - x - gap * (chips.size - 1) - text
      pad = (room / (2 * chips.size)).coerceIn(Screen.dp(8f).toFloat(), Screen.dp(14f).toFloat())
    }
    textPad = pad
    if (columns > 0) {
      // A grid: equal cells, a little tighter inside than a row's chips; one text size for all (15 sp, down to 12.5
      // when the longest label would be cut: "Suggest questions" in a 148 dp cell at 720 px, visual QA 2026-11-25).
      val cell = (maxRight - left - gap * (columns - 1)) / columns
      textSp = 15f
      fun fits() = chips.all { c ->
        (if (c.hasIcon) Screen.dp(ICON_LEFT_GRID + 18f + 8f + RIGHT_GRID) else Screen.dp(24f)) + textPaint().measureText(c.label) <= cell
      }
      while (textSp > 12.5f && !fits()) textSp -= 0.5f
      rows = (chips.size + columns - 1) / columns
      chips.forEachIndexed { i, _ ->
        val l = left + (i % columns) * (cell + gap)
        val t = top + (i / columns) * Screen.dp(CHIP_HEIGHT + ROW_GAP).toFloat()
        bounds.add(android.graphics.RectF(l, t, l + cell, t + Screen.dp(CHIP_HEIGHT)))
      }
      demoBounds()
      return
    }
    for (c in chips) {
      val w = if (c.link) 2 * Screen.dp(LINK_PAD) + linkPaint().measureText(c.label)
        else (if (c.hasIcon) Screen.dp(12f + 18f + 8f + 14f).toFloat() else 2 * pad) + textPaint().measureText(c.label)
      if (!textOnly && x > left && x + w > maxRight) {
        // Search filters at 720 px: the third chip was its × alone at the edge (visual QA 2026-11-16, qa-search-11).
        x = left
        top += Screen.dp(CHIP_HEIGHT + ROW_GAP)
        rows++
      }
      val right = (x + w).coerceAtMost(maxRight)
      bounds.add(android.graphics.RectF(x, top, right, top + Screen.dp(CHIP_HEIGHT)))
      x = right + gap
    }
    demoBounds()
  }

  /** For the checks only ([SusDemo.saysTaps]): where each chip is, for their real taps (chips are drawn on a canvas, not in the UI dump). */
  private fun demoBounds() {
    if (me.jagajaga.suslik.settings.SusDemo.saysTaps()) {
      val d = "chips|" + chips.indices.joinToString("|") { i -> chips[i].label + ":" + bounds[i].left.toInt() + "," + bounds[i].right.toInt() + "," + bounds[i].top.toInt() + "," + bounds[i].bottom.toInt() } + "|selected=" + selected
      if (contentDescription?.toString() != d) contentDescription = d
    }
  }

  override fun onDraw(c: Canvas) {
    layoutChips()
    val firstPrimary = chips.indexOfFirst { it.primary }
    val iconLeft = if (columns > 0) ICON_LEFT_GRID else 12f
    val radius = Screen.dp(CHIP_HEIGHT / 2f).toFloat()
    val fill = Theme.getColor(ColorId.fillingActive)
    chips.forEachIndexed { i, chip ->
      val r = bounds.getOrNull(i) ?: return@forEachIndexed
      if (r.width() <= 0) return@forEachIndexed
      val primary = i == firstPrimary
      val on = i == selected || i in marked || primary
      // a chosen chip is the accent; the primary one the theme's green, each with its own readable content
      val accent = Theme.getColor(if (primary) ColorId.togglerActiveBackground else ColorId.iconActive)
      val layer = if (chip.off) c.saveLayerAlpha(r, 102) else -1
      if (chip.link) {
        // a text link: no pill, only the press shows one
        if (i == pressed) c.drawRoundRect(r, radius, radius, Paints.fillingPaint(fill))
        val paint = linkPaint()
        val label = TextUtils.ellipsize(chip.label, paint, r.width() - 2 * Screen.dp(LINK_PAD), TextUtils.TruncateAt.END).toString()
        val fm = paint.fontMetrics
        c.drawText(label, r.left + Screen.dp(LINK_PAD), r.centerY() - (fm.ascent + fm.descent) / 2f, paint)
        if (layer >= 0) c.restoreToCount(layer)
        return@forEachIndexed
      }
      c.drawRoundRect(r, radius, radius, Paints.fillingPaint(if (on) accent else fill))
      // pressed: a filled chip takes a veil of its content's colour (its fill drawn twice would not change)
      if (i == pressed) c.drawRoundRect(r, radius, radius, Paints.fillingPaint(if (on) androidx.core.graphics.ColorUtils.setAlphaComponent(onAccent(accent), 41) else fill))
      chip.dot?.let { color ->
        // A legend dot: the colour itself (on a chosen chip ringed in the text's colour so it stays visible).
        val cx = r.left + Screen.dp(iconLeft + 9f)
        c.drawCircle(cx, r.centerY(), Screen.dp(6f).toFloat(), Paints.fillingPaint(color))
        if (on) c.drawCircle(cx, r.centerY(), Screen.dp(7.5f).toFloat(), Paints.getProgressPaint(onAccent(accent), Screen.dp(1.5f).toFloat()))
      }
      icons.getOrNull(i)?.let { d ->
        val size = Screen.dp(18f)
        c.save()
        c.translate(r.left + Screen.dp(iconLeft), r.centerY() - size / 2f)
        c.scale(size.toFloat() / d.minimumWidth, size.toFloat() / d.minimumHeight)
        // On a chosen chip (a set filter's ×) the icon takes the text's colour: the accent icon vanished on the accent fill. One
        // shared paint (Paints): its colour is chosen per chip.
        Drawables.draw(c, d, 0f, 0f, Paints.getPorterDuffPaint(if (on) onAccent(accent) else accent))
        c.restore()
      }
      val paint = if (on) Paints.getRegularTextPaint(textSp, onAccent(accent)) else textPaint()
      val iconed = icons.getOrNull(i) != null || chip.dot != null
      // a label alone in a grid's cell stands in its middle (the numbers to choose from); in a row it starts at the padding
      val textLeft = if (!iconed && columns > 0) r.centerX() - paint.measureText(chip.label).coerceAtMost(r.width() - 2 * textPad) / 2f
        else r.left + if (iconed) Screen.dp(iconLeft + 18f + 8f).toFloat() else textPad
      val room = r.right - (if (iconed) Screen.dp(if (columns > 0) RIGHT_GRID else 14f).toFloat() else textPad) - textLeft + 1f
      // The hint only whole, after the whole label; else the label alone (ellipsized as a last resort).
      val hintGap = Screen.dp(5f).toFloat()
      val hint = chip.hint?.takeIf { paint.measureText(chip.label) + hintGap + paint.measureText(it) <= room }
      val label = TextUtils.ellipsize(chip.label, paint, room, TextUtils.TruncateAt.END).toString()
      val fm = paint.fontMetrics
      val baseline = r.centerY() - (fm.ascent + fm.descent) / 2f
      val hintLeft = textLeft + paint.measureText(label) + hintGap
      c.drawText(label, textLeft, baseline, paint)
      // One shared paint (Paints): the hint's quieter colour is set after the label is drawn.
      if (hint != null) c.drawText(hint, hintLeft, baseline, Paints.getRegularTextPaint(textSp, if (on) onAccent(accent) else Theme.getColor(ColorId.textLight)))
      if (layer >= 0) c.restoreToCount(layer)
    }
  }

  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(e: MotionEvent): Boolean {
    val hit = hitAt(e.x, e.y).takeIf { chips.getOrNull(it)?.off != true } ?: -1
    when (e.action) {
      MotionEvent.ACTION_DOWN -> {
        pressed = hit
        invalidate()
        return hit >= 0
      }
      MotionEvent.ACTION_UP -> {
        val was = pressed
        pressed = -1
        invalidate()
        if (was >= 0 && was == hit) {
          performClick()
          onChip?.invoke(was)
        }
      }
      MotionEvent.ACTION_CANCEL -> {
        pressed = -1
        invalidate()
      }
    }
    return true
  }

  override fun performClick(): Boolean = super.performClick()

  companion object {
    /** White or near-black on the accent, whichever reads (the light theme's green is light enough for black). */
    @JvmStatic fun onAccent(accent: Int): Int {
      fun lin(c: Int): Double { val v = c / 255.0; return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4) }
      val l = 0.2126 * lin(android.graphics.Color.red(accent)) + 0.7152 * lin(android.graphics.Color.green(accent)) + 0.0722 * lin(android.graphics.Color.blue(accent))
      return if ((1.05) / (l + 0.05) >= (l + 0.05) / 0.05) android.graphics.Color.WHITE else 0xFF111111.toInt()
    }

    const val CHIP_HEIGHT = me.jagajaga.suslik.core.ChipTargets.CHIP_HEIGHT
    /** A chip's touch target, however small it is drawn (Android's 48 dp). */
    const val TOUCH = me.jagajaga.suslik.core.ChipTargets.TOUCH
    /** Between two chips. */
    private const val GAP = me.jagajaga.suslik.core.ChipTargets.GAP
    /** A grid cell's icon inset and right padding (dp). */
    private const val ICON_LEFT_GRID = 10f
    private const val RIGHT_GRID = 8f
    /** A link's room beside its text, for the pressed veil (dp). */
    private const val LINK_PAD = 8f
    /** Between two rows: a whole touch target from one row to the next (48 dp each, not 42). */
    private const val ROW_GAP = me.jagajaga.suslik.core.ChipTargets.ROW_GAP
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.theme.ColorId

/**
 * The chat composer, one row in every chat: a pill with "+", the message field and the mic, and beside it the send button,
 * a rounded square of the same height (One UI: a circle). The background of Telegram X's InputView, which spans the whole width under the
 * composer's buttons. As the text grows the pill grows up; the buttons and the square stay at the bottom.
 */
class GlassComposer : Drawable() {
  // The looks outside the Deep themes: the same two places, in glass (or opaque while glass is off).
  private val pill = GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_DENSE, ColorId.filling, 0f, HEIGHT_DP / 2f).also { it.overContent = true }
  private val square = GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_TINT, 0, 0f, SEND_RADIUS_DP).also { it.autoStyle = false }

  private val pillRect = RectF()
  private val sendRect = RectF()
  private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
  private var alpha = 255

  override fun draw(c: Canvas) {
    val b = bounds
    val side = Glass.dp(SIDE_DP); val h = Glass.dp(HEIGHT_DP); val gap = Glass.dp(GAP_DP)
    val top = b.top + Glass.dp(TOP_DP); val bottom = b.bottom - Glass.dp(BOTTOM_DP)
    if (Lang.rtl()) {
      sendRect.set(b.left + side, bottom - h, b.left + side + h, bottom)
      pillRect.set(sendRect.right + gap, top, b.right - side, bottom)
    } else {
      sendRect.set(b.right - side - h, bottom - h, b.right - side, bottom)
      pillRect.set(b.left + side, top, sendRect.left - gap, bottom)
    }
    val a = alpha / 255f
    if (DeepGlass.on()) {
      val roles = Expressive.roles()
      ExpressiveChat.drawRound(c, pillRect.left, pillRect.top, pillRect.right, pillRect.bottom, h / 2f, Expressive.fade(if (Expressive.oneUi()) roles.surfaceContainer else roles.surfaceContainerHighest, a))
      ExpressiveChat.drawRound(c, sendRect.left, sendRect.top, sendRect.right, sendRect.bottom, if (Expressive.oneUi()) h / 2f else Glass.dp(SEND_RADIUS_DP), Expressive.fade(Expressive.bubbleOut(), a))
      return
    }
    draw(c, pill, pillRect)
    if (Glass.on()) draw(c, square, sendRect) else {
      paint.color = Glass.accent()
      paint.alpha = alpha
      c.drawRoundRect(sendRect, Glass.dp(SEND_RADIUS_DP), Glass.dp(SEND_RADIUS_DP), paint)
    }
  }

  private fun draw(c: Canvas, d: GlassDrawable, r: RectF) {
    d.setBounds(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
    d.draw(c)
  }

  override fun onBoundsChange(bounds: Rect) {
    super.onBoundsChange(bounds)
    invalidateSelf()
  }

  override fun getOutline(outline: Outline) {
    outline.setRect(bounds)
    outline.alpha = 0f
  }

  override fun setAlpha(alpha: Int) { this.alpha = alpha; pill.alpha = alpha; square.alpha = alpha }
  override fun setColorFilter(colorFilter: ColorFilter?) {}
  @Deprecated("Deprecated in Java")
  override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

  companion object {
    const val SIDE_DP = 10f
    const val HEIGHT_DP = 48f
    const val GAP_DP = 6f
    const val SEND_RADIUS_DP = 17f
    /** Room above and below the pill inside the field's view. */
    const val TOP_DP = 6f
    const val BOTTOM_DP = 8f
    private const val CELL_DP = 38f
    private const val PAD_DP = 5f

    /** Telegram X's button views are this tall; the row's buttons are centred on the pill's last line. */
    private const val ROW_DP = 49f

    /** The middle of the send square, from the end of the screen; of the mic, from the same; of "+", from the start. */
    const val SEND_CENTER_DP = SIDE_DP + HEIGHT_DP / 2f
    const val MIC_CENTER_DP = SIDE_DP + HEIGHT_DP + GAP_DP + PAD_DP + CELL_DP / 2f
    const val PLUS_CENTER_DP = SIDE_DP + PAD_DP + CELL_DP / 2f
    private const val TEXT_START_DP = SIDE_DP + PAD_DP + CELL_DP + 2f
    private const val TEXT_END_DP = MIC_CENTER_DP + CELL_DP / 2f + 2f
    const val TEXT_SP = 15f

    /** How far the row's 49 dp views sit above the composer's bottom edge, px. */
    @JvmStatic fun rowLift(): Float = Glass.dp(BOTTOM_DP + (HEIGHT_DP - ROW_DP) / 2f)

    /** What the field leaves at its end for the mic and the send square, px. */
    @JvmStatic fun textEnd(): Int = Glass.dp(TEXT_END_DP).toInt()

    /** The message field: one line centred in the pill, more lines growing up from there. */
    @JvmStatic fun apply(v: android.widget.TextView) {
      v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, TEXT_SP)
      v.includeFontPadding = false
      val fm = v.paint.fontMetricsInt
      val room = Math.max(Glass.dp(8f), (Glass.dp(HEIGHT_DP) - (fm.descent - fm.ascent)) / 2f)
      val start = Glass.dp(TEXT_START_DP).toInt()
      val left = if (Lang.rtl()) textEnd() else start
      val right = if (Lang.rtl()) start else textEnd()
      v.setPadding(left, (Glass.dp(TOP_DP) + room).toInt(), right, (Glass.dp(BOTTOM_DP) + room).toInt())
      v.minimumHeight = Glass.dp(TOP_DP + HEIGHT_DP + BOTTOM_DP).toInt()
    }

    /** The reply / edit bar and the comments tray, which slide up out of the composer: a card as wide as the composer. */
    @JvmStatic fun replyCard(): GlassDrawable = GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_DENSE, ColorId.filling, 0f, Expressive.GROUP_RADIUS).also {
      it.fallbackFullBounds = true
      it.overContent = true
      val side = Glass.dp(SIDE_DP).toInt()
      it.inset.set(side, Glass.dp(3f).toInt(), side, 0)
    }

    /** Gives the [card] made by [replyCard] the corners of the look that is on now. */
    @JvmStatic fun restyle(card: Drawable?) { (card as? GlassDrawable)?.let { it.radiusDp = Expressive.GROUP_RADIUS; it.invalidateSelf() } }

    /** Whether the send button sits on a filled square (its icon is then drawn in [onTintColor]). */
    @JvmStatic fun onTint(): Boolean = true

    @JvmStatic fun onTintColor(): Int = if (DeepGlass.on()) Expressive.roles().onPrimary else -1
  }
}

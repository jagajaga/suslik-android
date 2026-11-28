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
import android.graphics.drawable.Drawable
import org.thunderdog.challegram.theme.ColorId

/**
 * The chat composer (design/mockups/liquid, chat): a floating glass capsule with the message field, emoji, attach and
 * camera, and beside it the mic / send button as its own tinted glass circle. The background of Telegram X's InputView,
 * which spans the whole width under the composer's buttons: the capsule leaves the last [CIRCLE_ROOM_DP] to the circle,
 * drawn where the mic / send button sits (the bottom row, so it stays put as the field grows). With glass off: Telegram
 * X's opaque bar.
 */
class GlassComposer @JvmOverloads constructor(private val twoLevel: Boolean = false) : Drawable() {
  val capsule = GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_DENSE, ColorId.filling, 0f, if (twoLevel) TWO_LEVEL_RADIUS_DP else 22f).also {
    it.fallbackFullBounds = true
    it.overContent = true // messages scroll under it
    it.shadow = true
    it.shadowBlurDp = 4f // fades out inside the 5 dp around the capsule
    it.shadowDyDp = 1f
  }
  val circle = GlassDrawable(GlassDrawable.SHAPE_CIRCLE, Glass.STYLE_TINT, 0, if (twoLevel) TWO_LEVEL_CIRCLE_DP else CIRCLE_DP).also {
    it.shadow = true
    it.shadowBlurDp = 4f
    it.shadowDyDp = 1f
    it.autoStyle = false
  }

  override fun draw(c: Canvas) {
    val b = bounds
    if (!Glass.on()) {
      capsule.bounds = b
      capsule.inset.set(0, 0, 0, 0)
      capsule.draw(c)
      if (twoLevel) {
        // The opaque look keeps the send button's circle: a plain disc in the accent, where the glass one sits.
        val rtl = org.thunderdog.challegram.core.Lang.rtl()
        val away = Glass.dp(TWO_LEVEL_MARGIN_DP + TWO_LEVEL_CIRCLE_INSET_DP + TWO_LEVEL_CIRCLE_DP / 2f)
        val cx = if (rtl) b.left + away else b.right - away
        val cy = b.bottom - Glass.dp(ROW_DP) / 2f - twoLevelRowLift()
        disc.color = Glass.accent()
        disc.alpha = discAlpha
        c.drawCircle(cx, cy, Glass.dp(TWO_LEVEL_CIRCLE_DP) / 2f, disc)
      }
      return
    }
    if (twoLevel) {
      val m = Glass.dp(TWO_LEVEL_MARGIN_DP).toInt()
      capsule.inset.set(m, Glass.dp(5f).toInt(), m, Glass.dp(5f).toInt())
      capsule.bounds = b
      capsule.draw(c)
      val rtl = org.thunderdog.challegram.core.Lang.rtl()
      val away = Glass.dp(TWO_LEVEL_MARGIN_DP + TWO_LEVEL_CIRCLE_INSET_DP + TWO_LEVEL_CIRCLE_DP / 2f)
      val cx = if (rtl) b.left + away else b.right - away
      val cy = b.bottom - Glass.dp(ROW_DP) / 2f - twoLevelRowLift()
      val r = Glass.dp(TWO_LEVEL_CIRCLE_DP) / 2f + Glass.dp(8f)
      circle.setBounds((cx - r).toInt(), (cy - r).toInt(), (cx + r).toInt(), (cy + r).toInt())
      circle.draw(c)
      return
    }
    val h = Glass.dp(5f).toInt()
    capsule.inset.set(Glass.dp(6f).toInt(), h, Glass.dp(CIRCLE_ROOM_DP).toInt(), h)
    capsule.bounds = b
    capsule.draw(c)
    val cx = b.right - Glass.dp(CIRCLE_RIGHT_DP)
    val cy = b.bottom - Glass.dp(ROW_DP) / 2f
    val r = Glass.dp(CIRCLE_DP) / 2f + Glass.dp(8f) // room for the shadow
    circle.setBounds((cx - r).toInt(), (cy - r).toInt(), (cx + r).toInt(), (cy + r).toInt())
    circle.draw(c)
  }

  override fun onBoundsChange(bounds: Rect) {
    super.onBoundsChange(bounds)
    invalidateSelf()
  }

  override fun getOutline(outline: Outline) {
    outline.setRect(bounds)
    outline.alpha = 0f
  }

  private val disc = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
  private var discAlpha = 255

  override fun setAlpha(alpha: Int) { capsule.alpha = alpha; circle.alpha = alpha; discAlpha = alpha }
  override fun setColorFilter(colorFilter: ColorFilter?) {}
  @Deprecated("Deprecated in Java")
  override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

  companion object {
    /** The composer's button row (Telegram X: 49 dp). */
    const val ROW_DP = 49f
    /** The circle: as tall as the single-line capsule (49 - 2 × 5 dp), its centre over the mic / send button. */
    const val CIRCLE_DP = 39f
    const val CIRCLE_RIGHT_DP = 26f
    /** What the capsule leaves at the right for the circle and the gap before it. */
    const val CIRCLE_ROOM_DP = 51.5f

    /**
     * The reply / edit bar (Telegram X's ReplyBarView, which slides up out of the composer): a glass card over the
     * composer row (capsule and circle), its close button inside it. Glass off: the opaque bar.
     */
    @JvmStatic @JvmOverloads fun replyCard(twoLevel: Boolean = false): GlassDrawable = GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_DENSE, ColorId.filling, 0f, 18f).also {
      it.fallbackFullBounds = true
      it.overContent = true
      val side = Glass.dp(if (twoLevel) TWO_LEVEL_MARGIN_DP else 6f).toInt()
      it.inset.set(side, Glass.dp(3f).toInt(), side, 0)
    }

    private const val TWO_LEVEL_RADIUS_DP = 26f
    private const val TWO_LEVEL_MARGIN_DP = 8f
    private const val TWO_LEVEL_CIRCLE_DP = 44f
    private const val TWO_LEVEL_CIRCLE_INSET_DP = 6f
    private const val TWO_LEVEL_TEXT_SIDE_DP = 26f
    private const val TWO_LEVEL_TEXT_TOP_DP = 16f
    /** The row of buttons above the bottom edge of the composer, so the circle has the same margin all round. */
    private const val TWO_LEVEL_LIFT_DP = 9f

    /** How far the buttons' row sits above where a one-level composer has it, px. */
    @JvmStatic fun twoLevelRowLift(): Float = Glass.dp(TWO_LEVEL_LIFT_DP)

    /** Telegram X's mic and Send (centred [CIRCLE_RIGHT_DP] from the end) over the two-level circle, px. */
    @JvmStatic fun twoLevelButtonShift(): Float = -(Glass.dp(TWO_LEVEL_MARGIN_DP + TWO_LEVEL_CIRCLE_INSET_DP + TWO_LEVEL_CIRCLE_DP / 2f) - Glass.dp(CIRCLE_RIGHT_DP))

    /** The message field's room: the text on top, and under it the row of buttons, which keeps its place as the text grows. */
    @JvmStatic fun applyTwoLevel(v: android.widget.TextView) {
      val side = Glass.dp(TWO_LEVEL_TEXT_SIDE_DP).toInt()
      v.setPadding(side, Glass.dp(TWO_LEVEL_TEXT_TOP_DP).toInt(), side, Glass.dp(ROW_DP + TWO_LEVEL_LIFT_DP).toInt())
    }

    /** Whether the send button sits on its circle (it then draws its icon white): glass or, glass off, the plain disc. */
    @JvmStatic fun onTint(): Boolean = true

    /** The icon's colour on the bright circle: dark on the bright green at night (the mockup's `--onsend`), else white. */
    @JvmStatic fun onTintColor(): Int = if (DeepGlass.family()?.accent == 0xFF2BD08C.toInt()) 0xFF04241A.toInt() else -1
  }
}

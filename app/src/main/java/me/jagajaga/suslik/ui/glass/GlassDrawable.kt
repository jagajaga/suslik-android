/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.util.StateSet
import androidx.core.graphics.ColorUtils
import org.thunderdog.challegram.theme.Theme

/**
 * The one glass surface (design/mockups/liquid, CSS class `.g`): translucent fill, a specular sheen from the top left,
 * a 1 px rim light on top and a faint border round it, and a soft dithered drop shadow outside
 * the shape. When [Glass.on] is false it draws Telegram X's opaque look instead ([fallbackColorId], no shadow).
 *
 * Shapes: [SHAPE_CIRCLE] (diameter [sizeDp], centred; 0 = fits the bounds), [SHAPE_CAPSULE], [SHAPE_ROUND] ([radiusDp]).
 * [inset] shrinks the shape inside the bounds (room for the shadow). [coverFactor] blends towards [Glass.STYLE_COVER]
 * (header buttons over a coloured cover that collapses into the bar). A [GlassBackdrop] is drawn inside the shape,
 * under the fill, when set.
 */
class GlassDrawable @JvmOverloads constructor(
  @JvmField var shape: Int,
  @JvmField var style: Int,
  @JvmField var fallbackColorId: Int = 0,
  @JvmField var sizeDp: Float = 0f,
  @JvmField var radiusDp: Float = 0f,
) : Drawable() {

  companion object {
    const val SHAPE_CIRCLE = 0
    const val SHAPE_CAPSULE = 1
    const val SHAPE_ROUND = 2
    private const val OPAQUE_ALPHA = 0xF2
    /** Glass over scrolling content without a blur under it (see [overContent]). */
    const val FLOAT_ALPHA = 0xF0
    /** The same, with a live blur under it. */
    const val FLOAT_OVER_BLUR_ALPHA = 0xD9

    /** Telegram X's circle button background ([org.thunderdog.challegram.theme.Theme.circleSelector]) as glass, with its ripple. */
    @JvmStatic fun circleSelector(sizeDp: Float, colorId: Int): Drawable {
      val glass = GlassDrawable(SHAPE_CIRCLE, Glass.STYLE_TINT, colorId, sizeDp)
      glass.tintColorId = colorId
      glass.shadow = true
      glass.shadowByHost = true
      return RippleDrawable(ColorStateList(arrayOf(StateSet.WILD_CARD), intArrayOf(0x40a0a0a0)), glass,
        GlassDrawable(SHAPE_CIRCLE, Glass.STYLE_BAR, 0, sizeDp).also { it.maskOnly = true })
    }

    /** A round button behind a header icon (back, menu, search, ⋮). */
    @JvmStatic fun headerButton(): GlassDrawable = GlassDrawable(SHAPE_CIRCLE, Glass.STYLE_BAR, 0, Expressive.BUTTON_HEIGHT).also {
      // A tight shadow: it has to fade out inside the 56 dp bar (the bar clips what reaches below it).
      it.shadow = true
      it.shadowBlurDp = 5f
      it.shadowDyDp = 1f
      it.shadowAlpha = .6f
    }
  }

  /** Accent for [Glass.STYLE_TINT] (theme colour id; 0 = the theme's active icon colour). */
  @JvmField var tintColorId = 0
  /** Circle buttons pick plain or tinted glass by their Telegram X colour ([Glass.circleStyle]). */
  @JvmField var autoStyle = true
  @JvmField var shadow = false
  @JvmField var shadowBlurDp = 18f
  @JvmField var shadowDyDp = 5f
  @JvmField var shadowAlpha = 1f
  /**
   * The view draws the shadow itself ([drawShadow] from its draw()): a view's background is recorded clipped to the
   * view, which cut a circle button's shadow into a visible square.
   */
  @JvmField var shadowByHost = false
  @JvmField var coverFactor = 0f
  @JvmField var alphaFactor = 1f
  @JvmField var maskOnly = false
  /** The opaque look fills the whole bounds, square (the drawer panel: Telegram X's drawer is edge to edge). */
  @JvmField var fallbackFullBounds = false
  /** Nothing is drawn past the bounds (a shape whose corners are meant to lie outside them). */
  @JvmField var clipToBounds = false
  @JvmField var backdrop: GlassBackdrop? = null
  /**
   * Text on it floats over content that scrolls under it (a chat's header and meeting pills, date pills, the composer,
   * the reply card). Without a live blur under it the glass is near-opaque ([FLOAT_ALPHA]), so the messages under it
   * show only as a faint ghost and its own text keeps its contrast (0.29.1.47601: message text read through the
   * meeting pill).
   */
  @JvmField var overContent = false
  /**
   * With [overContent]: fully opaque rather than near-opaque. For a popup menu, which opens over the header's own
   * buttons and title: at [FLOAT_ALPHA] their glyphs still read through its items (visual QA 2026-11-16, ⋮ menus).
   */
  @JvmField var solid = false

  /** A menu over the page: in the flat look it casts the window's own shadow, and in One UI has a hairline edge. */
  @JvmField var raised = false

  /** A sheet that holds groups of rows: in the flat look the page's colour rather than a raised surface's. */
  @JvmField var page = false

  /** Extra inset of the shape inside the bounds, px. */
  @JvmField val inset = Rect()
  /** The padding the drawable reports (a dialog's decor keeps its content inset), or none. */
  @JvmField var padding: Rect? = null

  override fun getPadding(out: Rect): Boolean {
    val p = padding ?: return super.getPadding(out)
    out.set(p)
    return true
  }

  private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.isDither = true }
  private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE; it.isDither = true }
  private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
  private val rect = RectF()
  private var sheenKey = 0L
  private var rimKey = 0L
  private val matrix = Matrix()
  private var alpha = 255

  /** The shape's rectangle inside [bounds] (for callers drawing on top). */
  fun shapeRect(out: RectF) { computeRect(); out.set(rect) }

  private fun computeRect() {
    val b = bounds
    rect.set((b.left + inset.left).toFloat(), (b.top + inset.top).toFloat(), (b.right - inset.right).toFloat(), (b.bottom - inset.bottom).toFloat())
    if (shape == SHAPE_CIRCLE) {
      val d = if (sizeDp > 0f) Glass.dp(sizeDp) else Math.min(rect.width(), rect.height())
      val cx = rect.centerX(); val cy = rect.centerY()
      rect.set(cx - d / 2f, cy - d / 2f, cx + d / 2f, cy + d / 2f)
    }
  }

  fun radius(): Float = when (shape) {
    SHAPE_CIRCLE, SHAPE_CAPSULE -> Math.min(rect.width(), rect.height()) / 2f
    else -> Math.min(Glass.dp(radiusDp), Math.min(rect.width(), rect.height()) / 2f)
  }

  override fun draw(c: Canvas) {
    computeRect()
    if (rect.width() <= 0f || rect.height() <= 0f) return
    val r = radius()
    if (maskOnly) {
      fillPaint.shader = null
      fillPaint.color = Color.BLACK
      c.drawRoundRect(rect, r, r, fillPaint)
      return
    }
    val a = alpha / 255f * alphaFactor
    val clipped = if (clipToBounds) c.save().also { c.clipRect(bounds) } else -1
    try {
      drawSurface(c, a, r)
    } finally {
      if (clipped != -1) c.restoreToCount(clipped)
    }
  }

  private fun drawSurface(c: Canvas, a: Float, r: Float) {
    if (!Glass.on()) {
      if (fallbackColorId != 0) {
        fillPaint.shader = null
        fillPaint.color = ColorUtils.setAlphaComponent(Theme.getColor(fallbackColorId), (Color.alpha(Theme.getColor(fallbackColorId)) * a).toInt())
        if (fallbackFullBounds) c.drawRect(bounds, fillPaint) else c.drawRoundRect(rect, r, r, fillPaint)
      }
      return
    }
    if (a <= 0f) return
    val p = palette()

    if (shadow && !shadowByHost) GlassShadow.draw(c, rect, r, Glass.dp(shadowBlurDp), Glass.dp(shadowDyDp), mul(p.shadow, a * shadowAlpha), shadowPaint)

    val bd = if (Glass.blurs()) backdrop else null
    bd?.draw(c, rect, r, a)

    fillPaint.shader = null
    // Over content without a blur: near-opaque. Not as white cover glass on a coloured bar (it is over the bar, not the
    // messages; 0.29.1.48788 turned it solid white under a white title).
    val float = overContent && coverFactor < .5f
    val dense = if (p.dense != 0) p.dense else p.fill
    val fill = if (bd == null) { if (float) ColorUtils.setAlphaComponent(dense, if (solid) 0xFF else Math.max(Color.alpha(p.fill), FLOAT_ALPHA)) else p.fill } else {
      // Until the blurred copy is there the glass is near-opaque: the sharp content under it must not show through.
      val cov = bd.coverage()
      // Over blurred messages (a chat's pills) denser, so a bubble under it is only a faint tint.
      val base = if (float) Math.max(Color.alpha(p.fill), FLOAT_OVER_BLUR_ALPHA) else Color.alpha(p.fill)
      ColorUtils.setAlphaComponent(if (float || cov < 1f) dense else p.fill, (base + (OPAQUE_ALPHA - base) * (1f - cov)).toInt())
    }
    fillPaint.color = mul(fill, a)
    c.drawRoundRect(rect, r, r, fillPaint)

    // Specular sheen: radial-gradient(140% 90% at 30% -20%, sheen 0%, transparent 55%).
    if (Color.alpha(p.sheen) > 0) {
      val key = rect.hashCode().toLong() * 31 + p.sheen
      if (key != sheenKey || sheenPaint.shader == null) {
        sheenKey = key
        val g = RadialGradient(0f, 0f, 1f, intArrayOf(p.sheen, ColorUtils.setAlphaComponent(p.sheen, Color.alpha(p.sheen) / 2), p.sheen and 0xFFFFFF),
          floatArrayOf(0f, .3f, .55f), Shader.TileMode.CLAMP)
        matrix.reset()
        matrix.setScale(rect.width() * 1.4f, rect.height() * .9f)
        matrix.postTranslate(rect.left + rect.width() * .3f, rect.top - rect.height() * .2f)
        g.setLocalMatrix(matrix)
        sheenPaint.shader = g
      }
      sheenPaint.alpha = (255 * a).toInt()
      c.drawRoundRect(rect, r, r, sheenPaint)
    }

    // No grain overlay: the sheen and rim gradients are dithered by their paints (±½ level, ordered), the backdrop by
    // its blur; a flat fill has nothing to band.

    val edge = if (raised && Expressive.oneUi()) Expressive.roles().outlineVariant else p.rim
    if (edge == 0 && p.rim2 == 0) return // Material has no edges

    if (DeepGlass.on()) { // One UI's round buttons and menus: a hairline
      val w = Math.max(1f, Glass.dp(.67f))
      rimPaint.shader = null
      rimKey = 0L
      rimPaint.strokeWidth = w
      rimPaint.color = mul(edge, a)
      c.drawRoundRect(rect.left + w / 2f, rect.top + w / 2f, rect.right - w / 2f, rect.bottom - w / 2f, r - w / 2f, r - w / 2f, rimPaint)
      return
    }

    // Rim: light along the top edge, a faint darker line along the bottom.
    val sw = Math.max(1f, Glass.dp(1f))
    val key = rect.hashCode().toLong() * 31 + p.rim * 17L + p.rim2
    if (key != rimKey || rimPaint.shader == null) {
      rimKey = key
      rimPaint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, intArrayOf(p.rim, p.rim2, p.rim2, ColorUtils.setAlphaComponent(p.rim2, Math.min(255, Color.alpha(p.rim2) * 2))),
        floatArrayOf(0f, .35f, .8f, 1f), Shader.TileMode.CLAMP)
    }
    rimPaint.strokeWidth = sw
    rimPaint.alpha = (255 * a).toInt()
    val h = sw / 2f
    c.drawRoundRect(rect.left + h, rect.top + h, rect.right - h, rect.bottom - h, r - h, r - h, rimPaint)
  }

  /** Draws only the shadow (for [shadowByHost]), in the host view's own canvas, where it is not clipped to the view. */
  fun drawShadow(c: Canvas) {
    if (!shadow || maskOnly || !Glass.on()) return
    computeRect()
    if (rect.width() <= 0f || rect.height() <= 0f) return
    val a = alpha / 255f * alphaFactor
    GlassShadow.draw(c, rect, radius(), Glass.dp(shadowBlurDp), Glass.dp(shadowDyDp), mul(palette().shadow, a * shadowAlpha), shadowPaint)
  }

  private fun palette(): Glass.Palette {
    if (page && DeepGlass.on()) {
      val x = Expressive.roles()
      val fill = if (Expressive.isDark() && Expressive.oneUi()) x.surfaceContainerLow else x.surface // One UI's night page is black: no edge
      return Glass.Palette(fill, 0, 0, 0, 0, fill)
    }
    var s = style
    var tint = 0
    if (s == Glass.STYLE_TINT || autoStyle && tintColorId != 0) {
      if (autoStyle && tintColorId != 0) s = Glass.circleStyle(tintColorId)
      tint = if (tintColorId != 0) Theme.getColor(tintColorId) else Glass.accent()
    }
    val p = Glass.palette(s, tint)
    if (coverFactor <= 0f) return p
    val cv = Glass.palette(Glass.STYLE_COVER)
    val f = Math.min(1f, coverFactor)
    return Glass.Palette(ColorUtils.blendARGB(p.fill, cv.fill, f), ColorUtils.blendARGB(p.rim, cv.rim, f), ColorUtils.blendARGB(p.rim2, cv.rim2, f),
      ColorUtils.blendARGB(p.sheen, cv.sheen, f), ColorUtils.blendARGB(p.shadow, cv.shadow, f))
  }

  private fun mul(color: Int, a: Float): Int = if (a >= 1f) color else ColorUtils.setAlphaComponent(color, (Color.alpha(color) * a).toInt())

  override fun setAlpha(alpha: Int) {
    if (this.alpha != alpha) { this.alpha = alpha; invalidateSelf() }
  }

  override fun getAlpha(): Int = alpha
  override fun setColorFilter(colorFilter: ColorFilter?) {}
  @Deprecated("Deprecated in Java")
  override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

  override fun getOutline(outline: android.graphics.Outline) {
    computeRect()
    val r = radius()
    outline.setRoundRect(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt(), r)
    // Glass draws its own dithered shadow; the opaque look keeps Telegram X's elevation shadow.
    outline.alpha = if (Glass.on() && !maskOnly && !(raised && DeepGlass.on())) 0f else 1f
  }
}

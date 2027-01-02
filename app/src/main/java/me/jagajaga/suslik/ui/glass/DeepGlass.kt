/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import org.thunderdog.challegram.theme.ThemeId
import org.thunderdog.challegram.theme.ThemeManager

/**
 * "Deep glass" (design/depth.mjs, direction A with the final reading column, `F`; the default look since the owner's "very flat, everything blends"): the
 * four built-in Deep themes, what they mean for the glass surfaces, and the wallpaper picked for each. [GlassWallpaper]
 * draws the picture; [Glass.palette] takes the colours from here while a Deep theme is on. Surfaces part by real lift
 * shadows and luminance steps, not only 1 px rims. The other themes stay exactly as they were ("classic").
 */
object DeepGlass {
  /** Whether [themeId] is one of the Deep themes. */
  @JvmStatic fun isDeepTheme(themeId: Int): Boolean =
    themeId == ThemeId.DEEP_GREEN || themeId == ThemeId.DEEP_GREEN_LIGHT || themeId == ThemeId.DEEP_BLUE || themeId == ThemeId.DEEP_BLUE_LIGHT || isOne(themeId)

  /** The theme being shown, or being animated to. */
  private fun currentId(): Int = ThemeManager.instance().suslikTargetThemeId()

  /** Whether the current theme is a Deep one. Cheap: called from draw(). */
  @JvmStatic fun on(): Boolean = isDeepTheme(currentId())

  @JvmStatic fun isBlue(themeId: Int) = themeId == ThemeId.DEEP_BLUE || themeId == ThemeId.DEEP_BLUE_LIGHT

  /** One UI's pair: the second look ([Expressive.oneUi]). */
  @JvmStatic fun isOne(themeId: Int) = themeId == ThemeId.DEEP_ONE || themeId == ThemeId.DEEP_ONE_LIGHT

  /** The same accent for the other half of the day (Night Mode's toggle): the theme pair of [themeId]. */
  @JvmStatic fun pair(themeId: Int, dark: Boolean): Int = when {
    isOne(themeId) -> if (dark) ThemeId.DEEP_ONE else ThemeId.DEEP_ONE_LIGHT
    isBlue(themeId) -> if (dark) ThemeId.DEEP_BLUE else ThemeId.DEEP_BLUE_LIGHT
    else -> if (dark) ThemeId.DEEP_GREEN else ThemeId.DEEP_GREEN_LIGHT
  }

  internal fun wallpaperSpec(): WallpaperPixels.Spec? = when (currentId()) {
    ThemeId.DEEP_GREEN -> WallpaperPixels.GREEN_DARK
    ThemeId.DEEP_GREEN_LIGHT -> WallpaperPixels.GREEN_LIGHT
    ThemeId.DEEP_BLUE -> WallpaperPixels.BLUE_DARK
    ThemeId.DEEP_BLUE_LIGHT -> WallpaperPixels.BLUE_LIGHT
    else -> null
  }

  /**
   * The colours of direction A (design/depth.mjs `DIR.F.vars` and `GREEN.F`), per family. `bar`, `pill`, `comp`, `sheet`,
   * `card` are translucent over the wallpaper; `opaque*` are the same surfaces over the wallpaper's mean colour, for
   * where the glass cannot be see-through (content scrolling under it with no blur, glass off).
   */
  class Family(
    @JvmField val bar: Int, @JvmField val barShadow: Int, @JvmField val pill: Int, @JvmField val rim: Int, @JvmField val rim2: Int, @JvmField val pillShadow: Int,
    @JvmField val comp: Int, @JvmField val sheet: Int, @JvmField val hair: Int, @JvmField val bigShadow: Int,
    @JvmField val accent: Int, @JvmField val accentShadow: Int, @JvmField val bubbleOut: Int, @JvmField val bubbleOutShadow: Int,
    @JvmField val bubbleIn: Int, @JvmField val bubbleRim: Int, @JvmField val bubbleRim2: Int, @JvmField val bubbleShadow: Int,
    @JvmField val card: Int, @JvmField val opaqueDense: Int, @JvmField val opaquePill: Int, @JvmField val opaqueBar: Int,
  )

  /** The flat surfaces of [Expressive]: opaque, no rim, a shadow only under what floats. */
  private fun flat(x: Expressive.Roles) = Family(
    bar = x.surface, barShadow = 0, pill = x.surfaceContainerHigh, rim = 0, rim2 = 0, pillShadow = 0x33000000,
    comp = if (Expressive.oneUi()) x.surfaceContainer else x.surfaceContainerHighest, sheet = x.surfaceContainer, hair = x.outlineVariant, bigShadow = 0,
    accent = x.primary, accentShadow = 0x33000000, bubbleOut = Expressive.bubbleOut(), bubbleOutShadow = 0,
    bubbleIn = x.surface, bubbleRim = 0, bubbleRim2 = 0, bubbleShadow = 0,
    card = x.surfaceContainer, opaqueDense = x.surfaceContainerHigh, opaquePill = x.surfaceContainerHigh, opaqueBar = x.surface,
  )

  private var shown: Family? = null
  private var shownRoles: Expressive.Roles? = null

  /** The current family, or null when the current theme is not a Deep one. */
  @JvmStatic fun family(): Family? {
    val id = currentId()
    if (!isDeepTheme(id)) return null
    val roles = Expressive.roles()
    shown?.let { if (shownRoles === roles) return it }
    shownRoles = roles
    return flat(roles).also { shown = it }
  }

  private val panelFill = Paint(Paint.ANTI_ALIAS_FLAG)
  private val panelRim = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE }
  private val panelShadow = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
  private val panelRect = RectF()
  private var rimShader: LinearGradient? = null
  private var rimKey = 0L
  private val rimMatrix = Matrix()

  /**
   * A lifted surface drawn straight on a canvas (a list card, the chat list's sheet, a bubble), allocating nothing per
   * frame: a soft shadow that never lies under the fill ([GlassShadow.drawNine], built once per radius and blur), the
   * fill, a bright 1 px rim fading out down the top corners (`inset 0 1px 0 rim`) and a faint ring (`inset 0 0 0 1px rim2`).
   * With [path] set the fill and ring follow it instead of the rounded rectangle (a bubble's merged corners).
   */
  @JvmStatic fun drawPanel(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, fill: Int, rim: Int, rim2: Int, shadow: Int, blur: Float, dy: Float, path: Path? = null) {
    if (r <= l || b <= t) return
    panelRect.set(l, t, r, b)
    if (Color.alpha(shadow) != 0) GlassShadow.drawNine(c, panelRect, radius, blur, dy, shadow, panelShadow)
    panelFill.color = fill
    if (path != null) c.drawPath(path, panelFill) else c.drawRoundRect(panelRect, radius, radius, panelFill)
    val sw = Math.max(1f, Glass.dp(1f))
    val h = sw / 2f
    panelRim.strokeWidth = sw
    panelRim.shader = null
    if (Color.alpha(rim2) != 0) {
      panelRim.color = rim2
      if (path != null) c.drawPath(path, panelRim) else c.drawRoundRect(l + h, t + h, r - h, b - h, radius - h, radius - h, panelRim)
    }
    if (Color.alpha(rim) != 0) {
      val key = rim.toLong() shl 32 or (radius.toLong() and 0xFFFFFFFFL)
      var shader = rimShader
      if (shader == null || key != rimKey) {
        rimKey = key
        shader = LinearGradient(0f, 0f, 0f, Math.max(radius, sw * 2f), rim, rim and 0xFFFFFF, Shader.TileMode.CLAMP)
        rimShader = shader
      }
      rimMatrix.setTranslate(0f, t)
      shader.setLocalMatrix(rimMatrix)
      panelRim.shader = shader
      panelRim.color = Color.BLACK
      val saved = c.save()
      c.clipRect(l, t, r, Math.min(b, t + Math.max(radius, sw * 2f)))
      if (path != null) c.drawPath(path, panelRim) else c.drawRoundRect(l + h, t + h, r - h, b - h, radius - h, radius - h, panelRim)
      c.restoreToCount(saved)
      panelRim.shader = null
    }
  }
}

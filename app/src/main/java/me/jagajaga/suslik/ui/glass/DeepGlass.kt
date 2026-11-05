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
import org.thunderdog.challegram.theme.ThemeTemporary

/**
 * "Deep glass" (design/depth.mjs, direction A with the final reading column, `F`; the default look since the owner's "very flat, everything blends"): the
 * four built-in Deep themes, what they mean for the glass surfaces, and the wallpaper picked for each. [GlassWallpaper]
 * draws the picture; [Glass.palette] takes the colours from here while a Deep theme is on. Surfaces part by real lift
 * shadows and luminance steps, not only 1 px rims. The other themes stay exactly as they were ("classic").
 */
object DeepGlass {
  /** Whether [themeId] is one of the Deep themes. */
  @JvmStatic fun isDeepTheme(themeId: Int): Boolean =
    themeId == ThemeId.DEEP_GREEN || themeId == ThemeId.DEEP_GREEN_LIGHT || themeId == ThemeId.DEEP_BLUE || themeId == ThemeId.DEEP_BLUE_LIGHT

  /** The theme being shown, or being animated to. */
  private fun currentId(): Int {
    val theme = ThemeManager.currentThemeFast() ?: ThemeManager.instance().currentTheme()
    return if (theme is ThemeTemporary) theme.toTheme.id else theme.id
  }

  /** Whether the current theme is a Deep one. Cheap: called from draw(). */
  @JvmStatic fun on(): Boolean = isDeepTheme(currentId())

  @JvmStatic fun isBlue(themeId: Int) = themeId == ThemeId.DEEP_BLUE || themeId == ThemeId.DEEP_BLUE_LIGHT

  /** The same accent for the other half of the day (Night Mode's toggle): the theme pair of [themeId]. */
  @JvmStatic fun pair(themeId: Int, dark: Boolean): Int = when {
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
    @JvmField val card: Int, @JvmField val opaqueDense: Int, @JvmField val opaqueBar: Int,
  )

  private fun rgba(r: Int, g: Int, b: Int, a: Float) = Color.argb(Math.round(a * 255f), r, g, b)

  private val GREEN_DARK = Family(
    bar = rgba(120, 215, 170, .24f), barShadow = rgba(0, 12, 8, .55f), pill = rgba(170, 240, 205, .10f), rim = rgba(255, 255, 255, .42f), rim2 = rgba(255, 255, 255, .08f), pillShadow = rgba(0, 12, 8, .42f),
    comp = rgba(140, 230, 190, .17f), sheet = rgba(3, 17, 13, .48f), hair = rgba(255, 255, 255, .13f), bigShadow = rgba(0, 12, 8, .55f),
    accent = 0xFF2BD08C.toInt(), accentShadow = rgba(30, 190, 125, .45f), bubbleOut = 0xFF0E8056.toInt(), bubbleOutShadow = rgba(0, 55, 35, .55f),
    bubbleIn = rgba(3, 16, 12, .54f), bubbleRim = rgba(255, 255, 255, .15f), bubbleRim2 = rgba(255, 255, 255, .04f), bubbleShadow = rgba(0, 12, 8, .35f),
    card = rgba(120, 225, 175, .17f), opaqueDense = 0xF21E4A3A.toInt(), opaqueBar = 0xFF1E6048.toInt(),
  )
  private val GREEN_LIGHT = Family(
    bar = rgba(255, 255, 255, .62f), barShadow = rgba(15, 70, 45, .20f), pill = rgba(255, 255, 255, .66f), rim = rgba(255, 255, 255, .98f), rim2 = rgba(15, 70, 45, .07f), pillShadow = rgba(15, 70, 45, .20f),
    comp = rgba(255, 255, 255, .70f), sheet = rgba(255, 255, 255, .52f), hair = rgba(15, 70, 45, .13f), bigShadow = rgba(15, 70, 45, .24f),
    accent = 0xFF0E9A62.toInt(), accentShadow = rgba(15, 140, 90, .38f), bubbleOut = 0xFF10764D.toInt(), bubbleOutShadow = rgba(10, 100, 65, .32f),
    bubbleIn = rgba(255, 255, 255, .80f), bubbleRim = rgba(255, 255, 255, 1f), bubbleRim2 = rgba(15, 70, 45, .05f), bubbleShadow = rgba(15, 70, 45, .16f),
    card = rgba(255, 255, 255, .80f), opaqueDense = 0xF2F3FBF7.toInt(), opaqueBar = 0xFFF3FBF7.toInt(),
  )
  private val BLUE_DARK = Family(
    bar = rgba(140, 172, 232, .30f), barShadow = rgba(2, 8, 20, .55f), pill = rgba(190, 212, 250, .11f), rim = rgba(255, 255, 255, .42f), rim2 = rgba(255, 255, 255, .08f), pillShadow = rgba(2, 8, 20, .42f),
    comp = rgba(150, 185, 240, .20f), sheet = rgba(6, 16, 34, .46f), hair = rgba(255, 255, 255, .13f), bigShadow = rgba(2, 8, 20, .55f),
    accent = 0xFF3D82FF.toInt(), accentShadow = rgba(45, 110, 250, .50f), bubbleOut = 0xFF2559E6.toInt(), bubbleOutShadow = rgba(10, 45, 160, .50f),
    bubbleIn = rgba(5, 14, 32, .52f), bubbleRim = rgba(255, 255, 255, .15f), bubbleRim2 = rgba(255, 255, 255, .04f), bubbleShadow = rgba(2, 8, 20, .35f),
    card = rgba(120, 160, 225, .26f), opaqueDense = 0xF21F3A66.toInt(), opaqueBar = 0xFF22508E.toInt(),
  )
  private val BLUE_LIGHT = Family(
    bar = rgba(255, 255, 255, .62f), barShadow = rgba(20, 50, 100, .20f), pill = rgba(255, 255, 255, .66f), rim = rgba(255, 255, 255, .98f), rim2 = rgba(20, 50, 100, .07f), pillShadow = rgba(20, 50, 100, .20f),
    comp = rgba(255, 255, 255, .66f), sheet = rgba(255, 255, 255, .52f), hair = rgba(20, 50, 100, .13f), bigShadow = rgba(20, 50, 100, .24f),
    accent = 0xFF1F78E6.toInt(), accentShadow = rgba(20, 110, 230, .42f), bubbleOut = 0xFF1C64CC.toInt(), bubbleOutShadow = rgba(20, 90, 210, .34f),
    bubbleIn = rgba(255, 255, 255, .80f), bubbleRim = rgba(255, 255, 255, 1f), bubbleRim2 = rgba(20, 50, 100, .05f), bubbleShadow = rgba(20, 50, 100, .16f),
    card = rgba(255, 255, 255, .86f), opaqueDense = 0xF2F3F8FE.toInt(), opaqueBar = 0xFFF3F8FE.toInt(),
  )

  /** The current family, or null when the current theme is not a Deep one. */
  @JvmStatic fun family(): Family? = when (currentId()) {
    ThemeId.DEEP_GREEN -> GREEN_DARK
    ThemeId.DEEP_GREEN_LIGHT -> GREEN_LIGHT
    ThemeId.DEEP_BLUE -> BLUE_DARK
    ThemeId.DEEP_BLUE_LIGHT -> BLUE_LIGHT
    else -> null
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

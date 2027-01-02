/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.thunderdog.challegram.telegram.TdlibAccentColor
import org.thunderdog.challegram.theme.Theme

/** The top of a recording, a person and a chat's info in [Expressive]'s look: one tone, with its deeper flower in the corner. */
object ExpressiveCover {
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val rect = RectF()
  private val clip = Path()

  @JvmStatic fun tone(accent: TdlibAccentColor): Expressive.Tone = Expressive.toneOf(accent.id)

  /** What is written on the cover of [accent]: the tone's own dark or light colour; white on Telegram X's strong colours. */
  @JvmStatic fun textColor(accent: TdlibAccentColor?): Int = if (DeepGlass.on() && accent != null) onCover(accent) else 0xFFFFFFFF.toInt()

  /** One UI has no coloured cover: the page itself, its name and picture on it. */
  private fun onCover(accent: TdlibAccentColor): Int = if (Expressive.oneUi()) Expressive.roles().onSurface else tone(accent).on()

  /** The line under the title. */
  @JvmStatic fun lineColor(accent: TdlibAccentColor?): Int =
    if (DeepGlass.on() && accent != null) (if (Expressive.oneUi()) Expressive.roles().onSurfaceVariant else Expressive.fade(onCover(accent), .86f)) else Expressive.fade(0xFFFFFFFF.toInt(), Theme.getSubtitleAlpha())

  /** The cover in [l, t, r, b] (corners of [radius] px while it folds into the avatar), cut at [bottom]. */
  @JvmStatic fun draw(c: Canvas, l: Int, t: Int, r: Int, b: Int, bottom: Int, alpha: Float, accent: TdlibAccentColor, radius: Float) {
    if (alpha <= 0f || r <= l || b <= t) return
    val tone = tone(accent)
    rect.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
    paint.color = Expressive.fade(if (Expressive.oneUi()) Expressive.roles().surface else tone.container(), alpha)
    c.drawRoundRect(rect, radius, radius, paint)
    if (Expressive.oneUi()) return
    val save = c.save()
    clip.reset()
    clip.addRoundRect(rect, radius, radius, Path.Direction.CW)
    c.clipPath(clip)
    Expressive.drawShape(c, Expressive.Shape.FLOWER, r - Expressive.dp(52f), bottom - Expressive.dp(34f), Expressive.dp(92f), tone.deep(), alpha)
    c.restoreToCount(save)
  }
}

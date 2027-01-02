/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.Canvas
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import me.jagajaga.suslik.core.Markdown
import me.jagajaga.suslik.ui.glass.DeepGlass
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.ExpressiveChat
import me.jagajaga.suslik.ui.glass.Symbols
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI

/**
 * How the boxes in an answer look (tables, code, details) and its check boxes: one surface, one hairline, one label, one
 * button for all of them. What is in a box and where is util/text/SuslikBox; nothing else paints one
 * (scripts/check-native.sh).
 */
// feature: chat.markdown
object AnswerBox {
  /** What a box is drawn on: an answer on the chat itself, or a bubble, whose own [text] colour is all that is known of it. */
  class Ground(@JvmField val plain: Boolean, @JvmField val text: Int, @JvmField val alpha: Float)

  @JvmStatic fun ground(reading: Boolean, text: Int, alpha: Float) = Ground(reading && DeepGlass.on(), text, alpha)

  private fun of(g: Ground, role: (Expressive.Roles) -> Int, strength: Float): Int =
    Expressive.fade(if (g.plain) role(Expressive.roles()) else Expressive.fade(g.text, strength), g.alpha)

  /** A box in a box is a step lighter or darker than the one around it. */
  @JvmStatic fun surface(c: Canvas, g: Ground, l: Float, t: Float, r: Float, b: Float, depth: Int) =
    ExpressiveChat.drawRound(c, l, t, r, b, radius(depth), of(g, { if (depth % 2 == 0) it.surfaceContainer else it.surfaceContainerHighest }, .08f))

  /** Behind code and sources within a text that is in [depth] boxes: as a box there would be. */
  @JvmStatic fun chip(depth: Int): Int =
    if (depth == 0 || !DeepGlass.on()) ViewLook.code() else Expressive.roles().let { if (depth % 2 == 0) it.surfaceContainer else it.surfaceContainerHighest }

  @JvmStatic fun radius(depth: Int): Float = Expressive.dp(if (depth == 0) Expressive.GROUP_RADIUS else 12f)

  @JvmStatic fun hairline(c: Canvas, g: Ground, l: Float, r: Float, y: Float, depth: Int) =
    c.drawRect(l, y, r, y + Screen.separatorSize(), Paints.fillingPaint(of(g, { if (depth % 2 == 0) it.outlineVariant else Expressive.fade(it.onSurfaceVariant, .3f) }, .15f)))

  /** Under a finger. */
  @JvmStatic fun pressed(c: Canvas, g: Ground, l: Float, t: Float, r: Float, b: Float, radius: Float) =
    ExpressiveChat.drawRound(c, l, t, r, b, radius, of(g, { Expressive.fade(it.onSurface, .08f) }, .08f))

  @JvmStatic fun muted(g: Ground): Int = of(g, { it.onSurfaceVariant }, .66f)
  @JvmStatic fun accent(g: Ground): Int = of(g, { it.primary }, 1f)

  private val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG)

  /** A box's own word: the language of its code, what its button does. Its middle is at [cy]. */
  @JvmStatic fun label(c: Canvas, text: String, x: Float, cy: Float, room: Float, sizePx: Float, color: Int) {
    paint.typeface = Fonts.getRobotoMedium()
    paint.textSize = sizePx
    paint.color = color
    val shown = TextUtils.ellipsize(text, paint, room, TextUtils.TruncateAt.END).toString()
    c.drawText(shown, x, cy - (paint.ascent() + paint.descent()) / 2f, paint)
  }

  @JvmStatic fun boxSymbol(c: Canvas, symbol: Int, cx: Float, cy: Float, sizeDp: Float, color: Int) =
    Expressive.drawSymbol(c, symbol, cx, cy, Expressive.dp(sizeDp), color, false)

  /** The arrow of details: down when they are closed, up when they are open. */
  @JvmStatic fun chevron(c: Canvas, g: Ground, cx: Float, cy: Float, open: Float) {
    c.save()
    c.rotate(180f * open, cx, cy)
    boxSymbol(c, Symbols.EXPAND_MORE, cx, cy, 22f, muted(g))
    c.restore()
  }

  @JvmStatic fun check(c: Canvas, g: Ground, done: Boolean, cx: Float, cy: Float, sizePx: Float) =
    Expressive.drawSymbol(c, if (done) Symbols.CHECK_BOX else Symbols.CHECK_BOX_OUTLINE_BLANK, cx, cy, sizePx, if (done) accent(g) else muted(g), done)

  // ---------------------------------------------------------------- what its buttons do

  @JvmStatic fun copy(text: String) = UI.copyText(text, R.string.CopiedText)

  /** A whole table or a whole code block on a page of its own. */
  @JvmStatic fun open(view: View, kind: String, text: String) {
    val c = ViewController.findRoot(view) ?: UI.getContext(view.context).navigation().currentStackItem ?: return
    c.tdlib().ui().openUrl(c, Markdown.viewLink(kind, text), null)
  }
}

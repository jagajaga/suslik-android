/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.util.LruCache
import me.jagajaga.suslik.core.Drawing
import me.jagajaga.suslik.core.DrawingLayout
import me.jagajaga.suslik.core.Lucide
import me.jagajaga.suslik.core.Svg
import java.util.IdentityHashMap
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.unsorted.Settings

/**
 * A drawing of a bot's answer (core/Drawing, a fenced `view` block) at one width, painted straight onto the message's own
 * canvas: no web page, no view of its own. Everything that costs time (the layout, the paths, where each run of letters
 * starts) is done once, before the first frame and off the main thread whenever the message is read there ([ahead]), and
 * kept by drawing, width and text size. What its colours, corners, icons and
 * letters are is [ViewLook]'s to say; the colours are kept until the theme changes.
 *
 * The one component for it: the chat, the picture of it ([bitmap]) and whatever shows a drawing next use this.
 */
// feature: chat.drawings
class DrawingBlock private constructor(@JvmField val drawing: Drawing, private val layout: DrawingLayout, private val density: Float) {
  @JvmField val width = Math.round(layout.width * density)
  @JvmField val height = Math.ceil((layout.height * density).toDouble()).toInt()

  /** What [DrawingLayout.ops] needs to be painted, in the same order; null for a panel or a run of text. */
  private val built: List<List<Piece>?> = layout.ops.map { op -> if (op is DrawingLayout.Picture && !own(op)) pieces(op) else null }

  private fun own(p: DrawingLayout.Picture) = p.icon != null && ViewLook.hasIcons(drawing.icons)
  private fun isRound(p: DrawingLayout.Panel) = p.radius >= Math.min(p.width, p.height) / 2f - .01f

  private class Piece(@JvmField val item: Svg.Item, @JvmField val matrix: Matrix?, @JvmField val clips: List<Path>) {
    @JvmField var path: Path? = null
    @JvmField var bounds: RectF? = null
    @JvmField var dash: DashPathEffect? = null
    @JvmField var runs: FloatArray? = null
    @JvmField var textScale = 1f
    /** The filled shape it lies in, and whether it touches none at all. */
    @JvmField var on = -1
    @JvmField var bare = false
  }

  private fun pieces(p: DrawingLayout.Picture): List<Piece> = p.svg.items.mapIndexed { i, item ->
    val clips = item.clips.map { clip ->
      val all = Path()
      for (s in clip.shapes) all.addPath(pathOf(s), matrixOf(s.m)?.also { it.postConcat(matrixOf(clip.m) ?: Matrix()) } ?: matrixOf(clip.m) ?: Matrix())
      all
    }
    Piece(item, matrixOf(item.m), clips).also { piece ->
      if (item is Svg.Shape) {
        val path = pathOf(item)
        piece.path = path
        if (item.fill?.gradient != null || item.stroke?.gradient != null) piece.bounds = RectF().also { path.computeBounds(it, true) }
        item.dash?.let { piece.dash = DashPathEffect(it, 0f) }
      } else if (item is Svg.Line) {
        val fit = p.fit[i]
        val starts = FloatArray(item.runs.size)
        var x = 0f
        item.runs.forEachIndexed { n, r ->
          x += r.dx * fit.scale
          starts[n] = x
          x += LETTERS.get()!!.width(r.text, r.font) * fit.scale
        }
        val from = item.x + fit.shift - when (item.anchor) { Svg.MIDDLE -> x / 2f; Svg.END -> x; else -> 0f }
        for (n in starts.indices) starts[n] += from
        piece.runs = starts
        piece.textScale = fit.scale
      }
    }
  }.also { if (p.icon == null) findGrounds(it) }

  /** What each part of a picture lies on: text has to be readable there, and a tint on nothing is a surface of its own. */
  private fun findGrounds(pieces: List<Piece>) {
    if (pieces.size > 400) return // each is held against all before it
    val taken = ArrayList<RectF>(); val whose = ArrayList<Int>()
    pieces.forEachIndexed { i, piece ->
      val item = piece.item
      val b = RectF()
      if (item is Svg.Shape) piece.path!!.computeBounds(b, true)
      else if (item is Svg.Line) piece.runs!!.let { b.set(it.first(), item.y - item.runs[0].font.size * .5f, it.last(), item.y) }
      piece.matrix?.mapRect(b)
      val x = b.centerX(); val y = b.centerY()
      for (k in taken.indices) if (taken[k].contains(x, y) && taken[k].width() >= b.width() && taken[k].height() >= b.height()) piece.on = whose[k]
      if (item !is Svg.Shape || item.fill == null) return@forEachIndexed
      piece.bare = taken.none { RectF.intersects(it, b) }
      taken.add(b); whose.add(i)
    }
  }

  // ---------------------------------------------------------------- colours

  /** Every colour of the drawing in one look ([ViewLook.key]), in the order of [DrawingLayout.ops]. */
  private class Painted(@JvmField val key: Int, count: Int) {
    @JvmField val fill = IntArray(count)
    @JvmField val stroke = IntArray(count)
    @JvmField val on = arrayOfNulls<ViewLook.Ground>(count)
    @JvmField val tiles = arrayOfNulls<Path>(count)
    @JvmField val fills = arrayOfNulls<Array<Ink?>>(count)
    @JvmField val strokes = arrayOfNulls<Array<Ink?>>(count)
    @JvmField val runs = arrayOfNulls<Array<IntArray?>>(count)
  }

  private class Ink(@JvmField val color: Int, @JvmField val shader: Shader?, @JvmField val alpha: Float)

  private fun word(c: Svg.Color, current: Svg.Color?, alpha: Float = 1f): ViewLook.Word = when {
    c.token != "current" -> ViewLook.Word(c.token, c.rgb, c.alpha * alpha)
    current == null || current.token == "current" -> ViewLook.Word("text", 0, c.alpha * alpha)
    else -> word(current, null, c.alpha * alpha)
  }

  private fun painted(under: ViewLook.Ground, textColor: Int, key: Int): Painted {
    val out = Painted(key, layout.ops.size)
    val grounds = IdentityHashMap<DrawingLayout.Panel, ViewLook.Ground>()
    layout.ops.forEachIndexed { i, op ->
      val on = op.on?.let { grounds[it] } ?: under
      when (op) {
        is DrawingLayout.Panel -> {
          op.fill?.let {
            val w = word(it, null)
            val painted = ViewLook.fill(w, if (op.tile) ViewLook.Ground(on.color, on.hue, on.bare, true) else on, textColor)
            grounds[op] = ViewLook.lying(w, painted, on, op.tile)
            out.fill[i] = ViewLook.fade(painted, op.alpha)
          }
          if (op.tile && !isRound(op)) out.tiles[i] = Path().also { ViewLook.tile(it, op.icon, op.width) }
          op.stroke?.let { out.stroke[i] = ViewLook.fade(ViewLook.stroke(word(it, null), textColor), op.alpha) }
        }
        is DrawingLayout.Text -> out.fill[i] = ViewLook.fade(ViewLook.ink(word(op.color, null), on, textColor, true), op.alpha)
        is DrawingLayout.Picture -> {
          out.on[i] = on
          if (op.icon != null) out.fill[i] = ViewLook.fade(ViewLook.ink(word(op.current, null), on, textColor, false), op.alpha)
          else paintedPicture(out, i, op, on, textColor)
        }
      }
    }
    return out
  }

  private fun paintedPicture(out: Painted, i: Int, op: DrawingLayout.Picture, under: ViewLook.Ground, textColor: Int) {
    val pieces = built[i]!!
    val grounds = arrayOfNulls<ViewLook.Ground>(pieces.size)
    val fills = arrayOfNulls<Ink>(pieces.size); val strokes = arrayOfNulls<Ink>(pieces.size); val runs = arrayOfNulls<IntArray>(pieces.size)
    pieces.forEachIndexed { n, piece ->
      val on = if (piece.on >= 0) grounds[piece.on] ?: under else under
      val item = piece.item
      if (item is Svg.Shape) {
        item.fill?.let {
          fills[n] = ink(it, piece, op, item.fillAlpha, textColor, if (piece.bare) on else null)
          val w = word(it.gradient?.stops?.firstOrNull()?.color ?: it.color, op.current, item.fillAlpha)
          grounds[n] = ViewLook.lying(w, if (piece.bare) ViewLook.fill(w, on, textColor) else ViewLook.stroke(w, textColor), on, false)
        }
        item.stroke?.let { strokes[n] = ink(it, piece, op, item.strokeAlpha, textColor, null) }
      } else if (item is Svg.Line) {
        runs[n] = IntArray(item.runs.size) { r ->
          val run = item.runs[r]
          val fill = run.fill
          if (fill == null) 0
          else ViewLook.fade(ViewLook.ink(word(fill.gradient?.stops?.lastOrNull()?.color ?: fill.color, op.current), on, textColor, true), op.alpha * run.alpha)
        }
      }
    }
    out.fills[i] = fills; out.strokes[i] = strokes; out.runs[i] = runs
  }

  /** [on]: what a fill lies on; null for a line, and for a shape over another: there a tint is glass, not a surface. */
  private fun ink(ink: Svg.Ink, piece: Piece, op: DrawingLayout.Picture, alpha: Float, textColor: Int, on: ViewLook.Ground?): Ink {
    fun of(c: Svg.Color, strength: Float): Int {
      val w = word(c, op.current, strength)
      return if (on != null) ViewLook.fill(w, on, textColor) else ViewLook.stroke(w, textColor)
    }
    val g = ink.gradient ?: return Ink(ViewLook.fade(of(ink.color, alpha), op.alpha), null, 1f)
    if (g.stops.size < 2) return Ink(ViewLook.fade(of(g.stops.firstOrNull()?.color ?: ink.color, alpha), op.alpha), null, 1f)
    val shade = IntArray(g.stops.size) { ViewLook.stroke(word(g.stops[it].color, op.current), textColor) }
    val at = FloatArray(g.stops.size) { g.stops[it].offset }
    val flat = if (g.radial) g.radius <= 0f else g.x1 == g.x2 && g.y1 == g.y2
    if (flat) return Ink(ViewLook.fade(shade.last(), alpha * op.alpha), null, 1f)
    val shader = if (g.radial) RadialGradient(g.x1, g.y1, g.radius, shade, at, Shader.TileMode.CLAMP)
      else LinearGradient(g.x1, g.y1, g.x2, g.y2, shade, at, Shader.TileMode.CLAMP)
    val b = piece.bounds
    if (!g.userSpace && b != null) {
      shader.setLocalMatrix(Matrix().apply {
        setScale(Math.max(b.width(), .01f), Math.max(b.height(), .01f))
        postTranslate(b.left, b.top)
      })
    }
    return Ink(0, shader, alpha * op.alpha)
  }

  private var painted: Painted? = null

  // ---------------------------------------------------------------- painting

  private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

  /** [textColor]: what the letters around it have. */
  fun draw(c: Canvas, x: Float, y: Float, textColor: Int, alpha: Float) = draw(c, x, y, textColor, alpha, null)

  /** [page]: what it lies on when that is not the chat. */
  private fun draw(c: Canvas, x: Float, y: Float, textColor: Int, alpha: Float, page: ViewLook.Ground?) {
    if (alpha <= 0f || layout.ops.isEmpty()) return
    val key = ViewLook.key(textColor)
    val colors = painted?.takeIf { it.key == key } ?: painted(page ?: ViewLook.chat(), textColor, key).also { painted = it }
    val saved = if (alpha < 1f) c.saveLayerAlpha(x, y, x + width, y + height, (alpha * 255f).toInt()) else c.save()
    if (layout.height >= Drawing.MAX_HEIGHT) c.clipRect(x, y, x + width, y + height)
    c.translate(x, y)
    c.scale(density, density)
    val letters = LETTERS.get()!!
    for (i in layout.ops.indices) {
      when (val op = layout.ops[i]) {
        is DrawingLayout.Panel -> panel(c, op, colors.fill[i], colors.stroke[i], colors.tiles[i])
        is DrawingLayout.Text -> {
          val t = letters.paint(op.font, op.font.size)
          if (op.code) {
            fillWith(ViewLook.fade(ViewLook.code(), op.alpha))
            val above = letters.ascent(op.font) * .92f
            c.drawRoundRect(op.x - 2f, op.y - above, op.x + op.width + 2f, op.y + letters.descent(op.font), 4f, 4f, paint)
          }
          t.color = colors.fill[i]
          c.drawText(op.text, op.x, op.y, t)
        }
        is DrawingLayout.Picture ->
          if (built[i] == null) ViewLook.drawIcon(c, op.icon, op.x + op.width / 2f, op.y + op.height / 2f, op.width, colors.fill[i], colors.on[i]!!)
          else picture(c, op, i, colors, letters)
      }
    }
    c.restoreToCount(saved)
  }

  private fun fillWith(color: Int) {
    paint.style = Paint.Style.FILL
    paint.shader = null
    paint.pathEffect = null
    paint.color = color
  }

  private fun panel(c: Canvas, p: DrawingLayout.Panel, fill: Int, stroke: Int, tile: Path?) {
    // On whole pixels: a hairline between two of them would be a grey blur.
    val l = snap(p.x); val t = snap(p.y); val r = snap(p.x + p.width); val b = snap(p.y + p.height)
    if (tile != null) {
      fillWith(fill)
      val saved = c.save()
      c.translate(l, t)
      c.drawPath(tile, paint)
      c.restoreToCount(saved)
      return
    }
    val radius = Math.min(if (p.card) ViewLook.corner(p.inset) else p.radius, Math.min(r - l, b - t) / 2f)
    if (p.fill != null) {
      fillWith(fill)
      c.drawRoundRect(l, t, r, b, radius, radius, paint)
    }
    if (p.stroke != null) {
      val w = Math.max(1f, Math.round(p.strokeWidth * density).toFloat()) / density
      val h = w / 2f
      fillWith(stroke)
      paint.style = Paint.Style.STROKE
      paint.strokeWidth = w
      c.drawRoundRect(l + h, t + h, r - h, b - h, Math.max(0f, radius - h), Math.max(0f, radius - h), paint)
    }
  }

  private fun snap(v: Float) = Math.round(v * density) / density

  private fun picture(c: Canvas, p: DrawingLayout.Picture, i: Int, colors: Painted, letters: Letters) {
    val saved = c.save()
    c.translate(p.x, p.y)
    c.clipRect(0f, 0f, p.width, p.height)
    c.scale(p.scale, p.scale)
    c.translate(-p.svg.x, -p.svg.y)
    val icon = p.icon != null
    val iconStroke = if (icon) ViewLook.iconStroke(p.width, p.bold) / p.scale else 0f
    built[i]!!.forEachIndexed { n, piece ->
      val own = c.save()
      for (clip in piece.clips) c.clipPath(clip)
      piece.matrix?.let { c.concat(it) }
      val item = piece.item
      if (item is Svg.Shape) {
        if (item.fill != null) {
          if (icon) fillWith(colors.fill[i]) else ink(colors.fills[i]!![n]!!)
          c.drawPath(piece.path!!, paint)
        }
        if (item.stroke != null) {
          if (icon) fillWith(colors.fill[i]) else ink(colors.strokes[i]!![n]!!)
          paint.style = Paint.Style.STROKE
          paint.strokeWidth = if (icon) iconStroke else item.strokeWidth
          paint.strokeCap = when (item.cap) { Svg.ROUND -> Paint.Cap.ROUND; Svg.SQUARE -> Paint.Cap.SQUARE; else -> Paint.Cap.BUTT }
          paint.strokeJoin = when (item.join) { Svg.ROUND -> Paint.Join.ROUND; Svg.BEVEL -> Paint.Join.BEVEL; else -> Paint.Join.MITER }
          paint.pathEffect = piece.dash
          c.drawPath(piece.path!!, paint)
        }
      } else if (item is Svg.Line) {
        item.runs.forEachIndexed { k, r ->
          if (r.fill == null) return@forEachIndexed
          val t = letters.paint(r.font, r.font.size * piece.textScale)
          t.color = colors.runs[i]!![n]!![k]
          c.drawText(r.text, piece.runs!![k], item.y + r.dy, t)
        }
      }
      c.restoreToCount(own)
    }
    paint.shader = null
    paint.pathEffect = null
    c.restoreToCount(saved)
  }

  private fun ink(ink: Ink) {
    fillWith(ink.color)
    if (ink.shader == null) return
    ViewLook.opacity(paint, ink.alpha)
    paint.shader = ink.shader
  }

  /** The link at a point within the block, in pixels, or null. */
  fun linkAt(x: Float, y: Float): String? = layout.linkAt(x / density, y / density, 6f)

  /** The drawing as a picture, on the background of the theme, sharp enough to be looked at closely. On any thread. */
  fun bitmap(textColor: Int): Bitmap {
    val margin = Screen.dp(16f)
    val w = width + 2 * margin; val h = height + 2 * margin
    val scale = Math.min(2160f / w, Math.sqrt(12e6 / (w.toDouble() * h)).toFloat()).coerceIn(.25f, 4f)
    val out = Bitmap.createBitmap(Math.max(1, (w * scale).toInt()), Math.max(1, (h * scale).toInt()), Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    val page = ViewLook.page()
    c.drawColor(page.color)
    c.scale(scale, scale)
    DrawingBlock(drawing, layout, density).draw(c, margin.toFloat(), margin.toFloat(), textColor, 1f, page) // this one may be on screen meanwhile
    return out
  }

  /** The app's letters in units. Each thread has its own: a paint is not to be shared between the two that lay out. */
  private class Letters : DrawingLayout.Measure {
    private val paints = arrayOfNulls<TextPaint>(8)
    private val metrics = Paint.FontMetrics()

    fun paint(font: DrawingLayout.Font, size: Float): TextPaint {
      val kind = (if (font.mono) 3 else if (font.weight >= 600) 2 else if (font.weight >= 500) 1 else 0) * 2 + if (font.italic) 1 else 0
      val p = paints[kind] ?: TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).also {
        ViewLook.face(it, font.weight, font.italic, font.mono)
        paints[kind] = it
      }
      p.textSize = size
      return p
    }

    private var advances = FloatArray(64)

    /** Not measureText: it rounds up, and in units, not pixels, that is a visible gap after every few words. */
    override fun width(text: String, font: DrawingLayout.Font): Float {
      if (advances.size < text.length) advances = FloatArray(text.length * 2)
      val n = paint(font, font.size).getTextWidths(text, advances)
      var sum = 0f
      for (i in 0 until n) sum += advances[i]
      return sum
    }

    override fun ascent(font: DrawingLayout.Font): Float { paint(font, font.size).getFontMetrics(metrics); return -metrics.ascent }
    override fun descent(font: DrawingLayout.Font): Float { paint(font, font.size).getFontMetrics(metrics); return metrics.descent }
  }

  companion object {
    private val LETTERS = object : ThreadLocal<Letters>() {
      override fun initialValue() = Letters()
    }

    private class Key(val drawing: Drawing, val width: Int, val textSize: Int) {
      override fun equals(other: Any?) = other is Key && other.drawing === drawing && other.width == width && other.textSize == textSize
      override fun hashCode() = (System.identityHashCode(drawing) * 31 + width) * 31 + textSize
    }

    private val laidOut = LruCache<Key, DrawingBlock>(48)

    // The chat's text width and size as last seen: what the next message will most likely be laid out for.
    @Volatile private var lastWidth = 0
    @Volatile private var lastTextSize = 0
    @Volatile private var warmed = false

    /** [drawing] in the chat's text, [width] and [textSize] in pixels. */
    @JvmStatic fun of(drawing: Drawing, width: Int, textSize: Int): DrawingBlock {
      val key = Key(drawing, width, textSize)
      laidOut[key]?.let { return it }
      val started = System.nanoTime()
      val density = Screen.density()
      val layout = DrawingLayout(drawing, width / density, textSize / (density * Settings.CHAT_FONT_SIZE_DEFAULT), LETTERS.get()!!)
      val block = DrawingBlock(drawing, layout, density)
      laidOut.put(key, block)
      if (me.jagajaga.suslik.settings.SusDemo.isActive) { // demo only: the CI's check that the main thread does none of it
        android.util.Log.i("Suslik", "drawing laid out in " + (System.nanoTime() - started) / 1000 + " us on " + Thread.currentThread().name + ": " + drawing.title)
      }
      return block
    }

    /** The chat says how wide its text is and how large its letters: drawings are then laid out as their message is read. */
    @JvmStatic fun chatIs(width: Int, textSize: Int) {
      if (width <= 0 || textSize <= 0) return
      lastWidth = width
      lastTextSize = textSize
      if (warmed) return
      warmed = true
      Drawing.setAhead { d -> of(d, lastWidth, lastTextSize) }
      Thread({ Lucide.warm() }, "SusIcons").start()
    }

    private fun matrixOf(m: FloatArray): Matrix? =
      if (m[0] == 1f && m[1] == 0f && m[2] == 0f && m[3] == 1f && m[4] == 0f && m[5] == 0f) null
      else Matrix().apply { setValues(floatArrayOf(m[0], m[2], m[4], m[1], m[3], m[5], 0f, 0f, 1f)) }

    private fun pathOf(s: Svg.Shape): Path {
      val p = Path()
      val v = s.points
      var i = 0
      for (o in s.ops) when (o) {
        Svg.MOVE -> { p.moveTo(v[i], v[i + 1]); i += 2 }
        Svg.LINE -> { p.lineTo(v[i], v[i + 1]); i += 2 }
        Svg.CUBIC -> { p.cubicTo(v[i], v[i + 1], v[i + 2], v[i + 3], v[i + 4], v[i + 5]); i += 6 }
        else -> p.close()
      }
      return p
    }
  }
}

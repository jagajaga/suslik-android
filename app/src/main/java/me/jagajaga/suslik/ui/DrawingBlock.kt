/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.util.LruCache
import me.jagajaga.suslik.core.Drawing
import me.jagajaga.suslik.core.DrawingLayout
import me.jagajaga.suslik.core.DrawingPalette
import me.jagajaga.suslik.core.Lucide
import me.jagajaga.suslik.core.Svg
import me.jagajaga.suslik.ui.glass.DeepGlass
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.unsorted.Settings

/**
 * A drawing of a bot's answer (core/Drawing, a fenced `view` block) at one width, painted straight onto the message's own
 * canvas: no web page, no view of its own. Everything that costs time (the layout, the paths, where each run of letters
 * starts) is done once, before the first frame and off the main thread whenever the message is read there ([ahead]), and
 * kept by drawing, width and text size. The colours are looked up as it is painted, so a change of theme costs nothing.
 *
 * The one component for it: the chat, the picture of it ([bitmap]) and whatever shows a drawing next use this.
 */
// feature: chat.markdown
class DrawingBlock private constructor(@JvmField val drawing: Drawing, private val layout: DrawingLayout, private val density: Float) {
  @JvmField val width = Math.round(layout.width * density)
  @JvmField val height = Math.ceil((layout.height * density).toDouble()).toInt()

  /** What [DrawingLayout.ops] needs to be painted, in the same order; null for a panel or a run of text. */
  private val built: List<List<Piece>?> = layout.ops.map { op -> if (op is DrawingLayout.Picture) pieces(op) else null }

  private class Piece(@JvmField val item: Svg.Item, @JvmField val matrix: Matrix?, @JvmField val clips: List<Path>) {
    @JvmField var path: Path? = null
    @JvmField var bounds: RectF? = null
    @JvmField var dash: DashPathEffect? = null
    @JvmField var runs: FloatArray? = null
    @JvmField var textScale = 1f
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
  }.also { if (p.bare) findBare(it) }

  /** The shapes of a picture with no box around it that lie on no other: see [Colors.onGround]. */
  private fun findBare(pieces: List<Piece>) {
    if (pieces.size > 400) return // each is held against all before it
    val taken = ArrayList<RectF>()
    for (piece in pieces) {
      val shape = piece.item as? Svg.Shape ?: continue
      if (shape.fill == null) continue
      val b = RectF()
      piece.path!!.computeBounds(b, true)
      piece.matrix?.mapRect(b)
      piece.bare = taken.none { RectF.intersects(it, b) }
      taken.add(b)
    }
  }

  private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
  private val rect = RectF()

  /** [textColor]: what the letters around it have. */
  fun draw(c: Canvas, x: Float, y: Float, textColor: Int, alpha: Float) {
    if (alpha <= 0f || layout.ops.isEmpty()) return
    val saved = if (alpha < 1f) c.saveLayerAlpha(x, y, x + width, y + height, (alpha * 255f).toInt()) else c.save()
    if (layout.height >= Drawing.MAX_HEIGHT) c.clipRect(x, y, x + width, y + height)
    c.translate(x, y)
    c.scale(density, density)
    val colors = Colors(textColor)
    val letters = LETTERS.get()!!
    for (i in layout.ops.indices) {
      when (val op = layout.ops[i]) {
        is DrawingLayout.Panel -> panel(c, op, colors)
        is DrawingLayout.Text -> {
          val t = letters.paint(op.font, op.font.size)
          if (op.code) {
            paint.style = Paint.Style.FILL
            paint.color = fade(Theme.getColor(ColorId.iv_textCodeBackground), op.alpha)
            val above = letters.ascent(op.font) * .92f
            c.drawRoundRect(op.x - 2f, op.y - above, op.x + op.width + 2f, op.y + letters.descent(op.font), 4f, 4f, paint)
          }
          t.color = colors.of(op.color, null, op.alpha)
          c.drawText(op.text, op.x, op.y, t)
        }
        is DrawingLayout.Picture -> picture(c, op, built[i]!!, colors, letters)
      }
    }
    c.restoreToCount(saved)
  }

  private fun panel(c: Canvas, p: DrawingLayout.Panel, colors: Colors) {
    // On whole pixels: a hairline between two of them would be a grey blur.
    val l = snap(p.x); val t = snap(p.y); val r = snap(p.x + p.width); val b = snap(p.y + p.height)
    val radius = Math.min(p.radius, Math.min(r - l, b - t) / 2f)
    paint.shader = null
    paint.pathEffect = null
    p.fill?.let {
      paint.style = Paint.Style.FILL
      paint.color = if (p.bare) colors.onGround(it, null, 1f, p.alpha) else colors.of(it, null, p.alpha)
      c.drawRoundRect(l, t, r, b, radius, radius, paint)
    }
    p.stroke?.let {
      val w = Math.max(1f, Math.round(p.strokeWidth * density).toFloat()) / density
      val h = w / 2f
      paint.style = Paint.Style.STROKE
      paint.strokeWidth = w
      paint.color = colors.of(it, null, p.alpha)
      c.drawRoundRect(l + h, t + h, r - h, b - h, Math.max(0f, radius - h), Math.max(0f, radius - h), paint)
    }
  }

  private fun snap(v: Float) = Math.round(v * density) / density

  private fun picture(c: Canvas, p: DrawingLayout.Picture, pieces: List<Piece>, colors: Colors, letters: Letters) {
    val saved = c.save()
    c.translate(p.x, p.y)
    c.clipRect(0f, 0f, p.width, p.height)
    c.scale(p.scale, p.scale)
    c.translate(-p.svg.x, -p.svg.y)
    for (piece in pieces) {
      val own = c.save()
      for (clip in piece.clips) c.clipPath(clip)
      piece.matrix?.let { c.concat(it) }
      val item = piece.item
      if (item is Svg.Shape) {
        item.fill?.let {
          paint.style = Paint.Style.FILL
          paint.pathEffect = null
          if (piece.bare && it.gradient == null) {
            paint.shader = null
            paint.color = colors.onGround(it.color, p.current, item.fillAlpha, p.alpha)
          } else {
            ink(it, piece, p.current, p.alpha * item.fillAlpha, colors)
          }
          c.drawPath(piece.path!!, paint)
        }
        item.stroke?.let {
          paint.style = Paint.Style.STROKE
          paint.strokeWidth = item.strokeWidth
          paint.strokeCap = when (item.cap) { Svg.ROUND -> Paint.Cap.ROUND; Svg.SQUARE -> Paint.Cap.SQUARE; else -> Paint.Cap.BUTT }
          paint.strokeJoin = when (item.join) { Svg.ROUND -> Paint.Join.ROUND; Svg.BEVEL -> Paint.Join.BEVEL; else -> Paint.Join.MITER }
          paint.pathEffect = piece.dash
          ink(it, piece, p.current, p.alpha * item.strokeAlpha, colors)
          c.drawPath(piece.path!!, paint)
        }
        paint.shader = null
        paint.pathEffect = null
      } else if (item is Svg.Line) {
        item.runs.forEachIndexed { n, r ->
          val fill = r.fill ?: return@forEachIndexed
          val t = letters.paint(r.font, r.font.size * piece.textScale)
          t.color = colors.of(fill.gradient?.stops?.lastOrNull()?.color ?: fill.color, p.current, p.alpha * r.alpha)
          c.drawText(r.text, piece.runs!![n], item.y + r.dy, t)
        }
      }
      c.restoreToCount(own)
    }
    c.restoreToCount(saved)
  }

  private fun ink(ink: Svg.Ink, piece: Piece, current: Svg.Color?, alpha: Float, colors: Colors) {
    val g = ink.gradient
    if (g == null || g.stops.size < 2) {
      paint.shader = null
      paint.color = colors.of(g?.stops?.firstOrNull()?.color ?: ink.color, current, alpha)
      return
    }
    val shade = IntArray(g.stops.size) { colors.of(g.stops[it].color, current, 1f) }
    val at = FloatArray(g.stops.size) { g.stops[it].offset }
    val flat = if (g.radial) g.radius <= 0f else g.x1 == g.x2 && g.y1 == g.y2
    if (flat) {
      paint.shader = null
      paint.color = fade(shade.last(), alpha)
      return
    }
    val shader = if (g.radial) RadialGradient(g.x1, g.y1, g.radius, shade, at, Shader.TileMode.CLAMP)
      else LinearGradient(g.x1, g.y1, g.x2, g.y2, shade, at, Shader.TileMode.CLAMP)
    val b = piece.bounds
    if (!g.userSpace && b != null) {
      shader.setLocalMatrix(Matrix().apply {
        setScale(Math.max(b.width(), .01f), Math.max(b.height(), .01f))
        postTranslate(b.left, b.top)
      })
    }
    paint.color = Color.argb((Math.min(1f, Math.max(0f, alpha)) * 255f).toInt(), 0, 0, 0)
    paint.shader = shader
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
    c.drawColor(ground(Theme.isDark()))
    c.scale(scale, scale)
    DrawingBlock(drawing, layout, density).draw(c, margin.toFloat(), margin.toFloat(), textColor, 1f) // this one may be on screen meanwhile
    return out
  }

  /** What a colour of the drawing is in the theme of the moment. */
  private class Colors(private val text: Int) {
    private val dark = Theme.isDark()
    private val family = DeepGlass.family()

    fun of(color: Svg.Color, current: Svg.Color?, alpha: Float): Int {
      val token = color.token ?: return fade(color.rgb or (0xFF shl 24), color.alpha * alpha)
      if (token == "current") return if (current == null || current.token == "current") fade(text, color.alpha * alpha) else of(current, null, color.alpha * alpha)
      return fade(named(token), color.alpha * alpha)
    }

    /**
     * A light tint of a colour ("red/15") lying on the wallpaper itself. Over a coloured wallpaper it would be another
     * colour, red over green a brown; so the theme's plain ground goes under it, and a little of the wallpaper still shows.
     * In the dark that alone would be a hole in the glass: there more of the wallpaper shows and the tint is stronger.
     */
    fun onGround(color: Svg.Color, current: Svg.Color?, strength: Float, alpha: Float): Int {
      val tint = of(color, current, strength)
      val asked = Color.alpha(tint) / 255f
      if (asked <= 0f || asked > .5f || color.token in PLAIN) return fade(tint, alpha)
      val own = if (dark) Math.min(asked * 1.6f, asked + .12f) else asked
      val under = (if (dark) .6f else .88f) * (1f - own)
      val all = own + under
      val ground = ground(dark)
      fun mix(a: Int, b: Int) = Math.round((a * own + b * under) / all)
      return fade(Color.argb(Math.round(all * 255f), mix(Color.red(tint), Color.red(ground)), mix(Color.green(tint), Color.green(ground)), mix(Color.blue(tint), Color.blue(ground))), alpha)
    }

    private fun named(token: String): Int = when (token) {
      "muted" -> Theme.getColor(ColorId.textLight)
      "border" -> if (family != null) fade(text, if (dark) .22f else .16f) else Theme.getColor(ColorId.separator)
      "surface" -> if (family != null) family.pill else Theme.getColor(ColorId.iv_textCodeBackground)
      "card" -> if (family != null) family.card else Theme.getColor(ColorId.iv_preBlockBackground)
      "bg" -> if (family != null) family.opaqueBar else Theme.getColor(ColorId.chatBackground)
      "accent" -> if (family != null) family.accent else Theme.getColor(ColorId.iconActive)
      else -> DrawingPalette.hue(token, dark).let { if (it == -1) text else it or (0xFF shl 24) }
    }
  }

  /** The app's letters in units. Each thread has its own: a paint is not to be shared between the two that lay out. */
  private class Letters : DrawingLayout.Measure {
    private val paints = arrayOfNulls<TextPaint>(8)
    private val metrics = Paint.FontMetrics()

    fun paint(font: DrawingLayout.Font, size: Float): TextPaint {
      val kind = (if (font.mono) 3 else if (font.weight >= 600) 2 else if (font.weight >= 500) 1 else 0) * 2 + if (font.italic) 1 else 0
      val p = paints[kind] ?: TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).also {
        it.typeface = face(kind)
        if (font.italic && kind != 1) it.textSkewX = Fonts.TEXT_SKEW_ITALIC
        paints[kind] = it
      }
      p.textSize = size
      return p
    }

    private fun face(kind: Int): Typeface = when (kind) {
      1 -> Fonts.getRobotoItalic()
      2, 3 -> Fonts.getRobotoMedium()
      4, 5 -> Fonts.getRobotoBold()
      6, 7 -> Fonts.getRobotoMono()
      else -> Fonts.getRobotoRegular()
    } ?: Typeface.DEFAULT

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

    private val PLAIN = setOf("text", "current", "muted", "border", "surface", "card", "bg")

    private fun ground(dark: Boolean): Int = if (dark) 0xFF0E1116.toInt() else Color.WHITE

    @JvmStatic fun hairline(textColor: Int): Int = fade(textColor, if (Theme.isDark()) .20f else .15f)

    private fun fade(color: Int, alpha: Float): Int =
      if (alpha >= 1f) color else (Math.round(Color.alpha(color) * Math.max(0f, alpha)) shl 24) or (color and 0xFFFFFF)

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

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.view.View
import androidx.recyclerview.widget.RecyclerView

/**
 * The frosted top bar (design/mockups/liquid): what scrolls under the header, blurred on the GPU. One per window and
 * the only live blur in the app: a RenderNode records the content under the bar (its views' own display lists, so
 * recording is cheap) with a RenderEffect blur, and the header draws it; the header's glass pills and buttons draw the
 * same node clipped to their shapes. Re-recorded whenever the header draws; lists that scroll under the bar
 * ([follow]) redraw the header as they move.
 */
class GlassLiveBlur(private val header: View, private val source: View) {
  private val node = RenderNode("SusGlassBar")
  private var radius = -1f
  private var recordedHeight = 0
  private val hl = IntArray(2)
  private val sl = IntArray(2)
  private val vl = IntArray(2)
  private val path = Path()

  /** Records the content under the top [height] px of the header, blurred. Call from the header's draw. */
  fun record(c: Canvas, height: Int): Boolean {
    val ok = recordBlur(c, height)
    if (!ok) noBar()
    return ok
  }

  init {
    // The pages leave the wallpaper out under the bar only while the bar is really on screen: a header hidden, faded
    // or moved without drawing again gives every page all of its wallpaper back before the frame is drawn.
    header.viewTreeObserver.addOnPreDrawListener {
      if (stripped && (!header.isShown || header.alpha < 1f || header.translationY != 0f)) noBar()
      true
    }
  }

  private fun recordBlur(c: Canvas, height: Int): Boolean {
    if (!LIVE || !c.isHardwareAccelerated || !Glass.liveBarOn()) return false
    val w = header.width
    if (w <= 0 || height <= 0) return false
    val r = Glass.dp(BLUR_DP)
    if (r != radius) {
      radius = r
      // Plain blur only: the wallpaper is not in what it blurs (see strip), so its undithered output has no gradient to
      // fall through in steps. 0.29.1.47480 showed a grid of solid blue dots over a chat on a real phone (SDK 37,
      // 1440 px) while it had a runtime shader after the blur (saturate + dither); not reproducible on the CI emulator's
      // software GPU, so no runtime shader is used at all until it is understood.
      node.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
    }
    node.setPosition(0, 0, w, height)
    recordedHeight = height
    header.getLocationInWindow(hl)
    source.getLocationInWindow(sl)
    val rc = node.beginRecording(w, height)
    try {
      rc.translate((sl[0] - hl[0]).toFloat(), (sl[1] - hl[1]).toFloat())
      source.draw(rc)
    } finally {
      node.endRecording()
    }
    return true
  }

  /** The blurred content, at the header's own coordinates. */
  fun draw(c: Canvas) {
    if (recordedHeight > 0 && c.isHardwareAccelerated) c.drawRenderNode(node)
  }

  /** The blurred content inside [rect] (in [view]'s coordinates) of a view on the header: a pill or a button. */
  fun drawInside(c: Canvas, view: View, rect: RectF, r: Float) {
    if (recordedHeight <= 0 || !c.isHardwareAccelerated) return
    header.getLocationInWindow(hl)
    view.getLocationInWindow(vl)
    path.reset()
    path.addRoundRect(rect, r, r, Path.Direction.CW)
    val s = c.save()
    c.clipPath(path)
    c.translate((hl[0] - vl[0]).toFloat(), (hl[1] - vl[1]).toFloat())
    if (stripped) GlassWallpaper.drawWindow(c, header, source, header.width, recordedHeight)
    c.drawRenderNode(node)
    c.restoreToCount(s)
  }

  companion object {

    /** How opaque the bar's colour is over the blurred content (mockups: `--glass` .55 – `--glass2` .74). */
    const val BAR_ALPHA = .68f
    const val BLUR_DP = 26f


    /** Build switch for the frosted bar (0.29.1.46563 hung on start with it: see ChatsController). */
    const val LIVE = true

    /**
     * Lets [list] scroll under the frosted bar: [navChild] (a screen's view, a direct child of the navigation's content
     * wrapper, which keeps the header's height as top padding) starts at the top of the screen and [list] gets the
     * header's height as top padding instead, not clipped. Returns false (nothing changed) when glass is off or
     * [navChild] is not a screen of the navigation (a page inside a pager).
     */
    @JvmStatic fun scrollUnder(navChild: View, list: RecyclerView): Boolean {
      val base = list.paddingTop
      return underHeader(navChild) { pad ->
        list.clipToPadding = false
        if (list.paddingTop != base + pad) list.setPadding(list.paddingLeft, base + pad, list.paddingRight, list.paddingBottom)
      }
    }

    /**
     * [navChild] (a screen's view in the navigation) starts at the top of the screen, under the header; [onPad] gets the
     * header's height (and again when it changes) to keep the screen's own content clear of it where it must be.
     */
    @JvmStatic fun underHeader(navChild: View, onPad: java.util.function.IntConsumer): Boolean {
      if (!LIVE || !Glass.liveBarOn()) return false
      var lastPad = -1
      val sync = Runnable {
        val parent = navChild.parent as? org.thunderdog.challegram.navigation.NavigationLayout ?: return@Runnable
        parent.clipToPadding = false
        val pad = parent.paddingTop
        val lp = navChild.layoutParams as? android.view.ViewGroup.MarginLayoutParams ?: return@Runnable
        if (lp.topMargin != -pad) {
          lp.topMargin = -pad
          navChild.layoutParams = lp
        }
        if (pad != lastPad) {
          lastPad = pad
          onPad.accept(pad)
        }
      }
      var listening = false
      navChild.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
          sync.run()
          if (!listening) {
            listening = true
            (navChild.parent as? View)?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> navChild.post(sync) }
          }
        }
        override fun onViewDetachedFromWindow(v: View) {}
      })
      (navChild.parent as? View)?.let { sync.run() }
      return true
    }
  }

  /** A list that scrolls under the bar: the bar redraws as it moves. */
  fun follow(list: RecyclerView) {
    list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
      override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
        if (Glass.on()) header.invalidate()
      }
    })
  }

  /**
   * The frosted bar itself: the blurred content, the bar's colour over it ([alpha] of it: 0 = no bar, the header's pills
   * float on the content), dithered, and a faint line at the bottom. In the header's coordinates, [height] px tall.
   */
  fun drawBar(c: Canvas, width: Int, height: Int, color: Int, alpha: Float) {
    if (alpha <= 0f) {
      drawTopFrost(c, width, height, color)
      return
    }
    strip(GlassWallpaper.drawWindow(c, header, source, width, height), height)
    draw(c)
    drawTint(c, width, height, androidx.core.graphics.ColorUtils.setAlphaComponent(Glass.barTint(color), (android.graphics.Color.alpha(color) * alpha * Glass.barAlpha(color)).toInt()))
    val line = Math.max(1f, Glass.dp(.5f))
    val deep = DeepGlass.family()
    barPaint.color = deep?.let { Glass.palette(Glass.STYLE_BAR).rim and 0xFFFFFF or (0x38 shl 24) } ?: Glass.palette(Glass.STYLE_BAR).rim2
    c.drawRect(0f, height - line, width.toFloat(), height.toFloat(), barPaint)
    if (deep != null) drawLift(c, width, height, deep, alpha)
  }

  private val barPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

  /**
   * The bar's tint, dithered. Under the bar the soft wallpaper (or its blur, which is 8-bit and undithered) is squeezed to
   * a third of its range, below its own dither, so a flat tint leaves the gradient falling through its few levels in flat
   * steps that show as bands. The tint is a 64 px tile of [color] with each channel moved by -k, 0 or +k (triangular, its
   * own phase per channel; k so that the move is one level after blending at the tint's alpha), so the blend is dithered before it is rounded to 8 bits: one level of noise, no steps.
   */
  private fun drawTint(c: Canvas, width: Int, height: Int, color: Int) {
    if (tintColor != color || tintPaint.shader == null) {
      tintColor = color
      val n = 64
      val rnd = java.util.Random(0x5A5L)
      val a = android.graphics.Color.alpha(color)
      // One level after the blend: a faint tint (a dark bar is mostly its blurred content) moves its colour further.
      val k = if (a <= 0) 0 else Math.round(255f / a).coerceIn(1, 8)
      fun tri() = (rnd.nextInt(2) + rnd.nextInt(2) - 1) * k
      fun ch(v: Int) = (v + tri()).coerceIn(0, 255)
      val r = android.graphics.Color.red(color)
      val g = android.graphics.Color.green(color); val b = android.graphics.Color.blue(color)
      val px = IntArray(n * n) { android.graphics.Color.argb(a, ch(r), ch(g), ch(b)) }
      tintPaint.shader = android.graphics.BitmapShader(android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888),
        Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
    c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), tintPaint)
  }
  private val tintPaint = android.graphics.Paint()
  private var tintColor = 0
  private val liftPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
  private val liftRect = RectF()

  /** The bar's real lift over what scrolls under it (`0 10px 26px --barsh`): a dithered shadow below the bar only. */
  private fun drawLift(c: Canvas, width: Int, height: Int, f: DeepGlass.Family, alpha: Float) {
    val m = Glass.dp(60f)
    liftRect.set(-m, -m, width + m, height.toFloat())
    GlassShadow.drawNine(c, liftRect, 0f, Glass.dp(26f), Glass.dp(10f), androidx.core.graphics.ColorUtils.setAlphaComponent(f.barShadow, (android.graphics.Color.alpha(f.barShadow) * alpha).toInt()), liftPaint)
  }
  private val fadePaint = android.graphics.Paint(android.graphics.Paint.DITHER_FLAG).also {
    it.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
  }
  private var fadeHeight = -1

  /**
   * Where the header has no bar (a chat: its pills float over the messages), the mockups' `.topfrost`: the blurred
   * messages under the status bar and the pills, tinted, at full strength past the pills' bottom edge and fading only in
   * the header's last 3 dp, so nothing scrolls sharp under the status icons, between or beside the pills.
   */
  private fun drawTopFrost(c: Canvas, width: Int, height: Int, color: Int) {
    // The wallpaper under the full-strength frost is the bar's own; in the fading last 3 dp the page keeps its own.
    val full = (height - Glass.dp(3f)).toInt()
    strip(GlassWallpaper.drawWindow(c, header, source, width, full), full)
    val s = c.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
    draw(c)
    drawTint(c, width, height, androidx.core.graphics.ColorUtils.setAlphaComponent(Glass.barTint(color), (android.graphics.Color.alpha(color) * Glass.barAlpha(color)).toInt()))
    if (fadeHeight != height || fadePaint.shader == null) {
      fadeHeight = height
      // Full strength down past the pills' bottom edge (they end 6 dp above the header's bottom), fading only in the
      // last 3 dp: no readable fragments of the messages between or beside the pills.
      val full = ((height - Glass.dp(3f)) / height).coerceIn(0f, 1f)
      fadePaint.shader = android.graphics.LinearGradient(0f, 0f, 0f, height.toFloat(), intArrayOf(-0x1000000, -0x1000000, 0x00000000),
        floatArrayOf(0f, full, 1f), Shader.TileMode.CLAMP)
    }
    c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fadePaint)
    c.restoreToCount(s)
  }

  /**
   * Whether the bar drew the wallpaper's own pixels under its top [height] px ([drew]): then the pages leave it out
   * there, so the blur has only the content to blur and its undithered 8-bit output has no soft gradient to fall
   * through in steps (GlassWallpaper.Host). Otherwise the pages keep all of theirs.
   */
  private fun strip(drew: Boolean, height: Int) {
    stripped = drew
    GlassWallpaper.clipUnder(source, header, if (drew) height else 0)
  }
  private var stripped = false

  /** The header draws no frosted bar this frame (hidden, a solid bar, another screen): every page draws all its wallpaper. */
  fun noBar() {
    if (stripped) strip(false, 0)
  }

  /** A [GlassBackdrop] of this blur for a [GlassDrawable] drawn by [view] (a header button or pill). */
  fun backdropFor(view: View): GlassBackdrop = object : GlassBackdrop() {
    override fun draw(c: Canvas, rect: RectF, radius: Float, alpha: Float) = drawInside(c, view, rect, radius)
  }
}

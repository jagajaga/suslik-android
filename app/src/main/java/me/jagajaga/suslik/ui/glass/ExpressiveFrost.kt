/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver

/**
 * One UI's frosted glass at the bottom of a screen: what lies behind [view] in its parent, blurred on the GPU, for the
 * shapes [view] draws with [draw] (the floating bar and the button beside it). The recording holds the views' own display
 * lists, so it is cheap; it is made again when [view] draws, which this asks for while something behind it scrolls and
 * shortly after anything else there has changed. Only the system's own effects (blur, colour matrix), never a runtime
 * shader: see GlassLiveBlur. Where there is no blur (an old Android, battery saver) the tint alone is nearly opaque.
 */
class ExpressiveFrost(private val view: View) {
  private val node = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) RenderNode("SusFrost") else null
  private var radius = 0f
  private var ready = false
  private val area = RectF()
  private val path = Path()
  private var mine = false
  private var waiting = false

  private fun again() {
    if (!Expressive.oneUi() || !view.isShown) return
    mine = true
    view.invalidate()
  }

  private val later = Runnable { waiting = false; again() }
  private val onScroll = ViewTreeObserver.OnScrollChangedListener { again() }
  /** A frame that this did not ask for: a picture came, a row changed. Looked at once, a little later. */
  private val onFrame = ViewTreeObserver.OnDrawListener {
    if (mine) mine = false
    else if (!waiting && ready && Expressive.oneUi()) {
      waiting = true
      view.postDelayed(later, 200L)
    }
  }

  fun attach() {
    if (node == null) return
    view.viewTreeObserver.addOnScrollChangedListener(onScroll)
    view.viewTreeObserver.addOnDrawListener(onFrame)
  }

  fun detach() {
    if (node == null) return
    view.viewTreeObserver.removeOnScrollChangedListener(onScroll)
    view.viewTreeObserver.removeOnDrawListener(onFrame)
    view.removeCallbacks(later)
    waiting = false
    ready = false
  }

  /** Records what is behind [view] from [top] to [bottom] (its own coordinates), then [over] on it. Call from its onDraw. */
  fun record(c: Canvas, top: Float, bottom: Float, over: (Canvas) -> Unit) {
    ready = false
    val root = view.parent as? ViewGroup
    if (node == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S || root == null || !c.isHardwareAccelerated || !Glass.blurAllowed()) return
    val r = Expressive.dp(BLUR_DP)
    if (r != radius) {
      radius = r
      val vivid = ColorMatrixColorFilter(ColorMatrix().also { it.setSaturation(SATURATION) })
      node.setRenderEffect(RenderEffect.createColorFilterEffect(vivid, RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)))
    }
    // Wider than the shapes by what the blur reaches, so that their edges mix in what really lies beside them.
    val t = (top - r * 2).toInt(); val b = (bottom + r * 2).toInt()
    area.set(0f, t.toFloat(), view.width.toFloat(), b.toFloat())
    node.setPosition(0, 0, view.width, b - t)
    val rc = node.beginRecording(view.width, b - t)
    try {
      rc.drawColor(Expressive.roles().surface)
      rc.translate(0f, -t.toFloat())
      for (i in 0 until root.childCount) {
        val v = root.getChildAt(i)
        if (v === view) break
        if (v.visibility != View.VISIBLE || v.alpha <= 0f || v.width == 0) continue
        val s = rc.save()
        rc.translate((v.left - view.left).toFloat(), (v.top - view.top).toFloat())
        rc.concat(v.matrix)
        if (v.alpha < 1f) rc.saveLayerAlpha(0f, 0f, v.width.toFloat(), v.height.toFloat(), (v.alpha * 255).toInt())
        v.draw(rc)
        rc.restoreToCount(s)
      }
      over(rc)
    } finally {
      node.endRecording()
    }
    ready = true
  }

  /** The glass in [box]: the blurred content, the tint, the light edge. */
  fun draw(c: Canvas, box: RectF, corner: Float) {
    if (ready && node != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      path.rewind()
      path.addRoundRect(box, corner, corner, Path.Direction.CW)
      val s = c.save()
      c.clipPath(path)
      c.translate(0f, area.top)
      c.drawRenderNode(node)
      c.restoreToCount(s)
      ExpressiveShell.pill(c, box, corner, Expressive.frost())
    } else {
      ExpressiveShell.pill(c, box, corner, Expressive.frost() or 0xFF000000.toInt())
    }
    ExpressiveShell.edge(c, box.left, box.top, box.right, box.bottom, corner)
  }

  private companion object {
    const val BLUR_DP = 14f
    const val SATURATION = 1.7f
  }
}

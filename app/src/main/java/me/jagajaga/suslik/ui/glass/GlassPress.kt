/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Canvas
import android.view.Choreographer
import android.view.View

/**
 * The one press motion of glass controls: pressed, the control sinks to [pressedScale]; released, it springs back
 * (stiffness 800, damping ratio 0.6, as in FEASIBILITY.md) with a little overshoot. Applied as a canvas scale in the
 * view's draw(), so it never fights Telegram X's own show/hide scale animations. Off with glass, and with Settings →
 * Interface → Reduce motion.
 *
 *   override fun draw(c) { val s = press.save(c, this); super.draw(c); press.restore(c, s) }
 *   override fun setPressed(p) { super.setPressed(p); press.setPressed(this, p) }
 */
class GlassPress @JvmOverloads constructor(private val pressedScale: Float = .9f) : Choreographer.FrameCallback {
  private var view: View? = null
  private var value = 1f
  private var velocity = 0f
  private var target = 1f
  private var running = false
  private var lastNanos = 0L

  fun setPressed(v: View, pressed: Boolean) {
    view = v
    val t = if (pressed) pressedScale else 1f
    if (t == target) return
    target = t
    if (!Glass.on() || org.thunderdog.challegram.unsorted.Settings.instance().needReduceMotion()) {
      value = 1f; velocity = 0f
      v.invalidate()
      return
    }
    if (!running) {
      running = true
      lastNanos = 0L
      Choreographer.getInstance().postFrameCallback(this)
    }
  }

  override fun doFrame(frameTimeNanos: Long) {
    val dt = if (lastNanos == 0L) 1f / 60f else Math.min(.032f, (frameTimeNanos - lastNanos) / 1e9f)
    lastNanos = frameTimeNanos
    // Semi-implicit Euler, a few sub-steps per frame.
    val steps = 4
    val h = dt / steps
    repeat(steps) {
      val force = -STIFFNESS * (value - target) - DAMPING * velocity
      velocity += force * h
      value += velocity * h
    }
    view?.invalidate()
    if (Math.abs(value - target) < .0008f && Math.abs(velocity) < .01f) {
      value = target; velocity = 0f; running = false
      view?.invalidate()
    } else {
      Choreographer.getInstance().postFrameCallback(this)
    }
  }

  /** Scales the canvas around the view's centre; returns the save count for [restore] (-1 = nothing saved). */
  fun save(c: Canvas, v: View): Int {
    if (value == 1f) return -1
    val s = c.save()
    c.scale(value, value, v.width / 2f, v.height / 2f)
    return s
  }

  fun restore(c: Canvas, saveCount: Int) {
    if (saveCount != -1) c.restoreToCount(saveCount)
  }

  private companion object {
    const val STIFFNESS = 800f
    // damping ratio 0.6: c = 2 * 0.6 * sqrt(k * m), m = 1
    val DAMPING = (2.0 * .6 * Math.sqrt(800.0)).toFloat()
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import org.thunderdog.challegram.theme.Theme

/**
 * The backdrop of every popup (Telegram X's PopupLayout: option sheets, menus, the attach menu, Suslik's sheets) and
 * of the alerts: the screen as it was when the popup opened, blurred once ([GlassBackdrop.Snapshot], as the drawer),
 * under a lighter dim than Telegram X's, with grain. Until the blurred copy is in (one PixelCopy + a CPU blur off the
 * main thread, tens of ms) it is Telegram X's plain dim; with glass off and in the flat look it is only that.
 */
class GlassScrim(host: View) {
  private val snapshot = GlassBackdrop.Snapshot(host)
  private val rect = RectF()
  private val paint = Paint()

  /** Copies the window as it is now: call before the popup is drawn for the first time. */
  fun capture(activity: Activity?) {
    if (activity != null && Glass.blurs()) snapshot.capture(activity)
  }

  /**
   * Draws the blurred copy and the dim over [w]×[h] from [top] (px) down; [dim] is Telegram X's dim (0..1). Returns
   * false when glass is off: the caller draws its own dim.
   */
  fun draw(c: Canvas, w: Int, h: Int, top: Int, dim: Float): Boolean {
    if (!Glass.blurs()) return false
    val cov = snapshot.coverage()
    rect.set(0f, top.toFloat(), w.toFloat(), h.toFloat())
    // Whenever the copy is in, even at coverage 0: its draw schedules the fade's next frame. A first draw in the same
    // millisecond as the copy's arrival has coverage exactly 0, and skipping it left the plain dim for good (the
    // circles captures: the same sheet blurred in one shot and flat in another, 2026-12-14).
    if (snapshot.isReady) snapshot.draw(c, rect, 0f, 1f)
    // Over a blur the dim only has to separate the popup from the screen: about half of Telegram X's.
    val glassDim = dim * (if (Theme.isDark()) .62f else .42f)
    val a = dim + (glassDim - dim) * cov
    paint.color = Color.argb((255 * a).toInt().coerceIn(0, 255), 0, 0, 0)
    c.drawRect(rect, paint)
    return true
  }

  /** Frees the copy (the popup is gone). */
  fun clear() = snapshot.clear()
}

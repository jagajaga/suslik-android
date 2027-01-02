/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import org.thunderdog.challegram.FillingDrawable
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.ui.ListItem

/**
 * How the Deep glass look reaches Telegram X's pages. Backgrounds keep being [FillingDrawable]s, which ask [drawFilling]:
 *
 *  - a page's background ([ColorId.background], [ColorId.chatBackground]) is the wallpaper;
 *  - a row of a list in such a background paints nothing, so the page or the card under it shows through;
 *  - rows of [GlassCards] sections paint nothing while glass is on: [drawCards] draws the card under them, real rounded
 *    corners and a real shadow instead of painting the background over the row's corners.
 *
 * All of this is cheap: the rows' display lists do not change while a list scrolls (no shader follows a row around).
 * With glass off (the Interface switch, battery saver, a low-RAM phone) the wallpaper stays where it is cheap, and rows
 * and bars are opaque in the theme's own colours: Telegram X's flat layout in the Deep colours.
 */
object GlassPages {
  /** Deep glass cards and sheets are drawn (not with glass off). */
  @JvmStatic fun cardsOn(): Boolean = Glass.on() && DeepGlass.on()

  /** Draws the Deep glass version of a background, or returns false when the ordinary colour applies. */
  @JvmStatic fun drawFilling(c: Canvas, bounds: Rect, colorId: Int, clearRow: Boolean, wallpaper: Boolean, host: Drawable.Callback?): Boolean {
    if (!DeepGlass.on()) return false
    if (clearRow && colorId == ColorId.filling) return Glass.on()
    val page = colorId == ColorId.background || colorId == ColorId.chatBackground
    if (wallpaper) {
      if (!Glass.on() && !page) return false
      return GlassWallpaper.draw(c, bounds, host as? View)
    }
    if (!page) return false
    val view = host as? View
    if (view != null && view.parent is RecyclerView) return true // a gap in a list: the page behind it shows
    // A whole page; a strip of colour elsewhere (a bar, a panel) keeps its solid colour rather than a slice of the picture.
    val tall = bounds.height() >= org.thunderdog.challegram.tool.Screen.currentHeight() * 2 / 5
    return tall && GlassWallpaper.draw(c, bounds, view)
  }

  /** Marks a list row's background (directly or under its ripple) as clear inside a card. */
  @JvmStatic fun tagRow(view: View) {
    val type = (view.parent as? RecyclerView)?.getChildViewHolder(view)?.itemViewType
    if (type == ListItem.TYPE_SHADOW_TOP || type == ListItem.TYPE_SHADOW_BOTTOM) {
      // Telegram X's section shadows: the card has a real shadow.
      view.visibility = if (cardsOn()) View.INVISIBLE else View.VISIBLE // not its alpha: the list's animator resets that
      return
    }
    // The line between two rows: a gap between them instead ([drawCards]).
    if (view is org.thunderdog.challegram.widget.SeparatorView) { view.suslikClear = true; view.visibility = if (cardsOn()) View.INVISIBLE else View.VISIBLE }
    tag(view.background)
    maskRow(view)
  }

  /** A pressed row's ripple keeps to the row's part of the card: its rounded corners, and the gap to the next row. */
  private fun maskRow(view: View) {
    val ripple = view.background as? RippleDrawable ?: return
    val list = view.parent as? RecyclerView ?: return
    val adapter = list.adapter ?: return
    val p = list.getChildAdapterPosition(view)
    if (p == RecyclerView.NO_POSITION) return
    fun edge(q: Int) = q !in 0 until adapter.itemCount || adapter.getItemViewType(q).let { it == ListItem.TYPE_SHADOW_TOP || it == ListItem.TYPE_SHADOW_BOTTOM || it == ListItem.TYPE_PADDING }
    val mask = ripple.findDrawableByLayerId(android.R.id.mask) as? RowMask ?: RowMask().also { if (!ripple.setDrawableByLayerId(android.R.id.mask, it)) return }
    val big = Expressive.dp(Expressive.GROUP_RADIUS); val small = Expressive.dp(Expressive.ROW_RADIUS)
    val cards = cardsOn()
    if (mask.set(if (!cards) 0f else if (edge(p - 1)) big else small, if (!cards) 0f else if (edge(p + 1)) big else small)) ripple.invalidateSelf()
  }

  private class RowMask : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1 }
    private val path = Path()
    private val rect = RectF()
    private val radii = FloatArray(8)
    private var top = 0f
    private var bottom = 0f

    fun set(top: Float, bottom: Float): Boolean {
      if (this.top == top && this.bottom == bottom) return false
      this.top = top; this.bottom = bottom
      return true
    }

    override fun draw(c: Canvas) {
      rect.set(bounds)
      val half = rect.height() / 2f
      for (k in 0 until 4) { radii[k] = Math.min(top, half); radii[k + 4] = Math.min(bottom, half) }
      path.reset()
      path.addRoundRect(rect, radii, Path.Direction.CW)
      c.drawPath(path, paint)
    }

    override fun setAlpha(alpha: Int) { }
    override fun setColorFilter(filter: android.graphics.ColorFilter?) { }
    @Deprecated("Deprecated in Java") override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT // an opaque mask would be taken for the whole row
  }

  private fun tag(d: Drawable?) {
    when (d) {
      is FillingDrawable -> d.suslikClear = true
      is LayerDrawable -> for (i in 0 until d.numberOfLayers) tag(d.getDrawable(i))
    }
  }

  private val cardPath = Path()

  /** The cards of a [GlassCards] list: every run of rows between a section's top and bottom shadow, as one lifted panel. */
  fun drawCards(c: Canvas, parent: RecyclerView, margin: Float, radius: Float) {
    val f = DeepGlass.family() ?: return
    val count = parent.childCount
    if (count == 0) return
    val l = margin; val r = parent.width - margin
    val adapter = parent.adapter ?: return
    val offscreen = radius * 2f + Glass.dp(40f)
    var start = Float.NaN
    // Is the first row on screen inside a section? Then its card began above the screen.
    val first = parent.getChildAdapterPosition(parent.getChildAt(0))
    var p = first - 1
    var decided = false
    while (p >= 0) {
      val t = adapter.getItemViewType(p)
      if (t == ListItem.TYPE_SHADOW_TOP) { start = -offscreen; decided = true; break }
      if (t == ListItem.TYPE_SHADOW_BOTTOM) { decided = true; break }
      p--
    }
    if (!decided && first >= 0) {
      // Nothing above says: the next shadow does. A section's bottom first means these rows are a card with no top shadow row.
      var q = first
      while (q < adapter.itemCount) {
        val t = adapter.getItemViewType(q)
        if (t == ListItem.TYPE_SHADOW_TOP) break
        if (t == ListItem.TYPE_SHADOW_BOTTOM) {
          start = if (first == 0) parent.getChildAt(0).let { (if (adapter.getItemViewType(0) == ListItem.TYPE_PADDING) it.bottom else it.top) + it.translationY } else -offscreen
          break
        }
        q++
      }
    }
    // A section's rows are parted by gaps where the list has its separators: each run between two of them is one row.
    val gap = Expressive.dp(Expressive.ROW_GAP) / 2f
    var opens = start.isNaN() || start >= 0f // the run that starts the group is on screen
    var line = Expressive.TEXT_START // One UI's line above a row starts at its text
    fun row(bottom: Float, last: Boolean) {
      if (!start.isNaN()) Expressive.drawGroupRow(c, l, start, r, bottom, opens, last, f.sheet, line)
    }
    var ended = Float.NaN // the bottom of the last group
    for (i in 0 until count) {
      val child = parent.getChildAt(i)
      val holder = parent.getChildViewHolder(child) ?: continue
      val y = child.translationY
      when (holder.itemViewType) {
        ListItem.TYPE_SHADOW_TOP -> { start = child.bottom + y; opens = true }
        ListItem.TYPE_SHADOW_BOTTOM -> {
          if (start.isNaN()) { opens = !ended.isNaN(); start = if (opens) ended else -offscreen } // two ends in a row: nothing between them
          row(child.top + y, true)
          start = Float.NaN
          ended = child.bottom + y
        }
        ListItem.TYPE_SEPARATOR, ListItem.TYPE_SEPARATOR_FULL -> if (!start.isNaN()) {
          val mid = (child.top + child.bottom) / 2f + y
          row(mid - gap, false)
          start = mid + gap
          opens = false
          val next = parent.getChildAt(i + 1) as? org.thunderdog.challegram.component.base.SettingView
          // A field has its own line under it.
          line = if (isField(parent, i - 1)) Expressive.NO_LINE else if (next != null && !next.suslikHasIcon()) ExpressiveRows.PLAIN_START else Expressive.TEXT_START
        }
      }
    }
    if (!start.isNaN()) {
      // A list may end with a row and no closing shadow: its card ends there too.
      val end = parent.getChildAt(count - 1)
      if (parent.getChildAdapterPosition(end) == adapter.itemCount - 1) row(end.bottom + end.translationY, true) else row(parent.height + offscreen, false)
    }
  }

  private fun isField(parent: RecyclerView, i: Int): Boolean =
    parent.getChildAt(i)?.let { (it as? android.view.ViewGroup)?.getChildAt(0) ?: it } is org.thunderdog.challegram.widget.MaterialEditTextGroup

  /** A bubble in the Deep themes (its four corners in px), or false in the other looks. */
  @JvmStatic fun drawBubble(c: Canvas, rect: RectF, topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float, outgoing: Boolean): Boolean {
    if (!DeepGlass.on()) return false
    ExpressiveChat.drawCorners(c, rect.left, rect.top, rect.right, rect.bottom, topLeft, topRight, bottomRight, bottomLeft,
      if (outgoing) Theme.getColor(ColorId.bubbleOut_background) else ExpressiveChat.bubbleIn())
    return true
  }
}

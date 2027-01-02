/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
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
      view.alpha = if (cardsOn()) 0f else 1f
      return
    }
    // The line between two rows: a gap between them instead ([drawCards]).
    if (view is org.thunderdog.challegram.widget.SeparatorView) { view.suslikClear = true; view.alpha = if (cardsOn()) 0f else 1f }
    tag(view.background)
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
          start = if (first == 0) parent.getChildAt(0).top + parent.getChildAt(0).translationY else -offscreen
          break
        }
        q++
      }
    }
    // A section's rows are parted by gaps where the list has its separators: each run between two of them is one row.
    val gap = Expressive.dp(Expressive.ROW_GAP) / 2f
    var first = start.isNaN() || start >= 0f // the run that starts the group is on screen
    fun row(bottom: Float, last: Boolean) {
      if (!start.isNaN()) Expressive.drawGroupRow(c, l, start, r, bottom, first, last, f.sheet)
    }
    for (i in 0 until count) {
      val child = parent.getChildAt(i)
      val holder = parent.getChildViewHolder(child) ?: continue
      val y = child.translationY
      when (holder.itemViewType) {
        ListItem.TYPE_SHADOW_TOP -> { start = child.bottom + y; first = true }
        ListItem.TYPE_SHADOW_BOTTOM -> {
          if (start.isNaN()) { start = -offscreen; first = false }
          row(child.top + y, true)
          start = Float.NaN
        }
        ListItem.TYPE_SEPARATOR, ListItem.TYPE_SEPARATOR_FULL -> if (!start.isNaN()) {
          val mid = (child.top + child.bottom) / 2f + y
          row(mid - gap, false)
          start = mid + gap
          first = false
        }
      }
    }
    if (!start.isNaN()) row(parent.height + offscreen, false)
  }

  private fun panel(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, f: DeepGlass.Family) {
    DeepGlass.drawPanel(c, l, t, r, b, radius, f.sheet, f.rim, f.rim2, f.bigShadow, Glass.dp(22f), Glass.dp(8f))
  }

  /** The chat list's sheet (`.sheet`: 8 dp from the sides, its top under the first row, running off the bottom). */
  private class ChatSheet : RecyclerView.ItemDecoration() {
    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
      if (!cardsOn()) return
      val m = Glass.dp(SHEET_MARGIN_DP).toInt()
      outRect.left = m; outRect.right = m
      if (parent.getChildAdapterPosition(view) == 0) outRect.top = Glass.dp(SHEET_TOP_DP).toInt()
    }

    override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
      val f = DeepGlass.family() ?: return
      if (!Glass.on() || parent.childCount == 0) return
      val first = parent.getChildAt(0)
      val radius = Glass.dp(SHEET_RADIUS_DP)
      val m = Glass.dp(SHEET_MARGIN_DP)
      val top = if (parent.getChildAdapterPosition(first) == 0) first.top + first.translationY - Glass.dp(SHEET_PAD_DP) else -radius * 3f
      DeepGlass.drawPanel(c, m, top, parent.width - m, parent.height + radius * 3f, radius, f.sheet, f.rim, f.rim2, f.bigShadow, Glass.dp(34f), Glass.dp(12f))
    }
  }

  private const val SHEET_MARGIN_DP = 8f
  private const val SHEET_TOP_DP = 10f
  private const val SHEET_PAD_DP = 4f
  private const val SHEET_RADIUS_DP = 26f

  @JvmStatic fun attachChatSheet(list: RecyclerView) {
    list.addItemDecoration(ChatSheet(), 0)
  }

  private val bubbleRect = RectF()

  /**
   * A bubble in Deep glass, or false in the other looks: one rounded rectangle, not arcs and rectangles next to each other
   * (their seams would show through a translucent fill). The themes merge no corners, so it is the bubble's exact shape; a
   * stroke along Telegram X's path also drew a stray edge above the corner. Its shadow comes from [GlassShadow.drawNine].
   */
  @JvmStatic fun drawBubble(c: Canvas, path: Path, rect: RectF, radius: Float, outgoing: Boolean): Boolean {
    val f = DeepGlass.family() ?: return false
    bubbleRect.set(rect)
    if (outgoing) {
      DeepGlass.drawPanel(c, rect.left, rect.top, rect.right, rect.bottom, radius, Theme.getColor(ColorId.bubbleOut_background), 0, 0, f.bubbleOutShadow, Glass.dp(16f), Glass.dp(5f))
    } else {
      DeepGlass.drawPanel(c, rect.left, rect.top, rect.right, rect.bottom, radius, Theme.getColor(ColorId.bubbleIn_background), f.bubbleRim, f.bubbleRim2, f.bubbleShadow, Glass.dp(12f), Glass.dp(3f))
    }
    return true
  }
}

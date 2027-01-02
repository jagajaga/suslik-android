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
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.ui.ListItem

/**
 * Rounded inset cards (design/mockups/liquid: settings, recording, person): every section of a Telegram X list (rows
 * between a TYPE_SHADOW_TOP and a TYPE_SHADOW_BOTTOM) becomes a card [MARGIN_DP] in from the edges with
 * [RADIUS_DP] corners. The one card component: lists get it from RecyclerViewController / SusProfilePager
 * ([attach]); `scripts/check-native.sh` fails when a list draws its own. Rows keep their own backgrounds: the decoration
 * insets them and paints the page's background over the section shadows and outside the rounded corners. With glass
 * off it does nothing (Telegram X's full-width sections).
 */
class GlassCards private constructor(
  /** In a glass sheet: the gaps and corners are cleared (the list is on its own layer), so the sheet's glass shows. */
  private val clear: Boolean = false,
  /** Deep glass: a gap above a first card that starts the list right under the bar (not under a cover, which has its own). */
  private val firstGap: Boolean = true,
) : RecyclerView.ItemDecoration() {
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val path = Path()
  private val oval = RectF()

  override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
    if (!clear) GlassPages.tagRow(view) // Deep glass: the rows paint nothing, the card under them shows
    if (!Glass.on()) return
    val m = Glass.dp(MARGIN_DP).toInt()
    outRect.left = m
    outRect.right = m
    // Deep glass: the first card clear of the bar, with its rim and corners in view.
    if (!clear && firstGap && DeepGlass.on() && parent.getChildAdapterPosition(view) == 0) {
      outRect.top = Glass.dp(firstGapDp(parent)).toInt()
    }
  }

  /** The room above the list's first item, so that the first card starts at the same height on every page whatever the list begins with. */
  private fun firstGapDp(parent: RecyclerView): Float {
    val adapter = parent.adapter ?: return FIRST_GAP_DP
    return when (adapter.getItemViewType(0)) {
      ListItem.TYPE_EMPTY_OFFSET_SMALL -> 0f // 4 dp itself, and the card's top shadow is 3
      ListItem.TYPE_HEADER, ListItem.TYPE_DESCRIPTION, ListItem.TYPE_SHADOW_TOP -> FIRST_GAP_DP
      else -> {
        // A row whose card has no top shadow row: its section ends before another begins.
        for (i in 1 until adapter.itemCount) {
          val t = adapter.getItemViewType(i)
          if (t == ListItem.TYPE_SHADOW_BOTTOM) return FIRST_GAP_DP + 3f
          if (t == ListItem.TYPE_SHADOW_TOP || t == ListItem.TYPE_HEADER) break
        }
        FIRST_GAP_DP
      }
    }
  }

  /** The page's background under the cards (the screen behind some lists is the rows' white). */
  override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
    if (!Glass.on() || clear) return
    if (DeepGlass.on()) {
      GlassPages.drawCards(c, parent, Glass.dp(MARGIN_DP), Glass.dp(RADIUS_DP))
      return
    }
    paint.color = Theme.backgroundColor()
    c.drawRect(0f, 0f, parent.width.toFloat(), parent.height.toFloat(), paint)
  }

  override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
    if (!Glass.on() || DeepGlass.on() && !clear) return
    paint.color = Theme.backgroundColor()
    paint.xfermode = if (clear) CLEAR else null
    val r = Glass.dp(RADIUS_DP)
    val w = parent.width.toFloat()
    for (i in 0 until parent.childCount) {
      val child = parent.getChildAt(i)
      val holder = parent.getChildViewHolder(child) ?: continue
      val type = holder.itemViewType
      if (type != ListItem.TYPE_SHADOW_TOP && type != ListItem.TYPE_SHADOW_BOTTOM) continue
      val top = child.top + child.translationY
      val bottom = child.bottom + child.translationY
      // Telegram X's section shadow → the page's background.
      c.drawRect(0f, top, w, bottom, paint)
      val left = child.left.toFloat()
      val right = child.right.toFloat()
      if (type == ListItem.TYPE_SHADOW_TOP) corners(c, left, right, bottom, r, top = true) else corners(c, left, right, top, r, top = false)
    }
  }

  /** Paints the background outside the card's rounded corners along the edge at [y]. */
  private fun corners(c: Canvas, left: Float, right: Float, y: Float, r: Float, top: Boolean) {
    path.reset()
    if (top) {
      path.moveTo(left, y); path.lineTo(left + r, y)
      oval.set(left, y, left + 2 * r, y + 2 * r); path.arcTo(oval, 270f, -90f); path.close()
      path.moveTo(right, y); path.lineTo(right - r, y)
      oval.set(right - 2 * r, y, right, y + 2 * r); path.arcTo(oval, 270f, 90f); path.close()
    } else {
      path.moveTo(left, y); path.lineTo(left + r, y)
      oval.set(left, y - 2 * r, left + 2 * r, y); path.arcTo(oval, 90f, 90f); path.close()
      path.moveTo(right, y); path.lineTo(right - r, y)
      oval.set(right - 2 * r, y - 2 * r, right, y); path.arcTo(oval, 90f, -90f); path.close()
    }
    c.drawPath(path, paint)
  }

  companion object {
    private val CLEAR = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
    @JvmStatic val MARGIN_DP: Float get() = Expressive.MARGIN
    private const val FIRST_GAP_DP = 4f
    @JvmStatic val RADIUS_DP: Float get() = Expressive.GROUP_RADIUS

    /** The cards' side margin in [list] (px), 0 when it has none or glass is off. */
    @JvmStatic fun insetOf(list: RecyclerView): Int {
      if (!Glass.on()) return 0
      for (i in 0 until list.itemDecorationCount) if (list.getItemDecorationAt(i) is GlassCards) return Glass.dp(MARGIN_DP).toInt()
      return 0
    }

    /** Gives [list] (a Telegram X list of ListItem rows) rounded inset cards while glass is on. */
    @JvmStatic fun attach(list: RecyclerView) {
      for (i in 0 until list.itemDecorationCount) if (list.getItemDecorationAt(i) is GlassCards) return
      list.addItemDecoration(GlassCards(), 0) // first: its background goes under the other decorations
    }

    /**
     * A single card that is not a list section (a table on its page): the rows' colour with the cards' corners, clipped
     * to them; nothing with glass off.
     */
    @JvmStatic fun asCard(v: View) {
      if (!Glass.on()) return
      v.background = object : android.graphics.drawable.Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun draw(c: Canvas) {
          p.color = Theme.fillingColor()
          val r = Glass.dp(RADIUS_DP)
          c.drawRoundRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), r, r, p)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        override fun getOutline(outline: android.graphics.Outline) {
          outline.setRoundRect(bounds, Glass.dp(RADIUS_DP))
          outline.alpha = 0f
        }
      }
      v.clipToOutline = true
    }

    /**
     * The cards of a list under a cover (SusProfilePager): no gap above the first one, the cover's collapse is measured
     * from the list's first row (a gap there made its factor pass 1: a crash in 0.29.1 builds of this branch).
     */
    @JvmStatic fun attachUnderCover(list: RecyclerView) {
      for (i in 0 until list.itemDecorationCount) if (list.getItemDecorationAt(i) is GlassCards) return
      list.addItemDecoration(GlassCards(firstGap = false), 0)
    }

    /** Cards inside a glass sheet ([GlassSheet]): the sheet's glass between and around them. */
    @JvmStatic fun attachInSheet(list: RecyclerView) {
      for (i in 0 until list.itemDecorationCount) if (list.getItemDecorationAt(i) is GlassCards) return
      if (DeepGlass.on()) { // flat: the same groups of rows as on a page
        list.addItemDecoration(GlassCards(firstGap = false), 0)
        return
      }
      list.setLayerType(View.LAYER_TYPE_HARDWARE, null)
      list.addItemDecoration(GlassCards(clear = true), 0)
    }
  }
}

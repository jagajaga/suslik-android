/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.view.View
import androidx.recyclerview.widget.RecyclerView

/**
 * Where a list's content starts when it scrolls under the frosted header. GlassLiveBlur.scrollUnder gives the list the
 * bar's height as top padding, not clipped, so RecyclerView's findFirstVisibleItemPosition() also counts rows hidden
 * under the bar. Telegram X's hidden archive is such a row: collapsed, it is tucked right above the first chat, under
 * the bar. Read as "showing", it expanded the archive at rest at the top and scrolled the list by the bar's height,
 * and the next stop collapsed it again: the archive row jumped in and out (owner's report, 2026-12-01).
 */
object ListTop {
  /** The first row showing below [list]'s top padding, or [RecyclerView.NO_POSITION]. */
  @JvmStatic fun firstShowing(list: RecyclerView): Int {
    val manager = list.layoutManager ?: return RecyclerView.NO_POSITION
    val n = manager.childCount
    val tops = IntArray(n); val bottoms = IntArray(n); val positions = IntArray(n)
    for (i in 0 until n) {
      val child: View? = manager.getChildAt(i)
      if (child == null) { positions[i] = RecyclerView.NO_POSITION; continue }
      tops[i] = manager.getDecoratedTop(child); bottoms[i] = manager.getDecoratedBottom(child); positions[i] = manager.getPosition(child)
    }
    return firstShowing(tops, bottoms, positions, list.paddingTop, list.height - list.paddingBottom)
  }

  /**
   * Of rows with decorated bounds [tops]..[bottoms] at adapter [positions], the lowest position with some of it between
   * [top] and [bottom]. A collapsed archive's decorated bounds are empty (its negative top inset cancels its height),
   * so at rest at the top it sits at [top] with nothing below it and does not count.
   */
  @JvmStatic fun firstShowing(tops: IntArray, bottoms: IntArray, positions: IntArray, top: Int, bottom: Int): Int {
    var first = RecyclerView.NO_POSITION
    for (i in positions.indices) {
      val p = positions[i]
      if (p == RecyclerView.NO_POSITION || bottoms[i] <= top || tops[i] >= bottom) continue
      if (first == RecyclerView.NO_POSITION || p < first) first = p
    }
    return first
  }
}

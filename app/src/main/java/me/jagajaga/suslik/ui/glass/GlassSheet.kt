/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen

/**
 * A bottom sheet of list rows (Suslik's steps, voice progress and naming sheets) as a floating glass card, the same
 * card as Telegram X's option sheets (OptionsLayout): [Glass.SHEET_MARGIN_DP] in from the screen edges,
 * [Glass.SHEET_RADIUS_DP] corners, the rows' sections as [GlassCards] inside it, over the popup's blurred backdrop
 * ([GlassScrim]). With glass off nothing changes (Telegram X's paper sheet).
 */
object GlassSheet {
  /** Whether a sheet opened now is glass (decided once, when it opens). */
  @JvmStatic fun on(): Boolean = Glass.on()

  /** The sheet's title, the same in every list sheet. */
  @JvmStatic fun title(view: TextView) {
    view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
    view.setPadding(Screen.dp(SIDE), Screen.dp(12f), Screen.dp(SIDE), 0)
    view.layoutParams?.height = Screen.dp(TITLE_HEIGHT)
  }

  /** The quiet line under the title. */
  @JvmStatic fun note(view: TextView) {
    view.typeface = Fonts.getRobotoRegular()
    view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, Expressive.LINE_SP)
    view.setPadding(Screen.dp(SIDE), 0, Screen.dp(SIDE), Screen.dp(4f))
  }

  /** What a sheet's title takes, dp (for sheets that say their height before they are laid out). */
  const val TITLE_HEIGHT = 42f
  private const val SIDE = 16f

  /**
   * Makes the sheet's [root] draw the glass card around [list] (a child of it): rows clipped to the card's corners,
   * sections as cards; [paper] (Telegram X's top shadow and bottom filler) are hidden.
   */
  @JvmStatic fun apply(root: ViewGroup, list: RecyclerView, vararg paper: View) {
    if (!Glass.on()) return
    for (v in paper) v.visibility = View.INVISIBLE
    list.background = null
    // Near-opaque over the screen under it, like the option sheets (OptionsLayout): text under a sheet must not read through.
    val card = GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_DENSE, ColorId.filling, 0f, Glass.SHEET_RADIUS_DP).also { it.overContent = true; it.page = true; it.solid = true }
    root.background = card
    root.clipToOutline = true
    (list.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
      val m = Glass.dp(Glass.SHEET_MARGIN_DP).toInt()
      lp.leftMargin += m
      lp.rightMargin += m
      list.layoutParams = lp
    }
    // The card is exactly the list's box (the list wraps its rows; the sheet's root is taller).
    list.addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
      val p = v.parent as? View ?: return@addOnLayoutChangeListener
      card.inset.set(l, t, p.width - r, p.height - b)
      p.invalidateOutline()
      p.invalidate()
    }
    GlassCards.attachInSheet(list)
  }
}

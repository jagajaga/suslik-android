/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import me.jagajaga.suslik.core.SheetColumn
import org.thunderdog.challegram.R
import org.thunderdog.challegram.tool.Screen

/**
 * The width of a bottom sheet in a popup (PopupLayout.showSimplePopupView): the option sheets (OptionsLayout), the
 * settings sheet (ViewController.showSettings) and Suslik's list sheets. On a phone it spans the screen; on a wider
 * screen it is at most [MAX_DP] wide and centred, the same column as the circles pages' cards, instead of three short
 * labels at the far left of a 2,500 px band.
 */
object SheetWidth {
  const val MAX_DP = SheetColumn.MAX_DP

  /** Marks [sheet] (the view handed to showSimplePopupView) as one whose width is capped. */
  @JvmStatic fun cap(sheet: View) {
    sheet.setTag(R.id.suslik_sheetWidth, true)
  }

  @JvmStatic fun capped(sheet: View?): Boolean = sheet?.getTag(R.id.suslik_sheetWidth) == true

  /**
   * A sheet's width in a popup [parentWidth] px wide at [density]: [MAX_DP] when that column and the glass margins
   * both fit, else MATCH_PARENT (a phone, either way round).
   */
  @JvmStatic fun width(parentWidth: Int, density: Float): Int = SheetColumn.width(parentWidth, density)

  /** Whether a sheet in a popup [parentWidth] px wide is capped. */
  @JvmStatic fun caps(parentWidth: Int): Boolean = width(parentWidth, Screen.density()) != ViewGroup.LayoutParams.MATCH_PARENT

  /** The width a capped sheet's content is laid out in, for [available] px (what it measured before it is shown). */
  @JvmStatic fun content(available: Int): Int = width(available, Screen.density()).let { if (it == ViewGroup.LayoutParams.MATCH_PARENT) available else it }

  /** Before the popup measures: [sheet] at most [MAX_DP] wide and centred in [parentWidth], else the full width. */
  @JvmStatic fun fit(sheet: View, parentWidth: Int) {
    val lp = sheet.layoutParams as? FrameLayout.LayoutParams ?: return
    val width = width(parentWidth, Screen.density())
    val gravity = (if (lp.gravity == -1) Gravity.TOP else lp.gravity and Gravity.VERTICAL_GRAVITY_MASK) or Gravity.CENTER_HORIZONTAL
    if (lp.width != width || lp.gravity != gravity) {
      lp.width = width
      lp.gravity = gravity
    }
  }
}

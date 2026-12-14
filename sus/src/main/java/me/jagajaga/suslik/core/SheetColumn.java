/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * How wide a bottom sheet in a popup is (the app's SheetWidth): at most [MAX_DP] wide and centred on a screen where
 * that column and the glass sheet's margins both fit, else the full width (a phone, either way round).
 */
public final class SheetColumn {
  /** The circles pages' card column. */
  public static final float MAX_DP = 720f;
  /** The glass sheet's margin from each screen edge (Glass.SHEET_MARGIN_DP). */
  public static final float MARGIN_DP = 8f;
  /** ViewGroup.LayoutParams.MATCH_PARENT. */
  public static final int FULL = -1;

  private SheetColumn () { }

  /** The sheet's width in px in a popup [parentWidth] px wide at [density]: the column's, or [FULL]. */
  public static int width (int parentWidth, float density) {
    return parentWidth > px(MAX_DP + 2 * MARGIN_DP, density) ? px(MAX_DP, density) : FULL;
  }

  private static int px (float dp, float density) {
    return (int) (dp * density + 0.5f);
  }
}

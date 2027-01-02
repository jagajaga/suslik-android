/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * The named hues a {@link Drawing} can use, for a light and for a dark background: each reads as text on its background
 * and as a fill. The other names ({@code text}, {@code card}…) are the theme's own colours, which only the app knows.
 */
public final class DrawingPalette {
  private DrawingPalette () { }

  private static final Object[][] HUES = {
    {"red", 0xcf3a3a, 0xff7070}, {"orange", 0xc2570c, 0xff9142}, {"yellow", 0xa87400, 0xf2c037}, {"green", 0x16884f, 0x3ecb83}, {"teal", 0x0c8585, 0x35c9c3},
    {"blue", 0x1f74d8, 0x57adff}, {"violet", 0x6552d9, 0xa093ff}, {"pink", 0xc0398b, 0xf586c4}, {"brown", 0x8a5a2b, 0xcf9d6c}, {"grey", 0x66707d, 0x9aa4b2},
  };

  /** 0xRRGGBB, or -1 when {@code token} names no hue. */
  public static int hue (String token, boolean dark) {
    for (Object[] h : HUES) if (h[0].equals(token)) return (Integer) h[dark ? 2 : 1];
    return -1;
  }
}

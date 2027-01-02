/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WallpaperColorsTest {
  /** A palette of one hue as Android makes them: number n has the lightness (L*) 100 - n / 10. */
  private static WallpaperColors.Palette palette (double r, double g, double b) {
    return n -> {
      final double tone = 100 - n / 10d;
      final double want = tone > 8 ? Math.pow((tone + 16) / 116, 3) : tone / 903.3;
      double lo = 0, hi = 1;
      for (int i = 0; i < 30; i++) {
        final double l = (lo + hi) / 2;
        if (luminance(color(l, r, g, b)) < want) lo = l; else hi = l;
      }
      return color(hi, r, g, b);
    };
  }

  private static int color (double l, double r, double g, double b) {
    return 0xFF000000 | part(l, r) << 16 | part(l, g) << 8 | part(l, b);
  }

  private static int part (double l, double tint) {
    return (int) Math.round(255 * (l + (tint - .5) * .5 * Math.min(l, 1 - l)));
  }

  private static double luminance (int c) {
    double sum = 0;
    final double[] w = {.2126, .7152, .0722};
    for (int i = 0; i < 3; i++) {
      final double v = ((c >> (16 - 8 * i)) & 0xFF) / 255d;
      sum += w[i] * (v <= .03928 ? v / 12.92 : Math.pow((v + .055) / 1.055, 2.4));
    }
    return sum;
  }

  private static double contrast (int a, int b) {
    final double x = luminance(a) + .05, y = luminance(b) + .05;
    return Math.max(x, y) / Math.min(x, y);
  }

  @Test
  public void textReadsOnEveryWallpaper () {
    final double[][] hues = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {1, 1, 0}, {.5, .5, .5}};
    for (double[] h : hues) {
      for (boolean dark : new boolean[] {false, true}) {
        final WallpaperColors.Palette p = palette(h[0], h[1], h[2]), n = palette(.5, .5, .5);
        final int[] x = WallpaperColors.roles(p, p, n, n, dark);
        assertEquals(WallpaperColors.ROLES, x.length);
        for (int c : x) assertEquals("opaque", 0xFF, c >>> 24);
        assertTrue("text on the highest container", contrast(x[5], x[4]) >= 7);
        assertTrue("grey text on a card", contrast(x[6], x[2]) >= 4.5);
        assertTrue("button", contrast(x[8], x[7]) >= 4.5);
        assertTrue("chosen tab", contrast(x[10], x[9]) >= 4.5);
        for (int i = 1; i <= 4; i++) assertTrue("each container is a step from the page", dark ? luminance(x[i]) > luminance(x[i - 1]) : luminance(x[i]) < luminance(x[i - 1]));
      }
    }
  }

  @Test
  public void onlyRolesAreSwapped () {
    final int[] from = {0xFF111111, 0xFF222222}, to = {0xFFAAAAAA, 0xFFBBBBBB};
    assertEquals(0xFFBBBBBB, WallpaperColors.swap(0xFF222222, from, to));
    assertEquals("its transparency stays", 0x24AAAAAA, WallpaperColors.swap(0x24111111, from, to));
    assertEquals("a colour of its own stays", 0xFFBA1A1A, WallpaperColors.swap(0xFFBA1A1A, from, to));
  }
}

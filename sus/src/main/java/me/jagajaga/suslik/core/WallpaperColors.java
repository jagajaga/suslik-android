/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * "Use wallpaper colours" (Settings → Interface): the twelve Material colour roles made from the palettes Android takes
 * from the wallpaper, and the swap of a theme's own role colours for them. Order of the roles everywhere here: surface,
 * container low, container, container high, container highest, on surface, on surface variant, primary, on primary,
 * secondary container, on secondary container, outline variant.
 */
public final class WallpaperColors {
  public static final int ROLES = 12;

  private WallpaperColors () { }

  /** A palette's colour by Android's number: 0 is white, 1000 black (tone = 100 − number / 10). */
  public interface Palette {
    int at (int number);
  }

  /** The roles from Android 12's palettes: the accent, the quiet accent and the two neutrals. */
  public static int[] roles (Palette accent, Palette quiet, Palette neutral, Palette variant, boolean dark) {
    if (dark) {
      return new int[] {
        mix(neutral.at(1000), neutral.at(900), .6f), neutral.at(900), mix(neutral.at(900), neutral.at(800), .2f),
        mix(neutral.at(900), neutral.at(800), .7f), mix(neutral.at(800), neutral.at(700), .2f),
        neutral.at(100), variant.at(200), accent.at(200), accent.at(800), quiet.at(700), quiet.at(100), variant.at(700)
      };
    }
    return new int[] {
      mix(neutral.at(50), neutral.at(10), .75f), mix(neutral.at(50), neutral.at(10), .25f), mix(neutral.at(100), neutral.at(50), .8f),
      mix(neutral.at(100), neutral.at(50), .4f), neutral.at(100),
      neutral.at(900), variant.at(700), accent.at(600), accent.at(0), quiet.at(100), quiet.at(700), variant.at(200)
    };
  }

  /** [color] with the role it is in [from] taken from [to], its own transparency kept; another colour stays. */
  public static int swap (int color, int[] from, int[] to) {
    final int rgb = color & 0xFFFFFF;
    for (int i = 0; i < from.length; i++) {
      if ((from[i] & 0xFFFFFF) == rgb) return (color & 0xFF000000) | (to[i] & 0xFFFFFF);
    }
    return color;
  }

  static int mix (int a, int b, float f) {
    int out = 0xFF;
    for (int shift = 16; shift >= 0; shift -= 8) {
      final int x = (a >> shift) & 0xFF, y = (b >> shift) & 0xFF;
      out = (out << 8) | Math.round(x + (y - x) * f);
    }
    return out;
  }
}

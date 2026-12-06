/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import org.thunderdog.challegram.theme.ColorId

/**
 * The app's one small glass pill over content: the chat list's pill (folder suggestions, Tidy up, the organiser) and a
 * late answer's "Open" notice in a chat (feature deeplinks). Capsule glass, the dense style (its words stay readable
 * over anything), a soft shadow; icon, words and ✕ in a row 44 dp high. Both build it here, so they look alike.
 */
object GlassPill {
  const val HEIGHT_DP = 44f

  /** The pill's background. With glass off it is a flat filling-coloured capsule of its own. */
  @JvmStatic
  fun background(): GlassDrawable =
    GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_DENSE, ColorId.filling).also {
      it.fallbackFullBounds = true
      it.overContent = true // the list or the chat scrolls under it
      it.shadow = true
      it.shadowBlurDp = 3f
      it.shadowDyDp = 1f
    }

  /**
   * The same pill floating over a chat's messages (a late answer's notice): solid, so no message text reads through it
   * and fights its own words (owner, item 5 review: at the near-opaque [GlassDrawable.FLOAT_ALPHA] a bubble's text still
   * showed). Its rim, sheen and shadow stay: the same pill, not another one.
   */
  @JvmStatic
  fun overMessages(): GlassDrawable = background().also { it.solid = true }
}

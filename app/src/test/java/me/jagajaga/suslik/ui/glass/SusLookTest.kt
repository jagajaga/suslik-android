/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.thunderdog.challegram.theme.ThemeId

/** The Design switch: which theme a tap on Material or One UI leads to. */
class SusLookTest {
  @Test fun theLookItHasAlreadyChangesNothing() {
    for (id in intArrayOf(ThemeId.DEEP_GREEN, ThemeId.DEEP_GREEN_LIGHT, ThemeId.DEEP_BLUE, ThemeId.DEEP_BLUE_LIGHT)) assertNull(SusLook.target(id, false, false))
    for (id in intArrayOf(ThemeId.DEEP_ONE, ThemeId.DEEP_ONE_LIGHT)) assertNull(SusLook.target(id, true, false))
  }

  @Test fun theOtherLook() {
    assertEquals(ThemeId.DEEP_ONE, SusLook.target(ThemeId.DEEP_BLUE_LIGHT, true, false))
    assertEquals(ThemeId.DEEP_GREEN, SusLook.target(ThemeId.DEEP_ONE, false, false))
    assertEquals(ThemeId.DEEP_BLUE, SusLook.target(ThemeId.DEEP_ONE_LIGHT, false, true))
  }

  @Test fun fromAnotherThemeBothAreAChange() {
    val custom = -7 // themes of his own have ids below zero
    for (id in intArrayOf(ThemeId.BLUE, ThemeId.NIGHT_BLACK, custom)) {
      assertEquals(ThemeId.DEEP_GREEN, SusLook.target(id, false, false))
      assertEquals(ThemeId.DEEP_BLUE, SusLook.target(id, false, true))
      assertEquals(ThemeId.DEEP_ONE, SusLook.target(id, true, false))
    }
  }
}

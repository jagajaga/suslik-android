package me.jagajaga.suslik.ui.glass

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassHangRuleTest {
  @Test fun slowColdStartIsNotAHang() {
    // First start after an update: seconds of class verification on the main thread.
    assertFalse(GlassHangRule.isHang(blockedMs = 2_100, sinceProcessStartMs = 2_500))
    assertFalse(GlassHangRule.isHang(blockedMs = 7_000, sinceProcessStartMs = 8_000))
    assertFalse(GlassHangRule.isHang(blockedMs = 11_999, sinceProcessStartMs = 12_500))
  }

  @Test fun aStartThatNeverAnswersIsAHang() {
    assertTrue(GlassHangRule.isHang(blockedMs = 12_000, sinceProcessStartMs = 13_000))
  }

  @Test fun laterTheAndroidNotRespondingTimeIsAHang() {
    assertFalse(GlassHangRule.isHang(blockedMs = 4_999, sinceProcessStartMs = 60_000))
    assertTrue(GlassHangRule.isHang(blockedMs = 5_000, sinceProcessStartMs = 60_000))
  }
}

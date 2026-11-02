/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

/**
 * When the main thread counts as hung (Glass.watchMainThread pauses the frosted bar then): blocked for [HANG_MS], the
 * time Android itself calls "not responding". In the first [COLD_START_MS] of the process only past
 * [COLD_START_HANG_MS]: the first start after an update compiles and verifies code on the main thread for seconds, which
 * is slow, not hung (0.29.1.46714 paused the bar for good on the owner's phone by timing the first frame). A real hang
 * (0.29.1.46563's endless rebuild) keeps blocking and still crosses it.
 */
object GlassHangRule {
  const val HANG_MS = 5_000L
  const val COLD_START_MS = 15_000L
  const val COLD_START_HANG_MS = 12_000L

  @JvmStatic fun isHang(blockedMs: Long, sinceProcessStartMs: Long): Boolean =
    blockedMs >= (if (sinceProcessStartMs < COLD_START_MS) COLD_START_HANG_MS else HANG_MS)
}

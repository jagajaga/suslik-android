/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import me.jagajaga.suslik.core.SusPair
import org.drinkless.tdlib.TdApi
import java.util.Locale

/** What the sign-in screen tells the owner when pairing with a setup code fails. feature: auth.pair */
fun pairErrorText(error: TdApi.Error, host: String): String {
  val failure = SusPair.failureOf(error) ?: return error.message
  return when (failure) {
    SusPair.Failure.INVALID -> SusStrings.get(SusStrings.PAIR_INVALID)
    SusPair.Failure.RATE_LIMITED -> {
      val minutes = maxOf(1L, (SusPair.retryAfterOf(error) + 59) / 60)
      String.format(Locale.getDefault(), SusStrings.get(SusStrings.PAIR_RATE_LIMITED), minutes)
    }
    SusPair.Failure.OFFLINE -> String.format(SusStrings.get(SusStrings.PAIR_OFFLINE), host)
    SusPair.Failure.UNSUPPORTED -> String.format(SusStrings.get(SusStrings.PAIR_UNSUPPORTED), host)
    SusPair.Failure.SERVER -> String.format(Locale.getDefault(), SusStrings.get(SusStrings.PAIR_SERVER), host, error.code)
    SusPair.Failure.SIGNED_IN -> String.format(SusStrings.get(SusStrings.PAIR_SIGNED_IN), host)
  }
}

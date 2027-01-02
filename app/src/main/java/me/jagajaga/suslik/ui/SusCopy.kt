/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

/**
 * What copying a message's text gives (core/RichText.copy): a table that is all in it as Markdown, anything else as it
 * reads. Used by the message menu's Copy and by in-bubble text selection.
 */
object SusCopy {
  @JvmStatic
  fun of(text: org.drinkless.tdlib.TdApi.FormattedText, start: Int, end: Int): String {
    val out = me.jagajaga.suslik.core.RichText.copy(text, start, end)
    if (me.jagajaga.suslik.settings.SusDemo.isActive) {
      android.util.Log.i("Suslik", "copied ${out.length} chars: " + out.replace("\n", "\\n").take(400)) // demo only: smoke "tables"
    }
    return out
  }
}

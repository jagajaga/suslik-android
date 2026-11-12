/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

/**
 * What copying shown message text gives (core/Markdown.copyText): a code line cut with "…" copies whole, a table shown
 * as stacked rows copies as its markdown table, the "⤢ Full width" / "⤢ Open table" links copy as nothing. Used by the
 * message menu's Copy and by in-bubble text selection (2026-11-12).
 */
object SusCopy {
  @JvmStatic
  fun of(chatId: Long, messageId: Long, shown: String, start: Int, end: Int): String {
    val source = if (shown.contains('…') || shown.contains(me.jagajaga.suslik.core.Markdown.OPEN_TABLE)) {
      me.jagajaga.suslik.core.SusEngine.sourceText(chatId, messageId)
    } else null
    val out = me.jagajaga.suslik.core.Markdown.copyText(source, shown, start, end)
    if (me.jagajaga.suslik.settings.SusDemo.isActive) {
      android.util.Log.i("Suslik", "copied ${out.length} chars: " + out.replace("\n", "\\n").take(400)) // demo only: smoke "tables"
    }
    return out
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import me.jagajaga.suslik.settings.tr

/**
 * A recording's picture: the emoji the server's summary chose for it (meeting-sync's `emoji`, the summary model picks
 * it), else the demo's own, else 🎙, on one of Telegram X's accent colours, the same for the list row, the recording's
 * header and search. Stable: the accent is a hash of the emoji (of the id while there is none).
 */
object MeetingLook {
  /** Telegram X's accent ids 0..6 (red, orange, violet, green, cyan, blue, pink). */
  private const val ACCENTS = 7
  const val DEFAULT = "🎙"

  fun of(emoji: String?, id: String): Pair<String, Int> {
    val e = emoji?.trim()?.ifEmpty { null } ?: MeetingsDemo.emoji(id)
    return (e ?: DEFAULT) to Math.floorMod((e ?: id).hashCode(), ACCENTS)
  }

  fun of(r: MeetingData.Recording): Pair<String, Int> = of(r.emoji, r.id)

  /** What a row says while the server still works on the recording. */
  fun status(r: MeetingData.Recording): String = when {
    r.status == "failed" || r.status == "error" -> tr("Processing failed", "Не удалось обработать")
    !r.done -> when (r.stage) {
      "transcribing" -> tr("Transcribing…", "Расшифровка…")
      "voices", "speakers" -> tr("Recognising voices…", "Распознаём голоса…")
      "summarizing" -> tr("Summarising…", "Пишем сводку…")
      else -> tr("Processing…", "Обработка…")
    }
    else -> r.place ?: r.event ?: ""
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import me.jagajaga.suslik.core.LocalChats
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.TdFactory
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI

/**
 * A recording's transcript as a Telegram X chat: the engine keeps it as a read-only local chat (see LocalChats), so
 * Telegram X's own message screen renders it — speakers are senders with avatars and name colours, the owner's lines
 * are outgoing bubbles, and selection, copy and share work as in any chat. Tapping a line seeks the audio.
 */
// feature: meetings.transcript
object SusTranscript {
  private val seekers = HashMap<Long, (Int) -> Unit>()
  private val senders = HashMap<Long, (Int) -> Unit>()

  /** Telegram X accent id for a speaker: the same person always gets the same colour (here, in People and the sheet). */
  fun accent(name: String): Int = Math.floorMod(name.hashCode(), 7)

  /** A voice nobody named yet: the theme's neutral avatar colour (avatarInactive), names stay link-blue. */
  const val UNNAMED_ACCENT = org.thunderdog.challegram.telegram.TdlibAccentColor.InternalId.NEUTRAL

  fun unnamedColor(): org.thunderdog.challegram.telegram.TdlibAccentColor =
    org.thunderdog.challegram.telegram.TdlibAccentColor(UNNAMED_ACCENT)

  /** A voice nobody named yet. */
  fun unnamed(s: MeetingData.Speaker): Boolean = !s.owner && !s.named

  fun speakerName(s: MeetingData.Speaker): String =
    if (unnamed(s)) "${s.label} · " + "Who is this?" else s.label

  /** Builds (or refreshes) the transcript chat; [then] gets it on the main thread. */
  fun put(tdlib: Tdlib, d: MeetingData.Detail, then: (TdApi.Chat?) -> Unit) {
    val speakers = d.speakers.map { s ->
      LocalChats.Speaker(s.speaker, speakerName(s), if (unnamed(s)) UNNAMED_ACCENT else accent(s.label), s.owner, if (unnamed(s)) "?" else null)
    }.toTypedArray()
    val lines = d.turns.map { LocalChats.Line(it.speaker, it.start, it.text) }.toTypedArray()
    val base = (d.start ?: 0L) / 1000L
    tdlib.client().send(SusFunctions.PutLocalChat("meeting:" + d.id, d.title, base, speakers, lines)) { r ->
      UI.post { then(r as? TdApi.Chat) }
    }
  }

  fun messageId(index: Int): Long = (index.toLong() + 1) shl TdFactory.MESSAGE_ID_SHIFT

  fun lineIndex(messageId: Long): Int = (messageId shr TdFactory.MESSAGE_ID_SHIFT).toInt() - 1

  /** [onLine] gets a tapped line's index, [onSender] the index of a line whose speaker was tapped (avatar or name). */
  fun bind(chatId: Long, onLine: (Int) -> Unit, onSender: (Int) -> Unit) {
    seekers[chatId] = onLine
    senders[chatId] = onSender
  }

  fun unbind(chatId: Long) {
    seekers.remove(chatId)
    senders.remove(chatId)
  }

  /** From Telegram X's TGMessage: a tap on a transcript speaker's avatar or name. */
  // feature: people.voices.tap_speaker
  @JvmStatic
  fun onSenderClick(message: TdApi.Message?): Boolean {
    val m = message ?: return false
    val open = senders[m.chatId] ?: return false
    open(lineIndex(m.id))
    return true
  }

  /** From Telegram X's MessageView: a tap on a transcript line plays the audio from there. */
  @JvmStatic
  fun onLineClick(message: TdApi.Message?): Boolean {
    val m = message ?: return false
    val seek = seekers[m.chatId] ?: return false
    seek(lineIndex(m.id))
    return true
  }

  /**
   * Reply to transcript lines: the transcript has no composer, so the quote goes to the composer of the chat that
   * discusses this meeting (opened or made by the gateway).
   */
  @JvmStatic
  fun replyInChat(c: org.thunderdog.challegram.ui.MessagesController, quote: String) {
    val page = c.parentOrSelf as? SusRecordingController ?: return
    val activity = c.context()
    SusMeetings.discuss(activity, listOf(page.recordingId)) {}
    fun tryInsert(attempt: Int) {
      val top = activity.navigation()?.currentStackItem as? org.thunderdog.challegram.ui.MessagesController
      if (top != null && top !== c && !LocalChats.isLocal(top.chatId)) top.suslikInsertQuote(quote)
      else if (attempt < 20) UI.post({ tryInsert(attempt + 1) }, 250)
    }
    UI.post({ tryInsert(0) }, 500)
  }
}

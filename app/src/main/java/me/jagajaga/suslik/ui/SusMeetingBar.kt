/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import me.jagajaga.meetingsync.Display
import me.jagajaga.meetingsync.Prefs
import me.jagajaga.meetingsync.RemoteRecording
import me.jagajaga.meetingsync.ServerApi
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.concurrent.thread

/**
 * A chat made with "Discuss in a chat" (design 18): Telegram X's pinned-message bar under the header says which
 * meeting it is about ("Meeting · Oct 29 · 25:18 — Tap to open the recording, transcript and notes"), with a waveform
 * on the right; tapping either opens the recording. A chat about several meetings ("3 meetings · Oct 29") asks which.
 * A chat made from other chats ("Chat about these" in the chat list) shows them the same way: "From 3 chats", and a
 * tap lists them to open one.
 */
// feature: chat.meeting_context
object SusMeetingBar {
  /** Not a real message: the bar's entry. */
  private const val MESSAGE_ID = 1L shl 52

  private val recordingOf = HashMap<Long, String>()
  private val cache = HashMap<String, RemoteRecording>()

  @JvmStatic
  fun attach(c: MessagesController, chatId: Long) {
    val ids = SusEngine.chatMeetings(chatId)
    if (ids.isEmpty()) {
      val sources = SusEngine.chatSources(chatId)
      if (sources.isEmpty()) {
        c.suslikShowMeetingBar(null, "")
        return
      }
      // One source: a chat continued from it ("Continued in new chat", feature chats.new_thread), named in the bar.
      val head = if (sources.size == 1) tr("Continued from", "Продолжение чата") else sourcesTitle(sources.size)
      val one = if (sources.size == 1) c.tdlib().chatTitle(sources[0]) else null
      c.suslikShowMeetingBar(sourcesMessage(chatId, one), head, org.thunderdog.challegram.R.drawable.baseline_forum_24)
      if (SusDemo.isActive) android.util.Log.i("Suslik", "sources bar: $head (${sources.joinToString(",")})")
      c.addOneShotFocusListener {
        UI.post({ if (!c.isDestroyed && c.chatId == chatId) c.suslikShowMeetingBar(sourcesMessage(chatId, one), head, org.thunderdog.challegram.R.drawable.baseline_forum_24) }, 150)
      }
      return
    }
    val id = ids[0]
    recordingOf[chatId] = id
    fun show(r: RemoteRecording?) {
      if (c.isDestroyed || c.chatId != chatId) return
      c.suslikShowMeetingBar(message(chatId), title(r, ids.size))
      // The chat's opening may reset its top bars after this: show it again once the chat is on screen.
      c.addOneShotFocusListener {
        UI.post({ if (!c.isDestroyed && c.chatId == chatId) c.suslikShowMeetingBar(message(chatId), title(r, ids.size)) }, 150)
      }
    }
    val known = cache[id] ?: if (SusDemo.isActive) me.jagajaga.suslik.notes.NotesDemo.personMeetings("p_blake").firstOrNull { it.id == id } else null
    show(known)
    if (known != null || SusDemo.isActive) return
    val app = c.context().applicationContext
    thread(name = "suslik-meeting-bar", isDaemon = true) {
      val r = runCatching { Prefs(app).let { ServerApi(it.server, it.token, ServerApi.screenReads) }.job(id) }.getOrNull() ?: return@thread
      cache[id] = r
      UI.post { show(r) }
    }
  }

  /** "Meeting · Oct 29 · 25:18", or "3 meetings" (their days differ; the first message lists them). */
  fun title(r: RemoteRecording?, count: Int): String {
    val day = if (count > 1) null else r?.meetingStart?.let { iso ->
      runCatching { SimpleDateFormat(me.jagajaga.suslik.settings.datePattern("MMMd"), Locale.getDefault()).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso.take(10))!!) }.getOrNull()
    }
    val head = if (count > 1) (if (Locale.getDefault().language == "ru") "Встреч: $count" else "$count meetings") else tr("Meeting", "Встреча")
    return listOfNotNull(head, day, if (count == 1) r?.durationS?.let { Display.duration(it) }?.ifEmpty { null } else null).joinToString(" · ")
  }

  /** "From 3 chats" / «Из 3 чатов». */
  fun sourcesTitle(count: Int): String = if (count == 1) tr("From 1 chat", "Из 1 чата") else tr("From $count chats", "Из $count чатов")

  private fun sourcesMessage(chatId: Long, oneTitle: String?) = TdApi.Message().apply {
    id = MESSAGE_ID
    this.chatId = chatId
    senderId = TdApi.MessageSenderUser(chatId)
    date = (System.currentTimeMillis() / 1000).toInt()
    canBeSaved = true
    content = TdApi.MessageText(TdApi.FormattedText(oneTitle?.takeIf { it.isNotEmpty() } ?: tr("Tap to open one of them", "Нажмите, чтобы открыть один из них"), arrayOf()), null, null)
  }

  private fun message(chatId: Long) = TdApi.Message().apply {
    id = MESSAGE_ID
    this.chatId = chatId
    senderId = TdApi.MessageSenderUser(chatId) // the bot of this chat
    date = (System.currentTimeMillis() / 1000).toInt()
    canBeSaved = true // not protected content: screenshots stay allowed
    content = TdApi.MessageText(TdApi.FormattedText(if (SusEngine.chatMeetings(chatId).size > 1) tr("Tap to open one of the recordings", "Нажмите, чтобы открыть одну из записей")
      else tr("Tap to open the recording, transcript and notes", "Нажмите, чтобы открыть запись, расшифровку и заметки"), arrayOf()), null, null)
  }

  /** The bar was tapped: true when it was ours (the recording opens). */
  @JvmStatic
  fun onClick(c: MessagesController, message: TdApi.Message): Boolean {
    if (message.id != MESSAGE_ID) return false
    val sources = SusEngine.chatSources(message.chatId)
    if (sources.size == 1 && SusEngine.chatMeetings(message.chatId).isEmpty()) {
      // Continued from one chat: it opens, and Back returns here.
      // feature: chats.new_thread
      c.tdlib().ui().openChat(c, sources[0], org.thunderdog.challegram.telegram.TdlibUi.ChatOpenParameters().keepStack())
      return true
    }
    if (sources.isNotEmpty() && SusEngine.chatMeetings(message.chatId).isEmpty()) {
      // A chat made from other chats: pick one to open, in the order they are in the chat's context.
      val options = IntArray(sources.size) { it + 1 }
      c.showOptions(sourcesTitle(sources.size), options, sources.map { c.tdlib().chatTitle(it) }.toTypedArray(), null, null) { _, picked ->
        sources.getOrNull(picked - 1)?.let { c.tdlib().ui().openChat(c, it, null) }
        true
      }
      return true
    }
    val ids = SusEngine.chatMeetings(message.chatId)
    val open = { id: String -> (c.context() as? MainActivity)?.let { SusLinks.route(it, SusLink.meeting(id)) } }
    if (ids.size > 1) {
      // A chat about several meetings: pick which recording to open, in the order they are in the chat's context.
      me.jagajaga.suslik.meetings.MeetingData.get("/v1/recordings?limit=500") { o, _ ->
        if (c.isDestroyed) return@get
        val titles = o?.let { me.jagajaga.suslik.meetings.MeetingData.parseList(it) }.orEmpty().associate { it.id to (it.title ?: it.filename) }
        val options = IntArray(ids.size) { it + 1 }
        c.showOptions(tr("Open a recording", "Открыть запись"), options, ids.map { titles[it] ?: it }.toTypedArray(), null, null) { _, picked ->
          ids.getOrNull(picked - 1)?.let(open)
          true
        }
      }
      return true
    }
    val id = recordingOf[message.chatId] ?: ids.firstOrNull() ?: return true
    open(id)
    return true
  }
}

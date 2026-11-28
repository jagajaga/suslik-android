/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.TdFactory
import me.jagajaga.suslik.settings.SusDemo
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.component.chat.MessageView
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController

/**
 * "Continue in new chat"'s demo pages for the emulator captures (suslik://settings/demo-newthread-…; the demo server's
 * side is sus DemoNewThread): the message menu with the item, a chat continued (the new chat with its digest), the
 * old chat with its "→ Continued in" line, "Trip to Varmond" continued (its automation asked about), the offline
 * refusal, and the demo's start again. Nothing here runs outside the offline demo.
 */
// feature: chats.new_thread
object NewThreadDemo {
  /** The message the pages continue from: "Anything I need to do before Tuesday?" in Varmond, the first in Week plan. */
  private const val VARMOND_FROM = 15L
  private const val WEEK_FROM = 1L

  private fun chatIdByTitle(activity: MainActivity, title: String): Long {
    val tdlib = activity.currentTdlib()
    for (id in 101L..260L) if (tdlib.chat(id)?.title == title) return id
    return 0L
  }

  fun open(activity: MainActivity, page: String): Boolean {
    if (!SusDemo.isActive || !page.startsWith("demo-newthread-")) return false
    when (page) {
      // The demo's start: made chats and their lines gone, automations back, the network up.
      "demo-newthread-reset" -> {
        SusDemo.setNet(activity.applicationContext, "normal")
        activity.currentTdlib().client().send(SusFunctions.Api("POST", "/api/v1/chats/continue/demo-reset", "{}")) { }
      }
      // Long-press menu of a Varmond message (the newest on screen when that one is scrolled away): "Continue in new
      // chat" among Reply, Forward, Star.
      "demo-newthread-menu" -> inChat(activity, "Trip to Varmond", VARMOND_FROM) { _, view, _ -> view?.suslikOpenMenu() }
      // Week plan continued: the new chat opens with the digest.
      "demo-newthread-week" -> inChat(activity, "Week plan", WEEK_FROM) { c, _, m -> SusNewThread.start(c, m) }
      // The same, then Back: the old chat with "→ Continued in …".
      "demo-newthread-source" -> inChat(activity, "Week plan", WEEK_FROM) { c, _, m ->
        SusNewThread.start(c, m)
        UI.post({
          val top = activity.navigation().currentStackItem as? MessagesController
          if (top != null && top !== c) top.navigateBack()
        }, 1800)
      }
      // Varmond continued: its check-in reminder can move ("Move it to the new chat?"), the price watch stays.
      "demo-newthread-varmond" -> inChat(activity, "Trip to Varmond", VARMOND_FROM) { c, _, m -> SusNewThread.start(c, m) }
      // Offline: the tap says it needs the server; the network comes back once the words are on screen.
      "demo-newthread-offline" -> {
        SusDemo.setNet(activity.applicationContext, "offline")
        inChat(activity, "Week plan", WEEK_FROM) { c, _, m ->
          SusNewThread.start(c, m)
          UI.post({ SusDemo.setNet(activity.applicationContext, "normal") }, 5000)
        }
      }
      else -> return false
    }
    return true
  }

  /**
   * Opens the chat, then (once it shows) runs [then] with its screen, the message's view (else the newest message's
   * view on screen; null when none) and the message.
   */
  private fun inChat(activity: MainActivity, title: String, gatewayId: Long, then: (MessagesController, MessageView?, TdApi.Message) -> Unit) {
    val chatId = chatIdByTitle(activity, title).takeIf { it != 0L } ?: return
    activity.suslikOpenChat(chatId, 0)
    val tdId = TdFactory.toTdMessageId(gatewayId)
    UI.post({
      val c = activity.navigation().currentStackItem as? MessagesController ?: return@post
      if (c.chatId != chatId) return@post
      var view: MessageView? = null
      var newest: MessageView? = null
      val lm = c.manager.layoutManager
      for (i in 0 until lm.childCount) {
        val v = lm.getChildAt(i)
        val mv = v as? MessageView
          ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).map { g.getChildAt(it) }.filterIsInstance<MessageView>().firstOrNull() }
        if (mv?.message?.allMessages?.any { it.id == tdId } == true) view = mv
        if (mv?.message != null && (newest == null || mv.message.id > newest.message.id)) newest = mv
      }
      val shown = view?.message?.allMessages?.firstOrNull { it.id == tdId }
      if (shown != null) {
        then(c, view, shown)
        return@post
      }
      c.tdlib().client().send(TdApi.GetMessage(chatId, tdId)) { r ->
        if (r is TdApi.Message) UI.post { if (!c.isDestroyed) then(c, newest, r) }
      }
    }, 1500)
  }
}

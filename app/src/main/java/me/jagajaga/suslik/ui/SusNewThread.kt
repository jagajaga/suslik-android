/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.widget.Toast
import me.jagajaga.suslik.cache.SusNet
import me.jagajaga.suslik.core.DiscussRequest
import me.jagajaga.suslik.core.NewThread
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController

/**
 * "Continue in new chat" on a message (core/NewThread; gateway POST /api/v1/chats/:id/continue): the server makes a
 * chat in the same folders that starts with a digest of this message and what follows, links it back, and the new
 * chat opens (Back returns to the old one, which now says "→ Continued in …"). Automations that report to the old chat
 * are asked about one by one, Move or Keep in the old chat, and move only on Move; the ones that cannot move get one
 * short note. It needs the server: offline it says so and nothing waits. One request at a time, idempotent on its key.
 */
// feature: chats.new_thread
object SusNewThread {
  private val request = DiscussRequest()

  private fun ru() = java.util.Locale.getDefault().language == "ru"

  @JvmStatic
  fun label(): String = tr("Continue in new chat", "Продолжить в новом чате")

  @JvmStatic
  fun start(c: MessagesController, message: TdApi.Message) {
    if (!SusNet.online()) {
      android.util.Log.i("Suslik", "new thread: offline, refused")
      UI.showToast(NewThread.offline(ru()), Toast.LENGTH_LONG)
      return
    }
    val key = request.start() ?: return
    val ru = ru()
    UI.showToast(tr("Starting a new chat…", "Создаю новый чат…"), Toast.LENGTH_SHORT)
    android.util.Log.i("Suslik", "new thread: chat ${message.chatId} from message ${message.id}")
    c.tdlib().client().send(SusFunctions.ContinueChat(message.chatId, message.id, ru, key)) { r ->
      UI.post {
        request.finish(key)
        if (r !is TdApi.Text) {
          val e = r as? TdApi.Error
          android.util.Log.i("Suslik", "new thread: refused ${e?.code} ${e?.message}")
          UI.showToast(NewThread.failure(e?.code ?: 0, e?.message, SusNet.online(), NewThread.offline(ru)), Toast.LENGTH_LONG)
          return@post
        }
        val res = NewThread.parse(r.text) ?: return@post
        android.util.Log.i("Suslik", "new thread: made ${res.chatId}${if (res.reused) " (again)" else ""}, ${res.automations.size} automations")
        if (c.isDestroyed) return@post
        // Over the old chat, which stays under it: Back returns there (to its "→ Continued in" line).
        c.tdlib().ui().openChat(c, res.chatId, org.thunderdog.challegram.telegram.TdlibUi.ChatOpenParameters().keepStack())
        val plan = NewThread.plan(res.automations, ru)
        if (plan.isEmpty) return@post
        // Over the new chat, once it is on screen.
        UI.post({
          val top = c.context().navigation()?.currentStackItem as? MessagesController
          val host: ViewController<*> = if (top != null && top.chatId == res.chatId) top else c
          if (!host.isDestroyed) automations(host, res, plan, 0, ru)
        }, 700)
      }
    }
  }

  /** The [index]th movable automation's question (the note for the others with the first); then the next. */
  private fun automations(c: ViewController<*>, res: NewThread.Result, plan: NewThread.Plan, index: Int, ru: Boolean) {
    if (index >= plan.ask.size) {
      if (index == 0 && plan.note.isNotEmpty()) UI.showToast(plan.note, Toast.LENGTH_LONG)
      return
    }
    val a = plan.ask[index]
    android.util.Log.i("Suslik", "new thread: asking about automation ${a.id}")
    c.showOptions(NewThread.dialogText(plan, index, ru), intArrayOf(R.id.btn_suslikNewThreadMove, R.id.btn_suslikNewThreadKeep),
      arrayOf(tr("Move", "Перенести"), tr("Keep in the old chat", "Оставить в старом чате")),
      intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
      intArrayOf(R.drawable.baseline_arrow_forward_24, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_suslikNewThreadMove) move(c, res, a, ru) { automations(c, res, plan, index + 1, ru) }
      else UI.post { if (!c.isDestroyed) automations(c, res, plan, index + 1, ru) }
      true
    }
  }

  /** Move: only this automation, to the new chat; the server's words when it refuses. */
  private fun move(c: ViewController<*>, res: NewThread.Result, a: NewThread.Automation, ru: Boolean, then: () -> Unit) {
    if (!SusNet.online()) {
      UI.showToast(NewThread.offlineMove(ru), Toast.LENGTH_LONG)
      return
    }
    val f = SusFunctions.Api("POST", NewThread.automationsPath(res.sourceChatId), NewThread.moveBody(res.chatId, listOf(a.id)), true)
    f.idempotencyKey = java.util.UUID.randomUUID().toString()
    c.tdlib().client().send(f) { r ->
      UI.post {
        when (r) {
          is TdApi.Text -> {
            android.util.Log.i("Suslik", "new thread: moved automation ${a.id}")
            UI.showToast(NewThread.movedText(NewThread.moved(r.text).ifEmpty { listOf(a.name) }, ru), Toast.LENGTH_SHORT)
          }
          is TdApi.Error -> {
            android.util.Log.i("Suslik", "new thread: move refused ${r.code} ${r.message}")
            UI.showToast(NewThread.failure(r.code, r.message, SusNet.online(), NewThread.offlineMove(ru)), Toast.LENGTH_LONG)
          }
          else -> Unit
        }
        if (!c.isDestroyed) then()
      }
    }
  }
}

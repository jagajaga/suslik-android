/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.widget.Toast
import me.jagajaga.suslik.core.ChatMerge
import me.jagajaga.suslik.core.DiscussRequest
import me.jagajaga.suslik.core.SusFunctions
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI

/**
 * "Chat about these" on chats selected in the chat list (owner: "select multiple chats and create a mega
 * chat — with context from all the selected ones"): the gateway makes a chat whose context is their conversations
 * (POST /api/v1/chats/merge); it opens once the engine has it. One request at a time, idempotent on its client key.
 */
// feature: chats.merge
object SusChatMerge {
  private val request = DiscussRequest()

  // feature: chats.multiselect
  @JvmStatic
  fun start(c: ViewController<*>, chatIds: LongArray, done: Runnable) {
    if (!ChatMerge.allowed(chatIds.size)) {
      UI.showToast("Pick 2 to 10 chats", Toast.LENGTH_SHORT)
      return
    }
    val key = request.start() ?: return
    val body = JSONObject().put("chatIds", JSONArray(chatIds.toList())).put("lang", "en").put("clientKey", key).toString()
    UI.showToast("Gathering the chats…", Toast.LENGTH_SHORT)
    val client = c.tdlib().client()
    client.send(SusFunctions.Api("POST", "/api/v1/chats/merge", body)) { r ->
      if (r !is TdApi.Text) {
        request.finish(key)
        UI.post { UI.showToast(me.jagajaga.suslik.core.PlainReason.of(r, null), Toast.LENGTH_LONG) }
        return@send
      }
      val chatId = JSONObject(r.text).optLong("id")
      android.util.Log.i("Suslik", "chat merge: made $chatId from ${chatIds.joinToString(",")}")
      awaitChat(client, chatId, 0) {
        request.finish(key)
        UI.post {
          done.run()
          // After the selection bar has gone, so its closing does not take the new chat with it.
          UI.post({ if (!c.isDestroyed) c.tdlib().ui().openChat(c, chatId, null) }, 300)
        }
      }
    }
  }

  /** The chat arrives over the live stream; ask a few times rather than open a chat the engine lacks. */
  private fun awaitChat(client: org.drinkless.tdlib.Client, chatId: Long, attempt: Int, then: () -> Unit) {
    client.send(TdApi.GetChat(chatId)) { r ->
      if (r is TdApi.Chat || attempt >= 15) then()
      else UI.post({ awaitChat(client, chatId, attempt + 1, then) }, 200)
    }
  }
}

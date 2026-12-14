/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.widget.Toast
import me.jagajaga.suslik.cache.SusNet
import me.jagajaga.suslik.core.AddonChat
import me.jagajaga.suslik.core.SusFunctions
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.TdlibUi
import org.thunderdog.challegram.tool.UI

/**
 * "Add your add-on" under Connections ▸ Your add-ons (core/AddonChat; gateway POST /api/v1/addons/chat): the server
 * makes a new chat and greets him in it, and it opens as any chat does, over the page it was asked from (Back returns
 * there). The greeting is the server's. A refusal is the server's words; offline nothing is sent. One request at a
 * time, with a key made per tap (a tap sent twice makes one chat).
 */
// feature: addons.create_chat
object SusAddonChat {
  /** A request on its way: a second tap waits for it. */
  private var going = false

  @JvmStatic
  fun start(c: ViewController<*>) {
    if (going) return
    if (!SusNet.online()) {
      UI.showToast(AddonChat.offline(), Toast.LENGTH_LONG)
      return
    }
    going = true
    android.util.Log.i("Suslik", "addon chat: asked")
    c.tdlib().client().send(SusFunctions.CreateAddonChat(java.util.UUID.randomUUID().toString())) { r ->
      UI.post {
        going = false
        if (r !is TdApi.Text) {
          val e = r as? TdApi.Error
          android.util.Log.i("Suslik", "addon chat: refused ${e?.code}")
          UI.showToast(AddonChat.failure(e?.code ?: 0, e?.message, SusNet.online()), Toast.LENGTH_LONG)
          return@post
        }
        val id = AddonChat.chatId(r.text)
        android.util.Log.i("Suslik", "addon chat: made $id")
        if (id == 0L || c.isDestroyed) return@post
        c.tdlib().ui().openChat(c, id, TdlibUi.ChatOpenParameters().keepStack())
      }
    }
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.net.Uri
import android.widget.Toast
import me.jagajaga.suslik.core.SusFunctions
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.TdlibUi
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController

/**
 * Files and text shared from another app: the share picker's "New chat" row (ShareController.Args.setSuslikNewChat)
 * makes a chat, a tap on a chat (setSuslikOpenChat) picks one, and either opens with the files attached in the composer
 * and the text in the field, nothing sent: the owner looks it over and sends it himself as one message, as on the Mac
 * (Dock drop, Open With).
 */
// feature: share_in
object SusShareIn {
  /** What [MessagesController.shareItem] puts into the composer of the chat it opens. */
  class Item(@JvmField val uris: List<Uri>, @JvmField val text: String?)

  @JvmStatic
  fun toNewChat(context: ViewController<*>, uris: List<Uri>, text: String?) {
    val tdlib = context.tdlib()
    tdlib.client().send(SusFunctions.CreateChat("")) { result ->
      when (result) {
        is TdApi.Chat -> UI.post { toChat(context, result.id, uris, text) }
        is TdApi.Error -> UI.post { UI.showToast(me.jagajaga.suslik.core.PlainReason.of(result, null), Toast.LENGTH_LONG) }
        else -> {}
      }
    }
  }

  /**
   * The chat [chatId] opened with the shared files in its composer and the text in its field, nothing sent (the share
   * sheet's tap on a chat, ShareController.Args.setSuslikOpenChat): his Send makes them one message, one turn for the bot.
   */
  @JvmStatic
  fun toChat(context: ViewController<*>, chatId: Long, uris: List<Uri>, text: String?) {
    if (context.isDestroyed) return
    val own = context.context().packageName
    // Never attach this app's own files on behalf of the app that shared them.
    val files = uris.filter { it.authority?.startsWith(own) != true }
    val params = TdlibUi.ChatOpenParameters()
    if (files.isNotEmpty()) params.shareItem(Item(files, text))
    if (!text.isNullOrBlank()) params.fillDraft(TdApi.FormattedText(text, emptyArray()))
    context.tdlib().ui().openChat(context, chatId, params)
  }

  /** Called by the opened chat (MessagesController.shareItem). */
  @JvmStatic
  fun attach(c: MessagesController, item: Item) {
    if (item.uris.isNotEmpty()) SusPaste.attachFiles(c, item.uris)
  }
}

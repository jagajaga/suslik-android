/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.widget.Toast
import me.jagajaga.suslik.core.FolderReview
import me.jagajaga.suslik.core.SusFolders
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI

/**
 * The AI's folder suggestions (gateway src/folders.js): a new folder, chats to add, two folders to merge. From the chat
 * list's banner or a folder tab's long-press menu: their list opens ([SusFolderSuggestionsController]: one row per
 * chat, a tap reviews it in its chat, a long press selects several). A dismissed one never comes back; what is
 * accepted arrives on every device as the folders' live update.
 */
// feature: chats.folders.suggestions.review
object SusFolderSuggestions {
  @JvmStatic
  fun show(c: ViewController<*>) {
    c.tdlib().client().send(SusFunctions.Api("GET", "/api/v1/folders", null)) { r ->
      UI.post {
        if (c.isDestroyed) return@post
        val view = (r as? TdApi.Text)?.let { SusFolders.parse(it.text) }
        if (view == null || FolderReview.items(view.suggestions).isEmpty()) {
          UI.showToast(tr("No folder suggestions right now", "Сейчас предложений нет"), Toast.LENGTH_SHORT)
          return@post
        }
        c.navigateTo(SusFolderSuggestionsController(c.context(), c.tdlib(), view))
      }
    }
  }

  @JvmStatic
  fun rebuild(c: ViewController<*>) {
    c.tdlib().client().send(SusFunctions.Api("POST", "/api/v1/folders/rebuild", "{}")) { r ->
      UI.post {
        UI.showToast(if (r is TdApi.Error) r.message else tr("Sorting your chats into folders; they update in a minute", "Раскладываю чаты по папкам, обновится через минуту"), Toast.LENGTH_LONG)
      }
    }
  }
}

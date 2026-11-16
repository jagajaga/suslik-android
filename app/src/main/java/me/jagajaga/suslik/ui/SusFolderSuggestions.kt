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
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI

/**
 * The AI's folder suggestions (gateway src/folders.js): a new folder, chats to add, two folders to merge. From the chat
 * list's banner or a folder tab's long-press menu: one row per chat (core/FolderReview; Find Similar's first), a tap
 * opens that chat to decide it (ui/SusFolderReview), and the next one opens after. A dismissed one never comes back;
 * what is accepted arrives on every device as the folders' live update.
 */
// feature: chats.folders.suggestions.review
object SusFolderSuggestions {
  @JvmStatic
  fun show(c: ViewController<*>) {
    c.tdlib().client().send(SusFunctions.Api("GET", "/api/v1/folders", null)) { r ->
      UI.post {
        if (c.isDestroyed) return@post
        val view = (r as? TdApi.Text)?.let { SusFolders.parse(it.text) }
        val list = if (view != null) FolderReview.items(view.suggestions) else emptyList()
        if (view == null || list.isEmpty()) {
          UI.showToast(tr("No folder suggestions right now", "Сейчас предложений нет"), Toast.LENGTH_SHORT)
          return@post
        }
        val ids = IntArray(list.size) { it + 1 }
        val titles = Array(list.size) { i -> line(c, view, list[i]) }
        val icons = IntArray(list.size) { i -> if (list[i].chatId != 0L) R.drawable.baseline_star_24 else R.drawable.baseline_folder_24 }
        c.showOptions(tr("Folder suggestions", "Предложения по папкам"), ids, titles, null, icons) { _, id ->
          list.getOrNull(id - 1)?.let { SusFolderReview.start(c, list, view, it) }
          true
        }
        android.util.Log.i("Suslik", "folder suggestions shown: ${list.size}")
      }
    }
  }

  /** "Trip to Varmond → 💻 Work", "Trip to Varmond +2 → new ✈️ Trips", or the server's text for a merge. */
  private fun line(c: ViewController<*>, view: SusFolders.View, item: FolderReview.Item): String {
    if (item.chatId == 0L) return item.suggestion.text
    val chat = item.chatTitle.ifEmpty { c.tdlib().chatTitle(item.chatId) }
    val folder = FolderReview.folderName(view, item)
    if (!item.isCreate()) return "$chat → $folder"
    val more = item.suggestion.chatIds.size - 1
    return (if (more > 0) "$chat +$more" else chat) + " → " + tr("new %s", "новая %s").format(folder)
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

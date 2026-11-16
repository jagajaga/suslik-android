/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.widget.Toast
import me.jagajaga.suslik.core.SusFolders
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI

/**
 * The AI's folder suggestions (gateway src/folders.js): a new folder, chats to add, two folders to merge. From a folder
 * tab's long-press menu: the list in Telegram X's option sheet, each with Accept / Dismiss. A dismissed one never comes
 * back; what is accepted arrives on every device as the folders' live update.
 */
// feature: chats.folders.suggestions.review
object SusFolderSuggestions {
  @JvmStatic
  fun show(c: ViewController<*>) {
    c.tdlib().client().send(SusFunctions.Api("GET", "/api/v1/folders", null)) { r ->
      UI.post {
        if (c.isDestroyed) return@post
        val view = (r as? TdApi.Text)?.let { SusFolders.parse(it.text) }
        val list = view?.suggestions.orEmpty()
        if (list.isEmpty()) {
          UI.showToast(tr("No folder suggestions right now", "Сейчас предложений нет"), Toast.LENGTH_SHORT)
          return@post
        }
        val ids = IntArray(list.size) { it + 1 }
        val titles = Array(list.size) { i -> line(c, list[i]) }
        val icons = IntArray(list.size) { R.drawable.baseline_star_24 }
        c.showOptions(tr("Folder suggestions", "Предложения по папкам"), ids, titles, null, icons) { _, id ->
          list.getOrNull(id - 1)?.let { decide(c, it) }
          true
        }
        android.util.Log.i("Suslik", "folder suggestions shown: ${list.size}")
      }
    }
  }

  private fun line(c: ViewController<*>, s: SusFolders.Suggestion): String {
    val names = s.chatIds.take(3).joinToString(", ") { c.tdlib().chatTitle(it) }
    val more = if (s.chatIds.size > 3) " …" else ""
    return if (names.isEmpty()) s.text else "${s.text}: $names$more"
  }

  private fun decide(c: ViewController<*>, s: SusFolders.Suggestion) {
    c.showOptions(line(c, s), intArrayOf(R.id.btn_suslikFolderAccept, R.id.btn_suslikFolderDismiss),
      arrayOf(tr("Accept", "Принять"), tr("Dismiss", "Отклонить")), null,
      intArrayOf(R.drawable.baseline_check_24, R.drawable.baseline_close_24)) { _, id ->
      val accept = id == R.id.btn_suslikFolderAccept
      c.tdlib().client().send(SusFunctions.Api("POST", "/api/v1/folders/suggestions/${s.id}/${if (accept) "accept" else "dismiss"}", "{}")) { r ->
        UI.post {
          if (r is TdApi.Error) UI.showToast(r.message, Toast.LENGTH_SHORT)
          else {
            android.util.Log.i("Suslik", "folder suggestion ${if (accept) "accepted" else "dismissed"}: ${s.id}")
            UI.showToast(if (accept) tr("Done", "Готово") else tr("Dismissed", "Отклонено"), Toast.LENGTH_SHORT)
          }
        }
      }
      true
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

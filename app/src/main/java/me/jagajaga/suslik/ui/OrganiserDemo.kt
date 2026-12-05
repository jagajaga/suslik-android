/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.SusOrganiser
import me.jagajaga.suslik.settings.SusDemo
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.tool.UI

/**
 * The chat organiser's demo pages for the emulator captures (suslik://settings/demo-organiser-…; the demo server's
 * side is sus DemoOrganiser): All chats with the preview's pill, the review screen, and All chats after approving with
 * the note's pill. Each starts from the demo's start (nothing archived, nothing hidden). Only in the offline demo.
 */
// feature: chats.organiser
object OrganiserDemo {
  fun open(activity: MainActivity, page: String): Boolean {
    if (!SusDemo.isActive || !page.startsWith("demo-organiser-")) return false
    SusChatOrganiser.install()
    when (page) {
      "demo-organiser-reset" -> reset(activity) { }
      // All chats with "Suslik can archive 4 chats you haven't needed".
      "demo-organiser-pill" -> reset(activity) { allChats(activity, 0) }
      // The review screen, every chat ticked.
      "demo-organiser-review" -> reset(activity) {
        allChats(activity, 0)
        UI.post({ activity.navigation()?.currentStackItem?.let { SusChatOrganiser.openReview(it) } }, 1200)
      }
      // Approved with every chat: All chats with "Archived Golvik weather, … + 2 · Undo".
      "demo-organiser-note" -> reset(activity) {
        activity.currentTdlib().client().send(SusFunctions.Api("POST", SusOrganiser.APPROVE, SusOrganiser.approveBody(emptyList()))) { r ->
          (r as? TdApi.Text)?.let { SusEngine.applyOrganiser(it.text) }
          UI.post { allChats(activity, 0) }
        }
      }
      else -> return false
    }
    return true
  }

  /** The demo server's start, the pill's hidden states forgotten, then [then] on the UI thread. */
  private fun reset(activity: MainActivity, then: () -> Unit) {
    SusFolderSuggestionsBanner.demoForgetOrganiser(activity)
    activity.currentTdlib().client().send(SusFunctions.Api("POST", SusOrganiser.PATH + "/demo-reset", "{}")) { r ->
      (r as? TdApi.Text)?.let { SusEngine.applyOrganiser(it.text) }
      UI.post { then() }
    }
  }

  /** The chat list on its first tab (All chats). */
  private fun allChats(activity: MainActivity, attempt: Int) {
    SusDrawer.openChats(activity)
    val main = activity.navigation()?.currentStackItem as? org.thunderdog.challegram.ui.MainController
    if (main == null || activity.navigation().isAnimating) {
      if (attempt < 10) UI.post({ allChats(activity, attempt + 1) }, 150)
      return
    }
    main.viewPager?.setCurrentItem(0, false)
    SusFolderSuggestionsBanner.refreshLive()
  }
}

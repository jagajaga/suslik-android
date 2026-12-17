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
 * side is sus DemoOrganiser): All chats with the preview's pill, the review screen, All chats the moment Archive is
 * pressed (the 4 chats gone at once, "Archiving 4 chats…"), the job stopping on a failure (3 back, why, Try again), and All chats once it is done with the note's pill; Tidy chats now (the ⋮, its review,
 * a Keep switched on, Archive's Undo line, nothing to tidy) and the Auto-archive levels. Each starts from the demo's
 * start (nothing archived, nothing hidden, level Gentle). Only in the offline demo.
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
      // The review with the folder part on top: 10 folders become 4.
      "demo-organiser-folders" -> reset(activity) { folders(activity, "demo-folders") { SusChatOrganiser.openReview(it) } }
      // Only folders to tidy: the pill, then its review.
      "demo-organiser-folders-pill" -> reset(activity) { folders(activity, "demo-folders-only") { } }
      "demo-organiser-folders-only" -> reset(activity) { folders(activity, "demo-folders-only") { SusChatOrganiser.openReview(it) } }
      // "Tidy folders" pressed on it: All chats with "Folders tidied · Undo".
      "demo-organiser-folders-done" -> reset(activity) {
        folders(activity, "demo-folders-only") { main ->
          SusChatOrganiser.openReview(main)
          UI.post({ (activity.navigation()?.currentStackItem as? SusOrganiserController)?.demoArchive() }, 1500)
        }
      }
      // Archive pressed with every chat ticked, as the review does: All chats with "Archiving 4 chats…" and the
      // progress circle; the demo server holds it there after the first chat.
      "demo-organiser-archiving" -> reset(activity) {
        activity.currentTdlib().client().send(SusFunctions.Api("POST", SusOrganiser.PATH + "/demo-hold", "{}")) {
          UI.post { allChats(activity, 0) { main -> approveAll(main) } }
        }
      }
      // The same, and the server's job stops after the first chat: the other 3 come back to All chats, a message says
      // why, and the pill offers Try again.
      "demo-organiser-failed" -> reset(activity) {
        activity.currentTdlib().client().send(SusFunctions.Api("POST", SusOrganiser.PATH + "/demo-fail", "{}")) {
          UI.post { allChats(activity, 0) { main -> approveAll(main) } }
        }
      }
      // Approved with every chat, the archiving done: All chats with "Archived Golvik weather, … + 2 · Undo".
      "demo-organiser-note" -> reset(activity) { allChats(activity, 0) { main -> approveAll(main) } }
      // feature: chats.tidy_now
      // All chats with its ⋮ open: "Tidy chats now".
      "demo-organiser-tidy-menu" -> reset(activity) { allChats(activity, 0) { main -> UI.post({ main.suslikShowMore() }, 900) } }
      // Tidy chats now pressed: the review titled "Archive 6 chats?", every Keep off.
      "demo-organiser-tidy" -> reset(activity) { allChats(activity, 0) { main -> SusChatOrganiser.tidyNow(main) } }
      // The same with Keep on for the first chat (the reference one): "Archive 5".
      "demo-organiser-tidy-keep" -> reset(activity) {
        allChats(activity, 0) { main ->
          SusChatOrganiser.tidyNow(main)
          UI.post({ (activity.navigation()?.currentStackItem as? SusOrganiserController)?.demoKeepFirst() }, 1500)
        }
      }
      // Archive pressed on it: All chats with "Archived 6 chats · Undo".
      "demo-organiser-tidied" -> reset(activity) {
        allChats(activity, 0) { main ->
          SusChatOrganiser.tidyNow(main)
          UI.post({ (activity.navigation()?.currentStackItem as? SusOrganiserController)?.demoArchive() }, 1500)
        }
      }
      // A Tidy that finds nothing: "Nothing to tidy; your list is already lean".
      "demo-organiser-tidy-empty" -> reset(activity) {
        activity.currentTdlib().client().send(SusFunctions.Api("POST", SusOrganiser.PATH + "/demo-lean", "{}")) {
          UI.post { allChats(activity, 0) { main -> SusChatOrganiser.tidyNow(main) } }
        }
      }
      // feature: chats.auto_archive_level
      // Settings ▸ Chats ▸ Auto-archive: Gentle, Normal, Aggressive with their lines.
      "demo-organiser-levels" -> reset(activity) {
        val c = activity.navigation()?.currentStackItem ?: return@reset
        c.navigateTo(SusAutoArchiveController(activity, activity.currentTdlib()))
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

  /** The demo server's folder part ([route]), then [then] with the chat list. */
  private fun folders(activity: MainActivity, route: String, then: (org.thunderdog.challegram.ui.MainController) -> Unit) {
    activity.currentTdlib().client().send(SusFunctions.Api("POST", SusOrganiser.PATH + "/" + route, "{}")) { r ->
      (r as? TdApi.Text)?.let { SusEngine.applyOrganiser(it.text) }
      UI.post { allChats(activity, 0) { main -> UI.post({ then(main) }, 900) } }
    }
  }

  /** Archive pressed on the preview with every chat ticked (the review's own way: SusChatOrganiser.approve). */
  private fun approveAll(main: org.thunderdog.challegram.ui.MainController) {
    val n = SusEngine.organiser().offer()?.items?.size ?: return
    SusChatOrganiser.approve(main, emptyList(), n)
  }

  /** The chat list on its first tab (All chats), then [then] with it. */
  private fun allChats(activity: MainActivity, attempt: Int, then: (org.thunderdog.challegram.ui.MainController) -> Unit = { }) {
    SusDrawer.openChats(activity)
    val main = activity.navigation()?.currentStackItem as? org.thunderdog.challegram.ui.MainController
    if (main == null || activity.navigation().isAnimating) {
      if (attempt < 10) UI.post({ allChats(activity, attempt + 1, then) }, 150)
      return
    }
    main.viewPager?.setCurrentItem(0, false)
    SusFolderSuggestionsBanner.refreshLive()
    then(main)
  }
}

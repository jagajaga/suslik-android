/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.core.Tidy
import me.jagajaga.suslik.settings.SusDemo
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.tool.UI

/**
 * Tidy up's demo pages for the emulator captures (suslik://settings/demo-tidy-…; the demo server's side is sus
 * DemoTidy): the Trips folder with its entry, the confirmation over the Tidy screen, a combined chat with its Undo,
 * the chat with "Continue there?", and the demo's start again. Nothing here runs outside the offline demo.
 *
 * Combine all and the background jobs: the one "Before combining" for both Trips groups, the cards while the jobs are
 * held at "summarising", the cards once done (Golvik combined with Open and Undo; the cabin's first try failed, with
 * Retry; Open and Retry then pressed by the captures), the chat list with the Tidy screen closed (the indicator and the new chat's "summarising…"), and the
 * screen without "Recently combined".
 */
// feature: chats.folders.tidy
// feature: chats.folders.tidy.combine_all
// feature: chats.folders.tidy.background
object TidyDemo {
  private enum class Then { NOTHING, CONFIRM, CONFIRM_ALL, COMBINE_ALL }

  /** What the next Tidy screen does once it is on screen. */
  private var then = Then.NOTHING

  /** The demo's Trips folder (DemoFolders), as a tab id; 0 before the folders arrive. */
  private fun travel(activity: MainActivity): Int =
    activity.currentTdlib().chatFolders()?.firstOrNull { it.name?.text?.text?.contains("Trips") == true }?.id ?: 0

  private fun folderNamed(activity: MainActivity, name: String): Int =
    activity.currentTdlib().chatFolders()?.firstOrNull { it.name?.text?.text?.contains(name) == true }?.id ?: 0

  private fun chatIdByTitle(activity: MainActivity, title: String): Long {
    val tdlib = activity.currentTdlib()
    for (id in 101L..220L) if (tdlib.chat(id)?.title == title) return id
    return 0L
  }

  fun open(activity: MainActivity, page: String): Boolean {
    if (!SusDemo.isActive || !page.startsWith("demo-tidy-")) return false
    SusTidy.install(activity)
    when (page) {
      // The Trips tab of the chat list: its "Tidy up · 2 groups" entry.
      "demo-tidy-folder" -> travel(activity).takeIf { it > 0 }?.let { SusLinks.route(activity, SusLink.folder(it)) }
      // The Tidy screen, then Combine on the first group: "Before combining" (a pinned chat asks first).
      "demo-tidy-confirm" -> travel(activity).takeIf { it > 0 }?.let {
        then = Then.CONFIRM
        SusLinks.route(activity, SusLink.tidy(it))
      }
      // The Tidy screen, then Combine all (agreed): in the background; a few seconds later Golvik's card says
      // "Combined into “Golvik trip”" with Open and Undo, the cabin's says why it failed, with Retry. The captures
      // then press Open (-open: the new chat) or Retry (-retry: the cabin's card running, then done) for real.
      "demo-tidy-combined", "demo-tidy-open", "demo-tidy-retry" -> travel(activity).takeIf { it > 0 }?.let {
        then = Then.COMBINE_ALL
        SusLinks.route(activity, SusLink.tidy(it))
      }
      // The Tidy screen, then Combine all: ONE "Before combining" for the pinned hotel and the cabin's automation.
      "demo-tidy-confirm-all" -> travel(activity).takeIf { it > 0 }?.let {
        then = Then.CONFIRM_ALL
        SusLinks.route(activity, SusLink.tidy(it))
      }
      // The jobs held at "summarising": the cards Combining… with Telegram X's progress circle.
      "demo-tidy-combining" -> travel(activity).takeIf { it > 0 }?.let {
        hold(activity)
        then = Then.COMBINE_ALL
        SusLinks.route(activity, SusLink.tidy(it))
      }
      // Combine all with the Tidy screen closed: the Trips tab, the indicator "Combining 2 groups…" and the new chat's
      // "summarising…" under its name.
      "demo-tidy-closed" -> travel(activity).takeIf { it > 0 }?.let { folder ->
        hold(activity)
        SusLinks.route(activity, SusLink.folder(folder))
        UI.post({
          val top = activity.navigation()?.currentStackItem ?: return@post
          SusTidy.combineAll(top, folder, SusTidy.groupsFor(folder), emptyMap(), true) { }
        }, 1500)
      }
      // The screen without "Recently combined" (yesterday's combine hidden by the demo server): Finance, one short
      // group, so the end of the screen is on it.
      "demo-tidy-norecent" -> folderNamed(activity, "Finance").takeIf { it > 0 }?.let {
        SusTidy.demoForget()
        activity.currentTdlib().client().send(SusFunctions.Api("POST", Tidy.PATH + "/demo-reset", "{\"noRecent\":true}")) { }
        UI.post({ SusLinks.route(activity, SusLink.tidy(it)) }, 600)
      }
      // A new chat whose first message looks like "Golvik hotel": "Continue there?" under the header.
      "demo-tidy-hint" -> chatIdByTitle(activity, "Hotel check-in time").takeIf { it != 0L }?.let { activity.suslikOpenChat(it, 0) }
      // The demo's start: combines undone, every group back, the hint back.
      "demo-tidy-reset" -> {
        SusTidy.demoForget()
        activity.currentTdlib().client().send(SusFunctions.Api("POST", Tidy.PATH + "/demo-reset", "{}")) { }
      }
      else -> return false
    }
    return true
  }

  /** The demo server's jobs wait at "summarising" until the demo's next start. */
  private fun hold(activity: MainActivity) {
    activity.currentTdlib().client().send(SusFunctions.Api("POST", Tidy.PATH + "/demo-hold", "{\"hold\":true}")) { }
  }

  /** The Tidy screen is on screen: what the demo page asked for. */
  fun afterOpen(c: SusTidyController) {
    val what = then
    then = Then.NOTHING
    if (what == Then.NOTHING) return
    UI.post({
      if (c.isDestroyed) return@post
      when (what) {
        Then.CONFIRM -> c.demoCombineFirst()
        Then.CONFIRM_ALL -> c.demoCombineAll(false)
        Then.COMBINE_ALL -> c.demoCombineAll(true)
        Then.NOTHING -> Unit
      }
    }, 1200)
  }
}

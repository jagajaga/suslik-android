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
 */
// feature: chats.folders.tidy
object TidyDemo {
  private enum class Then { NOTHING, CONFIRM, COMBINE }

  /** What the next Tidy screen does once it is on screen. */
  private var then = Then.NOTHING

  /** The demo's Trips folder (DemoFolders), as a tab id; 0 before the folders arrive. */
  private fun travel(activity: MainActivity): Int =
    activity.currentTdlib().chatFolders()?.firstOrNull { it.name?.text?.text?.contains("Trips") == true }?.id ?: 0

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
      // The Tidy screen, then Combine on a group with nothing to confirm: the new chat opens with its notice and Undo.
      "demo-tidy-combined" -> travel(activity).takeIf { it > 0 }?.let {
        then = Then.COMBINE
        SusLinks.route(activity, SusLink.tidy(it))
      }
      // A new chat whose first message looks like "Golvik hotel": "Continue there?" under the header.
      "demo-tidy-hint" -> chatIdByTitle(activity, "Hotel check-in time").takeIf { it != 0L }?.let { activity.suslikOpenChat(it, 0) }
      // The demo's start: combines undone, every group back, the hint back.
      "demo-tidy-reset" -> activity.currentTdlib().client().send(SusFunctions.Api("POST", Tidy.PATH + "/demo-reset", "{}")) { }
      else -> return false
    }
    return true
  }

  /** The Tidy screen is on screen: what the demo page asked for. */
  fun afterOpen(c: SusTidyController) {
    val what = then
    then = Then.NOTHING
    if (what == Then.NOTHING) return
    UI.post({
      if (c.isDestroyed) return@post
      if (what == Then.CONFIRM) c.demoCombineFirst() else c.demoCombineQuiet()
    }, 1200)
  }
}

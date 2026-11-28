/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.core.TdFactory
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.tool.Intents

/**
 * Opens suslik:// links (see [SusLink]) with a proper back stack: the target sits on its section's
 * list (a chat over the chat list), so Back returns there instead of leaving the app. Works from a
 * cold start (MainActivity builds the stack) and from the background.
 */
// feature: deeplinks
object SusLinks {
  @JvmStatic
  fun route(activity: MainActivity, link: SusLink) {
    // Opened while the app was closed (Back from the chat list finishes the activity): nothing is on the navigation yet,
    // and MainActivity skips its own start because the link was handled. Put the chat list there first, then open the
    // link over it; without this a settings link (and the demo links that act on the screen in front) left an empty
    // window.
    val nav = activity.navigation()
    if (link.kind != SusLink.Kind.CHATS && (nav == null || nav.isEmpty)) {
      activity.suslikOpenChats()
      val tdlib = org.thunderdog.challegram.telegram.TdlibManager.instance().current()
      tdlib.awaitInitialization { org.thunderdog.challegram.tool.UI.post({ routeNow(activity, link) }, 300) }
      return
    }
    routeNow(activity, link)
  }

  private fun routeNow(activity: MainActivity, link: SusLink) {
    if (activity.isFinishing) return
    // The side menu may be open (Back on a section opens it): a link opens its screen in front of it, not under it.
    activity.getDrawer()?.takeIf { it.isVisible }?.close(0f, null)
    when (link.kind) {
      SusLink.Kind.CHAT -> activity.suslikOpenChat(link.chatId, if (link.messageId > 0) TdFactory.toTdMessageId(link.messageId) else 0)
      SusLink.Kind.CHATS -> activity.suslikOpenChats()
      SusLink.Kind.MEETING -> me.jagajaga.suslik.meetings.SusMeetings.openLink(activity, link.id, link.tab, link.seconds)
      SusLink.Kind.PEOPLE -> me.jagajaga.suslik.people.SusPeople.open(activity, link.id)
      SusLink.Kind.PERSON -> me.jagajaga.suslik.people.SusPeople.openPerson(activity, link.id, link.tab)
      SusLink.Kind.INBOX -> if (link.id.isNullOrEmpty()) me.jagajaga.suslik.inbox.SusInbox.openList(activity)
        else me.jagajaga.suslik.inbox.SusInbox.open(activity, link.id)
      SusLink.Kind.NOTE -> me.jagajaga.suslik.notes.SusNotes.open(activity, link.id)
      SusLink.Kind.WORKSPACE -> me.jagajaga.suslik.notes.SusNotes.openWorkspace(activity, link.id)
      SusLink.Kind.SETTINGS -> me.jagajaga.suslik.settings.SusSettingsLinks.open(activity, me.jagajaga.suslik.core.Find.settingsPage(link.id))
      SusLink.Kind.MAP -> me.jagajaga.suslik.map.SusMapController.open(activity, link)
      SusLink.Kind.FAVOURITES -> SusDrawer.onClick(activity, org.thunderdog.challegram.R.id.btn_suslikFavourites)
      SusLink.Kind.VIEW -> SusMonoViewer.open(activity, link.id, link.tab)
      SusLink.Kind.SKILL -> me.jagajaga.suslik.skills.SusSkills.open(activity, link.id, link.tab?.toLongOrNull() ?: 0L)
      SusLink.Kind.NEW_CHAT -> activity.navigation()?.currentStackItem?.let { SusActions.newChat(it) }
      SusLink.Kind.NEW_FOLDER -> activity.navigation()?.navigateTo(
        org.thunderdog.challegram.ui.EditChatFolderController.newFolder(activity, activity.currentTdlib()))
      SusLink.Kind.FOLDER -> showFolder(activity, link.folderId(), 0)
      SusLink.Kind.TIDY -> SusTidy.openLink(activity, link.folderId())
      SusLink.Kind.FILES -> SusDrawer.onClick(activity, org.thunderdog.challegram.R.id.btn_suslikFiles)
      SusLink.Kind.GRAPHS -> me.jagajaga.suslik.graphs.SusGraphsController.open(activity, link)
      SusLink.Kind.MEMORY -> me.jagajaga.suslik.memory.SusMemoryController.open(activity)
      SusLink.Kind.LIVE -> me.jagajaga.suslik.live.SusLiveController.open(activity, start = link.tab == "start")
      // A bare file link names no chat: the Files page (search results open the file itself, ui/SusFind). A mention's
      // link names the file, which finds its message: the file opens as its bubble opens it.
      SusLink.Kind.FILE -> if (!link.tab.isNullOrEmpty() && !link.id.isNullOrEmpty()) SusMentions.openFile(activity, link.id, link.tab)
        else SusDrawer.onClick(activity, org.thunderdog.challegram.R.id.btn_suslikFiles)
    }
  }

  /** A folder's tab on the chat list (TDLib's chatFolderId is the gateway's folder id). */
  // feature: search.universal
  private fun showFolder(activity: MainActivity, folderId: Int, attempt: Int) {
    SusDrawer.openChats(activity)
    val main = activity.navigation()?.currentStackItem as? org.thunderdog.challegram.ui.MainController
    if (main == null || activity.navigation().isAnimating) {
      if (attempt < 10) org.thunderdog.challegram.tool.UI.post({ showFolder(activity, folderId, attempt + 1) }, 150)
      return
    }
    if (!main.suslikShowFolder(folderId)) {
      org.thunderdog.challegram.tool.UI.showToast(me.jagajaga.suslik.settings.tr("This folder is not on the chat list", "Этой папки нет в списке чатов"), android.widget.Toast.LENGTH_SHORT)
    }
  }

  /** An intent that opens the link in Suslik (for PendingIntents and share targets). */
  @JvmStatic
  fun intent(context: Context, link: SusLink): Intent =
    Intent(Intent.ACTION_VIEW, Uri.parse(link.toUri()), context, MainActivity::class.java).also {
      Intents.secureIntent(it, true)
      it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

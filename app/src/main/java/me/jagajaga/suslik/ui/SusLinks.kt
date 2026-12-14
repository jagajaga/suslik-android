/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import me.jagajaga.suslik.core.OpenOrder
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.core.TdFactory
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.telegram.TdlibManager
import org.thunderdog.challegram.tool.Intents
import org.thunderdog.challegram.tool.UI

/**
 * Opens suslik:// links (see [SusLink]) with a proper back stack: the target sits on its section's
 * list (a chat over the chat list), so Back returns there instead of leaving the app. Works from a
 * cold start (MainActivity builds the stack) and from the background.
 *
 * A link from an intent ([arrive]) opens once, in the sign-in it came from (feature deeplinks, [OpenOrder]): one that
 * comes while the app is starting or a screen is still moving waits here (one at a time, the newest kept, for the whole
 * process) and opens when MainActivity says navigation is free; one that waited on a busy screen too long offers
 * "Open" instead ([SusOpenNotice]); a notification's tap from another sign-in opens the chat list.
 */
// feature: deeplinks
object SusLinks {
  private const val TAG = "Suslik"
  /** A tap of ours (a notification's) carries the sign-in it was shown for; a link from outside carries none. */
  const val EXTRA_SIGN_IN = "sign_in"

  /** The waiting link, by its ticket's number (OpenOrder keeps when and whose). */
  private var held: Pair<Long, SusLink>? = null
  private var releasePosted = false
  private var signInAwaited = false
  private var waitLogged = 0L

  /** An in-app link (a mention, a search result): it is his newest request; opened at once. */
  @JvmStatic
  fun route(activity: MainActivity, link: SusLink) {
    val nav = activity.navigation()
    if (nav == null || nav.isEmpty) {
      // Nothing on the navigation yet: the chat list first, the link over it once that has settled.
      activity.suslikOpenChats()
      if (link.kind != SusLink.Kind.CHATS) keep(activity, link, null, judged = false)
      return
    }
    OpenOrder.shared().ticket(null)
    routeNow(activity, link)
  }

  /**
   * A suslik:// link from an intent (MainActivity.handleIntent, before its busy check). True when it was dealt with
   * now; false while it waits, so that a cold start still builds its stack (the chat list) and the link opens over it.
   */
  @JvmStatic
  fun arrive(activity: MainActivity, link: SusLink, intent: Intent): Boolean {
    val checked = intent.hasExtra(EXTRA_SIGN_IN)
    Log.i(TAG, "link ${link.kind}: arrived" + if (checked) " (a tap of ours)" else "")
    val nav = activity.navigation()
    return keep(activity, link, if (checked) intent.getStringExtra(EXTRA_SIGN_IN).orEmpty() else null, judged = nav != null && !nav.isEmpty)
  }

  private fun keep(activity: MainActivity, link: SusLink, signIn: String?, judged: Boolean): Boolean {
    val h = OpenOrder.shared().hold(link.toUri(), signIn != null, signIn, judged)
    held = h.ticket.number to link
    SusOpenNotice.dismiss() // a newer request replaces the notice of an older one
    return release(activity)
  }

  /** Navigation may be free now (MainActivity.notifyBackPressAvailabilityChanged): the waiting link, after this frame. */
  @JvmStatic
  fun navigationChanged(activity: MainActivity) {
    if (held == null || releasePosted) return
    releasePosted = true
    UI.post {
      releasePosted = false
      release(activity)
    }
  }

  /** Decides on the waiting link now; true unless it still waits. */
  private fun release(activity: MainActivity): Boolean {
    val (number, link) = held ?: return false
    val order = OpenOrder.shared()
    val h = order.held()
    if (h == null || h.ticket.number != number) {
      held = null
      return false
    }
    val now = SusEngine.signIn() // one read: server and login of one sign-in
    val r = order.release(now?.server, now?.token, activity.suslikCanRoute())
    if (r == OpenOrder.Release.WAIT) {
      if (waitLogged != number) {
        waitLogged = number
        Log.i(TAG, "link ${link.kind}: waits")
      }
      // A cold start publishes its sign-in once the engine is ready: decide then.
      if (now == null && !signInAwaited) {
        signInAwaited = true
        SusEngine.onSignInPublished { UI.post { signInAwaited = false; (UI.getUiContext() as? MainActivity)?.let { release(it) } } }
      }
      return false
    }
    held = null
    Log.i(TAG, "link ${link.kind}: ${r.name.lowercase()}")
    when (r) {
      OpenOrder.Release.ROUTE -> {
        // Some links need TDLib started (a chat, the gateway's calls): opened once it is.
        TdlibManager.instance().current().awaitInitialization { UI.post { if (!activity.isFinishing) routeNow(activity, link) } }
      }
      OpenOrder.Release.CHATS -> activity.suslikOpenChats()
      OpenOrder.Release.NOTICE -> SusOpenNotice.offer(h.ticket, SusOpenNotice.Opening.AppLink(link))
      else -> Unit
    }
    return true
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
      // feature: asks.list
      SusLink.Kind.ASKS -> SusDrawer.onClick(activity, org.thunderdog.challegram.R.id.btn_suslikAsks)
      // feature: peers.pair
      SusLink.Kind.PEER -> me.jagajaga.suslik.circles.SusPeersController.open(activity, link.id)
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
      SusLink.Kind.MEMORY -> me.jagajaga.suslik.memory.SusMemoryController.open(activity, link.id)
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
      org.thunderdog.challegram.tool.UI.showToast("This folder is not on the chat list", android.widget.Toast.LENGTH_SHORT)
    }
  }

  /** An intent that opens the link in Suslik (for PendingIntents and share targets). */
  @JvmStatic
  fun intent(context: Context, link: SusLink): Intent =
    Intent(Intent.ACTION_VIEW, Uri.parse(link.toUri()), context, MainActivity::class.java).also {
      Intents.secureIntent(it, true)
      it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

  /**
   * As [intent], for a tap of ours shown for [signIn] (a notification's, the notice's Open): it opens only in that
   * sign-in, else the chat list. Null or "": a notification from before sign-ins were remembered, never a match.
   */
  @JvmStatic
  fun intent(context: Context, link: SusLink, signIn: String?): Intent =
    intent(context, link).putExtra(EXTRA_SIGN_IN, signIn.orEmpty())
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.inbox

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import me.jagajaga.suslik.core.InboxGroups
import me.jagajaga.suslik.core.OpenOrder
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.notify.SusNotificationActions
import me.jagajaga.suslik.notify.SusNotifier
import me.jagajaga.suslik.ui.SusLinks
import me.jagajaga.suslik.ui.SusOpenNotice
import me.jagajaga.suslik.ui.SusStrings
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.TdlibManager
import org.thunderdog.challegram.tool.UI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** One notification the bot sent on its own (gateway /api/v1/inbox). */
data class InboxItem(
  val id: String, val title: String, val body: String, val kind: String, val high: Boolean,
  val target: String?, val actions: List<Pair<String, String>>, val createdAt: Long, val read: Boolean, val hasCard: Boolean = false,
) {
  /** It wants an answer, not only to be read. */
  val asks: Boolean get() = actions.isNotEmpty() || hasCard

  companion object {
    fun parse(o: JSONObject): InboxItem {
      val acts = o.optJSONArray("actions")
      return InboxItem(
        o.getString("id"), o.optString("title"), o.optString("body"), o.optString("kind", "info"),
        o.optString("priority") == "high", o.optString("target").takeIf { it.isNotEmpty() && it != "null" },
        (0 until (acts?.length() ?: 0)).map { acts!!.getJSONObject(it).let { a -> a.getString("id") to a.getString("label") } },
        o.optLong("createdAt"), o.optBoolean("read"), o.optBoolean("hasCard"),
      )
    }
  }
}

/**
 * The bot's inbox: phone notifications for new items (from a content-free push or the live
 * connection), opening an item (its link, or the chat seeded with it), and the calls the list uses.
 */
object SusInbox {
  private const val TAG = "Suslik"
  const val NOTIFICATION_TAG = "suslik.inbox"
  private const val CHANNEL = "suslik_inbox"
  private const val CHANNEL_URGENT = "suslik_inbox_urgent"

  private val changes = MutableStateFlow(0)
  /** Bumped when an item arrives or changes, so an open list reloads. */
  val changed: StateFlow<Int> get() = changes
  fun bump() { changes.value++ }

  /** A gateway call through the engine's session; [done] gets the JSON text or null (with the error). */
  fun call(method: String, path: String, body: String?, done: (String?, String?) -> Unit) = me.jagajaga.suslik.ui.SusApi.call(method, path, body, done)

  private fun path(id: String, action: String = "") = "/api/v1/inbox/" + Uri.encode(id) + action

  private const val ANSWERED = "suslik_inbox_answered"

  /** Items whose button was tapped on this phone (the server says only that an item was read, [InboxGroups.settled]). */
  fun answered(context: Context): Set<String> =
    context.getSharedPreferences(ANSWERED, Context.MODE_PRIVATE).getString("ids", "").orEmpty().split('\n').filter { it.isNotEmpty() }.toSet()

  fun markAnswered(context: Context, id: String) {
    val p = context.getSharedPreferences(ANSWERED, Context.MODE_PRIVATE)
    p.edit().putString("ids", InboxGroups.remember(p.getString("ids", ""), id, 200)).apply()
  }

  /** Sends the button [actionId] of an item; [done] gets null, or why it failed. */
  fun act(context: Context, id: String, actionId: String, done: (String?) -> Unit) =
    call("POST", path(id, "/action"), JSONObject().put("actionId", actionId).toString()) { json, err ->
      if (json != null) {
        markAnswered(context, id)
        cancel(context, id)
      } else Log.w(TAG, "inbox action failed")
      UI.post { done(if (json != null) null else err ?: me.jagajaga.suslik.core.PlainReason.FAILED) }
    }

  fun notificationId(id: String) = id.hashCode()

  fun cancel(context: Context, id: String) {
    context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_TAG, notificationId(id))
  }

  /** A new item: fetch it and show it. From the live connection (engine thread, does not block). */
  @JvmStatic
  fun onArrived(context: Context, id: String) {
    bump()
    call("GET", path(id), null) { json, err ->
      if (json != null) show(context.applicationContext, InboxItem.parse(JSONObject(json)))
      else Log.w(TAG, "inbox $id: $err")
    }
  }

  /** The same from a push, on Firebase's thread: waits (a few seconds at most) so Android keeps us alive. */
  @JvmStatic
  fun onPushBlocking(context: Context, id: String) {
    val done = CountDownLatch(1)
    bump()
    call("GET", path(id), null) { json, err ->
      try {
        if (json != null) show(context.applicationContext, InboxItem.parse(JSONObject(json)))
        else Log.w(TAG, "inbox push $id: $err")
      } finally {
        done.countDown()
      }
    }
    if (!done.await(15, TimeUnit.SECONDS)) Log.w(TAG, "inbox push $id: no answer in time")
  }

  private fun channels(nm: NotificationManager) {
    if (nm.getNotificationChannel(CHANNEL) == null) {
      nm.createNotificationChannel(NotificationChannel(CHANNEL, SusStrings.get(SusStrings.NOTIFY_CHANNEL_INBOX), NotificationManager.IMPORTANCE_DEFAULT))
    }
    if (nm.getNotificationChannel(CHANNEL_URGENT) == null) {
      nm.createNotificationChannel(NotificationChannel(CHANNEL_URGENT, SusStrings.get(SusStrings.NOTIFY_CHANNEL_INBOX_URGENT), NotificationManager.IMPORTANCE_HIGH))
    }
  }

  fun show(context: Context, item: InboxItem) {
    if (item.read || !SusNotifier.isEnabled(context)) return
    val nm = context.getSystemService(NotificationManager::class.java) ?: return
    channels(nm)
    val nid = notificationId(item.id)
    val text = plain(item.body)
    val open = PendingIntent.getActivity(context, nid, SusLinks.intent(context, SusLink.inbox(item.id), SusEngine.signIn()?.id),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val b = Notification.Builder(context, if (item.high) CHANNEL_URGENT else CHANNEL)
      .setSmallIcon(R.drawable.suslik_notification)
      .setLargeIcon(me.jagajaga.suslik.notify.SusNotifyLook.suslik(context)) // design 13: Suslik's picture
      .setSubText(SusStrings.get(SusStrings.INBOX)) // "Suslik · Inbox · now"
      .setContentTitle(item.title)
      .setWhen(if (item.createdAt > 0) item.createdAt * 1000 else System.currentTimeMillis())
      .setShowWhen(true)
      .setAutoCancel(true)
      .setCategory(if (item.kind == "reminder") Notification.CATEGORY_REMINDER else Notification.CATEGORY_RECOMMENDATION)
      .setContentIntent(open)
    if (text.isNotEmpty()) b.setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
    // Android shows three buttons: the bot's own first, then Reply.
    item.actions.take(2).forEach { (actionId, label) -> b.addAction(SusNotificationActions.inboxAction(context, item.id, actionId, label, nid)) }
    b.addAction(SusNotificationActions.inboxReply(context, item.id, nid))
    try {
      nm.notify(NOTIFICATION_TAG, nid, b.build())
    } catch (e: RuntimeException) {
      Log.w(TAG, "cannot notify: $e")
    }
  }

  /** Markdown to what a notification can show: no markers, links as their text. */
  fun plain(md: String): String = md
    .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
    .replace(Regex("(\\*\\*|__|~~|`+)"), "")
    .replace(Regex("(?m)^#{1,6}\\s+"), "")
    .replace(Regex("(?m)^\\s*[-*]\\s+"), "• ")
    .trim()

  @JvmStatic
  fun openList(context: Context) {
    (context as? MainActivity)?.let { me.jagajaga.suslik.ui.SusDrawer.openSection(it, SusInboxController(it, it.currentTdlib())) }
      ?: context.startActivity(SusLinks.intent(context, SusLink.inbox(null)))
  }

  /**
   * Opens an item: its link when it has one, else the Suslik chat seeded with it (made on first open),
   * which sits over the chat list. Marks it read either way.
   *
   * The answer opens only for his tap (feature deeplinks, [OpenOrder]): in the sign-in he tapped in, if nothing newer was
   * asked for, and only in time; a late one offers Open instead ([SusOpenNotice]). [inList]: a tap on the Inbox page,
   * whose answer may take a while (a seeded chat is made first): late only once he touches something else.
   */
  // feature: inbox.open
  @JvmStatic
  @JvmOverloads
  fun open(activity: Activity, id: String, inList: Boolean = false) {
    cancel(activity, id)
    // A cold start knows its sign-in once the engine is ready: the tap's ticket is taken then (and the answer judged
    // from there), not counted as another sign-in's.
    SusEngine.onSignInPublished {
      UI.post {
        val signIn = SusEngine.signIn()?.id
        openFor(if (inList) OpenOrder.shared().tapInList(signIn) else OpenOrder.shared().ticket(signIn), id)
      }
    }
  }

  private fun openFor(ticket: OpenOrder.Ticket, id: String) {
    call("POST", path(id, "/open"), "{}") { json, err ->
      bump()
      if (json == null) {
        UI.post { UI.showToast(err ?: me.jagajaga.suslik.core.PlainReason.FAILED, Toast.LENGTH_LONG) }
        return@call
      }
      val o = JSONObject(json)
      val target = o.optString("target").takeIf { it.isNotEmpty() && it != "null" }
      val chatId = o.optLong("chatId")
      when {
        target != null && target.startsWith("https://") -> answer(ticket, SusOpenNotice.Opening.Web(target))
        target != null -> SusLink.parse(target)?.takeIf { it.kind != SusLink.Kind.INBOX }?.let { answer(ticket, SusOpenNotice.Opening.AppLink(it)) }
        chatId != 0L -> awaitChat(chatId, 0) { chat -> answer(ticket, SusOpenNotice.Opening.Chat(chatId, chat?.title)) }
      }
    }
  }

  /** Every kind of answer is judged before it acts: a late one never opens a chat, a page or the browser by itself. */
  private fun answer(ticket: OpenOrder.Ticket, opening: SusOpenNotice.Opening) {
    UI.post {
      when (OpenOrder.shared().decide(ticket, SusEngine.signIn()?.id)) {
        OpenOrder.Decision.MOVE -> SusOpenNotice.open(ticket, opening)
        OpenOrder.Decision.NOTICE -> SusOpenNotice.offer(ticket, opening)
        OpenOrder.Decision.DROP -> Log.i(TAG, "inbox answer: dropped (a newer request, or another sign-in)")
      }
    }
  }

  /** A new seeded chat reaches the engine over the live stream; wait for it rather than open nothing. */
  private fun awaitChat(chatId: Long, attempt: Int, then: (TdApi.Chat?) -> Unit) {
    TdlibManager.instance().current().client().send(TdApi.GetChat(chatId)) { r ->
      if (r is TdApi.Chat || attempt >= 15) then(r as? TdApi.Chat) else UI.post({ awaitChat(chatId, attempt + 1, then) }, 200)
    }
  }
}

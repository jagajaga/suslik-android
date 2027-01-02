/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notify

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.util.Log
import me.jagajaga.suslik.core.NotifyReply
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.ui.SusLinks
import me.jagajaga.suslik.ui.SusStrings
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.TdlibManager

/**
 * Reply and Mark as read on a chat notification, handled without opening the app. Each button remembers the sign-in
 * its notification was shown for and does nothing for another one (NotifyReply). A typed reply that isn't sent is
 * never dropped: the notification is replaced by "Reply not sent" with the text, and on the same sign-in the text is
 * also kept in the chat's draft.
 */
// feature: notify.actions
class SusNotificationActions : BroadcastReceiver() {
  companion object {
    private const val ACTION_REPLY = "me.jagajaga.suslik.action.REPLY"
    private const val ACTION_READ = "me.jagajaga.suslik.action.READ"
    private const val ACTION_INBOX_REPLY = "me.jagajaga.suslik.action.INBOX_REPLY"
    private const val ACTION_INBOX_ACTION = "me.jagajaga.suslik.action.INBOX_ACTION"
    private const val KEY_TEXT = "text"
    private const val KEY_SIGN_IN = "sign_in"
    /** "Reply not sent": its own tag, so that signing out doesn't take the only copy of the text with it. */
    const val UNSENT_TAG = "suslik.unsent"

    /** The current sign-in, as a notification's buttons carry it (null while signed out). */
    private fun signIn(): String? = SusEngine.signIn()?.id

    private fun broadcast(context: Context, action: String, chatId: Long, messageId: Long, notificationId: Int, mutable: Boolean): PendingIntent {
      val i = Intent(context, SusNotificationActions::class.java).setAction(action)
        .putExtra("chat_id", chatId).putExtra("message_id", messageId).putExtra("notification_id", notificationId)
        .putExtra(KEY_SIGN_IN, signIn())
      val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
      return PendingIntent.getBroadcast(context, (action.hashCode() * 31) xor notificationId, i, flags)
    }

    @JvmStatic
    fun reply(context: Context, chatId: Long, notificationId: Int): Notification.Action {
      val input = RemoteInput.Builder(KEY_TEXT).setLabel(SusStrings.get(SusStrings.REPLY)).build()
      // RemoteInput fills the intent in, so this one has to be mutable.
      return Notification.Action.Builder(Icon.createWithResource(context, R.drawable.baseline_reply_24), SusStrings.get(SusStrings.REPLY),
        broadcast(context, ACTION_REPLY, chatId, 0, notificationId, mutable = true))
        .addRemoteInput(input).setAllowGeneratedReplies(true).build()
    }

    @JvmStatic
    fun markRead(context: Context, chatId: Long, tdMessageId: Long, notificationId: Int): Notification.Action =
      Notification.Action.Builder(Icon.createWithResource(context, R.drawable.baseline_done_all_24), SusStrings.get(SusStrings.MARK_READ),
        broadcast(context, ACTION_READ, chatId, tdMessageId, notificationId, mutable = false)).build()

    private fun inboxBroadcast(context: Context, action: String, inboxId: String, actionId: String?, notificationId: Int, mutable: Boolean): PendingIntent {
      val i = Intent(context, SusNotificationActions::class.java).setAction(action)
        .putExtra("inbox_id", inboxId).putExtra("action_id", actionId).putExtra("notification_id", notificationId)
        .putExtra(KEY_SIGN_IN, signIn())
      val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
      return PendingIntent.getBroadcast(context, (action + (actionId ?: "")).hashCode() * 31 xor notificationId, i, flags)
    }

    /** Reply on a bot inbox notification: goes into the chat seeded with it. */
    // feature: inbox.reply
    @JvmStatic
    fun inboxReply(context: Context, inboxId: String, notificationId: Int): Notification.Action {
      val input = RemoteInput.Builder(KEY_TEXT).setLabel(SusStrings.get(SusStrings.REPLY)).build()
      return Notification.Action.Builder(Icon.createWithResource(context, R.drawable.baseline_reply_24), SusStrings.get(SusStrings.REPLY),
        inboxBroadcast(context, ACTION_INBOX_REPLY, inboxId, null, notificationId, mutable = true))
        .addRemoteInput(input).setAllowGeneratedReplies(true).build()
    }

    /** Demo only (CI's links gate, feature deeplinks): a "Reply not sent" of [chatId], shown for the current sign-in. */
    @JvmStatic
    fun demoUnsent(context: Context, chatId: Long) =
      SusNotificationActions().notSent(context, SusNotifier.NOTIFICATION_TAG, 4242, "On my way", SusStrings.REPLY_FAILED, SusLink.chat(chatId, 0), signIn())

    /** One of the bot's own buttons ("Snooze 1h"): the bot gets "[action: Snooze 1h]" in that chat. */
    // feature: inbox.reply
    @JvmStatic
    fun inboxAction(context: Context, inboxId: String, actionId: String, label: String, notificationId: Int): Notification.Action =
      Notification.Action.Builder(Icon.createWithResource(context, R.drawable.baseline_done_all_24), label,
        inboxBroadcast(context, ACTION_INBOX_ACTION, inboxId, actionId, notificationId, mutable = false)).build()
  }

  override fun onReceive(context: Context, intent: Intent) {
    val app = context.applicationContext
    val done = goAsync()
    try {
      val client = TdlibManager.instance().current().client() // starts the engine if the app was closed
      // Answered once the saved session is loaded (a cold start), so the current sign-in is known by then.
      client.send(SusFunctions.GetServerUrl()) {
        try {
          val now = SusEngine.signIn() // one read: server and login of one sign-in
          val decision = NotifyReply.decide(intent.getStringExtra(KEY_SIGN_IN), now?.server, now?.token)
          if (intent.action == ACTION_INBOX_REPLY || intent.action == ACTION_INBOX_ACTION) onInbox(app, intent, decision, done)
          else onChat(app, client, intent, decision, done)
        } catch (t: Throwable) {
          Log.w("Suslik", "notification action failed: $t")
          done.finish()
        }
      }
    } catch (t: Throwable) {
      Log.w("Suslik", "notification action failed: $t")
      done.finish()
    }
  }

  private fun typed(intent: Intent): String =
    RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()?.trim().orEmpty()

  private fun onChat(app: Context, client: org.drinkless.tdlib.Client?, intent: Intent, decision: NotifyReply.Decision, done: BroadcastReceiver.PendingResult) {
    val chatId = intent.getLongExtra("chat_id", 0)
    val notificationId = intent.getIntExtra("notification_id", 0)
    val nm = app.getSystemService(NotificationManager::class.java)
    val finish = {
      nm?.cancel(SusNotifier.NOTIFICATION_TAG, notificationId)
      done.finish()
    }
    if (chatId == 0L || client == null) { done.finish(); return }
    when (intent.action) {
      ACTION_REPLY -> {
        val text = typed(intent)
        if (text.isEmpty()) { done.finish(); return }
        if (decision != NotifyReply.Decision.SEND) {
          notSent(app, SusNotifier.NOTIFICATION_TAG, notificationId, text, SusStrings.REPLY_OTHER_SIGN_IN, SusLink.chats(), intent.getStringExtra(KEY_SIGN_IN))
          done.finish()
          return
        }
        val content = TdApi.InputMessageText(TdApi.FormattedText(text, emptyArray()), null, false)
        client.send(TdApi.SendMessage(chatId, null, null, null, null, content)) { r ->
          if (r !is TdApi.Error) { finish(); return@send }
          Log.w("Suslik", "notification reply failed: ${r.code}")
          keepInDraft(client, chatId, text) { kept ->
            notSent(app, SusNotifier.NOTIFICATION_TAG, notificationId, text,
              if (kept) SusStrings.REPLY_KEPT_IN_DRAFT else SusStrings.REPLY_FAILED, SusLink.chat(chatId, 0), intent.getStringExtra(KEY_SIGN_IN))
            done.finish()
          }
        }
      }
      ACTION_READ -> {
        if (decision != NotifyReply.Decision.SEND) { finish(); return } // another sign-in's chat: not ours to mark
        val messageId = intent.getLongExtra("message_id", 0)
        client.send(TdApi.ViewMessages(chatId, longArrayOf(messageId), TdApi.MessageSourceNotification(), true)) { finish() }
      }
      else -> done.finish()
    }
  }

  /** Adds [text] to the chat's draft, after what the draft already says; [done] gets whether it was kept. */
  private fun keepInDraft(client: org.drinkless.tdlib.Client, chatId: Long, text: String, done: (Boolean) -> Unit) {
    client.send(TdApi.GetChat(chatId)) { r ->
      val chat = r as? TdApi.Chat
      val old = chat?.draftMessage
      if (chat == null || (old != null && old.content !is TdApi.DraftMessageContentText)) { done(false); return@send }
      val oldText = (old?.content as? TdApi.DraftMessageContentText)?.text
      val merged = NotifyReply.draftWith(oldText?.text, text)
      // The draft's own text comes first and is unchanged, so its formatting still fits.
      val formatted = TdApi.FormattedText(merged, if (oldText != null && merged.startsWith(oldText.text)) oldText.entities else emptyArray())
      val draft = TdApi.DraftMessage(old?.replyTo, (System.currentTimeMillis() / 1000).toInt(), TdApi.DraftMessageContentText(formatted, null), 0, null)
      client.send(TdApi.SetChatDraftMessage(chatId, null, draft)) { s -> done(s is TdApi.Ok) }
    }
  }

  private fun onInbox(app: Context, intent: Intent, decision: NotifyReply.Decision, done: BroadcastReceiver.PendingResult) {
    val id = intent.getStringExtra("inbox_id") ?: run { done.finish(); return }
    val notificationId = intent.getIntExtra("notification_id", 0)
    val reply = intent.action == ACTION_INBOX_REPLY
    val text = if (reply) typed(intent) else ""
    if (reply && text.isEmpty()) { done.finish(); return }
    if (decision != NotifyReply.Decision.SEND) {
      if (reply) notSent(app, me.jagajaga.suslik.inbox.SusInbox.NOTIFICATION_TAG, notificationId, text, SusStrings.REPLY_OTHER_SIGN_IN, SusLink.chats(), intent.getStringExtra(KEY_SIGN_IN))
      else me.jagajaga.suslik.inbox.SusInbox.cancel(app, id) // another sign-in's item: nothing is sent
      done.finish()
      return
    }
    val (path, body) = if (reply) {
      "reply" to org.json.JSONObject().put("text", text).toString()
    } else {
      "action" to org.json.JSONObject().put("actionId", intent.getStringExtra("action_id")).toString()
    }
    me.jagajaga.suslik.inbox.SusInbox.call("POST", "/api/v1/inbox/" + android.net.Uri.encode(id) + "/" + path, body) { _, err ->
      if (err != null) {
        Log.w("Suslik", "inbox $path failed")
        // A reply's text comes back to the user; a button's notification stays, so it can be tapped again.
        if (reply) notSent(app, me.jagajaga.suslik.inbox.SusInbox.NOTIFICATION_TAG, notificationId, text, SusStrings.REPLY_FAILED, SusLink.inbox(id), intent.getStringExtra(KEY_SIGN_IN))
      } else {
        if (!reply) me.jagajaga.suslik.inbox.SusInbox.markAnswered(app, id)
        me.jagajaga.suslik.inbox.SusInbox.cancel(app, id)
      }
      me.jagajaga.suslik.inbox.SusInbox.bump()
      done.finish()
    }
  }

  /**
   * Replaces the notification a reply was typed on with "Reply not sent": the text and why, private on the lock
   * screen. Kept under its own tag, so that signing out doesn't remove it; tapping opens [open], only in [signIn], the
   * sign-in its notification was shown for (feature deeplinks: after a switch, the chat list).
   */
  private fun notSent(context: Context, tag: String, notificationId: Int, text: String, why: Int, open: SusLink, signIn: String?) {
    val nm = context.getSystemService(NotificationManager::class.java) ?: return
    nm.cancel(tag, notificationId)
    val title = SusStrings.get(SusStrings.REPLY_NOT_SENT)
    val tap = PendingIntent.getActivity(context, ("unsent".hashCode() * 31) xor notificationId, SusLinks.intent(context, open, signIn),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val hidden = Notification.Builder(context, SusNotifier.CHANNEL_MESSAGES)
      .setSmallIcon(R.drawable.suslik_notification)
      .setContentTitle(title)
      .build()
    val n = Notification.Builder(context, SusNotifier.CHANNEL_MESSAGES)
      .setSmallIcon(R.drawable.suslik_notification)
      .setContentTitle(title)
      .setContentText(text)
      .setStyle(Notification.BigTextStyle().bigText(text + "\n\n" + SusStrings.get(why)))
      .setCategory(Notification.CATEGORY_ERROR)
      .setVisibility(Notification.VISIBILITY_PRIVATE)
      .setPublicVersion(hidden)
      .setOnlyAlertOnce(true)
      .setWhen(System.currentTimeMillis())
      .setShowWhen(true)
      .setAutoCancel(true)
      .setContentIntent(tap)
      .build()
    try {
      nm.notify(UNSENT_TAG, notificationId, n)
    } catch (e: RuntimeException) {
      Log.w("Suslik", "cannot notify: $e")
    }
  }
}

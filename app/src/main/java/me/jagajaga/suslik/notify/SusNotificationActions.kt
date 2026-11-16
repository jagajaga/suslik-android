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
import me.jagajaga.suslik.ui.SusStrings
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.TdlibManager

/** Reply and Mark as read on a chat notification, handled without opening the app. */
// feature: notify.actions
class SusNotificationActions : BroadcastReceiver() {
  companion object {
    private const val ACTION_REPLY = "me.jagajaga.suslik.action.REPLY"
    private const val ACTION_READ = "me.jagajaga.suslik.action.READ"
    private const val ACTION_INBOX_REPLY = "me.jagajaga.suslik.action.INBOX_REPLY"
    private const val ACTION_INBOX_ACTION = "me.jagajaga.suslik.action.INBOX_ACTION"
    private const val KEY_TEXT = "text"

    private fun broadcast(context: Context, action: String, chatId: Long, messageId: Long, notificationId: Int, mutable: Boolean): PendingIntent {
      val i = Intent(context, SusNotificationActions::class.java).setAction(action)
        .putExtra("chat_id", chatId).putExtra("message_id", messageId).putExtra("notification_id", notificationId)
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
      val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
      return PendingIntent.getBroadcast(context, (action + (actionId ?: "")).hashCode() * 31 xor notificationId, i, flags)
    }

    /** Reply on a bot inbox notification: goes into the chat seeded with it. */
    @JvmStatic
    fun inboxReply(context: Context, inboxId: String, notificationId: Int): Notification.Action {
      val input = RemoteInput.Builder(KEY_TEXT).setLabel(SusStrings.get(SusStrings.REPLY)).build()
      return Notification.Action.Builder(Icon.createWithResource(context, R.drawable.baseline_reply_24), SusStrings.get(SusStrings.REPLY),
        inboxBroadcast(context, ACTION_INBOX_REPLY, inboxId, null, notificationId, mutable = true))
        .addRemoteInput(input).setAllowGeneratedReplies(true).build()
    }

    /** One of the bot's own buttons ("Snooze 1h"): the bot gets "[action: Snooze 1h]" in that chat. */
    @JvmStatic
    fun inboxAction(context: Context, inboxId: String, actionId: String, label: String, notificationId: Int): Notification.Action =
      Notification.Action.Builder(Icon.createWithResource(context, R.drawable.baseline_done_all_24), label,
        inboxBroadcast(context, ACTION_INBOX_ACTION, inboxId, actionId, notificationId, mutable = false)).build()
  }

  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == ACTION_INBOX_REPLY || intent.action == ACTION_INBOX_ACTION) {
      onInbox(context, intent)
      return
    }
    val chatId = intent.getLongExtra("chat_id", 0)
    val notificationId = intent.getIntExtra("notification_id", 0)
    if (chatId == 0L) return
    val app = context.applicationContext
    val done = goAsync()
    val finish = {
      app.getSystemService(NotificationManager::class.java)?.cancel(SusNotifier.NOTIFICATION_TAG, notificationId)
      done.finish()
    }
    try {
      val client = TdlibManager.instance().current().client() // starts the engine if the app was closed
      when (intent.action) {
        ACTION_REPLY -> {
          val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()?.trim().orEmpty()
          if (text.isEmpty()) { done.finish(); return }
          val content = TdApi.InputMessageText(TdApi.FormattedText(text, emptyArray()), null, false)
          client.send(TdApi.SendMessage(chatId, null, null, null, null, content)) { r ->
            if (r is TdApi.Error) Log.w("Suslik", "notification reply failed: ${r.message}")
            finish()
          }
        }
        ACTION_READ -> {
          val messageId = intent.getLongExtra("message_id", 0)
          client.send(TdApi.ViewMessages(chatId, longArrayOf(messageId), TdApi.MessageSourceNotification(), true)) { finish() }
        }
        else -> done.finish()
      }
    } catch (t: Throwable) {
      Log.w("Suslik", "notification action failed: $t")
      done.finish()
    }
  }

  private fun onInbox(context: Context, intent: Intent) {
    val id = intent.getStringExtra("inbox_id") ?: return
    val app = context.applicationContext
    val done = goAsync()
    val (path, body) = if (intent.action == ACTION_INBOX_REPLY) {
      val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()?.trim().orEmpty()
      if (text.isEmpty()) { done.finish(); return }
      "reply" to org.json.JSONObject().put("text", text).toString()
    } else {
      "action" to org.json.JSONObject().put("actionId", intent.getStringExtra("action_id")).toString()
    }
    me.jagajaga.suslik.inbox.SusInbox.call("POST", "/api/v1/inbox/" + android.net.Uri.encode(id) + "/" + path, body) { _, err ->
      if (err != null) Log.w("Suslik", "inbox $path failed: $err")
      me.jagajaga.suslik.inbox.SusInbox.cancel(app, id)
      me.jagajaga.suslik.inbox.SusInbox.bump()
      done.finish()
    }
  }
}

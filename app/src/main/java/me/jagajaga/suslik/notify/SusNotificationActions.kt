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
class SusNotificationActions : BroadcastReceiver() {
  companion object {
    private const val ACTION_REPLY = "me.jagajaga.suslik.action.REPLY"
    private const val ACTION_READ = "me.jagajaga.suslik.action.READ"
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
  }

  override fun onReceive(context: Context, intent: Intent) {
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
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notify

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import me.jagajaga.suslik.core.SusEngine
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.TdlibManager

/**
 * What notifications look like (design 13): the chat's own picture (its topic emoji on its colour, as in the chat
 * list) for replies, Suslik's picture for the bot's own notifications.
 */
object SusNotifyLook {
  private const val SIZE = 192

  @JvmStatic
  fun suslik(context: Context): Icon = Icon.createWithResource(context, R.drawable.suslik_avatar)

  /** The chat's picture: its generated image when it is on the phone, else its emoji on its accent colour. */
  @JvmStatic
  fun chat(context: Context, chatId: Long): Icon {
    runCatching {
      val tdlib = TdlibManager.instance().current()
      val chat = tdlib.chat(chatId)
      val local = chat?.photo?.small?.local
      if (local != null && local.isDownloadingCompleted && local.path.isNotEmpty()) {
        BitmapFactory.decodeFile(local.path)?.let { return Icon.createWithBitmap(circle(it)) }
      }
      val emoji = SusEngine.avatarEmoji(chatId)
      if (!emoji.isNullOrEmpty() && chat != null) {
        return Icon.createWithBitmap(emoji(emoji, tdlib.accentColor(chat.accentColorId).primaryColor))
      }
    }
    return suslik(context)
  }

  private fun circle(src: Bitmap): Bitmap {
    val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    c.drawCircle(SIZE / 2f, SIZE / 2f, SIZE / 2f, p)
    p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
    c.drawBitmap(src, null, android.graphics.Rect(0, 0, SIZE, SIZE), p)
    return out
  }

  private fun emoji(emoji: String, color: Int): Bitmap {
    val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = color
    c.drawCircle(SIZE / 2f, SIZE / 2f, SIZE / 2f, p)
    p.color = -0x1
    p.textSize = SIZE * 0.5f
    p.textAlign = Paint.Align.CENTER
    val fm = p.fontMetrics
    c.drawText(emoji, SIZE / 2f, SIZE / 2f - (fm.ascent + fm.descent) / 2f, p)
    return out
  }
}

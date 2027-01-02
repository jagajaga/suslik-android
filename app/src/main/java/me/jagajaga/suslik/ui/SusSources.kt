/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.SparseArray
import androidx.core.content.ContextCompat
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI

/**
 * Source chips (design/depth.mjs `.chip`, `.srcs`): what a bot answer used, as links the bot already can write:
 * `[Call with Blake](suslik://meeting/<id>)`, `[Re: Intro](suslik://inbox/<id>)`, `[Note](suslik://note/<path>)`,
 * `[Report](suslik://workspace/<path>)` (a document in the assistant's workspace looks like a note). A link of
 * that kind in reading text is a small chip with a coloured disc; the answer's row sums them up as "Sources". The gateway
 * sends no separate list of sources, so an answer without such links simply has no chips.
 *
 * A web page the bot names after a sentence (core RichText, a pill) is the same chip, with the site's own icon on its
 * disc ([SiteIcons]), a globe until it is there.
 */
// feature: chat.sources
object SusSources {
  private class Look(val color: Int, val icon: Int)

  private val MEETING = Look(0xFF7E6BE0.toInt(), R.drawable.baseline_date_range_24)
  private val MAIL = Look(0xFFE0557F.toInt(), R.drawable.baseline_email_24)
  private val NOTE = Look(0xFFE08A2B.toInt(), R.drawable.baseline_description_24)
  private val PERSON = Look(0xFF2A9DB0.toInt(), R.drawable.baseline_person_24)
  private val OTHER = Look(0xFF4F86D9.toInt(), R.drawable.baseline_link_24)

  /** Whether a link is a source: one of ours, to something the bot can have read. */
  @JvmStatic fun isSource(url: String?): Boolean = url != null && url.startsWith("suslik://") && look(url) !== OTHER_NONE

  private val OTHER_NONE = Look(0, 0)
  private val WEB = Look(0xFF7B8794.toInt(), R.drawable.baseline_language_24)

  private fun look(url: String): Look {
    if (url.startsWith("https://")) return WEB
    val rest = url.removePrefix("suslik://")
    return when {
      rest.startsWith("meeting") -> MEETING
      rest.startsWith("inbox") -> MAIL
      rest.startsWith("note") || rest.startsWith("workspace") -> NOTE
      rest.startsWith("person") -> PERSON
      rest.startsWith("chat") -> OTHER
      else -> OTHER_NONE
    }
  }

  private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
  private val icons = SparseArray<Drawable>()

  private val siteIcon = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
  private val siteRect = RectF()

  /** The disc of a chip or of the row's stack, centred on (cx, cy), [ring] 0 for none; [changed] when it will look different. */
  @JvmStatic @JvmOverloads fun drawDisc(c: Canvas, url: String, cx: Float, cy: Float, ring: Int, alpha: Float, changed: Runnable? = null) {
    val l = look(url)
    if (l === OTHER_NONE) return
    val r = Screen.dp(8f).toFloat()
    val a = (alpha * 255f).toInt()
    if (ring != 0) {
      disc.color = ring
      disc.alpha = a
      c.drawCircle(cx, cy, r + Screen.dp(1.5f), disc)
    }
    val site = if (l === WEB) SiteIcons.of(url, changed) else null
    disc.color = if (site != null) -1 else l.color // a site's icon is made for a white page
    disc.alpha = a
    c.drawCircle(cx, cy, r, disc)
    if (site != null) {
      val half = Screen.dp(5.5f).toFloat()
      siteRect.set(cx - half, cy - half, cx + half, cy + half)
      siteIcon.alpha = a
      c.drawBitmap(site, null, siteRect, siteIcon)
      return
    }
    val d = icons[l.icon] ?: ContextCompat.getDrawable(UI.getContext(), l.icon)?.mutate()?.also {
      it.colorFilter = PorterDuffColorFilter(-1, PorterDuff.Mode.SRC_IN)
      icons.put(l.icon, it)
    } ?: return
    val s = Screen.dp(5.5f)
    d.setBounds((cx - s).toInt(), (cy - s).toInt(), (cx + s).toInt(), (cy + s).toInt())
    d.alpha = a
    d.draw(c)
  }

  /** Every source link of [messages], each once, in reading order. */
  @JvmStatic fun of(messages: Array<TdApi.Message>): List<Pair<String, String>> {
    val out = LinkedHashMap<String, String>()
    for (m in messages) {
      val text = (m.content as? TdApi.MessageText)?.text ?: continue
      for (e in text.entities ?: continue) {
        val url = (e.type as? TdApi.TextEntityTypeTextUrl)?.url ?: continue
        if (isSource(url) && !out.containsKey(url)) {
          out[url] = text.text.substring(e.offset, Math.min(text.text.length, e.offset + e.length))
        }
      }
    }
    return out.map { it.key to it.value }
  }
}

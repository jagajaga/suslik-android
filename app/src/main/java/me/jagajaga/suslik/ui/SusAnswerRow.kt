/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.chat.MessageView
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import java.util.concurrent.TimeUnit

/**
 * The row under a finished bot answer in Deep glass (design/depth.mjs `.acts`): copy, reply, read aloud, share, ⋮ on the
 * left, the time on the right, since plain text has no bubble to hold it. One per answer, on its last message; an answer
 * ending in a card or buttons has none. Copy, read aloud and share take the whole answer, every message since the owner's
 * last one (a long answer can come split). Drawn on the message's own canvas, like cards and keyboards.
 */
class SusAnswerRow(private val msg: TGMessage) {
  private class Action(val icon: Int, val id: Int)

  private var pressed = -1
  private var sourcesLeft = 0
  private var sourcesRight = 0
  private var downX = 0f
  private var downY = 0f

  private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
  private val drawables = arrayOfNulls<Drawable>(ACTIONS.size)

  private fun cellLeft(i: Int) = Screen.dp(LEFT_DP) + Screen.dp(CELL_DP) * i

  fun draw(c: Canvas, top: Int, width: Int) {
    val quiet = Theme.getColor(ColorId.bubbleIn_time)
    val cell = Screen.dp(CELL_DP)
    val size = Screen.dp(ICON_DP)
    val rowH = Screen.dp(HEIGHT_DP)
    for (i in ACTIONS.indices) {
      val left = cellLeft(i)
      val active = ACTIONS[i].id == ACTION_READ && ReadAloud.isReading(msg)
      if (pressed == i) {
        paint.color = quiet and 0xFFFFFF or (0x24 shl 24)
        c.drawCircle(left + cell / 2f, top + rowH / 2f, cell / 2f, paint)
      }
      val d = drawables[i] ?: ContextCompat.getDrawable(UI.getContext(), ACTIONS[i].icon)?.mutate().also { drawables[i] = it } ?: continue
      d.colorFilter = PorterDuffColorFilter(if (active) Theme.getColor(ColorId.iconActive) else quiet, PorterDuff.Mode.SRC_IN)
      val x = left + (cell - size) / 2
      val y = top + (rowH - size) / 2
      d.setBounds(x, y, x + size, y + size)
      d.draw(c)
    }
    // Sources: overlapping discs and the word, after the icons (the mockup's `.srcs`).
    val sources = SusSources.of(answerMessages(msg))
    sourcesLeft = cellLeft(ACTIONS.size) + Screen.dp(8f)
    sourcesRight = sourcesLeft
    if (sources.isNotEmpty()) {
      val r = Screen.dp(8f).toFloat()
      val step = Screen.dp(11f).toFloat()
      val shown = sources.take(3)
      val cy = top + rowH / 2f
      for (i in shown.indices) {
        SusSources.drawDisc(c, shown[i].first, sourcesLeft + r + step * i, cy, Theme.getColor(ColorId.background), 1f)
      }
      timePaint.typeface = Fonts.getRobotoRegular()
      timePaint.textSize = Screen.dp(12.5f).toFloat()
      timePaint.color = Theme.getColor(ColorId.text)
      val label = Lang.getString(R.string.SuslikSources)
      val x = sourcesLeft + r * 2 + step * (shown.size - 1) + Screen.dp(8f)
      val fm0 = timePaint.fontMetrics
      c.drawText(label, x, cy - (fm0.ascent + fm0.descent) / 2f, timePaint)
      sourcesRight = (x + timePaint.measureText(label)).toInt()
    }
    timePaint.typeface = Fonts.getRobotoRegular()
    timePaint.textSize = Screen.dp(11.5f).toFloat()
    timePaint.color = quiet
    val time = Lang.time(msg.message.date.toLong(), TimeUnit.SECONDS)
    val fm = timePaint.fontMetrics
    c.drawText(time, width - Screen.dp(RIGHT_DP) - timePaint.measureText(time), top + rowH / 2f - (fm.ascent + fm.descent) / 2f, timePaint)
  }

  fun onTouchEvent(view: View, e: MotionEvent, top: Int): Boolean {
    val cell = Screen.dp(CELL_DP)
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        if (e.y < top || e.y > top + Screen.dp(HEIGHT_DP)) return false
        val i = ((e.x - Screen.dp(LEFT_DP)) / cell).toInt()
        if (sourcesRight > sourcesLeft && e.x >= sourcesLeft && e.x <= sourcesRight) {
          pressed = SOURCES; downX = e.x; downY = e.y
          return true
        }
        if (e.x < Screen.dp(LEFT_DP) || i !in ACTIONS.indices) return false
        pressed = i; downX = e.x; downY = e.y
        msg.invalidate()
        return true
      }
      MotionEvent.ACTION_MOVE -> {
        if (pressed < 0) return false
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        if (Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop) { pressed = -1; msg.invalidate(); return false }
        return true
      }
      MotionEvent.ACTION_UP -> {
        val i = pressed
        if (i < 0) return false
        pressed = -1
        msg.invalidate()
        view.playSoundEffect(android.view.SoundEffectConstants.CLICK)
        if (i == SOURCES) openSources() else run(ACTIONS[i].id)
        return true
      }
      MotionEvent.ACTION_CANCEL -> {
        if (pressed >= 0) { pressed = -1; msg.invalidate() }
        return false
      }
    }
    return false
  }

  /** One source opens at once; several are listed by their titles. */
  private fun openSources() {
    val c = msg.messagesController()
    val sources = SusSources.of(answerMessages(msg))
    val open = { url: String -> c.tdlib().ui().openUrl(c, url, null) }
    if (sources.size == 1) { open(sources[0].first); return }
    val ids = IntArray(sources.size) { it + 1 }
    c.showOptions(ids, sources.map { it.second }.toTypedArray()) { _, id ->
      open(sources[id - 1].first)
      true
    }
  }

  private fun run(id: Int) {
    val c = msg.messagesController()
    val all = answerMessages(msg)
    when (id) {
      ACTION_COPY -> UI.copyText(answerText(msg), R.string.CopiedText)
      ACTION_REPLY -> SusMessageActions.handle(c, R.id.btn_suslikReply, arrayOf(msg.message))
      ACTION_READ -> ReadAloud.toggle(msg, answerText(msg))
      ACTION_SHARE -> SusMessageActions.handle(c, R.id.btn_suslikShareSheet, all)
      ACTION_MORE -> {
        val ids = me.vkryl.core.collection.IntList(6)
        val icons = me.vkryl.core.collection.IntList(6)
        val strings = org.thunderdog.challegram.util.StringList(6)
        val tag = MessageView.fillMessageOptions(c, msg, null, ids, icons, strings, false)
        if (!ids.isEmpty) c.showMessageOptions(msg, ids.get(), strings.get(), icons.get(), tag, null, false)
      }
    }
  }

  /** Android's own speech engine: nothing to download, off when the app leaves, another tap stops it. */
  private object ReadAloud {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var reading: TGMessage? = null
    private var pending: String? = null

    fun isReading(m: TGMessage) = reading === m

    fun toggle(m: TGMessage, text: String) {
      val was = reading
      stop()
      if (was === m) return
      reading = m
      m.invalidate()
      val engine = tts ?: TextToSpeech(UI.getContext().applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) pending?.let { speak(it) } else { UI.showToast(R.string.Error, android.widget.Toast.LENGTH_SHORT); finish() }
        pending = null
      }.also {
        tts = it
        it.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
          override fun onStart(utteranceId: String?) {}
          override fun onDone(utteranceId: String?) { UI.post { finish() } }
          @Deprecated("Deprecated in Java")
          override fun onError(utteranceId: String?) { UI.post { finish() } }
        })
      }
      if (ready) { engine.let { speak(text) } } else pending = text
    }

    private fun speak(text: String) {
      val engine = tts ?: return
      // Russian or the phone's language, by the text's own letters.
      val cyrillic = text.count { it in 'а'..'я' || it in 'А'..'Я' }
      engine.language = if (cyrillic * 3 > text.length) java.util.Locale("ru") else java.util.Locale.getDefault()
      // Long answers: TextToSpeech takes a limited length at a time.
      val max = TextToSpeech.getMaxSpeechInputLength()
      var i = 0
      var mode = TextToSpeech.QUEUE_FLUSH
      var part = 0
      while (i < text.length) {
        val end = Math.min(text.length, i + max)
        val cut = if (end == text.length) end else text.lastIndexOf(' ', end).let { if (it > i) it else end }
        engine.speak(text.substring(i, cut), mode, null, if (cut >= text.length) "last" else "part${part++}")
        mode = TextToSpeech.QUEUE_ADD
        i = cut
      }
    }

    private fun stop() {
      tts?.stop()
      finish()
    }

    private fun finish() {
      val m = reading
      reading = null
      m?.invalidate()
    }
  }

  companion object {
    const val HEIGHT_DP = 32f
    private const val CELL_DP = 34f
    private const val ICON_DP = 19f
    private const val LEFT_DP = 10f
    private const val RIGHT_DP = 18f

    private const val SOURCES = 100
    private const val ACTION_COPY = 0
    private const val ACTION_REPLY = 1
    private const val ACTION_READ = 2
    private const val ACTION_SHARE = 3
    private const val ACTION_MORE = 4

    private val ACTIONS = arrayOf(
      Action(R.drawable.baseline_content_copy_24, ACTION_COPY),
      Action(R.drawable.baseline_reply_24, ACTION_REPLY),
      Action(R.drawable.baseline_volume_up_24, ACTION_READ),
      Action(R.drawable.baseline_share_24, ACTION_SHARE),
      Action(R.drawable.baseline_more_vert_24, ACTION_MORE),
    )

    /** Every message of the answer [m] ends: back to the owner's last message. In reading order. */
    @JvmStatic fun answerMessages(m: TGMessage): Array<TdApi.Message> {
      val adapter = m.manager().adapter ?: return m.allMessages
      val out = ArrayList<TdApi.Message>()
      var i = adapter.indexOfMessageContainer(m.id)
      if (i < 0) return m.allMessages
      while (i < adapter.messageCount) {
        val item = adapter.getMessage(i) ?: break
        if (item.isOutgoing || !item.isSuslikPlain) break
        out.addAll(0, item.allMessages.toList())
        i++ // index 0 is the newest
      }
      return if (out.isEmpty()) m.allMessages else out.toTypedArray()
    }

    private fun answerText(m: TGMessage): String =
      answerMessages(m).mapNotNull { (it.content as? TdApi.MessageText)?.text?.text }.joinToString("\n\n")

    /** Whether the row is shown for [m]. The reply must have finished: no row jumping in under a growing text. */
    @JvmStatic fun wanted(m: TGMessage): Boolean {
      val message = m.message
      return !me.jagajaga.suslik.core.TdFactory.isStreaming(message.chatId, message.id)
    }
  }
}

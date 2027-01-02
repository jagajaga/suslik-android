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
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import me.jagajaga.suslik.core.ReadAloud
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
 * ending in a card or buttons has none. Read aloud: [SusReadAloud] (tap play/pause, hold to stop, a ring shows how far it
 * got). Copy, read aloud and share take the whole answer, every message since the owner's
 * last one (a long answer can come split). Drawn on the message's own canvas, like cards and keyboards.
 */
// feature: chat.answer_row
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
      if (exporting) break // a picture of the message (SusShare.exportPicture) shows what was said, not the buttons
      val left = cellLeft(i)
      val phase = if (ACTIONS[i].id == ACTION_READ) SusReadAloud.phase(msg) else ReadAloud.Phase.IDLE
      val active = phase != ReadAloud.Phase.IDLE
      if (pressed == i) {
        paint.color = quiet and 0xFFFFFF or (0x24 shl 24)
        c.drawCircle(left + cell / 2f, top + rowH / 2f, cell / 2f, paint)
      }
      if (active) {
        SusReadAloud.attach(msg)
        drawReadRing(c, left + cell / 2f, top + rowH / 2f, phase)
      }
      val d = if (active) readIcon(phase) ?: continue
        else drawables[i] ?: ContextCompat.getDrawable(UI.getContext(), ACTIONS[i].icon)?.mutate().also { drawables[i] = it } ?: continue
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

  private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
  private var readIcons = arrayOfNulls<Drawable>(2)
  private val ringBox = android.graphics.RectF()

  /** Playing: pause; paused or loading: play (a tap resumes; while loading it cancels). */
  private fun readIcon(phase: ReadAloud.Phase): Drawable? {
    val i = if (phase == ReadAloud.Phase.PLAYING) 0 else 1
    return readIcons[i] ?: ContextCompat.getDrawable(UI.getContext(),
      if (i == 0) R.drawable.baseline_pause_24 else R.drawable.baseline_play_arrow_36_white)?.mutate().also { readIcons[i] = it }
  }

  /**
   * Around the read button while it reads: a faint track and the part played in the accent; loading = a short arc
   * that turns (the row redraws itself while it does).
   */
  private fun drawReadRing(c: Canvas, cx: Float, cy: Float, phase: ReadAloud.Phase) {
    val r = Screen.dp(13f).toFloat()
    ringBox.set(cx - r, cy - r, cx + r, cy + r)
    ringPaint.strokeWidth = Screen.dp(2f).toFloat()
    val accent = Theme.getColor(ColorId.iconActive)
    ringPaint.color = accent and 0xFFFFFF or (0x33 shl 24)
    c.drawCircle(cx, cy, r, ringPaint)
    ringPaint.color = accent
    if (phase == ReadAloud.Phase.LOADING) {
      val turn = (android.os.SystemClock.uptimeMillis() % 1000L) * 360f / 1000f
      c.drawArc(ringBox, turn - 90f, 70f, false, ringPaint)
      msg.invalidate()
    } else {
      val sweep = 360f * SusReadAloud.progress(msg)
      if (sweep > 0.5f) c.drawArc(ringBox, -90f, sweep, false, ringPaint)
    }
  }

  private val stopOnHold = Runnable {
    if (pressed >= 0 && ACTIONS.getOrNull(pressed)?.id == ACTION_READ && SusReadAloud.stop(msg)) {
      pressed = -1
      heldStop = true
      holdView?.get()?.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
      msg.invalidate()
    }
  }
  private var heldStop = false
  private var holdView: java.lang.ref.WeakReference<View>? = null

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
        heldStop = false
        // Holding the read button while it reads stops it.
        if (ACTIONS[i].id == ACTION_READ && SusReadAloud.phase(msg) != ReadAloud.Phase.IDLE) {
          view.removeCallbacks(stopOnHold)
          holdView = java.lang.ref.WeakReference(view)
          view.postDelayed(stopOnHold, ViewConfiguration.getLongPressTimeout().toLong())
        }
        msg.invalidate()
        return true
      }
      MotionEvent.ACTION_MOVE -> {
        if (pressed < 0) return false
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        if (Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop) { pressed = -1; view.removeCallbacks(stopOnHold); msg.invalidate(); return false }
        return true
      }
      MotionEvent.ACTION_UP -> {
        view.removeCallbacks(stopOnHold)
        if (heldStop) { heldStop = false; return true }
        val i = pressed
        if (i < 0) return false
        pressed = -1
        msg.invalidate()
        view.playSoundEffect(android.view.SoundEffectConstants.CLICK)
        if (i == SOURCES) openSources() else run(ACTIONS[i].id)
        return true
      }
      MotionEvent.ACTION_CANCEL -> {
        view.removeCallbacks(stopOnHold)
        heldStop = false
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
      ACTION_READ -> SusReadAloud.tap(msg, answerText(msg))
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

  companion object {
    /** True while a message is drawn into its exported picture: the row keeps its sources and time, without the buttons. */
    @JvmField var exporting = false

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

    /** Read aloud [m]'s answer, as its button does (the demo's capture link). */
    @JvmStatic fun readAloud(m: TGMessage) = SusReadAloud.tap(m, answerText(m))

    // A reply with a table or code copies as written (the markdown): on screen a table may be stacked rows and a wide
    // code line cut with "…", which is not what should land in the clipboard.
    private fun answerText(m: TGMessage): String =
      answerMessages(m).mapNotNull { msg ->
        val shown = (msg.content as? TdApi.MessageText)?.text?.text ?: return@mapNotNull null
        val source = me.jagajaga.suslik.core.SusEngine.sourceText(msg.chatId, msg.id)?.let { me.jagajaga.suslik.core.Markdown.withoutDrawings(it) } // a drawing is its title
        if (source != null && (source.contains("```") || source.contains("~~~") || me.jagajaga.suslik.core.Markdown.tables(source).isNotEmpty())) source else shown
      }.joinToString("\n\n")

    /** Whether the row is shown for [m]. The reply must have finished: no row jumping in under a growing text. */
    @JvmStatic fun wanted(m: TGMessage): Boolean {
      val message = m.message
      return !me.jagajaga.suslik.core.TdFactory.isStreaming(message.chatId, message.id)
    }
  }
}

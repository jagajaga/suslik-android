/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.BackgroundWork
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.ThinkingSteps
import me.jagajaga.suslik.ui.glass.DeepGlass
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.ExpressiveChat
import me.jagajaga.suslik.ui.glass.ExpressiveText
import me.jagajaga.suslik.ui.glass.ExpressiveWave
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.chat.MessageView
import org.thunderdog.challegram.component.chat.MessagesAdapter
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController
import kotlin.math.max
import kotlin.math.min

/**
 * Background work in a chat (tasks the bot runs as sub-agents, [BackgroundWork]), part of the chat's live elements
 * ([SusThinkingDecoration] makes the list space, draws it under the live thinking element and passes taps; the look is
 * [SusLivePainter]'s, the thinking steps' own), so it scrolls with the messages:
 *
 * - each running task: a card at the end of the chat, under the newest message, shaped like an incoming bubble: the
 *   title, its clock counting on, the current step with the shimmer and the kind's icon, "Fable 5.2 · high · 12 steps";
 *   a tap opens the steps so far and Stop.
 * - each finished task: one centred line in the date pill's colours ("Done · 18 min · <title>", "Failed: <why> ·
 *   <title>") under the newest message from before it ended; a tap shows its steps and result in the steps sheet.
 */
// feature: chat.background_work
internal class SusBackgroundCards(
  private val c: MessagesController,
  private val list: RecyclerView,
  private val painter: SusLivePainter,
  private val shimmer: SusShimmer,
  private val relayout: () -> Unit,
  private val gapUnder: (View) -> Int,
) : BackgroundWork.Listener {

  companion object {
    private val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
    private const val MAX_ROWS = 10

    /** Demo captures: cards open with their steps. */
    @JvmStatic var demoExpanded = false

    private var last: java.lang.ref.WeakReference<SusBackgroundCards>? = null

    /** Demo captures: the sheet of the newest finished task of the chat on screen. */
    @JvmStatic
    fun demoSheet() {
      val d = last?.get() ?: return
      d.finished.lastOrNull { !it.failed() }?.let { d.showSheet(it) }
    }
  }

  /** A card on screen: [presence] 0..1 (appearing, leaving), [expand] 0..1 (steps open). */
  private class Card(var item: BackgroundWork.Item) {
    var presence = 0f
    var expand = 0f
    var expanded = false
    var leaving = false
    var presenceAnim: ValueAnimator? = null
    var expandAnim: ValueAnimator? = null
  }

  private var chatId = 0L
  private val cards = LinkedHashMap<String, Card>()
  private var finished: List<BackgroundWork.Item> = emptyList()

  private val cardRects = ArrayList<Pair<RectF, Card>>()
  private val stopRects = ArrayList<Pair<RectF, Card>>()
  private val rowRects = ArrayList<Pair<RectF, BackgroundWork.Item>>()
  private var downX = 0f
  private var downY = 0f
  private var downTarget: Any? = null

  private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
  private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
  private val smallPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
  private val line = Paint(Paint.ANTI_ALIAS_FLAG)
  private val tmp = RectF()

  fun setChat(id: Long) {
    last = java.lang.ref.WeakReference(this)
    if (chatId == id) return
    chatId = id
    for (card in cards.values) { card.presenceAnim?.cancel(); card.expandAnim?.cancel() }
    cards.clear()
    for (it in BackgroundWork.running(id)) cards[it.id] = Card(it).apply { presence = 1f; expanded = demoExpanded; expand = if (expanded) 1f else 0f }
    finished = BackgroundWork.finished(id)
    relayout()
  }

  // ------------------------------------------------------------------ state

  override fun onBackgroundChanged(chatId: Long) {
    if (chatId != this.chatId) return
    UI.post { if (!c.isDestroyed && chatId == this.chatId) sync() }
  }

  private fun sync() {
    val running = BackgroundWork.running(chatId)
    val ids = running.map { it.id }.toSet()
    for (item in running) {
      val card = cards[item.id]
      if (card == null) {
        val fresh = Card(item).apply { expanded = demoExpanded; expand = if (expanded) 1f else 0f }
        cards[item.id] = fresh
        animatePresence(fresh, 1f)
      } else {
        card.item = item
        if (card.leaving) { card.leaving = false; animatePresence(card, 1f) }
        if (demoExpanded && !card.expanded) { val follow = atBottom(); card.expanded = true; card.expand = 1f; if (follow) keepBottomInView() } // captures
      }
    }
    // Finished (or gone): the card closes; its one-line row is in its place by when it ended.
    for (card in cards.values) if (card.item.id !in ids && !card.leaving) { card.leaving = true; animatePresence(card, 0f) }
    finished = BackgroundWork.finished(chatId)
    relayout()
  }

  /** At the end of the chat: true when the list shows its newest end (a growing card should stay in view). */
  private fun atBottom() = !list.canScrollVertically(1)

  /** After a layout: the newest message's space (cards included) back into view when it grew past the bottom. */
  private fun keepBottomInView(tries: Int = 4) {
    list.post {
      // The decoration's new space is there only after the list laid out again.
      if ((list.isLayoutRequested || list.isComputingLayout) && tries > 0) { keepBottomInView(tries - 1); return@post }
      val lm = list.layoutManager ?: return@post
      for (i in 0 until list.childCount) {
        val v = list.getChildAt(i)
        if (list.getChildAdapterPosition(v) != 0) continue
        val over = lm.getDecoratedBottom(v) - (list.height - list.paddingBottom)
        if (over > 0) list.scrollBy(0, over)
        return@post
      }
    }
  }

  private fun animatePresence(card: Card, to: Float) {
    card.presenceAnim?.cancel()
    val follow = to > 0f && atBottom()
    card.presenceAnim = ValueAnimator.ofFloat(card.presence, to).apply {
      duration = if (to > 0f) 320L else 280L
      interpolator = EASE
      addUpdateListener { card.presence = it.animatedValue as Float; relayout(); if (follow) keepBottomInView() }
      addListener(object : android.animation.AnimatorListenerAdapter() {
        override fun onAnimationEnd(animation: android.animation.Animator) {
          if (card.presenceAnim !== animation) return
          card.presenceAnim = null
          if (card.leaving && card.presence == 0f) { cards.remove(card.item.id); relayout() }
        }
      })
      start()
    }
  }

  private fun toggle(card: Card) {
    card.expanded = !card.expanded
    card.expandAnim?.cancel()
    val follow = card.expanded && atBottom()
    card.expandAnim = ValueAnimator.ofFloat(card.expand, if (card.expanded) 1f else 0f).apply {
      duration = 280L
      interpolator = EASE
      addUpdateListener { card.expand = it.animatedValue as Float; relayout(); if (follow) keepBottomInView() }
      start()
    }
  }

  // ------------------------------------------------------------------ geometry

  private fun dp(v: Float) = Screen.dp(v).toFloat()
  private val pad get() = dp(10f)
  private val collapsedH get() = dp(92f)
  private val rowH get() = dp(32f)
  private val stopH get() = dp(42f)
  private val cardGap get() = dp(6f)
  private val pillH get() = dp(24f)
  private val pillGap get() = dp(6f)

  private fun rows(item: BackgroundWork.Item) =
    if (item.steps.size <= MAX_ROWS) item.steps else item.steps.subList(item.steps.size - MAX_ROWS, item.steps.size)

  private fun cardHeight(card: Card): Float {
    val item = card.item
    val n = rows(item).size
    val open = (if (n > 0) dp(4f) + n * rowH + dp(4f) else 0f) + (if (item.canCancel) stopH else 0f)
    return collapsedH + card.expand * open
  }

  private fun cardsHeight(): Float = cards.values.sumOf { ((cardHeight(it) + cardGap) * it.presence).toDouble() }.toFloat()

  /** Finished tasks whose row goes under [m] (at adapter [position]): the newest message from before each ended. */
  private fun rowsUnder(m: TGMessage, position: Int): List<BackgroundWork.Item> {
    if (finished.isEmpty() || position < 0) return emptyList()
    val newer = (list.adapter as? MessagesAdapter)?.getMessage(position - 1)
    val newerDate = if (position == 0 || newer == null) -1L else newer.comparingDate.toLong()
    return finished.filter { BackgroundWork.rowAfter(it, m.comparingDate.toLong(), newerDate) }
  }

  /** List space under [m] (at adapter [position]): its finished tasks' lines, and the running cards under the newest. */
  fun spaceUnder(m: TGMessage, position: Int): Float {
    if (m.chatId != chatId) return 0f
    var extra = rowsUnder(m, position).size * (pillH + pillGap)
    if (position == 0 && cards.isNotEmpty()) extra += cardsHeight() + dp(2f)
    return extra
  }

  // ------------------------------------------------------------------ drawing

  /** Draws under each message (below its live thinking element); true while something animates. */
  fun draw(canvas: Canvas, parent: RecyclerView, left: Float, bubbles: Boolean, dateBg: Int, dateText: Int): Boolean {
    cardRects.clear()
    stopRects.clear()
    rowRects.clear()
    if (cards.isEmpty() && finished.isEmpty()) return false
    var animating = false
    val now = System.currentTimeMillis()
    for (i in 0 until parent.childCount) {
      val v = parent.getChildAt(i)
      val m = (v as? MessageView)?.message ?: continue
      if (m.chatId != chatId) continue
      val position = parent.getChildAdapterPosition(v)
      var y = v.bottom + v.translationY + gapUnder(v)
      for (item in rowsUnder(m, position)) {
        drawRow(canvas, item, parent.width, y + pillGap, dateBg, dateText)
        y += pillH + pillGap
      }
      if (position == 0 && cards.isNotEmpty()) {
        y += dp(2f)
        for (card in cards.values) {
          if (card.presence <= 0f) continue
          drawCard(canvas, card, left, y + cardGap * card.presence, parent.width, bubbles, now)
          y += (cardHeight(card) + cardGap) * card.presence
          animating = true
        }
      }
    }
    return animating
  }

  /** A finished task's line: centred, in the date pill's colours, like Telegram's service messages. */
  private fun drawRow(canvas: Canvas, item: BackgroundWork.Item, width: Int, top: Float, bg: Int, fg: Int) {
    smallPaint.typeface = Fonts.getRobotoMedium()
    smallPaint.textSize = dp(12.5f)
    val status = BackgroundWork.finishedLine(item)
    val maxText = min(width - dp(64f), dp(420f))
    val full = "$status · ${item.title}"
    val text = TextUtils.ellipsize(full, smallPaint, maxText, TextUtils.TruncateAt.END).toString()
    val icon = dp(14f)
    val w = icon + dp(5f) + smallPaint.measureText(text) + dp(20f)
    val left = (width - w) / 2f
    tmp.set(left, top, left + w, top + pillH)
    painter.pill(canvas, tmp, if (bg != 0) bg else Theme.getColor(ColorId.bubble_date), 1f)
    val color = if (fg != 0) fg else Theme.getColor(ColorId.bubble_dateText)
    val res = when {
      item.failed() -> R.drawable.baseline_close_18
      item.cancelled() -> R.drawable.baseline_stop_24
      else -> R.drawable.baseline_check_18
    }
    drawIcon(canvas, res, left + dp(10f), top + (pillH - icon) / 2, color, icon)
    smallPaint.color = color
    canvas.drawText(text, left + dp(10f) + icon + dp(5f), top + pillH / 2 - (smallPaint.descent() + smallPaint.ascent()) / 2, smallPaint)
    rowRects.add(RectF(tmp).apply { inset(-dp(4f), -dp(3f)) } to item)
  }

  private fun drawCard(canvas: Canvas, card: Card, left: Float, top: Float, parentWidth: Int, bubbles: Boolean, now: Long) {
    val item = card.item
    val alpha = (card.presence / 0.8f).coerceIn(0f, 1f)
    if (alpha <= 0f) return
    val icon = dp(18f)
    val deep = DeepGlass.on()
    val width = min(parentWidth - left - (if (deep) dp(ExpressiveChat.SIDE) else dp(48f)), dp(440f))
    val height = cardHeight(card) * (0.85f + 0.15f * card.presence)
    val rect = RectF(left, top, left + width, top + height)

    val roles = Expressive.roles()
    val fg = roles.onSurface
    val light = roles.onSurfaceVariant
    val accent = roles.primary
    canvas.save()
    canvas.clipRect(rect.left - dp(2f), rect.top - dp(2f), rect.right + dp(2f), rect.bottom + dp(2f))
    Expressive.drawGroupRow(canvas, rect.left, rect.top, rect.right, rect.bottom, true, true, withAlpha(roles.surfaceContainer, alpha))
    val x = left + pad
    val right = left + width - pad
    // Line 1: title, clock, chevron.
    titlePaint.typeface = Fonts.getRobotoMedium()
    titlePaint.textSize = dp(15f)
    smallPaint.typeface = Fonts.getRobotoRegular()
    smallPaint.textSize = dp(13f)
    val clock = BackgroundWork.clock(item, now)
    val clockW = smallPaint.measureText(clock)
    val y1 = top + pad + dp(10f)
    val chx = right - icon / 2
    canvas.save()
    canvas.rotate(180f * card.expand, chx, y1)
    drawIcon(canvas, R.drawable.baseline_keyboard_arrow_down_24, chx - icon / 2, y1 - icon / 2, withAlpha(light, alpha), icon)
    canvas.restore()
    smallPaint.color = withAlpha(light, alpha)
    canvas.drawText(clock, right - icon - dp(6f) - clockW, y1 - (smallPaint.descent() + smallPaint.ascent()) / 2, smallPaint)
    val titleW = right - icon - dp(6f) - clockW - dp(10f) - x
    titlePaint.color = withAlpha(fg, alpha)
    canvas.drawText(TextUtils.ellipsize(item.title, titlePaint, titleW, TextUtils.TruncateAt.END).toString(), x,
      y1 - (titlePaint.descent() + titlePaint.ascent()) / 2, titlePaint)
    // Line 2: the current step, shimmering, with its kind's icon.
    val y2 = top + pad + dp(20f) + dp(4f) + dp(11f)
    if (deep) ExpressiveChat.drawWorking(canvas, x + icon / 2, y2, icon / 2, now, Expressive.roles().primary, alpha)
    else drawIcon(canvas, SusThinking.icon(item.step?.kind ?: "agent"), x, y2 - icon / 2, withAlpha(accent, alpha), icon)
    textPaint.typeface = Fonts.getRobotoRegular()
    textPaint.textSize = dp(14f)
    val tx = x + icon + dp(8f)
    val stepText = TextUtils.ellipsize(BackgroundWork.currentText(item), textPaint, right - tx, TextUtils.TruncateAt.END).toString()
    shimmer.draw(canvas, stepText, tx, y2 - (textPaint.descent() + textPaint.ascent()) / 2, textPaint, light, fg, alpha, now)
    // Line 3: model, thinking level, steps; the helper doing the current step.
    val y3 = y2 + dp(11f) + dp(2f) + dp(9f)
    smallPaint.textSize = dp(12.5f)
    smallPaint.color = withAlpha(light, alpha)
    val meta = listOf(BackgroundWork.meta(item), item.stepHelper.takeIf { it.isNotEmpty() }?.let { "helper: " + it })
      .filter { !it.isNullOrEmpty() }.joinToString(" · ")
    canvas.drawText(TextUtils.ellipsize(meta, smallPaint, right - x, TextUtils.TruncateAt.END).toString(), x,
      y3 - (smallPaint.descent() + smallPaint.ascent()) / 2, smallPaint)
    // How long it will take nobody knows: the wave runs the whole width and travels while the card is on screen.
    ExpressiveWave.draw(canvas, x, right, y3 + dp(18f), 1f, ExpressiveWave.phase(1f),
      withAlpha(accent, alpha), withAlpha(roles.outlineVariant, alpha))
    if (card.presence >= 1f) cardRects.add(RectF(left, top, left + width, top + collapsedH) to card)

    // Open: the steps so far, then Stop.
    if (card.expand > 0f) {
      val rowsAlpha = alpha * ((card.expand - 0.25f) / 0.75f).coerceIn(0f, 1f)
      var y = top + collapsedH
      line.color = withAlpha(roles.outlineVariant, rowsAlpha)
      canvas.drawRect(x, y, right, y + max(1f, dp(0.5f)), line)
      y += dp(4f)
      val labelW = right - tx - icon - dp(8f)
      for (s in rows(item)) {
        val ry = y + rowH / 2
        drawIcon(canvas, SusThinking.icon(s.kind), x, ry - icon / 2, withAlpha(light, rowsAlpha), icon)
        val t = TextUtils.ellipsize(SusThinking.rowText(s), textPaint, labelW, TextUtils.TruncateAt.END).toString()
        val rb = ry - (textPaint.descent() + textPaint.ascent()) / 2
        if (s.running()) shimmer.draw(canvas, t, tx, rb, textPaint, light, fg, rowsAlpha, now)
        else { textPaint.color = withAlpha(fg, rowsAlpha); textPaint.shader = null; canvas.drawText(t, tx, rb, textPaint) }
        val sx = right - icon
        when {
          s.failed() -> drawIcon(canvas, R.drawable.baseline_close_18, sx, ry - icon / 2, withAlpha(ExpressiveText.danger(), rowsAlpha), icon)
          s.running() -> drawSpinner(canvas, sx + icon / 2, ry, dp(6.5f), withAlpha(accent, rowsAlpha), now)
          else -> drawIcon(canvas, R.drawable.baseline_check_18, sx, ry - icon / 2, withAlpha(accent, rowsAlpha), icon)
        }
        y += rowH
      }
      if (rows(item).isNotEmpty()) y += dp(4f)
      if (item.canCancel) {
        line.color = withAlpha(roles.outlineVariant, rowsAlpha)
        canvas.drawRect(x, y, right, y + max(1f, dp(0.5f)), line)
        val sy = y + stopH / 2
        val red = ExpressiveText.danger()
        drawIcon(canvas, R.drawable.baseline_stop_24, x, sy - icon / 2, withAlpha(ExpressiveText.danger(), rowsAlpha), icon)
        textPaint.color = withAlpha(red, rowsAlpha)
        textPaint.shader = null
        textPaint.typeface = Fonts.getRobotoMedium()
        canvas.drawText("Stop", tx, sy - (textPaint.descent() + textPaint.ascent()) / 2, textPaint)
        textPaint.typeface = Fonts.getRobotoRegular()
        if (card.expand >= 1f) stopRects.add(RectF(left, y, left + width, y + stopH) to card)
      }
    }
    canvas.restore()
  }

  private fun drawIcon(canvas: Canvas, res: Int, x: Float, y: Float, color: Int, size: Float) = painter.icon(canvas, res, x, y, color, size)

  private fun drawSpinner(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, now: Long) = painter.spinner(canvas, cx, cy, r, color, now)

  private fun withAlpha(color: Int, alpha: Float): Int = SusLivePainter.withAlpha(color, alpha)

  // ------------------------------------------------------------------ taps

  /** Taps on a card (open/close), its Stop, a finished line (its sheet); never takes the gesture from the list. */
  fun onTouch(rv: RecyclerView, e: MotionEvent) {
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        downX = e.x; downY = e.y
        downTarget = stopRects.firstOrNull { it.first.contains(e.x, e.y) }?.let { "stop" to it.second }
          ?: cardRects.firstOrNull { it.first.contains(e.x, e.y) }?.second
          ?: rowRects.firstOrNull { it.first.contains(e.x, e.y) }?.second
      }
      MotionEvent.ACTION_MOVE -> {
        val slop = ViewConfiguration.get(rv.context).scaledTouchSlop
        if (Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop) downTarget = null
      }
      MotionEvent.ACTION_UP -> {
        val t = downTarget
        downTarget = null
        when (t) {
          is Card -> toggle(t)
          is BackgroundWork.Item -> showSheet(t)
          is Pair<*, *> -> (t.second as? Card)?.let { confirmStop(it.item) }
        }
      }
      MotionEvent.ACTION_CANCEL -> downTarget = null
    }
  }

  private fun confirmStop(item: BackgroundWork.Item) {
    c.showOptions("Stop “${item.title}”? What it found so far is not sent.",
      intArrayOf(R.id.btn_suslikBackgroundStop, R.id.btn_cancel), arrayOf("Stop", org.thunderdog.challegram.core.Lang.getString(R.string.Cancel)),
      intArrayOf(ViewController.OptionColor.RED, ViewController.OptionColor.NORMAL), intArrayOf(R.drawable.baseline_stop_24, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_suslikBackgroundStop) stop(item)
      true
    }
  }

  private fun stop(item: BackgroundWork.Item) {
    c.tdlib().client().send(SusFunctions.Api("POST", "/api/v1/background/${item.id}/cancel", "{}")) { r ->
      if (r is TdApi.Error) UI.post { UI.showToast("Couldn't stop it. " + me.jagajaga.suslik.core.PlainReason.of(r, null), Toast.LENGTH_SHORT) }
    }
  }

  /** A finished task: its steps in the steps sheet, under "Done · 18 min" with its title and what it reported. */
  private fun showSheet(item: BackgroundWork.Item) {
    val run = ThinkingSteps.Run()
    run.chatId = item.chatId
    run.runId = item.id
    run.phase = ThinkingSteps.DONE
    run.startedAt = item.startedAt
    run.endedAt = item.endedAt
    run.steps.addAll(item.steps)
    val files = if (item.files.isEmpty()) null else "Files: " + item.files.joinToString(", ")
    val note = listOfNotNull(
      item.title,
      BackgroundWork.meta(item).takeIf { it.isNotEmpty() },
      item.resultSummary.takeIf { it.isNotEmpty() },
      files,
    ).joinToString("\n")
    SusThinkingSheet.show(c, run, BackgroundWork.finishedLine(item), note)
  }
}

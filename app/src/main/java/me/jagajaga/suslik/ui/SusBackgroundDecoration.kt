/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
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
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.chat.MessageView
import org.thunderdog.challegram.component.chat.MessagesAdapter
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Drawables
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Background work in a chat (tasks the bot runs as sub-agents, [BackgroundWork]), drawn by the messages list like the
 * thinking steps ([SusThinkingDecoration], whose look it shares), so it scrolls with the messages:
 *
 * - each running task: a card at the end of the chat, under the newest message (and under the bot's live thinking
 *   element when there is one), shaped like an incoming bubble: the title, its clock counting on, the current step
 *   with the shimmer and the kind's icon, "Fable 5.2 · high · 12 steps"; a tap opens the steps so far and Stop.
 * - each finished task: one centred line in the date pill's colours ("Done · 18 min · <title>", "Failed: <why> ·
 *   <title>") under the newest message from before it ended; a tap shows its steps and result in the steps sheet.
 *
 * Space is made with item offsets, so cards appearing, opening and leaving animate as list layout.
 */
// feature: chat.background_work
class SusBackgroundDecoration private constructor(private val c: MessagesController, private val list: RecyclerView) :
  RecyclerView.ItemDecoration(), RecyclerView.OnItemTouchListener, BackgroundWork.Listener {

  companion object {
    private val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
    private const val MAX_ROWS = 10

    @JvmStatic
    fun attach(c: MessagesController, list: RecyclerView, chatId: Long) {
      var d: SusBackgroundDecoration? = null
      for (i in 0 until list.itemDecorationCount) (list.getItemDecorationAt(i) as? SusBackgroundDecoration)?.let { d = it }
      val deco = d ?: SusBackgroundDecoration(c, list).also {
        list.addItemDecoration(it)
        list.addOnItemTouchListener(it)
        BackgroundWork.addListener(it)
        list.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
          override fun onViewAttachedToWindow(v: View) { BackgroundWork.addListener(it) }
          override fun onViewDetachedFromWindow(v: View) { BackgroundWork.removeListener(it) }
        })
      }
      deco.setChat(chatId)
      last = java.lang.ref.WeakReference(deco)
    }

    /** Demo captures: cards open with their steps. */
    @JvmStatic var demoExpanded = false

    private var last: java.lang.ref.WeakReference<SusBackgroundDecoration>? = null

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
  private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
  private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
  private val shimmer = SusShimmer()
  private val tmp = RectF()

  private fun ru() = java.util.Locale.getDefault().language == "ru"

  private fun setChat(id: Long) {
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
      }
    }
    // Finished (or gone): the card closes; its one-line row is in its place by when it ended.
    for (card in cards.values) if (card.item.id !in ids && !card.leaving) { card.leaving = true; animatePresence(card, 0f) }
    finished = BackgroundWork.finished(chatId)
    relayout()
  }

  private fun animatePresence(card: Card, to: Float) {
    card.presenceAnim?.cancel()
    card.presenceAnim = ValueAnimator.ofFloat(card.presence, to).apply {
      duration = if (to > 0f) 320L else 280L
      interpolator = EASE
      addUpdateListener { card.presence = it.animatedValue as Float; relayout() }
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
    card.expandAnim = ValueAnimator.ofFloat(card.expand, if (card.expanded) 1f else 0f).apply {
      duration = 280L
      interpolator = EASE
      addUpdateListener { card.expand = it.animatedValue as Float; relayout() }
      start()
    }
  }

  private fun relayout() {
    if (list.isComputingLayout) list.post { list.invalidateItemDecorations() } else list.invalidateItemDecorations()
  }

  // ------------------------------------------------------------------ geometry

  private fun dp(v: Float) = Screen.dp(v).toFloat()
  private val pad get() = dp(12f)
  private val collapsedH get() = dp(86f)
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

  private fun thinkingGap(view: View): Int {
    for (i in 0 until list.itemDecorationCount) (list.getItemDecorationAt(i) as? SusThinkingDecoration)?.let { return it.liveGapUnder(view) }
    return 0
  }

  /** Finished tasks whose row goes under [m] (at adapter [position]): the newest message from before each ended. */
  private fun rowsUnder(m: TGMessage, position: Int): List<BackgroundWork.Item> {
    if (finished.isEmpty() || position < 0) return emptyList()
    val newer = (list.adapter as? MessagesAdapter)?.getMessage(position - 1)
    val newerDate = if (position == 0 || newer == null) -1L else newer.comparingDate.toLong()
    return finished.filter { BackgroundWork.rowAfter(it, m.comparingDate.toLong(), newerDate) }
  }

  override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
    val m = (view as? MessageView)?.message ?: return
    if (m.chatId != chatId) return
    val position = parent.getChildAdapterPosition(view)
    var extra = rowsUnder(m, position).size * (pillH + pillGap)
    if (position == 0 && cards.isNotEmpty()) extra += cardsHeight() + dp(2f)
    if (extra > 0f) outRect.bottom = extra.roundToInt()
  }

  // ------------------------------------------------------------------ drawing

  override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
    cardRects.clear()
    stopRects.clear()
    rowRects.clear()
    if (cards.isEmpty() && finished.isEmpty()) return
    var left = Screen.dp(8f).toFloat()
    var dateBg = 0
    var dateText = 0
    var bubbles = true
    for (i in 0 until parent.childCount) {
      val m = (parent.getChildAt(i) as? MessageView)?.message ?: continue
      bubbles = m.useBubbles()
      if (dateBg == 0) { dateBg = m.bubbleDateBackgroundColor; dateText = m.bubbleDateTextColor }
      if (!m.isOutgoing && bubbles) { left = m.actualLeftContentEdge.toFloat(); break }
      if (!bubbles) { left = m.contentX.toFloat(); break }
    }
    var animating = false
    val now = System.currentTimeMillis()
    for (i in 0 until parent.childCount) {
      val v = parent.getChildAt(i)
      val m = (v as? MessageView)?.message ?: continue
      if (m.chatId != chatId) continue
      val position = parent.getChildAdapterPosition(v)
      var y = v.bottom + v.translationY + thinkingGap(v)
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
    if (animating) parent.postInvalidateOnAnimation() // shimmer and clocks
  }

  /** A finished task's line: centred, in the date pill's colours, like Telegram's service messages. */
  private fun drawRow(canvas: Canvas, item: BackgroundWork.Item, width: Int, top: Float, bg: Int, fg: Int) {
    smallPaint.typeface = Fonts.getRobotoMedium()
    smallPaint.textSize = dp(12.5f)
    val status = BackgroundWork.finishedLine(item, ru())
    val maxText = min(width - dp(64f), dp(420f))
    val full = "$status · ${item.title}"
    val text = TextUtils.ellipsize(full, smallPaint, maxText, TextUtils.TruncateAt.END).toString()
    val icon = dp(14f)
    val w = icon + dp(5f) + smallPaint.measureText(text) + dp(20f)
    val left = (width - w) / 2f
    tmp.set(left, top, left + w, top + pillH)
    fill.color = if (bg != 0) bg else Theme.getColor(ColorId.bubble_date)
    canvas.drawRoundRect(tmp, pillH / 2, pillH / 2, fill)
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
    val ru = ru()
    val icon = dp(18f)
    val width = min(parentWidth - left - dp(48f), dp(440f))
    val height = cardHeight(card) * (0.85f + 0.15f * card.presence)
    val rect = RectF(left, top, left + width, top + height)

    val bg = Theme.getColor(ColorId.bubbleIn_background)
    val fg = Theme.getColor(ColorId.bubbleIn_text)
    val light = Theme.getColor(ColorId.bubbleIn_time)
    val accent = Theme.getColor(ColorId.bubbleIn_textLink)
    val radius = min(dp(Theme.getBubbleDefaultRadius()), dp(18f))
    canvas.save()
    canvas.clipRect(rect.left - dp(2f), rect.top - dp(2f), rect.right + dp(2f), rect.bottom + dp(2f))
    if (bubbles) {
      fill.color = withAlpha(bg, alpha)
      canvas.drawRoundRect(rect, radius, radius, fill)
      if (Theme.getBubbleOutlineFactor() > 0f) {
        arc.strokeWidth = max(1f, Screen.dp(Theme.getBubbleOutlineSize()).toFloat())
        arc.color = withAlpha(Theme.getColor(ColorId.bubbleIn_outline), alpha * Theme.getBubbleOutlineFactor())
        canvas.drawRoundRect(rect, radius, radius, arc)
      }
    }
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
    drawIcon(canvas, SusThinking.icon(item.step?.kind ?: "agent"), x, y2 - icon / 2, withAlpha(accent, alpha), icon)
    textPaint.typeface = Fonts.getRobotoRegular()
    textPaint.textSize = dp(14f)
    val tx = x + icon + dp(8f)
    val stepText = TextUtils.ellipsize(BackgroundWork.currentText(item, ru), textPaint, right - tx, TextUtils.TruncateAt.END).toString()
    shimmer.draw(canvas, stepText, tx, y2 - (textPaint.descent() + textPaint.ascent()) / 2, textPaint, light, fg, alpha, now)
    // Line 3: model, thinking level, steps; the helper doing the current step.
    val y3 = y2 + dp(11f) + dp(2f) + dp(9f)
    smallPaint.textSize = dp(12.5f)
    smallPaint.color = withAlpha(light, alpha)
    val meta = listOf(BackgroundWork.meta(item, ru), item.stepHelper.takeIf { it.isNotEmpty() }?.let { tr("helper: ", "помощник: ") + it })
      .filter { !it.isNullOrEmpty() }.joinToString(" · ")
    canvas.drawText(TextUtils.ellipsize(meta, smallPaint, right - x, TextUtils.TruncateAt.END).toString(), x,
      y3 - (smallPaint.descent() + smallPaint.ascent()) / 2, smallPaint)
    if (card.presence >= 1f) cardRects.add(RectF(left, top, left + width, top + collapsedH) to card)

    // Open: the steps so far, then Stop.
    if (card.expand > 0f) {
      val rowsAlpha = alpha * ((card.expand - 0.25f) / 0.75f).coerceIn(0f, 1f)
      var y = top + collapsedH
      fill.color = withAlpha(Theme.getColor(ColorId.bubbleIn_separator), rowsAlpha)
      canvas.drawRect(x, y, right, y + max(1f, dp(0.5f)), fill)
      y += dp(4f)
      val labelW = right - tx - icon - dp(8f)
      for (s in rows(item)) {
        val ry = y + rowH / 2
        drawIcon(canvas, SusThinking.icon(s.kind), x, ry - icon / 2, withAlpha(light, rowsAlpha), icon)
        val t = TextUtils.ellipsize(SusThinking.rowText(s, ru), textPaint, labelW, TextUtils.TruncateAt.END).toString()
        val rb = ry - (textPaint.descent() + textPaint.ascent()) / 2
        if (s.running()) shimmer.draw(canvas, t, tx, rb, textPaint, light, fg, rowsAlpha, now)
        else { textPaint.color = withAlpha(fg, rowsAlpha); textPaint.shader = null; canvas.drawText(t, tx, rb, textPaint) }
        val sx = right - icon
        when {
          s.failed() -> drawIcon(canvas, R.drawable.baseline_close_18, sx, ry - icon / 2, withAlpha(Theme.getColor(ColorId.iconNegative), rowsAlpha), icon)
          s.running() -> drawSpinner(canvas, sx + icon / 2, ry, dp(6.5f), withAlpha(accent, rowsAlpha), now)
          else -> drawIcon(canvas, R.drawable.baseline_check_18, sx, ry - icon / 2, withAlpha(accent, rowsAlpha), icon)
        }
        y += rowH
      }
      if (rows(item).isNotEmpty()) y += dp(4f)
      if (item.canCancel) {
        fill.color = withAlpha(Theme.getColor(ColorId.bubbleIn_separator), rowsAlpha)
        canvas.drawRect(x, y, right, y + max(1f, dp(0.5f)), fill)
        val sy = y + stopH / 2
        val red = Theme.getColor(ColorId.textNegative)
        drawIcon(canvas, R.drawable.baseline_stop_24, x, sy - icon / 2, withAlpha(Theme.getColor(ColorId.iconNegative), rowsAlpha), icon)
        textPaint.color = withAlpha(red, rowsAlpha)
        textPaint.shader = null
        textPaint.typeface = Fonts.getRobotoMedium()
        canvas.drawText(tr("Stop", "Остановить"), tx, sy - (textPaint.descent() + textPaint.ascent()) / 2, textPaint)
        textPaint.typeface = Fonts.getRobotoRegular()
        if (card.expand >= 1f) stopRects.add(RectF(left, y, left + width, y + stopH) to card)
      }
    }
    canvas.restore()
  }

  private val icons = HashMap<Int, android.graphics.drawable.Drawable?>()

  private fun drawIcon(canvas: Canvas, res: Int, x: Float, y: Float, color: Int, size: Float) {
    val d = icons.getOrPut(res) { Drawables.get(list.resources, res) } ?: return
    canvas.save()
    canvas.translate(x, y)
    val s = size / max(1, d.minimumWidth).toFloat()
    canvas.scale(s, s)
    Drawables.draw(canvas, d, 0f, 0f, Paints.getPorterDuffPaint(color))
    canvas.restore()
  }

  private fun drawSpinner(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, now: Long) {
    arc.color = color
    arc.strokeWidth = dp(2f)
    tmp.set(cx - r, cy - r, cx + r, cy + r)
    canvas.drawArc(tmp, (now % 1000L) * 0.36f, 270f, false, arc)
  }

  private fun withAlpha(color: Int, alpha: Float): Int {
    val a = ((color ushr 24) * alpha.coerceIn(0f, 1f)).roundToInt()
    return (color and 0x00ffffff) or (a shl 24)
  }

  // ------------------------------------------------------------------ taps

  override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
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
    return false
  }

  override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {}
  override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {}

  private fun confirmStop(item: BackgroundWork.Item) {
    c.showOptions(tr("Stop “${item.title}”? What it found so far is not sent.", "Остановить «${item.title}»? Найденное до сих пор не придёт."),
      intArrayOf(R.id.btn_suslikBackgroundStop, R.id.btn_cancel), arrayOf(tr("Stop", "Остановить"), org.thunderdog.challegram.core.Lang.getString(R.string.Cancel)),
      intArrayOf(ViewController.OptionColor.RED, ViewController.OptionColor.NORMAL), intArrayOf(R.drawable.baseline_stop_24, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_suslikBackgroundStop) stop(item)
      true
    }
  }

  private fun stop(item: BackgroundWork.Item) {
    c.tdlib().client().send(SusFunctions.Api("POST", "/api/v1/background/${item.id}/cancel", "{}")) { r ->
      if (r is TdApi.Error) UI.post { UI.showToast(tr("Couldn't stop it: ", "Не удалось остановить: ") + r.message, Toast.LENGTH_SHORT) }
    }
  }

  /** A finished task: its steps in the steps sheet, under "Done · 18 min" with its title and what it reported. */
  private fun showSheet(item: BackgroundWork.Item) {
    val ru = ru()
    val run = ThinkingSteps.Run()
    run.chatId = item.chatId
    run.runId = item.id
    run.phase = ThinkingSteps.DONE
    run.startedAt = item.startedAt
    run.endedAt = item.endedAt
    run.steps.addAll(item.steps)
    val files = if (item.files.isEmpty()) null else tr("Files: ", "Файлы: ") + item.files.joinToString(", ")
    val note = listOfNotNull(
      item.title,
      BackgroundWork.meta(item, ru).takeIf { it.isNotEmpty() },
      item.resultSummary.takeIf { it.isNotEmpty() },
      files,
    ).joinToString("\n")
    SusThinkingSheet.show(c, run, BackgroundWork.finishedLine(item, ru), note)
  }
}

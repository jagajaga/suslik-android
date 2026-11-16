/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.comments

import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Toast
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.TextComments
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.component.chat.MessageView
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController
import kotlin.math.abs

/**
 * Comments on selected text, like review comments on a document (design/mockups/comments/comments.png). The state is
 * sus [TextComments]; this draws the highlighter over the commented fragments ([draw], from MessageView.onDraw, the
 * same place as the text selection), opens a comment when its highlight is tapped ([onTouch]), and keeps the tray, the
 * chat list and the bubbles in step when something changes ([changed]). Tray: [SusCommentsTray], list and editor:
 * [SusCommentsSheet].
 */
// feature: chat.comments.selection
object SusComments {
  private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
  private val box = android.graphics.RectF()

  private fun messageId(msg: TGMessage): Long = msg.newestMessage.id

  private fun commentsOn(msg: TGMessage): List<TextComments.Comment> {
    val store = TextComments.current()
    val chatId = msg.chatId
    if (chatId == 0L || store.count(chatId) == 0) return emptyList()
    return store.forMessage(chatId, messageId(msg))
  }

  // The highlighter

  /** The bubble's own link colour, soft: an accent that reads on incoming and outgoing bubbles in every theme. */
  private fun highlightColor(msg: TGMessage): Int {
    val accent = msg.textLinkColor
    val alpha = if (Theme.isDark()) 0x4D else 0x38
    return (accent and 0x00FFFFFF) or (alpha shl 24)
  }

  @JvmStatic
  fun draw(view: MessageView, c: Canvas, msg: TGMessage) {
    val comments = commentsOn(msg)
    if (comments.isEmpty()) return
    val selectable = msg.suslikSelectableText ?: return
    val layout = selectable.buildSelectionLayout() ?: return
    fill.color = highlightColor(msg)
    val r = Screen.dp(3f).toFloat()
    val pad = Screen.dp(1.5f).toFloat() // the first and last letters stay clear of the rounded corners
    for (range in TextComments.merged(comments, selectable.text)) {
      for (line in TextComments.joinLines(layout.rects(range[0], range[1]))) {
        box.set(line[0] - pad, line[1], line[2] + pad, line[3])
        c.drawRoundRect(box, r, r, fill)
      }
    }
  }

  // A tap on a highlight

  private var downOn: String? = null
  private var downX = 0f
  private var downY = 0f

  /** The comment under a point of the bubble, by what is painted there. */
  private fun commentAt(msg: TGMessage, x: Float, y: Float): TextComments.Comment? {
    val comments = commentsOn(msg)
    if (comments.isEmpty()) return null
    val selectable = msg.suslikSelectableText ?: return null
    val layout = selectable.buildSelectionLayout() ?: return null
    val onPaint = TextComments.merged(comments, selectable.text).any { range ->
      TextComments.joinLines(layout.rects(range[0], range[1])).any { x >= it[0] && x <= it[2] && y >= it[1] && y <= it[3] }
    }
    if (!onPaint) return null
    return TextComments.at(comments, selectable.text, layout.offsetAt(x, y))
  }

  /**
   * True when the gesture was a tap on a highlight. A long-press or a scroll that starts on one stays Telegram X's, so
   * highlighted text can still be selected and the chat scrolled from it.
   */
  @JvmStatic
  fun onTouch(view: MessageView, msg: TGMessage, e: MotionEvent): Boolean {
    val controller = msg.messagesController() ?: return false
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        downOn = null
        if (controller.inSelectMode()) return false
        val hit = commentAt(msg, e.x, e.y) ?: return false
        downOn = hit.id
        downX = e.x; downY = e.y
      }
      MotionEvent.ACTION_MOVE -> if (downOn != null) {
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        if (abs(e.x - downX) > slop || abs(e.y - downY) > slop) downOn = null
      }
      MotionEvent.ACTION_CANCEL -> downOn = null
      MotionEvent.ACTION_UP -> {
        val id = downOn ?: return false
        downOn = null
        // The gesture's own times: a busy frame between the two events is not a long press.
        if (e.eventTime - e.downTime >= ViewConfiguration.getLongPressTimeout()) return false
        view.suslikCancelTouch()
        val comment = commentsOn(msg).firstOrNull { it.id == id } ?: return true
        SusCommentsSheet.edit(controller, comment)
        return true
      }
    }
    return false
  }

  // Selected text -> a comment

  /** The selection bar's Comment: the fragment [start, end) of [msg], trimmed to what is really selected. */
  @JvmStatic
  fun compose(msg: TGMessage, start: Int, end: Int) {
    val controller = msg.messagesController() ?: return
    val text = msg.suslikSelectableText?.text ?: return
    val a = start.coerceIn(0, text.length)
    val b = end.coerceIn(a, text.length)
    val part = text.substring(a, b)
    val trimmed = part.trim()
    if (trimmed.isEmpty()) return
    val from = a + part.indexOf(trimmed)
    val to = from + trimmed.length
    val message = msg.newestMessage
    if (controller.inSelectMode()) controller.finishSelectMode(-1)
    val store = TextComments.current()
    store.onRange(msg.chatId, message.id, from, to)?.let {
      SusCommentsSheet.edit(controller, it)
      return
    }
    SusCommentsSheet.editor(controller, trimmed, "", null) { body ->
      store.add(msg.chatId, message.id, from, to, trimmed, body, message.date, !message.isOutgoing)
      changed(controller, msg.chatId)
    }
  }

  // Keeping everything in step

  /** After any change: the tray and the bubbles on screen here, the chat list's draft line and position in the engine. */
  @JvmStatic
  fun changed(controller: MessagesController, chatId: Long) {
    refresh(controller)
    controller.tdlib().client().send(SusFunctions.CommentsChanged(chatId)) { }
  }

  /** The tray and the highlights, after the list changed. */
  @JvmStatic
  fun refresh(controller: MessagesController) {
    controller.suslikUpdateComments(true)
    invalidateBubbles(controller)
  }

  private fun invalidateBubbles(controller: MessagesController) {
    val list = controller.messagesView ?: return
    for (i in 0 until list.childCount) forBubble(list.getChildAt(i)) { it.invalidate() }
  }

  private fun forBubble(v: View?, action: (MessageView) -> Unit) {
    when (v) {
      is MessageView -> action(v)
      is ViewGroup -> for (i in 0 until v.childCount) forBubble(v.getChildAt(i), action)
    }
  }

  /** The list's "jump": Telegram X's scroll to a message with its flash. A message deleted meanwhile just says so. */
  @JvmStatic
  fun jump(controller: MessagesController, c: TextComments.Comment) {
    controller.tdlib().client().send(TdApi.GetMessage(c.chatId, c.messageId)) { result ->
      UI.post {
        if (result is TdApi.Message) controller.highlightMessage(tgx.td.MessageId(result.chatId, result.id))
        else UI.showToast(tr("That message is gone", "Этого сообщения больше нет"), Toast.LENGTH_SHORT)
      }
    }
  }

  // Emulator (suslik://settings/demo-comments-…, smoke page "comments"); the offline demo only.

  private fun bubbles(controller: MessagesController): List<MessageView> {
    val out = ArrayList<MessageView>()
    val list = controller.messagesView ?: return out
    for (i in 0 until list.childCount) forBubble(list.getChildAt(i)) { out.add(it) }
    return out
  }

  /** Bot bubbles with text, newest first (the list is reversed: the lowest on screen first). */
  private fun botBubbles(controller: MessagesController): List<MessageView> = bubbles(controller)
    .filter { v -> v.message?.let { !it.isOutgoing && it.suslikSelectableText?.text?.isNotEmpty() == true } == true }
    .sortedByDescending { it.message.newestMessage.id }

  /** A range of about [fromPart]..[toPart] of a text, at word edges. */
  private fun wordRange(text: String, fromPart: Float, toPart: Float): IntArray {
    var a = (text.length * fromPart).toInt()
    var b = (text.length * toPart).toInt()
    while (a > 0 && !text[a - 1].isWhitespace()) a--
    while (b < text.length && !text[b].isWhitespace() && text[b] != '.' && text[b] != ',') b++
    return intArrayOf(a, b)
  }

  @JvmStatic
  fun demo(controller: MessagesController, what: String): Boolean {
    val store = TextComments.current()
    val chatId = controller.chatId
    val newest = botBubbles(controller).firstOrNull()?.message
    when (what) {
      "clear" -> {
        for (c in store.list(chatId)) store.remove(c.id)
        changed(controller, chatId)
      }
      // Two fragments, one on each of the two longest bot messages on screen.
      "seed" -> {
        me.jagajaga.suslik.ui.SusTextSelection.dismiss()
        // The widest first: its fragment has to wrap lines. Not the demo bot's own answers to earlier passes.
        val two = botBubbles(controller).let { all -> all.filter { !it.message.suslikSelectableText!!.text.startsWith("1. About") }.ifEmpty { all } }
          .sortedByDescending { it.message.suslikSelectableText!!.text.length }
        for (c in store.list(chatId)) store.remove(c.id)
        two.getOrNull(0)?.message?.let { m ->
          val t = m.suslikSelectableText!!.text
          val wide = wordRange(t, .2f, .8f)
          store.add(chatId, m.newestMessage.id, wide[0], wide[1], t.substring(wide[0], wide[1]), tr("Is this still true?", "Это всё ещё так?"), m.newestMessage.date, true)
        }
        two.getOrNull(1)?.message?.let { m ->
          val t = m.suslikSelectableText!!.text
          val part = wordRange(t, .4f, .55f)
          store.add(chatId, m.newestMessage.id, part[0], part[1], t.substring(part[0], part[1]), tr("Check this one first, please", "Сначала проверь это, пожалуйста"), m.newestMessage.date, true)
        }
        changed(controller, chatId)
      }
      "select" -> {
        val m = newest ?: return false
        val t = m.suslikSelectableText!!.text
        val part = wordRange(t, .3f, .7f)
        me.jagajaga.suslik.ui.SusTextSelection.demoSelect(controller, m, part[0], part[1])
      }
      "compose" -> {
        val m = newest ?: return false
        val t = m.suslikSelectableText!!.text
        val part = wordRange(t, .3f, .7f)
        compose(m, part[0], part[1])
      }
      "sheet" -> SusCommentsSheet.show(controller)
      "options" -> store.list(chatId).firstOrNull()?.let { SusCommentsSheet.options(controller, it, null) } ?: return false
      "edit" -> store.list(chatId).firstOrNull()?.let { SusCommentsSheet.edit(controller, it) } ?: return false
      "send" -> controller.suslikSendComments()
      "where" -> logGeometry(controller)
      else -> return false
    }
    return true
  }

  /** What the capture measures: the tray's box, its send button, a highlight's centre, how far the bubbles reach. */
  private fun logGeometry(controller: MessagesController) {
    val at = IntArray(2)
    val tray = controller.suslikCommentsTrayView()
    var line = "comments geometry: count ${TextComments.current().count(controller.chatId)}"
    // Only what a finger can reach: below the frosted header, above the tray.
    val visibleTop = Screen.dp(100f)
    var visibleBottom = Int.MAX_VALUE
    if (tray != null && tray.visibility == View.VISIBLE) {
      tray.getLocationOnScreen(at)
      visibleBottom = at[1]
      line += " tray ${at[0]} ${at[1]} ${at[0] + tray.width} ${at[1] + tray.height}"
      tray.sendButton.getLocationOnScreen(at)
      line += " send ${at[0] + tray.sendButton.width / 2} ${at[1] + tray.sendButton.height / 2}"
    }
    var lowest = 0
    var highlight: String? = null
    for (v in bubbles(controller)) {
      v.getLocationOnScreen(at)
      lowest = maxOf(lowest, at[1] + v.height)
      val msg = v.message ?: continue
      val comments = commentsOn(msg)
      val selectable = msg.suslikSelectableText ?: continue
      val layout = selectable.buildSelectionLayout() ?: continue
      for (range in TextComments.merged(comments, selectable.text)) {
        for (box in TextComments.joinLines(layout.rects(range[0], range[1]))) {
          val y = at[1] + (box[1] + box[3]) / 2
          if (highlight == null && y > visibleTop && y < visibleBottom) highlight = "${(at[0] + (box[0] + box[2]) / 2).toInt()} ${y.toInt()}"
        }
      }
    }
    line += " lowest $lowest"
    if (highlight != null) line += " highlight $highlight"
    android.util.Log.i("Suslik", line)
  }
}

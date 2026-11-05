/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.comments

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.PorterDuff
import android.graphics.drawable.RippleDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.StateSet
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import me.jagajaga.suslik.core.TextComments
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.glass.GlassComposer
import me.jagajaga.suslik.ui.glass.GlassDrawable
import me.vkryl.android.widget.FrameLayoutFix
import org.thunderdog.challegram.R
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.ui.MessagesController

/**
 * The glass tray above the composer (design/mockups/comments/comments.png): "3 comments · sent with your next message",
 * the latest comment's preview, and a send button. A tap opens the list ([SusCommentsSheet]). The same glass card as
 * the reply bar ([GlassComposer.replyCard]); MessagesController slides it up with the messages, like the reply bar.
 */
class SusCommentsTray(context: Context, private val owner: MessagesController) : FrameLayoutFix(context) {
  private val title = TextView(context)
  private val hint = TextView(context)
  private val chevron = ImageView(context)
  private val preview = TextView(context)
  val sendButton = ImageView(context)
  private var note = false
  private var chatId = 0L

  init {
    id = R.id.msg_commentsTray
    background = GlassComposer.replyCard()
    owner.addThemeInvalidateListener(this)

    val row = LinearLayout(context)
    row.orientation = LinearLayout.HORIZONTAL
    row.gravity = Gravity.CENTER_VERTICAL
    row.setPadding(Screen.dp(19f), Screen.dp(3f), Screen.dp(11f), 0)

    val column = LinearLayout(context)
    column.orientation = LinearLayout.VERTICAL
    val top = LinearLayout(context)
    top.orientation = LinearLayout.HORIZONTAL
    top.gravity = Gravity.CENTER_VERTICAL

    title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f)
    title.typeface = Fonts.getRobotoMedium()
    title.maxLines = 1
    title.setTextColor(Theme.getColor(ColorId.textNeutral))
    owner.addThemeTextColorListener(title, ColorId.textNeutral)
    top.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    chevron.setImageResource(R.drawable.baseline_keyboard_arrow_up_24)
    chevron.setColorFilter(Theme.getColor(ColorId.textNeutral), PorterDuff.Mode.SRC_IN)
    owner.addThemeFilterListener(chevron, ColorId.textNeutral)
    top.addView(chevron, LinearLayout.LayoutParams(Screen.dp(18f), Screen.dp(18f)).also { it.leftMargin = Screen.dp(2f); it.rightMargin = Screen.dp(4f) })

    hint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
    hint.maxLines = 1
    hint.ellipsize = TextUtils.TruncateAt.END
    hint.setTextColor(Theme.getColor(ColorId.textLight))
    owner.addThemeTextColorListener(hint, ColorId.textLight)
    top.addView(hint, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    column.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    preview.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
    preview.maxLines = 1
    preview.ellipsize = TextUtils.TruncateAt.END
    preview.setTextColor(Theme.getColor(ColorId.text))
    owner.addThemeTextColorListener(preview, ColorId.text)
    column.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = Screen.dp(1f) })
    row.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.rightMargin = Screen.dp(8f) })

    sendButton.setImageResource(R.drawable.baseline_send_24)
    sendButton.setColorFilter(0xFFFFFFFF.toInt(), PorterDuff.Mode.SRC_IN)
    sendButton.scaleType = ImageView.ScaleType.CENTER
    sendButton.background = GlassDrawable.circleSelector(BUTTON_DP, ColorId.iconActive)
    sendButton.contentDescription = tr("Send comments", "Отправить комментарии")
    sendButton.setOnClickListener { owner.suslikSendComments() }
    row.addView(sendButton, LinearLayout.LayoutParams(Screen.dp(BUTTON_DP), Screen.dp(BUTTON_DP)))
    addView(row, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

    // A press shows on the card, not as a bare rectangle round it.
    foreground = RippleDrawable(ColorStateList(arrayOf(StateSet.WILD_CARD), intArrayOf(0x20808080)), null,
      GlassComposer.replyCard().also { it.maskOnly = true })
    setOnClickListener { SusCommentsSheet.show(owner) }
    contentDescription = tr("Comments", "Комментарии")
  }

  /** Shows what a chat has pending. */
  fun bind(chatId: Long) {
    this.chatId = chatId
    val store = TextComments.current()
    val ru = java.util.Locale.getDefault().language == "ru"
    title.text = TextComments.countText(store.count(chatId), ru)
    updateHint()
    val latest = store.latest(chatId) ?: return
    val fragment = latest.quote.replace(Regex("\\s+"), " ").trim()
    val line = SpannableStringBuilder(fragment.take(80))
    line.setSpan(ForegroundColorSpan(Theme.getColor(ColorId.textNeutral)), 0, line.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    line.append(" → ").append(latest.text.replace(Regex("\\s+"), " "))
    preview.text = line
  }

  /** The composer's text goes along: the tray says so as soon as there is any. */
  fun setHasNote(hasNote: Boolean) {
    if (note == hasNote) return
    note = hasNote
    updateHint()
  }

  private fun updateHint() {
    hint.text = if (note) tr("your text goes along as a note", "ваш текст уйдёт как заметка")
    else tr("sent with your next message", "уйдут со следующим сообщением")
  }

  companion object {
    /** The card with its 3 dp above; the composer's capsule keeps its own 5 dp below. */
    const val HEIGHT_DP = 58f
    const val BUTTON_DP = 40f
  }
}

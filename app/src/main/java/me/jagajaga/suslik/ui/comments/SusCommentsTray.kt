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
import me.jagajaga.suslik.core.DraftConflicts
import me.jagajaga.suslik.core.DraftVersions
import me.jagajaga.suslik.core.TextComments
import me.jagajaga.suslik.ui.SusDraftVersions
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
 *
 * A draft changed here and on another device (sus [DraftConflicts]) has no strip of its own: with comments it is the
 * "2 versions" chip in this row; without, this row says "2 versions · Also changed on Laptop at 12:10" with Compare in
 * the send button's place. Both open the Compare sheet ([SusDraftVersions]).
 */
class SusCommentsTray(context: Context, private val owner: MessagesController) : FrameLayoutFix(context) {
  private val title = TextView(context)
  private val hint = TextView(context)
  private val chevron = ImageView(context)
  private val preview = TextView(context)
  val sendButton = ImageView(context)
  /** The "2 versions" chip next to the comments' title (feature chats.sync.drafts). */
  val versionsChip = TextView(context)
  /** Compare, in the send button's place when the row is only about the two versions. */
  val compareButton = TextView(context)
  private var versionsOnly = false
  private var note = false
  private var chatId = 0L

  private val pressMask = GlassComposer.replyCard().also { it.maskOnly = true }

  init {
    id = R.id.msg_commentsTray
    background = GlassComposer.replyCard()
    owner.addThemeInvalidateListener(this)

    val row = LinearLayout(context)
    row.orientation = LinearLayout.HORIZONTAL
    row.gravity = Gravity.CENTER_VERTICAL
    row.setPadding(Screen.dp(19f), Screen.dp(3f), Screen.dp(GlassComposer.SIDE_DP + 7f), 0)

    for (v in arrayOf(title, hint, preview)) v.includeFontPadding = false
    val column = LinearLayout(context)
    column.orientation = LinearLayout.VERTICAL
    val top = LinearLayout(context)
    top.orientation = LinearLayout.HORIZONTAL
    top.gravity = Gravity.CENTER_VERTICAL

    title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f)
    title.typeface = Fonts.getRobotoMedium()
    title.maxLines = 1
    title.ellipsize = TextUtils.TruncateAt.END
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

    versionsChip.text = DraftVersions.CHIP
    versionsChip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
    versionsChip.typeface = Fonts.getRobotoMedium()
    versionsChip.maxLines = 1
    versionsChip.gravity = Gravity.CENTER
    versionsChip.setPadding(Screen.dp(9f), 0, Screen.dp(9f), 0)
    versionsChip.setTextColor(Theme.getColor(ColorId.textLink))
    owner.addThemeTextColorListener(versionsChip, ColorId.textLink)
    versionsChip.background = chipBackground()
    versionsChip.contentDescription = "${DraftVersions.CHIP}: ${DraftVersions.COMPARE}"
    versionsChip.setOnClickListener { SusDraftVersions.show(owner) }
    versionsChip.visibility = GONE
    top.addView(versionsChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(24f)).also { it.leftMargin = Screen.dp(6f) })
    column.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    preview.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
    preview.maxLines = 1
    preview.ellipsize = TextUtils.TruncateAt.END
    preview.setTextColor(Theme.getColor(ColorId.text))
    owner.addThemeTextColorListener(preview, ColorId.text)
    column.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = Screen.dp(3f) })
    row.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.rightMargin = Screen.dp(8f) })

    setSendIcon()
    sendButton.scaleType = ImageView.ScaleType.CENTER
    sendButton.contentDescription = "Send comments"
    sendButton.setOnClickListener { owner.suslikSendComments() }
    row.addView(sendButton, LinearLayout.LayoutParams(Screen.dp(BUTTON_DP), Screen.dp(BUTTON_DP)))

    compareButton.text = DraftVersions.COMPARE
    compareButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
    compareButton.typeface = Fonts.getRobotoMedium()
    compareButton.maxLines = 1
    compareButton.gravity = Gravity.CENTER
    compareButton.setPadding(Screen.dp(14f), 0, Screen.dp(14f), 0)
    compareButton.setTextColor(Theme.getColor(ColorId.textLink))
    owner.addThemeTextColorListener(compareButton, ColorId.textLink)
    compareButton.setOnClickListener { SusDraftVersions.show(owner) }
    compareButton.visibility = GONE
    row.addView(compareButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(BUTTON_DP)))
    addView(row, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

    // A press shows on the card, not as a bare rectangle round it.
    foreground = RippleDrawable(ColorStateList(arrayOf(StateSet.WILD_CARD), intArrayOf(0x20808080)), null,
      pressMask)
    setOnClickListener { if (versionsOnly) SusDraftVersions.show(owner) else SusCommentsSheet.show(owner) }
    contentDescription = "Comments"
  }

  /** The composer's own send mark. */
  private fun setSendIcon() {
    sendButton.background = GlassDrawable.circleSelector(BUTTON_DP, if (me.jagajaga.suslik.ui.glass.DeepGlass.on()) ColorId.bubbleOut_background else ColorId.iconActive)
    if (me.jagajaga.suslik.ui.glass.DeepGlass.on()) {
      sendButton.clearColorFilter()
      sendButton.setImageDrawable(me.jagajaga.suslik.ui.glass.SymbolDrawable(me.jagajaga.suslik.ui.glass.Symbols.ARROW_UPWARD, 20f) { it.onPrimary })
    } else {
      sendButton.setImageResource(R.drawable.baseline_send_24)
      sendButton.setColorFilter(GlassComposer.onTintColor(), PorterDuff.Mode.SRC_IN)
    }
  }

  /** The theme changed to another look: the card's corners. */
  fun restyle() {
    setSendIcon()
    GlassComposer.restyle(background)
    GlassComposer.restyle(pressMask)
  }

  /** A small glass pill for the chip (the tray's own card material, a step denser). */
  private fun chipBackground(): android.graphics.drawable.Drawable =
    GlassDrawable(GlassDrawable.SHAPE_ROUND, me.jagajaga.suslik.ui.glass.Glass.STYLE_DENSE, ColorId.background, 0f, 12f)

  /** Shows what a chat has pending: its comments, and its two draft versions when there are. */
  fun bind(chatId: Long) {
    this.chatId = chatId
    val store = TextComments.current()
    val other = DraftConflicts.current().get(chatId)
    versionsOnly = other != null && store.count(chatId) == 0
    versionsChip.visibility = if (other != null && !versionsOnly) VISIBLE else GONE
    sendButton.visibility = if (versionsOnly) GONE else VISIBLE
    compareButton.visibility = if (versionsOnly) VISIBLE else GONE
    chevron.visibility = if (versionsOnly) GONE else VISIBLE
    if (versionsOnly && other != null) {
      val draft = owner.tdlib().chat(chatId)?.draftMessage
      val phoneEmpty = DraftVersions.text(draft).trim().isEmpty()
      // The line says what happened; the preview is the other copy (this phone's is in the field right below).
      title.text = DraftVersions.barLine(other, phoneEmpty)
      hint.text = ""
      preview.text = DraftVersions.oneLine(DraftVersions.device(other) + ": " + DraftVersions.otherCopy(other).text)
      contentDescription = "${title.text}. ${preview.text}"
      return
    }
    contentDescription = "Comments"
    title.text = TextComments.countText(store.count(chatId))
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
    if (versionsOnly) return
    hint.text = if (note) "your text goes along as a note"
    else "sent with your next message"
  }

  companion object {
    /** The card with its 3 dp above; the composer's capsule keeps its own 5 dp below. */
    const val HEIGHT_DP = 58f
    const val BUTTON_DP = 40f
  }
}

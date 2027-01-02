/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import me.jagajaga.suslik.core.DraftConflicts
import me.jagajaga.suslik.core.DraftVersions
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.TextComments
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.GlassDrawable
import me.vkryl.android.widget.FrameLayoutFix
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController
import org.thunderdog.challegram.widget.PopupLayout

/**
 * The Compare sheet of a draft changed here and on another device (sus [DraftConflicts], words in [DraftVersions]):
 * both copies whole, each labelled with its device and its own date and time (neither is called newer), its reply,
 * comments and files, each with Copy; then the choices. Opened from the comments tray's "2 versions" (the one bar
 * component, [me.jagajaga.suslik.ui.comments.SusCommentsTray]). A glass card like the other sheets ([Glass]).
 */
// feature: chats.sync.drafts
object SusDraftVersions {
  /** The sheet's width on a tablet (a phone's sheet, not a strip across the screen). */
  private const val MAX_WIDTH_DP = 560f

  @JvmStatic
  fun show(owner: MessagesController) {
    val chatId = owner.chatId
    val other = DraftConflicts.current().get(chatId) ?: return
    val ctx = owner.context()
    val pop = PopupLayout(ctx)
    pop.init(true)
    pop.setNeedRootInsets()

    val column = LinearLayout(ctx)
    column.orientation = LinearLayout.VERTICAL
    column.setPadding(Screen.dp(Expressive.MARGIN), 0, Screen.dp(Expressive.MARGIN), Screen.dp(Expressive.MARGIN))

    val title = text(ctx, owner, DraftVersions.SHEET_TITLE, 18f, ColorId.text, medium = true)
    me.jagajaga.suslik.ui.glass.GlassSheet.title(title)
    column.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    val draft = owner.tdlib().chat(chatId)?.draftMessage
    val phoneComments = TextComments.current().list(chatId)
    val mine = DraftVersions.phoneCopy(draft, phoneComments)
    val theirs = DraftVersions.otherCopy(other)
    val phoneEmpty = mine.text.trim().isEmpty() && phoneComments.isEmpty()
    val device = DraftVersions.device(other)
    column.addView(copyCard(ctx, owner, DraftVersions.phoneLabel(if (draft != null) draft.date * 1000L else 0L), mine, device, phoneEmpty),
      cardParams())
    column.addView(copyCard(ctx, owner, DraftVersions.otherLabel(other), theirs, device, false), cardParams())

    for (choice in DraftVersions.choices(other, phoneEmpty)) {
      val id = choice[0] as Int
      val b = text(ctx, owner, choice[1] as String, 15f, if (id == DraftVersions.USE_PHONE && phoneEmpty) ColorId.textNegative else ColorId.textLink, medium = true)
      b.gravity = Gravity.CENTER
      b.minHeight = Screen.dp(Expressive.ROW_HEIGHT)
      b.background = GlassDrawable(GlassDrawable.SHAPE_ROUND, cardStyle(), ColorId.background, 0f, Expressive.GROUP_RADIUS)
      b.setOnClickListener {
        owner.tdlib().client().send(SusFunctions.ResolveDraftConflict(chatId, id, other.signature())) { result ->
          UI.post {
            pop.hideWindow(true)
            if (result is TdApi.Error) {
              UI.showToast(me.jagajaga.suslik.core.PlainReason.of(result, null), Toast.LENGTH_LONG)
              if (DraftConflicts.current().has(chatId)) show(owner) // the newer copy, to compare again
            } else {
              owner.suslikShowChatDraft()
            }
          }
        }
      }
      column.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = Screen.dp(6f) })
    }

    val scroll = ScrollView(ctx)
    scroll.isFillViewport = false
    scroll.overScrollMode = View.OVER_SCROLL_NEVER
    scroll.addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    val root = FrameLayoutFix(ctx)
    val margin = if (Glass.on()) Glass.dp(Glass.SHEET_MARGIN_DP).toInt() else 0
    // Clear of the navigation bar or a tablet's taskbar, and no wider than a phone sheet on a tablet.
    val insets = androidx.core.view.ViewCompat.getRootWindowInsets(owner.context().window.decorView)
    val bottom = insets?.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())?.bottom ?: 0
    val width = if (Screen.currentWidth() > Screen.dp(MAX_WIDTH_DP + 2 * Glass.SHEET_MARGIN_DP)) Screen.dp(MAX_WIDTH_DP) else ViewGroup.LayoutParams.MATCH_PARENT
    root.addView(scroll, FrameLayoutFix.newParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, margin, 0, margin, margin + bottom))
    if (Glass.on()) {
      // The option sheets' card (GlassSheet): near-opaque, so the chat under it does not read through.
      scroll.background = GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_DENSE, ColorId.filling, 0f, Glass.SHEET_RADIUS_DP).also { it.overContent = true; it.page = true }
      scroll.clipToOutline = true
    } else {
      ViewSupport.setThemedBackground(scroll, ColorId.filling, owner)
    }
    root.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
    pop.showSimplePopupView(root, minOf(Screen.dp(640f), Screen.currentHeight() * 17 / 20))
  }

  /** The copies and the choices are cards on the sheet: a group of rows' colour in the flat look. */
  private fun cardStyle(): Int = if (me.jagajaga.suslik.ui.glass.DeepGlass.on()) Glass.STYLE_CARD else Glass.STYLE_DENSE

  private fun cardParams() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = Screen.dp(8f) }

  /** One copy: its label, its whole text (or "Nothing here"), what goes with it, and Copy. */
  private fun copyCard(ctx: Context, owner: MessagesController, label: String, copy: DraftVersions.Copy, device: String, empty: Boolean): View {
    val card = LinearLayout(ctx)
    card.orientation = LinearLayout.VERTICAL
    card.setPadding(Screen.dp(14f), Screen.dp(10f), Screen.dp(8f), Screen.dp(6f))
    card.background = GlassDrawable(GlassDrawable.SHAPE_ROUND, cardStyle(), ColorId.background, 0f, Expressive.GROUP_RADIUS)

    val head = LinearLayout(ctx)
    head.orientation = LinearLayout.HORIZONTAL
    head.gravity = Gravity.CENTER_VERTICAL
    val name = text(ctx, owner, label, 13.5f, me.jagajaga.suslik.ui.glass.ExpressiveRows.headerColorId(), medium = true)
    name.maxLines = 2
    name.ellipsize = TextUtils.TruncateAt.END
    head.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    if (copy.text.isNotEmpty()) {
      val copyButton = text(ctx, owner, DraftVersions.COPY, 14f, ColorId.textLink, medium = true)
      copyButton.gravity = Gravity.CENTER
      copyButton.setPadding(Screen.dp(10f), 0, Screen.dp(10f), 0)
      copyButton.minHeight = Screen.dp(40f)
      copyButton.contentDescription = "${DraftVersions.COPY}: $label"
      copyButton.setOnClickListener { copyText(ctx, copy.text) }
      head.addView(copyButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    card.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    val body = text(ctx, owner, if (empty) "Nothing here: it was sent" else copy.text.ifEmpty { "No text" }, 15.5f,
      if (empty || copy.text.isEmpty()) ColorId.textLight else ColorId.text, medium = false)
    body.setTextIsSelectable(!empty && copy.text.isNotEmpty())
    body.setLineSpacing(Screen.dp(2f).toFloat(), 1f)
    card.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also {
      it.topMargin = Screen.dp(2f)
      it.rightMargin = Screen.dp(6f)
      it.bottomMargin = Screen.dp(4f)
    })
    for (line in copy.details(device)) {
      val d = text(ctx, owner, line, 13f, ColorId.textLight, medium = false)
      card.addView(d, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.bottomMargin = Screen.dp(2f) })
    }
    return card
  }

  private fun text(ctx: Context, owner: MessagesController, s: String, sizeDp: Float, colorId: Int, medium: Boolean): TextView {
    val v = TextView(ctx)
    v.text = s
    v.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp)
    v.typeface = if (medium) Fonts.getRobotoMedium() else Fonts.getRobotoRegular()
    v.setTextColor(Theme.getColor(colorId))
    owner.addThemeTextColorListener(v, colorId)
    return v
  }

  private fun copyText(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("text", text))
    if (Build.VERSION.SDK_INT < 33) UI.showToast(R.string.CopiedText, Toast.LENGTH_SHORT)
  }

  // Emulator captures (suslik://settings/demo-draft-versions-…, smoke page "draft-versions"); the offline demo only.

  /** "seed" two versions of an invented draft in the chat on screen ("long": a long one; "sent": sent meanwhile; "comments": with comments), "sheet", "where". */
  @JvmStatic
  fun demo(owner: MessagesController, what: String): Boolean {
    val chatId = owner.chatId
    when {
      what.startsWith("seed") -> {
        owner.tdlib().client().send(SusFunctions.DemoDraftVersions(chatId, what.removePrefix("seed").removePrefix("-"))) {
          UI.post { owner.suslikShowChatDraft() }
        }
      }
      what == "sheet" -> show(owner)
      what == "where" -> {
        val tray = owner.suslikCommentsTrayView() ?: return false
        val at = IntArray(2)
        tray.getLocationOnScreen(at)
        android.util.Log.i("Suslik", "draft versions geometry: shown ${DraftConflicts.current().has(chatId)} tray ${at[0]} ${at[1]} ${at[0] + tray.width} ${at[1] + tray.height} visible ${tray.visibility == View.VISIBLE}")
      }
      else -> return false
    }
    return true
  }
}

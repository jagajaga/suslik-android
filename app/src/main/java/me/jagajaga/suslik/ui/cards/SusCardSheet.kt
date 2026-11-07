/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.cards

import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.Card
import me.jagajaga.suslik.core.CardDraft
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.GlassDrawable
import me.jagajaga.suslik.ui.glass.GlassSheet
import me.vkryl.android.widget.FrameLayoutFix
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.SettingsAdapter
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.PopupLayout
import org.thunderdog.challegram.widget.ShadowView

/**
 * The whole checklist of a card (design/mockups/interactive/01b): a Telegram X bottom sheet (PopupLayout, glass card
 * when glass is on) with the title, "n of N selected", Select all / none, one Telegram X checkbox row per item (label
 * bold, detail under it, meta after the label), and the tinted submit button with the live count pinned at the bottom.
 * Ticks are the card's draft ([CardDraft.of]), so the card in the chat shows them too. An answered card opens it
 * read-only: what was picked and the answer, no Select all / none, no button, ticks fixed.
 */
object SusCardSheet {
  fun show(msg: TGMessage, card: Card, messageId: Long, changed: () -> Unit) {
    val owner = msg.messagesController() ?: return
    val ctx = owner.context()
    val d = CardDraft.of(card)
    val readOnly = d.frozen()
    val ru = java.util.Locale.getDefault().language == "ru"
    val pop = PopupLayout(ctx)
    val glass = GlassSheet.on()
    pop.init(true)
    pop.setNeedRootInsets()

    val items = ArrayList<ListItem>()
    items.add(ListItem(ListItem.TYPE_HEADER_PADDED, R.id.btn_suslikCardTitle, 0, card.title, false).setTextColorId(ColorId.text))
    val noteText = { if (!readOnly) d.countText(ru) else listOf(d.countText(ru), card.answer?.summary ?: "").filter { it.isNotEmpty() }.joinToString(" \u00B7 ") }
    val note = ListItem(ListItem.TYPE_HEADER_MULTILINE, R.id.btn_suslikCardNote, 0, noteText(), false).setTextColorId(ColorId.textLight)
    items.add(note)
    items.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    items.add(ListItem(ListItem.TYPE_SHADOW_TOP))
    if (!readOnly) {
      items.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikCardAll, R.drawable.baseline_done_all_24, tr("Select all", "Выбрать все"), false).setTextColorId(ColorId.textNeutral))
      items.add(ListItem(ListItem.TYPE_SEPARATOR))
      items.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikCardNone, R.drawable.baseline_close_24, tr("Select none", "Снять все"), false).setTextColorId(ColorId.textNeutral))
      items.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      items.add(ListItem(ListItem.TYPE_SHADOW_TOP))
    }
    val rows = ArrayList<ListItem>()
    card.items.forEachIndexed { i, it ->
      if (i > 0) items.add(ListItem(ListItem.TYPE_SEPARATOR))
      val row = ListItem(ListItem.TYPE_CHECKBOX_OPTION_DOUBLE_LINE, R.id.btn_suslikCardItem, 0, it.label, d.isChecked(it.id)).setData(it)
      rows.add(row)
      items.add(row)
    }
    items.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))

    lateinit var adapter: SettingsAdapter
    lateinit var submit: TextView
    val refresh = {
      note.setString(noteText())
      adapter.updateValuedSettingById(R.id.btn_suslikCardNote)
      val i = adapter.indexOfViewById(R.id.btn_suslikCardNote)
      if (i >= 0) adapter.notifyItemChanged(i)
      submit.text = "✓  " + d.submitText(ru)
      submit.alpha = if (d.canSubmit()) 1f else .5f
      changed()
    }
    val click = View.OnClickListener { v ->
      if (readOnly) return@OnClickListener // answered: the list is for reading
      when (v.id) {
        R.id.btn_suslikCardItem -> {
          val item = v.tag as? ListItem ?: return@OnClickListener
          val it = item.data as? Card.Item ?: return@OnClickListener
          if (d.toggle(it.id)) {
            adapter.toggleView(v)
            item.setSelected(d.isChecked(it.id))
            refresh()
          }
        }
        R.id.btn_suslikCardAll, R.id.btn_suslikCardNone -> if (d.setAll(v.id == R.id.btn_suslikCardAll)) {
          for (r in rows) r.setSelected(d.isChecked((r.data as Card.Item).id))
          adapter.notifyItemRangeChanged(0, adapter.itemCount)
          refresh()
        }
      }
    }
    adapter = object : SettingsAdapter(owner, click, owner) {
      override fun setValuedSetting(item: ListItem, view: org.thunderdog.challegram.component.base.SettingView, isUpdate: Boolean) {
        val it = item.data as? Card.Item ?: return super.setValuedSetting(item, view, isUpdate)
        val first = it.detail.split('\n', limit = 2).first().trim()
        view.setData(listOf(first, it.meta).filter { s -> s.isNotEmpty() }.joinToString(" \u00B7 "))
      }

      override fun setHeaderText(item: ListItem, view: TextView, isUpdate: Boolean) {
        super.setHeaderText(item, view, isUpdate)
        if (view.background == null && !glass) ViewSupport.setThemedBackground(view, ColorId.filling, owner)
        view.setTextColor(Theme.getColor(item.getTextColorId(ColorId.textNeutral)))
        when (item.id) {
          R.id.btn_suslikCardTitle -> {
            view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
            view.setPadding(Screen.dp(20f), Screen.dp(14f), Screen.dp(20f), 0)
          }
          R.id.btn_suslikCardNote -> {
            view.typeface = Fonts.getRobotoRegular()
            view.setPadding(Screen.dp(20f), 0, Screen.dp(20f), Screen.dp(8f))
          }
        }
      }
    }
    adapter.setItems(items, false)

    val list = CustomRecyclerView(ctx)
    list.layoutManager = LinearLayoutManager(ctx, RecyclerView.VERTICAL, false)
    list.itemAnimator = null
    list.overScrollMode = View.OVER_SCROLL_NEVER
    list.adapter = adapter
    ViewSupport.setThemedBackground(list, ColorId.background, owner)

    // The submit button pinned under the list: tinted glass capsule with the live count.
    val footerH = if (readOnly) Screen.dp(18f) else Screen.dp(12f) + Screen.dp(48f) + Screen.dp(18f)
    submit = TextView(ctx).apply {
      gravity = Gravity.CENTER
      setTextColor(Color.WHITE)
      typeface = Fonts.getRobotoMedium()
      setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
      background = GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_TINT, ColorId.iconActive).also { it.autoStyle = false }
      setOnClickListener {
        d.problem(ru)?.let { p -> UI.showToast(p, Toast.LENGTH_SHORT); return@setOnClickListener }
        if (d.sending) return@setOnClickListener
        d.sending = true
        alpha = .5f
        msg.tdlib().client().send(SusFunctions.AnswerCard(msg.chatId, messageId, card.id, d.answerBody(Card.ACTION_SUBMIT).toString())) { r ->
          UI.post {
            d.sending = false
            if (r is TdApi.Error) {
              UI.showToast(if (r.code == 409) r.message else tr("Could not send: ", "Не отправлено: ") + r.message, Toast.LENGTH_SHORT)
              alpha = 1f
            } else {
              pop.hideWindow(true)
            }
            changed()
          }
        }
      }
    }
    val footer = FrameLayoutFix(ctx)
    if (glass) {
      // Inside the glass card, over the list's last rows: near-opaque so rows scrolling under it do not show through.
      footer.background = GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_DENSE, ColorId.filling, 0f, 0f).also { it.overContent = true }
    } else {
      ViewSupport.setThemedBackground(footer, ColorId.filling, owner)
    }
    footer.addView(submit, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(48f), Gravity.TOP, Screen.dp(14f), Screen.dp(12f), Screen.dp(14f), 0))

    val shadow = ShadowView(ctx).apply { setSimpleTopShadow(true) }
    owner.addThemeInvalidateListener(shadow)
    val root = FrameLayoutFix(ctx)
    val maxH = minOf(Screen.dp(640f), Screen.currentHeight() * 17 / 20)
    root.addView(shadow, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(7f), Gravity.TOP))
    // The list runs to the bottom (its last rows scroll clear of the button): the glass card is the list's box.
    list.setPadding(0, 0, 0, footerH)
    list.clipToPadding = false
    root.addView(list, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH - Screen.dp(7f), Gravity.TOP, 0, Screen.dp(7f), 0, 0))
    val m = if (glass) Glass.dp(Glass.SHEET_MARGIN_DP).toInt() else 0
    if (!readOnly) root.addView(footer, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, footerH, Gravity.BOTTOM, m, 0, m, 0))
    root.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH, Gravity.BOTTOM)
    refresh()
    if (glass) GlassSheet.apply(root, list, shadow) // liquid: a floating glass card
    pop.showSimplePopupView(root, maxH)
    android.util.Log.i("Suslik", "card sheet: ${card.items.size} items, read-only $readOnly")
  }
}

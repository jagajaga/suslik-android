/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.ui.glass.GlassSheet
import me.vkryl.android.widget.FrameLayoutFix
import org.thunderdog.challegram.R
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.MessagesController
import org.thunderdog.challegram.ui.SettingsAdapter
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.PopupLayout
import org.thunderdog.challegram.widget.ShadowView

/**
 * "Forward to": a scrolling glass bottom sheet of Telegram X rows, "New chat" first, then the recent chats. It was
 * Telegram X's option list, which does not scroll: with 21 rows it ran off the top of the screen, title and "New
 * chat" out of reach (owner, 2026-11-07: "bug (share to chat)"). The sheet stops at 85 % of the screen and scrolls.
 */
object SusForwardSheet {
  /** [pick] gets null for a new chat, else the chat id. */
  @JvmStatic
  fun show(owner: MessagesController, title: String, newChat: String, chatIds: List<Long>, pick: (Long?) -> Unit) {
    val ctx = owner.context()
    val glass = GlassSheet.on()
    val pop = PopupLayout(ctx)
    pop.init(true)
    pop.setNeedRootInsets()

    val items = ArrayList<ListItem>()
    items.add(ListItem(ListItem.TYPE_HEADER_PADDED, R.id.btn_suslikForwardTitle, 0, title, false).setTextColorId(ColorId.text))
    items.add(ListItem(ListItem.TYPE_SHADOW_TOP))
    items.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikForwardNew, R.drawable.baseline_edit_24, newChat, false).setTextColorId(ColorId.textNeutral))
    items.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    items.add(ListItem(ListItem.TYPE_SHADOW_TOP))
    chatIds.forEachIndexed { i, id ->
      if (i > 0) items.add(ListItem(ListItem.TYPE_SEPARATOR))
      items.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikForwardChat, R.drawable.baseline_chat_bubble_24, owner.tdlib().chatTitle(id), false).setLongId(id))
    }
    items.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))

    val click = View.OnClickListener { v ->
      val item = v.tag as? ListItem ?: return@OnClickListener
      when (v.id) {
        R.id.btn_suslikForwardNew -> { pop.hideWindow(true); pick(null) }
        R.id.btn_suslikForwardChat -> { pop.hideWindow(true); pick(item.longId) }
      }
    }
    val adapter = object : SettingsAdapter(owner, click, owner) {
      override fun setHeaderText(item: ListItem, view: TextView, isUpdate: Boolean) {
        super.setHeaderText(item, view, isUpdate)
        if (view.background == null && !glass) ViewSupport.setThemedBackground(view, ColorId.filling, owner)
        view.setTextColor(Theme.getColor(item.getTextColorId(ColorId.textNeutral)))
        if (item.id == R.id.btn_suslikForwardTitle) {
          view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
          view.setPadding(Screen.dp(20f), Screen.dp(14f), Screen.dp(20f), 0)
          view.layoutParams?.height = Screen.dp(52f)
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

    // Tall enough for every row, at most 85 % of the screen (then the list scrolls inside the sheet).
    val maxH = minOf(Screen.dp(640f), Screen.currentHeight() * 17 / 20)
    val wanted = Screen.dp(7f) + Screen.dp(52f) + Screen.dp(12f) * 2 + Screen.dp(56f) * (chatIds.size + 1) + Screen.dp(24f)
    val h = minOf(maxH, wanted)
    val shadow = ShadowView(ctx).apply { setSimpleTopShadow(true) }
    owner.addThemeInvalidateListener(shadow)
    val root = FrameLayoutFix(ctx)
    root.addView(shadow, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(7f), Gravity.TOP))
    root.addView(list, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, h - Screen.dp(7f) - Screen.dp(24f), Gravity.TOP, 0, Screen.dp(7f), 0, 0))
    val filler = View(ctx).also { ViewSupport.setThemedBackground(it, ColorId.filling, owner) }
    root.addView(filler, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(24f), Gravity.BOTTOM))
    root.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, h, Gravity.BOTTOM)
    if (glass) GlassSheet.apply(root, list, shadow, filler)
    pop.showSimplePopupView(root, h)
    android.util.Log.i("Suslik", "forward sheet: ${chatIds.size + 1} rows, ${h} of ${maxH} px")
  }
}

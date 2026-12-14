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
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.ui.glass.GlassSheet
import me.vkryl.android.widget.FrameLayoutFix
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.TD
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.ui.EditChatFolderController
import org.thunderdog.challegram.ui.SettingsAdapter
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.PopupLayout
import org.thunderdog.challegram.widget.ShadowView

/**
 * The one folder sheet. "Folders…" in a chat's ⋮ menu and "Add to folder" on a chat (owner: "in each
 * chat top menu I want to see an option to see in what folders it is"): every folder with a tick where this chat is,
 * the chat's own folders first; a tap adds or removes it there and then (the gateway's manual change, which the AI
 * never undoes). For several selected chats ([showMany]) a tap on a folder adds them all. "New folder" last in both.
 * A glass bottom sheet of Telegram X rows; it replaced Telegram X's flat "Choose a folder" list.
 */
// feature: chats.folders.manage
object SusChatFolders {
  @JvmStatic
  fun show(owner: ViewController<*>, chatId: Long) = show(owner, longArrayOf(chatId), null)

  /** Several chats (the chat list's selection): a tap on a folder adds every one of them, then [after]. */
  @JvmStatic
  fun showMany(owner: ViewController<*>, chatIds: LongArray, after: Runnable?) = show(owner, chatIds, after)

  private fun show(owner: ViewController<*>, chatIds: LongArray, after: Runnable?) {
    if (chatIds.isEmpty()) return
    val tdlib = owner.tdlib()
    val folders = tdlib.chatFolders()
    val many = chatIds.size > 1
    val chatId = chatIds[0]
    val chat = tdlib.chat(chatId) ?: return
    val ctx = owner.context()
    val glass = GlassSheet.on()
    val inFolder = { id: Int -> !many && tdlib.chat(chatId)?.positions?.any { (it.list as? TdApi.ChatListFolder)?.chatFolderId == id && it.order != 0L } == true }
    // The chat's folders first, then the rest, each part in tab order.
    val ordered = folders.filter { inFolder(it.id) } + folders.filter { !inFolder(it.id) }

    val items = ArrayList<ListItem>()
    items.add(ListItem(ListItem.TYPE_HEADER_PADDED, R.id.btn_suslikChatFolders, 0, "Folders", false).setTextColorId(ColorId.text))
    val subtitle = if (many) "%d chats".format(chatIds.size) else tdlib.chatTitle(chat)
    items.add(ListItem(ListItem.TYPE_HEADER_MULTILINE, R.id.btn_suslikChatFolderItem, 0, subtitle, false).setTextColorId(ColorId.textLight))
    items.add(ListItem(ListItem.TYPE_SHADOW_TOP))
    ordered.forEachIndexed { i, f ->
      if (i > 0) items.add(ListItem(ListItem.TYPE_SEPARATOR))
      // One chat: a tick per folder. Several: plain rows, a tap adds them all.
      items.add(if (many) ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikChatFolderItem, 0, TD.toCharSequence(f.name), false).setIntValue(f.id)
        else ListItem(ListItem.TYPE_CHECKBOX_OPTION, R.id.btn_suslikChatFolderItem, 0, TD.toCharSequence(f.name), inFolder(f.id)).setIntValue(f.id))
    }
    if (tdlib.canCreateChatFolder()) {
      if (ordered.isNotEmpty()) items.add(ListItem(ListItem.TYPE_SEPARATOR))
      items.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_createNewFolder, R.drawable.baseline_create_new_folder_24, "New folder", false).setTextColorId(ColorId.textNeutral))
    }
    items.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))

    val pop = PopupLayout(ctx)
    pop.init(true)
    pop.setNeedRootInsets()
    lateinit var adapter: SettingsAdapter
    val click = View.OnClickListener { v ->
      val item = v.tag as? ListItem ?: return@OnClickListener
      if (item.id == R.id.btn_createNewFolder) {
        pop.hideWindow(true)
        owner.context().navigation().navigateTo(EditChatFolderController.newFolder(owner.context(), tdlib, TD.newChatFolder(chatIds)))
        after?.run()
        return@OnClickListener
      }
      if (many && item.viewType == ListItem.TYPE_SETTING && item.id == R.id.btn_suslikChatFolderItem) {
        pop.hideWindow(true)
        tdlib.ui().addChatsToChatFolder(owner, item.intValue, chatIds)
        android.util.Log.i("Suslik", "chat folders: ${chatIds.size} chats added to ${item.intValue}")
        after?.run()
        return@OnClickListener
      }
      if (item.viewType != ListItem.TYPE_CHECKBOX_OPTION) return@OnClickListener
      val folderId = item.intValue
      val add = !item.isSelected
      adapter.toggleView(v)
      item.setSelected(add)
      if (add) {
        tdlib.send(TdApi.AddChatToList(chatId, TdApi.ChatListFolder(folderId))) { _, error ->
          if (error != null) UI.post { UI.showToast(me.jagajaga.suslik.core.PlainReason.of(error, null), Toast.LENGTH_SHORT) }
        }
      } else {
        tdlib.ui().removeChatFromChatFolder(folderId, chatId)
      }
      android.util.Log.i("Suslik", "chat folders: ${if (add) "added to" else "removed from"} $folderId")
    }
    adapter = object : SettingsAdapter(owner, click, owner) {
      override fun setHeaderText(item: ListItem, view: TextView, isUpdate: Boolean) {
        super.setHeaderText(item, view, isUpdate)
        if (view.background == null && !glass) ViewSupport.setThemedBackground(view, ColorId.filling, owner)
        view.setTextColor(Theme.getColor(item.getTextColorId(ColorId.textNeutral)))
        if (item.id == R.id.btn_suslikChatFolders) {
          view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
          view.setPadding(Screen.dp(20f), Screen.dp(14f), Screen.dp(20f), 0)
        } else {
          view.setPadding(Screen.dp(20f), 0, Screen.dp(20f), Screen.dp(8f))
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

    val maxH = minOf(Screen.dp(560f), Screen.currentHeight() * 17 / 20)
    val wanted = Screen.dp(7f) + Screen.dp(52f) + Screen.dp(40f) + Screen.dp(12f) * 2 + Screen.dp(56f) * (ordered.size + if (tdlib.canCreateChatFolder()) 1 else 0) + Screen.dp(24f)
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
    me.jagajaga.suslik.ui.glass.SheetWidth.cap(root) // the option sheets' width on a wide screen
    pop.showSimplePopupView(root, h)
    if (me.jagajaga.suslik.settings.SusDemo.isActive) {
      // Demo checks (smoke page folders): where each folder row is on screen, once the sheet has settled.
      UI.post({
        val at = IntArray(2)
        for (i in 0 until list.childCount) {
          val v = list.getChildAt(i)
          val it = v.tag as? ListItem ?: continue
          if (it.viewType != ListItem.TYPE_CHECKBOX_OPTION) continue
          v.getLocationOnScreen(at)
          android.util.Log.i("Suslik", "chat folders row|${it.string}|${at[0] + v.width / 2}|${at[1] + v.height / 2}")
        }
      }, 900)
    }
    android.util.Log.i("Suslik", "chat folders sheet: " + ordered.joinToString(";") { "${TD.toCharSequence(it.name)}=${if (inFolder(it.id)) "on" else "off"}" })
  }
}

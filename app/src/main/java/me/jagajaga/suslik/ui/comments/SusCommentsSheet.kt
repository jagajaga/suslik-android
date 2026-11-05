/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.comments

import android.app.AlertDialog
import android.content.DialogInterface
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.TextComments
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.glass.GlassSheet
import me.vkryl.android.widget.FrameLayoutFix
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.navigation.ViewController.OptionColor
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Keyboard
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.MessagesController
import org.thunderdog.challegram.ui.SettingsAdapter
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.MaterialEditTextGroup
import org.thunderdog.challegram.widget.PopupLayout
import org.thunderdog.challegram.widget.ShadowView

/**
 * The tray's list of pending comments (a glass bottom sheet of Telegram X rows: a row jumps, edits or removes through
 * Telegram X's option sheet; the last row sends) and the compact glass input for one comment (Telegram X's alert with
 * its text field, glass through BaseActivity.modifyAlert, at the bottom over the keyboard, the fragment quoted on top).
 */
object SusCommentsSheet {
  private fun ru() = java.util.Locale.getDefault().language == "ru"

  private fun oneLine(s: String) = s.replace(Regex("\\s+"), " ").trim()

  private fun rows(chatId: Long): ArrayList<ListItem> {
    val comments = TextComments.current().list(chatId)
    val items = ArrayList<ListItem>()
    items.add(ListItem(ListItem.TYPE_HEADER_PADDED, R.id.btn_suslikCommentsTitle, 0, TextComments.countText(comments.size, ru()), false).setTextColorId(ColorId.text))
    items.add(ListItem(ListItem.TYPE_HEADER_MULTILINE, R.id.btn_suslikCommentsNote, 0,
      tr("They go out as one message, with what is in the message field as an overall note.", "Уйдут одним сообщением, текст из поля ввода станет общей заметкой."), false).setTextColorId(ColorId.textLight))
    items.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    items.add(ListItem(ListItem.TYPE_SHADOW_TOP))
    comments.forEachIndexed { i, c ->
      if (i > 0) items.add(ListItem(ListItem.TYPE_SEPARATOR))
      items.add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikCommentsRow, R.drawable.baseline_chat_bubble_24, "${i + 1}. «${oneLine(c.quote)}»", false).setData(c))
    }
    items.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    items.add(ListItem(ListItem.TYPE_SHADOW_TOP))
    items.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikCommentsSend, R.drawable.baseline_send_24, tr("Send", "Отправить"), false).setTextColorId(ColorId.textNeutral))
    items.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    return items
  }

  @JvmStatic
  fun show(owner: MessagesController) {
    val ctx = owner.context()
    val chatId = owner.chatId
    val glass = GlassSheet.on()
    val pop = PopupLayout(ctx)
    pop.init(true)
    pop.setNeedRootInsets()
    lateinit var a: SettingsAdapter
    val refresh: () -> Unit = {
      if (TextComments.current().count(chatId) == 0) pop.hideWindow(true)
      else a.setItems(rows(chatId), false)
    }
    val click = View.OnClickListener { v ->
      when (v.id) {
        R.id.btn_suslikCommentsSend -> {
          pop.hideWindow(true)
          owner.suslikSendComments()
        }
        R.id.btn_suslikCommentsRow -> ((v.tag as? ListItem)?.data as? TextComments.Comment)?.let { c ->
          options(owner, c, pop, refresh)
        }
      }
    }
    a = object : SettingsAdapter(owner, click, owner) {
      override fun setHeaderText(item: ListItem, view: TextView, isUpdate: Boolean) {
        super.setHeaderText(item, view, isUpdate)
        if (view.background == null && !glass) ViewSupport.setThemedBackground(view, ColorId.filling, owner)
        owner.addOrUpdateThemeTextColorListener(view, item.getTextColorId(ColorId.textNeutral))
        view.setTextColor(Theme.getColor(item.getTextColorId(ColorId.textNeutral)))
        when (item.id) {
          R.id.btn_suslikCommentsTitle -> {
            view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
            view.setPadding(Screen.dp(20f), Screen.dp(14f), Screen.dp(20f), 0)
            view.layoutParams?.height = Screen.dp(52f)
          }
          R.id.btn_suslikCommentsNote -> {
            view.typeface = Fonts.getRobotoRegular()
            view.setPadding(Screen.dp(20f), 0, Screen.dp(20f), Screen.dp(8f))
          }
        }
      }

      override fun setValuedSetting(item: ListItem, view: SettingView, isUpdate: Boolean) {
        val c = item.data as? TextComments.Comment ?: return
        view.contentDescription = item.string?.toString()
        view.setData(oneLine(c.text))
        view.setIconColorId(ColorId.iconActive)
      }
    }
    a.setItems(rows(chatId), false)

    val list = CustomRecyclerView(ctx)
    list.layoutManager = LinearLayoutManager(ctx, RecyclerView.VERTICAL, false)
    list.itemAnimator = null
    list.overScrollMode = View.OVER_SCROLL_NEVER
    list.adapter = a
    ViewSupport.setThemedBackground(list, ColorId.background, owner)

    val shadow = ShadowView(ctx).apply { setSimpleTopShadow(true) }
    owner.addThemeInvalidateListener(shadow)
    val root = FrameLayoutFix(ctx)
    root.addView(shadow, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(7f), Gravity.TOP))
    root.addView(list, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP, 0, Screen.dp(7f), 0, Screen.dp(24f)))
    val filler = View(ctx).also { ViewSupport.setThemedBackground(it, ColorId.filling, owner) }
    root.addView(filler, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(24f), Gravity.BOTTOM))
    root.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
    if (glass) GlassSheet.apply(root, list, shadow, filler)
    pop.showSimplePopupView(root, minOf(Screen.dp(560f), Screen.currentHeight() * 17 / 20))
  }

  /** Jump, edit or remove one comment: Telegram X's option sheet, over the list. */
  @JvmStatic
  fun options(owner: MessagesController, c: TextComments.Comment, list: PopupLayout?, refresh: (() -> Unit)? = null) {
    owner.showOptions("«${oneLine(c.quote).take(120)}»\n${c.text}",
      intArrayOf(R.id.btn_suslikCommentJump, R.id.btn_suslikCommentEdit, R.id.btn_suslikCommentRemove),
      arrayOf(tr("Jump to the message", "Перейти к сообщению"), tr("Edit", "Изменить"), tr("Remove", "Удалить")),
      intArrayOf(OptionColor.NORMAL, OptionColor.NORMAL, OptionColor.RED),
      intArrayOf(R.drawable.baseline_gps_fixed_24, R.drawable.baseline_edit_24, R.drawable.baseline_delete_24)) { _, id ->
      when (id) {
        R.id.btn_suslikCommentJump -> {
          list?.hideWindow(true)
          SusComments.jump(owner, c)
        }
        R.id.btn_suslikCommentEdit -> edit(owner, c, refresh)
        R.id.btn_suslikCommentRemove -> {
          TextComments.current().remove(c.id)
          SusComments.changed(owner, c.chatId)
          refresh?.invoke()
        }
      }
      true
    }
  }

  /** The input for an existing comment: Save changes it, Delete removes it. */
  @JvmStatic
  fun edit(owner: MessagesController, c: TextComments.Comment, after: (() -> Unit)? = null) {
    editor(owner, c.quote, c.text, {
      TextComments.current().remove(c.id)
      SusComments.changed(owner, c.chatId)
      after?.invoke()
    }) { body ->
      TextComments.current().edit(c.id, body)
      SusComments.changed(owner, c.chatId)
      after?.invoke()
    }
  }

  /** The compact glass input: the quoted fragment, the field, Cancel / Save, and Delete when [delete] is given. */
  @JvmStatic
  fun editor(owner: MessagesController, quote: String, value: String, delete: (() -> Unit)?, save: (String) -> Unit) {
    val ctx = owner.context()
    val field = MaterialEditTextGroup(ctx, owner.tdlib())
    field.setHint(tr("Your comment", "Ваш комментарий"))
    val edit = field.editText
    edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    edit.maxLines = 5
    if (value.isNotEmpty()) {
      field.setText(value)
      edit.setSelection(value.length)
    }

    val quoted = LinearLayout(ctx)
    quoted.orientation = LinearLayout.HORIZONTAL
    val bar = View(ctx)
    bar.setBackgroundColor(Theme.getColor(ColorId.textNeutral))
    quoted.addView(bar, LinearLayout.LayoutParams(Screen.dp(3f), ViewGroup.LayoutParams.MATCH_PARENT))
    val fragment = TextView(ctx)
    fragment.text = oneLine(quote)
    fragment.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
    fragment.setTextColor(Theme.getColor(ColorId.textLight))
    fragment.maxLines = 2
    fragment.ellipsize = TextUtils.TruncateAt.END
    fragment.setPadding(Screen.dp(9f), 0, 0, Screen.dp(1f))
    quoted.addView(fragment, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

    val content = LinearLayout(ctx)
    content.orientation = LinearLayout.VERTICAL
    content.setPadding(Screen.dp(20f), Screen.dp(16f), Screen.dp(20f), 0)
    content.addView(quoted, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    content.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = Screen.dp(6f) })

    val builder = AlertDialog.Builder(ctx, Theme.dialogTheme())
      .setView(content)
      .setPositiveButton(tr("Save", "Сохранить"), null)
      .setNegativeButton(Lang.getString(R.string.Cancel)) { d, _ ->
        Keyboard.hide(edit)
        d.dismiss()
      }
    if (delete != null) builder.setNeutralButton(tr("Delete", "Удалить")) { d, _ ->
      Keyboard.hide(edit)
      d.dismiss()
      delete()
    }
    val dialog = owner.showAlert(builder)
    dialog.window?.let { w ->
      w.setGravity(Gravity.BOTTOM) // right above the keyboard, the bubble stays in sight
      w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setOnClickListener {
      val body = edit.text?.toString()?.trim().orEmpty()
      if (body.isEmpty()) {
        field.setInErrorState(true)
      } else {
        Keyboard.hide(edit)
        dialog.dismiss()
        save(body)
      }
    }
    edit.requestFocus()
    edit.post { Keyboard.show(edit) }
  }
}

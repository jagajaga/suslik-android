/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.ThinkingSteps
import me.jagajaga.suslik.settings.tr
import me.vkryl.android.widget.FrameLayoutFix
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.SettingsAdapter
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.PopupLayout
import org.thunderdog.challegram.widget.ShadowView
import java.text.DateFormat
import java.util.Date

/**
 * The steps of a finished reply ("Thought for 23 s" pill, or "Show steps" on the reply): a Telegram X bottom sheet
 * with one list row per step — the kind's icon, what it did, how long it took — as the voice progress sheet does.
 */
object SusThinkingSheet {
  private fun ru() = java.util.Locale.getDefault().language == "ru"

  /** [title] and [note] replace "Thought for 23 s" and its steps · time line (a background task's sheet). */
  fun show(owner: ViewController<*>, run: ThinkingSteps.Run, title: String? = null, note: String? = null) {
    val ctx = owner.context()
    val ru = ru()
    val pop = PopupLayout(ctx)
    val glass = me.jagajaga.suslik.ui.glass.GlassSheet.on()
    pop.init(true)
    pop.setNeedRootInsets()
    val items = ArrayList<ListItem>()
    items.add(ListItem(ListItem.TYPE_HEADER_PADDED, R.id.btn_suslikStepsTitle, 0, title ?: ThinkingSteps.thoughtFor(run, ru), false).setTextColorId(ColorId.text))
    val whenText = if (run.startedAt > 0) DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(run.startedAt)) else null
    items.add(ListItem(ListItem.TYPE_HEADER_MULTILINE, R.id.btn_suslikStepsNote, 0,
      note ?: listOfNotNull(ThinkingSteps.stepsCount(run.steps.size, ru), whenText).joinToString(" · "), false).setTextColorId(ColorId.textLight))
    items.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    items.add(ListItem(ListItem.TYPE_SHADOW_TOP))
    run.steps.forEachIndexed { i, s ->
      if (i > 0) items.add(ListItem(ListItem.TYPE_SEPARATOR))
      items.add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikStepsRow, SusThinking.icon(s.kind), SusThinking.rowText(s, ru), false).setData(s))
    }
    items.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    items.add(ListItem(ListItem.TYPE_SHADOW_TOP))
    items.add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikStepsClose, R.drawable.baseline_check_24, tr("Done", "Готово"), false).setTextColorId(ColorId.textNeutral))
    items.add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))

    val click = View.OnClickListener { v -> if (v.id == R.id.btn_suslikStepsClose) pop.hideWindow(true) }
    val a = object : SettingsAdapter(owner, click, owner) {
      override fun setHeaderText(item: ListItem, view: android.widget.TextView, isUpdate: Boolean) {
        super.setHeaderText(item, view, isUpdate)
        if (view.background == null && !glass) ViewSupport.setThemedBackground(view, ColorId.filling, owner)
        owner.addOrUpdateThemeTextColorListener(view, item.getTextColorId(ColorId.textNeutral))
        view.setTextColor(org.thunderdog.challegram.theme.Theme.getColor(item.getTextColorId(ColorId.textNeutral)))
        when (item.id) {
          R.id.btn_suslikStepsTitle -> {
            view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 20f)
            view.setPadding(Screen.dp(20f), Screen.dp(14f), Screen.dp(20f), 0)
            view.layoutParams?.height = Screen.dp(52f)
          }
          R.id.btn_suslikStepsNote -> {
            view.typeface = org.thunderdog.challegram.tool.Fonts.getRobotoRegular()
            view.setPadding(Screen.dp(20f), 0, Screen.dp(20f), Screen.dp(8f))
          }
        }
      }

      override fun setValuedSetting(item: ListItem, view: SettingView, isUpdate: Boolean) {
        val s = item.data as? ThinkingSteps.Step ?: return
        view.contentDescription = item.string?.toString()
        val took = if (s.endedAt > s.startedAt && s.startedAt > 0) ThinkingSteps.duration(s.endedAt - s.startedAt, ru) else null
        val state = when {
          s.failed() -> tr("Didn't work", "Не получилось")
          s.kind == "thinking" && s.summary.isNotEmpty() -> tr("Thought", "Размышление")
          else -> null
        }
        view.setData(listOfNotNull(state, took).joinToString(" · ").ifEmpty { tr("Done", "Готово") })
        view.setIconColorId(if (s.failed()) ColorId.iconNegative else ColorId.icon)
      }
    }
    a.setItems(items, false)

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
    if (glass) me.jagajaga.suslik.ui.glass.GlassSheet.apply(root, list, shadow, filler) // liquid: a floating glass card
    pop.showSimplePopupView(root, minOf(Screen.dp(560f), Screen.currentHeight() * 17 / 20))
  }
}

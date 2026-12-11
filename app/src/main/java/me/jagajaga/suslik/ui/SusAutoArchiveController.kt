/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.SusOrganiser
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addNote
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.ui.ListItem

/**
 * Settings ▸ Chats ▸ Auto-archive: how readily Suslik archives chats he no longer needs, one of the server's levels
 * (Gentle, Normal, Aggressive), each with its line as the server words it. A tap picks it at once (PUT level); when the
 * server refuses, the one before comes back with a toast. A raised level previews first: nothing is archived at it
 * before he approves that preview.
 */
// feature: chats.auto_archive_level
class SusAutoArchiveController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikAutoArchive
  override fun getName(): CharSequence = TITLE

  /** The level he just picked, until the server's answer (null: the server's). */
  private var picking: String? = null

  private fun levels(): List<SusOrganiser.Level> = SusChatOrganiser.view().levels

  private fun current(): String = picking ?: SusChatOrganiser.view().level

  private val onChange: () -> Unit = { if (!isDestroyed) rebuild() }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val levels = levels()
    if (levels.isEmpty()) {
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, "Your server doesn't offer auto-archive levels yet", false))
      return@buildList
    }
    addCard(levels.mapIndexed { i, l ->
      ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_RADIO, ROW_IDS[i % ROW_IDS.size], 0, l.title, false).setData(l)
    })
    addNote("Suslik never archives pinned chats, chats with a draft, or anything that waits for your answer. " +
      "An archived chat comes back when something new arrives for you. A higher level shows you what it would archive before it does.")
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    val l = item.data as? SusOrganiser.Level ?: return
    view.setName(l.title)
    view.setData(l.detail)
    view.findRadioView()?.setChecked(l.id == current(), isUpdate)
  }

  override fun onReady() {
    SusChatOrganiser.install()
    SusChatOrganiser.addListener(onChange)
    android.util.Log.i("Suslik", "auto-archive shown: ${current()} of ${levels().joinToString(",") { it.id }}")
  }

  override fun destroy() {
    super.destroy()
    SusChatOrganiser.removeListener(onChange)
  }

  override fun onClick(v: View) {
    val i = ROW_IDS.indexOf(v.id)
    val l = levels().getOrNull(i) ?: return
    if (l.id == current()) return
    val before = current()
    picking = l.id
    refreshRadios()
    SusChatOrganiser.setLevel(this, l.id) { answer ->
      picking = null
      if (answer == null) android.util.Log.i("Suslik", "auto-archive: ${l.id} refused, back to $before")
      if (!isDestroyed) refreshRadios()
    }
  }

  private fun refreshRadios() {
    ROW_IDS.forEach { refresh(it) }
  }

  companion object {
    const val TITLE = "Auto-archive"
    private val ROW_IDS = listOf(R.id.btn_suslikAutoArchiveLevel0, R.id.btn_suslikAutoArchiveLevel1, R.id.btn_suslikAutoArchiveLevel2)

    /** The Settings row's value: his level's title ("Gentle"), or null when the server has no levels (no row then). */
    @JvmStatic
    fun value(): String? {
      val v = SusChatOrganiser.view()
      if (!v.canTidy()) return null
      return v.currentLevel()?.title ?: v.levels.first().title
    }
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.widget.Toast
import me.jagajaga.suslik.core.MeetingExport
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusShare
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.SettingsWrapBuilder
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import java.io.File

/**
 * Meetings shared as Markdown files (owner, 2026-11-18: "let me mass share transcript+summary files"), from the
 * Meetings selection header and a meeting's ⋮ menu. Telegram X's option sheet asks what goes in (summary and
 * transcript, summary only, transcript only) and, for several, a file each or all in one; then each detail loads under
 * Telegram X's progress popup ("Loading 2 of 5…", Back stops it); sus [MeetingExport] writes the files exactly as the
 * Mac does; Android's share sheet gets all of them (ACTION_SEND_MULTIPLE, FileProvider content URIs, text/markdown).
 * A meeting that cannot be loaded (and is not saved on the phone either) is left out and named in a toast.
 */
// feature: meetings.export
object SusMeetingShare {
  private const val CONTENT_FIRST = 1
  private const val LAYOUT_FIRST = 11

  private fun ru() = java.util.Locale.getDefault().language == "ru"

  /** The option sheet for [ids] (in the order they were picked); [title] names a meeting for the "left out" toast. */
  fun ask(c: ViewController<*>, ids: List<String>, title: (String) -> String?) {
    if (ids.isEmpty()) return
    val ru = ru()
    val content = R.id.btn_suslikMeetingExportContent
    val layout = R.id.btn_suslikMeetingExportLayout
    val items = ArrayList<ListItem>()
    MeetingExport.CONTENTS.forEachIndexed { i, x ->
      if (i > 0) items.add(ListItem(ListItem.TYPE_SEPARATOR_FULL))
      items.add(ListItem(ListItem.TYPE_RADIO_OPTION, CONTENT_FIRST + i, 0, MeetingExport.label(x, ru), content, i == 0))
    }
    if (ids.size > 1) {
      // A popup has no background between its rows: the second group's label is a filled info row, as the title.
      items.add(ListItem(ListItem.TYPE_SEPARATOR_FULL))
      items.add(ListItem(ListItem.TYPE_INFO, 0, 0, tr("Files", "Файлы"), false))
      items.add(ListItem(ListItem.TYPE_SEPARATOR_FULL))
      MeetingExport.LAYOUTS.forEachIndexed { i, x ->
        if (i > 0) items.add(ListItem(ListItem.TYPE_SEPARATOR_FULL))
        items.add(ListItem(ListItem.TYPE_RADIO_OPTION, LAYOUT_FIRST + i, 0, MeetingExport.label(x, ru), layout, i == 0))
      }
    }
    c.showSettings(
      SettingsWrapBuilder(R.id.btn_suslikMeetingShareFiles)
        .addHeaderItem(MeetingExport.title(ids.size, ru))
        .setRawItems(items)
        .setNeedSeparators(false)
        .setSaveStr(tr("Share", "Поделиться"))
        // The rows are drawn on a canvas: their words as the description, for TalkBack and the emulator's taps.
        .setSettingProcessor { item, view, _ -> view.contentDescription = item.string }
        .setIntDelegate { _, result ->
          val ci = result.get(content, CONTENT_FIRST) - CONTENT_FIRST
          val li = result.get(layout, LAYOUT_FIRST) - LAYOUT_FIRST
          share(c, ids, MeetingExport.CONTENTS.getOrElse(ci) { MeetingExport.Content.BOTH },
            MeetingExport.LAYOUTS.getOrElse(li) { MeetingExport.Layout.PER_MEETING }, title)
        }
    )
  }

  /** Loads every detail (one after another, "Loading N of M…"), writes the files, opens the share sheet. */
  fun share(c: ViewController<*>, ids: List<String>, content: MeetingExport.Content, layout: MeetingExport.Layout, title: (String) -> String?) {
    val ru = ru()
    val got = ArrayList<MeetingExport.Meeting>()
    val failed = ArrayList<String>()
    var stopped = false
    val activity = c.context()
    fun next(i: Int) {
      if (stopped) return
      if (c.isDestroyed) {
        activity.hideProgress(false)
        return
      }
      if (i >= ids.size) {
        activity.hideProgress(false)
        finish(c, got, failed, content, layout, ids.size)
        return
      }
      activity.showProgress(MeetingExport.progress(i + 1, ids.size, ru)) { stopped = true }
      val path = "/v1/recordings/${ids[i]}/detail"
      MeetingData.get(path) { o, err ->
        // Offline: the copy this phone saved when the meeting was last opened.
        val json = o ?: MeetingData.cached(path)?.first
        val m = json?.let { runCatching { MeetingExport.parse(it) }.getOrNull() }
        if (m != null) got.add(m) else {
          failed.add(title(ids[i]) ?: ids[i])
          android.util.Log.w("Suslik", "meetings share: ${ids[i]} not loaded: $err")
        }
        next(i + 1)
      }
    }
    next(0)
  }

  private fun finish(
    c: ViewController<*>,
    got: List<MeetingExport.Meeting>,
    failed: List<String>,
    content: MeetingExport.Content,
    layout: MeetingExport.Layout,
    asked: Int
  ) {
    val ru = ru()
    if (failed.isNotEmpty()) UI.showToast(MeetingExport.skipped(failed, ru), Toast.LENGTH_LONG)
    if (got.isEmpty()) return
    val dir = File(c.context().cacheDir, "export/meetings")
    Thread {
      val written = runCatching {
        dir.deleteRecursively()
        dir.mkdirs()
        MeetingExport.files(got, content, layout, java.util.TimeZone.getDefault()).map { f ->
          File(dir, f.name).also { it.writeText(f.text) }
        }
      }
      UI.post {
        val files = written.getOrNull()
        if (files == null) {
          UI.showToast(written.exceptionOrNull()?.message ?: "?", Toast.LENGTH_LONG)
          return@post
        }
        if (c.isDestroyed) return@post
        android.util.Log.i("Suslik", "meetings share: ${content.key} ${layout.key}, ${got.size} of $asked meetings, ${files.size} files, " +
          files.sumOf { it.length() } + " bytes: " + files.joinToString(" | ") { it.name })
        SusShare.shareWritten(c, files, "text/markdown")
      }
    }.start()
  }
}

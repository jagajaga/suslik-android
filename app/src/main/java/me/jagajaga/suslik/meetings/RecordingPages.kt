/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.content.Context
import android.graphics.Canvas
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusApi
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibAccentColor
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView

/** A tab of the recording page: hears when the recording's detail arrives. */
interface RecordingPage {
  fun onDetail(d: MeetingData.Detail)
  fun onFailed(message: String)
}

/** A list tab of the recording page (Telegram X's settings list); shows "Loading…" or the error until the detail is there. */
abstract class RecordingListPage(context: Context, tdlib: Tdlib, protected val owner: SusRecordingController) : SusList(context, tdlib), RecordingPage {
  protected var failed: String? = null

  protected abstract fun rows(d: MeetingData.Detail): List<ListItem>

  final override fun items(): List<ListItem> {
    val d = owner.detail ?: return listOf(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL),
      ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, failed ?: tr("Loading…", "Загрузка…"), false))
    return rows(d)
  }

  override fun onDetail(d: MeetingData.Detail) = rebuild()

  override fun onFailed(message: String) {
    failed = message
    rebuild()
  }
}

/** Until the transcript chat exists. */
class RecordingWaitPage(context: Context, tdlib: Tdlib, owner: SusRecordingController) : RecordingListPage(context, tdlib, owner) {
  override fun getId(): Int = R.id.controller_suslikRecordingTranscript
  override fun onClick(v: View) {}
  override fun rows(d: MeetingData.Detail): List<ListItem> = listOf(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL),
    ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, if (d.turns.isEmpty()) tr("No transcript yet", "Расшифровки пока нет") else tr("Loading…", "Загрузка…"), false))
}

/** A paragraph of the summary, or a bullet ("•" hanging in the margin), in the chat's text style. */
private class SummaryText(context: Context) : TextView(context) {
  var bullet = false

  init {
    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
    typeface = Fonts.getRobotoRegular()
    setLineSpacing(Screen.dp(4f).toFloat(), 1f)
    setTextColor(Theme.textAccentColor())
    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    ellipsize = TextUtils.TruncateAt.END
  }

  override fun onDraw(canvas: Canvas) {
    super.onDraw(canvas)
    if (bullet && layout != null) {
      val y = paddingTop + layout.getLineBaseline(0).toFloat()
      canvas.drawText("•", Screen.dp(18f).toFloat(), y, paint)
    }
  }
}

/** SUMMARY (design 04): the text, key points, decisions, action items, "Discuss in a chat", place and calendar. */
class RecordingSummaryPage(context: Context, tdlib: Tdlib, owner: SusRecordingController) : RecordingListPage(context, tdlib, owner) {
  override fun getId(): Int = R.id.controller_suslikRecordingSummary

  private data class Para(val text: String, val bullet: Boolean, val last: Boolean)

  override fun rows(d: MeetingData.Detail): List<ListItem> = buildList {
    val bodyPadding = d.description.isNotBlank() || d.keyPoints.isNotEmpty() || d.decisions.isNotEmpty()
    if (d.description.isNotBlank()) add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikMeetingText).setData(Para(d.description, false, d.keyPoints.isEmpty() && d.decisions.isEmpty())))
    fun bullets(title: String, list: List<String>, lastBlock: Boolean) {
      if (list.isEmpty()) return
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, title, false))
      list.forEachIndexed { i, t -> add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikMeetingText).setData(Para(t, true, lastBlock && i == list.lastIndex))) }
    }
    bullets(tr("Key points", "Главное"), d.keyPoints, d.decisions.isEmpty())
    bullets(tr("Decisions", "Решения"), d.decisions, true)
    if (bodyPadding) add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    if (d.actions.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Action items", "Задачи"), false))
      d.actions.forEachIndexed { i, a ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMeetingAction, R.drawable.baseline_check_24, a.task, false)
          .setStringValue(listOf(a.owner, a.due).filter { it.isNotBlank() }.joinToString(" · ")))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMeetingDiscuss, R.drawable.baseline_chat_bubble_24, tr("Discuss in a chat", "Обсудить в чате"), false)
      .setStringValue(tr("Opens a chat that already knows this meeting", "Откроет чат, который уже знает эту встречу")))
    val place = d.place ?: d.event?.location?.ifBlank { null }
    if (place != null || d.event != null) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMeetingPlace, R.drawable.baseline_location_on_24, place ?: d.event!!.title, false)
        .setStringValue(d.event?.title?.takeIf { place != null && it.isNotBlank() }?.let { tr("Calendar: %s", "Календарь: %s").format(it) } ?: ""))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setData(item.stringValue)
  }

  override fun createRow(): View = SummaryText(context()).also { addThemeTextColorListener(it, ColorId.text) }

  override fun bindRow(item: ListItem, view: View) {
    val p = item.data as Para
    val t = view as SummaryText
    t.bullet = p.bullet
    t.text = p.text
    t.setTextColor(Theme.textAccentColor())
    t.setPadding(Screen.dp(if (p.bullet) 34f else 18f), Screen.dp(if (p.bullet) 2f else 13f), Screen.dp(18f), Screen.dp(if (p.last) 14f else if (p.bullet) 2f else 8f))
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    // The header's cover sits over this room; scrolling the summary collapses it.
    recyclerView.setPadding(0, Size.coverExtra(), 0, 0)
    recyclerView.clipToPadding = false
    recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
      override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) = owner.onSummaryScrolled(rv.computeVerticalScrollOffset())
    })
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikMeetingDiscuss -> owner.discuss()
      R.id.btn_suslikMeetingPlace -> SusMeetings.openMap(context(), owner.recordingId)
    }
  }

  private object Size {
    fun coverExtra(): Int = org.thunderdog.challegram.unsorted.Size.getHeaderBigPortraitSize(true) - org.thunderdog.challegram.unsorted.Size.getHeaderPortraitSize()
  }
}

/** PEOPLE (design 07): who spoke and how much, "Name this voice" for unknown voices, and who else the calendar invited. */
class RecordingPeoplePage(context: Context, tdlib: Tdlib, owner: SusRecordingController) : RecordingListPage(context, tdlib, owner) {
  override fun getId(): Int = R.id.controller_suslikRecordingPeople

  private sealed class Row {
    data class Spoke(val sp: MeetingData.Speaker, val seconds: Double, val share: Int) : Row()
    data class Invited(val name: String) : Row()
  }

  override fun rows(d: MeetingData.Detail): List<ListItem> = buildList {
    val talk = d.talk()
    val total = talk.values.sum().takeIf { it > 0 } ?: 1.0
    val speakers = d.speakers.sortedWith(compareByDescending<MeetingData.Speaker> { it.owner }.thenByDescending { talk[it.speaker] ?: 0.0 })
    add(ListItem(ListItem.TYPE_HEADER_PADDED, 0, 0, tr("In this meeting", "На встрече"), false))
    speakers.forEachIndexed { i, sp ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      val s = talk[sp.speaker] ?: 0.0
      add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikMeetingSpeaker).setData(Row.Spoke(sp, s, Math.round(100 * s / total).toInt())))
    }
    val heard = d.speakers.filter { it.named }.map { it.label.lowercase() }.toSet()
    val invited = d.event?.attendees.orEmpty().filter { it.isNotBlank() && it.lowercase() !in heard }
    if (invited.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(ListItem(ListItem.TYPE_HEADER_PADDED, 0, 0, tr("Also invited", "Ещё приглашены"), false))
      invited.forEachIndexed { i, name ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikMeetingInvited).setData(Row.Invited(name)))
      }
    }
  }

  override fun createRow(): View = BetterChatView(context(), tdlib).apply {
    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(72f))
    Views.setClickable(this)
    RippleSupport.setSimpleWhiteBackground(this, this@RecordingPeoplePage)
    setOnClickListener(this@RecordingPeoplePage)
    attach()
  }

  private fun letters(name: String): Letters = Letters(name.split(' ', '-').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() })

  override fun bindRow(item: ListItem, view: View) {
    val row = view as BetterChatView
    view.tag = item
    when (val r = item.data) {
      is Row.Spoke -> {
        val sp = r.sp
        val spoke = tr("Spoke %s · %d%%", "Говорил %s · %d%%").format(MeetingData.length(r.seconds), r.share)
        when {
          sp.owner -> {
            row.setTitle(tr("You", "Вы"))
            row.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(5), letters(tdlib.myUser()?.let { it.firstName + " " + it.lastName } ?: "You")))
          }
          SusTranscript.unnamed(sp) -> {
            row.setTitle(sp.label + " · " + tr("Name this voice", "Назвать голос"))
            row.setAvatar(null, AvatarPlaceholder.Metadata(TdlibAccentColor(TdlibAccentColor.InternalId.PLACEHOLDER), Letters("?")))
          }
          else -> {
            row.setTitle(sp.label)
            row.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(SusTranscript.accent(sp.label)), letters(sp.label)))
          }
        }
        row.setSubtitle(spoke)
      }
      is Row.Invited -> {
        row.setTitle(r.name)
        row.setSubtitle(tr("From the calendar event · not heard", "Из события в календаре · не слышно"))
        row.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(SusTranscript.accent(r.name)), letters(r.name)))
      }
    }
  }

  override fun onClick(v: View) {
    val r = (v.tag as? ListItem)?.data as? Row.Spoke ?: return
    owner.openSpeaker(r.sp)
  }
}

/** NOTES: the vault notes about this meeting (Notes opens them). */
class RecordingNotesPage(context: Context, tdlib: Tdlib, owner: SusRecordingController) : RecordingListPage(context, tdlib, owner) {
  override fun getId(): Int = R.id.controller_suslikRecordingNotes

  private data class Note(val path: String, val title: String, val snippet: String?)

  private var notes: List<Note>? = null

  override fun rows(d: MeetingData.Detail): List<ListItem> = buildList {
    val list = notes
    if (list.isNullOrEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, if (list == null) tr("Loading…", "Загрузка…") else tr("No notes about this meeting", "Заметок об этой встрече нет"), false))
      return@buildList
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    list.forEachIndexed { i, n ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMeetingNote, R.drawable.baseline_insert_drive_file_24, n.title, false)
        .setStringValue(n.snippet ?: n.path.substringBeforeLast('/')).setData(n.path))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setData(item.stringValue)
  }

  override fun onDetail(d: MeetingData.Detail) {
    super.onDetail(d)
    if (notes != null) return
    val done = { json: String? ->
      val a = json?.let { runCatching { JSONObject(it).optJSONArray("notes") }.getOrNull() }
      notes = (0 until (a?.length() ?: 0)).map { i -> a!!.getJSONObject(i).let { Note(it.optString("path"), it.optString("title"), it.optString("snippet").ifBlank { null }) } }
      org.thunderdog.challegram.tool.UI.post { rebuild() }
    }
    if (SusDemo.isActive) {
      done(JSONObject().put("notes", org.json.JSONArray().put(JSONObject().put("path", "Real Meetings/2026-10-29/15-15 ${d.title}.md")
        .put("title", d.title).put("snippet", "Real Meetings · Oct 29"))).toString())
    } else {
      SusApi.call("GET", "/api/v1/notes/meeting/" + SusApi.q(d.id), null) { json, _ -> done(json) }
    }
  }

  override fun onClick(v: View) {
    val path = ((v.tag as? ListItem) ?: return).data as? String ?: return
    me.jagajaga.suslik.notes.SusNotes.open(context(), path)
  }
}

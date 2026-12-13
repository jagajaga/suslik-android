/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.cache.SusSync
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.ui.SusApi
import me.jagajaga.suslik.ui.SusProfilePager
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.component.chat.MessagesManager
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.MessagesController
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.widget.BetterChatView
import me.vkryl.android.widget.FrameLayoutFix

/**
 * A recording (design 04, 05, 07) on Suslik's one profile page (SusProfilePager, shared with the person page): the
 * header in the recording's colour with its title and "date · length · place", the play button inside it, tabs
 * SUMMARY / TRANSCRIPT / PEOPLE / NOTES. The transcript is Telegram X's own chat screen on a local chat (SusTranscript)
 * under a player bar.
 */
// feature: meetings.recording
class SusRecordingController(context: Context, tdlib: Tdlib) : SusProfilePager(context, tdlib) {
  companion object {
    const val SUMMARY = 0
    const val TRANSCRIPT = 1
    const val PEOPLE = 2
    const val NOTES = 3
    private val TABS = listOf("summary", "transcript", "people", "notes")
    private const val TYPE_ROW = 1
    private const val ROW_PERSON = ListItem.TYPE_CUSTOM - TYPE_ROW
    private const val TYPE_BAR = 2
    private const val ROW_BAR = ListItem.TYPE_CUSTOM - TYPE_BAR

    fun create(context: Context, tdlib: Tdlib, id: String, known: MeetingData.Recording?, tab: String? = null, startAt: Double = 0.0) =
      SusRecordingController(context, tdlib).also { it.recordingId = id; it.known = known; it.tab = tab; it.startAt = startAt }
  }

  var recordingId: String = ""
    private set
  private var known: MeetingData.Recording? = null
  private var tab: String? = null
  /** Opened at a moment (a search result): the player waits there and the transcript opens at its line. */
  // feature: search.universal
  private var startAt: Double = 0.0

  /** Puts the player at [seconds] (not playing): the transcript follows to that line. */
  fun seekTo(seconds: Double) {
    val p = player
    if (p == null) {
      startAt = seconds
      return
    }
    p.seek(seconds)
    highlightLineAt(seconds)
  }

  /** Set when opened at a moment: once the transcript is there, its line there is highlighted. */
  private var momentPending = false

  private fun highlightLineAt(seconds: Double) {
    val d = detail ?: return
    val chat = transcriptChat ?: return
    val line = d.turns.indexOfLast { it.start <= seconds + 0.01 }
    if (line >= 0) messages?.highlightMessage(tgx.td.MessageId(chat.id, SusTranscript.messageId(line)))
  }

  var detail: MeetingData.Detail? = null
    private set
  var player: SusMeetingPlayer? = null
    private set
  private var failed: String? = null
  private var notes: List<Triple<String, String, String?>>? = null
  private var transcriptChat: TdApi.Chat? = null
  private var messages: MessagesController? = null
  private var transcriptView: FrameLayoutFix? = null
  private var bar: SusPlayerBar? = null
  private var namingBar: me.jagajaga.suslik.people.SusNamingBar? = null

  override fun getId(): Int = R.id.controller_suslikRecording
  override fun getName(): CharSequence = detail?.title ?: known?.title ?: ""
  override fun getMenuId(): Int = R.id.menu_suslikRecording
  override fun getSearchHint(): Int = R.string.Search
  override fun getFloatingButtonId(): Int = R.drawable.baseline_play_arrow_36_white

  override fun tabTitles(): List<String> = listOf("Summary", "Transcript", "People", "Notes")
  override fun startTab(): Int = when {
    tab?.startsWith("naming-") == true -> if (tab!!.endsWith("-people")) PEOPLE else TRANSCRIPT
    tab == "naming" || tab?.startsWith("progress") == true -> TRANSCRIPT
    tab?.startsWith("speaker-change") == true -> PEOPLE
    else -> TABS.indexOf(tab).coerceAtLeast(0)
  }
  /** Opened by link on People or Notes: the compact header of design 07, the list right under the tabs. */
  override fun startCollapsed(): Boolean = tab == "people" || tab == "notes" || tab?.endsWith("-people") == true ||
    tab?.startsWith("speaker-change") == true
  /** Section headers in blue on the page's filling (designs 04, 07), as on the person page. */
  override fun filledHeader(view: android.widget.TextView) = me.jagajaga.suslik.people.PeopleText.filledHeader(view, this)

  override fun screenTab(tab: Int): Pair<View, org.thunderdog.challegram.navigation.ViewController<*>>? {
    if (tab != TRANSCRIPT) return null
    val m = messages ?: return null
    val wrap = transcriptView ?: FrameLayoutFix(context()).also { transcriptView = it }
    wrap.removeAllViews()
    val messagesView = m.getValue()
    wrap.addView(messagesView, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).also { it.topMargin = Screen.dp(SusPlayerBar.HEIGHT_DP) })
    // The player, and under it a naming in progress (or just over) for this meeting; the lines start below both.
    val top = LinearLayout(context()).also { it.orientation = LinearLayout.VERTICAL }
    val b = bar ?: SusPlayerBar(context(), this).also { bar = it }
    (b.parent as? ViewGroup)?.removeView(b)
    top.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(SusPlayerBar.HEIGHT_DP)))
    val nb = namingBar ?: me.jagajaga.suslik.people.SusNamingBar(this, false).also { namingBar = it }
    (nb.parent as? ViewGroup)?.removeView(nb)
    top.addView(nb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    top.addOnLayoutChangeListener { _, _, t, _, bottom, _, _, _, _ ->
      val lp = messagesView.layoutParams as? ViewGroup.MarginLayoutParams ?: return@addOnLayoutChangeListener
      if (lp.topMargin != bottom - t) {
        lp.topMargin = bottom - t
        messagesView.post { messagesView.layoutParams = lp }
      }
    }
    wrap.addView(top, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
    updateNamingBar()
    return wrap to m
  }

  // ------------------------------------------------------------------ header and data

  private fun subtitle(withPlace: Boolean): String {
    val d = detail
    return listOfNotNull(
      (d?.start ?: known?.start)?.let { me.jagajaga.suslik.core.When.`when`(it / 1000L) },
      (d?.length ?: known?.duration)?.let { MeetingData.length(it) },
      if (withPlace) (d?.place ?: d?.event?.location?.ifBlank { null } ?: known?.place) else null,
    ).joinToString(" · ")
  }

  private fun showHeader() {
    setHeader(getName().toString().ifEmpty { "Recording" }, subtitle(false), subtitle(true))
    val (emoji, accent) = MeetingLook.of(detail?.emoji ?: known?.emoji, recordingId)
    setCover(tdlib.accentColor(accent), Letters(emoji))
  }

  /** "Updating…" / "Couldn't update" over the saved recording. */
  private var sync: SusSync? = null

  override fun onViewReady(content: FrameLayoutFix) {
    Previews.init(context())
    sync = SusSync(this, "recording").also { it.attach(content) }
    me.jagajaga.suslik.people.SusNaming.listen(namingChanged)
    me.jagajaga.suslik.people.VoiceTaskEvents.add(voiceChanged)
    me.jagajaga.suslik.people.SusNaming.adopt()
    showHeader()
    fillAll()
    load()
  }

  // ------------------------------------------------------------------ namings in progress (SusNaming)

  private val naming get() = me.jagajaga.suslik.people.SusNaming.store()

  /** A naming moved a step (or began, or ended): the rows, the bar and the transcript's names follow. */
  private val namingChanged: () -> Unit = {
    if (!isDestroyed) {
      fillAll()
      updateNamingBar()
      detail?.let { putTranscript(it) }
    }
  }

  /** A naming ended here or anywhere: the transcript and speakers as the server has them now, in place. */
  private val voiceChanged: () -> Unit = { if (!isDestroyed) load() }

  /** The naming a speaker row follows: one of this speaker, or of their voice (named on People → Voices to name). */
  private fun entryFor(sp: MeetingData.Speaker): me.jagajaga.suslik.core.VoiceNaming.Entry? =
    naming.forSpeaker(recordingId, sp.speaker) ?: sp.voice?.let { naming.forVoice(it) }

  /** The newest naming of this meeting not closed: the bar under the player and at the top of Summary and People. */
  private fun barEntry(): me.jagajaga.suslik.core.VoiceNaming.Entry? {
    naming.forRecording(recordingId).firstOrNull()?.let { return it }
    return detail?.speakers?.firstNotNullOfOrNull { sp -> sp.voice?.let { naming.forVoice(it) } }
  }

  private fun updateNamingBar() {
    val nb = namingBar ?: return
    val e = barEntry()
    nb.bind(e)
    nb.visibility = if (e == null) View.GONE else View.VISIBLE
  }

  private fun displayName(name: String?): String = if (name == "me") "You" else name ?: ""

  /** The meeting as the rows show it now: a speaker being named already carries the picked name (rolled back if it fails). */
  private fun shown(d: MeetingData.Detail): MeetingData.Detail = d.copy(speakers = d.speakers.map { sp ->
    val e = entryFor(sp)?.takeIf { it.running() } ?: return@map sp
    if (e.undo()) sp.copy(label = e.rowName() ?: sp.label, named = false, guess = null)
    else sp.copy(label = displayName(e.rowName()), named = true, guess = null)
  })

  private fun barRows(): List<ListItem> {
    val e = barEntry() ?: return emptyList()
    return listOf(ListItem(ListItem.TYPE_SHADOW_TOP), ListItem(ROW_BAR, R.id.btn_suslikMeetingNaming).setData(BarRow(e.id)), ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  private class BarRow(val id: String)

  /** What the transcript chat was last built from (speakers' names, lines): rebuilt only when that changes. */
  private var putKey: String? = null

  private val path: String get() = "/v1/recordings/${recordingId}/detail"

  /** The summary and transcript the phone saved at once (no spinner over them), then the server's in place. */
  private fun load() {
    var stale = false
    if (detail == null) MeetingData.cached(path)?.let { (o, old) ->
      runCatching { MeetingData.parseDetail(o) }.getOrNull()?.let { saved ->
        stale = old
        android.util.Log.i("Suslik", "recording: from cache, ${saved.turns.size} lines" + if (old) " (stale)" else "")
        show(saved)
      }
    }
    val saved = detail != null
    if (saved) { sync?.shown(true); sync?.begin(stale, me.jagajaga.suslik.cache.SusCache.read(path)?.savedAt ?: 0L) }
    MeetingData.get(path) { o, err ->
      if (isDestroyed) return@get
      val d = o?.let { runCatching { MeetingData.parseDetail(it) }.getOrNull() }
      when {
        d == null && detail != null -> sync?.failed(err) { load() }
        d == null -> {
          failed = me.jagajaga.suslik.cache.SusNet.words(err, "Can't load this recording")
          fillAll()
        }
        else -> {
          sync?.done()
          if (d != detail) show(d)
        }
      }
    }
  }

  private fun show(d: MeetingData.Detail) {
    failed = null
    detail = d
    if (d.description.isNotBlank()) Previews.put(d.id, d.description)
    showHeader()
    val p = player ?: SusMeetingPlayer(context(), d.audio, d.length, if (SusDemo.isActive && d.id == MeetingsDemo.PITCH) 561.0 else 0.0).also { player = it }
    p.listener = SusMeetingPlayer.Listener { playing, pos -> onPlayback(playing, pos) }
    if (startAt > 0) {
      p.seek(startAt)
      startAt = 0.0
      momentPending = true
    }
    fillAll()
    if (d.matching) refreshGuesses(0)
    loadNotes(d)
    putTranscript(d)
  }

  /**
   * Builds the transcript chat, or rebuilds it when a speaker's name changed (a naming began, ended or failed): the new
   * screen opens at the line the reader was on (owner: the transcript must not jump when a voice gets its name).
   */
  private fun putTranscript(d: MeetingData.Detail) {
    val view = shown(d)
    val key = view.speakers.joinToString("|") { "${it.speaker}:${it.label}:${it.named}" } + "#" + d.turns.size + ":" + d.turns.hashCode()
    if (key == putKey) return
    val rebuild = transcriptChat != null
    putKey = key
    // What the reader sees: the bottom line on screen and where it is (the chat keeps its place from the bottom).
    val before = messages?.manager?.let { m -> m.suslikSaveScrollPosition(); m.suslikBottomVisibleMessageId() } ?: 0L
    val beforeY = messages?.manager?.suslikMessageBottomOnScreen(before) ?: -1
    SusTranscript.put(tdlib, view) { chat ->
      if (isDestroyed || chat == null) return@put
      val p = player ?: return@put
      transcriptChat = chat
      SusTranscript.bind(chat.id, { line -> d.turns.getOrNull(line)?.let { player?.playFrom(it.start) } }, { line -> onSpeakerTapped(line) })
      messages = messagesFor(chat, rebuild)
      refreshTab(TRANSCRIPT)
      if (rebuild) {
        android.util.Log.i("Suslik", "transcript: rebuilt for new names, line ${SusTranscript.lineIndex(before)} at y=$beforeY")
        UI.post({
          val y = messages?.manager?.suslikMessageBottomOnScreen(before) ?: -1
          android.util.Log.i("Suslik", "transcript: after the rebuild, line ${SusTranscript.lineIndex(before)} at y=$y (was y=$beforeY)")
        }, 1500)
        linkedTab(d)
        return@put
      }
      onPlayback(p.playing, p.position)
      if (momentPending) {
        momentPending = false
        val at = p.position
        UI.post({ if (!isDestroyed) highlightLineAt(at) }, 300)
      }
      linkedTab(d)
    }
  }

  /** What the link asked for once the transcript is there: the naming sheet, or a demo capture's state. */
  private fun linkedTab(d: MeetingData.Detail) {
    if (tab == "naming" && !namingShown) {
      // The first unnamed speaker; none in what the phone saved (named since): asked again with the server's answer.
      d.speakers.firstOrNull { SusTranscript.unnamed(it) }?.let { sp ->
        namingShown = true
        UI.post({ if (!isDestroyed) openSpeaker(sp) }, 600)
      }
    }
    // Demo captures of the naming progress sheet: mid-way, finished, failed, or running live.
    val progressTab = tab
    if (progressTab?.startsWith("progress") == true && !namingShown) {
      namingShown = true
      demoProgress(progressTab)
    }
    if (progressTab?.startsWith("naming-") == true && !namingShown) {
      namingShown = true
      demoNaming(progressTab)
    }
    if (progressTab?.startsWith("speaker-change") == true && !namingShown) {
      namingShown = true
      demoSpeakerChange(progressTab)
    }
  }

  /**
   * Demo only (CI captures): the speaker picker open on People for Blake ("speaker-change"), for you
   * ("speaker-change-you"), or with a new name typed ("speaker-change-typed").
   */
  // feature: meetings.speaker_change
  private fun demoSpeakerChange(tab: String) {
    if (!SusDemo.isActive) return
    UI.post({
      if (isDestroyed) return@post
      val d = detail ?: return@post
      val sp = (if (tab.endsWith("-you")) d.speakers.firstOrNull { it.owner }
        else d.speakers.firstOrNull { !it.owner && !SusTranscript.unnamed(it) }) ?: return@post
      SusSpeakerChange.open(this, d, sp, talkLine(d, sp), if (tab.endsWith("-typed")) "Mila Stone" else null)
    }, 600)
  }

  private fun messagesFor(chat: TdApi.Chat, restore: Boolean = false): MessagesController {
    val c = MessagesController(context(), tdlib)
    if (restore) {
      // Rebuilt in place: where the reader was (saved just before), as Telegram X restores a chat's position.
      val saved = org.thunderdog.challegram.unsorted.Settings.instance().getScrollMessageId(tdlib.id(), chat.id, null)
      if (saved != null && saved.id.messageId != 0L) {
        c.setArguments(MessagesController.Arguments(null, chat, null, null, saved.id, MessagesManager.HIGHLIGHT_MODE_POSITION_RESTORE, null))
        return c
      }
    }
    val at = playingLine()
    c.setArguments(if (at >= 0) MessagesController.Arguments(null, chat, null, null,
      tgx.td.MessageId(chat.id, SusTranscript.messageId(at)), MessagesManager.HIGHLIGHT_MODE_WITHOUT_HIGHLIGHT, null)
    else MessagesController.Arguments(tdlib, null, chat, null, null, null))
    return c
  }

  private fun playingLine(): Int {
    val d = detail ?: return -1
    val pos = player?.position ?: return -1
    if (pos <= 0.0) return -1
    return d.turns.indexOfLast { it.start <= pos + 0.01 }
  }

  private fun fillAll() {
    val d = detail
    if (d == null) {
      val wait = listOf(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL), ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, failed ?: "Loading…", false))
      listOf(SUMMARY, PEOPLE, NOTES).forEach { setRows(it, wait) }
      return
    }
    setRows(SUMMARY, barRows() + summaryRows(d))
    setRows(PEOPLE, barRows() + peopleRows(d))
    setRows(NOTES, notesRows())
  }

  // ------------------------------------------------------------------ SUMMARY (design 04)

  /** Text as Telegram X's Instant View blocks (as the notes page draws them): a paragraph, or a bulleted list. */
  private fun ivRows(blocks: List<TdApi.PageBlock>): List<ListItem> = runCatching {
    val page = TdApi.WebPageInstantView(blocks.toTypedArray(), 0, 2, false, true, null)
    org.thunderdog.challegram.data.PageBlock.parse(this, "suslik://meeting/$recordingId", page, null, null, null)
      .map { ListItem(it.relatedViewType).setData(it) }
  }.getOrElse { blocks.mapNotNull { b -> ((b as? TdApi.PageBlockParagraph)?.text as? TdApi.RichTextPlain)?.let { ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, it.text, false) } } }

  private fun paragraph(text: String) = TdApi.PageBlockParagraph(TdApi.RichTextPlain(text))

  private fun bullets(list: List<String>) = TdApi.PageBlockList(list.map { TdApi.PageBlockListItem("•", arrayOf<TdApi.PageBlock>(paragraph(it)), false, false, 0, "") }.toTypedArray())

  private fun summaryRows(d: MeetingData.Detail): List<ListItem> = buildList {
    val body = d.description.isNotBlank() || d.keyPoints.isNotEmpty() || d.decisions.isNotEmpty()
    if (body) add(ListItem(ListItem.TYPE_SHADOW_TOP))
    if (d.description.isNotBlank()) addAll(ivRows(listOf(paragraph(d.description))))
    if (d.keyPoints.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, "Key points", false).setTextColorId(ColorId.textNeutral))
      addAll(ivRows(listOf(bullets(d.keyPoints))))
    }
    if (d.decisions.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, "Decisions", false).setTextColorId(ColorId.textNeutral))
      addAll(ivRows(listOf(bullets(d.decisions))))
    }
    if (body) add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    if (d.actions.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, "Action items", false).setTextColorId(ColorId.textNeutral))
      d.actions.forEachIndexed { i, a ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMeetingAction, R.drawable.baseline_check_24, a.task, false)
          .setStringValue(listOf(a.owner, a.due).filter { it.isNotBlank() }.joinToString(" · ")))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMeetingDiscuss, R.drawable.baseline_chat_bubble_24, "Discuss in a chat", false)
      .setStringValue("Opens a chat that already knows this meeting"))
    val place = d.place ?: d.event?.location?.ifBlank { null }
    if (place != null || d.event != null) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMeetingPlace, R.drawable.baseline_location_on_24, place ?: d.event!!.title, false)
        .setStringValue(d.event?.title?.takeIf { place != null && it.isNotBlank() }?.let { "Calendar: %s".format(it) } ?: ""))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  // ------------------------------------------------------------------ PEOPLE (design 07)

  private sealed class Who {
    data class Spoke(val sp: MeetingData.Speaker, val seconds: Double, val share: Int) : Who()
    data class Invited(val name: String) : Who()
  }

  // feature: meetings.people
  private fun peopleRows(d: MeetingData.Detail): List<ListItem> = buildList {
    val talk = d.talk()
    val total = talk.values.sum().takeIf { it > 0 } ?: 1.0
    // The owner once: diarization can split one voice into two speakers that both resolve to you (owner:
    // "You" twice, 45:40 and 0:14), so their talk adds up on one row.
    val mine = d.speakers.filter { it.owner }
    val ownerTalk = mine.sumOf { talk[it.speaker] ?: 0.0 }
    val speakers = (mine.take(1) + d.speakers.filter { !it.owner })
      .sortedWith(compareByDescending<MeetingData.Speaker> { it.owner }.thenByDescending { talk[it.speaker] ?: 0.0 })
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_HEADER, 0, 0, "In this meeting", false).setTextColorId(ColorId.textNeutral))
    speakers.forEachIndexed { i, sp ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      val s = if (sp.owner) ownerTalk else talk[sp.speaker] ?: 0.0
      add(ListItem(ROW_PERSON, R.id.btn_suslikMeetingSpeaker).setData(Who.Spoke(sp, s, Math.round(100 * s / total).toInt())))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    // Heard: named speakers, and invitees the transcript says a speaker likely is (named with one tap above).
    val heard = (d.speakers.filter { it.named }.map { it.label } + d.speakers.mapNotNull { it.guess?.name }).map { it.lowercase() }.toSet()
    val invited = d.event?.attendees.orEmpty().filter { it.isNotBlank() && it.lowercase() !in heard }
    if (invited.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, "Also invited", false).setTextColorId(ColorId.textNeutral))
      invited.forEachIndexed { i, name ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(ListItem(ROW_PERSON, R.id.btn_suslikMeetingInvited).setData(Who.Invited(name)))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
  }

  private fun letters(name: String) = Letters(name.split(' ', '-').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() })

  // ------------------------------------------------------------------ NOTES

  // feature: meetings.notes
  private fun notesRows(): List<ListItem> = buildList {
    val list = notes
    if (list.isNullOrEmpty()) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, if (list == null) "Loading…" else "No notes about this meeting", false))
      return@buildList
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    list.forEachIndexed { i, (path, title, snippet) ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikMeetingNote, R.drawable.baseline_insert_drive_file_24, title, false)
        .setStringValue(snippet ?: path.substringBeforeLast('/')).setData(path))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  private fun loadNotes(d: MeetingData.Detail) {
    if (notes != null) return
    val done = { json: String? ->
      val a = json?.let { runCatching { JSONObject(it).optJSONArray("notes") }.getOrNull() }
      notes = (0 until (a?.length() ?: 0)).map { i -> a!!.getJSONObject(i).let { Triple(it.optString("path"), it.optString("title"), it.optString("snippet").ifBlank { null }) } }
      UI.post { if (!isDestroyed) setRows(NOTES, notesRows()) }
    }
    if (SusDemo.isActive) done(JSONObject().put("notes", org.json.JSONArray().put(JSONObject()
      .put("path", "Real Meetings/2026-10-29/15-15 ${d.title}.md").put("title", d.title).put("snippet", "Real Meetings · Oct 29"))).toString())
    else SusApi.call("GET", "/api/v1/notes/meeting/" + SusApi.q(d.id), null) { json, _ -> done(json) }
  }

  // ------------------------------------------------------------------ rows

  override fun rowHeight(item: ListItem): Int? = when (item.viewType) {
    ROW_PERSON -> Screen.dp(72f)
    ROW_BAR -> Screen.dp(me.jagajaga.suslik.people.SusNamingBar.RUNNING_DP)
    else -> null
  }

  override fun createRow(type: Int): View = when (type) {
    TYPE_BAR -> me.jagajaga.suslik.people.SusNamingBar(this, true).apply {
      layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    else -> BetterChatView(context(), tdlib).apply {
      layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(72f))
      Views.setClickable(this)
      RippleSupport.setSimpleWhiteBackground(this, this@SusRecordingController)
      setOnClickListener(this@SusRecordingController)
      attach()
    }
  }

  override fun bindRow(item: ListItem, view: View) {
    view.tag = item
    when (val d = item.data) {
      is BarRow -> (view as me.jagajaga.suslik.people.SusNamingBar).bind(naming.get(d.id))
      is Who.Spoke -> (view as BetterChatView).apply {
        val e = entryFor(d.sp)?.takeIf { it.running() }
        setSuslikProgress(e != null)
        if (e != null) {
          // Being named: the picked name at once, the step under it, Telegram X's progress circle at the right.
          val name = if (e.undo()) e.rowName() ?: d.sp.label else displayName(e.rowName())
          val step = me.jagajaga.suslik.core.VoiceNaming.Words.stepShort(e)
          setTitleColorSet(org.thunderdog.challegram.util.text.TextColorSets.Regular.NORMAL)
          setTitle(name)
          setAvatar(null, if (e.undo()) AvatarPlaceholder.Metadata(SusTranscript.unnamedColor(), Letters("?"))
            else AvatarPlaceholder.Metadata(tdlib.accentColor(SusTranscript.accent(name)), letters(name)))
          setSubtitle(step)
          contentDescription = "$name · $step"
          return@apply
        }
        val sp = d.sp
        // An unnamed voice's whole title is the blue "Speaker 3 · Name this voice" (design 07).
        setTitleColorSet(if (SusTranscript.unnamed(sp)) org.thunderdog.challegram.util.text.TextColorSets.Regular.NEUTRAL
          else org.thunderdog.challegram.util.text.TextColorSets.Regular.NORMAL)
        when {
          sp.owner -> {
            setTitle("You")
            setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(5), letters(tdlib.myUser()?.let { it.firstName + " " + it.lastName } ?: "You")))
          }
          SusTranscript.unnamed(sp) && sp.guess != null -> {
            setTitle(sp.label + " · Likely %s".format(sp.guess.name))
            setAvatar(null, AvatarPlaceholder.Metadata(SusTranscript.unnamedColor(), Letters("?")))
          }
          SusTranscript.unnamed(sp) -> {
            setTitle(sp.label + " · Name this voice")
            setAvatar(null, AvatarPlaceholder.Metadata(SusTranscript.unnamedColor(), Letters("?")))
          }
          else -> {
            setTitle(sp.label)
            setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(SusTranscript.accent(sp.label)), letters(sp.label)))
          }
        }
        val spoke = "Spoke %s · %d%%".format(MeetingData.length(d.seconds), d.share)
        val g = sp.guess?.takeIf { SusTranscript.unnamed(sp) }
        val sub = if (g == null) spoke else spoke + " · %d%% sure".format(Math.round(g.confidence * 100))
        setSubtitle(sub)
        // Drawn rows: name them for accessibility (and the CI check, which taps a row by what it says).
        contentDescription = (if (sp.owner) "You" else if (g != null) sp.label + " · Likely %s".format(g.name)
          else if (SusTranscript.unnamed(sp)) sp.label + " · Name this voice" else sp.label) + " · " + sub
      }
      is Who.Invited -> (view as BetterChatView).apply {
        setTitleColorSet(org.thunderdog.challegram.util.text.TextColorSets.Regular.NORMAL)
        setTitle(d.name)
        setSubtitle("From the calendar event · not heard")
        setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(SusTranscript.accent(d.name)), letters(d.name)))
      }
    }
  }

  override fun bindSetting(item: ListItem, view: SettingView) {
    view.setData(item.stringValue)
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikMeetingDiscuss -> discuss()
      R.id.btn_suslikMeetingMatch -> matchSpeakers()
      R.id.btn_suslikMeetingPlace -> SusMeetings.openMap(context(), recordingId)
      R.id.btn_suslikMeetingNote -> ((v.tag as? ListItem)?.data as? String)?.let { me.jagajaga.suslik.notes.SusNotes.open(context(), it) }
      else -> ((v.tag as? ListItem)?.data as? Who.Spoke)?.let { speakerOptions(it.sp) }
    }
  }

  // ------------------------------------------------------------------ speakers

  private var namingShown = false

  /** From a link while this recording is already open. */
  fun showTab(tab: String?) {
    val i = if (tab == "naming") TRANSCRIPT else TABS.indexOf(tab)
    if (i >= 0) selectTab(i, true)
    if (tab == "naming") detail?.speakers?.firstOrNull { SusTranscript.unnamed(it) }?.let { openSpeaker(it) }
    if (tab?.startsWith("progress") == true) demoProgress(tab)
    if (tab?.startsWith("naming-") == true) {
      selectTab(if (tab.endsWith("-people")) PEOPLE else TRANSCRIPT, true)
      demoNaming(tab)
    }
    if (tab?.startsWith("speaker-change") == true) {
      selectTab(PEOPLE, true)
      demoSpeakerChange(tab)
    }
  }

  /** Demo only (CI captures): the naming progress sheet mid-way ("progress"), finished, failed, or running live. */
  private fun demoProgress(tab: String) {
    if (!SusDemo.isActive) return
    val at = when (tab) { "progress" -> 3400L; "progress-done" -> 8000L; "progress-failed" -> 4000L; else -> null }
    UI.post({ if (!isDestroyed) me.jagajaga.suslik.people.SusVoiceProgress.demo(this, "Conrad Doyle", at, tab == "progress-failed") }, 600)
  }

  /**
   * Demo only (CI captures): Speaker 3 named Conrad Doyle through the real path (SusNaming, the demo's naming job),
   * the job frozen mid-way ("naming-mid"), done with similar voices, failed, or running live. "-people" opens People.
   */
  private fun demoNaming(tab: String) {
    if (!SusDemo.isActive) return
    val kind = tab.removePrefix("naming-").removeSuffix("-people")
    me.jagajaga.suslik.people.SusNaming.demoReset()
    MeetingsDemo.freezeNext = when (kind) { "mid" -> 4000L; "relabel" -> 6900L; "done" -> 9000L; "failed" -> 4000L; else -> null }
    MeetingsDemo.failNext = kind == "failed"
    val sp = detail?.speakers?.firstOrNull { it.speaker == 3 } ?: return
    // "Speaker 3" whatever the page shows now: the reset above unnamed it on the demo's server, the page may not know yet.
    me.jagajaga.suslik.people.SusNaming.start("name", me.jagajaga.suslik.core.VoiceNaming.Asked.speaker("name", recordingId, sp.speaker, "demo-conrad", "Conrad Doyle"),
      "/v1/recordings/$recordingId/speakers/${sp.speaker}/name", JSONObject().put("name", "Conrad Doyle").put("person_id", "demo-conrad"), "Conrad Doyle", "Speaker 3")
    MeetingsDemo.freezeNext = null
    MeetingsDemo.failNext = false
  }

  /**
   * A named speaker on the People tab (you too): their page, Change who this is… (one of your people, you, a new name, or
   * someone else / unknown, for this meeting only), or "not them" (meeting-sync relearns the voice). An unnamed voice
   * opens the voice naming sheet, as before.
   */
  // feature: meetings.speaker_change
  private fun speakerOptions(sp: MeetingData.Speaker) {
    val d = detail ?: return
    entryFor(sp)?.takeIf { it.running() }?.let { me.jagajaga.suslik.people.SusVoiceProgress.follow(this, it.id); return }
    if (SusTranscript.unnamed(sp)) { openSpeaker(sp); return }
    val who = if (sp.owner) "You" else sp.label
    val page = !sp.owner && sp.person != null
    val ids = listOfNotNull(R.id.btn_suslikMeetingSpeaker.takeIf { page }, R.id.btn_suslikSpeakerChange, R.id.btn_suslikVoiceSkip)
    val titles = listOfNotNull("Open %s".format(who).takeIf { page }, "Change who this is…", if (sp.owner) "Not me" else "Not %s".format(who))
    val icons = listOfNotNull(R.drawable.baseline_person_24.takeIf { page }, R.drawable.baseline_edit_24, R.drawable.baseline_close_24)
    val colors = ids.map { if (it == R.id.btn_suslikVoiceSkip) org.thunderdog.challegram.navigation.ViewController.OptionColor.RED
      else org.thunderdog.challegram.navigation.ViewController.OptionColor.NORMAL }
    showOptions(who, ids.toIntArray(), titles.toTypedArray(), colors.toIntArray(), icons.toIntArray()) { _, id ->
      when (id) {
        R.id.btn_suslikMeetingSpeaker -> openSpeaker(sp)
        R.id.btn_suslikSpeakerChange -> changeSpeaker(d, sp)
        R.id.btn_suslikVoiceSkip -> notSpeaker(d, sp, if (sp.owner) "you" else who)
      }
      true
    }
  }

  /** "Who is Blake Ito?": who this speaker of this meeting really is (SusSpeakerChange). */
  // feature: meetings.speaker_change
  private fun changeSpeaker(d: MeetingData.Detail, sp: MeetingData.Speaker) {
    entryFor(sp)?.takeIf { it.running() }?.let { me.jagajaga.suslik.people.SusVoiceProgress.follow(this, it.id); return }
    SusSpeakerChange.open(this, d, sp, talkLine(d, sp))
  }

  /** "Spoke 9:12 · 37%", as the speaker's row on People says it (the owner's split voices counted together). */
  private fun talkLine(d: MeetingData.Detail, sp: MeetingData.Speaker): String {
    val talk = d.talk()
    val total = talk.values.sum().takeIf { it > 0 } ?: 1.0
    val s = if (sp.owner) d.speakers.filter { it.owner }.sumOf { talk[it.speaker] ?: 0.0 } else talk[sp.speaker] ?: 0.0
    return "Spoke %s · %d%%".format(MeetingData.length(s), Math.round(100 * s / total).toInt())
  }

  // feature: people.voices.not_speaker
  private fun notSpeaker(d: MeetingData.Detail, sp: MeetingData.Speaker, who: String) {
    if (sp.owner) {
      showOptions("This voice is not you?", intArrayOf(R.id.btn_suslikVoiceSkip, R.id.btn_cancel),
        arrayOf("Not me", org.thunderdog.challegram.core.Lang.getString(R.string.Cancel))) { _, id ->
        if (id == R.id.btn_suslikVoiceSkip) postNot(d, sp, "me", who)
        true
      }
      return
    }
    postNot(d, sp, sp.person ?: return, who)
  }

  private fun postNot(d: MeetingData.Detail, sp: MeetingData.Speaker, person: String, who: String) {
    me.jagajaga.suslik.people.SusVoiceProgress.start(this, who, "not", "/v1/recordings/${d.id}/speakers/${sp.speaker}/not", JSONObject().put("person", person)) { load() }
  }

  /** A line's speaker tapped in the transcript: "Who is…?" for a voice nobody named; else their page or who they are. */
  // feature: people.voices.tap_speaker, meetings.speaker_change
  private fun onSpeakerTapped(line: Int) {
    val d = detail ?: return
    val sp = d.turns.getOrNull(line)?.let { t -> d.speakers.firstOrNull { it.speaker == t.speaker } } ?: return
    if (SusTranscript.unnamed(sp) || entryFor(sp)?.running() == true) { openSpeaker(sp); return }
    val who = if (sp.owner) "You" else sp.label
    val page = !sp.owner && sp.person != null
    val ids = listOfNotNull(R.id.btn_suslikMeetingSpeaker.takeIf { page }, R.id.btn_suslikSpeakerChange)
    val titles = listOfNotNull("Open %s".format(who).takeIf { page }, "Change who this is…")
    val icons = listOfNotNull(R.drawable.baseline_person_24.takeIf { page }, R.drawable.baseline_edit_24)
    showOptions(who, ids.toIntArray(), titles.toTypedArray(), IntArray(ids.size) { org.thunderdog.challegram.navigation.ViewController.OptionColor.NORMAL },
      icons.toIntArray()) { _, id ->
      when (id) {
        R.id.btn_suslikMeetingSpeaker -> openSpeaker(sp)
        R.id.btn_suslikSpeakerChange -> changeSpeaker(d, sp)
      }
      true
    }
  }

  /** A speaker: name the voice when nobody did yet, else their page. */
  // feature: people.voices.tap_speaker
  fun openSpeaker(sp: MeetingData.Speaker) {
    val d = detail ?: return
    // Being named: no second naming, the steps instead.
    entryFor(sp)?.takeIf { it.running() }?.let { me.jagajaga.suslik.people.SusVoiceProgress.follow(this, it.id); return }
    when {
      sp.owner -> Unit
      SusTranscript.unnamed(sp) -> SusVoiceNaming.show(this, d, sp) { load() }
      sp.person != null -> me.jagajaga.suslik.people.SusPeople.openPerson(context(), sp.person)
    }
  }

  // ------------------------------------------------------------------ playback

  private var followed = -1

  private fun onPlayback(playing: Boolean, position: Double) {
    val d = detail ?: return
    if (isFocused) navigationController?.floatingButton?.let {
      it.setIcons(R.drawable.baseline_play_arrow_36_white, R.drawable.baseline_pause_36_white)
      it.setFactor(if (playing) 1f else 0f)
    }
    bar?.set(d.title, playing, position, player?.length ?: d.length, player?.speed ?: 1f)
    // Keep the line being played in view, as Telegram X does for the message being played.
    val chat = transcriptChat ?: return
    val line = d.turns.indexOfLast { it.start <= position + 0.01 }
    if (playing && line >= 0 && line != followed) {
      followed = line
      messages?.highlightMessage(tgx.td.MessageId(chat.id, SusTranscript.messageId(line)))
    }
  }

  override fun onFloatingButtonPressed() = togglePlay()

  fun togglePlay() {
    player?.toggle()
  }

  override fun onBlur() {
    super.onBlur()
    player?.pause()
  }

  // ------------------------------------------------------------------ menu, search

  /** meeting-sync is matching speakers to people in the background: the People tab picks the result up when it lands. */
  private fun refreshGuesses(attempt: Int) {
    if (attempt >= 12) return
    UI.post({
      if (isDestroyed) return@post
      MeetingData.get("/v1/recordings/${recordingId}/detail") { o, _ ->
        val d = o?.let { runCatching { MeetingData.parseDetail(it) }.getOrNull() } ?: return@get
        if (isDestroyed) return@get
        detail = d
        fillAll()
        if (d.matching) refreshGuesses(attempt + 1)
      }
    }, 5000)
  }

  /** "Match speakers from the transcript": ask meeting-sync again now, then show what it found. */
  // feature: people.voices.match_speakers
  private fun matchSpeakers() {
    UI.showToast("Matching speakers from the transcript…", android.widget.Toast.LENGTH_SHORT)
    MeetingData.post("/v1/recordings/${recordingId}/speakers/match", JSONObject()) { o, err ->
      if (isDestroyed) return@post
      if (err != null) { UI.showToast(err, android.widget.Toast.LENGTH_SHORT); return@post }
      val n = o?.optJSONObject("matches")?.length() ?: 0
      UI.showToast(if (n == 0) "No one to match from the transcript"
        else "%d speakers matched: tap one to confirm".format(n), android.widget.Toast.LENGTH_SHORT)
      refreshGuesses(0)
    }
  }

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_suslikRecording) {
      header.addSearchButton(menu, this)
      header.addMoreButton(menu, this)
    }
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    when (id) {
      R.id.menu_btn_search -> openSearchMode()
      R.id.menu_btn_more -> showMore(
        intArrayOf(R.id.btn_suslikMeetingDiscuss, R.id.btn_suslikMeetingMatch, R.id.btn_suslikMeetingMap, R.id.btn_suslikMeetingShareFiles,
          R.id.btn_suslikMeetingShare),
        arrayOf("Discuss in a chat", "Match speakers from transcript",
          "Show on the map", "Share as files…",
          "Share the summary as text"),
        intArrayOf(R.drawable.baseline_chat_bubble_24, R.drawable.baseline_person_24, R.drawable.baseline_map_24, R.drawable.baseline_share_24,
          R.drawable.baseline_format_quote_close_24))
    }
  }

  override fun onMoreItemPressed(id: Int) {
    when (id) {
      R.id.btn_suslikMeetingDiscuss -> discuss()
      R.id.btn_suslikMeetingMap -> SusMeetings.openMap(context(), recordingId)
      R.id.btn_suslikMeetingShare -> shareSummary()
      // feature: meetings.export
      R.id.btn_suslikMeetingShareFiles -> SusMeetingShare.ask(this, listOf(recordingId)) { detail?.title ?: known?.title }
    }
  }

  // feature: meetings.discuss
  fun discuss() = SusMeetings.discuss(context(), listOf(recordingId)) {}

  // feature: meetings.share_summary
  private fun shareSummary() {
    val d = detail ?: return
    val text = buildString {
      appendLine(d.title)
      appendLine(subtitle(true))
      if (d.description.isNotBlank()) { appendLine(); appendLine(d.description) }
      if (d.keyPoints.isNotEmpty()) { appendLine(); d.keyPoints.forEach { appendLine("• $it") } }
      if (d.actions.isNotEmpty()) { appendLine(); d.actions.forEach { a -> appendLine("☐ " + a.task + listOf(a.owner, a.due).filter { it.isNotBlank() }.joinToString(" · ").let { if (it.isEmpty()) "" else " — $it" }) } }
    }
    context().startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.trim()), null))
  }

  override fun onSearchInputChanged(query: String) {
    super.onSearchInputChanged(query)
    val q = query.trim()
    val d = detail ?: return
    val chat = transcriptChat ?: return
    if (q.length < 2) return
    val line = d.turns.indexOfFirst { it.text.contains(q, true) }
    if (line < 0) return
    selectTab(TRANSCRIPT, true)
    messages?.highlightMessage(tgx.td.MessageId(chat.id, SusTranscript.messageId(line)))
  }

  override fun destroy() {
    super.destroy()
    me.jagajaga.suslik.people.SusNaming.unlisten(namingChanged)
    me.jagajaga.suslik.people.VoiceTaskEvents.remove(voiceChanged)
    transcriptChat?.let { SusTranscript.unbind(it.id) }
    player?.release()
  }
}

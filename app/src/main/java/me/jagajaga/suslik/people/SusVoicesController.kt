/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import android.content.Context
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibAccentColor
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView

/** "Voices to name": every recurring voice without a name; tap opens the voice's page, where it is named. */
// feature: people.voices
class SusVoicesController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  private companion object { const val TYPE_BAR = 1 }
  override fun getId(): Int = R.id.controller_suslikVoices
  override fun getName(): CharSequence = tr("Voices to name", "Голоса без имени")

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var voices: List<VoiceEntry>? = null
  private var error: String? = null

  private val naming get() = SusNaming.store()

  /** The newest voice naming not closed (it may have left the list already): its bar on top. */
  private fun barEntry() = naming.all().firstOrNull { !it.dismissed && it.asked.recording == null && it.asked.voice != null }

  override fun items(): List<ListItem> = buildList {
    barEntry()?.let { e ->
      add(ListItem(ListItem.TYPE_CUSTOM - TYPE_BAR, R.id.btn_suslikMeetingNaming).setData(e.id))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
    }
    val list = voices
    if (list == null || list.isEmpty()) {
      val text = error ?: if (list != null) tr("All caught up: every recurring voice has a name.", "Все голоса названы.") else null
      if (text != null) {
        add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
        add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, text, false))
      }
      return@buildList
    }
    list.forEachIndexed { i, v ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikPeopleRow).setData(v))
    }
  }

  override fun createRow(): View = BetterChatView(context(), tdlib).apply {
    layoutParams = RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(80f))
    Views.setClickable(this)
    RippleSupport.setSimpleWhiteBackground(this, this@SusVoicesController)
    setOnClickListener(this@SusVoicesController)
    setSubtitleLines(2)
    attach()
  }

  override fun createRow(type: Int): View = SusNamingBar(this, true).apply {
    layoutParams = RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
  }

  override fun bindRow(item: ListItem, view: View) {
    if (view is SusNamingBar) {
      view.bind(naming.get(item.data as String))
      return
    }
    val row = view as BetterChatView
    val v = item.data as VoiceEntry
    view.tag = item
    row.setTime(v.lastSeen?.let { PeopleText.date(context(), it) })
    val e = naming.forVoice(v.id)?.takeIf { it.running() }
    row.setSuslikProgress(e != null)
    if (e != null) {
      // Being named: the picked person at once, the step under it (the row takes no second naming until it ends).
      val name = e.rowName()?.let { if (it == "me") tr("You", "Вы") else it } ?: v.label
      val step = me.jagajaga.suslik.core.VoiceNaming.Words.stepShort(e, SusNaming.ru())
      row.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(me.jagajaga.suslik.meetings.SusTranscript.accent(name)), Letters(People.initials(name))))
      row.setTitle(name)
      row.setSubtitle(step)
      row.contentDescription = "$name · $step"
      return
    }
    row.setAvatar(null, AvatarPlaceholder.Metadata(me.jagajaga.suslik.meetings.SusTranscript.unnamedColor(), Letters("?")))
    row.setTitle(v.label)
    row.setSubtitle(v.suggestion ?: PeopleText.meetings(v.meetings))
    row.contentDescription = v.label + " · " + (v.suggestion ?: PeopleText.meetings(v.meetings))
  }

  private val namingChanged: () -> Unit = { if (!isDestroyed) rebuild() }
  private val voiceChanged: () -> Unit = { if (!isDestroyed) load() }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    SusNaming.listen(namingChanged)
    VoiceTaskEvents.add(voiceChanged)
    SusNaming.adopt()
    load()
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) load()
    focusedOnce = true
  }

  override fun destroy() {
    super.destroy()
    SusNaming.unlisten(namingChanged)
    VoiceTaskEvents.remove(voiceChanged)
    scope.cancel()
  }

  /** "Updating…" / "Couldn't update" over the saved voices. */
  private val sync by lazy { me.jagajaga.suslik.cache.SusSync(this, "voices") } // made before the first load, which runs before the frame exists

  override fun onRoot(root: android.widget.FrameLayout) {
    sync.attach(root)
  }

  /** The voices the phone saved with the People list at once, then the server's in place. */
  private fun load() {
    var stale = false
    if (voices == null) PeopleData.cachedList(context())?.let { (saved, old) ->
      voices = saved.unknown
      stale = old
      rebuild()
    }
    if (voices != null) sync.begin(stale)
    scope.launch {
      runCatching { PeopleData.list(context()) }
        .onSuccess { fresh ->
          error = null
          if (fresh.unknown != voices) { voices = fresh.unknown; rebuild() }
          sync.done()
        }
        .onFailure {
          if (it is kotlinx.coroutines.CancellationException) return@onFailure // the screen closed
          val message = it.message ?: it.javaClass.simpleName
          if (voices == null) { error = message; rebuild() } else sync.failed(message) { load() }
        }
    }
  }

  override fun onClick(v: View) {
    val voice = (v.tag as? ListItem)?.data as? VoiceEntry ?: return
    naming.forVoice(voice.id)?.takeIf { it.running() }?.let { SusVoiceProgress.follow(this, it.id); return }
    // One naming flow (design 06): the same sheet as in a recording's transcript.
    me.jagajaga.suslik.meetings.SusVoiceNaming.showVoice(this, voice.id, voice.label, { PeopleData.sample(context(), voice.id) }) { load() }
  }
}

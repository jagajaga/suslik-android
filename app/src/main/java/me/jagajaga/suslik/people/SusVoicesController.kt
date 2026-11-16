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
  override fun getId(): Int = R.id.controller_suslikVoices
  override fun getName(): CharSequence = tr("Voices to name", "Голоса без имени")

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var voices: List<VoiceEntry>? = null
  private var error: String? = null

  override fun items(): List<ListItem> = buildList {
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

  override fun bindRow(item: ListItem, view: View) {
    val row = view as BetterChatView
    val v = item.data as VoiceEntry
    view.tag = item
    row.setAvatar(null, AvatarPlaceholder.Metadata(me.jagajaga.suslik.meetings.SusTranscript.unnamedColor(), Letters("?")))
    row.setTitle(v.label)
    row.setTime(v.lastSeen?.let { PeopleText.date(context(), it) })
    row.setSubtitle(v.suggestion ?: PeopleText.meetings(v.meetings))
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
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
    // One naming flow (design 06): the same sheet as in a recording's transcript.
    me.jagajaga.suslik.meetings.SusVoiceNaming.showVoice(this, voice.id, voice.label, { PeopleData.sample(context(), voice.id) }) { load() }
  }
}

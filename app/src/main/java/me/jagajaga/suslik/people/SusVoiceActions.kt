/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import android.content.Context
import android.view.View
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import me.jagajaga.meetingsync.Prefs
import me.jagajaga.meetingsync.ServerApi
import me.jagajaga.suslik.meetings.MeetingData
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusApi
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView
import kotlin.concurrent.thread

/**
 * Meeting Sync's voice fixes on a person's page, in Telegram X's option sheets and list pages: per sample "Not <name>"
 * (a counter-example, the meeting speaker is matched again), split it off into a new voice, or move it to another
 * voice; for the whole voice, merge with another voice or mark it as never the same as another. Calls go to
 * meeting-sync through the gateway proxy with this device's session.
 */
object SusVoiceActions {
  private fun who(p: PersonPage) = if (p.owner) tr("you", "вы") else p.name

  private fun relabelled(r: JSONObject) = VoiceSamples.relabelled(r.optInt("relabelled")) {
    tr(People.en(it, "recording relabelled", "recordings relabelled"), People.ru(it, "запись обновлена", "записи обновлены", "записей обновлено"))
  }

  /** Runs [call] on a worker thread against meeting-sync, then [after] with its answer on the UI thread. */
  private fun call(c: ViewController<*>, call: (ServerApi) -> JSONObject, after: (JSONObject) -> Unit) {
    if (SusDemo.isActive) {
      UI.showToast(tr("Demo: nothing is saved", "Демо: ничего не сохраняется"), Toast.LENGTH_SHORT)
      return
    }
    val app = c.context().applicationContext
    UI.showToast(tr("Saving…", "Сохраняю…"), Toast.LENGTH_SHORT)
    thread(name = "suslik-voice", isDaemon = true) {
      val r = runCatching { call(Prefs(app).let { ServerApi(it.server, it.token) }) }
      UI.post {
        r.onSuccess { if (!c.isDestroyed) after(it) }.onFailure { UI.showToast(it.message ?: it.toString(), Toast.LENGTH_LONG) }
      }
    }
  }

  /** A red-or-blue question with one action and Cancel. */
  internal fun confirm(c: ViewController<*>, question: String, action: String, icon: Int, red: Boolean, then: () -> Unit) {
    c.showOptions(question, intArrayOf(R.id.btn_done, R.id.btn_cancel), arrayOf(action, tr("Cancel", "Отмена")),
      intArrayOf(if (red) ViewController.OptionColor.RED else ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
      intArrayOf(icon, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_done) then()
      true
    }
  }

  /**
   * The actions of one sample (tap on its row): listen, open the meeting, "Not <name>", split off, move to another voice.
   * [play] plays it in its row; [reload] refreshes the page after a change.
   */
  fun sample(c: ViewController<*>, p: PersonPage, s: VoiceSample, play: () -> Unit, reload: () -> Unit) {
    val voice = p.voiceId ?: p.id
    val actions = VoiceSamples.actions(s, p.samples.count { it.inVoiceprint })
    val ids = actions.map {
      when (it) {
        SampleAction.PLAY -> R.id.btn_suslikSamplePlay
        SampleAction.OPEN_MEETING -> R.id.btn_suslikSampleOpen
        SampleAction.NOT_THEM -> R.id.btn_suslikSampleNot
        SampleAction.SPLIT -> R.id.btn_suslikSampleSplit
        SampleAction.MOVE -> R.id.btn_suslikSampleMove
      }
    }.toIntArray()
    val titles = actions.map {
      when (it) {
        SampleAction.PLAY -> tr("Listen", "Прослушать")
        SampleAction.OPEN_MEETING -> tr("Open the meeting", "Открыть встречу")
        SampleAction.NOT_THEM -> if (p.owner) tr("Not me", "Это не я") else tr("Not ${p.name}", "Это не ${p.name}")
        SampleAction.SPLIT -> tr("Split off as a new voice", "Отделить в новый голос")
        SampleAction.MOVE -> tr("Move to another voice…", "Перенести в другой голос…")
      }
    }.toTypedArray()
    val colors = actions.map { if (it == SampleAction.NOT_THEM) ViewController.OptionColor.RED else ViewController.OptionColor.NORMAL }.toIntArray()
    val icons = actions.map {
      when (it) {
        SampleAction.PLAY -> R.drawable.baseline_volume_up_24
        SampleAction.OPEN_MEETING -> R.drawable.baseline_graphic_eq_24
        SampleAction.NOT_THEM -> R.drawable.baseline_remove_circle_24
        SampleAction.SPLIT -> R.drawable.baseline_content_cut_24
        SampleAction.MOVE -> R.drawable.baseline_swap_horiz_24
      }
    }.toIntArray()
    val title = VoiceSamples.title(s, tr("Telegram voice note", "Голосовое из Telegram"), tr("Recording", "Запись"))
    c.showOptions(title, ids, titles, colors, icons) { _, id ->
      when (id) {
        R.id.btn_suslikSamplePlay -> play()
        R.id.btn_suslikSampleOpen -> s.job?.let { job ->
          (c.context() as? org.thunderdog.challegram.MainActivity)?.let { me.jagajaga.suslik.ui.SusLinks.route(it, me.jagajaga.suslik.core.SusLink.meeting(job)) }
        }
        R.id.btn_suslikSampleNot -> confirm(c, if (p.owner) tr("Not you?", "Это не вы?") else tr("Not ${p.name}?", "Это не ${p.name}?"),
          tr("Not ${who(p)}", "Не ${who(p)}"), R.drawable.baseline_remove_circle_24, true) {
          // A counter-example: voices like it are not matched to them again, what was learned from it is dropped,
          // and the meeting speaker is matched again (to someone else or a new voice).
          call(c, { it.notSample(voice, s.source) }) { r ->
            val now = r.optString("label").takeIf { l -> l.isNotBlank() && l != "null" }
            UI.showToast(tr("Noted: not ${who(p)}", "Учтено: не ${who(p)}") + (now?.let { " — " + tr("now $it", "теперь $it") } ?: "") + relabelled(r),
              Toast.LENGTH_LONG)
            reload()
          }
        }
        R.id.btn_suslikSampleSplit -> confirm(c, tr("Split off from ${p.name}? This recording becomes a separate voice and is never merged back automatically.",
          "Отделить от ${p.name}? Эта запись станет отдельным голосом и не будет объединена обратно автоматически."),
          tr("Split off", "Отделить"), R.drawable.baseline_content_cut_24, false) {
          call(c, { it.splitSample(s.source) }) { r ->
            UI.showToast(tr("Split off from ${who(p)}", "Отделено от ${who(p)}") + relabelled(r), Toast.LENGTH_LONG)
            reload()
          }
        }
        R.id.btn_suslikSampleMove -> pick(c, p, tr("Move to…", "Перенести в…"),
          tr("“$title” leaves ${p.name}'s voice and joins the one you pick.", "«$title» уйдёт из голоса ${p.name} в выбранный голос.")) { target ->
          // Split it off, then merge the new voice into the chosen one (meeting-sync keeps the named voice).
          call(c, { api ->
            val split = api.splitSample(s.source)
            val created = split.optString("person")
            val merged = api.mergeVoice(created, target.id)
            merged.put("relabelled", merged.optInt("relabelled") + split.optInt("relabelled"))
          }) { r ->
            UI.showToast(tr("Moved to ${label(target)}", "Перенесено в ${label(target)}") + relabelled(r), Toast.LENGTH_LONG)
            reload()
          }
        }
      }
      true
    }
  }

  /** "Same voice as…": merges this voice with a picked one; [after] gets the voice that remains (meeting-sync keeps the named one). */
  fun merge(c: ViewController<*>, p: PersonPage, after: (String) -> Unit) {
    val voice = p.voiceId ?: p.id
    pick(c, p, tr("Same voice as…", "Тот же голос, что…"),
      tr("${p.name} and the voice you pick become one: samples, meetings and names together.", "${p.name} и выбранный голос станут одним: образцы, встречи и имена вместе.")) { target ->
      call(c, { it.mergeVoice(voice, target.id) }) { r ->
        UI.showToast(tr("United with ${label(target)}", "Объединено с ${label(target)}") + relabelled(r), Toast.LENGTH_LONG)
        after(r.optString("person").ifBlank { voice })
      }
    }
  }

  /** "Not the same as…": this voice and the picked one are never merged or suggested as one again. */
  fun notSame(c: ViewController<*>, p: PersonPage, after: () -> Unit) {
    val voice = p.voiceId ?: p.id
    pick(c, p, tr("Not the same as…", "Не тот же, что…"),
      tr("They will never be merged or suggested as one person again.", "Их больше не будут объединять или предлагать как одного человека.")) { target ->
      if (SusDemo.isActive) {
        UI.showToast(tr("Demo: nothing is saved", "Демо: ничего не сохраняется"), Toast.LENGTH_SHORT)
        return@pick
      }
      // POST /v1/voices/<id>/not {person}: meetingsync-core has no call for it, so straight through the gateway proxy.
      SusApi.call("POST", MeetingData.PREFIX + "/v1/voices/" + SusApi.q(voice) + "/not", JSONObject().put("person", target.id).toString()) { json, err ->
        UI.post {
          if (json == null) UI.showToast(err ?: "?", Toast.LENGTH_LONG)
          else {
            UI.showToast(tr("Noted: ${p.name} is not ${label(target)}", "Учтено: ${p.name} — не ${label(target)}") +
              relabelled(runCatching { JSONObject(json) }.getOrDefault(JSONObject())), Toast.LENGTH_LONG)
            if (!c.isDestroyed) after()
          }
        }
      }
    }
  }

  internal fun label(v: VoiceChoice) = if (v.owner) tr("you", "вами") else v.label

  /** The picker page; the choice is confirmed there, then the page closes and [picked] runs. */
  private fun pick(c: ViewController<*>, p: PersonPage, title: String, hint: String, picked: (VoiceChoice) -> Unit) {
    val a = c.context() as? org.thunderdog.challegram.MainActivity ?: return
    a.navigation().navigateTo(SusVoicePickerController(a, a.currentTdlib()).setup(p, title, hint, picked))
  }
}

/** A Telegram X list of voices to pick from (merge, move a sample, not the same): alike first, then you and everyone named. */
class SusVoicePickerController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  private var page: PersonPage? = null
  private var title = ""
  private var hint = ""
  private var picked: ((VoiceChoice) -> Unit)? = null
  private var choices: List<VoiceChoice>? = null
  private var error: String? = null
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

  fun setup(p: PersonPage, title: String, hint: String, picked: (VoiceChoice) -> Unit): SusVoicePickerController {
    page = p
    this.title = title
    this.hint = hint
    this.picked = picked
    return this
  }

  override fun getId(): Int = R.id.controller_suslikVoicePicker
  override fun getName(): CharSequence = title

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, hint, false))
    val list = choices
    if (list.isNullOrEmpty()) {
      val text = error ?: if (list != null) tr("No other voices yet", "Других голосов пока нет") else null
      if (text != null) add(ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, text, false))
      return@buildList
    }
    val alike = list.filter { it.similarity != null }
    val rest = list.filter { it.similarity == null }
    fun section(header: String, rows: List<VoiceChoice>) {
      if (rows.isEmpty()) return
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, header, false))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      rows.forEachIndexed { i, v ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikVoiceChoice).setData(v))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    section(tr("Sounds alike", "Похожие голоса"), alike)
    section(tr("Everyone", "Все"), rest)
  }

  override fun createRow(): View = BetterChatView(context(), tdlib).apply {
    layoutParams = RecyclerView.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(72f))
    Views.setClickable(this)
    RippleSupport.setSimpleWhiteBackground(this, this@SusVoicePickerController)
    setOnClickListener(this@SusVoicePickerController)
    attach()
  }

  override fun bindRow(item: ListItem, view: View) {
    val row = view as BetterChatView
    val v = item.data as VoiceChoice
    view.tag = item
    val name = if (v.owner) tr("You", "Вы") else v.label
    // The same colours as People (and "You" as on a recording's People tab: your initials in blue).
    val mine = tdlib.myUser()?.let { (it.firstName + " " + it.lastName).trim() }?.takeIf { it.isNotEmpty() } ?: name
    row.setAvatar(null, if (v.owner) AvatarPlaceholder.Metadata(tdlib.accentColor(5), Letters(People.initials(mine)))
      else if (v.named) AvatarPlaceholder.Metadata(PeopleText.accent(tdlib, v.id, v.accent), Letters(People.initials(name)))
      else AvatarPlaceholder.Metadata(me.jagajaga.suslik.meetings.SusTranscript.unnamedColor(), Letters("?")))
    row.setTitle(name)
    row.setTime(null)
    row.setSubtitle(listOfNotNull(
      v.similarity?.let { tr("sounds ${Math.round(it * 100)}% alike", "похож на ${Math.round(it * 100)}%") },
      v.meetings.takeIf { it > 0 }?.let { PeopleText.meetings(it) },
    ).joinToString(" · "))
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    super.onCreateView(context, recyclerView)
    val p = page ?: return
    scope.launch {
      runCatching { PeopleData.choices(context(), p) }
        .onSuccess { choices = it; error = null }
        .onFailure { error = it.message ?: it.javaClass.simpleName }
      rebuild()
    }
  }

  override fun destroy() {
    super.destroy()
    scope.cancel()
  }

  override fun onClick(v: View) {
    val choice = (v.tag as? ListItem)?.data as? VoiceChoice ?: return
    val then = picked ?: return
    SusVoiceActions.confirm(this, title.removeSuffix("…") + " " + SusVoiceActions.label(choice) + "?", tr("Yes", "Да"), R.drawable.baseline_check_24, false) {
      navigateBack()
      then(choice)
    }
  }
}

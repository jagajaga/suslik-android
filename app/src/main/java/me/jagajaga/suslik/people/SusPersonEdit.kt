/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import android.widget.Toast
import me.jagajaga.meetingsync.Prefs
import me.jagajaga.meetingsync.ServerApi
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import kotlin.concurrent.thread

/**
 * Editing people in Telegram X's own option sheets and input alerts (what Meeting Sync's Compose page did): rename,
 * other names (aliases), naming or skipping an unknown voice. Calls go to meeting-sync through the gateway proxy.
 */
object SusPersonEdit {
  private val ids = intArrayOf(R.id.btn_suslikOption0, R.id.btn_suslikOption1, R.id.btn_suslikOption2, R.id.btn_suslikOption3)

  private fun options(c: ViewController<*>, titles: List<String>, picked: (Int) -> Unit) {
    val use = ids.copyOf(titles.size)
    c.showOptions(use, titles.toTypedArray()) { _, id ->
      use.indexOf(id).takeIf { it >= 0 }?.let(picked)
      true
    }
  }

  private fun ask(c: ViewController<*>, title: String, value: String?, then: (String) -> Unit) {
    c.openInputAlert(title, tr("Name", "Имя"), R.string.Done, R.string.Cancel, value, { _, result ->
      val v = result.trim()
      if (v.isNotEmpty()) then(v)
      v.isNotEmpty()
    }, true)
  }

  /** Runs [call] on a worker thread against meeting-sync, then [after] on the UI thread. */
  private fun call(c: ViewController<*>, call: (ServerApi) -> Unit, after: () -> Unit) {
    if (SusDemo.isActive) {
      UI.showToast(tr("Demo: nothing is saved", "Демо: ничего не сохраняется"), Toast.LENGTH_SHORT)
      return
    }
    val app = c.context().applicationContext
    thread(name = "suslik-person-edit", isDaemon = true) {
      val r = runCatching { call(Prefs(app).let { ServerApi(it.server, it.token, ServerApi.screenChanges) }) }
      UI.post {
        r.onSuccess { me.jagajaga.suslik.cache.SusCache.invalidate(); if (!c.isDestroyed) after() }.onFailure { UI.showToast(it.message ?: it.toString(), Toast.LENGTH_LONG) }
      }
    }
  }

  /** A person's page, "Edit": who the voice is (the person picker), rename the person, add another name, remove one. */
  fun show(c: ViewController<*>, p: PersonPage, after: () -> Unit) {
    val reg = p.registryId
    val voice = p.voiceId
    val items = ArrayList<Pair<String, () -> Unit>>()
    // A voice only (nobody linked yet) is named by picking who it is; a person's voice can be someone else's.
    if (voice != null && !p.owner) items.add((if (reg == null) tr("Name this voice", "Назвать голос") else tr("This voice is someone else…", "Это голос другого человека…")) to {
      nameVoice(c, voice, p.name, after)
    })
    if (reg != null) items.add(tr("Rename", "Переименовать") to {
      ask(c, tr("Rename", "Переименовать"), p.name) { name -> call(c, { api -> api.renamePerson(reg, name) }, after) }
    })
    if (reg != null) {
      items.add(tr("Add another name", "Добавить другое имя") to {
        ask(c, tr("Another name", "Другое имя"), null) { alias -> call(c, { it.aliasPerson(reg, alias) }, after) }
      })
      if (p.aliases.isNotEmpty()) items.add(tr("Remove a name", "Убрать имя") to {
        options(c, p.aliases) { i -> call(c, { it.aliasPerson(reg, p.aliases[i], remove = true) }, after) }
      })
    }
    if (items.isEmpty()) return
    options(c, items.map { it.first }) { items[it].second() }
  }

  /** Names [voiceId] (heard as [label]) as a person picked in the person picker, with the voice's suggestions on top. */
  fun nameVoice(c: ViewController<*>, voiceId: String, label: String, after: () -> Unit) {
    me.jagajaga.suslik.meetings.MeetingData.get("/v1/voices/" + me.jagajaga.suslik.ui.SusApi.q(voiceId)) { o, _ ->
      if (c.isDestroyed) return@get
      val suggestions = o?.let { runCatching { me.jagajaga.suslik.meetings.MeetingData.parseVoice(it).suggestions.take(3) }.getOrNull() }.orEmpty()
      me.jagajaga.suslik.meetings.SusVoiceNaming.pickPerson(c, label, suggestions) { name, personId ->
        // Followed app-wide: the person page shows the step, People and the recordings reload when it is over.
        val e = SusNaming.start("name", me.jagajaga.suslik.core.VoiceNaming.Asked.voice("name", voiceId, personId, name),
          "/v1/voices/" + me.jagajaga.suslik.ui.SusApi.q(voiceId) + "/name",
          org.json.JSONObject().put("name", name).apply { personId?.let { put("person_id", it) } }, name, label)
        SusVoiceProgress.afterPick(c, e)
      }
    }
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.VoiceNaming
import me.jagajaga.suslik.meetings.MeetingData
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusApi
import org.json.JSONObject
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import java.io.File
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Namings in progress for the whole app (the state is [VoiceNaming], JVM-tested): the picked name shows on the row at
 * once, the row and the recording's bar follow Meeting Sync's task while the owner moves around, and a restarted app
 * picks up what was running from the file it keeps and from `GET /v1/voices/tasks`. When one ends the screens reload
 * ([VoiceTaskEvents]); a failure puts the old label back. The progress sheet ([SusVoiceProgress]) still opens after a
 * pick, as before, and follows the same task; it opens again from a bar or a busy row.
 */
// feature: meetings.voice_naming_progress
object SusNaming {
  private var file: File? = null
  private var store: VoiceNaming? = null
  private val listeners = CopyOnWriteArrayList<() -> Unit>()
  /** Local ids whose POST is on its way. */
  private val sending = HashSet<String>()
  private var ticking = false
  private var lastAdopt = 0L
  /** Bars on screen and the entry each shows (a finished one shown there needs no toast). */
  private val shown = WeakHashMap<View, String>()

  fun ru(): Boolean = java.util.Locale.getDefault().language == "ru"
  private fun now() = System.currentTimeMillis()

  /** Once per process (SusStartup): where namings are kept between starts. */
  fun install(context: Context) {
    file = File(context.filesDir, "suslik-voice-naming.json")
  }

  fun store(): VoiceNaming {
    store?.let { it.prune(now()); return it } // finished ones leave the screens after a while
    val text = runCatching { file?.takeIf { it.isFile }?.readText() }.getOrNull()
    val s = VoiceNaming.load(text, now())
    store = s
    if (s.anyRunning()) UI.post { tick() }
    return s
  }

  fun listen(l: () -> Unit) { listeners.add(l) }
  fun unlisten(l: () -> Unit) { listeners.remove(l) }

  private fun changed() {
    val s = store ?: return
    runCatching { file?.writeText(s.save()) }
    listeners.forEach { it() }
  }

  /**
   * Names a voice (or undoes a naming): [shownName] goes on the row now, [oldLabel] comes back if it fails. Null when
   * the row is still busy with an earlier one.
   */
  fun start(kind: String, asked: VoiceNaming.Asked, path: String, body: JSONObject, shownName: String?, oldLabel: String?): VoiceNaming.Entry? {
    val e = store().begin(kind, asked, path, body.toString(), shownName, oldLabel, now())
    if (e == null) {
      UI.showToast(tr("This voice is still being named", "Этот голос ещё называется"), Toast.LENGTH_SHORT)
      return null
    }
    android.util.Log.i("Suslik", "naming: start ${e.id} $kind ${asked.row()} \"$shownName\" (was \"$oldLabel\")")
    send(e)
    changed()
    return e
  }

  private fun send(e: VoiceNaming.Entry) {
    val local = e.id
    sending.add(local)
    MeetingData.post("${e.path}?async=true", runCatching { JSONObject(e.body ?: "{}") }.getOrDefault(JSONObject())) { o, err ->
      sending.remove(local)
      val s = store()
      val after = if (o == null) s.sendFailed(local, err, now()) else s.accepted(local, o, now())
      android.util.Log.i("Suslik", "naming: sent $local → ${after?.id} ${after?.status}" + (err?.let { " ($it)" } ?: ""))
      if (after != null && !after.running()) finished(after)
      changed()
      tick()
    }
  }

  private val tickRunnable = Runnable { tickNow() }

  private fun tick() {
    if (ticking) return
    ticking = true
    UI.post(tickRunnable, 250)
  }

  private fun tickNow() {
    ticking = false
    val s = store()
    val n = now()
    val before = s.running().map { it.id }.toSet()
    val due = s.due(n)
    s.expireUnsent(n, sending.isNotEmpty())
    val ended = before.mapNotNull { s.get(it) }.filter { !it.running() }
    ended.forEach { finished(it) }
    if (ended.isNotEmpty()) changed()
    due.forEach { poll(it.id) }
    if (s.anyRunning()) {
      ticking = true
      UI.post(tickRunnable, 250)
    }
  }

  private fun poll(id: String) {
    MeetingData.get("/v1/voices/tasks/" + SusApi.q(id), cache = false) { o, err ->
      val s = store()
      val n = now()
      val e = when {
        o != null -> s.update(o, n)
        err != null && (err.contains("unknown task") || err.contains("404")) -> s.notFound(id, n)
        else -> s.pollFailed(id, n)
      }
      if (e != null) {
        if (!e.running()) finished(e)
        changed()
      }
    }
  }

  /** It ended: the screens reload what the server has now (done, or lost: it may or may not have been made). */
  private fun finished(e: VoiceNaming.Entry) {
    android.util.Log.i("Suslik", "naming: ${e.id} ${e.status} · " + VoiceNaming.Words.title(e, false) + " · " + VoiceNaming.Words.detail(e, false))
    if (e.done() || e.lost()) VoiceTaskEvents.changed()
    UI.post({
      if (isShown(e.id)) store().report(e.id)
      else if (store().report(e.id)) UI.showToast(VoiceNaming.Words.toast(e, ru()), if (e.done()) Toast.LENGTH_SHORT else Toast.LENGTH_LONG)
    }, 400)
  }

  private fun isShown(id: String): Boolean = shown.entries.any { (v, i) -> i == id && v.isShown && v.isAttachedToWindow }

  internal fun showing(view: View, id: String?) {
    if (id == null) shown.remove(view) else shown[view] = id
  }

  /** Running namings started elsewhere (another device, before a restart): asked for when Meetings or People open. */
  fun adopt(force: Boolean = false) {
    val n = now()
    if (!force && n - lastAdopt < 15_000) return
    lastAdopt = n
    if (!SusDemo.isActive && me.jagajaga.suslik.core.SusEngine.sessionToken() == null) return
    MeetingData.get("/v1/voices/tasks", cache = false) { o, _ ->
      o ?: return@get
      val s = store()
      val got = s.adopt(o, now())
      if (got.isEmpty()) return@get
      android.util.Log.i("Suslik", "naming: adopted " + got.joinToString { "${it.id} ${it.status} ${it.asked.row()}" })
      got.filter { !it.running() }.forEach { finished(it) }
      changed()
      tick()
    }
  }

  fun retry(id: String): VoiceNaming.Entry? {
    val e = store().retry(id, now()) ?: return null
    send(e)
    changed()
    return e
  }

  fun dismiss(id: String) {
    if (store().dismiss(id)) changed()
  }

  /** A speaker naming taken back: that speaker is not that person (Meeting Sync relearns the voice). */
  fun canUndo(e: VoiceNaming.Entry): Boolean = e.done() && !e.undo() && e.asked.recording != null && e.asked.speaker >= 0 && e.resultPerson != null

  fun undo(e: VoiceNaming.Entry) {
    if (!canUndo(e)) return
    val a = e.asked
    start("not", VoiceNaming.Asked.speaker("not", a.recording, a.speaker, e.resultPerson, null),
      "/v1/recordings/${a.recording}/speakers/${a.speaker}/not", JSONObject().put("person", e.resultPerson),
      e.oldLabel, e.rowName())
  }

  /** What a bar's buttons do. */
  fun act(owner: ViewController<*>, id: String, action: SusNamingBar.Action) {
    val e = store().get(id) ?: return
    when (action) {
      SusNamingBar.Action.OPEN, SusNamingBar.Action.REVIEW -> SusVoiceProgress.follow(owner, id)
      SusNamingBar.Action.UNDO -> undo(e)
      SusNamingBar.Action.RETRY -> retry(id)
      SusNamingBar.Action.CLOSE -> dismiss(id)
    }
  }

  /** Demo captures: no namings, the demo's jobs forgotten. */
  fun demoReset() {
    store = VoiceNaming()
    sending.clear()
    me.jagajaga.suslik.meetings.MeetingsDemo.resetNamings()
    changed()
  }
}

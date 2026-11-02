/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import android.graphics.Canvas
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.meetings.MeetingData
import me.jagajaga.suslik.meetings.SusTranscript
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusApi
import me.vkryl.android.widget.FrameLayoutFix
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.SettingHolder
import org.thunderdog.challegram.ui.SettingsAdapter
import org.thunderdog.challegram.util.DrawModifier
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView
import org.thunderdog.challegram.widget.PopupLayout
import org.thunderdog.challegram.widget.ProgressComponent
import org.thunderdog.challegram.widget.ShadowView
import java.util.WeakHashMap

/**
 * What meeting-sync does after a voice change, live (Meeting Sync showed "Saving…" and then "Named Person A — relabelled
 * 12 recordings"; this shows each step): a Telegram X bottom sheet over the screen the change came from, with the steps
 * as list rows (Telegram X's progress circle on the running one, a check on finished ones, counts as they rise), the
 * similar voices found (each: same person / not them / open), then one summary row. Closing the sheet does not stop
 * anything: the change keeps being followed and a toast says how it ended. When it is over [Run.after] refreshes the
 * screen it came from. Errors offer "Try again". The state and its wording are in [VoiceTasks] (JVM-tested).
 */
object SusVoiceProgress {
  /** Every naming path ends here: [path] is meeting-sync's voice-change call (asked with ?async=true), [who] the name shown. */
  fun start(owner: ViewController<*>, who: String, kind: String, path: String, body: JSONObject, after: (VoiceTask) -> Unit) {
    val run = Run(owner, who, kind, path, body, after)
    // Over a sheet or a page that is closing: open once it is gone.
    UI.post({ if (!owner.isDestroyed) run.open() }, 220)
    run.send()
  }

  /** Demo captures (suslik://meeting/<id>?tab=progress…): the demo task frozen at [atMs] (null = live), or failing. */
  fun demo(owner: ViewController<*>, who: String, atMs: Long?, fail: Boolean) {
    val run = Run(owner, who, "name", "/v1/voices/v_demo/name", JSONObject().put("name", who), {})
    run.demoFrozenAt = atMs
    run.demoFail = fail
    run.open()
    run.send()
  }

  /**
   * The sheet of a naming the app follows ([SusNaming]): its steps, what it found and how it ended, as the bar or row it
   * was opened from; Retry starts it again there. It sends and polls nothing itself.
   */
  fun follow(owner: ViewController<*>, id: String) {
    val e = SusNaming.store().get(id) ?: return
    val who = e.rowName()?.let { if (it == "me") tr("you", "вы") else it } ?: ""
    val run = Run(owner, who, e.kind, e.path ?: "", JSONObject().put("name", e.asked.name ?: ""), {})
    run.follow = id
    run.syncFollow()
    run.open()
  }

  /**
   * After a pick: the sheet opens as it always did (over a sheet or a page that is closing: once it is gone), now
   * following the naming the app keeps ([SusNaming]), so the row, the bar and a restart see the same task.
   */
  fun afterPick(owner: ViewController<*>, e: me.jagajaga.suslik.core.VoiceNaming.Entry?) {
    if (e == null) return
    UI.post({
      if (owner.isDestroyed) return@post
      follow(owner, e.id) // the 202 may have come meanwhile: the same entry, now under the task's id
    }, 220)
  }

  private const val TYPE_MATCH = 0

  class Run internal constructor(
    val owner: ViewController<*>, val who: String, val kind: String, val path: String, val body: JSONObject,
    val after: (VoiceTask) -> Unit,
  ) {
    var task: VoiceTask = placeholder()
    private var popup: PopupLayout? = null
    private var adapter: SettingsAdapter? = null
    private var attempt = 0
    private var failures = 0
    private var reported = false
    private var expanded = false
    private var generation = 0
    /** The [SusNaming] entry shown (follow mode), or null when this run sends and polls on its own. */
    internal var follow: String? = null
    private val followListener: () -> Unit = { syncFollow() }
    private var listening = false

    internal fun syncFollow() {
      val e = SusNaming.store().get(follow ?: return) ?: return
      var t = e.taskJson?.let { runCatching { VoiceTasks.parse(JSONObject(it)) }.getOrNull() } ?: placeholder()
      if (e.failed() && t.status != VoiceTask.Status.FAILED) t = t.copy(status = VoiceTask.Status.FAILED, error = e.error,
        steps = t.steps.map { if (it.state == VoiceTask.State.RUNNING) it.copy(state = VoiceTask.State.FAILED) else it })
      if (e.lost()) t = VoiceTasks.lost(t)
      task = VoiceTasks.update(task.takeIf { it.id == t.id }, t)
      render()
      // As when this sheet followed the task itself: closed early, a toast says how it ended (and SusNaming says nothing).
      if (task.finished && !reported) {
        reported = true
        SusNaming.store().report(e.id)
        if (popup == null || popup!!.isWindowHidden) UI.showToast(VoiceTasks.summary(task, who),
          if (task.status == VoiceTask.Status.DONE) Toast.LENGTH_SHORT else Toast.LENGTH_LONG)
        if (popup == null) stopListening()
      }
    }

    internal fun startListening() {
      if (!listening) { listening = true; SusNaming.listen(followListener) }
    }

    private fun stopListening() {
      if (listening) { listening = false; SusNaming.unlisten(followListener) }
    }

    internal var demoFrozenAt: Long? = null
    internal var demoFail = false
    private var demoStart = 0L

    private fun placeholder() = VoiceTask("", kind, null, body.optString("name").ifBlank { null }, VoiceTask.Status.RUNNING,
      VoiceTasks.STEPS.mapIndexed { i, k -> VoiceTask.Step(k, if (i == 0) VoiceTask.State.RUNNING else VoiceTask.State.PENDING, 0, 0) },
      emptyList(), null, null, null, null, 0)

    // ------------------------------------------------------------ talking to meeting-sync

    fun send() {
      val gen = ++generation
      reported = false
      attempt = 0
      failures = 0
      task = placeholder()
      render()
      if (SusDemo.isActive) {
        // What the real path posts (the CI speaker-match check reads the name and the person it links to).
        android.util.Log.i("Suslik", "demo naming $path $body")
        demoStart = System.currentTimeMillis()
        task = VoiceTasks.parse(demoJson("vt-demo"))
        render()
        schedule(gen)
        return
      }
      MeetingData.post("$path?async=true", body) { o, err ->
        if (gen != generation) return@post
        when {
          o == null -> show(task.copy(status = VoiceTask.Status.FAILED, error = err ?: "?",
            steps = task.steps.map { if (it.state == VoiceTask.State.RUNNING) it.copy(state = VoiceTask.State.FAILED) else it }))
          o.has("steps") -> { show(VoiceTasks.parse(o)); schedule(gen) }
          // A server without tasks answers the change itself (it is already done): show that.
          else -> show(VoiceTasks.parse(JSONObject().put("id", "").put("kind", kind).put("name", body.opt("name")).put("status", "done")
            .put("steps", org.json.JSONArray().put(JSONObject().put("key", "saving").put("state", "done"))
              .put(JSONObject().put("key", "relabelling").put("state", "done").put("done", o.optInt("relabelled")).put("total", o.optInt("relabelled")))
              .put(JSONObject().put("key", "learning").put("state", "skipped")).put(JSONObject().put("key", "searching").put("state", "skipped")))
            .put("result", o)))
        }
      }
    }

    private fun demoJson(id: String): JSONObject {
      // Live demo at half speed (about 14 s), so each step can be seen and captured.
      val ms = demoFrozenAt ?: ((System.currentTimeMillis() - demoStart) / 2)
      return VoiceTasks.demo(id, kind, "v_demo", body.optString("name").ifBlank { null }, ms, if (demoFail) 3000 else 0)
    }

    private fun schedule(gen: Int) {
      if (task.finished) return
      UI.post({ poll(gen) }, VoiceTasks.pollDelayMs(attempt++))
    }

    private fun poll(gen: Int) {
      if (gen != generation || task.finished) return
      if (SusDemo.isActive) {
        show(VoiceTasks.parse(demoJson(task.id)))
        if (demoFrozenAt == null) schedule(gen) // a frozen capture stays as it is
        return
      }
      MeetingData.get("/v1/voices/tasks/" + SusApi.q(task.id)) { o, err ->
        if (gen != generation) return@get
        if (o != null) {
          failures = 0
          show(VoiceTasks.parse(o))
        } else if (err != null && err.contains("unknown task")) {
          show(VoiceTasks.lost(task))
        } else if (++failures >= 20) {
          show(VoiceTasks.lost(task))
        }
        schedule(gen)
      }
    }

    private fun show(next: VoiceTask) {
      task = VoiceTasks.update(task, next)
      render()
      if (task.finished && !reported) {
        reported = true
        if (task.status == VoiceTask.Status.DONE || task.status == VoiceTask.Status.LOST) {
          if (!owner.isDestroyed) after(task)
          VoiceTaskEvents.changed()
        }
        // Closed early: say how it ended.
        if (popup == null || popup!!.isWindowHidden) UI.showToast(VoiceTasks.summary(task, who),
          if (task.status == VoiceTask.Status.DONE) Toast.LENGTH_SHORT else Toast.LENGTH_LONG)
      }
    }

    /** Same person (merge the match into this voice) or not them (never suggested again), as a small task of its own. */
    private fun answer(m: VoiceTask.Match, same: Boolean) {
      val voice = task.resultVoice ?: task.voice ?: return
      task = VoiceTasks.answer(task, m.id, if (same) VoiceTask.Answer.SENDING_SAME else VoiceTask.Answer.SENDING_NOT)
      render()
      fun settle(ok: Boolean) {
        task = VoiceTasks.answer(task, m.id, if (!ok) VoiceTask.Answer.FAILED else if (same) VoiceTask.Answer.SAME else VoiceTask.Answer.NOT)
        render()
        if (ok) {
          if (!owner.isDestroyed) after(task)
          VoiceTaskEvents.changed()
        }
      }
      if (SusDemo.isActive) {
        UI.post({ settle(true) }, 700)
        return
      }
      val (p, b) = if (same) "/v1/voices/${SusApi.q(m.id)}/merge" to JSONObject().put("into", voice)
        else "/v1/voices/${SusApi.q(voice)}/not" to JSONObject().put("person", m.id)
      MeetingData.post(p, b) { o, err ->
        if (o == null) UI.showToast(err ?: "?", Toast.LENGTH_SHORT)
        settle(o != null)
      }
    }

    private fun matchOptions(m: VoiceTask.Match) {
      if (m.answer == VoiceTask.Answer.SENDING_SAME || m.answer == VoiceTask.Answer.SENDING_NOT) return
      val a = owner.context() as? org.thunderdog.challegram.MainActivity ?: return
      val ids = ArrayList<Int>()
      val titles = ArrayList<String>()
      val colors = ArrayList<Int>()
      val icons = ArrayList<Int>()
      fun add(id: Int, title: String, icon: Int, color: Int = ViewController.OptionColor.NORMAL) { ids.add(id); titles.add(title); icons.add(icon); colors.add(color) }
      if (!m.merged && m.answer != VoiceTask.Answer.SAME && m.answer != VoiceTask.Answer.NOT) {
        add(R.id.btn_suslikProgressSame, tr("Same person as %s", "Тот же человек, что %s").format(task.resultName ?: who), R.drawable.baseline_check_24)
        add(R.id.btn_suslikProgressNot, tr("Not %s", "Это не %s").format(task.resultName ?: who), R.drawable.baseline_remove_circle_24, ViewController.OptionColor.RED)
      }
      if (!m.merged) add(R.id.btn_suslikProgressOpen, tr("Open %s", "Открыть: %s").format(m.label), R.drawable.baseline_person_24)
      m.recordings.firstOrNull()?.let { add(R.id.btn_suslikProgressMeeting, tr("Open “%s”", "Открыть «%s»").format(it.title ?: tr("the meeting", "встречу")), R.drawable.baseline_graphic_eq_24) }
      if (ids.isEmpty()) return
      owner.showOptions(m.label, ids.toIntArray(), titles.toTypedArray(), colors.toIntArray(), icons.toIntArray()) { _, id ->
        when (id) {
          R.id.btn_suslikProgressSame -> answer(m, true)
          R.id.btn_suslikProgressNot -> answer(m, false)
          R.id.btn_suslikProgressOpen -> { popup?.hideWindow(true); SusPeople.openPerson(a, m.id) }
          R.id.btn_suslikProgressMeeting -> m.recordings.firstOrNull()?.let {
            popup?.hideWindow(true)
            me.jagajaga.suslik.ui.SusLinks.route(a, me.jagajaga.suslik.core.SusLink.meeting(it.id))
          }
        }
        true
      }
    }

    // ------------------------------------------------------------ the sheet

    private fun items(): List<ListItem> = buildList {
      val t = task
      add(ListItem(ListItem.TYPE_HEADER_PADDED, R.id.btn_suslikProgressTitle, 0, VoiceTasks.title(t, who), false).setTextColorId(ColorId.text))
      val note = when (t.status) {
        VoiceTask.Status.RUNNING -> tr("You can close this: it keeps going and tells you when it's done.", "Можно закрыть: работа продолжится, а по готовности придёт уведомление.")
        VoiceTask.Status.DONE -> tr("Transcripts, People and this person's page now show it.", "Расшифровки, «Люди» и страница человека уже обновлены.")
        VoiceTask.Status.FAILED -> t.error ?: "?"
        VoiceTask.Status.LOST -> VoiceTasks.summary(t, who)
      }
      add(ListItem(ListItem.TYPE_HEADER_MULTILINE, R.id.btn_suslikProgressNote, 0, note, false).setTextColorId(ColorId.textLight))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      if (t.status == VoiceTask.Status.DONE && !expanded) {
        // Over: one summary row (tap shows the steps again).
        val learned = t.step("learning")?.takeIf { it.state == VoiceTask.State.DONE && it.total > 0 }?.let { tr("learned from %s", "изучен по %s").format(VoiceTasks.samples(it.total)) }
        val compared = t.step("searching")?.takeIf { it.state == VoiceTask.State.DONE && it.total > 0 }?.let { tr("%d voices compared", "сравнено голосов: %d").format(it.total) }
        val detail = listOfNotNull(learned, compared).joinToString(" · ").replaceFirstChar { it.uppercase() }.ifBlank { null }
        add(ListItem(rowType(detail), R.id.btn_suslikProgressSummary, R.drawable.baseline_check_circle_24, VoiceTasks.summaryRow(t), false)
          .setData(VoiceTasks.Line("summary", VoiceTask.State.DONE, VoiceTasks.summaryRow(t),
            detail, null)))
      } else {
        VoiceTasks.lines(t, t.resultName ?: who).forEachIndexed { i, line ->
          if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
          add(ListItem(rowType(line.detail), R.id.btn_suslikProgressStep, R.drawable.baseline_check_circle_24, line.text, false).setData(line))
        }
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      if (t.matches.isNotEmpty()) {
        add(ListItem(ListItem.TYPE_SHADOW_TOP))
        add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Similar voices in other recordings", "Похожие голоса в других записях"), false).setTextColorId(ColorId.textNeutral))
        t.matches.take(4).forEachIndexed { i, m ->
          if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
          add(ListItem(ListItem.TYPE_CUSTOM - TYPE_MATCH, R.id.btn_suslikProgressMatch).setData(m))
        }
        add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      }
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      when (t.status) {
        VoiceTask.Status.FAILED, VoiceTask.Status.LOST -> {
          if (follow == null || SusNaming.store().get(follow!!)?.path != null) add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikProgressRetry, R.drawable.baseline_refresh_24, tr("Try again", "Попробовать снова"), false).setTextColorId(ColorId.textNeutral))
          add(ListItem(ListItem.TYPE_SEPARATOR))
          add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikProgressClose, R.drawable.baseline_close_24, tr("Close", "Закрыть"), false))
        }
        VoiceTask.Status.DONE -> add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikProgressClose, R.drawable.baseline_check_24, tr("Done", "Готово"), false).setTextColorId(ColorId.textNeutral))
        VoiceTask.Status.RUNNING -> add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikProgressClose, R.drawable.baseline_close_24, tr("Hide — keep working", "Скрыть — продолжить в фоне"), false))
      }
    }

    /** One line centred in the row (Telegram X's plain setting row), or two with the counts under it. */
    private fun rowType(detail: String?) = if (detail == null) ListItem.TYPE_SETTING else ListItem.TYPE_VALUED_SETTING_COMPACT

    private fun render() {
      adapter?.setItems(items(), false)
    }

    private val spinners = WeakHashMap<SettingView, ProgressComponent>()

    /** Telegram X's progress circle where the row's icon sits (the icon itself is hidden while the step runs). */
    private fun spinner(view: SettingView, on: Boolean) {
      val existing = spinners[view]
      if (!on) {
        if (existing != null) {
          view.clearDrawModifiers()
          existing.detachFromView(view)
          spinners.remove(view)
        }
        return
      }
      if (existing != null) return
      val p = ProgressComponent(UI.getContext(view.context), Screen.dp(9f))
      p.setUseLargerPaint()
      p.attachToView(view)
      spinners[view] = p
      view.setDrawModifier(object : DrawModifier {
        override fun afterDraw(v: View, c: Canvas) {
          val size = Screen.dp(24f)
          val left = if (org.thunderdog.challegram.core.Lang.rtl()) v.width - Screen.dp(18f) - size else Screen.dp(18f)
          val top = v.height / 2 - size / 2
          p.setBounds(left, top, left + size, top + size)
          p.draw(c)
        }
      })
    }

    fun open() {
      if (popup != null) return
      val ctx = owner.context()
      val tdlib = owner.tdlib()
      val pop = PopupLayout(ctx)
      pop.init(true)
      pop.setNeedRootInsets()
      if (follow != null) startListening()
      pop.setDismissListener {
        // Closed: still followed until it ends, for the toast.
        if (follow != null && task.finished) stopListening()
        popup = null
        adapter = null
        spinners.forEach { (v, p) -> p.detachFromView(v) }
        spinners.clear()
      }
      val click = View.OnClickListener { v ->
        when (v.id) {
          R.id.btn_suslikProgressClose -> pop.hideWindow(true)
          R.id.btn_suslikProgressRetry -> follow?.let { id -> SusNaming.retry(id)?.let { reported = false; follow = it.id; syncFollow() } } ?: send()
          R.id.btn_suslikProgressSummary -> { expanded = true; render() }
          R.id.btn_suslikProgressMatch -> ((v.tag as? ListItem)?.data as? VoiceTask.Match)?.let { m ->
            if (m.answer == VoiceTask.Answer.FAILED) answer(m, true) else matchOptions(m)
          }
        }
      }
      val a = object : SettingsAdapter(owner, click, owner) {
        override fun setHeaderText(item: ListItem, view: android.widget.TextView, isUpdate: Boolean) {
          super.setHeaderText(item, view, isUpdate)
          // On the sheet's filling, like the naming sheet: a 20 sp title, its note, blue section headers.
          if (view.background == null && !me.jagajaga.suslik.ui.glass.GlassSheet.on()) ViewSupport.setThemedBackground(view, ColorId.filling, owner)
          owner.addOrUpdateThemeTextColorListener(view, item.getTextColorId(ColorId.textNeutral))
          view.setTextColor(org.thunderdog.challegram.theme.Theme.getColor(item.getTextColorId(ColorId.textNeutral)))
          when (item.id) {
            R.id.btn_suslikProgressTitle -> {
              view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 20f)
              view.setPadding(Screen.dp(20f), Screen.dp(14f), Screen.dp(20f), 0)
              view.layoutParams?.height = Screen.dp(52f)
            }
            R.id.btn_suslikProgressNote -> {
              view.typeface = org.thunderdog.challegram.tool.Fonts.getRobotoRegular()
              view.setPadding(Screen.dp(20f), 0, Screen.dp(20f), Screen.dp(8f))
            }
            else -> view.setPadding(Screen.dp(16f), Screen.dp(8f), Screen.dp(16f), 0)
          }
        }

        override fun setValuedSetting(item: ListItem, view: SettingView, isUpdate: Boolean) {
          val line = item.data as? VoiceTasks.Line ?: return
          view.contentDescription = line.text
          if (line.detail != null) view.setData(line.detail)
          when (line.state) {
            VoiceTask.State.DONE -> { view.setIcon(R.drawable.baseline_check_circle_24); view.setIconColorId(ColorId.iconActive); view.setIconAlpha(1f) }
            VoiceTask.State.FAILED -> { view.setIcon(R.drawable.baseline_error_24); view.setIconColorId(ColorId.iconNegative); view.setIconAlpha(1f) }
            VoiceTask.State.RUNNING -> { view.setIcon(R.drawable.baseline_schedule_24); view.setIconColorId(ColorId.icon); view.setIconAlpha(0f) }
            else -> { view.setIcon(R.drawable.baseline_schedule_24); view.setIconColorId(ColorId.icon); view.setIconAlpha(0.45f) }
          }
          view.setTextColorId(if (line.state == VoiceTask.State.PENDING) ColorId.textLight else ColorId.NONE)
          spinner(view, line.state == VoiceTask.State.RUNNING)
        }

        override fun initCustom(parent: ViewGroup, customViewType: Int): SettingHolder = SettingHolder(BetterChatView(ctx, tdlib).apply {
          layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(72f))
          Views.setClickable(this)
          RippleSupport.setSimpleWhiteBackground(this, owner)
          setOnClickListener(click)
          attach()
        })

        override fun modifyCustom(holder: SettingHolder, position: Int, item: ListItem, customViewType: Int, view: View, isUpdate: Boolean) {
          val row = view as? BetterChatView ?: return
          val m = item.data as? VoiceTask.Match ?: return
          row.tag = item
          row.id = R.id.btn_suslikProgressMatch
          row.setTime(null)
          row.setTitle(m.label)
          row.contentDescription = m.label
          row.setSubtitle(VoiceTasks.matchLine(m))
          row.setAvatar(null, if (m.named || m.owner) AvatarPlaceholder.Metadata(PeopleText.accent(tdlib, m.id, null), Letters(People.initials(m.label)))
            else AvatarPlaceholder.Metadata(SusTranscript.unnamedColor(), Letters("?")))
        }
      }
      adapter = a
      a.setItems(items(), false)

      val list = CustomRecyclerView(ctx)
      list.layoutManager = LinearLayoutManager(ctx, RecyclerView.VERTICAL, false)
      list.itemAnimator = null
      list.overScrollMode = View.OVER_SCROLL_NEVER
      list.adapter = a
      list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
        override fun onChildViewAttachedToWindow(view: View) {
          (view as? SettingView)?.let { if (it.contentDescription == null) it.contentDescription = it.name }
        }
        override fun onChildViewDetachedFromWindow(view: View) {}
      })
      ViewSupport.setThemedBackground(list, ColorId.background, owner)

      val shadow = ShadowView(ctx).apply { setSimpleTopShadow(true) }
      owner.addThemeInvalidateListener(shadow)
      val root = FrameLayoutFix(ctx)
      root.addView(shadow, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(7f), Gravity.TOP))
      root.addView(list, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP, 0, Screen.dp(7f), 0, Screen.dp(24f)))
      val filler = View(ctx).also { ViewSupport.setThemedBackground(it, ColorId.filling, owner) }
      root.addView(filler,
        FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(24f), Gravity.BOTTOM))
      root.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
      me.jagajaga.suslik.ui.glass.GlassSheet.apply(root, list, shadow, filler) // liquid: a floating glass card
      popup = pop
      pop.showSimplePopupView(root, minOf(Screen.dp(560f), Screen.currentHeight() * 17 / 20))
    }
  }
}

/** Screens that show voices (People, a person's page) refresh when a voice change finishes anywhere. */
object VoiceTaskEvents {
  private val listeners = ArrayList<() -> Unit>()
  fun add(l: () -> Unit) { listeners.add(l) }
  fun remove(l: () -> Unit) { listeners.remove(l) }
  /** A voice task finished: what the phone saved is old news ([me.jagajaga.suslik.cache.SusCache]), then the screens reload. */
  fun changed() {
    me.jagajaga.suslik.cache.SusCache.invalidate()
    listeners.toList().forEach { it() }
  }
}

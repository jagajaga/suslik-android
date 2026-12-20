/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import me.jagajaga.suslik.core.AgentActions
import me.jagajaga.suslik.core.CardMedia
import me.jagajaga.suslik.core.PlainReason
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.graphs.askInNewChat
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addNote
import me.jagajaga.suslik.settings.rowTime
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.ui.ListItem

// feature: agents
class SusAgentsController(context: Context, tdlib: Tdlib, private val key: String? = null,
                          private val titleText: String = "Agents", private val itemId: String? = null) :
  SusList(context, tdlib), SusSection {
  override val sectionId get() = R.id.btn_suslikAgents
  override fun getId() = R.id.controller_suslikAgents
  override fun getName(): CharSequence = titleText

  private val path = "/api/v1/agents" + (key?.let { "/" + Uri.encode(it) } ?: "")
  private var answer: JSONObject? = null
  private var problem: String? = null
  private var tab = "Results"
  private var generation = 0
  private val compared = linkedSetOf<String>()
  private var writing = false
  private val handler = Handler(Looper.getMainLooper())
  private var scheduled = false
  private val poll = Runnable { scheduled = false; if (isFocused && tab == "Stream") load() }

  private var subscription: SusFunctions.WatchAgent? = null
  private var fetching = false
  private var dirty = false

  private fun watchStream() {
    stopStream()
    if (tab != "Stream" || key == null) return
    lateinit var watch: SusFunctions.WatchAgent
    watch = SusFunctions.WatchAgent(key, {
      handler.post {
        if (subscription === watch) {
          if (fetching || writing) dirty = true
          else if (!scheduled) {
            scheduled = true
            handler.postDelayed(poll, 250)
          }
        }
      }
    }, {
      handler.post {
        if (subscription === watch) {
          subscription = null
          handler.removeCallbacks(poll)
          handler.postDelayed(poll, 5000)
        }
      }
    })
    subscription = watch
    tdlib.client().send(watch) {}
  }

  private fun stopStream() {
    subscription?.stop()
    subscription = null
    dirty = false
    handler.removeCallbacks(poll)
    scheduled = false
  }

  override fun onFocus() {
    super.onFocus()
    watchStream()
    if (!writing) load()
  }

  override fun onBlur() {
    stopStream()
    super.onBlur()
  }

  private fun load(command: String = "", body: JSONObject = JSONObject(), openDraft: Boolean = false) {
    if (writing) return
    handler.removeCallbacks(poll)
    scheduled = false
    writing = command.isNotEmpty()
    fetching = !writing
    val ticket = ++generation
    val request = if (writing) SusFunctions.Api("POST", "$path/$command", body.toString())
                  else SusFunctions.Api("GET", path, null)
    tdlib.client().send(request) { result ->
      handler.post {
        if (isDestroyed || ticket != generation) return@post
        writing = false
        fetching = false
        val fresh = (result as? TdApi.Text)?.let { runCatching { JSONObject(it.text) }.getOrNull() }
        val hadProblem = problem != null
        problem = when {
          result is TdApi.Error -> PlainReason.of(result, null)
          fresh == null -> "Could not read the agent response."
          else -> null
        }
        val changed = fresh?.toString() != answer?.toString()
        if (fresh != null) answer = fresh
        if (hadProblem || changed || problem != null || command.isNotEmpty()) rebuild()
        if (fresh != null && isFocused && openDraft) {
          fresh.optJSONObject("agent")?.optLong("chatId")?.takeIf { it > 0 }?.let {
            tdlib.ui().openChat(this@SusAgentsController, it, org.thunderdog.challegram.telegram.TdlibUi.ChatOpenParameters().keepStack())
          }
        }
        if (isFocused && tab == "Stream") {
          if (dirty || subscription == null) handler.postDelayed(poll, if (dirty) 250L else 5000L)
          dirty = false
        }
      }
    }
  }

  override fun bind(item: ListItem, view: org.thunderdog.challegram.component.base.SettingView, isUpdate: Boolean) {
    if (item.data is Tap) view.contentDescription = item.string
  }

  private class Tap(val fire: () -> Unit)
  override fun onClick(v: View) {
    ((v.tag as? ListItem)?.data as? Tap)?.fire?.invoke()
  }

  private fun row(label: String, fire: () -> Unit) =
    ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikAgentRow, 0, label, false).setData(Tap(fire))

  private fun JSONObject.objects(name: String): List<JSONObject> {
    val array = optJSONArray(name) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
  }

  private fun JSONObject.str(name: String) = if (isNull(name)) "" else optString(name)
  private fun JSONObject.time(name: String) = rowTime(context(), optLong(name) * 1000)
  private fun JSONObject.heading() = (str("emoji") + " " + str("title")).trim()
  private fun JSONObject.summary(): String {
    val minutes = optJSONObject("schedule")?.optInt("everyMinutes")?.takeIf { it > 0 }
    val frequency = when {
      minutes == null -> null
      minutes == 10080 -> "Weekly"
      minutes == 1440 -> "Daily"
      minutes == 60 -> "Hourly"
      minutes % 1440 == 0 -> "Every " + (minutes / 1440) + " days"
      minutes % 60 == 0 -> "Every " + (minutes / 60) + " hours"
      else -> "Every $minutes min"
    }
    val budget = optJSONObject("budget")
    return listOfNotNull(str("state").replaceFirstChar { it.uppercase() }, frequency,
      optJSONObject("counts")?.let { it.str("new") + " new" },
      budget?.let { it.str("spentTotal") + " " + it.str("currency") }).joinToString(" · ")
  }

  override fun items(): List<ListItem> = buildList {
    problem?.let {
      addNote(it)
      addCard(listOf(row("Refresh") { load() }))
    }
    if (key == null) addCard(listOf(row("New agent") { askInNewChat("Create a personal agent to ") }))
    val data = answer ?: run {
      if (problem == null) addNote("Loading…")
      return@buildList
    }
    if (key == null) {
      val agents = data.objects("agents")
      addHeader("Agents (" + agents.size + ")")
      if (agents.isEmpty()) addNote("Describe what to watch and how often to check. Review the draft before starting.")
      for (a in agents) {
        addCard(listOf(row(a.heading()) { navigateTo(SusAgentsController(context(), tdlib, a.str("id"), a.heading())) }))
        addNote(a.summary() + "\n" + a.str("goal"))
      }
      return@buildList
    }
    val a = data.optJSONObject("agent") ?: return@buildList
    val results = data.objects("items")
    if (itemId != null) {
      val item = results.find { it.str("id") == itemId }
      if (item == null) addNote("This result is no longer available.") else detail(a, item)
      return@buildList
    }
    addNote(a.summary() + if (a.isNull("nextRunAt")) "" else "\nNext check " + a.time("nextRunAt"))
    addCard(buildList {
      when (a.str("state")) {
        "draft" -> add(row("Start") { load("start") })
        "running" -> {
          add(row("Pause") { load("pause") })
          add(row("Run now") { load("run") })
        }
        "paused" -> add(row("Resume") { load("resume") })
      }
      if (a.str("state") in listOf("draft", "paused")) add(row("Edit goal") {
        openInputAlert("Edit goal", "Goal", R.string.Save, R.string.Cancel, a.str("goal"), { _, goal ->
          if (goal.isNotBlank()) load("edit", JSONObject().put("goal", goal.trim()))
          goal.isNotBlank()
        }, true)
      })
      val chatId = AgentActions.askChatId(a)
      if (chatId > 0) add(row("Ask this agent") {
        tdlib.ui().openChat(this@SusAgentsController, chatId, org.thunderdog.challegram.telegram.TdlibUi.ChatOpenParameters().keepStack())
      })
      add(row("$tab  ▾") {
        val tabs = listOf("Results", "Stream", "Info")
        choose(tabs) {
          tab = tabs[it]
          watchStream()
          rebuild()
          if (tab == "Stream") load()
        }
      })
    })
    when (tab) {
      "Stream" -> {
        if (data.objects("runs").isEmpty()) addNote("No runs yet.")
        for (run in data.objects("runs").sortedByDescending { it.optLong("startedAt") }) {
          addHeader(run.time("startedAt") + " · " + run.str("status"))
          addNote(run.str("summary"))
          for (step in run.objects("steps")) {
            addNote(step.time("ts") + "   " + step.str("text"))
            link("Open source", step.str("link"))
            link("View screenshot", step.str("screenshot"))
          }
        }
      }
      "Info" -> {
        addHeader("Goal")
        addNote(a.str("goal"))
        a.optJSONObject("budget")?.let {
          addHeader("Budget · " + it.str("currency"))
          addNote("Today " + it.str("spentToday") + " / " + it.str("perDay") +
            "\nTotal " + it.str("spentTotal") + " / " + it.str("total"))
        }
        for (rule in data.objects("rules").filter { it.optBoolean("active") }) {
          addNote(rule.str("text"))
          addCard(listOf(row("Undo rule") { load("undo", JSONObject().put("rule", rule.str("id"))) }))
        }
        if (a.str("state") in listOf("running", "paused")) addCard(listOf(row("Stop agent") {
          confirm("Stop this agent permanently?", "Stop", R.drawable.baseline_cancel_24) { load("stop") }
        }))
      }
      else -> {
        if (results.isEmpty()) addNote("No results yet.")
        for (item in results) {
          val layouts = a.objects("layouts")
          val layout = layouts.find { it.str("id") == item.str("layout") } ?: layouts.firstOrNull()
          val fields = item.optJSONObject("fields") ?: continue
          val title = fields.optJSONObject(layout?.str("titleField").orEmpty())?.display().orEmpty().ifBlank { item.str("key") }
          addCard(listOf(row(title) { navigateTo(SusAgentsController(context(), tdlib, key, title, item.str("id"))) }))
          val status = a.objects("pipeline").find { it.str("id") == item.str("status") }?.str("label") ?: item.str("status")
          val values = listOf("primaryField", "subtitleField").mapNotNull { fields.optJSONObject(layout?.str(it).orEmpty())?.display() }
          addNote((values + status).joinToString(" · "))
          if (layout?.str("type") == "tracker") {
            for (series in layout.objects("series")) {
              val field = series.str("field")
              val past = item.objects("history").mapNotNull { it.optJSONObject("changes")?.optJSONObject(field)?.str("from") }
              val current = fields.optJSONObject(field)?.display() ?: continue
              addNote(series.str("label") + "   " + (past + current).joinToString(" → "))
            }
            layout.optJSONObject("threshold")?.let { addNote(it.str("label") + " · " + it.str("direction") + " " + it.str("value")) }
          }
        }
      }
    }
  }

  private fun JSONObject.display() = when (str("type")) {
    "money" -> (str("amount") + " " + str("currency") + str("period").let { if (it.isEmpty()) "" else "/$it" })
    "link" -> str("label").ifBlank { str("url") }
    "geo" -> str("label").ifBlank { str("lat") + ", " + str("lon") }
    else -> (str("value") + " " + str("unit")).trim()
  }

  private fun open(url: String) {
    val uri = Uri.parse(url)
    if (uri.scheme == "https" && !uri.host.isNullOrBlank()) openSystem(Intent(Intent.ACTION_VIEW, uri))
  }

  private fun MutableList<ListItem>.link(label: String, url: String) {
    if (url.startsWith("https://")) addCard(listOf(row(label) { open(url) }))
  }

  override fun createRow(): View = android.widget.LinearLayout(context()).apply {
    gravity = android.view.Gravity.CENTER
    layoutParams = androidx.recyclerview.widget.RecyclerView.LayoutParams(-1, -2)
  }

  override fun bindRow(item: ListItem, view: View) {
    val gallery = item.data as? SusGallery ?: return
    val strip = view as android.widget.LinearLayout
    strip.removeAllViews()
    val size = org.thunderdog.challegram.tool.Screen.dp(76f)
    val canvasWidth = size * gallery.count
    val bitmap = android.graphics.Bitmap.createBitmap(canvasWidth, gallery.height, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    fun render() {
      gallery.draw(canvas, canvasWidth, 0, context().cacheDir) {
        if (!isDestroyed && (strip.tag as? ListItem)?.data === gallery) render()
      }
      for (i in 0 until strip.childCount) strip.getChildAt(i).invalidate()
    }
    strip.tag = item
    repeat(gallery.count) { i ->
      strip.addView(android.widget.ImageView(context()).apply {
        scaleType = android.widget.ImageView.ScaleType.MATRIX
        setImageBitmap(bitmap)
        imageMatrix = android.graphics.Matrix().apply { setTranslate((-i * size).toFloat(), 0f) }
        contentDescription = "Open media " + (i + 1)
        setOnClickListener { gallery.open(this@SusAgentsController, i) }
      }, size, gallery.height)
    }
    render()
  }

  private fun MutableList<ListItem>.detail(a: JSONObject, item: JSONObject) {
    val fields = item.optJSONObject("fields") ?: return
    if (compared.isNotEmpty()) comparison(a, item)
    val media = CardMedia.parse(item.optJSONArray("media"), false).toMutableList()
    for (field in a.objects("fields")) {
      val value = fields.optJSONObject(field.str("key")) ?: continue
      if (value.str("type") == "image") media.addAll(CardMedia.parse(value.optJSONArray("urls"), true))
    }
    if (media.isNotEmpty()) add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikAgentRow)
      .setData(SusGallery(media.distinctBy { it.url }.take(20))))
    for (field in a.objects("fields")) {
      val value = fields.optJSONObject(field.str("key")) ?: continue
      val label = field.str("label")
      when (value.str("type")) {
        "link" -> link(label, value.str("url"))
        "image" -> Unit
        else -> addNote(label + "   " + value.display())
      }
    }
    if (item.optBoolean("unread")) addCard(listOf(row("Mark as read") {
      load("read", JSONObject().put("item", itemId))
    }))
    actionBar(a, item, fields)
    addHeader("History")
    for (event in item.objects("history")) addNote(event.time("ts") + "   " + event.str("text"))
  }

  private fun alternatives() = answer?.objects("items").orEmpty().filter { it.str("id") != itemId }

  private fun MutableList<ListItem>.comparison(a: JSONObject, item: JSONObject) {
    val selected = listOf(item) + alternatives().filter { it.str("id") in compared }
    addHeader("Compare results")
    selected.forEachIndexed { index, result -> addNote("${index + 1}   " + result.str("key")) }
    for (field in a.objects("fields")) {
      val values = selected.map {
        it.optJSONObject("fields")?.optJSONObject(field.str("key"))?.display().orEmpty()
      }
      if (values.all { it.isBlank() }) continue
      addNote(field.str("label") + "\n" + values.mapIndexed { i, value ->
        "${i + 1}   " + value.ifBlank { "—" }
      }.joinToString("\n"))
    }
    addCard(listOf(row("Clear comparison") { compared.clear(); rebuild() }))
  }

  private fun MutableList<ListItem>.actionBar(a: JSONObject, item: JSONObject, fields: JSONObject) {
    val buttons = AgentActions.forItem(a, item).mapNotNull { action ->
      val label = action.str("label")
      val payload = action.optJSONObject("payload") ?: JSONObject()
      val body = JSONObject().put("item", itemId).put("action", action.str("id"))
      when (action.str("kind")) {
        "look" -> when {
          payload.optBoolean("compare") -> row(label) {
            val others = alternatives()
            if (others.isEmpty()) {
              org.thunderdog.challegram.tool.UI.showToast("No other results yet", android.widget.Toast.LENGTH_SHORT)
            } else pickOne("Add or remove a result", others.map { (if (it.str("id") in compared) "✓ " else "") + it.str("key") }, -1) { index ->
              val id = others[index].str("id")
              if (!compared.add(id)) compared.remove(id)
              if (AgentActions.changesStatus(payload)) load("action", body)
              rebuild()
              getRecyclerView().scrollToPosition(0)
            }
          }
          payload.has("open") -> fields.optJSONObject(payload.str("open"))?.str("url")?.takeIf { it.startsWith("https://") }?.let { url ->
            row(label) {
              if (AgentActions.changesStatus(payload)) load("action", body)
              open(url)
            }
          } ?: if (AgentActions.changesStatus(payload)) row(label) { load("action", body) } else null
          else -> row(label) { load("action", body) }
        }
        "teach" -> row(label) {
          if (!payload.optBoolean("ask")) load("action", body)
          else openInputAlert(label, "Feedback", R.string.Save, R.string.Cancel, "", { _, text ->
            load("action", body.put("text", text.trim()))
            true
          }, true)
        }
        "act" -> row("Prepare · $label") {
          confirm("Prepare for your approval in chat?", "Prepare", R.drawable.baseline_edit_24) { load("action", body, openDraft = true) }
        }
        else -> null
      }
    }
    if (buttons.isNotEmpty()) addCard(buttons)
  }
}

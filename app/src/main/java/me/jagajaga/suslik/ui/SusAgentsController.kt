/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.drawable.InsetDrawable
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.GlassDrawable
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import me.jagajaga.suslik.core.AgentActions
import android.widget.LinearLayout
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.ThemeDelegate
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.support.ViewSupport
import me.jagajaga.suslik.core.PlainReason
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.graphs.askInNewChat
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addNote
import me.jagajaga.suslik.settings.rowTime
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.ui.ListItem

// feature: agents
class SusAgentsController(context: Context, tdlib: Tdlib, private val key: String? = null,
                          private val itemId: String? = null, private val section: String = "",
                          private var historical: Boolean = false) :
  SusList(context, tdlib), SusSection, Menu {
  override val sectionId get() = R.id.btn_suslikAgents
  override fun getId() = R.id.controller_suslikAgents
  override fun getName(): CharSequence = when {
    section.isNotEmpty() -> section
    itemId != null -> "Result"
    historical -> "Previous version"
    key != null -> "Agent"
    else -> "Agents"
  }

  override fun getMenuId(): Int = if (key == null && section.isEmpty()) R.id.menu_suslikAgents else 0
  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id != R.id.menu_suslikAgents) return
    header.addButton(menu, R.id.menu_btn_suslikNewAgent, R.drawable.baseline_add_24, getHeaderIconColorId(), this, Screen.dp(48f)).contentDescription = "New agent"
    header.addButton(menu, R.id.menu_btn_suslikAgentArchive, R.drawable.baseline_more_vert_24, getHeaderIconColorId(), this, Screen.dp(48f)).contentDescription = "Drafts and archive"
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    when (id) {
      R.id.menu_btn_suslikNewAgent -> askInNewChat("Create a personal agent to ")
      R.id.menu_btn_suslikAgentArchive -> {
        val pages = listOf("Drafts", "Archive")
        choose(pages) { navigateTo(SusAgentsController(context(), tdlib, section = pages[it])) }
      }
    }
  }

  private val path = "/api/v1/agents" + (key?.let { "/" + Uri.encode(it) } ?: "")
  private var answer: JSONObject? = null
  private var problem: String? = null
  private var tab = "Results"
  private var generation = 0
  private var goalExpanded = false
  private val expanded = mutableSetOf<String>()
  private var showRejected = false
  private val compared = linkedSetOf<String>()
  private var writing = false
  private var deleted = false
  private val taskEditor = AgentTaskEditor(this)
  private val handler = Handler(Looper.getMainLooper())
  private var scheduled = false
  private val poll = Runnable { scheduled = false; if (isFocused && tab == "Activity") load() }

  private var subscription: SusFunctions.WatchAgent? = null
  private var fetching = false
  private var dirty = false

  private fun watchStream() {
    stopStream()
    if (tab != "Activity" || key == null) return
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
    if (deleted) {
      navigateBack()
      return
    }
    watchStream()
    if (!writing) load()
  }

  override fun onBlur() {
    stopStream()
    super.onBlur()
  }

  override fun destroy() {
    taskEditor.dismiss()
    super.destroy()
  }

  private fun load(command: String = "", body: JSONObject = JSONObject(), openDraft: Boolean = false, retryOf: String = "") {
    if (deleted || writing || (historical && command.isNotEmpty())) return
    handler.removeCallbacks(poll)
    scheduled = false
    writing = command.isNotEmpty() || retryOf.isNotEmpty()
    fetching = !writing
    val ticket = ++generation
    val request = if (command.isNotEmpty()) SusFunctions.Api("POST", "$path/$command", body.toString())
                  else SusFunctions.Api("GET", if (key != null) "$path?includeRevisions=1" else path, null)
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
        // The agent can be superseded on another device while this page is open.
        val currentId = fresh?.optString("currentId")
        if (key != null && !currentId.isNullOrBlank() && currentId != key) {
          historical = true
          taskEditor.complete("This version is now read-only. Copy your draft before opening the current agent.")
        }
        if (command == "edit" && result is TdApi.Error && result.code == 409) {
          load(retryOf = "edit")
          return@post
        }
        if (retryOf == "edit" && !historical) {
          val current = fresh?.optJSONObject("agent")
          if (current == null || current.optString("id") != key) {
            problem = problem ?: "Could not reload the current task. Save to retry."
            taskEditor.complete(problem)
          } else {
            taskEditor.reloaded(current.optString("goal"))
          }
        }
        if (command == "delete" && result is TdApi.Error && result.code == 404) {
          // Older servers can serve the agent but have no delete route.
          load(retryOf = "delete")
          return@post
        }
        if (command == "delete" || retryOf == "delete") {
          if ((command == "delete" && fresh?.opt("ok") == true) ||
              (retryOf == "delete" && result is TdApi.Error && result.code == 404)) {
            deleted = true
            stopStream()
            if (isFocused) navigateBack()
            return@post
          }
          problem = problem ?: "The server did not confirm deletion."
        }
        if (command == "edit") {
          val updated = fresh?.optJSONObject("agent")
          if (updated == null || updated.optString("id") != key || updated.optString("goal") != body.optString("goal")) {
            problem = if (result is TdApi.Error && result.code == 404)
              "This agent is no longer available. Copy your draft before closing."
            else problem ?: "The server did not confirm the updated task."
          }
          taskEditor.complete(problem)
        }
        val changed = fresh?.toString() != answer?.toString()
        if (fresh != null && problem == null) answer = fresh
        if (hadProblem || changed || problem != null || command.isNotEmpty()) rebuild()
        if (fresh != null && isFocused && openDraft) {
          fresh.optJSONObject("agent")?.optLong("chatId")?.takeIf { it > 0 }?.let {
            tdlib.ui().openChat(this@SusAgentsController, it, org.thunderdog.challegram.telegram.TdlibUi.ChatOpenParameters().keepStack())
          }
        }
        if (isFocused && tab == "Activity") {
          if (dirty || subscription == null) handler.postDelayed(poll, if (dirty) 250L else 5000L)
          dirty = false
        }
      }
    }
  }

  override fun onClick(v: View) = Unit

  override fun onThemeChanged(fromTheme: ThemeDelegate, toTheme: ThemeDelegate) {
    super.onThemeChanged(fromTheme, toTheme)
    if (ready) adapter.notifyDataSetChanged()
  }

  private class Content(val inset: Int, val render: AgentRows.() -> Unit)

  override fun createRow(): View = LinearLayout(context()).apply {
    orientation = LinearLayout.VERTICAL
    layoutParams = androidx.recyclerview.widget.RecyclerView.LayoutParams(-1, -2)
    if (Glass.on()) ViewSupport.setThemedBackground(this, ColorId.filling, this@SusAgentsController)
    else background = InsetDrawable(
      GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_DENSE, ColorId.filling, 0f, 18f),
      Screen.dp(12f), Screen.dp(5f), Screen.dp(12f), Screen.dp(5f))
  }

  override fun bindRow(item: ListItem, view: View) {
    val content = item.data as? Content ?: return
    val box = view as LinearLayout
    box.removeAllViews()
    box.setOnClickListener(null)
    box.isClickable = false
    box.isFocusable = false
    box.foreground = null
    val side = Screen.dp(content.inset.toFloat()) + if (Glass.on()) 0 else Screen.dp(12f)
    val vertical = Screen.dp(minOf(13, content.inset).toFloat()) + if (Glass.on()) 0 else Screen.dp(5f)
    box.setPadding(side, vertical, side, vertical)
    content.render(AgentRows(box, this))
  }

  private fun MutableList<ListItem>.card(inset: Int = 15, render: AgentRows.() -> Unit) {
    val row = ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikAgentRow).setData(Content(inset, render))
    if (Glass.on()) addCard(listOf(row)) else add(row)
  }

  private fun JSONObject.objects(name: String): List<JSONObject> {
    val array = optJSONArray(name) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
  }
  private fun JSONObject.str(name: String) = if (isNull(name)) "" else optString(name).trim()
  private fun JSONObject.time(name: String) = if (optLong(name) > 0) rowTime(context(), optLong(name) * 1000) else ""
  private fun JSONObject.state() = str("state").replaceFirstChar { it.uppercase() }
  private fun JSONObject.frequency(): String {
    val minutes = optJSONObject("schedule")?.optInt("everyMinutes") ?: return ""
    return when {
      minutes < 1 -> ""
      minutes == 10080 -> "Weekly"
      minutes == 1440 -> "Daily"
      minutes == 60 -> "Hourly"
      minutes % 1440 == 0 -> "Every " + (minutes / 1440) + " days"
      minutes % 60 == 0 -> "Every " + (minutes / 60) + " hours"
      else -> "Every $minutes min"
    }
  }

  private fun joined(vararg values: String) = values.filter { it.isNotBlank() }.joinToString("  ·  ")

  override fun items(): List<ListItem> = buildList {
    problem?.let { message ->
      card {
        text(message, 0)
        buttons(listOf(AgentButton("Retry", R.drawable.baseline_refresh_24) { load() }))
      }
    }
    val data = answer ?: run {
      if (problem == null) addNote("Loading…")
      return@buildList
    }
    if (key == null || section == "Previous versions") {
      agentList(data)
      return@buildList
    }
    val a = data.optJSONObject("agent") ?: return@buildList
    val results = data.objects("items")
    if (itemId != null) {
      val item = results.find { it.str("id") == itemId }
      if (item == null) addNote("This result is no longer available.") else detail(a, item)
      return@buildList
    }
    val controls = controls(a)
    card {
      heading(joinedTitle(a), joined(a.state(), a.frequency()), AgentPresentation.cost(data).let { if (it.isEmpty()) it else "Spent $it" })
      val summary = AgentPresentation.summary(data)
      if (summary.isNotBlank()) text(summary, 8, strong = true, lines = 3)
      if (a.optLong("nextRunAt") > 0) text("Next check " + a.time("nextRunAt"), 5)
      buttons(controls, columns = 3, top = 11)
      if (!historical) buttons(management(a), top = 6)
    }
    card(5) {
      buttons(listOf("Results", "Activity", "Info").map { label ->
        AgentButton(label, active = tab == label) {
          selectTab(label)
        }
      }, columns = 3, tabs = true, top = 0)
    }
    when (tab) {
      "Activity" -> activity(data)
      "Info" -> info(a, data)
      else -> {
        if (results.isEmpty()) addNote("No results yet.")
        val (rejected, visible) = results.partition { it.str("status") == "rejected" }
        for (item in visible) resultCard(a, item)
        if (rejected.isNotEmpty()) {
          val togglePosition = size
          card(6) {
            val label = (if (showRejected) "Hide rejected" else "Show rejected") + " (" + rejected.size + ")"
            val icon = if (showRejected) R.drawable.baseline_keyboard_arrow_up_24 else R.drawable.baseline_keyboard_arrow_down_24
            buttons(listOf(AgentButton(label, icon) {
              showRejected = !showRejected
              rebuild()
              val layout = getRecyclerView().layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
              layout?.scrollToPositionWithOffset(togglePosition, 0)
            }), top = 0)
          }
          if (showRejected) for (item in rejected) resultCard(a, item)
        }
      }
    }
  }

  private fun MutableList<ListItem>.resultCard(a: JSONObject, item: JSONObject) = card {
    val model = AgentPresentation.result(a, item)
    gallery(model.media, false)
    result(model.title, model.primary, model.subtitle, model.meta, model.status, model.matched, model.unread, false)
    tracker(a, item)
    click { navigateTo(SusAgentsController(context(), tdlib, key, item.str("id"), historical = historical)) }
  }

  private fun joinedTitle(a: JSONObject) = (a.str("emoji") + " " + a.str("title")).trim()

  private fun MutableList<ListItem>.agentList(data: JSONObject) {
    val revisions = section == "Previous versions"
    val agents = if (revisions) data.objects("revisions") else data.objects("agents").filter {
      when (section) {
        "Drafts" -> it.str("state") == "draft"
        "Archive" -> it.str("state") in listOf("finished", "stopped")
        else -> it.str("state") in listOf("running", "paused")
      }
    }
    if (agents.isEmpty()) addNote(when (section) {
      "Drafts" -> "No drafts."
      "Archive" -> "No archived agents."
      "Previous versions" -> "No previous versions."
      else -> "No active agents. Tap + to describe what you want to monitor."
    })
    for (a in agents) card {
      val counts = a.optJSONObject("counts")
      val total = counts?.optInt("items") ?: 0
      val status = if (revisions) joined(a.state(), a.time("createdAt"))
        else if (context().resources.configuration.screenWidthDp < 420) joined(a.state(), a.frequency())
        else joined(a.state(), a.frequency(), if (total == 1) "1 result" else if (total > 0) "$total results" else "")
      index(a.str("title"), a.str("emoji"), status, a.optJSONObject("lastRun")?.str("summary").orEmpty(),
        counts?.optInt("new") ?: 0)
      click { navigateTo(SusAgentsController(context(), tdlib, a.str("id"), historical = revisions)) }
    }
  }

  private fun controls(a: JSONObject): List<AgentButton> = buildList {
    if (historical) return@buildList
    when (a.str("state")) {
      "draft" -> add(AgentButton("Start", R.drawable.baseline_fast_forward_24, active = true) { load("start") })
      "running" -> {
        add(AgentButton("Pause", R.drawable.baseline_pause_24) { load("pause") })
        add(AgentButton("Run now", R.drawable.baseline_refresh_24) { load("run") })
      }
      "paused" -> add(AgentButton("Resume", R.drawable.baseline_fast_forward_24) { load("resume") })
    }
    val chatId = AgentActions.askChatId(a)
    if (chatId > 0) add(AgentButton("Ask", R.drawable.baseline_chat_bubble_24) {
      tdlib.ui().openChat(this@SusAgentsController, chatId, org.thunderdog.challegram.telegram.TdlibUi.ChatOpenParameters().keepStack())
    })
  }

  private fun management(a: JSONObject): List<AgentButton> = buildList {
    if (a.str("state") in listOf("draft", "running", "paused")) {
      add(AgentButton("Edit task", R.drawable.baseline_edit_24) {
        if (!writing) taskEditor.show(a.optString("goal")) { goal, original ->
          if (historical) taskEditor.complete("Only the current version can be edited.")
          else load("edit", JSONObject().put("goal", goal).put("expectedGoal", original))
        }
      })
    }
    add(AgentButton("Delete agent", R.drawable.baseline_delete_24, danger = true) {
      if (!writing) confirm("Delete “${a.str("title")}”? This stops scheduled runs and removes the agent, all its versions and results. The chat stays. You can’t undo this.",
        "Delete", R.drawable.baseline_delete_24) {
        load("delete", JSONObject().put("confirm", true))
      }
    })
  }

  private fun selectTab(label: String) {
    if (tab == label) return
    tab = label
    watchStream()
    rebuild()
    getRecyclerView().scrollToPosition(0)
    if (label == "Activity") load()
  }

  private fun MutableList<ListItem>.activity(data: JSONObject) {
    card(10) {
      workflow(data, expanded) { target ->
        when {
          target == "results" -> selectTab("Results")
          target.startsWith("https://") -> open(target)
          answer?.objects("items")?.any { it.str("id") == target } == true ->
            navigateTo(SusAgentsController(context(), tdlib, key, target, historical = historical))
        }
      }
    }
    val runs = data.objects("runs").sortedByDescending { it.optLong("startedAt") }
    if (runs.isEmpty()) addNote("No runs yet.")
    if (runs.size > 1) addHeader("Earlier runs")
    for (run in runs.drop(1)) {
      card {
        caption(joined(run.time("startedAt"), run.str("status").replaceFirstChar { it.uppercase() }))
        text(run.str("summary"), 5, strong = true)
        for (step in run.objects("steps")) {
          divider()
          caption(step.time("ts"), 8, false)
          text(step.str("text"), 2, strong = true)
          val links = listOf("Open source" to step.str("link"), "Screenshot" to step.str("screenshot"))
            .filter { it.second.startsWith("https://") }
          buttons(links.map { (label, url) -> AgentButton(label, R.drawable.baseline_launch_24) { open(url) } })
        }
      }
    }
  }

  private fun MutableList<ListItem>.info(a: JSONObject, data: JSONObject) {
    if (!historical) card(8) {
      buttons(listOf(AgentButton("Previous versions", R.drawable.baseline_history_24) {
        navigateTo(SusAgentsController(context(), tdlib, key, section = "Previous versions"))
      }), top = 0)
    }
    card {
      caption("Goal")
      val goal = a.str("goal")
      val long = goal.length > 200 || goal.count { it == '\n' } >= 4
      text(goal, 5, lines = if (long && !goalExpanded) 4 else Int.MAX_VALUE)
      if (long) buttons(listOf(AgentButton(if (goalExpanded) "Show less" else "Read more") {
        goalExpanded = !goalExpanded
        rebuild()
      }))
    }
    a.optJSONObject("budget")?.let { budget ->
      card {
        caption(joined("Budget", budget.str("currency")))
        fact("Today", AgentPresentation.amount(budget, "spentToday") + " / " + AgentPresentation.amount(budget, "perDay"))
        fact("Total", AgentPresentation.amount(budget, "spentTotal") + " / " + AgentPresentation.amount(budget, "total"))
      }
    }
    for (rule in data.objects("rules").filter { it.optBoolean("active") }) card {
      text(rule.str("text"), 0, strong = true)
      if (!historical) buttons(listOf(AgentButton("Undo rule", R.drawable.baseline_history_24) {
        load("undo", JSONObject().put("rule", rule.str("id")))
      }))
    }
    if (!historical && a.str("state") in listOf("running", "paused")) card(8) {
      buttons(listOf(AgentButton("Stop agent", R.drawable.baseline_cancel_24, danger = true) {
        confirm("Stop this agent permanently?", "Stop", R.drawable.baseline_cancel_24) { load("stop") }
      }), top = 0)
    }
  }

  private fun AgentRows.tracker(a: JSONObject, item: JSONObject) {
    val layouts = a.objects("layouts")
    val layout = layouts.find { it.str("id") == item.str("layout") } ?: layouts.firstOrNull() ?: return
    if (layout.str("type") != "tracker") return
    for (series in layout.objects("series")) {
      val field = series.str("field")
      val value = item.optJSONObject("fields")?.optJSONObject(field) ?: continue
      val past = item.objects("history").mapNotNull { it.optJSONObject("changes")?.optJSONObject(field)?.str("from") }
      val current = AgentPresentation.display(value, null)
      caption(series.str("label") + "  " + (past.takeLast(4) + current).joinToString("  →  "), 8)
    }
    layout.optJSONObject("threshold")?.let { text(it.str("label") + "  " + it.str("direction") + " " + it.str("value")) }
  }

  private fun open(url: String) {
    val uri = Uri.parse(url)
    if (uri.scheme == "https" && !uri.host.isNullOrBlank()) openSystem(Intent(Intent.ACTION_VIEW, uri))
  }

  private fun MutableList<ListItem>.detail(a: JSONObject, item: JSONObject) {
    val fields = item.optJSONObject("fields") ?: return
    val model = AgentPresentation.result(a, item)
    if (compared.isNotEmpty()) comparison(a, item)
    card {
      gallery(model.media, true)
      result(model.title, model.primary, model.subtitle, model.meta, model.status, model.matched, model.unread, true)
      tracker(a, item)
      val facts = model.facts.filterNot { it.second == model.subtitle && it.second.isNotEmpty() }
      if (facts.isNotEmpty()) {
        divider()
        facts.forEach { (name, value) -> fact(name, value) }
      }
    }
    actionBar(a, item, fields)
    val history = item.objects("history")
    if (history.isNotEmpty()) card {
      caption("History")
      for (event in history.asReversed()) fact(event.time("ts"), event.str("text"))
    }
    for (field in fields.keys()) {
      val geo = fields.optJSONObject(field) ?: continue
      if (geo.str("type") != "geo") continue
      val lat = geo.optDouble("lat")
      val lon = geo.optDouble("lon")
      if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
      val label = AgentPresentation.display(geo, null)
      card { location(label, lat, lon) }
    }
  }

  private fun alternatives() = answer?.objects("items").orEmpty().filter { it.str("id") != itemId }

  private fun MutableList<ListItem>.comparison(a: JSONObject, item: JSONObject) {
    val selected = listOf(item) + alternatives().filter { it.str("id") in compared }
    card {
      title("Compare results", 18)
      selected.forEachIndexed { index, result -> text("${index + 1}   " + AgentPresentation.result(a, result).title) }
      for (field in a.objects("fields")) {
        val values = selected.map {
          it.optJSONObject("fields")?.optJSONObject(field.str("key"))?.let { v -> AgentPresentation.display(v, field) }.orEmpty()
        }
        if (values.all { it.isBlank() }) continue
        fact(field.str("label"), values.mapIndexed { i, value -> "${i + 1}   " + value.ifBlank { "—" } }.joinToString("\n"))
      }
      buttons(listOf(AgentButton("Clear comparison", R.drawable.baseline_close_24) { compared.clear(); rebuild() }))
    }
  }

  private fun MutableList<ListItem>.actionBar(a: JSONObject, item: JSONObject, fields: JSONObject) {
    val opened = mutableSetOf<String>()
    val local = mutableListOf<AgentButton>()
    val feedback = mutableListOf<AgentButton>()
    val prepare = mutableListOf<AgentButton>()
    for (action in AgentActions.forItem(a, item)) {
      val label = action.str("label")
      val payload = action.optJSONObject("payload") ?: JSONObject()
      val body = JSONObject().put("item", itemId).put("action", action.str("id"))
      when (action.str("kind")) {
        "look" -> {
          val url = fields.optJSONObject(payload.str("open"))?.str("url").orEmpty()
          when {
            payload.optBoolean("compare") -> local.add(AgentButton(label, R.drawable.baseline_bubble_chart_24) {
              val others = alternatives()
              if (others.isEmpty()) {
                org.thunderdog.challegram.tool.UI.showToast("No other results yet", android.widget.Toast.LENGTH_SHORT)
              } else pickOne("Add or remove a result", others.map {
                (if (it.str("id") in compared) "✓ " else "") + it.str("key")
              }, -1) { index ->
                val id = others[index].str("id")
                if (!compared.add(id)) compared.remove(id)
                if (AgentActions.changesStatus(payload)) load("action", body)
                rebuild()
                getRecyclerView().scrollToPosition(0)
              }
            })
            url.startsWith("https://") -> if (opened.add(url) || AgentActions.changesStatus(payload)) {
              local.add(AgentButton(label, R.drawable.baseline_launch_24) {
                if (AgentActions.changesStatus(payload)) load("action", body)
                open(url)
              })
            }
            !historical && (!payload.has("open") || AgentActions.changesStatus(payload)) ->
              local.add(AgentButton(label, R.drawable.baseline_check_24) { load("action", body) })
          }
        }
        "teach" -> if (!historical) {
          val icon = when (action.str("icon")) {
            "star" -> R.drawable.baseline_star_border_24
            "thumbs_up" -> R.drawable.baseline_thumb_up_24
            "hide", "thumbs_down" -> R.drawable.baseline_remove_circle_24
            else -> R.drawable.baseline_check_24
          }
          feedback.add(AgentButton(label, icon) {
            if (!payload.optBoolean("ask")) load("action", body)
            else openInputAlert(label, "Feedback", R.string.Save, R.string.Cancel, "", { _, text ->
              load("action", body.put("text", text.trim()))
              true
            }, true)
          })
        }
        "act" -> if (!historical) prepare.add(AgentButton("Prepare · $label", R.drawable.baseline_edit_24, active = true) {
          confirm("Prepare for your approval in chat?", "Prepare", R.drawable.baseline_edit_24) {
            load("action", body, openDraft = true)
          }
        })
      }
    }
    for (field in a.objects("fields")) {
      val value = fields.optJSONObject(field.str("key")) ?: continue
      val url = value.str("url")
      if (value.str("type") == "link" && url.startsWith("https://") && opened.add(url)) {
        local.add(AgentButton(field.str("label"), R.drawable.baseline_launch_24) { open(url) })
      }
    }
    if (!historical && item.optBoolean("unread")) local.add(AgentButton("Mark read", R.drawable.baseline_done_all_24) {
      load("read", JSONObject().put("item", itemId))
    })
    val groups = listOf(local, feedback, prepare).filter { it.isNotEmpty() }
    if (groups.isNotEmpty()) card(10) {
      groups.forEachIndexed { index, actions -> buttons(actions, top = if (index == 0) 0 else 6) }
    }
  }
}

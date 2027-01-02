/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.drawable.InsetDrawable
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.ExpressiveEmpty
import me.jagajaga.suslik.ui.glass.ExpressiveFill
import me.jagajaga.suslik.ui.glass.ExpressiveWorkRow
import me.jagajaga.suslik.ui.glass.ExpressiveText
import me.jagajaga.suslik.ui.glass.ExpressiveTitle
import me.jagajaga.suslik.ui.glass.Symbols
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import me.jagajaga.suslik.core.AgentActions
import me.jagajaga.suslik.core.AgentGlance
import me.jagajaga.suslik.core.When
import android.widget.LinearLayout
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.theme.ThemeDelegate
import org.thunderdog.challegram.tool.Screen
import me.jagajaga.suslik.core.PlainReason
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.graphs.askInNewChat
import me.jagajaga.suslik.settings.SusList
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
                          private val itemId: String? = null, private val section: String = "",
                          private var historical: Boolean = false) :
  SusList(context, tdlib), SusSection, Menu, SusTabAction {
  override val sectionId get() = R.id.btn_suslikAgents
  /** The Agents tab itself, not one agent, a result or the archive. */
  val isTabPage: Boolean get() = key == null && itemId == null && section.isEmpty()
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
    header.addButton(menu, R.id.menu_btn_suslikAgentsPause, R.drawable.baseline_pause_24, getHeaderIconColorId(), this, Screen.dp(48f)).contentDescription = "Pause all agents"
    header.addButton(menu, R.id.menu_btn_suslikAgentArchive, R.drawable.baseline_more_vert_24, getHeaderIconColorId(), this, Screen.dp(48f)).contentDescription = "Drafts and archive"
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    when (id) {
      R.id.menu_btn_suslikAgentsPause -> pauseAll()
      R.id.menu_btn_suslikAgentArchive -> {
        val pages = listOf("Drafts", "Archive")
        choose(pages) { navigateTo(SusAgentsController(context(), tdlib, section = pages[it])) }
      }
    }
  }

  override val tabActionSymbol get() = Symbols.ADD
  override val tabActionLabel get() = "New agent"
  override fun onTabAction(view: View) = newAgent()

  /** Starts a chat that describes a new agent (the button beside the bar, and the empty page's). */
  private fun newAgent() = askInNewChat("Create a personal agent to ")

  /** The list page: its title and count are the page's own; an agent's page keeps the plain title. */
  private val isList get() = key == null && section.isEmpty()
  private val title by lazy {
    ExpressiveTitle(context(), name.toString()) { if (!isSuslikTopLevel && backButton != BackHeaderButton.TYPE_NONE) Expressive.TITLE_START else 16f }.apply {
      end = 2 * 48f
      layoutParams = android.widget.FrameLayout.LayoutParams(-1, HeaderView.getSize(false))
      addThemeInvalidateListener(this)
    }
  }
  override fun getCustomHeaderCell(): View? = if (isList) title else null

  override fun rebuild() {
    super.rebuild()
    if (isList) title.note = answer?.let { AgentGlance.note(active(it, "running").size) }.orEmpty()
    if (isList) title.short = title.note.removeSuffix(" for you")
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
        if (isList && problem == null) loadBundles()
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
    if (ready) rebuild() // another theme may be another look, with its own sizes
  }

  private class Content(val inset: Int, val render: AgentRows.() -> Unit)

  /** A row of the list page, with its place in its group. */
  private class Row(val model: ExpressiveWorkRow.Model, val first: Boolean, val last: Boolean, val open: () -> Unit)
  private class Empty(val title: String, val text: String, val create: Boolean)

  private companion object { const val ROW = 1; const val EMPTY = 2; const val TABS = 3; const val MAX_BUNDLES = 12; const val MAX_FOUND = 8 }

  override fun createRow(type: Int): View = when (type) {
    EMPTY -> ExpressiveEmpty(context())
    TABS -> LinearLayout(context()).apply { orientation = LinearLayout.VERTICAL }
    else -> ExpressiveWorkRow(context())
  }.apply {
    layoutParams = androidx.recyclerview.widget.RecyclerView.LayoutParams(-1, -2)
  }

  override fun bindHeader(item: ListItem, view: android.widget.TextView) = ExpressiveText.header(view)

  private fun MutableList<ListItem>.group(rows: List<Pair<ExpressiveWorkRow.Model, () -> Unit>>) = rows.forEachIndexed { i, (model, open) ->
    add(ListItem(ListItem.TYPE_CUSTOM - ROW).setData(Row(model, i == 0, i == rows.lastIndex, open)))
  }

  override fun createRow(): View = LinearLayout(context()).apply {
    orientation = LinearLayout.VERTICAL
    layoutParams = androidx.recyclerview.widget.RecyclerView.LayoutParams(-1, -2)
    background = surface()
  }

  /** The group's own surface: the list's cards keep the margin from the sides, or this does when they are off. */
  private fun surface() = InsetDrawable(ExpressiveFill.group { Expressive.roles().surfaceContainer }, sideInset(), 0, sideInset(), 0)

  private fun sideInset() = if (Glass.on()) 0 else Screen.dp(Expressive.MARGIN)

  override fun bindRow(item: ListItem, view: View) {
    when (val data = item.data) {
      is Row -> {
        (view as ExpressiveWorkRow).bind(data.model, data.first, data.last)
        view.setOnClickListener { data.open() }
      }
      is Empty -> (view as ExpressiveEmpty).bind("🤖", Expressive.Tone.VIOLET, data.title, data.text, if (data.create) "New agent" else "") { newAgent() }
      is Content -> {
        val box = view as LinearLayout
        box.removeAllViews()
        box.setOnClickListener(null)
        box.isClickable = false
        box.isFocusable = false
        box.foreground = null
        if (box.background != null) box.background = surface() // the margin is the look's
        val side = Screen.dp(data.inset.toFloat()) + sideInset()
        val vertical = Screen.dp(minOf(10, data.inset).toFloat())
        box.setPadding(side, vertical, side, vertical)
        data.render(AgentRows(box, this))
      }
    }
  }

  private fun MutableList<ListItem>.card(inset: Int = 12, render: AgentRows.() -> Unit) {
    if (isNotEmpty()) add(ListItem(ListItem.TYPE_PADDING).setHeight(Screen.dp(6f)))
    add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikAgentRow).setData(Content(inset, render)))
  }

  /** The page's tabs: on the page itself, no group under them. */
  private fun MutableList<ListItem>.tabs(render: AgentRows.() -> Unit) {
    add(ListItem(ListItem.TYPE_PADDING).setHeight(Screen.dp(6f)))
    add(ListItem(ListItem.TYPE_CUSTOM - TABS).setData(Content(0, render)))
  }

  private fun JSONObject.objects(name: String): List<JSONObject> {
    val array = optJSONArray(name) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
  }
  private fun JSONObject.str(name: String) = if (isNull(name)) "" else optString(name).trim()
  private fun JSONObject.time(name: String) = if (optLong(name) > 0) rowTime(context(), optLong(name) * 1000) else ""
  private fun JSONObject.state() = if (str("state") == "paused") AgentGlance.paused(this) else str("state").replaceFirstChar { it.uppercase() }
  private fun joined(vararg values: String) = values.filter { it.isNotBlank() }.joinToString("  ·  ")

  override fun items(): List<ListItem> = buildList {
    problem?.let { message ->
      card {
        text(message, 0)
        buttons(listOf(AgentButton("Retry", Symbols.REFRESH) { load() }))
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
      heading(a.str("id"), a.str("title"), a.str("emoji"), joined(a.state(), AgentGlance.every(a)), AgentPresentation.cost(data).let { if (it.isEmpty()) it else "Spent $it" })
      val summary = AgentPresentation.summary(data)
      if (summary.isNotBlank()) text(summary, 8, strong = true, lines = 3)
      if (a.optLong("nextRunAt") > 0) {
        text("Next check " + When.moment(a.optLong("nextRunAt"), When.nowSeconds(), When.local()), 5)
        if (a.str("state") == "running") wave(AgentGlance.progress(a, When.nowSeconds()))
      }
      buttons(controls, columns = 3, top = 10)
      if (!historical) buttons(management(a), top = 6)
    }
    tabs {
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
            val icon = Symbols.UNFOLD_MORE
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

  private fun MutableList<ListItem>.agentList(data: JSONObject) {
    if (isList) return overview(data)
    val revisions = section == "Previous versions"
    val agents = if (revisions) data.objects("revisions") else data.objects("agents").filter {
      when (section) {
        "Drafts" -> it.str("state") == "draft"
        "Archive" -> it.str("state") in listOf("finished", "stopped")
        else -> false
      }
    }
    if (agents.isEmpty()) add(ListItem(ListItem.TYPE_CUSTOM - EMPTY).setData(when (section) {
      "Drafts" -> Empty("No drafts", "An agent you have described but not started waits here.", false)
      "Archive" -> Empty("No archived agents", "Agents that finished or that you stopped are kept here.", false)
      else -> Empty("No previous versions", "This agent is still the first one.", false)
    }))
    group(agents.map { a -> glance(a, if (revisions) joined(a.state(), a.time("createdAt")) else joined(a.state(), AgentGlance.every(a))) to
      { navigateTo(SusAgentsController(context(), tdlib, a.str("id"), historical = revisions)); Unit } })
  }

  private fun glance(a: JSONObject, line: String) = ExpressiveWorkRow.Model(a.str("emoji").ifEmpty { "🤖" }, ExpressiveText.toneOf(a.str("emoji")),
    ExpressiveText.shapeOf(a.str("id")), a.str("title"), line, lines = 2)

  private fun active(data: JSONObject, state: String) = data.objects("agents").filter { it.str("state") == state }

  /** The Agents page: those at work with how far the next check is, what they found today, those that stand still. */
  private fun MutableList<ListItem>.overview(data: JSONObject) {
    val now = When.nowSeconds()
    val running = active(data, "running")
    val paused = active(data, "paused")
    if (running.isEmpty() && paused.isEmpty()) {
      add(ListItem(ListItem.TYPE_CUSTOM - EMPTY).setData(Empty("No agents yet", "An agent checks something for you again and again, and tells you what it finds.", true)))
      return
    }
    fun open(a: JSONObject, item: String? = null) { navigateTo(SusAgentsController(context(), tdlib, a.str("id"), item)) }
    group(running.map { a ->
      val bundle = bundles[a.str("id")]?.second
      val checking = bundle != null && AgentGlance.checking(bundle)
      val fresh = a.optJSONObject("counts")?.optInt("new") ?: 0
      val value = bundle?.let { b -> AgentGlance.tracked(b)?.let { AgentPresentation.display(it, null) } ?: AgentGlance.checklist(b) }.orEmpty()
      ExpressiveWorkRow.Model(a.str("emoji").ifEmpty { "🤖" }, ExpressiveText.toneOf(a.str("emoji")), ExpressiveText.shapeOf(a.str("id")), a.str("title"),
        when {
          checking -> "Checking now…"
          bundle != null && AgentGlance.said(bundle).isNotEmpty() -> AgentGlance.said(bundle)
          a.optLong("nextRunAt") > now -> "Next check " + When.moment(a.optLong("nextRunAt"), now, When.local())
          else -> "Next check soon"
        },
        value = value.ifEmpty { if (fresh > 0) "$fresh new" else "" }, under = AgentGlance.every(a),
        progress = if (checking) 1f else AgentGlance.progress(a, now), moving = true) to { open(a) }
    })
    val found = AgentGlance.today(running.plus(paused).mapNotNull { bundles[it.str("id")]?.second }, now, When.local().zone)
    if (found.isNotEmpty()) addHeader("Found today")
    group(found.take(MAX_FOUND).map { f ->
      val r = AgentPresentation.result(f.agent, f.item)
      ExpressiveWorkRow.Model(f.agent.str("emoji").ifEmpty { "🤖" }, ExpressiveText.toneOf(f.agent.str("emoji")), ExpressiveText.shapeOf(f.item.str("id")),
        r.title, listOf(r.primary.ifBlank { AgentGlance.followed(f.agent, f.item)?.let { AgentPresentation.display(it, null) }.orEmpty() }, r.subtitle).filter { it.isNotBlank() && it != r.title }.joinToString(" · ").ifEmpty { f.agent.str("title") },
        time = rowTime(context(), f.at * 1000)) to { open(f.agent, f.item.str("id")) }
    })
    if (paused.isNotEmpty()) addHeader("Paused")
    group(paused.map { a ->
      ExpressiveWorkRow.Model(a.str("emoji").ifEmpty { "🤖" }, ExpressiveText.toneOf(a.str("emoji")), ExpressiveText.shapeOf(a.str("id")), a.str("title"),
        AgentGlance.paused(a), symbol = Symbols.PLAY_ARROW, spoken = "Resume", act = { switch(listOf(a), "resume") }) to { open(a) }
    })
  }

  // Each agent's results, for the list's values and "Found today": asked again only when the agent changed.
  private val bundles = HashMap<String, Pair<Long, JSONObject>>()

  private fun loadBundles() {
    val agents = answer?.let { active(it, "running") + active(it, "paused") }.orEmpty()
      .filter { bundles[it.str("id")]?.first != it.optLong("updatedAt") }.take(MAX_BUNDLES)
    var left = agents.size
    for (a in agents) {
      val id = a.str("id")
      tdlib.client().send(SusFunctions.Api("GET", "/api/v1/agents/" + Uri.encode(id), null)) { result ->
        val bundle = (result as? TdApi.Text)?.let { runCatching { JSONObject(it.text) }.getOrNull() }
        handler.post {
          if (isDestroyed) return@post
          if (bundle?.optJSONObject("agent") != null) bundles[id] = a.optLong("updatedAt") to bundle
          if (--left == 0) rebuild()
        }
      }
    }
  }

  private fun pauseAll() {
    val running = answer?.let { active(it, "running") }.orEmpty()
    if (running.isEmpty()) {
      org.thunderdog.challegram.tool.UI.showToast("No agent is working now", android.widget.Toast.LENGTH_SHORT)
      return
    }
    confirm(if (running.size == 1) "Pause “${running[0].str("title")}”? It checks nothing until you resume it." else "Pause all ${running.size} agents? They check nothing until you resume them.",
      "Pause", R.drawable.baseline_pause_24) { switch(running, "pause") }
  }

  private var switching = false

  /** Pauses or resumes [agents] from the list; the list then shows what the server says. */
  private fun switch(agents: List<JSONObject>, command: String) {
    if (switching) return
    switching = true
    var left = agents.size
    var failure: String? = null
    for (a in agents) tdlib.client().send(SusFunctions.Api("POST", "/api/v1/agents/" + Uri.encode(a.str("id")) + "/$command", "{}")) { result ->
      handler.post {
        if (result is TdApi.Error) failure = PlainReason.of(result, null)
        if (--left > 0) return@post
        switching = false
        if (isDestroyed) return@post
        failure?.let { org.thunderdog.challegram.tool.UI.showToast(it, android.widget.Toast.LENGTH_LONG) }
        load()
      }
    }
  }

  private fun controls(a: JSONObject): List<AgentButton> = buildList {
    if (historical) return@buildList
    when (a.str("state")) {
      "draft" -> add(AgentButton("Start", Symbols.PLAY_ARROW, active = true) { load("start") })
      "running" -> {
        add(AgentButton("Pause", Symbols.PAUSE) { load("pause") })
        add(AgentButton("Run now", Symbols.REFRESH) { load("run") })
      }
      "paused" -> add(AgentButton("Resume", Symbols.PLAY_ARROW) { load("resume") })
    }
    val chatId = AgentActions.askChatId(a)
    if (chatId > 0) add(AgentButton("Ask", Symbols.CHAT_BUBBLE) {
      tdlib.ui().openChat(this@SusAgentsController, chatId, org.thunderdog.challegram.telegram.TdlibUi.ChatOpenParameters().keepStack())
    })
  }

  private fun management(a: JSONObject): List<AgentButton> = buildList {
    if (a.str("state") in listOf("draft", "running", "paused")) {
      add(AgentButton("Edit task", Symbols.EDIT) {
        if (!writing) taskEditor.show(a.optString("goal")) { goal, original ->
          if (historical) taskEditor.complete("Only the current version can be edited.")
          else load("edit", JSONObject().put("goal", goal).put("expectedGoal", original))
        }
      })
    }
    add(AgentButton("Delete agent", Symbols.DELETE, danger = true) {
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
          buttons(links.map { (label, url) -> AgentButton(label, Symbols.OPEN_IN_NEW) { open(url) } })
        }
      }
    }
  }

  private fun MutableList<ListItem>.info(a: JSONObject, data: JSONObject) {
    if (!historical) card(8) {
      buttons(listOf(AgentButton("Previous versions", Symbols.HISTORY) {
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
      if (!historical) buttons(listOf(AgentButton("Undo rule", Symbols.UNDO) {
        load("undo", JSONObject().put("rule", rule.str("id")))
      }))
    }
    if (!historical && a.str("state") in listOf("running", "paused")) card(8) {
      buttons(listOf(AgentButton("Stop agent", Symbols.STOP, danger = true) {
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
      title("Compare results", 18f)
      selected.forEachIndexed { index, result -> text("${index + 1}   " + AgentPresentation.result(a, result).title) }
      for (field in a.objects("fields")) {
        val values = selected.map {
          it.optJSONObject("fields")?.optJSONObject(field.str("key"))?.let { v -> AgentPresentation.display(v, field) }.orEmpty()
        }
        if (values.all { it.isBlank() }) continue
        fact(field.str("label"), values.mapIndexed { i, value -> "${i + 1}   " + value.ifBlank { "—" } }.joinToString("\n"))
      }
      buttons(listOf(AgentButton("Clear comparison", Symbols.CLOSE) { compared.clear(); rebuild() }))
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
            payload.optBoolean("compare") -> local.add(AgentButton(label, Symbols.BAR_CHART) {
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
              local.add(AgentButton(label, Symbols.OPEN_IN_NEW) {
                if (AgentActions.changesStatus(payload)) load("action", body)
                open(url)
              })
            }
            !historical && (!payload.has("open") || AgentActions.changesStatus(payload)) ->
              local.add(AgentButton(label, Symbols.CHECK) { load("action", body) })
          }
        }
        "teach" -> if (!historical) {
          val icon = when (action.str("icon")) {
            "star" -> Symbols.STAR
            "thumbs_up" -> Symbols.THUMB_UP
            "hide", "thumbs_down" -> Symbols.CLOSE
            else -> Symbols.CHECK
          }
          feedback.add(AgentButton(label, icon) {
            if (!payload.optBoolean("ask")) load("action", body)
            else openInputAlert(label, "Feedback", R.string.Save, R.string.Cancel, "", { _, text ->
              load("action", body.put("text", text.trim()))
              true
            }, true)
          })
        }
        "act" -> if (!historical) prepare.add(AgentButton("Prepare · $label", Symbols.EDIT, active = true) {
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
    if (!historical && item.optBoolean("unread")) local.add(AgentButton("Mark read", Symbols.DONE_ALL) {
      load("read", JSONObject().put("item", itemId))
    })
    val groups = listOf(local, feedback, prepare).filter { it.isNotEmpty() }
    if (groups.isNotEmpty()) card(10) {
      groups.forEachIndexed { index, actions -> buttons(actions, top = if (index == 0) 0 else 6) }
    }
  }
}

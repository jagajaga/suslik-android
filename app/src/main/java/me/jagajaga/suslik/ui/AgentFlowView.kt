/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.GlassDrawable
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import me.jagajaga.suslik.core.When

/** Branches use measured node positions, including when a long title wraps or a node opens. */
internal fun buildAgentFlow(context: Context, bundle: JSONObject, expanded: MutableSet<String>, go: (String) -> Unit): View =
  AgentFlow(context, expanded, go).build(bundle)

private class AgentFlow(val ctx: Context, val expanded: MutableSet<String>, val go: (String) -> Unit) {
  private val accent = Theme.getColor(ColorId.textLink)
  private val ink = Theme.textAccentColor()
  private val muted = agentSecondaryColor()
  private val warning = Theme.getColor(ColorId.textNegative)
  private val root = column()
  private fun dp(n: Int) = Screen.dp(n.toFloat())
  private fun column() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
  private fun JSONObject.rows(key: String): List<JSONObject> {
    val data = optJSONArray(key) ?: return emptyList()
    return (0 until data.length()).mapNotNull { data.optJSONObject(it) }
  }
  private fun label(value: String, size: Int, tone: Int, bold: Boolean = false) = TextView(ctx).apply {
    text = value
    textSize = size.toFloat()
    setTextColor(tone)
    typeface = if (bold) Fonts.getRobotoMedium() else Fonts.getRobotoRegular()
  }

  private fun branch(parent: LinearLayout) = object : LinearLayout(ctx) {
    private val wire = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      style = Paint.Style.STROKE
      strokeWidth = Screen.dp(1.5f).toFloat()
      strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    init {
      orientation = VERTICAL
      setWillNotDraw(false)
      setPaddingRelative(dp(36), 0, 0, 0)
    }
    override fun onDraw(canvas: Canvas) {
      super.onDraw(canvas)
      val mirror = layoutDirection == LAYOUT_DIRECTION_RTL
      val x = dp(18).toFloat()
      val r = dp(9).toFloat()
      canvas.save()
      if (mirror) canvas.scale(-1f, 1f, width / 2f, 0f)
      for (i in childCount - 1 downTo 0) {
        val child = getChildAt(i)
        if (child.visibility == GONE) continue
        val y = child.top + dp(28).toFloat()
        path.reset()
        path.moveTo(x, 0f)
        path.lineTo(x, y - r)
        path.quadTo(x, y, x + r, y)
        path.lineTo(x * 2, y)
        wire.color = if (child.isActivated) accent else ColorUtils.setAlphaComponent(muted, 90)
        canvas.drawPath(path, wire)
      }
      canvas.restore()
    }
  }.also { parent.addView(it, -1, -2) }

  private fun node(parent: LinearLayout, id: String, icon: Int, name: String, state: String,
                   detail: String, live: Boolean = false, failed: Boolean = false, actions: List<Pair<String, String>> = emptyList()): LinearLayout {
    val tone = when { failed -> warning; live -> accent; else -> muted }
    val panel = column().apply { isActivated = live }
    parent.addView(panel, LayoutParams(-1, -2).apply { topMargin = dp(8) })
    val head = LinearLayout(ctx).apply {
      gravity = Gravity.CENTER_VERTICAL
      minimumHeight = dp(54)
      setPaddingRelative(dp(9), dp(9), dp(10), dp(9))
      background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 36)),
        GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_BAR, ColorId.background, 0f, 13f), null)
    }
    panel.addView(head, -1, -2)
    fun glyph(res: Int, color: Int) = ImageView(ctx).apply {
      setImageResource(res)
      setColorFilter(color)
    }
    val marker = glyph(icon, if (live) Theme.getColor(ColorId.filling) else if (failed) warning else accent)
    if (live) {
      marker.setPadding(dp(5), dp(5), dp(5), dp(5))
      marker.background = GlassDrawable(GlassDrawable.SHAPE_CIRCLE, Glass.STYLE_TINT, ColorId.iconActive, 30f).apply {
        autoStyle = false
        tintColorId = ColorId.iconActive
      }
    }
    val size = dp(if (live) 30 else 20)
    head.addView(marker, size, size)
    val lines = column()
    head.addView(lines, LayoutParams(0, -2, 1f).apply { marginStart = dp(10); marginEnd = dp(4) })
    lines.addView(label(name, 15, ink, true))
    if (state.isNotBlank()) lines.addView(label(state, 13, tone, true))
    if (detail.isNotBlank() || actions.isNotEmpty()) {
      val arrow = glyph(R.drawable.baseline_keyboard_arrow_down_24, muted)
      head.addView(arrow, dp(18), dp(18))
      val more = column()
      if (detail.isNotBlank()) more.addView(label(detail, 14, ink).apply {
        setPaddingRelative(dp(10), dp(8), dp(8), dp(8))
      })
      for ((title, target) in actions) {
        more.addView(label(title, 14, accent, true).apply {
          minimumHeight = dp(48)
          gravity = Gravity.CENTER_VERTICAL
          setOnClickListener { go(target) }
        })
      }
      lines.addView(more)
      fun applyState() {
        val open = id in expanded
        arrow.rotation = if (open) 180f else 0f
        more.visibility = if (open) View.VISIBLE else View.GONE
        head.isSelected = open
      }
      applyState()
      head.setOnClickListener {
        if (!expanded.add(id)) expanded.remove(id)
        applyState()
      }
    }
    return panel
  }

  private fun workers(rows: List<JSONObject>) {
    if (rows.isEmpty()) return
    val current = rows.count { it.optString("status") == "running" }
    val head = node(root, "team", R.drawable.baseline_group_24, "Agent chat",
      "$current active · ${rows.size} " + if (rows.size == 1) "subagent" else "subagents", "", current > 0)
    val ids = rows.map { it.optString("id") }.toSet()
    val children = rows.groupBy { it.optString("parentId").takeIf(ids::contains) }
    val visited = mutableSetOf<String>()
    fun draw(parent: LinearLayout, parentId: String?, depth: Int) {
      val group = children[parentId] ?: return
      val col = if (depth <= 2) branch(parent) else parent
      for (worker in group.sortedByDescending { it.optString("status") == "running" }) {
        val key = worker.optString("id")
        if (!visited.add(key)) continue
        val status = worker.optString("status")
        val active = status == "running"
        val step = worker.optJSONObject("step")?.optString("label").orEmpty()
        val slot = node(col, "worker-$key", R.drawable.baseline_person_24, worker.optString("title"),
          listOf(status.replaceFirstChar { it.uppercase() }, step).filter { it.isNotBlank() }.joinToString(" · "),
          worker.optInt("stepCount").let { if (it == 1) "1 step" else "$it steps" } + worker.optLong("startedAt").let { start ->
            if (start > 0) " · " + When.time(if (start > 10_000_000_000L) start / 1000 else start) else ""
          },
          active, status == "failed")
        draw(slot, key, depth + 1)
      }
    }
    draw(head, null, 1)
  }

  fun build(bundle: JSONObject): View {
    workers(bundle.rows("workers"))
    val run = bundle.rows("runs").maxByOrNull { it.optLong("startedAt") }
    if (run == null) {
      val next = bundle.optJSONObject("agent")?.optLong("nextRunAt") ?: 0L
      if (next > 0) node(root, "next", R.drawable.baseline_schedule_24,
        "Next check", When.time(next), "")
      return root
    }
    val id = run.optString("id")
    val active = run.optString("status") == "running"
    val steps = run.rows("steps")
    val start = run.optLong("startedAt")
    val counts = run.optJSONObject("counts")
    val errors = steps.count { it.optString("kind") == "error" }
    val status = when {
      active -> "In progress"
      run.optString("status") == "error" -> "Failed"
      errors > 0 -> "Finished with issues"
      run.optString("status") == "ok" -> "Finished"
      else -> run.optString("status").replaceFirstChar { it.uppercase() }
    }
    val head = node(root, id, R.drawable.baseline_schedule_24,
      if (active) "Current run" else "Last run", status + " · " + When.time(start),
      When.day(start) +
        if (active) "" else " · ${(run.optLong("endedAt") - start).coerceAtLeast(0)} s",
      active, !active && (errors > 0 || run.optString("status") == "error"))
    val stages = branch(head)
    for ((i, step) in steps.withIndex()) {
      val kind = step.optString("kind")
      val live = active && i == steps.lastIndex && kind == "info"
      val (icon, name) = when (kind) {
        "error" -> R.drawable.baseline_report_24 to "Issue"
        "find" -> R.drawable.baseline_search_24 to "Discovery"
        "skip" -> R.drawable.baseline_info_24 to "Skipped"
        "action" -> R.drawable.baseline_check_circle_24 to "Action"
        else -> R.drawable.baseline_sync_24 to "Progress"
      }
      val text = step.optString("text")
      val actions = buildList {
        for ((key, label) in listOf("link" to "Open source", "screenshot" to "View screenshot")) {
          val url = step.optString(key)
          if (url.startsWith("https://")) add(label to url)
        }
        if (!step.isNull("itemId")) add("View result" to step.optString("itemId"))
      }
      node(stages, "$id-${step.optLong("id")}", icon,
        if (text.length <= 60) text else name,
        (if (live) "Live · " else "") + When.time(step.optLong("ts")),
        if (text.length <= 60) name + " · " + When.day(step.optLong("ts")) else text, live, kind == "error", actions)
    }
    val changed = counts?.optInt("changed") ?: 0
    val added = counts?.optInt("new") ?: 0
    node(stages, "$id-results", R.drawable.baseline_folder_24, "Results",
      "$added new · $changed updated", run.optString("summary"), active && steps.lastOrNull()?.optString("kind") == "find",
      actions = listOf("View results" to "results"))
    return root
  }
}

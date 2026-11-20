/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.graphs

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Region
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import me.jagajaga.suslik.core.GraphLabels
import me.jagajaga.suslik.core.GraphLayout
import me.jagajaga.suslik.core.GraphReveal
import me.jagajaga.suslik.core.GraphText
import me.jagajaga.suslik.core.GraphViewport
import me.jagajaga.suslik.core.Graphs
import me.jagajaga.suslik.settings.SusDemo
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * One graph of the Graphs section, drawn natively on a Canvas (no web page): dots in the theme's categorical colours
 * (the circle's slot; grey for none), ties as lines thicker for stronger ties, names where they fit (GraphLabels: never
 * over another name or dot; the subjects always). The layout (GraphLayout, deterministic per view) is computed off the
 * UI thread once the width is known, so the picture never jumps on a refresh.
 *
 * Fingers: a pinch zooms about the point between them, a drag pans once zoomed, a double tap zooms in there (or back
 * out), a tap on a dot or a line asks [listener] for its details sheet. At the fitted scale a vertical drag still
 * scrolls the page (the graph is part of a list); a sideways drag or any drag once zoomed belongs to the graph, and the
 * screen does not start its side-menu / back swipe from inside it (SusGraphsController.canSlideBackFrom).
 *
 * Circles (owner, 2026-11-19: "show lines, make it more interactive and if I zoom in show more people"): semantic zoom
 * (GraphReveal): the fitted picture shows the most important people (each circle's leads among them); pinching in
 * reveals more by rank, with their names where they fit and their lines; zooming out hides them. Everyone is laid out
 * once, so revealing never moves a dot. Each circle is a faint region of its colour. A tap on a dot lights it, its ties
 * and its neighbours (the rest dim) and opens its sheet; on a line, its evidence; on a circle's region (or its chip), the
 * circle is zoomed to and all its people named; on empty space, everything clears. A long press takes the gesture (a
 * drag then pans even where the page would scroll); a fling glides; a double tap zooms in a step (and back out).
 */
// feature: graphs
@SuppressLint("ViewConstructor")
class SusGraphView(context: Context) : View(context) {
  interface Listener {
    fun onNode(graph: Graphs.Graph, index: Int)
    fun onEdge(graph: Graphs.Graph, index: Int)
    /** A circle's region was tapped (circles): focus it. */
    fun onCircle(graph: Graphs.Graph, groupId: Int) {}
    /** Empty space was tapped: the selection and the focused circle are gone. */
    fun onClear(graph: Graphs.Graph) {}
  }

  /** How tall the drawing is for its width. */
  enum class Shape { CIRCLES, PERSON, INTRO, MEETINGS }

  var listener: Listener? = null
  var ru = false
  var today: String? = null

  private var graph: Graphs.Graph? = null
  private var shape = Shape.CIRCLES
  private var result: GraphLayout.Result? = null
  private var resultKey: String? = null
  private var pendingKey: String? = null
  private val viewport = GraphViewport()

  /** A circle (group id) the legend or a tap on its region picked: its people all show and are named, the others fade. */
  var highlightGroup = Int.MIN_VALUE
    set(value) {
      field = value
      focusMembers = graph?.let { g -> if (value == Int.MIN_VALUE) null else BooleanArray(g.nodes.size).also { m -> for (i in g.membersOf(value)) m[i] = true } }
      labelsDirty = true
      invalidate()
    }
  private var focusMembers: BooleanArray? = null

  /** The colour slot of the focused circle (its id when the server sent no colour). */
  private val highlightSlot: Int get() = graph?.group(highlightGroup)?.color ?: highlightGroup

  /**
   * Takes over [other]'s zoom, pan, tapped dot and focused circle when the list binds the same graph to a new view
   * (a rebuilt list may: the circle's rows come in under the graph), so the picture he was looking at stays.
   */
  fun adoptFrom(other: SusGraphView) {
    if (other === this || other.graph == null || other.graph !== graph) return
    viewport.scale = other.viewport.scale
    viewport.tx = other.viewport.tx
    viewport.ty = other.viewport.ty
    highlightGroup = other.highlightGroup
    selected = other.selected
    labelsDirty = true
    invalidate()
  }

  /** Whether this view shows circle [groupId] focused and zoomed to it (not just picked). */
  fun isFocusedOn(groupId: Int): Boolean = highlightGroup == groupId && (groupId == Int.MIN_VALUE || viewport.isZoomed() || zoomAnimator?.isRunning == true)

  /** Zooms to fit the circle's people (and focuses it); [animate] false jumps (CI captures). */
  fun focusCircle(groupId: Int, animate: Boolean = true) {
    highlightGroup = groupId
    if (groupId == Int.MIN_VALUE) {
      zoomTo(1f, width / 2f, height / 2f, animate)
      return
    }
    val g = graph ?: return
    val r = result ?: return
    // Its own people (whose first circle it is): someone who is also elsewhere would stretch the frame over the graph.
    val members = g.membersOf(groupId).filter { (g.nodes[it].circles.firstOrNull() ?: g.nodes[it].group) == groupId }
      .ifEmpty { g.membersOf(groupId) }
    if (members.isEmpty()) return
    val k = unit(width)
    var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
    for (i in members) {
      val cx = padX + ((r.x[i] + 1) * k).toFloat()
      val cy = padTop + ((r.y[i] + r.aspect) * k).toFloat()
      minX = min(minX, cx); maxX = max(maxX, cx); minY = min(minY, cy); maxY = max(maxY, cy)
    }
    // Room for names beside the dots at the edges.
    val margin = Screen.dp(56f).toFloat()
    val target = min(GraphViewport.MAX_SCALE, max(1f, min(width / (maxX - minX + 2 * margin), height / (maxY - minY + 2 * margin))))
    focusTo(target, (minX + maxX) / 2, (minY + maxY) / 2, animate)
  }

  /** The dot whose sheet is open (ringed; its ties and neighbours lit, the rest dim), -1 none. */
  var selected = -1
    set(value) {
      field = value
      neighbours = graph?.let { g -> BooleanArray(g.nodes.size).also { m -> if (value >= 0 && value < g.nodes.size) for (j in g.neighbours(value)) m[j] = true } }
      labelsDirty = true
      invalidate()
    }
  private var neighbours: BooleanArray? = null

  // ---------------------------------------------------------------- size

  // Room for a ringed dot at the edge (dot 10 + ring 7.5 dp) inside the card's rounded inset.
  private val padX get() = Screen.dp(30f).toFloat()
  private val padTop get() = Screen.dp(18f).toFloat()
  private val padBottom get() = Screen.dp(26f).toFloat()
  /** Units to pixels at scale 1 (the width is 2 units). */
  private fun unit(width: Int): Float = (width - 2 * padX) / 2f

  /** height / width of the drawing area for this width (see [Shape]). */
  private fun aspectFor(width: Int): Double {
    val g = graph ?: return 0.8
    val k = unit(width).toDouble()
    if (k <= 0) return 0.8
    val screenH = resources.displayMetrics.heightPixels.toDouble()
    fun of(heightPx: Double) = ((heightPx - padTop - padBottom) / (2 * k)).coerceAtLeast(0.4)
    return when (shape) {
      Shape.CIRCLES -> of(min(width * 1.08, screenH * 0.6))
      Shape.PERSON -> of(min(width * 1.0, screenH * 0.58))
      Shape.INTRO -> of(min(width * 0.78, screenH * 0.46))
      Shape.MEETINGS -> GraphLayout.meetingsAspect(g, Screen.dp(30f) / k, of(width * 0.7), of(screenH * 2.4))
    }
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    val h = if (graph == null || w == 0) Screen.dp(200f) else (padTop + padBottom + 2 * aspectFor(w) * unit(w)).toInt()
    setMeasuredDimension(w, h)
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    viewport.clamp(w.toFloat(), h.toFloat())
    relayout()
  }

  /** Shows [g]; the same answer again keeps the zoom and the picture. */
  fun setGraph(g: Graphs.Graph?, shape: Shape) {
    if (g === graph && shape == this.shape) return
    graph = g
    this.shape = shape
    viewport.reset()
    selected = -1
    highlightGroup = Int.MIN_VALUE
    revealAt = FloatArray(0)
    regions = emptyArray()
    result = null
    resultKey = null
    labelsDirty = true
    requestLayout()
    relayout()
    invalidate()
  }

  private fun relayout() {
    val g = graph ?: return
    val w = width
    if (w <= 0) return
    val aspect = aspectFor(w)
    val k = unit(w).toDouble()
    val minSep = (2 * Screen.dp(MAX_R) + Screen.dp(8f)) / k
    val key = System.identityHashCode(g).toString() + ":" + w + ":" + aspect
    if (key == resultKey || key == pendingKey) return
    pendingKey = key
    // Circles: how many people the fitted picture holds (by its size in dp), and the zoom at which each one shows.
    val density = resources.displayMetrics.density
    val base = GraphReveal.baseCount(w / density, (2 * aspect * k).toFloat() / density)
    LAYOUT.execute {
      val at = GraphReveal.revealScales(g, base)
      val r = GraphLayout.layout(g, aspect, minSep, at)
      val rg = regionsOf(g, r)
      post {
        if (pendingKey != key || graph !== g) return@post
        pendingKey = null
        result = r
        resultKey = key
        revealAt = at
        regions = rg
        labelsDirty = true
        if (SusDemo.isActive) android.util.Log.i("Suslik", "graph laid out: ${g.view} ${g.nodes.size} nodes ${g.edges.size} edges aspect " + String.format(java.util.Locale.US, "%.2f", aspect))
        invalidate()
      }
    }
  }

  // ---------------------------------------------------------------- geometry

  private var xs = FloatArray(0)
  private var ys = FloatArray(0)
  private var rs = FloatArray(0)

  private fun radius(n: Graphs.Node): Float = when {
    n.focus -> Screen.dp(MAX_R).toFloat()
    "you" == n.kind -> Screen.dp(MAX_R).toFloat()
    "meeting" == n.kind -> Screen.dp(6f).toFloat()
    else -> Screen.dp(MIN_R + (MAX_R - 1.5f - MIN_R) * n.weight.toFloat()).toFloat()
  }

  /** Screen positions at the current zoom. */
  private fun project(): Boolean {
    val g = graph ?: return false
    val r = result ?: return false
    val n = g.nodes.size
    if (xs.size != n) {
      xs = FloatArray(n)
      ys = FloatArray(n)
      rs = FloatArray(n)
    }
    val k = unit(width)
    for (i in 0 until n) {
      xs[i] = viewport.toScreenX(padX + ((r.x[i] + 1) * k).toFloat())
      ys[i] = viewport.toScreenY(padTop + ((r.y[i] + r.aspect) * k).toFloat())
      rs[i] = radius(g.nodes[i])
    }
    return true
  }

  // ---------------------------------------------------------------- semantic zoom

  /** The zoom at which each dot first shows (all 1 outside the circles). */
  private var revealAt = FloatArray(0)
  private var visible = BooleanArray(0)
  private var drawn = BooleanArray(0)

  /** Who is on screen now: revealed at this zoom, or the focused circle's people, or the tapped person and their ties. */
  private fun reveal() {
    val g = graph ?: return
    val n = g.nodes.size
    if (revealAt.size != n) revealAt = FloatArray(n) { 1f }
    val forced = BooleanArray(n)
    focusMembers?.let { m -> for (i in 0 until min(n, m.size)) if (m[i]) forced[i] = true }
    neighbours?.let { m -> for (i in 0 until min(n, m.size)) if (m[i]) forced[i] = true }
    if (selected in 0 until n) forced[selected] = true
    for (i in 0 until n) if (g.nodes[i].focus) forced[i] = true
    visible = GraphReveal.visible(revealAt, viewport.scale, forced)
    drawn = GraphReveal.lines(g, visible, viewport.scale, selected)
  }

  /** A circle's region: the middle of its people and a radius holding most of them (content pixels at scale 1). */
  private class CircleRegion(val group: Int, val slot: Int, val cx: Float, val cy: Float, val r: Float)
  private var regions: Array<CircleRegion> = emptyArray()

  private fun regionsOf(g: Graphs.Graph, r: GraphLayout.Result): Array<CircleRegion> {
    if (g.view != "network" || g.groups.isEmpty()) return emptyArray()
    val k = unit(width)
    val out = ArrayList<CircleRegion>()
    for (gr in g.groups) {
      // Its own people (whose first circle it is): a workplace's region does not stretch over everyone who also works there.
      val own = (0 until g.nodes.size).filter { g.nodes[it].circles.firstOrNull() == gr.id || (g.nodes[it].circles.isEmpty() && g.nodes[it].group == gr.color) }
      if (own.isEmpty()) continue
      val xs = own.map { padX + ((r.x[it] + 1) * k).toFloat() }
      val ys = own.map { padTop + ((r.y[it] + r.aspect) * k).toFloat() }
      val cx = xs.average().toFloat()
      val cy = ys.average().toFloat()
      val d = own.indices.map { kotlin.math.hypot((xs[it] - cx).toDouble(), (ys[it] - cy).toDouble()).toFloat() }.sorted()
      val radius = d[min(d.size - 1, (d.size * 0.85).toInt())] + Screen.dp(MAX_R + 8f)
      out += CircleRegion(gr.id, gr.color, cx, cy, radius)
    }
    return out.toTypedArray()
  }

  /** The circle whose region holds screen point (x, y) — the smallest when they overlap — or null. */
  private fun regionAt(x: Float, y: Float): CircleRegion? {
    val cx = viewport.toContentX(x)
    val cy = viewport.toContentY(y)
    return regions.filter { kotlin.math.hypot((cx - it.cx).toDouble(), (cy - it.cy).toDouble()) <= it.r }.minByOrNull { it.r }
  }

  // ---------------------------------------------------------------- labels

  private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
  private val focusPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
  private var labelsDirty = true
  private var placed: GraphLabels.Placed? = null
  private var texts: Array<String> = emptyArray()
  private val clip = android.graphics.RectF()

  private fun labelOf(g: Graphs.Graph, n: Graphs.Node): String = when {
    "meeting" == n.kind -> GraphText.date(n.date ?: n.subtitle, n.date ?: n.subtitle, ru) ?: n.label
    "you" == n.kind -> if (ru) "Вы" else "You"
    "place" == n.kind && n.place != null -> when (n.place.kind) {
      "chat" -> if (ru) "чат" else "chat"
      "email" -> if (ru) "почта" else "email"
      "meetings" -> if (ru) "встречи" else "meetings"
      "assistant" -> if (ru) "ассистент" else "assistant"
      else -> n.label
    }
    else -> n.label
  }

  private fun ringed(n: Graphs.Node, i: Int) = n.has("bridge") || n.focus || "you" == n.kind || i == selected

  private fun placeLabels() {
    val g = graph ?: return
    val n = g.nodes.size
    textPaint.typeface = Fonts.getRobotoRegular()
    textPaint.textSize = Screen.dp(12f).toFloat()
    focusPaint.typeface = Fonts.getRobotoMedium()
    focusPaint.textSize = Screen.dp(13f).toFloat()
    val maxW = Screen.dp(140f).toFloat()
    texts = Array(n) { i ->
      val node = g.nodes[i]
      TextUtils.ellipsize(labelOf(g, node), if (node.focus) focusPaint else textPaint, maxW, TextUtils.TruncateAt.END).toString()
    }
    reveal()
    // Hidden people have no name (and no dot to keep clear of).
    // A little air on both sides: two names side by side never touch (the text is drawn centred in its box).
    val air = Screen.dp(6f)
    val w = FloatArray(n) { i -> if (visible[i]) (if (g.nodes[i].focus) focusPaint else textPaint).measureText(texts[i]) + air else 0f }
    val must = BooleanArray(n) { i -> g.nodes[i].focus || i == selected }
    // Most important first: the tapped one, its neighbours and the focused circle's people, then in reveal order (rank;
    // other views: weight, then ties).
    val degree = IntArray(n)
    for (e in g.edges) { degree[e.a]++; degree[e.b]++ }
    val rankPos = IntArray(n)
    if (g.ranked()) g.revealOrder().forEachIndexed { k, i -> rankPos[i] = k }
    val focusM = focusMembers
    val near = neighbours
    val order = (0 until n).sortedWith(compareByDescending<Int> { if (it == selected) 1 else 0 }
      .thenByDescending { if (near != null && it < near.size && near[it]) 1 else 0 }
      .thenByDescending { if (focusM != null && it < focusM.size && focusM[it]) 1 else 0 }
      .thenBy { rankPos[it] }
      .thenByDescending { g.nodes[it].weight }.thenByDescending { degree[it] }.thenBy { g.nodes[it].id }).toIntArray()
    val fm = textPaint.fontMetrics
    val h = fm.descent - fm.ascent
    // A ringed dot (bridge, subject, the tapped one) keeps names clear of its ring, not just of the dot.
    val room = FloatArray(n) { i -> if (!visible[i]) 0f else rs[i] + if (ringed(g.nodes[i], i)) Screen.dp(6f) else 0 }
    placed = GraphLabels.place(xs, ys, room, w, h, Screen.dp(3f).toFloat(), order, must, result?.side,
      Screen.dp(4f).toFloat(), Screen.dp(2f).toFloat(), width - Screen.dp(4f).toFloat(), height - Screen.dp(2f).toFloat())
    labelsDirty = false
  }

  // ---------------------------------------------------------------- drawing

  private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
  private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
  private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
  private val weakDash = android.graphics.DashPathEffect(floatArrayOf(Screen.dp(4f).toFloat(), Screen.dp(4f).toFloat()), 0f)
  private val diamond = Path()

  private val regionPaint = Paint(Paint.ANTI_ALIAS_FLAG)

  override fun onDraw(c: Canvas) {
    val g = graph ?: return
    if (!project()) return
    if (labelsDirty || placed?.shown?.size != g.nodes.size || visible.size != g.nodes.size) placeLabels()
    val p = placed ?: return
    val fade = highlightGroup != Int.MIN_VALUE
    val slot = highlightSlot
    val sel = selected
    val near = neighbours
    val focusM = focusMembers
    val dark = Theme.isDark()
    // Circles: each a faint flat region of its colour (no gradient: nothing to band), under everything.
    for (rg in regions) {
      val on = !fade || rg.group == highlightGroup
      regionPaint.color = colorOf(rg.slot)
      regionPaint.alpha = ((if (!on) 0.025f else if (fade) 0.11f else if (dark) 0.075f else 0.06f) * 255).toInt()
      c.drawCircle(viewport.toScreenX(rg.cx), viewport.toScreenY(rg.cy), rg.r * viewport.scale, regionPaint)
    }
    val lineColor = Theme.getColor(ColorId.textLight)
    val accent = Theme.getColor(ColorId.textLink)
    // Lines first, kept out of the names' boxes (no line runs through a name).
    c.save()
    for (i in g.nodes.indices) if (p.shown[i]) {
      clip.set(p.left[i] - 2, p.top[i], p.right[i] + 2, p.bottom[i])
      if (Build.VERSION.SDK_INT >= 26) c.clipOutRect(clip) else @Suppress("DEPRECATION") c.clipRect(clip, Region.Op.DIFFERENCE)
    }
    for ((k, e) in g.edges.withIndex()) {
      if (k < drawn.size && !drawn[k]) continue
      val touched = sel >= 0 && (e.a == sel || e.b == sel)
      val inGroup = !fade || (focusM != null && focusM.getOrElse(e.a) { false } && focusM.getOrElse(e.b) { false }) ||
        (focusM == null && g.nodes[e.a].group == slot && g.nodes[e.b].group == slot)
      val dim = (sel >= 0 && !touched) || !inGroup
      val w = e.weight.toFloat()
      line.color = when {
        touched -> Theme.getColor(ColorId.iconActive)
        e.bridge -> accent
        else -> lineColor
      }
      val a = when {
        dim -> 0.07f
        touched -> 0.9f
        e.bridge -> (if (dark) 0.5f else 0.42f) + 0.2f * w
        else -> (if (dark) 0.2f else 0.16f) + 0.36f * w
      }
      line.alpha = (a * 255).toInt()
      line.strokeWidth = Screen.dp(if (e.weak) 1f else if (touched) 1.4f + 1.6f * w else 0.7f + 1.5f * w).toFloat()
      // A tie the server calls weak (named together, nothing more) is dashed: never mistaken for a real one.
      line.pathEffect = if (e.weak) weakDash else null
      c.drawLine(xs[e.a], ys[e.a], xs[e.b], ys[e.b], line)
    }
    c.restore()
    // Dots.
    for ((i, n) in g.nodes.withIndex()) {
      if (i < visible.size && !visible[i]) continue
      val outOfFocus = fade && !(focusM?.getOrElse(i) { false } ?: (n.group == slot))
      val outOfSelection = sel >= 0 && i != sel && !(near?.getOrElse(i) { false } ?: false)
      val faded = outOfFocus || outOfSelection || n.has("indirect")
      // Faded dots stay opaque (no line shows through them): their colour mixed into the card's.
      val mix = if (outOfFocus || outOfSelection) 0.72f else if (n.has("indirect") || n.weak) 0.25f else 0f
      dot.color = if (mix > 0) androidx.core.graphics.ColorUtils.blendARGB(colorOf(n.group), Theme.getColor(ColorId.filling) or 0xFF000000.toInt(), mix) else colorOf(n.group)
      val r = rs[i]
      val x = xs[i]
      val y = ys[i]
      when (n.kind) {
        "place", "meeting" -> c.drawRect(x - r, y - r, x + r, y + r, dot)
        "topic" -> {
          diamond.reset()
          diamond.moveTo(x, y - r * 1.2f); diamond.lineTo(x + r * 1.2f, y); diamond.lineTo(x, y + r * 1.2f); diamond.lineTo(x - r * 1.2f, y); diamond.close()
          c.drawPath(diamond, dot)
        }
        else -> c.drawCircle(x, y, r, dot)
      }
      if (n.has("bridge") && !faded) {
        ring.color = Theme.getColor(ColorId.text)
        ring.alpha = 200
        ring.strokeWidth = Screen.dp(1.5f).toFloat()
        c.drawCircle(x, y, r + Screen.dp(3f), ring)
      }
      if (n.focus || "you" == n.kind) {
        ring.color = colorOf(n.group)
        ring.alpha = 255
        ring.strokeWidth = Screen.dp(2f).toFloat()
        c.drawCircle(x, y, r + Screen.dp(4f), ring)
      }
      if (i == sel) {
        ring.color = Theme.getColor(ColorId.iconActive)
        ring.alpha = 255
        ring.strokeWidth = Screen.dp(2.5f).toFloat()
        c.drawCircle(x, y, r + Screen.dp(5f), ring)
      }
    }
    // Names.
    val textColor = Theme.getColor(ColorId.text)
    for (i in g.nodes.indices) {
      if (!p.shown[i]) continue
      val n = g.nodes[i]
      val paint = if (n.focus) focusPaint else textPaint
      paint.color = textColor
      val outOfFocus = fade && !(focusM?.getOrElse(i) { false } ?: (n.group == slot))
      val outOfSelection = sel >= 0 && i != sel && !(near?.getOrElse(i) { false } ?: false)
      paint.alpha = if (outOfFocus || outOfSelection) 90 else 255
      val fm = paint.fontMetrics
      val left = (p.left[i] + p.right[i]) / 2 - paint.measureText(texts[i]) / 2
      c.drawText(texts[i], left, (p.top[i] + p.bottom[i]) / 2 - (fm.ascent + fm.descent) / 2, paint)
    }
  }

  // ---------------------------------------------------------------- fingers

  private val slop = ViewConfiguration.get(context).scaledTouchSlop
  private var downX = 0f
  private var downY = 0f
  /** The gesture is the graph's (the list and the screen's swipes keep out). */
  private var claimed = false
  private var zoomAnimator: ValueAnimator? = null

  private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
    override fun onScale(d: ScaleGestureDetector): Boolean {
      viewport.zoomAt(d.scaleFactor, d.focusX, d.focusY, width.toFloat(), height.toFloat())
      labelsDirty = true
      invalidate()
      return true
    }

    override fun onScaleEnd(d: ScaleGestureDetector) {
      if (SusDemo.isActive) android.util.Log.i("Suslik", "graph scale " + String.format(java.util.Locale.US, "%.2f", viewport.scale))
    }
  }).apply { isQuickScaleEnabled = false }

  private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
    override fun onDown(e: MotionEvent): Boolean = true

    override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
      if (!claimed || scaler.isInProgress && e2.pointerCount < 2) return false
      viewport.pan(-dx, -dy, width.toFloat(), height.toFloat())
      labelsDirty = true
      invalidate()
      return true
    }

    override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
      if (!claimed || !viewport.isZoomed() || scaler.isInProgress) return false
      fling(vx, vy)
      return true
    }

    override fun onLongPress(e: MotionEvent) {
      // A long press takes the gesture: the drag that follows pans the graph, the page does not scroll.
      claim()
      performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
    }

    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
      tap(e.x, e.y)
      return true
    }

    override fun onDoubleTap(e: MotionEvent): Boolean {
      // A step in (more people), another, then back to the whole picture.
      val s = viewport.scale
      zoomTo(if (s < 1.8f) 2.5f else if (s < 4.2f) 5f else 1f, e.x, e.y)
      return true
    }
  })

  private var flingAnimator: ValueAnimator? = null

  /** Glides on after a fling, slowing down (about a third of a second's worth of the finger's speed). */
  private fun fling(vx: Float, vy: Float) {
    flingAnimator?.cancel()
    var last = 0f
    flingAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
      duration = 520
      interpolator = android.view.animation.DecelerateInterpolator(1.6f)
      addUpdateListener {
        val f = it.animatedValue as Float
        val step = f - last
        last = f
        viewport.pan(vx * 0.32f * step, vy * 0.32f * step, width.toFloat(), height.toFloat())
        labelsDirty = true
        invalidate()
      }
      start()
    }
  }

  private fun claim() {
    if (claimed) return
    claimed = true
    parent?.requestDisallowInterceptTouchEvent(true)
  }

  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(e: MotionEvent): Boolean {
    if (graph == null || result == null) return false
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        zoomAnimator?.cancel()
        flingAnimator?.cancel()
        downX = e.x
        downY = e.y
        claimed = false
        // Zoomed in, every drag pans the graph.
        if (viewport.isZoomed()) claim()
      }
      MotionEvent.ACTION_POINTER_DOWN -> claim()
      MotionEvent.ACTION_MOVE -> if (!claimed && e.pointerCount == 1) {
        val dx = e.x - downX
        val dy = e.y - downY
        // Sideways: the graph's (no side menu, no back swipe). Up and down at the fitted size: the page scrolls.
        if (abs(dx) > slop && abs(dx) > abs(dy)) claim()
      }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> claimed = false
    }
    scaler.onTouchEvent(e)
    gestures.onTouchEvent(e)
    return true
  }

  private fun zoomTo(target: Float, fx: Float, fy: Float, animate: Boolean = true) {
    zoomAnimator?.cancel()
    val from = viewport.scale
    if (!animate) {
      viewport.zoomAt(target / viewport.scale, fx, fy, width.toFloat(), height.toFloat())
      labelsDirty = true
      invalidate()
      return
    }
    zoomAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
      duration = 220
      addUpdateListener {
        val want = from + (target - from) * (it.animatedValue as Float)
        viewport.zoomAt(want / viewport.scale, fx, fy, width.toFloat(), height.toFloat())
        labelsDirty = true
        invalidate()
      }
      start()
    }
  }

  /** Zooms to [target] with content point ([cx], [cy]) (pixels at scale 1) in the middle of the view. */
  private fun focusTo(target: Float, cx: Float, cy: Float, animate: Boolean) {
    zoomAnimator?.cancel()
    val w = width.toFloat()
    val h = height.toFloat()
    val s0 = viewport.scale
    val x0 = viewport.toContentX(w / 2)
    val y0 = viewport.toContentY(h / 2)
    fun apply(f: Float) {
      val s = s0 + (target - s0) * f
      val x = x0 + (cx - x0) * f
      val y = y0 + (cy - y0) * f
      viewport.scale = s
      viewport.tx = w / 2 - x * s
      viewport.ty = h / 2 - y * s
      viewport.clamp(w, h)
      labelsDirty = true
      invalidate()
    }
    if (!animate) {
      apply(1f)
      return
    }
    zoomAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
      duration = 320
      interpolator = android.view.animation.DecelerateInterpolator()
      addUpdateListener { apply(it.animatedValue as Float) }
      start()
    }
  }

  /** CI: zoom to [s] at once, about the middle of the biggest circle (where zooming in has people to show). */
  fun zoomForCapture(s: Float) {
    val g = graph
    val big = regions.maxByOrNull { rg -> g?.nodes?.count { (it.circles.firstOrNull() ?: it.group) == rg.group } ?: 0 }
    if (big == null || s <= 1.01f) zoomTo(s, width / 2f, height / 2f, false) else focusTo(s, big.cx, big.cy, false)
  }

  private fun tap(x: Float, y: Float) {
    val g = graph ?: return
    if (!project()) return
    if (visible.size != g.nodes.size) reveal()
    // Only what is on screen can be hit.
    val hitR = FloatArray(rs.size) { i -> if (visible.getOrElse(i) { true }) rs[i] else -1f }
    val hx = FloatArray(xs.size) { i -> if (hitR[i] < 0) Float.NaN else xs[i] }
    val node = GraphViewport.hitNode(x, y, hx, ys, FloatArray(rs.size) { max(0f, hitR[it]) }, Screen.dp(24f).toFloat())
    if (node >= 0) {
      if (SusDemo.isActive) android.util.Log.i("Suslik", "graph tap node ${g.nodes[node].id}")
      selected = node
      labelsDirty = true
      listener?.onNode(g, node)
      return
    }
    // Lines on screen only (a hidden one is out of reach): a line's ends are moved off the view.
    val shownEdges = (0 until g.edges.size).filter { drawn.getOrElse(it) { true } }
    val a = IntArray(shownEdges.size) { g.edges[shownEdges[it]].a }
    val b = IntArray(shownEdges.size) { g.edges[shownEdges[it]].b }
    val hit = GraphViewport.hitEdge(x, y, xs, ys, a, b, Screen.dp(12f).toFloat())
    if (hit >= 0) {
      val edge = shownEdges[hit]
      if (SusDemo.isActive) android.util.Log.i("Suslik", "graph tap edge ${g.edges[edge].source} ${g.edges[edge].target}")
      listener?.onEdge(g, edge)
      return
    }
    // A circle's region focuses it; empty space (or the focused circle's own region) clears.
    val rg = regionAt(x, y)
    if (rg != null && rg.group != highlightGroup) {
      if (SusDemo.isActive) android.util.Log.i("Suslik", "graph tap circle ${rg.group}")
      selected = -1
      listener?.onCircle(g, rg.group)
      return
    }
    if (SusDemo.isActive) android.util.Log.i("Suslik", "graph tap clear")
    selected = -1
    listener?.onClear(g)
  }

  /** Whether a touch at window position (x, y) lands on the drawing (the screen's swipes stay out of it). */
  fun contains(rawX: Float, rawY: Float): Boolean {
    if (!isShown || width == 0) return false
    val at = IntArray(2)
    getLocationOnScreen(at)
    return rawX >= at[0] && rawX < at[0] + width && rawY >= at[1] && rawY < at[1] + height
  }

  /** Demo / CI: where the dots are on screen, and the zoom (smoke page graphs-flow taps them for real). */
  fun logWhere() {
    val g = graph
    if (g == null || !project()) {
      android.util.Log.i("Suslik", "graph where: none")
      return
    }
    val at = IntArray(2)
    getLocationOnScreen(at)
    if (visible.size != g.nodes.size) reveal()
    android.util.Log.i("Suslik", "graph where: view ${g.view} box ${at[0]} ${at[1]} ${at[0] + width} ${at[1] + height} scale " +
      String.format(java.util.Locale.US, "%.2f", viewport.scale) + " labels ${placed?.count() ?: 0} visible ${GraphReveal.count(visible)} of ${g.nodes.size} lines ${drawn.count { it }} of ${g.edges.size} focus $highlightGroup")
    for (i in g.nodes.indices) {
      val x = at[0] + xs[i]
      val y = at[1] + ys[i]
      if (xs[i] < 0 || ys[i] < 0 || xs[i] > width || ys[i] > height || !visible.getOrElse(i) { true }) continue
      android.util.Log.i("Suslik", "graph node ${g.nodes[i].id} ${x.toInt()} ${y.toInt()} ${rs[i].toInt()} ${if (placed?.shown?.getOrNull(i) == true) "named" else "-"}")
    }
  }

  val scale: Float get() = viewport.scale

  companion object {
    private const val MIN_R = 5f
    private const val MAX_R = 10f
    private val LAYOUT = Executors.newSingleThreadExecutor { r -> Thread(r, "suslik-graph-layout").apply { isDaemon = true } }

    /** The theme's categorical colours for the server's slots 0..7; grey for -1 (and anything else). */
    private val SLOTS = intArrayOf(ColorId.avatarBlue, ColorId.avatarOrange, ColorId.avatarGreen, ColorId.avatarPink,
      ColorId.avatarViolet, ColorId.avatarCyan, ColorId.avatarYellow, ColorId.avatarRed)

    @JvmStatic
    fun colorOf(slot: Int): Int = Theme.getColor(if (slot in SLOTS.indices) SLOTS[slot] else ColorId.textLight)
  }
}

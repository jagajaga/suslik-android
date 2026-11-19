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
 */
// feature: graphs
@SuppressLint("ViewConstructor")
class SusGraphView(context: Context) : View(context) {
  interface Listener {
    fun onNode(graph: Graphs.Graph, index: Int)
    fun onEdge(graph: Graphs.Graph, index: Int)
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

  /** A circle (colour slot) the legend picked: the others fade. Int.MIN_VALUE = none. */
  var highlightGroup = Int.MIN_VALUE
    set(value) {
      field = value
      labelsDirty = true
      invalidate()
    }

  /** The dot whose sheet is open (ringed), -1 none. */
  var selected = -1
    set(value) {
      field = value
      labelsDirty = true
      invalidate()
    }

  // ---------------------------------------------------------------- size

  private val padX get() = Screen.dp(22f).toFloat()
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
    LAYOUT.execute {
      val r = GraphLayout.layout(g, aspect, minSep)
      post {
        if (pendingKey != key || graph !== g) return@post
        pendingKey = null
        result = r
        resultKey = key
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
    val w = FloatArray(n) { i -> (if (g.nodes[i].focus) focusPaint else textPaint).measureText(texts[i]) }
    val must = BooleanArray(n) { i -> g.nodes[i].focus }
    // Most important first: the picked circle's people, then by weight, then by ties.
    val degree = IntArray(n)
    for (e in g.edges) { degree[e.a]++; degree[e.b]++ }
    val order = (0 until n).sortedWith(compareByDescending<Int> { if (highlightGroup != Int.MIN_VALUE && g.nodes[it].group == highlightGroup) 1 else 0 }
      .thenByDescending { if (it == selected) 1 else 0 }
      .thenByDescending { g.nodes[it].weight }.thenByDescending { degree[it] }.thenBy { g.nodes[it].id }).toIntArray()
    val fm = textPaint.fontMetrics
    val h = fm.descent - fm.ascent
    // A ringed dot (bridge, subject, the tapped one) keeps names clear of its ring, not just of the dot.
    val room = FloatArray(n) { i -> rs[i] + if (ringed(g.nodes[i], i)) Screen.dp(6f) else 0 }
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

  override fun onDraw(c: Canvas) {
    val g = graph ?: return
    if (!project()) return
    if (labelsDirty || placed?.shown?.size != g.nodes.size) placeLabels()
    val p = placed ?: return
    val fade = highlightGroup != Int.MIN_VALUE
    val lineColor = Theme.getColor(ColorId.textLight)
    // Lines first, kept out of the names' boxes (no line runs through a name).
    c.save()
    for (i in g.nodes.indices) if (p.shown[i]) {
      clip.set(p.left[i] - 2, p.top[i], p.right[i] + 2, p.bottom[i])
      if (Build.VERSION.SDK_INT >= 26) c.clipOutRect(clip) else @Suppress("DEPRECATION") c.clipRect(clip, Region.Op.DIFFERENCE)
    }
    for (e in g.edges) {
      val touched = selected >= 0 && (e.a == selected || e.b == selected)
      val inGroup = !fade || (g.nodes[e.a].group == highlightGroup && g.nodes[e.b].group == highlightGroup)
      val dim = (selected >= 0 && !touched) || !inGroup
      line.color = if (touched) Theme.getColor(ColorId.iconActive) else lineColor
      line.alpha = ((if (dim) 0.1f else if (touched) 0.9f else 0.2f + 0.35f * e.weight.toFloat()) * 255).toInt()
      line.strokeWidth = Screen.dp(if (e.weak) 1f else 0.8f + 1.8f * e.weight.toFloat()).toFloat()
      // A tie the server calls weak (named together, nothing more) is dashed: never mistaken for a real one.
      line.pathEffect = if (e.weak) weakDash else null
      c.drawLine(xs[e.a], ys[e.a], xs[e.b], ys[e.b], line)
    }
    c.restore()
    // Dots.
    for ((i, n) in g.nodes.withIndex()) {
      val faded = (fade && n.group != highlightGroup) || n.has("indirect")
      // Faded dots stay opaque (no line shows through them): their colour mixed into the card's.
      val mix = if (fade && n.group != highlightGroup) 0.72f else if (n.has("indirect") || n.weak) 0.25f else 0f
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
      if (i == selected) {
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
      paint.alpha = if (fade && n.group != highlightGroup) 90 else 255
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

    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
      tap(e.x, e.y)
      return true
    }

    override fun onDoubleTap(e: MotionEvent): Boolean {
      zoomTo(if (viewport.isZoomed()) 1f else 2.5f, e.x, e.y)
      return true
    }
  })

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

  private fun zoomTo(target: Float, fx: Float, fy: Float) {
    zoomAnimator?.cancel()
    val from = viewport.scale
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

  private fun tap(x: Float, y: Float) {
    val g = graph ?: return
    if (!project()) return
    val node = GraphViewport.hitNode(x, y, xs, ys, rs, Screen.dp(24f).toFloat())
    if (node >= 0) {
      if (SusDemo.isActive) android.util.Log.i("Suslik", "graph tap node ${g.nodes[node].id}")
      selected = node
      labelsDirty = true
      listener?.onNode(g, node)
      return
    }
    val a = IntArray(g.edges.size) { g.edges[it].a }
    val b = IntArray(g.edges.size) { g.edges[it].b }
    val edge = GraphViewport.hitEdge(x, y, xs, ys, a, b, Screen.dp(12f).toFloat())
    if (edge >= 0) {
      if (SusDemo.isActive) android.util.Log.i("Suslik", "graph tap edge ${g.edges[edge].source} ${g.edges[edge].target}")
      listener?.onEdge(g, edge)
    }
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
    android.util.Log.i("Suslik", "graph where: view ${g.view} box ${at[0]} ${at[1]} ${at[0] + width} ${at[1] + height} scale " +
      String.format(java.util.Locale.US, "%.2f", viewport.scale) + " labels ${placed?.count() ?: 0}")
    for (i in g.nodes.indices) {
      val x = at[0] + xs[i]
      val y = at[1] + ys[i]
      if (xs[i] < 0 || ys[i] < 0 || xs[i] > width || ys[i] > height) continue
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

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import me.jagajaga.suslik.core.VoiceNaming
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.GlassDrawable
import org.thunderdog.challegram.R
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Drawables
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.widget.ProgressComponent

/**
 * A naming in progress as one bar, in the recording player bar's look (same height, icon column, title and grey line,
 * glass capsule with liquid glass): Telegram X's progress circle and the step with its counts ("Comparing with other
 * voices · 120 of 297") and a thin line of how far it is; once over, a check (or the error) with what happened ("Named in
 * 3 meetings", "Conrad Doyle · compared with 297 other voices · 3 similar voices"), Review / Undo / Retry and a close
 * button. Tapping it opens the sheet with every step and the similar voices. Under the player on the transcript, at the
 * top of a recording's People tab, on People → Voices to name and on the person page ([inList]: a row in the page's card).
 */
@SuppressLint("ViewConstructor")
class SusNamingBar(private val owner: ViewController<*>, private val inList: Boolean) : View(owner.context()) {
  enum class Action { OPEN, REVIEW, UNDO, RETRY, CLOSE }

  companion object {
    const val RUNNING_DP = 58f
    private const val INSET_X_DP = 10f
    private const val INSET_Y_DP = 5f
  }

  /** The entry shown; [personLine]: say it as the person page does ("Matching voice in 3 meetings…"). */
  var entry: VoiceNaming.Entry? = null
    private set
  private var personLine = false

  private val titlePaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.getRobotoMedium(); textSize = Screen.dp(15f).toFloat() }
  private val subPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.getRobotoRegular(); textSize = Screen.dp(13f).toFloat() }
  private val actionPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.getRobotoMedium(); textSize = Screen.dp(14f).toFloat() }

  private var progress: ProgressComponent? = null
  private val actionRects = ArrayList<Pair<Action, RectF>>()
  private val glassShape = GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_DENSE, ColorId.filling).also {
    it.inset.set(Screen.dp(INSET_X_DP), Screen.dp(INSET_Y_DP), Screen.dp(INSET_X_DP), Screen.dp(INSET_Y_DP))
    it.shadow = true
    it.shadowBlurDp = 3f
    it.shadowDyDp = 1f
  }

  init {
    owner.addThemeInvalidateListener(this)
    isClickable = true
    // In a list with liquid glass the page's card is the background (a row filling showed square corners over its
    // rounded ones); Telegram X's row filling otherwise.
    if (inList && !Glass.on()) org.thunderdog.challegram.support.RippleSupport.setSimpleWhiteBackground(this, owner)
  }

  private val glass: Boolean get() = !inList && Glass.on()
  private val dx: Float get() = if (glass) Screen.dp(INSET_X_DP).toFloat() else 0f
  private val dy: Float get() = if (glass) Screen.dp(INSET_Y_DP).toFloat() else 0f

  fun bind(e: VoiceNaming.Entry?, personLine: Boolean = false) {
    this.personLine = personLine
    val heightBefore = heightFor(width)
    entry = e
    SusNaming.showing(this, e?.id)
    val running = e?.running() == true
    if (running && progress == null) {
      progress = ProgressComponent(UI.getContext(context), Screen.dp(9f)).also { it.setUseLargerPaint(); it.attachToView(this) }
    } else if (!running && progress != null) {
      progress?.detachFromView(this)
      progress?.performDestroy()
      progress = null
    }
    contentDescription = e?.let { describe(it) }
    if (heightFor(width) != heightBefore || (layoutParams?.height ?: 0) > 0) requestLayout()
    invalidate()
  }

  private fun ru() = SusNaming.ru()

  private fun title(e: VoiceNaming.Entry) = VoiceNaming.Words.title(e, ru())
  private fun detail(e: VoiceNaming.Entry) = if (personLine) VoiceNaming.Words.personLine(e, ru()) else VoiceNaming.Words.detail(e, ru())

  private fun actions(e: VoiceNaming.Entry): List<Action> = buildList {
    if (e.running()) return@buildList
    if (e.done() && (e.similar > 0 || e.merged > 0)) add(Action.REVIEW)
    if (SusNaming.canUndo(e)) add(Action.UNDO)
    if ((e.failed() || e.lost()) && e.path != null) add(Action.RETRY)
  }

  private fun label(a: Action) = when (a) {
    Action.REVIEW -> VoiceNaming.Words.review(ru())
    Action.UNDO -> VoiceNaming.Words.undo(ru())
    Action.RETRY -> VoiceNaming.Words.retry(ru())
    else -> ""
  }.uppercase(java.util.Locale.getDefault())

  private fun describe(e: VoiceNaming.Entry) = (listOf("naming", title(e), detail(e)) + actions(e).map { label(it) }).joinToString(" · ")

  // ------------------------------------------------------------------ layout

  /**
   * The detail's lines (up to four, the last ellipsized): whole " · " parts per line where they fit, a part longer than
   * a line (an error) broken between words. While running, one line: the step, its short form if the long one is cut.
   */
  private fun detailLines(e: VoiceNaming.Entry, avail: Float): List<String> {
    if (e.running()) {
      val full = detail(e)
      val text = if (personLine || subPaint.measureText(full) <= avail) full else VoiceNaming.Words.stepShort(e, ru())
      return listOf(TextUtils.ellipsize(text, subPaint, avail, TextUtils.TruncateAt.END).toString())
    }
    val maxLines = 4
    val lines = ArrayList<String>()
    var line = ""
    fun fits(t: String) = subPaint.measureText(t) <= avail
    for (part in detail(e).split(" · ")) {
      val joined = if (line.isEmpty()) part else "$line · $part"
      if (fits(joined)) { line = joined; continue }
      if (line.isNotEmpty() && fits(part)) { lines.add(line); line = part; continue }
      // Too long for a line of its own: break it between words.
      var cur = if (line.isEmpty()) "" else "$line ·"
      for (w in part.split(' ')) {
        val next = if (cur.isEmpty()) w else "$cur $w"
        if (fits(next) || cur.isEmpty()) cur = next else { lines.add(cur); cur = w }
      }
      line = cur
    }
    if (line.isNotEmpty()) lines.add(line)
    if (lines.size > maxLines) {
      val last = lines.subList(maxLines - 1, lines.size).joinToString(" ")
      while (lines.size > maxLines - 1) lines.removeAt(lines.size - 1)
      lines.add(last)
    }
    return lines.map { TextUtils.ellipsize(it, subPaint, avail, TextUtils.TruncateAt.END).toString() }
  }

  private fun textRight(w: Int, e: VoiceNaming.Entry): Float = w - dx - Screen.dp(if (e.running()) 16f else 48f)

  private fun heightFor(w: Int): Int {
    val e = entry ?: return 0
    val extra = 2 * dy.toInt()
    if (e.running() || w <= 0) return Screen.dp(RUNNING_DP) + extra
    val lines = detailLines(e, textRight(w, e) - Screen.dp(56f) - dx).size
    val base = Screen.dp(12f) + Screen.dp(20f) + lines * Screen.dp(18f) + Screen.dp(12f)
    return maxOf(Screen.dp(RUNNING_DP), base + if (actions(e).isNotEmpty()) Screen.dp(30f) else 0) + extra
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    setMeasuredDimension(w, if (entry == null) 0 else heightFor(w))
  }

  // ------------------------------------------------------------------ drawing

  override fun onDraw(c: Canvas) {
    val e = entry ?: return
    val w = width.toFloat()
    val h = height.toFloat()
    if (glass) {
      c.drawColor(Theme.backgroundColor())
      glassShape.shape = if (e.running()) GlassDrawable.SHAPE_CAPSULE else GlassDrawable.SHAPE_ROUND
      glassShape.radiusDp = 22f
      glassShape.setBounds(0, 0, width, height)
      glassShape.draw(c)
    } else if (!inList) {
      c.drawColor(Theme.fillingColor())
      c.drawRect(0f, h - Math.max(1, Screen.dp(.5f)), w, h, Paints.fillingPaint(Theme.separatorColor()))
    }
    val rtl = Lang.rtl()
    fun x(left: Float, width: Float = 0f) = if (rtl) w - left - width else left
    val running = e.running()
    // icon column, as the player's play button
    val top = dy + if (running) 0f else Screen.dp(12f).toFloat()
    val iconCy = if (running) (h - Screen.dp(2f)) / 2f else top + Screen.dp(19f)
    val iconCx = dx + Screen.dp(28f)
    val size = Screen.dp(24f)
    progress?.let { p ->
      val l = x(iconCx - size / 2f, size.toFloat()).toInt()
      p.setBounds(l, (iconCy - size / 2f).toInt(), l + size, (iconCy + size / 2f).toInt())
      p.draw(c)
    }
    if (!running) {
      val (icon, color) = when {
        e.done() -> R.drawable.baseline_check_circle_24 to ColorId.iconActive
        e.failed() -> R.drawable.baseline_error_24 to ColorId.iconNegative
        else -> R.drawable.baseline_info_24 to ColorId.icon
      }
      val d = Drawables.get(resources, icon)
      Drawables.draw(c, d, x(iconCx - d.minimumWidth / 2f, d.minimumWidth.toFloat()), iconCy - d.minimumHeight / 2f, Paints.getPorterDuffPaint(Theme.getColor(color)))
    }
    // texts
    val left = Screen.dp(56f) + dx
    val avail = textRight(width, e) - left
    titlePaint.color = Theme.getColor(if (e.failed()) ColorId.textNegative else ColorId.text)
    subPaint.color = Theme.textDecentColor()
    val title = TextUtils.ellipsize(title(e), titlePaint, avail, TextUtils.TruncateAt.END).toString()
    if (running) {
      val cy = (h - Screen.dp(2f)) / 2f
      c.drawText(title, x(left, titlePaint.measureText(title)), cy - Screen.dp(3f), titlePaint)
      val sub = detailLines(e, avail).first()
      c.drawText(sub, x(left, subPaint.measureText(sub)), cy + Screen.dp(16f), subPaint)
      // how far, along the bottom (as the player's seek line); not in a list row, where it read as an underline
      val line = if (inList) 0f else Screen.dp(2f).toFloat()
      val f = e.fraction().coerceIn(0f, 1f)
      // inside the capsule with glass, inside the page's card in a list (its corners are round), the bar's edge otherwise
      val inset = when { glass -> Screen.dp(INSET_X_DP + 18f).toFloat(); inList -> Screen.dp(56f).toFloat(); else -> 0f }
      val l = inset
      val r = if (inList) w - Screen.dp(16f) else w - inset
      val y = when { glass -> h - Screen.dp(INSET_Y_DP + 2.5f); inList -> h - Screen.dp(6f); else -> h }
      c.drawRect(l, y - line, r, y, Paints.fillingPaint(Theme.getColor(ColorId.seekEmpty)))
      if (rtl) c.drawRect(r - (r - l) * f, y - line, r, y, Paints.fillingPaint(Theme.getColor(ColorId.seekDone)))
      else c.drawRect(l, y - line, l + (r - l) * f, y, Paints.fillingPaint(Theme.getColor(ColorId.seekDone)))
    } else {
      var baseline = top + Screen.dp(15f)
      c.drawText(title, x(left, titlePaint.measureText(title)), baseline, titlePaint)
      baseline += Screen.dp(4f)
      for (line in detailLines(e, avail)) {
        baseline += Screen.dp(18f)
        c.drawText(line, x(left, subPaint.measureText(line)), baseline, subPaint)
      }
    }
    // buttons: close at the top right, the actions along the bottom right
    actionRects.clear()
    if (!running) {
      val close = Drawables.get(resources, R.drawable.baseline_close_24)
      val cxClose = w - dx - Screen.dp(24f)
      Drawables.draw(c, close, x(cxClose - close.minimumWidth / 2f, close.minimumWidth.toFloat()), iconCy - close.minimumHeight / 2f,
        Paints.getPorterDuffPaint(Theme.getColor(ColorId.icon)))
      actionRects.add(Action.CLOSE to rect(x(cxClose - Screen.dp(24f), Screen.dp(48f).toFloat()), iconCy - Screen.dp(24f), Screen.dp(48f).toFloat(), Screen.dp(48f).toFloat()))
      var right = w - dx - Screen.dp(8f)
      val ay = h - dy - Screen.dp(12f)
      actionPaint.color = Theme.getColor(ColorId.textNeutral)
      for (a in actions(e).reversed()) {
        val t = label(a)
        val tw = actionPaint.measureText(t)
        val l = right - tw - Screen.dp(12f)
        c.drawText(t, x(l, tw), ay, actionPaint)
        actionRects.add(a to rect(x(l - Screen.dp(12f), tw + Screen.dp(24f)), ay - Screen.dp(26f), tw + Screen.dp(24f), Screen.dp(38f).toFloat()))
        right = l - Screen.dp(12f)
      }
    }
    whereForDemo(e)
  }

  private fun rect(l: Float, t: Float, w: Float, h: Float) = RectF(l, t, l + w, t + h)

  /** Demo only: where the buttons are on screen, so the CI can press them with a real tap. */
  private var logged: String? = null
  private fun whereForDemo(e: VoiceNaming.Entry) {
    if (!me.jagajaga.suslik.settings.SusDemo.isActive) return
    val at = IntArray(2)
    getLocationOnScreen(at)
    val where = "naming bar ${e.id} ${e.status}: body=${at[0] + width / 2},${at[1] + Screen.dp(20f)} " +
      actionRects.joinToString(" ") { (a, r) -> "${a.name.lowercase()}=${at[0] + r.centerX().toInt()},${at[1] + r.centerY().toInt()}" }
    if (where != logged) {
      logged = where
      android.util.Log.i("Suslik", where)
    }
  }

  // ------------------------------------------------------------------ touch

  private var downX = 0f
  private var downY = 0f

  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(ev: MotionEvent): Boolean {
    when (ev.actionMasked) {
      MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y }
      MotionEvent.ACTION_UP -> {
        if (Math.abs(ev.x - downX) < Screen.dp(12f) && Math.abs(ev.y - downY) < Screen.dp(12f)) {
          val e = entry ?: return super.onTouchEvent(ev)
          val a = actionRects.firstOrNull { it.second.contains(ev.x, ev.y) }?.first ?: Action.OPEN
          android.util.Log.i("Suslik", "naming bar: ${a.name.lowercase()} ${e.id}")
          SusNaming.act(owner, e.id, a)
        }
      }
    }
    return super.onTouchEvent(ev)
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    entry?.let { SusNaming.showing(this, it.id) }
  }

  override fun onDetachedFromWindow() {
    super.onDetachedFromWindow()
    SusNaming.showing(this, null)
  }
}

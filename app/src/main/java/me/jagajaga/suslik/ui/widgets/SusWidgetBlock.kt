/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.widgets

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.graphics.ColorUtils
import me.jagajaga.suslik.core.Widget
import me.jagajaga.suslik.ui.glass.DeepGlass
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.ExpressiveChat
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.GlassDrawable
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.chat.MessageView
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Drawables
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A widget's glass card, drawn under the bot's bubble on the message's canvas like an interactive card (TGMessage: height,
 * draw, touch next to SusCardBlock): a title bar with the full-screen button, and below it the page's area. The live page
 * ([SusWidgetHost]) sits over that area as a child view; until it has painted, and after it has gone, the area shows its
 * last snapshot. Its height depends only on the widget and the screen, so the chat never jumps.
 */
// feature: chat.widgets
class SusWidgetBlock(private val msg: TGMessage) {
  var widget: Widget? = null
    private set
  private var gallery: me.jagajaga.suslik.ui.SusGallery? = null
  private var width = 0
  private var contentHeight = 0
  private var downX = 0f
  private var downY = 0f
  private var pressedFull = false
  private var pressedContent = false
  private val clip = Path()
  private val clipRect = RectF()

  fun isEmpty() = widget == null
  fun getWidth() = width
  fun getHeight() = if (widget == null) 0 else headerHeight() + contentHeight + (gallery?.height ?: 0)
  fun getHeaderHeight() = headerHeight()
  fun getContentHeight() = contentHeight

  fun clear() {
    widget = null
    gallery = null
    contentHeight = 0
  }

  fun set(widget: Widget, maxWidth: Int) {
    this.widget = widget
    gallery = widget.media.takeIf { it.isNotEmpty() }?.let { me.jagajaga.suslik.ui.SusGallery(it) }
    this.width = maxWidth
    contentHeight = Screen.dp(inlineHeightDp(widget.height, Screen.currentHeight() / Screen.density()).toFloat())
  }

  private fun headerHeight() = Screen.dp(HEADER_DP)

  fun draw(view: MessageView, c: Canvas, left: Int, top: Int) {
    val w = widget ?: return
    SusWidgetHost.checkTheme()
    val s = c.save()
    c.translate(left.toFloat(), top.toFloat())
    if (DeepGlass.on()) ExpressiveChat.drawRound(c, 0f, 0f, width.toFloat(), getHeight().toFloat(), Expressive.dp(RADIUS_DP), Expressive.roles().surfaceContainer)
    else { cardGlass.setBounds(0, 0, width, getHeight()); cardGlass.draw(c) }
    val h = headerHeight()
    // Title, and the full-screen button on the right.
    val iconSize = Screen.dp(22f)
    val iconRight = width - Screen.dp(11f)
    val textRight = iconRight - iconSize - Screen.dp(8f)
    val p = titlePaint()
    p.color = Theme.getColor(ColorId.text)
    val title = TextUtils.ellipsize(w.title, p, (textRight - Screen.dp(14f)).toFloat(), TextUtils.TruncateAt.END)
    c.drawText(title, 0, title.length, Screen.dp(14f).toFloat(), h / 2f - (p.ascent() + p.descent()) / 2f, p)
    val icon = Drawables.get(view.resources, R.drawable.baseline_fullscreen_24)
    val paint = Paints.getPorterDuffPaint(Theme.getColor(ColorId.icon))
    if (pressedFull) Paints.fillingPaint(ColorUtils.setAlphaComponent(Theme.getColor(ColorId.text), 0x14)).let { c.drawCircle((iconRight - iconSize / 2).toFloat(), h / 2f, Screen.dp(18f).toFloat(), it) }
    Drawables.draw(c, icon, (iconRight - iconSize).toFloat(), (h - iconSize) / 2f, paint)
    if (!DeepGlass.on()) c.drawRect(0f, (h - Screen.separatorSize()).toFloat(), width.toFloat(), h.toFloat(), Paints.fillingPaint(ColorUtils.setAlphaComponent(Theme.getColor(ColorId.separator), 0x80)))
    // The page's area.
    if (!SusWidgetHost.isLive(w.id)) drawArea(view, c, w, h)
    gallery?.draw(c, width, h + contentHeight, view.context.cacheDir) { view.invalidate() }
    c.restoreToCount(s)
  }

  private fun drawArea(view: MessageView, c: Canvas, w: Widget, top: Int) {
    val failed = SusWidgetHost.hasFailed(w.id)
    val snapshot = if (failed) null else SusWidgetHost.snapshot(view, w.id, width, contentHeight)
    if (snapshot != null) {
      val r = Screen.dp(RADIUS_DP).toFloat()
      clip.reset()
      clipRect.set(0f, top.toFloat(), width.toFloat(), (top + contentHeight).toFloat())
      clip.addRoundRect(clipRect, floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r), Path.Direction.CW)
      val s = c.save()
      c.clipPath(clip)
      c.drawBitmap(snapshot, 0f, top.toFloat(), null)
      c.restoreToCount(s)
      return
    }
    val p = hintPaint()
    p.color = Theme.getColor(ColorId.textLight)
    val text = if (failed) "The widget stopped. Tap to start it again." else "Starting…"
    val t = TextUtils.ellipsize(text, p, (width - Screen.dp(28f)).toFloat(), TextUtils.TruncateAt.END)
    c.drawText(t, 0, t.length, (width - p.measureText(t, 0, t.length)) / 2f, top + contentHeight / 2f - (p.ascent() + p.descent()) / 2f, p)
  }

  fun onTouchEvent(view: View, e: MotionEvent, left: Int, top: Int): Boolean {
    if (widget == null) return false
    val x = e.x - left
    val y = e.y - top
    val inside = x >= 0 && x < width && y >= 0 && y < getHeight()
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        pressedFull = inside && y < headerHeight() && x > width - Screen.dp(52f)
        pressedContent = inside && y >= headerHeight()
        if (pressedFull) android.util.Log.i("SusWidget", "card button down")
        downX = e.x
        downY = e.y
        if (pressedFull) view.invalidate()
        return pressedFull || pressedContent
      }
      MotionEvent.ACTION_MOVE -> {
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        if (abs(e.x - downX) > slop || abs(e.y - downY) > slop) cancel(view) // A drag on a snapshot scrolls the chat.
        return pressedFull || pressedContent
      }
      MotionEvent.ACTION_UP -> {
        val full = pressedFull
        val content = pressedContent
        cancel(view)
        if (full) { SusWidgetHost.openFull(view, msg); return true }
        if (content && y >= headerHeight() + contentHeight) {
          val strip = gallery ?: return false
          val index = strip.targets(width).indexOfFirst { it.contains(x, y - headerHeight() - contentHeight) }
          if (index >= 0) msg.controller()?.let { strip.open(it, index) }
          return true
        }
        if (content) { SusWidgetHost.tapped(view, msg); return true }
      }
      MotionEvent.ACTION_CANCEL -> cancel(view)
    }
    return false
  }

  private fun cancel(view: View) {
    if (pressedFull) view.invalidate()
    pressedFull = false
    pressedContent = false
  }

  companion object {
    /** The frame's corners: a card's. */
    val RADIUS_DP: Float get() = Expressive.CARD_RADIUS
    const val HEADER_DP = 42f
    const val DEFAULT_HEIGHT_DP = 420
    const val MIN_HEIGHT_DP = 120

    /** Never so tall that no part of the chat is left to grab and scroll: a drag on the live page stays in the page. */
    @JvmStatic fun inlineHeightDp(preferred: Int, screenHeightDp: Float): Int {
      val cap = (screenHeightDp * 0.62f).roundToInt()
      return min(if (preferred > 0) preferred else DEFAULT_HEIGHT_DP, cap).coerceAtLeast(MIN_HEIGHT_DP)
    }

    private val cardGlass = GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_DENSE, ColorId.filling, 0f, 20f)
    private var titleP: TextPaint? = null
    private var hintP: TextPaint? = null
    private fun titlePaint() = titleP ?: TextPaint(TextPaint.ANTI_ALIAS_FLAG).also { it.typeface = Fonts.getRobotoMedium(); it.textSize = Screen.dp(15f).toFloat(); titleP = it }
    private fun hintPaint() = hintP ?: TextPaint(TextPaint.ANTI_ALIAS_FLAG).also { it.typeface = Fonts.getRobotoRegular(); it.textSize = Screen.dp(14f).toFloat(); hintP = it }
  }
}

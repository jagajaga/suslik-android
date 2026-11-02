/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.R
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Drawables
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen
import java.util.Locale

/**
 * The recording's player above the transcript, like Telegram X's audio bar: play/pause, title, "9:21 of 25:18",
 * speed (1× / 1.5× / 2×) and a seek line along the bottom that can be tapped or dragged.
 */
@SuppressLint("ViewConstructor")
class SusPlayerBar(context: Context, private val owner: SusRecordingController) : View(context) {
  companion object {
    const val HEIGHT_DP = 58f
    /** The glass capsule's inset from the bar's edges. */
    const val INSET_X_DP = 10f
    const val INSET_Y_DP = 5f
  }

  private var title = ""
  private var playing = false
  private var position = 0.0
  private var length = 0.0
  private var speed = 1f
  private var dragging = false

  private val titlePaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.getRobotoMedium(); textSize = Screen.dp(15f).toFloat() }
  private val subPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.getRobotoRegular(); textSize = Screen.dp(13f).toFloat() }
  private val speedPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.getRobotoMedium(); textSize = Screen.dp(14f).toFloat() }

  init {
    owner.addThemeInvalidateListener(this)
  }

  private val capsule = me.jagajaga.suslik.ui.glass.GlassDrawable(me.jagajaga.suslik.ui.glass.GlassDrawable.SHAPE_CAPSULE,
    me.jagajaga.suslik.ui.glass.Glass.STYLE_DENSE, ColorId.filling).also {
    it.inset.set(Screen.dp(INSET_X_DP), Screen.dp(INSET_Y_DP), Screen.dp(INSET_X_DP), Screen.dp(INSET_Y_DP))
    it.shadow = true
    it.shadowBlurDp = 3f // fades out inside the inset
    it.shadowDyDp = 1f
  }

  fun set(title: String, playing: Boolean, position: Double, length: Double, speed: Float) {
    this.title = title
    this.playing = playing
    if (!dragging) this.position = position
    this.length = length
    this.speed = speed
    invalidate()
  }

  private fun speedText(): String = (if (speed == speed.toInt().toFloat()) speed.toInt().toString() else String.format(Locale.US, "%.1f", speed)) + "×"

  override fun onDraw(c: Canvas) {
    val w = width.toFloat()
    val h = height.toFloat()
    val glass = me.jagajaga.suslik.ui.glass.Glass.on()
    if (glass) {
      // liquid (design/mockups/liquid): a glass capsule on the page, under the glass tab strip
      c.drawColor(Theme.backgroundColor())
      capsule.setBounds(0, 0, width, height)
      capsule.draw(c)
    } else {
      c.drawColor(Theme.fillingColor())
    }
    val active = Theme.getColor(ColorId.iconActive)
    // play / pause
    val icon = Drawables.get(resources, if (playing) R.drawable.baseline_pause_24 else R.drawable.baseline_play_arrow_36_white)
    val size = Screen.dp(24f).toFloat()
    val dx = if (glass) Screen.dp(INSET_X_DP).toFloat() else 0f // content inside the capsule's rounded ends
    val cx = Screen.dp(28f) + dx
    val cy = (h - Screen.dp(2f)) / 2f
    c.save()
    c.translate(cx - size / 2f, cy - size / 2f)
    c.scale(size / icon.minimumWidth, size / icon.minimumHeight)
    Drawables.draw(c, icon, 0f, 0f, Paints.getPorterDuffPaint(active))
    c.restore()
    // speed
    val sp = speedText()
    speedPaint.color = active
    val spW = speedPaint.measureText(sp)
    c.drawText(sp, w - Screen.dp(16f) - dx - spW, cy + Screen.dp(5f), speedPaint)
    // texts
    val left = Screen.dp(56f) + dx
    val avail = w - left - spW - Screen.dp(32f) - dx
    titlePaint.color = Theme.textAccentColor()
    subPaint.color = Theme.textDecentColor()
    c.drawText(TextUtils.ellipsize(title, titlePaint, avail, TextUtils.TruncateAt.END).toString(), left, cy - Screen.dp(3f), titlePaint)
    c.drawText(tr("%s of %s", "%s из %s").format(MeetingData.length(position), MeetingData.length(length)), left, cy + Screen.dp(16f), subPaint)
    // seek line (inside the capsule, along its bottom, with glass)
    val line = Screen.dp(2f).toFloat()
    val f = if (length > 0) (position / length).toFloat().coerceIn(0f, 1f) else 0f
    if (glass) {
      val l = Screen.dp(INSET_X_DP + 18f).toFloat(); val r = w - Screen.dp(INSET_X_DP + 18f)
      val y = h - Screen.dp(INSET_Y_DP + 2.5f)
      c.drawRect(l, y - line, r, y, Paints.fillingPaint(Theme.getColor(ColorId.seekEmpty)))
      c.drawRect(l, y - line, l + (r - l) * f, y, Paints.fillingPaint(Theme.getColor(ColorId.seekDone)))
    } else {
      c.drawRect(0f, h - line, w, h, Paints.fillingPaint(Theme.getColor(ColorId.seekEmpty)))
      c.drawRect(0f, h - line, w * f, h, Paints.fillingPaint(Theme.getColor(ColorId.seekDone)))
    }
  }

  private var downX = 0f
  private var downY = 0f

  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(e: MotionEvent): Boolean {
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        downX = e.x
        downY = e.y
        dragging = e.y > height - Screen.dp(16f)
        if (dragging) seekTo(e.x)
        return true
      }
      MotionEvent.ACTION_MOVE -> if (dragging) seekTo(e.x) else if (Math.abs(e.x - downX) > Screen.dp(12f) && e.y > height / 2f) dragging = true
      MotionEvent.ACTION_UP -> {
        if (dragging) {
          dragging = false
          owner.player?.seek(position)
        } else if (Math.abs(e.x - downX) < Screen.dp(12f)) {
          if (e.x > width - Screen.dp(64f)) owner.player?.nextSpeed() else owner.togglePlay()
        }
        return true
      }
      MotionEvent.ACTION_CANCEL -> dragging = false
    }
    return true
  }

  private fun seekTo(x: Float) {
    val pad = if (me.jagajaga.suslik.ui.glass.Glass.on()) Screen.dp(INSET_X_DP + 18f).toFloat() else 0f // the line inside the capsule
    position = ((x - pad) / (width - 2 * pad)).coerceIn(0f, 1f) * length
    invalidate()
  }
}

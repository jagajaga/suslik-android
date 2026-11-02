/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.FrameMetrics
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.core.graphics.ColorUtils
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import java.util.Random

/**
 * Suslik's "liquid glass" (design/mockups/liquid): the one place that decides whether glass is drawn and how it looks.
 * Every glass surface is a [GlassDrawable] (fill, specular sheen, rim light, dithered shadow, noise) and every blur
 * comes from [GlassBackdrop]; `scripts/check-native.sh` fails when Suslik or Telegram X code builds its own.
 *
 * Glass is off (Telegram X's opaque look, drawn by the same components) when the user turns off Settings → Interface →
 * Liquid glass, in battery saver, on a low-RAM phone, and when frames are slow ([watchFrames]).
 */
object Glass {
  private const val TAG = "SusGlass"
  private const val PREFS = "suslik_glass"

  /** Surfaces, from the mockups' CSS: `--glass`, `--glass2`, `--thumb`, `.tint`, `.oncover`. */
  const val STYLE_BAR = 0       // round header buttons, pills on a bar
  const val STYLE_DENSE = 1     // tab strips, composer, floating bars: more opaque, text sits on them
  const val STYLE_TINT = 2      // the accent-coloured FAB / mic / play
  const val STYLE_COVER = 3     // white glass over a coloured cover (recording, person)
  const val STYLE_THUMB = 4     // the selected tab / drawer item
  const val STYLE_PANEL = 5     // the drawer panel over its blurred snapshot

  /** Floating sheets (option sheets, Suslik's bottom sheets, alerts): corner radius and the gap to the screen edges. */
  const val SHEET_RADIUS_DP = 26f
  const val SHEET_MARGIN_DP = 8f

  private var prefEnabled: Boolean? = null
  private var powerSave = false
  private var lowRam = false
  private var keepOnSlowFrames = false
  private var initialized = false

  /** Whether glass is drawn now. Cheap: called from draw(). */
  @JvmStatic fun on(): Boolean {
    if (!initialized) init()
    return enabledSetting() && !powerSave && !lowRam
  }

  /** Why glass is off right now (for the Interface row's subtitle and the log), or null when it is on. */
  @JvmStatic fun offReason(): String? {
    if (!initialized) init()
    return when {
      !enabledSetting() -> null
      powerSave -> tr("Off in battery saver", "Выключено в режиме энергосбережения")
      lowRam -> tr("Off on this phone (low memory)", "Выключено на этом телефоне (мало памяти)")
      else -> liveBarNote()
    }
  }

  /** Why the frosted bar is paused (Settings → Interface), or null when it runs. */
  @JvmStatic fun liveBarNote(): String? {
    if (!liveBarPaused()) return null
    val at = prefs().getLong("live_failed_at", 0L)
    val day = if (at > 0) java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(at)) else "?"
    return tr("Frosted bar paused: the app stopped responding on $day. It comes back by itself after the next normal start.",
      "Матовая панель приостановлена: приложение зависло $day. Она вернётся сама после следующего нормального запуска.")
  }

  @JvmStatic fun enabledSetting(): Boolean =
    prefEnabled ?: UI.getContext().applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", true).also { prefEnabled = it }

  @JvmStatic fun setEnabled(enabled: Boolean) {
    prefEnabled = enabled
    UI.getContext().applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply()
    if (enabled) clearLiveBarFailure()
    refreshAll()
  }

  /** The emulator captures and the publish gate: the frosted bar is never paused (the frame times are still logged). */
  @JvmStatic fun keepOnSlowFrames() {
    keepOnSlowFrames = true
    prefs().edit().putBoolean("keep", true).commit()
    clearLiveBarFailure()
    refreshAll()
  }

  @JvmStatic fun title(): String = tr("Liquid glass", "Жидкое стекло")

  private fun tr(en: String, ru: String) = if (java.util.Locale.getDefault().language == "ru") ru else en

  private fun init() {
    initialized = true
    val ctx = UI.getContext().applicationContext
    val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    powerSave = pm.isPowerSaveMode
    lowRam = (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isLowRamDevice
    ctx.registerReceiver(object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) {
        val now = pm.isPowerSaveMode
        if (now != powerSave) {
          powerSave = now
          Log.i(TAG, "battery saver ${if (now) "on: glass off" else "off: glass on"}")
          refreshAll()
        }
      }
    }, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), Context.RECEIVER_NOT_EXPORTED)
    if (lowRam) Log.i(TAG, "low-RAM phone: glass off")
  }

  // ---------------------------------------------------------------- refresh

  private val activities = java.util.WeakHashMap<Activity, Boolean>()

  /** Redraws every view and re-reads every outline (glass buttons have no system shadow; opaque ones do). */
  @JvmStatic fun refreshAll() {
    UI.post {
      for (a in activities.keys.toList()) refresh(a.window?.decorView)
    }
  }

  private fun refresh(v: View?) {
    v ?: return
    v.invalidateOutline()
    v.background?.invalidateSelf()
    v.invalidate()
    if (v is ViewGroup) for (i in 0 until v.childCount) refresh(v.getChildAt(i))
  }

  // ---------------------------------------------------------------- frame time

  private val frameTimes = LongArray(240)
  private var frameCount = 0
  private var watchStart = 0L
  private val handler by lazy { Handler(Looper.getMainLooper()) }

  /**
   * Watches the activity's frame times and logs the 50th / 95th percentile of every 240 drawn frames. It never turns
   * glass off: on the owner's 120 Hz phone ordinary scrolling is over twice the frame interval now and then, and that
   * switched every glass surface off for the rest of the run (0.29.1.46714). Only a real hang pauses anything
   * ([watchMainThread]: the frosted bar).
   */
  @JvmStatic fun watchFrames(activity: Activity) {
    if (!initialized) init()
    activities[activity] = true
    watchMainThread()
    watchNormalStart()
    watchStart = android.os.SystemClock.uptimeMillis()
    val refresh = activity.display?.refreshRate ?: 60f
    val budgetNs = (2_000_000_000.0 / refresh).toLong()
    activity.window.addOnFrameMetricsAvailableListener({ _: Window, m: FrameMetrics, _: Int ->
      if (m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@addOnFrameMetricsAvailableListener
      if (android.os.SystemClock.uptimeMillis() - watchStart < WARMUP_MS) return@addOnFrameMetricsAvailableListener
      frameTimes[frameCount % frameTimes.size] = m.getMetric(FrameMetrics.TOTAL_DURATION)
      frameCount++
      if (frameCount % frameTimes.size == 0) {
        val sorted = frameTimes.copyOf().also { it.sort() }
        val p95 = sorted[(sorted.size * 95) / 100]
        val p50 = sorted[sorted.size / 2]
        Log.i(TAG, "frames p50 ${p50 / 100_000 / 10f} ms, p95 ${p95 / 100_000 / 10f} ms (2 frames = ${budgetNs / 100_000 / 10f} ms), glass ${if (on()) "on" else "off"}, frosted bar ${if (liveBarOn()) "on" else "paused"}")
      }
    }, handler)
  }

  private const val WARMUP_MS = 8000L

  /**
   * Whether the frosted bar (GlassLiveBlur, the only live blur) may run: glass on, and the app has not hung since the
   * last normal start. A hang ([watchMainThread]: the main thread blocked past GlassHangRule.HANG_MS, as in 0.29.1.46563) pauses it
   * for the rest of that run and the next start; a start that then runs normally for [NORMAL_START_MS] brings it back
   * from the start after. Nothing else turns it off: not a slow first frame (a cold start after an update), not frame
   * times. The Interface switch (off and on) and the captures' glass-keep link clear a pause at once.
   */
  @JvmStatic fun liveBarOn(): Boolean = on() && !liveBarPaused()

  private var liveBarFailed: Boolean? = null

  private fun liveBarPaused(): Boolean {
    val failed = liveBarFailed ?: prefs().getBoolean("live_failed", false).also { liveBarFailed = it }
    return failed && !keptOn()
  }

  private fun prefs() = UI.getContext().applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  /** The demo's glass-keep link (captures, the publish gate): the frosted bar is never paused. */
  private fun keptOn(): Boolean = keepOnSlowFrames || prefs().getBoolean("keep", false)

  private fun clearLiveBarFailure() {
    liveBarFailed = false
    prefs().edit().putBoolean("live_failed", false).apply()
  }

  private fun onHang(blockedMs: Long) {
    if (keptOn() || liveBarFailed == true) return
    Log.w(TAG, "main thread blocked $blockedMs ms: frosted bar paused until a normal start")
    liveBarFailed = true
    prefs().edit().putBoolean("live_failed", true).putLong("live_failed_at", System.currentTimeMillis()).commit()
    refreshAll()
  }

  /**
   * A start after a pause that runs [NORMAL_START_MS] without a hang clears the pause: the frosted bar is back from the
   * next start (this run keeps the opaque bar, so nothing changes under the user's finger).
   */
  private fun watchNormalStart() {
    if (normalStartWatched) return
    normalStartWatched = true
    if (!prefs().getBoolean("live_failed", false)) return
    handler.postDelayed({
      if (hangsThisRun == 0) {
        Log.i(TAG, "normal start: the frosted bar comes back from the next start")
        prefs().edit().putBoolean("live_failed", false).apply()
      }
    }, NORMAL_START_MS)
  }

  private var normalStartWatched = false
  @Volatile private var hangsThisRun = 0

  private const val NORMAL_START_MS = 20_000L

  /** Demo (captures): the state after a hang, to see the Interface page's note; glass-keep undoes it. */
  @JvmStatic fun demoPause() {
    keepOnSlowFrames = false
    liveBarFailed = true
    prefs().edit().putBoolean("keep", false).putBoolean("live_failed", true).putLong("live_failed_at", System.currentTimeMillis()).commit()
    refreshAll()
  }

  /** Logs the main thread's stack when it is blocked for 3 s (a hang shows where it is, not only "ANR"). */
  @JvmStatic fun watchMainThread() {
    if (watchdog) return
    watchdog = true
    val main = Looper.getMainLooper().thread
    val beat = java.util.concurrent.atomic.AtomicLong(android.os.SystemClock.uptimeMillis())
    Thread({
      var reported = 0L
      var hungAt = 0L
      while (true) {
        handler.post { beat.set(android.os.SystemClock.uptimeMillis()) }
        Thread.sleep(1000)
        val late = android.os.SystemClock.uptimeMillis() - beat.get()
        if (late > 3000 && reported != beat.get()) {
          reported = beat.get()
          Log.w(TAG, "main thread blocked ${late} ms:\n" + main.stackTrace.take(40).joinToString("\n") { "  at $it" })
        }
        if (GlassHangRule.isHang(late, android.os.SystemClock.uptimeMillis() - processStart) && hungAt != beat.get()) {
          hungAt = beat.get()
          hangsThisRun++
          onHang(late)
        }
      }
    }, "SusGlassWatchdog").also { it.isDaemon = true }.start()
  }

  private var watchdog = false
  private val processStart = android.os.Process.getStartUptimeMillis()

  // ---------------------------------------------------------------- palette

  /** The colours of one glass surface for the current theme. */
  class Palette(@JvmField val fill: Int, @JvmField val rim: Int, @JvmField val rim2: Int, @JvmField val sheen: Int, @JvmField val shadow: Int)

  @JvmStatic fun palette(style: Int, tint: Int = 0): Palette {
    val dark = Theme.isDark()
    val filling = Theme.fillingColor()
    return when (style) {
      STYLE_TINT -> Palette(ColorUtils.setAlphaComponent(tint, if (dark) 0xC7 else 0xD1), Color.argb(0x8C, 255, 255, 255),
        Color.argb(0x1F, 0, 0, 0), Color.argb(0x50, 255, 255, 255), ColorUtils.setAlphaComponent(tint, 0x59))
      STYLE_COVER -> Palette(Color.argb(0x42, 255, 255, 255), Color.argb(0x8C, 255, 255, 255), Color.argb(0x1A, 0, 0, 0),
        Color.argb(0x59, 255, 255, 255), Color.argb(0x2E, 0, 0, 0))
      STYLE_THUMB -> if (dark) Palette(Color.argb(0x29, 255, 255, 255), Color.argb(0x38, 255, 255, 255), Color.argb(0x12, 255, 255, 255),
        Color.argb(0x14, 255, 255, 255), Color.argb(0x61, 0, 0, 0))
        else Palette(Color.argb(0xF2, 255, 255, 255), Color.argb(0xF2, 255, 255, 255), Color.argb(0x12, 0, 0, 0),
        Color.argb(0x00, 255, 255, 255), Color.argb(0x29, 30, 50, 80))
      else -> {
        val a = when (style) { STYLE_DENSE -> if (dark) 0xBD else 0xC2; STYLE_PANEL -> if (dark) 0xA8 else 0x8F; else -> if (dark) 0x8C else 0x94 }
        val base = if (dark) ColorUtils.blendARGB(filling, Color.WHITE, .03f) else filling
        if (dark) Palette(ColorUtils.setAlphaComponent(base, a), Color.argb(0x38, 255, 255, 255), Color.argb(0x12, 255, 255, 255),
          Color.argb(0x21, 255, 255, 255), Color.argb(0x61, 0, 0, 0))
        else Palette(ColorUtils.setAlphaComponent(base, a), Color.argb(0xF2, 255, 255, 255), Color.argb(0x12, 0, 0, 0),
          Color.argb(0x8C, 255, 255, 255), Color.argb(0x29, 30, 50, 80))
      }
    }
  }

  /** The style a Telegram X circle button of [colorId] becomes: accent colours tint, light ones are plain glass. */
  @JvmStatic fun circleStyle(colorId: Int): Int {
    val c = Theme.getColor(colorId)
    val f = Theme.fillingColor()
    val diff = Math.abs(ColorUtils.calculateLuminance(c) - ColorUtils.calculateLuminance(f))
    return if (diff < .12) STYLE_DENSE else STYLE_TINT
  }

  // ---------------------------------------------------------------- noise

  private var noise: Bitmap? = null

  /**
   * Fine zero-mean grain over every glass surface and blur, 64 px tile: each pixel nudges what is under it by up to
   * about ±3 levels, so 8-bit gradients (sheen, blurred backdrop, shadows) dissolve into grain instead of rings.
   */
  @JvmStatic fun noisePaint(): Paint {
    val p = noisePaint
    if (p.shader == null) {
      val size = 64
      val bmp = noise ?: Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { b ->
        val r = Random(55L)
        val px = IntArray(size * size)
        for (i in px.indices) {
          val g = (r.nextFloat() + r.nextFloat()) - 1f // triangular, zero-mean
          val a = (Math.abs(g) * 16f).toInt().coerceIn(0, 255)
          px[i] = if (g >= 0) Color.argb(a, 255, 255, 255) else Color.argb(a, 0, 0, 0)
        }
        b.setPixels(px, 0, size, 0, 0, size, size)
        noise = b
      }
      p.shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
    return p
  }

  private val noisePaint = Paint(Paint.ANTI_ALIAS_FLAG)

  @JvmStatic fun dp(v: Float): Float = Screen.dp(v).toFloat()

  /**
   * How much glass over [background] is white "cover" glass: 1 over a coloured surface (a recording's cover, Blue's
   * blue bar), 0 over one close to the theme's filling (Night Blue's bar), in between while a header changes colour.
   */
  @JvmStatic fun coverFactor(background: Int): Float {
    val f = Theme.fillingColor()
    val d = (Math.abs(Color.red(background) - Color.red(f)) + Math.abs(Color.green(background) - Color.green(f)) + Math.abs(Color.blue(background) - Color.blue(f))) / (3f * 255f)
    return ((d - .08f) / .1f).coerceIn(0f, 1f)
  }

  /** The first [GlassDrawable] of a view's background (directly or inside its ripple), or null. */
  @JvmStatic fun glassOf(d: android.graphics.drawable.Drawable?): GlassDrawable? = when (d) {
    is GlassDrawable -> d
    is android.graphics.drawable.LayerDrawable -> (0 until d.numberOfLayers).firstNotNullOfOrNull { glassOf(d.getDrawable(it)) }
    else -> null
  }

  /** Telegram X's elevation shadow of a button: none under glass (it draws its own, dithered), full when opaque. */
  @JvmStatic fun outlineAlpha(v: View): Float = if (on() && glassOf(v.background) != null) 0f else 1f

  /** Draws the shadow of a view's glass background (see [GlassDrawable.shadowByHost]); call before super.draw(). */
  @JvmStatic fun drawBackgroundShadow(c: android.graphics.Canvas, v: View) {
    val g = glassOf(v.background) ?: return
    if (!g.shadowByHost) return
    g.setBounds(0, 0, v.width, v.height)
    g.drawShadow(c)
  }

  /** Lets a glass view's shadow reach past its bounds (its parent stops clipping children). */
  @JvmStatic fun unclipParent(v: View) {
    (v.parent as? ViewGroup)?.clipChildren = false
  }

  @JvmStatic fun accent(): Int = Theme.getColor(ColorId.iconActive)

  private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.isDither = true }
  private var coverKey = 0L

  /**
   * The light on a coloured cover (recording, person: the mockups' `radial-gradient(120% 90% at 78% 0%, #fff4, 0 60%)`
   * and a faint darkening towards the bottom so white text stays readable), with the grain over it so it does not band.
   */
  @JvmStatic fun drawCoverHighlight(c: android.graphics.Canvas, l: Int, t: Int, r: Int, b: Int, alpha: Float) {
    if (alpha <= 0f || r <= l || b <= t) return
    val w = (r - l).toFloat(); val h = (b - t).toFloat()
    val key = (w.toLong() shl 20) xor h.toLong()
    if (key != coverKey || coverPaint.shader == null) {
      coverKey = key
      val light = android.graphics.RadialGradient(0f, 0f, 1f, intArrayOf(Color.argb(0x4D, 255, 255, 255), Color.argb(0x1A, 255, 255, 255), Color.argb(0, 255, 255, 255)),
        floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
      val m = android.graphics.Matrix()
      m.setScale(w * 1.2f, h * .95f)
      m.postTranslate(l + w * .78f, t.toFloat())
      light.setLocalMatrix(m)
      val shade = android.graphics.LinearGradient(0f, t + h * .55f, 0f, b.toFloat(), Color.argb(0, 0, 0, 0), Color.argb(0x24, 0, 0, 0), Shader.TileMode.CLAMP)
      coverPaint.shader = android.graphics.ComposeShader(light, shade, android.graphics.PorterDuff.Mode.SRC_OVER)
    }
    coverPaint.alpha = (255 * alpha).toInt()
    c.drawRect(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), coverPaint)
    val noise = noisePaint()
    noise.alpha = (255 * alpha).toInt()
    c.drawRect(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), noise)
  }

  private val pill by lazy { GlassDrawable(GlassDrawable.SHAPE_CAPSULE, STYLE_DENSE, ColorId.filling) }

  /**
   * A glass pill drawn straight on a canvas (a chat's date pills and its "Unread messages" chip, which Telegram X
   * paints itself rather than as views), [alpha] 0..1. No drop shadow: these fade in and out every frame and a shadow
   * is built once per size and alpha. Drawn at the origin, so its gradients are made once per size, not per position.
   */
  @JvmStatic fun drawPill(c: android.graphics.Canvas, rect: android.graphics.RectF, alpha: Float) {
    if (alpha <= 0f) return
    val s = c.save()
    c.translate(rect.left, rect.top)
    pill.setBounds(0, 0, Math.round(rect.width()), Math.round(rect.height()))
    pill.alphaFactor = alpha
    pill.draw(c)
    c.restoreToCount(s)
  }

  private val pathPaint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.isDither = true }

  /**
   * Glass on a free shape (a tooltip with its arrow): [fill] a little translucent, grain, and a rim light along the
   * top of [bounds]. Same materials as [GlassDrawable], for shapes that are not a rounded rectangle.
   */
  @JvmStatic fun drawPath(c: android.graphics.Canvas, path: android.graphics.Path, bounds: android.graphics.RectF, fill: Int, alpha: Float) {
    pathPaint.shader = null
    pathPaint.style = Paint.Style.FILL
    pathPaint.color = ColorUtils.setAlphaComponent(fill, (Color.alpha(fill) * .88f * alpha).toInt())
    c.drawPath(path, pathPaint)
    val noise = noisePaint()
    noise.alpha = (255 * alpha).toInt()
    c.drawPath(path, noise)
    pathPaint.style = Paint.Style.STROKE
    pathPaint.strokeWidth = Math.max(1f, dp(1f))
    pathPaint.shader = android.graphics.LinearGradient(0f, bounds.top, 0f, bounds.bottom, intArrayOf(Color.argb((0x59 * alpha).toInt(), 255, 255, 255), Color.argb((0x12 * alpha).toInt(), 255, 255, 255)),
      null, Shader.TileMode.CLAMP)
    c.drawPath(path, pathPaint)
    pathPaint.shader = null
    pathPaint.style = Paint.Style.FILL
  }
}

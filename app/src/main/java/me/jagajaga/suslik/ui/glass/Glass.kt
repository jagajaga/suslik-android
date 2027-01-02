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
 * Every glass surface is a [GlassDrawable] (fill, specular sheen, rim light, dithered shadow; no grain overlay) and every blur
 * comes from [GlassBackdrop]; `scripts/check-native.sh` fails when Suslik or Telegram X code builds its own.
 *
 * Glass is off (Telegram X's opaque look, drawn by the same components) when the user turns off Settings → Interface →
 * Liquid glass, in battery saver, on a low-RAM phone, and when frames are slow ([watchFrames]).
 */
// feature: look.glass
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
  const val STYLE_MEDIA = 6     // dark glass over a photo or video (the media viewer), whatever the app's theme
  const val STYLE_CARD = 7      // a lifted card in a chat (interactive cards): one luminance step above the wallpaper

  /** Floating sheets (option sheets, Suslik's bottom sheets, alerts): corner radius and the gap to the screen edges. */
  @JvmStatic val SHEET_RADIUS_DP: Float get() = if (Expressive.oneUi()) 28f else 24f
  const val SHEET_MARGIN_DP = 8f

  private var prefEnabled: Boolean? = null
  private var powerSave = false
  private var lowRam = false
  private var keepOnSlowFrames = false
  private var initialized = false

  /** Whether glass is drawn now. Cheap: called from draw(). */
  @JvmStatic fun on(): Boolean {
    if (!initialized) init()
    // The flat look costs nothing to draw: battery saver and a low-RAM phone keep it.
    return DeepGlass.on() || enabledSetting() && !powerSave && !lowRam
  }

  /** Whether surfaces blur what is under them (never in the flat look: they are opaque). */
  @JvmStatic fun blurs(): Boolean = on() && !DeepGlass.on()

  /** Whether One UI's bottom bar may blur ([ExpressiveFrost]): not in battery saver, on a low-RAM phone or after a hang. */
  @JvmStatic fun blurAllowed(): Boolean {
    if (!initialized) init()
    return !powerSave && !lowRam && !liveBarPaused()
  }

  /** Why glass is off right now (for the Interface row's subtitle and the log), or null when it is on. */
  @JvmStatic fun offReason(): String? {
    if (!initialized) init()
    return when {
      !enabledSetting() -> null
      powerSave -> "Off in battery saver"
      lowRam -> "Off on this phone (low memory)"
      else -> liveBarNote()
    }
  }

  /** Why the frosted bar is paused (Settings → Interface), or null when it runs. */
  @JvmStatic fun liveBarNote(): String? {
    if (!liveBarPaused()) return null
    val at = prefs().getLong("live_failed_at", 0L)
    val day = if (at > 0) me.jagajaga.suslik.core.When.`when`(at / 1000L) else "?"
    return "Frosted bar paused: the app stopped responding on $day. It comes back by itself after the next normal start."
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

  @JvmStatic fun title(): String = "Liquid glass"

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

  internal fun refresh(v: View?) {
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
    GlassWallpaper.prewarm()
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
  @JvmStatic fun liveBarOn(): Boolean = on() && !DeepGlass.on() && !liveBarPaused()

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
  class Palette(@JvmField val fill: Int, @JvmField val rim: Int, @JvmField val rim2: Int, @JvmField val sheen: Int, @JvmField val shadow: Int,
    /** Deep glass: the same surface where it cannot be see-through (content scrolling under it with no blur); 0 = [fill] made denser. */
    @JvmField val dense: Int = 0)

  /** The flat look's surfaces: opaque, no rim, no sheen; a soft shadow only where the drawable asks for one. */
  private fun deepPalette(f: DeepGlass.Family, style: Int, tint: Int): Palette? = when (style) {
    STYLE_BAR -> if (Expressive.oneUi()) Expressive.roles().outlineVariant.let { Palette(f.pill, it, it, 0, if (Expressive.isDark()) 0 else 0x1F0A0E1E, f.pill) } else Palette(f.pill, 0, 0, 0, 0, f.pill)
    STYLE_DENSE -> Palette(f.opaqueDense, 0, 0, 0, f.pillShadow, f.opaqueDense)
    STYLE_PANEL -> Palette(Expressive.roles().surfaceContainerLow, 0, 0, 0, f.bigShadow)
    STYLE_CARD -> Palette(f.card, 0, 0, 0, 0, f.card)
    STYLE_THUMB -> Palette(Expressive.roles().secondaryContainer, 0, 0, 0, 0)
    // A button on a cover of one tone: a lighter step of the same tone.
    STYLE_COVER -> if (Expressive.oneUi()) deepPalette(f, STYLE_BAR, tint) else Palette(if (Expressive.isDark()) 0x2BFFFFFF else 0x99FFFFFF.toInt(), 0, 0, 0, 0)
    STYLE_TINT -> Palette(ColorUtils.setAlphaComponent(tint, 255), 0, 0, 0, f.accentShadow)
    else -> null
  }

  @JvmStatic fun palette(style: Int, tint: Int = 0): Palette {
    DeepGlass.family()?.let { f -> deepPalette(f, style, tint)?.let { return it } }
    val dark = Theme.isDark()
    val filling = Theme.fillingColor()
    return when (style) {
      STYLE_TINT -> Palette(ColorUtils.setAlphaComponent(tint, if (dark) 0xC7 else 0xD1), Color.argb(0x8C, 255, 255, 255),
        Color.argb(0x1F, 0, 0, 0), Color.argb(0x50, 255, 255, 255), ColorUtils.setAlphaComponent(tint, 0x59))
      STYLE_MEDIA -> Palette(Color.argb(0x99, 16, 20, 26), Color.argb(0x33, 255, 255, 255), Color.argb(0x10, 255, 255, 255),
        Color.argb(0x14, 255, 255, 255), Color.argb(0x40, 0, 0, 0))
      STYLE_COVER -> Palette(Color.argb(0x42, 255, 255, 255), Color.argb(0x8C, 255, 255, 255), Color.argb(0x1A, 0, 0, 0),
        Color.argb(0x59, 255, 255, 255), Color.argb(0x2E, 0, 0, 0))
      STYLE_THUMB -> if (dark) Palette(Color.argb(0x29, 255, 255, 255), Color.argb(0x38, 255, 255, 255), Color.argb(0x12, 255, 255, 255),
        Color.argb(0x14, 255, 255, 255), Color.argb(0x40, 0, 0, 0))
        else Palette(Color.argb(0xF2, 255, 255, 255), Color.argb(0xF2, 255, 255, 255), Color.argb(0x12, 0, 0, 0),
        Color.argb(0x00, 255, 255, 255), Color.argb(0x29, 30, 50, 80))
      else -> {
        // Clear glass (design/mockups/liquid CSS --glass / --glass2): in the dark themes a cool translucent tint of the
        // theme (its filling leaning to the accent's blue), in the light ones near-white at low alpha; the blurred
        // content shows through. Dense surfaces (text on them) stay opaque enough for 4.5:1 over busy content.
        val a = when (style) { STYLE_DENSE -> if (dark) 0xB3 else 0xB8; STYLE_PANEL -> if (dark) 0xA8 else 0x8F; else -> if (dark) 0x8C else 0x8F }
        val base = if (dark) ColorUtils.blendARGB(ColorUtils.blendARGB(filling, accent(), .16f), Color.WHITE, .02f) else Color.WHITE
        if (dark) Palette(ColorUtils.setAlphaComponent(base, a), Color.argb(0x3D, 255, 255, 255), Color.argb(0x14, 255, 255, 255),
          Color.argb(0x1C, 255, 255, 255), Color.argb(0x47, 0, 0, 0))
        else Palette(ColorUtils.setAlphaComponent(base, a), Color.argb(0xF2, 255, 255, 255), Color.argb(0x14, 20, 40, 70),
          Color.argb(0x80, 255, 255, 255), Color.argb(0x1F, 30, 50, 80))
      }
    }
  }

  /** The frosted bar's tint for a header colour: in the dark themes the theme's filling leaning to the accent (no grey). */
  @JvmStatic fun barTint(color: Int): Int {
    DeepGlass.family()?.let { f -> if (isThemeBar(color)) return f.bar and 0xFFFFFF or (0xFF shl 24) }
    return if (Theme.isDark() && color == Theme.fillingColor()) ColorUtils.blendARGB(color, accent(), .16f) else color
  }

  private fun isThemeBar(color: Int) = color == Theme.getColor(ColorId.headerBackground) || color == Theme.getColor(ColorId.headerLightBackground) || color == Theme.fillingColor()

  /** How much of the bar's tint lies over the blurred content (Deep glass: the mockup's `--barf`; else GlassLiveBlur.BAR_ALPHA). */
  @JvmStatic fun barAlpha(color: Int): Float {
    DeepGlass.family()?.let { f -> if (isThemeBar(color)) return Color.alpha(f.bar) / 255f }
    return GlassLiveBlur.BAR_ALPHA
  }

  /** The bar when nothing can be blurred under it: never the bright tint alone. */
  @JvmStatic fun barOpaque(color: Int): Int {
    DeepGlass.family()?.let { f -> if (isThemeBar(color)) return f.opaqueBar }
    return ColorUtils.setAlphaComponent(barTint(color), 255)
  }

  /** The style a Telegram X circle button of [colorId] becomes: accent colours tint, light ones are plain glass. */
  @JvmStatic fun circleStyle(colorId: Int): Int {
    val c = Theme.getColor(colorId)
    val f = Theme.fillingColor()
    val diff = Math.abs(ColorUtils.calculateLuminance(c) - ColorUtils.calculateLuminance(f))
    return if (diff < .12) STYLE_DENSE else STYLE_TINT
  }

  // ---------------------------------------------------------------- noise


  @JvmStatic fun dp(v: Float): Float = Screen.dp(v).toFloat()

  /**
   * How much glass over [background] is white "cover" glass: 1 over a coloured surface (a recording's cover, Blue's
   * blue bar), 0 over one close to the theme's filling (Night Blue's bar), in between while a header changes colour.
   */
  @JvmStatic fun coverFactor(background: Int): Float {
    if (DeepGlass.on() && isThemeBar(background)) return 0f // the Deep bars are the theme's own glass, not a coloured cover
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

  @JvmStatic fun accent(): Int = DeepGlass.family()?.accent ?: Theme.getColor(ColorId.iconActive)

  /** A cover's picture (WallpaperPixels.cover) for one accent and size, rendered once off the main thread. */
  private class Cover(val base: Int, val w: Int, val h: Int) {
    val task = java.util.concurrent.FutureTask<android.graphics.Bitmap?> {
      try {
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        WallpaperPixels.render(WallpaperPixels.cover(base), w, h) { y, row -> bmp.setPixels(row, 0, w, 0, y, w, 1) }
        bmp.setHasAlpha(false)
        bmp.prepareToDraw()
        bmp
      } catch (e: OutOfMemoryError) {
        null
      }
    }
    fun start(): Cover { Thread(task, "SusCover").start(); return this }
    fun bitmap(): android.graphics.Bitmap? = if (task.isDone) runCatching { task.get() }.getOrNull() else null
  }

  // Touched from the main thread only: the cover on screen and the one before it (back from a page to the one under it).
  private var cover: Cover? = null
  private var coverBefore: Cover? = null
  private val coverPaint = Paint(Paint.FILTER_BITMAP_FLAG)
  private val coverRect = android.graphics.RectF()
  private val coverClip = android.graphics.Path()

  /**
   * A coloured cover (recording, person, chat info: the mockups' light from the top right and a faint darkening towards
   * the bottom) over its flat accent [base] in [l, t, r, b], corners rounded by [radius] px. The whole picture is
   * computed in floats and dithered (WallpaperPixels.cover), then drawn 1:1 so the dither stays as computed on any GPU:
   * a gradient painted over the accent showed as rings. Made once per accent and size at rest ([alpha] 1); while the
   * cover changes size (it folds into the bar's avatar) the picture it has is fitted to it, and while a picture is being
   * made (a few frames) the flat accent shows and [host] is drawn again.
   */
  @JvmStatic fun drawCoverHighlight(host: View, c: android.graphics.Canvas, l: Int, t: Int, r: Int, b: Int, alpha: Float, base: Int, radius: Float) {
    if (alpha <= 0f || r <= l || b <= t) return
    val w = r - l; val h = b - t
    var cv = cover
    if ((cv == null || cv.base != base || cv.w != w || cv.h != h) && alpha >= 1f) {
      val before = coverBefore
      val made = if (before != null && before.base == base && before.w == w && before.h == h) before else Cover(base, w, h).start()
      coverBefore = cv
      cv = made
      cover = cv
    }
    if (cv == null || cv.base != base) return
    val bmp = cv.bitmap()
    if (bmp == null) {
      if (!cv.task.isDone) host.postInvalidateDelayed(16)
      return
    }
    coverPaint.alpha = (255 * alpha).toInt()
    c.save()
    coverRect.set(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
    if (radius > 0f) {
      coverClip.reset()
      coverClip.addRoundRect(coverRect, radius, radius, android.graphics.Path.Direction.CW)
      c.clipPath(coverClip)
    } else {
      c.clipRect(coverRect)
    }
    if (cv.w == w && cv.h == h) c.drawBitmap(bmp, l.toFloat(), t.toFloat(), coverPaint) else c.drawBitmap(bmp, null, coverRect, coverPaint)
    c.restore()
  }

  private val pill by lazy { GlassDrawable(GlassDrawable.SHAPE_CAPSULE, STYLE_DENSE, ColorId.filling).also { it.overContent = true } }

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
    if (DeepGlass.on()) { // flat: one opaque colour
      pathPaint.color = ColorUtils.setAlphaComponent(fill, (255 * alpha).toInt().coerceIn(0, 255))
      c.drawPath(path, pathPaint)
      return
    }
    pathPaint.color = ColorUtils.setAlphaComponent(fill, (Color.alpha(fill) * .88f * alpha).toInt())
    c.drawPath(path, pathPaint)
    pathPaint.style = Paint.Style.STROKE
    pathPaint.strokeWidth = Math.max(1f, dp(1f))
    pathPaint.shader = android.graphics.LinearGradient(0f, bounds.top, 0f, bounds.bottom, intArrayOf(Color.argb((0x59 * alpha).toInt(), 255, 255, 255), Color.argb((0x12 * alpha).toInt(), 255, 255, 255)),
      null, Shader.TileMode.CLAMP)
    c.drawPath(path, pathPaint)
    pathPaint.shader = null
    pathPaint.style = Paint.Style.FILL
  }
}

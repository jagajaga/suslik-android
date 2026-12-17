/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.cache

import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import me.jagajaga.suslik.core.Freshness
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.GlassDrawable
import me.vkryl.android.widget.FrameLayoutFix
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI

/**
 * How fresh a cached screen is: the one freshness indicator of the app (owner: "all apps must be fast
 * and work offline with cache"; the contract shared with the Mac app). Never a spinner over data the phone has:
 * - nothing while a refresh is quick (under [SLOW_MS]) or done;
 * - "Updating…" when it takes longer (at once when the data on screen is known to be old, [SusCache.invalidate]);
 * - "Offline · updated 5 min ago" when the phone has no network (the age of what is shown, kept current; asked again
 *   by itself when the network is back);
 * - "Couldn't update · Retry" when the phone is online but the refresh failed (the saved data stays).
 *
 * A slim glass capsule over the list's bottom left, so the rows never move: the capsule of the chat list's folder
 * suggestions (STYLE_DENSE), not a new one. A screen may refresh several answers at once ([begin] / [done] / [failed]
 * per key): the capsule says the worst of them, the oldest age, and Retry asks every failed one again.
 *
 * A page with nothing saved whose load failed says so in the middle instead of a spinner ([problem]): "You're offline.
 * This page hasn't been saved on this device yet." or "The server didn't answer in 15 s." with Try Again
 * ([me.jagajaga.suslik.core.Freshness] has the words). SusSyncGuardTest fails if a screen words these itself.
 */
// feature: cache.offline
class SusSync(private val owner: ViewController<*>, private val screen: String, private val wanted: (String) -> Boolean = { true }) {
  companion object {
    const val SLOW_MS = 1000L
    const val HEIGHT_DP = 40f
    private const val TICK_MS = 30_000L
    private val contentLogged = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * [screen]'s first content is on screen, from the phone's copy or the server: logged once per process start as
     * "content <screen>: phone|server, <ms> ms after start" (the emulator gate's cold-start budget reads it).
     */
    @JvmStatic
    fun content(screen: String, fromPhone: Boolean) {
      if (!contentLogged.add(screen)) return
      val start = if (android.os.Build.VERSION.SDK_INT >= 24) android.os.Process.getStartElapsedRealtime() else return
      val ms = android.os.SystemClock.elapsedRealtime() - start
      android.util.Log.i("Suslik", "content $screen: ${if (fromPhone) "phone" else "server"}, $ms ms after start")
    }
  }

  /** The screen's first content is drawn ([fromPhone]: the saved copy). */
  fun shown(fromPhone: Boolean) = content(screen, fromPhone)

  private enum class State { WAITING, UPDATING, OFFLINE, FAILED }

  private class Run(var state: State, var savedAt: Long, var retry: (() -> Unit)?)

  private val runs = LinkedHashMap<String, Run>()
  private var generation = 0
  private val text: TextView
  private val action: TextView
  private var problemView: LinearLayout? = null
  private var problemText: TextView? = null
  private var problemRetry: (() -> Unit)? = null
  private var parent: FrameLayout? = null
  private var lastSaid = ""
  private val hidden = ArrayList<View>()

  val view: LinearLayout

  init {
    val ctx = owner.context()
    view = LinearLayout(ctx)
    view.orientation = LinearLayout.HORIZONTAL
    view.gravity = Gravity.CENTER_VERTICAL
    view.setPadding(Screen.dp(16f), 0, Screen.dp(16f), 0)
    view.background = GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_DENSE, ColorId.filling).also {
      it.fallbackFullBounds = true
      it.overContent = true // the rows scroll under it
      it.shadow = true
      it.shadowBlurDp = 3f
      it.shadowDyDp = 1f
    }
    owner.addThemeInvalidateListener(view)
    text = TextView(ctx).apply {
      typeface = Fonts.getRobotoRegular()
      setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
      setTextColor(Theme.getColor(ColorId.textLight))
      isSingleLine = true
      ellipsize = TextUtils.TruncateAt.END
    }
    owner.addThemeTextColorListener(text, ColorId.textLight)
    view.addView(text, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
      weight = 1f // a long age ellipsizes; Retry always shows
    })
    action = TextView(ctx).apply {
      typeface = Fonts.getRobotoMedium()
      setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
      setTextColor(Theme.getColor(ColorId.textNeutral))
      isSingleLine = true
      text = Freshness.retry()
    }
    owner.addThemeTextColorListener(action, ColorId.textNeutral)
    view.addView(action, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
      leftMargin = Screen.dp(10f)
    })
    view.setOnClickListener { retryFailed() }
    view.visibility = View.GONE
  }

  /**
   * Puts the capsule over [parent]'s bottom left ([bottomDp] above the bottom; [rightDp] from the right: the section
   * pages have no round button there, so the age fits whole at 720 px).
   */
  fun attach(parent: FrameLayout, bottomDp: Float = 16f, rightDp: Float = 16f) {
    this.parent = parent
    (view.parent as? ViewGroup)?.removeView(view)
    parent.addView(view, FrameLayoutFix.newParams(ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(HEIGHT_DP), Gravity.BOTTOM or Gravity.START).apply {
      leftMargin = Screen.dp(16f)
      bottomMargin = Screen.dp(bottomDp)
      rightMargin = Screen.dp(rightDp)
    })
    // above the gesture handle / navigation buttons drawn over the list (the screens are edge to edge)
    val base = Screen.dp(bottomDp)
    val lift = { v: View ->
      val nav = androidx.core.view.ViewCompat.getRootWindowInsets(v)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
      (v.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp -> if (lp.bottomMargin != base + nav) { lp.bottomMargin = base + nav; v.layoutParams = lp } }
    }
    if (view.isAttachedToWindow) lift(view)
    view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
      override fun onViewAttachedToWindow(v: View) { lift(v) }
      override fun onViewDetachedFromWindow(v: View) {}
    })
  }

  // ---------------------------------------------------------------- one answer

  /** A refresh started over saved data ([stale]: known to be old, so say so at once; [savedAt]: its age, 0 unknown). */
  fun begin(stale: Boolean, savedAt: Long = 0L) = begin("", savedAt, stale)

  /** The fresh data is on screen. */
  fun done() = done("")

  /** The refresh failed ([error]: the engine's or the client's message); the saved data stays, with [again]. */
  fun failed(error: String?, again: () -> Unit) = failed("", SusNet.failure(0, error), 0L, again)

  // ---------------------------------------------------------------- several answers (SusGet)

  /** A refresh of [key] started over what the phone saved at [savedAt]. */
  fun begin(key: String, savedAt: Long, stale: Boolean) {
    val prior = runs[key]
    val run = Run(if (stale) State.UPDATING else State.WAITING, if (savedAt > 0) savedAt else prior?.savedAt ?: 0L, null)
    runs[key] = run
    if (!stale) { // still the same refresh a second later: say so
      UI.post({ if (runs[key] === run && run.state == State.WAITING && !owner.isDestroyed) { run.state = State.UPDATING; show() } }, SLOW_MS)
    }
    show()
  }

  fun done(key: String) {
    clearProblem() // an answer came: the page has its content
    if (runs.remove(key) == null && runs.isEmpty()) return
    if (runs.isEmpty()) android.util.Log.i("Suslik", "sync $screen: fresh")
    show()
  }

  /** [key]'s refresh failed with [failure]; [again] asks it again (Retry). */
  fun failed(key: String, failure: Freshness.Failure, savedAt: Long, again: () -> Unit) {
    if (!wanted(key)) return dropUnwanted()
    val prior = runs[key]
    val at = if (savedAt > 0) savedAt else prior?.savedAt ?: 0L
    runs[key] = Run(if (failure == Freshness.Failure.OFFLINE) State.OFFLINE else State.FAILED, at, again)
    android.util.Log.w("Suslik", "sync $screen: $key failed ($failure), showing saved")
    show()
  }

  /** What the page does not show any more ([wanted]) is not waited for, and its failure is not said. */
  fun dropUnwanted() {
    if (runs.keys.removeAll { !wanted(it) }) show()
  }

  /** Nothing saved and the load failed: [message] in the middle of the page, with Try Again ([again]). */
  fun problem(message: String, again: () -> Unit) {
    val p = parent ?: return
    if (problemView == null) {
      val ctx = owner.context()
      val box = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(Screen.dp(32f), 0, Screen.dp(32f), 0)
        isClickable = true // nothing under it takes taps
      }
      val t = TextView(ctx).apply {
        typeface = Fonts.getRobotoRegular()
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
        setTextColor(Theme.getColor(ColorId.textLight))
        gravity = Gravity.CENTER
      }
      owner.addThemeTextColorListener(t, ColorId.textLight)
      box.addView(t, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
      val b = TextView(ctx).apply {
        typeface = Fonts.getRobotoMedium()
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
        setTextColor(Theme.getColor(ColorId.textNeutral))
        text = Freshness.tryAgain()
        setPadding(Screen.dp(16f), Screen.dp(12f), Screen.dp(16f), Screen.dp(12f))
        setOnClickListener { val r = problemRetry; clearProblem(); r?.invoke() }
      }
      owner.addThemeTextColorListener(b, ColorId.textNeutral)
      box.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Screen.dp(8f) })
      val lp = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
      val under = p.indexOfChild(view) // over the list, under the capsule
      if (under >= 0) p.addView(box, under, lp) else p.addView(box, lp)
      problemView = box
      problemText = t
    }
    problemText?.text = message
    problemView?.contentDescription = "sync problem · $message"
    problemRetry = again
    // On the page's own background (the wallpaper on glass), instead of what is under it (an empty list, a spinner).
    for (i in 0 until p.childCount) p.getChildAt(i).let { if (it !== problemView && it !== view && it.visibility == View.VISIBLE) { it.visibility = View.INVISIBLE; hidden += it } }
    problemView?.visibility = View.VISIBLE
    android.util.Log.i("Suslik", "sync $screen: nothing saved, problem shown")
  }

  fun clearProblem() {
    hidden.forEach { it.visibility = View.VISIBLE }
    hidden.clear()
    problemView?.visibility = View.GONE
  }

  // ---------------------------------------------------------------- the capsule

  private fun retryFailed() {
    val again = runs.values.filter { it.state == State.OFFLINE || it.state == State.FAILED }.mapNotNull { it.retry }
    if (again.isEmpty()) return
    again.forEach { it() }
  }

  private fun show() {
    generation++
    val failed = runs.values.any { it.state == State.FAILED }
    val offline = !failed && runs.values.any { it.state == State.OFFLINE }
    val updating = !failed && !offline && runs.values.any { it.state == State.UPDATING }
    if (!failed && !offline && !updating) { view.visibility = View.GONE; lastSaid = ""; return }
    val oldest = runs.values.filter { it.savedAt > 0 }.minOfOrNull { it.savedAt } ?: 0L
    text.text = when {
      failed -> Freshness.couldNotUpdate()
      offline -> Freshness.offline(oldest, System.currentTimeMillis())
      else -> Freshness.updating()
    }
    // Offline has no Retry: the screen asks again by itself when the network is back.
    action.text = Freshness.retry() // in the phone's language now (it can change while the screen lives)
    action.visibility = if (failed) View.VISIBLE else View.GONE
    view.contentDescription = "sync · " + text.text + if (failed) " · " + action.text else ""
    view.isClickable = failed
    val said = if (failed) "failed shown" else if (offline) "offline shown" else "updating shown"
    if (said != lastSaid || view.visibility != View.VISIBLE) android.util.Log.i("Suslik", "sync $screen: $said")
    lastSaid = said
    view.visibility = View.VISIBLE
    if (offline) {
      val g = generation
      UI.post({ if (g == generation && !owner.isDestroyed) show() }, TICK_MS) // the age moves on while it shows
      SusNet.whenOnline(owner) { if (!owner.isDestroyed) retryFailed() }
    }
  }
}

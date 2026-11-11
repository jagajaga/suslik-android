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
import me.jagajaga.suslik.settings.tr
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
 * How fresh a cached screen is, the one status every People and Meetings screen shows (never a spinner over data
 * the phone has): nothing while a refresh is quick; "Updating…" when it takes over [SLOW_MS] (at once when the
 * data on screen is known to be old, [SusCache.invalidate]); "Couldn't update · Retry" when it failed, the saved
 * data staying. A slim glass capsule over the list's bottom left, so the rows never move: the capsule of the chat
 * list's folder suggestions (STYLE_DENSE), not a new one. Screens without anything saved keep their own empty and
 * error rows.
 */
class SusSync(private val owner: ViewController<*>, private val screen: String) {
  companion object {
    const val SLOW_MS = 1000L
    const val HEIGHT_DP = 40f
  }

  private enum class State { IDLE, WAITING, UPDATING, FAILED }

  private var state = State.IDLE
  private var generation = 0
  private var retry: (() -> Unit)? = null
  private val text: TextView
  private val action: TextView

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
    view.addView(text, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    action = TextView(ctx).apply {
      typeface = Fonts.getRobotoMedium()
      setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
      setTextColor(Theme.getColor(ColorId.textNeutral))
      isSingleLine = true
      text = tr("Retry", "Повторить")
    }
    owner.addThemeTextColorListener(action, ColorId.textNeutral)
    view.addView(action, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
      leftMargin = Screen.dp(10f)
    })
    view.setOnClickListener { if (state == State.FAILED) retry?.invoke() }
    view.visibility = View.GONE
  }

  /** Puts the capsule over [parent]'s bottom left ([bottomDp] above the bottom, clear of the round button on the right). */
  fun attach(parent: FrameLayout, bottomDp: Float = 16f) {
    (view.parent as? ViewGroup)?.removeView(view)
    parent.addView(view, FrameLayoutFix.newParams(ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(HEIGHT_DP), Gravity.BOTTOM or Gravity.START).apply {
      leftMargin = Screen.dp(16f)
      bottomMargin = Screen.dp(bottomDp)
      rightMargin = Screen.dp(88f)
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

  /** A refresh started over saved data ([stale]: known to be old, so say so at once). */
  fun begin(stale: Boolean) {
    val g = ++generation
    state = State.WAITING
    retry = null
    if (stale) show(State.UPDATING) else {
      hide()
      UI.post({ if (g == generation && state == State.WAITING && !owner.isDestroyed) show(State.UPDATING) }, SLOW_MS)
    }
  }

  /** The fresh data is on screen. */
  fun done() {
    generation++
    if (state == State.UPDATING || state == State.FAILED) android.util.Log.i("Suslik", "sync $screen: fresh")
    state = State.IDLE
    hide()
  }

  /** The refresh failed; the saved data stays, with a way to try again. */
  fun failed(error: String?, again: () -> Unit) {
    generation++
    android.util.Log.w("Suslik", "sync $screen: failed ($error), showing saved")
    retry = again
    show(State.FAILED)
  }

  private fun show(s: State) {
    state = s
    val failed = s == State.FAILED
    text.text = if (failed) tr("Couldn't update", "Не удалось обновить") else tr("Updating…", "Обновление…")
    action.visibility = if (failed) View.VISIBLE else View.GONE
    view.contentDescription = "sync · " + text.text + if (failed) " · " + action.text else ""
    view.isClickable = failed
    view.visibility = View.VISIBLE
    android.util.Log.i("Suslik", "sync $screen: " + if (failed) "failed shown" else "updating shown")
  }

  private fun hide() {
    view.visibility = View.GONE
  }
}

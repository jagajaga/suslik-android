/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen

/**
 * Toasts (UI.showToast) as a glass capsule near the bottom of the screen, while the app is in front and glass is on;
 * otherwise Android's own toast. A toast is its own window: nothing can be blurred under it, so the capsule is the
 * dense glass (text stays readable over anything) with its rim, sheen, grain and soft shadow.
 */
object GlassToast {
  /** Shows [text] as a glass toast; false when it cannot (glass off, app not in front): show the system one. */
  @JvmStatic @JvmOverloads fun show(context: Context?, text: CharSequence, duration: Int,
    gravity: Int = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, x: Int = 0, y: Int = Screen.dp(72f)): Boolean {
    if (context == null || !Glass.on() || !org.thunderdog.challegram.tool.UI.isResumed()) return false
    val glass = GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_DENSE, ColorId.filling)
    val shadowRoom = Screen.dp(12f)
    glass.inset.set(shadowRoom, shadowRoom, shadowRoom, shadowRoom)
    glass.shadow = true
    glass.shadowBlurDp = 10f
    glass.shadowDyDp = 3f
    val label = TextView(context).apply {
      this.text = text
      setTextColor(Theme.getColor(ColorId.text))
      setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
      typeface = Fonts.getRobotoRegular()
      gravity = Gravity.CENTER
      maxLines = 4
      setPadding(shadowRoom + Screen.dp(18f), shadowRoom + Screen.dp(11f), shadowRoom + Screen.dp(18f), shadowRoom + Screen.dp(11f))
      background = glass
      maxWidth = Screen.currentWidth() - Screen.dp(32f)
    }
    val root = FrameLayout(context).apply { addView(label, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)) }
    return try {
      @Suppress("DEPRECATION")
      Toast(context).apply {
        setGravity(gravity, x, y)
        this.duration = duration
        view = root
      }.show()
      true
    } catch (t: Throwable) {
      false
    }
  }
}

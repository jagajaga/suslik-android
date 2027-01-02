/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.app.Activity
import android.app.Dialog
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Fonts

/**
 * Telegram X's alerts and input dialogs (BaseActivity.modifyAlert: system AlertDialogs) as glass: the dialog's own
 * background becomes a [GlassDrawable] card over the screen behind it, blurred ([GlassBackdrop.Snapshot] of the
 * activity, the drawer's and popups' blur), and the window dims a little less. The dialog's insets are kept.
 */
object GlassDialogs {
  @JvmStatic fun apply(activity: Activity?, dialog: Dialog) {
    if (activity == null || !Glass.on()) return
    val window = dialog.window ?: return
    val decor = window.decorView
    fonts(decor)
    val pad = Rect()
    decor.background?.getPadding(pad)
    val glass = GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_DENSE, ColorId.filling, 0f, Glass.SHEET_RADIUS_DP).also { it.overContent = true; it.solid = !Glass.blurs() }
    glass.inset.set(pad)
    glass.padding = Rect(pad)
    if (!Glass.blurs()) { // the flat look: an opaque card over Android's own dim
      decor.background = glass
      return
    }
    val snapshot = GlassBackdrop.Snapshot(decor)
    glass.backdrop = snapshot
    decor.background = glass
    window.setDimAmount(if (org.thunderdog.challegram.theme.Theme.isDark()) .45f else .28f)
    snapshot.capture(activity)
    // A real blur of everything behind the window, where the system composes one (it ignores this otherwise).
    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
    window.attributes = window.attributes.also { it.blurBehindRadius = Glass.dp(18f).toInt() }
  }

  /** The alert's words in the app's typeface, its buttons as written (not in capitals). */
  private fun fonts(v: View) {
    if (v is ViewGroup) for (i in 0 until v.childCount) fonts(v.getChildAt(i))
    val t = v as? TextView ?: return
    if (t is Button) t.isAllCaps = false
    if (t is EditText) return
    val title = t.textSize >= Glass.dp(18f)
    t.typeface = if (t is Button || title) Fonts.getRobotoMedium() else Fonts.getRobotoRegular()
    t.paint.isFakeBoldText = false
  }
}

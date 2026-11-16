/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.GlassDrawable
import me.vkryl.android.widget.FrameLayoutFix
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen

/**
 * The way to the AI's folder suggestions from the chat list (owner, 2026-11-11: they were only in a folder tab's
 * long-press menu): a slim glass pill at the bottom, left of the compose button, "✦ 3 folder suggestions" and ✕. A tap
 * opens them ([SusFolderSuggestions]); ✕ hides the pill until the set of suggestions changes. Shown only when some
 * wait. The capsule glass of the chat's pinned bar (STYLE_DENSE, a soft shadow): the same pill, not a new one.
 */
// feature: chats.folders.suggestions
object SusFolderSuggestionsBanner {
  private const val PREFS = "suslik_folders"
  private const val KEY_DISMISSED = "suggestions_dismissed"
  const val HEIGHT_DP = 44f

  @JvmStatic
  fun create(owner: ViewController<*>): View {
    val ctx = owner.context()
    val pill = LinearLayout(ctx)
    pill.orientation = LinearLayout.HORIZONTAL
    pill.gravity = Gravity.CENTER_VERTICAL
    pill.setPadding(Screen.dp(16f), 0, Screen.dp(6f), 0)
    // With glass off the drawable is a flat filling-coloured capsule of its own.
    pill.background = GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_DENSE, ColorId.filling).also {
      it.fallbackFullBounds = true
      it.overContent = true // the chats scroll under it
      it.shadow = true
      it.shadowBlurDp = 3f
      it.shadowDyDp = 1f
    }
    owner.addThemeInvalidateListener(pill)

    val icon = ImageView(ctx)
    icon.setImageResource(R.drawable.baseline_star_24)
    icon.colorFilter = PorterDuffColorFilter(Theme.getColor(ColorId.iconActive), PorterDuff.Mode.SRC_IN)
    owner.addThemeFilterListener(icon, ColorId.iconActive)
    pill.addView(icon, LinearLayout.LayoutParams(Screen.dp(20f), Screen.dp(20f)))

    val text = TextView(ctx)
    text.id = R.id.btn_suslikFolderSuggestionsBanner
    text.typeface = Fonts.getRobotoMedium()
    text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
    text.setTextColor(Theme.getColor(ColorId.text))
    owner.addThemeTextColorListener(text, ColorId.text)
    text.isSingleLine = true
    text.ellipsize = TextUtils.TruncateAt.END
    // The label gives way (…) when the pill is as wide as it may be: the close button keeps its 36 dp (in Russian at
    // 360 dp it was squeezed to half and its cross cut off).
    pill.addView(text, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
      leftMargin = Screen.dp(10f)
      rightMargin = Screen.dp(4f)
    })

    val close = ImageView(ctx)
    close.setImageResource(R.drawable.baseline_close_24)
    close.scaleType = ImageView.ScaleType.CENTER
    close.colorFilter = PorterDuffColorFilter(Theme.getColor(ColorId.icon), PorterDuff.Mode.SRC_IN)
    owner.addThemeFilterListener(close, ColorId.icon)
    close.contentDescription = tr("Hide", "Скрыть")
    close.setOnClickListener {
      prefs(ctx).edit().putString(KEY_DISMISSED, SusEngine.folderSuggestionKey()).apply()
      android.util.Log.i("Suslik", "folder suggestions banner: dismissed")
      refresh(pill)
    }
    pill.addView(close, LinearLayout.LayoutParams(Screen.dp(36f), Screen.dp(36f)))

    pill.setOnClickListener { SusFolderSuggestions.show(owner) }
    pill.contentDescription = ""
    pill.layoutParams = FrameLayoutFix.newParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(HEIGHT_DP), Gravity.BOTTOM or Gravity.START)
    pill.visibility = View.GONE
    refresh(pill)
    return pill
  }

  /** Shown with the current count while suggestions wait and the owner has not hidden this set of them. */
  @JvmStatic
  fun refresh(pill: View) {
    val n = SusEngine.folderSuggestionCount()
    val key = SusEngine.folderSuggestionKey()
    val dismissed = prefs(pill.context).getString(KEY_DISMISSED, null)
    val show = n > 0 && key != dismissed
    val label = me.jagajaga.suslik.core.FolderReview.pillLabel(n, java.util.Locale.getDefault().language == "ru")
    (pill.findViewById<TextView>(R.id.btn_suslikFolderSuggestionsBanner))?.text = label
    pill.contentDescription = label
    val was = pill.visibility == View.VISIBLE
    pill.visibility = if (show) View.VISIBLE else View.GONE
    if (was != show) android.util.Log.i("Suslik", "folder suggestions banner: " + if (show) "shown ($n)" else "hidden")
  }

  private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import me.jagajaga.suslik.core.WallpaperColors
import org.thunderdog.challegram.theme.ThemeId
import org.thunderdog.challegram.theme.ThemeManager
import org.thunderdog.challegram.tool.UI

/**
 * Which look the app has: Material or One UI ([set], one tap in Settings → Interface and on the More page), and whether
 * Material takes its colours from the phone's wallpaper ([setWallpaperColors], Android 12 and later).
 */
// feature: look.glass
object SusLook {
  private const val PREFS = "suslik_glass"
  private const val BLUE = "material_blue"
  private const val WALLPAPER = "wallpaper_colors"

  private fun prefs() = UI.getContext().applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  @JvmStatic fun isOneUi(): Boolean = Expressive.oneUi()

  /**
   * Switches the whole app to One UI ([oneUi]) or back to Material, at once and with no question. Light or dark stays; the
   * themes of the day and of the night both follow. Back in Material it is the green or the blue it was before.
   */
  @JvmStatic fun set(oneUi: Boolean) {
    val manager = ThemeManager.instance()
    val id = manager.suslikTargetThemeId()
    val to = target(id, oneUi, prefs().getBoolean(BLUE, false)) ?: return
    val tdlib = UI.getUiContext()?.currentTdlib() ?: return
    val dark = org.thunderdog.challegram.theme.Theme.isDarkTheme(id)
    if (oneUi && DeepGlass.isDeepTheme(id)) prefs().edit().putBoolean(BLUE, DeepGlass.isBlue(id)).apply()
    manager.changeGlobalTheme(tdlib, manager.getTheme(DeepGlass.pair(to, dark)), true, null)
  }

  /** The dark theme of the look asked for, or null when theme [id] has it already. Any other theme, his own or Telegram X's, has neither look. */
  internal fun target(id: Int, oneUi: Boolean, wasBlue: Boolean): Int? = when {
    DeepGlass.isDeepTheme(id) && DeepGlass.isOne(id) == oneUi -> null
    oneUi -> ThemeId.DEEP_ONE
    wasBlue -> ThemeId.DEEP_BLUE
    else -> ThemeId.DEEP_GREEN
  }

  /**
   * The theme changed from [from] to [to]. What the pages draw themselves (the cards under the rows) is drawn again, and
   * when the look changed every screen that is open is laid out again: the two looks differ in sizes.
   */
  @JvmStatic fun onThemeChanged(from: Int, to: Int) {
    everyScreen(if (DeepGlass.isOne(from) == DeepGlass.isOne(to)) Glass::refresh else ::relayout)
  }

  private fun everyScreen(anew: (View?) -> Unit) {
    val activity = UI.getUiContext() ?: return
    anew(activity.window?.decorView)
    // The screens under this one are not in the window.
    for (c in activity.navigation()?.stack?.all.orEmpty()) anew(c.wrapUnchecked)
  }

  private fun colorsChanged() {
    ThemeManager.instance().suslikColorsChanged()
    everyScreen(::relayout)
  }

  private fun relayout(v: View?) {
    v ?: return
    v.forceLayout()
    if (v is RecyclerView) {
      v.invalidateItemDecorations()
      // Some colours are other roles in the other look (a section's header).
      (v.adapter as? org.thunderdog.challegram.ui.SettingsAdapter)?.let { a -> v.post { a.notifyDataSetChanged() } }
    }
    if (v is ViewGroup) for (i in 0 until v.childCount) relayout(v.getChildAt(i))
    v.requestLayout()
    v.invalidate()
  }

  // ---------------------------------------------------------------- wallpaper colours

  /** Whether the phone can give the wallpaper's colours. */
  @JvmStatic fun hasWallpaperColors(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

  private var wallpaper: Boolean? = null

  @JvmStatic fun wallpaperColors(): Boolean =
    hasWallpaperColors() && (wallpaper ?: prefs().getBoolean(WALLPAPER, false).also { wallpaper = it })

  @JvmStatic fun setWallpaperColors(on: Boolean) {
    wallpaper = on
    prefs().edit().putBoolean(WALLPAPER, on).apply()
    colorsChanged()
  }

  private class Made(val from: IntArray, val to: IntArray, val roles: Expressive.Roles)

  @Volatile private var dark: Made? = null
  @Volatile private var light: Made? = null
  @Volatile private var blue = false
  private var listening = false

  /** The wallpaper's version of Material theme [themeId], or null where the theme's own colours stay. */
  private fun made(themeId: Int): Made? {
    if (!wallpaperColors() || !DeepGlass.isDeepTheme(themeId) || DeepGlass.isOne(themeId)) return null
    val night = themeId == ThemeId.DEEP_GREEN || themeId == ThemeId.DEEP_BLUE
    if (blue != DeepGlass.isBlue(themeId)) { blue = DeepGlass.isBlue(themeId); dark = null; light = null }
    (if (night) dark else light)?.let { return it }
    val from = Expressive.ownRoles(themeId).let { intArrayOf(it.surface, it.surfaceContainerLow, it.surfaceContainer, it.surfaceContainerHigh, it.surfaceContainerHighest,
      it.onSurface, it.onSurfaceVariant, it.primary, it.onPrimary, it.secondaryContainer, it.onSecondaryContainer, it.outlineVariant) }
    val to = read(night)
    val made = Made(from, to, Expressive.Roles(to[0], to[1], to[2], to[3], to[4], to[5], to[6], to[7], to[8], to[9], to[10], to[11]))
    if (night) dark = made else light = made
    return made
  }

  @JvmStatic fun roles(themeId: Int): Expressive.Roles? = made(themeId)?.roles

  /** A colour of theme [themeId] (ThemeSet): one of its roles becomes the wallpaper's. */
  @JvmStatic fun color(themeId: Int, color: Int): Int = made(themeId)?.let { WallpaperColors.swap(color, it.from, it.to) } ?: color

  private fun read(night: Boolean): IntArray {
    val c = UI.getContext().applicationContext
    if (!listening) {
      listening = true
      // Another wallpaper: Android changes its palette and says so here.
      c.registerComponentCallbacks(object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
          val before = (dark ?: light)?.to
          val was = dark != null
          dark = null; light = null
          if (wallpaperColors() && before != null && !before.contentEquals(read(was))) {
            colorsChanged()
          }
        }
        @Deprecated("Deprecated in Java") override fun onLowMemory() {}
      })
    }
    fun palette(name: String) = WallpaperColors.Palette { n ->
      @Suppress("DiscouragedApi") // 52 colours by their number
      c.getColor(c.resources.getIdentifier("system_${name}_$n", "color", "android"))
    }
    return WallpaperColors.roles(palette("accent1"), palette("accent2"), palette("neutral1"), palette("neutral2"), night)
  }
}

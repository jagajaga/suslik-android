/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.RectF
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import me.jagajaga.suslik.core.CardMedia
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.GlassDrawable
import org.thunderdog.challegram.R
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen

/** Keep secondary text legible on dark cards without changing already high-contrast themes. */
internal fun agentSecondaryColor(): Int {
  val muted = Theme.textDecentColor()
  if (!Theme.isDark()) return muted
  val surface = Theme.getColor(ColorId.filling) or 0xff000000.toInt()
  val ink = Theme.textAccentColor()
  for (step in 0..10) {
    val color = ColorUtils.blendARGB(muted, ink, step / 10f)
    if (ColorUtils.calculateContrast(color, surface) >= 7.0) return color
  }
  return ink
}

/** The surrounding inset and rounded surface come from the list's shared GlassCards. */
internal class AgentRows(private val box: LinearLayout, private val host: SusAgentsController) {
  private val ctx = box.context
  private val ink = Theme.textAccentColor()
  private val muted = agentSecondaryColor()
  private val accent = Theme.getColor(ColorId.textLink)
  private fun dp(value: Int) = Screen.dp(value.toFloat())
  private fun vertical() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
  private fun line() = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
  private fun fill() = LayoutParams(0, -2, 1f)
  private fun add(view: View, top: Int = 0) {
    box.addView(view, LayoutParams(-1, -2).apply { topMargin = dp(top) })
  }

  private fun word(value: String, size: Int, color: Int = ink, bold: Boolean = false) = TextView(ctx).apply {
    text = value
    setTextColor(color)
    setTextSize(TypedValue.COMPLEX_UNIT_DIP, size.toFloat())
    typeface = if (bold) Fonts.getRobotoMedium() else Fonts.getRobotoRegular()
    setLineSpacing(dp(2).toFloat(), 1f)
    textDirection = View.TEXT_DIRECTION_FIRST_STRONG
  }

  private fun icon(id: Int, size: Int, color: Int) = ctx.getDrawable(id)!!.mutate().apply {
    setTint(color)
    setBounds(0, 0, dp(size), dp(size))
  }

  private fun View.tap(fire: () -> Unit) {
    isFocusable = true
    setOnClickListener { fire() }
    foreground = RippleDrawable(ColorStateList.valueOf((accent and 0xffffff) or 0x21000000), null,
      GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_BAR, ColorId.filling, 0f, 14f).apply { maskOnly = true })
  }

  fun click(fire: () -> Unit) = box.tap(fire)
  fun title(text: String, size: Int = 20, top: Int = 0) = add(word(text, size, ink, true), top)
  fun text(text: String, top: Int = 4, strong: Boolean = false, lines: Int = Int.MAX_VALUE) {
    if (text.isBlank()) return
    add(word(text, if (strong) 15 else 14, if (strong) ink else muted).apply {
      if (lines != Int.MAX_VALUE) {
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
      }
    }, top)
  }

  fun caption(value: String, top: Int = 0, positive: Boolean = true) {
    if (value.isNotBlank()) add(word(value, 13, if (positive) accent else muted, true), top)
  }

  fun divider() = add(View(ctx).apply {
    minimumHeight = 1
    setBackgroundColor((muted and 0xffffff) or 0x26000000)
  }, 10)

  fun fact(label: String, value: String) {
    if (value.isBlank()) return
    if (value.length > 78) {
      caption(label, 10, false)
      text(value, 1, true)
    } else {
      val row = line()
      row.gravity = Gravity.TOP
      row.addView(word(label, 14, muted), LayoutParams(0, -2, .4f).apply { marginEnd = dp(12) })
      row.addView(word(value, 15, ink, true), LayoutParams(0, -2, .6f))
      add(row, 7)
    }
  }

  fun index(name: String, emoji: String, status: String, outcome: String, unread: Int) {
    val row = line()
    val avatar = word(emoji, 23).apply {
      gravity = Gravity.CENTER
      background = GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_THUMB, ColorId.background, 0f, 15f)
      if (emoji.isBlank()) setCompoundDrawables(icon(R.drawable.baseline_fast_forward_24, 24, accent), null, null, null)
      if (emoji.isBlank()) setPadding(dp(11), 0, dp(11), 0)
    }
    row.addView(avatar, LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(12) })
    val labels = vertical()
    labels.addView(word(name, 17, ink, true).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
    labels.addView(word(status, 13, muted).apply { setPadding(0, dp(2), 0, 0) })
    if (outcome.isNotBlank()) labels.addView(word(outcome, 13, muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
    row.addView(labels, fill())
    if (unread > 0) row.addView(word(unread.toString(), 13, Theme.getColor(ColorId.textNeutral), true).apply {
      setPadding(dp(9), dp(4), dp(9), dp(4))
      background = GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_THUMB, ColorId.background)
      contentDescription = "$unread unread"
    }, LayoutParams(-2, -2).apply { marginStart = dp(6) })
    row.addView(ImageView(ctx).apply {
      setImageDrawable(icon(R.drawable.baseline_keyboard_arrow_left_24, 18, muted))
      rotation = 180f
    }, LayoutParams(dp(19), dp(19)).apply { marginStart = dp(5) })
    add(row)
  }

  fun heading(name: String, status: String, cost: String) {
    title(name, 21)
    val line = line()
    line.addView(word(status, 13, accent, true), fill())
    if (cost.isNotBlank()) line.addView(word(cost, 13, ink, true).apply {
      setPadding(dp(10), 0, 0, 0)
    })
    add(line, 4)
  }

  fun result(name: String, primary: String, subtitle: String, meta: List<String>,
             status: String, matched: Boolean?, unread: Boolean, detail: Boolean) {
    val label = when (matched) {
      true -> "Match"
      false -> "Unverified"
      null -> ""
    }
    val tags = listOf(label, status.takeUnless { unread && it.equals("new", ignoreCase = true) }.orEmpty()).filter { it.isNotBlank() }.distinctBy { it.lowercase() }.joinToString("  ·  ")
    if (tags.isNotEmpty() || unread) {
      val row = line()
      row.addView(word(tags, 13, accent, true).apply {
        if (matched == false) {
          gravity = Gravity.CENTER_VERTICAL
          compoundDrawablePadding = dp(4)
          setCompoundDrawablesRelative(icon(R.drawable.sus_info_outline_24, 17, accent), null, null, null)
        }
      }, fill())
      if (unread) row.addView(word("●  Unread", 12, accent, true).apply { setPadding(dp(6), 0, 0, 0) })
      add(row)
    }
    title(name, if (detail) 21 else 18, if (box.childCount == 0) 0 else 6)
    if (primary.isNotBlank() && primary != name) add(word(primary, 20, accent, true), 4)
    if (subtitle != name && subtitle != primary) text(subtitle, 4, lines = if (detail) Int.MAX_VALUE else 2)
    if (!detail) text(meta.filterNot { it == name || it == primary || it == subtitle }.distinct().joinToString("  ·  "), 6, lines = 2)
  }

  fun gallery(media: List<CardMedia>, large: Boolean) {
    if (media.isEmpty()) return
    val gallery = SusGallery(media)
    val count = minOf(gallery.count, 3)
    val tiles = mutableListOf<View>()
    fun tile(i: Int) = AgentTile(ctx, gallery, i, count) { tiles.forEach { it.invalidate() } }.apply {
      contentDescription = "Open media " + (i + 1)
      tap { gallery.open(host, i) }
      tiles.add(this)
    }
    val images = line()
    images.addView(tile(0), LayoutParams(0, -1, if (count < 3) 1f else 1.65f))
    if (count > 1) {
      val side = vertical()
      for (i in 1 until count) side.addView(tile(i), LayoutParams(-1, 0, 1f).apply { if (i > 1) topMargin = dp(4) })
      images.addView(side, LayoutParams(0, -1, 1f).apply { marginStart = dp(4) })
    }
    box.addView(images, LayoutParams(-1, dp(if (large) 194 else 132)).apply { bottomMargin = dp(10) })
  }

  fun buttons(actions: List<AgentButton>, columns: Int = 2, tabs: Boolean = false, top: Int = 8) {
    actions.chunked(columns).forEachIndexed { index, group ->
      val row = line()
      group.forEachIndexed { i, action ->
        val color = when {
          action.danger -> Theme.textRedColor()
          action.active -> Theme.getColor(ColorId.filling)
          tabs -> muted
          else -> accent
        }
        val label = word(action.label, if (tabs) 15 else 14, color, true).apply {
          gravity = Gravity.CENTER
          minHeight = dp(44)
          setPadding(dp(7), dp(6), dp(7), dp(6))
          if (action.icon != 0) {
            compoundDrawablePadding = dp(5)
            setCompoundDrawablesRelative(icon(action.icon, 18, color), null, null, null)
          }
        }
        val button = line().apply {
          gravity = Gravity.CENTER
          minimumHeight = dp(44)
          if (action.active || !tabs) background = GlassDrawable(GlassDrawable.SHAPE_ROUND,
            if (action.active) Glass.STYLE_TINT else Glass.STYLE_THUMB,
            if (action.active) ColorId.iconActive else ColorId.background, 0f, 14f).apply {
              autoStyle = false
              if (action.active) tintColorId = ColorId.iconActive
            }
          isSelected = action.active
          addView(label, LayoutParams(-2, -2))
          tap(action.fire)
        }
        row.addView(button, LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = dp(6) })
      }
      add(row, if (index == 0) top else 6)
    }
  }

  fun location(label: String, lat: Double, lon: Double) {
    caption("Map")
    title(label, 17, 3)
    val map = AgentMapView(ctx, lat, lon)
    box.addView(map, LayoutParams(-1, dp(204)).apply { topMargin = dp(10) })
    buttons(listOf(
      AgentButton("Zoom out", R.drawable.baseline_zoom_out_map_24) { map.changeZoom(-1) },
      AgentButton("Zoom in", R.drawable.baseline_zoom_in_24) { map.changeZoom(1) }
    ))
  }

  fun workflow(bundle: org.json.JSONObject, expanded: MutableSet<String>, go: (String) -> Unit) =
    add(buildAgentFlow(ctx, bundle, expanded, go))
}

internal data class AgentButton(val label: String, val icon: Int = 0, val active: Boolean = false,
                               val danger: Boolean = false, val fire: () -> Unit)

private class AgentTile(ctx: Context, private val gallery: SusGallery, private val index: Int,
                        private val visible: Int, private val redraw: () -> Unit) : View(ctx) {
  private val rect = RectF()
  init {
    outlineProvider = object : ViewOutlineProvider() {
      override fun getOutline(view: View, outline: Outline) {
        outline.setRoundRect(0, 0, view.width, view.height, Screen.dp(11f).toFloat())
      }
    }
    clipToOutline = true
  }
  override fun onDraw(canvas: Canvas) {
    rect.set(0f, 0f, width.toFloat(), height.toFloat())
    gallery.drawTile(canvas, index, visible, rect, context.cacheDir, redraw)
  }
}

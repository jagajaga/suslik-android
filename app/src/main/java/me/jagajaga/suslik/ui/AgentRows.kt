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
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import me.jagajaga.suslik.core.CardMedia
import me.jagajaga.suslik.ui.glass.Expressive
import me.jagajaga.suslik.ui.glass.ExpressiveWorkButton
import me.jagajaga.suslik.ui.glass.ExpressiveFill
import me.jagajaga.suslik.ui.glass.ExpressiveIcon
import me.jagajaga.suslik.ui.glass.ExpressiveSymbol
import me.jagajaga.suslik.ui.glass.ExpressiveText
import me.jagajaga.suslik.ui.glass.ExpressiveWave
import me.jagajaga.suslik.ui.glass.Symbols
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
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

/** What a group on an agent's page holds; the group's surface and inset are the page's (SusAgentsController.card). */
internal class AgentRows(private val box: LinearLayout, private val host: SusAgentsController) {
  private val ctx = box.context
  private val roles = Expressive.roles()
  private val ink = roles.onSurface
  private val muted = roles.onSurfaceVariant
  private val accent = roles.primary
  private fun dp(value: Int) = Screen.dp(value.toFloat())
  private fun vertical() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
  private fun line() = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
  private fun fill() = LayoutParams(0, -2, 1f)
  private fun add(view: View, top: Int = 0) {
    box.addView(view, LayoutParams(-1, -2).apply { topMargin = dp(top) })
  }

  private fun word(value: String, size: Float, color: Int = ink, bold: Boolean = false) = TextView(ctx).apply {
    text = value
    ExpressiveText.style(this, size, color, medium = bold)
    textDirection = View.TEXT_DIRECTION_FIRST_STRONG
  }

  private fun View.tap(fire: () -> Unit) {
    isFocusable = true
    setOnClickListener { fire() }
    foreground = RippleDrawable(ColorStateList.valueOf(Expressive.fade(ink, .1f)), null,
      ExpressiveFill.group { -1 })
  }

  fun click(fire: () -> Unit) = box.tap(fire)
  fun title(text: String, size: Float = 18f, top: Int = 0) = add(word(text, size, ink, true), top)
  fun text(text: String, top: Int = 4, strong: Boolean = false, lines: Int = Int.MAX_VALUE) {
    if (text.isBlank()) return
    add(word(text, if (strong) 14.5f else 14f, if (strong) ink else muted).apply {
      if (lines != Int.MAX_VALUE) {
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
      }
    }, top)
  }

  fun caption(value: String, top: Int = 0, positive: Boolean = true) {
    if (value.isNotBlank()) add(word(value, 13f, if (positive) Expressive.header() else muted, true), top)
  }

  fun divider() = add(View(ctx).apply {
    minimumHeight = 1
    setBackgroundColor(roles.outlineVariant)
  }, 8)

  fun fact(label: String, value: String) {
    if (value.isBlank()) return
    if (value.length > 78) {
      caption(label, 10, false)
      text(value, 1, true)
    } else {
      val row = line()
      row.gravity = Gravity.TOP
      row.addView(word(label, 14f, muted), LayoutParams(0, -2, .4f).apply { marginEnd = dp(12) })
      row.addView(word(value, 14.5f, ink, true), LayoutParams(0, -2, .6f))
      add(row, 7)
    }
  }

  fun heading(id: String, name: String, emoji: String, status: String, cost: String) {
    val row = line()
    val tone = ExpressiveText.toneOf(emoji)
    row.addView(ExpressiveIcon(ctx, emoji.ifEmpty { "🤖" }, ExpressiveText.shapeOf(id), 44f, tone.container(), tone.on()))
    val labels = vertical()
    labels.addView(word(name, 18f, ink, true))
    val under = line()
    under.addView(word(status, 13f, muted), fill())
    if (cost.isNotBlank()) under.addView(word(cost, 13f, ink, true).apply { setPadding(dp(8), 0, 0, 0) })
    labels.addView(under)
    row.addView(labels, fill().apply { marginStart = dp(10) })
    add(row)
  }

  /** How far the next check is: the list row's own wave. */
  fun wave(progress: Float) = add(AgentWave(ctx, progress), 2)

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
      row.addView(word(tags, 13f, accent, true).apply {
        if (matched == false) {
          gravity = Gravity.CENTER_VERTICAL
          compoundDrawablePadding = dp(4)
          setCompoundDrawablesRelative(ExpressiveSymbol(Symbols.INFO, Screen.dp(17f).toFloat(), accent, false), null, null, null)
        }
      }, fill())
      if (unread) row.addView(word("●  Unread", 12f, accent, true).apply { setPadding(dp(6), 0, 0, 0) })
      add(row)
    }
    title(name, if (detail) 18f else 16f, if (box.childCount == 0) 0 else 6)
    if (primary.isNotBlank() && primary != name) add(word(primary, if (detail) 20f else 16f, accent, true), 2)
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
    box.addView(images, LayoutParams(-1, dp(if (large) 194 else 120)).apply { bottomMargin = dp(8) })
  }

  /** Rows of [columns] buttons; [tabs]: one joined strip, the chosen part a full capsule (the chat's answer chips); One UI: words, the chosen one on a pill. */
  fun buttons(actions: List<AgentButton>, columns: Int = 2, tabs: Boolean = false, top: Int = 8) {
    val plain = tabs && Expressive.oneUi()
    actions.chunked(columns).forEachIndexed { index, group ->
      val row = line()
      group.forEachIndexed { i, action ->
        val (fill, ink) = when {
          plain -> if (action.active) Expressive.highlight() to roles.onSurface else 0 to roles.onSurfaceVariant
          action.danger -> roles.surfaceContainerHighest to ExpressiveText.danger()
          action.active -> Expressive.bubbleOut() to roles.onPrimary // the blue that carries white words in the dark
          else -> roles.secondaryContainer to roles.onSecondaryContainer
        }
        val left = if (i == 0) 19f else 6f
        val right = if (i == group.lastIndex) 19f else 6f
        row.addView(ExpressiveWorkButton(ctx, action.label, action.symbol, fill, ink,
          radii = if (tabs && !plain && !action.active) floatArrayOf(left, right, right, left) else null) { action.fire() }.apply {
          isSelected = action.active
        }, LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = dp(if (tabs) 2 else 6) })
      }
      add(row, if (index == 0) top else 6)
    }
  }

  fun location(label: String, lat: Double, lon: Double) {
    caption("Map")
    title(label, 16f, 2)
    val map = AgentMapView(ctx, lat, lon)
    box.addView(map, LayoutParams(-1, dp(204)).apply { topMargin = dp(10) })
    buttons(listOf(
      AgentButton("Zoom out") { map.changeZoom(-1) },
      AgentButton("Zoom in") { map.changeZoom(1) }
    ))
  }

  fun workflow(bundle: org.json.JSONObject, expanded: MutableSet<String>, go: (String) -> Unit) =
    add(buildAgentFlow(ctx, bundle, expanded, go))
}

internal data class AgentButton(val label: String, val symbol: Int = 0, val active: Boolean = false,
                               val danger: Boolean = false, val fire: () -> Unit)

/** The wave under a running agent's heading; it travels only while it is on screen. */
@android.annotation.SuppressLint("ViewConstructor")
private class AgentWave(ctx: Context, private val progress: Float) : View(ctx) {
  override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), Screen.dp(14f))
  override fun onDraw(canvas: Canvas) {
    val roles = Expressive.roles()
    ExpressiveWave.draw(canvas, 0f, width.toFloat(), height / 2f, progress, ExpressiveWave.phase(progress), roles.primary, roles.outlineVariant)
    if (ExpressiveWave.moves(progress) && isShown && windowVisibility == VISIBLE && hasWindowFocus()) postInvalidateDelayed(33L)
  }
  override fun onWindowFocusChanged(focus: Boolean) { super.onWindowFocusChanged(focus); if (focus) invalidate() }
}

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

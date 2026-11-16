/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.annotation.SuppressLint
import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import me.jagajaga.suslik.core.Markdown
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.unsorted.Settings

/**
 * A table or code block at its full width (suslik://view/table|code?d=…, the "Open table" / "Full width" links under a
 * bubble): monospace, never wrapped, scrolling both ways, pinch to zoom, selectable, Copy in the header. A table shows
 * as aligned columns; Copy gives its markdown. Owner, 2026-11-11: "fix monospace things, they always поехавшие".
 */
// feature: chat.code
class SusMonoViewer(context: Context, tdlib: Tdlib, private val kind: String, private val payload: String) :
  ViewController<Unit>(context, tdlib), Menu {

  private lateinit var text: TextView
  private var sizeDp = Settings.instance().chatFontSize - 1f

  override fun getId(): Int = R.id.controller_suslikMonoViewer
  override fun getName(): CharSequence = if (kind == "table") tr("Table", "Таблица") else tr("Code", "Код")
  override fun getBackButton(): Int = BackHeaderButton.TYPE_BACK
  override fun getMenuId(): Int = R.id.menu_suslikMonoViewer

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_suslikMonoViewer) {
      header.addButton(menu, R.id.menu_btn_suslikMonoCopy, R.drawable.baseline_content_copy_24, getHeaderIconColorId(), this, Screen.dp(49f))
    }
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    if (id == R.id.menu_btn_suslikMonoCopy) UI.copyText(payload, R.string.CopiedText)
  }

  /** What the viewer shows: a table as aligned columns, code as it is. */
  private fun shown(): String {
    if (kind != "table") return payload
    val t = Markdown.tables(payload).firstOrNull() ?: return payload
    return Markdown.renderAligned(t.header, t.rows, t.alignments)
  }

  @SuppressLint("ClickableViewAccessibility")
  override fun onCreateView(context: Context): View {
    val content = FrameLayout(context)
    content.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    ViewSupport.setThemedBackground(content, ColorId.background, this)

    text = TextView(context).apply {
      typeface = Fonts.getRobotoMono()
      setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp)
      setTextColor(Theme.textAccentColor())
      setHorizontallyScrolling(true)
      setTextIsSelectable(true)
      setLineSpacing(0f, 1.15f)
      text = shown()
      setPadding(Screen.dp(16f), Screen.dp(14f), Screen.dp(16f), Screen.dp(14f))
    }
    addThemeTextAccentColorListener(text)

    // The text on a glass card (as the option sheets), inset from the edges; it scrolls both ways inside it.
    val card = FrameLayout(context)
    val m = Screen.dp(me.jagajaga.suslik.ui.glass.Glass.SHEET_MARGIN_DP)
    if (me.jagajaga.suslik.ui.glass.Glass.on()) {
      card.background = me.jagajaga.suslik.ui.glass.GlassDrawable(me.jagajaga.suslik.ui.glass.GlassDrawable.SHAPE_ROUND,
        me.jagajaga.suslik.ui.glass.Glass.STYLE_DENSE, ColorId.filling, 0f, me.jagajaga.suslik.ui.glass.Glass.SHEET_RADIUS_DP).also { it.overContent = true }
      card.clipToOutline = true
    } else {
      ViewSupport.setThemedBackground(card, ColorId.filling, this)
    }
    val horizontal = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = true; isFillViewport = true }
    horizontal.addView(text, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    card.addView(horizontal, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
      override fun onScale(d: ScaleGestureDetector): Boolean {
        sizeDp = (sizeDp * d.scaleFactor).coerceIn(7f, 40f)
        text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp)
        return true
      }
    })
    val vertical = object : ScrollView(context) {
      override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        scale.onTouchEvent(ev)
        if (scale.isInProgress) return true
        return super.dispatchTouchEvent(ev)
      }
    }
    vertical.clipToPadding = false
    vertical.setPadding(m, Screen.dp(12f), m, m + Screen.dp(24f)) // the content already starts under the header
    vertical.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
    content.addView(vertical, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    android.util.Log.i("Suslik", "mono viewer: $kind, ${shown().lines().size} lines, widest ${shown().lines().maxOfOrNull { Markdown.width(it) } ?: 0}")
    return content
  }

  companion object {
    /** suslik://view/<kind>?d=… */
    @JvmStatic
    fun open(activity: MainActivity, kind: String?, data: String?) {
      val payload = data?.let { Markdown.viewPayload(it) } ?: return
      activity.navigation().navigateTo(SusMonoViewer(activity, activity.currentTdlib(), kind ?: "code", payload))
    }
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.text.StaticLayout
import android.text.TextUtils
import android.util.TypedValue
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import me.jagajaga.suslik.ui.glass.GlassPill
import me.jagajaga.suslik.core.OpenOrder
import me.jagajaga.suslik.core.ReadyText
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusLink
import me.vkryl.android.widget.FrameLayoutFix
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.R
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen

/**
 * What a late answer offers instead of moving him (feature deeplinks, [OpenOrder]): the app's glass pill ([GlassPill],
 * as the chat list's), centred just above the message field (above the keyboard and the system bar elsewhere): an icon,
 * "<chat title> is ready" (two lines before it is cut), Open (Open link for a web page) and ✕. It never takes the
 * keyboard or the screen; as wide as its words, up to the message field's width (the Mac's notice looks the same).
 * One at a time; gone after [OpenOrder.KEEP_MS], on ✕ or Open, or when a newer request comes.
 * Open is a new tap: it rechecks the sign-in. With no screen of the app in front, it is offered when the app comes back
 * (within [OpenOrder.KEEP_MS]).
 */
// feature: deeplinks
object SusOpenNotice {
  private const val TAG = "Suslik"

  /** What an answer opens. */
  sealed class Opening {
    /** A chat (an Inbox item's seeded chat), named by its title. */
    data class Chat(val chatId: Long, val title: String?) : Opening()
    /** A page of the app (a link). */
    data class AppLink(val link: SusLink) : Opening()
    /** A web page, in the browser. */
    data class Web(val url: String) : Opening()
  }

  private var shown: android.view.View? = null
  private var waiting: Pair<OpenOrder.Ticket, Opening>? = null

  /** The answer is in time ([OpenOrder.Decision.MOVE]): opens it on the screen in front, or offers it once there is one. */
  fun open(ticket: OpenOrder.Ticket, opening: Opening) {
    val a = front() ?: return later(ticket, opening)
    Log.i(TAG, "open ${kind(opening)}: moved")
    act(a, opening)
  }

  /** The answer is late ([OpenOrder.Decision.NOTICE]): offers it, leaving him where he is. */
  fun offer(ticket: OpenOrder.Ticket, opening: Opening) {
    val a = front() ?: return later(ticket, opening)
    show(a, ticket, opening)
  }

  /** MainActivity came to the front: an answer that came while it wasn't is offered now, if still in time. */
  @JvmStatic
  fun resumed(activity: MainActivity) {
    val (ticket, opening) = waiting ?: return
    waiting = null
    if (OpenOrder.shared().expired(ticket) || ticket.number < OpenOrder.shared().newest()) return
    show(activity, ticket, opening)
  }

  /** A newer request: the notice of an older one goes. */
  fun dismiss() {
    waiting = null
    val strip = shown ?: return
    shown = null
    strip.animate().alpha(0f).setDuration(150).withEndAction { (strip.parent as? ViewGroup)?.removeView(strip) }.start()
  }

  /** The current MainActivity, in front (the one a tap was made in may be gone: a rotation, a theme change). */
  private fun front(): MainActivity? =
    (UI.getUiContext() as? MainActivity)?.takeIf { it.activityState == UI.State.RESUMED && !it.isFinishing }

  private fun later(ticket: OpenOrder.Ticket, opening: Opening) {
    Log.i(TAG, "open ${kind(opening)}: offered later")
    waiting = ticket to opening
  }

  private fun kind(o: Opening) = when (o) { is Opening.Chat -> "chat"; is Opening.AppLink -> "page"; is Opening.Web -> "web" }

  private fun act(a: MainActivity, o: Opening) {
    when (o) {
      is Opening.Chat -> a.suslikOpenChat(o.chatId, 0)
      is Opening.AppLink -> SusLinks.route(a, o.link)
      is Opening.Web -> runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(o.url))) }
    }
  }

  /** The chat's title, when it names a chat. */
  private fun title(a: MainActivity, o: Opening): String? = when (o) {
    is Opening.Chat -> o.title
    is Opening.AppLink -> if (o.link.kind == SusLink.Kind.CHAT) a.currentTdlib().chat(o.link.chatId)?.title else null
    is Opening.Web -> null
  }?.takeIf { it.isNotBlank() }

  private fun text(a: MainActivity, o: Opening): String {
    if (o is Opening.Web) return SusStrings.get(SusStrings.OPEN_READY_LINK)
    val title = title(a, o) ?: return SusStrings.get(SusStrings.OPEN_READY_PAGE)
    return String.format(SusStrings.get(SusStrings.OPEN_READY_CHAT), title)
  }

  private fun show(a: MainActivity, ticket: OpenOrder.Ticket, o: Opening) {
    dismiss()
    Log.i(TAG, "open ${kind(o)}: notice")
    val chat = a.navigation()?.currentStackItem as? org.thunderdog.challegram.ui.MessagesController
    // As wide as its words need, up to the message field's width: the title wraps to two lines before it is cut.
    val widest = (chat?.bottomWrap?.width?.takeIf { it > 0 } ?: a.getRootView().width) - Screen.dp(16f)
    val pill = object : LinearLayout(a) {
      override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val cap = minOf(MeasureSpec.getSize(widthSpec), widest)
        super.onMeasure(MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST), heightSpec)
      }
    }
    pill.orientation = LinearLayout.HORIZONTAL
    pill.gravity = Gravity.CENTER_VERTICAL
    pill.minimumHeight = Screen.dp(GlassPill.HEIGHT_DP)
    pill.setPadding(Screen.dp(16f), Screen.dp(4f), Screen.dp(6f), Screen.dp(4f))
    pill.background = GlassPill.overMessages() // the app's one pill (the chat list's), solid over the messages

    val icon = ImageView(a)
    icon.setImageResource(if (o is Opening.Web) R.drawable.baseline_link_24 else R.drawable.baseline_chat_bubble_24)
    icon.colorFilter = PorterDuffColorFilter(Theme.getColor(ColorId.iconActive), PorterDuff.Mode.SRC_IN)
    pill.addView(icon, LinearLayout.LayoutParams(Screen.dp(20f), Screen.dp(20f)))

    val words = TextView(a)
    words.text = text(a, o)
    // Too long for two lines: only the title is cut, " is ready" stays (core ReadyText).
    val title = title(a, o)
    if (title != null) {
      words.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
        val t = v as TextView
        val width = t.width - t.totalPaddingLeft - t.totalPaddingRight
        val layout = t.layout ?: return@addOnLayoutChangeListener
        if (width <= 0 || layout.getEllipsisCount(layout.lineCount - 1) == 0) return@addOnLayoutChangeListener
        val fitted = ReadyText.fit(title, SusStrings.get(SusStrings.OPEN_READY_CHAT)) { s ->
          StaticLayout.Builder.obtain(s, 0, s.length, t.paint, width).build().lineCount <= 2
        }
        if (fitted != t.text.toString()) t.post { t.text = fitted }
      }
    }
    words.typeface = Fonts.getRobotoMedium()
    words.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
    words.setTextColor(Theme.getColor(ColorId.text))
    words.maxLines = 2
    words.ellipsize = TextUtils.TruncateAt.END
    pill.addView(words, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
      leftMargin = Screen.dp(10f)
      rightMargin = Screen.dp(4f)
    })

    val open = TextView(a)
    open.text = SusStrings.get(if (o is Opening.Web) SusStrings.OPEN_LINK else SusStrings.OPEN)
    open.typeface = Fonts.getRobotoMedium()
    open.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
    open.setTextColor(Theme.getColor(ColorId.textLink))
    open.gravity = Gravity.CENTER
    open.setPadding(Screen.dp(10f), 0, Screen.dp(10f), 0)
    open.setOnClickListener {
      dismiss()
      tapped(a, ticket, o)
    }
    pill.addView(open, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Screen.dp(36f)))

    val close = ImageView(a)
    close.setImageResource(R.drawable.baseline_close_24)
    close.scaleType = ImageView.ScaleType.CENTER
    close.colorFilter = PorterDuffColorFilter(Theme.getColor(ColorId.icon), PorterDuff.Mode.SRC_IN)
    close.contentDescription = "Hide"
    close.setOnClickListener { dismiss() }
    pill.addView(close, LinearLayout.LayoutParams(Screen.dp(36f), Screen.dp(36f)))

    // Its own strip at the window's foot, centred, with room for the pill's shadow; lifted once laid out.
    val strip = FrameLayoutFix(a)
    strip.clipChildren = false
    strip.clipToPadding = false
    strip.setPadding(0, Screen.dp(6f), 0, Screen.dp(6f))
    strip.addView(pill, FrameLayoutFix.newParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
    strip.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
    strip.alpha = 0f
    a.addToRoot(strip, true)
    shown = strip
    // Placed once laid out, by moving it: the root lays its children out by the window's insets, not their margins.
    strip.post {
      val at = IntArray(2)
      pill.getLocationOnScreen(at)
      strip.translationY = minOf(0, footY(a) - (at[1] + pill.height)).toFloat()
      strip.animate().alpha(1f).setDuration(180).start()
    }
    UI.post({ if (shown === strip) dismiss() }, OpenOrder.KEEP_MS)
  }

  /** Where the notice's foot goes, on the screen: above the keyboard and the system bar, and in a chat above the message field. */
  private fun footY(a: MainActivity): Int {
    val visible = Rect()
    a.getRootView().getWindowVisibleDisplayFrame(visible)
    var y = visible.bottom
    // In a chat: above the message field's capsule (drawn around the field: the field's top, less its margin).
    val chat = a.navigation()?.currentStackItem as? org.thunderdog.challegram.ui.MessagesController
    for (v in listOfNotNull(chat?.suslikInputView, chat?.bottomWrap)) {
      if (v.visibility != android.view.View.VISIBLE || v.height <= 0 || !v.isAttachedToWindow) continue
      val f = IntArray(2)
      v.getLocationOnScreen(f)
      y = minOf(y, f[1] - org.thunderdog.challegram.tool.Screen.dp(8f))
    }
    Log.i(TAG, "open notice: foot at $y (window ${visible.bottom})")
    return y
  }

  /** Open: a new tap, in the sign-in the answer came for (else nothing). */
  private fun tapped(a: MainActivity, ticket: OpenOrder.Ticket, o: Opening) {
    if (ticket.signIn != null && ticket.signIn != SusEngine.signIn()?.id) {
      Log.i(TAG, "open ${kind(o)}: another sign-in now, not opened")
      return
    }
    when (o) {
      is Opening.Web -> act(a, o)
      is Opening.Chat -> a.startActivity(SusLinks.intent(a, SusLink.chat(o.chatId, 0), ticket.signIn))
      is Opening.AppLink -> a.startActivity(if (ticket.signIn != null) SusLinks.intent(a, o.link, ticket.signIn) else SusLinks.intent(a, o.link))
    }
  }
}

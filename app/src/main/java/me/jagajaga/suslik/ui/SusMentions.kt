/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.URLSpan
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.FileList
import me.jagajaga.suslik.core.Find
import me.jagajaga.suslik.core.Mentions
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.BaseActivity
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.data.InlineResult
import org.thunderdog.challegram.data.InlineResultSusMention
import org.thunderdog.challegram.data.InlineResultSusMentionTypes
import org.thunderdog.challegram.mediaview.MediaViewController
import org.thunderdog.challegram.mediaview.data.MediaItem
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.UI

/**
 * A mention token in the composer (gateway docs/MENTIONS.md): "@Label" in the link colour, no underline. It is a
 * [URLSpan] whose URL is [Mentions.composerUrl], so Telegram X keeps it as a TextUrl entity through its output text,
 * drafts and copy/paste, and the engine turns it into the message's `mentions` ([Mentions.fromEntities]).
 */
// mentions-marker (feature id after the registry merge)
class SusMentionSpan(url: String, val expected: String) : URLSpan(url) {
  override fun updateDrawState(ds: TextPaint) {
    ds.color = Theme.getColor(ColorId.textLink)
    ds.isUnderlineText = false
    ds.isFakeBoldText = false
  }

  override fun onClick(widget: View) {
    // A token in the field is not a link to follow: a tap only places the caret.
  }
}

/** The composer's side of @-mentions: tokens (insert, keep atomic, caret over them) and the picker's requests. */
object SusMentions {
  /** [start, end) of every token in [cs]. */
  @JvmStatic
  fun tokens(cs: CharSequence?): Array<IntArray> {
    if (cs !is Spanned) return emptyArray()
    return cs.getSpans(0, cs.length, URLSpan::class.java)
      .filter { Mentions.isComposerUrl(it.url) }
      .map { intArrayOf(cs.getSpanStart(it), cs.getSpanEnd(it)) }
      .filter { it[0] in 0 until it[1] }
      .toTypedArray()
  }

  /**
   * Puts [item]'s token over [start, end) (the "@" and the query) followed by a space; returns where the caret goes.
   */
  @JvmStatic
  fun insert(e: Editable, start: Int, end: Int, item: Mentions.Item): Int {
    val s = start.coerceIn(0, e.length)
    val en = end.coerceIn(s, e.length)
    val token = Mentions.tokenText(item.label)
    val b = SpannableStringBuilder(token)
    b.setSpan(SusMentionSpan(Mentions.composerUrl(item.ref, item.t), token), 0, token.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    val spaceAfter = en < e.length && e[en] == ' '
    if (!spaceAfter) b.append(' ')
    guarding = true
    try {
      android.view.inputmethod.BaseInputConnection.removeComposingSpans(e)
      e.replace(s, en, b)
    } finally {
      guarding = false
    }
    android.util.Log.i("Suslik", "mention inserted ${item.type} ${item.ref}" + if (item.t > 0) " t=${item.t}" else "")
    return (s + token.length + 1).coerceAtMost(e.length)
  }

  private var guarding = false
  /** Keyboard calls logged after a token went (emulator check of one-Backspace removal). */
  private var traceAfterToken = 0

  /**
   * After every change: a token comes back from a draft or a paste as a plain link span (made a token again); a token
   * with characters deleted goes as a whole (one Backspace); one whose text changed otherwise becomes plain text.
   */
  @JvmStatic
  fun guard(e: Editable): Boolean {
    if (guarding) return false
    guarding = true
    var changed = false
    try {
      for (span in e.getSpans(0, e.length, URLSpan::class.java)) {
        if (span is SusMentionSpan || !Mentions.isComposerUrl(span.url)) continue
        val s = e.getSpanStart(span)
        val en = e.getSpanEnd(span)
        e.removeSpan(span)
        if (s in 0 until en && e[s] == '@') e.setSpan(SusMentionSpan(span.url, e.subSequence(s, en).toString()), s, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      }
      for (span in e.getSpans(0, e.length, SusMentionSpan::class.java)) {
        val s = e.getSpanStart(span)
        val en = e.getSpanEnd(span)
        if (s < 0 || en <= s) {
          e.removeSpan(span)
          continue
        }
        when (Mentions.tokenEdit(span.expected, e.subSequence(s, en).toString())) {
          Mentions.Edit.KEEP -> {}
          Mentions.Edit.REMOVE -> {
            // The keyboard's word being composed would otherwise go on from offsets that are gone (it deleted more).
            android.view.inputmethod.BaseInputConnection.removeComposingSpans(e)
            e.removeSpan(span)
            e.delete(s, en)
            changed = true
            android.util.Log.i("Suslik", "mention token removed (key)")
          }
          Mentions.Edit.PLAIN -> {
            e.removeSpan(span)
            changed = true
          }
        }
      }
    } finally {
      guarding = false
    }
    return changed
  }

  /** The token that ends exactly at [caret], or null. */
  @JvmStatic
  fun tokenEndingAt(cs: CharSequence?, caret: Int): IntArray? = tokens(cs).firstOrNull { it[1] == caret }

  /**
   * Backspace as a key (hardware keyboard, a keyboard sending DEL): right after a token it removes all of it.
   * True when it did.
   */
  @JvmStatic
  fun backspace(e: Editable, selStart: Int, selEnd: Int): Boolean {
    if (selStart != selEnd) return false
    val t = tokenEndingAt(e, selStart) ?: return false
    android.view.inputmethod.BaseInputConnection.removeComposingSpans(e)
    guarding = true
    try {
      e.delete(t[0], t[1])
    } finally {
      guarding = false
    }
    android.util.Log.i("Suslik", "mention token removed (ime delete)")
    return true
  }

  /**
   * The keyboard's own edits keep tokens whole: a delete that reaches into a token takes all of it (one Backspace),
   * and the keyboard never composes a word inside a token (it would edit the token's letters from its own copy).
   */
  @JvmStatic
  fun wrap(target: android.view.inputmethod.InputConnection?, view: android.widget.EditText): android.view.inputmethod.InputConnection? {
    if (target == null) return null
    fun trace(what: String) {
      if (tokens(view.text).isNotEmpty() || traceAfterToken > 0) {
        if (tokens(view.text).isEmpty()) traceAfterToken--
        else traceAfterToken = 6
        android.util.Log.i("Suslik", "mention ime $what sel=${view.selectionStart}-${view.selectionEnd} len=${view.text.length}")
      }
    }
    return object : android.view.inputmethod.InputConnectionWrapper(target, true) {
      override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean { trace("commit '${text}'"); return super.commitText(text, newCursorPosition) }
      override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean { trace("compose '${text}'"); return super.setComposingText(text, newCursorPosition) }
      override fun finishComposingText(): Boolean { trace("finish"); return super.finishComposingText() }
      override fun sendKeyEvent(event: android.view.KeyEvent?): Boolean { trace("key ${event?.keyCode} ${event?.action}"); return super.sendKeyEvent(event) }
      override fun setSelection(start: Int, end: Int): Boolean { trace("select $start-$end"); return super.setSelection(start, end) }
      override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        trace("delete $beforeLength,$afterLength")
        val e = view.text
        val sel = view.selectionStart
        val selEnd = view.selectionEnd
        if (sel >= 0 && sel == selEnd && beforeLength > 0) {
          val from = sel - beforeLength
          val hit = tokens(e).filter { it[1] > from && it[0] < sel }.minByOrNull { it[0] }
          if (hit != null && hit[0] < from) {
            android.util.Log.i("Suslik", "mention token removed (after edit)")
            return super.deleteSurroundingText(sel - hit[0], afterLength)
          }
        }
        return super.deleteSurroundingText(beforeLength, afterLength)
      }

      override fun setComposingRegion(start: Int, end: Int): Boolean {
        trace("region $start-$end")
        val a = minOf(start, end)
        val b = maxOf(start, end)
        if (tokens(view.text).any { it[0] < b && it[1] > a }) return finishComposingText()
        return super.setComposingRegion(start, end)
      }
    }
  }

  /** Where a collapsed caret at [pos] should be (stepping over a token from [prev]). */
  @JvmStatic
  fun snap(cs: CharSequence?, pos: Int, prev: Int): Int {
    if (cs !is Spanned) return pos
    for (t in tokens(cs)) {
      val p = Mentions.snap(t[0], t[1], pos, prev)
      if (p != pos) return p
    }
    return pos
  }

  /** Opens a mentioned file (a link `suslik://file/<id>?name=`): its message's file, as its bubble opens it. */
  @JvmStatic
  fun openFile(activity: MainActivity, fileId: String, name: String?) {
    val owner = activity.navigation()?.currentStackItem
    if (name.isNullOrEmpty() || owner == null) {
      SusLinks.route(activity, me.jagajaga.suslik.core.SusLink.files())
      return
    }
    SusApi.call("GET", FileList.path(0, null, name), null) { json, err ->
      val entry = json?.let { runCatching { FileList.parse(JSONObject(it).toString()) }.getOrNull() }?.firstOrNull { it.fileId == fileId }
      if (entry == null) {
        if (err != null) android.util.Log.w("Suslik", "mention file: $err")
        UI.post { if (!owner.isDestroyed) SusLinks.route(activity, me.jagajaga.suslik.core.SusLink.files()) }
        return@call
      }
      owner.tdlib().client().send(TdApi.GetMessage(entry.chatId, entry.tdMessageId())) { r ->
        UI.post {
          if (owner.isDestroyed) return@post
          if (r !is TdApi.Message) {
            UI.showToast((r as? TdApi.Error)?.message ?: tr("The file is not available", "Файл недоступен"), Toast.LENGTH_SHORT)
            return@post
          }
          android.util.Log.i("Suslik", "mention open file $fileId")
          if (r.content is TdApi.MessagePhoto || r.content is TdApi.MessageVideo) {
            MediaItem.valueOf(owner.context(), owner.tdlib(), r)?.let { MediaViewController.openFromMedia(owner, it, null, false) }
          } else {
            SusShare.openWith(owner, r)
          }
        }
      }
    }
  }
}

/**
 * The @-mention picker over the composer (Telegram X's mention list, [org.thunderdog.challegram.helper.InlineSearchContext]):
 * debounced GET /api/v1/mentions for the "@" the caret is in, stale answers dropped, the type chips on top, the rows
 * below; [show] and [hide] are the list's own.
 */
// mentions-marker (feature id after the registry merge)
class SusMentionPicker(
  private val context: BaseActivity,
  private val tdlib: Tdlib,
  private val chatId: () -> Long,
  private val show: (ArrayList<InlineResult<*>>) -> Unit,
  private val hide: () -> Unit,
) {
  private val handler = Handler(Looper.getMainLooper())
  private val requests = Find.Requests()
  private val session = Mentions.Session()
  private var trigger: Mentions.Trigger? = null
  private var chip: String? = null
  private var chipScroll = 0f
  private var pending: Runnable? = null
  private var shown = false

  /** The caret is in [t]'s query: ask (after a pause while typing). */
  fun update(t: Mentions.Trigger) {
    val old = trigger
    if (old == null || old.start != t.start) {
      chip = null
      chipScroll = 0f
    }
    session.at(t.start)
    trigger = t
    if (!session.keepOpen(t.query)) {
      close()
      return
    }
    val type = t.type ?: chip
    val n = requests.begin(t.raw + "\u0000" + (type ?: ""))
    pending?.let { handler.removeCallbacks(it) }
    val r = Runnable { request(n, t, type) }
    pending = r
    handler.postDelayed(r, if (!shown || t.query.isEmpty()) 0 else Mentions.DEBOUNCE_MS)
  }

  private fun request(n: Long, t: Mentions.Trigger, type: String?) {
    pending = null
    SusApi.call("GET", Mentions.path(t.query, type, chatId()), null) { json, err ->
      val result = json?.let { runCatching { Mentions.parse(it) }.getOrNull() }
      UI.post {
        if (!requests.isCurrent(n)) return@post
        if (result == null) {
          android.util.Log.w("Suslik", "mentions: ${err ?: "bad answer"}")
          return@post
        }
        session.found(t.query, result.items.size)
        android.util.Log.i("Suslik", "mentions: ${result.items.size} for '${t.query}' type=${type ?: "all"}")
        val list = ArrayList<InlineResult<*>>()
        if (result.items.isNotEmpty() || type != null) {
          val chips = InlineResultSusMentionTypes(context, tdlib, result.types, type, chipScroll) { picked ->
            chipsShown?.let { chipScroll = it.scrollX() }
            chip = picked
            android.util.Log.i("Suslik", "mentions: type chip ${picked ?: "all"}")
            trigger?.let { update(it) }
          }
          list.add(chips)
        }
        for (item in result.items) list.add(InlineResultSusMention(context, tdlib, item).setTarget(t.start, t.end))
        if (list.isEmpty()) {
          shown = false
          hide()
        } else {
          shown = true
          (list[0] as? InlineResultSusMentionTypes)?.let { chipsShown = it }
          show(list)
        }
      }
    }
  }

  private var chipsShown: InlineResultSusMentionTypes? = null

  /** Nothing in flight counts any more; the list goes. */
  fun close() {
    cancel()
    chipsShown?.let { chipScroll = it.scrollX() }
    trigger = null
    if (shown) hide()
    shown = false
  }

  /** Requests in flight and waiting are dropped (the text changed). */
  fun cancel() {
    requests.cancel()
    pending?.let { handler.removeCallbacks(it) }
    pending = null
  }
}

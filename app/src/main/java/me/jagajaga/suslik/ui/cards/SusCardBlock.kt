/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.cards

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import me.jagajaga.suslik.core.Card
import me.jagajaga.suslik.core.CardDraft
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.glass.Glass
import me.jagajaga.suslik.ui.glass.GlassDrawable
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.TogglerView
import org.thunderdog.challegram.component.chat.MessageView
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Drawables
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.widget.CheckBoxView
import org.thunderdog.challegram.widget.RadioView
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * An interactive card (choice, checklist, form, confirm; sus [Card]) drawn under the bot's bubble on the message's
 * own canvas, as Telegram X draws an inline keyboard there (TGMessage: height, draw, touch next to TGInlineKeyboard).
 * design/mockups/interactive 01–05: a glass card ([GlassDrawable]) with Telegram X's checkbox, radio and toggle
 * ([CheckBoxView.drawStatic], [RadioView.drawStatic], [TogglerView.drawStatic]), theme colours and Roboto. Its height
 * depends only on the card and the width, never on what is picked, so ticking never moves the chat.
 *
 * What is picked lives in [CardDraft.of] (kept while scrolling and shared with the bottom sheet, [SusCardSheet]).
 * Answers go to the engine ([SusFunctions.AnswerCard]); the frozen card comes back as a new reply markup.
 */
// feature: chat.cards
class SusCardBlock(private val msg: TGMessage) {
  private var card: Card? = null
  private var messageId = 0L
  private var width = 0
  private var height = 0
  private val rows = ArrayList<Row>()
  private var pressed: Row? = null
  private var pressedTarget = -1
  private var downX = 0f
  private var downY = 0f

  fun isEmpty() = card == null
  fun getWidth() = width
  fun getHeight() = height

  fun clear() {
    card = null
    rows.clear()
    height = 0
  }

  fun set(card: Card, messageId: Long, maxWidth: Int) {
    val same = this.card?.json == card.json && this.width == maxWidth
    this.card = card
    this.messageId = messageId
    if (same) return
    this.width = maxWidth
    layout(card)
  }

  private val draft: CardDraft? get() = card?.let { CardDraft.of(it) }

  // ---------------------------------------------------------------- layout

  /** One horizontal band of the card, top [y], height [h]. Targets are tappable rects inside it (block coordinates). */
  private abstract inner class Row(val kind: Int) {
    var y = 0
    var h = 0
    val targets = ArrayList<RectF>()
    open fun tap(index: Int) {}
    abstract fun draw(c: Canvas, d: CardDraft)
  }

  private fun layout(card: Card) {
    rows.clear()
    val d = CardDraft.of(card)
    val w = width
    var y = 0
    fun add(r: Row) { r.y = y; y += r.h; rows.add(r) }
    when (card.kind) {
      Card.CHECKLIST -> {
        add(HeaderRow(card, w, links = !d.frozen()))
        add(Separator(full = true))
        val all = card.items
        val maxFull = if (d.frozen()) 3 else 5
        val full = if (all.size <= maxFull + 1) all.size else maxFull
        for (i in 0 until full) {
          if (i > 0) add(Separator(full = false))
          add(ItemRow(all[i], partial = false))
        }
        if (full < all.size) { add(Separator(full = false)); add(ItemRow(all[full], partial = true)) }
        add(Separator(full = true))
        add(if (d.frozen()) FrozenFooter(card, w, showAll = full < all.size) else Footer(card, w, showAll = full < all.size))
      }
      Card.CHOICE -> {
        if (d.frozen()) { add(HeaderRow(card, w, links = false)); add(Separator(full = true)) }
        card.options.forEachIndexed { i, o ->
          if (i > 0) add(Separator(full = false))
          add(OptionRow(o))
        }
        add(Separator(full = true))
        add(if (d.frozen()) FrozenFooter(card, w) else Footer(card, w, showAll = false))
      }
      Card.FORM -> {
        add(HeaderRow(card, w, links = false))
        var i = 0
        val f = card.fields
        while (i < f.size) {
          val a = f[i]
          if (a.type == Card.TOGGLE) { add(ToggleRow(a, w)); i++; continue }
          val b = f.getOrNull(i + 1)
          if (short(a) && b != null && short(b)) { add(FieldRow(listOf(a, b), w)); i += 2 } else { add(FieldRow(listOf(a), w)); i++ }
        }
        add(Gap(dp(4f)))
        add(Separator(full = true))
        add(if (d.frozen()) FrozenFooter(card, w) else Footer(card, w, showAll = false))
      }
      Card.CONFIRM -> {
        add(ConfirmHead(card, w))
        if (d.frozen()) { add(Gap(dp(10f))); add(Separator(full = true)); add(FrozenFooter(card, w)) } else add(Footer(card, w, showAll = false, top = dp(12f)))
      }
    }
    height = y
  }

  private fun short(f: Card.Field) = f.type == Card.NUMBER || f.type == Card.DATE || f.type == Card.TIME || f.type == Card.DATETIME

  // ---------------------------------------------------------------- rows

  private inner class Gap(size: Int) : Row(0) {
    init { h = size }
    override fun draw(c: Canvas, d: CardDraft) {}
  }

  private inner class Separator(val full: Boolean) : Row(0) {
    init { h = max(1, Screen.separatorSize()) }
    override fun draw(c: Canvas, d: CardDraft) {
      fill.color = separatorColor()
      c.drawRect(if (full) 0f else dp(50f).toFloat(), y.toFloat(), width.toFloat(), (y + h).toFloat(), fill)
    }
  }

  /** Title (wraps), the count / the card's text / "Answered · 17:14" under it; All · None or the "Answered" chip on the right. */
  private inner class HeaderRow(val card: Card, w: Int, val links: Boolean) : Row(1) {
    val title: StaticLayout
    val allW = medium(14f).measureText(tr("All", "Все"))
    val noneW = medium(14f).measureText(tr("None", "Ничего"))
    val chipText = tr("Answered", "Отвечено")
    val chipW = dp(7f) + dp(15f) + dp(5f) + medium(12.5f).measureText(chipText) + dp(9f)
    val subtitle: StaticLayout?
    init {
      val right = if (links) allW + noneW + dp(14f) + dp(8f) else if (card.answered()) chipW + dp(10f) else 0f
      val tw = max(dp(80f), (w - dp(16f) - dp(14f) - right).roundToInt())
      title = layoutOf(card.title, medium(15.5f), tw)
      val sub = when {
        card.kind == Card.CHECKLIST -> null // the live count, drawn per frame
        card.text.isNotEmpty() -> card.text
        else -> null
      }
      subtitle = sub?.let { layoutOf(it, regular(13f), tw) }
      val subH = if (card.kind == Card.CHECKLIST) dp(18f) else subtitle?.height?.plus(dp(1f)) ?: 0
      h = dp(12f) + title.height + subH + dp(10f)
      if (links) {
        val cy = h / 2f
        val nx = w - dp(14f) - noneW - dp(4f)
        targets.add(RectF(nx - allW - dp(14f) - dp(4f), cy - dp(20f), nx - dp(6f), cy + dp(20f)))
        targets.add(RectF(nx - dp(6f), cy - dp(20f), w.toFloat(), cy + dp(20f)))
      }
    }

    override fun tap(index: Int) {
      val d = draft ?: return
      if (d.setAll(index == 0)) msg.invalidate()
    }

    override fun draw(c: Canvas, d: CardDraft) {
      val x = dp(16f).toFloat()
      var ty = (y + dp(12f)).toFloat()
      c.save(); c.translate(x, ty); paintFor(title).color = textColor(); title.draw(c); c.restore()
      ty += title.height
      if (card.kind == Card.CHECKLIST) {
        val p = regular(13f); p.color = lightColor()
        line(c, d.countText(ru()), x, ty, dp(18f), p, title.width.toFloat())
      } else subtitle?.let { s ->
        c.save(); c.translate(x, ty + dp(1f)); paintFor(s).color = lightColor(); s.draw(c); c.restore()
      }
      val cy = y + h / 2f
      if (links) {
        val p = medium(14f); p.color = accent()
        val nx = width - dp(14f) - noneW - dp(4f)
        p.alpha = if (pressedIs(this, 1)) 0x80 else 0xFF
        baseline(c, tr("None", "Ничего"), nx, cy, p)
        p.alpha = if (pressedIs(this, 0)) 0x80 else 0xFF
        baseline(c, tr("All", "Все"), nx - allW - dp(14f), cy, p)
      } else if (card.answered()) {
        val r = RectF(width - dp(14f) - chipW, cy - dp(12f), width - dp(14f).toFloat(), cy + dp(12f))
        glass(c, chipGlass, r)
        val ic = dp(15f)
        icon(c, R.drawable.baseline_check_18, r.left + dp(7f), cy - ic / 2f, ic, accent())
        val p = medium(12.5f); p.color = accent()
        baseline(c, chipText, r.left + dp(7f) + ic + dp(5f), cy, p)
      }
    }
  }

  /** A checklist row: checkbox, label (bold) with meta on the right, detail's first line, the rest of it lighter. */
  private inner class ItemRow(val item: Card.Item, val partial: Boolean) : Row(2) {
    val lines = item.detail.split('\n', limit = 2).map { it.trim() }.filter { it.isNotEmpty() }
    init {
      val full = dp(9f) + dp(20f) + (if (lines.isNotEmpty()) dp(19f) else 0) + (if (lines.size > 1) dp(18f) else 0) + dp(9f)
      h = if (partial) dp(34f) else max(dp(44f), full)
      if (!partial) targets.add(RectF(0f, 0f, 0f, 0f))
    }

    override fun tap(index: Int) {
      val d = draft ?: return
      if (d.toggle(item.id)) msg.invalidate()
    }

    override fun draw(c: Canvas, d: CardDraft) {
      val frozen = d.frozen()
      val a = if (partial) .35f else 1f
      val s = c.save()
      c.clipRect(0, y, width, y + h)
      if (pressedIs(this, 0)) { fill.color = pressColor(); c.drawRect(0f, y.toFloat(), width.toFloat(), (y + h).toFloat(), fill) }
      val box = dp(20f)
      CheckBoxView.drawStatic(c, dp(17f).toFloat(), (y + dp(9f) + dp(1f)).toFloat(), box, if (d.isChecked(item.id)) 1f else 0f, a * (if (frozen) .55f else 1f), false)
      val x = dp(50f).toFloat()
      val right = width - dp(14f).toFloat()
      var ty = (y + dp(9f)).toFloat()
      val mp = regular(12.5f); mp.color = withAlpha(lightColor(), a)
      val metaW = if (item.meta.isNotEmpty()) mp.measureText(item.meta) + dp(8f) else 0f
      val lp = medium(15f); lp.color = withAlpha(textColor(), a)
      line(c, item.label, x, ty, dp(20f), lp, right - x - metaW)
      if (item.meta.isNotEmpty()) line(c, item.meta, right - metaW + dp(8f), ty + dp(1f), dp(20f), mp, metaW)
      ty += dp(20f)
      if (lines.isNotEmpty()) {
        val p = regular(14.5f); p.color = withAlpha(textColor(), a)
        line(c, lines[0], x, ty, dp(19f), p, right - x); ty += dp(19f)
      }
      if (lines.size > 1) {
        val p = regular(13.5f); p.color = withAlpha(lightColor(), a)
        line(c, lines[1], x, ty, dp(18f), p, right - x)
      }
      c.restoreToCount(s)
    }
  }

  /** A choice row: radio, label, description under it. */
  private inner class OptionRow(val option: Card.Option) : Row(3) {
    init {
      h = dp(11f) + dp(21f) + (if (option.description.isNotEmpty()) dp(18f) else 0) + dp(11f)
      targets.add(RectF(0f, 0f, 0f, 0f))
    }

    override fun tap(index: Int) {
      val d = draft ?: return
      if (d.pick(option.id)) msg.invalidate()
    }

    override fun draw(c: Canvas, d: CardDraft) {
      if (pressedIs(this, 0)) { fill.color = pressColor(); c.drawRect(0f, y.toFloat(), width.toFloat(), (y + h).toFloat(), fill) }
      RadioView.drawStatic(c, dp(16f) + dp(11f).toFloat(), y + h / 2f, 1.1f, d.option() == option.id, if (d.frozen()) .55f else 1f)
      val x = dp(50f).toFloat()
      var ty = (y + dp(11f)).toFloat()
      val p = regular(15.5f); p.color = textColor()
      line(c, option.label, x, ty, dp(21f), p, width - x - dp(14f)); ty += dp(21f)
      if (option.description.isNotEmpty()) {
        val q = regular(13.5f); q.color = lightColor()
        line(c, option.description, x, ty, dp(18f), q, width - x - dp(14f))
      }
    }
  }

  /** One or two fields side by side: label in the accent colour, the input under it. */
  private inner class FieldRow(val fields: List<Card.Field>, w: Int) : Row(4) {
    val colW = if (fields.size == 2) (w - dp(16f) - dp(14f) - dp(12f)) / 2 else w - dp(16f) - dp(14f)
    init {
      h = dp(18f) + dp(5f) + dp(44f) + dp(10f)
      fields.forEachIndexed { i, f ->
        val l = dp(16f) + i * (colW + dp(12f)).toFloat()
        val t = (dp(23f)).toFloat()
        if (f.type == Card.NUMBER) {
          targets.add(RectF(l, t, l + dp(44f), t + dp(44f)))                       // −
          targets.add(RectF(l + dp(44f), t, l + colW - dp(44f), t + dp(44f)))      // the value: type it
          targets.add(RectF(l + colW - dp(44f), t, l + colW.toFloat(), t + dp(44f))) // +
        } else {
          targets.add(RectF(l, t, l + colW, t + dp(44f)))
        }
      }
    }

    private fun fieldOf(index: Int): Pair<Card.Field, Int> {
      var i = index
      for (f in fields) {
        val n = if (f.type == Card.NUMBER) 3 else 1
        if (i < n) return f to i
        i -= n
      }
      return fields.last() to 0
    }

    override fun tap(index: Int) {
      val d = draft ?: return
      val (f, part) = fieldOf(index)
      if (f.type == Card.NUMBER && part != 1) {
        if (d.step(f.id, if (part == 0) -1 else 1)) msg.invalidate()
        return
      }
      SusCardInput.edit(msg, f, d) { msg.invalidate() }
    }

    override fun draw(c: Canvas, d: CardDraft) {
      val alpha = if (d.frozen()) .55f else 1f
      fields.forEachIndexed { i, f ->
        val l = dp(16f) + i * (colW + dp(12f)).toFloat()
        val lp = medium(13f); lp.color = withAlpha(accent(), alpha)
        line(c, f.label, l, y.toFloat(), dp(18f), lp, colW.toFloat())
        val box = RectF(l, (y + dp(23f)).toFloat(), l + colW, (y + dp(23f) + dp(44f)).toFloat())
        fieldBox(c, box, pressedFieldIs(this, i), alpha)
        val value = d.display(f, Locale.getDefault())
        val vp = regular(15.5f)
        when (f.type) {
          Card.NUMBER -> {
            val stepD = dp(34f)
            for (dir in listOf(-1, 1)) {
              val cx = if (dir < 0) box.left + dp(5f) + stepD / 2f else box.right - dp(5f) - stepD / 2f
              val r = RectF(cx - stepD / 2f, box.centerY() - stepD / 2f, cx + stepD / 2f, box.centerY() + stepD / 2f)
              val on = d.canStep(f.id, dir)
              glass(c, stepGlass, r, alpha * (if (on) 1f else .5f))
              val col = withAlpha(accent(), alpha * (if (on) 1f else .4f))
              if (dir < 0) { fill.color = col; c.drawRect(cx - dp(6f), box.centerY() - dp(1f), cx + dp(6f), box.centerY() + dp(1f), fill) }
              else icon(c, R.drawable.baseline_add_24, cx - dp(10f), box.centerY() - dp(10f), dp(20f), col)
            }
            vp.color = withAlpha(textColor(), alpha)
            val t = value.ifEmpty { "–" }
            c.drawText(t, box.centerX() - vp.measureText(t) / 2f, box.centerY() - (vp.ascent() + vp.descent()) / 2f, vp)
          }
          Card.DATE, Card.TIME, Card.DATETIME -> {
            val ic = dp(22f)
            icon(c, if (f.type == Card.TIME) R.drawable.baseline_schedule_24 else R.drawable.baseline_today_24, box.left + dp(12f), box.centerY() - ic / 2f, ic, withAlpha(iconColor(), alpha))
            vp.color = withAlpha(if (value.isEmpty()) lightColor() else textColor(), alpha)
            line(c, value.ifEmpty { f.placeholder.ifEmpty { tr("Pick", "Выбрать") } }, box.left + dp(12f) + ic + dp(12f), box.top, box.height().roundToInt(), vp, box.right - box.left - dp(12f) - ic - dp(24f))
          }
          else -> {
            vp.color = withAlpha(if (value.isEmpty()) lightColor() else textColor(), alpha)
            line(c, value.replace('\n', ' ').ifEmpty { f.placeholder }, box.left + dp(12f), box.top, box.height().roundToInt(), vp, box.width() - dp(24f))
          }
        }
      }
    }
  }

  /** A toggle: label on the left (wrapping to three lines, never cut), Telegram X's toggle on the right. */
  private inner class ToggleRow(val field: Card.Field, w: Int) : Row(5) {
    private val labelW = w - dp(16f) - dp(14f) - dp(40f) - dp(12f)
    private var label: StaticLayout = layoutOf(field.label, regular(15.5f), labelW)

    init {
      h = max(dp(44f) + dp(4f), label.getLineBottom(min(label.lineCount, MAX_TOGGLE_LINES) - 1) + dp(24f))
      targets.add(RectF(0f, 0f, w.toFloat(), h.toFloat()))
    }

    override fun tap(index: Int) {
      val d = draft ?: return
      if (d.set(field.id, d.value(field.id) != true)) msg.invalidate()
    }

    override fun draw(c: Canvas, d: CardDraft) {
      val alpha = if (d.frozen()) .55f else 1f
      if (pressedIs(this, 0)) { fill.color = pressColor(); c.drawRect(0f, y.toFloat(), width.toFloat(), (y + h).toFloat(), fill) }
      val tw = dp(40f); val th = dp(24f)
      paintFor(label).color = withAlpha(textColor(), alpha)
      val lines = min(label.lineCount, MAX_TOGGLE_LINES)
      val textH = label.getLineBottom(lines - 1)
      val s = c.save()
      c.translate(dp(16f).toFloat(), y + (h - textH) / 2f)
      c.clipRect(0, 0, labelW, textH)
      label.draw(c)
      c.restoreToCount(s)
      TogglerView.drawStatic(c, (width - dp(14f) - tw).toFloat(), y + (h - th) / 2f, tw.toFloat(), th.toFloat(), d.value(field.id) == true, alpha)
    }
  }

  /** Confirm: the icon in a tinted circle, the title, what will happen. */
  private inner class ConfirmHead(val card: Card, w: Int) : Row(6) {
    val title: StaticLayout
    val text: StaticLayout?
    init {
      val tw = w - dp(16f) - dp(40f) - dp(14f) - dp(16f)
      title = layoutOf(card.title, medium(16.5f), tw)
      text = card.text.takeIf { it.isNotEmpty() }?.let { layoutOf(it, regular(14f), tw) }
      val body = title.height + (text?.let { dp(3f) + it.height } ?: 0)
      h = dp(16f) + max(dp(40f), body) + dp(6f)
    }

    override fun draw(c: Canvas, d: CardDraft) {
      val alpha = if (d.frozen()) .55f else 1f
      val tint = if (card.danger) Theme.getColor(ColorId.iconNegative) else accent()
      val cx = dp(16f) + dp(20f).toFloat(); val cy = y + dp(16f) + dp(20f).toFloat()
      fill.color = withAlpha(ColorUtils.setAlphaComponent(tint, 0x29), alpha)
      c.drawCircle(cx, cy, dp(20f).toFloat(), fill)
      icon(c, if (card.danger) R.drawable.baseline_delete_24 else R.drawable.baseline_help_24, cx - dp(11f), cy - dp(11f), dp(22f), withAlpha(tint, alpha))
      val x = dp(16f) + dp(40f) + dp(14f).toFloat()
      var ty = (y + dp(16f)).toFloat()
      c.save(); c.translate(x, ty); paintFor(title).color = textColor(); title.draw(c); c.restore()
      ty += title.height + dp(3f)
      text?.let { c.save(); c.translate(x, ty); paintFor(it).color = lightColor(); it.draw(c); c.restore() }
    }
  }

  /** The buttons: "All 40" + tinted "✓ Archive 31"; a submit alone; Cancel + submit; Cancel + the (red) action. */
  private inner class Footer(val card: Card, w: Int, val showAll: Boolean, top: Int = dp(10f)) : Row(7) {
    val buttons = ArrayList<Pair<RectF, Int>>() // rect, what: 0 all, 1 submit, 2 cancel
    init {
      h = top + dp(44f) + dp(12f)
      val l = dp(12f).toFloat(); val r = w - dp(12f).toFloat(); val t = top.toFloat(); val b = t + dp(44f)
      val gap = dp(8f)
      when {
        showAll -> {
          val aw = dp(16f) + dp(20f) + dp(8f) + medium(15.5f).measureText(allText()) + dp(18f)
          buttons.add(RectF(l, t, l + aw, b) to 0)
          buttons.add(RectF(l + aw + gap, t, r, b) to 1)
        }
        card.kind == Card.CONFIRM -> {
          val mid = (l + r) / 2f
          buttons.add(RectF(l, t, mid - gap / 2f, b) to 2)
          buttons.add(RectF(mid + gap / 2f, t, r, b) to 1)
        }
        card.hasCancel() -> {
          val cw = max(dp(88f).toFloat(), medium(15.5f).measureText(card.cancelLabel(ru())) + dp(40f))
          buttons.add(RectF(l, t, l + cw, b) to 2)
          buttons.add(RectF(l + cw + gap, t, r, b) to 1)
        }
        else -> buttons.add(RectF(l, t, r, b) to 1)
      }
      for (bt in buttons) targets.add(bt.first)
    }

    private fun allText() = tr("All", "Все") + " " + card.items.size

    override fun tap(index: Int) {
      val d = draft ?: return
      when (buttons[index].second) {
        0 -> SusCardSheet.show(msg, card, messageId) { msg.invalidate() }
        1 -> submit(d, Card.ACTION_SUBMIT)
        2 -> submit(d, Card.ACTION_CANCEL)
      }
    }

    override fun draw(c: Canvas, d: CardDraft) {
      buttons.forEachIndexed { i, (r0, what) ->
        val r = RectF(r0.left, r0.top + y, r0.right, r0.bottom + y)
        val down = pressedIs(this, i)
        val p = medium(15.5f)
        when (what) {
          1 -> {
            // Enabled: the solid accent with its own readable text. Missing required fields: a plain neutral capsule and
            // quiet text, still 4.5:1 (a half-transparent accent with white text read as "disabled" even when filled in).
            val enabled = d.canSubmit()
            val danger = card.kind == Card.CONFIRM && card.danger
            val fillColor: Int
            if (enabled || d.sending) {
              val g = if (danger) dangerGlass else tintGlass
              glass(c, g, r, if (down) .8f else 1f)
              fillColor = Theme.getColor(if (danger) ColorId.iconNegative else primaryColorId())
              p.color = onFill(fillColor)
            } else {
              glass(c, thumbGlass, r, 1f)
              p.color = quietOn(Theme.fillingColor())
            }
            val label = if (d.sending) "…" else d.submitText(ru())
            val withCheck = card.kind == Card.CHECKLIST
            val ic = if (withCheck) dp(20f) + dp(8f) else 0
            val tw = min(p.measureText(label), r.width() - ic - dp(24f))
            val x = r.centerX() - (tw + ic) / 2f
            if (withCheck) icon(c, R.drawable.baseline_check_24, x, r.centerY() - dp(10f), dp(20f), p.color)
            line(c, label, x + ic, r.top, r.height().roundToInt(), p, tw + 1f)
          }
          0 -> {
            glass(c, thumbGlass, r, if (down) .7f else 1f)
            p.color = accent()
            icon(c, R.drawable.baseline_keyboard_arrow_up_24, r.left + dp(14f), r.centerY() - dp(10f), dp(20f), accent())
            baseline(c, allText(), r.left + dp(14f) + dp(20f) + dp(8f), r.centerY(), p)
          }
          else -> {
            glass(c, thumbGlass, r, if (down) .7f else 1f)
            p.color = textColor()
            val label = card.cancelLabel(ru())
            baseline(c, label, r.centerX() - p.measureText(label) / 2f, r.centerY(), p)
          }
        }
      }
    }
  }

  /**
   * Answered: ✓ the answer's summary, a lock on the right. A checklist with items below the fold has "All N" there
   * instead, opening the whole list read-only (owner, 2026-11-07: "I don't see full list" on an answered card).
   */
  private inner class FrozenFooter(val card: Card, w: Int, val showAll: Boolean = false) : Row(8) {
    private val pill: RectF?
    init {
      h = dp(44f)
      pill = if (!showAll) null else {
        val pw = dp(10f) + dp(18f) + dp(6f) + medium(14f).measureText(allText()) + dp(14f)
        RectF(w - dp(10f) - pw, dp(6f).toFloat(), w - dp(10f).toFloat(), h - dp(6f).toFloat())
      }
      pill?.let { targets.add(it) }
    }

    private fun allText() = tr("All", "Все") + " " + card.items.size

    override fun tap(index: Int) {
      if (pill != null) SusCardSheet.show(msg, card, messageId) { msg.invalidate() }
    }

    override fun draw(c: Canvas, d: CardDraft) {
      val cy = y + h / 2f
      val col = lightColor()
      val cancelled = card.answer?.action == Card.ACTION_CANCEL
      icon(c, if (cancelled) R.drawable.baseline_close_18 else R.drawable.baseline_check_18, dp(16f).toFloat(), cy - dp(9f), dp(18f), col)
      val p = regular(14f); p.color = col
      val summary = (card.answer?.summary ?: "").removePrefix("✓ ").removePrefix("✕ ")
      val right = pill?.let { width - it.left + dp(8f) } ?: (dp(16f) + dp(24f).toFloat())
      line(c, summary, dp(16f) + dp(18f) + dp(10f).toFloat(), y.toFloat(), h, p, width - dp(16f) - dp(28f) - right)
      val r0 = pill
      if (r0 == null) {
        icon(c, R.drawable.baseline_lock_16, width - dp(16f) - dp(15f).toFloat(), cy - dp(7.5f), dp(15f), col)
      } else {
        val r = RectF(r0.left, r0.top + y, r0.right, r0.bottom + y)
        glass(c, thumbGlass, r, if (pressedIs(this, 0)) .7f else 1f)
        val ap = medium(14f); ap.color = accent()
        icon(c, R.drawable.baseline_keyboard_arrow_up_24, r.left + dp(10f), r.centerY() - dp(9f), dp(18f), accent())
        baseline(c, allText(), r.left + dp(10f) + dp(18f) + dp(6f), r.centerY(), ap)
      }
    }
  }

  /** The demo captures: the whole checklist in its sheet (suslik://settings/demo-cards-sheet, read-only when answered). */
  fun openSheet(): Boolean {
    val card = card ?: return false
    if (card.kind != Card.CHECKLIST) return false
    SusCardSheet.show(msg, card, messageId) { msg.invalidate() }
    return true
  }

  // ---------------------------------------------------------------- answering

  private fun submit(d: CardDraft, action: String) {
    val card = card ?: return
    if (d.sending) return
    if (action == Card.ACTION_SUBMIT) {
      d.problem(ru())?.let { UI.showToast(it, Toast.LENGTH_SHORT); return }
    }
    d.sending = true
    msg.invalidate()
    val body = d.answerBody(action).toString()
    msg.tdlib().client().send(SusFunctions.AnswerCard(msg.chatId, messageId, card.id, body)) { r ->
      UI.post {
        d.sending = false
        if (r is TdApi.Error) UI.showToast(if (r.code == 409) r.message else tr("Could not send: ", "Не отправлено: ") + r.message, Toast.LENGTH_SHORT)
        msg.invalidate()
      }
    }
  }

  // ---------------------------------------------------------------- drawing

  fun draw(view: MessageView, c: Canvas, left: Int, top: Int) {
    val card = card ?: return
    val d = CardDraft.of(card)
    this.view = view
    drawnLeft = left; drawnTop = top
    applyDeep()
    val s = c.save()
    c.translate(left.toFloat(), top.toFloat())
    glass(c, cardGlass, RectF(0f, 0f, width.toFloat(), height.toFloat()))
    for (r in rows) r.draw(c, d)
    c.restoreToCount(s)
  }

  private var view: MessageView? = null
  private var drawnLeft = 0
  private var drawnTop = 0

  /** Demo (smoke page cards-all): the middle of an answered checklist's "All N" on screen, or null if it has none. */
  fun allButtonOnScreen(): IntArray? {
    val v = view ?: return null
    val f = rows.firstOrNull { it is FrozenFooter && it.targets.isNotEmpty() } ?: return null
    val r = f.targets[0]
    val at = IntArray(2)
    v.getLocationOnScreen(at)
    return intArrayOf(at[0] + drawnLeft + r.centerX().roundToInt(), at[1] + drawnTop + f.y + r.centerY().roundToInt())
  }

  // ---------------------------------------------------------------- touch

  fun onTouchEvent(view: View, e: MotionEvent, left: Int, top: Int): Boolean {
    val card = card ?: return false
    val x = e.x - left
    val y = e.y - top
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        if (x < 0 || y < 0 || x > width || y > height) return false
        val row = rows.firstOrNull { y >= it.y && y < it.y + it.h } ?: return false
        if (CardDraft.of(card).frozen() && row !is FrozenFooter) return false // answered: only "All N" still opens
        val i = row.targets.indexOfFirst { t -> if (t.isEmpty) true else t.contains(x, y - row.y) }
        if (i < 0) return false
        pressed = row; pressedTarget = i; downX = e.x; downY = e.y
        msg.invalidate()
        return true
      }
      MotionEvent.ACTION_MOVE -> {
        if (pressed == null) return false
        val slop = ViewConfiguration.get(view.context).scaledTouchSlop
        if (Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop) release()
        return pressed != null
      }
      MotionEvent.ACTION_UP -> {
        val row = pressed ?: return false
        val i = pressedTarget
        release()
        view.playSoundEffect(android.view.SoundEffectConstants.CLICK)
        row.tap(i)
        return true
      }
      MotionEvent.ACTION_CANCEL -> { val had = pressed != null; release(); return had }
    }
    return false
  }

  private fun release() {
    pressed = null
    pressedTarget = -1
    msg.invalidate()
  }

  private fun pressedIs(r: Row, i: Int) = pressed === r && pressedTarget == i

  /** A field row's press, by field (a number field's value is its middle target). */
  private fun pressedFieldIs(r: FieldRow, field: Int): Boolean {
    if (pressed !== r) return false
    var start = 0
    r.fields.forEachIndexed { i, f ->
      val n = if (f.type == Card.NUMBER) 3 else 1
      if (i == field) return if (f.type == Card.NUMBER) pressedTarget == start + 1 else pressedTarget == start
      start += n
    }
    return false
  }

  // ---------------------------------------------------------------- helpers

  private fun icon(c: Canvas, res: Int, x: Float, y: Float, size: Int, color: Int) {
    val v = view ?: return
    val d = v.getSparseDrawable(res, ColorId.NONE) ?: return
    val s = c.save()
    val k = size / d.minimumWidth.toFloat()
    c.translate(x, y)
    if (k != 1f) c.scale(k, k)
    Drawables.draw(c, d, 0f, 0f, Paints.getPorterDuffPaint(color))
    c.restoreToCount(s)
  }

  /** A field's inset box: darker in the dark themes, near-white in the light ones, a hairline round it. */
  private fun fieldBox(c: Canvas, r: RectF, pressed: Boolean, alpha: Float) {
    val dark = Theme.isDark()
    fill.color = withAlpha(if (!Glass.on()) Theme.getColor(ColorId.background) else if (dark) Color.argb(0x33, 0, 0, 0) else Color.argb(0x9E, 255, 255, 255), alpha)
    val rad = dp(12f).toFloat()
    c.drawRoundRect(r, rad, rad, fill)
    if (pressed) { fill.color = pressColor(); c.drawRoundRect(r, rad, rad, fill) }
    stroke.color = withAlpha(separatorColor(), alpha)
    stroke.strokeWidth = max(1f, dp(1f) / 2f)
    c.drawRoundRect(r, rad, rad, stroke)
  }

  companion object {
    private fun dp(v: Float) = Screen.dp(v)
    private fun ru() = Locale.getDefault().language == "ru"

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE }
    private val paints = HashMap<Long, TextPaint>()

    private fun paint(size: Float, bold: Boolean): TextPaint = paints.getOrPut((Screen.dp(size * 10f).toLong() shl 1) or (if (bold) 1L else 0L)) {
      TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).also {
        it.typeface = if (bold) Fonts.getRobotoMedium() else Fonts.getRobotoRegular()
        it.textSize = Screen.dp(size).toFloat()
      }
    }

    fun medium(size: Float) = paint(size, true)
    fun regular(size: Float) = paint(size, false)

    /** Wrapped text: its paint is a copy, so its colour can be set per draw without touching the shared ones. */
    private fun layoutOf(text: String, p: TextPaint, w: Int): StaticLayout {
      @Suppress("DEPRECATION")
      return StaticLayout(text, TextPaint(p), max(1, w), Layout.Alignment.ALIGN_NORMAL, 1.05f, 0f, false)
    }

    private fun paintFor(l: StaticLayout): TextPaint = l.paint

    /** One line in a [lineH] box at [top], ellipsized to [maxW], vertically centred on the line box. */
    private fun line(c: Canvas, text: String, x: Float, top: Float, lineH: Int, p: TextPaint, maxW: Float) {
      if (text.isEmpty() || maxW <= 0f) return
      val t = TextUtils.ellipsize(text, p, maxW, TextUtils.TruncateAt.END)
      c.drawText(t, 0, t.length, x, top + lineH / 2f - (p.ascent() + p.descent()) / 2f, p)
    }

    private fun baseline(c: Canvas, text: String, x: Float, cy: Float, p: TextPaint) {
      c.drawText(text, x, cy - (p.ascent() + p.descent()) / 2f, p)
    }

    private fun withAlpha(color: Int, a: Float): Int = if (a >= 1f) color else ColorUtils.setAlphaComponent(color, (Color.alpha(color) * a).roundToInt())

    private const val MAX_TOGGLE_LINES = 3

    /** The primary button's fill: the owner's green in Deep glass, the send button's accent in the other themes. */
    private fun primaryColorId() = if (me.jagajaga.suslik.ui.glass.DeepGlass.on()) ColorId.bubbleOut_background else ColorId.chatSendButton

    private fun contrast(a: Int, b: Int): Double {
      val la = ColorUtils.calculateLuminance(a); val lb = ColorUtils.calculateLuminance(b)
      return (max(la, lb) + .05) / (min(la, lb) + .05)
    }

    /** White on [fill] when that holds 4.5:1, else the darkest text. */
    private fun onFill(fill: Int): Int = if (contrast(Color.WHITE, ColorUtils.setAlphaComponent(fill, 255)) >= 4.5) Color.WHITE else 0xFF0A1F16.toInt()

    /** The light text colour on [under] if it holds 4.5:1, else the full text colour. */
    private fun quietOn(under: Int): Int {
      val light = lightColor()
      return if (contrast(light, ColorUtils.setAlphaComponent(under, 255)) >= 4.5) light else textColor()
    }

    private fun textColor() = Theme.getColor(ColorId.text)
    private fun lightColor() = Theme.getColor(ColorId.textLight)
    private fun iconColor() = Theme.getColor(ColorId.icon)
    // Text and marks on the card: the theme's text accent in Deep glass, whose bright button accent fails 4.5:1 on a light card.
    private fun accent() = if (me.jagajaga.suslik.ui.glass.DeepGlass.on()) Theme.getColor(ColorId.iconActive) else Glass.accent()
    private fun separatorColor() = ColorUtils.setAlphaComponent(Theme.getColor(ColorId.separator), if (Theme.isDark()) 0x80 else 0xB0)
    private fun pressColor() = ColorUtils.setAlphaComponent(Theme.getColor(ColorId.text), 0x14)

    // The card is one glass surface (STYLE_DENSE: text sits on it); its buttons are glass too.
    private val cardGlass = GlassDrawable(GlassDrawable.SHAPE_ROUND, Glass.STYLE_DENSE, ColorId.filling, 0f, 18f)
    private val tintGlass = GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_TINT, ColorId.iconActive).also { it.autoStyle = false }
    /** Deep glass (`.ccard`, `.bt.yes`): the card one step above the wallpaper with a real lift, its main button the owner's green. */
    private fun applyDeep() {
      val deep = me.jagajaga.suslik.ui.glass.DeepGlass.on()
      cardGlass.style = if (deep) Glass.STYLE_CARD else Glass.STYLE_DENSE
      cardGlass.shadow = deep
      cardGlass.shadowBlurDp = 26f
      cardGlass.shadowDyDp = 10f
      tintGlass.tintColorId = primaryColorId()
    }
    private val dangerGlass = GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_TINT, ColorId.iconNegative).also { it.autoStyle = false; it.tintColorId = ColorId.iconNegative }
    private val thumbGlass = GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_THUMB, ColorId.background)
    private val stepGlass = GlassDrawable(GlassDrawable.SHAPE_CIRCLE, Glass.STYLE_THUMB, ColorId.filling)
    private val chipGlass = GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_THUMB, ColorId.background)

    /** Glass drawn at the origin (its gradients are built once per size, not per scroll position). */
    private fun glass(c: Canvas, g: GlassDrawable, r: RectF, alpha: Float = 1f) {
      val s = c.save()
      c.translate(r.left, r.top)
      g.setBounds(0, 0, r.width().roundToInt(), r.height().roundToInt())
      g.alphaFactor = alpha
      g.draw(c)
      c.restoreToCount(s)
    }
  }
}

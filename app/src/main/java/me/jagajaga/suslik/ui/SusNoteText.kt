/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import me.jagajaga.suslik.core.TextUnits

/**
 * The one way text goes into a note (SettingsAdapter's descriptions): [TextUnits]' line breaks, and a "▸" that does not
 * make its line taller. Roboto has no "▸", so Android draws it from a taller fallback font and spaces that line wider
 * than the others; [Arrow] draws the same glyph but reports the note font's own height.
 */
object SusNoteText {
  @JvmStatic fun of(text: CharSequence?): CharSequence? {
    if (text == null || text.isEmpty()) return text
    val glued = TextUnits.keepTogether(text.toString())
    val hasArrow = glued.indexOf(TextUnits.ARROW) >= 0
    if (glued == text.toString() && !hasArrow) return text
    val b = SpannableStringBuilder(text)
    for (i in glued.indices) if (glued[i] != b[i]) b.replace(i, i + 1, glued[i].toString())
    var i = glued.indexOf(TextUnits.ARROW)
    while (i >= 0) {
      b.setSpan(Arrow(), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      i = glued.indexOf(TextUnits.ARROW, i + 1)
    }
    return b
  }

  /** "▸" in the text's own colour and size, on a line as tall as the note font's. */
  class Arrow : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
      if (fm != null) paint.getFontMetricsInt(fm)
      return Math.ceil(paint.measureText(text, start, end).toDouble()).toInt()
    }

    override fun draw(c: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
      c.drawText(text, start, end, x, y.toFloat(), paint)
    }
  }
}

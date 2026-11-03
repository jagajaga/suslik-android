/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.cards

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.InputType
import android.widget.Toast
import me.jagajaga.suslik.core.Card
import me.jagajaga.suslik.core.CardDraft
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.TGMessage
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.UI
import java.util.Calendar

/**
 * Editing a form field of a card with Telegram X's own dialogs: its input alert for text and numbers (glass, as every
 * alert), the system date and time pickers in Telegram X's dialog theme (as "jump to date" and the night-mode
 * schedule use them) for date / time / datetime (date first, then time).
 */
object SusCardInput {
  fun edit(msg: TGMessage, f: Card.Field, d: CardDraft, changed: () -> Unit) {
    if (d.frozen() || d.sending) return
    val c = msg.messagesController() ?: return
    when (f.type) {
      Card.TEXT, Card.NUMBER -> {
        val number = f.type == Card.NUMBER
        val current = d.display(f, java.util.Locale.getDefault())
        val group = c.openInputAlert(f.label, f.placeholder.ifEmpty { f.label }, R.string.Done, R.string.Cancel, current, { _, result ->
          val v = result.trim()
          if (number && v.isNotEmpty() && v.replace(',', '.').toDoubleOrNull() == null) {
            UI.showToast(tr("Enter a number", "Введите число"), Toast.LENGTH_SHORT)
            false
          } else if (f.required && v.isEmpty()) {
            UI.showToast(tr("This field is required", "Это поле обязательно"), Toast.LENGTH_SHORT)
            false
          } else {
            d.set(f.id, if (number && v.isNotEmpty()) v.replace(',', '.').toDouble() else v)
            changed()
            true
          }
        }, true)
        group?.editText?.let { e ->
          e.inputType = if (number) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
          else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or (if (f.multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
          if (!f.multiline) e.maxLines = 1
        }
      }
      Card.DATE, Card.TIME, Card.DATETIME -> {
        val parts = CardDraft.parseWhen(d.value(f.id) as? String)
        val now = Calendar.getInstance()
        val y = parts?.get(0)?.takeIf { it > 0 } ?: now.get(Calendar.YEAR)
        val m = parts?.get(1)?.takeIf { it > 0 } ?: (now.get(Calendar.MONTH) + 1)
        val day = parts?.get(2)?.takeIf { it > 0 } ?: now.get(Calendar.DAY_OF_MONTH)
        val hh = parts?.get(3)?.takeIf { it >= 0 } ?: 12
        val mm = parts?.get(4)?.takeIf { it >= 0 } ?: 0
        val time = { year: Int, month: Int, dayOfMonth: Int ->
          val dialog = TimePickerDialog(c.context(), Theme.dialogTheme(), { _, h, min ->
            d.set(f.id, CardDraft.format(f.type, year, month, dayOfMonth, h, min))
            changed()
          }, hh, mm, !UI.needAmPm())
          ViewSupport.showTimePicker(dialog)
        }
        if (f.type == Card.TIME) {
          time(y, m, day)
        } else {
          val dialog = DatePickerDialog(c.context(), Theme.dialogTheme(), { _, year, month0, dayOfMonth ->
            if (f.type == Card.DATE) {
              d.set(f.id, CardDraft.format(Card.DATE, year, month0 + 1, dayOfMonth, 0, 0))
              changed()
            } else {
              time(year, month0 + 1, dayOfMonth)
            }
          }, y, m - 1, day)
          ViewSupport.showDatePicker(dialog)
        }
      }
    }
  }
}

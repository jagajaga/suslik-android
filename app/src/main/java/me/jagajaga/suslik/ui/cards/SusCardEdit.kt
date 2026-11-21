/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.cards

import android.text.InputType
import android.util.Log
import android.widget.Toast
import me.jagajaga.suslik.core.Card
import me.jagajaga.suslik.core.CardMarkup
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.ui.MessagesController
import org.thunderdog.challegram.tool.UI

/**
 * A draft reply's Edit (telegram-chats' Send / Edit / Skip card, [Card.draftSend]): the draft opens in Telegram X's
 * input alert (glass, as every alert), whole and editable; its Send answers the card with Send and the owner's
 * version, which the gateway keeps on the answer and tgreply sends instead of the draft (docs/API.md "Interactive
 * cards"). Cancel leaves the card as it was. Edit in the Telegram copy still asks the bot.
 */
// feature: chat.cards
object SusCardEdit {
  /** A tap on a card's inline button: true when it was a draft's Edit and the editor opened (nothing goes to the engine). */
  @JvmStatic
  fun intercept(c: MessagesController?, chatId: Long, messageId: Long, data: ByteArray?): Boolean {
    val d = CardMarkup.parseData(data) ?: return false
    if (d[1] != "e" || c == null) return false
    // Not held any more or no longer a draft: the engine answers the tap as before (Edit goes to the bot).
    val card = SusEngine.heldCard(chatId, messageId, d[0])?.takeIf { it.draftSend() != null } ?: return false
    open(c, chatId, messageId, card)
    return true
  }

  fun open(c: MessagesController, chatId: Long, messageId: Long, card: Card) {
    val send = card.draftSend() ?: return
    val group = c.openInputAlert(card.title, tr("Message", "Сообщение"), R.string.Send, R.string.Cancel, card.text, { _, result ->
      val body = card.draftAnswer(result)
      when {
        result.isBlank() -> { UI.showToast(tr("The message is empty", "Сообщение пустое"), Toast.LENGTH_SHORT); false }
        body == null -> { UI.showToast(tr("Too long: at most ${Card.EDITED_MAX} characters", "Слишком длинно: не больше ${Card.EDITED_MAX} символов"), Toast.LENGTH_SHORT); false }
        else -> {
          Log.i("Suslik", "card edit: ${card.id} ${send.id}, ${if (body.has("text")) "edited" else "as drafted"}")
          c.tdlib().client().send(SusFunctions.AnswerCard(chatId, messageId, card.id, body.toString())) { r ->
            if (r is TdApi.Error) UI.post {
              UI.showToast(if (r.code == 409) r.message else tr("Could not send: ", "Не отправлено: ") + r.message, Toast.LENGTH_SHORT)
            }
          }
          true
        }
      }
    }, true)
    group?.editText?.let { e ->
      e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
      // The whole draft (≤ 600 characters, ~14 lines on a 720 px phone) without scrolling inside the field, read from
      // its first line: a field that scrolled to the cursor cut the greeting and ran its last line into the underline.
      e.maxLines = 20
      e.setSelection(0)
    }
    Log.i("Suslik", "card edit: opened ${card.id}")
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import me.jagajaga.suslik.core.CardCheck
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.tr
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.widget.MaterialEditTextGroup
import java.util.Calendar

private fun field(id: Int, label: String, value: String = "", max: Int = 120) =
  ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, id, 0, label).setStringValue(value).setInputFilters(arrayOf<InputFilter>(InputFilter.LengthFilter(max)))

/**
 * The payment card (Secrets & payments → Card): typed here, sent once to the owner's server, stored there encrypted
 * (suslik selfadmin/payments.py), never shown again; the app keeps nothing. No screenshots of this page.
 */
class SusCardController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecureCard
  override fun getName(): CharSequence = tr("Payment card", "Платёжная карта")

  private val number = field(R.id.edit_suslikCardNumber, tr("Card number", "Номер карты"), max = 23)
  private val exp = field(R.id.edit_suslikCardExp, tr("Expiry (MM/YY)", "Срок (ММ/ГГ)"), max = 5)
  private val cvc = field(R.id.edit_suslikCardCvc, "CVC", max = 4)
  private val name = field(R.id.edit_suslikCardName, tr("Name on the card", "Имя на карте"), max = 80)
  private val line1 = field(R.id.edit_suslikCardLine1, tr("Address", "Адрес"))
  private val line2 = field(R.id.edit_suslikCardLine2, tr("Address, line 2", "Адрес, строка 2"))
  private val city = field(R.id.edit_suslikCardCity, tr("City", "Город"))
  private val postal = field(R.id.edit_suslikCardPostal, tr("Postal code", "Индекс"), max = 16)
  private val country = field(R.id.edit_suslikCardCountry, tr("Country", "Страна"), max = 56)
  private val fields get() = listOf(number, exp, cvc, name, line1, line2, city, postal, country)

  private fun card(): JSONObject? = SusSecure.view.optJSONObject("payments")?.optJSONObject("card")

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val now = card()
    add(note(if (now != null) tr("Now: ", "Сейчас: ") + cardText(now) + " · " + now.optString("exp") + ". " +
        tr("A new card replaces it.", "Новая карта заменит её.")
      else tr("No card yet.", "Карты пока нет.")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    listOf(number, exp, cvc, name).forEach { add(it) }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(header(tr("Billing address, if a shop asks", "Адрес для счёта, если магазин спросит")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    listOf(line1, line2, city, postal, country).forEach { add(it) }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(action(R.id.btn_suslikSecureSave, R.drawable.baseline_check_24, tr("Save card", "Сохранить карту")))
    if (now != null) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(action(R.id.btn_suslikSecureDelete, R.drawable.baseline_delete_24, tr("Delete card", "Удалить карту"), red = true))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("Sent once to your server and stored there encrypted. The assistant never sees it: the server types it into the shop's page, only after you approved the payment in chat.",
      "Отправляется один раз на ваш сервер и хранится там зашифрованной. Ассистент её не видит: сервер сам вводит её на странице магазина, только после вашего «да» в чате.")))
  }

  override fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    val e = edit.editText
    when (item.id) {
      R.id.edit_suslikCardNumber -> { e.inputType = InputType.TYPE_CLASS_NUMBER; e.setAutofillHints(View.AUTOFILL_HINT_CREDIT_CARD_NUMBER) }
      R.id.edit_suslikCardExp -> { e.inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE; e.setAutofillHints(View.AUTOFILL_HINT_CREDIT_CARD_EXPIRATION_DATE) }
      R.id.edit_suslikCardCvc -> { e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD; e.setAutofillHints(View.AUTOFILL_HINT_CREDIT_CARD_SECURITY_CODE) }
      R.id.edit_suslikCardName -> e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or InputType.TYPE_TEXT_FLAG_CAP_WORDS
      R.id.edit_suslikCardPostal -> e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
      else -> e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS
    }
  }

  override fun onFocus() {
    super.onFocus()
    if (!SusDemo.isActive) context().window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
  }

  override fun onBlur() {
    super.onBlur()
    context().window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
  }

  override fun destroy() {
    fields.forEach { it.setStringValue("") }
    context().window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    super.destroy()
  }

  override fun onReady() {
    // A form: no row animations, so a rebuild never leaves the old row drawn under the new one (screenshot: every
    // field's placeholder under its value).
    getRecyclerView().itemAnimator = null
    SusSecure.load(this) { if (fields.all { it.stringValue.isEmpty() }) rebuild() } // opened by a link: the card on file
  }

  /** suslik://settings/demo-secure-fill-card: the demo's test card in the fields (adb typing drops characters). */
  fun fillDemo() {
    setField(number, "5555 5555 5555 4444"); setField(exp, "11/31"); setField(cvc, "987"); setField(name, "Alex Martin")
    setField(line1, "12 Harbour Road"); setField(city, "Golvik"); setField(postal, "5003"); setField(country, "Norway")
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikSecureSave -> save()
      R.id.btn_suslikSecureDelete -> confirm(tr("Delete the card from your server? Payments switch off.", "Удалить карту с сервера? Платежи выключатся."),
        tr("Delete card", "Удалить карту"), R.drawable.baseline_delete_24) {
        SusSecure.send(this, "card.delete", JSONObject(), tr("Delete the payment card", "Удалить платёжную карту")) { ok, _ -> if (ok) navigateBack() }
      }
    }
  }

  private fun save() {
    val c = Calendar.getInstance()
    val expiry = CardCheck.formatExp(exp.stringValue)
    when (CardCheck.problem(number.stringValue, expiry, cvc.stringValue, c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1)) {
      "number" -> return UI.showToast(tr("Check the card number.", "Проверьте номер карты."), Toast.LENGTH_SHORT)
      "exp" -> return UI.showToast(tr("The expiry is MM/YY, this month or later.", "Срок — ММ/ГГ, не раньше этого месяца."), Toast.LENGTH_SHORT)
      "cvc" -> return UI.showToast(tr("Check the CVC (3 digits, 4 on Amex).", "Проверьте CVC (3 цифры, у Amex 4)."), Toast.LENGTH_SHORT)
    }
    val digits = CardCheck.digits(number.stringValue)
    val card = JSONObject().put("number", digits).put("exp", expiry).put("cvc", cvc.stringValue.trim()).put("name", name.stringValue.trim())
      .put("address", JSONObject().put("line1", line1.stringValue.trim()).put("line2", line2.stringValue.trim()).put("city", city.stringValue.trim())
        .put("postal", postal.stringValue.trim()).put("country", country.stringValue.trim()))
    val label = CardCheck.brand(digits).ifEmpty { tr("Card", "Карта") } + " •••• " + digits.takeLast(4)
    SusSecure.send(this, "card.save", JSONObject().put("card", card), tr("Save $label", "Сохранить $label")) { ok, _ ->
      if (ok) { fields.forEach { it.setStringValue("") }; navigateBack() }
    }
  }
}

/** Limits per payment and per month (Secrets & payments → Limits); in chat the owner can say them instead. */
class SusLimitsController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecureLimits
  override fun getName(): CharSequence = tr("Limits", "Лимиты")

  private val limits = SusSecure.view.optJSONObject("payments")?.optJSONObject("limits")
  private val currency = limits?.optString("currency", "EUR") ?: "EUR"
  private val per = field(R.id.edit_suslikLimitPer, tr("Per payment", "За платёж") + " ($currency)", limits?.optString("per_payment").orEmpty().removeSuffix(".00"), 9)
  private val month = field(R.id.edit_suslikLimitMonth, tr("Per month", "В месяц") + " ($currency)", limits?.optString("monthly").orEmpty().removeSuffix(".00"), 9)

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(per)
    add(month)
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("A payment above either limit is refused, and so is one that would take the month over.",
      "Платёж больше любого из лимитов не пройдёт, как и тот, что превысит месячный.")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(action(R.id.btn_suslikSecureSave, R.drawable.baseline_check_24, tr("Save limits", "Сохранить лимиты")))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("Or say it in chat: “поставь лимит ${per.stringValue.ifEmpty { "200" }} за платёж и ${month.stringValue.ifEmpty { "400" }} в месяц”.",
      "Или скажите в чате: «поставь лимит ${per.stringValue.ifEmpty { "200" }} за платёж и ${month.stringValue.ifEmpty { "400" }} в месяц».")))
  }

  override fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    edit.editText.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
  }

  override fun onReady() = SusSecure.load(this.also { getRecyclerView().itemAnimator = null }) { j -> // opened by a link: the limits on file
    val l = j.optJSONObject("payments")?.optJSONObject("limits") ?: return@load
    if (per.stringValue.isEmpty()) setField(per, l.optString("per_payment").removeSuffix(".00"))
    if (month.stringValue.isEmpty()) setField(month, l.optString("monthly").removeSuffix(".00"))
  }

  /** suslik://settings/demo-secure-fill-limits: 400 per payment, 900 a month (adb typing drops characters). */
  fun fillDemo() {
    setField(per, "400"); setField(month, "900")
  }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikSecureSave) return
    val ok = Regex("\\d{1,6}([.,]\\d{1,2})?")
    val a = per.stringValue.trim(); val b = month.stringValue.trim()
    if (!a.matches(ok) || !b.matches(ok)) return UI.showToast(tr("Limits are amounts like 200 or 49.90.", "Лимиты — суммы вроде 200 или 49.90."), Toast.LENGTH_SHORT)
    val what = tr("Limits: %1\$s per payment, %2\$s a month", "Лимиты: %1\$s за платёж, %2\$s в месяц")
      .replace("%1\$s", CardCheck.money(a, currency)).replace("%2\$s", CardCheck.money(b, currency))
    SusSecure.send(this, "pay.limits", JSONObject().put("per_payment", a).put("monthly", b), what) { done, _ -> if (done) navigateBack() }
  }
}

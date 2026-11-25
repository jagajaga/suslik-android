/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.CardCheck
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import java.util.Calendar

/**
 * Payment card, as the web panel's page: payments on/off, the card as brand and last 4 only, the month's spending and
 * the limits, the host's last word on a change, and the payment attempts. Off needs no confirmation.
 */
// feature: secrets.payments
class SusPaymentsController(context: Context, tdlib: Tdlib) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecretPayments
  override fun getName(): CharSequence = tr("Payment card", "Платёжная карта")

  override fun reload() = SusSecrets.loadPayments(this) { p ->
    if (SusDemo.isActive && p != null) {
      val l = p.optJSONObject("limits")
      android.util.Log.i("Suslik", "secrets payments: enabled=${p.optBoolean("enabled")} card=${cardLine(p.optJSONObject("card"))}" +
        " limits=${l?.optString("perPayment")}/${l?.optString("monthly")} attempts=${p.optJSONArray("attempts")?.length() ?: 0}")
    }
    if (SusSecrets.overview == null) SusSecrets.loadOverview(this) { rebuild() } else rebuild()
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val p = SusSecrets.payments ?: run { add(note(tr("Loading…", "Загрузка…"))); return@buildList }
    if (!p.optBoolean("published", true)) {
      add(note(tr("Payments are not set up on this server.", "Платежи на этом сервере не настроены.")))
      return@buildList
    }
    add(note(tr("The assistant pays only after you approve a summary in your own words in your chat with it (“pay”, “да, оплачивай”). It sees the brand and the last 4 digits, never the number or the CVC.",
      "Ассистент платит только после того, как вы своими словами одобрите сводку в чате с ним («pay», «да, оплачивай»). Он видит марку и последние 4 цифры, но не номер и не CVC.")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_suslikSecurePayOn, R.drawable.baseline_account_balance_wallet_24, tr("Payments", "Платежи"), false))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(if (p.optBoolean("enabled")) tr("Turning payments off needs no confirmation. The assistant cannot pay until you switch them on again.",
        "Выключение платежей не требует подтверждения. Ассистент не сможет платить, пока вы их снова не включите.")
      else tr("The assistant cannot pay. Switching payments on needs your confirmation.", "Ассистент не может платить. Включение платежей требует подтверждения.")))

    val card = p.optJSONObject("card")
    val l = p.optJSONObject("limits") ?: JSONObject()
    val cur = l.optString("currency", "EUR")
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(valued(R.id.btn_suslikSecureCard, R.drawable.baseline_credit_card_24, if (card != null) cardLine(card) else tr("Add a card", "Добавить карту"),
      if (card == null) tr("No card saved", "Карта не сохранена") else listOf(tr("expires ", "до ") + card.optString("exp"),
        tr("name ", "имя ") + if (card.optBoolean("hasName")) "✓" else "—", tr("billing address ", "адрес ") + if (card.optBoolean("hasAddress")) "✓" else "—",
        card.optLong("updatedAt").takeIf { it > 0 }?.let { tr("saved ", "сохранена ") + day(it) }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(R.id.btn_suslikSecureSpent, R.drawable.baseline_data_usage_24, tr("This month", "В этом месяце"),
      tr("%1\$s of %2\$s", "%1\$s из %2\$s").replace("%1\$s", CardCheck.money(p.optString("spent", "0"), cur)).replace("%2\$s", money(l.optString("monthly").takeIf { !l.isNull("monthly") }, cur)) +
        tr(" · per payment up to ", " · за платёж до ") + money(l.optString("perPayment").takeIf { !l.isNull("perPayment") }, cur)))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(action(R.id.btn_suslikSecureLimits, R.drawable.baseline_tune_24, tr("Change the limits", "Изменить лимиты")))
    if (card != null) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(action(R.id.btn_suslikSecureDelete, R.drawable.baseline_delete_24, tr("Delete the card", "Удалить карту"), red = true))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    p.optJSONObject("lastChange")?.let { c ->
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(multi(0, if (c.optBoolean("ok")) R.drawable.baseline_history_24 else R.drawable.baseline_error_24,
        tr("Last change", "Последнее изменение") + " · " + moment(context(), c.optLong("at")), c.optString("message"), red = !c.optBoolean("ok")))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }

    val attempts = p.optJSONArray("attempts").objects()
    add(header(tr("Payment attempts", "Попытки оплаты")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    if (attempts.isEmpty()) add(ListItem(ListItem.TYPE_SETTING, 0, R.drawable.baseline_history_24, tr("No payments yet.", "Платежей ещё не было."), false))
    attempts.forEachIndexed { i, a ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      val result = a.optString("result")
      val paid = result == "paid"
      val head = listOf(day(a.optLong("at")), a.optString("ref"), a.optString("amount").takeIf { it.isNotEmpty() }?.let { CardCheck.money(it, a.optString("currency", cur)) }.orEmpty())
        .filter { it.isNotEmpty() }.joinToString(" · ")
      val why = a.optString("whyText").takeIf { it.isNotEmpty() && it != "null" } ?: a.optString("why").takeIf { it.isNotEmpty() && it != "null" }
      val under = listOf(when (result) {
        "paid" -> tr("paid", "оплачено")
        "refused" -> tr("not paid", "не оплачено")
        else -> result
      }, a.optString("site"), why.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
      add(valued(0, if (paid) R.drawable.baseline_check_24 else R.drawable.baseline_block_24, head, under).apply { if (!paid) setTextColorId(ColorId.textNegative) })
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("Your server checks every change; this page cannot change anything by itself. Never type the card into a chat.",
      "Сервер проверяет каждое изменение; эта страница сама ничего не меняет. Никогда не вводите карту в чат.")))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    if (item.id == R.id.btn_suslikSecurePayOn) {
      view.toggler.setRadioEnabled(SusSecrets.payments?.optBoolean("enabled") == true, isUpdate)
      return
    }
    super.bind(item, view, isUpdate)
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikSecurePayOn -> {
        val on = adapter.toggleView(v)
        if (on) SusSecrets.send(this, "pay.on", JSONObject(), tr("Turn payments on", "Включить платежи")) { reload() }
        else SusSecrets.send(this, "pay.off", JSONObject(), "") { reload() }
      }
      R.id.btn_suslikSecureCard -> navigateTo(SusCardController(context(), tdlib))
      R.id.btn_suslikSecureLimits, R.id.btn_suslikSecureSpent -> navigateTo(SusLimitsController(context(), tdlib))
      R.id.btn_suslikSecureDelete -> confirm(tr("Delete the card from your server? Payments switch off.", "Удалить карту с сервера? Платежи выключатся."),
        tr("Delete card", "Удалить карту"), R.drawable.baseline_delete_24) {
        SusSecrets.send(this, "card.delete", JSONObject(), tr("Delete the payment card", "Удалить платёжную карту")) { reload() }
      }
    }
  }
}

/**
 * The payment card form: typed here, sent once in one signed change, stored on the server encrypted, never shown
 * again. The fields are emptied the moment he confirms, and when he leaves the page.
 */
// feature: secrets.payments
class SusCardController(context: Context, tdlib: Tdlib) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecureCard
  override fun getName(): CharSequence = tr("Payment card", "Платёжная карта")

  private val number = secretRow(R.id.edit_suslikCardNumber, tr("Card number", "Номер карты"), 23)
  private val exp = secretRow(R.id.edit_suslikCardExp, tr("Expiry (MM/YY)", "Срок (ММ/ГГ)"), 5)
  private val cvc = secretRow(R.id.edit_suslikCardCvc, "CVC", 4)
  private val name = secretRow(R.id.edit_suslikCardName, tr("Name on the card", "Имя на карте"), 80)
  private val line1 = secretRow(R.id.edit_suslikCardLine1, tr("Billing address", "Адрес для счёта"))
  private val line2 = secretRow(R.id.edit_suslikCardLine2, tr("Address, line 2 (optional)", "Адрес, строка 2 (необязательно)"))
  private val city = secretRow(R.id.edit_suslikCardCity, tr("City", "Город"))
  private val postal = secretRow(R.id.edit_suslikCardPostal, tr("Postal code", "Индекс"), 16)
  private val country = secretRow(R.id.edit_suslikCardCountry, tr("Country", "Страна"), 56)
  private val all get() = arrayOf(number, exp, cvc, name, line1, line2, city, postal, country)

  override fun reload() = SusSecrets.loadPayments(this) { if (draft.isEmpty()) rebuild() }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val now = SusSecrets.payments?.optJSONObject("card")
    add(note(if (now != null) tr("Now: ", "Сейчас: ") + cardLine(now) + " · " + now.optString("exp") + ". " +
        tr("A new card replaces it. The card is stored encrypted on your server and is never shown again.", "Новая карта заменит её. Карта хранится на сервере зашифрованной и больше не показывается.")
      else tr("No card yet. The card is stored encrypted on your server and is never shown again.", "Карты пока нет. Карта хранится на сервере зашифрованной и больше не показывается.")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    listOf(number, exp, cvc, name).forEach { add(it) }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(header(tr("Billing address, if a shop asks", "Адрес для счёта, если магазин спросит")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    listOf(line1, line2, city, postal, country).forEach { add(it) }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(action(R.id.btn_suslikSecureSave, R.drawable.baseline_check_24, tr("Save card", "Сохранить карту")))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("The fields are emptied as soon as you confirm. The assistant never sees the card: the server types it into the shop's page, only after you approved the payment in chat.",
      "Поля очищаются сразу после подтверждения. Ассистент карту не видит: сервер сам вводит её на странице магазина, только после вашего «да» в чате.")))
  }

  override fun inputType(item: ListItem): Int = when (item.id) {
    R.id.edit_suslikCardNumber -> InputType.TYPE_CLASS_NUMBER
    R.id.edit_suslikCardExp -> InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE
    R.id.edit_suslikCardCvc -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
    R.id.edit_suslikCardName -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or InputType.TYPE_TEXT_FLAG_CAP_WORDS
    R.id.edit_suslikCardPostal -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
    else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS
  }

  /** suslik://settings/demo-secrets-fill-card: the demo's test card in the fields (adb typing drops characters). */
  fun fillDemo() {
    fillTyped(number, "5555 5555 5555 4444"); fillTyped(exp, "11/31"); fillTyped(cvc, "987"); fillTyped(name, "Adrian Vale")
    fillTyped(line1, "12 Rue Exemple"); fillTyped(city, "Paris"); fillTyped(postal, "75001"); fillTyped(country, "France")
  }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikSecureSave) return
    val c = Calendar.getInstance()
    val numberText = draft.peek(fieldName(number))
    val expiry = CardCheck.formatExp(draft.peek(fieldName(exp)))
    when (CardCheck.problem(numberText, expiry, draft.peek(fieldName(cvc)), c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1)) {
      "number" -> return UI.showToast(tr("Check the card number.", "Проверьте номер карты."), Toast.LENGTH_SHORT)
      "exp" -> return UI.showToast(tr("The expiry is MM/YY, this month or later.", "Срок — ММ/ГГ, не раньше этого месяца."), Toast.LENGTH_SHORT)
      "cvc" -> return UI.showToast(tr("Check the CVC (3 digits, 4 on Amex).", "Проверьте CVC (3 цифры, у Amex 4)."), Toast.LENGTH_SHORT)
    }
    // Taken and blanked now: from here the card lives only in the signed change.
    val t = takeTyped(*all)
    val digits = CardCheck.digits(t[number].orEmpty())
    val card = JSONObject().put("number", digits).put("exp", expiry).put("cvc", t[cvc].orEmpty().trim()).put("name", t[name].orEmpty().trim())
      .put("address", JSONObject().put("line1", t[line1].orEmpty().trim()).put("line2", t[line2].orEmpty().trim()).put("city", t[city].orEmpty().trim())
        .put("postal", t[postal].orEmpty().trim()).put("country", t[country].orEmpty().trim()))
    val label = CardCheck.brand(digits).ifEmpty { tr("Card", "Карта") } + " •••• " + digits.takeLast(4)
    SusSecrets.send(this, "card.save", JSONObject().put("card", card), tr("Save $label", "Сохранить $label")) { r -> if (r?.ok() == true) navigateBack() }
  }
}

/** Limits per payment and per month (empty = no limit is kept as it is); in chat he can say them instead. */
// feature: secrets.payments
class SusLimitsController(context: Context, tdlib: Tdlib) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecureLimits
  override fun getName(): CharSequence = tr("Limits", "Лимиты")

  private val currency get() = SusSecrets.payments?.optJSONObject("limits")?.optString("currency", "EUR") ?: "EUR"
  private val per = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikLimitPer, 0, tr("Per payment", "За платёж")).setStringValue("")
    .setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(9)))
  private val month = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikLimitMonth, 0, tr("Per month", "В месяц")).setStringValue("")
    .setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(9)))
  private var filled = false

  override fun reload() = SusSecrets.loadPayments(this) { p ->
    val l = p?.optJSONObject("limits") ?: return@loadPayments rebuild()
    if (!filled) {
      filled = true
      if (per.stringValue.isEmpty() && !l.isNull("perPayment")) setField(per, l.optString("perPayment").removeSuffix(".00"))
      if (month.stringValue.isEmpty() && !l.isNull("monthly")) setField(month, l.optString("monthly").removeSuffix(".00"))
    }
    rebuild()
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    add(header(tr("Limits in ", "Лимиты в ") + currency))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(per)
    add(month)
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("A payment above either limit is refused, and so is one that would take the month over. Amounts like 200 or 49.90.",
      "Платёж больше любого из лимитов не пройдёт, как и тот, что превысит месячный. Суммы вроде 200 или 49.90.")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(action(R.id.btn_suslikSecureSave, R.drawable.baseline_check_24, tr("Save limits", "Сохранить лимиты")))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("Or say it in chat: “поставь лимит 200 за платёж и 400 в месяц”.", "Или скажите в чате: «поставь лимит 200 за платёж и 400 в месяц».")))
  }

  override fun editRow(item: ListItem, edit: org.thunderdog.challegram.widget.MaterialEditTextGroup) {
    SusSecretsPage.secretField(edit.editText, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
  }

  /** suslik://settings/demo-secrets-fill-limits: 400 per payment, 900 a month (adb typing drops characters). */
  fun fillDemo() {
    setField(per, "400"); setField(month, "900")
  }

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikSecureSave) return
    val ok = Regex("\\d{1,6}([.,]\\d{1,2})?")
    val a = per.stringValue.trim(); val b = month.stringValue.trim()
    if ((a.isEmpty() && b.isEmpty()) || (a.isNotEmpty() && !a.matches(ok)) || (b.isNotEmpty() && !b.matches(ok))) {
      return UI.showToast(tr("Limits are amounts like 200 or 49.90.", "Лимиты — суммы вроде 200 или 49.90."), Toast.LENGTH_SHORT)
    }
    val args = JSONObject()
    if (a.isNotEmpty()) args.put("per_payment", a.replace(',', '.'))
    if (b.isNotEmpty()) args.put("monthly", b.replace(',', '.'))
    val what = tr("Limits: %1\$s per payment, %2\$s a month", "Лимиты: %1\$s за платёж, %2\$s в месяц")
      .replace("%1\$s", if (a.isEmpty()) "—" else CardCheck.money(a.replace(',', '.'), currency)).replace("%2\$s", if (b.isEmpty()) "—" else CardCheck.money(b.replace(',', '.'), currency))
    SusSecrets.send(this, "pay.limits", args, what) { r -> if (r?.ok() == true) navigateBack() }
  }
}

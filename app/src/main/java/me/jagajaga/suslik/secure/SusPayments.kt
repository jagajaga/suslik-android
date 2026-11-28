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
  override fun getName(): CharSequence = "Payment card"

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
    val p = SusSecrets.payments ?: run { add(note("Loading…")); return@buildList }
    if (!p.optBoolean("published", true)) {
      add(note("Payments are not set up on this server."))
      return@buildList
    }
    add(note("The assistant pays only after you approve a summary in your own words in your chat with it (“pay”). It sees the brand and the last 4 digits, never the number or the CVC."))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_suslikSecurePayOn, R.drawable.baseline_account_balance_wallet_24, "Payments", false))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(if (p.optBoolean("enabled")) "Turning payments off needs no confirmation. The assistant cannot pay until you switch them on again."
      else "The assistant cannot pay. Switching payments on needs your confirmation."))

    val card = p.optJSONObject("card")
    val l = p.optJSONObject("limits") ?: JSONObject()
    val cur = l.optString("currency", "EUR")
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(valued(R.id.btn_suslikSecureCard, R.drawable.baseline_credit_card_24, if (card != null) cardLine(card) else "Add a card",
      if (card == null) "No card saved" else listOf("expires " + card.optString("exp"),
        "name " + if (card.optBoolean("hasName")) "✓" else "—", "billing address " + if (card.optBoolean("hasAddress")) "✓" else "—",
        card.optLong("updatedAt").takeIf { it > 0 }?.let { "saved " + day(it) }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(R.id.btn_suslikSecureSpent, R.drawable.baseline_data_usage_24, "This month",
      "%1\$s of %2\$s".replace("%1\$s", CardCheck.money(p.optString("spent", "0"), cur)).replace("%2\$s", money(l.optString("monthly").takeIf { !l.isNull("monthly") }, cur)) +
        " · per payment up to " + money(l.optString("perPayment").takeIf { !l.isNull("perPayment") }, cur)))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(action(R.id.btn_suslikSecureLimits, R.drawable.baseline_tune_24, "Change the limits"))
    if (card != null) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(action(R.id.btn_suslikSecureDelete, R.drawable.baseline_delete_24, "Delete the card", red = true))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    p.optJSONObject("lastChange")?.let { c ->
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(multi(0, if (c.optBoolean("ok")) R.drawable.baseline_history_24 else R.drawable.baseline_error_24,
        "Last change · " + moment(context(), c.optLong("at")), c.optString("message"), red = !c.optBoolean("ok")))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }

    val attempts = p.optJSONArray("attempts").objects()
    add(header("Payment attempts"))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    if (attempts.isEmpty()) add(ListItem(ListItem.TYPE_SETTING, 0, R.drawable.baseline_history_24, "No payments yet.", false))
    attempts.forEachIndexed { i, a ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      val result = a.optString("result")
      val paid = result == "paid"
      val head = listOf(day(a.optLong("at")), a.optString("ref"), a.optString("amount").takeIf { it.isNotEmpty() }?.let { CardCheck.money(it, a.optString("currency", cur)) }.orEmpty())
        .filter { it.isNotEmpty() }.joinToString(" · ")
      val why = a.optString("whyText").takeIf { it.isNotEmpty() && it != "null" } ?: a.optString("why").takeIf { it.isNotEmpty() && it != "null" }
      val under = listOf(when (result) {
        "paid" -> "paid"
        "refused" -> "not paid"
        else -> result
      }, a.optString("site"), why.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
      add(valued(0, if (paid) R.drawable.baseline_check_24 else R.drawable.baseline_block_24, head, under).apply { if (!paid) setTextColorId(ColorId.textNegative) })
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note("Your server checks every change; this page cannot change anything by itself. Never type the card into a chat."))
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
        if (on) SusSecrets.send(this, "pay.on", JSONObject(), "Turn payments on") { reload() }
        else SusSecrets.send(this, "pay.off", JSONObject(), "") { reload() }
      }
      R.id.btn_suslikSecureCard -> navigateTo(SusCardController(context(), tdlib))
      R.id.btn_suslikSecureLimits, R.id.btn_suslikSecureSpent -> navigateTo(SusLimitsController(context(), tdlib))
      R.id.btn_suslikSecureDelete -> confirm("Delete the card from your server? Payments switch off.",
        "Delete card", R.drawable.baseline_delete_24) {
        SusSecrets.send(this, "card.delete", JSONObject(), "Delete the payment card") { reload() }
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
  override fun getName(): CharSequence = "Payment card"

  private val number = secretRow(R.id.edit_suslikCardNumber, "Card number", 23)
  private val exp = secretRow(R.id.edit_suslikCardExp, "Expiry (MM/YY)", 5)
  private val cvc = secretRow(R.id.edit_suslikCardCvc, "CVC", 4)
  private val name = secretRow(R.id.edit_suslikCardName, "Name on the card", 80)
  private val line1 = secretRow(R.id.edit_suslikCardLine1, "Billing address")
  private val line2 = secretRow(R.id.edit_suslikCardLine2, "Address, line 2 (optional)")
  private val city = secretRow(R.id.edit_suslikCardCity, "City")
  private val postal = secretRow(R.id.edit_suslikCardPostal, "Postal code", 16)
  private val country = secretRow(R.id.edit_suslikCardCountry, "Country", 56)
  private val all get() = arrayOf(number, exp, cvc, name, line1, line2, city, postal, country)

  override fun reload() = SusSecrets.loadPayments(this) { if (draft.isEmpty()) rebuild() }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val now = SusSecrets.payments?.optJSONObject("card")
    add(note(if (now != null) "Now: " + cardLine(now) + " · " + now.optString("exp") + ". " +
        "A new card replaces it. The card is stored encrypted on your server and is never shown again."
      else "No card yet. The card is stored encrypted on your server and is never shown again."))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    listOf(number, exp, cvc, name).forEach { add(it) }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(header("Billing address, if a shop asks"))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    listOf(line1, line2, city, postal, country).forEach { add(it) }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(action(R.id.btn_suslikSecureSave, R.drawable.baseline_check_24, "Save card"))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note("The fields are emptied as soon as you confirm. The assistant never sees the card: the server types it into the shop's page, only after you approved the payment in chat."))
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
      "number" -> return UI.showToast("Check the card number.", Toast.LENGTH_SHORT)
      "exp" -> return UI.showToast("The expiry is MM/YY, this month or later.", Toast.LENGTH_SHORT)
      "cvc" -> return UI.showToast("Check the CVC (3 digits, 4 on Amex).", Toast.LENGTH_SHORT)
    }
    // Taken and blanked now: from here the card lives only in the signed change.
    val t = takeTyped(*all)
    val digits = CardCheck.digits(t[number].orEmpty())
    val card = JSONObject().put("number", digits).put("exp", expiry).put("cvc", t[cvc].orEmpty().trim()).put("name", t[name].orEmpty().trim())
      .put("address", JSONObject().put("line1", t[line1].orEmpty().trim()).put("line2", t[line2].orEmpty().trim()).put("city", t[city].orEmpty().trim())
        .put("postal", t[postal].orEmpty().trim()).put("country", t[country].orEmpty().trim()))
    val label = CardCheck.brand(digits).ifEmpty { "Card" } + " •••• " + digits.takeLast(4)
    SusSecrets.send(this, "card.save", JSONObject().put("card", card), "Save $label") { r -> if (r?.ok() == true) navigateBack() }
  }
}

/** Limits per payment and per month (empty = no limit is kept as it is); in chat he can say them instead. */
// feature: secrets.payments
class SusLimitsController(context: Context, tdlib: Tdlib) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecureLimits
  override fun getName(): CharSequence = "Limits"

  private val currency get() = SusSecrets.payments?.optJSONObject("limits")?.optString("currency", "EUR") ?: "EUR"
  private val per = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikLimitPer, 0, "Per payment").setStringValue("")
    .setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(9)))
  private val month = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikLimitMonth, 0, "Per month").setStringValue("")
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
    add(header("Limits in " + currency))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(per)
    add(month)
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note("A payment above either limit is refused, and so is one that would take the month over. Amounts like 200 or 49.90."))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(action(R.id.btn_suslikSecureSave, R.drawable.baseline_check_24, "Save limits"))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note("Or say it in chat: “set a limit of 200 per payment and 400 a month”."))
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
      return UI.showToast("Limits are amounts like 200 or 49.90.", Toast.LENGTH_SHORT)
    }
    val args = JSONObject()
    if (a.isNotEmpty()) args.put("per_payment", a.replace(',', '.'))
    if (b.isNotEmpty()) args.put("monthly", b.replace(',', '.'))
    val what = "Limits: %1\$s per payment, %2\$s a month"
      .replace("%1\$s", if (a.isEmpty()) "—" else CardCheck.money(a.replace(',', '.'), currency)).replace("%2\$s", if (b.isEmpty()) "—" else CardCheck.money(b.replace(',', '.'), currency))
    SusSecrets.send(this, "pay.limits", args, what) { r -> if (r?.ok() == true) navigateBack() }
  }
}

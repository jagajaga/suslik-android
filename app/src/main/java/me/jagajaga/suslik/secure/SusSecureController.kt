/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.content.Context
import android.os.Build
import android.text.InputType
import android.view.View
import me.jagajaga.suslik.core.CardCheck
import me.jagajaga.suslik.core.DemoSecure
import me.jagajaga.suslik.core.SecureOps
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.tr
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.ui.ListItem
import java.util.Locale

internal fun JSONArray?.objects(): List<JSONObject> = (0 until (this?.length() ?: 0)).mapNotNull { this!!.optJSONObject(it) }

internal fun header(text: String) = ListItem(ListItem.TYPE_HEADER, 0, 0, text, false)
internal fun note(text: String) = ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, text, false)
internal fun valued(id: Int, icon: Int, title: String, value: String = "") =
  ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, id, icon, title, false).setStringValue(value)
internal fun action(id: Int, icon: Int, title: String, red: Boolean = false) =
  ListItem(ListItem.TYPE_SETTING, id, icon, title, false).setTextColorId(if (red) ColorId.textNegative else ColorId.textNeutral)

/** "€200 per payment · €400 a month". */
internal fun limitsText(l: JSONObject?): String {
  if (l == null) return ""
  val cur = l.optString("currency", "EUR")
  return tr("%1\$s per payment · %2\$s a month", "%1\$s за платёж · %2\$s в месяц")
    .replace("%1\$s", CardCheck.money(l.optString("per_payment"), cur)).replace("%2\$s", CardCheck.money(l.optString("monthly"), cur))
}

internal fun cardText(card: JSONObject?): String =
  if (card == null) "" else card.optString("brand").ifEmpty { tr("Card", "Карта") } + " •••• " + card.optString("last4")

/** "in 25 min" until a request expires. */
internal fun leftText(expires: Long): String {
  val min = ((expires - System.currentTimeMillis() / 1000) / 60).coerceAtLeast(0)
  return if (min >= 60) tr("${min / 60} h left", "ещё ${min / 60} ч") else tr("$min min left", "ещё $min мин")
}

/**
 * Settings → Secrets & payments (owner only): what the web panel did, in the app. Secrets (set, rotate, never shown),
 * logins, the payment card, limits and on/off, the attempt log, and the assistant's requests waiting for approval.
 * Every change asks for the owner's fingerprint and is checked by the host (SusSecure, docs/modules/app-secure.md).
 */
// feature: settings.secrets
class SusSecureController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecure
  override fun getName(): CharSequence = title()

  companion object {
    fun title() = tr("Secrets & payments", "Секреты и платежи")
  }

  private var v: JSONObject? = null

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val view = v
    if (view == null) {
      add(note(tr("Loading…", "Загрузка…")))
      return@buildList
    }
    if (!view.optBoolean("available")) {
      add(note(tr("Secrets & payments are not set up on this server yet.", "Секреты и платежи на этом сервере ещё не настроены.")))
      return@buildList
    }
    val enrolled = SusSecure.enrolled(view)
    val pay = view.optJSONObject("payments") ?: JSONObject()
    val pending = view.optJSONObject("selfadmin")?.optJSONArray("pending")?.length() ?: 0
    if (SusDemo.isActive) android.util.Log.i("Suslik", "secure root: enrolled=$enrolled payments=${pay.optBoolean("enabled")} card=" +
      cardText(pay.optJSONObject("card")) + " limits=" + limitsText(pay.optJSONObject("limits")) + " pending=$pending")

    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(if (enrolled) valued(R.id.btn_suslikSecurePhone, R.drawable.baseline_fingerprint_24, tr("This phone", "Этот телефон"), tr("Can make changes", "Может вносить изменения"))
      else action(R.id.btn_suslikSecureSetup, R.drawable.baseline_fingerprint_24, tr("Set up this phone", "Настроить этот телефон")))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(if (enrolled) tr("Every change asks for your fingerprint, and your server checks that it was signed on this phone.",
        "Каждое изменение просит отпечаток, а сервер проверяет, что оно подписано на этом телефоне.")
      else tr("Once, with the 6-digit code from your authenticator app. After that every change asks for your fingerprint.",
        "Один раз, с 6-значным кодом из приложения-аутентификатора. Дальше каждое изменение просит отпечаток.")))

    add(header(tr("Waiting for you", "Ждёт вашего решения")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(valued(R.id.btn_suslikSecureApprovals, R.drawable.baseline_gavel_24, tr("Approvals", "Одобрения"),
      if (pending == 0) tr("Nothing waiting", "Ничего не ждёт") else tr("$pending waiting", "ждут: $pending")))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))

    add(header(tr("Payments", "Платежи")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_suslikSecurePayOn, R.drawable.baseline_account_balance_wallet_24, tr("Payments", "Платежи"), false))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    val card = pay.optJSONObject("card")
    add(valued(R.id.btn_suslikSecureCard, R.drawable.baseline_credit_card_24, if (card != null) cardText(card) else tr("Add a card", "Добавить карту"),
      card?.optString("exp").orEmpty()))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(R.id.btn_suslikSecureLimits, R.drawable.baseline_tune_24, tr("Limits", "Лимиты"), limitsText(pay.optJSONObject("limits"))))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    val l = pay.optJSONObject("limits")
    val cur = l?.optString("currency", "EUR") ?: "EUR"
    add(valued(R.id.btn_suslikSecureSpent, R.drawable.baseline_data_usage_24, tr("This month", "В этом месяце"),
      tr("%1\$s of %2\$s", "%1\$s из %2\$s").replace("%1\$s", CardCheck.money(String.format(Locale.ROOT, "%.2f", pay.optDouble("spent", 0.0)), cur))
        .replace("%2\$s", CardCheck.money(l?.optString("monthly").orEmpty(), cur))))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(R.id.btn_suslikSecureLog, R.drawable.baseline_history_24, tr("Payment attempts", "Попытки оплаты"), pay.optJSONArray("log")?.length()?.toString() ?: "0"))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("Limits and on/off can also be changed in chat, in your own words: “поставь лимит 200 за платёж и 400 в месяц”, “выключи платежи”.",
      "Лимиты и вкл/выкл можно менять и в чате своими словами: «поставь лимит 200 за платёж и 400 в месяц», «выключи платежи».")))

    add(header(tr("Secrets", "Секреты")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    val secrets = view.optJSONArray("secrets").objects()
    add(valued(R.id.btn_suslikSecureSecrets, R.drawable.baseline_vpn_key_24, tr("API keys", "API-ключи"),
      tr("${secrets.count { it.optBoolean("set") }} of ${secrets.size} set", "заданы ${secrets.count { it.optBoolean("set") }} из ${secrets.size}")))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    val google = view.optJSONArray("google").objects()
    val grants = view.optJSONArray("grants")?.length() ?: 0
    add(valued(R.id.btn_suslikSecureLogins, R.drawable.baseline_account_circle_24, tr("Logins", "Входы"),
      tr("${google.size} Google · $grants permissions", "Google: ${google.size} · разрешений: $grants")))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))

    if (enrolled) {
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(action(R.id.btn_suslikSecureForget, R.drawable.baseline_delete_24, tr("Forget this phone", "Забыть этот телефон"), red = true))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    if (item.id == R.id.btn_suslikSecurePayOn) {
      view.toggler.setRadioEnabled(v?.optJSONObject("payments")?.optBoolean("enabled") == true, isUpdate)
    } else {
      view.setData(item.stringValue)
    }
  }

  override fun onReady() = load()

  private fun load() = SusSecure.load(this) { j -> v = j; rebuild() }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) load() // back from a page under this one
    focusedOnce = true
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikSecureSetup -> setUp()
      R.id.btn_suslikSecurePayOn -> {
        val on = adapter.toggleView(v)
        if (on) SusSecure.send(this, "pay.on", JSONObject(), tr("Turn payments on", "Включить платежи")) { _, _ -> load() }
        else SusSecure.send(this, "pay.off", JSONObject(), "") { _, _ -> load() }
      }
      R.id.btn_suslikSecureCard -> navigateTo(SusCardController(context(), tdlib))
      R.id.btn_suslikSecureLimits -> navigateTo(SusLimitsController(context(), tdlib))
      R.id.btn_suslikSecureSpent, R.id.btn_suslikSecureLog -> navigateTo(SusPayLogController(context(), tdlib))
      R.id.btn_suslikSecureApprovals -> navigateTo(SusApprovalsController(context(), tdlib))
      R.id.btn_suslikSecureSecrets -> navigateTo(SusSecretsController(context(), tdlib))
      R.id.btn_suslikSecureLogins -> navigateTo(SusLoginsController(context(), tdlib))
      R.id.btn_suslikSecureForget -> confirm(tr("This phone will no longer be able to change secrets, the card or limits, or approve requests. Set it up again with your code.",
        "Этот телефон больше не сможет менять секреты, карту, лимиты и одобрять запросы. Снова настроить можно с кодом."),
        tr("Forget this phone", "Забыть телефон"), R.drawable.baseline_delete_24) {
        val fp = SusPhoneKey.publicKey()?.let { SecureOps.fingerprint(it) } ?: return@confirm
        SusSecure.send(this, "device.forget", JSONObject().put("device", fp), tr("Forget this phone", "Забыть этот телефон")) { ok, _ ->
          if (ok) SusPhoneKey.forget()
          load()
        }
      }
    }
  }

  /** Once per phone: the authenticator's code proves it is the owner; the key is made here and signed with. */
  private fun setUp() {
    val group = openInputAlert(tr("Set up this phone", "Настроить этот телефон"),
      tr("6-digit code from your authenticator", "6-значный код из аутентификатора"), R.string.Done, R.string.Cancel,
      if (SusDemo.isActive) DemoSecure.CODE else "", { _, result ->
        val code = result.trim().replace(" ", "")
        if (!code.matches(Regex("\\d{6}"))) return@openInputAlert false
        val name = (Build.MANUFACTURER + " " + Build.MODEL).trim()
        SusSecure.send(this, "device.enroll", JSONObject().put("code", code).put("name", name),
          tr("Let this phone make changes", "Разрешить этому телефону изменения")) { _, _ -> load() }
        true
      }, true)
    group?.editText?.inputType = InputType.TYPE_CLASS_NUMBER
  }
}

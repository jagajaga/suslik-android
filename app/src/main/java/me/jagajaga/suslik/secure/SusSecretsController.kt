/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.CardCheck
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.ui.ListItem

/** "€200" or "no limit". */
internal fun money(amount: String?, cur: String): String =
  if (amount.isNullOrEmpty() || amount == "null") tr("no limit", "без лимита") else CardCheck.money(amount, cur)

internal fun cardLine(card: JSONObject?): String =
  if (card == null) tr("No card saved", "Карта не сохранена") else card.optString("brand").ifEmpty { tr("Card", "Карта") } + " •••• " + card.optString("last4")

/**
 * Settings → Secrets (what the gateway's web secrets panel has, editable on the phone too): the web panel's sections, each a page, as Telegram X's settings are
 * built: API keys & secrets, Google accounts, Slack workspaces, Self-administration, Payment card; this phone's key on
 * top. Values are write-only: never shown, only whether they are set and their last 4.
 */
// feature: settings.secrets
class SusSecretsController(context: Context, tdlib: Tdlib) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecrets
  override fun getName(): CharSequence = title()

  companion object {
    fun title() = tr("Secrets", "Секреты")
  }

  private var loaded = false

  override fun reload() = SusSecrets.loadAll(this) {
    loaded = true
    if (SusDemo.isActive) logRoot()
    rebuild()
  }

  private fun logRoot() {
    val o = SusSecrets.overview
    val keys = o?.optJSONArray("secrets").objects()
    val pay = SusSecrets.payments
    android.util.Log.i("Suslik", "secrets root: enrolled=${SusSecrets.enrolled()} set=${keys.count { it.optBoolean("set") }}/${keys.size}" +
      " pending=${SusSecrets.selfadmin?.optJSONArray("pending")?.length() ?: 0} locked=${SusSecrets.selfadmin?.optBoolean("locked")}" +
      " payments=${pay?.optBoolean("enabled")} card=${cardLine(pay?.optJSONObject("card"))}" +
      (Secrets.only(o)?.let { " only=" + it.joinToString(",") } ?: ""))
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val o = SusSecrets.overview
    if (o == null) {
      add(note(if (loaded && SusSecrets.hidden) tr("Secrets are not set up on this server, or this account is not the owner's.",
          "Секреты на этом сервере не настроены, или это не аккаунт владельца.") else tr("Loading…", "Загрузка…")))
      return@buildList
    }
    val enrolled = SusSecrets.enrolled(o)
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(if (enrolled) valued(R.id.btn_suslikSecurePhone, R.drawable.baseline_fingerprint_24, tr("This phone", "Этот телефон"),
        tr("Can make changes", "Может вносить изменения"))
      else action(R.id.btn_suslikSecureSetup, R.drawable.baseline_fingerprint_24, tr("Set up this phone", "Настроить этот телефон")))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(if (enrolled) tr("Every change asks for your fingerprint, face or passcode, and your server checks that this phone signed it. You get a notification for each one.",
        "Каждое изменение просит отпечаток, лицо или код телефона, а сервер проверяет, что его подписал этот телефон. О каждом приходит уведомление.")
      else tr("Once, with the 6-digit code of your authenticator (the same as on the web panel). After that every change asks for your fingerprint, face or passcode.",
        "Один раз, с 6-значным кодом аутентификатора (тем же, что в веб-панели). Дальше каждое изменение просит отпечаток, лицо или код телефона.")))

    applyRow(R.id.btn_suslikSecretsApply)?.let {
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(it)
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }

    val keys = o.optJSONArray("secrets").objects()
    val missing = keys.count { it.optBoolean("required") && !it.optBoolean("set") }
    val google = o.optJSONObject("google")?.optJSONArray("accounts").objects()
    val slack = o.optJSONObject("slack")?.optJSONArray("workspaces").objects()
    val sa = SusSecrets.selfadmin
    val waiting = sa?.optJSONArray("pending")?.length() ?: 0
    val pay = SusSecrets.payments

    add(header(tr("On your server", "На вашем сервере")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(valued(R.id.btn_suslikSecretsKeys, R.drawable.baseline_vpn_key_24, tr("API keys & secrets", "API-ключи и секреты"),
      tr("${keys.count { it.optBoolean("set") }} of ${keys.size} set", "заданы ${keys.count { it.optBoolean("set") }} из ${keys.size}") +
        if (missing > 0) tr(" · $missing required missing", " · нужен ещё $missing") else ""))
    // A server set up from the setup page keeps only API keys here (`only: ["keys"]`): its Google accounts, Telegram and
    // the rest are in Settings ▸ Connections, and it has no Slack, payments or self-administration.
    if (Secrets.only(o) != null) {
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(note(tr("Values are write-only: never shown here, only whether they are set and their last 4 characters. Accounts are connected in Settings ▸ Connections.",
        "Значения только записываются: здесь видно лишь, заданы ли они, и последние 4 символа. Аккаунты подключаются в Настройках ▸ Подключения.")))
      addDevices(o, enrolled)
      return@buildList
    }
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(R.id.btn_suslikSecretsGoogle, R.drawable.baseline_account_circle_24, tr("Google accounts", "Аккаунты Google"), when {
      o.optJSONObject("google")?.optBoolean("configured") == false -> tr("Not configured", "Не настроено")
      google.isEmpty() -> tr("None linked", "Не привязаны")
      else -> tr("${google.count { it.optBoolean("linked") }} linked", "привязано: ${google.count { it.optBoolean("linked") }}") +
        google.count { !it.optBoolean("linked") }.let { n -> if (n > 0) tr(" · $n need a new sign-in", " · нужен новый вход: $n") else "" }
    }))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(R.id.btn_suslikSecretsSlack, R.drawable.baseline_forum_24, tr("Slack workspaces", "Пространства Slack"),
      if (slack.isEmpty()) tr("None", "Нет") else slack.joinToString(", ") { w -> w.optString("label") + ": " +
        if (w.optBoolean("linked")) tr("linked", "привязано") else tr("not linked", "не привязано") }))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(R.id.btn_suslikSecretsSelfadmin, R.drawable.baseline_gavel_24, tr("Self-administration", "Самоуправление"), when {
      sa == null -> tr("Loading…", "Загрузка…")
      !sa.optBoolean("published") -> tr("Not set up", "Не настроено")
      sa.optBoolean("locked") -> tr("Locked", "Заблокировано") + if (waiting > 0) tr(" · $waiting waiting", " · ждут: $waiting") else ""
      waiting > 0 -> tr("$waiting waiting for you", "ждут вашего решения: $waiting")
      else -> tr("Nothing waiting", "Ничего не ждёт")
    }))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(R.id.btn_suslikSecretsPayments, R.drawable.baseline_credit_card_24, tr("Payment card", "Платёжная карта"),
      if (pay == null) tr("Loading…", "Загрузка…") else cardLine(pay.optJSONObject("card")) + " · " +
        if (pay.optBoolean("enabled")) tr("payments on", "платежи вкл.") else tr("payments off", "платежи выкл.")))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("The same as the web panel. Values are write-only: never shown here, only whether they are set and their last 4 characters.",
      "То же, что в веб-панели. Значения только записываются: здесь видно лишь, заданы ли они, и последние 4 символа.")))

    addDevices(o, enrolled)
  }

  private fun MutableList<ListItem>.addDevices(o: JSONObject, enrolled: Boolean) {
    val devices = o.optJSONArray("devices").objects()
    if (devices.isNotEmpty() || enrolled) {
      add(header(tr("Devices that can make changes", "Устройства, которые могут вносить изменения")))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      val mine = SusPhoneKey.publicKey()?.let { Secrets.keyId(it) }
      devices.forEachIndexed { i, d ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        val me = d.optString("id") == mine
        add(valued(R.id.btn_suslikSecretsDevice, if (me) R.drawable.baseline_fingerprint_24 else R.drawable.baseline_devices_other_24,
          d.optString("name").ifEmpty { d.optString("id") } + if (me) tr(" (this phone)", " (этот телефон)") else "",
          tr("set up ", "настроено ") + day(d.optLong("enrolled")) + " · " + d.optString("id")).setData(d))
      }
      if (enrolled) {
        add(ListItem(ListItem.TYPE_SEPARATOR))
        add(action(R.id.btn_suslikSecureForget, R.drawable.baseline_delete_24, tr("Forget this phone", "Забыть этот телефон"), red = true))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
  }

  /** Coloured icon tiles, as on the Settings page. */
  private fun tile(id: Int): Int = when (id) {
    R.id.btn_suslikSecretsKeys -> 0xFFF5A33A.toInt()
    R.id.btn_suslikSecretsGoogle -> 0xFF3390EC.toInt()
    R.id.btn_suslikSecretsSlack -> 0xFF8B6CE0.toInt()
    R.id.btn_suslikSecretsSelfadmin -> 0xFF22B3A0.toInt()
    R.id.btn_suslikSecretsPayments -> 0xFF4CAF50.toInt()
    R.id.btn_suslikSecurePhone, R.id.btn_suslikSecureSetup -> 0xFF5B6CD8.toInt()
    else -> 0
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setSuslikIconTile(tile(item.id))
    super.bind(item, view, isUpdate)
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    when (v.id) {
      R.id.btn_suslikSecureSetup -> SusSecrets.setUp(this)
      R.id.btn_suslikSecretsKeys -> navigateTo(SusSecretKeysController(context(), tdlib))
      R.id.btn_suslikSecretsGoogle -> navigateTo(SusGoogleController(context(), tdlib))
      R.id.btn_suslikSecretsSlack -> navigateTo(SusSlackController(context(), tdlib))
      R.id.btn_suslikSecretsSelfadmin -> navigateTo(SusSelfAdminController(context(), tdlib))
      R.id.btn_suslikSecretsPayments -> navigateTo(SusPaymentsController(context(), tdlib))
      R.id.btn_suslikSecretsDevice -> {
        val d = item?.data as? JSONObject ?: return
        val mine = SusPhoneKey.publicKey()?.let { Secrets.keyId(it) }
        if (d.optString("id") == mine) return forgetThis()
        val name = d.optString("name").ifEmpty { d.optString("id") }
        confirm(tr("$name will no longer be able to make changes. It can be set up again with your code.",
          "$name больше не сможет вносить изменения. Снова настроить можно с кодом."), tr("Forget $name", "Забыть $name"), R.drawable.baseline_delete_24) {
          SusSecrets.send(this, "device.forget", JSONObject().put("device", d.optString("id")), tr("Forget $name", "Забыть $name")) { reload() }
        }
      }
      R.id.btn_suslikSecureForget -> forgetThis()
    }
  }

  private fun forgetThis() = confirm(tr("This phone will no longer be able to change secrets, the card or limits, or approve requests. Set it up again with your code.",
    "Этот телефон больше не сможет менять секреты, карту, лимиты и одобрять запросы. Снова настроить можно с кодом."),
    tr("Forget this phone", "Забыть этот телефон"), R.drawable.baseline_delete_24) {
    val key = SusPhoneKey.publicKey() ?: return@confirm
    SusSecrets.send(this, "device.forget", JSONObject().put("device", Secrets.keyId(key)), tr("Forget this phone", "Забыть этот телефон")) { c ->
      if (c?.ok() == true) SusPhoneKey.forget()
      reload()
    }
  }
}

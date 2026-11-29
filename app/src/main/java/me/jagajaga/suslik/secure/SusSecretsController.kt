/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.CardCheck
import me.jagajaga.suslik.core.PhoneForget
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.settings.SusDemo
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/** "€200" or "no limit". */
internal fun money(amount: String?, cur: String): String =
  if (amount.isNullOrEmpty() || amount == "null") "no limit" else CardCheck.money(amount, cur)

internal fun cardLine(card: JSONObject?): String =
  if (card == null) "No card saved" else card.optString("brand").ifEmpty { "Card" } + " •••• " + card.optString("last4")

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
    fun title() = "Secrets"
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
      add(note(if (loaded && SusSecrets.hidden) "Secrets are not set up on this server, or this account is not the owner's." else "Loading…"))
      return@buildList
    }
    val enrolled = SusSecrets.enrolled(o)
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(if (enrolled) valued(R.id.btn_suslikSecurePhone, R.drawable.baseline_fingerprint_24, "This phone",
        "Can make changes")
      else action(R.id.btn_suslikSecureSetup, R.drawable.baseline_fingerprint_24, "Set up this phone"))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(if (enrolled) "Every change asks for your fingerprint, face or passcode, and your server checks that this phone signed it. You get a notification for each one."
      else "Once, with the 6-digit code of your authenticator (the same as on the web panel). After that every change asks for your fingerprint, face or passcode."))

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

    add(header("On your server"))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(valued(R.id.btn_suslikSecretsKeys, R.drawable.baseline_vpn_key_24, "API keys & secrets",
      "${keys.count { it.optBoolean("set") }} of ${keys.size} set" +
        if (missing > 0) " · $missing required missing" else ""))
    // A server set up from the setup page keeps only API keys here (`only: ["keys"]`): its Google accounts, Telegram and
    // the rest are in Settings ▸ Connections, and it has no Slack, payments or self-administration.
    if (Secrets.only(o) != null) {
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(note("Values are write-only: never shown here, only whether they are set and their last 4 characters. Accounts are connected in Settings ▸ Connections."))
      addDevices(o, enrolled)
      return@buildList
    }
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(R.id.btn_suslikSecretsGoogle, R.drawable.baseline_account_circle_24, "Google accounts", when {
      o.optJSONObject("google")?.optBoolean("configured") == false -> "Not configured"
      google.isEmpty() -> "None linked"
      else -> "${google.count { it.optBoolean("linked") }} linked" +
        google.count { !it.optBoolean("linked") }.let { n -> if (n > 0) " · $n need a new sign-in" else "" }
    }))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(R.id.btn_suslikSecretsSlack, R.drawable.baseline_forum_24, "Slack workspaces",
      if (slack.isEmpty()) "None" else slack.joinToString(", ") { w -> w.optString("label") + ": " +
        if (w.optBoolean("linked")) "linked" else "not linked" }))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(R.id.btn_suslikSecretsSelfadmin, R.drawable.baseline_gavel_24, "Self-administration", when {
      sa == null -> "Loading…"
      !sa.optBoolean("published") -> "Not set up"
      sa.optBoolean("locked") -> "Locked" + if (waiting > 0) " · $waiting waiting" else ""
      waiting > 0 -> "$waiting waiting for you"
      else -> "Nothing waiting"
    }))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(R.id.btn_suslikSecretsPayments, R.drawable.baseline_credit_card_24, "Payment card",
      if (pay == null) "Loading…" else cardLine(pay.optJSONObject("card")) + " · " +
        if (pay.optBoolean("enabled")) "payments on" else "payments off"))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note("The same as the web panel. Values are write-only: never shown here, only whether they are set and their last 4 characters."))

    addDevices(o, enrolled)
  }

  private fun MutableList<ListItem>.addDevices(o: JSONObject, enrolled: Boolean) {
    val devices = o.optJSONArray("devices").objects()
    if (devices.isNotEmpty() || enrolled) {
      add(header("Devices that can make changes"))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      val mine = SusPhoneKey.publicKey()?.let { Secrets.keyId(it) }
      devices.forEachIndexed { i, d ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        val me = d.optString("id") == mine
        add(valued(R.id.btn_suslikSecretsDevice, if (me) R.drawable.baseline_fingerprint_24 else R.drawable.baseline_devices_other_24,
          d.optString("name").ifEmpty { d.optString("id") } + if (me) " (this phone)" else "",
          "set up " + day(d.optLong("enrolled")) + " · " + d.optString("id")).setData(d))
      }
      if (enrolled) {
        add(ListItem(ListItem.TYPE_SEPARATOR))
        add(action(R.id.btn_suslikSecureForget, R.drawable.baseline_delete_24, "Forget this phone", red = true))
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
        confirm("$name will no longer be able to make changes. It can be set up again with your code.", "Forget $name", R.drawable.baseline_delete_24) {
          SusSecrets.send(this, "device.forget", JSONObject().put("device", d.optString("id")), "Forget $name") { reload() }
        }
      }
      R.id.btn_suslikSecureForget -> forgetThis()
    }
  }

  private fun forgetThis() = confirm("This phone will no longer be able to change secrets, the card or limits, or approve requests. Set it up again with your code.",
    "Forget this phone", R.drawable.baseline_delete_24) {
    val key = SusPhoneKey.publicKey()
    if (key == null) {
      if (SusPhoneKey.isUnreadable()) UI.showToast(SusPhoneKey.cannotRead(), Toast.LENGTH_LONG)
      return@confirm
    }
    SusSecrets.send(this, "device.forget", JSONObject().put("device", Secrets.keyId(key)), "Forget this phone",
      forget = PhoneForget(SusSecrets.account(), key)) { reload() }
  }
}

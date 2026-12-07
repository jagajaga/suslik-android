/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.settings.SusDemo
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.ui.ListItem

/** "Set · ····bbb2 · changed Nov 19 from the app on Pixel 9" / "Not set · required". */
internal fun stateLine(s: JSONObject): String {
  val parts = mutableListOf<String>()
  if (s.optBoolean("set")) {
    parts.add("Set")
    s.optString("last4").takeIf { it.isNotEmpty() && it != "null" }?.let { parts.add("····$it") }
  } else {
    parts.add("Not set")
    if (s.optBoolean("required")) parts.add("required")
  }
  s.optJSONObject("changed")?.let { c -> if (c.optLong("at") > 0) parts.add("changed " + day(c.optLong("at")) + " " + byText(c.optString("by"))) }
  return parts.joinToString(" · ")
}

/**
 * What to call a key on screen: its label ("WhatsApp backup key"), else its description (the web panel sends no label),
 * else what its kind says, else its name in words. Never the variable name: that stays for links and the API.
 */
internal fun keyName(key: String, s: JSONObject? = Secrets.secret(SusSecrets.overview, key)): String {
  val label = s?.optString("label").orEmpty().trim()
  if (label.isNotEmpty() && label != "null") return label
  val desc = s?.optString("description").orEmpty().trim().ifEmpty { kindText(key, s?.optString("kind").orEmpty()) }
  return desc.ifEmpty { Secrets.humanKey(key) }
}

/** What a key is, in words, when the server has no description (a new Slack workspace's key). */
internal fun kindText(key: String, kind: String): String = when {
  kind == "slack_user_token" || key.startsWith("SLACK_USER_TOKEN_") -> "Slack: the User OAuth Token (xoxp-…). The host checks it with Slack and links the workspace; nothing restarts."
  kind == "slack_client_id" || key.startsWith("SLACK_CLIENT_ID_") -> "Slack: the app's Client ID (for Slack sign-in)."
  kind == "slack_client_secret" || key.startsWith("SLACK_CLIENT_SECRET_") -> "Slack: the app's Client Secret (for Slack sign-in)."
  kind == "google_token" -> "A Google account's token, made by signing in with Google."
  else -> ""
}

/**
 * API keys & secrets: every key of the web panel in its order, with its description, whether it is set, its last 4
 * and the last change. A key opens its own page to set, rotate or clear it.
 */
// feature: secrets.keys
class SusSecretKeysController(context: Context, tdlib: Tdlib) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecretKeys
  override fun getName(): CharSequence = "API keys & secrets"

  override fun reload() = SusSecrets.loadOverview(this) { o ->
    if (SusDemo.isActive && o != null) android.util.Log.i("Suslik", "secrets keys: " + o.optJSONArray("secrets").objects().joinToString(" ") { s ->
      s.optString("key") + "=" + (if (s.optBoolean("set")) "set" else "unset") + (s.optString("last4").takeIf { it.isNotEmpty() && it != "null" }?.let { ":$it" } ?: "")
    })
    rebuild()
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val o = SusSecrets.overview ?: run { add(note("Loading…")); return@buildList }
    add(note("Tap a key to set or rotate it. Values are write-only: this page never shows a stored secret, only whether it is set and its last 4 characters."))
    applyRow(R.id.btn_suslikSecretsApply)?.let {
      add(ListItem(ListItem.TYPE_SHADOW_TOP)); add(it); add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    // Required: exactly the keys the server marks so (its AI provider's, a switched-on module's); the rest are optional.
    // The app never decides which: a server on a subscription has none, and then there are no sections at all.
    val all = o.optJSONArray("secrets").objects()
    val required = Secrets.requiredKeys(o).toSet()
    val groups = if (required.isEmpty()) listOf(null to all)
      else listOf("Required by your setup" to all.filter { it.optString("key") in required },
        "Optional" to all.filter { it.optString("key") !in required })
    var first = true
    groups.filter { it.second.isNotEmpty() }.forEach { (title, keys) ->
      title?.let { add(header(it)) }
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      keys.forEachIndexed { i, s ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        val key = s.optString("key")
        val desc = s.optString("description").ifEmpty { kindText(key, s.optString("kind")) }
        val name = keyName(key, s)
        val missing = s.optBoolean("required") && !s.optBoolean("set")
        // Its label, then what it is for (once: without a label the description is the name already).
        add(multi(if (first) R.id.btn_suslikSecureFirst else R.id.btn_suslikSecretKeyRow, R.drawable.baseline_vpn_key_24, stateLine(s),
          if (desc.isEmpty() || desc == name) name else "$name\n$desc", payload = key).apply { if (missing) setTextColorId(ColorId.textNegative) })
        first = false
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    add(note("Saving a key the assistant uses restarts it (about a minute); the running backfill is untouched. Slack keys and test keys restart nothing."))
  }

  override fun onClick(v: View) {
    val key = (v.tag as? ListItem)?.payload as? String ?: return
    navigateTo(SusSecretKeyController(context(), tdlib, key))
  }
}

/**
 * One key: what it is for, its state, and a write-only field to set or rotate it (checked against its format as he
 * types; the host has the last word); Clear removes it. The typed value goes into one signed change and is gone from
 * the page at once (SecretDraft), whatever the answer.
 */
// feature: secrets.keys
class SusSecretKeyController(context: Context, tdlib: Tdlib, private val key: String) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecretKey
  override fun getName(): CharSequence = keyName(key)

  private val value = secretRow(R.id.edit_suslikSecretValue, "New value", Secrets.MAX_VALUE)
  private val check = checkRow(R.id.btn_suslikSecretCheck)

  override fun reload() = SusSecrets.loadOverview(this) { if (it != null) rebuild() }

  private fun secret(): JSONObject? = Secrets.secret(SusSecrets.overview, key)
  private fun kind(): String = secret()?.optString("kind")?.ifEmpty { null } ?: when {
    key.startsWith("SLACK_USER_TOKEN_") -> "slack_user_token"
    key.startsWith("SLACK_CLIENT_ID_") -> "slack_client_id"
    key.startsWith("SLACK_CLIENT_SECRET_") -> "slack_client_secret"
    key.startsWith("GOOGLE_REFRESH_TOKEN_") -> "google_token"
    else -> "secret"
  }
  private fun hint(): String = secret()?.optJSONObject("format")?.optString("hint").orEmpty().ifEmpty { Secrets.builtInHint(key) }
  private fun pattern(): String = secret()?.optJSONObject("format")?.optString("pattern").orEmpty()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val s = secret()
    val desc = s?.optString("description")?.ifEmpty { null } ?: kindText(key, kind())
    if (desc.isNotEmpty() && desc != keyName(key)) add(note(desc))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(multi(0, R.drawable.baseline_vpn_key_24, "Now",
      if (s != null) stateLine(s) else Secrets.unlistedState(key), red = s?.optBoolean("required") == true && !s.optBoolean("set")))
    applyRow(R.id.btn_suslikSecretsApply)?.takeIf { SusSecrets.followed?.change?.keys?.contains(key) == true }?.let {
      add(ListItem(ListItem.TYPE_SEPARATOR)); add(it)
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))

    if (kind() == "google_token") {
      add(note("This token is made by signing in with Google: use Re-login on Google accounts. Clearing it unlinks the account."))
    } else {
      add(header(if (s?.optBoolean("set") == true) "Rotate: enter a new value" else "Set: enter the value"))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(value)
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(check.setStringValue(checkText()))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(note(when {
        kind() == "slack_user_token" -> "Saving sends it to your server: the host checks it with Slack and links the workspace. Nothing restarts."
        s?.optBoolean("restartsAssistant", true) != false && kind() == "secret" -> "Saving restarts the assistant (about a minute). The field is emptied as soon as you confirm."
        else -> "Saving restarts nothing. The field is emptied as soon as you confirm."
      }))
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    if (kind() != "google_token") add(action(R.id.btn_suslikSecureSet, R.drawable.baseline_check_24, "Save"))
    if (s?.optBoolean("set") == true) {
      if (kind() != "google_token") add(ListItem(ListItem.TYPE_SEPARATOR))
      add(action(R.id.btn_suslikSecureClear, R.drawable.baseline_delete_24, if (kind() == "google_token") "Unlink this Google account"
        else "Clear this secret", red = true))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  /** The live check under the field: the hint, or what is wrong (never the value). */
  private fun problem(): String? = draft.peek(fieldName(value)).takeIf { it.isNotEmpty() }?.let { Secrets.valueProblem(key, it, pattern()) }

  private fun checkText(): String {
    val typed = draft.peek(fieldName(value))
    val p = problem()
    return when {
      typed.isEmpty() -> hint().ifEmpty { "any text, up to 8192 characters" }
      p == null -> "Looks right" + hint().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
      else -> problemText(p)
    }
  }

  private fun problemText(p: String): String = when (p) {
    "empty", "too_long", "control" -> "That value cannot be saved (empty, too long or with control characters)."
    "slack_app_token" -> "This is an app-level token (xapp-…): not needed here. A User OAuth Token starts with xoxp-."
    "slack_bot_token" -> "This is a bot token (xoxb-…): not used here. A User OAuth Token starts with xoxp-."
    "slack_cut_token" -> "Not a whole Slack user token: copy the User OAuth Token again."
    "slack_token_elsewhere" -> "This is a Slack token: it goes in the Slack workspace's user token (Settings ▸ Secrets ▸ Slack)."
    "google_client_id" -> "This is the Google Client ID: paste it in the ${keyName("GOOGLE_OAUTH_CLIENT_ID")}."
    "google_token" -> "This is a Google access or refresh token, not the client secret."
    else -> "Does not look right" + hint().takeIf { it.isNotEmpty() }?.let { ": $it" }.orEmpty()
  }

  override fun onText(id: Int, item: ListItem, text: String) {
    super.onText(id, item, text)
    if (id == value.id) {
      if (SusDemo.isActive) android.util.Log.i("Suslik", "secrets check: ${problem() ?: "ok"}") // the problem's code, never the text
      check.setStringValue(checkText())
      check.setTextColorId(if (problem() != null) ColorId.textNegative else ColorId.NONE)
      // Called also while the list binds the field (setText): the row is refreshed after that layout, not inside it.
      getRecyclerView().post { if (ready) refresh(check.id) }
    }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    if (item.id == check.id) {
      bindCheckRow(view, item.stringValue.orEmpty(), if (item.getTextColorId(ColorId.NONE) == ColorId.textNegative) ColorId.textNegative else 0)
      return
    }
    super.bind(item, view, isUpdate)
  }

  /** suslik://settings/demo-secrets-fill-value: a test value in the field (adb typing drops characters). */
  fun fillDemo(v: String) = fillTyped(value, v)

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikSecureSet -> save()
      R.id.btn_suslikSecureClear -> confirm("Remove the ${keyName(key)} from your server?", "Clear", R.drawable.baseline_delete_24) {
        SusSecrets.send(this, "secret.clear", JSONObject().put("key", key), "Clear the ${keyName(key)}") { reload() }
      }
    }
  }

  private fun save() {
    val p = problem()
    if (draft.peek(fieldName(value)).isEmpty()) return org.thunderdog.challegram.tool.UI.showToast("Enter a value first.", android.widget.Toast.LENGTH_SHORT)
    if (p != null) return org.thunderdog.challegram.tool.UI.showToast(problemText(p), android.widget.Toast.LENGTH_LONG)
    // Taken and blanked now: the value lives only in the signed change from here on.
    val typed = takeTyped(value)[value].orEmpty()
    SusSecrets.send(this, "secret.set", JSONObject().put("key", key).put("value", typed), "Set the ${keyName(key)}") { reload() }
    check.setStringValue(checkText()); check.setTextColorId(ColorId.NONE); getRecyclerView().post { if (ready) refresh(check.id) }
  }
}

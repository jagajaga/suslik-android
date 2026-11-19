/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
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
    parts.add(tr("Set", "Задан"))
    s.optString("last4").takeIf { it.isNotEmpty() && it != "null" }?.let { parts.add("····$it") }
  } else {
    parts.add(tr("Not set", "Не задан"))
    if (s.optBoolean("required")) parts.add(tr("required", "обязательный"))
  }
  s.optJSONObject("changed")?.let { c -> if (c.optLong("at") > 0) parts.add(tr("changed ", "изменён ") + day(c.optLong("at")) + " " + byText(c.optString("by"))) }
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
  kind == "slack_user_token" || key.startsWith("SLACK_USER_TOKEN_") -> tr("Slack: the User OAuth Token (xoxp-…). The host checks it with Slack and links the workspace; nothing restarts.",
    "Slack: User OAuth Token (xoxp-…). Сервер проверит его в Slack и привяжет пространство; ничего не перезапускается.")
  kind == "slack_client_id" || key.startsWith("SLACK_CLIENT_ID_") -> tr("Slack: the app's Client ID (for Slack sign-in).", "Slack: Client ID приложения (для входа через Slack).")
  kind == "slack_client_secret" || key.startsWith("SLACK_CLIENT_SECRET_") -> tr("Slack: the app's Client Secret (for Slack sign-in).", "Slack: Client Secret приложения (для входа через Slack).")
  kind == "google_token" -> tr("A Google account's token, made by signing in with Google.", "Токен аккаунта Google, создаётся входом через Google.")
  else -> ""
}

/**
 * API keys & secrets: every key of the web panel in its order, with its description, whether it is set, its last 4
 * and the last change. A key opens its own page to set, rotate or clear it.
 */
// feature: secrets.keys
class SusSecretKeysController(context: Context, tdlib: Tdlib) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecretKeys
  override fun getName(): CharSequence = tr("API keys & secrets", "API-ключи и секреты")

  override fun reload() = SusSecrets.loadOverview(this) { o ->
    if (SusDemo.isActive && o != null) android.util.Log.i("Suslik", "secrets keys: " + o.optJSONArray("secrets").objects().joinToString(" ") { s ->
      s.optString("key") + "=" + (if (s.optBoolean("set")) "set" else "unset") + (s.optString("last4").takeIf { it.isNotEmpty() && it != "null" }?.let { ":$it" } ?: "")
    })
    rebuild()
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val o = SusSecrets.overview ?: run { add(note(tr("Loading…", "Загрузка…"))); return@buildList }
    add(note(tr("Tap a key to set or rotate it. Values are write-only: this page never shows a stored secret, only whether it is set and its last 4 characters.",
      "Нажмите на ключ, чтобы задать или сменить его. Значения только записываются: здесь видно лишь, задан ли ключ, и последние 4 символа.")))
    applyRow(R.id.btn_suslikSecretsApply)?.let {
      add(ListItem(ListItem.TYPE_SHADOW_TOP)); add(it); add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    // Required: exactly the keys the server marks so (its AI provider's, a switched-on module's); the rest are optional.
    // The app never decides which: a server on a subscription has none, and then there are no sections at all.
    val all = o.optJSONArray("secrets").objects()
    val required = Secrets.requiredKeys(o).toSet()
    val groups = if (required.isEmpty()) listOf(null to all)
      else listOf(tr("Required by your setup", "Нужны вашей установке") to all.filter { it.optString("key") in required },
        tr("Optional", "Необязательные") to all.filter { it.optString("key") !in required })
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
    add(note(tr("Saving a key the assistant uses restarts it (about a minute); the running backfill is untouched. Slack keys and test keys restart nothing.",
      "Сохранение ключа, который использует ассистент, перезапускает его (около минуты); идущая загрузка истории не прерывается. Ключи Slack и тестовые ключи ничего не перезапускают.")))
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

  private val value = secretRow(R.id.edit_suslikSecretValue, tr("New value", "Новое значение"), Secrets.MAX_VALUE)
  private val check = valued(R.id.btn_suslikSecretCheck, R.drawable.baseline_info_24, tr("Format", "Формат"))

  override fun reload() = SusSecrets.loadOverview(this) { if (it != null) rebuild() }

  private fun secret(): JSONObject? = Secrets.secret(SusSecrets.overview, key)
  private fun kind(): String = secret()?.optString("kind")?.ifEmpty { null } ?: when {
    key.startsWith("SLACK_USER_TOKEN_") -> "slack_user_token"
    key.startsWith("SLACK_CLIENT_ID_") -> "slack_client_id"
    key.startsWith("SLACK_CLIENT_SECRET_") -> "slack_client_secret"
    key.startsWith("GOOGLE_REFRESH_TOKEN_") -> "google_token"
    else -> "secret"
  }
  private fun hint(): String = secret()?.optJSONObject("format")?.optString("hint").orEmpty()
  private fun pattern(): String = secret()?.optJSONObject("format")?.optString("pattern").orEmpty()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val s = secret()
    val desc = s?.optString("description")?.ifEmpty { null } ?: kindText(key, kind())
    if (desc.isNotEmpty() && desc != keyName(key)) add(note(desc))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(multi(0, R.drawable.baseline_vpn_key_24, tr("Now", "Сейчас"),
      if (s != null) stateLine(s) else tr("Not set (a new workspace)", "Не задан (новое пространство)"), red = s?.optBoolean("required") == true && !s.optBoolean("set")))
    applyRow(R.id.btn_suslikSecretsApply)?.takeIf { SusSecrets.followed?.change?.keys?.contains(key) == true }?.let {
      add(ListItem(ListItem.TYPE_SEPARATOR)); add(it)
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))

    if (kind() == "google_token") {
      add(note(tr("This token is made by signing in with Google: use Re-login on Google accounts. Clearing it unlinks the account.",
        "Этот токен создаётся входом через Google: используйте «Войти заново» в аккаунтах Google. Удаление отвязывает аккаунт.")))
    } else {
      add(header(if (s?.optBoolean("set") == true) tr("Rotate: enter a new value", "Сменить: введите новое значение") else tr("Set: enter the value", "Задать: введите значение")))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(value)
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(check.setStringValue(checkText()))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(note(when {
        kind() == "slack_user_token" -> tr("Saving sends it to your server: the host checks it with Slack and links the workspace. Nothing restarts.",
          "После сохранения сервер проверит токен в Slack и привяжет пространство. Ничего не перезапускается.")
        s?.optBoolean("restartsAssistant", true) != false && kind() == "secret" -> tr("Saving restarts the assistant (about a minute). The field is emptied as soon as you confirm.",
          "Сохранение перезапустит ассистента (около минуты). Поле очищается сразу после подтверждения.")
        else -> tr("Saving restarts nothing. The field is emptied as soon as you confirm.", "Сохранение ничего не перезапускает. Поле очищается сразу после подтверждения.")
      }))
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    if (kind() != "google_token") add(action(R.id.btn_suslikSecureSet, R.drawable.baseline_check_24, tr("Save", "Сохранить")))
    if (s?.optBoolean("set") == true) {
      if (kind() != "google_token") add(ListItem(ListItem.TYPE_SEPARATOR))
      add(action(R.id.btn_suslikSecureClear, R.drawable.baseline_delete_24, if (kind() == "google_token") tr("Unlink this Google account", "Отвязать этот аккаунт Google")
        else tr("Clear this secret", "Удалить этот секрет"), red = true))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  /** The live check under the field: the hint, or what is wrong (never the value). */
  private fun problem(): String? = draft.peek(fieldName(value)).takeIf { it.isNotEmpty() }?.let { Secrets.valueProblem(key, it, pattern()) }

  private fun checkText(): String {
    val typed = draft.peek(fieldName(value))
    val p = problem()
    return when {
      typed.isEmpty() -> hint().ifEmpty { tr("any text, up to 8192 characters", "любой текст, до 8192 символов") }
      p == null -> tr("Looks right", "Похоже на правильное") + hint().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
      else -> problemText(p)
    }
  }

  private fun problemText(p: String): String = when (p) {
    "empty", "too_long", "control" -> tr("That value cannot be saved (empty, too long or with control characters).", "Это значение нельзя сохранить (пустое, слишком длинное или с управляющими символами).")
    "slack_app_token" -> tr("This is an app-level token (xapp-…): not needed here. A User OAuth Token starts with xoxp-.", "Это токен уровня приложения (xapp-…): здесь не нужен. User OAuth Token начинается с xoxp-.")
    "slack_bot_token" -> tr("This is a bot token (xoxb-…): not used here. A User OAuth Token starts with xoxp-.", "Это токен бота (xoxb-…): здесь не используется. User OAuth Token начинается с xoxp-.")
    "slack_cut_token" -> tr("Not a whole Slack user token: copy the User OAuth Token again.", "Это не весь токен Slack: скопируйте User OAuth Token снова.")
    "slack_token_elsewhere" -> tr("This is a Slack token: it goes in the Slack workspace's user token (Settings ▸ Secrets ▸ Slack).", "Это токен Slack: его место в токене пространства Slack (Настройки ▸ Секреты ▸ Slack).")
    "google_client_id" -> tr("This is the Google Client ID: paste it in the ${keyName("GOOGLE_OAUTH_CLIENT_ID")}.", "Это Google Client ID: вставьте его в «${keyName("GOOGLE_OAUTH_CLIENT_ID")}».")
    "google_token" -> tr("This is a Google access or refresh token, not the client secret.", "Это токен доступа Google, а не секрет клиента.")
    else -> tr("Does not look right", "Не похоже на правильное") + hint().takeIf { it.isNotEmpty() }?.let { ": $it" }.orEmpty()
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
      view.setData(item.stringValue)
      return
    }
    super.bind(item, view, isUpdate)
  }

  /** suslik://settings/demo-secrets-fill-value: a test value in the field (adb typing drops characters). */
  fun fillDemo(v: String) = fillTyped(value, v)

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikSecureSet -> save()
      R.id.btn_suslikSecureClear -> confirm(tr("Remove the ${keyName(key)} from your server?", "Удалить «${keyName(key)}» с сервера?"), tr("Clear", "Удалить"), R.drawable.baseline_delete_24) {
        SusSecrets.send(this, "secret.clear", JSONObject().put("key", key), tr("Clear the ${keyName(key)}", "Удалить «${keyName(key)}»")) { reload() }
      }
    }
  }

  private fun save() {
    val p = problem()
    if (draft.peek(fieldName(value)).isEmpty()) return org.thunderdog.challegram.tool.UI.showToast(tr("Enter a value first.", "Сначала введите значение."), android.widget.Toast.LENGTH_SHORT)
    if (p != null) return org.thunderdog.challegram.tool.UI.showToast(problemText(p), android.widget.Toast.LENGTH_LONG)
    // Taken and blanked now: the value lives only in the signed change from here on.
    val typed = takeTyped(value)[value].orEmpty()
    SusSecrets.send(this, "secret.set", JSONObject().put("key", key).put("value", typed), tr("Set the ${keyName(key)}", "Задать «${keyName(key)}»")) { reload() }
    check.setStringValue(checkText()); check.setTextColorId(ColorId.NONE); getRecyclerView().post { if (ready) refresh(check.id) }
  }
}

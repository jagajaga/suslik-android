/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * Google accounts, as the web panel's card: each account with its state, Re-login (a fresh refresh token) and Unlink;
 * Connect asks for a nickname and opens Google's consent in the browser (the panel starts it behind the same sign-in);
 * the host exchanges the code, and the page reloads when he comes back.
 */
// feature: secrets.google
class SusGoogleController(context: Context, tdlib: Tdlib) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecretGoogle
  override fun getName(): CharSequence = tr("Google accounts", "Аккаунты Google")

  override fun reload() = SusSecrets.loadOverview(this) { o ->
    if (SusDemo.isActive && o != null) android.util.Log.i("Suslik", "secrets google: " + o.optJSONObject("google")?.optJSONArray("accounts").objects()
      .joinToString(" ") { it.optString("label") + "=" + if (it.optBoolean("linked")) "linked" else "missing" })
    rebuild()
  }

  private fun google(): JSONObject = SusSecrets.overview?.optJSONObject("google") ?: JSONObject()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    if (SusSecrets.overview == null) { add(note(tr("Loading…", "Загрузка…"))); return@buildList }
    val g = google()
    val scopes = g.optJSONArray("scopes")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
    add(note(tr("The assistant reads and writes ", "Ассистент читает и пишет ") + scopes.filter { it in listOf("calendar", "gmail", "tasks", "contacts") }.joinToString(" · ") +
      scopes.filter { it !in listOf("calendar", "gmail", "tasks", "contacts") }.takeIf { it.isNotEmpty() }?.let { tr(", and uses ", ", а также ") + it.joinToString(" · ") }.orEmpty() +
      tr(" of each linked account.", " каждого привязанного аккаунта.")))
    g.optJSONObject("lastResult")?.let { r ->
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(multi(0, if (r.optBoolean("ok")) R.drawable.baseline_check_circle_24 else R.drawable.baseline_error_24,
        tr("Last sign-in", "Последний вход") + " · " + moment(context(), r.optLong("at")), r.optString("message"), red = !r.optBoolean("ok")))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    add(header(tr("Accounts", "Аккаунты")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    val accounts = g.optJSONArray("accounts").objects()
    if (accounts.isEmpty()) add(ListItem(ListItem.TYPE_SETTING, 0, R.drawable.baseline_account_circle_24, tr("No Google accounts linked yet.", "Аккаунты Google ещё не привязаны."), false))
    accounts.forEachIndexed { i, a ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      val state = if (a.optBoolean("linked")) tr("linked", "привязан") else tr("token missing: sign in again", "нет токена: войдите заново")
      add(valued(if (i == 0) R.id.btn_suslikSecureFirst else R.id.btn_suslikSecureGoogle, R.drawable.baseline_account_circle_24,
        a.optString("email").ifEmpty { a.optString("label") },
        listOf(state, tr("label ", "метка ") + a.optString("label"), a.optLong("linkedAt").takeIf { it > 0 }?.let { tr("linked ", "привязан ") + day(it) }.orEmpty())
          .filter { it.isNotEmpty() }.joinToString(" · ")).setData(a).apply { if (!a.optBoolean("linked")) setTextColorId(org.thunderdog.challegram.theme.ColorId.textNegative) })
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("Re-login asks Google for a fresh token with the same label: it fixes an expired one (tokens of an app in Testing mode expire every 7 days).",
      "«Войти заново» получает у Google новый токен с той же меткой: это чинит истёкший (у приложения в режиме Testing токены истекают каждые 7 дней).")))

    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    if (g.optBoolean("configured")) {
      add(action(R.id.btn_suslikSecretConnect, R.drawable.baseline_add_24, tr("Connect a Google account", "Привязать аккаунт Google")))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(note(tr("You give it a short nickname (not the email): you pick the account on Google's screen, and the email is found by itself.",
        "Вы даёте короткое имя (не почту): аккаунт выбираете на экране Google, почта определится сама.")))
    } else {
      val needs = g.optJSONArray("needs")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        .ifEmpty { listOf("GOOGLE_OAUTH_CLIENT_ID", "GOOGLE_OAUTH_CLIENT_SECRET") }
      needs.forEachIndexed { i, k ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(valued(R.id.btn_suslikSecretKeyRow, R.drawable.baseline_vpn_key_24, k, Secrets.secret(SusSecrets.overview, k)?.let { stateLine(it) } ?: tr("Not set", "Не задан")).setData(k))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(note(tr("To enable linking, set GOOGLE_OAUTH_CLIENT_ID and GOOGLE_OAUTH_CLIENT_SECRET first.",
        "Чтобы привязывать аккаунты, сначала задайте GOOGLE_OAUTH_CLIENT_ID и GOOGLE_OAUTH_CLIENT_SECRET.")))
    }
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    when (v.id) {
      R.id.btn_suslikSecretConnect -> connect()
      R.id.btn_suslikSecretKeyRow -> (item?.data as? String)?.let { navigateTo(SusSecretKeyController(context(), tdlib, it)) }
      R.id.btn_suslikSecureFirst, R.id.btn_suslikSecureGoogle -> {
        val a = item?.data as? JSONObject ?: return
        val email = a.optString("email").ifEmpty { a.optString("label") }
        val relogin = a.optString("reloginUrl").takeIf { Secrets.openable(it) }
        val titles = mutableListOf<String>()
        if (relogin != null) titles.add(tr("Re-login with Google", "Войти в Google заново"))
        titles.add(tr("Unlink", "Отвязать"))
        choose(titles) { i ->
          if (relogin != null && i == 0) openBrowser(relogin)
          else confirm(tr("Revoke this token at Google and remove $email? The assistant loses its calendar, mail and contacts.",
            "Отозвать токен в Google и убрать $email? Ассистент потеряет его календарь, почту и контакты."), tr("Unlink", "Отвязать"), R.drawable.baseline_link_off_24) {
            SusSecrets.send(this, "google.unlink", JSONObject().put("label", a.optString("label")), tr("Unlink $email", "Отвязать $email")) { reload() }
          }
        }
      }
    }
  }

  private fun connect() {
    val g = google()
    val group = openInputAlert(tr("Connect a Google account", "Привязать аккаунт Google"),
      tr("Nickname: personal, work", "Имя: personal, work"), R.string.Done, R.string.Cancel, "", { _, result ->
        val label = Secrets.label(result)
        if (!Secrets.labelOk(label, g.optString("labelPattern"))) {
          UI.showToast(tr("Bad nickname: ", "Неверное имя: ") + g.optString("labelHint").ifEmpty { "a-z, 0-9, _ (max 16)" }, Toast.LENGTH_LONG)
          return@openInputAlert false
        }
        openBrowser(Secrets.connectUrl(g.optString("connectUrl"), label))
        true
      }, true)
    group?.editText?.let { SusSecretsPage.secretField(it, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) }
  }
}

/**
 * Slack workspaces, as the web panel's card: the steps, each workspace's state and last result, link by pasting the
 * User OAuth Token (or Slack sign-in when its Client ID and Secret are saved), unlink; Add workspace for a new label.
 */
// feature: secrets.slack
class SusSlackController(context: Context, tdlib: Tdlib) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecretSlack
  override fun getName(): CharSequence = tr("Slack workspaces", "Пространства Slack")

  override fun reload() = SusSecrets.loadOverview(this) { o ->
    if (SusDemo.isActive && o != null) android.util.Log.i("Suslik", "secrets slack: " + o.optJSONObject("slack")?.optJSONArray("workspaces").objects()
      .joinToString(" ") { it.optString("label") + "=" + if (it.optBoolean("linked")) "linked" else "unlinked" })
    rebuild()
  }

  private fun slack(): JSONObject = SusSecrets.overview?.optJSONObject("slack") ?: JSONObject()

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    if (SusSecrets.overview == null) { add(note(tr("Loading…", "Загрузка…"))); return@buildList }
    val s = slack()
    add(note(tr("The assistant reads and writes Slack through Slack's own MCP server (read · write). Anything others would see asks you first in the chat.",
      "Ассистент читает и пишет в Slack через MCP-сервер самого Slack (чтение · запись). Всё, что увидят другие, он сначала показывает вам в чате.")))
    val workspaces = s.optJSONArray("workspaces").objects()
    val listed = workspaces.map { it.optString("label") }.toSet()
    SusSecrets.newWorkspaces.removeAll(listed)
    workspaces.forEach { w -> workspace(w.optString("label"), w) }
    SusSecrets.newWorkspaces.forEach { workspace(it, null) }

    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(action(R.id.btn_suslikSecretWorkspaceAdd, R.drawable.baseline_add_24, tr("Add a workspace", "Добавить пространство")))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))

    add(header(tr("How to link one", "Как привязать")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    val steps = s.optJSONArray("steps")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
    add(multi(0, R.drawable.baseline_info_24, tr("Steps", "Шаги"), steps.mapIndexed { i, t -> "${i + 1}. $t" }.joinToString("\n")))
    if (Secrets.openable(s.optString("createAppUrl"))) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(action(R.id.btn_suslikSecretCreateApp, R.drawable.baseline_open_in_browser_24, tr("Create the Slack app", "Создать приложение Slack")))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    s.optString("notNeeded").takeIf { it.isNotEmpty() }?.let { add(note(it)) }
  }

  private fun MutableList<ListItem>.workspace(label: String, w: JSONObject?) {
    val keys = w?.optJSONObject("keys")
    val names = Secrets.slackKeys(label)
    val userKey = keys?.optString("userToken")?.ifEmpty { null } ?: names[0]
    val idKey = keys?.optString("clientId")?.ifEmpty { null } ?: names[1]
    val secretKey = keys?.optString("clientSecret")?.ifEmpty { null } ?: names[2]
    add(header("«$label»"))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    val linked = w?.optBoolean("linked") == true
    val state = if (linked) listOf("${w!!.optString("team")}/${w.optString("user")}", w.optLong("linkedAt").takeIf { it > 0 }?.let { tr("linked ", "привязано ") + day(it) }.orEmpty(),
        tr("${w.optInt("scopes")} scopes", "разрешений: ${w.optInt("scopes")}"), tr("write: ", "запись: ") + if (w.optBoolean("canWrite")) tr("yes", "да") else tr("no", "нет"))
        .filter { it.isNotEmpty() && it != "/" }.joinToString(" · ")
      else tr("Not linked yet: paste the User OAuth Token in $userKey.", "Ещё не привязано: вставьте User OAuth Token в $userKey.")
    add(multi(0, if (linked) R.drawable.baseline_check_circle_24 else R.drawable.baseline_link_off_24, if (linked) tr("Linked", "Привязано") else tr("Not linked", "Не привязано"), state))
    w?.optJSONObject("lastResult")?.let { r ->
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(multi(0, if (r.optBoolean("ok")) R.drawable.baseline_history_24 else R.drawable.baseline_error_24,
        tr("Last try", "Последняя попытка") + " · " + moment(context(), r.optLong("at")), r.optString("message"), red = !r.optBoolean("ok")))
    }
    for ((k, title) in listOf(userKey to tr("User OAuth Token", "User OAuth Token"), idKey to tr("Client ID (for Slack sign-in)", "Client ID (вход через Slack)"),
      secretKey to tr("Client Secret (for Slack sign-in)", "Client Secret (вход через Slack)"))) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(valued(R.id.btn_suslikSecretSlackKey, R.drawable.baseline_vpn_key_24, title,
        Secrets.secret(SusSecrets.overview, k)?.let { stateLine(it) } ?: tr("Not set", "Не задан")).setData(k))
    }
    w?.optString("connectUrl")?.takeIf { Secrets.openable(it) }?.let { url ->
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(action(R.id.btn_suslikSecretSlackConnect, R.drawable.baseline_open_in_browser_24,
        if (linked) tr("Re-link through Slack sign-in", "Привязать заново через вход в Slack") else tr("Connect through Slack sign-in", "Привязать через вход в Slack")).setData(url))
    }
    if (linked) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(action(R.id.btn_suslikSecretSlackUnlink, R.drawable.baseline_link_off_24, tr("Unlink", "Отвязать"), red = true).setData(label))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    when (v.id) {
      R.id.btn_suslikSecretSlackKey -> (item?.data as? String)?.let { navigateTo(SusSecretKeyController(context(), tdlib, it)) }
      R.id.btn_suslikSecretSlackConnect -> openBrowser(item?.data as? String)
      R.id.btn_suslikSecretCreateApp -> openBrowser(slack().optString("createAppUrl"))
      R.id.btn_suslikSecretSlackUnlink -> {
        val label = item?.data as? String ?: return
        confirm(tr("Unlink Slack «$label»? The token is dropped; the assistant loses this workspace.", "Отвязать Slack «$label»? Токен удаляется; ассистент теряет это пространство."),
          tr("Unlink", "Отвязать"), R.drawable.baseline_link_off_24) {
          SusSecrets.send(this, "slack.unlink", JSONObject().put("label", label), tr("Unlink Slack «$label»", "Отвязать Slack «$label»")) { reload() }
        }
      }
      R.id.btn_suslikSecretWorkspaceAdd -> {
        val s = slack()
        val group = openInputAlert(tr("Add a Slack workspace", "Добавить пространство Slack"), tr("Name: work, lakeside", "Имя: work, lakeside"),
          R.string.Done, R.string.Cancel, "", { _, result ->
            val label = Secrets.label(result)
            if (!Secrets.labelOk(label, s.optString("labelPattern"))) {
              UI.showToast(tr("Bad name: ", "Неверное имя: ") + s.optString("labelHint").ifEmpty { "a-z, 0-9, _ (max 16)" }, Toast.LENGTH_LONG)
              return@openInputAlert false
            }
            SusSecrets.newWorkspaces.add(label)
            rebuild()
            true
          }, true)
        group?.editText?.let { SusSecretsPage.secretField(it, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) }
      }
    }
  }
}

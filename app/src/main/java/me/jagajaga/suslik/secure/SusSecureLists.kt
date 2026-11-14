/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.View
import me.jagajaga.suslik.core.SecureOps
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusMonoViewer
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.ui.ListItem
import java.text.DateFormat
import java.util.Date

/** "Nov 13" this year, "Nov 13, 2025" before. */
private fun day(unixSeconds: Long): String {
  if (unixSeconds <= 0) return ""
  val at = java.util.Calendar.getInstance().apply { timeInMillis = unixSeconds * 1000L }
  val thisYear = at.get(java.util.Calendar.YEAR) == java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
  return if (thisYear) android.text.format.DateFormat.format(me.jagajaga.suslik.settings.datePattern("MMMd"), at).toString()
    else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(unixSeconds * 1000L))
}

/** A page under Secrets & payments that shows part of the host's view and reloads it on open. */
abstract class SusSecurePage(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  protected var v: JSONObject = SusSecure.view
  override fun onReady() = reload()
  protected fun reload() = SusSecure.load(this) { j -> v = j; rebuild() }
  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) = view.setData(item.stringValue)
}

/** API keys: set or rotate (write-only: a value goes to the server and is never shown), or remove. */
class SusSecretsController(context: Context, tdlib: Tdlib) : SusSecurePage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecureSecrets
  override fun getName(): CharSequence = tr("API keys", "API-ключи")

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    add(note(tr("Values are write-only: they go to your server and are never shown here. Saving one restarts the assistant.",
      "Значения только записываются: уходят на сервер и здесь не показываются. После сохранения ассистент перезапустится.")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    v.optJSONArray("secrets").objects().forEachIndexed { i, s ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      val state = if (s.optBoolean("set")) tr("Set", "Задан") else if (s.optBoolean("required")) tr("Not set · required", "Не задан · нужен") else tr("Not set", "Не задан")
      add(valued(if (i == 0) R.id.btn_suslikSecureFirst else R.id.btn_suslikSecureEntry, R.drawable.baseline_vpn_key_24, s.optString("key"), state).setData(s))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  override fun onClick(view: View) {
    val s = (view.tag as? ListItem)?.data as? JSONObject ?: return
    val key = s.optString("key")
    val titles = mutableListOf(if (s.optBoolean("set")) tr("Set a new value", "Задать новое значение") else tr("Set the value", "Задать значение"))
    if (s.optBoolean("set")) titles.add(tr("Remove", "Удалить"))
    choose(titles) { i ->
      if (i == 0) {
        val group = openInputAlert(key, s.optString("description").ifEmpty { tr("New value", "Новое значение") }, R.string.Done, R.string.Cancel, "", { _, result ->
          val value = result.trim()
          if (value.isEmpty()) return@openInputAlert false
          SusSecure.send(this, "secret.set", JSONObject().put("key", key).put("value", value), tr("Set $key", "Задать $key")) { _, _ -> reload() }
          true
        }, true)
        group?.editText?.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
      } else {
        confirm(tr("Remove $key from your server?", "Удалить $key с сервера?"), tr("Remove", "Удалить"), R.drawable.baseline_delete_24) {
          SusSecure.send(this, "secret.clear", JSONObject().put("key", key), tr("Remove $key", "Удалить $key")) { _, _ -> reload() }
        }
      }
    }
  }
}

/** What "always allow" lets the assistant do without asking, in words. */
private fun grantText(kind: String): String {
  val what = kind.substringAfter(':')
  return when (kind.substringBefore(':')) {
    "job.run" -> tr("Run the job $what", "Запускать задачу $what")
    "restart" -> tr("Restart $what", "Перезапускать $what")
    "login" -> tr("Log in to $what", "Входить на $what")
    "module.set" -> tr("Switch the module $what", "Переключать модуль $what")
    "skill.set" -> tr("Switch the skill $what", "Переключать навык $what")
    else -> kind
  }
}

/** Logins: linked Google accounts (unlink, sign in again) and what the assistant may do without asking. */
class SusLoginsController(context: Context, tdlib: Tdlib) : SusSecurePage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecureLogins
  override fun getName(): CharSequence = tr("Logins", "Входы")

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    add(header(tr("Google accounts", "Аккаунты Google")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    val google = v.optJSONArray("google").objects()
    if (google.isEmpty()) add(ListItem(ListItem.TYPE_SETTING, 0, R.drawable.baseline_account_circle_24, tr("None linked", "Не привязаны"), false))
    google.forEachIndexed { i, g ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(valued(R.id.btn_suslikSecureGoogle, R.drawable.baseline_account_circle_24, g.optString("email").ifEmpty { g.optString("label") },
        if (g.optBoolean("linked")) tr("Linked", "Привязан") + " · " + day(g.optLong("linked_at")) else tr("Needs a new sign-in", "Нужен новый вход")).setData(g))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(header(tr("Allowed without asking", "Разрешено без вопроса")))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    val grants = v.optJSONArray("grants").objects()
    if (grants.isEmpty()) add(ListItem(ListItem.TYPE_SETTING, 0, R.drawable.baseline_policy_24, tr("Nothing", "Ничего"), false))
    grants.forEachIndexed { i, g ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(valued(R.id.btn_suslikSecureGrant, R.drawable.baseline_policy_24, grantText(g.optString("kind")),
        tr("Used ${g.optInt("uses")} times", "Использовано: ${g.optInt("uses")}")).setData(g))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("Removing a permission means the assistant asks you again next time.", "Без разрешения ассистент снова будет спрашивать.")))
  }

  override fun onClick(view: View) {
    val g = (view.tag as? ListItem)?.data as? JSONObject ?: return
    when (view.id) {
      R.id.btn_suslikSecureGoogle -> {
        val email = g.optString("email").ifEmpty { g.optString("label") }
        val panel = v.optString("panel")
        val titles = mutableListOf(tr("Unlink", "Отвязать"))
        if (panel.isNotEmpty()) titles.add(0, tr("Sign in with Google again", "Войти в Google заново"))
        choose(titles) { i ->
          if (panel.isNotEmpty() && i == 0) {
            // Google's consent screen needs a browser; the panel starts it (behind the same sign-in) for this account.
            openSystem(Intent(Intent.ACTION_VIEW, Uri.parse(panel.trimEnd('/') + "/?oauth=start&label=" + Uri.encode(g.optString("label")))))
          } else {
            confirm(tr("Unlink $email? The assistant loses its calendar, mail and contacts access for it.",
              "Отвязать $email? Ассистент потеряет доступ к его календарю, почте и контактам."), tr("Unlink", "Отвязать"), R.drawable.baseline_delete_24) {
              SusSecure.send(this, "google.unlink", JSONObject().put("label", g.optString("label")), tr("Unlink $email", "Отвязать $email")) { _, _ -> reload() }
            }
          }
        }
      }
      R.id.btn_suslikSecureGrant -> confirm(tr("Ask me again before this: “${grantText(g.optString("kind"))}”?", "Снова спрашивать перед этим: «${grantText(g.optString("kind"))}»?"),
        tr("Remove", "Убрать"), R.drawable.baseline_delete_24) {
        SusSecure.send(this, "grant.revoke", JSONObject().put("grant", g.optString("id")), tr("Remove a permission", "Убрать разрешение")) { _, _ -> reload() }
      }
    }
  }
}

/** The assistant's requests waiting for the owner (self-administration): each opens with its diff. */
class SusApprovalsController(context: Context, tdlib: Tdlib) : SusSecurePage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecureApprovals
  override fun getName(): CharSequence = tr("Approvals", "Одобрения")

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) reload()
    focusedOnce = true
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val pending = v.optJSONObject("selfadmin")?.optJSONArray("pending").objects()
    if (me.jagajaga.suslik.settings.SusDemo.isActive) android.util.Log.i("Suslik", "secure approvals: ${pending.size}")
    if (pending.isEmpty()) {
      add(note(tr("Nothing is waiting for you.", "Ничего не ждёт вашего решения.")))
      return@buildList
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    pending.forEachIndexed { i, p ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      val risk = if (p.optString("tier") == "high") tr("High risk", "Высокий риск") else tr("Low risk", "Низкий риск")
      add(valued(if (i == 0) R.id.btn_suslikSecureFirst else R.id.btn_suslikSecureEntry,
        if (p.optString("verb") == "code.apply") R.drawable.baseline_code_24 else R.drawable.baseline_gavel_24,
        p.optString("sentence").ifEmpty { p.optString("verb") }, risk + " · " + leftText(p.optLong("expires"))).setData(p))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  override fun onClick(view: View) {
    val p = (view.tag as? ListItem)?.data as? JSONObject ?: return
    navigateTo(SusApprovalController(context(), tdlib, p))
  }
}

/** One waiting request: what, why, the change itself; Approve (fingerprint) or Deny. */
class SusApprovalController(context: Context, tdlib: Tdlib, private val p: JSONObject) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecureApproval
  override fun getName(): CharSequence = if (p.optString("tier") == "high") tr("High-risk request", "Запрос высокого риска") else tr("Request", "Запрос")

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    add(note(p.optString("sentence").ifEmpty { p.optString("verb") })) // whole, on as many lines as it takes
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(valued(0, R.drawable.baseline_assignment_24, tr("Risk", "Риск"),
      if (p.optString("tier") == "high") tr("High: read it twice", "Высокий: прочитайте дважды") else tr("Low", "Низкий")))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(0, R.drawable.baseline_history_24, tr("Expires", "Истекает"), leftText(p.optLong("expires"))))
    p.optJSONObject("purchase")?.let { pu ->
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(valued(0, R.drawable.baseline_account_balance_wallet_24, pu.optString("site"), pu.optString("amount_seen")))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    p.optString("reason").takeIf { it.isNotEmpty() }?.let { add(note(tr("The assistant says: ", "Ассистент пишет: ") + it)) }
    val summary = p.optJSONObject("summary")
    if (summary != null || p.optString("diff").isNotEmpty()) {
      add(header(tr("The change", "Изменение") + (summary?.optString("diffstat")?.let { " ($it)" } ?: "")))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      summary?.optJSONObject("files")?.let { files ->
        files.keys().forEach { f ->
          add(valued(0, R.drawable.baseline_code_24, f.substringAfterLast('/'),
            files.optString(f) + (if ('/' in f) " · " + f.substringBeforeLast('/') else "")))
          add(ListItem(ListItem.TYPE_SEPARATOR))
        }
      }
      add(action(R.id.btn_suslikSecureDiff, R.drawable.baseline_code_24, tr("Show the diff", "Показать diff")))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(action(R.id.btn_suslikSecureApprove, R.drawable.baseline_check_24, tr("Approve", "Одобрить")))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(action(R.id.btn_suslikSecureDeny, R.drawable.baseline_block_24, tr("Deny", "Отклонить"), red = true))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(tr("Approving asks for your fingerprint; denying does not.", "Одобрение просит отпечаток, отказ — нет.")))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) = view.setData(item.stringValue)

  override fun onClick(view: View) {
    val args = JSONObject().put("id", p.optString("id")).put("digest", p.optString("digest"))
    when (view.id) {
      R.id.btn_suslikSecureDiff -> {
        if (me.jagajaga.suslik.settings.SusDemo.isActive) android.util.Log.i("Suslik", "secure diff: ${p.optString("diff").lines().size} lines")
        navigateTo(SusMonoViewer(context(), tdlib, "code", p.optString("diff")))
      }
      R.id.btn_suslikSecureApprove -> SusSecure.send(this, "approval.approve", args, p.optString("sentence")) { ok, _ -> if (ok) navigateBack() }
      R.id.btn_suslikSecureDeny -> SusSecure.send(this, "approval.deny", args, "") { ok, _ -> if (ok) navigateBack() }
    }
  }
}

private fun why(code: String): String = when (code) {
  "total_over" -> tr("the total was higher than approved", "сумма выше одобренной")
  "currency_differs" -> tr("another currency on the page", "другая валюта на странице")
  "no_total" -> tr("the total could not be read", "не удалось прочитать сумму")
  "fill_mismatch" -> tr("a card field did not take the value", "поле карты не приняло значение")
  "no_card_fields" -> tr("no card fields on the page", "на странице нет полей карты")
  "no_pay_button" -> tr("no pay button found", "не найдена кнопка оплаты")
  "over_limit" -> tr("over the limit", "выше лимита")
  else -> code.replace('_', ' ')
}

/** The payment attempts the host logged, newest first. */
class SusPayLogController(context: Context, tdlib: Tdlib) : SusSecurePage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecurePayLog
  override fun getName(): CharSequence = tr("Payment attempts", "Попытки оплаты")

  override fun onClick(view: View) {} // the log is read-only

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val log = v.optJSONObject("payments")?.optJSONArray("log").objects()
    if (log.isEmpty()) {
      add(note(tr("No payments yet.", "Платежей пока не было.")))
      return@buildList
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    log.forEachIndexed { i, e ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      val result = e.optString("result").ifEmpty { e.optString("event") }
      val (icon, label) = when (result) {
        "paid" -> R.drawable.baseline_check_24 to tr("Paid", "Оплачено")
        "submitted", "3ds" -> R.drawable.baseline_history_24 to tr("Sent", "Отправлено")
        "settings" -> R.drawable.baseline_tune_24 to tr("Settings changed", "Изменены настройки")
        else -> R.drawable.baseline_block_24 to (tr("Not paid", "Не оплачено") + e.optString("why").takeIf { it.isNotEmpty() }?.let { ": " + why(it) }.orEmpty())
      }
      val title = if (result == "settings") tr("Payment settings", "Настройки платежей") else SecureOps.attempt(e).ifEmpty { label }
      add(valued(0, icon, title, label + " · " + day(e.optLong("at"))).apply {
        if (result != "paid" && result != "settings") setTextColorId(ColorId.textNegative)
      })
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }
}

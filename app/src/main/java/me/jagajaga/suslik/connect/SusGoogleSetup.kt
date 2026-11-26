/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import android.net.Uri
import android.text.InputType
import android.view.View
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.GoogleSetup
import me.jagajaga.suslik.core.SecretsClient
import me.jagajaga.suslik.secure.SusSecrets
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.header
import me.jagajaga.suslik.secure.multi
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.secure.payload
import me.jagajaga.suslik.secure.valued
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.widget.MaterialEditTextGroup
import java.text.NumberFormat

/**
 * The guided Google setup's one entry point (suslik docs/API.md "Google setup"): Settings ▸ Connections ▸ Google, the
 * Data health rows of Gmail, Calendar and Contacts, first-run setup and suslik://settings/google-setup all open it with
 * [open], and get [GoogleSetup.Result.DONE] (an account linked and checked) or [GoogleSetup.Result.SKIPPED] when it
 * closes. The last answer is kept on the phone (no secret in it: labels, emails, links, counts), so the wizard shows at
 * once and says plainly when the server cannot be reached.
 */
// feature: connect.google_setup
object SusGoogleSetup {
  private const val PREFS = "suslik_google_setup"

  fun open(host: ViewController<*>, done: ((GoogleSetup.Result) -> Unit)? = null) {
    host.navigateTo(SusGoogleSetupController(host.context(), host.tdlib()).also { it.onResult = done })
  }

  private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  /** The last answer (null before the first). */
  fun cached(c: Context): JSONObject? = prefs(c).getString(if (SusDemo.isActive) "demo" else "setup", null)?.let { runCatching { JSONObject(it) }.getOrNull() }

  fun remember(c: Context, j: JSONObject) {
    // the running sign-in is not kept: its link is good for minutes only
    val keep = JSONObject(j.toString()).apply { remove("login") }
    prefs(c).edit().putString(if (SusDemo.isActive) "demo" else "setup", keep.toString()).apply()
  }

  /** The way he picked before a client was saved (the server keeps it with the client after that). */
  fun chosen(c: Context): String = prefs(c).getString("way", "").orEmpty()
  fun choose(c: Context, way: String) = prefs(c).edit().putString("way", way).apply()

  /** Forget everything (sign-out, the demo's reset). */
  fun reset(c: Context) = prefs(c).edit().clear().apply()
}

/** The step pages. One page shows the current step; Back and Next move between them. */
class SusGoogleSetupController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikGoogleSetup
  override fun getName(): CharSequence = tr("Connect Google", "Подключение Google")
  override fun screenName(): String = "google-setup-" + (step ?: "loading")

  /** Told once when the page closes. */
  var onResult: ((GoogleSetup.Result) -> Unit)? = null

  private var state: GoogleSetup.State? = GoogleSetup.state(SusGoogleSetup.cached(context))
  /** The server could not be reached: what is shown is its last answer. */
  private var offline: String? = null
  private var way = SusGoogleSetup.chosen(context)
  private var step: String? = null
  private var saving = false
  /** A client is saved and he asked to give another one: its fields are shown. */
  private var replacing = false
  private var checking = false
  private var redirecting = false
  /** "Link account" pressed at (ms): its answer is waited for 10 minutes, then he is told to start again. */
  private var linkingSince = 0L
  private var linkExpired = false
  private val parts = linkedSetOf("gmail", "calendar", "contacts")
  private var actions = false
  private var triage = false
  private var pickJson: ActivityResultLauncher<Array<String>>? = null

  private val label = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikGoogleLabel, 0, tr("Nickname: personal, work", "Имя: personal, work"))
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(16)))
  /** The client ID is not a secret (it is in every Google sign-in link): kept while he goes back to copy the secret. */
  private val clientId = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikGoogleClientId, 0, tr("Client ID", "Идентификатор клиента (Client ID)"))
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(200)))
  private val clientSecret = secretRow(R.id.edit_suslikGoogleClientSecret, tr("Client secret", "Секрет клиента (Client secret)"), 200)
  /** The kind of client a picked JSON file said ("web" / "desktop"). */
  private var pickedType = ""

  // ---------------------------------------------------------------- loading

  override fun reload() = SusConnect.call("GET", GoogleSetup.PATH, null) { r -> answered(r) }

  private fun answered(r: SecretsClient.Result) {
    if (isDestroyed) return
    val j = if (r.ok()) r.json() else null
    if (j != null) {
      SusGoogleSetup.remember(context(), j)
      state = GoogleSetup.state(j)
      offline = null
    } else if (r.problem == null || r.problem.status == 0 || r.problem.status >= 500 || state == null) {
      // the server cannot be reached (or never answered this page): its last answer stays, said plainly
      offline = r.problem?.message ?: tr("No connection to your server.", "Нет связи с сервером.")
    }
    adopt()
    if (SusDemo.isActive) android.util.Log.i("Suslik", "google setup: step=$step way=${state?.way(way)} client=${state?.clientSet} accounts=${state?.accounts?.size} " +
      "login=${state?.login?.state ?: "none"} check=${state?.check?.ok} offline=${offline != null}")
    show()
  }

  /** What the (new or cached) answer means for the page: where it opens, the nickname offered, a finished link. */
  private fun adopt() {
    val s = state
    if (s != null) {
      if (step == null || step == GoogleSetup.CHOOSE && s.way(way).isNotEmpty()) step = s.start(s.way(way))
      if (label.stringValue.isEmpty()) label.setStringValue(GoogleSetup.freeLabel(s.accounts))
      val l = s.login
      if (linkingSince > 0 && l != null && l.isFinal) {
        linkingSince = 0
        if (l.state == "done") {
          UI.showToast(l.message.ifEmpty { tr("Linked.", "Привязано.") }, Toast.LENGTH_SHORT)
          if (step == "link") step = "check"
        }
      }
      if (linkingSince > 0 && System.currentTimeMillis() - linkingSince > LINK_WAIT_MS) {
        linkingSince = 0
        linkExpired = true
      }
      if (step == "check" && !checking && offline == null && needsCheck(s)) check()
    }
  }

  private fun needsCheck(s: GoogleSetup.State): Boolean {
    if (s.accounts.isEmpty()) return false
    val c = s.check ?: return true
    return c.at < (s.accounts.maxOfOrNull { it.linkedAt } ?: 0)
  }

  private fun show() {
    val s = state
    render(listOf(offline, step, way, saving, replacing, checking, redirecting, linkingSince > 0, linkExpired, parts, actions, triage,
      s?.clientSet, s?.redirects?.joinToString { it.state }, s?.accounts?.joinToString { it.label + it.email + it.parts },
      s?.login?.state, s?.check?.at, s?.done).joinToString("|"))
    schedule(linkingSince > 0 || s?.login?.isRunning == true)
  }

  // ---------------------------------------------------------------- the steps

  private fun steps(): List<String> = state?.let { it.steps(it.way(way)) } ?: emptyList()

  private fun title(id: String): String = when (id) {
    GoogleSetup.CHOOSE -> tr("How many Google accounts will you link?", "Сколько аккаунтов Google вы привяжете?")
    "personal" -> tr("Create your Google app", "Создайте своё приложение Google")
    "project" -> tr("Create a project", "Создайте проект")
    "consent" -> tr("Set up Google's sign-in screen", "Настройте экран входа Google")
    "publish" -> tr("Publish the app", "Опубликуйте приложение")
    "client" -> tr("Create the client", "Создайте клиент")
    "apis" -> tr("Turn on Gmail, Calendar and Contacts", "Включите Gmail, Календарь и Контакты")
    "link" -> tr("Link your account", "Привяжите аккаунт")
    "check" -> tr("Check it works", "Проверьте, что всё работает")
    else -> id
  }

  /** A step in a few words (the Next button). */
  private fun short(id: String): String = when (id) {
    "personal" -> tr("your Google app", "приложение Google")
    "project" -> tr("project", "проект")
    "consent" -> tr("sign-in screen", "экран входа")
    "publish" -> tr("publish", "публикация")
    "client" -> tr("the client", "клиент")
    "apis" -> tr("turn on the APIs", "включить API")
    "link" -> tr("link your account", "привязать аккаунт")
    "check" -> tr("check it works", "проверка")
    else -> id
  }

  private fun icon(id: String): Int = when (id) {
    GoogleSetup.CHOOSE -> R.drawable.baseline_group_24
    "personal", "client" -> R.drawable.baseline_vpn_key_24
    "project" -> R.drawable.baseline_insert_drive_file_24
    "consent" -> R.drawable.baseline_security_24
    "publish" -> R.drawable.baseline_open_in_browser_24
    "apis" -> R.drawable.baseline_playlist_add_check_24
    "link" -> R.drawable.baseline_link_24
    else -> R.drawable.baseline_check_circle_24
  }

  private fun webClient() = state?.clientType != "desktop"

  /** What to do on Google's page, in his words. */
  private fun text(id: String): String = when (id) {
    GoogleSetup.CHOOSE -> tr("Suslik reads your mail, calendar and contacts through your own Google app. Pick how to make it: it cannot be switched later without making a new one.",
      "Суслик читает почту, календарь и контакты через ваше собственное приложение Google. Выберите, как его сделать: потом переключить нельзя, только сделать новое.")
    "personal" -> if (webClient()) tr("Sign in with the account you will link. On Google's page choose Web application, add the redirect URI below under Authorized redirect URIs, and press Create. Then copy the client ID and secret, or Download JSON: Google shows the secret only once.",
      "Войдите аккаунтом, который будете привязывать. На странице Google выберите «Веб-приложение», добавьте адрес перенаправления ниже в «Разрешённые URI перенаправления» и нажмите «Создать». Затем скопируйте идентификатор и секрет или скачайте JSON: секрет Google показывает только один раз.")
      else tr("Sign in with the account you will link. On Google's page choose Desktop app and press Create. Then copy the client ID and secret, or Download JSON: Google shows the secret only once.",
      "Войдите аккаунтом, который будете привязывать. На странице Google выберите «Приложение для компьютера» и нажмите «Создать». Затем скопируйте идентификатор и секрет или скачайте JSON: секрет Google показывает только один раз.")
    "project" -> tr("Name it anything, for example Suslik, and press Create. Wait until Google says the project is ready.",
      "Назовите как угодно, например Suslik, и нажмите «Создать». Дождитесь, пока Google скажет, что проект готов.")
    "consent" -> tr("Press Get started. App name: Suslik. User support email: your address. Audience: External. Contact information: your address. Agree and press Create.",
      "Нажмите «Начать». Название приложения: Suslik. Адрес поддержки: ваш адрес. Аудитория: «Внешняя». Контакты: ваш адрес. Согласитесь и нажмите «Создать».")
    "publish" -> tr("Under Publishing status press Publish app, then Confirm. Until then Google ends every link after 7 days.",
      "В разделе «Статус публикации» нажмите «Опубликовать приложение» и подтвердите. До этого Google обрывает каждую привязку через 7 дней.")
    "client" -> if (webClient()) tr("Press Create client and choose Web application. Add the redirect URI below under Authorized redirect URIs and press Create. Then copy the client ID and secret, or Download JSON: Google shows the secret only once.",
      "Нажмите «Создать клиент» и выберите «Веб-приложение». Добавьте адрес перенаправления ниже в «Разрешённые URI перенаправления» и нажмите «Создать». Затем скопируйте идентификатор и секрет или скачайте JSON: секрет Google показывает только один раз.")
      else tr("Press Create client, choose Desktop app and press Create. Then copy the client ID and secret, or Download JSON: Google shows the secret only once.",
      "Нажмите «Создать клиент», выберите «Приложение для компьютера» и нажмите «Создать». Затем скопируйте идентификатор и секрет или скачайте JSON: секрет Google показывает только один раз.")
    "apis" -> tr("One page turns on all three. Check that it shows your project, then press Enable.",
      "Одна страница включает все три. Убедитесь, что выбран ваш проект, и нажмите «Включить».")
    "link" -> tr("Pick what Suslik may use, then sign in on Google's page. Suslik finishes by itself; come back here.",
      "Выберите, чем Суслик может пользоваться, и войдите на странице Google. Суслик закончит сам; возвращайтесь сюда.")
    else -> tr("Suslik asks Google with your new link: is it accepted, and do Gmail, Calendar and Contacts answer.",
      "Суслик спрашивает Google с вашей новой привязкой: принята ли она и отвечают ли Gmail, Календарь и Контакты.")
  }

  /** The Google page a step opens. */
  private fun link(id: String): String = state?.link(id).orEmpty()

  /** The step's own check passed (or Google gives no way to check it: the live check at the end does). */
  private fun passed(id: String): Boolean {
    val s = state ?: return false
    return when (id) {
      "personal", "client" -> s.isDone(id)
      "link" -> s.accounts.isNotEmpty()
      "check" -> s.isDone("check")
      else -> true
    }
  }

  // ---------------------------------------------------------------- rows

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val s = state
    val id = step
    if (s == null || id == null) {
      add(note(offline?.let { it + " " + tr("Connect Google needs your server: try again when it can be reached.", "Для подключения Google нужен ваш сервер: попробуйте, когда он будет доступен.") }
        ?: tr("Loading…", "Загрузка…")))
      return@buildList
    }
    offline?.let { add(note(it + " " + tr("This is what your server said last; steps that need it wait until it answers.",
      "Это последний ответ сервера; шаги, которым он нужен, ждут, пока он ответит."))) }
    val all = steps()
    val n = all.indexOf(id)
    card(multi(R.id.btn_suslikGoogleStep, icon(id),
      if (id == GoogleSetup.CHOOSE) tr("Before you start", "Перед началом") else tr("Step ${n + 1} of ${all.size}", "Шаг ${n + 1} из ${all.size}"), title(id)))
    add(note(text(id)))
    when (id) {
      GoogleSetup.CHOOSE -> addChoose()
      "personal", "client" -> addClient(s, id)
      "link" -> addLink(s)
      "check" -> addCheck(s)
      else -> card(open(id))
    }
    addNav(s, id, all, n)
  }

  private fun MutableList<ListItem>.card(vararg rows: ListItem) {
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    rows.forEachIndexed { i, r ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(r)
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  /** The step's Google page: "Open Google Cloud", with where it goes. */
  private fun open(id: String, key: String = id): ListItem {
    val url = link(key)
    val u = Uri.parse(url)
    return valued(R.id.btn_suslikGoogleOpen, R.drawable.baseline_open_in_browser_24, tr("Open Google Cloud", "Открыть Google Cloud"),
      (u.host.orEmpty() + u.path.orEmpty()).removePrefix("console.cloud.google.com")).setData(key)
  }

  private fun MutableList<ListItem>.addChoose() {
    card(action(R.id.btn_suslikGoogleOne, R.drawable.baseline_person_24, tr("One account", "Один аккаунт")))
    add(note(tr("Fastest: one Google page makes everything. Only the account that makes the app can be linked, and Google shows no warning.",
      "Быстрее всего: одна страница Google делает всё. Привязать можно только аккаунт, который создал приложение, и Google не показывает предупреждений.")))
    card(action(R.id.btn_suslikGoogleSeveral, R.drawable.baseline_group_24, tr("Several accounts", "Несколько аккаунтов")))
    add(note(tr("For example personal and work: any of your accounts can be linked. A few more pages, and Google warns that it has not checked your app.",
      "Например, личный и рабочий: привязать можно любой ваш аккаунт. Ещё несколько страниц, и Google предупредит, что не проверял ваше приложение.")))
  }

  private fun MutableList<ListItem>.addClient(s: GoogleSetup.State, id: String) {
    card(open(id))
    if (s.redirects.isNotEmpty()) {
      add(header(tr("Redirect URI", "Адрес перенаправления")))
      card(*s.redirects.map { r ->
        val under = when {
          r.state == "missing" -> tr("Not on your client yet · tap to copy", "Ещё не в клиенте · копировать")
          r.state == "ok" && s.clientSet -> tr("On your client · tap to copy", "В клиенте · копировать")
          r.required -> tr("Add this one · tap to copy", "Добавьте его · копировать")
          else -> tr("Optional, for the terminal · tap to copy", "Не обязателен, для терминала")
        }
        multi(R.id.btn_suslikGoogleCopy, if (r.state == "ok" && s.clientSet) R.drawable.baseline_check_circle_24 else R.drawable.baseline_content_copy_24,
          under, r.uri, code = r.uri.length, red = r.state == "missing", payload = r.uri)
      }.toTypedArray())
    }
    add(header(tr("Your client", "Ваш клиент")))
    if (s.clientSet && !saving) {
      card(if (s.redirectMissing()) multi(R.id.btn_suslikGoogleClientState, R.drawable.baseline_error_24, tr("Your client", "Ваш клиент"),
        tr("Google knows this client, but it will refuse to send the answer here: add the redirect URI above to it, then check again.",
          "Google знает этот клиент, но откажется присылать ответ сюда: добавьте в него адрес перенаправления выше и проверьте снова."), red = true)
        else multi(R.id.btn_suslikGoogleClientState, R.drawable.baseline_check_circle_24, tr("Saved on your server", "Сохранён на вашем сервере"),
          tr("Google knows this client", "Google знает этот клиент")),
        *(if (s.redirectMissing()) arrayOf(valued(R.id.btn_suslikGoogleOpen, R.drawable.baseline_open_in_browser_24, tr("Open your clients", "Открыть ваши клиенты"),
          "/auth/clients").setData("clients"),
          if (redirecting) multi(0, R.drawable.baseline_sync_24, tr("Checking", "Проверка"), tr("Asking Google…", "Спрашиваем Google…"))
          else action(R.id.btn_suslikGoogleRedirects, R.drawable.baseline_refresh_24, tr("Check again", "Проверить снова"))) else emptyArray()))
      if (!replacing) {
        card(action(R.id.btn_suslikGoogleReplace, R.drawable.baseline_edit_24, tr("Use another client", "Использовать другой клиент")))
        return
      }
    }
    card(clientId, clientSecret,
      action(R.id.btn_suslikGoogleJson, R.drawable.baseline_description_24, tr("Choose the downloaded JSON file", "Выбрать скачанный файл JSON")),
      if (saving) multi(0, R.drawable.baseline_sync_24, tr("Saving", "Сохранение"), tr("Google is checking the client…", "Google проверяет клиент…"))
      else action(R.id.btn_suslikGoogleSave, R.drawable.baseline_check_24, tr("Save the client", "Сохранить клиент")))
    add(note(tr("Your server asks Google that the ID and the secret belong together before keeping them. The secret is not shown again.",
      "Сервер спрашивает Google, подходят ли идентификатор и секрет друг другу, прежде чем сохранить. Секрет больше не показывается.")))
  }

  private fun partName(part: String) = when (part) {
    "gmail" -> "Gmail"
    "calendar" -> tr("Calendar", "Календарь")
    else -> tr("Contacts", "Контакты")
  }

  private fun partIcon(part: String) = when (part) {
    "gmail" -> R.drawable.baseline_email_24
    "calendar" -> R.drawable.baseline_today_24
    else -> R.drawable.baseline_perm_contact_calendar_24
  }

  private fun toggle(id: Int, icon: Int, title: String, value: String) =
    ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, id, icon, title, false).setStringValue(value)

  private fun MutableList<ListItem>.addLink(s: GoogleSetup.State) {
    if (s.accounts.isNotEmpty()) {
      add(header(tr("Linked", "Привязаны")))
      card(*s.accounts.map { a ->
        valued(0, R.drawable.baseline_account_circle_24, a.name(), a.label + " · " + (a.parts ?: GoogleSetup.PARTS).joinToString(", ") { partName(it) })
      }.toTypedArray())
    }
    val personal = s.way(way) == GoogleSetup.PERSONAL
    if (personal && s.accounts.isNotEmpty()) {
      add(note(tr("Your app is in Personal mode: only the account that made it can be linked. For another account, set up Google again with Several accounts.",
        "Ваше приложение в личном режиме: привязать можно только аккаунт, который его создал. Для другого аккаунта настройте Google заново с вариантом «Несколько аккаунтов».")))
      return
    }
    val l = s.login?.takeIf { it.isRunning && linkingSince > 0 }
    if (l != null) {
      card(multi(0, R.drawable.baseline_sync_24, tr("Waiting for Google", "Ждём Google"),
        tr("Sign in and allow access on Google's page. When it says “Google said yes”, come back here.", "Войдите и разрешите доступ на странице Google. Когда она скажет «Google said yes», возвращайтесь сюда.")),
        action(R.id.btn_suslikGoogleReopen, R.drawable.baseline_open_in_browser_24, tr("Open Google's page again", "Снова открыть страницу Google")),
        action(R.id.btn_suslikGoogleCancel, R.drawable.baseline_cancel_24, tr("Cancel", "Отменить"), red = true))
      return
    }
    if (linkExpired) card(multi(0, R.drawable.baseline_error_24, tr("No answer from Google", "Нет ответа от Google"),
      tr("Google's answer did not arrive in 10 minutes. Link again.", "Ответ Google не пришёл за 10 минут. Привяжите снова."), red = true))
    Connect.failure(s.login)?.let { why -> card(multi(0, R.drawable.baseline_error_24, tr("Last try", "Последняя попытка"), why, red = true)) }
    add(header(if (s.accounts.isEmpty()) tr("Account", "Аккаунт") else tr("Another account", "Ещё один аккаунт")))
    card(label)
    add(note(tr("A short nickname (a–z, 0–9, _), not the email: you choose the account on Google's page.",
      "Короткое имя (a–z, 0–9, _), не почта: аккаунт вы выберете на странице Google.")))
    add(header(tr("Suslik may", "Суслик может")))
    card(toggle(R.id.btn_suslikGoogleGmail, partIcon("gmail"), tr("Read Gmail", "Читать Gmail"), tr("Search and read your mail", "Искать и читать почту")),
      toggle(R.id.btn_suslikGoogleCalendar, partIcon("calendar"), tr("Read Calendar", "Читать Календарь"), tr("Your events, hourly", "Ваши события, ежечасно")),
      toggle(R.id.btn_suslikGoogleContacts, partIcon("contacts"), tr("Read Contacts", "Читать Контакты"), tr("Names for your people", "Имена для ваших людей")),
      toggle(R.id.btn_suslikGoogleActions, R.drawable.baseline_edit_24, tr("Drafts and events", "Черновики и события"),
        tr("Never sends mail", "Письма не отправляет")),
      toggle(R.id.btn_suslikGoogleTriage, R.drawable.baseline_archive_24, tr("Archive and mark read", "Архив и «прочитано»"),
        tr("Only when you ask", "Только по вашей просьбе")))
    if (!personal) {
      add(header(tr("On Google's page", "На странице Google")))
      card(multi(0, R.drawable.baseline_warning_24, tr("This is expected", "Так и должно быть"),
        tr("Google shows “Google hasn't verified this app”. It is your own app, so tap Advanced, then “Go to Suslik (unsafe)”. Then tick what Suslik may see and press Continue.",
          "Google покажет «Google hasn't verified this app» (приложение не проверено). Это ваше собственное приложение: нажмите «Advanced» («Дополнительно»), затем «Go to Suslik (unsafe)». Отметьте, что Суслику можно видеть, и нажмите «Continue».")))
    }
    card(action(R.id.btn_suslikGoogleLink, R.drawable.baseline_open_in_browser_24, tr("Link account", "Привязать аккаунт")))
  }

  private fun count(part: String, n: Long): String {
    val v = NumberFormat.getIntegerInstance().format(n)
    val ru = java.util.Locale.getDefault().language == "ru"
    fun ruForm(one: String, few: String, many: String): String {
      val m10 = n % 10
      val m100 = n % 100
      return if (m10 == 1L && m100 != 11L) one else if (m10 in 2..4 && m100 !in 12..14) few else many
    }
    return when (part) {
      "gmail" -> if (ru) "$v " + ruForm("письмо", "письма", "писем") else "$v " + if (n == 1L) "mail" else "mails"
      "calendar" -> if (ru) "$v " + ruForm("календарь", "календаря", "календарей") else "$v " + if (n == 1L) "calendar" else "calendars"
      else -> if (ru) "$v " + ruForm("контакт", "контакта", "контактов") else "$v " + if (n == 1L) "contact" else "contacts"
    }
  }

  private fun MutableList<ListItem>.addCheck(s: GoogleSetup.State) {
    if (checking) {
      card(multi(0, R.drawable.baseline_sync_24, tr("Checking", "Проверка"), tr("Asking Google for each account…", "Спрашиваем Google о каждом аккаунте…")))
      return
    }
    val c = s.check
    if (s.accounts.isEmpty()) {
      card(multi(0, R.drawable.baseline_info_24, tr("Nothing to check yet", "Пока нечего проверять"), tr("Link an account first.", "Сначала привяжите аккаунт.")))
      return
    }
    if (c == null) {
      card(action(R.id.btn_suslikGoogleCheck, R.drawable.baseline_refresh_24, tr("Check now", "Проверить сейчас")))
      return
    }
    for (a in c.accounts) {
      add(header(a.name()))
      val rows = mutableListOf<ListItem>()
      if (!a.tokenOk) {
        rows.add(multi(0, R.drawable.baseline_error_24, tr("Google refused the link", "Google не принял привязку"), a.tokenMessage, red = true))
        rows.add(action(R.id.btn_suslikGoogleRelink, R.drawable.baseline_link_24, tr("Link it again", "Привязать снова")))
      }
      for (api in a.apis) {
        when (api.state) {
          "ok" -> rows.add(valued(0, R.drawable.baseline_check_circle_24, partName(api.part), count(api.part, api.count)))
          "skipped" -> rows.add(valued(0, partIcon(api.part), partName(api.part), tr("Not linked for it", "Не привязан для этого")))
          else -> {
            rows.add(multi(0, R.drawable.baseline_error_24, when (api.state) {
              "disabled" -> tr("Turn it on below, then check again", "Включите ниже и проверьте снова")
              "no_scope" -> tr("Link again with it ticked", "Привяжите снова, отметив это")
              else -> api.message.ifEmpty { tr("Google did not answer", "Google не ответил") }
            }, when (api.state) {
              "disabled" -> tr("${partName(api.part)} is off in your Google Cloud project", "${partName(api.part)}: выключено в вашем проекте Google Cloud")
              "no_scope" -> tr("${partName(api.part)} was not allowed for this account", "${partName(api.part)}: не разрешено для этого аккаунта")
              else -> tr("${partName(api.part)} did not answer", "${partName(api.part)} не отвечает")
            }, red = true))
            if (api.fixUrl.isNotEmpty()) rows.add(valued(R.id.btn_suslikGoogleFix, R.drawable.baseline_open_in_browser_24,
              tr("Turn it on", "Включить"), "console.cloud.google.com").setData(api.fixUrl))
            if (api.state == "no_scope") rows.add(action(R.id.btn_suslikGoogleRelink, R.drawable.baseline_link_24, tr("Link it again", "Привязать снова")))
          }
        }
      }
      card(*rows.toTypedArray())
    }
    card(action(R.id.btn_suslikGoogleCheck, R.drawable.baseline_refresh_24, tr("Check again", "Проверить снова")))
    add(note(if (c.ok) tr("All good. New mail, events and contacts arrive on their own from now on: Data health shows how much is in.",
      "Всё в порядке. Новая почта, события и контакты теперь приходят сами: «Состояние данных» показывает, сколько уже есть.")
      else tr("Fix what is red, wait a minute, then check again.", "Исправьте красное, подождите минуту и проверьте снова.")))
  }

  /** Back, and Next (or Done where Google gives no way to check the step; the last step closes). */
  private fun MutableList<ListItem>.addNav(s: GoogleSetup.State, id: String, all: List<String>, n: Int) {
    if (id == GoogleSetup.CHOOSE) return
    val rows = mutableListOf<ListItem>()
    if (n == all.size - 1) {
      rows.add(action(R.id.btn_suslikGoogleDone, R.drawable.baseline_check_24, if (s.isDone("check")) tr("Done", "Готово") else tr("Finish later", "Закончить позже")))
      if (s.isDone("check")) rows.add(action(R.id.btn_suslikGoogleHealth, R.drawable.baseline_playlist_add_check_24, tr("Open Data health", "Открыть «Состояние данных»")))
    } else {
      val next = all[n + 1]
      rows.add(action(R.id.btn_suslikGoogleNext, R.drawable.baseline_arrow_forward_24, tr("Next: ", "Далее: ") + short(next))
        .apply { if (!passed(id)) setTextColorId(ColorId.textLight) })
    }
    if (n > 0) rows.add(action(R.id.btn_suslikGoogleBack, R.drawable.baseline_arrow_back_24, tr("Back", "Назад")))
    else if (!s.clientSet) rows.add(action(R.id.btn_suslikGoogleWay, R.drawable.baseline_arrow_back_24, tr("One account or several?", "Один аккаунт или несколько?")))
    card(*rows.toTypedArray())
  }

  // ---------------------------------------------------------------- binding

  override fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    super.editRow(item, edit)
    when (item.id) {
      R.id.edit_suslikGoogleLabel, R.id.edit_suslikGoogleClientId ->
        edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setSuslikIconTile(if (item.id == R.id.btn_suslikGoogleStep) connectTile("google") else 0)
    super.bind(item, view, isUpdate)
    if (item.viewType == ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER) view.toggler.setRadioEnabled(when (item.id) {
      R.id.btn_suslikGoogleGmail -> "gmail" in parts
      R.id.btn_suslikGoogleCalendar -> "calendar" in parts
      R.id.btn_suslikGoogleContacts -> "contacts" in parts
      R.id.btn_suslikGoogleActions -> actions
      else -> triage && "gmail" in parts
    }, isUpdate)
  }

  // ---------------------------------------------------------------- actions

  override fun onReady() {
    pickJson = context().activityResultRegistry.register("suslik-google-client-json", ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) readJson(uri) }
    // the cached answer at once (no check from it: that waits for the server's own answer); reload() replaces it
    if (state != null) {
      val s = state!!
      step = s.start(s.way(way))
      if (label.stringValue.isEmpty()) label.setStringValue(GoogleSetup.freeLabel(s.accounts))
      show()
    }
    super.onReady()
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    when (v.id) {
      R.id.btn_suslikGoogleOne -> chooseWay(GoogleSetup.PERSONAL)
      R.id.btn_suslikGoogleSeveral -> chooseWay(GoogleSetup.EXTERNAL)
      R.id.btn_suslikGoogleWay -> go(GoogleSetup.CHOOSE)
      R.id.btn_suslikGoogleOpen -> (item?.payload as? String)?.let { openGoogle(link(it)) }
      R.id.btn_suslikGoogleFix -> (item?.payload as? String)?.let { openGoogle(it) }
      R.id.btn_suslikGoogleCopy -> (item?.payload as? String)?.let { UI.copyText(it, R.string.CopiedText) }
      R.id.btn_suslikGoogleJson -> pickJson?.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
      R.id.btn_suslikGoogleSave -> save(null)
      R.id.btn_suslikGoogleReplace -> { replacing = true; show() }
      R.id.btn_suslikGoogleRedirects -> redirects()
      R.id.btn_suslikGoogleGmail -> flip("gmail")
      R.id.btn_suslikGoogleCalendar -> flip("calendar")
      R.id.btn_suslikGoogleContacts -> flip("contacts")
      R.id.btn_suslikGoogleActions -> { actions = !actions; show() }
      R.id.btn_suslikGoogleTriage -> { triage = !triage; if (triage) parts.add("gmail"); show() }
      R.id.btn_suslikGoogleLink -> linkAccount()
      R.id.btn_suslikGoogleReopen -> state?.login?.url?.takeIf { it.isNotEmpty() }?.let { openGoogle(it) }
      R.id.btn_suslikGoogleCancel -> cancelLink()
      R.id.btn_suslikGoogleRelink -> go("link")
      R.id.btn_suslikGoogleCheck -> check()
      R.id.btn_suslikGoogleNext -> step?.let { id ->
        // the step's own check first: the client saved and its redirect URI on it, an account linked
        if (!passed(id)) return UI.showToast(when (id) {
          "link" -> tr("Link an account first.", "Сначала привяжите аккаунт.")
          else -> if (state?.redirectMissing() == true) tr("Add the redirect URI to your client first, then check again.", "Сначала добавьте адрес перенаправления в клиент и проверьте снова.")
            else tr("Save your client first.", "Сначала сохраните клиент.")
        }, Toast.LENGTH_SHORT)
        steps().getOrNull(steps().indexOf(id) + 1)?.let { go(it) }
      }
      R.id.btn_suslikGoogleBack -> steps().getOrNull(steps().indexOf(step) - 1)?.let { go(it) }
      R.id.btn_suslikGoogleDone -> navigateBack()
      R.id.btn_suslikGoogleHealth -> {
        val activity = context() as? org.thunderdog.challegram.MainActivity
        navigateBack()
        activity?.let { me.jagajaga.suslik.memory.SusMemoryController.open(it) }
      }
    }
  }

  private fun go(to: String) {
    step = to
    linkExpired = false
    if (to == "check" && state?.let { needsCheck(it) } == true) check()
    show()
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect screen: " + screenName())
  }

  private fun chooseWay(w: String) {
    way = w
    SusGoogleSetup.choose(context(), w)
    go(state?.start(w) ?: w)
  }

  private fun flip(part: String) {
    if (part in parts) { if (parts.size > 1) parts.remove(part) } else parts.add(part)
    if ("gmail" !in parts) triage = false
    show()
  }

  /** A Google Cloud page in the browser (https only). The demo has no network: it logs where it would go. */
  private fun openGoogle(url: String) {
    if (!Connect.openable(url)) return
    if (SusDemo.isActive) {
      android.util.Log.i("Suslik", "google setup browser ${Uri.parse(url).host}${Uri.parse(url).path}")
      return
    }
    openBrowser(url)
  }

  private fun readJson(uri: Uri) {
    val text = runCatching { context().contentResolver.openInputStream(uri)?.use { it.readBytes().take(64_000).toByteArray().toString(Charsets.UTF_8) } }.getOrNull()
    val c = GoogleSetup.fromJson(text)
    if (c == null) return UI.showToast(tr("That is not the client file Google offers (client_secret_….json).", "Это не файл клиента от Google (client_secret_….json)."), Toast.LENGTH_LONG)
    pickedType = c.type
    save(c)
  }

  /** Saves the client: one signed change (the phone's confirmation), checked with Google by the server first. */
  private fun save(fromFile: GoogleSetup.Client?) {
    if (saving) return
    if (offline != null && fromFile == null) return UI.showToast(offline!!, Toast.LENGTH_LONG)
    // Set up the phone first if it is not: the typed secret is taken only for a change that can be sent.
    if (SusSecrets.overview != null && !SusSecrets.enrolled()) {
      return SusSecrets.offerSetUp(this, tr("This phone is not set up for changes yet.", "Этот телефон ещё не настроен для изменений."))
    }
    val c = fromFile ?: GoogleSetup.Client(clientId.stringValue, draft.peek(fieldName(clientSecret)), pickedType)
    c.problem()?.let { return UI.showToast(problemText(it), Toast.LENGTH_LONG) }
    val client = if (fromFile != null) c else GoogleSetup.Client(c.id, takeTyped(clientSecret)[clientSecret].orEmpty(), c.type)
    val s = state ?: return
    saving = true
    show()
    SusSecrets.send(this, GoogleSetup.OP_CLIENT, client.args(s.way(way)), tr("Save your Google client", "Сохранить клиент Google")) { change ->
      saving = false
      if (isDestroyed) return@send
      if (change?.ok() == true) {
        replacing = false
        setField(clientId, "")
        pickedType = ""
      }
      reload()
    }
  }

  private fun problemText(code: String): String = when (code) {
    "no_id" -> tr("Paste the client ID first.", "Сначала вставьте идентификатор клиента.")
    "bad_id" -> tr("A client ID looks like 1234…-abc….apps.googleusercontent.com.", "Идентификатор клиента выглядит как 1234…-abc….apps.googleusercontent.com.")
    "no_secret" -> tr("Paste the client secret too.", "Вставьте и секрет клиента.")
    "id_as_secret" -> tr("That is the client ID: the secret is the other value (GOCSPX-…).", "Это идентификатор: секрет — другое значение (GOCSPX-…).")
    "token" -> tr("That is a Google access token, not the client.", "Это токен доступа Google, а не клиент.")
    else -> tr("That does not look like the client secret.", "Это не похоже на секрет клиента.")
  }

  private fun redirects() {
    if (redirecting) return
    redirecting = true
    show()
    SusConnect.call("POST", GoogleSetup.REDIRECTS, JSONObject()) { r ->
      redirecting = false
      if (!r.ok()) failed(r)
      answered(r)
    }
  }

  private fun check() {
    if (checking) return
    checking = true
    show()
    SusConnect.call("POST", GoogleSetup.CHECK, JSONObject()) { r ->
      checking = false
      if (!r.ok()) failed(r)
      if (r.ok()) answered(r) else { if (!isDestroyed) show() }
    }
  }

  private fun linkAccount() {
    val s = state ?: return
    if (offline != null) return UI.showToast(offline!!, Toast.LENGTH_LONG)
    val nick = Connect.label(label.stringValue)
    if (!Connect.labelOk(nick)) return UI.showToast(tr("A nickname is a–z, 0–9 and _, up to 16, starting with a letter: personal, work.",
      "Имя — это a–z, 0–9 и _, до 16 символов, с буквы: personal, work."), Toast.LENGTH_LONG)
    linkExpired = false
    // No public address for Google's answer (a server without a name Google takes): this phone's loopback address
    // takes it and hands the code on, as the connection's page does; else the server takes it itself.
    val lb = if (s.via == "server") null else runCatching { SusLoopback { r -> onRedirect(r) } }.getOrElse {
      return UI.showToast(tr("The phone did not let Suslik listen for Google's answer.", "Телефон не дал Суслику дождаться ответа Google."), Toast.LENGTH_LONG)
    }
    loopback?.close()
    loopback = lb
    SusConnect.call("POST", GoogleSetup.LOGIN, GoogleSetup.linkBody(nick, s.via, lb?.redirectUri.orEmpty(), parts.toList(), actions, triage)) { r ->
      if (isDestroyed) return@call
      val l = if (r.ok()) Connect.login(r.json()) else null
      if (l == null || l.state != "open_url" || l.url.isEmpty()) {
        loopback?.close()
        loopback = null
        return@call failed(r)
      }
      lb?.expect(Connect.query(l.url, "state"))
      linkingSince = System.currentTimeMillis()
      openGoogle(l.url)
      reload()
    }
  }

  private var loopback: SusLoopback? = null

  /** Google's answer on this phone's loopback address: the code to the server with its state; an error ends the link. */
  private fun onRedirect(r: Connect.Redirect) {
    loopback = null
    if (isDestroyed) return
    if (r.kind == Connect.Redirect.Kind.CODE) {
      SusConnect.call("POST", "${Connect.BASE}/google/code", JSONObject().put("state", r.state).put("code", r.value)) { a ->
        if (!a.ok()) failed(a)
        reload()
      }
    } else {
      UI.showToast(tr("Google did not give access", "Google не дал доступ"), Toast.LENGTH_LONG)
      cancelLink()
    }
  }

  private fun cancelLink() {
    linkingSince = 0
    loopback?.close()
    loopback = null
    SusConnect.call("DELETE", "${Connect.BASE}/google/login", null) { reload() }
  }

  override fun destroy() {
    pickJson?.unregister()
    loopback?.close()
    loopback = null
    val result = if (state?.finished == true) GoogleSetup.Result.DONE else GoogleSetup.Result.SKIPPED
    if (SusDemo.isActive) android.util.Log.i("Suslik", "google setup result $result")
    onResult?.invoke(result)
    onResult = null
    super.destroy()
  }

  /** suslik://settings/demo-google-fill: a client in the open form (adb typing drops characters). */
  fun fillDemo(wrong: Boolean = false): Boolean {
    if (step != "personal" && step != "client") return false
    setField(clientId, "123456789012-abcdefghijklmnop.apps.googleusercontent.com")
    fillTyped(clientSecret, if (wrong) "GOCSPX-wrongSecretForDemo1234" else "GOCSPX-demoSecretValue5678")
    return true
  }

  /** The demo's walk through the steps (suslik://settings/demo-google-step-<id>). */
  fun demoStep(id: String): Boolean {
    if (id == GoogleSetup.CHOOSE || id in steps()) { go(id); return true }
    return false
  }

  companion object {
    private const val LINK_WAIT_MS = 10 * 60_000L
  }
}

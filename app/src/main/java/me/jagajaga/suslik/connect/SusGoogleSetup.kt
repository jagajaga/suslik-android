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

/**
 * A guided setup's step row, "Step 2 of 5" over what to do: the Google setup's steps and an extension's owner-client
 * guided block (SusExtensions.kt) draw their steps with it.
 */
internal fun setupStep(id: Int, icon: Int, n: Int, total: Int, title: String): ListItem = multi(id, icon, "Step ${n + 1} of $total", title)

/** The step pages. One page shows the current step; Back and Next move between them. */
class SusGoogleSetupController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikGoogleSetup
  override fun getName(): CharSequence = "Connect Google"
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
  private var actions = true
  private var triage = true
  private var drive = true
  private var pickJson: ActivityResultLauncher<Array<String>>? = null

  private val label = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikGoogleLabel, 0, "Nickname: personal, work")
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(16)))
  /** The client ID is not a secret (it is in every Google sign-in link): kept while he goes back to copy the secret. */
  private val clientId = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikGoogleClientId, 0, "Client ID")
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(200)))
  private val clientSecret = secretRow(R.id.edit_suslikGoogleClientSecret, "Client secret", 200)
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
      offline = r.problem?.message ?: "No connection to your server."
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
          label.setStringValue(GoogleSetup.freeLabel(s.accounts))
          parts.clear()
          parts.addAll(GoogleSetup.PARTS)
          actions = true
          triage = true
          drive = true
          UI.showToast(l.message.ifEmpty { "Linked." }, Toast.LENGTH_SHORT)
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
    render(listOf(offline, step, way, saving, replacing, checking, redirecting, linkingSince > 0, linkExpired, parts, actions, triage, drive,
      s?.clientSet, s?.redirects?.joinToString { it.state }, s?.accounts?.joinToString { it.label + it.email + it.parts },
      s?.login?.state, s?.check?.at, s?.done).joinToString("|"))
    schedule(linkingSince > 0 || s?.login?.isRunning == true)
  }

  // ---------------------------------------------------------------- the steps

  private fun steps(): List<String> = state?.let { it.steps(it.way(way)) } ?: emptyList()

  private fun title(id: String): String = when (id) {
    GoogleSetup.CHOOSE -> "How many Google accounts will you link?"
    "personal" -> "Create your Google app"
    "project" -> "Create a project"
    "consent" -> "Set up Google's sign-in screen"
    "publish" -> "Publish the app"
    "client" -> "Create the client"
    "apis" -> "Turn on Gmail, Calendar and Contacts"
    "link" -> "Link your account"
    "check" -> "Check it works"
    else -> id
  }

  /** A step in a few words (the Next button). */
  private fun short(id: String): String = when (id) {
    "personal" -> "your Google app"
    "project" -> "project"
    "consent" -> "sign-in screen"
    "publish" -> "publish"
    "client" -> "the client"
    "apis" -> "turn on the APIs"
    "link" -> "link your account"
    "check" -> "check it works"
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
    GoogleSetup.CHOOSE -> "Suslik reads your mail, calendar and contacts through your own Google app. Pick how to make it: it cannot be switched later without making a new one."
    "personal" -> if (webClient()) "Sign in with the account you will link. On Google's page choose Web application, add the redirect URI below under Authorized redirect URIs, and press Create. Then copy the client ID and secret, or Download JSON: Google shows the secret only once."
      else "Sign in with the account you will link. On Google's page choose Desktop app and press Create. Then copy the client ID and secret, or Download JSON: Google shows the secret only once."
    "project" -> "Name it anything, for example Suslik, and press Create. Wait until Google says the project is ready."
    "consent" -> "Press Get started. App name: Suslik. User support email: your address. Audience: External. Contact information: your address. Agree and press Create."
    "publish" -> "Under Publishing status press Publish app, then Confirm. Until then Google ends every link after 7 days."
    "client" -> if (webClient()) "Press Create client and choose Web application. Add the redirect URI below under Authorized redirect URIs and press Create. Then copy the client ID and secret, or Download JSON: Google shows the secret only once."
      else "Press Create client, choose Desktop app and press Create. Then copy the client ID and secret, or Download JSON: Google shows the secret only once."
    "apis" -> "One page turns on all three. Check that it shows your project, then press Enable."
    "link" -> "Pick what Suslik may use, then sign in on Google's page. Suslik finishes by itself; come back here."
    else -> "Suslik asks Google with your new link: is it accepted, and do Gmail, Calendar and Contacts answer."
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
      add(note(offline?.let { it + " Connect Google needs your server: try again when it can be reached." }
        ?: "Loading…"))
      return@buildList
    }
    offline?.let { add(note(it + " This is what your server said last; steps that need it wait until it answers.")) }
    val all = steps()
    val n = all.indexOf(id)
    card(if (id == GoogleSetup.CHOOSE) multi(R.id.btn_suslikGoogleStep, icon(id), "Before you start", title(id))
      else setupStep(R.id.btn_suslikGoogleStep, icon(id), n, all.size, title(id)))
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
    return valued(R.id.btn_suslikGoogleOpen, R.drawable.baseline_open_in_browser_24, "Open Google Cloud",
      (u.host.orEmpty() + u.path.orEmpty()).removePrefix("console.cloud.google.com")).setData(key)
  }

  private fun MutableList<ListItem>.addChoose() {
    card(action(R.id.btn_suslikGoogleOne, R.drawable.baseline_person_24, "One account"))
    add(note("Fastest: one Google page makes everything. Only the account that makes the app can be linked, and Google shows no warning."))
    card(action(R.id.btn_suslikGoogleSeveral, R.drawable.baseline_group_24, "Several accounts"))
    add(note("For example personal and work: any of your accounts can be linked. A few more pages, and Google warns that it has not checked your app."))
  }

  private fun MutableList<ListItem>.addClient(s: GoogleSetup.State, id: String) {
    card(open(id))
    if (s.redirects.isNotEmpty()) {
      add(header("Redirect URI"))
      card(*s.redirects.map { r ->
        val under = when {
          r.state == "missing" -> "Not on your client yet · tap to copy"
          r.state == "ok" && s.clientSet -> "On your client · tap to copy"
          r.required -> "Add this one · tap to copy"
          else -> "Optional, for the terminal · tap to copy"
        }
        multi(R.id.btn_suslikGoogleCopy, if (r.state == "ok" && s.clientSet) R.drawable.baseline_check_circle_24 else R.drawable.baseline_content_copy_24,
          under, r.uri, code = r.uri.length, red = r.state == "missing", payload = r.uri)
      }.toTypedArray())
    }
    add(header("Your client"))
    if (s.clientSet && !saving) {
      card(if (s.redirectMissing()) multi(R.id.btn_suslikGoogleClientState, R.drawable.baseline_error_24, "Your client",
        "Google knows this client, but it will refuse to send the answer here: add the redirect URI above to it, then check again.", red = true)
        else multi(R.id.btn_suslikGoogleClientState, R.drawable.baseline_check_circle_24, "Saved on your server",
          "Google knows this client"),
        *(if (s.redirectMissing()) arrayOf(valued(R.id.btn_suslikGoogleOpen, R.drawable.baseline_open_in_browser_24, "Open your clients",
          "/auth/clients").setData("clients"),
          if (redirecting) multi(0, R.drawable.baseline_sync_24, "Checking", "Asking Google…")
          else action(R.id.btn_suslikGoogleRedirects, R.drawable.baseline_refresh_24, "Check again")) else emptyArray()))
      if (!replacing) {
        card(action(R.id.btn_suslikGoogleReplace, R.drawable.baseline_edit_24, "Use another client"))
        return
      }
    }
    card(clientId, clientSecret,
      action(R.id.btn_suslikGoogleJson, R.drawable.baseline_description_24, "Choose the downloaded JSON file"),
      if (saving) multi(0, R.drawable.baseline_sync_24, "Saving", "Google is checking the client…")
      else action(R.id.btn_suslikGoogleSave, R.drawable.baseline_check_24, "Save the client"))
    add(note("Your server asks Google that the ID and the secret belong together before keeping them. The secret is not shown again."))
  }

  private fun partName(part: String) = when (part) {
    "gmail" -> "Gmail"
    "calendar" -> "Calendar"
    else -> "Contacts"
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
      add(header("Linked"))
      card(*s.accounts.map { a ->
        valued(0, R.drawable.baseline_account_circle_24, a.name(), a.label + " · " + (a.parts ?: GoogleSetup.PARTS).joinToString(", ") { partName(it) })
      }.toTypedArray())
    }
    val personal = s.way(way) == GoogleSetup.PERSONAL
    if (personal && s.accounts.isNotEmpty()) {
      add(note("Your app is in Personal mode: only the account that made it can be linked. For another account, set up Google again with Several accounts."))
      return
    }
    val l = s.login?.takeIf { it.isRunning && linkingSince > 0 }
    if (l != null) {
      card(multi(0, R.drawable.baseline_sync_24, "Waiting for Google",
        "Sign in and allow access on Google's page. When it says “Google said yes”, come back here."),
        action(R.id.btn_suslikGoogleReopen, R.drawable.baseline_open_in_browser_24, "Open Google's page again"),
        action(R.id.btn_suslikGoogleCancel, R.drawable.baseline_cancel_24, "Cancel", red = true))
      return
    }
    if (linkExpired) card(multi(0, R.drawable.baseline_error_24, "No answer from Google",
      "Google's answer did not arrive in 10 minutes. Link again.", red = true))
    Connect.failure(s.login)?.let { why -> card(multi(0, R.drawable.baseline_error_24, "Last try", why, red = true)) }
    add(header(if (s.accounts.isEmpty()) "Account" else "Another account"))
    card(label)
    if (s.accounts.isNotEmpty()) add(note("Reusing a nickname keeps that account’s current permissions. Change them in Connections."))
    add(note("A short nickname (a–z, 0–9, _), not the email: you choose the account on Google's page."))
    add(header("Suslik may"))
    card(toggle(R.id.btn_suslikGoogleGmail, partIcon("gmail"), "Read Gmail", "Search and read your mail"),
      toggle(R.id.btn_suslikGoogleCalendar, partIcon("calendar"), "Read Calendar", "Your events, hourly"),
      toggle(R.id.btn_suslikGoogleContacts, partIcon("contacts"), "Read Contacts", "Names for your people"),
      toggle(R.id.btn_suslikGoogleDrive, R.drawable.baseline_insert_drive_file_24, "Google Drive", "Read and edit your files"),
      toggle(R.id.btn_suslikGoogleActions, R.drawable.baseline_edit_24, "Drafts and events",
        "Never sends mail"),
      toggle(R.id.btn_suslikGoogleTriage, R.drawable.baseline_archive_24, "Archive and mark read",
        "Only when you ask"))
    if (!personal) {
      add(header("On Google's page"))
      card(multi(0, R.drawable.baseline_warning_24, "This is expected",
        "Google shows “Google hasn't verified this app”. It is your own app, so tap Advanced, then “Go to Suslik (unsafe)”. Then tick what Suslik may see and press Continue."))
    }
    card(action(R.id.btn_suslikGoogleLink, R.drawable.baseline_open_in_browser_24, "Link account"))
  }

  private fun count(part: String, n: Long): String {
    val v = NumberFormat.getIntegerInstance().format(n)
    fun ruForm(one: String, few: String, many: String): String {
      val m10 = n % 10
      val m100 = n % 100
      return if (m10 == 1L && m100 != 11L) one else if (m10 in 2..4 && m100 !in 12..14) few else many
    }
    return when (part) {
      "gmail" -> "$v " + if (n == 1L) "mail" else "mails"
      "calendar" -> "$v " + if (n == 1L) "calendar" else "calendars"
      else -> "$v " + if (n == 1L) "contact" else "contacts"
    }
  }

  private fun MutableList<ListItem>.addCheck(s: GoogleSetup.State) {
    if (checking) {
      card(multi(0, R.drawable.baseline_sync_24, "Checking", "Asking Google for each account…"))
      return
    }
    val c = s.check
    if (s.accounts.isEmpty()) {
      card(multi(0, R.drawable.baseline_info_24, "Nothing to check yet", "Link an account first."))
      return
    }
    if (c == null) {
      card(action(R.id.btn_suslikGoogleCheck, R.drawable.baseline_refresh_24, "Check now"))
      return
    }
    for (a in c.accounts) {
      add(header(a.name()))
      val rows = mutableListOf<ListItem>()
      if (!a.tokenOk) {
        rows.add(multi(0, R.drawable.baseline_error_24, "Google refused the link", a.tokenMessage, red = true))
        rows.add(action(R.id.btn_suslikGoogleRelink, R.drawable.baseline_link_24, "Link it again"))
      }
      for (api in a.apis) {
        when (api.state) {
          "ok" -> rows.add(valued(0, R.drawable.baseline_check_circle_24, partName(api.part), count(api.part, api.count)))
          "skipped" -> rows.add(valued(0, partIcon(api.part), partName(api.part), "Not linked for it"))
          else -> {
            rows.add(multi(0, R.drawable.baseline_error_24, when (api.state) {
              "disabled" -> "Turn it on below, then check again"
              "no_scope" -> "Link again with it ticked"
              else -> api.message.ifEmpty { "Google did not answer" }
            }, when (api.state) {
              "disabled" -> "${partName(api.part)} is off in your Google Cloud project"
              "no_scope" -> "${partName(api.part)} was not allowed for this account"
              else -> "${partName(api.part)} did not answer"
            }, red = true))
            if (api.fixUrl.isNotEmpty()) rows.add(valued(R.id.btn_suslikGoogleFix, R.drawable.baseline_open_in_browser_24,
              "Turn it on", "console.cloud.google.com").setData(api.fixUrl))
            if (api.state == "no_scope") rows.add(action(R.id.btn_suslikGoogleRelink, R.drawable.baseline_link_24, "Link it again"))
          }
        }
      }
      card(*rows.toTypedArray())
    }
    card(action(R.id.btn_suslikGoogleCheck, R.drawable.baseline_refresh_24, "Check again"))
    add(note(if (c.ok) "All good. New mail, events and contacts arrive on their own from now on: Data health shows how much is in."
      else "Fix what is red, wait a minute, then check again."))
  }

  /** Back, and Next (or Done where Google gives no way to check the step; the last step closes). */
  private fun MutableList<ListItem>.addNav(s: GoogleSetup.State, id: String, all: List<String>, n: Int) {
    if (id == GoogleSetup.CHOOSE) return
    val rows = mutableListOf<ListItem>()
    if (n == all.size - 1) {
      rows.add(action(R.id.btn_suslikGoogleDone, R.drawable.baseline_check_24, if (s.isDone("check")) "Done" else "Finish later"))
      if (s.isDone("check")) rows.add(action(R.id.btn_suslikGoogleHealth, R.drawable.baseline_playlist_add_check_24, "Open Data health"))
    } else {
      val next = all[n + 1]
      rows.add(action(R.id.btn_suslikGoogleNext, R.drawable.baseline_arrow_forward_24, "Next: " + short(next))
        .apply { if (!passed(id)) setTextColorId(ColorId.textLight) })
    }
    if (n > 0) rows.add(action(R.id.btn_suslikGoogleBack, R.drawable.baseline_arrow_back_24, "Back"))
    else if (!s.clientSet) rows.add(action(R.id.btn_suslikGoogleWay, R.drawable.baseline_arrow_back_24, "One account or several?"))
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
      R.id.btn_suslikGoogleDrive -> drive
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
      R.id.btn_suslikGoogleDrive -> { drive = !drive; show() }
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
          "link" -> "Link an account first."
          else -> if (state?.redirectMissing() == true) "Add the redirect URI to your client first, then check again."
            else "Save your client first."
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
    if (c == null) return UI.showToast("That is not the client file Google offers (client_secret_….json).", Toast.LENGTH_LONG)
    pickedType = c.type
    save(c)
  }

  /** Saves the client: one signed change (the phone's confirmation), checked with Google by the server first. */
  private fun save(fromFile: GoogleSetup.Client?) {
    if (saving) return
    if (offline != null && fromFile == null) return UI.showToast(offline!!, Toast.LENGTH_LONG)
    // Set up the phone first if it is not: the typed secret is taken only for a change that can be sent.
    if (SusSecrets.overview != null && !SusSecrets.enrolled()) {
      return SusSecrets.offerSetUp(this, "This phone is not set up for changes yet.")
    }
    val c = fromFile ?: GoogleSetup.Client(clientId.stringValue, draft.peek(fieldName(clientSecret)), pickedType)
    c.problem()?.let { return UI.showToast(problemText(it), Toast.LENGTH_LONG) }
    val client = if (fromFile != null) c else GoogleSetup.Client(c.id, takeTyped(clientSecret)[clientSecret].orEmpty(), c.type)
    val s = state ?: return
    saving = true
    show()
    SusSecrets.send(this, GoogleSetup.OP_CLIENT, client.args(s.way(way)), "Save your Google client") { change ->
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
    "no_id" -> "Paste the client ID first."
    "bad_id" -> "A client ID looks like 1234…-abc….apps.googleusercontent.com."
    "no_secret" -> "Paste the client secret too."
    "id_as_secret" -> "That is the client ID: the secret is the other value (GOCSPX-…)."
    "token" -> "That is a Google access token, not the client."
    else -> "That does not look like the client secret."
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
    if (!Connect.labelOk(nick)) return UI.showToast("A nickname is a–z, 0–9 and _, up to 16, starting with a letter: personal, work.", Toast.LENGTH_LONG)
    linkExpired = false
    // No public address for Google's answer (a server without a name Google takes): this phone's loopback address
    // takes it and hands the code on, as the connection's page does; else the server takes it itself.
    val lb = if (s.via == "server") null else runCatching { SusLoopback { r -> onRedirect(r) } }.getOrElse {
      return UI.showToast("The phone did not let Suslik listen for Google's answer.", Toast.LENGTH_LONG)
    }
    loopback?.close()
    loopback = lb
    val body = GoogleSetup.wizardBody(s.accounts, nick, s.via, lb?.redirectUri.orEmpty(),
      parts.toList(), actions, triage, drive)
    SusConnect.call("POST", GoogleSetup.LOGIN, body) { r ->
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
      UI.showToast("Google did not give access", Toast.LENGTH_LONG)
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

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
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.secure.SusSecretKeyController
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.header
import me.jagajaga.suslik.secure.keyName
import me.jagajaga.suslik.secure.multi
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.secure.valued
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.widget.MaterialEditTextGroup

/** A phone's row line on the WhatsApp page: its sign-in (the main phone: that it is the main one), its account. */
internal fun phoneLine(p: Connect.Phone): String = listOfNotNull(
  if (p.first) "Main phone" else if (p.signedIn) "Signed in" else "Not signed in",
  p.email.ifEmpty { null },
).joinToString(" · ")

/**
 * One WhatsApp phone (docs/API.md "WhatsApp phones"), by its last four digits: the Google account its backup goes to
 * (its own, or the main phone's), the sign-in to that account (the same in-app Google sign-in as the main phone's,
 * for this number), the WhatsApp Business switch, and its backup key (its page in Settings ▸ Secrets). The main phone
 * shows its account and the Business switch only: its sign-in and key are the WhatsApp page's.
 */
// The WhatsApp page in its phone mode (SusConnectionController with `phone`): one screen per kind, so this is a part of
// it, not a screen of its own; [page] lends it its list.
// feature: connect.whatsapp
internal class WhatsappPhonePart(private val page: SusConnectionController, private val number: String) {
  private val tdlib: Tdlib get() = page.tdlib()
  private val isDestroyed: Boolean get() = page.isDestroyed
  private fun context(): Context = page.context()
  private fun navigateTo(c: org.thunderdog.challegram.navigation.ViewController<*>) = page.navigateTo(c)
  private fun failed(r: me.jagajaga.suslik.core.SecretsClient.Result) = page.partFailed(r)
  private fun refresh(id: Int) = page.partRefresh(id)
  private fun setField(item: ListItem, value: String) = page.partSetField(item, value)

  fun title(): CharSequence = phone()?.title() ?: "Phone"

  private var conn: Connect.Connection? = SusConnect.overview?.get("whatsapp")
  private var login: Connect.Login? = null
  /** Its own account being typed: shown while "Same as main phone" is off (null: as the server has it). */
  private var own: Boolean? = null
  /** A change sent and not answered yet (the switches show where they go at once). */
  private var saving = false
  private var business: Boolean? = null

  private val email = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikWaPhoneEmail, 0, "Google account of this phone's backup")
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(120)))

  private fun phone(): Connect.Phone? = Connect.phone(conn?.phones, number)

  // ---------------------------------------------------------------- loading and following

  fun reload() {
    if (login?.isRunning == true) followLogin() else loadAll()
  }

  private fun loadAll() = page.partLoad()

  /** The page's answer (SusConnectionController.loadAll). */
  fun loaded(o: Connect.Overview?) {
    o?.get("whatsapp")?.let { c ->
      conn = c
      // A sign-in of this phone that runs (it went on while the page was away): followed here.
      c.login?.takeIf { it.isRunning && it.phone == phone()?.last4 }?.let { login = it }
    }
    show()
  }

  private fun followLogin() = SusConnect.call("GET", "${Connect.BASE}/whatsapp/login", null) { r ->
    if (isDestroyed) return@call
    val l = if (r.ok()) Connect.login(r.json()) else null
    if (l != null) setLogin(l) else { login = null; loadAll() }
  }

  private fun setLogin(l: Connect.Login) {
    val was = login?.state
    login = l
    if (l.isFinal) {
      if (was != l.state && l.state == "done") UI.showToast(l.message.ifEmpty { "Signed in." }, Toast.LENGTH_SHORT)
      if (l.state == "failed") UI.showToast(l.message.ifEmpty { "The sign-in did not work. Start again." }, Toast.LENGTH_LONG)
      login = null
      loadAll()
      return
    }
    show()
  }

  private fun show() {
    val p = phone()
    val l = login
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect whatsapp phone ${p?.last4 ?: "none"}: signedIn=${p?.signedIn} own=${p?.ownEmail} " +
      "business=${p?.business} key=${p?.keySet}/${p?.ownKey} login=${l?.state ?: "none"}")
    page.partRender(listOf(p?.email, p?.ownEmail, p?.signedIn, p?.business, p?.keySet, p?.ownKey, own, saving, business, l?.state, l?.message).joinToString("|"))
    page.partSchedule(l?.isRunning == true || saving)
  }

  // ---------------------------------------------------------------- rows

  fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val p = phone()
    if (p == null) {
      add(note(if (conn == null) "Loading…" else "This phone is no longer one of your WhatsApp numbers."))
      return@buildList
    }
    add(note(if (p.first) "Your main phone: it signs in and uses its key on the WhatsApp page."
      else "WhatsApp on this phone backs up to Google Drive on its own. Suslik imports it with the account and key below."))

    add(header("Google account"))
    if (p.first) {
      card(valued(0, R.drawable.baseline_account_circle_24, p.email.ifEmpty { "Not set yet" }, "the backup's Google account"))
    } else {
      val same = !(own ?: p.ownEmail)
      val main = conn?.phones?.firstOrNull { it.first }?.email.orEmpty()
      val rows = mutableListOf(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikWaPhoneSame,
        R.drawable.baseline_account_circle_24, "Same as main phone", false).setStringValue(main.ifEmpty { "the main phone's account" }))
      if (!same) {
        if (email.stringValue.isEmpty() && p.ownEmail) email.setStringValue(p.email)
        rows.add(email)
        rows.add(action(R.id.btn_suslikWaPhoneSave, R.drawable.baseline_check_24, if (saving) "Saving…" else "Save the account"))
      }
      card(*rows.toTypedArray())
      add(note("The account WhatsApp on this phone backs up to: WhatsApp ▸ Settings ▸ Chats ▸ Chat backup ▸ Google Account."))

      add(header("Sign-in"))
      val l = login?.takeIf { it.isRunning }
      when {
        l != null && l.state == "open_url" -> card(
          multi(0, R.drawable.baseline_schedule_24, "Waiting for you", l.message.ifEmpty { "Finish the sign-in on the page that opened." }),
          action(R.id.btn_suslikWaPhoneOpen, R.drawable.baseline_open_in_browser_24, "Open Google's sign-in again"),
          action(R.id.btn_suslikWaPhoneCancel, R.drawable.baseline_cancel_24, "Cancel the sign-in", red = true))
        l != null -> card(
          multi(0, R.drawable.baseline_sync_24, if (l.state == "starting") "Starting" else "Waiting", l.message.ifEmpty { "A moment…" }),
          action(R.id.btn_suslikWaPhoneCancel, R.drawable.baseline_cancel_24, "Cancel the sign-in", red = true))
        else -> card(
          valued(R.id.btn_suslikWaPhoneStatus, if (p.signedIn) R.drawable.baseline_check_circle_24 else R.drawable.baseline_error_24,
            if (p.signedIn) "Signed in" else "Not signed in", p.email.ifEmpty { "No account yet" }),
          action(R.id.btn_suslikWaPhoneSignIn, R.drawable.baseline_lock_24, if (p.signedIn) "Sign in again…" else "Sign in…"))
      }
      add(note("Google's sign-in opens here in the app, in a window that keeps nothing: what it gives goes to your server once and is wiped."))
    }

    add(header("App"))
    card(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikWaPhoneBusiness, R.drawable.baseline_work_24,
      "WhatsApp Business", false).setStringValue("Uses the WhatsApp Business app"))

    if (!p.first && p.key.isNotEmpty()) {
      add(header("Backup key"))
      card(valued(R.id.btn_suslikWaPhoneKey, R.drawable.baseline_vpn_key_24, keyLabel(p), when {
        p.ownKey -> "Set"
        p.keySet -> "Not set · the main phone's key is tried"
        else -> "Not set yet"
      }).setData(p.key).apply { if (!p.keySet) setTextColorId(ColorId.textNegative) })
      add(note("The 64-character key this phone's WhatsApp shows: Settings ▸ Chats ▸ Chat backup ▸ End-to-end encrypted backup."))
    }
  }

  /**
   * The key's name in Settings ▸ Secrets ("WhatsApp backup key (+0042)"), never one that shows the whole number (an
   * older Secrets catalog has no label for it, and the name made from the variable would).
   */
  private fun keyLabel(p: Connect.Phone): String = keyName(p.key).takeIf { !it.contains(p.number) }
    ?: "WhatsApp backup key (+${p.last4})"

  private fun MutableList<ListItem>.card(vararg rows: ListItem) = addCard(rows.toList())

  /** After the page's own bind (its tile cleared, its value line). */
  fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    val p = phone() ?: return
    when (item.id) {
      R.id.btn_suslikWaPhoneSame -> view.toggler.setRadioEnabled(!(own ?: p.ownEmail), isUpdate)
      R.id.btn_suslikWaPhoneBusiness -> view.toggler.setRadioEnabled(business ?: p.business, isUpdate)
      R.id.btn_suslikWaPhoneStatus -> view.setDataColorId(0)
      R.id.btn_suslikWaPhoneKey -> view.setDataColorId(if (p.keySet) 0 else ColorId.textNegative)
    }
  }

  fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    if (item.id == R.id.edit_suslikWaPhoneEmail) edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
  }

  // ---------------------------------------------------------------- actions

  fun onClick(v: View) {
    val p = phone() ?: return
    when (v.id) {
      R.id.btn_suslikWaPhoneSame -> {
        val same = !(own ?: p.ownEmail)
        if (same) { own = true; show() } // its own account: typed, then saved
        else { own = false; save(p, email = "") }
      }
      R.id.btn_suslikWaPhoneSave -> {
        val typed = email.stringValue.trim()
        if (!Connect.emailOk(typed)) return UI.showToast("Enter the Google account's email address.", Toast.LENGTH_LONG)
        save(p, email = typed)
      }
      R.id.btn_suslikWaPhoneBusiness -> {
        val to = !(business ?: p.business)
        business = to
        refresh(R.id.btn_suslikWaPhoneBusiness)
        save(p, business = to)
      }
      R.id.btn_suslikWaPhoneSignIn -> signIn(p)
      R.id.btn_suslikWaPhoneOpen -> login?.url?.takeIf { it.isNotEmpty() }?.let { openLink(it) }
      R.id.btn_suslikWaPhoneCancel -> cancel()
      R.id.btn_suslikWaPhoneKey -> navigateTo(SusSecretKeyController(context(), tdlib, p.key))
    }
  }

  /** POST …/whatsapp/phone: its own account ("" = the main phone's) or its Business switch; the answer is every phone. */
  private fun save(p: Connect.Phone, email: String? = null, business: Boolean? = null) {
    saving = true
    show()
    SusConnect.call("POST", Connect.WHATSAPP_PHONE, Connect.phoneBody(p.number, email, business)) { r ->
      if (isDestroyed) return@call
      saving = false
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect whatsapp phone saved: ok=${r.ok()} ${r.problem?.code ?: ""}")
      if (!r.ok()) failed(r)
      else UI.showToast(if (business != null) "Saved. Used from the next import." else "Saved. Sign in to the account if it asks.", Toast.LENGTH_SHORT)
      this.business = null
      own = null
      loadAll()
    }
  }

  /** This phone's Google sign-in: the main phone's in-app view, for this number (its own account, or the main one's). */
  private fun signIn(p: Connect.Phone) {
    val typed = email.stringValue.trim().takeIf { own == true && Connect.emailOk(it) }
    SusConnect.call("POST", "${Connect.BASE}/whatsapp/login", Connect.phoneLoginBody(p.number, typed)) { r ->
      if (isDestroyed) return@call
      val l = if (r.ok()) Connect.login(r.json()) else null
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect whatsapp phone login: ${l?.state ?: r.problem?.code}")
      if (l == null) {
        // needs_keys: this phone's key (or the shared one) first; its page opens.
        if (r.problem?.code == "needs_keys") navigateTo(SusSecretKeyController(context(), tdlib, p.key.ifEmpty { SusConnectionController.WHATSAPP_KEY }))
        else failed(r)
        return@call
      }
      setLogin(l)
      if (l.state == "open_url" && l.url.isNotEmpty()) openLink(l.url)
    }
  }

  private fun openLink(url: String) {
    if (!Connect.openable(url)) return
    if (SusDemo.isActive) {
      android.util.Log.i("Suslik", "connect browser ${Uri.parse(url).host}${Uri.parse(url).path}")
      sendToken("demo-oauth-token")
      return
    }
    navigateTo(SusGoogleWebSignIn(context(), tdlib).apply { setArguments(SusGoogleWebSignIn.Args.google(url) { t -> sendToken(t) }) })
  }

  /** The Google cookie the in-app sign-in found: to the server, once. */
  private fun sendToken(value: String) {
    if (isDestroyed) return
    SusConnect.call("POST", "${Connect.BASE}/whatsapp/token", JSONObject().put("token", value)) { r ->
      if (isDestroyed) return@call
      val l = if (r.ok()) Connect.login(r.json()) else null
      if (l == null) { failed(r); loadAll() } else setLogin(l)
    }
  }

  private fun cancel() = SusConnect.call("DELETE", "${Connect.BASE}/whatsapp/login", null) { r ->
    if (isDestroyed) return@call
    login = null
    Connect.login(r.json())?.let { setLogin(it) } ?: loadAll()
  }

  /** suslik://settings/demo-connect-fill on this page: its own account typed in. */
  fun fillDemo(): Boolean {
    own = true
    show()
    setField(email, "adrian.shop@example.com")
    return true
  }
}

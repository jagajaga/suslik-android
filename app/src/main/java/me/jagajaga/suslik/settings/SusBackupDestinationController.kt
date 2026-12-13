/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.content.Context
import android.text.InputType
import android.view.View
import me.jagajaga.suslik.connect.ROW_OFFLINE
import me.jagajaga.suslik.connect.SusConnect
import me.jagajaga.suslik.connect.SusConnectPage
import me.jagajaga.suslik.core.BackupDestination
import me.jagajaga.suslik.core.BackupDestination.Choice
import me.jagajaga.suslik.core.Extensions
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.secure.SusSecrets
import me.jagajaga.suslik.secure.SusSecretsPage
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.bindCheckRow
import me.jagajaga.suslik.secure.checkRow
import me.jagajaga.suslik.secure.multi
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.secure.valued
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.widget.MaterialEditTextGroup

/**
 * Where backups go (core BackupDestination: the same form and words on Mac and iPhone), the one form the Backups page
 * opens for "Change where backups go" and "Set up backups": Hetzner Object Storage, DigitalOcean Spaces or another
 * S3-compatible storage, its location or endpoint, the two keys, then Check and save: the signed change
 * backup.destination, confirmed on this phone as every signed change. The secret key is a secret field (blanked when
 * sent, forgotten in the background); only its hash is signed and the key itself goes beside the payload. The server
 * writes, reads and deletes a test file before it changes anything; its refusal is shown under the button as it says it.
 */
// feature: settings.backups.destination
class SusBackupDestinationController(context: Context, tdlib: Tdlib, private val setUp: Boolean) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikBackupDestination
  override fun getName(): CharSequence = if (setUp) BackupDestination.TITLE_SET_UP else BackupDestination.TITLE
  override fun screenName(): String = "backup-destination-" + choice.provider

  companion object {
    /** The form for [b]'s destination: it starts at the storage and place backups go to now. */
    fun open(host: ViewController<*>, b: Extensions.BackupSummary?) = host.navigateTo(of(host, b))

    fun of(host: ViewController<*>, b: Extensions.BackupSummary?): SusBackupDestinationController {
      val c = SusBackupDestinationController(host.context(), host.tdlib(), b != null && b.destinationSaid && b.destination == null)
      BackupDestination.startOf(b?.destination)?.let { s ->
        c.choice = s.choice
        s.place?.let { c.places[s.choice] = it }
      }
      return c
    }
  }

  private var choice = Choice.HETZNER
  private val places = mutableMapOf(Choice.HETZNER to BackupDestination.HETZNER_PLACES[0], Choice.DIGITALOCEAN to BackupDestination.DIGITALOCEAN_PLACES[0])
  /** A hosted storage: he names a bucket he has (else Suslik makes one). */
  private var ownBucket = false

  private fun field(id: Int, hint: String, max: Int) = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, id, 0, hint)
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(max)))

  private val endpoint = field(R.id.edit_suslikBackupDestEndpoint, "Endpoint, e.g. s3.example.com", 300)
  private val endpointCheck = checkRow(R.id.btn_suslikBackupDestEndpointCheck)
  private val bucket = field(R.id.edit_suslikBackupDestBucket, "Bucket", 63)
  private val accessKey = field(R.id.edit_suslikBackupDestAccess, "Access key", 256)
  private val secretKey = secretRow(R.id.edit_suslikBackupDestSecret, "Secret key", 512)

  private var checking = false
  /** What stopped it, under the button: the server's message as it says it, or what the form found first. */
  private var failure: String? = null
  /** The change sent, while its answer is still on its way (followed by SusSecrets). */
  private var pending: String? = null

  override fun reload() {
    // Nothing to load: the page is a form. Whether the server is in reach (Check and save says so when it is not).
    SusConnect.load(context()) { o, p ->
      if (isDestroyed) return@load
      val was = unreachable
      noteReach(if (o == null) p else null)
      if (was != unreachable) rebuild()
    }
  }

  private fun place(): BackupDestination.Place = places.getValue(choice)

  private fun placeTitle() = if (choice == Choice.HETZNER) "Location" else "Region"

  private fun endpointText(): String {
    val t = endpoint.stringValue.orEmpty().trim()
    return when {
      t.isEmpty() -> "A host name like s3.example.com"
      else -> BackupDestination.endpoint(t) ?: "Not yet: a host name, without http://, a port or a path"
    }
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    if (unreachable != null) add(note(ROW_OFFLINE).setTextColorId(ColorId.textNegative))
    addHeader("Storage")
    addCard(Choice.values().map { c ->
      ListItem(ListItem.TYPE_RADIO_OPTION, radioId(c), 0, c.title, R.id.btn_suslikBackupDestChoice, c == choice)
    })
    if (choice.hosted()) {
      add(note(BackupDestination.price(choice)))
      addCard(listOf(valued(R.id.btn_suslikBackupDestPlace, R.drawable.baseline_location_on_24, placeTitle(), place().label())))
      add(note("Backups go to " + BackupDestination.endpointOf(choice, place().code) + "."))
    } else {
      addHeader("Endpoint and bucket")
      endpointCheck.setStringValue(endpointText())
      addCard(listOf(endpoint, endpointCheck, bucket))
    }
    addHeader("Keys")
    if (choice.hosted()) {
      val u = android.net.Uri.parse(BackupDestination.link(choice))
      addCard(listOf(valued(R.id.btn_suslikBackupDestOpen, R.drawable.baseline_open_in_browser_24, BackupDestination.linkTitle(choice),
        u.host.orEmpty() + u.path.orEmpty())))
      add(note(BackupDestination.help(choice)))
    }
    addCard(listOf(accessKey, secretKey))
    add(note("The secret key is sent to your server once, never shown again and never given to the assistant."))
    if (choice.hosted()) {
      addCard(listOfNotNull(ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_suslikBackupDestOwnBucket, 0, BackupDestination.OWN_BUCKET, false),
        bucket.takeIf { ownBucket }))
      if (!ownBucket) add(note(BackupDestination.OWN_BUCKET_OFF))
    }
    addCard(listOf(if (checking) multi(R.id.btn_suslikBackupDestStatus, R.drawable.baseline_sync_24, BackupDestination.SAVE, BackupDestination.CHECKING)
      else action(R.id.btn_suslikBackupDestSave, R.drawable.baseline_cloud_done_24, BackupDestination.SAVE)))
    failure?.let { addNote(it, ColorId.textNegative) }
    add(note(BackupDestination.FOOTNOTE))
  }

  private fun radioId(c: Choice) = when (c) {
    Choice.HETZNER -> R.id.btn_suslikBackupDestHetzner
    Choice.DIGITALOCEAN -> R.id.btn_suslikBackupDestDigitalOcean
    Choice.OTHER -> R.id.btn_suslikBackupDestOther
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setDrawModifier(null)
    view.setSuslikIconTile(0)
    when (item.id) {
      endpointCheck.id -> {
        val t = endpoint.stringValue.orEmpty().trim()
        bindCheckRow(view, endpointText(), if (t.isNotEmpty() && BackupDestination.endpoint(t) == null) ColorId.textNegative else 0)
        return
      }
      R.id.btn_suslikBackupDestOwnBucket -> {
        view.toggler.setRadioEnabled(ownBucket, isUpdate)
        return
      }
    }
    view.setDataColorId(0)
    super.bind(item, view, isUpdate)
  }

  override fun onText(id: Int, item: ListItem, text: String) {
    super.onText(id, item, text)
    if (id == endpoint.id) getRecyclerView().post { if (ready) refresh(endpointCheck.id) }
  }

  override fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    super.editRow(item, edit)
    // what he pastes is not learned, suggested or saved by the keyboard; the access key stays readable to check it (plain
    // text, not a visible password, which a keyboard draws in monospace)
    when (item.id) {
      R.id.edit_suslikBackupDestEndpoint -> SusSecretsPage.secretField(edit.editText, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
      R.id.edit_suslikBackupDestBucket, R.id.edit_suslikBackupDestAccess ->
        SusSecretsPage.secretField(edit.editText, InputType.TYPE_CLASS_TEXT)
    }
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikBackupDestHetzner, R.id.btn_suslikBackupDestDigitalOcean, R.id.btn_suslikBackupDestOther -> {
        if (checking) return
        adapter.processToggle(v)
        pick(Choice.values().first { radioId(it) == v.id })
      }
      R.id.btn_suslikBackupDestPlace -> {
        val list = BackupDestination.places(choice)
        if (checking) return
        pickOne(placeTitle(), list.map { it.label() }, list.indexOf(place())) { i ->
          places[choice] = list[i]
          rebuild()
        }
      }
      R.id.btn_suslikBackupDestOpen -> openBrowser(BackupDestination.link(choice))
      R.id.btn_suslikBackupDestOwnBucket -> {
        ownBucket = adapter.toggleView(v)
        rebuild()
      }
      R.id.btn_suslikBackupDestSave -> save()
    }
  }

  private fun pick(c: Choice) {
    choice = c
    failure = null
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect screen: " + screenName())
    rebuild()
  }

  /** Check and save: the form's own check first, then the signed change with the secret key taken (and blanked) now. */
  private fun save() {
    if (checking) return
    if (unreachable != null) return explainOffline()
    val ep = if (choice.hosted()) BackupDestination.endpointOf(choice, place().code) else endpoint.stringValue.orEmpty()
    val bk = if (choice.hosted() && !ownBucket) "" else bucket.stringValue.orEmpty()
    val ak = accessKey.stringValue.orEmpty()
    BackupDestination.problem(choice, ep, bk, ak, draft.peek(fieldName(secretKey)))?.let {
      failure = it
      if (SusDemo.isActive) android.util.Log.i("Suslik", "backups destination form refused")
      return rebuild()
    }
    val secret = takeTyped(secretKey)[secretKey].orEmpty().trim()
    val args = BackupDestination.args(ep, bk, ak, secret)
    checking = true
    failure = null
    rebuild()
    if (SusDemo.isActive) android.util.Log.i("Suslik", "backups destination send ${choice.provider}")
    SusSecrets.send(this, BackupDestination.OP, args, if (setUp) BackupDestination.TITLE_SET_UP else BackupDestination.CHANGE, secret = secret) { change ->
      if (isDestroyed) return@send
      when {
        change == null -> { // not sent, or refused before the server checked it (already said)
          checking = false
          rebuild()
        }
        !change.settled() -> { pending = change.id }
        else -> answered(change)
      }
    }
  }

  /** The server's answer: taken (its sentence was shown; the Backups page shows the first backup running), or why not. */
  private fun answered(c: Secrets.Change) {
    checking = false
    pending = null
    if (SusDemo.isActive) android.util.Log.i("Suslik", "backups destination answer " + if (c.ok()) "ok" else c.code.ifEmpty { "refused" })
    if (c.ok()) {
      navigateBack()
      return
    }
    failure = c.message.ifEmpty { "Your server didn't take it." }
    rebuild()
  }

  override fun onApplyChanged() {
    val id = pending
    val f = SusSecrets.followed
    if (id != null && f != null && f.id == id) {
      if (f.change.settled()) return answered(f.change)
      // the server never said: stop waiting, say so
      SusSecrets.followedLine()?.takeIf { it.second }?.let { (line, _) ->
        checking = false
        pending = null
        failure = line
      }
    }
    rebuild()
  }

  // ---------------------------------------------------------------- the demo's captures

  /**
   * suslik://settings/demo-backups-dest-…: hetzner, digitalocean, other (that choice), checking (Another storage filled
   * in, as it looks while the server checks), fill and fill-wrong (Another storage filled in with test values, the
   * access key "wrong" for the demo's refusal; adb typing drops characters). Every tap after that is a real one.
   */
  fun demo(step: String): Boolean {
    if (!SusDemo.isActive) return false
    when (step) {
      "hetzner" -> pick(Choice.HETZNER)
      "digitalocean" -> pick(Choice.DIGITALOCEAN)
      "other" -> pick(Choice.OTHER)
      "fill", "fill-wrong", "checking" -> {
        pick(Choice.OTHER)
        setField(endpoint, "https://s3.storage.example/")
        setField(bucket, "demo-backups")
        setField(accessKey, if (step == "fill-wrong") "wrong" else "AKdemo00000001")
        fillTyped(secretKey, "demo-secret-key-0001")
        if (step == "checking") checking = true
        rebuild()
        if (ready) getRecyclerView().post { if (ready) refresh(endpointCheck.id) }
      }
      else -> return false
    }
    return true
  }
}

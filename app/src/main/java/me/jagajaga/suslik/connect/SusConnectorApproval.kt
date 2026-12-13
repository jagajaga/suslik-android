/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.Addons
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.When
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.secure.SusSecrets
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.header
import me.jagajaga.suslik.secure.moment
import me.jagajaga.suslik.secure.multi
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.secure.plain
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.ui.SusMonoViewer
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/**
 * A connector the assistant proposed, for his approval (docs/API.md "Connector framework"; suslik://connector-proposal/<id>,
 * the Inbox item "Approve the … connector?", Your connectors' "Waiting for your approval" row). What it does, in the
 * server's own words built from the definition (never text the assistant wrote): what it fetches, from which domains,
 * how often, what it stores, what it needs, whether it has a script. Its token, when it needs one, in a secure field
 * here (never in the chat). The raw definition (and script) one tap away. Approve is the signed change
 * connector.approve {id, digest, secret?}, confirmed as Secrets' changes are: the server activates only the proposal
 * he read (the digest), and the assistant has no way to approve. Reject deletes the proposal.
 *
 * An add-on's proposal (the sheet carries `addon`, docs/API.md "AddonSheet"): what changes (an update) first, then what
 * it reads and writes, when it runs, what it may reach and which keys it gets, what it can't do, what the server checked
 * (its tests and a trial on sample data), its code (an update: the lines that changed) and the sample data one tap
 * away. Approve waits until the checks passed; while the server checks, the sheet asks again every 3 s (2 min at most).
 */
// feature: connect.proposals
class SusConnectorApprovalController(context: Context, tdlib: Tdlib, private val pid: String) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikConnectorApproval
  override fun getName(): CharSequence = proposal?.let { p -> if (p.addon != null) "Approve the ${p.title} add-on?" else p.title } ?: "Approve a connector"
  override fun screenName(): String = "connector-proposal-$pid"

  private var proposal: Connect.Proposal? = null
  /** Why it cannot be shown (the server's sentence: approved, rejected, expired), or null. */
  private var problem: String? = null
  private var sending = false
  /** The token it needs (null when it needs none): a secret row, taken and blanked when he approves. */
  private var tokenRow: ListItem? = null
  /** An add-on being checked: since when the sheet asks again (ms; 0 when it is not checking). */
  private var checkingSince = 0L
  private val main = android.os.Handler(android.os.Looper.getMainLooper())
  private val recheck = Runnable { if (!isDestroyed) reload() }

  override fun destroy() {
    main.removeCallbacks(recheck)
    super.destroy()
  }

  /** While the server checks an add-on: ask again in 3 s, for 2 minutes at most. */
  private fun followCheck(p: Connect.Proposal?) {
    main.removeCallbacks(recheck)
    if (p?.addon?.checking() != true) {
      checkingSince = 0L
      return
    }
    val now = System.currentTimeMillis()
    if (checkingSince == 0L) checkingSince = now
    if (now - checkingSince < Addons.POLL_FOR_MS) main.postDelayed(recheck, Addons.POLL_MS)
  }

  override fun reload() {
    if (sending) return
    SusConnect.call("GET", Connect.proposalPath(pid), null, SusConnect.READ_SECONDS) { r ->
      if (isDestroyed) return@call
      val p = if (r.ok()) Connect.proposal(r.json()) else null
      noteReach(if (p == null) r.problem else null)
      if (p != null) {
        // Another proposal under the same id (the assistant changed it): what he typed goes with the old one.
        if (proposal?.digest != p.digest) forgetTyped()
        proposal = p
        problem = null
        val need = p.summary.token()
        if (need != null && tokenRow == null) tokenRow = secretRow(R.id.edit_suslikApprovalToken, need.label, 4096)
        if (need == null) tokenRow = null
      } else if (unreachable == null) {
        problem = r.problem?.message?.ifEmpty { null } ?: "This proposal cannot be shown."
      }
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect proposal $pid: " + (p?.let { "state=${it.state} fetches=${it.summary.fetches.size} " +
        "domains=${it.summary.domains.joinToString(",")} token=${it.summary.token() != null} script=${it.summary.scriptLines}" } ?: "problem=${r.problem?.code}"))
      headerView?.updateTextTitle(id, getName())
      followCheck(p)
      render(listOf(proposal?.digest, proposal?.addon?.proof?.state, problem, unreachable, sending).joinToString("|"))
    }
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val p = proposal
    if (p == null) {
      add(note(problem ?: unreachable?.let { ROW_OFFLINE } ?: "Loading…").apply { if (problem != null) setTextColorId(ColorId.textNegative) })
      if (unreachable != null) addCard(listOf(action(R.id.btn_suslikConnectRetry, R.drawable.baseline_refresh_24, "Try again")))
      return@buildList
    }
    add(note(when {
      p.addon != null && p.isUpdate() -> "A change to your add-on ${p.title}, written in chat. What runs now stays as it is until you approve."
      p.addon != null -> "The assistant wrote this add-on in chat. Your server checked it and wrote this summary: read it before you approve."
      p.isUpdate() -> "The assistant proposes an update to ${p.title}. What runs now stays as it is until you approve."
      else -> "The assistant proposes a new connector. Your server wrote this summary from its definition: read it before you approve."
    }))
    if (unreachable != null) add(note(ROW_OFFLINE).setTextColorId(ColorId.textNegative))
    p.addon?.let { a ->
      addAddon(p, a)
      return@buildList
    }
    // The server's summary, one row per part, in its order (a part it does not send is left out).
    val s = p.summary
    val rows = listOfNotNull(
      s.fetches.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_cloud_download_24, "Fetches", it) },
      s.domains.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_public_24, "From", it) },
      s.every.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_schedule_24, "How often", listOf(it)) },
      s.stores.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_storage_24, "Stores", it) },
      s.needs.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_vpn_key_24, "Needs", it.map { n -> n.label }) },
      part(R.drawable.baseline_code_24, "Script", listOf(if (s.scriptLines < 0) "None: only its definition runs"
        else "Includes a ${s.scriptLines}-line script; it runs only in the sandbox")))
    add(header("What it does"))
    addCard(rows)
    tokenRow?.let { row ->
      add(header("Your token"))
      addCard(listOf(row))
      add(note("Sent to your server once with your approval; never shown to the assistant, kept on this phone or shown again."))
    }
    addCard(listOfNotNull(
      action(R.id.btn_suslikApprovalDefinition, R.drawable.baseline_code_24, "View definition"),
      p.transform.takeIf { it.isNotEmpty() }?.let { action(R.id.btn_suslikApprovalScript, R.drawable.baseline_description_24, "View script") }))
    addCard(listOf(
      action(R.id.btn_suslikApprovalApprove, R.drawable.baseline_check_circle_24, if (sending) "Approving…" else "Approve"),
      action(R.id.btn_suslikApprovalReject, R.drawable.baseline_cancel_24, "Reject", red = true)))
    add(note(listOfNotNull(
      p.at.takeIf { it > 0 }?.let { "Proposed " + moment(context(), it) + "." },
      "Approving is a signed change, confirmed on this phone as for Secrets; the assistant cannot approve it. Nothing goes into memory until you turn that on."
    ).joinToString(" ")))
  }

  /**
   * An add-on's sheet: What changes (an update) → Reads → Writes → When → Can reach → Keys (its token field) → Can't →
   * Checked → Code → Sample data the trial used → Approve / Reject, and the note.
   */
  private fun MutableList<ListItem>.addAddon(p: Connect.Proposal, a: Addons.Sheet) {
    if (a.changes.isNotEmpty()) {
      add(header("What changes"))
      addCard(listOf(part(R.drawable.baseline_swap_horiz_24, "What changes", a.changes)))
    }
    add(header("What it does"))
    addCard(listOfNotNull(
      a.reads.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_description_24, "Reads", it) },
      a.writes.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_edit_24, "Writes", it) },
      Addons.whenWords(a, When.local()).takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_schedule_24, "When", listOf(it)) },
      a.reach.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_public_24, "Can reach", it) },
      a.gets.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_vpn_key_24, "Keys", it) }))
    tokenRow?.let { row ->
      add(header("Your token"))
      addCard(listOf(row))
      add(note("Sent to your server once with your approval; never shown to the assistant, kept on this phone or shown again."))
    }
    add(note(a.cantLine()))
    add(header("Checked"))
    addCard(when {
      a.proof == null && a.isRecipe() -> listOf(multi(R.id.btn_suslikApprovalChecked, R.drawable.baseline_check_circle_24, "Checked",
        "Suslik's own ${a.recipe} recipe runs it (no code of the assistant's)"))
      a.proof == null -> listOf(multi(R.id.btn_suslikApprovalChecked, R.drawable.baseline_info_24, "Checked", "Nothing was checked yet."))
      a.checking() -> listOf(multi(R.id.btn_suslikApprovalChecked, R.drawable.baseline_sync_24, "Checked", Addons.CHECKING))
      a.failed() -> listOf(multi(R.id.btn_suslikApprovalChecked, R.drawable.baseline_error_24, "Checked", a.failure().joinToString("\n"), red = true))
      else -> a.checked().mapIndexed { i, line -> multi(R.id.btn_suslikApprovalChecked, R.drawable.baseline_check_circle_24, if (i == 0) "Tests" else "Trial run", line) } +
        listOfNotNull(a.files().takeIf { it.isNotEmpty() }?.let { files ->
          val paths = files.filter { !it.startsWith("and ") }.joinToString("\n")
          multi(R.id.btn_suslikApprovalChecked, R.drawable.baseline_folder_24, "Notes the trial wrote", files.joinToString("\n"), code = paths.length)
        })
    })
    addCard(listOfNotNull(
      a.code.takeIf { it.isNotEmpty() && !a.isRecipe() }?.let {
        action(R.id.btn_suslikApprovalCode, R.drawable.baseline_code_24, if (a.previousCode.isNotEmpty()) "View the changes to its code" else "View its code")
      },
      a.samples.takeIf { it.isNotEmpty() }?.let { action(R.id.btn_suslikApprovalSamples, R.drawable.baseline_insert_drive_file_24, "Sample data the trial used") }))
    addCard(listOf(
      if (a.approvable()) action(R.id.btn_suslikApprovalApprove, R.drawable.baseline_check_circle_24, if (sending) "Approving…" else "Approve")
      else plain(R.id.btn_suslikApprovalApprove, R.drawable.baseline_check_circle_24, "Approve").setTextColorId(ColorId.textLight),
      action(R.id.btn_suslikApprovalReject, R.drawable.baseline_cancel_24, "Reject", red = true)))
    add(note(listOfNotNull(
      p.at.takeIf { it > 0 }?.let { "Proposed " + moment(context(), it) + "." },
      if (a.approvable()) "Approving is a signed change, confirmed on this phone as for Secrets; the assistant cannot approve it."
      else "You can approve it once its checks pass."
    ).joinToString(" ")))
  }

  /** The code he reads: an update's changed lines (- removed, + added), else the code itself. */
  private fun codeText(a: Addons.Sheet): String =
    if (a.previousCode.isNotEmpty()) Addons.diff(a.previousCode, a.code).joinToString("\n") else a.code

  /** One part of the summary: its lines (wrapped, never cut), its name small under them. */
  private fun part(icon: Int, name: String, lines: List<String>): ListItem = multi(R.id.btn_suslikApprovalRow, icon, name, lines.joinToString("\n") { Connect.keepHosts(it) })

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setDrawModifier(null)
    view.setSuslikIconTile(if (item.id == R.id.btn_suslikApprovalRow) OWN_TILE else 0)
    view.setDataColorId(0)
    super.bind(item, view, isUpdate)
  }

  override fun onClick(v: View) {
    val p = proposal
    when (v.id) {
      R.id.btn_suslikConnectRetry -> reload()
      R.id.btn_suslikApprovalDefinition -> p?.let { navigateTo(SusMonoViewer(context(), tdlib, "code", Connect.pretty(it.definition))) }
      R.id.btn_suslikApprovalScript -> p?.let { navigateTo(SusMonoViewer(context(), tdlib, "code", it.transform)) }
      R.id.btn_suslikApprovalCode -> p?.addon?.let { navigateTo(SusMonoViewer(context(), tdlib, "code", codeText(it))) }
      R.id.btn_suslikApprovalSamples -> p?.addon?.let { a ->
        navigateTo(SusMonoViewer(context(), tdlib, "code", a.samples.entries.joinToString("\n\n") { (name, text) -> "# " + name + "\n" + text }))
      }
      R.id.btn_suslikApprovalApprove -> p?.let { approve(it) }
      R.id.btn_suslikApprovalReject -> p?.let { reject(it) }
    }
  }

  /** Approve: the signed connector.approve with the digest of what he read and, when it needs one, the token, taken (and blanked) now. */
  private fun approve(p: Connect.Proposal) {
    if (sending) return
    if (unreachable != null) return explainOffline()
    // an add-on only once its checks passed (the server answers 409 not_proven before)
    if (p.addon?.approvable() == false) return UI.showToast(if (p.addon.checking()) Addons.CHECKING else "You can approve it once its checks pass.", Toast.LENGTH_LONG)
    val row = tokenRow
    if (row != null && draft.peek(fieldName(row)).isBlank()) {
      return UI.showToast("Paste the token it needs first.", Toast.LENGTH_LONG)
    }
    // the token is taken (and blanked) now; its hash is signed, the token itself goes beside the signed payload
    val token = if (row != null) takeTyped(row)[row].orEmpty().trim() else null
    val args = Secrets.approveArgs(p.id, p.digest, token)
    sending = true
    rebuild()
    SusSecrets.send(this, "connector.approve", args, "Approve the ${p.title} " + (if (p.isAddon()) "add-on" else "connector"), secret = token) { change ->
      sending = false
      if (isDestroyed) return@send
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect proposal $pid approve ok=${change?.ok()}")
      if (change?.ok() == true) navigateBack() else { rebuild(); reload() }
    }
  }

  /** Reject: the proposal is deleted (unsigned: it only takes something away), behind a question. */
  private fun reject(p: Connect.Proposal) {
    if (unreachable != null) return explainOffline()
    confirm("Reject ${p.title}? The proposal is deleted; the assistant can propose it again.",
      "Reject", R.drawable.baseline_cancel_24) {
      SusConnect.call("DELETE", Connect.proposalPath(p.id), null) { r ->
        if (isDestroyed) return@call
        if (SusDemo.isActive) android.util.Log.i("Suslik", "connect proposal $pid reject ok=${r.ok()}")
        if (r.ok()) {
          UI.showToast("Rejected.", Toast.LENGTH_SHORT)
          navigateBack()
        } else failed(r)
      }
    }
  }
}

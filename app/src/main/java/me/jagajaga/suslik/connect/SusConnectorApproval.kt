/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.secure.SusSecrets
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.header
import me.jagajaga.suslik.secure.moment
import me.jagajaga.suslik.secure.multi
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.tr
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
 */
// feature: connect.list
class SusConnectorApprovalController(context: Context, tdlib: Tdlib, private val pid: String) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikConnectorApproval
  override fun getName(): CharSequence = proposal?.title ?: tr("Approve a connector", "Одобрить подключение")
  override fun screenName(): String = "connector-proposal-$pid"

  private var proposal: Connect.Proposal? = null
  /** Why it cannot be shown (the server's sentence: approved, rejected, expired), or null. */
  private var problem: String? = null
  private var sending = false
  /** The token it needs (null when it needs none): a secret row, taken and blanked when he approves. */
  private var tokenRow: ListItem? = null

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
        problem = r.problem?.message?.ifEmpty { null } ?: tr("This proposal cannot be shown.", "Это предложение нельзя показать.")
      }
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect proposal $pid: " + (p?.let { "state=${it.state} fetches=${it.summary.fetches.size} " +
        "domains=${it.summary.domains.joinToString(",")} token=${it.summary.token() != null} script=${it.summary.scriptLines}" } ?: "problem=${r.problem?.code}"))
      render(listOf(proposal?.digest, problem, unreachable, sending).joinToString("|"))
    }
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val p = proposal
    if (p == null) {
      add(note(problem ?: unreachable?.let { offlineLine() } ?: tr("Loading…", "Загрузка…")).apply { if (problem != null) setTextColorId(ColorId.textNegative) })
      if (unreachable != null) addCard(listOf(action(R.id.btn_suslikConnectRetry, R.drawable.baseline_refresh_24, tr("Try again", "Попробовать снова"))))
      return@buildList
    }
    add(note(if (p.isUpdate()) tr("The assistant proposes an update to ${p.title}. What runs now stays as it is until you approve.",
        "Ассистент предлагает обновить «${p.title}». То, что работает сейчас, не изменится, пока вы не одобрите.")
      else tr("The assistant proposes a new connector. Your server wrote this summary from its definition: read it before you approve.",
        "Ассистент предлагает новое подключение. Это описание сервер составил по его определению: прочитайте его, прежде чем одобрить.")))
    if (unreachable != null) add(note(offlineLine()).setTextColorId(ColorId.textNegative))
    // The server's summary, one row per part, in its order (a part it does not send is left out).
    val s = p.summary
    val rows = listOfNotNull(
      s.fetches.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_cloud_download_24, tr("Fetches", "Загружает"), it) },
      s.domains.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_public_24, tr("From", "Откуда"), it) },
      s.every.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_schedule_24, tr("How often", "Как часто"), listOf(it)) },
      s.stores.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_storage_24, tr("Stores", "Сохраняет"), it) },
      s.needs.takeIf { it.isNotEmpty() }?.let { part(R.drawable.baseline_vpn_key_24, tr("Needs", "Нужно"), it.map { n -> n.label }) },
      part(R.drawable.baseline_code_24, tr("Script", "Скрипт"), listOf(if (s.scriptLines < 0) tr("None: only its definition runs", "Нет: работает только определение")
        else tr("Includes a ${s.scriptLines}-line script; it runs only in the sandbox", "Есть скрипт на ${s.scriptLines} строк; он работает только в песочнице"))))
    add(header(tr("What it does", "Что оно делает")))
    addCard(rows)
    tokenRow?.let { row ->
      add(header(tr("Your token", "Ваш токен")))
      addCard(listOf(row))
      add(note(tr("Sent to your server once with your approval; never shown to the assistant, kept on this phone or shown again.",
        "Отправляется на ваш сервер один раз вместе с одобрением; не показывается ассистенту, не хранится на телефоне и больше не показывается.")))
    }
    addCard(listOfNotNull(
      action(R.id.btn_suslikApprovalDefinition, R.drawable.baseline_code_24, tr("View definition", "Показать определение")),
      p.transform.takeIf { it.isNotEmpty() }?.let { action(R.id.btn_suslikApprovalScript, R.drawable.baseline_description_24, tr("View script", "Показать скрипт")) }))
    addCard(listOf(
      action(R.id.btn_suslikApprovalApprove, R.drawable.baseline_check_circle_24, if (sending) tr("Approving…", "Одобряем…") else tr("Approve", "Одобрить")),
      action(R.id.btn_suslikApprovalReject, R.drawable.baseline_cancel_24, tr("Reject", "Отклонить"), red = true)))
    add(note(listOfNotNull(
      p.at.takeIf { it > 0 }?.let { tr("Proposed ", "Предложено: ") + moment(context(), it) + "." },
      tr("Approving is a signed change, confirmed on this phone as for Secrets; the assistant cannot approve it. Nothing goes into memory until you turn that on.",
        "Одобрение — подписанное изменение, его подтверждают на этом телефоне, как в Секретах; ассистент одобрить его не может. В память ничего не попадает, пока вы это не включите.")
    ).joinToString(" ")))
  }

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
      R.id.btn_suslikApprovalApprove -> p?.let { approve(it) }
      R.id.btn_suslikApprovalReject -> p?.let { reject(it) }
    }
  }

  /** Approve: the signed connector.approve with the digest of what he read and, when it needs one, the token, taken (and blanked) now. */
  private fun approve(p: Connect.Proposal) {
    if (sending) return
    if (unreachable != null) return explainOffline()
    val row = tokenRow
    if (row != null && draft.peek(fieldName(row)).isBlank()) {
      return UI.showToast(tr("Paste the token it needs first.", "Сначала вставьте нужный ему токен."), Toast.LENGTH_LONG)
    }
    // the token is taken (and blanked) now; its hash is signed, the token itself goes beside the signed payload
    val token = if (row != null) takeTyped(row)[row].orEmpty().trim() else null
    val args = Secrets.approveArgs(p.id, p.digest, token)
    sending = true
    rebuild()
    SusSecrets.send(this, "connector.approve", args, tr("Approve the ${p.title} connector", "Одобрить подключение «${p.title}»"), secret = token) { change ->
      sending = false
      if (isDestroyed) return@send
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect proposal $pid approve ok=${change?.ok()}")
      if (change?.ok() == true) navigateBack() else { rebuild(); reload() }
    }
  }

  /** Reject: the proposal is deleted (unsigned: it only takes something away), behind a question. */
  private fun reject(p: Connect.Proposal) {
    if (unreachable != null) return explainOffline()
    confirm(tr("Reject ${p.title}? The proposal is deleted; the assistant can propose it again.", "Отклонить «${p.title}»? Предложение будет удалено; ассистент сможет предложить его снова."),
      tr("Reject", "Отклонить"), R.drawable.baseline_cancel_24) {
      SusConnect.call("DELETE", Connect.proposalPath(p.id), null) { r ->
        if (isDestroyed) return@call
        if (SusDemo.isActive) android.util.Log.i("Suslik", "connect proposal $pid reject ok=${r.ok()}")
        if (r.ok()) {
          UI.showToast(tr("Rejected.", "Отклонено."), Toast.LENGTH_SHORT)
          navigateBack()
        } else failed(r)
      }
    }
  }
}

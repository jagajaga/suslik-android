/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.content.Context
import android.graphics.BitmapFactory
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.ui.SusMonoViewer
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem

/** What "always allow" lets the assistant do without asking, in words. */
internal fun grantText(kind: String): String {
  // the thing's name as words ("daily-backup" → "daily backup"), never an id with its punctuation
  val what = kind.substringAfter(':').replace('-', ' ').replace('_', ' ').trim()
  return when (kind.substringBefore(':')) {
    "job.run" -> "Start “$what” now"
    "restart" -> "Restart $what"
    "login" -> "Log in to $what"
    "module.set" -> "Turn the service “$what” on or off"
    "skill.set" -> "Turn the skill “$what” on or off"
    else -> "Another kind of change"
  }
}

/**
 * A waiting self-admin request as one row (its risk and time left, "The assistant asks to …"): the one look of a request
 * wherever it is listed (Self-administration, a module's page). Tapping it opens [SusRequestController], the signed card.
 */
internal fun requestRow(id: Int, p: JSONObject): ListItem {
  val icon = when {
    p.optJSONObject("purchase") != null -> R.drawable.baseline_credit_card_24
    p.optBoolean("hasDiff") -> R.drawable.baseline_code_24
    else -> R.drawable.baseline_gavel_24
  }
  return multi(id, icon, riskLine(p) + " · " + leftText(p.optLong("expires")),
    "The assistant asks to " + p.optString("sentence").ifEmpty { p.optString("verb") }, payload = p)
}

internal fun riskLine(p: JSONObject): String = p.optString("risk").ifEmpty {
  if (p.optString("tier") == "high") "High risk: read it twice" else "Low risk"
}

/**
 * Self-administration, as the web panel's page: what the assistant asks to change about itself (nothing runs without
 * him), on/off and the lock, the waiting requests, what is always allowed, and the recent history.
 */
// feature: secrets.selfadmin
class SusSelfAdminController(context: Context, tdlib: Tdlib) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecretSelfadmin
  override fun getName(): CharSequence = "Self-administration"

  override fun reload() = SusSecrets.loadSelfadmin(this) { sa ->
    if (SusDemo.isActive && sa != null) android.util.Log.i("Suslik", "secrets selfadmin: pending=${sa.optJSONArray("pending")?.length() ?: 0} locked=${sa.optBoolean("locked")} grants=${sa.optJSONArray("grants")?.length() ?: 0}")
    if (SusSecrets.overview == null) SusSecrets.loadOverview(this) { rebuild() } else rebuild()
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val sa = SusSecrets.selfadmin ?: run { add(note("Loading…")); return@buildList }
    add(note("What your assistant asks to change about itself. Nothing here runs without you."))
    if (!sa.optBoolean("published")) {
      add(note("Self-administration is not set up on this server."))
      return@buildList
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(valued(0, R.drawable.baseline_gavel_24, "Self-administration",
      if (sa.optBoolean("enabled")) "On" else "Off: your server ignores every request and decision"))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_suslikSecretLock, R.drawable.baseline_lock_24, "Locked", false))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note(if (sa.optBoolean("locked")) "Every request is refused until you unlock (that needs your confirmation)."
      else "Lock refuses every request until you unlock. Locking needs no confirmation."))

    val pending = sa.optJSONArray("pending").objects()
    add(header("Waiting for you" + if (pending.isNotEmpty()) " (${pending.size})" else ""))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    if (pending.isEmpty()) add(ListItem(ListItem.TYPE_SETTING, 0, R.drawable.baseline_check_circle_24, "Nothing is waiting for you.", false))
    pending.forEachIndexed { i, p ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(requestRow(if (i == 0) R.id.btn_suslikSecureFirst else R.id.btn_suslikSecretRequestRow, p))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))

    add(header("Always allowed"))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    val grants = sa.optJSONArray("grants").objects()
    if (grants.isEmpty()) add(ListItem(ListItem.TYPE_SETTING, 0, R.drawable.baseline_policy_24, "Nothing: every change asks you.", false))
    grants.forEachIndexed { i, g ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(valued(R.id.btn_suslikSecureGrant, R.drawable.baseline_policy_24, grantText(g.optString("kind")),
        "used ${g.optInt("uses")}× · since " + day(g.optLong("created"))).setData(g))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    if (grants.isNotEmpty()) add(note("Tap one to revoke it: the assistant asks you again next time."))

    val history = sa.optJSONArray("history")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
    if (history.isNotEmpty()) {
      add(header("Recent history"))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(multi(0, R.drawable.baseline_history_24, "newest last", history.takeLast(12).joinToString("\n")))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    add(note("Approving asks for your fingerprint, face or passcode, and the host checks it. Never give your authenticator code to the assistant."))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    if (item.id == R.id.btn_suslikSecretLock) {
      view.toggler.setRadioEnabled(SusSecrets.selfadmin?.optBoolean("locked") == true, isUpdate)
      return
    }
    super.bind(item, view, isUpdate)
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    when (v.id) {
      R.id.btn_suslikSecretLock -> {
        val lock = adapter.toggleView(v)
        if (lock) SusSecrets.send(this, "selfadmin.lock", JSONObject(), "") { reload() }
        else SusSecrets.send(this, "selfadmin.unlock", JSONObject(), "Unlock self-administration") { reload() }
      }
      R.id.btn_suslikSecureFirst, R.id.btn_suslikSecretRequestRow -> (item?.payload as? JSONObject)?.let { navigateTo(SusRequestController(context(), tdlib, it.optString("id"))) }
      R.id.btn_suslikSecureGrant -> {
        val g = item?.data as? JSONObject ?: return
        confirm("Ask me again before this: “${grantText(g.optString("kind"))}”?",
          "Revoke", R.drawable.baseline_delete_24) {
          SusSecrets.send(this, "grant.revoke", JSONObject().put("grant", g.optString("id")), "Revoke a permission") { reload() }
        }
      }
    }
  }
}

/**
 * One waiting request, as the web panel shows it: what exactly, why in the assistant's words, the code change with its
 * full diff, or the payment with the page the host saw and its screenshot; Approve once, Always allow this kind, Deny.
 */
// feature: secrets.selfadmin
class SusRequestController(context: Context, tdlib: Tdlib, private val id: String) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecretRequest
  override fun getName(): CharSequence = "Request"

  override fun reload() = SusSecrets.loadSelfadmin(this) { rebuild() }

  private fun request(): JSONObject? = SusSecrets.selfadmin?.optJSONArray("pending").objects().firstOrNull { it.optString("id") == id }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val p = request() ?: run {
      add(note(if (SusSecrets.selfadmin == null) "Loading…" else "This request is no longer waiting: it was decided, cancelled or it expired."))
      return@buildList
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(multi(0, R.drawable.baseline_gavel_24, "The assistant asks to", p.optString("sentence").ifEmpty { p.optString("verb") }))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(multi(0, R.drawable.baseline_warning_24, "Risk", riskLine(p), red = p.optString("tier") == "high"))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    val exactly = p.optString("verb") + " " + (p.opt("args")?.takeIf { it != JSONObject.NULL }?.let { Secrets.json(it) } ?: "{}")
    add(multi(0, R.drawable.baseline_code_24, "Exactly", exactly, code = exactly.length))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(valued(0, R.drawable.baseline_schedule_24, leftText(p.optLong("expires")).replaceFirstChar { it.uppercase() }, "Unanswered, it lapses then"))
    p.optString("error").takeIf { it.isNotEmpty() && it != "null" }?.let {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(multi(0, R.drawable.baseline_error_24, "Last attempt", it, red = true))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    p.optString("reason").takeIf { it.isNotEmpty() }?.let {
      add(note("Why, in the assistant's own words (not verified): “$it”"))
    }

    p.optJSONObject("summary")?.let { s ->
      add(header("The change"))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(multi(0, R.drawable.baseline_code_24, listOf(s.optString("diffstat"), s.optString("tests"), s.optString("commit")).filter { it.isNotEmpty() }.joinToString(" · "),
        s.optString("title")))
      s.optJSONObject("files")?.let { files ->
        files.keys().forEach { f ->
          add(ListItem(ListItem.TYPE_SEPARATOR))
          add(valued(0, R.drawable.baseline_assignment_24, f, files.optString(f)))
        }
      }
      s.optJSONArray("risk")?.let { r ->
        for (i in 0 until r.length()) {
          add(ListItem(ListItem.TYPE_SEPARATOR))
          add(multi(0, R.drawable.baseline_warning_24, "Risk note", r.optString(i)))
        }
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    if (p.optBoolean("hasDiff")) {
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(action(R.id.btn_suslikSecureDiff, R.drawable.baseline_code_24, "Read the full diff"))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(note("Read the full diff before you approve."))
    }

    p.optJSONObject("purchase")?.let { pu ->
      add(header("The payment"))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(multi(0, R.drawable.baseline_public_24, "Site and page the host sees", pu.optString("site") + "\n" + pu.optString("url")))
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(valued(0, R.drawable.baseline_credit_card_24, "The button it will press", "«" + pu.optString("button") + "»"))
      add(ListItem(ListItem.TYPE_SEPARATOR))
      val seen = pu.optBoolean("amountSeen")
      add(multi(0, if (seen) R.drawable.baseline_check_circle_24 else R.drawable.baseline_warning_24, "Amount printed on the page",
        if (seen) "yes" else "NO: compare with the screenshot", red = !seen))
      val amounts = pu.optJSONArray("amounts")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
      if (amounts.isNotEmpty()) {
        add(ListItem(ListItem.TYPE_SEPARATOR))
        add(multi(0, R.drawable.baseline_assignment_24, "Amounts on the page", amounts.joinToString(" · ")))
      }
      if (pu.optBoolean("hasShot")) {
        add(ListItem(ListItem.TYPE_SEPARATOR))
        add(action(R.id.btn_suslikSecretShot, R.drawable.baseline_image_24, "Show the screenshot"))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(note("Every payment asks for your confirmation; there is no “always”."))
    }

    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(action(R.id.btn_suslikSecureApprove, R.drawable.baseline_check_24, "Approve once"))
    if (p.optBoolean("canAlways")) {
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(action(R.id.btn_suslikSecretAlways, R.drawable.baseline_done_all_24, "Always allow this kind"))
    }
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(action(R.id.btn_suslikSecureDeny, R.drawable.baseline_block_24, "Deny", red = true))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(note("Approving asks for your fingerprint, face or passcode; denying does not."))
  }

  override fun onClick(v: View) {
    val p = request() ?: return
    val args = JSONObject().put("id", p.optString("id")).put("digest", p.optString("digest"))
    val what = p.optString("sentence").ifEmpty { p.optString("verb") }
    when (v.id) {
      R.id.btn_suslikSecureDiff -> SusSecrets.call("GET", p.optString("diffUrl").ifEmpty { "${Secrets.BASE}/selfadmin/$id/diff" }, null) { r ->
        if (isDestroyed) return@call
        if (!r.ok()) return@call UI.showToast(r.problem.message, Toast.LENGTH_LONG)
        val diff = r.reply.text()
        if (SusDemo.isActive) android.util.Log.i("Suslik", "secrets diff: ${diff.lines().size} lines")
        navigateTo(SusMonoViewer(context(), tdlib, "code", diff))
      }
      R.id.btn_suslikSecretShot -> navigateTo(SusShotController(context(), tdlib, p.optString("shotUrl").ifEmpty { "${Secrets.BASE}/selfadmin/$id/shot" }))
      R.id.btn_suslikSecureApprove -> SusSecrets.send(this, "approval.approve", args, "Approve: " + what) { c -> if (c?.ok() == true) navigateBack() else reload() }
      R.id.btn_suslikSecretAlways -> SusSecrets.send(this, "approval.always", args, "Always allow: " + what) { c -> if (c?.ok() == true) navigateBack() else reload() }
      R.id.btn_suslikSecureDeny -> SusSecrets.send(this, "approval.deny", args, "") { c -> if (c?.ok() == true) navigateBack() else reload() }
    }
  }
}

/** The host's screenshot of the page it is asked to pay on, whole width, scrolling down. */
// feature: secrets.selfadmin
class SusShotController(context: Context, tdlib: Tdlib, private val path: String) : SusSecretsPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikSecretShot
  override fun getName(): CharSequence = "Screenshot"

  private var bitmap: android.graphics.Bitmap? = null
  private var failed: String? = null

  override fun reload() {
    if (bitmap != null) return
    SusSecrets.call("GET", path, null) { r ->
      if (isDestroyed) return@call
      if (!r.ok()) failed = r.problem.message
      else bitmap = BitmapFactory.decodeByteArray(r.reply.bytes, 0, r.reply.bytes.size) ?: run { failed = "Not a picture."; null }
      if (SusDemo.isActive) android.util.Log.i("Suslik", "secrets shot: ${bitmap?.width ?: 0}x${bitmap?.height ?: 0}")
      rebuild()
    }
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    when {
      bitmap != null -> {
        add(ListItem(ListItem.TYPE_SHADOW_TOP))
        add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikSecretShot))
        add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
        add(note("What the host saw before paying. Compare the amount and the button with what you agreed to."))
      }
      failed != null -> add(note(failed!!))
      else -> add(note("Loading…"))
    }
  }

  override fun createRow(): View = ImageView(context()).apply {
    adjustViewBounds = true
    scaleType = ImageView.ScaleType.FIT_CENTER
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    setPadding(0, Screen.dp(4f), 0, Screen.dp(4f))
  }

  override fun bindRow(item: ListItem, view: View) {
    (view as? ImageView)?.setImageBitmap(bitmap)
  }

  override fun onClick(v: View) {}

  override fun destroy() {
    bitmap = null
    super.destroy()
  }
}

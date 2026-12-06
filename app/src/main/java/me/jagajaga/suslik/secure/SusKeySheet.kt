/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import me.jagajaga.suslik.core.BackupPage
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.settings.SusDemo
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.widget.MaterialEditTextGroup
import java.security.SecureRandom

/**
 * The sheet that shows a key once and asks it back (the backup key now; the vault key later, with its own
 * [BackupPage.KeySpec]). The key comes only from its own signed export (never from the page, the overview or a poll of
 * another change); its window is FLAG_SECURE (also in the demo: no screenshot, no screen recording, no recent-apps
 * thumbnail), its text is not selectable, not saved with the view state and marked data-sensitive for accessibility
 * services; it is never logged or toasted. Copy (the owner's choice, 5 Dec 2026) puts it on the clipboard marked
 * sensitive and clears it after a minute when it is still ours. "I've saved it" hides it and asks for three of its
 * groups, sent beside the signed confirm. Closing the sheet drops the key; an answer that comes after is thrown away.
 */
// feature: settings.backups
object SusKeySheet {
  private val random = SecureRandom()

  /** One showing of the sheet: answers for an older one, or after it closed, are dropped. */
  private class Session(val spec: BackupPage.KeySpec) {
    var alive = true
    var key: String? = null
    var exportId = ""
    var dialog: AlertDialog? = null
  }

  private var current: Session? = null

  /** Opens it for [spec] from [page]; [changed] runs when the server's state may have moved (a confirm). */
  fun open(page: ViewController<*>, spec: BackupPage.KeySpec, changed: () -> Unit) {
    current?.let { close(it) }
    val s = Session(spec)
    current = s
    SusSecrets.loadOverview(page) { o ->
      if (!s.alive || page.isDestroyed) return@loadOverview
      if (o == null || SusSecrets.thisDevice(o) < 0) return@loadOverview close(s)
      if (!SusSecrets.enrolled(o)) {
        UI.showToast("This phone isn't set up to confirm changes yet. Set it up in Settings ▸ Secrets first.", Toast.LENGTH_LONG)
        return@loadOverview close(s)
      }
      if (!SusPhoneKey.canSign(page)) {
        UI.showToast(SusPhoneKey.cannotSign(), Toast.LENGTH_LONG)
        return@loadOverview close(s)
      }
      signed(page, s, spec.exportOp, null, "Show the " + spec.title.lowercase(), "Your fingerprint, face or passcode shows the key once.") { id, r ->
        if (r == null) return@signed close(s)
        s.exportId = id
        answered(page, s, r, polls = 0, changed)
      }
    }
  }

  /** Signs [op] (args {}) right now and sends it; [then] gets the change's id and its first answer (null: not sent). */
  private fun signed(page: ViewController<*>, s: Session, op: String, secret: String?, title: String, what: String,
                     then: (String, me.jagajaga.suslik.core.SecretsClient.Result?) -> Unit) {
    val key = SusPhoneKey.publicKey()
    if (key == null) {
      if (SusPhoneKey.isUnreadable()) UI.showToast(SusPhoneKey.cannotRead(), Toast.LENGTH_LONG)
      return then("", null)
    }
    val id = Secrets.newId(random)
    val payload = Secrets.payload(id, op, JSONObject(), System.currentTimeMillis(), Secrets.newNonce(random), SusSecrets.thisDevice())
    if (SusDemo.isActive) android.util.Log.i("Suslik", "sheet op $op")
    val sign: ((String?) -> Unit) -> Unit = if (demoNoPrompt) { done -> done(SusPhoneKey.demoSign(payload)) }
      else { done -> SusPhoneKey.sign(page, title, what, payload, done) }
    sign { sig ->
      if (sig == null || !s.alive) return@sign then(id, null)
      SusSecrets.call("POST", "${Secrets.BASE}/changes", Secrets.body(payload, key, sig, secret)) { r -> then(id, if (s.alive) r else null) }
    }
  }

  /** The export's answer: the key for this very change, a refusal said in the server's fixed words, or a wait. */
  private fun answered(page: ViewController<*>, s: Session, r: me.jagajaga.suslik.core.SecretsClient.Result, polls: Int, changed: () -> Unit) {
    if (!s.alive || page.isDestroyed) return
    if (!r.ok()) {
      UI.showToast(r.problem.message, Toast.LENGTH_LONG)
      return close(s)
    }
    val j = r.json()
    val key = BackupPage.keyOf(j, s.exportId)
    if (key != null) {
      s.key = key
      return show(page, s, changed)
    }
    if (j != null && "done" == j.optString("state")) {
      UI.showToast(j.optString("message").ifEmpty { "It wasn't shown. Try again." }, Toast.LENGTH_LONG)
      return close(s)
    }
    // still waiting for the host: ask again for this change only, for a minute at most
    if (polls >= 30) {
      UI.showToast("Your server is still working on it. Try again in a minute.", Toast.LENGTH_LONG)
      return close(s)
    }
    UI.post({
      if (!s.alive) return@post
      SusSecrets.call("GET", "${Secrets.BASE}/changes/${s.exportId}", null) { next -> answered(page, s, next, polls + 1, changed) }
    }, 2_000)
  }

  private fun close(s: Session) {
    s.alive = false
    s.key = null
    s.dialog?.let { d -> s.dialog = null; runCatching { d.dismiss() } }
    if (current === s) current = null
  }

  // ---------------------------------------------------------------- the sheet

  private fun text(ctx: Context, size: Float, color: Int, mono: Boolean = false): TextView = TextView(ctx).apply {
    setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
    setTextColor(Theme.getColor(color))
    if (mono) typeface = Fonts.getRobotoMono()
    setTextIsSelectable(false)
    isSaveEnabled = false
    freezesText = false
    isLongClickable = false
  }

  /** Nothing of the key for accessibility services that are not tools for him (Android 14). */
  private fun sensitive(v: View) {
    if (Build.VERSION.SDK_INT >= 34) v.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
  }

  private fun show(page: ViewController<*>, s: Session, changed: () -> Unit) {
    val ctx = page.context()
    val key = s.key ?: return
    val content = LinearLayout(ctx).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(Screen.dp(22f), Screen.dp(18f), Screen.dp(22f), Screen.dp(4f))
      isSaveEnabled = false
    }
    sensitive(content)
    val title = text(ctx, 19f, ColorId.text).apply { text = s.spec.title; typeface = Fonts.getRobotoMedium() }
    content.addView(title)
    val intro = text(ctx, 15f, ColorId.textLight).apply { text = s.spec.intro; setLineSpacing(0f, 1.15f) }
    content.addView(intro, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = Screen.dp(8f) })
    val groups = BackupPage.groups(key)
    val wide = ctx.resources.configuration.screenWidthDp >= 600
    val grid = GridLayout(ctx).apply {
      columnCount = if (wide) 4 else 2
      isSaveEnabled = false
      importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
      contentDescription = "Your key, in ${groups.size} groups. It isn't read aloud."
    }
    sensitive(grid)
    content.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also {
      it.topMargin = Screen.dp(14f)
      it.gravity = Gravity.CENTER_HORIZONTAL
    })
    val status = text(ctx, 14f, ColorId.textNeutral).apply { visibility = View.GONE }
    content.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = Screen.dp(12f) })

    val b = AlertDialog.Builder(ctx, Theme.dialogTheme())
      .setView(content)
      .setPositiveButton("I've saved it", null)
      .setNeutralButton("Copy", null)
      .setNegativeButton(Lang.getString(R.string.Cancel)) { _, _ -> close(s) }
      .setOnCancelListener { close(s) }
    val dialog = page.showAlert(b) ?: return close(s)
    // Before the first frame with the key in it (the groups are filled in below, in this same call).
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    s.dialog = dialog
    dialog.setOnDismissListener { if (s.dialog === dialog) close(s) }
    groups.forEachIndexed { i, g ->
      val cell = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
      cell.addView(text(ctx, 12f, ColorId.textLight).apply { text = "${i + 1}"; minWidth = Screen.dp(18f); gravity = Gravity.END })
      cell.addView(text(ctx, 18f, ColorId.text, mono = true).apply { text = g; setPadding(Screen.dp(8f), 0, 0, 0); sensitive(this) })
      grid.addView(cell, GridLayout.LayoutParams().apply { setMargins(Screen.dp(6f), Screen.dp(5f), Screen.dp(14f), Screen.dp(5f)) })
    }
    dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setOnClickListener {
      val k = s.key ?: return@setOnClickListener
      copy(ctx, k)
      status.text = BackupPage.COPIED
      status.visibility = View.VISIBLE
    }
    dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setOnClickListener { ask(page, s, dialog, content, changed) }
  }

  /** The key hidden; three of its groups asked back. */
  private fun ask(page: ViewController<*>, s: Session, dialog: AlertDialog, content: LinearLayout, changed: () -> Unit) {
    val key = s.key ?: return
    val ctx = page.context()
    val count = BackupPage.groups(key).size
    val numbers = BackupPage.pick(count, random)
    while (content.childCount > 1) content.removeViewAt(1) // the key goes; the title stays
    content.addView(text(ctx, 15f, ColorId.textLight).apply { text = BackupPage.askLine(numbers) + ", from your copy." },
      LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = Screen.dp(8f) })
    val fields = numbers.map { n ->
      MaterialEditTextGroup(ctx, page.tdlib()).also { f ->
        f.setHint("Group $n")
        val e = f.editText
        SusSecretsPage.secretField(e, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        e.typeface = Fonts.getRobotoMono()
        e.filters = arrayOf(android.text.InputFilter.LengthFilter(BackupPage.GROUP))
        e.imeOptions = e.imeOptions or EditorInfo.IME_ACTION_NEXT
        sensitive(e)
        content.addView(f, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
      }
    }
    val status = text(ctx, 14f, ColorId.textNegative).apply { visibility = View.GONE }
    content.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = Screen.dp(10f) })
    dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.visibility = View.GONE
    val confirm = dialog.getButton(DialogInterface.BUTTON_POSITIVE) ?: return
    confirm.text = "Confirm"
    confirm.setOnClickListener {
      val typed = fields.map { it.editText.text?.toString().orEmpty() }.toTypedArray()
      if (typed.any { it.isBlank() }) {
        status.text = BackupPage.askLine(numbers) + "."
        status.visibility = View.VISIBLE
        return@setOnClickListener
      }
      val secret = BackupPage.typed(numbers, typed)
      fields.forEach { it.editText.setText("") }
      confirm.isEnabled = false
      dialog.hide() // the prompt (the demo's stand-in too) comes on top
      signed(page, s, s.spec.confirmOp, secret, "Confirm the " + s.spec.title.lowercase(), "Your fingerprint, face or passcode confirms it.") { _, r ->
        if (!s.alive) return@signed
        dialog.show()
        confirm.isEnabled = true
        if (r == null) return@signed
        val j = if (r.ok()) r.json() else null
        val ok = j != null && "done" == j.optString("state") && j.optBoolean("ok")
        if (ok) {
          status.setTextColor(Theme.getColor(ColorId.textNeutral))
          status.text = BackupPage.CONFIRMED
          status.visibility = View.VISIBLE
          changed()
          UI.post({ close(s) }, 1_200)
        } else {
          status.setTextColor(Theme.getColor(ColorId.textNegative))
          status.text = when {
            j?.optString("code") == "wrong_group" -> BackupPage.WRONG_GROUPS
            j != null && j.optString("state") != "done" -> "Your server is still working on it. Check the page in a minute."
            else -> (j?.optString("message") ?: r.problem?.message).orEmpty().ifEmpty { BackupPage.WRONG_GROUPS }
          }
          status.visibility = View.VISIBLE
        }
      }
    }
  }

  // ---------------------------------------------------------------- the demo's captures

  /** The captures' links sign with the demo key without its stand-in prompt (nobody taps on the emulator). */
  private var demoNoPrompt = false

  /** suslik://settings/demo-backups-key[-ask|-copied]: the sheet as the owner sees it, from a real export of the demo server. */
  fun demoOpen(page: ViewController<*>, step: String) {
    if (!SusDemo.isActive) return
    demoNoPrompt = true
    open(page, BackupPage.BACKUP_KEY) { }
    UI.post({
      demoNoPrompt = step == "ask"
      val s = current ?: return@post
      val d = s.dialog ?: return@post
      when (step) {
        "copied" -> d.getButton(DialogInterface.BUTTON_NEUTRAL)?.performClick()
        "ask" -> d.getButton(DialogInterface.BUTTON_POSITIVE)?.performClick()
      }
    }, 1_500)
  }

  // ---------------------------------------------------------------- the clipboard

  private val main = Handler(Looper.getMainLooper())

  /**
   * Puts [key] on the clipboard marked sensitive (the system's copy preview hides it), and clears it after a minute
   * when nothing was copied since: what he copies after it is never touched.
   */
  internal fun copy(ctx: Context, key: String) {
    val cm = ctx.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText("Suslik key", key)
    clip.description.extras = PersistableBundle().apply {
      putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
    }
    var changes = 0
    val listener = ClipboardManager.OnPrimaryClipChangedListener { changes++ }
    cm.addPrimaryClipChangedListener(listener)
    cm.setPrimaryClip(clip)
    main.postDelayed({
      cm.removePrimaryClipChangedListener(listener)
      if (changes <= 1) { // only ours since
        if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip() else cm.setPrimaryClip(ClipData.newPlainText("", ""))
      }
    }, BackupPage.CLIPBOARD_CLEAR_MS)
  }
}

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
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import me.jagajaga.suslik.core.SecretDraft
import me.jagajaga.suslik.core.Secrets
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.datePattern
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.util.text.TextWrapper
import org.thunderdog.challegram.widget.MaterialEditTextGroup
import java.text.DateFormat
import java.util.Date

internal fun JSONArray?.objects(): List<JSONObject> = (0 until (this?.length() ?: 0)).mapNotNull { this!!.optJSONObject(it) }

internal fun header(text: String) = ListItem(ListItem.TYPE_HEADER, 0, 0, text, false)
internal fun note(text: String) = ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, text, false)
internal fun valued(id: Int, icon: Int, title: String, value: String = "") =
  ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, id, icon, title, false).setStringValue(value)
/**
 * A field's check row ("Format" and, under it, what the field takes or whether it looks right): one style on every page
 * with a field. The line under the title wraps in full, so a long hint is never cut short; draw it with [bindCheckRow].
 */
internal fun checkRow(id: Int, value: String = "") =
  ListItem(ListItem.TYPE_INFO_MULTILINE, id, org.thunderdog.challegram.R.drawable.baseline_info_24, CHECK_TITLE, false).setStringValue(value)

internal const val CHECK_TITLE = "Format"

/** A [checkRow]'s look: its title, and [line] under it in [colorId] (0: the regular light grey), on as many lines as it takes. */
internal fun bindCheckRow(view: SettingView, line: String, colorId: Int) {
  view.setSuslikIconTile(0)
  view.setSuslikProgress(-1f)
  view.setText(TextWrapper(CHECK_TITLE, Paints.robotoStyleProvider(16f), TextColorSets.Regular.NORMAL))
  view.setAllowMultiLineName(true)
  view.setDataColorId(colorId)
  view.setName(null) // laid out again for its new words
  view.setName(line)
  view.contentDescription = "$CHECK_TITLE, $line"
  view.requestLayout()
}

/** A one-line row that only says something (no value line): centred on its icon, as [action] is, in the regular colour. */
internal fun plain(id: Int, icon: Int, title: String) = ListItem(ListItem.TYPE_SETTING, id, icon, title, false)
internal fun action(id: Int, icon: Int, title: String, red: Boolean = false) =
  ListItem(ListItem.TYPE_SETTING, id, icon, title, false).setTextColorId(if (red) ColorId.textNegative else ColorId.textNeutral)

/** A row whose text wraps: [text] on as many lines as it takes (its first line in monospace when [code] > 0 chars), [under] small below. */
internal class Multi(val text: String, val code: Int = 0, val red: Boolean = false, val payload: Any? = null) {
  var wrapper: TextWrapper? = null
}

// red: the row's text colour (SettingView draws the text with its own colour, not the wrapper's: a red wrapper alone
// stayed the regular colour); the list sets it from the item on every bind, so a reused row is not left red.
internal fun multi(id: Int, icon: Int, under: String, text: String, code: Int = 0, red: Boolean = false, payload: Any? = null) =
  ListItem(ListItem.TYPE_INFO_MULTILINE, id, icon, under, false).setData(Multi(text, code, red, payload))
    .apply { if (red) setTextColorId(ColorId.textNegative) }

/** The row's payload: a Multi row's, or the item's own data. */
internal val ListItem.payload: Any? get() = (data as? Multi)?.payload ?: data

/** "Nov 13" this year, "Nov 13, 2025" before; "" for 0. Unix seconds. */
internal fun day(unixSeconds: Long): String {
  if (unixSeconds <= 0) return ""
  val at = java.util.Calendar.getInstance().apply { timeInMillis = unixSeconds * 1000L }
  val thisYear = at.get(java.util.Calendar.YEAR) == java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
  return if (thisYear) android.text.format.DateFormat.format(datePattern("MMMd"), at).toString()
  else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(unixSeconds * 1000L))
}

/** "Nov 13, 18:03" (today: "18:03"). */
internal fun moment(context: Context, unixSeconds: Long): String {
  if (unixSeconds <= 0) return ""
  val ms = unixSeconds * 1000L
  val time = android.text.format.DateFormat.getTimeFormat(context).format(Date(ms))
  return if (android.text.format.DateUtils.isToday(ms)) time else day(unixSeconds) + ", " + time
}

/** "in 25 min" until a request expires. */
internal fun leftText(expires: Long): String {
  val min = ((expires - System.currentTimeMillis() / 1000) / 60).coerceAtLeast(0)
  return if (min >= 60) "expires in ${min / 60} h" else "expires in $min min"
}

/** "from the app on Pixel 9" / "from the web panel" / "on the server" for changed.by / apply.source. */
internal fun byText(by: String): String = when {
  by.startsWith("app:") -> "from the app on " + by.removePrefix("app:")
  by == "app" -> "from the app"
  by.startsWith("web") -> "from the web panel"
  by == "app+web" -> "from the app and the web panel"
  by == "host" -> "on the server"
  else -> by
}

/**
 * A page of Settings → Secrets (Telegram X list rows on the shared glass cards, as every settings page): nothing on it
 * may be captured (FLAG_SECURE; the offline demo has no real data and is screenshotted by the smoke run), what he types
 * lives only in [draft] and its fields, and leaving the page forgets it. Reloads when it comes back into view, also
 * from the browser after a Google or Slack sign-in.
 */
// feature: settings.secrets
abstract class SusSecretsPage(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  /** What he typed on this page and has not sent. */
  protected val draft = SecretDraft()
  /** Field id → its row, for blanking it on screen. */
  private val fields = mutableMapOf<Int, ListItem>()

  /** Loads what the page shows, then [rebuild]s. */
  abstract fun reload()

  private val onFollowed: () -> Unit = { if (ready) onApplyChanged() }

  /** The followed change moved on (staged → applying → applied). */
  protected open fun onApplyChanged() = rebuild()

  override fun onReady() {
    getRecyclerView().itemAnimator = null // forms and rows rebuilt in place: no row drawn twice while one animates
    // The list holds the first focus, not a form's field: a focused field pulls the page down under the header on open.
    getRecyclerView().descendantFocusability = android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS
    getRecyclerView().isFocusableInTouchMode = true
    SusSecrets.listen(onFollowed)
    reload()
  }

  // ---------------------------------------------------------------- nothing on these pages leaves the phone

  private fun secure(on: Boolean) {
    val w = context().window
    if (on && !SusDemo.isActive) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    secure(true)
    if (focusedOnce) reload() // back from a page under this one
    focusedOnce = true
  }

  override fun onBlur() {
    super.onBlur()
    secure(false)
  }

  override fun onActivityResume() {
    super.onActivityResume()
    if (isFocused) reload() // back from the browser (Google / Slack sign-in) or another app
  }

  override fun onActivityPause() {
    super.onActivityPause()
    forgetTyped() // to the background: nothing typed stays behind
  }

  override fun destroy() {
    forgetTyped()
    SusSecrets.unlisten(onFollowed)
    secure(false)
    super.destroy()
  }

  /** A field of this page that takes something secret: registered, so it can be blanked. */
  protected fun secretRow(id: Int, label: String, max: Int = 120): ListItem =
    ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, id, 0, label).setStringValue("")
      .setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(max))).also { fields[id] = it }

  private val wiper = SecretDraft.Wiper { name -> fields.values.firstOrNull { fieldName(it) == name }?.let { setField(it, "") } }

  protected fun fieldName(item: ListItem): String = "f" + item.id

  override fun onText(id: Int, item: ListItem, text: String) {
    if (fields.containsKey(id)) draft.put(fieldName(item), text)
  }

  /** The typed values of [items] for the change being sent; every one is blanked on screen and gone from here. */
  protected fun takeTyped(vararg items: ListItem): Map<ListItem, String> {
    val taken = draft.take(wiper, *items.map { fieldName(it) }.toTypedArray())
    return items.associateWith { taken[fieldName(it)].orEmpty() }
  }

  protected fun forgetTyped() {
    draft.clear(wiper)
    fields.values.forEach { if (it.stringValue.isNotEmpty()) setField(it, "") }
  }

  /** The demo's test values (adb typing drops characters): put in the field and the draft as if typed. */
  protected fun fillTyped(item: ListItem, value: String) {
    setField(item, value)
    draft.put(fieldName(item), value)
  }

  override fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    if (fields.containsKey(item.id)) secretField(edit.editText, inputType(item))
  }

  /** The input type of a registered field (a password by default). */
  protected open fun inputType(item: ListItem): Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

  // ---------------------------------------------------------------- rows

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    val m = item.data as? Multi
    if (m != null && item.viewType == ListItem.TYPE_INFO_MULTILINE) {
      val w = m.wrapper ?: wrap(m).also { m.wrapper = it }
      view.setText(w)
      // The small line ("Last apply · Nov 26, 11:40 AM · from the app on …") wraps in full: never cut to "…".
      view.setAllowMultiLineName(true)
      view.requestLayout()
      view.contentDescription = m.text // the row draws its text; the dump and screen readers get it here
      return
    }
    view.setData(item.stringValue)
  }

  private fun wrap(m: Multi): TextWrapper {
    val colors = if (m.red) TextColorSets.Regular.NEGATIVE else TextColorSets.Regular.NORMAL
    if (m.code <= 0) return TextWrapper(m.text, Paints.robotoStyleProvider(16f), colors)
    val formatted = TdApi.FormattedText(m.text, arrayOf(TdApi.TextEntity(0, m.code, TdApi.TextEntityTypeCode())))
    return TextWrapper(tdlib, formatted, Paints.robotoStyleProvider(16f), colors, null, null)
  }

  /** The followed change, or the last apply of any change, as a row (null when there is none). */
  protected fun applyRow(id: Int): ListItem? {
    SusSecrets.followedLine()?.let { (line, red) ->
      return multi(id, if (red) org.thunderdog.challegram.R.drawable.baseline_error_24 else org.thunderdog.challegram.R.drawable.baseline_sync_24,
        "Your last change", line, red = red)
    }
    val a = SusSecrets.overview?.optJSONObject("apply") ?: return null
    val state = when (a.optString("state")) {
      "applied" -> "applied"
      "failed" -> "failed"
      "rejected" -> "refused"
      else -> a.optString("state")
    }
    val keys = a.optJSONArray("keys")?.let { k -> (0 until k.length()).joinToString(", ") { keyName(k.optString(it)) } }.orEmpty()
    val line = keys.ifEmpty { "A change" } + ": " + a.optString("message").ifEmpty { state }
    return multi(id, org.thunderdog.challegram.R.drawable.baseline_history_24,
      "Last apply · " + moment(context(), a.optLong("at")) + " · " + byText(a.optString("source")),
      line, red = a.optString("state") != "applied")
  }

  /** Opens a sign-in or set-up link of the panel in the browser (a Custom Tab, with the browser's own Authelia session). */
  protected fun openBrowser(url: String?) {
    if (!Secrets.openable(url)) return UI.showToast("That link cannot be opened.", Toast.LENGTH_SHORT)
    if (SusDemo.isActive) android.util.Log.i("Suslik", "secrets browser ${Uri.parse(url).host}${Uri.parse(url).path}")
    val uri = Uri.parse(url)
    try {
      CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context(), uri)
    } catch (e: RuntimeException) {
      openSystem(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
    }
  }

  companion object {
    /**
     * A field that takes a secret, a card or a code: no suggestions, no learning by the keyboard (incognito), no
     * autofill save or fill, no spell check; [type] is its input type.
     */
    fun secretField(e: EditText, type: Int) {
      e.inputType = type or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
      e.imeOptions = e.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
      e.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
      e.isSaveEnabled = false // not into the saved instance state either
    }
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import me.jagajaga.suslik.core.MemoryCap
import me.jagajaga.suslik.core.MemoryImport
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.SusDemo
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI

/**
 * Memory ▸ Your cap (owner, 2026-11-26: "in memory let me control cap in apps"; core [MemoryCap], GET / PUT
 * /api/v1/memory-import/cap). A tap on the row opens Telegram X's option sheet: a subscription's shares (the setup's
 * 10/20/35/50 %) each with the time left at it, and Other… for any whole percent; an API key's Per day / Per month,
 * then the dollars in Telegram X's input alert, whose hint shows the time left as he types. Picking (or Save) applies
 * it at once: the server writes it and the import reads it at its next check. A subscription is two taps, an API key
 * two taps and the amount. Read-only (no sheet) when the server cannot write it (501) or it is not his (403).
 */
// feature: memory.page
class SusMemoryCap(private val host: ViewController<*>, private val saved: () -> Unit, private val sync: me.jagajaga.suslik.cache.SusSync? = null) {
  private val ru: Boolean get() = java.util.Locale.getDefault().language == "ru"

  /** The cap's answer; null while unknown or when he cannot change it here. */
  var cap: MemoryCap? = null
    private set

  fun load() {
    me.jagajaga.suslik.cache.SusGet.send(host, sync, MemoryCap.PATH) { r -> // feature: cache.offline
      val c = (r as? TdApi.Text)?.let { runCatching { MemoryCap.parse(it.text) }.getOrNull() }
      UI.post {
        if (host.isDestroyed) return@post
        // a refusal (403, 501) or an older server: the row stays as it is, read-only
        if (c != null || r is TdApi.Error) cap = c
      }
    }
  }

  /** A tap on Your cap; false when it cannot be changed here. */
  fun edit(): Boolean {
    val c = cap ?: return false
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory cap: sheet " + (if (c.subscription) "subscription" else "api-key"))
    if (c.subscription) {
      val choices = c.shares.map { MemoryCap.share(it) }
      val titles = choices.map { c.choice(it, ru) } + MemoryCap.other(ru)
      val ids = IDS.copyOf(titles.size)
      val now = c.cap?.share
      val icons = IntArray(titles.size) { i ->
        if (i < choices.size && now != null && Math.abs(choices[i].share!! - now) < 1e-6) R.drawable.baseline_check_24 else if (i < choices.size) R.drawable.baseline_data_usage_24 else R.drawable.baseline_edit_24
      }
      host.showOptions(c.question(ru), ids, titles.toTypedArray(), null, icons) { _, id ->
        val i = ids.indexOf(id)
        if (i in choices.indices) save(choices[i]) else if (i == choices.size) ask(c, null)
        true
      }
    } else {
      val monthly = c.cap?.isMonthly == true
      host.showOptions(c.question(ru), intArrayOf(R.id.btn_suslikOption0, R.id.btn_suslikOption1),
        arrayOf(MemoryCap.perDay(ru), MemoryCap.perMonth(ru)), null,
        intArrayOf(if (!monthly) R.drawable.baseline_check_24 else R.drawable.baseline_today_24, if (monthly) R.drawable.baseline_check_24 else R.drawable.baseline_date_range_24)) { _, id ->
        ask(c, if (id == R.id.btn_suslikOption1) "month" else "day")
        true
      }
    }
    return true
  }

  /** The amount in Telegram X's input alert; its hint says the range, then the time left at what he typed. */
  private fun ask(c: MemoryCap, period: String?) {
    val title = if (c.subscription) (if (ru) "Доля недели, %" else "Share of the week, %")
      else if (period == "month") (if (ru) "Долларов в месяц" else "Dollars a month") else (if (ru) "Долларов в день" else "Dollars a day")
    val now = c.cap
    val current = when {
      c.subscription && now?.share != null -> Math.round(now.share!! * 100).toString()
      !c.subscription && now?.usd != null && (now.isMonthly == (period == "month")) -> Math.round(now.usd!!).toString()
      else -> ""
    }
    val group = host.openInputAlert(title, c.fieldHint(current, period, ru), R.string.Save, R.string.Cancel, current, { _, typed ->
      val v = (if (c.subscription) c.percent(typed) else c.dollars(typed)) ?: return@openInputAlert false
      save(if (c.subscription) MemoryCap.share(v / 100.0) else MemoryCap.usd(v, period ?: "day"))
      true
    }, true) ?: return
    group.editText.inputType = InputType.TYPE_CLASS_NUMBER
    group.editText.addTextChangedListener(object : TextWatcher {
      override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
      override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
      override fun afterTextChanged(s: Editable?) {
        val hint = c.fieldHint(s?.toString(), period, ru)
        group.setHint(hint)
        if (SusDemo.isActive) android.util.Log.i("Suslik", "memory cap: typed '${s}' -> $hint")
      }
    })
  }

  private fun save(b: MemoryImport.Budget) {
    val body = MemoryCap.body(b)
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory cap: save $body")
    host.tdlib().client().send(SusFunctions.Api("PUT", MemoryCap.PATH, body)) { r ->
      val c = (r as? TdApi.Text)?.let { runCatching { MemoryCap.parse(it.text) }.getOrNull() }
      UI.post {
        if (host.isDestroyed) return@post
        if (c == null) {
          UI.showToast((r as? TdApi.Error)?.message ?: (if (ru) "Не удалось сохранить" else "Could not save"), android.widget.Toast.LENGTH_LONG)
          return@post
        }
        cap = c
        if (SusDemo.isActive) android.util.Log.i("Suslik", "memory cap: saved $body -> " + (c.left(c.cap, false) ?: "-"))
        saved()
      }
    }
  }

  private companion object {
    val IDS = intArrayOf(R.id.btn_suslikOption0, R.id.btn_suslikOption1, R.id.btn_suslikOption2,
      R.id.btn_suslikOption3, R.id.btn_suslikOption4, R.id.btn_suslikOption5)
  }
}

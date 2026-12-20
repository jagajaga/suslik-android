/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import me.jagajaga.suslik.core.CardMedia
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Currency

internal object AgentPresentation {
  data class Result(
    val title: String, val primary: String, val subtitle: String, val meta: List<String>,
    val facts: List<Pair<String, String>>, val status: String, val matched: Boolean?,
    val unread: Boolean, val media: List<CardMedia>, val link: String?
  )

  private fun JSONObject.str(key: String) = if (isNull(key)) "" else optString(key).trim()
  private fun JSONObject.rows(key: String): List<JSONObject> {
    val list = optJSONArray(key) ?: return emptyList()
    return (0 until list.length()).mapNotNull { list.optJSONObject(it) }
  }

  private fun money(amount: Double, code: String): String {
    val currency = runCatching { Currency.getInstance(code) }.getOrNull()
      ?: return NumberFormat.getNumberInstance().format(amount) + " " + code
    val decimals = currency.defaultFractionDigits.coerceAtLeast(0)
    return NumberFormat.getCurrencyInstance().apply {
      this.currency = currency
      maximumFractionDigits = decimals
      minimumFractionDigits = if (amount % 1.0 == 0.0) 0 else decimals
    }.format(amount)
  }

  fun cost(bundle: JSONObject): String {
    val budget = (bundle.optJSONObject("agent") ?: bundle).optJSONObject("budget") ?: return ""
    val total = budget.optDouble("spentTotal", 0.0)
    if (total <= 0.0 || !total.isFinite()) return ""
    return amount(budget, "spentTotal")
  }

  fun amount(budget: JSONObject, field: String): String {
    val value = budget.optDouble(field)
    if (!value.isFinite()) return "—"
    val code = budget.str("currency").ifEmpty { "USD" }
    return if (value > 0 && value < 0.01) "<" + money(0.01, code) else money(value, code)
  }

  fun summary(bundle: JSONObject): String =
    bundle.rows("runs").maxByOrNull { it.optLong("startedAt") }?.str("summary").orEmpty()

  fun display(value: JSONObject, def: JSONObject?): String = when (value.str("type")) {
    "money" -> money(value.optDouble("amount"), value.str("currency")) +
      value.str("period").let { if (it.isEmpty() || it == "once") "" else "/$it" }
    "number" -> {
      val unit = value.str("unit").ifEmpty { def?.str("unit").orEmpty() }
      val amount = value.opt("value") as? Number
      val formatted = if (amount == null) value.str("value") else NumberFormat.getNumberInstance().apply {
        maximumFractionDigits = 12
      }.format(amount)
      formatted + when {
        unit.isBlank() -> ""
        unit.startsWith("/") || unit == "%" -> unit
        else -> " $unit"
      }
    }
    "link" -> value.str("label").ifBlank { value.str("url") }
    "geo" -> value.str("label").ifBlank { value.str("lat") + ", " + value.str("lon") }
    "image" -> ""
    else -> value.str("value")
  }

  fun result(agent: JSONObject, item: JSONObject): Result {
    val layouts = agent.rows("layouts")
    val layout = layouts.find { it.str("id") == item.str("layout") } ?: layouts.firstOrNull() ?: JSONObject()
    val defs = agent.rows("fields").associateBy { it.str("key") }
    val fields = item.optJSONObject("fields") ?: JSONObject()
    val values = (defs.keys + fields.keys().asSequence().toList()).mapNotNull { key ->
      fields.optJSONObject(key)?.let { key to it }
    }.toMap()
    val media = CardMedia.parse(item.optJSONArray("media"), false).toMutableList()
    val links = mutableListOf<String>()
    val text = mutableMapOf<String, String>()
    for ((key, value) in values) {
      when (value.str("type")) {
        "image" -> media.addAll(CardMedia.parse(value.optJSONArray("urls"), true))
        "link" -> value.str("url").takeIf { it.startsWith("https://") }?.let { links.add(it) }
        else -> display(value, defs[key]).takeIf { it.isNotBlank() }?.let { text[key] = it }
      }
    }
    val titleKey = layout.str("titleField").takeIf { it in text }
      ?: values.keys.find { it in text && values[it]?.str("type") == "text" }
    val primaryKey = layout.str("primaryField")
    val subtitleKey = layout.str("subtitleField")
    val matched = if (item.isNull("match")) null else item.optBoolean("match")
    val rawTitle = text[titleKey] ?: item.str("key")
    // Older reports included a warning in the title. Keep it when the badge cannot carry it.
    val title = if (matched == false) rawTitle.removeSuffix("(UNVERIFIED)").trimEnd().ifBlank { rawTitle } else rawTitle
    val primary = text[primaryKey].orEmpty().takeUnless { primaryKey == titleKey }.orEmpty()
    val subtitle = text[subtitleKey].orEmpty().takeIf {
      it.length <= 70 && !it.contains('\n') && subtitleKey != titleKey && subtitleKey != primaryKey
    }.orEmpty()
    fun label(key: String) = defs[key]?.str("label").orEmpty().ifBlank { key }
    val facts = text.filterKeys { it != titleKey && it != primaryKey && (it != subtitleKey || subtitle.isEmpty()) }
      .map { (key, value) -> label(key) to value }
    val metaKeys = layout.optJSONArray("metaFields") ?: layout.optJSONArray("columns")
    val meta = (0 until (metaKeys?.length() ?: 0)).mapNotNull { i ->
      val key = metaKeys?.optString(i) ?: return@mapNotNull null
      val value = text[key] ?: return@mapNotNull null
      if (key == titleKey || key == primaryKey || key == subtitleKey || value.length > 38 || '\n' in value) null
      else if (values[key]?.str("type") == "number") label(key) + " " + value else value
    }.distinct()
    val status = item.str("status")
    return Result(title, primary, subtitle, meta, facts,
      agent.rows("pipeline").find { it.str("id") == status }?.str("label") ?: status,
      matched, item.optBoolean("unread"), media.distinctBy { it.url }.take(20), links.firstOrNull())
  }
}

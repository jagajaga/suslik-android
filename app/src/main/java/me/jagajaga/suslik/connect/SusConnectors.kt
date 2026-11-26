/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.SecretsClient
import me.jagajaga.suslik.secure.SusSecretKeyController
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.header
import me.jagajaga.suslik.secure.multi
import me.jagajaga.suslik.secure.note
import me.jagajaga.suslik.secure.valued
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.tr
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.EndIconModifier
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.util.text.TextWrapper
import org.thunderdog.challegram.widget.MaterialEditTextGroup

// ---------------------------------------------------------------- the rows (catalog, Connections, setup)

/** Coloured tiles of the connectors, as the connections' (connectTile). Unknown ids get the neutral one. */
internal fun connectorTile(id: String): Int = when (id) {
  "slack" -> 0xFFC2417F.toInt()
  "garmin" -> 0xFF1A9BD7.toInt()
  "fireflies" -> 0xFFE0703D.toInt()
  "flights" -> 0xFF2E9E6B.toInt()
  else -> 0xFF7A8699.toInt()
}

internal fun connectorIcon(id: String): Int = when (id) {
  "slack" -> R.drawable.baseline_forum_24
  "garmin" -> R.drawable.baseline_favorite_24
  "fireflies" -> R.drawable.baseline_mic_24
  "flights" -> R.drawable.baseline_flight_24
  else -> R.drawable.baseline_extension_24
}

/** The tile of his own MCP servers. */
internal val OWN_TILE: Int = 0xFF5B6B82.toInt()

/** The catalog's "Your own MCP server" row (its data). */
internal object OwnServer

/** A connector's state in a few words: the server's sentence as is, else the state; "" while it is not known yet. */
internal fun connectorState(c: Connect.Connector): String {
  if (!c.isKnown()) return ""
  return c.detail.ifEmpty {
    when (c.state) {
      "connected" -> tr("Connected", "Подключено")
      "waiting" -> tr("Waiting for you", "Ждёт вас")
      "failed" -> tr("Failed", "Не удалось")
      "unavailable" -> tr("Not available on this server", "Недоступно на этом сервере")
      else -> if (c.isKeys() && c.needsKeys.isNotEmpty()) tr("Needs a key", "Нужен ключ") else tr("Not connected", "Не подключено")
    }
  }
}

internal fun toolsText(n: Int): String = if (n == 1) tr("1 tool", "1 инструмент") else tr("$n tools", "инструментов: $n")

internal fun connectorRow(c: Connect.Connector): ListItem =
  ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikMoreConnector, connectorIcon(c.id), "", false).setData(c)

internal fun customRow(c: Connect.Custom): ListItem =
  ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikMoreCustom, R.drawable.baseline_code_24, "", false).setData(c)

internal fun ownServerRow(): ListItem =
  ListItem(ListItem.TYPE_INFO_MULTILINE, R.id.btn_suslikMoreOwn, R.drawable.baseline_code_24, "", false).setData(OwnServer)

/** What the More Connectors rows show, to redraw only when it changes. */
internal fun moreSignature(m: Connect.More?): String = m?.let {
  it.connectors.joinToString { c -> c.id + c.state + c.detail + c.accounts.size + c.fields.joinToString("") { f -> f.name } + c.needsKeys.keys } +
    "|" + it.custom.joinToString { c -> c.id + c.state + c.tools + c.detail } + it.customAvailable + it.customWhy
} ?: "-"

/** The state's mark at the row's end: a green check, a red error, a clock while it waits for him. */
private val badges = HashMap<Int, EndIconModifier>()

private fun badge(tone: Connect.Tone): EndIconModifier? = when (tone) {
  Connect.Tone.CONNECTED -> badges.getOrPut(0) { EndIconModifier(R.drawable.baseline_check_circle_24, ColorId.iconPositive) }
  Connect.Tone.FAILED -> badges.getOrPut(1) { EndIconModifier(R.drawable.baseline_error_24, ColorId.iconNegative) }
  Connect.Tone.MOVING -> badges.getOrPut(2) { EndIconModifier(R.drawable.baseline_schedule_24, ColorId.iconActive) }
  else -> null
}

/**
 * A connector's row: Telegram X's multi-line info row with its square icon tile (the Memory page's look): the title,
 * under it what it adds and its state, the state's mark at the end.
 */
internal fun bindTitledRow(view: SettingView, title: String, lines: String, tile: Int, tone: Connect.Tone?, described: String) {
  view.setSuslikIconTile(tile)
  view.setSuslikProgress(-1f)
  view.setDrawModifier(tone?.let { badge(it) })
  view.setDataColorId(0)
  view.setText(TextWrapper(title, Paints.robotoStyleProvider(16f), TextColorSets.Regular.NORMAL))
  view.setAllowMultiLineName(true)
  view.setName(null) // laid out again: the end mark takes room from the lines
  view.setName(lines)
  // Rows are drawn on a canvas: their words for TalkBack (and the emulator checks' UI dump).
  view.contentDescription = described
  view.requestLayout()
}

/** Binds a connector, own server or "Your own MCP server" row; false for any other row. */
internal fun bindMoreRow(item: ListItem, view: SettingView): Boolean {
  when (val d = item.data) {
    is Connect.Connector -> {
      val state = connectorState(d)
      bindTitledRow(view, d.title, listOf(d.blurb, state).filter { it.isNotEmpty() }.joinToString("\n"), connectorTile(d.id),
        if (d.isKnown()) Connect.tone(d) else null, d.title + ", " + state.ifEmpty { d.blurb })
    }
    is Connect.Custom -> {
      val state = if (d.isConnected()) tr("Connected", "Подключено") else d.detail.ifEmpty { tr("Failed", "Не удалось") }
      bindTitledRow(view, d.name, d.host + " · " + toolsText(d.tools) + "\n" + state, OWN_TILE,
        if (d.isConnected()) Connect.Tone.CONNECTED else Connect.Tone.FAILED, d.name + ", " + state)
    }
    is OwnServer -> bindTitledRow(view, tr("Your own MCP server", "Свой MCP-сервер"),
      tr("Any MCP server on the internet: a URL and, if it needs one, a key.", "Любой MCP-сервер в интернете: адрес и, если нужен, ключ."),
      OWN_TILE, null, tr("Your own MCP server", "Свой MCP-сервер"))
    else -> return false
  }
  return true
}

// ---------------------------------------------------------------- the catalog

/**
 * Add a connector (docs/API.md "More connectors"): the built-in connections the setup step does not offer (Telegram
 * bot, meeting notes, Tailscale) with their own rows and ways in, every connector the server has (what it adds, its
 * state), and his own MCP server. Reached from the setup step and Settings ▸ Connections ▸ More Connectors. Drawn at
 * once from the phone's copy (or the catalog the app ships), refreshed behind it; out of reach, it says so in a line.
 */
// feature: connect.list
class SusConnectorsController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikConnectors
  override fun getName(): CharSequence = title()
  override fun screenName(): String = "connectors"

  companion object {
    fun title() = tr("Add a Connector", "Добавить подключение")
  }

  private var overview: Connect.Overview? = SusConnect.known(context)
  /** The server answered on this visit or a moment ago (this run's answer); a copy from disk or the bundled catalog is not confirmed. */
  private var answered = overview?.isCached() == false

  override fun onSwitching() = render(signature())

  override fun reload() = SusConnect.load(context()) { o, p ->
    if (isDestroyed) return@load
    if (o != null) {
      overview = o
      settleGoing(o)
      answered = true
    }
    noteReach(if (o == null) p else null)
    if (o == null && unreachable == null) answered = true // refused (not the owner, no connector): nothing better to wait for
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect catalog: " + (SusConnect.catalog(overview)?.connectors?.joinToString(" ") { it.id + "=" + it.state } ?: "none") +
      " own=" + (overview?.more?.customAvailable ?: false) + " cached=" + (overview?.isCached() ?: true) + " offline=" + (unreachable != null))
    render(signature())
    // Out of reach: no polling, the line says so (Try again, or coming back to the page, asks again).
    if (unreachable == null) schedule(o?.isMoving() == true || going.isNotEmpty())
  }

  private fun signature(): String = listOf(answered, unreachable, going, overview?.cachedAt,
    Connect.catalogBuiltIns(overview).joinToString { it.id + it.state + it.detail + it.moduleOn + it.needs },
    moreSignature(SusConnect.catalog(overview))).joinToString("|")

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val o = overview
    val more = SusConnect.catalog(o)
    add(note(tr("Each one says what it adds. Connected ones are listed in Settings ▸ Connections, where you can disconnect them.",
      "У каждого написано, что он добавляет. Подключённые видны в Настройках ▸ Подключения, там их можно отключить.")))
    reachRows(o, answered)
    val builtIns = Connect.catalogBuiltIns(o)
    if (builtIns.isNotEmpty()) {
      add(header(tr("Built in", "Встроенные")))
      addCard(builtIns.map { connectionRow(it) })
    }
    if (more != null && more.connectors.isNotEmpty()) {
      add(header(tr("Connectors", "Подключения")))
      addCard(more.connectors.map { connectorRow(it) })
    }
    if (o != null && o.more == null && answered && unreachable == null) {
      add(note(tr("Your server offers no other connectors yet: Slack, Garmin and your own MCP servers come with a newer version of it.",
        "Ваш сервер пока не предлагает других подключений: Slack, Garmin и свои MCP-серверы появятся в его новой версии.")))
      return@buildList
    }
    add(header(tr("Your own", "Своё")))
    when {
      more?.customAvailable == true -> addCard(listOf(ownServerRow()))
      more != null && more.customWhy.isNotEmpty() -> add(note(more.customWhy))
      else -> addCard(listOf(ownServerRow())) // not known yet (the bundled catalog): a tap says why it waits
    }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    if (bindMoreRow(item, view)) return
    val c = item.data as? Connect.Connection
    if (c != null) return bindConnection(item, view, c, isUpdate)
    view.setSuslikIconTile(0)
    view.setDataColorId(0)
    super.bind(item, view, isUpdate)
  }

  override fun onClick(v: View) {
    val item = v.tag as? ListItem ?: return
    if (v.id == R.id.btn_suslikConnectRetry) { reload(); return }
    val confirmed = answered && unreachable == null
    when (val d = item.data) {
      is Connect.Connection -> if (confirmed) openConnection(d) else notYet()
      is OwnServer -> if (!confirmed || overview?.more?.customAvailable != true) notYet() else openMore(item)
      else -> if (d is Connect.Connector && !confirmed) notYet() else openMore(item)
    }
  }
}

// ---------------------------------------------------------------- one connector

/**
 * One connector (docs/API.md "More connectors"): what it adds and reads; its accounts, each with Disconnect; kind
 * `form`: its numbered steps, the link where its values come from, one field per `fields[]` (secret ones as on the
 * Secrets pages: never kept, blanked once sent), each checked as he types, Connect; the answer's `detail` when it
 * failed, the new fields when it waits (Garmin's emailed code). Kind `keys`: "Set the <label>…" into Settings ▸ Secrets.
 */
// feature: connect.list
class SusConnectorController(context: Context, tdlib: Tdlib, private val cid: String) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikConnector
  override fun getName(): CharSequence = connector?.title ?: cid
  override fun screenName(): String = "connector-$cid"

  private var connector: Connect.Connector? = SusConnect.catalog(SusConnect.known(context))?.get(cid)
  private var answered = SusConnect.known(context)?.isCached() == false
  /** The last Connect: sending (with how long it may take), or what went wrong (the server's sentence). */
  private var sending = false
  private var failure: String? = null

  /** The form's rows, by field name: kept while the fields stay the same (what he types survives a poll). */
  private var form: List<Pair<Connect.Field, ListItem>> = emptyList()
  private var formKey = ""
  private val checks = mutableMapOf<String, ListItem>()

  private val secretIds = intArrayOf(R.id.edit_suslikConnectorSecret0, R.id.edit_suslikConnectorSecret1, R.id.edit_suslikConnectorSecret2, R.id.edit_suslikConnectorSecret3)
  private val textIds = intArrayOf(R.id.edit_suslikConnectorText0, R.id.edit_suslikConnectorText1, R.id.edit_suslikConnectorText2, R.id.edit_suslikConnectorText3)
  private val checkIds = intArrayOf(R.id.btn_suslikConnectorCheck0, R.id.btn_suslikConnectorCheck1, R.id.btn_suslikConnectorCheck2, R.id.btn_suslikConnectorCheck3)

  init {
    syncForm(connector) // drawn at once from the phone's copy (or the bundled catalog), refreshed behind it
  }

  override fun reload() = SusConnect.load(context()) { o, p ->
    if (isDestroyed) return@load
    if (o != null) {
      // While Connect is out, its answer decides what comes next (a poll would show the form from before it).
      if (!sending) SusConnect.catalog(o)?.get(cid)?.let { connector = it }
      answered = true
    }
    noteReach(if (o == null) p else null)
    show()
  }

  private fun show() {
    val c = connector
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector $cid: state=${c?.state} fields=${c?.fields?.joinToString(",") { it.name }} " +
      "accounts=${c?.accounts?.size ?: 0} sending=$sending failed=${failure != null} offline=${unreachable != null}")
    syncForm(c)
    render(listOf(answered, unreachable, sending, failure, c?.state, c?.detail, c?.accounts?.joinToString { it.label + it.name }, formKey, c?.needsKeys?.keys).joinToString("|"))
    if (unreachable == null) schedule(sending || c?.state == "waiting")
  }

  /** New fields (another form, as Garmin's code after the password): new rows, and nothing typed carries over. */
  private fun syncForm(c: Connect.Connector?) {
    val fields = if (c != null && c.offersForm()) c.fields.take(4) else emptyList()
    val key = fields.joinToString(",") { it.name + it.secret }
    if (key == formKey) return
    forgetTyped()
    formKey = key
    checks.clear()
    var s = 0
    var t = 0
    form = fields.map { f ->
      val row = if (f.secret) secretRow(secretIds[s++], f.label, 512)
        else ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, textIds[t++], 0, f.label).setStringValue("")
          .setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(512)))
      if (f.pattern.isNotEmpty() || f.hint.isNotEmpty() || f.placeholder.isNotEmpty()) {
        checks[f.name] = valued(checkIds[checks.size], R.drawable.baseline_info_24, tr("Format", "Формат"), checkText(f, "")).setData(f)
      }
      f to row
    }
  }

  /** What he typed in [f]'s field (a secret one from the draft, never from the row). */
  private fun typed(f: Connect.Field, row: ListItem): String = if (f.secret) draft.peek(fieldName(row)) else row.stringValue.orEmpty()

  private fun checkText(f: Connect.Field, typed: String): String = when {
    typed.isEmpty() -> f.hint.ifEmpty { tr("for example ", "например ") + f.placeholder }
    f.accepts(typed) -> tr("Looks right", "Выглядит верно")
    else -> tr("Not yet: ", "Пока нет: ") + f.hint.ifEmpty { tr("for example ", "например ") + f.placeholder }
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    val c = connector
    if (c == null) {
      add(note(if (unreachable != null) offlineLine() else tr("Loading…", "Загрузка…")))
      if (unreachable != null) addCard(listOf(action(R.id.btn_suslikConnectRetry, R.drawable.baseline_refresh_24, tr("Try again", "Попробовать снова"))))
      return@buildList
    }
    add(note(c.blurb))
    // Its state and accounts: the server's sentence, red when it failed; the last Connect's problem first.
    val rows = mutableListOf<ListItem>()
    val state = when {
      sending -> tr("Connecting… The server checks with ${c.title}; this can take up to two minutes.", "Подключение… Сервер проверяет у ${c.title}; это может занять до двух минут.")
      failure != null -> failure!!
      else -> connectorState(c).ifEmpty { tr("Not confirmed yet", "Ещё не подтверждено") }
    }
    val tone = if (sending) Connect.Tone.MOVING else if (failure != null) Connect.Tone.FAILED else Connect.tone(c)
    rows += multi(R.id.btn_suslikConnectorStatus, when (tone) {
      Connect.Tone.CONNECTED -> R.drawable.baseline_check_circle_24
      Connect.Tone.FAILED -> R.drawable.baseline_error_24
      Connect.Tone.MOVING -> R.drawable.baseline_sync_24
      else -> connectorIcon(c.id)
    }, tr("Status", "Состояние"), state, red = tone == Connect.Tone.FAILED)
    c.accounts.forEach { a ->
      rows += valued(0, R.drawable.baseline_account_circle_24, a.name.ifEmpty { a.label }, if (a.name.isNotEmpty() && a.label.isNotEmpty()) tr("nickname ", "имя ") + a.label else "")
      rows += action(R.id.btn_suslikConnectorDisconnect, R.drawable.baseline_link_off_24, tr("Disconnect", "Отключить"), red = true).setData(a)
    }
    addCard(rows)
    if (unreachable != null) add(note(offlineLine()))
    if (c.reads.isNotEmpty()) add(note(c.reads))
    // Kind keys: what is missing, set in Settings ▸ Secrets (the Connections rows' own way).
    if (c.isKeys()) {
      if (c.needsKeys.isNotEmpty()) {
        add(header(tr("Set this key first", "Сначала задайте ключ")))
        addCard(c.needsKeys.map { (key, label) ->
          valued(R.id.btn_suslikConnectorKey, R.drawable.baseline_vpn_key_24, tr("Set the ${label.ifEmpty { tr("key", "ключ") }}…", "Задать: ${label.ifEmpty { "ключ" }}…"),
            tr("Not set yet", "Ещё не задан")).setData(key).setTextColorId(ColorId.textNegative)
        })
        add(note(tr("Keys live in Settings ▸ Secrets. Once it is set, this connects by itself.", "Ключи хранятся в Настройках ▸ Секреты. Когда ключ задан, подключение произойдёт само.")))
      }
      addSteps(c)
      return@buildList
    }
    if (form.isEmpty() || sending) return@buildList
    add(header(if (c.isConnected()) tr("Add another", "Добавить ещё") else tr("How to connect", "Как подключить")))
    addSteps(c)
    add(header(tr("Your details", "Ваши данные")))
    form.forEach { (f, row) -> addCard(listOfNotNull(row, checks[f.name])) }
    if (form.any { it.first.secret }) add(note(tr("Sent to your server once; never kept on this phone or shown again.", "Отправляется на ваш сервер один раз; не хранится на телефоне и больше не показывается.")))
    addCard(listOf(action(R.id.btn_suslikConnectorConnect, R.drawable.baseline_check_24, tr("Connect", "Подключить"))))
  }

  private fun MutableList<ListItem>.addSteps(c: Connect.Connector) {
    if (c.steps.isNotEmpty()) add(note(c.steps.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")))
    c.link?.let { l -> addCard(listOf(action(R.id.btn_suslikConnectorLink, R.drawable.baseline_open_in_browser_24, l.title.ifEmpty { tr("Open the page", "Открыть страницу") }))) }
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setDrawModifier(null)
    view.setSuslikIconTile(if (item.id == R.id.btn_suslikConnectorStatus) connector?.let { connectorTile(it.id) } ?: 0 else 0)
    val f = item.data as? Connect.Field
    if (f != null) {
      val row = form.firstOrNull { it.first.name == f.name }?.second
      val typed = row?.let { typed(f, it) }.orEmpty()
      view.setData(checkText(f, typed))
      view.setDataColorId(when {
        typed.isEmpty() -> 0
        f.accepts(typed) -> ColorId.textSecure
        else -> ColorId.textNegative
      })
      return
    }
    view.setDataColorId(0)
    super.bind(item, view, isUpdate)
  }

  override fun onText(id: Int, item: ListItem, text: String) {
    super.onText(id, item, text)
    val f = form.firstOrNull { it.second.id == id }?.first ?: return
    val check = checks[f.name] ?: return
    // Called also while the list binds the field: the row is refreshed after that layout, not inside it.
    getRecyclerView().post { if (ready) refresh(check.id) }
  }

  override fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    super.editRow(item, edit)
    // Plain fields: no suggestions or capitals (nicknames, emails, codes), in the page's own font.
    if (item.id in textIds) edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikConnectRetry -> reload()
      R.id.btn_suslikConnectorLink -> connector?.link?.let { openBrowser(it.url) }
      R.id.btn_suslikConnectorKey -> ((v.tag as? ListItem)?.data as? String)?.let { navigateTo(SusSecretKeyController(context(), tdlib, it)) }
      R.id.btn_suslikConnectorConnect -> connect()
      R.id.btn_suslikConnectorDisconnect -> ((v.tag as? ListItem)?.data as? Connect.MoreAccount)?.let { disconnect(it) }
    }
  }

  /** Connect: every field checked first; then the values, taken (and blanked) at once, sent once. */
  private fun connect() {
    val c = connector ?: return
    if (sending) return
    if (unreachable != null) return explainOffline()
    val bad = form.firstOrNull { (f, row) -> !f.accepts(typed(f, row)) }
    if (bad != null) return UI.showToast(bad.first.label + ": " + checkText(bad.first, typed(bad.first, bad.second)), Toast.LENGTH_LONG)
    val secrets = takeTyped(*form.filter { it.first.secret }.map { it.second }.toTypedArray())
    val values = JSONObject()
    form.forEach { (f, row) -> values.put(f.name, (if (f.secret) secrets[row] else row.stringValue).orEmpty().trim()) }
    form.filter { !it.first.secret }.forEach { setField(it.second, "") }
    sending = true
    failure = null
    show()
    SusConnect.call("POST", "${Connect.BASE}/more/${c.id}", JSONObject().put("values", values), SusConnect.SLOW_SECONDS) { r -> answer(r) }
  }

  private fun answer(r: SecretsClient.Result) {
    sending = false
    if (isDestroyed) return
    val next = if (r.ok()) Connect.connector(r.json()) else null
    if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector answer $cid ${next?.state ?: r.problem?.code}")
    if (next == null) {
      failure = r.problem?.message?.ifEmpty { null } ?: tr("Something went wrong.", "Что-то пошло не так.")
      return show()
    }
    connector = next
    failure = if (next.state == "failed") next.detail.ifEmpty { tr("It did not connect.", "Не подключилось.") } else null
    if (next.isConnected()) {
      UI.showToast(next.detail.ifEmpty { tr("Connected.", "Подключено.") }, Toast.LENGTH_SHORT)
      navigateBack()
      return
    }
    show()
  }

  private fun disconnect(a: Connect.MoreAccount) {
    val c = connector ?: return
    confirm(tr("Disconnect ${a.name.ifEmpty { a.label }}? The assistant stops reading it.", "Отключить ${a.name.ifEmpty { a.label }}? Ассистент перестанет его читать."),
      tr("Disconnect", "Отключить"), R.drawable.baseline_link_off_24) {
      SusConnect.call("DELETE", "${Connect.BASE}/more/${c.id}?account=" + android.net.Uri.encode(a.label), null) { r ->
        if (isDestroyed) return@call
        val next = if (r.ok()) Connect.connector(r.json()) else null
        if (next == null) failed(r) else connector = next
        if (SusDemo.isActive) android.util.Log.i("Suslik", "connect connector disconnect $cid ok=${next != null}")
        show()
      }
    }
  }

  /** suslik://settings/demo-connector-fill: test values in the open form (adb typing drops characters). */
  fun fillDemo(): Boolean {
    if (form.isEmpty()) return false
    form.forEach { (f, row) ->
      val v = when (f.name) {
        "label" -> "lakeside"
        "token" -> "xoxp-" + "1234567890-0987654321-DemoToken"
        "email" -> "adrian@example.com"
        "password" -> "demo-password"
        "code" -> "123456"
        else -> f.placeholder.ifEmpty { "demo" }
      }
      if (f.secret) fillTyped(row, v) else setField(row, v)
    }
    getRecyclerView().post { if (ready) checks.values.forEach { refresh(it.id) } }
    return true
  }
}

// ---------------------------------------------------------------- his own MCP server

/**
 * Your own MCP server (docs/API.md "More connectors", custom): a name, the server's URL, the header and its value
 * (secret, optional), the trust warning, Add. The server connects to it and lists its tools before it adds it (up to
 * ~45 s, bounded here): "Checking the server…", then its sentence when it did not work. The value is sent once and
 * never kept or shown.
 */
// feature: connect.list
class SusCustomMcpController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikCustomMcp
  override fun getName(): CharSequence = tr("Your own MCP server", "Свой MCP-сервер")
  override fun screenName(): String = "custom-mcp"

  private val name = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikCustomName, 0, tr("Name, e.g. Linear", "Название, например Linear"))
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(40)))
  private val url = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikCustomUrl, 0, tr("Server URL: https://…/mcp", "Адрес сервера: https://…/mcp"))
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(500)))
  private val urlCheck = valued(R.id.btn_suslikCustomUrlCheck, R.drawable.baseline_info_24, tr("Format", "Формат"))
  private val headerName = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikCustomHeader, 0, tr("Header", "Заголовок"))
    .setStringValue("Authorization").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(64)))
  private val value = secretRow(R.id.edit_suslikCustomValue, tr("Value: Bearer … (optional)", "Значение: Bearer … (необязательно)"), 4096)

  private var checking = false
  private var failure: String? = null

  override fun reload() {
    // Nothing to load: the page is a form. Whether the server is in reach (Add says so when it is not).
    SusConnect.load(context()) { o, p ->
      if (isDestroyed) return@load
      val was = unreachable
      noteReach(if (o == null) p else null)
      if (was != unreachable) rebuild()
    }
  }

  private fun urlText(): String {
    val t = url.stringValue.orEmpty().trim()
    return when {
      t.isEmpty() -> tr("https:// and the server's MCP address", "https:// и MCP-адрес сервера")
      Connect.mcpUrlOk(t) -> Connect.hostOf(t)
      else -> tr("Not yet: an https:// address", "Пока нет: адрес https://")
    }
  }

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    add(note(tr("Any MCP server on the internet: a URL and, if it needs one, a key.", "Любой MCP-сервер в интернете: адрес и, если нужен, ключ.")))
    if (checking || failure != null) {
      addCard(listOf(if (checking) multi(R.id.btn_suslikCustomStatus, R.drawable.baseline_sync_24, tr("Checking", "Проверка"),
        tr("Checking the server… Your server connects to it and lists its tools; this can take up to two minutes.", "Проверяем сервер… Ваш сервер подключается к нему и получает список инструментов; это может занять до двух минут."))
        else multi(R.id.btn_suslikCustomStatus, R.drawable.baseline_error_24, tr("It was not added", "Не добавлен"), failure!!, red = true)))
    }
    if (unreachable != null) add(note(offlineLine()))
    add(header(tr("Server", "Сервер")))
    urlCheck.setStringValue(urlText())
    addCard(listOf(name, url, urlCheck))
    add(header(tr("Key, if it needs one", "Ключ, если нужен")))
    addCard(listOf(headerName, value))
    add(note(tr("Kept on your server; never shown again and never given to the assistant.", "Хранится на вашем сервере; больше не показывается и не передаётся ассистенту.")))
    add(note(tr("The assistant can read everything this server returns, and the server sees what the assistant sends it. Add only servers you trust.",
      "Ассистент читает всё, что возвращает этот сервер, а сервер видит всё, что ассистент ему отправляет. Добавляйте только серверы, которым доверяете.")))
    if (!checking) addCard(listOf(action(R.id.btn_suslikCustomAdd, R.drawable.baseline_add_24, tr("Add", "Добавить"))))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    view.setDrawModifier(null)
    view.setSuslikIconTile(0)
    if (item.id == urlCheck.id) {
      view.setData(urlText())
      val t = url.stringValue.orEmpty().trim()
      view.setDataColorId(if (t.isNotEmpty() && !Connect.mcpUrlOk(t)) ColorId.textNegative else 0)
      return
    }
    view.setDataColorId(0)
    super.bind(item, view, isUpdate)
  }

  override fun onText(id: Int, item: ListItem, text: String) {
    super.onText(id, item, text)
    if (id == url.id) getRecyclerView().post { if (ready) refresh(urlCheck.id) }
  }

  override fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    super.editRow(item, edit)
    when (item.id) {
      R.id.edit_suslikCustomUrl -> edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
      R.id.edit_suslikCustomHeader -> edit.editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikCustomAdd -> add()
    }
  }

  private fun add() {
    if (checking) return
    if (unreachable != null) return explainOffline()
    val n = name.stringValue.orEmpty().trim()
    val u = url.stringValue.orEmpty().trim()
    val h = headerName.stringValue.orEmpty().trim()
    if (!Connect.customNameOk(n)) return UI.showToast(tr("Give it a name, up to 40 characters.", "Дайте ему название, до 40 символов."), Toast.LENGTH_LONG)
    if (!Connect.mcpUrlOk(u)) return UI.showToast(tr("The server URL is an https:// address.", "Адрес сервера начинается с https://."), Toast.LENGTH_LONG)
    if (!Connect.headerNameOk(h)) return UI.showToast(tr("A header's name is letters, digits and dashes, e.g. Authorization.", "Имя заголовка — буквы, цифры и дефисы, например Authorization."), Toast.LENGTH_LONG)
    if (h.isEmpty() && draft.peek(fieldName(value)).isNotEmpty()) return UI.showToast(tr("Name the header the value goes in, e.g. Authorization.", "Укажите заголовок для значения, например Authorization."), Toast.LENGTH_LONG)
    // Taken and blanked now: the value lives only in the request from here on.
    val secret = takeTyped(value)[value].orEmpty().trim()
    checking = true
    failure = null
    rebuild()
    SusConnect.call("POST", "${Connect.BASE}/custom", JSONObject().put("name", n).put("url", u).put("header", h).put("value", secret), SusConnect.SLOW_SECONDS) { r ->
      checking = false
      if (isDestroyed) return@call
      val added = if (r.ok()) Connect.custom(r.json()) else null
      if (SusDemo.isActive) android.util.Log.i("Suslik", "connect custom answer ${added?.state ?: r.problem?.code}")
      if (added == null) {
        failure = r.problem?.message?.ifEmpty { null } ?: tr("Something went wrong.", "Что-то пошло не так.")
        rebuild()
        return@call
      }
      UI.showToast(tr("Added ${added.name}: ", "Добавлен ${added.name}: ") + toolsText(added.tools), Toast.LENGTH_SHORT)
      navigateBack()
    }
  }

  /** suslik://settings/demo-connector-fill: test values (adb typing drops characters); [down] a server that does not answer. */
  fun fillDemo(down: Boolean): Boolean {
    setField(name, if (down) "Notes" else "Notion")
    setField(url, if (down) "https://mcp.notes.example.invalid/mcp" else "https://mcp.notion.example/mcp")
    fillTyped(value, "Bearer demo-" + "value-1234")
    getRecyclerView().post { if (ready) refresh(urlCheck.id) }
    return true
  }
}

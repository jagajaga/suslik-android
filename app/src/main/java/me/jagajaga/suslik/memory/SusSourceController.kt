/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.connect.SusConnect
import me.jagajaga.suslik.connect.SusConnectionController
import me.jagajaga.suslik.connect.SusConnectionsController
import me.jagajaga.suslik.connect.SusConnectorController
import me.jagajaga.suslik.connect.SusExtensionRouter
import me.jagajaga.suslik.connect.connectIcon
import me.jagajaga.suslik.connect.connectTile
import me.jagajaga.suslik.connect.describedIcon
import me.jagajaga.suslik.connect.extensionIcon
import me.jagajaga.suslik.connect.extensionTile
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.MemorySources
import me.jagajaga.suslik.core.MemorySources.BackupRow
import me.jagajaga.suslik.core.MemorySources.MemoryRow
import me.jagajaga.suslik.core.MemorySources.Section
import me.jagajaga.suslik.core.MemorySourcesQueue
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addNote
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.BaseActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.attach.MediaBottomFilesController
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.util.text.TextWrapper
import java.time.ZoneId

/**
 * Memory ▸ a Data health source ▸ its setup (owner; core [MemorySources], GET / PUT /api/v1/memory/sources/:id
 * and its actions): a page like the other Suslik settings pages (SusList, the square icon tiles, Telegram X's switches,
 * option sheets and date picker), opened from Data health's row with the source the list already has, so it shows at
 * once. From the top: the source and how far its memory goes; why it is behind and the one fix; memory (feed it or
 * pause it, from what day, its priority under the AI cap, when it runs, Feed now); the backup or sync (on or paused,
 * its last run, the newest day, WhatsApp's phones, Gmail's accounts, Back up now); what it includes (view only) and
 * Gmail's mail filter as its own part; "other"'s namespaces, each removable; its sign-in in Settings ▸ Connections; a
 * Timeline export to send; what is not offered and why; and, set apart at the bottom, removing it from memory behind a
 * red confirmation naming its episodes. Each part only when the source offers it.
 *
 * Fast and offline (owner: "all apps must be fast and work offline with cache"): it opens with the answer
 * kept on the phone ([SusSourcesStore]) and asks again behind it; offline or old, a line says when it was updated. A
 * switch, the start date, the priority, Back up now and Feed now go through the store's queue: drawn as set at once,
 * marked "waiting to send" until the server takes them (sent when it can be reached again), dropped and said if it
 * refuses. Remove from memory never waits: offline it is off, with a line saying it needs the server. An action's line
 * follows it (asked again every 3 s while it is queued or running).
 */
// feature: memory.sources
class SusSourceController(
  context: Context, tdlib: Tdlib, private var server: MemorySources.Source, private val all: MemorySources.All?,
  /** When [server] was answered, ms (a kept answer's own time). */
  private var savedAt: Long = System.currentTimeMillis(),
  /** The last ask could not reach the server. */
  private var offline: Boolean = false,
) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikMemorySource
  override fun getName(): CharSequence = MemorySources.title(source)
  private val today: String get() = me.jagajaga.suslik.core.When.today()
  private val now: Long get() = System.currentTimeMillis() / 1000
  private val h24: Boolean get() = me.jagajaga.suslik.core.When.local().h24
  /** Characters a line of a row's grey lines or a note holds at this width (lines are broken here, whole). */
  /** The screen's width in text units: a larger system font holds fewer characters a line. */

  /** Scope rows whose long list he opened. */
  private val expanded = HashSet<String>()
  private var asking = false
  private val poll = Runnable { if (!isDestroyed) load() }
  private val retry = Runnable { if (!isDestroyed) flush() }
  private val queue get() = SusSourcesStore.queue(context())
  /** The source as drawn: the server's answer with what still waits to be sent. */
  private val source: MemorySources.Source get() = SusSourcesStore.marked(queue.apply(MemorySources.parseSource(server.json)))

  /** A row's words and look: its title, its value or lines, its tile, a colour for the value (0: the theme's). */
  private class Cell(val title: String, val value: String? = null, val tile: Int = 0, val color: Int = 0, val lines: String? = null, val key: Any? = null)

  // ---------------------------------------------------------------- rows

  override fun items(): List<ListItem> = buildList {
    val s = source
    val sections = MemorySources.sections(s)
    val last = MemorySources.lastAction(s, now)
    val waiting = queue.waiting(s.id)
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory source page ${s.id}: " + sections.joinToString(",") + " status=" + s.status +
      (last?.let { " action=$it:" + s.actions[it]?.state } ?: "") + (if (offline) " offline" else "") + (if (waiting.isNotEmpty()) " waiting=" + waiting.joinToString("+") else ""))
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    for (section in sections) {
      when (section) {
        Section.HEADER -> {
          addCard(listOf(info(R.id.btn_suslikSourceHeader, MemorySources.title(s), MemorySources.headerLines(s, today), sourceIcon(s.id), statusTile(s.state.feed))))
          MemorySourcesQueue.freshness(savedAt, System.currentTimeMillis(), offline)?.let { note(it, if (offline) ColorId.textNegative else 0) }
          if (s.how.isNotEmpty()) note(MemorySources.keepDatesWhole(s.how))
          // never behind: what that means, in the words every app uses (neutral, not a warning)
          if (!MemorySources.whyShown(s)) MemorySources.feedExplanation(s.state.feed)?.let { note(it) }
        }
        Section.BEHIND -> {
          // the server's sentence in a text view (its dates kept whole), its one fix under it
          // its state's sentence (server `state.why`, or an older server's `behind`) and its one fix
          val st = s.state
          addHeader(MemorySources.behindHeader(s))
          note(st.why!!)
          // not in memory yet is not a fault: its fix in the memory card's colour, not red, and not a second Feed now
          // when the memory card right under it has one
          val waiting = st.feed == "waiting"
          val again = waiting && st.fix?.action == MemorySources.FEED_NOW && s.memory?.canFeedNow == true
          if (MemorySources.fix(s) != null && !again) addCard(listOf(action(R.id.btn_suslikSourceFix, fixIcon(st.fix!!.action), MemorySources.fixLabel(s), if (waiting) MEMORY else RED)))
        }
        Section.MEMORY -> {
          addHeader(MemorySources.memoryHeader())
          addCard(memoryRows(s, waiting))
          s.memory?.waitsFor?.let { w -> note(MemorySources.waits(all?.get(w)?.let { MemorySources.title(it) } ?: MemorySources.title(w, w))) }
          pendingNote(s, waiting, MemorySources.FEED_NOW)
          actionNote(s, last, section)
        }
        Section.BACKUP -> {
          addHeader(MemorySources.backupHeader(s.backup))
          addCard(backupRows(s, waiting))
          pendingNote(s, waiting, MemorySources.BACKUP_NOW)
          actionNote(s, last, section)
        }
        Section.SCOPE -> {
          addHeader(MemorySources.scopeHeader())
          addCard(s.scope.filter { !MemorySources.isFilter(it) }.map { scopeRow(it) })
        }
        Section.FILTER -> {
          addHeader(MemorySources.filterHeader())
          addCard(s.scope.filter { MemorySources.isFilter(it) }.map { scopeRow(it) })
        }
        Section.NAMESPACES -> {
          addHeader(MemorySources.namespacesHeader())
          addCard(s.namespaces.map { n ->
            info(R.id.btn_suslikSourceNamespace, n.ns, MemorySources.namespaceLines(n), R.drawable.baseline_delete_24, RED, n)
          })
          note(if (offline) MemorySourcesQueue.removeNeedsServer() else MemorySources.namespacesNote())
          actionNote(s, last, Section.DANGER)
        }
        Section.CONNECTION -> {
          val c = s.connection!!
          addHeader(MemorySources.connectionHeader())
          // a connector's (connection "more:<id>"): its connector's icon and tile, as Connections draws its row
          val cx = Connect.moreId(c.id)
          addCard(listOf(if (cx != null) valued(R.id.btn_suslikSourceConnection, extensionIcon(cx), c.title.ifEmpty { cx }, MemorySources.connectionLine(), extensionTile(cx))
            else valued(R.id.btn_suslikSourceConnection, connectIcon(c.id), SusConnect.title(c.id, c.title), MemorySources.connectionLine(), connectTile(c.id).takeIf { it != 0 } ?: GREY)))
        }
        Section.UPLOAD -> {
          val u = s.upload!!
          addHeader(MemorySources.uploadHeader())
          addCard(listOf(action(R.id.btn_suslikSourceUpload, R.drawable.baseline_file_upload_24, MemorySources.uploadTitle(u), UPLOAD)))
          if (u.help.isNotEmpty()) note(u.help)
        }
        Section.NOTES -> {
          addHeader(MemorySources.notesHeader())
          MemorySources.notesShown(s).forEach { note(it) }
        }
        Section.DANGER -> {
          // set apart: more space above it than between the other parts
          add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
          addHeader(MemorySources.dangerHeader())
          // never queued: offline it is off, and says why
          addCard(listOf(action(R.id.btn_suslikSourceRemove, R.drawable.baseline_delete_forever_24, MemorySources.removeTitle(), if (offline) GREY else RED,
            if (offline) ColorId.textLight else ColorId.textNegative)))
          note(if (offline) MemorySourcesQueue.removeNeedsServer() else MemorySources.removeNote(s))
          actionNote(s, last, section)
        }
      }
    }
    // a finished removal is shown even once the danger zone is gone (nothing left to remove)
    if (last == MemorySources.REMOVE && Section.DANGER !in sections && Section.NAMESPACES !in sections) actionNote(s, last, Section.DANGER)
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
  }

  /** [value], marked as waiting while its change ([key]) is not sent yet. */
  private fun marked(value: String, waiting: Set<String>, key: String) = if (key in waiting) MemorySourcesQueue.pending(value) else value

  // feature: memory.sources.settings
  private fun memoryRows(s: MemorySources.Source, waiting: Set<String>): List<ListItem> {
    val m = s.memory!!
    return MemorySources.memoryRows(s).mapNotNull { r ->
      when (r) {
        MemoryRow.SWITCH -> toggle(R.id.btn_suslikSourceMemory, R.drawable.baseline_psychology_24, MemorySources.memorySwitch(),
          if ("memory" in waiting) MemorySourcesQueue.pending(MemorySourcesQueue.onOff(m.on == true)) else MemorySources.memorySwitchLine(s, m.on == true),
          MEMORY, m.on == true, "memory" in waiting)
        MemoryRow.SCHEDULE -> valued(R.id.btn_suslikSourceInfo, R.drawable.baseline_schedule_24, MemorySources.scheduleTitle(), MemorySources.schedule(s), MEMORY)
        MemoryRow.SINCE -> valued(R.id.btn_suslikSourceSince, R.drawable.baseline_date_range_24, MemorySources.sinceTitle(),
          marked(MemorySources.sinceValue(m.since), waiting, "since"), MEMORY, if ("since" in waiting) ColorId.textNeutral else 0)
        MemoryRow.PRIORITY -> valued(R.id.btn_suslikSourcePriority, R.drawable.baseline_signal_cellular_alt_24, MemorySources.priorityTitle(),
          marked(MemorySources.priority(m.priority), waiting, "priority"), MEMORY, if ("priority" in waiting) ColorId.textNeutral else 0)
        MemoryRow.LAST_RUN -> lastRunRow(MemorySources.memoryLastRun(s)!!, MEMORY, MemorySources.lastRunTitle(null))
        // its own line under the card (a sentence: a text view wraps it whole)
        MemoryRow.WAITS -> null
        MemoryRow.FEED_NOW -> action(R.id.btn_suslikSourceFeedNow, R.drawable.baseline_update_24, MemorySources.feedNow(), MEMORY)
      }
    }
  }

  private fun backupRows(s: MemorySources.Source, waiting: Set<String>): List<ListItem> {
    val b = s.backup!!
    val tile = if (b.isSync) SYNC else BACKUP
    var phone = 0
    return MemorySources.backupRows(s).flatMap { r ->
      if (r == BackupRow.ACCOUNTS && b.accountChoices.isNotEmpty()) return@flatMap b.accountChoices.map { account ->
        val pending = "backupAccount:" + account.label in waiting
        val status = if (pending) MemorySourcesQueue.pending(MemorySourcesQueue.onOff(account.enabled))
          else if (account.enabled) "Included in backups" else "Excluded from backups"
        ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, R.id.btn_suslikSourceAccount,
          R.drawable.baseline_email_24, account.email, false)
          .setData(Cell(account.email, status, tile, if (pending) ColorId.textNeutral else 0, key = account))
      }
      listOf(when (r) {
        BackupRow.SWITCH -> toggle(R.id.btn_suslikSourceBackup, if (b.isSync) R.drawable.baseline_sync_24 else R.drawable.baseline_cloud_done_24, MemorySources.backupSwitch(b),
          if ("backup" in waiting) MemorySourcesQueue.pending(MemorySourcesQueue.onOff(b.on)) else MemorySources.backupSwitchLine(b, b.on),
          tile, b.on, "backup" in waiting)
        BackupRow.LAST_RUN -> lastRunRow(b.lastRun!!, tile, MemorySources.lastRunTitle(b))
        BackupRow.NEWEST -> valued(R.id.btn_suslikSourceInfo, R.drawable.baseline_today_24, MemorySources.newestTitle(b), me.jagajaga.suslik.core.GraphText.date(b.newest, today) ?: b.newest, tile)
        BackupRow.PHONE -> {
          val p = b.phones[phone++]
          valued(R.id.btn_suslikSourceInfo, R.drawable.baseline_phone_24, p.phone, MemorySources.phoneLine(p, today), tile, if (p.needsKey) ColorId.textNegative else 0)
        }
        BackupRow.ACCOUNTS -> info(R.id.btn_suslikSourceInfo, MemorySources.accountsTitle(), b.accounts.joinToString("\n"), R.drawable.baseline_email_24, tile)
        BackupRow.RUN_NOW -> action(R.id.btn_suslikSourceRunNow, R.drawable.baseline_sync_24, MemorySources.runNow(b), tile)
      })
    }
  }

  private fun lastRunRow(r: MemorySources.Run, tile: Int, title: String) =
    valued(R.id.btn_suslikSourceInfo, R.drawable.baseline_history_24, title, MemorySources.lastRun(r, now, ZoneId.systemDefault(), h24), tile,
      if (!r.ok && !r.running) ColorId.textNegative else 0)

  /** A view-only scope row: its title and value, its rule and items (a long list folded until tapped). */
  private fun scopeRow(sc: MemorySources.Scope): ListItem {
    val open = expanded.contains(sc.id)
    val lines = MemorySources.scopeLines(source, sc, open)
    // a count alone: one line, no empty line under it
    if (lines.isEmpty()) return ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikSourceInfo, 0, MemorySources.scopeTitle(sc, today), false).setData(Cell(MemorySources.scopeTitle(sc, today)))
    return ListItem(ListItem.TYPE_INFO_MULTILINE, if (MemorySources.foldable(sc)) R.id.btn_suslikSourceScope else R.id.btn_suslikSourceInfo, 0, "", false)
      .setData(Cell(MemorySources.scopeTitle(sc, today), lines = lines, key = sc.id))
  }

  /**
   * A line of text between cards, wrapped by its own text view to whatever width the screen has: never broken by a
   * count of characters (a sentence broken mid-way on wider screens, Garmin's page 5 Dec 2026). Its dates and its last
   * two words are kept whole ([MemorySources.note]).
   */
  private fun MutableList<ListItem>.note(text: String, color: Int = 0) = addNote(MemorySources.note(text), color)

  /** An action asked while offline: its line until it is sent. */
  private fun MutableList<ListItem>.pendingNote(s: MemorySources.Source, waiting: Set<String>, action: String) {
    if (action in waiting) note(MemorySourcesQueue.pendingAction(action, s.backup), ColorId.textNeutral)
  }

  /** The last action's line, under the part it belongs to. */
  private fun MutableList<ListItem>.actionNote(s: MemorySources.Source, last: String?, section: Section) {
    if (last == null || MemorySources.actionSection(last) != section) return
    val a = s.actions[last] ?: return
    note(MemorySources.actionLine(last, a, s.backup, now, ZoneId.systemDefault(), h24), if (MemorySources.actionFailed(a)) ColorId.textNegative else 0)
  }

  private fun valued(id: Int, icon: Int, title: String, value: String, tile: Int, color: Int = 0) =
    ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, id, icon, title, false).setData(Cell(title, value, tile, color))

  private fun toggle(id: Int, icon: Int, title: String, value: String, tile: Int, on: Boolean, pending: Boolean) =
    ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER, id, icon, title, false).setData(Cell(title, value, tile, if (pending) ColorId.textNeutral else 0, key = on))

  private fun action(id: Int, icon: Int, title: String, tile: Int, textColor: Int = 0): ListItem {
    val item = ListItem(ListItem.TYPE_SETTING, id, icon, title, false).setData(Cell(title, tile = tile))
    if (textColor != 0) item.setTextColorId(textColor)
    return item
  }

  private fun info(id: Int, title: String, lines: String, icon: Int, tile: Int, key: Any? = null) =
    ListItem(ListItem.TYPE_INFO_MULTILINE, id, icon, "", false).setData(Cell(title, lines = lines, tile = tile, key = key))

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    val c = item.data as? Cell ?: return
    view.setSuslikIconTile(if (item.iconResource != 0) c.tile else 0)
    when (item.viewType) {
      ListItem.TYPE_INFO_MULTILINE -> {
        view.setSuslikProgress(-1f)
        view.setText(TextWrapper(c.title, Paints.robotoStyleProvider(16f), TextColorSets.Regular.NORMAL))
        view.setAllowMultiLineName(true)
        view.setName(c.lines ?: "")
        view.contentDescription = listOfNotNull(c.title, c.lines?.takeIf { it.isNotEmpty() }?.replace('\n', ' ')).joinToString(". ")
        view.requestLayout()
      }
      ListItem.TYPE_VALUED_SETTING_COMPACT, ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER -> {
        view.setData(c.value)
        view.setDataColorId(c.color)
        view.contentDescription = c.title + ", " + c.value
        if (item.viewType == ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER) {
          view.toggler.setRadioEnabled((c.key as? MemorySources.BackupAccount)?.enabled ?: (c.key == true), isUpdate)
        }
      }
      else -> view.contentDescription = c.title
    }
  }

  // ---------------------------------------------------------------- taps

  override fun onClick(v: View) {
    val item = v.tag as? ListItem
    val s = source
    when (v.id) {
      R.id.btn_suslikSourceMemory -> s.memory?.let { send(MemorySources.setMemory(s.id, it.on != true)) }
      R.id.btn_suslikSourceAccount -> ((item?.data as? Cell)?.key as? MemorySources.BackupAccount)?.let {
        send(MemorySources.setGmailAccount(it, !it.enabled))
      }
      R.id.btn_suslikSourceBackup -> s.backup?.let { send(MemorySources.setBackup(s.id, !it.on)) }
      R.id.btn_suslikSourceSince -> pickSince()
      R.id.btn_suslikSourcePriority -> pickPriority()
      R.id.btn_suslikSourceFeedNow -> send(MemorySources.act(s.id, MemorySources.FEED_NOW))
      R.id.btn_suslikSourceRunNow -> send(MemorySources.act(s.id, MemorySources.BACKUP_NOW))
      R.id.btn_suslikSourceFix -> MemorySources.fix(s)?.let { send(it) }
      R.id.btn_suslikSourceScope -> ((item?.data as? Cell)?.key as? String)?.let { id ->
        if (!expanded.remove(id)) expanded.add(id)
        rebuild()
      }
      R.id.btn_suslikSourceConnection -> s.connection?.let { openConnection(it.id) }
      R.id.btn_suslikSourceUpload -> s.upload?.let { pickUpload(it) }
      R.id.btn_suslikSourceRemove -> {
        if (offline) {
          UI.showToast(MemorySourcesQueue.removeNeedsServer(), Toast.LENGTH_SHORT)
          return
        }
        if (SusDemo.isActive) android.util.Log.i("Suslik", "memory source confirm ${s.id}: " + MemorySources.removeQuestion(s))
        confirm(MemorySources.removeQuestion(s), MemorySources.removeAction(), R.drawable.baseline_delete_forever_24) { send(MemorySources.remove(s)) }
      }
      R.id.btn_suslikSourceNamespace -> ((item?.data as? Cell)?.key as? MemorySources.Namespace)?.let { n ->
        if (offline) {
          UI.showToast(MemorySourcesQueue.removeNeedsServer(), Toast.LENGTH_SHORT)
          return
        }
        if (SusDemo.isActive) android.util.Log.i("Suslik", "memory source confirm ${s.id}/${n.ns}: " + MemorySources.removeNamespaceQuestion(n))
        confirm(MemorySources.removeNamespaceQuestion(n), MemorySources.removeAction(), R.drawable.baseline_delete_forever_24) { send(MemorySources.remove(s, n)) }
      }
    }
  }

  private fun pickPriority() {
    val m = source.memory ?: return
    val ids = intArrayOf(R.id.btn_suslikOption0, R.id.btn_suslikOption1, R.id.btn_suslikOption2)
    val icons = IntArray(3) { if (MemorySources.PRIORITIES[it] == m.priority) R.drawable.baseline_check_24 else R.drawable.baseline_signal_cellular_alt_24 }
    showOptions(MemorySources.priorityQuestion(), ids, MemorySources.PRIORITIES.map { MemorySources.priority(it) }.toTypedArray(), null, icons) { _, id ->
      val p = MemorySources.PRIORITIES.getOrNull(ids.indexOf(id))
      if (p != null && p != m.priority) send(MemorySources.setPriority(source.id, p))
      true
    }
  }

  /** The start date: Telegram X's date picker (the system's, in the app's theme), from his oldest day to today; Everything clears it. */
  private fun pickSince() {
    val m = source.memory ?: return
    val c = java.util.Calendar.getInstance()
    fun parse(day: String?): java.util.Calendar? = day?.takeIf { it.length >= 10 }?.let {
      runCatching { java.util.Calendar.getInstance().apply { clear(); set(it.substring(0, 4).toInt(), it.substring(5, 7).toInt() - 1, it.substring(8, 10).toInt(), 12, 0) } }.getOrNull()
    }
    (parse(m.since) ?: parse(source.oldest))?.let { c.timeInMillis = it.timeInMillis }
    val dialog = android.app.DatePickerDialog(context(), Theme.dialogTheme(), { _, y, mo, d ->
      send(MemorySources.setSince(source.id, MemorySources.day(y, mo + 1, d)))
    }, c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH), c.get(java.util.Calendar.DAY_OF_MONTH))
    dialog.setTitle(MemorySources.sinceQuestion())
    dialog.setButton(android.content.DialogInterface.BUTTON_NEUTRAL, MemorySources.everything()) { _, _ ->
      if (m.since != null) send(MemorySources.setSince(source.id, null))
    }
    dialog.datePicker.maxDate = System.currentTimeMillis()
    parse(source.oldest)?.let { runCatching { dialog.datePicker.minDate = it.timeInMillis - 86_400_000L } }
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory source since picker ${source.id}")
    ViewSupport.showDatePicker(dialog)
  }

  /** Its sign-in: the connection's own page, or Connections when it is a switch there. */
  private fun openConnection(id: String) {
    val c = SusConnect.overview?.get(id)
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory source connection $id")
    // feature: connect.list
    // A connector's source: its extension's sheet when the server has it, else its old connector sheet.
    Connect.moreId(id)?.let {
      if (SusExtensionRouter.has(it)) SusExtensionRouter.open(this, it) else navigateTo(SusConnectorController(context(), tdlib, it))
      return
    }
    // feature: connect.google_setup
    // Gmail, Calendar, Contacts while Google is not connected: the guided Google setup.
    if (id == "google" && c != null && c.state != "connected" && c.runningLogin() == null) {
      me.jagajaga.suslik.connect.SusGoogleSetup.open(this)
      return
    }
    if (c != null && !c.isToggle()) navigateTo(SusConnectionController(context(), tdlib, id))
    else navigateTo(SusConnectionsController(context(), tdlib))
  }

  /**
   * A Timeline export: the system's file picker, then a new chat with the file attached and a line saying what it is, as
   * a file shared from another app: he sends it (the assistant takes the export into memory within 15 minutes). The
   * chat's attachment upload is the one every file uses.
   */
  private fun pickUpload(u: MemorySources.Upload) {
    val activity = context() as? BaseActivity ?: return
    MediaBottomFilesController.openSystemPicker(activity, null) { uris ->
      if (isDestroyed || uris.isEmpty()) return@openSystemPicker
      me.jagajaga.suslik.ui.SusShareIn.toNewChat(this, uris.toList(), MemorySources.uploadMessage(u))
    }
  }

  // ---------------------------------------------------------------- the server

  /**
   * Sends [r]: through the store's queue (drawn at once as set, sent now or when the server can be reached), or, for
   * removing, straight to the server (its answer shown; a refusal said).
   */
  private fun send(r: MemorySources.Request) {
    if (SusSourcesStore.enqueue(context(), r)) {
      rebuild()
      flush()
      return
    }
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory source send ${r.method} ${r.path} ${r.body}")
    tdlib.client().send(SusFunctions.Api(r.method, r.path, r.body)) { answer ->
      val s = (answer as? TdApi.Text)?.let { runCatching { MemorySources.parseSource(it.text) }.getOrNull() }
      UI.post {
        if (isDestroyed) return@post
        if (s == null) {
          val e = answer as? TdApi.Error
          if (e != null && MemorySourcesQueue.unreachable(e.code)) offline = true
          UI.showToast(if (offline) MemorySourcesQueue.removeNeedsServer() else me.jagajaga.suslik.core.PlainReason.of(answer, me.jagajaga.suslik.core.PlainReason.UNREADABLE), Toast.LENGTH_LONG)
          rebuild()
          return@post
        }
        SusSourcesStore.keepSource(context(), s)
        show(s)
      }
    }
  }

  /** What waits is sent; offline, tried again every [MemorySourcesQueue.RETRY_MS] while the page is open. */
  private fun flush() {
    UI.removePendingRunnable(retry)
    SusSourcesStore.flush(context(), tdlib, answered = { s -> if (!isDestroyed && s.id == server.id) show(s) }, refused = { msg ->
      if (!isDestroyed) UI.showToast(msg, Toast.LENGTH_LONG)
    }) { reached ->
      if (isDestroyed) return@flush
      if (!reached) {
        offline = true
        rebuild()
        if (isFocused) UI.post(retry, MemorySourcesQueue.RETRY_MS)
      } else {
        rebuild()
      }
    }
  }

  private fun show(s: MemorySources.Source) {
    server = s
    savedAt = System.currentTimeMillis()
    offline = false
    if (SusDemo.isActive) android.util.Log.i("Suslik", "memory source shown ${s.id} status=${s.status} memory=${s.memory?.on} backup=${s.backup?.on} since=${s.memory?.since} priority=${s.memory?.priority} episodes=${s.episodes}")
    rebuild()
    schedule()
  }

  /** GET /:id, the page's refresh (on coming back, and every 3 s while an action is under way). */
  private fun load() {
    if (asking || isDestroyed) return
    asking = true
    tdlib.client().send(SusFunctions.Api("GET", MemorySources.path(source.id), null)) { answer ->
      val s = (answer as? TdApi.Text)?.let { runCatching { MemorySources.parseSource(it.text) }.getOrNull() }
      UI.post {
        asking = false
        if (isDestroyed) return@post
        // a failed refresh keeps what is on screen, and says it is offline
        if (s != null) {
          SusSourcesStore.keepSource(context(), s)
          show(s)
          if (!queue.isEmpty) flush()
        } else {
          if ((answer as? TdApi.Error)?.code?.let { MemorySourcesQueue.unreachable(it) } == true && !offline) {
            offline = true
            rebuild()
          }
          schedule()
        }
      }
    }
  }

  private fun schedule() {
    UI.removePendingRunnable(poll)
    if (!isDestroyed && isFocused && MemorySources.busy(source)) UI.post(poll, MemorySources.POLL_MS)
  }

  override fun onReady() {
    getRecyclerView().itemAnimator = null // rows change in place
    // drawn from what the list had (kept on the phone); asked again behind it, and what waits is sent
    load()
  }

  private var focusedOnce = false

  override fun onFocus() {
    super.onFocus()
    if (focusedOnce) load()
    focusedOnce = true
  }

  override fun onBlur() {
    super.onBlur()
    UI.removePendingRunnable(poll)
    UI.removePendingRunnable(retry)
    followAway()
  }

  override fun destroy() {
    super.destroy()
    UI.removePendingRunnable(poll)
    UI.removePendingRunnable(retry)
    followAway()
  }

  /**
   * An action still queued or running when this page goes (another page over it, or closed): followed on until its
   * outcome ([SusFollow]), the source kept on the phone each time, so this page, Data health and the Memory page show
   * how it ended when they open.
   */
  private fun followAway() {
    val s = source
    if (!MemorySources.busy(s)) return
    val app = context().applicationContext
    val id = s.id
    val client = tdlib.client()
    me.jagajaga.suslik.ui.SusFollow.follow("source:$id", me.jagajaga.suslik.core.ActionStatus.running(System.currentTimeMillis() / 1000),
      MemorySources.POLL_MS, 30 * 60_000L) { done ->
      client.send(SusFunctions.Api("GET", MemorySources.path(id), null)) { answer ->
        val next = (answer as? TdApi.Text)?.let { runCatching { MemorySources.parseSource(it.text) }.getOrNull() }
        UI.post {
          if (next != null) SusSourcesStore.keepSource(app, next)
          val now = System.currentTimeMillis() / 1000
          done(if (next == null || MemorySources.busy(next)) null
            else MemorySources.lastAction(next, now)?.let { k -> next.actions[k]?.let { MemorySources.actionStatus(k, it) } }
              ?: me.jagajaga.suslik.core.ActionStatus.done(now, null))
        }
      }
    }
  }

  companion object {
    private val RED = 0xFFE5484D.toInt()
    private val GREY = 0xFF8E99A4.toInt()
    private val AMBER = 0xFFF5A33A.toInt()
    private val MEMORY = 0xFF8B6CE0.toInt()
    private val BACKUP = 0xFF3390EC.toInt()
    private val SYNC = 0xFF22B3A0.toInt()
    private val UPLOAD = 0xFFFF8A3D.toInt()

    /**
     * A state's tile (`state.feed`, or a catalog status for what the sources list does not have), here and on Data
     * health's rows: behind or failed red, current green, read directly violet, not in memory yet or running amber,
     * the rest grey.
     */
    fun statusTile(feed: String): Int = when (feed) {
      "behind", "failed", "stale" -> RED; "current", "ok" -> 0xFF4CAF50.toInt(); "direct", "outside" -> 0xFF8B6CE0.toInt()
      "waiting", "running" -> AMBER; else -> GREY
    }

    fun sourceIcon(id: String) = when (id) {
      "telegram" -> R.drawable.baseline_chat_bubble_24
      "whatsapp" -> R.drawable.baseline_phone_24
      "gmail" -> R.drawable.baseline_email_24
      "meetings" -> R.drawable.baseline_mic_24
      "calendar" -> R.drawable.baseline_today_24
      "contacts" -> R.drawable.baseline_contact_phone_24
      "notes" -> R.drawable.baseline_description_24
      "location" -> R.drawable.baseline_location_on_24
      // an extension's source (garmin, slack): its description's icon, as Connections draws its row
      else -> describedIcon(id) ?: R.drawable.baseline_storage_24
    }

    private fun fixIcon(action: String) = when (action) {
      "memory-on" -> R.drawable.baseline_psychology_24
      MemorySources.FEED_NOW -> R.drawable.baseline_update_24
      else -> R.drawable.baseline_sync_24
    }
  }
}

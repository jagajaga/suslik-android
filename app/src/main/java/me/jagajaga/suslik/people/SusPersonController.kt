/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager.widget.PagerAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusLinks
import me.jagajaga.suslik.ui.SusProfilePager
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.data.TGFoundMessage
import org.thunderdog.challegram.loader.AvatarReceiver
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.navigation.ComplexHeaderView
import org.thunderdog.challegram.navigation.HeaderButton
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.Menu
import org.thunderdog.challegram.navigation.MoreDelegate
import org.thunderdog.challegram.navigation.NavigationController
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.navigation.ViewPagerHeaderViewCompact
import org.thunderdog.challegram.navigation.ViewPagerTopView
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibUi
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.SettingHolder
import org.thunderdog.challegram.ui.SettingsAdapter
import org.thunderdog.challegram.unsorted.Size
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView
import org.thunderdog.challegram.widget.ShadowView
import org.thunderdog.challegram.widget.rtl.RtlViewPager
import tgx.td.MessageId
import me.vkryl.android.widget.FrameLayoutFix
import androidx.core.graphics.ColorUtils

/**
 * A person's page (design 09), built like Telegram X's profile: the big header in their colour (photo-style,
 * collapsing into the bar as the page scrolls) with name and "company · last met <date>", the chat button,
 * and tabs INFO / MEETINGS / CHATS / NOTES swiped like shared media. Each tab is a Telegram X list; the
 * visible one drives the header, and the others follow it when switched to.
 */
// feature: people.person
class SusPersonController(context: Context, tdlib: Tdlib) : SusProfilePager(context, tdlib), View.OnLongClickListener {

  private var personId = ""
  private var startTab: Int? = null

  fun setPerson(id: String, tab: String? = null): SusPersonController {
    personId = id
    startTab = TABS.indexOf(tab).takeIf { it >= 0 }
    return this
  }

  override fun getId(): Int = R.id.controller_suslikPerson
  override fun getMenuId(): Int = R.id.menu_suslikPerson
  override fun getFloatingButtonId(): Int = R.drawable.baseline_chat_bubble_24

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var page: PersonPage? = null
  private var error: String? = null
  private var mentions: List<TdApi.Message>? = null
  private var notes: List<NoteEntry>? = null
  /** What the records say about them (the Info tab's dossier); null until the first answer. */
  private var dossier: me.jagajaga.suslik.core.PersonDossier? = null
  private var dossierError: String? = null
  private var dossierJob: kotlinx.coroutines.Job? = null
  /** The voice section, folded under one row at the bottom of Info. */
  private var voiceOpen = false

  /** One line of the dossier on the Info tab (the row's data). */
  private class DossierRow(val kind: String, val item: me.jagajaga.suslik.core.PersonDossier.Item? = null,
                           val contact: me.jagajaga.suslik.core.PersonDossier.Contact? = null, val value: String = "") {
    /** The wrapping text of a who / fact / thread row (TYPE_INFO_MULTILINE draws one line without it). */
    var wrapper: org.thunderdog.challegram.util.text.TextWrapper? = null
  }

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_suslikPerson) header.addMoreButton(menu, this)
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    if (id == R.id.menu_btn_more) {
      showMore(intArrayOf(R.id.btn_suslikDossierRefresh, R.id.btn_suslikPersonEdit, R.id.btn_suslikPersonMap),
        arrayOf(tr("Refresh what we know", "Обновить сведения"), tr("Edit: name, other names", "Изменить: имя, другие имена"), tr("Meetings on the map", "Встречи на карте")), 0)
    }
  }

  override fun onMoreItemPressed(id: Int) {
    if (id == R.id.btn_suslikDossierRefresh) loadDossier(refresh = true)
    if (id == R.id.btn_suslikPersonEdit) page?.let { SusPersonEdit.show(this, it) { load() } }
    if (id == R.id.btn_suslikPersonMap) link(SusLink.mapOfPerson(page?.voiceId ?: personId))
  }

  override fun tabTitles(): List<String> = TABS.indices.map { tabTitle(it) }
  override fun startTab(): Int = startTab ?: TAB_MEETINGS

  /**
   * A naming about this person (picked as them, their voice, or ending as them) running or just over: a bar on top of
   * Info and Meetings, "Matching voice in 3 meetings…" while it runs.
   */
  private fun namingEntry(): me.jagajaga.suslik.core.VoiceNaming.Entry? {
    val s = SusNaming.store()
    return (s.forPerson(personId) + (page?.voiceId?.let { s.forPerson(it) } ?: emptyList())).maxByOrNull { it.startedAt }
  }

  private fun namingRows(): List<ListItem> {
    val e = namingEntry() ?: return emptyList()
    return listOf(ListItem(ListItem.TYPE_SHADOW_TOP), ListItem(ROW_NAMING, R.id.btn_suslikMeetingNaming).setData(e.id), ListItem(ListItem.TYPE_SHADOW_BOTTOM))
  }

  private val namingChanged: () -> Unit = { if (!isDestroyed && (page != null || namingEntry() != null)) fill() }

  /** A voice change finished somewhere (a naming sheet, a match confirmed): show the page as it is now. */
  private val voiceChanged: () -> Unit = { if (!isDestroyed) load() }

  override fun onViewReady(content: me.vkryl.android.widget.FrameLayoutFix) {
    sync = me.jagajaga.suslik.cache.SusSync(this, "person").also { it.attach(content) }
    VoiceTaskEvents.add(voiceChanged)
    SusNaming.listen(namingChanged)
    SusNaming.adopt()
    load()
  }

  override fun destroy() {
    super.destroy()
    VoiceTaskEvents.remove(voiceChanged)
    SusNaming.unlisten(namingChanged)
    scope.cancel()
  }

  override fun filledHeader(view: android.widget.TextView) = PeopleText.filledHeader(view, this)

  private fun tabTitle(i: Int) = when (i) {
    TAB_INFO -> tr("Info", "Инфо")
    TAB_MEETINGS -> tr("Meetings", "Встречи")
    TAB_CHATS -> tr("Chats", "Чаты")
    else -> tr("Notes", "Заметки")
  }

  override fun rowHeight(item: ListItem): Int? = when (item.viewType) {
    ROW_CHAT -> if (item.id == R.id.btn_suslikPeopleRow) Screen.dp(80f) else Screen.dp(72f)
    ROW_VOICE -> Screen.dp(76f)
    ROW_SAMPLE -> Screen.dp(84f)
    ROW_NAMING -> Screen.dp(SusNamingBar.RUNNING_DP)
    else -> null
  }

  override fun createRow(type: Int): View = when (type) {
    TYPE_NAMING -> SusNamingBar(this, true).apply {
      layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    TYPE_VOICE -> VoiceSampleView(context()).apply {
      layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(76f))
      ViewSupport.setThemedBackground(this, ColorId.filling, this@SusPersonController)
    }
    TYPE_SAMPLE -> VoiceSampleView(context()).apply {
      layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(84f))
      RippleSupport.setSimpleWhiteBackground(this, this@SusPersonController)
    }
    else -> BetterChatView(context(), tdlib).apply {
      layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(72f))
      Views.setClickable(this)
      RippleSupport.setSimpleWhiteBackground(this, this@SusPersonController)
      setOnClickListener(this@SusPersonController)
      attach()
    }
  }

  override fun bindRow(item: ListItem, view: View) {
    if (view is SusNamingBar) {
      view.bind(SusNaming.store().get(item.data as String), personLine = true)
      return
    }
    view.tag = item
    when (val d = item.data) {
      is MeetingEntry -> (view as BetterChatView).apply {
        layoutParams.height = Screen.dp(80f)
        setSubtitleLines(2)
        val emoji = d.emoji
        setAvatar(null, if (emoji != null) AvatarPlaceholder.Metadata(PeopleText.accent(tdlib, d.id, d.accent), Letters(emoji))
          else AvatarPlaceholder.Metadata(PeopleText.accent(tdlib, d.id, d.accent), R.drawable.baseline_graphic_eq_24))
        setTitle(d.title)
        contentDescription = d.title // the row is drawn: say what it is
        setTime(d.start?.let { PeopleText.date(context(), it) })
        setSubtitle(d.summary ?: listOfNotNull(d.durationS?.let { me.jagajaga.meetingsync.Clock.format(it) }, d.place).joinToString(" · "))
      }
      is TdApi.Message -> (view as BetterChatView).apply {
        layoutParams.height = Screen.dp(72f)
        setSubtitleLines(1)
        tdlib.chat(d.chatId)?.let { chat -> setMessage(TGFoundMessage(tdlib, TdApi.ChatListMain(), chat, d, searchQuery())) }
      }
      is VoiceSample -> (view as VoiceSampleView).let { row ->
        val p = page ?: return
        row.bind(d.source, sampleCaption(d)) { PeopleData.sampleClip(context(), d) }
        row.setPlayable(VoiceSamples.audioPath(d) != null)
        row.setRow(VoiceSamples.title(d, tr("Telegram voice note", "Голосовое из Telegram"), tr("Recording", "Запись"))) {
          SusVoiceActions.sample(this, p, d, { row.play() }) { load() }
        }
      }
      is PersonPage -> (view as VoiceSampleView).also { it.setRow(null, null); it.setPlayable(true) }.bind(d.voiceId ?: d.id, tr("Sample", "Образец") + " · " + People.clipsLine(d.clips, d.clipMeetings,
        { tr(People.en(it, "clip", "clips"), People.ru(it, "фрагмент", "фрагмента", "фрагментов")) },
        { tr("from " + People.en(it, "meeting", "meetings"), "из " + People.ru(it, "встречи", "встреч", "встреч")) })) {
        PeopleData.sample(context(), d.voiceId ?: d.id)
      }
    }
  }

  private fun sampleCaption(s: VoiceSample) = VoiceSamples.caption(s, { PeopleText.date(context(), it) }, { me.jagajaga.meetingsync.Clock.format(it) },
    { tr("match $it%", "совпадение $it%") }, tr("confirmed", "подтверждён"), tr("linked only", "только связан"))

  /** Demo captures (suslik://settings/demo-voice-sample): the first sample's option sheet. */
  fun demoSampleSheet() {
    val p = page ?: return
    val s = p.samples.firstOrNull() ?: return
    SusVoiceActions.sample(this, p, s, {}) {}
  }

  private fun searchQuery() = page?.let { People.searchNames(it.name, it.aliases).firstOrNull() } ?: ""

  override fun bindSetting(item: ListItem, view: SettingView) {
    // Telegram X's info rows take no long-press; the dossier's do ("Not right", "Not them").
    view.setOnLongClickListener(if (item.data is DossierRow) this else null)
    when (val d = item.data) {
      is Contact -> view.setData(d.value)
      is DossierRow -> {
        if (item.viewType == ListItem.TYPE_INFO_MULTILINE) {
          val w = d.wrapper ?: org.thunderdog.challegram.util.text.TextWrapper(d.value, org.thunderdog.challegram.tool.Paints.robotoStyleProvider(16f),
            org.thunderdog.challegram.util.text.TextColorSets.Regular.NORMAL).also { d.wrapper = it }
          view.setText(w)
        } else {
          view.setData(d.value)
        }
        view.contentDescription = d.value // the rows draw their text; the dump and screen readers get it here
      }
      is NoteEntry -> view.setData(d.path.substringBeforeLast('/', "").ifEmpty { tr("Vault", "Хранилище") })
      is String -> view.setData(d)
    }
  }

  // ---------------------------------------------------------------- data

  /** "Updating…" / "Couldn't update" over the saved page. */
  private var sync: me.jagajaga.suslik.cache.SusSync? = null

  /** The page the phone saved at once (no spinner over it), then the server's in place. */
  private fun load() {
    scope.launch {
      var stale = false
      var extras = false
      if (page == null) PeopleData.cachedPerson(context(), personId)?.let { (saved, old) ->
        page = saved
        stale = old
        android.util.Log.i("Suslik", "people: person $personId from cache, ${saved.meetings.size} meetings" + if (old) " (stale)" else "")
        shown(saved)
        extras = true
        loadExtras(saved)
      }
      if (page != null) { sync?.shown(true); sync?.begin(stale, PeopleData.personSavedAt(personId)) }
      runCatching { PeopleData.person(context(), personId) }
        .onSuccess { fresh ->
          error = null
          sync?.done()
          if (fresh != page) { page = fresh; shown(fresh) }
          if (!extras) loadExtras(fresh)
        }
        .onFailure {
          if (it is kotlinx.coroutines.CancellationException) return@onFailure // the screen closed
          android.util.Log.w("Suslik", "people: person $personId", it)
          val message = it.message ?: it.javaClass.simpleName
          if (page == null) { error = me.jagajaga.suslik.cache.SusNet.words(message, message); showHeader(); fill() } else sync?.failed(message) { load() }
        }
    }
  }

  private fun shown(p: PersonPage) {
    showHeader()
    fill()
    if (startTab == null && p.meetings.isEmpty()) selectTab(TAB_INFO, false)
  }

  /** What the page finds elsewhere: chats mentioning them, the records' dossier, the vault's notes. */
  private fun loadExtras(p: PersonPage) {
    scope.launch {
      mentions = runCatching { PeopleData.mentions(tdlib, People.searchNames(p.name, p.aliases)) }
        .onFailure { android.util.Log.w("Suslik", "people: mentions", it) }.getOrDefault(emptyList())
      fill()
    }
    loadDossier(refresh = false)
    if (SusDemo.isActive) notes = PeopleDemo.notes(p.id)
    else scope.launch {
      notes = runCatching { PeopleData.notes(p) }.onFailure { android.util.Log.w("Suslik", "people: notes", it) }.getOrDefault(emptyList())
      fill()
    }
  }

  /** The dossier; while the gateway is still reading the records, asked again every few seconds (for up to 2 minutes). */
  private fun loadDossier(refresh: Boolean) {
    val p = page ?: return
    dossierJob?.cancel()
    dossierJob = scope.launch {
      var first = refresh
      for (attempt in 0 until 30) {
        val r = runCatching { PeopleData.dossier(p, first) }
        first = false
        r.onSuccess { dossier = it; dossierError = null }.onFailure {
          android.util.Log.w("Suslik", "people: dossier", it)
          dossierError = it.message ?: it.javaClass.simpleName
        }
        fill()
        android.util.Log.i("Suslik", "dossier: ${dossier?.status} facts=${dossier?.facts?.size} threads=${dossier?.threads?.size}")
        if (dossier?.building() != true) break
        kotlinx.coroutines.delay(4000)
      }
    }
  }

  private fun showHeader() {
    val p = page
    if (p == null) {
      setHeader(tr("Person", "Человек"), error ?: "")
      return
    }
    val subtitle = listOfNotNull(p.company, p.lastMet?.let { tr("last met ", "виделись ") + PeopleText.date(context(), it) }
      ?: PeopleText.meetings(p.meetings.size).takeIf { p.meetings.isNotEmpty() }).joinToString(" · ")
    setHeader(p.name, subtitle)
    setCover(PeopleText.accent(tdlib, p.id, p.accent), Letters(People.initials(p.name)))
  }

  private fun empty(text: String) = listOf(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL), ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, text, false))

  private fun fill() {
    val p = page
    if (p == null) {
      val e = error ?: return
      TABS.indices.forEach { setRows(it, empty(e)) }
      return
    }
    val bar = namingRows()
    setRows(TAB_INFO, bar + infoRows(p))
    setRows(TAB_MEETINGS, bar + if (p.meetings.isEmpty()) empty(tr("No recordings with them yet", "Записей с этим человеком пока нет"))
      else p.meetings.flatMapIndexed { i, m -> listOfNotNull(if (i > 0) ListItem(ListItem.TYPE_SEPARATOR) else null,
        ListItem(ROW_CHAT, R.id.btn_suslikPeopleRow).setData(m)) } + ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    val chats = mentions
    setRows(TAB_CHATS, when {
      chats == null -> emptyList()
      chats.isEmpty() -> empty(tr("Not mentioned in any chat yet", "Пока не упоминается в чатах"))
      else -> chats.flatMapIndexed { i, m -> listOfNotNull(if (i > 0) ListItem(ListItem.TYPE_SEPARATOR) else null, ListItem(ROW_CHAT, R.id.btn_suslikPersonOther).setData(m)) } + ListItem(ListItem.TYPE_SHADOW_BOTTOM)
    })
    val n = notes
    setRows(TAB_NOTES, when {
      n == null -> emptyList()
      n.isEmpty() -> empty(tr("No notes about them yet", "Заметок о человеке пока нет"))
      else -> buildList {
        val own = n.filter { it.own }
        val linked = n.filter { !it.own }
        own.forEach { add(noteRow(it)) }
        if (linked.isNotEmpty()) {
          if (own.isNotEmpty()) {
            add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
            add(ListItem(ListItem.TYPE_SHADOW_TOP))
          }
          add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Linked from", "Ссылаются"), false).setTextColorId(org.thunderdog.challegram.theme.ColorId.textNeutral))
          linked.forEachIndexed { i, e -> if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR)); add(noteRow(e)) }
        }
        add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      }
    })
  }

  private fun noteRow(n: NoteEntry) = ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikPersonNote, R.drawable.baseline_description_24, n.title, false).setData(n)

  /**
   * Info: what we know about them, from every record (the dossier) — who they are, facts, the last contact and recent
   * topics, open threads both ways, contacts, what each source holds — then the voice, folded under one row.
   */
  private fun infoRows(p: PersonPage): List<ListItem> = buildList {
    val d = dossier
    val neutral = org.thunderdog.challegram.theme.ColorId.textNeutral
    fun header(text: String) = add(ListItem(ListItem.TYPE_HEADER, 0, 0, text, false).setTextColorId(neutral))
    fun card(rows: List<ListItem>) {
      if (rows.isEmpty()) return
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      rows.forEachIndexed { i, r -> if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR)); add(r) }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    fun info(id: Int, icon: Int, label: String, row: DossierRow) = ListItem(ListItem.TYPE_INFO_MULTILINE, id, icon, label, false).setData(row)
    fun day(iso: String?) = iso?.let { PeopleText.date(context(), it) } ?: ""

    when {
      d == null && dossierError == null -> card(listOf(info(R.id.btn_suslikDossierStatus, R.drawable.baseline_history_24, tr("What we know", "Что известно"),
        DossierRow("status", value = tr("Reading their meetings, notes, emails and messages…", "Читаю встречи, заметки, письма и переписки…")))))
      d == null -> card(listOf(info(R.id.btn_suslikDossierStatus, R.drawable.baseline_info_24, tr("What we know", "Что известно"), DossierRow("status", value = dossierError ?: ""))))
      !d.hasContent() && d.building() -> card(listOf(info(R.id.btn_suslikDossierStatus, R.drawable.baseline_history_24, tr("What we know", "Что известно"),
        DossierRow("status", value = tr("Reading their meetings, notes, emails and messages…", "Читаю встречи, заметки, письма и переписки…")))))
      !d.hasContent() -> card(listOf(info(R.id.btn_suslikDossierStatus, R.drawable.baseline_info_24, tr("What we know", "Что известно"),
        DossierRow("status", value = tr("Nothing on record about them yet.", "О человеке пока ничего не записано.")))))
      else -> {
        if (d.summary.isNotEmpty()) card(listOf(info(R.id.btn_suslikDossierWho, R.drawable.baseline_person_24, tr("Who", "Кто это"), DossierRow("who", value = d.summary))))
        if (d.facts.isNotEmpty()) {
          header(tr("What we know", "Что известно"))
          card(d.facts.map { f -> info(R.id.btn_suslikDossierFact, sourceIcon(d, f), d.sourceLine(f) { day(it) }, DossierRow("fact", f, value = f.text)) })
        }
        val recent = ArrayList<ListItem>()
        d.lastContact?.let { lc ->
          recent += info(R.id.btn_suslikDossierLast, R.drawable.baseline_access_time_24,
            tr("Last contact", "Последний контакт") + " · " + day(d.lastContactDate) + (d.lastContactKind?.let { " · " + kindName(it) } ?: ""), DossierRow("last", lc, value = lc.text))
        }
        if (d.topics.isNotEmpty()) recent += info(R.id.btn_suslikDossierTopics, R.drawable.baseline_forum_24, tr("Talked about recently", "Обсуждали недавно"),
          DossierRow("topics", value = d.topics.joinToString("\n") { "• " + it.text }))
        if (recent.isNotEmpty()) { header(tr("Recent", "Недавно")); card(recent) }
        if (d.threads.isNotEmpty()) {
          header(tr("Open threads", "Открытые вопросы"))
          card(d.threads.map { t ->
            val who = if (t.who == "them") tr("They", "Они") else tr("You", "Вы")
            info(R.id.btn_suslikDossierThread, if (t.who == "them") R.drawable.baseline_arrow_downward_24 else R.drawable.baseline_arrow_upward_24,
              listOf(who, d.sourceLine(t) { day(it) }).filter { it.isNotEmpty() }.joinToString(" · "), DossierRow("thread", t, value = t.text))
          })
        }
      }
    }

    // Contacts: the people registry's, then what the records add (a Telegram account, more addresses).
    val rows = ArrayList<ListItem>()
    p.contacts.forEach { c ->
      val (id, icon, label) = when (c.kind) {
        "phone" -> Triple(R.id.btn_suslikPersonPhone, R.drawable.baseline_phone_24, tr("Mobile", "Мобильный"))
        "email" -> Triple(R.id.btn_suslikPersonEmail, R.drawable.baseline_email_24, tr("Email", "Почта"))
        "telegram" -> Triple(R.id.btn_suslikPersonOther, R.drawable.baseline_alternate_email_24, "Telegram")
        else -> Triple(R.id.btn_suslikPersonOther, R.drawable.baseline_info_24, c.kind.replaceFirstChar { it.uppercase() })
      }
      rows += ListItem(ListItem.TYPE_INFO_SETTING, id, icon, label, false).setData(c)
    }
    d?.let { me.jagajaga.suslik.core.PersonDossier.merge(it.contacts, p.contacts.map { c -> arrayOf(c.kind, c.value) }) }?.forEach { c ->
      val (icon, label) = when (c.kind) {
        "phone" -> R.drawable.baseline_phone_24 to (c.label ?: tr("Mobile", "Мобильный"))
        "email" -> R.drawable.baseline_email_24 to tr("Email", "Почта")
        else -> R.drawable.baseline_alternate_email_24 to "Telegram"
      }
      rows += ListItem(ListItem.TYPE_INFO_SETTING, R.id.btn_suslikDossierContact, icon, label, false).setData(DossierRow("contact", contact = c, value = c.value))
    }
    if (p.aliases.isNotEmpty()) {
      rows += ListItem(ListItem.TYPE_INFO_SETTING, R.id.btn_suslikPersonAliases, R.drawable.baseline_person_24, tr("Also known as", "Другие имена"), false)
        .setData(p.aliases.joinToString(", "))
    }
    if (rows.isNotEmpty()) { header(tr("Contacts", "Контакты")); card(rows) }

    // Where it comes from: what each source holds (meetings open the Meetings tab).
    d?.let { sourcesLine(it) }?.takeIf { it.isNotEmpty() }?.let { line ->
      card(listOf(info(R.id.btn_suslikDossierSources, R.drawable.baseline_layers_24, tr("From", "Источники"), DossierRow("sources", value = line))))
      if (d.updatedAt > 0) add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, tr("Updated ", "Обновлено ") + PeopleText.date(context(), java.time.Instant.ofEpochSecond(d.updatedAt).toString()) +
        tr(" · from ${d.sourceCount} sources. Long-press a line that is wrong.", " · из ${d.sourceCount} источников. Неверную строку — долгим нажатием."), false))
    }

    // The voice, folded: one row; open, the clips it is built from and its fixes.
    if (p.voiceId != null && (p.clips > 0 || p.samples.isNotEmpty())) {
      card(listOf(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikDossierVoice, if (voiceOpen) R.drawable.baseline_keyboard_arrow_up_24 else R.drawable.baseline_keyboard_arrow_down_24,
        tr("Voice", "Голос"), false).setData(DossierRow("voice", value = People.clipsLine(p.clips, p.clipMeetings,
          { tr(People.en(it, "clip", "clips"), People.ru(it, "фрагмент", "фрагмента", "фрагментов")) },
          { tr("from " + People.en(it, "meeting", "meetings"), "из " + People.ru(it, "встречи", "встреч", "встреч")) })))))
      if (voiceOpen) addAll(voiceRows(p))
    }
    if (isEmpty()) addAll(empty(tr("Nothing known about them yet", "О человеке пока ничего не известно")))
  }

  private fun voiceRows(p: PersonPage): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    if (p.clips > 0) add(ListItem(ROW_VOICE, R.id.btn_suslikPersonVoice).setData(p))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    // What the voice is built from: each sample plays in its row; tapping beside the play button opens its fixes.
    if (p.samples.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Built from", "Собран из"), false).setTextColorId(org.thunderdog.challegram.theme.ColorId.textNeutral))
      p.samples.forEachIndexed { i, s ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(ListItem(ROW_SAMPLE, R.id.btn_suslikVoiceSample).setData(s))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikVoiceMerge, R.drawable.baseline_group_add_24, tr("Same voice as…", "Тот же голос, что…"), false))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikVoiceNotSame, R.drawable.baseline_block_24, tr("Not the same as…", "Не тот же, что…"), false))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, tr("Tap a recording to listen, to say it isn't ${if (p.owner) "you" else p.name}, or to split it off.",
      "Нажмите на запись, чтобы прослушать, отметить, что это не ${if (p.owner) "вы" else p.name}, или отделить её."), false))
  }

  private fun sourceIcon(d: me.jagajaga.suslik.core.PersonDossier, item: me.jagajaga.suslik.core.PersonDossier.Item): Int = when (d.firstSource(item)?.kind) {
    "meeting" -> R.drawable.baseline_graphic_eq_24
    "email" -> R.drawable.baseline_email_24
    "telegram", "chat", "whatsapp" -> R.drawable.baseline_chat_bubble_24
    "note", "calendar" -> R.drawable.baseline_description_24
    else -> R.drawable.baseline_bookmark_24
  }

  private fun kindName(kind: String) = when (kind) {
    "meeting" -> tr("meeting", "встреча"); "email" -> tr("email", "письмо"); "telegram" -> "Telegram"; "whatsapp" -> "WhatsApp"
    "chat" -> tr("chat", "чат"); "note" -> tr("note", "заметка"); "calendar" -> tr("calendar", "календарь"); else -> kind
  }

  /** "52 meetings · 832 lines they said · 41 notes · 8 chats · …": what each source holds about them. */
  private fun sourcesLine(d: me.jagajaga.suslik.core.PersonDossier): String {
    fun n(key: String) = d.counts[key] ?: 0
    return listOfNotNull(
      n("meetings").takeIf { it > 0 }?.let { tr(People.en(it, "meeting", "meetings"), People.ru(it, "встреча", "встречи", "встреч")) },
      n("transcriptLines").takeIf { it > 0 }?.let { tr("$it lines they said", "$it реплик") },
      n("calendar").takeIf { it > 0 }?.let { tr(People.en(it, "calendar entry", "calendar entries"), "$it в календаре") },
      n("notes").takeIf { it > 0 }?.let { tr(People.en(it, "note", "notes"), People.ru(it, "заметка", "заметки", "заметок")) },
      n("emails").takeIf { it > 0 }?.let { tr(People.en(it, "email", "emails"), People.ru(it, "письмо", "письма", "писем")) },
      n("telegram").takeIf { it > 0 }?.let { tr("$it Telegram " + (if (it == 1) "message" else "messages"), "$it в Telegram") },
      n("whatsapp").takeIf { it > 0 }?.let { tr("$it WhatsApp " + (if (it == 1) "message" else "messages"), "$it в WhatsApp") },
      n("chats").takeIf { it > 0 }?.let { tr(People.en(it, "assistant chat", "assistant chats"), People.ru(it, "чат", "чата", "чатов")) },
      n("memory").takeIf { it > 0 }?.let { tr("$it assistant memory " + (if (it == 1) "note" else "notes"), "$it в памяти ассистента") },
      n("googleContacts").takeIf { it > 0 }?.let { tr(People.en(it, "Google contact", "Google contacts"), "$it в контактах Google") },
    ).joinToString(" · ")
  }

  // ---------------------------------------------------------------- actions

  override fun onClick(v: View) {
    val p = page
    if (p != null && v.id == R.id.btn_suslikVoiceMerge) {
      SusVoiceActions.merge(this, p) { kept -> if (!p.id.startsWith("p_") && kept != personId) personId = kept; load() }
      return
    }
    if (p != null && v.id == R.id.btn_suslikVoiceNotSame) {
      SusVoiceActions.notSame(this, p) { load() }
      return
    }
    if (v.id == R.id.btn_suslikDossierVoice) {
      voiceOpen = !voiceOpen
      fill()
      return
    }
    when (val data = (v.tag as? ListItem)?.data) {
      is DossierRow -> openDossierRow(data)
      is MeetingEntry -> link(SusLink.meeting(data.id))
      is TdApi.Message -> tdlib.ui().openChat(this, data.chatId, TdlibUi.ChatOpenParameters().keepStack().highlightMessage(MessageId(data.chatId, data.id)))
      is NoteEntry -> link(SusLink.note(data.path))
      is Contact -> when (data.kind) {
        "phone" -> openIntent(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", data.value, null)))
        "email" -> openIntent(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", data.value, null)))
        else -> UI.copyText(data.value, R.string.CopiedText)
      }
    }
  }

  /** A fact, thread or the last contact opens where it comes from; a contact calls, writes or opens Telegram. */
  private fun openDossierRow(row: DossierRow) {
    val d = dossier ?: return
    when (row.kind) {
      "fact", "thread", "last" -> {
        val s = d.firstSource(row.item) ?: return
        when {
          s.meeting != null -> link(SusLink.meeting(s.meeting))
          s.note != null -> link(SusLink.note(s.note))
          s.chat != 0L -> tdlib.ui().openChat(this, s.chat, TdlibUi.ChatOpenParameters().keepStack().let { o ->
            if (s.message != 0L) o.highlightMessage(MessageId(s.chat, me.jagajaga.suslik.core.TdFactory.toTdMessageId(s.message))) else o })
        }
      }
      "sources" -> selectTab(TAB_MEETINGS, true)
      "status" -> loadDossier(refresh = false)
      "contact" -> {
        val c = row.contact ?: return
        when (c.kind) {
          "phone" -> openIntent(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", c.value, null)))
          "email" -> openIntent(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", c.value, null)))
          else -> if (c.telegramChatId > 0) openIntent(Intent(Intent.ACTION_VIEW, Uri.parse("tg://user?id=" + c.telegramChatId))) else UI.copyText(c.value, R.string.CopiedText)
        }
      }
    }
  }

  /** Long press: a wrong fact or thread is struck ("Not right"); a contact that is someone else is dropped ("Not them"). */
  override fun onLongClick(v: View): Boolean {
    val row = (v.tag as? ListItem)?.data as? DossierRow ?: return false
    val p = page ?: return false
    val d = dossier ?: return false
    when (row.kind) {
      "fact", "thread" -> {
        val item = row.item ?: return false
        showOptions(item.text, intArrayOf(R.id.btn_suslikDossierNotRight), arrayOf(tr("Not right — remove it", "Неверно — убрать")),
          intArrayOf(ViewController.OptionColor.RED), intArrayOf(R.drawable.baseline_block_24)) { _, _ ->
          PeopleData.rejectFact(p, item.text)
          dossier = d.without(item)
          fill()
          true
        }
        return true
      }
      "contact" -> {
        val c = row.contact ?: return false
        val kind = if (c.kind == "telegram") "telegram" else c.kind
        val value = if (c.kind == "telegram" && c.telegramChatId > 0) c.telegramChatId.toString() else c.value
        showOptions(c.value, intArrayOf(R.id.btn_suslikDossierNotThem), arrayOf(tr("Not them — remove from ${p.name}", "Не он(а) — убрать у ${p.name}")),
          intArrayOf(ViewController.OptionColor.RED), intArrayOf(R.drawable.baseline_block_24)) { _, _ ->
          PeopleData.excludeContact(p, kind, value)
          loadDossier(refresh = true)
          true
        }
        return true
      }
    }
    return false
  }

  private fun link(l: SusLink) {
    val a = context() as? MainActivity ?: return
    SusLinks.route(a, l)
  }

  private fun openIntent(i: Intent) {
    runCatching { context().startActivity(i) }.onFailure { UI.showToast(it.message, Toast.LENGTH_SHORT) }
  }

  /** The chat button: the chat about this person (made once: bound to their recordings when there are any). */
  /** A chat about the person is being made: further taps wait for it instead of making another. */
  private var creatingChat = false

  override fun onFloatingButtonPressed() {
    val p = page ?: return
    if (creatingChat) return
    val prefs = context().getSharedPreferences("suslik_people", Context.MODE_PRIVATE)
    val key = "chat:" + (p.registryId ?: p.id)
    creatingChat = true
    scope.launch {
      val known = prefs.getLong(key, 0L)
      if (known != 0L && call(TdApi.GetChat(known)) is TdApi.Chat) {
        creatingChat = false
        openChat(known)
        return@launch
      }
      val chatId = try { createChat(p) } finally { creatingChat = false }
      if (chatId == 0L) return@launch
      prefs.edit().putLong(key, chatId).apply()
      openChat(chatId)
    }
  }

  private suspend fun createChat(p: PersonPage): Long {
    if (p.meetings.isNotEmpty() && !SusDemo.isActive) {
      UI.showToast(tr("Opening a chat about ${p.name}…", "Открываю чат о человеке…"), Toast.LENGTH_SHORT)
      // The gateway returns the chat this key made, so a retried request never makes a second one.
      val body = JSONObject().put("recordingIds", JSONArray(p.meetings.take(20).map { it.id })).put("clientKey", "person:${p.id}:${java.util.UUID.randomUUID()}").toString()
      val r = call(SusFunctions.Api("POST", "/api/v1/discussions", body))
      val chatId = (r as? TdApi.Text)?.let { runCatching { JSONObject(it.text).optLong("id") }.getOrNull() } ?: 0L
      if (chatId == 0L) {
        UI.showToast((r as? TdApi.Error)?.message ?: "?", Toast.LENGTH_LONG)
        return 0L
      }
      for (i in 0 until 15) {
        if (call(TdApi.GetChat(chatId)) is TdApi.Chat) break
        kotlinx.coroutines.delay(200)
      }
      call(TdApi.SetChatTitle(chatId, p.name))
      return chatId
    }
    val r = call(SusFunctions.CreateChat(p.name))
    if (r !is TdApi.Chat) {
      UI.showToast((r as? TdApi.Error)?.message ?: "?", Toast.LENGTH_LONG)
      return 0L
    }
    return r.id
  }

  private fun openChat(chatId: Long) = tdlib.ui().openChat(this, chatId, TdlibUi.ChatOpenParameters().keepStack())

  private suspend fun call(f: TdApi.Function<*>): TdApi.Object = suspendCancellableCoroutine { cont ->
    tdlib.client().send(f) { r -> UI.post { if (cont.isActive) cont.resumeWith(Result.success(r)) } }
  }

  companion object {
    const val TAB_INFO = 0
    const val TAB_MEETINGS = 1
    const val TAB_CHATS = 2
    const val TAB_NOTES = 3
    val TABS = listOf("info", "meetings", "chats", "notes")

    private const val TYPE_CHAT = 0
    private const val TYPE_VOICE = 1
    private const val TYPE_SAMPLE = 2
    private const val ROW_CHAT = ListItem.TYPE_CUSTOM - TYPE_CHAT
    private const val ROW_VOICE = ListItem.TYPE_CUSTOM - TYPE_VOICE
    private const val ROW_SAMPLE = ListItem.TYPE_CUSTOM - TYPE_SAMPLE
    private const val TYPE_NAMING = 3
    private const val ROW_NAMING = ListItem.TYPE_CUSTOM - TYPE_NAMING
  }
}

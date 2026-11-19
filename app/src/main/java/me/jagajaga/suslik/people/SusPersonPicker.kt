/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.tr
import me.vkryl.android.widget.FrameLayoutFix
import org.thunderdog.challegram.R
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Keyboard
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.unsorted.Size
import org.thunderdog.challegram.util.text.Highlight
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.v.HeaderEditText
import org.thunderdog.challegram.widget.BetterChatView

/**
 * Who a voice belongs to, picked like a contact in Telegram X's "New message": the search field is the header, rows
 * are chat rows (coloured initials, name, "N meetings · last <date>" or where they are known from). On top the voice's
 * suggestions with their match and "It's me"; typing searches the people registry (names in any script, other names,
 * emails, phones) as you type, a name or other name equal to the text first; at the bottom "Create new person “…”".
 * [picked] gets the name and the registry person to link exactly (null for a new person; name "me" for the owner).
 */
class SusPersonPicker(context: Context, tdlib: Tdlib) : SusList(context, tdlib), TextWatcher {
  /** A suggestion meeting-sync made for this voice. */
  data class Hint(val name: String, val personId: String?, val score: Double?, val why: String?)

  private var question = ""
  private var hints: List<Hint> = emptyList()
  private var allowMe = true
  private var picked: ((String, String?) -> Unit)? = null

  /** [allowNew]: offer "Create new person" for a typed name (off when picking someone to look at, e.g. Graphs). */
  fun setup(question: String, hints: List<Hint>, allowMe: Boolean, picked: (name: String, personId: String?) -> Unit, allowNew: Boolean = true): SusPersonPicker {
    this.question = question
    this.hints = hints
    this.allowMe = allowMe
    this.picked = picked
    this.allowNew = allowNew
    return this
  }

  private var allowNew = true

  override fun getId(): Int = R.id.controller_suslikPersonPicker
  override fun getName(): CharSequence = question
  override fun getBackButton(): Int = BackHeaderButton.TYPE_BACK
  override fun getMenuId(): Int = 0

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var searchJob: Job? = null
  private lateinit var searchView: HeaderEditText
  private var query = ""
  private var lastSeen: Map<String, String> = emptyMap()
  /** Everyone with a meeting voice (the registry's empty search). */
  private var everyone: List<PersonChoice>? = null
  /** The registry's answer for [foundFor]. */
  private var found: List<PersonChoice> = emptyList()
  private var foundFor = ""
  private var error: String? = null

  private sealed class Row {
    class Suggested(val hint: Hint, val person: PersonChoice?) : Row()
    object Me : Row()
    class Person(val match: PersonSearch.Match) : Row()
  }

  private fun scoreLine(h: Hint) = listOfNotNull(h.score?.let { tr("%d%% match", "совпадение %d%%").format(Math.round(it * 100)) }, h.why).joinToString(" · ")

  private fun hintFor(c: PersonChoice): Hint? = hints.firstOrNull { (it.personId != null && it.personId == c.registryId) || it.name.equals(c.name, true) }

  private fun personFor(h: Hint): PersonChoice? = everyone?.firstOrNull { (h.personId != null && it.registryId == h.personId) || it.name.equals(h.name, true) }

  override fun items(): List<ListItem> = buildList {
    fun rows(list: List<Row>) = list.forEachIndexed { i, r ->
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, if (r is Row.Me) R.id.btn_suslikPickMe else R.id.btn_suslikPickPerson).setData(r))
    }
    fun header(text: String) = add(ListItem(ListItem.TYPE_HEADER, 0, 0, text, false).setTextColorId(ColorId.textNeutral))

    if (query.isEmpty()) {
      val top = hints.map { Row.Suggested(it, personFor(it)) } + (if (allowMe) listOf(Row.Me) else emptyList())
      if (top.isNotEmpty()) {
        header(if (hints.isNotEmpty()) tr("Suggestions", "Варианты") else tr("You", "Вы"))
        rows(top)
      }
      val all = everyone
      val suggested = top.mapNotNull { (it as? Row.Suggested)?.person?.id }.toSet()
      val rest = all.orEmpty().filter { it.id !in suggested }
        .sortedWith(compareByDescending<PersonChoice> { it.lastSeen ?: "" }.thenBy { it.name.lowercase() })
      if (rest.isNotEmpty()) {
        header(tr("People", "Люди"))
        rows(rest.map { Row.Person(PersonSearch.Match(it, PersonSearch.Tier.OTHER, null)) })
      }
      val note = error ?: if (all == null) tr("Loading…", "Загрузка…") else null
      add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, note ?: tr("Type a name to find anyone you know — by name, other name, email or phone — or to add someone new.",
        "Введите имя, чтобы найти любого знакомого — по имени, другому имени, почте или телефону — или добавить нового человека."), false))
      return@buildList
    }

    // Typed: what's known here matches at once; the registry's answer joins when it arrives.
    // Only the registry may add people none of whose names match here (another script, an email, a phone).
    val pool = (if (foundFor == query) found else emptyList()) +
      everyone.orEmpty().filter { PersonSearch.match(it, query).tier != PersonSearch.Tier.OTHER }
    val matches = PersonSearch.rank(pool, query)
    if (matches.isNotEmpty()) {
      header(tr("People", "Люди"))
      rows(matches.take(60).map { Row.Person(it) })
    } else if (foundFor == query) {
      add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, tr("Nobody by that name yet.", "Никого с таким именем пока нет."), false))
    }
    if (allowNew) PersonSearch.newName(query)?.let { name ->
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikPickNew, R.drawable.baseline_person_add_24,
        tr("Create new person “%s”", "Новый человек «%s»").format(name), false).setTextColorId(ColorId.textNeutral))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
  }

  override fun createRow(): View = BetterChatView(context(), tdlib).apply {
    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(72f))
    Views.setClickable(this)
    RippleSupport.setSimpleWhiteBackground(this, this@SusPersonPicker)
    setOnClickListener(this@SusPersonPicker)
    attach()
  }

  override fun bindRow(item: ListItem, view: View) {
    val row = view as BetterChatView
    view.tag = item
    row.setTime(null)
    fun avatar(id: String, accent: Int?, name: String) =
      row.setAvatar(null, AvatarPlaceholder.Metadata(PeopleText.accent(tdlib, id, accent), Letters(People.initials(name))))
    when (val r = item.data) {
      is Row.Suggested -> {
        val p = r.person
        avatar(p?.id ?: r.hint.personId ?: r.hint.name, p?.accent ?: demoAccent(r.hint.name), r.hint.name)
        row.setTitle(r.hint.name)
        row.contentDescription = r.hint.name
        row.setSubtitle(scoreLine(r.hint))
      }
      is Row.Me -> {
        val mine = tdlib.myUser()?.let { (it.firstName + " " + it.lastName).trim() }?.takeIf { it.isNotEmpty() } ?: tr("You", "Вы")
        row.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(5), Letters(People.initials(mine))))
        row.setTitle(tr("It's me", "Это я"))
        row.contentDescription = tr("It's me", "Это я")
        row.setSubtitle(tr("Your own voice", "Ваш собственный голос"))
      }
      is Row.Person -> {
        val m = r.match
        val c = m.choice
        avatar(c.id, c.accent, c.name)
        row.setTitle(c.name, if (query.isNotEmpty()) Highlight.valueOf(c.name, query) else null)
        row.contentDescription = c.name
        row.setSubtitle(listOfNotNull(
          m.via?.let { "“$it”" },
          hintFor(c)?.score?.let { tr("%d%% match", "совпадение %d%%").format(Math.round(it * 100)) },
          subtitle(c).takeIf { it.isNotEmpty() },
        ).joinToString(" · "))
      }
    }
  }

  /** Section headers on the list's filling, as on People (design 08). */
  override fun bindHeader(item: ListItem, view: android.widget.TextView) = PeopleText.filledHeader(view, this)

  private fun demoAccent(name: String): Int? =
    if (me.jagajaga.suslik.settings.SusDemo.isActive) PeopleDemo.list().people.firstOrNull { it.name == name }?.accent else null

  private fun source(s: String) = when (s) {
    "telegram" -> "Telegram"
    "whatsapp" -> "WhatsApp"
    "contacts" -> tr("contacts", "контакты")
    "calendar" -> tr("calendar", "календарь")
    else -> s
  }

  /** "4 meetings · last Oct 22", or what else is known about someone never heard in a meeting. */
  private fun subtitle(c: PersonChoice): String =
    if (c.meetings > 0) PeopleText.personSubtitle(context(), PersonEntry(c.id, c.name, c.meetings, c.lastSeen, c.hints.firstOrNull()))
    else c.hints.map(::source).joinToString(" · ")

  // ---------------------------------------------------------------- header search field

  override fun getCustomHeaderCell(): View = searchView

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    // Telegram X's contact picker header: the search field itself (ContactsController, "New message").
    searchView = HeaderEditText.create(UI.getContext(context).navigation().headerView, false, this)
    searchView.setPadding(Screen.dp(5f), 0, Screen.dp(5f), 0)
    searchView.hint = question
    searchView.addTextChangedListener(this)
    searchView.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Size.getHeaderPortraitSize()).also {
      if (Lang.rtl()) { it.rightMargin = Screen.dp(68f); it.leftMargin = Screen.dp(16f) } else { it.leftMargin = Screen.dp(68f); it.rightMargin = Screen.dp(16f) }
    }
    setLockFocusView(searchView)
    super.onCreateView(context, recyclerView)
    load()
  }

  private fun load() {
    scope.launch {
      runCatching { PeopleData.lastSeenByVoice(context()) }.onSuccess { lastSeen = it }
      runCatching { PeopleData.pickable(context(), "", lastSeen) }
        .onSuccess { everyone = it; error = null }
        .onFailure { everyone = emptyList(); error = it.message ?: it.javaClass.simpleName }
      rebuild()
    }
  }

  override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
  override fun afterTextChanged(s: Editable?) {}

  override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
    val q = s?.toString()?.trim().orEmpty()
    if (q == query) return
    query = q
    rebuild()
    searchJob?.cancel()
    if (q.isNotEmpty()) searchJob = scope.launch {
      delay(250)
      val got = runCatching { PeopleData.pickable(context(), q, lastSeen) }.getOrDefault(emptyList())
      if (q == query) {
        found = got
        foundFor = q
        rebuild()
      }
    }
  }

  override fun onBlur() {
    super.onBlur()
    Keyboard.hide(searchView)
  }

  override fun destroy() {
    super.destroy()
    scope.cancel()
  }

  // ---------------------------------------------------------------- picking

  private fun pick(name: String, personId: String?) {
    val then = picked ?: return
    picked = null
    Keyboard.hide(searchView)
    navigateBack()
    then(name, personId)
  }

  override fun onClick(v: View) {
    if (v.id == R.id.btn_suslikPickNew) {
      PersonSearch.newName(query)?.let { pick(it, null) }
      return
    }
    when (val r = (v.tag as? ListItem)?.data) {
      is Row.Suggested -> pick(r.hint.name, r.hint.personId ?: r.person?.registryId)
      is Row.Me -> pick("me", null)
      is Row.Person -> pick(r.match.choice.name, r.match.choice.registryId)
    }
  }
}

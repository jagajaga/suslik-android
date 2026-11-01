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
class SusPersonController(context: Context, tdlib: Tdlib) : ViewController<Void>(context, tdlib), Menu, MoreDelegate,
  View.OnClickListener, androidx.viewpager.widget.ViewPager.OnPageChangeListener, ViewPagerTopView.OnItemClickListener {

  private var personId = ""
  private var startTab: Int? = null

  fun setPerson(id: String, tab: String? = null): SusPersonController {
    personId = id
    startTab = TABS.indexOf(tab).takeIf { it >= 0 }
    return this
  }

  override fun getId(): Int = R.id.controller_suslikPerson
  override fun getBackButton(): Int = BackHeaderButton.TYPE_BACK
  override fun getMenuId(): Int = R.id.menu_suslikPerson
  override fun getFloatingButtonId(): Int = R.drawable.baseline_chat_bubble_24
  /** The chat button sits inside the coloured header, clear of the tabs under it (design 09). */
  override fun getFloatingButtonOffsetY(): Int = -Screen.dp(40f)
  override fun getCustomHeaderCell(): View? = headerCell

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var page: PersonPage? = null
  private var error: String? = null
  private var mentions: List<TdApi.Message>? = null
  private var notes: List<NoteEntry>? = null

  private lateinit var headerCell: ComplexHeaderView
  private lateinit var pager: RtlViewPager
  private lateinit var tabsWrap: FrameLayoutFix
  private lateinit var tabs: ViewPagerHeaderViewCompact
  private val pages = ArrayList<Page>()

  // ---------------------------------------------------------------- header

  private val sizeDiff get() = Size.getHeaderSizeDifference(true)
  private val tabsHeight get() = Size.getHeaderDrawerSize()
  private var factor = 1f
  private var focused = false

  override fun getHeaderHeight(): Int = (Size.getHeaderPortraitSize() + sizeDiff * factor).toInt()
  override fun getMaximumHeaderHeight(): Int = Size.getHeaderBigPortraitSize(true)
  override fun getHeaderIconColorId(): Int = if (::headerCell.isInitialized && !headerCell.isCollapsed) ColorId.white else ColorId.headerIcon

  private fun applyFactor(f: Float) {
    factor = f
    headerCell.setScaleFactor(f, f, f, true)
    tabsWrap.translationY = sizeDiff * f
    showAvatar()
    if (focused) {
      navigationController?.floatingButton?.setHeightFactor(f, 0f, true)
      headerView?.setBackgroundHeight(getHeaderHeight())
    }
  }

  private fun updateButtonsColor() {
    val h = headerView ?: return
    h.backButton.setColor(ColorUtils.blendARGB(Theme.headerBackColor(), Color.WHITE, headerCell.avatarExpandFactor))
    h.updateButtonsTransform(menuId, this, transformFactor)
  }

  override fun applyHeaderMenuTransform(menu: LinearLayout, factor: Float) {
    super.applyHeaderMenuTransform(menu, factor)
    for (i in 0 until menu.childCount) {
      (menu.getChildAt(i) as? HeaderButton)?.setThemeColorId(ColorId.headerIcon, ColorId.white, headerCell.avatarExpandFactor)
    }
  }

  override fun onFocus() {
    super.onFocus()
    focused = true
    navigationController?.floatingButton?.setOffsetY(floatingButtonOffsetY.toFloat())
    applyFactor(factor)
  }

  override fun onBlur() {
    super.onBlur()
    focused = false
    navigationController?.floatingButton?.setOffsetY(0f)
  }

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id == R.id.menu_suslikPerson) header.addMoreButton(menu, this)
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    if (id == R.id.menu_btn_more) {
      showMore(intArrayOf(R.id.btn_suslikPersonEdit, R.id.btn_suslikPersonMap),
        arrayOf(tr("Edit: name, other names", "Изменить: имя, другие имена"), tr("Meetings on the map", "Встречи на карте")), 0)
    }
  }

  override fun onMoreItemPressed(id: Int) {
    if (id == R.id.btn_suslikPersonEdit) page?.let { SusPersonEdit.show(this, it) { load() } }
    if (id == R.id.btn_suslikPersonMap) link(SusLink.mapOfPerson(page?.voiceId ?: personId))
  }

  // ---------------------------------------------------------------- layout

  override fun onCreateView(context: Context): View {
    headerCell = ComplexHeaderView(context, tdlib, this)
    headerCell.setAvatarExpandListener { _, _, _, _, _ ->
      updateButtonsColor()
      showAvatar()
    }
    headerCell.setInnerMargins(Screen.dp(56f), Screen.dp(49f))
    headerCell.initWithController(this, true)
    headerCell.setPhotoOpenDisabled(true)
    headerCell.setText(tr("Loading…", "Загрузка…"), "")

    val content = FrameLayoutFix(context)
    ViewSupport.setThemedBackground(content, ColorId.background, this)
    content.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    for (i in TABS.indices) pages += Page(i)
    pager = RtlViewPager(context)
    pager.overScrollMode = View.OVER_SCROLL_NEVER
    pager.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    pager.adapter = object : PagerAdapter() {
      override fun getCount() = pages.size
      override fun isViewFromObject(view: View, o: Any) = view === o
      override fun instantiateItem(container: ViewGroup, position: Int): Any = pages[position].list.also { container.addView(it) }
      override fun destroyItem(container: ViewGroup, position: Int, o: Any) = container.removeView(o as View)
    }
    pager.addOnPageChangeListener(this)
    content.addView(pager)

    tabsWrap = FrameLayoutFix(context)
    tabsWrap.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, tabsHeight + Screen.dp(6f))
    tabs = ViewPagerHeaderViewCompact(context)
    ViewSupport.setThemedBackground(tabs, ColorId.headerBackground, this)
    tabs.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, tabsHeight)
    tabs.recyclerView.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    val top = tabs.topView
    top.setFitsParentWidth(true)
    top.setItems(TABS.indices.map { tabTitle(it).uppercase() }.toTypedArray())
    top.setOnItemClickListener(this)
    top.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
    addThemeInvalidateListener(top)
    tabsWrap.addView(tabs)
    val shadow = ShadowView(context)
    shadow.setSimpleBottomTransparentShadow(false)
    shadow.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(6f)).also { it.topMargin = tabsHeight }
    addThemeInvalidateListener(shadow)
    tabsWrap.addView(shadow)
    content.addView(tabsWrap)

    val first = startTab ?: TAB_MEETINGS
    pager.setCurrentItem(first, false)
    top.setSelectionFactor(first.toFloat())
    applyFactor(1f)
    load()
    return content
  }

  override fun attachNavigationController(navigationController: NavigationController) {
    super.attachNavigationController(navigationController)
    if (focused) navigationController.floatingButton?.setHeightFactor(factor, 0f, false)
  }

  /** Swipe back from the header, from the first tab, or from the screen edge (as on a Telegram X profile). */
  override fun canSlideBackFrom(navigationController: NavigationController, x: Float, y: Float): Boolean {
    val tabsTop = HeaderView.getSize(true) + tabsWrap.translationY
    return y < tabsTop || (pager.currentItem == 0 && pagerOffset == 0f) || x <= Screen.dp(12f)
  }

  override fun destroy() {
    super.destroy()
    scope.cancel()
    headerCell.performDestroy()
    pages.forEach { p -> p.list.adapter = null }
  }

  // ---------------------------------------------------------------- tabs and pages

  private fun tabTitle(i: Int) = when (i) {
    TAB_INFO -> tr("Info", "Инфо")
    TAB_MEETINGS -> tr("Meetings", "Встречи")
    TAB_CHATS -> tr("Chats", "Чаты")
    else -> tr("Notes", "Заметки")
  }

  /** How far a page is scrolled into its header spacer (more than [sizeDiff] = header collapsed). */
  private fun scrollOf(p: Page): Int {
    val first = (p.list.layoutManager as LinearLayoutManager).findViewByPosition(0) ?: return Int.MAX_VALUE / 2
    return -first.top
  }

  private fun factorOf(p: Page) = 1f - minOf(scrollOf(p), sizeDiff).toFloat() / sizeDiff

  /** Brings [target] to the current page's header position, so switching tabs never moves the header. */
  private fun align(target: Int) {
    val t = pages.getOrNull(target) ?: return
    val cur = pages[pager.currentItem]
    if (t === cur) return
    val s = minOf(scrollOf(cur), sizeDiff)
    val ts = scrollOf(t)
    if ((s < sizeDiff || ts < sizeDiff) && ts != s) (t.list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(0, -s)
  }

  private var pagerOffset = 0f
  private var aligned = -1

  override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
    pagerOffset = positionOffset
    if (positionOffset != 0f) {
      val other = if (position == pager.currentItem) position + 1 else position
      if (aligned != other) {
        aligned = other
        align(other)
      }
    } else {
      aligned = -1
    }
    tabs.topView.setSelectionFactor(position + positionOffset)
  }

  override fun onPageSelected(position: Int) {
    applyFactor(factorOf(pages[position]))
  }

  override fun onPageScrollStateChanged(state: Int) {}

  override fun onPagerItemClick(index: Int) {
    if (pager.currentItem != index) {
      tabs.topView.setFromTo(pager.currentItem, index)
      align(index)
      pager.setCurrentItem(index, true)
    }
  }

  private inner class Page(val index: Int) {
    val adapter: SettingsAdapter
    val list = CustomRecyclerView(context())
    private val footer = ListItem(ListItem.TYPE_PADDING).setHeight(0)

    init {
      list.layoutManager = LinearLayoutManager(context(), RecyclerView.VERTICAL, false)
      list.itemAnimator = null
      list.overScrollMode = View.OVER_SCROLL_NEVER
      list.isVerticalScrollBarEnabled = false
      list.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
      adapter = object : SettingsAdapter(this@SusPersonController) {
        override fun setValuedSetting(item: ListItem, view: SettingView, isUpdate: Boolean) = bindSetting(item, view)
        override fun initCustom(parent: ViewGroup, customViewType: Int): SettingHolder = SettingHolder(createRow(customViewType))
        override fun modifyCustom(holder: SettingHolder, position: Int, item: ListItem, customViewType: Int, view: View, isUpdate: Boolean) =
          bindRow(item, view)
        override fun setHeaderText(item: ListItem, view: android.widget.TextView, isUpdate: Boolean) {
          super.setHeaderText(item, view, isUpdate)
          PeopleText.filledHeader(view, this@SusPersonController)
        }
      }
      list.adapter = adapter
      list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
        override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
          if (index == pager.currentItem && pagerOffset == 0f) {
            val f = factorOf(this@Page)
            if (f != factor) applyFactor(f)
          }
        }
      })
      list.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom -> if (bottom - top != oldBottom - oldTop) list.post { fitFooter() } }
      set(emptyList())
    }

    fun set(rows: List<ListItem>) {
      val items = ArrayList<ListItem>(rows.size + 2)
      items += ListItem(ListItem.TYPE_PADDING).setHeight(sizeDiff + tabsHeight)
      items += rows
      items += footer
      adapter.setItems(items, false)
      list.post { fitFooter() }
    }

    /** A blank tail on short pages, so every page can scroll the header away like the profile's. */
    fun fitFooter() {
      if (list.height == 0) return
      val lm = list.layoutManager as LinearLayoutManager
      // A laid-out row knows its height (wrapping descriptions); the rest by type.
      val content = (0 until adapter.itemCount - 1).sumOf { i -> lm.findViewByPosition(i)?.height ?: heightOf(adapter.items[i]) }
      val need = maxOf(0, list.height + sizeDiff - content)
      if (need != footer.height) {
        footer.setHeight(need)
        adapter.notifyItemChanged(adapter.itemCount - 1)
      }
    }
  }

  private fun heightOf(item: ListItem): Int = when (item.viewType) {
    ROW_CHAT -> if (item.id == R.id.btn_suslikPeopleRow) Screen.dp(80f) else Screen.dp(72f)
    ROW_VOICE -> Screen.dp(76f)
    ListItem.TYPE_DESCRIPTION_CENTERED -> Screen.dp(56f)
    else -> runCatching { SettingHolder.measureHeightForType(item) }.getOrElse { Screen.dp(56f) }
  }

  private fun createRow(type: Int): View = when (type) {
    TYPE_VOICE -> VoiceSampleView(context()).apply {
      layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(76f))
      ViewSupport.setThemedBackground(this, ColorId.filling, this@SusPersonController)
    }
    else -> BetterChatView(context(), tdlib).apply {
      layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(72f))
      Views.setClickable(this)
      RippleSupport.setSimpleWhiteBackground(this, this@SusPersonController)
      setOnClickListener(this@SusPersonController)
      attach()
    }
  }

  private fun bindRow(item: ListItem, view: View) {
    view.tag = item
    when (val d = item.data) {
      is MeetingEntry -> (view as BetterChatView).apply {
        layoutParams.height = Screen.dp(80f)
        setSubtitleLines(2)
        val emoji = d.emoji
        setAvatar(null, if (emoji != null) AvatarPlaceholder.Metadata(PeopleText.accent(tdlib, d.id, d.accent), Letters(emoji))
          else AvatarPlaceholder.Metadata(PeopleText.accent(tdlib, d.id, d.accent), R.drawable.baseline_graphic_eq_24))
        setTitle(d.title)
        setTime(d.start?.let { PeopleText.date(context(), it) })
        setSubtitle(d.summary ?: listOfNotNull(d.durationS?.let { me.jagajaga.meetingsync.Clock.format(it) }, d.place).joinToString(" · "))
      }
      is TdApi.Message -> (view as BetterChatView).apply {
        layoutParams.height = Screen.dp(72f)
        setSubtitleLines(1)
        tdlib.chat(d.chatId)?.let { chat -> setMessage(TGFoundMessage(tdlib, TdApi.ChatListMain(), chat, d, searchQuery())) }
      }
      is PersonPage -> (view as VoiceSampleView).bind(d.voiceId ?: d.id, tr("Sample", "Образец") + " · " + People.clipsLine(d.clips, d.clipMeetings,
        { tr(People.en(it, "clip", "clips"), People.ru(it, "фрагмент", "фрагмента", "фрагментов")) },
        { tr("from " + People.en(it, "meeting", "meetings"), "из " + People.ru(it, "встречи", "встреч", "встреч")) })) {
        PeopleData.sample(context(), d.voiceId ?: d.id)
      }
    }
  }

  private fun searchQuery() = page?.let { People.searchNames(it.name, it.aliases).firstOrNull() } ?: ""

  private fun bindSetting(item: ListItem, view: SettingView) {
    when (val d = item.data) {
      is Contact -> view.setData(d.value)
      is NoteEntry -> view.setData(d.path.substringBeforeLast('/', "").ifEmpty { tr("Vault", "Хранилище") })
      is String -> view.setData(d)
    }
  }

  // ---------------------------------------------------------------- data

  private fun load() {
    scope.launch {
      if (SusDemo.isActive) page = PeopleDemo.person(personId) // sample data at once
      else runCatching { PeopleData.person(context(), personId) }
        .onSuccess { page = it; error = null }
        .onFailure { android.util.Log.w("Suslik", "people: person $personId", it); error = it.message ?: it.javaClass.simpleName }
      val p = page
      showHeader()
      fill()
      if (p == null) return@launch
      if (startTab == null && p.meetings.isEmpty()) {
        pager.setCurrentItem(TAB_INFO, false)
        tabs.topView.setSelectionFactor(TAB_INFO.toFloat())
      }
      launch {
        mentions = runCatching { PeopleData.mentions(tdlib, People.searchNames(p.name, p.aliases)) }
          .onFailure { android.util.Log.w("Suslik", "people: mentions", it) }.getOrDefault(emptyList())
        fill()
      }
      if (SusDemo.isActive) notes = PeopleDemo.notes(p.id)
      else launch {
        notes = runCatching { PeopleData.notes(p) }.onFailure { android.util.Log.w("Suslik", "people: notes", it) }.getOrDefault(emptyList())
        fill()
      }
    }
  }

  private fun showHeader() {
    val p = page
    if (p == null) {
      headerCell.setText(tr("Person", "Человек"), error ?: "")
      return
    }
    val subtitle = listOfNotNull(p.company, p.lastMet?.let { tr("last met ", "виделись ") + PeopleText.date(context(), it) }
      ?: PeopleText.meetings(p.meetings.size).takeIf { p.meetings.isNotEmpty() }).joinToString(" · ")
    headerCell.setText(p.name, subtitle)
    avatarExpanded = null
    showAvatar()
    headerCell.post { showAvatar() }
  }

  private var avatarExpanded: Boolean? = null

  /** Initials in the small round avatar; the expanded header is their plain colour (design 09). */
  private fun showAvatar() {
    val p = page ?: return
    val expanded = !headerCell.isCollapsed
    if (avatarExpanded == expanded) return
    avatarExpanded = expanded
    val accent = PeopleText.accent(tdlib, p.id, p.accent)
    headerCell.avatarReceiver.requestPlaceholder(tdlib, if (expanded) AvatarPlaceholder.Metadata(accent, null as Letters?, 0, 0)
      else AvatarPlaceholder.Metadata(accent, Letters(People.initials(p.name))), AvatarReceiver.Options.FULL_SIZE)
    headerCell.invalidate()
  }

  private fun empty(text: String) = listOf(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL), ListItem(ListItem.TYPE_DESCRIPTION_CENTERED, 0, 0, text, false))

  private fun fill() {
    val p = page
    if (p == null) {
      val e = error ?: return
      pages.forEach { it.set(empty(e)) }
      return
    }
    pages[TAB_INFO].set(infoRows(p))
    pages[TAB_MEETINGS].set(if (p.meetings.isEmpty()) empty(tr("No recordings with them yet", "Записей с этим человеком пока нет"))
      else p.meetings.flatMapIndexed { i, m -> listOfNotNull(if (i > 0) ListItem(ListItem.TYPE_SEPARATOR) else null,
        ListItem(ROW_CHAT, R.id.btn_suslikPeopleRow).setData(m)) } + ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    val chats = mentions
    pages[TAB_CHATS].set(when {
      chats == null -> emptyList()
      chats.isEmpty() -> empty(tr("Not mentioned in any chat yet", "Пока не упоминается в чатах"))
      else -> chats.flatMapIndexed { i, m -> listOfNotNull(if (i > 0) ListItem(ListItem.TYPE_SEPARATOR) else null, ListItem(ROW_CHAT, R.id.btn_suslikPersonOther).setData(m)) } + ListItem(ListItem.TYPE_SHADOW_BOTTOM)
    })
    val n = notes
    pages[TAB_NOTES].set(when {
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

  private fun infoRows(p: PersonPage): List<ListItem> = buildList {
    if (p.voiceId != null && p.clips > 0) {
      add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Voice", "Голос"), false).setTextColorId(org.thunderdog.challegram.theme.ColorId.textNeutral))
      add(ListItem(ROW_VOICE, R.id.btn_suslikPersonVoice).setData(p))
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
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
    if (p.aliases.isNotEmpty()) {
      rows += ListItem(ListItem.TYPE_INFO_SETTING, R.id.btn_suslikPersonAliases, R.drawable.baseline_person_24, tr("Also known as", "Другие имена"), false)
        .setData(p.aliases.joinToString(", "))
    }
    if (rows.isNotEmpty()) {
      if (isNotEmpty()) add(ListItem(ListItem.TYPE_SHADOW_TOP))
      rows.forEachIndexed { i, r -> if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR)); add(r) }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    if (isEmpty()) addAll(empty(tr("Nothing known about them yet", "О человеке пока ничего не известно")))
  }

  // ---------------------------------------------------------------- actions

  override fun onClick(v: View) {
    when (val data = (v.tag as? ListItem)?.data) {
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

  private fun link(l: SusLink) {
    val a = context() as? MainActivity ?: return
    SusLinks.route(a, l)
  }

  private fun openIntent(i: Intent) {
    runCatching { context().startActivity(i) }.onFailure { UI.showToast(it.message, Toast.LENGTH_SHORT) }
  }

  /** The chat button: the chat about this person (made once: bound to their recordings when there are any). */
  override fun onFloatingButtonPressed() {
    val p = page ?: return
    val prefs = context().getSharedPreferences("suslik_people", Context.MODE_PRIVATE)
    val key = "chat:" + (p.registryId ?: p.id)
    scope.launch {
      val known = prefs.getLong(key, 0L)
      if (known != 0L && call(TdApi.GetChat(known)) is TdApi.Chat) {
        openChat(known)
        return@launch
      }
      val chatId = createChat(p)
      if (chatId == 0L) return@launch
      prefs.edit().putLong(key, chatId).apply()
      openChat(chatId)
    }
  }

  private suspend fun createChat(p: PersonPage): Long {
    if (p.meetings.isNotEmpty() && !SusDemo.isActive) {
      UI.showToast(tr("Opening a chat about ${p.name}…", "Открываю чат о человеке…"), Toast.LENGTH_SHORT)
      val body = JSONObject().put("recordingIds", JSONArray(p.meetings.take(20).map { it.id })).toString()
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
    private const val ROW_CHAT = ListItem.TYPE_CUSTOM - TYPE_CHAT
    private const val ROW_VOICE = ListItem.TYPE_CUSTOM - TYPE_VOICE
  }
}

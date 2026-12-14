/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.ui.SusStrings
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.core.Lang
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.RecyclerViewController
import org.thunderdog.challegram.ui.SettingHolder
import org.thunderdog.challegram.ui.SettingsAdapter
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView
import me.jagajaga.suslik.meetings.MeetingTime

internal fun str(id: Int): String = SusStrings.get(id)

/** A row's time like the chat list: "now" (within a minute, never a time still to come), today's time, else the date. */
internal fun rowTime(context: Context, millis: Long): String =
  rowTime(context, millis, MeetingTime.kind(System.currentTimeMillis(), millis, android.text.format.DateUtils.isToday(millis)))

internal fun rowTime(context: Context, millis: Long, kind: MeetingTime.Kind): String = when (kind) {
  MeetingTime.Kind.NOW -> str(SusStrings.UP_NOW)
  MeetingTime.Kind.TIME -> me.jagajaga.suslik.core.When.time(millis / 1000L)
  MeetingTime.Kind.DATE -> me.jagajaga.suslik.core.When.day(millis / 1000L)
}

/**
 * The locale Suslik's own rows write dates in: the app's English (Telegram X's date locale), whatever the phone's
 * language, so a date never comes out in another language than the words around it.
 */
internal fun uiLocale(): java.util.Locale = org.thunderdog.challegram.core.Lang.dateFormatLocale()

/** A date pattern for [skeleton] ("MMMd", "yMMMd") in [uiLocale]: only for [me.jagajaga.suslik.ui.SusTime], which hands it to core When. */
internal fun datePattern(skeleton: String): String = android.text.format.DateFormat.getBestDateTimePattern(uiLocale(), skeleton)

/** [rows] on one card (Telegram X's shadows; the liquid look's inset card), separated. Nothing for no rows. */
fun MutableList<ListItem>.addCard(rows: List<ListItem>) {
  if (rows.isEmpty()) return
  add(ListItem(ListItem.TYPE_SHADOW_TOP))
  rows.forEachIndexed { i, r ->
    if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
    add(r)
  }
  add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
}

/** A section's header over its card. */
fun MutableList<ListItem>.addHeader(text: String) {
  add(ListItem(ListItem.TYPE_HEADER, 0, 0, text, false).setTextColorId(org.thunderdog.challegram.theme.ColorId.textNeutral))
}

/** A line of text between cards; [color] a ColorId (0: the description's own). */
fun MutableList<ListItem>.addNote(text: String, color: Int = 0) {
  val item = ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, text, false)
  if (color != 0) item.setTextColorId(color)
  add(item)
}

/** Telegram X's own list screen (RecyclerViewController + SettingsAdapter + ListItem), as every settings page uses it. */
abstract class SusList(context: Context, tdlib: Tdlib) : RecyclerViewController<Void>(context, tdlib), View.OnClickListener {
  protected lateinit var adapter: SettingsAdapter
    private set

  /** The page's rows. */
  protected abstract fun items(): List<ListItem>

  /** True: the list ends with room for the system's gesture bar, so its last card scrolls clear of it. */
  protected open val clearsNavigationBar: Boolean = false

  /** [items], and the room under the last one when [clearsNavigationBar]. */
  private fun rows(): List<ListItem> {
    val rows = items()
    if (!clearsNavigationBar) return rows
    val bar = androidx.core.view.ViewCompat.getRootWindowInsets(context().window.decorView)
      ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: org.thunderdog.challegram.tool.Screen.getNavigationBarHeight()
    return rows + ListItem(ListItem.TYPE_PADDING).setHeight(bar + org.thunderdog.challegram.tool.Screen.dp(16f))
  }

  /** Current values of valued/toggle rows. */
  protected open fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {}

  /** Rows of type TYPE_CHAT_BETTER. */
  protected open fun bindChat(item: ListItem, view: BetterChatView) {}

  /** Rows of type TYPE_CUSTOM_SINGLE: a Telegram X view extended by the page. */
  protected open fun createRow(): View = throw UnsupportedOperationException()
  /** Rows of type TYPE_CUSTOM - [type] (a page with more than one kind of its own row). */
  protected open fun createRow(type: Int): View = throw UnsupportedOperationException()
  protected open fun bindRow(item: ListItem, view: View) {}

  /** Section headers (TYPE_HEADER), e.g. to put them on the list's filling. */
  protected open fun bindHeader(item: ListItem, view: android.widget.TextView) {}

  /** Rows of a TYPE_EDITTEXT_* type: the field as Telegram X made it (its input type, hints). */
  protected open fun editRow(item: ListItem, edit: org.thunderdog.challegram.widget.MaterialEditTextGroup) {}

  /** A field's text changed (the row's string value already holds it). */
  protected open fun onText(id: Int, item: ListItem, text: String) {}

  /** Called once the list exists. */
  protected open fun onReady() {}

  /** The screen's frame once the list is in it: for what floats over the rows. */
  protected open fun onRoot(root: android.widget.FrameLayout) {}

  /**
   * How fresh what the page shows is: the app's one freshness indicator, over the list's bottom left ([api]'s GETs
   * and the page's own loads report to it). Made before the first load, which can run before the frame exists.
   */
  // feature: cache.offline
  protected val sync: me.jagajaga.suslik.cache.SusSync by lazy { me.jagajaga.suslik.cache.SusSync(this, syncName) }

  /** The page's name in the log ("sync inbox: …", "content inbox: …"). */
  protected open val syncName: String get() = javaClass.simpleName.removePrefix("Sus").removeSuffix("Controller").lowercase()

  /**
   * Whether the page's GETs ([api]) are its whole content: with nothing saved, a failed load says so in the middle of
   * the page ([me.jagajaga.suslik.cache.SusSync.problem]) instead of leaving a spinner. Otherwise (a page of its own
   * rows with a few values from the server) the capsule says it.
   */
  protected open val pageLoads: Boolean get() = false

  override fun onCreateView(context: Context): View = super.onCreateView(context).also { v ->
    (v as? android.widget.FrameLayout)?.let { root ->
      sync.attach(root)
      onRoot(root)
    }
  }

  override fun onCreateView(context: Context, recyclerView: CustomRecyclerView) {
    adapter = object : SettingsAdapter(this@SusList) {
      override fun setValuedSetting(item: ListItem, view: SettingView, isUpdate: Boolean) = bind(item, view, isUpdate)
      override fun setChatData(item: ListItem, position: Int, chatView: BetterChatView) = bindChat(item, chatView)
      override fun initCustom(parent: ViewGroup): SettingHolder = SettingHolder(createRow())
      override fun initCustom(parent: ViewGroup, customViewType: Int): SettingHolder = SettingHolder(createRow(customViewType))
      override fun modifyCustom(holder: SettingHolder, position: Int, item: ListItem, customViewType: Int, view: View, isUpdate: Boolean) =
        bindRow(item, view)
      override fun setCustom(item: ListItem, holder: SettingHolder, position: Int) = bindRow(item, holder.itemView)
      override fun setHeaderText(item: ListItem, view: android.widget.TextView, isUpdate: Boolean) {
        super.setHeaderText(item, view, isUpdate)
        bindHeader(item, view)
      }
      override fun modifyEditText(item: ListItem, parent: ViewGroup, editText: org.thunderdog.challegram.widget.MaterialEditTextGroup) {
        // liquid: the fields sit on the page's rounded card (GlassCards), as on the sign-in page
        if (me.jagajaga.suslik.ui.glass.Glass.on()) org.thunderdog.challegram.support.ViewSupport.setThemedBackground(parent, org.thunderdog.challegram.theme.ColorId.filling, this@SusList)
        editRow(item, editText)
      }
    }
    adapter.setTextChangeListener { id, item, v ->
      val text = v.text.toString()
      item.setStringValue(text)
      onText(id, item, text)
    }
    adapter.setItems(rows(), false)
    recyclerView.adapter = adapter
    onReady()
  }

  protected val ready: Boolean get() = ::adapter.isInitialized && !isDestroyed

  /** Rows came or went. */
  protected fun rebuild() {
    if (!ready) return
    // The adapter replaces every row when their number changes, which drops the list to its top: a row that left (a
    // fixed problem on Memory) must not move the page away from where he tapped. The first row on screen stays put.
    val rv = getRecyclerView()
    val lm = rv.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
    val first = lm?.findFirstVisibleItemPosition() ?: androidx.recyclerview.widget.RecyclerView.NO_POSITION
    // The offset is counted from inside the list's top padding (the page scrolls under its header): without it every
    // rebuild would move the page by that padding.
    val top = if (first >= 0) (lm?.findViewByPosition(first)?.top ?: 0) - rv.paddingTop else 0
    val before = adapter.itemCount
    adapter.setItems(rows(), false)
    if (first > 0 && adapter.itemCount != before && adapter.itemCount > 0) lm?.scrollToPositionWithOffset(minOf(first, adapter.itemCount - 1), top)
  }

  /** A field's value set in place: the row on screen gets it now, one off screen when it is bound (a rebuild for this
   *  would leave the old row drawn under the new one while the list animates). */
  protected fun setField(item: ListItem, value: String) {
    item.setStringValue(value)
    if (!ready) return
    val index = adapter.indexOfViewById(item.id)
    val view = if (index >= 0) getRecyclerView().layoutManager?.findViewByPosition(index) else null
    ((view as? ViewGroup)?.getChildAt(0) as? org.thunderdog.challegram.widget.MaterialEditTextGroup)?.setText(value)
  }

  protected fun refresh(vararg ids: Int) {
    if (ready) ids.forEach { adapter.updateValuedSettingById(it) }
  }

  /**
   * A gateway call. A GET is cache first ([me.jagajaga.suslik.cache.SusGet]): [onJson] gets the phone's copy at once
   * and the server's answer when it differs, so it can run twice ([cache] false: only the server's, still saved).
   */
  protected fun api(method: String, path: String, body: String? = null, cache: Boolean = true, onJson: (JSONObject) -> Unit) {
    if (method == "GET" && me.jagajaga.suslik.cache.SusGet.cacheable(path)) {
      // feature: cache.offline
      me.jagajaga.suslik.cache.SusGet.get(this, sync, path, cache, { text, _ ->
        runCatching { onJson(JSONObject(text)) }.onFailure { android.util.Log.w("Suslik", "$syncName: $path", it) }
      }) { problem ->
        if (pageLoads) sync.problem(problem.text) { api(method, path, body, cache, onJson) }
        else sync.failed(path, problem.failure, 0L) { api(method, path, body, cache, onJson) }
      }
      return
    }
    tdlib.client().send(SusFunctions.Api(method, path, body)) { r ->
      UI.post {
        if (isDestroyed) return@post
        when (r) {
          is TdApi.Text -> runCatching { onJson(JSONObject(r.text)) }.onFailure { UI.showToast(me.jagajaga.suslik.core.PlainReason.of(it), Toast.LENGTH_SHORT) }
          is TdApi.Error -> UI.showToast(me.jagajaga.suslik.core.PlainReason.of(r, null), Toast.LENGTH_LONG)
        }
      }
    }
  }

  /**
   * A GET in [me.jagajaga.suslik.ui.SusApi.call]'s shape, cache first: [done] gets the phone's copy at once and the
   * server's answer when it differs, or (nothing saved) null and the contract's words for the failure.
   */
  // feature: cache.offline
  protected fun cachedGet(path: String, done: (String?, String?) -> Unit) =
    me.jagajaga.suslik.cache.SusGet.get(this, sync, path, { text, _ -> done(text, null) }) { p -> done(null, p.text) }

  private val optionIds = intArrayOf(R.id.btn_suslikOption0, R.id.btn_suslikOption1, R.id.btn_suslikOption2,
    R.id.btn_suslikOption3, R.id.btn_suslikOption4, R.id.btn_suslikOption5)

  /** Telegram X's option sheet; [picked] gets the index of the chosen title. */
  protected fun choose(titles: List<String>, picked: (Int) -> Unit) {
    val ids = optionIds.copyOf(titles.size)
    showOptions(ids, titles.toTypedArray()) { _, id ->
      ids.indexOf(id).takeIf { it >= 0 }?.let(picked)
      true
    }
  }

  /**
   * Telegram X's radio sheet (as its own settings: pick, then OK), for a choice of any length (Files' filters, where
   * backups go's region); [picked] gets the chosen index.
   */
  protected fun pickOne(title: String, options: List<String>, current: Int, picked: (Int) -> Unit) {
    val group = R.id.btn_suslikPickOne
    val items = options.mapIndexed { i, label -> ListItem(ListItem.TYPE_RADIO_OPTION, i + 1, 0, label, group, i == current) }
    val wrap = showSettings(org.thunderdog.challegram.navigation.SettingsWrapBuilder(group).addHeaderItem(title).setRawItems(items)
      .setAllowResize(items.size > 8)
      // Its rows are drawn (SettingView, RadioView): each says its option to TalkBack as a radio button, checked or not.
      .setSettingProcessor { item, view, _ -> describeOption(view, item.string.toString(), radio = true) }
      .setIntDelegate { _, result ->
        val id = result.get(group)
        if (id > 0) picked(id - 1)
      })
    describeHeader(wrap, title) // the question on top is a drawn text too
  }

  /**
   * The same sheet with a tick per option (pick any, then Save); [picked] gets the ticked indexes. [save] and [cancel]
   * name its buttons (null: Telegram X's own).
   */
  protected fun pickMany(title: String, options: List<String>, ticked: Set<Int>, save: String?, cancel: String?, picked: (List<Int>) -> Unit) {
    val group = R.id.btn_suslikPickMany
    val items = options.mapIndexed { i, label -> ListItem(ListItem.TYPE_CHECKBOX_OPTION, i + 1, 0, label, i + 1, i in ticked) }
    val b = org.thunderdog.challegram.navigation.SettingsWrapBuilder(group).addHeaderItem(title).setRawItems(items)
      .setAllowResize(items.size > 8)
      .setSettingProcessor { item, view, _ -> describeOption(view, item.string.toString(), radio = false) }
      .setIntDelegate { _, result -> picked(options.indices.filter { result.get(it + 1) == it + 1 }) }
    save?.let { b.setSaveStr(it) }
    cancel?.let { b.setCancelStr(it) }
    describeHeader(showSettings(b), title)
  }

  private fun describeHeader(wrap: org.thunderdog.challegram.navigation.SettingsWrap?, title: String) {
    wrap?.recyclerView?.addOnChildAttachStateChangeListener(object : androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener {
      override fun onChildViewAttachedToWindow(view: View) {
        if (view is org.thunderdog.challegram.widget.CustomTextView) view.contentDescription = title
      }
      override fun onChildViewDetachedFromWindow(view: View) {}
    })
  }

  /** A drawn option row (SettingView with a RadioView or CheckBoxView) as TalkBack's radio button or check box. */
  private fun describeOption(view: SettingView, label: String, radio: Boolean) {
    view.contentDescription = label
    view.accessibilityDelegate = object : View.AccessibilityDelegate() {
      override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(host, info)
        info.className = (if (radio) android.widget.RadioButton::class.java else android.widget.CheckBox::class.java).name
        info.isCheckable = true
        info.isChecked = when (val mark = (host as? SettingView)?.getChildAt(0)) {
          is org.thunderdog.challegram.widget.RadioView -> mark.isChecked
          is org.thunderdog.challegram.widget.CheckBoxView -> mark.isChecked
          else -> false
        }
      }
    }
  }

  /**
   * A deliberate confirmation for what cannot be undone: [question] over one switch ([switchLabel], off) and [action]
   * in red, which cannot be pressed until the switch is on (disabled, and refused if pressed anyway); [then] runs only
   * with the switch on. The pick sheets' look, its rows described for TalkBack.
   */
  protected fun confirmWithSwitch(question: String, switchLabel: String, action: String, then: () -> Unit) {
    val id = R.id.btn_suslikConfirmSwitch
    val switch = ListItem(ListItem.TYPE_CHECKBOX_OPTION, id, 0, switchLabel, id, false)
    fun on(adapter: SettingsAdapter?) = adapter?.checkIntResults?.get(id) == id
    fun arm(button: android.widget.TextView?, on: Boolean) {
      button ?: return
      button.isEnabled = on
      button.alpha = if (on) 1f else .4f
    }
    val wrap = showSettings(org.thunderdog.challegram.navigation.SettingsWrapBuilder(id).addHeaderItem(question).setRawItems(listOf(switch))
      .setSaveStr(action).setSaveColorId(org.thunderdog.challegram.theme.ColorId.textNegative)
      .setSettingProcessor { item, view, _ -> describeOption(view, item.string.toString(), radio = false) }
      .setOnSettingItemClick { _, _, _, done, adapter, _ -> arm(done, on(adapter)) }
      .setOnActionButtonClick { w, _, isCancel -> !isCancel && !on(w.adapter) }
      .setIntDelegate { _, result -> if (result.get(id) == id) then() })
    arm(wrap?.doneButton, false)
    describeHeader(wrap, question)
  }

  /** A red confirmation ("Sign out" / "Delete" + Cancel). */
  protected fun confirm(question: String, action: String, icon: Int, then: () -> Unit) {
    showOptions(question, intArrayOf(R.id.btn_delete, R.id.btn_cancel), arrayOf(action, Lang.getString(R.string.Cancel)),
      intArrayOf(ViewController.OptionColor.RED, ViewController.OptionColor.NORMAL), intArrayOf(icon, R.drawable.baseline_cancel_24)) { _, id ->
      if (id == R.id.btn_delete) then()
      true
    }
  }

  protected fun openSystem(intent: Intent) {
    val ctx = context()
    try {
      ctx.startActivity(intent)
    } catch (e: RuntimeException) {
      if (e !is ActivityNotFoundException && e !is SecurityException) throw e
      runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) }
    }
  }
}

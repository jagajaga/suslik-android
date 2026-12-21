/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import me.jagajaga.suslik.ui.SusProfilePager
import me.jagajaga.suslik.ui.SusSection
import org.thunderdog.challegram.BaseActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.HeaderView
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.util.text.Counter

/**
 * Circles (design 07, 09): the one place circles live, the side menu's Circles. The app's tabbed page
 * ([SusProfilePager] as a section: the usual bar, the same tabs as a person's page): **Questions**, the asks waiting for
 * him with the side menu's count on its tab, and **Circles**, his circles (before circles is set up, the way to set it
 * up); the gear opens Circles settings. Every title here is the app's own word ([title], [questions], [settingsTitle]),
 * never the server's. It opens on Questions when anything waits there, else on Circles.
 */
// feature: asks.list, circles.edit
class SusCirclesHubController(context: Context, tdlib: Tdlib, private val start: Tab? = null) : SusProfilePager(context, tdlib), SusSection {
  enum class Tab { QUESTIONS, CIRCLES }

  override val sectionId: Int get() = R.id.btn_suslikCircles

  override fun getId(): Int = R.id.controller_suslikCirclesHub

  override fun getName(): CharSequence = title().orEmpty()

  override fun plainHeader(): Boolean = true

  override fun tabTitles(): List<String> = listOf(questions().orEmpty(), title().orEmpty())

  override fun startTab(): Int = (start ?: if (SusCirclesStore.asksWaiting(context()) > 0) Tab.QUESTIONS else Tab.CIRCLES).ordinal

  /** The tabs' pages, made once: each is the circles screen it was before, hosted here. */
  private val made = HashMap<Tab, ViewController<*>>()

  override fun screenTab(tab: Int): Pair<View, ViewController<*>> {
    val t = Tab.entries[tab]
    val c = made.getOrPut(t) {
      when (t) {
        Tab.QUESTIONS -> SusAsksController(context(), tdlib)
        Tab.CIRCLES -> SusCirclesController(context(), tdlib, part = SusCirclesController.Part.CIRCLES)
      }
    }
    return c.getValue() to c
  }

  /** The Questions tab's page (the cards themselves, design 07): the demo's captures scroll it. */
  fun questionsPage(): SusAsksController = made.getOrPut(Tab.QUESTIONS) { SusAsksController(context(), tdlib) } as SusAsksController

  /** The Questions tab's count: the side menu's, one number kept by the store ([SusCirclesStore.asksWaiting]). */
  private val waiting: Counter = Counter.Builder()
    .textSize(12f)
    .backgroundPadding(4f)
    .outlineAffectsBackgroundSize(false)
    .callback { _, sizeChanged -> tabCounterChanged(Tab.QUESTIONS.ordinal, sizeChanged) }
    .build()

  override fun tabCounter(tab: Int): Counter? = if (tab == Tab.QUESTIONS.ordinal) waiting else null

  private val countChanged: () -> Unit = { if (!isDestroyed) waiting.setCount(SusCirclesStore.asksWaiting(context()).toLong(), false, isFocused) }

  init {
    waiting.setCount(SusCirclesStore.asksWaiting(context).toLong(), false, false)
    SusCirclesStore.asksWaitingListeners += countChanged
  }

  // ---------------------------------------------------------------- the gear: Circles settings

  override fun getMenuId(): Int = R.id.menu_suslikCirclesHub

  override fun fillMenuItems(id: Int, header: HeaderView, menu: LinearLayout) {
    if (id != R.id.menu_suslikCirclesHub) return
    header.addButton(menu, R.id.menu_btn_suslikCirclesSettings, R.drawable.baseline_settings_24, getHeaderIconColorId(), this, Screen.dp(49f))
      .contentDescription = settingsTitle()
  }

  override fun onMenuItemPressed(id: Int, view: View) {
    if (id == R.id.menu_btn_suslikCirclesSettings) navigateTo(SusCirclesController(context(), tdlib, part = SusCirclesController.Part.SETTINGS))
  }

  override fun onClick(v: View) {}

  override fun onMoreItemPressed(id: Int) {}

  override fun destroy() {
    SusCirclesStore.asksWaitingListeners -= countChanged
    super.destroy()
  }

  companion object {
    private val cw get() = SusCirclesStore.words

    /** The app's own words for the hub, its Questions tab and its settings page (app-local, in his language). */
    @JvmStatic fun title(): String? = cw.said("hub.title")

    @JvmStatic fun questions(): String? = cw.said("hub.questions")

    @JvmStatic fun settingsTitle(): String? = cw.said("hub.settings")

    /**
     * Opens Circles as the side menu does (a top-level section): the hub on [tab] (null: Questions when anything waits
     * there); before circles is set up on this phone, the page that sets it up, under the same title and with no tabs
     * (design 02: there are no questions or circles yet).
     */
    @JvmStatic fun open(activity: BaseActivity, tab: Tab? = null) {
      me.jagajaga.suslik.ui.SusDrawer.openSection(activity, page(activity, activity.currentTdlib(), tab))
    }

    /**
     * Circles, wherever it is opened from (the side menu, Settings, a link, a notice): the hub once this phone has
     * joined circles, else the page that sets it up. The badge counts only when it is the hub ([SusCirclesStore.joined]).
     */
    @JvmStatic fun page(context: Context, tdlib: Tdlib, tab: Tab? = null): ViewController<*> =
      if (SusCirclesStore.joined(context)) SusCirclesHubController(context, tdlib, tab)
      else SusCirclesController(context, tdlib, part = SusCirclesController.Part.CIRCLES)

    /** The set-up page [c], once this phone has joined: the hub in its place, as a section or where it was pushed. */
    @JvmStatic fun replace(c: ViewController<*>) {
      val hub = SusCirclesHubController(c.context(), c.tdlib(), Tab.CIRCLES)
      val activity = c.context() as? BaseActivity ?: return
      if (c.isSuslikTopLevel) return me.jagajaga.suslik.ui.SusDrawer.openSection(activity, hub)
      val nav = activity.navigation()
      // navigation busy: the hub was never shown, so it lets go of what it listens to; the next focus tries again
      if (!nav.navigateTo(hub)) return hub.destroy()
      hub.postOnAnimationExecute { nav.stack.indexOf(c).takeIf { it >= 0 }?.let { nav.stack.destroy(it) } }
    }
  }
}

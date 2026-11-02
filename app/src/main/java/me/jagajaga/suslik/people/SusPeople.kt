/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import android.content.Context
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.ui.SusLinks
import org.thunderdog.challegram.MainActivity

/** Opening People screens: the drawer item and suslik://people[/voices], suslik://person/<id>[?tab=]. */
object SusPeople {
  /** The People list (or its "voices to name" page) in Telegram X navigation. */
  @JvmStatic
  fun open(context: Context, page: String? = null) {
    val a = context as? MainActivity ?: return context.startActivity(SusLinks.intent(context, SusLink.people(page)))
    val tdlib = a.currentTdlib()
    if (page == "voices") a.navigation().navigateTo(SusVoicesController(a, tdlib))
    else me.jagajaga.suslik.ui.SusDrawer.openSection(a, SusPeopleController(a, tdlib))
  }

  /** A person's page over whatever is on screen; Back returns there. */
  @JvmStatic
  fun openPerson(context: Context, id: String, tab: String? = null) {
    val a = context as? MainActivity ?: return context.startActivity(SusLinks.intent(context, SusLink.person(id, tab)))
    a.navigation().navigateTo(SusPersonController(a, a.currentTdlib()).setPerson(id, tab))
  }
}

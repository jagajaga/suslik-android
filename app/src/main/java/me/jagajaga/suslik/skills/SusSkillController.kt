/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.skills

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.ui.SusLinks
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.DoubleHeaderView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.telegram.TdlibUi
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.ui.InstantViewController
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** A learned skill, drawn by Telegram X's Instant View (see [SkillPage]): what changed first, then the whole skill. */
// feature: skills
class SusSkillController(context: Context, tdlib: Tdlib, private val skill: Skill) : InstantViewController(context, tdlib) {
  private var headerCell: DoubleHeaderView? = null

  init {
    val url = SusLink.skill(skill.name, 0).toUri()
    val preview = TdApi.LinkPreview(url, url, skill.title, skill.title, TdApi.FormattedText("", arrayOf()), "",
      TdApi.LinkPreviewTypeArticle(null), false, false, false, true, false, 2)
    setArguments(Args(preview, SkillPage.build(skill, ::whenText), null))
    // For the emulator check (smoke page skill-notice): which skill and change opened.
    android.util.Log.i("Suslik", "skill page: ${skill.name} change ${skill.change?.at ?: 0} +${skill.change?.added ?: 0} -${skill.change?.removed ?: 0}")
  }

  override fun getId(): Int = R.id.controller_suslikSkill
  override fun getName(): CharSequence = skill.name
  override fun isLocalPage(): Boolean = true
  // No share arrow: a skill lives on the server, a link to it means nothing elsewhere.
  override fun getMenuId(): Int = 0

  // The theme's header, as every other screen (and the frosted bar's colours with liquid glass).
  override fun getHeaderColorId(): Int = if (isSuslikGlassBar) ColorId.filling else ColorId.headerBackground
  override fun getHeaderIconColorId(): Int = if (isSuslikGlassBar) ColorId.icon else ColorId.headerIcon
  override fun getHeaderTextColorId(): Int = if (isSuslikGlassBar) ColorId.text else ColorId.headerText

  override fun getCustomHeaderCell(): View = headerCell ?: DoubleHeaderView(context()).also {
    it.setThemedTextColor(this)
    it.initWithMargin(Screen.dp(16f), true)
    it.setTitle(skill.name)
    it.setSubtitle(if (skill.archived) "Learned skill · archived" else "Learned skill")
    headerCell = it
  }

  override fun onUrlClick(view: View, url: String, promptUser: Boolean, openParameters: TdlibUi.UrlOpenParameters): Boolean {
    val link = SusLink.parse(url) ?: return super.onUrlClick(view, url, promptUser, openParameters)
    (context() as? MainActivity)?.let { SusLinks.route(it, link) }
    return true
  }

  companion object {
    /** "Nov 15, 01:59" (with the year when it isn't this one). */
    fun whenText(ms: Long): String {
      val then = Calendar.getInstance().apply { timeInMillis = ms }
      val sameYear = then.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)
      return SimpleDateFormat(me.jagajaga.suslik.settings.datePattern(if (sameYear) "MMMd" else "yMMMd") + ", HH:mm", me.jagajaga.suslik.settings.uiLocale()).format(Date(ms))
    }
  }
}

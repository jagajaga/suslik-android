/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.content.Context
import android.widget.Toast
import me.jagajaga.meetingsync.MeetingSync
import me.jagajaga.meetingsync.MeetingSyncHost
import me.jagajaga.meetingsync.Access
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.ui.SusLinks
import me.jagajaga.suslik.ui.SusStrings
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.telegram.TdlibManager
import org.thunderdog.challegram.tool.UI

/**
 * Meetings and People: Telegram X screens (SusMeetingsController, SusRecordingController, people/, map/), meetingsync-core's API
 * talking to meeting-sync through suslik-gateway with this device's Suslik session.
 */
object SusMeetings {
  /** Points the shared code at the gateway's proxy with the signed-in session (no meeting-sync token on the phone). */
  @JvmStatic
  fun install(context: Context) {
    val app = context.applicationContext
    MeetingSync.host = object : MeetingSyncHost {
      override val defaultServer = ""
      override val defaultToken = ""
      // One read of the sign-in: its server, login and account belong together (never one of each of two sign-ins).
      override val fixedAccess: Access? get() = awaitSession().let { SusEngine.signIn() }?.let { s ->
        val demo = s.server == me.jagajaga.suslik.core.FakeBackend.DEMO_URL
        val server = if (demo && me.jagajaga.suslik.settings.SusDemo.watcher(app)) me.jagajaga.suslik.settings.SusDemo.WATCH_SERVER
          else s.server.trimEnd('/') + "/api/v1/meetings"
        // The demo has no accounts to keep apart: its recordings carry no owner (a real one's are held from it).
        if (demo) Access(server, s.token) else Access(server, s.token, s.owner, s.id, s.ownerLabel, accounts = true)
      }
      override fun accountUnknown() = SusEngine.recheckOwner()
      override fun switchedRecordings(context: Context, count: Int) = SusUploads.notifySwitched(context, count)
      override val uploadChannelId: String get() = SusUploads.CHANNEL
      override val uploadSmallIcon: Int get() = org.thunderdog.challegram.R.drawable.suslik_notification
    }
  }

  /** An upload worker may run in a process the app never opened: start the engine so it loads the stored session. */
  private fun awaitSession() {
    if (SusEngine.sessionToken() != null || android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return
    runCatching { TdlibManager.instance().current() }
    for (i in 0 until 50) {
      if (SusEngine.sessionToken() != null) return
      Thread.sleep(100)
    }
  }

  const val SECTION_MEETINGS = "recordings"
  const val SECTION_PEOPLE = "people"

  const val SECTION_MAP = "map?person={person}&focus={focus}"

  /**
   * Opens a section, optionally at a target over its list ("recording/<id>", "person/<id>", "map?focus=<id>"):
   * Meetings and recordings here, People through [me.jagajaga.suslik.people.SusPeople], the map through
   * [me.jagajaga.suslik.map.SusMapController]. All Telegram X screens; Back returns to the list.
   */
  @JvmStatic
  fun open(context: Context, section: String, target: String? = null) {
    val activity = context as? org.thunderdog.challegram.MainActivity
    if (section == SECTION_MEETINGS && activity != null && openNative(activity, target)) return
    if (section == SECTION_MEETINGS && activity == null) {
      // From a notification or another activity: through MainActivity, which routes here again.
      context.startActivity(SusLinks.intent(context, if (target?.startsWith("recording/") == true) SusLink.meeting(target.removePrefix("recording/")) else SusLink.meetings()))
      return
    }
    if (section == SECTION_PEOPLE) {
      val person = target?.takeIf { it.startsWith("person/") }?.removePrefix("person/")
      if (person != null) me.jagajaga.suslik.people.SusPeople.openPerson(context, person) else me.jagajaga.suslik.people.SusPeople.open(context, null)
      return
    }
    if (section == SECTION_MAP) {
      openMap(context, target?.substringAfter("focus=", "")?.ifEmpty { null })
    }
  }

  /** suslik://meetings, suslik://meeting/<id>[?tab=summary|transcript|people|notes|naming]. */
  @JvmStatic
  /** [seconds] > 0: the transcript at that moment (a search result's moment in the meeting). */
  fun openLink(activity: org.thunderdog.challegram.MainActivity, id: String?, tab: String?, seconds: Long = 0) {
    openNative(activity, id?.let { "recording/$it" }, tab, seconds = seconds)
  }

  private fun openNative(activity: org.thunderdog.challegram.MainActivity, target: String?, tab: String? = null, attempt: Int = 0, seconds: Long = 0): Boolean {
    val nav = activity.navigation() ?: return false
    if ((nav.isAnimating || nav.headerView?.isAnimating == true) && attempt < 20) {
      // A link that arrives mid-transition (theme change, another push) waits for it; pushing then leaves the stack half-built.
      UI.post({ openNative(activity, target, tab, attempt + 1, seconds) }, 150)
      return true
    }
    val tdlib = activity.currentTdlib()
    val id = target?.takeIf { it.startsWith("recording/") }?.removePrefix("recording/")
    if (id == null) {
      if (nav.currentStackItem !is SusMeetingsController) me.jagajaga.suslik.ui.SusDrawer.openSection(activity, SusMeetingsController(activity, tdlib))
      return true
    }
    val current = nav.currentStackItem
    if (current is SusRecordingController && current.recordingId == id) {
      if (seconds > 0) current.seekTo(seconds.toDouble())
      current.showTab(tab)
      return true
    }
    nav.navigateTo(SusRecordingController.create(activity, tdlib, id, null, tab, seconds.toDouble()))
    return true
  }

  /** The meetings map (design 17), centred on a meeting when given. */
  fun openMap(context: Context, focus: String?) {
    val link = if (focus != null) SusLink.mapAtMeeting(focus) else SusLink.map()
    (context as? org.thunderdog.challegram.MainActivity)?.let { me.jagajaga.suslik.map.SusMapController.open(it, link) }
      ?: context.startActivity(SusLinks.intent(context, link))
  }

  fun openUploads(context: Context) {
    (context as? org.thunderdog.challegram.MainActivity)?.let {
      it.navigation().navigateTo(me.jagajaga.suslik.settings.SusUploadsController(it, it.currentTdlib()))
    }
  }

  /** One "Discuss" / "Ask Suslik" request at a time; each carries its own client key (the gateway is idempotent on it). */
  private val discussRequest = me.jagajaga.suslik.core.DiscussRequest()

  val isDiscussing: Boolean get() = discussRequest.isRunning

  /**
   * "Discuss": the gateway makes a Suslik chat bound to the recordings; open it once the engine has it. Taps while a
   * request is on its way are ignored; `finished` runs on the UI thread once it answered, chat or error.
   */
  fun discuss(context: Context, ids: List<String>, open: ((Long) -> Unit)? = null, finished: (() -> Unit)? = null, after: () -> Unit) {
    val clientKey = discussRequest.start() ?: return
    val done = {
      discussRequest.finish(clientKey)
      UI.post { finished?.invoke() }
    }
    val client = TdlibManager.instance().current().client()
    val body = JSONObject().put("recordingIds", JSONArray(ids)).put("lang", "en")
      .put("clientKey", clientKey).toString()
    UI.showToast(SusStrings.get(SusStrings.DISCUSS_OPENING), Toast.LENGTH_SHORT)
    client.send(SusFunctions.Api("POST", "/api/v1/discussions", body)) { r ->
      if (r !is TdApi.Text) {
        done()
        UI.post { UI.showToast(me.jagajaga.suslik.core.PlainReason.of(r, null), Toast.LENGTH_LONG) }
        return@send
      }
      val chatId = JSONObject(r.text).optLong("id")
      awaitChat(client, chatId, 0) {
        done()
        UI.post {
          after()
          if (open != null) open(chatId) else context.startActivity(SusLinks.intent(context, SusLink.chat(chatId, 0)))
        }
      }
    }
  }

  /** The chat arrives over the live stream; ask a few times rather than open a chat the engine lacks. */
  private fun awaitChat(client: org.drinkless.tdlib.Client, chatId: Long, attempt: Int, then: () -> Unit) {
    client.send(TdApi.GetChat(chatId)) { r ->
      if (r is TdApi.Chat || attempt >= 15) then()
      else UI.post({ awaitChat(client, chatId, attempt + 1, then) }, 200)
    }
  }
}

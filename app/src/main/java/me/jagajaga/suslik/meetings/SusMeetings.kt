/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import me.jagajaga.meetingsync.MeetingSync
import me.jagajaga.meetingsync.MeetingSyncHost
import me.jagajaga.meetingsync.ui.AppTheme
import me.jagajaga.meetingsync.ui.DiscussTarget
import me.jagajaga.meetingsync.ui.Load
import me.jagajaga.meetingsync.ui.LocalDiscussTarget
import me.jagajaga.meetingsync.ui.LocalServerWork
import me.jagajaga.meetingsync.ui.MapScreen
import me.jagajaga.meetingsync.ui.PendingIndicator
import me.jagajaga.meetingsync.ui.PeopleScreen
import me.jagajaga.meetingsync.ui.PersonScreen
import me.jagajaga.meetingsync.ui.LocalPersonExtras
import me.jagajaga.meetingsync.ui.LocalRecordingExtras
import me.jagajaga.meetingsync.ui.PersonRef
import me.jagajaga.meetingsync.ui.RecordingScreen
import me.jagajaga.meetingsync.ui.RecordingsScreen
import me.jagajaga.meetingsync.ui.SameScreen
import me.jagajaga.meetingsync.ui.ServerWork
import me.jagajaga.meetingsync.ui.WorkSnackbar
import me.jagajaga.meetingsync.ui.api
import me.jagajaga.meetingsync.ui.rememberLoad
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.ui.SusLinks
import me.jagajaga.suslik.ui.SusStrings
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.telegram.TdlibManager
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.UI

/**
 * Meetings and People: Meeting Sync's own Compose screens (shared module, third_party/meeting-sync),
 * talking to meeting-sync through suslik-gateway with this device's Suslik session.
 */
object SusMeetings {
  /** Points the shared code at the gateway's proxy with the signed-in session (no meeting-sync token on the phone). */
  @JvmStatic
  fun install() {
    MeetingSync.host = object : MeetingSyncHost {
      override val defaultServer = ""
      override val defaultToken = ""
      override val fixedServer: String? get() = awaitSession().let { SusEngine.sessionServer() }?.trimEnd('/')?.let { "$it/api/v1/meetings" }
      override val fixedToken: String? get() = awaitSession().let { SusEngine.sessionToken() }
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
   * Opens a section, optionally at a target over its list ("recording/<id>", "person/<id>"). Meetings and recordings
   * are native Telegram X screens over the chat list (Back returns to the list); the rest is still Meeting Sync's.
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
    openCompose(context, section, target)
  }

  /** suslik://meetings, suslik://meeting/<id>[?tab=summary|transcript|people|notes|naming]. */
  @JvmStatic
  fun openLink(activity: org.thunderdog.challegram.MainActivity, id: String?, tab: String?) {
    openNative(activity, id?.let { "recording/$it" }, tab)
  }

  private fun openNative(activity: org.thunderdog.challegram.MainActivity, target: String?, tab: String? = null, attempt: Int = 0): Boolean {
    val nav = activity.navigation() ?: return false
    if ((nav.isAnimating || nav.headerView?.isAnimating == true) && attempt < 20) {
      // A link that arrives mid-transition (theme change, another push) waits for it; pushing then leaves the stack half-built.
      UI.post({ openNative(activity, target, tab, attempt + 1) }, 150)
      return true
    }
    val tdlib = activity.currentTdlib()
    val id = target?.takeIf { it.startsWith("recording/") }?.removePrefix("recording/")
    if (id == null) {
      if (nav.currentStackItem !is SusMeetingsController) nav.navigateTo(SusMeetingsController(activity, tdlib))
      return true
    }
    val current = nav.currentStackItem
    if (current is SusRecordingController && current.recordingId == id) {
      current.showTab(tab)
      return true
    }
    val hadList = nav.stack.findLastById(org.thunderdog.challegram.R.id.controller_suslikMeetings) != null
    val page = SusRecordingController.create(activity, tdlib, id, null, tab)
    if (nav.navigateTo(page) && !hadList) {
      // The recording sits on the Meetings list, so Back goes there.
      nav.stack.insertBack(SusMeetingsController(activity, tdlib))
    }
    return true
  }

  /** The meetings map (native, notes/map), centred on [focus] when given. */
  fun openMap(context: Context, focus: String?) {
    val a = context as? org.thunderdog.challegram.MainActivity
    if (a != null) a.navigation().navigateTo(me.jagajaga.suslik.map.SusMapController(a, a.currentTdlib(), null, focus))
    else openCompose(context, SECTION_MAP, focus?.let { "map?focus=$it" })
  }

  fun openUploads(context: Context) {
    (context as? org.thunderdog.challegram.MainActivity)?.let {
      it.navigation().navigateTo(me.jagajaga.suslik.settings.SusUploadsController(it, it.currentTdlib()))
    }
  }

  private fun openCompose(context: Context, section: String, target: String?) {
    context.startActivity(Intent(context, SusMeetingsActivity::class.java)
      .putExtra("section", section).putExtra("target", target)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
  }

  /** "Discuss": the gateway makes a Suslik chat bound to the recordings; open it once the engine has it. */
  fun discuss(context: Context, ids: List<String>, after: () -> Unit) {
    val client = TdlibManager.instance().current().client()
    val body = JSONObject().put("recordingIds", JSONArray(ids)).toString()
    UI.showToast(SusStrings.get(SusStrings.DISCUSS_OPENING), Toast.LENGTH_SHORT)
    client.send(SusFunctions.Api("POST", "/api/v1/discussions", body)) { r ->
      if (r !is TdApi.Text) {
        UI.post { UI.showToast((r as? TdApi.Error)?.message ?: "?", Toast.LENGTH_LONG) }
        return@send
      }
      val chatId = JSONObject(r.text).optLong("id")
      awaitChat(client, chatId, 0) {
        UI.post {
          after()
          context.startActivity(SusLinks.intent(context, SusLink.chat(chatId, 0)))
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

class SusMeetingsActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val section = intent.getStringExtra("section") ?: SusMeetings.SECTION_MEETINGS
    val target = intent.getStringExtra("target")
    setContent {
      AppTheme(dark = Theme.isDark(), dynamic = false) {
        MeetingsNav(section, if (savedInstanceState == null) target else null)
      }
    }
  }

  @Composable
  private fun MeetingsNav(section: String, target: String?) {
    val nav = rememberNavController()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val work = remember { ServerWork(scope, snack) { api(ctx) } }
    val discuss = remember { DiscussTarget(SusStrings.get(SusStrings.DISCUSS)) { ids, after -> SusMeetings.discuss(ctx, ids, after) } }
    // A deep link builds the stack: the section's list, then the target over it (Back goes to the list).
    LaunchedEffect(target) { if (target != null) nav.navigate(target) }
    CompositionLocalProvider(LocalServerWork provides work, LocalDiscussTarget provides discuss, LocalPersonExtras provides { ref -> PersonMentions(ref); me.jagajaga.suslik.notes.PersonNotes(ref.id, ref.name) },
      LocalRecordingExtras provides { id -> me.jagajaga.suslik.notes.MeetingNotes(id) }) {
      Scaffold(snackbarHost = { SnackbarHost(snack) { WorkSnackbar(it) } }) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad)) {
          NavHost(nav, startDestination = section) {
            composable("recordings") { RecordingsScreen(0) { nav.navigate("recording/$it") } }
            composable("recording/{id}") { e ->
              RecordingScreen(e.arguments!!.getString("id")!!, onBack = { if (!nav.popBackStack()) finish() },
                onPerson = { nav.navigate("person/$it") }, onMap = { nav.navigate("map?focus=$it") })
            }
            composable("people") { PeopleScreen(onOpen = { nav.navigate("person/$it") }, onReview = { nav.navigate("same") }) }
            composable("same") { SameScreen(onBack = { if (!nav.popBackStack()) finish() }, onPerson = { nav.navigate("person/$it") }) }
            composable("person/{id}") { e ->
              PersonScreen(e.arguments!!.getString("id")!!, onBack = { if (!nav.popBackStack()) finish() },
                onRecording = { nav.navigate("recording/$it") }, onMap = { pid -> nav.navigate("map?person=$pid") },
                onPerson = { nav.navigate("person/$it") })
            }
            composable("map?person={person}&focus={focus}", arguments = listOf(
              navArgument("person") { type = NavType.StringType; nullable = true; defaultValue = null },
              navArgument("focus") { type = NavType.StringType; nullable = true; defaultValue = null },
            )) { e ->
              val person = e.arguments?.getString("person")
              val label = (rememberLoad(person) { a -> person?.let { a.voiceDetail(it).voice.label } }.state.value as? Load.Ok)?.value
              MapScreen(person, label, e.arguments?.getString("focus"), onClearPerson = { nav.navigate("map") },
                onOpen = { nav.navigate("recording/$it") })
            }
          }
          PendingIndicator(work.pending)
        }
      }
    }
  }
}

/** On a person's page: messages in Suslik chats that mention them (by name or alias); tap opens the chat there. */
@Composable
private fun PersonMentions(ref: PersonRef) {
  val ctx = LocalContext.current
  val names = remember(ref) { (listOf(ref.name) + ref.aliases).map { it.trim() }.filter { it.length >= 3 && it != "?" }.distinct().take(4) }
  var hits by remember(ref) { mutableStateOf<List<Mention>?>(null) }
  LaunchedEffect(names) { hits = searchMentions(names) }
  androidx.compose.foundation.layout.Column(Modifier.padding(top = androidx.compose.ui.unit.Dp(8f))) {
    androidx.compose.material3.Text(SusStrings.get(SusStrings.MENTIONED_IN_CHATS), style = androidx.compose.material3.MaterialTheme.typography.titleSmall)
    val list = hits
    when {
      list == null -> androidx.compose.material3.LinearProgressIndicator(Modifier.padding(top = androidx.compose.ui.unit.Dp(8f)))
      list.isEmpty() -> androidx.compose.material3.Text(SusStrings.get(SusStrings.NOT_MENTIONED), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
      else -> list.forEach { m ->
        androidx.compose.material3.ListItem(
          headlineContent = { androidx.compose.material3.Text(m.chatTitle, maxLines = 1) },
          supportingContent = { androidx.compose.material3.Text(m.snippet, maxLines = 2) },
          modifier = Modifier.clickable { ctx.startActivity(SusLinks.intent(ctx, SusLink.chat(m.chatId, m.messageId))) },
        )
      }
    }
  }
}

private data class Mention(val chatId: Long, val messageId: Long, val chatTitle: String, val snippet: String)

/** Gateway search (all chats, newest first) for each name; one hit per message, at most 12. */
private suspend fun searchMentions(names: List<String>): List<Mention> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
  val tdlib = TdlibManager.instance().current()
  val out = LinkedHashMap<String, Mention>()
  for (name in names) {
    val json = kotlinx.coroutines.suspendCancellableCoroutine<String?> { cont ->
      tdlib.client().send(SusFunctions.Api("GET", "/api/v1/search?q=" + java.net.URLEncoder.encode(name, "UTF-8") + "&limit=20", null)) { r ->
        cont.resumeWith(Result.success((r as? TdApi.Text)?.text))
      }
    } ?: continue
    val arr = runCatching { JSONObject(json).getJSONArray("messages") }.getOrNull() ?: continue
    for (i in 0 until arr.length()) {
      val m = arr.getJSONObject(i)
      val chatId = m.optLong("chatId"); val id = m.optLong("id")
      val text = m.optString("text")
      val at = text.indexOf(name, ignoreCase = true).coerceAtLeast(0)
      val snippet = text.substring((at - 40).coerceAtLeast(0), (at + 80).coerceAtMost(text.length)).replace(Regex("\\s+"), " ").trim()
      out.putIfAbsent("$chatId:$id", Mention(chatId, id, tdlib.chatTitle(chatId) ?: "", snippet))
      if (out.size >= 12) break
    }
  }
  out.values.toList()
}

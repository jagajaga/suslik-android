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
      override val fixedServer: String? get() = SusEngine.sessionServer()?.trimEnd('/')?.let { "$it/api/v1/meetings" }
      override val fixedToken: String? get() = SusEngine.sessionToken()
    }
  }

  const val SECTION_MEETINGS = "recordings"
  const val SECTION_PEOPLE = "people"

  /** Opens a section, optionally at a target over its list ("recording/<id>", "person/<id>"). */
  @JvmStatic
  fun open(context: Context, section: String, target: String? = null) {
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
    CompositionLocalProvider(LocalServerWork provides work, LocalDiscussTarget provides discuss) {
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

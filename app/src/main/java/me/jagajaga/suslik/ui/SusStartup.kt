/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import android.util.Log
import me.jagajaga.suslik.core.FakeBackend
import me.jagajaga.suslik.core.SusEngine
import org.thunderdog.challegram.R
import java.io.File

/** Things the app sets up once per process (before the engine starts). */
object SusStartup {
  @JvmStatic
  fun install(context: Context) {
    // The owner's picture is Suslik's (side menu header, Settings): a file the engine can hand out as a TDLib photo.
    val avatar = File(context.filesDir, "suslik-avatar-v1.png")
    try {
      if (!avatar.isFile) {
        val tmp = File(context.filesDir, avatar.name + ".tmp")
        context.resources.openRawResource(R.drawable.suslik_avatar).use { input -> tmp.outputStream().use { input.copyTo(it) } }
        tmp.renameTo(avatar)
      }
      SusEngine.ownerPhotoPath = avatar.path
    } catch (e: Exception) {
      Log.w("Suslik", "owner picture: $e")
    }
    SusThinking.install(context)
    // Namings in progress (People / Meetings): what was running before this start, then what the server still runs.
    me.jagajaga.suslik.people.SusNaming.install(context)
    org.thunderdog.challegram.tool.UI.post({ runCatching { me.jagajaga.suslik.people.SusNaming.adopt() } }, 8000)
    me.jagajaga.suslik.core.BackgroundWork.setStorage(java.io.File(context.filesDir, "suslik-background-work.json"))
    // The demo's network as the last run left it (CI's offline gate restarts the app with it down; feature cache.offline).
    me.jagajaga.suslik.settings.SusDemo.net(context) // also sets the engine's demo server's
    // The demo's circles as the last run left them: what was signed there is still in its history.
    me.jagajaga.suslik.core.circles.DemoCircles.setStorage(File(context.filesDir, "demo-circles.json"), org.thunderdog.challegram.BuildConfig.VERSION_CODE.toString()) {
      me.jagajaga.suslik.circles.SusCirclesStore.demoReset(context)
    }
    // Sample data of the native screens for the offline demo (server "demo").
    FakeBackend.extraRoutes = FakeBackend.DemoRoutes { _, path, _ -> me.jagajaga.suslik.notes.NotesDemo.answer(path) }
    FakeBackend.demoMeetings = FakeBackend.DemoMeetings { id -> me.jagajaga.suslik.meetings.MeetingsDemo.contextMeeting(id) }
  }
}

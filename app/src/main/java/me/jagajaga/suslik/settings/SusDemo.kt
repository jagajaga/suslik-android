/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.content.Context
import me.jagajaga.meetingsync.FileUpload
import me.jagajaga.meetingsync.Prefs
import me.jagajaga.meetingsync.RemoteRecording
import me.jagajaga.meetingsync.UploadBook
import me.jagajaga.suslik.core.FakeBackend
import me.jagajaga.suslik.core.SusEngine

/**
 * Sample data for the offline demo (server "demo"), matching the design mockups, so every screen can be captured on the
 * CI emulator without the owner's data. Nothing here runs when signed in to a real server.
 */
object SusDemo {
  const val HOST = "suslik.example.com"
  const val CACHE_BYTES = 1_400_000_000L

  val isActive: Boolean get() = SusEngine.sessionServer() == FakeBackend.DEMO_URL

  /** The demo never watches a real folder; the switch only shows its state. */
  fun setUploading(context: Context, on: Boolean) {
    context.getSharedPreferences("suslik_meetings", Context.MODE_PRIVATE).edit().putBoolean("upload", on).apply()
  }

  /** Demo: the instant-upload switch only shows its state (no service). */
  fun setInstant(context: Context, on: Boolean) {
    context.getSharedPreferences("suslik_meetings", Context.MODE_PRIVATE).edit().putBoolean("instant", on).apply()
  }

  fun setBatteryOk(context: Context, ok: Boolean) {
    context.getSharedPreferences("suslik_meetings", Context.MODE_PRIVATE).edit().putBoolean("demo_battery_ok", ok).commit()
  }

  /**
   * The demo's network (the cache captures, CI's offline gate; feature cache.offline): "normal", "slow" (every read
   * answers after [SLOW_NET_MS]), "offline" (no network: every call fails at once, as in airplane mode) or "hang" (the
   * server does not answer: every call fails after [HANG_MS], the read timeout). The engine's demo server
   * ([me.jagajaga.suslik.core.FakeBackend.setNetwork]) and the app's own demo data (People, Meetings) both follow it.
   * Kept across restarts.
   */
  const val SLOW_NET_MS = 8000L
  const val OFFLINE_MS = 300L
  val HANG_MS = me.jagajaga.suslik.core.Freshness.READ_TIMEOUT_S * 1000L

  @Volatile
  private var netMode: String? = null

  fun setNet(context: Context, mode: String) {
    context.getSharedPreferences("suslik_meetings", Context.MODE_PRIVATE).edit().putString("demo_net", mode).commit()
    netMode = mode
    me.jagajaga.suslik.core.FakeBackend.setNetwork(mode)
    android.util.Log.i("Suslik", "demo network: $mode")
    if (mode == "normal" || mode == "slow") me.jagajaga.suslik.cache.SusNet.back()
  }

  fun net(context: Context?): String = netMode
    ?: context?.getSharedPreferences("suslik_meetings", Context.MODE_PRIVATE)?.getString("demo_net", "normal")?.also {
      netMode = it
      me.jagajaga.suslik.core.FakeBackend.setNetwork(it)
    }
    ?: "normal"

  /** How long a demo read takes, or null when it fails ([readFailure] says how, after [failDelay]). */
  fun readDelay(context: Context?): Long? = when (net(context)) {
    "slow" -> SLOW_NET_MS
    "offline", "hang" -> null
    else -> 0L
  }

  /** How long a failing demo read takes to fail: at once offline, the read timeout on a hanging server. */
  fun failDelay(context: Context?): Long = if (net(context) == "hang") HANG_MS else OFFLINE_MS

  /** The failing demo read's message, as the engine words its failures (SusNet tells offline from a timeout by it). */
  fun readFailure(context: Context?): String = if (net(context) == "hang") "Network error: timeout" else "Network error: Unable to resolve host"

  /** A demo read over [net]: waits like the network would, and throws when it is offline or hangs. */
  suspend fun read(context: Context?) {
    val delay = readDelay(context)
    if (delay == null) {
      kotlinx.coroutines.delay(failDelay(context))
      throw if (net(context) == "hang") java.net.SocketTimeoutException(readFailure(context)) else java.io.IOException(readFailure(context))
    }
    if (delay > 0) kotlinx.coroutines.delay(delay)
  }

  /**
   * CI's "pair" smoke page (suslik://demo-pair-checks/on, /off; feature: auth.pair): the sign-in screen's sheets say in
   * the log what they ask and where their rows are, as the demo checks' sheets do (the UI dump misses them). Kept across
   * restarts, since the page force-stops the app. Off unless that link turned it on: a user's phone never logs them.
   */
  @Volatile
  private var pairChecks: Boolean? = null

  fun setPairChecks(context: Context, on: Boolean) {
    context.getSharedPreferences("suslik_meetings", Context.MODE_PRIVATE).edit().putBoolean("demo_pair_checks", on).commit()
    pairChecks = on
    android.util.Log.i("Suslik", "demo pair checks: $on")
  }

  fun pairChecks(context: Context?): Boolean = pairChecks
    ?: context?.getSharedPreferences("suslik_meetings", Context.MODE_PRIVATE)?.getBoolean("demo_pair_checks", false)?.also { pairChecks = it }
    ?: false

  /** Where the demo's real watcher sends (CI latency check): a closed port, so each upload request fails at once. */
  const val WATCH_SERVER = "https://127.0.0.1:9/api/v1/meetings"

  @Volatile
  var watcherOn = false
    private set

  fun useWatcher(context: Context) {
    context.getSharedPreferences("suslik_meetings", Context.MODE_PRIVATE).edit().putBoolean("demo_watch", true).commit()
    watcherOn = true
  }

  /** The demo's watcher stays on in a new process (the worker may start one). */
  fun watcher(context: Context): Boolean =
    watcherOn || context.getSharedPreferences("suslik_meetings", Context.MODE_PRIVATE).getBoolean("demo_watch", false)

  /** Demo: the battery row as on a phone that is still battery optimised (the state uploads were late in). */
  fun battery(context: Context): me.jagajaga.suslik.core.UploadPower.Battery =
    if (context.getSharedPreferences("suslik_meetings", Context.MODE_PRIVATE).getBoolean("demo_battery_ok", false))
      me.jagajaga.suslik.core.UploadPower.Battery.UNRESTRICTED else me.jagajaga.suslik.core.UploadPower.Battery.OPTIMIZED

  private const val MB = 1_048_576L

  fun seedUploads(context: Context) {
    val prefs = Prefs(context)
    if (prefs.uploads().keys.any { it.startsWith("demo:") }) return
    setUploading(context, true)
    prefs.shrink = true
    prefs.network = me.jagajaga.meetingsync.NetworkMode.ROAMING
    val now = System.currentTimeMillis()
    val day = 86_400_000L
    val files = listOf(
      FileUpload("demo:1", "Voice 261101_174406.m4a", 38 * MB, state = FileUpload.State.Uploading, sent = 24 * MB, speed = 5_100_000L, updated = now),
      FileUpload("demo:2", "Voice 261101_170213.m4a", 12 * MB, state = FileUpload.State.Queued, updated = now - 40 * 60_000L),
      FileUpload("demo:3", "Voice 261027_150000.m4a", 16 * MB, sha = "s3", state = FileUpload.State.Uploaded, updated = now - 5 * day),
      FileUpload("demo:4", "Voice 261027_110000.m4a", 8 * MB + 400 * 1024, sha = "s4", state = FileUpload.State.Uploaded, updated = now - 5 * day - 3_600_000L),
      FileUpload("demo:5", "Voice 261025_100000.m4a", 70 * MB, sha = "s5", state = FileUpload.State.Uploaded, updated = now - 6 * day),
    ).associateBy { it.key }
    context.getSharedPreferences("meeting-sync", Context.MODE_PRIVATE).edit().putString("uploads", UploadBook.toJson(files)).commit()
  }

  /** Sent from this phone while a slow link makes the phone shrink a recording first, with another one waiting. Invented. */
  fun seedShrinking(context: Context) {
    val now = System.currentTimeMillis()
    val files = listOf(
      FileUpload("demo:z1", "Voice 261204_093015.m4a", 60 * MB, state = FileUpload.State.Shrinking, updated = now),
      FileUpload("demo:z2", "Voice 261204_090112.m4a", 12 * MB, state = FileUpload.State.Queued, updated = now - 60_000L),
    ).associateBy { it.key }
    context.getSharedPreferences("meeting-sync", Context.MODE_PRIVATE).edit().putString("uploads", UploadBook.toJson(files)).commit()
  }

  /**
   * Sent from this phone with two recordings held (meetingsync UploadOwner): one queued under another account, one the
   * server refused; then the usual sample rows. Invented names and sizes.
   */
  fun seedHeld(context: Context) {
    val now = System.currentTimeMillis()
    val day = 86_400_000L
    val files = listOf(
      FileUpload("demo:h1", "Voice 261204_093015.m4a", 21 * MB, state = FileUpload.State.Held, updated = now - 20 * 60_000L,
        error = me.jagajaga.meetingsync.UploadWorker.heldOtherText("Ada on suslik.example.org")),
      FileUpload("demo:h2", "Voice 261203_161040.m4a", 9 * MB, state = FileUpload.State.Held, updated = now - 3 * 3_600_000L,
        error = me.jagajaga.meetingsync.UploadWorker.HELD_REFUSED_TEXT),
      FileUpload("demo:3", "Voice 261027_150000.m4a", 16 * MB, sha = "s3", state = FileUpload.State.Uploaded, updated = now - 5 * day),
      FileUpload("demo:4", "Voice 261027_110000.m4a", 8 * MB + 400 * 1024, sha = "s4", state = FileUpload.State.Uploaded, updated = now - 5 * day - 3_600_000L),
    ).associateBy { it.key }
    context.getSharedPreferences("meeting-sync", Context.MODE_PRIVATE).edit().putString("uploads", UploadBook.toJson(files)).commit()
  }

  fun recordings(): List<RemoteRecording> = listOf(
    RemoteRecording("r3", "Voice 261027_150000.m4a", "done", "done", "Meeting 2", "2026-10-27T15:00:00", 3000.0, null, sha256 = "s3"),
    RemoteRecording("r4", "Voice 261027_110000.m4a", "done", "done", "Meeting 3", "2026-10-27T11:00:00", 1500.0, null, sha256 = "s4"),
    RemoteRecording("r5", "Voice 251025_100000.m4a", "done", "done", "Greenhouse supplier showroom tour", "2026-10-25T10:00:00", 5400.0, null, sha256 = "s5"),
  )
}

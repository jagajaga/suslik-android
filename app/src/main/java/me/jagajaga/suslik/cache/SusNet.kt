/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.cache

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import me.jagajaga.suslik.core.Freshness
import me.jagajaga.suslik.settings.SusDemo
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import java.lang.ref.WeakReference

/**
 * Whether the phone can reach a network at all (the indicator's "Offline" is the phone's, not the server's: a server
 * that refuses or does not answer is "Couldn't update"), what a failure was, and a call-back for when the network is
 * back. The demo's network switch (suslik://settings/demo-net-offline) counts as no network.
 */
// feature: cache.offline
object SusNet {
  private var app: Context? = null
  private val waiting = ArrayList<Pair<WeakReference<ViewController<*>>, () -> Unit>>()
  private var listening = false
  private val always = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

  // The chat list asks before any section opened SusCache: the app's context from Telegram X then.
  private fun context(): Context? = app ?: (SusCache.context ?: runCatching { UI.getContext()?.applicationContext }.getOrNull())?.also { app = it }

  @JvmStatic
  fun online(): Boolean {
    val ctx = context()
    if (SusDemo.isActive) return SusDemo.net(ctx) != "offline"
    val cm = ctx?.getSystemService(ConnectivityManager::class.java) ?: return true
    val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
  }

  /** A failure as the screen tells it: offline when the phone has no network, else what the engine's error says. */
  @JvmStatic
  fun failure(code: Int, message: String?): Freshness.Failure {
    if (!online()) return Freshness.Failure.OFFLINE
    val f = Freshness.of(if (code == 0 && !looksLikeNetwork(message)) -1 else code, message)
    return if (f == Freshness.Failure.OFFLINE) Freshness.Failure.UNREACHABLE else f
  }

  /** What a page with nothing saved says for a failure with [message]: the contract's words when it never got an answer. */
  @JvmStatic
  fun words(message: String?, fallback: String): String {
    val f = failure(0, message)
    return if (f == Freshness.Failure.SERVER) message?.takeIf { it.isNotEmpty() && !me.jagajaga.suslik.core.PlainReason.isRaw(it) } ?: fallback else Freshness.nothingSaved(f, "")
  }

  /** Messages of a request that never got an answer (the engine's "Network error: …", OkHttp's, the demo's). */
  private fun looksLikeNetwork(message: String?): Boolean {
    val m = message?.lowercase() ?: return true
    return listOf("network error", "unable to resolve", "failed to connect", "timeout", "timed out", "no connection", "нет соединения",
      "connection", "unreachable", "socket").any { m.contains(it) }
  }

  /** [then] once, on the main thread, when the network is back ([owner] gone: never). One per screen. */
  fun whenOnline(owner: ViewController<*>, then: () -> Unit) {
    synchronized(waiting) {
      waiting.removeAll { it.first.get() == null || it.first.get() === owner }
      waiting.add(WeakReference<ViewController<*>>(owner) to then)
    }
    listen()
  }

  /** [then] every time the network is back, on the main thread, as long as the app runs. */
  fun whenBack(then: () -> Unit) {
    always.add(then)
    listen()
  }

  /** A change made offline was refused once sent: a quiet message; the Inbox reloads what the server holds. */
  @JvmStatic
  fun refused(what: String?, message: String?) {
    android.util.Log.w("Suslik", "change refused: $what")
    UI.post {
      UI.showToast(Freshness.refused(what, message), android.widget.Toast.LENGTH_LONG)
      if (what?.startsWith("inbox:") == true) me.jagajaga.suslik.inbox.SusInbox.bump()
    }
  }

  /** The network came back (the system's call-back, or the demo's switch). */
  @JvmStatic
  fun back() {
    UI.post { always.forEach { it() } }
    val due = synchronized(waiting) { ArrayList(waiting).also { waiting.clear() } }
    if (due.isEmpty()) return
    android.util.Log.i("Suslik", "sync: network back, asking ${due.size} screen(s) again")
    UI.post { due.forEach { (owner, then) -> if (owner.get()?.isDestroyed == false) then() } }
  }

  private fun listen() {
    if (listening) return
    val cm = context()?.getSystemService(ConnectivityManager::class.java) ?: return
    listening = true
    runCatching {
      cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
          if (!SusDemo.isActive) back()
        }
      })
    }.onFailure { listening = false }
  }
}

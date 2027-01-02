/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.cache

import android.view.ViewGroup
import android.widget.FrameLayout
import me.jagajaga.suslik.core.Freshness
import me.jagajaga.suslik.core.SusEngine
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI

/**
 * The chat list's freshness ([SusSync], the one indicator): the chats the engine showed from the phone's copy
 * (sus ChatStore) say "Updating…" while the server's list is slow to come, and the chat list says "Offline · updated
 * 5 min ago" (the server's last list) whenever the phone has no network. Telegram X's header keeps its own "Connecting…"; the capsule adds what it cannot say: how old
 * the chats on screen are.
 */
// feature: cache.offline, offline.cache
class SusChatsFreshness(private val owner: ViewController<*>, root: FrameLayout) {
  private val sync = SusSync(owner, "chats")
  private var key = ""
  private var shownAt = -1L
  private val tick = Runnable { check() }

  init {
    sync.attach(root)
    check()
  }

  /** [bottomMargin]: just over the bottom bar. */
  fun place(bottomMargin: Int) {
    val lp = sync.view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
    lp.bottomMargin = bottomMargin
    lp.rightMargin = Screen.dp(16f)
    sync.view.layoutParams = lp
  }

  private fun check() {
    if (owner.isDestroyed) return
    val fromStore = SusEngine.chatsFromStore()
    val at = SusEngine.chatsFreshAt()
    val next = when {
      !SusNet.online() -> "offline"
      fromStore -> "updating"
      else -> "fresh"
    }
    if (next != key || (next == "offline" && at != shownAt)) { // the saved list's age is known once the engine read it
      when (next) {
        "fresh" -> sync.done(KEY)
        "offline" -> sync.failed(KEY, Freshness.Failure.OFFLINE, at) { check() }
        else -> sync.begin(KEY, at, false)
      }
      key = next
      shownAt = at
    }
    UI.removePendingRunnable(tick)
    UI.post(tick, if (next == "fresh") 5_000L else 1000L)
  }

  fun destroy() = UI.removePendingRunnable(tick)

  private companion object {
    const val KEY = "chats"
  }
}

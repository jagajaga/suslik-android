/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.os.Handler
import android.os.Looper
import me.jagajaga.suslik.core.ActionStatus

/**
 * Follows a "do it now" until it has an outcome, whatever page is on screen: a page that started it may close or lose
 * focus, and the next time it shows, its line says how it ended ("Done 18:26 · added 12 days", "Failed at 18:26: …").
 * One follow per key ("ext-run:oura:sync"); a page reads [status] when it builds its rows and [listen]s for changes.
 */
object SusFollow {
  /** How it asks for the latest: [done] with the status now (null: not known yet, keep asking). */
  fun interface Poll {
    fun poll(done: (ActionStatus?) -> Unit)
  }

  private class Followed(var status: ActionStatus, val since: Long, val poll: Poll, val everyMs: Long, val maxMs: Long)

  private val main = Handler(Looper.getMainLooper())
  private val followed = HashMap<String, Followed>()
  private val listeners = LinkedHashSet<() -> Unit>()
  /** How long an outcome stays on its page after it came. */
  private const val KEEP_MS = 30 * 60_000L

  fun status(key: String): ActionStatus? = followed[key]?.status

  /** [key]'s line ([ActionStatus.line]) in the phone's zone and 12/24 hours; null when nothing is followed. */
  fun line(context: android.content.Context, key: String): String? = status(key)?.let { line(context, it) }

  /**
   * The line as every screen shows it: its dates whole and its last word never alone on the last line (a note's
   * "Done 12:33 · …: kept as / is"), the notes' own rule ([me.jagajaga.suslik.core.MemorySources.note]).
   */
  fun line(context: android.content.Context, s: ActionStatus): String =
    me.jagajaga.suslik.core.When.local().let { w ->
      me.jagajaga.suslik.core.MemorySources.note(ActionStatus.line(s, me.jagajaga.suslik.core.When.nowSeconds(), w.zone, w.h24))
    }

  fun listen(l: () -> Unit) { listeners.add(l) }
  fun unlisten(l: () -> Unit) { listeners.remove(l) }

  /** Start following [key] at [status], asking [poll] every [everyMs] until an outcome, giving up after [maxMs]. */
  fun follow(key: String, status: ActionStatus, everyMs: Long, maxMs: Long, poll: Poll) {
    val f = Followed(status, System.currentTimeMillis(), poll, everyMs, maxMs)
    followed[key] = f
    changed()
    if (!status.isOver()) schedule(key, f)
  }

  /** Set [key]'s status without following (an outcome known at once). */
  fun set(key: String, status: ActionStatus) {
    val f = followed[key]
    if (f != null) f.status = status else followed[key] = Followed(status, System.currentTimeMillis(), Poll { it(null) }, 0, 0)
    changed()
    if (status.isOver()) forgetLater(key)
  }

  private fun schedule(key: String, f: Followed) {
    main.postDelayed({
      if (followed[key] !== f) return@postDelayed
      if (System.currentTimeMillis() - f.since > f.maxMs) {
        f.status = ActionStatus.noAnswer(f.since / 1000)
        changed()
        forgetLater(key)
        return@postDelayed
      }
      f.poll.poll { s ->
        main.post {
          if (followed[key] !== f) return@post
          if (s != null && s.phase != f.status.phase || s != null && s.at != f.status.at) {
            f.status = s
            changed()
          }
          if (f.status.isOver()) forgetLater(key) else schedule(key, f)
        }
      }
    }, f.everyMs)
  }

  private fun forgetLater(key: String) {
    val f = followed[key] ?: return
    main.postDelayed({ if (followed[key] === f) { followed.remove(key); changed() } }, KEEP_MS)
  }

  private fun changed() = listeners.toList().forEach { it() }
}

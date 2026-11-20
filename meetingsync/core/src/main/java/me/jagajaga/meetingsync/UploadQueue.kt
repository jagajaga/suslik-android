// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * One upload at a time: every upload worker joins the line and sends only when it is its turn, so recordings don't
 * split a thin uplink between them (two at once on 2026-10-25 both stalled).
 *
 * Order: the newest recording first (by its time; then by name), so the meeting that just ended is the first one
 * processed while a backlog trickles out behind it. The running upload keeps its turn until it ends (finished,
 * failed for good, or stopped by Android); nobody is cut off half-way.
 */
class UploadLine {
    data class Ticket(val key: String, val name: String, val recordedAt: Long)

    private val waiting = LinkedHashMap<String, Ticket>()
    private var holder: Ticket? = null

    @Synchronized
    fun join(t: Ticket) {
        if (holder?.key != t.key) waiting[t.key] = t
    }

    /** True when [key] may upload now (it then holds the line until [leave]). */
    @Synchronized
    fun tryTake(key: String): Boolean {
        if (holder?.key == key) return true
        if (holder != null) return false
        val next = waiting.values.maxWithOrNull(ORDER) ?: return false
        if (next.key != key) return false
        waiting.remove(key)
        holder = next
        return true
    }

    @Synchronized
    fun leave(key: String) {
        waiting.remove(key)
        if (holder?.key == key) holder = null
    }

    @Synchronized
    fun current(): Ticket? = holder

    /** Who goes first among those waiting now (null if nobody). */
    @Synchronized
    fun next(): Ticket? = waiting.values.maxWithOrNull(ORDER)

    companion object {
        val ORDER: Comparator<Ticket> = compareBy<Ticket>({ it.recordedAt }, { it.name })
        /** The line of this app process (all upload workers run in it). */
        val shared = UploadLine()
    }
}

/** A wait between tries that ends early when [wake] is called (the network came back or changed). */
class Waker(private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = ReentrantLock()
    private val cond = lock.newCondition()
    private var woken = false

    /** Waits up to [ms]; true when woken before that. */
    fun sleep(ms: Long): Boolean = lock.withLock {
        val end = clock() + ms
        while (!woken) {
            val left = end - clock()
            if (left <= 0) break
            cond.await(left, TimeUnit.MILLISECONDS)
        }
        val w = woken
        woken = false
        w
    }

    fun wake() = lock.withLock {
        woken = true
        cond.signalAll()
    }
}

/**
 * Turns the system's network callbacks into "worth retrying now" moments: a different network, or the same one
 * becoming usable (validated) again. Signal-strength chatter on an unchanged network is not one.
 */
class NetworkChanges(private val onChange: () -> Unit) {
    private var network: Any? = null
    private var validated = false

    @Synchronized
    fun available(network: Any) {
        if (network != this.network) {
            this.network = network
            validated = false
            onChange()
        }
    }

    @Synchronized
    fun capabilities(network: Any, isValidated: Boolean) {
        if (network != this.network) {
            this.network = network
            validated = isValidated
            onChange()
        } else if (isValidated && !validated) {
            validated = true
            onChange()
        } else if (!isValidated) {
            validated = false
        }
    }

    @Synchronized
    fun lost(network: Any) {
        if (network == this.network) {
            this.network = null
            validated = false
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import org.json.JSONArray
import org.json.JSONObject

/** What made the folder watcher look at the folder. */
enum class Wake(val key: String) {
    /** WorkManager's MediaStore content-URI trigger (JobScheduler; deferred in Doze and by standby buckets). */
    TRIGGER("trigger"),
    /** A MediaStore ContentObserver in a running process (instant while the process is alive and not frozen). */
    OBSERVER("observer"),
    /** The embedding app came to the foreground. */
    FOREGROUND("foreground"),
    /** The embedding app's process started (with watching on). */
    START("start"),
    /** The periodic backstop sweep. */
    SWEEP("sweep"),
    /** "Check now", or watching was just turned on. */
    MANUAL("manual"),
    /** A recording was still settling: looked again later. */
    SETTLE("settle"),
    /** A sign-in's account became known: its held recordings and the folder are looked at again. */
    SIGN_IN("sign-in");

    companion object {
        fun fromKey(key: String?): Wake = entries.firstOrNull { it.key == key } ?: MANUAL
    }
}

/**
 * When to look at the folder again after a scan (pure, JVM-tested). A recording must sit unchanged for
 * [Selection.SETTLE_MS] before it is sent; the scan that found it waits for that inside the same (expedited) worker
 * rather than in a delayed job, because Android defers delayed jobs of a background app by minutes to hours (Doze,
 * standby buckets): that delay is what kept recordings on the phone for hours.
 */
object WatchPlan {
    /** Longest wait inside one worker run; longer waits go to a delayed job and the periodic sweep. */
    const val WAIT_HERE_MAX_MS = 90_000L
    /** Scans in one worker run (each wait covers the next file to settle). */
    const val MAX_PASSES = 4
    /** Past the settle time, so a file is ready when we look. */
    const val SLACK_MS = 1_500L
    /** Bounds of a deferred look (a file dated in the future must not push it out forever). */
    const val LATER_MIN_MS = 15_000L
    const val LATER_MAX_MS = 15 * 60_000L
    /** Backstop sweep period: WorkManager's minimum. */
    const val SWEEP_MINUTES = 15L
    /** A burst of MediaStore changes (a recorder writing, a gallery scan) wakes the watcher once. */
    const val OBSERVER_DEBOUNCE_MS = 2_000L

    sealed interface Next {
        data object Done : Next
        data class WaitHere(val ms: Long) : Next
        data class Later(val ms: Long) : Next
    }

    /** After scan number [pass] (0-based) found [settling] files at [nowMs]. */
    fun next(settling: List<FileEntry>, nowMs: Long, pass: Int, settleMs: Long = Selection.SETTLE_MS): Next {
        if (settling.isEmpty()) return Next.Done
        val due = settling.minOf { it.lastModified } + settleMs
        val wait = (due - nowMs).coerceAtLeast(0) + SLACK_MS
        return if (wait <= WAIT_HERE_MAX_MS && pass + 1 < MAX_PASSES) Next.WaitHere(wait)
        else Next.Later(wait.coerceIn(LATER_MIN_MS, LATER_MAX_MS))
    }
}

/**
 * The watcher's timeline: what woke it, its last scan, enqueue, upload worker run and first upload request, and
 * how long recent recordings took from being saved to being found and to their upload request. Counts and times
 * only (epoch ms, durations in s), never file names or paths: it goes into an embedding app's device diagnostics.
 */
class WatchState(private val o: JSONObject = JSONObject()) {
    fun wake(source: Wake, at: Long) {
        val w = o.optJSONObject("wakes") ?: JSONObject().also { o.put("wakes", it) }
        val s = w.optJSONObject(source.key) ?: JSONObject().also { w.put(source.key, it) }
        s.put("n", s.optLong("n") + 1).put("at", at)
    }

    fun armed(at: Long) {
        o.put("triggerArmedAt", at)
    }

    fun scan(source: Wake, at: Long, files: Int, ready: Int, settling: Int, tookMs: Long) {
        o.put("scans", o.optLong("scans") + 1)
        o.put("scan", JSONObject().put("at", at).put("source", source.key).put("files", files).put("ready", ready)
            .put("settling", settling).put("ms", tookMs))
    }

    fun scanSkipped(at: Long, why: String) {
        o.put("scanSkipped", JSONObject().put("at", at).put("why", why))
    }

    /** A new recording was queued for upload; [savedAt] is the file's modification time. */
    fun enqueued(at: Long, savedAt: Long) {
        o.put("enqueues", o.optLong("enqueues") + 1).put("enqueueAt", at)
        pushLatency("foundS", (at - savedAt) / 1000)
    }

    fun workerStart(at: Long) {
        o.put("workerRuns", o.optLong("workerRuns") + 1).put("workerStartAt", at)
    }

    fun workerFinish(at: Long, result: String) {
        o.put("workerFinishAt", at).put("workerResult", result)
    }

    /** First upload request of a recording (the server is asked whether it has the file). */
    fun request(at: Long, savedAt: Long) {
        o.put("requestAt", at)
        pushLatency("requestS", (at - savedAt) / 1000)
    }

    private fun pushLatency(key: String, seconds: Long) {
        val old = o.optJSONArray(key) ?: JSONArray()
        val list = (0 until old.length()).map { old.getLong(it) } + seconds
        o.put(key, JSONArray(list.takeLast(LATENCIES)))
    }

    fun json(): JSONObject = JSONObject(o.toString())

    override fun toString(): String = o.toString()

    companion object {
        /** Recent recordings kept per latency list. */
        const val LATENCIES = 8

        fun parse(s: String?): WatchState = WatchState(runCatching { JSONObject(s ?: "{}") }.getOrElse { JSONObject() })
    }
}

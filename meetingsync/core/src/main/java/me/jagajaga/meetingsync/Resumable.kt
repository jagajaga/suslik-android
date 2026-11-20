// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.Base64
import kotlin.random.Random

/** The server predates resumable uploads (no /v1/uploads): send the file in one request instead. */
class NoResumableUploads : IOException("server has no resumable uploads")

/** Nothing went through for [ms] while a chunk was being sent: the connection is dead, not slow. */
class StalledException(ms: Long) : java.net.SocketTimeoutException("no progress for ${ms / 1000} s")

/** What the uploader is doing, for the upload list and the notification. */
sealed interface UploadEvent {
    /** [sent] of [total] bytes are durably on the server (its Upload-Offset, not just bytes that left the phone);
     *  [bytesPerSec] is the recent rate at which they got there, null until there is enough to tell. */
    data class Progress(val sent: Long, val total: Long, val bytesPerSec: Long? = null) : UploadEvent
    /** A request failed for a reason that passes (no network, stalled link, server restarting); the next try is
     *  in [waitMs] unless the network comes back sooner. [failures] in a row without any progress. */
    data class Retrying(val waitMs: Long, val reason: String, val sent: Long, val total: Long, val failures: Int = 1) : UploadEvent
}

/**
 * Chunk size that follows the connection. Each chunk costs a round trip and the server's answer on top of its bytes,
 * so after a chunk that went through quickly the next one is as big as the measured rate fills in [TARGET_MS], at
 * least double (256 KB -> ~1 MB -> ~5 MB -> 32 MB in three steps on a 6 MB/s link). A slow chunk is no reason to
 * shrink, since the server keeps every byte that arrives; only a failure is (a quarter, so a link that drops every half
 * minute gets small chunks through between drops).
 */
class ChunkSizer(start: Int = 256 * KB, val min: Int = 32 * KB, val max: Int = 32 * MB) {
    var size: Int = start.coerceIn(min, max)
        private set

    fun succeeded(elapsedMs: Long, bytes: Long = size.toLong()) {
        if (elapsedMs >= FAST_MS) return
        val fills = bytes * TARGET_MS / elapsedMs.coerceAtLeast(1)
        size = maxOf(size.toLong() * 2, fills).coerceAtMost(max.toLong()).toInt()
    }

    fun failed() {
        size = maxOf(min, size / 4)
    }

    companion object {
        const val KB = 1024
        const val MB = 1024 * 1024
        const val FAST_MS = 4_000L
        const val TARGET_MS = 4_000L
    }
}

/**
 * Stall detection by lack of progress, not by total time: a chunk that keeps moving, however slowly, is never cut;
 * one where nothing was taken by the network for [limitMs] is. The transport calls [progressed] whenever the network
 * accepts more of the body (a write returns, or the HTTP engine asks for more), and gives up the request once
 * [stalled].
 */
class StallWatch(val limitMs: Long, private val clock: () -> Long = System::currentTimeMillis) {
    @Volatile private var last = clock()
    @Volatile var armed = true
        private set

    fun progressed() {
        last = clock()
    }

    /** The body is out; from here the response timeout of the transport applies. */
    fun disarm() {
        armed = false
    }

    fun stalled(): Boolean = armed && clock() - last >= limitMs
}

/**
 * Waits between failed tries: exponential from [baseMs], capped at [capMs], each wait a random point in the upper
 * half of its step (so many phones don't retry in lockstep, and a wait is never near zero). [reset] after progress:
 * a link that moves again is retried quickly the next time it drops.
 */
class Backoff(val baseMs: Long = 2_000, val capMs: Long = 180_000, private val random: Random = Random.Default) {
    var failures = 0
        private set

    fun next(): Long {
        val step = minOf(capMs, baseMs shl minOf(failures, 20))
        failures++
        return step / 2 + random.nextLong(step / 2 + 1)
    }

    fun reset() {
        failures = 0
    }
}

/** Upload rate from the server's own offsets over the last [windowMs] (including time lost to retries: an honest ETA). */
class SpeedMeter(private val windowMs: Long = 30_000, private val clock: () -> Long = System::currentTimeMillis) {
    private val samples = ArrayDeque<Pair<Long, Long>>()

    fun add(offset: Long) {
        val now = clock()
        if (samples.isNotEmpty() && offset < samples.last().second) samples.clear() // started over
        samples.addLast(now to offset)
        while (samples.size > 2 && now - samples[1].first >= windowMs) samples.removeFirst()
    }

    fun bytesPerSec(): Long? {
        if (samples.size < 2) return null
        val (t0, o0) = samples.first()
        val (t1, o1) = samples.last()
        if (t1 - t0 < 1_000 || o1 <= o0) return null
        return (o1 - o0) * 1000 / (t1 - t0)
    }
}

/**
 * Client for the server's resumable uploads (tus 1.0.0 core + creation). The upload's id is the file's SHA-256, so
 * creating it again after anything (app restart, lost answer) finds the same partial upload.
 *
 * Every transient failure (no network, stalled or reset connection, timeouts, HTTP 5xx / 408 / 429) is retried, with
 * [backoff] between tries; the caller's [pause] may return early (the worker wakes it when the network comes back).
 * After a failure the transport drops its connections, so the next try opens a new socket (the phone may have a new
 * address), and HEAD asks the server where to continue: it keeps every byte that arrived, even of a cut-off chunk.
 * Only answers that retrying can't change end it (AuthException, RejectedException, NoResumableUploads), or
 * [maxFailures] failures in a row without progress (tests; the app retries forever while it may run).
 */
class ResumableUploader(
    baseUrl: String,
    private val token: String,
    private val transport: TusTransport = OkHttpTus(ServerApi.defaultClient),
    private val sizer: ChunkSizer = ChunkSizer(),
    private val backoff: Backoff = Backoff(),
    private val pause: (Long) -> Unit = Thread::sleep,
    private val stallMs: Long = STALL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxFailures: Int = Int.MAX_VALUE,
) {
    private val base = baseUrl.trim().trimEnd('/')

    private data class Remote(val location: String, val offset: Long, val recordingId: String?, val duplicate: Boolean)

    private fun headers(vararg extra: Pair<String, String>) =
        mapOf("Authorization" to "Bearer $token", "Tus-Resumable" to TUS) + extra

    private fun resolve(location: String) = if (location.startsWith("http")) location else base + location

    private fun meta(pairs: List<Pair<String, String>>) =
        pairs.joinToString(",") { (k, v) -> "$k ${Base64.getEncoder().encodeToString(v.toByteArray())}" }

    private fun fail(r: TusTransport.Reply, what: String): Nothing {
        when (r.code) {
            401 -> throw AuthException("$what: server rejected the token")
            400, 413, 415 -> throw RejectedException("$what: ${r.code} ${r.body.take(200)}")
            else -> throw IOException("$what: HTTP ${r.code}") // 5xx, 408, 429, 507...: the server will be back
        }
    }

    private fun create(name: String, sha256: String, recordedAt: String, size: Long, sourceSha256: String?): Remote {
        val md = listOfNotNull("sha256" to sha256, "filename" to name, "recorded_at" to recordedAt,
            sourceSha256?.let { "source_sha256" to it })
        val r = transport.exchange("POST", "$base/v1/uploads",
            headers("Upload-Length" to size.toString(), "Upload-Metadata" to meta(md)))
        if (r.code == 404 || r.code == 405) throw NoResumableUploads()
        if (r.code != 201) fail(r, "upload")
        return Remote(resolve(r.header("Location") ?: "/v1/uploads/$sha256"), r.header("Upload-Offset")?.toLongOrNull() ?: 0L,
            r.header("X-Recording-Id"), r.header("X-Duplicate") == "true")
    }

    /** Where the server's copy ends; null when it has no such upload (expired, or discarded). */
    private fun head(location: String): Remote? {
        val r = transport.exchange("HEAD", location, headers())
        if (r.code == 404) return null
        if (r.code !in 200..299) fail(r, "upload status")
        return Remote(location, r.header("Upload-Offset")?.toLongOrNull() ?: throw IOException("no Upload-Offset"),
            r.header("X-Recording-Id"), false)
    }

    /** How much of the upload with id [sha256] the server holds already, or null if it has none (or it failed to say). */
    fun partialOffset(sha256: String): Long? = runCatching { head("$base/v1/uploads/$sha256")?.offset }.getOrNull()

    private sealed interface Sent {
        data class Ok(val offset: Long, val recordingId: String?, val duplicate: Boolean) : Sent
        data class WrongOffset(val offset: Long?) : Sent
        data object Missing : Sent
    }

    private fun patch(location: String, offset: Long, bytes: ByteArray, n: Int): Sent {
        val r = transport.exchange("PATCH", location,
            headers("Upload-Offset" to offset.toString(), "Content-Type" to OFFSET_OCTETS), bytes, n, StallWatch(stallMs, clock))
        return when (r.code) {
            204, 200 -> Sent.Ok(r.header("Upload-Offset")?.toLongOrNull() ?: throw IOException("no Upload-Offset"),
                r.header("X-Recording-Id"), r.header("X-Duplicate") == "true")
            409 -> Sent.WrongOffset(r.header("Upload-Offset")?.toLongOrNull())
            404, 410, 460 -> Sent.Missing // expired, or the checksum did not match: start that file again
            else -> fail(r, "upload")
        }
    }

    /**
     * Uploads the file (or finds it already on the server). [open] gives a fresh stream from byte 0. [sourceSha256]:
     * the checksum of the original when this file is a shrunk copy of it (the server dedupes on either).
     */
    fun upload(name: String, sha256: String, recordedAt: String, size: Long, open: () -> InputStream,
               onEvent: (UploadEvent) -> Unit = {}, sourceSha256: String? = null): UploadResult {
        var remote: Remote? = null
        var offset = 0L
        val buf = ByteArray(sizer.max)
        var stream: InputStream? = null
        var pos = 0L
        var failures = 0
        var needSync = false
        val meter = SpeedMeter(clock = clock)
        fun progressTo(newOffset: Long) {
            if (newOffset > offset) {
                failures = 0
                backoff.reset()
            }
            offset = newOffset
            meter.add(offset)
            onEvent(UploadEvent.Progress(offset, size, meter.bytesPerSec()))
        }
        try {
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedIOException("upload stopped")
                try {
                    var at = remote
                    if (at == null) {
                        at = create(name, sha256, recordedAt, size, sourceSha256)
                        if (at.recordingId != null && at.offset >= size) return UploadResult(at.recordingId, true)
                        remote = at
                        needSync = false
                        progressTo(at.offset)
                    } else if (needSync) {
                        val now = head(at.location)
                        if (now == null) {
                            remote = null // expired or discarded: create it again
                            continue
                        }
                        if (now.recordingId != null && now.offset >= size) return UploadResult(now.recordingId, false)
                        needSync = false
                        progressTo(now.offset)
                    }
                    val n = if (offset >= size) 0 else {
                        if (stream == null || pos != offset) {
                            stream?.close()
                            stream = open().also { skipFully(it, offset) }
                            pos = offset
                        }
                        readUpTo(stream!!, buf, minOf(sizer.size.toLong(), size - offset).toInt()).also {
                            if (it <= 0) throw RejectedException("upload: the file is shorter than $size bytes")
                            pos += it
                        }
                    }
                    val t0 = clock()
                    when (val r = patch(at.location, offset, buf, n)) {
                        is Sent.Ok -> {
                            sizer.succeeded(clock() - t0, n.toLong())
                            progressTo(r.offset)
                            if (r.recordingId != null) return UploadResult(r.recordingId, r.duplicate)
                            if (n == 0 && r.offset >= size) needSync = true // all there, no job id: ask once more
                        }
                        is Sent.WrongOffset -> if (r.offset != null) progressTo(r.offset) else needSync = true
                        Sent.Missing -> remote = null
                    }
                } catch (e: AuthException) {
                    throw e
                } catch (e: RejectedException) {
                    throw e
                } catch (e: NoResumableUploads) {
                    throw e
                } catch (e: IOException) {
                    if (Thread.currentThread().isInterrupted || (e is InterruptedIOException && e !is java.net.SocketTimeoutException)) throw e
                    if (++failures > maxFailures) throw e
                    sizer.failed()
                    transport.reset() // the next try opens a new connection: the old one may be on a dead network
                    stream?.close()
                    stream = null
                    val wait = backoff.next()
                    onEvent(UploadEvent.Retrying(wait, reason(e), offset, size, failures))
                    pause(wait)
                    needSync = true
                }
            }
        } finally {
            stream?.close()
        }
    }

    companion object {
        const val TUS = "1.0.0"
        const val OFFSET_OCTETS = "application/offset+octet-stream"
        /** A chunk that makes no progress at all for this long is given up (and the server keeps what it got). */
        const val STALL_MS = 30_000L

        fun reason(e: IOException): String = when {
            NetRetry.neverSent(e) -> "no connection"
            e is java.net.SocketTimeoutException -> "connection stalled"
            e.message?.contains("HTTP 5") == true -> "server busy"
            e.message.isNullOrBlank() -> e.javaClass.simpleName
            else -> e.message!!
        }

        fun skipFully(input: InputStream, n: Long) {
            var left = n
            while (left > 0) {
                val s = input.skip(left)
                if (s > 0) {
                    left -= s
                } else {
                    if (input.read() < 0) throw IOException("file ended while skipping to $n")
                    left--
                }
            }
        }

        fun readUpTo(input: InputStream, buf: ByteArray, len: Int): Int {
            var got = 0
            while (got < len) {
                val r = input.read(buf, got, len - got)
                if (r < 0) break
                got += r
            }
            return got
        }
    }
}

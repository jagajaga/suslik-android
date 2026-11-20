// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import android.content.Context
import android.net.http.ConnectionMigrationOptions
import android.net.http.HttpEngine
import android.net.http.HttpException
import android.net.http.UploadDataProvider
import android.net.http.UploadDataSink
import android.net.http.UrlRequest
import android.net.http.UrlResponseInfo
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One HTTP exchange for the tus client, over whichever stack carries it (see [Transports]). */
interface TusTransport {
    class Reply(val code: Int, headers: Map<String, String>, val body: String = "") {
        private val h = headers.mapKeys { it.key.lowercase() }
        fun header(name: String): String? = h[name.lowercase()]
    }

    /** Sends [method] to [url]; with a [body] (its first [len] bytes), [watch] is told whenever the network takes
     *  more of it, and the request is given up (StalledException) once nothing moved for the watch's limit. */
    fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray? = null, len: Int = 0,
                 watch: StallWatch? = null): Reply

    /** Forget open connections: the next exchange starts on a new socket (after a failure or a network change). */
    fun reset() {}

    val name: String

    companion object {
        /** Checks running requests' [StallWatch]es. */
        val watchdog: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "upload-watchdog").apply { isDaemon = true }
        }
    }
}

/**
 * OkHttp over HTTP/1.1 only, on its own connection pool. Not HTTP/2: OkHttp sends a request body in DATA frames as big
 * as the server allows (Caddy allows 1 MB), and Caddy forwards none of a frame until all of it arrived, so on a link that
 * drops every 30-90 s at 10-20 KB/s no byte ever reached the server (seen in Caddy's goroutines on 2026-10-25). Over
 * HTTP/1.1 every TLS record (<= 16 KB) is passed on as it arrives. No silent retries either: a failed chunk is the
 * uploader's to retry, after asking the server where to continue.
 */
class OkHttpTus(base: OkHttpClient, private val responseTimeoutMs: Long = 60_000) : TusTransport {
    override val name = "http/1.1"
    private val pool = ConnectionPool(2, 30, TimeUnit.SECONDS)
    private val client = base.newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(pool)
        .retryOnConnectionFailure(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(ResumableUploader.STALL_MS, TimeUnit.MILLISECONDS) // per write: no progress for that long
        .readTimeout(responseTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private class WatchedBody(val bytes: ByteArray, val len: Int, val watch: StallWatch?) : RequestBody() {
        override fun contentType(): MediaType = OCTETS
        override fun contentLength(): Long = len.toLong()
        override fun isOneShot(): Boolean = true
        override fun writeTo(sink: BufferedSink) {
            var off = 0
            while (off < len) {
                val n = minOf(PIECE, len - off)
                sink.write(bytes, off, n)
                sink.flush() // returns once the socket took it: that is progress
                off += n
                watch?.progressed()
            }
            watch?.disarm()
        }
    }

    override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?, len: Int,
                          watch: StallWatch?): TusTransport.Reply {
        val rb = Request.Builder().url(url.toHttpUrl())
        headers.forEach { (k, v) -> rb.header(k, v) }
        val requestBody = when {
            body != null -> WatchedBody(body, len, watch)
            method == "POST" || method == "PATCH" -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        rb.method(method, requestBody)
        val call = client.newCall(rb.build())
        val stalled = AtomicBoolean(false)
        val task = watch?.let { w ->
            TusTransport.watchdog.scheduleWithFixedDelay({
                if (w.stalled() && stalled.compareAndSet(false, true)) call.cancel()
            }, 500, 500, TimeUnit.MILLISECONDS)
        }
        try {
            call.execute().use { resp ->
                val text = if (method == "HEAD") "" else runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                return TusTransport.Reply(resp.code, resp.headers.associate { (k, v) -> k to v }, text)
            }
        } catch (e: IOException) {
            if (stalled.get()) throw StalledException(watch!!.limitMs)
            throw e
        } finally {
            task?.cancel(false)
        }
    }

    override fun reset() = pool.evictAll()

    companion object {
        private val OCTETS = ResumableUploader.OFFSET_OCTETS.toMediaType()
        private const val PIECE = 16 * 1024
    }
}

/**
 * The headers HttpEngine gets. It rejects any request with upload data and no Content-Type ("Requests with upload
 * data must have a Content-Type") before sending a byte, and the tus creation POST carries an empty body: that made
 * every new upload on Android 14+ die before reaching the server (app 1.91-1.94).
 */
fun quicRequestHeaders(headers: Map<String, String>, withBody: Boolean): Map<String, String> =
    if (withBody && headers.keys.none { it.equals("Content-Type", ignoreCase = true) })
        headers + ("Content-Type" to ResumableUploader.OFFSET_OCTETS)
    else headers

/**
 * Android's own HTTP stack (HttpEngine, Android 14+: Chromium's network stack in the platform) with HTTP/3 over QUIC,
 * which Caddy offers on UDP 443. QUIC survives the phone changing networks or addresses (connection migration) without
 * a new handshake, and loss on a bad radio link costs it less than TCP. It falls back to HTTP/2 over TCP by itself
 * when UDP is blocked; Chromium sends small DATA frames, so the 1 MB frame problem of OkHttp does not apply.
 */
@RequiresApi(34)
class HttpEngineTus(context: Context, host: String) : TusTransport {
    override val name = "http/3"
    private val executor = Executors.newCachedThreadPool { r -> Thread(r, "upload-quic").apply { isDaemon = true } }
    private val engine: HttpEngine = HttpEngine.Builder(context.applicationContext)
        .setEnableQuic(true)
        .setEnableHttp2(true)
        .addQuicHint(host, 443, 443)
        .setConnectionMigrationOptions(
            ConnectionMigrationOptions.Builder()
                .setDefaultNetworkMigration(ConnectionMigrationOptions.MIGRATION_OPTION_ENABLED)
                .setPathDegradationMigration(ConnectionMigrationOptions.MIGRATION_OPTION_ENABLED)
                .build()
        )
        .build()

    override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?, len: Int,
                          watch: StallWatch?): TusTransport.Reply {
        // Requests without a body still must not hang forever on a dead link.
        val w = watch ?: StallWatch(60_000)
        val done = CountDownLatch(1)
        var reply: TusTransport.Reply? = null
        var failure: IOException? = null
        val stalled = AtomicBoolean(false)
        val received = ByteArrayOutputStream()
        val callback = object : UrlRequest.Callback {
            override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
                request.cancel() // the tus server never redirects
            }

            override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                w.disarm()
                request.read(ByteBuffer.allocateDirect(16 * 1024))
            }

            override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, byteBuffer: ByteBuffer) {
                byteBuffer.flip()
                val chunk = ByteArray(byteBuffer.remaining())
                byteBuffer.get(chunk)
                if (received.size() < 4096) received.write(chunk)
                byteBuffer.clear()
                request.read(byteBuffer)
            }

            override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                val h = info.headers.asMap.mapValues { it.value.firstOrNull().orEmpty() }
                reply = TusTransport.Reply(info.httpStatusCode, h, received.toString(Charsets.UTF_8.name()))
                done.countDown()
            }

            override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: HttpException) {
                failure = IOException(error.message ?: "request failed", error)
                done.countDown()
            }

            override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                if (failure == null) failure = IOException("Canceled")
                done.countDown()
            }
        }
        val builder = engine.newUrlRequestBuilder(url, executor, callback).setHttpMethod(method)
        val withBody = body != null || method == "POST" || method == "PATCH"
        quicRequestHeaders(headers, withBody).forEach { (k, v) -> builder.addHeader(k, v) }
        if (withBody) {
            val bytes = body ?: ByteArray(0)
            val n = if (body != null) len else 0
            builder.setUploadDataProvider(object : UploadDataProvider() {
                private var pos = 0
                override fun getLength(): Long = n.toLong()
                override fun read(uploadDataSink: UploadDataSink, byteBuffer: ByteBuffer) {
                    val k = minOf(byteBuffer.remaining(), n - pos)
                    byteBuffer.put(bytes, pos, k)
                    pos += k
                    w.progressed() // the engine asks for more only when the network took the previous piece
                    uploadDataSink.onReadSucceeded(false)
                }

                override fun rewind(uploadDataSink: UploadDataSink) {
                    pos = 0
                    uploadDataSink.onRewindSucceeded()
                }
            }, executor)
        }
        val request = builder.build()
        val task = TusTransport.watchdog.scheduleWithFixedDelay({
            if (w.stalled() && stalled.compareAndSet(false, true)) request.cancel()
        }, 500, 500, TimeUnit.MILLISECONDS)
        request.start()
        try {
            done.await()
        } catch (e: InterruptedException) {
            request.cancel()
            Thread.currentThread().interrupt()
            throw InterruptedIOException("upload stopped")
        } finally {
            task.cancel(false)
        }
        if (stalled.get()) throw StalledException(w.limitMs)
        failure?.let { throw it }
        return reply ?: throw IOException("no response")
    }
}

/**
 * [primary] (HTTP/3) unless it keeps failing: after [switchAfter] failures in a row it hands over to [secondary]
 * (HTTP/1.1 over TCP) for [holdMs], then tries the primary again. A path that drops UDP, or an engine problem on some
 * phone, so costs a few tries, never the upload.
 */
class FallbackTus(
    private val primary: TusTransport,
    private val secondary: TusTransport,
    private val switchAfter: Int = 3,
    private val holdMs: Long = 10 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) : TusTransport {
    private var failures = 0
    private var secondaryUntil = 0L

    private fun current(): TusTransport = if (clock() < secondaryUntil) secondary else primary

    override val name: String get() = current().name

    override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?, len: Int,
                          watch: StallWatch?): TusTransport.Reply {
        val t = current()
        try {
            val r = t.exchange(method, url, headers, body, len, watch)
            if (t === primary) failures = 0
            return r
        } catch (e: RuntimeException) {
            // Not the network: the engine refused the request itself (e.g. HttpEngine's "upload data must have a
            // Content-Type"). Retrying it there would fail the same way, so this request and the next ones go over
            // the secondary until the hold ends.
            if (t !== primary) throw e
            Log.w("MeetingSync", "uploads: ${primary.name} refused $method, using ${secondary.name} for a while", e)
            secondaryUntil = clock() + holdMs
            failures = 0
            return secondary.exchange(method, url, headers, body, len, watch)
        } catch (e: IOException) {
            if (t === primary && !(e is InterruptedIOException && e !is java.net.SocketTimeoutException) && ++failures >= switchAfter) {
                Log.i("MeetingSync", "uploads: ${primary.name} failed $failures times, using ${secondary.name} for a while")
                secondaryUntil = clock() + holdMs
                failures = 0
            }
            throw e
        }
    }

    override fun reset() {
        primary.reset()
        secondary.reset()
    }
}

object Transports {
    @Volatile private var quic: Pair<String, TusTransport>? = null

    /** HTTP/3 with an HTTP/1.1 fallback on Android 14+ (one engine per process), HTTP/1.1 elsewhere. */
    fun forUploads(context: Context?, baseUrl: String, client: OkHttpClient): TusTransport {
        val tcp = OkHttpTus(client)
        val host = runCatching { baseUrl.trim().toHttpUrl() }.getOrNull()?.takeIf { it.isHttps }?.host
        if (context == null || host == null) return tcp
        val engine = if (Build.VERSION.SDK_INT >= 34) quicFor(context, host) else null
        return if (engine == null) tcp else FallbackTus(engine, tcp)
    }

    @RequiresApi(34)
    @Synchronized
    private fun quicFor(context: Context, host: String): TusTransport? {
        quic?.takeIf { it.first == host }?.let { return it.second }
        return try {
            HttpEngineTus(context, host).also { quic = host to it }
        } catch (e: Exception) {
            Log.w("MeetingSync", "no HttpEngine, uploading over HTTP/1.1", e)
            null
        }
    }
}

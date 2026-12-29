// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * Uploads one recording. Runs as expedited work in a foreground service (dataSync notification), so Android gives it
 * the network even with the screen off, and only while the network the user allowed is there (WorkManager stops it
 * when that goes and starts it again when it is back). Waits its turn in [UploadLine] (one upload at a time, newest
 * recording first), retries every transient failure for as long as it may run, and wakes early from a retry wait
 * when the phone gets a new or working network.
 */
class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        WatchLog.update(applicationContext) { it.workerStart(System.currentTimeMillis()) }
        var outcome = "stopped"
        try {
            val result = upload()
            outcome = if (willRetry) "retry" else if (held) "held" else if (result == Result.success()) "success" else "failure"
            // A held recording stays pending: it goes out when its own account is signed in ([UploadOwner]).
            if (!willRetry && !held) inputData.getString(UNIQUE)?.let { Prefs(applicationContext).setPending(it, null) }
            result
        } finally {
            WatchLog.update(applicationContext) { it.workerFinish(System.currentTimeMillis(), outcome) }
        }
    }

    /** Expedited work before Android 12 runs as a foreground service from the start: this is its notification. */
    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(inputData.getString(NAME) ?: "recording", null)

    /** Set when this run ends in Result.retry(); the upload then stays registered as pending. */
    private var willRetry = false

    private fun retry(): Result {
        willRetry = true
        return Result.retry()
    }

    /** Set when this run held the recording ([hold]): it stays pending, nothing was sent. */
    private var held = false

    /**
     * Keeps the recording pending without sending it ([why]: [UploadOwner.HELD_OTHER] or [UploadOwner.HELD_REFUSED]),
     * with no WorkManager backoff: a re-queue starts it again only for its own account (Monitor.requeueWaiting).
     */
    private fun hold(prefs: Prefs, file: String, name: String, size: Long, why: String): Result {
        held = true
        prefs.changePending(file) { it.put(UploadOwner.HELD, why) }
        val label = prefs.pendingEntry(file)?.optString(UploadOwner.LABEL).orEmpty()
        val text = if (why == UploadOwner.HELD_REFUSED) HELD_REFUSED_TEXT else heldOtherText(label)
        prefs.updateUpload(file, name, size, text) { it.copy(state = FileUpload.State.Held, error = text, retryAt = null, speed = null) }
        return Result.success()
    }

    private suspend fun upload(): Result {
        val prefs = Prefs(applicationContext)
        val uri = Uri.parse(inputData.getString(URI) ?: return Result.failure())
        val name = inputData.getString(NAME) ?: "recording"
        val size = inputData.getLong(SIZE, 0)
        val modified = inputData.getLong(MODIFIED, System.currentTimeMillis())
        val key = inputData.getString(KEY)
        val file = inputData.getString(UNIQUE) ?: "upload:$uri"
        fun mark(note: String? = null, change: (FileUpload) -> FileUpload) = prefs.updateUpload(file, name, size, note, change)
        // One read of the sign-in for the whole run: its server, login and account belong together.
        val access = prefs.access
        if (!access.configured) return retry()
        val entry = prefs.pendingEntry(file)
        when (UploadOwner.decide(entry?.optString(UploadOwner.OWNER), entry?.optString(UploadOwner.SIGN_IN), access.owner, access.signIn, access.accounts)) {
            UploadOwner.Decision.WAIT -> {
                MeetingSync.host.accountUnknown()
                mark(WAIT_ACCOUNT_TEXT) { it.copy(state = FileUpload.State.Queued, error = null, retryAt = null) }
                return retry()
            }
            UploadOwner.Decision.HOLD -> return hold(prefs, file, name, size, UploadOwner.HELD_OTHER)
            UploadOwner.Decision.ADOPT -> prefs.changePending(file) {
                it.put(UploadOwner.OWNER, access.owner).put(UploadOwner.SIGN_IN, access.signIn.orEmpty()).put(UploadOwner.LABEL, access.ownerLabel)
            }
            UploadOwner.Decision.UPLOAD -> Unit
        }
        if (UploadOwner.held(entry).isNotEmpty()) prefs.changePending(file) { it.remove(UploadOwner.HELD) }

        val resolver = applicationContext.contentResolver
        val api = ServerApi(access.server, access.token)
        fun open(): InputStream = resolver.openInputStream(uri) ?: throw FileNotFoundException("cannot open $uri")
        val line = UploadLine.shared
        var hadTurn = false
        return try {
            val sha = runInterruptible { open().use { Hashing.sha256(it) } }
            mark { it.copy(sha = sha) }
            if (runAttemptCount == 0) {
                val now = System.currentTimeMillis()
                WatchLog.update(applicationContext) { it.request(now, modified) }
                Log.i(TAG, "upload request ${(now - modified) / 1000} s after the recording was saved")
            }
            if (runInterruptible { api.known(sha) }) {
                key?.let { prefs.markSeen(listOf(it)) }
                mark("Already on the server") { it.copy(state = FileUpload.State.AlreadyThere, error = null, retryAt = null) }
                return Result.success()
            }
            // One at a time: wait for the turn of this recording.
            line.join(UploadLine.Ticket(file, name, modified))
            var toldWaiting = false
            while (!line.tryTake(file)) {
                if (!toldWaiting) {
                    toldWaiting = true
                    mark { it.copy(state = FileUpload.State.Queued, retryAt = null, error = null) }
                }
                delay(1_000)
            }
            hadTurn = true
            try {
                setForeground(foregroundInfo(name, null))
            } catch (e: Exception) {
                // Background FGS starts can be refused (Android 12+); the upload still runs, just without the notification.
                Log.i(TAG, "running upload without foreground: ${e.message}")
            }
            mark(if (runAttemptCount == 0) "Upload started" else "Upload resumed") {
                it.copy(state = FileUpload.State.Uploading, error = null, retryAt = null)
            }
            val waker = Waker()
            val changes = NetworkChanges { waker.wake() }
            val cm = applicationContext.getSystemService(ConnectivityManager::class.java)
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = changes.available(network)
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                    changes.capabilities(network, caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                override fun onLost(network: Network) = changes.lost(network)
            }
            runCatching { cm?.registerDefaultNetworkCallback(callback) }
            try {
                val res = runInterruptible { send(prefs, api, uri, name, size, modified, sha, ::open, waker, ::mark) }
                key?.let { prefs.markSeen(listOf(it)) }
                mark(if (res.duplicate) "Already on the server" else "Uploaded") {
                    it.copy(state = if (res.duplicate) FileUpload.State.AlreadyThere else FileUpload.State.Uploaded,
                        sent = it.uploadSize ?: size, recordingId = res.jobId.ifEmpty { null }, error = null, retryAt = null, speed = null)
                }
                Shrink.cacheFile(applicationContext, sha).delete()
                Result.success()
            } finally {
                runCatching { cm?.unregisterNetworkCallback(callback) }
            }
        } catch (e: CancellationException) {
            // WorkManager stopped us (the allowed network went away, or Android's time limit); it runs again later.
            paused()
            willRetry = true
            throw e
        } catch (e: AuthException) {
            // The server refused this login. Not a failure: the recording stays queued for its account and goes out
            // when the app is opened or the account signs in again (review S1: it was dropped from the queue).
            notifyProblem("A recording is waiting", HELD_REFUSED_TEXT)
            hold(prefs, file, name, size, UploadOwner.HELD_REFUSED)
        } catch (e: RejectedException) {
            failed(prefs, file, name, size, "Rejected: ${e.message}")
            Result.failure()
        } catch (e: FileNotFoundException) {
            failed(prefs, file, name, size, "File is gone")
            Result.failure()
        } catch (e: SecurityException) {
            failed(prefs, file, name, size, "No permission to read the file")
            Result.failure()
        } catch (e: RuntimeException) {
            // A bug, not the network (one left 1.91-1.94 uploads frozen at "Uploading 0%"): say so and try again later
            // rather than dying with the row stuck.
            Log.e(TAG, "upload of $name failed unexpectedly, will retry", e)
            mark("Upload error — retrying") {
                it.copy(state = FileUpload.State.Retrying, retryAt = System.currentTimeMillis() + Monitor.BACKOFF_MS * (runAttemptCount + 1),
                    error = e.javaClass.simpleName + (e.message?.let { m -> ": " + m.take(120) } ?: ""))
            }
            retry()
        } catch (e: IOException) {
            // Only before the upload proper (hashing, the "already there?" check): try again soon, never give up.
            Log.w(TAG, "upload of $name: ${e.message}, will retry", e)
            if (isStopped) paused() else mark("Slow connection — retrying") {
                it.copy(state = FileUpload.State.Retrying, retryAt = System.currentTimeMillis() + Monitor.BACKOFF_MS * (runAttemptCount + 1),
                    error = ResumableUploader.reason(e))
            }
            retry()
        } finally {
            line.leave(file)
            // Whoever is next may be sitting in WorkManager's backoff: start it now rather than minutes later. Only
            // after this upload had its turn: a run that failed before (server unreachable at the "already there?"
            // check) requeued the others, which failed and requeued it, a request loop every few hundred ms.
            if (hadTurn) runCatching { Monitor.requeueWaiting(applicationContext, except = file) }
        }
    }

    /** The upload proper (blocking; runs interruptible). */
    private fun send(prefs: Prefs, api: ServerApi, uri: Uri, name: String, size: Long, modified: Long, sha: String,
                     open: () -> InputStream, waker: Waker,
                     mark: (String?, (FileUpload) -> FileUpload) -> Unit): UploadResult {
        val uploader = api.resumable(applicationContext) { ms -> waker.sleep(ms) }
        var lastShown = 0L
        var lastRetryNote = false
        // Set only while the original goes out and may still be swapped for a shrunk copy.
        var link: ShrinkPlan.Link? = null
        val onEvent: (UploadEvent) -> Unit = { ev ->
            when (ev) {
                is UploadEvent.Progress -> {
                    mark(null) {
                        it.copy(state = FileUpload.State.Uploading, sent = ev.sent, uploadSize = ev.total, retryAt = null,
                            speed = ev.bytesPerSec, error = null)
                    }
                    lastRetryNote = false
                    if (ev.total >= BIG && System.currentTimeMillis() - lastShown > 1_000) {
                        lastShown = System.currentTimeMillis()
                        show(name, ev.sent to ev.total, ev.bytesPerSec)
                    }
                    setProgressAsync(workDataOf(SENT to ev.sent, SIZE to ev.total))
                    if (link?.progressed(ev.sent, SystemClock.uptimeMillis()) == true) throw SlowLink()
                }
                is UploadEvent.Retrying -> {
                    link?.failed()
                    // Routine on a bad link: one calm line in the history per bad spell, not one per failed chunk.
                    mark(if (lastRetryNote) null else "Slow connection — retrying") {
                        it.copy(state = FileUpload.State.Retrying, sent = ev.sent, uploadSize = ev.total,
                            retryAt = System.currentTimeMillis() + ev.waitMs, error = ev.reason)
                    }
                    lastRetryNote = true
                }
            }
        }
        val recordedAt = Times.recordedAt(modified)
        fun original() = uploader.upload(name, sha, recordedAt, size, open, onEvent)
        fun copy(file: File) = uploader.upload(ShrinkPlan.name(name), file.inputStream().use { Hashing.sha256(it) }, recordedAt,
            file.length(), { file.inputStream() }, onEvent, sourceSha256 = sha)
        try {
            if (!prefs.shrink || ShrinkPlan.keepOriginal(size, uploader.partialOffset(sha))) return original()
            val shrunk = Shrink.cacheFile(applicationContext, sha)
            if (shrunk.length() > 0) return copy(shrunk) // made earlier (the encoder renames into place only when done)
            try {
                link = ShrinkPlan.Link(size)
                return original()
            } catch (e: SlowLink) {
                link = null
            }
            return if (shrinkTo(shrunk, uri, name, size, mark)) copy(shrunk) else original()
        } catch (e: NoResumableUploads) {
            return api.upload(name, sha, recordedAt, size, open) // a server older than this app
        }
    }

    /** This recording's own upload is slow enough that a shrunk copy gets there sooner (not an IOException: those are retried). */
    private class SlowLink : RuntimeException()

    /** Makes the AAC 48 kbps copy in [out]; false when it can't be made, or saves nothing. The list and the notification say so meanwhile. */
    private fun shrinkTo(out: File, uri: Uri, name: String, size: Long,
                         mark: (String?, (FileUpload) -> FileUpload) -> Unit): Boolean {
        mark("Slow connection — shrinking first") {
            it.copy(state = FileUpload.State.Shrinking, sent = 0, uploadSize = null, speed = null, retryAt = null, error = null)
        }
        show(name, null, title = "Shrinking recording")
        val made = try {
            Shrink.encode(applicationContext, uri, out)
            if (out.length() >= size) out.delete() // the original was small for its length already
            out.length() > 0
        } catch (e: java.io.InterruptedIOException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "could not shrink, sending the original", e)
            false
        }
        mark(if (made) "Shrunk to ${UploadBook.mb(out.length())} MB" else "Could not shrink; sending the original") {
            it.copy(state = FileUpload.State.Uploading, uploadSize = if (made) out.length() else null)
        }
        show(name, null)
        return made
    }

    private fun show(name: String, progress: Pair<Long, Long>?, speed: Long? = null, title: String = UPLOADING) {
        runCatching { setForegroundAsync(foregroundInfo(name, progress, speed, title)) }
    }

    private fun paused() {
        val file = inputData.getString(UNIQUE) ?: "upload:${inputData.getString(URI)}"
        val name = inputData.getString(NAME) ?: "recording"
        val offline = Build.VERSION.SDK_INT >= 31 && stopReason == WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY
        Prefs(applicationContext).updateUpload(file, name, inputData.getLong(SIZE, 0),
            if (offline) "Paused: waiting for network" else null) {
            it.copy(state = if (offline) FileUpload.State.WaitingNetwork else FileUpload.State.Queued, retryAt = null, speed = null)
        }
    }

    private fun failed(prefs: Prefs, file: String, name: String, size: Long, why: String) =
        prefs.updateUpload(file, name, size, why) { it.copy(state = FileUpload.State.Failed, error = why, retryAt = null, speed = null) }

    private fun foregroundInfo(name: String, progress: Pair<Long, Long>?, speed: Long? = null, title: String = UPLOADING): ForegroundInfo {
        val b = NotificationCompat.Builder(applicationContext, MeetingSync.host.uploadChannelId)
            .setSmallIcon(MeetingSync.host.uploadSmallIcon)
            .setContentTitle(title)
            .setContentText(name)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (progress == null) {
            b.setProgress(0, 0, true)
        } else {
            val (sent, total) = progress
            val pct = ((Progress.fraction(sent, total) ?: 0f) * 100).toInt()
            b.setProgress(100, pct, false).setSubText(
                "$pct% · ${UploadBook.mb(sent)}/${UploadBook.mb(total)} MB" + (speed?.let { " · ${UploadBook.speed(it)}" } ?: ""))
        }
        val n = b.build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIF_ID, n)
        }
    }

    private fun notifyProblem(title: String, text: String) {
        val n = NotificationCompat.Builder(applicationContext, MeetingSync.host.uploadChannelId)
            .setSmallIcon(MeetingSync.host.uploadSmallIcon)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        try {
            nm.notify(PROBLEM_ID, n)
        } catch (_: SecurityException) {
        }
    }

    companion object {
        const val URI = "uri"
        const val NAME = "name"
        const val SIZE = "size"
        const val MODIFIED = "modified"
        const val KEY = "key"
        const val UNIQUE = "unique"
        const val SENT = "sent"
        /** Files at least this big show their progress in the notification. */
        private const val BIG = 4L * 1024 * 1024
        private const val TAG = "MeetingSync"
        private const val UPLOADING = "Uploading recording"
        private const val NOTIF_ID = 41
        private const val PROBLEM_ID = 42
        /** The row of a recording the server refused (a 401): kept, and tried again when the app is opened. */
        const val HELD_REFUSED_TEXT = "Your server refused the upload. Suslik tries again when you open the app."
        /** The row while the sign-in's account isn't known yet. */
        const val WAIT_ACCOUNT_TEXT = "Waiting for sign-in"
        /** The row of a recording queued under another account ([label]: that account in words). */
        fun heldOtherText(label: String): String =
            if (label.isBlank()) "Recorded under another sign-in. It waits until that account signs in again."
            else "Waiting for $label to sign in"
    }
}

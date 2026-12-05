// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import android.content.Context
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.delay
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * Watching the recordings folder. Several independent signals wake one expedited scan ([kick]):
 *  - WorkManager's MediaStore content-URI trigger ([TriggerWorker], re-armed after each run). It is a JobScheduler
 *    job, so Android defers it in Doze and by the app's standby bucket;
 *  - a MediaStore [MediaWatch] observer, while the embedding app's process runs (instant when it is not frozen,
 *    e.g. while a foreground service keeps it alive);
 *  - the embedding app coming to the foreground (it calls [kick]);
 *  - a backstop sweep every [WatchPlan.SWEEP_MINUTES] minutes (was daily).
 * The scan is expedited work (runs at once, also in Doze, within the app's quota) and waits for a recording to settle
 * inside the same run instead of in a delayed job, which a background app may not get for hours. Uploads are
 * expedited too. What happened and when is kept in [WatchLog] (counts and times only).
 */
object Monitor {
    private const val TAG = "MeetingSync"
    const val UPLOAD_TAG = "upload"
    private const val TRIGGER = "media-trigger"
    private const val SWEEP = "sweep"
    private const val RECHECK = "recheck"
    private const val SCAN = "scan"
    /** WorkManager's linear backoff step between upload runs (1, 2, 3 min…). Rarely used: a running upload retries
     *  by itself, and WorkManager restarts a stopped one as soon as the allowed network is back. */
    const val BACKOFF_MS = 60_000L

    fun start(context: Context) {
        armTrigger(context, ExistingWorkPolicy.KEEP)
        // UPDATE, not KEEP: installs that had the old daily sweep get the 15-minute one.
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            SWEEP, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<ScanWorker>(WatchPlan.SWEEP_MINUTES, TimeUnit.MINUTES)
                .setInputData(workDataOf(ScanWorker.SOURCE to Wake.SWEEP.key))
                .build(),
        )
    }

    fun stop(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(TRIGGER)
        wm.cancelUniqueWork(SWEEP)
        wm.cancelUniqueWork(RECHECK)
        wm.cancelUniqueWork(SCAN)
    }

    /**
     * Something may have changed in the folder: scan now, as expedited work (falls back to ordinary work when the
     * app's expedited quota is used up). A newer wake replaces a scan that is waiting for a recording to settle; it
     * looks again at once and waits again if needed.
     */
    fun kick(context: Context, source: Wake) {
        WatchLog.update(context) { it.wake(source, System.currentTimeMillis()) }
        Log.i(TAG, "wake: ${source.key}")
        WorkManager.getInstance(context).enqueueUniqueWork(
            SCAN, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<ScanWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(workDataOf(ScanWorker.SOURCE to source.key))
                .build(),
        )
    }

    internal fun armTrigger(context: Context, policy: ExistingWorkPolicy) {
        val constraints = Constraints.Builder()
            .addContentUriTrigger(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true)
            .setTriggerContentUpdateDelay(Duration.ofSeconds(10))
            .setTriggerContentMaxDelay(Duration.ofMinutes(2))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            TRIGGER, policy, OneTimeWorkRequestBuilder<TriggerWorker>().setConstraints(constraints).build(),
        )
        WatchLog.update(context) { it.armed(System.currentTimeMillis()) }
    }

    fun scanNow(context: Context) = kick(context, Wake.MANUAL)

    /**
     * The embedding app came to the foreground (or its process started): the minimum guarantee that a recording
     * goes out when the app is opened. On a background thread, at once and without waiting for WorkManager to
     * schedule a scan: uploads already queued (waiting in WorkManager's backoff, or a partial upload that stopped)
     * are queued again as expedited work without backoff, then the folder is listed and every recording not yet
     * sent is queued as expedited work. A recording still settling gets a scan worker that waits for it.
     */
    fun onForeground(context: Context, source: Wake = Wake.FOREGROUND) {
        val app = context.applicationContext
        Thread({
            try {
                WatchLog.update(app) { it.wake(source, System.currentTimeMillis()) }
                Log.i(TAG, "wake: ${source.key}")
                // Held recordings of the signed-in account too: only here and when an account becomes known.
                runCatching { requeueWaiting(app, includeHeld = true) }.onFailure { Log.w(TAG, "requeue failed", it) }
                val settling = scan(app, source)
                if (!settling.isNullOrEmpty()) kick(app, Wake.SETTLE)
            } catch (e: Exception) {
                Log.w(TAG, "foreground scan failed", e)
            }
        }, "meetingsync-foreground").start()
    }

    /** A wait too long for one worker run: an ordinary delayed job (the sweep backs it up). */
    internal fun recheckLater(context: Context, delayMs: Long) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            RECHECK, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<ScanWorker>().setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(ScanWorker.SOURCE to Wake.SETTLE.key))
                .build(),
        )
    }

    /**
     * Lists the watched folder and queues uploads for finished, not-yet-sent recordings. Returns the recordings
     * still settling (null when it could not look: not set up, or no access).
     */
    fun scan(context: Context, source: Wake = Wake.MANUAL): List<FileEntry>? {
        val prefs = Prefs(context)
        val started = System.currentTimeMillis()
        val access = prefs.access
        if (!access.configured || !prefs.existingAsked) {
            WatchLog.update(context) { it.scanSkipped(started, if (!access.configured) "not-configured" else "not-asked") }
            return null
        }
        if (access.accounts && access.owner == null) {
            // Whose account this is isn't known yet: a file queued now could be the previous account's. The scan
            // runs again when it is known (Wake.SIGN_IN).
            WatchLog.update(context) { it.scanSkipped(started, "account-unknown") }
            return null
        }
        val entries = try {
            Folder.listWatched(context, prefs)
        } catch (e: SecurityException) {
            Log.w(TAG, "lost access to folder", e)
            prefs.updateUpload("folder", "Folder", 0, "Access lost - choose the folder again") {
                it.copy(state = FileUpload.State.Failed, error = "Access lost - choose the folder again")
            }
            WatchLog.update(context) { it.scanSkipped(started, "access-lost") }
            return null
        }
        if (entries == null) { // no audio permission yet
            WatchLog.update(context) { it.scanSkipped(started, "no-permission") }
            return null
        }
        val now = System.currentTimeMillis()
        if (access.accounts) {
            val (owner, at) = UploadOwner.afterScan(prefs.scanOwner, prefs.switchedAt, access.owner, now)
            if (owner != prefs.scanOwner) prefs.scanOwner = owner
            if (at.toLong() != prefs.switchedAt) prefs.switchedAt = at.toLong()
        }
        val result = Selection.classify(entries, prefs.seen(), now)
        val switchedAt = if (access.accounts) prefs.switchedAt else 0L
        var keptBack = 0
        result.ready.forEach {
            val uniqueName = "upload:${Selection.key(it)}"
            val entry = prefs.pendingEntry(uniqueName)
            when {
                // Held for another account: never queued under this one.
                !UploadOwner.scanMayQueue(entry, access.owner) -> Unit
                // Already in the folder when another account signed in: waits for the user's answer.
                entry == null && UploadOwner.keptBack(it.lastModified, switchedAt) -> keptBack++
                else -> enqueueUpload(context, it, Selection.key(it))
            }
        }
        if (keptBack > 0 && prefs.switchNotified != switchedAt) { // once per switch, not at every sweep
            prefs.switchNotified = switchedAt
            MeetingSync.host.switchedRecordings(context, keptBack)
        }
        WatchLog.update(context) {
            it.scan(source, now, entries.size, result.ready.size, result.settling.size, System.currentTimeMillis() - started)
        }
        Log.i(TAG, "scan (${source.key}): ${entries.size} files, ${result.ready.size} ready, ${result.settling.size} settling")
        return result.settling
    }

    fun enqueueUpload(context: Context, e: FileEntry, seenKey: String?, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        val prefs = Prefs(context)
        val uniqueName = "upload:${seenKey ?: e.uri}"
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(prefs.network.networkType())
            .build()
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(constraints)
            // Expedited: starts at once and gets the network even in Doze / a restricted standby bucket (as a
            // foreground service), falling back to ordinary work when the app's expedited quota is used up.
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.LINEAR, BACKOFF_MS, TimeUnit.MILLISECONDS)
            .addTag(UPLOAD_TAG)
            .setInputData(
                workDataOf(
                    UploadWorker.URI to e.uri, UploadWorker.NAME to e.name, UploadWorker.SIZE to e.size,
                    UploadWorker.MODIFIED to e.lastModified, UploadWorker.KEY to seenKey,
                    UploadWorker.UNIQUE to uniqueName,
                )
            )
            .build()
        prefs.setPending(uniqueName, e, seenKey, prefs.access)
        synchronized(this) { // two scans at once (sweep + wake) note a new file once
            val known = prefs.uploads()[uniqueName]
            if (known == null || known.state == FileUpload.State.Failed || known.state == FileUpload.State.Held) {
                // A new file in the list (or a failed one queued again); scans of a file already on its way change nothing.
                prefs.updateUpload(uniqueName, e.name, e.size, if (seenKey == null) "Picked to upload" else "Found in the folder") {
                    it.copy(state = FileUpload.State.Queued, retryAt = null, error = null)
                }
                if (known == null) WatchLog.update(context) { it.enqueued(System.currentTimeMillis(), e.lastModified) }
            }
        }
        // One upload per file version, however many scans see it before it finishes.
        WorkManager.getInstance(context).enqueueUniqueWork(uniqueName, policy, request)
    }

    /** Network setting changed, or an upload ended: re-queue uploads that are still waiting (maybe in WorkManager's
     *  backoff) so they start now, under the current network rule. Held recordings ([UploadOwner]) are never dropped
     *  here, and are queued again only with [includeHeld] (the app came to the front, or an account became known) and
     *  only for their own account, so a held one never loops. */
    fun requeueWaiting(context: Context, except: String? = null, includeHeld: Boolean = false) {
        val prefs = Prefs(context)
        val wm = WorkManager.getInstance(context)
        val owner = prefs.access.owner
        for ((name, entry) in prefs.pending()) {
            if (name == except) continue
            val raw = prefs.pendingEntry(name)
            if (!UploadOwner.mayRequeue(raw, owner, includeHeld)) continue
            val infos = wm.getWorkInfosForUniqueWork(name).get()
            if (infos.any { it.state == WorkInfo.State.RUNNING }) continue
            if (UploadOwner.held(raw).isEmpty() && infos.isNotEmpty() && infos.all { it.state.isFinished }) {
                prefs.setPending(name, null)
                continue
            }
            enqueueUpload(context, entry, prefs.pendingKey(name), ExistingWorkPolicy.REPLACE)
        }
    }
}

class ScanWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val source = Wake.fromKey(inputData.getString(SOURCE))
        if (source == Wake.SWEEP || source == Wake.SETTLE) WatchLog.update(applicationContext) { it.wake(source, System.currentTimeMillis()) }
        var pass = 0
        while (true) {
            val settling = try {
                Monitor.scan(applicationContext, if (pass == 0) source else Wake.SETTLE)
            } catch (e: Exception) {
                Log.w("MeetingSync", "scan failed", e)
                null
            } ?: return Result.success()
            when (val next = WatchPlan.next(settling, System.currentTimeMillis(), pass)) {
                WatchPlan.Next.Done -> return Result.success()
                is WatchPlan.Next.WaitHere -> delay(next.ms)
                is WatchPlan.Next.Later -> {
                    Monitor.recheckLater(applicationContext, next.ms)
                    return Result.success()
                }
            }
            pass++
        }
    }

    /** Expedited work before Android 12 runs as a foreground service: a quiet "checking" notification. */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val n = NotificationCompat.Builder(applicationContext, MeetingSync.host.uploadChannelId)
            .setSmallIcon(MeetingSync.host.uploadSmallIcon)
            .setContentTitle("Checking for new recordings")
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTIF_ID, n)
    }

    companion object {
        const val SOURCE = "source"
        private const val NOTIF_ID = 43
    }
}

class TriggerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        try {
            Monitor.kick(applicationContext, Wake.TRIGGER)
        } catch (e: Exception) {
            Log.w("MeetingSync", "trigger scan failed", e)
        }
        // Content-URI triggers fire once; queue the next one behind this run.
        Monitor.armTrigger(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }
}

/**
 * A MediaStore observer for as long as the process lives (the embedding app registers it at start while watching
 * is on). It does not depend on JobScheduler honouring content triggers; it does depend on the process running and
 * not being frozen, which a foreground service guarantees and a cached background app does not.
 */
object MediaWatch {
    private var observer: ContentObserver? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var app: Context? = null
    private val fire = Runnable { app?.let { runCatching { Monitor.kick(it, Wake.OBSERVER) } } }

    val isRegistered: Boolean get() = observer != null

    @Synchronized
    fun register(context: Context) {
        if (observer != null) return
        val ctx = context.applicationContext
        app = ctx
        val o = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                main.removeCallbacks(fire)
                main.postDelayed(fire, WatchPlan.OBSERVER_DEBOUNCE_MS)
            }
        }
        try {
            ctx.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, o)
            observer = o
        } catch (e: RuntimeException) {
            Log.w("MeetingSync", "no MediaStore observer", e)
        }
    }

    @Synchronized
    fun unregister(context: Context) {
        val o = observer ?: return
        observer = null
        main.removeCallbacks(fire)
        runCatching { context.applicationContext.contentResolver.unregisterContentObserver(o) }
    }
}

/** [WatchState] kept on the phone (own preferences file). */
object WatchLog {
    private const val FILE = "meeting-sync-watch"
    private const val KEY = "state"

    @Synchronized
    fun update(context: Context, change: (WatchState) -> Unit) {
        val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val state = WatchState.parse(sp.getString(KEY, null))
        change(state)
        sp.edit().putString(KEY, state.toString()).apply()
    }

    @Synchronized
    fun read(context: Context): WatchState =
        WatchState.parse(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null))
}

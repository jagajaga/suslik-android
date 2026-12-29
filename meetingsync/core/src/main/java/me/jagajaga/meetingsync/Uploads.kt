// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import org.json.JSONArray
import org.json.JSONObject

/** One recording this phone is sending or has sent: its current state, plus a short history of attempts. */
data class FileUpload(
    /** File identity: the upload's unique work name (file version or picked URI), "name:<file>" for migrated entries. */
    val key: String,
    val name: String,
    val size: Long = 0,
    val sha: String? = null,
    val state: State = State.Queued,
    val sent: Long = 0,
    /** When the next try is due (in-run chunk retry or WorkManager's backoff). */
    val retryAt: Long? = null,
    val error: String? = null,
    val recordingId: String? = null,
    val updated: Long = 0,
    val history: List<Attempt> = emptyList(),
    /** Bytes being uploaded when that is not [size] (a shrunk copy); [sent] counts these. */
    val uploadSize: Long? = null,
    /** Recent upload rate in bytes/s, while uploading. */
    val speed: Long? = null,
) {
    /**
     * [Held]: kept for its own account, nothing sent ([UploadOwner]); [error] says why. [Shrinking]: its link proved
     * slow and the phone is making the smaller copy, nothing is being sent.
     */
    enum class State { Queued, Uploading, Shrinking, WaitingNetwork, Retrying, Uploaded, AlreadyThere, Failed, Held }
    data class Attempt(val t: Long, val text: String)

    val finished: Boolean get() = state == State.Uploaded || state == State.AlreadyThere
}

/** Keeping the per-file states (pure: Prefs stores the JSON, the worker and the UI call these). */
object UploadBook {
    const val MAX_FILES = 40
    const val MAX_HISTORY = 12

    /** Applies [change] to the file under [key] (created from [name]/[size] if new), logging [note] in its history. */
    fun update(book: Map<String, FileUpload>, key: String, name: String, size: Long, now: Long, note: String? = null,
               change: (FileUpload) -> FileUpload): Map<String, FileUpload> {
        val out = book.toMutableMap()
        // A file first known from the old attempt log ("name:<file>") becomes this one: its history moves over.
        val legacy = if (!key.startsWith("name:")) out.remove("name:$name") else null
        val before = out[key] ?: FileUpload(key, name, size, history = legacy?.history.orEmpty(), updated = now)
        var f = change(before).copy(key = key, updated = now)
        if (note != null && f.history.lastOrNull()?.text != note) f = f.copy(history = (f.history + FileUpload.Attempt(now, note)).takeLast(MAX_HISTORY))
        out[key] = f
        if (out.size > MAX_FILES) {
            out.values.filter { it.finished || it.state == FileUpload.State.Failed }.sortedBy { it.updated }
                .take(out.size - MAX_FILES).forEach { out.remove(it.key) }
        }
        return out
    }

    fun toJson(book: Map<String, FileUpload>): String {
        val o = JSONObject()
        book.values.forEach { f ->
            o.put(f.key, JSONObject().put("name", f.name).put("size", f.size).put("sha", f.sha ?: "").put("state", f.state.name)
                .put("sent", f.sent).put("retryAt", f.retryAt ?: 0).put("error", f.error ?: "").put("recordingId", f.recordingId ?: "")
                .put("updated", f.updated).put("uploadSize", f.uploadSize ?: 0).put("speed", f.speed ?: 0)
                .put("history", JSONArray().apply { f.history.forEach { put(JSONObject().put("t", it.t).put("text", it.text)) } }))
        }
        return o.toString()
    }

    fun fromJson(s: String?): Map<String, FileUpload> {
        val o = runCatching { JSONObject(s ?: "{}") }.getOrElse { JSONObject() }
        return o.keys().asSequence().associateWith { k ->
            val e = o.getJSONObject(k)
            val h = e.optJSONArray("history") ?: JSONArray()
            FileUpload(k, e.optString("name"), e.optLong("size"), e.optString("sha").ifEmpty { null },
                runCatching { FileUpload.State.valueOf(e.optString("state")) }.getOrDefault(FileUpload.State.Queued),
                e.optLong("sent"), e.optLong("retryAt").takeIf { it > 0 }, e.optString("error").ifEmpty { null },
                e.optString("recordingId").ifEmpty { null }, e.optLong("updated"),
                (0 until h.length()).map { h.getJSONObject(it).let { a -> FileUpload.Attempt(a.optLong("t"), a.optString("text")) } },
                e.optLong("uploadSize").takeIf { it > 0 }, e.optLong("speed").takeIf { it > 0 })
        }
    }

    /** The old "Sent from this phone" log (one line per attempt, newest first) folded into one entry per file. */
    fun migrate(history: List<Triple<Long, String, String>>): Map<String, FileUpload> =
        history.groupBy { it.second }.map { (name, entries) ->
            val oldestFirst = entries.sortedBy { it.first }
            val (t, _, status) = oldestFirst.last()
            val state = when {
                status == "uploaded - processing" -> FileUpload.State.Uploaded
                status == "already on server" -> FileUpload.State.AlreadyThere
                status == "queued (picked manually)" -> FileUpload.State.Queued
                status.startsWith("waiting") -> FileUpload.State.Retrying
                else -> FileUpload.State.Failed
            }
            val key = if (name == "Folder") "folder" else "name:$name"
            key to FileUpload(key, name, state = state, updated = t,
                error = if (state == FileUpload.State.Failed || state == FileUpload.State.Retrying) status else null,
                history = oldestFirst.map { FileUpload.Attempt(it.first, it.third.replaceFirstChar { c -> c.uppercase() }) }.takeLast(MAX_HISTORY))
        }.toMap()

    /**
     * A recording the server failed to process: its plain reason as the server says it ("No speech was heard in this
     * recording."), never its raw error; an older server sends no reason.
     */
    fun failedLine(r: RemoteRecording): String = r.reason?.let { "Failed on the server: $it" } ?: "Failed on the server"

    /** One the server will try again: why, when it says. */
    fun retryLine(r: RemoteRecording): String = r.reason?.let { "Will be tried again: $it" } ?: "Will be tried again"

    /** "14.2 KB/s", "1.3 MB/s". */
    fun speed(bytesPerSec: Long): String =
        if (bytesPerSec >= 1_000_000) "%.1f MB/s".format(java.util.Locale.US, bytesPerSec / 1_000_000.0)
        else "%.1f KB/s".format(java.util.Locale.US, bytesPerSec / 1_000.0)

    /** "under a minute left", "about 12 min left", "about 1 h 5 min left". */
    fun eta(remaining: Long, bytesPerSec: Long): String {
        val s = remaining / bytesPerSec.coerceAtLeast(1)
        return when {
            s < 60 -> "under a minute left"
            s < 3600 -> "about ${(s + 30) / 60} min left"
            else -> "about ${s / 3600} h ${(s % 3600 + 30) / 60} min left"
        }
    }

    fun mb(b: Long): String = if (b < 10 * 1_048_576L) "%.1f".format(java.util.Locale.US, b / 1_048_576.0) else (b / 1_048_576L).toString()

    /** "Retrying in 30 s" / "in 4 min". */
    fun inTime(ms: Long): String {
        val s = (ms + 999) / 1000
        return if (s < 90) "$s s" else "${(s + 30) / 60} min"
    }

    /**
     * One row per file, newest activity first. Files with the same checksum (the same recording found twice) are
     * one row. A finished upload shows what the server has done with it since ([server]: null when offline).
     */
    fun rows(book: Map<String, FileUpload>, server: List<RemoteRecording>?, now: Long): List<UploadRow> {
        val bySha = server.orEmpty().flatMap { r -> listOfNotNull(r.sha256, r.sourceSha256).map { it to r } }.toMap()
        val byName = server.orEmpty().groupBy { it.filename }
        val groups = book.values.groupBy { it.sha ?: it.key }.values.map { same ->
            val best = same.maxWith(compareBy<FileUpload>({ rank(it.state) }, { it.updated }))
            best.copy(history = same.flatMap { it.history }.distinct().sortedBy { it.t }.takeLast(MAX_HISTORY),
                updated = same.maxOf { it.updated })
        }
        return groups.sortedByDescending { it.updated }.map { f ->
            val r = f.sha?.let { bySha[it] } ?: f.recordingId?.let { id -> server.orEmpty().firstOrNull { it.id == id } }
                ?: if (f.finished || f.key.startsWith("name:")) byName[f.name]?.firstOrNull() else null
            row(f, r, now)
        }
    }

    /** How far along a state is: when the same file has several entries, the furthest one speaks for it. */
    private fun rank(s: FileUpload.State) = when (s) {
        FileUpload.State.Failed -> 0
        FileUpload.State.Queued, FileUpload.State.Held -> 1
        FileUpload.State.WaitingNetwork, FileUpload.State.Retrying -> 2
        FileUpload.State.Uploading, FileUpload.State.Shrinking -> 3
        FileUpload.State.AlreadyThere, FileUpload.State.Uploaded -> 4
    }

    private fun row(f: FileUpload, r: RemoteRecording?, now: Long): UploadRow {
        val history = f.history.reversed()
        fun mk(text: String, tone: UploadRow.Tone, progress: Float? = null, id: String? = null) =
            UploadRow(f.updated, f.name, text, tone, id, progress, history, f.key)
        // Bytes the server confirmed it holds (its Upload-Offset), of what is being uploaded (maybe a shrunk copy).
        val total = f.uploadSize ?: f.size
        val saved = if (f.sent > 0 && total > 0) " · ${mb(f.sent)}/${mb(total)} MB saved" else ""
        val savedFrac = Progress.fraction(f.sent, total)?.takeIf { f.sent > 0 }
        return when {
            r != null && r.done -> mk("Processed · ${r.title ?: "untitled"}", UploadRow.Tone.Done, id = r.id)
            r != null && r.status == "failed" -> mk(failedLine(r), UploadRow.Tone.Problem)
            r != null -> mk("Processing · ${Progress.stageLabel(r.status, r.stage)}", UploadRow.Tone.Working)
            f.state == FileUpload.State.Uploaded -> mk("Uploaded", UploadRow.Tone.Neutral, id = f.recordingId)
            f.state == FileUpload.State.AlreadyThere -> mk("Already on the server", UploadRow.Tone.Neutral, id = f.recordingId)
            f.state == FileUpload.State.Uploading -> {
                val frac = Progress.fraction(f.sent, total)
                val rate = f.speed?.takeIf { it > 0 }?.let { " · ${speed(it)} · ${eta(total - f.sent, it)}" } ?: ""
                if (frac == null) mk("Uploading…", UploadRow.Tone.Working)
                else mk("Uploading ${(frac * 100).toInt()}%$saved$rate", UploadRow.Tone.Working, frac)
            }
            f.state == FileUpload.State.Shrinking -> mk("Slow connection — shrinking first", UploadRow.Tone.Working)
            f.state == FileUpload.State.Retrying && f.retryAt != null && f.retryAt > now ->
                mk("Slow connection — retrying in ${inTime(f.retryAt - now)}$saved", UploadRow.Tone.Working, savedFrac)
            f.state == FileUpload.State.Retrying -> mk("Slow connection — retrying$saved", UploadRow.Tone.Working, savedFrac)
            f.state == FileUpload.State.WaitingNetwork -> mk("Waiting for network$saved", UploadRow.Tone.Working, savedFrac)
            f.state == FileUpload.State.Queued -> mk("Waiting to upload$saved", UploadRow.Tone.Working, savedFrac)
            f.state == FileUpload.State.Held -> mk(f.error ?: "Waiting for its account to sign in", UploadRow.Tone.Held)
            else -> mk((f.error ?: "Failed").replaceFirstChar { it.uppercase() }, UploadRow.Tone.Problem)
        }
    }
}

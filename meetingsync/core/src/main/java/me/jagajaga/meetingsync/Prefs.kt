// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("meeting-sync", Context.MODE_PRIVATE)

    /**
     * The server and its token from one read: the host's sign-in when it has one, else the settings with the build's
     * defaults for what is not set. Never one value of the host's with one of the settings. Read it once per request.
     */
    val access: Access
        get() = MeetingSync.host.let { host ->
            host.fixedAccess ?: Access(
                sp.getString("server", null)?.takeIf { it.isNotBlank() } ?: host.defaultServer,
                sp.getString("token", null)?.takeIf { it.isNotBlank() } ?: host.defaultToken,
            )
        }

    /** A request's client, from one read of [access]. */
    fun api(client: okhttp3.OkHttpClient = ServerApi.defaultClient): ServerApi = access.let { ServerApi(it.server, it.token, client) }

    var treeUri: String?
        get() = sp.getString("tree", null)
        set(v) = sp.edit().putString("tree", v).apply()

    var folderLabel: String
        get() = if (treeUri == null) SamsungDefault.LABEL else sp.getString("folder_label", null) ?: "chosen folder"
        set(v) = sp.edit().putString("folder_label", v).apply()

    /** Asked once whether recordings already in the watched folder should be uploaded too. */
    var existingAsked: Boolean
        get() = sp.getBoolean("existing_asked_${treeUri ?: "default"}", false)
        set(v) = sp.edit().putBoolean("existing_asked_${treeUri ?: "default"}", v).apply()

    var network: NetworkMode
        get() = NetworkMode.fromKey(sp.getString("network", null))
        set(v) = sp.edit().putString("network", v.key).apply()

    /** Send recordings as AAC 48 kbps mono (~5x smaller) instead of the original file. Off by default. */
    var shrink: Boolean
        get() = sp.getBoolean("shrink", false)
        set(v) = sp.edit().putBoolean("shrink", v).apply()

    /** The most recent upload speed the uploader measured (bytes per second), and when: decides whether to shrink. */
    val lastUploadSpeed: Long? get() = sp.getLong("last_upload_speed", 0).takeIf { it > 0 }
    val lastUploadSpeedAt: Long get() = sp.getLong("last_upload_speed_at", 0)

    fun recordUploadSpeed(bytesPerSec: Long, at: Long = System.currentTimeMillis()) {
        sp.edit().putLong("last_upload_speed", bytesPerSec).putLong("last_upload_speed_at", at).apply()
    }

    var lastUpdateCheck: Long
        get() = sp.getLong("last_update_check", 0)
        set(v) = sp.edit().putLong("last_update_check", v).apply()

    val configured: Boolean get() = access.configured

    @Synchronized
    fun seen(): Set<String> = sp.getStringSet("seen", emptySet())!!.toSet()

    @Synchronized
    fun markSeen(keys: Collection<String>) {
        if (keys.isEmpty()) return
        sp.edit().putStringSet("seen", seen() + keys).commit()
    }

    /** Uploads queued but not finished, so a network-setting change can re-queue them. */
    @Synchronized
    fun pending(): Map<String, FileEntry> {
        val o = JSONObject(sp.getString("pending", "{}"))
        return o.keys().asSequence().associateWith { k ->
            val e = o.getJSONObject(k)
            FileEntry(e.getString("id"), e.getString("name"), e.optString("mime").ifEmpty { null },
                e.getLong("size"), e.getLong("modified"), e.getString("uri"))
        }
    }

    /**
     * Writes (or with a null [e], removes) a pending upload. A new entry is stamped with [access]'s account and
     * sign-in; an entry already there keeps whose it is ([UploadOwner.stamp]).
     */
    @Synchronized
    fun setPending(uniqueName: String, e: FileEntry?, seenKey: String? = null, access: Access? = null) {
        val o = JSONObject(sp.getString("pending", "{}"))
        if (e == null) o.remove(uniqueName) else o.put(uniqueName, UploadOwner.stamp(JSONObject()
            .put("id", e.id).put("name", e.name).put("mime", e.mime ?: "").put("size", e.size)
            .put("modified", e.lastModified).put("uri", e.uri).put("key", seenKey ?: ""),
            o.optJSONObject(uniqueName), access?.takeIf { it.accounts }?.owner, access?.takeIf { it.accounts }?.signIn,
            access?.takeIf { it.accounts }?.ownerLabel))
        sp.edit().putString("pending", o.toString()).commit()
    }

    /** The pending entry of [uniqueName] as stored (owner, sign-in, hold), or null. */
    @Synchronized
    fun pendingEntry(uniqueName: String): JSONObject? = JSONObject(sp.getString("pending", "{}")).optJSONObject(uniqueName)

    /** Changes the stored pending entry of [uniqueName] (adopt an owner, hold or release it); no-op when it is gone. */
    @Synchronized
    fun changePending(uniqueName: String, change: (JSONObject) -> Unit) {
        val o = JSONObject(sp.getString("pending", "{}"))
        val e = o.optJSONObject(uniqueName) ?: return
        change(e)
        sp.edit().putString("pending", o.toString()).commit()
    }

    /** The account of the last scan that ran with a known one ([UploadOwner.afterScan]); "" before the first. */
    var scanOwner: String
        get() = sp.getString("scan_owner", "") ?: ""
        set(v) = sp.edit().putString("scan_owner", v).commit().let { }

    /** The switch ([switchedAt]) the user was last told about, so a dismissed notice doesn't come back at each scan. */
    var switchNotified: Long
        get() = sp.getLong("switch_notified", 0)
        set(v) = sp.edit().putLong("switch_notified", v).commit().let { }

    /** When a scan first ran under another account (0: no switch waiting for the user's answer). */
    var switchedAt: Long
        get() = sp.getLong("switched_at", 0)
        set(v) = sp.edit().putLong("switched_at", v).commit().let { }

    @Synchronized
    fun pendingKey(uniqueName: String): String? =
        JSONObject(sp.getString("pending", "{}")).optJSONObject(uniqueName)?.optString("key")?.ifEmpty { null }

    /** Every recording this phone is sending or has sent, by file (see [UploadBook]). The old per-attempt log
     *  ("history") is folded into it once. */
    fun uploads(): Map<String, FileUpload> = synchronized(LOCK) {
        sp.getString("uploads", null)?.let { return UploadBook.fromJson(it) }
        val migrated = UploadBook.migrate(oldHistory())
        sp.edit().putString("uploads", UploadBook.toJson(migrated)).remove("history").commit()
        migrated
    }

    /** Changes one file's entry ([note] goes into its history) and tells the UI. */
    fun updateUpload(key: String, name: String, size: Long, note: String? = null, change: (FileUpload) -> FileUpload) {
        synchronized(LOCK) {
            val book = UploadBook.update(uploads(), key, name, size, System.currentTimeMillis(), note, change)
            sp.edit().putString("uploads", UploadBook.toJson(book)).commit()
        }
        changes.value++
    }

    /** Drops one file's entry from the list (a held recording the user chose not to send). */
    fun removeUpload(key: String) {
        synchronized(LOCK) {
            val book = uploads().toMutableMap()
            if (book.remove(key) == null) return
            sp.edit().putString("uploads", UploadBook.toJson(book)).commit()
        }
        changes.value++
    }

    /**
     * The user chose not to send a held recording ([UploadOwner]): it leaves the queue and the list and is marked
     * seen, so no scan queues it again. The file stays on the phone.
     */
    fun dontSend(uniqueName: String) {
        pendingKey(uniqueName)?.let { markSeen(listOf(it)) }
        setPending(uniqueName, null)
        removeUpload(uniqueName)
    }

    private fun oldHistory(): List<Triple<Long, String, String>> {
        val arr = runCatching { JSONArray(sp.getString("history", "[]")) }.getOrElse { JSONArray() }
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Triple(o.getLong("t"), o.getString("name"), o.getString("status"))
        }
    }

    companion object {
        private val LOCK = Any()

        /** Bumped on every upload state change, so an open Settings screen redraws (same process as the worker). */
        val changes = kotlinx.coroutines.flow.MutableStateFlow(0)
    }
}

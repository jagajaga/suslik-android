// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns

object Folder {
    private const val MAX_DEPTH = 3

    /** Lists files under a SAF tree the user picked (recursing a few levels for recorders that use subfolders). */
    fun list(context: Context, treeUri: Uri): List<FileEntry> {
        val out = mutableListOf<FileEntry>()
        walk(context, treeUri, DocumentsContract.getTreeDocumentId(treeUri), 0, out)
        return out
    }

    private fun walk(context: Context, tree: Uri, parentId: String, depth: Int, out: MutableList<FileEntry>) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )
        context.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val mime = c.getString(2)
                if (mime == Document.MIME_TYPE_DIR) {
                    if (depth < MAX_DEPTH) walk(context, tree, id, depth + 1, out)
                    continue
                }
                out += FileEntry(
                    id = id, name = name, mime = mime,
                    size = if (c.isNull(3)) 0 else c.getLong(3),
                    lastModified = if (c.isNull(4)) 0 else c.getLong(4),
                    uri = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(),
                )
            }
        }
    }

    /** Metadata for a single document the user picked by hand. */
    fun describe(context: Context, uri: Uri): FileEntry {
        var name = uri.lastPathSegment ?: "recording"
        var size = 0L
        var modified = System.currentTimeMillis()
        var mime: String? = context.contentResolver.getType(uri)
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { i -> c.getString(i)?.let { name = it } }
                c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                c.getColumnIndex(Document.COLUMN_LAST_MODIFIED).takeIf { it >= 0 && !c.isNull(it) }?.let { modified = c.getLong(it) }
                c.getColumnIndex(Document.COLUMN_MIME_TYPE).takeIf { it >= 0 }?.let { i -> c.getString(i)?.let { mime = it } }
            }
        }
        return FileEntry(id = uri.toString(), name = name, mime = mime, size = size, lastModified = modified, uri = uri.toString())
    }

    fun canReadMedia(context: Context): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        return context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Samsung Voice Recorder's folder straight from MediaStore: one indexed query, no folder walk,
     * and recordings still being written (IS_PENDING) are skipped.
     */
    fun listSamsungDefault(context: Context): List<FileEntry> {
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val q = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val cols = mutableListOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED,
        )
        val selection: String
        val args: Array<String>
        if (q) {
            cols += MediaStore.Audio.Media.RELATIVE_PATH
            selection = "${MediaStore.Audio.Media.IS_PENDING} = 0 AND (" +
                SamsungDefault.RELATIVE_PATHS.joinToString(" OR ") { "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?" } + ")"
            args = SamsungDefault.RELATIVE_PATHS.toTypedArray()
        } else {
            @Suppress("DEPRECATION")
            cols += MediaStore.Audio.Media.DATA
            @Suppress("DEPRECATION")
            selection = SamsungDefault.RELATIVE_PATHS.joinToString(" OR ") { "${MediaStore.Audio.Media.DATA} LIKE ?" }
            args = SamsungDefault.RELATIVE_PATHS.map { "%/$it%" }.toTypedArray()
        }
        val out = mutableListOf<FileEntry>()
        context.contentResolver.query(base, cols.toTypedArray(), selection, args, null)?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(5)
                if (if (q) !SamsungDefault.matches(path) else !SamsungDefault.matchesAbsolute(path)) continue // no subfolders
                val id = c.getLong(0)
                out += FileEntry(
                    id = "ms:$id", name = c.getString(1) ?: "recording", mime = c.getString(2),
                    size = if (c.isNull(3)) 0 else c.getLong(3),
                    lastModified = if (c.isNull(4)) 0 else c.getLong(4) * 1000,
                    uri = ContentUris.withAppendedId(base, id).toString(),
                )
            }
        }
        return out
    }

    /** What the app watches: a folder the user picked, else Samsung's default recorder folder. */
    fun listWatched(context: Context, prefs: Prefs): List<FileEntry>? {
        prefs.treeUri?.let { return list(context, Uri.parse(it)) }
        return if (canReadMedia(context)) listSamsungDefault(context) else null
    }

    fun label(treeUri: Uri): String =
        DocumentsContract.getTreeDocumentId(treeUri).substringAfter(':', "").ifBlank { "/" }
}

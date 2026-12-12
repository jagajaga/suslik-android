/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.view.View
import android.widget.Toast
import androidx.core.view.ContentInfoCompat
import androidx.core.view.ViewCompat
import me.jagajaga.suslik.core.AttachChoices
import me.jagajaga.suslik.core.PasteContent
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.attach.MediaBottomFilesController
import org.thunderdog.challegram.core.Background
import org.thunderdog.challegram.data.InlineResult
import org.thunderdog.challegram.data.TD
import org.thunderdog.challegram.tool.Strings
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController
import java.io.File
import java.util.UUID

/**
 * Pictures and files put into the message field: Paste (the field's menu, a keyboard's clipboard panel, a hardware
 * keyboard), a keyboard's image, GIF or sticker (commitContent), a drop from another window. Like the system pickers'
 * picks (ui/SusAttach) and a share from another app (ui/SusShareIn), they become the composer's rows above the field,
 * pictures with their thumbnail: his Send makes the rows and the text in the field one message, one turn for the bot
 * (owner: "images or anything I paste or add: send as a part of messages, plus text, not separately"). A clip with only
 * text is not touched. What to do with a clip: sus PasteContent (JVM-tested).
 *
 * A picture is copied at once: a keyboard's or clipboard's permission on the URI ends with the clip or the keyboard's
 * next action, and the composer can hold it for a while. Copies live in the cache (gone after a week); a sent one is
 * kept by the engine under its gateway id.
 */
// feature: chat.paste
object SusPaste {
  private const val COPIES_KEEP_MS = 7L * 24 * 3600 * 1000

  internal fun canAttach(c: MessagesController?): Boolean =
    c != null && !c.isDestroyed && c.chatId != 0L && !c.isEditingMessage && !c.isEditingCaption

  /** Paste in the message field. False: not a picture or file, Telegram X's text paste goes on as ever. */
  @JvmStatic
  fun fromClipboard(c: MessagesController?): Boolean {
    if (!canAttach(c)) return false
    val context = c!!.context()
    val clip = try {
      (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
    } catch (t: Throwable) {
      null
    } ?: return false
    val uris = ArrayList<Uri>()
    val items = ArrayList<PasteContent.Item>()
    for (i in 0 until clip.itemCount) {
      val item = clip.getItemAt(i)
      val uri = item.uri
      val mime = if (uri != null) typeOf(context, uri) ?: clip.description.takeIf { it.mimeTypeCount > 0 }?.getMimeType(0) else null
      items.add(PasteContent.Item(uri?.scheme, mime, !item.text.isNullOrEmpty() || !item.htmlText.isNullOrEmpty()))
      if (uri != null) uris.add(uri)
    }
    return attach(c, uris, items)
  }

  /** The keyboard's picture (commitContent). [release] ends the keyboard's permission, once it is copied. */
  @JvmStatic
  fun fromKeyboard(c: MessagesController?, uri: Uri, mimeType: String?, release: Runnable?): Boolean {
    if (!canAttach(c) || mimeType == null || !mimeType.lowercase().startsWith("image/")) return false
    addToComposer(c!!, listOf(uri), mimeType, release)
    return true
  }

  /** Pictures and files dropped on the field from another window (Android 12+). */
  @JvmStatic
  fun listenForDrops(view: View, controller: () -> MessagesController?) {
    ViewCompat.setOnReceiveContentListener(view, arrayOf("image/*", "application/*", "video/*", "audio/*")) { _, payload ->
      if (payload.source != ContentInfoCompat.SOURCE_DRAG_AND_DROP) return@setOnReceiveContentListener payload
      val c = controller()
      if (!canAttach(c)) return@setOnReceiveContentListener payload
      val clip = payload.clip
      val uris = ArrayList<Uri>()
      val items = ArrayList<PasteContent.Item>()
      for (i in 0 until clip.itemCount) {
        val uri = clip.getItemAt(i).uri
        items.add(PasteContent.Item(uri?.scheme, if (uri != null) typeOf(c!!.context(), uri) else null, !clip.getItemAt(i).text.isNullOrEmpty()))
        if (uri != null) uris.add(uri)
      }
      if (attach(c!!, uris, items)) null else payload
    }
  }

  private fun attach(c: MessagesController, uris: List<Uri>, items: List<PasteContent.Item>): Boolean {
    // Never read this app's own files on behalf of whatever put the link on the clipboard.
    val own = c.context().packageName
    if (uris.any { it.authority?.startsWith(own) == true }) return false
    return when (PasteContent.classify(items)) {
      PasteContent.Kind.TEXT -> false
      PasteContent.Kind.IMAGES, PasteContent.Kind.FILES -> {
        attachFiles(c, uris)
        true
      }
    }
  }

  /**
   * Into the composer, after what is already there (a second paste or pick adds, never replaces): a row each, above the
   * field. Pictures are copied first and show their thumbnail; other files are read when sent. His Send makes the rows and
   * the text in the field one message, one turn for the bot (MessagesController.send). Nothing here sends.
   */
  @JvmStatic
  fun attachFiles(c: MessagesController, uris: Collection<Uri>) = addToComposer(c, uris.toList(), null, null)

  /**
   * [uris] as composer rows, in their order. A picture is copied into the cache at once: a keyboard's or clipboard's
   * permission on its URI ends with the clip or the keyboard's next action, and the composer can hold it for a while.
   * [mimeType]: the type the source gave, for URIs the resolver cannot name. [release]: ends the keyboard's permission,
   * after the copy.
   */
  private fun addToComposer(c: MessagesController, uris: List<Uri>, mimeType: String?, release: Runnable?) {
    val context = c.context()
    val tdlib = c.tdlib()
    Background.instance().post {
      val root = File(context.cacheDir, "pasted")
      cleanOld(root)
      val rows = ArrayList<InlineResult<*>>(uris.size)
      var unreadable = 0
      for (uri in uris) {
        val type = typeOf(context, uri) ?: mimeType
        if (AttachChoices.copyFirst(type)) {
          val copy = copy(context, root, uri, type)
          if (copy != null) {
            rows.add(MediaBottomFilesController.createItem(context, tdlib, copy, null))
            continue
          }
          // A keyboard's picture is gone with its permission; a picked or shared one is still readable as a file.
          if (release != null) {
            unreadable++
            continue
          }
        }
        val info = TD.FileInfo()
        val path = if (uri.scheme == "file" && uri.path != null) uri.path!! else uri.toString()
        TD.createInputFile(path, null, info)
        rows.add(MediaBottomFilesController.createItem(context, tdlib, path, R.drawable.baseline_insert_drive_file_24, info.title, Strings.buildSize(info.knownSize)))
      }
      try {
        release?.run()
      } catch (t: Throwable) {
        // Already gone.
      }
      UI.post {
        if (unreadable > 0) UI.showToast("Could not read the pasted picture", Toast.LENGTH_SHORT)
        if (rows.isNotEmpty() && !c.isDestroyed) {
          c.suslikAttachMore(rows)
          // What the emulator checks wait for (smoke.sh, sent-photo.sh).
          android.util.Log.i("Suslik", "attach: ${rows.size} into the composer")
        }
      }
    }
  }

  /** The picture as a file of its own under [root], named as it was; null if it cannot be read or is no picture. */
  private fun copy(context: Context, root: File, uri: Uri, mimeType: String?): File? {
    var dir: File? = null
    return try {
      dir = File(root, UUID.randomUUID().toString())
      dir.mkdirs()
      val file = File(dir, PasteContent.fileName(displayName(context, uri), mimeType, System.currentTimeMillis()))
      context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeFile(file.path, bounds)
      if (bounds.outWidth > 0 && bounds.outHeight > 0) file else {
        dir.deleteRecursively()
        null
      }
    } catch (t: Throwable) {
      android.util.Log.w("Suslik", "paste: cannot read a picture: ${t.javaClass.simpleName}")
      dir?.deleteRecursively()
      null
    }
  }

  private fun typeOf(context: Context, uri: Uri): String? = try {
    context.contentResolver.getType(uri)
  } catch (t: Throwable) {
    null
  }

  private fun displayName(context: Context, uri: Uri): String? = try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
      if (it.moveToFirst()) it.getString(0) else null
    }
  } catch (t: Throwable) {
    null
  }

  private fun cleanOld(root: File) {
    val before = System.currentTimeMillis() - COPIES_KEEP_MS
    root.listFiles()?.forEach { if (it.lastModified() < before) it.deleteRecursively() }
  }
}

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
import me.jagajaga.suslik.core.PasteContent
import org.thunderdog.challegram.R
import org.thunderdog.challegram.U
import org.thunderdog.challegram.component.attach.MediaBottomFilesController
import org.thunderdog.challegram.core.Background
import org.thunderdog.challegram.core.Media
import org.thunderdog.challegram.data.InlineResult
import org.thunderdog.challegram.data.TD
import org.thunderdog.challegram.loader.ImageGalleryFile
import org.thunderdog.challegram.mediaview.MediaSpoilerSendDelegate
import org.thunderdog.challegram.mediaview.MediaViewController
import org.thunderdog.challegram.mediaview.data.MediaItem
import org.thunderdog.challegram.mediaview.data.MediaStack
import org.thunderdog.challegram.tool.Strings
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController
import java.io.File
import java.util.UUID

/**
 * Pictures and files put into the message field: Paste (the field's menu, a keyboard's clipboard panel, a hardware
 * keyboard), a keyboard's image, GIF or sticker (commitContent), a drop from another window. Pictures open Telegram X's
 * photo preview with the caption field, as a camera shot does; other files become the composer's attached files, as the
 * system pickers' do (ui/SusAttach). A clip with only text is not touched. What to do with a clip: sus PasteContent (JVM-tested).
 *
 * A picture is copied at once: a keyboard's or clipboard's permission on the URI ends with the clip or the keyboard's
 * next action, and the preview can stay open for a while. Copies live in the cache; a discarded one goes with the
 * preview, a sent one is kept by the engine under its gateway id.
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
    copyAndPreview(c!!, listOf(uri), mimeType, release)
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
      PasteContent.Kind.IMAGES -> {
        copyAndPreview(c, uris, null, null)
        true
      }
      PasteContent.Kind.FILES -> {
        attachFiles(c, uris)
        true
      }
    }
  }

  /** Into the composer as attached files: their rows, a caption in the field, and one message on Send. */
  @JvmStatic
  fun attachFiles(c: MessagesController, uris: Collection<Uri>) {
    val context = c.context()
    val tdlib = c.tdlib()
    Media.instance().post {
      val results = ArrayList<InlineResult<*>>(uris.size)
      for (uri in uris) {
        val info = TD.FileInfo()
        val path = if (uri.scheme == "file" && uri.path != null) uri.path!! else uri.toString()
        TD.createInputFile(path, null, info)
        results.add(MediaBottomFilesController.createItem(context, tdlib, path, R.drawable.baseline_insert_drive_file_24, info.title, Strings.buildSize(info.knownSize)))
      }
      UI.post {
        if (!c.isDestroyed) c.setFilesToAttach(results, false)
      }
    }
  }

  /** Pictures picked in the system photo picker (ui/SusAttach): copied, then the photo preview with its caption. */
  internal fun previewPictures(c: MessagesController, uris: List<Uri>) = copyAndPreview(c, uris, null, null)

  private fun copyAndPreview(c: MessagesController, uris: List<Uri>, mimeType: String?, release: Runnable?) {
    val context = c.context()
    Background.instance().post {
      val root = File(context.cacheDir, "pasted")
      cleanOld(root)
      val copies = ArrayList<File>()
      var unreadable = false
      for (uri in uris) {
        val copy = copy(context, root, uri, mimeType)
        if (copy != null) copies.add(copy) else unreadable = true
      }
      try {
        release?.run()
      } catch (t: Throwable) {
        // Already gone.
      }
      UI.post {
        if (unreadable) UI.showToast("Could not read the pasted picture", Toast.LENGTH_SHORT)
        if (copies.isNotEmpty() && !c.isDestroyed) preview(c, copies)
      }
    }
  }

  /** The picture as a file of its own under [root], named as it was; null if it cannot be read or is no picture. */
  private fun copy(context: Context, root: File, uri: Uri, mimeType: String?): File? {
    return try {
      val type = typeOf(context, uri) ?: mimeType
      val dir = File(root, UUID.randomUUID().toString())
      dir.mkdirs()
      val file = File(dir, PasteContent.fileName(displayName(context, uri), type, System.currentTimeMillis()))
      context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeFile(file.path, bounds)
      if (bounds.outWidth > 0 && bounds.outHeight > 0) file else {
        dir.deleteRecursively()
        null
      }
    } catch (t: Throwable) {
      android.util.Log.w("Suslik", "paste: cannot read a picture: ${t.javaClass.simpleName}")
      null
    }
  }

  private fun preview(c: MessagesController, copies: List<File>) {
    val gallery = arrayOfNulls<ImageGalleryFile>(copies.size)
    var left = copies.size
    copies.forEachIndexed { i, file ->
      U.toGalleryFile(file, false) { made ->
        gallery[i] = made
        if (--left == 0) {
          val files = gallery.filterNotNull()
          if (files.isNotEmpty() && !c.isDestroyed) open(c, files)
        }
      }
    }
  }

  private fun open(c: MessagesController, files: List<ImageGalleryFile>) {
    val context = c.context()
    val tdlib = c.tdlib()
    val stack = MediaStack(context, tdlib)
    stack.set(0, files.map { MediaItem(context, tdlib, it) })
    val delegate = object : MediaSpoilerSendDelegate() {
      override fun sendSelectedItems(view: View, images: ArrayList<org.thunderdog.challegram.loader.ImageFile>, options: org.drinkless.tdlib.TdApi.MessageSendOptions, disableMarkdown: Boolean, asFiles: Boolean, showCaptionAboveMedia: Boolean, hasSpoiler: Boolean): Boolean {
        c.sendPhotosAndVideosCompressed(files.toTypedArray(), true, options, disableMarkdown, asFiles, showCaptionAboveMedia, hasSpoiler)
        return true
      }
    }
    val preview = MediaViewController(context, tdlib)
    preview.setArguments(
      MediaViewController.Args.fromGallery(c, null, null, delegate, stack, c.areScheduledOnly())
        .setReceiverChatId(c.chatId)
        .setFlag(MediaViewController.Args.FLAG_DELETE_FILE_ON_EXIT)
    )
    // A keyboard's picture comes with the keyboard up, which would cover the preview and its Send.
    c.suslikInputView()?.let { org.thunderdog.challegram.tool.Keyboard.hide(it) }
    preview.open()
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

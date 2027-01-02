/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.Drawing
import me.jagajaga.suslik.core.PlainReason
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.loader.ImageGalleryFile
import org.thunderdog.challegram.mediaview.MediaViewController
import org.thunderdog.challegram.mediaview.data.MediaItem
import org.thunderdog.challegram.mediaview.data.MediaStack
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.util.text.Text
import java.io.File
import java.util.concurrent.Executors

/**
 * What a drawing in an answer does when it is touched: a link in it opens, a tap anywhere else shows the drawing alone in
 * the app's own picture viewer (pinch to zoom), a long press offers its words and the picture.
 */
// feature: chat.drawings
object DrawingActions {
  private val main = Handler(Looper.getMainLooper())
  private val worker = Executors.newSingleThreadExecutor()
  private var busy = false

  private fun rootOf(view: View): ViewController<*>? = ViewController.findRoot(view) ?: UI.getContext(view.context).navigation().currentStackItem

  @JvmStatic fun tap(view: View, block: DrawingBlock, link: String?, textColor: Int, callback: Text.ClickCallback?) {
    val c = rootOf(view) ?: return
    if (link != null) c.tdlib().ui().openUrl(c, link, null) else open(c, block, textColor)
  }

  @JvmStatic fun hold(view: View, block: DrawingBlock, textColor: Int): Boolean {
    val c = rootOf(view) ?: return false
    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    val words = block.drawing.words()
    val some = words.isNotEmpty()
    c.showOptions(
      block.drawing.title.ifEmpty { null },
      (if (some) intArrayOf(R.id.btn_copyText, R.id.btn_suslikSelectText) else intArrayOf()) + intArrayOf(R.id.btn_copyPicture, R.id.btn_saveToGallery, R.id.btn_suslikShare),
      (if (some) arrayOf("Copy text", SusStrings.get(SusStrings.SELECT_TEXT)) else arrayOf()) + arrayOf("Copy picture", "Save picture", SusStrings.get(SusStrings.SHARE)), null,
      (if (some) intArrayOf(R.drawable.baseline_content_copy_24, R.drawable.baseline_format_text_24) else intArrayOf()) + intArrayOf(R.drawable.baseline_content_copy_24, R.drawable.baseline_image_24, R.drawable.baseline_share_24)
    ) { _, id ->
      if (id == R.id.btn_copyText) UI.copyText(words, R.string.CopiedText)
      else if (id == R.id.btn_suslikSelectText) SusTextController.open(c, TdApi.FormattedText(words, arrayOf()))
      else picture(c, block, textColor) { file, _, _ ->
        when (id) {
          R.id.btn_copyPicture -> SusShare.copyPicture(c, file)
          R.id.btn_saveToGallery -> SusShare.savePicture(c, file)
          else -> SusShare.shareWritten(c, listOf(file), "image/png")
        }
      }
      true
    }
    return true
  }

  private fun open(c: ViewController<*>, block: DrawingBlock, textColor: Int) {
    picture(c, block, textColor) { file, w, h ->
      if (!c.isFocused) return@picture
      val image = ImageGalleryFile(file.path.hashCode().toLong(), file.absolutePath, file.lastModified(), w, h, 0, false)
      val stack = MediaStack(c.context(), c.tdlib())
      stack.set(0, arrayListOf(MediaItem(c.context(), c.tdlib(), image)))
      MediaViewController.openWithStack(c, stack, null, null, true)
    }
  }

  /** Painted and written off the main thread; [done] on it, unless [c] has gone meanwhile. */
  private fun picture(c: ViewController<*>, block: DrawingBlock, textColor: Int, done: (File, Int, Int) -> Unit) {
    if (busy) return
    busy = true
    val dir = File(c.context().cacheDir, "drawings")
    worker.execute {
      val made = runCatching {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.deleteRecursively() }
        val own = File(dir, System.currentTimeMillis().toString()).apply { mkdirs() } // the viewer keeps pictures by their path
        val file = File(own, fileName(block.drawing))
        val bitmap = block.bitmap(textColor)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        Triple(file, size.outWidth, size.outHeight)
      }
      main.post {
        busy = false
        if (c.isDestroyed) return@post
        made.onSuccess { done(it.first, it.second, it.third) }.onFailure { UI.showToast(PlainReason.of(it), Toast.LENGTH_LONG) }
      }
    }
  }

  internal fun fileName(d: Drawing): String {
    val name = d.title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().trimStart('.').take(60).trim()
    return name.ifEmpty { "Picture" } + ".png"
  }
}

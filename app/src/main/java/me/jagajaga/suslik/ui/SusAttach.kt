/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import me.jagajaga.suslik.core.AttachChoices
import me.vkryl.core.lambda.RunnableData
import org.thunderdog.challegram.BaseActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.tool.Intents
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.MessagesController

/**
 * The composer's "+": Telegram X's option sheet (the one the composer's Tools use) with the two system pickers, sus
 * AttachChoices. No attach sheet, no gallery grid, no storage permission.
 *
 * - Media: Android's photo picker (`ActivityResultContracts.PickMultipleVisualMedia`, `MediaStore.ACTION_PICK_IMAGES`;
 *   with Google Photos it shows cloud photos too). androidx falls back to Google Play services' backport (the manifest's
 *   `photopicker_activity` module dependency) and then to the document picker. Pictures and videos, up to one message.
 * - Files: the Storage Access Framework (`ACTION_OPEN_DOCUMENT`), several files of any type.
 *
 * Picks are read through the ContentResolver, never as paths (name and size from OpenableColumns, TD.createInputFile):
 * pictures are copied at once and open Telegram X's photo preview with the caption (ui/SusPaste); anything else becomes
 * the composer's file rows, read by Telegram X's file generation when sent.
 */
// feature: chat.attach
object SusAttach {
  private const val REQUEST_MEDIA = 0x5A71

  @JvmStatic
  fun open(c: MessagesController) {
    if (!SusPaste.canAttach(c)) return
    val choices = AttachChoices.offered()
    val ids = choices.map { if (it == AttachChoices.Choice.MEDIA) R.id.btn_suslikAttachMedia else R.id.btn_suslikAttachFiles }
    val titles = choices.map { if (it == AttachChoices.Choice.MEDIA) "Media" else "Files" }
    val icons = choices.map { if (it == AttachChoices.Choice.MEDIA) R.drawable.baseline_image_24 else R.drawable.baseline_insert_drive_file_24 }
    c.showOptions(null, ids.toIntArray(), titles.toTypedArray(), null, icons.toIntArray()) { _, id ->
      when (id) {
        R.id.btn_suslikAttachMedia -> pickMedia(c)
        R.id.btn_suslikAttachFiles -> pickFiles(c)
      }
      true
    }
  }

  /** The system photo picker; pictures to the preview, the rest (videos) to the file rows. */
  @JvmStatic
  fun pickMedia(c: MessagesController) {
    val activity = c.context()
    val contract = ActivityResultContracts.PickMultipleVisualMedia(AttachChoices.MAX_MEDIA)
    val type = if (AttachChoices.MEDIA_WITH_VIDEOS) ActivityResultContracts.PickVisualMedia.ImageAndVideo else ActivityResultContracts.PickVisualMedia.ImageOnly
    val intent = try {
      contract.createIntent(activity, PickVisualMediaRequest.Builder().setMediaType(type).build())
    } catch (t: Throwable) {
      android.util.Log.w("Suslik", "attach: no photo picker: ${t.javaClass.simpleName}")
      UI.showToast(R.string.NoFilePicker, Toast.LENGTH_SHORT)
      return
    }
    activity.putActivityResultHandler(REQUEST_MEDIA) { _, resultCode, data ->
      val uris = contract.parseResult(resultCode, data)
      android.util.Log.i("Suslik", "attach: the photo picker gave ${uris.size}")
      if (uris.isNotEmpty() && !c.isDestroyed) whenResumed(activity) { if (!c.isDestroyed) attachPicked(c, uris) }
    }
    start(activity, intent, REQUEST_MEDIA)
  }

  /** The system document picker, several files at once. */
  @JvmStatic
  fun pickFiles(c: MessagesController) {
    openFiles(c.context(), null) { uris: Set<Uri> ->
      android.util.Log.i("Suslik", "attach: the file picker gave ${uris.size}")
      if (!c.isDestroyed) SusPaste.attachFiles(c, uris)
    }
  }

  /**
   * The system's file picker (`ACTION_OPEN_DOCUMENT`), several files of any kind at once (long-press to select).
   * [initialUri]: where it opens (null: where the system likes). Also used outside the composer (a Timeline export).
   */
  @JvmStatic
  fun openFiles(activity: BaseActivity, initialUri: Uri?, callback: RunnableData<Set<Uri>>) {
    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
      .addCategory(Intent.CATEGORY_OPENABLE)
      .setType("*/*")
      .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
      .putExtra("android.content.extra.SHOW_ADVANCED", true)
    if (initialUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      intent.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, initialUri)
    }
    activity.putActivityResultHandler(Intents.ACTIVITY_RESULT_FILES) { _, resultCode, data ->
      if (resultCode != Activity.RESULT_OK || data == null) return@putActivityResultHandler
      // The order picked (ClipData keeps it), once each.
      val uris = LinkedHashSet<Uri>()
      data.data?.let { uris.add(it) }
      val clip = data.clipData
      if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
      if (uris.isNotEmpty()) callback.runWithData(uris)
    }
    start(activity, intent, Intents.ACTIVITY_RESULT_FILES)
  }

  private fun start(activity: BaseActivity, intent: Intent, request: Int) {
    try {
      activity.startActivityForResult(intent, request)
    } catch (e: ActivityNotFoundException) {
      activity.putActivityResultHandler(request, null)
      UI.showToast(R.string.NoFilePicker, Toast.LENGTH_SHORT)
    }
  }

  /** Keeps the one listener alive: the activity holds its state listeners weakly. */
  private var waiting: BaseActivity.SimpleStateListener? = null

  /**
   * [action] once the activity is in front again. A picker's result comes before the activity resumes, and Telegram X's
   * photo preview opened then stayed at the first frame of its opening animation (an empty preview over the chat).
   */
  private fun whenResumed(activity: BaseActivity, action: () -> Unit) {
    if (activity.activityState == UI.State.RESUMED) {
      action()
      return
    }
    val listener = object : BaseActivity.SimpleStateListener {
      override fun onActivityStateChanged(a: BaseActivity, newState: Int, prevState: Int) {
        if (newState != UI.State.RESUMED) return
        a.removeSimpleStateListener(this)
        if (waiting === this) waiting = null
        UI.post { action() }
      }
    }
    waiting = listener
    activity.addSimpleStateListener(listener)
  }

  /** Picked media: by their types, the photo preview or the file rows (one message either way). */
  private fun attachPicked(c: MessagesController, uris: List<Uri>) {
    val resolver = c.context().contentResolver
    val types = uris.map { uri -> try { resolver.getType(uri) } catch (t: Throwable) { null } }
    when (AttachChoices.route(types)) {
      AttachChoices.Route.PREVIEW -> SusPaste.previewPictures(c, uris)
      AttachChoices.Route.FILES -> SusPaste.attachFiles(c, uris)
      AttachChoices.Route.NOTHING -> Unit
    }
  }
}

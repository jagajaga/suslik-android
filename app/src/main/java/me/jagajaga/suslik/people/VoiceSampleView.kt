/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import me.jagajaga.suslik.ui.glass.Expressive
import android.content.Context
import android.graphics.Canvas
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.view.View
import android.widget.Toast
import me.jagajaga.suslik.core.SampleFiles
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.chat.Waveform
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Drawables
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI

/**
 * A person's voice sample, drawn like a Telegram X voice message: the file-coloured play circle and the
 * voice waveform, with "Sample · 9 clips from 2 meetings" under it. Tap plays the sample: fetched with the app's own
 * client and sign-in into a file first ([SampleFiles]), which the player and the waveform read; a failure says why.
 * With a [title] (one sample of the voice section: the meeting's name above the waveform) and a row action, the
 * circle plays and the rest of the row opens the sample's actions (long press too).
 */
class VoiceSampleView(context: Context) : View(context) {
  private val waveform = Waveform(null, Waveform.MODE_RECT, false)
  private var caption = ""
  private var source: (() -> Pair<String, Map<String, String>>?)? = null
  private var player: MediaPlayer? = null
  private var playing = false
  /** The player is prepared: only then may its position and duration be read (before, MediaPlayer reports error -38
   *  and stops: the "Can't play the sample" of a sample still loading). */
  private var prepared = false

  private var boundKey: String? = null
  private var title: String? = null
  private var onRow: (() -> Unit)? = null
  private var downX = 0f
  /** False for a sample without audio (a Telegram voice note): a grey microphone instead of the play button. */
  private var playable = true

  fun setPlayable(playable: Boolean) {
    if (this.playable != playable) {
      this.playable = playable
      invalidate()
    }
  }

  /** A sample row: [title] above the waveform, [onRow] for taps beside the play circle; null for the voice's own sample. */
  fun setRow(title: String?, onRow: (() -> Unit)?) {
    this.title = title
    this.onRow = onRow
    isLongClickable = onRow != null
    requestLayout()
    invalidate()
  }

  companion object {
    /** The row with the sound and its caption, and the one with a title over them. */
    const val HEIGHT = 50f
    const val HEIGHT_TITLED = 68f
  }

  private val rowHeight get() = Screen.dp(if (title != null) HEIGHT_TITLED else HEIGHT)
  private val centerY get() = Screen.dp((if (title != null) HEIGHT_TITLED else HEIGHT) / 2f)

  fun bind(voiceId: String, caption: String, source: () -> Pair<String, Map<String, String>>?) {
    if (this.caption != caption) this.caption = caption
    this.source = source
    if (boundKey != voiceId) {
      boundKey = voiceId
      // The clip's real loudness once decoded (VoiceLevels); a neutral shape until then and in the demo (no audio).
      waveform.setData(VoiceLevels.cached(voiceId) ?: People.waveform(voiceId))
      waveform.setExpand(1f)
      if (VoiceLevels.cached(voiceId) == null) source()?.let { (url, headers) ->
        SampleFiles.get(sampleDir(), url, headers, { UI.post(it) }, { got ->
          if (got.ok() && boundKey == voiceId) VoiceLevels.load(voiceId, got.file) { levels ->
            if (boundKey == voiceId) {
              waveform.setData(levels)
              waveform.setExpand(1f)
              requestLayout()
              invalidate()
            }
          }
        })
      }
    }
    requestLayout()
    invalidate()
  }

  init {
    setOnClickListener { if (onRow != null && (!playable || downX > textLeft - Screen.dp(8f))) onRow?.invoke() else toggle() }
    setOnLongClickListener { onRow?.let { it(); true } ?: false }
  }

  override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
    if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) downX = event.x
    return super.onTouchEvent(event)
  }

  private val radius get() = Screen.dp(Expressive.ICON / 2f)
  private val textLeft get() = Screen.dp(Expressive.TEXT_START)

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(rowHeight, MeasureSpec.EXACTLY))
    waveform.layout(minOf(measuredWidth - textLeft - Screen.dp(16f), Screen.dp(250f)))
  }

  override fun onDraw(c: Canvas) {
    val cx = Screen.dp(Expressive.ROW_PAD) + radius
    val cy = centerY
    c.drawCircle(cx.toFloat(), cy.toFloat(), radius.toFloat(), Paints.fillingPaint(Theme.getColor(if (playable) ColorId.file else ColorId.avatarInactive)))
    val shrink = c.save()
    c.scale(.72f, .72f, cx.toFloat(), cy.toFloat())
    val icon = Drawables.get(resources, if (!playable) R.drawable.baseline_mic_24 else if (playing) R.drawable.baseline_pause_36_white else R.drawable.baseline_play_arrow_36_white)
    Drawables.draw(c, icon, cx - icon.minimumWidth / 2f, cy - icon.minimumHeight / 2f, Paints.getPorterDuffPaint(Theme.getColor(ColorId.fileContent)))
    c.restoreToCount(shrink)
    val p = player
    val progress = if (p != null && playing && prepared) runCatching { p.currentPosition.toFloat() / p.duration.coerceAtLeast(1) }.getOrDefault(0f) else 0f
    val t = title
    if (t != null) {
      val paint = Paints.getMediumTextPaint(15f, Theme.getColor(ColorId.text), false)
      c.drawText(ellipsize(t, paint), textLeft.toFloat(), Screen.dp(21f).toFloat(), paint)
      waveform.draw(c, progress.coerceIn(0f, 1f), textLeft, Screen.dp(30f))
      c.drawText(ellipsize(caption, Paints.getRegularTextPaint(13f, Theme.getColor(ColorId.textLight))), textLeft.toFloat(), Screen.dp(59f).toFloat(),
        Paints.getRegularTextPaint(13f, Theme.getColor(ColorId.textLight)))
    } else {
      waveform.draw(c, progress.coerceIn(0f, 1f), textLeft, Screen.dp(10f))
      c.drawText(ellipsize(caption, Paints.getRegularTextPaint(13f, Theme.getColor(ColorId.textLight))), textLeft.toFloat(), Screen.dp(40f).toFloat(),
        Paints.getRegularTextPaint(13f, Theme.getColor(ColorId.textLight)))
    }
    if (playing) postInvalidateOnAnimation()
  }

  private fun ellipsize(text: String, paint: android.graphics.Paint): String =
    android.text.TextUtils.ellipsize(text, android.text.TextPaint(paint), (measuredWidth - textLeft - Screen.dp(16f)).toFloat().coerceAtLeast(0f),
      android.text.TextUtils.TruncateAt.END).toString()

  /** Plays or pauses the sample. */
  fun play() = toggle()

  private fun toggle() {
    val p = player
    if (p != null) {
      // Still preparing: no pause()/start() yet (error -38); the prepared listener starts it only while playing.
      if (prepared) { if (playing) p.pause() else p.start() }
      playing = !playing
      invalidate()
      return
    }
    if (playing) { // a tap while the file is still on its way: don't start it when it arrives
      playing = false
      invalidate()
      return
    }
    val (url, headers) = source?.invoke() ?: run {
      UI.showToast("The demo has no audio", Toast.LENGTH_SHORT)
      return
    }
    playing = true // the pause sign at once; the sound starts once the file is in
    invalidate()
    val asked = boundKey
    SampleFiles.get(sampleDir(), url, headers, { UI.post(it) }) { got ->
      if (!playing || player != null || boundKey != asked) return@get // paused, released or rebound meanwhile
      if (got.ok()) start(got.file) else fail(got.reason)
    }
  }

  /** Plays the fetched [file]. */
  private fun start(file: java.io.File) {
    val mp = MediaPlayer()
    player = mp
    runCatching {
      mp.setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).setUsage(AudioAttributes.USAGE_MEDIA).build())
      mp.setDataSource(file.path)
      mp.setOnPreparedListener {
        prepared = true
        if (playing) it.start()
        android.util.Log.i("Suslik", "sample playing: ${file.length()} bytes")
        invalidate()
      }
      mp.setOnCompletionListener { release() }
      mp.setOnErrorListener { _, what, extra ->
        fail(SampleFiles.playerReason(what, extra))
        true
      }
      mp.prepareAsync()
    }.onFailure { fail("the phone could not open the audio file") }
  }

  private fun fail(reason: String) {
    android.util.Log.w("Suslik", "sample: $reason")
    UI.showToast(SampleFiles.message(reason), Toast.LENGTH_LONG)
    release()
  }

  private fun sampleDir() = java.io.File(context.cacheDir, "voice-samples")

  fun release() {
    player?.let { runCatching { it.release() } }
    player = null
    prepared = false
    playing = false
    invalidate()
  }

  override fun onDetachedFromWindow() {
    super.onDetachedFromWindow()
    release()
  }
}

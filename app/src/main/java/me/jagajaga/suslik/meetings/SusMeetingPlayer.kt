/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.thunderdog.challegram.tool.UI

/**
 * Plays a recording (or a voice sample) from the gateway with this device's session: play/pause, seek, speed.
 * One per screen; [listener] hears position changes ~5 times a second while playing. In the demo there is no audio:
 * the position just runs, so the screens behave the same.
 */
class SusMeetingPlayer(private val context: Context, private val path: String, length: Double, private val demoStart: Double = 0.0) {
  /** Seconds; the file's own length once it is known. */
  var length: Double = length
    private set

  fun interface Listener {
    fun onState(playing: Boolean, position: Double)
  }

  var listener: Listener? = null
  var position: Double = demoStart
    private set
  var playing = false
    private set
  var speed = 1f
    private set

  private var player: MediaPlayer? = null
  private var prepared = false
  private var pendingSeek: Double? = null
  private val handler = Handler(Looper.getMainLooper())
  private var lastTick = 0L

  private val tick = object : Runnable {
    override fun run() {
      if (!playing) return
      val p = player
      if (p != null && prepared) {
        position = p.currentPosition / 1000.0
      } else if (p == null) {
        val now = System.currentTimeMillis()
        position = (position + (now - lastTick) / 1000.0 * speed).coerceAtMost(length)
        lastTick = now
        if (position >= length) playing = false
      }
      listener?.onState(playing, position)
      if (playing) handler.postDelayed(this, 200)
    }
  }

  private fun ensurePlayer(): MediaPlayer? {
    player?.let { return it }
    val src = MeetingData.media(path) ?: return null
    val p = MediaPlayer()
    p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
    try {
      p.setDataSource(context, Uri.parse(src.first), src.second)
    } catch (t: Throwable) {
      p.release()
      UI.showToast(me.jagajaga.suslik.core.PlainReason.of(t), Toast.LENGTH_SHORT)
      return null
    }
    p.setOnPreparedListener {
      prepared = true
      if (it.duration > 0) length = it.duration / 1000.0
      applySpeed()
      pendingSeek?.let { s -> it.seekTo((s * 1000).toInt()) }
      pendingSeek = null
      if (playing) it.start()
    }
    p.setOnCompletionListener {
      playing = false
      position = 0.0
      listener?.onState(false, position)
    }
    p.setOnErrorListener { _, what, extra ->
      playing = false
      UI.showToast("Can't play the recording ($what/$extra)", Toast.LENGTH_SHORT)
      listener?.onState(false, position)
      true
    }
    player = p
    p.prepareAsync()
    return p
  }

  private fun demo(): Boolean = MeetingData.media(path) == null

  fun play() {
    playing = true
    lastTick = System.currentTimeMillis()
    if (!demo()) {
      val p = ensurePlayer()
      if (p != null && prepared) {
        applySpeed()
        p.start()
      } else if (p == null) {
        playing = false
      }
    }
    listener?.onState(playing, position)
    handler.removeCallbacks(tick)
    handler.post(tick)
  }

  fun pause() {
    playing = false
    player?.takeIf { prepared && it.isPlaying }?.pause()
    listener?.onState(false, position)
  }

  fun toggle() = if (playing) pause() else play()

  /** Jumps there and plays. */
  fun playFrom(seconds: Double) {
    position = seconds.coerceIn(0.0, length)
    val p = player
    if (p != null && prepared) p.seekTo((position * 1000).toInt()) else pendingSeek = position
    play()
  }

  fun seek(seconds: Double) {
    position = seconds.coerceIn(0.0, length)
    val p = player
    if (p != null && prepared) p.seekTo((position * 1000).toInt()) else pendingSeek = position
    listener?.onState(playing, position)
  }

  /** 1× → 1.5× → 2× → 1×. */
  fun nextSpeed(): Float {
    speed = when (speed) { 1f -> 1.5f; 1.5f -> 2f; else -> 1f }
    applySpeed()
    listener?.onState(playing, position)
    return speed
  }

  private fun applySpeed() {
    val p = player ?: return
    if (!prepared) return
    runCatching {
      val wasPlaying = p.isPlaying
      p.playbackParams = p.playbackParams.setSpeed(speed)
      if (!wasPlaying && !playing) p.pause()
    }
  }

  fun release() {
    playing = false
    handler.removeCallbacks(tick)
    player?.release()
    player = null
    prepared = false
  }
}

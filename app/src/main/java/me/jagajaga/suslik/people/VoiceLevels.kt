/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.LruCache
import org.thunderdog.challegram.tool.UI
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.sqrt

/**
 * A voice sample's real waveform: the clip is decoded on the phone and its loudness (RMS) taken in [BARS] bars, scaled
 * to Telegram X's voice-note levels (0..31, one per byte, as Waveform takes them). Kept in memory per sample.
 */
object VoiceLevels {
  const val BARS = 100
  private val cache = LruCache<String, ByteArray>(64)
  private val pending = HashMap<String, MutableList<(ByteArray) -> Unit>>()
  private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "Suslik waveform").apply { isDaemon = true } }

  fun cached(key: String): ByteArray? = cache.get(key)

  /** [done] on the main thread with the levels; nothing when the clip can't be decoded (the caller keeps its shape). */
  fun load(key: String, file: java.io.File, done: (ByteArray) -> Unit) {
    cache.get(key)?.let { done(it); return }
    synchronized(pending) {
      pending[key]?.let { it += done; return }
      pending[key] = mutableListOf(done)
    }
    worker.execute {
      val levels = runCatching { decode(file) }.onFailure { android.util.Log.w("Suslik", "waveform: $key", it) }.getOrNull()
      val waiting = synchronized(pending) { pending.remove(key) } ?: return@execute
      if (levels != null) {
        cache.put(key, levels)
        UI.post { waiting.forEach { it(levels) } }
      }
    }
  }

  /** The sample's file, fetched with the app's own client ([SampleFiles]): never a URL handed to the platform. */
  private fun decode(file: java.io.File): ByteArray {
    val ex = MediaExtractor()
    try {
      ex.setDataSource(file.path)
      val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
      val format = ex.getTrackFormat(track)
      ex.selectTrack(track)
      val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
      val energy = ArrayList<Double>()
      try {
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var idle = 0
        while (!outputDone && idle < 500) {
          if (!inputDone) {
            val i = codec.dequeueInputBuffer(10_000)
            if (i >= 0) {
              val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
              if (n < 0) {
                codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                inputDone = true
              } else {
                codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                ex.advance()
              }
            }
          }
          val o = codec.dequeueOutputBuffer(info, 10_000)
          if (o >= 0) {
            idle = 0
            val pcm = codec.getOutputBuffer(o)!!
            pcm.position(info.offset)
            pcm.limit(info.offset + info.size)
            val shorts = pcm.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            // ~20 ms windows, so short clips still have enough points for every bar.
            val window = 960
            while (shorts.hasRemaining()) {
              var sum = 0.0
              var count = 0
              while (shorts.hasRemaining() && count < window) {
                val v = shorts.get().toDouble()
                sum += v * v
                count++
              }
              if (count > 0) energy += sqrt(sum / count)
            }
            codec.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
          } else {
            idle++
          }
        }
      } finally {
        runCatching { codec.stop() }
        codec.release()
      }
      return loudnessLevels(energy, BARS)
    } finally {
      ex.release()
    }
  }
}

/** Loudness points to [bars] levels 1..31 (the loudest bar is full height, silence keeps a sliver like Telegram). */
fun loudnessLevels(energy: List<Double>, bars: Int): ByteArray {
  if (energy.isEmpty()) return ByteArray(bars) { 1 }
  val per = energy.size.toDouble() / bars
  val raw = DoubleArray(bars) { b ->
    val from = (b * per).toInt().coerceAtMost(energy.size - 1)
    val to = ((b + 1) * per).toInt().coerceIn(from + 1, energy.size)
    var s = 0.0
    for (k in from until to) s += energy[k]
    s / (to - from)
  }
  val max = raw.maxOrNull()?.takeIf { it > 0 } ?: 1.0
  return ByteArray(bars) { (raw[it] / max * 31).toInt().coerceIn(1, 31).toByte() }
}

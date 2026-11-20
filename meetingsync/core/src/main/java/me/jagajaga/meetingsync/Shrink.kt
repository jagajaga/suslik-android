// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Optional (Settings, off by default): send a recording as AAC-LC 48 kbps mono 16 kHz in .m4a instead of the original,
 * about 5x smaller. Measured on two meeting recordings (about 40 and 15 min), against the original: speaker-embedding
 * cosine 0.989 / 0.989 per segment (min 0.974 / 0.959), the same identification errors, and the same voice-bank decisions
 * for every speaker (one extra merge of two clusters of one person). The original stays on the phone, untouched.
 */
object Shrink {
    const val RATE = 16_000
    const val BITRATE = 48_000
    const val LABEL = "Shrink recordings on slow connections (AAC 48 kbps, ~5× smaller)"

    /** Where the shrunk copy of the recording with checksum [sha256] is kept until it is uploaded. */
    fun cacheFile(context: Context, sha256: String): File = File(File(context.cacheDir, "shrunk").apply { mkdirs() }, "$sha256.m4a")

    /** Encodes [uri] into [out] (written to a temp file first, so [out] only ever holds a finished encoding). */
    fun encode(context: Context, uri: Uri, out: File) {
        val tmp = File(out.path + ".tmp")
        val ex = MediaExtractor()
        var dec: MediaCodec? = null
        var enc: MediaCodec? = null
        var mux: MediaMuxer? = null
        var muxStarted = false
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("no audio track")
            ex.selectTrack(track)
            val inFormat = ex.getTrackFormat(track)
            dec = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME)!!).apply {
                configure(inFormat, null, null, 0)
                start()
            }
            val encFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
            }
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            mux = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val info = MediaCodec.BufferInfo()
            var channels = inFormat.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, 1)
            var rate = inFormat.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, 44_100)
            var floatPcm = false
            var resampler = Resampler(rate, RATE)
            val pending = PcmQueue()
            var inputDone = false
            var decDone = false
            var encInputDone = false
            var encDone = false
            var queued = 0L
            var muxTrack = -1
            while (!encDone) {
                if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("stopped")
                if (!inputDone) {
                    val i = dec.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                if (!decDone) {
                    val o = dec.dequeueOutputBuffer(info, TIMEOUT_US)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = dec.outputFormat
                        channels = f.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, channels)
                        rate = f.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, rate)
                        floatPcm = f.getIntegerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_FLOAT
                        resampler = Resampler(rate, RATE)
                    } else if (o >= 0) {
                        val b = dec.getOutputBuffer(o)!!
                        b.position(info.offset)
                        b.limit(info.offset + info.size)
                        b.order(ByteOrder.nativeOrder())
                        val mono = if (floatPcm) {
                            val fb = b.asFloatBuffer()
                            val a = FloatArray(fb.remaining()).also { fb.get(it) }
                            Pcm.downmix(a, channels)
                        } else {
                            val sb = b.asShortBuffer()
                            val a = ShortArray(sb.remaining()).also { sb.get(it) }
                            Pcm.downmix(a, channels)
                        }
                        pending.add(resampler.process(mono))
                        dec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            pending.add(resampler.flush())
                            decDone = true
                        }
                    }
                }
                if (!encInputDone && (pending.size > 0 || decDone)) {
                    val i = enc.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val b = enc.getInputBuffer(i)!!
                        b.clear()
                        b.order(ByteOrder.nativeOrder())
                        val n = minOf(pending.size, b.capacity() / 2)
                        val sb = b.asShortBuffer()
                        sb.put(pending.take(n))
                        val last = decDone && pending.size == 0
                        enc.queueInputBuffer(i, 0, n * 2, queued * 1_000_000L / RATE,
                            if (last) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        queued += n
                        if (last) encInputDone = true
                    }
                }
                val o = enc.dequeueOutputBuffer(info, TIMEOUT_US)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    muxTrack = mux.addTrack(enc.outputFormat)
                    mux.start()
                    muxStarted = true
                } else if (o >= 0) {
                    val b = enc.getOutputBuffer(o)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && muxStarted) {
                        b.position(info.offset)
                        b.limit(info.offset + info.size)
                        mux.writeSampleData(muxTrack, b, info)
                    }
                    enc.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) encDone = true
                }
            }
            if (!muxStarted || queued == 0L) throw IOException("nothing to encode")
            mux.stop()
            muxStarted = false
            mux.release()
            mux = null
            if (!tmp.renameTo(out)) throw IOException("could not keep the shrunk file")
        } finally {
            runCatching { dec?.stop() }; runCatching { dec?.release() }
            runCatching { enc?.stop() }; runCatching { enc?.release() }
            if (muxStarted) runCatching { mux?.stop() }
            runCatching { mux?.release() }
            runCatching { ex.release() }
            tmp.delete()
        }
    }

    private const val TIMEOUT_US = 5_000L

    private fun MediaFormat.getIntegerOr(key: String, default: Int) = if (containsKey(key)) getInteger(key) else default
}

/**
 * Whether to send the original after all: when the server already holds part of the original (an upload begun
 * before shrinking was switched on), finishing it is cheaper than a new upload if what is left of it is no bigger
 * than the shrunk copy would be (~1/5 of the original).
 */
object ShrinkPlan {
    fun keepOriginal(size: Long, serverHas: Long?): Boolean = serverHas != null && serverHas > 0 && size - serverHas <= size / 5

    /**
     * Shrinking costs about a quarter of the recording's length on the phone (a 20-minute recording took 5 minutes),
     * and saves sending 4/5 of the file. With a recording of ~16 KB per second of audio that only pays when the link
     * carries less than about 50 KB/s: on a good link (the owner's: 6 MB/s) the original is up in seconds while the
     * shrink would hold the one-at-a-time queue for many minutes. So shrink only when the last measured upload speed,
     * from the past [FRESH_MS], was below [SLOW_BPS]; with no recent measurement send the original (its upload
     * measures the link, and a slow one makes the next recordings shrink).
     */
    const val SLOW_BPS = 64_000L
    const val FRESH_MS = 2 * 60 * 60_000L

    fun worthShrinking(lastSpeed: Long?, measuredAt: Long, now: Long): Boolean =
        lastSpeed != null && lastSpeed > 0 && now - measuredAt in 0..FRESH_MS && lastSpeed < SLOW_BPS

    /** "Voice 261025_153837.wav" -> "Voice 261025_153837.m4a" (the name the server files it under). */
    fun name(original: String): String = original.substringBeforeLast('.', original) + ".m4a"
}

/** Mono, 16-bit, from interleaved PCM. */
object Pcm {
    fun downmix(interleaved: ShortArray, channels: Int): FloatArray {
        val c = channels.coerceAtLeast(1)
        val out = FloatArray(interleaved.size / c)
        for (i in out.indices) {
            var s = 0f
            for (k in 0 until c) s += interleaved[i * c + k]
            out[i] = s / c / 32768f
        }
        return out
    }

    fun downmix(interleaved: FloatArray, channels: Int): FloatArray {
        val c = channels.coerceAtLeast(1)
        val out = FloatArray(interleaved.size / c)
        for (i in out.indices) {
            var s = 0f
            for (k in 0 until c) s += interleaved[i * c + k]
            out[i] = s / c
        }
        return out
    }

    fun toShort(x: Float): Short = (x.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
}

/** Encoder input waiting to be fed, as 16-bit samples. */
class PcmQueue {
    private var buf = ShortArray(1 shl 16)
    private var start = 0
    private var end = 0
    val size: Int get() = end - start

    fun add(samples: FloatArray) {
        if (end + samples.size > buf.size) {
            val live = size
            val bigger = if (live + samples.size > buf.size) ShortArray(maxOf(buf.size * 2, live + samples.size)) else buf
            System.arraycopy(buf, start, bigger, 0, live)
            buf = bigger
            start = 0
            end = live
        }
        for (x in samples) buf[end++] = Pcm.toShort(x)
    }

    fun take(n: Int): ShortArray {
        val out = buf.copyOfRange(start, start + n)
        start += n
        if (start == end) {
            start = 0
            end = 0
        }
        return out
    }
}

/**
 * Streaming sample-rate conversion for speech: a windowed-sinc low-pass at 0.45 x the output rate (no aliasing of
 * what is above the new Nyquist), evaluated only next to the output positions, with linear interpolation between.
 */
class Resampler(private val inRate: Int, private val outRate: Int, taps: Int = 63) {
    private val half = taps / 2
    private val h: FloatArray
    private val step = inRate.toDouble() / outRate
    private val bypass = inRate == outRate
    private var buf = FloatArray(half) // zeros before the first sample
    private var t = half.toDouble()

    init {
        val fc = 0.45 * minOf(inRate, outRate) / inRate // cycles per input sample
        val raw = DoubleArray(taps) { k ->
            val x = (k - half).toDouble()
            val sinc = if (x == 0.0) 2 * fc else sin(2 * PI * fc * x) / (PI * x)
            sinc * (0.5 - 0.5 * cos(2 * PI * k / (taps - 1)))
        }
        val sum = raw.sum()
        h = FloatArray(taps) { (raw[it] / sum).toFloat() }
    }

    private fun fir(i: Int): Float {
        var s = 0f
        val base = i - half
        for (k in h.indices) s += h[k] * buf[base + k]
        return s
    }

    fun process(input: FloatArray): FloatArray {
        if (bypass) return input
        buf += input
        val out = FloatArray(((buf.size - t) / step).toInt().coerceAtLeast(0) + 2)
        var n = 0
        while (true) {
            val i0 = floor(t).toInt()
            if (i0 + 1 + half >= buf.size || n == out.size) break
            val frac = (t - i0).toFloat()
            val a = fir(i0)
            val b = fir(i0 + 1)
            out[n++] = a + (b - a) * frac
            t += step
        }
        val drop = (floor(t).toInt() - half).coerceAtLeast(0)
        if (drop > 0) {
            buf = buf.copyOfRange(drop, buf.size)
            t -= drop
        }
        return if (n == out.size) out else out.copyOf(n)
    }

    /** The last samples (the filter's tail), at the end of the input. */
    fun flush(): FloatArray = if (bypass) FloatArray(0) else process(FloatArray(half + 1))
}

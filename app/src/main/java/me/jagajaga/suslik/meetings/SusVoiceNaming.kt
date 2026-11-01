/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import me.jagajaga.suslik.settings.tr
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.chat.Waveform
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.widget.BetterChatView
import org.thunderdog.challegram.widget.CircleButton
import org.thunderdog.challegram.widget.PopupLayout
import org.thunderdog.challegram.widget.ShadowView
import me.vkryl.android.widget.FrameLayoutFix
import kotlin.math.sqrt

/**
 * "Who is Speaker N?" (design 06): Telegram X's bottom popup over the transcript. Listen to the voice's sample
 * (with its real waveform), take a suggestion with its match, type someone else, say it's you, or skip it.
 * Answers go to meeting-sync's voice naming API; naming applies to every meeting with this voice.
 */
object SusVoiceNaming {
  fun show(owner: SusRecordingController, d: MeetingData.Detail, sp: MeetingData.Speaker, after: () -> Unit) {
    val ctx = owner.context()
    val tdlib = owner.tdlib()
    val popup = PopupLayout(ctx)
    popup.init(true)
    popup.setNeedRootInsets()

    val sample = SusMeetingPlayer(ctx, "/v1/recordings/${d.id}/speakers/${sp.speaker}/sample", 21.0, if (me.jagajaga.suslik.settings.SusDemo.isActive) 7.0 else 0.0)
    popup.setDismissListener { sample.release() }

    val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun text(size: Float, colorId: Int, medium: Boolean = false) = TextView(ctx).apply {
      setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
      typeface = if (medium) Fonts.getRobotoMedium() else Fonts.getRobotoRegular()
      setTextColor(Theme.getColor(colorId))
      owner.addThemeTextColorListener(this, colorId)
    }
    fun lp(l: Float, t: Float, r: Float, b: Float) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
      .apply { setMargins(Screen.dp(l), Screen.dp(t), Screen.dp(r), Screen.dp(b)) }

    val top = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    org.thunderdog.challegram.support.ViewSupport.setThemedBackground(top, ColorId.filling, owner)
    top.addView(text(18f, ColorId.text, true).apply { text = tr("Who is %s?", "Кто такой %s?").format(sp.label) }, lp(18f, 18f, 18f, 4f))
    val heard = text(14.5f, ColorId.textLight).apply { text = tr("Naming the voice applies everywhere.", "Имя голоса применится везде.") }
    top.addView(heard, lp(18f, 0f, 18f, 12f))

    // sample: play button, waveform, "0:07 of 0:21 · sample"
    val wave = SampleWave(ctx, sample)
    owner.addThemeInvalidateListener(wave)
    val play = CircleButton(ctx).apply {
      init(R.drawable.baseline_play_arrow_36_white, 0, 46f, 0f, ColorId.circleButtonRegular, ColorId.circleButtonRegularIcon, false)
      setOnClickListener { sample.toggle() }
    }
    owner.addThemeInvalidateListener(play)
    sample.listener = SusMeetingPlayer.Listener { playing, _ ->
      play.setIcon(if (playing) R.drawable.baseline_pause_36_white else R.drawable.baseline_play_arrow_36_white)
      wave.invalidate()
    }
    val sampleRow = FrameLayoutFix(ctx)
    sampleRow.addView(play, FrameLayoutFix.newParams(Screen.dp(46f), Screen.dp(46f), Gravity.LEFT or Gravity.CENTER_VERTICAL, Screen.dp(16f), 0, 0, 0))
    sampleRow.addView(wave, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(56f), Gravity.CENTER_VERTICAL, Screen.dp(16f + 46f + 12f), 0, Screen.dp(18f), 0))
    top.addView(sampleRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(64f)).apply { bottomMargin = Screen.dp(10f) })
    content.addView(top)

    val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    org.thunderdog.challegram.support.ViewSupport.setThemedBackground(list, ColorId.filling, owner)
    content.addView(View(ctx).also { org.thunderdog.challegram.support.ViewSupport.setThemedBackground(it, ColorId.background, owner) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(12f)))
    content.addView(list)

    fun answer(name: String, personId: String?) {
      popup.hideWindow(true)
      val body = JSONObject().put("name", name).apply { personId?.let { put("person_id", it) } }
      MeetingData.post("/v1/recordings/${d.id}/speakers/${sp.speaker}/name", body) { r, err ->
        if (r == null) UI.showToast(err ?: "?", Toast.LENGTH_LONG)
        else {
          UI.showToast(if (name == "me") tr("Marked as you", "Отмечено: это вы") else tr("Named %s", "Назван: %s").format(r.optString("name").ifBlank { name }), Toast.LENGTH_SHORT)
          after()
        }
      }
    }

    val suggestionsHeader = text(14f, ColorId.textNeutral, true).apply { text = tr("Suggestions", "Варианты") }
    val rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    list.addView(suggestionsHeader, lp(18f, 14f, 18f, 4f))
    list.addView(rows)
    suggestionsHeader.visibility = View.GONE

    // "Someone else…": Telegram X's settings row with a person icon
    val other = TextView(ctx).apply {
      setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
      typeface = Fonts.getRobotoRegular()
      setTextColor(Theme.getColor(ColorId.textNeutral))
      owner.addThemeTextColorListener(this, ColorId.textNeutral)
      text = tr("Someone else…", "Кто-то другой…")
      gravity = Gravity.CENTER_VERTICAL
      setPadding(Screen.dp(72f), 0, Screen.dp(16f), 0)
      setCompoundDrawablesRelative(null, null, null, null)
      RippleSupport.setSimpleWhiteBackground(this, owner)
      Views.setClickable(this)
      setOnClickListener {
        popup.hideWindow(true)
        owner.openInputAlert(tr("Who is %s?", "Кто такой %s?").format(sp.label), tr("Name", "Имя"), R.string.Done, R.string.Cancel, null, { _, result ->
          val name = result.trim()
          if (name.isEmpty()) false else { answer(name, null); true }
        }, true)
      }
    }
    val otherRow = FrameLayout(ctx)
    otherRow.addView(other, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(56f)))
    otherRow.addView(object : View(ctx) {
      override fun onDraw(c: Canvas) {
        val icon = org.thunderdog.challegram.tool.Drawables.get(resources, R.drawable.baseline_person_24)
        org.thunderdog.challegram.tool.Drawables.draw(c, icon, Screen.dp(18f).toFloat(), (height - icon.minimumHeight) / 2f,
          org.thunderdog.challegram.tool.Paints.getPorterDuffPaint(Theme.getColor(ColorId.icon)))
      }
    }.also { owner.addThemeInvalidateListener(it) }, FrameLayout.LayoutParams(Screen.dp(72f), Screen.dp(56f)))
    list.addView(otherRow)

    // buttons: IT'S ME, SKIP (meeting-sync has no "not a person" answer yet)
    val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.RIGHT }
    fun button(label: String, onClick: () -> Unit) = text(15f, ColorId.textNeutral, true).apply {
      text = label.uppercase()
      setPadding(Screen.dp(12f), Screen.dp(12f), Screen.dp(12f), Screen.dp(12f))
      RippleSupport.setTransparentSelector(this)
      Views.setClickable(this)
      setOnClickListener { onClick() }
    }
    buttons.addView(button(tr("It's me", "Это я")) { answer("me", null) })
    buttons.addView(button(tr("Skip", "Пропустить")) {
      popup.hideWindow(true)
      val voice = sp.voice ?: sp.person ?: return@button
      MeetingData.post("/v1/voices/$voice/skip", JSONObject()) { _, err -> if (err != null) UI.showToast(err, Toast.LENGTH_SHORT) }
    })
    list.addView(buttons, lp(6f, 4f, 6f, 10f))

    // suggestions + "heard in N meetings" from the voice
    val voice = sp.voice ?: sp.person
    if (voice != null) MeetingData.get("/v1/voices/$voice") { o, _ ->
      val v = o?.let { runCatching { MeetingData.parseVoice(it) }.getOrNull() } ?: return@get
      if (v.meetings > 1) heard.text = tr("Heard in %d meetings. Naming the voice applies everywhere.", "Слышен на %d встречах. Имя голоса применится везде.").format(v.meetings)
      val list3 = v.suggestions.take(3)
      suggestionsHeader.visibility = if (list3.isEmpty()) View.GONE else View.VISIBLE
      list3.forEachIndexed { i, s ->
        val row = BetterChatView(ctx, tdlib)
        row.setTitle(s.name)
        row.setSubtitle(listOfNotNull(s.score?.let { tr("%d%% match", "совпадение %d%%").format(Math.round(it * 100)) }, s.why).joinToString(" · "))
        row.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(SusTranscript.accent(s.name)),
          Letters(s.name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() })))
        Views.setClickable(row)
        RippleSupport.setSimpleWhiteBackground(row, owner)
        row.setOnClickListener { answer(s.name, s.personId) }
        row.attach()
        rows.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(72f)))
      }
    }

    val shadow = ShadowView(ctx).apply { setSimpleTopShadow(true) }
    owner.addThemeInvalidateListener(shadow)
    val root = FrameLayoutFix(ctx)
    root.addView(shadow, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(7f), Gravity.TOP))
    root.addView(content, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP, 0, Screen.dp(7f), 0, 0))
    root.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
    val height = Screen.dp(7f + 18f + 26f + 44f + 74f + 12f + 32f + 72f * 2 + 56f + 64f)
    popup.showSimplePopupView(root, height)
    loadWave(wave, d, sp)
  }

  /** The sample's real loudness, 100 bars (Telegram X's voice-note waveform format). */
  private fun loadWave(view: SampleWave, d: MeetingData.Detail, sp: MeetingData.Speaker) {
    val src = MeetingData.media("/v1/recordings/${d.id}/speakers/${sp.speaker}/sample")
    if (src == null) {
      // The demo has no audio: a fixed shape.
      val r = java.util.Random(sp.speaker * 7919L)
      view.setLevels(IntArray(100) { 6 + r.nextInt(20) })
      return
    }
    Thread {
      val levels = runCatching { decodeLevels(src.first, src.second, 100) }.getOrNull()
      if (levels != null) UI.post { view.setLevels(levels) }
    }.start()
  }

  private fun decodeLevels(url: String, headers: Map<String, String>, bars: Int): IntArray {
    val ex = MediaExtractor()
    ex.setDataSource(url, headers)
    val track = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
    val format = ex.getTrackFormat(track)
    ex.selectTrack(track)
    val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
    codec.configure(format, null, null, 0)
    codec.start()
    val energy = ArrayList<Double>()
    val info = MediaCodec.BufferInfo()
    var inputDone = false
    var outputDone = false
    while (!outputDone) {
      if (!inputDone) {
        val i = codec.dequeueInputBuffer(10_000)
        if (i >= 0) {
          val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
          if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
          else { codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
        }
      }
      val o = codec.dequeueOutputBuffer(info, 10_000)
      if (o >= 0) {
        val buf = codec.getOutputBuffer(o)!!.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        var sum = 0.0
        var count = 0
        while (buf.hasRemaining()) { val v = buf.get().toDouble(); sum += v * v; count++ }
        if (count > 0) energy.add(sqrt(sum / count))
        codec.releaseOutputBuffer(o, false)
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
      }
    }
    codec.stop(); codec.release(); ex.release()
    if (energy.isEmpty()) return IntArray(bars)
    val per = energy.size.toDouble() / bars
    val raw = DoubleArray(bars) { b -> val from = (b * per).toInt(); val to = ((b + 1) * per).toInt().coerceAtLeast(from + 1).coerceAtMost(energy.size); (from until to).map { energy[it] }.average() }
    val max = raw.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    return IntArray(bars) { (raw[it] / max * 31).toInt().coerceIn(0, 31) }
  }

  /** Packs 0..31 levels like Telegram's voice-note waveform (5 bits each). */
  fun pack(levels: IntArray): ByteArray {
    val out = ByteArray((levels.size * 5 + 7) / 8)
    levels.forEachIndexed { i, v ->
      val bit = i * 5
      val word = (v and 31) shl (bit % 8)
      out[bit / 8] = (out[bit / 8].toInt() or (word and 0xFF)).toByte()
      if (bit / 8 + 1 < out.size) out[bit / 8 + 1] = (out[bit / 8 + 1].toInt() or (word shr 8)).toByte()
    }
    return out
  }

  /** Telegram X's voice-note waveform with the sample's progress and "0:07 of 0:21 · sample" under it. */
  @SuppressLint("ViewConstructor")
  class SampleWave(context: Context, private val player: SusMeetingPlayer) : View(context) {
    private var wave: Waveform? = null
    private val paint = android.text.TextPaint(android.text.TextPaint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.getRobotoRegular(); textSize = Screen.dp(13f).toFloat() }

    fun setLevels(levels: IntArray) {
      wave = Waveform(pack(levels), Waveform.MODE_RECT, false)
      requestLayout()
      invalidate()
    }

    override fun onDraw(c: Canvas) {
      val w = wave
      if (w != null) {
        w.layout(width)
        val progress = if (player.length > 0) (player.position / player.length).toFloat().coerceIn(0f, 1f) else 0f
        w.draw(c, progress, 0, Screen.dp(18f))
      }
      paint.color = Theme.textDecentColor()
      val label = tr("%s of %s · sample", "%s из %s · образец").format(MeetingData.length(player.position), MeetingData.length(player.length))
      c.drawText(TextUtils.ellipsize(label, paint, width.toFloat(), TextUtils.TruncateAt.END).toString(), 0f, Screen.dp(50f).toFloat(), paint)
    }
  }
}

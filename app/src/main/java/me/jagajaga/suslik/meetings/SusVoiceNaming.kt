/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.graphics.Canvas
import android.content.Context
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

/**
 * "Who is Speaker N?" (design 06): Telegram X's bottom popup over the transcript. Listen to the voice's sample
 * (the same sample row as a person's page), take a suggestion with its match, type someone else, say it's you, or skip it.
 * Answers go to meeting-sync's voice naming API; naming applies to every meeting with this voice.
 */
object SusVoiceNaming {
  /** A speaker of a recording (transcript, recording's People tab). */
  fun show(owner: org.thunderdog.challegram.navigation.ViewController<*>, d: MeetingData.Detail, sp: MeetingData.Speaker, after: () -> Unit) =
    show(owner, sp.label, sp.voice ?: sp.person, "${d.id}:${sp.speaker}", { MeetingData.media("/v1/recordings/${d.id}/speakers/${sp.speaker}/sample") },
      "/v1/recordings/${d.id}/speakers/${sp.speaker}/name", after)

  /** A voice heard in several meetings (People → Voices to name). [sample] is where its clip streams from. */
  fun showVoice(owner: org.thunderdog.challegram.navigation.ViewController<*>, voiceId: String, label: String,
                sample: () -> Pair<String, Map<String, String>>?, after: () -> Unit) =
    show(owner, label, voiceId, "voice:$voiceId", sample, "/v1/voices/$voiceId/name", after)

  private fun show(owner: org.thunderdog.challegram.navigation.ViewController<*>, label: String, voiceOrNull: String?, sampleKey: String,
                   sampleSource: () -> Pair<String, Map<String, String>>?, namePath: String, after: () -> Unit) {
    val ctx = owner.context()
    val tdlib = owner.tdlib()
    val popup = PopupLayout(ctx)
    popup.init(true)
    popup.setNeedRootInsets()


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
    top.addView(text(18f, ColorId.text, true).apply { text = tr("Who is %s?", "Кто такой %s?").format(label) }, lp(18f, 18f, 18f, 4f))
    val heard = text(14.5f, ColorId.textLight).apply { text = tr("Naming the voice applies everywhere.", "Имя голоса применится везде.") }
    top.addView(heard, lp(18f, 0f, 18f, 12f))

    // The voice's sample: the same component as on a person's page (People).
    val sample = me.jagajaga.suslik.people.VoiceSampleView(ctx)
    sample.bind(sampleKey, tr("Sample · %s", "Образец · %s").format(label)) { sampleSource() }
    owner.addThemeInvalidateListener(sample)
    popup.setDismissListener { sample.release() }
    top.addView(sample, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = Screen.dp(4f) })
    content.addView(top)

    val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    org.thunderdog.challegram.support.ViewSupport.setThemedBackground(list, ColorId.filling, owner)
    content.addView(View(ctx).also { org.thunderdog.challegram.support.ViewSupport.setThemedBackground(it, ColorId.background, owner) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(12f)))
    content.addView(list)

    fun answer(name: String, personId: String?) {
      popup.hideWindow(true)
      val body = JSONObject().put("name", name).apply { personId?.let { put("person_id", it) } }
      MeetingData.post(namePath, body) { r, err ->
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
        owner.openInputAlert(tr("Who is %s?", "Кто такой %s?").format(label), tr("Name", "Имя"), R.string.Done, R.string.Cancel, null, { _, result ->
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
      val voice = voiceOrNull ?: return@button
      MeetingData.post("/v1/voices/$voice/skip", JSONObject()) { _, err -> if (err != null) UI.showToast(err, Toast.LENGTH_SHORT) }
    })
    list.addView(buttons, lp(6f, 4f, 6f, 10f))

    // suggestions + "heard in N meetings" from the voice
    val voice = voiceOrNull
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
  }
}

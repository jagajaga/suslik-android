/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import me.jagajaga.suslik.settings.tr
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.widget.BetterChatView
import org.thunderdog.challegram.widget.PopupLayout
import org.thunderdog.challegram.widget.ShadowView
import me.vkryl.android.widget.FrameLayoutFix
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.ui.SettingHolder
import org.thunderdog.challegram.ui.SettingsAdapter
import org.thunderdog.challegram.v.CustomRecyclerView

/**
 * "Who is Speaker N?" (design 06): Telegram X's bottom popup over the transcript. Listen to the voice's sample
 * (the same sample row as a person's page), take a suggestion with its match, type someone else, say it's you, or skip it.
 * Answers go to meeting-sync's voice naming API; naming applies to every meeting with this voice.
 */
// feature: people.voices
object SusVoiceNaming {
  /** A speaker of a recording (transcript, recording's People tab). */
  fun show(owner: org.thunderdog.challegram.navigation.ViewController<*>, d: MeetingData.Detail, sp: MeetingData.Speaker, after: () -> Unit) =
    show(owner, sp.label, sp.voice ?: sp.person, "${d.id}:${sp.speaker}", { MeetingData.media("/v1/recordings/${d.id}/speakers/${sp.speaker}/sample") },
      "/v1/recordings/${d.id}/speakers/${sp.speaker}/name", after, sp.guess?.let { fromTranscript(it) }) { name, personId ->
      me.jagajaga.suslik.core.VoiceNaming.Asked.speaker("name", d.id, sp.speaker, personId, name)
    }

  /** The transcript's match as the sheet's first suggestion: one tap names the voice through the usual path, linked to
   *  the registry person when the match is a contact (a meeting's Telegram group member), so the name stays theirs. */
  private fun fromTranscript(g: MeetingData.Guess) = MeetingData.Suggestion(g.name, g.personId, null,
    tr("%d%% sure from the transcript: %s", "уверенность %d%% по тексту: %s").format(Math.round(g.confidence * 100), g.evidence), 0)

  /** A voice heard in several meetings (People → Voices to name). [sample] is where its clip streams from. */
  fun showVoice(owner: org.thunderdog.challegram.navigation.ViewController<*>, voiceId: String, label: String,
                sample: () -> Pair<String, Map<String, String>>?, after: () -> Unit) =
    show(owner, label, voiceId, "voice:$voiceId", sample, "/v1/voices/$voiceId/name", after) { name, personId ->
      me.jagajaga.suslik.core.VoiceNaming.Asked.voice("name", voiceId, personId, name)
    }

  /** The person picker for a voice called [label]: [suggestions] and "It's me" on top, the registry as you type. */
  fun pickPerson(owner: org.thunderdog.challegram.navigation.ViewController<*>, label: String, suggestions: List<MeetingData.Suggestion>,
                 allowMe: Boolean = true, picked: (name: String, personId: String?) -> Unit) {
    val a = owner.context() as? org.thunderdog.challegram.MainActivity ?: return
    a.navigation().navigateTo(me.jagajaga.suslik.people.SusPersonPicker(a, a.currentTdlib()).setup(tr("Who is %s?", "Кто такой %s?").format(label),
      suggestions.map { me.jagajaga.suslik.people.SusPersonPicker.Hint(it.name, it.personId, it.score, it.why) }, allowMe, picked))
  }

  private const val TYPE_SAMPLE = 0
  private const val TYPE_PERSON = 1

  private fun show(owner: org.thunderdog.challegram.navigation.ViewController<*>, label: String, voiceOrNull: String?, sampleKey: String,
                   sampleSource: () -> Pair<String, Map<String, String>>?, namePath: String, after: () -> Unit,
                   transcriptGuess: MeetingData.Suggestion? = null, asked: (String, String?) -> me.jagajaga.suslik.core.VoiceNaming.Asked) {
    val ctx = owner.context()
    val tdlib = owner.tdlib()
    val popup = PopupLayout(ctx)
    popup.init(true)
    popup.setNeedRootInsets()
    var sampleView: me.jagajaga.suslik.people.VoiceSampleView? = null
    popup.setDismissListener { sampleView?.release() }

    fun answer(name: String, personId: String?) {
      popup.hideWindow(true)
      val body = JSONObject().put("name", name).apply { personId?.let { put("person_id", it) } }
      // meeting-sync learns the voice, looks for it in other recordings and relabels them: shown live in the progress
      // sheet as before; the task is kept app-wide (SusNaming), so the row and the bar under it show it too.
      if (me.jagajaga.suslik.settings.SusDemo.isActive) android.util.Log.i("Suslik", "demo naming $namePath $body")
      val e = me.jagajaga.suslik.people.SusNaming.start("name", asked(name, personId), namePath, body, name, label)
      me.jagajaga.suslik.people.SusVoiceProgress.afterPick(owner, e)
    }

    var heard = tr("Naming the voice applies everywhere.", "Имя голоса применится везде.")
    var suggestions: List<MeetingData.Suggestion> = listOfNotNull(transcriptGuess)
    val rowSample = ListItem(ListItem.TYPE_CUSTOM - TYPE_SAMPLE, R.id.btn_suslikMeetingText)

    // Telegram X's own rows through SettingsAdapter: title, sample, suggestions, "Someone else…", "It's me", "Skip".
    lateinit var adapter: SettingsAdapter
    // Design 06: title, "Heard in N meetings…" and the sample on the sheet's filling; then one block with the
    // suggestions under a blue "Suggestions" header, "Someone else…", "It's me", "Skip for now".
    fun items(): List<ListItem> = buildList {
      add(ListItem(ListItem.TYPE_HEADER_PADDED, R.id.btn_suslikVoiceTitle, 0, tr("Who is %s?", "Кто такой %s?").format(label), false).setTextColorId(ColorId.text))
      add(ListItem(ListItem.TYPE_HEADER_MULTILINE, R.id.btn_suslikVoiceHeard, 0, heard, false).setTextColorId(ColorId.textLight))
      add(rowSample)
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      if (suggestions.isNotEmpty()) {
        add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Suggestions", "Варианты"), false).setTextColorId(ColorId.textNeutral))
        suggestions.forEach { sug ->
          add(ListItem(ListItem.TYPE_CUSTOM - TYPE_PERSON, R.id.btn_suslikVoiceSuggestion).setData(sug))
          add(ListItem(ListItem.TYPE_SEPARATOR))
        }
      }
      add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikVoiceOther, R.drawable.baseline_person_24, tr("Someone else…", "Кто-то другой…"), false).setTextColorId(ColorId.textNeutral))
      add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikVoiceMe, R.drawable.baseline_account_circle_24, tr("It's me", "Это я"), false))
      if (voiceOrNull != null) {
        add(ListItem(ListItem.TYPE_SEPARATOR))
        add(ListItem(ListItem.TYPE_SETTING, R.id.btn_suslikVoiceSkip, R.drawable.baseline_close_24, tr("Skip for now", "Пропустить"), false))
      }
    }

    val click = View.OnClickListener { v ->
      when (v.id) {
        R.id.btn_suslikVoiceSuggestion -> ((v.tag as? ListItem)?.data as? MeetingData.Suggestion)?.let { answer(it.name, it.personId) }
        R.id.btn_suslikVoiceMe -> answer("me", null)
        R.id.btn_suslikVoiceSkip -> {
          popup.hideWindow(true)
          MeetingData.post("/v1/voices/$voiceOrNull/skip", JSONObject()) { _, err -> if (err != null) UI.showToast(err, Toast.LENGTH_SHORT) }
        }
        R.id.btn_suslikVoiceOther -> {
          popup.hideWindow(true)
          // A person from the registry (or a new one), picked like a contact; not a bare name field.
          pickPerson(owner, label, suggestions) { name, personId -> answer(name, personId) }
        }
      }
    }

    adapter = object : SettingsAdapter(owner, click, owner) {
      override fun setHeaderText(item: ListItem, view: android.widget.TextView, isUpdate: Boolean) {
        super.setHeaderText(item, view, isUpdate)
        // Headers sit on the sheet's filling (Telegram X's own header rows, restyled for the sheet's title and note).
        if (view.background == null && !me.jagajaga.suslik.ui.glass.GlassSheet.on()) org.thunderdog.challegram.support.ViewSupport.setThemedBackground(view, ColorId.filling, owner)
        owner.addOrUpdateThemeTextColorListener(view, item.getTextColorId(ColorId.textNeutral))
        when (item.id) {
          R.id.btn_suslikVoiceTitle -> {
            view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 20f)
            view.setPadding(Screen.dp(20f), Screen.dp(14f), Screen.dp(20f), 0)
            view.layoutParams?.height = Screen.dp(52f)
          }
          R.id.btn_suslikVoiceHeard -> {
            view.typeface = org.thunderdog.challegram.tool.Fonts.getRobotoRegular()
            view.setPadding(Screen.dp(20f), 0, Screen.dp(20f), Screen.dp(4f))
          }
          else -> view.setPadding(Screen.dp(20f), Screen.dp(8f), Screen.dp(20f), 0)
        }
      }

      override fun initCustom(parent: ViewGroup, customViewType: Int): SettingHolder = SettingHolder(when (customViewType) {
        TYPE_SAMPLE -> me.jagajaga.suslik.people.VoiceSampleView(ctx).apply {
          layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(76f))
          org.thunderdog.challegram.support.ViewSupport.setThemedBackground(this, ColorId.filling, owner)
          sampleView = this
        }
        else -> BetterChatView(ctx, tdlib).apply {
          layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(72f))
          Views.setClickable(this)
          RippleSupport.setSimpleWhiteBackground(this, owner)
          setOnClickListener(click)
          attach()
        }
      })

      override fun modifyCustom(holder: SettingHolder, position: Int, item: ListItem, customViewType: Int, view: View, isUpdate: Boolean) {
        view.tag = item
        when (view) {
          is me.jagajaga.suslik.people.VoiceSampleView -> view.bind(sampleKey, tr("Sample · %s", "Образец · %s").format(label)) { sampleSource() }
          is BetterChatView -> {
            val sug = item.data as MeetingData.Suggestion
            view.id = R.id.btn_suslikVoiceSuggestion
            view.setTitle(sug.name)
            val sub = listOfNotNull(sug.score?.let { tr("%d%% match", "совпадение %d%%").format(Math.round(it * 100)) }, sug.why).joinToString(" · ")
            view.setSubtitle(sub)
            view.contentDescription = "suggestion · ${sug.name} · $sub"
            // The colour People gives them (demo people have fixed colours), else the transcript's by name.
            val accent = if (me.jagajaga.suslik.settings.SusDemo.isActive) me.jagajaga.suslik.people.PeopleDemo.list().people.firstOrNull { it.name == sug.name }?.accent else null
            view.setAvatar(null, AvatarPlaceholder.Metadata(tdlib.accentColor(accent ?: SusTranscript.accent(sug.name)),
              Letters(sug.name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() })))
          }
        }
      }
    }
    adapter.setItems(items(), false)

    val list = CustomRecyclerView(ctx)
    list.layoutManager = LinearLayoutManager(ctx, RecyclerView.VERTICAL, false)
    list.itemAnimator = null
    list.overScrollMode = View.OVER_SCROLL_NEVER
    list.adapter = adapter
    // Rows are drawn, not text views: name them for accessibility (and for the CI capture, which taps "Someone else…").
    list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
      override fun onChildViewAttachedToWindow(view: View) {
        (view as? org.thunderdog.challegram.component.base.SettingView)?.let { it.contentDescription = it.name }
      }
      override fun onChildViewDetachedFromWindow(view: View) {}
    })
    org.thunderdog.challegram.support.ViewSupport.setThemedBackground(list, ColorId.background, owner)

    val shadow = ShadowView(ctx).apply { setSimpleTopShadow(true) }
    owner.addThemeInvalidateListener(shadow)
    val root = FrameLayoutFix(ctx)
    root.addView(shadow, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(7f), Gravity.TOP))
    root.addView(list, FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP, 0, Screen.dp(7f), 0, Screen.dp(24f)))
    // Room under the last row (clear of the gesture bar), in the rows' colour.
    val filler = View(ctx).also { org.thunderdog.challegram.support.ViewSupport.setThemedBackground(it, ColorId.filling, owner) }
    root.addView(filler,
      FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(24f), Gravity.BOTTOM))
    root.layoutParams = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
    me.jagajaga.suslik.ui.glass.GlassSheet.apply(root, list, shadow, filler) // liquid: a floating glass card
    fun height(n: Int) = Screen.dp(7f) + Screen.dp(52f) + Screen.dp(56f) + Screen.dp(76f) + Screen.dp(12f) + n * Screen.dp(73f) + (if (n > 0) Screen.dp(40f) else 0) +
      Screen.dp(57f) * (if (voiceOrNull != null) 3 else 2) + Screen.dp(24f)
    popup.showSimplePopupView(root, minOf(height(2), Screen.currentHeight() * 17 / 20))

    // "Heard in N meetings" and the suggestions from the voice.
    if (voiceOrNull != null) MeetingData.get("/v1/voices/$voiceOrNull") { o, _ ->
      val v = o?.let { runCatching { MeetingData.parseVoice(it) }.getOrNull() } ?: return@get
      if (v.meetings > 1) heard = tr("Heard in %d meetings. Naming the voice applies everywhere.", "Слышен на %d встречах. Имя голоса применится везде.").format(v.meetings)
      suggestions = (listOfNotNull(transcriptGuess) + v.suggestions.filter { s -> transcriptGuess == null ||
        !s.name.equals(transcriptGuess.name, ignoreCase = true) }).take(3)
      adapter.setItems(items(), false)
    }
  }
}

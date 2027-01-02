/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.meetings

import android.content.Context
import android.graphics.Canvas
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.jagajaga.suslik.core.SampleFiles
import me.jagajaga.suslik.core.SpeakerChange
import me.jagajaga.suslik.core.VoiceNaming
import me.jagajaga.suslik.people.PeopleData
import me.jagajaga.suslik.people.PersonChoice
import me.jagajaga.suslik.people.SusNaming
import me.jagajaga.suslik.people.SusVoiceProgress
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.addNote
import org.thunderdog.challegram.R
import org.thunderdog.challegram.data.AvatarPlaceholder
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.support.RippleSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Fonts
import org.thunderdog.challegram.tool.Keyboard
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.tool.Views
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.unsorted.Size
import org.thunderdog.challegram.util.text.Letters
import org.thunderdog.challegram.v.CustomRecyclerView
import org.thunderdog.challegram.widget.BetterChatView

/**
 * "Who is Blake Ito?": who a meeting's speaker really is (the Mac's and the iPhone's speaker picker). On top the
 * speaker with how long they spoke and Hear them (a sample of the voice), the search of your people, then the people
 * found (the transcript's guess first for an unnamed voice), a new person by the name typed, You, and Someone else /
 * unknown, with what it changes under them. Every choice is one [SpeakerChange.request]: this speaker of this meeting
 * only, followed like any naming ([SusNaming]); never the voice's own naming nor a merge, so nobody gets an alias.
 */
// feature: meetings.speaker_change
class SusSpeakerChange(context: Context, tdlib: Tdlib) : SusList(context, tdlib), TextWatcher {
  companion object {
    private const val TYPE_HEAD = 0
    private const val TYPE_FIELD = 1
    private const val TYPE_OPTION = 2
    /** The head and the field: kept as they are while the rows under them change (the field keeps its focus). */
    private const val FIXED = 2

    /**
     * Opens the picker for [sp] of [d] over [owner]; [talk] is "Spoke 9:12 · 37%". The pick is sent at once and its
     * progress opens over [owner], as after naming a voice.
     */
    fun open(owner: ViewController<*>, d: MeetingData.Detail, sp: MeetingData.Speaker, talk: String, typed: String? = null) {
      val s = SpeakerChange.Speaker(sp.speaker, sp.label, sp.owner, SusTranscript.unnamed(sp), sp.person)
      sp.guess?.let { s.guess(it.name, it.personId, it.confidence) }
      val c = SusSpeakerChange(owner.context(), owner.tdlib())
      c.speaker = s
      c.talk = talk
      c.sample = { MeetingData.media("/v1/recordings/${d.id}/speakers/${sp.speaker}/sample") }
      c.picked = { choice -> send(owner, d.id, s, choice) }
      c.typed = typed
      owner.navigateTo(c)
    }

    /** The one request a choice makes: this speaker of this meeting, by name (SpeakerChange). */
    private fun send(owner: ViewController<*>, recording: String, s: SpeakerChange.Speaker, choice: SpeakerChange.Choice) {
      val r = SpeakerChange.request(recording, s.speaker, choice)
      android.util.Log.i("Suslik", "speaker change: ${r.path} ${r.body}")
      val e = SusNaming.start("name", VoiceNaming.Asked.speaker("name", recording, s.speaker, r.personId, r.name), r.path, r.body,
        SpeakerChange.shownAs(choice, s.speaker), s.name())
      SusVoiceProgress.afterPick(owner, e)
    }
  }

  private lateinit var speaker: SpeakerChange.Speaker
  private var talk = ""
  private var sample: () -> Pair<String, Map<String, String>>? = { null }
  private var picked: ((SpeakerChange.Choice) -> Unit)? = null
  /** A name already in the field (demo captures). */
  private var typed: String? = null

  override fun getId(): Int = R.id.controller_suslikSpeakerChange
  override fun getName(): CharSequence = "Change speaker"
  override fun getBackButton(): Int = BackHeaderButton.TYPE_BACK
  override fun getMenuId(): Int = 0

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var searchJob: Job? = null
  private var query = ""
  private var found: List<PersonChoice> = emptyList()
  private var searched = false
  private var field: EditText? = null
  private var hear: TextView? = null

  private fun options(): List<SpeakerChange.Option> =
    SpeakerChange.options(speaker, query, found.map { SpeakerChange.Person(it.id, it.name, it.meetings) })

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_CUSTOM - TYPE_HEAD))
    add(ListItem(ListItem.TYPE_CUSTOM - TYPE_FIELD))
    val all = options()
    val people = all.filter { it.people() }
    val other = all.filter { !it.people() }
    fun card(rows: List<SpeakerChange.Option>) {
      add(ListItem(ListItem.TYPE_SHADOW_TOP))
      rows.forEachIndexed { i, o ->
        if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
        add(if (o.kind == SpeakerChange.Kind.LIKELY || o.kind == SpeakerChange.Kind.PERSON)
          ListItem(ListItem.TYPE_CUSTOM - TYPE_OPTION, R.id.btn_suslikSpeakerChangeOption).setData(o)
        // You, a new name, someone else: Telegram X's info rows with a symbol, as the Mac draws them; their grey line wraps.
        else ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, R.id.btn_suslikSpeakerChangeOption, icon(o.kind), o.title, false).setData(o))
      }
      add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    }
    add(ListItem(ListItem.TYPE_HEADER, 0, 0, SpeakerChange.header(query), false).setTextColorId(ColorId.textLight))
    if (people.isNotEmpty()) card(people)
    else add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, if (searched) SpeakerChange.empty(query) else "Loading…", false))
    if (other.isNotEmpty()) {
      add(ListItem(ListItem.TYPE_PADDING).setHeight(Screen.dp(12f)))
      card(other)
    }
    addNote(SpeakerChange.SCOPE)
  }

  private fun icon(k: SpeakerChange.Kind): Int = when (k) {
    SpeakerChange.Kind.ME -> R.drawable.baseline_account_circle_24
    SpeakerChange.Kind.NEW_NAME -> R.drawable.baseline_person_add_24
    else -> R.drawable.baseline_help_24
  }

  override fun bind(item: ListItem, view: org.thunderdog.challegram.component.base.SettingView, isUpdate: Boolean) {
    val o = item.data as? SpeakerChange.Option ?: return
    view.setData(o.subtitle ?: "")
    view.setIconColorId(if (o.kind == SpeakerChange.Kind.UNKNOWN) ColorId.icon else ColorId.iconActive)
    view.contentDescription = listOfNotNull(o.title, o.subtitle).joinToString(" · ")
  }

  /** The rows under the field again; the head and the field stay as they are. */
  private fun refreshOptions() {
    if (!ready) return
    val now = items()
    val list = adapter.items
    val before = list.size
    list.subList(FIXED, before).clear()
    list.addAll(now.subList(FIXED, now.size))
    org.thunderdog.challegram.U.notifyItemsReplaced(adapter, before, FIXED)
  }

  override fun createRow(type: Int): View = when (type) {
    TYPE_HEAD -> head()
    TYPE_FIELD -> field()
    else -> BetterChatView(context(), tdlib).apply {
      layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(me.jagajaga.suslik.ui.glass.Expressive.ROW_HEIGHT))
      Views.setClickable(this)
      RippleSupport.setSimpleWhiteBackground(this, this@SusSpeakerChange)
      setOnClickListener(this@SusSpeakerChange)
      attach()
    }
  }

  override fun bindRow(item: ListItem, view: View) {
    val o = item.data as? SpeakerChange.Option ?: return
    val row = view as BetterChatView
    view.tag = item
    row.setTime(null)
    row.setTitle(o.title)
    row.setSubtitle(o.subtitle ?: "")
    row.contentDescription = listOfNotNull(o.title, o.subtitle).joinToString(" · ")
    val p = found.firstOrNull { it.id == o.choice.id }
    row.setAvatar(null, AvatarPlaceholder.Metadata(me.jagajaga.suslik.people.PeopleText.accent(tdlib, o.choice.id ?: o.title, p?.accent ?: demoAccent(o.title)),
      Letters(me.jagajaga.suslik.people.People.initials(o.title))))
    if (o.kind == SpeakerChange.Kind.LIKELY) row.setTime("Likely")
  }

  private fun demoAccent(name: String): Int? =
    if (me.jagajaga.suslik.settings.SusDemo.isActive) me.jagajaga.suslik.people.PeopleDemo.list().people.firstOrNull { it.name == name }?.accent else null

  override fun bindHeader(item: ListItem, view: TextView) = me.jagajaga.suslik.people.PeopleText.filledHeader(view, this)

  // ---------------------------------------------------------------- the speaker and the field

  /** The speaker's avatar, "Who is Blake Ito?", "Spoke 9:12 · 37%", and Hear them. */
  private fun head(): View {
    val ctx = context()
    val row = LinearLayout(ctx)
    row.orientation = LinearLayout.HORIZONTAL
    row.gravity = Gravity.CENTER_VERTICAL
    row.setPadding(Screen.dp(16f), Screen.dp(18f), Screen.dp(16f), Screen.dp(14f))
    row.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    val s = speaker
    val meta = when {
      s.owner -> AvatarPlaceholder.Metadata(tdlib.accentColor(5), Letters(me.jagajaga.suslik.people.People.initials(
        tdlib.myUser()?.let { (it.firstName + " " + it.lastName).trim() }?.takeIf { it.isNotEmpty() } ?: "You")))
      s.unnamed -> AvatarPlaceholder.Metadata(SusTranscript.unnamedColor(), Letters("?"))
      else -> AvatarPlaceholder.Metadata(tdlib.accentColor(SusTranscript.accent(s.label)), Letters(me.jagajaga.suslik.people.People.initials(s.label)))
    }
    val avatar = object : View(ctx) {
      private val p = AvatarPlaceholder(24f, meta, null)
      override fun onDraw(c: Canvas) = p.draw(c, width / 2f, height / 2f)
    }
    addThemeInvalidateListener(avatar)
    row.addView(avatar, LinearLayout.LayoutParams(Screen.dp(48f), Screen.dp(48f)))

    val texts = LinearLayout(ctx)
    texts.orientation = LinearLayout.VERTICAL
    val title = TextView(ctx).apply {
      text = SpeakerChange.question(s)
      setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19f)
      typeface = Fonts.getRobotoMedium()
      setTextColor(Theme.getColor(ColorId.text))
      maxLines = 2
      ellipsize = android.text.TextUtils.TruncateAt.END
    }
    addThemeTextColorListener(title, ColorId.text)
    val sub = TextView(ctx).apply {
      text = talk
      setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
      typeface = Fonts.getRobotoRegular()
      setTextColor(Theme.getColor(ColorId.textLight))
      maxLines = 1
      ellipsize = android.text.TextUtils.TruncateAt.END
      setPadding(0, Screen.dp(2f), 0, 0)
    }
    addThemeTextColorListener(sub, ColorId.textLight)
    texts.addView(title)
    texts.addView(sub)
    row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = Screen.dp(14f); rightMargin = Screen.dp(10f) })

    // Hear them: a sample of this voice in this meeting, to check who it is.
    val button = TextView(ctx).apply {
      id = R.id.btn_suslikSpeakerChangeHear
      setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
      typeface = Fonts.getRobotoMedium()
      setTextColor(Theme.getColor(ColorId.textNeutral))
      gravity = Gravity.CENTER_VERTICAL
      maxLines = 1
      compoundDrawablePadding = Screen.dp(6f)
      setPadding(Screen.dp(12f), 0, Screen.dp(14f), 0)
      background = me.jagajaga.suslik.ui.glass.GlassDrawable(me.jagajaga.suslik.ui.glass.GlassDrawable.SHAPE_CAPSULE,
        me.jagajaga.suslik.ui.glass.Glass.STYLE_DENSE, ColorId.filling)
      contentDescription = "Hear them"
      setOnClickListener { hearThem() }
    }
    addThemeTextColorListener(button, ColorId.textNeutral)
    addThemeInvalidateListener(button)
    hear = button
    showHear(false)
    // A narrow phone (360 dp) keeps the whole question and talk line: Hear them goes under them.
    val m = ctx.resources.displayMetrics
    if (m.widthPixels / m.density < 400f) {
      texts.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(36f)).apply { topMargin = Screen.dp(10f) })
    } else {
      row.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Screen.dp(38f)))
    }
    return row
  }

  private fun showHear(playing: Boolean) {
    val b = hear ?: return
    b.text = if (playing) "Playing…" else "Hear them"
    val icon = org.thunderdog.challegram.tool.Drawables.get(b.resources, if (playing) R.drawable.baseline_volume_up_24 else R.drawable.baseline_play_circle_filled_24_white)
    icon?.mutate()?.setColorFilter(android.graphics.PorterDuffColorFilter(Theme.getColor(ColorId.textNeutral), android.graphics.PorterDuff.Mode.SRC_IN))
    icon?.setBounds(0, 0, Screen.dp(20f), Screen.dp(20f))
    b.setCompoundDrawables(icon, null, null, null)
  }

  /** "Search your people or type a name", on a rounded field like the Mac's and the iPhone's. */
  private fun field(): View {
    val ctx = context()
    val box = LinearLayout(ctx)
    box.orientation = LinearLayout.HORIZONTAL
    box.gravity = Gravity.CENTER_VERTICAL
    box.background = me.jagajaga.suslik.ui.glass.GlassDrawable(me.jagajaga.suslik.ui.glass.GlassDrawable.SHAPE_ROUND,
      me.jagajaga.suslik.ui.glass.Glass.STYLE_DENSE, ColorId.filling, 0f, 12f)
    addThemeInvalidateListener(box)
    box.setPadding(Screen.dp(10f), 0, Screen.dp(2f), 0)
    val glass = ImageView(ctx).apply {
      setImageResource(R.drawable.baseline_search_24)
      setColorFilter(Theme.getColor(ColorId.icon))
    }
    addThemeFilterListener(glass, ColorId.icon)
    box.addView(glass, LinearLayout.LayoutParams(Screen.dp(22f), Screen.dp(22f)))
    val edit = EditText(ctx).apply {
      background = null
      hint = "Search your people or type a name"
      setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
      setTextColor(Theme.getColor(ColorId.text))
      setHintTextColor(Theme.getColor(ColorId.textPlaceholder))
      typeface = Fonts.getRobotoRegular()
      isSingleLine = true
      inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_VARIATION_PERSON_NAME
      imeOptions = EditorInfo.IME_ACTION_DONE
      setPadding(Screen.dp(8f), 0, Screen.dp(4f), 0)
      addTextChangedListener(this@SusSpeakerChange)
      setOnEditorActionListener { _, action, _ ->
        if (action == EditorInfo.IME_ACTION_DONE) SpeakerChange.first(options())?.let { pick(it.choice) }
        true
      }
    }
    addThemeTextColorListener(edit, ColorId.text)
    addThemeHintTextColorListener(edit, ColorId.textPlaceholder)
    field = edit
    box.addView(edit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
    val clear = ImageView(ctx).apply {
      setImageResource(R.drawable.baseline_close_20)
      setColorFilter(Theme.getColor(ColorId.icon))
      scaleType = ImageView.ScaleType.CENTER
      contentDescription = "Clear"
      visibility = View.GONE
      setOnClickListener { edit.setText("") }
    }
    addThemeFilterListener(clear, ColorId.icon)
    clearButton = clear
    box.addView(clear, LinearLayout.LayoutParams(Screen.dp(40f), Screen.dp(40f)))

    val wrap = android.widget.FrameLayout(ctx)
    wrap.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    wrap.setPadding(Screen.dp(16f), 0, Screen.dp(16f), Screen.dp(6f))
    wrap.addView(box, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(46f)))
    return wrap
  }

  private var clearButton: View? = null

  // ---------------------------------------------------------------- search

  override fun onReady() {
    search("")
    typed?.let { t -> UI.post({ if (!isDestroyed) field?.setText(t) }, 300) }
  }

  private fun search(q: String) {
    searchJob?.cancel()
    searchJob = scope.launch {
      if (q.isNotEmpty()) delay(200)
      val got = runCatching { PeopleData.pickable(context(), q, emptyMap()) }.getOrDefault(emptyList())
      if (q != query || isDestroyed) return@launch
      found = got
      searched = true
      refreshOptions()
    }
  }

  override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
  override fun afterTextChanged(s: Editable?) {}

  override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
    val q = SpeakerChange.clean(s?.toString())
    clearButton?.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
    if (q == query) return
    query = q
    // What's known matches at once (a new name, the header); the people found join when the search answers.
    refreshOptions()
    search(q)
  }

  // ---------------------------------------------------------------- hear them

  private var player: MediaPlayer? = null
  private var playing = false

  private fun hearThem() {
    if (playing) { stopSample(); return }
    val (url, headers) = sample() ?: run {
      UI.showToast("The demo has no audio", Toast.LENGTH_SHORT)
      return
    }
    playing = true
    showHear(true)
    SampleFiles.get(java.io.File(context().cacheDir, "voice-samples"), url, headers, { UI.post(it) }) { got ->
      if (!playing || player != null || isDestroyed) return@get
      if (!got.ok()) { failSample(got.reason); return@get }
      val mp = MediaPlayer()
      player = mp
      runCatching {
        mp.setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).setUsage(AudioAttributes.USAGE_MEDIA).build())
        mp.setDataSource(got.file.path)
        mp.setOnPreparedListener { if (playing) it.start() }
        mp.setOnCompletionListener { stopSample() }
        mp.setOnErrorListener { _, what, extra -> failSample(SampleFiles.playerReason(what, extra)); true }
        mp.prepareAsync()
      }.onFailure { failSample("the phone could not open the audio file") }
    }
  }

  private fun failSample(reason: String) {
    android.util.Log.w("Suslik", "speaker sample: $reason")
    UI.showToast(SampleFiles.message(reason), Toast.LENGTH_LONG)
    stopSample()
  }

  private fun stopSample() {
    player?.let { runCatching { it.release() } }
    player = null
    playing = false
    showHear(false)
  }

  // ---------------------------------------------------------------- picking

  private fun pick(c: SpeakerChange.Choice) {
    val then = picked ?: return
    picked = null
    field?.let { Keyboard.hide(it) }
    stopSample()
    navigateBack()
    then(c)
  }

  override fun onClick(v: View) {
    ((v.tag as? ListItem)?.data as? SpeakerChange.Option)?.let { pick(it.choice) }
  }

  override fun onBlur() {
    super.onBlur()
    field?.let { Keyboard.hide(it) }
    stopSample()
  }

  override fun destroy() {
    super.destroy()
    stopSample()
    scope.cancel()
  }
}

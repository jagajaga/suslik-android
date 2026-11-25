/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.live

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import me.jagajaga.suslik.core.LiveQuick
import me.jagajaga.suslik.core.LiveSession
import me.jagajaga.suslik.core.LiveText
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.SusList
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusChipsView
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.util.text.TextWrapper
import org.thunderdog.challegram.widget.MaterialEditTextGroup

/**
 * The live meeting screen (the design notes; Telegram X list rows on the shared glass cards, as every page):
 *
 *  - before: Listen to a meeting in the room (the phone on the table), the language, how it works and the consent line,
 *    the speech packs on the phone; on a phone call, why the phone cannot hear it and what to do instead;
 *  - while listening (here) or while his Mac is on a call (followed here): elapsed time, language, Stop; the ask field
 *    (type, or hold the mic row and speak); answer cards with the moments they quote; the transcript as it comes;
 *  - after Stop: Saving…, then the Meetings entry opens.
 *
 * Nothing on it can be captured (FLAG_SECURE, as the Mac's panel is left out of screen sharing; the offline demo is
 * captured by the smoke run).
 */
// feature: live.panel
class SusLiveController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikLive
  override fun getName(): CharSequence = tr("Live meeting", "Встреча вживую")

  private val ru: Boolean get() = java.util.Locale.getDefault().language == "ru"

  /** A row whose text wraps (transcript lines, answers, notes with an icon). */
  private class Multi(val text: String, val tone: Int = TONE_NORMAL) {
    var wrapper: TextWrapper? = null
  }

  /** A row, its identity and what it shows (rows that did not change are left alone: the ask field keeps its focus). */
  private class Entry(val key: String, val content: String, val item: ListItem)

  private var keys: List<String> = emptyList()
  private var contents: List<String> = emptyList()
  private var startWhenReady = false
  private var opened: String? = null
  private val onChange: () -> Unit = { update() }
  private val askItem = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, R.id.edit_suslikLiveAsk, 0, tr("Ask about the meeting", "Спросить о встрече")).setStringValue("")
  private var holding = false
  private var heardQuestion = ""

  fun startOnOpen() { startWhenReady = true }

  // ---------------------------------------------------------------- rows

  override fun items(): List<ListItem> = build().also { remember(it) }.map { it.item }

  private fun remember(list: List<Entry>) {
    keys = list.map { it.key }
    contents = list.map { it.content }
  }

  private fun build(): List<Entry> {
    val out = ArrayList<Entry>()
    var n = 0
    fun add(key: String, content: String, item: ListItem) { out.add(Entry(key, content, item)) }
    fun plain(type: Int) = add("t$type#${n++}", "", ListItem(type))
    fun note(key: String, text: String) = add(key, text, ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, text, false))
    fun header(key: String, text: String) = add(key, text, ListItem(ListItem.TYPE_HEADER, 0, 0, text, false).setTextColorId(ColorId.textNeutral))
    fun multi(key: String, id: Int, icon: Int, under: String, text: String, tone: Int = TONE_NORMAL) =
      add(key, "$icon|$under|$text|$tone", ListItem(ListItem.TYPE_INFO_MULTILINE, id, icon, under, false).setData(Multi(text, tone)))
    fun valued(key: String, id: Int, icon: Int, title: String, value: String, red: Boolean = false) =
      add(key, "$title|$value|$red", ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT, id, icon, title, false).setStringValue(value)
        .let { if (red) it.setTextColorId(ColorId.textNegative) else it })
    fun action(key: String, id: Int, icon: Int, title: String, red: Boolean = false) =
      add(key, "$title|$red", ListItem(ListItem.TYPE_SETTING, id, icon, title, false).setTextColorId(if (red) ColorId.textNegative else ColorId.textNeutral))

    val ctx = context()
    val room = SusLive.room
    val mac = SusLive.companion?.takeIf { room == null && it.phase() != LiveSession.Phase.NONE && it.phase() != LiveSession.Phase.CLOSED && it.sessionId() != null }
    val shown: LiveSession? = room ?: mac

    if (room != null) {
      // ---- this phone in the room
      val st = room.phase()
      when (st) {
        LiveSession.Phase.SAVING -> {
          if (room.connected()) multi("status", R.id.btn_suslikLiveSaving, R.drawable.baseline_sync_24, tr("Stopped", "Остановлено"),
            tr("Saving the meeting: the summary, decisions and action items are being written…", "Сохраняю встречу: пишутся итог, решения и задачи…"))
          else multi("status", R.id.btn_suslikLiveSaving, R.drawable.baseline_sync_24, tr("Saving… (kept on this phone until the server is back)", "Сохраняю… (хранится на телефоне, пока сервер не вернётся)"),
            tr("No connection to your server right now. Every word is kept on this phone and goes to the server as soon as it answers; the meeting is made then.",
              "Сейчас нет связи с сервером. Каждое слово хранится на телефоне и уйдёт на сервер, как только он ответит; тогда и появится встреча."))
        }
        LiveSession.Phase.FAILED -> if (room.serverHasAll()) {
          multi("status", R.id.btn_suslikLiveSaving, R.drawable.baseline_sync_24, tr("Saving on your server", "Сохраняется на сервере"),
            tr("Your server has the whole transcript and keeps trying to make the meeting.", "У сервера вся расшифровка, он продолжает пытаться создать встречу."))
          plain(ListItem.TYPE_SEPARATOR)
          action("done", R.id.btn_suslikLiveDone, R.drawable.baseline_close_24, tr("Done", "Готово"))
        } else {
          val why = when (room.error()) {
            "owner only" -> tr("Only the owner's account can use the live assistant.", "Живой помощник есть только у владельца.")
            "not set up" -> tr("Your server has no live assistant yet.", "На вашем сервере пока нет живого помощника.")
            else -> tr("The meeting could not be saved", "Не удалось сохранить встречу") + (room.error()?.let { ": $it" } ?: ".")
          } + (if (room.journalId() != null && room.lines().isNotEmpty()) " " + tr("The transcript is kept on this phone and is sent once that is fixed.",
            "Расшифровка хранится на телефоне и уйдёт, когда это будет исправлено.") else "")
          multi("status", R.id.btn_suslikLiveProblem, R.drawable.baseline_error_24, tr("Not saved", "Не сохранено"), why, TONE_RED)
          plain(ListItem.TYPE_SEPARATOR)
          action("done", R.id.btn_suslikLiveDone, R.drawable.baseline_close_24, tr("Done", "Готово"))
        }
        LiveSession.Phase.SAVED -> {
          multi("status", R.id.btn_suslikLiveOpen, R.drawable.baseline_check_circle_24, tr("Saved to Meetings", "Сохранено во Встречах"),
            room.meetingTitle() ?: tr("Live meeting", "Встреча вживую"))
          plain(ListItem.TYPE_SEPARATOR)
          action("open", R.id.btn_suslikLiveOpen, R.drawable.baseline_mic_24, tr("Open the meeting", "Открыть встречу"))
          plain(ListItem.TYPE_SEPARATOR)
          action("done", R.id.btn_suslikLiveDone, R.drawable.baseline_close_24, tr("Done", "Готово"))
        }
        LiveSession.Phase.DISCARDED, LiveSession.Phase.CLOSED -> {
          val why = when {
            st == LiveSession.Phase.DISCARDED -> tr("Almost nothing was said, so no meeting was made.", "Почти ничего не сказано, встреча не создана.")
            room.error() == "owner only" -> tr("Only the owner's account can use the live assistant.", "Живой помощник есть только у владельца.")
            room.error() == "not set up" -> tr("Your server has no live assistant yet.", "На вашем сервере пока нет живого помощника.")
            else -> tr("The meeting could not be saved", "Не удалось сохранить встречу") + (room.error()?.let { ": $it" } ?: ".")
          }
          multi("status", R.id.btn_suslikLiveProblem, R.drawable.baseline_error_24, tr("Not saved", "Не сохранено"), why, TONE_RED)
          plain(ListItem.TYPE_SEPARATOR)
          action("done", R.id.btn_suslikLiveDone, R.drawable.baseline_close_24, tr("Done", "Готово"))
        }
        else -> {
          valued("status", R.id.btn_suslikLiveStatus, R.drawable.baseline_mic_24, statusTitle(), statusValue())
          plain(ListItem.TYPE_SEPARATOR)
          valued("lang", R.id.btn_suslikLiveLang, R.drawable.baseline_translate_24, tr("Language", "Язык"), languageValue())
          plain(ListItem.TYPE_SEPARATOR)
          action("stop", R.id.btn_suslikLiveStop, R.drawable.baseline_stop_24, tr("Stop and save the meeting", "Остановить и сохранить встречу"), red = true)
        }
      }
      plain(ListItem.TYPE_SHADOW_BOTTOM)
      if (room.phase() == LiveSession.Phase.OPEN || room.phase() == LiveSession.Phase.CONNECTING || (room.phase() == LiveSession.Phase.IDLE && SusLive.listening)) {
        note("consent", consent() + gaps())
        earsProblem()?.let { (title, text) ->
          plain(ListItem.TYPE_SHADOW_TOP)
          multi("problem", R.id.btn_suslikLiveProblem, R.drawable.baseline_error_24, title, text, TONE_RED)
          plain(ListItem.TYPE_SHADOW_BOTTOM)
        }
      }
    } else if (mac != null) {
      // ---- following the Mac
      val ph = mac.phase()
      val app = mac.app()?.let { appName(it) }
      if (ph == LiveSession.Phase.OPEN) {
        valued("status", R.id.btn_suslikLiveStatus, R.drawable.baseline_forum_24, tr("Your Mac is listening", "Ваш Mac слушает") + (app?.let { " · $it" } ?: ""), macValue(mac))
      } else if (ph == LiveSession.Phase.SAVED) {
        multi("status", R.id.btn_suslikLiveOpen, R.drawable.baseline_check_circle_24, tr("The call on your Mac ended", "Звонок на Mac закончился"),
          mac.meetingTitle() ?: tr("Saved to Meetings", "Сохранено во Встречах"))
        plain(ListItem.TYPE_SEPARATOR)
        action("open", R.id.btn_suslikLiveOpen, R.drawable.baseline_mic_24, tr("Open the meeting", "Открыть встречу"))
      } else {
        multi("status", R.id.btn_suslikLiveSaving, R.drawable.baseline_sync_24, tr("The call on your Mac ended", "Звонок на Mac закончился"),
          if (ph == LiveSession.Phase.SAVING) tr("Saving the meeting…", "Сохраняю встречу…") else tr("Not saved", "Не сохранено"))
      }
      plain(ListItem.TYPE_SHADOW_BOTTOM)
      if (ph == LiveSession.Phase.OPEN) note("consent", tr(
        "Following the call on your Mac. What you ask here is answered on this phone only.",
        "Следите за звонком на Mac. Ответы на вопросы отсюда видны только на этом телефоне."))
    } else {
      // ---- nothing live: start here, or why not
      if (SusLive.callActive(ctx)) {
        multi("call", R.id.btn_suslikLiveCall, R.drawable.baseline_call_24, tr("You're on a call", "Идёт звонок"),
          tr("This phone can't listen to calls", "Телефон не может слушать звонки"))
        plain(ListItem.TYPE_SHADOW_BOTTOM)
        note("callWhy", tr(
          "Android doesn't let other apps hear phone or app calls (Telegram, WhatsApp, Zoom, Meet) and silences the microphone for them while a call lasts. For a call, start Live on your Mac: this screen follows it, and you can ask from here.",
          "Android не даёт другим приложениям слышать звонки (телефон, Telegram, WhatsApp, Zoom, Meet) и выключает для них микрофон, пока идёт звонок. Для звонка включите «Вживую» на Mac: этот экран покажет его, и спрашивать можно отсюда."))
        plain(ListItem.TYPE_SHADOW_TOP)
      }
      action("start", R.id.btn_suslikLiveStart, R.drawable.baseline_mic_24, tr("Listen to a meeting in the room", "Слушать встречу в комнате"))
      plain(ListItem.TYPE_SEPARATOR)
      valued("lang", R.id.btn_suslikLiveLang, R.drawable.baseline_translate_24, tr("Language", "Язык"), languageValue())
      plain(ListItem.TYPE_SHADOW_BOTTOM)
      note("how", tr(
        "Put the phone on the table. Android's speech recognizer writes down what is said, on this phone; only the words go to your server. No sound is recorded or sent. The phone can't tell voices apart, so everyone is in one transcript. Ask by typing or by holding the mic row. Stop makes a Meetings entry with the summary, decisions and action items.",
        "Положите телефон на стол. Распознавание речи Android записывает сказанное прямо на телефоне; на ваш сервер уходят только слова. Звук не записывается и никуда не отправляется. Телефон не различает голоса, поэтому все говорящие в одной расшифровке. Спрашивайте текстом или удерживая строку с микрофоном. «Стоп» создаёт встречу с итогом, решениями и задачами."))
      header("packs", tr("Speech recognition on this phone", "Распознавание речи на телефоне"))
      plain(ListItem.TYPE_SHADOW_TOP)
      valued("packEn", R.id.btn_suslikLivePackEn, R.drawable.baseline_language_24, tr("English", "Английский"), packValue("en-US"))
      plain(ListItem.TYPE_SEPARATOR)
      valued("packRu", R.id.btn_suslikLivePackRu, R.drawable.baseline_language_24, tr("Russian", "Русский"), packValue("ru-RU"))
      plain(ListItem.TYPE_SHADOW_BOTTOM)
      note("mac", tr(
        "Calls: when your Mac is listening to a call, it shows up here, with its transcript and answers, and you can ask from the phone.",
        "Звонки: когда Mac слушает звонок, он появляется здесь — с расшифровкой и ответами, и спрашивать можно с телефона."))
      SusLive.savedMeeting?.let {
        plain(ListItem.TYPE_SHADOW_TOP)
        action("lastSaved", R.id.btn_suslikLiveOpen, R.drawable.baseline_mic_24, tr("Open the last saved meeting", "Открыть последнюю встречу"))
        plain(ListItem.TYPE_SHADOW_BOTTOM)
      }
      return out
    }

    // ---- asking, answers, transcript (this phone's room or the Mac's call)
    val s = shown ?: return out
    if (s.phase() == LiveSession.Phase.OPEN || s.phase() == LiveSession.Phase.CONNECTING) {
      header("askHeader", tr("Ask", "Спросить"))
      // feature: live.quick
      // One tap, a predefined ask (Fireflies' "Live Assist"): suggest questions, catch up on the last minute, the summary
      // so far, action items. Shown wherever the ask field is: the room here and the Mac's call followed here.
      add("quick", "quick|$ru", ListItem(ListItem.TYPE_CUSTOM_SINGLE, R.id.btn_suslikLiveQuick))
      plain(ListItem.TYPE_SHADOW_TOP)
      add("ask", "ask", askItem)
      plain(ListItem.TYPE_SEPARATOR)
      if (holding) valued("hold", R.id.btn_suslikLiveHold, R.drawable.baseline_mic_24, heardQuestion.ifEmpty { tr("Listening to your question…", "Слушаю вопрос…") }, tr("let go to ask", "отпустите, чтобы спросить"))
      else valued("hold", R.id.btn_suslikLiveHold, R.drawable.baseline_mic_24, tr("Ask aloud", "Спросить голосом"), tr("hold, speak, let go", "удерживайте, говорите, отпустите"))
      plain(ListItem.TYPE_SHADOW_BOTTOM)
    }
    for (a in s.answers().asReversed()) {
      plain(ListItem.TYPE_SHADOW_TOP)
      val quick = LiveQuick.of(a.action)
      val asked = when {
        quick != null && !a.mine && room == null -> tr("Quick action on your Mac", "Быстрое действие на Mac")
        quick != null -> tr("Quick action", "Быстрое действие")
        !a.mine && room == null -> tr("Asked on your Mac", "Спросили на Mac")
        a.via == "voice" -> tr("You asked aloud", "Вы спросили голосом")
        else -> tr("You asked", "Вы спросили")
      }
      val body = when (a.state) {
        "error" -> errorText(a.error)
        "done" -> LiveText.answerText(a.text).ifEmpty { "…" }
        else -> LiveText.answerText(a.text).ifEmpty { tr("Thinking…", "Думаю…") }
      }
      multi("q:${a.id}", R.id.btn_suslikLiveAnswer, quick?.let { QUICK_ICONS[it.ordinal] } ?: R.drawable.baseline_help_outline_24, asked, a.question)
      plain(ListItem.TYPE_SEPARATOR)
      multi("a:${a.id}", R.id.btn_suslikLiveAnswer, R.drawable.baseline_forum_24, tr("Answer", "Ответ"), body,
        if (a.state == "error") TONE_RED else if (a.finished()) TONE_NORMAL else TONE_LIGHT)
      for ((i, q) in a.quotes.withIndex()) {
        plain(ListItem.TYPE_SEPARATOR)
        multi("a:${a.id}:q$i", R.id.btn_suslikLiveQuote, R.drawable.baseline_format_quote_close_24, LiveText.label(q.t, q.speaker, ru), q.text, TONE_LIGHT)
      }
      plain(ListItem.TYPE_SHADOW_BOTTOM)
    }
    val lines = s.lines()
    val now = if (room != null) SusLive.inProgress() else ""
    header("trHeader", tr("Transcript", "Расшифровка"))
    plain(ListItem.TYPE_SHADOW_TOP)
    if (lines.isEmpty() && now.isEmpty()) {
      multi("empty", R.id.btn_suslikLiveLine, 0, "", tr("Nothing said yet", "Пока ничего не сказано"), TONE_LIGHT)
    }
    val from = maxOf(0, lines.size - MAX_LINES)
    for (i in from until lines.size) {
      if (i > from) plain(ListItem.TYPE_SEPARATOR)
      val l = lines[i]
      multi("l:${l.seq}", R.id.btn_suslikLiveLine, 0, LiveText.label(l.t0, l.speaker, ru), l.text)
    }
    if (now.isNotEmpty()) {
      if (lines.isNotEmpty()) plain(ListItem.TYPE_SEPARATOR)
      multi("now", R.id.btn_suslikLiveNow, 0, tr("now", "сейчас"), now, TONE_LIGHT)
    }
    plain(ListItem.TYPE_SHADOW_BOTTOM)
    if (from > 0) note("older", tr("Earlier lines are in the meeting once it is saved.", "Более ранние строки будут во встрече после сохранения."))
    return out
  }

  private fun consent() = tr(
    "Tell the others that you are transcribing this meeting. Only the words are kept: no sound is recorded or sent.",
    "Скажите остальным, что ведёте расшифровку встречи. Сохраняются только слова: звук не записывается и не отправляется.")

  /** Honest about what the recognizer could not hear. */
  private fun gaps(): String {
    val gap = SusLive.gapSeconds()
    if (gap < 0.5) return ""
    return " " + tr("Restarting recognition skipped about %s s so far.", "Перезапуски распознавания пропустили примерно %s с.").format(Math.round(gap))
  }

  private fun earsProblem(): Pair<String, String>? = when (SusLive.earsStatus) {
    SusLiveEars.Status.NO_PERMISSION -> tr("No microphone", "Нет микрофона") to tr("Allow Суслик to use the microphone in Android's settings.", "Разрешите Суслику микрофон в настройках Android.")
    SusLiveEars.Status.NO_RECOGNIZER -> tr("No speech recognizer", "Нет распознавания речи") to tr(
      "This phone has no speech recognizer Суслик can use. Install or update “Speech Recognition & Synthesis from Google” (or Android System Intelligence) from Google Play.",
      "На этом телефоне нет распознавания речи, которым может пользоваться Суслик. Установите или обновите «Распознавание и синтез речи от Google» (или Android System Intelligence) в Google Play.")
    SusLiveEars.Status.LANGUAGE_MISSING -> tr("Speech pack missing", "Нет языкового пакета") to tr(
      "The speech pack for this language is not on the phone yet. Android is downloading it; listening starts again once it is there.",
      "Языкового пакета для этого языка ещё нет на телефоне. Android скачивает его; прослушивание начнётся снова, когда он появится.")
    SusLiveEars.Status.CLOUD -> tr("Online recognizer", "Распознавание через интернет") to tr(
      "This phone has no on-device recognizer, so Android's recognizer sends the sound to its servers to write it down. Суслик keeps no sound either way.",
      "На телефоне нет распознавания на устройстве, поэтому распознаватель Android отправляет звук на свои серверы. Суслик звук не хранит в любом случае.")
    else -> if (SusLive.callActive(context())) tr("A call started", "Начался звонок") to tr(
      "Android silences the microphone for other apps during a call, so nothing is heard until it ends.",
      "Во время звонка Android выключает микрофон для других приложений, поэтому до конца звонка ничего не слышно.") else null
  }

  private fun statusTitle(): String {
    val t = LiveText.clock(SusLive.elapsed())
    return if (SusLive.reconnecting && SusLive.listening) tr("Listening · %s · Reconnecting…", "Слушаю · %s · Переподключаюсь…").format(t)
    else tr("Listening · %s", "Слушаю · %s").format(t)
  }

  private fun statusValue(): String = if (SusLive.reconnecting) tr("words kept on this phone", "слова хранятся на телефоне") else when (SusLive.earsStatus) {
    SusLiveEars.Status.STARTING -> tr("starting…", "запускаю…")
    SusLiveEars.Status.PAUSED -> tr("paused while you ask", "пауза, пока вы спрашиваете")
    else -> tr("in the room", "в комнате")
  }

  private fun macValue(s: LiveSession): String {
    if (!s.connected()) return tr("Reconnecting…", "Переподключаюсь…")
    val started = s.startedAt()?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
    val t = started?.let { LiveText.clock((System.currentTimeMillis() - it) / 1000.0) } ?: ""
    return listOfNotNull(t.ifEmpty { null }, s.eventTitle()).joinToString(" · ")
  }

  /** The call app as the Mac names it ("Zoom", "Microsoft Teams": CallApps' names for the bundle ids it taps). */
  private fun appName(app: String): String = app.trim().replaceFirstChar { it.uppercase() }

  private fun languageValue(): String {
    val l = SusLive.language(context())
    val hearing = if (SusLive.hearing(context()) == "ru") tr("Russian", "русский") else tr("English", "английский")
    return when (l) {
      "en" -> tr("English", "Английский")
      "ru" -> tr("Russian", "Русский")
      else -> tr("Automatic · %s", "Автоматически · %s").format(hearing)
    }
  }

  private fun packValue(tag: String): String = when (SusLiveLanguages.cached(tag)) {
    SusLiveLanguages.Pack.INSTALLED -> tr("on this phone", "на телефоне")
    SusLiveLanguages.Pack.DOWNLOADING -> tr("downloading…", "скачивается…")
    SusLiveLanguages.Pack.AVAILABLE -> tr("tap to download", "нажмите, чтобы скачать")
    SusLiveLanguages.Pack.MISSING -> tr("not available on this phone", "недоступно на телефоне")
    SusLiveLanguages.Pack.NO_RECOGNIZER -> tr("no on-device recognizer", "нет распознавания на устройстве")
    SusLiveLanguages.Pack.UNKNOWN -> if (SusDemo.isActive) tr("on this phone", "на телефоне") else tr("checking…", "проверяю…")
  }

  private fun errorText(e: String?): String = when (e) {
    "offline" -> tr("Not sent: no connection to your server right now.", "Не отправлено: сейчас нет связи с сервером.")
    "closed" -> tr("Not sent: the meeting is over.", "Не отправлено: встреча закончилась.")
    null, "" -> tr("No answer this time.", "На этот раз без ответа.")
    else -> tr("No answer: %s", "Нет ответа: %s").format(e)
  }

  // ---------------------------------------------------------------- binding

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    val m = item.data as? Multi
    if (m != null && item.viewType == ListItem.TYPE_INFO_MULTILINE) {
      val colors = when (m.tone) { TONE_RED -> TextColorSets.Regular.NEGATIVE; TONE_LIGHT -> TextColorSets.Regular.LIGHT; else -> TextColorSets.Regular.NORMAL }
      val w = m.wrapper ?: TextWrapper(m.text, Paints.robotoStyleProvider(16f), colors).also { m.wrapper = it }
      view.setText(w)
      view.contentDescription = if (item.string.isNullOrEmpty()) m.text else "${item.string}: ${m.text}" // drawn text: for screen readers and the capture's dump
      return
    }
    view.setData(item.stringValue)
    view.contentDescription = item.string // drawn text: for screen readers and the capture's dump
    if (item.id == R.id.btn_suslikLiveStatus) {
      view.setName(if (SusLive.room != null) statusTitle() else item.string)
      if (SusLive.room == null) SusLive.companion?.let { view.setData(macValue(it)) }
    }
    if (item.id == R.id.btn_suslikLiveHold) holdRow(view)
  }

  override fun createRow(): View = SusChipsView(context())

  override fun bindRow(item: ListItem, view: View) {
    if (item.id != R.id.btn_suslikLiveQuick || view !is SusChipsView) return
    val actions = LiveQuick.values()
    view.columns = 2
    view.chips = actions.map { SusChipsView.Chip(QUICK_ICONS[it.ordinal], it.chip(ru), hint = it.chipHint(ru)) }
    view.onChip = { i -> quick(actions[i]) }
  }

  private fun quick(action: LiveQuick) {
    if (!SusLive.askQuick(action, ru)) {
      UI.showToast(tr("Nothing live to ask about right now", "Сейчас не о чем спрашивать"), Toast.LENGTH_SHORT)
      return
    }
    update()
  }

  @SuppressLint("ClickableViewAccessibility")
  private fun holdRow(view: View) {
    view.setOnTouchListener { v, e ->
      when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> { v.isPressed = true; holdBegin(); true }
        MotionEvent.ACTION_UP -> { v.isPressed = false; holdEnd(); true }
        MotionEvent.ACTION_CANCEL -> { v.isPressed = false; holdEnd(); true }
        else -> true
      }
    }
  }

  override fun editRow(item: ListItem, edit: MaterialEditTextGroup) {
    if (item.id != R.id.edit_suslikLiveAsk) return
    val e = edit.editText
    e.imeOptions = EditorInfo.IME_ACTION_SEND
    e.setRawInputType(android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
    e.setOnEditorActionListener { _, action, _ ->
      if (action == EditorInfo.IME_ACTION_SEND || action == EditorInfo.IME_ACTION_DONE) { send(item.stringValue, "typed"); true } else false
    }
  }

  private fun send(text: String?, via: String) {
    val q = text?.trim().orEmpty()
    if (q.isEmpty()) return
    if (!SusLive.ask(q, via)) {
      UI.showToast(tr("Nothing live to ask about right now", "Сейчас не о чем спрашивать"), Toast.LENGTH_SHORT)
      return
    }
    if (via == "typed") setField(askItem, "")
    update()
  }

  private fun holdBegin() {
    if (holding) return
    val a = context() as? MainActivity ?: return
    withMic(a) { granted ->
      if (!granted || holding) return@withMic
      holding = true
      heardQuestion = ""
      update()
      SusLive.holdBegin(a, { heard -> heardQuestion = heard; refresh(R.id.btn_suslikLiveHold); update() }) { text ->
        holding = false
        heardQuestion = ""
        if (text.isNullOrBlank()) UI.showToast(tr("Didn't catch the question", "Не расслышал вопрос"), Toast.LENGTH_SHORT)
        else send(text, "voice")
        update()
      }
    }
  }

  /**
   * The microphone permission, then [then]. Telegram X's request calls back only when it had to ask: already granted,
   * it returns false and calls nothing.
   */
  private fun withMic(a: MainActivity, then: (Boolean) -> Unit) {
    if (!a.permissions().requestRecordAudioPermissions { then(it) }) then(true)
  }

  private fun holdEnd() {
    if (!holding) return
    SusLive.holdEnd()
  }

  // ---------------------------------------------------------------- taps

  override fun onClick(v: View) {
    val ctx = context()
    when (v.id) {
      R.id.btn_suslikLiveStart -> start()
      R.id.btn_suslikLiveStop -> SusLive.stop(ctx)
      R.id.btn_suslikLiveLang -> choose(listOf(tr("Automatic (English or Russian)", "Автоматически (английский или русский)"), tr("English", "Английский"), tr("Russian", "Русский"))) {
        SusLive.setLanguage(ctx, listOf("auto", "en", "ru")[it])
        update()
      }
      R.id.btn_suslikLiveOpen -> openMeeting(SusLive.room?.meetingId() ?: SusLive.companion?.meetingId() ?: SusLive.savedMeeting)
      R.id.btn_suslikLiveDone -> { SusLive.clearRoom(); update() }
      R.id.btn_suslikLivePackEn, R.id.btn_suslikLivePackRu -> {
        val tag = if (v.id == R.id.btn_suslikLivePackEn) "en-US" else "ru-RU"
        if (SusLiveLanguages.cached(tag) == SusLiveLanguages.Pack.AVAILABLE || SusLiveLanguages.cached(tag) == SusLiveLanguages.Pack.UNKNOWN) {
          SusLiveLanguages.download(ctx, tag) { update() }
          update()
        }
      }
      R.id.btn_suslikLiveProblem -> if (SusLive.earsStatus == SusLiveEars.Status.NO_PERMISSION) openSystem(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
    }
  }

  private fun start() {
    val a = context() as? MainActivity ?: return
    val go = {
      withMic(a) { granted ->
        if (!granted) {
          UI.showToast(tr("Суслик needs the microphone to hear the meeting", "Суслику нужен микрофон, чтобы слышать встречу"), Toast.LENGTH_LONG)
          return@withMic
        }
        if (!SusLive.startRoom(a)) UI.showToast(tr("Sign in to your server first", "Сначала войдите на сервер"), Toast.LENGTH_SHORT)
        update()
      }
    }
    when {
      SusLive.callActive(a) -> confirm(tr("You're on a call: Android keeps the microphone from other apps until it ends. Listen anyway?",
        "Идёт звонок: до его конца Android не даёт микрофон другим приложениям. Всё равно слушать?"), tr("Listen", "Слушать"), R.drawable.baseline_mic_24) { go() }
      SusLive.macLive -> confirm(tr("Your Mac is listening to a call. Starting here ends and saves that one.",
        "Ваш Mac слушает звонок. Если начать здесь, тот звонок закончится и сохранится."), tr("Start here", "Начать здесь"), R.drawable.baseline_mic_24) { go() }
      else -> go()
    }
  }

  private fun openMeeting(id: String?) {
    val a = context() as? MainActivity ?: return
    if (id.isNullOrEmpty()) return
    opened = id
    me.jagajaga.suslik.meetings.SusMeetings.openLink(a, id, null)
  }

  // ---------------------------------------------------------------- updates in place

  /** New rows against the shown ones: only what changed is touched (the ask field keeps its text and focus). */
  private fun update() {
    if (!ready) return
    val list = getRecyclerView()
    // Following the transcript only once he scrolled down to its end (not when the whole page fits or he is at the top).
    val atEnd = !list.canScrollVertically(1) && list.canScrollVertically(-1)
    val next = build()
    val items = adapter.items
    val oldKeys = keys
    val oldContents = contents
    var p = 0
    while (p < oldKeys.size && p < next.size && oldKeys[p] == next[p].key && oldContents[p] == next[p].content) p++
    var s = 0
    while (s < oldKeys.size - p && s < next.size - p && oldKeys[oldKeys.size - 1 - s] == next[next.size - 1 - s].key &&
      oldContents[oldKeys.size - 1 - s] == next[next.size - 1 - s].content) s++
    val oldMid = oldKeys.size - p - s
    val newMid = next.size - p - s
    if (items.size != oldKeys.size) {
      // Out of step (should not happen): everything again.
      adapter.setItems(next.map { it.item }, false)
    } else if (oldMid == newMid && (0 until oldMid).all { oldKeys[p + it] == next[p + it].key }) {
      for (i in 0 until newMid) items[p + i] = next[p + i].item
      if (newMid > 0) adapter.notifyItemRangeChanged(p, newMid)
    } else {
      for (i in 0 until oldMid) items.removeAt(p)
      if (oldMid > 0) adapter.notifyItemRangeRemoved(p, oldMid)
      for (i in 0 until newMid) items.add(p + i, next[p + i].item)
      if (newMid > 0) adapter.notifyItemRangeInserted(p, newMid)
    }
    remember(next)
    refreshStatus()
    // Following the transcript while he is at its end.
    if (atEnd && newMid > 0 && (SusLive.listening || SusLive.macLive)) list.post { if (ready) list.scrollToPosition(adapter.itemCount - 1) }
    // Saved: the meeting opens (once).
    val saved = SusLive.room?.takeIf { it.phase() == LiveSession.Phase.SAVED }?.meetingId()
    if (saved != null && saved != opened && isFocused) {
      opened = saved
      UI.post({ if (!isDestroyed) openMeeting(saved) }, 600)
    }
  }

  private var shownStatus: String? = null

  /** The elapsed time, redrawn only when its text changes (a list that never settles cannot be read by accessibility). */
  private fun refreshStatus() {
    val now = if (SusLive.room != null) statusTitle() else SusLive.companion?.let { macValue(it) }
    if (now == shownStatus) return
    shownStatus = now
    refresh(R.id.btn_suslikLiveStatus)
  }

  private val ticker = object : Runnable {
    override fun run() {
      if (isDestroyed) return
      if (SusLive.listening || SusLive.macLive) refreshStatus()
      UI.post(this, 1000)
    }
  }

  override fun onReady() {
    // Rows change in place as the meeting goes on: no item animations (they left a moving row drawn over another).
    getRecyclerView().itemAnimator = null
    SusLive.addListener(onChange)
    SusLive.follow()
    for (tag in listOf("en-US", "ru-RU")) SusLiveLanguages.check(context(), tag) { update() }
    UI.post(ticker, 1000)
    if (startWhenReady) {
      startWhenReady = false
      UI.post({ if (!isDestroyed && !SusLive.listening) start() }, 400)
    }
  }

  override fun onFocus() {
    super.onFocus()
    secure(true)
    update()
  }

  override fun onBlur() {
    super.onBlur()
    secure(false)
  }

  private fun secure(on: Boolean) {
    val w = context().window
    if (on && !SusDemo.isActive) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
  }

  override fun destroy() {
    super.destroy()
    secure(false)
    SusLive.removeListener(onChange)
    SusLive.unfollow()
    UI.removePendingRunnable(ticker)
    if (holding) SusLive.holdEnd()
  }

  /** Demo / CI: where the rows are, by what they show (smoke page "live"). */
  fun logWhere() {
    android.util.Log.i("Suslik", "live where: " + keys.joinToString(" "))
  }

  companion object {
    private const val TONE_NORMAL = 0
    private const val TONE_LIGHT = 1
    private const val TONE_RED = 2
    private const val MAX_LINES = 300
    /** Icons of the quick actions, in [LiveQuick] order: questions, catch up, summary, action items. */
    private val QUICK_ICONS = intArrayOf(R.drawable.baseline_help_outline_24, R.drawable.baseline_history_24,
      R.drawable.baseline_description_24, R.drawable.baseline_playlist_add_check_24)

    /** Opens the screen over what is shown ([start]: and starts listening: the quick-settings tile). */
    fun open(activity: MainActivity, start: Boolean = false, attempt: Int = 0) {
      val nav = activity.navigation() ?: return
      if ((nav.isAnimating || nav.headerView?.isAnimating == true) && attempt < 20) {
        // Mid-transition (a page still opening): pushing now would be dropped.
        UI.post({ open(activity, start, attempt + 1) }, 150)
        return
      }
      val current = nav.currentStackItem as? SusLiveController
      if (current != null) {
        if (start && !SusLive.listening) current.start()
        return
      }
      val c = SusLiveController(activity, activity.currentTdlib())
      if (start) c.startOnOpen()
      nav.navigateTo(c)
    }
  }
}

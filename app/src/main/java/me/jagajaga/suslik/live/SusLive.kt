/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.live

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import me.jagajaga.suslik.core.DemoLive
import me.jagajaga.suslik.core.LiveJournal
import me.jagajaga.suslik.core.LiveSession
import me.jagajaga.suslik.core.LiveTranscript
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.settings.SusDemo

/**
 * The live meeting assistant on the phone (the design notes; gateway docs/API.md "Live meeting assistant").
 *
 *  - **In the room** (in-person meeting, the phone on the table): [startRoom] hears the room through the microphone in a
 *    foreground service ([SusLiveService]), Android's on-device recognizer writes it down ([SusLiveEars]), and the words
 *    go to the gateway's live session ([LiveSession], mode room: speakers are not told apart). He asks by typing or
 *    holding the mic; Stop makes the Meetings entry.
 *  - **Following the Mac** (companion): while a call is live on his Mac, [follow] shows the same transcript and answer
 *    cards here and lets him ask from the phone.
 *
 * Phone calls cannot be heard: Android gives a call's sound to no other app and silences the microphone for other apps
 * during a call ([callActive]); the screen says so and offers following the Mac instead.
 *
 * Transcript only: no sound is ever kept or sent anywhere but to the recognizer on the phone. The words of a room are
 * kept on the phone ([LiveJournal], app-private files/live/) until the gateway says the meeting is saved: a gateway
 * restart, a dead network or the app being killed lose nothing. A room stopped while the server is away keeps trying
 * (the service while it lasts, then [SusLiveSaveWorker]); journals left by a killed app are saved at the next start.
 */
// feature: live.session
object SusLive {
  private val main = Handler(Looper.getMainLooper())
  private val listeners = LinkedHashSet<() -> Unit>()

  /** The in-person session of this phone, while it runs or saves. */
  @Volatile var room: LiveSession? = null
    private set
  /** Following the owner's other device (the Mac), while a screen shows it. */
  var companion: LiveSession? = null
    private set
  private var followers = 0
  private var transcript: LiveTranscript? = null
  private var ears: SusLiveEars? = null
  private var demoEars: Runnable? = null
  var earsStatus: SusLiveEars.Status = SusLiveEars.Status.STOPPED
    private set
  /** elapsedRealtime when the room began (for the elapsed time on screen and in the notification's chronometer). */
  var roomStartedAt = 0L
    private set
  /** The last meeting the room became (Saved · Open). */
  var savedMeeting: String? = null
    private set
  private var demoClock = 0.0
  /** Where rooms keep their words until the gateway has them (set at app start). */
  private var journals: LiveJournal.Dir? = null
  /** Ended rooms still being saved, oldest first; a new room starts its session only after them (one open per owner). */
  private val saves = ArrayDeque<LiveSession>()
  /** elapsedRealtime when Stop was pressed (the service hands the wait over to the worker after a while). */
  var stoppedAt = 0L
    private set

  fun addListener(l: () -> Unit) { listeners.add(l) }
  fun removeListener(l: () -> Unit) { listeners.remove(l) }
  private fun changed() = main.post { listeners.toList().forEach { it() } }

  val listening: Boolean get() = room?.let { !it.ended() && (it.phase() == LiveSession.Phase.IDLE || it.phase() == LiveSession.Phase.CONNECTING || it.phase() == LiveSession.Phase.OPEN) } == true
  val saving: Boolean get() = room?.phase() == LiveSession.Phase.SAVING
  /** The room had its session and lost the connection: reconnecting (its words wait on the phone). */
  val reconnecting: Boolean get() = room?.let { !it.connected() && it.begun() && it.sessionId() != null && !it.stopped() } == true
  /** Following the Mac and the socket is down: reconnecting (it joins again). */
  val companionReconnecting: Boolean get() = companion?.let { !it.connected() && it.sessionId() != null } == true

  /** Seconds since the room began. */
  fun elapsed(): Double = when {
    roomStartedAt == 0L -> 0.0
    demoStill -> demoClock // the demo's captures: a clock that stands still, so the page settles for the screenshot
    else -> demoClock + (SystemClock.elapsedRealtime() - roomStartedAt) / 1000.0
  }
  private var demoStill = false

  /** What the recognizer is hearing now (the line in progress). */
  fun inProgress(): String = transcript?.let { (it.heldText() + " " + it.partialText()).trim() } ?: ""

  fun restarts(): Int = transcript?.restarts() ?: 0
  fun gapSeconds(): Double = transcript?.gapSeconds() ?: 0.0
  fun fed(): Boolean = ears?.fed ?: true
  fun cloud(): Boolean = ears?.cloud ?: false

  // ---------------------------------------------------------------- preferences

  /** auto | en | ru */
  fun language(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("lang", "auto") ?: "auto"

  fun setLanguage(ctx: Context, lang: String) {
    ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lang", lang).apply()
    room?.setLang(lang)
    ears?.switchTo(lang)
    changed()
  }

  /** The language the recognizer starts in when it is "auto": the phone's. */
  fun phoneLanguage(): String = if (java.util.Locale.getDefault().language == "ru") "ru" else "en"

  /** The recognizer's language now (en / ru). */
  fun hearing(ctx: Context): String = ears?.language?.substring(0, 2) ?: language(ctx).let { if (it == "auto") phoneLanguage() else it }

  // ---------------------------------------------------------------- calls

  /**
   * A phone or app call is on (Telegram, WhatsApp, Zoom, Meet…): Android hands the call's sound to no other app and
   * silences the microphone for other apps while it lasts, so the phone cannot hear it.
   */
  fun callActive(ctx: Context): Boolean {
    if (SusDemo.isActive) return demoCall
    val m = ctx.getSystemService(AudioManager::class.java)?.mode ?: return false
    return m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_CALL_SCREENING ||
      m == AudioManager.MODE_CALL_REDIRECT || m == AudioManager.MODE_COMMUNICATION_REDIRECT
  }
  var demoCall = false

  // ---------------------------------------------------------------- the room

  private fun connector(): LiveSession.Connector? {
    if (SusDemo.isActive) return DemoLive.INSTANCE
    val server = SusEngine.sessionServer() ?: return null
    val token = SusEngine.sessionToken() ?: return null
    return SusLiveSocket(server, token)
  }

  private val scheduler = LiveSession.Scheduler { ms, r -> main.postDelayed(r, ms) }

  /**
   * For saves that may begin before the stored sign-in is loaded (app start, the worker): each connect looks the
   * session up again; none yet (or the demo) → a failed connection, tried again with the backoff.
   */
  private val laterConnector = LiveSession.Connector { link ->
    val c = if (SusDemo.isActive) null else connector()
    c?.connect(link) ?: run {
      main.postDelayed({ link.onClosed(1006, "not signed in yet") }, 100)
      object : LiveSession.Socket {
        override fun send(text: String): Boolean = false
        override fun close() {}
      }
    }
  }

  // ---------------------------------------------------------------- kept on the phone

  /** At app start: the journals' folder; a room the app was killed in (or before it was saved) is saved now. */
  @JvmStatic
  fun install(ctx: Context) {
    val app = ctx.applicationContext
    journals = LiveJournal.Dir(java.io.File(app.filesDir, "live"))
    if (hasPending()) {
      Log.i("Suslik", "live: ${journals?.pending()?.size} meeting(s) kept on the phone, saving")
      SusLiveSaveWorker.schedule(app)
      main.postDelayed({ resumePending(app) }, 2000)
    }
  }

  /** A stopped meeting's words are still on the phone, waiting for the gateway (any thread: reads the folder). */
  fun hasPending(): Boolean {
    val hearing = room?.takeIf { listening }?.journalId()
    return journals?.pending()?.any { it.localId() != hearing } == true
  }

  /** Saves every journal no session of this process is working on (main thread). */
  fun resumePending(ctx: Context) {
    val dir = journals ?: return
    if (SusDemo.isActive) return
    val app = ctx.applicationContext
    val busy = (saves + listOfNotNull(room)).filter { !it.stopped() }.mapNotNull { it.journalId() }.toSet()
    for (j in dir.pending()) {
      if (j.localId() in busy) continue
      val s = LiveSession.restore(j, laterConnector, scheduler) ?: continue
      s.setListener { onSessionChange(app, it) }
      saves.addLast(s)
      if (room == null || (!listening && !saving)) room = s // shown: Saving…
      Log.i("Suslik", "live: saving a meeting kept on the phone: $s")
    }
    kick()
    changed()
  }

  /** The oldest unfinished save runs; the room starts its own session once none is left (main thread). */
  private fun kick() {
    saves.removeAll { it.phase().let { p -> p == LiveSession.Phase.SAVED || p == LiveSession.Phase.DISCARDED || p == LiveSession.Phase.CLOSED || p == LiveSession.Phase.FAILED } }
    val head = saves.firstOrNull()
    if (head != null) {
      if (!head.begun()) head.start()
      return
    }
    room?.takeIf { !it.begun() }?.start()
  }

  private fun onSessionChange(ctx: Context, s: LiveSession) {
    if (s === room) onRoomChange(ctx, s) else changed()
    main.post { kick() }
  }

  /** Starts listening to the room (the caller has the microphone permission). False when not signed in. */
  // feature: live.room
  fun startRoom(ctx: Context): Boolean {
    if (listening) return true
    val c = connector() ?: return false
    val app = ctx.applicationContext
    savedMeeting = null
    val lang = language(app)
    // The last room still being saved (the server away) keeps trying in the queue; this one's session comes after it.
    room?.takeIf { it.ended() && it.phase() == LiveSession.Phase.SAVING && it !in saves }?.let { saves.addFirst(it) }
    val journal = if (SusDemo.isActive) null else journals?.create(lang, APP, "room")
    val s = LiveSession.room(lang, APP, c, scheduler, journal)
    s.setListener { onSessionChange(app, it) }
    val t = LiveTranscript("room") { seg -> s.segment(seg) }
    room = s
    transcript = t
    roomStartedAt = SystemClock.elapsedRealtime()
    demoClock = 0.0
    demoStill = false
    kick()
    SusLiveService.start(app)
    if (SusDemo.isActive) startDemoEars(t) else {
      val e = SusLiveEars(app, object : SusLiveEars.Out {
        override fun partial(text: String, at: Double) { t.partial(text, at); changed() }
        override fun heard(text: String, t0: Double, t1: Double, lang: String) { t.fin(text, t0, t1, lang); changed() }
        override fun restarted(gapS: Double) { t.restarted(gapS); changed() }
        override fun status(st: SusLiveEars.Status) {
          earsStatus = st
          Log.i("Suslik", "live ears: $st")
          changed()
        }
      })
      ears = e
      e.start(lang, phoneLanguage())
    }
    tick()
    Log.i("Suslik", "live: room started ($lang)")
    changed()
    return true
  }

  private var lastShown = ""

  /** Held text goes out after a pause; the screen hears about it only when what it shows changed. */
  private fun tick() {
    main.postDelayed({
      val t = transcript ?: return@postDelayed
      if (!listening) return@postDelayed
      t.tick(ears?.clock() ?: elapsed())
      val shown = "${room?.lines()?.size}|${inProgress()}"
      if (shown != lastShown) { lastShown = shown; changed() }
      tick()
    }, 500)
  }

  /** Stop: the last words go out, then the gateway writes the meeting ([discard]: nothing kept). */
  fun stop(ctx: Context, discard: Boolean = false) {
    val s = room ?: return
    val now = ears?.clock() ?: elapsed()
    ears?.stop()
    ears = null
    demoEars?.let { main.removeCallbacks(it) }
    demoEars = null
    transcript?.finish(now)
    earsStatus = SusLiveEars.Status.STOPPED
    stoppedAt = SystemClock.elapsedRealtime()
    s.end(discard)
    // Until the gateway says saved, the worker comes back for it (also after the app is killed or the phone restarts).
    if (s.journalId() != null && hasPending()) SusLiveSaveWorker.schedule(ctx.applicationContext)
    Log.i("Suslik", "live: room stopped (${if (discard) "discard" else "save"}): $s")
    changed()
  }

  // feature: live.meeting
  private fun onRoomChange(ctx: Context, s: LiveSession) {
    when (s.phase()) {
      LiveSession.Phase.SAVED -> { savedMeeting = s.meetingId(); finishRoom(ctx) }
      LiveSession.Phase.DISCARDED, LiveSession.Phase.CLOSED -> finishRoom(ctx)
      LiveSession.Phase.FAILED -> if (ears != null || demoEars != null) main.post { stop(ctx) } else finishRoom(ctx)
      else -> {}
    }
    changed()
  }

  private fun finishRoom(ctx: Context) {
    main.post {
      SusLiveService.stop(ctx)
      roomStartedAt = 0L
    }
  }

  /** The room after it was saved or failed: the screen's Done. */
  fun clearRoom() {
    if (listening || saving) return
    room?.leave()
    room = null
    transcript = null
    changed()
  }

  // ---------------------------------------------------------------- following the Mac

  /** A screen that shows the Mac's session; the socket stays while any does. */
  // feature: live.companion
  fun follow() {
    followers++
    if (companion == null || companion?.phase() == LiveSession.Phase.CLOSED || companion?.phase() == LiveSession.Phase.FAILED) {
      val c = connector() ?: return
      val s = LiveSession.companion(c, scheduler)
      s.setListener { changed() }
      companion = s
      s.start()
    }
  }

  fun unfollow() {
    followers = maxOf(0, followers - 1)
    if (followers == 0) main.postDelayed({
      if (followers == 0) { companion?.leave(); companion = null; changed() }
    }, 3000)
  }

  /** The Mac (his other device) is live now. */
  val macLive: Boolean get() = companion?.phase() == LiveSession.Phase.OPEN && room == null

  // ---------------------------------------------------------------- asking

  /** The session a question goes to: this phone's room, else the Mac's. */
  fun asking(): LiveSession? = room?.takeIf { listening } ?: companion?.takeIf { it.phase() == LiveSession.Phase.OPEN }

  // feature: live.ask
  fun ask(text: String, via: String): Boolean {
    val s = asking() ?: return false
    return s.ask(text, via) != null
  }

  // feature: live.quick
  /** A quick action (suggest questions, catch up, summary so far, action items): the gateway writes the ask. */
  fun askQuick(action: me.jagajaga.suslik.core.LiveQuick, ru: Boolean): Boolean {
    val s = asking() ?: return false
    return s.askQuick(action, ru) != null
  }

  private var question: SusLiveQuestion? = null

  /** Hold to ask: the transcript pauses, the question is heard, release sends it. */
  fun holdBegin(ctx: Context, onText: (String) -> Unit, onDone: (String?) -> Unit) {
    question?.cancel()
    if (SusDemo.isActive) {
      val q = me.jagajaga.suslik.settings.tr("What did they say about the price?", "Что сказали про цену?")
      main.postDelayed({ onText(q) }, 300)
      question = SusLiveQuestion(ctx, hearing(ctx), {}, {}).also { demoQuestion = { onDone(q) } }
      return
    }
    ears?.pause()
    question = SusLiveQuestion(ctx.applicationContext, hearing(ctx), onText) { text ->
      question = null
      ears?.resume()
      onDone(text)
    }.also { it.begin() }
  }

  private var demoQuestion: (() -> Unit)? = null

  fun holdEnd() {
    demoQuestion?.let { demoQuestion = null; question = null; it(); return }
    question?.release()
  }

  // ---------------------------------------------------------------- the offline demo

  /** The demo's room: sample lines as if heard, a few at once and then one every few seconds, with partials. */
  private fun startDemoEars(t: LiveTranscript) {
    val ru = java.util.Locale.getDefault().language == "ru"
    DemoLive.INSTANCE.russian = ru
    val lines = if (ru) DEMO_RU else DEMO_EN
    demoClock = 0.0
    var at = 3.0
    val prefed = 6
    for (i in 0 until prefed) {
      t.fin(lines[i], at, at + 4, if (ru) "ru" else "en")
      at += 7.5
    }
    t.tick(at + 2)
    demoClock = at
    demoStill = true
    roomStartedAt = SystemClock.elapsedRealtime()
    earsStatus = SusLiveEars.Status.LISTENING
    var i = prefed
    val step = object : Runnable {
      override fun run() {
        if (!listening || i >= lines.size) return
        val words = lines[i].split(' ')
        t.partial(words.take(words.size / 2).joinToString(" "), elapsed())
        changed()
        main.postDelayed({
          if (!listening) return@postDelayed
          demoClock += 7.5
          val now = elapsed()
          t.fin(lines[i], now - 3, now, if (ru) "ru" else "en")
          i++
          changed()
          main.postDelayed(this, 2500)
        }, 1500)
      }
    }
    demoEars = step
    main.postDelayed(step, 2000)
  }

  /** Demo links (smoke page "live"): a room with a question asked, the Mac on a call, a call on the phone. */
  fun demo(ctx: Context, what: String) {
    if (!SusDemo.isActive) return
    when (what) {
      "room" -> {
        demoCall = false
        DemoLive.INSTANCE.macCall = false
        if (!listening) startRoom(ctx)
        main.postDelayed({ ask(me.jagajaga.suslik.settings.tr("How much do we have in total?", "Сколько у нас всего?"), "typed") }, 900)
      }
      "mac" -> {
        demoCall = false
        DemoLive.INSTANCE.russian = java.util.Locale.getDefault().language == "ru"
        DemoLive.INSTANCE.macCall = true
        if (listening) stop(ctx, discard = true)
        clearRoom()
        companion?.leave()
        companion = null
        if (followers > 0) { followers--; follow() }
      }
      "call" -> {
        demoCall = true
        DemoLive.INSTANCE.macCall = false
        if (listening) stop(ctx, discard = true)
        clearRoom()
        companion?.leave(); companion = null
        if (followers > 0) { followers--; follow() }
      }
      "idle" -> {
        demoCall = false
        DemoLive.INSTANCE.macCall = false
        if (listening) stop(ctx, discard = true)
        clearRoom()
        companion?.leave(); companion = null
        if (followers > 0) { followers--; follow() }
      }
      "stop" -> stop(ctx)
    }
    changed()
  }

  private const val PREFS = "suslik_live"
  private const val APP = "Android (in person)"

  private val DEMO_EN = listOf(
    "Thanks for coming in. Let's go through the budget for next quarter.",
    "We have two million in total, and marketing asks for six hundred thousand of it.",
    "That's more than last year. What changed?",
    "Mostly the new region. We want a launch event in March.",
    "Can we split it: four hundred now and two hundred after the first results?",
    "That works for us if the decision is made by Friday.",
    "Then let's put Friday as the deadline. Anna sends the plan by Wednesday.",
    "And the hiring budget stays as it is, eight people.",
    "Agreed. Let's meet again next Thursday to check the numbers.",
  )
  private val DEMO_RU = listOf(
    "Спасибо, что пришли. Давайте пройдёмся по бюджету на следующий квартал.",
    "Всего у нас два миллиона, и маркетинг просит из них шестьсот тысяч.",
    "Это больше, чем в прошлом году. Что изменилось?",
    "В основном новый регион. Мы хотим запуск в марте.",
    "Можно разделить: четыреста сейчас и двести после первых результатов?",
    "Нам подходит, если решение будет к пятнице.",
    "Тогда ставим пятницу сроком. Анна присылает план к среде.",
    "А бюджет на найм остаётся прежним, восемь человек.",
    "Договорились. Встречаемся в следующий четверг, сверим цифры.",
  )
}

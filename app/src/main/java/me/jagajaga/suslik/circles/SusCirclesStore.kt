/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import me.jagajaga.suslik.cache.SusCache
import me.jagajaga.suslik.core.GatewayError
import me.jagajaga.suslik.core.SusFunctions
import me.jagajaga.suslik.core.circles.AskCard
import me.jagajaga.suslik.core.circles.AskerHosts
import me.jagajaga.suslik.core.circles.AuditKeys
import me.jagajaga.suslik.core.circles.Chains
import me.jagajaga.suslik.core.circles.CircleLog
import me.jagajaga.suslik.core.circles.CircleWords
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.Digest
import me.jagajaga.suslik.core.circles.Outbox
import me.jagajaga.suslik.core.circles.Proto
import me.jagajaga.suslik.core.circles.SignedAnswers
import me.jagajaga.suslik.core.circles.Signing
import me.jagajaga.suslik.settings.SusDemo
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.drinkless.tdlib.TdApi
import org.json.JSONObject
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI

/**
 * Circles on this device (docs/CIRCLES.md §8.2, §15.2, §15.4): the genesis fingerprint it pinned at enrolment, its own
 * replay of the four chains (core [CircleLog], kept with the page cache and brought up to date from
 * GET /api/v1/logs), the asker host and the askers' credential keys the cards are checked against, and the signed
 * writes. Every write is one envelope signed with one biometric, and only what core [Signing] approved: it makes the
 * lines he reads from the change itself, or refuses. What can wait (decisions, narrowings and the other changes) is kept
 * on disk first, then sent by core [Outbox] ("Will send when you are online"), which needs no open screen and no second
 * tap; what needs the server first is refused offline with the answer's `words.needsServer`. Narrowings also go straight
 * to desk-gate on the asker host (the direct path), at the same moment.
 */
// feature: asks.list, asks.decide, logs.verify
object SusCirclesStore {
  private const val PREFS = "suslik_circles"
  private const val LOG_KEY = "circles-log"
  /** Where an older version kept the writes that waited. */
  private const val OLD_QUEUE_KEY = "circles-queue"

  private var log: CircleLog? = null
  /** The chains that went behind what this device saw at the last refresh (heads.behind), empty when none. */
  var behind: List<String> = emptyList()

  /** The server's parts that are not where this phone is, at the last refresh ([me.jagajaga.suslik.core.circles.Readers]). */
  var readers: List<me.jagajaga.suslik.core.circles.Readers.Problem> = emptyList()
    private set
  /** The last replay failed: nothing is decided until it verifies (card.failed's words on every card). */
  var logFailure: String? = null
    private set
  /** A demo reset since the last kept log: the kept one is not read (it is the old world's). */
  @Volatile private var demoFresh = false

  private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  init {
    inviteClusters()
  }

  /** The invite link's name is cut on ICU's extended grapheme clusters, the rule the page and the Mac app use. */
  fun inviteClusters() {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) me.jagajaga.suslik.core.circles.InviteName.clusters = java.util.function.Function { s -> icuClusters(s) }
  }

  @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.N)
  private fun icuClusters(s: String): IntArray {
    val g = android.icu.text.BreakIterator.getCharacterInstance()
    g.setText(s)
    val ends = ArrayList<Int>()
    var e = g.next()
    while (e != android.icu.text.BreakIterator.DONE) { ends += e; e = g.next() }
    return ends.toIntArray()
  }

  /** The owner's name from the last settings answer (owner_name): the invite link's name before the log has his. */
  fun ownerName(c: Context): String? = prefs(c).getString("owner_name", null)

  fun keepOwnerName(c: Context, name: String?) {
    if (!name.isNullOrEmpty()) prefs(c).edit().putString("owner_name", name).apply()
  }

  /** What the invite link's name starts with: the signed owner.name, else the settings answer's. */
  fun inviteName(c: Context): String = me.jagajaga.suslik.core.circles.InviteName.prefill(log(c), ownerName(c))

  /**
   * Whether this phone has joined circles (its genesis pinned): the one condition for the side menu's Circles badge and
   * for Circles opening the hub rather than the page that sets circles up ([SusCirclesHubController.page]). A phone that
   * has not (circles set up from the Mac, a reinstall) counts no questions it could not open.
   */
  fun joined(c: Context): Boolean = pinned(c) != null

  /** The pinned genesis fingerprint, or null before this device enrolled (or learnt it from a device that had). */
  fun pinned(c: Context): String? = if (SusDemo.isActive) me.jagajaga.suslik.core.circles.DemoCircles.fingerprint() else prefs(c).getString("pinned", null)

  fun pin(c: Context, fingerprint: String) {
    prefs(c).edit().putString("pinned", fingerprint).remove("keys_read").remove("agree_pubs").commit()
    log = null
    SusCache.forget(LOG_KEY)
  }

  /**
   * The asker hosts the state and askers answers named, first learned first ([AskerHosts]): every narrowing goes to each,
   * and only the first says the page has it.
   */
  fun hosts(c: Context): List<String> = if (SusDemo.isActive) listOf(me.jagajaga.suslik.core.circles.DemoCircles.HOST)
    else AskerHosts.known(prefs(c).getString("host", null), prefs(c).getString("hosts", null))

  /** The first asker host learned (origin and RP ID of every assertion, the host of every invitation link). */
  fun host(c: Context): String? = hosts(c).firstOrNull()

  /** A host the gateway names: added after those learned before it, never in the first one's place. */
  fun keepHost(c: Context, host: String?) {
    if (SusDemo.isActive) return
    val known = hosts(c)
    val now = AskerHosts.learn(known, host)
    if (now !== known) prefs(c).edit().putString("host", now.first()).putString("hosts", now.drop(1).joinToString("\n")).apply()
  }

  /** Whether this server has circles (the last state answer was not a 404): the side menu's Circles and Settings ▸ Circles show. */
  fun present(c: Context): Boolean = prefs(c).getBoolean("present", false) || SusDemo.isActive && me.jagajaga.suslik.core.circles.DemoCircles.fingerprint() != null

  fun keepPresent(c: Context, on: Boolean) {
    prefs(c).edit().putBoolean("present", on).apply()
  }

  /**
   * Whether this server has circles: GET /api/v1/circles/state. A 404 (no circles module) or 403 forgets everything
   * and hides the rows. [done] true when that changed what shows.
   */
  fun probe(c: Context, done: (Boolean) -> Unit) {
    val before = present(c)
    me.jagajaga.suslik.ui.SusApi.callCoded("GET", Circles.STATE, null) { text, e ->
      when {
        text != null -> runCatching { JSONObject(text) }.getOrNull()?.let { o ->
          keepPresent(c, true)
          keepHost(c, o.optString("asker_host").takeIf { o.opt("asker_host") is String })
          // the side menu's badge: the open asks counted as the Questions tab counts them
          if (o.optString("genesis") == "done" && joined(c)) me.jagajaga.suslik.ui.SusApi.callCoded("GET", Circles.ASKS + "?state=open", null) { t, _ ->
            val asks = t?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@callCoded
            val arr = asks.optJSONArray("cards") ?: org.json.JSONArray()
            val now = System.currentTimeMillis()
            keepAsksWaiting(c, asks, (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { me.jagajaga.suslik.core.circles.AskCard.verify(it, log(c), keys(c), now, today()) })
          }
        }
        e != null && (e.status == 404 || e.status == 403) -> forget(c)
      }
      done(before != present(c))
    }
  }

  /** The side menu's Circles badge: [AsksCount.waiting] of the last Asks answer seen (the Questions tab's line counts the same). */
  fun asksWaiting(c: Context): Int = if (joined(c)) prefs(c).getInt("asks_waiting", 0) else 0

  /** Counts [asks] (an Asks answer) with the page's own function and keeps it for the badge; the count. */
  fun keepAsksWaiting(c: Context, asks: JSONObject, cards: List<me.jagajaga.suslik.core.circles.AskCard>): me.jagajaga.suslik.core.circles.AsksCount {
    val collapsed = asks.optJSONArray("collapsed")
    val ids = ArrayList<String>()
    if (collapsed != null) for (i in 0 until collapsed.length()) collapsed.optJSONObject(i)?.optJSONArray("asks")?.let { a -> for (j in 0 until a.length()) a.optString(j).takeIf { it.isNotEmpty() }?.let { ids += it } }
    val count = me.jagajaga.suslik.core.circles.AsksCount.of(cards, ids) { waiting(c, it) }
    if (count.waiting != asksWaiting(c)) {
      prefs(c).edit().putInt("asks_waiting", count.waiting).apply()
      UI.post { asksWaitingListeners.forEach { it() } }
    }
    return count
  }

  val asksWaitingListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

  /**
   * What this device saw and answered of the digest's questions, and the calendars' names from them ([Digest.Memory]),
   * kept between runs: an older question never comes back, and an answered one is not asked twice.
   */
  fun digestMemory(c: Context): Digest.Memory {
    val key = if (SusDemo.isActive) "digest_demo" else "digest_memory"
    digestMemory?.takeIf { it.first == key }?.let { return it.second }
    return Digest.Memory.parse(prefs(c).getString(key, null)).also { digestMemory = key to it }
  }

  fun keepDigestMemory(c: Context) {
    digestMemory?.let { (key, m) -> prefs(c).edit().putString(key, m.toJson()).apply() }
  }

  /** [w] was refused: when it answered a digest question, that question may be asked again. */
  fun askAgain(c: Context, w: Circles.Write) {
    if (!w.about.startsWith(Digest.ABOUT)) return
    Digest.refused(digestMemory(c), w.about)
    keepDigestMemory(c)
  }

  private var digestMemory: Pair<String, Digest.Memory>? = null

  /**
   * The words of every circles answer seen (the server sends them whole, in his language), kept for what is said away
   * from such an answer: a signature asked for on the Memory page, or put off.
   */
  fun keepWords(c: Context, answer: JSONObject?) {
    val now = answer?.optJSONObject("words") ?: return
    val kept = keptWords(c)
    val changed = now.keys().asSequence().filter { now.optString(it) != kept.optString(it) }.toList()
    if (changed.isEmpty()) return
    for (k in changed) kept.put(k, now.opt(k))
    prefs(c).edit().putString("words", kept.toString()).apply()
  }

  private var keptWords: JSONObject? = null

  private fun keptWords(c: Context): JSONObject =
    keptWords ?: (prefs(c).getString("words", null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()).also { keptWords = it }

  /** [key] in the words kept ([keepWords]); null when no answer has had it. */
  fun word(c: Context, key: String): String? = keptWords(c).optString(key).takeIf { it.isNotBlank() }

  val words: CircleWords get() = CircleWords.of(java.util.Locale.getDefault().toLanguageTag())

  /**
   * This device's state from the last approvers answer (GET /v1/approvers): while a recovery is removing it, it is
   * suspended until the revocation's effective_at, and may sign only [Circles.SUSPENDED_OPS].
   */
  fun keepApprovers(c: Context, answer: JSONObject) {
    val st = Circles.approverState(answer, SusApproverKey.keyId())
    val until = if (st?.state == "suspended") (if (st.until > 0) st.until else Long.MAX_VALUE) else 0L
    prefs(c).edit().putLong("suspended_until", until).apply()
  }

  /** Until when (ms) this device is suspended; 0 when it is not, or no longer. */
  fun suspendedUntil(c: Context): Long = prefs(c).getLong("suspended_until", 0L).takeIf { it > System.currentTimeMillis() } ?: 0L

  fun suspended(c: Context): Boolean = suspendedUntil(c) > 0

  // ---------------------------------------------------------------- the log

  fun log(c: Context): CircleLog? {
    val fp = pinned(c) ?: return null
    log?.takeIf { it.pinned == fp }?.let { return it }
    SusCache.init(c)
    // after a demo reset the kept log is the old world's until a refresh writes the new one: SusCache.forget deletes
    // the file on its writer thread, so a read straight after it can still find it (askers #11 "does not follow")
    val kept = if (demoFresh) null else SusCache.read(LOG_KEY)?.text?.let { runCatching { CircleLog.fromJson(JSONObject(it)) }.getOrNull() }
    return (kept?.takeIf { it.pinned == fp } ?: CircleLog(fp)).also { log = it }
  }

  /** Brings the log up to date (GET /api/v1/logs?since=…), replays it, and keeps it; [done] true when it verifies. */
  fun refresh(c: Context, tdlib: Tdlib, done: (Boolean) -> Unit) {
    val l = log(c) ?: return done(false)
    val since = if (l.verified()) "?since=" + l.since() else ""
    send(tdlib, "GET", Circles.LOGS + since, null, null) { json, e ->
      if (json == null) return@send done(l.verified())
      try {
        val m = l.merge(JSONObject(json))
        behind = m.behind
        logFailure = null
        // a refresh begun before a demo reset holds the old world's log: it is not kept over the new one
        if (l === log) {
          SusCache.write(LOG_KEY, l.toJson().toString())
          demoFresh = false
        }
        // this device's approver state (suspended while a recovery removes it), for what it may sign
        send(tdlib, "GET", Circles.APPROVERS, null, null) { a, _ -> a?.let { runCatching { keepApprovers(c, JSONObject(it)) } } }
        // whether every part of the server has what this phone verified: at every refresh, not only after a change of his
        send(tdlib, "GET", Circles.STATE, null, null) { s, _ ->
          val now = s?.let { runCatching { me.jagajaga.suslik.core.circles.Readers.problems(l, JSONObject(it), System.currentTimeMillis()) }.getOrNull() } ?: return@send
          if (l !== log) return@send
          val changed = readers.map { Triple(it.reader, it.kind, it.why) } != now.map { Triple(it.reader, it.kind, it.why) }
          readers = now
          if (changed) listener?.moved()
        }
        // a new audit key comes with the chain that names it: read before anything sealed to it is opened
        learnKeys(c, tdlib, false) { done(true) }
      } catch (x: Chains.ChainException) {
        if (l === log) logFailure = x.message
        android.util.Log.w("Suslik", "circles: the log does not verify: ${x.message}")
        done(false)
      } catch (x: Exception) {
        if (l === log) logFailure = x.message
        done(false)
      }
    }
  }

  /** The demo front desk started over (SusDemoLinks): the log kept from its last world would read as a fork. */
  fun demoReset(c: Context) {
    demoFresh = true
    log = null
    behind = emptyList()
    readers = emptyList()
    logFailure = null
    SusCache.init(c)
    SusCache.forget(LOG_KEY)
    if (SusDemo.isActive) {
      digestMemory = null
      prefs(c).edit().remove("digest_demo").remove("keys_read_demo").remove("agree_pubs_demo").remove("confirm_missed_demo").apply()
      outbox?.takeIf { it.first == "demo" }?.let { outbox = null }
      outboxFile(c, "demo").delete()
      own = null
      ownFile(c, "demo").delete()
      answersSigned = null
      signedFile(c, "demo").delete()
      SusCirclesEnrolController.forgetSetUp(c)
    }
  }

  /** Forgets everything circles kept (this server has no circles, or another account signed in). */
  fun forget(c: Context) {
    log = null
    SusCache.forget(LOG_KEY)
    keepPresent(c, false)
    own = null
    answersSigned = null
    server(c)?.let { ownFile(c, it).delete(); signedFile(c, it).delete() }
    SusCirclesEnrolController.forgetSetUp(c)
  }

  // ---------------------------------------------------------------- the audit keys (PROTOCOL.md §14)

  private fun keyed(name: String) = if (SusDemo.isActive) name + "_demo" else name

  /** The audit keys this device holds that the signed chain set: what is sealed for him opens with one of them. */
  fun auditSeeds(c: Context): List<ByteArray> = AuditKeys.known(log(c)?.state(), SusApproverKey.auditSeeds(c))

  /** Keeps [seed], drawn for a change about to be sent: its answer may never come, and then only this device knows it. */
  fun keepAuditSeed(c: Context, seed: ByteArray): Boolean =
    SusApproverKey.keepAuditSeeds(c, AuditKeys.kept(log(c)?.state(), SusApproverKey.auditSeeds(c) + seed))

  /**
   * The last verified copy of every device's key-agreement key, by its hash, and this device's own: the server may lose
   * one, and that never keeps a stolen device in.
   */
  private fun keptAgree(c: Context): Map<String, String> {
    val o = prefs(c).getString(keyed("agree_pubs"), null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    val out = HashMap<String, String>()
    o?.keys()?.forEach { out[it] = o.optString(it) }
    SusApproverKey.agreeSeed(c)?.let { me.jagajaga.suslik.core.circles.Seal.pub(it) }?.let { out[AuditKeys.agreeSha(it)] = it }
    return out
  }

  /** Each device's key-agreement key as far as it is known here, checked against the hash the signed chain names. */
  fun agreePubs(c: Context): Map<String, String> = log(c)?.state()?.let { AuditKeys.agreePubs(it, null, keptAgree(c).values) } ?: emptyMap()

  /**
   * The same for a change that wraps a new audit key for [need]: the copies kept here when they are enough (and [again] is
   * false), else the server's, waited for [KEYS_WAIT_MS] at most, since a device he removes must not wait for a list.
   */
  fun agreePubs(c: Context, tdlib: Tdlib, need: Set<String>, again: Boolean, done: (Map<String, String>) -> Unit) {
    val have = agreePubs(c)
    if (!again && have.keys.containsAll(need) || !me.jagajaga.suslik.cache.SusNet.online()) return done(have)
    var said = false
    val once = { if (!said) { said = true; done(agreePubs(c)) } }
    UI.post({ once() }, KEYS_WAIT_MS)
    learnKeys(c, tdlib, true) { once() }
  }

  private const val KEYS_WAIT_MS = 4000L

  /**
   * Reads this device's own wraps (GET /api/v1/approvers/audit-keys) when the approvers chain has grown since the last
   * time, or it lacks the key in force: the seeds that check out against the signed chain are kept beside those it has.
   */
  private fun learnKeys(c: Context, tdlib: Tdlib, always: Boolean, done: () -> Unit) {
    val st = log(c)?.state() ?: return done()
    val me = st.approvers[SusApproverKey.keyId()] ?: return done()
    val seq = st.seq("approvers")
    if (me.revoked() || !always && prefs(c).getLong(keyed("keys_read"), -1) == seq && !lacksKey(c, st)) return done()
    send(tdlib, "GET", Circles.AUDIT_KEYS, null, null) { json, _ ->
      val o = json?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@send done()
      val now = log(c)?.state() ?: return@send done()
      val agree = AuditKeys.agreePubs(now, o, keptAgree(c).values)
      prefs(c).edit().putString(keyed("agree_pubs"), JSONObject(agree.values.associateBy { AuditKeys.agreeSha(it) }).toString()).putLong(keyed("keys_read"), seq).apply()
      SusApproverKey.agreeSeed(c)?.let { seed ->
        val held = SusApproverKey.auditSeeds(c)
        val l = AuditKeys.learn(now, o, me.key, seed, held)
        if (!l.whole) android.util.Log.w("Suslik", "circles: an audit key for this device does not check out")
        val keep = AuditKeys.kept(now, held + l.seeds)
        if (keep.size != held.size || !keep.indices.all { keep[it].contentEquals(held[it]) }) SusApproverKey.keepAuditSeeds(c, keep)
      }
      done()
    }
  }

  private fun lacksKey(c: Context, st: Chains.State) = AuditKeys.missing(st, SusApproverKey.auditSeeds(c), System.currentTimeMillis())

  /** Whether this device approves and has read its wraps, and yet cannot open what is sealed now (audit_key.missing). */
  fun keyMissing(c: Context): Boolean {
    val st = log(c)?.state() ?: return false
    val me = st.approvers[SusApproverKey.keyId()] ?: return false
    return !me.revoked() && !suspended(c) && prefs(c).getLong(keyed("keys_read"), -1) == st.seq("approvers") && lacksKey(c, st)
  }

  // ---------------------------------------------------------------- the askers' keys

  private val credPubs = HashMap<String, MutableList<String>>()

  /** Keeps the credential keys a GET /api/v1/askers answer lists (each is checked against the chain before use). */
  fun keepAskers(c: Context, answer: JSONObject) {
    keepHost(c, answer.optString("host").takeIf { it.isNotEmpty() })
    val people = answer.optJSONArray("people") ?: return
    synchronized(credPubs) {
      credPubs.clear()
      for (i in 0 until people.length()) {
        val d = people.optJSONObject(i)?.optJSONArray("devices") ?: continue
        for (j in 0 until d.length()) {
          val o = d.optJSONObject(j) ?: continue
          val pub = o.optString("cred_pub").takeIf { it.isNotEmpty() && o.opt("cred_pub") is String } ?: continue
          credPubs.getOrPut(o.optString("asker")) { ArrayList() }.add(pub)
        }
      }
    }
  }

  fun keys(c: Context): AskCard.Keys = object : AskCard.Keys {
    override fun askerHost(): String? = host(c)
    override fun credPubs(asker: String): List<String> = synchronized(credPubs) { credPubs[asker]?.toList() ?: emptyList() }
  }

  // ---------------------------------------------------------------- requests

  /** One gateway call; [done] gets the answer, or the error (and its code). */
  fun send(tdlib: Tdlib, method: String, path: String, body: String?, idem: String?, done: (String?, GatewayError?) -> Unit) =
    send(tdlib.client(), method, path, body, idem, done)

  /** The same with no screen: the signed-in account's own client. */
  private fun call(method: String, path: String, body: String?, idem: String?, done: (String?, GatewayError?) -> Unit) =
    send(org.thunderdog.challegram.telegram.TdlibManager.instance().current().client(), method, path, body, idem, done)

  private fun send(client: org.drinkless.tdlib.Client, method: String, path: String, body: String?, idem: String?, done: (String?, GatewayError?) -> Unit) {
    if (SusDemo.isActive) android.util.Log.i("Suslik", "circles $method $path")
    val f = SusFunctions.Api(method, path, body, true)
    f.idempotencyKey = idem
    client.send(f) { res ->
      UI.post {
        val text = (res as? TdApi.Text)?.text
        if (text != null) return@post done(text, null)
        val e = res as? TdApi.Error
        done(null, GatewayError.of(e?.code ?: 0, e?.message.orEmpty()))
      }
    }
  }

  // ---------------------------------------------------------------- what waits to be sent

  /** What an open screen hears about the writes sent; none has to be open for them to go. */
  interface Listener : Outbox.Listener

  /** The open circles screen; null with none, when only what must be said is said. */
  var listener: Listener? = null
    set(v) {
      field = v
      outbox?.second?.listener(v ?: unattended)
    }

  /** With no circles screen open: a refusal is said all the same; a new signature waits until he opens one. */
  private val unattended = object : Listener {
    override fun sent(w: Circles.Write, json: String) {
      starter?.let { sayUnsent(it, w, json) }
    }
    override fun refused(w: Circles.Write, e: GatewayError) {
      starter?.let { askAgain(it, w) }
      UI.showToast(starter?.let { notApproverLine(it, e) } ?: Circles.refusalWords(e) ?: me.jagajaga.suslik.core.PlainReason.of(e.status, e.message), android.widget.Toast.LENGTH_LONG)
    }
    override fun resign(w: Circles.Write) = false
    override fun moved() {}
  }

  private var outbox: Pair<String, Outbox>? = null

  /** The server he is signed in to (the demo's is its own), null signed out. */
  private fun current(): String? = if (SusDemo.isActive) "demo" else me.jagajaga.suslik.core.SusEngine.signIn()?.server?.let { Proto.hx(it.toByteArray()).take(16) }

  /**
   * Whose writes these are: this server's (a new sign-in on it keeps them), or, signed out, the last one's: what narrows
   * still goes to the asker page, which needs no sign-in. Null before one was known.
   */
  private fun server(c: Context): String? {
    val now = current() ?: return prefs(c).getString("outbox_server", null)
    if (!SusDemo.isActive && prefs(c).getString("outbox_server", null) != now) prefs(c).edit().putString("outbox_server", now).apply()
    return now
  }

  /** A file of its own in the app's files, not the page cache, which is trimmed. */
  private fun outboxFile(c: Context, server: String) = java.io.File(c.filesDir, "circles-outbox-$server.json")

  /** This server's [Outbox], or null before the app knows its sign-in. */
  fun outbox(c: Context): Outbox? {
    val server = server(c) ?: return null
    outbox?.takeIf { it.first == server }?.let { return it.second }
    val app = c.applicationContext
    SusCache.init(app)
    val file = android.util.AtomicFile(outboxFile(app, server))
    val o = Outbox(object : Outbox.Disk {
      // an older version kept it with the page cache: taken over on the first read
      override fun read(): String? = runCatching { file.readFully().toString(Charsets.UTF_8) }.getOrNull() ?: SusCache.read(OLD_QUEUE_KEY)?.text

      override fun write(json: String) {
        try {
          val out = file.startWrite()
          try {
            out.write(json.toByteArray())
            file.finishWrite(out)   // to the disk itself (fsync), then in place of the old one
          } catch (e: java.io.IOException) {
            file.failWrite(out)
            throw e
          }
        } catch (e: java.io.IOException) {
          android.util.Log.e("Suslik", "circles: what waits could not be kept, it is sent all the same", e)
        }
      }
    }, object : Outbox.Net {
      // another server's sign-in is the current one now: this waits for its own. The login stays in memory
      override fun signIn(): String? = if (current() != server) null else if (SusDemo.isActive) server else me.jagajaga.suslik.core.SusEngine.signIn()?.token

      override fun server(w: Circles.Write, reply: Outbox.Reply) = call(w.method, w.path, w.body, w.idem) { json, e -> reply.done(json, e) }

      override fun hosts(): List<String> = hosts(app)

      override fun page(host: String, body: String, reply: Outbox.Reply) = postPage(host, body, reply)
    }, object : Outbox.Clock {
      override fun now(): Long = System.currentTimeMillis()

      override fun after(ms: Long, run: Runnable) = UI.post(run, ms)
    })
    o.listener(listener ?: unattended)
    outbox = server to o
    return o
  }

  /** Answers the server took note of and does not send (the ask changed, or it was refused): he is told, and his card and text stay. */
  fun sayUnsent(c: Context, w: Circles.Write, json: String) {
    if (w.path != Circles.DECISIONS) return
    if (signedAnswers(c).answered(w, json)) keepSignedAnswers(c)
    Circles.unsent(json).values.map { if (it == "changed") "result.changed" else "result.refused" }.distinct().mapNotNull { word(c, it) ?: words.said(it) }
      .takeIf { it.isNotEmpty() }?.let { UI.showToast(it.joinToString("\n"), android.widget.Toast.LENGTH_LONG) }
  }

  // ---------------------------------------------------------------- his own texts, not sent yet

  private var own: Pair<String, me.jagajaga.suslik.core.circles.OwnTexts>? = null

  private fun ownFile(c: Context, server: String) = java.io.File(c.filesDir, "circles-own-$server.json")

  /** What he typed for the asks of the server he is signed in to. */
  fun ownTexts(c: Context): me.jagajaga.suslik.core.circles.OwnTexts {
    val server = server(c).orEmpty()
    own?.takeIf { it.first == server }?.let { return it.second }
    val kept = runCatching { android.util.AtomicFile(ownFile(c, server)).readFully().toString(Charsets.UTF_8) }.getOrNull()
    return me.jagajaga.suslik.core.circles.OwnTexts.read(kept).also { own = server to it }
  }

  fun keepOwnTexts(c: Context) {
    val (server, texts) = own ?: return
    keepText(ownFile(c, server), texts.json())
  }

  private fun keepText(at: java.io.File, json: String) {
    val file = android.util.AtomicFile(at)
    try {
      val out = file.startWrite()
      try {
        out.write(json.toByteArray())
        file.finishWrite(out)
      } catch (e: java.io.IOException) {
        file.failWrite(out)
        throw e
      }
    } catch (e: java.io.IOException) {
      android.util.Log.e("Suslik", "circles: his text could not be kept", e)
    }
  }

  fun dropOwnTexts(c: Context, ask: String) {
    if (ownTexts(c).drop(ask)) keepOwnTexts(c)
  }

  // ---------------------------------------------------------------- what he signed as each answer

  private var answersSigned: Pair<String, SignedAnswers>? = null

  private fun signedFile(c: Context, server: String) = java.io.File(c.filesDir, "circles-signed-$server.json")

  /** The answers he signed on this phone for the asks of the server he is signed in to. */
  fun signedAnswers(c: Context): SignedAnswers {
    val server = server(c).orEmpty()
    answersSigned?.takeIf { it.first == server }?.let { return it.second }
    val kept = runCatching { android.util.AtomicFile(signedFile(c, server)).readFully().toString(Charsets.UTF_8) }.getOrNull()
    return SignedAnswers.read(kept).also { answersSigned = server to it }
  }

  private fun keepSignedAnswers(c: Context) {
    val (server, answers) = answersSigned ?: return
    keepText(signedFile(c, server), answers.json())
  }

  /** He signed [sends], each on its card of [cards]: their cards show it from now on, for the server's list has only the draft. */
  fun keepSigned(c: Context, cards: List<AskCard>, sends: List<AskCard.Send>) {
    val now = System.currentTimeMillis()
    cards.forEachIndexed { i, card -> signedAnswers(c).put(card, sends[i], now) }
    keepSignedAnswers(c)
  }

  /** Whether something about [about] (an ask, a person) waits to be sent. */
  fun waiting(c: Context, about: String): Boolean = outbox(c)?.waiting(about) == true

  /** How many approver changes an older version had queued were dropped since the last call (a screen says "Not sent" once). */
  fun takeDroppedApprover(c: Context): Int = outbox(c)?.takeDropped() ?: 0

  /**
   * What waits is sent at once when the app starts, when he comes back to it and when the network is back, whatever is
   * on screen ([Outbox.wake]); the app calls this once as it starts (MainActivity).
   */
  @JvmStatic
  fun start(context: Context) {
    val app = context.applicationContext
    SusCache.init(app)
    if (!started) {
      started = true
      UI.addStateListener(foreground)
      me.jagajaga.suslik.cache.SusNet.whenBack(::wake)
      // a cold start knows its sign-in only once the engine is ready; a new one sends what the old one was turned away with
      me.jagajaga.suslik.core.SusEngine.onEverySignIn { UI.post { outbox(app)?.signedIn() } }
    }
    starter = app
    wake()
  }

  private var started = false
  private var starter: Context? = null
  private val foreground = UI.StateListener { state -> if (state == UI.State.RESUMED) wake() }

  private fun wake() {
    val app = starter ?: return
    UI.post { outbox(app)?.wake() }
  }

  /** The direct narrowing path: the same signed envelope to desk-gate's /v1/narrow on the asker host, without the server. */
  private fun postPage(host: String, body: String, reply: Outbox.Reply) {
    if (SusDemo.isActive) {
      val on = me.jagajaga.suslik.cache.SusNet.online()
      android.util.Log.i("Suslik", "circles direct narrow to $host" + if (on) "" else ": offline")
      UI.post({ if (on) reply.done("{}", null) else reply.done(null, null) }, 300)
      return
    }
    val req = okhttp3.Request.Builder().url("https://$host${Circles.NARROW}").post(body.toRequestBody("application/json".toMediaType())).build()
    page.newCall(req).enqueue(object : okhttp3.Callback {
      override fun onFailure(call: okhttp3.Call, e: java.io.IOException) = UI.post { reply.done(null, null) }

      override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
        val (code, text) = response.use { it.code to runCatching { it.peekBody(4096).string() }.getOrNull() }
        // only desk-gate's own answer confirms; another 2xx is no answer, and is tried again
        UI.post { if (Outbox.took(code, text)) reply.done("{}", null) else if (code in 200..299) reply.done(null, null) else reply.done(null, GatewayError(code, "", "")) }
      }
    })
  }

  // a page that answers with another address is not the asker page: nothing signed is sent on
  private val page by lazy { okhttp3.OkHttpClient.Builder().followRedirects(false).callTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build() }

  // ---------------------------------------------------------------- signing

  /** A stop of his holds, at the server or only at the asker page: no answer goes out. */
  fun stopHolds(c: Context): Boolean = log(c)?.takeIf { it.verified() }?.stops(outbox(c)?.pageStops().orEmpty()).orEmpty().isNotEmpty()

  /** How a signature's lines are read: on the page he taps, or on a sheet of their own first. */
  enum class Read {
    /** A short change stands in the fingerprint prompt itself; a longer one on a sheet before it. */
    FITS,
    /** The page he taps shows every line already. */
    ON_PAGE,
    /** Always on a sheet first: what is signed is on no page. */
    SHEET,
  }

  /** The one maker of what may be signed ([Signing]), over this device's log; throws [Signing.Refused] without a verified one. */
  fun signing(c: Context, answer: JSONObject?): Signing = Signing(log(c), words) { key ->
    answer?.optJSONObject("words")?.optString(key)?.takeIf { it.isNotBlank() } ?: word(c, key)
  }

  /** Nothing is signed: why, in the server's words. */
  fun sayRefused(c: Context, e: RuntimeException) {
    android.util.Log.w("Suslik", "circles: not signed: ${e.message}")
    if ((e as? Signing.Refused)?.code == "no_log") banner(c)?.let { return UI.showToast(it, android.widget.Toast.LENGTH_LONG) }
    val key = if ((e as? Signing.Refused)?.code == Signing.UNSIGNED_NAME) "grant.unnamed" else "grant.unshown"
    UI.showToast(word(c, key) ?: word(c, "result.refused") ?: c.getString(org.thunderdog.challegram.R.string.Cancelled), android.widget.Toast.LENGTH_LONG)
  }

  /** A fingerprint he cancelled says so: nothing was signed and nothing sent. */
  private fun sayStopped(c: Context, why: SusApproverKey.Stop) = when (why) {
    SusApproverKey.Stop.KEY_GONE -> UI.showToast(word(c, "sign.keyGone") ?: words.get("banner.not_approver").orEmpty(), android.widget.Toast.LENGTH_LONG)
    else -> UI.showToast(word(c, "sign.cancelled") ?: c.getString(org.thunderdog.challegram.R.string.Cancelled), android.widget.Toast.LENGTH_LONG)
  }

  /** Shows [a]'s lines as [read] says, then asks for the fingerprint over [message]; [stopped] when he did not give it (said). */
  private fun approve(c: ViewController<*>, title: String, what: String, a: Signing.Approved, read: Read, message: () -> ByteArray?, stopped: () -> Unit, done: (ByteArray) -> Unit) {
    val ctx = c.context()
    val sign = {
      val m = message()
      if (m == null) stopped() else SusApproverKey.sign(c, title, what, if (SusSignSheet.fits(a)) a.text() else "", m, { why ->
        sayStopped(ctx, why)
        stopped()
      }, done)
    }
    if (read == Read.SHEET || read == Read.FITS && !SusSignSheet.fits(a)) SusSignSheet.show(c, title, a, {
      sayStopped(ctx, SusApproverKey.Stop.CANCELLED)
      stopped()
    }, sign) else sign()
  }

  /**
   * Signs [a] in one envelope (one biometric) and sends it: kept and sent by [outbox] when it can wait, at once when it
   * needs the server. [done] gets the answer once there is one (null when it was queued: the outbox sends it); [refused]
   * the error, null when this device may not sign; [stopped] when he did not give the fingerprint (said already).
   */
  fun signed(
    c: ViewController<*>, tdlib: Tdlib, title: String, what: String, a: Signing.Approved, method: String, path: String, about: String,
    read: Read, needsServer: Boolean, refused: (GatewayError?) -> Unit, stopped: () -> Unit, remake: Remake? = null, done: (String?) -> Unit,
  ) {
    val ctx = c.context()
    val l = log(ctx)
    val key = SusApproverKey.keyId()
    if (l == null || !l.verified() || key == null) return refused(null)
    // a removed device signs nothing: said before the fingerprint, and nothing is kept to be sent later
    if (removed(ctx)) return refused(null)
    // the senders refuse every answer while a stop holds, and one kept for later would come as a surprise
    if ((a.op == Circles.DECIDE || a.op == Circles.DECIDE1) && stopHolds(ctx)) {
      words.said("stop.detail")?.let { UI.showToast(it, android.widget.Toast.LENGTH_LONG) }
      return stopped()
    }
    // an approver change is never queued: it goes now or is refused (Circles.signedAtSend)
    val atSend = needsServer || Circles.signedAtSend(a.op, a.leaves)
    // what must go now is refused offline before it is signed, as the app's other server-only actions are (SusNet)
    if (atSend && !me.jagajaga.suslik.cache.SusNet.online()) return refused(GatewayError(0, "", "offline"))
    // a suspended device signs only stop.all, asker.revoke and asker.suspend: anything else is refused before signing
    if (suspended(ctx) && !Circles.suspendedMaySign(a.op, a.leaves)) return refused(null)
    if (atSend) return signAndSend(c, tdlib, Sending(title, what, a, method, path, about, read, remake, refused, stopped, done), null, System::currentTimeMillis, false, false, false)
    val box = outbox(ctx) ?: return refused(null)
    var prepared: Proto.Prepared? = null
    approve(c, title, what, a, read, { prepare(ctx, l, key, a, System.currentTimeMillis())?.also { prepared = it }?.message }, stopped) { sig ->
      box.add(Circles.Write(method, path, Circles.body(prepared!!.signed(sig), a.extra), about, a.text()))
      done(null)
    }
  }

  /** [a]'s envelope at the log's heads, its counter one this key never used; null when it cannot be one. */
  private fun prepare(c: Context, l: CircleLog, key: String, a: Signing.Approved, tsMs: Long): Proto.Prepared? = runCatching {
    Circles.prepare(l, a.op, key, SusApproverKey.nextCounter(c, l.maxCounter(key)), a.leaves, tsMs)
  }.onFailure { android.util.Log.w("Suslik", "circles: ${a.op} not signed", it) }.getOrNull()

  /**
   * Makes a change anew from the log as it is now, at [nowMs]: an approvers change wraps a key for the devices there are,
   * and its first wraps can be out of date ([again]: the server said so). [done] gets it, or why it is not to be signed.
   */
  fun interface Remake {
    fun make(again: Boolean, nowMs: Long, done: (Result<Signing.Approved>) -> Unit)
  }

  /** A change signed at send time: what it is, to sign it again for its one retry. */
  class Sending(
    val title: String, val what: String, val a: Signing.Approved, val method: String, val path: String, val about: String, val read: Read, val remake: Remake?,
    val refused: (GatewayError?) -> Unit, val stopped: () -> Unit, val done: (String?) -> Unit,
  ) {
    /** The same to be signed again as [again]: he read the lines when he gave the first signature; others than those stand on a sheet first. */
    fun again(again: Signing.Approved) = Sending(title, what, again, method, path, about, if (again.text() == a.text()) Read.ON_PAGE else Read.SHEET, remake, refused, stopped, done)
  }

  /**
   * Signs [s] (at [clock]'s time) and sends it at once; a narrowing goes straight to the asker page at the same moment
   * ([narrowing] is it, on its retry), its envelope alone: the page takes nothing beside it. A refusal gets one retry,
   * never two of a kind ([Circles.retry]): a 422 `clock` signs again at the server's time, a 409 `heads` replays the log
   * and signs again at the heads it returned once they are the ones this phone verified, a 422 `bad_wraps` reads the log
   * and the devices' keys again and wraps anew. Each is a new signature, so it may ask for a second biometric. After it, a
   * refusal is shown in the server's words.
   */
  private fun signAndSend(c: ViewController<*>, tdlib: Tdlib, s: Sending, narrowing: Outbox.Narrowing?, clock: () -> Long, clockTried: Boolean, headsTried: Boolean, wrapsTried: Boolean) {
    val ctx = c.context()
    val l = log(ctx)
    val key = SusApproverKey.keyId()
    if (l == null || !l.verified() || key == null) return s.refused(null)
    var prepared: Proto.Prepared? = null
    approve(c, s.title, s.what, s.a, s.read, { prepare(ctx, l, key, s.a, clock())?.also { prepared = it }?.message }, s.stopped) { sig ->
      val signed = prepared!!.signed(sig)
      val n = if (Circles.narrows(s.a.leaves)) outbox(ctx)?.direct(narrowing, Circles.body(signed, null), s.a.text(), s.about) else null
      send(tdlib, s.method, s.path, Circles.body(signed, s.a.extra), java.util.UUID.randomUUID().toString()) { json, e ->
        n?.let { outbox(ctx)?.atOnce(it, json != null, e) }
        if (json != null) return@send refresh(ctx, tdlib) { s.done(json) }
        val refusedAt = android.os.SystemClock.elapsedRealtime()
        when (Circles.retry(e, true, clockTried, headsTried, wrapsTried || s.remake == null)) {
          Circles.Retry.CLOCK -> signAndSend(c, tdlib, s.again(s.a), n, serverClock(e!!, refusedAt), true, headsTried, wrapsTried)
          Circles.Retry.HEADS -> refresh(ctx, tdlib) {
            val now = log(ctx)?.takeIf { it.verified() && Circles.headsAre(e!!.heads, Circles.heads(it)) } ?: return@refresh s.refused(e)
            val again = { a: Result<Signing.Approved> -> a.getOrNull()?.let { signAndSend(c, tdlib, s.again(it), n, clock, clockTried, true, wrapsTried) } ?: s.refused(e) }
            if (s.remake != null) s.remake.make(false, clock(), again) else again(runCatching { Signing.again(s.a, now) })
          }
          Circles.Retry.WRAPS -> refresh(ctx, tdlib) { ok ->
            if (!ok) return@refresh s.refused(e)
            s.remake!!.make(true, clock()) { a -> a.getOrNull()?.let { signAndSend(c, tdlib, s.again(it), n, clock, clockTried, headsTried, true) } ?: s.refused(e) }
          }
          else -> s.refused(e)
        }
      }
    }
  }

  /** The server's time from its 422 `clock` on, counted by what passes here, never by this device's wall clock. */
  private fun serverClock(e: GatewayError, refusedAt: Long): () -> Long = { Circles.retryTs(e.serverTime, refusedAt, android.os.SystemClock.elapsedRealtime()) }

  /**
   * Signs a queued write again, after a 409 `heads` at the current heads, or after a 409 `stale` at the version its
   * object has now (each its one retry): the log is replayed first, and the heads the server named must be ones this
   * phone verified ([Signing.again]); the changes and what he read of them stay. He reads them again: it can be hours
   * later. A stale one the log already has is done without a signature.
   */
  fun resignQueued(c: ViewController<*>, tdlib: Tdlib, w: Circles.Write, title: String) {
    val ctx = c.context()
    val box = outbox(ctx) ?: return
    refresh(ctx, tdlib) { ok ->
      val l = log(ctx)
      val key = SusApproverKey.keyId()
      if (!ok || l == null || !l.verified() || key == null || c.isDestroyed) return@refresh box.putOff(w)
      if (w.stale && w.alreadyIn(l)) return@refresh box.done(w)
      if (removed(ctx)) return@refresh box.drop(w, GatewayError(403, "", "not_approver"))
      val a = try { Signing.again(w, l) } catch (e: RuntimeException) {
        android.util.Log.w("Suslik", "circles: $w not signed again: ${e.message}")
        return@refresh box.drop(w, GatewayError(409, "", if (w.stale) "stale" else "heads"))
      }
      var prepared: Proto.Prepared? = null
      approve(c, title, title, a, Read.FITS, { prepare(ctx, l, key, a, System.currentTimeMillis())?.also { prepared = it }?.message }, { box.putOff(w) }) { sig ->
        box.resigned(w, Circles.body(prepared!!.signed(sig), a.extra))
      }
    }
  }

  /**
   * Sends a change the recovery key signed (no biometric: a rotation, a recovered device's add) at once, with the same
   * one retry of a kind: a 422 `clock` is signed again at the server's time by [signAt]; a 409 `heads`, when [replay]
   * brings the log [signAt] signs against up to date, is signed again at the heads it returned; after a 422 `bad_wraps`
   * it reads the devices' keys again too (its argument), and [signAt] wraps anew.
   */
  fun sendAtOnce(
    tdlib: Tdlib, method: String, path: String, body: String, signAt: (Long) -> String, replay: ((Boolean, (Boolean) -> Unit) -> Unit)?,
    heads: () -> Map<String, String>?, done: (String?, GatewayError?) -> Unit,
  ): Unit = sendAtOnce(tdlib, method, path, body, signAt, replay, heads, System::currentTimeMillis, false, false, false, done)

  private fun sendAtOnce(
    tdlib: Tdlib, method: String, path: String, body: String, signAt: (Long) -> String, replay: ((Boolean, (Boolean) -> Unit) -> Unit)?,
    heads: () -> Map<String, String>?, clock: () -> Long, clockTried: Boolean, headsTried: Boolean, wrapsTried: Boolean, done: (String?, GatewayError?) -> Unit,
  ) {
    send(tdlib, method, path, body, java.util.UUID.randomUUID().toString()) { json, e ->
      if (json != null) return@send done(json, null)
      val refusedAt = android.os.SystemClock.elapsedRealtime()
      val again = { at: () -> Long, ct: Boolean, ht: Boolean, wt: Boolean ->
        runCatching { signAt(at()) }.getOrNull()?.let { sendAtOnce(tdlib, method, path, it, signAt, replay, heads, at, ct, ht, wt, done) } ?: done(null, e)
      }
      when (Circles.retry(e, true, clockTried, headsTried || replay == null, wrapsTried || replay == null)) {
        Circles.Retry.CLOCK -> again(serverClock(e!!, refusedAt), true, headsTried, wrapsTried)
        Circles.Retry.HEADS -> replay!!.invoke(false) { _ ->
          if (Circles.headsAre(e!!.heads, heads())) again(clock, clockTried, true, wrapsTried) else done(null, e)
        }
        Circles.Retry.WRAPS -> replay!!.invoke(true) { ok -> if (ok) again(clock, clockTried, headsTried, true) else done(null, e) }
        else -> done(null, e)
      }
    }
  }

  /**
   * contours.set after a contour change (§5, the release path reads contour flags only from it): every contour of the
   * page as it is now, signed when it differs from the newest contours.set the verified log holds (and only on a device
   * that approves). One biometric; queued like any change.
   */
  // feature: contours.edit
  fun signContours(c: ViewController<*>, tdlib: Tdlib, page: me.jagajaga.suslik.core.Contours.Page?) {
    val ctx = c.context()
    val l = log(ctx) ?: return
    if (page == null || !l.verified() || deviceState(ctx) != me.jagajaga.suslik.core.circles.CircleLog.DeviceState.APPROVER) return
    val s = me.jagajaga.suslik.core.circles.Save.contours(l, page.contours) ?: return
    // each contour's row: its signed name, or the page's marked unverified (only while nothing gets looser), and its flags
    val a = try {
      contourSigning(ctx, null, page).change(s.op(), s.leaves, s.extra(), null)
    } catch (e: RuntimeException) {
      return sayRefused(ctx, e)
    }
    signed(c, tdlib, page.words.get(me.jagajaga.suslik.core.Contours.W_SAVE) ?: page.title, page.title, a,
      s.method, s.path, s.about, Read.FITS, false, { e -> e?.let { UI.showToast(notApproverLine(ctx, it) ?: me.jagajaga.suslik.core.PlainReason.of(it.status, it.message), android.widget.Toast.LENGTH_LONG) } }, {}) { }
  }

  /** [signing] for the contours' list: their names and flags are the Contours page's words, the rest [answer]'s. */
  fun contourSigning(c: Context, answer: JSONObject?, page: me.jagajaga.suslik.core.Contours.Page?): Signing = Signing(log(c), words) { k ->
    page?.words?.get(CONTOUR_FLAGS[k] ?: k) ?: answer?.optJSONObject("words")?.optString(k)?.takeIf { it.isNotBlank() } ?: word(c, k)
  }.contourHints(page?.contours?.associate { it.id to it.name })

  /** The Contours page's words for a contour's flags. */
  private val CONTOUR_FLAGS = mapOf("contour.never_out" to me.jagajaga.suslik.core.Contours.W_NEVER_OUT,
    "contour.quotable_ok" to me.jagajaga.suslik.core.Contours.W_QUOTABLE_OK, "contour.deleted" to me.jagajaga.suslik.core.Contours.W_DELETE)

  /** The day the owner is on, YYYY-MM-DD, for "no part about today". */
  fun today(): String = me.jagajaga.suslik.core.When.today()

  /** The device's approver state (the banner): its pin and its kept log, with this device's key; never a fetch. */
  fun deviceState(c: Context): CircleLog.DeviceState = Circles.deviceState(pinned(c), log(c), SusApproverKey.keyId(), System.currentTimeMillis())

  /**
   * The approver key this phone joins with: a new one once its own verified log says the old one was removed, since the
   * chain takes a key only once. Never because the server says so.
   */
  fun joiningKey(c: Context): String? = SusApproverKey.ensure(deviceState(c) == CircleLog.DeviceState.REVOKED)

  /** This device was removed, by its own verified log: it approves nothing any more. */
  fun removed(c: Context): Boolean = deviceState(c) == CircleLog.DeviceState.REVOKED

  /** The devices his recovery code removed that he was not asked about yet: each may still be signed in to Suslik. */
  fun lostDevices(c: Context): List<String> {
    val asked = prefs(c).getString("sign_out_asked", null).orEmpty().split(' ')
    return log(c)?.state()?.let { Chains.removedByRecovery(it, System.currentTimeMillis()) }.orEmpty().filter { it !in asked }
  }

  /** He chose a device to sign out, or hid the question: it does not come again for [keys]. */
  fun signOutAsked(c: Context, keys: List<String>) {
    val asked = prefs(c).getString("sign_out_asked", null).orEmpty().split(' ')
    prefs(c).edit().putString("sign_out_asked", (asked + keys).filter { it.isNotEmpty() }.distinct().joinToString(" ")).apply()
  }

  /** The numbers he tapped a wrong one for on this device ([ConfirmNumber.Missed]): never offered again. */
  fun missed(c: Context): me.jagajaga.suslik.core.circles.ConfirmNumber.Missed =
    me.jagajaga.suslik.core.circles.ConfirmNumber.Missed.parse(prefs(c).getString(keyed("confirm_missed"), null))

  /** He tapped a wrong number for [nonce]: kept at once, so leaving the screen gives no second try at the same three. */
  fun missedOne(c: Context, nonce: String) {
    val m = missed(c)
    m.add(nonce)
    prefs(c).edit().putString(keyed("confirm_missed"), m.toString()).commit()
  }

  /**
   * Why the server takes nothing from this device, in his language: the banner its own log gives, or, when the log does
   * not know yet, that it was removed. Null for any other refusal.
   */
  fun notApproverLine(c: Context, e: GatewayError): String? = if (!Circles.notApprover(e)) null else when (deviceState(c)) {
    CircleLog.DeviceState.NO_GENESIS, CircleLog.DeviceState.NOT_APPROVER -> banner(c)
    else -> words.get("banner.revoked")
  }

  /** The banner for that state (app-local words), or null when this device approves. */
  fun banner(c: Context, answerWords: JSONObject? = null): String? = if (suspended(c)) suspendedLine(c, answerWords) else when (deviceState(c)) {
    CircleLog.DeviceState.NO_GENESIS -> words.get("banner.no_genesis")
    CircleLog.DeviceState.NOT_APPROVER -> words.get("banner.not_approver")
    CircleLog.DeviceState.PROVISIONAL -> words.get("banner.provisional")
    CircleLog.DeviceState.REVOKED -> words.get("banner.revoked")
    CircleLog.DeviceState.ROTATION_PENDING -> log(c)?.state()?.pendingRotations?.lastOrNull()?.let {
      words.get("banner.rotation_pending", "date", me.jagajaga.suslik.core.When.day(it.effectiveMs / 1000))
    }
    CircleLog.DeviceState.APPROVER, CircleLog.DeviceState.UNKNOWN -> null
  }

  /** "Suspended until {date}: a recovery is removing it": the answer's line.approver.suspended, null without it. */
  fun suspendedLine(c: Context, answerWords: JSONObject?): String? {
    val until = suspendedUntil(c)
    val day = if (until in 1 until Long.MAX_VALUE) me.jagajaga.suslik.core.When.day(until / 1000) else ""
    return Circles.filled(answerWords?.optString("line.approver.suspended"), "date", day)
  }

  /** The head-behind alarm (app-local), or null. */
  fun alarm(): Pair<String, String>? {
    val chain = behind.firstOrNull() ?: return null
    val comp = words.component("desk-core")
    if (chain.isEmpty()) return null
    return (words.get("heads.behind.title") ?: return null) to (words.get("heads.behind.text", "component", comp) ?: "")
  }
}

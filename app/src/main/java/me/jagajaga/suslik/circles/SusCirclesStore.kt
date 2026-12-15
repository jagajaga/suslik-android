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
import me.jagajaga.suslik.core.circles.Chains
import me.jagajaga.suslik.core.circles.CircleLog
import me.jagajaga.suslik.core.circles.CircleWords
import me.jagajaga.suslik.core.circles.Circles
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
 * writes. Every write is one envelope signed with one biometric; what can wait (decisions, narrowings and the other
 * changes) is queued at once with its Idempotency-Key and sent oldest first, now or when the server can be reached
 * ("Will send when you are online"); what needs the server first is refused offline with the answer's
 * `words.needsServer`. Narrowings also go straight to desk-gate on the asker host (the direct path).
 */
// feature: asks.list, asks.decide, logs.verify
object SusCirclesStore {
  private const val PREFS = "suslik_circles"
  private const val LOG_KEY = "circles-log"
  private const val QUEUE_KEY = "circles-queue"

  private var log: CircleLog? = null
  private var queue: Circles.Queue? = null
  private var flushing = false
  /** The chains that went behind what this device saw at the last refresh (heads.behind), empty when none. */
  var behind: List<String> = emptyList()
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

  /** The pinned genesis fingerprint, or null before this device enrolled (or learnt it from a device that had). */
  fun pinned(c: Context): String? = if (SusDemo.isActive) me.jagajaga.suslik.core.circles.DemoCircles.fingerprint() else prefs(c).getString("pinned", null)

  fun pin(c: Context, fingerprint: String) {
    prefs(c).edit().putString("pinned", fingerprint).commit()
    log = null
    SusCache.forget(LOG_KEY)
  }

  /** The asker host from the last state or askers answer (origin and RP ID of every assertion). */
  fun host(c: Context): String? = if (SusDemo.isActive) me.jagajaga.suslik.core.circles.DemoCircles.HOST else prefs(c).getString("host", null)

  fun keepHost(c: Context, host: String?) {
    if (!host.isNullOrEmpty()) prefs(c).edit().putString("host", host).apply()
  }

  /** Whether this server has circles (the last state answer was not a 404): the Asks row and Settings ▸ Circles show. */
  fun present(c: Context): Boolean = prefs(c).getBoolean("present", false) || SusDemo.isActive && me.jagajaga.suslik.core.circles.DemoCircles.fingerprint() != null

  fun keepPresent(c: Context, on: Boolean) {
    prefs(c).edit().putBoolean("present", on).apply()
  }

  /** Settings ▸ Circles' title (the state answer's), kept for the Settings row. */
  fun circlesTitle(c: Context): String? = prefs(c).getString("circles_title", null)

  /**
   * Whether this server has circles: GET /api/v1/circles/state. A 404 (no circles module) or 403 forgets everything
   * and hides the rows; an answer keeps its title. [done] true when that changed what shows.
   */
  fun probe(c: Context, done: (Boolean) -> Unit) {
    val before = present(c) to circlesTitle(c)
    me.jagajaga.suslik.ui.SusApi.callCoded("GET", Circles.STATE, null) { text, e ->
      when {
        text != null -> runCatching { JSONObject(text) }.getOrNull()?.let { o ->
          keepPresent(c, true)
          o.optString("title").takeIf { it.isNotEmpty() }?.let { prefs(c).edit().putString("circles_title", it).apply() }
          keepHost(c, o.optString("asker_host").takeIf { o.opt("asker_host") is String })
          // the side menu's Asks row needs the Asks answer's own title once
          // and its badge: the open asks counted as the page counts them
          if (o.optString("genesis") == "done") me.jagajaga.suslik.ui.SusApi.callCoded("GET", Circles.ASKS + "?state=open", null) { t, _ ->
            val asks = t?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@callCoded
            keepAsksTitle(c, asks.optString("title"))
            val arr = asks.optJSONArray("cards") ?: org.json.JSONArray()
            val now = System.currentTimeMillis()
            keepAsksWaiting(c, asks, (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { me.jagajaga.suslik.core.circles.AskCard.verify(it, log(c), keys(c), now, today()) })
          }
        }
        e != null && (e.status == 404 || e.status == 403) -> forget(c)
      }
      done(before != (present(c) to circlesTitle(c)))
    }
  }

  /** The side menu's Asks badge: [AsksCount.waiting] of the last Asks answer seen (the page's line counts the same). */
  fun asksWaiting(c: Context): Int = prefs(c).getInt("asks_waiting", 0)

  /** Counts [asks] (an Asks answer) with the page's own function and keeps it for the badge; the count. */
  fun keepAsksWaiting(c: Context, asks: JSONObject, cards: List<me.jagajaga.suslik.core.circles.AskCard>): me.jagajaga.suslik.core.circles.AsksCount {
    val collapsed = asks.optJSONArray("collapsed")
    val ids = ArrayList<String>()
    if (collapsed != null) for (i in 0 until collapsed.length()) collapsed.optJSONObject(i)?.optJSONArray("asks")?.let { a -> for (j in 0 until a.length()) a.optString(j).takeIf { it.isNotEmpty() }?.let { ids += it } }
    val queue = queue(c)
    val count = me.jagajaga.suslik.core.circles.AsksCount.of(cards, ids) { queue.waiting(it) }
    if (count.waiting != asksWaiting(c)) {
      prefs(c).edit().putInt("asks_waiting", count.waiting).apply()
      UI.post { asksWaitingListeners.forEach { it() } }
    }
    return count
  }

  val asksWaitingListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

  /** The Asks answer's title, kept for the side menu's row (the server writes it). */
  fun asksTitle(c: Context): String? = prefs(c).getString("asks_title", null)

  fun keepAsksTitle(c: Context, title: String?) {
    if (!title.isNullOrEmpty()) prefs(c).edit().putString("asks_title", title).apply()
  }

  /** The newest digest item seq seen from a signer; an item not above it is refused (a replayed question). */
  fun lastDigestSeq(c: Context, signer: String): Long = prefs(c).getLong("digest_seq_$signer", 0L)

  fun keepDigestSeq(c: Context, signer: String, seq: Long) {
    if (seq > lastDigestSeq(c, signer)) prefs(c).edit().putLong("digest_seq_$signer", seq).apply()
  }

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
        done(true)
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
    logFailure = null
    SusCache.init(c)
    SusCache.forget(LOG_KEY)
  }

  /** Forgets everything circles kept (this server has no circles, or another account signed in). */
  fun forget(c: Context) {
    log = null
    SusCache.forget(LOG_KEY)
    keepPresent(c, false)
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
  fun send(tdlib: Tdlib, method: String, path: String, body: String?, idem: String?, done: (String?, GatewayError?) -> Unit) {
    if (SusDemo.isActive) android.util.Log.i("Suslik", "circles $method $path")
    val f = SusFunctions.Api(method, path, body, true)
    f.idempotencyKey = idem
    tdlib.client().send(f) { res ->
      UI.post {
        val text = (res as? TdApi.Text)?.text
        if (text != null) return@post done(text, null)
        val e = res as? TdApi.Error
        done(null, GatewayError.of(e?.code ?: 0, e?.message.orEmpty()))
      }
    }
  }

  fun queue(c: Context): Circles.Queue {
    SusCache.init(c)
    return queue ?: Circles.Queue.parse(SusCache.read(QUEUE_KEY)?.text).also { q ->
      queue = q
      // an approver change an older version queued: signed then, refused by desk-core now (its clock and ts rules)
      val gone = q.dropApproverChanges()
      if (gone.isNotEmpty()) {
        droppedApprover += gone.size
        saveQueue()
        android.util.Log.w("Suslik", "circles queue: dropped ${gone.size} approver change(s) queued by an older version: " + gone.joinToString { it.method + " " + it.path })
      }
    }
  }

  private var droppedApprover = 0

  /** How many queued approver changes [queue] dropped since the last call (a screen says "Not sent" once). */
  fun takeDroppedApprover(c: Context): Int {
    queue(c)
    return droppedApprover.also { droppedApprover = 0 }
  }

  private fun saveQueue() {
    queue?.let { SusCache.write(QUEUE_KEY, it.toJson()) }
  }

  /** What an open screen hears about the writes it queued. */
  interface Listener {
    fun sent(w: Circles.Write, json: String)
    fun refused(w: Circles.Write, e: GatewayError)
    /** A queued write a 409 `heads` refused waits to be signed again at the current heads ([resignQueued]). */
    fun resign(w: Circles.Write)
  }

  var listener: Listener? = null

  /** Sends what waits, oldest first; offline, it waits for the next try. */
  fun flush(c: Context, tdlib: Tdlib) {
    val q = queue(c)
    if (flushing) return
    val next = q.first() ?: return
    // it waits for its new signature at the current heads: an open screen asks for it (a biometric), once a session
    if (next.resign) {
      if (resignAsked.add(next.idem)) listener?.resign(next)
      return
    }
    flushing = true
    send(tdlib, next.method, next.path, next.body, next.idem) { json, e ->
      flushing = false
      if (json == null && e != null && Circles.unreachable(e.status, e.message)) return@send
      // a decision queued from before a restore: signed again once at the current heads; a queued change is never
      // signed again for its clock (only one sent at once is: atOnce false)
      if (json == null && Circles.retry(e, false, false, next.resigned) == Circles.Retry.HEADS) {
        q.replace(next, next.needsResign())
        saveQueue()
        return@send flush(c, tdlib)
      }
      q.done(next)
      saveQueue()
      if (json != null) listener?.sent(next, json) else if (e != null) listener?.refused(next, e)
      if (next.direct) postDirect(c, next.body)
      flush(c, tdlib)
    }
  }

  private val resignAsked = HashSet<String>()

  /**
   * Signs a queued write again at the current heads, after a 409 `heads` (its one retry): the log is replayed first,
   * so the heads are the ones this phone verified; the leaves and what rides beside them stay. Then what waits is sent.
   */
  fun resignQueued(c: ViewController<*>, tdlib: Tdlib, w: Circles.Write, title: String) {
    val ctx = c.context()
    refresh(ctx, tdlib) { ok ->
      val l = log(ctx)
      val key = SusApproverKey.keyId()
      if (!ok || l == null || !l.verified() || key == null) return@refresh
      val prepared = runCatching {
        Circles.prepare(l, Circles.opOf(w.body), key, SusApproverKey.nextCounter(ctx, l.maxCounter(key)), Circles.leavesOf(w.body))
      }.getOrNull() ?: return@refresh
      SusApproverKey.sign(c, title, title, prepared.message) { sig ->
        if (sig == null) return@sign
        val body = Circles.body(prepared.signed(sig), Circles.extraOf(w.body))
        if (queue(ctx).replace(w, w.resignedAs(body))) saveQueue()
        flush(ctx, tdlib)
      }
    }
  }

  /** The direct narrowing path: the same signed envelope to desk-gate's /v1/narrow on the asker host. */
  fun postDirect(c: Context, body: String) {
    val host = host(c) ?: return
    if (SusDemo.isActive) {
      android.util.Log.i("Suslik", "circles direct narrow to $host")
      return
    }
    Thread {
      runCatching {
        val client = okhttp3.OkHttpClient()
        val req = okhttp3.Request.Builder().url("https://$host${Circles.NARROW}")
          .post(body.toRequestBody("application/json".toMediaType())).build()
        client.newCall(req).execute().close()
      }
    }.start()
  }

  /**
   * Signs [leaves] in one envelope (one biometric) and sends it: queued when it can wait, at once when it needs the
   * server. [extra] rides beside the envelope (content rows, a blob, a text). [done] gets the answer once there is one
   * (null when it was queued for later, or refused: already said on screen through [refused]).
   */
  fun signed(
    c: ViewController<*>, tdlib: Tdlib, title: String, what: String, op: String, leaves: List<Map<String, Any?>>,
    extra: Map<String, Any?>?, method: String, path: String, about: String, direct: Boolean, needsServer: Boolean,
    refused: (GatewayError?) -> Unit, done: (String?) -> Unit,
  ) {
    val ctx = c.context()
    val l = log(ctx)
    val key = SusApproverKey.keyId()
    if (l == null || !l.verified() || key == null) return refused(null)
    // an approver change is never queued: it goes now or is refused (Circles.signedAtSend)
    @Suppress("UNCHECKED_CAST")
    val atSend = needsServer || Circles.signedAtSend(op, leaves as List<Map<String, Any>>)
    // what must go now is refused offline before it is signed, as the app's other server-only actions are (SusNet)
    if (atSend && !me.jagajaga.suslik.cache.SusNet.online()) return refused(GatewayError(0, "", "offline"))
    // a suspended device signs only stop.all, asker.revoke and asker.suspend: anything else is refused before signing
    @Suppress("UNCHECKED_CAST")
    if (suspended(ctx) && !Circles.suspendedMaySign(op, leaves as List<Map<String, Any>>)) return refused(null)
    @Suppress("UNCHECKED_CAST")
    if (atSend) return signAndSend(c, tdlib, Sending(title, what, op, leaves as List<Map<String, Any>>, extra, method, path, direct, refused, done), null, false, false)
    val prepared = try {
      @Suppress("UNCHECKED_CAST")
      Circles.prepare(l, op, key, SusApproverKey.nextCounter(ctx, l.maxCounter(key)), leaves as List<Map<String, Any>>)
    } catch (e: Exception) {
      return refused(null)
    }
    SusApproverKey.sign(c, title, what, prepared.message) { sig ->
      if (sig == null) return@sign
      @Suppress("UNCHECKED_CAST")
      val body = Circles.body(prepared.signed(sig), extra as Map<String, Any>?)
      val w = Circles.Write(method, path, body, about, direct, false)
      queue(ctx).add(w)
      saveQueue()
      done(null)
      flush(ctx, tdlib)
    }
  }

  /** A change signed at send time: what it is, to sign it again for its one retry. */
  class Sending(
    val title: String, val what: String, val op: String, val leaves: List<Map<String, Any>>, val extra: Map<String, Any?>?,
    val method: String, val path: String, val direct: Boolean, val refused: (GatewayError?) -> Unit, val done: (String?) -> Unit,
  )

  /**
   * Signs [s] (at [tsMs], else now) and sends it at once. A refusal gets one retry, never two ([Circles.retry]): a 422
   * `clock` signs again at the server's time, a 409 `heads` replays the log and signs again at the heads it returned
   * once they are the ones this phone verified. Each is a new signature, so it may ask for a second biometric. After
   * it, a refusal is shown in the server's words.
   */
  fun signAndSend(c: ViewController<*>, tdlib: Tdlib, s: Sending, tsMs: Long?, clockTried: Boolean, headsTried: Boolean) {
    val ctx = c.context()
    val l = log(ctx)
    val key = SusApproverKey.keyId()
    if (l == null || !l.verified() || key == null) return s.refused(null)
    val prepared = try {
      Circles.prepare(l, s.op, key, SusApproverKey.nextCounter(ctx, l.maxCounter(key)), s.leaves, tsMs ?: System.currentTimeMillis())
    } catch (e: Exception) {
      return s.refused(null)
    }
    SusApproverKey.sign(c, s.title, s.what, prepared.message) { sig ->
      if (sig == null) return@sign
      @Suppress("UNCHECKED_CAST")
      val body = Circles.body(prepared.signed(sig), s.extra as Map<String, Any>?)
      send(tdlib, s.method, s.path, body, java.util.UUID.randomUUID().toString()) { json, e ->
        if (json != null) {
          if (s.direct) postDirect(ctx, body)
          return@send refresh(ctx, tdlib) { s.done(json) }
        }
        val refusedAt = android.os.SystemClock.elapsedRealtime()
        when (Circles.retry(e, true, clockTried, headsTried)) {
          Circles.Retry.CLOCK -> signAndSend(c, tdlib, s, Circles.retryTs(e!!.serverTime, refusedAt, android.os.SystemClock.elapsedRealtime()), true, headsTried)
          Circles.Retry.HEADS -> refresh(ctx, tdlib) {
            val now = log(ctx)?.let { runCatching { Circles.heads(it) }.getOrNull() }
            if (Circles.headsAre(e!!.heads, now)) signAndSend(c, tdlib, s, null, clockTried, true) else s.refused(e)
          }
          else -> s.refused(e)
        }
      }
    }
  }

  /**
   * Sends a change the recovery key signed (no biometric: a rotation, a recovered device's add) at once, with the same
   * one retry, never two: a 422 `clock` is signed again at the server's time by [signAt]; a 409 `heads`, when [replay]
   * brings the log [signAt] signs against up to date, is signed again at the heads it returned.
   */
  fun sendAtOnce(
    tdlib: Tdlib, method: String, path: String, body: String, signAt: (Long) -> String, replay: ((((Boolean) -> Unit)) -> Unit)?,
    heads: () -> Map<String, String>?, clockTried: Boolean, headsTried: Boolean, done: (String?, GatewayError?) -> Unit,
  ) {
    send(tdlib, method, path, body, java.util.UUID.randomUUID().toString()) { json, e ->
      if (json != null) return@send done(json, null)
      val refusedAt = android.os.SystemClock.elapsedRealtime()
      when (Circles.retry(e, true, clockTried, headsTried || replay == null)) {
        Circles.Retry.CLOCK -> {
          val again = runCatching { signAt(Circles.retryTs(e!!.serverTime, refusedAt, android.os.SystemClock.elapsedRealtime())) }.getOrNull()
            ?: return@send done(null, e)
          sendAtOnce(tdlib, method, path, again, signAt, replay, heads, true, headsTried, done)
        }
        Circles.Retry.HEADS -> replay!!.invoke { _ ->
          val again = if (Circles.headsAre(e!!.heads, heads())) runCatching { signAt(System.currentTimeMillis()) }.getOrNull() else null
          if (again == null) done(null, e) else sendAtOnce(tdlib, method, path, again, signAt, replay, heads, clockTried, true, done)
        }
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
    val list = page.contours.map { k ->
      mapOf("id" to k.id, "version" to k.version.toLong(), "never_out" to (k.flag(me.jagajaga.suslik.core.Contours.NEVER_OUT)?.on == true),
        "quotable_ok" to (k.flag(me.jagajaga.suslik.core.Contours.QUOTABLE_OK)?.on == true), "separate_storage" to false, "deleted" to false)
    }
    @Suppress("UNCHECKED_CAST")
    val leaf = Circles.contoursSet(l, list as List<Map<String, Any>>)
    val now = l.state().latest("release", "contours")?.body()?.get("contours")
    if (now == leaf["body"].let { (it as Map<*, *>)["contours"] }) return
    signed(c, tdlib, page.words.get(me.jagajaga.suslik.core.Contours.W_SAVE) ?: page.title, page.title, "contours.set", listOf(leaf), null,
      "POST", Circles.CHANGES, "contours", false, false, { }) { }
  }

  /** The day the owner is on, YYYY-MM-DD, for "no part about today". */
  fun today(): String = me.jagajaga.suslik.core.When.today()

  /** The device's approver state (the banner): its pin and its kept log, with this device's key; never a fetch. */
  fun deviceState(c: Context): CircleLog.DeviceState = Circles.deviceState(pinned(c), log(c), SusApproverKey.keyId(), System.currentTimeMillis())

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
    return answerWords?.optString("line.approver.suspended")?.takeIf { it.isNotBlank() }?.replace("{date}", day)
  }

  /** The head-behind alarm (app-local), or null. */
  fun alarm(): Pair<String, String>? {
    val chain = behind.firstOrNull() ?: return null
    val comp = words.component("desk-core")
    if (chain.isEmpty()) return null
    return (words.get("heads.behind.title") ?: return null) to (words.get("heads.behind.text", "component", comp) ?: "")
  }
}

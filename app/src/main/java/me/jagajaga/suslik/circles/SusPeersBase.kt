/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.widget.Toast
import me.jagajaga.suslik.core.GatewayError
import me.jagajaga.suslik.core.PlainReason
import me.jagajaga.suslik.core.circles.CircleLog
import me.jagajaga.suslik.core.circles.Circles
import me.jagajaga.suslik.core.circles.Peers
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.ui.SusStrings
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.tool.UI

/**
 * Connected Susliks on this device (docs/CIRCLES.md §10.4, §15): whether this server has federation (GET /api/v1/peers
 * answers; a 404 or 403 hides every entry), kept for the Settings row, the Asks row and the person page.
 */
// feature: peers.pair, peers.revoke
object SusPeersStore {
  private const val PREFS = "suslik_peers"

  private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  fun present(c: Context): Boolean = if (SusDemo.isActive) SusCirclesStore.present(c) else prefs(c).getBoolean("present", false)

  fun probe(c: Context, done: (Boolean) -> Unit) {
    val before = present(c)
    me.jagajaga.suslik.ui.SusApi.callCoded("GET", Peers.PEERS, null) { text, e ->
      when {
        text != null -> prefs(c).edit().putBoolean("present", true).apply()
        e != null && (e.status == 404 || e.status == 403) -> prefs(c).edit().putBoolean("present", false).apply()
      }
      done(before != present(c))
    }
  }

  // ---------------------------------------------------------------- the pre-signed revocation (§10.7)

  /** The notice kept on this phone, exactly as it came (sealed by the keystore beside the approver key); null: none. */
  fun revocation(c: Context): String? = SusApproverKey.secret(c, "revocation")?.let { String(it, Charsets.UTF_8) }

  fun keepRevocation(c: Context, notice: String) = SusApproverKey.keepSecret(c, "revocation", notice.toByteArray(Charsets.UTF_8))

  /** The peers' endpoints the notice goes to: each one any peers list has named, kept beside it (never only the server's word at the time). */
  fun endpoints(c: Context): List<String> {
    val a = runCatching { org.json.JSONArray(prefs(c).getString("endpoints", "[]")) }.getOrNull() ?: return emptyList()
    return (0 until a.length()).mapNotNull { a.optString(it).takeIf { e -> Peers.noticeUrl(e) != null } }
  }

  /** Adds the endpoints of a peers list answer to those kept. */
  fun keepEndpoints(c: Context, answer: Map<String, Any>?) {
    val all = Peers.endpoints(endpoints(c), answer)
    prefs(c).edit().putString("endpoints", org.json.JSONArray(all).toString()).apply()
  }

  /**
   * Posts [notice], unchanged, to each endpoint's /notice: directly, never through the gateway (the server is the one
   * taken over). [done] gets how many answered 202, on the main thread. The demo posts nowhere and counts each.
   */
  fun sendRevocation(endpoints: List<String>, notice: String, done: (Int) -> Unit) {
    val urls = endpoints.mapNotNull { Peers.noticeUrl(it) }
    if (SusDemo.isActive) {
      urls.forEach { android.util.Log.i("Suslik", "demo revocation to $it") }
      return UI.post { done(urls.size) }
    }
    Thread {
      val client = okhttp3.OkHttpClient.Builder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
      val type = "application/json".toMediaType()
      val sent = urls.count { url ->
        runCatching {
          val req = okhttp3.Request.Builder().url(url).post(notice.toRequestBody(type)).build()
          client.newCall(req).execute().use { it.code == 202 }
        }.getOrDefault(false)
      }
      UI.post { done(sent) }
    }.start()
  }

  /** The gateway this app talks to, for the invite's link (its /peer page hands the code to the other owner's app). */
  fun server(): String? = if (SusDemo.isActive) "https://" + me.jagajaga.suslik.core.circles.DemoCircles.HOST.removePrefix("ask.")
    else me.jagajaga.suslik.core.SusEngine.sessionServer()
}

/**
 * What the Connected Susliks screens share. Their words are the app's own ([SusStrings]): the peer routes send none
 * (desk-core's frontdesk/peers.py: "the apps write the words around them"), and the safety-number screen is app-local
 * by §15.2. Who a peer belongs to comes from the verified askers chain ([Peers.bindings]), never from an answer's
 * `person`; names from the verified log. Every write is signed and needs the server: offline it is refused, plainly.
 */
abstract class SusPeersBase(context: Context, tdlib: Tdlib) : SusCirclesBase(context, tdlib) {
  protected fun s(id: Int): String = SusStrings.get(id)
  protected fun s(id: Int, vararg args: Any?): String = String.format(SusStrings.get(id), *args)

  protected fun log(): CircleLog? = SusCirclesStore.log(context())

  /** "Dana Kirsch's Suslik" from the verified binding; else its address, as the peers list gives it; else "A Suslik". */
  /** English's plural rule (SusStrings are English): "one" for 1, "other" for any other count. */
  protected fun one(n: Int): Boolean = me.jagajaga.suslik.core.circles.Plural.form("en", n.toLong()) == "one"

  protected fun peerName(fp: String?): String {
    val person = fp?.let { Peers.binding(log(), it)?.person } ?: return peerHost(fp) ?: s(SusStrings.PEER_UNNAMED)
    return s(SusStrings.PEER_OF, personName(person))
  }

  /** The address of [fp]'s Suslik ("fed.example.net") from the peers list on screen, or null. Only ever shown. */
  protected fun peerHost(fp: String?): String? {
    val a = answer?.optJSONArray("peers") ?: return null
    val p = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull { it.optString("fp") == fp } ?: return null
    return Peers.host(p.optString("endpoint"))
  }

  /** Every write here waits for nothing: it is sent at once, and refused offline ([Circles.Write.needsServer]). */
  protected fun write(
    title: String, op: String, leaves: List<Map<String, Any?>>, method: String, path: String, about: String,
    extra: Map<String, Any?>? = null, done: (String?) -> Unit,
  ) = signed(title, op, leaves, method, path, about, extra = extra, needsServer = true, wrapped = true, done = done)

  override fun refusedWrite(e: GatewayError?) {
    if (isDestroyed) return
    val offline = e != null && (Circles.unreachable(e.status, e.message) || e.status == 502 || e.status == 503)
    when {
      e == null -> SusCirclesStore.banner(context())?.let { UI.showToast(it, Toast.LENGTH_LONG) }
      offline -> UI.showToast(s(SusStrings.PEERS_NEEDS_SERVER), Toast.LENGTH_LONG)
      else -> UI.showToast(PlainReason.of(e.status, e.message), Toast.LENGTH_LONG)
    }
    load()
  }

  /**
   * "Whose Suslik is it?": someone the verified log names, or someone new (a name typed here, signed as person.name in
   * the same envelope). [picked] gets the person id, and the person.name leaf and its content row when new.
   */
  protected fun pickPerson(picked: (String, Circles.Named?) -> Unit) {
    val l = log() ?: return
    val people = l.people()
    val titles = people.map { personName(it) } + s(SusStrings.PEER_SOMEONE_NEW)
    pickOne(s(SusStrings.PEER_PICK_PERSON), titles, -1) { i ->
      if (i < people.size) picked(people[i], null)
      else ask(s(SusStrings.PEER_NAME), "") { name ->
        if (name.isEmpty()) return@ask false
        val id = Circles.newId("pe_")
        val n = Circles.personName(l, id, name)
        l.putContent(n.hash, name)
        picked(id, n)
        true
      }
    }
  }

  protected fun content(n: Circles.Named?): Map<String, Any?>? = n?.let { mapOf("content" to mapOf(it.hash to it.row)) }

  /** A JSON answer as the core's maps (dCBOR types: Long, String, Boolean, Map, List). */
  @Suppress("UNCHECKED_CAST")
  protected fun JSONObject.asMap(): Map<String, Any> = me.jagajaga.suslik.core.circles.Dcbor.fromJsonValue(this) as Map<String, Any>
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import me.jagajaga.meetingsync.Prefs
import me.jagajaga.meetingsync.RemoteRecording
import me.jagajaga.meetingsync.ServerApi
import me.jagajaga.meetingsync.Suggestions
import me.jagajaga.suslik.cache.SusCache
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.ui.SusApi
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.telegram.Tdlib

/**
 * Where the People screens get their data: meeting-sync's voices and people registry (meetingsync-core's
 * [ServerApi], through the gateway's /api/v1/meetings proxy with this device's session), the vault's notes
 * and the chats (gateway). In the offline demo, [PeopleDemo]'s sample data instead.
 */
object PeopleData {
  private fun api(context: Context): ServerApi = Prefs(context).api(ServerApi.screenReads)

  /** Base URL and headers for a voice sample (played by MediaPlayer); null in the demo. */
  fun sample(context: Context, voiceId: String): Pair<String, Map<String, String>>? {
    if (SusDemo.isActive) return null
    val p = Prefs(context).access // one read: server and login of one sign-in
    return p.server.trimEnd('/') + "/v1/voices/" + SusApi.q(voiceId) + "/sample" to mapOf("Authorization" to "Bearer " + p.token)
  }

  private const val LIST_KEY = "people"
  private fun personKey(id: String) = "person-$id"

  /** The list as the phone last saw it, and whether it is known to be old; null when nothing was saved. */
  fun cachedList(context: Context): Pair<PeopleList, Boolean>? {
    SusCache.init(context)
    val e = SusCache.read(LIST_KEY) ?: return null
    return PeopleCodec.list(e.text)?.let { it to e.stale }
  }

  /** When the list ([LIST_KEY]) / a person's page was saved (ms; 0: never): the freshness indicator's age. */
  fun listSavedAt(): Long = SusCache.read(LIST_KEY)?.savedAt ?: 0L
  fun personSavedAt(id: String): Long = SusCache.read(personKey(id))?.savedAt ?: 0L

  /** A person's page as the phone last saw it (see [cachedList]). */
  fun cachedPerson(context: Context, id: String): Pair<PersonPage, Boolean>? {
    SusCache.init(context)
    val e = SusCache.read(personKey(id)) ?: return null
    return PeopleCodec.person(e.text)?.let { it to e.stale }
  }

  /** Named people and the voices to name, from the server; saved for [cachedList]. */
  suspend fun list(context: Context): PeopleList = withContext(Dispatchers.IO) {
    SusCache.init(context)
    val list = if (SusDemo.isActive) PeopleDemo.list().let { l ->
      // a voice the demo's naming job named leaves "Voices to name", as on the server
      val named = me.jagajaga.suslik.meetings.MeetingsDemo.namedVoices()
      l.copy(unknown = l.unknown.filter { it.id !in named })
    }.also { SusDemo.read(context) } else {
      val api = api(context)
      val voices = api.voices()
      val unknown = api.unknownVoices()
      PeopleList(
        voices.filter { it.name != null && !it.owner }.map { v -> PersonEntry(v.id, v.name!!, v.meetings, v.lastSeen) },
        unknown.map { v -> VoiceEntry(v.id, v.label, v.meetings, v.lastSeen, v.suggestions.firstOrNull()?.let { Suggestions.describe(it) }) },
      )
    }
    SusCache.write(LIST_KEY, PeopleCodec.encode(list))
    list
  }

  /** Everyone in the registry matching [query] (name, email, phone), for search. */
  suspend fun search(context: Context, query: String): List<PersonEntry> = withContext(Dispatchers.IO) {
    if (SusDemo.isActive) return@withContext PeopleDemo.list().people.filter { People.matches(it, query) }
    api(context).searchPeople(query, 30).filter { !it.owner }.map { PersonEntry(it.id, it.name, it.recordings, null, aliases = it.aliases) }
  }

  /** Voice id → its last meeting (ISO), for the picker's "N meetings · last <date>". */
  suspend fun lastSeenByVoice(context: Context): Map<String, String> = withContext(Dispatchers.IO) {
    if (SusDemo.isActive) return@withContext emptyMap() // the demo's people carry their dates
    api(context).voices().mapNotNull { v -> v.lastSeen?.let { v.id to it } }.toMap()
  }

  /**
   * People a voice can be named as, for the picker: meeting-sync's registry search (names in any script and word order,
   * other names, emails, phones; an empty [query] lists everyone with a meeting voice). Without the registry (it is
   * optional on the server), the named voices instead, which link by name only.
   */
  suspend fun pickable(context: Context, query: String, lastSeen: Map<String, String>): List<PersonChoice> = withContext(Dispatchers.IO) {
    if (SusDemo.isActive) return@withContext PeopleDemo.pickable().let { all ->
      if (query.isBlank()) all.filter { it.meetings > 0 } else PersonSearch.rank(all, query, keepOthers = false).map { it.choice }
    }
    val api = api(context)
    runCatching {
      api.searchPeople(query.trim(), 50).filter { !it.owner }.map { p ->
        PersonChoice(p.id, p.name, p.aliases, p.id.takeIf { it.startsWith("p_") }, p.recordings,
          p.voices.mapNotNull { lastSeen[it] }.maxOrNull(), p.hints + p.sources.filter { it != "voice" })
      }
    }.getOrElse { failure ->
      android.util.Log.w("Suslik", "picker: registry search failed, using named voices", failure)
      val named = api.voices().filter { it.name != null && !it.owner }.map { v -> PersonChoice(v.id, v.name!!, meetings = v.meetings, lastSeen = v.lastSeen) }
      if (query.isBlank()) named else PersonSearch.rank(named, query, keepOthers = false).map { it.choice }
    }
  }

  /** A person's page from the server; saved for [cachedPerson]. */
  suspend fun person(context: Context, id: String): PersonPage = withContext(Dispatchers.IO) {
    SusCache.init(context)
    val page = if (SusDemo.isActive) PeopleDemo.person(id).also { SusDemo.read(context) } else fetchPerson(context, id)
    SusCache.write(personKey(id), PeopleCodec.encode(page))
    page
  }

  private fun fetchPerson(context: Context, id: String): PersonPage {
    val api = api(context)
    val card = if (id.startsWith("p_")) api.personCard(id) ?: throw SusApi.Failure("This person is not in your people registry") else null
    val voiceId = if (card != null) card.voices.firstOrNull { it.owner }?.id ?: card.voices.maxByOrNull { it.meetings }?.id else id
    val detail = voiceId?.let { runCatching { api.voiceDetail(it) }.getOrNull() }
    val full = card ?: detail?.let { api.personCard(it.voice.id) }
    val recordings = full?.recordings ?: voiceId?.let { api.recent(limit = 500, person = it) }.orEmpty()
    val name = full?.person?.name ?: detail?.voice?.label ?: id
    val clipJobs = detail?.samples?.mapNotNull { it.job }?.distinct()?.size ?: 0
    return PersonPage(
      id = id, name = name, company = null,
      lastMet = detail?.voice?.lastSeen ?: recordings.mapNotNull { it.meetingStart }.maxOrNull(),
      accent = null, voiceId = detail?.voice?.id,
      clips = detail?.samples?.size ?: 0, clipMeetings = clipJobs,
      contacts = full?.identifiers.orEmpty().map { Contact(it.kind, it.value) },
      aliases = full?.person?.aliases.orEmpty(),
      meetings = recordings.map(::meeting),
      registryId = full?.person?.id?.takeIf { it.startsWith("p_") },
      samples = VoiceSamples.ordered(detail?.samples.orEmpty().map { s ->
        VoiceSample(s.source, s.kind, s.job, s.speaker, s.title, s.date, s.seconds, s.inVoiceprint, s.confirmed, s.score)
      }),
      similar = detail?.similar.orEmpty().map { VoiceChoice(it.id, it.label, it.named, false, 0, it.score) },
      owner = detail?.voice?.owner == true,
    )
  }

  /** URL and headers of one sample's clips (a meeting speaker); null for a voice note and in the demo. */
  fun sampleClip(context: Context, s: VoiceSample): Pair<String, Map<String, String>>? {
    if (SusDemo.isActive) return null
    val path = VoiceSamples.audioPath(s) ?: return null
    val p = Prefs(context).access // one read: server and login of one sign-in
    return p.server.trimEnd('/') + path to mapOf("Authorization" to "Bearer " + p.token)
  }

  /** Voices to merge [page]'s voice with or move a sample to ([VoiceSamples.choices] order). */
  suspend fun choices(context: Context, page: PersonPage): List<VoiceChoice> = withContext(Dispatchers.IO) {
    val self = page.voiceId ?: page.id
    if (SusDemo.isActive) return@withContext VoiceSamples.choices(self, PeopleDemo.choices(), page.similar)
    val voices = api(context).voices().map { VoiceChoice(it.id, it.label, it.name != null, it.owner, it.meetings) }
    VoiceSamples.choices(self, voices, page.similar)
  }

  private fun meeting(r: RemoteRecording) = MeetingEntry(r.id, r.title ?: r.filename.substringBeforeLast('.'), r.meetingStart, r.durationS,
    r.place?.label?.substringBefore(",") ?: r.event)

  /**
   * What the owner's records say about the person (the gateway's dossier: who they are, sourced facts, threads,
   * contacts, what each source holds). "building" while the gateway reads them; ask again.
   */
  suspend fun dossier(page: PersonPage, refresh: Boolean = false): me.jagajaga.suslik.core.PersonDossier {
    if (SusDemo.isActive) return me.jagajaga.suslik.core.PersonDossier.parse(PeopleDemo.dossier(page.id))
    val o = SusApi.get("/api/v1/people/" + SusApi.q(dossierId(page)) + "/dossier" + if (refresh) "?refresh=1" else "")
    return me.jagajaga.suslik.core.PersonDossier.parse(o.toString())
  }

  /** "Not right": the fact is struck on the server for good. */
  fun rejectFact(page: PersonPage, text: String) {
    if (SusDemo.isActive) { android.util.Log.i("Suslik", "dossier not right: $text"); return }
    SusApi.call("POST", "/api/v1/people/" + SusApi.q(dossierId(page)) + "/dossier/reject", JSONObject().put("text", text).toString()) { _, _ -> }
  }

  /** "Not them": a contact (a Telegram account, phone, address) is not this person. */
  fun excludeContact(page: PersonPage, kind: String, value: String) {
    if (SusDemo.isActive) { android.util.Log.i("Suslik", "dossier not them: $kind $value"); return }
    SusApi.call("POST", "/api/v1/people/" + SusApi.q(dossierId(page)) + "/dossier/exclude", JSONObject().put("kind", kind).put("value", value).toString()) { _, _ -> }
  }

  private fun dossierId(page: PersonPage) = page.registryId ?: page.id

  /** The person's own vault note first, then the notes that link to it. */
  suspend fun notes(page: PersonPage): List<NoteEntry> {
    if (SusDemo.isActive) return PeopleDemo.notes(page.id)
    val o = SusApi.get("/api/v1/notes/person/" + SusApi.q(page.registryId ?: "-") + "?name=" + SusApi.q(page.name))
    fun list(a: JSONArray?, own: Boolean) = (0 until (a?.length() ?: 0)).map { i ->
      a!!.getJSONObject(i).let { NoteEntry(it.getString("path"), it.optString("title"), it.optString("snippet").takeIf { s -> s.isNotEmpty() }, own) }
    }
    val own = o.optJSONObject("note")?.let { list(JSONArray().put(it), true) }.orEmpty()
    return own + list(o.optJSONArray("mentions"), false).filter { m -> own.none { it.path == m.path } }
  }

  /** Messages in Suslik chats mentioning the person (by name or alias), newest first, one per message. */
  suspend fun mentions(tdlib: Tdlib, names: List<String>): List<TdApi.Message> {
    val out = LinkedHashMap<String, TdApi.Message>()
    for (name in names) {
      val found = suspendCancellableCoroutine<TdApi.Object> { cont ->
        tdlib.client().send(TdApi.SearchMessages(TdApi.ChatListMain(), name, "", 30, null, null, 0, 0)) { cont.resumeWith(Result.success(it)) }
      }
      if (found is TdApi.FoundMessages) found.messages.forEach { out.putIfAbsent("${it.chatId}:${it.id}", it) }
    }
    return out.values.sortedByDescending { it.date }.take(40)
  }
}

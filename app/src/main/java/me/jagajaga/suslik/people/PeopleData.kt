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
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.ui.SusApi
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.thunderdog.challegram.telegram.Tdlib

/**
 * Where the People screens get their data: meeting-sync's voices and people registry (meetingsync-core's
 * [ServerApi], through the gateway's /api/v1/meetings proxy with this device's session), the vault's notes
 * and the chats (gateway). In the offline demo, [PeopleDemo]'s sample data instead.
 */
object PeopleData {
  private fun api(context: Context): ServerApi = Prefs(context).let { ServerApi(it.server, it.token) }

  /** Base URL and headers for a voice sample (played by MediaPlayer); null in the demo. */
  fun sample(context: Context, voiceId: String): Pair<String, Map<String, String>>? {
    if (SusDemo.isActive) return null
    val p = Prefs(context)
    return p.server.trimEnd('/') + "/v1/voices/" + SusApi.q(voiceId) + "/sample" to mapOf("Authorization" to "Bearer " + p.token)
  }

  suspend fun list(context: Context): PeopleList = withContext(Dispatchers.IO) {
    if (SusDemo.isActive) return@withContext PeopleDemo.list()
    val api = api(context)
    val voices = api.voices()
    val unknown = api.unknownVoices()
    PeopleList(
      voices.filter { it.name != null && !it.owner }.map { v -> PersonEntry(v.id, v.name!!, v.meetings, v.lastSeen) },
      unknown.map { v -> VoiceEntry(v.id, v.label, v.meetings, v.lastSeen, v.suggestions.firstOrNull()?.let { Suggestions.describe(it) }) },
    )
  }

  /** Everyone in the registry matching [query] (name, email, phone), for search. */
  suspend fun search(context: Context, query: String): List<PersonEntry> = withContext(Dispatchers.IO) {
    if (SusDemo.isActive) return@withContext PeopleDemo.list().people.filter { People.matches(it, query) }
    api(context).searchPeople(query, 30).filter { !it.owner }.map { PersonEntry(it.id, it.name, it.recordings, null, aliases = it.aliases) }
  }

  suspend fun person(context: Context, id: String): PersonPage = withContext(Dispatchers.IO) {
    if (SusDemo.isActive) return@withContext PeopleDemo.person(id)
    val api = api(context)
    val card = if (id.startsWith("p_")) api.personCard(id) ?: throw SusApi.Failure("This person is not in your people registry") else null
    val voiceId = if (card != null) card.voices.firstOrNull { it.owner }?.id ?: card.voices.maxByOrNull { it.meetings }?.id else id
    val detail = voiceId?.let { runCatching { api.voiceDetail(it) }.getOrNull() }
    val full = card ?: detail?.let { api.personCard(it.voice.id) }
    val recordings = full?.recordings ?: voiceId?.let { api.recent(limit = 500, person = it) }.orEmpty()
    val name = full?.person?.name ?: detail?.voice?.label ?: id
    val clipJobs = detail?.samples?.mapNotNull { it.job }?.distinct()?.size ?: 0
    PersonPage(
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
    val p = Prefs(context)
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

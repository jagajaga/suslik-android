// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** The server rejected our token: retrying will not help, the user must fix settings. */
class AuthException(msg: String) : IOException(msg)

/** The server rejected this file for good (not audio, corrupted, too large). */
class RejectedException(msg: String) : IOException(msg)

data class UploadResult(val jobId: String, val duplicate: Boolean)
data class Discussion(val id: String, val startPayload: String, val botUrl: String?)
/** The Telegram thread the server opened (or reused) for a discussion, and the bot chat to open. */
data class DiscussionThread(val threadId: Long, val name: String, val bot: String?, val botUrl: String?, val reused: Boolean = false)
data class VersionInfo(val versionCode: Int, val versionName: String, val sha256: String)

class ServerApi(baseUrl: String, private val token: String, private val client: OkHttpClient = defaultClient) {
    private val base = baseUrl.trim().trimEnd('/')

    private fun req(path: String) = Request.Builder()
        .url("$base$path".toHttpUrl())
        .header("Authorization", "Bearer $token")

    private fun check(resp: Response, what: String) {
        when {
            resp.code == 401 -> throw AuthException("$what: server rejected the token")
            resp.code in listOf(400, 413, 415) -> throw RejectedException("$what: ${resp.code} ${resp.body?.string()?.take(200)}")
            !resp.isSuccessful -> {
                // the server's own reason ("the meeting is processing, not done") beats a bare status code
                val detail = runCatching { JSONObject(resp.body?.string() ?: "").optString("detail") }.getOrNull()
                throw IOException(if (detail.isNullOrBlank()) "$what: HTTP ${resp.code}" else detail)
            }
        }
    }

    /** True when the server already has a file with this checksum. */
    fun known(sha256: String): Boolean =
        client.newCall(req("/v1/recordings/sha/$sha256").get().build()).execute().use { resp ->
            if (resp.code == 404) return false
            check(resp, "lookup")
            true
        }

    /** Verifies URL + token without uploading anything. */
    fun checkAuth() {
        known("0".repeat(64))
    }

    fun upload(name: String, sha256: String, recordedAt: String, size: Long, open: () -> InputStream): UploadResult {
        val body = object : RequestBody() {
            override fun contentType(): MediaType = "application/octet-stream".toMediaType()
            override fun contentLength(): Long = if (size > 0) size else -1
            override fun writeTo(sink: BufferedSink) {
                open().use { sink.writeAll(it.source()) }
            }
        }
        val request = req("/v1/recordings")
            .header("X-Filename", URLEncoder.encode(name, "UTF-8").replace("+", "%20"))
            .header("X-Recorded-At", recordedAt)
            .header("X-Content-SHA256", sha256)
            .post(body)
            .build()
        client.newCall(request).execute().use { resp ->
            check(resp, "upload")
            val json = JSONObject(resp.body?.string() ?: "{}")
            return UploadResult(json.optString("id"), json.optBoolean("duplicate"))
        }
    }

    /** Chunked, resumable upload of a file (see [ResumableUploader]); over HTTP/3 where the phone can (see [Transports]).
     *  [pause] waits between tries (the worker's may end early when the network comes back). */
    fun resumable(context: android.content.Context? = null, pause: (Long) -> Unit = Thread::sleep): ResumableUploader =
        ResumableUploader(base, token, Transports.forUploads(context, base, client), pause = pause)

    /** A day-long link to the server's upload speed test, to open in the phone's browser. */
    fun speedTestLink(): String =
        client.newCall(req("/v1/speedtest/link").post(ByteArray(0).toRequestBody(null)).build()).execute().use { resp ->
            check(resp, "speed test")
            JSONObject(resp.body?.string() ?: "{}").getString("url")
        }

    fun recent(limit: Int = 50, person: String? = null): List<RemoteRecording> =
        client.newCall(req("/v1/recordings?limit=$limit" + (person?.let { "&person=$it" } ?: "")).get().build()).execute().use { resp ->
            check(resp, "history")
            val arr = JSONObject(resp.body?.string() ?: "{}").optJSONArray("recordings") ?: return emptyList()
            (0 until arr.length()).map { recording(arr.getJSONObject(it)) }
        }

    private fun recording(o: JSONObject): RemoteRecording {
        fun str(k: String) = if (o.isNull(k)) null else o.optString(k)
        return RemoteRecording(
            id = o.optString("id"), filename = o.optString("filename"), status = o.optString("status"),
            stage = str("stage"), title = str("title"), meetingStart = str("meeting_start"),
            durationS = if (o.isNull("duration_s")) null else o.optDouble("duration_s"), error = str("error"),
            reason = str("reason")?.trim()?.ifEmpty { null },
            place = place(o.optJSONObject("place")), event = str("event"),
            participants = o.optJSONArray("participants")?.let { a ->
                (0 until a.length()).map { j ->
                    val p = a.getJSONObject(j)
                    Participant(p.optInt("speaker"), p.optString("label"), if (p.isNull("person")) null else p.optString("person"),
                        p.optBoolean("named"), p.optBoolean("owner"))
                }
            } ?: emptyList(),
            sha256 = str("sha256")?.ifEmpty { null },
            sourceSha256 = str("source_sha256")?.ifEmpty { null },
        )
    }

    /** One job's status and stage (cheap: for polling while the server processes it). */
    fun job(jobId: String): RemoteRecording = recording(get("/v1/recordings/$jobId", "status"))

    /** Transcribe this recording again (paid); the server answers at once with the queued job. */
    fun retranscribe(jobId: String): RemoteRecording = recording(post("/v1/recordings/$jobId/retranscribe", JSONObject(), "retranscribe"))

    /** Recognise this recording's voices again from the existing transcript (free). */
    fun revoice(jobId: String): RemoteRecording = recording(post("/v1/recordings/$jobId/revoice", JSONObject(), "revoice"))

    /** Absolute URL + auth header, for MediaPlayer streaming. */
    fun url(path: String): String = "$base$path"
    val authHeaders: Map<String, String> get() = mapOf("Authorization" to "Bearer $token")

    private fun place(o: JSONObject?): PlaceInfo? {
        if (o == null || o.optString("label").isBlank()) return null
        return PlaceInfo(o.optString("label"), if (o.isNull("lat") || !o.has("lat")) null else o.optDouble("lat"),
            if (o.isNull("lng") || !o.has("lng")) null else o.optDouble("lng"))
    }

    private fun event(o: JSONObject?): EventInfo? {
        if (o == null) return null
        val a = o.optJSONArray("attendees")
        return EventInfo(
            o.optString("title"), if (o.isNull("start")) null else o.optString("start", null),
            if (o.isNull("end")) null else o.optString("end", null), o.optString("location"), o.optBoolean("overlaps", true),
            (0 until (a?.length() ?: 0)).map { i ->
                val x = a!!.get(i)
                if (x is JSONObject) x.optString("name") else x.toString()
            },
        )
    }

    fun detail(jobId: String): MeetingDetail =
        client.newCall(req("/v1/recordings/$jobId/detail").get().build()).execute().use { resp ->
            check(resp, "detail")
            val o = JSONObject(resp.body?.string() ?: "{}")
            val summary = o.optJSONObject("summary") ?: JSONObject()
            fun strings(key: String) = summary.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            val actions = summary.optJSONArray("action_items")?.let { a ->
                (0 until a.length()).map { i ->
                    val x = a.getJSONObject(i)
                    val extra = listOf(x.optString("owner"), x.optString("due")).filter { it.isNotBlank() }.joinToString(", ")
                    x.optString("task") + if (extra.isNotEmpty()) " ($extra)" else ""
                }
            } ?: emptyList()
            val sp = o.optJSONArray("speakers")
            val tr = o.optJSONArray("turns")
            MeetingDetail(
                id = o.optString("id"),
                title = o.optString("title").ifBlank { summary.optString("title", "Meeting") },
                meetingStart = if (o.isNull("meeting_start")) null else o.optString("meeting_start"),
                durationS = if (o.isNull("duration_s")) null else o.optDouble("duration_s"),
                description = summary.optString("description"),
                keyPoints = strings("key_points"),
                decisions = strings("decisions"),
                actionItems = actions,
                speakers = speakers(sp),
                turns = turns(tr),
                lineSuggestions = lineSuggestions(o.optJSONObject("line_suggestions")),
                audioPath = o.optString("audio"),
                place = place(o.optJSONObject("place_detail")) ?: place(o.optJSONObject("place")),
                event = event(o.optJSONObject("calendar")),
                nearby = o.optJSONArray("nearby_events")?.let { a -> (0 until a.length()).mapNotNull { event(a.getJSONObject(it)) } } ?: emptyList(),
                filename = o.optString("filename"),
            )
        }

    private fun speakers(a: org.json.JSONArray?): List<SpeakerInfo> = (0 until (a?.length() ?: 0)).map { i ->
        val x = a!!.getJSONObject(i)
        val person = if (x.isNull("person")) null else x.optString("person")
        SpeakerInfo(x.getInt("speaker"), x.optString("label"), person, x.optBoolean("named"),
            if (x.isNull("voice")) null else x.optString("voice"),
            owner = x.optBoolean("owner", person == "owner"), lines = x.optInt("lines"))
    }

    private fun turns(a: org.json.JSONArray?): List<TurnInfo> = (0 until (a?.length() ?: 0)).map { i ->
        val x = a!!.getJSONObject(i)
        TurnInfo(x.getInt("speaker"), x.getDouble("start"), x.getDouble("end"), x.optString("text"),
            x.optInt("w0", -1), x.optInt("w1", -1), x.optString("by").ifBlank { null })
    }

    private fun lineSuggestions(o: JSONObject?): LineSuggestions {
        if (o == null) return LineSuggestions()
        val items = o.optJSONArray("items")
        return LineSuggestions(o.optBoolean("pending"), o.optBoolean("failed"), (0 until (items?.length() ?: 0)).map { i ->
            val x = items!!.getJSONObject(i)
            val ls = x.optJSONArray("lines")
            LineSuggestion(x.getInt("speaker"), x.optString("label"), if (x.isNull("person")) null else x.optString("person"),
                x.optInt("count"), (0 until (ls?.length() ?: 0)).map { j ->
                    val l = ls!!.getJSONObject(j)
                    SuggestedLine(l.getInt("w0"), l.getInt("w1"), l.optDouble("start"), l.optDouble("end"), l.optDouble("score"))
                })
        })
    }

    private fun lineRefs(lines: Collection<LineRef>) =
        org.json.JSONArray(lines.map { JSONObject().put("w0", it.w0).put("w1", it.w1) })

    private fun lineUpdate(o: JSONObject) = LineUpdate(
        if (o.has("speaker") && !o.isNull("speaker")) o.optInt("speaker") else null,
        if (o.isNull("person")) null else o.optString("person").ifBlank { null },
        o.optString("label").ifBlank { o.optString("name") }.ifBlank { null },
        turns(o.optJSONArray("turns")), speakers(o.optJSONArray("speakers")), lineSuggestions(o.optJSONObject("line_suggestions")),
    )

    /** POST for the line endpoints: a 404 means the transcript changed under us (or the person is unknown). */
    private fun postLines(path: String, json: JSONObject): JSONObject {
        val body = json.toString().toRequestBody("application/json".toMediaType())
        client.newCall(req(path).post(body).build()).execute().use { resp ->
            if (resp.code == 404) {
                val detail = runCatching { JSONObject(resp.body?.string() ?: "{}").optString("detail") }.getOrDefault("")
                throw IOException(if (detail.isBlank() || "line" in detail) "this line changed on the server - reopen the recording" else detail)
            }
            check(resp, "lines")
            return JSONObject(resp.body?.string() ?: "{}")
        }
    }

    /** Who spoke these lines; [suggested] when the user applied a server suggestion. */
    fun assignLines(jobId: String, lines: Collection<LineRef>, target: LineTarget, suggested: Boolean = false): LineUpdate {
        val json = JSONObject().put("lines", lineRefs(lines))
        when (target) {
            is LineTarget.Speaker -> json.put("speaker", target.speaker)
            is LineTarget.Person -> json.put("person", target.id)
            is LineTarget.Name -> json.put("name", target.name).apply { target.personId?.let { put("person_id", it) } }
            LineTarget.New -> json.put("new", true)
        }
        if (suggested) json.put("suggested", true)
        return lineUpdate(postLines("/v1/recordings/$jobId/lines", json))
    }

    /** These lines go back to Scribe's attribution. */
    fun undoLines(jobId: String, lines: Collection<LineRef>): LineUpdate =
        lineUpdate(postLines("/v1/recordings/$jobId/lines/undo", JSONObject().put("lines", lineRefs(lines))))

    fun lineSuggestions(jobId: String): LineSuggestions = lineSuggestions(get("/v1/recordings/$jobId/lines/suggestions", "suggestions"))

    /** "Not now": this suggestion is never offered again. */
    fun dismissLineSuggestion(jobId: String, speaker: Int): LineSuggestions =
        lineSuggestions(post("/v1/recordings/$jobId/lines/suggestions/$speaker/dismiss", JSONObject(), "dismiss"))

    private fun voiceInfo(x: JSONObject): VoiceInfo {
        val sug = x.optJSONArray("suggestions")
        return VoiceInfo(
            x.optString("id"), if (x.isNull("name")) null else x.optString("name"), x.optBoolean("owner"),
            x.optString("label"), x.optInt("meetings"), x.optDouble("seconds"),
            lastSeen = if (x.isNull("last_seen") || !x.has("last_seen")) null else x.optString("last_seen"),
            recognition = x.optJSONObject("recognition")?.let { r ->
                Recognition(r.optInt("samples"), r.optInt("confirmed"), r.optInt("negatives"))
            },
            suggestions =
            (0 until (sug?.length() ?: 0)).map { i ->
                val s = sug!!.getJSONObject(i)
                val ev = s.optJSONArray("evidence")
                SuggestionInfo(
                    s.optString("name"), if (s.isNull("person")) null else s.optString("person"), s.optInt("meetings"),
                    if (s.isNull("voice")) null else s.optDouble("voice"), s.optString("confidence"),
                    (0 until (ev?.length() ?: 0)).map { ev!!.optString(it) },
                    personId = s.optString("person_id").ifBlank { null }, personName = s.optString("person_name").ifBlank { null },
                )
            },
        )
    }

    private fun voiceList(path: String): List<VoiceInfo> =
        client.newCall(req(path).get().build()).execute().use { resp ->
            check(resp, "voices")
            val a = JSONObject(resp.body?.string() ?: "{}").optJSONArray("voices") ?: return emptyList()
            (0 until a.length()).map { voiceInfo(a.getJSONObject(it)) }
        }

    fun voiceDetail(personId: String): VoiceDetail =
        client.newCall(req("/v1/voices/$personId").get().build()).execute().use { resp ->
            check(resp, "voice")
            val o = JSONObject(resp.body?.string() ?: "{}")
            val sm = o.optJSONArray("samples")
            val si = o.optJSONArray("similar")
            VoiceDetail(
                voiceInfo(o),
                (0 until (sm?.length() ?: 0)).map { i ->
                    val x = sm!!.getJSONObject(i)
                    SampleInfo(
                        x.optString("source"), x.optString("kind"), if (x.has("job")) x.optString("job") else null,
                        if (x.has("speaker")) x.optInt("speaker") else null, x.optString("title"),
                        if (x.isNull("date")) null else x.optString("date", null), x.optDouble("seconds", 0.0),
                        x.optBoolean("in_voiceprint"), x.optBoolean("confirmed"),
                        if (x.isNull("score") || !x.has("score")) null else x.optDouble("score"),
                        place = if (x.isNull("place") || !x.has("place")) null else x.optString("place"),
                        lat = if (x.isNull("lat") || !x.has("lat")) null else x.optDouble("lat"),
                        lng = if (x.isNull("lng") || !x.has("lng")) null else x.optDouble("lng"),
                        event = if (x.isNull("event") || !x.has("event")) null else x.optString("event"),
                    )
                },
                (0 until (si?.length() ?: 0)).map { i ->
                    val x = si!!.getJSONObject(i)
                    SimilarInfo(x.optString("id"), x.optString("label"), x.optDouble("score"), x.optBoolean("named"))
                },
            )
        }

    fun mergeVoice(personId: String, into: String): JSONObject = post("/v1/voices/$personId/merge", JSONObject().put("into", into), "merge")
    fun splitSample(source: String): JSONObject = post("/v1/voices/split", JSONObject().put("source", source), "split")

    /** "This sample is not this person": remembered as a counter-example; the sample is matched again. */
    fun notSample(personId: String, source: String): JSONObject =
        post("/v1/voices/$personId/samples/${URLEncoder.encode(source, "UTF-8").replace("+", "%20")}/not", JSONObject(), "not")

    /** "Speaker N of this recording is not [person]" (a voice id, or "me"). */
    fun notSpeaker(jobId: String, speaker: Int, person: String): JSONObject =
        post("/v1/recordings/$jobId/speakers/$speaker/not", JSONObject().put("person", person), "not")

    fun voices(): List<VoiceInfo> = voiceList("/v1/voices")
    fun unknownVoices(): List<VoiceInfo> = voiceList("/v1/voices/unknown")

    private fun post(path: String, json: JSONObject, what: String): JSONObject {
        val body = json.toString().toRequestBody("application/json".toMediaType())
        client.newCall(req(path).post(body).build()).execute().use { resp ->
            check(resp, what)
            return JSONObject(resp.body?.string() ?: "{}")
        }
    }

    /** [registryId]: the people-registry person the user picked for this name (linked exactly). */
    fun nameVoice(personId: String, name: String, registryId: String? = null): JSONObject =
        post("/v1/voices/$personId/name", JSONObject().put("name", name).apply { registryId?.let { put("person_id", it) } }, "name")
    fun skipVoice(personId: String): JSONObject = post("/v1/voices/$personId/skip", JSONObject(), "skip")
    fun nameSpeaker(jobId: String, speaker: Int, name: String, registryId: String? = null): JSONObject =
        post("/v1/recordings/$jobId/speakers/$speaker/name",
            JSONObject().put("name", name).apply { registryId?.let { put("person_id", it) } }, "name")

    // ---------------------------------------------------------------- people registry

    private fun strings(a: org.json.JSONArray?): List<String> = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }

    private fun registryPerson(o: JSONObject) = RegistryPerson(
        o.optString("id"), o.optString("name"), o.optBoolean("owner"), strings(o.optJSONArray("aliases")),
        strings(o.optJSONArray("sources")), strings(o.optJSONArray("hints")), strings(o.optJSONArray("voices")),
        o.optInt("recordings"),
    )

    private fun get(path: String, what: String): JSONObject =
        client.newCall(req(path).get().build()).execute().use { resp ->
            check(resp, what)
            JSONObject(resp.body?.string() ?: "{}")
        }

    fun searchPeople(query: String, limit: Int = 30): List<RegistryPerson> {
        val a = get("/v1/people?limit=$limit&q=" + URLEncoder.encode(query, "UTF-8"), "people").optJSONArray("people")
        return (0 until (a?.length() ?: 0)).map { registryPerson(a!!.getJSONObject(it)) }
    }

    /** A person by registry id or meeting voice id; null when the registry doesn't know them (or is off). */
    fun personCard(id: String): PersonCard? {
        val o = client.newCall(req("/v1/people/$id").get().build()).execute().use { resp ->
            if (resp.code == 404 || resp.code == 503) return null
            check(resp, "person")
            JSONObject(resp.body?.string() ?: "{}")
        }
        return card(o)
    }

    private fun card(o: JSONObject): PersonCard {
        val ids = o.optJSONArray("identifiers")
        val vs = o.optJSONArray("voices")
        val recs = o.optJSONArray("recordings")
        val evs = o.optJSONArray("events")
        val voiceIds = (0 until (vs?.length() ?: 0)).map { vs!!.getJSONObject(it).optString("id") }
        return PersonCard(
            registryPerson(o).copy(voices = voiceIds, recordings = recs?.length() ?: 0),
            (0 until (ids?.length() ?: 0)).map { i ->
                val x = ids!!.getJSONObject(i)
                Identifier(x.optString("kind"), x.optString("value"), x.optString("source").ifBlank { null }, x.optBoolean("verified"))
            },
            (0 until (vs?.length() ?: 0)).map { i ->
                val x = vs!!.getJSONObject(i)
                CardVoice(x.optString("id"), x.optString("label"), x.optBoolean("named"), x.optBoolean("owner"), x.optInt("meetings"))
            },
            (0 until (recs?.length() ?: 0)).map { recording(recs!!.getJSONObject(it)) },
            (0 until (evs?.length() ?: 0)).map { i ->
                val x = evs!!.getJSONObject(i)
                PersonEvent(x.optString("title"), x.optString("start").ifBlank { null }, x.optString("end").ifBlank { null },
                    x.optString("location"), strings(x.optJSONArray("attendees")), if (x.isNull("recording")) null else x.optString("recording"))
            },
            relabelled = o.optInt("relabelled"),
        )
    }

    fun renamePerson(id: String, name: String): PersonCard = card(post("/v1/people/$id/rename", JSONObject().put("name", name), "rename"))
    fun aliasPerson(id: String, text: String, remove: Boolean = false): PersonCard =
        card(post("/v1/people/$id/alias", JSONObject().put("text", text).put("remove", remove), "alias"))
    fun samePerson(id: String, other: String): PersonCard = card(post("/v1/people/$id/same", JSONObject().put("other", other), "same"))
    fun differentPerson(id: String, other: String): PersonCard =
        card(post("/v1/people/$id/different", JSONObject().put("other", other), "different"))
    fun splitIdentifier(id: String, kind: String, value: String): JSONObject =
        post("/v1/people/$id/split", JSONObject().put("kind", kind).put("value", value), "split")

    fun sameQuestions(n: Int = 1): SameQuestions {
        val o = get("/v1/people/questions?n=$n", "questions")
        val gs = o.optJSONArray("groups")
        return SameQuestions(
            (0 until (gs?.length() ?: 0)).map { i ->
                val g = gs!!.getJSONObject(i)
                val ms = g.optJSONArray("members")
                SameGroup((0 until (ms?.length() ?: 0)).map { registryPerson(ms!!.getJSONObject(it)) }, g.optString("rule"), g.optString("why"))
            },
            o.optInt("remaining"),
        )
    }

    /** verdict: same | different | skip; [picks] = indexes of the members that are one person (empty = all). */
    fun answerSame(members: List<String>, verdict: String, picks: List<Int> = emptyList()): Int =
        post("/v1/people/questions/answer", JSONObject().put("members", org.json.JSONArray(members)).put("verdict", verdict)
            .put("picks", org.json.JSONArray(picks)), "answer").optInt("remaining")

    // ---------------------------------------------------------------- discuss in Telegram

    /** The bot "Discuss in Telegram" opens (null: the server has none). */
    fun telegramBot(): String? = get("/v1/app-config", "app config").let { if (it.isNull("telegram_bot")) null else it.optString("telegram_bot").ifBlank { null } }

    /** A short-lived handle for several recordings: what to put after `?start=` (and the server's own link, if it knows the bot). */
    fun discussion(recordingIds: List<String>): Discussion =
        post("/v1/discussions", JSONObject().put("recording_ids", org.json.JSONArray(recordingIds)), "discuss").let {
            Discussion(it.optString("id"), it.optString("start_payload"), if (it.isNull("bot_url")) null else it.optString("bot_url"))
        }

    /** "Discuss in Telegram": the server opens the recordings' thread in the bot chat (or reuses a fresh one). */
    fun openDiscussion(recordingIds: List<String>): DiscussionThread =
        post("/v1/discussions/open", JSONObject().put("recording_ids", org.json.JSONArray(recordingIds)), "discuss").let {
            fun opt(k: String) = if (it.isNull(k)) null else it.optString(k).ifBlank { null }
            DiscussionThread(it.optLong("thread_id"), it.optString("name"), opt("bot"), opt("bot_url"), it.optBoolean("reused"))
        }

    fun latestVersion(): VersionInfo? =
        client.newCall(req("/app/version.json").get().build()).execute().use { resp ->
            if (resp.code == 404) return null
            check(resp, "version")
            val json = JSONObject(resp.body?.string() ?: "{}")
            VersionInfo(json.optInt("versionCode"), json.optString("versionName"), json.optString("sha256"))
        }

    fun downloadApk(): Response {
        val resp = client.newCall(req("/app/latest.apk").get().build()).execute()
        if (!resp.isSuccessful) {
            resp.close()
            check(resp, "download")
        }
        return resp
    }

    companion object {
        /** Uploads and background work: per write and per read, never in all (a long upload is not a stall). */
        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.MINUTES) // per write; a slow uplink stalls, it doesn't time out the whole upload
            .readTimeout(5, TimeUnit.MINUTES)
            .addNetworkInterceptor(RedirectBodies()) // the clients made from this one have it too
            .build()

        /** A screen's reads (People, a person, the map): 15 s in all, connect 10 s (the offline-first contract). */
        val screenReads: OkHttpClient = defaultClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()

        /** A change made on a screen (naming a voice, editing a person): 30 s in all. */
        val screenChanges: OkHttpClient = defaultClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

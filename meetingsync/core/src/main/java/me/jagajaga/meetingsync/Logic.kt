// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import androidx.work.NetworkType
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** One file found in the watched folder. Plain data so the selection logic is unit-testable. */
data class FileEntry(
    val id: String,
    val name: String,
    val mime: String?,
    val size: Long,
    val lastModified: Long,
    val uri: String,
)

object Selection {
    val AUDIO_EXT = setOf(
        "m4a", "mp3", "wav", "ogg", "oga", "opus", "aac", "amr", "3gp", "flac", "webm", "mp4", "wma",
    )

    /** A file must sit unchanged this long before upload, so we never send a recording still being written. */
    const val SETTLE_MS = 60_000L
    const val MIN_BYTES = 1024L

    fun isAudio(e: FileEntry): Boolean {
        if (e.name.startsWith(".")) return false // hidden / temp files recorders write first
        if (e.mime?.startsWith("audio/") == true) return true
        return e.name.substringAfterLast('.', "").lowercase() in AUDIO_EXT
    }

    /** Identity of one version of a file: a re-written file counts as new. */
    fun key(e: FileEntry): String = "${e.id}|${e.size}|${e.lastModified}"

    data class Result(val ready: List<FileEntry>, val settling: List<FileEntry>)

    fun classify(entries: List<FileEntry>, seen: Set<String>, nowMs: Long, settleMs: Long = SETTLE_MS): Result {
        val fresh = entries.filter { isAudio(it) && it.size >= MIN_BYTES && key(it) !in seen }
        val (ready, settling) = fresh.partition { nowMs - it.lastModified >= settleMs }
        return Result(ready.sortedBy { it.lastModified }, settling)
    }
}

object Hashing {
    fun sha256(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

object Times {
    /** File time as the phone's local wall-clock time with offset, e.g. 2026-10-05T15:29:26+02:00. */
    fun recordedAt(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone).truncatedTo(ChronoUnit.SECONDS).toString()
}

/** User's choice of which networks may carry uploads. */
enum class NetworkMode(val key: String, val label: String) {
    WIFI("wifi", "Wi-Fi only"),
    MOBILE("mobile", "Wi-Fi or mobile data (not roaming)"),
    ROAMING("roaming", "Any network, including roaming");

    /** WorkManager waits, at zero cost, until such a network is available. */
    fun networkType(): NetworkType = when (this) {
        WIFI -> NetworkType.UNMETERED
        MOBILE -> NetworkType.NOT_ROAMING
        ROAMING -> NetworkType.CONNECTED
    }

    companion object {
        fun fromKey(key: String?): NetworkMode = entries.firstOrNull { it.key == key } ?: MOBILE
    }
}

data class PlaceInfo(val label: String, val lat: Double?, val lng: Double?) {
    val hasCoords: Boolean get() = lat != null && lng != null
}

data class Participant(val speaker: Int, val label: String, val person: String?, val named: Boolean, val owner: Boolean)

data class EventInfo(
    val title: String, val start: String?, val end: String?, val location: String,
    val overlaps: Boolean, val attendees: List<String>,
)

/** One processed (or in-flight) recording as reported by the server. */
data class RemoteRecording(
    val id: String,
    val filename: String,
    val status: String,
    val stage: String?,
    val title: String?,
    val meetingStart: String?,
    val durationS: Double?,
    /** The raw error, for the server's log: never shown (see [reason]). */
    val error: String?,
    val place: PlaceInfo? = null,
    val event: String? = null,
    val participants: List<Participant> = emptyList(),
    val sha256: String? = null,
    /** The original's checksum when the phone sent a shrunk copy. */
    val sourceSha256: String? = null,
    /** Why it failed ("failed") or waits to be tried again ("retry"), in plain words to show as they are; null else. */
    val reason: String? = null,
) {
    val done: Boolean get() = status == "done"
    /** Everyone except the owner, named people first. */
    val others: List<Participant> get() = participants.filter { !it.owner }.sortedBy { !it.named }
}

object Display {
    fun duration(seconds: Double?): String {
        if (seconds == null || seconds <= 0) return ""
        val s = seconds.toLong()
        val h = s / 3600
        val m = s % 3600 / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /** "2026-10-05T15:29:26" -> "2026-10-05 15:29" */
    fun meetingTime(iso: String?): String = iso?.replace('T', ' ')?.take(16) ?: ""

    fun line(r: RemoteRecording): String {
        val head = listOf(meetingTime(r.meetingStart), duration(r.durationS)).filter { it.isNotEmpty() }.joinToString(" · ")
        val prefix = if (head.isEmpty()) "" else "$head  "
        return when (r.status) {
            "done" -> "✅ $prefix${r.title ?: r.filename}"
            "failed" -> "⚠️ ${r.filename} — ${UploadBook.failedLine(r)}"
            "retry" -> "🔁 ${r.filename} — ${UploadBook.retryLine(r)}"
            else -> "⏳ ${r.filename} — ${when (r.stage) {
                "transcribing" -> "transcribing"
                "summarizing" -> "summarizing"
                "writing" -> "saving to Obsidian"
                "sending" -> "sending to Telegram"
                else -> "queued on server"
            }}"
        }
    }
}

/** Samsung Voice Recorder's default location (One UI 4+), and the older root-level one. */
object SamsungDefault {
    val RELATIVE_PATHS = listOf("Recordings/Voice Recorder/", "Voice Recorder/")
    const val LABEL = "Recordings/Voice Recorder (Samsung default)"

    fun matches(relativePath: String?): Boolean {
        val p = relativePath?.trim()?.trimStart('/')?.let { if (it.endsWith("/")) it else "$it/" } ?: return false
        return RELATIVE_PATHS.any { p.equals(it, ignoreCase = true) }
    }

    /** Pre-Android 10 MediaStore has only absolute paths. */
    fun matchesAbsolute(path: String?): Boolean {
        val p = path ?: return false
        return RELATIVE_PATHS.any { p.contains("/0/$it", ignoreCase = true) && !p.substringAfter("/0/$it").contains('/') }
    }
}

/** [owner]: this speaker is the app's owner ("You"); [lines]: how many transcript lines they speak. */
data class SpeakerInfo(
    val speaker: Int, val label: String, val person: String?, val named: Boolean, val voice: String?,
    val owner: Boolean = person == "owner", val lines: Int = 0,
)

/** One transcript line. [w0]..[w1] (Scribe word indexes) are its stable identity; [by] = who set the speaker:
 *  "user", "suggestion" (the user applied a suggestion) or null (Scribe's attribution). */
data class TurnInfo(
    val speaker: Int, val start: Double, val end: Double, val text: String,
    val w0: Int = -1, val w1: Int = -1, val by: String? = null,
) {
    val ref: LineRef get() = LineRef(w0, w1)
}
data class MeetingDetail(
    val id: String,
    val title: String,
    val meetingStart: String?,
    val durationS: Double?,
    val description: String,
    val keyPoints: List<String>,
    val decisions: List<String>,
    val actionItems: List<String>,
    val speakers: List<SpeakerInfo>,
    val turns: List<TurnInfo>,
    val audioPath: String,
    val place: PlaceInfo? = null,
    val event: EventInfo? = null,
    val nearby: List<EventInfo> = emptyList(),
    val filename: String = "",
    val lineSuggestions: LineSuggestions = LineSuggestions(),
) {
    fun label(speaker: Int): String = speakers.firstOrNull { it.speaker == speaker }?.label ?: "Speaker $speaker"
    fun speaker(n: Int): SpeakerInfo? = speakers.firstOrNull { it.speaker == n }
}

/** A transcript line's identity: first and last Scribe word index. */
data class LineRef(val w0: Int, val w1: Int)

data class SuggestedLine(val w0: Int, val w1: Int, val start: Double, val end: Double, val score: Double) {
    val ref: LineRef get() = LineRef(w0, w1)
}

/** "These [lines] sound like speaker [speaker]" - offered after the user corrected some lines. */
data class LineSuggestion(val speaker: Int, val label: String, val person: String?, val count: Int, val lines: List<SuggestedLine>)

/** [pending]: the server is still learning from the latest correction; more suggestions may follow. */
data class LineSuggestions(val pending: Boolean = false, val failed: Boolean = false, val items: List<LineSuggestion> = emptyList())

/** Who spoke some lines - exactly one of these is sent to the server. */
sealed interface LineTarget {
    /** An existing speaker of this meeting. */
    data class Speaker(val speaker: Int) : LineTarget
    /** A known voice ("voice-0417") or "me". */
    data class Person(val id: String) : LineTarget
    /** A known person by name, or someone new with that name; [personId] = the registry person picked. */
    data class Name(val name: String, val personId: String? = null) : LineTarget
    /** Someone new: a new anonymous voice. */
    data object New : LineTarget
}

/** The server's answer to assigning (or undoing) lines: who it went to and the meeting's new attribution. */
data class LineUpdate(
    val speaker: Int?, val person: String?, val label: String?,
    val turns: List<TurnInfo>, val speakers: List<SpeakerInfo>, val suggestions: LineSuggestions,
)

/** Pure helpers for saying who spoke each line (unit-tested). */
object Lines {
    /** Speaker number for a person not yet among the meeting's speakers (until the server answers). */
    const val PROVISIONAL = -1

    /** The speaker the lines go to before the server answers: an existing speaker when we can tell, or a provisional one. */
    fun provisional(d: MeetingDetail, target: LineTarget, ownerName: String = "You"): SpeakerInfo = when (target) {
        is LineTarget.Speaker -> d.speaker(target.speaker) ?: SpeakerInfo(target.speaker, "Speaker ${target.speaker}", null, false, null)
        is LineTarget.Person ->
            if (target.id == "me") d.speakers.firstOrNull { it.owner } ?: SpeakerInfo(PROVISIONAL, ownerName, "owner", true, null, owner = true)
            else d.speakers.firstOrNull { it.person == target.id } ?: SpeakerInfo(PROVISIONAL, "…", target.id, false, null)
        is LineTarget.Name -> d.speakers.firstOrNull { it.named && it.label.equals(target.name.trim(), ignoreCase = true) }
            ?: SpeakerInfo(PROVISIONAL, target.name.trim(), null, true, null)
        LineTarget.New -> SpeakerInfo(PROVISIONAL, "Someone new", null, false, null)
    }

    /** A registry person picked in the sheet: their voice when they have one, else their name linked to the registry. */
    fun target(p: RegistryPerson): LineTarget = when {
        p.owner -> LineTarget.Person("me")
        p.voices.isNotEmpty() -> LineTarget.Person(p.voices.first())
        else -> LineTarget.Name(p.name, p.id)
    }

    /** Optimistic update: [refs] are now spoken by [to] (as set by the user, or by a suggestion when [suggested]). */
    fun assign(d: MeetingDetail, refs: Collection<LineRef>, to: SpeakerInfo, suggested: Boolean = false): MeetingDetail {
        val set = refs.toSet()
        val turns = d.turns.map { if (it.ref in set) it.copy(speaker = to.speaker, by = if (suggested) "suggestion" else "user") else it }
        val speakers = if (d.speaker(to.speaker) == null) d.speakers + to else d.speakers
        val sug = d.lineSuggestions.copy(items = d.lineSuggestions.items.mapNotNull { item ->
            val left = item.lines.filter { it.ref !in set }
            if (left.isEmpty()) null else item.copy(count = left.size, lines = left)
        })
        return d.copy(turns = turns, speakers = speakers.filter { sp -> turns.any { it.speaker == sp.speaker } }, lineSuggestions = sug)
    }

    /** The server's attribution replaces ours. */
    fun apply(d: MeetingDetail, u: LineUpdate): MeetingDetail = d.copy(turns = u.turns, speakers = u.speakers, lineSuggestions = u.suggestions)

    /** A suggestion the user said "Not now" to (or applied) is gone. */
    fun without(s: LineSuggestions, speaker: Int): LineSuggestions = s.copy(items = s.items.filter { it.speaker != speaker })

    fun toggle(selected: Set<LineRef>, ref: LineRef): Set<LineRef> = if (ref in selected) selected - ref else selected + ref

    /** The selected lines in transcript order. */
    fun selectedTurns(d: MeetingDetail, selected: Set<LineRef>): List<TurnInfo> = d.turns.filter { it.ref in selected }

    /** "Maya Chen" / "You" - how a speaker is shown in the transcript and the sheet. */
    fun who(sp: SpeakerInfo?): String = when {
        sp == null -> "Someone"
        sp.owner -> "You"
        else -> sp.label
    }

    /** Snackbar after assigning: "Assigned to Тимур", "3 lines assigned to you". */
    fun assigned(count: Int, label: String, owner: Boolean): String {
        val who = if (owner) "you" else label
        return if (count == 1) "Assigned to $who" else "$count lines assigned to $who"
    }

    /** Suggestion banner: "14 more lines sound like Тимур", "1 more line sounds like you". */
    fun banner(item: LineSuggestion, owner: Boolean): String {
        val who = if (owner) "you" else item.label
        return if (item.count == 1) "1 more line sounds like $who" else "${item.count} more lines sound like $who"
    }

    /** The sheet's header for several lines: "3 lines · 0:07–1:20". */
    fun span(turns: List<TurnInfo>): String {
        if (turns.isEmpty()) return ""
        val range = Clock.format(turns.minOf { it.start }) + "–" + Clock.format(turns.maxOf { it.end })
        return if (turns.size == 1) Clock.format(turns[0].start) else "${turns.size} lines · $range"
    }

    /** The transcript line a suggested line refers to (same words, else the line it overlaps most). */
    fun turnFor(turns: List<TurnInfo>, line: SuggestedLine): TurnInfo? =
        turns.firstOrNull { it.ref == line.ref }
            ?: turns.filter { it.w0 <= line.w1 && line.w0 <= it.w1 }.maxByOrNull { minOf(it.w1, line.w1) - maxOf(it.w0, line.w0) }

    /** Keep asking for suggestions while the server is still learning, for at most [maxMs]. */
    fun keepPolling(pending: Boolean, elapsedMs: Long, maxMs: Long = POLL_FOR_MS): Boolean = pending && elapsedMs < maxMs
    const val POLL_EVERY_MS = 3_000L
    const val POLL_FOR_MS = 4 * 60_000L
}

data class SuggestionInfo(
    val name: String, val person: String?, val meetings: Int, val voice: Double?, val confidence: String, val evidence: List<String>,
    /** The one person in the people registry with exactly this full name, if any. */
    val personId: String? = null, val personName: String? = null,
)

/** A person in the owner's people registry (Telegram, Contacts, Calendar, meeting voices...). */
data class RegistryPerson(
    val id: String, val name: String, val owner: Boolean = false, val aliases: List<String> = emptyList(),
    val sources: List<String> = emptyList(), val hints: List<String> = emptyList(), val voices: List<String> = emptyList(),
    val recordings: Int = 0,
)

data class Identifier(val kind: String, val value: String, val source: String?, val verified: Boolean)
data class CardVoice(val id: String, val label: String, val named: Boolean, val owner: Boolean, val meetings: Int)
data class PersonEvent(
    val title: String, val start: String?, val end: String?, val location: String, val attendees: List<String>, val recording: String?,
)
data class PersonCard(
    val person: RegistryPerson, val identifiers: List<Identifier>, val voices: List<CardVoice>,
    val recordings: List<RemoteRecording>, val events: List<PersonEvent>,
    /** After a rename: how many meetings' notes and PDFs the server rewrote. */
    val relabelled: Int = 0,
)
data class SameGroup(val members: List<RegistryPerson>, val rule: String, val why: String)
data class SameQuestions(val groups: List<SameGroup>, val remaining: Int)

/** Pure helpers for registry people (unit-tested). */
object Registry {
    private val SOURCE_LABELS = linkedMapOf("voice" to "Voice", "telegram" to "Telegram", "contacts" to "Contacts",
        "calendar" to "Calendar", "whatsapp" to "WhatsApp")

    fun sourceLabel(code: String): String = SOURCE_LABELS[code] ?: code.replaceFirstChar { it.uppercase() }

    /** Why the registry thinks these records might be one person. */
    fun ruleLabel(rule: String): String = when (rule) {
        "full_name" -> "Same full name"
        "alias_full" -> "One is known by the other's full name"
        "family" -> "Same surname, related first names"
        "skeleton" -> "Same name, different spelling"
        else -> rule.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    /** Contact rows worth showing (voices and contact-book ids are internal). */
    fun contactRows(ids: List<Identifier>): List<Identifier> =
        ids.filter { it.kind in listOf("tg", "email", "phone", "wa") }
            .sortedBy { listOf("tg", "phone", "wa", "email").indexOf(it.kind) }

    fun kindLabel(kind: String): String = when (kind) {
        "tg" -> "Telegram"; "email" -> "Email"; "phone" -> "Phone"; "wa" -> "WhatsApp"; else -> kind
    }

    /** "15555550102" -> "+15555550102"; e-mails and ids as they are. */
    fun display(id: Identifier): String = when (id.kind) {
        "phone", "wa" -> if (id.value.all { it.isDigit() }) "+${id.value}" else id.value
        "tg" -> "id ${id.value}"
        else -> id.value
    }

    /** What tapping a contact row opens. */
    fun uri(id: Identifier): String? = when (id.kind) {
        "email" -> "mailto:${id.value}"
        "phone" -> "tel:+${id.value.filter { it.isDigit() }}"
        "wa" -> "https://wa.me/${id.value.filter { it.isDigit() }}"
        "tg" -> "tg://user?id=${id.value}"
        else -> null
    }

    /** "3 recordings" / "Telegram · Contacts" - the second line of a person row. */
    fun subtitle(p: RegistryPerson): String {
        val parts = mutableListOf<String>()
        if (p.recordings > 0) parts += "${p.recordings} recording${if (p.recordings == 1) "" else "s"}"
        if (p.aliases.isNotEmpty()) parts += "also " + p.aliases.take(2).joinToString(", ")
        if (parts.isEmpty()) parts += p.hints.take(2)
        return parts.joinToString(" · ")
    }

    /** The "same" button label for a selection (indexes picked out of [size] members). */
    fun sameLabel(picked: Set<Int>, size: Int): String =
        if (picked.isEmpty() || picked.size == size) "Same person" else "These ${picked.size} are one person"

    /** Snackbar after a "Same person?" answer: "Merged into one person · 270 left"; null for a skip. */
    fun answered(verdict: String, picked: Int, size: Int, remaining: Int): String? {
        val head = when (verdict) {
            "same" -> if (picked in 2 until size) "Merged $picked records into one person" else "Merged into one person"
            "different" -> if (picked in 1 until size) "Noted: the picked ones are someone else" else "Noted: different people"
            else -> return null
        }
        return head + if (remaining > 0) " · $remaining left" else " · all done"
    }

    /** A "same" answer needs everyone, or at least two picked. */
    fun canAnswerSame(picked: Set<Int>): Boolean = picked.isEmpty() || picked.size >= 2
}

data class VoiceInfo(
    val id: String, val name: String?, val owner: Boolean, val label: String, val meetings: Int, val seconds: Double,
    val suggestions: List<SuggestionInfo> = emptyList(),
    val lastSeen: String? = null,
    val recognition: Recognition? = null,
)

object Feedback {
    /** Snackbar after a "not X" answer: "Noted: not you — now voice #412". */
    fun notConfirmation(who: String, now: String?): String =
        "Noted: not $who" + (now?.takeIf { it.isNotBlank() && it != who }?.let { " \u2014 now $it" } ?: "")

    /** Snackbar after naming a speaker or a voice: "Named Maya Chen", "Marked as you". */
    fun named(name: String, me: Boolean): String = if (me) "Marked as you" else "Named $name"
}

/** What a voiceprint learned from the user's answers. */
data class Recognition(val samples: Int, val confirmed: Int, val negatives: Int) {
    /** "Recognition: 3 confirmed samples · learns from your answers" */
    fun describe(): String {
        val parts = mutableListOf(if (confirmed == 0) "nothing confirmed yet" else "$confirmed confirmed sample${if (confirmed == 1) "" else "s"}")
        if (negatives > 0) parts += "$negatives correction${if (negatives == 1) "" else "s"}"
        parts += "learns from your answers"
        return "Recognition: " + parts.joinToString(" · ")
    }
}

data class SampleInfo(
    val source: String, val kind: String, val job: String?, val speaker: Int?, val title: String, val date: String?,
    val seconds: Double, val inVoiceprint: Boolean, val confirmed: Boolean, val score: Double?,
    val place: String? = null, val lat: Double? = null, val lng: Double? = null, val event: String? = null,
)

data class SimilarInfo(val id: String, val label: String, val score: Double, val named: Boolean)
data class VoiceDetail(val voice: VoiceInfo, val samples: List<SampleInfo>, val similar: List<SimilarInfo>)

object Suggestions {
    /** "Probably Diego — named in 2 meetings, sounds 62% like Diego" */
    fun describe(s: SuggestionInfo, ownerName: String? = null): String {
        val who = if (ownerName != null && s.name == ownerName) "you" else s.name
        val parts = mutableListOf<String>()
        if (s.meetings > 0) parts += "named ${s.name} in ${s.meetings} meeting${if (s.meetings == 1) "" else "s"}"
        s.voice?.let { parts += "sounds ${Math.round(it * 100)}% like $who" }
        val head = when (s.confidence) { "high" -> "Probably"; "medium" -> "Maybe"; else -> "Possibly" }
        return "$head $who" + if (parts.isEmpty()) "" else " — " + parts.joinToString(", ")
    }
}

object Clock {
    /** 75.4 -> "1:15", 3725 -> "1:02:05" */
    fun format(seconds: Double): String {
        val s = seconds.toLong().coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    /** Index of the transcript turn being spoken at [positionS] (last turn that started), or -1. */
    fun currentTurn(turns: List<TurnInfo>, positionS: Double): Int = turns.indexOfLast { it.start <= positionS }
}

/** Pure helpers for the UI (unit-tested, no Android types). */
object Ui {
    private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August",
        "September", "October", "November", "December")
    private val SHORT = MONTHS.map { it.take(3) }

    /** "2026-10-05T15:29:26" -> "October 2026" ("Processing" when unknown). */
    fun monthHeader(iso: String?): String {
        if (iso == null || iso.length < 7) return "Processing"
        val m = iso.substring(5, 7).toIntOrNull() ?: return "Processing"
        return "${MONTHS[m - 1]} ${iso.substring(0, 4)}"
    }

    /** "2026-10-05T15:29:26" -> "Oct 5, 15:29"; with year when [withYear]. */
    fun shortDate(iso: String?, withYear: Boolean = false): String {
        if (iso == null || iso.length < 16) return ""
        val m = iso.substring(5, 7).toIntOrNull() ?: return ""
        val d = iso.substring(8, 10).toInt()
        val year = if (withYear) " ${iso.substring(0, 4)}" else ""
        return "${SHORT[m - 1]} $d$year, ${iso.substring(11, 16)}"
    }

    fun groupByMonth(rows: List<RemoteRecording>): List<Pair<String, List<RemoteRecording>>> =
        rows.groupBy { if (it.done) monthHeader(it.meetingStart) else "Processing" }
            .toList()
            .sortedWith(compareBy({ it.first != "Processing" }, { -(it.second.firstOrNull()?.meetingStart?.let { s -> sortKey(s) } ?: 0L) }))

    private fun sortKey(iso: String): Long = iso.filter { it.isDigit() }.take(14).padEnd(14, '0').toLongOrNull() ?: 0L

    /** Case-insensitive search across title, people, place and event. */
    fun matches(r: RemoteRecording, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        val hay = listOfNotNull(r.title, r.filename, r.place?.label, r.event) + r.participants.map { it.label }
        return hay.any { it.lowercase().contains(q) }
    }

    /** "Sam Okafor" -> "SO", "Alex" -> "A", "voice #19" -> "19", "Speaker 2" -> "2". */
    fun initials(label: String): String {
        val l = label.trim()
        Regex("""^(?:voice #|Speaker )(\d+)$""").find(l)?.let { return it.groupValues[1] }
        val words = l.split(Regex("""\s+""")).filter { it.isNotEmpty() && it[0].isLetter() }
        return when {
            words.isEmpty() -> "?"
            words.size == 1 -> words[0].take(1).uppercase()
            else -> (words[0].take(1) + words[1].take(1)).uppercase()
        }
    }

    /** Stable palette slot for a person (same colour everywhere in the app). */
    fun colorSlot(key: String, slots: Int): Int = Math.floorMod(key.hashCode(), slots)
}


/** One row of "Sent from this phone": one recording, its current state, and (tap) the attempts behind it. */
data class UploadRow(
    val time: Long, val name: String, val text: String, val tone: Tone, val recordingId: String? = null,
    /** 0..1 while bytes are on their way (or partly there), else null. */
    val progress: Float? = null,
    /** Newest first. */
    val history: List<FileUpload.Attempt> = emptyList(),
    val key: String = name,
) {
    enum class Tone { Done, Working, Problem, Neutral, Held }
}

/** Pure helpers for showing what is in flight: downloads, server work, recordings being processed (unit-tested). */
object Progress {
    /** The pipeline's steps, in order, as the server names them in a job's `stage`. */
    val STEPS = listOf("transcribing", "recognising voices", "summarizing", "writing")

    /** Server work that will finish on its own soon: worth polling for while a screen shows it. A "retry" waits
     *  minutes to hours (backoff), "failed" and "done" never change on their own. */
    fun inFlight(status: String?): Boolean = status == "queued" || status == "processing"

    /** "Transcribing…" - what a recording that is not done is going through right now. */
    fun stageLabel(status: String?, stage: String?): String = when (status) {
        "done" -> "Done"
        "failed" -> "Failed"
        "retry" -> "Hit a snag — retrying soon"
        else -> when (stage) {
            "transcribing" -> "Transcribing…"
            "recognising voices" -> "Recognising voices…"
            "summarizing" -> "Summarizing…"
            "writing" -> "Writing notes…"
            "sending" -> "Sending to Telegram…"
            else -> if (status == "processing") "Starting…" else "Waiting in line…"
        }
    }

    /** How many of [STEPS] are finished (0 while queued; all of them once sending or done). */
    fun stepsDone(status: String?, stage: String?): Int = when {
        status == "done" || stage == "sending" || stage == "done" -> STEPS.size
        else -> STEPS.indexOf(stage).coerceAtLeast(0)
    }

    /** "Step 3 of 4" while the server works through [STEPS]; null while queued or past the last one. */
    fun step(status: String?, stage: String?): String? {
        val done = stepsDone(status, stage)
        return if (status == "processing" && stage in STEPS) "Step ${done + 1} of ${STEPS.size}" else null
    }

    /** Polling while something is in flight: every 3 s for the first half minute, then backing off to 30 s. */
    fun pollDelayMs(attempt: Int): Long = when {
        attempt < 10 -> 3_000L
        else -> minOf(30_000L, (3_000L * Math.pow(1.25, (attempt - 9).toDouble())).toLong())
    }

    /** "Named Maya Chen — relabelled 12 recordings": a server answer that rewrote notes says how many. */
    fun saved(head: String, relabelled: Int): String = when {
        relabelled <= 0 -> head
        relabelled == 1 -> "$head — relabelled 1 recording"
        else -> "$head — relabelled $relabelled recordings"
    }

    /** 0..1 for a determinate bar, or null when the size is unknown. */
    fun fraction(done: Long, total: Long): Float? = if (total <= 0) null else (done.toDouble() / total).coerceIn(0.0, 1.0).toFloat()

    /** "12.3 of 48.0 MB · 25%"; "12.3 MB" when the server sent no length. */
    fun downloaded(done: Long, total: Long): String {
        fun mb(b: Long) = "%.1f".format(java.util.Locale.US, b / 1_048_576.0)
        val f = fraction(done, total) ?: return "${mb(done)} MB"
        return "${mb(done)} of ${mb(total)} MB · ${(f * 100).toInt()}%"
    }

    /** Copies [input] to [output], reporting bytes copied so far after every chunk; stops when [cancelled]. */
    fun copy(input: InputStream, output: java.io.OutputStream, cancelled: () -> Boolean = { false }, onProgress: (Long) -> Unit): Long {
        val buf = ByteArray(1 shl 16)
        var done = 0L
        while (true) {
            if (cancelled()) throw java.util.concurrent.CancellationException("cancelled")
            val n = input.read(buf)
            if (n < 0) break
            output.write(buf, 0, n)
            done += n
            onProgress(done)
        }
        return done
    }
}

/** The in-app update, as the Settings card shows it. */
sealed interface UpdateState {
    /** A newer build exists. */
    data object Available : UpdateState
    data class Downloading(val done: Long, val total: Long) : UpdateState
    data object Verifying : UpdateState
    /** Downloaded and verified; the install prompt was shown (tap again if it was dismissed). */
    data object Ready : UpdateState
    data class Failed(val message: String) : UpdateState
}


/**
 * Sending a change again after a network blip - only when the request certainly never reached the server
 * (the name did not resolve, nothing answered), so a change is never applied twice. Time-outs and HTTP
 * errors are not retried: the server may have done the work, or said no.
 */
object NetRetry {
    /** Waits before each new attempt (~1 min in total), then the error is shown with Retry. */
    val WAITS_MS = listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 30_000L)

    fun neverSent(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(5).any {
        it is java.net.UnknownHostException || it is java.net.ConnectException || it is java.net.NoRouteToHostException
    }

    fun <T> call(waits: List<Long> = WAITS_MS, sleep: (Long) -> Unit = Thread::sleep, onWaiting: (String) -> Unit = {}, block: () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: Exception) {
                if (!neverSent(e) || attempt >= waits.size) throw e
                onWaiting("No connection — trying again…")
                sleep(waits[attempt++])
            }
        }
    }
}

/**
 * "Discuss in Telegram": the owner's bot opened with recordings already loaded. One recording opens
 * `https://t.me/<bot>?start=rec_<job id without hyphens>` straight away; a selection asks the server for a short-lived
 * handle (`d_<id>`) first. Telegram passes the start parameter (≤ 64 of `[A-Za-z0-9_-]`) to the bot as `/start <payload>`.
 */
object Discuss {
    /** The most recordings the server takes in one discussion. */
    const val MAX = 25
    private val PAYLOAD = Regex("^[A-Za-z0-9_-]{1,64}$")
    private val BOT = Regex("^[A-Za-z0-9_]{5,32}$")
    private val JOB = Regex("^(\\d{8})-(\\d{6})-([0-9a-f]{8})$")

    fun validPayload(p: String): Boolean = PAYLOAD.matches(p)

    /** `20261005-152926-0d04c7ba` → `202610051529260d04c7ba`; other ids stay as they are. */
    fun compactId(jobId: String): String = JOB.matchEntire(jobId)?.groupValues?.drop(1)?.joinToString("") ?: jobId

    fun recordingPayload(jobId: String): String? = ("rec_" + compactId(jobId)).takeIf(::validPayload)

    /** The t.me link, or null when the bot name or the payload would not make a valid one. */
    fun botUrl(bot: String?, payload: String?): String? {
        val name = bot?.trim()?.removePrefix("@") ?: return null
        if (!BOT.matches(name) || payload == null || !validPayload(payload)) return null
        return "https://t.me/$name?start=$payload"
    }

    /** The bot chat itself, no start payload: the Telegram app's own link first, then t.me (app or browser). */
    fun chatUrls(bot: String?): List<String> {
        val name = bot?.trim()?.removePrefix("@")?.takeIf { BOT.matches(it) } ?: return emptyList()
        return listOf("tg://resolve?domain=$name", "https://t.me/$name")
    }

    fun openedMessage(thread: String): String = "Opened thread «$thread» in Telegram"

    fun noTelegramApp(thread: String): String = "Thread «$thread» is ready, but no app can open Telegram"

    fun fallbackMessage(why: String): String = "Couldn't open a thread ($why); opened the bot with the recording instead"

    /** Long-press / tap in selection mode: a processed recording joins or leaves the selection (order kept, at most [MAX]).
     *  Returns null once nothing is selected (selection mode ends). */
    fun toggle(selected: List<String>, r: RemoteRecording): List<String>? {
        if (!r.done) return selected.ifEmpty { null }
        val next = if (r.id in selected) selected - r.id else if (selected.size >= MAX) selected else selected + r.id
        return next.ifEmpty { null }
    }

    /** The selection in the order the list shows it (newest first), dropping anything no longer listed. */
    fun ordered(selected: Collection<String>, rows: List<RemoteRecording>): List<String> =
        rows.map { it.id }.filter { it in selected }

    fun barLabel(n: Int): String = "Discuss ($n)"

    /** Why the button is off (null: it works). [bot] is the server's answer, [error] why there is none yet. */
    fun unavailable(bot: String?, loaded: Boolean, error: String? = null): String? = when {
        error != null -> "Can't reach the server: $error"
        !loaded -> "Checking the Telegram bot…"
        bot.isNullOrBlank() || !BOT.matches(bot.removePrefix("@")) -> "The server has no Telegram bot set up"
        else -> null
    }
}

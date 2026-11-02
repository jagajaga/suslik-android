/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

/**
 * One sample a voice is built from (meeting-sync `GET /v1/voices/<id>` → samples[]): a meeting speaker
 * ([job] + [speaker], source "meeting:<job>:<n>"), lines the owner labelled ("lines:<job>:<n>"), or a Telegram voice note.
 * [inVoiceprint] false = a meeting linked to the person whose speaker is not part of the voiceprint.
 */
data class VoiceSample(
  val source: String,
  val kind: String,
  val job: String?,
  val speaker: Int?,
  val title: String,
  /** ISO local start of the meeting, or null. */
  val date: String?,
  val seconds: Double,
  val inVoiceprint: Boolean,
  val confirmed: Boolean,
  /** How sure the match was (0..1), or null. */
  val score: Double?,
)

/** Another voice, offered when merging this one or saying it is someone else. */
data class VoiceChoice(
  val id: String,
  val label: String,
  val named: Boolean,
  val owner: Boolean,
  val meetings: Int,
  /** How alike it sounds (0..1) when meeting-sync lists it as similar, else null. */
  val similarity: Double? = null,
  /** A fixed Telegram X accent (demo people); null = the one People picks from the id. */
  val accent: Int? = null,
)

/** What can be done with one sample, in the order the option sheet lists them. */
enum class SampleAction {
  /** Listen to the speaker's clips from that meeting. */
  PLAY,
  /** Open the recording. */
  OPEN_MEETING,
  /** "Not <name>": a counter-example; the meeting speaker is matched again (`/v1/voices/<id>/samples/<source>/not`). */
  NOT_THEM,
  /** Split off as a new voice (`/v1/voices/split`). */
  SPLIT,
  /** Split off and merge the new voice into one picked from the list (split, then `/v1/voices/<new>/merge`). */
  MOVE,
}

/** Pure rules of the person page's voice section (JVM-tested). */
object VoiceSamples {
  /** meeting-sync path of the speaker's clips from that meeting (Ogg), or null for a voice note. */
  fun audioPath(s: VoiceSample): String? {
    val job = s.job ?: return null
    val n = s.speaker ?: return null
    return "/v1/recordings/" + java.net.URLEncoder.encode(job, "UTF-8").replace("+", "%20") + "/speakers/" + n + "/sample"
  }

  /** Row title: the meeting's title; a voice note or an untitled recording get the given words. */
  fun title(s: VoiceSample, voiceNote: String, recording: String): String =
    if (s.kind == "voice note") voiceNote else s.title.ifBlank { recording }

  /**
   * Row caption: "Oct 29 · 4:26 · match 82% · confirmed", "linked only" for a meeting outside the voiceprint.
   * [date] formats an ISO date, [clock] a length in seconds, [match] a percentage.
   */
  fun caption(
    s: VoiceSample, date: (String) -> String, clock: (Double) -> String, match: (Int) -> String,
    confirmed: String, linkedOnly: String,
  ): String = buildList {
    s.date?.let(date)?.takeIf { it.isNotEmpty() }?.let { add(it) }
    if (s.seconds > 0) add(clock(s.seconds))
    s.score?.takeIf { it > 0 }?.let { add(match(Math.round(it * 100).toInt().coerceIn(0, 100))) }
    if (s.confirmed) add(confirmed)
    if (!s.inVoiceprint) add(linkedOnly)
  }.joinToString(" · ")

  /**
   * Actions on a sample. Splitting only works on what the voiceprint holds (meeting-sync answers 404 otherwise);
   * "not them" works on those and on linked meetings; nothing can be split off a voice made of one sample.
   */
  fun actions(s: VoiceSample, samplesInVoiceprint: Int): List<SampleAction> = buildList {
    if (audioPath(s) != null) add(SampleAction.PLAY)
    if (s.job != null) add(SampleAction.OPEN_MEETING)
    add(SampleAction.NOT_THEM)
    if (s.inVoiceprint && samplesInVoiceprint > 1) {
      add(SampleAction.SPLIT)
      add(SampleAction.MOVE)
    }
  }

  /** Samples as listed: the voiceprint's newest first, then linked meetings newest first. */
  fun ordered(samples: List<VoiceSample>): List<VoiceSample> =
    samples.sortedWith(compareBy<VoiceSample> { !it.inVoiceprint }.thenByDescending { it.date ?: "" })

  /**
   * Voices to merge [self] with or move a sample to: the ones that sound alike first (most alike on top), then you,
   * then everyone named, alphabetically. Unnamed voices are offered only when they sound alike.
   */
  fun choices(self: String, voices: List<VoiceChoice>, similar: List<VoiceChoice>): List<VoiceChoice> {
    val alike = similar.filter { it.id != self }.associateBy { it.id }
    val known = voices.filter { it.id != self }.associateBy { it.id }
    val alikeRows = alike.values.map { s -> (known[s.id] ?: s).copy(similarity = s.similarity) }
      .sortedByDescending { it.similarity ?: 0.0 }
    val rest = known.values.filter { it.id !in alike && (it.named || it.owner) }
      .sortedWith(compareBy<VoiceChoice> { !it.owner }.thenBy { it.label.lowercase() })
    return alikeRows + rest
  }

  /** "· 3 recordings relabelled" for the confirmation toast, or "" when nothing changed. */
  fun relabelled(n: Int, word: (Int) -> String): String = if (n > 0) " · " + word(n) else ""
}

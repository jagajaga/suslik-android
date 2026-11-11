/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.people

import org.json.JSONArray
import org.json.JSONObject

/**
 * The People list and a person's page as JSON, for the phone's cache ([me.jagajaga.suslik.cache.SusCache]): what a
 * screen showed comes back exactly (PeopleCodecTest round-trips every field). Anything unreadable is null, and the
 * screen loads as if nothing was saved.
 */
object PeopleCodec {
  /** Bumped when a saved page could no longer be read the same way: old entries are then ignored. */
  private const val VERSION = 1

  fun encode(list: PeopleList): String = JSONObject().put("v", VERSION)
    .put("people", JSONArray(list.people.map(::person)))
    .put("unknown", JSONArray(list.unknown.map { v ->
      JSONObject().put("id", v.id).put("label", v.label).put("meetings", v.meetings).putOpt("lastSeen", v.lastSeen).putOpt("suggestion", v.suggestion)
    })).toString()

  fun list(text: String): PeopleList? = runCatching {
    val o = JSONObject(text)
    if (o.optInt("v") != VERSION) return null
    PeopleList(o.getJSONArray("people").objects().map(::person), o.getJSONArray("unknown").objects().map { v ->
      VoiceEntry(v.getString("id"), v.getString("label"), v.getInt("meetings"), v.str("lastSeen"), v.str("suggestion"))
    })
  }.getOrNull()

  fun encode(p: PersonPage): String = JSONObject().put("v", VERSION)
    .put("id", p.id).put("name", p.name).putOpt("company", p.company).putOpt("lastMet", p.lastMet).putOpt("accent", p.accent)
    .putOpt("voiceId", p.voiceId).put("clips", p.clips).put("clipMeetings", p.clipMeetings)
    .put("contacts", JSONArray(p.contacts.map { JSONObject().put("kind", it.kind).put("value", it.value) }))
    .put("aliases", JSONArray(p.aliases))
    .put("meetings", JSONArray(p.meetings.map { m ->
      JSONObject().put("id", m.id).put("title", m.title).putOpt("start", m.start).putOpt("durationS", m.durationS).putOpt("place", m.place)
        .putOpt("summary", m.summary).putOpt("emoji", m.emoji).putOpt("accent", m.accent)
    }))
    .putOpt("registryId", p.registryId)
    .put("samples", JSONArray(p.samples.map { s ->
      JSONObject().put("source", s.source).put("kind", s.kind).putOpt("job", s.job).putOpt("speaker", s.speaker).put("title", s.title)
        .putOpt("date", s.date).put("seconds", s.seconds).put("inVoiceprint", s.inVoiceprint).put("confirmed", s.confirmed).putOpt("score", s.score)
    }))
    .put("similar", JSONArray(p.similar.map { c ->
      JSONObject().put("id", c.id).put("label", c.label).put("named", c.named).put("owner", c.owner).put("meetings", c.meetings)
        .putOpt("similarity", c.similarity).putOpt("accent", c.accent)
    }))
    .put("owner", p.owner).toString()

  fun person(text: String): PersonPage? = runCatching {
    val o = JSONObject(text)
    if (o.optInt("v") != VERSION) return null
    PersonPage(
      id = o.getString("id"), name = o.getString("name"), company = o.str("company"), lastMet = o.str("lastMet"),
      accent = o.int("accent"), voiceId = o.str("voiceId"), clips = o.getInt("clips"), clipMeetings = o.getInt("clipMeetings"),
      contacts = o.getJSONArray("contacts").objects().map { Contact(it.getString("kind"), it.getString("value")) },
      aliases = o.getJSONArray("aliases").strings(),
      meetings = o.getJSONArray("meetings").objects().map { m ->
        MeetingEntry(m.getString("id"), m.getString("title"), m.str("start"), m.double("durationS"), m.str("place"),
          m.str("summary"), m.str("emoji"), m.int("accent"))
      },
      registryId = o.str("registryId"),
      samples = o.getJSONArray("samples").objects().map { s ->
        VoiceSample(s.getString("source"), s.getString("kind"), s.str("job"), s.int("speaker"), s.getString("title"), s.str("date"),
          s.getDouble("seconds"), s.getBoolean("inVoiceprint"), s.getBoolean("confirmed"), s.double("score"))
      },
      similar = o.getJSONArray("similar").objects().map { c ->
        VoiceChoice(c.getString("id"), c.getString("label"), c.getBoolean("named"), c.getBoolean("owner"), c.getInt("meetings"),
          c.double("similarity"), c.int("accent"))
      },
      owner = o.getBoolean("owner"),
    )
  }.getOrNull()

  private fun person(p: PersonEntry): JSONObject = JSONObject().put("id", p.id).put("name", p.name).put("meetings", p.meetings)
    .putOpt("lastSeen", p.lastSeen).putOpt("company", p.company).putOpt("accent", p.accent).put("aliases", JSONArray(p.aliases))

  private fun person(o: JSONObject) = PersonEntry(o.getString("id"), o.getString("name"), o.getInt("meetings"), o.str("lastSeen"),
    o.str("company"), o.int("accent"), o.getJSONArray("aliases").strings())

  private fun JSONObject.str(key: String): String? = if (has(key) && !isNull(key)) getString(key) else null
  private fun JSONObject.int(key: String): Int? = if (has(key) && !isNull(key)) getInt(key) else null
  private fun JSONObject.double(key: String): Double? = if (has(key) && !isNull(key)) getDouble(key) else null
  private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
  private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }
}

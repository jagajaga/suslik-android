/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A person's dossier as the gateway sends it (GET /api/v1/people/{id}/dossier): who they are, sourced facts, recent
 * topics, open threads both ways, the last contact, contacts from the records and how much there is on them
 * (pure, JVM-tested; drawn by the person screen's Info tab).
 */
public final class PersonDossier {
  public static final String READY = "ready", BUILDING = "building", EMPTY = "empty";

  /** A record a claim comes from; [meeting], [note] or [chat] says where to open it. */
  public static final class Source {
    public final String id, kind, title, date, meeting, note;
    public final long chat, message;

    Source (String id, String kind, String title, String date, String meeting, String note, long chat, long message) {
      this.id = id; this.kind = kind; this.title = title; this.date = date; this.meeting = meeting; this.note = note; this.chat = chat; this.message = message;
    }
  }

  /** A fact, topic or thread; [who] is "you" (the owner owes it) or "them" for threads, null otherwise. */
  public static final class Item {
    public final String text, who;
    public final List<String> sources;

    Item (String text, String who, List<String> sources) { this.text = text; this.who = who; this.sources = sources; }
  }

  public static final class Contact {
    public final String kind, value, label;
    public final long telegramChatId;

    Contact (String kind, String value, String label, long telegramChatId) { this.kind = kind; this.value = value; this.label = label; this.telegramChatId = telegramChatId; }
  }

  public final String status;
  public final String summary;
  public final List<Item> facts, topics, threads;
  public final Item lastContact;
  public final String lastContactDate, lastContactKind;
  public final List<Contact> contacts;
  public final Map<String, Source> sources;
  /** meetings, notes, emails, telegram, chats */
  public final Map<String, Integer> counts;
  public final int sourceCount;
  public final long updatedAt;

  private PersonDossier (String status, String summary, List<Item> facts, List<Item> topics, List<Item> threads, Item lastContact, String lastContactDate,
                         String lastContactKind, List<Contact> contacts, Map<String, Source> sources, Map<String, Integer> counts, int sourceCount, long updatedAt) {
    this.status = status; this.summary = summary; this.facts = facts; this.topics = topics; this.threads = threads; this.lastContact = lastContact;
    this.lastContactDate = lastContactDate; this.lastContactKind = lastContactKind; this.contacts = contacts; this.sources = sources; this.counts = counts;
    this.sourceCount = sourceCount; this.updatedAt = updatedAt;
  }

  public boolean ready () { return READY.equals(status); }
  public boolean building () { return BUILDING.equals(status); }
  public boolean hasContent () { return !summary.isEmpty() || !facts.isEmpty() || !threads.isEmpty(); }

  /** The first source of [item] that can be opened, or null. */
  public Source firstSource (Item item) {
    if (item == null) return null;
    for (String id : item.sources) {
      Source s = sources.get(id);
      if (s != null && (s.meeting != null || s.note != null || s.chat != 0)) return s;
    }
    return null;
  }

  /** "4 Nov meeting · Проект Атлас…": where [item] comes from, for its second line. */
  public String sourceLine (Item item, java.util.function.Function<String, String> date) {
    Source s = firstSource(item);
    if (s == null) return "";
    StringBuilder b = new StringBuilder();
    if (s.date != null && !s.date.isEmpty()) b.append(date.apply(s.date)).append(" · ");
    b.append(s.title);
    int more = item.sources.size() - 1;
    if (more > 0) b.append(" +").append(more);
    return b.toString();
  }

  /** Drops a struck fact at once (the server remembers it). */
  public PersonDossier without (Item item) {
    List<Item> f = new ArrayList<>(facts); f.remove(item);
    List<Item> t = new ArrayList<>(threads); t.remove(item);
    List<Item> p = new ArrayList<>(topics); p.remove(item);
    return new PersonDossier(status, summary, Collections.unmodifiableList(f), Collections.unmodifiableList(p), Collections.unmodifiableList(t),
      lastContact, lastContactDate, lastContactKind, contacts, sources, counts, sourceCount, updatedAt);
  }

  public static PersonDossier parse (String json) {
    JSONObject o;
    try { o = new JSONObject(json); } catch (Exception e) { return empty(); }
    JSONObject d = o.optJSONObject("dossier");
    Map<String, Source> sources = new LinkedHashMap<>();
    JSONArray sa = o.optJSONArray("sources");
    for (int i = 0; sa != null && i < sa.length(); i++) {
      JSONObject s = sa.optJSONObject(i);
      if (s == null) continue;
      JSONObject ref = s.optJSONObject("ref");
      String id = s.optString("id");
      sources.put(id, new Source(id, s.optString("kind"), s.optString("title"), s.optString("date", null),
        ref != null && ref.has("meeting") ? ref.optString("meeting") : null, ref != null && ref.has("note") ? ref.optString("note") : null,
        ref != null ? ref.optLong("chat") : 0, ref != null ? ref.optLong("message") : 0));
    }
    List<Contact> contacts = new ArrayList<>();
    JSONArray ca = o.optJSONArray("contacts");
    for (int i = 0; ca != null && i < ca.length(); i++) {
      JSONObject c = ca.optJSONObject(i);
      if (c == null || c.optString("value").isEmpty()) continue;
      JSONObject ref = c.optJSONObject("ref");
      contacts.add(new Contact(c.optString("kind"), c.optString("value"), c.isNull("label") ? null : c.optString("label", null), ref != null ? ref.optLong("telegramChatId") : 0));
    }
    Map<String, Integer> counts = new LinkedHashMap<>();
    JSONObject co = o.optJSONObject("counts");
    if (co != null) for (String k : new String[] {"meetings", "chats", "notes", "emails", "telegram"}) counts.put(k, co.optInt(k));
    Item last = null;
    String lastDate = null, lastKind = null;
    JSONObject lc = d != null ? d.optJSONObject("lastContact") : null;
    if (lc != null) {
      last = new Item(lc.optString("about"), null, strings(lc.optJSONArray("sources")));
      lastDate = lc.optString("date", null);
      lastKind = lc.optString("kind", null);
    }
    return new PersonDossier(o.optString("status", EMPTY), d != null ? d.optString("summary", "").trim() : "",
      items(d != null ? d.optJSONArray("facts") : null), items(d != null ? d.optJSONArray("topics") : null), items(d != null ? d.optJSONArray("threads") : null),
      last, lastDate, lastKind, Collections.unmodifiableList(contacts), sources, counts, d != null ? d.optInt("sourceCount") : 0, o.optLong("updatedAt"));
  }

  public static PersonDossier empty () {
    return new PersonDossier(EMPTY, "", Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), null, null, null,
      Collections.emptyList(), Collections.emptyMap(), Collections.emptyMap(), 0, 0);
  }

  private static List<Item> items (JSONArray a) {
    List<Item> out = new ArrayList<>();
    for (int i = 0; a != null && i < a.length(); i++) {
      JSONObject x = a.optJSONObject(i);
      if (x == null || x.optString("text").trim().isEmpty()) continue;
      out.add(new Item(x.optString("text").trim(), x.has("who") ? x.optString("who") : null, strings(x.optJSONArray("sources"))));
    }
    return Collections.unmodifiableList(out);
  }

  private static List<String> strings (JSONArray a) {
    List<String> out = new ArrayList<>();
    for (int i = 0; a != null && i < a.length(); i++) out.add(a.optString(i));
    return Collections.unmodifiableList(out);
  }

  /** Phones and emails the page already shows from the people registry are not listed twice. */
  public static List<Contact> merge (List<Contact> dossier, List<String[]> registry) {
    List<Contact> out = new ArrayList<>();
    java.util.Set<String> seen = new java.util.HashSet<>();
    for (String[] r : registry) seen.add(key(r[0], r[1]));
    for (Contact c : dossier) {
      if (seen.add(key(c.kind, c.value))) out.add(c);
    }
    return out;
  }

  private static String key (String kind, String value) {
    String v = value == null ? "" : value.toLowerCase(java.util.Locale.ROOT);
    if ("phone".equals(kind)) v = v.replaceAll("[^0-9]", "");
    return kind + ":" + v;
  }
}

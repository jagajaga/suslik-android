/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The digest's calendar, new-event and lapsed-mark questions (docs/CIRCLES.md §8.5, §15.2; suslik docs/API.md
 * GET /api/v1/asks/digest `questions`): signed by the component that made them (the day signer or desk-export, kind
 * `digest`) and sealed to the approver devices (purpose `digest`). desk-core relays them and cannot read them; the app
 * verifies the signature, checks that the signed item names these sealed bytes, and opens the seal with its audit key.
 * The seal does not decide what may be signed: each signer has its own kinds, each kind one exact change ({@link #read}),
 * and an answer that is anything else drops the whole question. The button says what the change does ({@link
 * Signing#answerLabel}), never the label that came with it, and every item under it has its line.
 */
public final class Digest {
  private Digest () { }

  /** The kinds each signer may ask (desk_digest.py): no other component, no other kind, renders anything. */
  static final Map<String, Set<String>> KINDS;

  static {
    Map<String, Set<String>> m = new HashMap<>();
    m.put("day-signer", Proto.set("calendar", "seen"));
    m.put("desk-export", Proto.set("lapsed"));
    KINDS = Collections.unmodifiableMap(m);
  }

  /** One answer: the one change its button signs. */
  public static final class Answer {
    public final String chain, op, obj;
    public final Map<String, Object> body;

    Answer (String chain, String op, String obj, Map<String, Object> body) {
      this.chain = chain;
      this.op = op;
      this.obj = obj;
      this.body = body;
    }
  }

  /** One calendar change "Seen all" signs, as it is shown: what it is, its day and time, and its title ("" for a removed one). */
  public static final class Entry {
    public final String label, date, time, title;

    Entry (String label, String date, String time, String title) {
      this.label = label;
      this.date = date;
      this.time = time;
      this.title = title;
    }
  }

  /** A question whose signature, seal, kind and every answer check out. */
  public static final class Question {
    public final String id, by, kind, topic, text, detail;
    public final long seq;
    public final List<Answer> answers;
    /** "Seen all": one entry per signed item, in their order. */
    public final List<Entry> entries;
    /** The calendar's own name (a "calendar" question), or "". */
    public final String name;

    Question (String id, String by, String kind, String topic, long seq, String text, String detail, List<Answer> answers, List<Entry> entries, String name) {
      this.id = id;
      this.by = by;
      this.kind = kind;
      this.topic = topic;
      this.seq = seq;
      this.text = text;
      this.detail = detail;
      this.answers = Collections.unmodifiableList(answers);
      this.entries = Collections.unmodifiableList(entries);
      this.name = name;
    }
  }

  /**
   * The signed item {obj, sig, by} of a question ({v, k: "digest", id, kind, seq, sealed_sha256}), over this sealed text:
   * its hash is over the text's ASCII, not over the bytes it decodes to (PROTOCOL.md §9).
   */
  public static boolean verify (CircleLog log, Map<String, Object> item, String sealed) {
    if (log == null || !log.verified() || item == null || !KINDS.containsKey(item.get("by"))) return false;
    String by = (String) item.get("by"), pub = AskCard.key(log.state(), by);
    Map<String, Object> obj = AskCard.map(item.get("obj"));
    if (pub == null || !Proto.componentVerify(pub, by, "digest", obj, AskCard.str(item, "sig"))) return false;
    if (!(obj.get("seq") instanceof Long) || !(obj.get("id") instanceof String)) return false;
    return sealed != null && Proto.hx(Proto.ascii(sealed)).equals(obj.get("sealed_sha256"));
  }

  /**
   * The question inside the seal: dCBOR {v, kind, text, detail, answers: [{id, label, change: {chain, op, obj, body}}]},
   * `entries` on a "seen" one, `name` on a "calendar" one. Throws when no audit key here opens it.
   */
  static Map<String, Object> open (List<byte[]> auditSeeds, String sealed) {
    Map<String, Object> q = Dcbor.map(Dcbor.decode(Seal.openAny(auditSeeds, "digest", sealed)), "a digest question");
    if (!Long.valueOf(Proto.VERSION).equals(q.get("v")) || !(q.get("text") instanceof String) || !(q.get("answers") instanceof List)) {
      throw new ProtoException("not a digest question");
    }
    return q;
  }

  /**
   * The verified [item] with its opened question [q], as what may be shown and answered: the signer asks this kind, the
   * signed and the sealed kind agree, and every answer is exactly a change of that kind. Throws otherwise.
   */
  static Question read (Map<String, Object> item, Map<String, Object> q) {
    Map<String, Object> obj = AskCard.map(item.get("obj"));
    String by = (String) item.get("by"), kind = AskCard.str(obj, "kind");
    if (!KINDS.get(by).contains(kind)) throw new ProtoException("bad_digest: " + by + " asks no " + kind);
    if (!kind.equals(q.get("kind"))) throw new ProtoException("bad_digest: another kind is sealed");
    String text = AskText.line((String) q.get("text"));
    if (text.isEmpty()) throw new ProtoException("bad_digest: no question");
    List<Answer> answers = new ArrayList<>();
    for (Object o : Dcbor.list(q.get("answers"), "answers")) {
      Map<String, Object> c = Dcbor.map(Dcbor.map(o, "an answer").get("change"), "an answer's change");
      if (!c.keySet().equals(Proto.set("chain", "op", "obj", "body"))) throw new ProtoException("bad_digest: a change of " + c.keySet());
      answers.add(new Answer(Dcbor.str(c.get("chain"), "chain"), Dcbor.str(c.get("op"), "op"), Dcbor.str(c.get("obj"), "obj"), Dcbor.map(c.get("body"), "body")));
    }
    if (answers.isEmpty()) throw new ProtoException("bad_digest: no answer");
    List<Entry> entries = new ArrayList<>();
    String name = "";
    if (!"seen".equals(kind) && q.containsKey("entries")) throw new ProtoException("bad_digest: entries no item is signed for");
    String topic;
    switch (kind) {
      case "calendar":
        topic = calendar(answers);
        name = plain(q.get("name"));   // without one nothing says which calendar it is, so nothing is signed
        break;
      case "seen": topic = seen(answers, q.get("entries"), entries); break;
      default: topic = lapsed(answers);
    }
    return new Question((String) obj.get("id"), by, kind, topic, (Long) obj.get("seq"), text,
      q.get("detail") instanceof String ? AskText.line((String) q.get("detail")) : "", answers, entries, name);
  }

  private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

  private static void change (Answer a, String chain, String op, String obj, String... keys) {
    if (!chain.equals(a.chain) || !op.equals(a.op) || !obj.equals(a.obj) || !a.body.keySet().equals(Proto.set(keys))) {
      throw new ProtoException("bad_digest: " + a.chain + " " + a.op + " " + a.obj + " " + a.body.keySet());
    }
  }

  /** calendar: one calendar, each answer another of its classes. */
  private static String calendar (List<Answer> answers) {
    Object h = answers.get(0).body.get("calendar");
    if (!(h instanceof String) || !HASH.matcher((String) h).matches()) throw new ProtoException("bad_digest: no calendar");
    Set<Object> classes = new HashSet<>();
    for (Answer a : answers) {
      change(a, "changes", "calendar.classify", "calendar:" + h, "calendar", "class");
      Object c = a.body.get("class");
      if (!h.equals(a.body.get("calendar")) || !(c instanceof String) || Signing.calendarWord((String) c) == null || !classes.add(c)) throw new ProtoException("bad_digest: class " + c);
    }
    return "calendar:" + h;
  }

  /** A word or name from the seal, as one visible line exactly as it is; throws on anything that could hide or split a row. */
  private static String plain (Object o) {
    if (!(o instanceof String) || !AskText.plain((String) o)) throw new ProtoException("bad_digest: a blank or hidden row");
    return (String) o;
  }

  static final int MAX_SEEN = 200, MAX_TITLE = 200;

  /**
   * seen: one answer over [[event id, updated, event_sha], …], and one entry {item, kind, label, date, time, title} for
   * each item, in the same order, which repeats the whole item (PROTOCOL.md §9). Both lists may be empty.
   */
  private static String seen (List<Answer> answers, Object sealedEntries, List<Entry> out) {
    if (answers.size() != 1) throw new ProtoException("bad_digest: seen has one answer");
    Answer a = answers.get(0);
    change(a, "changes", "calendar.seen", "seen", "items");
    List<Object> items = Dcbor.list(a.body.get("items"), "items"), entries = Dcbor.list(sealedEntries, "entries");
    if (items.size() != entries.size() || items.size() > MAX_SEEN) throw new ProtoException("bad_digest: " + items.size() + " items under " + entries.size() + " entries");
    Set<Object> ids = new HashSet<>();
    for (int i = 0; i < items.size(); i++) {
      List<Object> it = Dcbor.list(items.get(i), "an item");
      Map<String, Object> e = Dcbor.map(entries.get(i), "an entry");
      if (it.size() != 3 || "".equals(it.get(0)) || !ids.add(Dcbor.str(it.get(0), "an event id")) || !e.keySet().equals(Proto.set("item", "kind", "label", "date", "time", "title")) || !it.equals(e.get("item"))) {
        throw new ProtoException("bad_digest: an item without its entry");
      }
      boolean removed = Dcbor.str(it.get(1), "updated").isEmpty() && Dcbor.str(it.get(2), "event_sha").isEmpty();
      if (removed ? !"removed".equals(e.get("kind")) || e.get("title") != null : !"new".equals(e.get("kind")) && !"changed".equals(e.get("kind"))) {
        throw new ProtoException("bad_digest: an entry says " + e.get("kind"));
      }
      if (!removed && title(e.get("title")) > MAX_TITLE) throw new ProtoException("bad_digest: a title no row can show");
      out.add(new Entry(plain(e.get("label")), plain(e.get("date")), plain(e.get("time")), removed ? "" : plain(e.get("title"))));
    }
    return "seen";
  }

  private static int title (Object t) {
    return t instanceof String ? ((String) t).codePointCount(0, ((String) t).length()) : 0;
  }

  /** lapsed: one answer, the mark withdrawn (no fact under it any more). */
  private static String lapsed (List<Answer> answers) {
    if (answers.size() != 1) throw new ProtoException("bad_digest: lapsed has one answer");
    Answer a = answers.get(0);
    Object key = a.body.get("key");
    change(a, "release", "quote.mark", "quote:" + key, "key", "sha256", "contours", "receivers");
    Map<String, Object> to = Dcbor.map(a.body.get("receivers"), "receivers");
    if (!(key instanceof String) || a.body.get("sha256") != null || !to.keySet().equals(Proto.set("circles", "people"))) throw new ProtoException("bad_digest: not a withdrawal");
    for (Object l : new Object[] {a.body.get("contours"), to.get("circles"), to.get("people")}) for (Object x : Dcbor.list(l, "ids")) Dcbor.str(x, "an id");
    return a.obj;
  }

  // ------------------------------------------------------------------------------------------ what this device saw

  /**
   * What this device remembers of the questions it verified, kept between runs: per topic (one calendar, "seen all", one
   * mark) the newest seq it saw and the newest it answered, so an older question, or an answered one, never comes back;
   * and the name each calendar hash was asked about under, the only one Settings may offer its classes under.
   */
  public static final class Memory {
    private final Map<String, Long> seen = new LinkedHashMap<>(), answered = new LinkedHashMap<>();
    private final Map<String, String> calendars = new LinkedHashMap<>();

    /** Whether [q] may show: not older than the newest seen about its topic, and newer than the one answered. */
    public boolean fresh (Question q) {
      return q.seq >= seen.getOrDefault(q.topic, 0L) && q.seq > answered.getOrDefault(q.topic, -1L);
    }

    void see (Question q) {
      seen.merge(q.topic, q.seq, Math::max);
      if ("calendar".equals(q.kind)) calendars.put((String) q.answers.get(0).body.get("calendar"), q.name);
    }

    public void answer (String topic, long seq) {
      answered.merge(topic, seq, Math::max);
    }

    /** The server refused that answer: the question may be asked again at the same seq. */
    public void refused (String topic, long seq) {
      if (Objects.equals(answered.get(topic), seq)) answered.remove(topic);
    }

    /** The name a verified question gave calendar [hash], or null when none did. */
    public String calendar (String hash) {
      return calendars.get(hash);
    }

    public String toJson () {
      try {
        return new JSONObject().put("seen", new JSONObject(seen)).put("answered", new JSONObject(answered)).put("calendars", new JSONObject(calendars)).toString();
      } catch (JSONException e) {
        throw new IllegalStateException(e);
      }
    }

    public static Memory parse (String json) {
      Memory m = new Memory();
      if (json == null || json.isEmpty()) return m;
      try {
        JSONObject o = new JSONObject(json), s = o.optJSONObject("seen"), a = o.optJSONObject("answered"), c = o.optJSONObject("calendars");
        if (s != null) for (java.util.Iterator<String> i = s.keys(); i.hasNext(); ) { String k = i.next(); m.seen.put(k, s.getLong(k)); }
        if (a != null) for (java.util.Iterator<String> i = a.keys(); i.hasNext(); ) { String k = i.next(); m.answered.put(k, a.getLong(k)); }
        if (c != null) for (java.util.Iterator<String> i = c.keys(); i.hasNext(); ) { String k = i.next(); m.calendars.put(k, c.getString(k)); }
      } catch (JSONException e) {
        // a broken copy starts over
      }
      return m;
    }
  }

  public static final String ABOUT = "digest:";

  /** What a queued answer is about: its question's topic and seq, so a refusal finds them again ({@link #refused}). */
  public static String about (Question q) {
    return ABOUT + q.seq + ":" + q.topic;
  }

  /** A queued answer ([about]) was refused: that question may be asked again. Nothing for any other write. */
  public static void refused (Memory m, String about) {
    if (about == null || !about.startsWith(ABOUT)) return;
    int at = about.indexOf(':', ABOUT.length());
    try {
      m.refused(about.substring(at + 1), Long.parseLong(about.substring(ABOUT.length(), at)));
    } catch (RuntimeException e) {
      // not one of these
    }
  }

  /** What the digest's questions came to: those to show, and how many did not check out (the screen says so). */
  public static final class Opened {
    public final List<Question> questions;
    public final int failed;

    Opened (List<Question> questions, int failed) {
      this.questions = Collections.unmodifiableList(questions);
      this.failed = failed;
    }
  }

  /**
   * The kinds the Questions tab asks (review of #65): the day signer's "Calendar changes since you last looked" (an
   * automatic answer falls back while any is unseen) and desk-export's lapsed quote, which nothing else shows. "Is this
   * your calendar?" is not on it (design 07): Settings sorts calendars, under the names verified questions gave them.
   */
  public static final Set<String> ON_THE_TAB = Proto.set("seen", "lapsed");

  /** [o]'s questions the Questions tab shows ({@link #ON_THE_TAB}), in their order. */
  public static List<Question> onTheTab (Opened o) {
    List<Question> out = new ArrayList<>();
    for (Question q : o.questions) if (ON_THE_TAB.contains(q.kind)) out.add(q);
    return out;
  }

  /** Whether a well signed question is of a kind this app does not know yet: left out, with nothing wrong about it. */
  private static boolean unknownKind (Map<String, Object> item) {
    Object kind = AskCard.map(item.get("obj")).get("kind");
    if (!(kind instanceof String) ) return false;
    for (Set<String> known : KINDS.values()) if (known.contains(kind)) return false;
    return true;
  }

  /**
   * The digest's questions ({id, item, sealed}) the Asks screen shows, the newest of each topic: each verified, opened
   * with [auditSeeds], read ({@link #read}) and fresh by [memory], which then remembers it. One that does not check out
   * is never shown as a question, and counted; an older or answered one, and a kind this app does not know, are not.
   */
  public static Opened openAll (CircleLog log, JSONArray questions, List<byte[]> auditSeeds, Memory memory) {
    Map<String, Question> out = new LinkedHashMap<>();
    if (questions == null || log == null || !log.verified()) return new Opened(new ArrayList<>(), 0);
    int failed = 0;
    for (int i = 0; i < questions.length(); i++) {
      JSONObject o = questions.optJSONObject(i);
      try {
        if (o == null) throw new ProtoException("bad_digest: not a question");
        Map<String, Object> item = Dcbor.map(Dcbor.fromJsonValue(o.getJSONObject("item")), "item");
        String sealed = o.getString("sealed");
        if (!verify(log, item, sealed)) throw new ProtoException("bad_digest: not as it was signed");
        if (unknownKind(item)) continue;
        Question q = read(item, open(auditSeeds, sealed));
        if (!memory.fresh(q)) continue;
        memory.see(q);
        out.remove(q.topic);
        out.put(q.topic, q);
      } catch (Exception e) {
        failed++;   // (Android's JSONException is checked)
      }
    }
    return new Opened(new ArrayList<>(out.values()), failed);
  }
}

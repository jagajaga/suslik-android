package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;

/**
 * The room session's transcript kept on the phone until the gateway has it (owner, 2026-11-25, after a gateway
 * redeploy during a call lost one): one file per call, {@code <dir>/<local id>.jsonl}, a JSON record per line.
 *
 * <ul>
 * <li>{@code head}: local id, lang, app, mode, startedAt (this phone's clock) — the first line;</li>
 * <li>{@code session}: the gateway's session id once it is known;</li>
 * <li>{@code seg}: seq, speaker, t0, t1, text, lang — every segment, written before it is sent;</li>
 * <li>{@code ack}: seqs the gateway stored (acks come only after SQLite has them);</li>
 * <li>{@code carry}: seqs moved to a new session (the old one was closed without them);</li>
 * <li>{@code drop}: seqs the gateway refused for good (its session was ended elsewhere);</li>
 * <li>{@code end}: Stop was pressed (discard: he chose to keep nothing).</li>
 * </ul>
 *
 * <p><b>Text only.</b> A record can hold only {@link #FIELDS} (checked on every write, as every live frame is checked),
 * never sound. The file is deleted once the gateway says the call is saved or discarded, or when he discards it (a
 * discard keeps a line-only tombstone without words so the discard still reaches the gateway).
 */
public final class LiveJournal {
  /** Everything a record may hold. Words, times and ids: never sound. */
  static final Set<String> FIELDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
    "k", "v", "local", "session", "lang", "app", "mode", "startedAt", "seq", "speaker", "t0", "t1", "text", "discard", "seqs")));
  static final String SUFFIX = ".jsonl";
  private static final Charset UTF8 = Charset.forName("UTF-8");

  /** The folder of journals (app-private). */
  public static final class Dir {
    private final File dir;

    public Dir (File dir) {
      this.dir = dir;
    }

    /** A new call's journal, its header written. */
    public LiveJournal create (String lang, String app, String mode) {
      String id = UUID.randomUUID().toString();
      LiveJournal j = new LiveJournal(new File(dir, id + SUFFIX), id);
      JSONObject h = rec("head");
      put(h, "v", 1);
      put(h, "local", id);
      if (lang != null) put(h, "lang", lang);
      if (app != null) put(h, "app", app);
      put(h, "mode", mode);
      SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT);
      f.setTimeZone(TimeZone.getTimeZone("UTC"));
      put(h, "startedAt", f.format(new Date()));
      j.append(h);
      return j;
    }

    /** Calls still waiting for the gateway, oldest first. */
    public List<LiveJournal> pending () {
      File[] fs = dir.listFiles();
      List<LiveJournal> out = new ArrayList<>();
      if (fs == null) return out;
      Arrays.sort(fs, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
      for (File f : fs) {
        String n = f.getName();
        if (n.endsWith(SUFFIX) && f.length() > 0) out.add(new LiveJournal(f, n.substring(0, n.length() - SUFFIX.length())));
      }
      return out;
    }
  }

  /** What a journal says, read back after the app was killed. */
  public static final class Loaded {
    public String lang, app, mode, startedAt;
    /** The gateway's session the segments in {@link #inSession} belong to (null: none yet). */
    public String session;
    /** Every segment frame made, by seq. */
    public final Map<Integer, JSONObject> segments = new LinkedHashMap<>();
    /** Seqs that belong to the current session. */
    public final Set<Integer> inSession = new HashSet<>();
    /** Seqs of the current session the gateway has stored. */
    public final Set<Integer> acked = new HashSet<>();
    /** Stop was pressed: null not yet, else whether to discard. */
    public Boolean end;
  }

  private final File file;
  private final String localId;

  LiveJournal (File file, String localId) {
    this.file = file;
    this.localId = localId;
  }

  public String localId () { return localId; }
  public boolean exists () { return file.exists(); }

  void session (String id) {
    JSONObject r = rec("session");
    put(r, "session", id);
    append(r);
  }

  /** A segment, from the frame that is about to go out (only its words, times and labels are copied). */
  void segment (JSONObject frame) {
    JSONObject r = rec("seg");
    put(r, "seq", frame.optInt("seq"));
    put(r, "speaker", frame.optString("speaker"));
    put(r, "t0", frame.optDouble("t0", 0));
    put(r, "t1", frame.optDouble("t1", 0));
    put(r, "text", frame.optString("text"));
    if (frame.has("lang")) put(r, "lang", frame.optString("lang"));
    append(r);
  }

  void acked (Collection<Integer> seqs) { if (!seqs.isEmpty()) append(seqs("ack", seqs)); }
  void carry (Collection<Integer> seqs) { append(seqs("carry", seqs)); }
  void drop (Collection<Integer> seqs) { if (!seqs.isEmpty()) append(seqs("drop", seqs)); }

  /** Stop. A discard drops the words at once and keeps only what is needed to tell the gateway. */
  void end (boolean discard, String session) {
    if (discard) {
      Loaded l = load();
      delete();
      JSONObject h = rec("head");
      put(h, "v", 1);
      put(h, "local", localId);
      if (l.lang != null) put(h, "lang", l.lang);
      if (l.app != null) put(h, "app", l.app);
      put(h, "mode", l.mode != null ? l.mode : "room");
      if (l.startedAt != null) put(h, "startedAt", l.startedAt);
      append(h);
      if (session != null) session(session);
    }
    JSONObject r = rec("end");
    put(r, "discard", discard);
    append(r);
  }

  /** The gateway has the call (saved or discarded), or he discarded it: nothing stays on the phone. */
  void delete () {
    //noinspection ResultOfMethodCallIgnored
    file.delete();
  }

  public Loaded load () {
    Loaded l = new Loaded();
    if (!file.exists()) return l;
    try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), UTF8))) {
      String line;
      while ((line = r.readLine()) != null) {
        JSONObject o;
        try {
          o = new JSONObject(line);
        } catch (JSONException torn) {
          continue; // the app was killed mid-line
        }
        switch (o.optString("k")) {
          case "head":
            l.lang = o.isNull("lang") ? null : o.optString("lang", null);
            l.app = o.isNull("app") ? null : o.optString("app", null);
            l.mode = o.optString("mode", "room");
            l.startedAt = o.optString("startedAt", null);
            break;
          case "session":
            l.session = o.optString("session", null);
            break;
          case "seg": {
            int seq = o.optInt("seq");
            JSONObject f = new JSONObject();
            put(f, "type", "live.segment");
            put(f, "seq", seq);
            put(f, "speaker", o.optString("speaker"));
            put(f, "t0", o.optDouble("t0", 0));
            put(f, "t1", o.optDouble("t1", 0));
            put(f, "text", o.optString("text"));
            if (o.has("lang")) put(f, "lang", o.optString("lang"));
            l.segments.put(seq, f);
            l.inSession.add(seq);
            break;
          }
          case "ack":
            for (int s : ints(o)) if (l.inSession.contains(s)) l.acked.add(s);
            break;
          case "carry":
            l.session = null;
            l.inSession.clear();
            for (int s : ints(o)) {
              l.inSession.add(s);
              l.acked.remove(s);
            }
            break;
          case "drop":
            for (int s : ints(o)) {
              l.inSession.remove(s);
              l.acked.remove(s);
            }
            break;
          case "end":
            l.end = o.optBoolean("discard");
            break;
          default:
        }
      }
    } catch (IOException e) {
      SusEngine.log("live journal: cannot read (" + e.getClass().getSimpleName() + ")");
    }
    return l;
  }

  // ---------------------------------------------------------------- writing

  private static JSONObject rec (String kind) {
    JSONObject r = new JSONObject();
    put(r, "k", kind);
    return r;
  }

  private static JSONObject seqs (String kind, Collection<Integer> seqs) {
    JSONObject r = rec(kind);
    JSONArray a = new JSONArray();
    for (int s : seqs) a.put(s);
    put(r, "seqs", a);
    return r;
  }

  private static List<Integer> ints (JSONObject o) {
    List<Integer> out = new ArrayList<>();
    JSONArray a = o.optJSONArray("seqs");
    for (int i = 0; a != null && i < a.length(); i++) out.add(a.optInt(i));
    return out;
  }

  /** Refuses a record with a field outside {@link #FIELDS} or named like sound (the live frames' own check). */
  static void check (JSONObject r) {
    for (Iterator<String> it = r.keys(); it.hasNext(); ) {
      String k = it.next();
      if (!FIELDS.contains(k)) throw new IllegalStateException("live journal: a field it never keeps: " + k);
    }
    LiveSession.textOnly(r);
  }

  /** One line appended (best effort: a full disk must not stop the meeting; the gateway still gets the words). */
  private void append (JSONObject r) {
    check(r);
    String line = r.toString() + "\n";
    File parent = file.getParentFile();
    if (parent != null && !parent.isDirectory()) //noinspection ResultOfMethodCallIgnored
      parent.mkdirs();
    try (FileOutputStream out = new FileOutputStream(file, true)) {
      out.write(line.getBytes(UTF8));
    } catch (IOException e) {
      SusEngine.log("live journal: cannot write (" + e.getClass().getSimpleName() + ")");
    }
  }

  private static void put (JSONObject f, String k, Object v) {
    try {
      f.put(k, v);
    } catch (JSONException e) {
      throw new IllegalArgumentException(e);
    }
  }

  @Override
  public String toString () {
    return "journal " + localId;
  }
}

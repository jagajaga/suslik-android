package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The phone's side of the gateway's live meeting socket (`/api/v1/live`, suslik-gateway docs/API.md "Live meeting
 * assistant"; spec the design notes). Two roles:
 *
 * <ul>
 * <li>{@link Role#ROOM}: the phone on the table at an in-person meeting. It starts a session (mode room), sends the
 * transcript as segments (speaker room: one microphone, nobody told apart), asks, and ends it, which makes the Meetings
 * entry. Segments carry a seq; the ones not acknowledged yet are sent again after a reconnect (live.resume).</li>
 * <li>{@link Role#COMPANION}: the phone follows a session on his Mac (live.join): the same transcript and answer cards,
 * and it asks too (discreetly, from the phone, during a call on the Mac). It never ends the Mac's session.</li>
 * </ul>
 *
 * <p><b>Text only.</b> The socket here can only carry text ({@link Socket#send(String)} is its one way out), and every
 * frame is checked by {@link #textOnly} before it leaves: a field named like sound (audio, pcm, wav, samples…) is a bug
 * and is refused here as the gateway would (it closes the socket for it).
 *
 * <p>All methods are thread-safe; the listener is called on whatever thread changed the state and must only post.
 */
public final class LiveSession {
  public enum Role { ROOM, COMPANION }

  /** IDLE before start; NONE: companion with nothing live; SAVING..FAILED: how the session ended; CLOSED: left. */
  public enum Phase { IDLE, CONNECTING, OPEN, NONE, SAVING, SAVED, DISCARDED, FAILED, CLOSED }

  /** One way out, text frames only. */
  public interface Socket {
    boolean send (String text);
    void close ();
  }

  public interface Link {
    void onOpen ();
    void onText (String text);
    /** The socket closed or failed; [code] 1000 normal, 1003 the gateway refused a frame as sound, 4401 signed out. */
    void onClosed (int code, String reason);
  }

  /** Opens a socket; the link's callbacks come later, never from inside connect(). */
  public interface Connector {
    Socket connect (Link link);
  }

  public interface Scheduler {
    void later (long ms, Runnable r);
  }

  public interface Listener {
    void onChange (LiveSession s);
  }

  public static final class Line {
    public final int seq;
    public final String speaker;
    public final double t0, t1;
    public final String text;

    public Line (int seq, String speaker, double t0, double t1, String text) {
      this.seq = seq;
      this.speaker = speaker;
      this.t0 = t0;
      this.t1 = t1;
      this.text = text;
    }
  }

  public static final class Quote {
    public final double t;
    public final String speaker;
    public final String text;

    Quote (double t, String speaker, String text) {
      this.t = t;
      this.speaker = speaker;
      this.text = text;
    }
  }

  public static final class Answer {
    public final String id;
    public final String question;
    public final String via;
    /** Asked on this phone (else on his other device). */
    public final boolean mine;
    /** A quick action's ask ({@link LiveQuick#wire}), or null for a typed or spoken question. */
    public final String action;
    /** thinking | delta | done | error */
    public String state = "thinking";
    public String text = "";
    public String error;
    public List<Quote> quotes = Collections.emptyList();

    Answer (String id, String question, String via, boolean mine) {
      this(id, question, via, mine, null);
    }

    Answer (String id, String question, String via, boolean mine, String action) {
      this.id = id;
      this.question = question;
      this.via = via;
      this.mine = mine;
      this.action = action;
    }

    public boolean finished () { return "done".equals(state) || "error".equals(state); }
  }

  /** Field names that would carry sound; refused before a frame leaves (the gateway's AUDIO_KEY). */
  static final Pattern AUDIO_KEY = Pattern.compile("audio|pcm|wav|sample|opus|m4a|mp3|aac|flac|caf|blob|bytes|buffer", Pattern.CASE_INSENSITIVE);
  static final long[] BACKOFF_MS = {1000, 2000, 4000, 8000, 15000};
  /** End waits this long for the last segments' acks, then ends anyway. */
  static final long END_WAIT_MS = 8000;

  public final Role role;
  private final Connector connector;
  private final Scheduler scheduler;
  private volatile Listener listener;

  private final String mode;
  private String lang;
  private final String app;

  private Phase phase = Phase.IDLE;
  private String sessionId;
  private String startedAt;
  private String sessionApp;
  private String sessionMode;
  private String eventTitle;
  private final List<String> people = new ArrayList<>();
  private final List<Line> lines = new ArrayList<>();
  private final List<Answer> answers = new ArrayList<>();
  private String meetingId, meetingTitle;
  private String error;

  private final TreeMap<Integer, JSONObject> unacked = new TreeMap<>();
  private int seq;
  private int ids;
  private Socket socket;
  private Link current; // the socket's link; callbacks of an older one are ignored
  private boolean connected;
  private boolean leaving;
  private int attempt;
  private Boolean endDiscard; // set once End was asked for
  private boolean endSent;

  private LiveSession (Role role, String mode, String lang, String app, Connector connector, Scheduler scheduler) {
    this.role = role;
    this.mode = mode;
    this.lang = lang;
    this.app = app;
    this.connector = connector;
    this.scheduler = scheduler;
  }

  /** An in-person meeting heard by this phone. [lang]: auto | en | ru. */
  public static LiveSession room (String lang, String app, Connector connector, Scheduler scheduler) {
    return new LiveSession(Role.ROOM, "room", lang, app, connector, scheduler);
  }

  /** Following his session on another device (the Mac). */
  public static LiveSession companion (Connector connector, Scheduler scheduler) {
    return new LiveSession(Role.COMPANION, null, null, null, connector, scheduler);
  }

  public void setListener (Listener l) { listener = l; }

  // ---------------------------------------------------------------- what the screen reads

  public synchronized Phase phase () { return phase; }
  public synchronized String sessionId () { return sessionId; }
  public synchronized String startedAt () { return startedAt; }
  /** The session's app ("zoom" on the Mac, "Android (in person)" here). */
  public synchronized String app () { return sessionApp; }
  public synchronized String mode () { return sessionMode != null ? sessionMode : mode; }
  public synchronized String lang () { return lang; }
  public synchronized String eventTitle () { return eventTitle; }
  public synchronized List<String> people () { return new ArrayList<>(people); }
  public synchronized List<Line> lines () { return new ArrayList<>(lines); }
  public synchronized List<Answer> answers () {
    List<Answer> out = new ArrayList<>();
    for (Answer a : answers) {
      Answer c = new Answer(a.id, a.question, a.via, a.mine, a.action);
      c.state = a.state;
      c.text = a.text;
      c.error = a.error;
      c.quotes = a.quotes;
      out.add(c);
    }
    return out;
  }
  public synchronized String meetingId () { return meetingId; }
  public synchronized String meetingTitle () { return meetingTitle; }
  public synchronized String error () { return error; }
  public synchronized boolean connected () { return connected; }
  public synchronized int unackedCount () { return unacked.size(); }

  // ---------------------------------------------------------------- actions

  public void start () {
    synchronized (this) {
      if (phase != Phase.IDLE) return;
      phase = Phase.CONNECTING;
      connect();
    }
    changed();
  }

  /** ROOM: a segment of the transcript (sent now, or after a reconnect). */
  public void segment (LiveTranscript.Segment s) {
    synchronized (this) {
      if (role != Role.ROOM || endDiscard != null || isOver()) return;
      int n = ++seq;
      String text = s.text.length() > 2000 ? s.text.substring(0, 2000) : s.text;
      JSONObject f = frame("live.segment");
      put(f, "seq", n);
      put(f, "speaker", s.speaker);
      put(f, "t0", round(s.t0));
      put(f, "t1", round(Math.max(s.t0, s.t1)));
      put(f, "text", text);
      if (s.lang != null) put(f, "lang", s.lang);
      unacked.put(n, f);
      lines.add(new Line(n, s.speaker, s.t0, s.t1, text));
      if (connected && sessionId != null) {
        put(f, "session", sessionId);
        send(f);
      }
    }
    changed();
  }

  /** A question, typed or spoken (via: typed | voice); its answer card appears at once. */
  public String ask (String question, String via) {
    return ask(question, "voice".equals(via) ? "voice" : "typed", null);
  }

  /**
   * A quick action (feature live.quick): the gateway writes the ask (and cuts the last minute for catch-up); the card
   * and the `question` sent carry the action's label in the phone's language.
   */
  public String askQuick (LiveQuick action, boolean ru) {
    if (action == null) return null;
    return ask(action.label(ru), "typed", action.wire);
  }

  private String ask (String question, String via, String action) {
    String q = question == null ? "" : question.trim();
    if (q.isEmpty()) return null;
    if (q.length() > 1000) q = q.substring(0, 1000);
    String id;
    synchronized (this) {
      id = nextId("q");
      Answer a = new Answer(id, q, via, true, action);
      answers.add(a);
      if (connected && sessionId != null && phase == Phase.OPEN) {
        JSONObject f = frame("live.ask");
        put(f, "id", id);
        put(f, "session", sessionId);
        put(f, "question", q);
        put(f, "via", a.via);
        if (action != null) put(f, "action", action);
        send(f);
      } else {
        a.state = "error";
        a.error = phase == Phase.OPEN ? "offline" : "closed";
      }
    }
    changed();
    return id;
  }

  /** ROOM: the language changed (en | ru | auto). */
  public void setLang (String l) {
    synchronized (this) {
      lang = l;
      if (connected && sessionId != null && phase == Phase.OPEN) {
        JSONObject f = frame("live.lang");
        put(f, "session", sessionId);
        put(f, "lang", l);
        send(f);
      }
    }
    changed();
  }

  /**
   * ROOM: Stop. The last segments go first (End waits for their acks, at most END_WAIT_MS), then the gateway writes
   * the meeting; [discard]: nothing is kept.
   */
  public void end (boolean discard) {
    synchronized (this) {
      if (role != Role.ROOM || endDiscard != null || isOver()) return;
      endDiscard = discard;
      if (sessionId == null) {
        // Nothing reached the gateway: nothing to keep.
        phase = Phase.DISCARDED;
        leave0();
      } else {
        phase = Phase.SAVING;
        maybeSendEnd();
        scheduler.later(END_WAIT_MS, () -> {
          synchronized (LiveSession.this) {
            if (!endSent && connected) sendEnd();
          }
        });
      }
    }
    changed();
  }

  /** Closes the socket for good (companion leaving the screen; room after it was saved). */
  public void leave () {
    synchronized (this) {
      leave0();
      if (!isOver()) phase = Phase.CLOSED;
    }
    changed();
  }

  // ---------------------------------------------------------------- socket

  private void connect () {
    if (leaving) return;
    Link l = new Link() {
      @Override public void onOpen () { opened(this); }
      @Override public void onText (String text) { received(this, text); }
      @Override public void onClosed (int code, String reason) { closed(this, code, reason); }
    };
    current = l;
    socket = connector.connect(l);
  }

  private void opened (Link from) {
    synchronized (this) {
      if (leaving || from != current) return;
      connected = true;
      attempt = 0;
      if (role == Role.COMPANION) {
        JSONObject f = frame("live.join");
        put(f, "id", nextId("j"));
        send(f);
      } else if (sessionId == null) {
        JSONObject f = frame("live.start");
        put(f, "id", nextId("s"));
        put(f, "mode", mode);
        if (lang != null) put(f, "lang", lang);
        if (app != null) put(f, "app", app);
        send(f);
      } else {
        JSONObject f = frame("live.resume");
        put(f, "id", nextId("r"));
        put(f, "session", sessionId);
        send(f);
      }
    }
    changed();
  }

  private void closed (Link from, int code, String reason) {
    synchronized (this) {
      if (from != current) return;
      current = null;
      connected = false;
      socket = null;
      if (code == 1003) error = "refused: " + reason;
      if (code == 4401 || code == 4403 || code == 4501) {
        // Refused before the socket opened: signed out, not the owner's account, or no live assistant on the server.
        error = code == 4401 ? "signed out" : code == 4403 ? "owner only" : "not set up";
        phase = isOver() ? phase : Phase.FAILED;
        return;
      }
      // A saved or discarded room has left already; a companion keeps following after a call ends.
      if (leaving) return;
      long wait = BACKOFF_MS[Math.min(attempt, BACKOFF_MS.length - 1)];
      attempt++;
      scheduler.later(wait, () -> {
        synchronized (LiveSession.this) {
          if (!leaving && socket == null) connect();
        }
      });
    }
    changed();
  }

  private void received (Link from, String text) {
    JSONObject f;
    try {
      f = new JSONObject(text);
    } catch (JSONException e) {
      return;
    }
    synchronized (this) {
      if (leaving || from != current) return;
      handle(f);
    }
    changed();
  }

  private void handle (JSONObject f) {
    String type = f.optString("type");
    switch (type) {
      case "live.started": {
        JSONObject s = f.optJSONObject("session");
        if (s == null) return;
        readSession(s);
        // A resume or a start: everything not acknowledged goes again, in order (a resent seq is a no-op there).
        for (JSONObject seg : unacked.values()) {
          put(seg, "session", sessionId);
          send(seg);
        }
        maybeSendEnd();
        return;
      }
      case "live.context":
        if (!sameSession(f)) return;
        readEvent(f.optJSONObject("event"), f.optJSONArray("people"));
        return;
      case "live.ack": {
        JSONArray seqs = f.optJSONArray("seqs");
        if (seqs != null) for (int i = 0; i < seqs.length(); i++) unacked.remove(seqs.optInt(i));
        else if (f.has("seq")) unacked.remove(f.optInt("seq"));
        maybeSendEnd();
        return;
      }
      case "live.joined": {
        lines.clear();
        answers.clear();
        JSONObject s = f.optJSONObject("session");
        if (s == null) {
          clearSession();
          phase = Phase.NONE;
          return;
        }
        readSession(s);
        JSONArray segs = f.optJSONArray("segments");
        for (int i = 0; segs != null && i < segs.length(); i++) addLine(segs.optJSONObject(i));
        JSONArray as = f.optJSONArray("answers");
        for (int i = 0; as != null && i < as.length(); i++) {
          JSONObject a = as.optJSONObject(i);
          if (a == null) continue;
          Answer x = new Answer(a.optString("id"), a.optString("question"), a.optString("via", "typed"), false, actionOf(a));
          answers.add(x);
          applyAnswer(x, a);
        }
        return;
      }
      case "live.opened": {
        if (role != Role.COMPANION) return;
        lines.clear();
        answers.clear();
        clearSession();
        JSONObject s = f.optJSONObject("session");
        if (s != null) readSession(s);
        return;
      }
      case "live.transcript": {
        if (!sameSession(f)) return;
        JSONArray segs = f.optJSONArray("segments");
        for (int i = 0; segs != null && i < segs.length(); i++) addLine(segs.optJSONObject(i));
        return;
      }
      case "live.question": {
        if (!sameSession(f) || find(f.optString("id")) != null) return;
        answers.add(new Answer(f.optString("id"), f.optString("question"), f.optString("via", "typed"), false, actionOf(f)));
        return;
      }
      case "live.answer": {
        Answer a = find(f.optString("id"));
        if (a == null) {
          if (!sameSession(f)) return;
          a = new Answer(f.optString("id"), "", "typed", false);
          answers.add(a);
        }
        applyAnswer(a, f);
        return;
      }
      case "live.lang":
        if (sameSession(f)) lang = f.optString("lang", lang);
        return;
      case "live.ended": {
        JSONObject s = f.optJSONObject("session");
        if (s != null && sessionId != null && !sessionId.equals(s.optString("id"))) return;
        String state = f.optString("state", s != null ? s.optString("state") : "");
        if (s != null) readMeeting(s);
        Phase p = phaseOf(state);
        if (p != null) phase = p;
        if (role == Role.ROOM && (p == Phase.SAVED || p == Phase.DISCARDED)) leave0();
        return;
      }
      case "live.error": {
        String of = f.optString("of");
        int status = f.optInt("status");
        String msg = f.optString("error", "error " + status);
        if ("live.ask".equals(of)) {
          Answer a = find(f.optString("id"));
          if (a != null) {
            a.state = "error";
            a.error = msg;
            return;
          }
        }
        error = msg;
        if (role == Role.ROOM && (("live.segment".equals(of) && status == 409) || ("live.resume".equals(of) && status == 404)
          || ("live.start".equals(of)) || ("live.end".equals(of) && status != 409))) {
          // The session ended without this phone (another device started one, or the idle sweep), or never began.
          if (!"live.start".equals(of) || sessionId == null) phase = Phase.FAILED;
        }
        return;
      }
      default:
    }
  }

  // ---------------------------------------------------------------- helpers

  private void readSession (JSONObject s) {
    sessionId = s.optString("id", sessionId);
    startedAt = s.optString("startedAt", startedAt);
    sessionApp = s.isNull("app") ? null : s.optString("app", null);
    sessionMode = s.optString("mode", sessionMode);
    if (s.has("lang")) lang = s.optString("lang");
    readEvent(s.optJSONObject("event"), s.optJSONArray("people"));
    readMeeting(s);
    Phase p = phaseOf(s.optString("state"));
    if (p != null) phase = p;
  }

  private void clearSession () {
    sessionId = null;
    startedAt = null;
    sessionApp = null;
    sessionMode = null;
    eventTitle = null;
    people.clear();
    meetingId = null;
    meetingTitle = null;
  }

  private void readEvent (JSONObject ev, JSONArray ps) {
    if (ev != null && !ev.optString("title").isEmpty()) eventTitle = ev.optString("title");
    if (ps != null) {
      people.clear();
      for (int i = 0; i < ps.length(); i++) {
        JSONObject p = ps.optJSONObject(i);
        if (p != null && !p.optString("name").isEmpty()) people.add(p.optString("name"));
      }
    }
  }

  private void readMeeting (JSONObject s) {
    JSONObject m = s.optJSONObject("meeting");
    if (m != null) {
      meetingId = m.optString("id", null);
      meetingTitle = m.optString("title", null);
    }
  }

  private static Phase phaseOf (String state) {
    switch (state == null ? "" : state) {
      case "open": return Phase.OPEN;
      case "saving": return Phase.SAVING;
      case "saved": return Phase.SAVED;
      case "discarded": return Phase.DISCARDED;
      case "failed": return Phase.FAILED;
      default: return null;
    }
  }

  private boolean sameSession (JSONObject f) {
    String s = f.optString("session", null);
    return s == null || sessionId == null || s.equals(sessionId);
  }

  private void addLine (JSONObject s) {
    if (s == null) return;
    int n = s.optInt("seq");
    for (int i = lines.size() - 1; i >= 0 && i >= lines.size() - 50; i--) if (lines.get(i).seq == n) return;
    lines.add(new Line(n, s.optString("speaker"), s.optDouble("t0", 0), s.optDouble("t1", 0), s.optString("text")));
    // In time order (a resent segment can come late).
    for (int i = lines.size() - 1; i > 0 && lines.get(i).t0 < lines.get(i - 1).t0; i--) Collections.swap(lines, i, i - 1);
  }

  private void applyAnswer (Answer a, JSONObject f) {
    String st = f.optString("state");
    if (!st.isEmpty() && !(a.finished() && !"done".equals(st) && !"error".equals(st))) a.state = st;
    if (f.has("text") && !f.isNull("text")) a.text = f.optString("text");
    if (f.has("error") && !f.isNull("error")) a.error = f.optString("error");
    JSONArray qs = f.optJSONArray("quotes");
    if (qs != null) {
      List<Quote> out = new ArrayList<>();
      for (int i = 0; i < qs.length(); i++) {
        JSONObject q = qs.optJSONObject(i);
        if (q != null) out.add(new Quote(q.optDouble("t", 0), q.optString("speaker"), q.optString("text")));
      }
      a.quotes = out;
    }
  }

  /** A known quick action named by a frame (asked on his other device), else null. */
  private static String actionOf (JSONObject f) {
    LiveQuick q = LiveQuick.of(f.isNull("action") ? null : f.optString("action", null));
    return q == null ? null : q.wire;
  }

  private Answer find (String id) {
    if (id == null) return null;
    for (Answer a : answers) if (a.id.equals(id)) return a;
    return null;
  }

  private boolean isOver () {
    return phase == Phase.SAVED || phase == Phase.DISCARDED || phase == Phase.CLOSED;
  }

  private void maybeSendEnd () {
    if (endDiscard != null && !endSent && connected && sessionId != null && unacked.isEmpty()) sendEnd();
  }

  private void sendEnd () {
    JSONObject f = frame("live.end");
    put(f, "id", nextId("e"));
    put(f, "session", sessionId);
    if (Boolean.TRUE.equals(endDiscard)) put(f, "discard", true);
    endSent = send(f);
  }

  private void leave0 () {
    leaving = true;
    current = null;
    connected = false;
    Socket s = socket;
    socket = null;
    if (s != null) s.close();
  }

  private String nextId (String prefix) {
    return prefix + Long.toString(System.currentTimeMillis() % 1_000_000_000L, 36) + "-" + (++ids);
  }

  private static double round (double v) {
    return Math.round(Math.max(0, v) * 100) / 100.0;
  }

  private static JSONObject frame (String type) {
    JSONObject f = new JSONObject();
    put(f, "type", type);
    return f;
  }

  private static void put (JSONObject f, String k, Object v) {
    try {
      f.put(k, v);
    } catch (JSONException e) {
      throw new IllegalArgumentException(e);
    }
  }

  private boolean send (JSONObject f) {
    Socket s = socket;
    if (s == null || !connected) return false;
    textOnly(f);
    return s.send(f.toString());
  }

  /** Throws when a frame names a field like sound, at any depth (it would be refused and the socket closed). */
  static void textOnly (JSONObject f) {
    textOnly(f, 0);
  }

  private static void textOnly (Object v, int depth) {
    if (depth > 6) return;
    if (v instanceof JSONObject) {
      JSONObject o = (JSONObject) v;
      for (Iterator<String> it = o.keys(); it.hasNext(); ) {
        String k = it.next();
        if (AUDIO_KEY.matcher(k).find()) throw new IllegalStateException("live: a frame field named like sound: " + k);
        textOnly(o.opt(k), depth + 1);
      }
    } else if (v instanceof JSONArray) {
      JSONArray a = (JSONArray) v;
      for (int i = 0; i < a.length(); i++) textOnly(a.opt(i), depth + 1);
    } else if (v instanceof byte[] || v instanceof short[] || v instanceof float[]) {
      throw new IllegalStateException("live: a frame carries raw samples");
    }
  }

  private void changed () {
    Listener l = listener;
    if (l != null) l.onChange(this);
  }

  /** For logs: the counts, never the words. */
  @Override
  public synchronized String toString () {
    return "live " + role + " " + phase + " session=" + sessionId + " lines=" + lines.size() + " unacked=" + unacked.size() + " answers=" + answers.size() + (connected ? " connected" : "");
  }

  /** Test seam: the frames still waiting for an ack, by seq. */
  synchronized Map<Integer, JSONObject> pending () { return new TreeMap<>(unacked); }
}

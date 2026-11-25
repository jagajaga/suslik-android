package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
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
 * <p><b>Surviving the gateway (2026-11-25: a redeploy during a call lost it).</b> A room's segments are kept on the
 * phone ({@link LiveJournal}) until the gateway says the call is saved or discarded. The socket is reconnected with
 * backoff (1–15 s, jittered) for as long as the call needs saving; a socket that stays open but answers nothing is
 * dropped (an unacked segment after {@link #ACK_MS}, an unanswered start/resume/join after {@link #REPLY_MS}); after a
 * resume the unacked segments go again, at most {@link #PACE_PER_SECOND} a second. End goes only once every segment is
 * acked and names how many there are (count): a gateway missing some answers 409 and gets them all again. A session the
 * gateway closed without this phone (the idle sweep while it was offline, or unknown: 404) is continued in a new one
 * that gets the segments it lacks. After the app was killed, {@link #restore} finishes the save from the journal.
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
    /** A monotonic clock in ms (tests play it). */
    default long now () { return System.nanoTime() / 1_000_000L; }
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
  /** A sent segment unacked this long on an open socket: the socket is dead (acks come within ~250 ms). */
  static final long ACK_MS = 15000;
  /** A start, resume or join unanswered this long (nothing at all heard since): the socket is dead. */
  static final long REPLY_MS = 20000;
  /** How often the liveness check looks while something waits for an answer. */
  static final long WATCH_MS = 5000;
  /** Segments per second at most (the gateway takes 20; a resend after a reconnect stays under it). */
  static final int PACE_PER_SECOND = 15;
  /** The gateway answered End "failed" (it has every segment and retries by itself): End is asked again this late. */
  static final long FAILED_RETRY_MS = 5 * 60_000;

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

  /** The current session's segments by seq (all of them: a gateway missing some gets them again). */
  private TreeMap<Integer, JSONObject> inSession = new TreeMap<>();
  /** Those of them the gateway has not acked (stored) yet. */
  private TreeMap<Integer, JSONObject> unacked = new TreeMap<>();
  private final ArrayDeque<Integer> outbox = new ArrayDeque<>();
  private final ArrayDeque<Long> sendTimes = new ArrayDeque<>();
  private boolean pumpScheduled;
  /** Segments sent on this socket and not acked yet: when each went. */
  private final Map<Integer, Long> inFlight = new HashMap<>();
  /** When a start/resume/join went with nothing heard since (-1: none waiting). */
  private long requestAt = -1;
  private boolean watching;
  private int seq;
  private int ids;
  private Socket socket;
  private Link current; // the socket's link; callbacks of an older one are ignored
  private boolean connected;
  private boolean leaving;
  private boolean begun;
  /** Refused for good (signed out, not the owner, no live assistant): no more reconnects. */
  private boolean stopped;
  private int attempt;
  private int retries;
  private Boolean endDiscard; // set once End was asked for
  private boolean endSent;
  /** The gateway answered End "failed": it holds every segment and keeps trying to save by itself. */
  private boolean serverHasAll;
  private LiveJournal journal;
  private Random random = new Random();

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
    return room(lang, app, connector, scheduler, null);
  }

  /** The same, its transcript kept in [journal] until the gateway has it (null: nothing kept, the offline demo). */
  public static LiveSession room (String lang, String app, Connector connector, Scheduler scheduler, LiveJournal journal) {
    LiveSession s = new LiveSession(Role.ROOM, "room", lang, app, connector, scheduler);
    s.journal = journal;
    return s;
  }

  /**
   * A room the app was killed in the middle of (or before it was saved), from its journal: it resumes its session and
   * saves it (Stop is implied: the microphone went with the app). Null when there is nothing to save (the journal is
   * deleted then).
   */
  public static LiveSession restore (LiveJournal journal, Connector connector, Scheduler scheduler) {
    LiveJournal.Loaded l = journal.load();
    if (l.session == null && l.inSession.isEmpty()) {
      journal.delete();
      return null;
    }
    LiveSession s = new LiveSession(Role.ROOM, l.mode != null ? l.mode : "room", l.lang, l.app, connector, scheduler);
    s.journal = journal;
    s.sessionId = l.session;
    s.startedAt = l.startedAt;
    for (Map.Entry<Integer, JSONObject> e : l.segments.entrySet()) {
      int n = e.getKey();
      JSONObject f = e.getValue();
      s.seq = Math.max(s.seq, n);
      s.lines.add(new Line(n, f.optString("speaker"), f.optDouble("t0", 0), f.optDouble("t1", 0), f.optString("text")));
      if (!l.inSession.contains(n)) continue;
      s.inSession.put(n, f);
      if (!l.acked.contains(n)) s.unacked.put(n, f);
    }
    s.endDiscard = l.end != null ? l.end : Boolean.FALSE;
    if (l.end == null) journal.end(false, l.session);
    return s;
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
  /** {@link #start} was called. */
  public synchronized boolean begun () { return begun; }
  /** Refused for good (signed out, not the owner, no assistant on the server): it will not reconnect by itself. */
  public synchronized boolean stopped () { return stopped; }
  /** Stop was pressed (the session is being saved, or waits for the server to save it). */
  public synchronized boolean ended () { return endDiscard != null; }
  /** The gateway said "failed": it has the whole transcript and keeps trying to save it. */
  public synchronized boolean serverHasAll () { return serverHasAll; }
  /** The journal's local id (null: nothing kept on the phone). */
  public synchronized String journalId () { return journal != null ? journal.localId() : null; }

  // ---------------------------------------------------------------- actions

  /** Connects (once). A room may be made, and hear, before it starts: its words wait in the journal till then. */
  public void start () {
    synchronized (this) {
      if (begun || isOver()) return;
      begun = true;
      if (phase == Phase.IDLE) phase = endDiscard != null ? Phase.SAVING : Phase.CONNECTING;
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
      // On the phone first: whatever happens to the socket or the app, the words stay until the gateway has them.
      if (journal != null) journal.segment(f);
      inSession.put(n, f);
      unacked.put(n, f);
      lines.add(new Line(n, s.speaker, s.t0, s.t1, text));
      queue(n);
      pump();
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
   * ROOM: Stop. End goes once the gateway has acked every segment (however long the server is away: the journal keeps
   * them meanwhile), with their count; then the gateway writes the meeting. [discard]: nothing is kept (it goes at once).
   */
  public void end (boolean discard) {
    synchronized (this) {
      if (role != Role.ROOM || endDiscard != null || isOver()) return;
      endDiscard = discard;
      if (sessionId == null && inSession.isEmpty()) {
        // Nothing was said and nothing reached the gateway: nothing to keep.
        phase = Phase.DISCARDED;
        if (journal != null) journal.delete();
        leave0();
      } else {
        if (journal != null) journal.end(discard, sessionId);
        if (!stopped) phase = Phase.SAVING;
        maybeSendEnd();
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
        // Every (re)connect joins again: the gateway's view replaces what the phone showed.
        JSONObject f = frame("live.join");
        put(f, "id", nextId("j"));
        send(f);
        request();
      } else if (sessionId == null) {
        sendStart();
      } else {
        JSONObject f = frame("live.resume");
        put(f, "id", nextId("r"));
        put(f, "session", sessionId);
        send(f);
        request();
      }
    }
    changed();
  }

  private void sendStart () {
    JSONObject f = frame("live.start");
    put(f, "id", nextId("s"));
    put(f, "mode", mode);
    if (lang != null) put(f, "lang", lang);
    if (app != null) put(f, "app", app);
    send(f);
    request();
  }

  private void closed (Link from, int code, String reason) {
    synchronized (this) {
      if (from != current) return;
      current = null;
      connected = false;
      socket = null;
      socketGone();
      if (code == 1003) error = "refused: " + reason;
      if (code == 4401 || code == 4403 || code == 4501) {
        // Refused before the socket opened: signed out, not the owner's account, or no live assistant on the server.
        // A room's journal stays: the next start of the app (signed in again) saves it.
        error = code == 4401 ? "signed out" : code == 4403 ? "owner only" : "not set up";
        stopped = true;
        phase = isOver() ? phase : Phase.FAILED;
        return;
      }
      // A saved or discarded room has left already; a companion keeps following after a call ends.
      if (leaving) return;
      reconnectLater();
    }
    changed();
  }

  /** The socket is open but nothing comes back (2026-11-18 on the Mac: open through the proxy after a restart). */
  private void lost (String why) {
    Socket s = socket;
    current = null;
    connected = false;
    socket = null;
    socketGone();
    error = why;
    if (s != null) s.close();
    if (!leaving) reconnectLater();
  }

  private void socketGone () {
    outbox.clear();
    inFlight.clear();
    requestAt = -1;
    endSent = false; // asked again after the resume (ending again is safe)
  }

  /** Backoff 1, 2, 4, 8, 15 s, up to a fifth shorter at random (phones reconnecting together spread out); never gives up. */
  private void reconnectLater () {
    long base = BACKOFF_MS[Math.min(attempt, BACKOFF_MS.length - 1)];
    attempt++;
    long wait = Math.max(BACKOFF_MS[0], base - Math.round(base * 0.2 * random.nextDouble()));
    scheduler.later(wait, () -> {
      synchronized (LiveSession.this) {
        if (!leaving && !stopped && socket == null) connect();
      }
    });
  }

  /** Test seam: the jitter's randomness. */
  synchronized void random (Random r) { random = r; }

  // ---------------------------------------------------------------- liveness

  private void request () {
    requestAt = scheduler.now();
    watch();
  }

  private void watch () {
    if (watching || !connected) return;
    watching = true;
    scheduler.later(WATCH_MS, () -> {
      boolean dropped;
      synchronized (LiveSession.this) {
        watching = false;
        dropped = checkAlive();
      }
      if (dropped) changed();
    });
  }

  /** True when the socket was found dead and dropped. */
  private boolean checkAlive () {
    if (leaving || !connected) return false;
    long now = scheduler.now();
    boolean dead = requestAt >= 0 && now - requestAt >= REPLY_MS;
    for (long at : inFlight.values()) if (now - at >= ACK_MS) dead = true;
    if (dead) {
      lost("no answer from the server");
      return true;
    }
    if (requestAt >= 0 || !inFlight.isEmpty()) watch();
    return false;
  }

  // ---------------------------------------------------------------- sending segments, paced

  private void queue (int n) {
    if (!outbox.contains(n)) outbox.addLast(n);
  }

  private void pump () {
    if (!connected || sessionId == null || leaving) return;
    long now = scheduler.now();
    while (!sendTimes.isEmpty() && now - sendTimes.peekFirst() >= 1000) sendTimes.pollFirst();
    while (!outbox.isEmpty() && sendTimes.size() < PACE_PER_SECOND) {
      int n = outbox.pollFirst();
      JSONObject f = unacked.get(n);
      if (f == null) continue;
      put(f, "session", sessionId);
      boolean first = !inFlight.containsKey(n);
      if (first) inFlight.put(n, now); // before it goes: its ack may come back at once
      if (send(f)) sendTimes.addLast(now);
      else if (first) inFlight.remove(n);
    }
    if (!outbox.isEmpty() && !pumpScheduled) {
      pumpScheduled = true;
      long wait = Math.max(50, 1000 - (now - sendTimes.peekFirst()));
      scheduler.later(wait, () -> {
        synchronized (LiveSession.this) {
          pumpScheduled = false;
          pump();
        }
      });
    }
    if (!inFlight.isEmpty()) watch();
  }

  /** The gateway stored these: off the list (and noted in the journal, so a restart does not wait for them again). */
  private void acked (Collection<Integer> seqs) {
    List<Integer> got = new ArrayList<>();
    for (int n : seqs) {
      inFlight.remove(n);
      if (unacked.remove(n) != null) got.add(n);
    }
    if (journal != null) journal.acked(got);
  }

  /**
   * The gateway closed the session without this phone (or does not know it): a new one gets [carry] (the segments it
   * lacks) and everything said from now on; End, if pressed, ends that one.
   */
  private void newSession (Collection<Integer> carry) {
    TreeMap<Integer, JSONObject> moved = new TreeMap<>();
    for (int n : carry) {
      JSONObject f = inSession.get(n);
      if (f != null) moved.put(n, f);
    }
    inSession = moved;
    unacked = new TreeMap<>(moved);
    if (journal != null) journal.carry(moved.keySet());
    sessionId = null;
    endSent = false;
    outbox.clear();
    inFlight.clear();
    if (connected) sendStart();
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
      requestAt = -1; // something came back: the socket is alive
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
        if (role == Role.ROOM) {
          String state = s.optString("state", "open");
          if (!state.isEmpty() && !"open".equals(state) && (!unacked.isEmpty() || endDiscard == null)) {
            // Closed without this phone (the idle sweep saved it while the phone was away): what it lacks, and what
            // is still to be said, go to a new session.
            newSession(unacked.keySet());
            return;
          }
        }
        String before = sessionId;
        readSession(s);
        error = null; // connected and answered: whatever went wrong before is over
        if (journal != null && sessionId != null && !sessionId.equals(before)) journal.session(sessionId);
        // Stored as many as this session has: every one of them is there (only its own seqs are stored).
        int stored = s.optInt("stored", -1);
        if (role == Role.ROOM && stored >= 0 && stored >= inSession.size() && !unacked.isEmpty()) acked(new ArrayList<>(unacked.keySet()));
        // A resume or a start: everything not acknowledged goes again, in order, paced (a resent seq is a no-op there).
        outbox.clear();
        outbox.addAll(unacked.keySet());
        pump();
        maybeSendEnd();
        return;
      }
      case "live.context":
        if (!sameSession(f)) return;
        readEvent(f.optJSONObject("event"), f.optJSONArray("people"));
        return;
      case "live.ack": {
        JSONArray seqs = f.optJSONArray("seqs");
        List<Integer> got = new ArrayList<>();
        if (seqs != null) for (int i = 0; i < seqs.length(); i++) got.add(seqs.optInt(i));
        else if (f.has("seq")) got.add(f.optInt("seq"));
        acked(got);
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
        if (role == Role.ROOM && p == Phase.OPEN) return;
        if (p != null) phase = p;
        if (role != Role.ROOM) return;
        if (p == Phase.SAVED || p == Phase.DISCARDED) {
          // The gateway has the call (End named every segment): nothing needs to stay on the phone.
          if (journal != null) journal.delete();
          leave0();
        } else if (p == Phase.FAILED) {
          // It holds every segment and retries the save by itself; asked again later (the journal stays until then).
          serverHasAll = true;
          endSent = false;
          scheduler.later(FAILED_RETRY_MS, () -> {
            synchronized (LiveSession.this) {
              maybeSendEnd();
            }
          });
        }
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
        if (role == Role.ROOM) roomError(of, status, msg, f);
        else error = msg;
        return;
      }
      default:
    }
  }

  private void roomError (String of, int status, String msg, JSONObject f) {
    long retryAfter = f.optLong("retryAfterMs", 0);
    switch (of) {
      case "live.segment": {
        int n = f.optInt("seq", -1);
        inFlight.remove(n);
        if (status == 429) {
          // Not stored (too many at once): again a little later.
          scheduler.later(Math.max(250, retryAfter > 0 ? retryAfter : 1000), () -> {
            synchronized (LiveSession.this) {
              if (unacked.containsKey(n)) {
                queue(n);
                pump();
              }
            }
          });
          return;
        }
        error = msg;
        if (status == 409) {
          // Its session was ended without this phone (another device started one): this phone stops listening, and
          // End names only what the gateway took.
          List<Integer> one = Collections.singletonList(n);
          unacked.remove(n);
          inSession.remove(n);
          if (journal != null) journal.drop(one);
          if (endDiscard == null) phase = Phase.FAILED;
          maybeSendEnd();
        }
        return;
      }
      case "live.resume":
        error = msg;
        if (status == 404) unknownSession();
        else lost(msg);
        return;
      case "live.start":
        error = msg;
        if (endDiscard == null && inSession.isEmpty()) {
          // Never began (the day's limit, no assistant on the server…): nothing was said yet, so nothing is lost.
          if (sessionId == null) phase = Phase.FAILED;
          return;
        }
        // Words wait for a session: asked again (never given up while the call needs saving).
        scheduler.later(Math.max(retryAfter, backoff(++retries)), () -> {
          synchronized (LiveSession.this) {
            if (connected && sessionId == null && !leaving) sendStart();
          }
        });
        return;
      case "live.end":
        error = msg;
        endSent = false;
        if (status == 409) {
          // "Missing segments": the gateway lacks some it once acked (or never got): all of them again, then End.
          unacked = new TreeMap<>(inSession);
          outbox.clear();
          outbox.addAll(unacked.keySet());
          pump();
        } else if (status == 404) {
          unknownSession();
        } else {
          scheduler.later(backoff(++retries), () -> {
            synchronized (LiveSession.this) {
              maybeSendEnd();
            }
          });
        }
        return;
      default:
        error = msg;
    }
  }

  /** The gateway does not know the session (404): everything of it goes to a new one, unless there is nothing. */
  private void unknownSession () {
    if (inSession.isEmpty() && endDiscard != null) {
      phase = Phase.DISCARDED;
      if (journal != null) journal.delete();
      leave0();
      return;
    }
    newSession(new ArrayList<>(inSession.keySet()));
  }

  private static long backoff (int attempt) {
    return BACKOFF_MS[Math.min(Math.max(attempt - 1, 0), BACKOFF_MS.length - 1)];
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
    // A room after Stop stays "saving" until End's answer, whatever a resume says.
    if (p != null && !(role == Role.ROOM && endDiscard != null)) phase = p;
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

  /** End goes once every segment is acked (a discard at once); never while the socket is down. */
  private void maybeSendEnd () {
    if (endDiscard == null || endSent || !connected || sessionId == null || leaving || isOver()) return;
    if (!endDiscard && !unacked.isEmpty()) return;
    JSONObject f = frame("live.end");
    put(f, "id", nextId("e"));
    put(f, "session", sessionId);
    if (endDiscard) put(f, "discard", true);
    else put(f, "count", inSession.size()); // the gateway ends only once it holds this many
    endSent = true; // before it goes: its answer may come back at once
    if (!send(f)) endSent = false;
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
    return "live " + role + " " + phase + " session=" + sessionId + " lines=" + lines.size() + " inSession=" + inSession.size() + " unacked=" + unacked.size() + " answers=" + answers.size() + (connected ? " connected" : "") + (endDiscard != null ? " ended" : "") + (journal != null ? " kept" : "");
  }

  /** Test seam: the frames still waiting for an ack, by seq. */
  synchronized Map<Integer, JSONObject> pending () { return new TreeMap<>(unacked); }
}

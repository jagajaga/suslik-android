/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.GatewayError;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Signed writes on their way (docs/CIRCLES.md §8.2, §15.4). Each is kept on disk before it is first sent and sent until
 * it is answered: at once, when the app starts, when he comes back to it, when the network is back, and again on its own
 * in between, so none needs a second tap. The server gets them oldest first, each with one Idempotency-Key on every try;
 * only a refusal ends one ({@link Circles#refuses}): a server in trouble has refused nothing. One that must be signed
 * again, or that the server fails on, holds the others back, but never a narrowing. A 401 is about the sign-in, not the
 * write: everything waits for the next sign-in, and the server is not asked again before there is one.
 *
 * Two kinds of write end unsent, and {@link #ended} says so: a decision too old to be taken ({@link
 * Circles.Write#tooOld}), and a change he has since taken back with a narrowing of the same thing ({@link #add}).
 *
 * A narrowing (Stop all, a revocation, an undo, an automatic switch off) also goes straight to desk-gate on the asker
 * host, at the same moment. The two ways do not wait for each other, each tries again on its own, and {@link Narrowing}
 * says which has it: until one does, it is "not sent yet".
 *
 * One thread (the app's main one) calls everything here; the app gives it its disk, network and clock.
 */
public final class Outbox {
  /** Where it is kept: not a cache, so nothing trims it; [write] returns only once it is on disk. */
  public interface Disk {
    String read ();

    void write (String json);
  }

  public interface Reply {
    /** An answer ([json], error null), a refusal, or no answer (null, or an [error] that refuses nothing). */
    void done (String json, GatewayError error);
  }

  public interface Net {
    /** Which sign-in the server would be asked under now, or null with none (signed out, or at another server). */
    String signIn ();

    void server (Circles.Write w, Reply reply);

    /** The asker host, or null while this device does not know it. */
    String host ();

    void page (String host, String body, Reply reply);
  }

  public interface Clock {
    long now ();

    void after (long ms, Runnable run);
  }

  /** What an open screen hears; none of it is needed for anything to be sent. */
  public interface Listener {
    void sent (Circles.Write w, String json);

    void refused (Circles.Write w, GatewayError e);

    /** A 409 `heads` refused [w]: it waits for a new signature. True when he is asked for it now. */
    boolean resign (Circles.Write w);

    /** A narrowing moved. */
    void moved ();
  }

  /** Where one way of a narrowing stands. */
  public enum Way { WAITING, CONFIRMED, REFUSED }

  /** A narrowing and where each of its two ways stands; kept until both are over, and shown a while longer. */
  public static final class Narrowing {
    /** The Idempotency-Key of its write as first signed. */
    public final String id;
    /** What it does, in the lines he signed, and what it is about. */
    public final String shown, about;
    String body;
    Way server = Way.WAITING, page = Way.WAITING;
    /** The page still has to get [body] (it may have an earlier signature of the same change already). */
    boolean pageDue = true;
    long doneAt;

    Narrowing (String id, String shown, String about, String body) {
      this.id = id;
      this.shown = shown;
      this.about = about;
      this.body = body;
    }

    public Way server () {
      return server;
    }

    public Way page () {
      return page;
    }

    /** Neither has it yet, and one still may. */
    public boolean notSentYet () {
      return server != Way.CONFIRMED && page != Way.CONFIRMED && (server == Way.WAITING || page == Way.WAITING);
    }

    private boolean over () {
      return server != Way.WAITING && !pageDue;
    }

    JSONObject json () throws JSONException {
      return new JSONObject().put("id", id).put("shown", shown).put("about", about).put("body", body).put("server", server.name()).put("page", page.name())
        .put("pageDue", pageDue).put("doneAt", doneAt);
    }

    static Narrowing of (JSONObject o) throws JSONException {
      Narrowing n = new Narrowing(o.getString("id"), o.optString("shown"), o.optString("about"), o.getString("body"));
      n.server = Way.valueOf(o.getString("server"));
      n.page = Way.valueOf(o.getString("page"));
      n.pageDue = o.getBoolean("pageDue");
      n.doneAt = o.optLong("doneAt");
      return n;
    }
  }

  /** What was not sent in the end: a decision whose 24 hours passed, or what a later narrowing took back. */
  public static final class Ended {
    /** What it would have done, in the lines he signed. */
    public final String shown;
    private long seenAt;

    Ended (String shown, long seenAt) {
      this.shown = shown;
      this.seenAt = seenAt;
    }
  }

  /** How long a narrowing waits for an answer to the write before it: then it goes too, whatever that one does. */
  static final long HANG_MS = 8_000;
  static final long FIRST_RETRY_MS = 5_000, LAST_RETRY_MS = 5 * 60_000;
  /** How long a finished narrowing still says which way has it. */
  static final long SHOWN_MS = 10 * 60_000;
  /** How long the asker host is still tried once the server has answered (which tells desk-gate too). */
  static final long PAGE_MS = 24L * 3600_000;

  private final Disk disk;
  private final Net net;
  private final Clock clock;
  private final List<Circles.Write> items = new ArrayList<>();
  private final List<Narrowing> narrowings = new ArrayList<>();
  private Listener listener;

  /** The write whose answer the next one waits for. */
  private Circles.Write sending;
  /** Every write on its way: one that hangs is no longer waited for, and not sent twice. */
  private final Set<String> flying = new HashSet<>();
  private final Set<String> posting = new HashSet<>();
  private final Retry serverRetry = new Retry(), pageRetry = new Retry();
  private final Set<String> asked = new HashSet<>(), putOff = new HashSet<>();
  /** The writes the server failed on since the last retry: they let a narrowing pass. */
  private final Set<String> failed = new HashSet<>();
  private final List<Ended> ended = new ArrayList<>();
  /** Those of {@link #ended} that were on their way when he took them back: the server may still have taken one. */
  private final Map<String, Ended> takenBack = new HashMap<>();
  private int dropped;
  /** The sign-in the server answered 401 to: not tried again before {@link #signedIn}, or another one. */
  private String signedOut;

  public Outbox (Disk disk, Net net, Clock clock) {
    this.disk = disk;
    this.net = net;
    this.clock = clock;
    load(disk.read());
  }

  private void load (String json) {
    if (json == null || json.isEmpty()) return;
    try {
      // an older version kept the bare list of writes, in the page cache: what waits there is taken over (the app passes it in)
      JSONArray a = json.startsWith("[") ? new JSONArray(json) : null;
      JSONObject o = a == null ? new JSONObject(json) : null;
      if (o != null) a = o.getJSONArray("writes");
      for (int i = 0; i < a.length(); i++) {
        Circles.Write w = Circles.Write.of(a.getJSONObject(i));
        // an approver change an older version queued: signed then, refused by desk-core now
        if (w.approverChange()) dropped++;
        else {
          items.add(w);
          if (o == null && w.narrows()) narrowings.add(new Narrowing(w.idem, w.shown, w.about, w.body));
        }
      }
      JSONArray ns = o == null ? null : o.optJSONArray("narrowings");
      for (int i = 0; ns != null && i < ns.length(); i++) narrowings.add(Narrowing.of(ns.getJSONObject(i)));
      JSONArray es = o == null ? null : o.optJSONArray("ended");
      for (int i = 0; es != null && i < es.length(); i++) ended.add(new Ended(es.getJSONObject(i).getString("shown"), es.getJSONObject(i).optLong("seenAt")));
    } catch (JSONException | IllegalArgumentException e) {
      // a broken copy: what could be read stays
    }
    // one the app was sending itself when it was stopped: what the server answered is not known
    for (Narrowing n : narrowings) if (n.server == Way.WAITING && !queued(n)) {
      n.server = Way.REFUSED;
      n.doneAt = clock.now();
    }
    if (dropped > 0 || json.startsWith("[")) save();
  }

  private boolean queued (Narrowing n) {
    for (Circles.Write w : items) if (w.body.equals(n.body)) return true;
    return false;
  }

  private void save () {
    try {
      JSONArray a = new JSONArray(), ns = new JSONArray(), es = new JSONArray();
      for (Circles.Write w : items) a.put(w.json());
      for (Narrowing n : narrowings) ns.put(n.json());
      for (Ended e : ended) es.put(new JSONObject().put("shown", e.shown).put("seenAt", e.seenAt));
      disk.write(new JSONObject().put("writes", a).put("narrowings", ns).put("ended", es).toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public void listener (Listener l) {
    listener = l;
  }

  public boolean listens (Listener l) {
    return listener == l;
  }

  // ------------------------------------------------------------------------------------------ what waits

  public List<Circles.Write> items () {
    return Collections.unmodifiableList(items);
  }

  /** Whether something about [about] (an ask id, a person) waits for the server: its card says so. */
  public boolean waiting (String about) {
    for (Circles.Write w : items) if (w.about != null && w.about.contains(about)) return true;
    return false;
  }

  /** The narrowings not over yet, and those over in the last minutes, oldest first. */
  public List<Narrowing> narrowings () {
    prune();
    return Collections.unmodifiableList(new ArrayList<>(narrowings));
  }

  /** What ended unsent, for a screen that shows them: kept until one has, and a while longer. */
  public List<Ended> ended () {
    expire();
    long now = clock.now();
    boolean changed = ended.removeIf(e -> e.seenAt != 0 && now - e.seenAt > SHOWN_MS);
    for (Ended e : ended) if (e.seenAt == 0) {
      e.seenAt = now;
      changed = true;
    }
    if (changed) save();
    return Collections.unmodifiableList(new ArrayList<>(ended));
  }

  /** Takes out the decisions too old to be taken; true when there was one. */
  private boolean expire () {
    long now = clock.now();
    boolean any = false;
    for (Circles.Write w : new ArrayList<>(items)) if (!flying.contains(w.idem) && w.tooOld(now)) {
      items.remove(w);
      ended.add(new Ended(w.shown, 0));
      any = true;
    }
    if (any) save();
    return any;
  }

  /** How many queued approver changes of an older version were dropped, said once. */
  public int takeDropped () {
    int n = dropped;
    dropped = 0;
    return n;
  }

  // ------------------------------------------------------------------------------------------ sending

  /**
   * Keeps [w] on disk and sends it; a narrowing goes both ways. False for an approver change, which is never kept.
   *
   * A narrowing, or a suspension, is his last word on what it is about: a change of the same object still waiting here (on, then off) ends
   * unsent. Both were signed at the version the log had, so the server takes only the first it gets: sent in order, it
   * would take the "on" and refuse the "off". One already on its way is not sent a second time.
   */
  public boolean add (Circles.Write w) {
    if (w.approverChange()) return false;
    if (w.takesAway()) for (Circles.Write was : new ArrayList<>(items)) if (!was.takesAway() && !Collections.disjoint(was.objects(), w.objects())) {
      items.remove(was);
      Ended e = new Ended(was.shown, 0);
      ended.add(e);
      if (flying.contains(was.idem)) takenBack.put(was.idem, e);
    }
    items.add(w);
    if (w.narrows()) narrowings.add(new Narrowing(w.idem, w.shown, w.about, w.body));
    save();
    flush();
    return true;
  }

  /**
   * A narrowing the app sends to the server itself, at once and never from here (removing an approver): its direct way
   * starts now. [n] the one it is, when [body] is its new signature; null for a new one. {@link #atOnce} says what the
   * server answered.
   */
  public Narrowing direct (Narrowing n, String body, String shown, String about) {
    if (n == null) narrowings.add(n = new Narrowing(java.util.UUID.randomUUID().toString(), shown, about, body));
    else again(n, body);
    save();
    page();
    return n;
  }

  private static void again (Narrowing n, String body) {
    n.body = body;
    n.pageDue = true;
    if (n.page == Way.REFUSED) n.page = Way.WAITING;
  }

  public void atOnce (Narrowing n, boolean confirmed) {
    n.server = confirmed ? Way.CONFIRMED : Way.REFUSED;
    n.doneAt = clock.now();
    moved(n);
  }

  /** [w] signed again: the new envelope goes every way the first one did. */
  public void resigned (Circles.Write w, String newBody) {
    int i = items.indexOf(w);
    if (i < 0) return;
    Circles.Write now = w.resignedAs(newBody);
    items.set(i, now);
    for (Narrowing n : narrowings) if (n.body.equals(w.body)) again(n, newBody);
    save();
    flush();
  }

  /** [w] will not be signed again (the heads it was refused at are not this log's): refused as the server did. */
  public void drop (Circles.Write w, GatewayError e) {
    if (items.remove(w)) over(w, null, e);
    flush();
  }

  /** He put the new signature off: it is asked for again the next time he comes back ({@link #wake}), not before. */
  public void putOff (Circles.Write w) {
    putOff.add(w.idem);
  }

  /** A sign-in was published (the app started, he signed in, the server named his account): the server may be asked again. */
  public void signedIn () {
    signedOut = null;
    wake();
  }

  /** The app started, he came back to it, or the network is back: everything that waits is tried now. */
  public void wake () {
    serverRetry.reset();
    pageRetry.reset();
    failed.clear();
    asked.removeAll(putOff);
    putOff.clear();
    flush();
  }

  public void flush () {
    server();
    page();
  }

  private Circles.Write next () {
    boolean held = false;
    for (Circles.Write w : items) {
      if (w.resign() || failed.contains(w.idem) || flying.contains(w.idem)) held = true;
      else if (!held || w.takesAway()) return w;
    }
    return null;
  }

  private void server () {
    if (expire() && listener != null) listener.moved();
    String by = net.signIn();
    if (by == null || by.equals(signedOut)) return;
    if (listener != null) for (Circles.Write w : new ArrayList<>(items)) if (w.resign() && !asked.contains(w.idem) && listener.resign(w)) asked.add(w.idem);
    if (sending != null) return;
    Circles.Write w = next();
    if (w == null) {
      if (!failed.isEmpty()) serverRetry.later(this::again);
      return;
    }
    sending = w;
    flying.add(w.idem);
    clock.after(HANG_MS, () -> {
      if (sending != w) return;
      sending = null;
      server();
    });
    net.server(w, (json, e) -> {
      if (sending == w) sending = null;
      flying.remove(w.idem);
      Ended back = takenBack.remove(w.idem);
      if (back != null) {
        if (json != null) {
          ended.remove(back);
          over(w, json, null);
        }
        server();
        return;
      }
      if (json == null && e != null && e.status == 401) {
        signedOut = by;
        server();   // he may have signed in again meanwhile
        return;
      }
      if (json == null && !Circles.refuses(e)) {
        serverRetry.later(this::again);
        // it answered, so it is there: a narrowing behind this one is tried now
        if (e != null && e.status != 0) {
          failed.add(w.idem);
          server();
        }
        return;
      }
      serverRetry.reset();
      int i = items.indexOf(w);
      if (i >= 0 && json == null && Circles.retry(e, false, false, w.resigned) == Circles.Retry.HEADS) {
        items.set(i, w.needsResign(e.heads));
        save();
        server();
        return;
      }
      items.remove(w);
      over(w, json, e);
      server();
    });
  }

  /** Everything that waits for the server is tried again, oldest first. */
  private void again () {
    failed.clear();
    server();
  }

  private void over (Circles.Write w, String json, GatewayError e) {
    for (Narrowing n : narrowings) if (n.body.equals(w.body)) {
      n.server = json != null ? Way.CONFIRMED : Way.REFUSED;
      n.doneAt = clock.now();
    }
    save();
    if (listener == null) return;
    if (json != null) listener.sent(w, json); else listener.refused(w, e);
    listener.moved();
  }

  private void page () {
    prune();
    String host = net.host();
    if (host == null) return;
    for (Narrowing n : new ArrayList<>(narrowings)) {
      if (!n.pageDue || !posting.add(n.id)) continue;
      String body = n.body;
      net.page(host, body, (json, e) -> {
        posting.remove(n.id);
        if (json == null && !Circles.refuses(e)) {
          pageRetry.later(this::page);
          return;
        }
        if (n.body.equals(body)) n.pageDue = false;   // else it was signed again meanwhile: the new one still goes
        if (json != null) n.page = Way.CONFIRMED;
        else if (n.page != Way.CONFIRMED) n.page = Way.REFUSED;
        moved(n);
        page();
      });
    }
  }

  private void moved (Narrowing n) {
    if (n.over()) n.doneAt = clock.now();
    save();
    if (listener != null) listener.moved();
  }

  private void prune () {
    long now = clock.now();
    boolean host = net.host() != null;
    narrowings.removeIf(n -> n.server != Way.WAITING && now - n.doneAt > (n.pageDue && host ? PAGE_MS : SHOWN_MS));
  }

  /** The asker host is not known: such a narrowing goes only to the server, and the screen says so. */
  public boolean noHost () {
    return net.host() == null;
  }

  /** One way's own tries, further apart each time up to five minutes. */
  private final class Retry {
    private long wait = FIRST_RETRY_MS;
    private int turn;
    private boolean due;

    void reset () {
      wait = FIRST_RETRY_MS;
      turn++;
      due = false;
    }

    /** Once, however many ask for it before it comes. */
    void later (Runnable run) {
      if (due) return;
      due = true;
      int mine = ++turn;
      long ms = wait;
      wait = Math.min(LAST_RETRY_MS, wait * 2);
      clock.after(ms, () -> {
        if (mine != turn) return;
        due = false;
        run.run();
      });
    }
  }
}

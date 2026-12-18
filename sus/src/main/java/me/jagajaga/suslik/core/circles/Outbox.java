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

    /**
     * The asker hosts in the order this device learned them ({@link AskerHosts}), empty while it knows none. Each gets
     * every narrowing; only the first says the page has it.
     */
    List<String> hosts ();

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

  /** Where one way of a narrowing stands; UNKNOWN when it is not tried again and no answer said which. */
  public enum Way { WAITING, CONFIRMED, REFUSED, UNKNOWN }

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
    /** The hosts after the first that answered [body]: it goes to every other one, which may not say the page has it. */
    final Set<String> others = new java.util.TreeSet<>();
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

    /** What a stop of every answer is lifted by (its leaf's hash); null for any other narrowing. */
    public String stop () {
      return Circles.Write.stopLeaf(body);
    }

    /** Neither has it yet, and one still may. */
    public boolean notSentYet () {
      return server != Way.CONFIRMED && page != Way.CONFIRMED && (server == Way.WAITING || page == Way.WAITING);
    }

    /** Both ways are done and the server refused it: said until he has read it ({@link #dismiss}), whatever the page has. */
    public boolean serverRefused () {
      return server == Way.REFUSED && page != Way.WAITING;
    }

    private boolean over () {
      return server != Way.WAITING && !pageDue;
    }

    JSONObject json () throws JSONException {
      return new JSONObject().put("id", id).put("shown", shown).put("about", about).put("body", body).put("server", server.name()).put("page", page.name())
        .put("pageDue", pageDue).put("others", new JSONArray(others)).put("doneAt", doneAt);
    }

    static Narrowing of (JSONObject o) throws JSONException {
      Narrowing n = new Narrowing(o.getString("id"), o.optString("shown"), o.optString("about"), o.getString("body"));
      n.server = Way.valueOf(o.getString("server"));
      n.page = Way.valueOf(o.getString("page"));
      n.pageDue = o.getBoolean("pageDue");
      JSONArray others = o.optJSONArray("others");
      for (int i = 0; others != null && i < others.length(); i++) n.others.add(others.getString(i));
      n.doneAt = o.optLong("doneAt");
      return n;
    }
  }

  /**
   * What is not sent any more: a decision whose 24 hours passed, or a change he took back that may have reached the
   * server first (said until the server has answered what took it back).
   */
  public static final class Ended {
    /** What it would have done, in the lines he signed. */
    public final String shown;
    /** Its 24 hours passed; else he took it back. */
    public final boolean expired;
    /** What a change taken back was about ({@link Circles.Write#objects}); empty for an expired one. */
    private final Set<String> about;
    private long seenAt;

    Ended (String shown, boolean expired, Set<String> about, long seenAt) {
      this.shown = shown;
      this.expired = expired;
      this.about = about;
      this.seenAt = seenAt;
    }
  }

  /** How long a narrowing waits for an answer to the write before it: then it goes too, whatever that one does. */
  static final long HANG_MS = 8_000;
  static final long FIRST_RETRY_MS = 5_000, LAST_RETRY_MS = 5 * 60_000;
  /** How long a finished narrowing still says which way has it. */
  static final long SHOWN_MS = 10 * 60_000;
  /** How long a narrowing the server refused is kept for him to read. */
  static final long REFUSED_MS = 7 * 24L * 3600_000;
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
  /** How often in a row the server failed on a write. */
  private final Map<String, Integer> tries = new HashMap<>();
  static final int STUCK_TRIES = 3;
  private final List<Ended> ended = new ArrayList<>();
  /**
   * Those on their way when he took them back or discarded them: the server may still take one. With what
   * {@link #ended} says of it, null when nothing does.
   */
  private final Map<String, Ended> takenBack = new HashMap<>();
  /** The writes that may have reached the server, whatever came back. */
  private final Set<String> reached = new HashSet<>();
  /** The last try of the server brought no answer, or there is no sign-in to try with: what waits says so. */
  private boolean stuck;
  private int dropped;
  /** The sign-in the server answered 401 to: not tried again before {@link #signedIn}, or another one. */
  private String signedOut;
  /** The leaf hashes of the stops the asker page confirmed: each holds there until a lift names it, also one the server never recorded. */
  private final Set<String> pageStops = new java.util.LinkedHashSet<>();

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
      for (int i = 0; es != null && i < es.length(); i++) {
        JSONObject e = es.getJSONObject(i);
        // an older version kept no reason: it says only that it was not sent
        Set<String> about = new HashSet<>();
        JSONArray as = e.optJSONArray("about");
        for (int j = 0; as != null && j < as.length(); j++) about.add(as.getString(j));
        ended.add(new Ended(e.getString("shown"), e.optBoolean("expired"), about, e.optLong("seenAt")));
      }
      JSONArray ps = o == null ? null : o.optJSONArray("pageStops");
      for (int i = 0; ps != null && i < ps.length(); i++) pageStops.add(ps.getString(i));
      JSONArray rs = o == null ? null : o.optJSONArray("reached");
      // an older version did not say which: any of them may have
      if (rs == null) for (Circles.Write w : items) reached.add(w.idem);
      for (int i = 0; rs != null && i < rs.length(); i++) reached.add(rs.getString(i));
    } catch (JSONException | IllegalArgumentException e) {
      // a broken copy: what could be read stays
    }
    // one the app was sending itself when it was stopped: what the server answered is not known
    for (Narrowing n : narrowings) if (n.server == Way.WAITING && !queued(n)) {
      n.server = Way.UNKNOWN;
      n.doneAt = clock.now();
    }
    stuck = !items.isEmpty();
    if (dropped > 0 || json.startsWith("[")) save();
  }

  private boolean queued (Narrowing n) {
    for (Circles.Write w : items) if (w.body.equals(n.body)) return true;
    return false;
  }

  private void save () {
    try {
      JSONArray a = new JSONArray(), ns = new JSONArray(), es = new JSONArray(), rs = new JSONArray();
      for (Circles.Write w : items) {
        a.put(w.json());
        if (reached.contains(w.idem)) rs.put(w.idem);
      }
      for (Narrowing n : narrowings) ns.put(n.json());
      for (Ended e : ended) es.put(new JSONObject().put("shown", e.shown).put("expired", e.expired).put("about", new JSONArray(e.about)).put("seenAt", e.seenAt));
      disk.write(new JSONObject().put("writes", a).put("narrowings", ns).put("ended", es).put("reached", rs).put("pageStops", new JSONArray(pageStops)).toString());
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The stops the asker page has from here ({@link CircleLog#stops(java.util.Collection)} says which still hold). */
  public Set<String> pageStops () {
    return Collections.unmodifiableSet(pageStops);
  }

  /** A stop that is still on its way to the server: there is nothing to lift yet that would stay lifted. */
  public boolean stopping () {
    for (Circles.Write w : items) if (Circles.Write.stopLeaf(w.body) != null) return true;
    return false;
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

  /** The server failed on [w] at each of its last {@link #STUCK_TRIES} tries: waiting alone will not help, he may discard it. */
  public boolean failing (Circles.Write w) {
    return tries.getOrDefault(w.idem, 0) >= STUCK_TRIES;
  }

  /**
   * The writes that are not going through, oldest first: what he signed and is not sent yet, with {@link #discard}. Not
   * the narrowings ({@link #narrowings} says where they are), nor one sent this moment.
   */
  public List<Circles.Write> held () {
    List<Circles.Write> out = new ArrayList<>();
    for (Circles.Write w : items) if (!w.shown.isEmpty() && !w.narrows() && (stuck || w.resign())) out.add(w);
    return out;
  }

  /**
   * He does not want [w] sent any more; the others keep their order. False for a narrowing, which always goes, and for
   * one no longer here. One already on its way is not sent again, and when the server took it after all it is reported sent.
   */
  public boolean discard (Circles.Write w) {
    if (w.narrows() || !items.remove(w)) return false;
    if (flying.contains(w.idem)) takenBack.put(w.idem, null);
    forget(w);
    settled(w);
    if (items.isEmpty()) stuck = false;
    save();
    if (listener != null) listener.moved();
    flush();
    return true;
  }

  /** What [w] took back needs no word of its own once the server has answered [w]. */
  private void settled (Circles.Write w) {
    if (w.takesAway()) ended.removeIf(e -> !Collections.disjoint(e.about, w.objects()));
  }

  private void forget (Circles.Write w) {
    tries.remove(w.idem);
    failed.remove(w.idem);
    asked.remove(w.idem);
    putOff.remove(w.idem);
    reached.remove(w.idem);
  }

  /**
   * {@link #narrowings} as a page lists them: of several stops only the newest, and none once both ways have it or [log]
   * has its lift. "All answers are stopped" stands on top then.
   */
  public List<Narrowing> rows (CircleLog log) {
    List<Narrowing> out = new ArrayList<>(narrowings());
    Narrowing stop = null;
    for (Narrowing n : out) if (n.stop() != null) stop = n;
    Narrowing newest = stop;
    if (stop == null) return out;
    boolean said = stop.server == Way.CONFIRMED && stop.page == Way.CONFIRMED || log != null && log.lifted(stop.stop());
    out.removeIf(n -> n.stop() != null && (said || n != newest));
    return out;
  }

  /** The narrowings not over yet, and those over in the last minutes, oldest first. */
  public List<Narrowing> narrowings () {
    prune();
    return Collections.unmodifiableList(new ArrayList<>(narrowings));
  }

  /** What ended unsent, for a screen that shows them: an expired one is kept until one has, and a while longer. */
  public List<Ended> ended () {
    expire();
    long now = clock.now();
    boolean changed = ended.removeIf(e -> e.about.isEmpty() && e.seenAt != 0 && now - e.seenAt > SHOWN_MS);
    for (Ended e : ended) if (e.about.isEmpty() && e.seenAt == 0) {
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
      ended.add(new Ended(w.shown, true, Collections.emptySet(), 0));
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
   * would take the "on" and refuse the "off". One already on its way is not sent a second time. One that never reached
   * the server needs no word of its own: the narrowing's says it all.
   */
  public boolean add (Circles.Write w) {
    if (w.approverChange()) return false;
    if (w.takesAway()) for (Circles.Write was : new ArrayList<>(items)) if (!was.takesAway() && !Collections.disjoint(was.objects(), w.objects())) {
      items.remove(was);
      Ended e = reached.contains(was.idem) ? new Ended(was.shown, false, was.objects(), 0) : null;
      if (e != null) ended.add(e);
      if (flying.contains(was.idem)) takenBack.put(was.idem, e);
      forget(was);
    }
    items.add(w);
    if (w.narrows()) narrowings.add(new Narrowing(w.idem, w.shown, w.about, w.body));
    save();
    flush();
    if (stuck && listener != null) listener.moved();   // it waits behind what is not going through
    return true;
  }

  /**
   * A narrowing the app sends to the server itself, at once and never from here (removing an approver): its direct way
   * starts now. [n] the one it is, when [body] is its new signature; null for a new one. {@link #atOnce} says what the
   * server answered.
   */
  public Narrowing direct (Narrowing n, String body, String shown, String about) {
    if (n == null) narrowings.add(n = new Narrowing(java.util.UUID.randomUUID().toString(), shown, about, body));
    else {
      again(n, body);
      n.server = Way.WAITING;
    }
    save();
    page();
    return n;
  }

  private static void again (Narrowing n, String body) {
    n.body = body;
    n.pageDue = true;
    n.others.clear();
    if (n.page == Way.REFUSED) n.page = Way.WAITING;
  }

  /** The server took it ([e] null), refused it, or gave no answer that says which. */
  public void atOnce (Narrowing n, boolean confirmed, GatewayError e) {
    n.server = confirmed ? Way.CONFIRMED : Circles.refuses(e) ? Way.REFUSED : Way.UNKNOWN;
    n.doneAt = clock.now();
    moved(n);
  }

  /** [w] signed again: the new envelope goes every way the first one did. */
  public void resigned (Circles.Write w, String newBody) {
    int i = items.indexOf(w);
    if (i < 0) return;
    Circles.Write now = w.resignedAs(newBody);
    items.set(i, now);
    for (Narrowing n : narrowings) if (n.body.equals(w.body)) {
      // signed at a newer version only for the server: the page that has the first one needs no second
      if (w.stale && n.page == Way.CONFIRMED) n.body = newBody;
      else again(n, newBody);
    }
    forget(w);
    save();
    flush();
  }

  /** The log already has what [w] does ({@link Circles.Write#alreadyIn}): it is done, and nothing is signed. */
  public void done (Circles.Write w) {
    if (items.remove(w)) over(w, "{}", null);
    flush();
  }

  /** He read that the server refused [n]: it is shown no more, and no earlier stop that is over comes back in its place. */
  public void dismiss (Narrowing n) {
    if (!n.serverRefused() || !narrowings.remove(n)) return;
    if (n.stop() != null) narrowings.removeIf(o -> o.over() && o.stop() != null);
    save();
    if (listener != null) listener.moved();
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
    if (by == null || by.equals(signedOut)) {
      stuck(!items.isEmpty());
      return;
    }
    if (listener != null) for (Circles.Write w : new ArrayList<>(items)) if (w.resign() && !asked.contains(w.idem) && listener.resign(w)) asked.add(w.idem);
    if (sending != null) return;
    Circles.Write w = next();
    if (w == null) {
      if (!failed.isEmpty()) serverRetry.later(this::again);
      return;
    }
    sending = w;
    flying.add(w.idem);
    boolean before = !reached.add(w.idem);
    if (!before) save();
    clock.after(HANG_MS, () -> {
      if (sending != w) return;
      sending = null;
      stuck(true);
      server();
    });
    net.server(w, (json, e) -> {
      if (sending == w) sending = null;
      flying.remove(w.idem);
      if (!before && Circles.notReached(e)) reached.remove(w.idem);
      if (takenBack.containsKey(w.idem)) {
        Ended back = takenBack.remove(w.idem);
        // taken after all, refused, or never there: each way it needs no word of its own
        if (back != null && (json != null || Circles.refuses(e) || !before && Circles.notReached(e))) ended.remove(back);
        if (json != null) over(w, json, null);
        else save();
        server();
        return;
      }
      if (json == null && e != null && e.status == 401) {
        signedOut = by;
        save();
        server();   // he may have signed in again meanwhile
        return;
      }
      if (json == null && !Circles.refuses(e)) {
        serverRetry.later(this::again);
        save();
        stuck(true);
        // it answered, so it is there: a narrowing behind this one is tried now
        if (e != null && e.status != 0) {
          failed.add(w.idem);
          if (tries.merge(w.idem, 1, Integer::sum) == STUCK_TRIES && listener != null) listener.moved();
          server();
        }
        return;
      }
      serverRetry.reset();
      stuck(!failed.isEmpty());
      int i = items.indexOf(w);
      boolean stale = w.retriesStale(e);
      if (i >= 0 && json == null && (stale || Circles.retry(e, false, false, w.resigned) == Circles.Retry.HEADS)) {
        items.set(i, stale ? w.needsVersion() : w.needsResign(e.heads));
        reached.remove(w.idem);   // refused: it is not there
        save();
        if (listener != null) listener.moved();
        server();
        return;
      }
      items.remove(w);
      over(w, json, e);
      server();
    });
  }

  private void stuck (boolean now) {
    if (stuck == now) return;
    stuck = now;
    if (listener != null && !items.isEmpty()) listener.moved();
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
    forget(w);
    settled(w);
    save();
    if (listener == null) return;
    if (json != null) listener.sent(w, json); else listener.refused(w, e);
    listener.moved();
  }

  private void page () {
    prune();
    List<String> hosts = net.hosts();
    for (Narrowing n : new ArrayList<>(narrowings)) for (String host : hosts) {
      // only the first host this device learned says the page has it: a later one may be a hijacked gateway's own
      boolean first = host.equals(hosts.get(0));
      if (!(first ? n.pageDue : !n.others.contains(host)) || !posting.add(n.id + " " + host)) continue;
      String body = n.body;
      net.page(host, body, (json, e) -> {
        posting.remove(n.id + " " + host);
        if (json == null && !Circles.refuses(e)) {
          pageRetry.later(this::page);
          return;
        }
        if (n.body.equals(body)) {   // else it was signed again meanwhile: the new one still goes
          if (first) n.pageDue = false;
          else n.others.add(host);
        }
        if (first && json != null) {
          n.page = Way.CONFIRMED;
          String stop = Circles.Write.stopLeaf(body);
          if (stop != null) pageStops.add(stop);
        }
        else if (first && n.page != Way.CONFIRMED) n.page = Way.REFUSED;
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
    List<String> hosts = net.hosts();
    narrowings.removeIf(n -> n.server != Way.WAITING && now - n.doneAt > (n.server == Way.REFUSED ? REFUSED_MS : due(n, hosts) ? PAGE_MS : SHOWN_MS));
  }

  /** Some host still has to get [n]. */
  private static boolean due (Narrowing n, List<String> hosts) {
    for (int i = 0; i < hosts.size(); i++) if (i == 0 ? n.pageDue : !n.others.contains(hosts.get(i))) return true;
    return false;
  }

  /**
   * Whether desk-gate took a narrowing: 202 with {@code {"applied": n}}, n above zero. Any other answer in 2xx confirms
   * nothing (a parked domain or a sign-in page answers 200 too): it is tried again. As on the Mac.
   */
  public static boolean took (int status, String body) {
    if (status != 202 || body == null) return false;
    try {
      Object n = new JSONObject(body).opt("applied");
      return (n instanceof Integer || n instanceof Long) && ((Number) n).longValue() > 0;
    } catch (JSONException e) {
      return false;
    }
  }

  /** The asker host is not known: such a narrowing goes only to the server, and the screen says so. */
  public boolean noHost () {
    return net.hosts().isEmpty();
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

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package me.jagajaga.suslik.core;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * What one extension's row and sheet show (spec section 7; suslik docs/API.md "Extensions"), decided from the
 * [Extensions.Extension] model alone, per kind and never per service: the sheet's sections in their one order, each only
 * when the model has it; the sign-in blocks, one per way, with the state of each (a 501 from the server is that block's
 * "not available yet", the page stays); the row's line and tone; the backup block's words, read-only in step 1, that never
 * say more than is true (destinations are listed only when one is set up). The app's SusExtensions.kt draws these.
 */
public final class ExtensionSheet {
  private ExtensionSheet () { }

  /** The sheet's sections, in spec section 7's order (the enum order is the order on screen). */
  public enum Section { HEADER, SIGNIN, ACCOUNTS, STORES, RUNS, MEMORY, BACKUP, SETTINGS, END }

  /**
   * A sign-in block's state: READY (its kind's block), WAITING (its sign-in runs: signin.login), NOT_BUILT (the server
   * answered 501 not_enabled for it: "not available yet"), UNKNOWN_KIND (a kind this app does not know).
   */
  public enum BlockState { READY, WAITING, NOT_BUILT, UNKNOWN_KIND }

  /** One way's block: its way, its state, and its [key] (what a 501 is remembered by). */
  public static final class Block {
    public final Extensions.Way way;
    public final BlockState state;
    public final String key;

    Block (Extensions.Way way, BlockState state) {
      this.way = way;
      this.state = state;
      this.key = key(way);
    }
  }

  /** A way's key: its kind as sent, and "+owner" for the owner's own client (a separate block, built separately). */
  public static String key (Extensions.Way w) {
    return w.wire + (w.ownerClient ? "+owner" : "");
  }

  /**
   * The sign-in blocks, in the server's order. none draws nothing; keys a block only while keys are missing (a
   * row for each); a running sign-in only its own block; another way a block when a sign-in is offered
   * ([offersSignIn]), or "not available yet" once [notBuilt] (way keys answered 501) has it; a kind this app does not
   * know says so.
   */
  public static List<Block> blocks (Extensions.Extension e, Set<String> notBuilt) {
    List<Block> out = new ArrayList<>();
    Extensions.Way running = runningWay(e);
    boolean offered = offersSignIn(e);
    for (Extensions.Way w : e.ways) {
      switch (w.kind) {
        case NONE:
          break;
        case KEYS:
          if (!e.needs.isEmpty()) out.add(new Block(w, BlockState.READY));
          break;
        case UNKNOWN:
          if (running == null && offered) out.add(new Block(w, BlockState.UNKNOWN_KIND));
          break;
        default:
          if (running != null) {
            if (w == running) out.add(new Block(w, BlockState.WAITING));
          } else if (notBuilt.contains(key(w))) {
            out.add(new Block(w, BlockState.NOT_BUILT));
          } else if (offered) {
            out.add(new Block(w, BlockState.READY));
          }
      }
    }
    return out;
  }

  /**
   * A sign-in is offered: the server's action, or it must be signed in again or failed. The server leaves the action out
   * once a service with one account has it, and still takes a new sign-in for that account.
   */
  private static boolean offersSignIn (Extensions.Extension e) {
    return e.offers(Extensions.SIGNIN) || e.state == Extensions.State.NEEDS_SIGNIN || e.state == Extensions.State.FAILED;
  }

  /** A sign-in adds another account: it has one and the server offers more. Without the action it signs the same one in again. */
  public static boolean addsAccount (Extensions.Extension e) {
    return !e.accounts.isEmpty() && e.offers(Extensions.SIGNIN);
  }

  /** A browser sign-in is over: connected or failed. Only the sign-in's own answer has its login, so no login is not the end. */
  public static boolean endsBrowser (Extensions.Extension e) {
    return e.state == Extensions.State.CONNECTED || e.state == Extensions.State.FAILED;
  }

  /** A sign-in's answer says it failed: with a login it has only started, and the state is still the one from before it. */
  public static boolean signInFailed (Extensions.Extension e) {
    return e.state == Extensions.State.FAILED && e.login == null;
  }

  /**
   * POST …/ext/:id/signin's body for what he typed: {way, values}. A token way's "label" (the account's nickname) goes
   * beside the values, where the server reads it; a form's values all stay together. [values] is not changed.
   */
  public static JSONObject signinBody (Extensions.Way way, JSONObject values) throws JSONException {
    JSONObject body = new JSONObject().put("way", way.wire), sent = new JSONObject();
    for (Iterator<String> it = values.keys(); it.hasNext(); ) {
      String name = it.next();
      (way.kind == Extensions.AuthKind.TOKEN && "label".equals(name) ? body : sent).put(name, values.get(name));
    }
    return body.put("values", sent);
  }

  /** The way whose sign-in runs now (signin.login's kind; else its first way that signs in); null when none runs. */
  public static Extensions.Way runningWay (Extensions.Extension e) {
    if (e.login == null) return null;
    for (Extensions.Way w : e.ways) if (w.kind == e.login.kind && signsIn(w.kind)) return w;
    for (Extensions.Way w : e.ways) if (signsIn(w.kind)) return w;
    return null;
  }

  private static boolean signsIn (Extensions.AuthKind k) {
    return k != Extensions.AuthKind.NONE && k != Extensions.AuthKind.KEYS && k != Extensions.AuthKind.UNKNOWN;
  }

  /** Its runs the sheet lists (a sign-in run is the sign-in block's, not a run). */
  public static List<Extensions.Run> runs (Extensions.Extension e) {
    List<Extensions.Run> out = new ArrayList<>();
    for (Extensions.Run r : e.runs) if (r.role != Extensions.Role.SIGNIN) out.add(r);
    return out;
  }

  /** The last run its old connector (more.connectors) has, when the extension lists no runs of its own; null when none. */
  public static Connect.Run lastRun (Connect.Overview o, Extensions.Extension e) {
    if (o == null || o.more == null || !runs(e).isEmpty()) return null;
    Connect.Connector c = o.more.get(e.id);
    return c == null ? null : c.lastRun;
  }

  /** "Turn on" / "Turn off" / "Disconnect" / "Delete": what the server offers, an account to remove, or his own one. */
  public static boolean hasEnd (Extensions.Extension e) {
    return e.offers(Extensions.ON) || e.offers(Extensions.OFF) || !e.accounts.isEmpty() || e.isCustom();
  }

  /**
   * The sheet's sections, in their order, each only when the model has it; memory only once its state is [known] (the
   * bundled catalogue always has it off).
   */
  public static List<Section> sections (Extensions.Extension e, Set<String> notBuilt, boolean known) {
    List<Section> out = new ArrayList<>();
    out.add(Section.HEADER);
    if (!blocks(e, notBuilt).isEmpty()) out.add(Section.SIGNIN);
    if (!e.accounts.isEmpty()) out.add(Section.ACCOUNTS);
    if (!e.stores.isEmpty()) out.add(Section.STORES);
    if (!runs(e).isEmpty()) out.add(Section.RUNS);
    if (known && e.memory != null) out.add(Section.MEMORY);
    if (e.backup != null) out.add(Section.BACKUP);
    if (!e.settings.isEmpty()) out.add(Section.SETTINGS);
    if (hasEnd(e)) out.add(Section.END);
    return out;
  }

  // ---------------------------------------------------------------- which sheet

  /**
   * Whether [id] opens the extension sheet, given what is known of the server ([o]; null before any answer). His own
   * extensions (source custom, ids my-…) keep the old connector sheet: turning one on is the signed connector.on with
   * the digest of what is installed, which the extension shape does not carry. An older server (no extensions[]) keeps
   * the old sheet for everything. Before any answer, everything but his own goes to the extension sheet, which follows
   * the server once it answers.
   */
  public static boolean usesSheet (Connect.Overview o, String id) {
    if (id == null || id.isEmpty()) return false;
    if (o == null) return !isOwnId(id);
    if (o.extensions == null) return false;
    Extensions.Extension e = o.extension(id);
    // not one of its extensions: the old sheet (it says what the server knows of it)
    return e != null && !e.isCustom();
  }

  /** What the sheet starts with: the last answer's extension; the app's own copy only before any answer. */
  public static Extensions.Extension shown (Connect.Overview o, Extensions.Extension bundled, String id) {
    return o == null ? bundled : o.extension(id);
  }

  /** A link or Memory opens the extension sheet: [usesSheet], or a service neither list has (the sheet follows the server). */
  public static boolean opensSheet (Connect.Overview o, String id) {
    if (AiAccount.ID.equals(id)) return true;
    if (usesSheet(o, id)) return true;
    return o != null && id != null && !id.isEmpty() && !isOwnId(id) && (o.extensions != null || o.isCached())
      && o.get(id) == null && o.extension(id) == null && (o.more == null || o.more.get(id) == null);
  }

  /** His own extensions' ids start with "my-" (suslik docs/API.md "Extensions": source custom). */
  public static boolean isOwnId (String id) {
    return id.startsWith("my-");
  }

  /**
   * The old connector rows Your connectors still draws beside [inUse]'s: every one in use the extension sheet does not
   * take ([usesSheet]): his own, one the server did not list as an extension, and all of them on an older server. So no
   * service in use is ever dropped from the list.
   */
  public static List<Connect.Connector> oldInUse (Connect.Overview o) {
    List<Connect.Connector> out = new ArrayList<>();
    if (o == null || o.more == null) return out;
    // his add-ons have a section of their own (Addons.section)
    for (Connect.Connector c : o.more.connectors) if (c.isInUse() && !usesSheet(o, c.id) && Addons.section(c) == Addons.Section.CONNECTORS) out.add(c);
    return out;
  }

  /**
   * Of [list] (Add a service's catalogue connectors), the ones the extension sheet does not take ([usesSheet]): drawn
   * with the old row beside the extensions' rows, so a service the server lists only the old way is never dropped.
   */
  public static List<Connect.Connector> oldOnly (Connect.Overview o, List<Connect.Connector> list) {
    List<Connect.Connector> out = new ArrayList<>();
    if (list != null) for (Connect.Connector c : list) if (!usesSheet(o, c.id)) out.add(c);
    return out;
  }

  /**
   * The catalogue's extensions Your connectors lists, in the server's order, as the same rows Add a service draws: in
   * use (on, signed in, a sign-in running, or a state that needs him: failed, sign in again, missing keys, late), never
   * his own (they keep the old rows and sheet) nor one of the built-in connections ([builtIn] ids: their own rows).
   */
  public static List<Extensions.Extension> inUse (List<Extensions.Extension> all, Set<String> builtIn) {
    List<Extensions.Extension> out = new ArrayList<>();
    if (all == null) return out;
    for (Extensions.Extension e : all) if (!e.isCustom() && !builtIn.contains(e.id) && inUse(e)) out.add(e);
    return out;
  }

  public static boolean inUse (Extensions.Extension e) {
    // off but still feeding memory stays listed, as Connections always listed such a connector
    if (e.on || !e.accounts.isEmpty() || e.login != null || (e.memory != null && e.memory.on)) return true;
    switch (e.state) {
      case CONNECTING: case CONNECTED: case RUNNING: case LATE: case FAILED: case NEEDS_SIGNIN: case NEEDS_KEYS: return true;
      default: return false;
    }
  }

  // ---------------------------------------------------------------- the row

  /** Signed in (its state says connected or running) but turned off: it does nothing until he turns it on. */
  private static boolean turnedOff (Extensions.Extension e) {
    return !e.on && (e.state == Extensions.State.CONNECTED || e.state == Extensions.State.RUNNING);
  }

  /**
   * A read-only row: no way to sign in and no action, and never one of his own (off, his own may have neither). It
   * shows its state's word with the server's whole text, by its state alone: on says nothing of it, and a sign-in it
   * needs is not a failure.
   */
  public static boolean readOnly (Extensions.Extension e) {
    return !e.isCustom() && e.ways.isEmpty() && e.actions.isEmpty();
  }

  /** A read-only row's state in a word: while it changes, never which way (the server's text says). */
  private static String readOnlyWord (Extensions.Extension e) {
    switch (e.state.drawn()) {
      case OFF: return "Off";
      case CONNECTED: return "Connected";
      case NEEDS_SIGNIN: return "Needs sign-in";
      case CONNECTING: return "Changing";
      case NEEDS_KEYS: return "Needs a key";
      case RUNNING: return "Running";
      case LATE: return "Late";
      case FAILED: return "Failed";
      default: return "Unavailable";
    }
  }

  /**
   * One visit to a page with read-only rows: their state is shown only while the server's last reply on this visit has
   * it. Leaving the page (or the app) ends the visit; a reply to a request from before, or made while away, never
   * counts for the next one. Kept in memory only, by its page.
   */
  public static final class RowVisit {
    private int visit;
    private boolean away, outOfReach;
    private Connect.Overview reply;

    /** This visit's number: taken when a request starts, given back with its reply ([answered]). */
    public int visit () {
      return visit;
    }

    /** The page (or the app) is left: nothing is confirmed any more. */
    public void leave () {
      away = true;
      visit++;
      reply = null;
      outOfReach = false;
    }

    /** Back on the page, before it asks the server again: what was asked while away is another visit's. */
    public void back () {
      if (!away) return;
      away = false;
      visit++;
    }

    /** The server's reply to a request made in visit [from]; a null [o] is a failure ([p] says which, if known). */
    public void answered (int from, Connect.Overview o, Secrets.Problem p) {
      if (away || from != visit) return;
      reply = o;
      outOfReach = o == null && p != null && p.action == Secrets.Action.LATER;
    }

    /** The last request of this visit was answered. */
    public boolean replied () {
      return reply != null;
    }

    /** The last reply of this visit has [e] with what is shown of it: its state, text, title, description and reads. */
    public boolean confirms (Extensions.Extension e) {
      Extensions.Extension r = reply == null ? null : reply.extension(e.id);
      return r != null && r.state == e.state && r.detail.equals(e.detail) && r.title.equals(e.title) && r.blurb.equals(e.blurb)
        && r.reads.equals(e.reads);
    }

    /** The last reply of this visit does not have [e] (or has no list at all); a failure never says so. */
    public boolean gone (Extensions.Extension e) {
      return reply != null && reply.extension(e.id) == null;
    }

    /** What stands for a state that is not confirmed. */
    public String text () {
      return outOfReach ? "Not confirmed yet. Your server can't be reached." : "Not confirmed yet";
    }

    /** What this visit says of [e], to redraw when it changes; "" for a row that is not [readOnly]. */
    public String signature (Extensions.Extension e) {
      return !readOnly(e) ? "" : gone(e) ? "gone" : confirms(e) ? "confirmed" : text();
    }
  }

  /**
   * Its state's tone (the row's mark and its tile): moving while a sign-in or a switch runs, off once turned off. A
   * [readOnly] row's is its state's alone, neutral when it needs a sign-in.
   */
  public static Connect.Tone tone (Extensions.Extension e) {
    boolean readOnly = readOnly(e);
    if (readOnly && e.state == Extensions.State.NEEDS_SIGNIN) return Connect.Tone.OFF;
    if (!readOnly && e.login != null) return Connect.Tone.MOVING;
    if (!readOnly && turnedOff(e)) return Connect.Tone.OFF;
    switch (e.state.drawn()) {
      case CONNECTING: return Connect.Tone.MOVING;
      case CONNECTED:
      case RUNNING: return Connect.Tone.CONNECTED;
      case FAILED:
      case NEEDS_SIGNIN: return Connect.Tone.FAILED;
      case NEEDS_KEYS:
      case LATE: return Connect.Tone.NEEDS_KEYS;
      default: return Connect.Tone.OFF;
    }
  }

  /**
   * What its missing keys say, by their labels (never the variable); needs[] only says which are not set. A key it is
   * known to need ([keyNeeded]): "Needs: Fireflies API key" when only one can be meant, else "Needs a key" with a keys
   * way. Not known to need one: "" with a keys way (its rows list them). Without a keys way nothing else names the
   * keys: "Not set: …", unless one is known to be needed.
   */
  public static String needsLine (Extensions.Extension e) {
    if (e.needs.isEmpty()) return "";
    Extensions.Way w = e.way(Extensions.AuthKind.KEYS);
    boolean needed = keyNeeded(e), one = e.needs.size() == 1;
    if (w != null && !needed) return "";
    if (w != null && !(one && w.keys.size() == 1 && w.keys.contains(e.needs.get(0).key))) return "Needs a key";
    List<String> labels = new ArrayList<>();
    for (Extensions.Need n : e.needs) labels.add(n.label.isEmpty() || n.label.equals(n.key) ? "a key" : n.label);
    return (needed && one ? "Needs: " : "Not set: ") + String.join(", ", labels);
  }

  /**
   * A key is known to be needed: its state says so, or it is off, keys are its only way in, it cannot be turned on now,
   * and exactly the keys that way declares are missing (none is set).
   */
  private static boolean keyNeeded (Extensions.Extension e) {
    if (e.state == Extensions.State.NEEDS_KEYS) return true;
    Extensions.Way w = e.way(Extensions.AuthKind.KEYS);
    if (e.state != Extensions.State.OFF || w == null || w.keys.isEmpty() || e.ways.size() != 1 || e.offers(Extensions.ON)) return false;
    Set<String> missing = new HashSet<>();
    for (Extensions.Need n : e.needs) missing.add(n.key);
    return missing.equals(new HashSet<>(w.keys));
  }

  /**
   * The row's one line: a running sign-in's words, "Off" once turned off, the server's sentence, else its state in
   * words; "" while the state is not [known] (the bundled catalogue: nothing is said that the server has not). A
   * [readOnly] row says its state's word, then the server's whole text under it.
   */
  public static String line (Extensions.Extension e, boolean known) {
    return line(e, known, false);
  }

  /**
   * [line], and on Your connectors ([withMemory]) whether it feeds memory, as its old row said: "Connected · in memory",
   * "… · memory off". Nothing is added without a memory part or while the state is not [known].
   */
  public static String line (Extensions.Extension e, boolean known, boolean withMemory) {
    return line(e, known, withMemory, e.memory == null ? null : MemorySources.stateOf(e.memory));
  }

  /** The same with its source's memory [state] (the sources list's, the one every screen reads). */
  public static String line (Extensions.Extension e, boolean known, boolean withMemory, MemorySources.State state) {
    String l = stateLine(e, known);
    if (!withMemory || e.memory == null || state == null || l.isEmpty()) return l;
    return l + " · " + (Boolean.TRUE.equals(state.on) ? "in memory" : "memory off");
  }

  private static String stateLine (Extensions.Extension e, boolean known) {
    if (!known) return "";
    if (readOnly(e)) return e.detail.isEmpty() ? readOnlyWord(e) : readOnlyWord(e) + "\n" + e.detail;
    if (e.login != null) return e.login.detail.isEmpty() ? "Signing in…" : e.login.detail;
    if (turnedOff(e)) return "Off";
    if (!e.detail.isEmpty()) return e.detail;
    switch (e.state.drawn()) {
      case OFF:
        String keys = needsLine(e);
        if (!keys.isEmpty()) return keys;
        return e.kind() == Extensions.AuthKind.NONE ? "Off" : "Not connected";
      case NEEDS_KEYS: return e.needs.isEmpty() ? "Needs a key" : needsLine(e);
      case NEEDS_SIGNIN: return "Sign in again";
      case CONNECTING: return "Connecting…";
      case CONNECTED: return "Connected";
      case RUNNING: return "Running now";
      case LATE: return "Late: its last run is overdue";
      case FAILED: return "Failed";
      default: return "Not available on this server";
    }
  }

  // ---------------------------------------------------------------- the sections' words

  /** A sign-in block's header, by its kind; "Or …" after the first. */
  public static String blockTitle (Extensions.Way w, boolean first) {
    return blockTitle(w, first, false);
  }

  /** [blockTitle]; when it is [signedIn] already ([addsAccount]), a token or form way adds another account. */
  public static String blockTitle (Extensions.Way w, boolean first, boolean signedIn) {
    String t;
    if (signedIn && (w.kind == Extensions.AuthKind.TOKEN || w.kind == Extensions.AuthKind.FORM)) {
      t = "Add another account";
      return first ? t : "Or " + t.substring(0, 1).toLowerCase(Locale.ROOT) + t.substring(1);
    }
    switch (w.kind) {
      case OAUTH2: t = w.ownerClient ? "Set up your own sign-in" : "Sign in in the browser"; break;
      case TOKEN: t = "Paste a token"; break;
      case FORM: t = "Your details"; break;
      // The way alone does not say whether a key is still needed, or how many are.
      case KEYS: t = "Set a key"; break;
      case DEVICE_LINK: t = "Link it as a device"; break;
      case EMBEDDED_WEB: t = "Sign in on the service's page"; break;
      default: t = "Another way to sign in"; break;
    }
    if (first || w.kind == Extensions.AuthKind.KEYS) return t;
    return "Or " + t.substring(0, 1).toLowerCase(Locale.ROOT) + t.substring(1);
  }

  /** A run's name by its role ("Copy", "Sync"); "Run" when it has no role this app knows (never its id). */
  public static String runTitle (Extensions.Run r) {
    if (r.role == null) return "Run";
    switch (r.role) {
      case COPY: return "Copy";
      case SYNC: return "Sync";
      case IMPORT: return "Import";
      case MEMORY: return "Into memory";
      case CHECK: return "Check";
      default: return r.id;
    }
  }

  /** The button that starts a run now ("Copy now"). */
  public static String nowLabel (Extensions.Run r) {
    if (r.role == null) return "Run now";
    switch (r.role) {
      case COPY: return "Copy now";
      case SYNC: return "Sync now";
      case IMPORT: return "Import now";
      case MEMORY: return "Add to memory now";
      case CHECK: return "Check now";
      default: return "Run now";
    }
  }

  /** The memory block's line: what is in memory, or what is fetched and ready. */
  public static String memoryLine (Extensions.Memory m) {
    // its copy in the state's shape: the same words as the source's own page (MemorySources.State)
    return MemoryPage.connectorValue(MemorySources.stateOf(m), null);
  }


  private static String count (long n, String what) {
    return java.text.NumberFormat.getIntegerInstance().format(n) + " " + what + (n == 1 ? "" : "s");
  }

  /**
   * The backup block, read-only in step 1: on or not, its schedule, the last backup (its own, else the server's), and
   * the places it goes. A place is listed only when that destination is set up: while every destination is off (step 1)
   * none is, even when the server's whole backup leaves the server (BackupSummary.offServer), so the block never lists a
   * place that is off next to "backed up".
   */
  public static final class BackupView {
    public final String state;
    /** null: no schedule to show. */
    public final String schedule;
    /** null: no backup yet. */
    public final Extensions.AtOk last;
    public final List<String> places;

    BackupView (String state, String schedule, Extensions.AtOk last, List<String> places) {
      this.state = state;
      this.schedule = schedule;
      this.last = last;
      this.places = places;
    }
  }

  public static BackupView backup (Extensions.Backup b, Extensions.BackupSummary summary, List<Extensions.Destination> all) {
    if (!b.on) return new BackupView("Not backed up: its backup is off", null, null, Collections.<String>emptyList());
    List<String> places = new ArrayList<>();
    if (all != null) for (String id : b.destinations) {
      for (Extensions.Destination d : all) if (d.id.equals(id) && setUp(d.state)) places.add(d.title.isEmpty() ? d.id : d.title);
    }
    String schedule = b.schedule == null || b.schedule.isEmpty() ? null : b.schedule.substring(0, 1).toUpperCase(Locale.ROOT) + b.schedule.substring(1);
    Extensions.AtOk last = b.last != null ? b.last : summary == null ? null : summary.last;
    return new BackupView("Backed up with everything else", schedule, last, Collections.unmodifiableList(places));
  }

  private static boolean setUp (Extensions.State s) {
    return s == Extensions.State.CONNECTED || s == Extensions.State.RUNNING || s == Extensions.State.LATE || s == Extensions.State.FAILED;
  }

  // ---------------------------------------------------------------- the embedded web sign-in

  /**
   * Where an embedded-web sign-in may go in the in-app view: https pages of its start page's host and that host's
   * subdomains, nothing else (no other site, no plain http).
   */
  public static boolean webPage (String url, String start) {
    String host = httpsHost(url), base = httpsHost(start);
    if (host == null || base == null) return false;
    return host.equals(base) || host.endsWith("." + base);
  }

  /** The https origin of [url] ("https://accounts.example.com"); null when it is not an https address. */
  public static String origin (String url) {
    String h = httpsHost(url);
    return h == null ? null : "https://" + h;
  }

  private static String httpsHost (String url) {
    if (url == null || !url.regionMatches(true, 0, "https://", 0, 8)) return null;
    String rest = url.substring(8);
    int end = rest.length();
    for (char ch : new char[] {'/', '?', '#', ':'}) {
      int i = rest.indexOf(ch);
      if (i >= 0 && i < end) end = i;
    }
    String host = rest.substring(0, end).toLowerCase(Locale.ROOT);
    if (host.isEmpty() || host.contains("@") || !host.matches("[a-z0-9.-]+") || host.startsWith(".") || host.endsWith(".")) return null;
    return host;
  }

  /** The value of the cookie [name] in a Cookie header ("a=1; b=2"); null when it is not there or empty. */
  public static String cookie (String cookies, String name) {
    if (cookies == null || name == null || name.isEmpty()) return null;
    for (String c : cookies.split(";")) {
      String t = c.trim();
      if (t.startsWith(name + "=")) {
        String v = t.substring(name.length() + 1);
        return v.isEmpty() ? null : v;
      }
    }
    return null;
  }
}

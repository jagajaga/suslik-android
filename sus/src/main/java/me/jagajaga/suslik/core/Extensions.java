/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The one extension standard's model (suslik docs/API.md "Extensions", spec sections 6 and 7): every service is an
 * extension drawn by one row and one sheet, chosen by its kinds (the sign-in kind, facets, state, run role), never by
 * its id. GET /api/v1/connect adds extensions[], accounts[], destinations[] and backup; an older server sends none of
 * them, and then [parse] answers null and the old connections/more fields are read (Connect).
 *
 * The kinds are the server's schema enums, shipped as resources connect/enums.json (a copy of the server's generated
 * connectors/enums.json, scripts/sync-catalog.sh) and decoded at class load: a value enums.json lists that has no
 * constant here, or one it does not list, reads as UNKNOWN (a state as unavailable). The catalogue the app ships
 * (connect/catalog.json, the server's connectors/catalog.json) is [bundled]: every extension off, for the first paint
 * before the server answers, also offline.
 */
public final class Extensions {
  /** The actions an extension offers (its actions[]); a run's action is "<role>-now". */
  public static final String SIGNIN = "signin", ON = "on", OFF = "off", NOW = "-now";

  // ---------------------------------------------------------------- the kinds (connectors/schema.json $defs)

  /** auth[].kind: how one signs in. The order is enums.json's. */
  public enum AuthKind {
    NONE("none"), KEYS("keys"), TOKEN("token"), FORM("form"), OAUTH2("oauth2"), DEVICE_LINK("device-link"), EMBEDDED_WEB("embedded-web"),
    UNKNOWN(null);
    /** The value on the wire; null for UNKNOWN. */
    public final String wire;

    AuthKind (String wire) {
      this.wire = wire;
    }

    public static AuthKind of (String wire) {
      return decode(Enums.AUTH_KIND, wire, UNKNOWN);
    }
  }

  /** facets[]: what an extension has. */
  public enum Facet {
    FETCH("fetch"), ADAPTER("adapter"), RUNS("runs"), SERVICE("service"), TOOLS("tools"), UPLOAD("upload"), MEMORY("memory"), BACKUP("backup"),
    CHANNEL("channel"), SKILL("skill"), NETWORK("network"), DESTINATION("destination"), ADDON("addon"),
    UNKNOWN(null);
    public final String wire;

    Facet (String wire) {
      this.wire = wire;
    }

    public static Facet of (String wire) {
      return decode(Enums.FACET, wire, UNKNOWN);
    }
  }

  /** state: where an extension (an account, a destination) stands. */
  public enum State {
    OFF("off"), NEEDS_KEYS("needs_keys"), NEEDS_SIGNIN("needs_signin"), CONNECTING("connecting"), CONNECTED("connected"), RUNNING("running"),
    LATE("late"), FAILED("failed"), UNAVAILABLE("unavailable"),
    UNKNOWN(null);
    public final String wire;

    State (String wire) {
      this.wire = wire;
    }

    public static State of (String wire) {
      return decode(Enums.STATE, wire, UNKNOWN);
    }

    /** The state the row draws: one the app does not know is drawn as unavailable. */
    public State drawn () {
      return this == UNKNOWN ? UNAVAILABLE : this;
    }
  }

  /** runs[].role: what a run does. */
  public enum Role {
    SIGNIN("signin"), COPY("copy"), SYNC("sync"), IMPORT("import"), MEMORY("memory"), CHECK("check"),
    UNKNOWN(null);
    public final String wire;

    Role (String wire) {
      this.wire = wire;
    }

    public static Role of (String wire) {
      return decode(Enums.ROLE, wire, UNKNOWN);
    }
  }

  /**
   * signin.login.state: open_url (open [Login#url]), input (send [Login#fields], or a device-link's one [Login#input]),
   * qr (draw [Login#qr], offer [Login#link]), done (signed in: the extension's own view says as whom).
   */
  public enum LoginState {
    OPEN_URL("open_url"), INPUT("input"), QR("qr"), DONE("done"), UNKNOWN(null);
    public final String wire;

    LoginState (String wire) {
      this.wire = wire;
    }

    public static LoginState of (String wire) {
      for (LoginState s : values()) if (s.wire != null && s.wire.equals(wire)) return s;
      return UNKNOWN;
    }
  }

  /** The schema's enums as this app ships them (connect/enums.json), wire value → constant; read once. */
  static final class Enums {
    static final JSONObject JSON = read("/connect/enums.json");
    static final Map<String, AuthKind> AUTH_KIND = table(JSON, "authKind", AuthKind.values());
    static final Map<String, Facet> FACET = table(JSON, "facet", Facet.values());
    static final Map<String, State> STATE = table(JSON, "state", State.values());
    static final Map<String, Role> ROLE = table(JSON, "role", Role.values());

    private Enums () { }

    /** Each value enums.json lists, to its constant here (UNKNOWN when there is none); without the file, the constants. */
    private static <E extends Enum<E>> Map<String, E> table (JSONObject json, String name, E[] values) {
      Map<String, E> out = new HashMap<>();
      E unknown = null;
      for (E v : values) if (wire(v) == null) unknown = v;
      JSONArray listed = json == null ? null : json.optJSONArray(name);
      if (listed == null) {
        for (E v : values) if (wire(v) != null) out.put(wire(v), v);
        return Collections.unmodifiableMap(out);
      }
      for (int i = 0; i < listed.length(); i++) {
        String w = listed.optString(i, "");
        E found = unknown;
        for (E v : values) if (w.equals(wire(v))) found = v;
        if (!w.isEmpty()) out.put(w, found);
      }
      return Collections.unmodifiableMap(out);
    }

    private static String wire (Enum<?> v) {
      if (v instanceof AuthKind) return ((AuthKind) v).wire;
      if (v instanceof Facet) return ((Facet) v).wire;
      if (v instanceof State) return ((State) v).wire;
      return ((Role) v).wire;
    }
  }

  private static <E> E decode (Map<String, E> table, String wire, E unknown) {
    E e = wire == null ? null : table.get(wire);
    return e == null ? unknown : e;
  }

  // ---------------------------------------------------------------- the parts of an extension

  /** A key it still needs ("Needs: …" rows that open Secrets): the variable is for the link only, the label is shown. */
  public static final class Need {
    public final String key, label;

    Need (String key, String label) {
      this.key = key;
      this.label = label;
    }
  }

  /** One thing a device-link sign-in asks for after the code (a two-step password): a name, its label, whether secret. */
  public static final class Input {
    public final String name, label;
    public final boolean secret;

    Input (String name, String label, boolean secret) {
      this.name = name;
      this.label = label;
      this.secret = secret;
    }
  }

  /** What a setup check without its own label is drawn as: its name is the server's, never shown. */
  public static final String CHECK_LABEL = "Setup check";

  /** An owner client's setup check: [name] for POST …/signin/setup/:name, [label] what the sheet shows (never the name). */
  public static final class Check {
    public final String name, label;

    Check (String name, String label) {
      this.name = name;
      this.label = label;
    }
  }

  /** A page that helps set an extension up (link {title, url}), https only. */
  public static final class Link {
    public final String title, url;

    Link (String title, String url) {
      this.title = title;
      this.url = url;
    }
  }

  /**
   * One way to sign in, drawn by its kind's block; [wire] is the kind as sent (for an UNKNOWN one). The optional parts
   * come only on their kind and are empty (false, "") otherwise: keys a keys way's key names; ownerClient and checks an
   * oauth2 way with the owner's own client (the guided setup) and its setup checks; catches an oauth2 way with the copying
   * tool's own client (Dropbox), whose answer comes to this phone as a backup copy's does ([CopyCatch]); inputs what a device-link asks;
   * url (https only) and cookie an embedded-web way's page and the cookie it waits for.
   */
  public static final class Way {
    public final AuthKind kind;
    public final String wire, label;
    public final List<String> steps;
    public final List<Connect.Field> fields;
    public final List<String> keys;
    public final List<Check> checks;
    public final boolean ownerClient, catches;
    public final List<Input> inputs;
    public final String url, cookie;

    Way (AuthKind kind, String wire, String label, List<String> steps, List<Connect.Field> fields, List<String> keys, String client,
         List<Check> checks, List<Input> inputs, String url, String cookie) {
      this.url = url;
      this.cookie = cookie;
      this.kind = kind;
      this.wire = wire;
      this.label = label;
      this.steps = steps;
      this.fields = fields;
      this.keys = keys;
      this.ownerClient = "owner".equals(client);
      this.catches = "rclone".equals(client);
      this.checks = checks;
      this.inputs = inputs;
    }

    /** Its setup checks' names, in order. */
    public List<String> checkNames () {
      List<String> out = new ArrayList<>();
      for (Check c : checks) out.add(c.name);
      return out;
    }
  }

  /** The sign-in running now (signin.login). Its address and link are secrets: never logged, never kept on the phone. */
  public static final class Login {
    public final AuthKind kind;
    public final LoginState state;
    public final String detail;
    public final List<Connect.Field> fields;
    /** open_url: the page to open, https only ("" otherwise). */
    public final String url;
    /** qr: the modules row by row (null when none, or not a real code: square, 21 to 177). */
    public final boolean[][] qr;
    /**
     * qr: the code's text, a link with a scheme (another app's, as tg://…), "" when none or malformed. Only checked
     * for its form here: the UI must not open it blindly (show it, copy it, or hand it to the one app it is for).
     */
    public final String link;
    /** input, device-link: the one thing it asks for; null otherwise. */
    public final Input input;
    /** When the code stops working (unix seconds); 0 when not said. */
    public final long expires;

    Login (AuthKind kind, LoginState state, String detail, List<Connect.Field> fields, String url, boolean[][] qr, String link, Input input, long expires) {
      this.kind = kind;
      this.state = state;
      this.detail = detail;
      this.fields = fields;
      this.url = url;
      this.qr = qr;
      this.link = link;
      this.input = input;
      this.expires = expires;
    }
  }

  /** What it is signed in as (accounts[]): DELETE …/accounts/:label removes one. */
  public static final class Signed {
    public final String label, name;

    Signed (String label, String name) {
      this.label = label;
      this.name = name;
    }
  }

  /** "What Suslik keeps" (stores[]): what, never where; sealed: encrypted at rest. */
  public static final class Store {
    public final String what;
    public final boolean sealed;

    Store (String what, boolean sealed) {
      this.what = what;
      this.sealed = sealed;
    }
  }

  /** When something ran (unix seconds) and whether it worked. */
  public static final class AtOk {
    public final long at;
    public final boolean ok;
    /** Why it failed, in the server's words; "" when it does not say (servers before lastRun.reason). */
    public final String reason;
    /** How it ended: done, partial, skipped or failed (from ok alone on an older server). */
    public final RunEnd end;

    AtOk (long at, boolean ok) {
      this(at, ok, "");
    }

    AtOk (long at, boolean ok, String reason) {
      this(at, ok, reason, null);
    }

    AtOk (long at, boolean ok, String reason, RunEnd end) {
      this.at = at;
      this.ok = ok;
      this.reason = reason == null ? "" : reason;
      this.end = end != null ? end : new RunEnd(ok ? RunEnd.State.DONE : RunEnd.State.FAILED, this.reason, -1, "");
    }
  }

  /** One of its runs: the last (null: never ran) and the next start (unix seconds; 0: not known). */
  public static final class Run {
    public final String id;
    /** null: the run has no role. */
    public final Role role;
    public final AtOk last;
    public final long next;

    Run (String id, Role role, AtOk last, long next) {
      this.id = id;
      this.role = role;
      this.last = last;
      this.next = next;
    }

    /** Its action in actions[] ("copy-now"); null without a role. */
    public String action () {
      return role == null || role.wire == null ? null : role.wire + NOW;
    }
  }

  /** Its memory: on, the episodes in memory, and what is fetched and ready to import. */
  public static final class Memory {
    public final String source;
    public final boolean on;
    public final long episodes, ready;

    Memory (String source, boolean on, long episodes, long ready) {
      this.source = source;
      this.on = on;
      this.episodes = episodes;
      this.ready = ready;
    }
  }

  /** Its backup: on, the schedule (null: none), the last run, and where the copies go (destination ids). */
  public static final class Backup {
    public final boolean on;
    public final String schedule;
    public final AtOk last;
    public final List<String> destinations;

    Backup (boolean on, String schedule, AtOk last, List<String> destinations) {
      this.on = on;
      this.schedule = schedule;
      this.last = last;
      this.destinations = destinations;
    }
  }

  /** A setting it declares (settings[]): drawn as a field row of its type (text, digits, number, switch, choice, accounts, email). */
  public static final class Setting {
    public final String key, label, type, value;

    Setting (String key, String label, String type, String value) {
      this.key = key;
      this.label = label;
      this.type = type;
      this.value = value;
    }
  }

  /** One extension, as GET /api/v1/connect and GET …/ext/:id answer it. */
  public static final class Extension {
    public final String id, title, blurb;
    /** Its Material icon's name; null when it has none. */
    public final String iconMaterial;
    /** "builtin" or "custom" (his own). */
    public final String source;
    /** The Account whose sign-in it uses (accounts[] at the top); null when its own. */
    public final String account;
    /** Its place among the others (the server's lists are in order already); null when it has none. */
    public final Integer order;
    public final List<Facet> facets;
    public final State state;
    public final String detail;
    /** Usable: switched on, signed in, or its keys set. */
    public final boolean on;
    public final List<Need> needs;
    public final List<Way> ways;
    public final Login login;
    public final List<Signed> accounts;
    public final List<Store> stores;
    public final List<Run> runs;
    public final Memory memory;
    public final Backup backup;
    public final List<Setting> settings;
    public final List<String> actions;
    /** GET …/ext/:id only: the server's plain-language summary; null otherwise. */
    public final Connect.Summary summary;
    /** One line: what it can read or do; "" when its description has none. */
    public final String reads;
    /** A page that helps set it up (https only); null when it has none. */
    public final Link link;

    Extension (String id, String title, String blurb, String iconMaterial, String source, String account, Integer order, List<Facet> facets,
               State state, String detail, boolean on, List<Need> needs, List<Way> ways, Login login, List<Signed> accounts, List<Store> stores,
               List<Run> runs, Memory memory, Backup backup, List<Setting> settings, List<String> actions, Connect.Summary summary, String reads, Link link) {
      this.reads = reads;
      this.link = link;
      this.id = id;
      this.title = title;
      this.blurb = blurb;
      this.iconMaterial = iconMaterial;
      this.source = source;
      this.account = account;
      this.order = order;
      this.facets = facets;
      this.state = state;
      this.detail = detail;
      this.on = on;
      this.needs = needs;
      this.ways = ways;
      this.login = login;
      this.accounts = accounts;
      this.stores = stores;
      this.runs = runs;
      this.memory = memory;
      this.backup = backup;
      this.settings = settings;
      this.actions = actions;
      this.summary = summary;
    }

    /** One of his own, not the catalog's. */
    public boolean isCustom () {
      return "custom".equals(source);
    }

    public boolean has (Facet f) {
      return facets.contains(f);
    }

    /** The server offers [action] ([SIGNIN], [ON], [OFF], "<role>-now"); the sheet shows nothing it does not offer. */
    public boolean offers (String action) {
      return actions.contains(action);
    }

    /** The runs it may start now ("Copy now"), in its order: those whose action the server offers. */
    public List<Run> runsNow () {
      List<Run> out = new ArrayList<>();
      for (Run r : runs) if (r.role != Role.SIGNIN && r.action() != null && offers(r.action())) out.add(r);
      return out;
    }

    /**
     * Its sign-in kind: the first of its ways whose kind this app knows (a keys extension has a keys way). Without
     * ways, none when the server switches it ([ON]/[OFF]: the server sends no way for a keyless one); otherwise, or when
     * no way's kind is known, UNKNOWN (drawn as unavailable). Never keys by default.
     */
    public AuthKind kind () {
      for (Way w : ways) if (w.kind != AuthKind.UNKNOWN) return w.kind;
      if (ways.isEmpty() && (offers(ON) || offers(OFF))) return AuthKind.NONE;
      return AuthKind.UNKNOWN;
    }

    /** A way of [kind]; null when it has none. */
    public Way way (AuthKind kind) {
      for (Way w : ways) if (w.kind == kind) return w;
      return null;
    }
  }

  /** A shared sign-in (accounts[] at the top, e.g. one account several extensions use); [labels] are its accounts. */
  public static final class Account {
    public final String id, title;
    public final State state;
    public final List<String> labels, extensions;

    Account (String id, String title, State state, List<String> labels, List<String> extensions) {
      this.id = id;
      this.title = title;
      this.state = state;
      this.labels = labels;
      this.extensions = extensions;
    }
  }

  /** Where backups go (destinations[]); every one off until backups are extensions (step 2). */
  public static final class Destination {
    public final String id, title, blurb;
    public final String iconMaterial;
    public final State state;

    Destination (String id, String title, String blurb, String iconMaterial, State state) {
      this.id = id;
      this.title = title;
      this.blurb = blurb;
      this.iconMaterial = iconMaterial;
      this.state = state;
    }
  }

  /** The Backups page's summary (backup at the top). */
  /**
   * GET /api/v1/connect's backup summary (docs/API.md BackupSummary): what Settings ▸ Backups shows (BackupPage). An
   * older server sends fewer fields: what it leaves out reads as "not offered" or "can't tell", never as fine.
   */
  public static final class BackupSummary {
    public final boolean keyExported, offServer;
    public final AtOk last;
    /** last's result: "ok", "partial" (no fresh graph snapshot: the graph was busy) or "failed"; "" with no last. */
    public final String lastResult;
    /** null: no problem; else not_set_up, failed, restore_failed, not_verified, out_of_date or unknown. */
    public final String problem;
    /** The newest snapshot a restore test proved: when (0: none) and the snapshot's own time ("" when not said). */
    public final long verifiedAt;
    public final String verifiedSnapshotAt;
    /** The last restore test: null when none is recorded. */
    public final Restore restore;
    /** The second copy: null when none is set up. */
    public final Mirror mirror;
    /** Since when a backup runs (seconds; 0: not known); -1: none runs. */
    public final long runningSince;
    public final boolean canBackUpNow;
    /** When Back up now may start again (seconds); 0: it may now. */
    public final long backUpNowAfter;
    public final boolean canConfirmKey;
    /** Why the key can't be shown: no_key, unreadable or not_text; "" when the server says nothing. */
    public final String keyProblem;
    public final boolean keyConfirmed;
    public final long keyConfirmedAt;
    /** The server says where backups go (a newer server): the page shows the row, [destination] null meaning nowhere yet. */
    public final boolean destinationSaid;
    /** Where backups go; null when nowhere (or when not said, see [destinationSaid]). */
    public final Destination destination;
    /** The server takes the signed change backup.destination (BackupDestination). */
    public final boolean canChangeDestination;

    /**
     * Where backups go: kind s3 (provider, host, bucket), storagebox (a Hetzner Storage Box the setup page made: host),
     * disk (this server's own disk) or remote (set up by hand).
     */
    public static final class Destination {
      public final String kind;
      /** s3 only: hetzner, digitalocean, aws or other (any other name reads as other); "" for the other kinds. */
      public final String provider;
      /** A bare host name (s3, storagebox) and a bucket name (s3); "" when the server sent something else. */
      public final String host, bucket;
      /** remote only: what the server calls the place ("Dropbox"), one line of at most 80 characters; "" when not said. */
      public final String label;

      public Destination (String kind, String provider, String host, String bucket) {
        this(kind, provider, host, bucket, "");
      }

      public Destination (String kind, String provider, String host, String bucket, String label) {
        this.label = label;
        this.kind = kind;
        this.provider = provider;
        this.host = host;
        this.bucket = bucket;
      }

      static final List<String> KINDS = java.util.Arrays.asList("s3", "storagebox", "disk", "remote");
      static final List<String> PROVIDERS = java.util.Arrays.asList("hetzner", "digitalocean", "aws", "other");

      /** A remote's label as the row may show it: trimmed, one line, at most 80 characters; "" otherwise (the fallback words). */
      static String label (JSONObject d) {
        String l = d.isNull("label") ? "" : d.optString("label", "").trim();
        if (l.isEmpty() || l.codePointCount(0, l.length()) > 80) return "";
        for (int i = 0; i < l.length(); i++) if (Character.isISOControl(l.charAt(i))) return "";
        return l;
      }

      /** Reads it; null for a kind this app does not know (no row rather than a wrong one). */
      static Destination of (JSONObject d) {
        if (d == null || !KINDS.contains(d.optString("kind"))) return null;
        String kind = d.optString("kind");
        String host = d.optString("host", "");
        if ("storagebox".equals(kind)) return new Destination(kind, "", host.matches("[a-z0-9.-]{1,253}") ? host : "", "");
        if ("remote".equals(kind)) return new Destination(kind, "", "", "", label(d));
        if (!"s3".equals(kind)) return new Destination(kind, "", "", "");
        String p = d.optString("provider");
        String bucket = d.optString("bucket", "");
        // never a URL with credentials or a path: only what a host or a bucket name can be is shown
        return new Destination(kind, PROVIDERS.contains(p) ? p : "other", host.matches("[a-z0-9.-]{1,253}") ? host : "",
          bucket.matches("[a-z0-9.-]{1,63}") ? bucket : "");
      }
    }
    /** The copies of the backup, his own add-ons (BackupCopies); empty from an older server or the old layout. */
    public List<BackupCopies.Copy> copies = Collections.emptyList();
    /** The server sends `copies` (a server that knows them): the old second copy's row is left out when it has none. */
    public boolean knowsCopies;
    public boolean canAddCopy;
    /** The places a copy may go, "Add a copy"'s choices. */
    public List<BackupCopies.Kind> copyKinds = Collections.emptyList();

    public static final class Restore {
      /** 0: a failed test with no time. */
      public final long at;
      public final boolean ok;

      public Restore (long at, boolean ok) {
        this.at = at;
        this.ok = ok;
      }
    }

    public static final class Mirror {
      /** "" (no run checked it yet), ok, new, refused or unchecked. */
      public final String state;
      public final long lastOk;
      public final boolean lastFailed;

      public Mirror (String state, long lastOk, boolean lastFailed) {
        this.state = state;
        this.lastOk = lastOk;
        this.lastFailed = lastFailed;
      }
    }

    public BackupSummary (boolean keyExported, boolean offServer, AtOk last, String lastResult, String problem, long verifiedAt, String verifiedSnapshotAt,
                          Restore restore, Mirror mirror, long runningSince, boolean canBackUpNow, long backUpNowAfter, boolean canConfirmKey,
                          String keyProblem, boolean keyConfirmed, long keyConfirmedAt, boolean destinationSaid, Destination destination,
                          boolean canChangeDestination) {
      this.destinationSaid = destinationSaid;
      this.destination = destination;
      this.canChangeDestination = canChangeDestination;
      this.keyExported = keyExported;
      this.offServer = offServer;
      this.last = last;
      this.lastResult = lastResult;
      this.problem = problem;
      this.verifiedAt = verifiedAt;
      this.verifiedSnapshotAt = verifiedSnapshotAt;
      this.restore = restore;
      this.mirror = mirror;
      this.runningSince = runningSince;
      this.canBackUpNow = canBackUpNow;
      this.backUpNowAfter = backUpNowAfter;
      this.canConfirmKey = canConfirmKey;
      this.keyProblem = keyProblem;
      this.keyConfirmed = keyConfirmed;
      this.keyConfirmedAt = keyConfirmedAt;
    }

    private static final List<String> PROBLEMS = java.util.Arrays.asList("not_set_up", "failed", "restore_failed", "not_verified", "out_of_date", "unknown");
    private static final List<String> MIRROR_STATES = java.util.Arrays.asList("ok", "new", "refused", "unchecked");
    private static final List<String> KEY_PROBLEMS = java.util.Arrays.asList("no_key", "unreadable", "not_text");

    /** Reads it; a field it does not know reads as the safe side ("unknown" problem, nothing offered). */
    private static BackupSummary summary (JSONObject b) {
      if (b == null) return null;
      AtOk last = atOk(b.optJSONObject("last"));
      String result = "";
      if (last != null) {
        String r = b.optJSONObject("last").optString("result", "");
        result = "ok".equals(r) || "partial".equals(r) || "failed".equals(r) ? r : last.ok ? "ok" : "failed";
      }
      // an older server says nothing: "unknown", never "no problem"
      String problem = !b.has("problem") ? "unknown" : b.isNull("problem") ? null
        : PROBLEMS.contains(b.optString("problem")) ? b.optString("problem") : "unknown";
      JSONObject v = b.optJSONObject("verified");
      JSONObject r = b.optJSONObject("restore");
      JSONObject m = b.optJSONObject("mirror");
      JSONObject run = b.optJSONObject("running");
      Destination dest = b.isNull("destination") ? null : Destination.of(b.optJSONObject("destination"));
      return new BackupSummary(b.optBoolean("keyExported", false), b.optBoolean("offServer", false), last, result, problem,
        v == null ? 0 : v.optLong("at", 0), v == null || v.isNull("snapshotAt") ? "" : v.optString("snapshotAt", ""),
        r == null ? null : new Restore(r.isNull("at") ? 0 : r.optLong("at", 0), r.optBoolean("ok", false)),
        m == null ? null : new Mirror(MIRROR_STATES.contains(m.optString("state")) ? m.optString("state") : "", m.isNull("lastOk") ? 0 : m.optLong("lastOk", 0), m.optBoolean("lastFailed", false)),
        run == null ? -1 : run.isNull("since") ? 0 : Math.max(0, run.optLong("since", 0)),
        b.optBoolean("canBackUpNow", false), b.isNull("backUpNowAfter") ? 0 : b.optLong("backUpNowAfter", 0),
        b.optBoolean("canConfirmKey", false), KEY_PROBLEMS.contains(b.optString("keyProblem")) ? b.optString("keyProblem") : "",
        b.optBoolean("keyConfirmed", false), b.isNull("keyConfirmedAt") ? 0 : b.optLong("keyConfirmedAt", 0),
        // an older server sends neither: no row, no button; null is "nowhere yet", a kind this app does not know no row
        b.has("destination") && (b.isNull("destination") || dest != null), dest, b.optBoolean("canChangeDestination", false));
    }

    /** Reads it with its copies (BackupCopies). */
    public static BackupSummary of (JSONObject b) {
      BackupSummary out = summary(b);
      if (out == null) return null;
      out.knowsCopies = b.optJSONArray("copies") != null;
      out.copies = BackupCopies.copies(b.optJSONArray("copies"));
      out.canAddCopy = b.optBoolean("canAddCopy", false);
      out.copyKinds = BackupCopies.kinds(b.optJSONArray("copyKinds"));
      return out;
    }
  }

  // ---------------------------------------------------------------- the whole answer

  public final List<Extension> extensions;
  public final List<Account> accounts;
  public final List<Destination> destinations;
  /** null when the answer has none (the bundled catalogue). */
  public final BackupSummary backup;
  /** The bundled catalogue: the server has not said where anything stands yet. */
  public final boolean bundled;

  Extensions (List<Extension> extensions, List<Account> accounts, List<Destination> destinations, BackupSummary backup, boolean bundled) {
    this.extensions = Collections.unmodifiableList(extensions);
    this.accounts = Collections.unmodifiableList(accounts);
    this.destinations = Collections.unmodifiableList(destinations);
    this.backup = backup;
    this.bundled = bundled;
  }

  public Extension get (String id) {
    for (Extension e : extensions) if (e.id.equals(id)) return e;
    return null;
  }

  /** Something is moving (a switch, a sign-in): poll every 1–2 s. */
  public boolean isMoving () {
    for (Extension e : extensions) if (e.state == State.CONNECTING || e.login != null) return true;
    return false;
  }

  /** GET /api/v1/connect's extension fields; null when it has no extensions[] (an older server: use the old fields). */
  public static Extensions parse (JSONObject answer) {
    return parse(answer, false);
  }

  /** The catalogue the app ships (connect/catalog.json), every extension off; null if the file is missing or broken. */
  public static Extensions bundled () {
    return parse(read("/connect/catalog.json"), true);
  }

  private static Extensions parse (JSONObject j, boolean bundled) {
    JSONArray a = j == null ? null : j.optJSONArray("extensions");
    if (a == null) return null;
    List<Extension> list = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      Extension e = extension(a.optJSONObject(i));
      if (e != null) list.add(e);
    }
    List<Account> accounts = new ArrayList<>();
    JSONArray ac = j.optJSONArray("accounts");
    if (ac != null) for (int i = 0; i < ac.length(); i++) {
      JSONObject o = ac.optJSONObject(i);
      if (o == null || str(o, "id").isEmpty()) continue;
      List<String> labels = new ArrayList<>();
      JSONArray la = o.optJSONArray("accounts");
      if (la != null) for (int k = 0; k < la.length(); k++) {
        JSONObject l = la.optJSONObject(k);
        if (l != null && !str(l, "label").isEmpty()) labels.add(str(l, "label"));
      }
      accounts.add(new Account(str(o, "id"), title(o), State.of(str(o, "state")), labels, strings(o.optJSONArray("extensions"))));
    }
    List<Destination> destinations = new ArrayList<>();
    JSONArray d = j.optJSONArray("destinations");
    if (d != null) for (int i = 0; i < d.length(); i++) {
      JSONObject o = d.optJSONObject(i);
      if (o == null || str(o, "id").isEmpty()) continue;
      destinations.add(new Destination(str(o, "id"), title(o), str(o, "blurb"), icon(o), State.of(str(o, "state"))));
    }
    JSONObject b = j.optJSONObject("backup");
    BackupSummary backup = BackupSummary.of(b);
    return new Extensions(list, accounts, destinations, backup, bundled);
  }

  /** One Extension (also GET/PUT …/ext/:id and the sign-in routes' answers); null without an id. */
  public static Extension extension (JSONObject j) {
    if (j == null || str(j, "id").isEmpty()) return null;
    List<Facet> facets = new ArrayList<>();
    JSONArray fa = j.optJSONArray("facets");
    if (fa != null) for (int i = 0; i < fa.length(); i++) facets.add(Facet.of(fa.optString(i, "")));
    List<Need> needs = new ArrayList<>();
    JSONArray na = j.optJSONArray("needs");
    if (na != null) for (int i = 0; i < na.length(); i++) {
      JSONObject o = na.optJSONObject(i);
      if (o != null && !str(o, "key").isEmpty()) needs.add(new Need(str(o, "key"), str(o, "label")));
    }
    JSONObject signin = j.optJSONObject("signin");
    List<Way> ways = new ArrayList<>();
    JSONArray wa = signin == null ? null : signin.optJSONArray("ways");
    if (wa != null) for (int i = 0; i < wa.length(); i++) {
      JSONObject o = wa.optJSONObject(i);
      if (o == null) continue;
      List<Input> inputs = new ArrayList<>();
      JSONArray ia = o.optJSONArray("inputs");
      if (ia != null) for (int k = 0; k < ia.length(); k++) {
        Input in = input(ia.optJSONObject(k));
        if (in != null) inputs.add(in);
      }
      List<Check> checks = new ArrayList<>();
      JSONArray ca = o.optJSONArray("checks");
      if (ca != null) for (int k = 0; k < ca.length(); k++) {
        // {name, label}; a bare name (an older server's) or a missing label is drawn as CHECK_LABEL, never by its name
        JSONObject co = ca.optJSONObject(k);
        String name = co != null ? str(co, "name") : ca.optString(k, "");
        if (name.isEmpty()) continue;
        String label = co != null ? str(co, "label") : "";
        checks.add(new Check(name, label.isEmpty() ? CHECK_LABEL : label));
      }
      String cookie = str(o, "cookie");
      ways.add(new Way(AuthKind.of(str(o, "kind")), str(o, "kind"), str(o, "label"), strings(o.optJSONArray("steps")), fields(o.optJSONArray("fields")),
        strings(o.optJSONArray("keys")), str(o, "client"), checks, inputs, Secrets.openable(str(o, "url")) ? str(o, "url") : "",
        COOKIE.matcher(cookie).matches() ? cookie : ""));
    }
    List<Signed> accounts = new ArrayList<>();
    JSONArray aa = j.optJSONArray("accounts");
    if (aa != null) for (int i = 0; i < aa.length(); i++) {
      JSONObject o = aa.optJSONObject(i);
      if (o != null) accounts.add(new Signed(str(o, "label"), str(o, "name")));
    }
    List<Store> stores = new ArrayList<>();
    JSONArray sa = j.optJSONArray("stores");
    if (sa != null) for (int i = 0; i < sa.length(); i++) {
      JSONObject o = sa.optJSONObject(i);
      if (o != null) stores.add(new Store(str(o, "what"), o.optBoolean("sealed", false)));
    }
    List<Run> runs = new ArrayList<>();
    JSONArray ra = j.optJSONArray("runs");
    if (ra != null) for (int i = 0; i < ra.length(); i++) {
      JSONObject o = ra.optJSONObject(i);
      if (o == null || str(o, "id").isEmpty()) continue;
      runs.add(new Run(str(o, "id"), o.isNull("role") ? null : Role.of(str(o, "role")), atOk(o.optJSONObject("lastRun")), o.optLong("next", 0)));
    }
    JSONObject m = j.optJSONObject("memory");
    Memory memory = m == null ? null : new Memory(str(m, "source"), m.optBoolean("on", false), Math.max(0, m.optLong("episodes", 0)), Math.max(0, m.optLong("ready", 0)));
    JSONObject b = j.optJSONObject("backup");
    Backup backup = b == null ? null : new Backup(b.optBoolean("on", false), b.isNull("schedule") ? null : str(b, "schedule"), atOk(b.optJSONObject("last")),
      strings(b.optJSONArray("destinations")));
    List<Setting> settings = new ArrayList<>();
    JSONArray st = j.optJSONArray("settings");
    if (st != null) for (int i = 0; i < st.length(); i++) {
      JSONObject o = st.optJSONObject(i);
      if (o != null && !str(o, "key").isEmpty()) settings.add(new Setting(str(o, "key"), str(o, "label"), str(o, "type"), str(o, "value")));
    }
    Integer order = j.isNull("order") || !(j.opt("order") instanceof Number) ? null : j.optInt("order");
    JSONObject summary = j.optJSONObject("summary");
    return new Extension(str(j, "id"), title(j), str(j, "blurb"), icon(j), "custom".equals(str(j, "source")) ? "custom" : "builtin",
      str(j, "account").isEmpty() ? null : str(j, "account"), order, facets, State.of(str(j, "state")), str(j, "detail"), j.optBoolean("on", false),
      needs, ways, login(signin == null ? null : signin.optJSONObject("login")), accounts, stores, runs, memory, backup, settings,
      strings(j.optJSONArray("actions")), summary == null ? null : Connect.summary(summary), str(j, "reads"), link(j.optJSONObject("link")));
  }

  /** link {title, url}: kept only when the address is https; null otherwise. */
  private static Link link (JSONObject j) {
    if (j == null || !Secrets.openable(str(j, "url"))) return null;
    return new Link(str(j, "title"), str(j, "url"));
  }

  /** signin.login; null when none runs. */
  static Login login (JSONObject j) {
    if (j == null) return null;
    String url = str(j, "url"), link = str(j, "link");
    // the code as {qr: {size, rows}}; a bare rows (and size) beside it is read too
    JSONObject q = j.optJSONObject("qr");
    JSONArray rows = q != null ? q.optJSONArray("rows") : j.optJSONArray("rows");
    int size = q != null ? q.optInt("size", 0) : j.optInt("size", rows == null ? 0 : rows.length());
    return new Login(AuthKind.of(str(j, "kind")), LoginState.of(str(j, "state")), str(j, "detail"), fields(j.optJSONArray("fields")),
      Secrets.openable(url) ? url : "", rows == null ? null : Connect.qr(size, rows), LINK.matcher(link).matches() ? link : "",
      input(j.optJSONObject("input")), Math.max(0, j.optLong("expires", 0)));
  }

  /** A cookie name, as the schema allows one. */
  private static final java.util.regex.Pattern COOKIE = java.util.regex.Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

  /** A link with a scheme and nothing unprintable in it: no whitespace, control or format character. */
  private static final java.util.regex.Pattern LINK = java.util.regex.Pattern.compile("^[a-z][a-z0-9+.-]{0,31}://[^\\s\\p{Cc}\\p{Cf}\\p{Z}]{1,2048}$");

  /** {name, label, secret}; null without a name. */
  private static Input input (JSONObject j) {
    if (j == null || str(j, "name").isEmpty()) return null;
    return new Input(str(j, "name"), str(j, "label").isEmpty() ? str(j, "name") : str(j, "label"), j.optBoolean("secret", false));
  }

  // ---------------------------------------------------------------- reading

  private static String str (JSONObject j, String key) {
    if (j == null || j.isNull(key)) return "";
    return j.optString(key, "");
  }

  private static String title (JSONObject j) {
    return str(j, "title").isEmpty() ? str(j, "id") : str(j, "title");
  }

  private static String icon (JSONObject j) {
    JSONObject i = j.optJSONObject("icon");
    String m = i == null ? "" : str(i, "material");
    return m.isEmpty() ? null : m;
  }

  private static AtOk atOk (JSONObject j) {
    if (j == null || !j.has("at")) return null;
    boolean ok = j.optBoolean("ok", false);
    return new AtOk(j.optLong("at", 0), ok, j.isNull("reason") ? "" : j.optString("reason", ""), RunEnd.of(j, ok));
  }

  private static List<String> strings (JSONArray a) {
    List<String> out = new ArrayList<>();
    if (a != null) for (int i = 0; i < a.length(); i++) {
      String s = a.optString(i, "");
      if (!s.isEmpty()) out.add(s);
    }
    return out;
  }

  private static List<Connect.Field> fields (JSONArray a) {
    List<Connect.Field> out = new ArrayList<>();
    if (a != null) for (int i = 0; i < a.length(); i++) {
      Connect.Field f = Connect.field(a.optJSONObject(i));
      if (f != null) out.add(f);
    }
    return out;
  }

  static JSONObject read (String resource) {
    try (InputStream in = Extensions.class.getResourceAsStream(resource)) {
      if (in == null) return null;
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
      return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
    } catch (Exception e) { // a broken file; org.json's JSONException is checked on Android
      return null;
    }
  }
}

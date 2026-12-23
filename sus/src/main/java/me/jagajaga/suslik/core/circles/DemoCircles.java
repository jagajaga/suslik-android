/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.SusException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * The offline demo's front desk (suslik docs/API.md "Circles: asks, approval, circles, askers"): every owner route,
 * shaped and worded as desk-core answers, over invented people only, with real signatures throughout. It holds its own
 * invented component keys (desk-core, desk-gate, the day signer, desk-llm-proxy, draft-check), the invented passkeys of
 * its askers, and the demo device's approver key, so the app verifies the demo's cards, records and receipts exactly as
 * a real server's. It verifies every signed write the app sends against its chains (a forged, stale or replayed one is
 * refused) and appends the records, like desk-core. The captures pick a state by link
 * (suslik://settings/demo-circles-&lt;state&gt;): ready, enrol, forged, empty, off. The app keeps the world in a file
 * ({@link #setStorage}): what was signed is still there after a restart, as on a server.
 */
public final class DemoCircles {
  private DemoCircles () { }

  public static final String HOST = "ask.alex-demo.example";
  public static final String OWNER = "Alex";

  private static boolean enabled = true;
  private static String state = "ready";
  private static byte[] genesis;
  private static final Map<String, List<byte[]>> records = new LinkedHashMap<>();
  private static final Map<String, String> content = new LinkedHashMap<>();
  private static final Map<String, JSONObject> cards = new LinkedHashMap<>();
  /** The cards a suspension held, as they were: lifting it drafts them again (PROTOCOL.md 8.4). */
  private static final Map<String, JSONObject> heldBySuspension = new LinkedHashMap<>();
  /** Cards as they are once the hold of their person is released. */
  private static final Map<String, JSONObject> onHold = new LinkedHashMap<>();
  private static final Map<String, String> askerPubs = new HashMap<>();
  private static final Map<String, Long> nonces = new HashMap<>();
  private static final Map<String, Long> counters = new HashMap<>();
  private static long ctr;
  private static String genesisState = "none";
  private static Map<String, Object> pendingBundle;
  /** The device-add relay (PROTOCOL.md §14): the new device's entry, and the pins posted back. */
  private static JSONObject pendingDevice, pendingPins;
  private static int polls;

  // ------------------------------------------------------------------------------------------ invented keys

  static byte[] scalar (String name) {
    byte[] s = Proto.sha256(("suslik-demo-circles:" + name).getBytes(StandardCharsets.UTF_8));
    s[0] &= 0x7f; // below the group order
    return s;
  }

  static PrivateKey key (String name) {
    return Proto.privFromScalar(scalar(name));
  }

  static String pub (String name) {
    return Proto.pubOfScalar(scalar(name));
  }

  /** The demo device's approver key (the app's demo signs with it instead of the keystore's). */
  public static PrivateKey deviceKey () {
    return key("phone");
  }

  public static String devicePub () {
    return pub("phone");
  }

  static final String[] COMPONENTS = {"desk-core", "desk-gate", "desk-export", "day-signer", "desk-llm-proxy", "draft-check"};

  public static Map<String, Object> components () {
    Map<String, Object> m = new LinkedHashMap<>();
    for (String c : COMPONENTS) m.put(c, pub("component:" + c));
    return m;
  }

  /** The demo terminal's enrolment secret: its QR and typed code (the e2e types it). */
  public static byte[] enrolSecret () {
    return java.util.Arrays.copyOf(Proto.sha256("suslik-demo-circles:enrol".getBytes(StandardCharsets.UTF_8)), 16);
  }

  /** An invented second device waiting to be added (the demo's "Add a device"): its secret's typed code. */
  public static String newDeviceCode () {
    return Proto.typedCode(newDeviceSecret());
  }

  static byte[] newDeviceSecret () {
    return java.util.Arrays.copyOf(Proto.sha256("suslik-demo-circles:new-device".getBytes(StandardCharsets.UTF_8)), 16);
  }

  static JSONObject inventedPending () throws JSONException {
    String pub = pub("tablet"), agree = Seal.pub(scalar("tablet-agree"));
    return new JSONObject().put("pub", pub).put("agree_pub", agree).put("mac", Enrolment.pendingMac(newDeviceSecret(), pub, agree));
  }

  public static String enrolQr () {
    return Enrolment.QR_PREFIX + Proto.typedCode(enrolSecret()) + ":" + Enrolment.componentsHash(components());
  }

  // ------------------------------------------------------------------------------------------ device keys and wraps (PROTOCOL.md §14)

  /** The demo phone's key-agreement seed, and the audit seeds it keeps: what the keystore wraps on a real one. */
  public static byte[] deviceAgreeSeed () {
    return scalar("phone-agree");
  }

  private static final List<byte[]> deviceSeeds = new ArrayList<>();

  public static synchronized List<byte[]> auditSeeds () {
    seed();
    return new ArrayList<>(deviceSeeds);
  }

  public static synchronized void keepAuditSeeds (List<byte[]> seeds) {
    seed();
    deviceSeeds.clear();
    deviceSeeds.addAll(seeds);
    save();
  }

  /** The server's copies of what the chain names by hash: each device's key-agreement key, and each change's wraps. */
  private static final Map<String, String> agreeFiles = new LinkedHashMap<>();
  private static final Map<String, JSONObject> wrapFiles = new LinkedHashMap<>();

  /** The audit key everything the demo seals now is sealed to. */
  private static String auditPub () {
    if (genesis == null) return Seal.pub(scalar("audit-seed"));
    return log().state().effectiveAuditPub(System.currentTimeMillis());
  }

  static JSONObject auditKeys () throws JSONException {
    Chains.State st = log().state();
    long now = System.currentTimeMillis();
    JSONObject agree = new JSONObject();
    for (Chains.Approver a : st.approvers.values()) if (agreeFiles.containsKey(a.agreeSha256)) agree.put(a.key, agreeFiles.get(a.agreeSha256));
    JSONArray gens = new JSONArray();
    for (Chains.Record r : st.records.get("approvers")) {
      Object sha = r.body().get("wraps_sha256"), pub = r.body().get("audit_pub");
      if (sha == null) continue;
      gens.put(new JSONObject().put("seq", r.seq).put("op", r.op()).put("audit_pub", pub == null ? JSONObject.NULL : pub).put("wraps_sha256", sha)
        .put("wraps", wrapFiles.containsKey(sha) ? wrapFiles.get(sha) : JSONObject.NULL));
    }
    return new JSONObject().put("audit_pub", st.effectiveAuditPub(now)).put("recovery_pubs", new JSONArray(st.recoveryPubs(now))).put("agree_pubs", agree).put("generations", gens);
  }

  /** An approvers change with what is beside it, checked as desk-core does before it appends one; null once it is in, else the refusal. */
  private static SusException approverChange (JSONObject b) throws JSONException, Chains.ChainException {
    Map<String, Object> wire = Dcbor.map(Dcbor.fromJsonValue(b), "a signed write"), beside = new LinkedHashMap<>();
    for (String k : new String[] {"wraps", "agree_pub"}) if (wire.containsKey(k)) beside.put(k, wire.get(k));
    Map<String, Object> leaf = Dcbor.map(Dcbor.map(Dcbor.list(wire.get("leaves"), "leaves").get(0), "a leaf").get("leaf"), "leaf"), body = Dcbor.map(leaf.get("body"), "body");
    Chains.State st = log().state();
    try {
      List<String> left = AuditKeys.check(st, (String) leaf.get("op"), body, (String) Dcbor.map(wire.get("env"), "env").get("key"), beside, System.currentTimeMillis());
      for (String k : left) if (agreeFiles.containsKey(st.approvers.get(k).agreeSha256)) throw new ProtoException("a device that keeps the audit key has no wrap");
    } catch (ProtoException e) {
      return error(422, "The devices changed meanwhile.", "bad_wraps");
    }
    append(wire);
    if (beside.containsKey("wraps")) wrapFiles.put((String) body.get("wraps_sha256"), b.getJSONObject("wraps"));
    if (beside.containsKey("agree_pub")) agreeFiles.put((String) body.get("agree_sha256"), (String) beside.get("agree_pub"));
    return null;
  }

  // ------------------------------------------------------------------------------------------ state

  public static synchronized void setEnabled (boolean on) {
    enabled = on;
  }

  /** The world is the forged one ([setState]). */
  private static boolean forged;

  /**
   * ready (an enrolled world with asks), enrol (no genesis yet, the terminal's set-up), enrolApp (no genesis yet, on a
   * server that takes the one-tap set-up: suslik#248's app path), enrolAppSlow (the same, its set-up written but not yet
   * read, as on an experimental instance, for as long as the page is open), forged (one card's signature broken, and one
   * digest question not the one its signer sealed), empty (no asks),
   * stopped (ready, a confirmed trip, then Stop all release),
   * suspended (ready, Tomas suspended: his card held with no body, as desk-core redrafts it), no_approval (ready, Dana's
   * card not ready until a standard answer to her is approved: Close friends answers availability automatically),
   * automatic (ready, and Close friends answers availability automatically: Dana's dinner question may go at the next
   * digest time unless he answers first), parts (ready, and Dana's question in two parts, one of
   * them without a draft: "Send the parts I can answer"), unnamed (ready, with neither his name nor his home time zone
   * signed), hold (ready: Dana is on hold and Tomas over budget, and desk-core had neither question read), days (ready: Dana's answer tells days the day signer warns of, and Tomas' days are not checked yet), unread
   * (ready: nobody could read Dana's question yet), nonames (ready, on a server that takes no contour names yet), failing
   * (ready, and desk-core fails on every change), removed (ready, this phone no approver any more), place (ready, and Nina, in no
   * circle, asked for the first time), blocking (ready, and Tomas also on Blocked, a circle with nothing ticked), blockurgent (blocking, with
   * "Tell me right away" signed on for Blocked), found (ready, and the parts Suslik found wait for his one Confirm),
   * foundDone (found, after that Confirm), off (404; the
   * world stays as it is).
   */
  public static synchronized boolean setState (String s) {
    if (!make(s)) return false;
    if (!"off".equals(s)) save();
    return true;
  }

  private static boolean make (String s) {
    me.jagajaga.suslik.core.DemoContours.found(false);      // only the found states have Suslik's own parts
    enrolForm = SetUp.FORM;
    noNames = "nonames".equals(s);
    failing = "failing".equals(s);
    switch (s) {
      case "off":
        enabled = false;
        return true;
      case "enrolEnded": case "enrolAgain":
        return enrolRun("enrolAgain".equals(s));
      case "enrolOldServer": case "enrolNewServer":
        return enrolForm("enrolNewServer".equals(s) ? SetUp.FORM + 1 : SetUp.FORM - 1);
      case "ready": case "enrol": case "enrolApp": case "enrolAppSlow": case "forged": case "empty":
        enabled = true;
        reset(s);
        return true;
      case "suspended":
        enabled = true;
        reset("ready");
        try {
          seedSuspended();
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "removed":
        enabled = true;
        reset("ready");
        try {
          seedRemoved();
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "lost":
        enabled = true;
        reset("ready");
        try {
          seedLost();
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "automatic":
        enabled = true;
        reset("ready");
        try {
          sign(l3(Circles.autoSwitch(log(), CLOSE, "availability", true)), null);
          // desk-core's word on it (API.md `auto`): Dana's draft goes at the release of the next digest (its time plus 45
          // minutes) unless he answers first; Tomas's circle answers nothing by itself
          cards.get("ak_DANAAVAIL00000001").put("auto", new JSONObject().put("goes", true).put("release_at", nextRelease(System.currentTimeMillis())).put("why", JSONObject.NULL));
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "no_approval":
        enabled = true;
        reset("ready");
        try {
          sign(l3(Circles.autoSwitch(log(), CLOSE, "availability", true)), null);
          redraft("ak_DANAAVAIL00000001", card -> card.put("ready_reason", "no_approval"));
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "nonames": case "failing":
        enabled = true;
        reset("ready");
        return true;
      // found (ready, the names that waited signed, and Suslik's own parts in Memory, waiting for his one Confirm);
      // foundDone (the same after that Confirm: their names and kinds signed in one envelope)
      case "found": case "foundDone":
        enabled = true;
        reset("ready");
        try {
          me.jagajaga.suslik.core.DemoContours.found(false);
          confirmNames();
          me.jagajaga.suslik.core.DemoContours.found(true);
          if ("foundDone".equals(s)) confirmNames();
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
        return true;
      // facts (foundDone, Close friends saved as a circle of ticked facts, policy.set3; the Questions tab with
      // only two cards: Suslik's answer from three facts, and one no ticked fact answers)
      case "facts":
        enabled = true;
        reset("ready");
        try {
          me.jagajaga.suslik.core.DemoContours.found(false);
          confirmNames();
          me.jagajaga.suslik.core.DemoContours.found(true);
          confirmNames();
          seedFactsCircle();
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "days": case "unread":
        enabled = true;
        reset("ready");
        try {
          if ("unread".equals(s)) redraft("ak_DANAAVAIL00000001", card -> {
            for (String k : new String[] {"parse", "body", "flag"}) card.put(k, null);
            card.put("parts", l());
            card.put("ready_reason", "unread");
            // not read yet, so nothing is written yet either
            card.put("suggestion", m("state", "drafting", "why", null, "signed", null));
          });
          else {
            redraft("ak_DANAAVAIL00000001", card -> {
              Map<String, Object> f = new LinkedHashMap<>(Dcbor.map(Dcbor.map(card.get("flag"), "flag").get("obj"), "flag"));
              f.put("flag", true);
              card.put("flag", signedObj("day-signer", "flags", f));
            });
            redraft("ak_TOMASWHERE000002", card -> card.put("flag", null));
          }
        } catch (JSONException e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "hold":
        enabled = true;
        reset("ready");
        try {
          seedHold();
        } catch (JSONException e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "unnamed":
        enabled = true;
        unnamed = true;
        try {
          reset("ready");
        } finally {
          unnamed = false;
        }
        return true;
      case "behind":
        enabled = true;
        reset("ready");
        behind = true;
        return true;
      case "parts":
        enabled = true;
        reset("ready");
        try {
          seedParts();
        } catch (JSONException e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "reasons":
        enabled = true;
        reset("ready");
        try {
          seedReasons();
        } catch (JSONException e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "place":
        enabled = true;
        reset("ready");
        try {
          seedFirstAsk();
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "oldblock":
        enabled = true;
        reset("ready");
        try {
          seedOldBlock();
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "blocking":
      case "blockurgent":
      case "blockwiden":
        enabled = true;
        reset("ready");
        try {
          seedBlocking("blockurgent".equals(s));
          if ("blockwiden".equals(s)) seedWidening(TOMAS);
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
        return true;
      case "stopped":
        enabled = true;
        reset("ready");
        try {
          seedStopped();
        } catch (Exception e) {
          throw new IllegalStateException(e);
        }
        return true;
      default:
        return false;
    }
  }

  public static synchronized String fingerprint () {
    seed();
    return genesis == null ? null : Proto.fingerprint(genesis);
  }

  /**
   * The ready world is made on first use, not when the class loads: the demo server routes every request past
   * [answer] (a sign-in too), and making it (keys, signatures, seals) took over a second, longer on a busy machine,
   * so a sign-in waited for circles nobody had asked for.
   */
  private static boolean seeded;

  private static synchronized void seed () {
    if (seeded) return;
    if (load()) {
      seeded = true;
      return;
    }
    reset("ready");
    save();
  }

  // ------------------------------------------------------------------------------------------ kept between two starts

  /** How long a kept world is used: its days and expiries are counted from when it was made. */
  static final long KEPT_MS = 24L * 3600_000;

  private static java.io.File storage;
  private static String build = "";
  private static Runnable onFresh;
  private static long madeAt;

  /**
   * Keeps the world in [file] from now on, so the app started again finds the records it signed. A world of another
   * [build] or another language, or one older than {@link #KEPT_MS}, is made anew; [fresh] runs whenever one is (what the
   * app kept of the last one belongs to no history any more). With no file the world lasts as long as the process.
   */
  public static synchronized void setStorage (java.io.File file, String build, Runnable fresh) {
    storage = file;
    DemoCircles.build = build;
    onFresh = fresh;
    seeded = false;
  }

  private static void save () {
    if (storage == null) return;
    try {
      JSONObject recs = new JSONObject();
      for (Map.Entry<String, List<byte[]>> e : records.entrySet()) {
        JSONArray a = new JSONArray();
        for (byte[] raw : e.getValue()) a.put(Proto.b64u(raw));
        recs.put(e.getKey(), a);
      }
      JSONObject o = new JSONObject().put("build", build).put("lang", ownerLang()).put("at", madeAt).put("state", state).put("forged", forged)
        .put("genesis", genesis == null ? JSONObject.NULL : Proto.b64u(genesis)).put("genesisState", genesisState)
        .put("bundle", pendingBundle == null ? JSONObject.NULL : Dcbor.toJson(pendingBundle))
        .put("records", recs).put("content", new JSONObject(content)).put("cards", pairs(cards)).put("held", pairs(heldBySuspension)).put("on_hold", pairs(onHold))
        .put("askerPubs", new JSONObject(askerPubs)).put("counters", new JSONObject(counters)).put("ctr", ctr)
        .put("agreeFiles", new JSONObject(agreeFiles)).put("wrapFiles", pairs(wrapFiles)).put("seeds", new JSONArray(hex(deviceSeeds)))
        .put("device", pendingDevice == null ? JSONObject.NULL : pendingDevice).put("pins", pendingPins == null ? JSONObject.NULL : pendingPins)
        .put("trip", candidateTrip == null ? JSONObject.NULL : candidateTrip).put("tripSha", candidateSha == null ? JSONObject.NULL : candidateSha)
        .put("proposals", proposalsDone).put("firstAsks", firstAsks);
      java.io.File tmp = new java.io.File(storage.getPath() + ".tmp");
      try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
        out.write(o.toString().getBytes(StandardCharsets.UTF_8));
      }
      if (!tmp.renameTo(storage)) throw new java.io.IOException("not renamed");
    } catch (JSONException | java.io.IOException e) {
      // the demo goes on without it: the next start makes a new world
      storage.delete();
    }
  }

  private static boolean load () {
    if (storage == null || !storage.isFile()) return false;
    try (java.io.FileInputStream in = new java.io.FileInputStream(storage)) {
      java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      JSONObject o = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
      long age = System.currentTimeMillis() - o.getLong("at");
      if (!build.equals(o.getString("build")) || !ownerLang().equals(o.getString("lang")) || age < 0 || age > KEPT_MS) return false;
      byte[] g = o.isNull("genesis") ? null : Proto.unb64u(o.getString("genesis"));
      Map<String, List<byte[]>> recs = new LinkedHashMap<>();
      for (String c : Proto.CHAINS) {
        JSONArray a = o.getJSONObject("records").getJSONArray(c);
        List<byte[]> l = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) l.add(Proto.unb64u(a.getString(i)));
        recs.put(c, l);
      }
      if (g != null) Chains.verify(g, recs, null);
      clear();
      genesis = g;
      records.putAll(recs);
      madeAt = o.getLong("at");
      state = o.getString("state");
      forged = o.getBoolean("forged");
      genesisState = o.getString("genesisState");
      pendingBundle = o.isNull("bundle") ? null : Dcbor.map(Dcbor.fromJsonValue(o.getJSONObject("bundle")), "bundle");
      strings(o.getJSONObject("content"), content);
      strings(o.getJSONObject("askerPubs"), askerPubs);
      unpair(o.getJSONArray("cards"), cards);
      unpair(o.getJSONArray("held"), heldBySuspension);
      unpair(o.optJSONArray("on_hold") == null ? new JSONArray() : o.getJSONArray("on_hold"), onHold);
      JSONObject cs = o.getJSONObject("counters");
      for (java.util.Iterator<String> i = cs.keys(); i.hasNext(); ) {
        String k = i.next();
        counters.put(k, cs.getLong(k));
      }
      ctr = o.getLong("ctr");
      strings(o.getJSONObject("agreeFiles"), agreeFiles);
      unpair(o.getJSONArray("wrapFiles"), wrapFiles);
      JSONArray seeds = o.getJSONArray("seeds");
      for (int i = 0; i < seeds.length(); i++) deviceSeeds.add(Proto.unhex32(seeds.getString(i)));
      pendingDevice = o.optJSONObject("device");
      pendingPins = o.optJSONObject("pins");
      candidateTrip = o.isNull("trip") ? null : o.getString("trip");
      candidateSha = o.isNull("tripSha") ? null : o.getString("tripSha");
      if (o.optJSONObject("proposals") != null) proposalsDone = o.getJSONObject("proposals");
      if (o.optJSONArray("firstAsks") != null) firstAsks = o.getJSONArray("firstAsks");
      return true;
    } catch (Exception e) {
      return false;   // a broken copy: a new world
    }
  }

  private static List<String> hex (List<byte[]> seeds) {
    List<String> out = new ArrayList<>();
    for (byte[] s : seeds) out.add(Proto.hex(s));
    return out;
  }

  /** In their order, which a JSON object does not promise. */
  private static JSONArray pairs (Map<String, JSONObject> m) {
    JSONArray a = new JSONArray();
    for (Map.Entry<String, JSONObject> e : m.entrySet()) a.put(new JSONArray().put(e.getKey()).put(e.getValue()));
    return a;
  }

  private static void unpair (JSONArray a, Map<String, JSONObject> to) throws JSONException {
    for (int i = 0; i < a.length(); i++) to.put(a.getJSONArray(i).getString(0), a.getJSONArray(i).getJSONObject(1));
  }

  private static void strings (JSONObject o, Map<String, String> to) throws JSONException {
    for (java.util.Iterator<String> i = o.keys(); i.hasNext(); ) {
      String k = i.next();
      to.put(k, o.getString(k));
    }
  }

  private static void clear () {
    records.clear();
    heldBySuspension.clear();
    onHold.clear();
    content.clear();
    candidateTrip = null;
    candidateSha = null;
    proposalsDone = new JSONObject();
    firstAsks = new JSONArray();
    cards.clear();
    askerPubs.clear();
    nonces.clear();
    counters.clear();
    deviceSeeds.clear();
    agreeFiles.clear();
    wrapFiles.clear();
    ctr = 0;
    polls = 0;
    behind = false;
    pendingBundle = null;
    pendingPins = null;
    pendingDevice = null;
    genesis = null;
    genesisState = "none";
    forged = false;
  }

  static synchronized void reset (String s) {
    clear();
    seeded = true;
    state = s;
    madeAt = System.currentTimeMillis();
    for (String c : Proto.CHAINS) records.put(c, new ArrayList<>());
    if (onFresh != null) onFresh.run();
    if (s.startsWith("enrol")) {
      genesisState = "waiting";
      return;
    }
    try {
      anchor(defaultBundle());
      deviceSeeds.add(scalar("audit-seed"));
      String agree = Seal.pub(deviceAgreeSeed());
      agreeFiles.put(AuditKeys.agreeSha(agree), agree);
      seedWorld();
      forged = "forged".equals(s);
      if (!"empty".equals(s)) seedAsks(forged);
      if (!"empty".equals(s)) seedTrip();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  static Map<String, Object> defaultBundle () {
    Map<String, Object> b = new LinkedHashMap<>();
    b.put("v", 1L);
    List<Object> apps = new ArrayList<>();
    apps.add(Enrolment.device(devicePub(), Seal.pub(deviceAgreeSeed())));
    apps.add(Enrolment.recovery(pub("recovery")));
    b.put("approvers", apps);
    b.put("audit_pub", Seal.pub(scalar("audit-seed")));
    b.put("recovery_pub", Seal.pub(scalar("recovery-seed")));
    b.put("components", components());
    b.put("blob_sha256", Proto.hx("demo-blob".getBytes(StandardCharsets.UTF_8)));
    b.put("ts", 1795600000000L);
    b.put("salt", Proto.b64u(java.util.Arrays.copyOf(Proto.sha256("demo-genesis-salt".getBytes(StandardCharsets.UTF_8)), 16)));
    b.put("hmac", "");
    b.put("hmac", Proto.genesisMac(enrolSecret(), b));
    return b;
  }

  private static void anchor (Map<String, Object> bundle) {
    genesis = Dcbor.encode(bundle);
    genesisState = "done";
  }

  // ------------------------------------------------------------------------------------------ the world, signed by the demo phone

  static final String DANA = "pe_dana2kir", TOMAS = "pe_tomas7ve", INES = "pe_ines4ort";
  static final String CLOSE = "tc_close3fr", WORK = "tc_work5col";
  static final String AS_DANA = "as_dana2kir", AS_TOMAS = "as_tomas7ve", AS_INES = "as_ines4ort";
  /** Dana's second device (a laptop, invented): registered yesterday, its code not typed yet. */
  static final String AS_DANA2 = "as_dana2lap";

  static Map<String, Object> m (Object... kv) {
    return Circles.m(kv);
  }

  static List<Object> l (Object... v) {
    return new ArrayList<>(java.util.Arrays.asList(v));
  }

  /**
   * The demo's open cards as the app verifies them, with the passkeys the askers answer lists and the words of the
   * Asks answer (the captures open the batch sheet and the editor straight from a link).
   */
  public static synchronized List<AskCard> verifiedCards (String today) throws JSONException {
    seed();
    if (genesis == null) return new ArrayList<>();
    CircleLog l = log();
    JSONObject askers = new JSONObject((String) answer("GET", Circles.ASKERS, null));
    Map<String, List<String>> pubs = new LinkedHashMap<>();
    JSONArray people = askers.getJSONArray("people");
    for (int i = 0; i < people.length(); i++) {
      JSONArray d = people.getJSONObject(i).getJSONArray("devices");
      for (int j = 0; j < d.length(); j++) {
        JSONObject o = d.getJSONObject(j);
        if (o.opt("cred_pub") instanceof String) pubs.computeIfAbsent(o.getString("asker"), k -> new ArrayList<>()).add(o.getString("cred_pub"));
      }
    }
    AskCard.Keys keys = new AskCard.Keys() {
      @Override public String askerHost () {
        return HOST;
      }

      @Override public List<String> credPubs (String asker) {
        List<String> p = pubs.get(asker);
        return p == null ? new ArrayList<>() : p;
      }
    };
    JSONArray a = new JSONObject((String) answer("GET", Circles.ASKS, null)).getJSONArray("cards");
    List<AskCard> out = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) out.add(AskCard.verify(a.getJSONObject(i), l, keys, System.currentTimeMillis(), today));
    return out;
  }

  /** The Asks answer itself (its title and `words`), as the Asks screen hands it to the sheet and the editor. */
  public static JSONObject asksAnswer () throws JSONException {
    return new JSONObject((String) answer("GET", Circles.ASKS, null));
  }

  private static CircleLog log () {
    CircleLog log = new CircleLog(fingerprint());
    try {
      log.merge(new JSONObject(logs(null).toString()));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    return log;
  }

  /** Every name that waits signed as his one Confirm signs it (ContourNames: names, the list, the found parts' kinds). */
  private static void confirmNames () throws Exception {
    org.json.JSONObject circles = new org.json.JSONObject(String.valueOf(answer("GET", Circles.TRUST_CIRCLES, null)));
    java.util.List<me.jagajaga.suslik.core.Contours.Contour> memory = me.jagajaga.suslik.core.Contours.parsePage(
      String.valueOf(me.jagajaga.suslik.core.DemoContours.answer("GET", me.jagajaga.suslik.core.Contours.PATH, null))).contours;
    ContourNames n = new ContourNames(log(), circles.getJSONArray("contours"), memory, java.util.Collections.emptySet());
    if (n.waiting.isEmpty()) return;
    Save save = n.save(n.waiting);
    Map<String, String> rows = new HashMap<>();
    Object content = save.extra() == null ? null : save.extra().get("content");
    if (content instanceof Map) for (Map.Entry<?, ?> e : ((Map<?, ?>) content).entrySet()) rows.put((String) e.getKey(), Proto.b64u(Dcbor.encode(e.getValue())));
    sign(save.leaves, rows);
  }

  /** Signs [leaves] with the demo phone and appends them (the demo's own setup). */
  private static void sign (List<Map<String, Object>> leaves, Map<String, String> rows) throws Chains.ChainException {
    CircleLog log = log();
    Proto.Prepared p = Circles.prepare(log, leaves.get(0).get("op") instanceof String ? (String) leaves.get(0).get("op") : "change", Proto.keyId(devicePub()), ++ctr, leaves);
    Map<String, Object> wire = p.signed(Proto.unb64u(Proto.signRaw(deviceKey(), p.message)));
    if (rows != null) content.putAll(rows);
    append(wire);
  }

  private static String row (Map<String, String> rows, String text) {
    Map.Entry<String, Map<String, Object>> c = CircleLog.newContent(text);
    rows.put(c.getKey(), Proto.b64u(Dcbor.encode(c.getValue())));
    return c.getKey();
  }

  /** The contours: {id, the name in Memory, the name he signed or null, its flag, its kind in the registry or null}. */
  private static String[][] contours () {
    String work = own("Work", "Работа"), health = own("Health", "Здоровье"), travel = own("Travel", "Поездки");
    return new String[][] {{"ct_tr6vp4jc", travel, travel, "quotable_ok", "interests"}, {"ct_fa2lk6xe", own("Family", "Семья"), own("Home", "Дом"), "quotable_ok", "personal_life"},
      {"ct_wb5tq2ny", work, work, "", "work"}, {"ct_ts3gu7ko", own("Tastes", "Вкусы"), null, "quotable_ok", null}, {"ct_hq4mzk2a", health, health, "never_out", "personal_life"}};
  }

  private static void seedWorld () throws Chains.ChainException {
    Map<String, String> rows = new HashMap<>();
    CircleLog log = log();
    List<Map<String, Object>> a = new ArrayList<>();
    a.add(Circles.change(log, "changes", "approver.name", "approver:" + Proto.keyId(devicePub()), m("key", Proto.keyId(devicePub()), "name_sha", row(rows, own("Pixel (this phone)", "Pixel (этот телефон)")))));
    if (!unnamed) {
      a.add(Circles.ownerName(log, OWNER, ownerLang()));
      a.add(Circles.change(log, "changes", "home.set", "home", m("sha", row(rows, OwnerHome.content("Europe/Lisbon", null)))));
    }
    a.add(Circles.change(log, "changes", "circle.name", "circle:" + CLOSE, m("circle", CLOSE, "name_sha", row(rows, own("Close friends", "Близкие друзья")), "urgent", true)));
    a.add(Circles.change(log, "changes", "circle.name", "circle:" + WORK, m("circle", WORK, "name_sha", row(rows, own("Work", "Работа")), "urgent", false)));
    a.add(Circles.change(log, "changes", "person.name", "person:" + DANA, m("person", DANA, "name_sha", row(rows, "Dana Kirsch"))));
    a.add(Circles.change(log, "changes", "person.name", "person:" + TOMAS, m("person", TOMAS, "name_sha", row(rows, "Tomas Vell"))));
    a.add(Circles.change(log, "changes", "person.name", "person:" + INES, m("person", INES, "name_sha", row(rows, "Ines Ortega"))));
    // the contours he signed, with the names he signed for them: one has none yet, one was renamed in Memory since
    List<Map<String, Object>> contours = new ArrayList<>();
    for (String[] c : contours()) {
      Map<String, Object> row = m("id", c[0], "version", 1L, "never_out", "never_out".equals(c[3]), "quotable_ok", "quotable_ok".equals(c[3]), "separate_storage", false, "deleted", false);
      if (c[4] != null) row.put("kind", c[4]);
      contours.add(row);
      if (c[2] != null) a.add(Circles.change(log, "changes", "contour.name", "contour:" + c[0], m("contour", c[0], "name_sha", row(rows, c[2]))));
    }
    a.add(Circles.contoursSet(log, contours));
    sign(a, rows);
    // Close friends was saved before the registry (policy.set, the old form); Work in the registry's form (policy.set2):
    // availability as rough plans and the Work part, nothing of where he is. Ines is in both: circles are sets
    log = log();
    a = new ArrayList<>();
    Map<String, String> close = new LinkedHashMap<>();
    close.put("availability", "segments");
    close.put("whereabouts", "city");
    close.put("plans", "free_busy_day");
    close.put("recommendation", "quotable");
    a.add(Circles.policy(log, CLOSE, l2("ct_tr6vp4jc", "ct_fa2lk6xe"), close, 3, false));
    Map<String, Object> workKinds = m("availability", 2L), workParts = m("ct_wb5tq2ny", 2L);
    a.add(Circles.policy2(log, WORK, new Ticks.Choice(workKinds, workParts)));
    a.add(Circles.members(log, CLOSE, l2(DANA, INES)));
    a.add(Circles.members(log, WORK, l2(TOMAS, INES)));
    sign(a, null);
    // askers: invites, their passkeys registered and confirmed (Ines' still pending)
    log = log();
    List<Map<String, Object>> b = new ArrayList<>();
    long exp = System.currentTimeMillis() + 5L * 86400000;
    for (String[] p : new String[][] {{AS_DANA, DANA}, {AS_TOMAS, TOMAS}, {AS_INES, INES}, {AS_DANA2, DANA}}) {
      b.add(Circles.change(log, "askers", "asker.invite", p[0], m("asker", p[0], "person", p[1], "token_sha256", Proto.hx(p[0].getBytes(StandardCharsets.UTF_8)), "expires_at", exp, "fingerprint", log.pinned)));
      askerPubs.put(p[0], pub("passkey:" + p[0]));
    }
    sign(b, null);
    for (String as : new String[] {AS_DANA, AS_TOMAS, AS_INES, AS_DANA2}) {
      log = log();
      sign(l3(Circles.pending(log, as, Proto.credHash(askerPubs.get(as)))), null);
      if (!as.equals(AS_INES) && !as.equals(AS_DANA2)) {
        log = log();
        sign(l3(Circles.confirm(log, as, Proto.credHash(askerPubs.get(as)))), null);
      }
    }
  }

  /** Tomas suspended on the askers chain, and his card as desk-core holds it then: no body, not ready, "suspended". */
  private static void seedSuspended () throws Exception {
    sign(l3(Circles.suspend(log(), AS_TOMAS, true)), null);
    heldBySuspension.put("ak_TOMASWHERE000002", new JSONObject(cards.get("ak_TOMASWHERE000002").toString()));
    redraft("ak_TOMASWHERE000002", card -> {
      card.put("body", null);
      card.put("ready_reason", "suspended");
    });
  }

  /** Two questions that came held, as desk-core signs them: never read, so with no part, and only ready_reason says why. */
  private static void seedHold () throws JSONException {
    for (String[] x : new String[][] {{"ak_DANAAVAIL00000001", "hold"}, {"ak_TOMASWHERE000002", "over_budget"}}) {
      onHold.put(x[0], new JSONObject(cards.get(x[0]).toString()));
      redraft(x[0], card -> {
        // held or over its budget: never read, and nothing written (PROTOCOL.md §10 `suggestion`)
        for (String k : new String[] {"parse", "body", "flag", "widen", "suggestion"}) card.put(k, null);
        card.put("parts", l());
        card.put("ready_reason", x[1]);
      });
    }
  }

  /** The hold of [person] is released: their questions are read and drafted. */
  private static JSONArray released (String person) throws JSONException {
    JSONArray out = new JSONArray();
    for (java.util.Iterator<Map.Entry<String, JSONObject>> i = onHold.entrySet().iterator(); i.hasNext(); ) {
      Map.Entry<String, JSONObject> e = i.next();
      if (!person.equals(e.getValue().getJSONObject("card").getJSONObject("obj").getString("person"))) continue;
      if (cards.containsKey(e.getKey())) {
        cards.put(e.getKey(), e.getValue());
        out.put(e.getKey());
      }
      i.remove();
    }
    return out;
  }

  /** Another device was added, and this phone removed itself: the chain takes its key no more. */
  private static void seedRemoved () throws Exception {
    String agree = Seal.pub(scalar("tablet-agree"));
    sign(l3(AuditKeys.add(log(), pub("tablet"), agree, deviceSeeds).leaf), null);
    agreeFiles.put(AuditKeys.agreeSha(agree), agree);
    sign(l3(AuditKeys.revoke(log(), Proto.keyId(devicePub()), java.util.Collections.singletonMap(Proto.keyId(pub("tablet")), agree), deviceSeeds, Proto.random(32), System.currentTimeMillis()).leaf), null);
  }

  /**
   * A tablet added a moment ago and removed at once with the recovery code (Chains.removedByRecovery): this phone, which
   * still approves, is asked to sign it out. The demo's other signed-in device (FakeBackend's Pixel 8) is the one to.
   */
  private static void seedLost () throws Exception {
    String agree = Seal.pub(scalar("tablet-agree"));
    sign(l3(AuditKeys.add(log(), pub("tablet"), agree, deviceSeeds).leaf), null);
    agreeFiles.put(AuditKeys.agreeSha(agree), agree);
    String tablet = Proto.keyId(pub("tablet"));
    Map<String, String> rows = new LinkedHashMap<>();
    sign(l3(Circles.change(log(), "changes", "approver.name", "approver:" + tablet, m("key", tablet, "name_sha", row(rows, own("Tablet", "Планшет"))))), rows);
    byte[] fresh = Proto.random(32);
    Map<String, Object> leaf = AuditKeys.revoke(log(), tablet, java.util.Collections.singletonMap(Proto.keyId(devicePub()), Seal.pub(deviceAgreeSeed())), deviceSeeds, fresh, System.currentTimeMillis()).leaf;
    deviceSeeds.add(fresh);
    Proto.Prepared p = Circles.prepare(log(), "approver.revoke", Proto.keyId(pub("recovery")), ++ctr, l3(leaf));
    append(p.signed(Proto.unb64u(Proto.signRaw(key("recovery"), p.message))));
  }

  /** Cards held for an asker whose suspension the log no longer has, drafted again as they were. */
  private static void liftedSuspensions () throws JSONException {
    if (heldBySuspension.isEmpty()) return;
    Map<String, CircleLog.Asker> askers = log().askers();
    for (java.util.Iterator<Map.Entry<String, JSONObject>> i = heldBySuspension.entrySet().iterator(); i.hasNext(); ) {
      Map.Entry<String, JSONObject> e = i.next();
      String asker = e.getValue().getJSONObject("card").getJSONObject("obj").getString("asker");
      CircleLog.Asker a = askers.get(asker);
      if (a != null && !a.suspended) {
        cards.put(e.getKey(), e.getValue());
        i.remove();
      }
    }
  }

  /** [ask]'s card as desk-core redrafts it: [change] made, not ready, signed again. */
  private static void redraft (String ask, java.util.function.Consumer<Map<String, Object>> change) throws JSONException {
    JSONObject item = cards.get(ask);
    Map<String, Object> card = new LinkedHashMap<>(Dcbor.map(Dcbor.map(Dcbor.fromJsonValue(item.get("card")), "card").get("obj"), "card"));
    change.accept(card);
    card.put("ready", false);
    item.put("card", Dcbor.toJson(signedObj("desk-core", "card", card)));
    item.put("card_sha256", Proto.dhash(card));
  }

  static List<String> l2 (String... s) {
    return new ArrayList<>(java.util.Arrays.asList(s));
  }

  static List<Map<String, Object>> l3 (Map<String, Object> leaf) {
    List<Map<String, Object>> out = new ArrayList<>();
    out.add(leaf);
    return out;
  }

  static String day (int plus) {
    SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
    f.setTimeZone(TimeZone.getDefault());
    return f.format(new Date(System.currentTimeMillis() + plus * 86400000L));
  }

  /**
   * The owner's language: the phone's when desk-core has words for it (a server answers in its owner's), else English.
   * What the owner typed himself (circle names, his devices) and what desk-core renders for him (previews, digest
   * questions, the demo's trip question too) are in it; what askers wrote, and answers to them, stay in theirs.
   */
  static String ownerLang () {
    String lang = Locale.getDefault().getLanguage();
    try {
      return coreWords().has(lang) ? lang : "en";
    } catch (JSONException e) {
      return "en";
    }
  }

  /** [en] or, for a Russian owner, [ru]: the demo's own data as each owner would have it. */
  static String own (String en, String ru) {
    return "ru".equals(ownerLang()) ? ru : en;
  }

  /** The statement the owner marked to share (invented), as he typed it. */
  static String statement () {
    return own("Anything by Ilse Varnholm for a long train ride.", "Что-нибудь Ильзе Варнхольм — для долгой дороги в поезде.");
  }

  /**
   * desk-core's language pack for [lang] (jagajaga/suslik frontdesk/lang/&lt;lang&gt;.json, vendored byte for byte): the
   * words it renders answers and digest questions with, its day names and months.
   */
  static JSONObject pack (String lang) {
    JSONObject p = packs.get(lang);
    if (p != null) return p;
    try (java.io.InputStream in = DemoCircles.class.getClassLoader().getResourceAsStream("circles/lang/" + lang + ".json")) {
      if (in == null) throw new IllegalStateException("desk-core's " + lang + " pack is not in the build");
      java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      p = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
    } catch (java.io.IOException | JSONException e) {
      throw new IllegalStateException(e);
    }
    packs.put(lang, p);
    return p;
  }

  private static final Map<String, JSONObject> packs = new java.util.concurrent.ConcurrentHashMap<>();

  /** A word of desk-core's pack in the owner's language (t.&lt;key&gt;), its {placeholders} filled. */
  static String t (String key, String... kv) {
    return tIn(ownerLang(), key, kv);
  }

  /** A word of desk-core's [lang] pack (t.&lt;key&gt;), its {placeholders} filled, as render.py fills them. */
  static String tIn (String lang, String key, String... kv) {
    String s = pack(lang).optJSONObject("t").optString(key);
    for (int i = 0; i + 1 < kv.length; i += 2) s = s.replace("{" + kv[i] + "}", kv[i + 1]);
    return s;
  }

  /** A day in the owner's language as desk-core renders it for him ("Thu 21 Jan", "чт, 21 янв"). */
  static String ownDay (int plus) {
    return dayIn(ownerLang(), plus);
  }

  /** A day in English, as desk-core renders it for an English asker. */
  static String dayWords (int plus) {
    return dayIn("en", plus);
  }

  /**
   * A day as desk-core's [lang] pack renders it (its t.date, weekdays and months), never broken across lines
   * ("Thu 21 / Jan").
   */
  static String dayIn (String lang, int plus) {
    JSONObject p = pack(lang);
    java.time.LocalDate d = java.time.LocalDate.now().plusDays(plus);
    String day = tIn(lang, "date", "weekday", p.optJSONArray("weekdays").optString(d.getDayOfWeek().getValue() - 1),
      "day", String.valueOf(d.getDayOfMonth()), "month", p.optJSONArray("months").optString(d.getMonthValue() - 1));
    return day.replace(' ', '\u00a0');
  }

  /** A date range in [lang] as desk-core joins one (t.range: "Thu 21 Jan–Wed 27 Jan", "чт, 21 янв – ср, 27 янв"). */
  static String rangeIn (String lang, int from, int to) {
    return tIn(lang, "range", "from", dayIn(lang, from), "to", dayIn(lang, to));
  }

  private static void seedAsks (boolean forged) throws JSONException {
    long now = System.currentTimeMillis();
    int d1 = 6, d2 = 38, d3 = 12;
    addCard("ak_DANAAVAIL00000001", AS_DANA, DANA, CLOSE, "Are you free on " + dayWords(d1) + " in the evening? Thinking of dinner.", "en", "Europe/Lisbon",
      l(part(0, "availability", day(d1), day(d1), "segments", "draft", null)),
      "Alex's evening on " + dayWords(d1) + " is mostly free (18:00–23:00 your time).",
      own("Alex's evening on " + dayWords(d1) + " is mostly free (18:00–23:00 your time).",
        ownDay(d1) + ": вечер (18:00–23:00; у собеседника 18:00–23:00) — в основном свободно."), true, false, null, now - 3 * 3600000L, forged,
      // Close friends learn his evenings: the drafter answers as him, at that level and no finer
      draft("answer", "Yes, I'm free on " + plain(dayWords(d1)) + " in the evening. Dinner sounds good!",
        "Да, вечер " + plain(ownDay(d1)) + " у меня свободен. Ужин — с удовольствием!", "en", l("d:" + DANA + ":" + day(d1)), l()));
    addCard("ak_TOMASWHERE000002", AS_TOMAS, TOMAS, WORK, "Will you be around in the office in " + new SimpleDateFormat("MMMM", Locale.ENGLISH).format(new Date(now + d2 * 86400000L)) + "?", "en", "Europe/Berlin",
      l(part(0, "whereabouts", day(d2), day(d2 + 6), "country", "draft", null)),
      tIn("en", "trip.country", "owner", OWNER, "country", "Marvelia", "from", dayWords(d2), "to", dayWords(d2 + 6)),
      t("trip.country", "owner", OWNER, "country", "Marvelia", "from", ownDay(d2), "to", ownDay(d2 + 6)), true, false, null, now - 5 * 3600000L, false,
      // Work learns the country only: no city, no plans
      draft("answer", "I'll be away in Marvelia from " + plain(dayWords(d2)) + " to " + plain(dayWords(d2 + 6)) + ", so not in the office then.",
        "С " + plain(ownDay(d2)) + " по " + plain(ownDay(d2 + 6)) + " я в Marvelia, так что в офисе меня не будет.", "en", l("t:" + TOMAS + ":tr_MARVE1IA"), l()));
    addCard("ak_DANAPLANS0000003", AS_DANA, DANA, CLOSE, "What are your plans around " + dayWords(d3) + "? Morning or afternoon better for a call?", "en", "Europe/Lisbon",
      l(part(0, "plans", day(d3), day(d3), "free_busy_day", "no_draft", "policy_precision")),
      null, null, true, false, m("person", DANA, "intent", "plans", "contour", null, "precision", "segments", "was", "free_busy_day", "once_ok", true), now - 2 * 3600000L, false,
      // her circle learns free or busy for the day, not which part of it: the reply says only that
      draft("answer", plain(dayWords(d3)) + " is free for me, but I can't promise a time yet. I'll let you know about morning or afternoon.",
        plain(ownDay(d3)) + " у меня свободен, но время пока обещать не могу. Напишу, утром или днём.", "en", l("d:" + DANA + ":" + day(d3)), l()));
    addCard("ak_INESBOOK0000004", AS_INES, INES, CLOSE, "¿Me recomiendas un libro para el tren?", "es", "Europe/Madrid",
      l(part(0, "recommendation", null, null, "quotable", "draft", null)),
      // his own statement, quoted as he wrote it (in his language) inside the frame desk-core renders: the body in the
      // asker's language when desk-core has a pack for it, else in his (render.body_lang, §6.2: no Spanish pack, so
      // Ines reads his language), the preview in his
      t("quote.statement", "owner", OWNER, "text", statement()),
      t("quote.statement", "owner", OWNER, "text", statement()),
      false, true, null, now - 30 * 60000L, false,
      // no Spanish pack: written in his language, from the words he marked to share
      draft("answer", own("Anything by Ilse Varnholm is good for a long train ride.", "Что-нибудь Ильзе Варнхольм — отлично для долгой дороги в поезде."), null,
        ownerLang(), l("q:" + INES + ":st_varnholm"), l()));
  }

  // ------------------------------------------------------------------------------------------ circles of ticked facts (policy.set3)

  /** How many facts each topic has (invented): the trust circles' `parts_count`. */
  static final Map<String, Long> PART_COUNTS = new LinkedHashMap<>();

  static {
    long[] n = {5876, 34528, 12407, 2241, 4410, 1032, 8613, 1975, 6120, 3388};
    String[] ids = {"ct_tr6vp4jc", "ct_fa2lk6xe", "ct_wb5tq2ny", "ct_ts3gu7ko", "ct_hq4mzk2a", "ct_tennisq2xab", "ct_budgetsr4kc", "ct_cookingm7pd", "ct_launchesv3e", "ct_kidsschoolf"};
    for (int i = 0; i < ids.length; i++) PART_COUNTS.put(ids[i], n[i]);
  }

  /** Each topic's newest facts (invented), newest first: {text, "private" when the labeller flagged it}. */
  private static String[][] facts (String topic) {
    switch (topic) {
      case "ct_fa2lk6xe": return new String[][] {
        {own("Moved into the flat on Linden Street in March", "В марте переехал в квартиру на Липовой улице"), ""},
        {own("Mira's birthday dinner is usually at the harbour restaurant", "Ужин на день рождения Миры обычно в ресторане у гавани"), ""},
        {own("Monthly rent goes out on the 3rd", "Аренда списывается третьего числа"), "private"},
        {own("Prefers to visit his parents on Sunday afternoons", "Родителей навещает по воскресеньям днём"), ""},
        {own("Bought a second-hand piano for the living room", "Купил подержанное пианино в гостиную"), ""},
        {own("Mira is learning Portuguese", "Мира учит португальский"), ""},
        {own("Blood pressure was a little high at the check-up", "На осмотре давление было немного повышено"), "private"},
        {own("Plans to repaint the kitchen in spring", "Весной собирается перекрасить кухню"), ""},
        {own("Keeps the spare key with Dana", "Запасной ключ хранится у Даны"), ""},
        {own("The neighbours' cat often visits the balcony", "Соседская кошка часто заходит на балкон"), ""},
        {own("Hosts a board game evening on the first Friday of the month", "В первую пятницу месяца устраивает вечер настольных игр"), ""},
      };
      case "ct_tennisq2xab": return new String[][] {
        {own("Plays doubles at the Rivermouth club on Saturdays", "По субботам играет пары в клубе «Ривермаут»"), ""},
        {own("Switched to a lighter racket in October", "В октябре перешёл на ракетку полегче"), ""},
        {own("Club fees are paid every quarter", "Взносы в клуб платит раз в квартал"), "private"},
        {own("Lost the club final in three sets", "Проиграл финал клуба в трёх сетах"), ""},
        {own("Prefers clay courts", "Предпочитает грунтовые корты"), ""},
        {own("Brings spare grips to every match", "На каждый матч берёт запасные обмотки"), ""},
      };
      default: return new String[][] {{own("A note in this topic", "Заметка в этой теме"), ""}};
    }
  }

  static String factRef (String topic, int i) {
    return "edge:" + topic.substring(3) + "-" + i;
  }

  /** GET …/parts/:ct/facts: the topic's facts, newest first, eight a page (cursor: where the next page starts). */
  static JSONObject factsAnswer (String topic, String full) throws JSONException {
    String[][] all = facts(topic);
    int from = 0;
    if (full.contains("cursor=")) try {
      from = Integer.parseInt(full.substring(full.indexOf("cursor=") + 7).split("&")[0]);
    } catch (NumberFormatException ignored) { }
    JSONArray items = new JSONArray();
    long now = System.currentTimeMillis() / 1000;
    int to = Math.min(all.length, from + 8);
    for (int i = from; i < to; i++) items.put(new JSONObject().put("ref", factRef(topic, i)).put("text", all[i][0]).put("at", now - i * 86400L * 3).put("private", "private".equals(all[i][1])));
    return new JSONObject().put("items", items).put("more", to < all.length).put("cursor", to < all.length ? (Object) String.valueOf(to) : JSONObject.NULL)
      .put("total", PART_COUNTS.containsKey(topic) ? PART_COUNTS.get(topic) : (long) all.length);
  }

  /**
   * Close friends as a circle of ticked facts: Home and Tennis ticked, one fact of Home left out. The Questions tab
   * then has two cards only: Dana's, with Suslik's answer from three facts, and Tomas', which no ticked fact answers.
   */
  private static void seedFactsCircle () throws Exception {
    Map<String, String> rows = new HashMap<>();
    CircleLog log = log();
    String off = row(rows, FactTicks.text(l2(factRef("ct_fa2lk6xe", 9))));
    Map<String, Object> body = m("circle", CLOSE, "parts", l("ct_fa2lk6xe", "ct_tennisq2xab"), "facts_off", off, "facts_on", null);
    sign(l3(Circles.change(log, "release", FactTicks.OP, "policy:" + CLOSE, body)), rows);
    cards.clear();
    long now = System.currentTimeMillis();
    List<Object> other = l(part(0, "other", null, null, "none", "no_draft", "other"));
    String[][] tennis = facts("ct_tennisq2xab");
    Map<String, Object> answer = draft("answer", own("Bring your racket and a spare grip. We play doubles at Rivermouth on Saturdays, and they're on clay.",
      "Бери ракетку и запасную обмотку. По субботам играем пары в «Ривермауте», там грунт."), null, "en", l(), l());
    answer.put("quotes", l(m("id", factRef("ct_tennisq2xab", 0), "text", tennis[0][0]), m("id", factRef("ct_tennisq2xab", 4), "text", tennis[4][0]),
      m("id", factRef("ct_tennisq2xab", 5), "text", tennis[5][0])));
    addCard("ak_DANATENNIS000006", AS_DANA, DANA, CLOSE, "What should I bring to tennis on Saturday?", "en", "Europe/Lisbon",
      other, null, null, true, false, null, now - 40 * 60000L, false, answer);
    addCard("ak_TOMASBUDGET00007", AS_TOMAS, TOMAS, WORK, "How did the budget review go?", "en", "Europe/Berlin",
      other, null, null, true, false, null, now - 2 * 3600000L, false, m("state", "failed", "why", "no_facts"));
  }

  static final String PARTS = "ak_DANAPARTS00000005";

  /**
   * Dana asks three things at once (invented): her free evening has a draft, he is away on the next one, and the bakery
   * matches nothing he marked to share.
   * Such a card has no body of its own; the item's `partial` is the drafted part alone, as core_routes.py renders it.
   */
  private static void seedParts () throws JSONException {
    int d = 9;
    addCard(PARTS, AS_DANA, DANA, CLOSE, "Are you free on " + dayWords(d) + " or " + dayWords(d + 1) + "? And do you know a good bakery near the harbour?", "en", "Europe/Lisbon",
      l(part(0, "availability", day(d), day(d), "segments", "draft", null), part(1, "availability", day(d + 1), day(d + 1), "segments", "no_draft", "away"),
        part(2, "recommendation", null, null, "quotable", "no_draft", "no_match")),
      null, null, true, false, null, System.currentTimeMillis() - 20 * 60000L, false, m("state", "drafting"));
    cards.get(PARTS).put("partial", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("n", 0)))
      .put("text", tIn("en", "avail.free", "owner", OWNER, "dates", dayWords(d))).put("preview", t("avail.free", "owner", OWNER, "dates", ownDay(d))));
    // newest first: it stands at the top of the page
    Map<String, JSONObject> rest = new LinkedHashMap<>(cards);
    cards.clear();
    cards.put(PARTS, rest.remove(PARTS));
    cards.putAll(rest);
  }

  static final String REASONS = "ak_TOMASDAYS00000006";
  /** Memory's Money contour (DemoContours), not in his circles' list. */
  static final String MONEY = "ct_mn7rw3pd";

  /**
   * Tomas asks about four days from a zone far from Alex's (invented), and the day signer finds no day to answer: at
   * night for Alex, across two of his days, on another of his days, and while he is away. Each part says why in the
   * server's words, the card has no body, and only the polite no is left.
   */
  private static void seedReasons () throws JSONException {
    int d = 15;
    addCard(REASONS, AS_TOMAS, TOMAS, WORK, "Could we have a call at 09:00 my time on " + dayWords(d) + ", " + dayWords(d + 1) + ", " + dayWords(d + 2) + " or " + dayWords(d + 9) + "?",
      "en", "Pacific/Auckland",
      l(part(0, "availability", day(d), day(d), "segments", "no_draft", "night"), part(1, "availability", day(d + 1), day(d + 1), "segments", "no_draft", "two_days"),
        part(2, "availability", day(d + 2), day(d + 2), "segments", "no_draft", "other_day"), part(3, "availability", day(d + 9), day(d + 9), "segments", "no_draft", "away")),
      null, null, true, false, null, System.currentTimeMillis() - 10 * 60000L, false,
      draft("holding", "None of those times work for me, sorry. I'll suggest another one soon.",
        "Ни одно из этих времён мне не подходит, извини. Скоро предложу другое.", "en", l(), l("calendar")));
    Map<String, JSONObject> rest = new LinkedHashMap<>(cards);
    cards.clear();
    cards.put(REASONS, rest.remove(REASONS));
    cards.putAll(rest);
  }

  static Map<String, Object> part (long n, String intent, String from, String to, String precision, String status, String reason) {
    return m("n", n, "intent", intent, "range", from == null ? null : m("from", from, "to", to), "slot", null, "precision", precision,
      "status", status, "reason", reason, "rows", l(), "quotes", l());
  }

  private static void addCard (String ask, String asker, String person, String circle, String text, String lang, String tz,
                               List<Object> parts, String body, String preview, boolean receipt, boolean translate,
                               Map<String, Object> widen, long at, boolean forged) throws JSONException {
    addCard(ask, asker, person, circle, text, lang, tz, parts, body, preview, receipt, translate, widen, at, forged, null);
  }

  /** A text as the drafter writes it (canonical: a plain space where a day is kept on one line). */
  static String plain (String text) {
    return text.replace('\u00a0', ' ');
  }

  /**
   * The reply the demo's drafter wrote (suslik#245, PROTOCOL.md §9 Draft), in the first person at the circle's level:
   * [text] in [lang], [preview] (his language's, shown only when [lang] is not his), the rows it tells and the data
   * parts the question needed that the circle does not share.
   */
  static Map<String, Object> draft (String kind, String text, String preview, String lang, List<Object> used, List<Object> missing) {
    return m("kind", kind, "text", text, "preview", lang.equals(ownerLang()) ? null : own(text, preview), "lang", lang, "used", used, "missing", missing);
  }

  private static void addCard (String ask, String asker, String person, String circle, String text, String lang, String tz,
                               List<Object> parts, String body, String preview, boolean receipt, boolean translate,
                               Map<String, Object> widen, long at, boolean forged, Map<String, Object> suggested) throws JSONException {
    Map<String, Object> askObj = m("text", text, "owner_only", false, "lang", lang, "tz", tz);
    String askSha = Proto.askSha256(askObj);
    Map<String, Object> assertion = Assertion.make(key("passkey:" + asker), askObj, HOST, Proto.b64u(java.util.Arrays.copyOf(Proto.sha256(ask.getBytes(StandardCharsets.UTF_8)), 16)), at);
    List<Object> asks = l();
    Map<String, Object> range = m();   // the days the card tells, which its flag covers
    boolean draft = true;
    for (Object o : parts) {
      Map<String, Object> p = Dcbor.map(o, "a part");
      asks.add(m("intent", p.get("intent"), "range", p.get("range"), "slot", null, "topic", null));
      if (p.get("range") != null) {
        Map<String, Object> r = Dcbor.map(p.get("range"), "range");
        String from = (String) range.get("from"), to = (String) range.get("to");
        range = m("from", from == null || ((String) r.get("from")).compareTo(from) < 0 ? r.get("from") : from,
          "to", to == null || ((String) r.get("to")).compareTo(to) > 0 ? r.get("to") : to);
      }
      draft &= "draft".equals(p.get("status"));
    }
    Map<String, Object> parseObj = m("v", 1L, "k", "parse", "ask_sha256", askSha,
      "parse", m("asks", asks, "about", "owner", "lang", lang),
      "translations", translate ? l(m("lang", ownerLang(), "text", own("Can you recommend me a book for the train?", "Посоветуешь книгу в поезд?"))) : l(), "model", "demo", "at", at + 1000);
    Map<String, Object> parse = signedObj("desk-llm-proxy", "parse", parseObj);
    Map<String, Object> flag = range.isEmpty() ? null : signedObj("day-signer", "flags", m("v", 1L, "k", "flags", "person", person,
      "from", range.get("from"), "to", range.get("to"), "flag", false, "export_seq", 41L, "heads", m(), "not_after", System.currentTimeMillis() + 7200000L));
    Map<String, Object> card = m("v", 1L, "k", "card", "id", "cd_" + ask.substring(3), "ask", ask, "channel", "link", "asker", asker, "person", person, "circle", circle,
      "question", m("ask", askObj, "ask_sha256", askSha, "assertion", assertion),
      "parse", parse, "parts", parts,
      "body", draft ? m("kind", "template", "text", body, "lang", lang, "preview", preview, "preview_lang", ownerLang()) : null,
      "flag", flag, "device", "confirmed", "first", !receipt, "widen", widen,
      "risk", receipt ? l() : l(m("code", "first_ask", "dates", l(), "blocking", false)),
      "ready", draft && receipt, "ready_reason", draft ? (receipt ? "ready" : "first_ask") : "no_draft", "state", "open",
      "received_at", at, "expires_at", at + 7L * 86400000, "heads", m(), "export_seq", 41L);
    if (suggested != null) card.put("suggestion", suggested.containsKey("state") ? m("state", suggested.get("state"), "why", suggested.get("why"), "signed", null)
      : suggested.containsKey("quotes") ? m("state", "ready", "why", null, "quotes", suggested.get("quotes"), "signed", signedObj("desk-llm-proxy", "draft", m("v", 1L, "k", "draft", "ask_sha256", askSha, "asker", asker,
        "context_sha256", Proto.hex(Proto.sha256(ask.getBytes(StandardCharsets.UTF_8))), "dropped", 0L, "kind", suggested.get("kind"), "why", null,
        "text", suggested.get("text"), "preview", suggested.get("preview"), "lang", suggested.get("lang"), "used", suggested.get("used"), "missing", suggested.get("missing"),
        "model", "demo", "at", at + 2000)))
      : m("state", "ready", "why", null, "signed", signedObj("desk-llm-proxy", "draft", m("v", 1L, "k", "draft", "ask_sha256", askSha, "asker", asker,
        "context_sha256", Proto.hex(Proto.sha256(ask.getBytes(StandardCharsets.UTF_8))), "dropped", 0L, "kind", suggested.get("kind"), "why", null,
        "text", suggested.get("text"), "preview", suggested.get("preview"), "lang", suggested.get("lang"), "used", suggested.get("used"), "missing", suggested.get("missing"),
        "model", "demo", "at", at + 2000))));
    Map<String, Object> signed = signedObj("desk-core", "card", card);
    if (forged) {
      // the demo's forged card: its body changed after desk-core signed it (the app must refuse it)
      Map<String, Object> changed = new LinkedHashMap<>(card);
      changed.put("body", m("kind", "template", "text", "Alex is free all week.", "lang", lang, "preview", own("You are free all week.", "Вы свободны всю неделю."), "preview_lang", ownerLang()));
      signed.put("obj", changed);
      card = changed;
    }
    JSONObject item = new JSONObject();
    item.put("card", Dcbor.toJson(signed));
    item.put("card_sha256", Proto.dhash(card));
    item.put("check", JSONObject.NULL);
    item.put("previous", "ak_DANAPLANS0000003".equals(ask) ? new JSONObject().put("ask", "ak_DANAOLD000000009").put("question", "Free for coffee on Saturday?").put("body", "Alex's Saturday is mostly free.").put("at", at - 9L * 86400000) : JSONObject.NULL);
    item.put("receipt", receipt ? Dcbor.toJson(signedObj("desk-gate", "receipt", m("v", 1L, "k", "receipt", "ask", "ak_OLD" + asker.substring(3), "person", person, "asker", asker, "released_days", 1L, "at", at - 10L * 86400000))) : JSONObject.NULL);
    item.put("learned", JSONObject.NULL);
    item.put("refusal", new JSONObject().put("text", tIn("en", "refusal", "owner", OWNER)).put("preview", t("refusal", "owner", OWNER)));
    item.put("names", new JSONObject().put("person", "").put("circle", ""));
    item.put("decided", JSONObject.NULL);
    item.put("auto", JSONObject.NULL);
    cards.put(ask, item);
  }

  /** The demo's digests are at 09:00 and 19:00 here; an automatic answer leaves 45 minutes after the next one, on a whole minute. */
  static long nextRelease (long nowMs) {
    java.time.ZonedDateTime now = java.time.Instant.ofEpochMilli(nowMs).atZone(java.time.ZoneId.systemDefault());
    for (int day = 0; day < 2; day++) for (int hour : new int[] {9, 19}) {
      java.time.ZonedDateTime at = now.toLocalDate().plusDays(day).atTime(hour, 45).atZone(now.getZone());
      if (at.isAfter(now)) return at.toInstant().toEpochMilli();
    }
    return nowMs + 3_600_000L - nowMs % 60_000L;
  }

  static Map<String, Object> signedObj (String by, String kind, Map<String, Object> obj) {
    return m("obj", obj, "sig", Proto.signRaw(key("component:" + by), Proto.componentMessage(by, kind, obj)), "by", by);
  }

  // ------------------------------------------------------------------------------------------ desk-core's side of a signed write

  /** Verifies a signed write against the chains (as desk-core does) and appends its change leaves. */
  @SuppressWarnings("unchecked")
  static List<Map<String, Object>> append (Map<String, Object> wire) throws Chains.ChainException {
    Chains.State st = Chains.verify(genesis, records, null);
    Map<String, Object> env = Dcbor.map(wire.get("env"), "env");
    Proto.checkEnv(env);
    String key = (String) env.get("key");
    long c = Dcbor.num(env.get("ctr"), "ctr");
    Long last = counters.get(key);
    if (last != null && c <= last) throw new Chains.ChainException("replay");
    Chains.Approver a = st.approvers.get(key);
    Map<String, Object> heads = Dcbor.map(env.get("heads"), "heads");
    for (String ch : Proto.CHAINS) if (!st.hasHead(ch, (String) heads.get(ch))) throw new Chains.ChainException("heads");
    if (a == null || !st.keyValid(key, st.approversSeqOf((String) heads.get("approvers")))) throw new Chains.ChainException("not_approver");
    List<Map<String, Object>> changes = new ArrayList<>();
    for (Object o : Dcbor.list(wire.get("leaves"), "leaves")) {
      Map<String, Object> item = Dcbor.map(o, "a leaf");
      Map<String, Object> leaf = Dcbor.map(item.get("leaf"), "leaf");
      if (!Proto.verifyLeaf(env, leaf, Dcbor.num(item.get("index"), "index"), Dcbor.list(item.get("path"), "path"), Dcbor.str(wire.get("sig"), "sig"), a.pub)) {
        throw new Chains.ChainException("bad_envelope");
      }
      if ("change".equals(leaf.get("t"))) changes.add(item);
    }
    Map<String, List<byte[]>> next = new LinkedHashMap<>();
    for (String ch : Proto.CHAINS) next.put(ch, new ArrayList<>(records.get(ch)));
    Map<String, String> h = new HashMap<>(st.heads);
    for (Map<String, Object> item : changes) {
      Map<String, Object> leaf = Dcbor.map(item.get("leaf"), "leaf");
      String chain = (String) leaf.get("chain");
      List<byte[]> l = next.get(chain);
      Map<String, Object> rec = m("v", 1L, "chain", chain, "seq", (long) l.size() + 1, "prev", h.get(chain), "env", env, "leaf", leaf,
        "index", item.get("index"), "path", item.get("path"), "sig", wire.get("sig"));
      byte[] raw = Dcbor.encode(rec);
      l.add(raw);
      h.put(chain, Proto.recordHash(rec));
    }
    Chains.verify(genesis, next, null);   // stale base versions, revoked keys, reused counters: refused here
    records.clear();
    records.putAll(next);
    counters.put(key, c);
    if (wire.get("content") instanceof Map) {
      for (Map.Entry<String, Object> e : ((Map<String, Object>) wire.get("content")).entrySet()) {
        Map<String, Object> rowObj = Dcbor.map(e.getValue(), "a row");
        if (Proto.dhash(rowObj).equals(e.getKey())) content.put(e.getKey(), Proto.b64u(Dcbor.encode(rowObj)));
      }
    }
    List<Map<String, Object>> leaves = new ArrayList<>();
    for (Object o : Dcbor.list(wire.get("leaves"), "leaves")) leaves.add(Dcbor.map(Dcbor.map(o, "a leaf").get("leaf"), "leaf"));
    return leaves;
  }

  // ------------------------------------------------------------------------------------------ the routes

  /** The answer to [method] [path] (a JSON string or a SusException), or null for a route that is not circles'. */
  public static synchronized Object answer (String method, String path, String body) {
    if (path == null) return null;
    String p = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
    boolean ours = p.startsWith("/api/v1/circles") || p.startsWith(Circles.ASKS) || p.startsWith(Circles.APPROVERS) || p.startsWith(Circles.TRUST_CIRCLES)
      || p.startsWith(Circles.ASKERS) || p.equals(Circles.LOGS) || p.equals(Circles.SETTINGS) || p.equals(Circles.NARROW);
    if (!ours) return null;
    if (!enabled) return new SusException(404, "Not found");
    seed();
    try {
      JSONObject b = body == null || body.isEmpty() ? new JSONObject() : new JSONObject(body);
      if (genesis == null && !p.equals(Circles.STATE) && !p.equals(Circles.GENESIS)) return error(409, "Set up circles first.", "no_genesis");
      if (failing && !"GET".equals(method)) return new SusException(500, "Server error");
      boolean unset = genesis == null;
      Object r = route(method, p, path, b);
      if (!"GET".equals(method) || unset) save();   // setting circles up moves on as it is polled
      return r;
    } catch (Chains.ChainException e) {
      String m = e.getMessage();
      if (m.contains("stale")) return error(409, "This changed meanwhile. Look again.", "stale");
      if (m.equals("replay")) return error(409, "Already sent.", "replay");
      if (m.equals("heads")) return error(409, "Your device is behind. Look again.", "heads");
      if (m.equals("not_approver") || m.contains("not signed by a valid approver")) return error(403, "This device can't approve.", "not_approver");
      return error(400, "That signature does not hold.", "bad_envelope");
    } catch (JSONException | ProtoException e) {
      return error(400, "That could not be read.", "bad_envelope");
    }
  }

  static SusException error (int code, String message, String c) {
    SusException e = new SusException(code, message);
    try {
      e.body = new JSONObject().put("error", message).put("code", c).toString();
    } catch (JSONException ignored) { }
    return e;
  }

  /** The server of the nonames state, whose words for contour names are missing, and the one of failing. */
  private static boolean noNames, failing;

  static JSONObject words () throws JSONException {
    JSONObject w = new JSONObject(served().toString());
    // the words of a server that takes contour names, until they are vendored
    for (String k : new String[] {"confirm", "confirmAll", "renamed", "text", "unsigned"}) {
      if (noNames) w.remove("contour.name." + k);
      else if (!w.has("contour.name." + k)) w.put("contour.name." + k, CircleWords.of(java.util.Locale.getDefault().getLanguage()).get("contour.name." + k));
    }
    return w;
  }

  private static JSONObject served () throws JSONException {
    // desk-core's own words (frontdesk/core_words.json, vendored byte for byte), so the demo words every screen as the
    // server does: a control whose key it lacks is missing in the captures as it would be in his app
    // in the phone's language when desk-core has it (a server answers in the asking phone's), else English
    String lang = java.util.Locale.getDefault().getLanguage();
    return coreWords().has(lang) ? coreWords().getJSONObject(lang) : coreWords().getJSONObject("en");
  }

  private static volatile JSONObject coreWords;

  static JSONObject coreWords () throws JSONException {
    JSONObject w = coreWords;
    if (w != null) return w;
    try (java.io.InputStream in = DemoCircles.class.getClassLoader().getResourceAsStream("circles/core_words.json")) {
      if (in == null) throw new IllegalStateException("desk-core's words are not in the build");
      java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      w = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
    } catch (java.io.IOException e) {
      throw new IllegalStateException(e);
    }
    coreWords = w;
    return w;
  }

  /** The links Re-invite everyone makes, person → link, for the captures (made here, not signed: nothing is sent). */
  public static synchronized Map<String, String> reinviteLinks () {
    seed();
    CircleLog log = log();
    long exp = System.currentTimeMillis() + 7L * 86400000;
    Map<String, String> links = new LinkedHashMap<>();
    for (String pe : log.people()) if (!log.askersOf(pe).isEmpty()) links.put(pe, Circles.invite(log, pe, exp).link(HOST, log.pinned, InviteName.prefill(log, OWNER)));
    return links;
  }

  /** A preview's answer for the captures: the first card, drafted as if for the question he typed. */
  public static synchronized JSONObject previewAnswer () throws JSONException {
    seed();
    JSONObject item = cards.values().iterator().hasNext() ? cards.values().iterator().next() : null;
    return screen("preview").put("card", item == null ? JSONObject.NULL : item.get("card"));
  }

  /** A screen's answer as desk-core makes it: its title, text and empty line are the owner's words title.&lt;screen&gt;, ... */
  static JSONObject screen (String screen) throws JSONException {
    JSONObject w = words();
    JSONObject o = page(w.optString("title." + screen), w.optString("text." + screen));
    if (w.has("empty." + screen)) o.put("empty", w.optString("empty." + screen));
    return o;
  }

  static JSONObject page (String title, String text) throws JSONException {
    return new JSONObject().put("title", title).put("text", text).put("words", words());
  }

  private static Object route (String method, String p, String full, JSONObject b) throws JSONException, Chains.ChainException {
    switch (p) {
      case Circles.STATE: return stateAnswer().toString();
      case Circles.GENESIS: return genesisRoute(method, b);
      case Circles.LOGS: return logs(full.contains("since=") ? full.substring(full.indexOf("since=") + 6) : null).toString();
      case Circles.ASKS: return asksAnswer(full.contains("state=closed")).toString();
      case Circles.DIGEST: return digest().toString();
      case Circles.DECISIONS: {
        Object r = decisions(b);
        return r instanceof JSONObject ? r.toString() : r;
      }
      case Circles.DISMISS: {
        JSONArray a = b.optJSONArray("asks");
        JSONArray out = new JSONArray();
        // quiet, as desk-core (suslik#250): a card from an invite link stays 15 minutes, declined, for "Tell {person} no"
        if (a != null) for (int i = 0; i < a.length(); i++) {
          JSONObject item = cards.get(a.optString(i));
          if (item == null) continue;
          JSONObject w = served();
          item.put("declined", new JSONObject().put("until", System.currentTimeMillis() + 15 * 60_000L)
            .put("person", item.getJSONObject("card").getJSONObject("obj").optString("person"))
            .put("title", w.optString("declined")).put("line", w.optString("declined.line")).put("tell_no", w.optString("tellNo")));
          out.put(a.optString(i));
        }
        return new JSONObject().put("dismissed", out).put("words", words()).toString();
      }
      case Circles.APPROVERS: {
        SusException no = "POST".equals(method) ? approverChange(b) : null;
        return no != null ? no : approvers().toString();
      }
      case Circles.AUDIT_KEYS: return auditKeys().toString();
      case Circles.RECOVERY: return page("Recovery code", "").put("blob", Proto.b64u("demo-blob".getBytes(StandardCharsets.UTF_8))).put("blob_sha256", Proto.hx("demo-blob".getBytes(StandardCharsets.UTF_8))).put("seq", 0).put("audit_wraps", new JSONArray()).toString();
      case Circles.TRUST_CIRCLES: {
        if ("POST".equals(method)) appendJson(b);
        return trustCircles().toString();
      }
      case Circles.PEOPLE: {
        appendJson(b);
        return askersAnswer().toString();
      }
      case Circles.ASKERS: return askersAnswer().toString();
      case Circles.INVITES: {
        List<Map<String, Object>> leaves = appendJson(b);
        Map<String, Object> body = Dcbor.map(leaves.get(0).get("body"), "body");
        return new JSONObject().put("asker", body.get("asker")).put("host", HOST).put("fingerprint", fingerprint()).put("expires_at", body.get("expires_at")).toString();
      }
      case Circles.REINVITE_ALL: {
        appendJson(b);
        return new JSONObject().put("host", HOST).put("fingerprint", fingerprint()).toString();
      }
      case Circles.SETTINGS: return settings().toString();
      case Circles.CHANGES: {
        appendJson(b);
        liftedSuspensions();
        return new JSONObject().put("applied", applied()).put("words", words()).toString();
      }
      case Circles.NARROW: return new JSONObject().put("ok", true).toString();
      default: break;
    }
    if (p.equals(Circles.APPROVERS + "/pending")) {
      if ("POST".equals(method)) {
        pendingDevice = b;
        // a real enrolled device types this device's code and posts the pins; the demo has none to do it
        return new JSONObject().put("ok", true).put("expires_in", 900).toString();
      }
      return new JSONObject().put("pending", pendingDevice != null ? pendingDevice : inventedPending()).toString();
    }
    if (p.equals(Circles.APPROVERS + "/pending/pins")) {
      if ("POST".equals(method)) {
        pendingPins = b;
        return new JSONObject().put("ok", true).toString();
      }
      return new JSONObject().put("pins", pendingPins == null ? JSONObject.NULL : pendingPins).toString();
    }
    if (p.startsWith(Circles.APPROVERS + "/") && "DELETE".equals(method)) {
      SusException no = approverChange(b);
      return no != null ? no : approvers().toString();
    }
    if (p.equals(Circles.TRUST_CIRCLES + "/proposals")) return proposalsAnswer().toString();
    if (p.startsWith(Circles.PARTS + "/") && p.endsWith("/facts")) return factsAnswer(p.substring(Circles.PARTS.length() + 1, p.length() - "/facts".length()), full).toString();
    if (p.startsWith(Circles.TRUST_CIRCLES + "/proposals/")) {
      Object r = proposal(p.substring((Circles.TRUST_CIRCLES + "/proposals/").length()), b);
      return r instanceof JSONObject ? r.toString() : r;
    }
    if (p.startsWith(Circles.PEOPLE + "/") && p.endsWith("/place")) {
      Object r = place(p.substring(Circles.PEOPLE.length() + 1, p.length() - "/place".length()), b);
      return r instanceof JSONObject ? r.toString() : r;
    }
    if (p.startsWith(Circles.TRUST_CIRCLES + "/")) {
      String rest = p.substring(Circles.TRUST_CIRCLES.length() + 1);
      if (rest.endsWith("/auto")) {
        if ("PUT".equals(method)) appendJson(b);
        return autoAnswer(rest.substring(0, rest.indexOf('/'))).toString();
      }
      appendJson(b);
      return trustCircles().toString();
    }
    if (p.startsWith(Circles.ASKERS + "/")) {
      appendJson(b);
      return askersAnswer().toString();
    }
    if (p.startsWith(Circles.PEOPLE + "/") && p.endsWith("/preview")) {
      appendJson(b);
      return previewAnswer().toString();
    }
    if (p.startsWith(Circles.PEOPLE + "/") && p.endsWith("/asks")) return page(words().optString("title.history"), "").put("items", history()).toString();
    if (p.startsWith(Circles.ASKS + "/")) {
      String[] parts = p.substring(Circles.ASKS.length() + 1).split("/");
      if (parts.length == 2 && "undo".equals(parts[1])) {
        appendJson(b);
        JSONObject item = cards.get(parts[0]);
        if (item != null) item.put("decided", JSONObject.NULL);
        return item == null ? error(404, "No such ask.", "not_found") : item.toString();
      }
      if (parts.length == 2 && "release-hold".equals(parts[1])) {
        String person = (String) Dcbor.map(appendJson(b).get(0).get("body"), "body").get("person");
        return new JSONObject().put("person", person).put("released", released(person)).put("applied", applied()).put("words", words()).toString();
      }
    }
    return error(404, "Not found", "not_found");
  }

  private static List<Map<String, Object>> appendJson (JSONObject b) throws Chains.ChainException {
    return append(Dcbor.map(Dcbor.fromJsonValue(b), "a signed write"));
  }

  static JSONObject applied () throws JSONException {
    JSONObject heads = new JSONObject();
    try {
      Chains.State st = Chains.verify(genesis, records, null);
      for (String c : Proto.CHAINS) heads.put(c, st.heads.get(c));
    } catch (Chains.ChainException e) {
      throw new IllegalStateException(e);
    }
    return new JSONObject().put("records", new JSONArray()).put("heads", heads).put("marks", new JSONArray());
  }

  static JSONObject stateAnswer () throws JSONException {
    JSONObject o = screen("state").put("text", genesis == null ? words().optString("text.state.none") : "");
    o.put("genesis", genesis == null ? genesisState : "done").put("host_path", "terminal");
    o.put("fingerprint", genesis == null ? JSONObject.NULL : fingerprint());
    o.put("short_fingerprint", genesis == null ? JSONObject.NULL : Proto.shortFingerprint(fingerprint()));
    o.put("asker_host", HOST).put("can_invite", true).put("invite_refused", JSONObject.NULL).put("approver", JSONObject.NULL);
    return o.put("readers", readers()).put("jobs", jobs());
  }

  /** The scheduled jobs (frontdesk/core_readers.py jobs); in the state "hold" the calendar's has not finished for too long. */
  private static JSONArray jobs () throws JSONException {
    String job = onHold.isEmpty() ? "ok" : "late";
    return new JSONArray().put(new JSONObject().put("job", "calendar-horizon").put("state", job).put("name", words().getString("job.calendar-horizon"))
      .put("line", "ok".equals(job) ? JSONObject.NULL : words().getString("job.state.late")));
  }

  /** The questions of [person] that came under their hold ({@link #seedHold}) and were not released; a hold is the person's, so none means no hold. */
  private static JSONArray heldAsks (String person) throws JSONException {
    JSONArray out = new JSONArray();
    for (String ask : onHold.keySet()) {
      if (!cards.containsKey(ask)) continue;
      JSONObject card = cards.get(ask).getJSONObject("card").getJSONObject("obj");
      if (person.equals(card.getString("person")) && "hold".equals(card.optString("ready_reason"))) out.put(ask);
    }
    return out;
  }

  /** Of one person's held questions only the first is a card; the others are one line without their text (frontdesk/core_routes.py asks). */
  private static JSONArray collapsed () throws JSONException {
    JSONArray out = new JSONArray();
    for (String person : log().people()) {
      JSONArray asks = heldAsks(person);
      if (asks.length() == 0) continue;
      asks.put("ak_HELDMORE0000001").put("ak_HELDMORE0000002");
      out.put(new JSONObject().put("person", person).put("count", asks.length()).put("asks", asks).put("held", true)
        .put("line", Plural.word(words(), "collapsed.line", asks.length() - 1)));
    }
    return out;
  }

  /** The state "behind": the asker page stands one change back, and the calendar signer waits for a signature. */
  private static boolean behind;

  /** Every part that reads the signed records, each with the mark it signs of what it has taken. */
  private static JSONArray readers () throws JSONException {
    JSONArray out = new JSONArray();
    if (genesis == null) return out;
    Chains.State st = log().state();
    for (String r : new String[] {"desk-gate", "day-signer", "desk-export", "draft-check"}) {
      boolean gate = "desk-gate".equals(r), waits = behind && "day-signer".equals(r);
      Map<String, Object> seqs = m(), heads = m();
      for (String c : Proto.CHAINS) {
        if (gate && "changes".equals(c)) continue;     // the asker page never sees the names
        long seq = st.seq(c) - (behind && gate && "release".equals(c) ? 1 : 0);
        seqs.put(c, seq);
        heads.put(c, seq == 0 ? st.fingerprint : st.records.get(c).get((int) seq - 1).hash);
      }
      Map<String, Object> mark = m("v", 1L, "k", "mark", "reader", r, "seqs", seqs, "heads", heads, "at", System.currentTimeMillis());
      out.put(new JSONObject().put("reader", r).put("name", r).put("state", waits ? "waiting" : "ok").put("since", JSONObject.NULL).put("why", JSONObject.NULL)
        .put("mark", waits ? JSONObject.NULL : Dcbor.toJson(signedObj(r, "mark", mark)))
        .put("late_after_s", "draft-check".equals(r) ? JSONObject.NULL : gate ? behind ? 0 : 60 : "day-signer".equals(r) ? 300 : 1200));
    }
    return out;
  }

  private static Object genesisRoute (String method, JSONObject b) throws JSONException {
    if ("POST".equals(method)) {
      if (genesis != null) return error(409, "Circles is set up already.", "anchored");
      Map<String, Object> bundle = Dcbor.map(Dcbor.fromJsonValue(b.optJSONObject("bundle")), "bundle");
      if (!Proto.genesisMac(enrolSecret(), bundle).equals(bundle.get("hmac"))) return error(400, "The terminal refused this.", "bad_bundle");
      try {
        Chains.checkGenesis(Dcbor.encode(bundle));
      } catch (Chains.ChainException e) {
        return error(400, "The terminal refused this.", "bad_bundle");
      }
      // every device's key-agreement key, the one its entry names (frontdesk/genesis.py agree_rows)
      Map<String, Object> agree = Dcbor.map(Dcbor.fromJsonValue(b.opt("agree_pubs")), "agree_pubs");
      for (Object o : Dcbor.list(bundle.get("approvers"), "approvers")) {
        Map<String, Object> a = Dcbor.map(o, "an approver");
        if (!"hardware".equals(a.get("kind"))) continue;
        String pub = Dcbor.str(agree.get(a.get("key")), "agree_pub");
        if (!AuditKeys.agreeSha(pub).equals(a.get("agree_sha256"))) return error(400, "The terminal refused this.", "bad_bundle");
        agreeFiles.put(AuditKeys.agreeSha(pub), pub);
      }
      pendingBundle = bundle;
      // the app path writes it at once (desk-core reads it a moment later); the terminal waits for the owner's Enter
      genesisState = appPath() ? "confirmed" : "received";
      polls = 0;
    } else if (("received".equals(genesisState) || "confirmed".equals(genesisState) && !"enrolAppSlow".equals(state)) && ++polls >= 2) {
      // the owner confirmed in the terminal, or desk-core read the app's set-up: the anchor is there, and the world starts empty
      anchor(pendingBundle);
    }
    String st = genesis != null ? "done" : genesisState;
    boolean app = appPath();
    JSONObject o = screen("state").put("text", words().optString("text.genesis." + (app && "waiting".equals(st) ? "app" : st)));
    o.put("form", state.startsWith("enrol") ? enrolForm : SetUp.FORM).put("state", st).put("path", app ? "app" : "terminal")
      .put("session", !app && ("waiting".equals(st) || "received".equals(st)) ? "es_demo" : JSONObject.NULL);
    boolean comps = "waiting".equals(st) || "received".equals(st) || "confirmed".equals(st);
    o.put("components", comps ? Dcbor.toJson(components()) : JSONObject.NULL);
    // the app path: no code to check them against, a fresh secret for this attempt instead (API.md "The app path")
    o.put("components_mac", comps && !app ? Enrolment.componentsMac(enrolSecret(), components()) : JSONObject.NULL);
    o.put("tofu_secret", app && "waiting".equals(st) ? Proto.b64u(enrolSecret()) : JSONObject.NULL);
    String fp = genesis != null ? fingerprint() : pendingBundle != null ? Enrolment.fingerprint(pendingBundle) : null;
    o.put("fingerprint", fp == null ? JSONObject.NULL : fp).put("short_fingerprint", fp == null ? JSONObject.NULL : Proto.shortFingerprint(fp));
    o.put("expires_at", System.currentTimeMillis() / 1000 + 900);
    return o.toString();
  }

  /** Records past [since] ("approvers:3,…"), every content row, the heads. */
  static JSONObject logs (String since) throws JSONException {
    Map<String, Integer> from = new HashMap<>();
    if (since != null) for (String kv : since.split(",")) {
      String[] p = kv.split(":");
      if (p.length == 2) from.put(p[0], Integer.parseInt(p[1].replaceAll("[^0-9]", "")));
    }
    JSONObject recs = new JSONObject(), fromO = new JSONObject(), heads = new JSONObject();
    for (String c : Proto.CHAINS) {
      int f = Math.min(from.getOrDefault(c, 0), records.get(c).size());
      JSONArray a = new JSONArray();
      for (int i = f; i < records.get(c).size(); i++) a.put(Proto.b64u(records.get(c).get(i)));
      recs.put(c, a);
      fromO.put(c, f + 1);
    }
    JSONObject ct = new JSONObject();
    for (Map.Entry<String, String> e : content.entrySet()) ct.put(e.getKey(), e.getValue());
    return page("", "").put("genesis", Proto.b64u(genesis)).put("records", recs).put("from", fromO).put("content", ct).put("heads", heads).put("marks", new JSONArray());
  }

  static JSONObject asksAnswer (boolean closed) throws JSONException {
    JSONObject o = screen("asks");
    JSONArray a = new JSONArray();
    for (JSONObject item : cards.values()) {
      boolean decided = item.opt("decided") instanceof JSONObject;
      if (decided == closed) a.put(item);
    }
    o.put("cards", a).put("collapsed", closed ? new JSONArray() : collapsed()).put("cursor", JSONObject.NULL).put("updated", System.currentTimeMillis() / 1000);
    o.put("first_asks", closed ? new JSONArray() : firstAsks).put("registry_circles", new JSONObject());
    o.put("banner", JSONObject.NULL);
    o.put("to_confirm", closed ? new JSONArray() : toConfirm());
    return o;
  }

  /** Ines' phone, {asker, its key hash}: the one the demo has to confirm (the captures open "Confirm it's Ines" on it). */
  public static synchronized String[] inesPhone () {
    seed();
    return new String[] {AS_INES, Proto.credHash(askerPubs.get(AS_INES))};
  }

  /**
   * Ines' phone as his fingerprint on "Confirm it's Ines" leaves it: a number sent (pending + nonce, Save.sendCode),
   * and with [confirmed] the right one tapped too. The captures open the screen after it, past the signing sheet.
   */
  public static synchronized void inesNumberSent (boolean confirmed) {
    seed();
    String sha = Proto.credHash(askerPubs.get(AS_INES));
    try {
      if (log().askers().get(AS_INES).nonces.get(sha) == null) sign(Save.sendCode(log(), AS_INES, sha, System.currentTimeMillis()).leaves, null);
      if (confirmed && !"confirmed".equals(log().askers().get(AS_INES).creds.get(sha))) sign(Save.confirmDevice(log(), AS_INES, sha).leaves, null);
    } catch (Chains.ChainException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * Ines' phone with its number sent from his tablet (added as an approver for it): the captures' confirmElsewhere, where
   * this phone offers no three of its own and asks for a new number.
   */
  public static synchronized void inesNumberSentElsewhere () {
    seed();
    String sha = Proto.credHash(askerPubs.get(AS_INES));
    try {
      String agree = Seal.pub(scalar("tablet-agree"));
      sign(l3(AuditKeys.add(log(), pub("tablet"), agree, deviceSeeds).leaf), null);
      agreeFiles.put(AuditKeys.agreeSha(agree), agree);
      Save s = Save.sendCode(log(), AS_INES, sha, System.currentTimeMillis());
      Proto.Prepared p = Circles.prepare(log(), (String) s.leaves.get(0).get("op"), Proto.keyId(pub("tablet")), ++ctr, s.leaves);
      append(p.signed(Proto.unb64u(Proto.signRaw(key("tablet"), p.message))));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /** Ines' phone removed (asker.revoke of that phone): the captures' confirmRemoved. */
  public static synchronized void inesPhoneRemoved () {
    seed();
    try {
      sign(Save.removeDevice(log(), AS_INES, Proto.credHash(askerPubs.get(AS_INES))).leaves, null);
    } catch (Chains.ChainException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Dana's confirmed phone, {its key hash, its key}: the captures' confirmTaken names it under Ines' invite. */
  public static synchronized String[] danaPhone () {
    seed();
    String pub = askerPubs.get(AS_DANA);
    return new String[] {Proto.credHash(pub), pub};
  }

  /**
   * desk-core's `to_confirm` (frontdesk/desk_todo.py): the phones that opened an invite and that he has not confirmed,
   * each with what it asked that waits. The demo's is Ines' phone, with one question waiting (invented); Dana's laptop
   * stays on her page only, so the tab has one to-do on top as design 07 does. Gone once the log confirms it.
   */
  static JSONArray toConfirm () throws JSONException {
    JSONArray out = new JSONArray();
    CircleLog.Asker a = log().askers().get(AS_INES);
    String pub = askerPubs.get(AS_INES);
    if (a == null || a.revoked || pub == null) return out;
    String sha = Proto.credHash(pub);
    if (!"pending".equals(a.creds.get(sha))) return out;
    int held = 1;
    String circle = log().circleOf(a.person);
    return out.put(new JSONObject().put("asker", AS_INES).put("person", a.person).put("circle", circle == null ? JSONObject.NULL : circle)
      .put("circles", circle == null ? new JSONArray() : new JSONArray().put(circle))
      .put("cred_sha256", sha).put("cred_pub", pub).put("state", a.nonces.containsKey(sha) ? "nonce_sent" : "pending")
      .put("opened_at", System.currentTimeMillis() - 3 * 86400000L).put("held", held).put("line", Plural.word(words(), "confirm.line", held)));
  }

  static JSONObject digest () throws JSONException {
    JSONObject o = screen("digest");
    JSONArray ready = new JSONArray();
    // each open card in the group digest_groups.json gives its ready_reason, as desk-core counts them
    Map<String, Integer> by = new LinkedHashMap<>();
    for (Map.Entry<String, JSONObject> e : cards.entrySet()) {
      if (e.getValue().opt("decided") instanceof JSONObject) continue;
      JSONObject card = e.getValue().getJSONObject("card").getJSONObject("obj");
      String group = DigestGroups.group(card.optString("ready_reason", null));
      if (DigestGroups.READY.equals(group)) ready.put(card.optString("id"));
      else by.merge(group, 1, Integer::sum);
    }
    int noDraft = by.getOrDefault(DigestGroups.NEEDS_ANSWER, 0), review = by.getOrDefault(DigestGroups.REVIEW, 0), held = by.getOrDefault(DigestGroups.HELD, 0);
    o.put("at", System.currentTimeMillis() / 1000 - 3600).put("next_at", System.currentTimeMillis() / 1000 + 6 * 3600).put("release_at", JSONObject.NULL);
    o.put("ready", ready).put("counts", new JSONObject().put("ready", ready.length()).put("no_draft", noDraft).put("review", review).put("held", held).put("expiring", 0));
    // the digest's lines as desk-core words them, only for what there is, in its order
    JSONArray lines = new JSONArray();
    if (noDraft > 0) lines.put(new JSONObject().put("id", "no_draft").put("text", Plural.word(words(), "lines.no_draft", noDraft)));
    if (review > 0) lines.put(new JSONObject().put("id", "review").put("text", Plural.word(words(), "lines.review", review)));
    if (held > 0) lines.put(new JSONObject().put("id", "held").put("text", Plural.word(words(), "lines.held", held)));
    o.put("lines", lines);
    o.put("expiring", new JSONArray());
    JSONArray qs = new JSONArray();
    // the day signer's questions, as desk_digest.py builds them: one calendar it has no class for, and the changes since
    // he last looked ("Seen all"), until he answers each
    if (genesis != null && !cards.isEmpty()) {
      CircleLog log = log();
      if (log.state().latest("changes", "calendar:" + ROWING) == null) {
        JSONObject q = question(8, calendarQuestion());
        if (forged) q.put("sealed", question(8, seenQuestion()).get("sealed"));
        qs.put(q);
      }
      if (log.state().latest("changes", "seen") == null) qs.put(question(9, seenQuestion()));
    }
    o.put("questions", qs).put("marks", new JSONArray()).put("summary", genesis != null && !cards.isEmpty() ? autoSummary(day(0)) : JSONObject.NULL);
    return o;
  }

  /** The demo's calendars as the server names them in public: the hash of their id. The second has no class yet. */
  static final String HOME = Proto.hx(Proto.ascii("cal_home")), ROWING = Proto.hx(Proto.ascii("cal_rowing"));

  private static JSONObject question (long seq, Map<String, Object> q) throws JSONException {
    String sealed = Seal.seal(auditPub(), "digest", Dcbor.encode(q)), id = Proto.dhash(q).substring(0, 32);
    Map<String, Object> item = m("v", 1L, "k", "digest", "id", id, "kind", q.get("kind"), "seq", seq, "sealed_sha256", Proto.hx(Proto.ascii(sealed)));
    return new JSONObject().put("id", id).put("from", "day-signer").put("item", Dcbor.toJson(signedObj("day-signer", "digest", item))).put("sealed", sealed);
  }

  private static Map<String, Object> calendarQuestion () {
    String name = own("Rowing club", "Гребной клуб");
    List<Object> answers = l();
    for (String cls : new String[] {"mine", "shared", "not_mine"}) {
      answers.add(m("id", cls, "label", t("digest." + cls), "change", m("chain", "changes", "op", "calendar.classify", "obj", "calendar:" + ROWING, "body", m("calendar", ROWING, "class", cls))));
    }
    return m("v", 1L, "kind", "calendar", "text", t("digest.calendar", "name", name), "detail", t("digest.calendar_detail", "account", own("home", "дом"), "events", "4"), "answers", answers, "name", name);
  }

  private static Map<String, Object> seenQuestion () {
    String[][] changes = {   // invented: a lunch that left the calendar, a dentist moved, a dinner new
      {"ev_lunch", "removed", "2", "14:00", null}, {"ev_dentist", "changed", "3", "11:00", own("Dentist", "Стоматолог")}, {"ev_dinner", "new", "4", "19:00", own("Dinner with Ines", "Ужин с Инес")},
    };
    List<Object> items = l(), entries = l();
    StringBuilder detail = new StringBuilder();
    for (String[] c : changes) {
      boolean removed = "removed".equals(c[1]);
      List<Object> it = l(c[0], removed ? "" : "2026-12-10T08:00:00Z", removed ? "" : Proto.hx(Proto.ascii(c[0])));
      String date = ownDay(Integer.parseInt(c[2])), label = t("digest." + c[1]);
      items.add(it);
      entries.add(m("item", it, "kind", c[1], "label", label, "date", date, "time", c[3], "title", c[4]));
      detail.append(detail.length() == 0 ? "" : "\n").append(t("digest.seen_line", "date", date, "when", c[3], "title", removed ? "(" + label + ")" : c[4]));
    }
    return m("v", 1L, "kind", "seen", "text", t("digest.seen", "count", String.valueOf(changes.length)), "detail", detail.toString(), "answers",
      l(m("id", "seen_all", "label", t("digest.seen_all"), "change", m("chain", "changes", "op", "calendar.seen", "obj", "seen", "body", m("items", items)))), "entries", entries);
  }

  /** A person's past questions and answers as desk-core's audit rows, each sealed to the audit key (purpose audit; invented). */
  static JSONArray history () throws JSONException {
    String pub = auditPub();
    Object[][] past = {
      {"ak_DANAHIST00000001", 5L, m("auto", "Alex's Saturday is mostly free.")},
      {"ak_DANAHIST00000001", 5L, m("question", "Free for coffee on Saturday?")},
      {"ak_DANAHIST00000002", 12L, m("do", "owner", "body", "Busy that afternoon. Friday?")},
      {"ak_DANAHIST00000002", 12L, m("question", "Are you around for the Marvelia trip planning call?")},
    };
    JSONArray out = new JSONArray();
    for (Object[] h : past) {
      long at = System.currentTimeMillis() - (Long) h[1] * 86400000L;
      out.put(new JSONObject().put("ask", h[0]).put("at", at).put("sealed", Seal.seal(pub, "audit", Dcbor.encode(h[2]))));
    }
    return out;
  }

  /**
   * Today's automatic answers as desk-core keeps them (API.md AutoSummary): counts in clear, who got what in one part
   * per release run sealed to the audit key (purpose digest). Invented: the 09:00 run told Tomas Vell (English) that
   * Alex is mostly free in two days; the 13:00 run told Ines Ortega (Spanish: no pack, so the owner's language,
   * render.body_lang) that he is busy in five, and Dana Kirsch's ask about today fell back. Bodies are rendered with
   * the asker's pack and previews with the owner's, as render.json's en-body/ru-preview cases do.
   */
  static JSONObject autoSummary (String today) throws JSONException {
    Map<String, Object> morning = m("v", 1L, "k", "auto_summary", "day", today,
      "sent", l(m("ask", "ak_AUTOTOMAS00000001", "person", TOMAS, "intent", "availability",
        "body", tIn("en", "avail.free", "owner", OWNER, "dates", dayWords(2)),
        "preview", t("avail.free", "owner", OWNER, "dates", ownDay(2)))),
      "fell_back", l());
    Map<String, Object> noon = m("v", 1L, "k", "auto_summary", "day", today,
      "sent", l(m("ask", "ak_AUTOINES000000001", "person", INES, "intent", "plans",
        "body", t("avail.busy", "owner", OWNER, "dates", ownDay(5)),
        "preview", t("avail.busy", "owner", OWNER, "dates", ownDay(5)))),
      "fell_back", l(m("ask", "ak_AUTODANA00000001", "person", DANA, "reason", "today")));
    String pub = auditPub();
    return new JSONObject().put("day", today).put("sent", 2).put("fell_back", 1)
      .put("sealed", new JSONArray().put(Seal.seal(pub, AutoSummary.PURPOSE, Dcbor.encode(morning))).put(Seal.seal(pub, AutoSummary.PURPOSE, Dcbor.encode(noon))));
  }

  static Object decisions (JSONObject b) throws JSONException, Chains.ChainException {
    // the op by card count, as the servers check it: asks.decide1 decides one card; asks.decide is plain sends only
    Map<String, Object> wire = Dcbor.map(Dcbor.fromJsonValue(b), "a signed write");
    List<Map<String, Object>> sent = new ArrayList<>();
    for (Object o : Dcbor.list(wire.get("leaves"), "leaves")) sent.add(Dcbor.map(Dcbor.map(o, "a leaf").get("leaf"), "leaf"));
    Object op = Dcbor.map(wire.get("env"), "env").get("op");
    try {
      Circles.checkPages(sent);    // desk-core and the senders refuse a page leaf without its ask, or about another
    } catch (ProtoException e) {
      return error(400, "This decision does not name its question.", "bad_leaf");
    }
    String want;
    try {
      want = Circles.decideOp(sent);
    } catch (ProtoException e) {
      return error(400, "A batch sends plain answers only.", "batch_op");
    }
    if (!want.equals(op)) return error(400, "This decision has the wrong op.", "batch_op");
    List<Map<String, Object>> leaves = appendJson(b);
    JSONArray results = new JSONArray();
    for (Map<String, Object> leaf : leaves) {
      if (!"decision.sender".equals(leaf.get("t"))) continue;
      String ask = (String) leaf.get("ask");
      JSONObject item = cards.get(ask);
      JSONObject r = new JSONObject().put("ask", ask);
      if (item == null) {
        results.put(r.put("state", "refused").put("code", "expired").put("slot_at", JSONObject.NULL).put("line", "This question has closed."));
        continue;
      }
      // declined: only "Tell {person} no" is taken, and then the card goes
      if (item.has("declined")) {
        if (!"refusal".equals(leaf.get("kind"))) {
          results.put(r.put("state", "refused").put("code", "declined").put("slot_at", JSONObject.NULL).put("line", "You declined this question."));
          continue;
        }
        cards.remove(ask);
        results.put(r.put("state", "queued").put("code", JSONObject.NULL).put("slot_at", JSONObject.NULL));
        continue;
      }
      String sha = item.optString("card_sha256");
      if (!sha.equals(leaf.get("card_sha256"))) {
        results.put(r.put("state", "changed").put("code", "stale_card").put("slot_at", JSONObject.NULL).put("line", "This question changed. Decide again."));
        continue;
      }
      item.put("decided", new JSONObject().put("state", "queued").put("slot_at", JSONObject.NULL).put("line", words().getString("decided.queued.untimed")));
      results.put(r.put("state", "queued").put("code", JSONObject.NULL).put("slot_at", JSONObject.NULL));   // when it goes is the gate's to say, later
    }
    return new JSONObject().put("results", results).put("applied", applied()).put("words", words());
  }

  static JSONObject approvers () throws JSONException {
    JSONObject o = screen("approvers");
    JSONArray a = new JSONArray();
    try {
      Chains.State st = Chains.verify(genesis, records, null);
      for (Chains.Approver ap : st.approvers.values()) {
        a.put(new JSONObject().put("key", ap.key).put("kind", ap.kind).put("added_seq", ap.added).put("added_at", JSONObject.NULL)
          .put("state", ap.revoked() ? "revoked" : "active").put("provisional_until", JSONObject.NULL).put("label_sha", JSONObject.NULL));
      }
    } catch (Chains.ChainException e) {
      throw new IllegalStateException(e);
    }
    return o.put("approvers", a).put("rotation", JSONObject.NULL).put("counters", new JSONObject());
  }

  static JSONObject trustCircles () throws JSONException {
    JSONObject o = screen("circles");
    o.put("empty", "No circles yet.");
    JSONArray cs = new JSONArray();
    CircleLog log = log();
    for (String c : log.circles()) {
      Ticks.Choice tk = log.ticks(c);
      cs.put(new JSONObject().put("id", c).put("members", new JSONArray(log.members(c))).put("policy", Dcbor.toJson(log.policyView(c) == null ? m() : log.policyView(c)))
        .put("urgent", log.circleUrgent(c)).put("budgets", JSONObject.NULL).put("auto", new JSONArray()).put("names", new JSONObject().put("circle", ""))
        .put("ticks", new JSONObject().put("levels", new JSONObject(tk.levels)).put("parts", new JSONObject(tk.parts)).put("automatic", false))
        .put("form", log.form(c)));
    }
    o.put("circles", cs);
    o.put("intents", new JSONArray()
      .put(new JSONObject().put("id", "availability").put("precisions", new JSONArray().put("none").put("free_busy_day").put("free_busy_travel_day").put("segments")))
      .put(new JSONObject().put("id", "whereabouts").put("precisions", new JSONArray().put("none").put("country").put("city")))
      .put(new JSONObject().put("id", "plans").put("precisions", new JSONArray().put("none").put("free_busy_day").put("free_busy_travel_day").put("segments")))
      .put(new JSONObject().put("id", "meeting_request").put("precisions", new JSONArray().put("none").put("free_busy_day").put("segments")))
      .put(new JSONObject().put("id", "recommendation").put("precisions", new JSONArray().put("none").put("quotable")))
      .put(new JSONObject().put("id", "preference").put("precisions", new JSONArray().put("none").put("quotable")))
      .put(new JSONObject().put("id", "status").put("precisions", new JSONArray().put("none").put("quotable"))));
    // desk-core's presets: generated from the contours and the intents, with no line of their own
    o.put("presets", new JSONArray()
      .put(new JSONObject().put("id", "p1").put("line", "").put("policy", new JSONObject().put("contours", new JSONArray())
        .put("intents", new JSONObject().put("availability", "free_busy_day").put("whereabouts", "country")).put("trip_lead_days", 3).put("quotes_auto", false)))
      .put(new JSONObject().put("id", "p2").put("line", "").put("policy", new JSONObject().put("contours", new JSONArray().put("ct_tr6vp4jc").put("ct_fa2lk6xe"))
        .put("intents", new JSONObject().put("availability", "free_busy_travel_day").put("whereabouts", "city")).put("trip_lead_days", 3).put("quotes_auto", false))));
    JSONArray contours = new JSONArray();
    for (String[] c : contours()) {
      Chains.Record named = log.state().latest("changes", "contour:" + c[0]);
      contours.put(new JSONObject().put("id", c[0]).put("never_out", "never_out".equals(c[3])).put("quotable_ok", "quotable_ok".equals(c[3])).put("kind", c[4] == null ? JSONObject.NULL : c[4])
        .put("name_sha", named == null ? JSONObject.NULL : named.body().get("name_sha")).put("unsigned_name", c[1]));
    }
    // Memory's contour that is not in his list yet, under the name Memory has for it: in his language, as his would be
    contours.put(new JSONObject().put("id", MONEY).put("never_out", true).put("quotable_ok", false).put("name_sha", JSONObject.NULL)
      .put("unsigned_name", own("Money", "Деньги")));
    o.put("contours", contours);
    // how many facts each topic has (policy.set3's editor)
    JSONObject counts = new JSONObject();
    for (Map.Entry<String, Long> e : PART_COUNTS.entrySet()) counts.put(e.getKey(), e.getValue());
    o.put("parts_count", counts);
    JSONArray several = new JSONArray();
    for (String pe : log.people()) if (log.circlesOf(pe).size() > 1) several.put(new JSONObject().put("person", pe).put("circles", new JSONArray(log.circlesOf(pe))));
    o.put("several", several);
    o.put("versions", new JSONObject());
    return o;
  }

  // ------------------------------------------------------------------------------------------ proposed circles (suslik#273)

  /** What he did with each proposal: {pp_…: {state: accepted | deleted, name, circle}}. */
  private static JSONObject proposalsDone = new JSONObject();

  /** The people the demo's facts name in each part (invented): who the graph would suggest for its circle. */
  private static final Map<String, String[]> PART_PEOPLE = new LinkedHashMap<>();

  static {
    PART_PEOPLE.put("ct_fa2lk6xe", new String[] {DANA});
    // Tomas too: in the blocking world a circle blocks him, so the card leaves him out
    PART_PEOPLE.put("ct_tr6vp4jc", new String[] {DANA, INES, TOMAS});
  }

  /** The proposals offered now, as desk-core's _offered and the gateway's withPeople make them. */
  private static List<Map<String, Object>> offered (CircleLog log) {
    java.util.Set<String> alone = new java.util.HashSet<>(), dismissed = new java.util.HashSet<>();
    for (String c : log.circles()) {
      Map<String, Object> pv = log.policyView(c);
      List<String> on = Circles.contours(pv);
      if (on.size() == 1) alone.add(on.get(0));
    }
    for (java.util.Iterator<String> it = proposalsDone.keys(); it.hasNext(); ) {
      String k = it.next();
      String st = proposalsDone.optJSONObject(k).optString("state");
      if ("accepted".equals(st) || "deleted".equals(st)) dismissed.add(k);
    }
    return Ticks.proposals(log.contours(), alone, dismissed);
  }

  static JSONObject proposalsAnswer () throws JSONException {
    CircleLog log = log();
    String lang = ownerLang();
    JSONObject w = new JSONObject();
    JSONObject reg = Ticks.table().getJSONObject("words");
    JSONObject in = reg.has(lang) ? reg.getJSONObject(lang) : reg.getJSONObject("en");
    for (java.util.Iterator<String> it = in.keys(); it.hasNext(); ) {
      String k = it.next();
      w.put(k, in.get(k));
    }
    JSONArray ps = new JSONArray();
    for (Map<String, Object> pr : offered(log)) {
      String part = (String) pr.get("part"), kind = (String) pr.get("kind");
      Ticks.Choice tk = (Ticks.Choice) pr.get("ticks");
      JSONObject done = proposalsDone.optJSONObject((String) pr.get("id"));
      JSONArray people = new JSONArray();
      String[] named = PART_PEOPLE.get(part);
      if (named != null) for (int i = 0; i < named.length; i++) {
        people.put(new JSONObject().put("id", named[i]).put("facts", 6 - 2 * i).put("why", new JSONObject().put("key", "proposal.people.why").put("part", part)));
      }
      ps.put(new JSONObject().put("id", pr.get("id")).put("part", part).put("kind", kind)
        .put("ticks", new JSONObject().put("levels", new JSONObject(tk.levels)).put("parts", new JSONObject(tk.parts)).put("automatic", false))
        .put("name", new JSONObject().put("key", "proposal." + kind).put("part", part).put("text", done == null || !done.has("name") ? JSONObject.NULL : done.get("name")))
        .put("why", new JSONObject().put("key", "proposal." + kind + ".why").put("part", part))
        .put("people", people));
    }
    return new JSONObject().put("title", w.optString("proposal.title")).put("empty", w.optString("proposal.none")).put("words", w)
      .put("people_known", true).put("proposals", ps);
  }

  /** accept (signed), rename and delete (unsigned) of [rest] = "pp_…/accept", as desk-core's routes. */
  private static Object proposal (String rest, JSONObject b) throws JSONException, Chains.ChainException {
    int slash = rest.indexOf('/');
    if (slash < 0) return error(404, "Not found", "not_found");
    String pid = rest.substring(0, slash), what = rest.substring(slash + 1);
    CircleLog log = log();
    Map<String, Object> pr = null;
    for (Map<String, Object> x : offered(log)) if (pid.equals(x.get("id"))) pr = x;
    if (pr == null) return error(404, "No such proposal.", "no_proposal");
    JSONObject done = proposalsDone.optJSONObject(pid) == null ? new JSONObject() : proposalsDone.getJSONObject(pid);
    switch (what) {
      case "rename": {
        String name = b.optString("name").trim();
        if (name.isEmpty() || name.length() > 80) return error(422, "A name of 1 to 80 characters.", "bad_name");
        proposalsDone.put(pid, done.put("name", name));
        return new JSONObject().put("renamed", pid);
      }
      case "delete":
        proposalsDone.put(pid, done.put("state", "deleted"));
        return new JSONObject().put("deleted", pid);
      case "accept": {
        // exactly the ticks offered, for one new circle (desk-core's proposal_accept), before anything is appended
        List<Map<String, Object>> leaves = new ArrayList<>();
        for (Object o : Dcbor.list(Dcbor.map(Dcbor.fromJsonValue(b), "a signed write").get("leaves"), "leaves")) leaves.add(Dcbor.map(Dcbor.map(o, "a leaf").get("leaf"), "leaf"));
        String cid = null;
        List<Object> set2 = new ArrayList<>();
        for (Map<String, Object> l : leaves) {
          Map<String, Object> body = Dcbor.map(l.get("body"), "body");
          if ("circle.name".equals(l.get("op"))) cid = cid == null ? (String) body.get("circle") : "";
          if ("policy.set2".equals(l.get("op"))) set2.add(body);
        }
        if (cid == null || cid.isEmpty() || log.circles().contains(cid)) return error(400, "A proposal becomes one new circle.", "bad_leaf");
        if (!set2.equals(java.util.Collections.singletonList(Ticks.set2Body(cid, (Ticks.Choice) pr.get("ticks"), log.contours())))) {
          return error(409, "This proposal changed. Look again.", "proposal_changed");
        }
        // nobody a circle blocks (desk-core's proposal_accept: 409 blocked_member)
        for (Map<String, Object> l : leaves) if ("circle.members".equals(l.get("op"))) {
          for (Object pe : Dcbor.list(Dcbor.map(l.get("body"), "body").get("people"), "people")) {
            if (!log.blockedBy(String.valueOf(pe)).isEmpty()) return error(409, coreWords().getJSONObject(ownerLang()).optString("circle.member.blocked.accept"), "blocked_member");
          }
        }
        appendJson(b);
        proposalsDone.put(pid, done.put("state", "accepted").put("circle", cid));
        return new JSONObject().put("applied", applied()).put("circle", cid);
      }
      default:
        return error(404, "Not found", "not_found");
    }
  }

  // ------------------------------------------------------------------------------------------ someone to place (suslik#259)

  static final String NINA = "pe_nina6ber", AS_NINA = "as_nina6ber";
  /** desk-core's first_asks: everyone in no circle whose question waits. */
  private static JSONArray firstAsks = new JSONArray();

  static final String BLOCKED = "tc_block9ed";

  /**
   * The circle he marked Blocked (its policy.set2 carries the marker, and nothing ticked): Tomas is on it and in Work,
   * so he gets nothing from any circle (sender.blocked_by).
   */
  private static void seedBlocking (boolean urgent) throws Exception {
    Map<String, String> rows = new HashMap<>();
    CircleLog log = log();
    sign(l3(Circles.change(log, "changes", "circle.name", "circle:" + BLOCKED, m("circle", BLOCKED, "name_sha", row(rows, own("Blocked", "Заблокированные")), "urgent", urgent))), rows);
    log = log();
    List<Map<String, Object>> a = new ArrayList<>();
    a.add(Circles.policy2(log, BLOCKED, new Ticks.Choice(null, null, true)));
    a.add(Circles.members(log, BLOCKED, l2(TOMAS)));
    sign(a, null);
  }

  /**
   * "Share more" remembered for [person] (-in-blockwiden: Tomas, whom Blocked blocks): availability at the day's free or
   * busy, as a Remember on one of his cards signs it. Held while a circle blocks them (rule U5).
   */
  private static void seedWidening (String person) throws Exception {
    CircleLog log = log();
    String obj = "widen:" + person + ":availability";
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("person", person);
    body.put("intent", "availability");
    body.put("contour", null);
    body.put("precision", "free_busy_day");
    body.put("from_ask", "ak_TOMASWIDEN000001");
    body.put("once", false);
    body.put("void", false);
    sign(l3(Proto.changeLeaf("release", "policy.widen", obj, log.version("release", obj), body)), null);
  }

  static final String OLD_BLOCK = "tc_oldbk4ex";

  /**
   * A circle saved in the old form (policy.set) with nothing shared, before the marker: it still blocks, and reads back
   * marked Blocked (suslik#296). Tomas is on it and in Work.
   */
  private static void seedOldBlock () throws Exception {
    Map<String, String> rows = new HashMap<>();
    CircleLog log = log();
    sign(l3(Circles.change(log, "changes", "circle.name", "circle:" + OLD_BLOCK, m("circle", OLD_BLOCK, "name_sha", row(rows, own("Ex-colleagues", "Бывшие коллеги")), "urgent", false))), rows);
    log = log();
    List<Map<String, Object>> a = new ArrayList<>();
    a.add(Circles.policy(log, OLD_BLOCK, new ArrayList<>(), new LinkedHashMap<>(), 3, false));
    a.add(Circles.members(log, OLD_BLOCK, l2(TOMAS)));
    sign(a, null);
  }

  /** Nina (invented) asked for the first time and is in no circle: her question waits until he places her. */
  private static void seedFirstAsk () throws Exception {
    Map<String, String> rows = new HashMap<>();
    CircleLog log = log();
    sign(l3(Circles.change(log, "changes", "person.name", "person:" + NINA, m("person", NINA, "name_sha", row(rows, "Nina Berg")))), rows);
    log = log();
    long exp = System.currentTimeMillis() + 5L * 86400000;
    sign(l3(Circles.change(log, "askers", "asker.invite", AS_NINA, m("asker", AS_NINA, "person", NINA, "token_sha256", Proto.hx(AS_NINA.getBytes(StandardCharsets.UTF_8)), "expires_at", exp, "fingerprint", log.pinned))), null);
    JSONObject w = served();
    firstAsks = new JSONArray().put(new JSONObject().put("person", NINA).put("registry_id", JSONObject.NULL).put("circle", JSONObject.NULL)
      .put("asks", new JSONArray().put("ak_NINAFIRST0000009")).put("count", 1).put("asked_at", System.currentTimeMillis() - 40 * 60000L)
      .put("first", true)
      // the gateway's suggestion from his chats (graph-tools' weekly): Close friends, named like the registry's circle
      .put("suggested", new JSONObject().put("circle", CLOSE).put("kind", "family_friends").put("reason", "weekly")
        .put("line", own("Suggested because you message {person} every week.", "Предложено: {person} — вы пишете каждую неделю.")))
      .put("line", w.has("first.waits") ? w.optString("first.waits") : CircleWords.of(ownerLang()).get("first.waits")));
  }

  /** POST /api/v1/circles/people/:id/place: each circle's list as it is and this person, as desk_todo.place checks it. */
  private static Object place (String person, JSONObject b) throws JSONException, Chains.ChainException {
    CircleLog log = log();
    if (!log.people().contains(person)) return error(404, "No such person.", "unknown_person");
    if (!log.circlesOf(person).isEmpty()) return error(409, "Already in a circle.", "placed");
    List<String> circles = new ArrayList<>();
    for (Object o : Dcbor.list(Dcbor.map(Dcbor.fromJsonValue(b), "a signed write").get("leaves"), "leaves")) {
      Map<String, Object> leaf = Dcbor.map(Dcbor.map(o, "a leaf").get("leaf"), "leaf");
      if (!"circle.members".equals(leaf.get("op"))) return error(400, "Only circle lists here.", "op_not_here");
      Map<String, Object> body = Dcbor.map(leaf.get("body"), "body");
      String c = (String) body.get("circle");
      if (!log.circles().contains(c)) return error(404, "No such circle.", "unknown_circle");
      List<String> want = new ArrayList<>(log.members(c));
      want.add(person);
      if (!new java.util.HashSet<Object>(want).equals(new java.util.HashSet<Object>(Dcbor.list(body.get("people"), "people")))) return error(422, "A list that changes someone else.", "bad_members");
      circles.add(c);
    }
    appendJson(b);
    JSONArray released = new JSONArray();
    JSONArray left = new JSONArray();
    for (int i = 0; i < firstAsks.length(); i++) {
      JSONObject f = firstAsks.getJSONObject(i);
      if (person.equals(f.optString("person"))) released = f.optJSONArray("asks");
      else left.put(f);
    }
    firstAsks = left;
    return new JSONObject().put("applied", applied()).put("person", person).put("circles", new JSONArray(circles)).put("released", released).put("words", words());
  }

  static JSONObject askersAnswer () throws JSONException {
    JSONObject o = screen("askers");
    o.put("empty", "Nobody can ask yet. Invite someone.").put("host", HOST).put("can_invite", true).put("invite_refused", JSONObject.NULL);
    CircleLog log = log();
    JSONArray people = new JSONArray();
    for (String pe : log.people()) {
      JSONArray invites = new JSONArray(), devices = new JSONArray();
      for (CircleLog.Asker a : log.askersOf(pe)) {
        // opened: the first device registered from the link (a day ago, invented); used once one is confirmed
        long openedAt = System.currentTimeMillis() - 86400000L;
        String state = a.revoked ? "revoked" : a.creds.isEmpty() ? "not_opened" : a.creds.containsValue("confirmed") ? "used" : "awaiting_confirmation";
        invites.put(new JSONObject().put("asker", a.id).put("state", state).put("expires_at", a.expiresAt)
          .put("opened_at", a.creds.isEmpty() ? JSONObject.NULL : openedAt)
          .put("line", words().optString("line.invite." + state)));   // {date} is the app's to fill, as desk-core leaves it
        String pubKey = askerPubs.get(a.id);
        for (Map.Entry<String, String> c : a.creds.entrySet()) {
          // Tomas' passkey may have been copied (invented: desk-gate refused a sign-in two hours ago), flagged until the
          // device is revoked or he is invited again (a re-invite keeps his asker id and replaces its token)
          boolean copied = AS_TOMAS.equals(a.id) && !"revoked".equals(c.getValue())
            && Proto.hx(a.id.getBytes(StandardCharsets.UTF_8)).equals(a.tokenSha);
          devices.put(new JSONObject().put("asker", a.id).put("cred_sha256", c.getKey()).put("cred_pub", pubKey == null ? JSONObject.NULL : pubKey)
            .put("state", c.getValue()).put("registered_at", System.currentTimeMillis() - (AS_DANA2.equals(a.id) ? 1 : 3) * 86400000L)
            .put("copied_at", copied ? (Object) (System.currentTimeMillis() - 2 * 3600000L) : JSONObject.NULL)
            .put("line", copied ? words().optString("line.device.copied") : words().optString("line.device." + c.getValue(), c.getValue())));
        }
      }
      people.put(new JSONObject().put("id", pe).put("circle", log.circleOf(pe) == null ? JSONObject.NULL : log.circleOf(pe)).put("registry_id", JSONObject.NULL)
        .put("names", new JSONObject().put("person", "")).put("widenings", new JSONArray()).put("invites", invites).put("devices", devices)
        .put("budgets", JSONObject.NULL).put("held", heldAsks(pe).length() > 0).put("summary", new JSONObject().put("released_days", 3).put("released_trips", 0).put("line", words().optString("line.summary").replace("{days}", "3").replace("{trips}", "0"))));
    }
    return o.put("people", people);
  }

  /** The places the demo's trips name (invented), as the owner's calendar has them: kept as they are in any language. */
  static List<String> places () {
    List<String> out = new ArrayList<>();
    for (String where : new String[] {TRIP_PLACES, STOPPED_TRIP_PLACES}) for (String p : where.split(", ")) out.add(p);
    return out;
  }

  /** Where the demo's trips are, as its calendar names them (the trip contents' place part). */
  static final String TRIP_PLACES = "Marvelia, Port Ostrin", STOPPED_TRIP_PLACES = "Velmora, Castrel";

  /** The trip the demo's Suslik found in his calendar and notes (invented: five days in Varmond), by trip_detect's kind of id. */
  static final String FOUND_TRIP = "tf_5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a";

  /** The candidate trip the demo's calendar suggests (invented: a week in Marvelia), until he confirms or deletes it. */
  private static String candidateTrip, candidateSha;

  private static void seedTrip () throws JSONException {
    candidateTrip = "tr_MARVE1IA";
    Map.Entry<String, Map<String, Object>> c = CircleLog.newContent(Circles.tripContent(day(38) + " \u2013 " + day(44) + ", " + TRIP_PLACES));
    content.put(c.getKey(), Proto.b64u(Dcbor.encode(c.getValue())));
    candidateSha = c.getKey();
  }

  /** The stopped state: a trip he confirmed (invented: a long weekend in Velmora), then Stop all release. */
  private static void seedStopped () throws Chains.ChainException {
    Map<String, String> rows = new HashMap<>();
    String sha = row(rows, Circles.tripContent(day(12) + " \u2013 " + day(15) + ", " + STOPPED_TRIP_PLACES));
    sign(l3(Circles.tripConfirm(log(), "tr_VELM0RA1", sha, false)), rows);
    sign(l3(Circles.stopAll(log())), null);
  }

  private static String contentText (String sha) {
    String row = content.get(sha);
    if (row == null) return null;
    return (String) Dcbor.map(Dcbor.decode(Proto.unb64u(row)), "row").get("text");
  }

  /** Trips: each trip.confirm in the release chain (newest per trip, deleted ones gone), then the candidate if untouched. */
  static JSONArray trips () throws JSONException {
    Map<String, Map<String, Object>> latest = new LinkedHashMap<>();
    for (byte[] raw : records.get("release")) {
      Map<String, Object> leaf = Dcbor.map(Dcbor.map(Dcbor.decode(raw), "record").get("leaf"), "leaf");
      if ("trip.confirm".equals(leaf.get("op"))) {
        Map<String, Object> body = Dcbor.map(leaf.get("body"), "body");
        latest.put((String) body.get("trip"), body);
      }
    }
    JSONArray out = new JSONArray();
    for (Map<String, Object> b : latest.values()) {
      if (Boolean.TRUE.equals(b.get("deleted"))) continue;
      String text = contentText((String) b.get("sha"));
      out.put(new JSONObject().put("id", b.get("trip")).put("sha", b.get("sha")).put("state", "confirmed").put("line", words().optString("line.trip.confirmed")));
    }
    if (candidateTrip != null && !latest.containsKey(candidateTrip)) {
      out.put(new JSONObject().put("id", candidateTrip).put("sha", candidateSha).put("state", "candidate")
        .put("line", words().optString("isThisATrip")));
    }
    // a trip Suslik found itself (suslik#247), until he says it is not right: none in the set-up states
    if (candidateTrip != null && !latest.containsKey(FOUND_TRIP)) {
      out.put(new JSONObject().put("id", FOUND_TRIP).put("sha", JSONObject.NULL).put("state", "candidate").put("from", day(20)).put("to", day(24))
        .put("country", "PT").put("city", "Varmond").put("sources", new JSONArray().put("calendar")).put("line", words().optString("line.trip.found")));
    }
    return out;
  }

  static JSONObject settings () throws JSONException {
    JSONObject o = screen("settings");
    o.put("owner_name", new JSONObject().put("value", OWNER));
    // as desk-core folds settings.set: the newest of each, else its defaults (two summaries, no quiet hours is the
    // server's; the demo starts with a night's)
    Chains.Record digest = log().state().latest("changes", "settings:digest"), quiet = log().state().latest("changes", "settings:quiet");
    Object d = digest == null ? null : digest.body().get("value"), q = quiet == null ? null : quiet.body().get("value");
    o.put("digest", d instanceof Map ? Dcbor.toJson(d) : new JSONObject().put("times", new JSONArray().put("09:00").put("19:00")));
    o.put("quiet", quiet == null ? new JSONObject().put("from", "22:00").put("to", "08:00") : q instanceof Map ? Dcbor.toJson(q) : JSONObject.NULL);
    o.put("delivery", "slots").put("send_now_line", words().getString("delivery.nowUnavailable"));
    o.put("urgent", new JSONArray().put(CLOSE));
    o.put("wording", new JSONArray());
    // the server words each calendar's, trip's and the asker address's line (core words); empty: none read yet
    JSONArray cals = new JSONArray();
    if (!"empty".equals(state)) {
      cals.put(new JSONObject().put("id", HOME).put("class", "mine").put("line", words().optString("calendar.mine")));
      Chains.Record c = log().state().latest("changes", "calendar:" + ROWING);
      if (c != null) cals.put(new JSONObject().put("id", ROWING).put("class", c.body().get("class")).put("line", words().optString("calendar." + c.body().get("class"))));
    }
    o.put("calendars", cals);
    o.put("segments", new JSONObject().put("tz", "Europe/Lisbon").put("days", new JSONArray()));
    o.put("trips", trips());
    o.put("budgets", new JSONObject());
    o.put("asker_host", new JSONObject().put("name", HOST).put("can_set", false).put("line", words().optString("line.askerHost").replace("{host}", HOST)));
    o.put("auto_explainer", new JSONObject().put("title", "Answer automatically").put("text", "An automatic answer is marked as automatic on the asker's page, so an answer that waits for you tells them something stopped it."));
    return o;
  }

  static JSONObject autoAnswer (String circle) throws JSONException {
    JSONObject o = screen("auto");
    o.put("explainer", words().optString("auto.explainer"));
    CircleLog log = log();
    JSONArray rows = new JSONArray();
    int k = 0;
    for (String intent : new String[] {"availability", "whereabouts", "plans", "meeting_request", "recommendation"}) {
      boolean allowed = !AskCard.QUOTE_INTENTS.contains(intent);
      int unedited = allowed ? new int[] {22, 7, 3, 0}[k++] : 0;
      rows.put(new JSONObject().put("intent", intent).put("on", log.autoOn(circle, intent)).put("allowed", allowed).put("unedited_in_row", unedited)
        .put("recommended", unedited >= 20).put("line", allowed ? unedited + " of the recommended 20 unedited sends in a row" : "Quotes are never sent automatically."));
    }
    return o.put("rows", rows);
  }

  /** The world being made has neither his name nor his home time zone. */
  private static boolean unnamed;

  /** The enrol world's server takes the one-tap set-up (suslik#248's app path): enrolApp, enrolAppSlow. */
  /**
   * A new recovery code as Settings ▸ Approvers shows it once New recovery code made it (the demo's capture
   * approversNewCode): signed by the demo's recovery key, made at {@link #setUpMaterial}'s light cost.
   */
  public static Enrolment.Rotation newCode (CircleLog log) {
    return Enrolment.rotation(log, new java.util.ArrayList<>(), Proto.keyId(pub("recovery")), new java.util.HashMap<>(), System.currentTimeMillis(), setUpMaterial());
  }

  /**
   * The demo's set-up keys (only while the demo runs): the same keys and code, the code's key derived at a small cost,
   * so the emulator shows the code in a moment. A real set-up derives it at {@link Recovery}'s own cost.
   */
  public static Enrolment.Material setUpMaterial () {
    return Enrolment.material(1, 1024);
  }

  private static boolean appPath () {
    return state.startsWith("enrolApp");
  }

  /** The genesis the enrol world's server takes ({@link SetUp#FORM}). */
  private static int enrolForm = SetUp.FORM;

  /** The enrol world on a server older (enrolOldServer) or newer (enrolNewServer) than the app; enrolAgain brings it to the app's. */
  private static boolean enrolForm (int form) {
    enabled = true;
    reset("enrol");
    enrolForm = form;
    return true;
  }

  /** The set-up's terminal (nothing else changes): its code has run out (enrolEnded), or it was started again (enrolAgain). */
  private static boolean enrolRun (boolean waits) {
    seed();
    if (genesis != null) return false;
    genesisState = waits ? "waiting" : "expired";
    enrolForm = SetUp.FORM;
    pendingBundle = null;
    return true;
  }
}

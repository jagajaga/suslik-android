/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The first set-up on this device, step by step (docs/CIRCLES.md §8.2; suslik docs/API.md "The state, and the genesis").
 * The terminal's code runs out after 15 minutes, and writing the recovery code down can take longer. So the two are apart:
 * a new terminal code goes on with the recovery code he wrote down, and the bundle is made and dated when it is sent, on a
 * state the server has just given.
 *
 * The recovery code and the recovery approver key are only ever in this object, and gone with it ({@link #close}). On the
 * phone is kept what tells that code from another one, the salt and the recovery public key it gives with it (both public:
 * the blob and the genesis carry them), and the fingerprint of every bundle sent, since the answer to one may be lost.
 * After a day the code on his paper no longer counts. The fingerprints stay until the server says what became of the
 * bundles: one may have been confirmed at the terminal, and then this device is an approver that has yet to pin it.
 */
public final class SetUp {
  public static final long KEPT_MS = 24L * 3600_000;
  /** The genesis this app makes: 2 names each device's key-agreement key by hash. A server that does not say takes the old one. */
  public static final int FORM = 2;
  /** How long one bundle is sent again as it is: well inside the 10 minutes the server takes its time for. */
  static final long BUNDLE_FRESH_MS = 5 * 60_000L;

  /** Where the phone keeps it. */
  public interface Keep {
    String read ();
    /** On disk when it returns true; null: nothing is kept any more. */
    boolean write (String json);
    /** The audit key in its usual place, beside those kept there; false when it could not be. */
    boolean auditSeed (byte[] seed);
  }

  public enum Step {
    /** The terminal's code is scanned or typed. */
    START,
    /** The server takes an older genesis than this app makes, or a newer one: nothing is made, shown or kept. */
    UPDATE_SERVER, UPDATE_APP,
    /** A server with no terminal: he decides whether to trust its keys. */
    TOFU,
    /** The recovery code is being made: {@link #made}. */
    MAKING,
    /** He has a recovery code on paper from before the app was closed: {@link #fromPaper}, or {@link #makeNew}. */
    PAPER,
    /** The recovery code is shown, until he says he saved it: {@link #saved}. */
    CODE,
    /** Everything is here: a fresh answer ({@link #answered}), then {@link #post}. */
    READY,
    /** The terminal's code has run out, or it refused: a new one goes on with the same recovery code. */
    ENDED,
    /** The server has the bundle: he compares the fingerprint with the terminal's. */
    SENT,
    /** The server's genesis is the one this device sent: {@link #finished}. */
    DONE
  }

  /** What the phone keeps: nothing in it opens or signs anything. */
  private static final class Kept {
    final byte[] salt;
    final String recoveryPub;
    final long madeAt;
    /** Fingerprint → the terminal session it was sent to ("" on the app path), oldest first. */
    final Map<String, String> sent;
    /** Over a day old: only for what was {@link #sent}. */
    final boolean old;

    Kept (byte[] salt, String recoveryPub, long madeAt, Map<String, String> sent, boolean old) {
      this.old = old;
      this.salt = salt;
      this.recoveryPub = recoveryPub;
      this.madeAt = madeAt;
      this.sent = sent;
    }

    static Kept read (String json, long nowMs) {
      if (json == null || json.isEmpty()) return null;
      try {
        JSONObject o = new JSONObject(json);
        byte[] salt = Proto.unb64u(o.getString("salt"));
        long at = o.getLong("made_at");
        boolean old = Math.abs(nowMs - at) > KEPT_MS;
        if (salt.length != 16 || o.getString("recovery_pub").isEmpty()) return null;
        Map<String, String> sent = new LinkedHashMap<>();
        JSONArray a = o.getJSONArray("sent");
        for (int i = 0; i < a.length(); i++) sent.put(a.getJSONArray(i).getString(0), a.getJSONArray(i).getString(1));
        return new Kept(salt, o.getString("recovery_pub"), at, sent, old);
      } catch (JSONException | ProtoException | IllegalArgumentException e) {
        return null;
      }
    }

    String json () {
      JSONArray a = new JSONArray();
      for (Map.Entry<String, String> e : sent.entrySet()) a.put(new JSONArray().put(e.getKey()).put(e.getValue()));
      try {
        return new JSONObject().put("salt", Proto.b64u(salt)).put("recovery_pub", recoveryPub).put("made_at", madeAt).put("sent", a).toString();
      } catch (JSONException e) {
        throw new IllegalStateException(e);
      }
    }

    Kept sending (String fingerprint, String session) {
      Map<String, String> now = new LinkedHashMap<>(sent);
      now.remove(fingerprint);
      now.put(fingerprint, session);
      return new Kept(salt, recoveryPub, madeAt, now, old);
    }

    /** The last bundle that went to [session], or null. */
    String sentTo (String session) {
      String fp = null;
      for (Map.Entry<String, String> e : sent.entrySet()) if (e.getValue().equals(session)) fp = e.getKey();
      return fp;
    }
  }

  private final Keep keep;
  private Kept kept;
  private Step step = Step.START;
  private JSONObject genesis = new JSONObject();

  /** What the code (or his trust) pinned: the secret, the session it belongs to, the components. */
  private byte[] secret;
  private String session;
  private Map<String, Object> components;
  private boolean trusted;

  private Enrolment.Material material;
  private boolean writtenDown;

  private Map<String, Object> bundle;
  private long bundleAt;
  private String bundleFor;

  private boolean oldCode, mismatch;

  public SetUp (Keep keep, long nowMs) {
    this.keep = keep;
    String json = keep.read();
    kept = Kept.read(json, nowMs);
    if (kept == null && json != null) keep.write(null);
  }

  public Step step () {
    return step;
  }

  /** The server's last answer. */
  public JSONObject genesis () {
    return genesis;
  }

  /** Whether a recovery code he wrote down still counts, on paper or here. */
  public boolean hasCode () {
    return material != null ? writtenDown : kept != null && !kept.old;
  }

  /** Whether the page says the terminal's code has run out, rather than the server's own line about the state. */
  public boolean codeEnded () {
    if (step != Step.ENDED && step != Step.START) return false;
    String st = state();
    return oldCode || step == Step.ENDED && !"refused".equals(st) && !"waiting".equals(st);
  }

  /** True once when the server's keys or its genesis are not the ones this device has (genesis.mismatch). */
  public boolean takeMismatch () {
    boolean was = mismatch;
    mismatch = false;
    return was;
  }

  /** The recovery code to show, or null. */
  public String code () {
    return step == Step.CODE ? material.typedCode() : null;
  }

  /** The fingerprint to compare with the terminal's, or the one to pin when done; null before one was sent. */
  public String fingerprint () {
    if (kept == null) return null;
    if (step == Step.DONE) return str("fingerprint");
    return step == Step.SENT ? kept.sentTo(sessionOf()) : null;
  }

  // ------------------------------------------------------------------------------------------ the server's state

  /**
   * Whether the genesis answer [g] offers the one-tap set-up now (suslik#248, API.md "The app path"): the app path, waiting,
   * with its fresh secret, in the form this app makes. Else the set-up goes by the terminal, or says what needs an update.
   */
  public static boolean oneTap (JSONObject g) {
    return g != null && "app".equals(g.opt("path")) && "waiting".equals(g.opt("state")) && g.opt("tofu_secret") instanceof String
      && g.optInt("form", 1) == FORM;
  }

  /** The server's state as it is now: on opening the page, before a bundle goes out, and every 2 s after. */
  public Step answered (JSONObject g) {
    genesis = g;
    switch (state()) {
      case "done":
        if (kept != null && kept.sent.containsKey(str("fingerprint"))) return step = Step.DONE;
        // set up by someone else: what was begun here goes nowhere, and a bundle of ours was not the one taken
        mismatch |= step == Step.SENT;
        forget();
        return step = Step.START;
      case "received": case "confirmed":
        if (kept != null && kept.sentTo(sessionOf()) != null) return step = Step.SENT;
        break;
      default:
        // a day old: the code on his paper is void, and no bundle of then waits at a terminal or was taken
        if (kept != null && kept.old) forget();
        break;
    }
    Step other = otherForm();
    // the code he is writing down stays in view: it is said when he is done with it
    if (other != null && step != Step.CODE) return step = other;
    switch (step) {
      case START: case TOFU: case UPDATE_SERVER: case UPDATE_APP:
        return step = appPath() && waiting() ? Step.TOFU : Step.START;
      case READY:
        return step = ready();
      case SENT:
        return step = material != null ? ready() : Step.START;
      default:
        return step;     // he is reading or writing: what has ended is said when he is done with it
    }
  }

  private Step otherForm () {
    int form = genesis.optInt("form", 1);
    return form < FORM ? Step.UPDATE_SERVER : form > FORM ? Step.UPDATE_APP : null;
  }

  /** Whether the bundle can go to the server as it answered just now. */
  private Step ready () {
    if (!trusted) return waiting() && session.equals(sessionOf()) ? Step.READY : Step.ENDED;
    if (!waiting()) return Step.START;
    // the app path's secret is the server's and changes every 15 minutes; its keys are the ones he trusted, or he is asked again
    if (components.equals(served())) return Step.READY;
    mismatch = true;
    return Step.TOFU;
  }

  private boolean waiting () {
    return "waiting".equals(state());
  }

  private boolean appPath () {
    return "app".equals(str("path"));
  }

  private String state () {
    String s = str("state");
    return s == null ? "" : s;
  }

  private String sessionOf () {
    String s = str("session");
    return s == null ? "" : s;
  }

  private String str (String key) {
    return genesis.opt(key) instanceof String ? (String) genesis.opt(key) : null;
  }

  private Map<String, Object> served () {
    JSONObject c = genesis.optJSONObject("components");
    return c == null ? null : Dcbor.map(Dcbor.fromJsonValue(c), "components");
  }

  // ------------------------------------------------------------------------------------------ the code from the terminal

  /**
   * The terminal's code, scanned or typed, against an answer fetched after it was: the components are pinned from the
   * code, never from the answer. False: they do not match it ({@link #takeMismatch}), and nothing changes. A QR of an
   * earlier run has the right keys and another secret: it is not sent, which would use up the run that waits now.
   */
  public boolean took (Enrolment.Code code, JSONObject g) {
    if (step != Step.START && step != Step.ENDED) return false;
    oldCode = false;
    answered(g);
    if (step != Step.START && step != Step.ENDED) return true;
    if (!waiting()) {
      oldCode = !"refused".equals(state()) && !"done".equals(state());
      return true;
    }
    Map<String, Object> comps = served();
    String mac = str("components_mac");
    if (!Enrolment.componentsMatch(code, comps, mac)) {
      mismatch = true;
      return false;
    }
    if (mac != null && !Enrolment.macOk(Enrolment.componentsMac(code.secret, comps), mac)) {
      oldCode = true;
      return true;
    }
    pin(code.secret, comps, false);
    return true;
  }

  /** He trusts the server's keys as they are (a server with no terminal). */
  public void trust () {
    if (step != Step.TOFU) return;
    String s = str("tofu_secret");
    Map<String, Object> comps = served();
    if (s == null || !Enrolment.componentsMatch(new Enrolment.Code(new byte[0], comps == null ? "" : Enrolment.componentsHash(comps)), comps, null)) return;
    pin(Proto.unb64u(s), comps, true);
  }

  private void pin (byte[] secret, Map<String, Object> comps, boolean trusted) {
    this.secret = secret;
    this.components = comps;
    this.trusted = trusted;
    session = sessionOf();
    step = material == null ? kept == null ? Step.MAKING : Step.PAPER : writtenDown ? Step.READY : Step.CODE;
  }

  /** He would rather use the terminal than trust. */
  public void decline () {
    if (step == Step.TOFU) step = Step.START;
  }

  // ------------------------------------------------------------------------------------------ the recovery code

  /** A new recovery code ({@link Enrolment#material()}, made off the main thread): shown now, its public side kept first. */
  public void made (Enrolment.Material m, long nowMs) {
    if (step != Step.MAKING) return;
    material = m;
    writtenDown = false;
    kept = new Kept(m.blobSalt, m.derived.recoveryPub(), nowMs, new LinkedHashMap<>(), false);
    keep.write(kept.json());
    step = Step.CODE;
  }

  /**
   * He saved the code shown, somewhere safe (his tick; design 05, decision D3: it is never typed back). Only now can the
   * bundle go: the genesis it sends holds the blob this code opens.
   */
  public boolean saved () {
    if (step != Step.CODE) return false;
    writtenDown = true;
    step = Step.READY;
    return true;
  }

  /**
   * The keys again from the code as he typed it off his paper, or null when it is not that code. Argon2id at the
   * protocol's cost: run it off the main thread, then {@link #written}.
   */
  public Enrolment.Material fromPaper (String typed) {
    return fromPaper(typed, Recovery.T, Recovery.M_KIB);
  }

  Enrolment.Material fromPaper (String typed, int t, int mKib) {
    Kept k = kept;
    byte[] code;
    try {
      code = Proto.untypedCode(typed);
    } catch (RuntimeException e) {
      return null;
    }
    if (k == null || code.length != 16) return null;
    Enrolment.Material m = Enrolment.material(code, k.salt, t, mKib);
    return k.recoveryPub.equals(m.derived.recoveryPub()) ? m : null;
  }

  /** The keys {@link #fromPaper} gave. */
  public void written (Enrolment.Material m) {
    if (step != Step.PAPER || !kept.recoveryPub.equals(m.derived.recoveryPub())) return;
    material = m;
    writtenDown = true;
    step = Step.READY;
  }

  /** The code on his paper is void: a new one is made. */
  public void makeNew () {
    if (step == Step.PAPER) step = Step.MAKING;
  }

  // ------------------------------------------------------------------------------------------ the bundle

  /**
   * What is posted to {@link Circles#GENESIS}, dated [tsMs], or null when this phone could not keep what it needs first:
   * the audit key and the bundle's fingerprint are on it before the bundle goes out. The same bundle goes again while it
   * is fresh; [again] makes a new one (the server's clock refused the first).
   */
  public String post (String approverPub, String agreePub, long tsMs, boolean again) {
    if (step != Step.READY || !waiting()) return null;
    byte[] under = trusted && str("tofu_secret") != null ? Proto.unb64u(str("tofu_secret")) : secret;
    String to = Proto.hx(under) + approverPub + agreePub;
    if (bundle == null || again || !to.equals(bundleFor) || tsMs - bundleAt < 0 || tsMs - bundleAt >= BUNDLE_FRESH_MS) {
      bundle = Enrolment.bundle(under, approverPub, agreePub, material, components, tsMs);
      bundleAt = tsMs;
      bundleFor = to;
    }
    Kept next = kept.sending(Enrolment.fingerprint(bundle), sessionOf());
    if (!keep.auditSeed(material.auditSeed) || !keep.write(next.json())) return null;
    kept = next;
    try {
      return new JSONObject().put("session", genesis.opt("session")).put("bundle", Dcbor.toJson(bundle)).put("blob", Proto.b64u(material.blobBytes))
        .put("agree_pubs", new JSONObject(Enrolment.agreePubs(approverPub, agreePub))).toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Done and pinned: nothing of it stays. */
  public void finished () {
    forget();
  }

  private void forget () {
    close();
    if (kept != null) keep.write(null);
    kept = null;
  }

  /** The page is gone: so are the recovery code and the recovery approver key. */
  public void close () {
    if (material != null) {
      Arrays.fill(material.recoveryCode, (byte) 0);
      Arrays.fill(material.recoveryApprover, (byte) 0);
    }
    material = null;
    bundle = null;
    writtenDown = false;
  }
}

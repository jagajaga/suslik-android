/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import me.jagajaga.suslik.core.circles.SetUp.Step;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The first set-up against a server that does what suslik's frontdesk/genesis.py does: one terminal run at a time, each
 * with its own secret and 15 minutes; a bundle taken once, dated within 10 minutes; the HMAC checked at the terminal; the
 * genesis written once. Pauses, codes that ran out, a refusal, a lost answer, the app closed in between.
 */
// feature: approvers.manage, approvers.recovery
public class SetUpTest {
  static final long MIN = 60_000L, HOUR = 60 * MIN;
  static final int T = 1, M = 1024;
  static final String PUB = DemoCircles.devicePub(), AGREE = Seal.pub(DemoCircles.deviceAgreeSeed());

  static final class Server {
    long now = 1_790_000_000_000L;
    boolean app;
    Map<String, Object> components = DemoCircles.components();
    String session, state = "none", fingerprint;
    byte[] secret;
    long until;
    int runs, posts;
    Integer form = SetUp.FORM;
    JSONObject inbox;
    byte[] genesis, blob;

    /** ./install module login circles: the QR's text. */
    String login () {
      session = "es_" + ++runs;
      state = "waiting";
      inbox = null;
      secret = Proto.random(16);
      until = now + 15 * MIN;
      return Enrolment.QR_PREFIX + Proto.typedCode(secret) + ":" + Enrolment.componentsHash(components);
    }

    JSONObject get () throws Exception {
      JSONObject o = new JSONObject().put("path", app ? "app" : "terminal").put("session", JSONObject.NULL).put("components", JSONObject.NULL)
        .put("components_mac", JSONObject.NULL).put("tofu_secret", JSONObject.NULL).put("fingerprint", JSONObject.NULL);
      if (form != null) o.put("form", form);
      if (genesis != null) return o.put("state", "done").put("fingerprint", Proto.fingerprint(genesis));
      if (app) {
        if (secret == null || until <= now) {
          secret = Proto.random(16);
          until = now + 15 * MIN;
        }
        return o.put("state", "waiting").put("components", new JSONObject(components)).put("tofu_secret", Proto.b64u(secret));
      }
      if (session == null) return o.put("state", "none");
      String st = "waiting".equals(state) && inbox != null ? "received" : "waiting".equals(state) && until <= now ? "expired" : state;
      return o.put("state", st).put("session", session).put("components", new JSONObject(components)).put("components_mac", Enrolment.componentsMac(secret, components));
    }

    /** The answer, or the refusal's code. */
    Object post (String body) throws Exception {
      posts++;
      if (genesis != null) return "anchored";
      JSONObject b = new JSONObject(body);
      Map<String, Object> bundle = Dcbor.map(Dcbor.fromJsonValue(b.getJSONObject("bundle")), "bundle");
      if (!app && (!"waiting".equals(get().getString("state")) || !session.equals(b.opt("session")))) return "no_session";
      long ts = (Long) bundle.get("ts");
      if (ts < now - 10 * MIN || ts > now + 2 * MIN) return "clock";
      if (app) {
        if (!Proto.genesisMac(secret, bundle).equals(bundle.get("hmac"))) return "bad_bundle";
        write(b);
        return get();
      }
      inbox = b;
      return get().put("fingerprint", Enrolment.fingerprint(bundle));
    }

    /** The terminal reads the bundle: false when it refuses it. [yes]: he says the number is the same. */
    boolean terminal (boolean yes) throws Exception {
      Map<String, Object> bundle = Dcbor.map(Dcbor.fromJsonValue(inbox.getJSONObject("bundle")), "bundle");
      boolean ok = yes && Proto.genesisMac(secret, bundle).equals(bundle.get("hmac"));
      if (ok) write(inbox);
      else state = "refused";
      inbox = null;
      return ok;
    }

    private void write (JSONObject b) throws Exception {
      Map<String, Object> bundle = Dcbor.map(Dcbor.fromJsonValue(b.getJSONObject("bundle")), "bundle");
      byte[] g = Dcbor.encode(bundle);
      Chains.checkGenesis(g);
      blob = Proto.unb64u(b.getString("blob"));
      assertEquals(Proto.hx(blob), bundle.get("blob_sha256"));
      assertEquals(AuditKeys.agreeSha(AGREE), AuditKeys.agreeSha(b.getJSONObject("agree_pubs").getString(Proto.keyId(PUB))));
      genesis = g;
    }
  }

  /** The phone: what it keeps outlives the app. */
  static final class Phone implements SetUp.Keep {
    String kept;
    final List<String> everKept = new ArrayList<>();
    final List<byte[]> seeds = new ArrayList<>();
    boolean diskFull;

    @Override public String read () {
      return kept;
    }

    @Override public boolean write (String json) {
      if (diskFull) return false;
      kept = json;
      if (json != null) everKept.add(json);
      return true;
    }

    @Override public boolean auditSeed (byte[] seed) {
      if (diskFull) return false;
      seeds.add(seed.clone());
      return true;
    }
  }

  final Server server = new Server();
  final Phone phone = new Phone();
  SetUp s = new SetUp(phone, server.now);

  /** The app closed and opened again. */
  Step reopen () throws Exception {
    s.close();
    s = new SetUp(phone, server.now);
    return s.answered(server.get());
  }

  Step scan (String qr) throws Exception {
    s.took(Enrolment.parse(qr), server.get());
    return s.step();
  }

  String make () {
    assertEquals(Step.MAKING, s.step());
    s.made(Enrolment.material(T, M), server.now);
    assertEquals(Step.CODE, s.step());
    return s.code();
  }

  /** As the page does: the state first, then the bundle. [lost]: the server takes it and the answer never comes. */
  Object send (boolean lost) throws Exception {
    if (s.answered(server.get()) != Step.READY) return s.step();
    String body = s.post(PUB, AGREE, server.now, false);
    assertNotNull(body);
    Object a = server.post(body);
    if (a instanceof JSONObject && !lost) s.answered((JSONObject) a);
    return a instanceof JSONObject ? s.step() : a;
  }

  void finish (String code) throws Exception {
    assertEquals(Step.SENT, s.step());
    assertEquals("the number the terminal shows", Enrolment.fingerprint(Dcbor.map(Dcbor.fromJsonValue(server.inbox.getJSONObject("bundle")), "bundle")), s.fingerprint());
    assertTrue(server.terminal(true));
    assertEquals(Step.DONE, s.answered(server.get()));
    done(code);
  }

  /** The paper's code opens what the server has, with the audit key this phone kept; nothing else is kept. */
  void done (String code) throws Exception {
    assertEquals(Proto.fingerprint(server.genesis), s.fingerprint());
    s.finished();
    assertNull(phone.kept);
    Map<String, Object> blob = Dcbor.map(Dcbor.decode(server.blob), "the blob");
    Recovery.Contents c = Recovery.open(Recovery.derived(Proto.untypedCode(code), Recovery.blobSalt(blob), T, M), blob);
    Map<String, Object> g = Dcbor.map(Dcbor.decode(server.genesis), "the genesis");
    boolean opens = false;
    for (byte[] seed : phone.seeds) opens |= Seal.pub(seed).equals(g.get("audit_pub"));
    assertTrue("the audit key is on this phone", opens);
    assertEquals(g.get("audit_pub"), Seal.pub(c.auditSeeds.get(0)));
    neverKept(code, c.recoveryApprover);
  }

  void neverKept (String code, byte[] approver) {
    byte[] raw = Proto.untypedCode(code);
    for (String k : phone.everKept) {
      String up = k.toUpperCase(java.util.Locale.ROOT);
      for (String secret : new String[] {code, Proto.b64u(raw), Proto.hex(raw), Proto.b64u(approver), Proto.hex(approver)})
        assertFalse("a secret was kept", up.contains(secret.toUpperCase(java.util.Locale.ROOT)));
    }
  }

  @Test public void atOnce () throws Exception {
    assertEquals(Step.START, s.answered(server.get()));
    assertEquals(Step.MAKING, scan(server.login()));
    String code = make();
    assertEquals(Step.CODE, s.step());
    assertTrue("his tick: nothing typed back", s.saved());
    assertFalse("once", s.saved());
    assertNull("not shown any more", s.code());
    assertEquals(Step.SENT, send(false));
    finish(code);
  }

  /** 15 minutes and 2 hours with the code on paper: a new terminal code, the same recovery code, a bundle dated then. */
  @Test public void aPauseLongerThanTheTerminalsCode () throws Exception {
    for (long pause : new long[] {15 * MIN, 2 * HOUR}) {
      server.genesis = null;
      s = new SetUp(phone, server.now);
      scan(server.login());
      String code = make();
      server.now += pause;
      assertEquals("he is still writing it down", Step.CODE, s.answered(server.get()));
      assertTrue(s.saved());
      assertEquals(Step.ENDED, send(false));
      assertTrue(s.codeEnded() && s.hasCode());
      assertEquals("nothing went to a run that is over", 0, server.posts);
      assertEquals("straight on, with nothing to write again", Step.READY, scan(server.login()));
      assertEquals(Step.SENT, send(false));
      assertEquals(server.now, server.inbox.getJSONObject("bundle").getLong("ts"));
      finish(code);
      server.posts = 0;
    }
  }

  @Test public void theCodeRunsOutTwice () throws Exception {
    scan(server.login());
    String code = make();
    server.now += 16 * MIN;
    s.saved();
    assertEquals(Step.ENDED, send(false));
    String second = server.login();
    server.now += 20 * MIN;
    assertEquals("the second one is over too", Step.ENDED, scan(second));
    assertTrue(s.codeEnded());
    String third = server.login();
    assertEquals("the second one's QR, and a run that waits", Step.ENDED, scan(second));
    assertTrue("an old code is not sent: it would use up the run that waits", s.codeEnded() && !s.takeMismatch());
    assertEquals("waiting", server.get().getString("state"));
    assertEquals(Step.READY, scan(third));
    assertEquals(Step.SENT, send(false));
    finish(code);
  }

  /** The terminal was started again while he wrote: the bundle of the old run would only use the new one up. */
  @Test public void theTerminalWasStartedAgainMeanwhile () throws Exception {
    scan(server.login());
    String code = make();
    server.now += 16 * MIN;
    String second = server.login();
    s.saved();
    assertEquals(Step.ENDED, send(false));
    assertFalse("the new run waits: the server's own line says to scan it", s.codeEnded());
    assertEquals(0, server.posts);
    assertEquals(Step.READY, scan(second));
    send(false);
    finish(code);
  }

  @Test public void theCodeRunsOutBeforeHeScansIt () throws Exception {
    String first = server.login();
    server.now += 16 * MIN;
    assertEquals(Step.START, scan(first));
    assertTrue(s.codeEnded());
    assertFalse("there is no recovery code yet", s.hasCode());
    assertEquals(Step.MAKING, scan(server.login()));
    assertFalse(s.codeEnded());
  }

  /** Keys that are not the code's stop it before anything is made or sent. */
  @Test public void anotherServersKeys () throws Exception {
    String qr = server.login();
    server.components.put("desk-core", DemoCircles.devicePub());
    assertFalse(s.took(Enrolment.parse(qr), server.get()));
    assertTrue(s.takeMismatch());
    assertFalse("said once", s.takeMismatch());
    assertEquals(Step.START, s.step());
    server.components = DemoCircles.components();
    assertFalse("a typed code of another run", s.took(Enrolment.parse(Proto.typedCode(Proto.random(16))), server.get()));
    assertTrue(s.takeMismatch());
    assertNull("nothing was made", phone.kept);
  }

  /** The terminal finds the HMAC wrong, or he says the number is another one: a new run, the same recovery code. */
  @Test public void theTerminalRefuses () throws Exception {
    scan(server.login());
    String code = make();
    s.saved();
    server.now += MIN;
    assertEquals(Step.SENT, send(false));
    server.secret = Proto.random(16);      // the terminal holds another secret: this HMAC is wrong
    assertFalse(server.terminal(true));
    assertEquals(Step.ENDED, s.answered(server.get()));
    assertFalse("the server's own line says it refused", s.codeEnded());
    assertTrue(s.hasCode());
    assertEquals(Step.READY, scan(server.login()));
    assertEquals(Step.SENT, send(false));
    assertFalse(server.terminal(false));
    assertEquals(Step.ENDED, s.answered(server.get()));
    assertEquals(Step.READY, scan(server.login()));
    assertEquals(Step.SENT, send(false));
    finish(code);
  }

  @Test public void setUpAlready () throws Exception {
    scan(server.login());
    String code = make();
    s.saved();
    SetUp other = new SetUp(new Phone(), server.now);
    other.took(Enrolment.parse(Enrolment.QR_PREFIX + Proto.typedCode(server.secret) + ":" + Enrolment.componentsHash(server.components)), server.get());
    other.made(Enrolment.material(T, M), server.now);
    other.saved();
    server.post(other.post(PUB, AGREE, server.now, false));
    assertEquals("another bundle waits at the terminal: ours is not sent over it", Step.ENDED, send(false));
    server.terminal(true);
    assertEquals(Step.START, s.answered(server.get()));
    assertFalse("nothing of ours was sent", s.takeMismatch());
    assertFalse(s.hasCode());
    assertNull(phone.kept);
    assertEquals(1, server.posts);
  }

  /** A genesis that is not the bundle this phone sent is never pinned. */
  @Test public void anotherGenesisThanTheOneSent () throws Exception {
    scan(server.login());
    make();
    s.saved();
    send(false);
    server.genesis = Dcbor.encode(Enrolment.bundle(server.secret, PUB, AGREE, Enrolment.material(T, M), server.components, server.now));
    assertEquals(Step.START, s.answered(server.get()));
    assertTrue(s.takeMismatch());
    assertNull(s.fingerprint());
  }

  @Test public void theAnswerIsLost () throws Exception {
    scan(server.login());
    String code = make();
    s.saved();
    assertEquals(Step.READY, send(true));
    assertEquals("the state tells it arrived", Step.SENT, send(false));
    assertEquals("and it is not sent twice", 1, server.posts);
    finish(code);
  }

  /** The answer lost and the app closed: found again at the next start, waiting at the terminal or done by then. */
  @Test public void theAnswerIsLostAndTheAppClosed () throws Exception {
    for (boolean doneMeanwhile : new boolean[] {false, true}) {
      server.genesis = null;
      s = new SetUp(phone, server.now);
      scan(server.login());
      String code = make();
      s.saved();
      send(true);
      if (doneMeanwhile) {
        server.terminal(true);
        server.now += HOUR;
        assertEquals(Step.DONE, reopen());
        done(code);
      } else {
        assertEquals(Step.SENT, reopen());
        finish(code);
      }
    }
  }

  /** The app closed with the code on paper: typed again, or a new one made and the paper void. */
  @Test public void fromHisPaper () throws Exception {
    scan(server.login());
    String code = make();
    assertEquals(Step.START, reopen());
    assertTrue(s.hasCode());
    assertEquals(Step.PAPER, scan(server.login()));
    assertNull("another code", s.fromPaper(Proto.typedCode(Proto.random(16)), T, M));
    assertNull("no code", s.fromPaper("hello", T, M));
    s.written(s.fromPaper(Proto.groupedCode(code), T, M));
    assertEquals(Step.READY, s.step());
    assertEquals(Step.SENT, send(false));
    finish(code);

    server.genesis = null;
    s = new SetUp(phone, server.now);
    scan(server.login());
    String old = make();
    reopen();
    scan(server.login());
    s.makeNew();
    String fresh = make();
    assertNotEquals(old, fresh);
    s.saved();
    send(false);
    finish(fresh);
  }

  /** A bundle refused at the terminal after the app was closed: the paper goes on with a new run. */
  @Test public void refusedAfterTheAppWasClosed () throws Exception {
    scan(server.login());
    String code = make();
    s.saved();
    send(false);
    assertEquals(Step.SENT, reopen());
    server.terminal(false);
    assertEquals(Step.START, s.answered(server.get()));
    assertEquals(Step.PAPER, scan(server.login()));
    s.written(s.fromPaper(code, T, M));
    send(false);
    finish(code);
  }

  @Test public void nothingIsKeptAfterADay () throws Exception {
    scan(server.login());
    make();
    server.now += SetUp.KEPT_MS;
    reopen();
    assertTrue("a day to the minute", s.hasCode());
    server.now += 1;
    reopen();
    assertFalse(s.hasCode());
    assertNull(phone.kept);
    for (String junk : new String[] {"", "{", "{}", "[]", "{\"salt\":\"*\",\"recovery_pub\":\"x\",\"made_at\":1,\"sent\":[]}"}) {
      phone.kept = junk;
      assertFalse(new SetUp(phone, server.now).hasCode());
      assertNull(phone.kept);
    }
  }

  /**
   * Confirmed at the terminal, and the app opened over a day later: this device is on the chain, which takes a key once,
   * so adding it again would never do. The fingerprint it kept proves the genesis is its own.
   */
  @Test public void confirmedAndOpenedAfterADay () throws Exception {
    scan(server.login());
    String code = make();
    s.saved();
    send(true);
    server.now += 5 * MIN;
    server.terminal(true);
    server.now += 3 * SetUp.KEPT_MS;
    assertEquals(Step.DONE, reopen());
    done(code);
  }

  /** The terminal still asks whether the number is the same, over a day later. */
  @Test public void stillAtTheTerminalAfterADay () throws Exception {
    scan(server.login());
    String code = make();
    s.saved();
    send(false);
    server.now += 2 * SetUp.KEPT_MS;
    assertEquals(Step.SENT, reopen());
    assertFalse("the paper no longer counts", s.hasCode());
    finish(code);
  }

  /** Sent and not taken: after a day nothing of it stays, and the paper is void. */
  @Test public void refusedAndOpenedAfterADay () throws Exception {
    scan(server.login());
    make();
    s.saved();
    send(false);
    server.terminal(false);
    server.now += 2 * SetUp.KEPT_MS;
    assertEquals(Step.START, reopen());
    assertFalse(s.hasCode());
    assertNull(phone.kept);
    assertEquals(Step.MAKING, scan(server.login()));
  }

  /** A genesis the server names is not this device's for naming its key: only one it sent is, or one he proves. */
  @Test public void aGenesisWithThisKeyThatItNeverSent () throws Exception {
    for (long later : new long[] {0, 2 * SetUp.KEPT_MS}) {
      server.genesis = null;
      s = new SetUp(phone, server.now);
      scan(server.login());
      make();
      s.saved();
      send(true);
      server.genesis = Dcbor.encode(Enrolment.bundle(server.secret, PUB, AGREE, Enrolment.material(T, M), server.components, server.now));
      server.now += later;
      assertEquals(Step.START, reopen());
      assertNull(s.fingerprint());
      assertNull(phone.kept);
    }
    assertEquals("nor with nothing kept", Step.START, reopen());
  }

  /** The phone's clock is off: the server's time dates it once more, as a new bundle. */
  @Test public void thePhonesClockIsOff () throws Exception {
    scan(server.login());
    String code = make();
    s.saved();
    s.answered(server.get());
    assertEquals("clock", server.post(s.post(PUB, AGREE, server.now - HOUR, false)));
    assertTrue(server.post(s.post(PUB, AGREE, server.now, true)) instanceof JSONObject);
    assertEquals(Step.SENT, s.answered(server.get()));
    finish(code);
  }

  /** The same bundle goes again while it is fresh, and a new one after that. */
  @Test public void theSameBundleWhileItIsFresh () throws Exception {
    scan(server.login());
    make();
    s.saved();
    s.answered(server.get());
    String first = s.post(PUB, AGREE, server.now, false);
    assertEquals(new JSONObject(first).getJSONObject("bundle").toString(), new JSONObject(s.post(PUB, AGREE, server.now + 4 * MIN, false)).getJSONObject("bundle").toString());
    assertNotEquals(new JSONObject(first).getJSONObject("bundle").toString(), new JSONObject(s.post(PUB, AGREE, server.now + 5 * MIN, false)).getJSONObject("bundle").toString());
  }

  /** What an answer may be lost to is on the phone first, or the bundle does not go. */
  @Test public void nothingGoesOutThatIsNotKept () throws Exception {
    scan(server.login());
    make();
    s.saved();
    s.answered(server.get());
    phone.diskFull = true;
    assertNull(s.post(PUB, AGREE, server.now, false));
    phone.diskFull = false;
    String body = s.post(PUB, AGREE, server.now, false);
    Map<String, Object> bundle = Dcbor.map(Dcbor.fromJsonValue(new JSONObject(body).getJSONObject("bundle")), "bundle");
    assertTrue(phone.kept.contains(Enrolment.fingerprint(bundle)));
    assertEquals(bundle.get("audit_pub"), Seal.pub(phone.seeds.get(phone.seeds.size() - 1)));
  }

  /** A server with no terminal: its secret changes every 15 minutes, its keys may not. */
  @Test public void trustOnFirstUse () throws Exception {
    server.app = true;
    assertEquals(Step.TOFU, s.answered(server.get()));
    s.decline();
    assertEquals(Step.START, s.step());
    s.answered(server.get());
    s.trust();
    String code = make();
    server.now += 2 * HOUR;
    s.saved();
    Map<String, Object> trusted = server.components;
    server.components = DemoCircles.components();
    server.components.put("desk-core", DemoCircles.devicePub());
    assertEquals("other keys than the ones he trusted: he is asked again", Step.TOFU, send(false));
    assertTrue(s.takeMismatch());
    server.components = trusted;
    s.answered(server.get());
    s.trust();
    assertEquals(Step.READY, s.step());
    server.now += 20 * MIN;
    assertEquals(Step.DONE, send(false));
    done(code);
  }

  /**
   * "Turn on circles" (design 02) is offered only where the server takes the app's own set-up now: the app path,
   * waiting, its secret given, in this app's form. A terminal server, a set-up done, or another form: never the one tap.
   */
  @Test public void theOneTapOnlyWhereTheServerTakesIt () throws Exception {
    assertFalse("no terminal run yet", SetUp.oneTap(server.get()));
    server.login();
    assertFalse("the terminal's path", SetUp.oneTap(server.get()));
    Server app = new Server();
    app.app = true;
    assertTrue(SetUp.oneTap(app.get()));
    assertFalse("no secret", SetUp.oneTap(app.get().put("tofu_secret", JSONObject.NULL)));
    assertFalse("a terminal's answer, whatever else it carries", SetUp.oneTap(app.get().put("path", "terminal")));
    assertFalse("not waiting", SetUp.oneTap(app.get().put("state", "confirmed")));
    assertFalse("another form", SetUp.oneTap(app.get().put("form", SetUp.FORM + 1)));
    assertFalse("a server that says no form", SetUp.oneTap(withoutForm(app.get())));
    assertFalse(SetUp.oneTap(null));
    // and the demo's server, in its one-tap state, is that server
    try {
      assertTrue(DemoCircles.setState("enrolApp"));
      JSONObject demo = new JSONObject((String) DemoCircles.answer("GET", Circles.GENESIS, null));
      assertTrue(demo.toString(), SetUp.oneTap(demo));
      assertTrue("no terminal's mac on the app path", demo.isNull("components_mac") && demo.isNull("session"));
      assertFalse("the server's line on what the tap trusts", demo.optString("text").isEmpty());
      assertTrue(DemoCircles.setState("enrol"));
      assertFalse(SetUp.oneTap(new JSONObject((String) DemoCircles.answer("GET", Circles.GENESIS, null))));
    } finally {
      DemoCircles.setState("ready");
    }
  }

  private static JSONObject withoutForm (JSONObject g) {
    g.remove("form");
    return g;
  }

  /** The code is never typed back: his tick that he saved it moves the set-up on, once, and only while it is shown. */
  @Test public void savedOnlyWhileTheCodeIsShown () throws Exception {
    server.app = true;
    assertFalse("nothing shown yet", s.saved());
    s.answered(server.get());
    assertFalse("not before he trusted the keys", s.saved());
    s.trust();
    make();
    assertEquals(Step.CODE, s.step());
    assertTrue(s.saved());
    assertEquals(Step.READY, s.step());
    assertFalse("once", s.saved());
  }

  /** No post without his tick: while the code is shown, nothing goes, whatever the server answers or the terminal shows. */
  @Test public void noPostWithoutTheTick () throws Exception {
    s.answered(server.get());
    scan(server.login());
    String code = make();
    assertFalse("a code he has not ticked does not count", s.hasCode());
    assertNull("the code shown, not ticked", s.post(PUB, AGREE, server.now, false));
    assertEquals("a fresh answer leaves it shown", Step.CODE, s.answered(server.get()));
    assertNull(s.post(PUB, AGREE, server.now, false));
    String second = server.login();
    assertEquals("a new terminal code leaves it shown", Step.CODE, scan(second));
    assertFalse(s.hasCode());
    assertNull(s.post(PUB, AGREE, server.now, false));
    assertEquals("nothing went", 0, server.posts);
    assertTrue(s.saved());
    assertTrue(s.hasCode());
    assertEquals("the run he scanned first is over", Step.ENDED, send(false));
    assertEquals(0, server.posts);
    assertEquals("the new code, scanned once he ticked", Step.READY, scan(second));
    assertEquals(Step.SENT, send(false));
    finish(code);
  }

  /** A server of before the key-agreement keys does not say its form: no code is made, whatever he does. */
  @Test public void theServerIsOlder () throws Exception {
    server.form = null;
    noCodeWith(Step.UPDATE_SERVER);
    server.form = SetUp.FORM - 1;
    noCodeWith(Step.UPDATE_SERVER);
  }

  @Test public void theServerIsNewer () throws Exception {
    server.form = SetUp.FORM + 1;
    noCodeWith(Step.UPDATE_APP);
  }

  private void noCodeWith (Step says) throws Exception {
    Integer form = server.form;
    for (boolean app : new boolean[] {false, true}) {
      server.app = app;
      s = new SetUp(phone, server.now);
      String qr = server.login();
      assertEquals("on opening the page", says, s.answered(server.get()));
      server.form = SetUp.FORM;
      assertEquals("updated since", app ? Step.TOFU : Step.START, s.answered(server.get()));
      server.form = form;
      if (app) {
        s.answered(server.get());
        s.trust();
      } else assertEquals("and again with the code scanned, just before one is made", says, scan(qr));
      assertEquals(says, s.step());
      s.made(Enrolment.material(T, M), server.now);
      assertNull(s.code());
      assertTrue("nothing is kept", phone.kept == null && phone.everKept.isEmpty() && phone.seeds.isEmpty());
      assertEquals(0, server.posts);
    }
  }

  /** The server changed while he wrote the code down: nothing is sent, and the code goes on once both are the same again. */
  @Test public void theFormChangesMeanwhile () throws Exception {
    scan(server.login());
    String code = make();
    server.form = SetUp.FORM + 1;
    assertEquals(Step.CODE, s.answered(server.get()));
    s.saved();
    assertEquals(Step.UPDATE_APP, send(false));
    server.form = SetUp.FORM;
    assertEquals(Step.START, s.answered(server.get()));
    assertTrue(s.hasCode());
    assertEquals(Step.READY, scan(server.login()));
    send(false);
    finish(code);
  }

  /** Closed: the code and the recovery approver key are wiped, not only let go of. */
  @Test public void closedItHoldsNoSecret () throws Exception {
    scan(server.login());
    Enrolment.Material m = Enrolment.material(T, M);
    s.made(m, server.now);
    s.close();
    assertTrue(Arrays.equals(new byte[16], m.recoveryCode));
    assertTrue(Arrays.equals(new byte[32], m.recoveryApprover));
  }
}

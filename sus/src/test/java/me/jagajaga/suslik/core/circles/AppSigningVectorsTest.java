/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static me.jagajaga.suslik.core.circles.CirclesVectorsTest.l;
import static me.jagajaga.suslik.core.circles.CirclesVectorsTest.m;
import static me.jagajaga.suslik.core.circles.CirclesVectorsTest.s;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * What the app signs and what it opens, against the cases both apps share (vectors/app-signing.json, jagajaga/suslik
 * frontdesk): made by the front desk's own code, so a mistake this app and its demo make together still fails here.
 * Every case that is not ok must be refused, and every one that is must pass.
 */
// feature: asks.decide, asks.digest, approvers.manage
public class AppSigningVectorsTest {
  static Map<String, Object> section (String name) throws IOException {
    return m(CirclesVectorsTest.vec("app-signing.json").get(name));
  }

  static List<Map<String, Object>> cases (String name, int atLeast) throws IOException {
    List<Map<String, Object>> out = new ArrayList<>();
    for (Object o : l(section(name).get("cases"))) out.add(m(o));
    assertTrue(name + ": " + out.size() + " cases", out.size() >= atLeast);
    return out;
  }

  static CircleLog world () throws Exception {
    assertTrue(DemoCircles.setState("ready"));
    CircleLog log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    return log;
  }

  /** A log whose genesis pins the vectors' component keys. */
  static CircleLog logOf (Map<String, Object> components) throws Exception {
    Map<String, Object> g = Enrolment.bundle(Proto.random(16), DemoCircles.devicePub(), Seal.pub(DemoCircles.deviceAgreeSeed()), Enrolment.material(1, 1024), components, System.currentTimeMillis());
    CircleLog log = new CircleLog(Enrolment.fingerprint(g));
    log.merge(new JSONObject().put("genesis", Proto.b64u(Dcbor.encode(g))).put("records", new JSONObject()));
    assertTrue(log.verified());
    return log;
  }

  // ------------------------------------------------------------------------------------------ what a card's button signs

  @Test public void aDecisionSignsTheTextOnScreen () throws Exception {
    AskCard card = DemoCircles.verifiedCards("2026-12-17").stream().filter(c -> c.ask().equals("ak_DANAAVAIL00000001")).findFirst().get();
    int ok = 0;
    for (Map<String, Object> c : cases("bodies", 19)) {
      Map<String, Object> shown = m(c.get("shown")), want = m(c.get("leaf"));
      AskCard.Send send = new AskCard.Send();
      send.kind = s(want.get("kind"));
      if ("owner".equals(send.kind)) {
        send.ownerText = s(shown.get("text"));
        send.check = "c0";
      } else {
        send.text = s(shown.get("text"));
        send.preview = s(shown.get("preview"));
        if (shown.get("parts") != null) send.parts = l(shown.get("parts"));
        if (c.get("sentence") != null) {
          send.sentence = s(c.get("sentence"));
          send.check = "c0";
        }
      }
      // the two strings on screen are the two the leaf binds
      String[] texts = card.texts(send);
      Map<String, Object> sender = card.leaves(send, "h", System.currentTimeMillis()).get(1), mine = new LinkedHashMap<>();
      assertEquals(s(c.get("name")), AskCard.bodySha(texts[0]), sender.get("body_sha256"));
      assertEquals(s(c.get("name")), AskCard.bodySha(texts[1]), sender.get("preview_sha256"));
      for (String k : new String[] {"kind", "parts", "body", "body_sha256", "preview_sha256"}) if (sender.containsKey(k)) mine.put(k, sender.get(k));
      boolean same = Arrays.equals(Dcbor.encode(want), Dcbor.encode(mine));
      assertEquals(s(c.get("name")), c.get("ok"), same);
      if (same) ok++;
    }
    assertTrue("only " + ok + " ok", ok >= 7);
  }

  @Test public void aRememberIsOneIntentOrOneContour () throws Exception {
    // a card of the vectors' own person and ask, so only the widening decides
    AskCard card = TestLog.card(DemoCircles.m("ask", "ak_1", "person", "pe_dana"));
    for (Map<String, Object> c : cases("widens", 7)) {
      Map<String, Object> body = m(c.get("body"));
      List<String> objs = new ArrayList<>();
      if (c.get("obj") != null) objs.add(s(c.get("obj")));
      else for (String k : new String[] {"intent", "contour"}) objs.add("widen:pe_dana:" + body.get(k));
      for (String o : objs) {
        String refused = null;
        try {
          card.checkWiden(Proto.changeLeaf("release", "policy.widen", o, 0, body));
        } catch (ProtoException e) {
          refused = e.getMessage();
        }
        assertEquals(c.get("name") + " as " + o + ": " + refused, c.get("ok"), refused == null);
      }
    }
  }

  // ------------------------------------------------------------------------------------------ names

  @Test public void aNameFromOutsideIsOneLine () throws Exception {
    for (Map<String, Object> c : cases("lines", 14)) assertEquals(s(c.get("name")), c.get("out"), AskText.line(s(c.get("in"))));
  }

  /** The same seven names on each of the three things he grants from or to, through the log a server sends. */
  @Test public void aGrantIsSignedOnlyUnderASignedName () throws Exception {
    for (Map<String, Object> c : cases("names", 7)) for (String what : new String[] {"person", "circle", "contour"}) {
      CircleLog log = world();
      String id = what.equals("person") ? "pe_named001" : what.equals("circle") ? "tc_named001" : "ct_named001";
      if (c.get("name_sha") != null) {
        Map<String, Object> b = DemoCircles.m(what, id, "name_sha", c.get("name_sha"));
        if (what.equals("circle")) b.put("urgent", false);
        TestLog.append(log, Circles.change(log, "changes", what + ".name", what + ":" + id, b));
        JSONObject answer = AsksFlowTest.get(Circles.LOGS);
        if (c.get("content") != null) answer.getJSONObject("content").put(s(c.get("name_sha")), Proto.b64u(Dcbor.encode(m(c.get("content")))));
        log.merge(answer);
      }
      Map<String, Object> leaf = what.equals("person") ? Circles.invite(log, id, 1).leaf
        : Circles.policy(log, what.equals("circle") ? id : DemoCircles.WORK, what.equals("circle") ? Collections.emptyList() : Arrays.asList("ct_tr6vp4jc", id),
          Collections.singletonMap("availability", "free_busy_day"), 3, false);
      String name = c.get("name") + ", of a " + what;
      try {
        List<Signing.Line> lines = TestLog.signing(log).change(leaf).lines;
        assertTrue(name + " was signed as " + lines, (Boolean) c.get("ok"));
        assertTrue(name + ": " + lines, lines.stream().anyMatch(x -> x.title.equals(c.get("line"))));
      } catch (Signing.Refused e) {
        assertFalse(name + " was refused: " + e.getMessage(), (Boolean) c.get("ok"));
        assertEquals(name, Signing.UNSIGNED_NAME, e.code);
      }
    }
  }

  // ------------------------------------------------------------------------------------------ the digest's questions

  @Test public void aQuestionSignsOnlyItsOwnChange () throws Exception {
    CircleLog log = world();
    int ok = 0;
    for (Map<String, Object> c : cases("digest", 62)) {
      Map<String, Object> q = m(c.get("question"));
      Map<String, Object> item = DemoCircles.m("by", c.get("from"), "obj", DemoCircles.m("id", "dq_1", "kind", q.get("kind"), "seq", 5L));
      Digest.Question read;
      try {
        read = Digest.read(item, q);
      } catch (ProtoException e) {
        assertFalse(c.get("name") + " was refused: " + e.getMessage(), (Boolean) c.get("ok"));
        continue;
      }
      assertTrue(c.get("name") + " would be asked", (Boolean) c.get("ok"));
      ok++;
      // and each answer signs its change whole, with one line for each item under it
      for (int i = 0; i < read.answers.size(); i++) {
        Signing.Approved a = TestLog.signing(log).answer(read, read.answers.get(i));
        Map<String, Object> change = m(m(l(q.get("answers")).get(i)).get("change"));
        assertEquals(1, a.leaves.size());
        for (String k : new String[] {"chain", "op", "obj", "body"}) assertEquals(s(c.get("name")), change.get(k), a.leaves.get(0).get(k));
        Object items = m(change.get("body")).get("items");
        assertEquals(s(c.get("name")), 1 + (items == null ? 0 : l(items).size()), a.lines.size());
      }
    }
    assertTrue("only " + ok + " ok", ok >= 6);
  }

  /** Every row of "Seen all" has one shape: a name ("Event" for a removed one, whose title is not sent), then what became of it, its day and time. */
  @Test public void aRemovedEventReadsLikeTheOthers () throws Exception {
    CircleLog log = world();
    Map<String, Object> c = null;
    for (Map<String, Object> one : cases("digest", 62)) if ("Seen all: a new event, a changed one and a removed one".equals(one.get("name"))) c = one;
    assertNotNull(c);
    Map<String, Object> q = m(c.get("question"));
    Map<String, Object> item = DemoCircles.m("by", c.get("from"), "obj", DemoCircles.m("id", "dq_1", "kind", q.get("kind"), "seq", 5L));
    Digest.Question read = Digest.read(item, q);
    List<String> shown = new ArrayList<>();
    for (Signing.Line x : TestLog.signing(log).answer(read, read.answers.get(0)).lines) shown.add(x.title + " | " + x.detail);
    assertEquals(Arrays.asList("Calendar changes since you last looked: 3 | Seen all", "Dentist | new \u00b7 Tue 12 Jan, 10:00",
      "Lunch with Kim | changed \u00b7 Tue 12 Jan, all day", "Event | removed from the calendar \u00b7 Wed 13 Jan, 14:00"), shown);
    assertEquals("Событие", CircleWords.of("ru").said("digest.removed_title"));
  }

  // ------------------------------------------------------------------------------------------ recovery

  private static String pins (Map<String, Object> pins, Map<String, Object> c, Chains.State st) {
    try {
      Enrolment.pinned(pins, s(c.get("derived_recovery_pub")), st, (Long) c.get("now"));
      return null;
    } catch (Enrolment.PinException e) {
      return e.code;
    }
  }

  @Test public void aRecoveryBlobMustPinTheServedGenesis () throws Exception {
    Map<String, Object> chains = m(section("recovery").get("chains"));
    int ok = 0;
    for (Map<String, Object> c : cases("recovery", 18)) {
      Map<String, Object> chain = m(chains.get(c.get("chain")));
      Map<String, List<byte[]>> recs = new LinkedHashMap<>();
      List<byte[]> approvers = new ArrayList<>();
      for (Object r : l(chain.get("records_hex"))) approvers.add(Proto.unhex(s(r)));
      recs.put("approvers", approvers);
      Chains.State st = Chains.verify(Proto.unhex(s(chain.get("genesis_hex"))), recs, null);
      String refused = pins(m(c.get("pins")), c, st);
      assertEquals(c.get("name") + ": " + refused, c.get("ok"), refused == null);
      if (refused != null) continue;
      ok++;
      for (String k : new String[] {"components", "recovery_pub", "genesis"}) {
        Map<String, Object> less = new LinkedHashMap<>(m(c.get("pins")));
        assertNotNull(less.remove(k));
        assertNotNull(c.get("name") + " without its pin " + k, pins(less, c, st));
        less.put(k, null);
        assertNotNull(c.get("name") + " with an empty pin " + k, pins(less, c, st));
      }
    }
    assertTrue("only " + ok + " ok", ok >= 4);
  }

  // ------------------------------------------------------------------------------------------ the server's own objects

  @Test public void theServersObjectsVerifyAndOpen () throws Exception {
    Map<String, Object> v = section("objects");
    List<byte[]> seed = Collections.singletonList(Proto.unhex(s(v.get("audit_seed_hex"))));
    CircleLog log = logOf(m(v.get("components")));
    int questions = 0, refused = 0, verdicts = 0, cards = 0;
    JSONArray served = new JSONArray();
    for (Object o : l(v.get("cases"))) {
      Map<String, Object> c = m(o), item = m(c.get("item"));
      String name = s(c.get("name"));
      if (Boolean.FALSE.equals(c.get("served"))) continue;   // no app ever gets one
      switch (s(c.get("kind"))) {
        case "digest": {
          JSONObject q = new JSONObject().put("id", m(item.get("obj")).get("id")).put("item", Dcbor.toJson(item)).put("sealed", c.get("sealed"));
          Digest.Opened got = Digest.openAll(log, new JSONArray().put(q), seed, new Digest.Memory());
          boolean ok = (Boolean) c.get("ok");
          assertEquals(name, ok ? 1 : 0, got.questions.size());
          assertEquals(name + ": said, not dropped in silence", ok ? 0 : 1, got.failed);
          if (ok) {
            assertEquals(name, c.get("opened"), Digest.open(seed, s(c.get("sealed"))));
            assertEquals(name, AskText.line(s(m(c.get("opened")).get("text"))), got.questions.get(0).text);
            served.put(q);
            questions++;
          } else refused++;
          break;
        }
        case "verdict": {
          String sha = s(m(item.get("obj")).get("body_sha256"));
          Map<String, Object> verdict = AskCard.verdict(log, item, sha);
          if (Boolean.FALSE.equals(c.get("ok"))) {
            assertNull(name, verdict);
            refused++;
            break;
          }
          assertNotNull(name, verdict);
          assertNull("another text's verdict", AskCard.verdict(log, item, Proto.hx(new byte[] {1})));
          AskCard.Held held = AskCard.Held.open(verdict, seed);
          Map<String, Object> opened = m(c.get("opened"));
          assertEquals(name, opened, held.detail);
          assertEquals(opened.get("names"), held.names());
          assertEquals(opened.get("contours"), held.contours());
          assertEquals(name + ": hidden events are counted", (Long) opened.get("hidden") > 0, held.hidden());
          verdicts++;
          break;
        }
        case "card": {
          AskCard card = AskCard.verify(new JSONObject().put("card", Dcbor.toJson(item)), log, new AsksFlowTest().keys(), System.currentTimeMillis(), "2027-01-11");
          if (Boolean.FALSE.equals(c.get("ok"))) {
            assertEquals(name, AskCard.Failure.CARD_SIGNATURE, card.failure);
            refused++;
            break;
          }
          // the asker's own passkey is not in this log: everything desk-core signed is past by then
          assertEquals(name + ": " + card.failureDetail, AskCard.Failure.ASSERTION, card.failure);
          Map<String, Object> forged = new LinkedHashMap<>(item);
          // desk-core's own signature, over another of its objects; and its card under another component's name
          forged.put("sig", m(m(l(v.get("cases")).get(0)).get("item")).get("sig"));   // another object's
          assertEquals(AskCard.Failure.CARD_SIGNATURE, AskCard.verify(new JSONObject().put("card", Dcbor.toJson(forged)), log, new AsksFlowTest().keys(),
            System.currentTimeMillis(), "2027-01-11").failure);
          for (String other : new String[] {"desk-gate", "draft-check", "day-signer"}) {
            Map<String, Object> as = new LinkedHashMap<>(item);
            as.put("by", other);
            assertEquals(other, AskCard.Failure.CARD_SIGNATURE, AskCard.verify(new JSONObject().put("card", Dcbor.toJson(as)), log, new AsksFlowTest().keys(),
              System.currentTimeMillis(), "2027-01-11").failure);
          }
          cards++;
          break;
        }
        default:
          fail("a kind this app does not check: " + c.get("kind"));
      }
    }
    assertEquals(3, questions);
    assertTrue("refused " + refused, refused >= 4);
    assertEquals(1, verdicts);
    assertEquals(1, cards);
    // all of one digest together
    assertEquals(3, Digest.openAll(log, served, seed, new Digest.Memory()).questions.size());
  }

  @Test public void theServersAutomaticAnswersOpen () throws Exception {
    Map<String, Object> v = section("objects"), a = m(v.get("auto_summary"));
    AutoSummary sum = AutoSummary.open(m(a.get("summary")), Collections.singletonList(Proto.unhex(s(v.get("audit_seed_hex")))));
    Map<String, Object> part = m(l(a.get("opened")).get(0));
    assertEquals(0, sum.unopened);
    assertEquals(part.get("sent"), sum.sent);
    assertEquals(part.get("fell_back"), sum.fellBack);
    assertNotEquals(0, sum.sent.size());
  }

  @Test public void theServersHistoryOpens () throws Exception {
    Map<String, Object> v = section("objects"), h = m(v.get("history"));
    List<String> want = new ArrayList<>(), got = new ArrayList<>();
    JSONArray rows = new JSONArray();
    for (Object o : l(h.get("items"))) {
      Map<String, Object> row = m(o), opened = m(row.get("opened"));
      rows.put(new JSONObject().put("ask", row.get("ask")).put("at", row.get("at")).put("sealed", row.get("sealed")));
      for (String k : new String[] {"question", "body", "auto"}) if (opened.get(k) instanceof String) want.add(row.get("at") + " " + k.equals("question") + " " + opened.get(k));
    }
    assertTrue("a question, what a card sent, his own answer and an automatic one: " + want, want.size() >= 4);
    for (AskHistory.Item i : AskHistory.open(Collections.singletonList(Proto.unhex(s(v.get("audit_seed_hex")))), rows)) got.add(i.atMs + " " + i.question + " " + i.text);
    assertEquals(want, got);
    assertTrue("nothing without this device's key", AskHistory.open(Collections.emptyList(), rows).isEmpty());
    assertTrue("nor with another", AskHistory.open(Collections.singletonList(Proto.random(32)), rows).isEmpty());
  }
}

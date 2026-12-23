/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */

package me.jagajaga.suslik.core.circles;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The day's automatic answers: desk-core keeps counts in clear and seals who got what, one part per release run. */
// feature: asks.digest
public class AutoSummaryTest {
  private static final byte[] SEED = seed("audit"), OTHER = seed("someone-else");
  private static final String DAY = "2027-03-04";

  private static byte[] seed (String s) {
    byte[] b = new byte[32];
    byte[] t = s.getBytes(StandardCharsets.UTF_8);
    System.arraycopy(t, 0, b, 0, Math.min(t.length, b.length));
    return b;
  }

  private static Map<String, Object> m (Object... kv) {
    Map<String, Object> o = new LinkedHashMap<>();
    for (int i = 0; i < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]);
    return o;
  }

  private static List<Object> l (Object... v) {
    List<Object> o = new ArrayList<>();
    for (Object x : v) o.add(x);
    return o;
  }

  private static String part (byte[] to, String day, List<Object> sent, List<Object> fellBack) {
    return Seal.seal(Seal.pub(to), "digest", Dcbor.encode(m("v", 1L, "k", "auto_summary", "day", day, "sent", sent, "fell_back", fellBack)));
  }

  private static Map<String, Object> summary (String... parts) {
    return m("day", DAY, "sent", 2L, "fell_back", 1L, "sealed", l((Object[]) parts));
  }

  @Test public void twoPartsOpenAndMerge () {
    String morning = part(SEED, DAY, l(m("ask", "ak_1", "person", "pe_tomas", "intent", "availability", "body", "Alex is free on Tuesday afternoon.")), l());
    String noon = part(SEED, DAY, l(m("ask", "ak_2", "person", "pe_ines", "intent", "plans", "body", "Alex has plans on Saturday evening.")),
      l(m("ask", "ak_3", "person", "pe_dana", "reason", "today")));
    AutoSummary s = AutoSummary.open(summary(morning, noon), Collections.singletonList(SEED));
    assertEquals(DAY, s.day);
    assertEquals(2, s.sentCount);
    assertEquals(1, s.fellBackCount);
    assertEquals(0, s.unopened);
    assertEquals(2, s.sent.size());
    assertEquals("ak_1", s.sent.get(0).get("ask"));
    assertEquals("Alex has plans on Saturday evening.", s.sent.get(1).get("body"));
    assertEquals(1, s.fellBack.size());
    assertEquals("today", s.fellBack.get(0).get("reason"));
  }

  @Test public void aPartThatIsNotThisDaysSummaryIsLeftOut () {
    String good = part(SEED, DAY, l(m("ask", "ak_1", "person", "pe_tomas", "intent", "availability", "body", "Free.")), l());
    String otherKey = part(OTHER, DAY, l(m("ask", "ak_9", "person", "pe_x", "intent", "plans", "body", "Not for him.")), l());
    String otherDay = part(SEED, "2027-03-03", l(m("ask", "ak_8", "person", "pe_x", "intent", "plans", "body", "Yesterday.")), l());
    String otherKind = Seal.seal(Seal.pub(SEED), "digest", Dcbor.encode(m("v", 1L, "k", "digest", "day", DAY, "sent", l(), "fell_back", l())));
    String otherPurpose = Seal.seal(Seal.pub(SEED), "verdict", Dcbor.encode(m("v", 1L, "k", "auto_summary", "day", DAY,
      "sent", l(m("ask", "ak_7", "person", "pe_x", "intent", "plans", "body", "Wrong purpose.")), "fell_back", l())));
    AutoSummary s = AutoSummary.open(summary(good, otherKey, otherDay, otherKind, otherPurpose, "not-base64"), Collections.singletonList(SEED));
    assertEquals(5, s.unopened);
    assertEquals(1, s.sent.size());
    assertEquals("ak_1", s.sent.get(0).get("ask"));
  }

  @Test public void anAskListedTwiceIsShownOnceAndMalformedEntriesAreDropped () {
    String a = part(SEED, DAY, l(m("ask", "ak_1", "person", "pe_tomas", "intent", "availability", "body", "First."),
      m("ask", "ak_2", "person", "pe_ines", "intent", "plans"), m("person", "pe_ines", "intent", "plans", "body", "No ask.")), l());
    String b = part(SEED, DAY, l(m("ask", "ak_1", "person", "pe_tomas", "intent", "availability", "body", "Again.")), l(m("ask", "ak_3", "person", "pe_dana")));
    AutoSummary s = AutoSummary.open(summary(a, b), Collections.singletonList(SEED));
    assertEquals(1, s.sent.size());
    assertEquals("First.", s.sent.get(0).get("body"));
    assertTrue(s.fellBack.isEmpty());
  }

  @Test public void withoutTheAuditSeedOnlyTheCountsShow () {
    AutoSummary s = AutoSummary.open(summary(part(SEED, DAY, l(m("ask", "ak_1", "person", "p", "intent", "plans", "body", "x")), l())), Collections.emptyList());
    assertEquals(2, s.sentCount);
    assertTrue(s.sent.isEmpty());
    assertEquals(1, s.unopened);
  }

  @Test public void theDemoSummaryOpensWithTheDemoSeed () throws Exception {
    // the demo's seeds are whatever the last test left: a state of its own, as theCountIsTheListedAnswers has
    DemoCircles.setState("ready");
    Map<String, Object> demo = Dcbor.map(Dcbor.fromJson(DemoCircles.autoSummary(DAY).toString()), "summary");
    AutoSummary s = AutoSummary.open(demo, DemoCircles.auditSeeds());
    assertEquals(0, s.unopened);
    assertEquals(s.sentCount, s.sent.size());
    assertEquals(s.fellBackCount, s.fellBack.size());
  }

  /**
   * The demo's summary as the Asks page reads it: the count it says went automatically is the number of answers listed
   * under it, and the ones that fell back are counted (and listed) apart, not as automatic answers.
   */
  @Test public void theCountIsTheListedAnswers () throws Exception {
    DemoCircles.setState("ready");
    @SuppressWarnings("unchecked")
    Map<String, Object> summary = (Map<String, Object>) Dcbor.fromJson(DemoCircles.autoSummary("2026-12-14").toString());
    AutoSummary s = AutoSummary.open(summary, DemoCircles.auditSeeds());
    assertEquals(0, s.unopened);
    assertEquals(s.sentCount, s.sent.size());
    assertEquals(s.fellBackCount, s.fellBack.size());
    for (Map<String, Object> x : s.fellBack) assertTrue(x + " is not an automatic answer", !x.containsKey("body"));
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

/**
 * The asker hosts a gateway names, which nothing signs: the first one learned stays first for good, a later one is
 * added after it, and a name that is no host, or the placeholder of a server whose page has no address yet, is never
 * learned. As on the Mac.
 */
// feature: circles.stop_all
public class AskerHostsTest {
  @Test public void theFirstHostLearnedIsNeverReplaced () {
    List<String> known = AskerHosts.learn(Collections.emptyList(), "ask.example");
    assertEquals(Collections.singletonList("ask.example"), known);
    known = AskerHosts.learn(known, "other.example");
    assertEquals("added after it", Arrays.asList("ask.example", "other.example"), known);
    assertSame("once", known, AskerHosts.learn(known, "other.example"));
    assertSame(known, AskerHosts.learn(known, "ask.example"));
    for (String h : new String[] {"c.example", "d.example", "e.example"}) known = AskerHosts.learn(known, h);
    assertEquals("a few at most, the first kept", Arrays.asList("ask.example", "c.example", "d.example", "e.example"), known);
  }

  @Test public void onlyAHostNameIsLearned () {
    List<String> none = Collections.emptyList();
    for (String h : new String[] {null, "", "localhost", "ask.example:8443", "https://ask.example", "ask.example/v1", "me@ask.example",
      "ask example", "ask.exámple", "ask.example\nother.example"}) assertSame(String.valueOf(h), none, AskerHosts.learn(none, h));
    assertEquals(Collections.singletonList("Ask-1.Example"), AskerHosts.learn(none, "Ask-1.Example"));
    StringBuilder longest = new StringBuilder("a");
    while (longest.length() < 251) longest.append(".a");
    assertEquals(253, (longest + ".a").length());
    assertEquals(1, AskerHosts.learn(none, longest + ".a").size());
    assertSame(none, AskerHosts.learn(none, longest + ".aa"));
  }

  /** A server whose asker page has no address yet names one under .invalid: learned first, it would hold that place for good. */
  @Test public void aPlaceholderIsNeverLearned () {
    List<String> none = Collections.emptyList();
    assertSame(none, AskerHosts.learn(none, "asker.invalid"));
    assertSame(none, AskerHosts.learn(none, "ASKER.INVALID"));
    assertSame("its last label, also with the root's dot", none, AskerHosts.learn(none, "asker.invalid."));
    assertEquals("a name that only has it inside is real", Collections.singletonList("invalid.example"), AskerHosts.learn(none, "invalid.example"));
    assertEquals("one kept before this rule is dropped", Collections.singletonList("ask.example"), AskerHosts.known("asker.invalid", "ask.example"));
    assertEquals(Arrays.asList("ask.example", "b.example"), AskerHosts.known("ask.example", "b.example\nasker.invalid\nask.example\nb.example:1"));
    assertEquals(Collections.emptyList(), AskerHosts.known(null, null));
    assertEquals(Collections.emptyList(), AskerHosts.known("asker.invalid", ""));
  }
}

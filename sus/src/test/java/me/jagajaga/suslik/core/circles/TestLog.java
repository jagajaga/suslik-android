/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Helpers for the signing tests: records put into the demo's chains as his device signs them, and a Signing over its words. */
final class TestLog {
  private TestLog () { }

  private static long ctr = 100_000;

  /** Signs [leaves] with the demo device, as its own change whatever the screens allow, and reads the log again. */
  @SafeVarargs
  static void append (CircleLog log, Map<String, Object>... leaves) throws Exception {
    appendWith(log, null, leaves);
  }

  @SafeVarargs
  static void appendWith (CircleLog log, Map<String, Object> content, Map<String, Object>... leaves) throws Exception {
    appendAs(log, (String) leaves[0].get("op"), content, leaves);
  }

  /** The same under an envelope op of its own. */
  @SafeVarargs
  static void appendAs (CircleLog log, String op, Map<String, Object> content, Map<String, Object>... leaves) throws Exception {
    Proto.Prepared p = Circles.prepare(log, op, Proto.keyId(DemoCircles.devicePub()), ctr++, Arrays.asList(leaves));
    Map<String, Object> wire = p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message)));
    if (content != null) wire.put("content", content);
    DemoCircles.append(wire);
    log.merge(AsksFlowTest.get(Circles.LOGS));
  }

  /** A named contour, circle or person ([what]) as he signed it. */
  static void name (CircleLog log, String what, String id, String text) throws Exception {
    Map.Entry<String, Map<String, Object>> c = CircleLog.newContent(text);
    Map<String, Object> b = DemoCircles.m(what, id, "name_sha", c.getKey());
    if (what.equals("circle")) b.put("urgent", false);
    appendWith(log, Collections.singletonMap(c.getKey(), c.getValue()), Circles.change(log, "changes", what + ".name", what + ":" + id, b));
  }

  static Map<String, String> words () {
    Map<String, String> out = new HashMap<>();
    try {
      JSONObject w = DemoCircles.words();
      for (java.util.Iterator<String> i = w.keys(); i.hasNext(); ) {
        String k = i.next();
        if (w.opt(k) instanceof String) out.put(k, w.getString(k));
      }
    } catch (org.json.JSONException e) {
      throw new IllegalStateException(e);
    }
    // the Contours page has words of its own for these
    for (String f : new String[] {"never_out", "quotable_ok", "separate_storage", "deleted"}) out.put("contour." + f, "contour " + f);
    return out;
  }

  /** A card that holds only [obj]: for the checks that read nothing else. */
  static AskCard card (Map<String, Object> obj) throws Exception {
    java.lang.reflect.Constructor<AskCard> c = AskCard.class.getDeclaredConstructor(Map.class, Map.class, String.class);
    c.setAccessible(true);
    return c.newInstance(DemoCircles.m(), obj, "");
  }

  static Signing signing (CircleLog log) {
    return new Signing(log, CircleWords.of("en"), words()::get);
  }
}

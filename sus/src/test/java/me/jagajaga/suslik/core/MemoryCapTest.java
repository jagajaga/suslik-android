package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.util.Arrays;

/**
 * The memory import's cap, set from the Memory page (suslik docs/API.md "The cap"): the answer read, the time left
 * scaled to a new cap (old rate / new rate, a month's dollars / 30), what he types checked (whole percent 1–99, whole
 * dollars), the PUT body, and the demo's GET / PUT.
 */
// feature: memory.page
public class MemoryCapTest {
  private static final String SUB = "{\"mode\":\"subscription\",\"cap\":{\"share\":0.2},\"source\":\"setup\","
    + "\"choices\":{\"shares\":[0.1,0.2,0.35,0.5],\"min\":0.01,\"max\":0.99},"
    + "\"estimate\":{\"seconds\":5184000,\"usd\":null,\"cap\":{\"share\":0.2}},\"episodesLeft\":8600}";
  private static final String KEY = "{\"mode\":\"api-key\",\"cap\":{\"usd\":5,\"period\":\"day\"},\"source\":\"owner\","
    + "\"choices\":{\"periods\":[\"day\",\"month\"],\"min\":1,\"max\":999999},"
    + "\"estimate\":{\"seconds\":5184000,\"usd\":172.4,\"cap\":{\"usd\":5,\"period\":\"day\"}},\"episodesLeft\":8600}";

  @After public void forget () {
    DemoMemoryImport.setState("importing");
  }

  @Test public void readsBothModes () throws Exception {
    MemoryCap s = MemoryCap.parse(SUB);
    assertTrue(s.subscription);
    assertEquals(0.2, s.cap.share, 0);
    assertEquals(Arrays.asList(0.1, 0.2, 0.35, 0.5), s.shares);
    assertEquals(1, s.min);
    assertEquals(99, s.max);
    assertEquals(Long.valueOf(5_184_000), s.estimateSeconds);
    MemoryCap k = MemoryCap.parse(KEY);
    assertFalse(k.subscription);
    assertEquals(5.0, k.cap.usd, 0);
    assertEquals(1, k.min);
    assertEquals(999_999, k.max);
    assertEquals("owner", k.source);
    // an older answer without choices: the setup's shares
    MemoryCap bare = MemoryCap.parse("{\"mode\":\"subscription\",\"cap\":{\"share\":0.35}}");
    assertEquals(4, bare.shares.size());
    assertNull(bare.estimateSeconds);
  }

  @Test public void timeLeftScalesWithTheCap () throws Exception {
    MemoryCap s = MemoryCap.parse(SUB); // 60 days at 20 %
    assertEquals(Long.valueOf(5_184_000), s.secondsAt(MemoryCap.share(0.2)));
    assertEquals(Long.valueOf(2_592_000), s.secondsAt(MemoryCap.share(0.4)));
    assertEquals(Long.valueOf(10_368_000), s.secondsAt(MemoryCap.share(0.1)));
    // "about 2 months left" becomes "about 5 weeks left" at 35 %
    assertEquals("about 2 months left", s.left(MemoryCap.share(0.2), false));
    assertEquals("about 5 weeks left", s.left(MemoryCap.share(0.35), false));
    assertEquals("35% · about 5 weeks left", s.choice(MemoryCap.share(0.35), false));
    MemoryCap k = MemoryCap.parse(KEY); // 60 days at $5 a day
    // $150 a month is $5 a day: the same
    assertEquals(Long.valueOf(5_184_000), k.secondsAt(MemoryCap.usd(150, "month")));
    assertEquals(Long.valueOf(2_592_000), k.secondsAt(MemoryCap.usd(10, "day")));
    assertEquals("$10 a day · about 4 weeks left", k.choice(MemoryCap.usd(10, "day"), false));
    // unknown time left: no effect to show
    assertNull(MemoryCap.parse("{\"mode\":\"api-key\",\"cap\":{\"usd\":5,\"period\":\"day\"}}").left(MemoryCap.usd(10, "day"), false));
  }

  @Test public void checksWhatHeTypes () throws Exception {
    MemoryCap s = MemoryCap.parse(SUB);
    assertEquals(Long.valueOf(35), s.percent("35"));
    assertEquals(Long.valueOf(35), s.percent(" 35 % "));
    assertEquals(Long.valueOf(1), s.percent("1"));
    assertEquals(Long.valueOf(99), s.percent("99"));
    for (String bad : new String[] {"0", "100", "12.5", "-5", "", "abc", "3 5x"}) assertNull(bad, s.percent(bad));
    MemoryCap k = MemoryCap.parse(KEY);
    assertEquals(Long.valueOf(40), k.dollars("$40"));
    assertEquals(Long.valueOf(999_999), k.dollars("999999"));
    for (String bad : new String[] {"0", "1000000", "4.5", "", "$"}) assertNull(bad, k.dollars(bad));
    // the field says the range until the value is good, then its effect
    assertEquals("1–99 %", s.fieldHint("", null, false));
    assertEquals("about 2 months left", s.fieldHint("20", null, false));
    assertEquals("about 4 weeks left", k.fieldHint("10", "day", false));
  }

  @Test public void theQuestionKeepsTheValueWhole () throws Exception {
    // at 720 px the value broke as "$5 a" / "day": it has a line of its own
    assertEquals("How much may the import spend?\nNow: $5 a day", MemoryCap.parse(KEY).question(false));
    // "How much of your subscription's week may the import use?" left "use?" alone at 1080 px: a question that fits a
    // line, the share in the value's words (the emulator smoke checks no line is a single word, at 1080 and 720 px)
    assertEquals("How much may the import use?\nNow: 20% of your weekly limit", MemoryCap.parse(SUB).question(false));
    assertEquals("Сколько может тратить импорт?\nСейчас: 20% недельного лимита", MemoryCap.parse(SUB).question(true));
    assertEquals("Сколько может тратить импорт?\nСейчас: $5 в день", MemoryCap.parse(KEY).question(true));
  }

  @Test public void putBodies () {
    assertEquals(0.35, new JSONObject(MemoryCap.body(MemoryCap.share(0.35))).getDouble("share"), 0);
    JSONObject b = new JSONObject(MemoryCap.body(MemoryCap.usd(40, "month")));
    assertEquals(40, b.getLong("usd"));
    assertEquals("month", b.getString("period"));
  }

  @Test public void theDemoServerTakesHisCap () throws Exception {
    DemoMemoryImport.setState("subscription-week");
    MemoryCap s = MemoryCap.parse((String) DemoMemoryImport.capAnswer("GET", MemoryCap.PATH, null));
    assertTrue(s.subscription);
    assertEquals("about 5 weeks left", s.left(MemoryCap.share(0.35), false));
    assertEquals("setup", s.source);
    Object put = DemoMemoryImport.capAnswer("PUT", MemoryCap.PATH, "{\"share\":0.35}");
    MemoryCap after = MemoryCap.parse((String) put);
    assertEquals(0.35, after.cap.share, 1e-9);
    assertEquals("owner", after.source);
    assertEquals(0.35, MemoryImport.parse(DemoMemoryImport.json()).cap.share, 1e-9);
    assertTrue(DemoMemoryImport.capAnswer("PUT", MemoryCap.PATH, "{\"share\":1.5}") instanceof SusException);
    assertTrue(DemoMemoryImport.capAnswer("PUT", MemoryCap.PATH, "{\"usd\":5,\"period\":\"day\"}") instanceof SusException);

    DemoMemoryImport.setState("importing"); // an API key, $5 a day, 60 days left
    MemoryImport before = MemoryImport.parse(DemoMemoryImport.json());
    MemoryCap k = MemoryCap.parse((String) DemoMemoryImport.capAnswer("PUT", MemoryCap.PATH, "{\"usd\":10,\"period\":\"day\"}"));
    assertEquals(10.0, k.cap.usd, 0);
    assertEquals(before.estimateSeconds / 2, (long) MemoryImport.parse(DemoMemoryImport.json()).estimateSeconds);
    assertTrue(DemoMemoryImport.capAnswer("PUT", MemoryCap.PATH, "{\"usd\":4.5,\"period\":\"day\"}") instanceof SusException);
    assertTrue(DemoMemoryImport.capAnswer("PUT", MemoryCap.PATH, "{\"usd\":4,\"period\":\"week\"}") instanceof SusException);
    // a new state forgets it
    DemoMemoryImport.setState("importing");
    assertEquals(5.0, MemoryImport.parse(DemoMemoryImport.json()).cap.usd, 0);
    assertNull(DemoMemoryImport.capAnswer("GET", "/api/v1/other", null));
  }
}

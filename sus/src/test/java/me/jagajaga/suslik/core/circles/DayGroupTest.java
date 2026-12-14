/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */

package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.NoBreak;

import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A weekday stays with its date: "чт, 21 янв" and "Thu 21 Jan" are one group no line breaks inside, in the trip
 * question and every day the demo renders, whichever weekday it is.
 */
// feature: asks.digest
public class DayGroupTest {
  private final Locale phone = Locale.getDefault();

  @After public void phoneAgain () {
    Locale.setDefault(phone);
  }

  /**
   * Where the app's text layout may break [s] (Telegram X's Text): after a plain space, and after punctuation unless
   * a no-break space or a word joiner follows it.
   */
  static List<Integer> breaks (String s) {
    List<Integer> out = new ArrayList<>();
    for (int i = 0; i + 1 < s.length(); i++) {
      char c = s.charAt(i);
      int type = Character.getType(c);
      boolean punct = type == Character.OTHER_PUNCTUATION || type == Character.END_PUNCTUATION || type == Character.DASH_PUNCTUATION;
      if (c == ' ' || punct && !NoBreak.joinsNext(s, i + 1)) out.add(i + 1);
    }
    return out;
  }

  @Test public void aDayHasNoPlainSpaceAndNoBreak () {
    for (String lang : new String[] {"en", "ru"}) {
      for (int plus = 0; plus < 7; plus++) {
        String day = DemoCircles.dayIn(lang, plus);
        assertTrue(lang + " " + day, day.indexOf(' ') < 0);
        assertEquals(lang + " " + day, List.of(), breaks(day));
      }
    }
    assertTrue(DemoCircles.dayIn("ru", 0).matches("\\p{L}+,\\u00a0\\d+\\u00a0\\p{L}+"));
    assertTrue(DemoCircles.dayIn("en", 0).matches("\\p{L}+\\u00a0\\d+\\u00a0\\p{L}+"));
  }

  @Test public void theTripQuestionBreaksOnlyAroundItsDays () {
    for (String tag : new String[] {"ru-RU", "en"}) {
      Locale.setDefault(Locale.forLanguageTag(tag));
      String from = DemoCircles.ownDay(38), to = DemoCircles.ownDay(44);
      String q = DemoCircles.t("digest.trip", "place", "Port Ostrin", "from", from, "to", to);
      int a = q.indexOf(from), b = q.indexOf(to);
      assertTrue(q, a > 0 && b > a);
      for (int at : breaks(q)) assertTrue(tag + ": a break inside a day at " + at + " in " + q, at <= a || at >= a + from.length() && (at <= b || at >= b + to.length()));
    }
  }

  // the app's text layout keeps punctuation with a no-break space after it (Text's splitter loop asks NoBreak)
  @Test public void theTextLayoutAsksNoBreak () throws IOException {
    String text = new String(Files.readAllBytes(Paths.get("../app/src/main/java/org/thunderdog/challegram/util/text/Text.java")), StandardCharsets.UTF_8);
    String rule = "if (i + charCount < end && isSplitterCodePointType(codePoint, codePointType, false) && me.jagajaga.suslik.core.NoBreak.joinsNext(in, i + charCount)) {\n        i += charCount;\n        continue;\n      }\n      if (isSplitterCodePointType(codePoint, codePointType, true)) {";
    assertTrue("the rule sits right before the splitter check", text.contains(rule));
  }
}

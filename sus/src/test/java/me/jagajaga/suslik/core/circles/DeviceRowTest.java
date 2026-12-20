/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */

package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.When;
import org.junit.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** A person's device row: "Passkey · added 11 Dec" as its title, the key's fingerprint only on its detail line. */
// feature: askers.confirm
public class DeviceRowTest {
  private static final When.Style UTC = When.DEFAULT.with(ZoneOffset.UTC);
  private static final String SHA = "9f3a1c2b7d4e5f60112233445566778899aabbccddeeff00112233445566";
  private static final String WORD = "Passkey · added {date}";

  private static long at (int y, int m, int d) {
    return LocalDate.of(y, m, d).atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli();
  }

  private static final long NOW = at(2026, 12, 14) / 1000;

  @Test public void thePasskeyTitleSaysWhenItWasAdded () {
    String[] r = Circles.deviceRow(WORD, "Confirmed", SHA, at(2026, 12, 11), NOW, UTC);
    assertEquals("Passkey · added 11 Dec", r[0]);
    assertEquals("Confirmed\n9f3a 1c2b 7d4e 5f60", r[1]);
  }

  @Test public void aDayInAnotherYearHasItsYear () {
    assertEquals("Passkey · added 28 Nov 2025", Circles.deviceRow(WORD, "Confirmed", SHA, at(2025, 11, 28), NOW, UTC)[0]);
  }

  @Test public void theFingerprintIsNeverTheTitle () {
    String fp = Circles.fingerprint(SHA);
    for (String word : new String[] {WORD, null}) for (long added : new long[] {at(2026, 12, 11), 0}) {
      String[] r = Circles.deviceRow(word, "Waiting for the number", SHA, added, NOW, UTC);
      assertFalse(r[0], r[0].contains(fp) || r[0].contains(SHA.substring(0, 4)));
      assertTrue(r[1], r[1].contains(fp));
    }
    // without the word (fd-core has not sent it): the state is the title, no string of the app's own
    assertEquals("Waiting for the number", Circles.deviceRow(null, "Waiting for the number", SHA, at(2026, 12, 11), NOW, UTC)[0]);
  }
}

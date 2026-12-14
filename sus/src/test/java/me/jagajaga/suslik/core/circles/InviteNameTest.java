/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** The invite link's owner name (field n): the shared vectors, the link, and what the field starts with. */
// feature: askers.invite
public class InviteNameTest {
  private static JSONObject vectors () throws Exception {
    return new JSONObject(new String(Files.readAllBytes(new File(CirclesVectorsTest.DIR, "invite_name.json").toPath()), StandardCharsets.UTF_8));
  }

  private static String times (String s, int n) {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < n; i++) b.append(s);
    return b.toString();
  }

  @Test public void theSharedVectorsHold () throws Exception {
    JSONObject v = vectors();
    assertEquals(v.getInt("max_clusters"), InviteName.MAX_CLUSTERS);
    assertEquals(v.getInt("max_bytes"), InviteName.MAX_BYTES);
    assertEquals(v.getInt("max_n_chars"), InviteName.MAX_N_CHARS);
    JSONArray cases = v.getJSONArray("cases");
    assertTrue(cases.length() >= 41);
    for (int i = 0; i < cases.length(); i++) {
      JSONObject c = cases.getJSONObject(i);
      String why = c.getString("why");
      Object out = c.opt("output"), n = c.opt("n");
      assertEquals(why, out == JSONObject.NULL ? null : out, InviteName.clean(c.getString("input")));
      assertEquals(why, n == JSONObject.NULL ? null : n, InviteName.field(c.getString("input")));
      // the reader's rule is the writer's: the field reads back as the cleaned name
      if (n != JSONObject.NULL) assertEquals(why, out, InviteName.read((String) n));
    }
    JSONArray decode = v.getJSONArray("decode");
    assertTrue(decode.length() >= 7);
    for (int i = 0; i < decode.length(); i++) {
      JSONObject c = decode.getJSONObject(i);
      Object out = c.opt("output");
      assertEquals(c.getString("why"), out == JSONObject.NULL ? null : out, InviteName.read(c.getString("n")));
    }
    // the check the captures run on the phone's ICU says the same
    assertEquals(java.util.Collections.emptyList(), InviteName.differences(v));
    JSONObject wrong = new JSONObject(v.toString());
    wrong.getJSONArray("cases").getJSONObject(0).put("n", "QQ");
    wrong.getJSONArray("decode").getJSONObject(4).put("output", "Alexa");
    assertEquals(2, InviteName.differences(wrong).size());
  }

  @Test public void bidiControlsAndControlsAreDropped () {
    assertEquals("Miragnp.exe", InviteName.clean("Mira\u202Egnp.exe\u202C"));
    for (int c : new int[] { 0x061C, 0x200E, 0x200F, 0x202A, 0x202B, 0x202C, 0x202D, 0x202E, 0x2066, 0x2067, 0x2068, 0x2069, 0x0000, 0x001F, 0x007F, 0x0085, 0x2028, 0x2029 })
      assertEquals(Integer.toHexString(c), "AB", InviteName.clean("A" + new String(Character.toChars(c)) + "B"));
  }

  @Test public void theTrimIsWhiteSpaceAfterTheDrop () {
    assertEquals("Mira Testova", InviteName.clean("  Mira Testova \u3000"));
    assertEquals("Mira\u00A0Testova", InviteName.clean("\u2007\u00A0Mira\u00A0Testova\u00A0\u205F"));
    // not White_Space: the BOM and the zero-width space stay
    assertEquals("\uFEFFMira\u200B", InviteName.clean("\uFEFFMira\u200B"));
    assertEquals("Mira", InviteName.clean("\u202E Mira \n"));
    assertNull(InviteName.clean(" \u200E "));
    assertNull(InviteName.clean(""));
    assertNull(InviteName.clean(null));
    // trimmed before the cut: leading spaces do not take any of the 64
    assertEquals(times("a", 64), InviteName.clean("   " + times("a", 70)));
  }

  @Test public void theCutIsOnGraphemesThenOnBytes () {
    String family = "\uD83D\uDC69\u200D\uD83D\uDC69\u200D\uD83D\uDC67"; // one grapheme, 18 bytes
    assertEquals(times(family, 28), InviteName.clean(times(family, 29))); // 29 * 18 = 522 bytes, 28 * 18 = 504
    assertEquals(times("e\u0301", 64), InviteName.clean(times("e\u0301", 65)));
    assertEquals(times("a", 64), InviteName.clean(times("a\u202E", 65)));
    // 64 three-byte letters are 192 bytes: only the 64 apply
    assertEquals(times("\u4E2D", 64), InviteName.clean(times("\u4E2D", 64)));
  }

  @Test public void theLinkCarriesTheNameOnlyWhenThereIsOne () {
    String base = "https://ask.example.test/#i=as_x&t=AAAA&f=ab12";
    assertEquals(base + "&n=QWxleA", Circles.withName(base, "Alex"));
    assertEquals(base, Circles.withName(base, " \u202E "));
    assertEquals(base, Circles.withName(base, null));
    // an edit replaces the name the link had, and only the name: i, t and f stay as signed
    String edited = Circles.withName(Circles.withName(base, "Alex"), "Alex Lee");
    assertEquals(base + "&n=" + InviteName.field("Alex Lee"), edited);
    assertEquals("Alex Lee", InviteName.read(edited.substring(edited.indexOf("&n=") + 3)));
    assertEquals(base, Circles.withName(Circles.withName(base, "Alex"), ""));
    assertEquals(Circles.inviteLink("ask.example.test", "as_x", new byte[3], "ab12", "Alex"), base.replace("AAAA", Proto.b64u(new byte[3])) + "&n=QWxleA");
    assertFalse(Circles.inviteLink("ask.example.test", "as_x", new byte[3], "ab12", "").contains("&n="));
  }

  @Test public void theFieldStartsWithTheSignedNameElseTheSettingsOne () throws Exception {
    CircleLog log = new CircleLog(DemoCircles.fingerprint());
    log.merge(AsksFlowTest.get(Circles.LOGS));
    assertEquals(DemoCircles.OWNER, log.ownerName());
    // the signed leaf wins over what the settings answer says
    assertEquals(DemoCircles.OWNER, InviteName.prefill(log, "Someone Else"));
    // no leaf yet (the log has not come): the settings answer's name, cleaned like any other
    CircleLog empty = new CircleLog(DemoCircles.fingerprint());
    assertEquals("Rin Example", InviteName.prefill(empty, " Rin\u202E Example "));
    assertEquals("Rin Example", InviteName.prefill(null, "Rin Example"));
    assertEquals("", InviteName.prefill(empty, null));
    // Re-invite everyone's links carry it with no question asked
    for (String link : DemoCircles.reinviteLinks().values()) assertTrue(link, link.endsWith("&n=" + InviteName.field(DemoCircles.OWNER)));
  }
}

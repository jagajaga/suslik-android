/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.BreakIterator;
import java.util.function.Function;

/**
 * The owner's name an invite link carries in its optional fragment field {@code n} (PROTOCOL.md, the invite link), so
 * the invite page can greet with it before sign-in. One rule for the writer and the reader
 * (vectors/invite_name.json):
 * <ol>
 *   <li>drop Cc, Zl, Zp and the Bidi_Control set (a name must not reorder or hide the page's own words; ZWJ and the
 *   other format characters stay, they join emoji);</li>
 *   <li>trim White_Space at both ends;</li>
 *   <li>keep the first {@link #MAX_CLUSTERS} extended grapheme clusters (UAX #29), so an emoji or a letter with its
 *   marks is never split;</li>
 *   <li>while its UTF-8 is over {@link #MAX_BYTES} bytes, drop the last cluster.</li>
 * </ol>
 * Empty after that, the link leaves {@code n} out. {@code n} itself is base64url (no padding) of the UTF-8.
 */
public final class InviteName {
  private InviteName () { }

  public static final int MAX_CLUSTERS = 64;
  public static final int MAX_BYTES = 512;
  /** A reader ignores a longer {@code n} unread. */
  public static final int MAX_N_CHARS = 4096;

  /**
   * Where each extended grapheme cluster of a string ends. The app installs ICU's (android.icu.text.BreakIterator);
   * the JVM's own java.text one follows UAX #29 too since JDK 20, which the engine tests run on.
   */
  public static volatile Function<String, int[]> clusters = InviteName::javaClusters;

  static int[] javaClusters (String s) {
    BreakIterator g = BreakIterator.getCharacterInstance();
    g.setText(s);
    int[] ends = new int[s.length()];
    int n = 0;
    for (int e = g.next(); e != BreakIterator.DONE; e = g.next()) ends[n++] = e;
    return java.util.Arrays.copyOf(ends, n);
  }

  /** Step 1: Cc, Zl, Zp, and every bidi mark, embedding, override and isolate. */
  static boolean dropped (int c) {
    int t = Character.getType(c);
    if (t == Character.CONTROL || t == Character.LINE_SEPARATOR || t == Character.PARAGRAPH_SEPARATOR) return true;
    return c == 0x061C || c == 0x200E || c == 0x200F || (c >= 0x202A && c <= 0x202E) || (c >= 0x2066 && c <= 0x2069);
  }

  /**
   * Step 2's White_Space after step 1: the White_Space code points that are not Cc, Zl or Zp are exactly the space
   * separators (Zs: the no-break and ideographic spaces among them). Not U+FEFF or U+200B, which are not White_Space.
   */
  static boolean white (char c) {
    return Character.getType(c) == Character.SPACE_SEPARATOR;
  }

  /** The name as a link carries it; null when nothing is left (the link leaves {@code n} out), and for null. */
  public static String clean (String name) {
    if (name == null) return null;
    StringBuilder kept = new StringBuilder(name.length());
    name.codePoints().filter(c -> !dropped(c)).forEach(kept::appendCodePoint);
    int a = 0, b = kept.length();
    while (a < b && white(kept.charAt(a))) a++;
    while (b > a && white(kept.charAt(b - 1))) b--;
    String t = kept.substring(a, b);
    int[] ends = clusters.apply(t);
    int n = Math.min(ends.length, MAX_CLUSTERS);
    while (n > 0 && utf8(t.substring(0, ends[n - 1])) > MAX_BYTES) n--;
    String out = n == 0 ? "" : t.substring(0, ends[n - 1]);
    return out.isEmpty() ? null : out;
  }

  private static int utf8 (String s) {
    return s.getBytes(StandardCharsets.UTF_8).length;
  }

  /** The link's {@code n} for a name: base64url, no padding, of the cleaned UTF-8; null to leave {@code n} out. */
  public static String field (String name) {
    String c = clean(name);
    return c == null ? null : Proto.b64u(c.getBytes(StandardCharsets.UTF_8));
  }

  /** What a reader makes of an {@code n}: null for one over 4096 characters, not base64url or not UTF-8; cleaned. */
  public static String read (String n) {
    if (n == null || n.length() > MAX_N_CHARS) return null;
    byte[] bytes;
    try {
      bytes = Proto.unb64u(n);
    } catch (ProtoException e) {
      return null;
    }
    try {
      String s = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
      return clean(s);
    } catch (CharacterCodingException e) {
      return null;
    }
  }

  /**
   * What the name field starts with: the signed owner.name leaf, else the name the settings answer gives (a device
   * whose log has not come yet), cleaned; empty when neither has one.
   */
  public static String prefill (CircleLog log, String settingsName) {
    String signed = log == null ? null : log.ownerName();
    String name = signed != null && !signed.trim().isEmpty() ? signed : settingsName;
    String c = clean(name);
    return c == null ? "" : c;
  }

  /**
   * The cases of vectors/invite_name.json this device's rule gets wrong, one line each (empty: none), so the
   * captures can run the shared vectors through the phone's own ICU (SusDemoLinks "demo-invite-name-vectors").
   */
  public static java.util.List<String> differences (org.json.JSONObject vectors) throws org.json.JSONException {
    java.util.List<String> out = new java.util.ArrayList<>();
    org.json.JSONArray cases = vectors.getJSONArray("cases");
    for (int i = 0; i < cases.length(); i++) {
      org.json.JSONObject c = cases.getJSONObject(i);
      String want = c.isNull("n") ? null : c.getString("n"), got = field(c.getString("input"));
      String wantOut = c.isNull("output") ? null : c.getString("output"), gotOut = clean(c.getString("input"));
      if (!java.util.Objects.equals(want, got) || !java.util.Objects.equals(wantOut, gotOut)) out.add("case " + c.optString("why") + ": n " + got + ", want " + want);
    }
    org.json.JSONArray decode = vectors.getJSONArray("decode");
    for (int i = 0; i < decode.length(); i++) {
      org.json.JSONObject c = decode.getJSONObject(i);
      String want = c.isNull("output") ? null : c.getString("output"), got = read(c.getString("n"));
      if (!java.util.Objects.equals(want, got)) out.add("decode " + c.optString("why") + ": " + got + ", want " + want);
    }
    return out;
  }
}

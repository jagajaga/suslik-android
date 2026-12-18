/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The asker page's hosts, in the order this device learned them from the gateway's answers (which nothing signs). A
 * host named later is added, never put in the first one's place: a hijacked gateway could otherwise have a stop go to a
 * host of its own and be told the page has it. Every narrowing goes to each of them; only the first says the page has
 * it ({@link Outbox}). As on the Mac.
 */
public final class AskerHosts {
  private AskerHosts () {}

  /** The first is kept for good; a later one past this many takes the place of the oldest after it. */
  static final int MAX = 4;

  /** A host name and nothing else: no port, path, user or other scheme can ride in on it. */
  static boolean isHost (String h) {
    if (h == null || h.length() > 253 || h.indexOf('.') < 0) return false;
    for (int i = 0; i < h.length(); i++) {
      char c = h.charAt(i);
      if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '.' || c == '-')) return false;
    }
    return true;
  }

  /**
   * A server whose asker page has no address yet names a placeholder under {@code .invalid} (RFC 2606: no such host can
   * be). Learned first, it would hold the first place for good, and no stop would ever count as confirmed by the page.
   */
  static boolean isReal (String h) {
    String l = h.toLowerCase(Locale.ROOT);
    return !l.endsWith(".invalid") && !l.endsWith(".invalid.");
  }

  /** What was kept ([first], then [more], one a line), without a name that is no host or not a real one. */
  public static List<String> known (String first, String more) {
    List<String> out = new ArrayList<>();
    add(out, first);
    if (more != null) for (String h : more.split("\n")) add(out, h);
    return Collections.unmodifiableList(out);
  }

  /** [known] with [host] the gateway names now: added once, after those learned before it. */
  public static List<String> learn (List<String> known, String host) {
    List<String> out = new ArrayList<>(known);
    if (!add(out, host)) return known;
    if (out.size() > MAX) out.remove(1);
    return Collections.unmodifiableList(out);
  }

  private static boolean add (List<String> to, String h) {
    if (!isHost(h) || !isReal(h) || to.contains(h)) return false;
    to.add(h);
    return true;
  }
}

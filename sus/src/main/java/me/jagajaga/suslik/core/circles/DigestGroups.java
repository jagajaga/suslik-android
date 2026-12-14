/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */

package me.jagajaga.suslik.core.circles;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The Asks row's groups: every card counts in the group jagajaga/suslik frontdesk/vectors/digest_groups.json gives its
 * readiness (ready, held, needs_answer or review), the one table desk-core's digest counts and lines use too (GET
 * /v1/asks/digest), so the row and the digest never disagree. The table is vendored byte for byte
 * (src/main/resources/circles/digest_groups.json, the same file as the vectors' copy). A reason the table lacks counts
 * as review, as desk-core counts it.
 */
public final class DigestGroups {
  public static final String READY = "ready", HELD = "held", NEEDS_ANSWER = "needs_answer", REVIEW = "review";

  /**
   * The app's own name for a readiness desk-core names otherwise: a card the checker held ([AskCard#held]) is
   * desk-core's hold.
   */
  private static final Map<String, String> SAME_AS = Collections.singletonMap("held", "hold");

  /** Each group's digest line (core_words lines.&lt;id&gt;) and its count in the digest's counts, in the digest's order. */
  private static final String[][] LINES = {{NEEDS_ANSWER, "no_draft"}, {REVIEW, "review"}, {HELD, "held"}};

  private static volatile JSONObject table;

  private DigestGroups () { }

  static JSONObject table () {
    JSONObject t = table;
    if (t != null) return t;
    try (InputStream in = DigestGroups.class.getClassLoader().getResourceAsStream("circles/digest_groups.json")) {
      if (in == null) throw new IllegalStateException("the digest groups are not in the build");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      t = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
    } catch (java.io.IOException | JSONException e) {
      throw new IllegalStateException(e);
    }
    table = t;
    return t;
  }

  /** The group [readyCode] (a card's ready_reason, or [AskCard#readyCode]) counts in. */
  public static String group (String readyCode) {
    String code = SAME_AS.containsKey(readyCode) ? SAME_AS.get(readyCode) : readyCode;
    JSONObject reasons = table().optJSONObject("reasons");
    String g = reasons == null || code == null ? null : reasons.optString(code, null);
    return g != null ? g : REVIEW;
  }

  /**
   * Each group's count, every group present, in the table's order: the open, undecided [cards] not [queued] (a
   * decision about the ask waits in the offline queue), each in its readiness' group.
   */
  public static Map<String, Integer> count (List<AskCard> cards, Predicate<String> queued) {
    Map<String, Integer> by = new LinkedHashMap<>();
    org.json.JSONArray groups = table().optJSONArray("groups");
    if (groups != null) for (int i = 0; i < groups.length(); i++) by.put(groups.optString(i), 0);
    for (AskCard c : cards) {
      if (c.item.get("decided") instanceof Map || (c.state() != null && !"open".equals(c.state()))) continue;
      String ask = c.ask() != null ? c.ask() : c.item.get("ask") instanceof String ? (String) c.item.get("ask") : null;
      if (ask != null && queued.test(ask)) continue;
      by.merge(group(c.readyCode), 1, Integer::sum);
    }
    return by;
  }

  /** The digest's counts these groups make (its counts object's ready, no_draft, review and held). */
  public static Map<String, Integer> digestCounts (Map<String, Integer> by) {
    Map<String, Integer> out = new LinkedHashMap<>();
    out.put("ready", by.getOrDefault(READY, 0));
    for (String[] l : LINES) out.put(l[1], by.getOrDefault(l[0], 0));
    return out;
  }

  /** The row's lines in desk-core's [words] (lines.no_draft, lines.review, lines.held), only for a group with cards. */
  public static List<String> lines (Map<String, Integer> by, JSONObject words) {
    List<String> out = new ArrayList<>();
    if (words == null) return out;
    for (String[] l : LINES) {
      int n = by.getOrDefault(l[0], 0);
      String s = n > 0 ? Plural.word(words, "lines." + l[1], n) : null;
      if (s != null) out.add(s);
    }
    return out;
  }

  /** The digest line ids the groups stand for (the rest, expiring and any new one, are the digest's own). */
  public static boolean grouped (String lineId) {
    for (String[] l : LINES) if (l[1].equals(lineId)) return true;
    return false;
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */

package me.jagajaga.suslik.core.circles;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The day's automatic answers (phase 3, API.md AutoSummary): desk-core keeps only counts in clear; who got what is in
 * one part per release run, each sealed to the audit key (PROTOCOL.md §6, purpose "digest") as dCBOR
 * {v: 1, k: "auto_summary", day, sent: [{ask, person, intent, body, preview?}], fell_back: [{ask, person, reason}]}
 * (preview: the answer in the owner's language, as a card's; optional when read: none shows the body alone). The approver
 * device opens every part and merges them: a part that does not open, is of another kind or another day is left out
 * (and counted in [unopened]); an ask listed twice is shown once.
 */
public final class AutoSummary {
  public static final String PURPOSE = "digest";

  public final String day;
  /** The counts desk-core keeps in clear. */
  public final long sentCount, fellBackCount;
  /** Merged from the parts that opened, in their order. */
  public final List<Map<String, Object>> sent, fellBack;
  /** Parts that did not open or were not this day's summary. */
  public final int unopened;

  private AutoSummary (String day, long sentCount, long fellBackCount, List<Map<String, Object>> sent, List<Map<String, Object>> fellBack, int unopened) {
    this.day = day;
    this.sentCount = sentCount;
    this.fellBackCount = fellBackCount;
    this.sent = Collections.unmodifiableList(sent);
    this.fellBack = Collections.unmodifiableList(fellBack);
    this.unopened = unopened;
  }

  /** [summary] the answer's AutoSummary (as dCBOR values); [auditSeeds] this device's audit seeds (none: nothing opens). */
  @SuppressWarnings("unchecked")
  public static AutoSummary open (Map<String, Object> summary, List<byte[]> auditSeeds) {
    String day = summary.get("day") instanceof String ? (String) summary.get("day") : "";
    long sentCount = summary.get("sent") instanceof Long ? (Long) summary.get("sent") : 0;
    long fellBackCount = summary.get("fell_back") instanceof Long ? (Long) summary.get("fell_back") : 0;
    List<Map<String, Object>> sent = new ArrayList<>(), fellBack = new ArrayList<>();
    Set<String> seenSent = new HashSet<>(), seenFell = new HashSet<>();
    int unopened = 0;
    List<Object> parts = summary.get("sealed") instanceof List ? (List<Object>) summary.get("sealed") : Collections.emptyList();
    for (Object p : parts) {
      Map<String, Object> part = p instanceof String ? openPart(auditSeeds, (String) p) : null;
      if (part == null || !Long.valueOf(1).equals(part.get("v")) || !"auto_summary".equals(part.get("k")) || !day.equals(part.get("day"))) {
        unopened++;
        continue;
      }
      take(part.get("sent"), sent, seenSent, "intent", "body");
      take(part.get("fell_back"), fellBack, seenFell, "reason");
    }
    return new AutoSummary(day, sentCount, fellBackCount, sent, fellBack, unopened);
  }

  private static Map<String, Object> openPart (List<byte[]> auditSeeds, String sealed) {
    try {
      return Dcbor.map(Dcbor.decode(Seal.openAny(auditSeeds, PURPOSE, sealed)), "an automatic answers part");
    } catch (RuntimeException e) {
      return null;
    }
  }

  /** The entries of [list] with a string ask and person (and each of [fields] a string), once per ask. */
  @SuppressWarnings("unchecked")
  private static void take (Object list, List<Map<String, Object>> out, Set<String> seen, String... fields) {
    if (!(list instanceof List)) return;
    each:
    for (Object o : (List<Object>) list) {
      if (!(o instanceof Map)) continue;
      Map<String, Object> e = (Map<String, Object>) o;
      if (!(e.get("ask") instanceof String) || !(e.get("person") instanceof String)) continue;
      for (String f : fields) if (!(e.get(f) instanceof String)) continue each;
      if (!seen.add((String) e.get("ask"))) continue;
      out.add(Collections.unmodifiableMap(new LinkedHashMap<>(e)));
    }
  }
}

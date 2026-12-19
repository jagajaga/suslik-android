/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */

package me.jagajaga.suslik.core.circles;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * How many asks wait for him: the one count behind the side menu's Asks badge and the Asks page's line, so the two
 * never disagree. An ask waits while it is open, undecided and not queued, whatever its readiness (a card that failed
 * verification waits too: only he can deny it); a collapsed peer's asks ("Dana sent 14 more") wait as well. The line
 * is line.asks with {n} the badge, line.asks.none when there is no ask at all, line.asks.allClear when none waits.
 */
public final class AsksCount {
  /** The badge: asks waiting for him. */
  public final int waiting;
  /** Every ask the answer listed (cards and collapsed), waiting or not. */
  public final int total;

  private AsksCount (int waiting, int total) {
    this.waiting = waiting;
    this.total = total;
  }

  /**
   * [cards] the Asks answer's cards (verified or not); [collapsed] its collapsed asks' ids; [queued] whether a decision
   * about an ask waits in the offline queue.
   */
  public static AsksCount of (List<AskCard> cards, Collection<String> collapsed, Predicate<String> queued) {
    Set<String> all = new LinkedHashSet<>(), waiting = new LinkedHashSet<>();
    for (AskCard c : cards) {
      String ask = c.ask() != null ? c.ask() : c.item.get("ask") instanceof String ? (String) c.item.get("ask") : null;
      if (ask == null || !all.add(ask)) continue;
      // an answer he took back, or that came back unsent, still waits for him ([AskCard.answered])
      // one he declined waits for nothing more from him (its "Tell them no" is his to take or leave)
      if (!AskCard.answered(c.item.get("decided")) && !c.wasDeclined() && !queued.test(ask) && (c.state() == null || "open".equals(c.state()))) waiting.add(ask);
    }
    for (String ask : collapsed) if (ask != null && all.add(ask) && !queued.test(ask)) waiting.add(ask);
    return new AsksCount(waiting.size(), all.size());
  }

  /** The page's line in the answer's [words] (its text, or null when the answer has none); the count by [Plural]. */
  public String line (org.json.JSONObject words) {
    if (words == null) return null;
    if (total == 0) return words.optString("line.asks.none", null);
    if (waiting == 0) return words.optString("line.asks.allClear", null);
    return Plural.word(words, "line.asks", waiting);
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * The Inbox page's parts, in order: what waits for him ({@link InboxNeeds#asks}: the count beside the title, on the bar
 * and over the chats), what is only news and unread, then what is done, by the phone's own day. Pure (JVM-tested).
 */
public final class InboxGroups {
  public enum Part { WAITING, NEW, TODAY, YESTERDAY, EARLIER }

  /** The button that means "let me change it": a tap sends it and opens the conversation, where he writes what. */
  public static final String EDIT = "edit";

  private InboxGroups () { }

  public static Part of (boolean read, boolean asks, long createdAt, long now, ZoneId zone) {
    if (!read) return asks ? Part.WAITING : Part.NEW;
    LocalDate day = Instant.ofEpochSecond(createdAt).atZone(zone).toLocalDate();
    LocalDate today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate();
    if (!day.isBefore(today)) return Part.TODAY;
    return day.equals(today.minusDays(1)) ? Part.YESTERDAY : Part.EARLIER;
  }

  public static String header (Part part) {
    switch (part) {
      case NEW: return "New";
      case TODAY: return "Done today";
      case YESTERDAY: return "Yesterday";
      case EARLIER: return "Earlier";
      default: return "";
    }
  }

  /** Beside the title. */
  public static String note (int waiting) {
    return waiting == 0 ? "Nothing waiting" : waiting + " waiting";
  }

  /**
   * Whether an item he has read may carry the "done" tick: one that asked something only once its button was tapped on
   * this phone. Opening it marks it read too, and that is no answer.
   */
  public static boolean settled (boolean asks, boolean answered) {
    return !asks || answered;
  }

  /** The answers kept on the phone, newest last, at most [max]: [id] added to [saved] (ids joined with a line break). */
  public static String remember (String saved, String id, int max) {
    List<String> ids = new ArrayList<>();
    if (saved != null) for (String s : saved.split("\n")) if (!s.isEmpty() && !s.equals(id)) ids.add(s);
    ids.add(id);
    return String.join("\n", ids.subList(Math.max(0, ids.size() - max), ids.size()));
  }
}

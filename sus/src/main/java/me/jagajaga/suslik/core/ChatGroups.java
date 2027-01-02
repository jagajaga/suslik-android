/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * The chat list's groups: pinned chats, those active today, the earlier ones. They follow the list's own order
 * ({@link TdFactory#order}), so a group is never split and a pin moved by hand stays where it was put.
 */

public final class ChatGroups {
  private ChatGroups () { }

  public static final int NONE = 0, ARCHIVE = 1, PINNED = 2, TODAY = 3, EARLIER = 4;

  /**
   * The group of a chat at {@code order} in its list. {@code midnight}: when today began, in seconds. A folder's list
   * says "not pinned" for a pinned chat and still keeps it on top: its order says so.
   */
  public static int of (long order, boolean pinned, long midnight) {
    if (pinned || order >= 1L << TdFactory.PIN_SHIFT) return PINNED;
    return order >> 20 >= midnight ? TODAY : EARLIER;
  }

  /** What stands over a group; null for none. */
  public static String title (int group) {
    switch (group) {
      case PINNED: return "Pinned";
      case TODAY: return "Today";
      case EARLIER: return "Earlier";
      default: return null;
    }
  }

  /** A folder's name as its chip shows it: the emoji it starts with apart from its words ({"📁", "Travel"}). */
  public static String[] folderName (String name) {
    String s = name.trim();
    int space = s.indexOf(' ');
    if (space <= 0 || space == s.length() - 1) return new String[] {"", s};
    String first = s.substring(0, space);
    for (int i = 0; i < first.length(); i += Character.charCount(first.codePointAt(i))) {
      int c = first.codePointAt(i);
      if (c < 0x2000 || Character.isLetterOrDigit(c)) return new String[] {"", s};
    }
    return new String[] {first, s.substring(space + 1).trim()};
  }

  /** "Work · 3": a name with its unread count. */
  public static String withCount (String name, int count) {
    return count <= 0 ? name : name + " · " + (count > 999 ? "999+" : Integer.toString(count));
  }
}

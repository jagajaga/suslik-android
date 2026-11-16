/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.List;

/**
 * "Chat about these" on chats selected in the chat list (pure, JVM-tested): how many may be picked, and the demo
 * server's title and first line, worded as the gateway's (suslik-gateway src/chat-merge.js).
 */
// feature: chats.merge
public final class ChatMerge {
  private ChatMerge () { }

  public static final int MIN = 2, MAX = 10;

  /** True when [n] chats can be merged. */
  public static boolean allowed (int n) {
    return n >= MIN && n <= MAX;
  }

  /** "A + B" / "A + B + 3 more" (RU "ещё 3"), at most 128 characters. */
  public static String title (List<String> titles, boolean ru) {
    String head = titles.size() > 1 ? titles.get(0) + " + " + titles.get(1) : titles.isEmpty() ? "" : titles.get(0);
    int more = titles.size() - 2;
    String out = more > 0 ? head + " + " + (ru ? "ещё " + more : more + " more") : head;
    return out.length() > 128 ? out.substring(0, 127) + "…" : out;
  }

  /** The chat's first (bot) line: the sources, each a suslik://chat link. */
  public static String message (List<Long> ids, List<String> titles, boolean ru) {
    StringBuilder list = new StringBuilder();
    for (int i = 0; i < ids.size(); i++) {
      if (i > 0) list.append('\n');
      list.append(i + 1).append(". [").append(titles.get(i).replace("[", "").replace("]", "")).append("](suslik://chat/").append(ids.get(i)).append(')');
    }
    int n = ids.size();
    return ru
      ? "Этот чат объединяет " + n + " " + (n < 5 ? "чата" : "чатов") + ":\n" + list + "\n\nСпрашивайте о них вместе."
      : "This chat brings together " + n + " chats:\n" + list + "\n\nAsk me about them together.";
  }
}

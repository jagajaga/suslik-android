/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The visible first line of a chat started from meetings, as suslik-gateway writes it (src/meeting-context.js):
 * "📎 **Context: N meetings**", each meeting as a suslik://meeting link with its date and length, and whether the
 * transcripts had to be trimmed. The gateway owns it on a real account; the offline demo writes it here.
 */
public final class MeetingContextText {
  private MeetingContextText () { }

  public static final class Meeting {
    public final String id;
    public final String title;
    /** The day, "Oct 29" (no time: Telegram X breaks lines at ':'), or empty. */
    public final String date;
    public final double durationS;

    public Meeting (String id, String title, String date, double durationS) {
      this.id = id;
      this.title = title;
      this.date = date == null ? "" : date;
      this.durationS = durationS;
    }
  }

  public static String count (int n, boolean ru) {
    if (!ru) return n + (n == 1 ? " meeting" : " meetings");
    int d = n % 10, h = n % 100;
    String w = d == 1 && h != 11 ? "встреча" : d >= 2 && d <= 4 && (h < 12 || h > 14) ? "встречи" : "встреч";
    return n + " " + w;
  }

  /** The chat's name: the title, two short titles joined, else "N meetings". */
  public static String chatTitle (List<Meeting> list, boolean ru) {
    if (list.size() == 1 && notEmpty(list.get(0).title)) return list.get(0).title;
    if (list.size() == 2 && notEmpty(list.get(0).title) && notEmpty(list.get(1).title)
      && list.get(0).title.length() + list.get(1).title.length() <= 50) return list.get(0).title + " + " + list.get(1).title;
    return count(list.size(), ru);
  }

  /** @param trimmedPercent share of the transcripts kept when they had to be cut, or null when all fit. */
  public static String message (List<Meeting> list, boolean ru, Integer trimmedPercent) {
    List<String> out = new ArrayList<>();
    out.add("📎 **" + (ru ? "Контекст" : "Context") + ": " + count(list.size(), ru) + "**");
    out.add("");
    for (int i = 0; i < list.size(); i++) {
      Meeting m = list.get(i);
      String title = (notEmpty(m.title) ? m.title : ru ? "Без названия" : "Untitled").replace("[", "").replace("]", "");
      long min = Math.round(m.durationS / 60);
      String len = min > 0 ? min + (ru ? " мин" : " min") : "";
      String when = m.date.isEmpty() ? len : len.isEmpty() ? m.date : m.date + " · " + len;
      out.add((i + 1) + ". [" + title + "](" + SusLink.meeting(m.id).toUri() + ")" + (when.isEmpty() ? "" : " — " + when));
    }
    out.add("");
    if (trimmedPercent != null) {
      out.add(ru ? "✂️ Расшифровки вместе слишком длинные: я вижу сводки целиком и расшифровки, сокращённые до " + trimmedPercent + "% (недостающее дочитаю, если понадобится)."
        : "✂️ The transcripts are too long together: I have the summaries in full and the transcripts trimmed to " + trimmedPercent + "% (I can read the rest when a question needs it).");
    } else {
      boolean one = list.size() == 1;
      out.add(ru ? "Я вижу " + (one ? "её" : "их") + " участников, " + (one ? "сводку" : "сводки") + " и полные расшифровки. Спрашивайте."
        : "I have their participants, summaries and full transcripts. Ask away.");
    }
    return String.join("\n", out);
  }

  private static boolean notEmpty (String s) { return s != null && !s.trim().isEmpty(); }
}

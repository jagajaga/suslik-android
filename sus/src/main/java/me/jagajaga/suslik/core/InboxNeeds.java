package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collection;
import java.util.Collections;

/**
 * What the Inbox still holds for its owner: how many items wait for something from them, the one number that the bottom
 * bar's badge, the strip over the chat list, More and the Inbox's own title show; and the unread count, news included.
 *
 * An item needs its owner when it is unread and asks for a decision: it has buttons or a card to fill in, is urgent, or is of a kind that is
 * never only news (a reminder, a mail, a security notice, a birthday, money). A finished summary, the morning brief or a
 * backup is news: unread, nothing to do.
 */
public final class InboxNeeds {
  private InboxNeeds () { }

  private static final java.util.List<String> ASKING = java.util.Arrays.asList("reminder", "email", "security", "birthday", "money");

  /** Whether an unread item waits for its owner. */
  public static boolean asks (String kind, boolean high, boolean hasActions) {
    return hasActions || high || ASKING.contains(kind);
  }

  public static final class Counts {
    public final int unread, needs;

    public Counts (int unread, int needs) {
      this.unread = unread;
      this.needs = needs;
    }

    @Override
    public boolean equals (Object o) {
      return o instanceof Counts && ((Counts) o).unread == unread && ((Counts) o).needs == needs;
    }

    @Override
    public int hashCode () {
      return unread * 31 + needs;
    }

    @Override
    public String toString () {
      return unread + " unread, " + needs + " waiting";
    }
  }

  public static final Counts NONE = new Counts(0, 0);

  /**
   * Counts GET /api/v1/inbox. {@code waiting}: what this phone has still to send ("inbox:&lt;id&gt;:read", ":dismiss"), which
   * the Inbox page already shows as done. Null when the answer is not one.
   */
  public static Counts count (String json, Collection<String> waiting) {
    try {
      Collection<String> sent = waiting != null ? waiting : Collections.<String>emptySet();
      JSONArray items = new JSONObject(json).getJSONArray("items");
      int unread = 0, needs = 0;
      for (int i = 0; i < items.length(); i++) {
        JSONObject o = items.getJSONObject(i);
        String id = o.optString("id");
        if (o.optBoolean("read") || sent.contains("inbox:" + id + ":read") || sent.contains("inbox:" + id + ":dismiss")) continue;
        unread++;
        JSONArray actions = o.optJSONArray("actions");
        if (asks(o.optString("kind", "info"), "high".equals(o.optString("priority")), (actions != null && actions.length() > 0) || o.optBoolean("hasCard"))) needs++;
      }
      return new Counts(unread, needs);
    } catch (org.json.JSONException e) {
      return null;
    }
  }

  /** "1 thing needs you", "2 things need you"; null for none. */
  public static String text (int needs) {
    return needs <= 0 ? null : needs == 1 ? "1 thing needs you" : needs + " things need you";
  }
}

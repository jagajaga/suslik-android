/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;

/**
 * Review comments on selected text (owner: "give comments on selected text and send them when I finish"): pending per
 * chat, kept on this phone in a file next to the account's session like {@link Drafts}, until they go out as one
 * message whose bubble is {@link #displayText} and whose prompt to the bot is {@link #prompt}. Read by the UI thread
 * while drawing and written on tap, so every method is synchronized and hands out immutable {@link Comment}s.
 */
// feature: chat.comments.selection
public final class TextComments {
  static final String FILE_NAME = "suslik-comments.json";
  /** Longest fragment shown in the sent bubble; the bot always gets all of it. */
  static final int DISPLAY_QUOTE_CHARS = 90;
  public static final int MAX_QUOTE_CHARS = 4000;

  /** One comment. Offsets are into the message's displayed text ([start, end)). */
  public static final class Comment {
    public final String id;
    public final long chatId, messageId;
    public final int start, end;
    public final String quote, text;
    /** The commented message's date (seconds) and whether the bot wrote it. */
    public final int messageDate;
    public final boolean fromBot;
    /** When it was last saved (ms): the newest one is the tray's preview. */
    public final long savedAt;

    Comment (String id, long chatId, long messageId, int start, int end, String quote, String text, int messageDate, boolean fromBot, long savedAt) {
      this.id = id;
      this.chatId = chatId;
      this.messageId = messageId;
      this.start = start;
      this.end = end;
      this.quote = quote;
      this.text = text;
      this.messageDate = messageDate;
      this.fromBot = fromBot;
      this.savedAt = savedAt;
    }

    Comment with (int start, int end, String text, long savedAt) {
      return new Comment(id, chatId, messageId, start, end, quote, text, messageDate, fromBot, savedAt);
    }
  }

  /** What one send needs: the bubble's text and the prompt for the bot. */
  public static final class Outgoing {
    public final String text, prompt;

    Outgoing (String text, String prompt) {
      this.text = text;
      this.prompt = prompt;
    }
  }

  private static volatile TextComments current = new TextComments(null);

  /** The signed-in account's comments (replaced when an engine opens its session). */
  public static TextComments current () {
    return current;
  }

  static void install (TextComments store) {
    current = store;
  }

  private final File file;
  private final LinkedHashMap<Long, List<Comment>> byChat = new LinkedHashMap<>();

  TextComments (File databaseDirectory) {
    this.file = databaseDirectory != null ? new File(databaseDirectory, FILE_NAME) : null;
  }

  // State

  /**
   * Adds a comment on [start, end) of a message. The same range again is the same comment: it is updated, not doubled.
   * An empty comment or fragment adds nothing (null).
   */
  public synchronized Comment add (long chatId, long messageId, int start, int end, String quote, String text, int messageDate, boolean fromBot) {
    String body = text != null ? text.trim() : "";
    String fragment = quote != null ? quote : "";
    if (body.isEmpty() || fragment.trim().isEmpty() || end <= start) return null;
    long now = System.currentTimeMillis();
    List<Comment> list = byChat.get(chatId);
    if (list == null) {
      list = new ArrayList<>();
      byChat.put(chatId, list);
    }
    for (int i = 0; i < list.size(); i++) {
      Comment c = list.get(i);
      if (c.messageId == messageId && c.start == start && c.end == end) {
        Comment updated = c.with(start, end, body, now);
        list.set(i, updated);
        save();
        return updated;
      }
    }
    Comment c = new Comment(UUID.randomUUID().toString(), chatId, messageId, start, end, fragment, body, messageDate, fromBot, now);
    list.add(c);
    save();
    return c;
  }

  /** The comment already on exactly this range, if any (the editor then opens it). */
  public synchronized Comment onRange (long chatId, long messageId, int start, int end) {
    List<Comment> list = byChat.get(chatId);
    if (list != null) for (Comment c : list) if (c.messageId == messageId && c.start == start && c.end == end) return c;
    return null;
  }

  /** Changes a comment's text; an empty text removes it. Returns whether it existed. */
  public synchronized boolean edit (String id, String text) {
    String body = text != null ? text.trim() : "";
    if (body.isEmpty()) return remove(id);
    for (List<Comment> list : byChat.values()) {
      for (int i = 0; i < list.size(); i++) {
        Comment c = list.get(i);
        if (c.id.equals(id)) {
          list.set(i, c.with(c.start, c.end, body, System.currentTimeMillis()));
          save();
          return true;
        }
      }
    }
    return false;
  }

  public synchronized boolean remove (String id) {
    for (Map.Entry<Long, List<Comment>> e : byChat.entrySet()) {
      List<Comment> list = e.getValue();
      for (int i = 0; i < list.size(); i++) {
        if (list.get(i).id.equals(id)) {
          list.remove(i);
          if (list.isEmpty()) byChat.remove(e.getKey());
          save();
          return true;
        }
      }
    }
    return false;
  }

  public synchronized int count (long chatId) {
    List<Comment> list = byChat.get(chatId);
    return list != null ? list.size() : 0;
  }

  /** A chat's comments in reading order: by message, then by place in it. */
  public synchronized List<Comment> list (long chatId) {
    List<Comment> list = byChat.get(chatId);
    List<Comment> out = list != null ? new ArrayList<>(list) : new ArrayList<>();
    out.sort(READING_ORDER);
    return out;
  }

  /** The most recently saved comment of a chat (the tray's preview), null without any. */
  public synchronized Comment latest (long chatId) {
    List<Comment> list = byChat.get(chatId);
    if (list == null) return null;
    Comment best = null;
    for (Comment c : list) if (best == null || c.savedAt >= best.savedAt) best = c;
    return best;
  }

  /** The newest saved time in seconds, which counts as the chat's activity like a draft's date; 0 without comments. */
  public synchronized int date (long chatId) {
    Comment c = latest(chatId);
    return c != null ? (int) (c.savedAt / 1000L) : 0;
  }

  public synchronized List<Comment> forMessage (long chatId, long messageId) {
    List<Comment> list = byChat.get(chatId);
    if (list == null) return java.util.Collections.emptyList();
    List<Comment> out = new ArrayList<>();
    for (Comment c : list) if (c.messageId == messageId) out.add(c);
    return out;
  }

  public synchronized boolean hasMessage (long chatId, long messageId) {
    List<Comment> list = byChat.get(chatId);
    if (list != null) for (Comment c : list) if (c.messageId == messageId) return true;
    return false;
  }

  // feature: chats.sync.drafts
  /** The chats that have pending comments. */
  public synchronized List<Long> chatIds () {
    return new ArrayList<>(byChat.keySet());
  }

  /**
   * Another device's pending comments of a chat (the gateway's draft): they replace this phone's. Returns whether
   * anything changed.
   */
  synchronized boolean replaceChat (long chatId, List<Comment> list) {
    List<Comment> old = byChat.get(chatId);
    if (sameComments(old, list)) return false;
    if (list == null || list.isEmpty()) byChat.remove(chatId);
    else byChat.put(chatId, new ArrayList<>(list));
    save();
    return true;
  }

  private static boolean sameComments (List<Comment> a, List<Comment> b) {
    int na = a != null ? a.size() : 0, nb = b != null ? b.size() : 0;
    if (na != nb) return false;
    for (int i = 0; i < na; i++) {
      Comment x = a.get(i), y = b.get(i);
      if (!x.id.equals(y.id) || x.messageId != y.messageId || !x.quote.equals(y.quote) || !x.text.equals(y.text)) return false;
    }
    return true;
  }

  /** Chat deleted: its comments go with it. */
  public synchronized boolean removeChat (long chatId) {
    if (byChat.remove(chatId) == null) return false;
    save();
    return true;
  }

  /** Drops comments of chats not in [known] (deleted elsewhere). */
  public synchronized List<Long> retainOnly (Collection<Long> known) {
    Set<Long> keep = new HashSet<>(known);
    List<Long> gone = new ArrayList<>();
    for (Long id : byChat.keySet()) if (!keep.contains(id)) gone.add(id);
    for (Long id : gone) byChat.remove(id);
    if (!gone.isEmpty()) save();
    return gone;
  }

  /** Signed out: nothing is kept. */
  public synchronized void clear () {
    byChat.clear();
    if (file != null && file.exists() && !file.delete()) SusEngine.log("cannot delete comments");
  }

  /** How many comments this store holds over all chats. */
  public synchronized int total () {
    int n = 0;
    for (List<Comment> list : byChat.values()) n += list.size();
    return n;
  }

  /**
   * Hands a chat's comments over for sending and removes them: from here on the message's outbox item holds them
   * (Resend included). Null when there are none. A note alone is a plain message, not this.
   */
  public synchronized Outgoing take (long chatId, String note, TimeZone zone) {
    Outgoing out = outgoing(chatId, note, zone);
    if (out != null) removeChat(chatId);
    return out;
  }

  /** What {@link #take} would hand over, with the comments still pending: the send can still be refused. */
  public synchronized Outgoing outgoing (long chatId, String note, TimeZone zone) {
    List<Comment> list = list(chatId);
    return list.isEmpty() ? null : new Outgoing(displayText(list, note), prompt(list, note, zone));
  }

  private static final Comparator<Comment> READING_ORDER = (a, b) -> {
    if (a.messageId != b.messageId) return Long.compare(a.messageId, b.messageId);
    if (a.start != b.start) return Integer.compare(a.start, b.start);
    return Integer.compare(a.end, b.end);
  };

  // Geometry over the message's text

  /**
   * Where a comment sits in the message's current text: its own range while the text there is still its fragment,
   * else the occurrence nearest to it (the bot's message was edited, or finished streaming); null when the fragment
   * is gone, so nothing wrong is highlighted. The comment itself stays, and still goes to the bot with its fragment.
   */
  public static int[] locate (Comment c, String text) {
    if (text == null) return null;
    if (c.start >= 0 && c.end <= text.length() && text.startsWith(c.quote, c.start) && c.end - c.start == c.quote.length()) return new int[] {c.start, c.end};
    int best = -1;
    for (int i = text.indexOf(c.quote); i >= 0; i = text.indexOf(c.quote, i + 1)) {
      if (best < 0 || Math.abs(i - c.start) < Math.abs(best - c.start)) best = i;
    }
    return best >= 0 ? new int[] {best, best + c.quote.length()} : null;
  }

  /** The ranges to paint: overlapping or touching comments are one range, so an overlap is not painted darker. */
  public static List<int[]> merged (List<Comment> comments, String text) {
    List<int[]> ranges = new ArrayList<>();
    for (Comment c : comments) {
      int[] at = locate(c, text);
      if (at != null) ranges.add(at);
    }
    ranges.sort((a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]));
    List<int[]> out = new ArrayList<>();
    for (int[] r : ranges) {
      int[] last = out.isEmpty() ? null : out.get(out.size() - 1);
      if (last != null && r[0] <= last[1]) last[1] = Math.max(last[1], r[1]);
      else out.add(new int[] {r[0], r[1]});
    }
    return out;
  }

  /** The comment under a text offset: the narrowest one holding it (an overlap's inner comment stays reachable), newest on a tie. */
  public static Comment at (List<Comment> comments, String text, int offset) {
    Comment best = null;
    int bestLength = Integer.MAX_VALUE;
    for (Comment c : comments) {
      int[] r = locate(c, text);
      if (r == null || offset < r[0] || offset >= r[1]) continue;
      int length = r[1] - r[0];
      if (length < bestLength || (length == bestLength && c.savedAt >= best.savedAt)) {
        best = c;
        bestLength = length;
      }
    }
    return best;
  }

  /**
   * One box per line out of per-run boxes ({@code {left, top, right, bottom}}, SelectionLayout.rects): runs of one line
   * become a single rounded highlight instead of a row of pills with seams.
   */
  public static List<float[]> joinLines (List<float[]> rects) {
    List<float[]> out = new ArrayList<>();
    for (float[] r : rects) {
      float[] last = out.isEmpty() ? null : out.get(out.size() - 1);
      if (last != null && r[1] < last[3] && r[3] > last[1] && r[0] <= last[2] + 1f && r[2] >= last[0] - 1f) {
        last[0] = Math.min(last[0], r[0]);
        last[1] = Math.min(last[1], r[1]);
        last[2] = Math.max(last[2], r[2]);
        last[3] = Math.max(last[3], r[3]);
      } else {
        out.add(new float[] {r[0], r[1], r[2], r[3]});
      }
    }
    return out;
  }

  // What is sent

  private static String oneLine (String s) {
    return s.replaceAll("\\s+", " ").trim();
  }

  /** Markup characters of a fragment stay what they are: the gateway's Telegram copy reads the same escapes. */
  private static String escapeMarkup (String s) {
    StringBuilder b = new StringBuilder(s.length() + 8);
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '*' || c == '_' || c == '`' || c == '~' || c == '[' || c == ']' || c == '\\') b.append('\\');
      b.append(c);
    }
    return b.toString();
  }

  /** A fragment for the bubble: on one line, cut at a word when it is long. */
  static String shortQuote (String quote, int max) {
    String s = oneLine(quote);
    if (s.length() <= max) return s;
    int cut = s.lastIndexOf(' ', max);
    if (cut < max / 2) cut = max;
    return s.substring(0, cut).trim() + "…";
  }

  /** The sent bubble (markdown): {@code 1. *«fragment»* → comment} per comment, then the overall note. */
  public static String displayText (List<Comment> comments, String note) {
    StringBuilder b = new StringBuilder();
    int n = 0;
    for (Comment c : comments) {
      if (n > 0) b.append('\n');
      b.append(++n).append(". *«").append(escapeMarkup(shortQuote(c.quote, DISPLAY_QUOTE_CHARS))).append("»* → ").append(oneLine(c.text));
    }
    String extra = note != null ? note.trim() : "";
    if (!extra.isEmpty()) b.append("\n\n").append(extra);
    return b.toString();
  }

  /**
   * What the bot gets: an instruction to answer every comment, then for each one the message's author and time, the
   * exact fragment (as a quote block, so a multi-line one stays whole) and the comment, then the overall note.
   */
  public static String prompt (List<Comment> comments, String note, TimeZone zone) {
    SimpleDateFormat format = new SimpleDateFormat("d MMM yyyy HH:mm 'UTC'XXX", Locale.ENGLISH);
    format.setTimeZone(zone);
    int count = comments.size();
    StringBuilder b = new StringBuilder();
    b.append("[Suslik text comments] The owner selected ").append(count).append(count == 1 ? " fragment" : " fragments")
      .append(" of this chat and commented on ").append(count == 1 ? "it" : "each")
      .append(". Answer ").append(count == 1 ? "the comment" : "every comment, under its number, in one reply; do not skip any")
      .append(". Where a comment asks for a change, make it or say why not.\n");
    int n = 0;
    for (Comment c : comments) {
      b.append("\nComment ").append(++n).append(", on ").append(c.fromBot ? "your message" : "the owner's own message");
      if (c.messageDate > 0) b.append(" of ").append(format.format(new Date(c.messageDate * 1000L)));
      b.append(".\nFragment:\n");
      for (String line : c.quote.split("\n", -1)) b.append("> ").append(line).append('\n');
      b.append("His comment: ").append(c.text).append('\n');
    }
    String extra = note != null ? note.trim() : "";
    if (!extra.isEmpty()) b.append("\nHis overall note: ").append(extra).append('\n');
    return b.toString().trim();
  }

  /** "3 comments" / "3 комментария". */
  public static String countText (int n, boolean russian) {
    if (!russian) return n + (n == 1 ? " comment" : " comments");
    int d = n % 10, h = n % 100;
    if (d == 1 && h != 11) return n + " комментарий";
    if (d >= 2 && d <= 4 && (h < 12 || h > 14)) return n + " комментария";
    return n + " комментариев";
  }

  // File

  /** Reads the file (replacing what is held). */
  synchronized void load () {
    byChat.clear();
    if (file == null || !file.isFile()) return;
    try (InputStream in = new FileInputStream(file)) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int read;
      while ((read = in.read(buf)) > 0) bytes.write(buf, 0, read);
      JSONArray arr = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8)).optJSONArray("comments");
      if (arr == null) return;
      for (int i = 0; i < arr.length(); i++) {
        JSONObject o = arr.getJSONObject(i);
        String id = o.optString("id", ""), quote = o.optString("quote", ""), text = o.optString("text", "");
        long chatId = o.optLong("chatId"), messageId = o.optLong("messageId");
        if (id.isEmpty() || chatId == 0 || messageId == 0 || quote.isEmpty() || text.isEmpty()) continue;
        Comment c = new Comment(id, chatId, messageId, o.optInt("start"), o.optInt("end"), quote, text, o.optInt("messageDate"), o.optBoolean("fromBot"), o.optLong("savedAt"));
        List<Comment> list = byChat.get(chatId);
        if (list == null) {
          list = new ArrayList<>();
          byChat.put(chatId, list);
        }
        list.add(c);
      }
    } catch (IOException | JSONException e) {
      SusEngine.log("cannot read comments: %s", e.getClass().getSimpleName());
    }
  }

  private void save () {
    if (file == null) return;
    JSONArray arr = new JSONArray();
    try {
      for (List<Comment> list : byChat.values()) {
        for (Comment c : list) {
          JSONObject o = new JSONObject();
          o.put("id", c.id);
          o.put("chatId", c.chatId);
          o.put("messageId", c.messageId);
          o.put("start", c.start);
          o.put("end", c.end);
          o.put("quote", c.quote);
          o.put("text", c.text);
          o.put("messageDate", c.messageDate);
          o.put("fromBot", c.fromBot);
          o.put("savedAt", c.savedAt);
          arr.put(o);
        }
      }
    } catch (JSONException e) {
      SusEngine.log("cannot write comments: %s", e.getClass().getSimpleName());
      return;
    }
    if (arr.length() == 0) {
      if (file.exists() && !file.delete()) SusEngine.log("cannot delete comments");
      return;
    }
    File dir = file.getParentFile();
    if (dir != null && !dir.exists() && !dir.mkdirs()) SusEngine.log("cannot create the comments folder");
    File tmp = new File(file.getPath() + ".tmp");
    try (OutputStream out = new FileOutputStream(tmp)) {
      out.write(("{\"comments\":" + arr + "}").getBytes(StandardCharsets.UTF_8));
    } catch (IOException e) {
      SusEngine.log("cannot write comments: %s", e.getClass().getSimpleName());
      return;
    }
    if (!tmp.renameTo(file)) SusEngine.log("cannot move comments into place");
  }
}

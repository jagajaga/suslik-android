/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The demo server's "Continue in new chat" (gateway src/new-thread.js): a new chat in the source chat's folders whose
 * first bot message is a digest of the message and what follows, linked back, and the "→ Continued in" line in the
 * source. "Trip to Varmond" has two automations (the check-in reminder can move, the price watch cannot); the other
 * chats have none. Answers 404 / 409 as the gateway does, moves an automation only when asked, and starts again on
 * POST …/continue/demo-reset (the captures run the pages once per theme and size).
 */
// feature: chats.new_thread
final class DemoNewThread {
  private static final Pattern CONTINUE = Pattern.compile("^/api/v1/chats/(\\d+)/continue(/automations)?$");
  static final String RESET = "/api/v1/chats/continue/demo-reset";

  /** A continue the demo made: the new chat, its source and the line it added there. */
  private static final class Made {
    final long id, sourceId, chatId, lineId;
    final String clientKey;

    Made (long id, long sourceId, long chatId, long lineId, String clientKey) {
      this.id = id;
      this.sourceId = sourceId;
      this.chatId = chatId;
      this.lineId = lineId;
      this.clientKey = clientKey;
    }
  }

  /** The demo's digests (the model's on the gateway): the new chat's name, what it is about, decided, open. */
  private static final Map<String, String[]> DIGESTS = new HashMap<>();
  static {
    DIGESTS.put("Trip to Varmond", new String[] {"Varmond: before Tuesday",
      "Getting ready for Tuesday: Puffair XX 4417 at 07:05 and four nights at Casa Exemplo.",
      "a reminder when check-in opens on Monday at 07:05",
      "tell the hotel the arrival time (around 10:30)"});
    DIGESTS.put("Week plan", new String[] {"Promises this week",
      "What you promised people this week.",
      "send Blake Ito Item 1 by Friday",
      "introduce Celeste to Person A"});
  }

  /** Automations bound to a chat, by its title: {id, name, movable}. */
  private static final Map<String, String[][]> JOBS = new HashMap<>();
  static {
    JOBS.put("Trip to Varmond", new String[][] {
      {"demo-job-checkin", "Flight check-in reminder", "true"},
      {"demo-job-prices", "Varmond flight prices", "false"}});
  }

  private final FakeBackend fb;
  private final List<Made> made = new ArrayList<>();
  /** Automations moved to a new chat (they are no longer the source's). */
  private final Set<String> moved = new LinkedHashSet<>();
  private long nextId = 1;

  DemoNewThread (FakeBackend fb) {
    this.fb = fb;
  }

  Object route (String method, String path, String json) {
    if (path == null || !"POST".equals(method)) return null;
    if (path.equals(RESET)) return reset();
    Matcher m = CONTINUE.matcher(path);
    if (!m.matches()) return null;
    try {
      JSONObject body = json != null && !json.isEmpty() ? new JSONObject(json) : new JSONObject();
      long chatId = Long.parseLong(m.group(1));
      return m.group(2) == null ? start(chatId, body) : move(chatId, body);
    } catch (JSONException e) {
      return new SusException(400, "Bad JSON");
    }
  }

  /** A refusal as the gateway sends it: the status and {error}. */
  private static SusException error (int status, String text) {
    SusException e = new SusException(status, text);
    e.body = "{\"error\":" + JSONObject.quote(text) + "}";
    return e;
  }

  private Object start (long sourceId, JSONObject body) throws JSONException {
    SusModel.ChatInfo source = fb.serverChatOf(sourceId);
    if (source == null) return error(404, "Chat not found");
    String key = body.optString("clientKey", "");
    synchronized (this) {
      if (!key.isEmpty()) for (Made d : made) {
        if (key.equals(d.clientKey) && fb.serverChatOf(d.chatId) != null) return answer(d, source).put("reused", true).toString();
      }
    }
    boolean ru = "ru".equals(body.optString("lang"));
    long from = body.optLong("fromMessageId", 0);
    List<SusModel.MessageInfo> all = fb.serverMessagesOf(sourceId), part = new ArrayList<>();
    boolean found = from == 0;
    for (SusModel.MessageInfo x : all) {
      if (x.id == from) found = true;
      if (found && !x.streaming && (!x.text.trim().isEmpty() || !x.attachments.isEmpty())) part.add(x);
    }
    if (!found) return error(404, "Message not found");
    if (part.isEmpty()) return error(409, "There is nothing in this chat to continue yet.");

    String[] d = DIGESTS.get(source.title);
    String title = d != null ? d[0] : source.title;
    SusModel.ChatInfo chat = fb.addCombinedChat(title, digest(source, part, d, ru), java.util.Collections.singletonList(sourceId));
    for (Map.Entry<Integer, Set<Long>> f : fb.folders().membership().entrySet()) {
      if (f.getValue().contains(sourceId)) fb.folders().addChat(f.getKey(), chat.id, false);
    }
    fb.folders().emitNow();
    String line = "→ " + (ru ? "Продолжение в" : "Continued in") + " [" + title.replace("[", "").replace("]", "") + "](suslik://chat/" + chat.id + ")";
    SusModel.MessageInfo added = fb.addBotLine(sourceId, line);
    Made m;
    synchronized (this) {
      m = new Made(nextId++, sourceId, chat.id, added != null ? added.id : 0, key);
      made.add(m);
    }
    return answer(m, source).toString();
  }

  /** As the gateway's buildContinueContext: the link back, what it is about, Decided, Open, then "Carry on here.". */
  private static String digest (SusModel.ChatInfo source, List<SusModel.MessageInfo> part, String[] d, boolean ru) {
    String summary, decided = "", open = "";
    if (d != null) {
      summary = d[1];
      decided = d[2];
      open = d[3];
    } else { // plainDigest: his first question, and his last as what is open
      List<String> own = new ArrayList<>();
      for (SusModel.MessageInfo x : part) if (!x.fromBot && !x.text.trim().isEmpty()) own.add(x.text.trim());
      summary = own.isEmpty() ? part.get(0).text.trim() : own.get(0);
      if (own.size() > 1) open = own.get(own.size() - 1);
    }
    StringBuilder b = new StringBuilder();
    b.append(ru ? "Продолжение чата" : "Continued from").append(" **[").append(source.title.replace("[", "").replace("]", ""))
      .append("](suslik://chat/").append(source.id).append(")**\n\n").append(summary);
    if (!decided.isEmpty()) b.append('\n').append(ru ? "Решено" : "Decided").append(": ").append(decided);
    if (!open.isEmpty()) b.append('\n').append(ru ? "Открыто" : "Open").append(": ").append(open);
    return b.append("\n\n").append(ru ? "Продолжайте здесь." : "Carry on here.").toString();
  }

  private synchronized JSONArray automationsOf (SusModel.ChatInfo source) throws JSONException {
    JSONArray out = new JSONArray();
    String[][] jobs = JOBS.get(source.title);
    if (jobs != null) for (String[] j : jobs) {
      if (!moved.contains(j[0])) out.put(new JSONObject().put("id", j[0]).put("name", j[1]).put("movable", Boolean.parseBoolean(j[2])));
    }
    return out;
  }

  private JSONObject answer (Made m, SusModel.ChatInfo source) throws JSONException {
    return new JSONObject().put("chat", ChatStore.chatJson(fb.serverChatOf(m.chatId))).put("sourceChatId", m.sourceId)
      .put("continueId", m.id).put("automations", automationsOf(source));
  }

  private Object move (long sourceId, JSONObject body) throws JSONException {
    SusModel.ChatInfo source = fb.serverChatOf(sourceId);
    if (source == null) return error(404, "Chat not found");
    long chatId = body.optLong("chatId");
    Made m = null;
    synchronized (this) {
      for (Made x : made) if (x.sourceId == sourceId && x.chatId == chatId) m = x;
    }
    if (m == null || fb.serverChatOf(chatId) == null) return error(404, "That chat was not continued from this one");
    JSONArray want = body.optJSONArray("jobIds");
    if (want == null || want.length() == 0) return error(400, "jobIds: which automations to move");
    JSONArray bound = automationsOf(source), done = new JSONArray();
    List<String> ids = new ArrayList<>();
    for (int i = 0; i < want.length(); i++) {
      String id = want.optString(i);
      JSONObject job = null;
      for (int k = 0; k < bound.length(); k++) if (id.equals(bound.getJSONObject(k).optString("id"))) job = bound.getJSONObject(k);
      if (job == null) return error(409, "That automation is not bound to this chat (any more).");
      if (!job.optBoolean("movable")) {
        return error(409, "Automation “" + job.optString("name") + "” reports to this chat in a way that can’t be moved.");
      }
      ids.add(id);
      done.put(new JSONObject().put("id", id).put("name", job.optString("name")));
    }
    synchronized (this) {
      moved.addAll(ids);
    }
    return new JSONObject().put("moved", done).put("chat", ChatStore.chatJson(fb.serverChatOf(chatId))).put("automations", automationsOf(source)).toString();
  }

  /** The demo's start again: the new chats and the lines they added go, the automations are the source's again. */
  private String reset () {
    List<Made> gone;
    synchronized (this) {
      gone = new ArrayList<>(made);
      made.clear();
      moved.clear();
    }
    for (Made m : gone) {
      fb.removeChat(m.chatId);
      if (m.lineId > 0) fb.deleteBotLine(m.sourceId, m.lineId);
    }
    return "{}";
  }
}

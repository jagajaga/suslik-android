/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * "Continue in new chat" on a message (gateway src/new-thread.js, docs/API.md "New threads: continue in a new chat"):
 * the server makes a chat in the same folders whose first bot message is a digest of that message and what follows,
 * linked back, and adds "→ Continued in …" to the source chat. Automations bound to the source chat are listed in the
 * answer and move only after the owner says yes, one by one. It needs the server: offline the app says so and nothing
 * waits. Pure (JVM-tested): when the menu offers it, the requests, the answers and what to ask or say after them.
 */
// feature: chats.new_thread
public final class NewThread {
  private NewThread () { }

  // ------------------------------------------------------------------ when it is offered

  /**
   * The message menu offers it on one sent message of a server chat (not a transcript on this phone only, not a message
   * still on its way: the server cannot start from a message it does not have).
   */
  public static boolean offered (boolean sent, boolean localChat, boolean oneMessage) {
    return sent && !localChat && oneMessage;
  }

  // ------------------------------------------------------------------ requests

  /** POST /api/v1/chats/:id/continue. */
  public static String path (long chatId) {
    return "/api/v1/chats/" + chatId + "/continue";
  }

  /** POST /api/v1/chats/:id/continue/automations (the source chat's id). */
  public static String automationsPath (long sourceChatId) {
    return path(sourceChatId) + "/automations";
  }

  /** {fromMessageId (the gateway's id), lang, clientKey}; the same key goes as the Idempotency-Key header. */
  public static String body (long fromMessageId, boolean ru, String clientKey) {
    try {
      JSONObject o = new JSONObject();
      if (fromMessageId > 0) o.put("fromMessageId", fromMessageId);
      return o.put("lang", ru ? "ru" : "en").put("clientKey", clientKey == null ? "" : clientKey).toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** {chatId: the new chat, jobIds}: only the automations the owner said yes to. */
  public static String moveBody (long newChatId, List<String> jobIds) {
    try {
      return new JSONObject().put("chatId", newChatId).put("jobIds", new JSONArray(jobIds)).toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  // ------------------------------------------------------------------ answers

  /** An automation bound to the source chat: movable ones may move to the new chat when the owner says yes. */
  public static final class Automation {
    public final String id, name;
    public final boolean movable;

    public Automation (String id, String name, boolean movable) {
      this.id = id;
      this.name = name;
      this.movable = movable;
    }
  }

  /** The continue's answer: the new chat (its JSON, as the chat list's), where it came from, the automations. */
  public static final class Result {
    public final JSONObject chat;
    public final long chatId, sourceChatId, continueId;
    public final List<Automation> automations;
    /** The same client key again: the chat made the first time. */
    public final boolean reused;

    Result (JSONObject chat, long sourceChatId, long continueId, List<Automation> automations, boolean reused) {
      this.chat = chat;
      this.chatId = chat.optLong("id");
      this.sourceChatId = sourceChatId;
      this.continueId = continueId;
      this.automations = automations;
      this.reused = reused;
    }
  }

  private static List<Automation> automations (JSONArray a) {
    if (a == null) return Collections.emptyList();
    List<Automation> out = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject j = a.optJSONObject(i);
      if (j == null) continue;
      String id = j.isNull("id") ? "" : j.optString("id", "");
      if (id.isEmpty()) continue;
      String name = j.isNull("name") ? "" : j.optString("name", "").trim();
      out.add(new Automation(id, name.isEmpty() ? id : name, j.optBoolean("movable", false)));
    }
    return out;
  }

  /** The continue's answer, or null when it holds no chat. */
  public static Result parse (String json) {
    if (json == null) return null;
    try {
      JSONObject o = new JSONObject(json);
      JSONObject chat = o.optJSONObject("chat");
      if (chat == null || chat.optLong("id") <= 0) return null;
      return new Result(chat, o.optLong("sourceChatId"), o.optLong("continueId"), automations(o.optJSONArray("automations")), o.optBoolean("reused", false));
    } catch (JSONException e) {
      return null;
    }
  }

  /** The move's answer {moved: [{id, name}], …}: the names that moved. */
  public static List<String> moved (String json) {
    List<String> out = new ArrayList<>();
    if (json == null) return out;
    try {
      JSONArray a = new JSONObject(json).optJSONArray("moved");
      if (a != null) for (int i = 0; i < a.length(); i++) {
        JSONObject j = a.optJSONObject(i);
        if (j != null) out.add(j.optString("name", j.optString("id", "")));
      }
    } catch (JSONException ignored) { }
    return out;
  }

  // ------------------------------------------------------------------ what follows the answer

  /** What the app does about the automations: ask about each movable one (in order), and one note for the rest. */
  public static final class Plan {
    public final List<Automation> ask;
    /** "… stays with the old chat" for the ones that cannot move, or "" when there are none. */
    public final String note;

    Plan (List<Automation> ask, String note) {
      this.ask = ask;
      this.note = note;
    }

    public boolean isEmpty () {
      return ask.isEmpty() && note.isEmpty();
    }
  }

  public static Plan plan (List<Automation> automations, boolean ru) {
    List<Automation> ask = new ArrayList<>(), stay = new ArrayList<>();
    for (Automation a : automations) (a.movable ? ask : stay).add(a);
    return new Plan(ask, stayNote(stay, ru));
  }

  private static String quoted (String name, boolean ru) {
    return ru ? "«" + name + "»" : "“" + name + "”";
  }

  /** The question for one movable automation. */
  public static String question (Automation a, boolean ru) {
    return ru
      ? "Автоматизация " + quoted(a.name, true) + " присылает отчёты в старый чат. Перенести её в новый чат?"
      : "Automation " + quoted(a.name, false) + " reports to the old chat. Move it to the new chat?";
  }

  /** The dialog's text: the question, and the note about the others under the first one. */
  public static String dialogText (Plan plan, int index, boolean ru) {
    String q = question(plan.ask.get(index), ru);
    return index == 0 && !plan.note.isEmpty() ? q + "\n\n" + plan.note : q;
  }

  /** One short note for the automations that cannot move: they stay with the old chat. */
  public static String stayNote (List<Automation> stay, boolean ru) {
    if (stay.isEmpty()) return "";
    StringBuilder names = new StringBuilder();
    for (int i = 0; i < stay.size(); i++) {
      if (i > 0) names.append(i == stay.size() - 1 ? (ru ? " и " : " and ") : ", ");
      names.append(quoted(stay.get(i).name, ru));
    }
    if (stay.size() == 1) {
      return ru ? "Автоматизация " + names + " остаётся в старом чате." : "Automation " + names + " stays with the old chat.";
    }
    return ru ? "Автоматизации " + names + " остаются в старом чате." : "Automations " + names + " stay with the old chat.";
  }

  public static String movedText (List<String> names, boolean ru) {
    if (names.size() == 1) {
      return ru ? "Перенесено: " + quoted(names.get(0), true) + " теперь пишет в новый чат" : "Moved: " + quoted(names.get(0), false) + " now reports to the new chat";
    }
    return ru ? "Автоматизации перенесены в новый чат" : "The automations now report to the new chat";
  }

  /** What a tap says while the phone is offline: it needs the server, and nothing waits. */
  public static String offline (boolean ru) {
    return ru ? "Для продолжения в новом чате нужна связь с сервером." : "Continuing in a new chat needs a connection to the server.";
  }

  /** For moving automations, offline. */
  public static String offlineMove (boolean ru) {
    return ru ? "Чтобы перенести автоматизацию, нужна связь с сервером." : "Moving the automation needs a connection to the server.";
  }

  /**
   * A failure as the screen says it: one that never reached the server (status 0) or came while offline is the
   * offline words; else the server's own {error} text (404, 409, 503 …), or its plain message.
   */
  public static String failure (int status, String body, boolean online, String offlineText) {
    if (status == 0 || !online) return offlineText;
    String message = GatewayError.of(status, body).message;
    return message.isEmpty() || message.startsWith("{") ? "Error " + status : message;
  }
}

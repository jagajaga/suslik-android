package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The offline demo's live socket: plays the gateway's `/api/v1/live` (docs/API.md "Live meeting assistant") for the
 * emulator captures and for tests. A room session acks segments, answers a question with a quote of what was said, and
 * saves to a sample meeting; with {@link #macCall} on, a join finds the owner's Mac on a sample call (transcript me/them,
 * one answered question). Text only, like the real one: a frame with a field named like sound closes it (1003).
 */
public final class DemoLive implements LiveSession.Connector {
  public static final DemoLive INSTANCE = new DemoLive();
  /** The sample meeting a saved demo session becomes (MeetingsDemo has it). */
  public static final String SAVED_MEETING = "demo-meeting-1";

  private final ScheduledExecutorService loop = Executors.newSingleThreadScheduledExecutor(r -> {
    Thread t = new Thread(r, "demo-live");
    t.setDaemon(true);
    return t;
  });

  /** A join finds the Mac on a call (smoke page live-companion). */
  public volatile boolean macCall;
  /** Russian sample lines. */
  public volatile boolean russian;
  /** Answers wait this long (ms) before they stream. */
  public volatile long answerDelayMs = 400;

  private final List<JSONObject> stored = new ArrayList<>();
  private String sessionId;
  private String mode;

  @Override
  public LiveSession.Socket connect (LiveSession.Link link) {
    final boolean[] open = {true};
    loop.schedule(link::onOpen, 60, TimeUnit.MILLISECONDS);
    return new LiveSession.Socket() {
      @Override public boolean send (String text) {
        if (!open[0]) return false;
        loop.execute(() -> handle(link, text, open));
        return true;
      }
      @Override public void close () {
        if (!open[0]) return;
        open[0] = false;
        loop.execute(() -> link.onClosed(1000, "closed"));
      }
    };
  }

  private void emit (LiveSession.Link link, boolean[] open, JSONObject f) {
    if (open[0]) link.onText(f.toString());
  }

  private void later (long ms, LiveSession.Link link, boolean[] open, JSONObject f) {
    loop.schedule(() -> emit(link, open, f), ms, TimeUnit.MILLISECONDS);
  }

  private synchronized void handle (LiveSession.Link link, String text, boolean[] open) {
    JSONObject f;
    try {
      f = new JSONObject(text);
      LiveSession.textOnly(f);
    } catch (JSONException | IllegalStateException e) {
      open[0] = false;
      link.onClosed(1003, "audio is never accepted");
      return;
    }
    try {
      switch (f.optString("type")) {
        case "live.start": {
          sessionId = UUID.randomUUID().toString();
          mode = f.optString("mode", "call");
          stored.clear();
          emit(link, open, o("type", "live.started", "id", f.optString("id"), "session", session("open", null)));
          later(150, link, open, o("type", "live.context", "session", sessionId, "event", JSONObject.NULL, "people", new JSONArray()));
          break;
        }
        case "live.resume":
          emit(link, open, o("type", "live.started", "id", f.optString("id"), "session", session("open", null)));
          break;
        case "live.segment": {
          stored.add(f);
          emit(link, open, o("type", "live.ack", "seq", f.optInt("seq"), "seqs", new JSONArray().put(f.optInt("seq"))));
          break;
        }
        case "live.ask": {
          String id = f.optString("id");
          emit(link, open, o("type", "live.answer", "id", id, "state", "thinking"));
          JSONObject quoted = quoted(f.optString("question"));
          String answer = answer(quoted);
          later(answerDelayMs, link, open, o("type", "live.answer", "id", id, "state", "delta", "text", answer.substring(0, answer.length() / 2)));
          JSONArray quotes = new JSONArray();
          if (quoted != null) quotes.put(o("t", quoted.optDouble("t0"), "speaker", quoted.optString("speaker"), "text", quoted.optString("text")));
          later(answerDelayMs * 2, link, open, o("type", "live.answer", "id", id, "state", "done", "text", answer, "quotes", quotes));
          break;
        }
        case "live.end": {
          String id = f.optString("id");
          boolean discard = f.optBoolean("discard");
          emit(link, open, o("type", "live.ended", "id", id, "state", "saving", "session", session("saving", null)));
          String state = discard || stored.isEmpty() ? "discarded" : "saved";
          later(900, link, open, o("type", "live.ended", "id", id, "state", state, "session", session(state, "saved".equals(state) ? SAVED_MEETING : null)));
          break;
        }
        case "live.join": {
          if (!macCall) {
            emit(link, open, o("type", "live.joined", "id", f.optString("id"), "session", JSONObject.NULL, "segments", new JSONArray(), "answers", new JSONArray()));
            break;
          }
          sessionId = "demo-mac-call";
          mode = "call";
          emit(link, open, macJoined(f.optString("id")));
          break;
        }
        default:
      }
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  private JSONObject quoted (String question) {
    JSONObject best = null;
    int score = -1;
    String[] words = question.toLowerCase().split("[^\\p{L}\\p{N}]+");
    for (JSONObject s : stored) {
      String t = s.optString("text").toLowerCase();
      int n = 0;
      for (String w : words) if (w.length() > 3 && t.contains(w)) n++;
      if (n > score || (n == score && hasNumber(t))) {
        score = n;
        best = s;
      }
    }
    return best;
  }

  private static boolean hasNumber (String t) {
    return t.matches(".*\\d.*");
  }

  private String answer (JSONObject quoted) {
    if (quoted == null) return russian ? "Пока об этом ничего не сказали." : "Nothing about that has been said yet.";
    String at = LiveText.clock(quoted.optDouble("t0"));
    String t = quoted.optString("text").toLowerCase();
    if (t.contains("million") || t.contains("миллион")) {
      return russian ? "Всего два миллиона; маркетинг просит из них шестьсот тысяч [" + at + "]."
        : "Two million in total; marketing asks for six hundred thousand of it [" + at + "].";
    }
    return russian ? "Об этом сказали здесь [" + at + "]." : "That came up here [" + at + "].";
  }

  private JSONObject session (String state, String meeting) throws JSONException {
    JSONObject s = o("id", sessionId, "startedAt", new java.util.Date().toInstant().toString(), "state", state, "lang", russian ? "ru" : "en",
      "mode", mode, "app", "room".equals(mode) ? "Android (in person)" : "zoom", "event", JSONObject.NULL, "people", new JSONArray(), "lastSeq", stored.size());
    s.put("meeting", meeting == null ? JSONObject.NULL : o("id", meeting, "title", russian ? "Бюджет на квартал" : "Quarter budget", "link", "suslik://meeting/" + meeting));
    return s;
  }

  /** The sample Mac call (a vendor pilot), with one question asked on the Mac. */
  private JSONObject macJoined (String id) throws JSONException {
    String[][] lines = russian ? new String[][] {
      {"them", "Добрый день. Давайте начнём с пилота."},
      {"me", "Да, расскажите, что в него входит."},
      {"them", "Пилот на три месяца, настройка и обучение двадцати человек."},
      {"them", "Стоимость сорок тысяч долларов, оплата вперёд."},
      {"me", "А если продлевать после пилота?"},
      {"them", "Тогда двенадцать тысяч в месяц, договор на год."},
    } : new String[][] {
      {"them", "Good afternoon. Let's start with the pilot."},
      {"me", "Sure, what does it include?"},
      {"them", "Three months, setup and training for twenty people."},
      {"them", "It's forty thousand dollars, paid upfront."},
      {"me", "And if we continue after the pilot?"},
      {"them", "Then twelve thousand a month on a one-year contract."},
    };
    JSONArray segs = new JSONArray();
    double t = 4;
    for (int i = 0; i < lines.length; i++) {
      segs.put(o("seq", i + 1, "speaker", lines[i][0], "t0", t, "t1", t + 4, "text", lines[i][1]));
      t += 9;
    }
    JSONArray answers = new JSONArray().put(o("id", "mac-q1", "question", russian ? "Сколько стоит пилот?" : "How much is the pilot?", "via", "typed", "state", "done",
      "text", russian ? "Сорок тысяч долларов вперёд за три месяца [00:31]; дальше двенадцать тысяч в месяц [00:49]." : "$40k upfront for three months [00:31]; then $12k a month [00:49].",
      "quotes", new JSONArray()
        .put(o("t", 31, "speaker", "them", "text", lines[3][1]))
        .put(o("t", 49, "speaker", "them", "text", lines[5][1])), "at", System.currentTimeMillis()));
    stored.clear();
    for (int i = 0; i < segs.length(); i++) stored.add(o("t0", segs.getJSONObject(i).getDouble("t0"), "speaker", segs.getJSONObject(i).getString("speaker"), "text", segs.getJSONObject(i).getString("text")));
    JSONObject s = session("open", null);
    s.put("event", o("title", russian ? "Пилот с Northwind" : "Pilot with Northwind"));
    s.put("people", new JSONArray().put(o("name", "Ann Lee")));
    return o("type", "live.joined", "id", id, "session", s, "segments", segs, "answers", answers);
  }

  static JSONObject o (Object... kv) throws JSONException {
    JSONObject j = new JSONObject();
    for (int i = 0; i + 1 < kv.length; i += 2) j.put((String) kv[i], kv[i + 1]);
    return j;
  }
}

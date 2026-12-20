/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mini-apps in the offline demo: a chat with a real sudoku among other messages, so it can be scrolled away and back,
 * and the sandbox probe (resources/demo/probe.html), plus the gateway's document and result routes.
 */
final class DemoWidgets {
  private DemoWidgets () { }

  static final String SUDOKU_CHAT = "Sudoku", PROBE_CHAT = "Widget sandbox", BOT_CHAT = "Bot sudoku", FRAMES_CHAT = "Widget frames";
  static final String SUDOKU = "w_demosudoku", PROBE = "w_demoprobe", SECOND = "w_demosudoku2", BOT = "w_demobot", FRAMES = "w_demoframes";

  static void seed (FakeBackend fb, long now) {
    long at = now - 86400L * 6;
    SusModel.ChatInfo chat = fb.addChat(SUDOKU_CHAT, at, "Сделай тут интерактивное судоку");
    List<SusModel.MessageInfo> list = fb.messagesOf(chat.id);
    long id = list.size();
    SusModel.MessageInfo first = new SusModel.MessageInfo(++id, chat.id, true, "Вот: нажми на клетку и выбери цифру. Партия сохраняется сама.", at + 30);
    first.widget = widget(SUDOKU, "Судоку", 560, "sudoku.html");
    list.add(first);
    // Enough below it to scroll it off screen and back.
    for (int i = 1; i <= 14; i++) {
      list.add(new SusModel.MessageInfo(++id, chat.id, i % 2 == 0, "Message " + i + " to scroll past the widget and come back to it.\nA second line, so that it takes some room.", at + 40 + i));
    }
    SusModel.MessageInfo second = new SusModel.MessageInfo(++id, chat.id, true, "И ещё одна партия: активна только одна за раз.", at + 80);
    second.widget = widget(SECOND, "Судоку 2", 560, "sudoku.html");
    list.add(second);
    list.add(new SusModel.MessageInfo(++id, chat.id, false, "Спасибо!", at + 90));
    chat.avatarEmoji = "🧩";
    chat.avatarCategory = "personal";

    // A document the real bot wrote (a throwaway account asked "make an interactive sudoku here"), kept as it came.
    SusModel.ChatInfo bot = fb.addChat(BOT_CHAT, at - 300, "make an interactive sudoku here");
    List<SusModel.MessageInfo> bl = fb.messagesOf(bot.id);
    SusModel.MessageInfo reply = new SusModel.MessageInfo(bl.size() + 1, bot.id, true, "Here is your sudoku.", at - 270);
    reply.widget = widget(BOT, "Sudoku", 640, "bot-sudoku.html");
    bl.add(reply);
    bot.avatarEmoji = "🤖";
    bot.avatarCategory = "personal";

    SusModel.ChatInfo frames = fb.addChat(FRAMES_CHAT, at - 900, "Show the frame probe");
    List<SusModel.MessageInfo> fl = fb.messagesOf(frames.id);
    SusModel.MessageInfo fm = new SusModel.MessageInfo(fl.size() + 1, frames.id, true, "Every frame this page can make.", at - 870);
    fm.widget = widget(FRAMES, "Frame probe", 620, "frames.html");
    fl.add(fm);
    frames.avatarEmoji = "🛡️";
    frames.avatarCategory = "code";

    SusModel.ChatInfo probe = fb.addChat(PROBE_CHAT, at - 600, "Show the sandbox probe");
    List<SusModel.MessageInfo> pl = fb.messagesOf(probe.id);
    SusModel.MessageInfo p = new SusModel.MessageInfo(pl.size() + 1, probe.id, true, "Every way out this page can think of.", at - 570);
    p.widget = widget(PROBE, "Sandbox probe", 620, "probe.html");
    pl.add(p);
    probe.avatarEmoji = "🛡️";
    probe.avatarCategory = "code";
  }

  private static Widget widget (String id, String title, int height, String file) {
    String html = document(file);
    try {
      JSONObject metadata = new JSONObject().put("id", id).put("title", title).put("height", height)
        .put("size", html.length()).put("sha256", sha256(html));
      if (BOT.equals(id)) metadata.put("media", DemoCards.gallery());
      return Widget.parse(metadata);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String fileOf (String id) {
    return PROBE.equals(id) ? "probe.html" : BOT.equals(id) ? "bot-sudoku.html" : FRAMES.equals(id) ? "frames.html" : "sudoku.html";
  }

  private static final Pattern ROUTE = Pattern.compile("^/api/v1/chats/(\\d+)/widgets/([^/]+)(/result)?$");

  /** The demo server's answer to a widget route, or null when the path is something else. */
  static String route (FakeBackend fb, String method, String path, String json) {
    if (path == null) return null;
    Matcher m = ROUTE.matcher(path);
    if (!m.matches()) return null;
    try {
      if (m.group(3) == null) {
        String html = document(fileOf(m.group(2)));
        return new JSONObject().put("id", m.group(2)).put("sha256", sha256(html)).put("html", html).toString();
      }
      long chatId = Long.parseLong(m.group(1));
      JSONObject body = new JSONObject(json);
      synchronized (fb) {
        List<SusModel.MessageInfo> list = fb.messagesOf(chatId);
        SusModel.MessageInfo mine = new SusModel.MessageInfo(list.get(list.size() - 1).id + 1, chatId, false, body.getString("text"), System.currentTimeMillis() / 1000);
        mine.clientId = body.getString("clientId");
        list.add(mine);
        return new JSONObject().put("message", new JSONObject().put("id", mine.id).put("chatId", chatId).put("role", "user")
          .put("text", mine.text).put("date", mine.date).put("clientId", mine.clientId)).toString();
      }
    } catch (JSONException e) {
      return "{}";
    }
  }

  /** A demo page plus its report to the CI flow (smoke page widget-flow): where things are and what the board holds. */
  private static String document (String file) {
    // Before the page's own code: a navigation the probe tries and is refused can stop the parser where it stands.
    String html = read(file), report = read("report.html");
    int at = html.indexOf("<script");
    return at < 0 ? html + report : html.substring(0, at) + report + html.substring(at);
  }

  private static String read (String file) {
    try (InputStream in = DemoWidgets.class.getResourceAsStream("/demo/" + file)) {
      if (in == null) return "<!doctype html><p>Missing demo file";
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
      return new String(out.toByteArray(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      return "<!doctype html><p>Missing demo file";
    }
  }

  static String sha256 (String s) {
    return WidgetPolicy.sha256(s);
  }
}

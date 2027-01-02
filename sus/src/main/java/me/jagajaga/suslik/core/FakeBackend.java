/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Offline demo backend (server address "demo"): a few chats and a bot that streams an echo.
 * Used by the feasibility spike, UI tests and screenshots; never talks to the network.
 */
public final class FakeBackend implements SusBackend {
  private final DemoAgents demoAgents = new DemoAgents();
  public static final String DEMO_URL = "demo";
  public static final String DEMO_PASSWORD = "demo";
  /** The demo's setup codes (feature: auth.pair): one signs in, one is rate limited; any other is invalid. */
  public static final String DEMO_PAIR_CODE = "DEMA2345";
  public static final String DEMO_PAIR_LIMITED = "BUSY2345";

  private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
    Thread t = new Thread(r, "Suslik demo");
    t.setDaemon(true);
    return t;
  });
  private final Map<Long, SusModel.ChatInfo> chats;
  private final Map<Long, List<SusModel.MessageInfo>> messages;
  /** Card answers by chat/card/clientId: the same answer again gets the same result (as the gateway's). */
  private Map<String, DemoCards.Result> cardAnswers = new java.util.HashMap<>();
  /** Starred messages, "chatId:id" -> when (the gateway's messages.favourite_at). */
  private Map<String, Long> favouriteAt = new java.util.HashMap<>();
  private long nextChatId = 101;
  /**
   * The demo "server" outlives one engine, as a real server does: Telegram X closes an unused client and starts a
   * new one in the same process (Tdlib pause), and that engine resumes the stored session with {@link #resumed()}.
   */
  private static volatile FakeBackend lastServer;
  private EventListener listener;
  /** Delay before callbacks, to look like a network. */
  private final long latencyMs;

  public FakeBackend () {
    this(150);
  }

  public FakeBackend (long latencyMs) {
    this.latencyMs = latencyMs;
    this.chats = new LinkedHashMap<>();
    this.messages = new LinkedHashMap<>();
    this.uploads = new java.util.HashMap<>();
    lastServer = this;
    long now = System.currentTimeMillis() / 1000L;
    addChat("Суслик Ассистант", now - 60,
      "Привет! Я Суслик. Спрашивай что угодно.", "Что у меня завтра?",
      "**Завтра:**\n- 10:00 созвон с командой\n- 14:30 стоматолог\n\nНапомнить за час?");
    // Over three days (date pills between them), long enough to scroll, the last two replies unread (the "Unread
    // messages" separator and the list's badge): the liquid glass captures of a chat's details.
    SusModel.ChatInfo varmond = addChat("Trip to Varmond", now - 3600 * 5,
      "Find me flights to Varmond for the second week of November.",
      "Here are three options:\n\n| Airline | Price |\n|---|---|\n| Northwind | €212 |\n| Puffair | €148 |",
      "Book the Puffair one, Tuesday morning.",
      "Done: Puffair XX 4417, Tue 07:05 → 09:40. The confirmation is in your mailbox.",
      "Find a hotel near Strand, under €150 a night.",
      "Three that fit:\n- Casa Exemplo, €142\n- Pátio Inventado, €138\n- Palácio Fictício is over budget (€410)",
      "Casa Exemplo, please. Four nights.",
      "Booked Casa Exemplo, Tue to Sat, €568 in total. Breakfast is included.",
      "What should I not miss there?",
      "Tram 12 early in the morning before the crowds, the view from the hill above the old town at sunset, and buns at Pastelaria Exemplo rather than the famous queue in the quay.",
      "And a good dinner on the first night?",
      "Try Taberna Exemplo: no bookings, so be there by 18:30. Or Cervejaria Inventada for seafood.",
      "Remind me to check in for the flight.",
      "Check-in opens Monday at 07:05. I will remind you then.",
      "Anything I need to do before Tuesday?",
      "Two things: check in on Monday, and the hotel asks for your arrival time.");
    // Spread over three days: four messages two days ago, six yesterday, the rest today.
    java.util.List<SusModel.MessageInfo> lm = messages.get(varmond.id);
    for (int i = 0; i < lm.size(); i++) {
      long day = i < 4 ? 2 : i < 10 ? 1 : 0;
      lm.get(i).date = now - 3600 * 5 - day * 86400 - (lm.size() - i) * 240L;
    }
    // The hotel's terrace as a photo (a generated picture, served by download()): the media viewer in the captures.
    SusModel.AttachmentInfo photo = new SusModel.AttachmentInfo();
    photo.fileId = DEMO_PHOTO_ID;
    photo.name = "rooftop-terrace.png";
    photo.mimeType = "image/png";
    photo.width = DEMO_PHOTO_W;
    photo.height = DEMO_PHOTO_H;
    photo.size = demoPhoto().length;
    lm.get(7).attachments.add(photo);
    // Two unread replies from the bot at the end (the "Unread messages" chip above them).
    SusModel.MessageInfo extra = new SusModel.MessageInfo(lm.size() + 1, varmond.id, true,
      "Want me to tell the hotel you arrive around 10:30?", now - 3600 * 5 - 60);
    lm.add(extra);
    varmond.lastMessage = lm.get(lm.size() - 1);
    varmond.lastReadId = lm.get(lm.size() - 3).id;
    varmond.unreadCount = 2;
    // Deep glass (design/mockups/depth/final-*): the mockup's conversation: reading text, chips, sources, a split answer.
    addChat("Reading demo", now - 86400 * 6,
      "Отправь тестовое письмо от лейксайд почты на кестрел",
      "**Тестовое письмо отправлено** — новая функция `send` работает end-to-end.\n\n**От:** lakeside\n**Кому:** blake@company-a.example [Re: Intro](suslik://inbox/demo-1)\n**Результат:** `sent: true`\n\n**Можете проверить входящие** — письмо должно быть там. [Звонок с Блейком](suslik://meeting/demo-meeting-1) [Заметка](suslik://note/People/Blake%20Kim.md)",
      "Посмотри какие черновики осталось. Этот про тарифы — надо там написать, что это может быть примером для нашей рассылки",
      "**Код проверен**, но саму отправку ещё не нажимал.");
    SusModel.ChatInfo review = addChat("Code review", now - 86400 * 2, "Can you look at `resumable.py`?", "Sure — the `PATCH` handler should check `Upload-Offset` first.");
    // A skill-workshop notice: the skill's name opens the skill and what changed (smoke page "skill-notice").
    List<SusModel.MessageInfo> rm = messages.get(review.id);
    rm.add(new SusModel.MessageInfo(rm.size() + 1, review.id, true, DEMO_SKILL_NOTICE, now - 86400 * 2 + 20));
    review.lastMessage = rm.get(rm.size() - 1);
    review.lastReadId = review.lastMessage.id;
    // People demo (design 09): chats that mention Blake Ito.
    SusModel.ChatInfo chatA = addChat("Chat A", now - 86400 * 3, "Question 1.",
      "Answer 1: Company A, Company B, Company C. Blake Ito at Company A asked for Item 1.");
    inboxChatId = addChat("Week plan", now - 86400 * 4, "What did I promise people this week?",
      "Send Blake Ito Item 1 by Friday, and introduce Celeste to Person A.").id;
    // A chat about a meeting ("Discuss in a chat", design 18).
    SusModel.ChatInfo meeting = addChat("Meeting 1", now - 600,
      "What did he say, and what should I send him?",
      "## Point 1\nBlake said Point 1 [comes first](https://example.com/t/10:02) (10:02).\n\n## Send him\n- Item 1, today\n- Item 2 (10:27)\n- Item 3, later\n\nWant me to draft the email?");
    meeting.meetingIds.add("demo-meeting-1"); // MeetingsDemo.PITCH
    meeting.avatarEmoji = "🗓️";
    meeting.avatarCategory = "research";
    chatA.avatarEmoji = "📁";
    chatA.avatarCategory = "travel";
    // Interactive cards (design/mockups/interactive): one chat per mockup, five days old (below the others).
    DemoCards.seed(this, now);
    DemoWidgets.seed(this, now);
    DemoFiles.seed(this);
    DemoWorkspace.seed(this, now);
    // Tables and code at the bubble's width (smoke page "tables"): a table that fits, a trip table that
    // does not, a build log with long lines and an ASCII diagram. Thirty days old.
    SusModel.ChatInfo tables = addChat(DEMO_TABLES, now - 30L * 86400,
      "Show my week as a table",
      "| Day | Focus |\n|---|---|\n| Mon | Item 1 |\n| Tue | Item 2 |\n| Wed | Item 3 |",
      "And the trip?",
      "Here is what the job sets:\n\n| Dates | Where | Bookings |\n|---|---|---|\n"
        + "| Apr 12–15 | Pinecrest Bay | your normal hours, local time |\n| Apr 16 | flying to Elmora | blocked |\n"
        + "| Apr 17 | Elmora | your normal hours, Elmora time |\n| Apr 18–20 | conflict | blocked |\n"
        + "| from Apr 21 | home (assumed) | your normal hours |",
      "The build log and the diagram, please",
      "```\n[12:01:07] gradle :app:assembleRelease --no-daemon --stacktrace -Pabi=arm64 (took 6m 12s, 412 tasks, 3 from cache)\n"
        + "[12:07:19] OK\n```\n\n```\n┌────────┐      ┌─────────┐      ┌──────────┐\n│ phone  │ ───▶ │ gateway │ ───▶ │ OpenClaw │\n"
        + "└────────┘      └─────────┘      └──────────┘\n```");
    tables.avatarEmoji = "📊";
    tables.avatarCategory = "research";
    // A 24-row pick card, open (added last so the other demo chats keep their ids).
    DemoCards.seedPick(this, now);
    // A draft reply card, after the others so their ids stay.
    DemoCards.seedDraft(this, now);
    // Text selection in a long reply (smoke page "selection"), last so the other demo chats keep their ids.
    DemoCards.seedSelection(this, now);
    // Inline chips at the end of a line (smoke page "chipwrap"), last so the other demo chats keep their ids.
    DemoCards.seedChipWrap(this, now);
    // Answers with drawings (smoke page "drawings"), last so the other demo chats keep their ids.
    DemoDrawings.seed(this, now);
    // Tidy up (DemoTidy), last so the other demo chats keep their ids.
    seedTidy(now);
    // Favourites: the flight and the hotel in "Trip to Varmond", the hotel starred last.
    star(varmond.id, 4, now - 7200);
    star(varmond.id, 8, now - 3600);
    chats.values().iterator().next().sessionKey = "agent:main:main"; // the first chat stands for the main chat
    loadMenuState();
    loadKept();
  }

  private FakeBackend (FakeBackend server) {
    this.latencyMs = server.latencyMs;
    synchronized (server) {
      this.chats = server.chats;
      this.messages = server.messages;
      this.uploads = server.uploads;
      this.cardAnswers = server.cardAnswers;
      this.favouriteAt = server.favouriteAt;
      this.serverDrafts = server.serverDrafts;
      this.nextChatId = server.nextChatId;
      this.inboxChatId = server.inboxChatId;
      this.longChatId = server.longChatId;
      this.deletedChats.addAll(server.deletedChats);
      this.kept.putAll(server.kept);
    }
    lastServer = this;
  }

  /** Tests: a chat as the demo server holds it now (whatever the network), or null. */
  static synchronized SusModel.ChatInfo serverChat (long chatId) {
    FakeBackend server = lastServer;
    SusModel.ChatInfo c = server != null ? server.chats.get(chatId) : null;
    return c != null ? copy(c) : null;
  }

  /** The demo for an engine that resumes a stored session: the same chats, messages and files as before. */
  public static FakeBackend resumed () {
    FakeBackend server = lastServer;
    return server != null ? new FakeBackend(server) : new FakeBackend();
  }

  static final String DEMO_TABLES = "Tables and code";
  public static final String DEMO_SKILL_NOTICE = "💾 Learned: updated `community-people-scouting` (Description covers reply follow-up). "
    + "Say \"undo\" to revert this skill change.";

  SusModel.ChatInfo addChat (String title, long at, String... texts) {
    SusModel.ChatInfo chat = new SusModel.ChatInfo(nextChatId++, title, at);
    chat.sessionKey = "demo:" + chat.id;
    List<SusModel.MessageInfo> list = new ArrayList<>();
    long id = 1;
    boolean fromBot = texts.length % 2 == 1;
    for (String t : texts) {
      list.add(new SusModel.MessageInfo(id++, chat.id, fromBot, t, at - (texts.length - id) * 30));
      fromBot = !fromBot;
    }
    chat.lastMessage = list.get(list.size() - 1);
    chat.lastReadId = chat.lastMessage.id;
    chats.put(chat.id, chat);
    messages.put(chat.id, list);
    return chat;
  }

  /**
   * Tidy up's demo chats (DemoTidy, DemoFolders' Trips and Finance), the same example as the Mac and iPhone demo: four about
   * the Golvik trip ("Golvik hotel" pinned, "Dinner in Golvik" with a background task), two about Acme invoice #2291, a
   * chat combined yesterday, and a new chat whose first message looks like "Golvik hotel".
   */
  private void seedTidy (long now) {
    long day = 86400;
    addChat("Flights to Golvik", now - 2 * day - 7200, "Find flights from Oslo to Golvik on 3 March, back on the 6th.",
      "Northair at 08:10 is the best fit: 55 min, €89 return with a bag. Skyway at 09:30 is €104. Shall I hold the Northair seats?");
    SusModel.ChatInfo hotel = addChat("Golvik hotel", now - 2 * day, "A hotel in Golvik for 3–6 March, near the harbour, for two.",
      "Harbour Lofts has a double for the three nights at €630, breakfast included, 4 min from the funicular. Booked on your card ending 4417.");
    if (tidyPin) {
      hotel.pinned = true;
      hotel.pinOrder = 1;
    }
    SusModel.ChatInfo dinner = addChat("Dinner in Golvik", now - 3 * day, "Book dinner for two on the 4th, somewhere with fish, around 19:30.",
      "Looking at Fjordvik Kitchen and Lindholm Grill; I'm checking their tables for the 4th in the background and will write when one is held.");
    dinner.backgroundRunning = 1;
    addChat("Golvik weather", now - 4 * day, "What will the weather be in Golvik 3–6 March?",
      "Mild and changeable: 14–18 °C, showers likely on two of the four days. Pack a rain jacket.");
    addChat("Acme invoice #2291", now - 5 * day, "Acme sent invoice #2291 for €49. What is it for?",
      "It's the monthly fee for the Smart plan, October. It was taken from the main account on the 3rd.");
    addChat("Was the Acme fee taken twice?", now - 6 * day, "I see two €49 payments to Acme this month. Was the fee taken twice?",
      "Only once: the second €49 is invoice #2291's refund being reversed. Nothing to do.");
    // Combined yesterday from two chats (their originals are not in the demo: the archive stays empty, as the chat list's
    // captures expect).
    addChat("Car insurance renewal", now - day,
      "I combined 2 chats into this one. The originals are archived and linked below.\n\n"
        + "**Insurance quotes**\nThree quotes for the renewal; Fennel Mutual is €612 a year, €80 less than now.\n\n"
        + "**Car insurance documents**\nThe current policy ends on 30 June; the green card is in the glovebox.\n\nCarry on here.");
    SusModel.ChatInfo checkIn = addChat("Hotel check-in time", now - 320, "What time can we check in at the hotel in Golvik on the 3rd?",
      "Check-in at Harbour Lofts starts at 15:00; they keep bags from 10:00 if you arrive early.");
    checkIn.continueHint = DemoTidy.hint(hotel.id, hotel.title);
    // A second group in Trips (Combine all; it fails once so Retry can be seen): an invented cabin weekend.
    addChat("Cabin booking for the weekend", now - 3 * day - 3600, "Book the lake cabin for 14–16 March, for four, with the sauna.",
      "Booked: the cabin with the sauna, Friday 16:00 to Sunday 12:00, €360 for the weekend. I set a check-in reminder for Friday at 14:00.");
    addChat("Packing list for the cabin", now - 5 * day - 3600, "What should we pack for the cabin weekend?",
      "Bedding and towels (not provided), firewood for the first evening, food for Saturday, boots for the lake path, and a torch.");
  }

  private DemoTidy demoTidy;

  synchronized DemoTidy tidy () {
    if (demoTidy == null) demoTidy = new DemoTidy(this);
    return demoTidy;
  }

  /** The chat as the demo server holds it (not a copy: read only), or null when there is none or it was deleted. */
  synchronized SusModel.ChatInfo serverChatOf (long id) {
    return deletedChats.contains(id) ? null : chats.get(id);
  }

  /** Tidy's combine: a new chat with the digest as its first message, made from [sources]; the app hears of it. */
  SusModel.ChatInfo addCombinedChat (String title, String digest, List<Long> sources) {
    return addCombinedChat(title, digest, sources, null);
  }

  /** As above, [combining]: a job still making it ("summarising…" in the list). */
  SusModel.ChatInfo addCombinedChat (String title, String digest, List<Long> sources, Tidy.Combining combining) {
    SusModel.ChatInfo chat;
    SusModel.MessageInfo first;
    synchronized (this) {
      long now = System.currentTimeMillis() / 1000L;
      chat = new SusModel.ChatInfo(nextChatId++, title, now);
      chat.sessionKey = "demo:tidy:" + chat.id;
      chat.sourceChatIds.addAll(sources);
      chat.combining = combining;
      SusModel.ChatInfo src = sources.isEmpty() ? null : chats.get(sources.get(0));
      if (src != null) {
        chat.avatarEmoji = src.avatarEmoji;
        chat.avatarCategory = src.avatarCategory;
      }
      first = new SusModel.MessageInfo(1, chat.id, true, digest, now);
      List<SusModel.MessageInfo> list = new ArrayList<>();
      list.add(first);
      chat.lastMessage = first;
      chat.lastReadId = first.id;
      chats.put(chat.id, chat);
      messages.put(chat.id, list);
    }
    SusModel.ChatInfo shown = copy(chat);
    EventListener l = listener;
    if (l != null) {
      l.onChatUpdated(shown);
      l.onMessage(first);
    }
    return chat;
  }

  /** Archives or brings back a chat on the demo server, and tells the app. */
  void setArchived (long id, boolean archived) {
    SusModel.ChatInfo shown;
    synchronized (this) {
      SusModel.ChatInfo c = chats.get(id);
      if (c == null || deletedChats.contains(id) || c.archived == archived) return;
      c.archived = archived;
      if (archived && c.pinned) {
        c.pinned = false;
        c.pinOrder = 0;
      }
      shown = copy(c);
    }
    EventListener l = listener;
    if (l != null) l.onChatUpdated(shown);
  }

  /** Deletes a chat on the demo server (Tidy's undo without keeping the new chat), and tells the app. */
  void removeChat (long id) {
    synchronized (this) {
      if (!chats.containsKey(id)) return;
      chats.remove(id);
      messages.remove(id);
      deletedChats.add(id);
    }
    EventListener l = listener;
    if (l != null) l.onChatDeleted(id);
  }

  /** A Tidy up job moved on: the chat's "combining" (null: done), and the app hears of it. */
  void setCombining (long id, Tidy.Combining combining) {
    SusModel.ChatInfo shown;
    synchronized (this) {
      SusModel.ChatInfo c = chats.get(id);
      if (c == null || deletedChats.contains(id)) return;
      c.combining = combining;
      shown = copy(c);
    }
    EventListener l = listener;
    if (l != null) l.onChatUpdated(shown);
  }

  /** The new chat's first message becomes the digest once it is written (the gateway's "message" event). */
  void replaceFirstMessage (long chatId, String text) {
    SusModel.MessageInfo m;
    SusModel.ChatInfo shown;
    synchronized (this) {
      SusModel.ChatInfo c = chats.get(chatId);
      List<SusModel.MessageInfo> list = messages.get(chatId);
      if (c == null || list == null || list.isEmpty() || deletedChats.contains(chatId)) return;
      SusModel.MessageInfo first = list.get(0);
      m = new SusModel.MessageInfo(first.id, chatId, first.fromBot, text, first.date);
      list.set(0, m);
      if (c.lastMessage != null && c.lastMessage.id == first.id) c.lastMessage = m;
      shown = copy(c);
    }
    EventListener l = listener;
    if (l != null) {
      l.onMessage(m);
      l.onChatUpdated(shown);
    }
  }

  /** Demo timers (Tidy up's jobs), on the demo server's own thread. */
  void schedule (Runnable r, long ms) {
    timer.schedule(r, ms, TimeUnit.MILLISECONDS);
  }

  /** A chat's continueHint changed (answered, or a demo link set it), and the app hears of it. */
  SusModel.ChatInfo setHint (long id, Tidy.Hint hint) {
    SusModel.ChatInfo shown;
    synchronized (this) {
      SusModel.ChatInfo c = chats.get(id);
      if (c == null) return null;
      c.continueHint = hint;
      shown = copy(c);
    }
    EventListener l = listener;
    if (l != null) l.onChatUpdated(shown);
    return shown;
  }

  /** "Continue there": what the owner wrote in [from] is written again in [to], as his messages. */
  void moveOwnMessages (long from, long to) {
    List<SusModel.MessageInfo> added = new ArrayList<>();
    SusModel.ChatInfo shown;
    synchronized (this) {
      List<SusModel.MessageInfo> src = messages.get(from), dst = messages.get(to);
      SusModel.ChatInfo target = chats.get(to);
      if (src == null || dst == null || target == null) return;
      long now = System.currentTimeMillis() / 1000L;
      long next = dst.isEmpty() ? 1 : dst.get(dst.size() - 1).id + 1;
      for (SusModel.MessageInfo m : src) {
        if (m.fromBot) continue;
        SusModel.MessageInfo n = new SusModel.MessageInfo(next++, to, false, m.text, now);
        dst.add(n);
        added.add(n);
      }
      if (added.isEmpty()) return;
      target.lastMessage = added.get(added.size() - 1);
      target.lastReadId = target.lastMessage.id;
      target.updatedAt = now;
      shown = copy(target);
    }
    EventListener l = listener;
    if (l != null) {
      l.onChatUpdated(shown);
      for (SusModel.MessageInfo m : added) l.onMessage(m);
    }
  }

  /** The demo server's "Add your add-on" chat (the gateway's POST /api/v1/addons/chat): its name and its greeting. */
  static final String DEMO_ADDON_TITLE = "New add-on";
  static final String DEMO_ADDON_GREETING =
    "Hey! Describe what you want, and I'll make it an add-on: maybe a new connection, maybe a new function.";

  private DemoNewThread demoNewThread;

  /** "Continue in new chat" on the demo server (DemoNewThread). */
  synchronized DemoNewThread newThread () {
    if (demoNewThread == null) demoNewThread = new DemoNewThread(this);
    return demoNewThread;
  }

  /** A chat's messages as the demo server holds them (copies of the list, oldest first); empty when there is none. */
  synchronized List<SusModel.MessageInfo> serverMessagesOf (long chatId) {
    List<SusModel.MessageInfo> list = messages.get(chatId);
    return list == null ? new ArrayList<>() : new ArrayList<>(list);
  }

  /** A bot line at the end of a chat (the "→ Continued in" pointer), and the app hears of it; null without the chat. */
  SusModel.MessageInfo addBotLine (long chatId, String text) {
    SusModel.MessageInfo m;
    SusModel.ChatInfo shown;
    synchronized (this) {
      SusModel.ChatInfo c = chats.get(chatId);
      List<SusModel.MessageInfo> list = messages.get(chatId);
      if (c == null || list == null || deletedChats.contains(chatId)) return null;
      long now = System.currentTimeMillis() / 1000L;
      m = new SusModel.MessageInfo(list.isEmpty() ? 1 : list.get(list.size() - 1).id + 1, chatId, true, text, now);
      list.add(m);
      c.lastMessage = m;
      c.updatedAt = now;
      shown = copy(c);
    }
    EventListener l = listener;
    if (l != null) {
      l.onChatUpdated(shown);
      l.onMessage(m);
    }
    return m;
  }

  /** Takes a bot line out again (the demo's reset), and the app hears of it. */
  void deleteBotLine (long chatId, long messageId) {
    SusModel.ChatInfo shown;
    synchronized (this) {
      SusModel.ChatInfo c = chats.get(chatId);
      List<SusModel.MessageInfo> list = messages.get(chatId);
      if (c == null || list == null || !list.removeIf(x -> x.id == messageId)) return;
      if (!list.isEmpty()) {
        c.lastMessage = list.get(list.size() - 1);
        c.updatedAt = c.lastMessage.date; // back in its place in the list
      }
      shown = copy(c);
    }
    EventListener l = listener;
    if (l != null) {
      l.onMessagesDeleted(chatId, new long[] {messageId});
      l.onChatUpdated(shown);
    }
  }

  /** Sends the "tidy" event to the app, like the gateway's live stream. */
  void emitTidy (String json) {
    EventListener l = listener;
    if (l != null) later(() -> l.onTidy(json));
  }

  /** The demo's chats (DemoFiles). */
  synchronized java.util.Collection<SusModel.ChatInfo> chatsForDemo () {
    java.util.List<SusModel.ChatInfo> out = new ArrayList<>();
    for (SusModel.ChatInfo c : chats.values()) if (!deletedChats.contains(c.id)) out.add(c);
    return out;
  }

  List<SusModel.MessageInfo> messagesOf (long chatId) {
    return messages.get(chatId);
  }

  /** The chat the demo's Inbox item "demo-long" opens, made on its first open (0: not yet). */
  private long longChatId;

  /** Seeds "demo-long"'s chat once and tells the engine about it; its id. */
  private long seededLongChat () {
    SusModel.ChatInfo chat;
    SusModel.MessageInfo first;
    synchronized (this) {
      if (longChatId != 0) return longChatId;
      long now = System.currentTimeMillis() / 1000L;
      chat = new SusModel.ChatInfo(nextChatId++, "Plans for the spring move: the storage unit, the van and the new lease", now);
      chat.sessionKey = "demo:" + chat.id;
      first = new SusModel.MessageInfo(1, chat.id, true, "Reminder 2: the van is booked for Saturday at 9.", now);
      List<SusModel.MessageInfo> list = new ArrayList<>();
      list.add(first);
      chat.lastMessage = first;
      chat.lastReadId = first.id;
      chats.put(chat.id, chat);
      messages.put(chat.id, list);
      longChatId = chat.id;
    }
    EventListener l = listener;
    if (l != null) {
      l.onChatUpdated(copy(chat));
      l.onMessage(first);
    }
    return chat.id;
  }

  /** The chat every demo Inbox item opens ("Week plan"). */
  private long inboxChatId;
  /** Demo only (suslik://settings/demo-open-late): how much later than usual the demo answers an Inbox item's opening. */
  public static volatile long inboxOpenDelayMs;

  private void later (Runnable r) {
    timer.schedule(r, latencyMs, TimeUnit.MILLISECONDS);
  }

  /**
   * Demo only: the demo's network (CI's offline gate, suslik://settings/demo-net-&lt;mode&gt;; the app's own demo
   * data follows the same switch). "normal"; "offline": every call fails at once, as with no network (airplane
   * mode); "hang": every call waits {@link #hangMs} and then fails as a timeout (a gateway that does not answer). The
   * live stream is down while it is not normal.
   */
  public static void setNetwork (String mode) {
    String m = mode == null ? "normal" : mode;
    String was = network;
    network = m;
    FakeBackend b = current;
    EventListener l = b != null ? b.listener : null;
    if (l != null && !m.equals(was)) {
      boolean up = !isDown();
      b.later(() -> {
        l.onConnectionState(up);
        if (up) b.sendDraftSnapshot(l); // as the gateway does on every connect
      });
    }
  }

  public static volatile String network = "normal";
  /** How long a call waits on a hanging network before it times out (the interactive read timeout). */
  public static volatile long hangMs = 15_000;

  static boolean isDown () {
    String n = network;
    return "offline".equals(n) || "hang".equals(n);
  }

  /** On a down network: answers [cb] with the failure the real client would see, and says so. */
  private <T> boolean unreachable (Callback<T> cb) {
    String n = network;
    if ("offline".equals(n)) {
      SusException e = new SusException(0, "Network error: Unable to resolve host");
      e.network = true;
      later(() -> cb.onResult(null, e));
      return true;
    }
    if ("hang".equals(n)) {
      SusException e = new SusException(0, "Network error: timeout");
      e.network = true;
      e.timeout = true;
      timer.schedule(() -> cb.onResult(null, e), hangMs, TimeUnit.MILLISECONDS);
      return true;
    }
    return false;
  }

  private static <T> void ok (Callback<T> cb, T value) {
    cb.onResult(value, null);
  }

  @Override
  public void login (String username, String password, String totp, String deviceName, Callback<SusModel.Session> callback) {
    later(() -> {
      if (!DEMO_PASSWORD.equals(password)) {
        callback.onResult(null, new SusException(401, "Wrong password or code"));
      } else {
        ok(callback, new SusModel.Session(DEMO_URL, demoToken(), "Adrian", "Суслик Ассистант"));
      }
    });
  }

  private static final java.util.concurrent.atomic.AtomicLong demoSignIns = new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());

  /**
   * Each demo sign-in gets its own login, as a server mints one per sign-in: a notification shown for the one before is
   * another sign-in's (feature deeplinks: its tap opens the chat list). Counted from the time, so one after a restart
   * differs too.
   */
  static String demoToken () {
    return "demo-token-" + demoSignIns.incrementAndGet();
  }

  /** The demo's pairing (feature: auth.pair): the same session as the demo login, or the gateway's failures. */
  @Override
  public void pair (String code, String deviceName, String deviceId, Callback<SusModel.Session> callback) {
    String c = code == null ? "" : code.toUpperCase(java.util.Locale.ROOT).replace(" ", "").replace("-", "");
    later(() -> {
      if (DEMO_PAIR_CODE.equals(c)) {
        ok(callback, new SusModel.Session(DEMO_URL, demoToken(), "Adrian", "Суслик Ассистант"));
      } else if (DEMO_PAIR_LIMITED.equals(c)) {
        SusException e = new SusException(429, "Too many tries");
        e.body = "{\"code\":\"pair_rate_limited\"}";
        e.retryAfterSeconds = 120;
        callback.onResult(null, e);
      } else {
        SusException e = new SusException(401, "pair_invalid");
        e.body = "{\"code\":\"pair_invalid\"}";
        callback.onResult(null, e);
      }
    });
  }

  @Override
  public synchronized void listChats (Callback<List<SusModel.ChatInfo>> callback) {
    if (unreachable(callback)) return;
    List<SusModel.ChatInfo> copy = new ArrayList<>();
    for (SusModel.ChatInfo c : chats.values()) copy.add(copy(c));
    later(() -> ok(callback, copy));
  }

  private static SusModel.ChatInfo copy (SusModel.ChatInfo c) {
    SusModel.ChatInfo n = new SusModel.ChatInfo(c.id, c.title, c.updatedAt);
    n.sessionKey = c.sessionKey;
    n.archived = c.archived;
    n.pinned = c.pinned;
    n.pinOrder = c.pinOrder;
    n.lastReadId = c.lastReadId;
    n.unreadCount = c.unreadCount;
    n.lastMessage = c.lastMessage;
    n.meetingIds = new ArrayList<>(c.meetingIds);
    n.sourceChatIds = new ArrayList<>(c.sourceChatIds);
    n.continueHint = c.continueHint;
    n.combining = c.combining;
    n.avatarEmoji = c.avatarEmoji;
    n.avatarCategory = c.avatarCategory;
    n.avatarFileId = c.avatarFileId;
    n.avatarVersion = c.avatarVersion;
    n.muted = c.muted;
    n.markedUnread = c.markedUnread;
    return n;
  }

  @Override
  public synchronized void history (long chatId, long beforeId, int limit, Callback<SusModel.HistoryPage> callback) {
    if (unreachable(callback)) return;
    SusModel.HistoryPage page = new SusModel.HistoryPage();
    List<SusModel.MessageInfo> list = messages.get(chatId);
    if (list == null) {
      later(() -> callback.onResult(null, new SusException(404, "Chat not found")));
      return;
    }
    List<SusModel.MessageInfo> older = new ArrayList<>();
    for (SusModel.MessageInfo m : list) {
      if (beforeId == 0 || m.id < beforeId) older.add(m);
    }
    int from = Math.max(0, older.size() - limit);
    page.messages.addAll(older.subList(from, older.size()));
    page.hasMore = from > 0;
    later(() -> ok(callback, page));
  }

  /**
   * Demo only (CI captures, suslik://demo-send-fail/&lt;mode&gt;): how the next sends fail. "off"; "400" refused;
   * "503" bot unreachable every time; "503x2" the next two sends get 503, then they go through; "net" no network;
   * "lost" the server stores the message but the answer never reaches the phone (a retry must not repeat it).
   */
  public static void setSendFailure (String mode) {
    synchronized (FakeBackend.class) {
      String m = mode == null ? "off" : mode.trim().toLowerCase(java.util.Locale.ROOT);
      int x = m.indexOf('x');
      sendFailure = x > 0 ? m.substring(0, x) : m;
      sendFailuresLeft = -1;
      if (x > 0) {
        try {
          sendFailuresLeft = Integer.parseInt(m.substring(x + 1));
        } catch (NumberFormatException ignored) { }
      }
    }
  }

  private static String sendFailure = "off";
  /** Failures left before sends work again; -1 for no limit. */
  private static int sendFailuresLeft = -1;

  static SusException nextSendFailure () {
    synchronized (FakeBackend.class) {
      if ("off".equals(sendFailure) || sendFailuresLeft == 0) return null;
      if (sendFailuresLeft > 0) sendFailuresLeft--;
      switch (sendFailure) {
        case "net": return new SusException(0, "Network error: Failed to connect");
        case "lost": return new SusException(0, "lost");
        case "503": return new SusException(503, "The bot is not reachable right now");
        case "502": return new SusException(502, PlainReason.of(502, null));
        default:
          int code;
          try {
            code = Integer.parseInt(sendFailure);
          } catch (NumberFormatException e) {
            code = 400;
          }
          return new SusException(code, code == 413 ? "Message is too long" : "The server refused this message");
      }
    }
  }

  /** Tests: the server's copy of a message changes with no live event (a sync that told no device). */
  synchronized void replaceSilently (long chatId, SusModel.MessageInfo m) {
    List<SusModel.MessageInfo> list = messages.get(chatId);
    for (int i = 0; list != null && i < list.size(); i++) if (list.get(i).id == m.id) list.set(i, m);
  }

  private synchronized void hideNewestBotReply (long chatId) {
    List<SusModel.MessageInfo> list = messages.get(chatId);
    for (int i = list != null ? list.size() - 1 : -1; i >= 0; i--) {
      if (list.get(i).fromBot) {
        long id = list.get(i).id;
        hideSilently(chatId, id);
        SusEngine.log("demo: message %d of chat %d hidden on the server", id, chatId);
        return;
      }
    }
  }

  /** Tests: a message stored on the server with no live event of its own (the test delivers it). */
  synchronized void addSilently (long chatId, SusModel.MessageInfo m) {
    List<SusModel.MessageInfo> list = messages.get(chatId);
    if (list == null) return;
    list.add(m);
    SusModel.ChatInfo chat = chats.get(chatId);
    if (chat != null) chat.lastMessage = m;
  }

  /** Tests: a message hidden or deleted on the server with no live event (a messages.deleted no device got). */
  synchronized void hideSilently (long chatId, long id) {
    List<SusModel.MessageInfo> list = messages.get(chatId);
    if (list == null) return;
    list.removeIf(m -> m.id == id);
    SusModel.ChatInfo chat = chats.get(chatId);
    if (chat != null) chat.lastMessage = list.isEmpty() ? null : list.get(list.size() - 1);
  }

  /** Tests: the server's copy of a message. */
  synchronized SusModel.MessageInfo serverMessage (long chatId, long id) {
    List<SusModel.MessageInfo> list = messages.get(chatId);
    for (int i = 0; list != null && i < list.size(); i++) if (list.get(i).id == id) return list.get(i);
    return null;
  }

  @Override
  public synchronized void historyAfter (long chatId, long afterId, int limit, Callback<SusModel.HistoryPage> callback) {
    if (unreachable(callback)) return;
    List<SusModel.MessageInfo> list = messages.get(chatId);
    if (list == null) {
      later(() -> callback.onResult(null, new SusException(404, "Chat not found")));
      return;
    }
    SusModel.HistoryPage page = new SusModel.HistoryPage();
    for (SusModel.MessageInfo m : list) {
      if (m.id <= afterId) continue;
      if (page.messages.size() == limit) {
        page.hasMore = true;
        break;
      }
      page.messages.add(m);
    }
    later(() -> ok(callback, page));
  }

  @Override
  public synchronized void sendText (long chatId, String clientId, String text, List<String> fileIds, Callback<SusModel.MessageInfo> callback) {
    sendText(chatId, clientId, text, fileIds, 0, null, callback);
  }

  /** Last reply the demo server took (tests): "chatId:replyTo:quote". */
  public static volatile String lastReply;

  /** Last prompt the demo server took for the bot (tests). */
  public static volatile String lastPrompt;

  /** The demo bot's answer to comments: one numbered line per comment, naming its fragment. */
  static String answerToComments (String prompt) {
    StringBuilder out = new StringBuilder();
    int n = 0;
    String fragment = "";
    for (String line : prompt.split("\n")) {
      if (line.startsWith("> ")) {
        if (fragment.isEmpty()) fragment = line.substring(2);
      } else if (line.startsWith("His comment: ")) {
        if (n++ > 0) out.append('\n');
        out.append(n).append(". About “").append(TextComments.shortQuote(fragment, 40)).append("”: noted.");
        fragment = "";
      }
    }
    return out.toString();
  }

  /** Last mentions the demo server took (tests). */
  public static volatile List<Mentions.Mention> lastMentions;

  private List<Mentions.Mention> pendingDemoMentions;

  @Override
  public synchronized void sendText (long chatId, String clientId, String text, List<String> fileIds, long replyTo, String quote, String prompt, List<Mentions.Mention> mentions, Callback<SusModel.MessageInfo> callback) {
    List<Mentions.Mention> ok = Mentions.valid(text, mentions);
    lastMentions = ok;
    pendingDemoMentions = ok;
    sendText(chatId, clientId, text, fileIds, replyTo, quote, prompt, callback);
  }

  @Override
  public synchronized void sendText (long chatId, String clientId, String text, List<String> fileIds, long replyTo, String quote, String prompt, Callback<SusModel.MessageInfo> callback) {
    lastPrompt = prompt;
    pendingDemoPrompt = prompt;
    sendText(chatId, clientId, text, fileIds, replyTo, quote, callback);
  }

  private String pendingDemoPrompt;

  @Override
  public synchronized void sendText (long chatId, String clientId, String text, List<String> fileIds, long replyTo, String quote, Callback<SusModel.MessageInfo> callback) {
    if (unreachable(callback)) return;
    String comments = pendingDemoPrompt;
    pendingDemoPrompt = null;
    List<Mentions.Mention> mentioned = pendingDemoMentions;
    pendingDemoMentions = null;
    List<SusModel.MessageInfo> list = messages.get(chatId);
    SusModel.ChatInfo chat = chats.get(chatId);
    if (list == null || chat == null) {
      later(() -> callback.onResult(null, new SusException(404, "Chat not found")));
      return;
    }
    SusException failure = nextSendFailure();
    boolean answerLost = failure != null && "lost".equals(failure.getMessage());
    if (failure != null && !answerLost) {
      later(() -> callback.onResult(null, failure));
      return;
    }
    if (clientId != null) {
      // Like the gateway: a resend with the same client id returns the stored message, the bot hears it once.
      for (SusModel.MessageInfo m : list) {
        if (clientId.equals(m.clientId)) {
          if ("failed".equals(m.delivery) || "waiting".equals(m.delivery)) {
            // Like the gateway's Resend: queued again under the same key; the demo bot is back, so it goes out.
            m.delivery = "sent";
            m.deliveryStatus = 0;
            m.deliveryError = null;
          }
          later(() -> ok(callback, m));
          return;
        }
      }
    }
    long now = System.currentTimeMillis() / 1000L;
    SusModel.MessageInfo mine = new SusModel.MessageInfo(list.size() + 1, chatId, false, text, now);
    mine.clientId = clientId;
    if (mentioned != null) mine.mentions = new ArrayList<>(mentioned);
    if (replyTo > 0) {
      // Like the gateway: only a message of this chat can be answered; the reply is kept with the message.
      boolean known = false;
      for (SusModel.MessageInfo m : list) known |= m.id == replyTo;
      if (!known) {
        later(() -> callback.onResult(null, new SusException(400, "No such message to reply to")));
        return;
      }
      mine.replyTo = replyTo;
      mine.replyQuote = quote != null && !quote.isEmpty() ? quote : null;
      lastReply = chatId + ":" + replyTo + ":" + (quote == null ? "" : quote);
    }
    if (fileIds != null) {
      for (String id : fileIds) {
        SusModel.AttachmentInfo a = uploads.get(id);
        if (a != null) mine.attachments.add(a);
      }
    }
    list.add(mine);
    chat.updatedAt = now;
    chat.lastMessage = mine;
    keep(mine);
    if (answerLost) later(() -> callback.onResult(null, new SusException(0, "Network error: timeout")));
    else later(() -> ok(callback, mine));
    String answer = mine.attachments.isEmpty() ? "Ты написал: " + text : filesAnswer(mine);
    if (!mine.attachments.isEmpty()) {
      // What the emulator checks read (smoke page attach-plus): the files the "server" got with this message.
      StringBuilder got = new StringBuilder();
      for (SusModel.AttachmentInfo a : mine.attachments) got.append(got.length() == 0 ? "" : ", ").append(a.name).append(" (").append(a.mimeType).append(')');
      SusEngine.log("demo: the server got %d file(s) and %d chars of text in one message: %s", mine.attachments.size(), text == null ? 0 : text.length(), got);
    }
    if (mine.replyTo > 0) {
      // The demo bot shows that it knows what was answered (the gateway gives the real bot the same).
      String about = mine.replyQuote;
      if (about == null) for (SusModel.MessageInfo m : list) if (m.id == mine.replyTo) about = m.text;
      about = about == null ? "" : about.replace('\n', ' ').trim();
      if (about.length() > 60) about = about.substring(0, 59).trim() + "…";
      answer = "Ты ответил на «" + about + "»: " + text;
    }
    if (comments != null && !comments.isEmpty()) answer = answerToComments(comments);
    if (!mine.mentions.isEmpty()) answer = DemoMentions.answer(mine.mentions);
    streamReply(chat, answer);
  }

  /** Sample data the app adds for its own screens (by gateway path); null for paths it does not know. */
  public interface DemoRoutes {
    String answer (String method, String path, String json);
  }

  /** Set once by the app at start. */
  public static volatile DemoRoutes extraRoutes;

  /** The demo's recordings by id (the app's Meetings demo), for chats started from them; null for unknown ids. */
  public interface DemoMeetings {
    MeetingContextText.Meeting find (String id);
  }

  public static volatile DemoMeetings demoMeetings;

  /** POST /api/v1/chats/merge in the demo: a chat about the picked chats, with the gateway's title and first line. */
  private String merge (String json) {
    List<Long> ids = new ArrayList<>();
    try {
      org.json.JSONObject o = new org.json.JSONObject(json == null ? "{}" : json);
      org.json.JSONArray a = o.optJSONArray("chatIds");
      for (int i = 0; a != null && i < a.length(); i++) if (!ids.contains(a.optLong(i))) ids.add(a.optLong(i));
    } catch (org.json.JSONException ignored) { }
    if (!ChatMerge.allowed(ids.size())) return null;
    SusModel.ChatInfo chat;
    SusModel.MessageInfo first;
    synchronized (this) {
      List<String> titles = new ArrayList<>();
      for (long id : ids) {
        SusModel.ChatInfo c = chats.get(id);
        if (c == null || deletedChats.contains(id)) return null;
        titles.add(c.title);
      }
      long now = System.currentTimeMillis() / 1000L;
      chat = new SusModel.ChatInfo(nextChatId++, ChatMerge.title(titles), now);
      chat.sessionKey = "demo:merge:" + chat.id;
      chat.sourceChatIds.addAll(ids);
      first = new SusModel.MessageInfo(1, chat.id, true, ChatMerge.message(ids, titles), now);
      List<SusModel.MessageInfo> list = new ArrayList<>();
      list.add(first);
      chat.lastMessage = first;
      chat.lastReadId = first.id;
      chats.put(chat.id, chat);
      messages.put(chat.id, list);
    }
    SusModel.ChatInfo shown = copy(chat);
    EventListener l = listener;
    if (l != null) {
      l.onChatUpdated(shown);
      l.onMessage(first);
    }
    return "{\"id\":" + chat.id + ",\"title\":" + org.json.JSONObject.quote(chat.title) + "}";
  }

  /** POST /api/v1/discussions in the demo: a chat about the meetings with the gateway's first line. */
  private String discuss (String json) {
    List<MeetingContextText.Meeting> found = new ArrayList<>();
    try {
      org.json.JSONObject o = new org.json.JSONObject(json == null ? "{}" : json);
      org.json.JSONArray ids = o.optJSONArray("recordingIds");
      DemoMeetings known = demoMeetings;
      for (int i = 0; ids != null && i < ids.length() && found.size() < MeetingSelection.MAX; i++) {
        MeetingContextText.Meeting m = known != null ? known.find(ids.optString(i)) : null;
        if (m != null) found.add(m);
      }
    } catch (org.json.JSONException ignored) { }
    if (found.isEmpty()) return null;
    SusModel.ChatInfo chat;
    SusModel.MessageInfo first;
    synchronized (this) {
      long now = System.currentTimeMillis() / 1000L;
      chat = new SusModel.ChatInfo(nextChatId++, MeetingContextText.chatTitle(found), now);
      chat.sessionKey = "demo:meeting:" + chat.id;
      for (MeetingContextText.Meeting m : found) chat.meetingIds.add(m.id);
      first = new SusModel.MessageInfo(1, chat.id, true, MeetingContextText.message(found, found.size() > 2 ? 64 : null), now);
      List<SusModel.MessageInfo> list = new ArrayList<>();
      list.add(first);
      chat.lastMessage = first;
      chat.lastReadId = first.id;
      chats.put(chat.id, chat);
      messages.put(chat.id, list);
    }
    SusModel.ChatInfo shown = copy(chat);
    EventListener l = listener;
    if (l != null) {
      l.onChatUpdated(shown);
      l.onMessage(first);
    }
    return "{\"id\":" + chat.id + ",\"title\":" + org.json.JSONObject.quote(chat.title) + "}";
  }

  /**
   * The gateway's Idempotency-Key contract, kept by the demo server (feature cache.offline): a retry with the same
   * key and the same method and path gets the stored answer and does nothing again; another method or path, 422.
   */
  private static final java.util.Map<String, String[]> idempotent = new java.util.concurrent.ConcurrentHashMap<>();
  /** Requests the demo server applied, per Idempotency-Key (tests: a retry is not applied twice). */
  static final java.util.Map<String, Integer> appliedByKey = new java.util.concurrent.ConcurrentHashMap<>();
  private static final java.util.Set<String> inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet();
  /** Requests the demo server applied, per "METHOD path" (tests: a retry with a new key would count twice). */
  static final java.util.Map<String, Integer> appliedByRequest = new java.util.concurrent.ConcurrentHashMap<>();
  /** Tests: the next keyed change is applied but its answer never reaches the phone. */
  static volatile boolean loseNextChangeAnswer;
  /** Tests: keyed changes take this long on the server (a retry can come while the first try runs). */
  static volatile long slowChangesMs;

  @Override
  public void request (String method, String path, String json, String idempotencyKey, Callback<String> callback) {
    if (idempotencyKey == null || "GET".equals(method)) {
      request(method, path, json, callback);
      return;
    }
    if (unreachable(callback)) return;
    String[] held = idempotent.get(idempotencyKey);
    if (held == null && !inFlight.add(idempotencyKey)) { // the first try still runs
      later(() -> callback.onResult(null, new SusException(409, "idempotency_in_progress")));
      return;
    }
    if (held != null) {
      if (!held[0].equals(method + " " + path)) {
        later(() -> callback.onResult(null, new SusException(422, "idempotency_key_reused")));
      } else {
        later(() -> callback.onResult(held[1], null));
      }
      return;
    }
    Runnable apply = () -> request(method, path, json, (answer, error) -> {
      if (error == null) {
        idempotent.put(idempotencyKey, new String[] {method + " " + path, answer});
        appliedByKey.merge(idempotencyKey, 1, Integer::sum);
        appliedByRequest.merge(method + " " + path, 1, Integer::sum);
      }
      inFlight.remove(idempotencyKey);
      if (error == null && loseNextChangeAnswer) {
        loseNextChangeAnswer = false;
        SusException lost = new SusException(0, "Network error: connection reset");
        lost.network = true;
        callback.onResult(null, lost);
        return;
      }
      callback.onResult(answer, error);
    });
    long slow = slowChangesMs;
    if (slow > 0) timer.schedule(apply, slow, TimeUnit.MILLISECONDS);
    else apply.run();
  }

  @Override
  public void request (String method, String path, String json, Callback<String> callback) {
    java.util.regex.Matcher chatPatch = path == null ? null : java.util.regex.Pattern.compile("^/api/v1/chats/(\\d+)(/read)?$").matcher(path);
    if (chatPatch != null && chatPatch.matches() && ("PATCH".equals(method) || ("POST".equals(method) && chatPatch.group(2) != null))) {
      if (unreachable(callback)) return;
      if (syncUnreachable) { // tests: the change cannot get through while the rest of the server answers
        later(() -> callback.onResult(null, new SusException(0, "Network error: Failed to connect")));
        return;
      }
      long chatId = Long.parseLong(chatPatch.group(1));
      org.json.JSONObject b;
      try {
        b = new org.json.JSONObject(json == null || json.isEmpty() ? "{}" : json);
      } catch (org.json.JSONException e) {
        later(() -> callback.onResult(null, new SusException(400, "Bad JSON")));
        return;
      }
      if (chatPatch.group(2) != null) {
        markRead(chatId, b.optLong("messageId"));
        later(() -> callback.onResult("{}", null));
        return;
      }
      Boolean archived = b.has("archived") ? b.optBoolean("archived") : null, muted = b.has("muted") ? b.optBoolean("muted") : null;
      Boolean unread = b.has("markedUnread") ? b.optBoolean("markedUnread") : null;
      String title = b.has("title") ? b.optString("title") : null;
      Callback<SusModel.ChatInfo> answer = (chat, error) -> {
        try {
          callback.onResult(error == null ? ChatStore.chatJson(chat).toString() : null, error);
        } catch (org.json.JSONException e) {
          callback.onResult(null, new SusException(500, e.getMessage()));
        }
      };
      if (title != null || archived != null) updateChat(chatId, title, archived, null, answer);
      else updateChatFlags(chatId, muted, unread, answer);
      return;
    }
    if (unreachable(callback)) return;
    DemoRoutes extra = extraRoutes;
    String own = extra != null ? extra.answer(method, path, json) : null;
    if (own != null) {
      later(() -> callback.onResult(own, null));
      return;
    }
    Object workspace = DemoWorkspace.answer(method, path);
    if (workspace != null) {
      later(() -> {
        if (workspace instanceof SusException) callback.onResult(null, (SusException) workspace);
        else callback.onResult((String) workspace, null);
      });
      return;
    }
    Object cap = DemoMemoryImport.capAnswer(method, path, json);
    if (cap != null) {
      later(() -> {
        if (cap instanceof SusException) callback.onResult(null, (SusException) cap);
        else callback.onResult((String) cap, null);
      });
      return;
    }
    // A fix of a data problem made offline waits in IssueFixes.
    if (peopleUnreachable && "POST".equals(method) && path != null && path.startsWith("/api/v1/meetings/v1/people/")) {
      later(() -> callback.onResult(null, new SusException(0, "Network error: Failed to connect")));
      return;
    }
    Object sources = DemoMemorySources.answer(method, path, json);
    if (sources != null) {
      later(() -> {
        if (sources instanceof SusException) callback.onResult(null, (SusException) sources);
        else callback.onResult((String) sources, null);
      });
      return;
    }
    SusException graphFailure = DemoGraphs.failure(path);
    if (graphFailure != null) {
      later(() -> callback.onResult(null, graphFailure));
      return;
    }
    if (path != null && path.startsWith("/api/v1/agents")) {
      Object agents = demoAgents.answer(method, path, json);
      if (agents != null) {
        later(() -> {
          if (agents instanceof SusException) callback.onResult(null, (SusException) agents);
          else callback.onResult((String) agents, null);
        });
        return;
      }
    }
    String graphs = DemoGraphs.answer(method, path, json);
    if (graphs != null) {
      later(() -> callback.onResult(graphs, null));
      return;
    }
    String background = backgroundRoute(method, path);
    if (background != null) {
      later(() -> callback.onResult(background, null));
      return;
    }
    java.util.regex.Matcher card = path == null ? null : java.util.regex.Pattern.compile("^/api/v1/chats/(\\d+)/cards/([^/]+)/answer$").matcher(path);
    if ("POST".equals(method) && card != null && card.matches()) {
      answerCard(Long.parseLong(card.group(1)), decode(card.group(2)), json, callback);
      return;
    }
    if (path != null && path.startsWith("/api/v1/drafts") && (syncUnreachable || draftsUnreachable)) {
      later(() -> callback.onResult(null, new SusException(0, "Network error: Failed to connect")));
      return;
    }
    java.util.regex.Matcher draft = path == null ? null : java.util.regex.Pattern.compile("^/api/v1/drafts(?:/(\\d+))?(?:\\?at=(\\d+))?$").matcher(path);
    if (draft != null && draft.matches()) {
      long now = System.currentTimeMillis() - draftClockBehindMs;
      long at = Math.min(draft.group(2) != null ? Long.parseLong(draft.group(2)) : jsonAt(json), now);
      String made = draftRoute(method, draft.group(1) != null ? Long.parseLong(draft.group(1)) : 0, "DELETE".equals(method) ? null : json, at, "Pixel 8");
      if (loseDraftAnswers && made != null) {
        later(() -> callback.onResult(null, new SusException(0, "Network error: connection reset"))); // stored, answer lost
        return;
      }
      later(() -> callback.onResult(made, made == null ? new SusException(404, "Chat not found") : null));
      return;
    }
    if (path != null && (path.startsWith("/api/v1/pins") || path.contains("/favourite")) && syncUnreachable) {
      later(() -> callback.onResult(null, new SusException(0, "Network error: Failed to connect")));
      return;
    }
    java.util.regex.Matcher fav = path == null ? null : java.util.regex.Pattern.compile("^/api/v1/chats/(\\d+)/messages/(\\d+)/favourite(?:\\?at=(\\d+))?$").matcher(path);
    if (fav != null && fav.matches() && ("POST".equals(method) || "DELETE".equals(method))) {
      long at = fav.group(3) != null ? Long.parseLong(fav.group(3)) : jsonAt(json);
      String made = favourite(Long.parseLong(fav.group(1)), Long.parseLong(fav.group(2)), "POST".equals(method), at);
      later(() -> callback.onResult(made, made == null ? new SusException(404, "Message not found") : null));
      return;
    }
    java.util.regex.Matcher pin = path == null ? null : java.util.regex.Pattern.compile("^/api/v1/pins(?:/(\\d+))?$").matcher(path);
    if (pin != null && pin.matches()) {
      String made = pins(method, pin.group(1) != null ? Long.parseLong(pin.group(1)) : 0, json);
      later(() -> callback.onResult(made, made == null ? new SusException(404, "Chat not found") : null));
      return;
    }
    if ("GET".equals(method) && path != null && (path.equals("/api/v1/files") || path.startsWith("/api/v1/files?"))) {
      String list = DemoFiles.list(this, path);
      later(() -> callback.onResult(list, null));
      return;
    }
    if ("GET".equals(method) && path != null && (path.equals("/api/v1/favourites") || path.startsWith("/api/v1/favourites?"))) {
      String list = favourites();
      later(() -> callback.onResult(list, null));
      return;
    }
    if ("GET".equals(method) && Updates.PATH.equals(path)) {
      String answer = DemoUpdates.answer(System.currentTimeMillis());
      later(() -> callback.onResult(answer, null));
      return;
    }
    if ("PUT".equals(method) && Updates.CHANNEL_PATH.equals(path)) {
      Object r = DemoUpdates.setChannel(json);
      later(() -> {
        if (r instanceof SusException) callback.onResult(null, (SusException) r);
        else callback.onResult((String) r, null);
      });
      return;
    }
    if ("POST".equals(method) && path != null && path.startsWith(LocalChanges.ACTION_PATH)) {
      Object r = DemoUpdates.act(path.substring(LocalChanges.ACTION_PATH.length()), json);
      later(() -> {
        if (r instanceof SusException) callback.onResult(null, (SusException) r);
        else callback.onResult((String) r, null);
      });
      return;
    }
    if (path != null && path.startsWith(Secrets.BASE)) { // the Secrets screens call DemoSecrets directly (SecretsClient)
      SecretsClient.Reply r = DemoSecrets.INSTANCE.send(method, path, json);
      later(() -> callback.onResult(r.ok() ? r.text() : null, r.ok() ? null : new SusException(r.status, r.text())));
      return;
    }
    if ("POST".equals(method) && AddonChat.PATH.equals(path)) { // "Add your add-on": the gateway's new chat, greeted
      if (unreachable(callback)) return;
      SusModel.ChatInfo chat = addCombinedChat(DEMO_ADDON_TITLE, DEMO_ADDON_GREETING, java.util.Collections.emptyList());
      // As the gateway answers: the chat (as POST /api/v1/chats does), with chatId the same as its id.
      String answer = "{\"id\":" + chat.id + ",\"title\":" + org.json.JSONObject.quote(chat.title) + ",\"chatId\":" + chat.id + "}";
      later(() -> callback.onResult(answer, null));
      return;
    }
    Object continued = newThread().route(method, path, json);
    if (continued != null) {
      later(() -> {
        if (continued instanceof SusException) callback.onResult(null, (SusException) continued);
        else callback.onResult((String) continued, null);
      });
      return;
    }
    Object tidyAnswer = tidy().route(method, path, json);
    if (tidyAnswer != null) {
      later(() -> {
        if (tidyAnswer instanceof SusException) callback.onResult(null, (SusException) tidyAnswer);
        else callback.onResult((String) tidyAnswer, null);
      });
      return;
    }
    String organised = organiser().route(method, path, json);
    if (organised != null) {
      // "" is a 404, "400" a request the gateway refuses (an unknown level).
      if ("400".equals(organised)) later(() -> callback.onResult(null, new SusException(400, "level is one of gentle, normal, aggressive")));
      else later(() -> callback.onResult(organised.isEmpty() ? null : organised, organised.isEmpty() ? new SusException(404, "Not found") : null));
      return;
    }
    String folder = folders().route(method, path, json);
    if (folder != null) {
      later(() -> callback.onResult(folder.isEmpty() ? null : folder, folder.isEmpty() ? new SusException(404, "Folder not found") : null));
      return;
    }
    String widget = DemoWidgets.route(this, method, path, json);
    if (widget != null) {
      later(() -> callback.onResult(widget, null));
      return;
    }
    java.util.regex.Matcher export = path == null ? null : java.util.regex.Pattern.compile("^/api/v1/chats/(\\d+)/export$").matcher(path);
    if ("GET".equals(method) && export != null && export.matches()) {
      String made = exportChat(Long.parseLong(export.group(1)));
      later(() -> callback.onResult(made, made == null ? new SusException(404, "Chat not found") : null));
      return;
    }
    if ("POST".equals(method) && "/api/v1/chats/merge".equals(path)) {
      String made = merge(json);
      later(() -> callback.onResult(made, made == null ? new SusException(400, "Pick " + ChatMerge.MIN + " to " + ChatMerge.MAX + " chats") : null));
      return;
    }
    if ("POST".equals(method) && "/api/v1/discussions".equals(path)) {
      String made = discuss(json);
      later(() -> callback.onResult(made, made == null ? new SusException(404, "Not processed yet") : null));
      return;
    }
    // Opening an Inbox item (SusInbox.open): every demo item's chat is "Week plan", but "demo-long", whose chat is seeded
    // on its first open (as the gateway does) with a long title; the answer can be held back (inboxOpenDelayMs) to show a
    // late answer's "Open" notice.
    if ("POST".equals(method) && path != null && path.matches("^/api/v1/inbox/[^/]+/(open|read|action|reply|dismiss)$")) {
      String[] part = path.split("/");
      inboxHandled.add(path.endsWith("/dismiss") ? part[4] + ":dismiss" : part[4]);
    }
    if ("POST".equals(method) && path != null && path.matches("^/api/v1/inbox/[^/]+/open$")) {
      String opened = "{\"chatId\":" + ("/api/v1/inbox/demo-long/open".equals(path) ? seededLongChat() : inboxChatId) + "}";
      timer.schedule(() -> callback.onResult(opened, null), latencyMs + inboxOpenDelayMs, TimeUnit.MILLISECONDS);
      return;
    }
    if (TimeZoneSetting.PATH.equals(path) && ("GET".equals(method) || "PUT".equals(method))) {
      String answer;
      int bad = 0;
      synchronized (this) {
        if ("PUT".equals(method)) {
          String zone = null;
          try {
            org.json.JSONObject j = new org.json.JSONObject(json == null || json.isEmpty() ? "{}" : json);
            zone = j.isNull("override") ? null : j.optString("override", null);
          } catch (org.json.JSONException ignored) { }
          if (zone != null && TimeZoneSetting.headerValue(zone) == null) bad = 400;
          else demoZoneOverride = zone;
        }
        answer = demoTimeZone();
      }
      if (bad != 0) later(() -> callback.onResult(null, new SusException(400, "Unknown time zone")));
      else later(() -> callback.onResult(answer, null));
      return;
    }
    String body = "/api/v1/me".equals(path) ? "{\"account\":\"adrian\",\"owner\":{\"name\":\"Demo\"},\"user\":{\"id\":1,\"role\":\"owner\"},\"device\":{\"id\":1,\"name\":\"This phone\",\"method\":\"demo\"}}"
      : "/api/v1/devices".equals(path) ? "{\"devices\":[{\"id\":1,\"name\":\"Pixel 9\",\"method\":\"demo\",\"current\":true,\"created_at\":1793400000,\"last_seen_at\":1793500000},{\"id\":2,\"name\":\"Pixel 8\",\"method\":\"demo\",\"current\":false,\"created_at\":1793300000,\"last_seen_at\":1793400000}]}"
      : "/api/v1/tts/voices".equals(path) ? ReadAloud.DEMO_VOICES
      : "/api/v1/settings".equals(path) ? "{\"telegramMirror\":{\"available\":true,\"enabled\":true}}"
      : "/api/v1/inbox".equals(path) ? demoInbox(inboxHandled)
      : MemoryImport.PATH.equals(path) ? DemoMemoryImport.json()
      : path != null && path.startsWith("/api/v1/search?") ? search(path)
      : path != null && path.startsWith(Find.PATH + "?") ? find(path)
      : Find.OPENED_PATH.equals(path) ? "{\"recorded\":true}"
      : path != null && path.startsWith(Mentions.PATH + "?") ? mentions(path)
      : "/api/v1/passkeys".equals(path) ? "{\"passkeys\":[{\"id\":\"pk1\",\"name\":\"Pixel 9\",\"created_at\":1793400000}]}" : "{}";
    later(() -> callback.onResult(body, null));
  }

  private void star (long chatId, long id, long at) {
    for (SusModel.MessageInfo m : messages.get(chatId)) {
      if (m.id == id) {
        m.favourite = true;
        favouriteAt.put(chatId + ":" + id, at);
      }
    }
  }

  /** The demo's time zone override (Settings ▸ Time zone), null: automatic. */
  private String demoZoneOverride;

  /** GET /api/v1/settings/time-zone of the demo: automatically this phone's own zone, reported by this phone. */
  private String demoTimeZone () {
    String phone = TimeZoneSetting.deviceHeaderValue();
    if (phone == null) phone = "Pacific/Auckland";
    try {
      org.json.JSONObject auto = new org.json.JSONObject().put("zone", phone).put("source", "device")
        .put("device", new org.json.JSONObject().put("id", 1).put("name", "Pixel 9"));
      org.json.JSONObject j = new org.json.JSONObject().put("zone", demoZoneOverride != null ? demoZoneOverride : phone)
        .put("source", demoZoneOverride != null ? "manual" : "device")
        .put("device", demoZoneOverride != null ? org.json.JSONObject.NULL : auto.get("device"))
        .put("since", org.json.JSONObject.NULL)
        .put("override", demoZoneOverride != null ? demoZoneOverride : org.json.JSONObject.NULL)
        .put("automatic", auto);
      return j.toString();
    } catch (org.json.JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Tests: the pin events never reach the phone (lost with a socket that has not noticed yet). */
  static volatile boolean dropPinEvents;
  /** Tests: the Tidy demo's "Golvik hotel" starts pinned; pin tests turn that off to start with nothing pinned. */
  static volatile boolean tidyPin = true;
  /** Tests: pins and stars fail as with no network (the phone keeps them for later). */
  static volatile boolean syncUnreachable;
  /** When each chat's pin and each star last changed (ms), as the gateway's pin_at / favourite_changed_at. */
  private final Map<String, Long> changedAt = new java.util.HashMap<>();

  private static long jsonAt (String json) {
    try {
      long at = json != null ? new org.json.JSONObject(json).optLong("at", 0) : 0;
      return at > 0 ? Math.min(at, System.currentTimeMillis()) : System.currentTimeMillis();
    } catch (org.json.JSONException e) {
      return System.currentTimeMillis();
    }
  }

  /** The pinned chats, top first. */
  private synchronized List<Long> pinOrder () {
    List<SusModel.ChatInfo> pinned = new ArrayList<>();
    for (SusModel.ChatInfo c : chats.values()) if (c.pinned && !deletedChats.contains(c.id)) pinned.add(c);
    pinned.sort((a, b) -> {
      int ra = a.pinOrder > 0 ? a.pinOrder : Integer.MAX_VALUE, rb = b.pinOrder > 0 ? b.pinOrder : Integer.MAX_VALUE;
      return ra != rb ? Integer.compare(ra, rb) : Long.compare(b.updatedAt, a.updatedAt);
    });
    List<Long> out = new ArrayList<>();
    for (SusModel.ChatInfo c : pinned) out.add(c.id);
    return out;
  }

  /**
   * GET /api/v1/pins, PUT /api/v1/pins/:chatId {pinned, at}, PUT /api/v1/pins {chatIds, at}, as the gateway: a new pin
   * on top, the newest change of a chat wins, a reorder never pins; changes go out as chat events and a pins event.
   */
  private String pins (String method, long chatId, String json) {
    List<SusModel.ChatInfo> changed = new ArrayList<>();
    List<Long> order;
    synchronized (this) {
      order = pinOrder();
      long at = jsonAt(json);
      if ("PUT".equals(method) && chatId != 0) {
        SusModel.ChatInfo chat = chats.get(chatId);
        if (chat == null || deletedChats.contains(chatId)) return null;
        boolean on;
        try {
          on = new org.json.JSONObject(json).getBoolean("pinned");
        } catch (org.json.JSONException e) {
          return null;
        }
        Long last = changedAt.get("pin:" + chatId);
        if (last == null || at >= last) {
          changedAt.put("pin:" + chatId, at);
          if (chat.pinned != on) {
            order.remove(chatId);
            if (on) order.add(0, chatId);
          }
        }
      } else if ("PUT".equals(method)) {
        List<Long> head = new ArrayList<>();
        try {
          org.json.JSONArray ids = new org.json.JSONObject(json).getJSONArray("chatIds");
          for (int i = 0; i < ids.length(); i++) {
            long id = ids.getLong(i);
            Long last = changedAt.get("pin:" + id);
            if (order.contains(id) && !head.contains(id) && (last == null || last <= at)) head.add(id);
          }
        } catch (org.json.JSONException e) {
          return null;
        }
        for (long id : head) changedAt.put("pin:" + id, at);
        order.removeAll(head);
        order.addAll(0, head);
      }
      for (SusModel.ChatInfo c : chats.values()) {
        int rank = order.indexOf(c.id) + 1;
        if (c.pinned == (rank > 0) && c.pinOrder == rank) continue;
        c.pinned = rank > 0;
        c.pinOrder = rank;
        changed.add(copy(c));
      }
      if (!changed.isEmpty()) saveMenuState();
    }
    EventListener l = dropPinEvents ? null : listener;
    if (l != null && !changed.isEmpty()) {
      long[] ids = new long[order.size()];
      for (int i = 0; i < ids.length; i++) ids[i] = order.get(i);
      later(() -> {
        for (SusModel.ChatInfo c : changed) l.onChatUpdated(c);
        l.onPins(ids);
      });
    }
    org.json.JSONArray out = new org.json.JSONArray();
    for (long id : order) out.put(id);
    try {
      return new org.json.JSONObject().put("chatIds", out).put("changed", !changed.isEmpty()).toString();
    } catch (org.json.JSONException e) {
      return "{}";
    }
  }

  // Drafts as the gateway keeps them (src/drafts.js): per chat the newest change wins, a clear stays as an empty
  // draft with its time, a text sent from the composer clears the draft as of when it was sent; `draft` events and
  // the `drafts` snapshot on every connect.

  /** Tests: drafts fail as with no network. */
  static volatile boolean draftsUnreachable;
  /** Tests: draft events never reach the phone. */
  static volatile boolean dropDraftEvents;
  /** Tests: a draft the phone sends is stored, but its answer never reaches the phone (the app killed meanwhile). */
  static volatile boolean loseDraftAnswers;
  /** Tests: the gateway's clock this far behind the phone's (it never stamps a change later than its own now). */
  static volatile long draftClockBehindMs;
  /** Tests: `draft` events wait until {@link #releaseDraftEvents}, then come in order (late, behind newer saves). */
  static volatile boolean holdDraftEvents;
  /** Tests: the connect snapshot waits until {@link #releaseDraftSnapshot} (it comes after the chat list). */
  static volatile boolean holdDraftSnapshot;
  private final List<org.json.JSONObject> heldDraftEvents = new ArrayList<>();
  private EventListener heldSnapshotFor;
  /** Tests: how many PUT/DELETE /api/v1/drafts the phone made. */
  static final java.util.concurrent.atomic.AtomicInteger draftWrites = new java.util.concurrent.atomic.AtomicInteger();
  /** Shared with a resumed demo (a restarted engine), like the chats. */
  private Map<Long, org.json.JSONObject> serverDrafts = new LinkedHashMap<>();

  private static boolean emptyDraft (org.json.JSONObject d) {
    org.json.JSONArray cs = d.optJSONArray("comments"), fs = d.optJSONArray("attachments");
    return d.optString("text", "").trim().isEmpty() && d.optJSONObject("replyTo") == null && (cs == null || cs.length() == 0) && (fs == null || fs.length() == 0);
  }

  private static String content (org.json.JSONObject d) {
    if (d == null || d.optBoolean("empty")) return "";
    org.json.JSONObject c = new org.json.JSONObject();
    try {
      for (String k : new String[] {"text", "mentions", "replyTo", "comments", "attachments"}) c.put(k, d.opt(k));
    } catch (org.json.JSONException ignored) { }
    return c.toString();
  }

  /** The gateway's id of this phone (the demo's "Pixel 8"), as `deviceId` in its drafts. */
  static final long PHONE_DEVICE_ID = 101;
  /** The gateway's id of the other device of the tests ("MacBook"). */
  static final long OTHER_DEVICE_ID = 202;

  private static long deviceId (String device) {
    return device != null && device.startsWith("Pixel 8") ? PHONE_DEVICE_ID : OTHER_DEVICE_ID;
  }

  /**
   * A sent draft as the gateway stores and returns it (src/drafts.js cleanDraft, draftJson): mentions with their type
   * and deep link, the reply's quote trimmed, comments on messages not in the chat dropped and only their known fields
   * kept, attachments as names. A phone comparing its own copy with this must look at what it means, not its bytes.
   */
  private org.json.JSONObject cleanDraft (long chatId, org.json.JSONObject in) throws org.json.JSONException {
    org.json.JSONObject d = new org.json.JSONObject();
    String text = in.optString("text", "");
    d.put("chatId", chatId);
    d.put("text", text);
    org.json.JSONArray mentions = new org.json.JSONArray();
    for (Mentions.Mention m : Mentions.valid(text, Mentions.parse(in.optJSONArray("mentions")))) {
      org.json.JSONObject o = new org.json.JSONObject().put("type", m.type).put("ref", m.ref).put("label", m.label)
        .put("offset", m.offset).put("length", m.length).put("deepLink", Mentions.deepLink(m.ref, m.t));
      if (m.t >= 0) o.put("t", m.t);
      mentions.put(o);
    }
    d.put("mentions", mentions);
    org.json.JSONObject r = in.optJSONObject("replyTo");
    if (r != null && r.optLong("messageId") > 0 && hasMessage(chatId, r.optLong("messageId"))) {
      org.json.JSONObject out = new org.json.JSONObject().put("messageId", r.optLong("messageId"));
      String q = r.optString("quote", "").trim();
      if (q.length() > 1024) q = q.substring(0, 1024);
      if (!q.isEmpty()) out.put("quote", q);
      d.put("replyTo", out);
    } else {
      d.put("replyTo", org.json.JSONObject.NULL);
    }
    org.json.JSONArray comments = new org.json.JSONArray();
    org.json.JSONArray cs = in.optJSONArray("comments");
    if (cs != null) for (int i = 0; i < cs.length(); i++) {
      org.json.JSONObject c = cs.optJSONObject(i);
      long messageId = c != null ? c.optLong("messageId") : 0;
      if (messageId <= 0 || !hasMessage(chatId, messageId)) continue;
      String id = c.optString("id", "");
      org.json.JSONObject out = new org.json.JSONObject().put("id", id.isEmpty() ? "c" + messageId + "-" + comments.length() : id)
        .put("messageId", messageId).put("quote", c.optString("quote", "")).put("text", c.optString("text", ""));
      for (String k : new String[] {"start", "end"}) if (c.has(k) && c.optInt(k, -1) >= 0) out.put(k, c.optInt(k));
      for (String k : new String[] {"messageDate", "savedAt"}) if (c.optLong(k) > 0) out.put(k, c.optLong(k));
      if (c.opt("fromBot") instanceof Boolean) out.put("fromBot", c.optBoolean("fromBot"));
      comments.put(out);
    }
    d.put("comments", comments);
    org.json.JSONArray files = new org.json.JSONArray();
    org.json.JSONArray as = in.optJSONArray("attachments");
    if (as != null) for (int i = 0; i < as.length(); i++) {
      Object a = as.opt(i);
      String name = (a instanceof String ? (String) a : a instanceof org.json.JSONObject ? ((org.json.JSONObject) a).optString("name", "") : "").trim();
      if (name.isEmpty()) continue;
      org.json.JSONObject out = new org.json.JSONObject().put("name", name);
      if (a instanceof org.json.JSONObject && ((org.json.JSONObject) a).has("size")) out.put("size", ((org.json.JSONObject) a).optLong("size"));
      files.put(out);
    }
    d.put("attachments", files);
    return d;
  }

  /** Whether the chat holds the message [messageId] (the gateway's id), as the gateway checks a draft's reply and comments. */
  private boolean hasMessage (long chatId, long messageId) {
    List<SusModel.MessageInfo> list = messages.get(chatId);
    if (list != null) for (SusModel.MessageInfo m : list) if (m.id == messageId) return true;
    return false;
  }

  /** GET /api/v1/drafts, PUT (body) or DELETE (null body) /api/v1/drafts/:chatId as of [at] from [device]. */
  private String draftRoute (String method, long chatId, String json, long at, String device) {
    org.json.JSONObject answer = new org.json.JSONObject();
    org.json.JSONObject made;
    try {
      if ("GET".equals(method) && chatId == 0) {
        synchronized (this) {
          return answer.put("drafts", new org.json.JSONArray(serverDrafts.values())).toString();
        }
      }
      synchronized (this) {
        if (!chats.containsKey(chatId) || deletedChats.contains(chatId)) return null;
        if ("GET".equals(method)) {
          org.json.JSONObject d = serverDrafts.get(chatId);
          return (d != null ? d : new org.json.JSONObject().put("chatId", chatId).put("text", "").put("empty", true).put("updatedAt", 0)).toString();
        }
        if (!"GET".equals(method) && "Pixel 8".equals(device)) draftWrites.incrementAndGet();
        org.json.JSONObject in = json != null ? new org.json.JSONObject(json) : new org.json.JSONObject();
        org.json.JSONObject d = cleanDraft(chatId, in);
        boolean empty = emptyDraft(d);
        if (empty) d = new org.json.JSONObject().put("chatId", chatId).put("text", "").put("mentions", new org.json.JSONArray()).put("replyTo", org.json.JSONObject.NULL)
          .put("comments", new org.json.JSONArray()).put("attachments", new org.json.JSONArray());
        d.put("empty", empty).put("updatedAt", at).put("deviceId", deviceId(device)).put("device", device);
        org.json.JSONObject old = serverDrafts.get(chatId);
        if (old != null && at < old.optLong("updatedAt")) return answer.put("draft", old).put("changed", false).toString();
        if (content(old).equals(content(d)) || (old == null && empty)) {
          if (old != null) old.put("updatedAt", at);
          return answer.put("draft", old != null ? old : d).put("changed", false).toString();
        }
        serverDrafts.put(chatId, d);
        made = d;
      }
    } catch (org.json.JSONException e) {
      return null;
    }
    EventListener l = dropDraftEvents ? null : listener;
    if (l != null && holdDraftEvents) {
      synchronized (heldDraftEvents) {
        heldDraftEvents.add(made);
      }
    } else if (l != null) {
      later(() -> l.onDraft(made));
    }
    try {
      return answer.put("draft", made).put("changed", true).toString();
    } catch (org.json.JSONException e) {
      return "{}";
    }
  }

  /** Tests: how many `drafts` snapshots this server has handed to the phone (one on each connect). */
  final java.util.concurrent.atomic.AtomicInteger draftSnapshots = new java.util.concurrent.atomic.AtomicInteger();

  /** Tests: the held `draft` events reach the phone now, in the order they were made. */
  void releaseDraftEvents () {
    holdDraftEvents = false;
    List<org.json.JSONObject> all;
    synchronized (heldDraftEvents) {
      all = new ArrayList<>(heldDraftEvents);
      heldDraftEvents.clear();
    }
    EventListener l = listener;
    if (l != null) later(() -> {
      for (org.json.JSONObject d : all) l.onDraft(d);
    });
  }

  /** Tests: the connect snapshot, as after a connection the test announced itself. */
  void draftSnapshotNow () {
    EventListener l = listener;
    if (l != null) later(() -> sendDraftSnapshot(l));
  }

  /** Tests: the server ends this sign-in (401 on the live stream). */
  void expireSignIn () {
    EventListener l = listener;
    if (l != null) later(l::onLoggedOut);
  }

  /** Tests: the held connect snapshot reaches the phone now. */
  void releaseDraftSnapshot () {
    holdDraftSnapshot = false;
    EventListener l;
    synchronized (this) {
      l = heldSnapshotFor;
      heldSnapshotFor = null;
    }
    if (l != null) later(() -> sendDraftSnapshot(l));
  }

  private void sendDraftSnapshot (EventListener l) {
    if (holdDraftSnapshot) {
      synchronized (this) {
        heldSnapshotFor = l;
      }
      return;
    }
    org.json.JSONArray all;
    synchronized (this) {
      all = new org.json.JSONArray(serverDrafts.values());
    }
    l.onDrafts(all);
    draftSnapshots.incrementAndGet();
  }

  /** Tests: another device sets a chat's draft (a gateway Draft's fields) as of [at] (0 = now). */
  void otherDeviceDraft (long chatId, org.json.JSONObject draft, long at) {
    try {
      draftRoute("PUT", chatId, draft.put("at", at > 0 ? at : System.currentTimeMillis()).toString(), at > 0 ? at : System.currentTimeMillis(), "MacBook");
    } catch (org.json.JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Tests: another device clears a chat's draft as of [at] (0 = now). */
  void otherDeviceClearsDraft (long chatId, long at) {
    draftRoute("DELETE", chatId, null, at > 0 ? at : System.currentTimeMillis(), "MacBook");
  }

  /** Tests: the chat's draft as the server has it (null when it never had one). */
  synchronized org.json.JSONObject serverDraft (long chatId) {
    return serverDrafts.get(chatId);
  }

  /** A text sent from the composer at [draftAt] clears the chat's draft as of then, as the gateway does. */
  private void clearDraftOnSend (long chatId, String text, long draftAt) {
    if (text == null || text.trim().isEmpty()) return;
    org.json.JSONObject old;
    synchronized (this) {
      old = serverDrafts.get(chatId);
    }
    if (old == null || old.optBoolean("empty")) return;
    long at = draftAt > 0 ? Math.min(draftAt, System.currentTimeMillis()) : System.currentTimeMillis();
    draftRoute("DELETE", chatId, null, at, "Pixel 8 (send)");
  }

  @Override
  public void sendText (long chatId, String clientId, String text, List<String> fileIds, long replyTo, String quote, String prompt, List<Mentions.Mention> mentions, long draftAt, Callback<SusModel.MessageInfo> callback) {
    // Only a send the server took clears the draft (one that failed changed nothing there).
    sendText(chatId, clientId, text, fileIds, replyTo, quote, prompt, mentions, (sent, error) -> {
      if (error == null) clearDraftOnSend(chatId, text, draftAt);
      callback.onResult(sent, error);
    });
  }

  /** Tests: the demo server whose live stream the engine listens to. */
  static FakeBackend live () {
    return current;
  }

  /** Tests: the live stream drops and comes back (the engine catches up, as after a network change). */
  void reconnect () {
    EventListener l = listener;
    if (l == null) return;
    later(() -> {
      l.onConnectionState(false);
      l.onConnectionState(true);
      sendDraftSnapshot(l);
    });
  }

  /** Tests: the pinned chats as the server has them, top first. */
  List<Long> serverPins () {
    return pinOrder();
  }

  /** Tests: another device pins or unpins a chat now (the gateway's events reach this phone). */
  void otherDevicePins (long chatId, boolean on) {
    pins("PUT", chatId, "{\"pinned\":" + on + "}");
  }

  /** Tests: another device stars a message or takes the star off now. */
  void otherDeviceStars (long chatId, long id, boolean on) {
    favourite(chatId, id, on, System.currentTimeMillis());
  }

  /** POST/DELETE .../messages/:id/favourite, as the gateway: {message, changed}; message and favourite events go out. */
  private String favourite (long chatId, long id, boolean on, long at) {
    SusModel.MessageInfo m = null;
    synchronized (this) {
      List<SusModel.MessageInfo> list = deletedChats.contains(chatId) ? null : messages.get(chatId);
      if (list != null) for (SusModel.MessageInfo x : list) if (x.id == id) m = x;
      if (m == null) return null;
    }
    Long last;
    synchronized (this) {
      last = changedAt.get("star:" + chatId + ":" + id);
      if (last == null || at >= last) changedAt.put("star:" + chatId + ":" + id, at);
    }
    boolean changed = (last == null || at >= last) && m.favourite != on;
    if (changed) {
      String title;
      synchronized (this) {
        m.favourite = on;
        if (on) favouriteAt.put(chatId + ":" + id, at / 1000L); else favouriteAt.remove(chatId + ":" + id);
        SusModel.ChatInfo chat = chats.get(chatId);
        title = chat != null ? chat.title : "";
      }
      EventListener l = listener;
      SusModel.MessageInfo sent = m.copy();
      String entry = null;
      if (on) {
        try {
          entry = new org.json.JSONObject().put("chatId", chatId).put("chatTitle", title).put("favouritedAt", at / 1000L).put("message", messageJson(sent)).toString();
        } catch (org.json.JSONException ignored) { }
      }
      String e = entry;
      if (l != null) later(() -> {
        l.onMessage(sent);
        l.onFavourite(chatId, id, on, e);
      });
    }
    try {
      return new org.json.JSONObject().put("message", messageJson(m)).put("changed", changed).toString();
    } catch (org.json.JSONException e) {
      return "{}";
    }
  }

  private DemoFolders demoFolders;

  /** The demo's folders (made once the chats exist). */
  synchronized DemoFolders folders () {
    if (demoFolders == null) demoFolders = new DemoFolders(this);
    return demoFolders;
  }

  synchronized long chatIdByTitle (String title) {
    for (SusModel.ChatInfo c : chats.values()) if (title.equals(c.title)) return c.id;
    return 0;
  }

  synchronized boolean hasChat (long id) {
    return chats.containsKey(id);
  }

  synchronized String chatTitle (long id) {
    SusModel.ChatInfo c = chats.get(id);
    return c != null ? c.title : "";
  }

  synchronized java.util.List<Long> chatIds () {
    return new java.util.ArrayList<>(chats.keySet());
  }

  private DemoOrganiser demoOrganiser;

  /** The demo's chat organiser (made once the chats exist). */
  synchronized DemoOrganiser organiser () {
    if (demoOrganiser == null) demoOrganiser = new DemoOrganiser(this);
    return demoOrganiser;
  }

  /** The chats the demo organiser is putting away (DemoOrganiser.held); none before it is made. */
  java.util.Set<Long> organiserHeld () {
    DemoOrganiser o;
    synchronized (this) {
      o = demoOrganiser;
    }
    return o != null ? o.held() : java.util.Collections.emptySet();
  }

  /** Sends the organiser event to the app, like the gateway's live stream. */
  void emitOrganiser (String json) {
    EventListener l = listener;
    if (l != null) later(() -> l.onOrganiser(json));
  }

  /** Sends the folders event to the app, like the gateway's live stream. */
  void emitFolders (String json) {
    EventListener l = listener;
    if (l != null) later(() -> l.onFolders(json));
  }

  /** GET /api/v1/favourites, as the gateway: newest star first, with the chat's title. */
  private synchronized String favourites () {
    List<Map.Entry<String, Long>> stars = new ArrayList<>(favouriteAt.entrySet());
    stars.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
    org.json.JSONArray out = new org.json.JSONArray();
    for (Map.Entry<String, Long> e : stars) {
      String[] k = e.getKey().split(":");
      long chatId = Long.parseLong(k[0]);
      long id = Long.parseLong(k[1]);
      SusModel.ChatInfo chat = chats.get(chatId);
      if (chat == null || deletedChats.contains(chatId)) continue;
      for (SusModel.MessageInfo m : messages.get(chatId)) {
        if (m.id != id) continue;
        try {
          out.put(new org.json.JSONObject().put("chatId", chatId).put("chatTitle", chat.title).put("favouritedAt", e.getValue()).put("message", messageJson(m)));
        } catch (org.json.JSONException ignored) { }
      }
    }
    try {
      return new org.json.JSONObject().put("favourites", out).toString();
    } catch (org.json.JSONException e) {
      return "{\"favourites\":[]}";
    }
  }

  private static org.json.JSONObject messageJson (SusModel.MessageInfo m) throws org.json.JSONException {
    return GatewayBackend.messageJson(m);
  }

  /** GET /api/v1/chats/:id/export, as the gateway: {filename, markdown}. */
  private synchronized String exportChat (long chatId) {
    SusModel.ChatInfo chat = chats.get(chatId);
    List<SusModel.MessageInfo> list = messages.get(chatId);
    if (chat == null || list == null) return null;
    StringBuilder md = new StringBuilder("# ").append(chat.title).append("\n\n");
    for (SusModel.MessageInfo m : list) md.append(m.fromBot ? "**Suslik:** " : "**Me:** ").append(m.text).append("\n\n");
    try {
      return new org.json.JSONObject().put("filename", chat.title + ".md").put("markdown", md.toString()).toString();
    } catch (org.json.JSONException e) {
      return null;
    }
  }

  private static String decode (String s) {
    try {
      return java.net.URLDecoder.decode(s, "UTF-8");
    } catch (Exception e) {
      return s;
    }
  }

  /** POST /api/v1/chats/:id/cards/:cardId/answer: the frozen card and the owner's answer, sent as message events too. */
  private void answerCard (long chatId, String cardId, String json, Callback<String> callback) {
    DemoCards.Result r;
    synchronized (this) {
      SusModel.ChatInfo chat = chats.get(chatId);
      List<SusModel.MessageInfo> list = messages.get(chatId);
      if (chat == null || list == null) {
        later(() -> callback.onResult(null, new SusException(404, "No such chat")));
        return;
      }
      r = DemoCards.answer(cardAnswers, chat, list, cardId, json);
    }
    if (r.status != 200) {
      SusException e = new SusException(r.status, r.status == 409 ? "Already answered" : "Not allowed");
      e.body = r.body;
      later(() -> callback.onResult(null, e));
      return;
    }
    later(() -> {
      EventListener l = listener;
      if (l != null && r.botMessage != null) {
        l.onMessage(r.botMessage);
        l.onMessage(r.ownerMessage);
      }
      callback.onResult(r.body, null);
    });
  }

  /** Demo @-mention picker (GET /api/v1/mentions): DemoMentions over the demo's people, meetings, chats and files. */
  private synchronized String mentions (String path) {
    List<SusModel.ChatInfo> live = new ArrayList<>();
    for (SusModel.ChatInfo c : chats.values()) if (!deletedChats.contains(c.id)) live.add(c);
    return DemoMentions.answer(path, live);
  }

  /**
   * Demo universal search (GET /api/v1/find): the demo's chats, messages, folders, files and inbox with DemoFind's people,
   * meetings, notes and actions, searched and grouped as the gateway does (core/DemoFind).
   */
  private String find (String path) {
    String q = "", types = "", cursor = null;
    int limit = 0;
    for (String kv : path.substring(path.indexOf('?') + 1).split("&")) {
      try {
        int eq = kv.indexOf('=');
        if (eq < 0) continue;
        String k = kv.substring(0, eq), v = java.net.URLDecoder.decode(kv.substring(eq + 1), "UTF-8");
        if ("q".equals(k)) q = v.trim();
        else if ("types".equals(k)) types = v;
        else if ("cursor".equals(k)) cursor = v;
        else if ("limit".equals(k)) limit = Integer.parseInt(v);
      } catch (Exception ignored) { }
    }
    return DemoFind.answer(findDocs(), q, types, limit, cursor, null);
  }

  /** Everything the demo can find. */
  private List<DemoFind.Doc> findDocs () {
    long now = System.currentTimeMillis() / 1000;
    List<DemoFind.Doc> docs = new ArrayList<>();
    java.util.Map<Long, String> folderOf = new java.util.HashMap<>();
    try {
      org.json.JSONArray fs = new org.json.JSONObject(folders().view()).optJSONArray("folders");
      for (int i = 0; fs != null && i < fs.length(); i++) {
        org.json.JSONObject f = fs.getJSONObject(i);
        org.json.JSONArray ids = f.optJSONArray("chatIds");
        int n = ids != null ? ids.length() : 0;
        for (int k = 0; k < n; k++) if (!folderOf.containsKey(ids.optLong(k))) folderOf.put(ids.optLong(k), f.optString("title"));
        docs.add(new DemoFind.Doc(Find.FOLDER, "folder:" + f.optInt("id"), f.optString("title"), n == 1 ? "1 chat" : n + " chats", "", "suslik://folder/" + f.optInt("id"), 0)
          .put("emoji", f.optString("emoji")).put("folderId", f.optInt("id")));
      }
    } catch (org.json.JSONException ignored) { }
    synchronized (this) {
      for (SusModel.ChatInfo c : chats.values()) {
        if (deletedChats.contains(c.id)) continue;
        DemoFind.Doc d = new DemoFind.Doc(Find.CHAT, "chat:" + c.id, c.title, null, "", "suslik://chat/" + c.id, c.lastMessage != null ? c.lastMessage.date : 0).put("chatId", c.id);
        d.folder = folderOf.get(c.id);
        docs.add(d);
        List<SusModel.MessageInfo> list = messages.get(c.id);
        if (list == null) continue;
        for (SusModel.MessageInfo m : list) {
          DemoFind.Doc md = new DemoFind.Doc(Find.MESSAGE, "message:" + c.id + ":" + m.id, c.title, m.fromBot ? "Suslik" : "You", m.text.replaceAll("(?m)^#+\\s*|[*`]+", "").replace('\n', ' '), // plain text, as the gateway indexes it
            "suslik://chat/" + c.id + "?message=" + m.id, m.date).put("chatId", c.id).put("messageId", m.id);
          md.folder = d.folder;
          md.hasFile = !m.attachments.isEmpty();
          docs.add(md);
          for (SusModel.AttachmentInfo a : m.attachments) {
            DemoFind.Doc fd = new DemoFind.Doc(Find.FILE, "file:" + a.fileId + ":" + c.id + ":" + m.id, a.name, a.mimeType, DemoFiles.text(a.fileId), "suslik://file/" + a.fileId, m.date)
              .put("chatId", c.id).put("fileId", a.fileId).put("mime", a.mimeType).put("size", a.size);
            fd.folder = d.folder;
            fd.hasFile = true;
            docs.add(fd);
          }
        }
      }
    }
    try {
      org.json.JSONArray items = new org.json.JSONObject(demoInbox(java.util.Collections.emptySet())).optJSONArray("items");
      for (int i = 0; items != null && i < items.length(); i++) {
        org.json.JSONObject o = items.getJSONObject(i);
        docs.add(new DemoFind.Doc(Find.INBOX, "inbox:" + o.optString("id"), o.optString("title"), null, o.optString("body"), "suslik://inbox/" + o.optString("id"), o.optLong("createdAt")));
      }
    } catch (org.json.JSONException ignored) { }
    docs.addAll(DemoFind.fixtures(now));
    return docs;
  }

  /** Gateway message search over the demo chats: {messages: [...]}, newest first. */
  private synchronized String search (String path) {
    String q = "";
    long only = 0;
    for (String kv : path.substring(path.indexOf('?') + 1).split("&")) {
      try {
        if (kv.startsWith("q=")) q = java.net.URLDecoder.decode(kv.substring(2), "UTF-8").trim().toLowerCase(java.util.Locale.ROOT);
        if (kv.startsWith("chatId=")) only = Long.parseLong(kv.substring(7));
      } catch (Exception ignored) { }
    }
    org.json.JSONArray out = new org.json.JSONArray();
    if (!q.isEmpty()) {
      for (List<SusModel.MessageInfo> list : messages.values()) {
        for (int i = list.size() - 1; i >= 0; i--) {
          SusModel.MessageInfo m = list.get(i);
          if ((only == 0 || m.chatId == only) && m.text.toLowerCase(java.util.Locale.ROOT).contains(q)) {
            try {
              out.put(new org.json.JSONObject().put("id", m.id).put("chatId", m.chatId).put("role", m.fromBot ? "assistant" : "user")
                .put("text", m.text).put("date", m.date));
            } catch (org.json.JSONException ignored) { }
          }
        }
      }
    }
    try {
      return new org.json.JSONObject().put("messages", out).toString();
    } catch (org.json.JSONException e) {
      return "{\"messages\":[]}";
    }
  }

  /** What was read or answered in this demo session ("id"), and dismissed ("id:dismiss"). */
  private final java.util.Set<String> inboxHandled = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

  /** The inbox (design 12). Kind, title, body, age in seconds, read, buttons ("id=Label;…"). */
  private static String demoInbox (java.util.Set<String> handled) {
    long now = System.currentTimeMillis() / 1000;
    String[][] rows = {
      {"meeting", "Summary ready: Meeting 2", "Summary 2. Tap to open the meeting.", "600", "0"},
      {"reminder", "Reminder 1", "Due today. Want me to draft the email?", "7200", "0"},
      {"brief", "Morning brief", "Three meetings today. Cloudnest invoice is due. Owen replied about the intro.", "18000", "0"},
      {"email", "Owen replied to your email", "He can intro you to the design team next week. Open the thread?", "90000", "1"},
      {"security", "Neo4j has a security update", "Server is fine, the update waits for your OK.", "180000", "1"},
      {"backup", "Backup finished", "Restored and verified 173,285 entities.", "190000", "1"},
      {"birthday", "Celeste's birthday is on Monday", "Last year you sent flowers. Same again?", "270000", "1"},
      {"email", "Send this to the hotel?", "“We arrive on Tuesday around 10:30. Could we leave our bags at the desk?”", "120", "0", "approve=Approve;edit=Edit"},
    };
    StringBuilder b = new StringBuilder("{\"items\":[");
    for (int i = 0; i < rows.length; i++) {
      String[] r = rows[i];
      if (handled.contains("demo" + i + ":dismiss")) continue;
      StringBuilder actions = new StringBuilder();
      if (r.length > 5) for (String a : r[5].split(";")) {
        if (actions.length() > 0) actions.append(',');
        actions.append("{\"id\":\"").append(a, 0, a.indexOf('=')).append("\",\"label\":\"").append(a.substring(a.indexOf('=') + 1)).append("\"}");
      }
      if (b.charAt(b.length() - 1) != '[') b.append(',');
      b.append("{\"id\":\"demo").append(i).append("\",\"kind\":\"").append(r[0]).append("\",\"title\":\"").append(r[1])
        .append("\",\"body\":\"").append(r[2]).append("\",\"priority\":\"normal\",\"actions\":[").append(actions).append("],\"createdAt\":")
        .append(now - Long.parseLong(r[3])).append(",\"read\":").append("1".equals(r[4]) || handled.contains("demo" + i)).append('}');
    }
    return b.append("]}").toString();
  }

  @Override
  public void postJson (String path, String json, Callback<String> callback) {
    if (unreachable(callback)) return;
    later(() -> callback.onResult(null, new SusException(400, "Passkeys need a real server")));
  }

  @Override
  public void passkeyLogin (String requestId, String responseJson, String deviceName, Callback<SusModel.Session> callback) {
    later(() -> callback.onResult(null, new SusException(400, "Passkeys need a real server")));
  }

  /** Uploaded files by id: what the gateway's files table holds (no path on the phone). Shared with {@link #resumed()}. */
  private final java.util.Map<String, SusModel.AttachmentInfo> uploads;

  /** The demo bot names every file of the turn, as the real bot does. */
  private static String filesAnswer (SusModel.MessageInfo m) {
    if (m.attachments.size() == 1) return "Получил файл: " + m.attachments.get(0).name;
    StringBuilder b = new StringBuilder("Получил файлы (" + m.attachments.size() + "):");
    for (SusModel.AttachmentInfo a : m.attachments) b.append("\n- ").append(a.name);
    return b.toString();
  }

  /** Demo only (suslik://settings/demo-attach-limit): the upload limit, to see the error without a 4 GB file. */
  public static void demoUploadLimit (long bytes) {
    SusFiles.maxUploadBytes = bytes;
  }

  /** Where the demo "server" keeps its files (the gateway's disk). */
  static java.io.File serverDir () {
    java.io.File dir = new java.io.File(System.getProperty("java.io.tmpdir"), "suslik-demo-server");
    dir.mkdirs();
    return dir;
  }

  private static SusModel.AttachmentInfo stored (String fileId, java.io.File file, SusModel.AttachmentInfo meta) throws java.io.IOException {
    java.io.File copy = new java.io.File(serverDir(), fileId);
    java.nio.file.Files.copy(file.toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    // Like the gateway's fileJson: id, name, type, size, dimensions; never where the phone had it.
    SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
    a.fileId = fileId;
    a.name = meta.name;
    a.mimeType = meta.mimeType;
    a.size = copy.length();
    a.width = meta.width;
    a.height = meta.height;
    a.duration = meta.duration;
    return a;
  }

  @Override
  public void upload (java.io.File file, SusModel.AttachmentInfo meta, Progress progress, Callback<SusModel.AttachmentInfo> callback) {
    if (unreachable(callback)) return;
    final SusModel.AttachmentInfo a;
    synchronized (this) {
      try {
        a = stored("demo-" + java.util.UUID.randomUUID().toString().substring(0, 8), file, meta);
      } catch (java.io.IOException e) {
        later(() -> callback.onResult(null, new SusException(0, "Upload failed: " + e.getMessage())));
        return;
      }
      uploads.put(a.fileId, a);
    }
    // In steps, so the bubble's upload progress is visible.
    long step = demoUploadStepMs > 0 ? demoUploadStepMs : latencyMs;
    for (int i = 1; i <= 4; i++) {
      final long done = a.size * i / 4;
      timer.schedule(() -> progress.onProgress(done, a.size), step * i, TimeUnit.MILLISECONDS);
    }
    timer.schedule(() -> ok(callback, a), step * 5, TimeUnit.MILLISECONDS);
  }

  @Override
  public void fetch (String path, java.io.File dest, Callback<java.io.File> callback) {
    if (unreachable(callback)) return;
    Object icon = DemoDrawings.icon(path);
    Object got = icon != null ? icon : DemoWorkspace.file(path);
    later(() -> {
      if (!(got instanceof byte[])) {
        callback.onResult(null, got instanceof SusException ? (SusException) got : new SusException(404, "Not found"));
        return;
      }
      dest.getParentFile().mkdirs();
      try (java.io.FileOutputStream out = new java.io.FileOutputStream(dest)) {
        out.write((byte[]) got);
        callback.onResult(dest, null);
      } catch (java.io.IOException e) {
        callback.onResult(null, new SusException(500, e.getMessage()));
      }
    });
  }

  @Override
  public void download (String fileId, java.io.File dest, Progress progress, Callback<java.io.File> callback) {
    if (unreachable(callback)) return;
    if (DEMO_PHOTO_ID.equals(fileId)) {
      later(() -> {
        dest.getParentFile().mkdirs();
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(dest)) {
          out.write(demoPhoto());
          callback.onResult(dest, null);
        } catch (java.io.IOException e) {
          callback.onResult(null, new SusException(500, e.getMessage()));
        }
      });
      return;
    }
    byte[] demo = DemoFiles.bytes(fileId);
    if (demo != null) {
      later(() -> {
        dest.getParentFile().mkdirs();
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(dest)) {
          out.write(demo);
          callback.onResult(dest, null);
        } catch (java.io.IOException e) {
          callback.onResult(null, new SusException(500, e.getMessage()));
        }
      });
      return;
    }
    java.io.File src = new java.io.File(serverDir(), fileId);
    if (!src.isFile()) {
      later(() -> callback.onResult(null, new SusException(404, "File not found")));
      return;
    }
    demoDownloads.incrementAndGet();
    later(() -> {
      try {
        dest.getParentFile().mkdirs();
        java.io.File part = new java.io.File(dest.getPath() + ".part");
        java.nio.file.Files.copy(src.toPath(), part.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        progress.onProgress(src.length(), src.length());
        if (!part.renameTo(dest)) throw new java.io.IOException("rename");
        ok(callback, dest);
      } catch (java.io.IOException e) {
        callback.onResult(null, new SusException(0, "Download failed: " + e.getMessage()));
      }
    });
  }

  /** Demo only (suslik://settings/demo-photo): time per quarter of an upload, so its progress can be captured. */
  public static volatile long demoUploadStepMs;

  /** Files served by {@link #download} in this process (demo and tests). */
  public static final java.util.concurrent.atomic.AtomicInteger demoDownloads = new java.util.concurrent.atomic.AtomicInteger();

  public static final String SCRIPTS_TITLE = "שלום مرحبا 你好 🦫";

  /**
   * Demo only (suslik://settings/demo-scripts): a chat in scripts the app's own font has no letters for, so that they come
   * from the phone's fonts: Hebrew and Arabic (right to left), Chinese and emoji, in a title, a list row and both bubbles.
   */
  public static boolean demoScripts () {
    FakeBackend b = current;
    EventListener l = b != null ? b.listener : null;
    if (l == null) return false;
    SusModel.ChatInfo chat = null;
    synchronized (b) {
      for (SusModel.ChatInfo c : b.chats.values()) if (c.title.equals(SCRIPTS_TITLE)) return true;
      long now = System.currentTimeMillis() / 1000L;
      chat = b.addChat(SCRIPTS_TITLE, now,
        "متى يبدأ الاجتماع غدًا؟ 你好，明天几点开会？",
        "**الاجتماع** يبدأ في الساعة 10:00 صباحًا.\n\nהפגישה מתחילה ב־10:00 בבוקר, **בחדר הגדול**.\n\n会议明天上午十点开始，**请准时**。\n\n👩🏽‍💻 🇫🇷 🎉 ❤️ Mixed: שלום, 你好, مرحبا.");
    }
    List<SusModel.MessageInfo> list = b.messages.get(chat.id);
    list.get(1).card = DemoCards.shortOptions();
    l.onChatUpdated(chat);
    for (SusModel.MessageInfo m : list) l.onMessage(m);
    return true;
  }

  /**
   * Demo only (suslik://settings/demo-photo…): the bot sends [file] as a photo in the chat with [title] (a received
   * photo: the phone has to download it).
   */
  public static boolean demoBotPhoto (String title, java.io.File file, int width, int height) {
    FakeBackend b = current;
    EventListener l = b != null ? b.listener : null;
    if (l == null) return false;
    SusModel.MessageInfo m;
    synchronized (b) {
      SusModel.ChatInfo chat = null;
      for (SusModel.ChatInfo c : b.chats.values()) if (c.title.equals(title)) chat = c;
      if (chat == null) return false;
      SusModel.AttachmentInfo meta = new SusModel.AttachmentInfo();
      meta.name = file.getName();
      meta.mimeType = "image/jpeg";
      meta.width = width;
      meta.height = height;
      try {
        meta = stored("demo-bot-" + java.util.UUID.randomUUID().toString().substring(0, 8), file, meta);
      } catch (java.io.IOException e) {
        return false;
      }
      b.uploads.put(meta.fileId, meta);
      List<SusModel.MessageInfo> list = b.messages.get(chat.id);
      long now = System.currentTimeMillis() / 1000L;
      m = new SusModel.MessageInfo(list.size() + 1, chat.id, true, "", now);
      m.attachments.add(meta);
      list.add(m);
      chat.lastMessage = m;
      chat.updatedAt = now;
    }
    l.onMessage(m);
    return true;
  }

  /**
   * Demo only (suslik://settings/demo-late-file): the bot answers in the chat with [title], and [delayMs] later the
   * same message gets [file] attached, as the gateway does when OpenClaw's transcript row with the file lands after
   * the streamed text (owner: "I see no file on the interface to download").
   */
  public static boolean demoBotLateFile (String title, java.io.File file, String text, long delayMs) {
    FakeBackend b = current;
    EventListener l = b != null ? b.listener : null;
    if (l == null) return false;
    final SusModel.MessageInfo first;
    final List<SusModel.MessageInfo> list;
    synchronized (b) {
      SusModel.ChatInfo chat = null;
      for (SusModel.ChatInfo c : b.chats.values()) if (c.title.equals(title)) chat = c;
      if (chat == null) return false;
      list = b.messages.get(chat.id);
      long now = System.currentTimeMillis() / 1000L;
      first = new SusModel.MessageInfo(list.size() + 1, chat.id, true, text, now);
      list.add(first);
      chat.lastMessage = first;
      chat.updatedAt = now;
    }
    l.onMessage(first);
    new Thread(() -> {
      try {
        Thread.sleep(delayMs);
      } catch (InterruptedException e) {
        return;
      }
      SusModel.MessageInfo next;
      synchronized (b) {
        SusModel.AttachmentInfo meta = new SusModel.AttachmentInfo();
        meta.name = file.getName();
        meta.mimeType = "application/pdf";
        try {
          meta = stored("demo-late-" + java.util.UUID.randomUUID().toString().substring(0, 8), file, meta);
        } catch (java.io.IOException e) {
          return;
        }
        b.uploads.put(meta.fileId, meta);
        next = new SusModel.MessageInfo(first.id, first.chatId, true, text, first.date);
        next.attachments.add(meta);
        list.set(list.indexOf(first), next);
      }
      l.onMessage(next);
    }, "demo-late-file").start();
    return true;
  }

  static final String DEMO_PHOTO_ID = "demo-varmond-terrace";
  static final int DEMO_PHOTO_W = 960, DEMO_PHOTO_H = 640;
  private static byte[] demoPhotoBytes;

  /** A dusk sky over roofs, drawn as a PNG (no image libraries in this module): the demo's one photo. */
  static synchronized byte[] demoPhoto () {
    if (demoPhotoBytes != null) return demoPhotoBytes;
    int w = DEMO_PHOTO_W, h = DEMO_PHOTO_H;
    java.io.ByteArrayOutputStream raw = new java.io.ByteArrayOutputStream(h * (w * 3 + 1));
    java.util.Random rnd = new java.util.Random(28);
    int[] roof = new int[w];
    int y0 = h * 2 / 3;
    for (int x = 0, top = y0; x < w; x++) {
      if (x % 37 == 0) top = y0 - rnd.nextInt(h / 6);
      roof[x] = top;
    }
    for (int y = 0; y < h; y++) {
      raw.write(0);
      float t = y / (float) h;
      for (int x = 0; x < w; x++) {
        int r, g, b;
        if (y >= roof[x]) {
          float k = (y - roof[x]) / (float) (h - roof[x] + 1);
          r = (int) (120 - 60 * k); g = (int) (62 - 30 * k); b = (int) (58 - 20 * k);
          int wy = y - roof[x] - 14;
          if (wy >= 0 && x % 22 >= 6 && x % 22 < 15 && wy % 30 < 13 && ((x / 22) * 7 + (wy / 30) * 3) % 5 == 0) { r = 255; g = 205; b = 120; } // lit windows
        } else {
          r = (int) (40 + 215 * t); g = (int) (60 + 110 * t); b = (int) (140 + 40 * t);
          float dx = (x - w * .7f) / w, dy = (y - y0) / (float) h; // the sun setting behind the roofs
          float sun = Math.max(0f, 1f - (dx * dx + dy * dy) * 18f);
          r = Math.min(255, (int) (r + 120 * sun)); g = Math.min(255, (int) (g + 80 * sun)); b = Math.min(255, (int) (b + 10 * sun));
        }
        int d = rnd.nextInt(3) - 1; // dither
        raw.write(Math.max(0, Math.min(255, r + d))); raw.write(Math.max(0, Math.min(255, g + d))); raw.write(Math.max(0, Math.min(255, b + d)));
      }
    }
    java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
    try {
      png.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
      java.nio.ByteBuffer ihdr = java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
      pngChunk(png, "IHDR", ihdr.array());
      java.io.ByteArrayOutputStream z = new java.io.ByteArrayOutputStream();
      try (java.util.zip.DeflaterOutputStream d = new java.util.zip.DeflaterOutputStream(z)) { d.write(raw.toByteArray()); }
      pngChunk(png, "IDAT", z.toByteArray());
      pngChunk(png, "IEND", new byte[0]);
    } catch (java.io.IOException e) {
      throw new RuntimeException(e);
    }
    return demoPhotoBytes = png.toByteArray();
  }

  private static void pngChunk (java.io.ByteArrayOutputStream out, String type, byte[] data) throws java.io.IOException {
    java.nio.ByteBuffer len = java.nio.ByteBuffer.allocate(4).putInt(data.length);
    out.write(len.array());
    byte[] t = type.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    out.write(t);
    out.write(data);
    java.util.zip.CRC32 crc = new java.util.zip.CRC32();
    crc.update(t);
    crc.update(data);
    out.write(java.nio.ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
  }

  private void streamReply (SusModel.ChatInfo chat, String full) {
    streamReply(chat, full, null);
  }

  private interface ReplyDone {
    void done (long messageId);
  }

  private void streamReply (SusModel.ChatInfo chat, String full, ReplyDone onDone) {
    final long id;
    synchronized (this) {
      id = messages.get(chat.id).size() + 1;
    }
    String[] words = full.split(" ");
    for (int i = 1; i <= words.length; i++) {
      final int n = i;
      timer.schedule(() -> {
        SusModel.MessageInfo m = new SusModel.MessageInfo(id, chat.id, true, String.join(" ", java.util.Arrays.copyOf(words, n)), System.currentTimeMillis() / 1000L);
        m.streaming = n < words.length;
        synchronized (FakeBackend.this) {
          List<SusModel.MessageInfo> list = messages.get(chat.id);
          if (list.size() < id) list.add(m); else list.set((int) id - 1, m);
          chat.lastMessage = m;
          chat.lastReadId = id;
        }
        EventListener l = listener;
        if (l != null && !paused) {
          if (n == 1) l.onTyping(chat.id, true);
          l.onMessage(m);
          if (!m.streaming) l.onTyping(chat.id, false);
        }
        if (!m.streaming) keep(m);
        if (!m.streaming && onDone != null) onDone.done(id);
      }, (onDone != null ? 0L : demoReplyDelayMs) + 120L * i, TimeUnit.MILLISECONDS);
    }
  }

  /** A chat started in a folder goes into it, as on the gateway (feature: chats.tidy.hint). */
  @Override
  public void createChat (String title, int folderId, Callback<SusModel.ChatInfo> callback) {
    createChat(title, (chat, error) -> {
      if (chat != null && folderId > 0) folders().addChat(folderId, chat.id, true);
      callback.onResult(chat, error);
    });
  }

  @Override
  public synchronized void createChat (String title, Callback<SusModel.ChatInfo> callback) {
    if (unreachable(callback)) return;
    SusModel.ChatInfo chat = new SusModel.ChatInfo(nextChatId++, title == null || title.trim().isEmpty() ? "New chat" : title.trim(), System.currentTimeMillis() / 1000L);
    chat.sessionKey = "demo:" + chat.id;
    chats.put(chat.id, chat);
    messages.put(chat.id, new ArrayList<>());
    SusModel.ChatInfo result = copy(chat);
    later(() -> ok(callback, result));
  }

  @Override
  public synchronized void updateChat (long chatId, String title, Boolean archived, Boolean pinned, Callback<SusModel.ChatInfo> callback) {
    if (unreachable(callback)) return;
    SusModel.ChatInfo chat = chats.get(chatId);
    if (chat == null) {
      later(() -> callback.onResult(null, new SusException(404, "Chat not found")));
      return;
    }
    if (title != null) chat.title = title.trim();
    if (archived != null) chat.archived = archived;
    if (pinned != null && pinned != chat.pinned) {
      chat.pinned = pinned;
      chat.pinOrder = pinned ? pinOrder().indexOf(chatId) + 1 : 0;
    }
    saveMenuState();
    SusModel.ChatInfo result = copy(chat);
    later(() -> ok(callback, result));
  }

  @Override
  public synchronized void updateChatFlags (long chatId, Boolean muted, Boolean markedUnread, Callback<SusModel.ChatInfo> callback) {
    if (unreachable(callback)) return;
    SusModel.ChatInfo chat = chats.get(chatId);
    if (chat == null) {
      later(() -> callback.onResult(null, new SusException(404, "Chat not found")));
      return;
    }
    if (muted != null) chat.muted = muted;
    if (markedUnread != null) chat.markedUnread = markedUnread;
    saveMenuState();
    SusModel.ChatInfo result = copy(chat);
    later(() -> ok(callback, result));
  }

  /** As the gateway: the main chat refuses, a new picture arrives a moment later as a chat update. */
  @Override
  public synchronized void chatAvatar (long chatId, boolean picture, Callback<SusModel.ChatInfo> callback) {
    if (unreachable(callback)) return;
    SusModel.ChatInfo chat = chats.get(chatId);
    if (chat == null || chat.sessionKey.endsWith(":main")) {
      later(() -> callback.onResult(null, chat == null ? new SusException(404, "Chat not found") : new SusException(409, "The main chat has a fixed avatar")));
      return;
    }
    if (!picture) {
      chat.avatarFileId = "";
      chat.avatarVersion++;
      saveMenuState();
    }
    SusModel.ChatInfo result = copy(chat);
    later(() -> ok(callback, result));
    if (picture) timer.schedule(() -> drawDemoAvatar(chatId), latencyMs + 800, TimeUnit.MILLISECONDS);
  }

  private void drawDemoAvatar (long chatId) {
    SusModel.ChatInfo updated;
    synchronized (this) {
      SusModel.ChatInfo chat = chats.get(chatId);
      if (chat == null) return;
      chat.avatarVersion++;
      String fileId = "demo-avatar-" + chatId + "-" + chat.avatarVersion;
      try {
        java.nio.file.Files.write(new java.io.File(serverDir(), fileId).toPath(), demoAvatar(chat.avatarVersion));
      } catch (java.io.IOException e) {
        return;
      }
      chat.avatarFileId = fileId;
      saveMenuState();
      updated = copy(chat);
    }
    EventListener l = listener;
    if (l != null) l.onChatUpdated(updated);
  }

  /** A square of one colour per version, so a new picture is visibly another one. */
  static byte[] demoAvatar (int version) {
    int size = 128;
    int[][] colours = {{219, 68, 85}, {46, 134, 171}, {88, 129, 87}, {224, 159, 62}, {123, 75, 148}};
    int[] c = colours[Math.floorMod(version, colours.length)];
    byte[] raw = new byte[size * (size * 3 + 1)];
    for (int y = 0, at = 0; y < size; y++) {
      raw[at++] = 0;
      for (int x = 0; x < size; x++) {
        int shade = (x + y) * 40 / (2 * size);
        for (int k = 0; k < 3; k++) raw[at++] = (byte) Math.min(255, c[k] + shade);
      }
    }
    java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
    try {
      png.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
      pngChunk(png, "IHDR", java.nio.ByteBuffer.allocate(13).putInt(size).putInt(size).put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0).array());
      java.io.ByteArrayOutputStream z = new java.io.ByteArrayOutputStream();
      try (java.util.zip.DeflaterOutputStream d = new java.util.zip.DeflaterOutputStream(z)) { d.write(raw); }
      pngChunk(png, "IDAT", z.toByteArray());
      pngChunk(png, "IEND", new byte[0]);
    } catch (java.io.IOException e) {
      throw new RuntimeException(e);
    }
    return png.toByteArray();
  }

  /** Tests: the chat deleted on another device while this phone was offline (no event reaches it). */
  synchronized void deleteChatOnServer (long chatId) {
    chats.remove(chatId);
    messages.remove(chatId);
    deletedChats.add(chatId);
  }

  @Override
  public synchronized void deleteChat (long chatId, Callback<Void> callback) {
    if (unreachable(callback)) return;
    chats.remove(chatId);
    messages.remove(chatId);
    deletedChats.add(chatId);
    saveMenuState();
    later(() -> ok(callback, null));
  }

  // The sent-photo check (smoke page sent-photo, suslik://settings/demo-sent-photo-chat): the demo "server" keeps the
  // messages sent and answered after the sample data across an app restart, as the gateway does, so a restarted app
  // finds its sent photo on the server and not only in its own store. Off unless that check turned it on.

  private static volatile java.io.File keptFile;
  /** Messages added since the sample data, by "chatId:id", in the order they came. */
  private final Map<String, SusModel.MessageInfo> kept = new LinkedHashMap<>();

  /** Where the kept messages go on this device (the app's files directory). */
  public static void setKeptFile (java.io.File file) {
    keptFile = file;
  }

  /** The demo search's Cyrillic⇄Latin spelling match: Unicode's transliterations to Latin, as the app has them. */
  public static void setTransliterators (java.util.List<? extends java.util.function.UnaryOperator<String>> latin) {
    DemoFind.transliterators = new java.util.ArrayList<>(latin);
  }

  /** Demo only: from now on the demo server keeps new messages across restarts (until the app data is cleared). */
  public static void keepMessages () {
    java.io.File f = keptFile;
    if (f == null || f.isFile()) return;
    try {
      java.nio.file.Files.write(f.toPath(), "[]".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    } catch (java.io.IOException ignored) { }
  }

  private synchronized void keep (SusModel.MessageInfo m) {
    java.io.File f = keptFile;
    if (f == null || !f.isFile()) return;
    kept.put(m.chatId + ":" + m.id, m);
    try {
      org.json.JSONArray all = new org.json.JSONArray();
      for (SusModel.MessageInfo k : kept.values()) {
        org.json.JSONObject j = new org.json.JSONObject().put("id", k.id).put("chatId", k.chatId).put("role", k.fromBot ? "assistant" : "user")
          .put("text", k.text == null ? "" : k.text).put("date", k.date);
        if (k.clientId != null) j.put("clientId", k.clientId);
        org.json.JSONArray atts = new org.json.JSONArray();
        for (SusModel.AttachmentInfo a : k.attachments) {
          atts.put(new org.json.JSONObject().put("fileId", a.fileId).put("name", a.name).put("mimeType", a.mimeType).put("size", a.size)
            .put("width", a.width).put("height", a.height).put("duration", a.duration));
        }
        j.put("attachments", atts);
        all.put(j);
      }
      java.nio.file.Files.write(f.toPath(), all.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    } catch (java.io.IOException | org.json.JSONException ignored) { }
  }

  private void loadKept () {
    java.io.File f = keptFile;
    if (f == null || !f.isFile()) return;
    try {
      org.json.JSONArray all = new org.json.JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8));
      for (int i = 0; i < all.length(); i++) {
        SusModel.MessageInfo m = GatewayBackend.parseMessage(all.getJSONObject(i));
        List<SusModel.MessageInfo> list = messages.get(m.chatId);
        SusModel.ChatInfo chat = chats.get(m.chatId);
        if (list == null || chat == null) continue;
        // Ids are list positions here: the same sample data comes first every time.
        if (list.size() >= m.id) list.set((int) m.id - 1, m);
        else if (list.size() == m.id - 1) list.add(m);
        else continue;
        kept.put(m.chatId + ":" + m.id, m);
        chat.lastMessage = list.get(list.size() - 1);
        chat.lastReadId = chat.lastMessage.id;
        chat.updatedAt = Math.max(chat.updatedAt, m.date);
      }
    } catch (java.io.IOException | org.json.JSONException ignored) { }
  }

  // The menu checks (smoke page "menus"): the demo "server" keeps what the menus change across an app restart, as the
  // gateway does. Off unless a check turned it on: every other capture starts from the sample data.

  private static volatile java.io.File menuStateFile;
  private final java.util.Set<Long> deletedChats = new java.util.HashSet<>();

  /** Where the state goes on this device (the app's files directory). */
  public static void setMenuStateFile (java.io.File file) {
    menuStateFile = file;
  }

  /** Demo only: starts over from the sample data and keeps menu changes from now on. Takes effect with the next engine. */
  public static synchronized void resetMenuState () {
    lastServer = null;
    menuGeneration++; // a demo server from before the reset no longer writes (it overwrote the fresh state now and then)
    menuStateActive = true;
    java.io.File f = menuStateFile;
    if (f == null) return;
    try {
      java.nio.file.Files.write(f.toPath(), "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    } catch (java.io.IOException ignored) { }
  }

  /** Demo only: the gateway's bot goes away or comes back, as the live stream's "status" event says it. */
  public static void demoBot (boolean connected) {
    SusEngine.setBotConnected(connected);
  }

  /** Visual QA: fixes of data problems fail as with no network (queued on the phone, sent when back). */
  static volatile boolean peopleUnreachable;

  public static void demoPeopleReachable (boolean reachable) {
    peopleUnreachable = !reachable;
  }

  /** Whether a menu check is running (the demo keeps state; the chat rows describe themselves for the UI dump). */
  public static boolean menuStateOn () {
    return menuStateActive;
  }

  private static volatile boolean menuStateActive;

  /** Demo only: back to the sample data with nothing kept (the other captures). Takes effect with the next engine. */
  public static synchronized void stopMenuState () {
    lastServer = null;
    menuStateActive = false;
    java.io.File f = menuStateFile;
    if (f != null) f.delete();
  }

  private static volatile int menuGeneration;
  private final int ownGeneration = menuGeneration;

  private synchronized void saveMenuState () {
    java.io.File f = menuStateFile;
    if (f == null || !f.isFile() || ownGeneration != menuGeneration) return;
    try {
      org.json.JSONObject all = new org.json.JSONObject();
      org.json.JSONArray gone = new org.json.JSONArray();
      for (long id : deletedChats) gone.put(id);
      all.put("deleted", gone);
      org.json.JSONObject state = new org.json.JSONObject();
      for (SusModel.ChatInfo c : chats.values()) {
        state.put(Long.toString(c.id), new org.json.JSONObject()
          .put("title", c.title).put("archived", c.archived).put("pinned", c.pinned)
          .put("muted", c.muted).put("markedUnread", c.markedUnread)
          .put("lastReadId", c.lastReadId).put("unreadCount", c.unreadCount)
          .put("avatarFileId", c.avatarFileId).put("avatarVersion", c.avatarVersion));
      }
      all.put("chats", state);
      java.nio.file.Files.write(f.toPath(), all.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    } catch (java.io.IOException | org.json.JSONException ignored) { }
  }

  private void loadMenuState () {
    java.io.File f = menuStateFile;
    menuStateActive = f != null && f.isFile();
    if (!menuStateActive) return;
    try {
      org.json.JSONObject all = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8));
      org.json.JSONArray gone = all.optJSONArray("deleted");
      if (gone != null) for (int i = 0; i < gone.length(); i++) {
        long id = gone.getLong(i);
        deletedChats.add(id);
        chats.remove(id);
        messages.remove(id);
      }
      org.json.JSONObject state = all.optJSONObject("chats");
      if (state == null) return;
      for (SusModel.ChatInfo c : chats.values()) {
        org.json.JSONObject s = state.optJSONObject(Long.toString(c.id));
        if (s == null) continue;
        c.title = s.optString("title", c.title);
        c.archived = s.optBoolean("archived");
        c.pinned = s.optBoolean("pinned");
        c.muted = s.optBoolean("muted");
        c.markedUnread = s.optBoolean("markedUnread");
        c.lastReadId = s.optLong("lastReadId", c.lastReadId);
        c.unreadCount = s.optInt("unreadCount", c.unreadCount);
        c.avatarFileId = s.optString("avatarFileId", "");
        c.avatarVersion = s.optInt("avatarVersion");
      }
    } catch (java.io.IOException | org.json.JSONException ignored) { }
  }

  @Override
  public synchronized void markRead (long chatId, long messageId) {
    if (isDown()) return; // never reached the server
    // Only with the menu state on (a check of what stays read): the other captures want the sample's unread replies back.
    java.io.File f = menuStateFile;
    SusModel.ChatInfo chat = chats.get(chatId);
    if (chat == null || f == null || !f.isFile()) return;
    chat.markedUnread = false;
    if (messageId > chat.lastReadId) {
      chat.lastReadId = messageId;
      int unread = 0;
      List<SusModel.MessageInfo> list = messages.get(chatId);
      if (list != null) for (SusModel.MessageInfo m : list) if (m.fromBot && m.id > messageId) unread++;
      chat.unreadCount = unread;
    }
    saveMenuState();
  }

  @Override
  public void startEvents (EventListener listener) {
    this.listener = listener;
    current = this;
    later(() -> {
      listener.onConnectionState(!isDown());
      sendDraftSnapshot(listener);
    });
  }

  /**
   * Demo only (emulator captures, suslik://settings/demo-resume-…): with a value of 0 or more the live stream
   * pauses that long after the app leaves the foreground, as the gateway client does when Google push reaches the
   * phone, and comes back when the app returns; events in between are lost, as on a closed socket. -1: never.
   */
  public static volatile long demoPauseAfterMs = -1;
  /**
   * Demo only (suslik://settings/demo-resume-hidden): once the paused stream is down, the newest bot reply of this chat
   * is hidden on the server with no event, as gateway #10's merge-duplicates did for a phone that was away. 0: off.
   */
  public static volatile long demoHideOnPauseChat;
  /** Demo only: how long the bot "thinks" before its reply starts streaming. */
  public static volatile long demoReplyDelayMs = 600;
  private volatile boolean background, paused;

  @Override
  public void setBackground (boolean background) {
    this.background = background;
    long pause = demoPauseAfterMs;
    if (background && pause >= 0 && !paused) {
      timer.schedule(() -> {
        EventListener l = listener;
        if (!this.background || paused || l == null) return;
        paused = true;
        SusEngine.log("live stream paused in the background (demo)");
        l.onConnectionState(false);
        long hide = demoHideOnPauseChat;
        if (hide != 0) {
          demoHideOnPauseChat = 0;
          hideNewestBotReply(hide);
        }
      }, pause, TimeUnit.MILLISECONDS);
    } else if (!background && paused) {
      later(() -> {
        EventListener l = listener;
        if (this.background || !paused || l == null) return;
        paused = false;
        SusEngine.log("live stream back (demo)");
        l.onConnectionState(true);
        sendDraftSnapshot(l);
      });
    }
  }

  /**
   * Demo only (suslik://settings/demo-delivery): two owner messages in the chat with [title] that the "bot" has not
   * got: one waiting (clock), one failed (red mark, Resend).
   */
  public static boolean demoDelivery (String title) {
    FakeBackend b = current;
    EventListener l = b != null ? b.listener : null;
    if (l == null) return false;
    List<SusModel.MessageInfo> out = new ArrayList<>();
    synchronized (b) {
      SusModel.ChatInfo chat = null;
      for (SusModel.ChatInfo c : b.chats.values()) if (c.title.equals(title)) chat = c;
      if (chat == null) return false;
      List<SusModel.MessageInfo> list = b.messages.get(chat.id);
      long now = System.currentTimeMillis() / 1000L;
      String[][] rows = {{"failed", "Can you rerun the upload tests on the staging box?"}, {"waiting", "And send me the coverage report when it is done."}};
      for (String[] r : rows) {
        SusModel.MessageInfo m = new SusModel.MessageInfo(list.size() + 1, chat.id, false, r[1], now);
        m.clientId = "demo-delivery-" + m.id;
        m.delivery = r[0];
        if ("failed".equals(r[0])) {
          m.deliveryStatus = 503;
          m.deliveryError = "The bot is not reachable right now";
        }
        list.add(m);
        chat.lastMessage = m;
        chat.updatedAt = now;
        out.add(m);
      }
    }
    for (SusModel.MessageInfo m : out) l.onMessage(m);
    return true;
  }

  /** The demo backend whose events are running (for the emulator captures' demo links). */
  private static volatile FakeBackend current;

  /** Demo only: the bot "types" in the chat with [title] for [ms] (the chat header's "typing…" for a capture). */
  public static boolean demoTyping (String title, long ms) {
    FakeBackend b = current;
    EventListener l = b != null ? b.listener : null;
    if (l == null) return false;
    long chatId = 0;
    synchronized (b) {
      for (SusModel.ChatInfo c : b.chats.values()) if (c.title.equals(title)) chatId = c.id;
    }
    if (chatId == 0) return false;
    final long id = chatId;
    l.onTyping(id, true);
    b.timer.schedule(() -> l.onTyping(id, false), ms, TimeUnit.MILLISECONDS);
    return true;
  }

  /**
   * Demo background work (BackgroundWork): the device's own tasks are the demo server's truth, so a chat's list, the
   * account's snapshot and Stop answer from them. Null for any other route.
   */
  private String backgroundRoute (String method, String path) {
    if (path == null) return null;
    java.util.regex.Matcher chat = java.util.regex.Pattern.compile("^/api/v1/chats/(\\d+)/background$").matcher(path);
    java.util.regex.Matcher stop = java.util.regex.Pattern.compile("^/api/v1/background/([^/]+)/cancel$").matcher(path);
    boolean all = "GET".equals(method) && "/api/v1/background".equals(path);
    if (all || ("GET".equals(method) && chat.matches())) {
      long chatId = all ? 0 : Long.parseLong(chat.group(1));
      org.json.JSONArray arr = new org.json.JSONArray();
      for (BackgroundWork.Item it : BackgroundWork.all()) if (all || it.chatId == chatId) arr.put(BackgroundWork.toJson(it));
      return "{\"items\":" + arr + "}";
    }
    if ("POST".equals(method) && stop.matches()) {
      BackgroundWork.Item it = BackgroundWork.parse(BackgroundWork.toJson(BackgroundWork.get(stop.group(1)) != null ? BackgroundWork.get(stop.group(1)) : new BackgroundWork.Item()));
      if (it == null) return "{}";
      EventListener l = listener;
      it.status = BackgroundWork.CANCELLED;
      it.canCancel = false;
      it.step = null;
      it.endedAt = System.currentTimeMillis();
      for (ThinkingSteps.Step s : it.steps) if (s.running()) { s.status = "done"; s.endedAt = it.endedAt; }
      if (l != null) timer.schedule(() -> l.onBackground(it), 600, TimeUnit.MILLISECONDS);
      return "{\"item\":" + BackgroundWork.toJson(it) + "}";
    }
    return null;
  }

  /**
   * Demo only: background work in the chat with [title] (BackgroundWork.demo): a task running for [runningMs], and
   * with [withFinished] a done and a failed one before it.
   */
  public static boolean demoBackground (String title, long runningMs, boolean withFinished) {
    FakeBackend b = current;
    EventListener l = b != null ? b.listener : null;
    if (l == null) return false;
    long chatId = 0;
    synchronized (b) {
      for (SusModel.ChatInfo c : b.chats.values()) if (c.title.equals(title)) chatId = c.id;
    }
    if (chatId == 0) return false;
    long now = System.currentTimeMillis();
    // The owner's ask and the bot's "it's running" just before the task started (once).
    List<SusModel.MessageInfo> added = new ArrayList<>();
    synchronized (b) {
      SusModel.ChatInfo chat = b.chats.get(chatId);
      List<SusModel.MessageInfo> list = b.messages.get(chatId);
      if (chat != null && list != null && (list.isEmpty() || !list.get(list.size() - 1).fromBot || !list.get(list.size() - 1).text.contains("Fable 5.2"))) {
        SusModel.MessageInfo ask = new SusModel.MessageInfo(list.size() + 1, chatId, false, "Collect material for Orchard from my meetings. Fable 5.2, thinking high.", (now - runningMs - 6000) / 1000L);
        list.add(ask);
        SusModel.MessageInfo ack = new SusModel.MessageInfo(list.size() + 1, chatId, true, "Started it on Fable 5.2 with thinking: high. When it's done I'll send the file and a short summary.", (now - runningMs + 2000) / 1000L);
        list.add(ack);
        chat.updatedAt = ack.date;
        chat.lastMessage = ack;
        added.add(ask);
        added.add(ack);
      }
    }
    for (SusModel.MessageInfo m : added) l.onMessage(m);
    for (BackgroundWork.Item it : BackgroundWork.demo(chatId, now, runningMs, withFinished)) l.onBackground(it);
    return true;
  }

  /**
   * Demo only: the owner asks [question] in the chat with [title] and the bot works through its thinking steps
   * (ThinkingSteps.demo) before answering. [frozenAtMs] >= 0 stops the turn at that moment (a still capture; past
   * the answer it ends with a short reply and the final "Thought for" state); -1 runs it live.
   */
  public static boolean demoThinking (String title, String question, long frozenAtMs) {
    FakeBackend b = current;
    EventListener l = b != null ? b.listener : null;
    if (l == null) return false;
    SusModel.ChatInfo chat = null;
    SusModel.MessageInfo mine;
    synchronized (b) {
      for (SusModel.ChatInfo c : b.chats.values()) if (c.title.equals(title)) chat = c;
      if (chat == null) return false;
      List<SusModel.MessageInfo> list = b.messages.get(chat.id);
      long now = System.currentTimeMillis() / 1000L;
      mine = new SusModel.MessageInfo(list.size() + 1, chat.id, false, question, now);
      list.add(mine);
      chat.updatedAt = now;
      chat.lastMessage = mine;
    }
    final SusModel.ChatInfo c = chat;
    l.onMessage(mine);
    String runId = "demo-" + System.currentTimeMillis();
    long start = System.currentTimeMillis() - Math.max(0, frozenAtMs);
    String answer = "Three things came out of it: item 1 in December, item 2 in Varmond, and a call with his team before Nov 15. Still open: the budget.";
    if (frozenAtMs >= 0) {
      if (frozenAtMs < ThinkingSteps.DEMO_ANSWER_MS) {
        b.later(() -> { l.onTyping(c.id, true); l.onActivity(ThinkingSteps.demo(c.id, runId, start, frozenAtMs, 0)); });
      } else {
        b.later(() -> b.streamReply(c, answer, (id) -> l.onActivity(ThinkingSteps.demo(c.id, runId, start, frozenAtMs, id))));
      }
      return true;
    }
    l.onTyping(c.id, true);
    for (long t : ThinkingSteps.demoTimes()) {
      b.timer.schedule(() -> {
        l.onActivity(ThinkingSteps.demo(c.id, runId, start, t, 0));
        if (t == ThinkingSteps.DEMO_ANSWER_MS) {
          b.streamReply(c, answer, (id) -> l.onActivity(ThinkingSteps.demo(c.id, runId, start, System.currentTimeMillis() - start, id)));
        }
      }, t, TimeUnit.MILLISECONDS);
    }
    return true;
  }

  /** Demo only (feature: chat.markdown): a chat with a drawing in it, and the text of its answer. */
  public static String demoDrawingChat (String name) {
    return DemoDrawings.chatOf(name);
  }

  public static String demoDrawingText (String name) {
    return DemoDrawings.text(name);
  }

  /** Demo only: the answer {@code name} is written into its own chat, as far as {@code percent} of it, and stays there. */
  public static void demoDrawingLive (String name, int percent) {
    FakeBackend b = current;
    if (b == null || b.listener == null) return;
    SusModel.ChatInfo chat = null;
    final long id;
    synchronized (b) {
      for (SusModel.ChatInfo c : b.chats.values()) if (c.title.equals(DemoDrawings.LIVE_CHAT)) chat = c;
      if (chat == null) return;
      id = b.messages.get(chat.id).size() + 1;
    }
    final SusModel.ChatInfo c = chat;
    final String full = DemoDrawings.text(name);
    final int steps = 80;
    for (int i = 1; i <= steps * percent / 100; i++) {
      final int n = i;
      b.timer.schedule(() -> {
        SusModel.MessageInfo m = new SusModel.MessageInfo(id, c.id, true, full.substring(0, full.length() * n / steps), System.currentTimeMillis() / 1000L);
        m.streaming = n < steps;
        synchronized (b) {
          List<SusModel.MessageInfo> list = b.messages.get(c.id);
          if (list.size() < id) list.add(m); else list.set((int) id - 1, m);
          c.lastMessage = m;
          c.lastReadId = id;
        }
        EventListener l = b.listener;
        if (l != null) l.onMessage(m);
      }, 120L * i, TimeUnit.MILLISECONDS);
    }
  }

  /** Demo only: the live stream reconnects, and the server knows of no turn at work (its end was missed). */
  public static void demoReconnect () {
    FakeBackend b = current;
    if (b != null && b.listener != null) b.listener.onLiveHello();
  }

  @Override
  public void logout () { }

  @Override
  public void close () {
    listener = null;
    timer.shutdown();
  }
}

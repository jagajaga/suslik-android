/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

/**
 * Interactive cards in the offline demo (design/mockups/interactive): one chat per mockup, each ending with its card,
 * and the demo server's {@code POST /api/v1/chats/:id/cards/:cardId/answer} with the gateway's rules (validation,
 * frozen card, the owner's answer bubble, idempotent per clientId, 409 for a second answer).
 */
final class DemoCards {
  private DemoCards () { }

  static final String TRIAGE = "Mail triage", CLEANUP = "Promotions cleanup", FOLLOW_UP = "Follow-up with Blake",
    DINNER = "Dinner on Thursday", ANSWERED = "Inbox since Friday";

  private static final String[][] MAILS = {
    {"Readwell Daily Digest", "Stories picked for you\n“Why agents need memory” and 4 more", "09:12", "1"},
    {"Linkfolio", "You appeared in 14 searches\nSee who is looking at your profile", "08:40", "1"},
    {"Blake Ito", "Re: Item 1\nThanks, more on Tuesday", "08:05", "0"},
    {"Roomly", "Prices dropped in Golvik\nHotels near the harbour from €142", "Sun", "1"},
    {"Cloudnest Hosting", "Invoice 084213 is due\nAmount €61.88, due on Nov 10", "Sun", "0"},
    {"Sketchpad", "What’s new in Sketchpad\nVariables, handoff mode and more", "Sat", "1"},
    {"Dishdash", "Your weekend deals\n€5 off on orders over €20", "Sat", "1"},
    {"Readwell Daily Digest", "Stories picked for you\n“The quiet death of the inbox” and 6 more", "Fri", "1"},
    {"Finly", "Your October statement\nSpending was up 12% on September", "Fri", "0"},
    {"Notely", "Weekly digest\n3 pages were updated in Folder 1", "Fri", "1"},
  };

  static JSONArray gallery () {
    return arr(o("type", "image", "url", "https://media.example.com/photo.jpg", "caption", "Photo"),
      o("type", "video", "url", "https://media.example.com/sample.mp4", "caption", "Video"));
  }

  static void seed (FakeBackend fb, long now) {
    long day = 86400;
    SusModel.ChatInfo triage = fb.addChat(TRIAGE, now - day * 5,
      "Go through my inbox since Friday and archive the junk",
      "40 new emails since Friday. I ticked 31 that look like newsletters, promos and notifications. Untick anything you want to keep, then archive.");
    last(fb, triage).card = checklist("c_triage", false);
    avatar(triage, "✉️", "mail");

    SusModel.ChatInfo cleanup = fb.addChat(CLEANUP, now - day * 5 - 600,
      "Also clear out Promotions, anything older than a month",
      "That is 214 emails in Promotions older than 30 days. Gmail keeps them in Trash for 30 days, after that they are gone.");
    last(fb, cleanup).card = card(o("id", "c_cleanup", "kind", Card.CONFIRM, "title", "Delete 214 emails?",
      "text", "Promotions · older than Oct 4 · adrian@example.com", "submit", "Delete 214", "danger", true));
    avatar(cleanup, "🗑️", "mail");

    // design 03: two keyboards and a single choice, all open.
    SusModel.ChatInfo followUp = fb.addChat(FOLLOW_UP, now - day * 5 - 1200,
      "Set up the follow-up call with Blake",
      "Blake’s calendar has three free slots this week. Which one?");
    List<SusModel.MessageInfo> f = fb.messagesOf(followUp.id);
    long at = f.get(1).date;
    f.get(1).card = card(o("id", "c_slots", "kind", Card.BUTTONS, "title", "Which slot?", "options", arr(
      opt("tue10", "Tue 10:00"), opt("tue1530", "Tue 15:30"), opt("wed11", "Wed 11:00"), opt("other", "Suggest other times"))));
    SusModel.MessageInfo again = new SusModel.MessageInfo(3, followUp.id, true, "Want me to send him the file again with the invite?", at + 20);
    again.card = card(o("id", "c_file_again", "kind", Card.BUTTONS, "title", "Send the file again?", "options", arr(opt("yes", "Yes"), opt("no", "No"))));
    SusModel.MessageInfo which = new SusModel.MessageInfo(4, followUp.id, true, "Which file?", at + 40);
    which.card = card(o("id", "c_file", "kind", Card.CHOICE, "media", gallery(), "title", "Which file?", "submit", "Send", "options", arr(
      opt("v7", "Option 1", "Updated Oct 30 · 18 pages"), opt("v6", "Option 2", "The one Blake already saw"), opt("one", "One-pager", "PDF, 2 pages"))));
    f.add(again);
    f.add(which);
    followUp.lastMessage = which;
    followUp.lastReadId = which.id;
    avatar(followUp, "🗓️", "research");

    SusModel.ChatInfo dinner = fb.addChat(DINNER, now - day * 5 - 1800,
      "Book a table at Linden for Thursday",
      "I can book through TableFinder. Check the details:");
    last(fb, dinner).card = card(o("id", "c_dinner", "kind", Card.FORM, "title", "Table at Linden", "text", "12 Mill Lane, Old Town",
      "submit", "Book", "cancel", "Cancel", "fields", arr(
        o("id", "name", "type", Card.TEXT, "label", "Name on the booking", "value", "Adrian Vale", "required", true),
        o("id", "guests", "type", Card.NUMBER, "label", "Guests", "value", 4, "min", 1, "max", 12, "required", true),
        o("id", "when", "type", Card.DATETIME, "label", "Date and time", "value", "2026-11-05T20:30", "required", true),
        o("id", "note", "type", Card.TEXT, "label", "Note for the restaurant", "placeholder", "Optional", "multiline", true),
        o("id", "terrace", "type", Card.TOGGLE, "label", "Terrace if possible", "value", true))));
    avatar(dinner, "🍝", "travel");

    SusModel.ChatInfo answered = fb.addChat(ANSWERED, now - day * 5 - 2400,
      "Go through my inbox since Friday and archive the junk",
      "40 new emails since Friday. I ticked 31 that look like newsletters, promos and notifications. Untick anything you want to keep, then archive.",
      "✓ Archive 12 of 40",
      "Archived 12. Kept the rest; two need you: Blake’s reply and the Cloudnest invoice (due Nov 10). Should I clear Promotions too?");
    List<SusModel.MessageInfo> a = fb.messagesOf(answered.id);
    SusModel.MessageInfo yes = new SusModel.MessageInfo(5, answered.id, false, "Yes", a.get(3).date + 60);
    a.add(yes);
    answered.lastMessage = yes;
    answered.lastReadId = yes.id;
    a.get(1).card = checklist("c_triage_done", true);
    a.get(3).card = card(o("id", "c_promos", "kind", Card.BUTTONS, "title", "Clear Promotions too?", "options", arr(opt("yes", "Yes"), opt("later", "Not now")),
      "state", "answered", "answer", o("action", Card.ACTION_OPTION, "option", "yes", "summary", "Yes", "at", a.get(4).date, "via", "app")));
    avatar(answered, "✉️", "mail");
  }

  static final String PICK = "Утренние дайджесты писем";

  /** A 24-row pick card: who to draft a reply to, 24 mails with priority dots, 4 ticked. */
  private static final String[][] PICK_MAILS = {
    {"🔴 Nora Lindgren", "Офис Петра Ланского просит перенести встречу на четверг", "07:44 UTC", "1"},
    {"🔴 Hugo Brandt", "Fernhill: Хьюго готов сдвинуть поставку плитки на 1 неделю, ждёт ответа", "14:57 UTC", "1"},
    {"🔴 Налоговая служба", "Напоминание: декларация до конца месяца", "16:15 UTC", "1"},
    {"🟠 Team Paperleaf", "Paperleaf ждёт данные по счёту 2 дня; ещё 1 запрос команды поддержки", "10:07 UTC", "0"},
    {"🟠 Городские сети", "Счёт за электричество 3 276 ₽, срок оплаты через 7 дней", "14:58 UTC", "0"},
    {"🟠 Swiftpost", "Посылка ждёт растаможки: нужен инвойс до пятницы", "21:17 UTC", "1"},
    {"🟡 Blake Ito", "Re: пункт 1 — во вторник, просит обновлённые цифры", "08:05 UTC", "0"},
    {"🟡 Cloudnest Hosting", "Счёт 084213 к оплате до 10 ноября, €61.88", "09:30 UTC", "0"},
    {"🟡 Celeste Park", "Знакомство с человеком А: удобно ли созвониться на неделе?", "11:12 UTC", "0"},
    {"🟡 Вера Сомова", "Договор аренды: правки по пункту 4.2, нужна подпись", "12:40 UTC", "0"},
    {"🟡 Finly Business", "Подтвердите адрес доставки новой карты до 14 ноября", "13:05 UTC", "0"},
    {"🟡 Staybird", "Хозяин спрашивает время заезда в Голвике", "15:22 UTC", "0"},
    {"🟢 Notely", "Приглашение в workspace «Папка 1» от Celeste", "06:10 UTC", "0"},
    {"🟢 Глеб Соснин", "Спасибо за встречу, пришлю заметки к пятнице", "07:02 UTC", "0"},
    {"🟢 GitHub", "example/suslik-gateway: запрос на ревью PR #38", "07:55 UTC", "0"},
    {"🟢 Ксения Рябова", "Фото с выходных и вопрос про субботу", "08:31 UTC", "0"},
    {"🟢 Skylark Air", "Регистрация на рейс SK1033 открыта", "09:48 UTC", "0"},
    {"🟢 Sketchpad", "Комментарий к макету «Cards inline»", "10:20 UTC", "0"},
    {"🟢 Пётр Ланской", "Как дела с переездом? Есть контакт грузчиков", "11:45 UTC", "0"},
    {"🟢 Bookwise", "Новая встреча: intro call, пятница 16:00", "13:33 UTC", "0"},
    {"🟢 Tasklane", "3 задачи назначены на вас в цикле 47", "17:08 UTC", "0"},
    {"🟢 Roomly", "Подтвердите бронь в Тромсё до 20 ноября", "18:26 UTC", "0"},
    {"🟢 Дарья Ким", "Ссылка на запись вебинара и слайды", "19:40 UTC", "0"},
    {"🟢 Payline", "Выплата €1 240 отправлена на счёт", "20:55 UTC", "0"},
  };

  /** "Утренние дайджесты писем": the morning digest ends with a 24-row pick card, open (smoke page cards-pick). */
  static void seedPick (FakeBackend fb, long now) {
    SusModel.ChatInfo chat = fb.addChat(PICK, now - 86400L * 5 - 3000,
      "Разбери почту за ночь",
      "24 письма ждут ответа. Отметил 4 самых срочных — кому набросать ответ?");
    JSONArray items = new JSONArray();
    for (int i = 0; i < PICK_MAILS.length; i++) {
      String[] m = PICK_MAILS[i];
      items.put(o("id", "p" + (i + 1), "label", m[0], "detail", m[1], "meta", "✉️ " + m[2], "checked", "1".equals(m[3])));
    }
    last(fb, chat).card = card(o("id", "c_pick", "kind", Card.CHECKLIST, "title", "Кому набросать ответ?", "submit", "Набросать", "items", items));
    avatar(chat, "✉️", "mail");
  }

  static final String DRAFT = "Встреча с Орловыми по поводу сада";

  /**
   * An invented chat about a shared garden plot with two neighbours: the owner's question, a first reply, his request
   * to look at the chats, then a long reply with links, bullets and bold runs. Two buttons cards: a question with a
   * title only, then a draft reply to Tim with Send / Edit / Skip (smoke page cards-draft). Names, dates and the card
   * and draft ids are made up (the ids are a counting hex pattern, not the gateway's).
   */
  static final String DRAFT_ASK = "Что мне делать с Тимом и Леной Орловыми по поводу общего сада?", DRAFT_FIRST = "Данные о грядках и соседях — из [профиля](suslik://note/Profile/me.md). Под сообщением карточка: могу набросать текст для Лены.",
    DRAFT_LOOK = "Посмотри мои переписки с ними\nИ предложи одно сообщение для кого-то из них",
    DRAFT_REPLY = "Я прочитал обе переписки. Писать сейчас лучше **Тиму**, а не Лене.\n\n**[Лена](suslik://note/Telegram/Lena_%D0%9E%D1%80%D0%BB%D0%BE%D0%B2%D0%B0/Lena_%D0%9E%D1%80%D0%BB%D0%BE%D0%B2%D0%B0.md)**\n- С ней общение тёплое: книги, ужины. В октябре ты рассказывал ей обо всех своих новостях.\n- 3 и 5.03 ты дважды писал «напоминаю о себе», 5.03 отправил план участка.\n- Она спросила, есть ли уже семена. Ты ответил, а про встречу она так и не написала.\n- Последние сообщения в чате твои. Третье напоминание подряд будет выглядеть как давление.\n\n**Тим**\n- После [обеда 12.02](suslik://meeting/demo-meeting-1) ты прислал ему схему капельного полива и спросил про его теплицу. Он ответил коротко и по делу.\n- 1.03 ты отправил ему план грядок и спросил «Что думаешь? :)». Он неделю не отвечает.\n- С тех пор появилась хорошая новость, которую он ещё не видел: совет дома одобрил наш участок у забора. Тим ценит конкретные результаты, а не обещания, так что повод написать есть.\n\nЧерновик ниже на карточке. Я специально не упоминаю председателя: письменного подтверждения от него пока нет. Встречу попросил на сб–пн, раз 16.03 ты уезжаешь в отпуск.\n\nСам я отправить, скорее всего, не смогу: Telegram разрешает боту отвечать только в чатах, где собеседник писал за последние сутки, а Тим последний раз писал 20.02. Если Send не сработает, скопируй текст с карточки и отправь сам.";
  static final String DRAFT_QUESTION_CARD = "{\"id\":\"c_0123456789ab\",\"kind\":\"buttons\",\"title\":\"Набросать Лене сообщение с предложением встречи?\",\"danger\":false,\"options\":[{\"id\":\"o1\",\"label\":\"Да, набросай\",\"style\":\"default\"},{\"id\":\"o2\",\"label\":\"Не надо\",\"style\":\"default\"}],\"state\":\"open\"}";
  static final String DRAFT_CARD = "{\"id\":\"c_abcdef012345\",\"kind\":\"buttons\",\"title\":\"Reply to Tim Orlov?\",\"text\":\"Тима, привет! Короткий апдейт по саду: на этой неделе совет дома одобрил наш участок у забора, председатель уже подписал план. Первые семена для грядок тоже есть.\\n\\nЯ в городе до понедельника, 16-го уезжаю в отпуск. Найдёшь 30 минут в сб–пн? Могу заехать к вам на дачу. Очень хочу твой честный фидбэк по плану и поливу, даже если это не твоя история :)\",\"danger\":false,\"options\":[{\"id\":\"send:d_0123456789\",\"label\":\"Send\",\"style\":\"primary\"},{\"id\":\"edit:d_0123456789\",\"label\":\"Edit\",\"style\":\"default\"},{\"id\":\"skip:d_0123456789\",\"label\":\"Skip\",\"style\":\"default\"}],\"state\":\"open\"}";

  static void seedDraft (FakeBackend fb, long now) {
    SusModel.ChatInfo chat = fb.addChat(DRAFT, now - 86400L * 5 - 3600, DRAFT_ASK, DRAFT_FIRST, DRAFT_LOOK, DRAFT_REPLY);
    List<SusModel.MessageInfo> list = fb.messagesOf(chat.id);
    list.get(1).card = Card.parse(DRAFT_QUESTION_CARD);
    list.get(3).card = Card.parse(DRAFT_CARD);
    avatar(chat, "🤝", "research");
  }

  static final String SELECTION = "Тим или Лена";

  /**
   * Text selection in a long reply (smoke page "selection"): the draft reply with its card quote, the owner's question,
   * then a reply with bullets, bold runs, paragraphs and a card whose text ends the message as a quote (the app gives
   * the reply its "Thought for" line). Forty days old.
   */
  static final String SELECTION_ASK = "А почему ему? Не Лене?\nОна же могла и рассказать ему...",
    SELECTION_REPLY = "Справедливо: я смотрел, кто дольше молчит без ответа, и недооценил, что Лена может открыть дверь сама. "
      + "Возможно, через неё даже лучше:\n"
      + "- **Она живой канал.** Она сама спрашивает, как идут дела, грядки, полив, семена. Тим за всё время ответил тебе парой коротких фраз.\n"
      + "- **Решают они, похоже, вдвоём.** 29.01 она сама задавала вопросы про участок, а на встречу ты зовёшь их обоих.\n"
      + "- **Повод новый для обоих.** Участок одобрили 6.03, а с Леной ты последний раз переписывался 5.03.\n\n"
      + "Довод за Тима один: твой вопрос «Что думаешь?» по плану висит у него неделю без ответа. Но пусть лучше его закроет Лена.",
    SELECTION_CARD = "{\"id\":\"c_sel_lena\",\"kind\":\"buttons\",\"title\":\"Reply to Lena Orlova?\",\"text\":\"Лена, привет! "
      + "Есть новость: совет дома одобрил наш участок у забора. Я в городе до понедельника, найдёте с Тимой 30 минут в сб–пн? "
      + "А Тима успел глянуть план?\",\"danger\":false,\"options\":[{\"id\":\"send:d_sel\",\"label\":\"Send\",\"style\":\"primary\"},"
      + "{\"id\":\"skip:d_sel\",\"label\":\"Skip\",\"style\":\"default\"}],\"state\":\"open\"}";

  static void seedSelection (FakeBackend fb, long now) {
    SusModel.ChatInfo chat = fb.addChat(SELECTION, now - 40L * 86400, DRAFT_LOOK, DRAFT_REPLY, SELECTION_ASK, SELECTION_REPLY);
    List<SusModel.MessageInfo> list = fb.messagesOf(chat.id);
    list.get(1).card = Card.parse(DRAFT_CARD.replace("c_abcdef012345", "c_sel_tim").replace("d_0123456789", "d_sel_tim"));
    list.get(3).card = Card.parse(SELECTION_CARD);
    avatar(chat, "🤝", "research");
  }

  static final String CHIP_WRAP = "Chips at the line end";

  /**
   * Inline chips that meet the end of a line (smoke page "chipwrap", .github/scripts/chipwrap.sh): one paragraph per
   * kind of chip (note, meeting, mail, person, workspace document, chat, inline code), each led by enough words that
   * the chip does not fit the rest of its first line at 1080 or 720 px but fits a whole line, then a source chip
   * longer than a line. Forty-one days old (below "Тим или Лена").
   */
  static final String CHIP_WRAP_ASK = "Where did all of this come from?",
    CHIP_WRAP_REPLY = "Your plan for the beds is in [Weekly planning notes for the garden](suslik://note/People/Blake%20Kim.md).\n\n"
      + "We agreed on the drip lines at [Call with Rowan about the irrigation](suslik://meeting/demo-meeting-1).\n\n"
      + "Mira's answer came by mail, see [Re: Seeds for the spring beds](suslik://inbox/demo-1).\n\n"
      + "The one to ask about the fence is [Rowan Hale from the garden club](suslik://person/v_blake).\n\n"
      + "I kept the approval letter in [Report on the plot by the fence](suslik://workspace/" + DemoWorkspace.REPORT + ").\n\n"
      + "You first raised the idea back in [our chat about the garden plot](suslik://chat/101).\n\n"
      + "To send the plan to both of them run `garden-plan --send --both`.\n\n"
      + "All of it is summed up in [Notes from the house council meeting about the garden plot by the fence, with the "
      + "approved plan and the seeds](suslik://note/Profile/me.md).";

  static void seedChipWrap (FakeBackend fb, long now) {
    SusModel.ChatInfo chat = fb.addChat(CHIP_WRAP, now - 41L * 86400, CHIP_WRAP_ASK, CHIP_WRAP_REPLY);
    avatar(chat, "🌱", "research");
  }

  private static SusModel.MessageInfo last (FakeBackend fb, SusModel.ChatInfo chat) {
    List<SusModel.MessageInfo> list = fb.messagesOf(chat.id);
    return list.get(list.size() - 1);
  }

  private static void avatar (SusModel.ChatInfo chat, String emoji, String category) {
    chat.avatarEmoji = emoji;
    chat.avatarCategory = category;
  }

  /** 40 mails, 31 ticked; answered: 12 archived. */
  private static Card checklist (String id, boolean answered) {
    JSONArray items = new JSONArray();
    JSONArray picked = new JSONArray();
    for (int i = 0; i < 40; i++) {
      String[] m = MAILS[i % MAILS.length];
      // The first ten as the mockup, then 24 of the next 30: 31 ticked in all.
      boolean on = i < MAILS.length ? "1".equals(m[3]) : i % 5 != 2;
      items.put(o("id", "m" + (i + 1), "label", m[0], "detail", m[1], "meta", i < MAILS.length ? m[2] : i < 25 ? "Thu" : "Wed", "checked", on));
      if (answered && on && picked.length() < 12 && !m[0].equals("Roomly") && !m[0].equals("Sketchpad")) picked.put("m" + (i + 1));
    }
    JSONObject c = o("id", id, "kind", Card.CHECKLIST, "title", "Archive these emails?", "submit", "Archive", "items", items);
    if (answered) {
      put(c, "state", "answered");
      put(c, "answer", o("action", Card.ACTION_SUBMIT, "selected", picked, "summary", "✓ Archive 12 of 40",
        "at", System.currentTimeMillis() / 1000L - 86400 * 5 - 2300, "via", "app"));
    }
    return card(c);
  }

  // ------------------------------------------------------------------ answers

  /** The demo server's answer: {status, body, botMessage (the card's message, changed), ownerMessage}. */
  static final class Result {
    int status;
    String body;
    SusModel.MessageInfo botMessage, ownerMessage;
  }

  static Result answer (java.util.Map<String, Result> byClientId, SusModel.ChatInfo chat, List<SusModel.MessageInfo> list, String cardId, String json) {
    Result r = new Result();
    SusModel.MessageInfo held = null;
    for (SusModel.MessageInfo m : list) if (m.card != null && m.card.id.equals(cardId)) held = m;
    if (held == null) {
      r.status = 404;
      r.body = o("error", "No such card in this chat").toString();
      return r;
    }
    JSONObject body;
    try {
      body = new JSONObject(json);
    } catch (JSONException e) {
      r.status = 400;
      r.body = o("error", "Bad JSON").toString();
      return r;
    }
    String clientId = body.optString("clientId", "");
    Result same = byClientId.get(chat.id + "/" + cardId + "/" + clientId);
    if (same != null && !clientId.isEmpty()) return same;
    if (held.card.answered()) {
      r.status = 409;
      JSONObject now;
      try {
        now = new JSONObject(held.card.json);
      } catch (JSONException e) {
        now = new JSONObject();
      }
      r.body = o("error", "Already answered", "card", now).toString();
      return r;
    }
    CardDraft draft = new CardDraft(held.card);
    String action = body.optString("action", "");
    if (!Card.ACTION_CANCEL.equals(action)) {
      if (body.has("option") && !draft.pick(body.optString("option"))) return bad(r, "Unknown option");
      JSONArray sel = body.optJSONArray("selected");
      if (sel != null) {
        draft.setAll(false);
        for (int i = 0; i < sel.length(); i++) if (!draft.toggle(sel.optString(i))) return bad(r, "Unknown item");
      }
      JSONObject vals = body.optJSONObject("values");
      if (vals != null) for (java.util.Iterator<String> it = vals.keys(); it.hasNext(); ) {
        String k = it.next();
        if (!draft.set(k, vals.opt(k))) return bad(r, "Unknown field");
      }
      String problem = draft.problem();
      if (problem != null) return bad(r, problem);
    } else if (!held.card.hasCancel()) {
      return bad(r, "This card has no cancel");
    }
    // A draft's Send with the owner's version of the text (as the gateway: kept when it differs, "· edited").
    String edited = body.has("text") ? body.optString("text", "").trim() : null;
    if (edited != null && (!Card.BUTTONS.equals(held.card.kind) || held.card.text.isEmpty())) return bad(r, "This card has no text to edit");
    if (edited != null && edited.isEmpty()) return bad(r, "The edited text is empty");
    if (edited != null && edited.equals(held.card.text)) edited = null;
    long now = System.currentTimeMillis() / 1000L;
    String summary = draft.summary(action) + (edited != null ? " · edited" : "");
    JSONObject frozen;
    try {
      frozen = new JSONObject(held.card.json);
      frozen.put("state", "answered");
      JSONObject ans = draft.answerBody(action);
      ans.put("summary", summary);
      ans.put("at", now);
      ans.put("via", "app");
      if (edited != null) ans.put("text", edited);
      frozen.put("answer", ans);
    } catch (JSONException e) {
      return bad(r, "Bad card");
    }
    SusModel.MessageInfo bot = held.copy();
    bot.card = Card.parse(frozen);
    list.set(list.indexOf(held), bot);
    SusModel.MessageInfo mine = new SusModel.MessageInfo(list.size() + 1, chat.id, false, summary, now);
    mine.clientId = clientId.isEmpty() ? null : clientId;
    list.add(mine);
    chat.updatedAt = now;
    chat.lastMessage = mine;
    r.status = 200;
    r.botMessage = bot;
    r.ownerMessage = mine;
    r.body = o("card", frozen, "message", o("id", mine.id, "chatId", chat.id, "role", "user", "text", summary, "date", now,
      "clientId", mine.clientId == null ? JSONObject.NULL : mine.clientId)).toString();
    if (!clientId.isEmpty()) byClientId.put(chat.id + "/" + cardId + "/" + clientId, r);
    return r;
  }

  private static Result bad (Result r, String error) {
    r.status = 400;
    r.body = o("error", error).toString();
    return r;
  }

  // ------------------------------------------------------------------ JSON helpers

  /** Three short options in three scripts: the connected buttons (the demo-scripts chat). */
  static Card shortOptions () {
    return card(o("id", "c_short", "kind", Card.CHOICE, "title", "Which day? 哪一天？", "submit", "Send", "options",
      arr(opt("a", "غدًا"), opt("b", "מחר"), opt("c", "明天 🎉"))));
  }

  private static Card card (JSONObject o) {
    return Card.parse(o);
  }

  static JSONObject o (Object... kv) {
    JSONObject o = new JSONObject();
    for (int i = 0; i + 1 < kv.length; i += 2) put(o, (String) kv[i], kv[i + 1]);
    return o;
  }

  private static void put (JSONObject o, String k, Object v) {
    try {
      o.put(k, v);
    } catch (JSONException ignored) { }
  }

  private static JSONArray arr (Object... values) {
    JSONArray a = new JSONArray();
    for (Object v : values) a.put(v);
    return a;
  }

  private static JSONObject opt (String id, String label) {
    return o("id", id, "label", label);
  }

  private static JSONObject opt (String id, String label, String description) {
    return o("id", id, "label", label, "description", description);
  }
}

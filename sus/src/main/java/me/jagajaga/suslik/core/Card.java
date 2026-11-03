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
 * An interactive card the bot attached to a reply (gateway docs/API.md, "Interactive cards"): buttons, a single
 * choice, a checklist, a short form or a confirmation, open or answered. Immutable once parsed; {@link #json} is the
 * gateway's object as received, so two cards are the same card in the same state when their JSON is equal.
 */
// feature: chat.cards
public final class Card {
  public static final String BUTTONS = "buttons", CHOICE = "choice", CHECKLIST = "checklist", FORM = "form", CONFIRM = "confirm";
  public static final String STYLE_DEFAULT = "default", STYLE_PRIMARY = "primary", STYLE_DANGER = "danger";
  public static final String ACTION_OPTION = "option", ACTION_SUBMIT = "submit", ACTION_CANCEL = "cancel";
  public static final String TEXT = "text", NUMBER = "number", DATE = "date", TIME = "time", DATETIME = "datetime", TOGGLE = "toggle";

  public static final class Option {
    public String id = "", label = "", description = "", style = STYLE_DEFAULT, url = "";
  }

  public static final class Item {
    public String id = "", label = "", detail = "", meta = "";
    /** The bot's suggestion. */
    public boolean checked;
  }

  public static final class Field {
    public String id = "", type = TEXT, label = "", placeholder = "";
    /** String, Double or Boolean (null when the bot gave none). */
    public Object value;
    public Double min, max, step;
    public boolean required, multiline;
  }

  public static final class Answer {
    /** text: the card's text as the owner edited it before answering (a draft reply he changed), "" when not edited. */
    public String action = "", option = "", summary = "", via = "", text = "";
    public List<String> selected = Collections.emptyList();
    /** fieldId → String, Double or Boolean. */
    public JSONObject values = new JSONObject();
    /** Unix seconds (0 when the gateway did not say). */
    public long at;
  }

  public String id = "", kind = BUTTONS, title = "", text = "", submit = "", cancel = "", state = "open";
  public boolean danger;
  /** -1 when not given. */
  public int minSelect = -1, maxSelect = -1;
  public final List<Option> options = new ArrayList<>();
  public final List<Item> items = new ArrayList<>();
  public final List<Field> fields = new ArrayList<>();
  public Answer answer;
  /** The object as the gateway sent it. */
  public String json = "{}";

  public boolean answered () {
    return "answered".equals(state) || answer != null;
  }

  /** The submit button's label: the bot's, or the protocol's default for the kind. */
  public String submitLabel (boolean ru) {
    if (!submit.isEmpty()) return submit;
    switch (kind) {
      case CHOICE: return ru ? "Выбрать" : "Choose";
      case FORM: return ru ? "Отправить" : "Send";
      case CONFIRM: return ru ? "Подтвердить" : "Confirm";
      default: return ru ? "Готово" : "Submit";
    }
  }

  public String cancelLabel (boolean ru) {
    return !cancel.isEmpty() ? cancel : ru ? "Отмена" : "Cancel";
  }

  /** Whether the card offers a cancel button (confirm always, a form when the bot gave one). */
  public boolean hasCancel () {
    return CONFIRM.equals(kind) || (FORM.equals(kind) && !cancel.isEmpty());
  }

  public int minCount () {
    return Math.max(0, minSelect);
  }

  public int maxCount () {
    return maxSelect < 0 ? items.size() : Math.min(maxSelect, items.size());
  }

  /** The text the card stands for: the owner's edited version once he answered with one, else the bot's. */
  public String shownText () {
    return answer != null && !answer.text.isEmpty() ? answer.text : text;
  }

  // Draft replies (telegram-chats' tgreply: "Reply to Tim?", the draft as the text, Send / Edit / Skip with ids
  // send:<draft>, edit:<draft>, skip:<draft>). In the app Edit opens the text for editing; Send there answers with it.

  static final String DRAFT_SEND = "send:", DRAFT_EDIT = "edit:";
  /** The longest edited draft the gateway takes (a Telegram message). */
  public static final int EDITED_MAX = 4096;

  /** The Send option of an open draft card, or null when this card is not one. */
  public Option draftSend () {
    if (!BUTTONS.equals(kind) || text.isEmpty() || answered()) return null;
    Option send = null;
    boolean edit = false;
    for (Option o : options) {
      if (!o.url.isEmpty()) continue;
      if (send == null && o.id.startsWith(DRAFT_SEND)) send = o;
      if (o.id.startsWith(DRAFT_EDIT)) edit = true;
    }
    return edit ? send : null;
  }

  /** Whether a tap on option [optionId] opens the draft for editing in the app instead of answering. */
  public boolean editsDraft (String optionId) {
    return optionId != null && optionId.startsWith(DRAFT_EDIT) && draftSend() != null;
  }

  /** The answer body (without clientId) for Send with the owner's version of the draft; null when there is nothing to send. */
  public org.json.JSONObject draftAnswer (String edited) {
    Option send = draftSend();
    String t = edited == null ? "" : edited.trim();
    if (send == null || t.isEmpty() || t.length() > EDITED_MAX) return null;
    org.json.JSONObject o = new org.json.JSONObject();
    try {
      o.put("action", ACTION_OPTION);
      o.put("option", send.id);
      if (!t.equals(text)) o.put("text", t);
    } catch (JSONException ignored) { }
    return o;
  }

  public Option option (String optionId) {
    for (Option o : options) if (o.id.equals(optionId)) return o;
    return null;
  }

  public Field field (String fieldId) {
    for (Field f : fields) if (f.id.equals(fieldId)) return f;
    return null;
  }

  // JSON

  public static Card parse (String json) {
    if (json == null || json.isEmpty()) return null;
    try {
      return parse(new JSONObject(json));
    } catch (JSONException e) {
      return null;
    }
  }

  /** The card, or null when the object is not one (no id or an unknown kind: shown as plain text). */
  public static Card parse (JSONObject j) {
    if (j == null) return null;
    Card c = new Card();
    c.json = j.toString();
    c.id = j.optString("id", "");
    c.kind = j.optString("kind", "");
    if (c.id.isEmpty() || !(BUTTONS.equals(c.kind) || CHOICE.equals(c.kind) || CHECKLIST.equals(c.kind) || FORM.equals(c.kind) || CONFIRM.equals(c.kind))) {
      return null;
    }
    c.title = str(j, "title");
    c.text = str(j, "text");
    c.submit = str(j, "submit");
    c.cancel = str(j, "cancel");
    c.state = j.optString("state", "open");
    c.danger = j.optBoolean("danger", false);
    c.minSelect = j.has("minSelect") && !j.isNull("minSelect") ? j.optInt("minSelect", -1) : -1;
    c.maxSelect = j.has("maxSelect") && !j.isNull("maxSelect") ? j.optInt("maxSelect", -1) : -1;
    JSONArray a = j.optJSONArray("options");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.optJSONObject(i);
      if (o == null) continue;
      Option opt = new Option();
      opt.id = str(o, "id");
      opt.label = str(o, "label");
      opt.description = str(o, "description");
      opt.style = o.optString("style", STYLE_DEFAULT);
      opt.url = str(o, "url");
      c.options.add(opt);
    }
    a = j.optJSONArray("items");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.optJSONObject(i);
      if (o == null) continue;
      Item it = new Item();
      it.id = str(o, "id");
      it.label = str(o, "label");
      it.detail = str(o, "detail");
      it.meta = str(o, "meta");
      it.checked = o.optBoolean("checked", false);
      c.items.add(it);
    }
    a = j.optJSONArray("fields");
    if (a != null) for (int i = 0; i < a.length(); i++) {
      JSONObject o = a.optJSONObject(i);
      if (o == null) continue;
      Field f = new Field();
      f.id = str(o, "id");
      f.type = o.optString("type", TEXT);
      f.label = str(o, "label");
      f.placeholder = str(o, "placeholder");
      f.value = value(f.type, o.opt("value"));
      f.min = num(o, "min");
      f.max = num(o, "max");
      f.step = num(o, "step");
      f.required = o.optBoolean("required", false);
      f.multiline = o.optBoolean("multiline", false);
      c.fields.add(f);
    }
    JSONObject an = j.optJSONObject("answer");
    if (an != null) {
      Answer r = new Answer();
      r.action = str(an, "action");
      r.option = str(an, "option");
      r.summary = str(an, "summary");
      r.via = str(an, "via");
      r.text = str(an, "text");
      r.at = an.optLong("at", 0);
      JSONArray sel = an.optJSONArray("selected");
      if (sel != null) {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < sel.length(); i++) ids.add(sel.optString(i, ""));
        r.selected = ids;
      }
      JSONObject vals = an.optJSONObject("values");
      if (vals != null) r.values = vals;
      c.answer = r;
    }
    return c;
  }

  private static String str (JSONObject o, String key) {
    return o.isNull(key) ? "" : o.optString(key, "");
  }

  private static Double num (JSONObject o, String key) {
    if (!o.has(key) || o.isNull(key)) return null;
    double d = o.optDouble(key, Double.NaN);
    return Double.isNaN(d) ? null : d;
  }

  /** A field value as the card model keeps it: String, Double or Boolean; null when absent or of the wrong type. */
  static Object value (String type, Object raw) {
    if (raw == null || raw == JSONObject.NULL) return null;
    switch (type) {
      case NUMBER:
        if (raw instanceof Number) return ((Number) raw).doubleValue();
        try {
          return Double.parseDouble(raw.toString().trim());
        } catch (NumberFormatException e) {
          return null;
        }
      case TOGGLE:
        if (raw instanceof Boolean) return raw;
        return "true".equalsIgnoreCase(raw.toString()) ? Boolean.TRUE : "false".equalsIgnoreCase(raw.toString()) ? Boolean.FALSE : null;
      default:
        return raw instanceof String ? raw : raw.toString();
    }
  }
}

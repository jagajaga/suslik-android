/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What the owner has picked on a card so far (ticked items, the chosen option, field values), whether it can be
 * sent, the button and header texts, and the answer body for {@code POST …/cards/:id/answer}. An answered card's
 * draft is the answer, frozen: every change is refused. Drafts live for the process ({@link #of}), so a card scrolled
 * away and back, or opened in the bottom sheet, keeps what was picked.
 */
public final class CardDraft {
  public final Card card;
  private final LinkedHashSet<String> selected = new LinkedHashSet<>();
  private String option = "";
  private final Map<String, Object> values = new LinkedHashMap<>();
  /** Set while an answer is on its way (the buttons show it and ignore taps). */
  public boolean sending;

  public CardDraft (Card card) {
    this.card = card;
    if (card.answered() && card.answer != null) {
      selected.addAll(card.answer.selected);
      option = card.answer.option;
      for (Card.Field f : card.fields) {
        Object v = card.answer.values.has(f.id) ? Card.value(f.type, card.answer.values.opt(f.id)) : f.value;
        if (v != null) values.put(f.id, v);
      }
    } else {
      for (Card.Item it : card.items) if (it.checked) selected.add(it.id);
      for (Card.Field f : card.fields) {
        Object v = f.value;
        if (v == null && Card.TOGGLE.equals(f.type)) v = Boolean.FALSE;
        if (v != null) values.put(f.id, v);
      }
    }
  }

  // ------------------------------------------------------------------ process-wide drafts

  private static final Map<String, CardDraft> drafts = new HashMap<>();

  /**
   * The draft for [card]: the same one while the card stays the same card in the same state, a fresh one when it
   * is new or got answered (then it is the answer).
   */
  public static synchronized CardDraft of (Card card) {
    CardDraft d = drafts.get(card.id);
    if (d == null || d.card.answered() != card.answered() || (card.answered() && !d.card.json.equals(card.json))) {
      d = new CardDraft(card);
      drafts.put(card.id, d);
    }
    return d;
  }

  public static synchronized void forgetAll () {
    drafts.clear();
  }

  // ------------------------------------------------------------------ state

  public boolean frozen () {
    return card.answered();
  }

  public boolean isChecked (String itemId) {
    return selected.contains(itemId);
  }

  public Set<String> selected () {
    return java.util.Collections.unmodifiableSet(selected);
  }

  public String option () {
    return option;
  }

  public Object value (String fieldId) {
    return values.get(fieldId);
  }

  public int count () {
    return selected.size();
  }

  /** Ticks or unticks an item; false when the card is frozen or the item unknown. */
  public boolean toggle (String itemId) {
    if (frozen() || sending || !hasItem(itemId)) return false;
    if (!selected.remove(itemId)) selected.add(itemId);
    return true;
  }

  /** All (true) or none (false). */
  public boolean setAll (boolean all) {
    if (frozen() || sending) return false;
    selected.clear();
    if (all) for (Card.Item it : card.items) selected.add(it.id);
    return true;
  }

  public boolean pick (String optionId) {
    if (frozen() || sending || card.option(optionId) == null) return false;
    option = optionId;
    return true;
  }

  /** Sets a field: String for text/date/time/datetime, Double for number, Boolean for toggle; null clears it. */
  public boolean set (String fieldId, Object value) {
    Card.Field f = card.field(fieldId);
    if (frozen() || sending || f == null) return false;
    Object v = Card.value(f.type, value);
    if (v instanceof String && ((String) v).isEmpty()) v = null;
    if (v instanceof Double && Card.NUMBER.equals(f.type)) v = clamp(f, (Double) v);
    if (v == null) values.remove(fieldId); else values.put(fieldId, v);
    return true;
  }

  /** The − / + of a number field: one step (default 1) within min..max. */
  public boolean step (String fieldId, int direction) {
    Card.Field f = card.field(fieldId);
    if (f == null || !Card.NUMBER.equals(f.type)) return false;
    Object cur = values.get(fieldId);
    double base = cur instanceof Double ? (Double) cur : f.min != null ? f.min - (direction > 0 ? stepOf(f) : 0) : 0;
    double next = base + direction * stepOf(f);
    Double clamped = clamp(f, next);
    if (cur instanceof Double && clamped.equals(cur)) return false;
    return set(fieldId, clamped);
  }

  public boolean canStep (String fieldId, int direction) {
    Card.Field f = card.field(fieldId);
    if (f == null || frozen() || sending) return false;
    Object cur = values.get(fieldId);
    if (!(cur instanceof Double)) return true;
    double v = (Double) cur;
    return direction > 0 ? f.max == null || v + stepOf(f) <= f.max + 1e-9 : f.min == null || v - stepOf(f) >= f.min - 1e-9;
  }

  private static double stepOf (Card.Field f) {
    return f.step != null && f.step > 0 ? f.step : 1;
  }

  private static Double clamp (Card.Field f, double v) {
    if (f.min != null && v < f.min) v = f.min;
    if (f.max != null && v > f.max) v = f.max;
    return v;
  }

  private boolean hasItem (String itemId) {
    for (Card.Item it : card.items) if (it.id.equals(itemId)) return true;
    return false;
  }

  // ------------------------------------------------------------------ validation

  /** Why the card cannot be sent yet (shown as a toast), or null when it can. */
  public String problem (boolean ru) {
    if (frozen()) return ru ? "Уже отвечено" : "Already answered";
    switch (card.kind) {
      case Card.CHOICE:
        return option.isEmpty() ? (ru ? "Выберите вариант" : "Pick one first") : null;
      case Card.CHECKLIST: {
        int n = selected.size();
        if (n < card.minCount()) return ru ? "Отметьте хотя бы " + card.minCount() : "Tick at least " + card.minCount();
        if (n > card.maxCount()) return ru ? "Не больше " + card.maxCount() : "Tick at most " + card.maxCount();
        return null;
      }
      case Card.FORM:
        for (Card.Field f : card.fields) {
          Object v = values.get(f.id);
          if (f.required && v == null) return (ru ? "Заполните: " : "Fill in: ") + f.label;
          if (v instanceof Double && ((f.min != null && (Double) v < f.min) || (f.max != null && (Double) v > f.max))) {
            return (ru ? "Вне диапазона: " : "Out of range: ") + f.label;
          }
        }
        return null;
      default:
        return null;
    }
  }

  public boolean canSubmit () {
    return !sending && problem(false) == null;
  }

  // ------------------------------------------------------------------ texts

  /** The submit button: "Archive 31" for a checklist (the live count), the label otherwise. */
  public String submitText (boolean ru) {
    String label = card.submitLabel(ru);
    return Card.CHECKLIST.equals(card.kind) ? label + " " + selected.size() : label;
  }

  /** "31 of 40 selected". */
  public String countText (boolean ru) {
    return ru ? "Выбрано " + selected.size() + " из " + card.items.size() : selected.size() + " of " + card.items.size() + " selected";
  }

  /** The owner's answer bubble as the gateway words it (docs/API.md): what this draft would send. */
  public String summary (String action, boolean ru) {
    if (Card.ACTION_CANCEL.equals(action)) return "✕ " + card.cancelLabel(ru);
    if (Card.ACTION_OPTION.equals(action)) {
      Card.Option o = card.option(option);
      return o != null ? o.label : "";
    }
    switch (card.kind) {
      case Card.CHOICE: {
        Card.Option o = card.option(option);
        return o != null ? o.label : "";
      }
      case Card.CHECKLIST:
        return "✓ " + card.submitLabel(ru) + " " + selected.size() + " of " + card.items.size();
      default:
        return "✓ " + card.submitLabel(ru);
    }
  }

  /** The answer body without clientId: {action, option?, selected?, values?}. */
  public JSONObject answerBody (String action) {
    JSONObject o = new JSONObject();
    try {
      o.put("action", action);
      if (Card.ACTION_CANCEL.equals(action)) return o;
      switch (card.kind) {
        case Card.BUTTONS:
        case Card.CHOICE:
          o.put("action", Card.ACTION_OPTION.equals(action) || Card.BUTTONS.equals(card.kind) ? Card.ACTION_OPTION : action);
          o.put("option", option);
          break;
        case Card.CHECKLIST: {
          JSONArray ids = new JSONArray();
          for (Card.Item it : card.items) if (selected.contains(it.id)) ids.put(it.id); // in the card's order
          o.put("selected", ids);
          break;
        }
        case Card.FORM: {
          JSONObject vals = new JSONObject();
          for (Card.Field f : card.fields) {
            Object v = values.get(f.id);
            if (v == null) continue;
            if (v instanceof Double) {
              double d = (Double) v;
              if (d == Math.rint(d) && Math.abs(d) < 1e15) vals.put(f.id, (long) d); else vals.put(f.id, d);
            } else {
              vals.put(f.id, v);
            }
          }
          o.put("values", vals);
          break;
        }
        default:
          break;
      }
    } catch (JSONException ignored) { }
    return o;
  }

  /**
   * The client id of an answer: the same answer to the same card always gets the same id, so a retry after a lost
   * response is answered by the gateway with the first result instead of a second answer (idempotent per clientId).
   */
  public static String clientId (String cardId, JSONObject body) {
    String s = cardId + "|" + body.toString();
    long h = 1125899906842597L;
    for (int i = 0; i < s.length(); i++) h = 31 * h + s.charAt(i);
    return "card-" + Long.toHexString(h);
  }

  // ------------------------------------------------------------------ field display

  /** What a field shows: its value in the owner's words ("4", "Thu 6 · 20:30", "On"), or "" when empty. */
  public String display (Card.Field f, Locale locale) {
    Object v = values.get(f.id);
    if (v == null) return "";
    switch (f.type) {
      case Card.NUMBER: {
        double d = (Double) v;
        return d == Math.rint(d) ? Long.toString((long) d) : Double.toString(d);
      }
      case Card.TOGGLE:
        return Boolean.TRUE.equals(v) ? "On" : "Off";
      case Card.DATE:
      case Card.TIME:
      case Card.DATETIME:
        return when(f.type, v.toString(), locale);
      default:
        return v.toString();
    }
  }

  /** "2026-11-06" → "Thu 6", "20:30" → "20:30", "2026-11-06T20:30" → "Thu 6 · 20:30"; unparsable values as they are. */
  static String when (String type, String value, Locale locale) {
    int[] d = parseWhen(value);
    if (d == null) return value;
    String time = d[3] >= 0 ? String.format(Locale.ROOT, "%02d:%02d", d[3], d[4]) : "";
    if (Card.TIME.equals(type)) return time.isEmpty() ? value : time;
    if (d[0] < 0) return value;
    Calendar c = Calendar.getInstance();
    c.clear();
    c.set(d[0], d[1] - 1, d[2]);
    String day = c.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, locale) + " " + d[2];
    Calendar now = Calendar.getInstance();
    if (now.get(Calendar.YEAR) != d[0]) day += " " + c.getDisplayName(Calendar.MONTH, Calendar.SHORT, locale) + " " + d[0];
    return Card.DATETIME.equals(type) && !time.isEmpty() ? day + " · " + time : day;
  }

  /** [year, month 1-12, day, hour, minute] from "YYYY-MM-DD", "HH:MM" or "YYYY-MM-DDTHH:MM" (-1 for parts not there). */
  public static int[] parseWhen (String value) {
    if (value == null) return null;
    int[] r = {-1, -1, -1, -1, -1};
    try {
      String date = value, time = null;
      int t = value.indexOf('T');
      if (t >= 0) {
        date = value.substring(0, t);
        time = value.substring(t + 1);
      } else if (value.contains(":")) {
        date = null;
        time = value;
      }
      if (date != null) {
        String[] p = date.split("-");
        if (p.length != 3) return null;
        r[0] = Integer.parseInt(p[0]);
        r[1] = Integer.parseInt(p[1]);
        r[2] = Integer.parseInt(p[2]);
      }
      if (time != null) {
        String[] p = time.split(":");
        if (p.length < 2) return null;
        r[3] = Integer.parseInt(p[0]);
        r[4] = Integer.parseInt(p[1]);
      }
      return r;
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /** The protocol's value for a picked date/time: "YYYY-MM-DD", "HH:MM" or "YYYY-MM-DDTHH:MM". */
  public static String format (String type, int year, int month, int day, int hour, int minute) {
    String d = String.format(Locale.ROOT, "%04d-%02d-%02d", year, month, day);
    String t = String.format(Locale.ROOT, "%02d:%02d", hour, minute);
    return Card.DATE.equals(type) ? d : Card.TIME.equals(type) ? t : d + "T" + t;
  }
}

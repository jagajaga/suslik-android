// SPDX-License-Identifier: GPL-3.0-or-later
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Owner controls. Only use the ticket from the link. All requests stay on the signed-in gateway. */
public final class AiAccount {
  public static final String ID = "suslik-ai";
  public static final String CONTROL = Connect.BASE + "/ai";
  public static final String ENTRY = Connect.BASE + "/ext/" + ID;

  public enum Mode {
    CLAUDE("claude", "Claude", "Opus with your Claude subscription"),
    CODEX("codex", "Codex", "Your ChatGPT subscription"),
    CLAUDE_KEY("claude-key", "Claude API key", "Billed separately by Anthropic"),
    CODEX_KEY("codex-key", "Codex API key", "Billed separately by OpenAI");

    public final String id, title, detail;
    Mode (String id, String title, String detail) {
      this.id = id;
      this.title = title;
      this.detail = detail;
    }
    public boolean paid () { return id.endsWith("-key"); }
    static Mode parse (String id) {
      for (Mode mode : values()) if (mode.id.equals(id)) return mode;
      return null;
    }
  }

  public static String ticket (String token) {
    return token != null && token.matches("[A-Za-z0-9_-]{43}") ? token : null;
  }

  public static String entry (JSONObject extension) {
    if (extension == null || !ID.equals(extension.optString("id"))) return null;
    JSONObject link = extension.optJSONObject("link");
    String url = link == null ? "" : link.optString("url");
    int hash = url.indexOf('#');
    if (!url.startsWith("https://") || hash < 0 || !url.substring(0, hash).endsWith(CONTROL)) return null;
    return ticket(url.substring(hash + 1));
  }

  private static List<Mode> modes (JSONArray list) {
    List<Mode> result = new ArrayList<>();
    if (list != null) for (int i = 0; i < list.length(); i++) {
      Mode mode = Mode.parse(list.optString(i));
      if (mode != null && !result.contains(mode)) result.add(mode);
    }
    return result;
  }

  /** A switch stays pending until the server supplies a fresh status. Older servers only returned busy. */
  public static final class Status {
    public AiAccount account;
    public boolean busy;
    public Mode target;

    public void start (String operation, Mode mode) {
      busy = true;
      target = "use".equals(operation) ? mode : null;
    }

    public void update (JSONObject data) {
      busy = data.has("busy");
      if (data.has("ready")) account = new AiAccount(data);
      if (!"use".equals(data.optString("busy"))) target = null;
      else if (data.has("target")) target = Mode.parse(data.optString("target"));
    }
  }

  public final Mode selected, chat;
  public final List<Mode> connected, order;
  public final boolean hasCircle;
  public boolean enabled, limits, outages, paid;

  public AiAccount (JSONObject status) {
    selected = Mode.parse(status.optString("selected"));
    chat = Mode.parse(status.optString("chat"));
    connected = modes(status.optJSONArray("ready"));
    JSONObject r = status.optJSONObject("circle");
    hasCircle = r != null;
    if (r == null) r = new JSONObject();
    order = modes(r.optJSONArray("order"));
    enabled = r.optBoolean("enabled");
    limits = r.optBoolean("limits", true);
    outages = r.optBoolean("outages");
    paid = hasKeys() && r.optBoolean("paid");
  }

  public AiAccount (AiAccount from) {
    selected = from.selected;
    chat = from.chat;
    connected = new ArrayList<>(from.connected);
    order = new ArrayList<>(from.order);
    hasCircle = from.hasCircle;
    enabled = from.enabled;
    limits = from.limits;
    outages = from.outages;
    paid = from.paid;
    if (order.isEmpty() && selected != null) add(selected);
  }

  public boolean hasKeys () {
    for (Mode mode : order) if (mode.paid()) return true;
    return false;
  }

  public void add (Mode mode) {
    if (connected.contains(mode) && !order.contains(mode)) {
      if (mode.paid()) paid = false;
      order.add(mode);
    }
  }

  public String problem () {
    if (!enabled) return null;
    if (selected == null) return "Choose one account for all tasks first.";
    if (!order.contains(selected)) return "Include the active account in the circle.";
    if (order.size() < 2) return "Add at least two connected accounts.";
    if (!connected.containsAll(order)) return "Remove or reconnect unavailable accounts.";
    if (!limits && !outages) return "Choose when to switch.";
    if (hasKeys() && !paid) return "Allow API charges or remove the API keys.";
    return null;
  }

  public JSONObject circle () throws org.json.JSONException {
    if (problem() != null) throw new IllegalStateException(problem());
    JSONArray list = new JSONArray();
    for (Mode mode : order) list.put(mode.id);
    return new JSONObject().put("order", list).put("enabled", enabled).put("limits", limits)
      .put("outages", outages).put("paid", hasKeys() && paid);
  }
}

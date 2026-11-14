/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The offline demo's Secrets & payments (the gateway's /api/v1/secure, suslik selfadmin/appops.py): the same
 * view and answers, kept in memory. It does not verify signatures (the demo phone has no fingerprint), but it does
 * refuse a change that should be signed and came without a signature, and one from a phone that is not set up.
 */
public final class DemoSecure {
  private DemoSecure () { }

  public static final String CODE = "123456";
  private static final Pattern RESULT = Pattern.compile("^/api/v1/secure/ops/([a-f0-9]{16,32})$");
  private static JSONObject state;

  public static synchronized void reset () {
    state = null;
  }

  private static JSONObject s () {
    if (state == null) state = seed(System.currentTimeMillis() / 1000);
    return state;
  }

  static JSONObject seed (long now) {
    try {
      JSONArray secrets = new JSONArray()
        .put(secret("ANTHROPIC_API_KEY", "The assistant's model (Claude). Format: sk-ant-…", true, true))
        .put(secret("TELEGRAM_BOT_TOKEN", "The Telegram bot you write to, from @BotFather", true, true))
        .put(secret("OPENAI_API_KEY", "Speech to text and image understanding", false, true))
        .put(secret("ELEVENLABS_API_KEY", "Read aloud voices", false, true))
        .put(secret("DEEPSEEK_API_KEY", "The cheap model for background summaries", false, false))
        .put(secret("LIGHTRAG_API_KEY", "Answers from your Obsidian vault", false, false));
      JSONArray google = new JSONArray()
        .put(new JSONObject().put("label", "personal").put("email", "REDACTED").put("linked", true).put("linked_at", now - 40 * 86400))
        .put(new JSONObject().put("label", "work").put("email", "me@work.example").put("linked", false).put("linked_at", now - 90 * 86400));
      JSONArray grants = new JSONArray()
        .put(new JSONObject().put("id", "a1b2c3d4").put("kind", "job.run:health-summary").put("created", now - 12 * 86400).put("uses", 9))
        .put(new JSONObject().put("id", "e5f6a7b8").put("kind", "restart:graph-tools").put("created", now - 3 * 86400).put("uses", 2));
      JSONArray log = new JSONArray()
        .put(attempt(now - 3600, "PAY-RF5P", "paid", "https://shop.example.org", "30.00", "paid", ""))
        .put(attempt(now - 4000, "PAY-PVKH", "refused", "https://shop.example.org", "30.00", "refused", "no_pay_button"))
        .put(attempt(now - 86400 * 2, "PAY-7Q3K", "paid", "https://www.acme.example", "25.00", "paid", ""))
        .put(attempt(now - 86400 * 4, "PAY-K2MZ", "refused", "https://shop.example.com", "420.00", "refused", "over_limit"))
        .put(attempt(now - 86400 * 6, "", "settings", "", "", "settings", ""));
      JSONObject payments = new JSONObject().put("enabled", true)
        .put("card", new JSONObject().put("brand", "Visa").put("last4", "4242").put("exp", "12/30"))
        .put("limits", new JSONObject().put("per_payment", "200.00").put("monthly", "400.00").put("currency", "EUR"))
        .put("spent", 60.0).put("log", log);
      JSONArray pending = new JSONArray()
        .put(new JSONObject().put("id", "c0de0000000000000001").put("verb", "code.apply").put("tier", "high")
          .put("sentence", "Change my own code: Reply in the language the owner wrote in")
          .put("reason", "You asked me to stop answering in English when you write in Russian.")
          .put("expires", now + 25 * 60).put("digest", "d1")
          .put("summary", new JSONObject().put("title", "Reply in the language the owner wrote in").put("diffstat", "+6 -1")
            .put("files", new JSONObject().put("openclaw/workspace/AGENTS.md", "+6 -1")))
          .put("diff", DIFF))
        .put(new JSONObject().put("id", "5e7f000000000000000a").put("verb", "restart").put("tier", "low")
          .put("sentence", "Restart the service graph-tools")
          .put("reason", "The knowledge graph stopped answering 10 minutes ago.")
          .put("expires", now + 18 * 60).put("digest", "d2"));
      return new JSONObject().put("available", true).put("generated", now).put("devices", new JSONArray())
        .put("secrets", secrets).put("google", google).put("grants", grants).put("payments", payments)
        .put("selfadmin", new JSONObject().put("enabled", true).put("locked", false).put("pending", pending));
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  static final String DIFF = "diff --git a/openclaw/workspace/AGENTS.md b/openclaw/workspace/AGENTS.md\n"
    + "--- a/openclaw/workspace/AGENTS.md\n+++ b/openclaw/workspace/AGENTS.md\n@@ -12,7 +12,12 @@ ## Language\n"
    + " Write like a person, not a report.\n-Answer in English unless asked otherwise.\n"
    + "+Answer in the language of his last message:\n+- Russian when he writes in Russian,\n+- English when he writes in English,\n"
    + "+- keep names, code and quotes as they are.\n+Never switch in the middle of a reply.\n+If unsure, ask once.\n"
    + " Short paragraphs; no headings for a two-line answer.\n";

  private static JSONObject secret (String key, String desc, boolean required, boolean set) throws JSONException {
    return new JSONObject().put("key", key).put("description", desc).put("required", required).put("set", set);
  }

  private static JSONObject attempt (long at, String ref, String event, String site, String amount, String result, String why) throws JSONException {
    JSONObject o = new JSONObject().put("at", at).put("event", event).put("result", result);
    if (!ref.isEmpty()) o.put("ref", ref);
    if (!site.isEmpty()) o.put("site", site);
    if (!amount.isEmpty()) o.put("amount", amount).put("currency", "EUR");
    if (!why.isEmpty()) o.put("why", why);
    return o;
  }

  /** The gateway's /api/v1/secure routes; null for any other path. */
  public static synchronized String route (String method, String path, String json) {
    if (path == null || !path.startsWith("/api/v1/secure")) return null;
    try {
      if ("GET".equals(method) && "/api/v1/secure".equals(path)) return s().toString();
      Matcher m = RESULT.matcher(path);
      if ("GET".equals(method) && m.matches()) return new JSONObject().put("id", m.group(1)).put("state", "pending").toString();
      if ("POST".equals(method) && "/api/v1/secure/ops".equals(path)) return op(new JSONObject(json));
    } catch (JSONException e) {
      return "{\"state\":\"done\",\"ok\":false,\"message\":\"bad request\"}";
    }
    return null;
  }

  private static String op (JSONObject body) throws JSONException {
    JSONObject p = new JSONObject(body.getString("payload"));
    String op = p.getString("op"), id = p.getString("id"), key = body.optString("key");
    JSONObject a = p.optJSONObject("args");
    if (a == null) a = new JSONObject();
    JSONObject view = s();
    String message;
    boolean ok = true;
    if (SecureOps.needsSignature(op) && body.optString("sig").isEmpty()) {
      ok = false;
      message = "not signed";
    } else if ("device.enroll".equals(op)) {
      if (!CODE.equals(a.optString("code"))) {
        ok = false;
        message = "not set up: wrong code";
      } else {
        view.getJSONArray("devices").put(new JSONObject().put("id", SecureOps.fingerprint(key)).put("name", a.optString("name", "phone"))
          .put("enrolled", System.currentTimeMillis() / 1000));
        message = "This phone is set up.";
      }
    } else if (SecureOps.needsSignature(op) && !SecureOps.enrolled(view, SecureOps.fingerprint(key))) {
      ok = false;
      message = "this phone is not set up for changes; set it up with your code first";
    } else {
      message = apply(view, op, a);
      if (message.startsWith("!")) {
        ok = false;
        message = message.substring(1);
      }
    }
    return new JSONObject().put("id", id).put("state", "done").put("ok", ok).put("message", message).toString();
  }

  private static String apply (JSONObject view, String op, JSONObject a) throws JSONException {
    JSONObject pay = view.getJSONObject("payments");
    switch (op) {
      case "secret.set":
      case "secret.clear": {
        JSONObject sec = find(view.getJSONArray("secrets"), "key", a.optString("key"));
        if (sec == null) return "!no such secret";
        boolean set = "secret.set".equals(op);
        if (set && a.optString("value").isEmpty()) return "!that value cannot be saved";
        sec.put("set", set);
        return set ? "Saved. The assistant restarts with it in a minute." : "Removed. The assistant restarts in a minute.";
      }
      case "google.unlink":
        return remove(view.getJSONArray("google"), "label", a.optString("label")) ? "Unlinked." : "!no such account";
      case "grant.revoke":
        return remove(view.getJSONArray("grants"), "id", a.optString("grant")) ? "Permission removed." : "!no such permission";
      case "card.save": {
        JSONObject c = a.optJSONObject("card");
        String number = c == null ? "" : CardCheck.digits(c.optString("number"));
        if (c == null || !CardCheck.numberOk(number)) return "!that card number is not valid";
        pay.put("card", new JSONObject().put("brand", CardCheck.brand(number)).put("last4", number.substring(number.length() - 4))
          .put("exp", CardCheck.formatExp(c.optString("exp"))));
        return "Saved.";
      }
      case "card.delete":
        pay.put("card", JSONObject.NULL).put("enabled", false);
        return "Card deleted; payments are OFF.";
      case "pay.limits": {
        JSONObject l = pay.getJSONObject("limits");
        for (String k : new String[] {"per_payment", "monthly"}) {
          if (!a.has(k)) continue;
          String v = a.optString(k).replace(',', '.');
          if (!v.matches("\\d{1,6}(\\.\\d{1,2})?")) return "!limits are amounts like 200 or 49.90";
          l.put(k, String.format(java.util.Locale.ROOT, "%.2f", Double.parseDouble(v)));
        }
        return "Saved.";
      }
      case "pay.on":
        if (pay.isNull("card")) return "!add a card first";
        pay.put("enabled", true);
        return "Payments are ON.";
      case "pay.off":
        pay.put("enabled", false);
        return "Payments are OFF.";
      case "approval.approve":
      case "approval.deny": {
        JSONArray pending = view.getJSONObject("selfadmin").getJSONArray("pending");
        JSONObject r = find(pending, "id", a.optString("id"));
        if (r == null) return "!nothing like that is waiting (decided or expired)";
        if (!r.optString("digest").equals(a.optString("digest"))) return "!not done (rejected)";
        remove(pending, "id", a.optString("id"));
        return "approval.approve".equals(op) ? "Approved and done." : "Denied.";
      }
      case "device.forget":
        return remove(view.getJSONArray("devices"), "id", a.optString("device")) ? "This phone can no longer make changes." : "!no such phone";
      default:
        return "!unknown change";
    }
  }

  private static JSONObject find (JSONArray list, String field, String value) {
    for (int i = 0; i < list.length(); i++) {
      JSONObject o = list.optJSONObject(i);
      if (o != null && value.equals(o.optString(field))) return o;
    }
    return null;
  }

  private static boolean remove (JSONArray list, String field, String value) {
    for (int i = 0; i < list.length(); i++) {
      JSONObject o = list.optJSONObject(i);
      if (o != null && value.equals(o.optString(field))) {
        list.remove(i);
        return true;
      }
    }
    return false;
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The offline demo's /api/v1/secrets: the gateway's answers (docs/API.md "Secrets") with sample data, kept in memory.
 * It checks what the gateway checks (owner device, signature by a set-up key, 5 minutes, nonce once, the 6-digit code
 * for set-up) and plays the host's apply: staged, applying, applied. It keeps the last 4 of a value, never the value.
 */
// feature: settings.secrets
public final class DemoSecrets implements SecretsClient.Transport {
  public static final DemoSecrets INSTANCE = new DemoSecrets();
  public static final String CODE = "123456";
  /** The demo's signed-in device (thisDevice.id): what every payload must name. */
  public static final long DEVICE = 42;

  /** The host's screenshot of the shop page (the app sets it from its assets); null = none. */
  public static volatile byte[] shot;
  /** Tests move time. */
  static volatile LongSupplier clock = System::currentTimeMillis;

  private JSONObject overview, payments, selfadmin;
  private final Map<String, JSONObject> changes = new HashMap<>();
  private final Map<String, Long> stagedAt = new HashMap<>();
  private final Map<String, JSONObject> staged = new HashMap<>();
  private final Set<String> nonces = new HashSet<>();
  private String deviceName = "Pixel 6";
  /** A server set up from the setup page: only API keys (`only: ["keys"]`), payments and self-administration unpublished. */
  private boolean onlyKeys;

  private DemoSecrets () { }

  public synchronized void reset () {
    overview = null;
    payments = null;
    selfadmin = null;
    changes.clear();
    stagedAt.clear();
    staged.clear();
    nonces.clear();
    onlyKeys = false;
  }

  /** suslik://settings/demo-secrets-only-keys: answer as a server set up from the setup page does (`only: ["keys"]`). */
  public synchronized void setOnlyKeys (boolean on) {
    onlyKeys = on;
  }

  /** The demo's Google setup from scratch (suslik://settings/demo-google-fresh): [key] not set. */
  public synchronized void markUnset (String key) {
    try {
      seed();
      JSONArray a = overview.getJSONArray("secrets");
      for (int i = 0; i < a.length(); i++) {
        JSONObject k = a.getJSONObject(i);
        if (key.equals(k.optString("key"))) k.put("set", false).put("last4", JSONObject.NULL);
      }
      overview.getJSONObject("google").put("configured", false);
    } catch (JSONException ignored) { }
  }

  /** The demo's shortcut for a key set on the server (suslik://settings/demo-connect-whatsapp-key): set, with these last 4. */
  public synchronized void markSet (String key, String last4) {
    try {
      seed();
      JSONArray a = overview.getJSONArray("secrets");
      for (int i = 0; i < a.length(); i++) {
        JSONObject k = a.getJSONObject(i);
        if (key.equals(k.optString("key"))) k.put("set", true).put("last4", last4).put("changed", changed(now() / 1000, "host"));
      }
    } catch (JSONException ignored) { }
  }

  /** Whether [key] has a value now (the demo's Connections asks, as the connector reads secrets.env). */
  public synchronized boolean isSet (String key) {
    try {
      seed();
      JSONArray a = overview.getJSONArray("secrets");
      for (int i = 0; i < a.length(); i++) {
        JSONObject k = a.getJSONObject(i);
        if (key.equals(k.optString("key"))) return k.optBoolean("set");
      }
    } catch (JSONException ignored) { }
    return false;
  }

  /** The demo phone's key set up for changes, as device.enroll would (the Backups captures sign with it). */
  public synchronized void enrol (String keyB64, String name) {
    try {
      seed();
      JSONArray devices = overview.getJSONArray("devices");
      remove(devices, "id", Secrets.keyId(keyB64));
      devices.put(new JSONObject().put("id", Secrets.keyId(keyB64)).put("name", name).put("enrolled", now() / 1000));
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  public synchronized void setDeviceName (String name) {
    if (name != null && !name.isEmpty()) deviceName = name;
  }

  private long now () {
    return clock.getAsLong();
  }

  private void seed () throws JSONException {
    if (overview != null) return;
    long s = now() / 1000;
    JSONArray secrets = new JSONArray()
      .put(secret("ANTHROPIC_API_KEY", "The assistant's model (Claude). Every reply goes through it.", true, "aaa1", "starts with sk-ant-", "^sk-ant-", true)
        .put("changed", changed(s - 12 * 86400, "web:adrian")))
      .put(secret("OPENAI_API_KEY", "Speech to text, image understanding and the embeddings of your notes.", false, "bbb2", "starts with sk-", "^sk-", true)
        .put("changed", changed(s - 3 * 86400, "app:Pixel 9")))
      .put(secret("ELEVENLABS_API_KEY", "Read aloud voices in the apps.", false, null, "", "", true))
      .put(secret("TELEGRAM_BOT_TOKEN", "The Telegram bot you write to, from @BotFather.", false, null, "123456:ABC…", "^\\d+:[A-Za-z0-9_-]{30,}$", true))
      .put(secret("DEEPSEEK_API_KEY", "The cheap model for background summaries.", false, null, "", "", true))
      .put(secret("GOOGLE_OAUTH_CLIENT_ID", "Google Cloud OAuth client: lets you link Google accounts below.", false, "t.com", "ends with .apps.googleusercontent.com", "\\.apps\\.googleusercontent\\.com$", false))
      .put(secret("GOOGLE_OAUTH_CLIENT_SECRET", "The secret of that OAuth client.", false, "ccc3", "", "", false))
      .put(secret("GOOGLE_REFRESH_TOKEN_PERSONAL", "Google account «personal» (made by signing in with Google).", false, "ddd4", "", "", false).put("kind", "google_token"))
      .put(secret("SLACK_USER_TOKEN_LAKESIDE", "Slack «lakeside»: the User OAuth Token (xoxp-…).", false, "eee5", "xoxp-…", "^xoxp-[A-Za-z0-9-]{20,250}$", false).put("kind", "slack_user_token"))
      .put(secret("SLACK_CLIENT_ID_LAKESIDE", "Slack «lakeside»: the app's Client ID, for Slack sign-in.", false, null, "1234567890.1234567890", "^\\d+\\.\\d+$", false).put("kind", "slack_client_id"))
      .put(secret("SLACK_CLIENT_SECRET_LAKESIDE", "Slack «lakeside»: the app's Client Secret.", false, null, "32 characters 0-9 a-f", "^[0-9a-f]{32}$", false).put("kind", "slack_client_secret"))
      .put(secret("WHATSAPP_DECRYPTION_KEY", "The key of your WhatsApp backup (64 characters, 0-9 and a-f): WhatsApp ▸ Chats ▸ Chat backup ▸ End-to-end encrypted backup.", false, null, "64 characters, 0-9 and a-f", "^[\\s-]*(?:[0-9A-Fa-f][\\s-]*){64}$", false))
      // the demo's second WhatsApp phone (DemoConnect.demoPhones): its own backup key, as server PR #18 lists it
      .put(secret("WHATSAPP_DECRYPTION_KEY_447700900042", "The key of the WhatsApp backup of your phone ending in 0042 (64 characters, 0-9 and a-f). Without it, the main phone's key is tried.", false, null, "64 characters, 0-9 and a-f", "^[\\s-]*(?:[0-9A-Fa-f][\\s-]*){64}$", false))
      .put(secret("FIREFLIES_API_KEY", "Fireflies: meetings it recorded become notes (Settings ▸ Connections ▸ Add a service).", false, null, "", "", false))
      .put(secret("TEST_DUMMY_KEY", "Restarts nothing: for trying a change.", false, null, "", "", false));
    JSONObject google = new JSONObject().put("configured", true)
      .put("scopes", new JSONArray().put("calendar").put("gmail").put("tasks").put("contacts").put("docs").put("drive.file"))
      .put("connectUrl", "https://suslik.example.com/secure/secrets/?oauth=start&label={label}")
      .put("labelPattern", "^[a-z][a-z0-9_]{0,15}$").put("labelHint", "a-z, 0-9, _ (max 16)").put("needs", new JSONArray())
      .put("lastResult", new JSONObject().put("ok", true).put("message", "Google account «personal» linked: adrian@example.com").put("at", s - 40 * 86400))
      .put("accounts", new JSONArray()
        .put(new JSONObject().put("label", "personal").put("email", "adrian@example.com").put("linked", true).put("linkedAt", s - 40 * 86400)
          .put("tokenKey", "GOOGLE_REFRESH_TOKEN_PERSONAL").put("reloginUrl", "https://suslik.example.com/secure/secrets/?oauth=start&label=personal"))
        .put(new JSONObject().put("label", "work").put("email", "adrian@work.example").put("linked", false).put("linkedAt", s - 90 * 86400)
          .put("tokenKey", "GOOGLE_REFRESH_TOKEN_WORK").put("reloginUrl", "https://suslik.example.com/secure/secrets/?oauth=start&label=work")));
    JSONObject slack = new JSONObject()
      .put("createAppUrl", "https://api.slack.com/apps?new_app=1")
      .put("steps", new JSONArray()
        .put("Create the Slack app from the link (it asks only for the scopes the assistant uses).")
        .put("In the app: Install to Workspace, and allow it.")
        .put("Copy the User OAuth Token (xoxp-…) from OAuth & Permissions.")
        .put("Paste it in SLACK_USER_TOKEN_<NAME> and save: the host checks it with Slack and links the workspace."))
      .put("notNeeded", "Not needed: the app-level token (xapp-…) and the bot token (xoxb-…). You can revoke an app-level token you made.")
      .put("labelPattern", "^[a-z][a-z0-9_]{0,15}$").put("labelHint", "a-z, 0-9, _ (max 16)")
      .put("workspaces", new JSONArray().put(new JSONObject().put("label", "lakeside").put("linked", true).put("team", "Lakeside").put("user", "adrian")
        .put("linkedAt", s - 86400).put("scopes", 31).put("canWrite", true)
        .put("lastResult", new JSONObject().put("ok", true).put("message", "Slack «lakeside» linked: Lakeside/adrian, 31 scopes, write: yes").put("at", s - 86400))
        .put("connectUrl", JSONObject.NULL)
        .put("keys", new JSONObject().put("userToken", "SLACK_USER_TOKEN_LAKESIDE").put("clientId", "SLACK_CLIENT_ID_LAKESIDE").put("clientSecret", "SLACK_CLIENT_SECRET_LAKESIDE"))));
    overview = new JSONObject().put("generated", s).put("panelUrl", "https://suslik.example.com/secure/secrets/")
      .put("secrets", secrets).put("google", google).put("slack", slack)
      .put("apply", new JSONObject().put("state", "applied").put("at", s - 3 * 86400).put("keys", new JSONArray().put("OPENAI_API_KEY"))
        .put("message", "applied (the assistant restarted)").put("source", "app"))
      .put("devices", new JSONArray().put(new JSONObject().put("id", "5a1e0c7d9b2f4e61").put("name", "MacBook Pro").put("enrolled", s - 6 * 86400)))
      .put("stepUp", new JSONObject().put("windowSec", 300).put("unsigned", new JSONArray().put("pay.off").put("approval.deny").put("selfadmin.lock")).put("enroll", "totp"));

    payments = new JSONObject().put("published", true).put("enabled", true)
      .put("card", new JSONObject().put("brand", "Visa").put("last4", "4242").put("exp", "12/30").put("hasName", true).put("hasAddress", true).put("updatedAt", s - 20 * 86400))
      .put("limits", new JSONObject().put("perPayment", "200.00").put("monthly", "400.00").put("currency", "EUR"))
      .put("spent", "60.00")
      .put("lastChange", new JSONObject().put("ok", true).put("message", "Saved.").put("at", s - 6 * 86400))
      .put("attempts", new JSONArray()
        .put(attempt(s - 3600, "PAY-RF5P", "larchwood.example", "76.00", "paid", null, null))
        .put(attempt(s - 4000, "PAY-PVKH", "larchwood.example", "76.00", "refused", "no_pay_button", "no pay button was found on the page"))
        .put(attempt(s - 2 * 86400, "PAY-7Q3K", "www.fernbook.example", "25.00", "paid", null, null))
        .put(attempt(s - 4 * 86400, "PAY-K2MZ", "shop.example.com", "420.00", "refused", "total_over", "the total was higher than approved")));

    selfadmin = new JSONObject().put("published", true).put("enabled", true).put("locked", false).put("mode", "totp").put("enrolled", true)
      .put("pending", new JSONArray()
        .put(new JSONObject().put("id", "c0de00000000000000000001").put("verb", "code.apply").put("tier", "high").put("risk", "HIGH risk: read it twice")
          .put("sentence", "change its own code: reply in the language you wrote in")
          .put("args", new JSONObject().put("branch", "selfadmin/reply-language").put("commit", "4be1d07"))
          .put("reason", "You asked me to stop answering in English when you write in Russian.")
          .put("expires", s + 25 * 60).put("digest", "d1c0de").put("canAlways", false).put("error", JSONObject.NULL)
          .put("summary", new JSONObject().put("title", "Reply in the language the owner wrote in").put("diffstat", "1 file, +6 -1")
            .put("tests", "12 passed").put("commit", "4be1d07")
            .put("files", new JSONObject().put("openclaw/workspace/AGENTS.md", "the language rule"))
            .put("risk", new JSONArray().put("Changes how every reply starts.")))
          .put("hasDiff", true).put("purchase", JSONObject.NULL)
          .put("diffUrl", "/api/v1/secrets/selfadmin/c0de00000000000000000001/diff").put("shotUrl", JSONObject.NULL))
        .put(new JSONObject().put("id", "9a7e00000000000000000002").put("verb", "pay").put("tier", "high").put("risk", "HIGH risk: read it twice")
          .put("sentence", "pay €81.90 at larchwood.example")
          .put("args", new JSONObject().put("site", "larchwood.example").put("total", "81.90").put("currency", "EUR"))
          .put("reason", "You said “да, оплачивай” for the Larchwood order (2 items).")
          .put("expires", s + 9 * 60).put("digest", "d2pay").put("canAlways", false).put("error", "the first try found no pay button; the page was reloaded")
          .put("summary", JSONObject.NULL).put("hasDiff", false)
          .put("purchase", new JSONObject().put("site", "larchwood.example").put("url", "https://larchwood.example/checkouts/cn/7f3a")
            .put("button", "Pay now").put("amountSeen", true).put("amounts", new JSONArray().put("€76.00").put("€5.90").put("€81.90")).put("hasShot", true))
          .put("diffUrl", JSONObject.NULL).put("shotUrl", "/api/v1/secrets/selfadmin/9a7e00000000000000000002/shot"))
        .put(new JSONObject().put("id", "5e7f00000000000000000003").put("verb", "restart").put("tier", "low").put("risk", "low risk")
          .put("sentence", "restart the service graph-tools").put("args", new JSONObject().put("service", "graph-tools"))
          .put("reason", "The knowledge graph stopped answering 10 minutes ago.")
          .put("expires", s + 18 * 60).put("digest", "d3rst").put("canAlways", true).put("error", JSONObject.NULL)
          .put("summary", JSONObject.NULL).put("hasDiff", false).put("purchase", JSONObject.NULL).put("diffUrl", JSONObject.NULL).put("shotUrl", JSONObject.NULL))
        .put(new JSONObject().put("id", MODULE_FIX).put("verb", "module.build").put("module", DemoConnect.OWNER_MODULE_HUNG).put("tier", "low").put("risk", "low risk")
          .put("sentence", "rebuild homelab-mcp from its source").put("args", new JSONObject().put("name", DemoConnect.OWNER_MODULE_HUNG))
          .put("reason", "Home lab keeps starting processes it never ends; a fresh build from its source may fix it.")
          .put("expires", s + 40 * 60).put("digest", "d4mod").put("canAlways", false).put("error", JSONObject.NULL)
          .put("summary", JSONObject.NULL).put("hasDiff", false).put("purchase", JSONObject.NULL).put("diffUrl", JSONObject.NULL).put("shotUrl", JSONObject.NULL)))
      .put("grants", new JSONArray()
        .put(new JSONObject().put("id", "a1b2c3d4e5f60718").put("kind", "job.run:health-summary").put("uses", 9).put("created", s - 12 * 86400))
        .put(new JSONObject().put("id", "e5f6a7b8c9d00112").put("kind", "restart:memgraph").put("uses", 2).put("created", s - 3 * 86400)))
      .put("history", new JSONArray()
        .put("2026-11-18 21:40 approve restart:graph-tools by owner:phone")
        .put("2026-11-18 09:12 deny code.apply 3c1a… by owner:web")
        .put("2026-11-17 18:03 always job.run:health-summary by owner:web"));
  }

  /** The demo's waiting module fix (DemoConnect's hung module lists it in its care). */
  static final String MODULE_FIX = "40d0c0000000000000000004";

  static final String DIFF = "diff --git a/openclaw/workspace/AGENTS.md b/openclaw/workspace/AGENTS.md\n"
    + "--- a/openclaw/workspace/AGENTS.md\n+++ b/openclaw/workspace/AGENTS.md\n@@ -12,7 +12,12 @@ ## Language\n"
    + " Write like a person, not a report.\n-Answer in English unless asked otherwise.\n"
    + "+Answer in the language of his last message:\n+- Russian when he writes in Russian,\n+- English when he writes in English,\n"
    + "+- keep names, code and quotes as they are.\n+Never switch in the middle of a reply.\n+If unsure, ask once.\n"
    + " Short paragraphs; no headings for a two-line answer.\n";

  /**
   * What the apps call each key, as the connector's catalog says (scripts/connector.py KEYS). The keys a person adds
   * (a Google account's token, a Slack workspace's) and the test key have none, as from the web panel: their
   * description stands in for it.
   */
  static final java.util.Map<String, String> LABELS = new java.util.HashMap<>();
  static {
    LABELS.put("ANTHROPIC_API_KEY", "Anthropic API key");
    LABELS.put("OPENAI_API_KEY", "OpenAI API key");
    LABELS.put("ELEVENLABS_API_KEY", "ElevenLabs API key");
    LABELS.put("TELEGRAM_BOT_TOKEN", "Telegram bot token");
    LABELS.put("DEEPSEEK_API_KEY", "DeepSeek API key");
    LABELS.put("GOOGLE_OAUTH_CLIENT_ID", "Google OAuth client ID");
    LABELS.put("GOOGLE_OAUTH_CLIENT_SECRET", "Google OAuth client secret");
    LABELS.put("WHATSAPP_DECRYPTION_KEY", "WhatsApp backup key");
    LABELS.put("FIREFLIES_API_KEY", "Fireflies API key");
    LABELS.put("WHATSAPP_DECRYPTION_KEY_447700900042", "WhatsApp backup key (+0042)");
  }

  private static JSONObject secret (String key, String desc, boolean required, String last4, String hint, String pattern, boolean restarts) throws JSONException {
    return new JSONObject().put("key", key).put("label", LABELS.containsKey(key) ? LABELS.get(key) : "").put("description", desc).put("required", required).put("set", last4 != null)
      .put("last4", last4 == null ? JSONObject.NULL : last4).put("kind", "secret").put("restartsAssistant", restarts)
      .put("format", new JSONObject().put("hint", hint).put("pattern", pattern)).put("changed", JSONObject.NULL);
  }

  private static JSONObject changed (long at, String by) throws JSONException {
    return new JSONObject().put("at", at).put("by", by);
  }

  private static JSONObject attempt (long at, String ref, String site, String amount, String result, String why, String whyText) throws JSONException {
    return new JSONObject().put("at", at).put("ref", ref).put("site", site).put("amount", amount).put("currency", "EUR").put("result", result)
      .put("why", why == null ? JSONObject.NULL : why).put("whyText", whyText == null ? JSONObject.NULL : whyText);
  }

  // ---------------------------------------------------------------- routes

  private static final Pattern CHANGE = Pattern.compile("^/api/v1/secrets/changes/([a-f0-9]{16,32})$");
  private static final Pattern FILE = Pattern.compile("^/api/v1/secrets/selfadmin/([a-f0-9]{16,24})/(diff|shot)$");

  @Override
  public synchronized SecretsClient.Reply send (String method, String path, String body) {
    try {
      seed();
      settle();
      if ("GET".equals(method)) {
        switch (path) {
          case "/api/v1/secrets": {
            JSONObject o = new JSONObject(overview.toString());
            o.put("generated", now() / 1000).put("thisDevice", new JSONObject().put("id", DEVICE).put("name", deviceName));
            if (onlyKeys) {
              // A set-up server's connector store: its API keys only (no Google tokens or Slack keys among them). It runs
              // on a subscription, so no key is required (the server says which are: its AI provider's, a module's).
              JSONArray keys = new JSONArray(), all = o.getJSONArray("secrets");
              for (int i = 0; i < all.length(); i++) {
                if ("secret".equals(all.getJSONObject(i).optString("kind"))) keys.put(all.getJSONObject(i).put("required", false));
              }
              o.put("secrets", keys).put("only", new JSONArray().put("keys")).remove("slack");
              o.put("google", new JSONObject().put("configured", false).put("accounts", new JSONArray()));
            }
            return SecretsClient.Reply.json(200, o.toString());
          }
          case "/api/v1/secrets/payments": return SecretsClient.Reply.json(200, onlyKeys ? "{\"published\":false}" : payments.toString());
          case "/api/v1/secrets/selfadmin": return SecretsClient.Reply.json(200, onlyKeys ? "{\"published\":false}" : selfadmin.toString());
        }
        Matcher m = CHANGE.matcher(path);
        if (m.matches()) {
          JSONObject c = changes.get(m.group(1));
          return SecretsClient.Reply.json(200, (c != null ? c : new JSONObject().put("id", m.group(1)).put("state", "waiting")).toString());
        }
        m = FILE.matcher(path);
        if (m.matches()) {
          JSONObject p = find(selfadmin.getJSONArray("pending"), "id", m.group(1));
          if ("diff".equals(m.group(2)) && p != null && p.optBoolean("hasDiff")) {
            return new SecretsClient.Reply(200, "text/plain; charset=utf-8", DIFF.getBytes(StandardCharsets.UTF_8), null);
          }
          byte[] png = shot;
          if ("shot".equals(m.group(2)) && p != null && p.optJSONObject("purchase") != null && png != null) {
            return new SecretsClient.Reply(200, "image/png", png, null);
          }
          return error(404, "not_found", "No " + m.group(2) + " for this request (decided, expired or none)", 0);
        }
      } else if ("POST".equals(method) && "/api/v1/secrets/changes".equals(path)) {
        return submit(new JSONObject(body));
      }
      return error(404, "not_found", "not found", 0);
    } catch (JSONException e) {
      return error(400, "bad_request", "bad request", 0);
    }
  }

  private static SecretsClient.Reply error (int status, String code, String message, int retry) {
    try {
      JSONObject j = new JSONObject().put("error", message).put("code", code);
      if (retry > 0) j.put("retryAfterSec", retry);
      return new SecretsClient.Reply(status, "application/json", j.toString().getBytes(StandardCharsets.UTF_8), retry > 0 ? String.valueOf(retry) : null);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  static boolean verify (String payload, String keyB64, String sigB64) {
    try {
      PublicKey key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(keyB64)));
      Signature s = Signature.getInstance("SHA256withECDSA");
      s.initVerify(key);
      s.update(payload.getBytes(StandardCharsets.UTF_8));
      return s.verify(Base64.getDecoder().decode(sigB64));
    } catch (Exception e) {
      return false;
    }
  }

  private SecretsClient.Reply submit (JSONObject b) throws JSONException {
    String payload = b.optString("payload"), key = b.optString("key"), sig = b.has("sig") ? b.optString("sig") : null;
    String secret = b.has("secret") ? b.optString("secret") : null;
    JSONObject p;
    try {
      p = new JSONObject(payload);
    } catch (JSONException e) {
      return error(400, "bad_request", "bad request", 0);
    }
    String id = p.optString("id"), op = p.optString("op");
    JSONObject a = p.optJSONObject("args");
    if (!id.matches("[a-f0-9]{16,32}") || a == null || key.length() < 40) return error(400, "bad_request", "bad request", 0);
    if (!Secrets.OPS.contains(op)) return error(400, "unknown_op", "Unknown change '" + op + "'", 0);
    // A token travels beside the signed payload, only for connector.approve, and only with the hash the payload signs.
    if (secret != null && !"connector.approve".equals(op) && !"backup.key.confirm".equals(op) && !BackupDestination.OP.equals(op)) {
      return error(400, "bad_request", "secret is only for connector.approve, backup.key.confirm and backup.destination", 0);
    }
    if (op.startsWith("backup.key.") && a.length() > 0) return error(400, "bad_request", "The backup key's changes have no arguments", 0);
    if (BackupDestination.OP.equals(op) && (secret == null || a.has("secret") || !Secrets.sha256Hex(secret).equals(a.optString("secretHash")))) {
      return error(400, "bad_secret", "The secret key does not match its hash, or only one of the two came", 0);
    }
    if ("connector.approve".equals(op)) {
      boolean hash = a.has("secretHash");
      if (a.has("secret") || hash != (secret != null) || (hash && !Secrets.sha256Hex(secret).equals(a.optString("secretHash")))) {
        return error(400, "bad_secret", "The token does not match its hash, or only one of the two came", 0);
      }
    }
    if (p.optLong("device", -1) != DEVICE) return error(403, "wrong_device", "This change was signed for another signed-in device", 0);
    if (Math.abs(now() - p.optLong("ts")) > 300_000) return error(400, "step_up_expired", "This confirmation is too old; confirm again", 0);
    if (!p.optString("nonce").matches("[A-Za-z0-9_-]{16,64}")) return error(400, "bad_request", "bad request", 0);
    if ("device.enroll".equals(op)) {
      if (!a.optString("code").matches("[0-9]{6}")) return error(400, "bad_request", "Setting a device up needs the 6-digit code of your authenticator", 0);
      if (sig == null || !verify(payload, key, sig)) return error(401, "step_up_invalid", "The request is not signed by the key it brings", 0);
    } else if (Secrets.needsSignature(op) || sig != null) {
      if (sig == null) return error(401, "step_up_required", "Confirm on this device first (fingerprint, face or passcode)", 0);
      if (!Secrets.enrolled(overview, key)) return error(401, "device_not_enrolled", "This device is not set up for changes; set it up with your authenticator code first", 0);
      if (!verify(payload, key, sig)) return error(401, "step_up_invalid", "The confirmation does not match this change; confirm again", 0);
    }
    if (!nonces.add(p.optString("nonce")) || changes.containsKey(id)) return error(409, "replayed", "This confirmation was used already", 0);

    JSONObject out = new JSONObject().put("id", id).put("state", "done").put("at", now() / 1000);
    String message;
    try {
      message = apply(op, a, key, secret);
      out.put("ok", true).put("message", message);
      // the key goes to this device once: the change kept for later polls has no key (as secrets.js settles it)
      if ("backup.key.export".equals(op)) {
        changes.put(id, new JSONObject(out.toString()));
        return SecretsClient.Reply.json(200, out.put("key", DemoBackups.INSTANCE.export()).toString());
      }
      if (op.startsWith("secret.") || op.equals("google.unlink") || op.equals("slack.unlink")) {
        String k = op.equals("google.unlink") ? "GOOGLE_REFRESH_TOKEN_" + a.optString("label").toUpperCase(Locale.ROOT)
          : op.equals("slack.unlink") ? "SLACK_USER_TOKEN_" + a.optString("label").toUpperCase(Locale.ROOT) : a.optString("key");
        stagedAt.put(id, now());
        String v = "secret.set".equals(op) ? a.optString("value") : "";
        // Only the last 4 are kept (as status.json does), and only when the value is longer than 4.
        staged.put(id, new JSONObject().put("key", k).put("last4", v.length() > 4 ? v.substring(v.length() - 4) : (v.isEmpty() ? null : ""))
          .put("set", "secret.set".equals(op)));
        out.put("apply", new JSONObject().put("state", "staged").put("keys", new JSONArray().put(k)).put("at", now() / 1000).put("message", "waiting for the host to apply it"));
      }
    } catch (Refused e) {
      // the connector says "changed since he read it" at once, as the server does: 409 stale, nothing kept
      if ("stale".equals(e.code)) return error(409, "stale", e.getMessage(), 0);
      out.put("ok", false).put("message", e.getMessage());
      if (!e.code.isEmpty()) out.put("code", e.code);
    }
    changes.put(id, out);
    return SecretsClient.Reply.json(200, out.toString());
  }

  private static final class Refused extends Exception {
    final String code;
    Refused (String message) { this(message, ""); }
    Refused (String message, String code) {
      super(message);
      this.code = code;
    }
  }

  /** Staged secret changes move on with time: staged → applying (0.5 s) → applied (restarting keys after 4 s, others 2.5 s). */
  private void settle () throws JSONException {
    for (Map.Entry<String, Long> e : new HashMap<>(stagedAt).entrySet()) {
      JSONObject c = changes.get(e.getKey());
      JSONObject s = staged.get(e.getKey());
      if (c == null || s == null) continue;
      JSONObject sec = Secrets.secret(overview, s.getString("key"));
      boolean restarts = sec != null && sec.optBoolean("restartsAssistant");
      long age = now() - e.getValue();
      JSONObject a = c.getJSONObject("apply");
      if (age >= (restarts ? 4000 : 2500)) {
        a.put("state", "applied").put("at", now() / 1000).put("message", restarts ? "applied (the assistant restarted)" : "applied (nothing restarted)");
        if (sec != null) {
          sec.put("set", s.getBoolean("set")).put("last4", s.optString("last4", "").isEmpty() ? JSONObject.NULL : s.getString("last4"))
            .put("changed", changed(now() / 1000, "app:" + deviceName));
        } else if (s.getBoolean("set")) { // a new Slack workspace's key
          overview.getJSONArray("secrets").put(secret(s.getString("key"), "", false, s.optString("last4", "····"), "", "", false)
            .put("kind", kindOf(s.getString("key"))).put("changed", changed(now() / 1000, "app:" + deviceName)));
        }
        overview.put("apply", new JSONObject().put("state", "applied").put("at", now() / 1000).put("keys", a.getJSONArray("keys"))
          .put("message", a.getString("message")).put("source", "app"));
        stagedAt.remove(e.getKey());
        staged.remove(e.getKey());
      } else if (age >= 500) {
        a.put("state", "applying").put("message", restarts ? "restarting the assistant" : "applying");
      }
    }
  }

  private static String kindOf (String key) {
    if (key.startsWith("SLACK_USER_TOKEN_")) return "slack_user_token";
    if (key.startsWith("SLACK_CLIENT_ID_")) return "slack_client_id";
    if (key.startsWith("SLACK_CLIENT_SECRET_")) return "slack_client_secret";
    return "secret";
  }

  private String apply (String op, JSONObject a, String key, String secret) throws JSONException, Refused {
    JSONObject sa = selfadmin;
    switch (op) {
      case "device.enroll": {
        if (!CODE.equals(a.optString("code"))) throw new Refused("not set up: wrong code");
        JSONArray devices = overview.getJSONArray("devices");
        remove(devices, "id", Secrets.keyId(key));
        devices.put(new JSONObject().put("id", Secrets.keyId(key)).put("name", a.optString("name", "phone")).put("enrolled", now() / 1000));
        return "This phone is set up.";
      }
      case "device.forget":
        if (!remove(overview.getJSONArray("devices"), "id", a.optString("device"))) throw new Refused("no such phone");
        return "This phone can no longer make changes.";
      case "secret.set": {
        String k = a.optString("key"), v = a.optString("value");
        if (k.startsWith("GOOGLE_REFRESH_TOKEN_")) throw new Refused("a Google account's token is made by signing in with Google (Connect / Re-login)");
        JSONObject sec = Secrets.secret(overview, k);
        if (sec == null && !k.matches("SLACK_(USER_TOKEN|CLIENT_ID|CLIENT_SECRET)_[A-Z][A-Z0-9_]{0,15}")) throw new Refused("no such secret");
        String why = Secrets.valueProblem(k, v, sec == null ? "" : sec.optJSONObject("format") == null ? "" : sec.getJSONObject("format").optString("pattern"));
        if ("empty".equals(why) || "too_long".equals(why) || "control".equals(why)) throw new Refused("that value cannot be saved (empty, too long or with control characters)");
        if (why != null) throw new Refused("not saved: that does not look like " + k);
        if (k.startsWith("SLACK_USER_TOKEN_")) {
          return "Saved. Slack is checked and linked in a few seconds (the assistant is not restarted); the web panel's Slack card shows the outcome.";
        }
        return sec != null && sec.optBoolean("restartsAssistant") ? "Saved. The assistant restarts with it in a minute." : "Saved (the assistant is not restarted).";
      }
      case "secret.clear": {
        JSONObject sec = Secrets.secret(overview, a.optString("key"));
        if (sec == null) throw new Refused("no such secret");
        return sec.optBoolean("restartsAssistant") ? "Removed. The assistant restarts in a minute." : "Removed (the assistant is not restarted).";
      }
      case "google.client": {
        // feature: connect.google_setup
        GoogleSetup.Client c = new GoogleSetup.Client(a.optString("clientId"), a.optString("clientSecret"), a.optString("type"));
        if (c.problem() != null) throw new Refused("Not saved: that is not a Google OAuth client ID and secret.");
        if (c.secret.contains("wrong")) throw new Refused("Not saved: this secret is not the client's secret. Copy it again, or add a new secret to the client and use that.");
        markSet("GOOGLE_OAUTH_CLIENT_ID", ".com");
        markSet("GOOGLE_OAUTH_CLIENT_SECRET", c.secret.substring(c.secret.length() - 4));
        overview.getJSONObject("google").put("configured", true);
        DemoConnect.INSTANCE.clientSaved(c.type, a.optString("path"), !c.secret.contains("nouri"));
        return "Google knows this client; saved.";
      }
      case "google.unlink": {
        JSONObject acc = find(overview.getJSONObject("google").getJSONArray("accounts"), "label", a.optString("label"));
        if (acc == null) throw new Refused("no such account");
        remove(overview.getJSONObject("google").getJSONArray("accounts"), "label", a.optString("label"));
        return "Unlinked.";
      }
      case "slack.unlink": {
        JSONObject w = find(overview.getJSONObject("slack").getJSONArray("workspaces"), "label", a.optString("label"));
        if (w == null) throw new Refused("no such workspace");
        w.put("linked", false).put("team", "").put("user", "").put("scopes", 0).put("canWrite", false)
          .put("lastResult", new JSONObject().put("ok", true).put("message", "Slack «" + a.optString("label") + "» unlinked.").put("at", now() / 1000));
        return "Slack unlinked.";
      }
      case "grant.revoke":
        if (!remove(sa.getJSONArray("grants"), "id", a.optString("grant"))) throw new Refused("no such permission");
        return "Permission removed.";
      case "card.save":
      case "pay.save": {
        JSONObject c = a.optJSONObject("card");
        if (c != null) {
          String number = CardCheck.digits(c.optString("number"));
          if (!CardCheck.numberOk(number)) throw new Refused("the card number is not valid (check the digits)");
          if (!c.optString("exp").matches("(0[1-9]|1[0-2])/\\d\\d")) throw new Refused("the expiry must be MM/YY");
          if (!c.optString("cvc").matches("\\d{3,4}")) throw new Refused("the CVC is 3 or 4 digits");
          JSONObject addr = c.optJSONObject("address");
          payments.put("card", new JSONObject().put("brand", CardCheck.brand(number)).put("last4", number.substring(number.length() - 4))
            .put("exp", c.optString("exp")).put("hasName", !c.optString("name").isEmpty())
            .put("hasAddress", addr != null && !addr.optString("line1").isEmpty()).put("updatedAt", now() / 1000));
        } else if ("card.save".equals(op)) {
          throw new Refused("no card");
        }
        limits(a);
        if (a.has("enabled")) payments.put("enabled", a.optBoolean("enabled"));
        return said("Saved.");
      }
      case "card.delete":
        payments.put("card", JSONObject.NULL).put("enabled", false);
        return said("Card deleted; payments are OFF.");
      case "pay.limits":
        if (!a.has("per_payment") && !a.has("monthly")) throw new Refused("no limit given");
        limits(a);
        return said("Saved.");
      case "pay.on":
        if (payments.isNull("card")) throw new Refused("add a card first");
        payments.put("enabled", true);
        return said("Payments are ON.");
      case "pay.off":
        payments.put("enabled", false);
        return said("Payments are OFF.");
      case "approval.approve":
      case "approval.always":
      case "approval.deny": {
        if (sa.optBoolean("locked") && !"approval.deny".equals(op)) throw new Refused("locked: every request is refused until you unlock");
        JSONObject r = find(sa.getJSONArray("pending"), "id", a.optString("id"));
        if (r == null) throw new Refused("nothing like that is waiting (decided or expired)");
        if (!r.optString("digest").equals(a.optString("digest"))) throw new Refused("not done (the request changed since you read it)");
        if ("approval.always".equals(op) && !r.optBoolean("canAlways")) throw new Refused("this kind cannot be always allowed");
        remove(sa.getJSONArray("pending"), "id", a.optString("id"));
        if ("approval.always".equals(op)) {
          sa.getJSONArray("grants").put(new JSONObject().put("id", "f0" + a.optString("id").substring(0, 14)).put("kind", r.optString("verb") + ":" + r.optJSONObject("args").optString("service"))
            .put("uses", 1).put("created", now() / 1000));
        }
        return "approval.deny".equals(op) ? "Denied." : "Approved and done.";
      }
      case "selfadmin.lock":
        sa.put("locked", true);
        return "Locked: every request is refused until you unlock.";
      case "selfadmin.unlock":
        if (!sa.optBoolean("locked")) return "It was not locked.";
        sa.put("locked", false);
        return "Unlocked.";
      // feature: settings.backups
      case "backup.key.export":
        return "This is your backup key. Keep it somewhere safe, off this server.";
      case "backup.key.confirm":
        if (!DemoBackups.INSTANCE.confirm(secret)) throw new Refused("Those groups don't match the backup key. Check your copy and try again.", "wrong_group");
        return "Backup key confirmed.";
      case BackupDestination.OP: {
        DemoBackups.Answer r = DemoBackups.INSTANCE.changeDestination(a);
        if (!r.code.isEmpty()) throw new Refused(r.message, r.code);
        return r.message;
      }
      // feature: connect.list
      // The connector framework's signed changes (DemoConnect keeps the connectors): refused with the server's sentence.
      case "connector.approve":
      case "connector.on":
      case "connector.delete":
      case "addon.rollback":
      case "backup.copy.on":
      case "backup.copy.pause": {
        try {
          return DemoConnect.INSTANCE.signed(op, a, secret);
        } catch (DemoConnect.Stale e) {
          throw new Refused(e.getMessage(), "stale");
        } catch (IllegalArgumentException e) {
          throw new Refused(e.getMessage());
        }
      }
      default:
        throw new Refused("unknown change");
    }
  }

  private String said (String message) throws JSONException {
    payments.put("lastChange", new JSONObject().put("ok", true).put("message", message).put("at", now() / 1000));
    return message;
  }

  private void limits (JSONObject a) throws JSONException, Refused {
    JSONObject l = payments.getJSONObject("limits");
    for (String[] k : new String[][] {{"per_payment", "perPayment"}, {"monthly", "monthly"}}) {
      if (!a.has(k[0]) || a.isNull(k[0]) || a.optString(k[0]).isEmpty()) continue;
      String v = a.optString(k[0]).replace(',', '.');
      if (!v.matches("\\d{1,6}(\\.\\d{1,2})?")) throw new Refused("limits are amounts like 200 or 49.90");
      l.put(k[1], String.format(Locale.ROOT, "%.2f", Double.parseDouble(v)));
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

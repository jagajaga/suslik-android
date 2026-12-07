/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Settings → Secrets: the contract of the gateway's /api/v1/secrets (suslik-gateway docs/API.md "Secrets",
 * research notes on secrets in apps). Everything the web secrets panel (<server>/secure/secrets) shows and
 * changes; a change is a payload {id, op, args, ts, nonce, device} signed by this phone's keystore key right after
 * a biometric or passcode check. The gateway checks it, the panel stages it, the host checks it again and applies.
 * Pure Java, so the signed text, the error handling and the apply polling are tested on the JVM.
 */
// feature: settings.secrets
public final class Secrets {
  private Secrets () { }

  public static final String BASE = "/api/v1/secrets";

  /**
   * Every change the host knows (selfadmin/appops.py OPS), in the contract's order; google.client (the guided Google
   * setup) is taken by a server set up from the setup page (its connector), not by the web panel's host. The
   * connector framework's three (docs/API.md "Connectors"): connector.approve {id, digest, secretHash?} activates
   * a proposed connector only while its digest matches what he read (its token travels beside the signed payload); connector.on {id, digest} turns his own back on;
   * connector.delete {id, data: keep|forget}; addon.rollback {id, digest} puts one of his add-ons back to the version
   * before its last update (digest: that version's, Connector.addon.previous). Turning one off is unsigned and not a change (PUT …/more/:id). The backup
   * key's two (Settings ▸ Backups, BackupPage): backup.key.export {} answers the key to this device once,
   * backup.key.confirm {} with the typed groups beside the payload. Where backups go (BackupDestination):
   * backup.destination {endpoint, bucket, accessKey, secretHash} with the secret key beside the payload. A copy of the backup
   * (BackupCopies): backup.copy.on {id, head} turns a checked copy on, backup.copy.pause {id} pauses one (it lowers protection).
   */
  public static final List<String> OPS = Collections.unmodifiableList(Arrays.asList(
    "device.enroll", "device.forget", "secret.set", "secret.clear", "google.client", "google.unlink", "slack.unlink", "grant.revoke",
    "card.save", "card.delete", "pay.save", "pay.limits", "pay.on", "pay.off",
    "approval.approve", "approval.always", "approval.deny", "selfadmin.lock", "selfadmin.unlock",
    "connector.approve", "connector.on", "connector.delete", "backup.key.export", "backup.key.confirm", "backup.destination",
    "addon.rollback", "backup.copy.on", "backup.copy.pause"));

  /** What only takes power away: sent without a signature (and without the prompt), as the web panel asks no code. */
  public static final Set<String> UNSIGNED = Collections.unmodifiableSet(new TreeSet<>(Arrays.asList("pay.off", "approval.deny", "selfadmin.lock")));

  public static boolean needsSignature (String op) {
    return !UNSIGNED.contains(op);
  }

  /** Changes that carry something he typed (a secret, a card): after sending, that is gone, and a retry means typing it again. */
  public static boolean carriesTyped (String op, JSONObject args) {
    if ("secret.set".equals(op) || "card.save".equals(op) || "google.client".equals(op)) return true;
    if ("connector.approve".equals(op)) return args != null && args.has("secretHash");
    if (BackupDestination.OP.equals(op)) return true;
    return "pay.save".equals(op) && args != null && args.optJSONObject("card") != null;
  }

  // ---------------------------------------------------------------- the signed request

  private static final char[] HEX = "0123456789abcdef".toCharArray();

  static String hex (byte[] b, int n) {
    StringBuilder s = new StringBuilder();
    for (int i = 0; i < n && i < b.length; i++) s.append(HEX[(b[i] >> 4) & 15]).append(HEX[b[i] & 15]);
    return s.toString();
  }

  /** 20 lowercase hex (the contract: 16–32): the change's name on the gateway, the panel and the host. */
  public static String newId (SecureRandom random) {
    byte[] b = new byte[10];
    random.nextBytes(b);
    return hex(b, 10);
  }

  /** 24 of A-Z a-z 0-9 _ - (the contract: 16–64), used once. */
  public static String newNonce (SecureRandom random) {
    byte[] b = new byte[18];
    random.nextBytes(b);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
  }

  /**
   * The exact text that is signed and sent: {"id","op","args","ts","nonce","device"} in this order, args with sorted
   * keys, no spaces, "/" not escaped. Written here rather than by org.json, whose key order and escaping differ
   * between Android and the JVM: the same change gives the same bytes everywhere (SecretsTest's golden vector, checked
   * with the gateway's verifySignature).
   */
  public static String payload (String id, String op, JSONObject args, long tsMillis, String nonce, long device) {
    StringBuilder b = new StringBuilder(160);
    b.append("{\"id\":");
    quote(b, id);
    b.append(",\"op\":");
    quote(b, op);
    b.append(",\"args\":");
    write(b, args == null ? new JSONObject() : args);
    b.append(",\"ts\":").append(tsMillis);
    b.append(",\"nonce\":");
    quote(b, nonce);
    b.append(",\"device\":").append(device);
    return b.append('}').toString();
  }

  /** POST /api/v1/secrets/changes. [sigB64] is null for an unsigned op. */
  public static String body (String payload, String keyB64, String sigB64) {
    StringBuilder b = new StringBuilder(payload.length() + 300);
    b.append("{\"payload\":");
    quote(b, payload);
    b.append(",\"key\":");
    quote(b, keyB64);
    if (sigB64 != null) {
      b.append(",\"sig\":");
      quote(b, sigB64);
    }
    return b.append('}').toString();
  }

  /** POST /api/v1/secrets/changes with [secret] beside the signed payload (connector.approve's token); null or "": none. */
  public static String body (String payload, String keyB64, String sigB64, String secret) {
    String b = body(payload, keyB64, sigB64);
    if (secret == null || secret.isEmpty()) return b;
    StringBuilder out = new StringBuilder(b.length() + secret.length() + 16);
    out.append(b, 0, b.length() - 1).append(",\"secret\":");
    quote(out, secret);
    return out.append('}').toString();
  }

  /** Lowercase hex SHA-256 of [text]'s UTF-8 bytes (the token's hash in connector.approve's args). */
  public static String sha256Hex (String text) {
    try {
      byte[] h = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
      return hex(h, h.length);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * connector.approve's signed args: {id, digest} and, with a token, its hash. The token itself is never in the args:
   * it goes as the request's top-level `secret`, which the gateway checks against the hash and never forwards.
   */
  public static JSONObject approveArgs (String id, String digest, String token) {
    try {
      JSONObject a = new JSONObject().put("id", id).put("digest", digest);
      if (token != null && !token.isEmpty()) a.put("secretHash", sha256Hex(token));
      return a;
    } catch (org.json.JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** addon.rollback's signed args: the add-on and the digest of the version it goes back to (Connector.addon.previous). */
  public static JSONObject rollbackArgs (String id, String digest) {
    try {
      return new JSONObject().put("id", id).put("digest", digest);
    } catch (org.json.JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The canonical JSON of [value] (JSONObject keys sorted). */
  public static String json (Object value) {
    StringBuilder b = new StringBuilder();
    write(b, value);
    return b.toString();
  }

  private static void write (StringBuilder b, Object v) {
    if (v == null || v == JSONObject.NULL) {
      b.append("null");
    } else if (v instanceof JSONObject) {
      JSONObject o = (JSONObject) v;
      List<String> keys = new ArrayList<>();
      for (Iterator<String> it = o.keys(); it.hasNext(); ) keys.add(it.next());
      Collections.sort(keys);
      b.append('{');
      for (int i = 0; i < keys.size(); i++) {
        if (i > 0) b.append(',');
        quote(b, keys.get(i));
        b.append(':');
        write(b, o.opt(keys.get(i)));
      }
      b.append('}');
    } else if (v instanceof JSONArray) {
      JSONArray a = (JSONArray) v;
      b.append('[');
      for (int i = 0; i < a.length(); i++) {
        if (i > 0) b.append(',');
        write(b, a.opt(i));
      }
      b.append(']');
    } else if (v instanceof Map) {
      write(b, new JSONObject((Map<?, ?>) v));
    } else if (v instanceof Boolean) {
      b.append(((Boolean) v) ? "true" : "false");
    } else if (v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte) {
      b.append(((Number) v).longValue());
    } else if (v instanceof Number) {
      double d = ((Number) v).doubleValue();
      if (Double.isNaN(d) || Double.isInfinite(d)) throw new IllegalArgumentException("not a JSON number");
      if (d == Math.rint(d) && Math.abs(d) < 1e15) b.append((long) d);
      else b.append(v);
    } else {
      quote(b, String.valueOf(v));
    }
  }

  private static void quote (StringBuilder b, String s) {
    b.append('"');
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"': b.append("\\\""); break;
        case '\\': b.append("\\\\"); break;
        case '\n': b.append("\\n"); break;
        case '\r': b.append("\\r"); break;
        case '\t': b.append("\\t"); break;
        case '\b': b.append("\\b"); break;
        case '\f': b.append("\\f"); break;
        default:
          if (c < 0x20 || c == '\u2028' || c == '\u2029') b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
          else b.append(c);
      }
    }
    b.append('"');
  }

  /** The host's id for a device key: the first 16 hex of SHA-256 over its SPKI (overview devices[].id). */
  public static String keyId (byte[] spki) {
    try {
      return hex(MessageDigest.getInstance("SHA-256").digest(spki), 8);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  public static String keyId (String spkiB64) {
    return keyId(Base64.getDecoder().decode(spkiB64.getBytes(StandardCharsets.US_ASCII)));
  }

  /** Whether the overview's devices[] lists this public key (its keyId). */
  public static boolean enrolled (JSONObject overview, String spkiB64) {
    JSONArray devices = overview == null ? null : overview.optJSONArray("devices");
    if (devices == null || spkiB64 == null) return false;
    String id = keyId(spkiB64);
    for (int i = 0; i < devices.length(); i++) {
      JSONObject d = devices.optJSONObject(i);
      if (d != null && id.equals(d.optString("id"))) return true;
    }
    return false;
  }

  // ---------------------------------------------------------------- what went wrong, and what to do about it

  /** What the screen does about a refused request (docs/API.md "Errors"). */
  public enum Action {
    /** device_not_enrolled: offer "Set up this phone". */
    ENROLL,
    /** step_up_required / step_up_invalid / step_up_expired / replayed: build a new payload and confirm again. */
    CONFIRM_AGAIN,
    /** rate_limited: wait retryAfterSec. */
    WAIT,
    /** not_enabled / owner_only: there is nothing here for this account; hide the section. */
    HIDE,
    /** panel_error / panel_unreachable / the network: try again later. */
    LATER,
    /** the session itself is gone (401 without a step-up code). */
    SIGN_IN,
    /** stale (409): what he read changed (a connector's proposal): read it again, then ask again. */
    STALE,
    /** anything else: show the message. */
    SHOW
  }

  /** A refused request: [message] is the server's own sentence (shown as is), [code] what to branch on. */
  public static final class Problem {
    public final int status;
    public final String code;
    public final String message;
    public final int retryAfterSec;
    public final Action action;

    Problem (int status, String code, String message, int retryAfterSec, Action action) {
      this.status = status;
      this.code = code;
      this.message = message;
      this.retryAfterSec = retryAfterSec;
      this.action = action;
    }

    @Override
    public String toString () {
      return status + " " + code + " " + action;
    }
  }

  /**
   * The problem in an error answer: [status] (0 = the network), its body and the Retry-After header. Never null for
   * a status other than 2xx. The message is the server's `error` when there is one; [fallback] otherwise.
   */
  public static Problem problem (int status, String body, String retryAfter, String fallback) {
    JSONObject j = null;
    if (body != null && body.startsWith("{")) {
      try {
        j = new JSONObject(body);
      } catch (Exception ignored) { }
    }
    String code = j == null ? "" : j.optString("code", "");
    String message = j == null ? "" : j.optString("error", "");
    if (message.isEmpty()) message = fallback == null ? "" : fallback;
    int retry = j == null ? 0 : j.optInt("retryAfterSec", 0);
    if (retry <= 0 && retryAfter != null) {
      try {
        retry = Integer.parseInt(retryAfter.trim());
      } catch (NumberFormatException ignored) { }
    }
    Action action;
    switch (code) {
      case "device_not_enrolled": action = Action.ENROLL; break;
      case "step_up_required":
      case "step_up_invalid":
      case "step_up_expired":
      case "replayed": action = Action.CONFIRM_AGAIN; break;
      case "rate_limited": action = Action.WAIT; break;
      case "stale": action = Action.STALE; break;
      case "not_enabled":
      case "owner_only": action = Action.HIDE; break;
      case "panel_error":
      case "panel_unreachable": action = Action.LATER; break;
      default:
        if (status == 0 || status == 502 || status == 503 || status == 504) action = Action.LATER;
        else if (status == 429) action = Action.WAIT;
        else if (status == 501) action = Action.HIDE;
        else if (status == 401) action = Action.SIGN_IN;
        else action = Action.SHOW;
    }
    return new Problem(status, code, message, Math.max(0, retry), action);
  }

  // ---------------------------------------------------------------- the host's answer and the apply

  /** Where a change stands (ChangeState + apply). */
  public enum Phase { WAITING, REFUSED, DONE, STAGED, APPLYING, APPLIED, FAILED }

  public static final class Change {
    public final String id;
    public final Phase phase;
    /** The host's sentence about the change (show it as is). */
    public final String message;
    /** The applier's sentence (secret ops), or "". */
    public final String applyMessage;
    public final List<String> keys;
    /** Why a refused change was (ChangeState.code: stale, mismatch, lost, unknown, bad_value, …), or "". */
    public final String code;

    Change (String id, Phase phase, String message, String applyMessage, List<String> keys) {
      this(id, phase, message, applyMessage, keys, "");
    }

    Change (String id, Phase phase, String message, String applyMessage, List<String> keys, String code) {
      this.code = code == null ? "" : code;
      this.id = id;
      this.phase = phase;
      this.message = message;
      this.applyMessage = applyMessage;
      this.keys = keys;
    }

    /** Nothing more will happen: stop polling. */
    public boolean settled () {
      return phase == Phase.REFUSED || phase == Phase.DONE || phase == Phase.APPLIED || phase == Phase.FAILED;
    }

    public boolean ok () {
      return phase != Phase.REFUSED && phase != Phase.FAILED;
    }

    /** A connector change the server could not apply as signed (it changed, was refused by the host, or got lost): sign it again. */
    public boolean mustSignAgain () {
      return phase == Phase.REFUSED && ("stale".equals(code) || "mismatch".equals(code) || "lost".equals(code));
    }

    @Override
    public String toString () {
      return id + " " + phase;
    }
  }

  /** Reads a ChangeState answer (POST /changes or GET /changes/:id). */
  public static Change change (JSONObject j) {
    String id = j.optString("id");
    if (!"done".equals(j.optString("state"))) return new Change(id, Phase.WAITING, "", "", Collections.emptyList());
    String message = j.optString("message");
    if (!j.optBoolean("ok")) return new Change(id, Phase.REFUSED, message, "", Collections.emptyList(), j.optString("code", ""));
    JSONObject a = j.optJSONObject("apply");
    if (a == null) return new Change(id, Phase.DONE, message, "", Collections.emptyList());
    List<String> keys = new ArrayList<>();
    JSONArray k = a.optJSONArray("keys");
    for (int i = 0; k != null && i < k.length(); i++) keys.add(k.optString(i));
    Phase phase;
    switch (a.optString("state")) {
      case "applied": phase = Phase.APPLIED; break;
      case "failed":
      case "rejected": phase = Phase.FAILED; break;
      case "applying": phase = Phase.APPLYING; break;
      default: phase = Phase.STAGED;
    }
    return new Change(id, phase, message, a.optString("message"), keys);
  }

  /** How long the screens follow a change closely: about 3 minutes (a restart of the assistant takes about one). */
  public static final long FOLLOW_MS = 180_000;
  /** How long they keep following it after that, slowly, until it has an outcome: it is never left "applying". */
  public static final long FOLLOW_MAX_MS = 30 * 60_000;

  /**
   * The wait before the next GET /changes/:id, or -1 to stop: every second for 30 s, every 2 s up to FOLLOW_MS, then
   * every 15 s up to FOLLOW_MAX_MS.
   */
  public static long nextPollMs (long followedMs) {
    if (followedMs >= FOLLOW_MAX_MS) return -1;
    if (followedMs >= FOLLOW_MS) return 15_000;
    return followedMs < 30_000 ? 1000 : 2000;
  }

  // ---------------------------------------------------------------- what he types

  public static final int MAX_VALUE = 8192;

  /**
   * Why [value] cannot be saved in [key], or null. Codes: empty, too_long, control (the host refuses these), and the
   * format checks the host makes (selfadmin/secret_formats.py): format (does not match the key's pattern),
   * slack_app_token, slack_bot_token, slack_cut_token, slack_token_elsewhere, google_client_id, google_token.
   * [pattern] is the overview's format.pattern ("" or null = any); the host has the last word.
   */
  public static String valueProblem (String key, String value, String pattern) {
    if (value == null || value.isEmpty()) return "empty";
    if (value.length() > MAX_VALUE) return "too_long";
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c < 0x20 || c == 0x7f || c == '\u2028' || c == '\u2029') return "control";
    }
    String k = key == null ? "" : key;
    boolean slackToken = value.startsWith("xoxp-") || value.startsWith("xoxb-") || value.startsWith("xapp-") || value.startsWith("xoxe");
    if (k.startsWith("SLACK_USER_TOKEN_")) {
      if (value.startsWith("xapp-")) return "slack_app_token";
      if (value.startsWith("xoxb-")) return "slack_bot_token";
      if (value.startsWith("xoxp-") && !value.matches("xoxp-[A-Za-z0-9-]{20,250}")) return "slack_cut_token";
    } else if (slackToken) {
      return "slack_token_elsewhere";
    }
    if ("GOOGLE_OAUTH_CLIENT_SECRET".equals(k)) {
      if (value.endsWith(".apps.googleusercontent.com")) return "google_client_id";
      if (value.startsWith("ya29.") || value.startsWith("1//")) return "google_token";
    }
    String p = pattern == null || pattern.isEmpty() ? builtInPattern(k) : pattern;
    if (!p.isEmpty()) {
      try {
        if (!Pattern.compile(p).matcher(value).find()) return "format";
      } catch (PatternSyntaxException ignored) { } // a pattern Java cannot read: the host checks
    }
    return null;
  }

  private static final Pattern SLACK_KEY = Pattern.compile("^SLACK_(USER_TOKEN|CLIENT_ID|CLIENT_SECRET)_[A-Z][A-Z0-9_]*$");
  /** A further WhatsApp phone's own backup key (the host: selfadmin/secret_formats.py WA_NUMBER_KEY). */
  private static final Pattern WA_PHONE_KEY = Pattern.compile("^WHATSAPP_DECRYPTION_KEY_([0-9]{7,15})$");

  /**
   * The state of a key the overview does not list yet. Only a Slack workspace's keys are made by their first paste ("a new
   * workspace"); any other unlisted key (a WhatsApp phone added since the server last listed its keys) is just not set.
   */
  public static String unlistedState (String key) {
    return key != null && SLACK_KEY.matcher(key).matches() ? "Not set (a new workspace)" : "Not set";
  }

  /**
   * What the host says next to a key not listed yet (selfadmin/secret_formats.py hint), so the page names the format
   * builtInPattern checks: "64 characters, 0-9 and a-f" for a newly added WhatsApp phone's key, the Slack app's fields for a new workspace.
   */
  public static String builtInHint (String key) {
    String k = key == null ? "" : key;
    if (WA_PHONE_KEY.matcher(k).matches()) return "64 characters, 0-9 and a-f";
    if (k.startsWith("SLACK_USER_TOKEN_")) return "the User OAuth Token: starts with xoxp- (Slack app → OAuth & Permissions, after Install to Workspace)";
    if (k.startsWith("SLACK_CLIENT_ID_")) return "the Slack app's Client ID, like 1234567890.1234567890 (Basic Information)";
    if (k.startsWith("SLACK_CLIENT_SECRET_")) return "the Slack app's Client Secret: 32 characters 0-9 a-f";
    return "";
  }

  /** The host's patterns for keys not listed yet: a new Slack workspace's, a newly added WhatsApp phone's. */
  static String builtInPattern (String key) {
    if (WA_PHONE_KEY.matcher(key).matches()) return "^[\\s-]*(?:[0-9A-Fa-f][\\s-]*){64}$";   // WhatsApp's groups, as typed
    if (key.startsWith("SLACK_USER_TOKEN_")) return "^xoxp-[A-Za-z0-9-]{20,250}$";
    if (key.startsWith("SLACK_CLIENT_ID_")) return "^\\d+\\.\\d+$";
    if (key.startsWith("SLACK_CLIENT_SECRET_")) return "^[0-9a-f]{32}$";
    if ("GOOGLE_OAUTH_CLIENT_ID".equals(key)) return "\\.apps\\.googleusercontent\\.com$";
    return "";
  }

  /** The secrets[] entry for [key], or null (a new Slack workspace's keys are not listed). */
  /**
   * What to call a key on screen ("WhatsApp backup key"), never its variable name: the server's `label`, else (the web
   * panel sends "") its description, else the name in words ("Openai api key"). [secret] may be null.
   */
  public static String keyLabel (JSONObject secret, String key) {
    String label = secret == null ? "" : secret.optString("label", "").trim();
    if (!label.isEmpty() && !"null".equals(label)) return label;
    String desc = secret == null ? "" : secret.optString("description", "").trim();
    if (!desc.isEmpty() && !"null".equals(desc)) return desc;
    return humanKey(key);
  }

  /**
   * The keys the server marks `required`, in its order: what the key list puts under "Required". The server decides
   * (its AI provider's key, unless it runs on a subscription, and what a switched-on module needs); the app never does.
   */
  public static List<String> requiredKeys (JSONObject overview) {
    List<String> out = new ArrayList<>();
    JSONArray list = overview == null ? null : overview.optJSONArray("secrets");
    for (int i = 0; list != null && i < list.length(); i++) {
      JSONObject s = list.optJSONObject(i);
      if (s != null && s.optBoolean("required", false) && !s.optString("key").isEmpty()) out.add(s.optString("key"));
    }
    return out;
  }

  /** [key]'s label in the overview's catalog (see keyLabel). */
  public static String labelOf (JSONObject overview, String key) {
    return keyLabel(secret(overview, key), key);
  }

  /** A variable name in words, the last resort: "OPENAI_API_KEY" → "Openai api key". */
  public static String humanKey (String key) {
    if (key == null || key.isEmpty()) return "Key";
    Matcher phone = WA_PHONE_KEY.matcher(key);           // never the whole number: its last four, as the host labels it
    if (phone.matches()) return "WhatsApp backup key (+" + phone.group(1).substring(phone.group(1).length() - 4) + ")";
    String words = key.toLowerCase(Locale.ROOT).replace('_', ' ').trim().replaceAll(" +", " ");
    return words.isEmpty() ? "Key" : Character.toUpperCase(words.charAt(0)) + words.substring(1);
  }

  public static JSONObject secret (JSONObject overview, String key) {
    JSONArray list = overview == null ? null : overview.optJSONArray("secrets");
    for (int i = 0; list != null && i < list.length(); i++) {
      JSONObject s = list.optJSONObject(i);
      if (s != null && key.equals(s.optString("key"))) return s;
    }
    return null;
  }

  /** A nickname as the panel takes it: lowercase, "-" as "_" (then checked against labelPattern). */
  public static String label (String typed) {
    return typed == null ? "" : typed.trim().toLowerCase(Locale.ROOT).replace('-', '_');
  }

  public static boolean labelOk (String label, String pattern) {
    String p = pattern == null || pattern.isEmpty() ? "^[a-z][a-z0-9_]{0,15}$" : pattern;
    try {
      return Pattern.compile(p).matcher(label).find();
    } catch (PatternSyntaxException e) {
      return label.matches("[a-z][a-z0-9_]{0,15}");
    }
  }

  /** Google's connectUrl with the label filled in ("…?oauth=start&label={label}"). */
  public static String connectUrl (String template, String label) {
    if (template == null || template.isEmpty()) return null;
    try {
      return template.replace("{label}", java.net.URLEncoder.encode(label, "UTF-8"));
    } catch (java.io.UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The three keys of a Slack workspace: user token, client ID, client secret. */
  public static String[] slackKeys (String label) {
    String up = label.toUpperCase(Locale.ROOT);
    return new String[] {"SLACK_USER_TOKEN_" + up, "SLACK_CLIENT_ID_" + up, "SLACK_CLIENT_SECRET_" + up};
  }

  /**
   * The overview's `only` (a server set up from the setup page: `["keys"]`, its connector stores API keys and nothing
   * else); null when the overview has none (the web panel's server: every section).
   */
  public static java.util.List<String> only (JSONObject overview) {
    org.json.JSONArray a = overview == null ? null : overview.optJSONArray("only");
    if (a == null) return null;
    java.util.List<String> out = new java.util.ArrayList<>();
    for (int i = 0; i < a.length(); i++) out.add(a.optString(i, ""));
    return out;
  }

  /** Whether the overview has [section] ("keys", "google", "slack", "payments", "selfadmin"): all of them without `only`. */
  public static boolean shows (JSONObject overview, String section) {
    java.util.List<String> only = only(overview);
    return only == null || only.contains(section);
  }

  /** Only a link the panel can have made opens in the browser: https, nothing else (no intent:, javascript:, file:). */
  public static boolean openable (String url) {
    return url != null && url.regionMatches(true, 0, "https://", 0, 8) && url.length() > 8 && url.indexOf(' ') < 0;
  }
}

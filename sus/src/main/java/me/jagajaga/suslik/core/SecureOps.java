/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

/**
 * Settings → Secrets & payments: one change of the owner's, as the host checks it (suslik selfadmin/appops.py,
 * docs/modules/app-secure.md). The payload is signed by the phone's keystore key, which signs only right after a
 * strong biometric check; the gateway carries {payload, key, sig} to the host, which verifies the signature against
 * the keys the owner enrolled with his authenticator code, the time (5 minutes) and that the nonce is new.
 */
public final class SecureOps {
  private SecureOps () { }

  /** What only takes power away: no signature needed (and no fingerprint asked). */
  public static final Set<String> UNSIGNED = new HashSet<>(Arrays.asList("pay.off", "approval.deny"));

  public static boolean needsSignature (String op) {
    return !UNSIGNED.contains(op);
  }

  private static final char[] HEX = "0123456789abcdef".toCharArray();

  static String hex (byte[] b, int n) {
    StringBuilder s = new StringBuilder();
    for (int i = 0; i < n && i < b.length; i++) s.append(HEX[(b[i] >> 4) & 15]).append(HEX[b[i] & 15]);
    return s.toString();
  }

  /** 20 hex characters: the request's file name on the host. */
  public static String newId (SecureRandom random) {
    byte[] b = new byte[10];
    random.nextBytes(b);
    return hex(b, 10);
  }

  public static String newNonce (SecureRandom random) {
    byte[] b = new byte[18];
    random.nextBytes(b);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
  }

  /** The exact text that is signed and that the host parses. */
  public static String payload (String id, String op, JSONObject args, long tsMillis, String nonce) {
    try {
      return new JSONObject().put("id", id).put("op", op).put("args", args == null ? new JSONObject() : args)
        .put("ts", tsMillis).put("nonce", nonce).toString();
    } catch (JSONException e) {
      throw new IllegalArgumentException(e);
    }
  }

  /** POST /api/v1/secure/ops. [sig] is null for an unsigned op. */
  public static String body (String payload, String keyB64, String sigB64) {
    try {
      JSONObject b = new JSONObject().put("payload", payload).put("key", keyB64);
      if (sigB64 != null) b.put("sig", sigB64);
      return b.toString();
    } catch (JSONException e) {
      throw new IllegalArgumentException(e);
    }
  }

  /** The host's name for a phone key: SHA-256 of its SubjectPublicKeyInfo, 16 hex characters. */
  public static String fingerprint (byte[] spki) {
    try {
      return hex(MessageDigest.getInstance("SHA-256").digest(spki), 8);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  public static String fingerprint (String keyB64) {
    return fingerprint(Base64.getDecoder().decode(keyB64.getBytes(StandardCharsets.US_ASCII)));
  }

  /** Whether the host lists this phone's key among those that may make changes. */
  public static boolean enrolled (JSONObject view, String fingerprint) {
    JSONArray devices = view == null ? null : view.optJSONArray("devices");
    if (devices == null || fingerprint == null) return false;
    for (int i = 0; i < devices.length(); i++) {
      JSONObject d = devices.optJSONObject(i);
      if (d != null && fingerprint.equals(d.optString("id"))) return true;
    }
    return false;
  }

  /** What one attempt in the payment log says (newest first on the host). */
  public static String attempt (JSONObject e) {
    String amount = e.optString("amount"), cur = e.optString("currency", "EUR");
    String money = amount.isEmpty() ? "" : CardCheck.money(amount, cur);
    String site = e.optString("site").replaceFirst("^https?://", "");
    StringBuilder b = new StringBuilder();
    if (!money.isEmpty()) b.append(money);
    if (!site.isEmpty()) b.append(b.length() > 0 ? " · " : "").append(site);
    if (b.length() == 0) b.append(e.optString("event"));
    return b.toString();
  }
}

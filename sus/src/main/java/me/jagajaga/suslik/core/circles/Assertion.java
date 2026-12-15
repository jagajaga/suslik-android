/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

/**
 * An asker's per-ask WebAuthn assertion (docs/CIRCLES.md §7.1 step 1; PROTOCOL.md §7, §10), checked by the owner's app a
 * third time before it shows the question (frontdesk/assertion.py does the same for desk-core and desk-llm-proxy): the
 * passkey is ES256, the challenge binds the canonical ask, the origin and RP ID are exactly the asker host, the user
 * was verified, and the signature (WebAuthn's own DER) holds under the credential the askers chain names.
 */
public final class Assertion {
  private Assertion () { }

  public static final java.util.Set<String> KEYS = Proto.set("cred", "authenticatorData", "clientDataJSON", "signature", "gate_nonce", "ts");
  static final int FLAG_UP = 0x01, FLAG_UV = 0x04;
  public static final long MAX_SKEW_MS = 5 * 60 * 1000L;
  public static final long ASK_TTL_MS = 7L * 24 * 3600 * 1000;

  /** Why an assertion does not hold: a code, never the question. */
  public static final class Refused extends Exception {
    public final String code;

    Refused (String code) {
      super(code);
      this.code = code;
    }
  }

  /**
   * Verifies [assertion] over [ask] for [credPub] on [host]. [nowMs] bounds the age (ask_ttl) and the future skew;
   * [host] null skips nothing: an app that does not know the asker host refuses (no origin to check against).
   */
  public static void check (Map<String, Object> assertion, Map<String, Object> ask, String credPub, String host, long nowMs) throws Refused {
    if (assertion == null || !assertion.keySet().equals(KEYS)) throw new Refused("fields");
    if (host == null || host.isEmpty()) throw new Refused("no_host");
    try {
      String askHex = Proto.askSha256(ask);
      Object t = assertion.get("ts");
      if (!(t instanceof Long)) throw new Refused("ts");
      long ts = (Long) t;
      if (ts < nowMs - ASK_TTL_MS) throw new Refused("old");
      if (ts > nowMs + MAX_SKEW_MS) throw new Refused("future");
      byte[] challenge = Proto.webauthnChallenge(Dcbor.str(assertion.get("gate_nonce"), "gate_nonce"), ts, askHex);
      byte[] cdj = Proto.unb64u(Dcbor.str(assertion.get("clientDataJSON"), "clientDataJSON"));
      JSONObject cd;
      try {
        cd = new JSONObject(new String(cdj, StandardCharsets.UTF_8));
      } catch (JSONException e) {
        throw new Refused("malformed");
      }
      if (!"webauthn.get".equals(cd.opt("type"))) throw new Refused("type");
      if (!Proto.b64u(challenge).equals(cd.opt("challenge"))) throw new Refused("challenge");
      if (!("https://" + host).equals(cd.opt("origin")) || Boolean.TRUE.equals(cd.opt("crossOrigin"))) throw new Refused("origin");
      byte[] ad = Proto.unb64u(Dcbor.str(assertion.get("authenticatorData"), "authenticatorData"));
      if (ad.length < 37 || !Arrays.equals(Arrays.copyOf(ad, 32), Proto.sha256(host.getBytes(StandardCharsets.US_ASCII)))) throw new Refused("rp_id");
      if ((ad[32] & (FLAG_UP | FLAG_UV)) != (FLAG_UP | FLAG_UV)) throw new Refused("user_verified");
      byte[] sig = Proto.unb64u(Dcbor.str(assertion.get("signature"), "signature"));
      if (!Proto.verifyDer(Proto.loadPub(credPub), Proto.concat(ad, Proto.sha256(cdj)), sig)) throw new Refused("signature");
    } catch (ProtoException e) {
      throw new Refused("malformed");
    }
  }

  /** What an asker's browser makes (the demo and tests only): {cred, authenticatorData, clientDataJSON, signature, gate_nonce, ts}. */
  public static Map<String, Object> make (java.security.PrivateKey priv, Map<String, Object> ask, String host, String gateNonce, long ts) {
    return make(priv, ask, host, gateNonce, ts, (byte) (FLAG_UP | FLAG_UV));
  }

  /** The same with the authenticator's [flags] byte as given (tests: a passkey that skipped user verification). */
  static Map<String, Object> make (java.security.PrivateKey priv, Map<String, Object> ask, String host, String gateNonce, long ts, byte flags) {
    byte[] challenge = Proto.webauthnChallenge(gateNonce, ts, Proto.askSha256(ask));
    String cd = "{\"type\":\"webauthn.get\",\"challenge\":\"" + Proto.b64u(challenge) + "\",\"origin\":\"https://" + host + "\",\"crossOrigin\":false}";
    byte[] cdj = cd.getBytes(StandardCharsets.UTF_8);
    byte[] ad = Proto.concat(Proto.sha256(host.getBytes(StandardCharsets.US_ASCII)), new byte[] {flags, 0, 0, 0, 7});
    byte[] der = Proto.rawToDer(Proto.unb64u(Proto.signRaw(priv, Proto.concat(ad, Proto.sha256(cdj)))));
    Map<String, Object> a = new java.util.LinkedHashMap<>();
    a.put("cred", "Y3JlZA");
    a.put("authenticatorData", Proto.b64u(ad));
    a.put("clientDataJSON", Proto.b64u(cdj));
    a.put("signature", Proto.b64u(der));
    a.put("gate_nonce", gateNonce);
    a.put("ts", ts);
    return a;
  }
}

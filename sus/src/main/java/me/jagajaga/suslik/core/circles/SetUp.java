/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A first set-up begun on this device and not done yet (docs/CIRCLES.md §8.2). The recovery code is on his paper and is
 * never kept: kept is what tells that code from another one, the salt and the recovery public key it gives with it (both
 * public: the blob and the genesis carry them), and the fingerprints of the bundles sent, since an answer may be lost.
 * After a day nothing of it is used.
 */
// feature: circles.setup
public final class SetUp {
  public static final long KEPT_MS = 24L * 3600_000;

  private final byte[] salt;
  public final String recoveryPub;
  private final long madeAt;
  private final List<String> sent;

  private SetUp (byte[] salt, String recoveryPub, long madeAt, List<String> sent) {
    this.salt = salt;
    this.recoveryPub = recoveryPub;
    this.madeAt = madeAt;
    this.sent = Collections.unmodifiableList(sent);
  }

  /** The set-up [m]'s code was just drawn for: kept before he is shown it. */
  public static SetUp of (Enrolment.Material m, long nowMs) {
    return new SetUp(m.blobSalt, m.derived.recoveryPub(), nowMs, Collections.emptyList());
  }

  /** What {@link #json} kept, or null: nothing, not readable, or a day old. */
  public static SetUp read (String json, long nowMs) {
    if (json == null || json.isEmpty()) return null;
    try {
      JSONObject o = new JSONObject(json);
      List<String> sent = new ArrayList<>();
      JSONArray a = o.getJSONArray("sent");
      for (int i = 0; i < a.length(); i++) sent.add(a.getString(i));
      byte[] salt = Proto.unb64u(o.getString("salt"));
      long at = o.getLong("made_at");
      if (salt.length != 16 || o.getString("recovery_pub").isEmpty() || nowMs - at > KEPT_MS || at - nowMs > KEPT_MS) return null;
      return new SetUp(salt, o.getString("recovery_pub"), at, sent);
    } catch (Exception e) {
      return null;
    }
  }

  public String json () {
    try {
      return new JSONObject().put("salt", Proto.b64u(salt)).put("recovery_pub", recoveryPub).put("made_at", madeAt).put("sent", new JSONArray(sent)).toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** With one more bundle on its way: kept before it goes out. */
  public SetUp sending (String fingerprint) {
    if (sent.contains(fingerprint)) return this;
    List<String> now = new ArrayList<>(sent);
    now.add(fingerprint);
    return new SetUp(salt, recoveryPub, madeAt, now);
  }

  /** Whether a bundle went out: then its audit key is in this device's keystore, and is used again. */
  public boolean wasSent () {
    return !sent.isEmpty();
  }

  /** Whether the genesis the server has is one this device sent: the answer to it was lost, and the set-up is done. */
  public boolean sent (String fingerprint) {
    return fingerprint != null && sent.contains(fingerprint);
  }

  /**
   * The set-up's keys again from the code as he typed it off his paper, or null when it is not that code. Argon2id at the
   * protocol's cost: run it off the main thread. [auditSeed]: the one kept when a bundle went out, else null.
   */
  public Enrolment.Material typed (String code, byte[] auditSeed) {
    return typed(code, auditSeed, Recovery.T, Recovery.M_KIB);
  }

  Enrolment.Material typed (String code, byte[] auditSeed, int t, int mKib) {
    byte[] c;
    try {
      c = Proto.untypedCode(code);
    } catch (RuntimeException e) {
      return null;
    }
    if (c.length != 16) return null;
    Enrolment.Material m = Enrolment.material(c, salt, auditSeed, t, mKib);
    return recoveryPub.equals(m.derived.recoveryPub()) ? m : null;
  }
}

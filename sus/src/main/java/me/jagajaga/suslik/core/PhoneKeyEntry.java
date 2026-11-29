/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

/** This phone's signing key in the Android keystore: read it, and make it when setting the phone up. */
// feature: secrets.step_up
public final class PhoneKeyEntry {
  private PhoneKeyEntry () { }

  /** The keystore, as the phone answers. */
  public interface Store {
    /** The entry's public key (SubjectPublicKeyInfo DER, base64); null when the keystore gives no certificate. */
    String publicKey () throws Exception;

    /** Whether the keystore gives a key for the entry; it throws when there is one it cannot load. */
    boolean hasKey () throws Exception;

    /** Whether the keystore lists the entry. */
    boolean listed () throws Exception;

    /** Makes the key; false when the phone cannot (it said why). */
    boolean make ();
  }

  public enum State { HELD, NONE, UNREADABLE }

  /**
   * Whether the phone has its key. NONE only when every question was answered and each answer was no. The certificate
   * and the list can say no when a read failed; by java.security.KeyStore's contract, getKey gives null for no such
   * entry (or one without a key) and throws for a key it cannot load. Anything else is UNREADABLE.
   */
  public static State state (Store store) {
    try {
      if (store.publicKey() != null) return State.HELD;
      return store.hasKey() || store.listed() ? State.UNREADABLE : State.NONE;
    } catch (Throwable t) {
      return State.UNREADABLE;
    }
  }

  /** The public key, or null. */
  public static String publicKey (Store store) {
    try {
      return store.publicKey();
    } catch (Throwable t) {
      return null;
    }
  }

  /** For setting the phone up: the public key, made first only when there is none; null when there is none to use. */
  public static String ensure (Store store) {
    switch (state(store)) {
      case HELD: return publicKey(store);
      case NONE: return store.make() ? publicKey(store) : null;
      default: return null;
    }
  }

  /**
   * For a change sent without a signature ({@link Secrets#UNSIGNED}): the request needs a public key, but nothing is
   * signed with it. The phone's, or one made in memory and not kept when that cannot be read or there is none.
   */
  public static String forUnsigned (Store store) {
    String held = publicKey(store);
    return held != null ? held : oneUse();
  }

  private static String oneUse () {
    try {
      KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
      g.initialize(new ECGenParameterSpec("secp256r1"));
      return Base64.getEncoder().encodeToString(g.generateKeyPair().getPublic().getEncoded());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}

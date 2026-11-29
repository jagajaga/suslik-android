package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.security.UnrecoverableKeyException;
import java.util.Base64;

/** The phone's signing key: one that cannot be read is never replaced. A stand-in keystore, invented values only. */
public class PhoneKeyEntryTest {
  private static final class Keystore implements PhoneKeyEntry.Store {
    String certificate;
    boolean key, listed;
    Exception certificateError, keyError, listedError;
    boolean canMake = true;
    int made;

    @Override public String publicKey () throws Exception {
      if (certificateError != null) throw certificateError;
      return certificate;
    }

    @Override public boolean hasKey () throws Exception {
      if (keyError != null) throw keyError;
      return key;
    }

    @Override public boolean listed () throws Exception {
      if (listedError != null) throw listedError;
      return listed;
    }

    @Override public boolean make () {
      made++;
      if (!canMake) return false;
      certificate = "new-key";
      certificateError = null;
      key = listed = true;
      return true;
    }
  }

  private static void kept (String why, Keystore k) {
    assertNull(why, PhoneKeyEntry.ensure(k));
    assertEquals(why + ": nothing made", 0, k.made);
  }

  @Test public void aPhoneWithoutAKeyGetsOne () {
    Keystore k = new Keystore();
    assertEquals("new-key", PhoneKeyEntry.ensure(k));
    assertEquals(1, k.made);
    assertEquals("the same one next time", "new-key", PhoneKeyEntry.ensure(k));
    assertEquals(1, k.made);
  }

  @Test public void aReadableKeyIsUsedAsItIs () {
    Keystore k = new Keystore();
    k.certificate = "held-key";
    k.keyError = new UnrecoverableKeyException("not asked for");
    assertEquals("held-key", PhoneKeyEntry.ensure(k));
    assertEquals(0, k.made);
  }

  @Test public void aPhoneThatCannotMakeAKeySaysNone () {
    Keystore k = new Keystore();
    k.canMake = false;
    assertNull(PhoneKeyEntry.ensure(k));
    assertEquals(1, k.made);
  }

  @Test public void aCertificateThatCannotBeReadIsNotReplaced () {
    Keystore k = new Keystore();
    k.certificateError = new IllegalStateException("keystore busy");
    kept("certificate", k);
  }

  @Test public void aKeyThatCannotBeLoadedIsNotReplaced () {
    Keystore k = new Keystore();
    k.keyError = new UnrecoverableKeyException("keystore busy");
    kept("key", k);
  }

  @Test public void aKeyWithoutItsCertificateIsNotReplaced () {
    Keystore k = new Keystore();
    k.key = true;
    kept("key, no certificate", k);
  }

  @Test public void aListedEntryIsNotReplaced () {
    Keystore k = new Keystore();
    k.listed = true;
    kept("listed", k);
  }

  @Test public void aListThatCannotBeReadIsNotReplaced () {
    Keystore k = new Keystore();
    k.listedError = new IllegalStateException("keystore busy");
    kept("list", k);
  }

  @Test public void aKeyThatCanBeReadAgainIsTheSameOne () {
    Keystore k = new Keystore();
    k.certificate = "held-key";
    k.certificateError = new IllegalStateException("keystore busy");
    kept("first try", k);
    k.certificateError = null;
    assertEquals("held-key", PhoneKeyEntry.ensure(k));
    assertEquals(0, k.made);
  }

  @Test public void aChangeWithoutASignatureStillHasAKeyToSend () {
    Keystore held = new Keystore();
    held.certificate = "held-key";
    assertEquals("held-key", PhoneKeyEntry.forUnsigned(held));
    Keystore unreadable = new Keystore();
    unreadable.certificateError = new IllegalStateException("keystore busy");
    for (Keystore k : new Keystore[] {unreadable, new Keystore()}) {
      String sent = PhoneKeyEntry.forUnsigned(k);
      assertEquals("a P-256 public key", 91, Base64.getDecoder().decode(sent).length);
      assertEquals("the phone's keystore is left alone", 0, k.made);
    }
  }
}

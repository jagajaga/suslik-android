/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.junit.Test;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.PrivateKey;
import java.security.Provider;
import java.security.PublicKey;
import java.security.Security;
import java.security.SignatureSpi;
import java.util.Arrays;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The app's own r/s range check in {@link Proto#verifyRaw}: r and s each in [1, n-1], refused before any provider sees
 * them. Checked under a provider that takes every signature, so the app's check is the only thing that can refuse: the
 * check never leans on the platform's (Android's provider is not the JDK's). High s is not refused (the senders sign
 * either).
 */
// feature: approvers.manage
public class SignatureRangeTest {
  static final BigInteger N = new BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16);
  static final byte[] MSG = "an invented message".getBytes(StandardCharsets.UTF_8);

  /** Takes any signature from any key: what a lax provider would do. */
  public static final class TakesAll extends SignatureSpi {
    @Override protected void engineInitVerify (PublicKey publicKey) throws InvalidKeyException { }
    @Override protected void engineInitSign (PrivateKey privateKey) throws InvalidKeyException { }
    @Override protected void engineUpdate (byte b) { }
    @Override protected void engineUpdate (byte[] b, int off, int len) { }
    @Override protected byte[] engineSign () {
      return new byte[0];
    }
    @Override protected boolean engineVerify (byte[] sigBytes) {
      return true;
    }
    @SuppressWarnings("deprecation") @Override protected void engineSetParameter (String param, Object value) { }
    @SuppressWarnings("deprecation") @Override protected Object engineGetParameter (String param) {
      return null;
    }
  }

  static final class Lax extends Provider {
    Lax () {
      super("SuslikTestTakesAll", "1", "takes every signature");
      put("Signature.SHA256withECDSA", TakesAll.class.getName());
    }
  }

  static byte[] fixed32 (BigInteger x) {
    byte[] b = x.toByteArray(), out = new byte[32];
    int n = Math.min(b.length, 32);
    System.arraycopy(b, b.length - n, out, 32 - n, n);
    return out;
  }

  static String raw (BigInteger r, BigInteger s) {
    byte[] out = new byte[64];
    System.arraycopy(fixed32(r), 0, out, 0, 32);
    System.arraycopy(fixed32(s), 0, out, 32, 32);
    return Proto.b64u(out);
  }

  @Test public void rAndSOutsideOneToNMinusOneAreRefusedByTheAppItself () {
    byte[] scalar = new byte[32];
    Arrays.fill(scalar, (byte) 7);
    String pub = Proto.pubOfScalar(scalar);
    byte[] sig = Proto.unb64u(Proto.signRaw(Proto.privFromScalar(scalar), MSG));
    BigInteger r = new BigInteger(1, Arrays.copyOfRange(sig, 0, 32)), s = new BigInteger(1, Arrays.copyOfRange(sig, 32, 64));
    assertTrue("the signature verifies", Proto.verifyRaw(pub, MSG, raw(r, s)));
    assertTrue("high s is taken too", Proto.verifyRaw(pub, MSG, raw(r, N.subtract(s))));
    BigInteger max = BigInteger.ONE.shiftLeft(256).subtract(BigInteger.ONE);
    Security.insertProviderAt(new Lax(), 1);
    try {
      assertTrue("the lax provider takes anything in range", Proto.verifyRaw(pub, MSG, raw(BigInteger.ONE, BigInteger.ONE)));
      assertTrue(Proto.verifyRaw(pub, MSG, raw(N.subtract(BigInteger.ONE), N.subtract(BigInteger.ONE))));
      assertFalse("r = 0", Proto.verifyRaw(pub, MSG, raw(BigInteger.ZERO, s)));
      assertFalse("s = 0", Proto.verifyRaw(pub, MSG, raw(r, BigInteger.ZERO)));
      assertFalse("r = n", Proto.verifyRaw(pub, MSG, raw(N, s)));
      assertFalse("s = n", Proto.verifyRaw(pub, MSG, raw(r, N)));
      assertFalse("r > n", Proto.verifyRaw(pub, MSG, raw(max, s)));
      assertFalse("s > n", Proto.verifyRaw(pub, MSG, raw(r, max)));
    } finally {
      Security.removeProvider("SuslikTestTakesAll");
    }
  }
}

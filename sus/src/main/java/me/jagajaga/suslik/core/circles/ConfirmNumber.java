/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "Confirm it's {person}" by number matching (design 13; PROTOCOL.md §9.1 point 5): nothing is typed. His tap on
 * "Confirm it's {person}" signs that phone a nonce (asker.nonce, the first fingerprint), so its invite page shows the
 * six digits {@link Proto#confirmationCode} makes of it. His screen then shows that number among two decoys; he asks
 * the person which one they see and taps it. The right one signs asker.confirm (the second fingerprint); a wrong one
 * signs nothing, and that number is offered no more: he sends a new one, or removes the phone.
 *
 * The decoys and the places of all three come from the signed nonce itself, so every opening of the screen, on any of
 * his devices, shows the same three in the same order: opening it again never narrows down which one is real.
 */
public final class ConfirmNumber {
  private ConfirmNumber () { }

  /** How many numbers he chooses from: the real one and two decoys. */
  public static final int CHOICES = 3;

  /** Fewest digit places in which any two of the numbers differ, so no decoy reads like a slip of the real one. */
  static final int APART = 3;

  private static final byte[] DECOYS = "suslik confirm decoys v1".getBytes(StandardCharsets.UTF_8);

  /**
   * The three numbers he chooses from, in the order they are shown: the device's confirmation code and two decoys,
   * all six digits and each {@link #APART} places from the others, from [credPub], [asker] and the signed [nonce] alone.
   */
  public static List<String> choices (String credPub, String asker, String nonce) {
    String real = Proto.confirmationCode(credPub, asker, nonce);
    byte[] seed = Proto.sha256(DECOYS, Proto.unb64u(credPub), asker.getBytes(StandardCharsets.UTF_8), Proto.unb64u(nonce));
    List<String> out = new ArrayList<>();
    out.add(real);
    for (int i = 0; out.size() < CHOICES; i++) {
      String d = sixDigits(Proto.sha256(seed, new byte[] {'d', (byte) (i >>> 8), (byte) i}));
      boolean apart = true;
      for (String o : out) apart &= differ(o, d) >= APART;
      if (apart) out.add(d);
    }
    // the real one's place: from the seed as well, so it is where it was the last time the screen opened
    int at = new BigInteger(1, Arrays.copyOf(Proto.sha256(seed, new byte[] {'p'}), 8)).mod(BigInteger.valueOf(CHOICES)).intValue();
    out.remove(0);
    out.add(at, real);
    return out;
  }

  private static String sixDigits (byte[] d) {
    return String.format(java.util.Locale.ROOT, "%06d", new BigInteger(1, Arrays.copyOf(d, 8)).mod(BigInteger.valueOf(1_000_000)).longValue());
  }

  /** In how many of their places [a] and [b] (as long as each other) have another digit. */
  static int differ (String a, String b) {
    int n = 0;
    for (int i = 0; i < a.length(); i++) if (a.charAt(i) != b.charAt(i)) n++;
    return n;
  }

  /** Whether [tapped] is the number that phone shows. */
  public static boolean right (String credPub, String asker, String nonce, String tapped) {
    return Proto.confirmationCode(credPub, asker, nonce).equals(tapped);
  }

  /**
   * Six digits as the invite page shows them, two groups of three ("418 907"): the gap a no-break space, so a number
   * is never cut in two.
   */
  public static String shown (String digits) {
    return digits.length() == 6 ? digits.substring(0, 3) + '\u00a0' + digits.substring(3) : digits;
  }

  // ------------------------------------------------------------------------------------------ the phone and its step

  /** A phone that opened an invite, as this device's verified log knows it: whose it is comes from the log, never from an answer. */
  public static final class Phone {
    public final String asker, person, credSha, credPub;

    Phone (String asker, String person, String credSha, String credPub) {
      this.asker = asker;
      this.person = person;
      this.credSha = credSha;
      this.credPub = credPub;
    }
  }

  /**
   * The phone [credSha] of [asker], or null when it does not check out: the log has no such asker, or no person for it,
   * or [credPub] (the server's) is not the key [credSha] names. A phone the log has not recorded yet (desk-core's
   * "registered") is one too: "Confirm it's {person}" records it first.
   */
  public static Phone phone (CircleLog log, String asker, String credSha, String credPub) {
    if (log == null || asker == null || credSha == null || credPub == null) return null;
    CircleLog.Asker a = log.askers().get(asker);
    if (a == null || a.person == null) return null;
    try {
      if (!Proto.credHash(credPub).equals(credSha)) return null;
    } catch (RuntimeException e) {
      return null;
    }
    return new Phone(asker, a.person, credSha, credPub);
  }

  /** Where confirming a phone stands. */
  public enum Step {
    /** No number sent to it yet: "Confirm it's {person}" sends one (the first fingerprint). */
    SEND,
    /** A number is on that phone: he taps the one they see among three. */
    CHOOSE,
    /** He tapped a wrong one for this number: it is offered no more; a new number, or the phone removed. */
    MISSED,
    /** Confirmed: what it asks reaches him. */
    CONFIRMED,
    /** The phone or the whole invite was removed: nothing is left to confirm. */
    REMOVED,
  }

  /** The step [phone] is at by the verified log, with the numbers he tapped wrong on this device ([missed]). */
  public static Step step (CircleLog log, Phone phone, Missed missed) {
    CircleLog.Asker a = log.askers().get(phone.asker);
    if (a == null || a.revoked || "revoked".equals(a.creds.get(phone.credSha))) return Step.REMOVED;
    if (a.confirmed(phone.credSha)) return Step.CONFIRMED;
    String nonce = a.nonces.get(phone.credSha);
    if (nonce == null) return Step.SEND;
    return missed.has(nonce) ? Step.MISSED : Step.CHOOSE;
  }

  /** The number on that phone now (its newest signed nonce), or null before the first. */
  public static String nonce (CircleLog log, Phone phone) {
    CircleLog.Asker a = log.askers().get(phone.asker);
    return a == null ? null : a.nonces.get(phone.credSha);
  }

  /** How many numbers were sent to that phone: from the second on, its page may still show the one before. */
  public static int sent (CircleLog log, Phone phone) {
    int n = 0;
    Chains.State st = log.state();
    if (st == null) return 0;
    for (Chains.Record r : st.records.get("askers")) {
      Map<String, Object> b = r.body();
      if ("asker.nonce".equals(r.op()) && phone.asker.equals(b.get("asker")) && phone.credSha.equals(b.get("cred_sha256"))) n++;
    }
    return n;
  }

  // ------------------------------------------------------------------------------------------ the numbers tapped wrong

  /**
   * The numbers (their nonces) he tapped a wrong one for, on this device: kept, so leaving and opening the screen again
   * gives no second try at the same three. The newest {@link #KEPT} only; a new number is never among them.
   */
  public static final class Missed {
    static final int KEPT = 64;
    private final LinkedHashSet<String> nonces = new LinkedHashSet<>();

    public static Missed parse (String kept) {
      Missed m = new Missed();
      if (kept != null) for (String n : kept.split(" ")) if (!n.isEmpty()) m.nonces.add(n);
      return m;
    }

    public boolean has (String nonce) {
      return nonces.contains(nonce);
    }

    public void add (String nonce) {
      nonces.remove(nonce);
      nonces.add(nonce);
      while (nonces.size() > KEPT) nonces.remove(nonces.iterator().next());
    }

    Set<String> all () {
      return nonces;
    }

    @Override public String toString () {
      return String.join(" ", nonces);
    }
  }
}

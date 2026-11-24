package me.jagajaga.suslik.core;

/**
 * A setup link that arrived before the sign-in screen existed (a cold start from another app). The screen takes it
 * once it is built. Only the newest link is kept.
 */
// feature: auth.pair
public final class PendingPair {
  private static SusPairLink pending;

  private PendingPair () {}

  public static synchronized void put (SusPairLink link) {
    pending = link;
  }

  /** Returns the waiting link once, then null. */
  public static synchronized SusPairLink take () {
    SusPairLink link = pending;
    pending = null;
    return link;
  }
}

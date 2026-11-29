/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/** One "Forget this phone": who asked, for which key, and whether an answer lets the key on the phone go. */
// feature: secrets.step_up
public final class PhoneForget {
  private final String account, key;
  private String id = "";

  /** [account]: the sign-in it was asked on; [key]: this phone's public key then. */
  public PhoneForget (String account, String key) {
    this.account = account;
    this.key = key;
  }

  /** The change went out as [id]. */
  public void sent (String id) {
    this.id = id;
  }

  public String id () {
    return id;
  }

  /**
   * Whether [answer] lets the key go: only the server's final yes to this very change, on the same sign-in and for the
   * same key. [accountNow] and [keyNow] are read again for it; null (signed out, unreadable) never matches.
   */
  public boolean removesKey (Secrets.Change answer, String accountNow, String keyNow) {
    return answer != null && answer.phase == Secrets.Phase.DONE && !id.isEmpty() && id.equals(answer.id)
      && account != null && account.equals(accountNow) && key != null && key.equals(keyNow);
  }

  /** The gateway refused the request itself, before the host got it ([status]): nothing is left unclear. */
  public static boolean neverTaken (int status) {
    return status >= 400 && status < 500 && status != 408 && status != 409;
  }
}

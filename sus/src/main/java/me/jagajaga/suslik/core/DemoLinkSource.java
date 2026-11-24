/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Who may flip a CI-only switch by link (suslik://demo-pair-checks/on, the "pair" smoke page): adb's shell
 * ({@code adb shell am start}), never a web page or another app. Any page can open a suslik:// link, and a browser's
 * intent:// link can add extras, including the referrer ones that Activity.getReferrer() would believe; so a link that
 * carries a referrer extra is never trusted, and otherwise the referrer must be the shell's package (the system sets it
 * from the caller's own identity). feature: auth.pair
 */
public final class DemoLinkSource {
  /** {@code Activity.getReferrer()} for {@code adb shell am start}. */
  public static final String SHELL = "android-app://com.android.shell";

  private DemoLinkSource () { }

  /**
   * @param referrer         {@code String.valueOf(activity.getReferrer())} while the link's intent is the activity's own
   * @param hasReferrerExtra the intent carries {@code Intent.EXTRA_REFERRER} or {@code Intent.EXTRA_REFERRER_NAME}
   */
  public static boolean trusted (String referrer, boolean hasReferrerExtra) {
    if (hasReferrerExtra || referrer == null) return false;
    String r = referrer.endsWith("/") ? referrer.substring(0, referrer.length() - 1) : referrer;
    return SHELL.equals(r);
  }
}

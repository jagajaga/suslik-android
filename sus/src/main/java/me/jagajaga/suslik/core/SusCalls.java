/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * No voice or video calls (owner, 2026-11-16: "delete call functionality, suslik bot doesn't have it"). Telegram X's
 * call stack stays (BuildConfig.CALLS_AVAILABLE is false); every place it offers a call asks this first and offers
 * nothing: the profile's call button, "Call" in the phone, chat-preview and message menus, Telegram calls from a phone
 * number, the Calls tab and its button, calls privacy and call notification settings. CallEntryPointsTest fails when one
 * comes back without asking.
 */
public final class SusCalls {
  private SusCalls () { }

  /** Whether calls are offered anywhere in the app: never. */
  public static boolean offered () {
    return false;
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Telegram X's own promos: the sheets its chat list offers when it gains focus (a language pack to switch to, an emoji
 * set to update, "Folders are here!") and its "a feature was added / removed" notices. Suslik shows none of them: they
 * covered Suslik's screens on a first open (Settings, 2026-11-28). Telegram X's code reads this one switch at its two
 * entry points (MainController.showSuggestions and Settings' feature notices); UpstreamPromosGuardTest keeps them there.
 */
public final class UpstreamPromos {
  private UpstreamPromos () { }

  /** Whether Telegram X's promo sheets and feature notices may show. */
  public static final boolean SHOWN = false;
}

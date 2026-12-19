/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

/**
 * A code copied for his password manager (as shown, in groups of five, which the type-back takes as it is): how long it
 * stays on the clipboard, and whether the clipboard still holds it when that is up. It is taken off then, and only then:
 * whatever he copied since stays.
 */
// feature: approvers.recovery
public final class CodeClip {
  private CodeClip () {}

  /** How long the code stays on the clipboard. */
  public static final long CLEAR_AFTER_MS = 60_000;

  /** Whether [clip] (the clipboard's text now, null when there is none or it cannot be read) is still [copied]. */
  public static boolean holds (CharSequence clip, String copied) {
    return clip != null && copied != null && copied.contentEquals(clip);
  }
}

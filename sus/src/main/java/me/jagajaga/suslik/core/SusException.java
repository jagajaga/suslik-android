/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/** Failure reported by the gateway (or the network), with an HTTP-like code. */
public class SusException extends Exception {
  public final int code;

  public SusException (int code, String message) {
    super(message);
    this.code = code;
  }
}

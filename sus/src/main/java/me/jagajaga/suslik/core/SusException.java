/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/** Failure reported by the gateway (or the network), with an HTTP-like code. */
public class SusException extends Exception {
  public final int code;
  /** For upload conflicts: the byte offset the server already has, or -1. */
  public long offset = -1;
  /** The error response's body as the gateway sent it (JSON), or null (a 409 on a card answer carries the card). */
  public String body;
  /** True only when the request never got an answer (OkHttp onFailure). */
  public boolean network;
  /** A {@link #network} failure that was a timeout (the server or the way to it did not answer in time). */
  public boolean timeout;
  /** The Retry-After header of a non-2xx answer, in seconds, or -1. */
  public long retryAfterSeconds = -1;

  public SusException (int code, String message) {
    super(message);
    this.code = code;
  }
}

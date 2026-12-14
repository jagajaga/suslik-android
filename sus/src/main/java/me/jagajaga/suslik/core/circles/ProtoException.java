/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

/** Bytes that do not follow the front desk's wire format (frontdesk/PROTOCOL.md). Always fail closed on it. */
public class ProtoException extends RuntimeException {
  public ProtoException (String message) {
    super(message);
  }
}

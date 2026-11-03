/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

/**
 * The gateway's delivery state of an owner message (docs/API.md, "Delivery") as Telegram X shows a send:
 * "sent" normal ticks, "waiting" the clock (the bot gets it once it is back), "failed" the red mark with Resend.
 * Pure, JVM-tested (DeliveryTest).
 */
final class Delivery {
  private Delivery () { }

  static final String SENT = "sent", WAITING = "waiting", FAILED = "failed";

  /** The TDLib sending state of a stored message: null (sent, or a bot message), pending or failed. */
  static TdApi.MessageSendingState sendingState (SusModel.MessageInfo m) {
    if (m.fromBot || m.delivery == null) return null;
    switch (m.delivery) {
      case WAITING:
        return new TdApi.MessageSendingStatePending(TdFactory.WAITING_FOR_BOT);
      case FAILED:
        return new TdApi.MessageSendingStateFailed(error(m), true, false, false, false, 0, 0);
      default:
        return null;
    }
  }

  static TdApi.Error error (SusModel.MessageInfo m) {
    int code = m.deliveryStatus > 0 ? m.deliveryStatus : 503;
    String text = m.deliveryError != null && !m.deliveryError.isEmpty() ? m.deliveryError : "The bot did not get this message";
    return new TdApi.Error(code, text);
  }

  static boolean isWaiting (SusModel.MessageInfo m) {
    return !m.fromBot && WAITING.equals(m.delivery);
  }

  /** A failed message can be sent again: same client id, the gateway re-queues it under the same key. */
  static boolean canResend (SusModel.MessageInfo m) {
    return !m.fromBot && FAILED.equals(m.delivery) && m.clientId != null && !m.clientId.isEmpty();
  }

  /** The local copy of a message being sent again: waiting until the gateway answers. */
  static SusModel.MessageInfo resent (SusModel.MessageInfo m) {
    SusModel.MessageInfo c = copy(m);
    c.delivery = WAITING;
    c.deliveryStatus = 0;
    c.deliveryError = null;
    return c;
  }

  /** The resend itself did not reach the gateway: failed again, with that error. */
  static SusModel.MessageInfo failedLocally (SusModel.MessageInfo m, int status, String error) {
    SusModel.MessageInfo c = copy(m);
    c.delivery = FAILED;
    c.deliveryStatus = status > 0 ? status : 503;
    c.deliveryError = error;
    return c;
  }

  private static SusModel.MessageInfo copy (SusModel.MessageInfo m) {
    SusModel.MessageInfo c = new SusModel.MessageInfo(m.id, m.chatId, m.fromBot, m.text, m.date);
    c.streaming = m.streaming;
    c.clientId = m.clientId;
    c.delivery = m.delivery;
    c.deliveryStatus = m.deliveryStatus;
    c.deliveryError = m.deliveryError;
    c.attachments.addAll(m.attachments);
    c.replyTo = m.replyTo;
    c.replyQuote = m.replyQuote;
    return c;
  }

  /** Whether two copies of a message differ in delivery (the bubble's mark must change). */
  static boolean changed (SusModel.MessageInfo a, SusModel.MessageInfo b) {
    return !java.util.Objects.equals(a.delivery, b.delivery) || a.deliveryStatus != b.deliveryStatus;
  }
}

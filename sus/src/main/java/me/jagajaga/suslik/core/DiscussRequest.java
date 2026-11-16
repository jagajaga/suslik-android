/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.UUID;

/**
 * "Ask Суслик" / "Discuss" on meetings, one at a time: the gateway takes 2-5 s to build the chat, and every tap
 * while it worked used to make another chat (five on 2026-11-03). {@link #start()} gives the request its client
 * key (the gateway returns the chat that key made, however often it is sent) or null while one is running.
 */
// feature: chat.meeting_context
public final class DiscussRequest {
  private String running;

  /** A new request's client key, or null: one is already on its way (the tap is ignored). */
  public synchronized String start () {
    if (running != null) return null;
    running = UUID.randomUUID().toString();
    return running;
  }

  public synchronized boolean isRunning () { return running != null; }

  /** The request answered (a chat or an error): the next tap starts a new one. */
  public synchronized void finish (String key) {
    if (key != null && key.equals(running)) running = null;
  }
}

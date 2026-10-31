/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notify;

import android.content.Context;

/**
 * How bot replies reach this device while no Suslik screen is open.
 *
 * <p>Whatever the transport, the engine stays the single source of notifications: it sees
 * the finished reply and calls {@link SusNotifier#onBotMessage}. A transport only has to make
 * sure the engine is running and connected when a reply arrives.
 *
 * <p>Today the only transport is {@link KeepConnected}: a foreground service keeps the process,
 * and with it the engine's own WebSocket to suslik-gateway, alive. To add Firebase or
 * UnifiedPush later, implement this interface: in {@link #start} obtain the token/endpoint and
 * register it with the gateway (a new API call), and when a push arrives wake the engine
 * ({@code TdlibManager.instance().current()}) so that it connects, refreshes the chat list and
 * notifies as usual. Such a transport does not need {@link SusConnectionService} at all; pick
 * it in {@link SusNotifier#transport()}.
 */
public interface PushTransport {
  /** Signed in, or the app went to the background: make sure replies will arrive. Main thread. */
  void start (Context context);

  /** Signed out or turned off by the user. Main thread. */
  void stop (Context context);

  /** Default transport: keep the live WebSocket open from a foreground service. */
  final class KeepConnected implements PushTransport {
    @Override
    public void start (Context context) {
      SusConnectionService.start(context);
    }

    @Override
    public void stop (Context context) {
      SusConnectionService.stop(context);
    }
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notify;

import android.content.Context;

import me.jagajaga.suslik.core.PushMode;

/**
 * How bot replies reach this device while no Suslik screen is open.
 *
 * <p>Whatever the transport, the engine stays the single source of notifications: it sees
 * the finished reply and calls {@link SusNotifier#onBotMessage}. A transport only has to make
 * sure the engine is running and connected when a reply arrives.
 *
 * <p>The transport in use is {@link ByServer}, which picks by {@link PushMode}: Google push
 * ({@link FirebasePushTransport}) when the server says it has it and this phone has Play services,
 * otherwise {@link KeepConnected} (a foreground service that keeps the engine's own WebSocket to
 * suslik-gateway alive) plus the periodic {@link SusFetchJob}. To add another transport,
 * implement this interface: in {@link #start} obtain the token/endpoint and register it with the
 * gateway, and when a push arrives wake the engine ({@code TdlibManager.instance().current()}) so
 * that it connects, refreshes the chat list and notifies as usual. Pick it in
 * {@link SusNotifier#transport()}.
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

  /**
   * Picks the transport by {@link PushMode}: Google push when the server has it and this phone can
   * use it, otherwise the 15-minute {@link SusFetchJob} plus the background connection. The server
   * is asked on every start; offline, the last answer stands.
   */
  // feature: notify.push
  final class ByServer implements PushTransport {
    private final PushTransport google;
    private final PushTransport keepConnected;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

    ByServer (PushTransport google, PushTransport keepConnected) {
      this.google = google;
      this.keepConnected = keepConnected;
    }

    @Override
    public void start (Context context) {
      Context app = context.getApplicationContext();
      boolean device = SusPush.isBuiltIn() && SusPush.hasPlayServices(app);
      apply(app, PushMode.choose(SusFetchJob.lastServerHasFcm(app), device), false);
      SusFetchJob.readServerHasFcm(app, (has, confirmed) -> main.post(() -> {
        if (SusNotifier.isSignedIn(app)) apply(app, PushMode.choose(has, device), confirmed);
      }));
    }

    private void apply (Context app, PushMode.Mode mode, boolean confirmed) {
      if (mode == PushMode.Mode.FCM) {
        SusFetchJob.cancel(app, false); // a boot catch-up still due runs: it serves Google push mode too
        google.start(app);
      } else {
        SusFetchJob.schedule(app);
        if (PushMode.dropsGoogle(mode, confirmed, SusPush.isActive(app))) google.stop(app);
        keepConnected.start(app);
      }
    }

    @Override
    public void stop (Context context) {
      Context app = context.getApplicationContext();
      SusFetchJob.cancel(app, true);
      SusFetchJob.forgetServerFcm(app); // the next server may differ: never reuse this one's answer
      google.stop(app);
      keepConnected.stop(app);
    }
  }
}

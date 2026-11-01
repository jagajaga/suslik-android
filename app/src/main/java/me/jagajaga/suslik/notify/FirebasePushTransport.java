/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notify;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import me.jagajaga.suslik.core.SusEngine;

/**
 * Google push when this build and phone can do it and the gateway accepts the token: no
 * foreground service and no background socket. Otherwise (no Google Play services, an older
 * gateway, no network for the token) it falls back to {@link PushTransport.KeepConnected},
 * which still follows the "Background connection" switch.
 */
final class FirebasePushTransport implements PushTransport {
  private final PushTransport fallback;
  private final Handler main = new Handler(Looper.getMainLooper());

  FirebasePushTransport (PushTransport fallback) {
    this.fallback = fallback;
  }

  @Override
  public void start (Context context) {
    Context app = context.getApplicationContext();
    if (!SusPush.ensureFirebase(app)) {
      SusPush.setActive(app, false);
      fallback.start(app);
      SusDiagnostics.report(app);
      return;
    }
    if (SusPush.isActive(app)) {
      // Known to work: no service while the token is (re)checked.
      SusEngine.setPushActive(true);
      fallback.stop(app);
    }
    SusPush.register(app, ok -> main.post(() -> {
      if (!SusNotifier.isSignedIn(app)) return;
      SusPush.setActive(app, ok);
      if (ok) {
        fallback.stop(app);
      } else {
        fallback.start(app);
      }
      // after the service has had a moment to stop, so the report shows the real state
      main.postDelayed(() -> SusDiagnostics.report(app), 3000);
    }));
  }

  @Override
  public void stop (Context context) {
    Context app = context.getApplicationContext();
    SusPush.forget(app);
    fallback.stop(app);
  }
}

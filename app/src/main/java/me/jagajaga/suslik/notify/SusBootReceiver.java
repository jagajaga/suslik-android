/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notify;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Restarts {@link SusConnectionService} after a reboot or an app update (and, after an update, removes Telegram X's
 * old system account: {@link me.jagajaga.suslik.legacy.LegacyAccount}). Both broadcasts are
 * exempt from the background foreground-service start limits, and Android 15's boot-time ban
 * does not cover the remoteMessaging type (Android 13 uses dataSync, which it may start then).
 *
 * <p>In every mode it also schedules the one-off catch-up ({@link SusFetchJob#catchUpOnce}): replies that arrived
 * while the phone was off are announced once there is a network, also with Google push (whose push may be lost).
 */
public final class SusBootReceiver extends BroadcastReceiver {
  @Override
  public void onReceive (Context context, Intent intent) {
    String action = intent != null ? intent.getAction() : null;
    if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
      SusConnectionService.startAfterBoot(context);
      if (SusNotifier.isSignedIn(context)) SusFetchJob.catchUpOnce(context); // feature: notify.push
    }
    if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
      me.jagajaga.suslik.legacy.LegacyAccount.remove(context);
    }
  }
}

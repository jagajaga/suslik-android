/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notify;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import org.thunderdog.challegram.MainActivity;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.telegram.TdlibManager;

import me.jagajaga.suslik.ui.SusStrings;

/**
 * Keeps the process, and therefore the engine's WebSocket to the gateway, alive while the app
 * is closed, so that finished bot replies can be notified. Shows a quiet ongoing notification
 * on the "Connection" channel saying whether the live stream is up.
 *
 * <p>Type: {@code remoteMessaging} on Android 14+ (no daily time limit, may start after boot),
 * {@code dataSync} on Android 13, which has neither the remoteMessaging type nor FGS time limits.
 */
public final class SusConnectionService extends Service {
  private static final String TAG = "Suslik";
  /** Foreground notifications cannot carry a tag; an id far from Telegram X's own. */
  static final int NOTIFICATION_ID = 1_975_310_001;

  private static volatile SusConnectionService running;
  private static volatile boolean connected;

  /** Starts the service if the user has it on and is signed in. Never throws. */
  public static void start (Context context) {
    Context app = context.getApplicationContext();
    if (!SusNotifier.isKeepConnected(app) || !SusNotifier.isSignedIn(app) || SusPush.isActive(app)) {
      return; // Google push delivers replies: no background connection needed
    }
    try {
      app.startForegroundService(new Intent(app, SusConnectionService.class));
    } catch (RuntimeException e) {
      // Background start not allowed right now (Android 12+); the next app start retries.
      Log.w(TAG, "connection service not started: " + e);
    }
  }

  public static void stop (Context context) {
    Context app = context.getApplicationContext();
    try {
      app.stopService(new Intent(app, SusConnectionService.class));
    } catch (RuntimeException e) {
      Log.w(TAG, "connection service not stopped: " + e);
    }
  }

  public static boolean isRunning () {
    return running != null;
  }

  /** Engine's live stream state, shown in the ongoing notification. Any thread. */
  static void setConnected (Context context, boolean isConnected) {
    connected = isConnected;
    SusConnectionService s = running;
    if (s == null) {
      return;
    }
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (nm != null) {
      nm.notify(NOTIFICATION_ID, s.buildNotification());
    }
  }

  @Override
  public IBinder onBind (Intent intent) {
    return null;
  }

  @Override
  public void onCreate () {
    super.onCreate();
    running = this;
  }

  @Override
  public int onStartCommand (Intent intent, int flags, int startId) {
    if (!goForeground()) {
      stopSelf();
      return START_NOT_STICKY;
    }
    if (SusPush.isActive(this)) {
      // Started before push came up (or by an older start request): push makes it unnecessary.
      stopForeground(STOP_FOREGROUND_REMOVE);
      stopSelf();
      return START_NOT_STICKY;
    }
    try {
      // Creates or wakes the current account's client, i.e. starts the engine and its socket.
      TdlibManager.instance().current();
    } catch (Throwable t) {
      Log.w(TAG, "cannot wake the engine: " + t);
    }
    return START_STICKY;
  }

  @Override
  public void onDestroy () {
    running = null;
    super.onDestroy();
  }

  private boolean goForeground () {
    SusNotifier.createChannels(this);
    Notification n = buildNotification();
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING);
      } else {
        startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
      }
      return true;
    } catch (RuntimeException e) {
      Log.w(TAG, "startForeground failed: " + e);
      return false;
    }
  }

  private Notification buildNotification () {
    String appName = getString(R.string.AppName);
    String title = String.format(SusStrings.get(connected ? SusStrings.NOTIFY_CONNECTED : SusStrings.NOTIFY_RECONNECTING), appName);
    Intent open = new Intent(this, MainActivity.class)
      .setAction(Intent.ACTION_MAIN)
      .addCategory(Intent.CATEGORY_LAUNCHER)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    PendingIntent tap = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    return new Notification.Builder(this, SusNotifier.CHANNEL_CONNECTION)
      .setSmallIcon(R.drawable.suslik_notification)
      .setContentTitle(title)
      .setContentText(SusStrings.get(SusStrings.NOTIFY_CONNECTION_HINT))
      .setContentIntent(tap)
      .setOngoing(true)
      .setShowWhen(false)
      .setOnlyAlertOnce(true)
      .setCategory(Notification.CATEGORY_SERVICE)
      .build();
  }
}

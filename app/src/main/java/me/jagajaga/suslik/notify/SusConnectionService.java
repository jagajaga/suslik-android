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
// feature: notify.push
public final class SusConnectionService extends Service {
  private static final String TAG = "Suslik";
  /** Foreground notifications cannot carry a tag; an id far from Telegram X's own. */
  static final int NOTIFICATION_ID = 1_975_310_001;

  /** Set only by {@link SusBootReceiver}: this start follows a boot or an app update, so the engine catches up. */
  static final String EXTRA_BOOT = "suslik.boot";

  private static volatile SusConnectionService running;
  private static volatile boolean connected;

  /**
   * Whether the service should run: replies need the live connection (no Google push), or the owner turned on
   * Settings → Meetings → "Upload instantly" (keeps the process alive so a new recording is seen at once).
   */
  static boolean wanted (Context app) {
    return me.jagajaga.suslik.core.UploadPower.serviceWanted(SusNotifier.isSignedIn(app), SusNotifier.isKeepConnected(app),
      SusPush.isActive(app), me.jagajaga.suslik.meetings.SusUploads.isEnabled(app), me.jagajaga.suslik.meetings.SusUploads.isInstant(app));
  }

  /** Starts or stops the service to match {@link #wanted}. Never throws. */
  public static void refresh (Context context) {
    Context app = context.getApplicationContext();
    if (wanted(app)) {
      start(app);
    } else {
      stopNow(app);
    }
  }

  /** Starts the service if it is wanted (see {@link #wanted}). Never throws. */
  public static void start (Context context) {
    start(context, false);
  }

  /** {@link #start} after a boot or an app update ({@link SusBootReceiver}): the engine also catches up. */
  static void startAfterBoot (Context context) {
    start(context, true);
  }

  private static void start (Context context, boolean boot) {
    Context app = context.getApplicationContext();
    if (!wanted(app)) {
      return; // Google push delivers replies and no instant uploads: no background service needed
    }
    try {
      Intent intent = new Intent(app, SusConnectionService.class);
      if (boot) intent.putExtra(EXTRA_BOOT, true);
      app.startForegroundService(intent);
    } catch (RuntimeException e) {
      // Background start not allowed right now (Android 12+); the next app start retries.
      Log.w(TAG, "connection service not started: " + e);
    }
  }

  /** The connection is no longer needed (push works, or signed out): stops unless instant uploads still want it. */
  public static void stop (Context context) {
    Context app = context.getApplicationContext();
    if (wanted(app)) {
      SusConnectionService s = running;
      if (s != null) s.updateNotification();
      return;
    }
    stopNow(app);
  }

  private static void stopNow (Context app) {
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
    s.updateNotification();
  }

  private void updateNotification () {
    NotificationManager nm = getSystemService(NotificationManager.class);
    if (nm != null) {
      nm.notify(NOTIFICATION_ID, buildNotification());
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
    if (!wanted(this)) {
      // Started before push came up (or by an older start request): push makes it unnecessary.
      stopForeground(STOP_FOREGROUND_REMOVE);
      stopSelf();
      return START_NOT_STICKY;
    }
    try {
      // Creates or wakes the current account's client, i.e. starts the engine and its socket.
      org.thunderdog.challegram.telegram.Tdlib tdlib = TdlibManager.instance().current();
      // feature: notify.push
      // Restarted by Android after a kill (no intent) or after a boot: announce what arrived while the process was
      // dead. Never on an app open (that start carries an intent and no boot mark): he is looking at the list.
      if (intent == null || intent.getBooleanExtra(EXTRA_BOOT, false)) {
        tdlib.client().send(new me.jagajaga.suslik.core.SusFunctions.PushWake("start", 0, 0), r -> { });
      }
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
    // Kept for instant uploads only (Google push carries the replies): say that, not the connection state.
    boolean uploadsOnly = SusPush.isActive(this) || !SusNotifier.isKeepConnected(this);
    String title = uploadsOnly
      ? String.format("%s uploads new recordings instantly", appName)
      : String.format(SusStrings.get(connected ? SusStrings.NOTIFY_CONNECTED : SusStrings.NOTIFY_RECONNECTING), appName);
    String text = uploadsOnly
      ? "Turn off in Settings → Meetings"
      : SusStrings.get(SusStrings.NOTIFY_CONNECTION_HINT);
    Intent open = new Intent(this, MainActivity.class)
      .setAction(Intent.ACTION_MAIN)
      .addCategory(Intent.CATEGORY_LAUNCHER)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    PendingIntent tap = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    return new Notification.Builder(this, SusNotifier.CHANNEL_CONNECTION)
      .setSmallIcon(R.drawable.suslik_notification)
      .setContentTitle(title)
      .setContentText(text)
      .setContentIntent(tap)
      .setOngoing(true)
      .setShowWhen(false)
      .setOnlyAlertOnce(true)
      .setCategory(Notification.CATEGORY_SERVICE)
      .build();
  }
}

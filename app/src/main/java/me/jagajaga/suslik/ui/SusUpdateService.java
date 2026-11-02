/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import org.thunderdog.challegram.MainActivity;
import org.thunderdog.challegram.R;

import me.jagajaga.suslik.core.UpdateDownload;

/**
 * The update download while it runs: a foreground service (so it goes on when the app leaves the screen) whose
 * ongoing notification shows the progress bar, "12.3 of 29.2 MB · 1.2 MB/s · 15 s left" and Cancel. When it stops,
 * the notification stays with Retry (resumes) or, once downloaded and checked, Install. Tapping it opens
 * Settings → Updates. The work itself is {@link SusUpdater#runDownload}.
 */
public final class SusUpdateService extends Service {
  private static final String TAG = "SusUpdateService";
  static final String CHANNEL = "suslik_updates";
  private static final int NOTIFICATION_ID = 7311;
  private static final String ACTION_DOWNLOAD = "me.jagajaga.suslik.update.DOWNLOAD", ACTION_CANCEL = "me.jagajaga.suslik.update.CANCEL";

  private volatile boolean running;
  private long lastPost;

  static void start (Context context) {
    Intent i = new Intent(context, SusUpdateService.class).setAction(ACTION_DOWNLOAD);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i);
    else context.startService(i);
  }

  @Nullable
  @Override
  public IBinder onBind (Intent intent) {
    return null;
  }

  @Override
  public int onStartCommand (Intent intent, int flags, int startId) {
    String action = intent != null ? intent.getAction() : null;
    if (ACTION_CANCEL.equals(action)) {
      SusUpdater.cancel();
      if (!running) stopSelf();
      return START_NOT_STICKY;
    }
    createChannel(this);
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        startForeground(NOTIFICATION_ID, build(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
      } else {
        startForeground(NOTIFICATION_ID, build(this));
      }
    } catch (RuntimeException e) {
      Log.w(TAG, "startForeground failed: " + e);
    }
    if (running) return START_NOT_STICKY;
    if (SusUpdater.state() != SusUpdater.DOWNLOADING && !SusUpdater.prepare()) { // Retry from the notification
      stopSelf();
      return START_NOT_STICKY;
    }
    running = true;
    new Thread(() -> {
      SusUpdater.runDownload(getApplicationContext(), this::onProgress);
      running = false;
      finish();
    }, "Suslik update").start();
    return START_NOT_STICKY;
  }

  private void onProgress () {
    long now = SystemClock.uptimeMillis();
    if (SusUpdater.state() == SusUpdater.DOWNLOADING && now - lastPost < 500) return; // the system drops faster updates
    lastPost = now;
    NotificationManager nm = getSystemService(NotificationManager.class);
    if (nm != null) nm.notify(NOTIFICATION_ID, build(this));
  }

  private void finish () {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      stopForeground(STOP_FOREGROUND_DETACH);
    } else {
      stopForeground(false);
    }
    NotificationManager nm = getSystemService(NotificationManager.class);
    if (nm != null) {
      int s = SusUpdater.state();
      if (s == SusUpdater.FAILED || s == SusUpdater.READY) nm.notify(NOTIFICATION_ID, build(this));
      else nm.cancel(NOTIFICATION_ID);
    }
    stopSelf();
  }

  static void createChannel (Context context) {
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (nm == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
    NotificationChannel c = new NotificationChannel(CHANNEL, SusUpdater.t("App updates", "Обновления приложения"), NotificationManager.IMPORTANCE_LOW);
    c.setSound(null, null);
    c.enableVibration(false);
    c.setShowBadge(false);
    nm.createNotificationChannel(c);
  }

  private static PendingIntent openUpdates (Context context) {
    Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse("suslik://settings/updates"), context, MainActivity.class)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    return PendingIntent.getActivity(context, 1, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  private static Notification.Action action (Context context, int icon, String title, PendingIntent pi) {
    return new Notification.Action.Builder(Icon.createWithResource(context, icon), title, pi).build();
  }

  static Notification build (Context context) {
    boolean ru = SusUpdater.ru();
    SusUpdater.Release r = SusUpdater.release();
    String name = context.getString(R.string.AppName) + (r != null ? " " + r.shortName() : "");
    long done = SusUpdater.done(), total = SusUpdater.total();
    Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? new Notification.Builder(context, CHANNEL) : new Notification.Builder(context))
      .setSmallIcon(R.drawable.suslik_notification)
      .setContentIntent(openUpdates(context))
      .setShowWhen(false)
      .setOnlyAlertOnce(true);
    switch (SusUpdater.state()) {
      case SusUpdater.DOWNLOADING: {
        int permille = total > 0 ? (int) Math.min(1000, done * 1000 / total) : 0;
        b.setContentTitle(SusUpdater.t("Downloading ", "Скачивается ") + name)
          .setContentText(UpdateDownload.line(done, total, SusUpdater.speed(), ru))
          .setSubText(UpdateDownload.percent(done, total) + "%")
          .setProgress(1000, permille, total <= 0)
          .setOngoing(true)
          .setCategory(Notification.CATEGORY_PROGRESS)
          .addAction(action(context, R.drawable.baseline_cancel_24, SusUpdater.t("Cancel", "Отмена"),
            PendingIntent.getService(context, 2, new Intent(context, SusUpdateService.class).setAction(ACTION_CANCEL), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)));
        break;
      }
      case SusUpdater.FAILED: {
        Intent retry = new Intent(context, SusUpdateService.class).setAction(ACTION_DOWNLOAD);
        PendingIntent pi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
          ? PendingIntent.getForegroundService(context, 3, retry, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
          : PendingIntent.getService(context, 3, retry, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String at = done > 0 ? " " + SusUpdater.t("at", "на") + " " + UpdateDownload.progress(done, total, ru) : "";
        b.setContentTitle(SusUpdater.t("Update download stopped", "Загрузка обновления остановлена"))
          .setContentText(SusUpdater.t("Stopped", "Остановлено") + at + (SusUpdater.error() != null ? ": " + SusUpdater.error() : ""))
          .setAutoCancel(true)
          .setCategory(Notification.CATEGORY_ERROR)
          .addAction(action(context, R.drawable.baseline_replay_24, SusUpdater.t("Retry", "Повторить"), pi));
        break;
      }
      case SusUpdater.READY: {
        Intent install = SusUpdater.installable(context) ? SusUpdater.installIntent() : null;
        PendingIntent tap = install != null
          ? PendingIntent.getActivity(context, 4, install, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
          : openUpdates(context);
        b.setContentTitle(SusUpdater.t("Update downloaded", "Обновление скачано"))
          .setContentText(SusUpdater.t("Tap to install ", "Нажмите, чтобы установить ") + name)
          .setContentIntent(tap)
          .setAutoCancel(true)
          .addAction(action(context, R.drawable.baseline_system_update_24, SusUpdater.t("Install", "Установить"), tap));
        break;
      }
      default:
        b.setContentTitle(name).setContentText(SusUpdater.t("Preparing the download…", "Готовлю загрузку…")).setProgress(0, 0, true).setOngoing(true);
    }
    return b.build();
  }
}

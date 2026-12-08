/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notify;

import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.PowerManager;

import org.json.JSONObject;
import org.thunderdog.challegram.telegram.TdlibManager;

import me.jagajaga.suslik.core.SusFunctions;

/**
 * Tells the gateway what this install is and how its notifications are doing (version, Google
 * Play services, FCM token obtained, the last push error, notification permission, foreground
 * service), so push problems can be seen without the phone. Never includes the token itself.
 */
// feature: settings.diagnostics
public final class SusDiagnostics {
  private SusDiagnostics () { }

  private static volatile String lastSent;
  private static volatile long lastSentAt;
  /** An unchanged report is sent again at most this often. */
  private static final long RESEND_MS = 6 * 60 * 60 * 1000L;

  static JSONObject collect (Context context) throws Exception {
    Context app = context.getApplicationContext();
    JSONObject j = new JSONObject();
    try {
      PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
      j.put("appVersionName", info.versionName);
      j.put("appVersionCode", info.getLongVersionCode());
    } catch (PackageManager.NameNotFoundException ignored) { }
    j.put("androidSdk", Build.VERSION.SDK_INT);
    j.put("model", Build.MANUFACTURER + " " + Build.MODEL);
    j.put("playServices", SusPush.playServicesName(app));
    j.put("firebaseConfigured", SusPush.isBuiltIn());
    j.put("fcmToken", SusPush.tokenObtained(app));
    j.put("pushActive", SusPush.isActive(app));
    j.put("lastPushError", SusPush.lastError(app));
    boolean permission = Build.VERSION.SDK_INT < 33
      || app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    j.put("notificationsPermission", permission);
    NotificationManager nm = app.getSystemService(NotificationManager.class);
    j.put("notificationsEnabled", nm != null && nm.areNotificationsEnabled());
    j.put("foregroundService", SusConnectionService.isRunning());
    j.put("backgroundConnection", SusNotifier.isKeepConnected(app));
    PowerManager pm = app.getSystemService(PowerManager.class);
    j.put("batteryOptimized", pm != null && !pm.isIgnoringBatteryOptimizations(app.getPackageName()));
    // Photos and files on this phone (counts only): what was sent, kept, asked for and downloaded, and how Telegram X's
    // own auto-download is set, so an empty photo bubble can be explained without the phone.
    JSONObject files = new JSONObject(me.jagajaga.suslik.core.FileStats.json());
    try {
      org.thunderdog.challegram.telegram.Tdlib tdlib = TdlibManager.instance().current();
      files.put("autoDownloadMode", tdlib.files().getSuslikAutoDownloadMode());
      files.put("dataSaver", tdlib.files().isDataSaverActive());
      files.put("connection", tdlib.context().watchDog().getConnectionType());
    } catch (Throwable ignored) { }
    j.put("files", files);
    // Recording uploads from this phone: the watcher's timeline (what woke it, last scan / enqueue / upload worker /
    // request, saved → request latencies), standby bucket, background restriction, battery optimisation. Counts
    // and times only.
    try {
      j.put("uploads", me.jagajaga.suslik.meetings.SusUploads.diagnostics(app));
    } catch (Throwable ignored) { }
    // This phone's own update check: when it last looked, what went wrong, an update downloaded but not installed,
    // the newer version it knows of; the server tells from it a phone that stopped updating (feature: updates).
    try {
      j.put("updates", me.jagajaga.suslik.ui.SusUpdater.diagnostics(app));
    } catch (Throwable ignored) { }
    return j;
  }

  /** Sends the report if it changed (or every few hours). Any thread; never throws. */
  public static void report (Context context) {
    try {
      if (!SusNotifier.isSignedIn(context)) return;
      String body = collect(context).toString();
      long now = System.currentTimeMillis();
      if (body.equals(lastSent) && now - lastSentAt < RESEND_MS) return;
      TdlibManager.instance().current().client().send(new SusFunctions.Api("POST", "/api/v1/devices/diagnostics", body), r -> {
        if (r instanceof org.drinkless.tdlib.TdApi.Text) {
          lastSent = body;
          lastSentAt = now;
        }
      });
    } catch (Throwable ignored) { }
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.Nullable;

import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.U;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.tool.UI;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import me.jagajaga.suslik.core.SusFunctions;
import me.jagajaga.suslik.core.UpdateDownload;

/**
 * In-app updates without a store: the gateway serves {@code /app/version.json} and {@code /app/suslik.apk}
 * (published by CI, ranged, ETag = its SHA-256). Checks at most every few hours, asks before downloading, then
 * downloads in {@link SusUpdateService} (a foreground service with the progress notification) while Settings →
 * Updates shows the same progress in Telegram X's file row. A cut download resumes from where it stopped; the APK is
 * checked by size and SHA-256 before it goes to the system installer. Maths, text and resume: sus
 * {@link UpdateDownload}.
 */
// feature: updates.self
public final class SusUpdater {
  private static final String TAG = "SusUpdater";
  private static final long CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L;
  private static final String PREFS = "suslik_updater";

  private SusUpdater () { }

  /** Automatic checks: ask before downloading (default), download on Wi-Fi and then offer to install, or none. */
  public static final String MODE_ASK = "ask", MODE_WIFI = "wifi", MODE_OFF = "off";

  public static String mode (Context context) {
    String m = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("mode", MODE_ASK);
    return MODE_WIFI.equals(m) || MODE_OFF.equals(m) ? m : MODE_ASK;
  }

  public static void setMode (Context context, String mode) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("mode", mode).apply();
  }

  // --- state, shared by the Updates page, the Settings row and the notification ---

  public static final int IDLE = 0, CHECKING = 1, AVAILABLE = 2, DOWNLOADING = 3, FAILED = 4, READY = 5;

  /** The newer release from version.json. */
  public static final class Release {
    public final long code;
    public final String name, sha256, url;
    public final long size;

    Release (long code, String name, String sha256, long size, String url) {
      this.code = code;
      this.name = name;
      this.sha256 = sha256;
      this.size = size;
      this.url = url;
    }

    /** "0.29.1.46400" without the ABI suffix. */
    public String shortName () {
      int dash = name.indexOf('-');
      return dash > 0 ? name.substring(0, dash) : name;
    }
  }

  private static volatile int state = IDLE;
  private static volatile Release release;
  private static volatile long done, total;
  private static volatile double speed;
  private static volatile String error;
  private static volatile File apk;
  private static volatile boolean demo;
  private static UpdateDownload.Options demoOptions;
  private static final AtomicBoolean cancel = new AtomicBoolean();
  private static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();

  public static int state () { return state; }
  @Nullable public static Release release () { return release; }
  public static long done () { return done; }
  public static long total () { return total > 0 ? total : release != null ? release.size : 0; }
  public static double speed () { return speed; }
  @Nullable public static String error () { return error; }

  /** Called on the UI thread whenever the state or the progress changes (progress at most 5 times a second). */
  public static void addListener (Runnable l) { listeners.addIfAbsent(l); }
  public static void removeListener (Runnable l) { listeners.remove(l); }

  private static void changed () {
    UI.post(() -> {
      for (Runnable l : listeners) l.run();
    });
  }

  private static void setState (int s) {
    state = s;
    changed();
  }

  // --- checking ---

  private static boolean unmetered (Context context) {
    android.net.ConnectivityManager cm = context.getSystemService(android.net.ConnectivityManager.class);
    return cm != null && !cm.isActiveNetworkMetered();
  }

  public static void checkLater (ViewController<?> c) {
    SharedPreferences prefs = c.context().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    long last = prefs.getLong("last_check", 0);
    if (MODE_OFF.equals(mode(c.context()))) return;
    if (busy() || System.currentTimeMillis() - last < CHECK_INTERVAL_MS) {
      return;
    }
    prefs.edit().putLong("last_check", System.currentTimeMillis()).apply();
    check(c, false);
  }

  private static boolean busy () {
    return state == CHECKING || state == DOWNLOADING;
  }

  public static void check (ViewController<?> c, boolean userInitiated) {
    if (state == DOWNLOADING) {
      if (userInitiated) openPage(c);
      return;
    }
    if (state == CHECKING) return;
    if (userInitiated && state == READY && apk != null && apk.isFile()) {
      install(c.context());
      return;
    }
    if (userInitiated) setState(CHECKING);
    c.tdlib().client().send(new SusFunctions.GetServerUrl(), result -> {
      String base = result instanceof TdApi.Text ? ((TdApi.Text) result).text : null;
      if (base == null || !base.startsWith("http")) {
        if (state == CHECKING) setState(release != null ? AVAILABLE : IDLE);
        // asked by him: never a check that silently does nothing
        if (userInitiated) UI.showToast("Can't check for updates: this phone isn't signed in to a server.", Toast.LENGTH_LONG);
        return;
      }
      new Thread(() -> fetchManifest(c, base.replaceAll("/+$", ""), userInitiated), "Suslik updater").start();
    });
  }

  public interface Latest {
    void onResult (boolean hasUpdate);
  }

  /** Quietly asks the server whether a newer version exists (no prompt); no answer when it can't be reached. */
  public static void peek (Tdlib tdlib, Context context, Latest latest) {
    tdlib.client().send(new SusFunctions.GetServerUrl(), result -> {
      if (!(result instanceof TdApi.Text)) return;
      String base = ((TdApi.Text) result).text;
      if (base == null || !base.startsWith("http")) return;
      new Thread(() -> {
        try {
          Release r = manifest(base.replaceAll("/+$", ""));
          checked(context, r, null);
          UI.post(() -> latest.onResult(r.code > installedVersionCode(context)));
        } catch (Throwable t) {
          checked(context, null, me.jagajaga.suslik.core.PlainReason.of(t));
        }
      }, "Suslik updater").start();
    });
  }

  private static long installedVersionCode (Context context) {
    try {
      PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
      return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? info.getLongVersionCode() : info.versionCode;
    } catch (Exception e) {
      return Long.MAX_VALUE;
    }
  }

  private static Release manifest (String base) throws Exception {
    HttpURLConnection conn = (HttpURLConnection) new URL(base + "/app/version.json").openConnection();
    conn.setConnectTimeout(15000);
    conn.setReadTimeout(30000);
    if (conn.getResponseCode() != 200) throw new IOException(me.jagajaga.suslik.core.PlainReason.of(conn.getResponseCode(), null));
    String body;
    try (InputStream in = conn.getInputStream()) {
      body = new String(readAll(in), "UTF-8");
    }
    JSONObject v = new JSONObject(body);
    long code = v.getLong("versionCode");
    return new Release(code, v.optString("versionName", String.valueOf(code)), v.optString("sha256", ""), v.optLong("size", 0), base + "/app/suslik.apk");
  }

  // --- what this phone knows of its own update check (the diagnostics' "updates" section) ---

  /**
   * Keeps the outcome of a check of version.json: when, the newer release it found (or none), or why it failed (the
   * newer release found before is kept: it is still out). Then tells the server, which judges whether this phone
   * stopped updating.
   */
  private static void checked (Context context, @Nullable Release found, @Nullable String error) {
    SharedPreferences.Editor e = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
      .putLong("checked_at", System.currentTimeMillis());
    if (error != null) {
      e.putString("check_error", error);
    } else {
      e.remove("check_error");
      if (found != null && found.code > installedVersionCode(context)) {
        e.putString("available_name", found.shortName()).putLong("available_code", found.code);
      } else {
        e.remove("available_name").remove("available_code");
      }
    }
    e.apply();
    me.jagajaga.suslik.notify.SusDiagnostics.report(context);
  }

  /** The diagnostics' "updates" section ({@link me.jagajaga.suslik.core.UpdateCheckReport}). */
  public static JSONObject diagnostics (Context context) {
    SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    int s = state;
    boolean ready = s == READY && apk != null && apk.isFile();
    String problem = me.jagajaga.suslik.core.UpdateCheckReport.problem(prefs.getString("check_error", null),
      s == FAILED ? (error != null ? error : "") : null, ready && !installable(context), MODE_OFF.equals(mode(context)));
    return me.jagajaga.suslik.core.UpdateCheckReport.section(prefs.getLong("checked_at", 0), problem, ready,
      prefs.getString("available_name", null), prefs.getLong("available_code", 0), installedVersionCode(context));
  }

  private static void fetchManifest (ViewController<?> c, String base, boolean userInitiated) {
    try {
      Release r = manifest(base);
      checked(c.context(), r, null);
      if (r.code <= installedVersionCode(c.context())) {
        release = null;
        setState(IDLE);
        if (userInitiated) UI.showToast(SusStrings.get(SusStrings.UP_TO_DATE), Toast.LENGTH_SHORT);
        return;
      }
      offer(c, r, userInitiated);
    } catch (Throwable t) {
      checked(c.context(), null, me.jagajaga.suslik.core.PlainReason.of(t));
      if (state == CHECKING) setState(release != null ? AVAILABLE : IDLE);
      if (userInitiated) UI.showToast(SusStrings.get(SusStrings.UPDATE_FAILED) + me.jagajaga.suslik.core.PlainReason.of(t), Toast.LENGTH_LONG);
    }
  }

  private static void offer (ViewController<?> c, Release r, boolean userInitiated) {
    Release old = release;
    boolean same = old != null && old.code == r.code && old.sha256.equals(r.sha256);
    release = r;
    if (!same) {
      done = 0;
      total = r.size;
      error = null;
      apk = null;
    }
    if (state == DOWNLOADING || (same && state == READY)) {
      changed();
      return;
    }
    setState(AVAILABLE);
    Context context = c.context();
    if (!userInitiated && MODE_WIFI.equals(mode(context)) && unmetered(context)) {
      download(context); // the notification shows it, then the installer asks
      return;
    }
    UI.post(() -> {
      if (c.isDestroyed()) return;
      String info = SusStrings.get(SusStrings.UPDATE_AVAILABLE) + ": " + r.shortName() +
        (r.size > 0 ? " (" + UpdateDownload.size(r.size) + ")" : "");
      c.showOptions(info, new int[] {R.id.btn_done, R.id.btn_cancel},
        new String[] {SusStrings.get(SusStrings.UPDATE_NOW), SusStrings.get(SusStrings.UPDATE_LATER)},
        new int[] {ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL},
        new int[] {R.drawable.baseline_system_update_24, R.drawable.baseline_cancel_24}, (itemView, id) -> {
          if (id == R.id.btn_done) {
            download(context);
            openPage(c);
          }
          return true;
        });
    });
  }

  /** Settings → Updates, unless that is where we are: the download's progress is there. */
  private static void openPage (ViewController<?> c) {
    if (c.isDestroyed() || c instanceof me.jagajaga.suslik.settings.SusUpdatesController) return;
    c.navigateTo(new me.jagajaga.suslik.settings.SusUpdatesController(c.context(), c.tdlib()));
  }

  private static byte[] readAll (InputStream in) throws IOException {
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    byte[] buf = new byte[8192];
    int n;
    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    return out.toByteArray();
  }

  // --- downloading ---

  /** The one action of the update row and its circle: download, cancel, retry (resumes) or install. */
  public static void act (Context context) {
    switch (state) {
      case AVAILABLE:
      case FAILED:
        download(context);
        break;
      case DOWNLOADING:
        cancel();
        break;
      case READY:
        install(context);
        break;
    }
  }

  /** Starts (or, after a failure, resumes) the download in the foreground service. */
  public static void download (Context context) {
    if (!prepare()) return;
    try {
      SusUpdateService.start(context.getApplicationContext());
    } catch (RuntimeException e) { // background start not allowed: download here, with the notification alone
      Log.w(TAG, "no foreground service: " + e);
      new Thread(() -> runDownload(context.getApplicationContext(), null), "Suslik update").start();
    }
  }

  /** Marks the download as running (the service then runs it); false when there is nothing to download or it runs. */
  static boolean prepare () {
    if (release == null || state == DOWNLOADING) return false;
    cancel.set(false);
    error = null;
    setState(DOWNLOADING);
    return true;
  }

  public static void cancel () {
    if (state == DOWNLOADING) cancel.set(true);
  }

  private static File dir (Context context) throws IOException {
    File dir = new File(context.getFilesDir(), "media/updates");
    if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no storage");
    return dir;
  }

  /** Runs on the service's thread. {@code progress} gets every progress step (the notification). */
  static void runDownload (Context context, @Nullable Runnable progress) {
    Release r = release;
    if (r == null) {
      setState(IDLE);
      return;
    }
    try {
      File dir = dir(context);
      String key = "suslik-" + r.code + (r.sha256.length() >= 8 ? "-" + r.sha256.substring(0, 8) : "");
      File partial = new File(dir, key + ".part");
      File target = new File(dir, key + ".apk");
      File[] old = dir.listFiles();
      if (old != null) for (File f : old) if (!f.equals(partial)) //noinspection ResultOfMethodCallIgnored
        f.delete();
      UpdateDownload.Options options = demo ? demoOptions : null;
      UpdateDownload.Report report = UpdateDownload.run(r.url, partial, r.size, r.sha256, (d, t, s) -> {
        done = d;
        total = t;
        speed = s;
        changed();
        if (progress != null) progress.run();
      }, cancel, options);
      Log.i(TAG, "downloaded " + r.name + ": HTTP " + report.httpCode + ", resumed from " + report.resumedFrom + ", sha256 " + report.sha256);
      if (!partial.renameTo(target)) throw new IOException("cannot rename " + partial);
      String other = demo ? null : otherApp(context, target); // the captures' demo shows the download, whatever app it is
      if (other != null) {
        //noinspection ResultOfMethodCallIgnored
        target.delete();
        throw new IOException(other);
      }
      apk = target;
      speed = 0;
      setState(READY);
      me.jagajaga.suslik.notify.SusDiagnostics.report(context); // pending: downloaded, not installed yet
      if (!demo) UI.post(() -> {
        if (UI.isResumed()) install(context); // in front: the installer right away, as before; else the notification
      });
    } catch (UpdateDownload.Cancelled c) {
      Log.i(TAG, "cancelled");
      done = 0;
      speed = 0;
      setState(AVAILABLE);
    } catch (Throwable t) {
      Log.w(TAG, "download failed at " + done + " of " + total + ": " + t);
      error = me.jagajaga.suslik.core.PlainReason.of(t);
      speed = 0;
      setState(FAILED);
      me.jagajaga.suslik.notify.SusDiagnostics.report(context);
    }
    if (progress != null) progress.run();
  }

  /**
   * Suslik and Suslik Exp are two apps side by side (the experimental one has its own application id): an update is
   * offered only to the app it is for. A server serving the other app's APK would otherwise install that app, or
   * update it, from this one. Null when the APK is this app's; else why it is not, in plain words.
   */
  @Nullable
  static String otherApp (Context context, File apk) {
    PackageInfo info = context.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
    String pkg = info != null ? info.packageName : null;
    if (context.getPackageName().equals(pkg)) return null;
    if (pkg == null) return "The downloaded update isn't an app this phone can read.";
    return "Your server's update is for " + (pkg.endsWith(".exp") ? "Suslik Exp" : "Suslik") + ", not this app.";
  }

  static boolean installable (Context context) {
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.getPackageManager().canRequestPackageInstalls();
  }

  /** The system installer for the downloaded APK, or null (none, or the unknown-sources permission is missing). */
  @Nullable
  static Intent installIntent () {
    File f = apk;
    if (f == null || !f.isFile()) return null;
    Uri uri = U.contentUriFromFile(f);
    if (uri == null) return null;
    Intent intent = new Intent(Intent.ACTION_VIEW);
    intent.setDataAndType(uri, "application/vnd.android.package-archive");
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
    return intent;
  }

  public static void install (Context context) {
    if (!installable(context)) {
      UI.showToast(SusStrings.get(SusStrings.UPDATE_ALLOW_INSTALL), Toast.LENGTH_LONG);
      Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.getPackageName()));
      settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      context.startActivity(settings);
      return;
    }
    Intent intent = installIntent();
    if (intent == null) {
      UI.showToast(SusStrings.get(SusStrings.UPDATE_FAILED) + "file", Toast.LENGTH_LONG);
      apk = null;
      setState(release != null ? AVAILABLE : IDLE);
      return;
    }
    context.startActivity(intent);
  }

  // --- what the row and the notification say ---

  /** Subtitles for the update row, longest first (the row shows the first that fits). */
  public static String[] lines () {
    Release r = release;
    long size = total();
    switch (state) {
      case CHECKING:
        return new String[] {"Checking…"};
      case AVAILABLE:
        return new String[] {UpdateDownload.size(size) + " · tap to download", UpdateDownload.size(size)};
      case DOWNLOADING:
        return new String[] {
          UpdateDownload.line(done, size, speed),
          UpdateDownload.progress(done, size) + (UpdateDownload.secondsLeft(done, size, speed) >= 0 ? " · " + UpdateDownload.timeLeft(UpdateDownload.secondsLeft(done, size, speed)) : ""),
          UpdateDownload.progress(done, size)
        };
      case FAILED: {
        String at = done > 0 ? UpdateDownload.progress(done, size) : "";
        String err = error != null ? error : "";
        return new String[] {
          "Stopped" + (at.isEmpty() ? "" : " at " + at) + (err.isEmpty() ? "" : ": " + err) + " · tap to retry",
          "Stopped" + (at.isEmpty() ? "" : " at " + at) + " · tap to retry",
          "Stopped · tap to retry"
        };
      }
      case READY:
        return new String[] {"Downloaded and checked · tap to install", "Downloaded · tap to install"};
      default:
        return new String[] {r != null ? UpdateDownload.size(size) : ""};
    }
  }

  /** Settings root's "Updates" value while something is going on, else null. */
  @Nullable
  public static String summary () {
    switch (state) {
      case DOWNLOADING: return "Downloading " + UpdateDownload.percent(done, total()) + "%";
      case FAILED: return "Download stopped";
      case READY: return "Ready to install";
      default: return null;
    }
  }

  // --- demo (emulator captures: suslik://settings/demo-update…) ---

  /** The gateway the demo downloads the published APK from (the offline demo has none; the build has no default). */
  @Nullable
  public static volatile String demoServer;

  /**
   * Downloads the real published APK, slowed to 600 KB/s so a capture lands mid-way. {@code cutAt} &gt; 0 cuts the
   * connection after that share of it (a failure to retry from); {@code fresh} drops what earlier runs left.
   */
  public static void demoStart (Context context, boolean fresh, float cutAt) {
    new Thread(() -> {
      try {
        String server = demoServer;
        if (server == null || !server.startsWith("http")) {
          Log.w(TAG, "demo update: no server (suslik://settings/demo-update-server=<url> first)");
          return;
        }
        Release r = manifest(server.replaceAll("/+$", ""));
        if (state == DOWNLOADING) {
          cancel.set(true);
          for (int i = 0; i < 50 && state == DOWNLOADING; i++) Thread.sleep(100);
        }
        if (fresh) {
          File[] old = dir(context).listFiles();
          if (old != null) for (File f : old) //noinspection ResultOfMethodCallIgnored
            f.delete();
          done = 0;
        }
        demo = true;
        UpdateDownload.Options o = new UpdateDownload.Options();
        o.throttleBytesPerSecond = 600 * 1024;
        o.failAtBytes = cutAt > 0 ? (long) (r.size * cutAt) : 0;
        demoOptions = o;
        release = r;
        total = r.size;
        state = AVAILABLE;
        UI.post(() -> download(context));
      } catch (Throwable t) {
        Log.w(TAG, "demo update: " + t);
      }
    }, "Suslik update demo").start();
  }
}

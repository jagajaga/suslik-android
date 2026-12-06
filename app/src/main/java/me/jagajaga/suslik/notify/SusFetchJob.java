/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notify;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.telegram.TdlibManager;

import java.util.concurrent.atomic.AtomicBoolean;

import me.jagajaga.suslik.core.PushMode;
import me.jagajaga.suslik.core.SusFunctions;

/**
 * Replies for a phone whose server has no Google push: every 15 minutes Android starts this job
 * (the process may be cold), the engine catches up over HTTPS ({@link SusFunctions.PushWake} of
 * kind "fetch", the same refresh a Google push triggers) and {@link SusNotifier} posts what is new.
 * Scheduled while the mode is {@link PushMode.Mode#BACKGROUND_FETCH} and the app is signed in.
 *
 * <p>Also, once after a boot or an app update in every mode ({@link #catchUpOnce}, job {@link #BOOT_JOB_ID}): the
 * engine starts as soon as there is a network and announces the replies that arrived while the phone was off
 * (kind "start"), not at the next fetch or never (Google push mode, a push that was lost).
 */
// feature: notify.push
public final class SusFetchJob extends JobService {
  private static final String TAG = "Suslik";
  /** Stable, so that {@code adb shell cmd jobscheduler run -f <package> 7101} runs it. */
  public static final int JOB_ID = 7101;
  /** The one-off catch-up after a boot or an app update ({@link #catchUpOnce}); never rescheduled. */
  public static final int BOOT_JOB_ID = 7102;
  private static final long PERIOD_MS = 15 * 60_000L;
  /** Well inside the time a job may run; the engine normally answers in a second or two. */
  private static final long WAIT_MS = 25_000L;
  private static final String PREFS = "suslik_fetch";
  private static final String KEY_SERVER_FCM = "server_fcm";

  private final Handler main = new Handler(Looper.getMainLooper());

  /** Schedules the periodic fetch unless it is already scheduled (which would restart its period). */
  static void schedule (Context context) {
    Context app = context.getApplicationContext();
    JobScheduler js = app.getSystemService(JobScheduler.class);
    if (js == null || js.getPendingJob(JOB_ID) != null) return;
    JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(app, SusFetchJob.class))
      .setPeriodic(PERIOD_MS)
      .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
      .setPersisted(true)
      .build();
    if (js.schedule(job) != JobScheduler.RESULT_SUCCESS) Log.w(TAG, "background fetch: could not schedule");
  }

  /** Signed out, or Google push took over: the periodic fetch stops; [andBoot]: the boot catch-up too. */
  static void cancel (Context context, boolean andBoot) {
    JobScheduler js = context.getApplicationContext().getSystemService(JobScheduler.class);
    if (js == null) return;
    js.cancel(JOB_ID);
    if (andBoot) js.cancel(BOOT_JOB_ID);
  }

  /**
   * After a boot or an app update, in every mode while signed in: one run as soon as there is a network, which starts
   * the engine and announces the replies that arrived meanwhile.
   */
  static void catchUpOnce (Context context) {
    Context app = context.getApplicationContext();
    JobScheduler js = app.getSystemService(JobScheduler.class);
    if (js == null) return;
    JobInfo job = new JobInfo.Builder(BOOT_JOB_ID, new ComponentName(app, SusFetchJob.class))
      .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
      .build();
    try {
      if (js.schedule(job) != JobScheduler.RESULT_SUCCESS) Log.w(TAG, "catch-up after a start: could not schedule");
    } catch (RuntimeException e) {
      Log.w(TAG, "catch-up after a start: " + e);
    }
  }

  /**
   * What the server said last time. Before it has answered once, Google push that already works
   * (the owner's install) counts as "yes", so that an upgrade never switches it off unasked.
   */
  static boolean lastServerHasFcm (Context context) {
    SharedPreferences p = prefs(context);
    return p.contains(KEY_SERVER_FCM) ? p.getBoolean(KEY_SERVER_FCM, false) : SusPush.isActive(context);
  }

  /** Sign-out: the remembered answer belongs to the server just left. */
  static void forgetServerFcm (Context context) {
    prefs(context).edit().remove(KEY_SERVER_FCM).apply();
  }

  /** Asks the server whether it has Google push ({@code GET /api/v1/push}); {@code done} runs on any thread. */
  static void readServerHasFcm (Context context, ServerAnswer done) {
    Context app = context.getApplicationContext();
    try {
      Tdlib tdlib = TdlibManager.instance().current();
      tdlib.client().send(new SusFunctions.Api("GET", "/api/v1/push", null), r -> {
        boolean has = lastServerHasFcm(app);
        boolean confirmed = false;
        if (r instanceof TdApi.Text) {
          try {
            has = new JSONObject(((TdApi.Text) r).text).optBoolean("fcm", false);
            if (SusNotifier.isSignedIn(app)) prefs(app).edit().putBoolean(KEY_SERVER_FCM, has).apply(); // not after a sign-out
            confirmed = true;
          } catch (Exception e) {
            Log.w(TAG, "background fetch: unreadable push answer");
          }
        } // offline or an older server: keep what we knew
        done.onAnswer(has, confirmed);
      });
    } catch (Throwable t) {
      Log.w(TAG, "background fetch: no account to ask: " + t);
      done.onAnswer(lastServerHasFcm(app), false);
    }
  }

  interface ServerAnswer {
    /** {@code confirmed}: the server really answered (otherwise this is the remembered value). */
    void onAnswer (boolean serverHasFcm, boolean confirmed);
  }

  private static SharedPreferences prefs (Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  @Override
  public boolean onStartJob (JobParameters params) {
    if (!SusNotifier.isSignedIn(this)) {
      cancel(this, true);
      return false;
    }
    // The boot catch-up announces like a restart; the periodic one like a fetch (both catch up, see SusEngine).
    String kind = params.getJobId() == BOOT_JOB_ID ? "start" : "fetch";
    AtomicBoolean finished = new AtomicBoolean();
    Runnable finish = () -> {
      if (finished.compareAndSet(false, true)) jobFinished(params, false);
    };
    try {
      // Starts the engine on a cold process, as a Google push does (SusFirebaseService).
      Tdlib tdlib = TdlibManager.instance().current();
      tdlib.client().send(new SusFunctions.PushWake(kind, 0, 0), r -> main.post(finish));
    } catch (Throwable t) {
      Log.w(TAG, "background fetch failed: " + t);
      return false;
    }
    main.postDelayed(finish, WAIT_MS);
    return true;
  }

  @Override
  public boolean onStopJob (JobParameters params) {
    return false; // the next period tries again (the boot catch-up: the next wake of any kind does)
  }
}

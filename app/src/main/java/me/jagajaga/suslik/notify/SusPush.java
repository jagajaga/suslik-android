/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notify;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.GoogleApiAvailability;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;

import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.thunderdog.challegram.BuildConfig;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.telegram.TdlibManager;

import me.jagajaga.suslik.core.SusEngine;
import me.jagajaga.suslik.core.SusFunctions;

/**
 * Google push (FCM). Only Firebase Messaging is used (no Analytics or other Firebase SDKs), and
 * it is set up by hand from values the build read from google-services.json, so builds without
 * that file simply have no push. Pushes carry no message content (see {@link SusFirebaseService}).
 */
// feature: notify.push
public final class SusPush {
  private static final String TAG = "Suslik";
  private static final String PREFS = "suslik_push";
  private static final String KEY_ACTIVE = "active";
  private static final String KEY_TOKEN = "token";
  private static final String KEY_REGISTERED_AT = "registered_at";
  private static final String KEY_LAST_ERROR = "last_error";
  private static final String KEY_TOKEN_OBTAINED = "token_obtained";
  /** Re-register an unchanged token at most this often (the gateway may have been reset). */
  private static final long REREGISTER_MS = 24 * 60 * 60 * 1000L;

  private SusPush () { }

  public interface Result {
    void onResult (boolean ok);
  }

  /** This build carries a Firebase configuration. */
  public static boolean isBuiltIn () {
    return !BuildConfig.SUSLIK_FCM_APP_ID.isEmpty() && !BuildConfig.SUSLIK_FCM_SENDER_ID.isEmpty();
  }

  static boolean hasPlayServices (Context context) {
    return playServicesStatus(context) == ConnectionResult.SUCCESS;
  }

  /** Google Play services availability code (ConnectionResult), -1 if it cannot be asked. */
  public static int playServicesStatus (Context context) {
    try {
      return GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context.getApplicationContext());
    } catch (Throwable t) {
      return -1;
    }
  }

  public static String playServicesName (Context context) {
    int code = playServicesStatus(context);
    switch (code) {
      case ConnectionResult.SUCCESS: return "SUCCESS";
      case ConnectionResult.SERVICE_MISSING: return "SERVICE_MISSING";
      case ConnectionResult.SERVICE_UPDATING: return "SERVICE_UPDATING";
      case ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED: return "SERVICE_VERSION_UPDATE_REQUIRED";
      case ConnectionResult.SERVICE_DISABLED: return "SERVICE_DISABLED";
      case ConnectionResult.SERVICE_INVALID: return "SERVICE_INVALID";
      case -1: return "UNAVAILABLE";
      default: return "CODE_" + code;
    }
  }

  /** Why push is not working, for diagnostics ("" when it is). */
  public static String lastError (Context context) {
    return prefs(context).getString(KEY_LAST_ERROR, "");
  }

  public static boolean tokenObtained (Context context) {
    return prefs(context).getBoolean(KEY_TOKEN_OBTAINED, false);
  }

  static void setError (Context context, String error) {
    prefs(context).edit().putString(KEY_LAST_ERROR, error == null ? "" : error).apply();
    if (error != null && !error.isEmpty()) Log.w(TAG, "push: " + error);
  }

  /** Sets up Firebase once. False when this build or this phone cannot do Google push. */
  static synchronized boolean ensureFirebase (Context context) {
    Context app = context.getApplicationContext();
    if (!isBuiltIn()) {
      setError(app, "this build has no Firebase configuration");
      return false;
    }
    if (!hasPlayServices(app)) {
      setError(app, "Google Play services: " + playServicesName(app));
      return false;
    }
    try {
      if (FirebaseApp.getApps(app).isEmpty()) {
        FirebaseApp.initializeApp(app, new FirebaseOptions.Builder()
          .setApplicationId(BuildConfig.SUSLIK_FCM_APP_ID)
          .setApiKey(BuildConfig.SUSLIK_FCM_API_KEY)
          .setProjectId(BuildConfig.SUSLIK_FCM_PROJECT_ID)
          .setGcmSenderId(BuildConfig.SUSLIK_FCM_SENDER_ID)
          .build());
      }
      FirebaseMessaging.getInstance().setAutoInitEnabled(true);
      return true;
    } catch (Throwable t) {
      setError(app, "Firebase setup failed: " + t);
      return false;
    }
  }

  private static SharedPreferences prefs (Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  /** Google push is set up and the gateway took this device's token. */
  public static boolean isActive (Context context) {
    return prefs(context).getBoolean(KEY_ACTIVE, false);
  }

  static void setActive (Context context, boolean active) {
    prefs(context).edit().putBoolean(KEY_ACTIVE, active).apply();
    SusEngine.setPushActive(active);
  }

  /** Gets the current token and registers it with the gateway. Any thread; result on any thread. */
  static void register (Context context, Result result) {
    Context app = context.getApplicationContext();
    if (!ensureFirebase(app)) {
      result.onResult(false);
      return;
    }
    try {
      FirebaseMessaging.getInstance().getToken().addOnCompleteListener(task -> {
        if (!task.isSuccessful() || task.getResult() == null || task.getResult().isEmpty()) {
          prefs(app).edit().putBoolean(KEY_TOKEN_OBTAINED, false).apply();
          setError(app, "no FCM token: " + task.getException());
          result.onResult(false);
          return;
        }
        prefs(app).edit().putBoolean(KEY_TOKEN_OBTAINED, true).apply();
        sendToken(app, task.getResult(), false, result);
      });
    } catch (Throwable t) {
      setError(app, "FCM token request failed: " + t);
      result.onResult(false);
    }
  }

  /** Registers token with the gateway (skipped if it already has it, unless forced). */
  static void sendToken (Context context, String token, boolean force, Result result) {
    SharedPreferences p = prefs(context);
    long now = System.currentTimeMillis();
    if (!force && isActive(context) && token.equals(p.getString(KEY_TOKEN, null)) && now - p.getLong(KEY_REGISTERED_AT, 0) < REREGISTER_MS) {
      result.onResult(true);
      return;
    }
    String body;
    try {
      body = new JSONObject().put("token", token).toString();
    } catch (Exception e) {
      result.onResult(false);
      return;
    }
    Tdlib tdlib;
    try {
      tdlib = TdlibManager.instance().current();
    } catch (Throwable t) {
      setError(context, "no account to register with: " + t);
      result.onResult(false);
      return;
    }
    tdlib.client().send(new SusFunctions.Api("PUT", "/api/v1/push/fcm", body), r -> {
      boolean ok = r instanceof TdApi.Text;
      if (ok) {
        p.edit().putString(KEY_TOKEN, token).putLong(KEY_REGISTERED_AT, now).apply();
        setError(context, "");
      } else {
        setError(context, "gateway did not take the token: " + (r instanceof TdApi.Error ? ((TdApi.Error) r).code + " " + me.jagajaga.suslik.core.PlainReason.of(r, null) : String.valueOf(r)));
      }
      result.onResult(ok);
    });
  }

  /** Signed out: forget the token here (the gateway drops it with the device). */
  static void forget (Context context) {
    prefs(context).edit().clear().apply();
    SusEngine.setPushActive(false);
    if (ensureFirebase(context)) {
      try {
        FirebaseMessaging.getInstance().deleteToken();
      } catch (Throwable ignored) { }
    }
  }
}

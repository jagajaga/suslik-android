/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notify;

import android.util.Log;

import androidx.annotation.NonNull;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.telegram.TdlibManager;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import me.jagajaga.suslik.core.SusFunctions;

/**
 * Receives the gateway's content-free pushes ({@code kind}, {@code chatId}, {@code messageId};
 * never any text) and lets the engine fetch what happened over HTTPS and notify as usual.
 * Runs on Firebase's background thread, which may block for a few seconds.
 */
public final class SusFirebaseService extends FirebaseMessagingService {
  private static final String TAG = "Suslik";
  /** Well inside the time Android gives a high-priority message. */
  private static final long WAIT_SECONDS = 15;

  @Override
  public void onMessageReceived (@NonNull RemoteMessage message) {
    Map<String, String> data = message.getData();
    String kind = data.get("kind");
    if (kind == null || !SusNotifier.isSignedIn(this)) return;
    if ("test".equals(kind)) {
      SusNotifier.showTest(this, "Google push");
      return;
    }
    // feature: asks.list
    // a new digest or an urgent ask (circles): content-free, an inbox item of kind asks whose target is suslik://asks,
    // so its notice (the server's words, fetched by id) opens Asks directly
    if ("inbox".equals(kind) || "asks".equals(kind)) {
      String id = data.get("id");
      Log.i(TAG, "push inbox priority=" + message.getPriority());
      if (id != null && !id.isEmpty()) me.jagajaga.suslik.inbox.SusInbox.onPushBlocking(this, id);
      return;
    }
    long chatId = parse(data.get("chatId"));
    long messageId = parse(data.get("messageId"));
    long started = System.currentTimeMillis();
    Log.i(TAG, "push " + kind + " chat=" + chatId + " priority=" + message.getPriority() + "/" + message.getOriginalPriority());
    CountDownLatch done = new CountDownLatch(1);
    try {
      Tdlib tdlib = TdlibManager.instance().current(); // starts the engine on a cold start
      tdlib.client().send(new SusFunctions.PushWake(kind, chatId, messageId), r -> done.countDown());
      if (!done.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
        Log.w(TAG, "push " + kind + ": engine did not finish in time");
      } else {
        Log.i(TAG, "push " + kind + " handled in " + (System.currentTimeMillis() - started) + " ms");
      }
    } catch (Throwable t) {
      Log.w(TAG, "push failed: " + t);
    }
  }

  @Override
  public void onNewToken (@NonNull String token) {
    if (!SusNotifier.isSignedIn(this)) return;
    SusPush.sendToken(this, token, true, ok -> {
      SusPush.setActive(this, ok);
      SusDiagnostics.report(this);
    });
  }

  private static long parse (String s) {
    try {
      return s != null ? Long.parseLong(s) : 0;
    } catch (NumberFormatException e) {
      return 0;
    }
  }
}

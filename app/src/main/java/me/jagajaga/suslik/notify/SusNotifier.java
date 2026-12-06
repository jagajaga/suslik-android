/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.notify;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import org.thunderdog.challegram.MainActivity;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.telegram.TdlibManager;
import org.thunderdog.challegram.tool.Intents;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import me.jagajaga.suslik.core.NotifyOnce;
import me.jagajaga.suslik.core.SusEngine;
import me.jagajaga.suslik.ui.SusStrings;

/**
 * Suslik's own notifications (Telegram X's pipeline needs TDLib notification updates, which
 * the engine does not emit): one notification per chat for finished bot replies, the
 * connection service while signed in, and the app's foreground/background and network signals
 * for the engine. Installed once from {@code BaseApplication.onCreate}.
 */
public final class SusNotifier implements SusEngine.Notifier {
  private static final String TAG = "Suslik";
  public static final String CHANNEL_MESSAGES = "suslik_messages";
  static final String CHANNEL_CONNECTION = "suslik_connection";
  /** Tag of chat notifications, so that Telegram X's own cancel-by-id never touches them. */
  static final String NOTIFICATION_TAG = "suslik.chat";
  private static final String PREFS = "suslik_notify";
  private static final String KEY_KEEP_CONNECTED = "keep_connected";
  private static final String KEY_SIGNED_IN = "signed_in";
  private static final String KEY_ENABLED = "enabled";
  private static final String KEY_PREVIEW = "preview";
  private static final String KEY_MUTED = "muted_chats";
  /** Each chat's newest notified reply ({@link NotifyOnce}): this prefix and the chat id. */
  private static final String KEY_NOTIFIED = "notified_";
  /** Whose account the marks are ({@link NotifyOnce.Store#marksFor}). */
  private static final String KEY_MARKS_FOR = "marks_for";
  /** The group of chat notifications posted without a sound ({@link #post}). */
  private static final String QUIET_GROUP = "suslik.quiet";
  /** Replies kept per chat notification. */
  private static final int LINES = 6;

  private static volatile SusNotifier instance;

  private static final class Line {
    final String text;
    final long time;
    /** TdApi message id of the reply. */
    final long messageId;

    Line (String text, long time, long messageId) {
      this.text = text;
      this.time = time;
      this.messageId = messageId;
    }
  }

  private final Context context;
  private final Handler main = new Handler(Looper.getMainLooper());
  /** Recent replies per chat notification; guarded by itself. */
  private final Map<Long, List<Line>> lines = new HashMap<>();
  private final PushTransport transport = new PushTransport.ByServer(new FirebasePushTransport(new PushTransport.KeepConnected()), new PushTransport.KeepConnected());
  private int startedActivities;

  private SusNotifier (Context context) {
    this.context = context;
  }

  /** The demo's sample notifications (design 13): a reply in a chat, as the engine would announce it. */
  public static void demoReply (long chatId, String chatTitle, String text) {
    SusNotifier n = instance;
    if (n == null) return;
    n.onChatRead(chatId); // one line, not the lines of earlier demo runs
    n.onBotMessage(chatId, chatTitle, "", text, System.currentTimeMillis(), false);
  }

  /** One of Unicode's transliterations to Latin for the demo search (android.icu, API 29+), made on first use. */
  @androidx.annotation.RequiresApi(29)
  private static final class DemoLatin implements java.util.function.UnaryOperator<String> {
    private final String id;
    private android.icu.text.Transliterator latin;
    private boolean missing;

    DemoLatin (String id) {
      this.id = id;
    }

    @Override
    public synchronized String apply (String s) {
      if (latin == null && !missing) {
        try {
          latin = android.icu.text.Transliterator.getInstance(id);
        } catch (IllegalArgumentException e) {
          missing = true; // not in this phone's ICU
        }
      }
      if (latin == null) return null;
      return latin.transliterate(s);
    }
  }

  public static void install (Application app) {
    if (instance != null) {
      return;
    }
    SusNotifier n = new SusNotifier(app.getApplicationContext());
    instance = n;
    me.jagajaga.suslik.core.FakeBackend.setMenuStateFile(new java.io.File(app.getFilesDir(), "demo-menu-state.json"));
    me.jagajaga.suslik.core.FakeBackend.setKeptFile(new java.io.File(app.getFilesDir(), "demo-kept-messages.json"));
    if (android.os.Build.VERSION.SDK_INT >= 29) {
      me.jagajaga.suslik.core.FakeBackend.setTransliterators(java.util.Arrays.asList(
        new DemoLatin("Russian-Latin/BGN; Any-Latin; Latin-ASCII"), new DemoLatin("Any-Latin; Latin-ASCII")));
    }
    createChannels(app);
    SusEngine.setAppInBackground(true); // until an activity starts
    SusEngine.setPushActive(SusPush.isActive(app)); // no background socket on a cold start when push works
    app.registerActivityLifecycleCallbacks(n.lifecycle);
    // feature: notify.push
    if (isSignedIn(app)) n.main.post(() -> n.transport.start(app)); // process start: choose Google push or the background fetch
    try {
      ConnectivityManager cm = app.getSystemService(ConnectivityManager.class);
      if (cm != null) cm.registerDefaultNetworkCallback(n.network);
    } catch (RuntimeException e) {
      Log.w(TAG, "no network callback: " + e);
    }
    SusEngine.setNotifier(n);
  }

  /** The transport in use; see {@link PushTransport} for adding Firebase/UnifiedPush. */
  PushTransport transport () {
    return transport;
  }

  // Settings

  private static SharedPreferences prefs (Context context) {
    return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  /** Whether to keep the connection (and notifications) going while the app is closed. */
  public static boolean isKeepConnected (Context context) {
    return prefs(context).getBoolean(KEY_KEEP_CONNECTED, true);
  }

  public static void setKeepConnected (Context context, boolean enabled) {
    prefs(context).edit().putBoolean(KEY_KEEP_CONNECTED, enabled).apply();
    // Only the fallback connection: with Google push on there is no service to start or stop.
    if (enabled && !SusPush.isActive(context)) {
      SusConnectionService.start(context);
    } else if (!enabled) {
      SusConnectionService.stop(context);
    }
  }

  /** Whether reply notifications can really reach this phone. */
  public static me.jagajaga.suslik.core.NotifyHealth.Problem problem (Context context) {
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    boolean android = nm == null || nm.areNotificationsEnabled();
    NotificationChannel channel = nm != null ? nm.getNotificationChannel(CHANNEL_MESSAGES) : null;
    boolean channelOn = channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    return me.jagajaga.suslik.core.NotifyHealth.problem(isEnabled(context), android, channelOn, SusPush.isActive(context), isKeepConnected(context));
  }

  /** Whether finished replies are notified at all (the app's own switch, under Android's). */
  public static boolean isEnabled (Context context) {
    return prefs(context).getBoolean(KEY_ENABLED, true);
  }

  public static void setEnabled (Context context, boolean enabled) {
    prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
  }

  /** Whether the notification shows the reply text, or only that a reply came. */
  public static boolean isPreviewEnabled (Context context) {
    return prefs(context).getBoolean(KEY_PREVIEW, true);
  }

  public static void setPreviewEnabled (Context context, boolean enabled) {
    prefs(context).edit().putBoolean(KEY_PREVIEW, enabled).apply();
  }

  /** Chats muted on this device by an older version, until the engine has moved them to the gateway. */
  @Override
  public long[] locallyMutedChats () {
    java.util.Set<String> set = prefs(context).getStringSet(KEY_MUTED, java.util.Collections.emptySet());
    long[] out = new long[set.size()];
    int n = 0;
    for (String id : set) out[n++] = Long.parseLong(id);
    return out;
  }

  @Override
  public void forgetLocalMute (long chatId) {
    java.util.Set<String> set = new java.util.HashSet<>(prefs(context).getStringSet(KEY_MUTED, java.util.Collections.emptySet()));
    set.remove(Long.toString(chatId));
    prefs(context).edit().putStringSet(KEY_MUTED, set).apply();
  }

  public static boolean isSignedIn (Context context) {
    return prefs(context).getBoolean(KEY_SIGNED_IN, false);
  }

  static void createChannels (Context context) {
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (nm == null) return;
    NotificationChannel messages = new NotificationChannel(CHANNEL_MESSAGES, SusStrings.get(SusStrings.NOTIFY_CHANNEL_MESSAGES), NotificationManager.IMPORTANCE_DEFAULT);
    nm.createNotificationChannel(messages);
    NotificationChannel connection = new NotificationChannel(CHANNEL_CONNECTION, SusStrings.get(SusStrings.NOTIFY_CHANNEL_CONNECTION), NotificationManager.IMPORTANCE_LOW);
    connection.setSound(null, null);
    connection.enableVibration(false);
    connection.setShowBadge(false);
    nm.createNotificationChannel(connection);
  }

  // SusEngine.Notifier (engine thread)

  private static int notificationId (long chatId) {
    return (int) (chatId ^ (chatId >>> 32));
  }

  /** Guards the marks: the engine thread and the demo can both post. */
  private final Object once = new Object();

  /** The marks of {@link NotifyOnce}, in the prefs: on disk when written (commit, not apply). */
  private final NotifyOnce.Store marks = new NotifyOnce.Store() {
    @Override
    public long marked (long chatId) {
      return prefs(context).getLong(KEY_NOTIFIED + chatId, 0);
    }

    @Override
    public String marksFor () {
      return prefs(context).getString(KEY_MARKS_FOR, "");
    }

    @SuppressLint("ApplySharedPref") // on disk before anything else can happen to the process
    @Override
    public void write (Map<Long, Long> newMarks, String owner, boolean fresh) {
      SharedPreferences.Editor e = prefs(context).edit();
      if (fresh) removeMarks(e);
      for (Map.Entry<Long, Long> m : newMarks.entrySet()) e.putLong(KEY_NOTIFIED + m.getKey(), m.getValue());
      if (owner != null) e.putString(KEY_MARKS_FOR, owner);
      e.commit();
    }

    @SuppressLint("ApplySharedPref")
    @Override
    public void clear () {
      SharedPreferences.Editor e = prefs(context).edit();
      removeMarks(e);
      e.commit();
    }

    private void removeMarks (SharedPreferences.Editor e) {
      for (String key : prefs(context).getAll().keySet()) {
        if (key.startsWith(KEY_NOTIFIED)) e.remove(key);
      }
      e.remove(KEY_MARKS_FOR);
    }
  };

  @Override
  public boolean onBotMessage (long chatId, String chatTitle, String botName, String preview, long messageId, boolean silent) {
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    // Off (the app's switch, Android's, or no permission): only marked, so turning them on brings no flood.
    boolean on = nm != null && nm.areNotificationsEnabled() && isEnabled(context); // a muted chat never gets here (SusEngine)
    String shown = isPreviewEnabled(context) ? preview : SusStrings.get(SusStrings.NOTIFY_PREVIEW_HIDDEN);
    // The live stream, a push and a catch-up can all announce the same reply (and a push can be redelivered).
    synchronized (once) {
      return NotifyOnce.notify(marks, chatId, messageId, on, () -> post(nm, chatId, chatTitle, shown, messageId, silent));
    }
  }

  @Override
  public boolean marksFor (String owner) {
    synchronized (once) {
      return NotifyOnce.marksFor(marks, owner);
    }
  }

  @Override
  public void markKnown (Map<Long, Long> tdMessageIds, String owner) {
    synchronized (once) {
      if (owner != null) {
        NotifyOnce.seed(marks, owner, tdMessageIds);
      } else {
        NotifyOnce.markKnown(marks, tdMessageIds);
      }
    }
  }

  /** Shows the chat's notification with [messageId] added; false when Android refused it. */
  private boolean post (NotificationManager nm, long chatId, String chatTitle, String preview, long messageId, boolean silent) {
    int id = notificationId(chatId);
    boolean shown = isShown(nm, id);
    List<Line> recent;
    synchronized (lines) {
      List<Line> list = lines.get(chatId);
      if (list == null || !shown) {
        // swiped away (or never shown): start afresh
        list = new ArrayList<>();
        lines.put(chatId, list);
      }
      list.removeIf(line -> line.messageId == messageId); // a post that failed is tried again
      list.add(new Line(preview, System.currentTimeMillis(), messageId));
      while (list.size() > LINES) list.remove(0);
      recent = new ArrayList<>(list);
    }
    // Design 13: the chat's picture, "Suslik · <chat> · 2 min" in the header line, the replies as text.
    StringBuilder text = new StringBuilder();
    for (Line line : recent) {
      if (text.length() > 0) text.append('\n');
      text.append(line.text);
    }
    Notification.Builder b = new Notification.Builder(context, CHANNEL_MESSAGES)
      .setSmallIcon(R.drawable.suslik_notification)
      .setLargeIcon(SusNotifyLook.chat(context, chatId))
      .setSubText(chatTitle)
      .setContentText(text)
      .setStyle(new Notification.BigTextStyle().bigText(text))
      .setCategory(Notification.CATEGORY_MESSAGE)
      .setWhen(System.currentTimeMillis())
      .setShowWhen(true)
      .setAutoCancel(true)
      // feature: app.badge
      .setNumber(me.jagajaga.suslik.core.NotifyBadge.number(unreadChats, otherChatNotifications(nm, id)))
      // the chat at the first reply of this notification (the first unread), highlighted
      .setContentIntent(openChat(chatId, id, recent.get(0).messageId))
      .addAction(SusNotificationActions.reply(context, chatId, id))
      .addAction(SusNotificationActions.markRead(context, chatId, messageId, id));
    // One sound for the replies of one catch-up (the newest); the others arrive quietly. The platform builder has no
    // setSilent: as NotificationCompat does, a quiet one joins a group in which only a summary (never posted) alerts.
    if (silent) b.setGroup(QUIET_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY);
    try {
      nm.notify(NOTIFICATION_TAG, id, b.build());
      return true;
    } catch (RuntimeException e) {
      Log.w(TAG, "cannot notify: " + e);
      return false;
    }
  }

  /** Unread chats of the main list (SusEngine): the launcher badge adds the chat notifications' numbers up to it. */
  private volatile int unreadChats;

  @Override
  public void onUnreadChats (int count) {
    unreadChats = count;
  }

  /** A change made offline was refused once sent (feature cache.offline): it is back as the server has it; say so. */
  @Override
  public void onChangeRefused (String what, String message) {
    me.jagajaga.suslik.cache.SusNet.refused(what, message);
  }

  private static int otherChatNotifications (NotificationManager nm, int id) {
    int n = 0;
    try {
      for (StatusBarNotification s : nm.getActiveNotifications()) {
        if (s.getId() != id && NOTIFICATION_TAG.equals(s.getTag())) n++;
      }
    } catch (RuntimeException ignored) { }
    return n;
  }

  private static boolean isShown (NotificationManager nm, int id) {
    try {
      for (StatusBarNotification s : nm.getActiveNotifications()) {
        if (s.getId() == id && NOTIFICATION_TAG.equals(s.getTag())) return true;
      }
    } catch (RuntimeException ignored) { }
    return false;
  }

  /** suslik://chat/<id>?message=<first reply>: the chat over the chat list, at that reply. */
  private PendingIntent openChat (long chatId, int requestCode, long tdMessageId) {
    me.jagajaga.suslik.core.SusLink link = me.jagajaga.suslik.core.SusLink.chat(chatId, me.jagajaga.suslik.core.TdFactory.toGatewayMessageId(tdMessageId));
    // Opens only in the sign-in it was shown for (feature deeplinks): after a switch, the chat list.
    me.jagajaga.suslik.core.SignIn signIn = me.jagajaga.suslik.core.SusEngine.signIn();
    return PendingIntent.getActivity(context, requestCode, me.jagajaga.suslik.ui.SusLinks.intent(context, link, signIn != null ? signIn.id : null), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  @Override
  public void onTestNotification (String via) {
    showTest(context, via);
  }

  @Override
  public void onInboxItem (String id) {
    me.jagajaga.suslik.inbox.SusInbox.onArrived(context, id);
  }

  /** "suslik-admin notify-test": a notification on the replies channel saying how it arrived. */
  public static void showTest (Context context, String via) {
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (nm == null) return;
    Notification n = new Notification.Builder(context, CHANNEL_MESSAGES)
      .setSmallIcon(R.drawable.suslik_notification)
      .setContentTitle(SusStrings.get(SusStrings.NOTIFY_TEST_TITLE))
      .setContentText(SusStrings.get(SusStrings.NOTIFY_TEST_TEXT).replace("%s", via))
      .setWhen(System.currentTimeMillis())
      .setShowWhen(true)
      .setAutoCancel(true)
      .setContentIntent(PendingIntent.getActivity(context, 2, me.jagajaga.suslik.ui.SusLinks.intent(context, me.jagajaga.suslik.core.SusLink.chats()), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
      .build();
    try {
      nm.notify("suslik.test", 1, n);
    } catch (RuntimeException e) {
      Log.w(TAG, "cannot notify: " + e);
    }
  }

  @Override
  public void onChatRead (long chatId) {
    synchronized (lines) {
      lines.remove(chatId);
    }
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (nm != null) {
      nm.cancel(NOTIFICATION_TAG, notificationId(chatId));
    }
  }

  @Override
  public void onSignedIn () {
    prefs(context).edit().putBoolean(KEY_SIGNED_IN, true).apply();
    main.post(() -> transport.start(context));
    me.jagajaga.suslik.meetings.SusUploads.onOwnerKnown(context); // this account's held recordings go out
  }

  @Override
  public void onOwnerKnown () {
    me.jagajaga.suslik.meetings.SusUploads.onOwnerKnown(context);
  }

  @Override
  public void onSignedOut () {
    prefs(context).edit().putBoolean(KEY_SIGNED_IN, false).apply();
    synchronized (once) {
      marks.clear(); // the next account's chats may have the same ids: its first list starts its marks afresh
    }
    me.jagajaga.suslik.notes.SusNotes.clear(); // recently opened notes
    me.jagajaga.suslik.ui.SusDrawer.clear(context); // the account line of the side menu
    main.post(() -> transport.stop(context));
    synchronized (lines) {
      lines.clear();
    }
    NotificationManager nm = context.getSystemService(NotificationManager.class);
    if (nm == null) return;
    try {
      for (StatusBarNotification s : nm.getActiveNotifications()) {
        // Chats and the inbox: their buttons were this sign-in's. "Reply not sent" stays: it holds the user's text.
        if (NOTIFICATION_TAG.equals(s.getTag()) || me.jagajaga.suslik.inbox.SusInbox.NOTIFICATION_TAG.equals(s.getTag())) nm.cancel(s.getTag(), s.getId());
      }
    } catch (RuntimeException ignored) { }
  }

  @Override
  public void onConnectionState (boolean connected) {
    SusConnectionService.setConnected(context, connected);
    if (connected) SusEngine.recheckOwner(); // a session whose account isn't known yet asks again
    if (connected) SusDiagnostics.report(context); // each connect: version and push state
  }

  // App signals

  private final Application.ActivityLifecycleCallbacks lifecycle = new Application.ActivityLifecycleCallbacks() {
    @Override
    public void onActivityStarted (Activity activity) {
      if (++startedActivities == 1) {
        SusEngine.setAppInBackground(false);
        SusEngine.recheckOwner();
        me.jagajaga.suslik.meetings.SusUploads.onForeground(context); // a recording made meanwhile goes out now
        SusDiagnostics.report(context); // only when it changed: with the background connection, connects are rare
      }
    }

    @Override
    public void onActivityStopped (Activity activity) {
      if (startedActivities > 0 && --startedActivities == 0 && !activity.isChangingConfigurations()) {
        SusEngine.setAppInBackground(true);
        // What this visit changed (a photo sent, files fetched) reaches the server now, not at the next reconnect.
        SusDiagnostics.report(context);
        // Still within the grace period after leaving the foreground, so this may start.
        transport.start(context);
      }
    }

    @Override public void onActivityCreated (Activity activity, Bundle savedInstanceState) { }
    @Override public void onActivityResumed (Activity activity) { }
    @Override public void onActivityPaused (Activity activity) { }
    @Override public void onActivitySaveInstanceState (Activity activity, Bundle outState) { }
    @Override public void onActivityDestroyed (Activity activity) { }
  };

  /** Reconnects at once when the default network changes (Wi-Fi to mobile and back). */
  private final ConnectivityManager.NetworkCallback network = new ConnectivityManager.NetworkCallback() {
    private Network current;
    private boolean seen;

    @Override
    public synchronized void onAvailable (Network n) {
      Network previous = current;
      current = n;
      if (!seen) {
        seen = true; // the network we started on
        return;
      }
      if (!n.equals(previous)) {
        SusEngine.onNetworkChanged();
      }
    }

    @Override
    public synchronized void onLost (Network n) {
      if (n.equals(current)) {
        current = null;
      }
    }
  };
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.junit.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Post, then mark: a reply is notified once, a failed post is tried again, and notifications off never flood later. */
public class NotifyOnceTest {
  /** The prefs, which outlive the process; [log] is what happened, in order. */
  static final class Prefs implements NotifyOnce.Store {
    final Map<Long, Long> marks = new HashMap<>();
    String marksFor = "";
    final List<String> log = new ArrayList<>();
    int writes;

    @Override public long marked (long chatId) { return marks.getOrDefault(chatId, 0L); }
    @Override public String marksFor () { return marksFor; }

    @Override
    public void write (Map<Long, Long> newMarks, String owner, boolean fresh) {
      writes++;
      if (fresh) clear();
      marks.putAll(newMarks);
      if (owner != null) marksFor = owner;
      log.add("mark " + newMarks);
    }

    @Override
    public void clear () {
      marks.clear();
      marksFor = "";
    }
  }

  private static final long PLANS = 3, GROCERIES = 4;

  /** A post that works, logged. */
  private static NotifyOnce.Post shows (Prefs p, long id) {
    return () -> { p.log.add("post " + id); return true; };
  }

  @Test
  public void postsThenMarksAndNeverTwice () {
    Prefs p = new Prefs();
    assertTrue(NotifyOnce.notify(p, PLANS, 7, true, shows(p, 7)));
    assertEquals("posted first, marked after", List.of("post 7", "mark {3=7}"), p.log);
    assertFalse("marked: not again", NotifyOnce.notify(p, PLANS, 7, true, shows(p, 7)));
    assertFalse("an older reply: nothing", NotifyOnce.notify(p, PLANS, 5, true, shows(p, 5)));
    assertEquals(2, p.log.size());
    assertTrue("another chat has its own mark", NotifyOnce.notify(p, GROCERIES, 2, true, shows(p, 2)));
  }

  @Test
  public void aFailedPostLeavesNoMarkAndTheNextRunPostsIt () {
    Prefs p = new Prefs();
    assertFalse(NotifyOnce.notify(p, PLANS, 7, true, () -> false));
    assertEquals(0, p.marked(PLANS));
    assertEquals(0, p.writes);
    assertTrue("the next catch-up posts it", NotifyOnce.notify(p, PLANS, 7, true, shows(p, 7)));
    assertEquals(7, p.marked(PLANS));
  }

  @Test
  public void notificationsOffMarkWithoutPostingSoTurningThemOnBringsNoFlood () {
    Prefs p = new Prefs();
    assertFalse(NotifyOnce.notify(p, PLANS, 7, false, () -> { throw new AssertionError("posted while off"); }));
    assertEquals(7, p.marked(PLANS));
    assertFalse("on again: the old reply stays quiet", NotifyOnce.notify(p, PLANS, 7, true, shows(p, 7)));
    assertTrue("a new one is posted", NotifyOnce.notify(p, PLANS, 8, true, shows(p, 8)));
  }

  @Test
  public void markKnownOnlyRaisesMarksInOneWrite () {
    Prefs p = new Prefs();
    p.marks.put(PLANS, 9L);
    NotifyOnce.markKnown(p, Map.of(PLANS, 4L, GROCERIES, 6L));
    assertEquals(9, p.marked(PLANS));
    assertEquals(6, p.marked(GROCERIES));
    assertEquals(1, p.writes);
    NotifyOnce.markKnown(p, Map.of(PLANS, 9L));
    assertEquals("nothing higher: nothing written", 1, p.writes);
  }

  @Test
  public void seedingMakesTheMarksTheOwnersAndDropsAnotherAccounts () {
    Prefs p = new Prefs();
    assertFalse("no marks yet", NotifyOnce.marksFor(p, "owner-a"));
    NotifyOnce.seed(p, "owner-a", Map.of(PLANS, 9L, GROCERIES, 5L));
    assertTrue(NotifyOnce.marksFor(p, "owner-a"));
    assertFalse(NotifyOnce.marksFor(p, "owner-b"));
    assertFalse("an unknown owner never matches", NotifyOnce.marksFor(p, ""));
    // another account whose chat has the same id but older messages: its marks start afresh, in one write
    int before = p.writes;
    NotifyOnce.seed(p, "owner-b", Map.of(PLANS, 2L));
    assertEquals(before + 1, p.writes);
    assertEquals(2, p.marked(PLANS));
    assertEquals("a chat it doesn't have keeps no mark of the other account", 0, p.marked(GROCERIES));
    assertTrue("its next reply is not silenced by the other account's mark", NotifyOnce.notify(p, PLANS, 3, true, shows(p, 3)));
  }

  @Test
  public void anOldOrSameMarkPostsNothing () {
    Prefs p = new Prefs();
    p.marks.put(PLANS, 7L);
    assertFalse(NotifyOnce.notify(p, PLANS, 7, true, () -> { throw new AssertionError("posted a marked reply"); }));
    assertFalse(NotifyOnce.notify(p, PLANS, 6, false, () -> { throw new AssertionError("posted a marked reply"); }));
    assertEquals(0, p.writes);
  }

  // The app's shell (no JVM test there): the rules above are the only way it posts, marks and starts a catch-up.

  private static final String NOTIFY = "../app/src/main/java/me/jagajaga/suslik/notify/";

  private static String app (String file) {
    return UpstreamPromosGuardTest.code(Path.of(NOTIFY + file));
  }

  @Test
  public void theNotifierPostsAndMarksRepliesOnlyThroughNotifyOnce () {
    String code = app("SusNotifier.java");
    String on = UpstreamPromosGuardTest.body(code, "public boolean onBotMessage (");
    assertTrue(on.contains("NotifyOnce.notify(marks, chatId, messageId, on,"));
    assertFalse("no mark of its own", on.contains(".put"));
    assertTrue("off means Android's switch, the permission and the app's", on.contains("nm.areNotificationsEnabled() && isEnabled(context)"));
    assertEquals("one place posts a chat", code.indexOf("nm.notify(NOTIFICATION_TAG"), code.lastIndexOf("nm.notify(NOTIFICATION_TAG"));
    String post = UpstreamPromosGuardTest.body(code, "private boolean post (");
    assertTrue(post.contains("nm.notify(NOTIFICATION_TAG"));
    assertTrue("a refused post reports it", post.replaceAll("\\s+", " ").contains("return true; } catch (RuntimeException e) { Log.w(TAG, \"cannot notify: \" + e); return false; }"));
    assertTrue("one sound per pass", post.contains("if (silent) b.setGroup(QUIET_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY);"));
    String write = UpstreamPromosGuardTest.body(code, "public void write (");
    assertTrue("on disk when it returns", write.contains("e.commit()"));
    assertFalse(write.contains("apply()"));
  }

  @Test
  public void signingOutForgetsTheMarks () {
    String code = app("SusNotifier.java");
    assertTrue(UpstreamPromosGuardTest.body(code, "public void onSignedOut (").contains("marks.clear()"));
    String clear = UpstreamPromosGuardTest.body(code, "public void clear (");
    assertTrue(clear.contains("removeMarks(e)") && clear.contains("e.commit()"));
    String remove = UpstreamPromosGuardTest.body(code, "private void removeMarks (");
    assertTrue(remove.contains("key.startsWith(KEY_NOTIFIED)") && remove.contains("e.remove(KEY_MARKS_FOR)"));
  }

  @Test
  public void onlyARestartOrABootStartsACatchUpNeverAnAppOpen () {
    String service = app("SusConnectionService.java");
    String start = UpstreamPromosGuardTest.body(service, "public int onStartCommand (");
    int wake = start.indexOf("new me.jagajaga.suslik.core.SusFunctions.PushWake(\"start\"");
    assertTrue(wake > 0);
    assertTrue("only a sticky restart or the boot receiver's start",
      start.substring(0, wake).contains("if (intent == null || intent.getBooleanExtra(EXTRA_BOOT, false))"));
    assertEquals("one start wake", start.indexOf("PushWake("), start.lastIndexOf("PushWake("));
    // the boot mark is set by the boot receiver's start only
    assertTrue(UpstreamPromosGuardTest.body(service, "private static void start (Context context, boolean boot)").contains("if (boot) intent.putExtra(EXTRA_BOOT, true)"));
    assertTrue(UpstreamPromosGuardTest.body(service, "public static void start (Context context)").contains("start(context, false)"));
    String boot = UpstreamPromosGuardTest.body(app("SusBootReceiver.java"), "public void onReceive (");
    assertTrue(boot.contains("SusConnectionService.startAfterBoot(context)"));
    assertTrue("in every mode", boot.contains("if (SusNotifier.isSignedIn(context)) SusFetchJob.catchUpOnce(context)"));
    assertFalse(boot.contains("SusConnectionService.start(context)"));
  }

  @Test
  public void theBootJobRunsOnceAsAStartAndSignOutCancelsIt () {
    String job = app("SusFetchJob.java");
    String once = UpstreamPromosGuardTest.body(job, "static void catchUpOnce (");
    assertTrue(once.contains("new JobInfo.Builder(BOOT_JOB_ID"));
    assertFalse("one-off", once.contains("setPeriodic"));
    assertTrue(once.contains("setRequiredNetworkType("));
    String run = UpstreamPromosGuardTest.body(job, "public boolean onStartJob (");
    assertTrue(run.contains("String kind = params.getJobId() == BOOT_JOB_ID ? \"start\" : \"fetch\";"));
    assertTrue(run.contains("new SusFunctions.PushWake(kind, 0, 0)"));
    assertTrue(run.contains("cancel(this, true)"));
    String cancel = UpstreamPromosGuardTest.body(job, "static void cancel (");
    assertTrue(cancel.contains("js.cancel(JOB_ID)") && cancel.contains("if (andBoot) js.cancel(BOOT_JOB_ID)"));
    String stop = UpstreamPromosGuardTest.body(app("PushTransport.java"), "public void stop (Context context) {\n      Context app");
    assertTrue("sign-out cancels both jobs", stop.contains("SusFetchJob.cancel(app, true)"));
  }
}

package me.jagajaga.suslik.core;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The server and the login are read as one ({@link SusEngine#signIn}, meetingsync's {@code Prefs.access}): two reads
 * one after the other can be of two sign-ins, and one request would then carry one account's server and another's login.
 */
public class SignInPairGuardTest {
  private static final Path APP = Paths.get("..", "app", "src", "main", "java");
  private static final Path MEETINGSYNC = Paths.get("..", "meetingsync", "core", "src", "main", "java");

  private static List<Path> sources () throws IOException {
    List<Path> out = new ArrayList<>();
    for (Path root : new Path[] {APP, MEETINGSYNC}) {
      try (Stream<Path> s = Files.walk(root)) {
        s.filter(p -> p.toString().endsWith(".kt") || p.toString().endsWith(".java")).forEach(out::add);
      }
    }
    return out;
  }

  @Test public void noFileReadsTheServerAndTheLoginSeparately () throws IOException {
    List<String> bad = new ArrayList<>();
    for (Path p : sources()) {
      String text = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
      if (text.contains("sessionServer()") && text.contains("sessionToken()")) bad.add(p.toString());
    }
    assertEquals("read SusEngine.signIn() once instead: " + bad, 0, bad.size());
  }

  @Test public void meetingsyncHasNoSeparateServerAndTokenGetters () throws IOException {
    String prefs = new String(Files.readAllBytes(MEETINGSYNC.resolve("me/jagajaga/meetingsync/Prefs.kt")), StandardCharsets.UTF_8);
    assertFalse(prefs.matches("(?s).*\\b(var|val) server\\b.*"));
    assertFalse(prefs.matches("(?s).*\\b(var|val) token\\b.*"));
    assertTrue(prefs.contains("val access: Access"));
    String host = new String(Files.readAllBytes(MEETINGSYNC.resolve("me/jagajaga/meetingsync/MeetingSyncHost.kt")), StandardCharsets.UTF_8);
    assertFalse(host.contains("fixedServer"));
    assertFalse(host.contains("fixedToken"));
  }

  @Test public void theMeetingsHostReadsTheSignInOnce () throws IOException {
    String host = new String(Files.readAllBytes(APP.resolve("me/jagajaga/suslik/meetings/SusMeetings.kt")), StandardCharsets.UTF_8);
    int from = host.indexOf("override val fixedAccess");
    assertTrue(from > 0);
    String body = host.substring(from, host.indexOf("override fun accountUnknown", from));
    assertEquals(1, count(body, "SusEngine.signIn()"));
    assertEquals(0, count(body, "sessionServer()") + count(body, "sessionToken()"));
  }

  @Test public void theWorkerReadsAccessOnceAndHoldsInsteadOfDroppingOnA401 () throws IOException {
    String w = new String(Files.readAllBytes(MEETINGSYNC.resolve("me/jagajaga/meetingsync/UploadWorker.kt")), StandardCharsets.UTF_8);
    String upload = w.substring(w.indexOf("private suspend fun upload()"), w.indexOf("catch (e: CancellationException)"));
    assertEquals(1, count(upload, "prefs.access"));
    String auth = w.substring(w.indexOf("catch (e: AuthException)"), w.indexOf("catch (e: RejectedException)"));
    assertTrue(auth.contains("UploadOwner.HELD_REFUSED"));
    assertFalse(auth.contains("Result.failure()"));
    assertTrue(w.contains("if (!willRetry && !held)"));
  }

  @Test public void theFolderScanAndTheRequeueKeepHeldRecordings () throws IOException {
    String m = new String(Files.readAllBytes(MEETINGSYNC.resolve("me/jagajaga/meetingsync/Monitor.kt")), StandardCharsets.UTF_8);
    String scan = m.substring(m.indexOf("fun scan("), m.indexOf("fun enqueueUpload("));
    assertTrue(scan.contains("UploadOwner.scanMayQueue(entry, access.owner)"));
    assertTrue(scan.contains("UploadOwner.keptBack(it.lastModified, switchedAt)"));
    assertTrue(scan.contains("UploadOwner.afterScan("));
    assertTrue(scan.contains("access.accounts && access.owner == null"));
    String requeue = m.substring(m.indexOf("fun requeueWaiting("));
    assertTrue(requeue.contains("if (!UploadOwner.mayRequeue(raw, owner, includeHeld)) continue"));
    assertTrue(requeue.contains("UploadOwner.held(raw).isEmpty() && infos.isNotEmpty()"));
    String enqueue = m.substring(m.indexOf("fun enqueueUpload("), m.indexOf("fun requeueWaiting("));
    assertTrue(enqueue.contains("prefs.setPending(uniqueName, e, seenKey, prefs.access)"));
  }

  private static int count (String text, String what) {
    int n = 0;
    for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + 1)) n++;
    return n;
  }
}

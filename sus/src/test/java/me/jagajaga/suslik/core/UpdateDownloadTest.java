package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.sun.net.httpserver.HttpServer;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

public class UpdateDownloadTest {
  // --- progress maths and text ---

  @Test
  public void percentAndFraction () {
    assertEquals(0, UpdateDownload.percent(0, 100));
    assertEquals(41, UpdateDownload.percent(41, 100));
    assertEquals(99, UpdateDownload.percent(999, 1000)); // never "100 %" before the last byte
    assertEquals(100, UpdateDownload.percent(1000, 1000));
    assertEquals(0, UpdateDownload.percent(10, 0)); // unknown total
    assertEquals(1f, UpdateDownload.fraction(2000, 1000), 0f);
    assertEquals(0.5f, UpdateDownload.fraction(500, 1000), 1e-6f);
  }

  @Test
  public void textInMegabytes () {
    long total = 30589228; // the published 0.29.1.46369
    assertEquals("29.2 MB", UpdateDownload.size(total, false));
    assertEquals("12.3 of 29.2 MB", UpdateDownload.progress((long) (12.3 * 1048576), total, false));
    assertEquals("12,3 из 29,2 МБ", UpdateDownload.progress((long) (12.3 * 1048576), total, true));
    assertEquals("0.0 of 29.2 MB", UpdateDownload.progress(-5, total, false));
    assertEquals("29.2 of 29.2 MB", UpdateDownload.progress(total + 10, total, false));
    assertEquals("512 KB", UpdateDownload.size(512 * 1024, false));
    assertEquals("1.2 MB/s", UpdateDownload.speed(1.2 * 1048576, false));
    assertEquals("640 KB/s", UpdateDownload.speed(640 * 1024, false));
  }

  @Test
  public void timeLeft () {
    assertEquals(-1, UpdateDownload.secondsLeft(10, 100, 0));
    assertEquals(9, UpdateDownload.secondsLeft(10, 100, 10));
    assertEquals(1, UpdateDownload.secondsLeft(99, 100, 10)); // rounded up: never "0 s left" while bytes remain
    assertEquals("15 s left", UpdateDownload.timeLeft(15, false));
    assertEquals("2 min left", UpdateDownload.timeLeft(100, false));
    assertEquals("осталось 2 мин", UpdateDownload.timeLeft(100, true));
  }

  @Test
  public void lineShowsSpeedOnlyOnceKnown () {
    long mb = 1048576;
    assertEquals("12.0 of 30.0 MB", UpdateDownload.line(12 * mb, 30 * mb, 0, false));
    assertEquals("12.0 of 30.0 MB · 1.5 MB/s · 12 s left", UpdateDownload.line(12 * mb, 30 * mb, 1.5 * mb, false));
    assertEquals("30.0 of 30.0 MB", UpdateDownload.line(30 * mb, 30 * mb, 1.5 * mb, false));
  }

  @Test
  public void speedIsAWindowNotAnAverage () {
    UpdateDownload.Speed s = new UpdateDownload.Speed();
    s.add(0, 0);
    assertEquals(0, s.bytesPerSecond(), 0);
    s.add(100, 1000);
    assertEquals(0, s.bytesPerSecond(), 0); // too short to tell
    for (int t = 1; t <= 10; t++) s.add(t * 1000L, t * 1000_000L); // 1 MB/s for 10 s
    assertEquals(1000_000, s.bytesPerSecond(), 1);
    s.add(11_000, 10_000_000); s.add(12_000, 10_000_000); s.add(13_000, 10_000_000); s.add(14_000, 10_000_000); // stalled
    assertEquals(0, s.bytesPerSecond(), 1);
  }

  // --- resume decisions ---

  @Test
  public void resumeOffset () {
    assertEquals(0, UpdateDownload.resumeOffset(0, 1000));
    assertEquals(400, UpdateDownload.resumeOffset(400, 1000));
    assertEquals(0, UpdateDownload.resumeOffset(1000, 1000)); // complete yet here: it failed the check
    assertEquals(0, UpdateDownload.resumeOffset(1200, 1000));
    assertEquals(400, UpdateDownload.resumeOffset(400, 0)); // size unknown
  }

  @Test
  public void acceptedOffset () {
    assertEquals(400, UpdateDownload.acceptedOffset(206, "bytes 400-999/1000", 400, 1000));
    assertEquals(0, UpdateDownload.acceptedOffset(200, null, 400, 1000)); // no ranges / file changed: start over
    assertEquals(-1, UpdateDownload.acceptedOffset(206, "bytes 0-999/1000", 400, 1000)); // not what we asked
    assertEquals(-1, UpdateDownload.acceptedOffset(206, "bytes 400-999/2000", 400, 1000)); // another file
    assertEquals(-1, UpdateDownload.acceptedOffset(206, null, 400, 1000));
    assertEquals(-1, UpdateDownload.acceptedOffset(416, "bytes */1000", 400, 1000));
    assertEquals(400, UpdateDownload.acceptedOffset(206, "bytes 400-999/*", 400, 1000));
  }

  @Test
  public void verify () {
    assertNull(UpdateDownload.verify(1000, "ab", 1000, "AB"));
    assertNull(UpdateDownload.verify(1000, "ab", 0, "")); // nothing published to check against
    assertEquals("size 999 instead of 1000", UpdateDownload.verify(999, "ab", 1000, "ab"));
    assertEquals("checksum mismatch", UpdateDownload.verify(1000, "ab", 1000, "cd"));
  }

  // --- the download, against a server like the gateway (ranges, ETag = "sha256", If-Range) ---

  private HttpServer server;
  private byte[] apk;
  private String sha;
  private boolean ranges = true;
  private final List<String> requests = new ArrayList<>();
  private File dir;

  @Before
  public void up () throws Exception {
    apk = new byte[700_000];
    new Random(7).nextBytes(apk);
    sha = UpdateDownload.hex(MessageDigest.getInstance("SHA-256").digest(apk));
    dir = Files.createTempDirectory("upd").toFile();
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/app/suslik.apk", ex -> {
      String range = ex.getRequestHeaders().getFirst("Range");
      String ifRange = ex.getRequestHeaders().getFirst("If-Range");
      requests.add(range + " " + ifRange);
      int start = 0;
      if (ranges && range != null && (ifRange == null || ifRange.equals("\"" + sha + "\""))) {
        start = Integer.parseInt(range.replaceAll("bytes=(\\d+)-", "$1"));
      }
      ex.getResponseHeaders().add("Accept-Ranges", "bytes");
      if (start > 0) {
        ex.getResponseHeaders().add("Content-Range", "bytes " + start + "-" + (apk.length - 1) + "/" + apk.length);
        ex.sendResponseHeaders(206, apk.length - start);
      } else {
        ex.sendResponseHeaders(200, apk.length);
      }
      try (OutputStream out = ex.getResponseBody()) {
        out.write(apk, start, apk.length - start);
      } catch (IOException ignored) { } // the client cut the connection
    });
    server.start();
  }

  @After
  public void down () {
    server.stop(0);
    File[] fs = dir.listFiles();
    if (fs != null) for (File f : fs) f.delete();
    dir.delete();
  }

  private String url () {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/app/suslik.apk";
  }

  private UpdateDownload.Options failAt (long bytes) {
    UpdateDownload.Options o = new UpdateDownload.Options();
    o.failAtBytes = bytes;
    return o;
  }

  @Test
  public void downloadsAndVerifies () throws Exception {
    File part = new File(dir, "a.part");
    List<Long> seen = new ArrayList<>();
    UpdateDownload.Report r = UpdateDownload.run(url(), part, apk.length, sha, (d, t, s) -> seen.add(d), null, null);
    assertEquals(0, r.resumedFrom);
    assertEquals(sha, r.sha256);
    assertTrue(java.util.Arrays.equals(apk, Files.readAllBytes(part.toPath())));
    assertEquals(apk.length, (long) seen.get(seen.size() - 1));
  }

  @Test
  public void afterACutRetryResumesWithARange () throws Exception {
    File part = new File(dir, "a.part");
    try {
      UpdateDownload.run(url(), part, apk.length, sha, null, null, failAt(300_000));
      fail("the cut should fail the first run");
    } catch (IOException expected) { }
    long kept = part.length();
    assertTrue("partial kept for the retry: " + kept, kept >= 300_000 && kept < apk.length);
    List<Long> first = new ArrayList<>();
    UpdateDownload.Report r = UpdateDownload.run(url(), part, apk.length, sha, (d, t, s) -> first.add(d), null, null);
    assertEquals(kept, r.resumedFrom);
    assertEquals(206, r.httpCode);
    assertEquals("bytes=" + kept + "- \"" + sha + "\"", requests.get(requests.size() - 1));
    assertEquals("progress continues where it stopped", kept, (long) first.get(0));
    assertTrue(java.util.Arrays.equals(apk, Files.readAllBytes(part.toPath())));
  }

  @Test
  public void serverWithoutRangesStartsOver () throws Exception {
    ranges = false;
    File part = new File(dir, "a.part");
    try {
      UpdateDownload.run(url(), part, apk.length, sha, null, null, failAt(300_000));
      fail();
    } catch (IOException expected) { }
    UpdateDownload.Report r = UpdateDownload.run(url(), part, apk.length, sha, null, null, null);
    assertEquals(200, r.httpCode);
    assertEquals(0, r.resumedFrom);
    assertTrue(java.util.Arrays.equals(apk, Files.readAllBytes(part.toPath())));
  }

  @Test
  public void aNewReleaseIsNotGluedOntoAnOldPartial () throws Exception {
    File part = new File(dir, "a.part");
    Files.write(part.toPath(), java.util.Arrays.copyOf(apk, 1000));
    String oldSha = "00".repeat(32);
    // The client resumes believing in another release: If-Range does not match, the server sends it whole.
    try {
      UpdateDownload.run(url(), part, apk.length, oldSha, null, null, null);
      fail("the old checksum cannot match");
    } catch (IOException e) {
      assertEquals("checksum mismatch", e.getMessage());
    }
    assertEquals("bytes=1000- \"" + oldSha + "\"", requests.get(requests.size() - 1));
    assertFalse("a file that failed the check is deleted", part.exists());
  }

  @Test
  public void wrongBytesAreCaughtByTheHash () throws Exception {
    File part = new File(dir, "a.part");
    byte[] junk = java.util.Arrays.copyOf(apk, 300_000);
    junk[5] ^= 1; // a corrupted prefix resumes fine but cannot pass the check
    Files.write(part.toPath(), junk);
    try {
      UpdateDownload.run(url(), part, apk.length, sha, null, null, null);
      fail();
    } catch (IOException e) {
      assertEquals("checksum mismatch", e.getMessage());
    }
    assertFalse(part.exists());
    UpdateDownload.run(url(), part, apk.length, sha, null, null, null); // the retry then starts clean
    assertTrue(java.util.Arrays.equals(apk, Files.readAllBytes(part.toPath())));
  }

  @Test
  public void sizeIsCheckedEvenWithoutAHash () throws Exception {
    File part = new File(dir, "a.part");
    try {
      UpdateDownload.run(url(), part, apk.length + 1, "", null, null, null);
      fail();
    } catch (IOException e) {
      assertEquals("size " + apk.length + " instead of " + (apk.length + 1), e.getMessage());
    }
  }

  @Test
  public void cancelDeletesThePartial () throws Exception {
    File part = new File(dir, "a.part");
    AtomicBoolean cancel = new AtomicBoolean();
    try {
      UpdateDownload.run(url(), part, apk.length, sha, (d, t, s) -> { if (d > 0) cancel.set(true); }, cancel, null);
      fail();
    } catch (UpdateDownload.Cancelled expected) { }
    assertFalse(part.exists());
  }
}

package me.jagajaga.suslik.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;

/**
 * A voice sample is fetched with the app's own client and sign-in into a file that the player and the waveform read
 * (Android's media player never streams it), and a failure says why in words. Run from sus/, as CI does.
 */
public class SampleFilesTest {
  private final byte[] audio = new byte[4096];
  private final AtomicInteger hits = new AtomicInteger();
  private final List<String> auths = Collections.synchronizedList(new ArrayList<>());
  private final HttpServer server;
  private final String base;
  private final File dir;
  private final OkHttpClient http = new OkHttpClient();
  private final Map<String, String> auth = Map.of("Authorization", "Bearer t0k");

  public SampleFilesTest() throws IOException {
    for (int i = 0; i < audio.length; i++) audio[i] = (byte) (i * 7);
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/ok", x -> { hits.incrementAndGet(); auths.add(x.getRequestHeaders().getFirst("Authorization")); send(x, 200, "audio/ogg", audio); });
    server.createContext("/slow", x -> {
      hits.incrementAndGet();
      try { Thread.sleep(300); } catch (InterruptedException ignored) { }
      send(x, 200, "audio/mp4", audio);
    });
    server.createContext("/none", x -> send(x, 404, "application/json", "{\"detail\":\"no clips for this voice\"}".getBytes(StandardCharsets.UTF_8)));
    server.createContext("/refused", x -> send(x, 401, "application/json", "{\"error\":\"Not signed in\"}".getBytes(StandardCharsets.UTF_8)));
    server.createContext("/broken", x -> send(x, 500, "text/plain", "oops".getBytes(StandardCharsets.UTF_8)));
    server.createContext("/html", x -> send(x, 200, "text/html; charset=utf-8", "<html>sign in</html>".getBytes(StandardCharsets.UTF_8)));
    server.createContext("/empty", x -> send(x, 200, "audio/ogg", new byte[0]));
    server.start();
    base = "http://127.0.0.1:" + server.getAddress().getPort();
    dir = Files.createTempDirectory("samples").toFile();
  }

  private static void send(HttpExchange x, int code, String type, byte[] body) throws IOException {
    x.getResponseHeaders().add("Content-Type", type);
    x.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
    try (OutputStream o = x.getResponseBody()) { o.write(body); }
  }

  @After public void stop() {
    server.stop(0);
    for (File f : dir.listFiles()) f.delete();
    dir.delete();
  }

  private SampleFiles.Got fetch(String path) {
    return SampleFiles.fetch(http, base + path, auth, new File(dir, "s.audio"));
  }

  @Test public void theFileHoldsWhatTheServerSentWithTheSignIn() throws IOException {
    SampleFiles.Got got = fetch("/ok");
    assertTrue(got.toString(), got.ok());
    assertArrayEquals(audio, Files.readAllBytes(got.file.toPath()));
    assertEquals(List.of("Bearer t0k"), auths);
    assertFalse("no partial file left", new File(dir, "s.audio.part").exists());
  }

  @Test public void everyFailureSaysWhy() throws IOException {
    assertEquals("the server says: no clips for this voice (404)", fetch("/none").reason);
    assertEquals("the server refused this sign-in (401)", fetch("/refused").reason);
    assertEquals("the server failed to make it (500)", fetch("/broken").reason);
    assertEquals("the server sent text/html, not audio", fetch("/html").reason);
    assertEquals("the server sent no audio", fetch("/empty").reason);
    int port;
    try (java.net.ServerSocket gone = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) { port = gone.getLocalPort(); }
    SampleFiles.Got r = SampleFiles.fetch(http, "http://127.0.0.1:" + port + "/x", auth, new File(dir, "d.audio"));
    assertTrue(r.toString(), !r.ok() && r.reason.startsWith("can't reach the server"));
    assertFalse("a failure leaves no file", new File(dir, "s.audio").exists());
    assertEquals("Can't play the sample: the server sent no audio", SampleFiles.message("the server sent no audio"));
  }

  @Test public void thePlayersErrorsInWords() {
    assertEquals("this phone can't play this kind of audio", SampleFiles.playerReason(1, -1010));
    assertEquals("the audio file is damaged", SampleFiles.playerReason(1, -1007));
    assertEquals("the phone's media service stopped", SampleFiles.playerReason(100, 0));
    assertEquals("the phone's player failed (1, -38)", SampleFiles.playerReason(1, -38));
  }

  @Test public void theWaveformAndThePlayerShareOneRequest() throws Exception {
    String url = base + "/slow?t=" + System.nanoTime();
    CountDownLatch both = new CountDownLatch(2);
    List<SampleFiles.Got> got = Collections.synchronizedList(new ArrayList<>());
    for (int i = 0; i < 2; i++) SampleFiles.get(dir, url, auth, Runnable::run, g -> { got.add(g); both.countDown(); }, http, System::currentTimeMillis);
    assertTrue(both.await(10, TimeUnit.SECONDS));
    assertEquals(1, hits.get());
    for (SampleFiles.Got g : got) assertArrayEquals(audio, Files.readAllBytes(g.file.toPath()));
    // a tap a little later uses the same file; one after FRESH_MS asks the server again
    CountDownLatch again = new CountDownLatch(1);
    SampleFiles.get(dir, url, auth, Runnable::run, g -> again.countDown(), http, System::currentTimeMillis);
    assertTrue(again.await(5, TimeUnit.SECONDS));
    assertEquals(1, hits.get());
    CountDownLatch later = new CountDownLatch(1);
    SampleFiles.get(dir, url, auth, Runnable::run, g -> later.countDown(), http, () -> System.currentTimeMillis() + SampleFiles.FRESH_MS + 1);
    assertTrue(later.await(5, TimeUnit.SECONDS));
    assertEquals(2, hits.get());
  }

  /** The views that play samples hand the platform a fetched file, never a URL; and a failure reaches the user. */
  @Test public void samplesAreNeverStreamedByThePlatform() throws IOException {
    String people = "../app/src/main/java/me/jagajaga/suslik/people/";
    for (String f : List.of("VoiceSampleView.kt", "VoiceLevels.kt")) {
      String src = new String(Files.readAllBytes(Paths.get(people + f)), StandardCharsets.UTF_8);
      Matcher m = Pattern.compile("setDataSource\\(([^)]*)\\)").matcher(src);
      int n = 0;
      while (m.find()) {
        n++;
        assertEquals(f + ": " + m.group(), "file.path", m.group(1).trim());
      }
      assertTrue(f + " plays or reads a sample", n > 0);
    }
    String view = new String(Files.readAllBytes(Paths.get(people + "VoiceSampleView.kt")), StandardCharsets.UTF_8);
    assertTrue("the fetch goes through SampleFiles", view.contains("SampleFiles.get("));
    assertTrue("the reason is shown", view.contains("UI.showToast(SampleFiles.message(reason)"));
    assertTrue("a fetch failure is shown", view.contains("else fail(got.reason)"));
    assertTrue("a player error is shown", view.contains("fail(SampleFiles.playerReason(what, extra))"));
  }

  /**
   * The cause of "Can't play the sample" (seen on the emulator): the view drew its progress from the player's
   * position and duration while the player was still preparing, MediaPlayer answered with error -38 and the sample
   * stopped before it started. Every read of them, and every pause()/start(), waits for the prepared listener.
   */
  @Test public void thePlayerIsAskedNothingBeforeItIsPrepared() throws IOException {
    String view = new String(Files.readAllBytes(Paths.get("../app/src/main/java/me/jagajaga/suslik/people/VoiceSampleView.kt")), StandardCharsets.UTF_8);
    List<String> lines = List.of(view.split("\n"));
    int checked = 0;
    for (String l : lines) {
      if (l.matches(".*\\b(p|it|player)\\??\\.(duration\\b|currentPosition\\b|pause\\(\\)).*") || l.matches(".*\\bp\\.start\\(\\).*")) {
        checked++;
        assertTrue("only once prepared: " + l.trim(), l.contains("prepared"));
      }
    }
    assertTrue("the progress and the toggle were found", checked >= 2);
    assertTrue("prepared is set when the player is ready", Pattern.compile("setOnPreparedListener \\{\\s*prepared = true").matcher(view).find());
  }
}

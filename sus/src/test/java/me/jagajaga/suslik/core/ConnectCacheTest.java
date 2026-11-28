/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.sun.net.httpserver.HttpServer;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The phone's copy of Connections (files/sus-cache/&lt;account&gt;/ and the suslik_connect prefs) keeps no sign-in:
 * no login link, QR rows, device-link token or OAuth state, and his own servers by host only, never their path. The
 * raw answer older versions saved is dropped once; the response cache refuses every /api/v1/connect path and any
 * answer the server marks Cache-Control: no-store. All values here are invented.
 */
public class ConnectCacheTest {
  private static final String[] PLANTED = {
    "tg://login?token=INVENTED-LOGIN-LINK", "QR-ROW-MARKER-ONE", "QR-ROW-MARKER-TWO", "INVENTED-OAUTH-STATE",
    "INVENTED-DEVICE-LINK-TOKEN", "secret-path-marker", "EXT-QR-ROW-MARKER", "INVENTED-BUSY-WORDS"
  };

  /** A GET /api/v1/connect answer in the middle of two sign-ins, with every secret-bearing field the server may send. */
  private static JSONObject answer () {
    return new JSONObject("{"
      + "\"connections\":["
      + "{\"id\":\"telegram\",\"state\":\"waiting\",\"login\":{\"state\":\"qr\",\"url\":\"tg://login?token=INVENTED-LOGIN-LINK\","
      + "\"qr\":{\"rows\":[\"QR-ROW-MARKER-ONE\",\"QR-ROW-MARKER-TWO\"]}}},"
      + "{\"id\":\"google\",\"state\":\"connected\",\"login\":null}],"
      + "\"busy\":{\"id\":\"telegram\",\"message\":\"INVENTED-BUSY-WORDS\"},"
      + "\"extensions\":["
      + "{\"id\":\"ext-one\",\"state\":\"waiting\",\"signin\":{\"kind\":\"oauth\",\"login\":{\"url\":"
      + "\"https://auth.example.test/authorize?client_id=app&state=INVENTED-OAUTH-STATE\"}}},"
      + "{\"id\":\"ext-two\",\"state\":\"waiting\",\"signin\":{\"kind\":\"device\",\"login\":{\"link\":"
      + "\"https://link.example.test/d/INVENTED-DEVICE-LINK-TOKEN\",\"qr\":{\"rows\":[\"EXT-QR-ROW-MARKER\"]}}}},"
      + "{\"id\":\"ext-three\",\"state\":\"off\"},"
      + "\"not an object\"],"
      + "\"more\":{\"connectors\":[{\"id\":\"slack\",\"title\":\"Slack\",\"state\":\"connected\"}],"
      + "\"custom\":["
      + "{\"id\":\"my-one\",\"name\":\"Mine\",\"url\":\"https://mcp.example.test/secret-path-marker/mcp\",\"host\":\"mcp.example.test\",\"state\":\"connected\"},"
      + "{\"id\":\"my-two\",\"name\":\"\",\"url\":\"https://other.example.test/secret-path-marker\",\"state\":\"connected\"}],"
      + "\"customAvailable\":true}}");
  }

  private static void noneOf (String where, String text) {
    for (String m : PLANTED) assertFalse(where + " holds " + m, text.contains(m));
    assertFalse(where + " holds a login", text.contains("\"login\":{"));
    assertFalse(where + " holds a QR code", text.contains("\"qr\""));
    assertFalse(where + " holds a device link", text.contains("\"link\""));
    assertFalse(where + " holds an OAuth state", text.contains("state="));
  }

  @Test public void theKeptCopyHoldsNoSignIn () {
    String raw = answer().toString();
    for (String m : PLANTED) assertTrue("the live answer has " + m, raw.contains(m));
    String kept = Connect.cacheable(answer());
    assertNotNull(kept);
    noneOf("the kept copy", kept);
    JSONObject k = new JSONObject(kept);
    assertEquals("every extension is still there", 4, k.getJSONArray("extensions").length());
    assertEquals("oauth", k.getJSONArray("extensions").getJSONObject(0).getJSONObject("signin").getString("kind"));
    Connect.Overview o = Connect.cached(kept, 1_769_999_000_000L);
    assertTrue(o.isCached());
    assertNull(o.get("telegram").login);
    assertNull(o.busyId);
    assertEquals("connected", o.get("google").state);
    assertEquals(2, o.more.custom.size());
    assertEquals("mcp.example.test", o.more.custom("my-one").host);
    assertEquals("the host stays when the server sent only the url", "other.example.test", o.more.custom("my-two").host);
    assertEquals("", o.more.custom("my-one").url);
    assertNull(Connect.cacheable(new JSONObject("{\"error\":\"x\"}")));
  }

  @Test public void noCacheFileEverHoldsASignInAndTheRawCopyIsDropped () throws IOException {
    File root = Files.createTempDirectory("sus-cache").toFile();
    try {
      for (String account : new String[] {"a1b2c3d4e5f60718", "demo"}) {
        File d = new File(root, account);
        assertTrue(d.mkdirs());
        // what older versions saved: the raw answer under the request path, with its ETag
        Files.write(new File(d, Freshness.cacheFileName(Connect.BASE)).toPath(), answer().toString().getBytes(StandardCharsets.UTF_8));
        Files.write(new File(d, Freshness.cacheFileName(Connect.BASE) + ".etag").toPath(), "W/\"e1\"".getBytes(StandardCharsets.UTF_8));
        Files.write(new File(d, Freshness.cacheFileName(Connect.BASE) + ".tmp").toPath(), answer().toString().getBytes(StandardCharsets.UTF_8));
        // what this version saves, and another page's entry that stays
        Files.write(new File(d, Freshness.cacheFileName(Connect.PHONE_COPY)).toPath(), Connect.cacheable(answer()).getBytes(StandardCharsets.UTF_8));
        Files.write(new File(d, Freshness.cacheFileName("/api/v1/inbox")).toPath(), "{}".getBytes(StandardCharsets.UTF_8));
      }
      assertEquals("the name older versions gave the raw copy (SusCache.fileName: readable part, 10 hex of its SHA-256)",
        "_api_v1_connect-94b7495766.json", Freshness.cacheFileName(Connect.BASE));
      assertFalse("the copy has its own file", Freshness.cacheFileName(Connect.PHONE_COPY).equals(Freshness.cacheFileName(Connect.BASE)));
      assertEquals(6, Freshness.forget(root, Connect.BASE));
      List<File> left = new ArrayList<>();
      try (Stream<Path> s = Files.walk(root.toPath())) {
        s.filter(Files::isRegularFile).forEach(p -> left.add(p.toFile()));
      }
      assertEquals("the copy and the inbox, per account", 4, left.size());
      for (File f : left) {
        assertFalse("the raw copy is gone: " + f, f.getName().startsWith(Freshness.cacheFileName(Connect.BASE)));
        noneOf(f.getName(), new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
      }
      assertEquals("nothing left to drop", 0, Freshness.forget(root, Connect.BASE));
      assertEquals("no folder yet", 0, Freshness.forget(new File(root, "missing"), Connect.BASE));
    } finally {
      try (Stream<Path> s = Files.walk(root.toPath())) {
        s.sorted((a, b) -> b.compareTo(a)).forEach(p -> p.toFile().delete());
      }
    }
  }

  @Test public void theResponseCacheRefusesConnectAndNoStore () {
    for (String p : new String[] {"/api/v1/connect", "/api/v1/connect?fresh=1", "/api/v1/connect/ext/ext-one", "/api/v1/connect/ext/ext-one/signin",
      "/api/v1/connect/more/slack", "/API/V1/CONNECT/EXT/x"}) {
      assertFalse(p, Freshness.keepable(p));
      assertFalse(p, Freshness.keepable(p, null));
    }
    assertTrue(Freshness.keepable("/api/v1/inbox", null));
    assertTrue(Freshness.keepable("/api/v1/inbox", "private, max-age=0"));
    assertTrue("no-store only as a directive", Freshness.keepable("/api/v1/inbox", "x-no-store-hint=1"));
    for (String cc : new String[] {"no-store", "No-Store", "private, no-store", "no-cache,no-store, must-revalidate"}) {
      assertFalse(cc, Freshness.keepable("/api/v1/inbox", cc));
    }
  }

  @Test public void theGatewaysConditionalGetCarriesCacheControl () throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", ex -> {
      byte[] out = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
      if (ex.getRequestURI().getPath().endsWith("/secretish")) ex.getResponseHeaders().add("Cache-Control", "no-store");
      ex.getResponseHeaders().add("Content-Type", "application/json");
      ex.sendResponseHeaders(200, out.length);
      try (OutputStream o = ex.getResponseBody()) {
        o.write(out);
      }
    });
    server.start();
    GatewayBackend b = new GatewayBackend("http://127.0.0.1:" + server.getAddress().getPort(), "t");
    try {
      BlockingQueue<SusBackend.Conditional> got = new ArrayBlockingQueue<>(2);
      b.get("/api/v1/secretish", null, (c, e) -> got.add(c));
      SusBackend.Conditional c = got.poll(10, TimeUnit.SECONDS);
      assertNotNull(c);
      assertEquals("no-store", c.cacheControl);
      assertFalse(Freshness.keepable("/api/v1/secretish", c.cacheControl));
      b.get("/api/v1/inbox", null, (x, e) -> got.add(x));
      c = got.poll(10, TimeUnit.SECONDS);
      assertNotNull(c);
      assertNull(c.cacheControl);
      assertTrue(Freshness.keepable("/api/v1/inbox", c.cacheControl));
    } finally {
      b.close();
      server.stop(0);
    }
  }

  // ---------------------------------------------------------------- the app's wiring, read from the sources (run from sus/)

  private static String read (String path) throws IOException {
    Path p = Paths.get("../app/src/main/java/me/jagajaga/suslik/" + path);
    assertTrue("run from sus/: " + p.toAbsolutePath(), Files.isRegularFile(p));
    return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
  }

  @Test public void theAppWritesOnlyTheKeptCopy () throws IOException {
    List<Path> connect;
    try (Stream<Path> s = Files.list(Paths.get("../app/src/main/java/me/jagajaga/suslik/connect"))) {
      connect = s.filter(p -> p.toString().endsWith(".kt")).sorted().collect(Collectors.toList());
    }
    assertFalse(connect.isEmpty());
    Pattern write = Pattern.compile("SusCache\\.write\\(([^\\n]*)");
    Pattern pref = Pattern.compile("putString\\(\"(?:cache|copy):[^\\n]*");
    int writes = 0, prefs = 0;
    for (Path p : connect) {
      String src = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
      Matcher m = write.matcher(src);
      while (m.find()) {
        writes++;
        assertTrue(p.getFileName() + " saves under the copy's own key: " + m.group(), m.group(1).startsWith("Connect.PHONE_COPY, "));
        assertTrue(p.getFileName() + " saves only the kept copy: " + m.group(), m.group(1).contains("kept"));
      }
      Matcher q = pref.matcher(src);
      while (q.find()) {
        prefs++;
        assertTrue(p.getFileName() + " keeps only the kept copy in prefs: " + q.group(), q.group().contains("kept"));
      }
    }
    assertEquals("one disk copy", 1, writes);
    assertEquals("one prefs copy", 1, prefs);
    String sus = read("connect/SusConnect.kt");
    assertTrue("the kept copy is Connect.cacheable's", sus.contains("val kept = Connect.cacheable(r.json())"));
    assertTrue("the copy is read from its own key", sus.contains("SusCache.read(Connect.PHONE_COPY)"));
    assertFalse("never the raw answer's key", sus.contains("SusCache.read(Connect.BASE)"));
    assertTrue("the raw copy and the old prefs copy are dropped once", sus.contains("SusCache.dropOnce(RAW_COPY_DROPPED, Connect.BASE)"));
    assertTrue(sus.contains("startsWith(\"cache:\") || it.startsWith(\"cacheAt:\")"));
  }

  @Test public void theResponseCacheHonoursNoStore () throws IOException {
    String get = read("cache/SusGet.kt");
    assertTrue("a no-store answer is not saved, and its old copy goes",
      get.contains("if (Freshness.keepable(path, cacheControl)) SusCache.write(path, body, etag) else SusCache.forget(path)"));
    assertFalse("no other write", get.replace("if (Freshness.keepable(path, cacheControl)) SusCache.write(path, body, etag)", "").contains("SusCache.write("));
    String cache = read("cache/SusCache.kt");
    assertTrue("one naming for the files, the engine's", cache.contains("fun fileName(key: String): String = Freshness.cacheFileName(key)"));
    assertTrue(cache.contains("Freshness.forget(root, key)"));
    String engine = new String(Files.readAllBytes(Paths.get("src/main/java/me/jagajaga/suslik/core/SusEngine.java")), StandardCharsets.UTF_8);
    assertTrue("the engine hands Cache-Control to the app", engine.contains(".put(\"cacheControl\", answer.cacheControl != null ? answer.cacheControl : org.json.JSONObject.NULL)"));
  }
}

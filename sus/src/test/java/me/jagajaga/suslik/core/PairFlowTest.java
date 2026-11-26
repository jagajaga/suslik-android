package me.jagajaga.suslik.core;

import com.sun.net.httpserver.HttpServer;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Pairing with a setup code, over a real Client against a local HTTP server. */
public class PairFlowTest {
  private static final String CODE = "AB2C3D4E";

  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(10_000);
  private final List<TdApi.Object> seen = new ArrayList<>();
  private HttpServer server;
  private String url;
  private volatile int status = 200;
  private volatile String body = "";
  private volatile String retryAfter;
  private final List<String> methods = new ArrayList<>();
  private final List<String> paths = new ArrayList<>();
  private final List<String> auths = new ArrayList<>();
  private final List<String> bodies = new ArrayList<>();

  @After
  public void reset () {
    if (server != null) server.stop(0);
    server = null;
    SusEngine.setBackendFactory((serverUrl, token) -> {
      if (FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())) return new FakeBackend();
      return new GatewayBackend(serverUrl, token);
    });
  }

  private void startServer () throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", ex -> {
      synchronized (methods) {
        methods.add(ex.getRequestMethod());
        paths.add(ex.getRequestURI().getPath());
        auths.add(ex.getRequestHeaders().getFirst("Authorization"));
        bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      }
      byte[] out = body.getBytes(StandardCharsets.UTF_8);
      ex.getResponseHeaders().add("Content-Type", "application/json");
      if (retryAfter != null) ex.getResponseHeaders().add("Retry-After", retryAfter);
      ex.sendResponseHeaders(status, out.length);
      try (OutputStream o = ex.getResponseBody()) { o.write(out); }
    });
    server.start();
    url = "http://127.0.0.1:" + server.getAddress().getPort();
  }

  private void answer (int status, String body) {
    this.status = status;
    this.body = body;
  }

  private String ok (String serverUrl) {
    return "{\"token\":\"dev-tok-1\",\"server_url\":\"" + serverUrl + "\",\"owner\":{\"name\":\"Ada\"},\"bot\":{\"name\":\"Sus\"}}";
  }

  private int requests () {
    synchronized (methods) { return methods.size(); }
  }

  private Client newClient () {
    return Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
  }

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  private void await (Predicate<TdApi.AuthorizationState> match) throws InterruptedException {
    for (TdApi.Object o : seen) {
      if (o instanceof TdApi.UpdateAuthorizationState && match.test(((TdApi.UpdateAuthorizationState) o).authorizationState)) return;
    }
    long deadline = System.currentTimeMillis() + 10_000;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(100, TimeUnit.MILLISECONDS);
      if (o == null) continue;
      seen.add(o);
      if (o instanceof TdApi.UpdateAuthorizationState && match.test(((TdApi.UpdateAuthorizationState) o).authorizationState)) return;
    }
    fail("timed out waiting for the authorization state");
  }

  /** A client past setTdlibParameters, waiting for a sign-in. */
  private Client signedOutClient (File dir) throws Exception {
    Client client = newClient();
    await(s -> s instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    assertTrue(call(client, p) instanceof TdApi.Ok);
    await(s -> s instanceof TdApi.AuthorizationStateWaitPhoneNumber);
    return client;
  }

  private TdApi.Error failure (Client client, String serverUrl) throws Exception {
    TdApi.Object r = call(client, new SusFunctions.Pair(serverUrl, CODE, "Pixel 9"));
    assertTrue(String.valueOf(r), r instanceof TdApi.Error);
    return (TdApi.Error) r;
  }

  private void assertStillSignedOut (File dir) throws InterruptedException {
    assertNull(new SessionStore(dir).load());
    // every update so far, not only those an await() happened to read
    for (TdApi.Object u; (u = updates.poll(200, TimeUnit.MILLISECONDS)) != null; ) seen.add(u);
    for (TdApi.Object o : seen) {
      if (o instanceof TdApi.UpdateAuthorizationState) {
        assertFalse(((TdApi.UpdateAuthorizationState) o).authorizationState instanceof TdApi.AuthorizationStateReady);
      }
    }
  }

  @Test public void pairSignsInAndStoresTheTokenLikeLogin () throws Exception {
    startServer();
    answer(200, ok(url));
    File dir = Files.createTempDirectory("sus").toFile();
    Client client = signedOutClient(dir);
    assertTrue(call(client, new SusFunctions.Pair(url, CODE, "Pixel 9")) instanceof TdApi.Ok);
    await(s -> s instanceof TdApi.AuthorizationStateReady);

    // One pairing request; once ready the engine may already be asking for the chats (not counted here).
    synchronized (methods) { assertEquals(1, java.util.Collections.frequency(paths, "/api/v1/pair")); }
    assertEquals("POST", methods.get(0));
    assertEquals("/api/v1/pair", paths.get(0));
    assertNull(auths.get(0));
    JSONObject sent = new JSONObject(bodies.get(0));
    assertEquals(CODE, sent.getString("code"));
    assertEquals("Pixel 9", sent.getString("device_name"));
    assertEquals("android", sent.getString("platform"));
    String id = SusPair.deviceId(dir);
    assertEquals(id, sent.getString("device_id"));
    assertEquals(id, SusPair.deviceId(dir));
    assertFalse(id.isEmpty());

    SusModel.Session s = new SessionStore(dir).load();
    assertNotNull(s);
    assertEquals("dev-tok-1", s.token);
    assertEquals(url, s.serverUrl);
    assertEquals("Ada", s.ownerName);
    assertEquals("Sus", s.botName);

    call(client, new TdApi.Close());
    await(s2 -> s2 instanceof TdApi.AuthorizationStateClosed);
    seen.clear();
    updates.clear();
    Client again = newClient();
    await(st -> st instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(again, p);
    await(st -> st instanceof TdApi.AuthorizationStateReady);
  }

  @Test public void wrongCodeIsInvalid () throws Exception {
    startServer();
    answer(401, "{\"code\":\"pair_invalid\"}");
    File dir = Files.createTempDirectory("sus").toFile();
    Client client = signedOutClient(dir);
    TdApi.Error e = failure(client, url);
    assertEquals(401, e.code);
    assertEquals(SusPair.Failure.INVALID, SusPair.failureOf(e));
    assertStillSignedOut(dir);
  }

  @Test public void rateLimitedUsesRetryAfter () throws Exception {
    startServer();
    answer(429, "{\"code\":\"pair_rate_limited\"}");
    retryAfter = "120";
    Client client = signedOutClient(Files.createTempDirectory("sus").toFile());
    TdApi.Error e = failure(client, url);
    assertEquals(429, e.code);
    assertEquals(SusPair.Failure.RATE_LIMITED, SusPair.failureOf(e));
    assertEquals(120, SusPair.retryAfterOf(e));
  }

  @Test public void rateLimitedWithoutHeaderSaysTenMinutes () throws Exception {
    startServer();
    answer(429, "{\"code\":\"pair_rate_limited\"}");
    Client client = signedOutClient(Files.createTempDirectory("sus").toFile());
    TdApi.Error e = failure(client, url);
    assertEquals(SusPair.Failure.RATE_LIMITED, SusPair.failureOf(e));
    assertEquals(600, SusPair.retryAfterOf(e));
  }

  @Test public void rateLimitedWithAnHttpDateWaitsUntilThen () throws Exception {
    startServer();
    answer(429, "{\"code\":\"pair_rate_limited\"}");
    retryAfter = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
      java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).plusSeconds(180));
    Client client = signedOutClient(Files.createTempDirectory("sus").toFile());
    TdApi.Error e = failure(client, url);
    assertEquals(SusPair.Failure.RATE_LIMITED, SusPair.failureOf(e));
    long wait = SusPair.retryAfterOf(e);
    assertTrue("waits about 3 minutes, not 10: " + wait, wait >= 170 && wait <= 181);
  }

  @Test public void retryAfterReadsSecondsAndDates () {
    long now = java.time.ZonedDateTime.parse("Tue, 24 Nov 2026 10:00:00 GMT", java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
      .toInstant().toEpochMilli();
    assertEquals(120, SusPair.retryAfterSeconds("120", now));
    assertEquals(120, SusPair.retryAfterSeconds(" 120 ", now));
    assertEquals(300, SusPair.retryAfterSeconds("Tue, 24 Nov 2026 10:05:00 GMT", now));
    assertEquals(1, SusPair.retryAfterSeconds("Tue, 24 Nov 2026 09:00:00 GMT", now));
    assertEquals(0, SusPair.retryAfterSeconds("soon", now));
    assertEquals(0, SusPair.retryAfterSeconds("", now));
    assertEquals(0, SusPair.retryAfterSeconds(null, now));
  }

  @Test public void deviceIdStaysTheSameWhenItCannotBeSaved () throws Exception {
    // a file where the directory should be: nothing can be written under it
    File notADir = Files.createTempFile("sus", "file").toFile();
    String first = SusPair.deviceId(notADir);
    assertFalse(first.isEmpty());
    assertEquals(first, SusPair.deviceId(notADir));
  }

  @Test public void unreachableServerIsOffline () throws Exception {
    int closed;
    try (ServerSocket s = new ServerSocket(0)) { closed = s.getLocalPort(); }
    Client client = signedOutClient(Files.createTempDirectory("sus").toFile());
    TdApi.Error e = failure(client, "http://127.0.0.1:" + closed);
    assertEquals(0, e.code);
    assertEquals(SusPair.Failure.OFFLINE, SusPair.failureOf(e));
  }

  @Test public void badResponseIsServerError () throws Exception {
    startServer();
    answer(200, "{}");
    File dir = Files.createTempDirectory("sus").toFile();
    Client client = signedOutClient(dir);
    TdApi.Error e = failure(client, url);
    assertEquals(SusPair.Failure.SERVER, SusPair.failureOf(e));
    assertStillSignedOut(dir);
  }

  @Test public void oldServerIsUnsupported () throws Exception {
    startServer();
    answer(404, "");
    Client client = signedOutClient(Files.createTempDirectory("sus").toFile());
    TdApi.Error e = failure(client, url);
    assertEquals(404, e.code);
    assertEquals(SusPair.Failure.UNSUPPORTED, SusPair.failureOf(e));
  }

  @Test public void signedInAppIsNotSwitched () throws Exception {
    startServer();
    answer(200, ok(url));
    File dir = Files.createTempDirectory("sus").toFile();
    Client client = signedOutClient(dir);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "t")) instanceof TdApi.Ok);
    await(s -> s instanceof TdApi.AuthorizationStateReady);
    TdApi.Error e = failure(client, url);
    assertEquals(400, e.code);
    assertEquals(SusPair.Failure.SIGNED_IN, SusPair.failureOf(e));
    assertEquals(0, requests());
    assertEquals("demo", new SessionStore(dir).load().serverUrl);
  }

  @Test public void otherServerUrlIsOnlyLogged () throws Exception {
    startServer();
    answer(200, ok("https://other.example.com"));
    File dir = Files.createTempDirectory("sus").toFile();
    Client client = signedOutClient(dir);
    assertTrue(call(client, new SusFunctions.Pair(url, CODE, "Pixel 9")) instanceof TdApi.Ok);
    await(s -> s instanceof TdApi.AuthorizationStateReady);
    assertEquals(url, new SessionStore(dir).load().serverUrl);
  }

  /**
   * R14: a setup link that cold-starts a signed-in app asks GetServerUrl for the toast ("already signed in to %s"),
   * often before Telegram X has sent setTdlibParameters. It must name the stored session's server, never "".
   */
  @Test public void serverUrlAskedBeforeTheSessionLoadsNamesTheStoredServer () throws Exception {
    File dir = Files.createTempDirectory("sus").toFile();
    SusModel.Session stored = new SusModel.Session();
    stored.serverUrl = FakeBackend.DEMO_URL;
    stored.token = "demo-token";
    stored.ownerName = "Me";
    stored.botName = "";
    new SessionStore(dir).save(stored);

    Client client = newClient();
    await(s -> s instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    BlockingQueue<TdApi.Object> early = new ArrayBlockingQueue<>(1);
    client.send(new SusFunctions.GetServerUrl(), early::add);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    assertTrue(call(client, p) instanceof TdApi.Ok);
    TdApi.Object r = early.poll(10, TimeUnit.SECONDS);
    assertTrue(String.valueOf(r), r instanceof TdApi.Text);
    assertEquals(FakeBackend.DEMO_URL, ((TdApi.Text) r).text);
    call(client, new TdApi.Close());
  }

  @Test public void serverUrlAskedBeforeParametersOfASignedOutAppIsEmpty () throws Exception {
    Client client = newClient();
    await(s -> s instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    BlockingQueue<TdApi.Object> early = new ArrayBlockingQueue<>(1);
    client.send(new SusFunctions.GetServerUrl(), early::add);
    File dir = Files.createTempDirectory("sus").toFile();
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    assertTrue(call(client, p) instanceof TdApi.Ok);
    TdApi.Object r = early.poll(10, TimeUnit.SECONDS);
    assertTrue(String.valueOf(r), r instanceof TdApi.Text);
    assertEquals("", ((TdApi.Text) r).text);
    call(client, new TdApi.Close());
  }

  @Test public void pairNeverPrintsTheCode () {
    assertFalse(new SusFunctions.Pair("https://x.example", CODE, "d").toString().contains(CODE));
  }
}

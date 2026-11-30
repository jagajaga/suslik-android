package me.jagajaga.suslik.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.sun.net.httpserver.HttpServer;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Redirects of signed-in requests, between two real local servers with different host names: what each one receives,
 * byte for byte. Other redirects keep working as before. Everything here is made up.
 */
public class RedirectBodiesTest {
  private static final String LOGIN = "made-up-login";
  private static final String SECRET = "made-up-secret-value";

  /** One request as a server received it. */
  private static final class Got {
    final String method, path, login, body;

    Got (String method, String path, String login, String body) {
      this.method = method;
      this.path = path;
      this.login = login;
      this.body = body;
    }

    @Override public String toString () {
      return method + " " + path + " login=" + (login != null) + " body=" + body.length();
    }
  }

  private static final class Answer {
    final int status;
    final String location, body;

    Answer (int status, String location, String body) {
      this.status = status;
      this.location = location;
      this.body = body;
    }
  }

  private interface Answers {
    Answer to (Got got);
  }

  private static final class Site {
    final List<Got> got = Collections.synchronizedList(new ArrayList<>());
    final HttpServer server;
    final String url;
    volatile Answers answers = g -> new Answer(503, null, "");

    /** Listens on the loopback address; [host] is the name the app is given for it. */
    Site (String host) throws Exception {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext("/", ex -> {
        Got g = new Got(ex.getRequestMethod(), ex.getRequestURI().getPath(), ex.getRequestHeaders().getFirst("Authorization"),
          new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        got.add(g);
        Answer a = answers.to(g);
        byte[] out = a.body.getBytes(StandardCharsets.UTF_8);
        if (a.location != null) ex.getResponseHeaders().add("Location", a.location);
        ex.sendResponseHeaders(a.status, out.length == 0 ? -1 : out.length);
        try (OutputStream o = ex.getResponseBody()) {
          if (out.length > 0) o.write(out);
        }
      });
      server.start();
      url = "http://" + host + ":" + server.getAddress().getPort();
    }

    List<Got> all (String method) {
      List<Got> out = new ArrayList<>();
      synchronized (got) {
        for (Got g : got) if (g.method.equals(method)) out.add(g);
      }
      return out;
    }
  }

  /** What a backend's callback gave. */
  private static final class Result<T> {
    final T value;
    final SusException error;

    Result (T value, SusException error) {
      this.value = value;
      this.error = error;
    }
  }

  private static final class Waiting<T> implements SusBackend.Callback<T> {
    private final BlockingQueue<Result<T>> results = new ArrayBlockingQueue<>(1);

    @Override public void onResult (T result, SusException error) {
      results.offer(new Result<>(result, error));
    }

    Result<T> get () throws InterruptedException {
      Result<T> r = results.poll(20, TimeUnit.SECONDS);
      assertNotNull("no answer", r);
      return r;
    }
  }

  private Site own, samePhysicalHost, other;
  private GatewayBackend backend;

  @Before public void setUp () throws Exception {
    own = new Site("127.0.0.1");
    samePhysicalHost = new Site("127.0.0.1"); // the same host on another port
    other = new Site("localhost");            // another host name
    backend = new GatewayBackend(own.url, LOGIN);
  }

  @After public void tearDown () {
    backend.close();
    own.server.stop(0);
    samePhysicalHost.server.stop(0);
    other.server.stop(0);
  }

  private static File file (String text) throws Exception {
    File f = Files.createTempFile("redirect", ".txt").toFile();
    Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    return f;
  }

  private Result<SusModel.AttachmentInfo> upload (File f) throws Exception {
    SusModel.AttachmentInfo meta = new SusModel.AttachmentInfo();
    meta.name = "made-up-name.txt";
    meta.mimeType = "text/plain";
    Waiting<SusModel.AttachmentInfo> done = new Waiting<>();
    backend.upload(f, meta, (sent, total) -> { }, done);
    return done.get();
  }

  /** Nothing arrived at the other host, and the failure is one the app tries again (never "sent", never refused). */
  private void assertKept (Result<?> r) {
    assertEquals("the other host received", Collections.emptyList(), new ArrayList<>(other.got));
    assertNull(r.value);
    assertNotNull(r.error);
    assertTrue("tried again later", SendRetry.shouldRetry(1, r.error.code));
  }

  // --- what never goes to another host

  @Test public void aFileIsNotSentToAnotherHost () throws Exception {
    for (int status : new int[] {307, 308}) {
      own.got.clear();
      own.answers = g -> g.method.equals("POST") ? new Answer(200, null, "{\"fileId\":\"f1\"}") : new Answer(status, other.url + "/up", "");
      other.answers = g -> new Answer(200, null, "{\"offset\":" + SECRET.length() + "}");
      File f = file(SECRET);
      assertKept(upload(f));
      assertEquals("one try, at its own server", 1, own.all("PATCH").size());
      assertEquals(SECRET, own.all("PATCH").get(0).body);
      assertArrayEquals(SECRET.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(f.toPath()));
    }
  }

  @Test public void aFilesNameIsNotSentToAnotherHost () throws Exception {
    for (int status : new int[] {307, 308}) {
      own.answers = g -> new Answer(status, other.url + "/new", "");
      other.answers = g -> new Answer(200, null, "{\"fileId\":\"f1\"}");
      assertKept(upload(file(SECRET)));
    }
  }

  @Test public void aMessageIsNotSentToAnotherHost () throws Exception {
    for (int status : new int[] {307, 308}) {
      own.answers = g -> new Answer(status, other.url + "/message", "");
      other.answers = g -> new Answer(401, null, "");
      Waiting<SusModel.MessageInfo> done = new Waiting<>();
      backend.sendText(5, "client-1", SECRET, Collections.emptyList(), done);
      assertKept(done.get());
    }
  }

  @Test public void aTypedSecretIsNotSentToAnotherHost () throws Exception {
    for (int status : new int[] {307, 308}) {
      own.answers = g -> new Answer(status, other.url + "/secret", "");
      other.answers = g -> new Answer(200, null, "{}");
      String body = new JSONObject().put("value", SECRET).toString();
      for (SecretsClient.Transport t : new SecretsClient.Transport[] {SecretsClient.http(own.url, LOGIN), SecretsClient.http(own.url, LOGIN, 10)}) {
        SecretsClient.Result r = new SecretsClient(t, "offline").post("/api/v1/made-up", body);
        assertEquals("the other host received", Collections.emptyList(), new ArrayList<>(other.got));
        assertFalse("not shown as saved", r.ok());
      }
    }
  }

  /** The other host's answer says the whole file arrived, but it never did. */
  @Test public void anotherHostsAnswerDoesNotFinishAnUpload () throws Exception {
    own.answers = g -> g.method.equals("POST") ? new Answer(200, null, "{\"fileId\":\"f1\"}") : new Answer(302, other.url + "/up", "");
    other.answers = g -> new Answer(200, null, "{\"offset\":" + SECRET.length() + "}");
    Result<SusModel.AttachmentInfo> r = upload(file(SECRET));
    assertNull("not marked as uploaded", r.value);
    assertNotNull(r.error);
    assertTrue(SendRetry.shouldRetry(1, r.error.code));
    for (Got g : other.got) {
      assertEquals(g.toString(), "", g.body);
      assertNull(g.toString(), g.login);
    }
  }

  /** The engine keeps a message whose redirect was refused, to try it again. */
  @Test public void aRefusedRedirectKeepsTheUnsentMessage () throws Exception {
    own.answers = g -> g.path.endsWith("/messages") && g.method.equals("POST") ? new Answer(307, other.url + "/message", "") : new Answer(503, null, "");
    other.answers = g -> new Answer(404, null, "");
    SusEngine.closeAllForTest();
    File dir = Files.createTempDirectory("sus").toFile();
    new SessionStore(dir).save(new SusModel.Session(own.url, LOGIN, "Ada", "Sus"));
    Outbox.Item item = new Outbox.Item();
    item.chatId = 5;
    item.clientId = "client-1";
    item.localId = 1000;
    item.sendingId = 1;
    item.date = 1;
    item.text = SECRET;
    new Outbox(dir).save(Collections.singletonList(item));
    SusEngine.setBackendFactory(GatewayBackend::new);
    try {
      Client client = Client.create(o -> { }, Throwable::printStackTrace, Throwable::printStackTrace);
      TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
      p.databaseDirectory = dir.getAbsolutePath();
      p.filesDirectory = dir.getAbsolutePath();
      client.send(p, r -> { });
      List<Outbox.Item> kept = Collections.emptyList();
      long deadline = System.currentTimeMillis() + 15_000;
      while (System.currentTimeMillis() < deadline) {
        kept = new Outbox(dir).load();
        if (kept.isEmpty() || kept.get(0).attempts > 0 || kept.get(0).failed) break;
        Thread.sleep(50);
      }
      assertEquals("the other host received", Collections.emptyList(), new ArrayList<>(other.got));
      assertEquals("the message is kept", 1, kept.size());
      assertTrue("it was tried", kept.get(0).attempts > 0);
      assertFalse("and is tried again", kept.get(0).failed);
      assertEquals(SECRET, kept.get(0).text);
      assertEquals("client-1", kept.get(0).clientId);
    } finally {
      SusEngine.closeAllForTest();
      SusEngine.setBackendFactory((url, token) -> {
        if (FakeBackend.DEMO_URL.equalsIgnoreCase(url.trim())) return new FakeBackend();
        return new GatewayBackend(url, token);
      });
    }
  }

  // --- redirects that keep working as before

  @Test public void aRedirectOnTheSameHostStillCarriesTheBody () throws Exception {
    for (int status : new int[] {307, 308}) {
      own.got.clear();
      samePhysicalHost.got.clear();
      own.answers = g -> g.path.equals("/moved") ? new Answer(200, null, "{\"ok\":true}") : new Answer(status, "/moved", "");
      Waiting<String> path = new Waiting<>();
      backend.request("POST", "/api/v1/made-up", "{\"value\":1}", path);
      assertNull(path.get().error);
      Got moved = own.got.get(1);
      assertEquals("POST", moved.method);
      assertEquals("{\"value\":1}", moved.body);
      assertEquals("Bearer " + LOGIN, moved.login);

      own.answers = g -> new Answer(status, samePhysicalHost.url + "/port", "");
      samePhysicalHost.answers = g -> new Answer(200, null, "{\"ok\":true}");
      Waiting<String> port = new Waiting<>();
      backend.request("POST", "/api/v1/made-up", "{\"value\":2}", port);
      assertNull(port.get().error);
      assertEquals("{\"value\":2}", samePhysicalHost.got.get(0).body);
      assertNull("OkHttp removes the login for another port", samePhysicalHost.got.get(0).login);
    }
  }

  @Test public void aFileFromAnotherHostStillDownloadsWithoutTheLogin () throws Exception {
    for (int status : new int[] {301, 302, 303, 307, 308}) {
      other.got.clear();
      own.answers = g -> new Answer(status, other.url + "/media", "");
      other.answers = g -> new Answer(200, null, "made-up media");
      File dest = new File(Files.createTempDirectory("redirect").toFile(), "media");
      Waiting<File> done = new Waiting<>();
      backend.download("f1", dest, (n, total) -> { }, done);
      Result<File> r = done.get();
      assertNull(String.valueOf(status), r.error);
      assertEquals("made-up media", new String(Files.readAllBytes(dest.toPath()), StandardCharsets.UTF_8));
      assertEquals(1, other.got.size());
      assertEquals("GET", other.got.get(0).method);
      assertNull(other.got.get(0).login);
    }
  }

  @Test public void aPostThatBecomesAGetIsStillFollowedWithoutItsBody () throws Exception {
    for (int status : new int[] {301, 302, 303}) {
      other.got.clear();
      own.answers = g -> new Answer(status, other.url + "/result", "");
      other.answers = g -> new Answer(200, null, "{\"ok\":true}");
      Waiting<String> done = new Waiting<>();
      backend.request("POST", "/api/v1/made-up", new JSONObject().put("value", SECRET).toString(), done);
      assertNull(done.get().error);
      assertEquals(1, other.got.size());
      assertEquals("GET", other.got.get(0).method);
      assertEquals("", other.got.get(0).body);
      assertNull(other.got.get(0).login);
    }
  }
}

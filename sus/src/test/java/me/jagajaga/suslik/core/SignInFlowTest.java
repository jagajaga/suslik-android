package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** The published sign-in: one whole, its account read from `/me` (server id and user id), kept with the session. */
public class SignInFlowTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  private static final String SERVER_ID = "0f3c2b1a9e8d7c6b5a49382716051423";
  private String url;
  private final AtomicInteger meAsked = new AtomicInteger();
  private volatile int meStatus = 200;
  private volatile String me = "{\"account\":\"ada\",\"owner\":{\"name\":\"Ada\"},\"user\":{\"id\":1,\"role\":\"owner\"},\"server\":{\"id\":\"" + SERVER_ID + "\"}}";
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(10_000);
  private Client client;

  @Before
  public void start () {
    url = "https://suslik.test.example";
    // The demo's backend with a scripted /me (no network, no live socket).
    SusEngine.setBackendFactory((serverUrl, token) -> new DeliveryTest.DelegatingBackend(new FakeBackend()) {
      @Override public void request (String m, String path, String json, Callback<String> cb) {
        if (!"/api/v1/me".equals(path)) { super.request(m, path, json, cb); return; }
        meAsked.incrementAndGet();
        if (meStatus == 200) cb.onResult(me, null);
        else cb.onResult(null, new SusException(meStatus, "server error"));
      }
    });
  }

  @After
  public void stop () throws Exception {
    close();
    SusEngine.ownerRecheckMs = 60_000L;
    SusEngine.setBackendFactory((serverUrl, token) -> {
      if (FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())) return new FakeBackend();
      return new GatewayBackend(serverUrl, token);
    });
  }

  private void close () throws InterruptedException {
    if (client == null) return;
    BlockingQueue<TdApi.Object> r = new ArrayBlockingQueue<>(1);
    client.send(new TdApi.Close(), r::add);
    r.poll(10, TimeUnit.SECONDS);
    client = null;
  }

  /** Starts an engine on [dir]'s saved session and waits until it is ready. */
  private void startWith (File dir) throws Exception {
    updates.clear();
    client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    awaitState(TdApi.AuthorizationStateWaitTdlibParameters.class);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    BlockingQueue<TdApi.Object> r = new ArrayBlockingQueue<>(1);
    client.send(p, r::add);
    assertTrue(r.poll(10, TimeUnit.SECONDS) instanceof TdApi.Ok);
    awaitState(TdApi.AuthorizationStateReady.class);
  }

  private void awaitState (Class<?> state) throws InterruptedException {
    long deadline = System.currentTimeMillis() + 10_000;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(100, TimeUnit.MILLISECONDS);
      if (o instanceof TdApi.UpdateAuthorizationState && state.isInstance(((TdApi.UpdateAuthorizationState) o).authorizationState)) return;
    }
    fail("timed out waiting for " + state.getSimpleName());
  }

  private static SignIn awaitOwner () throws InterruptedException {
    long deadline = System.currentTimeMillis() + 10_000;
    while (System.currentTimeMillis() < deadline) {
      SignIn s = SusEngine.signIn();
      if (s != null && s.owner != null) return s;
      Thread.sleep(20);
    }
    return SusEngine.signIn();
  }

  private File savedSession () throws Exception {
    File dir = tmp.newFolder();
    new SessionStore(dir).save(new SusModel.Session(url, "tok-ada-1", "Ada", "Sus"));
    return dir;
  }

  @Test public void aSavedSessionLearnsWhoseAccountItIsAndKeepsIt () throws Exception {
    File dir = savedSession();
    startWith(dir);
    SignIn s = awaitOwner();
    assertNotNull(s);
    assertEquals(url, s.server);
    assertEquals("tok-ada-1", s.token);
    assertEquals(SignIn.id(url, "tok-ada-1"), s.id);
    assertEquals(SignIn.owner(SERVER_ID, url, "1"), s.owner);
    assertEquals("Ada on suslik.test.example", s.ownerLabel);
    // The single values are the same sign-in's.
    assertEquals(s.server, SusEngine.sessionServer());
    assertEquals(s.token, SusEngine.sessionToken());
    SusModel.Session saved = new SessionStore(dir).load();
    assertEquals(s.owner, saved.owner);
    assertEquals("ada", saved.account);
    assertEquals("tok-ada-1", saved.token);

    // A restart: the same id, the account from the file at once, and /me isn't asked again.
    close();
    int asked = meAsked.get();
    startWith(dir);
    SignIn again = SusEngine.signIn();
    assertNotNull(again);
    assertEquals(s.id, again.id);
    assertEquals(s.owner, again.owner);
    Thread.sleep(300);
    assertEquals(asked, meAsked.get());
  }

  @Test public void aServerThatDoesNotNameItselfIsNamedByItsAddress () throws Exception {
    me = "{\"account\":\"ada\",\"owner\":{\"name\":\"Ada\"},\"user\":{\"id\":1}}";
    startWith(savedSession());
    assertEquals(SignIn.owner("", url, "1"), awaitOwner().owner);
  }

  @Test public void anUnansweredMeIsAskedAgainLater () throws Exception {
    meStatus = 500;
    startWith(savedSession());
    long deadline = System.currentTimeMillis() + 5_000;
    while (meAsked.get() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(20);
    Thread.sleep(200);
    assertNull(SusEngine.signIn().owner); // nothing waiting for its account may go yet
    meStatus = 200;
    SusEngine.ownerRecheckMs = 0;
    SusEngine.recheckOwner(); // the app came to the front, or the network is back
    assertEquals(SignIn.owner(SERVER_ID, url, "1"), awaitOwner().owner);
  }

  /**
   * A cold start (feature deeplinks): a notification's tap comes before the engine has published its sign-in. It
   * waits for it (unknown is not another sign-in's) and is decided once the engine publishes it, without a second tap.
   */
  @Test public void aTapWaitingForTheSignInIsDecidedWhenTheEnginePublishesIt () throws Exception {
    signingOutForgetsTheSignIn(); // no sign-in published now
    OpenOrder order = new OpenOrder(() -> 0L);
    order.hold("suslik://chat/104", true, SignIn.id(url, "tok-ada-1"), false);
    SignIn none = SusEngine.signIn();
    assertEquals(OpenOrder.Release.WAIT, order.release(none != null ? none.server : null, none != null ? none.token : null, true));
    BlockingQueue<OpenOrder.Release> decided = new ArrayBlockingQueue<>(2);
    SusEngine.onSignInPublished(() -> {
      SignIn now = SusEngine.signIn();
      decided.add(order.release(now.server, now.token, true));
    });
    assertNull("nothing yet", decided.poll(200, TimeUnit.MILLISECONDS));
    startWith(savedSession());
    assertEquals(OpenOrder.Release.ROUTE, decided.poll(10, TimeUnit.SECONDS));
    // Signed in: a listener runs at once.
    SusEngine.onSignInPublished(() -> decided.add(OpenOrder.Release.DROP));
    assertEquals(OpenOrder.Release.DROP, decided.poll(1, TimeUnit.SECONDS));
    assertNull("once each", decided.poll(300, TimeUnit.MILLISECONDS));
  }

  /** What waits for a sign-in (circles: a signed change the old one was turned away with) hears of each new one. */
  @Test public void everySignInIsTold () throws Exception {
    signingOutForgetsTheSignIn();
    BlockingQueue<String> told = new ArrayBlockingQueue<>(20);
    SusEngine.onEverySignIn(() -> told.offer(SusEngine.signIn().token));
    assertNull("nothing yet", told.poll(200, TimeUnit.MILLISECONDS));
    startWith(savedSession());
    assertNotNull(told.poll(10, TimeUnit.SECONDS));
    signingOutForgetsTheSignIn();
    told.clear();
    startWith(savedSession());
    assertNotNull("and of the next one", told.poll(10, TimeUnit.SECONDS));
  }

  @Test public void signingOutForgetsTheSignIn () throws Exception {
    startWith(savedSession());
    assertNotNull(awaitOwner());
    BlockingQueue<TdApi.Object> r = new ArrayBlockingQueue<>(1);
    client.send(new TdApi.LogOut(), r::add);
    r.poll(10, TimeUnit.SECONDS);
    long deadline = System.currentTimeMillis() + 5_000;
    while (SusEngine.signIn() != null && System.currentTimeMillis() < deadline) Thread.sleep(20);
    assertNull(SusEngine.signIn());
    assertNull(SusEngine.sessionServer());
    assertNull(SusEngine.sessionToken());
    client = null;
  }
}

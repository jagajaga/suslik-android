package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** The demo server's setup codes (feature: auth.pair), which CI's "pair" smoke page signs in with. */
public class DemoPairTest {
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(10_000);
  private final List<TdApi.Object> seen = new ArrayList<>();
  private final List<Client> clients = new ArrayList<>();

  @After
  public void close () throws InterruptedException {
    for (Client c : clients) call(c, new TdApi.Close());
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

  private Client signedOutClient () throws Exception {
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    clients.add(client);
    await(s -> s instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    String dir = Files.createTempDirectory("sus").toFile().getAbsolutePath();
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir;
    p.filesDirectory = dir;
    assertTrue(call(client, p) instanceof TdApi.Ok);
    await(s -> s instanceof TdApi.AuthorizationStateWaitPhoneNumber);
    return client;
  }

  private TdApi.Error failure (String code) throws Exception {
    TdApi.Object r = call(signedOutClient(), new SusFunctions.Pair(FakeBackend.DEMO_URL, code, "t"));
    assertTrue(String.valueOf(r), r instanceof TdApi.Error);
    return (TdApi.Error) r;
  }

  @Test public void demoCodeSignsIn () throws Exception {
    Client client = signedOutClient();
    TdApi.Object r = call(client, new SusFunctions.Pair(FakeBackend.DEMO_URL, FakeBackend.DEMO_PAIR_CODE, "t"));
    assertTrue(String.valueOf(r), r instanceof TdApi.Ok);
    await(s -> s instanceof TdApi.AuthorizationStateReady);
  }

  @Test public void wrongDemoCode () throws Exception {
    TdApi.Error e = failure("WRNG2345");
    assertEquals(401, e.code);
    assertEquals(SusPair.Failure.INVALID, SusPair.failureOf(e));
  }

  @Test public void limitedDemoCode () throws Exception {
    TdApi.Error e = failure(FakeBackend.DEMO_PAIR_LIMITED);
    assertEquals(SusPair.Failure.RATE_LIMITED, SusPair.failureOf(e));
    assertEquals(120, SusPair.retryAfterOf(e));
  }

  /** The smoke page types these codes as literals: they must stay the demo server's. */
  @Test public void smokePageUsesTheDemoCodes () throws Exception {
    String smoke = new String(Files.readAllBytes(Paths.get("../.github/scripts/smoke.sh")), StandardCharsets.UTF_8);
    assertTrue(smoke.contains("server=" + FakeBackend.DEMO_URL + "&code=" + FakeBackend.DEMO_PAIR_CODE));
    assertTrue(smoke.contains("server=" + FakeBackend.DEMO_URL + "&code=" + FakeBackend.DEMO_PAIR_LIMITED));
    assertTrue(smoke.contains("\"Wait 2 min\""));  // FakeBackend's Retry-After of 120 s
  }
}

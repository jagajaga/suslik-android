package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Every request has a total timeout (the offline-first contract): a screen's read 15 s (connect 10 s), a change 30 s,
 * the gateway's slow reads (export, dossier) 120 s; a server that never answers ends as a timeout the screen words as
 * "The server didn't answer in 15 s.", never an endless spinner.
 */
public class TimeoutsTest {
  @Test public void eachRequestHasItsTotalTimeout () {
    assertSame(GatewayBackend.READS, GatewayBackend.clientFor("GET", "/api/v1/notes"));
    assertSame(GatewayBackend.WRITES, GatewayBackend.clientFor("POST", "/api/v1/chats/1/messages"));
    assertSame(GatewayBackend.WRITES, GatewayBackend.clientFor("PATCH", "/api/v1/chats/1"));
    assertSame(GatewayBackend.WRITES, GatewayBackend.clientFor("DELETE", "/api/v1/inbox/x"));
    assertSame(GatewayBackend.SLOW_READS, GatewayBackend.clientFor("GET", "/api/v1/chats/1/export"));
    assertSame(GatewayBackend.SLOW_READS, GatewayBackend.clientFor("GET", "/api/v1/people/p_1/dossier"));
    assertEquals(15_000, GatewayBackend.READS.callTimeoutMillis());
    assertEquals(10_000, GatewayBackend.READS.connectTimeoutMillis());
    assertEquals(30_000, GatewayBackend.WRITES.callTimeoutMillis());
    assertEquals(120_000, GatewayBackend.SLOW_READS.callTimeoutMillis());
    assertEquals(Freshness.READ_TIMEOUT_S * 1000, GatewayBackend.READS.callTimeoutMillis());
  }

  @Test public void aServerThatNeverAnswersIsATimeoutIn15s () throws Exception {
    List<Socket> held = new ArrayList<>();
    try (ServerSocket server = new ServerSocket(0)) {
      Thread accept = new Thread(() -> {
        try {
          while (true) held.add(server.accept()); // takes the request, never answers
        } catch (Exception ignored) { }
      });
      accept.setDaemon(true);
      accept.start();
      GatewayBackend b = new GatewayBackend("http://127.0.0.1:" + server.getLocalPort(), "t");
      BlockingQueue<SusException> got = new ArrayBlockingQueue<>(1);
      long t0 = System.currentTimeMillis();
      b.request("GET", "/api/v1/notes", null, (json, error) -> {
        assertNull(json);
        got.add(error);
      });
      SusException e = got.poll(25, TimeUnit.SECONDS);
      long took = System.currentTimeMillis() - t0;
      assertNotNull("no answer at all after 25 s", e);
      assertTrue("took " + took + " ms", took >= 14_000 && took < 20_000);
      assertTrue(e.network && e.timeout);
      assertEquals(0, e.code);
      assertEquals(Freshness.Failure.TIMEOUT, Freshness.of(e.code, e.getMessage()));
      assertEquals("The server didn't answer in 15 s.", Freshness.nothingSaved(Freshness.of(e.code, e.getMessage()), "", false));
      b.close();
    } finally {
      for (Socket s : held) s.close();
    }
  }
}

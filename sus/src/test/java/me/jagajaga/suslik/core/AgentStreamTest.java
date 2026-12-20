package me.jagajaga.suslik.core;

import static org.junit.Assert.*;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

// feature: agents
public class AgentStreamTest {
  @Test public void refreshOncePerEventAndStopOnBlur() throws Exception {
    try (ServerSocket server = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
      server.setSoTimeout(10000);
      GatewayBackend backend = new GatewayBackend("http://127.0.0.1:" + server.getLocalPort(), "test");
      LinkedBlockingQueue<String> seen = new LinkedBlockingQueue<>();
      SusFunctions.WatchAgent watch = new SusFunctions.WatchAgent("example",
        () -> seen.add("refresh"), () -> seen.add("ended"));
      try {
        backend.watchAgent(watch);
        try (Socket client = server.accept()) {
          client.setSoTimeout(10000);
          BufferedReader request = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
          assertEquals("GET /api/v1/agents/example/stream HTTP/1.1", request.readLine());
          StringBuilder headers = new StringBuilder();
          for (String line; (line = request.readLine()) != null && !line.isEmpty();) headers.append(line).append('\n');
          assertTrue(headers.toString().contains("Authorization: Bearer test"));
          assertTrue(headers.toString().contains("Accept: text/event-stream"));
          client.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream; charset=utf-8\r\n\r\n"
            + ": heartbeat\n\nid: 9\nevent: step\ndata: {\ndata: }\n\n").getBytes(StandardCharsets.UTF_8));
          client.getOutputStream().flush();
          assertEquals("refresh", seen.poll(10, TimeUnit.SECONDS));
          assertEquals("refresh", seen.poll(10, TimeUnit.SECONDS));
          watch.stop();
          assertEquals("ended", seen.poll(10, TimeUnit.SECONDS));
        }
      } finally {
        watch.stop();
        backend.close();
      }
    }
  }
}

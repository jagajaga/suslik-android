package me.jagajaga.suslik.core;

import static org.junit.Assert.*;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;

// feature: chat.cards
// feature: chat.widgets
// feature: agents
public class MediaDownloadTest {
  private static final String IMAGE = "https://example.org/a/first";
  private final List<String> visited = new ArrayList<>();

  // Supply responses after the redirect interceptor, without connecting to any destination.
  private void request (String initial, String... locations) throws IOException {
    visited.clear();
    OkHttpClient client = MediaDownload.client(Dns.SYSTEM).addInterceptor(chain -> {
      Request req = chain.request();
      assertNull(req.header("Authorization"));
      assertNull(req.header("Cookie"));
      visited.add(req.url().toString());
      Response.Builder response = new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
        .message("test").body(ResponseBody.create(new byte[0], null));
      if (visited.size() > locations.length) return response.code(200).build();
      String location = locations[visited.size() - 1];
      if (location != null) response.header("Location", location);
      return response.code(302).build();
    }).build();
    assertFalse(client.followRedirects());
    assertEquals(Proxy.NO_PROXY, client.proxy());
    Request req = new Request.Builder().url(initial).header("Authorization", "example").header("Cookie", "k=v").build();
    try (Response response = client.newCall(req).execute()) {
      assertEquals(200, response.code());
    }
  }

  @Test public void redirectsToAContentHostAndResolvesRelativeUrls () throws Exception {
    request(IMAGE, "../image", "//cdn.example.org/path/temp", "file.jpg");
    assertEquals(Arrays.asList(IMAGE, "https://example.org/image", "https://cdn.example.org/path/temp",
      "https://cdn.example.org/path/file.jpg"), visited);
  }

  @Test public void everyRequestNeedsPublicHttps () {
    for (String invalid : new String[]{"http://example.org/", "https://example.org:8443/", "https://localhost/",
        "https://[::1]/", "https://127.0.0.1/", "https://user@example.org/", "https://test.internal/"}) {
      assertThrows(IOException.class, () -> request(invalid));
      assertTrue(visited.isEmpty());
      assertThrows(IOException.class, () -> request(IMAGE, "/next", invalid));
      assertEquals(2, visited.size());
    }
    assertThrows(IOException.class, () -> request(IMAGE, (String) null));
    assertThrows(IOException.class, () -> request(IMAGE, IMAGE, IMAGE, IMAGE, IMAGE));
    assertEquals(4, visited.size());
  }

  @Test public void rejectsPrivateAnswersEvenWhenMixedWithPublicOnes () throws Exception {
    InetAddress valid = InetAddress.getByName("8.8.8.8");
    for (String addr : new String[]{"0.0.0.1", "127.0.0.1", "169.254.1.1", "10.1.1.1", "100.72.5.3",
        "192.168.3.4", "198.18.0.1", "240.0.0.1", "fe80::1", "fc00::1", "::1", "2002:7f00:1::1"}) {
      Dns dns = MediaDownload.client(host -> Arrays.asList(valid, InetAddress.getByName(addr))).build().dns();
      assertThrows(addr, UnknownHostException.class, () -> dns.lookup("cdn.example.org"));
    }
    List<InetAddress> good = Arrays.asList(valid, InetAddress.getByName("2606:4700:4700::1111"));
    assertEquals(good, MediaDownload.client(host -> good).build().dns().lookup("cdn.example.org"));
  }
}

package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import okhttp3.Request;
import okhttp3.Response;

/**
 * The phone tells the server its time zone on every request (X-Suslik-Time-Zone, a region id read fresh each time,
 * nothing for an offset id), and Settings ▸ Time zone says where the server's zone came from in plain words.
 */
// feature: settings.time_zone
public class TimeZoneSettingTest {
  @Test public void theHeaderIsARegionIdOrNothing () {
    assertEquals("Pacific/Auckland", TimeZoneSetting.headerValue("Pacific/Auckland"));
    assertEquals("America/Denver", TimeZoneSetting.headerValue("America/Denver"));
    assertEquals("America/Argentina/Buenos_Aires", TimeZoneSetting.headerValue("America/Argentina/Buenos_Aires"));
    assertEquals("America/Port-au-Prince", TimeZoneSetting.headerValue("America/Port-au-Prince"));
    assertNull(TimeZoneSetting.headerValue("GMT+01:00"));
    assertNull(TimeZoneSetting.headerValue("GMT"));
    assertNull(TimeZoneSetting.headerValue("UTC"));
    assertNull(TimeZoneSetting.headerValue("Etc/GMT-1"));
    assertNull(TimeZoneSetting.headerValue("Etc/UTC"));
    assertNull(TimeZoneSetting.headerValue("SystemV/PST8"));
    assertNull(TimeZoneSetting.headerValue("EST5EDT"));
    assertNull(TimeZoneSetting.headerValue("Pacific/"));
    assertNull(TimeZoneSetting.headerValue(""));
    assertNull(TimeZoneSetting.headerValue(null));
  }

  @Test public void everyApiRequestCarriesThePhonesZoneNow () throws Exception {
    TimeZone before = TimeZone.getDefault();
    try (ServerSocket server = new ServerSocket(0)) {
      String base = "http://127.0.0.1:" + server.getLocalPort();
      TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"));
      assertEquals("Pacific/Auckland", zoneSent(server, base + "/api/v1/me"));
      // a flight later: the next request says the new zone, no restart
      TimeZone.setDefault(TimeZone.getTimeZone("America/Denver"));
      assertEquals("America/Denver", zoneSent(server, base + "/api/v1/me"));
      // an offset id is not a place: no header
      TimeZone.setDefault(TimeZone.getTimeZone("GMT+01:00"));
      assertNull(zoneSent(server, base + "/api/v1/me"));
      // only the server's API
      TimeZone.setDefault(TimeZone.getTimeZone("America/Denver"));
      assertNull(zoneSent(server, base + "/pair"));
    } finally {
      TimeZone.setDefault(before);
    }
  }

  /** The X-Suslik-Time-Zone header (null: none) of one GET to [url] through the gateway client. */
  private static String zoneSent (ServerSocket server, String url) throws Exception {
    BlockingQueue<List<String>> heard = new ArrayBlockingQueue<>(1);
    Thread t = new Thread(() -> {
      try (Socket s = server.accept()) {
        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
        List<String> lines = new ArrayList<>();
        for (String l; (l = in.readLine()) != null && !l.isEmpty(); ) lines.add(l);
        OutputStream out = s.getOutputStream();
        out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}".getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
        heard.add(lines);
      } catch (Exception ignored) { }
    });
    t.start();
    try (Response r = GatewayBackend.READS.newCall(new Request.Builder().url(url).build()).execute()) {
      assertEquals(200, r.code());
    }
    List<String> lines = heard.poll(10, TimeUnit.SECONDS);
    assertTrue("the request reached the server", lines != null);
    String zone = null;
    for (String l : lines) {
      int colon = l.indexOf(':');
      if (colon > 0 && l.substring(0, colon).equalsIgnoreCase(TimeZoneSetting.HEADER)) zone = l.substring(colon + 1).trim();
    }
    return zone;
  }

  private static TimeZoneSetting.Automatic from (String source, long deviceId, String deviceName) throws Exception {
    String device = deviceId > 0 ? "{\"id\":" + deviceId + ",\"name\":\"" + deviceName + "\"}" : "null";
    return TimeZoneSetting.parse("{\"zone\":\"America/Denver\",\"source\":\"" + source + "\",\"device\":" + device
      + ",\"since\":null,\"override\":null,\"automatic\":{\"zone\":\"America/Denver\",\"source\":\"" + source + "\",\"device\":" + device + "}}").current;
  }

  @Test public void theSourceInPlainWords () throws Exception {
    assertEquals("from this phone", TimeZoneSetting.sourceWords(from("device", 7, "Pixel"), 7));
    assertEquals("from Pixel", TimeZoneSetting.sourceWords(from("device", 7, "Pixel"), 3));
    assertEquals("from Pixel", TimeZoneSetting.sourceWords(from("device", 7, "Pixel"), 0)); // this phone's id not known yet
    assertEquals("from another device", TimeZoneSetting.sourceWords(from("device", 7, " "), 3));
    assertEquals("from another device", TimeZoneSetting.sourceWords(from("device", 0, null), 3));
    assertEquals("from your calendar", TimeZoneSetting.sourceWords(from("calendar", 0, null), 7));
    assertEquals("last known", TimeZoneSetting.sourceWords(from("last", 0, null), 7));
    assertEquals("server default", TimeZoneSetting.sourceWords(from("server", 0, null), 7));
    assertEquals("set by you", TimeZoneSetting.sourceWords(from("manual", 0, null), 7));
    // a source this app does not know is never shown raw
    assertEquals("", TimeZoneSetting.sourceWords(from("satellite", 0, null), 7));
  }

  @Test public void theRowAndTheAutomaticOption () throws Exception {
    TimeZoneSetting manual = TimeZoneSetting.parse("{\"zone\":\"Pacific/Auckland\",\"source\":\"manual\",\"device\":null,\"since\":1790000000,"
      + "\"override\":\"Pacific/Auckland\",\"automatic\":{\"zone\":\"America/Denver\",\"source\":\"device\",\"device\":{\"id\":7,\"name\":\"Pixel\"}}}");
    assertEquals("Pacific/Auckland", manual.override);
    assertEquals("Pacific/Auckland · set by you", manual.rowValue(7));
    assertEquals("Automatic (America/Denver, from this phone)", manual.automaticOption(7));
    assertEquals("Automatic (America/Denver, from Pixel)", manual.automaticOption(3));

    TimeZoneSetting auto = TimeZoneSetting.parse("{\"zone\":\"America/Argentina/Buenos_Aires\",\"source\":\"calendar\",\"device\":null,"
      + "\"since\":null,\"override\":null,\"automatic\":{\"zone\":\"America/Argentina/Buenos_Aires\",\"source\":\"calendar\",\"device\":null}}");
    assertNull(auto.override);
    assertEquals("America/Argentina/Buenos Aires · from your calendar", auto.rowValue(7));
    assertEquals("Automatic (America/Argentina/Buenos Aires, from your calendar)", auto.automaticOption(7));

    TimeZoneSetting odd = TimeZoneSetting.parse("{\"zone\":\"America/Denver\",\"source\":\"satellite\",\"override\":null}");
    assertEquals("America/Denver", odd.rowValue(7));
    assertEquals("Automatic (America/Denver)", odd.automaticOption(7));
  }

  @Test public void choosingSendsTheOverrideOrNull () throws Exception {
    assertEquals("Pacific/Auckland", new org.json.JSONObject(TimeZoneSetting.putBody("Pacific/Auckland")).getString("override"));
    org.json.JSONObject back = new org.json.JSONObject(TimeZoneSetting.putBody(null));
    assertTrue(back.has("override"));
    assertTrue(back.isNull("override"));
  }

  @Test public void theChooserListsPlacesAndFindsThem () {
    List<String> zones = TimeZoneSetting.zones();
    assertTrue(zones.contains("Pacific/Auckland"));
    assertTrue(zones.contains("America/Denver"));
    for (String z : zones) assertTrue(z, TimeZoneSetting.headerValue(z) != null);
    assertFalse(zones.contains("UTC"));
    assertFalse(zones.contains("US/Mountain"));
    List<String> some = Arrays.asList("America/Denver", "America/Los_Angeles", "Pacific/Auckland");
    assertEquals(Arrays.asList("America/Los_Angeles"), TimeZoneSetting.search(some, "los ang"));
    assertEquals(Arrays.asList("Pacific/Auckland"), TimeZoneSetting.search(some, "AUCK"));
    assertEquals(some, TimeZoneSetting.search(some, "  "));
    assertTrue(TimeZoneSetting.search(some, "nowhere").isEmpty());
  }
}

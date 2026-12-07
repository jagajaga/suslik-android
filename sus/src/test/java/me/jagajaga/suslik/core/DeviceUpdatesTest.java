package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Settings ▸ Updates ▸ Your devices: GET /api/v1/updates' devices read as the contract has it (an older server sends
 * none, a state the app does not know reads as unknown), what each row says, and when this phone warns about itself.
 * The words never say "stuck".
 */
public class DeviceUpdatesTest {
  private static final long NOW = 1_796_000_000L;
  private static final long DAY = 86_400L;

  private static JSONObject device (long id, String name, String platform, boolean self, String version, String latest,
                                    int behind, long behindSince, String state) throws Exception {
    return new JSONObject().put("id", id).put("name", name == null ? JSONObject.NULL : name)
      .put("platform", platform == null ? JSONObject.NULL : platform).put("self", self)
      .put("version", version == null ? JSONObject.NULL : version).put("build", JSONObject.NULL).put("reportedAt", NOW - 3600)
      .put("latest", latest == null ? JSONObject.NULL : latest).put("behind", behind)
      .put("behindSince", behindSince == 0 ? JSONObject.NULL : behindSince).put("state", state).put("update", JSONObject.NULL);
  }

  private static String answer (JSONArray devices) throws Exception {
    JSONObject o = new JSONObject().put("server", JSONObject.NULL).put("apps", new JSONObject().put("android", JSONObject.NULL));
    if (devices != null) o.put("devices", devices);
    return o.toString();
  }

  private static DeviceUpdates.Device one (JSONObject d) throws Exception {
    List<DeviceUpdates.Device> list = Updates.parse(answer(new JSONArray().put(d))).devices;
    assertEquals(1, list.size());
    return list.get(0);
  }

  private static DeviceUpdates.Device stuckMac () throws Exception {
    return one(device(63, "MacBook Pro", "mac", false, "2.1.135", "2.1.172", 34, NOW - 3 * DAY - 5 * 3600, "stuck"));
  }

  // ------------------------------------------------------------------ decoding

  @Test public void decodesTheContract () throws Exception {
    JSONObject mac = device(63, "MacBook Pro", "mac", false, "2.1.135", "2.1.172", 34, NOW - 3 * DAY, "stuck")
      .put("update", new JSONObject().put("checkedAt", NOW - 60).put("problem", "check_failed").put("pending", true));
    JSONObject phone = device(1, "Pixel 8", "android", true, "2.1.172-arm64", "2.1.172", 0, 0, "current");
    List<DeviceUpdates.Device> list = Updates.parse(answer(new JSONArray().put(mac).put(phone))).devices;
    assertEquals(2, list.size());
    DeviceUpdates.Device self = list.get(0); // this phone first
    assertTrue(self.self);
    assertEquals("Pixel 8", self.name);
    assertEquals(DeviceUpdates.State.CURRENT, self.state);
    assertNull(self.update);
    DeviceUpdates.Device m = list.get(1);
    assertEquals(63, m.id);
    assertEquals("mac", m.platform);
    assertEquals("2.1.135", m.version);
    assertEquals("2.1.172", m.latest);
    assertEquals(34, m.behind);
    assertEquals(NOW - 3 * DAY, m.behindSince);
    assertEquals(DeviceUpdates.State.STUCK, m.state);
    assertNotNull(m.update);
    assertEquals(NOW - 60, m.update.checkedAt);
    assertEquals("check_failed", m.update.problem);
    assertTrue(m.update.pending);
  }

  @Test public void devicesComeWithAServerSection () throws Exception {
    JSONObject o = new JSONObject(answer(new JSONArray().put(device(1, "Pixel 8", "android", true, "2.0", "2.1", 1, NOW, "behind"))));
    o.put("server", new JSONObject().put("running", "v1.3.0").put("latest", "v1.3.0").put("newer", false).put("checkedAt", NOW));
    Updates u = Updates.parse(o.toString());
    assertEquals(Updates.State.UP_TO_DATE, u.state());
    assertEquals(1, u.devices.size());
  }

  @Test public void anOlderServerSendsNoDevices () throws Exception {
    assertTrue(Updates.parse(answer(null)).devices.isEmpty());
    assertTrue(Updates.parse("{\"server\":{\"running\":\"v1.2.0\"}}").devices.isEmpty());
    assertTrue(Updates.unsupported().devices.isEmpty());
    assertTrue(Updates.parse("{\"server\":null,\"devices\":null}").devices.isEmpty());
    assertNull(DeviceUpdates.selfWarning(Updates.parse(answer(null)).devices));
  }

  @Test public void unknownAndMissingStatesReadAsUnknown () throws Exception {
    assertEquals(DeviceUpdates.State.UNKNOWN, DeviceUpdates.state("frozen"));
    assertEquals(DeviceUpdates.State.UNKNOWN, DeviceUpdates.state(null));
    assertEquals(DeviceUpdates.State.UNKNOWN, DeviceUpdates.state(""));
    assertEquals(DeviceUpdates.State.STUCK, DeviceUpdates.state("STUCK"));
    DeviceUpdates.Device d = one(device(5, "Old", "android", true, "1.0", "2.0", 40, NOW - 9 * DAY, "wedged"));
    assertEquals(DeviceUpdates.State.UNKNOWN, d.state);
    assertNull(DeviceUpdates.selfWarning(java.util.Collections.singletonList(d))); // never a warning for a state we don't know
    assertEquals("Version 1.0", DeviceUpdates.lines(d, NOW));
  }

  @Test public void junkEntriesDoNotBreakTheList () throws Exception {
    JSONArray a = new JSONArray().put("nonsense").put(JSONObject.NULL).put(new JSONObject());
    List<DeviceUpdates.Device> list = Updates.parse(answer(a)).devices;
    assertEquals(1, list.size());
    assertEquals(DeviceUpdates.State.UNKNOWN, list.get(0).state);
    assertEquals("Device", DeviceUpdates.title(list.get(0)));
    assertEquals(DeviceUpdates.NOT_REPORTED, DeviceUpdates.lines(list.get(0), NOW));
  }

  // ------------------------------------------------------------------ words per state

  @Test public void current () throws Exception {
    DeviceUpdates.Device d = one(device(2, "Mac mini", "mac", false, "2.1.172", "2.1.172", 0, 0, "current"));
    assertEquals("Up to date", DeviceUpdates.stateLine(d));
    assertEquals("Version 2.1.172 · Up to date", DeviceUpdates.lines(d, NOW));
    assertFalse(DeviceUpdates.warns(d));
  }

  @Test public void behindIsNeutral () throws Exception {
    DeviceUpdates.Device d = one(device(2, "Mac mini", "mac", false, "2.1.170", "v2.1.172", 2, NOW - 6 * 3600, "behind"));
    assertEquals("Update available (2.1.172)", DeviceUpdates.stateLine(d));
    assertEquals("Version 2.1.170 · Update available (2.1.172)", DeviceUpdates.lines(d, NOW)); // no "for how long"
    assertFalse(DeviceUpdates.warns(d));
  }

  @Test public void farBehindSaysHowManyAndForHowLong () throws Exception {
    DeviceUpdates.Device d = stuckMac();
    assertTrue(DeviceUpdates.warns(d));
    assertEquals("34 versions behind", DeviceUpdates.stateLine(d));
    assertEquals("Version 2.1.135 · 34 versions behind\nNewer versions have been out for 3 days", DeviceUpdates.lines(d, NOW));
    assertEquals("MacBook Pro", DeviceUpdates.title(d));
  }

  @Test public void durationsNotDates () {
    assertEquals("less than an hour", DeviceUpdates.duration(59 * 60));
    assertEquals("1 hour", DeviceUpdates.duration(3600));
    assertEquals("23 hours", DeviceUpdates.duration(DAY - 1));
    assertEquals("1 day", DeviceUpdates.duration(DAY));
    assertEquals("34 days", DeviceUpdates.duration(34 * DAY + 7));
    assertEquals("less than an hour", DeviceUpdates.duration(-5)); // a clock ahead of the server's
  }

  @Test public void oneVersionBehind () throws Exception {
    DeviceUpdates.Device d = one(device(3, "Mac", "mac", true, "2.1.171", "2.1.172", 1, NOW - 2 * DAY, "stuck"));
    assertEquals("1 version behind", DeviceUpdates.stateLine(d));
    assertEquals("A newer version has been out for 2 days", DeviceUpdates.outFor(d, NOW));
    assertEquals("This phone is 1 version behind.", DeviceUpdates.selfLine(d));
  }

  @Test public void unknownSaysItsVersionOrThatItNeverSaid () throws Exception {
    assertEquals("Version 1.4.0", DeviceUpdates.lines(one(device(70, "iPhone", "ios", false, "1.4.0", null, 0, 0, "unknown")), NOW));
    assertEquals("Version not reported", DeviceUpdates.lines(one(device(71, null, "android", false, null, "2.1", 0, 0, "unknown")), NOW));
    assertEquals("Android phone", DeviceUpdates.title(one(device(71, null, "android", false, null, "2.1", 0, 0, "unknown"))));
    DeviceUpdates.Device noVersion = one(device(72, "Tab", "android", false, "-dev", "2.1", 0, 0, "unknown"));
    assertEquals("Version not reported", DeviceUpdates.versionLine(noVersion));
    assertEquals("Version not reported", DeviceUpdates.lines(noVersion, NOW));
    assertEquals("Up to date", DeviceUpdates.lines(one(device(73, "Tab", "android", false, null, "2.1", 0, 0, "current")), NOW));
  }

  @Test public void neverSaysStuck () throws Exception {
    String[] states = {"current", "behind", "stuck", "unknown", "stuck-ish", null};
    for (String state : states) {
      for (int behind : new int[] {0, 1, 34}) {
        for (boolean self : new boolean[] {false, true}) {
          JSONObject j = device(9, null, "mac", self, behind == 0 ? null : "2.1.1", "2.1.172", behind, NOW - 4 * DAY, state == null ? "" : state)
            .put("update", new JSONObject().put("problem", "stuck_on_old_version").put("pending", true));
          DeviceUpdates.Device d = one(j);
          List<String> words = new ArrayList<>();
          words.add(DeviceUpdates.title(d));
          words.add(DeviceUpdates.lines(d, NOW));
          words.add(String.valueOf(DeviceUpdates.stateLine(d)));
          words.add(DeviceUpdates.selfLine(d));
          words.add(DeviceUpdates.selfDetail(d, NOW));
          words.add(String.valueOf(DeviceUpdates.problem(d)));
          for (String w : words) assertFalse(state + ": " + w, w.toLowerCase(Locale.ROOT).contains("stuck"));
        }
      }
    }
  }

  /** The page's own literals: the only "stuck" is the wire value the parser reads. */
  @Test public void noStuckInThePagesText () throws Exception {
    File root = UpdatesWordsTest.root();
    String[] sources = {
      "sus/src/main/java/me/jagajaga/suslik/core/DeviceUpdates.java",
      "sus/src/main/java/me/jagajaga/suslik/core/UpdateCheckReport.java",
      "app/src/main/java/me/jagajaga/suslik/settings/SusAppPages.kt",
      "app/src/main/java/me/jagajaga/suslik/settings/SusSettingsController.kt",
    };
    Pattern literal = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
    List<String> hits = new ArrayList<>();
    for (String s : sources) {
      File f = new File(root, s);
      assertTrue("moved? " + s, f.isFile());
      List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
      for (int i = 0; i < lines.size(); i++) {
        Matcher m = literal.matcher(lines.get(i));
        while (m.find()) {
          String t = m.group(1);
          if (t.toLowerCase(Locale.ROOT).contains("stuck") && !t.equals("stuck")) hits.add(s + ":" + (i + 1) + " " + t);
        }
      }
    }
    assertEquals(new ArrayList<String>(), hits);
  }

  // ------------------------------------------------------------------ this phone's own warning

  @Test public void selfWarningOnlyForThisPhoneFarBehind () throws Exception {
    JSONObject mac = device(63, "MacBook Pro", "mac", false, "2.1.135", "2.1.172", 34, NOW - 3 * DAY, "stuck");
    JSONObject phoneBehind = device(1, "Pixel 8", "android", true, "2.1.170", "2.1.172", 2, NOW - 3600, "behind");
    assertNull(DeviceUpdates.selfWarning(Updates.parse(answer(new JSONArray().put(mac).put(phoneBehind))).devices));
    JSONObject phoneStuck = device(1, "Pixel 8", "android", true, "2.1.150", "2.1.172", 12, NOW - 4 * DAY, "stuck")
      .put("update", new JSONObject().put("checkedAt", NOW - 60).put("problem", UpdateCheckReport.CANT_INSTALL).put("pending", true));
    DeviceUpdates.Device d = DeviceUpdates.selfWarning(Updates.parse(answer(new JSONArray().put(mac).put(phoneStuck))).devices);
    assertNotNull(d);
    assertTrue(d.self);
    assertEquals("This phone is 12 versions behind.", DeviceUpdates.selfLine(d));
    assertEquals("Newer versions have been out for 4 days\n" + UpdateCheckReport.CANT_INSTALL, DeviceUpdates.selfDetail(d, NOW));
  }

  @Test public void problemsInPlainWords () throws Exception {
    JSONObject d = device(1, "P", "android", true, "1", "2", 3, NOW - DAY, "stuck");
    assertEquals("The last update check failed", DeviceUpdates.problem(one(d.put("update", new JSONObject().put("problem", "check_failed")))));
    assertEquals("Automatic update checks are off", DeviceUpdates.problem(one(d.put("update", new JSONObject().put("problem", "off")))));
    assertEquals("Its last update check reported a problem", DeviceUpdates.problem(one(d.put("update", new JSONObject().put("problem", "sparkle_err")))));
    assertEquals("Update check failed: no network", DeviceUpdates.problem(one(d.put("update", new JSONObject().put("problem", "update check failed: no network")))));
    assertNull(DeviceUpdates.problem(one(d.put("update", new JSONObject().put("problem", JSONObject.NULL)))));
    assertNull(DeviceUpdates.problem(one(d.put("update", JSONObject.NULL))));
    assertEquals("Newer versions have been out for 1 day", DeviceUpdates.selfDetail(one(d), NOW)); // no problem line
  }

  // ------------------------------------------------------------------ the page (Kotlin: read as source)

  /**
   * Settings ▸ Updates opens with this phone's own warning and its install button, then the server, then Your devices;
   * the button runs the app's update flow; Settings' Updates row says it too.
   */
  @Test public void thePageShowsThem () throws Exception {
    File root = UpdatesWordsTest.root();
    String page = new String(Files.readAllBytes(new File(root, "app/src/main/java/me/jagajaga/suslik/settings/SusAppPages.kt").toPath()), StandardCharsets.UTF_8);
    int warning = page.indexOf("    addSelfWarning()\n"), server = page.indexOf("    addServer()\n"), devices = page.indexOf("    addDevices()\n");
    assertTrue("own warning first: " + warning + " " + server, warning > 0 && warning < server);
    assertTrue("devices after the server: " + devices, devices > server);
    assertTrue(page.contains("DeviceUpdates.selfWarning(server?.devices)"));
    assertTrue(page.contains("R.id.btn_suslikUpdateInstall -> installUpdate()"));
    assertTrue(page.contains("else -> SusUpdater.check(this, true)"));
    assertTrue(page.contains("DeviceUpdates.lines(d, "));
    String root2 = new String(Files.readAllBytes(new File(root, "app/src/main/java/me/jagajaga/suslik/settings/SusSettingsController.kt").toPath()), StandardCharsets.UTF_8);
    assertTrue(root2.contains("selfBehind = me.jagajaga.suslik.core.DeviceUpdates.selfWarning(u?.devices)"));
  }

  // ------------------------------------------------------------------ demo

  @Test public void demoHasAFarBehindMacAndThisPhone () throws Exception {
    for (DemoUpdates.Variant v : DemoUpdates.Variant.values()) {
      List<DeviceUpdates.Device> list = Updates.parse(DemoUpdates.json(v, "2.1.4", NOW * 1000L).toString()).devices;
      assertTrue(v.name(), list.get(0).self);
      boolean mac = false;
      for (DeviceUpdates.Device d : list) mac |= "mac".equals(d.platform) && d.state == DeviceUpdates.State.STUCK && d.behind == 34;
      assertTrue(v.name(), mac);
      assertEquals(v.name(), v == DemoUpdates.Variant.BEHIND, DeviceUpdates.selfWarning(list) != null);
    }
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The one extension standard's model (spec section 6, suslik docs/API.md "Extensions"): GET /api/v1/connect's
 * extensions[], accounts[], destinations[] and backup, read into kinds the screens switch on. The answer it reads
 * (test resources connect/extensions-answer.json, invented ids) is checked against the server's strict shape
 * (connect/extension.schema.json, the server's tests/fixtures/extensions/api/extension.schema.json copied by
 * scripts/sync-catalog.sh), so this reads what the server really answers. The bundled catalogue and enums are the
 * server's generated connectors/catalog.json and connectors/enums.json, copied by the same script.
 */
public class ExtensionsTest {
  static JSONObject answer () {
    return new JSONObject(ExtensionShape.resource("/connect/extensions-answer.json"));
  }

  @Test public void theFixtureAnswerIsTheServersShape () {
    JSONObject a = answer();
    assertEquals(new ArrayList<String>(), ExtensionShape.overview(a));
    JSONArray list = a.getJSONArray("extensions");
    for (int i = 0; i < list.length(); i++) assertEquals(new ArrayList<String>(), ExtensionShape.extension(list.get(i)));
    // and the validator can fail: a field the shape does not have, a state it does not list
    JSONObject wrong = new JSONObject(list.getJSONObject(0).toString()).put("surprise", 1).put("state", "sleeping");
    assertEquals(2, ExtensionShape.extension(wrong).size());
  }

  @Test public void readsEveryFieldOfAnExtension () {
    Extensions x = Extensions.parse(answer());
    assertNotNull(x);
    assertFalse(x.bundled);
    List<String> ids = new ArrayList<>();
    for (Extensions.Extension e : x.extensions) ids.add(e.id);
    assertEquals("the server's order, as it is", Arrays.asList("example-chat", "example-mail", "my-weather", "example-notes"), ids);

    Extensions.Extension c = x.get("example-chat");
    assertEquals("Example chat account", c.title);
    assertEquals("Copies your chats every night and adds them to memory.", c.blurb);
    assertEquals("send", c.iconMaterial);
    assertEquals("builtin", c.source);
    assertFalse(c.isCustom());
    assertNull(c.account);
    assertEquals(Integer.valueOf(5), c.order);
    assertEquals(Arrays.asList(Extensions.Facet.RUNS, Extensions.Facet.MEMORY, Extensions.Facet.BACKUP), c.facets);
    assertTrue(c.has(Extensions.Facet.BACKUP));
    assertEquals(Extensions.State.CONNECTED, c.state);
    assertEquals("Last copy 12:04, 38 chats", c.detail);
    assertTrue(c.on);
    assertTrue(c.needs.isEmpty());
    assertEquals(1, c.ways.size());
    assertEquals(Extensions.AuthKind.DEVICE_LINK, c.ways.get(0).kind);
    assertEquals("Link Suslik as a device", c.ways.get(0).label);
    assertEquals(2, c.ways.get(0).steps.size());
    assertEquals(Extensions.AuthKind.DEVICE_LINK, c.kind());
    assertNull(c.login);
    assertEquals(1, c.accounts.size());
    assertEquals("personal", c.accounts.get(0).label);
    assertEquals("Ann Example", c.accounts.get(0).name);
    assertEquals(2, c.stores.size());
    assertTrue(c.stores.get(0).sealed);
    assertFalse(c.stores.get(1).sealed);
    assertEquals(2, c.runs.size());
    Extensions.Run copy = c.runs.get(0);
    assertEquals("backup", copy.id);
    assertEquals(Extensions.Role.COPY, copy.role);
    assertEquals(1764331440L, copy.last.at);
    assertTrue(copy.last.ok);
    assertEquals(1764417600L, copy.next);
    assertNull(c.runs.get(1).last);
    assertEquals(0, c.runs.get(1).next);
    assertEquals("example-chat", c.memory.source);
    assertTrue(c.memory.on);
    assertEquals(41210, c.memory.episodes);
    assertTrue(c.backup.on);
    assertEquals("daily", c.backup.schedule);
    assertEquals(1764303000L, c.backup.last.at);
    assertEquals(Arrays.asList("disk", "s3-main"), c.backup.destinations);
    assertEquals(1, c.settings.size());
    assertEquals("EXAMPLE_CHAT_SELF_ID", c.settings.get(0).key);
    assertEquals("digits", c.settings.get(0).type);
    assertEquals("1234567", c.settings.get(0).value);
    assertEquals(Arrays.asList("signin", "off", "copy-now"), c.actions);
    assertTrue(c.offers(Extensions.SIGNIN));
    assertTrue(c.offers(Extensions.OFF));
    assertFalse(c.offers(Extensions.ON));
    assertEquals("a run's action is <role>-now", Arrays.asList(copy), c.runsNow());

    Extensions.Extension m = x.get("example-mail");
    assertNull("no icon", m.iconMaterial);
    assertEquals("example-cloud", m.account);
    assertNull(m.order);
    assertEquals(Extensions.State.NEEDS_SIGNIN, m.state);
    assertEquals(1, m.needs.size());
    assertEquals("EXAMPLE_MAIL_CLIENT_ID", m.needs.get(0).key);
    assertEquals("Example mail client ID", m.needs.get(0).label);
    assertEquals(Extensions.AuthKind.OAUTH2, m.kind());
    assertTrue("the owner's own client: the guided setup", m.ways.get(0).ownerClient);
    assertEquals(Arrays.asList("client", "redirects", "apis"), m.ways.get(0).checkNames());
    assertEquals("a check is drawn by its label", "Your client is saved", m.ways.get(0).checks.get(0).label);
    assertFalse("absent: not an owner client", m.ways.get(1).ownerClient);
    assertTrue(m.ways.get(1).checks.isEmpty());
    assertTrue(m.ways.get(1).keys.isEmpty());
    assertTrue(m.ways.get(1).inputs.isEmpty());
    assertEquals(2, m.ways.get(1).fields.size());
    assertTrue(m.ways.get(1).fields.get(1).secret);
    assertTrue(m.ways.get(1).fields.get(1).accepts("abcdefghij0123456789"));
    assertNotNull(m.login);
    assertEquals(Extensions.AuthKind.OAUTH2, m.login.kind);
    assertEquals(Extensions.LoginState.OPEN_URL, m.login.state);
    assertEquals("https://auth.example.com/authorize?state=abc", m.login.url);
    assertNull(m.memory);
    assertNull(m.backup);

    Extensions.Extension w = x.get("my-weather");
    assertTrue(w.isCustom());
    assertEquals(Extensions.State.LATE, w.state);
    assertNull("a run without a role", w.runs.get(0).role);
    assertFalse(w.runs.get(0).last.ok);
    assertEquals(12, w.memory.ready);
    assertEquals("no ways and a switch: needs nothing", Extensions.AuthKind.NONE, w.kind());

    Extensions.Extension n = x.get("example-notes");
    assertEquals("a keys extension has a keys way", Extensions.AuthKind.KEYS, n.kind());
    assertEquals(Arrays.asList("EXAMPLE_NOTES_KEY"), n.way(Extensions.AuthKind.KEYS).keys);
    assertEquals("Example notes API key", n.needs.get(0).label);
    assertFalse("its keys are set in Secrets: no sign-in", n.offers(Extensions.SIGNIN));

    assertEquals(1, x.accounts.size());
    Extensions.Account g = x.accounts.get(0);
    assertEquals("example-cloud", g.id);
    assertEquals(Extensions.State.CONNECTED, g.state);
    assertEquals(Arrays.asList("work"), g.labels);
    assertEquals(Arrays.asList("example-mail"), g.extensions);
    assertEquals(1, x.destinations.size());
    assertEquals("hard_drive", x.destinations.get(0).iconMaterial);
    assertEquals(Extensions.State.OFF, x.destinations.get(0).state);
    assertTrue(x.backup.keyExported);
    assertFalse(x.backup.offServer);
    assertEquals(1764303000L, x.backup.last.at);
  }

  @Test public void anOlderServerHasNoExtensions () {
    JSONObject a = answer();
    a.remove("extensions");
    assertNull("the old connections and more fields are read instead", Extensions.parse(a));
    assertNull(Extensions.parse(null));
    assertNull(Extensions.parse(new JSONObject().put("extensions", "not a list")));
  }

  @Test public void aValueTheAppDoesNotKnowIsUnknown () {
    JSONObject a = answer();
    JSONObject e = a.getJSONArray("extensions").getJSONObject(0);
    e.put("state", "teleporting").put("facets", new JSONArray().put("runs").put("hologram"));
    e.getJSONObject("signin").getJSONArray("ways").getJSONObject(0).put("kind", "carrier-pigeon");
    e.getJSONArray("runs").getJSONObject(0).put("role", "polish");
    Extensions.Extension x = Extensions.parse(a).get("example-chat");
    assertEquals(Extensions.State.UNKNOWN, x.state);
    assertEquals("an unknown state is drawn as unavailable", Extensions.State.UNAVAILABLE, x.state.drawn());
    assertEquals(Extensions.State.CONNECTED.drawn(), Extensions.State.CONNECTED);
    assertEquals(Arrays.asList(Extensions.Facet.RUNS, Extensions.Facet.UNKNOWN), x.facets);
    assertEquals(Extensions.AuthKind.UNKNOWN, x.ways.get(0).kind);
    assertEquals("carrier-pigeon", x.ways.get(0).wire);
    assertEquals(Extensions.AuthKind.UNKNOWN, x.kind());
    assertEquals(Extensions.Role.UNKNOWN, x.runs.get(0).role);
    assertEquals(Extensions.AuthKind.UNKNOWN, Extensions.AuthKind.of(null));
    assertEquals(Extensions.AuthKind.UNKNOWN, Extensions.AuthKind.of("NONE"));
  }

  @Test public void theLeastExtensionParsesAndIsNoKind () {
    Extensions.Extension e = Extensions.extension(new JSONObject().put("id", "x"));
    assertNotNull(e);
    assertEquals("x", e.title);
    assertEquals("no ways, no switch: unknown, never keys", Extensions.AuthKind.UNKNOWN, e.kind());
    assertEquals(Extensions.State.UNKNOWN, e.state);
    assertEquals(Extensions.State.UNAVAILABLE, e.state.drawn());
    assertTrue(e.ways.isEmpty() && e.needs.isEmpty() && e.actions.isEmpty() && e.runs.isEmpty());
    assertNull(e.login);
    assertNull(e.memory);
    assertNull(e.order);
    JSONObject unknownFirst = new JSONObject().put("id", "y").put("signin", new JSONObject().put("ways", new JSONArray()
      .put(new JSONObject().put("kind", "carrier-pigeon")).put(new JSONObject().put("kind", "token"))));
    assertEquals("the first way whose kind is known", Extensions.AuthKind.TOKEN, Extensions.extension(unknownFirst).kind());
    Extensions.Way w = Extensions.extension(unknownFirst).ways.get(1);
    assertTrue(w.keys.isEmpty() && w.checks.isEmpty() && w.inputs.isEmpty() && w.fields.isEmpty());
    assertFalse(w.ownerClient);
  }

  @Test public void theCopyingToolsClientIsCaughtHere () {
    JSONObject j = new JSONObject().put("id", "dropbox-files").put("signin", new JSONObject().put("ways", new JSONArray()
      .put(new JSONObject().put("kind", "oauth2").put("client", "rclone")).put(new JSONObject().put("kind", "oauth2").put("client", "owner"))
      .put(new JSONObject().put("kind", "oauth2"))));
    Extensions.Extension e = Extensions.extension(j);
    assertTrue("its answer comes to this phone", e.ways.get(0).catches && !e.ways.get(0).ownerClient);
    assertTrue("the owner's own client is the guided setup", e.ways.get(1).ownerClient && !e.ways.get(1).catches);
    assertFalse("a server's own sign-in ends on the server", e.ways.get(2).catches || e.ways.get(2).ownerClient);
  }

  @Test public void aDeviceLinkWayReadsItsInputs () {
    JSONObject j = new JSONObject().put("id", "z").put("signin", new JSONObject().put("ways", new JSONArray().put(new JSONObject()
      .put("kind", "device-link").put("label", "Link").put("inputs", new JSONArray()
        .put(new JSONObject().put("name", "password").put("label", "Two-step password").put("secret", true))
        .put(new JSONObject().put("label", "no name"))))));
    Extensions.Way w = Extensions.extension(j).ways.get(0);
    assertEquals(1, w.inputs.size());
    assertEquals("password", w.inputs.get(0).name);
    assertTrue(w.inputs.get(0).secret);
  }

  /** The server's sign-in progress fixture (connect/logins.json, a copy of its tests/fixtures/extensions/api/logins.json). */
  @Test public void readsTheServersLogins () {
    JSONObject f = new JSONObject(ExtensionShape.resource("/connect/logins.json"));
    JSONArray valid = f.getJSONArray("valid");
    for (int i = 0; i < valid.length(); i++) {
      assertEquals(new ArrayList<String>(), ExtensionShape.problems(valid.get(i), ExtensionShape.def("login"), "$"));
      Extensions.Login l = Extensions.login(valid.getJSONObject(i));
      assertTrue(valid.getJSONObject(i).toString(), l.state != Extensions.LoginState.UNKNOWN);
      assertTrue(l.kind != Extensions.AuthKind.UNKNOWN);
    }
    Extensions.Login qr = Extensions.login(valid.getJSONObject(2));
    assertEquals(Extensions.LoginState.QR, qr.state);
    assertEquals("the fixture's link, kept", valid.getJSONObject(2).getString("link"), qr.link);
    assertFalse(qr.link.isEmpty());
    assertNull("5 x 5 is not a real code (21 to 177)", qr.qr);
    assertEquals("", Extensions.login(valid.getJSONObject(3)).link);
    Extensions.Login in = Extensions.login(valid.getJSONObject(4));
    assertEquals(Extensions.LoginState.INPUT, in.state);
    assertEquals("password", in.input.name);
    assertEquals("Two-step password", in.input.label);
    assertTrue(in.input.secret);
    assertEquals(Extensions.LoginState.DONE, Extensions.login(valid.getJSONObject(5)).state);
    JSONArray invalid = f.getJSONArray("invalid");
    for (int i = 0; i < invalid.length(); i++) {
      assertFalse(ExtensionShape.problems(invalid.get(i), ExtensionShape.def("login"), "$").isEmpty());
      assertNotNull("read safely all the same", Extensions.login(invalid.getJSONObject(i)));
    }
    assertEquals(Extensions.LoginState.UNKNOWN, Extensions.login(invalid.getJSONObject(0)).state);
    assertEquals("not a link", "", Extensions.login(invalid.getJSONObject(3)).link);
  }

  @Test public void aLoginsCodeLinkAndExpiryAreReadSafely () {
    JSONArray rows = new JSONArray();
    for (String r : DemoConnect.qrRows()) rows.put(r);
    JSONObject l = new JSONObject().put("kind", "device-link").put("state", "qr").put("detail", "").put("fields", new JSONArray())
      .put("qr", new JSONObject().put("size", 25).put("rows", rows)).put("link", "tg://login?token=Abc123").put("expires", 1764331500L);
    Extensions.Login x = Extensions.login(l);
    assertEquals(25, x.qr.length);
    assertEquals("tg://login?token=Abc123", x.link);
    assertEquals(1764331500L, x.expires);
    l.remove("qr");
    l.put("rows", rows);
    assertEquals("a bare rows beside it is read too", 25, Extensions.login(l).qr.length);
    l.remove("expires");
    assertEquals(0, Extensions.login(l).expires);
    assertNull(Extensions.login(l).input);
    for (String bad : new String[] {"tg://login?token=a b", "tg://login?token=a\u0007b", "tg://login?token=a\u200Bb", "login?token=ab", "TG://x", ""}) {
      l.put("link", bad);
      assertEquals(bad, "", Extensions.login(l).link);
    }
    l.put("rows", new JSONArray().put("101").put("010"));
    assertNull("not square", Extensions.login(l).qr);
  }

  @Test public void anExtensionWithoutAnIdIsSkipped () {
    JSONObject a = answer();
    a.getJSONArray("extensions").getJSONObject(1).remove("id");
    assertEquals(3, Extensions.parse(a).extensions.size());
  }

  @Test public void aLoginAddressIsHttpsOnly () {
    JSONObject a = answer();
    a.getJSONArray("extensions").getJSONObject(1).getJSONObject("signin").getJSONObject("login").put("url", "http://auth.example.com/x");
    assertEquals("", Extensions.parse(a).get("example-mail").login.url);
  }

  /** enums.json is the server's (connectors/schema.json $defs), and each value is a constant here, in its order. */
  @Test public void theEnumsAreTheServers () {
    JSONObject enums = new JSONObject(ExtensionShape.resource("/connect/enums.json"));
    assertEquals(wires(Extensions.AuthKind.values()), strings(enums.getJSONArray("authKind")));
    assertEquals(wires(Extensions.Facet.values()), strings(enums.getJSONArray("facet")));
    assertEquals(wires(Extensions.State.values()), strings(enums.getJSONArray("state")));
    assertEquals(wires(Extensions.Role.values()), strings(enums.getJSONArray("role")));
    for (String name : new String[] {"authKind", "facet", "state", "role"}) {
      assertEquals("the shape fixture's " + name, strings(enums.getJSONArray(name)), strings(ExtensionShape.def(name).getJSONArray("enum")));
    }
    for (Extensions.AuthKind k : Extensions.AuthKind.values()) if (k != Extensions.AuthKind.UNKNOWN) assertEquals(k, Extensions.AuthKind.of(k.wire));
    for (Extensions.State s : Extensions.State.values()) if (s != Extensions.State.UNKNOWN) assertEquals(s, Extensions.State.of(s.wire));
  }

  @Test public void theBundledCatalogueIsTheServersEveryOneOff () {
    JSONObject file = new JSONObject(ExtensionShape.resource("/connect/catalog.json"));
    assertEquals("connectors/catalog.json version", 1, file.getInt("v"));
    Extensions b = Extensions.bundled();
    assertNotNull("connect/catalog.json ships with the app", b);
    assertTrue(b.bundled);
    JSONArray list = file.getJSONArray("extensions");
    assertTrue(list.length() > 0);
    assertEquals(list.length(), b.extensions.size());
    for (int i = 0; i < list.length(); i++) {
      assertEquals(new ArrayList<String>(), ExtensionShape.extension(list.get(i)));
      Extensions.Extension e = b.extensions.get(i);
      assertEquals(list.getJSONObject(i).getString("id"), e.id);
      assertFalse(e.id + ": the bundle holds no sign-in", e.on);
      assertNull(e.login);
      assertTrue(e.accounts.isEmpty());
      for (Extensions.Way w : e.ways) assertTrue(e.id + ": a kind the app knows", w.kind != Extensions.AuthKind.UNKNOWN);
      assertTrue(e.id + ": a state the app knows", e.state != Extensions.State.UNKNOWN);
    }
    assertEquals(file.getJSONArray("accounts").length(), b.accounts.size());
    assertEquals(file.getJSONArray("destinations").length(), b.destinations.size());
    assertNull("the catalogue has no backup summary", b.backup);
  }

  @Test public void theOldBundledCatalogueStaysForTheOldPath () {
    assertNotNull("connect/more-legacy.json (the old shape) feeds bundledMore", Connect.bundledMore());
  }

  private static List<String> wires (Enum<?>[] values) {
    List<String> out = new ArrayList<>();
    for (Enum<?> v : values) {
      String w = v instanceof Extensions.AuthKind ? ((Extensions.AuthKind) v).wire : v instanceof Extensions.Facet ? ((Extensions.Facet) v).wire
        : v instanceof Extensions.State ? ((Extensions.State) v).wire : ((Extensions.Role) v).wire;
      if (w != null) out.add(w);
    }
    return out;
  }

  private static List<String> strings (JSONArray a) {
    List<String> out = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
    return out;
  }

  /** The server's newer fields: checks {name, label} (a bare name tolerated, drawn as "Setup check", never by its name), an embedded-web way's url and cookie, reads and link. */
  @Test public void readsChecksTheWebWayAndTheHeadersLink () {
    JSONObject j = new JSONObject().put("id", "x-sample").put("title", "Sample")
      .put("reads", "Reads a sample; changes nothing.")
      .put("link", new JSONObject().put("title", "Create the app").put("url", "https://example.com/new"))
      .put("signin", new JSONObject().put("login", JSONObject.NULL).put("ways", new JSONArray()
        .put(new JSONObject().put("kind", "oauth2").put("label", "Own").put("client", "owner")
          .put("checks", new JSONArray().put(new JSONObject().put("name", "client").put("label", "Your client is saved")).put("apis")
            .put(new JSONObject().put("name", "redirects").put("label", ""))))
        .put(new JSONObject().put("kind", "embedded-web").put("label", "Web").put("url", "https://accounts.example.com/in").put("cookie", "SID.x"))
        .put(new JSONObject().put("kind", "embedded-web").put("label", "Bad").put("url", "http://accounts.example.com/in").put("cookie", "a b"))));
    Extensions.Extension e = Extensions.extension(j);
    assertEquals("Reads a sample; changes nothing.", e.reads);
    assertEquals("Create the app", e.link.title);
    assertEquals("https://example.com/new", e.link.url);
    Extensions.Way own = e.ways.get(0);
    assertEquals(Arrays.asList("client", "apis", "redirects"), own.checkNames());
    assertEquals("Your client is saved", own.checks.get(0).label);
    assertEquals("a bare name is never drawn", "Setup check", own.checks.get(1).label);
    assertEquals("nor is a name without its label", "Setup check", own.checks.get(2).label);
    assertEquals("https://accounts.example.com/in", e.ways.get(1).url);
    assertEquals("SID.x", e.ways.get(1).cookie);
    assertEquals("https only", "", e.ways.get(2).url);
    assertEquals("a cookie name as the schema allows", "", e.ways.get(2).cookie);
    assertEquals("", Extensions.extension(new JSONObject().put("id", "x-two")).reads);
    assertNull(Extensions.extension(new JSONObject().put("id", "x-two")).link);
    assertNull("https only", Extensions.extension(new JSONObject().put("id", "x-two").put("link", new JSONObject().put("title", "t").put("url", "http://example.com"))).link);
  }
}

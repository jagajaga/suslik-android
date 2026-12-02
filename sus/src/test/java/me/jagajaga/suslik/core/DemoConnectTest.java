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
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The demo's extensions (DemoExtensions behind DemoConnect): extensions[] built from the bundled catalogue, and one
 * state machine per sign-in kind, each driven through the demo transport as the app drives the server. Extensions are
 * picked by kind, never by id; every answer is checked against the server's strict shape.
 */
public class DemoConnectTest {
  private final AtomicLong now = new AtomicLong(1_770_000_000_000L);
  private SecretsClient c;

  @Before public void clock () {
    DemoConnect.clock = now::get;
    DemoSecrets.clock = now::get;
    DemoConnect.everyKind = false;
    DemoConnect.allBuilt = false;
    DemoConnect.INSTANCE.reset();
    DemoSecrets.INSTANCE.reset();
    c = new SecretsClient(DemoConnect.INSTANCE, "offline");
  }

  @After public void restore () {
    DemoConnect.clock = System::currentTimeMillis;
    DemoSecrets.clock = System::currentTimeMillis;
    DemoConnect.everyKind = false;
    DemoConnect.allBuilt = false;
    DemoConnect.INSTANCE.reset();
    DemoSecrets.INSTANCE.reset();
  }

  private JSONObject overview () {
    JSONObject a = c.get(Connect.BASE).json();
    assertNotNull(a);
    List<String> bad = ExtensionShape.overview(a);
    assertEquals("GET /api/v1/connect is the server's shape", new ArrayList<String>(), bad);
    return a;
  }

  private Extensions.Extension ext (String id) {
    return Extensions.parse(overview()).get(id);
  }

  /** The first extension whose sign-in kind is [k]; null when the demo lists none. */
  private Extensions.Extension ofKind (Extensions.AuthKind k) {
    for (Extensions.Extension e : Extensions.parse(overview()).extensions) if (e.kind() == k) return e;
    return null;
  }

  private Extensions.Extension answer (SecretsClient.Result r) {
    assertTrue(r.problem == null ? "" : r.problem.code + ": " + r.problem.message, r.ok());
    JSONObject j = r.json();
    assertEquals(new ArrayList<String>(), ExtensionShape.extension(j));
    return Extensions.extension(j);
  }

  private String ext (Extensions.Extension e, String rest) {
    return Connect.BASE + "/ext/" + e.id + rest;
  }

  /**
   * A module he installed himself (server: connectors_registry.owner_entries) comes only in more.connectors, as a form
   * with no way in: Your connectors keeps it with the old row (in use, not dropped for want of an extension), its sheet
   * is the old one with no form or Connect, and the row says the server's "Running · installed by you".
   */
  @Test public void anOwnerModuleIsListedReadOnlyWithTheServersState () {
    Connect.Overview o = Connect.overview(overview());
    Connect.Connector m = o.more.get(DemoConnect.OWNER_MODULE);
    assertNotNull(m);
    assertNull("not one of the extensions", o.extension(m.id));
    assertFalse(m.isCustom());
    assertTrue(m.isConnected());
    assertTrue("no way in", m.ways().isEmpty());
    assertFalse(m.offersSignIn());
    assertTrue("no form", m.fields.isEmpty());
    assertEquals("Running · installed by you", m.detail);
    assertFalse("the old sheet, not the extension sheet", ExtensionSheet.usesSheet(o, m.id));
    boolean listed = false;
    for (Connect.Connector c : ExtensionSheet.oldInUse(o)) listed |= c.id.equals(m.id);
    assertTrue("Your connectors lists it", listed);
    boolean offered = false;
    for (Connect.Connector c : ExtensionSheet.oldOnly(o, o.more.catalog())) offered |= c.id.equals(m.id);
    assertTrue("Add a service lists it", offered);
    Connect.Connector off = o.more.get(DemoConnect.OWNER_MODULE_OFF);
    assertFalse(off.on);
    assertFalse("off: not in use", off.isInUse());
    assertEquals("the server's sentence, not a bare Off", "Off · installed by you", off.detail);
  }

  /**
   * A module of his that stopped answering (server: scripts/liveness.py gave up): failed, its sentence says to tap
   * Restart, restartable; POST …/:id/restart answers {ok, restarted} and it is running again a moment later. A module
   * that is off offers no Restart, and an id nothing runs under is 404.
   */
  @Test public void aHungModuleOffersRestartAndRunsAgainAfterIt () {
    Connect.Connector m = Connect.overview(overview()).more.get(DemoConnect.OWNER_MODULE_HUNG);
    assertNotNull(m);
    assertEquals("failed", m.state);
    assertTrue(m.restartable);
    assertTrue(m.detail.contains("Tap Restart"));
    assertTrue("Your connectors lists it (failed)", m.isInUse());
    assertFalse("off: no Restart", Connect.overview(overview()).more.get(DemoConnect.OWNER_MODULE_OFF).restartable);
    assertEquals("/api/v1/connect/homelab/restart", Connect.restartPath(m.id));
    SecretsClient.Result r = c.post(Connect.restartPath(m.id), "{}");
    assertTrue(r.ok());
    assertEquals("homelab-mcp", r.json().getJSONArray("restarted").getString(0));
    assertEquals("not back at once", "failed", Connect.overview(overview()).more.get(m.id).state);
    now.addAndGet(DemoConnect.RESTART_MS);
    Connect.Connector back = Connect.overview(overview()).more.get(m.id);
    assertTrue(back.isConnected());
    assertEquals("Running · installed by you", back.detail);
    SecretsClient.Result none = c.post(Connect.restartPath("nothing-here"), "{}");
    assertFalse(none.ok());
    assertEquals("unknown", none.problem.code);
  }

  @Test public void theExtensionsAreTheBundledCataloguesInItsOrder () {
    JSONObject a = overview();
    assertNotNull("the old fields stay", a.optJSONArray("connections"));
    assertNotNull(a.optJSONObject("more"));
    Extensions bundled = Extensions.bundled();
    Extensions served = Extensions.parse(a);
    List<String> want = new ArrayList<>(), got = new ArrayList<>();
    for (Extensions.Extension e : bundled.extensions) want.add(e.id);
    for (Extensions.Extension e : served.extensions) got.add(e.id);
    assertEquals(want, got);
    assertFalse(served.bundled);
    assertNotNull(served.backup);
    for (Extensions.Extension e : served.extensions) assertFalse("no demo extension unless asked for: " + e.id, e.id.startsWith("demo-"));
  }

  @Test public void everyKindAddsOneDemoExtensionPerKind () {
    DemoConnect.everyKind = true;
    for (Extensions.AuthKind k : Extensions.AuthKind.values()) {
      if (k == Extensions.AuthKind.UNKNOWN) continue;
      Extensions.Extension e = ext("demo-" + k.wire);
      assertNotNull(k + " has its demo extension", e);
      assertEquals(k, e.kind());
      assertTrue(e.title.startsWith("Demo: "));
    }
  }

  @Test public void aDemoServiceWithNoSignInKeepsNone () {
    DemoConnect.everyKind = true;
    assertTrue("no way in, no sign-in to keep", ext("demo-none").stores.isEmpty());
    assertFalse("one that signs in says it is kept", ext("demo-token").stores.isEmpty());
  }

  @Test public void aDemoServiceWithKeysOnlyKeepsNoSignIn () {
    DemoConnect.everyKind = true;
    Extensions.Extension e = ext("demo-keys");
    assertTrue("keys are not a sign-in", e.stores.isEmpty());
    DemoSecrets.INSTANCE.markSet(e.needs.get(0).key, "ab12");
    e = ext("demo-keys");
    assertEquals(Extensions.State.CONNECTED, e.state);
    assertTrue("connected by a key: nobody signed in", e.accounts.isEmpty() && e.stores.isEmpty());
  }

  @Test public void noneSwitchesOnThenConnects () {
    DemoConnect.everyKind = true;
    Extensions.Extension e = ofKind(Extensions.AuthKind.NONE);
    assertEquals(Extensions.State.OFF, e.state);
    assertTrue(e.offers(Extensions.ON));
    Extensions.Extension x = answer(c.call("PUT", ext(e, ""), "{\"on\":true}"));
    assertEquals(Extensions.State.CONNECTING, x.state);
    now.addAndGet(DemoExtensions.STEP_MS);
    x = ext(e.id);
    assertEquals(Extensions.State.CONNECTED, x.state);
    assertTrue(x.on);
    assertTrue(x.offers(Extensions.OFF));
    assertTrue("on: its runs may start now", x.offers("sync-now"));
    assertTrue(c.post(ext(e, "/run/sync"), "{}").json().getBoolean("ok"));
    assertNotNull(ext(e.id).runs.get(0).last);
    x = answer(c.call("PUT", ext(e, ""), "{\"on\":false}"));
    assertEquals(Extensions.State.OFF, x.state);
    assertEquals("off: no run", "wrong_state", c.post(ext(e, "/run/sync"), "{}").problem.code);
    assertEquals("needs no sign-in", "bad_request", c.post(ext(e, "/signin"), "{\"way\":\"none\"}").problem.code);
  }

  @Test public void keysNeedsItsKeysUntilTheyAreSetAndIsNeverSwitched () {
    DemoConnect.everyKind = true;
    keys(ext("demo-keys"));
  }

  @Test public void theCataloguesKeysExtensionsNeedTheirWaysKeys () {
    int connected = 0;
    for (Extensions.Extension e : Extensions.parse(overview()).extensions) {
      if (e.kind() != Extensions.AuthKind.KEYS) continue;
      List<String> needs = new ArrayList<>();
      for (Extensions.Need n : e.needs) needs.add(n.key);
      assertEquals(e.id + " needs its keys way's keys", e.way(Extensions.AuthKind.KEYS).keys, needs);
      assertEquals("nothing set: off, its keys listed", Extensions.State.OFF, e.state);
      for (Extensions.Need n : e.needs) assertFalse(e.id + ": a label, not the variable", n.label.equals(n.key) || n.label.equals("key"));
      boolean any = false;
      for (Extensions.Need n : e.needs) {
        DemoSecrets.INSTANCE.markSet(n.key, "ab12");
        any |= DemoSecrets.INSTANCE.isSet(n.key);
      }
      if (any) {
        assertEquals(Extensions.State.CONNECTED, ext(e.id).state);
        connected++;
      }
    }
    assertTrue("one of the catalogue's keys extensions has a key in the demo's Secrets", connected > 0);
  }

  /** As the server's live view: off with every key in needs; on (connected) once any is set, the rest still listed. */
  private void keys (Extensions.Extension e) {
    assertEquals(Extensions.AuthKind.KEYS, e.kind());
    assertFalse("a keys way offers no sign-in", e.offers(Extensions.SIGNIN));
    assertEquals(Extensions.State.OFF, e.state);
    assertFalse(e.on);
    assertEquals("every key it declares", e.way(Extensions.AuthKind.KEYS).keys.size(), e.needs.size());
    assertTrue(e.needs.size() >= 2);
    assertFalse("never switched: no off", e.offers(Extensions.OFF));
    assertFalse(e.offers(Extensions.ON));
    assertEquals("bad_request", c.call("PUT", ext(e, ""), "{\"on\":false}").problem.code);
    assertEquals("bad_request", c.post(ext(e, "/signin"), "{\"way\":\"keys\"}").problem.code);
    DemoSecrets.INSTANCE.markSet(e.needs.get(0).key, "ab12");
    Extensions.Extension x = ext(e.id);
    assertEquals("one key set: on", Extensions.State.CONNECTED, x.state);
    assertTrue(x.on);
    assertEquals("the rest still listed", e.needs.size() - 1, x.needs.size());
    assertEquals(e.needs.get(1).key, x.needs.get(0).key);
    assertTrue("on: its runs may start now", x.offers("sync-now"));
    for (Extensions.Need n : e.needs) DemoSecrets.INSTANCE.markSet(n.key, "ab12");
    x = ext(e.id);
    assertEquals(Extensions.State.CONNECTED, x.state);
    assertTrue(x.needs.isEmpty());
    assertFalse(x.offers(Extensions.OFF));
    assertEquals("still never switched", "bad_request", c.call("PUT", ext(e, ""), "{\"on\":false}").problem.code);
    assertEquals("with its keys set, still keys", Extensions.AuthKind.KEYS, x.kind());
  }

  @Test public void tokenConnectsOnceThePastedTokenPasses () {
    Extensions.Extension e = ofKind(Extensions.AuthKind.TOKEN);
    assertNotNull("the catalogue has a token extension", e);
    tokenOrForm(signedOut(e), Extensions.AuthKind.TOKEN);
  }

  @Test public void formConnectsOnceTheFieldsPass () {
    Extensions.Extension e = ofKind(Extensions.AuthKind.FORM);
    assertNotNull("the catalogue has a form extension", e);
    tokenOrForm(signedOut(e), Extensions.AuthKind.FORM);
  }

  /** [e] with every account it starts with removed (the old demo's state it took): off, offering its sign-in. */
  private Extensions.Extension signedOut (Extensions.Extension e) {
    Extensions.Extension x = e;
    for (Extensions.Signed a : e.accounts) x = answer(c.call("DELETE", ext(e, "/accounts/" + a.label), null));
    assertEquals(Extensions.State.OFF, x.state);
    return x;
  }

  /**
   * A catalogue extension the old demo also lists starts where the old one stands (signed in with its accounts, or
   * not; its memory switch), so the demo's two answers agree; after the old one changes it follows again.
   */
  @Test public void theCataloguesExtensionsStartWhereTheOldDemoHasThem () {
    JSONObject a = overview();
    Extensions served = Extensions.parse(a);
    Connect.More more = Connect.overview(a).more;
    int signedIn = 0, compared = 0;
    for (Extensions.Extension e : served.extensions) {
      Connect.Connector old = more.get(e.id);
      if (old == null || e.kind() == Extensions.AuthKind.KEYS || e.kind() == Extensions.AuthKind.NONE) continue;
      compared++;
      assertEquals(e.id, old.isConnected(), e.on);
      assertEquals(e.id, old.isConnected() ? Extensions.State.CONNECTED : Extensions.State.OFF, e.state);
      List<String> want = new ArrayList<>(), got = new ArrayList<>();
      if (old.isConnected()) for (Connect.MoreAccount m : old.accounts) want.add(m.label);
      for (Extensions.Signed s : e.accounts) got.add(s.label);
      assertEquals(e.id, want, got);
      if (old.memory != null && e.memory != null) assertEquals(e.id + " memory", old.memory.on, e.memory.on);
      if (e.on) signedIn++;
    }
    assertTrue("the old demo lists some of them", compared >= 2);
    assertTrue("and has some signed in", signedIn >= 1);
    // the old demo's signed-out sheet capture: the extension follows it
    Set<String> before = new HashSet<>();
    for (Extensions.Extension e : served.extensions) if (e.on) before.add(e.id);
    DemoConnect.INSTANCE.ouraSignedOut();
    JSONObject b = overview();
    int followed = 0;
    for (Extensions.Extension e : Extensions.parse(b).extensions) {
      Connect.Connector old = Connect.overview(b).more.get(e.id);
      if (before.contains(e.id) && !e.on) {
        followed++;
        assertFalse(e.id, old.isConnected());
        assertTrue("signed out: its sign-in is offered", e.offers(Extensions.SIGNIN));
      }
    }
    assertEquals("exactly the one signed out there", 1, followed);
  }

  /**
   * The other way round: a sign-in finished on the extension's sheet signs the old demo's same service in too, so
   * Memory (which reads the old answer's connectors) lists it again.
   */
  @Test public void aSignInOnTheExtensionSignsTheOldDemoInToo () {
    DemoConnect.INSTANCE.ouraSignedOut();
    JSONObject a = overview();
    Extensions.Extension out = null;
    for (Extensions.Extension e : Extensions.parse(a).extensions) {
      Connect.Connector old = Connect.overview(a).more.get(e.id);
      if (old != null && !old.isConnected() && e.way(Extensions.AuthKind.OAUTH2) != null) out = e;
    }
    assertNotNull("the old demo's signed-out browser sign-in is an extension too", out);
    answer(c.post(ext(out, "/signin"), "{\"way\":\"oauth2\"}"));
    now.addAndGet(DemoExtensions.STEP_MS);
    assertEquals(Extensions.State.CONNECTED, ext(out.id).state);
    assertTrue("the old answer says it is signed in again", Connect.overview(overview()).more.get(out.id).isConnected());
  }

  @Test public void theDemoKindsTokenAndFormToo () {
    DemoConnect.everyKind = true;
    tokenOrForm(ext("demo-token"), Extensions.AuthKind.TOKEN);
    tokenOrForm(ext("demo-form"), Extensions.AuthKind.FORM);
  }

  private void tokenOrForm (Extensions.Extension e, Extensions.AuthKind k) {
    Extensions.Way w = e.way(k);
    assertTrue(e.offers(Extensions.SIGNIN));
    JSONObject bad = new JSONObject(), good = new JSONObject();
    for (Connect.Field f : w.fields) {
      bad.put(f.name, "");
      good.put(f.name, sample(f));
    }
    assertEquals("bad_value", c.post(ext(e, "/signin"), ExtensionSheet.signinBody(w, bad).toString()).problem.code);
    Extensions.Extension x = answer(c.post(ext(e, "/signin"), ExtensionSheet.signinBody(w, good).toString()));
    if (k == Extensions.AuthKind.FORM) {
      // a form's service asks for one more thing (an emailed code): login input with its fields
      assertEquals(Extensions.State.CONNECTING, x.state);
      assertEquals(Extensions.LoginState.INPUT, x.login.state);
      assertTrue("not signed in yet", x.accounts.isEmpty());
      JSONObject code = new JSONObject(), wrong = new JSONObject();
      for (Connect.Field f : x.login.fields) {
        code.put(f.name, "123456");
        wrong.put(f.name, "");
      }
      assertFalse(x.login.fields.isEmpty());
      assertEquals("bad_value", c.post(ext(e, "/signin/input"), new JSONObject().put("values", wrong).toString()).problem.code);
      x = answer(c.post(ext(e, "/signin/input"), new JSONObject().put("values", code).toString()));
    }
    assertEquals(Extensions.State.CONNECTED, x.state);
    assertTrue(x.on);
    assertEquals(1, x.accounts.size());
    assertFalse("its on-state is its sign-in: no off", x.offers(Extensions.OFF));
    assertEquals("bad_request", c.call("PUT", ext(e, ""), "{\"on\":false}").problem.code);
    assertEquals("unknown", c.call("DELETE", ext(e, "/accounts/nobody"), null).problem.code);
    x = answer(c.call("DELETE", ext(e, "/accounts/" + x.accounts.get(0).label), null));
    assertEquals(Extensions.State.OFF, x.state);
    assertFalse(x.on);
    assertTrue(x.offers(Extensions.SIGNIN));
  }

  /** As the server: a token way reads the account's nickname beside the values, never inside them. */
  @Test public void aTokensNicknameIsReadBesideItsValuesOnly () {
    Extensions.Extension e = signedOut(ofKind(Extensions.AuthKind.TOKEN));
    Extensions.Way w = e.way(Extensions.AuthKind.TOKEN);
    JSONObject values = new JSONObject();
    for (Connect.Field f : w.fields) values.put(f.name, sample(f));
    assertTrue("its way asks for a nickname", values.has("label"));
    String inside = new JSONObject().put("way", w.wire).put("values", values).toString();
    assertEquals("inside the values: refused", "bad_value", c.post(ext(e, "/signin"), inside).problem.code);
    assertTrue(ext(e.id).accounts.isEmpty());
    Extensions.Extension x = answer(c.post(ext(e, "/signin"), ExtensionSheet.signinBody(w, values).toString()));
    assertEquals(Extensions.State.CONNECTED, x.state);
    assertEquals(values.getString("label"), x.accounts.get(0).label);
  }

  /** As the server: signing in again takes the same account's place, it is not refused and adds no second one. */
  @Test public void signingInAgainKeepsOneAccount () {
    DemoConnect.everyKind = true;
    for (Extensions.Extension e : new Extensions.Extension[] {signedOut(ofKind(Extensions.AuthKind.TOKEN)), ext("demo-token")}) {
      Extensions.Way w = e.way(Extensions.AuthKind.TOKEN);
      JSONObject values = new JSONObject();
      for (Connect.Field f : w.fields) values.put(f.name, sample(f));
      String body = ExtensionSheet.signinBody(w, values).toString();
      answer(c.post(ext(e, "/signin"), body));
      assertEquals(e.id, 1, answer(c.post(ext(e, "/signin"), body)).accounts.size());
    }
  }

  /** An invented value its field takes. */
  private static String sample (Connect.Field f) {
    for (String v : new String[] {"work", "you@example.com", "xoxp-1234567890-abcdefghij-XYZ", "abcdefghij0123456789", "x"}) if (f.accepts(v)) return v;
    throw new AssertionError("no sample for " + f.name + " " + f.pattern);
  }

  @Test public void oauth2OpensTheBrowserThenConnects () {
    Extensions.Extension e = ofKind(Extensions.AuthKind.OAUTH2);
    assertNotNull("the catalogue has an oauth2 extension", e);
    e = signedOut(e);
    Extensions.Extension x = answer(c.post(ext(e, "/signin"), "{\"way\":\"oauth2\"}"));
    assertEquals(Extensions.State.CONNECTING, x.state);
    assertEquals(Extensions.LoginState.OPEN_URL, x.login.state);
    assertTrue(x.login.url.startsWith("https://"));
    assertTrue(Connect.overview(overview()).isMoving());
    now.addAndGet(DemoExtensions.STEP_MS);
    x = ext(e.id);
    assertEquals(Extensions.State.CONNECTED, x.state);
    assertNull(x.login);
    assertEquals(1, x.accounts.size());
    assertEquals("not the owner's client: no setup", "bad_request", c.post(ext(e, "/signin/setup/client"), "{}").problem.code);
  }

  @Test public void theOwnersOwnClientIsNotBuiltUnlessAllBuilt () {
    DemoConnect.everyKind = true;
    Extensions.Extension e = ext("demo-oauth2-owner");
    Extensions.Way w = e.way(Extensions.AuthKind.OAUTH2);
    assertTrue(w.ownerClient);
    assertFalse(w.checks.isEmpty());
    assertEquals("not_enabled", c.post(ext(e, "/signin/setup/" + w.checks.get(0).name), "{}").problem.code);
    for (Extensions.Check k : w.checks) assertFalse("a label, not the name", k.label.equals(k.name));
    DemoConnect.allBuilt = true;
    assertEquals("unknown", c.post(ext(e, "/signin/setup/nothing"), "{}").problem.code);
    assertTrue(c.post(ext(e, "/signin/setup/" + w.checks.get(0).name), "{}").ok());
    assertEquals(Extensions.LoginState.OPEN_URL, answer(c.post(ext(e, "/signin"), "{\"way\":\"oauth2\"}")).login.state);
  }

  @Test public void everyKindTurnedOffTakesTheDemoExtensionsAway () {
    DemoConnect.everyKind = true;
    assertNotNull(ext("demo-none"));
    DemoConnect.everyKind = false;
    for (Extensions.Extension e : Extensions.parse(overview()).extensions) assertFalse(e.id, e.id.startsWith("demo-"));
    DemoConnect.everyKind = true;
    assertNotNull("and back", ext("demo-none"));
  }

  @Test public void aSignInCanBeCancelled () {
    Extensions.Extension e = signedOut(ofKind(Extensions.AuthKind.OAUTH2));
    c.post(ext(e, "/signin"), "{\"way\":\"oauth2\"}");
    JSONObject s = c.call("DELETE", ext(e, "/signin"), null).json();
    assertTrue(s.isNull("login"));
    now.addAndGet(DemoExtensions.STEP_MS);
    assertEquals(Extensions.State.OFF, ext(e.id).state);
    assertEquals("wrong_state", c.post(ext(e, "/signin/input"), "{\"values\":{}}").problem.code);
  }

  @Test public void theKindsTheServerHasNotBuiltAre501PerBlock () {
    DemoConnect.everyKind = true;
    Extensions.Extension link = ext("demo-device-link"), web = ext("demo-embedded-web"), owner = ext("demo-oauth2-owner");
    for (Extensions.Extension e : new Extensions.Extension[] {link, web, owner}) {
      SecretsClient.Result r = c.post(ext(e, "/signin"), new JSONObject().put("way", e.ways.get(0).wire).toString());
      assertEquals(e.id, 501, r.problem.status);
      assertEquals("not_enabled", r.problem.code);
      assertTrue("the page stays: GET /connect still answers", c.get(Connect.BASE).ok());
      assertTrue("and still lists it, with its way", ext(e.id).offers(Extensions.SIGNIN));
    }
  }

  @Test public void deviceLinkShowsACodeThenAsksThenConnects () {
    DemoConnect.everyKind = true;
    DemoConnect.allBuilt = true;
    Extensions.Extension e = ext("demo-device-link");
    Extensions.Extension x = answer(c.post(ext(e, "/signin"), "{\"way\":\"device-link\"}"));
    assertEquals(Extensions.State.CONNECTING, x.state);
    assertEquals(Extensions.LoginState.QR, x.login.state);
    assertNotNull(x.login.qr);
    assertEquals(25, x.login.qr.length);
    assertFalse("the code's text", x.login.link.isEmpty());
    assertEquals("nothing asked yet", "wrong_state", c.post(ext(e, "/signin/input"), "{\"values\":{\"password\":\"x\"}}").problem.code);
    now.addAndGet(DemoExtensions.STEP_MS);
    x = ext(e.id);
    assertEquals(Extensions.LoginState.INPUT, x.login.state);
    assertNull(x.login.qr);
    assertEquals("", x.login.link);
    assertEquals("password", x.login.input.name);
    assertTrue(x.login.input.secret);
    assertEquals("bad_value", c.post(ext(e, "/signin/input"), "{\"values\":{}}").problem.code);
    x = answer(c.post(ext(e, "/signin/input"), "{\"values\":{\"password\":\"an invented one\"}}"));
    assertEquals(Extensions.State.CONNECTED, x.state);
    assertNull(x.login);
    assertFalse("the phone's copy keeps no link", Connect.cacheable(overview()).contains("DemoLinkNotReal"));
  }

  @Test public void embeddedWebOpensItsPageThenConnects () {
    DemoConnect.everyKind = true;
    DemoConnect.allBuilt = true;
    Extensions.Extension e = ext("demo-embedded-web");
    Extensions.Extension x = answer(c.post(ext(e, "/signin"), "{\"way\":\"embedded-web\"}"));
    assertEquals(Extensions.State.CONNECTING, x.state);
    assertEquals(Extensions.AuthKind.EMBEDDED_WEB, x.login.kind);
    assertTrue(x.login.url.startsWith("https://"));
    assertEquals("the cookie it waits for, by name", "session_token", x.login.input.name);
    assertTrue(x.login.input.secret);
    // the page's cookie, sent once, signs it in
    x = answer(c.post(ext(e, "/signin/input"), "{\"values\":{\"session_token\":\"an-invented-cookie\"}}"));
    assertEquals(Extensions.State.CONNECTED, x.state);
    assertNull(x.login);
    // or the demo finishes by itself a moment later (the demo has no network for the page)
    c.call("DELETE", ext(e, "/accounts/" + x.accounts.get(0).label), null);
    answer(c.post(ext(e, "/signin"), "{\"way\":\"embedded-web\"}"));
    now.addAndGet(DemoExtensions.STEP_MS);
    assertEquals(Extensions.State.CONNECTED, ext(e.id).state);
  }

  @Test public void theOtherChangesAreTheServers () {
    DemoConnect.everyKind = true;
    Extensions.Extension e = ext("demo-none");
    assertEquals("not_enabled", c.call("PUT", ext(e, ""), "{\"backup\":{\"on\":true}}").problem.code);
    assertEquals("bad_request", c.call("PUT", ext(e, ""), "{\"on\":true,\"memory\":{\"on\":true}}").problem.code);
    assertTrue(answer(c.call("PUT", ext(e, ""), "{\"memory\":{\"on\":true}}")).memory.on);
    assertEquals("not_its_setting", c.call("PUT", ext(e, ""), "{\"settings\":{\"OTHER_KEY\":\"1\"}}").problem.code);
    assertEquals("unknown", c.get(Connect.BASE + "/ext/nothing-like-it").problem.code);
    JSONObject one = c.get(ext(e, "")).json();
    assertTrue("GET …/ext/:id has the summary", one.has("summary"));
    assertEquals(new ArrayList<String>(), ExtensionShape.extension(one));
    assertEquals("unknown", c.post(ext(e, "/run/nothing"), "{}").problem.code);
    JSONObject s = c.get(ext(e, "/signin")).json();
    assertTrue(s.has("ways") && s.has("login"));
  }

  /** Per kind, never per service: the model and the demo's machine name no catalogue id (derived from the catalogue). */
  @Test public void theDemoMachineNamesNoCatalogueId () throws Exception {
    String src = "";
    for (String f : new String[] {"DemoExtensions.java", "Extensions.java"}) {
      String one = new String(Files.readAllBytes(Paths.get("src/main/java/me/jagajaga/suslik/core/" + f)), StandardCharsets.UTF_8);
      assertEquals(f, new ArrayList<String>(), catalogueIdsIn(one));
      src += one;
    }
    String id = Extensions.bundled().extensions.get(0).id;
    assertEquals("the guard can fail", 1, catalogueIdsIn(src + "\n if (\"" + id + "\".equals(x)) { }").size());
  }

  private static List<String> catalogueIdsIn (String src) {
    List<String> out = new ArrayList<>();
    for (Extensions.Extension e : Extensions.bundled().extensions) if (src.contains("\"" + e.id + "\"")) out.add(e.id);
    return out;
  }
}

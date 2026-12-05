/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One extension's sheet (spec section 7, ExtensionSheet): its sections in the one order, each only when the model has
 * it; one sign-in block per way, with "not available yet" for a kind the server answered 501 for (the page stays); the
 * row's line and tone; a read-only backup block that never contradicts itself. Invented ids only; nothing per service.
 */
public class ExtensionSheetModelTest {
  private static final Set<String> NONE_501 = Collections.emptySet();

  /** An extension with nothing in it (no ways, runs, memory, backup, settings, actions). */
  private static JSONObject bare () {
    return new JSONObject().put("id", "x-sample").put("title", "Sample").put("blurb", "Reads a sample.").put("icon", JSONObject.NULL)
      .put("source", "builtin").put("account", JSONObject.NULL).put("order", JSONObject.NULL).put("facets", new JSONArray())
      .put("state", "off").put("detail", "").put("on", false).put("needs", new JSONArray())
      .put("signin", new JSONObject().put("ways", new JSONArray()).put("login", JSONObject.NULL))
      .put("accounts", new JSONArray()).put("stores", new JSONArray()).put("runs", new JSONArray())
      .put("memory", JSONObject.NULL).put("backup", JSONObject.NULL).put("settings", new JSONArray()).put("actions", new JSONArray());
  }

  private static JSONObject way (String kind) {
    return new JSONObject().put("kind", kind).put("label", "Way " + kind).put("steps", new JSONArray()).put("fields", new JSONArray());
  }

  /** [bare] with a way to sign in: a service he connects, not a read-only row. */
  private static JSONObject service () {
    JSONObject j = bare();
    j.getJSONObject("signin").getJSONArray("ways").put(way("form"));
    return j;
  }

  private static Extensions.Extension ext (JSONObject j) {
    assertEquals("the server's shape", new ArrayList<String>(), ExtensionShape.extension(j));
    return Extensions.extension(j);
  }

  /** Every part present: a way, an account, a store, a run, memory, backup, a setting and an action. */
  private static JSONObject full () {
    JSONObject j = bare();
    j.getJSONObject("signin").getJSONArray("ways").put(way("token").put("fields", new JSONArray().put(new JSONObject()
      .put("name", "token").put("label", "Token").put("secret", true).put("placeholder", "").put("pattern", "").put("hint", ""))));
    j.put("state", "connected").put("on", true)
      .put("accounts", new JSONArray().put(new JSONObject().put("label", "home").put("name", "Ann Example")))
      .put("stores", new JSONArray().put(new JSONObject().put("what", "Your sample token").put("sealed", true)))
      .put("runs", new JSONArray().put(new JSONObject().put("id", "sync").put("role", "sync").put("lastRun", JSONObject.NULL).put("next", JSONObject.NULL)))
      .put("memory", new JSONObject().put("source", "cx-x-sample").put("on", false).put("episodes", 0).put("ready", 12))
      .put("backup", new JSONObject().put("on", true).put("schedule", "daily").put("last", JSONObject.NULL).put("destinations", new JSONArray()))
      .put("settings", new JSONArray().put(new JSONObject().put("key", "SAMPLE_CITY").put("label", "City").put("type", "text").put("value", "")))
      .put("actions", new JSONArray().put("signin").put("sync-now"));
    return j;
  }

  @Test public void theSectionsAreSection7sInItsOrder () {
    assertEquals(Arrays.asList(ExtensionSheet.Section.HEADER, ExtensionSheet.Section.SIGNIN, ExtensionSheet.Section.ACCOUNTS,
      ExtensionSheet.Section.STORES, ExtensionSheet.Section.RUNS, ExtensionSheet.Section.MEMORY, ExtensionSheet.Section.BACKUP,
      ExtensionSheet.Section.SETTINGS, ExtensionSheet.Section.END), Arrays.asList(ExtensionSheet.Section.values()));
    assertEquals("all of them when it has every part", Arrays.asList(ExtensionSheet.Section.values()), ExtensionSheet.sections(ext(full()), NONE_501, true));
  }

  @Test public void aBareExtensionHasOnlyItsHeader () {
    assertEquals(Collections.singletonList(ExtensionSheet.Section.HEADER), ExtensionSheet.sections(ext(bare()), NONE_501, true));
  }

  @Test public void eachSectionShowsOnlyWhenTheModelHasIt () {
    JSONObject f = full();
    String[][] parts = {{"accounts", "ACCOUNTS"}, {"stores", "STORES"}, {"runs", "RUNS"}, {"settings", "SETTINGS"}};
    for (String[] p : parts) {
      JSONObject j = new JSONObject(f.toString()).put(p[0], new JSONArray());
      if (p[0].equals("accounts")) j.put("actions", new JSONArray().put("signin").put("sync-now"));
      List<ExtensionSheet.Section> s = ExtensionSheet.sections(ext(j), NONE_501, true);
      assertFalse(p[0] + " empty: no " + p[1], s.contains(ExtensionSheet.Section.valueOf(p[1])));
      List<ExtensionSheet.Section> sorted = new ArrayList<>(s);
      Collections.sort(sorted);
      assertEquals("still in order", sorted, s);
    }
    assertFalse(ExtensionSheet.sections(ext(new JSONObject(f.toString()).put("memory", JSONObject.NULL)), NONE_501, true).contains(ExtensionSheet.Section.MEMORY));
    assertFalse(ExtensionSheet.sections(ext(new JSONObject(f.toString()).put("backup", JSONObject.NULL)), NONE_501, true).contains(ExtensionSheet.Section.BACKUP));
    // a sign-in run is the sign-in block's, not a run
    JSONObject signinRun = new JSONObject(f.toString()).put("runs", new JSONArray().put(new JSONObject().put("id", "signin").put("role", "signin")
      .put("lastRun", JSONObject.NULL).put("next", JSONObject.NULL)));
    assertFalse(ExtensionSheet.sections(ext(signinRun), NONE_501, true).contains(ExtensionSheet.Section.RUNS));
    // the end: only what the server offers, an account to remove, or his own one
    JSONObject noEnd = new JSONObject(f.toString()).put("accounts", new JSONArray()).put("actions", new JSONArray().put("signin"));
    assertFalse(ExtensionSheet.sections(ext(noEnd), NONE_501, true).contains(ExtensionSheet.Section.END));
    assertTrue(ExtensionSheet.sections(ext(new JSONObject(noEnd.toString()).put("actions", new JSONArray().put("off"))), NONE_501, true).contains(ExtensionSheet.Section.END));
    assertTrue(ExtensionSheet.sections(ext(new JSONObject(noEnd.toString()).put("source", "custom")), NONE_501, true).contains(ExtensionSheet.Section.END));
  }

  @Test public void oneBlockPerWayByItsKind () {
    JSONObject j = bare().put("actions", new JSONArray().put("signin"));
    JSONArray ways = j.getJSONObject("signin").getJSONArray("ways");
    for (String k : new String[] {"oauth2", "token", "form", "device-link", "embedded-web"}) ways.put(way(k));
    ways.put(way("oauth2").put("client", "owner").put("checks", new JSONArray().put(new JSONObject().put("name", "client").put("label", "Your client is saved"))));
    List<ExtensionSheet.Block> b = ExtensionSheet.blocks(ext(j), NONE_501);
    assertEquals(6, b.size());
    List<String> keys = new ArrayList<>();
    for (ExtensionSheet.Block x : b) {
      assertEquals(ExtensionSheet.BlockState.READY, x.state);
      keys.add(x.key);
    }
    assertEquals("the server's order; the owner's client is its own block", Arrays.asList("oauth2", "token", "form", "device-link", "embedded-web", "oauth2+owner"), keys);
    assertEquals("Sign in in the browser", ExtensionSheet.blockTitle(b.get(0).way, true));
    assertEquals("Or paste a token", ExtensionSheet.blockTitle(b.get(1).way, false));
    // already signed in: a token or form way adds another account (said by its kind, never its id)
    assertEquals("Add another account", ExtensionSheet.blockTitle(b.get(1).way, true, true));
    assertEquals("Or add another account", ExtensionSheet.blockTitle(b.get(1).way, false, true));
    assertEquals("the browser's way keeps its words", "Sign in in the browser", ExtensionSheet.blockTitle(b.get(0).way, true, true));
    assertEquals("Paste a token", ExtensionSheet.blockTitle(b.get(1).way, true, false));
    // without the signin action (signed in, one account): no block
    assertTrue(ExtensionSheet.blocks(ext(new JSONObject(j.toString()).put("actions", new JSONArray())), NONE_501).isEmpty());
  }

  @Test public void noneDrawsNothingAndKeysOnlyWhileKeysAreMissing () {
    JSONObject none = bare().put("actions", new JSONArray().put("on"));
    none.getJSONObject("signin").getJSONArray("ways").put(way("none"));
    assertTrue(ExtensionSheet.blocks(ext(none), NONE_501).isEmpty());
    assertEquals(Extensions.AuthKind.NONE, ext(none).kind());
    JSONObject keys = bare();
    keys.getJSONObject("signin").getJSONArray("ways").put(way("keys").put("keys", new JSONArray().put("SAMPLE_API_KEY")));
    assertTrue("every key set: no block", ExtensionSheet.blocks(ext(keys), NONE_501).isEmpty());
    keys.put("needs", new JSONArray().put(new JSONObject().put("key", "SAMPLE_API_KEY").put("label", "Sample API key")));
    List<ExtensionSheet.Block> b = ExtensionSheet.blocks(ext(keys), NONE_501);
    assertEquals(1, b.size());
    assertEquals(Extensions.AuthKind.KEYS, b.get(0).way.kind);
    assertTrue(ExtensionSheet.sections(ext(keys), NONE_501, true).contains(ExtensionSheet.Section.SIGNIN));
    assertEquals("Needs: Sample API key", ExtensionSheet.needsLine(ext(keys)));
    assertEquals("the row says what it needs, by its label", "Needs: Sample API key", ExtensionSheet.line(ext(keys), true));
  }

  /** The way alone does not say that a key is needed, or how many: one heading for one declared key or several. */
  @Test public void theKeysHeadingDoesNotSayAKeyIsNeeded () {
    Extensions.Extension one = ext(keyed("off", new String[] {"SAMPLE_API_KEY"})), two = ext(keyed("off", new String[] {"SAMPLE_API_KEY", "SAMPLE_TOKEN"}));
    assertEquals("one declared", "Set a key", ExtensionSheet.blockTitle(one.way(Extensions.AuthKind.KEYS), true));
    assertEquals("two declared", "Set a key", ExtensionSheet.blockTitle(two.way(Extensions.AuthKind.KEYS), true));
  }

  /** A service with a keys way that declares [declared] (no keys way when it is null: a form), and [missing] keys not set. */
  private static JSONObject keyed (String state, String[] declared, String... missing) {
    JSONObject j = declared == null ? service() : bare();
    JSONArray needs = new JSONArray();
    for (String k : missing) needs.put(new JSONObject().put("key", k).put("label", k.equals("SAMPLE_API_KEY") ? "Sample API key" : "Sample token"));
    if (declared != null) {
      JSONArray keys = new JSONArray();
      for (String k : declared) keys.put(k);
      j.getJSONObject("signin").getJSONArray("ways").put(way("keys").put("keys", keys));
    }
    return j.put("state", state).put("on", state.equals("connected")).put("needs", needs);
  }

  /** needs[] only says which keys are not set: a key is said to be needed only when the rest of the data shows it. */
  @Test public void aKeyIsSaidToBeNeededOnlyWhenTheDataShowsIt () {
    String a = "SAMPLE_API_KEY", b = "SAMPLE_TOKEN";
    String[] one = {a}, both = {a, b};
    JSONObject form = way("form");
    JSONObject oneOrForm = keyed("off", one, a), bothOrForm = keyed("off", both, a, b), neededOrForm = keyed("needs_keys", one, a);
    for (JSONObject j : new JSONObject[] {oneOrForm, bothOrForm, neededOrForm}) j.getJSONObject("signin").getJSONArray("ways").put(form);
    Object[][] cases = {
      {"its state says a key is needed, but another one is declared", keyed("needs_keys", one, b), "Needs a key"},
      {"both missing, one may be enough", keyed("off", both, a, b), "Needs a key"},
      {"one of two missing: it may be optional", keyed("off", both, b), "Not connected"},
      {"one of two missing, its state says a key is needed", keyed("needs_keys", both, b), "Needs a key"},
      {"connected: the missing one is optional", keyed("connected", both, b), "Connected"},
      {"a form is enough instead of the key", oneOrForm, "Not connected"},
      {"a form is enough instead of either key", bothOrForm, "Not connected"},
      {"a form too, but its state says a key is needed", neededOrForm, "Needs: Sample API key"},
      {"more missing than declared", keyed("off", one, a, b), "Not connected"},
      {"more missing than declared, its state says a key is needed", keyed("needs_keys", one, a, b), "Needs a key"},
      {"as many as declared, but another key", keyed("off", one, b), "Not connected"},
      {"none declared", keyed("off", new String[0], a), "Not connected"},
      {"it can be turned on without the key", keyed("off", one, a).put("actions", new JSONArray().put("on")), "Not connected"},
      {"no keys way: not set, not known to be needed", keyed("off", null, a, b), "Not set: Sample API key, Sample token"},
      {"no keys way, its state says the only missing key is needed", keyed("needs_keys", null, a), "Needs: Sample API key"},
      {"no keys way, its state does not say which", keyed("needs_keys", null, a, b), "Not set: Sample API key, Sample token"},
    };
    List<String> wrong = new ArrayList<>();
    for (Object[] c : cases) {
      String line = ExtensionSheet.line(ext((JSONObject) c[1]), true);
      if (!c[2].equals(line)) wrong.add(c[0] + ": '" + line + "', not '" + c[2] + "'");
    }
    assertEquals(new ArrayList<String>(), wrong);
  }

  @Test public void a501IsThatBlocksNotAvailableYetAndThePageStays () {
    JSONObject j = bare().put("actions", new JSONArray().put("signin"));
    JSONArray ways = j.getJSONObject("signin").getJSONArray("ways");
    ways.put(way("device-link")).put(way("token")).put(way("oauth2").put("client", "owner"));
    Set<String> refused = new HashSet<>(Arrays.asList("device-link", "oauth2+owner"));
    List<ExtensionSheet.Block> b = ExtensionSheet.blocks(ext(j), refused);
    assertEquals(3, b.size());
    assertEquals(ExtensionSheet.BlockState.NOT_BUILT, b.get(0).state);
    assertEquals("the other kinds stay ready", ExtensionSheet.BlockState.READY, b.get(1).state);
    assertEquals(ExtensionSheet.BlockState.NOT_BUILT, b.get(2).state);
    assertTrue(ExtensionSheet.sections(ext(j), refused, true).contains(ExtensionSheet.Section.SIGNIN));
    // a plain oauth2 way is not the owner's client: one 501 does not stand for the other
    JSONObject plain = bare().put("actions", new JSONArray().put("signin"));
    plain.getJSONObject("signin").getJSONArray("ways").put(way("oauth2"));
    assertEquals(ExtensionSheet.BlockState.READY, ExtensionSheet.blocks(ext(plain), refused).get(0).state);
  }

  @Test public void aRunningSignInIsTheOnlyBlock () {
    JSONObject j = bare().put("state", "connecting").put("actions", new JSONArray().put("signin"));
    j.getJSONObject("signin").getJSONArray("ways").put(way("oauth2")).put(way("device-link"));
    j.getJSONObject("signin").put("login", new JSONObject().put("kind", "device-link").put("state", "qr").put("detail", "Scan the code")
      .put("fields", new JSONArray()));
    List<ExtensionSheet.Block> b = ExtensionSheet.blocks(ext(j), NONE_501);
    assertEquals(1, b.size());
    assertEquals(ExtensionSheet.BlockState.WAITING, b.get(0).state);
    assertEquals(Extensions.AuthKind.DEVICE_LINK, b.get(0).way.kind);
    assertEquals(Connect.Tone.MOVING, ExtensionSheet.tone(ext(j)));
    assertEquals("Scan the code", ExtensionSheet.line(ext(j), true));
  }

  @Test public void aKindThisAppDoesNotKnowSaysSo () {
    JSONObject j = bare().put("actions", new JSONArray().put("signin"));
    j.getJSONObject("signin").getJSONArray("ways").put(way("carrier-pigeon"));
    // a newer server's kind: beyond this app's copy of the shape, so read without the shape check
    List<ExtensionSheet.Block> b = ExtensionSheet.blocks(Extensions.extension(j), NONE_501);
    assertEquals(1, b.size());
    assertEquals(ExtensionSheet.BlockState.UNKNOWN_KIND, b.get(0).state);
  }

  @Test public void theRowsLineAndToneComeFromItsState () {
    String[][] cases = {{"connected", "Connected", "CONNECTED"}, {"running", "Running now", "CONNECTED"}, {"failed", "Failed", "FAILED"},
      {"needs_signin", "Sign in again", "FAILED"}, {"connecting", "Connecting…", "MOVING"}, {"late", "Late: its last run is overdue", "NEEDS_KEYS"},
      {"unavailable", "Not available on this server", "OFF"}, {"sleeping", "Not available on this server", "OFF"}};
    for (String[] c : cases) {
      Extensions.Extension e = Extensions.extension(service().put("state", c[0]).put("on", c[0].equals("connected") || c[0].equals("running")));
      assertEquals(c[0], c[1], ExtensionSheet.line(e, true));
      assertEquals(c[0], Connect.Tone.valueOf(c[2]), ExtensionSheet.tone(e));
    }
    assertEquals("not confirmed by the server: nothing said", "", ExtensionSheet.line(ext(service().put("state", "connected")), false));
    assertEquals("the server's sentence first", "Last copy 12:04", ExtensionSheet.line(ext(service().put("detail", "Last copy 12:04")), true));
    assertEquals("a keyless one is off", "Off", ExtensionSheet.line(ext(bare().put("actions", new JSONArray().put("on"))), true));
    assertEquals("one that signs in is not connected", "Not connected", ExtensionSheet.line(ext(service()), true));
    // Your connectors says whether it feeds memory, as its old row did; Add a service does not
    JSONObject mem = new JSONObject().put("source", "x-sample").put("on", true).put("episodes", 3).put("ready", 0);
    assertEquals("Not connected · in memory", ExtensionSheet.line(ext(service().put("memory", mem)), true, true));
    assertEquals("Connected · memory off", ExtensionSheet.line(ext(service().put("state", "connected").put("on", true)
      .put("memory", new JSONObject(mem.toString()).put("on", false))), true, true));
    assertEquals("Not connected", ExtensionSheet.line(ext(service().put("memory", mem)), true, false));
    assertEquals("no memory part: no hint", "Not connected", ExtensionSheet.line(ext(service()), true, true));
    assertEquals("not confirmed: nothing", "", ExtensionSheet.line(ext(service().put("memory", mem)), false, true));
  }

  /** Signed in but turned off: "Off" and grey, whatever the server's sentence; a sign-in it needs is still red. */
  @Test public void turnedOffIsOffEvenWhileSignedIn () {
    for (String state : new String[] {"connected", "running"}) {
      JSONObject j = service().put("state", state).put("detail", "Connected: ann@example.com");
      assertEquals(state, "Off", ExtensionSheet.line(ext(j), true));
      assertEquals(state, Connect.Tone.OFF, ExtensionSheet.tone(ext(j)));
      j.put("on", true);
      assertEquals(state, "Connected: ann@example.com", ExtensionSheet.line(ext(j), true));
      assertEquals(state, Connect.Tone.CONNECTED, ExtensionSheet.tone(ext(j)));
    }
    JSONObject again = service().put("state", "needs_signin").put("detail", "Sign in again, please");
    assertEquals("Sign in again, please", ExtensionSheet.line(ext(again), true));
    assertEquals(Connect.Tone.FAILED, ExtensionSheet.tone(ext(again)));
  }

  private static final String LINKED = "Connected means an account is linked. Off means its own schedule is turned off, but runs may still start, "
    + "for example from Memory, and other features may still use its data or a linked account. Sign-in and the shared switch are under Connections.";

  /** Read-only rows as the server sends them: no ways in, no actions, accounts, runs, memory, backup or settings. */
  private static List<JSONObject> readOnlyRows () {
    return Arrays.asList(
      bare().put("id", "x-calendar").put("title", "Calendar copy").put("blurb", "Copies events from the linked accounts."),
      bare().put("id", "x-contacts").put("title", "Contacts copy").put("blurb", "Copies names; the chat import uses them too."));
  }

  /** A read-only row's state: its word and the server's whole text, by the state alone (never by on), each in its style. */
  @Test public void aReadOnlyRowSaysItsStateAndItsWholeText () {
    String[][] states = {{"off", "Off", "OFF"}, {"connected", "Connected", "CONNECTED"}, {"needs_signin", "Needs sign-in", "OFF"},
      {"connecting", "Changing", "MOVING"}, {"unavailable", "Unavailable", "OFF"}, {"sleeping", "Unavailable", "OFF"},
      {"needs_keys", "Needs a key", "NEEDS_KEYS"}, {"running", "Running", "CONNECTED"}, {"late", "Late", "NEEDS_KEYS"}, {"failed", "Failed", "FAILED"}};
    String[] texts = {"", LINKED, "No linked account gives access to this.", "Switching off…", "Line one\nLine two, with Off and Connected in it"};
    // every wrong one is listed, not only the first
    List<String> wrong = new ArrayList<>();
    for (JSONObject row : readOnlyRows()) for (String[] s : states) for (String text : texts) for (boolean on : new boolean[] {true, false}) {
      // a state this app does not know is beyond its copy of the shape: read without the shape check
      Extensions.Extension e = Extensions.extension(new JSONObject(row.toString()).put("state", s[0]).put("detail", text).put("on", on));
      String what = e.id + " " + s[0] + " on=" + on + " '" + text + "': ", said = text.isEmpty() ? s[1] : s[1] + "\n" + text;
      if (!said.equals(ExtensionSheet.line(e, true))) wrong.add(what + "says '" + ExtensionSheet.line(e, true) + "'");
      if (!said.equals(ExtensionSheet.line(e, true, true))) wrong.add(what + "on Your connectors says '" + ExtensionSheet.line(e, true, true) + "'");
      if (ExtensionSheet.tone(e) != Connect.Tone.valueOf(s[2])) wrong.add(what + "looks " + ExtensionSheet.tone(e) + ", not " + s[2]);
      assertEquals("before the state is known, nothing is said of it", "", ExtensionSheet.line(e, false));
    }
    assertEquals(new ArrayList<String>(), wrong);
  }

  /** Nothing to tap on a read-only row in any state: its page is its header only, also when it needs a sign-in. */
  @Test public void aReadOnlyRowOffersNothing () {
    for (JSONObject row : readOnlyRows()) for (String state : new String[] {"off", "connected", "needs_signin", "connecting", "unavailable",
      "sleeping", "needs_keys", "running", "late", "failed"}) for (boolean on : new boolean[] {true, false}) {
      Extensions.Extension e = Extensions.extension(new JSONObject(row.toString()).put("state", state).put("detail", LINKED).put("on", on));
      assertTrue(state, ExtensionSheet.blocks(e, NONE_501).isEmpty());
      assertEquals(state, Collections.singletonList(ExtensionSheet.Section.HEADER), ExtensionSheet.sections(e, NONE_501, true));
      assertFalse(state, ExtensionSheet.hasEnd(e) || ExtensionSheet.addsAccount(e) || !e.runsNow().isEmpty());
      assertNull(state, ExtensionSheet.runningWay(e));
    }
  }

  /** Only no ways in and no actions together make a row read-only: with either, it reads as it always did. */
  @Test public void aRowWithAWayInOrAnActionIsNotReadOnly () {
    String text = "The service's own words";
    String[][] other = {{"off", "OFF"}, {"connected", "CONNECTED"}, {"needs_signin", "FAILED"}, {"connecting", "MOVING"}, {"unavailable", "OFF"}, {"failed", "FAILED"}};
    for (JSONObject row : Arrays.asList(service(), bare().put("actions", new JSONArray().put("on")), bare().put("actions", new JSONArray().put("sync-now")))) {
      for (String[] s : other) {
        Extensions.Extension e = ext(new JSONObject(row.toString()).put("state", s[0]).put("detail", text).put("on", true));
        assertEquals(s[0], text, ExtensionSheet.line(e, true));
        assertEquals(s[0], Connect.Tone.valueOf(s[1]), ExtensionSheet.tone(e));
      }
      assertEquals("turned off while signed in", "Off",
        ExtensionSheet.line(ext(new JSONObject(row.toString()).put("state", "connected").put("detail", text).put("on", false)), true));
    }
  }

  /** His own is never read-only, also with no way in and no action (off, its Turn on is signed): its words and style are today's. */
  @Test public void hisOwnIsNeverReadOnly () {
    JSONObject own = bare().put("id", "my-sample").put("source", "custom");
    Extensions.Extension off = ext(own), connected = ext(new JSONObject(own.toString()).put("state", "connected").put("on", true).put("detail", "Its own words"));
    Extensions.Extension still = ext(new JSONObject(own.toString()).put("state", "connected").put("detail", "Its own words"));
    for (Extensions.Extension e : new Extensions.Extension[] {off, connected, still}) assertFalse(ExtensionSheet.readOnly(e));
    assertEquals("Not connected", ExtensionSheet.line(off, true));
    assertEquals(Connect.Tone.OFF, ExtensionSheet.tone(off));
    assertEquals("Its own words", ExtensionSheet.line(connected, true));
    assertEquals(Connect.Tone.CONNECTED, ExtensionSheet.tone(connected));
    assertEquals("Off", ExtensionSheet.line(still, true));
    assertEquals(Connect.Tone.OFF, ExtensionSheet.tone(still));
  }

  /** A read-only row the server's new list leaves out: gone from Your connectors, no old state on its page; back when listed again. */
  @Test public void aReadOnlyRowThatIsGoneKeepsNoState () {
    JSONObject row = readOnlyRows().get(0).put("state", "connected").put("on", true).put("detail", LINKED);
    Extensions.Extension old = ext(row);
    Connect.Overview with = Connect.overview(listing(row)), without = Connect.overview(listing());
    assertEquals(1, ExtensionSheet.inUse(with.extensions, NONE_501).size());
    assertTrue(ExtensionSheet.inUse(without.extensions, NONE_501).isEmpty());
    assertNull(ExtensionSheet.shown(without, old, old.id));
    assertTrue("its page says it is not there", ExtensionSheet.opensSheet(without, old.id));
    assertEquals(Extensions.State.CONNECTED, ExtensionSheet.shown(with, null, old.id).state);
    JSONObject none = listing();
    none.remove("extensions");
    assertNull("no list at all", ExtensionSheet.shown(Connect.overview(none), old, old.id));
    // listed or not in use: Your connectors lists it only by today's rule
    assertTrue(ExtensionSheet.inUse(Connect.overview(listing(new JSONObject(row.toString()).put("state", "off").put("on", false))).extensions, NONE_501).isEmpty());
  }

  private static final Secrets.Problem NO_NETWORK = Secrets.problem(0, null, null, "No network"), REFUSED = Secrets.problem(403, null, null, "Refused");

  /** A read-only row, connected, with its text. */
  private static JSONObject shownRow () {
    return readOnlyRows().get(0).put("state", "connected").put("on", true).put("detail", LINKED).put("reads", "Reads the linked calendars.");
  }

  /** Nothing is confirmed before a reply on this visit, nor after a failed one; the next reply confirms again. */
  @Test public void aReadOnlyRowIsConfirmedOnlyByThisVisitsLastReply () {
    Extensions.Extension e = ext(shownRow());
    Connect.Overview o = Connect.overview(listing(shownRow()));
    ExtensionSheet.RowVisit v = new ExtensionSheet.RowVisit();
    assertFalse(v.confirms(e) || v.gone(e) || v.replied());
    assertEquals("Not confirmed yet", v.text());
    v.back(); // an ordinary first focus changes nothing
    assertEquals(0, v.visit());
    v.answered(v.visit(), o, null);
    assertTrue(v.confirms(e) && v.replied());
    assertEquals("confirmed", v.signature(e));
    v.answered(v.visit(), null, NO_NETWORK);
    assertFalse("a failed refresh", v.confirms(e) || v.gone(e) || v.replied());
    assertEquals("Not confirmed yet. Your server can't be reached.", v.text());
    assertEquals(v.text(), v.signature(e));
    v.answered(v.visit(), null, REFUSED);
    assertEquals("refused: it was reached", "Not confirmed yet", v.text());
    v.answered(v.visit(), null, NO_NETWORK);
    v.answered(v.visit(), null, null);
    assertEquals("not an answer at all", "Not confirmed yet", v.text());
    assertFalse(v.confirms(e) || v.gone(e));
    v.answered(v.visit(), o, null);
    assertTrue("recovered", v.confirms(e));
    assertEquals("another kind of row adds nothing", "", v.signature(ext(service())));
    assertEquals("nor one of his own", "", v.signature(ext(bare().put("id", "my-sample").put("source", "custom"))));
  }

  /** A reply to a request made while away, or before leaving, never counts for the next visit, whenever it comes. */
  @Test public void aReplyFromAwayNeverConfirmsTheNextVisit () {
    Extensions.Extension e = ext(shownRow());
    Connect.Overview o = Connect.overview(listing(shownRow()));
    ExtensionSheet.RowVisit v = new ExtensionSheet.RowVisit();
    int before = v.visit();
    v.answered(before, o, null);
    v.leave();
    assertFalse("left: not confirmed", v.confirms(e) || v.replied());
    int asked = v.visit();
    v.answered(asked, o, null); // a poll in the background, answered there
    assertFalse("while away", v.confirms(e) || v.replied());
    v.leave(); // covered, then the app is left too
    int askedAgain = v.visit();
    v.back();
    assertFalse("back: not confirmed yet", v.confirms(e) || v.replied());
    for (int old : new int[] {before, asked, askedAgain}) {
      v.answered(old, o, null); // answered only after the return
      assertFalse("asked in visit " + old, v.confirms(e) || v.replied());
    }
    int now = v.visit();
    v.back(); // already back: the same visit
    assertEquals(now, v.visit());
    v.answered(now, o, null);
    assertTrue("only a request made after coming back", v.confirms(e));
    for (int old : new int[] {before, asked, askedAgain}) v.answered(old, null, NO_NETWORK);
    assertTrue("nor does an old failure take it away", v.confirms(e));
    v.answered(now, null, NO_NETWORK);
    v.leave();
    v.back();
    assertEquals("out of reach is of its visit too", "Not confirmed yet", v.text());
  }

  /** Confirmed only with the very state and words shown; gone when the reply leaves it out, or has no list. */
  @Test public void aReadOnlyRowIsConfirmedAsItIsShown () {
    ExtensionSheet.RowVisit v = new ExtensionSheet.RowVisit();
    v.answered(v.visit(), Connect.overview(listing(shownRow())), null);
    assertTrue("the same row from the phone's copy", v.confirms(Connect.cached(listing(shownRow()).toString(), 1).extension("x-calendar")));
    String[][] changes = {{"state", "off"}, {"detail", "Another text"}, {"title", "Another title"}, {"blurb", "Another description"}, {"reads", "Reads more."}};
    for (String[] c : changes) {
      Extensions.Extension old = ext(shownRow().put(c[0], c[1]));
      assertFalse("another " + c[0], v.confirms(old));
      assertFalse(v.gone(old));
      assertEquals(c[0], "Not confirmed yet", v.signature(old));
    }
    Extensions.Extension e = ext(shownRow());
    JSONObject none = listing();
    none.remove("extensions");
    for (JSONObject without : new JSONObject[] {listing(), listing(service()), none}) {
      v.answered(v.visit(), Connect.overview(without), null);
      assertTrue(v.gone(e) && v.replied());
      assertFalse(v.confirms(e));
      assertEquals("gone", v.signature(e));
    }
    v.answered(v.visit(), null, NO_NETWORK);
    assertFalse("a failure does not say it is gone", v.gone(e));
    v.answered(v.visit(), Connect.overview(listing(shownRow())), null);
    assertTrue("listed again", v.confirms(e));
    assertFalse(v.gone(e));
  }

  /** One account and no signin action (the server's answer then): signing in again is offered only when it is needed. */
  @Test public void signingInAgainIsOfferedWithoutTheAction () {
    for (String kind : new String[] {"form", "token", "oauth2"}) {
      JSONObject j = bare().put("accounts", new JSONArray().put(new JSONObject().put("label", "account").put("name", "Ann Example")));
      j.getJSONObject("signin").getJSONArray("ways").put(way(kind));
      for (String state : new String[] {"needs_signin", "failed"}) {
        Extensions.Extension e = ext(j.put("state", state).put("on", true));
        List<ExtensionSheet.Block> b = ExtensionSheet.blocks(e, NONE_501);
        assertEquals(kind + " " + state, 1, b.size());
        assertEquals(kind + " " + state, ExtensionSheet.BlockState.READY, b.get(0).state);
        assertFalse("the same account again, not another", ExtensionSheet.addsAccount(e));
      }
      assertTrue(kind, ExtensionSheet.blocks(ext(j.put("state", "connected").put("on", true)), NONE_501).isEmpty());
      assertTrue(kind, ExtensionSheet.blocks(ext(j.put("state", "off").put("on", false)), NONE_501).isEmpty());
      // the server offers more: another account; without one yet, it is the first
      assertTrue(kind, ExtensionSheet.addsAccount(ext(j.put("actions", new JSONArray().put("signin")))));
      assertFalse(kind, ExtensionSheet.addsAccount(ext(j.put("accounts", new JSONArray()))));
    }
  }

  /** A token's nickname goes beside the values (where the server reads it); a form's values stay together. */
  @Test public void theSignInBodyPutsATokensLabelAtTheTop () {
    JSONObject j = bare();
    j.getJSONObject("signin").getJSONArray("ways").put(way("token")).put(way("form"));
    Extensions.Way token = ext(j).way(Extensions.AuthKind.TOKEN), form = ext(j).way(Extensions.AuthKind.FORM);
    JSONObject typed = new JSONObject().put("label", "work").put("token", "an-invented-token");
    assertTrue(new JSONObject().put("way", "token").put("label", "work").put("values", new JSONObject().put("token", "an-invented-token"))
      .similar(ExtensionSheet.signinBody(token, typed)));
    assertEquals("what he typed is not changed", "work", typed.getString("label"));
    JSONObject plain = new JSONObject().put("token", "an-invented-token");
    assertTrue(new JSONObject().put("way", "token").put("values", plain).similar(ExtensionSheet.signinBody(token, plain)));
    assertTrue(new JSONObject().put("way", "form").put("values", typed).similar(ExtensionSheet.signinBody(form, typed)));
  }

  /** Later answers have no login for a browser sign-in: only connected or failed ends the wait. */
  @Test public void onlyConnectedOrFailedEndsTheBrowserSignIn () {
    for (String state : new String[] {"off", "needs_signin", "connecting"}) assertFalse(state, ExtensionSheet.endsBrowser(ext(bare().put("state", state))));
    for (String state : new String[] {"connected", "failed"}) assertTrue(state, ExtensionSheet.endsBrowser(ext(bare().put("state", state))));
  }

  /** A sign-in's answer failed only without a login: one that has started still has the state from before it. */
  @Test public void aStartedSignInHasNotFailed () {
    assertTrue(ExtensionSheet.signInFailed(ext(bare().put("state", "failed"))));
    for (String login : new String[] {"open_url", "input"}) {
      JSONObject j = bare().put("state", "failed"), l = new JSONObject().put("kind", login.equals("input") ? "form" : "oauth2")
        .put("state", login).put("detail", "").put("fields", new JSONArray());
      if (login.equals("open_url")) l.put("url", "https://auth.example.com/authorize");
      j.getJSONObject("signin").put("login", l);
      assertFalse(login, ExtensionSheet.signInFailed(ext(j)));
    }
    for (String state : new String[] {"connected", "needs_signin", "off"}) assertFalse(state, ExtensionSheet.signInFailed(ext(bare().put("state", state))));
  }

  /** A server's answer: its extensions [listed], an old connector x-old and a built-in connection x-builtin. */
  private static JSONObject listing (JSONObject... listed) {
    JSONArray list = new JSONArray();
    for (JSONObject e : listed) list.put(e);
    return new JSONObject().put("connections", new JSONArray().put(new JSONObject().put("id", "x-builtin").put("state", "connected")))
      .put("more", new JSONObject().put("connectors", new JSONArray().put(new JSONObject().put("id", "x-old").put("state", "off"))))
      .put("extensions", list).put("accounts", new JSONArray()).put("destinations", new JSONArray()).put("backup", JSONObject.NULL);
  }

  /** The app's own copy is the sheet's state only before any answer: one that leaves the service out shows no state for it. */
  @Test public void theBundledStateShowsOnlyBeforeAnyAnswer () {
    Extensions.Extension bundled = ext(bare());
    assertTrue("no answer", ExtensionSheet.shown(null, bundled, "x-sample") == bundled);
    JSONObject with = listing(bare().put("state", "connected").put("on", true)), without = listing(bare().put("id", "x-other")), empty = listing(), older = listing();
    older.remove("extensions");
    assertEquals(Extensions.State.CONNECTED, ExtensionSheet.shown(Connect.overview(with), bundled, "x-sample").state);
    assertEquals("saved", Extensions.State.CONNECTED, ExtensionSheet.shown(Connect.cached(with.toString(), 1), bundled, "x-sample").state);
    for (JSONObject a : new JSONObject[] {without, empty, older}) {
      assertNull(ExtensionSheet.shown(Connect.overview(a), bundled, "x-sample"));
      assertNull("saved", ExtensionSheet.shown(Connect.cached(a.toString(), 1), bundled, "x-sample"));
    }
  }

  /** Links and Memory: a service neither list has opens the extension sheet; every other one goes where [usesSheet] says. */
  @Test public void aServiceNeitherListHasOpensTheSheet () {
    assertTrue("no answer", ExtensionSheet.opensSheet(null, "x-sample"));
    assertFalse("no answer, his own", ExtensionSheet.opensSheet(null, "my-sample"));
    JSONObject answer = listing(bare(), bare().put("id", "x-custom").put("source", "custom"));
    Connect.Overview now = Connect.overview(answer);
    assertTrue("listed", ExtensionSheet.opensSheet(now, "x-sample"));
    assertTrue("in neither list", ExtensionSheet.opensSheet(now, "x-gone"));
    assertFalse("only in the old list", ExtensionSheet.opensSheet(now, "x-old"));
    assertFalse("his own", ExtensionSheet.opensSheet(now, "my-sample"));
    assertFalse("custom", ExtensionSheet.opensSheet(now, "x-custom"));
    assertFalse("a built-in connection", ExtensionSheet.opensSheet(now, "x-builtin"));
    answer.remove("extensions");
    assertFalse("an older server", ExtensionSheet.opensSheet(Connect.overview(answer), "x-gone"));
    Connect.Overview saved = Connect.cached(answer.toString(), 1);
    assertFalse("an older saved copy, in its old list", ExtensionSheet.opensSheet(saved, "x-old"));
    assertTrue("an older saved copy, in neither list", ExtensionSheet.opensSheet(saved, "x-gone"));
  }

  /** The bundled catalogue always has memory off: the section waits until the state is known. */
  @Test public void memoryShowsOnlyOnceItIsKnown () {
    assertTrue(ExtensionSheet.sections(ext(full()), NONE_501, true).contains(ExtensionSheet.Section.MEMORY));
    List<ExtensionSheet.Section> rest = new ArrayList<>(Arrays.asList(ExtensionSheet.Section.values()));
    rest.remove(ExtensionSheet.Section.MEMORY);
    assertEquals("everything else stays", rest, ExtensionSheet.sections(ext(full()), NONE_501, false));
  }

  /** Without runs of its own, the sheet shows its old connector's last run; with runs, or without the old part, none. */
  @Test public void theOldLastRunShowsOnlyWithoutRuns () {
    JSONObject answer = new JSONObject().put("connections", new JSONArray()).put("more", new JSONObject().put("connectors", new JSONArray()
      .put(new JSONObject().put("id", "x-sample").put("state", "connected")
        .put("lastRun", new JSONObject().put("at", 1764303000).put("ok", false).put("message", "It did not answer")))));
    Extensions.Extension none = ext(bare());
    Connect.Run r = ExtensionSheet.lastRun(Connect.overview(answer), none);
    assertEquals(1764303000L, r.at);
    assertFalse(r.ok);
    assertEquals("It did not answer", r.message);
    assertNull("it lists its own runs", ExtensionSheet.lastRun(Connect.overview(answer), ext(full())));
    assertNull("not one of the old connectors", ExtensionSheet.lastRun(Connect.overview(answer), ext(bare().put("id", "x-other"))));
    answer.remove("more");
    assertNull("no old part", ExtensionSheet.lastRun(Connect.overview(answer), none));
    assertNull("no answer", ExtensionSheet.lastRun(null, none));
  }

  @Test public void theBackupBlockSaysOnlyWhatIsTrue () {
    Extensions.Backup on = ext(full()).backup;
    List<Extensions.Destination> offOnes = destinations("off");
    // step 1: the server backs everything up, may copy it off the server, yet every destination is off
    JSONObject summary = new JSONObject().put("extensions", new JSONArray()).put("accounts", new JSONArray()).put("destinations", new JSONArray())
      .put("backup", new JSONObject().put("keyExported", true).put("offServer", true).put("last", new JSONObject().put("at", 1764303000).put("ok", true)));
    Extensions.BackupSummary s = Extensions.parse(summary).backup;
    Extensions.Backup listed = Extensions.extension(new JSONObject(full().toString()).put("backup", new JSONObject().put("on", true).put("schedule", "daily")
      .put("last", JSONObject.NULL).put("destinations", new JSONArray().put("x-disk").put("x-cloud")))).backup;
    ExtensionSheet.BackupView v = ExtensionSheet.backup(listed, s, offOnes);
    assertEquals("Backed up with everything else", v.state);
    assertTrue("no place that is off is listed beside it", v.places.isEmpty());
    assertEquals("Daily", v.schedule);
    assertEquals("the server's last backup when it has none of its own", 1764303000L, v.last.at);
    // a destination that is set up is listed by its title
    assertEquals(Collections.singletonList("Disk x"), ExtensionSheet.backup(listed, s, destinations("connected")).places.subList(0, 1));
    // off: says so and nothing else
    Extensions.Backup off = Extensions.extension(new JSONObject(full().toString()).put("backup", new JSONObject().put("on", false).put("schedule", "daily")
      .put("last", JSONObject.NULL).put("destinations", new JSONArray().put("x-disk")))).backup;
    ExtensionSheet.BackupView o = ExtensionSheet.backup(off, s, destinations("connected"));
    assertEquals("Not backed up: its backup is off", o.state);
    assertNull(o.schedule);
    assertNull(o.last);
    assertTrue(o.places.isEmpty());
    assertNull("no summary, no last", ExtensionSheet.backup(on, null, offOnes).last);
  }

  private static List<Extensions.Destination> destinations (String state) {
    JSONObject a = new JSONObject().put("extensions", new JSONArray()).put("accounts", new JSONArray()).put("backup", JSONObject.NULL)
      .put("destinations", new JSONArray()
        .put(new JSONObject().put("id", "x-disk").put("title", "Disk x").put("blurb", "").put("icon", JSONObject.NULL).put("state", state))
        .put(new JSONObject().put("id", "x-cloud").put("title", "Cloud x").put("blurb", "").put("icon", JSONObject.NULL).put("state", state)));
    return Extensions.parse(a).destinations;
  }

  @Test public void runsAndMemoryInWords () {
    Extensions.Extension e = ext(full());
    assertEquals(1, ExtensionSheet.runs(e).size());
    assertEquals("Sync", ExtensionSheet.runTitle(e.runs.get(0)));
    assertEquals("Sync now", ExtensionSheet.nowLabel(e.runs.get(0)));
    // its copy in the state shape: off, nothing goes in (what is fetched is not memory)
    assertEquals("Off: nothing goes into memory", ExtensionSheet.memoryLine(e.memory));
  }

  /**
   * His own extensions keep the old connector sheet (Turn on is the signed connector.on with a digest the extension shape
   * lacks), and so does everything on an older server; the catalogue's go to the extension sheet.
   */
  @Test public void hisOwnAndAnOlderServersKeepTheOldSheet () {
    JSONObject catalogue = bare().put("id", "x-catalog"), own = bare().put("id", "my-sample").put("source", "custom");
    JSONObject answer = new JSONObject().put("connections", new JSONArray())
      .put("extensions", new JSONArray().put(catalogue).put(own)).put("accounts", new JSONArray()).put("destinations", new JSONArray()).put("backup", JSONObject.NULL);
    Connect.Overview now = Connect.overview(answer);
    assertTrue(ExtensionSheet.usesSheet(now, "x-catalog"));
    assertFalse("his own: the old sheet", ExtensionSheet.usesSheet(now, "my-sample"));
    assertFalse("not one of its extensions", ExtensionSheet.usesSheet(now, "x-unknown"));
    Connect.Overview older = Connect.overview(new JSONObject().put("connections", new JSONArray()));
    assertFalse("an older server: the old sheet", ExtensionSheet.usesSheet(older, "x-catalog"));
    assertTrue("before any answer: the extension sheet", ExtensionSheet.usesSheet(null, "x-catalog"));
    assertFalse("before any answer, his own by its id", ExtensionSheet.usesSheet(null, "my-sample"));
  }

  /** Your connectors lists the catalogue's extensions in use, in the server's order; never his own nor a built-in connection. */
  @Test public void yourConnectorsListsTheCataloguesInUse () {
    List<Extensions.Extension> all = Arrays.asList(
      ext(bare().put("id", "x-off")),
      ext(bare().put("id", "x-on").put("state", "connected").put("on", true)),
      ext(bare().put("id", "x-failed").put("state", "failed")),
      ext(bare().put("id", "x-signed").put("accounts", new JSONArray().put(new JSONObject().put("label", "home").put("name", "Ann Example")))),
      ext(bare().put("id", "my-own").put("source", "custom").put("state", "connected").put("on", true)),
      ext(bare().put("id", "x-builtin").put("state", "connected").put("on", true)),
      // off, but what it fetched still goes into memory: listed, as Connections always did
      ext(bare().put("id", "x-memory").put("memory", new JSONObject().put("source", "x-memory").put("on", true).put("episodes", 3).put("ready", 0))),
      ext(bare().put("id", "x-memory-off").put("memory", new JSONObject().put("source", "x-memory-off").put("on", false).put("episodes", 0).put("ready", 0))));
    List<String> ids = new ArrayList<>();
    for (Extensions.Extension e : ExtensionSheet.inUse(all, Collections.singleton("x-builtin"))) ids.add(e.id);
    assertEquals(Arrays.asList("x-on", "x-failed", "x-signed", "x-memory"), ids);
    assertTrue(ExtensionSheet.inUse(null, NONE_501).isEmpty());
  }

  /**
   * Your connectors never loses a service: an old connector in use keeps its old row unless the extension sheet takes it
   * (the server lists it as one of its extensions): his own, one the server does not list, every one on an older server.
   */
  @Test public void yourConnectorsKeepsEveryOldConnectorTheSheetDoesNotTake () {
    JSONObject more = new JSONObject().put("connectors", new JSONArray()
      .put(new JSONObject().put("id", "x-catalog").put("state", "connected"))
      .put(new JSONObject().put("id", "x-unlisted").put("state", "connected"))
      .put(new JSONObject().put("id", "x-idle").put("state", "off"))
      .put(new JSONObject().put("id", "my-sample").put("source", "custom").put("state", "connected")));
    JSONObject answer = new JSONObject().put("connections", new JSONArray()).put("more", more)
      .put("extensions", new JSONArray().put(bare().put("id", "x-catalog").put("state", "connected").put("on", true)))
      .put("accounts", new JSONArray()).put("destinations", new JSONArray()).put("backup", JSONObject.NULL);
    List<String> ids = new ArrayList<>();
    for (Connect.Connector c : ExtensionSheet.oldInUse(Connect.overview(answer))) ids.add(c.id);
    assertEquals(Arrays.asList("x-unlisted", "my-sample"), ids);
    answer.remove("extensions");
    ids.clear();
    for (Connect.Connector c : ExtensionSheet.oldInUse(Connect.overview(answer))) ids.add(c.id);
    assertEquals("an older server: all of them", Arrays.asList("x-catalog", "x-unlisted", "my-sample"), ids);
    assertTrue(ExtensionSheet.oldInUse(null).isEmpty());
    // Add a service: the catalogue connectors the server does not list as extensions keep their old row
    Connect.Overview withExt = Connect.overview(new JSONObject(answer.toString()).put("extensions",
      new JSONArray().put(bare().put("id", "x-catalog").put("state", "connected").put("on", true))));
    List<String> shown = new ArrayList<>();
    for (Connect.Connector c : ExtensionSheet.oldOnly(withExt, withExt.more.connectors)) shown.add(c.id);
    assertEquals(Arrays.asList("x-unlisted", "x-idle", "my-sample"), shown);
    assertTrue(ExtensionSheet.oldOnly(withExt, null).isEmpty());
  }

  @Test public void theWebSignInStaysOnItsOwnHost () {
    String start = "https://accounts.example.com/signin?x=1";
    assertTrue(ExtensionSheet.webPage("https://accounts.example.com/next", start));
    assertTrue(ExtensionSheet.webPage("https://eu.accounts.example.com/", start));
    assertFalse("another site", ExtensionSheet.webPage("https://example.org/", start));
    assertFalse("a look-alike", ExtensionSheet.webPage("https://accounts.example.com.example.org/", start));
    assertFalse("its parent", ExtensionSheet.webPage("https://example.com/", start));
    assertFalse("plain http", ExtensionSheet.webPage("http://accounts.example.com/", start));
    assertFalse("a user part", ExtensionSheet.webPage("https://user@accounts.example.com/", start));
    assertEquals("https://accounts.example.com", ExtensionSheet.origin(start));
    assertNull(ExtensionSheet.origin("http://accounts.example.com/"));
    assertEquals("v1", ExtensionSheet.cookie("a=0; session_token=v1; b=2", "session_token"));
    assertNull(ExtensionSheet.cookie("a=0; session_token=; b=2", "session_token"));
    assertNull(ExtensionSheet.cookie("xsession_token=v1", "session_token"));
    assertNull(ExtensionSheet.cookie(null, "session_token"));
  }
}

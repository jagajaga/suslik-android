/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Keys are called by what they are ("WhatsApp backup key"), never by their variable name (WHATSAPP_DECRYPTION_KEY),
 * anywhere a person reads Settings ▸ Connections or the Secrets key pages: the variable name is only for links and the
 * API (suslik docs/API.md: `needsKeys[].label`, `Secret.label`). Two halves: everything the screens show from the
 * demo's answers, driven through every state, and every sentence the app itself writes there (its string literals).
 */
public class ConnectKeyNamesGuardTest {
  /** A variable name: upper case words joined by underscores. */
  static final Pattern VARIABLE = Pattern.compile("\\b[A-Z][A-Z0-9]*_[A-Z0-9_]+\\b");
  private static final Path APP = Paths.get("../app/src/main/java/me/jagajaga/suslik");
  /** A string literal, with Kotlin's escapes; the app's texts are those with words and a space (a bare KEY_NAME is code). */
  private static final Pattern LITERAL = Pattern.compile("\"((?:[^\"\\\\\\n]|\\\\.)*)\"");

  private final AtomicLong now = new AtomicLong(1_770_000_000_000L);

  @Before public void clock () {
    DemoConnect.clock = now::get;
    DemoSecrets.clock = now::get;
    DemoConnect.INSTANCE.reset();
    DemoSecrets.INSTANCE.reset();
  }

  @After public void restore () {
    DemoConnect.clock = System::currentTimeMillis;
    DemoSecrets.clock = System::currentTimeMillis;
    DemoConnect.INSTANCE.reset();
    DemoSecrets.INSTANCE.reset();
  }

  /** The variable names in [shown] ("" when none). */
  static List<String> variables (String shown) {
    List<String> out = new ArrayList<>();
    Matcher m = VARIABLE.matcher(shown == null ? "" : shown);
    while (m.find()) out.add(m.group());
    return out;
  }

  /** What a text shows: without its ${…} and $name parts (code, filled in at run time). */
  static String shownPart (String literal) {
    return literal.replaceAll("\\$\\{[^}]*\\}", " ").replaceAll("\\$[A-Za-z_][A-Za-z0-9_]*", " ");
  }

  static List<String> texts (String source) {
    List<String> out = new ArrayList<>();
    // Comments are not shown: block comments and whole-line ones (a "//" inside a line may be a URL's).
    String code = source.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("(?m)^\\s*//.*$", "");
    Matcher m = LITERAL.matcher(code);
    while (m.find()) if (m.group(1).contains(" ")) out.add(shownPart(m.group(1)));
    return out;
  }

  @Test public void theDetectorCatchesAVariableName () {
    // The guard below can fail: a key name planted where the screens read it is found, a label is not.
    assertEquals(java.util.Arrays.asList("WHATSAPP_DECRYPTION_KEY"), variables("Needs WHATSAPP_DECRYPTION_KEY (Settings ▸ Secrets)"));
    assertEquals(java.util.Arrays.asList("TEST_DUMMY_"), variables("Slack keys and TEST_DUMMY_* restart nothing."));
    assertTrue(variables("Set the WhatsApp backup key… · API keys · OAuth · 64-digit key").isEmpty());
    List<String> planted = new ArrayList<>();
    for (String t : texts("add(note(\"Remove OPENAI_API_KEY now?\")); add(note(\"Remove ${key} now?\")); put(\"ANTHROPIC_API_KEY\")")) planted.addAll(variables(t));
    assertEquals("in a text; ${key} and a bare name are code, not text", java.util.Arrays.asList("OPENAI_API_KEY"), planted);
  }

  private static SecretsClient connector () {
    return new SecretsClient(DemoConnect.INSTANCE, "offline");
  }

  private static JSONObject secrets () {
    SecretsClient.Result r = new SecretsClient(DemoSecrets.INSTANCE, "offline").get("/api/v1/secrets");
    assertTrue(r.ok());
    return r.json();
  }

  /** Everything the Connections pages show of the demo's answer now: rows, details, sign-ins, missing keys' buttons. */
  private void collect (List<String> shown, String where) {
    SecretsClient.Result r = connector().get(Connect.BASE);
    assertTrue(r.ok());
    Connect.Overview o = Connect.overview(r.json());
    JSONObject s = secrets();
    if (o.busyMessage != null) shown.add(where + " busy: " + o.busyMessage);
    for (Connect.Connection c : o.connections) {
      shown.add(where + " " + c.id + " title: " + c.title);
      shown.add(where + " " + c.id + " blurb: " + c.blurb);
      shown.add(where + " " + c.id + " detail: " + c.detail);
      for (Connect.Account a : c.accounts) shown.add(where + " " + c.id + " account: " + a.label + " " + a.email);
      if (c.history != null) shown.add(where + " " + c.id + " history: " + c.history.message);
      for (String k : c.needs) shown.add(where + " " + c.id + " needs: " + Connect.needLabel(c, k, s));
      if (c.login != null) {
        shown.add(where + " " + c.id + " login: " + c.login.message);
        shown.add(where + " " + c.id + " hint: " + c.login.hint);
        String f = Connect.failure(c.login);
        if (f != null) shown.add(where + " " + c.id + " failure: " + f);
      }
    }
    more(shown, where, o.more);
  }

  /** The server's summary of a definition, as the connector and approval sheets show it. */
  private static void summary (List<String> shown, String where, Connect.Summary s) {
    for (String t : s.fetches) shown.add(where + " fetches: " + t);
    for (String t : s.domains) shown.add(where + " from: " + t);
    for (String t : s.stores) shown.add(where + " stores: " + t);
    for (Connect.Need n : s.needs) shown.add(where + " needs: " + n.label);
    shown.add(where + " every: " + s.every);
  }

  /** What the catalog, a connector's page and Your connectors show of `more`. */
  private static void more (List<String> shown, String where, Connect.More m) {
    if (m == null) return;
    for (Connect.Connector c : m.connectors) {
      for (String t : new String[] {c.title, c.blurb, c.reads, c.detail}) shown.add(where + " " + c.id + ": " + t);
      for (String t : c.steps) shown.add(where + " " + c.id + " step: " + t);
      for (Connect.Field f : c.fields) shown.add(where + " " + c.id + " field: " + f.label + " / " + f.hint + " / " + f.placeholder);
      for (String label : c.needsKeys.values()) shown.add(where + " " + c.id + " needs: " + label);
      for (Connect.MoreAccount a : c.accounts) shown.add(where + " " + c.id + " account: " + a.name + " " + a.label);
      if (c.link != null) shown.add(where + " " + c.id + " link: " + c.link.title);
      for (Connect.Auth a : c.auth) {
        shown.add(where + " " + c.id + " auth: " + a.label);
        for (String t : a.steps) shown.add(where + " " + c.id + " auth step: " + t);
        if (a.field != null) shown.add(where + " " + c.id + " auth field: " + a.field.label + " / " + a.field.hint);
      }
      summary(shown, where + " " + c.id, c.summary);
      if (c.lastRun != null) shown.add(where + " " + c.id + " last run: " + c.lastRun.message);
    }
    for (Connect.Proposal p : m.proposals) shown.add(where + " proposal: " + p.title);
    for (Connect.Custom c : m.custom) shown.add(where + " custom: " + c.name + " " + c.detail + " " + c.header);
    shown.add(where + " customWhy: " + m.customWhy);
  }

  private static void refusal (List<String> shown, SecretsClient.Result r, String where) {
    if (!r.ok() && r.problem != null) shown.add(where + " refused: " + r.problem.message);
  }

  @Test public void noScreenModelFromTheDemoShowsAVariableName () {
    List<String> shown = new ArrayList<>();
    SecretsClient c = connector();
    collect(shown, "start");
    // WhatsApp's key missing: its row, its button, and the refusal when he tries anyway.
    refusal(shown, c.post("/api/v1/connect/whatsapp/login", "{\"email\":\"ann@example.com\",\"numbers\":\"447700900123\"}"), "whatsapp");
    refusal(shown, c.post("/api/v1/connect/google/login", "{\"label\":\"Bad\",\"redirectUri\":\"http://127.0.0.1:5000/\"}"), "google");
    refusal(shown, c.post("/api/v1/connect/bot/login", "{\"token\":\"1:x\"}"), "bot");
    // Telegram by its login link: the link, Yes in Telegram, the cloud password, signed in, importing, imported.
    c.post("/api/v1/connect/telegram/login", "{}");
    collect(shown, "telegram starting");
    now.addAndGet(1600);
    collect(shown, "telegram link");
    DemoConnect.INSTANCE.telegramConfirmed(true);
    collect(shown, "telegram password");
    c.post("/api/v1/connect/telegram/password", "{\"password\":\"meow\"}");
    now.addAndGet(1600);
    collect(shown, "telegram importing");
    now.addAndGet(7000);
    collect(shown, "telegram imported");
    // Telegram again (its QR code for another device), the bot waiting and failing, Google, Tailscale, meeting notes.
    c.post("/api/v1/connect/telegram/login", "{}");
    now.addAndGet(1600);
    collect(shown, "telegram qr");
    c.post("/api/v1/connect/bot/login", "{\"token\":\"123456789:BADEXAMPLE0123456789abcdefEXAMPLE\"}");
    collect(shown, "bot failed");
    c.post("/api/v1/connect/bot/login", "{\"token\":\"123456789:AAHEXAMPLE0123456789abcdefEXAMPLE\"}");
    collect(shown, "bot waiting");
    c.post("/api/v1/connect/google/login", "{\"label\":\"work\",\"redirectUri\":\"http://127.0.0.1:5000/\"}");
    collect(shown, "google");
    now.addAndGet(5000);
    c.post("/api/v1/connect/tailnet/login", "{}");
    collect(shown, "tailnet");
    c.call("PUT", "/api/v1/connect/meetings/module", "{\"on\":true}");
    collect(shown, "meetings switching");
    // WhatsApp once its key is set: ready, then its sign-in.
    DemoSecrets.INSTANCE.markSet("WHATSAPP_DECRYPTION_KEY", "9e1f");
    collect(shown, "whatsapp key set");
    // More connectors: Garmin's second form (the emailed code), a refused Slack token, Fireflies' key set; the bundled catalog.
    refusal(shown, c.post("/api/v1/connect/more/slack", "{\"values\":{\"label\":\"Bad!\",\"token\":\"x\"}}"), "slack");
    c.post("/api/v1/connect/more/slack", "{\"values\":{\"label\":\"lakeside\",\"token\":\"xoxp-1234567890-BADefghij-XYZ\"}}");
    c.post("/api/v1/connect/more/garmin", "{\"values\":{\"email\":\"adrian@example.com\",\"password\":\"x\"}}");
    collect(shown, "garmin code");
    refusal(shown, c.post("/api/v1/connect/more/fireflies", "{\"values\":{}}"), "fireflies");
    DemoSecrets.INSTANCE.markSet("FIREFLIES_API_KEY", "ab12");
    collect(shown, "fireflies key set");
    more(shown, "bundled", Connect.bundledMore());

    List<String> bad = shown.stream().filter(t -> !variables(t).isEmpty()).collect(Collectors.toList());
    assertEquals("what the Connections pages show, with a variable name in it", new ArrayList<String>(), bad);
    assertTrue("the missing key's button was among them", shown.contains("start whatsapp needs: WhatsApp backup key"));
    assertTrue("a connector's missing key too", shown.contains("start fireflies needs: Fireflies API key"));
    assertTrue("and the bundled catalog's", shown.contains("bundled fireflies needs: Fireflies API key"));
  }

  @Test public void theSecretsKeyPagesNameEveryKeyInWords () {
    for (boolean onlyKeys : new boolean[] {false, true}) {
      DemoSecrets.INSTANCE.setOnlyKeys(onlyKeys);
      JSONObject o = secrets();
      JSONArray list = o.optJSONArray("secrets");
      assertTrue(list != null && list.length() > 0);
      for (int i = 0; i < list.length(); i++) {
        JSONObject s = list.getJSONObject(i);
        String key = s.getString("key");
        String name = Secrets.keyLabel(s, key);
        assertTrue(key + " is called '" + name + "'", variables(name).isEmpty());
        assertFalse(key + ": never the variable name", name.equals(key));
        assertTrue(key + "'s description", variables(s.optString("description")).isEmpty());
      }
    }
    assertEquals("WhatsApp backup key", Secrets.labelOf(secrets(), "WHATSAPP_DECRYPTION_KEY"));
    // The web panel sends no label: the description, then the name in words, never the name itself.
    assertEquals("For trying", Secrets.keyLabel(new JSONObject().put("key", "TEST_DUMMY_KEY").put("label", "").put("description", "For trying"), "TEST_DUMMY_KEY"));
    assertEquals("Openai api key", Secrets.keyLabel(null, "OPENAI_API_KEY"));
    assertEquals("Openai api key", Secrets.labelOf(new JSONObject(), "OPENAI_API_KEY"));
  }

  @Test public void aConnectionsOwnLabelComesFirst () {
    Connect.Connection c = Connect.connection(new JSONObject().put("id", "meetings").put("state", "needs_keys")
      .put("needs", new JSONArray().put("ELEVENLABS_API_KEY").put("ANTHROPIC_API_KEY"))
      .put("needsKeys", new JSONArray().put(new JSONObject().put("key", "ELEVENLABS_API_KEY").put("label", "ElevenLabs API key"))));
    assertEquals("ElevenLabs API key", Connect.needLabel(c, "ELEVENLABS_API_KEY", null));
    assertEquals("no label from the connection: the Secrets catalog's", "Anthropic API key", Connect.needLabel(c, "ANTHROPIC_API_KEY", secrets()));
    assertEquals("an older server, nothing in the catalog: words", "Anthropic api key", Connect.needLabel(c, "ANTHROPIC_API_KEY", null));
  }

  private static List<Path> sources () throws IOException {
    List<Path> out = new ArrayList<>();
    try (Stream<Path> s = Files.list(APP.resolve("connect"))) {
      s.filter(p -> p.toString().endsWith(".kt")).forEach(out::add);
    }
    try (Stream<Path> s = Files.list(APP.resolve("secure"))) {
      s.filter(p -> p.toString().endsWith(".kt")).forEach(out::add); // the Secrets pages, its key list and key pages
    }
    return out;
  }

  @Test public void noSentenceTheAppWritesThereNamesAVariable () throws IOException {
    List<String> bad = new ArrayList<>();
    int texts = 0;
    for (Path p : sources()) {
      String src = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
      for (String t : texts(src)) {
        texts++;
        for (String v : variables(t)) bad.add(p.getFileName() + ": " + v + " in \"" + t.trim() + "\"");
      }
    }
    assertTrue("read the pages' texts (" + texts + ")", texts > 100);
    assertEquals("texts naming a variable", new ArrayList<String>(), bad);
  }
}

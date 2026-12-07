package me.jagajaga.suslik.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Settings ▸ Connections (suslik docs/API.md "Connections"): the answers read as the contract writes them, what each
 * row shows, the checks of what he types, the QR code's pixels, Google's loopback redirect, and the demo connector.
 */
public class ConnectTest {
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

  // ---------------------------------------------------------------- the contract's answers

  static final String SAMPLE = "{\"connections\":["
    + "{\"id\":\"bot\",\"title\":\"Telegram bot\",\"blurb\":\"b\",\"kind\":\"token\",\"state\":\"ready\",\"detail\":\"Paste the token\",\"needs\":[],\"module\":null,\"accounts\":[],\"login\":null},"
    + "{\"id\":\"google\",\"title\":\"Gmail and Calendar\",\"blurb\":\"g\",\"kind\":\"signin\",\"state\":\"connected\",\"detail\":\"Connected: ann@example.com\",\"needs\":[],"
    + "\"module\":{\"name\":\"google\",\"on\":true},\"accounts\":[{\"label\":\"personal\",\"email\":\"ann@example.com\"}],\"login\":{\"id\":\"google\",\"state\":\"done\",\"message\":\"ok\",\"at\":1}},"
    + "{\"id\":\"whatsapp\",\"title\":\"WhatsApp\",\"blurb\":\"w\",\"kind\":\"signin\",\"state\":\"needs_keys\",\"detail\":\"Needs\",\"needs\":[\"WHATSAPP_DECRYPTION_KEY\"],\"module\":{\"name\":\"whatsapp-backup\",\"on\":false},\"accounts\":[],\"login\":null},"
    + "{\"id\":\"telegram\",\"title\":\"Telegram account\",\"blurb\":\"t\",\"kind\":\"signin\",\"state\":\"ready\",\"detail\":\"\",\"needs\":[],\"module\":{\"name\":\"telegram-backup\",\"on\":true},\"accounts\":[],"
    + "\"login\":{\"id\":\"telegram\",\"state\":\"qr\",\"message\":\"Scan\",\"at\":2,\"expires\":99,\"qr\":{\"size\":21,\"rows\":[]}}},"
    + "{\"id\":\"tailnet\",\"title\":\"Tailscale\",\"blurb\":\"ts\",\"kind\":\"toggle\",\"state\":\"switching\",\"detail\":\"Switching on…\",\"needs\":[],\"module\":{\"name\":\"tailscale\",\"on\":false},\"accounts\":[],\"login\":null},"
    + "{\"id\":\"meetings\",\"title\":\"Meeting notes\",\"blurb\":\"m\",\"kind\":\"toggle\",\"state\":\"off\",\"detail\":\"Off\",\"needs\":[],\"module\":{\"name\":\"meetings\",\"on\":false},\"accounts\":[],\"login\":null}"
    + "],\"busy\":{\"id\":\"tailnet\",\"message\":\"Switching on Tailscale…\",\"at\":5}}";

  @Test public void readsTheOverviewInTheContractsOrder () {
    Connect.Overview o = Connect.overview(new JSONObject(SAMPLE));
    assertNotNull(o);
    List<String> ids = new ArrayList<>();
    for (Connect.Connection c : o.connections) ids.add(c.id);
    assertEquals(Connect.IDS, ids);
    assertTrue(o.isBusy());
    assertEquals("tailnet", o.busyId);
    assertTrue(o.isMoving());
    Connect.Connection g = o.get("google");
    assertEquals("Connected: ann@example.com", g.detail);
    assertEquals("google", g.module);
    assertTrue(g.moduleOn);
    assertEquals("ann@example.com", g.accounts.get(0).email);
    assertNull("a finished sign-in is not running", g.runningLogin());
    Connect.Connection b = o.get("bot");
    assertFalse(b.hasModule());
    assertEquals(1, o.get("whatsapp").needs.size());
    // A malformed QR draws nothing (rows missing), but the state is still read.
    Connect.Login l = o.get("telegram").runningLogin();
    assertEquals("qr", l.state);
    assertNull(l.qr);
    assertEquals(99, l.expires);
    assertNull(Connect.overview(new JSONObject("{}")));
  }

  @Test public void rowsTone () {
    Connect.Overview o = Connect.overview(new JSONObject(SAMPLE));
    assertEquals(Connect.Tone.CONNECTED, Connect.tone(o.get("google")));
    assertEquals(Connect.Tone.NEEDS_KEYS, Connect.tone(o.get("whatsapp")));
    assertEquals("a sign-in running", Connect.Tone.MOVING, Connect.tone(o.get("telegram")));
    assertEquals(Connect.Tone.ON, Connect.tone(o.get("bot")));
    assertEquals(Connect.Tone.MOVING, Connect.tone(o.get("tailnet")));
    assertEquals(Connect.Tone.OFF, Connect.tone(o.get("meetings")));
    assertArrayEquals(new int[] {1, 1, 6}, Connect.counts(o));
    assertFalse("switching: no sign-in yet", Connect.offersTailnetSignIn(o.get("tailnet")));
    Connect.Connection on = Connect.connection(new JSONObject("{\"id\":\"tailnet\",\"kind\":\"toggle\",\"state\":\"ready\",\"module\":{\"name\":\"tailscale\",\"on\":true}}"));
    assertTrue(Connect.offersTailnetSignIn(on));
    assertEquals("Tailscale on but not signed in is not connected", Connect.Tone.ON, Connect.tone(on));
    Connect.Connection meet = Connect.connection(new JSONObject("{\"id\":\"meetings\",\"kind\":\"toggle\",\"state\":\"ready\",\"module\":{\"name\":\"meetings\",\"on\":true}}"));
    assertEquals("meeting notes have no sign-in: on is working", Connect.Tone.CONNECTED, Connect.tone(meet));
    Connect.Connection failed = Connect.connection(new JSONObject("{\"id\":\"bot\",\"kind\":\"token\",\"state\":\"failed\",\"detail\":\"Telegram does not know this token\"}"));
    assertEquals(Connect.Tone.FAILED, Connect.tone(failed));
  }

  @Test public void loginStates () {
    for (String s : new String[] {"done", "failed", "cancelled"}) assertTrue(s, Connect.login(new JSONObject().put("state", s)).isFinal());
    for (String s : new String[] {"starting", "open_url", "qr", "password", "waiting"}) assertTrue(s, Connect.login(new JSONObject().put("state", s)).isRunning());
    assertNull(Connect.login(new JSONObject()));
    Connect.Login p = Connect.login(new JSONObject("{\"state\":\"password\",\"message\":\"m\",\"hint\":\"\"}"));
    assertEquals("", p.hint);
  }

  // ---------------------------------------------------------------- what he types

  @Test public void botToken () {
    // Fake tokens: digits, a colon, AAH and an EXAMPLE pattern (no real bot).
    assertTrue(Connect.botTokenOk("123456789:AAHEXAMPLE0123456789abcdefEXAMPLE"));
    assertTrue(Connect.botTokenOk("12345:" + "a".repeat(30)));
    assertFalse("too short a secret part", Connect.botTokenOk("123456789:AAHEXAMPLE0123456789abcdef"));
    assertFalse("4 digits", Connect.botTokenOk("1234:" + "a".repeat(35)));
    assertFalse("13 digits", Connect.botTokenOk("1234567890123:" + "a".repeat(35)));
    assertFalse("no colon", Connect.botTokenOk("123456789AAHEXAMPLE0123456789abcdefEXAMPLE"));
    assertFalse("other characters", Connect.botTokenOk("123456789:AAHEXAMPLE0123456789abcdef$EXAMPLE"));
    assertFalse(Connect.botTokenOk(null));
    assertEquals("pasted with spaces and a line break", "123456789:AAHEXAMPLE0123456789abcdefEXAMPLE", Connect.botToken(" 123456789:AAHEXAMPLE0123456\n789abcdefEXAMPLE "));
  }

  @Test public void nicknames () {
    assertEquals("work", Connect.label("  Work "));
    assertTrue(Connect.labelOk("personal"));
    assertTrue(Connect.labelOk("w2_x"));
    assertFalse(Connect.labelOk("2work"));
    assertFalse(Connect.labelOk("a".repeat(17)));
    assertFalse(Connect.labelOk("my work"));
    assertFalse(Connect.labelOk(""));
  }

  @Test public void whatsappNumbers () {
    assertEquals("447700900123", Connect.numbers("+44 7700 900123"));
    assertEquals("447700900123 79120000000", Connect.numbers("+44 7700 900123, +7 (912) 000-00-00"));
    assertEquals("447700900123 79120000000", Connect.numbers("447700900123 79120000000"));
    assertEquals("447700900123 79120000000", Connect.numbers("447700900123\n79120000000\n"));
    assertEquals("", Connect.numbers(" , "));
    assertTrue(Connect.numbersOk(Connect.numbers("+44 7700 900123, +7 912 000 00 00")));
    assertFalse("too short", Connect.numbersOk(Connect.numbers("12345")));
    assertFalse("letters", Connect.numbersOk(Connect.numbers("44 77 abc")));
    assertTrue(Connect.emailOk(" ann@example.com "));
    assertFalse(Connect.emailOk("ann@example"));
    assertFalse(Connect.emailOk("ann example.com"));
  }

  // ---------------------------------------------------------------- the QR code

  private static JSONArray rows (String... r) {
    JSONArray a = new JSONArray();
    for (String s : r) a.put(s);
    return a;
  }

  @Test public void qrMatrixIsCheckedWhole () {
    String[] demo = DemoConnect.qrRows();
    assertEquals(25, demo.length);
    boolean[][] m = Connect.qr(25, rows(demo));
    assertNotNull(m);
    // The finder squares' corners: dark ring, light gap, dark core.
    assertTrue(m[0][0]);
    assertTrue(m[0][6]);
    assertFalse(m[1][1]);
    assertTrue(m[3][3]);
    assertTrue(m[0][24]);
    assertTrue(m[24][0]);
    assertFalse("the separator", m[7][7]);
    String[] bad = demo.clone();
    bad[3] = bad[3].substring(1);
    assertNull("a short row", Connect.qr(25, rows(bad)));
    bad = demo.clone();
    bad[3] = bad[3].replace('1', '2');
    assertNull("not 0/1", Connect.qr(25, rows(bad)));
    assertNull("a size that is not a QR's", Connect.qr(5, rows("00000", "00000", "00000", "00000", "00000")));
    assertNull("rows missing", Connect.qr(25, rows(demo[0])));
  }

  @Test public void qrPixelsAreWholeModulesWithAFourModuleBorder () {
    boolean[][] m = Connect.qr(25, rows(DemoConnect.qrRows()));
    // 33 modules with the border; 300 px of room → 9 px a module, 297 px square.
    assertEquals(9, Connect.qrScale(25, 300));
    assertEquals(297, Connect.qrSide(25, 9));
    assertEquals("never 0 px", 1, Connect.qrScale(25, 10));
    for (int scale : new int[] {1, 4, 9}) {
      int side = Connect.qrSide(25, scale);
      int[] px = Connect.qrPixels(m, scale);
      assertEquals(side * side, px.length);
      for (int y = 0; y < side; y++) {
        for (int x = 0; x < side; x++) {
          int my = y / scale - Connect.QUIET, mx = x / scale - Connect.QUIET;
          boolean dark = my >= 0 && mx >= 0 && my < 25 && mx < 25 && m[my][mx];
          int p = px[y * side + x];
          assertEquals("only black and white, opaque (" + x + "," + y + " at " + scale + ")", dark ? 0xFF000000 : 0xFFFFFFFF, p);
        }
      }
      // The border: every pixel of the first and last 4 modules white.
      for (int i = 0; i < side; i++) {
        for (int b = 0; b < Connect.QUIET * scale; b++) {
          assertEquals(0xFFFFFFFF, px[b * side + i]);
          assertEquals(0xFFFFFFFF, px[(side - 1 - b) * side + i]);
          assertEquals(0xFFFFFFFF, px[i * side + b]);
          assertEquals(0xFFFFFFFF, px[i * side + side - 1 - b]);
        }
      }
      // The first dark pixel is the top-left finder's corner, right after the border.
      int first = 0;
      while (px[first] != 0xFF000000) first++;
      assertEquals(Connect.QUIET * scale * side + Connect.QUIET * scale, first);
    }
  }

  // ---------------------------------------------------------------- Google's loopback redirect

  @Test public void loopbackRedirect () {
    Connect.Redirect r = Connect.redirect("GET /?state=st42&code=4%2F0AQlEd8x&scope=email HTTP/1.1", "st42");
    assertEquals(Connect.Redirect.Kind.CODE, r.kind);
    assertEquals("4/0AQlEd8x", r.value);
    r = Connect.redirect("GET /?error=access_denied&state=st42 HTTP/1.1", "st42");
    assertEquals(Connect.Redirect.Kind.ERROR, r.kind);
    assertEquals("access_denied", r.value);
    assertEquals("an error without the sign-in's state ends nothing", Connect.Redirect.Kind.WRONG_STATE,
      Connect.redirect("GET /?error=access_denied HTTP/1.1", "st42").kind);
    assertEquals(Connect.Redirect.Kind.WRONG_STATE, Connect.redirect("GET /?error=access_denied&state=other HTTP/1.1", "st42").kind);
    r = Connect.redirect("GET /?code=abc&state=other HTTP/1.1", "st42");
    assertEquals("another sign-in's state: its code is not used", Connect.Redirect.Kind.WRONG_STATE, r.kind);
    assertEquals("", r.value);
    assertEquals(Connect.Redirect.Kind.WRONG_STATE, Connect.redirect("GET /?code=abc HTTP/1.1", "st42").kind);
    assertEquals("no expected state: nothing is trusted", Connect.Redirect.Kind.WRONG_STATE, Connect.redirect("GET /?code=abc&state= HTTP/1.1", "").kind);
    assertEquals("the favicon", Connect.Redirect.Kind.OTHER, Connect.redirect("GET /favicon.ico HTTP/1.1", "st42").kind);
    assertEquals(Connect.Redirect.Kind.OTHER, Connect.redirect("POST /?code=abc&state=st42 HTTP/1.1", "st42").kind);
    assertEquals(Connect.Redirect.Kind.OTHER, Connect.redirect("GET / HTTP/1.1", "st42").kind);
    assertEquals(Connect.Redirect.Kind.OTHER, Connect.redirect("", "st42").kind);
    assertEquals(Connect.Redirect.Kind.OTHER, Connect.redirect(null, "st42").kind);
    assertEquals("http://127.0.0.1:43123/", Connect.redirectUri(43123));
    assertEquals("st9", Connect.query("https://accounts.google.com/o/oauth2/v2/auth?client_id=x&state=st9#frag", "state"));
    assertEquals("", Connect.query("https://x/?a=1", "state"));
    String page = new String(Connect.loopbackPage("Done <ok>", "You can go back to Suslik", "Open Suslik"), java.nio.charset.StandardCharsets.UTF_8);
    assertTrue(page.contains("Done &lt;ok&gt;"));
    assertTrue(page.contains("suslik://settings/connections"));
  }

  @Test public void whatsappCookieAndPages () {
    assertNull(Connect.oauthToken(null));
    assertNull(Connect.oauthToken("NID=1; SID=2"));
    assertNull(Connect.oauthToken("oauth_token=; SID=2"));
    assertEquals("oauth2_4/0AbC", Connect.oauthToken("NID=1; oauth_token=oauth2_4/0AbC; SID=2"));
    assertTrue(Connect.googlePage("https://accounts.google.com/EmbeddedSetup"));
    assertTrue(Connect.googlePage("https://ssl.gstatic.com/accounts/x.js"));
    assertFalse(Connect.googlePage("http://accounts.google.com/"));
    assertFalse(Connect.googlePage("https://accounts.google.com.evil.example/"));
    assertFalse(Connect.googlePage("https://evil.example/?u=accounts.google.com"));
    assertFalse(Connect.googlePage("https://notgoogle.com/"));
  }

  // ---------------------------------------------------------------- the demo connector

  private SecretsClient client () {
    return new SecretsClient(DemoConnect.INSTANCE, "offline");
  }

  private Connect.Overview overview () {
    SecretsClient.Result r = client().get(Connect.BASE);
    assertTrue(r.ok());
    return Connect.overview(r.json());
  }

  private Connect.Login login (SecretsClient.Result r) {
    assertTrue(String.valueOf(r.problem), r.ok());
    return Connect.login(r.json());
  }

  @Test public void demoStartsWithTheCaptureStates () {
    Connect.Overview o = overview();
    assertEquals(Connect.IDS.size(), o.connections.size());
    assertEquals("connected", o.get("google").state);
    assertEquals("needs_keys", o.get("whatsapp").state);
    assertEquals("WHATSAPP_DECRYPTION_KEY", o.get("whatsapp").needs.get(0));
    assertEquals("ready", o.get("telegram").state);
    assertEquals("ready", o.get("bot").state);
    assertEquals("off", o.get("meetings").state);
    assertEquals("switching", o.get("tailnet").state);
    assertEquals("tailnet", o.busyId);
    // One switch at a time.
    SecretsClient.Result r = client().call("PUT", "/api/v1/connect/meetings/module", "{\"on\":true}");
    assertEquals("busy", r.problem.code);
    now.addAndGet(26_000);
    o = overview();
    assertEquals("ready", o.get("tailnet").state);
    assertNull(o.busyId);
    assertTrue(Connect.offersTailnetSignIn(o.get("tailnet")));
  }

  @Test public void demoGoogleTakesTheCodeOnceWithItsState () {
    SecretsClient c = client();
    assertEquals("bad_request", c.post("/api/v1/connect/google/login", "{\"label\":\"Work\",\"redirectUri\":\"http://127.0.0.1:5000/\"}").problem.code);
    assertEquals("bad_request", c.post("/api/v1/connect/google/login", "{\"label\":\"work\",\"redirectUri\":\"http://example.com/\"}").problem.code);
    Connect.Login l = login(c.post("/api/v1/connect/google/login", "{\"label\":\"work\",\"redirectUri\":\"http://127.0.0.1:5000/\"}"));
    assertEquals("open_url", l.state);
    assertTrue(Connect.openable(l.url));
    String state = Connect.query(l.url, "state");
    assertEquals("http://127.0.0.1:5000/", Connect.query(l.url, "redirect_uri"));
    assertEquals("wrong_state", c.post("/api/v1/connect/google/code", "{\"state\":\"nope\",\"code\":\"x\"}").problem.code);
    assertEquals("waiting", login(c.post("/api/v1/connect/google/code", new JSONObject().put("state", state).put("code", "4/x").toString())).state);
    assertEquals("a state is good once", "wrong_state", c.post("/api/v1/connect/google/code", new JSONObject().put("state", state).put("code", "4/x").toString()).problem.code);
    now.addAndGet(2000);
    assertEquals("done", login(c.get("/api/v1/connect/google/login")).state);
    Connect.Connection g = overview().get("google");
    assertEquals(2, g.accounts.size());
    assertEquals("work@example.com", g.accounts.get(1).email);
  }

  @Test public void demoTelegramQrPasswordAndCancel () {
    SecretsClient c = client();
    assertEquals("starting", login(c.post("/api/v1/connect/telegram/login", "{}")).state);
    now.addAndGet(1600);
    Connect.Login l = login(c.get("/api/v1/connect/telegram/login"));
    assertEquals("qr", l.state);
    assertNotNull(l.qr);
    assertEquals(25, l.qr.length);
    assertEquals("wrong_state", c.post("/api/v1/connect/telegram/password", "{\"password\":\"x\"}").problem.code);
    assertTrue(DemoConnect.INSTANCE.askTelegramPassword());
    l = login(c.get("/api/v1/connect/telegram/login"));
    assertEquals("password", l.state);
    assertEquals("my usual one", l.hint);
    assertNull(l.qr);
    assertEquals("waiting", login(c.post("/api/v1/connect/telegram/password", "{\"password\":\"meow\"}")).state);
    now.addAndGet(1600);
    assertEquals("done", login(c.get("/api/v1/connect/telegram/login")).state);
    assertEquals("connected", overview().get("telegram").state);
    // Another sign-in, cancelled.
    login(c.post("/api/v1/connect/telegram/login", "{}"));
    assertEquals("cancelled", login(c.call("DELETE", "/api/v1/connect/telegram/login", null)).state);
  }

  // ---------------------------------------------------------------- Telegram's login link, the history, WhatsApp's key

  private static Connect.Login loginOf (String json) {
    return Connect.login(new JSONObject(json));
  }

  @Test public void telegramLoginLinkIsTakenOnlyAsTheGatewayChecksIt () {
    assertTrue(Connect.telegramLoginLink("tg://login?token=AQDemoTokenNotRealX9q2LmZ8vT0w"));
    assertTrue(Connect.telegramLoginLink("tg://login?token=aaaa_AAAA-aaaa="));
    for (String bad : new String[] {null, "", "tg://login?token=short", "tg://resolve?domain=x", "https://t.me/login?token=AQDemoTokenNotReal",
      "tg://login?token=AQDemoToken&x=1", "TG://login?token=AQDemoTokenNotReal", "tg://login?token=AQDemo Token", "intent://login?token=AQDemoTokenNotReal"}) {
      assertFalse(String.valueOf(bad), Connect.telegramLoginLink(bad));
    }
    Connect.Login l = loginOf("{\"id\":\"telegram\",\"state\":\"qr\",\"message\":\"m\",\"link\":\"tg://login?token=AQDemoTokenNotRealX9q2LmZ8vT0w\"}");
    assertEquals("tg://login?token=AQDemoTokenNotRealX9q2LmZ8vT0w", l.link);
    assertEquals("anything else is dropped, never opened", "", loginOf("{\"state\":\"qr\",\"link\":\"https://evil.example/\"}").link);
    assertEquals("", loginOf("{\"state\":\"qr\"}").link);
  }

  @Test public void historyStates () {
    assertNull(Connect.history(null));
    assertNull("not a contract state", Connect.history(new JSONObject().put("state", "queued")));
    Connect.History h = Connect.history(new JSONObject().put("state", "importing").put("message", "Importing your history").put("at", 5));
    assertEquals("importing", h.state);
    assertEquals("Importing your history", h.message);
    assertTrue(h.isOn());
    assertFalse(Connect.history(new JSONObject().put("state", "off")).isOn());
    for (String st : new String[] {"connecting", "done", "failed"}) assertTrue(st, Connect.history(new JSONObject().put("state", st)).isOn());
    Connect.Connection c = Connect.connection(new JSONObject().put("id", "telegram").put("state", "ready")
      .put("history", new JSONObject().put("state", "off").put("message", "Not imported")));
    assertEquals("off", c.history.state);
    assertNull("the bot has none", Connect.connection(new JSONObject().put("id", "bot").put("state", "ready").put("history", JSONObject.NULL)).history);
  }

  @Test public void whatsappKeyFromWhatIsPasted () {
    // A fake key: 64 hex characters (0-9, a-f), as WhatsApp's end-to-end backup key is; the letters are part of it.
    String key = "9e1f04ab".repeat(8);                // invented; letters and digits as a real one has
    assertEquals(64, key.length());
    String grouped = key.replaceAll("(.{4})(?!$)", "$1 ");
    assertEquals("as WhatsApp shows it: groups of four", key, Connect.whatsappKey(grouped));
    assertEquals("in capitals", key, Connect.whatsappKey(grouped.toUpperCase(java.util.Locale.ROOT)));
    assertEquals("with a line break and dashes", key, Connect.whatsappKey(key.substring(0, 32).replaceAll("(.{4})(?!$)", "$1-") + "\n"
      + key.substring(32).replaceAll("(.{4})(?!$)", "$1-") + " "));
    assertEquals("words round it (with letters a-f in them)", key, Connect.whatsappKey("Backed up. Key: " + grouped + "."));
    String digits = "0123456789012345678901234567890123456789012345678901234567890123";
    assertEquals("digits only is a key too", digits, Connect.whatsappKey(digits));
    assertEquals("63 characters is not the key", "", Connect.whatsappKey(key.substring(1)));
    assertEquals("65 neither", "", Connect.whatsappKey(key + "1"));
    assertEquals("a letter past f breaks it", "", Connect.whatsappKey(key.substring(0, 63) + "g"));
    assertEquals("", Connect.whatsappKey(null));
    assertEquals(4, Connect.keyCharCount("9e1f xyz"));
    assertEquals(0, Connect.keyCharCount("xyz"));
    assertEquals(0, Connect.keyCharCount(null));
  }

  @Test public void aFailedSignInShowsTheServersReasonAsIs () {
    assertEquals("That cloud password is not right; start again", Connect.failure(loginOf("{\"state\":\"failed\",\"message\":\" That cloud password is not right; start again \"}")));
    assertEquals("", Connect.failure(loginOf("{\"state\":\"failed\"}")));
    for (String st : new String[] {"starting", "qr", "password", "waiting", "done", "cancelled"}) {
      assertNull(st, Connect.failure(loginOf("{\"state\":\"" + st + "\",\"message\":\"x\"}")));
    }
    assertNull(Connect.failure(null));
  }

  @Test public void demoTelegramLinkYesAndTheImportStartsByItself () {
    SecretsClient c = client();
    assertEquals("off", overview().get("telegram").history.state);
    assertEquals("the owner's opt-in sentence", true, overview().get("telegram").blurb.startsWith("Import your Telegram chats into Suslik's memory."));
    login(c.post("/api/v1/connect/telegram/login", "{}"));
    assertEquals("connecting", overview().get("telegram").history.state);
    now.addAndGet(1600);
    Connect.Login l = login(c.get("/api/v1/connect/telegram/login"));
    assertEquals("qr", l.state);
    assertEquals(DemoConnect.TELEGRAM_LINK, l.link);
    assertNotNull("the same as a QR code for another device", l.qr);
    // Yes in Telegram, no cloud password: signed in, and the first import starts at once.
    assertTrue(DemoConnect.INSTANCE.telegramConfirmed(false));
    assertFalse("only from the link", DemoConnect.INSTANCE.telegramConfirmed(false));
    now.addAndGet(900);
    l = login(c.get("/api/v1/connect/telegram/login"));
    assertEquals("done", l.state);
    assertEquals("", l.link);
    assertEquals("importing", overview().get("telegram").history.state);
    now.addAndGet(6100);
    assertEquals("done", overview().get("telegram").history.state);
    assertEquals("Imported; new messages daily", overview().get("telegram").history.message);
    // The cloud password: the one thing asked, with the server's sentence.
    login(c.post("/api/v1/connect/telegram/login", "{}"));
    now.addAndGet(1600);
    assertEquals("qr", login(c.get("/api/v1/connect/telegram/login")).state);
    assertTrue(DemoConnect.INSTANCE.telegramConfirmed(true));
    l = login(c.get("/api/v1/connect/telegram/login"));
    assertEquals("password", l.state);
    assertEquals("Your Telegram account has a cloud password. Enter it here to finish signing in.", l.message);
    assertEquals("no phone number or login code is ever asked", "unknown", c.post("/api/v1/connect/telegram/code", "{\"code\":\"12345\"}").problem.code);
  }

  @Test public void demoWhatsappHistoryStartsOnceConnected () {
    SecretsClient c = client();
    assertEquals("needs_keys", overview().get("whatsapp").state);
    assertEquals("off", overview().get("whatsapp").history.state);
    assertEquals("WhatsApp backup key", overview().get("whatsapp").needLabels.get("WHATSAPP_DECRYPTION_KEY"));
    DemoSecrets.INSTANCE.markSet("WHATSAPP_DECRYPTION_KEY", "2563");
    assertEquals("off", overview().get("whatsapp").state);
    Connect.Login l = login(c.post("/api/v1/connect/whatsapp/login", "{\"email\":\"adrian@example.com\",\"numbers\":\"447700900123\"}"));
    assertEquals("open_url", l.state);
    assertEquals("waiting", login(c.post("/api/v1/connect/whatsapp/token", "{\"token\":\"t\"}")).state);
    now.addAndGet(1600);
    assertEquals("importing", overview().get("whatsapp").history.state);
  }

  @Test public void demoBotWhatsappTailnetAndMeetings () {
    SecretsClient c = client();
    assertEquals("bad_request", c.post("/api/v1/connect/bot/login", "{\"token\":\"123:abc\"}").problem.code);
    assertEquals("failed", login(c.post("/api/v1/connect/bot/login", "{\"token\":\"123456789:BADEXAMPLE0123456789abcdefEXAMPLE\"}")).state);
    Connect.Login l = login(c.post("/api/v1/connect/bot/login", "{\"token\":\"123456789:AAHEXAMPLE0123456789abcdefEXAMPLE\"}"));
    assertEquals("waiting", l.state);
    assertEquals(DemoConnect.BOT_URL, l.url);
    assertTrue(DemoConnect.INSTANCE.botMessaged());
    assertEquals("connected", overview().get("bot").state);

    SecretsClient.Result r = c.post("/api/v1/connect/whatsapp/login", "{\"email\":\"ann@example.com\",\"numbers\":\"447700900123\"}");
    assertEquals("needs_keys", r.problem.code);
    DemoSecrets.INSTANCE.isSet("x"); // seeded
    assertFalse(DemoSecrets.INSTANCE.isSet("WHATSAPP_DECRYPTION_KEY"));

    now.addAndGet(26_000); // Tailscale's switch is over
    assertEquals("switching", Connect.connection(c.call("PUT", "/api/v1/connect/meetings/module", "{\"on\":true}").json()).state);
    assertEquals("idempotent", "switching", Connect.connection(c.call("PUT", "/api/v1/connect/meetings/module", "{\"on\":true}").json()).state);
    now.addAndGet(4100);
    Connect.Connection m = overview().get("meetings");
    assertEquals("connected", m.state);
    assertTrue(m.moduleOn);
    assertEquals("starting", login(c.post("/api/v1/connect/tailnet/login", "{}")).state);
    now.addAndGet(1300);
    l = login(c.get("/api/v1/connect/tailnet/login"));
    assertEquals("open_url", l.state);
    assertEquals(DemoConnect.TAILSCALE_URL, l.url);
    now.addAndGet(6100);
    assertEquals("done", login(c.get("/api/v1/connect/tailnet/login")).state);
    assertEquals("connected", overview().get("tailnet").state);
    assertEquals("unknown", c.get("/api/v1/connect/nope/login").problem.code);
    assertEquals("no_login", c.get("/api/v1/connect/whatsapp/login").problem.code);
  }

  @Test public void secretsOnASetUpServerAreOnlyKeys () {
    SecretsClient s = new SecretsClient(DemoSecrets.INSTANCE, "offline");
    assertFalse(s.get("/api/v1/secrets").json().has("only"));
    DemoSecrets.INSTANCE.setOnlyKeys(true);
    JSONObject o = s.get("/api/v1/secrets").json();
    assertEquals("keys", o.getJSONArray("only").getString(0));
    JSONArray keys = o.getJSONArray("secrets");
    for (int i = 0; i < keys.length(); i++) assertEquals("secret", keys.getJSONObject(i).getString("kind"));
    assertFalse(s.get("/api/v1/secrets/payments").json().getBoolean("published"));
    assertFalse(s.get("/api/v1/secrets/selfadmin").json().getBoolean("published"));
    assertEquals(java.util.Collections.singletonList("keys"), Secrets.only(o));
    assertNull(Secrets.only(new JSONObject()));
  }

  // ---------------------------------------------------------------- more connectors (docs/API.md "More connectors")

  @Test public void anOlderServerHasNoMore () {
    Connect.Overview o = Connect.overview(new JSONObject(SAMPLE));
    assertNull("no `more`: no catalog beyond the built-ins, no own servers", o.more);
    List<String> ids = new ArrayList<>();
    for (Connect.Connection c : Connect.catalogBuiltIns(o)) ids.add(c.id);
    assertEquals("the catalog's built-ins: the ones the setup step does not offer", java.util.Arrays.asList("bot", "meetings", "tailnet"), ids);
    assertTrue(Connect.catalogBuiltIns(null).isEmpty());
  }

  @Test public void readsMoreAsTheContractWritesIt () {
    Connect.More m = Connect.more(new JSONObject("{\"connectors\":["
      + "{\"id\":\"slack\",\"title\":\"Slack\",\"blurb\":\"b\",\"reads\":\"r\",\"kind\":\"form\",\"state\":\"connected\",\"detail\":\"Connected: Acme (ann)\","
      + "\"accounts\":[{\"label\":\"work\",\"name\":\"Acme (ann)\"}],\"multiple\":true,"
      + "\"fields\":[{\"name\":\"token\",\"label\":\"User OAuth Token\",\"secret\":true,\"placeholder\":\"xoxp-…\",\"pattern\":\"^xoxp-[A-Za-z0-9-]{20,250}$\",\"hint\":\"starts with xoxp-\"},{\"label\":\"no name\"}],"
      + "\"steps\":[\"one\",\"two\"],\"link\":{\"title\":\"Create the Slack app\",\"url\":\"https://api.slack.com/apps?new_app=1\"},\"needsKeys\":[]},"
      + "{\"id\":\"weather\",\"title\":\"Weather\",\"kind\":\"something-new\",\"state\":\"sleeping\",\"link\":{\"title\":\"x\",\"url\":\"javascript:alert(1)\"}},"
      + "{\"id\":\"fireflies\",\"title\":\"Fireflies\",\"kind\":\"keys\",\"state\":\"off\",\"needsKeys\":[{\"key\":\"FIREFLIES_API_KEY\",\"label\":\"Fireflies API key\"}]},"
      + "{\"title\":\"no id\"}],"
      + "\"custom\":[{\"id\":\"linear\",\"name\":\"Linear\",\"url\":\"https://mcp.linear.app/mcp\",\"header\":\"Authorization\",\"state\":\"connected\",\"tools\":23,\"at\":5},"
      + "{\"id\":\"x\",\"url\":\"https://x.example/mcp\",\"state\":\"weird\"}],\"customAvailable\":true,\"customWhy\":\"\"}"));
    assertEquals(3, m.connectors.size());
    Connect.Connector s = m.get("slack");
    assertTrue(s.isConnected());
    assertTrue("another workspace while connected", s.offersForm());
    assertTrue(s.isInUse());
    assertEquals("Acme (ann)", s.accounts.get(0).name);
    assertEquals("a field without a name is dropped", 1, s.fields.size());
    Connect.Field t = s.fields.get(0);
    assertTrue(t.secret);
    assertFalse(t.accepts("xoxb-123"));
    assertFalse(t.accepts(""));
    assertTrue(t.accepts("xoxp-1234567890-abcdefghij-XYZ"));
    assertEquals("https://api.slack.com/apps?new_app=1", s.link.url);
    assertEquals(Connect.Tone.CONNECTED, Connect.tone(s));
    Connect.Connector w = m.get("weather");
    assertEquals("an unknown state is off", "off", w.state);
    assertEquals("an unknown kind is a form", "form", w.kind);
    assertNull("only https links", w.link);
    assertFalse("nothing to fill in", w.offersForm());
    Connect.Connector f = m.get("fireflies");
    assertTrue(f.isKeys());
    assertFalse(f.offersForm());
    assertEquals("Fireflies API key", f.needsKeys.get("FIREFLIES_API_KEY"));
    assertFalse(f.isInUse());
    assertEquals(2, m.custom.size());
    assertEquals("mcp.linear.app", m.custom("linear").host);
    assertEquals(23, m.custom("linear").tools);
    assertEquals("x.example", m.custom("x").name);
    assertEquals("failed", m.custom("x").state);
    assertTrue(m.customAvailable);
    assertNull(Connect.more(null));
  }

  @Test public void aFieldTakesAnythingButNothingWithoutAPattern () {
    Connect.Field f = Connect.field(new JSONObject().put("name", "password").put("secret", true).put("pattern", ""));
    assertEquals("the name stands in for a missing label", "password", f.label);
    assertTrue(f.accepts("hunter2"));
    assertFalse(f.accepts("  "));
    Connect.Field broken = Connect.field(new JSONObject().put("name", "x").put("pattern", "(["));
    assertTrue("a pattern the phone cannot read is the server's to check", broken.accepts("a"));
  }

  @Test public void checksHisOwnServerAsHeTypesIt () {
    assertTrue(Connect.mcpUrlOk("https://mcp.linear.app/mcp"));
    assertTrue(Connect.mcpUrlOk(" HTTPS://mcp.example.com/sse "));
    assertFalse("https only: a key goes with it", Connect.mcpUrlOk("http://mcp.example.com/mcp"));
    assertFalse(Connect.mcpUrlOk("https://"));
    assertFalse(Connect.mcpUrlOk("mcp.example.com"));
    assertFalse(Connect.mcpUrlOk(null));
    assertTrue(Connect.headerNameOk("Authorization"));
    assertTrue(Connect.headerNameOk("X-Api-Key"));
    assertTrue("cleared: no header", Connect.headerNameOk(""));
    assertFalse(Connect.headerNameOk("Bearer abc"));
    assertFalse(Connect.headerNameOk("Auth:x"));
    assertTrue(Connect.customNameOk("Linear"));
    assertFalse(Connect.customNameOk(" "));
    assertFalse(Connect.customNameOk("x".repeat(41)));
    assertEquals("mcp.linear.app", Connect.hostOf("https://mcp.linear.app/mcp"));
    assertEquals("", Connect.hostOf("not a url"));
  }

  @Test public void theDemoHasTheContractsMore () {
    Connect.More m = overview().more;
    assertNotNull(m);
    List<String> ids = new ArrayList<>();
    for (Connect.Connector c : m.connectors) ids.add(c.id + "=" + c.state);
    assertEquals(java.util.Arrays.asList("slack=connected", "garmin=off", "fireflies=off", "flights=connected", "oura=connected", "linkedin=connected", "paperless=off", "homelab=failed", "my-weather=connected", "my-slack-backup=connected", "my-bank-mail=failed",
      "my-copy-dropbox=connected", "my-copy-drive=waiting"), ids);
    assertEquals("Search and read your Slack; writes only after you approve the text.", m.get("slack").blurb);
    assertEquals(2, m.get("slack").fields.size());
    assertEquals(3, m.get("slack").steps.size());
    assertEquals("Fireflies API key", m.get("fireflies").needsKeys.get("FIREFLIES_API_KEY"));
    assertEquals("linear", m.custom.get(0).id);
    assertTrue(m.customAvailable);
    for (Connect.Connector c : m.connectors) assertFalse(c.id + " says what it adds", c.blurb.isEmpty());
  }

  private static Connect.Connector connector (SecretsClient.Result r) {
    assertTrue(r.problem == null ? "" : r.problem.toString(), r.ok());
    return Connect.connector(r.json());
  }

  @Test public void theDemoConnectsSlackAndGarminAndDisconnects () {
    SecretsClient c = new SecretsClient(DemoConnect.INSTANCE, "offline");
    // Slack: a bad nickname names the field; a second workspace; a refused token comes back failed with its detail.
    SecretsClient.Result bad = c.post("/api/v1/connect/more/slack", "{\"values\":{\"label\":\"Work!\",\"token\":\"xoxp-1234567890-abcdefghij-XYZ\"}}");
    assertEquals("bad_value", bad.problem.code);
    assertTrue(bad.problem.message.startsWith("Workspace nickname"));
    assertEquals("bad_value", c.post("/api/v1/connect/more/slack", "{\"values\":{\"label\":\"work\",\"token\":\"xoxp-1234567890-abcdefghij-XYZ\"}}").problem.code);
    Connect.Connector s = connector(c.post("/api/v1/connect/more/slack", "{\"values\":{\"label\":\"lakeside\",\"token\":\"xoxp-1234567890-BADefghij-XYZ\"}}"));
    assertEquals("failed", s.state);
    assertFalse(s.detail.isEmpty());
    s = connector(c.post("/api/v1/connect/more/slack", "{\"values\":{\"label\":\"lakeside\",\"token\":\"xoxp-1234567890-abcdefghij-XYZ\"}}"));
    assertEquals(2, s.accounts.size());
    assertEquals("bad_request", c.call("DELETE", "/api/v1/connect/more/slack?account=nope", null).problem.code);
    s = connector(c.call("DELETE", "/api/v1/connect/more/slack?account=work", null));
    assertEquals(1, s.accounts.size());
    assertEquals("lakeside", s.accounts.get(0).label);
    // Garmin: the email and password, then the code Garmin emails (a new form), connected; then disconnected.
    Connect.Connector g = connector(c.post("/api/v1/connect/more/garmin", "{\"values\":{\"email\":\"adrian@example.com\",\"password\":\"x\"}}"));
    assertEquals("waiting", g.state);
    assertEquals(1, g.fields.size());
    assertEquals("code", g.fields.get(0).name);
    assertEquals("waiting", overview().more.get("garmin").state);
    assertEquals("bad_value", c.post("/api/v1/connect/more/garmin", "{\"values\":{\"code\":\"12\"}}").problem.code);
    g = connector(c.post("/api/v1/connect/more/garmin", "{\"values\":{\"code\":\"123456\"}}"));
    assertEquals("connected", g.state);
    assertEquals("adrian@example.com", g.accounts.get(0).name);
    assertFalse("one Garmin account", g.offersForm());
    assertEquals("off", connector(c.call("DELETE", "/api/v1/connect/more/garmin?account=garmin", null)).state);
    // Keys: Fireflies is connected once its key is set in Secrets.
    assertEquals("bad_request", c.post("/api/v1/connect/more/fireflies", "{\"values\":{}}").problem.code);
    DemoSecrets.INSTANCE.markSet("FIREFLIES_API_KEY", "ab12");
    assertEquals("connected", overview().more.get("fireflies").state);
    assertTrue(overview().more.get("fireflies").needsKeys.isEmpty());
    assertEquals("unknown", c.post("/api/v1/connect/more/nope", "{\"values\":{}}").problem.code);
  }

  @Test public void theDemoAddsAndRemovesHisOwnServer () {
    long was = DemoConnect.customCheckMs;
    DemoConnect.customCheckMs = 0;
    try {
      SecretsClient c = new SecretsClient(DemoConnect.INSTANCE, "offline");
      SecretsClient.Result r = c.post("/api/v1/connect/custom", "{\"name\":\"Notion\",\"url\":\"https://mcp.notion.example/mcp\",\"header\":\"Authorization\",\"value\":\"Bearer x\"}");
      assertTrue(r.ok());
      Connect.Custom n = Connect.custom(r.json());
      assertEquals("notion", n.id);
      assertEquals(12, n.tools);
      assertFalse("the value never comes back", r.json().has("value"));
      assertEquals(2, overview().more.custom.size());
      SecretsClient.Result down = c.post("/api/v1/connect/custom", "{\"name\":\"Down\",\"url\":\"https://down.example.invalid/mcp\",\"header\":\"\",\"value\":\"\"}");
      assertEquals(422, down.problem.status);
      assertEquals("unreachable", down.problem.code);
      assertFalse(down.problem.message.isEmpty());
      assertEquals("bad_value", c.post("/api/v1/connect/custom", "{\"name\":\"X\",\"url\":\"http://x.example/mcp\",\"header\":\"\",\"value\":\"\"}").problem.code);
      assertEquals("bad_value", c.post("/api/v1/connect/custom", "{\"name\":\"X\",\"url\":\"https://x.example/mcp\",\"header\":\"\",\"value\":\"secret\"}").problem.code);
      assertTrue(c.call("DELETE", "/api/v1/connect/custom/notion", null).json().getBoolean("ok"));
      assertEquals("unknown", c.call("DELETE", "/api/v1/connect/custom/notion", null).problem.code);
      assertEquals(1, overview().more.custom.size());
    } finally {
      DemoConnect.customCheckMs = was;
    }
  }

  // ---------------------------------------------------------------- fast and offline: the phone's copy, the bundled catalog

  @Test public void thePhonesCopyKeepsNoSignInAndReadsAsCached () {
    SecretsClient c = new SecretsClient(DemoConnect.INSTANCE, "offline");
    c.post("/api/v1/connect/telegram/login", "{}");
    now.addAndGet(1600);
    JSONObject answer = c.get(Connect.BASE).json();
    assertTrue("the live answer has Telegram's login link", answer.toString().contains(DemoConnect.TELEGRAM_LINK));
    String kept = Connect.cacheable(answer);
    assertFalse("no login link on the phone", kept.contains("tg://login"));
    assertFalse("no QR code on the phone", kept.contains("\"qr\""));
    Connect.Overview o = Connect.cached(kept, 1_769_999_000_000L);
    assertTrue(o.isCached());
    assertEquals(1_769_999_000_000L, o.cachedAt);
    assertNull(o.get("telegram").login);
    assertEquals("connected", o.get("google").state);
    assertEquals("the catalog comes along", "connected", o.more.get("slack").state);
    assertFalse("a fresh answer is not cached", Connect.overview(answer).isCached());
    assertNull(Connect.cached(null, 1));
    assertNull(Connect.cached("not json", 1));
    assertNull(Connect.cached("{}", 1));
    assertNull(Connect.cacheable(new JSONObject("{\"error\":\"x\"}")));
  }

  // ---------------------------------------------------------------- the one extension standard's fields (Extensions)

  @Test public void theOverviewCarriesTheExtensionsWhenTheServerSendsThem () {
    JSONObject a = ExtensionsTest.answer();
    a.put("connections", new JSONObject(SAMPLE).getJSONArray("connections"));
    Connect.Overview o = Connect.overview(a);
    assertEquals("the old fields are still read", Connect.IDS.size(), o.connections.size());
    assertEquals(4, o.extensions.size());
    assertEquals("example-chat", o.extensions.get(0).id);
    assertEquals("example-mail", o.extension("example-mail").id);
    assertNull(o.extension("nothing-like-it"));
    assertEquals(1, o.accounts.size());
    assertEquals(1, o.destinations.size());
    assertTrue(o.backup.keyExported);
    assertTrue("a sign-in waits (example-mail's browser): poll", o.isMoving());

    Connect.Overview old = Connect.overview(new JSONObject(SAMPLE));
    assertNull("an older server: no extensions", old.extensions);
    assertNull(old.accounts);
    assertNull(old.destinations);
    assertNull(old.backup);
    assertNull(old.extension("example-mail"));
  }

  @Test public void aConnectingExtensionIsMoving () {
    JSONObject a = ExtensionsTest.answer();
    a.getJSONArray("extensions").getJSONObject(1).getJSONObject("signin").put("login", JSONObject.NULL);
    assertFalse(Connect.overview(a).isMoving());
    a.getJSONArray("extensions").getJSONObject(2).put("state", "connecting");
    assertTrue(Connect.overview(a).isMoving());
  }

  @Test public void thePhonesCopyKeepsNoExtensionSignIn () {
    JSONObject a = ExtensionsTest.answer();
    String kept = Connect.cacheable(a);
    assertFalse("no sign-in address on the phone", kept.contains("auth.example.com"));
    Connect.Overview o = Connect.cached(kept, 1_769_999_000_000L);
    assertNull(o.extension("example-mail").login);
    assertEquals("the rest is kept", Extensions.State.NEEDS_SIGNIN, o.extension("example-mail").state);
    assertEquals(4, o.extensions.size());
  }

  @Test public void theBundledCatalogIsTheContractsWithoutStates () {
    Connect.More b = Connect.bundledMore();
    assertNotNull("connect/catalog.json ships with the app", b);
    Connect.More demo = overview().more;
    // a module he installed on his server himself is his alone: never bundled
    List<Connect.Connector> shipped = new ArrayList<>(demo.catalog());
    shipped.removeIf(c -> DemoConnect.OWNER_MODULE.equals(c.id) || DemoConnect.OWNER_MODULE_OFF.equals(c.id)
      || DemoConnect.OWNER_MODULE_HUNG.equals(c.id));
    assertEquals("every catalog connector is bundled (his own never are)", shipped.size(), b.connectors.size());
    for (Connect.Connector d : shipped) {
      Connect.Connector x = b.get(d.id);
      assertNotNull(d.id + " is bundled", x);
      assertFalse(d.id + ": the bundle claims no state", x.isKnown());
      assertFalse(x.isConnected());
      assertFalse(x.isInUse());
      assertEquals(Connect.Tone.OFF, Connect.tone(x));
      assertEquals(d.title, x.title);
      assertEquals(d.blurb, x.blurb);
      assertEquals(d.reads, x.reads);
      assertEquals(d.kind, x.kind);
    }
    assertEquals(2, b.get("slack").fields.size());
    assertEquals("https://api.slack.com/apps?new_app=1", b.get("slack").link.url);
    assertEquals("Oura's ways in ship too", java.util.Arrays.asList("oauth2", "token"), kinds(b.get("oura")));
    assertFalse("but no sign-in is offered before the server says where it stands", b.get("oura").offersSignIn());
    assertTrue(b.proposals.isEmpty());
    assertFalse("no own servers before the server says it takes them", b.customAvailable);
    assertTrue(b.custom.isEmpty());
  }

  @Test public void aCallThatRunsOutOfTimeSaysSo () {
    SecretsClient.Transport slow = (m, p, b) -> { throw new java.net.SocketTimeoutException("timeout"); };
    SecretsClient.Result r = new SecretsClient(SecretsClient.timeouts(slow, "The server did not answer in time."), "offline").post("/api/v1/connect/custom", "{}");
    assertEquals(504, r.problem.status);
    assertEquals("timeout", r.problem.code);
    assertEquals(Secrets.Action.LATER, r.problem.action);
    assertEquals("The server did not answer in time.", r.problem.message);
    SecretsClient.Transport down = (m, p, b) -> { throw new java.net.ConnectException("refused"); };
    SecretsClient.Result n = new SecretsClient(SecretsClient.timeouts(down, "x"), "No connection").get(Connect.BASE);
    assertEquals("no network is not a timeout", 0, n.problem.status);
    assertEquals("No connection", n.problem.message);
  }

  @Test public void theDemoServerCanBeOutOfReach () {
    DemoConnect.offline = true;
    try {
      SecretsClient.Result r = new SecretsClient(DemoConnect.INSTANCE, "No connection").get(Connect.BASE);
      assertEquals(0, r.problem.status);
      assertEquals(Secrets.Action.LATER, r.problem.action);
    } finally {
      DemoConnect.offline = false;
    }
    assertTrue(new SecretsClient(DemoConnect.INSTANCE, "x").get(Connect.BASE).ok());
  }

  // ---------------------------------------------------------------- the connector framework (docs/API.md "Connector framework")

  private static List<String> kinds (Connect.Connector c) {
    List<String> out = new ArrayList<>();
    for (Connect.Auth a : c.ways()) out.add(a.kind);
    return out;
  }

  @Test public void readsTheFrameworksFieldsAndProposals () {
    Connect.More m = Connect.more(new JSONObject("{\"connectors\":["
      + "{\"id\":\"oura\",\"title\":\"Oura\",\"source\":\"catalog\",\"state\":\"connected\",\"on\":true,\"needsSignin\":true,\"restartable\":true,"
      + "\"auth\":[{\"kind\":\"oauth2\",\"label\":\"Sign in with Oura\",\"steps\":[\"one\"]},{\"kind\":\"token\",\"label\":\"Use a personal token\","
      + "\"field\":{\"label\":\"Personal access token\",\"pattern\":\"^[A-Za-z0-9_-]{20,200}$\"}},{\"kind\":\"telepathy\",\"label\":\"?\"},{\"label\":\"no kind\"}],"
      + "\"memory\":{\"on\":true,\"episodes\":1180,\"ready\":60},\"lastRun\":{\"at\":1770000000,\"ok\":false,\"message\":\"Oura answered 401\"},"
      + "\"summary\":{\"fetches\":[\"Daily sleep\"],\"domains\":[\"api.ouraring.com\"],\"every\":\"Every 6 hours\",\"stores\":[\"Each day\"],"
      + "\"needs\":[{\"kind\":\"oauth2\",\"label\":\"Your Oura sign-in\"},\"plain words\"],\"script\":null}},"
      + "{\"id\":\"my-weather\",\"title\":\"Weather\",\"source\":\"custom\",\"state\":\"off\",\"on\":false,\"digest\":\"abc\",\"auth\":[{\"kind\":\"none\",\"label\":\"No sign-in\"}],"
      + "\"memory\":{\"on\":false,\"episodes\":0,\"ready\":14},\"lastRun\":1770000100}],"
      + "\"custom\":[],\"customAvailable\":true,\"customWhy\":\"\","
      + "\"proposals\":[{\"id\":\"p1\",\"title\":\"Withings\",\"state\":\"update\",\"at\":5},{\"id\":\"p2\",\"state\":\"weird\"},{\"title\":\"no id\"}]}"));
    Connect.Connector o = m.get("oura");
    assertFalse(o.isCustom());
    assertTrue("restartable: Restart is offered", o.restartable);
    assertFalse("an older server says nothing: no Restart", m.get("my-weather").restartable);
    assertEquals("an unknown kind and a kindless entry are not drawn", java.util.Arrays.asList("oauth2", "token"), kinds(o));
    assertEquals(3, o.auth.size());
    Connect.Auth t = o.ways().get(1);
    assertTrue("a token is always a secret field", t.field.secret);
    assertEquals("token", t.field.name);
    assertEquals("Personal access token", t.field.label);
    assertFalse(t.field.accepts("short"));
    assertTrue(t.field.accepts("abcdefghij0123456789_-"));
    assertEquals("one", o.ways().get(0).steps.get(0));
    assertTrue("connected but its sign-in expired: the ways in are offered again", o.offersSignIn());
    assertEquals(Connect.Tone.FAILED, Connect.tone(o));
    assertTrue(o.memory.on);
    assertEquals(1180, o.memory.episodes);
    assertEquals(60, o.memory.ready);
    assertFalse(o.lastRun.ok);
    assertEquals("Oura answered 401", o.lastRun.message);
    assertEquals("api.ouraring.com", o.summary.domains.get(0));
    assertEquals("Every 6 hours", o.summary.every);
    assertEquals(2, o.summary.needs.size());
    assertEquals("plain words", o.summary.needs.get(1).label);
    assertNull("no need of kind token", o.summary.token());
    assertEquals(-1, o.summary.scriptLines);
    Connect.Connector w = m.get("my-weather");
    assertTrue(w.isCustom());
    assertFalse(w.on);
    assertEquals("abc", w.digest);
    assertEquals(Connect.Tone.OFF, Connect.tone(w));
    assertTrue("his own are always in Your connectors", w.isInUse());
    assertEquals("a bare time is a last run", 1770000100L, w.lastRun.at);
    assertEquals(java.util.Arrays.asList("none"), kinds(w));
    assertEquals(java.util.Arrays.asList(w), m.own());
    assertEquals(java.util.Arrays.asList(o), m.catalog());
    assertEquals(2, m.proposals.size());
    assertTrue(m.proposal("p1").isUpdate());
    assertEquals("an unknown state is new", "new", m.proposal("p2").state);
    assertEquals("p2", m.proposal("p2").title);
  }

  @Test public void anOlderServerSendsNoneOfIt () {
    Connect.More m = Connect.more(new JSONObject("{\"connectors\":[{\"id\":\"garmin\",\"title\":\"Garmin\",\"kind\":\"form\",\"state\":\"off\","
      + "\"fields\":[{\"name\":\"email\",\"label\":\"Garmin email\"}]}],\"custom\":[],\"customAvailable\":false,\"customWhy\":\"\"}"));
    Connect.Connector g = m.get("garmin");
    assertTrue("a catalog entry", !g.isCustom());
    assertTrue("on", g.on);
    assertTrue(g.auth.isEmpty());
    assertTrue(g.ways().isEmpty());
    assertFalse("no ways: the form is the way, as before", g.offersSignIn());
    assertTrue(g.offersForm());
    assertNull(g.memory);
    assertNull(g.lastRun);
    assertFalse(g.needsSignin);
    assertTrue(g.summary.isEmpty());
    assertEquals("", g.digest);
    assertFalse(g.isInUse());
    assertTrue(m.proposals.isEmpty());
    assertEquals(Connect.Tone.OFF, Connect.tone(g));
  }

  @Test public void readsAProposalForTheApprovalSheet () {
    Connect.Proposal p = Connect.proposal(new JSONObject("{\"id\":\"demo\",\"digest\":\"d1\",\"title\":\"Withings\",\"state\":\"new\",\"at\":7,"
      + "\"summary\":{\"fetches\":[\"Weight measurements\"],\"domains\":[\"wbsapi.withings.net\"],\"every\":\"Every 6 hours\",\"stores\":[\"Each weigh-in\"],"
      + "\"needs\":[{\"kind\":\"token\",\"label\":\"Your Withings token\"}],\"script\":{\"lines\":34}},"
      + "\"definition\":{\"id\":\"my-withings\",\"domains\":[\"wbsapi.withings.net\"]},\"transform\":\"def transform(f, ctx):\\n  return []\\n\"}"));
    assertEquals("d1", p.digest);
    assertFalse(p.isUpdate());
    assertEquals(34, p.summary.scriptLines);
    assertEquals("Your Withings token", p.summary.token().label);
    assertTrue(p.definition.contains("my-withings"));
    assertTrue("the raw definition, indented", Connect.pretty(p.definition).contains("\n  \"domains\""));
    assertEquals("not JSON: as sent", "x", Connect.pretty("x"));
    assertTrue(p.transform.startsWith("def transform"));
    assertNull(Connect.proposal(new JSONObject("{\"title\":\"no id\"}")));
    assertEquals("/api/v1/connect/proposals/demo", Connect.proposalPath("demo"));
    assertEquals("/api/v1/connect/more/oura/oauth", Connect.oauthPath("oura"));
    assertTrue(Connect.proposalIdOk("p_7Kx-2"));
    assertFalse(Connect.proposalIdOk("../x"));
    assertFalse(Connect.proposalIdOk(""));
    assertEquals("oura", Connect.moreId("more:oura"));
    assertNull(Connect.moreId("google"));
    assertNull(Connect.moreId("more:"));
  }

  @Test public void theDemoSignsInToOuraByTheBrowserOrAToken () {
    SecretsClient c = new SecretsClient(DemoConnect.INSTANCE, "offline");
    Connect.Connector o = overview().more.get("oura");
    assertTrue(o.isConnected());
    assertTrue("memory on in the demo", o.memory.on);
    assertEquals(java.util.Arrays.asList("oauth2", "token"), kinds(o));
    assertFalse(o.offersSignIn());
    assertTrue(o.isInUse());
    assertEquals("3 requests to api.ouraring.com", o.lastRun.message);
    // signed out: the browser's page, then the demo's callback 3 s later
    DemoConnect.INSTANCE.ouraSignedOut();
    assertTrue(overview().more.get("oura").offersSignIn());
    SecretsClient.Result r = c.post(Connect.oauthPath("oura"), "{}");
    assertTrue(Secrets.openable(r.json().getString("url")));
    assertEquals("waiting", overview().more.get("oura").state);
    now.addAndGet(3100);
    assertEquals("connected", overview().more.get("oura").state);
    // a personal token: checked as the gateway does; a refused one comes back failed with its detail
    DemoConnect.INSTANCE.ouraSignedOut();
    assertEquals("bad_value", c.post(Connect.tokenPath("oura"), "{\"token\":\"short\"}").problem.code);
    assertEquals("failed", connector(c.post(Connect.tokenPath("oura"), "{\"token\":\"BADabcdefghij0123456789\"}")).state);
    Connect.Connector ok = connector(c.post(Connect.tokenPath("oura"), "{\"token\":\"abcdefghij0123456789_-\"}"));
    assertTrue(ok.isConnected());
    assertFalse("no token comes back", c.get(Connect.BASE).json().toString().contains("abcdefghij0123456789"));
    assertEquals("unknown", c.post(Connect.oauthPath("garmin"), "{}").problem.code);
    assertEquals("a connector without a token way takes none", "unknown", c.post(Connect.tokenPath("slack"), "{\"token\":\"abcdefghij0123456789_-\"}").problem.code);
    assertEquals("off", connector(c.call("DELETE", "/api/v1/connect/more/oura?account=oura", null)).state);
  }

  @Test public void theDemoHasHisWeatherConnectedAndTwoProposalsToApprove () {
    SecretsClient c = new SecretsClient(DemoConnect.INSTANCE, "offline");
    Connect.More m = overview().more;
    // Weather is his own, approved long ago: connected, memory off, 1,240 days ready; never also "waiting for approval"
    Connect.Connector w = m.get("my-weather");
    assertTrue(w.isCustom());
    assertTrue(w.isConnected());
    assertFalse("memory stays off until he turns it on", w.memory.on);
    assertEquals(1240, w.memory.ready);
    assertTrue(DemoConnect.installed("my-weather"));
    assertEquals(java.util.Arrays.asList("air-quality", "withings", "p00000000000000a1"), proposalIds(m));
    assertNull("a connector is never also waiting for approval", m.proposal("my-weather"));
    Connect.Proposal listed = m.proposal("air-quality");
    assertEquals("Air quality", listed.title);
    Connect.Proposal p = Connect.proposal(c.get(Connect.proposalPath("air-quality")).json());
    assertEquals(DemoConnect.digest(DemoConnect.AIR_QUALITY_DEFINITION), p.digest);
    assertEquals(java.util.Arrays.asList("air-quality-api.open-meteo.com"), p.summary.domains);
    assertEquals(java.util.Arrays.asList("Reads from air-quality-api.open-meteo.com"), p.summary.fetches);
    assertNull("keyless: no token field", p.summary.token());
    assertTrue(Connect.pretty(p.definition).contains("air-quality-api.open-meteo.com/v1/air-quality"));
    assertTrue("its namespace spells the id with underscores", p.definition.contains("cx_air_quality"));
    assertEquals("unknown", c.get(Connect.proposalPath("nope")).problem.code);
    // an edited proposal cannot be approved with the old digest: stale, nothing activated
    try {
      DemoConnect.INSTANCE.signed("connector.approve", new JSONObject().put("id", "air-quality").put("digest", "0000"));
      throw new AssertionError("approved with another digest");
    } catch (DemoConnect.Stale e) {
      assertTrue(e.getMessage().contains("changed"));
    }
    assertEquals(3, overview().more.proposals.size());
    String said = DemoConnect.INSTANCE.signed("connector.approve", new JSONObject().put("id", "air-quality").put("digest", p.digest));
    assertTrue(said.contains("Air quality is on"));
    assertEquals(java.util.Arrays.asList("withings", "p00000000000000a1"), proposalIds(overview().more));
    // off is unsigned; on again only signed (with what is installed), never by PUT
    String bad = c.call("PUT", "/api/v1/connect/more/my-weather", "{\"on\":true}").problem.code;
    assertEquals("signed_required", bad);
    assertFalse(connector(c.call("PUT", "/api/v1/connect/more/my-weather", "{\"on\":false}")).on);
    DemoConnect.INSTANCE.signed("connector.on", new JSONObject().put("id", "my-weather").put("digest", overview().more.get("my-weather").digest));
    assertTrue(overview().more.get("my-weather").on);
    assertTrue(DemoConnect.INSTANCE.signed("connector.delete", new JSONObject().put("id", "my-weather").put("data", "keep")).contains("stays"));
    assertNull(overview().more.get("my-weather"));
    assertFalse(DemoConnect.installed("my-weather"));
  }

  private static List<String> proposalIds (Connect.More m) {
    List<String> out = new ArrayList<>();
    for (Connect.Proposal p : m.proposals) out.add(p.id);
    return out;
  }

  @Test public void theDemosConnectorMemoryIsPutOnTheConnectorToo () {
    DemoMemorySources.reset();
    try {
      SecretsClient c = new SecretsClient(DemoConnect.INSTANCE, "offline");
      assertTrue(connector(c.call("PUT", "/api/v1/connect/more/my-weather", "{\"memory\":true}")).memory.on);
      assertFalse(connector(c.call("PUT", "/api/v1/connect/more/my-weather", "{\"memory\":false}")).memory.on);
    } finally {
      DemoMemorySources.reset();
    }
  }

  @Test public void theDemosWithingsProposalNeedsItsTokenBesideTheSignedPayload () throws Exception {
    SecretsClient c = new SecretsClient(DemoConnect.INSTANCE, "offline");
    Connect.Proposal p = Connect.proposal(c.get(Connect.proposalPath("withings")).json());
    assertEquals("Withings", p.title);
    assertEquals(java.util.Arrays.asList("wbsapi.withings.net"), p.summary.domains);
    assertEquals("Your Withings token", p.summary.token().label);
    assertEquals("token", p.summary.needs.get(0).kind);
    try {
      DemoConnect.INSTANCE.signed("connector.approve", new JSONObject().put("id", "withings").put("digest", p.digest));
      throw new AssertionError("approved without its token");
    } catch (IllegalArgumentException e) {
      assertTrue(e.getMessage().contains("token"));
    }
    assertTrue(DemoConnect.INSTANCE.signed("connector.approve", new JSONObject().put("id", "withings").put("digest", p.digest), "tok-abcdefghij").contains("Withings is on"));
    assertNull(overview().more.proposal("withings"));
  }

  @Test public void aLongHostNameGetsALineOfItsOwn () {
    assertEquals("Reads from\nair-quality-api.open-meteo.com", Connect.keepHosts("Reads from air-quality-api.open-meteo.com"));
    assertEquals("Reads from\nwbsapi.withings.net, daily.", Connect.keepHosts("Reads from wbsapi.withings.net, daily."));
    assertEquals("a short host stays in its sentence", "Reads from api.ouraring.com", Connect.keepHosts("Reads from api.ouraring.com"));
    assertEquals("a host that starts the line stays", "air-quality-api.open-meteo.com", Connect.keepHosts("air-quality-api.open-meteo.com"));
    assertEquals("no host, no change", "Every 6 hours. Weekly summary", Connect.keepHosts("Every 6 hours. Weekly summary"));
    assertEquals("a plain hyphenated word is not a host", "open-meteo needs no key", Connect.keepHosts("open-meteo needs no key"));
    assertNull(Connect.keepHosts(null));
  }

  @Test public void theDemoRejectsAProposal () {
    SecretsClient c = new SecretsClient(DemoConnect.INSTANCE, "offline");
    assertTrue(c.call("DELETE", Connect.proposalPath("air-quality"), null).json().getBoolean("ok"));
    assertTrue(c.call("DELETE", Connect.proposalPath("withings"), null).json().getBoolean("ok"));
    assertTrue(c.call("DELETE", Connect.proposalPath("p00000000000000a1"), null).json().getBoolean("ok"));
    assertTrue(overview().more.proposals.isEmpty());
    assertEquals("unknown", c.call("DELETE", Connect.proposalPath("air-quality"), null).problem.code);
  }

  @Test public void theDemosConnectorSheetTurnsMemoryOnThroughTheMemorySources () {
    DemoMemorySources.reset();
    try {
      SecretsClient c = new SecretsClient(DemoConnect.INSTANCE, "offline");
      assertTrue(overview().more.get("oura").memory.on);
      MemorySources.Request off = MemorySources.setMemory("cx-oura", false);
      SecretsClient.Result r = c.call(off.method, off.path, off.body);
      assertTrue(r.problem == null ? "" : r.problem.toString(), r.ok());
      assertFalse(overview().more.get("oura").memory.on);
      assertTrue("his own connector's source is there too", c.call("PUT", MemorySources.path("cx-my-weather"), "{\"memory\":true}").ok());
    } finally {
      DemoMemorySources.reset();
    }
  }

  // ---------------------------------------------------------------- WhatsApp's phones

  static final String PHONES = "{\"id\":\"whatsapp\",\"title\":\"WhatsApp\",\"kind\":\"signin\",\"state\":\"connected\",\"needs\":[],\"accounts\":[],"
    + "\"login\":{\"id\":\"whatsapp\",\"state\":\"open_url\",\"message\":\"m\",\"at\":1,\"url\":\"https://accounts.google.com/EmbeddedSetup\",\"phone\":\"0143\"},"
    + "\"phones\":["
    + "{\"number\":\"15550100199\",\"last4\":\"0199\",\"first\":true,\"email\":\"ann@example.com\",\"ownEmail\":false,\"signedIn\":true,\"business\":false,"
    + "\"key\":\"WHATSAPP_DECRYPTION_KEY\",\"keySet\":true,\"ownKey\":true},"
    + "{\"number\":\"15550100143\",\"last4\":\"0143\",\"first\":false,\"email\":\"other@example.org\",\"ownEmail\":true,\"signedIn\":false,\"business\":true,"
    + "\"key\":\"WHATSAPP_DECRYPTION_KEY_15550100143\",\"keySet\":true,\"ownKey\":false},"
    + "{\"number\":\"nope\"},{\"number\":\"15550100111\",\"key\":\"OPENAI_API_KEY\"}]}";

  @Test public void readsWhatsappsPhones () {
    Connect.Connection c = Connect.connection(new JSONObject(PHONES));
    assertEquals(3, c.phones.size()); // the malformed number left out
    Connect.Phone main = c.phones.get(0), other = c.phones.get(1);
    assertTrue(main.first);
    assertEquals("0199", main.last4);
    assertEquals("Phone ending in 0199", main.title());
    assertEquals("ann@example.com", main.email);
    assertEquals("WHATSAPP_DECRYPTION_KEY", main.key);
    assertFalse(other.first);
    assertTrue(other.ownEmail);
    assertFalse(other.signedIn);
    assertTrue(other.business);
    assertTrue(other.keySet);
    assertFalse(other.ownKey);
    assertEquals("WHATSAPP_DECRYPTION_KEY_15550100143", other.key);
    assertEquals("a key that is not a WhatsApp key is not linked to", "", c.phones.get(2).key);
    assertSame(other, Connect.phone(c.phones, "0143"));
    assertSame(other, Connect.phone(c.phones, "15550100143"));
    assertNull(Connect.phone(c.phones, "9999"));
    assertEquals("0143", c.login.phone);
    // An older server sends no phones: the section is hidden. Only WhatsApp has them.
    JSONObject old = new JSONObject(PHONES);
    old.remove("phones");
    assertNull(Connect.connection(old).phones);
    assertNull(Connect.connection(new JSONObject(PHONES).put("id", "telegram")).phones);
  }

  @Test public void buildsThePhoneRequests () throws Exception {
    assertTrue(new JSONObject("{\"number\":\"15550100143\",\"business\":true}").similar(Connect.phoneBody("15550100143", null, true)));
    JSONObject same = Connect.phoneBody("15550100143", "", null);
    assertEquals("", same.getString("email")); // "" = the main phone's account
    assertFalse(same.has("business"));
    assertEquals("x@example.org", Connect.phoneBody("15550100143", " x@example.org ", false).getString("email"));
    assertFalse(Connect.phoneBody("15550100143", " x@example.org ", false).getBoolean("business"));
    assertEquals("{\"number\":\"15550100143\"}", Connect.phoneLoginBody("15550100143", null).toString());
    assertEquals("{\"number\":\"15550100143\"}", Connect.phoneLoginBody("15550100143", " ").toString());
    assertEquals("x@example.org", Connect.phoneLoginBody("15550100143", "x@example.org").getString("email"));
  }

  @Test public void demoPhonesTakeTheirAccountBusinessAndSignIn () {
    DemoConnect.INSTANCE.demoPhones();
    List<Connect.Phone> ps = overview().get("whatsapp").phones;
    assertEquals(2, ps.size());
    assertTrue(ps.get(0).first);
    assertTrue(ps.get(0).signedIn);
    Connect.Phone shop = ps.get(1);
    assertEquals("0042", shop.last4);
    assertTrue(shop.ownEmail);
    assertTrue(shop.business);
    assertFalse(shop.signedIn);
    assertTrue("the main phone's key is shared", shop.keySet);
    assertFalse(shop.ownKey);
    SecretsClient c = client();
    // Back to the main phone's account: signed in with it.
    SecretsClient.Result r = c.post(Connect.WHATSAPP_PHONE, Connect.phoneBody(shop.number, "", false).toString());
    assertTrue(String.valueOf(r.problem), r.ok());
    Connect.Phone after = Connect.phones(r.json().getJSONArray("phones")).get(1);
    assertFalse(after.ownEmail);
    assertFalse(after.business);
    assertTrue(after.signedIn);
    assertEquals(ps.get(0).email, after.email);
    // Its own account again, and the sign-in for this number: Login.phone is its last four digits.
    assertTrue(c.post(Connect.WHATSAPP_PHONE, Connect.phoneBody(shop.number, "shop@example.org", null).toString()).ok());
    assertFalse(overview().get("whatsapp").phones.get(1).signedIn);
    Connect.Login l = login(c.post("/api/v1/connect/whatsapp/login", Connect.phoneLoginBody(shop.number, null).toString()));
    assertEquals("open_url", l.state);
    assertEquals("0042", l.phone);
    login(c.post("/api/v1/connect/whatsapp/token", "{\"token\":\"t\"}"));
    now.addAndGet(2_000);
    overview();
    now.addAndGet(2_000);
    Connect.Overview o = overview();
    assertTrue(o.get("whatsapp").phones.get(1).signedIn);
    assertEquals("the main phone's account stays", "connected", o.get("whatsapp").state);
    assertEquals("no_phone", c.post(Connect.WHATSAPP_PHONE, Connect.phoneBody("15550100100", null, true).toString()).problem.code);
  }
}

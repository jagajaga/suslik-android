package me.jagajaga.suslik.core;

import static org.junit.Assert.assertArrayEquals;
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
    // A fake key: the digits 0-9 repeated (a real backup key is 64 random digits).
    String digits = "0123456789012345678901234567890123456789012345678901234567890123";
    assertEquals(64, digits.length());
    assertEquals("as WhatsApp shows it: groups of four", digits, Connect.whatsappKey("0123 4567 8901 2345 6789 0123 4567 8901 2345 6789 0123 4567 8901 2345 6789 0123"));
    assertEquals("with a line break and dashes", digits, Connect.whatsappKey("0123-4567-8901-2345-6789-0123-4567-8901\n2345-6789-0123-4567-8901-2345-6789-0123 "));
    assertEquals("words round it", digits, Connect.whatsappKey("Key: " + digits + "."));
    assertEquals("63 digits is not the key", "", Connect.whatsappKey(digits.substring(1)));
    assertEquals("65 neither", "", Connect.whatsappKey(digits + "1"));
    assertEquals("", Connect.whatsappKey(null));
    assertEquals(12, Connect.digitCount("+44 7700 900123 x"));
    assertEquals(0, Connect.digitCount(null));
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
}

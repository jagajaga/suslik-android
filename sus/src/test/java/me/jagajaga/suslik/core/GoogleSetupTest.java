package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The guided Google setup (suslik docs/API.md "Google setup"): the server's answer read as it writes it (the fixture is
 * the gateway's own googleSetup() output), the steps per way, the client out of what he pastes or picks, the link body,
 * and the demo walked from a server with nothing set up to a passing check.
 */
public class GoogleSetupTest {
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

  private static JSONObject fixture () throws Exception {
    try (InputStream in = GoogleSetupTest.class.getResourceAsStream("/google-setup/server-answer.json")) {
      return new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
    }
  }

  @Test public void theServersAnswerIsReadAsItIsWritten () throws Exception {
    GoogleSetup.State s = GoogleSetup.state(fixture());
    assertEquals("external", s.path);
    assertEquals(Arrays.asList("personal", "apis", "link", "check"), s.steps(GoogleSetup.PERSONAL));
    assertEquals(Arrays.asList("project", "consent", "publish", "client", "apis", "link", "check"), s.steps(GoogleSetup.EXTERNAL));
    assertEquals("server", s.via);
    assertEquals("web", s.clientType);
    assertTrue(s.clientSet);
    assertEquals("123456789012", s.project);
    assertTrue(s.redirectMissing());
    assertEquals("https://box.example.org/api/v1/connect/google/callback", s.requiredRedirect().uri);
    assertEquals("client", s.start(s.way("")));
    assertTrue(s.link("apis").endsWith("&project=123456789012"));
    assertEquals(2, s.accounts.size());
    assertEquals(Arrays.asList("gmail", "calendar"), s.accounts.get(0).parts);
    assertNull("linked before the server kept what was granted", s.accounts.get(1).parts);
    assertEquals("work", s.accounts.get(1).name());
    assertEquals("open_url", s.login.state);
    GoogleSetup.Api cal = s.check.accounts.get(0).apis.get(1);
    assertEquals("disabled", cal.state);
    assertTrue(cal.fixUrl.startsWith("https://console.cloud.google.com/"));
    assertTrue(s.check.accounts.get(0).apis.get(2).ok());
    assertEquals(48210, s.check.accounts.get(0).apis.get(0).count);
  }

  @Test public void theWayIsTheClientsThenHisChoiceAndWithNeitherTheQuestionComesFirst () throws Exception {
    JSONObject j = fixture();
    j.put("path", "");
    j.getJSONObject("client").put("set", false);
    GoogleSetup.State s = GoogleSetup.state(j);
    assertEquals("", s.way(""));
    assertEquals(Collections.singletonList(GoogleSetup.CHOOSE), s.steps(s.way("")));
    assertEquals(GoogleSetup.CHOOSE, s.start(""));
    assertEquals(GoogleSetup.PERSONAL, s.way(GoogleSetup.PERSONAL));
    j.getJSONObject("client").put("set", true);
    assertEquals("a client set elsewhere takes any number of accounts", GoogleSetup.EXTERNAL, GoogleSetup.state(j).way(""));
    j.put("path", "personal");
    assertEquals("the client's own way wins", GoogleSetup.PERSONAL, GoogleSetup.state(j).way(GoogleSetup.EXTERNAL));
    // a link the server sends that the app must not open
    j.getJSONObject("links").put("apis", "http://evil.example/");
    assertEquals("", GoogleSetup.state(j).link("apis"));
  }

  @Test public void theClientComesFromTheDownloadedFileOrWhatHePastes () throws Exception {
    GoogleSetup.Client web = GoogleSetup.fromJson("{\"web\":{\"client_id\":\"123456789012-abcdefghijklmnop.apps.googleusercontent.com\","
      + "\"project_id\":\"suslik-1\",\"client_secret\":\"GOCSPX-abcdefghijklmnop\",\"redirect_uris\":[\"https://x/cb\"]}}");
    assertNotNull(web);
    assertEquals("web", web.type);
    assertNull(web.problem());
    assertEquals("123456789012", GoogleSetup.project(web.id));
    GoogleSetup.Client desktop = GoogleSetup.fromJson("{\"installed\":{\"client_id\":\"55555-zzzzzzzz.apps.googleusercontent.com\",\"client_secret\":\"GOCSPX-zzzzzzzzzz\"}}");
    assertEquals("desktop", desktop.type);
    assertNull(GoogleSetup.fromJson("{\"type\":\"service_account\",\"private_key\":\"x\"}"));
    assertNull(GoogleSetup.fromJson("not json"));
    assertNull(GoogleSetup.fromJson(null));

    assertEquals("no_id", new GoogleSetup.Client("", "s", "").problem());
    assertEquals("bad_id", new GoogleSetup.Client("abc", "GOCSPX-abcdefgh", "").problem());
    assertEquals("token", new GoogleSetup.Client("1//0abc", "GOCSPX-abcdefgh", "").problem());
    assertEquals("no_secret", new GoogleSetup.Client(web.id, " ", "").problem());
    assertEquals("id_as_secret", new GoogleSetup.Client(web.id, web.id, "").problem());
    assertEquals("token", new GoogleSetup.Client(web.id, "ya29.a0Af", "").problem());
    assertNull("pasted with spaces around", new GoogleSetup.Client("  " + web.id + "\n", " GOCSPX-abcdefgh ", "").problem());

    JSONObject args = web.args(GoogleSetup.PERSONAL);
    assertEquals(web.id, args.getString("clientId"));
    assertEquals("web", args.getString("type"));
    assertEquals("personal", args.getString("path"));
    assertFalse(new GoogleSetup.Client(web.id, "GOCSPX-x1234567", "").args("").has("path"));
    assertTrue("the change carries something typed: a failed send asks to type it again", Secrets.carriesTyped(GoogleSetup.OP_CLIENT, args));
  }

  @Test public void linkingThroughTheServerCarriesWhatHeTickedAndNoAddress () throws Exception {
    JSONObject b = GoogleSetup.linkBody("work", "server", "", Arrays.asList("calendar", "gmail"), true, true);
    assertEquals("server", b.getString("via"));
    assertFalse(b.has("redirectUri"));
    assertEquals("[\"gmail\",\"calendar\"]", b.getJSONArray("parts").toString());
    assertTrue(b.getBoolean("actions"));
    assertTrue(b.getBoolean("triage"));
    b = GoogleSetup.linkBody("home", "app", "http://127.0.0.1:4321/", Collections.singletonList("calendar"), false, true);
    assertEquals("http://127.0.0.1:4321/", b.getString("redirectUri"));
    assertFalse("archiving needs Gmail", b.getBoolean("triage"));
    List<GoogleSetup.Account> none = new ArrayList<>();
    assertEquals("personal", GoogleSetup.freeLabel(none));
  }

  private JSONObject call (String method, String path, JSONObject body) throws Exception {
    SecretsClient.Reply r = DemoConnect.INSTANCE.send(method, path, body == null ? null : body.toString());
    assertEquals(path + " " + new String(r.bytes, StandardCharsets.UTF_8), 200, r.status);
    return new JSONObject(new String(r.bytes, StandardCharsets.UTF_8));
  }

  @Test public void theDemoWalksFromNothingToAPassingCheck () throws Exception {
    DemoConnect.INSTANCE.googleFresh();
    GoogleSetup.State s = GoogleSetup.state(call("GET", GoogleSetup.PATH, null));
    assertFalse(s.clientSet);
    assertEquals(GoogleSetup.CHOOSE, s.start(s.way("")));
    assertEquals("personal", s.start(GoogleSetup.PERSONAL));
    assertEquals("project", s.start(GoogleSetup.EXTERNAL));
    assertTrue(s.link("personal").startsWith("https://console.cloud.google.com/auth/overview/personal"));
    assertEquals("Google needs its client first", "needs_keys",
      Connect.overview(call("GET", Connect.BASE, null)).get("google").state);

    // the client saved (the demo's Secrets took the signed change), its redirect URI not on it yet
    DemoSecrets.INSTANCE.markSet("GOOGLE_OAUTH_CLIENT_ID", ".com");
    DemoSecrets.INSTANCE.markSet("GOOGLE_OAUTH_CLIENT_SECRET", "5678");
    DemoConnect.INSTANCE.clientSaved("web", "personal", false);
    s = GoogleSetup.state(call("GET", GoogleSetup.PATH, null));
    assertTrue(s.redirectMissing());
    assertEquals("personal", s.start(s.way("")));
    s = GoogleSetup.state(call("POST", GoogleSetup.REDIRECTS, new JSONObject()));
    assertFalse(s.redirectMissing());
    assertEquals("apis", s.start(s.way("")));

    // Link account through the server: Google's answer arrives by itself
    Connect.Login l = Connect.login(call("POST", GoogleSetup.LOGIN, GoogleSetup.linkBody("personal", "server", "",
      Arrays.asList("gmail", "calendar"), false, false)));
    assertEquals("open_url", l.state);
    assertEquals("Google answers the server, not the phone", DemoConnect.CALLBACK, Connect.query(l.url, "redirect_uri"));
    now.addAndGet(7500);
    s = GoogleSetup.state(call("GET", GoogleSetup.PATH, null));
    assertEquals("done", s.login.state);
    assertEquals(Arrays.asList("gmail", "calendar"), s.accounts.get(0).parts);
    assertEquals("check", s.start(s.way("")));
    assertFalse(s.finished);

    s = GoogleSetup.state(call("POST", GoogleSetup.CHECK, new JSONObject()));
    assertTrue(s.check.ok);
    assertEquals("skipped", s.check.accounts.get(0).apis.get(2).state);
    assertTrue(s.finished);
    assertEquals("connected", Connect.overview(call("GET", Connect.BASE, null)).get("google").state);

    DemoConnect.INSTANCE.googleCalendarOff(true);
    s = GoogleSetup.state(call("POST", GoogleSetup.CHECK, new JSONObject()));
    assertFalse(s.check.ok);
    assertEquals("disabled", s.check.accounts.get(0).apis.get(1).state);
    assertEquals("apis", s.start(GoogleSetup.PERSONAL));
  }
}

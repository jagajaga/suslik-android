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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One Google account's accesses on Settings ▸ Connections ▸ Google: what each shows (on, off, unknown), which removal is
 * refused, the link body that adds or removes one, and the demo answering every add and remove.
 */
public class GoogleAccessTest {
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

  private static GoogleSetup.Account account (String json) throws Exception {
    return GoogleSetup.state(new JSONObject().put("accounts", new org.json.JSONArray().put(new JSONObject(json)))).accounts.get(0);
  }

  private static GoogleSetup.Access access (GoogleSetup.Account a, String key) {
    for (GoogleSetup.Access x : GoogleSetup.accesses(a)) if (x.key.equals(key)) return x;
    throw new AssertionError(key);
  }

  @Test public void eachAccessIsOnOrOffAsTheServerSays () throws Exception {
    GoogleSetup.Account a = account("{\"label\":\"work\",\"email\":\"w@example.com\",\"parts\":[\"gmail\",\"calendar\"],\"actions\":true,\"drive\":\"full\"}");
    List<GoogleSetup.Access> all = GoogleSetup.accesses(a);
    assertEquals(GoogleSetup.ACCESSES, Arrays.asList(all.get(0).key, all.get(1).key, all.get(2).key, all.get(3).key, all.get(4).key, all.get(5).key));
    assertEquals(Boolean.TRUE, access(a, "calendar").on);
    assertEquals(Boolean.FALSE, access(a, "contacts").on);
    assertEquals(Boolean.TRUE, access(a, "gmail").on);
    assertEquals(Boolean.TRUE, access(a, "actions").on);
    assertEquals(Boolean.TRUE, access(a, "drive").on);
    assertFalse(access(a, "drive").readOnly);
    assertNull("two parts: either may go", access(a, "gmail").keep);
  }

  @Test public void theLastPartCannotBeRemovedAndSaysWhy () throws Exception {
    GoogleSetup.Account a = account("{\"label\":\"work\",\"parts\":[\"calendar\"],\"actions\":false}");
    assertNotNull(access(a, "calendar").keep);
    assertTrue(access(a, "calendar").keep.contains("at least one"));
    assertNull("an access that is off is added, not removed", access(a, "gmail").keep);
    assertNull(GoogleSetup.relinkBody(a, "calendar", false, "server", ""));
  }

  @Test public void driveIsReadOnlyFullOrNoneAndMissingIsNone () throws Exception {
    assertTrue(access(account("{\"label\":\"a\",\"parts\":[\"gmail\"],\"drive\":\"read\"}"), "drive").readOnly);
    assertEquals(Boolean.FALSE, access(account("{\"label\":\"a\",\"parts\":[\"gmail\"]}"), "drive").on);
    assertEquals(Boolean.FALSE, access(account("{\"label\":\"a\",\"parts\":[\"gmail\"],\"drive\":null}"), "drive").on);
    assertEquals("", account("{\"label\":\"a\",\"drive\":\"owner\"}").drive);
  }

  @Test public void anAccountLinkedBeforeNotesWereKeptIsUnknown () throws Exception {
    GoogleSetup.Account a = account("{\"label\":\"old\",\"parts\":null,\"drive\":\"full\"}");
    assertTrue(a.unknown());
    for (String k : Arrays.asList("calendar", "contacts", "gmail", "actions")) assertNull(k, access(a, k).on);
    assertEquals("Drive is known from its own accounts", Boolean.TRUE, access(a, "drive").on);
    JSONObject b = GoogleSetup.relinkBody(a, "again", true, "server", "");
    assertEquals("[\"gmail\",\"calendar\",\"contacts\"]", b.getJSONArray("parts").toString());
  }

  @Test public void everyAccessHasItsOwnName () {
    assertEquals("Calendar", GoogleSetup.accessName("calendar"));
    assertEquals("Contacts", GoogleSetup.accessName("contacts"));
    assertEquals("Gmail read", GoogleSetup.accessName("gmail"));
    assertEquals("Gmail drafts and events", GoogleSetup.accessName("actions"));
    assertEquals("Google Drive", GoogleSetup.accessName("drive"));
    assertEquals("an unknown part is not Contacts", "tasks", GoogleSetup.accessName("tasks"));
  }

  @Test public void addingOrRemovingRelinksThatAccountWithTheNewSet () throws Exception {
    GoogleSetup.Account a = account("{\"label\":\"work\",\"parts\":[\"gmail\",\"calendar\"],\"actions\":true,\"triage\":true,\"drive\":\"full\"}");
    JSONObject add = GoogleSetup.relinkBody(a, "contacts", true, "server", "");
    assertEquals("work", add.getString("label"));
    assertEquals("server", add.getString("via"));
    assertEquals("[\"gmail\",\"calendar\",\"contacts\"]", add.getJSONArray("parts").toString());
    assertTrue(add.getBoolean("actions"));
    assertTrue(add.getBoolean("triage"));
    assertFalse("the server keeps full Drive: nothing about it is sent", add.has("drive"));

    JSONObject rm = GoogleSetup.relinkBody(a, "gmail", false, "server", "");
    assertEquals("[\"calendar\"]", rm.getJSONArray("parts").toString());
    assertFalse("archiving goes with Gmail", rm.getBoolean("triage"));

    JSONObject noTriage = GoogleSetup.relinkBody(a, "triage", false, "server", "");
    assertFalse(noTriage.getBoolean("triage"));
    assertTrue(noTriage.getBoolean("actions"));
    assertFalse(noTriage.has("drive"));
    assertEquals("[\"gmail\",\"calendar\"]", noTriage.getJSONArray("parts").toString());
    JSONObject noActions = GoogleSetup.relinkBody(a, "actions", false, "app", "http://127.0.0.1:4000/");
    assertFalse(noActions.getBoolean("actions"));
    assertEquals("http://127.0.0.1:4000/", noActions.getString("redirectUri"));
    assertEquals("[\"gmail\",\"calendar\"]", noActions.getJSONArray("parts").toString());

    assertNull("Drive has its own sign-in", GoogleSetup.relinkBody(a, "drive", true, "server", ""));
    assertEquals("/api/v1/connect/ext/google-drive/signin", GoogleSetup.DRIVE_SIGNIN);
    assertEquals("/api/v1/connect/ext/google-drive/accounts/work", GoogleSetup.driveAccount("work"));
  }

  @Test public void defaultsDoNotExpandAnExistingAccount () throws Exception {
    GoogleSetup.Account existing = account("{\"label\":\"work\",\"parts\":[\"calendar\"]}");
    List<GoogleSetup.Account> accounts = Arrays.asList(existing);
    JSONObject fresh = GoogleSetup.wizardBody(accounts, "personal", "server", "", GoogleSetup.PARTS, true, true, true);
    for (String key : Arrays.asList("actions", "triage", "drive")) assertTrue(fresh.getBoolean(key));
    JSONObject limited = GoogleSetup.wizardBody(accounts, "other", "server", "", GoogleSetup.PARTS, false, false, false);
    for (String key : Arrays.asList("actions", "triage", "drive")) assertFalse(limited.getBoolean(key));
    JSONObject edit = GoogleSetup.wizardBody(accounts, "work", "server", "", GoogleSetup.PARTS, true, true, true);
    assertFalse(edit.getBoolean("actions"));
    assertFalse(edit.getBoolean("triage"));
    assertFalse(edit.has("drive"));
    assertEquals("[\"calendar\"]", edit.getJSONArray("parts").toString());
  }

  private JSONObject call (String method, String path, JSONObject body) throws Exception {
    SecretsClient.Reply r = DemoConnect.INSTANCE.send(method, path, body == null ? null : body.toString());
    assertEquals(path + " " + new String(r.bytes, StandardCharsets.UTF_8), 200, r.status);
    return new JSONObject(new String(r.bytes, StandardCharsets.UTF_8));
  }

  @Test public void theDemoAnswersEveryAddAndRemove () throws Exception {
    GoogleSetup.Account a = GoogleSetup.state(call("GET", GoogleSetup.PATH, null)).accounts.get(0);
    assertEquals("personal", a.label);
    assertEquals(GoogleSetup.DRIVE_READ, a.drive);
    assertEquals(Boolean.FALSE, access(a, "contacts").on);

    // add Contacts: the same nickname linked again, Drive kept
    Connect.Login l = Connect.login(call("POST", GoogleSetup.LOGIN, GoogleSetup.relinkBody(a, "contacts", true, "server", "")));
    assertEquals("open_url", l.state);
    now.addAndGet(7500);
    GoogleSetup.State s = GoogleSetup.state(call("GET", GoogleSetup.PATH, null));
    assertEquals("still one account", 1, s.accounts.size());
    a = s.accounts.get(0);
    assertEquals(Arrays.asList("gmail", "calendar", "contacts"), a.parts);
    assertEquals(GoogleSetup.DRIVE_READ, a.drive);

    // Drive: full access through its sign-in, then removed
    Extensions.Extension d = Extensions.extension(call("POST", GoogleSetup.DRIVE_SIGNIN, new JSONObject().put("way", "oauth2")));
    assertTrue(d.login.url.startsWith("https://accounts.google.com/"));
    assertEquals(GoogleSetup.DRIVE_FULL, GoogleSetup.state(call("GET", GoogleSetup.PATH, null)).accounts.get(0).drive);
    call("DELETE", GoogleSetup.driveAccount("personal"), null);
    assertEquals("", GoogleSetup.state(call("GET", GoogleSetup.PATH, null)).accounts.get(0).drive);
  }
}

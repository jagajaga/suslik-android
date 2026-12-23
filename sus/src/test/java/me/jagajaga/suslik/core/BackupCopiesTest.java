package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Copies of the backup (suslik docs/API.md "Copy", "CopyLogin"; BackupCopies, CopyCatch): each state's setup block on the
 * add-on sheet, the signed Pause and Turn on and the unsigned Resume, the catch of rclone's redirect on the device's
 * own port (only its sign-in's state), Copy now's answers, the proposal "Add a copy" sends, the Backups page's Copies
 * section, and the demo's copies.
 */
public class BackupCopiesTest {
  /** 2026-12-07 10:00 in UTC. */
  private static final long NOW = ZonedDateTime.of(2026, 12, 7, 10, 0, 0, 0, ZoneId.of("UTC")).toEpochSecond();
  private static final When.Style UTC = When.DEFAULT.with(ZoneId.of("UTC"), true);
  private static final String STATE = "s7Hq2mXw9pLk";
  private final AtomicLong now = new AtomicLong(NOW * 1000);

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

  // ---------------------------------------------------------------- the server's Copy, one per state

  /** A Copy as scripts/copies_page.py answers it, in [state] with [actions]; [extra] replaces fields. */
  static JSONObject copy (String state, String... actions) {
    JSONObject j = new JSONObject().put("id", "my-copy-dropbox").put("kind", "dropbox").put("title", "Dropbox").put("label", "Second copy: Dropbox")
      .put("place", "Dropbox ▸ Suslik backup copy").put("account", JSONObject.NULL).put("madeBy", "assistant").put("state", state)
      .put("detail", "Sentence for " + state + ".").put("lastRun", JSONObject.NULL).put("lastOk", JSONObject.NULL).put("running", JSONObject.NULL)
      .put("copyNowAfter", JSONObject.NULL).put("signin", new JSONObject().put("login", JSONObject.NULL)).put("head", JSONObject.NULL)
      .put("grant", "Dropbox will ask you to allow rclone.").put("actions", new JSONArray(Arrays.asList(actions)))
      .put("signed", new JSONArray());
    if ("signing_in".equals(state)) {
      j.getJSONObject("signin").put("login", new JSONObject().put("kind", "oauth2").put("state", "open_url").put("detail", "Allow it.")
        .put("url", "https://www.dropbox.com/oauth2/authorize?client_id=x&state=" + STATE)
        .put("catch", new JSONArray().put("http://localhost:53682/").put("http://127.0.0.1:53682/"))
        .put("input", new JSONObject().put("name", "redirect").put("label", "The address your browser shows").put("secret", true)));
    }
    return j;
  }

  private static BackupCopies.Copy read (JSONObject j) {
    BackupCopies.Copy c = BackupCopies.copy(j);
    assertNotNull(j.toString(), c);
    return c;
  }

  private static BackupCopies.Block block (JSONObject j) {
    return BackupCopies.block(read(j), NOW, UTC);
  }

  @Test public void needsSigninSaysWhatRcloneGetsThenOffersTheSignIn () {
    BackupCopies.Block b = block(copy("needs_signin", "signin", "remove"));
    assertEquals("Dropbox will ask you to allow rclone.", b.grant);
    assertEquals(Collections.singletonList(BackupCopies.Button.SIGN_IN), b.buttons);
    assertEquals("Sign in to Dropbox", BackupCopies.signInLabel(read(copy("needs_signin", "signin"))));
    assertFalse(b.paste);
    assertFalse(b.progress);
    assertEquals("Where", b.rows.get(0).name);
    assertEquals("Dropbox ▸ Suslik backup copy", b.rows.get(0).text);
    assertEquals("no account before the sign-in", 1, b.rows.size());
    assertEquals("Sentence for needs_signin.", b.detail);
    assertEquals("Needs your sign-in", BackupCopies.status(read(copy("needs_signin"))));
    assertTrue("it waits for him: the clock, never a pause", BackupCopies.waitsForYou(read(copy("needs_signin"))));
    assertEquals(Connect.Tone.MOVING, BackupCopies.tone(read(copy("needs_signin"))));
    assertTrue(BackupCopies.waitsForYou(read(copy("ready"))));
    assertFalse(BackupCopies.waitsForYou(read(copy("paused"))));
    assertFalse(BackupCopies.waitsForYou(read(copy("on"))));
  }

  @Test public void signingInShowsProgressCancelAndThePasteField () {
    BackupCopies.Copy c = read(copy("signing_in", "signin", "remove"));
    BackupCopies.Block b = BackupCopies.block(c, NOW, UTC);
    assertTrue(b.progress);
    assertTrue("Android offers the paste fallback", b.paste);
    assertEquals(Collections.singletonList(BackupCopies.Button.CANCEL_SIGN_IN), b.buttons);
    assertEquals("", b.grant);
    assertEquals(STATE, c.login.state());
    assertEquals("The address your browser shows", c.login.inputLabel);
    assertEquals(Arrays.asList("http://localhost:53682/", "http://127.0.0.1:53682/"), c.login.catches);
    // a consent page that is not https is never kept to be opened
    JSONObject plain = copy("signing_in");
    plain.getJSONObject("signin").getJSONObject("login").put("url", "http://www.dropbox.com/oauth2/authorize?state=" + STATE);
    assertNull(read(plain).login);
    assertFalse(BackupCopies.block(read(plain), NOW, UTC).paste);
  }

  @Test public void checkingIsProgressWithNothingToTap () {
    BackupCopies.Block b = block(copy("checking", "remove"));
    assertTrue(b.progress);
    assertTrue(b.buttons.isEmpty());
    assertFalse(b.paste);
    assertTrue(read(copy("checking")).moving());
    assertFalse(read(copy("ready")).moving());
  }

  @Test public void readyShowsTheAccountInFullAndTurnOnIsSignedWithItsHead () {
    JSONObject j = copy("ready", "on", "signin", "remove").put("account", "jane.doe@example.org").put("head", "a1b2c3d4e5f6");
    BackupCopies.Block b = block(j);
    assertEquals(Collections.singletonList(BackupCopies.Button.TURN_ON), b.buttons);
    assertEquals("jane.doe@example.org", b.rows.get(1).text);
    assertEquals("Account", b.rows.get(1).name);
    BackupCopies.Request r = BackupCopies.turnOn(read(j));
    assertTrue(r.signed());
    assertEquals("backup.copy.on", r.op);
    assertEquals("{\"head\":\"a1b2c3d4e5f6\",\"id\":\"my-copy-dropbox\"}", Secrets.json(r.body));
    assertNull("no head: nothing to sign", BackupCopies.turnOn(read(copy("ready", "on"))));
    assertNull("only a ready copy", BackupCopies.turnOn(read(copy("on", "now").put("head", "a1b2c3d4e5f6"))));
    assertTrue(Secrets.OPS.contains("backup.copy.on"));
    assertTrue(Secrets.needsSignature("backup.copy.on"));
  }

  @Test public void refusedIsRedAndOffersSignInAgainOnlyWhenTheServerDoes () {
    BackupCopies.Block b = block(copy("refused", "signin", "remove"));
    assertTrue(b.detailRed);
    assertEquals(Collections.singletonList(BackupCopies.Button.SIGN_IN), b.buttons);
    assertEquals("Sign in again", BackupCopies.signInLabel(read(copy("refused", "signin"))));
    assertTrue(block(copy("refused", "remove")).buttons.isEmpty());
    assertEquals(Connect.Tone.FAILED, BackupCopies.tone(read(copy("refused"))));
  }

  @Test public void onAndFailedOfferCopyNowAndTheLastCopy () {
    JSONObject on = copy("on", "now", "pause", "remove").put("lastRun", new JSONObject().put("at", NOW - 5 * 3600 - 8 * 60).put("ok", true));
    BackupCopies.Block b = block(on);
    assertEquals(Collections.singletonList(BackupCopies.Button.COPY_NOW), b.buttons);
    assertTrue(b.copyNowEnabled);
    assertEquals("", b.copyNowNote);
    assertEquals("Last copy", b.rows.get(1).name);
    assertEquals("Copied 4:52 · 5 h ago", b.rows.get(1).text);
    assertFalse(b.rows.get(1).red);
    assertFalse(b.detailRed);
    assertEquals("On", BackupCopies.status(read(on)));
    // once an hour: grey, and when it may start again
    BackupCopies.Block soon = block(new JSONObject(on.toString()).put("copyNowAfter", NOW + 1800));
    assertFalse(soon.copyNowEnabled);
    assertEquals("You can copy again after 10:30.", soon.copyNowNote);
    BackupCopies.Block running = block(new JSONObject(on.toString()).put("running", new JSONObject().put("since", NOW - 60)));
    assertFalse(running.copyNowEnabled);
    assertEquals("A copy is running now.", running.copyNowNote);
    assertEquals("Copying now", BackupCopies.status(read(new JSONObject(on.toString()).put("running", new JSONObject().put("since", JSONObject.NULL)))));
    JSONObject failed = copy("failed", "now", "pause", "remove").put("lastRun", new JSONObject().put("at", NOW - 3600).put("ok", false));
    BackupCopies.Block f = block(failed);
    assertTrue(f.detailRed);
    assertTrue(f.rows.get(1).red);
    assertEquals("Failed 9:00 · 1 h ago", f.rows.get(1).text);
    assertEquals(Collections.singletonList(BackupCopies.Button.COPY_NOW), f.buttons);
    assertEquals("The last copy failed", BackupCopies.status(read(failed)));
  }

  @Test public void pausedOffersNothingInTheBlock () {
    assertTrue(block(copy("paused", "resume", "remove")).buttons.isEmpty());
    assertEquals("Paused", BackupCopies.status(read(copy("paused"))));
    assertEquals(Connect.Tone.OFF, BackupCopies.tone(read(copy("paused"))));
  }

  @Test public void aCopyThisAppDoesNotKnowIsLeftOut () {
    assertNull(BackupCopies.copy(copy("deleting")));
    assertNull(BackupCopies.copy(copy("on").put("id", "my-slack-backup")));
    assertNull(BackupCopies.copy("text"));
    assertEquals(1, BackupCopies.copies(new JSONArray().put(copy("on")).put(copy("weird"))).size());
  }

  @Test public void pauseIsSignedAndResumeIsTheCopysOwnUnsignedPut () {
    BackupCopies.Request p = BackupCopies.pause("my-copy-dropbox");
    assertTrue("pausing a copy lowers protection: signed", p.signed());
    assertEquals("backup.copy.pause", p.op);
    assertNull("never the add-on's unsigned PUT more/:id", p.path);
    assertEquals("{\"id\":\"my-copy-dropbox\"}", Secrets.json(p.body));
    assertTrue(Secrets.OPS.contains("backup.copy.pause"));
    assertTrue(Secrets.needsSignature("backup.copy.pause"));
    BackupCopies.Request r = BackupCopies.resume("my-copy-dropbox");
    assertFalse(r.signed());
    assertEquals("PUT", r.method);
    assertEquals("/api/v1/connect/backup/copies/my-copy-dropbox", r.path);
    assertEquals("{\"on\":true}", Secrets.json(r.body));
  }

  // ---------------------------------------------------------------- the catch of the redirect

  @Test public void onlyTheSignInsOwnAnswerIsCaught () {
    assertEquals("state=" + STATE + "&code=abc", BackupCopies.caught("GET /?state=" + STATE + "&code=abc HTTP/1.1", STATE));
    assertEquals("Google's scope comes along", "state=" + STATE + "&code=4%2Fx&scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.file",
      BackupCopies.caught("GET /?state=" + STATE + "&code=4%2Fx&scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.file HTTP/1.1", STATE));
    assertEquals("a refusal is the server's to say", "state=" + STATE + "&error=access_denied",
      BackupCopies.caught("GET /?state=" + STATE + "&error=access_denied HTTP/1.1", STATE));
    assertNull("another sign-in's state", BackupCopies.caught("GET /?state=other&code=abc HTTP/1.1", STATE));
    assertNull("no state", BackupCopies.caught("GET /?code=abc HTTP/1.1", STATE));
    assertNull("nothing expected", BackupCopies.caught("GET /?state=" + STATE + "&code=abc HTTP/1.1", ""));
    assertNull("nothing expected", BackupCopies.caught("GET /?state=&code=abc HTTP/1.1", ""));
    assertNull("not the root", BackupCopies.caught("GET /favicon.ico?state=" + STATE + "&code=abc HTTP/1.1", STATE));
    assertNull("not a GET", BackupCopies.caught("POST /?state=" + STATE + "&code=abc HTTP/1.1", STATE));
    assertNull("no code", BackupCopies.caught("GET /?state=" + STATE + " HTTP/1.1", STATE));
    assertNull(BackupCopies.caught(null, STATE));
  }

  @Test public void theRedirectIsRclonesOwnAddressWithTheHostItCameTo () {
    assertEquals(53682, BackupCopies.PORT);
    assertEquals("http://localhost:53682/?state=a&code=b", BackupCopies.redirect("localhost:53682", "state=a&code=b"));
    assertEquals("http://127.0.0.1:53682/?state=a&code=b", BackupCopies.redirect("127.0.0.1:53682", "state=a&code=b"));
    assertEquals("http://localhost:53682/?state=a&code=b", BackupCopies.redirect("[::1]:53682", "state=a&code=b"));
    assertEquals("http://localhost:53682/?state=a&code=b", BackupCopies.redirect(null, "state=a&code=b"));
    assertEquals("{\"values\":{\"redirect\":\"http://localhost:53682/?state=a&code=b\"}}", Secrets.json(BackupCopies.inputBody("http://localhost:53682/?state=a&code=b")));
  }

  private static String get (String host, int port, String target, String hostHeader) throws IOException {
    try (Socket s = new Socket(host, port)) {
      s.setSoTimeout(5000);
      s.getOutputStream().write(("GET " + target + " HTTP/1.1\r\nHost: " + hostHeader + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
      InputStream in = s.getInputStream();
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[4096];
      for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
      return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
  }

  private static boolean free (InetAddress at, int port) {
    try (ServerSocket s = new ServerSocket(port, 1, at)) {
      return true;
    } catch (IOException e) {
      return false;
    }
  }

  private static boolean hasV6 () {
    try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("::1"))) {
      return true;
    } catch (IOException e) {
      return false;
    }
  }

  @Test public void theCatchHoldsRclonesPortOnBothLoopbacksAndPassesOnlyItsSignIn () throws Exception {
    InetAddress v4 = InetAddress.getByName("127.0.0.1"), v6 = InetAddress.getByName("::1");
    assertTrue("the port is free on this machine", free(v4, 53682));
    BlockingQueue<String> got = new ArrayBlockingQueue<>(2);
    CopyCatch held = CopyCatch.open();
    try {
      assertFalse("53682 is held on 127.0.0.1", free(v4, 53682));
      if (hasV6()) {
        assertFalse("and on ::1", free(v6, 53682));
        assertEquals(2, held.servers().size());
      }
      // a second sign-in (or another app) can't take it: open() refuses, nothing half-held
      try {
        CopyCatch.open().close();
        fail("the port was taken twice");
      } catch (IOException expected) {
        // the sheet says PORT_TAKEN and opens nothing
      }
      held.expect(STATE, got::add);
      String other = get("127.0.0.1", 53682, "/?state=other&code=stolen", "localhost:53682");
      assertTrue(other, other.startsWith("HTTP/1.1 404"));
      String favicon = get("127.0.0.1", 53682, "/favicon.ico", "localhost:53682");
      assertTrue(favicon, favicon.startsWith("HTTP/1.1 404"));
      assertNull("nothing passed on", got.poll(200, TimeUnit.MILLISECONDS));
      String ok = get("127.0.0.1", 53682, "/?state=" + STATE + "&code=4%2Fabc", "localhost:53682");
      assertTrue(ok, ok.startsWith("HTTP/1.1 200"));
      assertTrue(ok, ok.contains(BackupCopies.DONE));
      assertEquals("http://localhost:53682/?state=" + STATE + "&code=4%2Fabc", got.poll(5, TimeUnit.SECONDS));
      assertTrue("closed", held.isClosed());
      awaitPortRelease();
    } finally {
      held.close();
    }
  }

  @Test public void theCatchOverIpv6AndAPortTakenByAnotherApp () throws Exception {
    // another app holds 127.0.0.1:53682: nothing is held, the IOException is the sheet's "port taken"
    try (ServerSocket squatter = new ServerSocket(53682, 1, InetAddress.getByName("127.0.0.1"))) {
      try {
        CopyCatch.open().close();
        fail("opened over another app's listener");
      } catch (IOException expected) {
        // nothing opened
      }
    }
    if (!hasV6()) return;
    try (ServerSocket squatter = new ServerSocket(53682, 1, InetAddress.getByName("::1"))) {
      try {
        CopyCatch.open().close();
        fail("opened while another app holds ::1");
      } catch (IOException expected) {
        assertTrue("127.0.0.1 was let go again", free(InetAddress.getByName("127.0.0.1"), 53682));
      }
    }
    BlockingQueue<String> got = new ArrayBlockingQueue<>(2);
    try (CopyCatch held = CopyCatch.open()) {
      held.expect(STATE, got::add);
      String ok = get("::1", 53682, "/?state=" + STATE + "&code=c", "localhost:53682");
      assertTrue(ok.startsWith("HTTP/1.1 200"));
      assertEquals("http://localhost:53682/?state=" + STATE + "&code=c", got.poll(5, TimeUnit.SECONDS));
    }
    awaitPortRelease();
  }

  // A listener closed during accept releases the address when the waiting thread returns.
  private static void awaitPortRelease () throws Exception {
    InetAddress v4 = InetAddress.getByName("127.0.0.1"), v6 = InetAddress.getByName("::1");
    for (int i = 0; i < 100 && !(free(v4, 53682) && (!hasV6() || free(v6, 53682))); i++) Thread.sleep(20);
    assertTrue("127.0.0.1 free again", free(v4, 53682));
    if (hasV6()) assertTrue("::1 free again", free(v6, 53682));
  }

  // ---------------------------------------------------------------- Copy now

  @Test public void copyNowSaysStartedOrWhyNot () {
    BackupCopies.Copy c = read(copy("on", "now").put("copyNowAfter", NOW + 1800));
    assertEquals("Copy started. The result shows here when it's done.", BackupCopies.afterCopyNow(202, null, null, c, 0, NOW, UTC));
    assertEquals("Try again after 10:30.", BackupCopies.afterCopyNow(429, "too_soon", "x", c, 0, NOW, UTC));
    assertEquals("from Retry-After", "Try again after 10:20.", BackupCopies.afterCopyNow(429, "too_soon", "x", read(copy("on")), 1200, NOW, UTC));
    assertEquals("A backup or another copy is running now. Try again when it's done.", BackupCopies.afterCopyNow(409, "running", "x", c, 0, NOW, UTC));
    assertEquals("The copy is not on.", BackupCopies.afterCopyNow(409, "off", "x", c, 0, NOW, UTC));
  }

  // ---------------------------------------------------------------- Add a copy

  @Test public void addACopyProposesTheRecipesDescription () {
    assertEquals("my-copy-dropbox", BackupCopies.newId("dropbox", Arrays.asList("my-copy-drive")));
    assertEquals("my-copy-dropbox-2", BackupCopies.newId("dropbox", Arrays.asList("my-copy-dropbox")));
    assertEquals("my-copy-dropbox-4", BackupCopies.newId("dropbox", Arrays.asList("my-copy-dropbox", "my-copy-dropbox-2", "my-copy-dropbox-3")));
    assertNull(BackupCopies.newId("dropbox", Arrays.asList("my-copy-dropbox", "my-copy-dropbox-2", "my-copy-dropbox-3", "my-copy-dropbox-4")));
    BackupCopies.Kind k = BackupCopies.kinds(new JSONArray().put(new JSONObject().put("kind", "drive").put("title", "Google Drive"))).get(0);
    JSONObject want = new JSONObject("{\"definition\":{\"id\":\"my-copy-drive\",\"version\":1,\"title\":\"Copy of my backups in Google Drive\","
      + "\"blurb\":\"Copies the encrypted backup to Google Drive after every nightly backup.\",\"addon\":{\"recipe\":\"backup-copy\","
      + "\"with\":{\"kind\":\"drive\",\"folder\":\"Suslik backup copy\"},\"schedule\":{\"after\":\"backup\"},\"outputs\":[{\"backupCopy\":{}}]}}}");
    assertEquals(Secrets.json(want), Secrets.json(BackupCopies.proposal("my-copy-drive", k)));
    assertTrue("a kind with odd characters is not offered", BackupCopies.kinds(new JSONArray().put(new JSONObject().put("kind", "../x").put("title", "X"))).isEmpty());
  }

  // ---------------------------------------------------------------- the Backups page

  private static JSONObject summary () {
    long night = NOW - 7 * 3600;
    return new JSONObject().put("keyExported", false).put("offServer", true)
      .put("last", new JSONObject().put("at", night).put("ok", true).put("result", "ok")).put("problem", JSONObject.NULL)
      .put("restore", new JSONObject().put("at", night).put("ok", true)).put("mirror", JSONObject.NULL)
      .put("canBackUpNow", true).put("canConfirmKey", true).put("keyConfirmed", true).put("keyConfirmedAt", night);
  }

  @Test public void theBackupsPageListsTheCopiesAndOffersAddACopy () {
    JSONObject on = copy("on", "now", "pause", "remove").put("lastRun", new JSONObject().put("at", NOW - 5 * 3600 - 8 * 60).put("ok", true));
    JSONObject drive = copy("needs_signin", "signin", "remove").put("id", "my-copy-drive").put("label", "Third copy: Google Drive")
      .put("detail", "Not on yet: sign in to Google Drive, then turn it on.");
    JSONObject j = summary().put("copies", new JSONArray().put(on).put(drive)).put("canAddCopy", true)
      .put("copyKinds", new JSONArray().put(new JSONObject().put("kind", "dropbox").put("title", "Dropbox")));
    BackupPage p = BackupPage.of(Extensions.BackupSummary.of(j), NOW, UTC);
    assertEquals(2, p.copies.size());
    assertEquals("Second copy: Dropbox", p.copies.get(0).label);
    assertEquals("Copied 4:52", p.copies.get(0).value);
    assertEquals(BackupPage.Tone.GOOD, p.copies.get(0).tone);
    assertEquals("my-copy-drive", p.copies.get(1).id);
    assertEquals("Not on yet: sign in to Google Drive, then turn it on.", p.copies.get(1).value);
    assertTrue(p.addCopy);
    assertFalse("a server that lists copies says the second copy there, not as the old row",
      p.places.stream().anyMatch(r -> r.label.equals("Second copy")));
    // the old second copy (BACKUP_MIRROR) still there: its row stays
    j.put("mirror", new JSONObject().put("state", "ok").put("lastOk", NOW - 3600).put("lastFailed", false));
    assertTrue(BackupPage.of(Extensions.BackupSummary.of(j), NOW, UTC).places.stream().anyMatch(r -> r.label.equals("Second copy")));
    assertFalse("nothing to add without places", BackupPage.of(Extensions.BackupSummary.of(j.put("copyKinds", new JSONArray())), NOW, UTC).addCopy);
    // an older server: no section, the old row
    BackupPage old = BackupPage.of(Extensions.BackupSummary.of(summary()), NOW, UTC);
    assertTrue(old.copies.isEmpty());
    assertFalse(old.addCopy);
    assertTrue(old.places.stream().anyMatch(r -> r.label.equals("Second copy")));
    Extensions.BackupSummary s = Extensions.BackupSummary.of(summary().put("copies", new JSONArray().put(on)));
    assertEquals("my-copy-dropbox", BackupCopies.of(s, "my-copy-dropbox").id);
    assertNull(BackupCopies.of(s, "my-copy-drive"));
  }

  // ---------------------------------------------------------------- the demo

  private static JSONObject call (String method, String path, JSONObject body) {
    SecretsClient.Reply r = DemoConnect.INSTANCE.send(method, path, body == null ? null : body.toString());
    return new JSONObject(r.text()).put("_status", r.status);
  }

  private static JSONObject demoCopy (String id) {
    JSONObject o = call("GET", "/api/v1/connect", null);
    for (Object c : o.getJSONObject("backup").getJSONArray("copies")) if (((JSONObject) c).getString("id").equals(id)) return (JSONObject) c;
    return null;
  }

  @Test public void theDemoHasDropboxOnAndDriveWaitingAsAddOnsToo () {
    JSONObject o = call("GET", "/api/v1/connect", null);
    assertEquals(new java.util.ArrayList<String>(), ExtensionShape.overview(o));
    BackupCopies.Copy d = read(demoCopy("my-copy-dropbox")), g = read(demoCopy("my-copy-drive"));
    assertEquals("on", d.state);
    assertEquals("jane.doe@example.org", d.account);
    assertTrue(d.lastRunOk);
    assertEquals("4:52", When.time(d.lastRunAt, When.DEFAULT));
    assertEquals("needs_signin", g.state);
    assertEquals("assistant", g.madeBy);
    assertEquals("Third copy: Google Drive", g.label);
    Connect.Overview ov = Connect.overview(o);
    Connect.Connector row = ov.more.get("my-copy-drive");
    assertTrue(BackupCopies.isCopy(row));
    assertEquals(Addons.Section.ADDONS, Addons.section(row));
    assertEquals("Finish setting up: sign in to Google Drive.", row.addon.setup);
    assertEquals("Finish setting up: sign in to Google Drive.", Addons.subtitle(row));
    assertEquals("the row does not say its setup twice", "", Addons.next(row, NOW, UTC));
    assertEquals("After the nightly backup", Addons.next(ov.more.get("my-copy-dropbox"), NOW, UTC));
    assertTrue(BackupCopies.isCopy(ov.more.get("my-copy-dropbox")));
    assertFalse(BackupCopies.isCopy(ov.more.get("my-slack-backup")));
  }

  @Test public void theDemoSignInCatchCheckTurnOnPauseResumeAndCopyNow () {
    String base = "/api/v1/connect/backup/copies/my-copy-drive";
    JSONObject s = call("POST", base + "/signin", new JSONObject());
    BackupCopies.Copy c = read(s);
    assertEquals("signing_in", c.state);
    String state = c.login.state();
    assertFalse(state.isEmpty());
    assertTrue(c.login.url.startsWith("https://accounts.google.com/o/oauth2/auth?"));
    assertEquals(400, call("POST", base + "/signin/input", BackupCopies.inputBody("http://localhost:53682/?state=other&code=x")).getInt("_status"));
    assertEquals(400, call("POST", base + "/signin/input", BackupCopies.inputBody("http://evil.example/?state=" + state + "&code=x")).getInt("_status"));
    JSONObject in = call("POST", base + "/signin/input", BackupCopies.inputBody(BackupCopies.redirect("localhost:53682", "state=" + state + "&code=demo")));
    assertEquals("checking", in.getString("state"));
    now.addAndGet(DemoCopies.CHECK_MS);
    BackupCopies.Copy ready = read(call("GET", base, null));
    assertEquals("ready", ready.state);
    assertEquals("jane.doe@example.org", ready.account);
    BackupCopies.Request on = BackupCopies.turnOn(ready);
    try {
      DemoConnect.INSTANCE.signed(on.op, new JSONObject().put("id", ready.id).put("head", "000000000000"));
      fail("a head he did not see");
    } catch (DemoConnect.Stale expected) {
      // stale
    }
    DemoConnect.INSTANCE.signed(on.op, on.body);
    assertEquals("on", read(call("GET", base, null)).state);
    // the add-on's unsigned off is refused for a copy; the signed pause works; resume is the copy's own PUT
    JSONObject off = call("PUT", "/api/v1/connect/more/my-copy-drive", new JSONObject().put("on", false));
    assertEquals(400, off.getInt("_status"));
    assertEquals("signed_required", off.getString("code"));
    BackupCopies.Request pause = BackupCopies.pause("my-copy-drive");
    DemoConnect.INSTANCE.signed(pause.op, pause.body);
    assertEquals("paused", read(call("GET", base, null)).state);
    BackupCopies.Request resume = BackupCopies.resume("my-copy-drive");
    assertEquals("on", read(call(resume.method, resume.path, resume.body)).state);
    // Copy now: once an hour (the first copy started when it was turned on), then not while one runs
    JSONObject soon = call("POST", base + "/now", new JSONObject());
    assertEquals(429, soon.getInt("_status"));
    assertEquals("too_soon", soon.getString("code"));
    now.addAndGet(3600_000L);
    assertEquals(202, call("POST", base + "/now", new JSONObject()).getInt("_status"));
    assertEquals("running", call("POST", base + "/now", new JSONObject()).getString("code"));
    assertTrue(read(call("GET", base, null)).runningSince >= 0);
    now.addAndGet(DemoCopies.COPY_MS);
    BackupCopies.Copy done = read(call("GET", base, null));
    assertEquals(-1, done.runningSince);
    assertTrue(done.lastRunOk);
    // remove: the add-on's connector.delete
    DemoConnect.INSTANCE.signed("connector.delete", new JSONObject().put("id", "my-copy-drive").put("data", "keep"));
    assertNull(demoCopy("my-copy-drive"));
    assertNull(Connect.overview(call("GET", "/api/v1/connect", null)).more.get("my-copy-drive"));
  }

  @Test public void theDemoAddsACopyThroughItsProposal () {
    BackupCopies.Kind k = BackupCopies.kinds(new JSONArray().put(new JSONObject().put("kind", "dropbox").put("title", "Dropbox"))).get(0);
    List<String> taken = DemoCopies.INSTANCE.ids();
    String id = BackupCopies.newId("dropbox", taken);
    assertEquals("my-copy-dropbox-2", id);
    JSONObject p = call("POST", BackupCopies.PROPOSALS, BackupCopies.proposal(id, k));
    assertEquals(200, p.getInt("_status"));
    JSONObject sheet = call("GET", BackupCopies.PROPOSALS + "/" + p.getString("id"), null);
    Addons.Sheet a = Addons.sheet(sheet.get("addon"));
    assertTrue(a.isRecipe());
    assertTrue("a recipe has no code of the assistant's to check", a.approvable());
    DemoConnect.INSTANCE.signed("connector.approve", new JSONObject().put("id", p.getString("id")).put("digest", sheet.getString("digest")));
    assertEquals("needs_signin", read(demoCopy(id)).state);
    assertEquals(422, call("POST", BackupCopies.PROPOSALS, BackupCopies.proposal(id, k)).getInt("_status"));
  }
}

package me.jagajaga.suslik.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.time.ZoneId;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import java.util.stream.Collectors;

/** Settings ▸ Backups (BackupPage), from invented summaries: every state reads as the design's words, never fine when it isn't. */
public class BackupPageTest {
  private static final When.Style S = new When.Style(ZoneId.of("UTC"), Locale.ENGLISH, true, "d MMM", "d MMM y");
  private static final long NOW = 1_764_950_000L;          // 5 Dec 2025, 15:53 UTC
  private static final String KEY = "Inv3nted-K3y-0001" + "abcdefgh".repeat(5) + "-the-end";

  /** A healthy server's summary, every field set; [edit] changes it. */
  static JSONObject healthy () throws Exception {
    return new JSONObject("{\"keyExported\":false,\"offServer\":true,"
      + "\"last\":{\"at\":" + (NOW - 11 * 3600) + ",\"ok\":true,\"result\":\"ok\"},"
      + "\"verified\":{\"at\":" + (NOW - 10 * 3600) + ",\"snapshotAt\":\"2025-12-05T04:30:00Z\"},\"problem\":null,"
      + "\"vaultKey\":{\"state\":\"ok\",\"lostAt\":null,\"inBackup\":true,\"exported\":false},"
      + "\"restore\":{\"at\":" + (NOW - 10 * 3600) + ",\"ok\":true},"
      + "\"mirror\":{\"state\":\"ok\",\"lastOk\":" + (NOW - 10 * 3600) + ",\"lastFailed\":false},"
      + "\"running\":null,\"canBackUpNow\":true,\"backUpNowAfter\":null,\"canConfirmKey\":true,\"keyProblem\":null,"
      + "\"keyConfirmed\":true,\"keyConfirmedAt\":" + (NOW - 20 * 86400) + "}");
  }

  static Extensions.BackupSummary of (JSONObject j) {
    return Extensions.BackupSummary.of(j);
  }

  static BackupPage page (JSONObject j) {
    return BackupPage.of(of(j), NOW, S);
  }

  static String row (java.util.List<BackupPage.Row> rows, String label) {
    for (BackupPage.Row r : rows) if (r.label.equals(label)) return r.value;
    return null;
  }

  @Test public void aHealthyServerReadsAsWorking () throws Exception {
    BackupPage p = page(healthy());
    assertEquals("Backups are working.", p.banner.text);
    assertEquals("Working", p.banner.shortText);
    assertEquals(BackupPage.Tone.GOOD, p.banner.tone);
    assertEquals("4:53 · 11 h ago\nWorked", row(p.status, "Last backup"));
    assertEquals("Restored fine · 5:53 · 10 h ago", row(p.status, "Restore test"));
    assertNull("nothing runs", row(p.status, "Running"));
    assertEquals("Proven restorable: the backup of 4:30.", p.proven);
    assertEquals("Off this server", row(p.places, "Main copy"));
    assertEquals("In sync · 5:53 · 10 h ago", row(p.places, "Second copy"));
    assertTrue(p.backUpNowShown && p.backUpNowEnabled);
    assertEquals("Confirmed on 15 Nov", p.keyLine);
    assertEquals("Show the key again", p.keyButton);
  }

  @Test public void theBannerSaysTheFirstThingThatNeedsHim () throws Exception {
    String[][] cases = {
      {"not_set_up", "Backups aren't set up on this server."}, {"failed", "The last backup failed."},
      {"restore_failed", "The last restore test failed, so the backup may not restore."},
      {"not_verified", "No backup has been proven to restore yet."},
      {"out_of_date", "No backup has been proven to restore in the last 3 days."},
      {"unknown", "Suslik can't check the backups right now."}, {"something-new", "Suslik can't check the backups right now."},
    };
    for (String[] c : cases) {
      // a problem comes before an unconfirmed key and a refused second copy
      JSONObject j = healthy().put("problem", c[0]).put("keyConfirmed", false);
      j.getJSONObject("mirror").put("state", "refused");
      assertEquals(c[0], c[1], page(j).banner.text);
      assertFalse(c[0], page(j).banner.tone == BackupPage.Tone.GOOD);
    }
    JSONObject key = healthy().put("keyConfirmed", false);
    key.getJSONObject("mirror").put("state", "refused");
    assertEquals(BackupPage.KEY_NOT_CONFIRMED, page(key).banner.text);
    JSONObject refused = healthy();
    refused.getJSONObject("mirror").put("state", "refused");
    assertEquals("The second copy isn't being made.", page(refused).banner.text);
    JSONObject unchecked = healthy();
    unchecked.getJSONObject("mirror").put("state", "unchecked");
    assertEquals("Suslik couldn't check the second copy.", page(unchecked).banner.text);
    // a key the server can't show still needs him
    assertEquals("Key not confirmed", page(healthy().put("keyConfirmed", false).put("canConfirmKey", false).put("keyProblem", "no_key")).banner.shortText);
  }

  @Test public void anOlderServerNeverReadsAsFineAndOffersNothing () throws Exception {
    BackupPage p = page(new JSONObject("{\"keyExported\":false,\"offServer\":true,\"last\":{\"at\":" + (NOW - 3600) + ",\"ok\":true}}"));
    assertEquals("Can't check", p.banner.shortText);
    assertFalse(p.backUpNowShown);
    assertEquals("", p.keyButton);
    assertEquals("No restore test recorded", row(p.status, "Restore test"));
    assertEquals("Not set up", row(p.places, "Second copy"));
    assertEquals("Can't check", BackupPage.banner(null).shortText);
  }

  @Test public void aPartialBackupIsItsOwnState () throws Exception {
    JSONObject j = healthy().put("last", new JSONObject().put("at", NOW - 600).put("ok", false).put("result", "partial"));
    BackupPage p = page(j);
    assertTrue(row(p.status, "Last backup").endsWith("Partial: Suslik's memory was busy, so this backup left it out"));
    assertEquals(BackupPage.Tone.WARN, p.status.get(0).tone);
    // an older server's ok:false without result is a failure, never partial
    j = healthy().put("last", new JSONObject().put("at", NOW - 600).put("ok", false));
    assertTrue(row(page(j).status, "Last backup").endsWith("Failed"));
  }

  @Test public void anUnreadableStatusIsCantTellNotNoBackups () throws Exception {
    BackupPage p = page(healthy().put("problem", "unknown").put("last", JSONObject.NULL));
    assertEquals("Can't tell right now", row(p.status, "Last backup"));
    assertEquals("No backup yet", row(page(healthy().put("problem", "not_verified").put("last", JSONObject.NULL)).status, "Last backup"));
  }

  @Test public void theRestoreTestLineSaysWhatItKnows () throws Exception {
    assertEquals("No restore test recorded", row(page(healthy().put("restore", JSONObject.NULL)).status, "Restore test"));
    assertEquals("Failed", row(page(healthy().put("restore", new JSONObject().put("at", JSONObject.NULL).put("ok", false))).status, "Restore test"));
    assertEquals("Failed · 5:53 · 10 h ago", row(page(healthy().put("restore", new JSONObject().put("at", NOW - 36000).put("ok", false))).status, "Restore test"));
    assertEquals("", page(healthy().put("verified", JSONObject.NULL)).proven);
  }

  @Test public void theSecondCopyIsSaidInFixedWordsOnly () throws Exception {
    String[][] cases = {{"new", "Making the first copy"}, {"unchecked", "Couldn't check it; it tries again tonight"},
      {"refused", "Refused: that place holds other files or another backup, so nothing was copied"}, {"", "Not checked yet"}};
    for (String[] c : cases) {
      JSONObject j = healthy();
      j.getJSONObject("mirror").put("state", c[0].isEmpty() ? JSONObject.NULL : c[0]).put("error", "rclone: /srv/secret-path 403");
      assertEquals(c[1], row(page(j).places, "Second copy"));
    }
    JSONObject failed = healthy();
    failed.getJSONObject("mirror").put("lastFailed", true);
    assertEquals("The last sync didn't finish; it tries again tonight", row(page(failed).places, "Second copy"));
    assertEquals("Not set up", row(page(healthy().put("mirror", JSONObject.NULL)).places, "Second copy"));
    assertEquals("Not set up", row(page(healthy().put("offServer", false)).places, "Main copy"));
  }

  @Test public void backUpNowWaitsWhileOneRunsAndForTheHour () throws Exception {
    BackupPage running = page(healthy().put("running", new JSONObject().put("since", NOW - 1500)));
    assertEquals("Since 15:28", row(running.status, "Running"));
    assertTrue(running.backUpNowShown);
    assertFalse(running.backUpNowEnabled);
    BackupPage soon = page(healthy().put("backUpNowAfter", NOW + 1200));
    assertFalse(soon.backUpNowEnabled);
    assertTrue(soon.backUpNowNote.startsWith("You can start another backup after 16:13. "));
    assertEquals("Backs up now, without the nightly restore test. During the day memory may be busy; then this backup is marked partial and tonight's backup covers the rest.",
      page(healthy()).backUpNowNote);
    assertTrue(page(healthy().put("backUpNowAfter", NOW - 1)).backUpNowEnabled);
    assertFalse(page(healthy().put("canBackUpNow", false)).backUpNowShown);
    assertEquals("Running now", row(page(healthy().put("running", new JSONObject().put("since", JSONObject.NULL))).status, "Running"));
  }

  @Test public void backUpNowNeverSaysItFinished () {
    assertEquals("Backup started. The result shows here when it's done.", BackupPage.afterBackUpNow(202, null, null, 0, NOW, S));
    assertEquals("A backup is running now.", BackupPage.afterBackUpNow(409, "running", "x", 0, NOW, S));
    assertEquals("A backup was started less than an hour ago. Try again after 16:23.", BackupPage.afterBackUpNow(429, "too_soon", "x", 1800, NOW, S));
    assertEquals("Backups aren't set up on this server yet.", BackupPage.afterBackUpNow(409, "not_set_up", "Backups aren't set up on this server yet.", 0, NOW, S));
    for (String code : new String[] {"running", "too_soon", "not_set_up", "x"}) {
      assertFalse(BackupPage.afterBackUpNow(409, code, "", 0, NOW, S).toLowerCase(Locale.ROOT).contains("finished"));
    }
  }

  @Test public void theKeyLineSaysWhereItStands () throws Exception {
    BackupPage p = page(healthy().put("keyConfirmed", false).put("keyConfirmedAt", JSONObject.NULL));
    assertEquals("Not confirmed yet", p.keyLine);   // the banner says why, once
    assertEquals("Show and confirm the key", p.keyButton);
    String[][] cases = {{"no_key", "There is no backup key on this server yet."}, {"unreadable", "The server can't read the backup key right now."},
      {"not_text", "This key can't be shown in the app: copy it on the server."}};
    for (String[] c : cases) {
      BackupPage q = page(healthy().put("keyConfirmed", false).put("canConfirmKey", false).put("keyProblem", c[0]));
      assertEquals(c[1], q.keyLine);
      assertEquals("no button when the key can't be shown", "", q.keyButton);
    }
  }

  @Test public void theKeyIsAskedBackByThreeDifferentGroups () {
    assertEquals(Arrays.asList("Inv3nted", "-K3y-000", "1abcdefg"), BackupPage.groups(KEY).subList(0, 3));
    assertEquals(KEY, String.join("", BackupPage.groups(KEY)));
    for (int seed = 0; seed < 200; seed++) {
      int[] n = BackupPage.pick(8, new Random(seed));
      assertEquals(3, n.length);
      assertTrue(n[0] >= 1 && n[0] < n[1] && n[1] < n[2] && n[2] <= 8);
    }
    assertArrayEquals(new int[] {1, 2}, BackupPage.pick(2, new Random(1)));
    assertEquals("Type groups 2, 5 and 8 to confirm", BackupPage.askLine(new int[] {2, 5, 8}));
    assertEquals("Type group 1 to confirm", BackupPage.askLine(new int[] {1}));
    String typed = BackupPage.typed(new int[] {2, 5, 8}, new String[] {" -K3y-000 ", "abcdefgh", "-the-end"});
    assertEquals("{\"2\":\"-K3y-000\",\"5\":\"abcdefgh\",\"8\":\"-the-end\"}", new JSONObject(typed).toString().replace("{\"2\"", "{\"2\""));
    assertEquals("-K3y-000", new JSONObject(typed).getString("2"));
    // every group seen over many sheets: the choice is not always the same three
    java.util.Set<Integer> seen = new java.util.HashSet<>();
    for (int seed = 0; seed < 500; seed++) for (int x : BackupPage.pick(8, new Random(seed))) seen.add(x);
    assertEquals(8, seen.size());
  }

  @Test public void theKeyIsTakenOnlyFromItsOwnDoneExport () throws Exception {
    JSONObject done = new JSONObject().put("id", "ab12ab12ab12ab12ab12").put("state", "done").put("ok", true).put("key", KEY);
    assertEquals(KEY, BackupPage.keyOf(done, "ab12ab12ab12ab12ab12"));
    assertNull("another change's answer", BackupPage.keyOf(done, "cd34cd34cd34cd34cd34"));
    assertNull("waiting", BackupPage.keyOf(new JSONObject(done.toString()).put("state", "waiting"), "ab12ab12ab12ab12ab12"));
    assertNull("refused", BackupPage.keyOf(new JSONObject(done.toString()).put("ok", false), "ab12ab12ab12ab12ab12"));
    assertNull("not text", BackupPage.keyOf(new JSONObject(done.toString()).put("key", "two\nlines"), "ab12ab12ab12ab12ab12"));
    assertNull(BackupPage.keyOf(null, "ab12ab12ab12ab12ab12"));
  }

  @Test public void theDemoServerShowsTheKeyOnceAndChecksTheGroups () throws Exception {
    DemoBackups.INSTANCE.setVariant("key");
    String key = DemoBackups.INSTANCE.export();
    java.util.List<String> g = BackupPage.groups(key);
    assertFalse(DemoBackups.INSTANCE.confirm(BackupPage.typed(new int[] {1, 2}, new String[] {g.get(0), g.get(1)})));
    assertFalse(DemoBackups.INSTANCE.confirm(BackupPage.typed(new int[] {1, 2, 3}, new String[] {g.get(0), g.get(1), "zzzzzzzz"})));
    assertFalse(of(DemoBackups.INSTANCE.summary()).keyConfirmed);
    assertTrue(DemoBackups.INSTANCE.confirm(BackupPage.typed(new int[] {1, 4, 8}, new String[] {g.get(0), g.get(3), g.get(7)})));
    assertTrue(of(DemoBackups.INSTANCE.summary()).keyConfirmed);
    for (String v : DemoBackups.VARIANTS) {
      assertTrue(v, DemoBackups.INSTANCE.setVariant(v));
      assertTrue(v, page(DemoBackups.INSTANCE.summary()).banner.text.length() > 0);
    }
    assertEquals("Last backup failed", page(set("failed")).banner.shortText);
    BackupPage old = page(set("old-server"));      // a server from before the page: status only, nothing offered
    assertFalse(old.backUpNowShown);
    assertEquals("", old.keyButton);
    DemoBackups.INSTANCE.reset();
  }

  private static JSONObject set (String v) throws Exception {
    DemoBackups.INSTANCE.setVariant(v);
    return DemoBackups.INSTANCE.summary();
  }

  @Test public void noWordOfThePageComesFromTheServersText () throws Exception {
    JSONObject j = healthy().put("problem", "failed");
    j.getJSONObject("mirror").put("state", "refused").put("error", "rclone remote:secret-bucket/restic refused");
    BackupPage p = page(j);
    String all = p.banner.text + p.status.stream().map(r -> r.value).collect(Collectors.joining()) + p.places.stream().map(r -> r.value).collect(Collectors.joining()) + p.keyLine;
    assertFalse(all.contains("rclone") || all.contains("secret-bucket"));
  }

  // ---------------------------------------------------------------- where backups go

  private static JSONObject at (String kind, String provider, String host, String bucket) throws Exception {
    JSONObject d = new JSONObject().put("kind", kind);
    if ("s3".equals(kind)) d.put("provider", provider).put("host", host).put("bucket", bucket);
    return healthy().put("destination", d).put("canChangeDestination", true);
  }

  private static JSONObject remote (Object label) throws Exception {
    return healthy().put("destination", new JSONObject().put("kind", "remote").put("label", label)).put("canChangeDestination", true);
  }

  @Test public void theShapeTakesARemotesLabelOfAtMost80 () throws Exception {
    org.json.JSONObject def = ExtensionShape.def("backupOverview");
    assertEquals(new java.util.ArrayList<String>(), ExtensionShape.problems(remote("y".repeat(80)), def, "$"));
    assertEquals(new java.util.ArrayList<String>(), ExtensionShape.problems(healthy().put("destination", new JSONObject().put("kind", "remote")), def, "$"));
    assertFalse(ExtensionShape.problems(remote("y".repeat(81)), def, "$").isEmpty());
    assertFalse("disk has no label", ExtensionShape.problems(healthy().put("destination", new JSONObject().put("kind", "disk").put("label", "x")), def, "$").isEmpty());
  }

  @Test public void anOlderServerShowsNoDestinationRowAndNoButton () throws Exception {
    BackupPage p = page(healthy());
    assertNull("no row", p.destination);
    assertEquals("no button", "", p.destinationButton);
    assertFalse(of(healthy()).destinationSaid);
    // the button only when the server takes the change, whatever it says about where backups go
    BackupPage told = page(at("s3", "hetzner", "fsn1.example-storage.test", "invented-bucket").put("canChangeDestination", false));
    assertEquals("Hetzner Object Storage, bucket invented-bucket", told.destination.label);
    assertEquals("", told.destinationButton);
    assertEquals("", page(healthy().put("destination", JSONObject.NULL)).destinationButton);
  }

  @Test public void theDestinationRowSaysWhereInFixedWords () throws Exception {
    BackupPage h = page(at("s3", "hetzner", "fsn1.your-objectstorage.com", "suslik-backup-abc1234567"));
    assertEquals("Hetzner Object Storage, bucket suslik-backup-abc1234567", h.destination.label);
    assertEquals("the host, smaller", "fsn1.your-objectstorage.com", h.destination.value);
    assertEquals("Change where backups go", h.destinationButton);
    assertEquals("DigitalOcean Spaces, bucket box-1", page(at("s3", "digitalocean", "fra1.digitaloceanspaces.com", "box-1")).destination.label);
    assertEquals("Amazon S3, bucket box-2", page(at("s3", "aws", "s3.eu-central-1.amazonaws.com", "box-2")).destination.label);
    // another storage is named by its host, which is then not said twice; a provider this app doesn't know is another
    BackupPage o = page(at("s3", "other", "s3.storage.example", "box-3"));
    assertEquals("s3.storage.example, bucket box-3", o.destination.label);
    assertEquals("", o.destination.value);
    assertEquals("s3.storage.example, bucket box-3", page(at("s3", "someday-new", "s3.storage.example", "box-3")).destination.label);
    BackupPage disk = page(at("disk", null, null, null));
    assertEquals("This server's own disk", disk.destination.label);
    assertEquals("Protects against mistakes, not against losing the server.", disk.destination.value);
    assertEquals("A place set up on the server's command line", page(at("remote", null, null, null)).destination.label);
    // a hand-made place the server names: its label, else the fixed words (empty, blank, too long, two lines)
    assertEquals("Dropbox", page(remote("  Dropbox ")).destination.label);
    assertEquals("An SFTP server (backup.example.net)", page(remote("An SFTP server (backup.example.net)")).destination.label);
    assertEquals("", page(remote("Google Drive")).destination.value);
    for (Object none : new Object[] {JSONObject.NULL, "", "   ", "x".repeat(81), "Two\nlines"}) {
      assertEquals(String.valueOf(none), BackupPage.REMOTE, page(remote(none)).destination.label);
    }
    assertEquals("80 is fine", "y".repeat(80), page(remote("y".repeat(80))).destination.label);
    // a Storage Box the setup page made: its name and, smaller, its host; changing it still offers the three S3 choices
    BackupPage box = page(healthy().put("destination", new JSONObject().put("kind", "storagebox").put("host", "u000001.your-storagebox.de"))
      .put("canChangeDestination", true));
    assertEquals("Hetzner Storage Box", box.destination.label);
    assertEquals("u000001.your-storagebox.de", box.destination.value);
    assertEquals("Change where backups go", box.destinationButton);
    assertNull("the form starts at its first choice", BackupDestination.startOf(of(healthy().put("destination",
      new JSONObject().put("kind", "storagebox").put("host", "u000001.your-storagebox.de"))).destination));
    assertEquals("a host that is not one is not shown", "", page(healthy().put("destination",
      new JSONObject().put("kind", "storagebox").put("host", "sftp://u1:pw@box.example"))).destination.value);
    BackupPage none = page(healthy().put("destination", JSONObject.NULL).put("canChangeDestination", true));
    assertEquals("Nowhere yet: backups are off.", none.destination.label);
    assertEquals("Set up backups", none.destinationButton);
    // a kind this app does not know: no row rather than a wrong one (the button stays)
    BackupPage unknown = page(healthy().put("destination", new JSONObject().put("kind", "tape")).put("canChangeDestination", true));
    assertNull(unknown.destination);
    assertEquals("Change where backups go", unknown.destinationButton);
  }

  @Test public void aHostIsShownOnlyAsAHostName () throws Exception {
    BackupPage p = page(at("s3", "hetzner", "https://user:pass@fsn1.example.test/x", "Not A Bucket"));
    assertEquals("Hetzner Object Storage", p.destination.label);
    assertEquals("", p.destination.value);
  }

  @Test public void theDemoSummaryHasTheServersShapeInEveryState () throws Exception {
    for (String v : DemoBackups.VARIANTS) {
      JSONObject b = set(v);
      assertEquals(v, new java.util.ArrayList<String>(), ExtensionShape.problems(b, ExtensionShape.def("backupOverview"), "$"));
      BackupPage p = page(b);
      if (v.equals("old-server")) {
        assertNull(p.destination);
        assertEquals("", p.destinationButton);
      } else if (v.equals("remote")) {
        assertEquals("An SFTP server (backup.example.net)", p.destination.label);
      } else if (v.equals("remote-unnamed")) {
        assertEquals(BackupPage.REMOTE, p.destination.label);
      } else if (v.equals("storagebox")) {
        assertEquals("Hetzner Storage Box", p.destination.label);
        assertEquals("u123456.your-storagebox.de", p.destination.value);
      } else if (v.equals("not-set-up")) {
        assertEquals("Nowhere yet: backups are off.", p.destination.label);
        assertEquals("Set up backups", p.destinationButton);
      } else {
        assertEquals(v, "Hetzner Object Storage, bucket " + DemoBackups.DEMO_BUCKET, p.destination.label);
        assertEquals(v, "Change where backups go", p.destinationButton);
      }
    }
    DemoBackups.INSTANCE.reset();
  }
}

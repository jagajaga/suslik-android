package me.jagajaga.suslik.core;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Unsent work kept when the server ends a sign-in, and given back only to the same account. */
public class HeldWorkTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  private static final String SERVER = "https://a.example";

  private static void write (File dir, String name, String text) throws IOException {
    Files.write(new File(dir, name).toPath(), text.getBytes(StandardCharsets.UTF_8));
  }

  private static String read (File dir, String name) throws IOException {
    return new String(Files.readAllBytes(new File(dir, name).toPath()), StandardCharsets.UTF_8);
  }

  @Test public void theSameAccountGetsItsUnsentWorkBack () throws IOException {
    File dir = tmp.newFolder();
    write(dir, Outbox.FILE_NAME, "ann's message");
    write(dir, Drafts.FILE_NAME, "ann's draft");
    String ann = HeldWork.key(SERVER, "ann");
    assertEquals(2, HeldWork.hold(dir, ann));
    assertFalse(new File(dir, Outbox.FILE_NAME).exists()); // the sign-in screen's start finds nothing to send
    assertEquals(2, HeldWork.restore(dir, ann));
    assertEquals("ann's message", read(dir, Outbox.FILE_NAME));
    assertEquals("ann's draft", read(dir, Drafts.FILE_NAME));
    assertEquals(0, HeldWork.restore(dir, ann)); // once
  }

  @Test public void anotherAccountNeverSeesIt () throws IOException {
    File dir = tmp.newFolder();
    write(dir, Outbox.FILE_NAME, "ann's message");
    HeldWork.hold(dir, HeldWork.key(SERVER, "ann"));
    assertEquals(0, HeldWork.restore(dir, HeldWork.key(SERVER, "bob")));
    assertEquals(0, HeldWork.restore(dir, HeldWork.key("https://b.example", "ann")));
    assertFalse(new File(dir, Outbox.FILE_NAME).exists());
    assertEquals(1, HeldWork.restore(dir, HeldWork.key(SERVER, "ann")));
  }

  @Test public void workOfAnUnknownAccountIsKeptButNeverComesBack () throws IOException {
    File dir = tmp.newFolder();
    write(dir, PendingChanges.FILE_NAME, "a pin");
    assertNull(HeldWork.key(SERVER, ""));
    assertEquals(1, HeldWork.hold(dir, null));
    assertFalse(new File(dir, PendingChanges.FILE_NAME).exists());
    File[] held = new File(dir, HeldWork.DIR).listFiles();
    assertEquals(1, held.length);
    assertTrue(held[0].getName().startsWith("unknown-"));
    assertTrue(new File(held[0], PendingChanges.FILE_NAME).isFile());
    assertEquals(0, HeldWork.restore(dir, null));
  }

  @Test public void theNewSignInsOwnFilesWin () throws IOException {
    File dir = tmp.newFolder();
    String ann = HeldWork.key(SERVER, "ann");
    write(dir, Drafts.FILE_NAME, "old draft");
    write(dir, TextComments.FILE_NAME, "old comments");
    HeldWork.hold(dir, ann);
    write(dir, Drafts.FILE_NAME, "new draft");
    assertEquals(1, HeldWork.restore(dir, ann));
    assertEquals("new draft", read(dir, Drafts.FILE_NAME));
    assertEquals("old comments", read(dir, TextComments.FILE_NAME));
    // What couldn't come back is still kept, not deleted.
    File[] held = new File(dir, HeldWork.DIR).listFiles();
    assertEquals(1, held.length);
    assertTrue(new File(held[0], Drafts.FILE_NAME).isFile());
  }

  @Test public void holdingTwiceKeepsBoth () throws IOException {
    File dir = tmp.newFolder();
    String ann = HeldWork.key(SERVER, "ann");
    write(dir, Outbox.FILE_NAME, "first");
    HeldWork.hold(dir, ann);
    write(dir, Outbox.FILE_NAME, "second");
    HeldWork.hold(dir, ann);
    assertEquals(2, new File(dir, HeldWork.DIR).listFiles().length);
    assertEquals(1, HeldWork.restore(dir, ann));
    assertEquals("first", read(dir, Outbox.FILE_NAME));
  }

  @Test public void nothingToHoldMakesNoFolder () throws IOException {
    File dir = tmp.newFolder();
    assertEquals(0, HeldWork.hold(dir, HeldWork.key(SERVER, "ann")));
    assertFalse(new File(dir, HeldWork.DIR).exists());
  }

  @Test public void keysDependOnServerAndAccountOnly () {
    assertEquals(HeldWork.key(SERVER, "ann"), HeldWork.key(SERVER, "ann"));
    assertNotEquals(HeldWork.key(SERVER, "ann"), HeldWork.key(SERVER, "bob"));
    assertNotEquals(HeldWork.key(SERVER, "ann"), HeldWork.key("https://b.example", "ann"));
    assertFalse(HeldWork.key(SERVER, "ann").contains("ann"));
  }

  @Test public void theSessionKeepsItsAccount () throws IOException {
    File dir = tmp.newFolder();
    SessionStore store = new SessionStore(dir);
    SusModel.Session s = new SusModel.Session(SERVER, "t", "Ann", "Bot");
    store.save(s);
    assertEquals("", store.load().account); // saved before /me was read
    s.account = "ann";
    store.save(s);
    assertEquals("ann", store.load().account);
  }
}

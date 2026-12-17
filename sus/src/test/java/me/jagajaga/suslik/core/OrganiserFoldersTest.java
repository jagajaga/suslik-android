/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.json.JSONObject;
import org.junit.Test;

/** The organiser's preview when it would change his folders too: what the pill, the review and Undo say, what is sent. */
// feature: chats.organiser
public class OrganiserFoldersTest {
  private static final String FOLDERS = "{\"before\":10,\"after\":3,\"moved\":12,\"closed\":2,\"text\":\"10 folders become 3\",\"detail\":\"Each chat goes in one folder.\",\"rows\":["
    + "{\"id\":4,\"title\":\"Travel\",\"emoji\":\"🧳\",\"chats\":24,\"yours\":false,\"was\":\"Trips\",\"from\":[{\"title\":\"Golvik\",\"emoji\":\"\"},{\"title\":\"Hotels\",\"emoji\":\"🏨\"}]},"
    + "{\"id\":5,\"title\":\"Cabin\",\"emoji\":\"\",\"chats\":1,\"yours\":true,\"was\":\"\",\"from\":[]},"
    + "{\"id\":6,\"title\":\"\"}]}";
  private static final String ITEMS = "[{\"chatId\":11,\"title\":\"Old trip\",\"reason\":\"Trip is over\"},{\"chatId\":12,\"title\":\"Tax\",\"reason\":\"Filed\"}]";

  private static SusOrganiser.View view (String items, String folders) {
    return SusOrganiser.parse("{\"enabled\":true,\"approved\":true,\"preview\":{\"count\":0,\"title\":\"Tidy your folders?\",\"text\":\"Suslik can tidy your folders: 10 folders become 3\",\"items\":"
      + items + ",\"folders\":" + folders + "},\"note\":null,\"reasons\":{},\"keepVisible\":[]}");
  }

  @Test
  public void aPreviewOfOnlyFoldersIsOffered () {
    SusOrganiser.Preview p = view("[]", FOLDERS).offer();
    assertNotNull(p);
    assertEquals("a folder without a name is dropped", 2, p.folders.rows.size());
    assertEquals("🧳 Travel", p.folders.rows.get(0).name());
    assertEquals("24 chats · was Trips · with Golvik, Hotels", p.folders.rows.get(0).line());
    assertEquals("Cabin", p.folders.rows.get(1).name());
    assertEquals("1 chat · yours, stays as it is", p.folders.rows.get(1).line());
    assertEquals(Arrays.asList("Suslik can tidy your folders: 10 folders become 3", "Tidy 10 folders into 3", "Tidy your folders"), SusOrganiser.previewLabels(p));
    assertNull("nothing in it: not offered", view("[]", "null").offer());
    assertNull("no folders named: no folder part", view("[]", "{\"before\":2,\"after\":1,\"rows\":[]}").offer());
  }

  /** "Not now" on the chats alone does not hide a folder part that comes later. */
  @Test
  public void theHiddenPillComesBackWhenTheFoldersChange () {
    String without = SusOrganiser.previewKey(view(ITEMS, "null").offer());
    assertEquals("as before for a server without folders", "11,12,", without);
    assertNotEquals(without, SusOrganiser.previewKey(view(ITEMS, FOLDERS).offer()));
  }

  @Test
  public void theButtonAndTitleSayBoth () {
    SusOrganiser.Preview p = view(ITEMS, FOLDERS).offer(), only = view("[]", FOLDERS).offer();
    assertEquals("Archive 2 and tidy folders", SusOrganiser.archiveButton(2, true));
    assertEquals("Archive 2", SusOrganiser.archiveButton(2, false));
    assertEquals("Tidy folders", SusOrganiser.archiveButton(0, true));
    assertEquals("Archive 1 chat?", SusOrganiser.reviewTitle(p, 1, true));
    assertEquals("every chat kept: only the folders", "Tidy your folders?", SusOrganiser.reviewTitle(p, 0, true));
    assertEquals("Archive 0 chats?", SusOrganiser.reviewTitle(p, 0, false));
    assertEquals("Tidy your folders?", SusOrganiser.reviewTitle(only, 0, true));
    assertEquals("Tidy your folders?", SusOrganiser.reviewTitle(only, 0, false));
  }

  /** Folders are named only when the preview showed them: on, off, or not a word. */
  @Test
  public void approveSaysFoldersOnlyWhenShown () {
    assertFalse(new JSONObject(SusOrganiser.approveBody(Collections.emptyList(), null)).has("folders"));
    assertTrue(new JSONObject(SusOrganiser.approveBody(Collections.emptyList(), true)).getBoolean("folders"));
    JSONObject off = new JSONObject(SusOrganiser.approveBody(Collections.singletonList(12L), false));
    assertFalse(off.getBoolean("folders"));
    assertEquals(12, off.getJSONArray("exclude").getLong(0));
    assertNull("no \"Archiving 0 chats…\"", SusOrganiser.approving(view("[]", FOLDERS), 0).archiving);
  }

  @Test
  public void undoSaysWhatComesBack () {
    assertEquals(Arrays.asList("Archived 5 chats, tidied folders · Undo", "Archived 5, tidied folders · Undo"), SusOrganiser.undoLabels(5, true));
    assertEquals(Collections.singletonList("Folders tidied · Undo"), SusOrganiser.undoLabels(0, true));
    assertEquals(SusOrganiser.undoLabels(5), SusOrganiser.undoLabels(5, false));
    assertEquals("5 chats are back", SusOrganiser.backText(5, false));
    assertEquals("1 chat and your folders are back", SusOrganiser.backText(1, true));
    assertEquals("Your folders are back as they were", SusOrganiser.backText(0, true));
    SusOrganiser.Note filed = new SusOrganiser.Note(3, 0, 2, "Filed A, B in Travel", "filed");
    assertEquals(Arrays.asList("Filed A, B in Travel · Undo", "Filed 2 chats · Undo"), SusOrganiser.noteLabels(filed));
    assertEquals("2 chats are out of their folders", SusOrganiser.backText(filed));
    SusOrganiser.Note tidied = new SusOrganiser.Note(3, 0, 0, "10 folders are now 3", "folders");
    assertEquals(Arrays.asList("10 folders are now 3 · Undo", "Folders tidied · Undo"), SusOrganiser.noteLabels(tidied));
    assertEquals("Your folders are back as they were", SusOrganiser.backText(tidied));
  }
}

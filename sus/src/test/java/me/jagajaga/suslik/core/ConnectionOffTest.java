package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * A source whose connection is off never reads "Up to date" (Meetings while its connection is off): it says plainly
 * that it is not connected, on its row, its page's header and its why part, and is the server's state again once the
 * connection is back.
 */
public class ConnectionOffTest {
  private static MemorySources.Source meetings (String feed) throws Exception {
    return MemorySources.parseSource("{\"id\":\"meetings\",\"label\":\"Meetings\",\"connection\":{\"id\":\"meetings\",\"title\":\"Meeting notes\"},"
      + "\"state\":{\"on\":true,\"feed\":\"" + feed + "\",\"count\":321,\"unit\":\"meeting\"}}");
  }

  @Test public void aSourceWithItsConnectionOffIsNeverUpToDate () throws Exception {
    for (String feed : new String[] {"current", "waiting"}) {
      MemorySources.Source s = meetings(feed);
      MemorySources.markConnection(s, true);
      String row = MemoryPage.connectorValue(s.state, null);
      assertFalse(row, row.contains("Up to date"));
      assertEquals("Not connected · 321 meetings in memory", MemorySources.stateLine(s.state));
      assertEquals("Not connected · 321 meetings in memory", row);
      assertTrue(MemorySources.whyShown(s));
      assertEquals("Meeting notes is not connected, so nothing new goes into memory. Connect it again in Settings ▸ Connections.", s.state.why);
    }
  }

  @Test public void itIsTheServersStateAgainOnceConnected () throws Exception {
    MemorySources.Source s = meetings("current");
    MemorySources.markConnection(s, true);
    MemorySources.markConnection(s, true);
    MemorySources.markConnection(s, false);
    assertEquals("current", s.state.feed);
    assertEquals("Up to date · 321 meetings in memory", MemorySources.stateLine(s.state));
  }

  @Test public void itsOwnWordsStandWhenTheyAreNotAClaimOfBeingCurrent () throws Exception {
    for (String feed : new String[] {"behind", "failed", "running", "upload", "on_save", "direct"}) {
      MemorySources.Source s = meetings(feed);
      MemorySources.markConnection(s, true);
      assertEquals(feed, s.state.feed);
    }
    MemorySources.Source paused = MemorySources.parseSource("{\"id\":\"meetings\",\"connection\":{\"id\":\"meetings\",\"title\":\"Meeting notes\"},"
      + "\"state\":{\"on\":false,\"feed\":\"off\",\"count\":321,\"unit\":\"meeting\"}}");
    MemorySources.markConnection(paused, true);
    assertEquals("off", paused.state.feed);
  }
}

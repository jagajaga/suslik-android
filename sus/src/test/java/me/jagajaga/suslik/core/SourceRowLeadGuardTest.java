package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Every row in Memory ▸ Sources leads with its state, the same words as the source's page: a history source, a
 * connector, and a source the import counts without an opt-in (Gmail: "Importing · 400 of 1,000 mail threads", never
 * a bare "400 of 1,000"). Checked over the demo and every feed the server can send.
 */
public class SourceRowLeadGuardTest {
  private static final long NOW = 1796495160L;
  static final String[] FEEDS = {"off", "waiting", "running", "current", "behind", "failed", "upload", "on_save", "direct", MemorySources.NOT_CONNECTED};

  /** The words a row may lead with: a state's word, or what the import is doing. */
  static List<String> leads () {
    List<String> out = new ArrayList<>(Arrays.asList("Importing ·", "Paused ·", "Off:", "Done ·", "No history found"));
    // (a state's word leads the rest)
    for (String f : FEEDS) out.add(MemorySources.feedWord(f));
    return out;
  }

  static boolean leads (String line) {
    for (String w : leads()) if (line.startsWith(w)) return true;
    return false;
  }

  @Test public void everySourceRowLeadsWithItsState () throws Exception {
    List<String> bare = new ArrayList<>();
    DemoMemorySources.reset();
    MemorySources.All all = MemorySources.parseAll((String) DemoMemorySources.answer("GET", MemorySources.PATH, null));
    MemoryImport m = MemoryImport.parse(DemoMemoryImport.json("importing", NOW, ZoneId.of("UTC")));
    for (MemoryImport.Source s : m.sources) {
      MemorySources.Source src = all.get(s.id);
      String row = MemoryPage.progressValue(s, src == null ? null : src.state);
      if (!leads(row)) bare.add(s.id + ": " + row);
      String old = MemoryPage.progressValue(s, null);
      if (!leads(old)) bare.add(s.id + " (older server): " + old);
    }
    for (MemorySources.Source s : all.sources) {
      String row = MemoryPage.connectorValue(s.state, null);
      if (!leads(row)) bare.add(s.id + ": " + row);
    }
    for (String f : FEEDS) {
      MemorySources.State st = new MemorySources.State();
      st.feed = f;
      st.on = "off".equals(f) ? Boolean.FALSE : "direct".equals(f) || "on_save".equals(f) || "upload".equals(f) ? null : Boolean.TRUE;
      st.count = 12;
      st.unit = "thread";
      String row = MemoryPage.connectorValue(st, null);
      if (!leads(row)) bare.add(f + ": " + row);
    }
    assertTrue("a source row that does not lead with its state: " + bare, bare.isEmpty());
  }

  /**
   * One fact, one reading: for every source on both, Memory ▸ Sources and Data health (its header line) say the same
   * state word and the same count in memory, over the demo (whose import counts are its memory counts).
   */
  @Test public void sourcesAndDataHealthAgree () throws Exception {
    DemoMemorySources.reset();
    MemorySources.All all = MemorySources.parseAll((String) DemoMemorySources.answer("GET", MemorySources.PATH, null));
    MemoryImport m = MemoryImport.parse(DemoMemoryImport.json("importing", NOW, ZoneId.of("UTC")));
    List<String> differ = new ArrayList<>();
    for (MemorySources.Source s : all.sources) {
      MemoryImport.Source progress = null;
      for (MemoryImport.Source p : m.sources) if (p.id.equals(s.id)) progress = p;
      String health = MemorySources.stateLine(s.state), row = MemoryPage.progressValue(progress == null ? new MemoryImport.Source(s.id, 0, 0) : progress, s.state);
      String word = MemorySources.feedWord(s.state.feed);
      if (!health.startsWith(word) || !(row.startsWith(word) || row.startsWith("Paused") || row.startsWith("Off"))) differ.add(s.id + ": " + health + " / " + row);
      if (s.state.count > 0 && !row.contains(GraphText.num(s.state.count))) differ.add(s.id + " count: " + health + " / " + row);
      if (progress != null && progress.done != s.state.count) differ.add(s.id + " demo import read " + progress.done + ", memory has " + s.state.count);
    }
    assertTrue("Sources and Data health say different things: " + differ, differ.isEmpty());
  }

  /** "Up to date" only when everything available is in: never beside a count below its total, in any demo state. */
  @Test public void upToDateNeverWithABacklog () throws Exception {
    List<String> wrong = new ArrayList<>();
    String was = DemoMemoryImport.state();
    try {
      for (String demo : new String[] {"importing", "paused", "stalled", "done"}) {
        DemoMemoryImport.setState(demo);
        DemoMemorySources.reset();
        MemorySources.All all = MemorySources.parseAll((String) DemoMemorySources.answer("GET", MemorySources.PATH, null));
        MemoryImport m = MemoryImport.parse(DemoMemoryImport.json(demo, NOW, ZoneId.of("UTC")));
        for (MemoryImport.Source p : m.sources) {
          MemorySources.Source s = all.get(p.id);
          if (s == null) continue;
          String row = MemoryPage.progressValue(p, s.state), health = MemorySources.stateLine(s.state);
          boolean backlog = p.total > 0 && s.state.count < p.total;
          if (backlog && (row.startsWith("Up to date") || health.startsWith("Up to date"))) wrong.add(demo + " " + p.id + ": " + row + " / " + health);
        }
      }
      for (String f : FEEDS) {
        MemorySources.State st = new MemorySources.State();
        st.feed = f;
        st.on = Boolean.TRUE;
        st.count = 412;
        st.unit = "day";
        MemoryImport.Source p = MemoryImport.parse("{\"state\":\"importing\",\"sources\":[{\"id\":\"cx-oura\",\"total\":1240,\"done\":412}]}").sources.get(0);
        String row = MemoryPage.progressValue(p, st);
        if (row.startsWith("Up to date")) wrong.add(f + ": " + row);
      }
    } finally {
      DemoMemoryImport.setState(was);
    }
    assertTrue("\"Up to date\" with history still to read in: " + wrong, wrong.isEmpty());
  }

  @Test public void gmailLeadsWithImporting () throws Exception {
    MemoryImport.Source g = MemoryImport.parse("{\"state\":\"importing\",\"sources\":[{\"id\":\"gmail\",\"total\":1000,\"done\":400}]}").sources.get(0);
    MemorySources.State st = new MemorySources.State();
    st.on = true;
    st.feed = "current";
    st.count = 400;
    st.unit = "thread";
    // the state's word and count, the import's total: what Data health says, and how much of all of it
    // a server that says current with history left: never "Up to date"; what is true, importing
    assertEquals("Importing · 400 of 1,000 mail threads in memory", MemoryPage.progressValue(g, st));
    // an older server without the sources list: the import's own words, led by what they mean
    assertEquals("Importing · 400 of 1,000 mail threads", MemoryPage.progressValue(g, null));
    assertTrue(!leads("400 of 1,000 mail threads"));
  }
}

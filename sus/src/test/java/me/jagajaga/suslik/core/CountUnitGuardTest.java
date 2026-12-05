package me.jagajaga.suslik.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A count never renders without what it counts: every part (" · ") of a memory row, a source's line or an import
 * row that has a number says after it what the number is ("400 of 1,000 mail threads", never "400 of 1,000"). Checked
 * over the demo's answers and every unit the server can send. Money, percentages and times are not counts.
 */
public class CountUnitGuardTest {
  private static final long NOW = 1796495160L;
  /** A number at the end of a part, or "N of M" at its end: a count with no word for what it counts. */
  private static final Pattern BARE = Pattern.compile("\\d[\\d,]*\\s*$|\\bof \\d[\\d,]*\\s*$");

  static List<String> bare (String line) {
    List<String> out = new ArrayList<>();
    if (line == null) return out;
    for (String part : line.split(" · |\n")) {
      String p = part.trim();
      if (p.matches(".*[$%].*") || p.matches(".*\\d:\\d\\d.*")) continue; // money, a share, a time
      if (BARE.matcher(p).find()) out.add(line);
    }
    return out;
  }

  @Test public void everyCountSaysWhatItCounts () throws Exception {
    List<String> found = new ArrayList<>();
    MemoryImport m = MemoryImport.parse(DemoMemoryImport.json("importing", NOW, ZoneId.of("UTC")));
    for (MemoryImport.Source s : m.sources) found.addAll(bare(MemoryImportText.sourceValue(s)));
    for (String id : new String[] {"telegram", "whatsapp", "gmail", "meetings", "cx-oura", "maps"}) {
      MemoryImport.Source s = MemoryImport.parse("{\"state\":\"importing\",\"sources\":[{\"id\":\"" + id + "\",\"total\":1000,\"done\":400}]}").sources.get(0);
      found.addAll(bare(MemoryImportText.sourceValue(s)));
    }
    DemoMemorySources.reset();
    MemorySources.All all = MemorySources.parseAll((String) DemoMemorySources.answer("GET", MemorySources.PATH, null));
    for (MemorySources.Source s : all.sources) {
      found.addAll(bare(MemorySources.stateLine(s.state)));
      found.addAll(bare(MemoryPage.connectorValue(s.state, null)));
    }
    for (String unit : new String[] {"conversation", "thread", "meeting", "day", "note", "item", "episode", "sideways"}) {
      found.addAll(bare(MemorySources.units(1234, unit)));
    }
    assertTrue("a count without what it counts: " + found, found.isEmpty());
  }

  @Test public void theScanSeesABareCount () {
    assertFalse(bare("400 of 1,000").isEmpty());
    assertFalse(bare("Done · 5,000").isEmpty());
    assertTrue(bare("400 of 1,000 mail threads").isEmpty());
    assertTrue(bare("$1.24 of $5 · 37%").isEmpty());
  }
}

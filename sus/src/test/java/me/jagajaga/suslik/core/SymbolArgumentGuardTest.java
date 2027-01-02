package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parameter named {@code symbol} is a code point of the symbol font (Symbols.*), not a picture: a drawable's id there
 * crashed the agents page. Every function and class that takes one is found by that name, and every call of it is read.
 */
public class SymbolArgumentGuardTest {
  private static final Pattern DECLARED = Pattern.compile("(?:\\bfun|\\bclass)\\s+(\\w+)[^(\\n{]*\\(");

  /** What is inside the brackets that open at [open], split at its own commas. */
  static List<String> arguments (String code, int open) {
    List<String> out = new ArrayList<>();
    int depth = 0, from = open + 1;
    boolean text = false;
    for (int i = open; i < code.length(); i++) {
      char c = code.charAt(i);
      if (c == '"' && code.charAt(i - 1) != '\\') text = !text;
      if (text) continue;
      if (c == '(' || c == '{' || c == '[') depth++;
      else if (c == ')' || c == '}' || c == ']') {
        if (--depth == 0) {
          out.add(code.substring(from, i).trim());
          return out;
        }
      } else if (c == ',' && depth == 1) {
        out.add(code.substring(from, i).trim());
        from = i + 1;
      }
    }
    return out;
  }

  /** Name to the place of its [symbol]. */
  static Map<String, Integer> takers (Iterable<String> codes) {
    Map<String, Integer> out = new LinkedHashMap<>();
    for (String code : codes) {
      Matcher m = DECLARED.matcher(code);
      while (m.find()) {
        List<String> parameters = arguments(code, m.end() - 1);
        for (int i = 0; i < parameters.size(); i++) {
          if (parameters.get(i).matches("(?s).*\\bsymbol: Int\\b.*") && !parameters.get(i).contains("(")) out.put(m.group(1), i);
        }
      }
    }
    return out;
  }

  /** [argument] without what its own calls and blocks are given: `add(ListItem(R.drawable.x))` gives add no picture. */
  static String own (String argument) {
    StringBuilder out = new StringBuilder();
    int depth = 0;
    for (char c : argument.toCharArray()) {
      if (c == ')' || c == '}') depth--;
      else if (c == '(' || c == '{') depth++;
      else if (depth == 0) out.append(c);
    }
    return out.toString();
  }

  static List<String> mistakes (String code, Map<String, Integer> takers) {
    List<String> out = new ArrayList<>();
    for (Map.Entry<String, Integer> taker : takers.entrySet()) {
      if (!code.contains(taker.getKey() + "(")) continue;
      Matcher m = Pattern.compile("(?<!fun )(?<!class )\\b" + taker.getKey() + "\\(").matcher(code);
      while (m.find()) {
        List<String> given = arguments(code, m.end() - 1);
        String symbol = taker.getValue() < given.size() ? given.get(taker.getValue()) : "";
        for (String g : given) if (g.matches("(?s)symbol\\s*=[^=].*")) symbol = g;
        boolean picture = own(symbol).contains("R.drawable.");
        if (symbol.matches("\\w+")) { // a value named just above
          String above = code.substring(Math.max(0, m.start() - 900), m.start());
          int at = Math.max(above.lastIndexOf("val " + symbol + " ="), above.lastIndexOf("int " + symbol + " ="));
          if (at >= 0) picture = above.substring(at).split("\\n\\s*\\n|;")[0].split("\\n(?=\\s*(?:val|if|return|buttons)\\b)")[0].contains("R.drawable.");
        }
        if (picture) out.add(taker.getKey() + "(… " + symbol + " …)");
      }
    }
    return out;
  }

  @Test
  public void noPictureIsPassedAsASymbol () {
    Map<Path, String> codes = new LinkedHashMap<>();
    for (Path p : TelegramChannelsGuardTest.sources()) codes.put(p, UpstreamPromosGuardTest.code(p));
    Map<String, Integer> takers = takers(codes.values());
    for (String known : new String[] {"drawSymbol", "SymbolDrawable", "ExpressiveWorkButton", "AgentButton", "ExpressiveRoundButton", "FolderChip"}) {
      assertTrue(known + " takes a symbol: " + takers, takers.containsKey(known));
    }
    List<String> found = new ArrayList<>();
    codes.forEach((p, code) -> mistakes(code, takers).forEach(x -> found.add(p.getFileName() + ": " + x)));
    assertEquals("use Symbols.*", new ArrayList<String>(), found);
  }

  /** The guard sees the mistake that crashed, by place, by name and through a value. */
  @Test
  public void theMistakeIsSeen () {
    Map<String, Integer> takers = takers(java.util.Collections.singletonList("data class AgentButton(val label: String, val symbol: Int = 0, val fire: () -> Unit)"));
    assertEquals(1, mistakes("add(AgentButton(field.str(\"label\"), R.drawable.baseline_launch_24) { open(url) })", takers).size());
    assertEquals(1, mistakes("AgentButton(\"a\", symbol = R.drawable.x) {}", takers).size());
    assertEquals(1, mistakes("val icon = R.drawable.x\nAgentButton(\"a\", icon) {}", takers).size());
    assertEquals(0, mistakes("val icon = Symbols.X\nAgentButton(\"a, b\", icon) { show(R.drawable.y) }", takers).size());
  }

  /** And whatever still comes through draws nothing instead of throwing. */
  @Test
  public void drawingASymbolNeverThrows () {
    String draw = UpstreamPromosGuardTest.body(UpstreamPromosGuardTest.code(TelegramChannelsGuardTest.APP.resolve("me/jagajaga/suslik/ui/glass/Expressive.kt")), "fun drawSymbol(");
    assertTrue(draw.trim().startsWith("if (symbol !in 0xE000..0xF8FF) return"));
    Matcher m = Pattern.compile("const val \\w+ = (0x[0-9A-F]+)").matcher(UpstreamPromosGuardTest.code(TelegramChannelsGuardTest.APP.resolve("me/jagajaga/suslik/ui/glass/Symbols.kt")));
    int n = 0;
    while (m.find()) {
      int symbol = Integer.decode(m.group(1));
      assertTrue(m.group(), symbol >= 0xE000 && symbol <= 0xF8FF);
      n++;
    }
    assertTrue(n > 50);
  }
}

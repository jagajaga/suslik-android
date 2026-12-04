package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * A card the gateway closed ("✓ Sent", "✕ Replaced by a newer card"; jagajaga/suslik#27) is a quiet line, never something
 * that looks pressable: it was once a full-width filled button in the primary colour, the same as a live Send. Read from
 * the sources (run from sus/, as CI does):
 *
 * <ul>
 * <li>SusCardBlock draws every frozen card, whatever its kind and whether answered or closed, with the same two rows:
 *     the title and ResultRow; it has no row of its own for a closed card;</li>
 * <li>ResultRow has no tap targets, no tap handler and no pressed colour: nothing to press, no ripple;</li>
 * <li>CardMarkup builds no keyboard button for a closed card (CardTest checks the markup itself).</li>
 * </ul>
 */
public class ClosedCardRowGuardTest {
  private static final String BLOCK = "../app/src/main/java/me/jagajaga/suslik/ui/cards/SusCardBlock.kt";
  private static final String MARKUP = "src/main/java/me/jagajaga/suslik/core/CardMarkup.java";

  private static String read (String path) throws IOException {
    return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
  }

  /** The source of `inner class <name>` up to the next `private inner class` or the end. */
  static String innerClass (String src, String name) {
    int at = src.indexOf("inner class " + name + "(");
    assertTrue("no class " + name, at >= 0);
    int next = src.indexOf("private inner class ", at + 1);
    return src.substring(at, next < 0 ? src.length() : next);
  }

  /** The frozen branch of layout(): from `if (d.frozen())` to its `return`. */
  static String frozenBranch (String src) {
    int at = src.indexOf("if (d.frozen()) {");
    assertTrue("no frozen branch in layout()", at >= 0);
    return src.substring(at, src.indexOf("return", at));
  }

  @Test
  public void theClosedLineIsTheAnsweredLineAndCannotBePressed () throws IOException {
    String block = read(BLOCK);
    String frozen = frozenBranch(block);
    assertTrue("every frozen card: its title and ResultRow", frozen.contains("add(HeaderRow(card, w, links = false))") && frozen.contains("add(ResultRow(card, w))"));
    assertFalse("one row for answered and closed alike: no branch on the state", frozen.contains("closed") || frozen.contains("state") || frozen.contains("kind"));
    assertFalse("no row of its own for a closed card", block.contains("ClosedRow") || block.contains("CardMarkup.closed"));
    String row = innerClass(block, "ResultRow");
    for (String pressable : new String[] {"targets.add", "override fun tap", "pressColor", "pressedIs", "Ripple", "ripple"}) {
      assertFalse("ResultRow must not be pressable: " + pressable, row.contains(pressable));
    }
    String markup = read(MARKUP);
    String closedPath = markup.substring(markup.indexOf("if (closed(card))"), markup.indexOf("List<TdApi.InlineKeyboardButton> buttons"));
    assertEquals("a closed card goes to the glass card, no button of its own", "if (closed(card)) return cardMarkup(card);", closedPath.trim());
  }

  @Test
  public void theCheckCanFail () {
    String pressable = "private inner class ResultRow(val card: Card, w: Int) : Row(8) {\n init { targets.add(RectF()) }\n}\nprivate inner class X(";
    assertTrue(innerClass(pressable, "ResultRow").contains("targets.add"));
    String branched = "if (d.frozen()) {\n if (card.state == \"done\") add(ClosedRow(card, w)) else add(ResultRow(card, w))\n return\n}";
    assertTrue(frozenBranch(branched).contains("state"));
  }
}

package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ExportNameTest {
  @Test
  public void safeNames () {
    String n = ExportName.of("Plans: trip / Varmond?", 1_700_000_000, "md");
    assertTrue(n, n.startsWith("Plans trip Varmond 2023-11-"));
    assertTrue(n.endsWith(".md"));
    assertEquals("Message", ExportName.of("", 0, "png").split(" ")[0]);
    assertEquals("Message", ExportName.of("..", 0, "png").split(" ")[0]);
    assertTrue(ExportName.of("x".repeat(200), 0, "png").length() < 90);
  }
}

package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class MoreTextTest {
  @Test public void greetsByTheHour () {
    assertEquals("Good night", MoreText.greeting(4));
    assertEquals("Good morning", MoreText.greeting(5));
    assertEquals("Good morning", MoreText.greeting(11));
    assertEquals("Good afternoon", MoreText.greeting(12));
    assertEquals("Good evening", MoreText.greeting(18));
    assertEquals("Good night", MoreText.greeting(23));
  }

  @Test public void countsInWords () {
    assertEquals("1 person", MoreText.count(1, "person", "people"));
    assertEquals("14 people", MoreText.count(14, "person", "people"));
    assertNull(MoreText.count(0, "person", "people"));
    assertNull(MoreText.count(null, "person", "people"));
  }

  @Test public void lengthsReadAsSaid () {
    assertEquals("45 min", MoreText.length(2700.0));
    assertEquals("1 h", MoreText.length(3600.0));
    assertEquals("1 h 20 min", MoreText.length(4800.0));
    assertEquals("1 h", MoreText.length(3599.0));
    assertNull(MoreText.length(10.0));
    assertNull(MoreText.length(null));
  }

  @Test public void metReadsAsASentence () {
    assertEquals("Met yesterday", MoreText.met("Yesterday"));
    assertEquals("Met 3 Dec", MoreText.met("3 Dec"));
    assertEquals("", MoreText.met(""));
  }
}

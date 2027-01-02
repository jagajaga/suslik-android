/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** The icons of drawings in the app's own set (app, ui/ViewSymbols): each name is Lucide's and each symbol is in a font. */
public class ViewSymbolsTest {
  @Test
  public void everySymbolIsInAFontAndEveryNameIsAnIcon () throws Exception {
    Path main = ClearCacheWordsGuardTest.MAIN;
    String[] kinds = {"Outlined", "Filled"};
    Map<String, Set<Integer>> fonts = new HashMap<>();
    for (String kind : kinds) {
      Set<Integer> codes = codes(main.resolve("assets/fonts/Symbols-Views-" + kind + ".ttf"));
      codes.addAll(codes(main.resolve("assets/fonts/Symbols-" + kind + ".ttf")));
      fonts.put(kind, codes);
    }
    String source = new String(Files.readAllBytes(main.resolve("java/me/jagajaga/suslik/ui/ViewSymbols.kt")), StandardCharsets.UTF_8);
    Map<String, String> seen = new HashMap<>();
    for (String line : source.split("\"\"\"")[1].split("\n")) {
      String[] words = line.trim().split(" ");
      if (words.length < 3) continue;
      int code = Integer.parseInt(words[0], 16);
      for (String kind : kinds) assertTrue(words[1] + " is in no " + kind + " font", fonts.get(kind).contains(code));
      for (int k = 2; k < words.length; k++) {
        assertNotNull("no Lucide icon " + words[k], Lucide.icon(words[k]));
        assertNull(words[k] + " is listed twice", seen.put(words[k], words[1]));
      }
    }
    assertTrue("only " + seen.size() + " names", seen.size() > 500);
  }

  /** The characters a TrueType font has: its cmap's segments, short (format 4) and long (format 12). */
  private static Set<Integer> codes (Path font) throws Exception {
    ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(font));
    Set<Integer> out = new HashSet<>();
    for (int t = 0; t < b.getShort(4); t++) {
      if (b.getInt(12 + t * 16) != 0x636d6170) continue; // cmap
      int cmap = b.getInt(12 + t * 16 + 8);
      for (int k = 0; k < b.getShort(cmap + 2); k++) {
        int at = cmap + b.getInt(cmap + 4 + k * 8 + 4);
        if (b.getShort(at) == 12) {
          for (int g = 0; g < b.getInt(at + 12); g++) {
            for (int c = b.getInt(at + 16 + g * 12); c <= b.getInt(at + 20 + g * 12); c++) out.add(c);
          }
        }
        if (b.getShort(at) != 4) continue;
        int twice = b.getShort(at + 6) & 0xffff;
        for (int s = 0; s < twice; s += 2) {
          int end = b.getShort(at + 14 + s) & 0xffff, start = b.getShort(at + 16 + twice + s) & 0xffff;
          for (int c = start; c <= end && c != 0xffff; c++) out.add(c);
        }
      }
    }
    return out;
  }
}

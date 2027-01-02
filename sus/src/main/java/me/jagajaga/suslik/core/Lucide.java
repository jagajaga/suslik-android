/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * The Lucide icons (docs/THIRDPARTY.md) a {@link Drawing} names: {@code /lucide.json}, one object of names and the shapes
 * inside a 24 by 24 picture. An icon is found in the text and read when it is first asked for: reading all 2500 would
 * take longer than any drawing.
 */
public final class Lucide {
  private Lucide () { }

  private static String all;
  private static final Map<String, Svg> read = new HashMap<>();
  private static final Svg NONE = Svg.icon("");

  /** Null for a name that is not there. */
  static Svg icon (String name) {
    if (name == null || name.isEmpty() || name.length() > 64) return null;
    String n = name.trim().toLowerCase(java.util.Locale.ROOT);
    for (int i = 0; i < n.length(); i++) {
      char c = n.charAt(i);
      if (!(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-')) return null;
    }
    synchronized (read) {
      Svg s = read.get(n);
      if (s == null) {
        String inside = find(n);
        s = inside == null ? NONE : Svg.icon(inside);
        if (read.size() > 1000) read.clear();
        read.put(n, s);
      }
      return s == NONE ? null : s;
    }
  }

  /** Reads the file, so that the first icon does not wait for it. */
  public static void warm () {
    synchronized (read) {
      text();
    }
  }

  private static String text () {
    if (all == null) {
      try (InputStream in = Lucide.class.getResourceAsStream("/lucide.json")) {
        if (in == null) return all = "";
        ByteArrayOutputStream out = new ByteArrayOutputStream(600 * 1024);
        byte[] b = new byte[16 * 1024];
        for (int k; (k = in.read(b)) > 0; ) out.write(b, 0, k);
        all = new String(out.toByteArray(), StandardCharsets.ISO_8859_1); // plain ASCII: half the memory
      } catch (IOException e) {
        all = "";
      }
    }
    return all;
  }

  /** The string after {@code "name":}. A name in quotes cannot be inside a value: there the quotes are escaped. */
  private static String find (String name) {
    String t = text();
    int at = t.indexOf("\"" + name + "\":");
    if (at < 0) return null;
    int i = t.indexOf('"', at + name.length() + 3) + 1;
    StringBuilder b = new StringBuilder();
    while (i > 0 && i < t.length() && t.charAt(i) != '"') {
      char c = t.charAt(i++);
      if (c == '\\' && i < t.length()) c = t.charAt(i++);
      b.append(c);
    }
    return b.toString();
  }
}

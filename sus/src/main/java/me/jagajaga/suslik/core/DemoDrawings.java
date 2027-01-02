/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * Answers with drawings in the offline demo (smoke page "drawings"): one chat for each of resources/demo/drawings, kept as
 * the bot wrote them, one with the ordinary Markdown an answer has beside them, and one that is being written. The site
 * icons of their sources are made up here.
 */
final class DemoDrawings {
  private DemoDrawings () { }

  static final String LIVE_CHAT = "Being written";
  /** Everything an answer has beside drawings: tables, code, details, lists, check boxes. */
  private static final String RICH_CHAT = "A weekend by the lake";

  /** Resource, chat, question. */
  private static final String[][] CHATS = {
    {"borscht", "Borscht for four", "Как сварить борщ на четверых?"},
    {"chord", "Major and minor", "Чем мажор отличается от минора?"},
    {"kant", "Kant in short", "Explain the categorical imperative"},
    {"moon", "One side of the Moon", "Почему мы видим только одну сторону Луны?"},
    {"phen", "How it works", "Как это действует?"},
    {"sort", "Quicksort", "How does quicksort work?"},
    {"hike", "A day in the hills", "What do we need for Saturday?"}, // every kind of box: tiles, tints, solid fills, a link
  };

  private static final String SOURCES = "# Ferry or train\n\nThe ferry is **cheaper**, the train is faster. Both leave daily. [Coast Ferries](https://ferries.example.com/timetable)\n\n"
    + "## What it costs\n\n| Way | Price | Time |\n|---|---|---|\n| Ferry | $24 | 3 h 10 |\n| Train | $61 | 1 h 25 |\n\n"
    + "### With a bicycle\n\nThe train wants a booking for it, see [the rules](https://rail.example.com/bicycles) before you go. The ferry takes it as it is. "
    + "[Coast Ferries](https://ferries.example.com/bicycles) [Every rule about bicycles on trains](https://rail.example.com/bicycles) [City blog](https://blog.example.org/ferry)\n\n---\n\n"
    + "- Book the train two days ahead. [Northern Rail](https://rail.example.com/booking)\n- The ferry sells tickets on board: run `ferry --next` for the next one.\n\nShall I book one?";

  static void seed (FakeBackend fb, long now) {
    long at = now - 60L * 86400;
    for (String[] c : CHATS) avatar(fb.addChat(c[1], at -= 3600, c[2], text(c[0])));
    avatar(fb.addChat("Ferry or train", at -= 3600, "Ferry or train to the coast?", SOURCES));
    avatar(fb.addChat(LIVE_CHAT, at - 3600, "Write it while I watch", "I will."));
    avatar(fb.addChat(RICH_CHAT, at - 7200, "Что по поездке?", text("rich"))); // last, so the others keep their ids
  }

  private static void avatar (SusModel.ChatInfo chat) {
    chat.avatarEmoji = "✏️";
    chat.avatarCategory = "research";
  }

  static String chatOf (String name) {
    for (String[] c : CHATS) if (c[0].equals(name)) return c[1];
    return name.equals("sources") ? "Ferry or train" : name.equals("rich") ? RICH_CHAT : LIVE_CHAT;
  }

  static String text (String name) {
    if (name.equals("sources")) return SOURCES;
    try (InputStream in = DemoDrawings.class.getResourceAsStream("/demo/drawings/" + name + ".md")) {
      if (in == null) throw new IllegalArgumentException("no drawing " + name);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
      return new String(out.toByteArray(), StandardCharsets.UTF_8).trim();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  // ---------------------------------------------------------------------------------------------
  // GET /api/v1/site-icon

  private static final String ICON = "/api/v1/site-icon?host=";

  /** The PNG of a made-up site, null when {@code path} is another route. Hosts in {@code .org} have none. */
  static Object icon (String path) {
    if (!path.startsWith(ICON)) return null;
    String host = path.substring(ICON.length());
    if (host.endsWith(".org")) return new SusException(404, "No icon");
    int side = 32;
    int ink = host.startsWith("rail") ? 0xffc8102e : 0xff0a66c2;
    byte[] raw = new byte[(side * 4 + 1) * side];
    for (int y = 0; y < side; y++) {
      for (int x = 0; x < side; x++) {
        double dx = x - 15.5, dy = y - 15.5, r = Math.sqrt(dx * dx + dy * dy);
        boolean on = host.startsWith("rail") ? Math.abs(dx) < 13 && (Math.abs(dy - 7) < 3 || Math.abs(dy + 7) < 3) : r < 14 && (r > 9 || Math.abs(dy) < 3);
        int i = y * (side * 4 + 1) + 1 + x * 4;
        raw[i] = (byte) (ink >> 16);
        raw[i + 1] = (byte) (ink >> 8);
        raw[i + 2] = (byte) ink;
        raw[i + 3] = (byte) (on ? 255 : 0);
      }
    }
    Deflater d = new Deflater();
    d.setInput(raw);
    d.finish();
    byte[] packed = new byte[raw.length + 64];
    int n = d.deflate(packed);
    d.end();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] magic = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
    out.write(magic, 0, magic.length);
    chunk(out, "IHDR", new byte[] {0, 0, 0, (byte) side, 0, 0, 0, (byte) side, 8, 6, 0, 0, 0}, 13);
    chunk(out, "IDAT", packed, n);
    chunk(out, "IEND", new byte[0], 0);
    return out.toByteArray();
  }

  private static void chunk (ByteArrayOutputStream out, String type, byte[] data, int length) {
    CRC32 crc = new CRC32();
    byte[] name = type.getBytes(StandardCharsets.US_ASCII);
    crc.update(name, 0, 4);
    crc.update(data, 0, length);
    number(out, length);
    out.write(name, 0, 4);
    out.write(data, 0, length);
    number(out, (int) crc.getValue());
  }

  private static void number (ByteArrayOutputStream out, int v) {
    for (int s = 24; s >= 0; s -= 8) out.write(v >>> s);
  }
}

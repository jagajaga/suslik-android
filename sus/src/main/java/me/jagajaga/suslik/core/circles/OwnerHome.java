/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * The two things no answer is drafted without: the name a friend sees (owner.name) and the home time zone (home.set,
 * docs/CIRCLES.md §7.4). Read from this device's verified log, and written as one Save with only what changes. The
 * zone is always his own choice: the phone's is offered, never taken.
 */
// feature: circles.settings
public final class OwnerHome {
  private OwnerHome () { }

  static final String NAME_OBJ = "release:owner.name", HOME_OBJ = "changes:home";
  /** The weekdays a home has hours for, Monday first (daysign.home_of); null: the usual ones. */
  private static final int WEEK = 7;

  // ------------------------------------------------------------------------------------------ what is signed

  /** The home time zone he signed; null when there is none yet. */
  public static String zone (CircleLog log) {
    String text;
    try {
      text = signed(log);
    } catch (Signing.Refused e) {
      return null;
    }
    return text == null ? null : zoneOf(text);
  }

  /** The newest home as it was signed, null when there is none; refused when its text is not here, since a new one would drop its hours. */
  static String signed (CircleLog log) {
    Chains.Record r = log.state() == null ? null : log.state().latest("changes", "home");
    if (r == null) return null;
    Object sha = r.body().get("sha");
    String text = sha instanceof String ? log.text((String) sha) : null;
    if (text == null) throw new Signing.Refused(Signing.NO_LINE, "the home signed before is not here");
    return text;
  }

  private static JSONObject read (String text) {
    try {
      return text == null ? new JSONObject() : new JSONObject(text);
    } catch (JSONException e) {
      return new JSONObject();      // the day signer takes none of it either
    }
  }

  private static String zoneOf (String text) {
    Object tz = read(text).opt("tz");
    return tz instanceof String && !AskText.line((String) tz).isEmpty() ? (String) tz : null;
  }

  /** The content row's text: the zone, and the hours of [was] as they are (none: the usual ones every day). */
  static String content (String zone, String was) {
    JSONArray days = read(was).optJSONArray("days");
    if (days == null || days.length() != WEEK) {
      days = new JSONArray();
      for (int i = 0; i < WEEK; i++) days.put(JSONObject.NULL);
    }
    return "{\"tz\":\"" + zone + "\",\"days\":" + days + "}";
  }

  /**
   * What a home.set of [text] over [was] changes, as he reads it: "Old zone → new zone", or the zone alone the first
   * time. Null when it does more than that (other hours, another field) or names no zone this phone knows.
   */
  static String shown (String text, String was) {
    String zone = zoneOf(text), old = was == null ? null : zoneOf(was);
    if (zone == null || !known(zone) || !text.equals(content(zone, was))) return null;
    return old == null || old.equals(zone) ? words(zone) : AskText.line(words(old)) + " → " + words(zone);
  }

  private static String words (String zone) {
    return zone.replace('_', ' ');
  }

  // ------------------------------------------------------------------------------------------ what is still missing

  /** No name is signed, nor on its way in [going]. */
  public static boolean needsName (CircleLog log, List<Circles.Write> going) {
    return AskText.line(log.ownerName()).isEmpty() && !signs(going, NAME_OBJ);
  }

  /** No home time zone is signed, nor on its way in [going]. */
  public static boolean needsZone (CircleLog log, List<Circles.Write> going) {
    return zone(log) == null && !signs(going, HOME_OBJ);
  }

  private static boolean signs (List<Circles.Write> going, String obj) {
    for (Circles.Write w : going) if (w.objects().contains(obj)) return true;
    return false;
  }

  // ------------------------------------------------------------------------------------------ the Save

  /** A name as typed, the way a friend reads it: on one line, nothing hidden in it. Empty: nothing to sign. */
  public static String name (CharSequence typed) {
    return typed == null ? "" : AskText.line(typed.toString());
  }

  /**
   * What he filled in, as one envelope: the name (desk-core takes an envelope's op from its first change), then the
   * zone. Null for either leaves it as it is, and so does the value it has; null when nothing changes. [lang] is the
   * phone's: the previews are in it when the front desk has it, else in English.
   */
  public static Save save (CircleLog log, String name, String lang, String zone) {
    List<Map<String, Object>> leaves = new ArrayList<>();
    String n = name(name);
    if (!n.isEmpty() && !n.equals(log.ownerName())) leaves.add(Circles.ownerName(log, n, CircleWords.of(lang).lang));
    Circles.Named home = null;
    String text = null;
    if (zone != null) {
      if (!known(zone)) throw new Signing.Refused(Signing.NO_LINE, "not a time zone this phone knows");
      String was = signed(log);
      if (was == null || !zone.equals(zoneOf(was))) {
        text = content(zone, was);
        Map.Entry<String, Map<String, Object>> c = CircleLog.newContent(text);
        home = new Circles.Named(Circles.change(log, "changes", "home.set", "home", Circles.m("sha", c.getKey())), c.getKey(), c.getValue());
        leaves.add(home.leaf);
      }
    }
    if (leaves.isEmpty()) return null;
    Save s = Save.ownerHome(leaves);
    return home == null ? s : s.text(home, text);
  }

  // ------------------------------------------------------------------------------------------ zones

  private static volatile Set<String> ids;
  private static volatile List<String> zones;

  /** A place's zone this phone knows ("Asia/Tbilisi"); "EST", "GMT+3" and "Etc/GMT-3" name an offset, not a place. */
  public static boolean known (String zone) {
    Set<String> s = ids;
    if (s == null) ids = s = new HashSet<>(Arrays.asList(TimeZone.getAvailableIDs()));
    return zone != null && zone.matches("[A-Za-z][A-Za-z0-9_+-]*(/[A-Za-z0-9_+-]+)+") && !zone.startsWith("Etc/") && !zone.startsWith("SystemV/") && s.contains(zone);
  }

  /** The zones he can pick: the tz database's own list (zone.tab), as far as this phone knows them. */
  public static List<String> zones () {
    List<String> z = zones;
    if (z != null) return z;
    z = new ArrayList<>();
    for (String line : resource("circles/zones.txt").split("\n")) if (known(line)) z.add(line);
    zones = z = Collections.unmodifiableList(z);
    return z;
  }

  private static String resource (String name) {
    try (InputStream in = OwnerHome.class.getClassLoader().getResourceAsStream(name)) {
      if (in == null) throw new IllegalStateException(name + " is not in the build");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
      return new String(out.toByteArray(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /** A zone's city as its id has it ("America/Argentina/Buenos_Aires" → "Buenos Aires"), when nothing words it better. */
  public static String city (String zone) {
    return words(zone.substring(zone.lastIndexOf('/') + 1));
  }

  /** Whether a zone answers to what he typed: its city in his language, or any part of its id. */
  public static boolean matches (String zone, String city, String typed) {
    String q = typed.trim().toLowerCase(Locale.ROOT);
    return city.toLowerCase(Locale.ROOT).contains(q) || words(zone).toLowerCase(Locale.ROOT).contains(q);
  }
}

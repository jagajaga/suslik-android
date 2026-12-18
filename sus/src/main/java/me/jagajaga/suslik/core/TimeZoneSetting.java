/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Pattern;

import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.Response;

/**
 * The owner's time zone as the server keeps it (GET/PUT /api/v1/settings/time-zone), and the phone's own zone the app
 * tells the server on every request ({@link #HEADER}), so after a flight the server knows the new zone without a
 * restart of the app.
 */
public final class TimeZoneSetting {
  public static final String PATH = "/api/v1/settings/time-zone";
  public static final String HEADER = "X-Suslik-Time-Zone";

  /** A region id, "Area/City" (also "Area/Region/City"): never "GMT+01:00", "UTC" or an "Etc/GMT-1" offset. */
  private static final Pattern REGION = Pattern.compile("[A-Z][A-Za-z]+(/[A-Za-z0-9][A-Za-z0-9_+\\-]*)+");
  /** Areas that are offsets or old aliases, not places. */
  private static final List<String> NOT_PLACES = Arrays.asList("Etc/", "SystemV/");

  /** Where the server's zone came from, as the server names it ("source"). */
  public enum Source { MANUAL, DEVICE, CALENDAR, LAST, SERVER, UNKNOWN }

  /** The zone the server uses without an override, and where it came from. */
  public static final class Automatic {
    public final String zone;
    public final Source source;
    /** The device that reported it (source DEVICE), else 0 and null. */
    public final long deviceId;
    public final String deviceName;

    Automatic (String zone, Source source, long deviceId, String deviceName) {
      this.zone = zone;
      this.source = source;
      this.deviceId = deviceId;
      this.deviceName = deviceName;
    }
  }

  /** What the server uses now (zone, source, device), the owner's override (null: automatic) and the automatic zone. */
  public final Automatic current;
  public final String override;
  public final Automatic automatic;

  private TimeZoneSetting (Automatic current, String override, Automatic automatic) {
    this.current = current;
    this.override = override;
    this.automatic = automatic;
  }

  /** The value of {@link #HEADER} for the zone id [id], or null when it is not a region id (the header is left off). */
  public static String headerValue (String id) {
    if (id == null || !REGION.matcher(id).matches()) return null;
    for (String p : NOT_PLACES) if (id.startsWith(p)) return null;
    return id;
  }

  /** The header's value for the phone's zone now (read on every request: a zone changed by a flight counts at once). */
  public static String deviceHeaderValue () {
    return headerValue(TimeZone.getDefault().getID());
  }

  /** Adds {@link #HEADER} to every request to the server's /api/v1/. */
  public static final class Header implements Interceptor {
    @Override
    public Response intercept (Chain chain) throws IOException {
      Request r = chain.request();
      String zone = deviceHeaderValue();
      if (zone == null || !r.url().encodedPath().startsWith("/api/v1/")) return chain.proceed(r);
      return chain.proceed(r.newBuilder().header(HEADER, zone).build());
    }
  }

  public static TimeZoneSetting parse (String json) throws JSONException {
    JSONObject j = new JSONObject(json);
    Automatic current = automatic(j);
    JSONObject a = j.optJSONObject("automatic");
    String override = j.isNull("override") ? null : j.optString("override", null);
    if (override != null && override.isEmpty()) override = null;
    return new TimeZoneSetting(current, override, a != null ? automatic(a) : current);
  }

  private static Automatic automatic (JSONObject j) {
    JSONObject d = j.optJSONObject("device");
    return new Automatic(j.optString("zone", ""), source(j.optString("source", "")),
      d != null ? d.optLong("id") : 0L, d != null ? d.optString("name", "") : null);
  }

  static Source source (String s) {
    switch (s) {
      case "manual": return Source.MANUAL;
      case "device": return Source.DEVICE;
      case "calendar": return Source.CALENDAR;
      case "last": return Source.LAST;
      case "server": return Source.SERVER;
      default: return Source.UNKNOWN;
    }
  }

  /**
   * Where a zone came from, in his words ("from this phone", "set by you"); "" for a source this app does not know
   * (never its raw name). [thisDevice]: this phone's device id on the server, 0 when not known.
   */
  public static String sourceWords (Automatic a, long thisDevice) {
    switch (a.source) {
      case MANUAL: return "set by you";
      case DEVICE:
        if (thisDevice > 0 && a.deviceId == thisDevice) return "from this phone";
        if (a.deviceName != null && !a.deviceName.trim().isEmpty()) return "from " + a.deviceName.trim();
        return "from another device";
      case CALENDAR: return "from your calendar";
      case LAST: return "last known";
      case SERVER: return "server default";
      default: return "";
    }
  }

  /** A zone id as he reads it: "America/Los_Angeles" is "America/Los Angeles". */
  public static String label (String zone) {
    return zone == null ? "" : zone.replace('_', ' ');
  }

  /** The Settings row's value: "Pacific/Auckland · from this phone". */
  public String rowValue (long thisDevice) {
    String words = sourceWords(current, thisDevice);
    return words.isEmpty() ? label(current.zone) : label(current.zone) + " · " + words;
  }

  /** The chooser's first option: "Automatic (Pacific/Auckland, from this phone)". */
  public String automaticOption (long thisDevice) {
    if (automatic.zone.isEmpty()) return "Automatic";
    String words = sourceWords(automatic, thisDevice);
    return "Automatic (" + label(automatic.zone) + (words.isEmpty() ? "" : ", " + words) + ")";
  }

  /** The body of a PUT: a zone, or null to go back to automatic. */
  public static String putBody (String zone) {
    try {
      return new JSONObject().put("override", zone == null ? JSONObject.NULL : zone).toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Old country-named aliases ("US/Pacific", "Canada/Eastern"): the same zones are listed under their region. */
  private static final List<String> OLD_AREAS = Arrays.asList("US/", "Canada/", "Brazil/", "Chile/", "Mexico/");

  /** The zones he can choose: every region id the phone knows but the old country-named aliases, in order. */
  public static List<String> zones () {
    List<String> out = new ArrayList<>();
    for (String id : TimeZone.getAvailableIDs()) {
      boolean old = false;
      for (String a : OLD_AREAS) old |= id.startsWith(a);
      if (!old && headerValue(id) != null) out.add(id);
    }
    java.util.Collections.sort(out);
    return out;
  }

  /** [zones] whose name holds every word of [query] (any case; a space also matches "_"). */
  public static List<String> search (List<String> zones, String query) {
    String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
    if (q.isEmpty()) return zones;
    String[] words = q.split("\\s+");
    List<String> out = new ArrayList<>();
    for (String z : zones) {
      String name = label(z).toLowerCase(Locale.ROOT);
      boolean all = true;
      for (String w : words) all &= name.contains(w);
      if (all) out.add(z);
    }
    return out;
  }
}

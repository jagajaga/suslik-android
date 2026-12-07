/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Where backups go (Settings ▸ Backups ▸ Change where backups go / Set up backups), the same form on Android, Mac and
 * iPhone: a choice of three storages, their fields, the rules the apps check before sending, and the signed change
 * backup.destination {endpoint, bucket, accessKey, secretHash}. The secret key travels beside the signed payload (as
 * connector.approve's token), never inside it. Pure, so the rules and the payload are tested on invented values.
 */
// feature: settings.backups
public final class BackupDestination {
  private BackupDestination () { }

  public static final String OP = "backup.destination";

  /** The three choices of the form, in its order. */
  public enum Choice {
    HETZNER("hetzner", "Hetzner Object Storage"),
    DIGITALOCEAN("digitalocean", "DigitalOcean Spaces"),
    OTHER("other", "Another S3-compatible storage");

    public final String provider, title;

    Choice (String provider, String title) {
      this.provider = provider;
      this.title = title;
    }

    /** A hosted storage: a location picker and a bucket Suslik makes, instead of an endpoint and a bucket field. */
    public boolean hosted () {
      return this != OTHER;
    }
  }

  /** A location of a hosted storage: its code (in the endpoint) and its name. */
  public static final class Place {
    public final String code, name;

    Place (String code, String name) {
      this.code = code;
      this.name = name;
    }

    /** "Falkenstein (fsn1)"; a region with no other name: its code. */
    public String label () {
      return name.isEmpty() ? code : name + " (" + code + ")";
    }
  }

  public static final List<Place> HETZNER_PLACES = Collections.unmodifiableList(Arrays.asList(
    new Place("fsn1", "Falkenstein"), new Place("nbg1", "Nuremberg"), new Place("hel1", "Helsinki")));

  public static final List<Place> DIGITALOCEAN_PLACES;

  static {
    String[] regions = {"nyc3", "sfo2", "sfo3", "ams3", "fra1", "lon1", "tor1", "sgp1", "blr1", "syd1", "atl1", "ric1"};
    Place[] p = new Place[regions.length];
    for (int i = 0; i < regions.length; i++) p[i] = new Place(regions[i], "");
    DIGITALOCEAN_PLACES = Collections.unmodifiableList(Arrays.asList(p));
  }

  public static List<Place> places (Choice c) {
    switch (c) {
      case HETZNER: return HETZNER_PLACES;
      case DIGITALOCEAN: return DIGITALOCEAN_PLACES;
      default: return Collections.emptyList();
    }
  }

  /** The endpoint of a hosted storage at [code]: fsn1.your-objectstorage.com, fra1.digitaloceanspaces.com. */
  public static String endpointOf (Choice c, String code) {
    switch (c) {
      case HETZNER: return code + ".your-objectstorage.com";
      case DIGITALOCEAN: return code + ".digitaloceanspaces.com";
      default: return "";
    }
  }

  /** Where the form starts: a choice and, for a hosted storage, its place (null: the first). */
  public static final class Start {
    public final Choice choice;
    public final Place place;

    Start (Choice choice, Place place) {
      this.choice = choice;
      this.place = place;
    }
  }

  /** Where the form starts for where backups go now; null when they go to no S3 storage (it starts at Hetzner). */
  public static Start startOf (Extensions.BackupSummary.Destination d) {
    if (d == null || !"s3".equals(d.kind)) return null;
    for (Choice c : new Choice[] {Choice.HETZNER, Choice.DIGITALOCEAN}) {
      for (Place p : places(c)) if (endpointOf(c, p.code).equals(d.host)) return new Start(c, p);
    }
    return new Start(Choice.OTHER, null);
  }

  // ---------------------------------------------------------------- the words

  public static final String TITLE = "Where backups go";
  public static final String TITLE_SET_UP = "Set up backups";
  public static final String CHANGE = "Change where backups go";
  public static final String SAVE = "Check and save";
  public static final String CHECKING = "Checking: Suslik writes, reads and deletes a test file in the bucket…";
  public static final String FOOTNOTE = "Your backup key stays the same. Backups already made stay where they are.";
  public static final String OWN_BUCKET = "Use a bucket I already have";
  public static final String OWN_BUCKET_OFF = "Off: Suslik makes a new bucket for the backups.";

  /** The help under a choice: in the storage's own words, its link, and what it costs. */
  public static String help (Choice c) {
    switch (c) {
      case HETZNER: return "In the Hetzner Console open your project, then Security ▸ S3 Credentials ▸ Generate credentials. Copy both keys: Hetzner shows the secret only once.";
      case DIGITALOCEAN: return "In DigitalOcean open Spaces Object Storage ▸ Access Keys ▸ Create Access Key, choose Full Access, and copy both keys.";
      default: return "";
    }
  }

  public static String link (Choice c) {
    switch (c) {
      case HETZNER: return "https://console.hetzner.com/projects";
      case DIGITALOCEAN: return "https://cloud.digitalocean.com/spaces/access_keys";
      default: return "";
    }
  }

  public static String linkTitle (Choice c) {
    switch (c) {
      case HETZNER: return "Open the Hetzner Console";
      case DIGITALOCEAN: return "Open DigitalOcean";
      default: return "";
    }
  }

  public static String price (Choice c) {
    switch (c) {
      case HETZNER: return "Hetzner bills Object Storage by the hour, at most about €6.50 a month plus VAT, while a bucket exists.";
      case DIGITALOCEAN: return "DigitalOcean charges for Spaces from $5 a month.";
      default: return "";
    }
  }

  /** A provider as the page names it: hetzner, digitalocean, aws by name; any other by its host. */
  public static String providerName (String provider, String host) {
    if ("hetzner".equals(provider)) return "Hetzner Object Storage";
    if ("digitalocean".equals(provider)) return "DigitalOcean Spaces";
    if ("aws".equals(provider)) return "Amazon S3";
    return host == null ? "" : host;
  }

  // ---------------------------------------------------------------- the rules (the server checks them again)

  private static final Pattern HOST = Pattern.compile("[a-z0-9.-]{3,253}");
  private static final Pattern BUCKET = Pattern.compile("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]");
  private static final Pattern ACCESS_KEY = Pattern.compile("[A-Za-z0-9_.:/+=-]{4,256}");
  private static final Pattern SECRET_KEY = Pattern.compile("[A-Za-z0-9_.:/+=-]{8,512}");

  /**
   * The endpoint as signed: a bare host name with a dot, given bare or as https://host or https://host/ (the scheme
   * and the slash taken off, the host in lowercase); null when it is not one (http://, a port, a path, credentials).
   */
  public static String endpoint (String typed) {
    if (typed == null) return null;
    String t = typed.trim();
    if (t.regionMatches(true, 0, "https://", 0, 8)) t = t.substring(8);
    if (t.endsWith("/")) t = t.substring(0, t.length() - 1);
    t = t.toLowerCase(Locale.ROOT);
    if (!HOST.matcher(t).matches() || t.indexOf('.') < 0) return null;
    return t;
  }

  /** Empty (Suslik makes one) or a bucket name. */
  public static boolean bucketOk (String bucket) {
    return bucket != null && (bucket.isEmpty() || BUCKET.matcher(bucket).matches());
  }

  public static boolean accessKeyOk (String key) {
    return key != null && ACCESS_KEY.matcher(key).matches();
  }

  public static boolean secretKeyOk (String key) {
    return key != null && SECRET_KEY.matcher(key).matches();
  }

  /**
   * What is wrong with the form, in the order it reads, or null when it can be sent. Values as typed (trimmed here).
   * [bucket] for a hosted choice: "" unless he uses a bucket he has; for Another storage it is required.
   */
  public static String problem (Choice c, String endpointTyped, String bucket, String accessKey, String secretKey) {
    String b = bucket == null ? "" : bucket.trim();
    if (endpoint(endpointTyped) == null) {
      return c.hosted() ? "Pick a location." : "The endpoint is a host name like s3.example.com: no http://, no port, no path.";
    }
    if (!c.hosted() && b.isEmpty()) return "Name the bucket the backups go to.";
    if (!bucketOk(b)) return "A bucket name is 3 to 63 lowercase letters, digits, dots or dashes, starting and ending with a letter or digit.";
    String a = accessKey == null ? "" : accessKey.trim();
    if (a.isEmpty()) return "Paste the access key.";
    if (!accessKeyOk(a)) return "That access key doesn't look right: it is 4 to 256 letters, digits or _ . : / + = -";
    String s = secretKey == null ? "" : secretKey.trim();
    if (s.isEmpty()) return "Paste the secret key.";
    if (!secretKeyOk(s)) return "That secret key doesn't look right: it is 8 to 512 letters, digits or _ . : / + = -";
    return null;
  }

  /**
   * backup.destination's signed args: {endpoint, bucket, accessKey, secretHash}, all strings. The secret key itself is
   * never in them: it goes as the request's top-level `secret`, which the server checks against the hash. Call only
   * once [problem] is null.
   */
  public static JSONObject args (String endpointTyped, String bucket, String accessKey, String secretKey) {
    String e = endpoint(endpointTyped);
    if (e == null) throw new IllegalArgumentException("not an endpoint");
    try {
      return new JSONObject().put("endpoint", e).put("bucket", bucket == null ? "" : bucket.trim())
        .put("accessKey", accessKey.trim()).put("secretHash", Secrets.sha256Hex(secretKey.trim()));
    } catch (JSONException x) {
      throw new IllegalStateException(x);
    }
  }
}

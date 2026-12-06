/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.List;

/**
 * The demo server's backups (Settings ▸ Backups, BackupPage): the summary of GET /api/v1/connect, Back up now, and
 * the backup key's two signed changes, as scripts/backup_page.py answers them. Every value is invented, the key too:
 * no real key is ever in the app. [variant] picks the state the captures show (suslik://settings/demo-backups-…).
 */
// feature: settings.backups
public final class DemoBackups {
  public static final DemoBackups INSTANCE = new DemoBackups();

  /** An invented key, 64 characters as `restic init`'s are; it opens nothing. */
  static final String KEY = "Dm0-inVented-K3y_notReal-q4Rt7yUpL2xZ9wVb8nMc6dSa1fGh5jKe3oPi0uT";

  /** The states the captures show. */
  public static final List<String> VARIANTS = Arrays.asList("working", "key", "partial", "running", "failed", "restore-failed",
    "not-verified", "unknown", "refused", "unchecked", "not-set-up", "old-server", "no-key");

  private String variant = "key";
  private boolean confirmed;
  private long confirmedAt;
  private long manualAt;
  private long manualRunsUntil;

  private DemoBackups () { }

  private static long now () {
    return DemoConnect.clock.getAsLong() / 1000;
  }

  public synchronized boolean setVariant (String v) {
    if (!VARIANTS.contains(v)) return false;
    variant = v;
    confirmed = "working".equals(v) || "refused".equals(v) || "unchecked".equals(v) || "running".equals(v);
    confirmedAt = confirmed ? now() - 12 * 86_400 : 0;
    manualAt = 0;
    manualRunsUntil = 0;
    return true;
  }

  public synchronized void reset () {
    setVariant("key");
  }

  /** BackupSummary as the server sends it. */
  public synchronized JSONObject summary () throws JSONException {
    long t = now();
    long night = t - 7 * 3600;         // this morning's run
    JSONObject b = new JSONObject().put("keyExported", false).put("offServer", true);
    b.put("last", new JSONObject().put("at", night).put("ok", true).put("result", "ok"));
    b.put("verified", new JSONObject().put("at", night + 1200).put("snapshotAt", iso(night)));
    b.put("problem", JSONObject.NULL);
    b.put("vaultKey", new JSONObject().put("state", "ok").put("lostAt", JSONObject.NULL).put("inBackup", true).put("exported", false));
    if ("old-server".equals(variant)) return b;          // an older server: no page fields, nothing offered
    b.put("restore", new JSONObject().put("at", night + 1200).put("ok", true));
    b.put("mirror", new JSONObject().put("state", "ok").put("lastOk", night + 900).put("lastFailed", false));
    boolean manual = manualRunsUntil > t;
    b.put("running", manual ? new JSONObject().put("since", manualAt) : JSONObject.NULL);
    b.put("canBackUpNow", true).put("backUpNowAfter", manualAt > 0 && manualAt + 3600 > t ? manualAt + 3600 : JSONObject.NULL);
    b.put("canConfirmKey", true).put("keyProblem", JSONObject.NULL);
    b.put("keyConfirmed", confirmed).put("keyConfirmedAt", confirmed ? confirmedAt : JSONObject.NULL);
    switch (variant) {
      case "partial":
        b.put("last", new JSONObject().put("at", t - 2 * 3600).put("ok", false).put("result", "partial"));
        break;
      case "running":
        b.put("running", new JSONObject().put("since", t - 25 * 60));
        break;
      case "failed":
        b.put("last", new JSONObject().put("at", night).put("ok", false).put("result", "failed")).put("problem", "failed");
        break;
      case "restore-failed":
        // the proof stays the last test that passed, two nights ago
        b.put("restore", new JSONObject().put("at", night + 1200).put("ok", false)).put("problem", "restore_failed")
          .put("verified", new JSONObject().put("at", night - 2 * 86_400 + 1200).put("snapshotAt", iso(night - 2 * 86_400)));
        break;
      case "not-verified":
        b.put("verified", JSONObject.NULL).put("restore", JSONObject.NULL).put("problem", "not_verified");
        break;
      case "unknown":
        b.put("last", JSONObject.NULL).put("restore", JSONObject.NULL).put("problem", "unknown");
        break;
      case "refused":
        b.put("mirror", new JSONObject().put("state", "refused").put("lastOk", JSONObject.NULL).put("lastFailed", false));
        break;
      case "unchecked":
        b.put("mirror", new JSONObject().put("state", "unchecked").put("lastOk", night - 86_400).put("lastFailed", false));
        break;
      case "not-set-up":
        b.put("offServer", false).put("last", JSONObject.NULL).put("verified", JSONObject.NULL).put("restore", JSONObject.NULL)
          .put("mirror", JSONObject.NULL).put("problem", "not_set_up").put("canBackUpNow", false);
        break;
      case "no-key":
        b.put("canConfirmKey", false).put("keyProblem", "no_key");
        break;
      default:
        break;
    }
    return b;
  }

  private static String iso (long sec) {
    return java.time.Instant.ofEpochSecond(sec).toString();
  }

  /** POST /api/v1/connect/backup/now. */
  public synchronized SecretsClient.Reply backUpNow () {
    long t = now();
    if (manualRunsUntil > t || "running".equals(variant)) return DemoConnect.error(409, "running", "A backup is running now. The result shows here when it's done.");
    if (manualAt > 0 && manualAt + 3600 > t) {
      return DemoConnect.error(429, "too_soon", "A backup was started less than an hour ago. Try again later.");
    }
    manualAt = t;
    manualRunsUntil = t + 90;
    try {
      return new SecretsClient.Reply(202, "application/json",
        new JSONObject().put("started", true).put("since", t).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8), null);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  /** backup.key.export: the invented key, as the connector answers it to the device that signed. */
  synchronized String export () {
    return KEY;
  }

  /** backup.key.confirm with the groups typed beside it; false: a wrong group (the server's wrong_group). */
  synchronized boolean confirm (String typed) {
    List<String> g = BackupPage.groups(KEY);
    try {
      JSONObject j = new JSONObject(typed == null ? "" : typed);
      if (j.length() != Math.min(BackupPage.CONFIRM_GROUPS, g.size())) return false;
      for (java.util.Iterator<String> it = j.keys(); it.hasNext(); ) {
        String k = it.next();
        int n = Integer.parseInt(k);
        if (n < 1 || n > g.size() || !g.get(n - 1).equals(j.optString(k))) return false;
      }
    } catch (JSONException | NumberFormatException e) {
      return false;
    }
    confirmed = true;
    confirmedAt = now();
    return true;
  }
}

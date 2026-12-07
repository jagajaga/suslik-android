/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONException;
import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * Settings ▸ Backups, the same page on Android, Mac and iPhone (as designed;
 * the design's words): a banner, the last backup and restore test, where backups go, Back up now,
 * and the backup key. Built from GET /api/v1/connect's BackupSummary only; nothing here is the server's own text
 * except a refusal's sentence, and no address or path is ever shown but where backups go's host name. Pure, so every state is tested on invented data.
 */
// feature: settings.backups
public final class BackupPage {
  public enum Tone { GOOD, WARN, BAD, NEUTRAL }

  /** The first thing the page says, and the Settings row's few words. */
  public static final class Banner {
    public final String text, shortText;
    public final Tone tone;

    Banner (String text, String shortText, Tone tone) {
      this.text = text;
      this.shortText = shortText;
      this.tone = tone;
    }
  }

  public static class Row {
    public final String label, value;
    public final Tone tone;

    Row (String label, String value, Tone tone) {
      this.label = label;
      this.value = value;
      this.tone = tone;
    }
  }

  public final Banner banner;
  /** Last backup, "Running" while one runs, Restore test. */
  public final List<Row> status;
  /** "Proven restorable: the backup of …", or "". */
  public final String proven;
  /** Main copy, Second copy. */
  public final List<Row> places;
  /** The Copies section: one row per copy (its label, its state line), in the server's order. */
  public final List<CopyRow> copies;
  /** "Add a copy" is offered (the server says another may be added). */
  public final boolean addCopy;
  public final boolean backUpNowShown, backUpNowEnabled;
  public final String backUpNowNote;
  public final String keyLine;
  public final Tone keyTone;
  /** The key button's label; "" when there is none (the key can't be shown here). */
  public final String keyButton;
  /** The "Where backups go" row: label where, value the smaller line ("" none); null when the server does not say. */
  public final Row destination;
  /** "Change where backups go", or "Set up backups" while backups go nowhere; "" when the server takes no change. */
  public final String destinationButton;

  /** A copy's row on the page: [label] "Second copy: Dropbox", [line] where it stands; tapping it opens its add-on. */
  public static final class CopyRow extends Row {
    public final String id;

    CopyRow (String id, String label, String value, Tone tone) {
      super(label, value, tone);
      this.id = id;
    }
  }

  private BackupPage (Banner banner, List<Row> status, String proven, List<Row> places, boolean backUpNowShown, boolean backUpNowEnabled,
                      String backUpNowNote, String keyLine, Tone keyTone, String keyButton, Row destination, String destinationButton,
                      List<CopyRow> copies, boolean addCopy) {
    this.banner = banner;
    this.status = Collections.unmodifiableList(status);
    this.proven = proven;
    this.places = Collections.unmodifiableList(places);
    this.copies = Collections.unmodifiableList(copies);
    this.addCopy = addCopy;
    this.backUpNowShown = backUpNowShown;
    this.backUpNowEnabled = backUpNowEnabled;
    this.backUpNowNote = backUpNowNote;
    this.keyLine = keyLine;
    this.keyTone = keyTone;
    this.keyButton = keyButton;
    this.destination = destination;
    this.destinationButton = destinationButton;
  }

  // ---------------------------------------------------------------- the banner

  public static final String KEY_NOT_CONFIRMED = "Backup key not confirmed. Without it, backups can't be restored.";

  /** The key needs him: the server could show it, or says why it can't, and it isn't confirmed. */
  static boolean keyNeedsHim (Extensions.BackupSummary b) {
    return !b.keyConfirmed && (b.canConfirmKey || !b.keyProblem.isEmpty());
  }

  /** In order: the backup's problem, the key, the second copy, else working. "unknown" is never "working". */
  public static Banner banner (Extensions.BackupSummary b) {
    if (b == null) return new Banner("Suslik can't check the backups right now.", "Can't check", Tone.WARN);
    if (b.problem != null) {
      switch (b.problem) {
        case "not_set_up": return new Banner("Backups aren't set up on this server.", "Not set up", Tone.BAD);
        case "failed": return new Banner("The last backup failed.", "Last backup failed", Tone.BAD);
        case "restore_failed": return new Banner("The last restore test failed, so the backup may not restore.", "Restore test failed", Tone.BAD);
        case "not_verified": return new Banner("No backup has been proven to restore yet.", "Not proven yet", Tone.WARN);
        case "out_of_date": return new Banner("No backup has been proven to restore in the last 3 days.", "Out of date", Tone.WARN);
        default: return new Banner("Suslik can't check the backups right now.", "Can't check", Tone.WARN);
      }
    }
    if (keyNeedsHim(b)) return new Banner(KEY_NOT_CONFIRMED, "Key not confirmed", Tone.WARN);
    if (b.mirror != null && "refused".equals(b.mirror.state)) return new Banner("The second copy isn't being made.", "Second copy refused", Tone.WARN);
    if (b.mirror != null && "unchecked".equals(b.mirror.state)) return new Banner("Suslik couldn't check the second copy.", "Second copy not checked", Tone.WARN);
    return new Banner("Backups are working.", "Working", Tone.GOOD);
  }

  // ---------------------------------------------------------------- the page

  /** A moment as the page shows it: "4:41 · 5 h ago" today, "28 Nov, 4:41 · 7 days ago" before. */
  static String moment (long at, long now, When.Style s) {
    return When.when(at, now, s) + " · " + When.ago(at, now);
  }

  public static BackupPage of (Extensions.BackupSummary b, long now, When.Style s) {
    Banner banner = banner(b);
    List<Row> status = new ArrayList<>();
    List<Row> places = new ArrayList<>();
    if (b == null) {
      return new BackupPage(banner, status, "", places, false, false, "", "", Tone.NEUTRAL, "", null, "", new ArrayList<>(), false);
    }
    // the last backup: an unreadable status (problem unknown, no last) is "can't tell", never "no backup yet"
    if (b.last == null) {
      status.add(new Row("Last backup", "unknown".equals(b.problem) ? "Can't tell right now" : "No backup yet", Tone.NEUTRAL));
    } else {
      String how;
      Tone tone;
      switch (b.lastResult) {
        case "ok": how = "Worked"; tone = Tone.GOOD; break;
        case "partial": how = "Partial: Suslik's memory was busy, so this backup left it out"; tone = Tone.WARN; break;
        default: how = "Failed"; tone = Tone.BAD;
      }
      status.add(new Row("Last backup", (b.last.at > 0 ? moment(b.last.at, now, s) + "\n" : "") + how, tone));
    }
    if (b.runningSince >= 0) {
      status.add(new Row("Running", b.runningSince > 0 ? "Since " + When.time(b.runningSince, s) : "Running now", Tone.NEUTRAL));
    }
    if (b.restore == null) {
      status.add(new Row("Restore test", "No restore test recorded", Tone.NEUTRAL));
    } else if (b.restore.ok) {
      status.add(new Row("Restore test", "Restored fine" + (b.restore.at > 0 ? " · " + moment(b.restore.at, now, s) : ""), Tone.GOOD));
    } else {
      status.add(new Row("Restore test", "Failed" + (b.restore.at > 0 ? " · " + moment(b.restore.at, now, s) : ""), Tone.BAD));
    }
    String proven = "";
    if (b.verifiedAt > 0) {
      long snap = b.verifiedSnapshotAt.isEmpty() ? -1 : When.parse(b.verifiedSnapshotAt, s.zone);
      proven = "Proven restorable: the backup of " + When.when(snap > 0 ? snap : b.verifiedAt, now, s) + ".";
    }

    places.add(new Row("Main copy", b.offServer ? "Off this server" : "Not set up", b.offServer ? Tone.GOOD : Tone.BAD));
    // A server that lists copies (his add-ons) says the second copy there: the old one's row only while it still has one.
    if (!b.knowsCopies || b.mirror != null) places.add(secondCopy(b.mirror, now, s));

    boolean running = b.runningSince >= 0;
    boolean waitHour = b.backUpNowAfter > now;
    String note = BACK_UP_NOW_NOTE;
    if (b.canBackUpNow && waitHour && !running) note = "You can start another backup after " + When.time(b.backUpNowAfter, s) + ". " + note;

    String keyLine;
    Tone keyTone;
    if (b.keyConfirmed) {
      keyLine = b.keyConfirmedAt > 0 ? "Confirmed on " + When.day(b.keyConfirmedAt, now, s) : "Confirmed";
      keyTone = Tone.GOOD;
    } else {
      switch (b.keyProblem) {
        case "no_key": keyLine = "There is no backup key on this server yet."; keyTone = Tone.BAD; break;
        case "unreadable": keyLine = "The server can't read the backup key right now."; keyTone = Tone.WARN; break;
        case "not_text": keyLine = "This key can't be shown in the app: copy it on the server."; keyTone = Tone.WARN; break;
        default: keyLine = "Not confirmed yet"; keyTone = b.canConfirmKey ? Tone.WARN : Tone.NEUTRAL;
      }
    }
    String keyButton = !b.canConfirmKey ? "" : b.keyConfirmed ? "Show the key again" : "Show and confirm the key";
    List<CopyRow> copies = new ArrayList<>();
    for (BackupCopies.Copy c : b.copies) copies.add(new CopyRow(c.id, c.label, BackupCopies.line(c, now, s), BackupCopies.pageTone(c)));
    return new BackupPage(banner, status, proven, places, b.canBackUpNow, b.canBackUpNow && !running && !waitHour, note, keyLine, keyTone, keyButton,
      destination(b), destinationButton(b), copies, b.canAddCopy && !b.copyKinds.isEmpty());
  }

  // ---------------------------------------------------------------- where backups go

  public static final String NOWHERE = "Nowhere yet: backups are off.";
  public static final String REMOTE = "A place set up on the server's command line";

  /** The "Where backups go" row, or null when the server does not say (an older server). */
  static Row destination (Extensions.BackupSummary b) {
    if (b == null || !b.destinationSaid) return null;
    Extensions.BackupSummary.Destination d = b.destination;
    if (d == null) return new Row(NOWHERE, "", Tone.BAD);
    switch (d.kind) {
      case "disk": return new Row("This server's own disk", "Protects against mistakes, not against losing the server.", Tone.NEUTRAL);
      // a hand-made place the server can name ("Dropbox"), else the fixed words
      case "remote": return new Row(d.label.isEmpty() ? REMOTE : d.label, "", Tone.NEUTRAL);
      case "storagebox": return new Row("Hetzner Storage Box", d.host, Tone.NEUTRAL);
      default: {
        String name = BackupDestination.providerName(d.provider, d.host);
        String where = name.isEmpty() ? "S3 storage" : name;
        // another storage is named by its host: the host is not said twice
        return new Row(d.bucket.isEmpty() ? where : where + ", bucket " + d.bucket, name.equals(d.host) ? "" : d.host, Tone.NEUTRAL);
      }
    }
  }

  /** The button under it: "" unless the server takes the change. */
  static String destinationButton (Extensions.BackupSummary b) {
    if (b == null || !b.canChangeDestination) return "";
    return b.destinationSaid && b.destination == null ? BackupDestination.TITLE_SET_UP : BackupDestination.CHANGE;
  }

  static Row secondCopy (Extensions.BackupSummary.Mirror m, long now, When.Style s) {
    if (m == null) return new Row("Second copy", "Not set up", Tone.NEUTRAL);
    switch (m.state) {
      case "ok":
        if (m.lastFailed) return new Row("Second copy", "The last sync didn't finish; it tries again tonight", Tone.WARN);
        return new Row("Second copy", "In sync" + (m.lastOk > 0 ? " · " + moment(m.lastOk, now, s) : ""), Tone.GOOD);
      case "new": return new Row("Second copy", "Making the first copy", Tone.NEUTRAL);
      case "refused": return new Row("Second copy", "Refused: that place holds other files or another backup, so nothing was copied", Tone.BAD);
      case "unchecked": return new Row("Second copy", "Couldn't check it; it tries again tonight", Tone.WARN);
      default: return new Row("Second copy", "Not checked yet", Tone.NEUTRAL);
    }
  }

  // ---------------------------------------------------------------- Back up now

  public static final String BACK_UP_NOW_PATH = "/api/v1/connect/backup/now";
  /** The note under Back up now, one sentence on every app (the owner's words, 6 Dec 2026). */
  public static final String BACK_UP_NOW_NOTE = "Backs up now, without the nightly restore test. During the day memory may be busy; then this backup is marked partial and tonight's backup covers the rest.";

  /** What the page says after Back up now: [status] 202 started; else the refusal's [code] and [message]. Never "finished". */
  public static String afterBackUpNow (int status, String code, String message, long retryAfterSec, long now, When.Style s) {
    if (status == 202) return "Backup started. The result shows here when it's done.";
    if ("running".equals(code)) return "A backup is running now.";
    if ("too_soon".equals(code)) {
      return retryAfterSec > 0 ? "A backup was started less than an hour ago. Try again after " + When.time(now + retryAfterSec, s) + "."
        : "A backup was started less than an hour ago. Try again later.";
    }
    return message == null || message.isEmpty() ? "The backup didn't start. Try again later." : message;
  }

  // ---------------------------------------------------------------- the key

  /**
   * A key the page shows once and asks back (the backup key now; the vault key later on the same sheet): its title, the
   * two signed changes, and the words around it. Nothing here holds the key itself.
   */
  public static final class KeySpec {
    public final String title, exportOp, confirmOp, intro;

    public KeySpec (String title, String exportOp, String confirmOp, String intro) {
      this.title = title;
      this.exportOp = exportOp;
      this.confirmOp = confirmOp;
      this.intro = intro;
    }
  }

  public static final KeySpec BACKUP_KEY = new KeySpec("Backup key", "backup.key.export", "backup.key.confirm",
    "This is your backup key. Keep it somewhere safe, off this server: with it, your backups can be restored; without it, they can't.");

  public static final int GROUP = 8;
  public static final int CONFIRM_GROUPS = 3;
  public static final String COPIED = "Copied. The clipboard is cleared in 1 minute.";
  public static final long CLIPBOARD_CLEAR_MS = 60_000;
  public static final String CONFIRMED = "Confirmed.";
  public static final String WRONG_GROUPS = "Those groups don't match the backup key. Check your copy and try again.";

  /** The key in groups of 8, as the sheet numbers them 1…n. */
  public static List<String> groups (String key) {
    List<String> out = new ArrayList<>();
    for (int i = 0; i < key.length(); i += GROUP) out.add(key.substring(i, Math.min(key.length(), i + GROUP)));
    return out;
  }

  /** Which groups to ask for: three different ones at random (all of them when there are fewer), 1-based, in order. */
  public static int[] pick (int count, Random random) {
    List<Integer> all = new ArrayList<>();
    for (int i = 1; i <= count; i++) all.add(i);
    Collections.shuffle(all, random);
    int[] out = new int[Math.min(CONFIRM_GROUPS, count)];
    for (int i = 0; i < out.length; i++) out[i] = all.get(i);
    Arrays.sort(out);
    return out;
  }

  public static int[] pick (int count) {
    return pick(count, new SecureRandom());
  }

  /** "Type groups 2, 5 and 8 to confirm". */
  public static String askLine (int[] numbers) {
    StringBuilder b = new StringBuilder(numbers.length == 1 ? "Type group " : "Type groups ");
    for (int i = 0; i < numbers.length; i++) {
      if (i > 0) b.append(i == numbers.length - 1 ? " and " : ", ");
      b.append(numbers[i]);
    }
    return b.append(" to confirm").toString();
  }

  /**
   * What goes beside the signed backup.key.confirm (never in it): {"2": "…", "5": "…", "8": "…"} as text. Each group as
   * typed, without spaces around it (a phone keyboard adds them).
   */
  public static String typed (int[] numbers, String[] typed) {
    Map<String, String> m = new TreeMap<>();
    for (int i = 0; i < numbers.length; i++) m.put(String.valueOf(numbers[i]), typed[i] == null ? "" : typed[i].trim());
    try {
      return new JSONObject(m).toString();
    } catch (RuntimeException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The key in a done backup.key.export answer for this sheet ([id] the change it signed), or null: never from another. */
  public static String keyOf (JSONObject answer, String id) {
    if (answer == null || !id.equals(answer.optString("id")) || !"done".equals(answer.optString("state")) || !answer.optBoolean("ok")) return null;
    String key = answer.optString("key", "");
    return key.isEmpty() || !key.matches("[\\x20-\\x7e]{1,4096}") ? null : key;
  }

  static JSONObject parse (String text) {
    try {
      return new JSONObject(text);
    } catch (JSONException e) {
      return null;
    }
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Add-ons made from chat (suslik docs/API.md "Addon", "AddonSheet", the signed addon.rollback): small programs the
 * assistant wrote for him, each one of his own connectors (source custom) that carries `addon`. What the app reads of
 * them, which section of Connections a row goes to, the words its row and sheet show, when Roll back is offered, when
 * Approve may be tapped, and the line diff of an update. No Android here: the app draws and sends, this decides.
 * An older server sends no `addon`: its rows stay where they were (Your connectors).
 */
// feature: connect.list
public final class Addons {
  private Addons () { }

  /** The footnote every add-on's sheet ends with, when the server sends no `cant` of its own. */
  public static final String SEALED = "It runs sealed off: it can't see your other data, your other add-ons, the server's keys, or anyone else's data.";
  /** The approval sheet's line while a failed check waits for a fixed version. */
  public static final String TOLD = "The assistant was told; it will send a fixed version.";
  /** The approval sheet's line while the server checks a proposal. */
  public static final String CHECKING = "Checking: Suslik is running its tests…";
  /** How often the approval sheet asks again while it checks (ms), and for how long at most. */
  public static final long POLL_MS = 3_000L, POLL_FOR_MS = 120_000L;

  /** An add-on's last run: when (epoch s), whether it worked, what it did, why it failed. */
  public static final class Run {
    public final long at;
    public final boolean ok;
    public final String did, why;

    Run (long at, boolean ok, String did, String why) {
      this.at = at;
      this.ok = ok;
      this.did = did;
      this.why = why;
    }
  }

  /** Connector.addon: what it reads, writes, may reach and gets, when it runs, how its last run went. */
  /**
   * An add-on's schedule as the server's parts (scheduleParts / whenParts): what the apps say in the reader's own zone and
   * clock format, as they say the next run. kind: daily, weekly, every, after; at: its next scheduled moment (epoch
   * seconds, 0 none); days: mon … sun; minutes: the interval.
   */
  public static final class Parts {
    public final String kind;
    public final long at, minutes;
    public final List<String> days;

    Parts (String kind, long at, List<String> days, long minutes) {
      this.kind = kind;
      this.at = at;
      this.days = days;
      this.minutes = minutes;
    }
  }

  static Parts parts (JSONObject j) {
    if (j == null) return null;
    String kind = str(j, "kind");
    if (!kind.equals("daily") && !kind.equals("weekly") && !kind.equals("every") && !kind.equals("after")) return null;
    return new Parts(kind, Math.max(0, j.optLong("at", 0)), strings(j.optJSONArray("days")), Math.max(0, j.optLong("minutes", 0)));
  }

  /**
   * The schedule in the reader's own words for times: "daily at 3:00 AM", "every Monday at 8:00 AM", "every 6 hours"
   * (through When, as the next run is said); [fallback], the server's own words, when there are no parts to say it from.
   */
  public static String schedule (Parts p, String fallback, When.Style s) {
    if (p == null) return fallback;
    switch (p.kind) {
      case "daily": return p.at > 0 ? cap(When.schedule(0, new long[] {p.at}, s)) : fallback;
      case "weekly": {
        if (p.at <= 0 || p.days.isEmpty()) return fallback;
        List<String> names = new ArrayList<>();
        for (String d : WEEK) {
          if (!p.days.contains(d)) continue;
          java.time.DayOfWeek day = java.time.DayOfWeek.values()[WEEK.indexOf(d)];
          names.add(day.getDisplayName(p.days.size() == 1 ? java.time.format.TextStyle.FULL : java.time.format.TextStyle.SHORT, s.locale));
        }
        String t = When.time(p.at, s);
        if (names.size() == 1) return "Every " + names.get(0) + " at " + t;
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1) + " at " + t;
      }
      case "every": return p.minutes > 0 ? cap(When.schedule(p.minutes * 60, null, s)) : fallback;
      default: return fallback;
    }
  }

  private static final List<String> WEEK = java.util.Arrays.asList("mon", "tue", "wed", "thu", "fri", "sat", "sun");

  private static String cap (String t) {
    return t == null || t.isEmpty() ? "" : Character.toUpperCase(t.charAt(0)) + t.substring(1);
  }

  public static String schedule (Addon a, When.Style s) {
    return schedule(a.parts, a.schedule, s);
  }

  public static String whenWords (Sheet sh, When.Style s) {
    return schedule(sh.whenParts, sh.when, s);
  }

  public static final class Addon {
    public final String schedule, recipe, folder, setup;
    /** The schedule's parts; null from a server that sends none (then [schedule] is shown as it is). */
    public Parts parts;
    public final List<String> reads, writes, reach, gets;
    public final Run lastRun;
    /** Epoch seconds; 0 when the server sends none (nextRun 0: paused, or a recipe that runs after something else). */
    public final long lastOk, nextRun;
    /** The digest of the version before its last update (addon.rollback's argument); "" when there is none. */
    public final String previous;
    /** How many tests it has; -1 when the server does not say. */
    public final int tests;

    Addon (String schedule, List<String> reads, List<String> writes, List<String> reach, List<String> gets, String recipe, Run lastRun,
           long lastOk, long nextRun, String previous, String folder, int tests, String setup) {
      this.schedule = schedule;
      this.reads = reads;
      this.writes = writes;
      this.reach = reach;
      this.gets = gets;
      this.recipe = recipe;
      this.lastRun = lastRun;
      this.lastOk = lastOk;
      this.nextRun = nextRun;
      this.previous = previous;
      this.folder = folder;
      this.tests = tests;
      this.setup = setup;
    }

    /** One of Suslik's own recipes runs it (no code of the assistant's). */
    public boolean isRecipe () {
      return !recipe.isEmpty();
    }
  }

  /** The trial run on sample data: what it would do, the files it would write (≤ 5 shown of [count]), why it failed. */
  public static final class DryRun {
    public final boolean ok;
    public final String did, why, sample, message;
    public final List<String> files;
    public final long count, messages;

    DryRun (boolean ok, String did, List<String> files, long count, long messages, String why, String sample, String message) {
      this.ok = ok;
      this.did = did;
      this.files = files;
      this.count = count;
      this.messages = messages;
      this.why = why;
      this.sample = sample;
      this.message = message;
    }
  }

  /** What the server checked of a proposal with code of its own: its tests and a trial on sample data. */
  public static final class Proof {
    public static final String CHECKING = "checking", PASSED = "passed", FAILED = "failed";
    public final String state;
    public final long passed, failed;
    public final String failure;
    public final DryRun dryRun;

    Proof (String state, long passed, long failed, String failure, DryRun dryRun) {
      this.state = state;
      this.passed = passed;
      this.failed = failed;
      this.failure = failure;
      this.dryRun = dryRun;
    }
  }

  /** GET …/proposals/:id's `addon`: the approval sheet of an add-on. */
  public static final class Sheet {
    public final String when, cant, recipe, code, tests, previousCode;
    /** The schedule's parts; null from a server that sends none. */
    public Parts whenParts;
    public final List<String> reads, writes, reach, gets, params, changes;
    /** null: nothing was checked (a recipe has nothing of the assistant's to check). */
    public final Proof proof;
    /** The sample data the trial used, by file name ("slack.json", "vault.json"). */
    public final Map<String, String> samples;

    Sheet (String when, List<String> reads, List<String> writes, List<String> reach, List<String> gets, String cant, List<String> params,
           List<String> changes, String recipe, Proof proof, String code, String tests, String previousCode, Map<String, String> samples) {
      this.when = when;
      this.reads = reads;
      this.writes = writes;
      this.reach = reach;
      this.gets = gets;
      this.cant = cant;
      this.params = params;
      this.changes = changes;
      this.recipe = recipe;
      this.proof = proof;
      this.code = code;
      this.tests = tests;
      this.previousCode = previousCode;
      this.samples = samples;
    }

    public boolean isRecipe () {
      return !recipe.isEmpty();
    }

    /** The server is still running its tests: Approve waits, the sheet asks again every [POLL_MS]. */
    public boolean checking () {
      return proof != null && Proof.CHECKING.equals(proof.state);
    }

    public boolean failed () {
      return proof != null && Proof.FAILED.equals(proof.state);
    }

    /**
     * Approve may be tapped: its checks passed; with nothing checked, only when it has no code of its own (a recipe).
     * The server refuses anything else (409 not_proven); the app does not offer it.
     */
    public boolean approvable () {
      if (proof == null) return code.isEmpty();
      return Proof.PASSED.equals(proof.state);
    }

    /** "Checked": its own tests, then the trial on sample data; empty when nothing passed to say. */
    public List<String> checked () {
      List<String> out = new ArrayList<>();
      if (proof == null || !Proof.PASSED.equals(proof.state)) return out;
      out.add("The assistant's own tests: " + proof.passed + " passed.");
      if (!proof.dryRun.did.isEmpty()) out.add("A trial on sample data: " + proof.dryRun.did);
      return out;
    }

    /** The trial's files as shown: up to five paths, then "and N more" when it would write more. */
    public List<String> files () {
      List<String> out = new ArrayList<>();
      if (proof == null) return out;
      List<String> f = proof.dryRun.files;
      for (int i = 0; i < f.size() && i < 5; i++) out.add(f.get(i));
      long more = Math.max(proof.dryRun.count, f.size()) - out.size();
      if (more > 0 && !out.isEmpty()) out.add("and " + more + " more");
      return out;
    }

    /** A failed check: what failed (its tests', then the trial's), then that the assistant will send a fixed version. */
    public List<String> failure () {
      List<String> out = new ArrayList<>();
      if (!failed()) return out;
      if (!proof.failure.isEmpty()) out.add(proof.failure);
      if (!proof.dryRun.why.isEmpty()) out.add(proof.dryRun.why);
      if (out.isEmpty()) out.add("Its tests did not pass.");
      out.add(TOLD);
      return out;
    }

    /** What it can't do: the server's sentence, else the fixed one. */
    public String cantLine () {
      return cant.isEmpty() ? SEALED : cant;
    }
  }

  // ---------------------------------------------------------------- reading

  /** Connector.addon; null when absent (an older server, or a connector that is not an add-on). */
  public static Addon addon (Object o) {
    if (!(o instanceof JSONObject)) return null;
    JSONObject j = (JSONObject) o;
    JSONObject r = j.optJSONObject("lastRun");
    Run run = r == null ? null : new Run(r.optLong("at", 0), r.optBoolean("ok", false), str(r, "did"), str(r, "why"));
    JSONObject p = j.optJSONObject("previous");
    String previous = p != null && str(p, "digest").matches("[a-f0-9]{64}") ? str(p, "digest") : "";
    Addon out = new Addon(str(j, "schedule"), strings(j.optJSONArray("reads")), strings(j.optJSONArray("writes")), strings(j.optJSONArray("reach")),
      strings(j.optJSONArray("gets")), str(j, "recipe"), run, Math.max(0, j.optLong("lastOk", 0)), Math.max(0, j.optLong("nextRun", 0)),
      previous, str(j, "folder"), j.isNull("tests") ? -1 : j.optInt("tests", -1), str(j, "setup"));
    out.parts = parts(j.optJSONObject("scheduleParts"));
    return out;
  }

  /** The proposal sheet's `addon`; null when absent (an older server, or a connector proposal). */
  public static Sheet sheet (Object o) {
    if (!(o instanceof JSONObject)) return null;
    JSONObject j = (JSONObject) o;
    JSONObject p = j.optJSONObject("proof");
    Proof proof = null;
    if (p != null) {
      JSONObject t = p.optJSONObject("tests");
      JSONObject d = p.optJSONObject("dryRun");
      String state = str(p, "state");
      if (!Proof.PASSED.equals(state) && !Proof.FAILED.equals(state)) state = Proof.CHECKING;
      proof = new Proof(state, t == null ? 0 : t.optLong("passed", 0), t == null ? 0 : t.optLong("failed", 0), str(t, "failure"),
        new DryRun(d != null && d.optBoolean("ok", false), str(d, "did"), strings(d == null ? null : d.optJSONArray("files")),
          d == null ? 0 : d.optLong("count", 0), d == null ? 0 : d.optLong("messages", 0), str(d, "why"), str(d, "sample"), str(d, "message")));
    }
    Map<String, String> samples = new LinkedHashMap<>();
    JSONObject s = j.optJSONObject("samples");
    if (s != null) for (String name : new String[] {"slack.json", "vault.json"}) if (!str(s, name).isEmpty()) samples.put(name, str(s, name));
    Sheet out = new Sheet(str(j, "when"), strings(j.optJSONArray("reads")), strings(j.optJSONArray("writes")), strings(j.optJSONArray("reach")),
      strings(j.optJSONArray("gets")), str(j, "cant"), strings(j.optJSONArray("params")), strings(j.optJSONArray("changes")), str(j, "recipe"),
      proof, str(j, "code"), str(j, "tests"), str(j, "previousCode"), Collections.unmodifiableMap(samples));
    out.whenParts = parts(j.optJSONObject("whenParts"));
    return out;
  }

  // ---------------------------------------------------------------- Connections

  /** Where a row of his goes on Connections. */
  public enum Section { ADDONS, CONNECTORS }

  /** An add-on (his own connector carrying `addon`) goes under Your add-ons; anything else stays under Your connectors. */
  public static Section section (Connect.Connector c) {
    return c != null && c.isCustom() && c.addon != null ? Section.ADDONS : Section.CONNECTORS;
  }

  /** A proposal of an add-on goes with the add-ons. */
  public static Section section (Connect.Proposal p) {
    return p != null && p.isAddon() ? Section.ADDONS : Section.CONNECTORS;
  }

  /** His add-ons, in the server's order. */
  public static List<Connect.Connector> of (Connect.More m) {
    List<Connect.Connector> out = new ArrayList<>();
    if (m != null) for (Connect.Connector c : m.connectors) if (section(c) == Section.ADDONS) out.add(c);
    return out;
  }

  /** The proposals of add-ons, in the server's order. */
  public static List<Connect.Proposal> proposals (Connect.More m) {
    List<Connect.Proposal> out = new ArrayList<>();
    if (m != null) for (Connect.Proposal p : m.proposals) if (section(p) == Section.ADDONS) out.add(p);
    return out;
  }

  /** Paused: he turned it off (it keeps everything; Resume is signed). */
  public static boolean paused (Connect.Connector c) {
    return !c.on || "off".equals(c.state);
  }

  /** The row's line under the title: the server's detail, else what its state says. */
  public static String subtitle (Connect.Connector c) {
    if (!c.detail.isEmpty()) return c.detail;
    Run r = c.addon == null ? null : c.addon.lastRun;
    if (paused(c)) return "Paused.";
    switch (c.state) {
      case "failed": return r != null && !r.why.isEmpty() ? r.why : "Its last run failed.";
      case "waiting": return "It needs something from you.";
      default: return r != null && !r.did.isEmpty() ? r.did : "Waiting for its first run.";
    }
  }

  /**
   * The sheet's Status line: where it stands in a few words ("On", "Paused", "Its last run failed"), so it does not
   * repeat the Last run line under it; the server's detail when it says something the last run does not.
   */
  public static String status (Connect.Connector c) {
    Run r = c.addon == null ? null : c.addon.lastRun;
    boolean repeats = c.detail.isEmpty() || r != null && (c.detail.equals(r.did) || c.detail.equals(r.why));
    if (!repeats) return c.detail;
    if (paused(c)) return "Paused";
    switch (c.state) {
      case "failed": return "Its last run failed";
      case "waiting": return "It needs something from you";
      default: return r == null ? "On · waiting for its first run" : "On";
    }
  }

  /**
   * The row's short "when next" text: "Next 3:00" within a day, "Next Mon 8:00" further out; nothing while paused or
   * when the server sends no next run. A recipe says its setup (or its schedule) instead.
   */
  public static String next (Connect.Connector c, long nowSeconds, When.Style s) {
    Addon a = c.addon;
    if (a == null || paused(c)) return "";
    // a recipe's setup is often the row's own sentence already ("Finish setting up: …"): never the same line twice
    if (a.isRecipe()) return recipeWords(c);
    if (a.nextRun <= 0) return "";
    return "Next " + (a.nextRun - nowSeconds < 24 * 3600 ? When.time(a.nextRun, s) : When.when(a.nextRun, nowSeconds, s));
  }

  /** A recipe's "when" words: its setup still to do, else its schedule; "" when that is the row's sentence already. */
  static String recipeWords (Connect.Connector c) {
    String w = c.addon.setup.isEmpty() ? c.addon.schedule : c.addon.setup;
    return w.equals(c.detail) ? "" : w;
  }

  /** The sheet's "Last run" line: how long ago, then what it did (or why it failed); "" before its first run. */
  public static String lastRun (Connect.Connector c, long nowSeconds) {
    Run r = c.addon == null ? null : c.addon.lastRun;
    if (r == null || r.at <= 0) return "";
    String what = r.ok ? r.did : r.why.isEmpty() ? "It failed." : r.why;
    String ago = When.ago(r.at, nowSeconds);
    return what.isEmpty() ? ago : ago + " · " + what;
  }

  /** The sheet's "Next run" line: its time, "Paused", or the recipe's words; "" when nothing is known. */
  public static String nextRun (Connect.Connector c, long nowSeconds, When.Style s) {
    Addon a = c.addon;
    if (a == null) return "";
    if (paused(c)) return "Paused";
    if (a.isRecipe()) return a.setup.isEmpty() ? a.schedule : a.setup;
    return a.nextRun > 0 ? When.when(a.nextRun, nowSeconds, s) : "";
  }

  /** Roll back is offered: there is a version before its last update, and the server said where it stands. */
  public static boolean canRollBack (Connect.Connector c) {
    return c != null && c.addon != null && !c.addon.previous.isEmpty() && c.isKnown();
  }

  /** The first words of the chat "Change in chat" opens: he finishes the sentence. */
  public static String changePrompt (String title) {
    return "Change my add-on \"" + title + "\": ";
  }

  public static final String ROLL_BACK_QUESTION = "Go back to the version before the last change? The notes it wrote stay.";

  /** Remove's question: the notes stay in his vault (its folder, when the server says which). */
  public static String removeQuestion (Connect.Connector c) {
    String folder = c.addon == null ? "" : c.addon.folder;
    return "Remove " + c.title + "? The notes it wrote stay in your vault" + (folder.isEmpty() ? "." : " (" + folder + ").");
  }

  // ---------------------------------------------------------------- an update's code

  /** Above this many lines on either side the diff is not worked out line by line: the old lines out, the new in. */
  static final int DIFF_MAX = 3000;

  /**
   * A plain line diff of an update's code: each line of [before] and [after] in order, "- " removed, "+ " added,
   * "  " unchanged (the longest common run of lines kept). No [before]: every line is added.
   */
  public static List<String> diff (String before, String after) {
    String[] a = before == null || before.isEmpty() ? new String[0] : before.split("\n", -1);
    String[] b = after == null || after.isEmpty() ? new String[0] : after.split("\n", -1);
    List<String> out = new ArrayList<>();
    if (a.length > DIFF_MAX || b.length > DIFF_MAX) {
      for (String x : a) out.add("- " + x);
      for (String x : b) out.add("+ " + x);
      return out;
    }
    int[][] l = new int[a.length + 1][b.length + 1];
    for (int i = a.length - 1; i >= 0; i--) for (int k = b.length - 1; k >= 0; k--) {
      l[i][k] = a[i].equals(b[k]) ? l[i + 1][k + 1] + 1 : Math.max(l[i + 1][k], l[i][k + 1]);
    }
    int i = 0, k = 0;
    while (i < a.length && k < b.length) {
      if (a[i].equals(b[k])) {
        out.add("  " + a[i]);
        i++;
        k++;
      } else if (l[i + 1][k] >= l[i][k + 1]) {
        out.add("- " + a[i++]);
      } else {
        out.add("+ " + b[k++]);
      }
    }
    while (i < a.length) out.add("- " + a[i++]);
    while (k < b.length) out.add("+ " + b[k++]);
    return out;
  }

  // ---------------------------------------------------------------- helpers

  private static String str (JSONObject j, String key) {
    if (j == null || j.isNull(key)) return "";
    return j.optString(key, "");
  }

  private static List<String> strings (JSONArray a) {
    List<String> out = new ArrayList<>();
    if (a == null) return out;
    for (int i = 0; i < a.length(); i++) {
      String s = a.optString(i, "");
      if (!s.isEmpty()) out.add(s);
    }
    return out;
  }
}

package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The live meeting's transcript on the phone (the design notes, "Segmenting"): what the speech recognizer
 * hears becomes the segments sent to the gateway's live session. Text only, never sound.
 *
 * <p>Rules (the Mac's SuslikKit LiveTranscript, for one speaker label): only final results are sent; finals of the same
 * speaker within {@link #MERGE_GAP_S} and under {@link #MAX_CHARS} merge into one segment; a held segment goes out once
 * nothing follows it for {@link #MERGE_GAP_S}; text longer than {@link #MAX_CHARS} is split at sentence ends (else at a
 * word).
 *
 * <p>Restarts: Android's recognizer ends its sessions now and then (silence, errors, a language switch) and the phone
 * starts the next at once ({@link #restarted}). An utterance the old session never finished (only a partial) is kept
 * as said; the next session may hear the last moment again (the phone replays about a second of the sound it holds in
 * memory, so a word cut at the restart is heard whole), so the words it starts with that repeat the end of what is
 * already there are dropped ({@link #stitch}). Gaps (sound nobody heard during a restart) are counted, so the screen can
 * say so honestly.
 */
public final class LiveTranscript {
  /** Same speaker, this close: one segment. */
  public static final double MERGE_GAP_S = 1.5;
  /** At most this long, merged (the gateway takes 2000). */
  public static final int MAX_CHARS = 400;
  /** Longest repeated run looked for after a restart. */
  static final int MAX_OVERLAP_WORDS = 12;

  /** A segment ready to send (the gateway's live.segment, minus session and seq). */
  public static final class Segment {
    public final String speaker;
    public final double t0, t1;
    public final String text;
    public final String lang;

    Segment (String speaker, double t0, double t1, String text, String lang) {
      this.speaker = speaker;
      this.t0 = t0;
      this.t1 = t1;
      this.text = text;
      this.lang = lang;
    }

    @Override public String toString () { return String.format(Locale.ROOT, "[%.1f-%.1f %s] %s", t0, t1, speaker, text); }
  }

  public interface Sink {
    void onSegment (Segment s);
  }

  private final String speaker;
  private final Sink sink;

  // Held: merged finals not sent yet.
  private StringBuilder held;
  private double heldT0, heldT1;
  private String heldLang;
  // What the recognizer has said so far in this utterance (not final yet), for the screen.
  private String partial = "";
  private double partialAt;
  // The end of everything said, for stitching after a restart.
  private final List<String> tail = new ArrayList<>();
  private boolean afterRestart;
  private int restarts;
  private double gapSeconds;

  public LiveTranscript (String speaker, Sink sink) {
    this.speaker = speaker;
    this.sink = sink;
  }

  /** The recognizer's text so far for the utterance in progress (shown, never sent). */
  public synchronized void partial (String text, double at) {
    partial = clean(text);
    partialAt = at;
  }

  public synchronized String partialText () { return partial; }

  /** A final result: [t0, t1] seconds from the start of the meeting. */
  public synchronized void fin (String text, double t0, double t1, String lang) {
    partial = "";
    String t = clean(text);
    if (afterRestart) {
      t = stitch(tail, t);
      afterRestart = false;
    }
    if (t.isEmpty()) return;
    remember(t);
    t1 = Math.max(t0, t1);
    if (held != null && (t0 - heldT1 > MERGE_GAP_S || held.length() + 1 + t.length() > MAX_CHARS || !same(lang, heldLang))) flush();
    if (held == null) {
      held = new StringBuilder(t);
      heldT0 = t0;
      heldT1 = t1;
      heldLang = lang;
    } else {
      held.append(' ').append(t);
      heldT1 = Math.max(heldT1, t1);
    }
    if (held.length() > MAX_CHARS) {
      // One long final: send all but the last piece, keep that to merge with what follows.
      List<String> parts = split(held.toString(), MAX_CHARS);
      double span = heldT1 - heldT0;
      int total = held.length();
      double at = heldT0;
      for (int i = 0; i < parts.size() - 1; i++) {
        double end = heldT0 + span * cumulative(parts, i + 1) / Math.max(1, total);
        sink.onSegment(new Segment(speaker, at, end, parts.get(i), heldLang));
        at = end;
      }
      held = new StringBuilder(parts.get(parts.size() - 1));
      heldT0 = at;
    }
  }

  /**
   * The recognizer's session ended and the next one starts. [gapS]: seconds of sound no session heard (0 when the phone
   * fed the next session what came in meanwhile).
   */
  public synchronized void restarted (double gapS) {
    restarts++;
    gapSeconds += Math.max(0, gapS);
    if (!partial.isEmpty()) {
      // The old session stopped mid-utterance: what it had heard so far stays.
      fin(partial, Math.max(heldT1, partialAt - 2), partialAt, heldLang);
    }
    afterRestart = true;
  }

  /** Time passed: a held segment nothing followed for MERGE_GAP_S goes out. */
  public synchronized void tick (double now) {
    if (held != null && now - heldT1 > MERGE_GAP_S) flush();
  }

  /** Stopping: everything held goes out (an unfinished utterance as said). */
  public synchronized void finish (double now) {
    if (!partial.isEmpty()) fin(partial, Math.max(heldT1, partialAt - 2), Math.max(partialAt, now), heldLang);
    flush();
  }

  public synchronized int restarts () { return restarts; }

  public synchronized double gapSeconds () { return gapSeconds; }

  /** The held text not sent yet (shown as the line in progress with the partial). */
  public synchronized String heldText () { return held == null ? "" : held.toString(); }

  private void flush () {
    if (held == null) return;
    String text = held.toString().trim();
    if (!text.isEmpty()) sink.onSegment(new Segment(speaker, heldT0, Math.max(heldT0, heldT1), text, heldLang));
    held = null;
  }

  private void remember (String t) {
    for (String w : t.split(" ")) if (!w.isEmpty()) tail.add(w);
    while (tail.size() > MAX_OVERLAP_WORDS) tail.remove(0);
  }

  private static boolean same (String a, String b) {
    return a == null || b == null || a.equals(b);
  }

  static String clean (String s) {
    return s == null ? "" : s.replaceAll("\\s+", " ").trim();
  }

  /** Lowercase letters and digits only: "Budget," and "budget" are the same word. */
  static String key (String word) {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < word.length(); i++) {
      char c = word.charAt(i);
      if (Character.isLetterOrDigit(c)) b.append(Character.toLowerCase(c));
    }
    return b.toString();
  }

  /**
   * [next] without its first words when they repeat the last words of [before] (the longest such run, at least two
   * words, or one word of four letters or more), keeping [next]'s own spelling of the rest.
   */
  static String stitch (List<String> before, String next) {
    String[] words = next.isEmpty() ? new String[0] : next.split(" ");
    int max = Math.min(Math.min(before.size(), words.length), MAX_OVERLAP_WORDS);
    for (int n = max; n >= 1; n--) {
      boolean match = true;
      for (int i = 0; i < n && match; i++) {
        String a = key(before.get(before.size() - n + i));
        match = !a.isEmpty() && a.equals(key(words[i]));
      }
      if (match && (n >= 2 || key(words[0]).length() >= 4)) {
        StringBuilder b = new StringBuilder();
        for (int i = n; i < words.length; i++) {
          if (b.length() > 0) b.append(' ');
          b.append(words[i]);
        }
        return b.toString();
      }
    }
    return next;
  }

  /** Pieces of at most [max] chars, cut after a sentence end where one is, else at the last space. */
  static List<String> split (String text, int max) {
    List<String> out = new ArrayList<>();
    String rest = text.trim();
    while (rest.length() > max) {
      int cut = -1;
      for (int i = Math.min(max, rest.length() - 1); i > max / 3; i--) {
        char c = rest.charAt(i - 1);
        if ((c == '.' || c == '?' || c == '!' || c == '…') && rest.charAt(i) == ' ') { cut = i; break; }
      }
      if (cut < 0) cut = rest.lastIndexOf(' ', max);
      if (cut <= 0) cut = max;
      out.add(rest.substring(0, cut).trim());
      rest = rest.substring(cut).trim();
    }
    if (!rest.isEmpty()) out.add(rest);
    return out.isEmpty() ? Collections.singletonList("") : out;
  }

  private static int cumulative (List<String> parts, int n) {
    int c = 0;
    for (int i = 0; i < n; i++) c += parts.get(i).length() + 1;
    return c;
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Counters of what happens to photos and files in this process, for the device diagnostics report (no names, ids or
 * contents): sends, kept copies, downloads asked by Telegram X, prefetches, results, and the last problem; and what
 * Telegram X's renderer did with a photo bubble (whether it asked for the picture, why not, whether the read worked),
 * so a blank bubble whose file the engine has on the phone says which step stopped.
 */
public final class FileStats {
  private FileStats () { }

  static final AtomicInteger mediaSends = new AtomicInteger();
  static final AtomicInteger mediaSendNoFile = new AtomicInteger();
  static final AtomicInteger generatedSends = new AtomicInteger();
  static final AtomicInteger sentKept = new AtomicInteger();
  static final AtomicInteger sentKeepFailed = new AtomicInteger();
  static final AtomicInteger photosRemote = new AtomicInteger();
  static final AtomicInteger downloadAsked = new AtomicInteger();
  static final AtomicInteger prefetched = new AtomicInteger();
  static final AtomicInteger downloadsStarted = new AtomicInteger();
  static final AtomicInteger downloadsDone = new AtomicInteger();
  static final AtomicInteger downloadsFailed = new AtomicInteger();
  /** A confirmed send of this phone handed out with its file on the phone (the bubble keeps the same file id). */
  static final AtomicInteger sentRelinked = new AtomicInteger();
  /** A confirmed send whose file is not on the phone (has to come from the server). */
  static final AtomicInteger sentRelinkMissing = new AtomicInteger();
  /** Photo bubbles that asked the image loader for their picture (MediaWrapper.requestImage). */
  static final AtomicInteger photoShown = new AtomicInteger();
  /** Photo bubbles that drew no picture and asked for none; why in photoNotReadyWhy. */
  static final AtomicInteger photoNotReady = new AtomicInteger();
  /** Reads of a message picture from the phone (ImageReader): done, failed (why in imgFailWhy). */
  static final AtomicInteger imgReadOk = new AtomicInteger();
  static final AtomicInteger imgReadFailed = new AtomicInteger();
  /** Decoded pictures bigger than the image cache, kept out of it (ImageBudget.fitsCache). */
  public static final AtomicInteger imgTooBigForCache = new AtomicInteger();
  /** Pictures that reached their bubble already recycled (drawn as nothing): must stay 0. */
  public static final AtomicInteger imgRecycledOnArrival = new AtomicInteger();
  private static final AtomicInteger imgReadsPending = new AtomicInteger();
  private static final java.util.concurrent.ConcurrentHashMap<Object, Long> readsStarted = new java.util.concurrent.ConcurrentHashMap<>();
  private static volatile String lastProblem = "";
  private static volatile String lastSendPath = "";
  private static volatile String photoNotReadyWhy = "";
  private static volatile String imgFailWhy = "";

  /** Telegram X's photo bubble asked for its picture ([ready]) or did not, and why (a short reason, no paths). */
  public static void photoRequest (boolean ready, String whyNot) {
    if (ready) {
      photoShown.incrementAndGet();
    } else {
      photoNotReady.incrementAndGet();
      photoNotReadyWhy = whyNot == null ? "" : whyNot;
    }
  }

  /** A read of a message picture from the phone is queued ([token] identifies it until it ends). */
  public static void imageReadStarted (Object token) {
    if (readsStarted.put(token, System.currentTimeMillis()) == null) imgReadsPending.incrementAndGet();
  }

  /** The read ended: [ok], or failed and why (missing, empty, undecodable WxH, the decoder's exception; no paths). */
  public static void imageReadEnded (Object token, boolean ok, String whyNot) {
    if (token != null && readsStarted.remove(token) != null) imgReadsPending.decrementAndGet();
    if (ok) {
      imgReadOk.incrementAndGet();
    } else {
      imgReadFailed.incrementAndGet();
      imgFailWhy = whyNot == null ? "" : whyNot;
    }
  }

  /** The read was dropped before it ran (the bubble went away): neither done nor failed. */
  public static void imageReadCancelled (Object token) {
    if (token != null && readsStarted.remove(token) != null) imgReadsPending.decrementAndGet();
  }

  /** How long the oldest unfinished picture read has been waiting (a stuck reader leaves every bubble blank). */
  static long oldestReadMs () {
    long now = System.currentTimeMillis(), oldest = 0;
    for (Long at : readsStarted.values()) oldest = Math.max(oldest, now - at);
    return oldest;
  }

  static void note (String problem) {
    lastProblem = problem;
  }

  /** What kind of path a send came from (scheme / app folder / shared storage), never the path itself. */
  static void sendPath (String path) {
    String p = path == null ? "" : path;
    lastSendPath = p.startsWith("content:") ? "content-uri" : p.contains("/Android/data/") || p.startsWith("/data/") ? "app-private" : p.startsWith("/storage/") || p.startsWith("/sdcard/") ? "shared-storage" : p.isEmpty() ? "none" : "other";
  }

  /** JSON object text for the diagnostics report. */
  public static String json () {
    StringBuilder b = new StringBuilder("{");
    Object[][] fields = {
      {"mediaSends", mediaSends}, {"mediaSendNoFile", mediaSendNoFile}, {"generatedSends", generatedSends}, {"sentKept", sentKept},
      {"sentKeepFailed", sentKeepFailed}, {"photosRemote", photosRemote}, {"downloadAsked", downloadAsked}, {"prefetched", prefetched},
      {"downloadsStarted", downloadsStarted}, {"downloadsDone", downloadsDone}, {"downloadsFailed", downloadsFailed},
      {"sentRelinked", sentRelinked}, {"sentRelinkMissing", sentRelinkMissing}, {"photoShown", photoShown}, {"photoNotReady", photoNotReady},
      {"imgReadOk", imgReadOk}, {"imgReadFailed", imgReadFailed}, {"imgReadsPending", imgReadsPending},
      {"imgTooBigForCache", imgTooBigForCache}, {"imgRecycledOnArrival", imgRecycledOnArrival},
    };
    for (Object[] f : fields) b.append('"').append(f[0]).append("\":").append(((AtomicInteger) f[1]).get()).append(',');
    b.append("\"imgReadOldestMs\":").append(oldestReadMs()).append(',');
    b.append("\"photoNotReadyWhy\":\"").append(clean(photoNotReadyWhy)).append("\",\"imgFailWhy\":\"").append(clean(imgFailWhy)).append("\",");
    b.append("\"lastSendPath\":\"").append(lastSendPath).append("\",\"lastProblem\":\"").append(clean(lastProblem)).append("\"}");
    return b.toString();
  }

  private static String clean (String s) {
    return s.replace("\\", "/").replace("\"", "'");
  }

}

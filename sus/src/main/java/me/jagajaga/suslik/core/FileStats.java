/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Counters of what happens to photos and files in this process, for the device diagnostics report (no names, ids or
 * contents): sends, kept copies, downloads asked by Telegram X, prefetches, results, and the last problem.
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
  private static volatile String lastProblem = "";
  private static volatile String lastSendPath = "";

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
    };
    for (Object[] f : fields) b.append('"').append(f[0]).append("\":").append(((AtomicInteger) f[1]).get()).append(',');
    b.append("\"lastSendPath\":\"").append(lastSendPath).append("\",\"lastProblem\":\"").append(lastProblem.replace("\\", "/").replace("\"", "'")).append("\"}");
    return b.toString();
  }

}

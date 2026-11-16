/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** The file name of an exported message: "<chat> 2026-11-16 09.41.md", safe on every file system. Pure (JVM-tested). */
// feature: chat.export
public final class ExportName {
  private ExportName () { }

  public static String of (String chatTitle, int unixDate, String extension) {
    String title = chatTitle == null ? "" : chatTitle.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
    if (title.length() > 60) title = title.substring(0, 60).trim();
    if (title.isEmpty() || title.startsWith(".")) title = "Message";
    String when = new SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(new Date(unixDate * 1000L));
    return title + " " + when + "." + extension;
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Unsent work kept when a sign-in ends by itself (the server answered 401): unsent messages, pin and star changes,
 * drafts, comments, their sync record and the other versions of drafts kept to choose from. They are moved aside
 * under their account, and come back only when the same account (server and `/me`'s account) signs in again. Another
 * account never sees them. Work of a sign-in whose account was never read is kept under "unknown" and never comes
 * back by itself.
 */
final class HeldWork {
  static final String DIR = "suslik-held";
  static final String[] FILES = {Outbox.FILE_NAME, PendingChanges.FILE_NAME, Drafts.FILE_NAME, TextComments.FILE_NAME, DraftSync.FILE_NAME, DraftConflicts.FILE_NAME};

  private HeldWork () { }

  /** The folder name for [account] on [serverUrl]; null when the account isn't known. */
  static String key (String serverUrl, String account) {
    if (serverUrl == null || serverUrl.isEmpty() || account == null || account.isEmpty()) return null;
    try {
      byte[] d = MessageDigest.getInstance("SHA-256").digest((serverUrl + "\n" + account).getBytes(StandardCharsets.UTF_8));
      StringBuilder b = new StringBuilder("a-");
      for (int i = 0; i < 16; i++) b.append(String.format("%02x", d[i] & 0xff));
      return b.toString();
    } catch (NoSuchAlgorithmException e) {
      return null;
    }
  }

  /** Moves the work files out of [dir] under [key] (or a new "unknown" folder). Returns how many were moved. */
  static int hold (File dir, String key) {
    if (dir == null) return 0;
    boolean any = false;
    for (String name : FILES) any |= new File(dir, name).isFile();
    if (!any) return 0;
    File to = new File(new File(dir, DIR), key != null ? key : "unknown-" + System.currentTimeMillis());
    if (to.isDirectory()) {
      // Held before and not yet back: the older copy stays beside this one, never under the same name.
      to = new File(to.getPath() + "-" + System.currentTimeMillis());
    }
    if (!to.isDirectory() && !to.mkdirs()) {
      SusEngine.log("cannot keep unsent work: no folder");
      return 0;
    }
    int moved = 0;
    for (String name : FILES) {
      File f = new File(dir, name);
      if (f.isFile()) {
        if (f.renameTo(new File(to, name))) moved++;
        else SusEngine.log("cannot keep %s", name);
      }
    }
    return moved;
  }

  /**
   * Brings back [key]'s held work into [dir], only where [dir] has no such file (the new sign-in's own wins).
   * Returns how many came back.
   */
  static int restore (File dir, String key) {
    if (dir == null || key == null) return 0;
    File[] held = new File(dir, DIR).listFiles();
    if (held == null) return 0;
    java.util.Arrays.sort(held); // the oldest first: a newer copy (key-<time>) comes after it
    int back = 0;
    for (File from : held) {
      String n = from.getName();
      if (!from.isDirectory() || !(n.equals(key) || n.startsWith(key + "-"))) continue;
      boolean left = false;
      for (String name : FILES) {
        File f = new File(from, name);
        if (!f.isFile()) continue;
        File target = new File(dir, name);
        if (!target.exists() && f.renameTo(target)) back++;
        else left = true;
      }
      if (!left && !from.delete()) SusEngine.log("cannot remove an empty held folder");
    }
    return back;
  }
}

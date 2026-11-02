/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The self-update download (app SusUpdater): progress maths and its text ("12.3 of 29.2 MB · 1.2 MB/s · 15 s left"),
 * resuming an interrupted download with an HTTP range, and checking the result against version.json's size and
 * SHA-256. The gateway serves /app/suslik.apk with Accept-Ranges and ETag = "&lt;sha256&gt;"; the resume sends
 * If-Range with it, so a partial file of an older release is never continued with a newer one.
 */
public final class UpdateDownload {
  private UpdateDownload () { }

  // --- progress ---

  public static float fraction (long done, long total) {
    if (total <= 0 || done <= 0) return 0f;
    return done >= total ? 1f : (float) ((double) done / total);
  }

  /** Whole percent, rounded down: "100 %" only when every byte is there. */
  public static int percent (long done, long total) {
    if (total <= 0 || done <= 0) return 0;
    return done >= total ? 100 : (int) (done * 100 / total);
  }

  private static final double MB = 1024.0 * 1024.0;

  /** Megabytes with one decimal, binary units as Telegram X's Strings.buildSize ("29.2 MB"). */
  public static String size (long bytes, boolean ru) {
    if (bytes < 1024 * 1024) {
      return num(Math.max(0, bytes) / 1024.0, 0, ru) + (ru ? " КБ" : " KB");
    }
    return num(bytes / MB, 1, ru) + (ru ? " МБ" : " MB");
  }

  /** "12.3 of 29.2 MB": both in megabytes, the unit once. */
  public static String progress (long done, long total, boolean ru) {
    if (total <= 0) return size(done, ru);
    return num(Math.max(0, Math.min(done, total)) / MB, 1, ru) + (ru ? " из " : " of ") + size(total, ru);
  }

  public static String speed (double bytesPerSecond, boolean ru) {
    if (bytesPerSecond >= MB) return num(bytesPerSecond / MB, 1, ru) + (ru ? " МБ/с" : " MB/s");
    return num(Math.max(0, bytesPerSecond) / 1024.0, 0, ru) + (ru ? " КБ/с" : " KB/s");
  }

  /** Seconds until done at this speed, -1 when unknown (no speed yet). */
  public static long secondsLeft (long done, long total, double bytesPerSecond) {
    if (total <= 0 || bytesPerSecond <= 0) return -1;
    long rest = Math.max(0, total - done);
    return (long) Math.ceil(rest / bytesPerSecond);
  }

  public static String timeLeft (long seconds, boolean ru) {
    if (seconds < 60) return ru ? "осталось " + seconds + " с" : seconds + " s left";
    long min = (seconds + 30) / 60;
    return ru ? "осталось " + min + " мин" : min + " min left";
  }

  /** The row's and notification's line while downloading. Speed and time left only once there is a speed. */
  public static String line (long done, long total, double bytesPerSecond, boolean ru) {
    StringBuilder b = new StringBuilder(progress(done, total, ru));
    long left = secondsLeft(done, total, bytesPerSecond);
    if (left >= 0 && done < total) {
      b.append(" · ").append(speed(bytesPerSecond, ru)).append(" · ").append(timeLeft(left, ru));
    }
    return b.toString();
  }

  private static String num (double v, int decimals, boolean ru) {
    String s = String.format(Locale.ROOT, "%." + decimals + "f", v);
    return ru ? s.replace('.', ',') : s;
  }

  /** Speed over the last few seconds (a sliding window), so a stall shows at once and a burst does not linger. */
  public static final class Speed {
    private static final long WINDOW_MS = 3000;
    private final ArrayDeque<long[]> samples = new ArrayDeque<>();

    public void reset () {
      samples.clear();
    }

    public void add (long nowMs, long done) {
      samples.addLast(new long[] {nowMs, done});
      while (samples.size() > 2 && nowMs - samples.peekFirst()[0] > WINDOW_MS) samples.removeFirst();
    }

    /** 0 until two samples at least 300 ms apart. */
    public double bytesPerSecond () {
      if (samples.size() < 2) return 0;
      long[] a = samples.peekFirst(), z = samples.peekLast();
      long ms = z[0] - a[0];
      if (ms < 300) return 0;
      return Math.max(0, z[1] - a[1]) * 1000.0 / ms;
    }
  }

  // --- resume ---

  /** Where to continue from a partial file: its length if it is a proper prefix of the expected file, else 0. */
  public static long resumeOffset (long partialLength, long expectedSize) {
    if (partialLength <= 0) return 0;
    if (expectedSize > 0 && partialLength >= expectedSize) return 0; // complete but failed the check, or another file
    return partialLength;
  }

  private static final Pattern CONTENT_RANGE = Pattern.compile("^bytes (\\d+)-(\\d+)/(\\d+|\\*)$");

  /**
   * Where the server's answer starts in the file: the requested offset for a 206 whose Content-Range starts there
   * (and, when known, whose total is the expected size); 0 for a 200 (whole file: the server has no ranges, or
   * If-Range said the file changed); -1 for anything else (an error, or a range we did not ask for).
   */
  public static long acceptedOffset (int httpCode, String contentRange, long requested, long expectedSize) {
    if (httpCode == 200) return 0;
    if (httpCode != 206 || contentRange == null) return -1;
    Matcher m = CONTENT_RANGE.matcher(contentRange.trim());
    if (!m.matches()) return -1;
    long start = Long.parseLong(m.group(1));
    if (start != requested) return -1;
    if (expectedSize > 0 && !"*".equals(m.group(3)) && Long.parseLong(m.group(3)) != expectedSize) return -1;
    return start;
  }

  /** Null when the file is the published one, else why not (it is then deleted and downloaded afresh). */
  public static String verify (long size, String sha256, long expectedSize, String expectedSha256) {
    if (expectedSize > 0 && size != expectedSize) return "size " + size + " instead of " + expectedSize;
    if (expectedSha256 != null && !expectedSha256.isEmpty() && !expectedSha256.equalsIgnoreCase(sha256)) return "checksum mismatch";
    return null;
  }

  // --- the download ---

  public interface Listener {
    /** Called at most every 200 ms and once at the end, on the download thread. */
    void onProgress (long done, long total, double bytesPerSecond);
  }

  /** Cancelled by the user: the partial file is deleted. */
  public static final class Cancelled extends IOException {
    public Cancelled () {
      super("cancelled");
    }
  }

  /** Demo / test knobs. */
  public static final class Options {
    /** Slow the download to this many bytes per second (the emulator capture shows it mid-way). 0 = as fast as it goes. */
    public long throttleBytesPerSecond;
    /** Cut the connection after this many bytes of the file (a failure to resume from). 0 = never. */
    public long failAtBytes;
  }

  /** What the last run did, for logs and tests. */
  public static final class Report {
    public long resumedFrom;
    public int httpCode;
    public String sha256;
  }

  /**
   * Downloads {@code url} into {@code partial}, continuing it when it holds a prefix, and verifies it.
   * Throws on failure (the partial file stays for a retry, except after a failed check or a cancel).
   */
  public static Report run (String url, File partial, long expectedSize, String expectedSha256, Listener listener,
                            AtomicBoolean cancel, Options options) throws IOException {
    Options o = options != null ? options : new Options();
    Report report = new Report();
    long offset = resumeOffset(partial.exists() ? partial.length() : 0, expectedSize);
    if (offset == 0 && partial.exists() && !partial.delete()) throw new IOException("cannot delete " + partial);
    MessageDigest digest = sha256();
    if (offset > 0) hashPrefix(partial, offset, digest);

    HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
    conn.setConnectTimeout(15000);
    conn.setReadTimeout(30000);
    conn.setRequestProperty("Accept-Encoding", "identity");
    if (offset > 0) {
      conn.setRequestProperty("Range", "bytes=" + offset + "-");
      if (expectedSha256 != null && !expectedSha256.isEmpty()) conn.setRequestProperty("If-Range", "\"" + expectedSha256.toLowerCase(Locale.ROOT) + "\"");
    }
    try {
      int code = conn.getResponseCode();
      report.httpCode = code;
      long start = offset > 0 ? acceptedOffset(code, conn.getHeaderField("Content-Range"), offset, expectedSize) : (code == 200 ? 0 : -1);
      if (start < 0) throw new IOException("HTTP " + code);
      if (start == 0 && offset > 0) { // whole file after all: start over
        digest.reset();
        offset = 0;
      }
      report.resumedFrom = offset;
      long length = conn.getContentLengthLong();
      long total = expectedSize > 0 ? expectedSize : (length > 0 ? offset + length : -1);

      Speed speed = new Speed();
      long done = offset;
      long t0 = System.currentTimeMillis(), lastReport = 0;
      speed.add(t0, done);
      if (listener != null) listener.onProgress(done, total, 0);
      try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(partial, offset > 0)) {
        byte[] buf = new byte[o.throttleBytesPerSecond > 0 ? 16384 : 65536];
        int n;
        while ((n = in.read(buf)) > 0) {
          if (cancel != null && cancel.get()) throw new Cancelled();
          if (expectedSize > 0 && done + n > expectedSize) throw new IOException("longer than " + expectedSize + " bytes");
          digest.update(buf, 0, n);
          out.write(buf, 0, n);
          done += n;
          if (o.failAtBytes > 0 && done >= o.failAtBytes) {
            o.failAtBytes = 0; // once
            throw new IOException("connection cut (demo)");
          }
          long now = System.currentTimeMillis();
          if (o.throttleBytesPerSecond > 0) {
            long due = t0 + (done - offset) * 1000 / o.throttleBytesPerSecond;
            if (due > now) {
              try {
                Thread.sleep(due - now);
              } catch (InterruptedException e) {
                throw new Cancelled();
              }
              now = System.currentTimeMillis();
            }
          }
          speed.add(now, done);
          if (listener != null && now - lastReport >= 200) {
            lastReport = now;
            listener.onProgress(done, total, speed.bytesPerSecond());
          }
        }
      }
      if (cancel != null && cancel.get()) throw new Cancelled();
      report.sha256 = hex(digest.digest());
      String wrong = verify(partial.length(), report.sha256, expectedSize, expectedSha256);
      if (wrong != null) {
        //noinspection ResultOfMethodCallIgnored
        partial.delete();
        throw new IOException(wrong);
      }
      if (listener != null) listener.onProgress(done, total > 0 ? total : done, 0);
      return report;
    } catch (Cancelled c) {
      //noinspection ResultOfMethodCallIgnored
      partial.delete();
      throw c;
    } finally {
      conn.disconnect();
    }
  }

  private static MessageDigest sha256 () throws IOException {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IOException(e);
    }
  }

  private static void hashPrefix (File f, long length, MessageDigest digest) throws IOException {
    try (InputStream in = new FileInputStream(f)) {
      byte[] buf = new byte[65536];
      long left = length;
      int n;
      while (left > 0 && (n = in.read(buf, 0, (int) Math.min(buf.length, left))) > 0) {
        digest.update(buf, 0, n);
        left -= n;
      }
      if (left > 0) throw new IOException("partial file shorter than " + length);
    }
    if (f.length() > length) { // a torn last write: drop the tail
      try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
        raf.setLength(length);
      }
    }
  }

  static String hex (byte[] bytes) {
    StringBuilder b = new StringBuilder(bytes.length * 2);
    for (byte x : bytes) b.append(String.format(Locale.ROOT, "%02x", x));
    return b.toString();
  }
}

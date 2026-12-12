// SPDX-License-Identifier: GPL-3.0-or-later
package me.jagajaga.suslik.core;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * A voice sample on the phone (a voice's, a meeting speaker's): fetched with the app's own HTTP client and the sign-in's
 * headers into a file, which the player and the waveform both read. Android's media player never goes to the network
 * for a sample: its own HTTP stack failed on a phone without a request reaching the server and without saying why.
 * A failure here has a reason in plain words ("the server says: no clips for this voice (404)"), shown to the user.
 */
public final class SampleFiles {
  private SampleFiles() {}

  /** A fetched sample: its file, or why there is none. */
  public static final class Got {
    public final File file;
    public final String reason;

    private Got(File file, String reason) {
      this.file = file;
      this.reason = reason;
    }

    public static Got ready(File file) { return new Got(file, null); }
    public static Got failed(String reason) { return new Got(null, reason); }
    public boolean ok() { return file != null; }
    @Override public String toString() { return ok() ? "ready " + file : "failed: " + reason; }
  }

  /** A sample is built on the server on first ask: several seconds for a voice heard in many meetings. */
  public static final OkHttpClient CLIENT = new OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .callTimeout(90, TimeUnit.SECONDS)
    .addNetworkInterceptor(new RedirectBodies())
    .build();

  /** A file fetched this long ago is used again (the sheet's waveform and its play button, a second tap). */
  public static final long FRESH_MS = 10 * 60_000L;

  private static final ExecutorService WORKER = Executors.newFixedThreadPool(2, r -> {
    Thread t = new Thread(r, "Suslik sample");
    t.setDaemon(true);
    return t;
  });
  private static final Map<String, Object[]> FETCHED = new HashMap<>(); // url -> {File, Long fetchedAt}
  private static final Map<String, List<Consumer<Got>>> PENDING = new HashMap<>();

  /** "Can't play the sample: reason". */
  public static String message(String reason) {
    return "Can't play the sample: " + reason;
  }

  /** {@link #get(File, String, Map, Consumer, Consumer, OkHttpClient, LongSupplier)} with the app's client and clock. */
  public static void get(File dir, String url, Map<String, String> headers, Consumer<Runnable> post, Consumer<Got> done) {
    get(dir, url, headers, post, done, CLIENT, System::currentTimeMillis);
  }

  /**
   * The sample at {@code url} as a file in {@code dir}, then {@code done} through {@code post} (the main thread). Asks
   * made while it is on its way wait for the same answer: one request for the waveform and the player.
   */
  public static void get(File dir, String url, Map<String, String> headers, Consumer<Runnable> post, Consumer<Got> done,
                         OkHttpClient http, LongSupplier now) {
    synchronized (SampleFiles.class) {
      Object[] f = FETCHED.get(url);
      if (f != null && now.getAsLong() - (Long) f[1] < FRESH_MS && ((File) f[0]).isFile()) {
        Got got = Got.ready((File) f[0]);
        post.accept(() -> done.accept(got));
        return;
      }
      List<Consumer<Got>> waiting = PENDING.get(url);
      if (waiting != null) {
        waiting.add(done);
        return;
      }
      waiting = new ArrayList<>();
      waiting.add(done);
      PENDING.put(url, waiting);
    }
    WORKER.execute(() -> {
      Got got = fetch(http, url, headers, new File(dir, name(url)));
      List<Consumer<Got>> waiting;
      synchronized (SampleFiles.class) {
        if (got.ok()) FETCHED.put(url, new Object[] {got.file, now.getAsLong()});
        waiting = PENDING.remove(url);
      }
      post.accept(() -> { for (Consumer<Got> c : waiting) c.accept(got); });
    });
  }

  /** A file name for {@code url}: its hash (the server and path stay out of the cache's names). */
  public static String name(String url) {
    try {
      byte[] d = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
      StringBuilder b = new StringBuilder();
      for (int i = 0; i < 12; i++) b.append(String.format("%02x", d[i]));
      return b.append(".audio").toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Fetches {@code url} into {@code dest} (whole, then renamed into place); the reason in words when it can't. */
  public static Got fetch(OkHttpClient http, String url, Map<String, String> headers, File dest) {
    Request req;
    try {
      Request.Builder b = new Request.Builder().url(url);
      for (Map.Entry<String, String> h : headers.entrySet()) b.header(h.getKey(), h.getValue());
      req = b.build();
    } catch (IllegalArgumentException e) {
      return Got.failed("the server address is not valid");
    }
    try (Response resp = http.newCall(req).execute()) {
      ResponseBody body = resp.body();
      String type = resp.header("Content-Type", "");
      if (!resp.isSuccessful()) return Got.failed(httpReason(resp.code(), body == null ? "" : body.string()));
      if (!type.startsWith("audio/") && !type.startsWith("application/octet-stream")) {
        String t = type.split(";", 2)[0].trim();
        return Got.failed("the server sent " + (t.isEmpty() ? "something else" : t) + ", not audio");
      }
      File parent = dest.getAbsoluteFile().getParentFile();
      if (parent != null) parent.mkdirs();
      File tmp = new File(parent, dest.getName() + ".part");
      long n = 0;
      if (body != null) {
        try (InputStream in = body.byteStream(); OutputStream out = Files.newOutputStream(tmp.toPath())) {
          byte[] buf = new byte[16384];
          for (int r; (r = in.read(buf)) > 0; ) {
            out.write(buf, 0, r);
            n += r;
          }
        }
      }
      if (n <= 0) {
        tmp.delete();
        return Got.failed("the server sent no audio");
      }
      if (!tmp.renameTo(dest)) {
        tmp.delete();
        return Got.failed("the phone could not save it");
      }
      return Got.ready(dest);
    } catch (InterruptedIOException e) {
      return Got.failed("the server took too long to answer");
    } catch (UnknownHostException e) {
      return Got.failed("can't reach the server (no network?)");
    } catch (IOException e) {
      return Got.failed("can't reach the server (" + e.getClass().getSimpleName() + ")");
    }
  }

  private static final Pattern DETAIL = Pattern.compile("\"detail\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

  /** The server's own words when it gave some ({"detail": "no clips for this voice"}), else what the status means. */
  public static String httpReason(int code, String body) {
    Matcher m = DETAIL.matcher(body == null ? "" : body);
    String detail = m.find() ? m.group(1).replace("\\\"", "\"").trim() : "";
    if (code == 401 || code == 403) return "the server refused this sign-in (" + code + ")";
    if (!detail.isEmpty()) return "the server says: " + detail + " (" + code + ")";
    if (code == 404) return "the server has no sample for this voice (404)";
    if (code >= 500) return "the server failed to make it (" + code + ")";
    return "the server answered " + code;
  }

  /** A player error in words (MediaPlayer's what and extra), for a file that arrived but does not play. */
  public static String playerReason(int what, int extra) {
    switch (extra) {
      case -1010: return "this phone can't play this kind of audio";
      case -1007: return "the audio file is damaged";
      case -1004: return "the phone could not read the audio file";
      case -110: return "the player timed out";
      default: return what == 100 ? "the phone's media service stopped" : "the phone's player failed (" + what + ", " + extra + ")";
    }
  }
}

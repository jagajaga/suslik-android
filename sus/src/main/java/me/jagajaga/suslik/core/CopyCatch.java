/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The device's catch of a copy's sign-in (design H3): rclone's own client sends the browser back to
 * http://localhost:53682/, so the device holds that port on both loopback addresses, 127.0.0.1 and ::1, BEFORE the
 * browser opens; when it can't (another app holds it), the sign-in does not start ([open] throws). One GET of "/" whose
 * state is the sign-in's own ([BackupCopies.caught]) is answered with a short page, the listeners close, and [Done] gets
 * the address to send to …/signin/input. Anything else is answered 404 and ignored. Nothing is logged: the query holds
 * the provider's code. Closes itself after ten minutes.
 */
// feature: settings.backups
public final class CopyCatch implements Closeable {
  public interface Done {
    /** The full redirect address (with the host the request came to); on the listener's thread. */
    void caught (String redirect);
  }

  static final int WAIT_MS = 10 * 60 * 1000;

  private final List<ServerSocket> servers;
  private final AtomicBoolean closed = new AtomicBoolean();

  private CopyCatch (List<ServerSocket> servers) {
    this.servers = servers;
  }

  /** Holds [BackupCopies.PORT] on 127.0.0.1 and ::1; an IOException (nothing held) when either is taken. */
  public static CopyCatch open () throws IOException {
    return open(BackupCopies.PORT);
  }

  static CopyCatch open (int port) throws IOException {
    List<ServerSocket> held = new ArrayList<>();
    try {
      held.add(bind(InetAddress.getByName("127.0.0.1"), port));
      // ::1 too (a browser may resolve localhost there first); a device with no IPv6 loopback has no ::1 to take
      InetAddress v6 = InetAddress.getByName("::1");
      if (hasAddress(v6)) held.add(bind(v6, port));
    } catch (IOException e) {
      for (ServerSocket s : held) closeQuietly(s);
      throw e;
    }
    return new CopyCatch(Collections.unmodifiableList(held));
  }

  /** The ports held (the tests' check that both addresses are taken). */
  List<ServerSocket> servers () {
    return servers;
  }

  private static ServerSocket bind (InetAddress at, int port) throws IOException {
    ServerSocket s = new ServerSocket();
    try {
      s.setReuseAddress(true); // a port in TIME_WAIT after the last catch; never another listener's (Linux refuses that)
      s.bind(new java.net.InetSocketAddress(at, port), 4);
      s.setSoTimeout(WAIT_MS);
      return s;
    } catch (IOException e) {
      closeQuietly(s);
      throw e;
    }
  }

  private static boolean hasAddress (InetAddress a) {
    try (ServerSocket probe = new ServerSocket(0, 1, a)) {
      return probe.getLocalPort() > 0;
    } catch (IOException e) {
      return false;
    }
  }

  /** Listens for the sign-in whose state is [state]; [done] runs once, for its answer. */
  public void expect (String state, Done done) {
    for (ServerSocket s : servers) {
      Thread t = new Thread(() -> serve(s, state, done), "sus-copy-catch");
      t.setDaemon(true);
      t.start();
    }
  }

  @Override
  public void close () {
    if (!closed.compareAndSet(false, true)) return;
    for (ServerSocket s : servers) closeQuietly(s);
  }

  public boolean isClosed () {
    return closed.get();
  }

  private void serve (ServerSocket server, String state, Done done) {
    try {
      while (!closed.get()) {
        String redirect;
        try (Socket s = server.accept()) {
          redirect = answer(s, state);
        } catch (IOException e) {
          if (server.isClosed()) return;
          if (e instanceof java.net.SocketTimeoutException) {
            close();
            return;
          }
          continue;
        }
        if (redirect != null && closed.compareAndSet(false, true)) {
          for (ServerSocket other : servers) closeQuietly(other);
          done.caught(redirect);
          return;
        }
      }
    } finally {
      if (closed.get()) closeQuietly(server);
    }
  }

  /** Reads one request, answers it; the redirect to send on when it is the sign-in's answer, else null. */
  private static String answer (Socket s, String state) throws IOException {
    s.setSoTimeout(5000);
    BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
    String line = in.readLine();
    String host = "";
    for (int i = 0; i < 100; i++) { // the headers, up to the empty line: only Host is kept
      String h = in.readLine();
      if (h == null || h.isEmpty()) break;
      if (h.toLowerCase(Locale.ROOT).startsWith("host:")) host = h.substring(5).trim();
    }
    String query = BackupCopies.caught(line, state);
    OutputStream out = s.getOutputStream();
    byte[] body = query == null ? new byte[0] : Connect.loopbackPage(BackupCopies.DONE, "You can close this page.", "Back to Suslik");
    String head = (query == null ? "HTTP/1.1 404 Not Found\r\n" : "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n")
      + "Content-Length: " + body.length + "\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n";
    out.write(head.getBytes(StandardCharsets.ISO_8859_1));
    out.write(body);
    out.flush();
    return query == null ? null : BackupCopies.redirect(host, query);
  }

  private static void closeQuietly (ServerSocket s) {
    try {
      s.close();
    } catch (IOException ignored) {
      // closing
    }
  }
}

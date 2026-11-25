/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.tool.UI
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.charset.StandardCharsets

/**
 * Google's sign-in comes back to the phone itself: a one-off listener on 127.0.0.1 (a random port; a Google OAuth
 * client of type Desktop allows any loopback port). The browser is sent to http://127.0.0.1:<port>/?code=…&state=…
 * after the consent; the page it gets says to go back to Suslik, and [onResult] gets the code, on the main thread,
 * only when the state is the sign-in's own ([expect]). Another state is answered and ignored; it stops after one
 * result, [close], or ten minutes. Nothing is logged: the code goes straight to the server.
 */
// feature: connect.google
class SusLoopback(private val onResult: (Connect.Redirect) -> Unit) {
  private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
  @Volatile private var expected: String? = null
  @Volatile private var closed = false

  val port: Int get() = server.localPort
  val redirectUri: String get() = Connect.redirectUri(port)

  init {
    server.soTimeout = 10 * 60 * 1000
    Thread({ serve() }, "sus-loopback").apply { isDaemon = true }.start()
  }

  /** The sign-in's state (from its Google link): only a redirect with it counts. */
  fun expect(state: String) {
    expected = state
  }

  fun close() {
    closed = true
    runCatching { server.close() }
  }

  private fun serve() {
    try {
      while (!closed) {
        val s = server.accept()
        val r = runCatching { answer(s) }.getOrNull()
        if (r != null && (r.kind == Connect.Redirect.Kind.CODE || r.kind == Connect.Redirect.Kind.ERROR)) {
          close()
          UI.post { onResult(r) }
          return
        }
      }
    } catch (e: SocketException) {
      // closed
    } catch (e: java.io.IOException) {
      // ten minutes without a redirect
    } finally {
      close()
    }
  }

  private fun answer(s: Socket): Connect.Redirect = s.use {
    it.soTimeout = 5000
    val reader = BufferedReader(InputStreamReader(it.getInputStream(), StandardCharsets.ISO_8859_1))
    val line = reader.readLine()
    while (true) { // the headers: read up to the empty line, nothing kept
      val h = reader.readLine() ?: break
      if (h.isEmpty()) break
    }
    val r = Connect.redirect(line, expected)
    val body = when (r.kind) {
      Connect.Redirect.Kind.CODE -> Connect.loopbackPage(tr("Google said yes", "Google разрешил"),
        tr("You can go back to Suslik: it finishes linking the account.", "Можно вернуться в Суслик: он закончит привязку аккаунта."),
        tr("Back to Suslik", "Вернуться в Суслик"))
      Connect.Redirect.Kind.ERROR -> Connect.loopbackPage(tr("Not linked", "Не привязано"),
        tr("Google did not give access. You can go back to Suslik and try again.", "Google не дал доступ. Вернитесь в Суслик и попробуйте снова."),
        tr("Back to Suslik", "Вернуться в Суслик"))
      Connect.Redirect.Kind.WRONG_STATE -> Connect.loopbackPage(tr("This link is old", "Эта ссылка устарела"),
        tr("It belongs to another sign-in. Go back to Suslik and start again.", "Она от другого входа. Вернитесь в Суслик и начните снова."),
        tr("Back to Suslik", "Вернуться в Суслик"))
      Connect.Redirect.Kind.OTHER -> null
    }
    val out = it.getOutputStream()
    val head = if (body != null) "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\n"
      else "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n"
    out.write((head + "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n").toByteArray(StandardCharsets.ISO_8859_1))
    if (body != null) out.write(body)
    out.flush()
    r
  }
}

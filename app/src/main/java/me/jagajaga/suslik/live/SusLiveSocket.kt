/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.live

import me.jagajaga.suslik.core.LiveSession
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * The gateway's live socket (`/api/v1/live`) over OkHttp, for [LiveSession]: text frames only. There is no way to send
 * bytes through it (LiveSession.Socket has one method, send(String)); the no-audio guard (LiveNoAudioGuardTest) also
 * fails if this file ever names ByteString.
 */
class SusLiveSocket(private val server: String, private val token: String) : LiveSession.Connector {
  override fun connect(link: LiveSession.Link): LiveSession.Socket {
    val base = server.trimEnd('/')
    val ws = (if (base.startsWith("https")) "wss" else "ws") + base.substring(base.indexOf(':')) + "/api/v1/live"
    val req = Request.Builder().url(ws).header("Authorization", "Bearer $token").build()
    val socket = HTTP.newWebSocket(req, object : WebSocketListener() {
      override fun onOpen(webSocket: WebSocket, response: Response) = link.onOpen()
      override fun onMessage(webSocket: WebSocket, text: String) = link.onText(text)
      override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(1000, null)
      }
      override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = link.onClosed(code, reason)
      override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        // 401 before the upgrade: signed out (no retrying); 403: not the owner's account.
        val code = when (response?.code) { 401 -> 4401; 403 -> 4403; 501 -> 4501; else -> 1006 }
        link.onClosed(code, t.message ?: "failed")
      }
    })
    return object : LiveSession.Socket {
      override fun send(text: String): Boolean = socket.send(text)
      override fun close() { socket.close(1000, null) }
    }
  }

  private companion object {
    val HTTP: OkHttpClient = OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(0, TimeUnit.SECONDS)
      // A pong missing by the next ping fails the socket (OkHttp): a dead connection is noticed within 10-20 s even
      // when nothing else is said (LiveSession's own check needs a segment or a request waiting for an answer).
      .pingInterval(10, TimeUnit.SECONDS)
      .build()
  }
}

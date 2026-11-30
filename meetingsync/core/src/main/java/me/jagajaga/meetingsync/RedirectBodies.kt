/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.meetingsync

import okhttp3.Interceptor
import okhttp3.Response
import java.net.ProtocolException

/**
 * Keeps the body of a signed-in request (a recording upload, a person or voice change) on the host it was made for,
 * as the engine's `RedirectBodies` does for chats. A network interceptor: it sees every request OkHttp is about to
 * send, redirects included. A refused redirect fails the call like a lost connection, so the work is kept and retried.
 */
internal class RedirectBodies : Interceptor {
    class Refused : ProtocolException("The server sent this request to another address")

    override fun intercept(chain: Interceptor.Chain): Response {
        val first = chain.call().request()
        val now = chain.request()
        val body = now.body
        if (body != null && body.contentLength() != 0L && first.header("Authorization") != null &&
            first.url.host != now.url.host) throw Refused()
        return chain.proceed(now)
    }
}

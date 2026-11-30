/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.io.IOException;
import java.net.ProtocolException;

import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Keeps the body of a signed-in request on the host it was made for. Added as a <b>network</b> interceptor, so it sees
 * every request OkHttp is about to send, redirects included. Redirects that carry no body, and all those on the same
 * host, are followed as before (OkHttp itself takes the login off one to another host).
 */
final class RedirectBodies implements Interceptor {
  /**
   * A redirect was not followed, or its answer not used. The request did not succeed: it counts as no answer, so it is
   * kept and can be tried again. (A ProtocolException: OkHttp does not try it again on its own.)
   */
  static final class Refused extends ProtocolException {
    Refused () {
      super("The server sent this request to another address");
    }
  }

  @Override
  public Response intercept (Chain chain) throws IOException {
    Request first = chain.call().request(), now = chain.request();
    RequestBody body = now.body();
    if (body != null && body.contentLength() != 0 && first.header("Authorization") != null && !sameHost(first, now)) throw new Refused();
    return chain.proceed(now);
  }

  static boolean sameHost (Request a, Request b) {
    return a.url().host().equals(b.url().host());
  }
}

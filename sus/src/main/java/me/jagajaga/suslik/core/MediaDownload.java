/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Public gallery GETs. No gateway credentials, cookies, proxy DNS or automatic redirects. */
public final class MediaDownload {
  private MediaDownload () {}

  private static final OkHttpClient CLIENT = client(Dns.SYSTEM).build();

  public static Response open (String url) throws IOException {
    return CLIENT.newCall(new Request.Builder().url(url).build()).execute();
  }

  static OkHttpClient.Builder client (Dns resolver) {
    return new OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)
      .callTimeout(25, TimeUnit.SECONDS).addInterceptor(MediaDownload::fetch)
      .dns(host -> {
        List<InetAddress> addresses = resolver.lookup(host);
        for (InetAddress ip : addresses) {
          if (!isPublic(ip)) throw new UnknownHostException("Private gallery destination");
        }
        return addresses;
      });
  }

  // An application interceptor keeps all hops inside the original call timeout.
  private static Response fetch (Interceptor.Chain chain) throws IOException {
    HttpUrl url = chain.request().url();
    for (int hop = 0; hop <= 3; hop++) {
      if (url == null || CardMedia.https(url.toString()).isEmpty()) throw new IOException("Invalid media URL");
      Response response = chain.proceed(new Request.Builder().url(url).build());
      if (!response.isRedirect()) return response;
      try (Response redirect = response) {
        String location = redirect.header("Location");
        url = location == null ? null : url.resolve(location);
      }
    }
    throw new IOException("Too many media redirects");
  }

  private static boolean isPublic (InetAddress ip) {
    if (ip.isAnyLocalAddress() || ip.isLoopbackAddress() || ip.isLinkLocalAddress() ||
        ip.isSiteLocalAddress() || ip.isMulticastAddress()) return false;
    byte[] bytes = ip.getAddress();
    int a = bytes[0] & 255, b = bytes[1] & 255, c = bytes[2] & 255;
    if (bytes.length == 16) {
      // Global unicast only. Exclude transition and documentation networks.
      return (a & 0xe0) == 0x20 && !(a == 0x20 && (b == 2 ||
        (b == 1 && (c < 2 || (c == 0x0d && (bytes[3] & 255) == 0xb8)))));
    }
    return a != 0 && a < 224 && !(a == 100 && b >= 64 && b <= 127) &&
      !(a == 192 && ((b == 0 && (c == 0 || c == 2)) || (b == 88 && c == 99))) &&
      !(a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100))) &&
      !(a == 203 && b == 0 && c == 113);
  }
}

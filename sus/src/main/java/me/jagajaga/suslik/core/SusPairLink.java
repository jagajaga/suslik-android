/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The setup link that pairs this phone with a server:
 * <pre>
 *   suslik://pair?server=&lt;url-encoded https URL&gt;&amp;code=&lt;pair code&gt;
 *   https://&lt;server&gt;/pair?code=&lt;pair code&gt;     the landing link (what the QR encodes); its server is its origin
 * </pre>
 * Kept apart from {@link SusLink}, whose parse returns null for both.
 */
// feature: auth.pair
public final class SusPairLink {
  /** The {@link #server} of the demo account. */
  public static final String DEMO = "demo";

  /** Where the link came from: a pasted one is the user's own act, an opened one comes from another app. */
  public enum Source {
    PASTED, OPENED;

    public boolean needsConfirmation () {
      return this == OPENED;
    }
  }

  private static final Pattern APP_LINK = Pattern.compile("suslik://pair\\?\\S*", Pattern.CASE_INSENSITIVE);
  private static final Pattern LANDING_LINK = Pattern.compile("https://[^\\s/?#]+/pair\\?(?=(?:\\S*&)?code=)\\S*", Pattern.CASE_INSENSITIVE);
  private static final Pattern CODE = Pattern.compile("[ABCDEFGHJKMNPQRSTUVWXYZ23456789]{8}");

  /** {@code https://host[:port][/path]} with no trailing slash, or {@link #DEMO}. */
  public final String server;
  /** Eight symbols of {@code ABCDEFGHJKMNPQRSTUVWXYZ23456789}. */
  public final String code;

  private SusPairLink (String server, String code) {
    this.server = server;
    this.code = code;
  }

  public static boolean looksLikePairLink (String text) {
    return text != null && (text.toLowerCase(Locale.ROOT).contains("suslik://pair") || LANDING_LINK.matcher(text).find());
  }

  /** The first valid pair link in {@code text}, or null. */
  public static SusPairLink parse (String text) {
    if (text == null) {
      return null;
    }
    Matcher app = APP_LINK.matcher(text);
    if (app.find()) {
      String token = unwrap(app.group());
      String query = token.substring(token.indexOf('?') + 1);
      String server = param(query, "server");
      String code = cleanCode(param(query, "code"));
      String normalized = server != null ? normalizeServer(server) : null;
      return normalized != null && code != null ? new SusPairLink(normalized, code) : null;
    }
    Matcher landing = LANDING_LINK.matcher(text);
    if (landing.find()) {
      String token = unwrap(landing.group());
      String code = cleanCode(param(token.substring(token.indexOf('?') + 1), "code"));
      String origin = token.substring(0, token.indexOf("/pair?"));
      String normalized = normalizeServer(origin);
      return normalized != null && code != null ? new SusPairLink(normalized, code) : null;
    }
    return null;
  }

  /**
   * The host (with port) to show, or "demo": the server's authority without its path, as the signed-in host is shown
   * (SusLoginController.hostOf), so a link and the app name a server the same way.
   */
  public String host () {
    if (!server.startsWith("https://")) return server;
    String rest = server.substring("https://".length());
    int slash = rest.indexOf('/');
    return slash < 0 ? rest : rest.substring(0, slash);
  }

  /** The contract string, with the server URL-encoded. */
  public String toUri () {
    return "suslik://pair?server=" + URLEncoder.encode(server, StandardCharsets.UTF_8) + "&code=" + code;
  }

  @Override
  public String toString () {
    return "SusPairLink{server=" + server + "}";
  }

  /** Drops the punctuation and brackets a messenger or sentence leaves after a link. */
  private static String unwrap (String token) {
    int end = token.length();
    while (end > 0 && ".,;:!?)]}>\"'".indexOf(token.charAt(end - 1)) >= 0) {
      end--;
    }
    return token.substring(0, end);
  }

  private static String param (String query, String name) {
    for (String pair : query.split("&")) {
      int eq = pair.indexOf('=');
      if (eq > 0 && pair.substring(0, eq).equalsIgnoreCase(name)) {
        try {
          return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
          return null;
        }
      }
    }
    return null;
  }

  private static String cleanCode (String raw) {
    if (raw == null) {
      return null;
    }
    String code = raw.toUpperCase(Locale.ROOT).replace(" ", "").replace("-", "");
    return CODE.matcher(code).matches() ? code : null;
  }

  private static String normalizeServer (String raw) {
    String s = raw.trim();
    if (s.equalsIgnoreCase(DEMO)) {
      return DEMO;
    }
    try {
      URI uri = new URI(s);
      if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isEmpty()
        || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
        return null;
      }
      String path = uri.getRawPath() == null ? "" : uri.getRawPath();
      while (path.endsWith("/")) {
        path = path.substring(0, path.length() - 1);
      }
      return "https://" + uri.getRawAuthority().toLowerCase(java.util.Locale.ROOT) + path;
    } catch (URISyntaxException e) {
      return null;
    }
  }
}

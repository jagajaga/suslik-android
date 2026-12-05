/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.regex.Pattern;

/**
 * Why something failed, in plain words: the one way a failure reaches a toast or a line. The server's own sentence is
 * shown when it is one ("Several people have this name: pick one"); anything raw (an HTTP code, an exception's text, a
 * class name, JSON, an HTML error page, OkHttp's "Unable to resolve host") becomes a reason he can act on, by what
 * happened: "The server didn't answer. Try again in a minute." The guard {@code PlainReasonGuardTest} fails on a toast
 * that shows an exception's message, a "?" fallback or an "HTTP " text anywhere else.
 */
public final class PlainReason {
  private PlainReason () { }

  public static final String OFFLINE = "Can't reach your server. Check the connection and try again.";
  public static final String TIMEOUT = "Your server didn't answer in time. Try again in a minute.";
  public static final String SERVER_DOWN = "The server didn't answer. Try again in a minute.";
  public static final String SIGNED_OUT = "You're signed out. Sign in again.";
  public static final String NOT_ALLOWED = "Your server doesn't allow this.";
  public static final String GONE = "Your server doesn't have this any more.";
  public static final String CHANGED = "This changed in the meantime. Reload and try again.";
  public static final String TOO_BIG = "This is too big for your server.";
  public static final String BUSY = "Your server is busy. Try again in a minute.";
  public static final String REFUSED = "Your server refused this.";
  public static final String UNREADABLE = "Your server's answer couldn't be read. Updating the app may help.";
  public static final String NO_APP = "No app on this phone can open it.";
  public static final String FAILED = "That didn't work. Try again.";

  /** Text that is not a sentence for him: a code, an exception, a class or package name, JSON or HTML. */
  private static final Pattern RAW = Pattern.compile(
    "^\\s*(HTTP\\s*\\d|Error\\s*\\d|Network error|Bad response|status \\d)"
      + "|\\b[A-Z][A-Za-z]*(Exception|Error)\\b"
      + "|\\b(java|javax|android|okhttp3|okio|org\\.json|kotlin)\\.[a-z]"
      + "|^\\s*[{\\[<]"
      + "|Unable to resolve host|failed to connect|timed? ?out\\b|Connection reset|Broken pipe|ECONN|EPIPE|errno"
      + "|JSONObject\\[|Value .* of type|Unterminated|End of input|Expected .* at character"
      + "|\\bTdApi\\b|@[0-9a-f]{6,}\\b|^\\s*\\?\\s*$"
      + "|\\(status \\d+\\)|exit[- ]code|\\bFATAL\\b|\\bTraceback\\b|systemctl|\\.service\\b",
    Pattern.CASE_INSENSITIVE);

  /** Whether [message] is raw: an HTTP code, an exception's text, JSON, nothing; the cases [of] replaces. */
  public static boolean isRaw (String message) {
    return message == null || message.trim().isEmpty() || RAW.matcher(message).find();
  }

  /** The reason for a failed call: the server's own sentence when it is one, else what [code] means. */
  public static String of (int code, String message) {
    // signed out is always the same next step, whatever word the server or the engine used ("Unauthorized")
    if (code == 401) return SIGNED_OUT;
    if (!isRaw(message)) return message.trim();
    return byCode(code, message);
  }

  /** The reason for an engine answer that may be an error; [fallback] when it is none or says nothing. */
  public static String of (TdApi.Object r, String fallback) {
    if (r instanceof TdApi.Error) {
      TdApi.Error e = (TdApi.Error) r;
      return of(e.code, e.message);
    }
    return fallback == null ? FAILED : fallback;
  }

  /** The reason for a thrown failure. */
  public static String of (Throwable t) {
    if (t == null) return FAILED;
    if (t instanceof SusException) {
      SusException e = (SusException) t;
      if (e.network) return e.timeout ? TIMEOUT : OFFLINE;
      return of(e.code, e.getMessage());
    }
    if (t instanceof java.net.SocketTimeoutException || t instanceof java.io.InterruptedIOException) return TIMEOUT;
    if (t instanceof java.net.UnknownHostException || t instanceof java.net.ConnectException || t instanceof java.net.NoRouteToHostException) return OFFLINE;
    if (t instanceof org.json.JSONException) return UNREADABLE;
    if (t.getClass().getName().endsWith("ActivityNotFoundException")) return NO_APP;
    String m = t.getMessage();
    return isRaw(m) ? FAILED : m.trim();
  }

  private static String byCode (int code, String message) {
    String m = message == null ? "" : message.toLowerCase(java.util.Locale.ROOT);
    if (code == 0) return m.contains("timeout") || m.contains("timed out") ? TIMEOUT : m.contains("bad response") ? UNREADABLE : OFFLINE;
    switch (code) {
      case 401: return SIGNED_OUT;
      case 403: return NOT_ALLOWED;
      case 404: case 410: return GONE;
      case 408: case 504: return TIMEOUT;
      case 409: case 412: return CHANGED;
      case 413: return TOO_BIG;
      case 429: return BUSY;
      default:
        if (code >= 500 && code < 600) return SERVER_DOWN;
        if (code >= 400 && code < 500) return REFUSED;
        return FAILED;
    }
  }
}

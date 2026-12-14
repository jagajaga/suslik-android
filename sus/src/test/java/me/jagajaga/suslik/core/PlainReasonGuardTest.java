package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.drinkless.tdlib.TdApi;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * A failure reaches him as a plain reason, never as raw text: every toast that shows an error goes through
 * {@link PlainReason}; no code writes "HTTP <code>" or "Error <code>" for him; no "?" stands in for a reason; no
 * exception's class name is shown. Read from the sources (app me/jagajaga/suslik and sus core, comments stripped).
 */
public class PlainReasonGuardTest {
  /** On a toast's line: an exception's or an engine error's own text, a class name, a "?" for a reason. */
  static final Pattern RAW_ON_TOAST = Pattern.compile(
    "\\b(it|e|t|r|res|result|error|err|chat|ex|th)\\??\\.message\\b|getMessage\\(\\)|localizedMessage|getLocalizedMessage\\(\\)"
      + "|exceptionOrNull\\(\\)\\?\\.message|\\b(it|e|t|ex|th)\\.toString\\(\\)|simpleName|getSimpleName\\(\\)|\"\\?\"");
  /** Anywhere: a code written for him ("HTTP " + code, "Error " + status), a "?" fallback for a reason. */
  static final Pattern RAW_ANYWHERE = Pattern.compile("\"HTTP \"\\s*\\+|\"HTTP \\$|\"Error \"\\s*\\+|\\?: \"\\?\"|ifEmpty \\{ \"\\?\" }|javaClass\\.simpleName\\s*\\)?\\s*,\\s*Toast");

  static final Pattern MAPPED = Pattern.compile("PlainReason|NewThread\\.failure\\(|AddonChat\\.failure\\(|LocalChanges\\.refused\\(");

  /** The one place that may name raw failures. */
  private static final String HELPER = "me/jagajaga/suslik/core/PlainReason.java";

  static List<String> findings (UiSources.Source s) {
    List<String> out = new ArrayList<>();
    String[] lines = s.lines();
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i];
      if (l.contains("Log.")) continue;
      boolean toast = l.contains("showToast(");
      // PlainReason, or a core mapper built on it (NewThread.failure, AddonChat.failure, LocalChanges.refused)
      if (toast && !MAPPED.matcher(l).find() && RAW_ON_TOAST.matcher(l).find()) out.add(s.path + ":" + (i + 1) + " " + l.trim());
      else if (RAW_ANYWHERE.matcher(l).find()) out.add(s.path + ":" + (i + 1) + " " + l.trim());
    }
    return out;
  }

  @Test public void failuresReachHimAsPlainReasons () throws IOException {
    List<String> found = new ArrayList<>();
    for (UiSources.Source s : UiSources.sources()) {
      if (s.path.equals(HELPER)) continue;
      found.addAll(findings(s));
    }
    assertTrue("raw failure text on screen (route it through PlainReason.of):\n" + String.join("\n", found), found.isEmpty());
  }

  @Test public void theScanSeesWhatItBans () {
    assertTrue(!findings(new UiSources.Source("x.kt", ".onFailure { UI.showToast(it.message, Toast.LENGTH_LONG) }")).isEmpty());
    assertTrue(!findings(new UiSources.Source("x.kt", "UI.showToast((r as? TdApi.Error)?.message ?: \"?\", Toast.LENGTH_LONG)")).isEmpty());
    assertTrue(!findings(new UiSources.Source("x.java", "UI.showToast(e.getMessage(), Toast.LENGTH_LONG);")).isEmpty());
    assertTrue(!findings(new UiSources.Source("x.java", "String m = \"HTTP \" + response.code();")).isEmpty());
    assertTrue(!findings(new UiSources.Source("x.kt", "refused(error?.message ?: \"?\")")).isEmpty());
    assertTrue(findings(new UiSources.Source("x.kt", "UI.showToast(PlainReason.of(r, null), Toast.LENGTH_LONG)")).isEmpty());
  }

  @Test public void rawTextBecomesAReason () {
    assertEquals(PlainReason.SERVER_DOWN, PlainReason.of(502, "HTTP 502"));
    assertEquals(PlainReason.SERVER_DOWN, PlainReason.of(500, "<html><body>Internal Server Error</body></html>"));
    assertEquals(PlainReason.OFFLINE, PlainReason.of(0, "Network error: Unable to resolve host \"gw.example\""));
    assertEquals(PlainReason.TIMEOUT, PlainReason.of(0, "Network error: timeout"));
    assertEquals(PlainReason.UNREADABLE, PlainReason.of(new org.json.JSONException("Value <html> of type java.lang.String cannot be converted to JSONObject")));
    assertEquals(PlainReason.FAILED, PlainReason.of(new IllegalStateException("java.lang.IllegalStateException: closed")));
    assertEquals(PlainReason.SIGNED_OUT, PlainReason.of(new TdApi.Error(401, "Unauthorized"), null));
    // the server's own sentence stays his
    assertEquals("Several people have this name. Pick one.", PlainReason.of(409, "Several people have this name. Pick one."));
    assertEquals("fallback", PlainReason.of(new TdApi.Ok(), "fallback"));
  }
}

package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The widget sandbox's rules: what the WebView lets out, and where state lives. */
public class WidgetTest {
  private static final String ID = "w_abc";

  @Test public void markupCarriesTheWidgetAndNothingElse () throws Exception {
    Widget w = Widget.parse(new JSONObject().put("id", ID).put("title", "Sudoku").put("height", 520).put("size", 10).put("sha256", "aa"));
    Widget back = Widget.of(Widget.markup(w));
    assertEquals(ID, back.id);
    assertEquals(520, back.height);
    assertTrue(Widget.same(w, back));
    assertNull(Widget.of(null));
    assertNull(Widget.of(new TdApi.ReplyMarkupInlineKeyboard(new TdApi.InlineKeyboardButton[][] {{
      new TdApi.InlineKeyboardButton("x", 0, new TdApi.ButtonStyleDefault(), new TdApi.InlineKeyboardButtonTypeCallback("sk:c:o:1".getBytes(StandardCharsets.UTF_8)))}}, false)));
    assertNull(Widget.parse(new JSONObject()));
    assertEquals(0, Widget.parse(new JSONObject().put("id", "x").put("height", JSONObject.NULL)).height);
  }

  @Test public void cspIsStrictAndOffersNoWayOut () {
    String c = WidgetPolicy.CSP;
    for (String d : new String[] {"default-src 'none'", "connect-src 'none'", "frame-src 'none'", "child-src 'none'", "worker-src 'none'", "object-src 'none'", "base-uri 'none'", "form-action 'none'", "webrtc 'block'", "sandbox allow-scripts allow-forms", "img-src data: blob:"}) {
      assertTrue(d, c.contains(d));
    }
    for (String forbidden : new String[] {"allow-same-origin", "allow-popups", "allow-top-navigation", "allow-modals", "unsafe-eval", "http:", "https:", "*"}) {
      assertFalse(forbidden, c.contains(forbidden));
    }
  }

  @Test public void sensorsAndDevicesAreOff () {
    for (String f : new String[] {"accelerometer", "gyroscope", "magnetometer", "ambient-light-sensor", "camera", "microphone", "geolocation", "clipboard-read"}) {
      assertTrue(f, WidgetPolicy.PERMISSIONS.contains(f + "=()"));
    }
    assertFalse(WidgetPolicy.PERMISSIONS.contains("*"));
    assertFalse(WidgetPolicy.PERMISSIONS.contains("self"));
    assertTrue(WidgetPolicy.GUARD.contains("delete Navigator.prototype.getBattery"));
  }

  @Test public void noLinkElementsAndNoDns () {
    assertTrue(WidgetPolicy.CSP.contains("require-trusted-types-for 'script'"));
    assertTrue(WidgetPolicy.CSP.contains("trusted-types default"));
    String page = WidgetPolicy.compose("<!doctype html><LINK rel=dns-prefetch href=//a.example><h:link xmlns:h=x rel=preconnect href=//b.example><link\nrel=x>", "", false);
    assertFalse(page, page.toLowerCase(java.util.Locale.ROOT).contains("<link"));
    assertFalse(page, page.toLowerCase(java.util.Locale.ROOT).contains(":link"));
    for (String g : new String[] {"createPolicy('default'", "Document.prototype.createElement=", "Document.prototype.createElementNS=", "parseFromString=", "createDocument=", "'HTMLLinkElement'", "'XSLTProcessor'"}) assertTrue(g, WidgetPolicy.GUARD.contains(g));
  }

  @Test public void noWebRtcAndNoFrames () {
    for (String k : new String[] {"'RTCPeerConnection'", "'webkitRTCPeerConnection'", "'RTCDataChannel'", "'WebTransport'"}) assertTrue(k, WidgetPolicy.GUARD.contains(k));
    assertTrue(WidgetPolicy.GUARD.contains("iframe,frame,object,embed"));
    assertTrue("frames lose the bridge", WidgetPolicy.GUARD.contains("window!==window.top"));
    assertTrue("the page runs it too", WidgetPolicy.bootstrap(false).startsWith(WidgetPolicy.GUARD));
    assertFalse(WidgetPolicy.compose("<!doctype html><div><template shadowrootmode=closed><iframe srcdoc=x></iframe></template></div>", "", false).contains("template shadowrootmode"));
  }

  @Test public void everyWidgetHasItsOwnOrigin () {
    String a = WidgetPolicy.documentUrl("w_a"), b = WidgetPolicy.documentUrl("w_b");
    assertNotEquals(a, b);
    assertTrue(a, a.matches("https://w[0-9a-f]{32}\\.suslik-widget\\.invalid/"));
    // An id can't shape the address.
    assertTrue(WidgetPolicy.documentUrl("x.evil.com/#").matches("https://w[0-9a-f]{32}\\.suslik-widget\\.invalid/"));
    assertTrue(WidgetPolicy.isDocument(a, "w_a"));
    assertFalse(WidgetPolicy.isDocument(a, "w_b"));
    assertFalse("the document only, no other path", WidgetPolicy.isDocument(a + "x", "w_a"));
    assertFalse(WidgetPolicy.isDocument("https://example.com/", "w_a"));
    assertFalse(WidgetPolicy.isDocument(null, "w_a"));
  }

  @Test public void navigationNeverLeavesWithoutATap () {
    String own = WidgetPolicy.documentUrl(ID);
    assertEquals(WidgetPolicy.Navigation.STAY, nav(own, true, false, false));
    assertEquals(WidgetPolicy.Navigation.STAY, nav(own + "#x", true, false, false));
    assertEquals(WidgetPolicy.Navigation.DENY, nav(own, false, true, true));
    assertEquals(WidgetPolicy.Navigation.DENY, nav(WidgetPolicy.documentUrl("w_other"), true, true, true));
    assertEquals(WidgetPolicy.Navigation.ASK_TO_OPEN, nav("https://example.com/a", true, true, true));
    assertEquals(WidgetPolicy.Navigation.ASK_TO_OPEN, nav("http://example.com/", true, true, true));
    assertEquals("a script's redirect", WidgetPolicy.Navigation.DENY, nav("https://example.com/", true, false, true));
    assertEquals("a gesture long ago", WidgetPolicy.Navigation.DENY, nav("https://example.com/", true, true, false));
    assertEquals("a frame", WidgetPolicy.Navigation.DENY, nav("https://example.com/", false, true, true));
    for (String url : new String[] {"file:///data/data/me.jagajaga.suslik/shared_prefs/a.xml", "content://x/y", "intent://x#Intent;scheme=suslik;end", "javascript:alert(1)", "data:text/html,x", "blob:https://x/y", "suslik://settings/root", "tel:1", "market://details?id=x", "https://user:pw@example.com/", "https://x.suslik-widget.invalid/", "not a url", null}) {
      assertEquals(url, WidgetPolicy.Navigation.DENY, nav(url, true, true, true));
    }
    assertEquals("example.com", WidgetPolicy.linkHost("https://example.com/long/path"));
  }

  private static WidgetPolicy.Navigation nav (String url, boolean main, boolean gesture, boolean recent) {
    return WidgetPolicy.navigation(url, ID, main, gesture, recent);
  }

  @Test public void sendTextIsBounded () {
    assertEquals("a b", WidgetPolicy.sendText("  a b "));
    assertNull(WidgetPolicy.sendText("  "));
    assertNull(WidgetPolicy.sendText(null));
    assertNull(WidgetPolicy.sendText("x".repeat(WidgetPolicy.MAX_SEND + 1)));
  }

  @Test public void ourHeadComesFirstAndKeepsStandardsMode () {
    String p = WidgetPolicy.compose("<!DOCTYPE html><html><head><script>mine()</script></head></html>", ":root{--text:#111}", false);
    assertTrue(p, p.startsWith("<!DOCTYPE html><meta charset"));
    assertTrue(p.indexOf("suslikNative") < p.indexOf("mine()"));
    assertTrue(p.indexOf("--text") < p.indexOf("mine()"));
    assertTrue(WidgetPolicy.compose("<p>x", "", false).startsWith("<!doctype html><meta"));
    assertTrue(WidgetPolicy.compose("  <!-- c --> <!doctype html><p>x", "", false).startsWith("  <!-- c --> <!doctype html><meta"));
    // The theme can't close its own style tag.
    assertFalse(WidgetPolicy.compose("x", "</style><script>evil()</script>", false).contains("</style><script>evil"));
    assertTrue(WidgetPolicy.compose("x", "", true).contains("suslik-dark"));
    assertFalse(WidgetPolicy.compose("x", "", false).contains("suslik-dark"));
    assertTrue("the bridge object is hidden", WidgetPolicy.bootstrap(false).contains("delete window.suslikNative"));
    assertTrue("WebRTC goes", WidgetPolicy.bootstrap(false).contains("RTCPeerConnection"));
  }

  @Test public void stateSurvivesAndStaysInItsOwnFile () throws Exception {
    File root = Files.createTempDirectory("widgets").toFile();
    WidgetState a = WidgetState.open(root, "w_a");
    assertTrue(a.save("game", "{\"cells\":[1]}"));
    assertTrue(a.isDirty());
    a.flush();
    assertFalse(a.isDirty());
    assertEquals("{\"cells\":[1]}", WidgetState.open(root, "w_a").load("game"));
    assertNull("another widget sees nothing", WidgetState.open(root, "w_b").load("game"));
    assertNotEquals(WidgetState.dir(root, "w_a"), WidgetState.dir(root, "w_b"));
    // No id or key can reach outside the widget's directory.
    assertEquals(root, WidgetState.dir(root, "../../etc").getParentFile());
    assertEquals(root, WidgetState.dir(root, "/etc/passwd").getParentFile());
    assertTrue(a.save("../../x", "y"));
    a.flush();
    assertFalse(new File(root, "x").exists());
    // Removing.
    assertTrue(a.save("game", null));
    assertNull(a.load("game"));
    a.flush();
    assertNull(WidgetState.open(root, "w_a").load("game"));
  }

  @Test public void stateIsLimited () throws Exception {
    File root = Files.createTempDirectory("widgets").toFile();
    WidgetState s = WidgetState.open(root, "w");
    assertFalse(s.save("", "x"));
    assertFalse(s.save(null, "x"));
    assertFalse(s.save("k".repeat(WidgetState.MAX_KEY + 1), "x"));
    assertTrue(s.save("a", "x".repeat(WidgetState.MAX_BYTES - 100)));
    assertFalse("over the limit: refused, old values stay", s.save("b", "x".repeat(200)));
    assertNull(s.load("b"));
    assertTrue("replacing counts the new size only", s.save("a", "y".repeat(WidgetState.MAX_BYTES - 100)));
    // A damaged file is an empty state.
    File f = new File(WidgetState.dir(root, "w2"), "state.json");
    f.getParentFile().mkdirs();
    Files.write(f.toPath(), "{not json".getBytes(StandardCharsets.UTF_8));
    assertNull(WidgetState.open(root, "w2").load("a"));
  }
}

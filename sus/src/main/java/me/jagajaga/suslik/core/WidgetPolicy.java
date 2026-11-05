/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The sandbox rules of a widget's page, without Android so that they are pinned by JVM tests. The document is bot
 * generated and may carry untrusted content: it gets no network, no files, no storage but its own, and no way to act
 * without the owner's tap. app ui/widgets/SusWidgetWebView applies these; docs/ARCHITECTURE.md "Widgets" has the model.
 */
public final class WidgetPolicy {
  private WidgetPolicy () { }

  /** Never resolves: if interception ever failed, the document's address still leads nowhere. */
  static final String HOST_SUFFIX = ".suslik-widget.invalid";

  /**
   * Sent as a response header, so nothing in the document can weaken it. `sandbox` without allow-same-origin gives the
   * page an opaque origin (no cookies, localStorage, IndexedDB or caches, not even its own, and no other widget's).
   * allow-forms only lets a submit handler run; `form-action 'none'` still stops a form from going anywhere.
   */
  public static final String CSP = String.join("; ",
    "default-src 'none'", "script-src 'unsafe-inline'", "style-src 'unsafe-inline'", "img-src data: blob:", "font-src data:",
    "media-src data: blob:", "connect-src 'none'", "frame-src 'none'", "child-src 'none'", "worker-src 'none'", "object-src 'none'",
    "base-uri 'none'", "form-action 'none'", "manifest-src 'none'", "webrtc 'block'", "sandbox allow-scripts allow-forms");

  /**
   * The header that turns off what a CSP does not cover. Device motion and orientation events need no permission in a
   * web view, so without accelerometer, gyroscope and magnetometer here a page could read how the phone moves. The
   * gateway's link page sends the same list (src/widgets.js LINK_PERMISSIONS).
   */
  public static final String PERMISSIONS = String.join(", ",
    "accelerometer=()", "gyroscope=()", "magnetometer=()", "ambient-light-sensor=()", "camera=()", "microphone=()", "geolocation=()",
    "display-capture=()", "clipboard-read=()", "clipboard-write=()", "payment=()", "usb=()", "serial=()", "bluetooth=()", "hid=()", "midi=()",
    "publickey-credentials-get=()", "screen-wake-lock=()", "xr-spatial-tracking=()");

  /** The widget's own address: a host of its own, from a hash, so an id can't shape it. */
  public static String documentUrl (String widgetId) {
    return "https://w" + sha256(widgetId).substring(0, 32) + HOST_SUFFIX + "/";
  }

  /** Requests a page may make: its own document, once, and nothing else. */
  public static boolean isDocument (String url, String widgetId) {
    return documentUrl(widgetId).equals(url);
  }

  public enum Navigation { STAY, ASK_TO_OPEN, DENY }

  /**
   * A navigation the page attempts. It never leaves the page: its own document may reload; an http(s) link on a tap
   * goes to the system browser once the owner confirms; everything else (file:, content:, intent:, javascript:, data:,
   * script-driven redirects, sub-frames) is refused.
   */
  public static Navigation navigation (String url, String widgetId, boolean mainFrame, boolean gesture, boolean recentTouch) {
    if (url == null) return Navigation.DENY;
    int hash = url.indexOf('#');
    if (documentUrl(widgetId).equals(hash >= 0 ? url.substring(0, hash) : url)) return mainFrame ? Navigation.STAY : Navigation.DENY;
    if (!mainFrame || !gesture || !recentTouch) return Navigation.DENY;
    return externalLink(url) != null ? Navigation.ASK_TO_OPEN : Navigation.DENY;
  }

  /** The address the owner is asked about: http(s) with a real host and no user:password@ disguise, else null. */
  public static String externalLink (String url) {
    if (url == null || url.length() > 2048) return null;
    URI u;
    try {
      u = new URI(url);
    } catch (Exception e) {
      return null;
    }
    String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
    if (!scheme.equals("https") && !scheme.equals("http")) return null;
    String host = u.getHost();
    if (host == null || host.isEmpty() || u.getRawUserInfo() != null || host.endsWith(HOST_SUFFIX)) return null;
    return u.toString();
  }

  /** The host shown when asking, so that a long path can't hide where the link goes. */
  public static String linkHost (String url) {
    try {
      return new URI(url).getHost();
    } catch (Exception e) {
      return "";
    }
  }

  public static final int MAX_SEND = 1000;
  /** A widget's send or link only counts in the moments after a real touch on it. */
  public static final long GESTURE_MS = 4000;

  /** What suslik.send may offer: trimmed, not empty, not longer than the gateway takes; null when it can't be offered. */
  public static String sendText (String text) {
    if (text == null) return null;
    String t = text.trim();
    return t.isEmpty() || t.length() > MAX_SEND ? null : t;
  }

  private static final Pattern DOCTYPE = Pattern.compile("^(?:﻿|\\s|<!--.*?-->)*<!doctype[^>]*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

  /**
   * The page: our head before anything of the bot's (after a doctype, to keep standards mode). Parsers accept a style
   * and a script there and merge the bot's own html and head tags afterwards.
   */
  public static String compose (String html, String themeCss, boolean dark) {
    String head = "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><style>"
      + themeCss.replace("</", "<\\/") + "</style><script>" + bootstrap(dark) + "</script>";
    Matcher m = DOCTYPE.matcher(html);
    if (m.find()) return html.substring(0, m.end()) + head + html.substring(m.end());
    return "<!doctype html>" + head + html;
  }

  /**
   * Runs first in the page. suslik.* over the bridge; the bridge object itself is hidden in the closure. localStorage
   * is the same store, because the opaque origin has none and bot-written code reaches for it. WebRTC goes: a CSP alone
   * doesn't stop it everywhere. Links with a target become plain ones, so that a tap reaches the navigation check.
   */
  static String bootstrap (boolean dark) {
    return "(function(){'use strict';"
      + "var n=window.suslikNative;try{delete window.suslikNative}catch(e){}"
      + "var S=function(v){return typeof v==='string'?v:JSON.stringify(v)};"
      + "var api={save:function(k,v){return n.save(String(k),S(v))},load:function(k){var v=n.load(String(k));return v===undefined?null:v},send:function(t){n.send(String(t))},theme:'" + (dark ? "dark" : "light") + "'};"
      + "try{Object.defineProperty(window,'suslik',{value:Object.freeze(api)})}catch(e){}"
      + "var mem={};var store=function(get,set,del,keys){return{getItem:get,setItem:set,removeItem:del,clear:function(){keys().forEach(del)},key:function(i){return keys()[i]||null},get length(){return keys().length}}};"
      + "var lsKeys=function(){var v=n.load('\\u0000keys');return v?JSON.parse(v):[]};"
      + "var ls=store(function(k){var v=n.load('ls:'+k);return v===undefined?null:v},function(k,v){k=String(k);n.save('ls:'+k,String(v));var a=lsKeys();if(a.indexOf(k)<0){a.push(k);n.save('\\u0000keys',JSON.stringify(a))}},function(k){k=String(k);n.save('ls:'+k,null);n.save('\\u0000keys',JSON.stringify(lsKeys().filter(function(x){return x!==k})))},lsKeys);"
      + "var ss=store(function(k){return k in mem?mem[k]:null},function(k,v){mem[k]=String(v)},function(k){delete mem[k]},function(){return Object.keys(mem)});"
      + "try{Object.defineProperty(window,'localStorage',{value:ls})}catch(e){}try{Object.defineProperty(window,'sessionStorage',{value:ss})}catch(e){}"
      + "['RTCPeerConnection','webkitRTCPeerConnection','RTCDataChannel','RTCSessionDescription','RTCIceCandidate'].forEach(function(k){try{Object.defineProperty(window,k,{value:undefined})}catch(e){}});"
      + "document.addEventListener('click',function(e){var a=e.target&&e.target.closest&&e.target.closest('a[target]');if(a)a.removeAttribute('target')},true);"
      + (dark ? "document.documentElement.classList.add('suslik-dark');" : "")
      + "})();";
  }

  static String sha256 (String s) {
    try {
      byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
      StringBuilder b = new StringBuilder(d.length * 2);
      for (byte x : d) b.append(String.format(Locale.ROOT, "%02x", x));
      return b.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}

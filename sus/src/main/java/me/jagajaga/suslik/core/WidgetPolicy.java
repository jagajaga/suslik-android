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
    "base-uri 'none'", "form-action 'none'", "manifest-src 'none'", "webrtc 'block'", "require-trusted-types-for 'script'", "trusted-types default", "sandbox allow-scripts allow-forms");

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

  /** Before any script can run: a link element resolves its name as soon as it is parsed (GUARD has why). */
  private static final Pattern LINK = Pattern.compile("<(?:[\\w.-]+:)?link", Pattern.CASE_INSENSITIVE);
  private static final Pattern SHADOW = Pattern.compile("shadowrootmode", Pattern.CASE_INSENSITIVE);
  private static final Pattern DOCTYPE = Pattern.compile("^(?:﻿|\\s|<!--.*?-->)*<!doctype[^>]*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

  /**
   * The page: our head before anything of the bot's (after a doctype, to keep standards mode). Parsers accept a style
   * and a script there and merge the bot's own html and head tags afterwards.
   */
  public static String compose (String html, String themeCss, boolean dark) {
    String head = "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><style>"
      + themeCss.replace("</", "<\\/") + "</style><script>" + bootstrap(dark) + "</script>";
    // A declarative shadow root is parsed before any script could see into it, and it can hide a frame.
    String safe = LINK.matcher(SHADOW.matcher(html).replaceAll("data-no-shadow")).replaceAll("<x-link");
    Matcher m = DOCTYPE.matcher(safe);
    if (m.find()) return safe.substring(0, m.end()) + head + safe.substring(m.end());
    return "<!doctype html>" + head + safe;
  }

  /**
   * Runs at document start in every frame (app: WebViewCompat.addDocumentStartJavaScript) and again first in the page.
   * What no header closes. WebRTC above all: STUN packets leave the phone whatever the CSP says (measured: Chromium ignores
   * `webrtc 'block'` for these), so a page could send anything to any address, and a frame would give it a fresh copy of
   * everything removed here. So frames go too, as soon as they appear, and those that still load get the same treatment
   * and no bridge. Battery level and vibration have no policy either.
   */
  public static final String GUARD = "(function(){'use strict';"
    // Link elements: rel=dns-prefetch and preconnect resolve a name the moment one is in the document, whatever the CSP says
    // and past shouldInterceptRequest (measured in the guest's capture: a page could spell anything into a DNS query). No way
    // to make one is left: the CSP's Trusted Types send every HTML string through this policy, the DOM calls are replaced,
    // and XML, which could spell one through an entity, parses as HTML.
    + "var H=function(s){return String(s).replace(/<(?:[\\w.-]+:)?link/gi,'<x-link').replace(/shadowrootmode/gi,'data-no-shadow')};"
    + "try{if(window.trustedTypes&&!trustedTypes.defaultPolicy)trustedTypes.createPolicy('default',{createHTML:H,createScript:function(s){return s},createScriptURL:function(s){return s}})}catch(e){}"
    + "var L=function(n){n=String(n);return /(^|:)link$/i.test(n)?'x-link':n},ce=Document.prototype.createElement,cn=Document.prototype.createElementNS,dp=DOMParser.prototype.parseFromString;"
    + "Document.prototype.createElement=function(n,o){return ce.call(this,L(n),o)};"
    + "Document.prototype.createElementNS=function(u,n,o){return cn.call(this,u,L(n),o)};"
    + "DOMParser.prototype.parseFromString=function(t){return dp.call(this,t,'text/html')};"
    + "DOMImplementation.prototype.createDocument=function(){throw new TypeError('not in a widget')};"
    + "try{Object.defineProperty(window,'HTMLLinkElement',{value:undefined});Object.defineProperty(window,'XSLTProcessor',{value:undefined})}catch(e){}"
    + "['RTCPeerConnection','webkitRTCPeerConnection','RTCDataChannel','RTCSessionDescription','RTCIceCandidate','RTCIceTransport','RTCDtlsTransport','RTCSctpTransport','RTCRtpSender','RTCRtpReceiver','RTCRtpTransceiver','WebTransport','WebSocketStream']"
    + ".forEach(function(k){try{Object.defineProperty(window,k,{value:undefined})}catch(e){}});"
    + "try{delete Navigator.prototype.getBattery;delete Navigator.prototype.vibrate}catch(e){}"
    + "try{delete Element.prototype.setHTMLUnsafe;delete ShadowRoot.prototype.setHTMLUnsafe;delete Document.parseHTMLUnsafe;Document.prototype.write=function(){};Document.prototype.writeln=function(){}}catch(e){}"
    + "if(window!==window.top){try{delete window.suslikNative}catch(e){}}"
    + "var F='iframe,frame,object,embed,fencedframe',MO=MutationObserver,as=Element.prototype.attachShadow;"
    + "function kill(n){if(n.nodeType!==1)return;if(n.matches(F)){n.remove();return}n.querySelectorAll(F).forEach(function(x){x.remove()});if(n.shadowRoot)watch(n.shadowRoot)}"
    + "function watch(r){new MO(function(l){l.forEach(function(m){m.addedNodes.forEach(kill)})}).observe(r,{childList:true,subtree:true})}"
    + "Element.prototype.attachShadow=function(o){var r=as.call(this,o);watch(r);return r};"
    + "watch(document);"
    + "})();";

  /**
   * suslik.* over the bridge; the bridge object itself is hidden in the closure. localStorage is the same store, because
   * the opaque origin has none and bot-written code reaches for it. Links with a target become plain ones, so that a tap
   * reaches the navigation check.
   */
  static String bootstrap (boolean dark) {
    return GUARD + "(function(){'use strict';"
      + "var n=window.suslikNative;try{delete window.suslikNative}catch(e){}"
      + "var S=function(v){return typeof v==='string'?v:JSON.stringify(v)};"
      + "var api={save:function(k,v){return n.save(String(k),S(v))},load:function(k){var v=n.load(String(k));return v===undefined?null:v},send:function(t){n.send(String(t))},theme:'" + (dark ? "dark" : "light") + "'};"
      + "try{Object.defineProperty(window,'suslik',{value:Object.freeze(api)})}catch(e){}"
      + "var mem={};var store=function(get,set,del,keys){return{getItem:get,setItem:set,removeItem:del,clear:function(){keys().forEach(del)},key:function(i){return keys()[i]||null},get length(){return keys().length}}};"
      + "var lsKeys=function(){var v=n.load('\\u0000keys');return v?JSON.parse(v):[]};"
      + "var ls=store(function(k){var v=n.load('ls:'+k);return v===undefined?null:v},function(k,v){k=String(k);n.save('ls:'+k,String(v));var a=lsKeys();if(a.indexOf(k)<0){a.push(k);n.save('\\u0000keys',JSON.stringify(a))}},function(k){k=String(k);n.save('ls:'+k,null);n.save('\\u0000keys',JSON.stringify(lsKeys().filter(function(x){return x!==k})))},lsKeys);"
      + "var ss=store(function(k){return k in mem?mem[k]:null},function(k,v){mem[k]=String(v)},function(k){delete mem[k]},function(){return Object.keys(mem)});"
      + "try{Object.defineProperty(window,'localStorage',{value:ls})}catch(e){}try{Object.defineProperty(window,'sessionStorage',{value:ss})}catch(e){}"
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

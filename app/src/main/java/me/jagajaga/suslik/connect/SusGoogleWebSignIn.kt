/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.connect

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import me.jagajaga.suslik.core.Connect
import me.jagajaga.suslik.core.ExtensionSheet
import me.jagajaga.suslik.settings.SusDemo
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.BackHeaderButton
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.support.ViewSupport
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId

/**
 * A service's own sign-in page in a non-persistent web view, the second exception to native screens
 * (scripts/check-native.sh pins it): the WhatsApp backup's Google sign-in (docs/API.md "Connections", whatsapp; Google
 * offers no consent screen to other apps for it, only the sign-in an Android phone itself does,
 * accounts.google.com/EmbeddedSetup), and the `embedded-web` sign-in kind of an extension (docs/API.md "Extensions"),
 * whose address and cookie name come from its sign-in. It starts and ends with an empty cookie store and web storage
 * (both wiped), goes only to the pages [Args.allows] (Google's own https pages; an extension's start host), has no
 * JavaScript bridge, files or content access, and nothing on it can be captured. Once the named cookie is set on
 * [Args.cookieUrl] its value goes to [Args.onToken] (to the server, once), the store is wiped and the page closes.
 * Never logged.
 */
// feature: connect.whatsapp
// feature: connect.extensions
class SusGoogleWebSignIn(context: Context, tdlib: Tdlib) : ViewController<SusGoogleWebSignIn.Args>(context, tdlib) {
  class Args(val url: String, val title: String, val cookie: String, val cookieUrl: String, val allows: (String) -> Boolean, val onToken: (String) -> Unit) {
    companion object {
      /** The WhatsApp backup's Google sign-in: Google's own pages, its oauth_token cookie on accounts.google.com. */
      fun google(url: String, onToken: (String) -> Unit) =
        Args(url, "Google sign-in", "oauth_token", "https://accounts.google.com", { Connect.googlePage(it) }, onToken)

      /** An embedded-web extension's: the https pages of its start page's host only, the cookie its sign-in waits for. */
      fun extension(url: String, title: String, cookie: String, onToken: (String) -> Unit) =
        Args(url, title, cookie, ExtensionSheet.origin(url).orEmpty(), { ExtensionSheet.webPage(it, url) }, onToken)
    }
  }

  override fun getId(): Int = R.id.controller_suslikConnectWeb
  override fun getName(): CharSequence = argumentsStrict.title
  override fun getBackButton(): Int = BackHeaderButton.TYPE_BACK

  private var web: WebView? = null
  private var sent = false
  private val main = Handler(Looper.getMainLooper())
  /** Google sets the cookie from a script as often as from a page load: looked for twice a second too. */
  private val look = object : Runnable {
    override fun run() {
      if (isDestroyed || sent) return
      check()
      main.postDelayed(this, 500)
    }
  }

  override fun onCreateView(context: Context): View {
    wipe()
    val frame = FrameLayout(context)
    frame.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    ViewSupport.setThemedBackground(frame, ColorId.filling, this)
    val w = WebView(context)
    w.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    w.settings.apply {
      javaScriptEnabled = true // Google's sign-in is a script
      domStorageEnabled = true // and keeps its steps there (wiped with the cookies)
      allowFileAccess = false
      allowContentAccess = false
      javaScriptCanOpenWindowsAutomatically = false
      setSupportMultipleWindows(false)
      setGeolocationEnabled(false)
      cacheMode = WebSettings.LOAD_NO_CACHE
      mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    }
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
    w.webViewClient = object : WebViewClient() {
      override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = !argumentsStrict.allows(request.url.toString())
      override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = check()
      override fun onPageFinished(view: WebView, url: String?) = check()
    }
    frame.addView(w)
    web = w
    val url = argumentsStrict.url
    if (argumentsStrict.allows(url) && argumentsStrict.cookieUrl.isNotEmpty()) w.loadUrl(url)
    main.postDelayed(look, 500)
    return frame
  }

  /** The cookie is there: hand it over once, wipe, close. */
  private fun check() {
    if (sent || isDestroyed) return
    val args = argumentsStrict
    val token = ExtensionSheet.cookie(CookieManager.getInstance().getCookie(args.cookieUrl), args.cookie) ?: return
    sent = true
    main.removeCallbacks(look)
    web?.stopLoading()
    wipe()
    argumentsStrict.onToken(token)
    navigateBack()
  }

  /** Every cookie and all web storage of the app's web views gone (the widgets keep none: they have no network). */
  private fun wipe() {
    CookieManager.getInstance().removeAllCookies(null)
    CookieManager.getInstance().flush()
    WebStorage.getInstance().deleteAllData()
  }

  private fun secure(on: Boolean) {
    val w = context().window
    if (on && !SusDemo.isActive) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
  }

  override fun onFocus() {
    super.onFocus()
    secure(true)
  }

  override fun onBlur() {
    super.onBlur()
    secure(false)
  }

  override fun destroy() {
    main.removeCallbacks(look)
    web?.let {
      it.stopLoading()
      it.clearHistory()
      it.clearCache(true)
      it.clearFormData()
      (it.parent as? ViewGroup)?.removeView(it)
      it.destroy()
    }
    web = null
    wipe()
    secure(false)
    super.destroy()
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.widgets

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import me.jagajaga.suslik.core.WidgetPolicy
import me.jagajaga.suslik.core.WidgetState
import org.thunderdog.challegram.tool.UI
import java.io.ByteArrayInputStream

/**
 * The one WebView of Suslik's own code, a reviewed exception to "Telegram X components only" (scripts/native-views.txt,
 * scripts/check-native.sh): it runs a bot-generated mini-app, which no native component can. The document may carry
 * untrusted content, so everything here denies by default (docs/ARCHITECTURE.md "Widgets"); the rules are
 * sus [WidgetPolicy], pinned by WidgetTest, and on the emulator by the demo's probe page (smoke page `widgets`).
 *
 * Network: every request is answered here, the document with its CSP and anything else with a 403; network loads are
 * blocked as well. Files, content, sensors, geolocation, camera, mic, popups and dialogs are off. The page has an opaque origin.
 * The only way into the app is [Bridge], with exactly three calls: state of this widget, and an offer that a person
 * must confirm.
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class SusWidgetWebView(
  context: Context,
  private val widgetId: String,
  private val page: ByteArray,
  state: WidgetState,
  private val callbacks: Callbacks,
) : WebView(context) {
  interface Callbacks {
    fun onPainted(view: SusWidgetWebView)
    fun onTouched(view: SusWidgetWebView)
    fun onStateChanged()
    fun onSendRequested(text: String)
    fun onLinkTapped(url: String)
    fun onGone(view: SusWidgetWebView)
    fun onLeftWindow(view: SusWidgetWebView)
  }

  /** When a finger was last on this view: a widget's send and links only count right after one. */
  @Volatile private var lastTouchAt = 0L
  private fun touchedRecently() = SystemClock.uptimeMillis() - lastTouchAt < WidgetPolicy.GESTURE_MS

  init {
    with(settings) {
      javaScriptEnabled = true
      domStorageEnabled = false // an opaque origin has none; suslik.save and the localStorage shim go through the bridge
      databaseEnabled = false
      allowFileAccess = false
      allowContentAccess = false
      @Suppress("DEPRECATION") allowFileAccessFromFileURLs = false
      @Suppress("DEPRECATION") allowUniversalAccessFromFileURLs = false
      setGeolocationEnabled(false)
      blockNetworkLoads = true
      blockNetworkImage = true
      mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
      setSupportMultipleWindows(false)
      javaScriptCanOpenWindowsAutomatically = false
      mediaPlaybackRequiresUserGesture = true
      cacheMode = WebSettings.LOAD_NO_CACHE
      @Suppress("DEPRECATION") saveFormData = false
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) safeBrowsingEnabled = false // nothing to look up, and no calls out
      setSupportZoom(false)
      builtInZoomControls = false
      displayZoomControls = false
      textZoom = 100
      useWideViewPort = true
      loadWithOverviewMode = false
      userAgentString = "Suslik-Widget"
    }
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    setBackgroundColor(0)
    overScrollMode = View.OVER_SCROLL_NEVER
    isVerticalScrollBarEnabled = false
    isHorizontalScrollBarEnabled = false
    isLongClickable = false
    setOnLongClickListener { true } // no text-selection or link menus: they lead out of the sandbox
    isHapticFeedbackEnabled = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) setRendererPriorityPolicy(RENDERER_PRIORITY_WAIVED, true)
    // In every frame, before any script of the page. Without it a frame could reach WebRTC, so no widget at all (the host shows "stopped").
    check(WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) { "no document start script" }
    WebViewCompat.addDocumentStartJavaScript(this, WidgetPolicy.GUARD, setOf("*"))
    addJavascriptInterface(Bridge(state), "suslikNative")
    webViewClient = Client()
    webChromeClient = Chrome()
  }

  fun start() = loadUrl(WidgetPolicy.documentUrl(widgetId))

  /**
   * Exactly what a page can ask of the app (scripts/check-native.sh counts these). Called on WebView's bridge thread.
   * State is this widget's own object; send only goes to the owner's confirmation, after a real touch on this view.
   */
  private inner class Bridge(private val state: WidgetState) {
    @JavascriptInterface
    fun save(key: String?, value: String?): Boolean {
      val ok = state.save(key, value)
      if (ok) callbacks.onStateChanged()
      return ok
    }

    @JavascriptInterface
    fun load(key: String?): String? = state.load(key)

    @JavascriptInterface
    fun send(text: String?) {
      val t = WidgetPolicy.sendText(text) ?: return
      if (touchedRecently()) UI.post { callbacks.onSendRequested(t) }
    }
  }

  private inner class Client : WebViewClient() {
    private fun denied() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)))

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
      if (!WidgetPolicy.isDocument(request.url.toString(), widgetId)) return denied()
      return WebResourceResponse("text/html", "utf-8", 200, "OK",
        mapOf("Content-Security-Policy" to WidgetPolicy.CSP, "Permissions-Policy" to WidgetPolicy.PERMISSIONS, "X-DNS-Prefetch-Control" to "off", "Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff", "Referrer-Policy" to "no-referrer"),
        ByteArrayInputStream(page))
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
      val url = request.url.toString()
      return when (WidgetPolicy.navigation(url, widgetId, request.isForMainFrame, request.hasGesture(), touchedRecently())) {
        WidgetPolicy.Navigation.STAY -> false
        WidgetPolicy.Navigation.ASK_TO_OPEN -> { callbacks.onLinkTapped(url); true }
        WidgetPolicy.Navigation.DENY -> true
      }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {}

    /** The first frame of the new page is on its way: the earliest sign that there is something to show. */
    override fun onPageCommitVisible(view: WebView, url: String?) = callbacks.onPainted(this@SusWidgetWebView)

    override fun onPageFinished(view: WebView, url: String?) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        view.postVisualStateCallback(1, object : VisualStateCallback() {
          override fun onComplete(requestId: Long) = callbacks.onPainted(this@SusWidgetWebView)
        })
      } else {
        callbacks.onPainted(this@SusWidgetWebView)
      }
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError?) = handler.cancel()

    /** A crashed or killed page must not take the app down with it (which is what returning false does). */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
      Log.w(TAG, "widget renderer gone")
      callbacks.onGone(this@SusWidgetWebView)
      return true
    }
  }

  private inner class Chrome : WebChromeClient() {
    override fun onPermissionRequest(request: PermissionRequest) = request.deny()
    override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback) = callback.invoke(origin, false, false)
    override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?) = false
    override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult): Boolean { result.cancel(); return true }
    override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult): Boolean { result.cancel(); return true }
    override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean { result.cancel(); return true }
    override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: JsResult): Boolean { result.confirm(); return true }
    override fun onShowFileChooser(view: WebView?, callback: ValueCallback<Array<android.net.Uri>>?, params: FileChooserParams?): Boolean { callback?.onReceiveValue(null); return true }

    /** Page text never reaches the log, except the demo pages' own lines for the CI proof. */
    override fun onConsoleMessage(m: ConsoleMessage): Boolean {
      if (widgetId.startsWith(DEMO_PREFIX) && (m.message().startsWith("SUSPROBE ") || m.message().startsWith("SUSDEMO "))) Log.i(TAG, m.message())
      return true
    }
  }

  /** A drag that starts inside the widget belongs to it, never to the chat under it or the swipe-back gesture. */
  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(e: MotionEvent): Boolean {
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        lastTouchAt = SystemClock.uptimeMillis()
        parent?.requestDisallowInterceptTouchEvent(true)
      }
      MotionEvent.ACTION_UP -> {
        lastTouchAt = SystemClock.uptimeMillis()
        callbacks.onTouched(this)
      }
    }
    return super.onTouchEvent(e)
  }

  /** In the background its timers stop too. */
  override fun onWindowVisibilityChanged(visibility: Int) {
    super.onWindowVisibilityChanged(visibility)
    if (visibility == View.VISIBLE) onResume() else onPause()
  }

  override fun onDetachedFromWindow() {
    callbacks.onLeftWindow(this)
    super.onDetachedFromWindow()
  }

  companion object {
    private const val TAG = "SusWidget"
    /** The gateway's ids are w_ and hex (src/widgets.js), so a real widget can't take this. */
    private const val DEMO_PREFIX = "w_demo"
  }
}

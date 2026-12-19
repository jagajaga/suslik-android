/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import me.jagajaga.suslik.core.circles.CodeClip
import org.thunderdog.challegram.tool.UI

/**
 * A code or number a circles screen shows, on the clipboard ([SusCirclesBase.copyRow]). A secret (the recovery code, a
 * device's one-time code) goes as plain text marked sensitive (the system's clipboard preview and the keyboards'
 * suggestions leave it out), and is taken off after [CodeClip.CLEAR_AFTER_MS] if the clipboard still holds it. Android 10
 * and later let an app read the clipboard only while it has the focus: a check that falls while he is in his password
 * manager is made when this app is in front again. What is only compared (a fingerprint) is copied as it is, and stays.
 */
// feature: approvers.manage, approvers.recovery
object SusCodeClip {
  /** The secret copied and not taken off yet, and when it is to go. */
  private var copied: String? = null
  private var due = 0L
  private var watching = false
  private val check = Runnable { clearIfStill(UI.getContext(), false) }

  /** Copies [text]; a [secret] is marked sensitive and taken off the clipboard a minute later. False when it could not. */
  fun copy(c: Context, text: String, secret: Boolean): Boolean {
    val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    val clip = ClipData.newPlainText("", text)
    if (secret && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      // the constant is Android 13's; earlier versions that honour the flag read the same key
      clip.description.extras = PersistableBundle().apply {
        putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
      }
    }
    if (runCatching { cm.setPrimaryClip(clip) }.isFailure) return false
    if (!secret) return true
    copied = text
    due = System.currentTimeMillis() + CodeClip.CLEAR_AFTER_MS
    UI.removePendingRunnable(check)
    UI.post(check, CodeClip.CLEAR_AFTER_MS)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) watch(c.applicationContext as? Application)
    return true
  }

  /**
   * Takes the code off when the minute is up and the clipboard holds it still. Unreadable from behind another app
   * ([focused] false): it waits for this app's next focus, when an empty clipboard means he has cleared it himself.
   */
  private fun clearIfStill(c: Context, focused: Boolean) {
    val text = copied ?: return
    if (System.currentTimeMillis() < due) return
    val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val now = runCatching { cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text }.getOrNull()
    if (now == null && !focused && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return
    copied = null
    if (!CodeClip.holds(now, text)) return
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) cm.clearPrimaryClip() else cm.setPrimaryClip(ClipData.newPlainText("", ""))
    }
  }

  /** Once per process: each time an activity of this app gets the focus while a code waits to go, the check is made. */
  @RequiresApi(Build.VERSION_CODES.Q)
  private fun watch(app: Application?) {
    if (watching || app == null) return
    watching = true
    app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
      override fun onActivityResumed(a: Activity) {
        if (copied == null) return
        val decor = a.window?.decorView ?: return
        if (decor.hasWindowFocus()) return clearIfStill(a, true)
        decor.viewTreeObserver.addOnWindowFocusChangeListener(object : ViewTreeObserver.OnWindowFocusChangeListener {
          override fun onWindowFocusChanged(hasFocus: Boolean) {
            if (!hasFocus) return
            val listener = this
            decor.post { decor.viewTreeObserver.removeOnWindowFocusChangeListener(listener) }
            clearIfStill(a, true)
          }
        })
      }
      override fun onActivityCreated(a: Activity, b: Bundle?) {}
      override fun onActivityStarted(a: Activity) {}
      override fun onActivityPaused(a: Activity) {}
      override fun onActivityStopped(a: Activity) {}
      override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
      override fun onActivityDestroyed(a: Activity) {}
    })
  }
}

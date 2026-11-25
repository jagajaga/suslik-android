/*
 * This file is a part of Telegram X
 * Copyright © 2014 (tgx-android@pm.me)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * File created on 05/04/2015 at 08:53
 */
package org.thunderdog.challegram

import android.content.Context
import androidx.work.Configuration
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import org.thunderdog.challegram.push.FirebaseDeviceTokenRetriever
import org.thunderdog.challegram.service.PushHandler
import org.thunderdog.challegram.telegram.TdlibManager
import org.thunderdog.challegram.unsorted.AppContext
import org.thunderdog.challegram.unsorted.DeviceTokenRetrieverInstance
import org.thunderdog.challegram.unsorted.Settings
import tgx.bridge.*
import tgx.extension.TelegramXExtension
import tgx.flavor.TgxApplication

class BaseApplication : TgxApplication(), Configuration.Provider {
  companion object {
    lateinit var scope: CoroutineScope
  }

  override fun onCreate() {
    super.onCreate()
    scope = MainScope()
    // Suslik: route engine diagnostics to logcat (never contains credentials or message text)
    me.jagajaga.suslik.core.SusEngine.setLogger { message -> android.util.Log.i("Suslik", message) }
    // Tables and code render to the bubble's monospace width; the last one measured, so the first frame is right.
    getSharedPreferences("suslik_mono", MODE_PRIVATE).getInt("columns", 0).takeIf { it > 0 }?.let { me.jagajaga.suslik.core.Markdown.setMonoColumns(it) }

    PushManagerBridge.initialize(
      scope,

      object : PushManagerFactory {
        override fun onCreatePushManager(): PushManager =
          PushHandler()
      },
      object : DeviceTokenRetrieverFactory {
        override fun onCreateNewTokenRetriever(context: Context): DeviceTokenRetriever {
          val defaultTokenRetriever = FirebaseDeviceTokenRetriever()
          val tokenRetriever = TelegramXExtension.createNewTokenRetriever(context)
          return tokenRetriever?.takeIf {
            !BuildConfig.EXPERIMENTAL && (
              Settings.instance().isExperimentEnabled(Settings.EXPERIMENT_FLAG_FORCE_ALTERNATIVE_PUSH_SERVICE) ||
              !defaultTokenRetriever.isAvailable(applicationContext)
            )
          } ?: defaultTokenRetriever
        }
      }
    )

    AppContext.init(applicationContext)
    // Suslik: own notifications for bot replies + the connection service (see SusNotifier).
    me.jagajaga.suslik.notify.SusNotifier.install(this)
    me.jagajaga.suslik.meetings.SusMeetings.install(this) // Meetings: shared code talks to the gateway with this session
    me.jagajaga.suslik.meetings.SusUploads.install(this) // Meetings: this phone's recordings (off until turned on)
    me.jagajaga.suslik.live.SusLive.install(this) // Live: a meeting's words kept on the phone are saved once the server has them
    me.jagajaga.suslik.ui.SusStartup.install(this) // Suslik's picture for the owner, demo data of the native screens

    if (!BuildConfig.EXPERIMENTAL) {
      val deviceTokenRetriever = DeviceTokenRetrieverInstance.get()
      TelegramXExtension.configure(this, deviceTokenRetriever)
      if (deviceTokenRetriever !is FirebaseDeviceTokenRetriever) {
        FirebaseMessaging.getInstance().isAutoInitEnabled = false
      }
    }
  }

  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    TdlibManager.trimMemory(level)
  }

  override val workManagerConfiguration: Configuration
    get() = Configuration.Builder().build()
}
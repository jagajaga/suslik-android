package org.thunderdog.challegram.unsorted

import org.thunderdog.challegram.push.FirebaseDeviceTokenRetriever
import tgx.bridge.DeviceTokenRetriever

object DeviceTokenRetrieverInstance {
  private var deviceTokenRetriever: DeviceTokenRetriever? = null

  @JvmStatic
  @Synchronized
  fun initialize(): Boolean {
    // Suslik: always Firebase (Telegram X's alternative push services are not used).
    val retriever = deviceTokenRetriever ?: FirebaseDeviceTokenRetriever().also { deviceTokenRetriever = it }
    return retriever.initialize(AppContext.get())
  }

  @JvmStatic
  fun get(): DeviceTokenRetriever {
    if (deviceTokenRetriever == null) {
      initialize()
    }
    return deviceTokenRetriever!!
  }
}
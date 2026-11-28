package tgx.bridge

import android.app.Service
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import org.drinkless.tdlib.TdApi.DeviceToken

interface DeviceTokenRetrieverFactory {
  fun onCreateNewTokenRetriever(context: Context): DeviceTokenRetriever
}

interface PushManagerFactory {
  fun onCreatePushManager(): PushManager
}

interface PushManager {
  fun onNewToken (service: Service, token: DeviceToken)
  fun onMessageReceived (service: Service, message: Map<String, Any>, sentTime: Long, ttl: Int)

  fun log(format: String, vararg args: Any)
  fun error(message: String, error: Throwable?)
}

object PushManagerBridge {
  lateinit var applicationScope: CoroutineScope
  lateinit var managerFactory: PushManagerFactory
  lateinit var deviceTokenRetrieverFactory: DeviceTokenRetrieverFactory

  private val manager by lazy {
    managerFactory.onCreatePushManager()
  }

  @JvmStatic fun initialize (
    applicationScope: CoroutineScope,
    managerFactory: PushManagerFactory,
    deviceTokenRetrieverFactory: DeviceTokenRetrieverFactory
  ) {
    this.applicationScope = applicationScope
    this.managerFactory = managerFactory
    this.deviceTokenRetrieverFactory = deviceTokenRetrieverFactory
  }

  @JvmStatic fun onCreateNewTokenRetriever(context: Context): DeviceTokenRetriever =
    deviceTokenRetrieverFactory.onCreateNewTokenRetriever(context)

  @JvmStatic fun onNewToken (service: Service, token: DeviceToken) =
    manager.onNewToken(service, token)

  @JvmStatic fun onMessageReceived (service: Service, payload: Map<String, Any>, sentTime: Long, ttl: Int) =
    manager.onMessageReceived(service, payload, sentTime, ttl)

  // Suslik: nothing initializes the bridge (Telegram X's push handling is gone), so these say nothing. The token
  // retrievers pass the push token and the installation ID in their messages: neither may reach the device's log.
  @JvmStatic fun log(format: String, vararg args: Any) {
    if (::managerFactory.isInitialized) manager.log(format, *args)
  }

  @JvmStatic fun error(format: String, t: Throwable?) {
    if (::managerFactory.isInitialized) manager.error(format, t)
  }
}
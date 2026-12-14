/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.theme.ThemeId
import org.thunderdog.challegram.theme.ThemeManager

/** suslik://settings[/page]: Settings over the chat list. In the demo also suslik://settings/theme-night|theme-light. */
object SusSettingsLinks {
  @JvmStatic
  fun open(activity: MainActivity, page: String?) {
    val tdlib = activity.currentTdlib()
    if (page != null && page.startsWith("theme-")) {
      if (SusDemo.isActive) {
        // The captures switch themes by link: no "Disable Auto Night Mode?" question in the way.
        org.thunderdog.challegram.unsorted.Settings.instance().setAutoNightMode(org.thunderdog.challegram.unsorted.Settings.NIGHT_MODE_NONE)
        val manager = ThemeManager.instance()
        manager.changeGlobalTheme(tdlib, manager.getTheme(when (page) {
          "theme-night" -> ThemeId.DEEP_GREEN
          "theme-light" -> ThemeId.DEEP_GREEN_LIGHT
          "theme-blue-night" -> ThemeId.DEEP_BLUE
          "theme-blue-light" -> ThemeId.DEEP_BLUE_LIGHT
          "theme-classic-night" -> ThemeId.NIGHT_BLUE
          "theme-classic-black" -> ThemeId.NIGHT_BLACK
          else -> ThemeId.BLUE
        }), false, null)
      }
      return
    }
    if (SusDemo.isActive && page != null && page.startsWith("glass-")) {
      // Captures and frame-time runs: glass on/off, and kept on the emulator's software GPU whatever its frame time.
      when (page) {
        "glass-on" -> me.jagajaga.suslik.ui.glass.Glass.setEnabled(true)
        "glass-off" -> me.jagajaga.suslik.ui.glass.Glass.setEnabled(false)
        "glass-keep" -> me.jagajaga.suslik.ui.glass.Glass.keepOnSlowFrames()
        "glass-pause" -> me.jagajaga.suslik.ui.glass.Glass.demoPause()
        "glass-off-meetings" -> { // the Meetings page with glass off, to compare with a screenshot of the opaque look
          me.jagajaga.suslik.ui.glass.Glass.setEnabled(false)
          activity.navigation().navigateTo(SusMeetingSettingsController(activity, tdlib))
        }
      }
      return
    }
    if (SusDemo.isActive && page != null && me.jagajaga.suslik.ui.SusDemoLinks.open(activity, page)) return
    if (SusDemo.isActive) SusDemo.seedUploads(activity)
    // feature: memory.page
    // Settings ▸ Memory import moved to the side menu's Memory page; its link goes there.
    if (page == "memory-import") {
      me.jagajaga.suslik.memory.SusMemoryController.open(activity)
      return
    }
    val nav = activity.navigation()
    // Back from Google's consent page (its "Back to Suslik" link): the connection's page is still open under it.
    if (page == "connections" && (nav.currentStackItem is me.jagajaga.suslik.connect.SusConnectionController ||
        nav.currentStackItem is me.jagajaga.suslik.connect.SusConnectionsController)) return
    // feature: connect.google_setup
    // The guided Google setup; also the page Google's "Back to Suslik" button opens: the wizard is under it already.
    // Google's own page while Google is not connected (a Memory source's "Set up", a Data health row) is the guided setup.
    if (page == "google-setup" || page == "connections-google" &&
        me.jagajaga.suslik.connect.SusConnect.overview?.get("google")?.state.let { it != null && it != "connected" }) {
      if (nav.currentStackItem !is me.jagajaga.suslik.connect.SusGoogleSetupController) {
        nav.navigateTo(me.jagajaga.suslik.connect.SusGoogleSetupController(activity, tdlib))
      }
      return
    }
    val c = when (page) {
      "passkeys" -> SusPasskeysController(activity, tdlib)
      "devices" -> SusDevicesController(activity, tdlib)
      "notifications" -> SusNotificationsController(activity, tdlib)
      "meetings" -> SusMeetingSettingsController(activity, tdlib)
      "uploads" -> SusUploadsController(activity, tdlib)
      "storage" -> SusStorageController(activity, tdlib)
      "updates" -> SusUpdatesController(activity, tdlib)
      "read-aloud" -> SusReadAloudController(activity, tdlib)
      "secure", "secrets" -> me.jagajaga.suslik.secure.SusSecretsController(activity, tdlib)
      // feature: circles.edit
      "circles" -> me.jagajaga.suslik.circles.SusCirclesController(activity, tdlib)
      // feature: peers.pair, asks.outgoing
      "peers" -> me.jagajaga.suslik.circles.SusPeersController(activity, tdlib)
      "asked-by-me" -> me.jagajaga.suslik.circles.SusAskedByMeController(activity, tdlib)
      "backups" -> SusBackupsController(activity, tdlib) // feature: settings.backups
      "secrets-keys" -> me.jagajaga.suslik.secure.SusSecretKeysController(activity, tdlib)
      // One key's page, e.g. suslik://settings/secrets-key-OPENAI_API_KEY (the name only; nothing secret in a link).
      in Regex("secrets-key-[A-Z][A-Z0-9_]{0,99}").let { r -> listOfNotNull(page?.takeIf { it.matches(r) }) } ->
        me.jagajaga.suslik.secure.SusSecretKeyController(activity, tdlib, page!!.removePrefix("secrets-key-"))
      "connections" -> me.jagajaga.suslik.connect.SusConnectionsController(activity, tdlib)
      "import-history" -> me.jagajaga.suslik.connect.SusImportController(activity, tdlib)
      // The first run's optional step, the catalog (Add a service), one connector (e.g. suslik://settings/ext-oura), his own MCP server.
      "setup-connections" -> me.jagajaga.suslik.connect.SusSetupController(activity, tdlib)
      "connectors" -> me.jagajaga.suslik.connect.SusConnectorsController(activity, tdlib)
      "connector-custom" -> me.jagajaga.suslik.connect.SusCustomMcpController(activity, tdlib)
      // A proposed connector's approval sheet (suslik://connector-proposal/<id> comes here, e.g. from its Inbox item).
      in Regex("connector-proposal-[A-Za-z0-9_-]{1,64}").let { r -> listOfNotNull(page?.takeIf { it.matches(r) }) } ->
        me.jagajaga.suslik.connect.SusConnectorApprovalController(activity, tdlib, page!!.removePrefix("connector-proposal-"))
      // One of his add-ons, e.g. suslik://settings/addon-my-slack-backup.
      in Regex("addon-[a-z0-9_-]{1,40}").let { r -> listOfNotNull(page?.takeIf { it.matches(r) }) } ->
        me.jagajaga.suslik.connect.SusExtensionRouter.addon(activity, tdlib, page!!.removePrefix("addon-"))
      // feature: connect.extensions
      // One extension's sheet, e.g. suslik://settings/ext-oura; the old connector-<id> links come to it too. A server
      // that sends no extensions (an older one) and his own connectors (connector-my-…) keep the old connector sheet;
      // a service neither of its lists has goes to the new one, which says so (ExtensionSheet.opensSheet).
      in Regex("(?:ext|connector)-[a-z0-9_-]{1,40}").let { r -> listOfNotNull(page?.takeIf { it.matches(r) }) } -> {
        val id = page!!.substringAfter('-')
        if (!me.jagajaga.suslik.core.ExtensionSheet.opensSheet(me.jagajaga.suslik.connect.SusConnect.known(activity), id)) me.jagajaga.suslik.connect.SusConnectorController(activity, tdlib, id)
        else me.jagajaga.suslik.connect.SusExtensionRouter.sheet(activity, tdlib, id)
      }
      // One connection's page, e.g. suslik://settings/connections-telegram.
      "connections-google", "connections-whatsapp", "connections-telegram", "connections-bot", "connections-tailnet" ->
        me.jagajaga.suslik.connect.SusConnectionController(activity, tdlib, page!!.removePrefix("connections-"))
      // feature: connect.whatsapp
      // One WhatsApp phone's page by its last four digits, e.g. suslik://settings/connections-whatsapp-phone-0042.
      in listOfNotNull(page?.takeIf { it.matches(Regex("connections-whatsapp-phone-[0-9]{4}")) }) ->
        me.jagajaga.suslik.connect.SusConnectionController(activity, tdlib, "whatsapp", phone = page!!.takeLast(4))
      "secrets-google" -> me.jagajaga.suslik.secure.SusGoogleController(activity, tdlib)
      "secrets-slack" -> me.jagajaga.suslik.secure.SusSlackController(activity, tdlib)
      "secrets-selfadmin" -> me.jagajaga.suslik.secure.SusSelfAdminController(activity, tdlib)
      "secrets-payments" -> me.jagajaga.suslik.secure.SusPaymentsController(activity, tdlib)
      "secrets-card", "secure-card" -> me.jagajaga.suslik.secure.SusCardController(activity, tdlib)
      "secrets-limits", "secure-limits" -> me.jagajaga.suslik.secure.SusLimitsController(activity, tdlib)
      "themes" -> org.thunderdog.challegram.ui.SettingsThemeController(activity, tdlib)
      "interface" -> org.thunderdog.challegram.ui.SettingsThemeController(activity, tdlib).apply {
        setArguments(org.thunderdog.challegram.ui.SettingsThemeController.Args(org.thunderdog.challegram.ui.SettingsThemeController.MODE_INTERFACE_OPTIONS))
      }
      else -> SusSettingsController(activity, tdlib)
    }
    // Settings itself is a top-level section (menu button); its pages go over whatever is on screen.
    if (c is SusSettingsController) me.jagajaga.suslik.ui.SusDrawer.openSection(activity, c) else nav.navigateTo(c)
  }
}

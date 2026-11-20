/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.live

import android.app.PendingIntent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import me.jagajaga.suslik.core.SusLink
import me.jagajaga.suslik.settings.tr
import me.jagajaga.suslik.ui.SusLinks
import org.thunderdog.challegram.R

/**
 * Quick settings tile "Live meeting": off → opens the live screen and starts listening (the microphone is only open to
 * an app in front, so starting goes through the screen); on → Stop and save.
 */
// feature: live.panel
class SusLiveTile : TileService() {
  private val onChange: () -> Unit = { update() }

  override fun onStartListening() {
    SusLive.addListener(onChange)
    update()
  }

  override fun onStopListening() {
    SusLive.removeListener(onChange)
  }

  override fun onClick() {
    if (SusLive.listening) {
      SusLive.stop(applicationContext)
      update()
      return
    }
    val pi = PendingIntent.getActivity(this, 0, SusLinks.intent(this, SusLink.live("start")), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    if (android.os.Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(pi)
    else @Suppress("DEPRECATION") startActivityAndCollapse(SusLinks.intent(this, SusLink.live("start")))
  }

  private fun update() {
    val t = qsTile ?: return
    t.icon = Icon.createWithResource(this, R.drawable.baseline_mic_24)
    t.label = tr("Live meeting", "Встреча вживую")
    t.state = if (SusLive.listening) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
    t.subtitle = when {
      SusLive.listening -> tr("Listening · tap to stop", "Слушаю · нажмите, чтобы остановить")
      SusLive.saving -> tr("Saving…", "Сохраняю…")
      else -> tr("Tap to listen", "Нажмите, чтобы слушать")
    }
    t.updateTile()
  }
}

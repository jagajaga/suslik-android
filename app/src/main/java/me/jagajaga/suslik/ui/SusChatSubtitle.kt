/*
 * This file is a part of Suslik, a fork of Telegram X.
 */
package me.jagajaga.suslik.ui

import org.thunderdog.challegram.telegram.ConnectionState

/**
 * The line under a chat's title in the chat header. Every chat is with Suslik's bot, so a static "Суслик" (Telegram's
 * "bot") says nothing: a chat with the bot has no subtitle, and the title sits in the middle of the bar as in
 * Telegram. Live states still show: the connection while it is not up ("connecting…", "waiting for network…"),
 * and the chat action ("typing…") drawn by ComplexHeaderView over the subtitle place.
 */
object SusChatSubtitle {
  /**
   * [status] is what Telegram X's status manager says for the chat (empty for a chat with the bot; a transcript's
   * own line, a pinned/search header etc. come through `forcedSubtitle` and win before this). [connectionText] is
   * only asked for when the connection is not up.
   */
  @JvmStatic
  // feature: connection.status
  fun choose(status: CharSequence?, @ConnectionState connectionState: Int, connectionText: () -> CharSequence?): CharSequence? =
    choose(status, connectionState, me.jagajaga.suslik.core.SusEngine.botConnected(), connectionText)

  /** As above, [botConnected] given: with the live connection up and the gateway's bot down, "Bot offline". */
  @JvmStatic
  fun choose(status: CharSequence?, @ConnectionState connectionState: Int, botConnected: Boolean, connectionText: () -> CharSequence?): CharSequence? =
    choose(status, connectionState, botConnected, null, connectionText)

  /**
   * As above, with the chat's [background] line ("working · 6 min", BackgroundWork.headerLine): shown when nothing
   * more pressing is (the connection, the bot being away).
   */
  @JvmStatic
  fun choose(status: CharSequence?, @ConnectionState connectionState: Int, botConnected: Boolean, background: CharSequence?, connectionText: () -> CharSequence?): CharSequence? {
    if (!status.isNullOrEmpty()) return status
    return when (connectionState) {
      ConnectionState.CONNECTING, ConnectionState.CONNECTING_TO_PROXY, ConnectionState.UPDATING, ConnectionState.WAITING_FOR_NETWORK ->
        connectionText()?.takeIf { it.isNotEmpty() } ?: background?.takeIf { it.isNotEmpty() }
      // Connected, or not known yet at start-up: the chat's background work, unless the bot itself is away.
      else -> if (!botConnected) me.jagajaga.suslik.settings.tr("Bot offline", "Бот не в сети") else background?.takeIf { it.isNotEmpty() }
    }
  }

  /** The header line of [chatId]: as [choose], with its background work. */
  @JvmStatic
  // feature: chat.background_work
  fun forChat(chatId: Long, status: CharSequence?, @ConnectionState connectionState: Int, connectionText: () -> CharSequence?): CharSequence? =
    choose(status, connectionState, me.jagajaga.suslik.core.SusEngine.botConnected(),
      me.jagajaga.suslik.core.BackgroundWork.headerLine(chatId, System.currentTimeMillis(), java.util.Locale.getDefault().language == "ru"), connectionText)

  /**
   * How far down (px) the title moves from its place above a subtitle: by [centreShift] (the distance to the middle
   * of the bar) when nothing is under it, back up as a status ([statusVisibility] 0..1, "typing…") fades in under it.
   * Only in the plain bar: an expanding profile header ([scaleFactor], [avatarExpandFactor]) keeps Telegram X's places.
   */
  @JvmStatic
  fun titleOffset(hasSubtitle: Boolean, statusVisibility: Float, scaleFactor: Float, avatarExpandFactor: Float, centreShift: Float): Float {
    if (hasSubtitle || centreShift <= 0f) return 0f
    val plain = (1f - scaleFactor.coerceIn(0f, 1f)) * (1f - avatarExpandFactor.coerceIn(0f, 1f))
    return centreShift * (1f - statusVisibility.coerceIn(0f, 1f)) * plain
  }
}

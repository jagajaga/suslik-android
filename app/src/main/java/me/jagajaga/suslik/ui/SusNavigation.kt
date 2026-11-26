/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

/**
 * How Suslik moves between screens.
 *
 * - Top-level sections (Chats, Meetings, People, Graphs, Memory, Notes, Inbox, Settings…) are opened from the side menu through
 *   [SusDrawer.openSection], which marks them with `ViewController.setSuslikTopLevel`. They show the menu button,
 *   it opens the side menu, and Back on them opens the side menu too: they never go "back" to Chats.
 * - Every other page sits in the stack with a back arrow that goes back.
 * - A horizontal swipe goes back only in a conversation (a chat, or the recording's transcript chat). On a top-level
 *   section it opens the side menu; anywhere else it does nothing.
 *
 * Telegram X asks [swipe] from its gesture controller (navigation/NavigationGestureController).
 */
object SusNavigation {
  enum class Swipe { BACK, DRAWER, NONE }

  /** The only screens a swipe may take back from: Telegram X's chat screen (also the transcript chat). */
  @JvmField
  val SWIPE_BACK_SCREENS: Set<String> = setOf("org.thunderdog.challegram.ui.MessagesController")

  /** Pages that host a conversation as a tab: the swipe goes back while that tab is on screen. */
  @JvmField
  val SWIPE_BACK_HOSTS: Set<String> = setOf("me.jagajaga.suslik.meetings.SusRecordingController")

  /**
   * What a horizontal swipe does on the screen on top.
   * [usesDrawer]: the screen has the side menu (Chats, or a top-level section); [popup]: a screen that drops down
   * (Telegram X's player), whose vertical swipe closes it.
   */
  @JvmStatic
  fun swipe(conversation: Boolean, usesDrawer: Boolean, popup: Boolean, stackSize: Int): Swipe = when {
    stackSize <= 0 -> Swipe.NONE
    usesDrawer -> Swipe.DRAWER
    stackSize == 1 -> Swipe.NONE
    conversation || popup -> Swipe.BACK
    else -> Swipe.NONE
  }

  /** A screen of class [cls] (or a subclass of one) in [SWIPE_BACK_SCREENS]. */
  @JvmStatic
  fun isConversationScreen(cls: Class<*>?): Boolean = isConversationChain(generateSequence(cls) { it.superclass }.map { it.name }.toList())

  /** [chain]: a class name, then its superclasses' names. */
  @JvmStatic
  fun isConversationChain(chain: List<String>): Boolean = chain.any { it in SWIPE_BACK_SCREENS }

  /**
   * Whether [screen] is a conversation; [conversationTab] tells whether a host page (one of [SWIPE_BACK_HOSTS])
   * shows its conversation tab right now.
   */
  @JvmStatic
  fun isConversation(screen: Any?, conversationTab: () -> Boolean): Boolean {
    screen ?: return false
    return isConversationScreen(screen.javaClass) || (screen.javaClass.name in SWIPE_BACK_HOSTS && conversationTab())
  }
}

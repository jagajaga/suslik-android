package me.jagajaga.suslik.ui

import me.jagajaga.suslik.ui.SusNavigation.Swipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SusNavigationTest {
  /**
   * Guard: the screens that may swipe back. Only conversations: Telegram X's chat screen, and the recording page
   * while its transcript chat is on screen. Adding a screen here is a product decision (the owner asked for swipe-back
   * in conversations only), not a fix for a gesture bug.
   */
  @Test
  fun onlyConversationsSwipeBack() {
    assertEquals(setOf("org.thunderdog.challegram.ui.MessagesController"), SusNavigation.SWIPE_BACK_SCREENS)
    assertEquals(setOf("me.jagajaga.suslik.meetings.SusRecordingController"), SusNavigation.SWIPE_BACK_HOSTS)
  }

  @Test
  fun conversationSwipesBack() {
    assertEquals(Swipe.BACK, SusNavigation.swipe(conversation = true, usesDrawer = false, popup = false, stackSize = 2))
    assertEquals(Swipe.BACK, SusNavigation.swipe(conversation = true, usesDrawer = false, popup = false, stackSize = 5))
  }

  @Test
  fun pagesInTheStackDoNotSwipe() {
    // A person, a note, a recording's summary, a settings page: back arrow only.
    assertEquals(Swipe.NONE, SusNavigation.swipe(conversation = false, usesDrawer = false, popup = false, stackSize = 3))
    assertEquals(Swipe.NONE, SusNavigation.swipe(conversation = false, usesDrawer = false, popup = false, stackSize = 2))
  }

  @Test
  fun topLevelSectionsOpenTheMenu() {
    // Meetings over the chat list (stack 2) and the chat list itself (stack 1): the swipe opens the side menu.
    assertEquals(Swipe.DRAWER, SusNavigation.swipe(conversation = false, usesDrawer = true, popup = false, stackSize = 2))
    assertEquals(Swipe.DRAWER, SusNavigation.swipe(conversation = false, usesDrawer = true, popup = false, stackSize = 1))
  }

  @Test
  fun nothingToGoBackTo() {
    assertEquals(Swipe.NONE, SusNavigation.swipe(conversation = true, usesDrawer = false, popup = false, stackSize = 1))
    assertEquals(Swipe.NONE, SusNavigation.swipe(conversation = false, usesDrawer = true, popup = false, stackSize = 0))
  }

  @Test
  fun popupsKeepTheirDropDown() {
    assertEquals(Swipe.BACK, SusNavigation.swipe(conversation = false, usesDrawer = false, popup = true, stackSize = 2))
  }

  @Test
  fun conversationByClassOrHostTab() {
    assertFalse(SusNavigation.isConversation(null) { true })
    assertFalse(SusNavigation.isConversation("not a screen") { true })
    assertFalse(SusNavigation.isConversationScreen(String::class.java))
    // Not a host class: its "conversation tab" does not count.
    assertFalse(SusNavigation.isConversation(Any()) { true })
    // Telegram X's chat screen and anything built on it.
    assertTrue(SusNavigation.isConversationChain(listOf("org.thunderdog.challegram.ui.MessagesController", "org.thunderdog.challegram.navigation.ViewController")))
    assertTrue(SusNavigation.isConversationChain(listOf("x.MyChat", "org.thunderdog.challegram.ui.MessagesController")))
    assertFalse(SusNavigation.isConversationChain(listOf("me.jagajaga.suslik.people.SusPersonController", "me.jagajaga.suslik.ui.SusProfilePager")))
    assertFalse(SusNavigation.isConversationChain(listOf("org.thunderdog.challegram.ui.InstantViewController")))
  }
}

package me.jagajaga.suslik.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.thunderdog.challegram.telegram.ConnectionState

class SusChatSubtitleTest {
  private val never: () -> CharSequence? = { throw AssertionError("connection text asked for while connected") }

  @Test
  fun chatWithTheBotHasNoSubtitleWhileConnected() {
    // The owner: "in the chat view don't write Суслик, it's obvious".
    assertNull(SusChatSubtitle.choose("", ConnectionState.CONNECTED, never))
    assertNull(SusChatSubtitle.choose(null, ConnectionState.CONNECTED, never))
    // Before the first connection update: nothing either ("initializing" would flash on every open).
    assertNull(SusChatSubtitle.choose("", ConnectionState.UNKNOWN, never))
  }

  @Test
  fun connectionShowsWhileItIsNotUp() {
    for (state in listOf(ConnectionState.CONNECTING, ConnectionState.CONNECTING_TO_PROXY, ConnectionState.UPDATING, ConnectionState.WAITING_FOR_NETWORK)) {
      assertEquals("connecting…", SusChatSubtitle.choose("", state) { "connecting…" })
    }
    assertNull(SusChatSubtitle.choose("", ConnectionState.CONNECTING) { "" })
  }

  @Test
  fun aChatsOwnLineWins() {
    // A chat whose status manager line is not empty (a transcript's basic group) keeps it, connected or not.
    assertEquals("3 members", SusChatSubtitle.choose("3 members", ConnectionState.CONNECTED, never))
    assertEquals("3 members", SusChatSubtitle.choose("3 members", ConnectionState.CONNECTING, never))
  }

  @Test
  fun titleCentresWithNothingUnderIt() {
    assertEquals(11f, SusChatSubtitle.titleOffset(hasSubtitle = false, statusVisibility = 0f, scaleFactor = 0f, avatarExpandFactor = 0f, centreShift = 11f), 0f)
    // A subtitle: Telegram X's place.
    assertEquals(0f, SusChatSubtitle.titleOffset(hasSubtitle = true, statusVisibility = 0f, scaleFactor = 0f, avatarExpandFactor = 0f, centreShift = 11f), 0f)
  }

  @Test
  fun typingLiftsTheTitleBack() {
    assertEquals(0f, SusChatSubtitle.titleOffset(false, statusVisibility = 1f, scaleFactor = 0f, avatarExpandFactor = 0f, centreShift = 11f), 0f)
    assertEquals(5.5f, SusChatSubtitle.titleOffset(false, statusVisibility = .5f, scaleFactor = 0f, avatarExpandFactor = 0f, centreShift = 11f), 1e-4f)
  }

  @Test
  fun expandingProfileHeaderKeepsItsPlaces() {
    assertEquals(0f, SusChatSubtitle.titleOffset(false, 0f, scaleFactor = 1f, avatarExpandFactor = 0f, centreShift = 11f), 0f)
    assertEquals(0f, SusChatSubtitle.titleOffset(false, 0f, scaleFactor = 0f, avatarExpandFactor = 1f, centreShift = 11f), 0f)
  }

  @Test
  fun backgroundWorkShowsWhenNothingMorePressingDoes() {
    val never = { error("not asked") }
    assertEquals("working · 6 min", SusChatSubtitle.choose("", ConnectionState.CONNECTED, true, "working · 6 min", never))
    assertNull(SusChatSubtitle.choose("", ConnectionState.CONNECTED, true, null, never))
    assertEquals("typing…", SusChatSubtitle.choose("typing…", ConnectionState.CONNECTED, true, "working · 6 min", never))
    assertEquals("connecting…", SusChatSubtitle.choose("", ConnectionState.CONNECTING, true, "working · 6 min") { "connecting…" })
    assertEquals("Bot offline", SusChatSubtitle.choose("", ConnectionState.CONNECTED, false, "working · 6 min", never))
  }
}

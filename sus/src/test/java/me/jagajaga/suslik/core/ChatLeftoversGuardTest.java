package me.jagajaga.suslik.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Telegram X's leftovers in a chat and the chat list stay gone (the review's L3, L7, L8 and the empty chat list).
 * Read from the sources (run from sus/, as CI does):
 *
 * <ul>
 * <li>the chat's emoji panel is emoji only: built without media (no sticker, GIF or trending page), never switched
 *     back to media, and without Telegram's premium features (the trending emoji tab);</li>
 * <li>chat search has no sender filter (canSearchByUserId answers false before anything else), and no calendar while
 *     the engine cannot jump to a date;</li>
 * <li>Settings → Interface: no "Remember media grouping" row, and the swipe row is a single switch, as nothing but
 *     reply swipes (needChatQuickShare answers false);</li>
 * <li>the empty chat list offers a chat with the assistant and invites no contacts; it, the empty folder and the empty
 *     archive share one look: an iconized empty item, then one action row in a card (addEmptyAction), on the page
 *     background with the rounded cards of every other list.</li>
 * </ul>
 */
public class ChatLeftoversGuardTest {
  static final Path TGX = UpstreamPromosGuardTest.TGX;
  static final String MESSAGES = UpstreamPromosGuardTest.code(TGX.resolve("ui/MessagesController.java"));
  static final String THEME = UpstreamPromosGuardTest.code(TGX.resolve("ui/SettingsThemeController.java"));
  static final String SETTINGS = UpstreamPromosGuardTest.code(TGX.resolve("unsorted/Settings.java"));
  static final String CHATS = UpstreamPromosGuardTest.code(TGX.resolve("ui/ChatsController.java"));

  @Test
  public void emojiPanelIsEmojiOnly () {
    Matcher m = Pattern.compile("emojiLayout\\.initWithMediasEnabled\\(this, (\\w+),").matcher(MESSAGES);
    assertTrue("the chat builds its emoji panel", m.find());
    assertTrue("the chat's emoji panel is built without media", m.group(1).equals("false"));
    assertFalse("the chat's emoji panel has one initWithMediasEnabled", m.find());
    assertFalse("the chat never switches its emoji panel to media", MESSAGES.contains("emojiLayout.setAllowMedia("));
    assertTrue("no premium emoji features in a chat", MESSAGES.contains("emojiLayout.setAllowPremiumFeatures(false)"));
  }

  @Test
  public void chatSearchHasNoSenderFilter () {
    String body = UpstreamPromosGuardTest.body(MESSAGES, "private boolean canSearchByUserId (").trim();
    assertTrue("canSearchByUserId answers false first", body.startsWith("if (true) return false;"));
    // No calendar either, as long as the engine cannot jump to a date (it answers GetChatMessageByDate "unsupported").
    String engine = UpstreamPromosGuardTest.code(java.nio.file.Paths.get("src/main/java/me/jagajaga/suslik/core/SusEngine.java"));
    if (!engine.contains("TdApi.GetChatMessageByDate.CONSTRUCTOR")) {
      assertTrue("the calendar button is hidden", MESSAGES.contains("searchJumpToDateButton.setVisibility(View.GONE);"));
    }
  }

  @Test
  public void interfaceHasNoTelegramToggles () {
    assertFalse("no Remember media grouping row", THEME.contains("R.string.RememberAlbumSetting"));
    assertFalse("no Swipe actions picker", THEME.contains("R.string.ChatQuickActions"));
    assertTrue("the swipe row is one switch",
      THEME.contains("new ListItem(ListItem.TYPE_RADIO_SETTING, R.id.btn_chatSwipes, 0, R.string.SwipeToReply)"));
    String share = UpstreamPromosGuardTest.body(SETTINGS, "public boolean needChatQuickShare (").trim();
    assertTrue("swipe to share is off", share.startsWith("return false;"));
  }

  @Test
  public void emptyChatListOffersAChat () {
    String prepare = UpstreamPromosGuardTest.body(CHATS, "private void prepareNoChats (");
    assertFalse("no contacts invitation", prepare.contains("btn_invite") || prepare.contains("InviteContacts")
      || prepare.contains("ShowContacts") || prepare.contains("TYPE_CHATS_PLACEHOLDER"));
    int empty = prepare.indexOf("R.string.SusNoChats");
    assertTrue("the main list's empty state is Suslik's", empty >= 0);
    String state = prepare.substring(prepare.lastIndexOf("new ListItem(", empty), prepare.indexOf("}", empty));
    assertTrue("an iconized empty item, as the empty folder and archive", state.startsWith("new ListItem(ListItem.TYPE_ICONIZED_EMPTY,"));
    assertTrue("then its action through the shared helper", state.contains("addEmptyAction(items, R.id.btn_suslikStartChat,"));
    // One look for every empty list: each action through addEmptyAction (a settings row in a card), none built here.
    Matcher actions = Pattern.compile("addEmptyAction\\(").matcher(prepare);
    int n = 0;
    while (actions.find()) n++;
    assertTrue("the folder, archive and main empty states all use addEmptyAction", n == 3);
    assertFalse("no empty state builds its own button", prepare.contains("TYPE_BUTTON"));
    assertTrue("the empty list has the page background and cards of the other lists",
      prepare.contains("ViewSupport.setThemedBackground(noChatsView, ColorId.background, this)")
        && prepare.contains("GlassCards.attach(noChatsView)"));
    assertTrue("the button starts a chat as the pencil does",
      prepare.contains("viewId == R.id.btn_suslikStartChat") && prepare.contains("SusActions.newChat("));
  }
}

package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Guard against menu items that look as if they worked (owner, 0.29.1.51432: "not every menu point is working, for
 * example mark unread" — ToggleChatIsMarkedAsUnread was answered Ok and did nothing).
 *
 * The items of the visible menus are read from the app's sources (chat list long-press, chat preview, archive row,
 * selection bars, the chat header's ⋮, the message menu). Every item must be classified below: the TdApi functions it
 * sends, or what it does on the phone, or why Suslik never shows it. A new item fails the first test until it is
 * classified; a function a menu sends must be served by the engine (never {@link SusEngine#ACK_ONLY}, never
 * "unsupported") and have a check here (or in a named test) that it changes what it should.
 */
public class MenuFunctionsTest {
  private static final Path APP = Paths.get("..", "app", "src", "main", "java");

  /** Where the menus are built: file, and the start of the method (or array) whose items are offered. */
  private static final String[][] MENUS = {
    {"org/thunderdog/challegram/telegram/TdlibUi.java", "public void showChatOptions ("},
    {"org/thunderdog/challegram/telegram/TdlibUi.java", "public final ForceTouchView.ActionListener createSimpleChatActions ("},
    {"org/thunderdog/challegram/telegram/TdlibUi.java", "public void showArchiveOptions ("},
    {"org/thunderdog/challegram/telegram/TdlibUi.java", "public void addDeleteChatOptions ("},
    {"org/thunderdog/challegram/ui/MessagesController.java", "public void showMore () {"},
    {"org/thunderdog/challegram/ui/MessagesController.java", "public void fillMenuItems (int id, HeaderView header, LinearLayout menu) {"},
    {"org/thunderdog/challegram/ui/ChatsController.java", "public void onMenuItemPressed (int id, View view) {"},
    {"org/thunderdog/challegram/ui/ChatsController.java", "public void fillMenuItems (int id, HeaderView header, LinearLayout menu) {"},
    {"org/thunderdog/challegram/component/chat/MessageView.java", "public static Object fillMessageOptions ("},
    {"org/thunderdog/challegram/component/chat/MessageView.java", "private static final int[] SUSLIK_MESSAGE_OPTIONS = {"},
    {"me/jagajaga/suslik/ui/SusMessageActions.java", "public static void addOptions ("},
    {"org/thunderdog/challegram/ui/MainController.java", "public void fillMenuItems (int id, HeaderView header, LinearLayout menu) {"},
    {"org/thunderdog/challegram/ui/MainController.java", "public void suslikShowMore () {"},
  };

  private static final String ENGINE = "engine"; // checked by changesWhatEachMenuFunctionShould below

  /** Function -> where its effect is checked (this test, or the test class that does). */
  private static final Map<String, String> CHECKED = new LinkedHashMap<>();
  static {
    for (String f : new String[] {"ToggleChatIsMarkedAsUnread", "ViewMessages", "OpenChat", "SetChatNotificationSettings", "ToggleChatIsPinned",
      "SetPinnedChats", "AddChatToList", "DeleteChatHistory", "SetChatTitle", "ChatAvatar", "Api", "DownloadFile", "DeleteFile",
      "DeleteMessages", "SearchChatMessages", "GetMessageTables", "GetChats"}) {
      CHECKED.put(f, ENGINE);
    }
    CHECKED.put("SendMessage", "RepliesTest");
    CHECKED.put("EditMessageText", "DeliveryTest");
    CHECKED.put("ResendMessages", "OutboxTest");
    CHECKED.put("SetFavourite", "FavouritesTest");
    CHECKED.put("ContinueChat", "NewThreadTest");
    CHECKED.put("EditLast", "EditLastTest");
    CHECKED.put("GetMessageMarkdown", "OutboxTest");
    CHECKED.put("GetChatFolder", "SusFoldersTest");
    CHECKED.put("EditChatFolder", "SusFoldersTest");
  }

  /** Menu item -> "fn:A,B" (TdApi or SusFunctions functions it sends), "local:…" or "hidden:…" (why it never shows). */
  private static final Map<String, String> ITEMS = new TreeMap<>();
  private static void item (String spec, String... ids) {
    for (String id : ids) ITEMS.put(id, spec);
  }
  static {
    // Chat list long-press (and the chat header's title, and the selection bar's single-chat paths)
    item("local: enters multi-select", "btn_selectChat", "more_btn_selectAll");
    item("fn:SetChatTitle", "btn_suslikRename");
    item("fn:ChatAvatar", "btn_suslikAvatarRegenerate", "btn_suslikAvatarEmoji");
    item("fn:SetChatNotificationSettings", "btn_suslikMute", "btn_notifications", "btn_mute", "menu_btn_muteUnmute");
    item("local: opens the meeting in Meetings", "btn_suslikOpenMeeting");
    item("fn:Api", "btn_suslikExport");
    item("fn:Api", "menu_btn_suslikChatAbout"); // "Chat about these": POST /api/v1/chats/merge
    item("local: forwards into a new chat (the forward picker's pencil)", "menu_btn_suslikPickerNewChat");
    item("fn:ToggleChatIsPinned", "btn_pinChat", "btn_unpinChat", "btn_pinUnpinChat");
    item("fn:ToggleChatIsPinned,SetPinnedChats", "menu_btn_pinUnpin");
    item("fn:AddChatToList", "btn_archiveChat", "btn_unarchiveChat", "btn_archiveUnarchiveChat", "more_btn_archive", "more_btn_unarchive");
    item("fn:ViewMessages,ToggleChatIsMarkedAsUnread,GetChats", "btn_markChatAsRead", "more_btn_markAsRead");
    item("fn:ToggleChatIsMarkedAsUnread", "btn_markChatAsUnread", "more_btn_markAsUnread");
    item("fn:DeleteChatHistory", "btn_removeChatFromList", "btn_removeChatFromListOrClearHistory", "menu_btn_delete");
    item("hidden: Config.CALL_FROM_PREVIEW is false", "btn_phone_call");
    item("hidden: no public service announcement chats", "btn_removePsaChatFromList");
    item("hidden: Tdlib.canClearHistory is false (history lives in the bot)", "btn_clearChatHistory", "more_btn_clearHistory");
    item("hidden: Tdlib.suggestStopBot is false", "btn_removeChatFromListAndStop");
    item("hidden: groups only, every Suslik chat is private", "btn_returnToChat", "btn_manageGroup", "btn_openLinkedChat", "btn_openDirectMessages", "btn_deleteThread");
    item("hidden: chat.canBeReported is false", "btn_reportChat", "more_btn_report", "menu_btn_report");
    // Chat header ⋮
    item("fn:SearchChatMessages", "btn_search");
    item("fn:EditLast", "btn_suslikEditLast");
    item("fn:GetMessageMarkdown", "btn_suslikExportMessage", "btn_suslikExportText");
    item("local: a picture of the bubble on screen, shared", "btn_suslikExportPicture");
    item("hidden: the bot user has no command list (findHelpCommand / findSettingsCommand)", "btn_botHelp", "btn_botSettings");
    item("hidden: debug builds only", "btn_debugShowHideBottomBar", "btn_sendScreenshotNotification");
    item("hidden: secret chats only", "btn_setPasscode");
    item("hidden: TD.suggestSharingContact is false for the bot", "btn_shareMyContact");
    item("hidden: no pinned messages (GetChatPinnedMessage answers not found)", "btn_showPinnedMessage", "menu_btn_unpinAll");
    item("hidden: no scheduled messages", "btn_viewScheduled", "menu_btn_viewScheduled", "menu_btn_send");
    // Chats header and its selection bar
    item("local: opens Settings / search / the more menu / clears search", "menu_btn_settings", "menu_btn_search", "menu_btn_more", "menu_btn_clear");
    // Folders (core/SusFolders): "Add to folder" opens the folder list (AddChatToList), "Remove from folder" edits it.
    item("fn:AddChatToList", "btn_addChatToFolder", "more_btn_addToFolder");
    item("fn:GetChatFolder,EditChatFolder", "btn_removeChatFromFolder", "more_btn_removeFromFolder");
    // The chat header's ⋮ "Folders…": a tick adds (AddChatToList), an untick edits the folder.
    item("fn:AddChatToList,GetChatFolder,EditChatFolder", "btn_suslikChatFolders");
    item("fn:Api", "btn_suslikKeepVisible"); // Keep visible: PUT/DELETE /api/v1/organiser/keep/:chatId
    // The chat list's header: the folders dropdown, and its ⋮ "Tidy chats now" (POST /api/v1/organiser/tidy, TidyNowTest).
    item("local: opens the folders dropdown", "menu_btn_suslikFolders");
    item("fn:Api", "btn_suslikTidyNow");

    // Chat header and its message selection bar
    item("local: header buttons of the chat (gallery picker, search arrows, ⋮)", "menu_btn_gallery", "menu_btn_up", "menu_btn_down", "menu_btn_stopwatch");
    item("hidden: wallpaper preview only", "menu_btn_share");
    item("local: selects the messages in between", "menu_btn_selectInBetween");
    item("local: the selection's actions that do not fit beside the count", "menu_btn_suslikSelectMore");
    item("local: in-bubble text selection", "menu_btn_suslikSelectText", "btn_suslikSelectText");
    item("fn:DeleteFile", "menu_btn_clearCache", "btn_deleteFile");
    item("local: copies the text", "btn_messageCopy", "menu_btn_copy");
    item("fn:DeleteMessages", "btn_messageDelete");
    item("fn:EditMessageText", "btn_messageEdit", "menu_btn_edit");
    item("fn:ResendMessages", "btn_messageResend", "menu_btn_retry");
    item("fn:DownloadFile", "btn_downloadFile", "btn_suslikOpenWith", "btn_suslikSave", "btn_suslikShare");
    item("local: the rest of the same filtered list", "btn_messageMore");
    item("local: the reply's thinking steps sheet", "btn_suslikShowSteps");
    item("fn:GetMessageTables", "btn_suslikTable");
    item("local: enters message selection", "btn_messageSelect");
    item("fn:SendMessage", "btn_suslikReply", "menu_btn_reply");
    item("fn:GetChats,SendMessage", "btn_suslikForward", "menu_btn_forward");
    item("fn:SetFavourite", "btn_suslikFavourite");
    item("fn:ContinueChat,Api", "btn_suslikContinueNew"); // "Continue in new chat"; Move sends POST …/continue/automations
    item("hidden: media pager only", "menu_btn_view");
  }

  // ---- 1. Every visible item is classified --------------------------------------------------------------------

  @Test
  public void everyMenuItemIsClassified () throws Exception {
    Map<String, Set<String>> found = menuItems();
    List<String> missing = new ArrayList<>();
    int count = 0;
    for (Map.Entry<String, Set<String>> e : found.entrySet()) {
      for (String id : e.getValue()) {
        count++;
        if (!ITEMS.containsKey(id)) missing.add(id + " (" + e.getKey() + ")");
      }
    }
    assertTrue("only " + count + " menu items found: is the scan still reading the menus?", count > 40);
    assertTrue("menu items nobody has checked; classify them in MenuFunctionsTest.ITEMS (fn:…, local:… or hidden:…): " + missing, missing.isEmpty());
    // The chat list's menu, as the owner's screenshot shows it, is all there.
    Set<String> chatList = found.get("TdlibUi.java/showChatOptions");
    for (String id : new String[] {"btn_selectChat", "btn_suslikRename", "btn_suslikAvatarRegenerate", "btn_suslikAvatarEmoji", "btn_suslikMute",
      "btn_suslikExport", "btn_pinChat", "btn_archiveChat", "btn_markChatAsUnread", "btn_removeChatFromList"}) {
      assertTrue(id + " is gone from the chat list menu", chatList.contains(id));
    }
  }

  @Test
  public void everyMenuFunctionIsServedNotAcknowledged () throws Exception {
    String engine = new String(Files.readAllBytes(Paths.get("src/main/java/me/jagajaga/suslik/core/SusEngine.java")));
    Set<String> functions = new TreeSet<>();
    for (String spec : ITEMS.values()) {
      if (spec.startsWith("fn:")) for (String f : spec.substring(3).split(",")) functions.add(f.trim());
    }
    for (String f : functions) {
      int constructor = constructorOf(f);
      assertFalse(f + " is answered Ok without doing anything (SusEngine.ACK_ONLY), but a menu item sends it", SusEngine.ACK_ONLY.contains(constructor));
      assertTrue(f + " has no case in SusEngine: it would be answered \"unsupported\"",
        engine.contains("case TdApi." + f + ".CONSTRUCTOR") || engine.contains("case SusFunctions." + f + ".CONSTRUCTOR"));
      String where = CHECKED.get(f);
      assertNotNull(f + " is sent by a menu item but nothing checks what it does: add it to changesWhatEachMenuFunctionShould", where);
      if (!ENGINE.equals(where)) Class.forName("me.jagajaga.suslik.core." + where); // the named test exists
    }
  }

  private static int constructorOf (String name) throws Exception {
    Class<?> c;
    try {
      c = Class.forName("org.drinkless.tdlib.TdApi$" + name);
    } catch (ClassNotFoundException e) {
      c = Class.forName("me.jagajaga.suslik.core.SusFunctions$" + name);
    }
    return c.getField("CONSTRUCTOR").getInt(null);
  }

  /** "File/method" -> R.id names offered there (blocks under {@code if (false …)} are not offered). */
  static Map<String, Set<String>> menuItems () throws Exception {
    Map<String, Set<String>> out = new LinkedHashMap<>();
    for (String[] m : MENUS) {
      String s = new String(Files.readAllBytes(APP.resolve(m[0])));
      int at = s.indexOf(m[1]);
      assertTrue("menu not found: " + m[1] + " in " + m[0], at >= 0);
      int open = s.indexOf('{', at + m[1].length() - 1);
      String body = dropDisabled(s.substring(open, close(s, open) + 1));
      Set<String> ids = new TreeSet<>();
      boolean header = m[1].startsWith("public void fillMenuItems");
      boolean array = m[1].contains("SUSLIK_MESSAGE_OPTIONS");
      Matcher calls = Pattern.compile(header ? "addButton\\(menu,\\s*R\\.id\\.(\\w+)" : array ? "R\\.id\\.(\\w+)" : "(?:ids\\.append\\(|add\\(ids, icons, strings, )([^;]*);").matcher(body);
      while (calls.find()) {
        Matcher r = Pattern.compile("R\\.id\\.(\\w+)").matcher(header || array ? "R.id." + calls.group(1) : calls.group(1));
        while (r.find()) ids.add(r.group(1));
      }
      String file = m[0].substring(m[0].lastIndexOf('/') + 1);
      String method = m[1].replaceAll("^.*?(\\w+) *[({=].*$", "$1");
      out.computeIfAbsent(file + "/" + method, k -> new TreeSet<>()).addAll(ids);
    }
    return out;
  }

  private static int close (String s, int open) {
    int depth = 0;
    for (int i = open; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '{') depth++;
      else if (c == '}' && --depth == 0) return i;
    }
    return s.length() - 1;
  }

  private static String dropDisabled (String s) {
    StringBuilder b = new StringBuilder();
    int i = 0;
    while (true) {
      int k = s.indexOf("if (false", i);
      if (k < 0) return b.append(s.substring(i)).toString();
      b.append(s, i, k);
      i = close(s, s.indexOf('{', k)) + 1;
    }
  }

  // ---- 2. Each function a menu sends changes what it should ----------------------------------------------------

  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(20_000);
  private final List<TdApi.Object> seen = new ArrayList<>();
  private final BlockingQueue<Long> notified = new ArrayBlockingQueue<>(100);
  private final List<Long> forgotten = new ArrayList<>();

  @After
  public void reset () {
    SusEngine.setNotifier(null);
    SusEngine.setAppInBackground(false);
    FakeBackend.setMenuStateFile(null);
  }

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  private static void ok (TdApi.Object r) {
    assertTrue("expected Ok, got " + r, r instanceof TdApi.Ok);
  }

  @SuppressWarnings("unchecked")
  private <T extends TdApi.Object> T await (Class<T> type, Predicate<T> match) throws InterruptedException {
    for (TdApi.Object o : seen) if (type.isInstance(o) && match.test((T) o)) return (T) o;
    long deadline = System.currentTimeMillis() + 10_000;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(100, TimeUnit.MILLISECONDS);
      if (o == null) continue;
      seen.add(o);
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    fail("timed out waiting for " + type.getSimpleName());
    return null;
  }

  private void forget () {
    seen.clear();
    updates.clear();
  }

  private Client signedIn (long[] locallyMuted) throws Exception {
    SusEngine.closeAllForTest(); // earlier tests' engines would act on this notifier too
    SusEngine.setNotifier(new SusEngine.Notifier() {
      @Override public boolean onBotMessage (long chatId, String chatTitle, String botName, String preview, long messageId, boolean silent) {
        if (preview.contains("menutest")) notified.add(chatId);
        return true;
      }
      @Override public long[] locallyMutedChats () {
        List<Long> left = new ArrayList<>();
        for (long id : locallyMuted) if (!forgotten.contains(id)) left.add(id);
        long[] out = new long[left.size()];
        for (int i = 0; i < out.length; i++) out[i] = left.get(i);
        return out;
      }
      @Override public void forgetLocalMute (long chatId) {
        synchronized (forgotten) {
          forgotten.add(chatId);
        }
      }
    });
    File dir = Files.createTempDirectory("sus-menus").toFile();
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    ok(call(client, p));
    ok(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")));
    ok(call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 50)));
    return client;
  }

  private long chatId (Client client, String title) throws Exception {
    for (TdApi.ChatList list : new TdApi.ChatList[] {new TdApi.ChatListMain(), new TdApi.ChatListArchive()}) {
      TdApi.Chats chats = (TdApi.Chats) call(client, new TdApi.GetChats(list, 100));
      for (long id : chats.chatIds) {
        if (title.equals(((TdApi.Chat) call(client, new TdApi.GetChat(id))).title)) return id;
      }
    }
    fail("no chat " + title);
    return 0;
  }

  private static TdApi.Chat chat (Client client, long id) throws Exception {
    return (TdApi.Chat) call(client, new TdApi.GetChat(id));
  }

  private static TdApi.ChatNotificationSettings muted (boolean on) {
    TdApi.ChatNotificationSettings s = TdFactory.notificationSettings(false);
    s.useDefaultMuteFor = !on;
    s.muteFor = on ? Integer.MAX_VALUE : 0;
    return s;
  }

  @Test
  public void changesWhatEachMenuFunctionShould () throws Exception {
    Client client = signedIn(new long[0]);
    long code = chatId(client, "Code review");
    long week = chatId(client, "Week plan");
    long varmond = chatId(client, "Trip to Varmond");

    // Mark as unread: the dot, kept by the server, the menu then offers Mark as read (canMarkAsRead); opening clears it.
    forget();
    ok(call(client, new TdApi.ToggleChatIsMarkedAsUnread(code, true)));
    await(TdApi.UpdateChatIsMarkedAsUnread.class, u -> u.chatId == code && u.isMarkedAsUnread);
    assertTrue(chat(client, code).isMarkedAsUnread);
    TdApi.UpdateUnreadChatCount counter = await(TdApi.UpdateUnreadChatCount.class, u -> u.chatList instanceof TdApi.ChatListMain && u.markedAsUnreadCount == 1);
    assertTrue("a marked chat counts as unread", counter.unreadCount >= 1);
    forget();
    ok(call(client, new TdApi.OpenChat(code)));
    await(TdApi.UpdateChatIsMarkedAsUnread.class, u -> u.chatId == code && !u.isMarkedAsUnread);
    Thread.sleep(400); // the server's answer
    assertFalse(chat(client, code).isMarkedAsUnread);
    ok(call(client, new TdApi.CloseChat(code)));
    // Mark as read on a marked chat (Tdlib.markChatAsRead sends both)
    ok(call(client, new TdApi.ToggleChatIsMarkedAsUnread(code, true)));
    forget();
    ok(call(client, new TdApi.ToggleChatIsMarkedAsUnread(code, false)));
    await(TdApi.UpdateChatIsMarkedAsUnread.class, u -> u.chatId == code && !u.isMarkedAsUnread);

    // Mark as read with unread replies: Trip to Varmond has two.
    TdApi.Chat trip = chat(client, varmond);
    assertEquals(2, trip.unreadCount);
    forget();
    ok(call(client, new TdApi.ViewMessages(varmond, new long[] {trip.lastMessage.id}, new TdApi.MessageSourceChatList(), true)));
    await(TdApi.UpdateChatReadInbox.class, u -> u.chatId == varmond && u.unreadCount == 0);

    // Mute: the chat's settings say muted (the list's muted icon, the menu's "Unmute"), and back.
    forget();
    ok(call(client, new TdApi.SetChatNotificationSettings(week, muted(true))));
    await(TdApi.UpdateChatNotificationSettings.class, u -> u.chatId == week && TdFactory.isMuted(u.notificationSettings));
    assertTrue(TdFactory.isMuted(chat(client, week).notificationSettings));
    forget();
    ok(call(client, new TdApi.SetChatNotificationSettings(week, muted(false))));
    await(TdApi.UpdateChatNotificationSettings.class, u -> u.chatId == week && !TdFactory.isMuted(u.notificationSettings));

    // Pin, unpin; the selection bar's pin of several at once.
    forget();
    ok(call(client, new TdApi.ToggleChatIsPinned(new TdApi.ChatListMain(), week, true)));
    await(TdApi.UpdateChatPosition.class, u -> u.chatId == week && u.position.isPinned);
    long[] main = ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 100))).chatIds;
    assertEquals("a pinned chat goes to the top", week, main[0]);
    TdApi.UpdateChatPosition pinnedAt = await(TdApi.UpdateChatPosition.class, u -> u.chatId == week && u.position.isPinned);
    for (long other : main) {
      if (other == week) continue;
      TdApi.Chat o = chat(client, other);
      if (o.positions.length > 0) assertTrue("Telegram X sorts by order alone: a pinned chat needs the highest", pinnedAt.position.order > o.positions[0].order);
    }
    forget();
    ok(call(client, new TdApi.ToggleChatIsPinned(new TdApi.ChatListMain(), week, false)));
    await(TdApi.UpdateChatPosition.class, u -> u.chatId == week && !u.position.isPinned);
    forget();
    ok(call(client, new TdApi.SetPinnedChats(new TdApi.ChatListMain(), new long[] {code, week})));
    await(TdApi.UpdateChatPosition.class, u -> u.chatId == code && u.position.isPinned);
    await(TdApi.UpdateChatPosition.class, u -> u.chatId == week && u.position.isPinned);
    ok(call(client, new TdApi.SetPinnedChats(new TdApi.ChatListMain(), new long[0])));
    assertFalse(chat(client, code).positions[0].isPinned);

    // Archive: in the archive list, reachable there; Unarchive brings it back.
    forget();
    ok(call(client, new TdApi.AddChatToList(week, new TdApi.ChatListArchive())));
    await(TdApi.UpdateChatAddedToList.class, u -> u.chatId == week && u.chatList instanceof TdApi.ChatListArchive);
    long[] archive = ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListArchive(), 100))).chatIds;
    assertTrue(contains(archive, week));
    assertFalse(contains(((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 100))).chatIds, week));
    await(TdApi.UpdateUnreadChatCount.class, u -> u.chatList instanceof TdApi.ChatListArchive && u.totalCount == 1);
    ok(call(client, new TdApi.AddChatToList(week, new TdApi.ChatListMain())));
    assertTrue(contains(((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 100))).chatIds, week));

    // Rename
    forget();
    ok(call(client, new TdApi.SetChatTitle(week, "Week plan, renamed")));
    await(TdApi.UpdateChatTitle.class, u -> u.chatId == week && u.title.equals("Week plan, renamed"));

    // New picture: arrives as a chat update; Use emoji only takes it away. The main chat's picture is fixed.
    forget();
    ok(call(client, new SusFunctions.ChatAvatar(code, true)));
    await(TdApi.UpdateChatPhoto.class, u -> u.chatId == code && u.photo != null);
    assertNotNull(chat(client, code).photo);
    forget();
    ok(call(client, new SusFunctions.ChatAvatar(code, false)));
    await(TdApi.UpdateChatPhoto.class, u -> u.chatId == code && u.photo == null);
    long mainChat = chatId(client, "Суслик Ассистант");
    assertTrue(SusEngine.chatHasFixedAvatar(mainChat));
    assertFalse(SusEngine.chatHasFixedAvatar(code));
    TdApi.Object refused = call(client, new SusFunctions.ChatAvatar(mainChat, true));
    assertTrue(refused instanceof TdApi.Error && ((TdApi.Error) refused).code == 409);

    // Export as Markdown: a file name and the conversation.
    TdApi.Object exported = call(client, new SusFunctions.Api("GET", "/api/v1/chats/" + code + "/export", null));
    assertTrue("" + exported, exported instanceof TdApi.Text);
    org.json.JSONObject export = new org.json.JSONObject(((TdApi.Text) exported).text);
    assertTrue(export.getString("filename").endsWith(".md"));
    assertTrue(export.getString("markdown").contains("resumable.py"));

    // Search in the chat (header ⋮)
    TdApi.SearchChatMessages search = new TdApi.SearchChatMessages();
    search.chatId = varmond;
    search.query = "Strand";
    search.limit = 20;
    TdApi.Object found = call(client, search);
    assertTrue("" + found, found instanceof TdApi.FoundChatMessages && ((TdApi.FoundChatMessages) found).messages.length > 0);

    // Message menu: Open table, Save / Open with / Share (DownloadFile), Delete from cache, Delete.
    TdApi.Messages history = (TdApi.Messages) call(client, new TdApi.GetChatHistory(varmond, 0, 0, 100, false));
    TdApi.Message table = null, photo = null;
    for (TdApi.Message m : history.messages) {
      if (m.content instanceof TdApi.MessageText && ((TdApi.MessageText) m.content).text.text.contains("Puffair")) table = m;
      if (m.content instanceof TdApi.MessagePhoto) photo = m;
    }
    assertNotNull(table);
    TdApi.Object tables = call(client, new SusFunctions.GetMessageTables(varmond, table.id));
    assertTrue("" + tables, tables instanceof TdApi.Text && ((TdApi.Text) tables).text.contains("Puffair"));
    assertNotNull(photo);
    TdApi.File file = ((TdApi.MessagePhoto) photo.content).photo.sizes[((TdApi.MessagePhoto) photo.content).photo.sizes.length - 1].photo;
    TdApi.DownloadFile download = new TdApi.DownloadFile();
    download.fileId = file.id;
    download.priority = 1;
    download.synchronous = true;
    TdApi.Object got = call(client, download);
    assertTrue("" + got, got instanceof TdApi.File && ((TdApi.File) got).local.isDownloadingCompleted);
    String cached = ((TdApi.File) got).local.path;
    assertTrue(new File(cached).isFile());
    assertTrue("Delete from cache is offered for it", ((TdApi.File) got).local.canBeDeleted);
    forget();
    ok(call(client, new TdApi.DeleteFile(file.id)));
    await(TdApi.UpdateFile.class, u -> u.file.id == file.id && !u.file.local.isDownloadingCompleted);
    assertFalse("the cached copy is gone", new File(cached).isFile());
    forget();
    ok(call(client, new TdApi.DeleteMessages(varmond, new long[] {table.id}, true)));
    long gone = table.id;
    await(TdApi.UpdateDeleteMessages.class, u -> u.chatId == varmond && contains(u.messageIds, gone));

    // Delete chat (Tdlib.deleteChat: deleteChatHistory with removeFromChatList)
    forget();
    ok(call(client, new TdApi.DeleteChatHistory(week, true, false)));
    await(TdApi.UpdateChatRemovedFromList.class, u -> u.chatId == week);
    assertFalse(contains(((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 100))).chatIds, week));
    ok(call(client, new TdApi.Close()));
  }

  private static boolean contains (long[] a, long v) {
    for (long x : a) if (x == v) return true;
    return false;
  }

  /** Muted on the server: no notification on this phone either; a chat muted on the phone by an older version moves to the server. */
  @Test
  public void mutedChatsAreNotNotifiedAndOldLocalMutesMoveToTheServer () throws Exception {
    FakeBackend probe = new FakeBackend(0);
    long chatA = 0;
    for (SusModel.ChatInfo c : listChats(probe)) if (c.title.equals("Chat A")) chatA = c.id;
    Client client = signedIn(new long[] {chatA});
    long fund = chatA;
    await(TdApi.UpdateChatNotificationSettings.class, u -> u.chatId == fund && TdFactory.isMuted(u.notificationSettings));
    Thread.sleep(200);
    synchronized (forgotten) {
      assertEquals("the phone forgets it once the server has it", List.of(fund), forgotten);
    }
    long code = chatId(client, "Code review");
    ok(call(client, new TdApi.SetChatNotificationSettings(code, muted(true))));
    send(client, code, "menutest muted");
    Thread.sleep(1500);
    assertNull("a muted chat is not notified", notified.poll(500, TimeUnit.MILLISECONDS));
    ok(call(client, new TdApi.SetChatNotificationSettings(code, muted(false))));
    send(client, code, "menutest unmuted");
    assertEquals(Long.valueOf(code), notified.poll(5, TimeUnit.SECONDS));
    ok(call(client, new TdApi.Close()));
  }

  private void send (Client client, long chatId, String text) throws Exception {
    TdApi.InputMessageText input = new TdApi.InputMessageText(new TdApi.FormattedText(text, new TdApi.TextEntity[0]), null, true);
    call(client, new TdApi.SendMessage(chatId, null, null, null, null, input));
  }

  private static List<SusModel.ChatInfo> listChats (FakeBackend b) throws InterruptedException {
    BlockingQueue<List<SusModel.ChatInfo>> q = new ArrayBlockingQueue<>(1);
    b.listChats((list, error) -> q.add(list));
    return q.poll(5, TimeUnit.SECONDS);
  }

  @Test
  public void gatewayChatCarriesTheFlags () throws Exception {
    SusModel.ChatInfo c = GatewayBackend.parseChat(new org.json.JSONObject("{\"id\":7,\"muted\":true,\"markedUnread\":true}"));
    assertTrue(c.muted && c.markedUnread);
    SusModel.ChatInfo old = GatewayBackend.parseChat(new org.json.JSONObject("{\"id\":7}"));
    assertFalse("an older gateway: neither", old.muted || old.markedUnread);
    TdApi.Chat chat = TdFactory.chat(c, null);
    assertTrue(chat.isMarkedAsUnread);
    assertTrue(TdFactory.isMuted(chat.notificationSettings));
  }

  /** The demo "server" keeps what the menus changed across an app restart, only while a menu check has it on. */
  @Test
  public void demoServerKeepsMenuStateOnlyWhenAsked () throws Exception {
    File state = Files.createTempFile("demo-menu-state", ".json").toFile();
    state.delete();
    FakeBackend.setMenuStateFile(state);
    FakeBackend.tidyPin = false; // only what this test pins is pinned
    try {
      FakeBackend first = new FakeBackend(0);
      long id = listChats(first).get(1).id;
      first.updateChatFlags(id, true, true, (c, e) -> { });
      assertFalse("off unless a check turned it on", listChats(new FakeBackend(0)).get(1).muted);
      FakeBackend.resetMenuState();
      FakeBackend second = new FakeBackend(0);
      second.updateChatFlags(id, true, true, (c, e) -> { });
      second.updateChat(id, null, true, true, (c, e) -> { });
      second.deleteChat(listChats(second).get(2).id, (c, e) -> { });
      long deleted = listChats(first).get(2).id;
      FakeBackend restarted = new FakeBackend(0);
      SusModel.ChatInfo again = null;
      for (SusModel.ChatInfo c : listChats(restarted)) {
        if (c.id == id) again = c;
        assertFalse("a deleted chat stays deleted", c.id == deleted);
      }
      assertNotNull(again);
      assertTrue(again.muted && again.markedUnread && again.archived && again.pinned);
      FakeBackend.resetMenuState();
      restarted.updateChatFlags(id, true, true, (c, e) -> { }); // a demo server from before the reset: no longer kept
      for (SusModel.ChatInfo c : listChats(new FakeBackend(0))) assertFalse(c.muted || c.markedUnread || c.archived || c.pinned);
    } finally {
      FakeBackend.tidyPin = true;
    }
  }

  /** A folder suggestion's review opens the chat to look at it: never read, never takes back "Mark as unread". */
  @Test
  public void peekingNeverMarksRead () throws Exception {
    Client client = signedIn(new long[0]);
    long varmond = chatId(client, "Trip to Varmond");
    long code = chatId(client, "Code review");
    TdApi.Chat trip = chat(client, varmond);
    assertEquals(2, trip.unreadCount);
    SusEngine.setPeeking(varmond, true);
    SusEngine.setPeeking(code, true);
    try {
      ok(call(client, new TdApi.ToggleChatIsMarkedAsUnread(code, true)));
      await(TdApi.UpdateChatIsMarkedAsUnread.class, u -> u.chatId == code && u.isMarkedAsUnread);
      forget();
      ok(call(client, new TdApi.OpenChat(varmond)));
      ok(call(client, new TdApi.OpenChat(code)));
      ok(call(client, new TdApi.ViewMessages(varmond, new long[] {trip.lastMessage.id}, new TdApi.MessageSourceChatHistory(), false)));
      Thread.sleep(400);
      assertEquals("looking is not reading", 2, chat(client, varmond).unreadCount);
      assertTrue("looking keeps the mark", chat(client, code).isMarkedAsUnread);
      ok(call(client, new TdApi.CloseChat(varmond)));
      ok(call(client, new TdApi.CloseChat(code)));
    } finally {
      SusEngine.setPeeking(varmond, false);
      SusEngine.setPeeking(code, false);
    }
    // Opened for real, it reads as ever.
    forget();
    ok(call(client, new TdApi.ViewMessages(varmond, new long[] {trip.lastMessage.id}, new TdApi.MessageSourceChatHistory(), false)));
    await(TdApi.UpdateChatReadInbox.class, u -> u.chatId == varmond && u.unreadCount == 0);
    ok(call(client, new TdApi.ToggleChatIsMarkedAsUnread(code, false)));
  }
}

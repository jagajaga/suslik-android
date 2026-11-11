package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SusFoldersTest {
  private static final String VIEW = "{\"folders\":[{\"id\":3,\"title\":\"Folder 1\",\"emoji\":\"📁\",\"chatIds\":[207,236]},"
    + "{\"id\":5,\"title\":\"Почта\",\"emoji\":\"📧\",\"chatIds\":[238,236]}],"
    + "\"suggestions\":[{\"id\":9,\"kind\":\"add\",\"folderId\":3,\"chatIds\":[248],\"text\":\"Add 1\"}],\"building\":false}";

  @Test
  public void parsesTheGatewayView () {
    SusFolders.View v = SusFolders.parse(VIEW);
    assertEquals(2, v.folders.size());
    assertEquals("📁 Folder 1", SusFolders.tabName(v.folders.get(0)));
    assertEquals(2, v.of(236).size());
    assertEquals(1, v.suggestions.size());
    assertArrayEquals(new long[] {248}, v.suggestions.get(0).chatIds);
    assertNull(SusFolders.parse("{\"chats\":[]}"));
    assertNull(SusFolders.parse("not json"));
  }

  @Test
  public void diffSaysWhoCameInAndWentOut () {
    SusFolders.View a = SusFolders.parse(VIEW);
    SusFolders.View b = SusFolders.parse("{\"folders\":[{\"id\":3,\"title\":\"FV\",\"emoji\":\"\",\"chatIds\":[207,248]},{\"id\":7,\"title\":\"New\",\"chatIds\":[1]}]}");
    List<String> d = new ArrayList<>();
    for (SusFolders.Change c : SusFolders.diff(a, b)) d.add(c.folderId + (c.in ? "+" : "-") + c.chatId);
    assertTrue(d.containsAll(Arrays.asList("3+248", "3-236", "7+1", "5-238", "5-236")));
    assertEquals(5, d.size());
    assertTrue(SusFolders.diff(a, a).isEmpty());
  }

  @Test
  public void namesSplitIntoEmojiAndTitle () {
    assertArrayEquals(new String[] {"📁", "Folder 1"}, SusFolders.split("📁 Folder 1"));
    assertArrayEquals(new String[] {"", "Work"}, SusFolders.split("Work"));
    assertArrayEquals(new String[] {"👨‍💻", "Код"}, SusFolders.split("👨‍💻 Код"));
    assertArrayEquals(new String[] {"🗓️", "Plans"}, SusFolders.split("🗓️Plans"));
  }

  @Test
  public void anEditBecomesAddsAndRemovals () {
    SusFolders.Folder f = SusFolders.parse(VIEW).folders.get(0);
    long[][] e = SusFolders.membershipEdit(f, new long[] {236, 248, 248});
    assertArrayEquals(new long[] {248}, e[0]);
    assertArrayEquals(new long[] {207}, e[1]);
  }

  // ---- the engine against the demo server: what Telegram X sees

  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(20_000);
  private final List<TdApi.Object> seen = new ArrayList<>();

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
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

  private static long[] ids (TdApi.Object chats) {
    return ((TdApi.Chats) chats).chatIds;
  }

  private static boolean has (long[] a, long x) {
    for (long v : a) if (v == x) return true;
    return false;
  }

  @Test
  public void foldersAreTelegramFolderTabs () throws Exception {
    SusEngine.closeAllForTest();
    File dir = Files.createTempDirectory("sus-folders").toFile();
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(client, p);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 50));
    TdApi.UpdateChatFolders tabs = await(TdApi.UpdateChatFolders.class, u -> u.chatFolders.length > 0);
    assertEquals("📁 Folder 1", tabs.chatFolders[0].name.text.text);
    int money = tabs.chatFolders[0].id, plans = tabs.chatFolders[2].id, work = tabs.chatFolders[3].id;

    long[] inMoney = ids(call(client, new TdApi.GetChats(new TdApi.ChatListFolder(money), 50)));
    assertEquals(3, inMoney.length);
    long weekPlan = 0;
    for (long id : ids(call(client, new TdApi.GetChats(new TdApi.ChatListFolder(plans), 50)))) {
      if ("Week plan".equals(((TdApi.Chat) call(client, new TdApi.GetChat(id))).title)) weekPlan = id;
    }
    assertTrue("Week plan is in Plans", weekPlan != 0);
    assertTrue("and in Work", has(ids(call(client, new TdApi.GetChats(new TdApi.ChatListFolder(work), 50))), weekPlan));
    TdApi.Chat wp = (TdApi.Chat) call(client, new TdApi.GetChat(weekPlan));
    assertEquals("main + two folders", 3, wp.positions.length);
    TdApi.UpdateUnreadChatCount moneyCount = await(TdApi.UpdateUnreadChatCount.class, u -> u.chatList instanceof TdApi.ChatListFolder && ((TdApi.ChatListFolder) u.chatList).chatFolderId == money);
    assertEquals(3, moneyCount.totalCount);

    // Add a chat to a folder (Telegram X's "Add to folder"): it is announced in that list and listed there.
    long code = 0;
    for (long id : ids(call(client, new TdApi.GetChats(new TdApi.ChatListFolder(work), 50)))) if (id != weekPlan) code = id;
    long varmond = 0;
    for (long id : ids(call(client, new TdApi.GetChats(new TdApi.ChatListFolder(plans), 50)))) {
      if ("Trip to Varmond".equals(((TdApi.Chat) call(client, new TdApi.GetChat(id))).title)) varmond = id;
    }
    final long lis = varmond;
    assertTrue(call(client, new TdApi.AddChatToList(varmond, new TdApi.ChatListFolder(work))) instanceof TdApi.Ok);
    await(TdApi.UpdateChatPosition.class, u -> u.chatId == lis && u.position.list instanceof TdApi.ChatListFolder && ((TdApi.ChatListFolder) u.position.list).chatFolderId == work && u.position.order != 0);
    assertTrue(has(ids(call(client, new TdApi.GetChats(new TdApi.ChatListFolder(work), 50))), varmond));

    // Telegram X's folder editor: rename and take a chat out.
    TdApi.ChatFolder edit = (TdApi.ChatFolder) call(client, new TdApi.GetChatFolder(work));
    assertEquals(3, edit.includedChatIds.length);
    edit.name = new TdApi.ChatFolderName(new TdApi.FormattedText("🛠️ Code", new TdApi.TextEntity[0]), false);
    edit.includedChatIds = new long[] {code, varmond};
    TdApi.Object info = call(client, new TdApi.EditChatFolder(work, edit));
    assertEquals("🛠️ Code", ((TdApi.ChatFolderInfo) info).name.text.text);
    assertFalse(has(ids(call(client, new TdApi.GetChats(new TdApi.ChatListFolder(work), 50))), weekPlan));
    final long wpId = weekPlan;
    await(TdApi.UpdateChatPosition.class, u -> u.chatId == wpId && u.position.list instanceof TdApi.ChatListFolder && ((TdApi.ChatListFolder) u.position.list).chatFolderId == work && u.position.order == 0);

    // New folder, then delete it.
    TdApi.ChatFolder nf = SusFolders.folder(new SusFolders.Folder(0, "Travel", "✈️", "", new java.util.LinkedHashSet<>(java.util.Collections.singletonList(varmond))));
    TdApi.ChatFolderInfo made = (TdApi.ChatFolderInfo) call(client, new TdApi.CreateChatFolder(nf));
    assertEquals("✈️ Travel", made.name.text.text);
    assertArrayEquals(new long[] {varmond}, ids(call(client, new TdApi.GetChats(new TdApi.ChatListFolder(made.id), 50))));
    assertTrue(call(client, new TdApi.DeleteChatFolder(made.id, new long[0])) instanceof TdApi.Ok);
    assertTrue(call(client, new TdApi.GetChats(new TdApi.ChatListFolder(made.id), 50)) instanceof TdApi.Chats
      ? ids(call(client, new TdApi.GetChats(new TdApi.ChatListFolder(made.id), 50))).length == 0 : true);
    assertTrue(call(client, new TdApi.GetChatFolder(made.id)) instanceof TdApi.Error);
    call(client, new TdApi.Close());
  }
}

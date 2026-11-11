package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.Test;

public class ChatMergeTest {
  @Test
  public void twoToTenChats () {
    assertFalse(ChatMerge.allowed(1));
    assertTrue(ChatMerge.allowed(2));
    assertTrue(ChatMerge.allowed(10));
    assertFalse(ChatMerge.allowed(11));
  }

  @Test
  public void titleNamesTwoAndCountsTheRest () {
    assertEquals("A + B", ChatMerge.title(Arrays.asList("A", "B"), false));
    assertEquals("A + B + 2 more", ChatMerge.title(Arrays.asList("A", "B", "C", "D"), false));
    assertEquals("A + B + ещё 1", ChatMerge.title(Arrays.asList("A", "B", "C"), true));
  }

  @Test
  public void firstLineLinksEachChat () {
    String m = ChatMerge.message(Arrays.asList(7L, 9L), Arrays.asList("Axolt", "Code [review]"), false);
    assertTrue(m, m.contains("1. [Axolt](suslik://chat/7)\n2. [Code review](suslik://chat/9)"));
    assertTrue(ChatMerge.message(Arrays.asList(1L, 2L, 3L, 4L, 5L), Arrays.asList("a", "b", "c", "d", "e"), true).startsWith("Этот чат объединяет 5 чатов"));
  }

  private static String call (FakeBackend b, String body) throws InterruptedException {
    BlockingQueue<Object> q = new ArrayBlockingQueue<>(1);
    b.request("POST", "/api/v1/chats/merge", body, (r, e) -> q.add(e != null ? e : r));
    Object o = q.poll(5, TimeUnit.SECONDS);
    return o instanceof String ? (String) o : null;
  }

  @Test
  public void theDemoServerMakesTheChatWithItsSources () throws Exception {
    FakeBackend b = new FakeBackend(0);
    BlockingQueue<List<SusModel.ChatInfo>> q = new ArrayBlockingQueue<>(1);
    b.listChats((list, e) -> q.add(list));
    List<SusModel.ChatInfo> chats = q.poll(5, TimeUnit.SECONDS);
    assertNotNull(chats);
    long a = chats.get(0).id, c = chats.get(1).id;
    assertNull("one chat is not enough", call(b, "{\"chatIds\":[" + a + "]}"));
    String made = call(b, "{\"chatIds\":[" + a + "," + c + "]}");
    assertNotNull(made);
    long id = new org.json.JSONObject(made).getLong("id");
    b.listChats((list, e) -> q.add(list));
    SusModel.ChatInfo merged = null;
    for (SusModel.ChatInfo x : q.poll(5, TimeUnit.SECONDS)) if (x.id == id) merged = x;
    assertNotNull(merged);
    assertEquals(Arrays.asList(a, c), merged.sourceChatIds);
    assertEquals(chats.get(0).title + " + " + chats.get(1).title, merged.title);
    assertTrue(merged.lastMessage.text, merged.lastMessage.text.contains("(suslik://chat/" + a + ")") && merged.lastMessage.text.contains("(suslik://chat/" + c + ")"));
  }
}

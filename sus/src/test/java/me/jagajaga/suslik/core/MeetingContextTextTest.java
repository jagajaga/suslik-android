package me.jagajaga.suslik.core;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The first line of a chat started from meetings (same text as suslik-gateway's meeting-context.js). */
public class MeetingContextTextTest {
  private static final MeetingContextText.Meeting PITCH = new MeetingContextText.Meeting("demo-meeting-1", "Meeting 1", "Oct 29", 1518);
  private static final MeetingContextText.Meeting RETRO = new MeetingContextText.Meeting("demo-retro", "Sprint [12] retro", "", 0);

  @Test
  public void linksEveryMeetingWithDateAndLength () {
    String m = MeetingContextText.message(Arrays.asList(PITCH, RETRO), false, null);
    assertEquals("📎 **Context: 2 meetings**\n\n"
      + "1. [Meeting 1](suslik://meeting/demo-meeting-1) — Oct 29 · 25 min\n"
      + "2. [Sprint 12 retro](suslik://meeting/demo-retro)\n\n"
      + "I have their participants, summaries and full transcripts. Ask away.", m);
    // As the chat shows it: each title is a link that opens its recording.
    org.drinkless.tdlib.TdApi.FormattedText t = Markdown.parse(m);
    List<String> urls = new java.util.ArrayList<>();
    for (org.drinkless.tdlib.TdApi.TextEntity e : t.entities) {
      if (e.type instanceof org.drinkless.tdlib.TdApi.TextEntityTypeTextUrl) {
        urls.add(t.text.substring(e.offset, e.offset + e.length) + " -> " + ((org.drinkless.tdlib.TdApi.TextEntityTypeTextUrl) e.type).url);
      }
    }
    assertEquals(Arrays.asList("Meeting 1 -> suslik://meeting/demo-meeting-1", "Sprint 12 retro -> suslik://meeting/demo-retro"), urls);
    assertEquals(SusLink.meeting("demo-retro"), SusLink.parse("suslik://meeting/demo-retro"));
  }

  @Test
  public void saysWhenTranscriptsWereTrimmed () {
    String m = MeetingContextText.message(Collections.singletonList(PITCH), true, 42);
    assertTrue(m, m.startsWith("📎 **Контекст: 1 встреча**"));
    assertTrue(m, m.endsWith("сокращённые до 42% (недостающее дочитаю, если понадобится)."));
  }

  @Test
  public void chatTitles () {
    assertEquals("Meeting 1", MeetingContextText.chatTitle(Collections.singletonList(PITCH), false));
    assertEquals("3 meetings", MeetingContextText.chatTitle(Arrays.asList(PITCH, RETRO, PITCH), false));
    assertEquals("3 встречи", MeetingContextText.chatTitle(Arrays.asList(PITCH, RETRO, PITCH), true));
    assertEquals("Meeting 1 + Sprint [12] retro", MeetingContextText.chatTitle(Arrays.asList(PITCH, RETRO), false));
    assertEquals("5 встреч", MeetingContextText.count(5, true));
    assertEquals("22 встречи", MeetingContextText.count(22, true));
    assertEquals("12 встреч", MeetingContextText.count(12, true));
  }

  @Test
  public void demoStartsAChatAboutTheMeetings () throws Exception {
    FakeBackend.demoMeetings = (id) -> "demo-meeting-1".equals(id) ? PITCH : "demo-retro".equals(id) ? RETRO : null;
    try {
      FakeBackend b = new FakeBackend(0);
      java.util.concurrent.CompletableFuture<String> made = new java.util.concurrent.CompletableFuture<>();
      b.request("POST", "/api/v1/discussions", "{\"recordingIds\":[\"demo-retro\",\"nope\",\"demo-meeting-1\"],\"lang\":\"en\"}", (r, e) -> made.complete(r));
      long id = new org.json.JSONObject(made.get(5, java.util.concurrent.TimeUnit.SECONDS)).getLong("id");
      java.util.concurrent.CompletableFuture<List<SusModel.ChatInfo>> list = new java.util.concurrent.CompletableFuture<>();
      b.listChats((r, e) -> list.complete(r));
      SusModel.ChatInfo chat = list.get(5, java.util.concurrent.TimeUnit.SECONDS).stream().filter((c) -> c.id == id).findFirst().orElseThrow(AssertionError::new);
      assertEquals("Sprint [12] retro + Meeting 1", chat.title);
      assertEquals(Arrays.asList("demo-retro", "demo-meeting-1"), chat.meetingIds);
      assertTrue(chat.lastMessage.text, chat.lastMessage.text.startsWith("📎 **Context: 2 meetings**\n\n1. [Sprint 12 retro](suslik://meeting/demo-retro)"));
      java.util.concurrent.CompletableFuture<Throwable> none = new java.util.concurrent.CompletableFuture<>();
      b.request("POST", "/api/v1/discussions", "{\"recordingIds\":[\"nope\"]}", (r, e) -> none.complete(e));
      assertTrue(none.get(5, java.util.concurrent.TimeUnit.SECONDS) != null);
    } finally {
      FakeBackend.demoMeetings = null;
    }
  }
}

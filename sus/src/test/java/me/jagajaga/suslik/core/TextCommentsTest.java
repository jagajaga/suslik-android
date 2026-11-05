package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;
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

/**
 * Comments on selected text (owner: "give comments on selected text and send them when I finish commenting"): pending
 * per chat, overlapping allowed, kept across restarts, sent as one message: a numbered list for the bubble and a
 * structured prompt the bot answers.
 */
public class TextCommentsTest {
  private static final long CHAT = 7, MSG = 5L << 20;
  private static final String TEXT = "Take tram 12 before 8, then walk down to Strand and have lunch.";
  private static final TimeZone VARMOND = TimeZone.getTimeZone("GMT+01:00");
  private File dir;

  @Before
  public void setUp () throws Exception {
    FakeBackend.setSendFailure("off");
    dir = Files.createTempDirectory("sus-comments").toFile();
  }

  private static int at (String part) {
    return TEXT.indexOf(part);
  }

  private TextComments.Comment add (TextComments s, long msg, String part, String comment) {
    return s.add(CHAT, msg, at(part), at(part) + part.length(), part, comment, 1000, true);
  }

  // State

  @Test
  public void addsPerChatInReadingOrderAndTheLatestIsTheOneSavedLast () throws Exception {
    TextComments s = new TextComments(dir);
    add(s, MSG * 2, "tram 12", "later message");
    Thread.sleep(2);
    add(s, MSG, "Strand", "second in the text");
    Thread.sleep(2);
    TextComments.Comment newest = add(s, MSG, "tram 12", "first in the text");
    s.add(99, MSG, 0, 4, "Take", "other chat", 1000, true);
    assertEquals(3, s.count(CHAT));
    assertEquals(1, s.count(99));
    List<String> order = new ArrayList<>();
    for (TextComments.Comment c : s.list(CHAT)) order.add(c.text);
    assertEquals(Arrays.asList("first in the text", "second in the text", "later message"), order);
    assertEquals(newest.id, s.latest(CHAT).id);
    assertEquals(2, s.forMessage(CHAT, MSG).size());
    assertTrue(s.hasMessage(CHAT, MSG));
    assertFalse(s.hasMessage(CHAT, MSG * 3));
  }

  @Test
  public void anEmptyCommentOrFragmentAddsNothing () {
    TextComments s = new TextComments(dir);
    assertNull(s.add(CHAT, MSG, 0, 4, "Take", "   ", 1, true));
    assertNull(s.add(CHAT, MSG, 0, 4, "  ", "x", 1, true));
    assertNull(s.add(CHAT, MSG, 4, 4, "Take", "x", 1, true));
    assertEquals(0, s.count(CHAT));
  }

  @Test
  public void theSameRangeIsTheSameCommentAndEditingToNothingRemovesIt () {
    TextComments s = new TextComments(dir);
    TextComments.Comment a = add(s, MSG, "tram 12", "one");
    TextComments.Comment b = add(s, MSG, "tram 12", "two");
    assertEquals(a.id, b.id);
    assertEquals(1, s.count(CHAT));
    assertEquals("two", s.list(CHAT).get(0).text);
    assertEquals(a.id, s.onRange(CHAT, MSG, at("tram 12"), at("tram 12") + 7).id);
    assertTrue(s.edit(a.id, " three "));
    assertEquals("three", s.list(CHAT).get(0).text);
    assertTrue(s.edit(a.id, "  "));
    assertEquals(0, s.count(CHAT));
    assertFalse(s.remove(a.id));
    assertNull(s.latest(CHAT));
    assertEquals(0, s.date(CHAT));
  }

  // Overlaps

  @Test
  public void overlappingCommentsPaintAsOneRangeAndTouchingOnesToo () throws Exception {
    TextComments s = new TextComments(dir);
    add(s, MSG, "tram 12 before", "outer");
    add(s, MSG, "12 before 8", "overlaps");
    add(s, MSG, ", then", "touches its end");
    add(s, MSG, "Strand", "apart");
    List<int[]> r = TextComments.merged(s.forMessage(CHAT, MSG), TEXT);
    assertEquals(2, r.size());
    assertArrayEquals(new int[] {at("tram 12"), at(", then") + 6}, r.get(0));
    assertArrayEquals(new int[] {at("Strand"), at("Strand") + 6}, r.get(1));
  }

  @Test
  public void aTapPicksTheNarrowestCommentSoAnInnerOneStaysReachable () {
    TextComments s = new TextComments(dir);
    TextComments.Comment outer = add(s, MSG, "tram 12 before 8", "outer");
    TextComments.Comment inner = add(s, MSG, "before", "inner");
    List<TextComments.Comment> all = s.forMessage(CHAT, MSG);
    assertEquals(inner.id, TextComments.at(all, TEXT, at("before") + 1).id);
    assertEquals(outer.id, TextComments.at(all, TEXT, at("tram")).id);
    assertNull(TextComments.at(all, TEXT, at("Strand")));
    assertNull("the end is not part of it", TextComments.at(all, TEXT, at("before 8") + 8));
  }

  @Test
  public void aChangedMessageMovesTheHighlightToTheFragmentOrDropsItButKeepsTheComment () {
    TextComments s = new TextComments(dir);
    TextComments.Comment c = add(s, MSG, "Strand", "x");
    assertArrayEquals(new int[] {at("Strand"), at("Strand") + 6}, TextComments.locate(c, TEXT));
    String edited = "Good morning! " + TEXT;
    assertArrayEquals(new int[] {edited.indexOf("Strand"), edited.indexOf("Strand") + 6}, TextComments.locate(c, edited));
    assertNull(TextComments.locate(c, "Nothing about it any more"));
    assertTrue(TextComments.merged(s.list(CHAT), "gone").isEmpty());
    assertEquals(1, s.count(CHAT));
    // Of two occurrences, the nearer one.
    String twice = "Strand " + TEXT.substring(0, at("Strand")) + "Strand";
    assertEquals(twice.lastIndexOf("Strand"), TextComments.locate(c, twice)[0]);
  }

  @Test
  public void partsOfOneLineJoinIntoOneBoxAndWrappedLinesStayApart () {
    List<float[]> r = TextComments.joinLines(Arrays.asList(
      new float[] {10, 0, 40, 20}, new float[] {40, 0, 90, 20}, new float[] {90.5f, 1, 120, 20},
      new float[] {10, 20, 60, 40}));
    assertEquals(2, r.size());
    assertArrayEquals(new float[] {10, 0, 120, 20}, r.get(0), 0f);
    assertArrayEquals(new float[] {10, 20, 60, 40}, r.get(1), 0f);
  }

  // Persistence

  @Test
  public void survivesARestartExactly () {
    TextComments s = new TextComments(dir);
    TextComments.Comment a = add(s, MSG, "tram 12", "is it «crowded»?\nsecond line");
    String quote = "line \"one\"\nline two";
    s.add(CHAT + 1, MSG, 3, 3 + quote.length(), quote, "mine", 2000, false);
    TextComments back = new TextComments(dir);
    back.load();
    assertEquals(2, back.total());
    TextComments.Comment c = back.list(CHAT).get(0);
    assertEquals(a.id, c.id);
    assertEquals(MSG, c.messageId);
    assertEquals(a.start, c.start);
    assertEquals(a.end, c.end);
    assertEquals("tram 12", c.quote);
    assertEquals("is it «crowded»?\nsecond line", c.text);
    assertEquals(1000, c.messageDate);
    assertTrue(c.fromBot);
    assertEquals(a.savedAt, c.savedAt);
    TextComments.Comment other = back.list(CHAT + 1).get(0);
    assertEquals(quote, other.quote);
    assertFalse(other.fromBot);
  }

  @Test
  public void emptyStoreLeavesNoFileAndABrokenFileIsNoComments () throws Exception {
    File file = new File(dir, TextComments.FILE_NAME);
    TextComments s = new TextComments(dir);
    TextComments.Comment c = add(s, MSG, "tram 12", "x");
    assertTrue(file.isFile());
    s.remove(c.id);
    assertFalse(file.exists());
    Files.write(file.toPath(), "{not json".getBytes());
    TextComments broken = new TextComments(dir);
    broken.load();
    assertEquals(0, broken.total());
  }

  // What is sent

  private static TextComments.Comment comment (long msg, String quote, String text, int date, boolean bot) {
    return new TextComments.Comment("id-" + text, CHAT, msg, 0, quote.length(), quote, text, date, bot, 1L);
  }

  @Test
  public void theBubbleIsANumberedListThenTheNote () {
    String text = TextComments.displayText(Arrays.asList(
      comment(MSG, "tram 12", "crowded?", 1, true),
      comment(MSG, "two\nlines", "and\nthis", 1, true)), "  Keep it short. ");
    assertEquals("1. *«tram 12»* → crowded?\n2. *«two lines»* → and this\n\nKeep it short.", text);
    assertEquals("1. *«a»* → b", TextComments.displayText(Collections.singletonList(comment(MSG, "a", "b", 1, true)), null));
  }

  @Test
  public void aFragmentsMarkupIsLiteralInTheBubbleAndALongOneIsShortened () {
    String text = TextComments.displayText(Collections.singletonList(comment(MSG, "a*b*_c_`d`[e]~f\\", "x", 1, true)), "");
    assertEquals("1. *«a\\*b\\*\\_c\\_\\`d\\`\\[e\\]\\~f\\\\»* → x", text);
    String longOne = String.join(" ", Collections.nCopies(60, "word"));
    String shown = TextComments.shortQuote(longOne, TextComments.DISPLAY_QUOTE_CHARS);
    assertTrue(shown, shown.length() <= TextComments.DISPLAY_QUOTE_CHARS + 1);
    assertTrue(shown, shown.endsWith("word…"));
    // One unbroken word cannot be cut at a space.
    assertEquals("xxxxx…", TextComments.shortQuote("xxxxxxxxxx", 5));
  }

  @Test
  public void theMarkdownOfTheBubbleKeepsFragmentsLiteral () {
    TdApi.FormattedText t = Markdown.parse(TextComments.displayText(Collections.singletonList(comment(MSG, "2*3*4 _x_", "ok", 1, true)), ""));
    assertTrue(t.text, t.text.contains("«2*3*4 _x_»"));
    assertTrue(t.text, t.text.contains("→ ok"));
    boolean italic = false;
    for (TdApi.TextEntity e : t.entities) italic |= e.type instanceof TdApi.TextEntityTypeItalic && t.text.startsWith("«", e.offset);
    assertTrue("the fragment is italic", italic);
  }

  @Test
  public void thePromptAsksForEveryCommentWithAuthorTimeExactFragmentAndNote () {
    int noon = 1793880000; // 2026-11-05 12:00 UTC
    String prompt = TextComments.prompt(Arrays.asList(
      comment(MSG, "Exact  *fragment*\n  second line", "why\nthis?", noon, true),
      comment(MSG * 2, "my own words", "ignore them", noon + 60, false)), " Be brief. ", VARMOND);
    assertTrue(prompt, prompt.startsWith("[Suslik text comments] The owner selected 2 fragments"));
    assertTrue(prompt, prompt.contains("Answer every comment, under its number"));
    assertTrue(prompt, prompt.contains("Comment 1, on your message of 5 Nov 2026 13:00 UTC+01:00.\nFragment:\n> Exact  *fragment*\n>   second line\nHis comment: why\nthis?\n"));
    assertTrue(prompt, prompt.contains("Comment 2, on the owner's own message of 5 Nov 2026 13:01 UTC+01:00.\nFragment:\n> my own words\nHis comment: ignore them\n"));
    assertTrue(prompt, prompt.endsWith("His overall note: Be brief."));
  }

  @Test
  public void aSingleCommentReadsRightAndNoNoteMeansNoNoteLine () {
    String prompt = TextComments.prompt(Collections.singletonList(comment(MSG, "a", "b", 0, true)), "  ", VARMOND);
    assertTrue(prompt, prompt.contains("selected 1 fragment of this chat and commented on it. Answer the comment."));
    assertTrue(prompt, prompt.contains("Comment 1, on your message.\n"));
    assertFalse(prompt, prompt.contains("overall note"));
  }

  @Test
  public void aSendNotYetGoingLeavesTheCommentsPending () {
    TextComments s = new TextComments(dir);
    add(s, MSG, "tram 12", "x");
    TextComments.Outgoing out = s.outgoing(CHAT, "note", VARMOND);
    assertEquals("1. *«tram 12»* → x\n\nnote", out.text);
    assertEquals(1, s.count(CHAT));
    assertNull(s.outgoing(99, "note", VARMOND));
  }

  @Test
  public void takingHandsTheListOverAndEmptiesTheChat () {
    TextComments s = new TextComments(dir);
    add(s, MSG, "tram 12", "x");
    s.add(99, MSG, 0, 4, "Take", "stays", 1, true);
    TextComments.Outgoing out = s.take(CHAT, "note", VARMOND);
    assertEquals("1. *«tram 12»* → x\n\nnote", out.text);
    assertTrue(out.prompt, out.prompt.contains("> tram 12") && out.prompt.contains("His overall note: note"));
    assertEquals(0, s.count(CHAT));
    assertEquals(1, s.count(99));
    assertNull(s.take(CHAT, "note", VARMOND));
    TextComments back = new TextComments(dir);
    back.load();
    assertEquals("gone from the file too", 1, back.total());
  }

  @Test
  public void theGatewayGetsThePromptOnlyWithComments () throws Exception {
    assertEquals("P", GatewayBackend.sendBody("c", "t", null, 0, null, "P").getString("prompt"));
    assertEquals("t", GatewayBackend.sendBody("c", "t", null, 0, null, "P").getString("text"));
    assertFalse(GatewayBackend.sendBody("c", "t", null, 0, null, null).has("prompt"));
  }

  @Test
  public void pluralsInBothLanguages () {
    assertEquals("1 comment", TextComments.countText(1, false));
    assertEquals("3 comments", TextComments.countText(3, false));
    assertEquals("1 комментарий", TextComments.countText(1, true));
    assertEquals("3 комментария", TextComments.countText(3, true));
    assertEquals("5 комментариев", TextComments.countText(5, true));
    assertEquals("11 комментариев", TextComments.countText(11, true));
    assertEquals("21 комментарий", TextComments.countText(21, true));
  }

  // Through the engine

  private BlockingQueue<TdApi.Object> updates;
  private List<TdApi.Object> seen;

  private Client signIn () throws InterruptedException {
    updates = new ArrayBlockingQueue<>(10_000);
    seen = new ArrayList<>();
    BlockingQueue<TdApi.Object> q = updates;
    Client client = Client.create(q::add, Throwable::printStackTrace, Throwable::printStackTrace);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateWaitTdlibParameters);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    assertTrue(call(client, p) instanceof TdApi.Ok);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    return client;
  }

  private <T extends TdApi.Object> T await (Class<T> type, Predicate<T> ok) throws InterruptedException {
    for (TdApi.Object o : new ArrayList<>(seen)) if (type.isInstance(o) && ok.test(type.cast(o))) return type.cast(o);
    long end = System.currentTimeMillis() + 15_000;
    while (System.currentTimeMillis() < end) {
      TdApi.Object o = updates.poll(200, TimeUnit.MILLISECONDS);
      if (o == null) continue;
      seen.add(o);
      if (type.isInstance(o) && ok.test(type.cast(o))) return type.cast(o);
    }
    fail("no " + type.getSimpleName());
    return null;
  }

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> r = new ArrayBlockingQueue<>(1);
    client.send(f, r::add);
    TdApi.Object o = r.poll(15, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), o);
    return o;
  }

  private long aChat () throws InterruptedException {
    return await(TdApi.UpdateNewChat.class, u -> true).chat.id;
  }

  @Test
  public void pendingCommentsMoveTheChatLikeADraftThenGoOutAsOneMessageWithThePrompt () throws Exception {
    Client client = signIn();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    long chatId = aChat();
    TextComments store = TextComments.current();
    assertNotNull(store.add(chatId, 1L << 20, 0, 4, "Take", "really?", 1000, true));
    seen.clear();
    assertTrue(call(client, new SusFunctions.CommentsChanged(chatId)) instanceof TdApi.Ok);
    TdApi.UpdateChatDraftMessage u = await(TdApi.UpdateChatDraftMessage.class, x -> x.chatId == chatId);
    assertNull("the composer's draft stays untouched", u.draftMessage);
    assertEquals(store.date(chatId), (int) (u.positions[0].order >> 20));

    TextComments.Outgoing out = store.take(chatId, "note", VARMOND);
    TdApi.Object sent = call(client, new TdApi.SendMessage(chatId, null, null, null, null,
      new SusFunctions.CommentsMessage(out.text, out.prompt, null, true)));
    assertTrue(String.valueOf(sent), sent instanceof TdApi.Message);
    await(TdApi.UpdateMessageSendSucceeded.class, x -> x.oldMessageId == ((TdApi.Message) sent).id);
    assertEquals(out.prompt, FakeBackend.lastPrompt);
    TdApi.UpdateNewMessage answer = await(TdApi.UpdateNewMessage.class, x -> x.message.chatId == chatId && !x.message.isOutgoing);
    assertNotNull(answer);
    call(client, new TdApi.Close());
  }

  @Test
  public void anUnsentCommentMessageKeepsItsPromptOverARestart () throws Exception {
    Client client = signIn();
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    long chatId = aChat();
    FakeBackend.setSendFailure("400");
    TdApi.Object sent = call(client, new TdApi.SendMessage(chatId, null, null, null, null,
      new SusFunctions.CommentsMessage("1. *«a»* → b", "PROMPT", null, true)));
    assertTrue(sent instanceof TdApi.Message);
    await(TdApi.UpdateMessageSendFailed.class, x -> x.message.chatId == chatId);
    call(client, new TdApi.Close());
    Thread.sleep(200);
    FakeBackend.setSendFailure("off");
    Outbox.Item item = new Outbox(dir).load().get(0);
    assertEquals("PROMPT", item.prompt);
    assertEquals("1. *«a»* → b", item.text);
  }

  @Test
  public void signingOutForgetsThemAndADeletedChatTakesItsOwn () throws Exception {
    TextComments s = new TextComments(dir);
    add(s, MSG, "tram 12", "x");
    s.add(99, MSG, 0, 4, "Take", "y", 1, true);
    assertTrue(s.removeChat(CHAT));
    assertFalse(s.removeChat(CHAT));
    assertEquals(Collections.singletonList(99L), s.retainOnly(Collections.singletonList(1L)));
    assertEquals(0, s.total());
    add(s, MSG, "tram 12", "x");
    s.clear();
    assertFalse(new File(dir, TextComments.FILE_NAME).exists());
  }
}

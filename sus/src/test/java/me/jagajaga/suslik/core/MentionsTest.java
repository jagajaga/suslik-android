package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** @-mentions (gateway docs/MENTIONS.md): when "@" opens the picker, its answer, composer tokens, the wire, drawing. */
public class MentionsTest {
  @Before
  public void setUp () {
    FakeBackend.setSendFailure("off");
    FakeBackend.lastMentions = null;
    SusEngine.setBackendFactory((url, token) -> token != null ? FakeBackend.resumed() : new FakeBackend());
  }

  private static Mentions.Trigger at (String typed) {
    return Mentions.trigger(typed, typed.length(), null);
  }

  // --- the trigger ---

  @Test
  public void atWordStartOpensThePicker () {
    Mentions.Trigger t = at("@");
    assertNotNull(t);
    assertEquals(0, t.start);
    assertEquals("", t.query);
    assertEquals("gr", at("ask @gr").query);
    assertEquals(4, at("ask @gr").start);
    assertEquals("gr", at("(@gr").query);
    assertEquals("гриша", at("«@гриша").query);
    eq("Owen Sm", at("prep @Owen Sm").query, "a name with a space");
    eq("ghbif", at("@ghbif").query, "a wrong-layout query goes to the server as typed");
    assertEquals("x", at("line one\n@x").query);
  }

  private static void eq (Object expected, Object actual, String why) {
    org.junit.Assert.assertEquals(why, expected, actual);
  }

  @Test
  public void notInAddressesCodeOrAfterTwoSpaces () {
    assertNull("an e-mail address", at("mail me at a@b"));
    assertNull("mid-word", at("foo@bar"));
    assertNull("after a dot", at("v1.@x"));
    assertNull("after another @", at("@@x"));
    assertNull("inline code", at("run `ssh @host"));
    assertNotNull("after closed code", at("`a` @x"));
    assertNull("in a fence", at("```\nssh @host"));
    assertNotNull("after a fence", at("```\ncode\n```\n@x"));
    assertNull("a leading space ends it", at("@ "));
    assertNull("two spaces end it", at("@Owen  "));
    assertNull("a newline ends it", at("@Owen\n"));
    assertNull("too long", at("@" + "x".repeat(Mentions.MAX_QUERY + 1)));
    assertNull("caret before the @", Mentions.trigger("hi @gr", 2, null));
    eq("g", Mentions.trigger("hi @gr", 5, null).query, "the query runs to the caret");
  }

  @Test
  public void notInsideOrRightAfterAToken () {
    String text = "ask @Blake Ito about it";
    int[][] tokens = {{4, 14}};
    assertNull("the token's own @", Mentions.trigger(text, 10, tokens));
    assertNull("caret right after the token", Mentions.trigger(text, 14, tokens));
    String more = "@Blake Ito and @ar";
    eq("ar", Mentions.trigger(more, more.length(), new int[][] {{0, 10}}).query, "a new @ after a token");
  }

  @Test
  public void typedTypePrefixes () {
    Mentions.Trigger t = at("@meeting:one");
    assertEquals(Mentions.MEETING, t.type);
    assertEquals("one", t.query);
    assertEquals(Mentions.PERSON, at("@p:gr").type);
    assertEquals(Mentions.MEETING, at("@встр:питч").type);
    assertEquals("питч", at("@встр:питч").query);
    assertEquals(Mentions.MEETING, at("@Встречи: питч").type);
    assertEquals(Mentions.FILE, at("@файл:").type);
    assertEquals(Mentions.CHAT, at("@ч:").type);
    assertNull("not a type", at("@foo:bar").type);
    assertEquals("foo:bar", at("@foo:bar").query);
  }

  /** A type is its id or the start of its own name in the chips (either language), never a list of other words. */
  @Test
  public void aPrefixIsTheStartOfTheTypesOwnName () {
    for (String t : Mentions.TYPES) {
      assertEquals(t, Mentions.typeAlias(t));
      for (boolean ru : new boolean[] {false, true}) {
        String name = Find.groupTitle(t, ru, t);
        assertEquals(name, t, Mentions.typeAlias(name));
        assertEquals(name, t, Mentions.typeAlias(name.substring(0, name.length() - 1).toUpperCase(java.util.Locale.ROOT)));
      }
    }
    assertNull("Files or Folders", Mentions.typeAlias("f"));
    assertNull("Встречи or Входящие", Mentions.typeAlias("в"));
    assertEquals(Mentions.FOLDER, Mentions.typeAlias("fo"));
    assertNull("not a start of Встречи", Mentions.typeAlias("встреча"));
    assertNull("a synonym", Mentions.typeAlias("call"));
    assertNull(Mentions.typeAlias(""));
  }

  @Test
  public void aSpaceAfterNothingFoundCloses () {
    Mentions.Session s = new Mentions.Session();
    s.at(4);
    s.found("zzz", 0);
    assertTrue(s.keepOpen("zzz"));
    assertFalse("writing on after a miss", s.keepOpen("zzz "));
    s.found("owen", 3);
    assertTrue("a name goes on", s.keepOpen("owen "));
    s.at(10);
    assertTrue("a new @ forgets", s.keepOpen("zzz "));
  }

  // --- the picker ---

  @Test
  public void requestAndAnswer () throws Exception {
    assertEquals("/api/v1/mentions?q=%D0%B3%D1%80&limit=8&type=person&chatId=7", Mentions.path(" гр ", "person", 7));
    assertEquals("/api/v1/mentions?q=&limit=8", Mentions.path("", null, 0));
    String json = "{\"query\":{\"text\":\"owen\",\"type\":null},\"types\":[\"chat\",\"file\",\"bogus\"],\"items\":["
      + "{\"type\":\"person\",\"ref\":\"person:p_owen\",\"label\":\"Owen Example A\",\"title\":\"Owen Example A\",\"subtitle\":\"2 meetings\",\"titleHighlights\":[[0,4],[3,99]],\"deepLink\":\"suslik://person/p_owen\",\"context\":\"chat\"},"
      + "{\"type\":\"meeting\",\"ref\":\"meeting:rec2\",\"label\":\"Call with Owen\",\"title\":\"Call with Owen\",\"t\":754.4,\"moment\":{\"t\":754.4,\"snippet\":\"Owen: the venue\"},\"subtitle\":\"Nov 10\"},"
      + "{\"type\":\"message\",\"ref\":\"message:1:2\",\"label\":\"x\"},"
      + "{\"type\":\"person\",\"ref\":\"person:p_owen\",\"label\":\"Owen again\"},"
      + "{\"type\":\"file\",\"ref\":\"file:f1\",\"title\":\"@Q3\\nplan.txt\"}]}";
    Mentions.Result r = Mentions.parse(json);
    assertEquals("owen", r.query);
    assertNull(r.type);
    assertEquals(Arrays.asList("chat", "file"), r.types);
    assertEquals("messages are not mentionable; duplicates once", 3, r.items.size());
    Mentions.Item p = r.items.get(0);
    assertEquals("Owen Example A", p.label);
    assertEquals(1, p.titleHighlights.length);
    assertEquals("2 meetings", p.detail());
    assertEquals("chat", p.context);
    Mentions.Item m = r.items.get(1);
    assertEquals(754, m.t);
    eq("Owen: the venue", m.detail(), "the moment is the detail line");
    eq("Q3 plan.txt", r.items.get(2).label, "a label is one line without @");
    assertEquals(-1, r.items.get(2).t);
  }

  // --- refs, links and the composer's tokens ---

  @Test
  public void deepLinksFollowTheGatewayGrammar () {
    assertEquals("suslik://person/p_owen", Mentions.deepLink("person:p_owen", -1));
    assertEquals("suslik://note/People/Blake%20Ito.md", Mentions.deepLink("person:note/People/Blake Ito.md", -1));
    assertEquals("suslik://meeting/rec%202?t=754", Mentions.deepLink("meeting:rec 2", 754));
    assertEquals("suslik://chat/12", Mentions.deepLink("chat:12", -1));
    assertEquals("suslik://file/f_1", Mentions.deepLink("file:f_1", -1));
    assertEquals("suslik://note/Projects/%D0%9F%D0%BB%D0%B0%D0%BD.md", Mentions.deepLink("note:Projects/План.md", -1));
    assertEquals("suslik://folder/3", Mentions.deepLink("folder:3", -1));
    assertEquals("suslik://inbox/demo1", Mentions.deepLink("inbox:demo1", -1));
    assertNull(Mentions.deepLink("message:1:2", -1));
    assertNull(Mentions.refType("person:"));
    // Every link opens in the app.
    for (String ref : new String[] {"person:p_owen", "person:note/People/Blake Ito.md", "meeting:rec2", "chat:12", "file:f_1", "note:A/B.md", "folder:3", "inbox:x"}) {
      assertNotNull(ref, SusLink.parse(Mentions.deepLink(ref, 30)));
    }
    assertEquals(30, SusLink.parse(Mentions.deepLink("meeting:rec2", 30)).seconds);
  }

  @Test
  public void composerTokensBecomeMentions () {
    String url = Mentions.composerUrl("meeting:rec 2", 754);
    assertTrue(Mentions.isComposerUrl(url));
    assertNull("never a link the app routes", SusLink.parse(url));
    Object[] back = Mentions.parseComposerUrl(url);
    assertEquals("meeting:rec 2", back[0]);
    assertEquals(754L, back[1]);
    assertNull(Mentions.parseComposerUrl("suslik://mention/bogus%3Ax"));

    String text = "prep me for @Blake Ito using @Meeting 1 and @x";
    int blake = text.indexOf("@Blake"), pitch = text.indexOf("@Meeting");
    TdApi.TextEntity[] es = {
      new TdApi.TextEntity(0, 4, new TdApi.TextEntityTypeBold()),
      new TdApi.TextEntity(pitch, "@Meeting 1".length(), new TdApi.TextEntityTypeTextUrl(Mentions.composerUrl("meeting:demo-meeting-1", 90))),
      new TdApi.TextEntity(blake, "@Blake Ito".length(), new TdApi.TextEntityTypeTextUrl(Mentions.composerUrl("person:v_blake", -1))),
      new TdApi.TextEntity(blake + 1, 3, new TdApi.TextEntityTypeTextUrl(Mentions.composerUrl("person:v_ari", -1))), // no @: not a token
      new TdApi.TextEntity(0, 4, new TdApi.TextEntityTypeTextUrl("https://example.com")),
    };
    List<Mentions.Mention> ms = Mentions.fromEntities(text, es);
    assertEquals(2, ms.size());
    assertEquals("person:v_blake", ms.get(0).ref);
    assertEquals("Blake Ito", ms.get(0).label);
    assertEquals(blake, ms.get(0).offset);
    assertEquals(10, ms.get(0).length);
    assertEquals(Mentions.MEETING, ms.get(1).type);
    assertEquals(90, ms.get(1).t);
    assertEquals("suslik://meeting/demo-meeting-1?t=90", ms.get(1).deepLink);
  }

  @Test
  public void markdownOnSendKeepsTheTokens () {
    // Telegram X parses the owner's markdown on send (ParseMarkdown): the tokens must come out where they are.
    String text = "**prep** me for @Blake Ito and @[Q3]_plan";
    int b = text.indexOf("@Blake"), q = text.indexOf("@[Q3]");
    TdApi.FormattedText ft = new TdApi.FormattedText(text, new TdApi.TextEntity[] {
      new TdApi.TextEntity(b, 10, new TdApi.TextEntityTypeTextUrl(Mentions.composerUrl("person:v_blake", -1))),
      new TdApi.TextEntity(q, 10, new TdApi.TextEntityTypeTextUrl(Mentions.composerUrl("note:a.md", -1)))});
    TdApi.FormattedText parsed = (TdApi.FormattedText) SyncFunctions.execute(new TdApi.ParseMarkdown(ft));
    assertEquals("prep me for @Blake Ito and @[Q3]_plan", parsed.text);
    List<Mentions.Mention> ms = Mentions.fromEntities(parsed.text, parsed.entities);
    assertEquals(2, ms.size());
    assertEquals("person:v_blake", ms.get(0).ref);
    assertEquals(parsed.text.indexOf("@Blake"), ms.get(0).offset);
    assertEquals("[Q3]_plan", ms.get(1).label);
  }

  @Test
  public void utf16OffsetsOverEmojiAndCyrillic () throws Exception {
    String text = "👋 спроси @Гриша Петров";
    int at = text.indexOf('@');
    assertEquals("UTF-16 units: the emoji is two", 10, at);
    List<Mentions.Mention> ms = Mentions.fromEntities(text, new TdApi.TextEntity[] {
      new TdApi.TextEntity(at, text.length() - at, new TdApi.TextEntityTypeTextUrl(Mentions.composerUrl("person:p_g", -1)))});
    JSONObject body = GatewayBackend.sendBody("c1", text, null, 0, null, null, ms);
    JSONObject m = body.getJSONArray("mentions").getJSONObject(0);
    assertEquals(10, m.getInt("offset"));
    assertEquals(13, m.getInt("length"));
    assertEquals("Гриша Петров", m.getString("label"));
    assertFalse(m.has("t"));
  }

  @Test
  public void overlapsAndMismatchesAreDropped () {
    String text = "@A and @B";
    List<Mentions.Mention> ms = new ArrayList<>(Arrays.asList(
      new Mentions.Mention("person:p_b", "B", 7, 2, -1, null),
      new Mentions.Mention("person:p_a", "A", 0, 2, -1, null),
      new Mentions.Mention("person:p_x", "A and", 0, 6, -1, null), // overlaps @A
      new Mentions.Mention("person:p_y", "C", 3, 2, -1, null), // not what the text says
      new Mentions.Mention("person:p_z", "B", 7, 20, -1, null)));
    List<Mentions.Mention> ok = Mentions.valid(text, ms);
    assertEquals(2, ok.size());
    assertEquals("person:p_a", ok.get(0).ref);
    assertEquals("person:p_b", ok.get(1).ref);
  }

  @Test
  public void wireBothWays () throws Exception {
    JSONObject plain = GatewayBackend.sendBody("c1", "hi", null, 0, null, null, null);
    assertFalse(plain.has("mentions"));
    String text = "ask @Blake Ito";
    List<Mentions.Mention> ms = Collections.singletonList(new Mentions.Mention("person:v_blake", "Blake Ito", 4, 10, -1, null));
    JSONObject body = GatewayBackend.sendBody("c2", text, null, 0, null, null, ms);
    JSONObject sent = body.getJSONArray("mentions").getJSONObject(0);
    assertEquals(4, sent.length());
    assertEquals("person:v_blake", sent.getString("ref"));
    assertEquals("Blake Ito", sent.getString("label"));
    assertEquals(4, sent.getInt("offset"));
    assertEquals(10, sent.getInt("length"));
    SusModel.MessageInfo m = GatewayBackend.parseMessage(new JSONObject("{\"id\":9,\"role\":\"user\",\"text\":\"ask @Blake Ito at @Pitch\",\"date\":1,"
      + "\"mentions\":[{\"type\":\"person\",\"ref\":\"person:v_blake\",\"label\":\"Blake Ito\",\"offset\":4,\"length\":10,\"deepLink\":\"suslik://person/v_blake\"},"
      + "{\"type\":\"meeting\",\"ref\":\"meeting:r1\",\"label\":\"Pitch\",\"offset\":18,\"length\":6,\"t\":61,\"deepLink\":\"suslik://meeting/r1?t=61\"}]}"));
    assertEquals(2, m.mentions.size());
    assertEquals(61, m.mentions.get(1).t);
    assertEquals("suslik://meeting/r1?t=61", m.mentions.get(1).deepLink);
    assertEquals("copies keep them", 2, m.copy().mentions.size());
    assertTrue("no mentions: an empty list", GatewayBackend.parseMessage(new JSONObject("{\"id\":1,\"text\":\"x\"}")).mentions.isEmpty());
  }

  // --- drawing ---

  @Test
  public void aMentionIsALinkInTheBubble () {
    String text = "ask **@Blake Ito** about [the] @Q3 plan.pdf";
    int b = text.indexOf("@Blake"), f = text.indexOf("@Q3");
    List<Mentions.Mention> ms = Arrays.asList(
      new Mentions.Mention("person:v_blake", "Blake Ito", b, 10, -1, "suslik://person/v_blake"),
      new Mentions.Mention("file:f 1", "Q3 plan.pdf", f, 12, -1, null));
    String md = Mentions.markdown(text, ms);
    TdApi.FormattedText ft = Markdown.parse(md);
    assertEquals("ask @Blake Ito about [the] @Q3 plan.pdf", ft.text);
    TdApi.TextEntityTypeTextUrl person = null, file = null;
    int personAt = -1, fileAt = -1;
    for (TdApi.TextEntity e : ft.entities) {
      if (!(e.type instanceof TdApi.TextEntityTypeTextUrl)) continue;
      String covered = ft.text.substring(e.offset, e.offset + e.length);
      if (covered.equals("@Blake Ito")) { person = (TdApi.TextEntityTypeTextUrl) e.type; personAt = e.offset; }
      if (covered.equals("@Q3 plan.pdf")) { file = (TdApi.TextEntityTypeTextUrl) e.type; fileAt = e.offset; }
    }
    assertNotNull("the person is a link: " + md, person);
    assertEquals("suslik://person/v_blake", person.url);
    assertEquals(4, personAt);
    assertNotNull("the file is a link: " + md, file);
    SusLink fl = SusLink.parse(file.url);
    assertEquals(SusLink.Kind.FILE, fl.kind);
    assertEquals("f 1", fl.id);
    assertEquals("the name finds the file", "Q3 plan.pdf", fl.tab);
    assertTrue(fileAt > 0);
    boolean bold = false;
    for (TdApi.TextEntity e : ft.entities) bold |= e.type instanceof TdApi.TextEntityTypeBold && e.offset == 4;
    assertTrue("markdown around it still works", bold);
    TdApi.FormattedText shown = Mentions.emphasize(Markdown.parse(md));
    int bolds = 0;
    for (TdApi.TextEntity e : shown.entities) if (e.type instanceof TdApi.TextEntityTypeBold && e.offset == fileAt) bolds++;
    assertEquals("a mention is medium weight too", 1, bolds);
    int around = 0;
    for (TdApi.TextEntity e : shown.entities) if (e.type instanceof TdApi.TextEntityTypeBold && e.offset == 4) around++;
    assertEquals("not twice where the owner made it bold already", 1, around);
  }

  @Test
  public void aRangeThatDoesNotMatchStaysText () {
    String text = "ask @Blake";
    String md = Mentions.markdown(text, Collections.singletonList(new Mentions.Mention("person:v_blake", "Blake Ito", 4, 10, -1, null)));
    assertEquals(text, md);
    assertEquals(text, Mentions.markdown(text, Collections.emptyList()));
    assertEquals("brackets in a label are escaped", "[\\@\\[Q3\\] plan](suslik://note/a.md)",
      Mentions.markdown("@[Q3] plan", Collections.singletonList(new Mentions.Mention("note:a.md", "[Q3] plan", 0, 10, -1, null))));
    assertEquals("@[Q3] plan", Markdown.parse(Mentions.markdown("@[Q3] plan", Collections.singletonList(new Mentions.Mention("note:a.md", "[Q3] plan", 0, 10, -1, null)))).text);
  }

  // --- tokens in the composer ---

  @Test
  public void tokensAreAtomic () {
    assertEquals(Mentions.Edit.KEEP, Mentions.tokenEdit("@Blake Ito", "@Blake Ito"));
    assertEquals("Backspace at its end", Mentions.Edit.REMOVE, Mentions.tokenEdit("@Blake Ito", "@Blake It"));
    assertEquals("a cut inside", Mentions.Edit.REMOVE, Mentions.tokenEdit("@Blake Ito", "@Blato"));
    assertEquals("typed inside", Mentions.Edit.PLAIN, Mentions.tokenEdit("@Blake Ito", "@Blake X Ito"));
    assertEquals("replaced", Mentions.Edit.PLAIN, Mentions.tokenEdit("@Blake Ito", "@Blaine Ito"));
    // The caret steps over it.
    assertEquals(14, Mentions.snap(4, 14, 5, 4));
    assertEquals(4, Mentions.snap(4, 14, 13, 14));
    assertEquals(4, Mentions.snap(4, 14, 6, 6));
    assertEquals(14, Mentions.snap(4, 14, 12, 12));
    assertEquals(4, Mentions.snap(4, 14, 4, 0));
    assertEquals(20, Mentions.snap(4, 14, 20, 0));
  }

  @Test
  public void outboxAndDraftsKeepThem () throws Exception {
    Outbox.Item item = new Outbox.Item();
    item.chatId = 3;
    item.clientId = "c1";
    item.text = "ask @Blake Ito";
    item.mentions = Collections.singletonList(new Mentions.Mention("person:v_blake", "Blake Ito", 4, 10, -1, null));
    JSONObject o = Outbox.toJson(item);
    Outbox.Item back = Outbox.fromJson(new JSONObject(o.toString()));
    assertEquals(1, back.mentions.size());
    assertEquals("person:v_blake", back.mentions.get(0).ref);
    assertEquals(4, back.mentions.get(0).offset);
    assertTrue("none: an empty list", Outbox.fromJson(new JSONObject("{\"text\":\"x\"}")).mentions.isEmpty());

    // A draft keeps the composer's token (Telegram X's TextUrl entity), so the token comes back as a token.
    File dir = Files.createTempDirectory("sus-mentions").toFile();
    Drafts drafts = new Drafts(dir);
    String text = "ask @Blake Ito";
    TdApi.FormattedText ft = new TdApi.FormattedText(text, new TdApi.TextEntity[] {
      new TdApi.TextEntity(4, 10, new TdApi.TextEntityTypeTextUrl(Mentions.composerUrl("person:v_blake", -1)))});
    assertTrue(drafts.set(3, new TdApi.DraftMessage(null, 1, new TdApi.DraftMessageContentText(ft, null), 0, null)));
    Drafts reread = new Drafts(dir);
    reread.load();
    TdApi.DraftMessage d = reread.get(3);
    TdApi.FormattedText restored = ((TdApi.DraftMessageContentText) d.content).text;
    assertEquals(1, Mentions.fromEntities(restored.text, restored.entities).size());
  }

  // --- end to end in the engine (demo server) ---

  private final BlockingQueue<TdApi.Object> updates = new LinkedBlockingQueue<>();

  @Test
  public void sentMentionsReachTheServerAndComeBackAsLinks () throws Exception {
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateWaitTdlibParameters, 10_000);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    String dir = Files.createTempDirectory("sus-mentions-e2e").toString();
    p.databaseDirectory = dir;
    p.filesDirectory = dir;
    assertTrue(call(client, p) instanceof TdApi.Ok);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    await(TdApi.UpdateAuthorizationState.class, u -> u.authorizationState instanceof TdApi.AuthorizationStateReady, 10_000);
    call(client, new TdApi.LoadChats(new TdApi.ChatListMain(), 20));
    long chatId = ((TdApi.Chats) call(client, new TdApi.GetChats(new TdApi.ChatListMain(), 50))).chatIds[0];

    // The picker's own request through the demo server.
    Mentions.Result picked = Mentions.parse(DemoMentions.answer(Mentions.path("bla", null, chatId), new ArrayList<>()));
    assertEquals("person:v_blake", picked.items.get(0).ref);
    assertTrue("the demo finds by the other script too", Mentions.parse(DemoMentions.answer(Mentions.path("блейк", null, 0), new ArrayList<>())).items.size() > 0);
    assertEquals(Mentions.MEETING, Mentions.parse(DemoMentions.answer(Mentions.path("m:", null, 0), new ArrayList<>())).items.get(0).type);

    String text = "prep me for @Blake Ito";
    TdApi.FormattedText ft = new TdApi.FormattedText(text, new TdApi.TextEntity[] {
      new TdApi.TextEntity(12, 10, new TdApi.TextEntityTypeTextUrl(Mentions.composerUrl("person:v_blake", -1)))});
    TdApi.Message pending = (TdApi.Message) call(client, new TdApi.SendMessage(chatId, null, null, null, null, new TdApi.InputMessageText(ft, null, true)));
    assertLinked(pending, "suslik://person/v_blake");
    TdApi.UpdateMessageSendSucceeded ok = await(TdApi.UpdateMessageSendSucceeded.class, u -> u.oldMessageId == pending.id, 5_000);
    assertNotNull(FakeBackend.lastMentions);
    assertEquals(1, FakeBackend.lastMentions.size());
    assertEquals("person:v_blake", FakeBackend.lastMentions.get(0).ref);
    assertEquals(12, FakeBackend.lastMentions.get(0).offset);
    assertLinked(ok.message, "suslik://person/v_blake");
    TdApi.Message again = (TdApi.Message) call(client, new TdApi.GetMessage(chatId, ok.message.id));
    assertLinked(again, "suslik://person/v_blake");
    TdApi.UpdateNewMessage answer = await(TdApi.UpdateNewMessage.class, u -> u.message.chatId == chatId && !u.message.isOutgoing, 10_000);
    assertNotNull(answer);
    call(client, new TdApi.Close());
  }

  private static void assertLinked (TdApi.Message m, String url) {
    TdApi.FormattedText t = ((TdApi.MessageText) m.content).text;
    for (TdApi.TextEntity e : t.entities) {
      if (e.type instanceof TdApi.TextEntityTypeTextUrl && url.equals(((TdApi.TextEntityTypeTextUrl) e.type).url)) {
        assertEquals("@Blake Ito", t.text.substring(e.offset, e.offset + e.length));
        return;
      }
    }
    fail("no link to " + url + " in " + t.text);
  }

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  private final List<TdApi.Object> seen = new ArrayList<>();

  @SuppressWarnings("unchecked")
  private <T extends TdApi.Object> T await (Class<T> type, Predicate<T> match, long ms) throws InterruptedException {
    for (TdApi.Object o : seen) if (type.isInstance(o) && match.test((T) o)) return (T) o;
    long deadline = System.currentTimeMillis() + ms;
    while (System.currentTimeMillis() < deadline) {
      TdApi.Object o = updates.poll(20, TimeUnit.MILLISECONDS);
      if (o == null) continue;
      seen.add(o);
      if (type.isInstance(o) && match.test((T) o)) return (T) o;
    }
    fail("timed out waiting for " + type.getSimpleName());
    return null;
  }
}

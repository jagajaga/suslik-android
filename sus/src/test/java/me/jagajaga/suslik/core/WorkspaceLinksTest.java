package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Links to the assistant's workspace documents (owner, 2026-11-24: a tap on a link in a reply said "Can't open this
 * note — bad note path"): the bot wrote a vault-note link to a file in its workspace (chat 123, message 456). The app
 * passes every note path to the gateway as it is and opens suslik://workspace links; the server decides.
 */
public class WorkspaceLinksTest {
  /** Chat 123, message 456, as the bot wrote it. */
  static final String MESSAGE_456 = "suslik://note/../../../home/node/.openclaw/workspace/projects/supplier-intros-2026-03-14.md";
  /** The demo's link of that kind (its folder invented: the demo ships in the app). */
  static final String DEMO_456 = "suslik://note/../../../home/node/.openclaw/workspace/" + DemoWorkspace.REPORT;

  @Test
  public void message456OpensAsANoteWithItsPathAsWritten () {
    SusLink l = SusLink.parse(MESSAGE_456);
    assertNotNull(l);
    assertEquals(SusLink.Kind.NOTE, l.kind);
    assertEquals("../../../home/node/.openclaw/workspace/projects/supplier-intros-2026-03-14.md", l.id);
    assertEquals(MESSAGE_456, l.toUri());
  }

  @Test
  public void absoluteNotePathsGoToTheServerToo () {
    assertEquals("/home/node/.openclaw/workspace/x.md", SusLink.parse("suslik://note//home/node/.openclaw/workspace/x.md").id);
    assertEquals("/home/node/.openclaw/workspace/x.md", SusLink.parse("suslik://note/%2Fhome%2Fnode%2F.openclaw%2Fworkspace%2Fx.md").id);
    assertEquals(SusLink.Kind.NOTE, SusLink.parse("suslik://note/a\\b.md").kind);
    assertEquals("a\\b.md", SusLink.parse("suslik://note/a%5Cb.md").id);
  }

  @Test
  public void workspaceLinks () {
    SusLink l = SusLink.parse("suslik://workspace/research/supplier-intros-2026-03-14.md");
    assertNotNull(l);
    assertEquals(SusLink.Kind.WORKSPACE, l.kind);
    assertEquals("research/supplier-intros-2026-03-14.md", l.id);
    assertEquals(SusLink.workspace("research/supplier-intros-2026-03-14.md"), l);
    assertEquals(SusLink.Kind.WORKSPACE, SusLink.parse("SUSLIK://Workspace/a.md").kind);
    // Not a note: the same path is another document.
    assertTrue(!SusLink.note("a.md").equals(SusLink.workspace("a.md")));
  }

  @Test
  public void percentEncodingRoundTrips () {
    assertEquals("suslik://workspace/a%20b/%D0%9F%D0%BB%D0%B0%D0%BD%20%2B%20c%3F%23.md",
      SusLink.workspace("a b/План + c?#.md").toUri());
    for (String p : new String[] {"a b/План + c?#.md", "research/supplier-intros-2026-03-14.md", "x/100%.pdf", "../../../home/node/.openclaw/workspace/a b.md", "/abs/path.md"}) {
      for (SusLink l : new SusLink[] {SusLink.workspace(p), SusLink.note(p)}) {
        assertEquals(l.toUri(), l, SusLink.parse(l.toUri()));
        assertEquals(p, SusLink.parse(l.toUri()).id);
      }
    }
    // The bot percent-encodes each segment as the app does; '/' may come encoded as well.
    assertEquals("research/supplier intros.md", SusLink.parse("suslik://workspace/research%2Fsupplier%20intros.md").id);
  }

  @Test
  public void refusesOnlyWhatNoServerCanOpen () {
    assertNull(SusLink.parse("suslik://workspace"));
    assertNull(SusLink.parse("suslik://workspace/"));
    assertNull(SusLink.parse("suslik://workspace/a%00.md"));
    assertNull(SusLink.parse("suslik://workspace/%E0%A4%A"));
    assertNull(SusLink.parse("suslik://note/"));
    assertNull(SusLink.parse("suslik://note/%00"));
    assertNull(SusLink.parse("suslik://note/%E0%A4%A"));
  }

  @Test
  public void searchResultsOpenWorkspaceLinks () throws Exception {
    assertEquals(SusLink.workspace("research/a.md"),
      Find.link(new Find.Item(new JSONObject().put("type", "note").put("deepLink", "suslik://workspace/research/a.md"))));
    assertEquals(SusLink.parse(MESSAGE_456), Find.link(new Find.Item(new JSONObject().put("type", "note").put("deepLink", MESSAGE_456))));
  }

  @Test
  public void message456KeepsItsLinkThroughMarkdown () {
    TdApi.FormattedText t = Markdown.parse("Here is the [mutual connections report](" + MESSAGE_456 + ").");
    TdApi.TextEntity e = null;
    for (TdApi.TextEntity x : t.entities) if (x.type instanceof TdApi.TextEntityTypeTextUrl) e = x;
    assertNotNull(t.text, e);
    assertEquals(MESSAGE_456, ((TdApi.TextEntityTypeTextUrl) e.type).url);
    assertEquals("mutual connections report", t.text.substring(e.offset, e.offset + e.length));
  }

  @Test
  public void gatewayErrorsKeepTheirCode () {
    SusException gone = new SusException(404, "This file is no longer in the assistant's workspace.");
    gone.body = "{\"error\":\"This file is no longer in the assistant's workspace.\",\"code\":\"file_gone\"}";
    GatewayError g = GatewayError.of(404, GatewayError.wire(gone));
    assertEquals(404, g.status);
    assertEquals("file_gone", g.code);
    assertEquals("This file is no longer in the assistant's workspace.", g.message);
    // Without a code (old servers, vault notes) or without a body (the network): the message, no code.
    SusException none = new SusException(404, "no such note");
    none.body = "{\"error\":\"no such note\"}";
    assertEquals("", GatewayError.of(404, GatewayError.wire(none)).code);
    assertEquals("no such note", GatewayError.of(404, GatewayError.wire(none)).message);
    SusException net = new SusException(0, "Network error: timeout");
    assertEquals("Network error: timeout", GatewayError.of(0, GatewayError.wire(net)).message);
    SusException html = new SusException(502, "HTTP 502");
    html.body = "<html>Bad gateway</html>";
    assertEquals("HTTP 502", GatewayError.of(502, GatewayError.wire(html)).message);
    // A message that is not JSON (an engine that never asked for the body).
    assertEquals("Not signed in", GatewayError.of(401, "Not signed in").message);
    assertEquals("", GatewayError.of(401, "Not signed in").code);
  }

  // The engine against the demo, which answers as the gateway does.

  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(10_000);

  private static TdApi.Object call (Client client, TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  private static String q (String s) throws Exception {
    return java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20");
  }

  private Client signedIn () throws Exception {
    File dir = Files.createTempDirectory("sus").toFile();
    Client client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    long deadline = System.currentTimeMillis() + 10_000;
    while (System.currentTimeMillis() < deadline && !(call(client, p) instanceof TdApi.Ok)) Thread.sleep(50);
    assertTrue(call(client, new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    for (int i = 0; i < 100 && !(call(client, new SusFunctions.Api("GET", "/api/v1/me", null)) instanceof TdApi.Text); i++) Thread.sleep(50);
    return client;
  }

  private static GatewayError failure (TdApi.Object r) {
    assertTrue(String.valueOf(r), r instanceof TdApi.Error);
    return GatewayError.of(((TdApi.Error) r).code, ((TdApi.Error) r).message);
  }

  @Test
  public void theDemoAnswersAsTheGateway () throws Exception {
    Client client = signedIn();
    String id = SusLink.parse(DEMO_456).id;
    TdApi.Object r = call(client, new SusFunctions.Api("GET", "/api/v1/notes/note?path=" + q(id), null, true));
    assertTrue(String.valueOf(r), r instanceof TdApi.Text);
    JSONObject doc = new JSONObject(((TdApi.Text) r).text);
    assertEquals("workspace", doc.getString("source"));
    assertEquals(DemoWorkspace.REPORT, doc.getString("path"));
    assertEquals("supplier-intros-2026-03-14", doc.getString("title"));
    assertEquals("markdown", doc.getString("kind"));
    // The same document by its workspace link.
    r = call(client, new SusFunctions.Api("GET", "/api/v1/notes/workspace?path=" + q(DemoWorkspace.REPORT), null, true));
    assertEquals(DemoWorkspace.REPORT, new JSONObject(((TdApi.Text) r).text).getString("path"));

    GatewayError gone = failure(call(client, new SusFunctions.Api("GET", "/api/v1/notes/workspace?path=" + q(DemoWorkspace.GONE), null, true)));
    assertEquals(404, gone.status);
    assertEquals("file_gone", gone.code);
    GatewayError bad = failure(call(client, new SusFunctions.Api("GET", "/api/v1/notes/note?path=" + q("../../etc/passwd"), null, true)));
    assertEquals(400, bad.status);
    assertEquals("bad_path", bad.code);
    assertEquals("", failure(call(client, new SusFunctions.Api("GET", "/api/v1/notes/note?path=" + q("Nowhere/x.md"), null, true))).code);
    // Screens that never asked for the code keep the human message.
    TdApi.Object plain = call(client, new SusFunctions.Api("GET", "/api/v1/notes/workspace?path=" + q(DemoWorkspace.GONE), null));
    assertEquals("This file is no longer in the assistant's workspace.", ((TdApi.Error) plain).message);

    // A kind=file document's bytes.
    File dest = new File(Files.createTempDirectory("ws").toFile(), "supplier-intros-graph.pdf");
    TdApi.Object got = call(client, new SusFunctions.Fetch("/api/v1/notes/workspace/file?path=" + q(DemoWorkspace.GRAPH), dest.getPath()));
    assertEquals(dest.getPath(), ((TdApi.Text) got).text);
    assertTrue(new String(Files.readAllBytes(dest.toPath()), StandardCharsets.US_ASCII).startsWith("%PDF-"));
    GatewayError fileGone = failure(call(client, new SusFunctions.Fetch("/api/v1/notes/workspace/file?path=" + q(DemoWorkspace.GONE),
      new File(dest.getParentFile(), "x.md").getPath())));
    assertEquals("file_gone", fileGone.code);
  }

  @Test
  public void theDemoChatLinksTheWaysTheBotWrites () {
    assertTrue(DemoWorkspace.ANSWER.contains("(" + DEMO_456 + ")"));
    assertTrue(DemoWorkspace.ANSWER.contains("(" + SusLink.workspace(DemoWorkspace.GRAPH).toUri() + ")"));
    assertTrue(DemoWorkspace.ANSWER.contains("(" + SusLink.workspace(DemoWorkspace.GONE).toUri() + ")"));
  }
}

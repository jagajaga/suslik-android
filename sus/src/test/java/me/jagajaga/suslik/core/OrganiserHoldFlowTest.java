package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.junit.After;
import org.junit.Test;

/**
 * The organiser's archiving is shown at once (owner: "If I tidy or archive chats, I should see that immediately, even if
 * on the server it's working async"), through the engine as the app drives it (SusFunctions.OrganiserArchive) against
 * the demo server: the chats leave the list before the server answers, a chat list fetched before the server's job got
 * to them does not bring them back, a job that stops on a failure puts back exactly the chats it did not archive and
 * says why, and Undo brings them back at once.
 */
public class OrganiserHoldFlowTest {
  private final BlockingQueue<TdApi.Object> updates = new ArrayBlockingQueue<>(20_000);
  private final List<String> refused = new CopyOnWriteArrayList<>();

  @After
  public void reset () {
    SusEngine.setAppInBackground(false);
    SusEngine.setNotifier(null);
    SusEngine.setBackendFactory((serverUrl, token) -> {
      if (FakeBackend.DEMO_URL.equalsIgnoreCase(serverUrl.trim())) return new FakeBackend();
      return new GatewayBackend(serverUrl, token);
    });
  }

  /** The demo server, with its organiser answers held back on demand and its chat list frozen on demand (stale). */
  static final class Gated implements SusBackend {
    final FakeBackend demo = new FakeBackend(10);
    /** The organiser's approve and undo answers wait here while [holdAnswers] (the server is slow). */
    volatile boolean holdAnswers;
    final List<Runnable> heldAnswers = new CopyOnWriteArrayList<>();
    /** Answered instead of the server's list: one fetched before the job archived anything. */
    volatile List<SusModel.ChatInfo> stale;
    /** The chat list does not answer (a slow network): what the screen shows comes from the hold alone. */
    volatile boolean listHangs;

    /** Lets the held answers go (once the demo has made one: it answers on its own thread). */
    void answerHeld () throws InterruptedException {
      long deadline = System.currentTimeMillis() + 5000;
      while (heldAnswers.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(20);
      List<Runnable> due = new ArrayList<>(heldAnswers);
      heldAnswers.clear();
      for (Runnable r : due) r.run();
    }

    @Override public void request (String method, String path, String json, Callback<String> cb) {
      boolean organiser = SusOrganiser.APPROVE.equals(path) || SusOrganiser.UNDO.equals(path);
      if (organiser && holdAnswers) {
        demo.request(method, path, json, (answer, error) -> heldAnswers.add(() -> cb.onResult(answer, error)));
        return;
      }
      demo.request(method, path, json, cb);
    }

    @Override public void listChats (Callback<List<SusModel.ChatInfo>> cb) {
      if (listHangs) return;
      List<SusModel.ChatInfo> s = stale;
      if (s == null) {
        demo.listChats(cb);
        return;
      }
      List<SusModel.ChatInfo> copy = new ArrayList<>();
      for (SusModel.ChatInfo c : s) copy.add(c.copy());
      new Thread(() -> cb.onResult(copy, null)).start();
    }

    @Override public void login (String u, String p, String t, String d, Callback<SusModel.Session> cb) { demo.login(u, p, t, d, cb); }
    @Override public void postJson (String path, String json, Callback<String> cb) { demo.postJson(path, json, cb); }
    @Override public void passkeyLogin (String r, String j, String d, Callback<SusModel.Session> cb) { demo.passkeyLogin(r, j, d, cb); }
    @Override public void history (long chatId, long beforeId, int limit, Callback<SusModel.HistoryPage> cb) { demo.history(chatId, beforeId, limit, cb); }
    @Override public void sendText (long chatId, String clientId, String text, List<String> fileIds, Callback<SusModel.MessageInfo> cb) { demo.sendText(chatId, clientId, text, fileIds, cb); }
    @Override public void upload (File file, SusModel.AttachmentInfo meta, Progress progress, Callback<SusModel.AttachmentInfo> cb) { demo.upload(file, meta, progress, cb); }
    @Override public void download (String fileId, File dest, Progress progress, Callback<File> cb) { demo.download(fileId, dest, progress, cb); }
    @Override public void createChat (String title, Callback<SusModel.ChatInfo> cb) { demo.createChat(title, cb); }
    @Override public void updateChat (long chatId, String title, Boolean archived, Boolean pinned, Callback<SusModel.ChatInfo> cb) { demo.updateChat(chatId, title, archived, pinned, cb); }
    @Override public void deleteChat (long chatId, Callback<Void> cb) { demo.deleteChat(chatId, cb); }
    @Override public void markRead (long chatId, long messageId) { demo.markRead(chatId, messageId); }
    @Override public void startEvents (EventListener l) { demo.startEvents(l); }
    @Override public void logout () { demo.logout(); }
    @Override public void close () { demo.close(); }
  }

  private Gated backend;
  private Client client;

  private TdApi.Object call (TdApi.Function<?> f) throws InterruptedException {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    TdApi.Object r = result.poll(10, TimeUnit.SECONDS);
    assertNotNull("no answer to " + f.getClass().getSimpleName(), r);
    return r;
  }

  /** Sends [f] without waiting for its answer (the server holds it back). */
  private BlockingQueue<TdApi.Object> send (TdApi.Function<?> f) {
    BlockingQueue<TdApi.Object> result = new ArrayBlockingQueue<>(1);
    client.send(f, result::add);
    return result;
  }

  private String api (String method, String path, String body) throws InterruptedException {
    TdApi.Object r = call(new SusFunctions.Api(method, path, body));
    assertTrue(path + ": " + r, r instanceof TdApi.Text);
    return ((TdApi.Text) r).text;
  }

  private List<Long> list (TdApi.ChatList l) throws InterruptedException {
    long[] ids = ((TdApi.Chats) call(new TdApi.GetChats(l, 200))).chatIds;
    List<Long> out = new ArrayList<>();
    for (long id : ids) out.add(id);
    return out;
  }

  private List<Long> main () throws InterruptedException {
    return list(new TdApi.ChatListMain());
  }

  private List<Long> archive () throws InterruptedException {
    return list(new TdApi.ChatListArchive());
  }

  /** Waits until [check] holds (the engine works on its own thread), up to 6 s. */
  private void eventually (String what, Check check) throws Exception {
    long deadline = System.currentTimeMillis() + 6000;
    while (!check.ok()) {
      if (System.currentTimeMillis() > deadline) throw new AssertionError(what);
      Thread.sleep(50);
    }
  }

  interface Check {
    boolean ok () throws Exception;
  }

  /** The demo's daily preview to approve: its chats, riskiest first. */
  private List<Long> signInWithPreview () throws Exception {
    backend = new Gated();
    SusEngine.setBackendFactory((url, token) -> backend);
    SusEngine.setNotifier(new SusEngine.Notifier() {
      @Override public boolean onBotMessage (long chatId, String chatTitle, String botName, String preview, long messageId, boolean silent) { return false; }
      @Override public void onChangeRefused (String what, String message) { refused.add(what + "|" + message); }
    });
    File dir = Files.createTempDirectory("sus").toFile();
    client = Client.create(updates::add, Throwable::printStackTrace, Throwable::printStackTrace);
    TdApi.SetTdlibParameters p = new TdApi.SetTdlibParameters();
    p.databaseDirectory = dir.getAbsolutePath();
    p.filesDirectory = dir.getAbsolutePath();
    call(p);
    assertTrue(call(new SusFunctions.Login("demo", "demo", "123456", "test")) instanceof TdApi.Ok);
    call(new TdApi.LoadChats(new TdApi.ChatListMain(), 100));
    SusOrganiser.View v = SusOrganiser.parse(api("POST", SusOrganiser.PATH + "/demo-reset", "{}"));
    assertNotNull(v);
    assertNotNull("the demo offers a preview", v.offer());
    List<Long> ids = SusOrganiser.archivingIds(v.offer(), Collections.emptyList());
    assertTrue("the demo previews a few chats", ids.size() >= 3);
    eventually("the preview's chats are in the list", () -> main().containsAll(ids));
    return ids;
  }

  private static long[] arr (List<Long> ids) {
    long[] a = new long[ids.size()];
    for (int i = 0; i < a.length; i++) a[i] = ids.get(i);
    return a;
  }

  private SusFunctions.OrganiserArchive approve (List<Long> ids) {
    return new SusFunctions.OrganiserArchive(arr(ids), false, false, SusOrganiser.APPROVE, SusOrganiser.approveBody(Collections.emptyList()));
  }

  @Test
  public void theChatsLeaveTheListBeforeTheServerAnswersAndAStaleListDoesNotBringThemBack () throws Exception {
    List<Long> ids = signInWithPreview();
    api("POST", SusOrganiser.PATH + "/demo-hold", "{}"); // the job stops after its first chat and stays "Archiving…"
    // A chat list fetched before the job archived anything, to be answered on the next refresh.
    BlockingQueue<List<SusModel.ChatInfo>> before = new ArrayBlockingQueue<>(1);
    backend.demo.listChats((l, e) -> before.add(l));
    List<SusModel.ChatInfo> stale = before.poll(5, TimeUnit.SECONDS);
    assertNotNull(stale);

    backend.holdAnswers = true;
    BlockingQueue<TdApi.Object> answer = send(approve(ids));
    // The server has not answered: the chats are already in the Archive, not in the list.
    List<Long> main = main(), archive = archive();
    for (long id : ids) {
      assertFalse("chat " + id + " left the list at once", main.contains(id));
      assertTrue("chat " + id + " is in the Archive at once", archive.contains(id));
    }
    assertTrue("the call still waits for the server", answer.isEmpty());
    backend.holdAnswers = false;
    backend.answerHeld();
    assertTrue(answer.poll(5, TimeUnit.SECONDS) instanceof TdApi.Text);

    // A refresh answered with the list from before (the server's job is still running): nothing comes back.
    backend.stale = stale;
    SusEngine.setAppInBackground(true);
    SusEngine.setAppInBackground(false);
    Thread.sleep(1500);
    main = main();
    for (long id : ids) assertFalse("a stale list must not bring chat " + id + " back", main.contains(id));
    assertTrue("nothing was said to have failed", refused.isEmpty());
  }

  @Test
  public void aFailedJobPutsBackOnlyTheChatsItDidNotArchiveAndSaysWhy () throws Exception {
    List<Long> ids = signInWithPreview();
    api("POST", SusOrganiser.PATH + "/demo-fail", "{}"); // stops after its first chat: "the server is busy right now"
    backend.listHangs = true; // the chats come back from the server's word on each, not from a new list
    assertTrue(call(approve(ids)) instanceof TdApi.Text);
    long first = ids.get(0);
    eventually("the rest come back to the list", () -> main().containsAll(ids.subList(1, ids.size())));
    List<Long> main = main(), archive = archive();
    assertFalse("the chat the server archived stays archived", main.contains(first));
    assertTrue(archive.contains(first));
    for (long id : ids.subList(1, ids.size())) assertFalse("chat " + id + " is out of the Archive", archive.contains(id));
    eventually("he is told why", () -> !refused.isEmpty());
    int back = ids.size() - 1;
    assertEquals(SusEngine.ORGANISER_REFUSED + "|" + back + " chats couldn't be archived and are back in your list: the server is busy right now",
      refused.get(0));
    assertEquals("the toast says it as the server words it", back + " chats couldn't be archived and are back in your list: the server is busy right now",
      Freshness.refused(SusEngine.ORGANISER_REFUSED, refused.get(0).substring(refused.get(0).indexOf('|') + 1)));

    backend.listHangs = false;
    // Try again: those chats leave the list at once again, and this time the job finishes.
    backend.holdAnswers = true;
    BlockingQueue<TdApi.Object> answer = send(new SusFunctions.OrganiserArchive(new long[0], false, true, SusOrganiser.APPROVE, SusOrganiser.approveBody(Collections.emptyList())));
    main = main();
    for (long id : ids) assertFalse("Try again: chat " + id + " leaves the list at once", main.contains(id));
    backend.holdAnswers = false;
    backend.answerHeld();
    assertTrue(answer.poll(5, TimeUnit.SECONDS) instanceof TdApi.Text);
    eventually("all archived on the server", () -> archive().containsAll(ids));
  }

  @Test
  public void undoBringsTheChatsBackAtOnce () throws Exception {
    List<Long> ids = signInWithPreview();
    api("POST", SusOrganiser.PATH + "/demo-hold", "{}");
    assertTrue(call(approve(ids)) instanceof TdApi.Text);
    eventually("the server archived the first", () -> !main().contains(ids.get(0)));

    backend.holdAnswers = true;
    BlockingQueue<TdApi.Object> answer = send(new SusFunctions.OrganiserArchive(new long[0], true, false, SusOrganiser.UNDO, SusOrganiser.undoJobBody()));
    List<Long> main = main();
    for (long id : ids) assertTrue("Undo: chat " + id + " is back in the list before the server answers", main.contains(id));
    backend.holdAnswers = false;
    backend.answerHeld();
    assertTrue(answer.poll(5, TimeUnit.SECONDS) instanceof TdApi.Text);
    Thread.sleep(800);
    assertTrue("and stays back", main().containsAll(ids));
    assertTrue(Collections.disjoint(archive(), ids));
  }
}

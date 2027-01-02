/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Links open the right chat (feature deeplinks), the app's side, read from its sources (run from sus/, as CI does). The
 * rules themselves are OpenOrder's (OpenOrderTest); this checks the app asks them everywhere: a link is kept before the
 * busy check and waits in one process-wide slot until navigation says it is free (the header too); a cold start still
 * builds its stack; every touch and every typed letter counts; every kind of Inbox answer is judged before it acts, on
 * the screen in front, and a late one only offers Open; every tap of ours carries its sign-in; no fixed waits.
 */
public class OpenRightChatGuardTest {
  static final Path APP = Paths.get("../app/src/main/java");
  static final Path TGX = APP.resolve("org/thunderdog/challegram");
  static final Path SUS = APP.resolve("me/jagajaga/suslik");

  /** The source without comments ("suslik://" links in strings stay). */
  static String code (Path p) {
    try {
      String s = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
      return s.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)(^|[ \\t])//.*$", "$1");
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  /** The body of what [signature] declares, its braces matched. */
  static String body (String code, String signature) {
    return UpstreamPromosGuardTest.body(code, signature);
  }

  static String squash (String s) {
    return s.replaceAll("\\s+", " ");
  }

  @Test public void aLinkIsKeptBeforeTheBusyCheckWithItsIntentUsedUp () {
    String handle = squash(body(code(TGX.resolve("MainActivity.java")), "private boolean handleIntent ("));
    int link = handle.indexOf("suslikLinkOf(action, intent)");
    int busy = handle.indexOf("isNavigationBusy()");
    assertTrue("handleIntent reads suslik:// links", link > 0);
    assertTrue("before its busy check: a link during a screen's animation waits, not lost", busy > link);
    assertTrue("the intent is used up before the link waits (a recreated activity must not open it again)",
      handle.contains("if (susLink != null) { intent.setAction(\"\"); setIntent(intent); return me.jagajaga.suslik.ui.SusLinks.arrive(this, susLink, intent); }"));
    assertFalse("no other way to open a suslik:// link from an intent", handle.contains("SusLinks.route("));
  }

  @Test public void aColdStartStillBuildsItsStack () {
    String main = squash(code(TGX.resolve("MainActivity.java")));
    assertTrue("a link that waits (handleIntent false) lets initAuthorizedController build the chat list",
      squash(body(main, "private void initAuthorizedController ()")).contains("if (handleIntent(action, intent, true)) { return; }"));
    String links = squash(code(SUS.resolve("ui/SusLinks.kt")));
    String release = squash(body(links, "private fun release(activity: MainActivity): Boolean"));
    assertTrue("while it waits, arrive says it wasn't dealt with",
      Pattern.compile("if \\(r == OpenOrder\\.Release\\.WAIT\\) \\{.*?return false \\}").matcher(release).find());
    assertTrue(links.contains("fun arrive(activity: MainActivity, link: SusLink, intent: Intent): Boolean {"));
    assertTrue("arrive answers what release says", squash(body(links, "private fun keep(")).endsWith("return release(activity) "));
  }

  @Test public void theWaitingLinkIsTheProcesssNotTheActivitys () {
    String links = code(SUS.resolve("ui/SusLinks.kt"));
    assertTrue("one slot in the SusLinks object", Pattern.compile("(?s)\\nobject SusLinks \\{.*\\n  private var held: Pair<Long, SusLink>\\? = null").matcher(links).find());
    String main = code(TGX.resolve("MainActivity.java")) + code(TGX.resolve("BaseActivity.java"));
    Matcher field = Pattern.compile("(?m)^  (?:(?:private|protected|public|static|final|volatile)\\s+)*(?:@\\w+\\s+)?[\\w.]*SusLink\\s+\\w+\\s*[;=]").matcher(main);
    assertFalse("no link kept on the Activity: it dies with a rotation", field.find());
  }

  @Test public void navigationSaysWhenItIsFree () {
    String main = squash(code(TGX.resolve("MainActivity.java")));
    assertTrue(squash(body(main, "public void notifyBackPressAvailabilityChanged ()")).contains("super.notifyBackPressAvailabilityChanged(); me.jagajaga.suslik.ui.SusLinks.navigationChanged(this);"));
    assertTrue("free: built, nothing moving (navigation, header, popups, the recorder), no passcode",
      squash(body(main, "public boolean suslikCanRoute ()")).contains("return navigation != null && !navigation.isEmpty() && !isNavigationBusy() && !isPasscodeShowing() && !isFinishing();"));
    String header = squash(code(TGX.resolve("navigation/HeaderView.java")));
    assertTrue("the header's animation end says so too (isNavigationBusy waits on it)",
      header.contains("isAnimating = false; org.thunderdog.challegram.BaseActivity suslikActivity = UI.getContext(getContext()); if (suslikActivity != null) suslikActivity.notifyBackPressAvailabilityChanged();"));
    String nav = squash(code(TGX.resolve("navigation/NavigationController.java")));
    assertTrue("and the first screen once it is in place (a cold start)",
      squash(body(nav, "public void initController (ViewController<?> with)")).contains("((BaseActivity) context).notifyBackPressAvailabilityChanged(); }"));
    assertTrue("the RecordAudioVideoController still says when it closes", code(TGX.resolve("player/RecordAudioVideoController.java")).contains("notifyBackPressAvailabilityChanged()"));
  }

  @Test public void noFixedWaits () {
    String links = code(SUS.resolve("ui/SusLinks.kt"));
    assertFalse("no fixed 300 ms after a cold start", Pattern.compile("UI\\.post\\(\\{[^}]*routeNow[^}]*\\}, *\\d+\\)").matcher(links).find());
    assertTrue("TDLib started first (some links need it)", squash(links).contains("TdlibManager.instance().current().awaitInitialization { UI.post { routing = false if (!activity.isFinishing) routeNow(activity, link) navigationChanged(activity) } }"));
    assertTrue("a link that comes while another is on its way waits for what that one opens", squash(links).contains("activity.suslikCanRoute() && !routing)"));
    assertTrue("Chats never destroys a page that is still moving", squash(body(code(TGX.resolve("MainActivity.java")), "private void openMainController (int accountId)")).contains("} else if (navigation.isAnimating()) {"));
  }

  @Test public void everyTouchAndEveryLetterCounts () {
    String main = squash(code(TGX.resolve("MainActivity.java")));
    assertTrue(squash(body(main, "public void onUserInteraction ()")).contains("me.jagajaga.suslik.core.OpenOrder.touch();"));
    String input = squash(code(TGX.resolve("component/chat/InputView.java")));
    assertTrue("soft-keyboard typing never reaches onUserInteraction: the message field's own watcher counts it",
      squash(body(input, "public void onTextChanged (CharSequence s, int start, int before, int count)"))
        .contains("boolean byUser = !isSettingText || settingByUserAction; if (byUser) { me.jagajaga.suslik.core.OpenOrder.touch(); }"));
  }

  @Test public void everyInboxAnswerIsJudgedOnTheScreenInFront () {
    String inbox = code(SUS.resolve("inbox/SusInbox.kt"));
    String open = squash(body(inbox, "private fun openFor(ticket: OpenOrder.Ticket, id: String)"));
    // Every branch (web page, link, chat) goes through answer(): none opens by itself.
    assertTrue(open.contains("target != null && target.startsWith(\"https://\") -> answer(ticket, SusOpenNotice.Opening.Web(target))"));
    assertTrue(open.contains("?.let { answer(ticket, SusOpenNotice.Opening.AppLink(it)) }"));
    assertTrue(open.contains("chatId != 0L -> awaitChat(chatId, 0) { chat -> answer(ticket, SusOpenNotice.Opening.Chat(chatId, chat?.title)) }"));
    for (String opens : new String[] {"startActivity", "suslikOpenChat", "SusLinks.route", "SusOpenNotice.open("}) {
      assertFalse("openFor opens nothing itself: " + opens, open.contains(opens));
    }
    String answer = squash(body(inbox, "private fun answer(ticket: OpenOrder.Ticket, opening: SusOpenNotice.Opening)"));
    assertTrue(answer.contains("when (OpenOrder.shared().decide(ticket, SusEngine.signIn()?.id)) {"));
    assertTrue("in time: opened", answer.contains("OpenOrder.Decision.MOVE -> SusOpenNotice.open(ticket, opening)"));
    assertTrue("late: only offered", answer.contains("OpenOrder.Decision.NOTICE -> SusOpenNotice.offer(ticket, opening)"));
    assertTrue("a newer request or another sign-in: nothing", answer.contains("OpenOrder.Decision.DROP -> Log.i("));
    assertFalse("the Activity of the tap may be gone by the answer: none is kept", open.contains("activity") || answer.contains("activity"));
    String tap = squash(body(inbox, "fun open(activity: Activity, id: String, inList: Boolean = false)"));
    assertTrue("the ticket waits for the sign-in (a cold start)", tap.contains("SusEngine.onSignInPublished {"));
    assertTrue("the Inbox page's own tap is judged by touches only",
      tap.contains("openFor(if (inList) OpenOrder.shared().tapInList(signIn) else OpenOrder.shared().ticket(signIn), id)"));
    assertTrue(code(SUS.resolve("inbox/SusInboxController.kt")).contains("SusInbox.open(context(), e.id, inList = true)"));

    String notice = squash(code(SUS.resolve("ui/SusOpenNotice.kt")));
    assertTrue("the screen in front, not the tap's", notice.contains("private fun front(): MainActivity? = (UI.getUiContext() as? MainActivity)?.takeIf { it.activityState == UI.State.RESUMED && !it.isFinishing }"));
    assertTrue(squash(body(notice, "fun open(ticket: OpenOrder.Ticket, opening: Opening)")).trim().startsWith("val a = front() ?: return later(ticket, opening)"));
    assertTrue(squash(body(notice, "fun offer(ticket: OpenOrder.Ticket, opening: Opening)")).trim().startsWith("val a = front() ?: return later(ticket, opening) show(a, ticket, opening)"));
    String tapped = squash(body(notice, "private fun tapped(a: MainActivity, ticket: OpenOrder.Ticket, o: Opening)")).trim();
    assertTrue("Open rechecks the sign-in", tapped.startsWith("if (ticket.signIn != null && ticket.signIn != SusEngine.signIn()?.id) {"));
    assertEquals("the browser opens only in act(), from a MOVE or an Open", 1, count(notice, "Intent.ACTION_VIEW"));
  }

  /**
   * One style (owner, item 5 review): the notice is the app's glass pill, GlassPill, centred
   * above the message field, its title on up to two lines; never a SnackBar or a pill of its own.
   */
  @Test public void theNoticeIsTheAppsOnePill () {
    String notice = code(SUS.resolve("ui/SusOpenNotice.kt"));
    assertTrue("the shared pill, its over-the-messages kind", notice.contains("pill.background = GlassPill.overMessages()"));
    String pill = code(SUS.resolve("ui/glass/GlassPill.kt"));
    assertTrue("solid over the messages: no message text reads through it", pill.contains("fun overMessages(): GlassDrawable = background().also { it.solid = true }"));
    assertTrue("over content", pill.contains("it.overContent = true"));
    assertTrue("only the title is cut: \" is ready\" stays", squash(notice).contains("val fitted = ReadyText.fit(title, SusStrings.get(SusStrings.OPEN_READY_CHAT)) { s -> StaticLayout.Builder.obtain(s, 0, s.length, t.paint, width).build().lineCount <= 2 }"));
    assertTrue(squash(notice).contains("if (fitted != t.text.toString()) t.post { t.text = fitted }"));
    assertFalse("no SnackBar", notice.contains("SnackBar"));
    assertFalse("no glass of its own", notice.contains("GlassDrawable("));
    assertTrue("centred", notice.contains("strip.addView(pill, FrameLayoutFix.newParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))"));
    assertTrue("the title wraps to two lines before it is cut", notice.contains("words.maxLines = 2"));
    assertTrue("as wide as the message field at most", notice.contains("val cap = minOf(MeasureSpec.getSize(widthSpec), widest)"));
    assertTrue("Open in normal case", !notice.contains("uppercase") && notice.contains("SusStrings.get(if (o is Opening.Web) SusStrings.OPEN_LINK else SusStrings.OPEN)"));
    String offer = code(SUS.resolve("ui/SusFolderSuggestionsBanner.kt"));
    assertTrue("the chat list's offers are a strip over the chats, never a pill on them", offer.contains("ExpressiveStrip(ctx)") && !offer.contains("GlassPill"));
    String chats = code(TGX.resolve("ui/MainController.java"));
    assertFalse("what waits in the Inbox is the number on its tab in the bar below, never a strip over the chats", chats.contains("InboxNeeds") || chats.contains("ExpressiveStrip("));
    assertTrue(code(SUS.resolve("ui/glass/GlassPill.kt")).contains("GlassDrawable(GlassDrawable.SHAPE_CAPSULE, Glass.STYLE_DENSE, ColorId.filling)"));
  }

  @Test public void everyTapOfOursCarriesItsSignIn () {
    assertTrue("a chat notification", squash(code(SUS.resolve("notify/SusNotifier.java"))).contains("me.jagajaga.suslik.ui.SusLinks.intent(context, link, signIn != null ? signIn.id : null)"));
    assertTrue("an Inbox notification", code(SUS.resolve("inbox/SusInbox.kt")).contains("SusLinks.intent(context, SusLink.inbox(item.id), SusEngine.signIn()?.id)"));
    String actions = code(SUS.resolve("notify/SusNotificationActions.kt"));
    assertTrue("\"Reply not sent\"", actions.contains("SusLinks.intent(context, open, signIn)"));
    Matcher m = Pattern.compile("\\bnotSent\\((?:[^()]|\\([^()]*(?:\\([^()]*\\))?[^()]*\\))*\\)").matcher(squash(actions));
    int calls = 0;
    while (m.find()) {
      String call = m.group();
      if (call.startsWith("notSent(context: Context")) continue;
      calls++;
      assertTrue("each \"Reply not sent\" carries its notification's sign-in: " + call,
        call.endsWith("intent.getStringExtra(KEY_SIGN_IN))") || call.endsWith("signIn())"));
    }
    assertEquals(5, calls);
    String links = squash(code(SUS.resolve("ui/SusLinks.kt")));
    assertTrue("a tap of ours always says so (empty: shown before sign-ins were remembered)", links.contains("intent(context, link).putExtra(EXTRA_SIGN_IN, signIn.orEmpty())"));
    assertTrue(links.contains("val checked = intent.hasExtra(EXTRA_SIGN_IN)"));
  }

  static int count (String s, String what) {
    int n = 0;
    for (int i = s.indexOf(what); i >= 0; i = s.indexOf(what, i + 1)) n++;
    return n;
  }
}

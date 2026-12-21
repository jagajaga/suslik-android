/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The circles screens (app/…/circles) are a thin client with deliberate exceptions (docs/CIRCLES.md §15.2): every word
 * is the answer's (`words`, `title`, `text`, `line`) or an app-local word from words.json (CircleWords), never a sentence
 * of their own; their rows are the Memory page's and the app's chips, with no colours, text views or paints of their
 * own; the approver key is its own keystore key, apart from the step-up key; a queued signed write keeps its
 * Idempotency-Key on every try; and every card is verified before it is shown. Read from the sources (run from sus/).
 */
// feature: asks.list, circles.edit, askers.list, approvers.manage
public class CirclesScreensGuardTest {
  static final Path DIR = Paths.get("../app/src/main/java/me/jagajaga/suslik/circles");

  static List<Path> screens () throws IOException {
    assertTrue("run from sus/: " + DIR.toAbsolutePath(), Files.isDirectory(DIR));
    try (Stream<Path> s = Files.list(DIR)) {
      return s.filter(p -> p.getFileName().toString().endsWith(".kt")).sorted().collect(Collectors.toList());
    }
  }

  /** Every Kotlin source of the app's own code (me.jagajaga.suslik), for a rule that holds outside the circles screens too. */
  static List<Path> allKotlin () throws IOException {
    try (Stream<Path> s = Files.walk(DIR.getParent())) {
      return s.filter(p -> p.getFileName().toString().endsWith(".kt")).sorted().collect(Collectors.toList());
    }
  }

  static String code (String src) {
    // drop comments: // … and /* … */ (KDoc says what screens do, in words, by design)
    return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
  }

  static boolean isProse (String t) {
    String s = t.trim();
    // a CamelCase identifier (a keystore provider's name) is not a word on screen
    return !s.isEmpty() && (s.contains(" ") || s.matches("[A-Z][a-z].*")) && !s.matches("[a-z0-9_./:-]+") && !s.matches("[A-Z][a-z]+([A-Z][a-z]+)+");
  }

  static List<String> ownWords (String path, String src) {
    List<String> out = new ArrayList<>();
    String[] lines = code(src).split("\n", -1);
    Pattern lit = Pattern.compile("\"((?:[^\"\\\\$]|\\\\.)*)\"");
    for (int i = 0; i < lines.length; i++) {
      if (lines[i].contains("Log.")) continue;
      Matcher m = lit.matcher(lines[i]);
      while (m.find()) {
        String t = m.group(1);
        if (isProse(t) && t.matches("(?s).*[A-Za-z].*")) out.add(path + ":" + (i + 1) + " \"" + t + "\"");
      }
    }
    return out;
  }

  static final Pattern OWN_LOOK = Pattern.compile("0x[Ff][Ff][0-9A-Fa-f]{6}|Color\\.(rgb|argb|parseColor)|\\bTextView\\(|\\bPaints\\.|setTextSize\\(|\\bnew Paint\\(|\\bPaint\\(\\)");

  static String read (Path p) throws IOException {
    return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
  }

  /**
   * Cancel on the signing sheet and on the demo's stand-in for the prompt is in his language (the circles words' own),
   * never Telegram X's, which is English only (review of #79); a long sheet never stops at a row's edge.
   */
  @Test public void theSigningSheetsCancelIsInHisLanguage () throws IOException {
    String sheet = code(read(DIR.resolve("SusSignSheet.kt"))), key = code(read(DIR.resolve("SusApproverKey.kt")));
    assertTrue(sheet.contains("fun cancel(c: android.content.Context): String? = SusCirclesStore.word(c, \"cancel\") ?: SusCirclesStore.words.said(\"cancel\")"));
    assertTrue(sheet.contains("cancel(c.context())?.let { b.setCancelStr(it) }"));
    assertTrue(key.contains("arrayOf(title, SusSignSheet.cancel(c.context()) ?: c.context().getString(R.string.Cancel))"));
    assertEquals("Отмена", CircleWords.of("ru").said("cancel"));
    // a long sheet stops between a row's title and its line below: never through a word, never at a row's edge
    assertTrue(sheet.contains("shown.recyclerView?.let { showMore(it) }")
      && sheet.contains("if (list.childCount > 0 && list.height != height) { height = list.height; list.post { nudge(list) } }")
      && sheet.contains("val stop = kids.mapNotNull { stopIn(it) }.filter { it >= edge - moved }.minOrNull()")
      && sheet.contains("if (stop != edge) list.scrollBy(0, stop - edge)")
      && sheet.contains("return row.top + if (gap[1] > gap[0]) (gap[0] + gap[1]) / 2 else minOf(gap[0] + org.thunderdog.challegram.tool.Screen.dp(4f), row.height)"));
    String row = code(read(DIR.resolve("../../../../org/thunderdog/challegram/component/base/SettingView.java"))).replaceAll("\\s+", " ");
    assertTrue("the gap as onDraw draws the title and the line below", row.contains("int titleBottom = (int) pDataTop - Screen.dp(13f) + text.getHeight();")
      && row.contains("float top = (int) pDataTop - Screen.dp(13f) + text.getHeight() + Screen.dp(17f) + suslikProgressSpace(); return new int[] {titleBottom, (int) (top - Screen.dp(12f))};")
      && row.contains("float top = (int) pDataTop - Screen.dp(13f) + text.getHeight() + Screen.dp(17f) + bar; drawText(c, displayItemName, displayItemNameLayout, pLeft, (int) pDataTop - Screen.dp(13f) + text.getHeight() + Screen.dp(15f) + bar, (int) (top - Screen.dp(12f)),"));
  }

  /** A word with {n} has only its plural forms (suslik#301): the set-up's step is counted, never said whole, or it shows nothing. */
  @Test public void theSetUpStepIsCounted () throws IOException {
    String enrol = code(read(DIR.resolve("SusCirclesEnrolController.kt"))), home = code(read(DIR.resolve("SusOwnerHomeController.kt")));
    assertTrue(enrol.contains("counted(\"setup.step\", if (saving()) 2 else 1, \"total\" to \"3\")"));
    assertTrue(home.contains("counted(\"setup.step\", 3, \"total\" to \"3\")"));
    assertFalse((enrol + home).contains("said(\"setup.step\""));
    for (String lang : new String[] {"en", "ru"}) assertNotNull(lang, CircleWords.of(lang).counted("setup.step", 2));
  }

  @Test public void noWordsOfTheirOwn () throws IOException {
    List<String> found = new ArrayList<>();
    for (Path p : screens()) found.addAll(ownWords(p.getFileName().toString(), read(p)));
    assertTrue("a circles screen words something itself (use the answer's words or CircleWords):\n" + String.join("\n", found), found.isEmpty());
  }

  @Test public void noLookOfTheirOwn () throws IOException {
    List<String> found = new ArrayList<>();
    for (Path p : screens()) {
      String[] lines = code(read(p)).split("\n", -1);
      for (int i = 0; i < lines.length; i++) if (OWN_LOOK.matcher(lines[i]).find()) found.add(p.getFileName() + ":" + (i + 1) + " " + lines[i].trim());
    }
    assertTrue("a circles screen styles itself (SusMemoryRows' rows and tiles, SusList's cards, SusChipsView):\n" + String.join("\n", found), found.isEmpty());
  }

  @Test public void theApproverKeyIsNotTheStepUpKey () throws IOException {
    String approver = read(DIR.resolve("SusApproverKey.kt"));
    String stepUp = read(Paths.get("../app/src/main/java/me/jagajaga/suslik/secure/SusPhoneKey.kt"));
    Matcher a = Pattern.compile("ALIAS = \"([^\"]+)\"").matcher(approver), s = Pattern.compile("ALIAS = \"([^\"]+)\"").matcher(stepUp);
    assertTrue(a.find() && s.find());
    assertFalse("the approver key must be its own keystore key", a.group(1).equals(s.group(1)));
    assertTrue("every signature asks for the user (timeout 0)", approver.contains("setUserAuthenticationParameters(0,"));
    assertTrue(approver.contains("setUserAuthenticationRequired(true)"));
  }

  @Test public void aQueuedWriteKeepsItsKey () throws IOException {
    // one place sends what waits (core Outbox, OutboxTest); the app's network passes each write on as it was kept
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    assertTrue("the Idempotency-Key it was kept with", store.contains("call(w.method, w.path, w.body, w.idem) { json, e -> reply.done(json, e) }"));
    for (Path p : screens()) {
      String c = code(read(p));
      assertFalse(p.getFileName() + " keeps a queue of its own", c.contains("Circles.Queue") || c.contains("Outbox(") && !p.endsWith("SusCirclesStore.kt"));
    }
  }

  /** The asker host a gateway names is learned in one place (AskerHosts, AskerHostsTest): the first one stays first. */
  @Test public void theFirstAskerHostLearnedStaysFirst () throws IOException {
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    assertTrue("learned only through AskerHosts", store.contains("val now = AskerHosts.learn(known, host)"));
    assertTrue("read only through it", store.contains("AskerHosts.known(prefs(c).getString(\"host\", null), prefs(c).getString(\"hosts\", null))"));
    assertTrue("the first is the one assertions and links use", store.contains("fun host(c: Context): String? = hosts(c).firstOrNull()"));
    assertTrue("every one gets each narrowing", store.contains("override fun hosts(): List<String> = hosts(app)"));
    assertTrue("only desk-gate's own answer confirms (OutboxTest.onlyDeskGatesOwnAnswerConfirms)", store.contains("if (Outbox.took(code, text)) reply.done(\"{}\", null) else if (code in 200..299) reply.done(null, null)"));
    assertTrue("the demo's host is never kept", store.contains("fun keepHost(c: Context, host: String?) {\n    if (SusDemo.isActive) return"));
    int writes = 0;
    for (Path p : screens()) {
      String c = code(read(p));
      for (int i = c.indexOf("putString(\"host\","); i >= 0; i = c.indexOf("putString(\"host\",", i + 1)) writes++;
    }
    assertEquals("kept in one place", 1, writes);
  }

  @Test public void everyCardIsVerifiedBeforeItIsShown () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    assertTrue("cards come only from AskCard.verify", asks.contains("AskCard.verify("));
    assertFalse("no card is drawn from the answer's JSON directly", asks.contains("optJSONObject(\"card\")"));
    assertTrue("a failed card offers only Deny", asks.contains("if (!c.ok())"));
    String preview = code(read(DIR.resolve("SusAskersController.kt")));
    assertTrue("a preview's card is verified too", preview.contains("AskCard.verify("));
  }

  @Test public void namesComeFromTheVerifiedLog () throws IOException {
    for (Path p : screens()) {
      String c = code(read(p));
      assertFalse(p.getFileName() + " reads a name from an answer (names come from the verified changes records)",
        c.contains("optJSONObject(\"names\")") || c.contains("[\"names\"]"));
    }
  }

  /**
   * Held checks (spec #94): the Send chip is AskCard.sendableInOneTap (never a held card), "Send N ready" takes ready,
   * unheld cards only, every decision's op comes from Circles.decideOp, and only the held screen confirms a held
   * verdict, after marking its reason shown in the rows it draws.
   */
  /**
   * A suspended asker's card (PROTOCOL.md §8.4) says so the way a hold does: its status is the "suspended" ready word
   * (AskCard.workOutReady), and the reason row names it once when no part already does.
   */
  /**
   * A demo state that adds records (suspended) is a new world: a log kept from the one before (its file not yet gone,
   * or a refresh begun before the reset) would not follow, and the whole page would say the log failed.
   */
  @Test public void aDemoResetNeverReadsTheOldWorldsLog () throws IOException {
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    String reset = store.substring(store.indexOf("fun demoReset("));
    assertTrue("the reset marks the kept log stale", reset.substring(0, reset.indexOf("}")).contains("demoFresh = true"));
    assertTrue("a stale kept log is not read", store.contains("val kept = if (demoFresh) null else SusCache.read(LOG_KEY)"));
    String refresh = store.substring(store.indexOf("fun refresh("), store.indexOf("fun demoReset("));
    assertTrue("only the current log is kept, and only then is it fresh again",
      refresh.replaceAll("\\s+", " ").contains("if (l === log) { SusCache.write(LOG_KEY, l.toJson().toString()) demoFresh = false }"));
    assertEquals("an old refresh's failure is not the page's", 2, refresh.split("if \\(l === log\\) logFailure = x.message", -1).length - 1);
  }

  @Test public void aSuspendedAskersCardSaysWhy () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    assertTrue("a chip lifts the suspension the card says answers wait for",
      asks.contains("if (c.readyCode == \"suspended\") w(\"liftSuspension\")?.let { add(SusChipsView.Chip(R.drawable.baseline_undo_24, it) to { liftSuspension(c) }) }")
      && asks.replaceAll("\\s+", " ").contains("save(w(\"liftSuspension\").orEmpty(), Save.change(Circles.suspend(log, c.asker(), false), c.asker()))"));
    String summary = asks.substring(asks.indexOf("private fun summaryRows("), asks.indexOf("private fun cardRows(")).replaceAll("\\s+", " ");
    assertTrue("the answers that fell back are listed only under their own count, a text each",
      summary.contains("if (sum.fellBack.isNotEmpty()) wn(\"summary.fell_back\", sum.fellBackCount)?.let { label -> rows += note(R.id.btn_suslikAsksSummaryLine, label, wide = true) for (x in sum.fellBack) {")
      && summary.indexOf("for (x in sum.fellBack)") > summary.indexOf("wn(\"summary.fell_back\""));
    assertTrue("each answer that went is a text of its own, under the count",
      summary.contains("rows += textBlock(R.id.btn_suslikAsksSummary, null, title, wn(\"summary.line\", sum.sentCount), wide = true) for (x in sum.sent) {")
      && !summary.contains("joinToString"));
    assertTrue("an answer that went shows his-language preview under it when it differs, as a card does",
      summary.contains("val preview = (x[\"preview\"] as? String)?.takeIf { it.isNotBlank() && it != body }?.let { p -> w(\"label.inYourLanguage\")?.let { \"$it: $p\" } ?: p }")
      && summary.contains("me.jagajaga.suslik.core.circles.AskText.foreign(body), preview, wide = true)"));
    // no row of it has an icon: none keeps an empty icon column, every text starts at the card's inset
    java.util.regex.Matcher m = java.util.regex.Pattern.compile("rows \\+= (textBlock|note|row|button)\\(([^\\n]*)").matcher(summary.replace(" rows += ", "\n rows += "));
    int texts = 0;
    while (m.find()) {
      texts++;
      assertTrue("a text of the summary card keeps an empty icon column: " + m.group(), !m.group(1).equals("row") && !m.group(1).equals("button") && m.group(2).contains("wide = true"));
    }
    assertEquals("the title, each answer that went, the count that came back, each that came back", 4, texts);
    assertTrue("the summary is a card of its own, under the questions", asks.replaceAll("\\s+", " ").contains(
      "summary?.let { s -> summaryRows(s).takeIf { it.isNotEmpty() }?.let { add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL)); addCard(it) } }"));
    assertTrue("the status line is the ready word, after when it came", asks.contains("else -> listOfNotNull(came, cw.ready(c, person)).joinToString(\"\\n\").ifEmpty { null }"));
    assertTrue("suspended and no_approval hold the whole card", asks.contains("private val HELD_WHOLE: Set<String> = AskCard.HELD_WHOLE")
      && AskCard.HELD_WHOLE.equals(java.util.Set.of("suspended", "no_approval")));
    String rows = asks.replaceAll("\\s+", " ");
    assertTrue("the reason row says why once, unless a part or the status line already does",
      rows.contains("if (drafted && c.readyCode in HELD_WHOLE && c.parts().none { it[\"status\"] != \"draft\" && it[\"reason\"] == c.readyCode }) { val why = cw.reason(c.readyCode, person) if (why !in status.orEmpty().split(\"\\n\")) rows += note(R.id.btn_suslikAsksPart, why) }"));
    String words = new String(Files.readAllBytes(java.nio.file.Paths.get("src/main/resources/circles/words.json")), java.nio.charset.StandardCharsets.UTF_8);
    for (String k : new String[] {"\"ready.suspended\"", "\"reason.suspended\"", "\"ready.no_approval\"", "\"reason.no_approval\""})
      assertEquals(k + " in en and ru", 2, words.split(k, -1).length - 1);
  }

  /**
   * The Questions tab is the cards (design 07): no digest block on it, so no counts, no "Send N ready" and none of the
   * digest's calendar questions ("Is this your calendar?", "Calendar changes since you last looked"); only today's
   * automatic answers, from its sealed summary. The badge still counts by desk-core's table (CardRulesTest).
   */
  @Test public void theQuestionsTabIsTheCards () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    String tab = asks.substring(asks.indexOf("class SusAsksController("), asks.indexOf("class SusAsksBatchController("));
    for (String gone : new String[] {"btn_suslikAsksDigest", "btn_suslikAsksSendReady", "digestLines(", "optJSONArray(\"lines\")", "sendReady", "ready.none"})
      assertFalse("the Questions tab has the digest's " + gone, tab.contains(gone));
    String flat = tab.replaceAll("\\s+", " ");
    // the intro only while every word of it is true: core's rule (CardSendTest.theIntroIsSaidOnlyWhileEveryWordIsTrue)
    assertTrue("one line on top only while it is true",
      flat.contains("if (phones.none { it.second } && toPlace.isEmpty() && AskCard.showsIntro(shown, SusCirclesStore.log(context()), summary?.sentCount ?: 0, now())) text(said(\"asks.intro\"))"));
    assertEquals("the intro is core's to decide", 1, tab.split("asks\\.intro", -1).length - 1);
    for (String lang : new String[] {"en", "ru"}) assertNotNull(lang, CircleWords.of(lang).said("asks.intro"));
    // the digest's questions he can answer nowhere else (review of #65): only core's kinds for the tab, each its own card
    assertTrue("every kind is opened (Settings learns calendar names)", flat.contains("opened = Digest.openAll(SusCirclesStore.log(context()), d.optJSONArray(\"questions\"), SusCirclesStore.auditSeeds(context()), SusCirclesStore.digestMemory(context()))"));
    assertTrue("the tab asks only Digest.ON_THE_TAB", flat.contains("for (q in Digest.onTheTab(o)) {") && !flat.contains("for (q in o.questions)") && !flat.contains("opened?.questions"));
    assertTrue("one that did not check out is said", flat.contains("if (o.failed > 0) w(\"digest.unverified\")"));
    assertTrue("its chip is worded by what it signs", flat.contains("Signing.answerLabel(a) { key -> w(key) }") && flat.contains("answerQuestion(q, a, it)"));
    assertTrue("digest questions sit between the cards and the summary",
      flat.indexOf("for (c in declined) {") < flat.indexOf("digestQuestions()") && flat.indexOf("digestQuestions()") < flat.indexOf("summary?.let { s -> summaryRows(s)"));
  }

  /**
   * A card as design 07 has it: the head says when the question came ("12 min ago"), never the template's "Write the
   * answer yourself" while Suslik wrote or is writing an answer; the asker by first name; a found trip in the app's
   * short days with who is told and "Not right?" as a link; and the Questions tab only ever in the hub.
   */
  @Test public void aCardReadsAsDesign07 () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    String flat = asks.replaceAll("\\s+", " ");
    assertTrue("a written answer's head leaves out ready and needs_answer",
      flat.contains("val written = c.showsSuggestion(now()) || suggestion?.state == \"drafting\"")
      && flat.contains("written -> listOfNotNull(came, cw.ready(c, person).takeUnless { DigestGroups.group(c.readyCode) in WRITTEN_SAYS_NOTHING }).joinToString(\"\\n\").ifEmpty { null }")
      && flat.contains("private val WRITTEN_SAYS_NOTHING = setOf(\"ready\", \"needs_answer\")"));
    assertEquals("ready.no_draft is needs_answer's", "needs_answer", DigestGroups.group("no_draft"));
    assertTrue("when it came, ago", flat.contains("val came = (c.card[\"received_at\"] as? Long)?.let { ago(it) }") && !asks.contains("When.`when`("));
    assertTrue("the declined card and Confirm speak of the first name", flat.contains("val first = firstName(person)")
      && flat.contains("(line(d, \"tell_no\", \"person\" to first) ?: w(\"tellNo\", \"person\" to first))")
      && flat.contains("said(\"confirm.button\", \"person\" to firstName(person))"));
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    assertTrue("a found trip's days are the app's short ones", base.contains("val days = cw.span(t.optString(\"from\"), t.optString(\"to\"), SusCirclesStore.today()) ?: return null"));
    assertTrue("who is told, and Not right? as a link", flat.contains("val told = if (t.optString(\"state\") == \"held\") line(t, \"line\") else said(\"found.told\", \"place\" to place)")
      && flat.contains("SusChipsView.Chip(0, it, link = true) to { notRight(t) }), wide = true))"));
    assertTrue("where a trip was found only as its row says", flat.contains("val from = foundTripSource(t)?.let { said(\"found.from.$it\") }")
      && !asks.contains("found.from.calendar") && base.contains("Circles.foundTripSource(t.optJSONArray(\"sources\")"));
    assertTrue("Not right?'s sheet names the city the card did",
      base.contains("save(said(\"found.notRight\").orEmpty(), s, beside = Signing.Beside().foundTrip(t.optString(\"id\"), t.optString(\"city\").takeIf { !t.isNull(\"city\") }))"));
    assertTrue("the found trip has no icon column", flat.contains("textBlock(R.id.btn_suslikAsksFound, said(\"found.title\"), text, told, payload = t, wide = true)"));
    assertTrue("a declined card's question was asked", flat.contains("c.translations().firstOrNull()?.get(\"text\") as? String, c, asked = true)"));
    assertTrue("the draft's label joins its sources with desk-core's own and",
      base.replaceAll("\\s+", " ").contains("val joined = from.reduceRight { a, b -> said(\"suggestion.from.and\", \"a\" to a, \"b\" to b) ?: a } return said(\"suggestion.from\", \"from\" to joined)"));
    String chips = code(read(DIR.resolve("../ui/SusChipsView.kt")));
    assertTrue("a link is drawn with no pill but its press", chips.replaceAll("\\s+", " ").contains("if (chip.link) { if (i == pressed) c.drawRoundRect(r, radius, radius, Paints.fillingPaint(fill))"));
    // the tab is never a page of its own: only the hub makes it
    for (Path p : allKotlin()) if (!p.endsWith("SusCirclesHubController.kt") && !p.endsWith("SusAsksController.kt"))
      assertFalse(p.getFileName() + " opens the Questions tab on its own, not in the hub", code(read(p)).contains("SusAsksController("));
    for (String lang : new String[] {"en", "ru"}) {
      CircleWords w = CircleWords.of(lang);
      for (String k : new String[] {"ago.now", "suggestion.from.free_busy"}) assertNotNull(lang + " " + k, w.said(k));
      assertNotNull(lang + " found.told", w.said("found.told", "place", "x"));
      assertNotNull(lang + " suggestion.from.and", w.said("suggestion.from.and", "a", "x", "b", "y"));
    }
  }

  /**
   * What a card shows is what its Send signs (review of #65: a no_approval card showed Suslik's draft and Send signed
   * the template, with no sheet). Every Send comes from AskCard.cardSend (CardSendTest pins what it signs): what Suslik
   * wrote as his own words, the template only where the card shows the template; Tell them no, read on its sheet; Edit
   * starts with what the card shows, under who will see it; and a card desk-core says goes automatically says when (it
   * is the same draft).
   */
  @Test public void whatACardShowsIsWhatItsSendSigns () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    String flat = asks.replaceAll("\\s+", " ");
    String tab = flat.substring(flat.indexOf("class SusAsksController("), flat.indexOf("class SusAsksBatchController("));
    assertTrue("the chip is cardSend's", tab.contains(
      "if (c.cardSend(now()) != null) send?.let { add(SusChipsView.Chip(R.drawable.baseline_send_24, it, off = off, primary = true) to { sendOne(c) }) }"));
    assertFalse("no Send of its own reckoning", tab.contains("sendableInOneTap("));
    assertTrue("Send signs cardSend's, whatever its kind", tab.contains("private fun sendOne(c: AskCard) { val send = c.cardSend(now()) ?: return"));
    assertTrue("what Suslik wrote goes as the very text, at once", tab.contains(
      "if (send.kind == \"owner\") sendOwn(c, send, SusCirclesStore.Read.ON_PAGE) { json -> decided(json, c, send) }"));
    assertTrue("the template too", tab.contains(
      "else signed(w(\"send\") ?: \"\", \"POST\", Circles.DECISIONS, c.ask(), read = SusCirclesStore.Read.ON_PAGE, done = { json -> decided(json, c, send) }) { it.decision(c, send) }"));
    assertTrue("the draft is shown only as cardSend reckons it", tab.contains("if (c.showsSuggestion(now())) return suggestionRows(c, c)"));
    assertTrue("Tell them no is read on its sheet, the card's own refusal", tab.contains("to { sendOther(c, label, no) }")
      && tab.contains("private fun sendOther(c: AskCard, title: String, send: AskCard.Send) = signed(title, \"POST\", Circles.DECISIONS, c.ask(), read = SusCirclesStore.Read.SHEET,")
      && tab.contains("val no = c.refusal()"));
    String edit = flat.substring(flat.indexOf("class SusAskEditController("));
    assertTrue("Edit starts with what the card shows", edit.contains("?: if (addSentence) \"\" else card.editStart(System.currentTimeMillis())"));
    assertTrue("under who will see it, never Write my own", edit.contains("field.setString(w(\"askerWillSee\", \"person\" to firstName(person)).orEmpty()) addCard(listOf(field))")
      && !edit.contains("writeOwn"));
    // automatic answers are Suslik's draft (the owner's decision, 2026-12-19): the card's one text, and when desk-core says
    // it goes by itself, a plain line with its release time on the phone's clock; never the template, never red
    assertTrue("a card that goes automatically says when, plainly, never once he answered (AskCard.autoLineAt)", tab.contains(
      "c.autoLineAt(answered || queued)?.let { at -> said(\"auto.goes\", \"time\" to clock(at))?.let { rows += note(R.id.btn_suslikAsksPart, it) } }")
      && !tab.contains("c.autoReleaseAt()?.let")
      && tab.contains("private fun clock(ms: Long): String = me.jagajaga.suslik.core.When.time(ms / 1000L)"));
    assertFalse("no template line", tab.contains("card.autoAt") || tab.contains("autoAt(c)"));
    String askCard = code(read(Paths.get("src/main/java/me/jagajaga/suslik/core/circles/AskCard.java")));
    assertTrue(askCard.contains("public boolean mayGoAutomatically ("));
    for (String lang : new String[] {"en", "ru"}) assertNotNull(lang, CircleWords.of(lang).said("auto.goes", "time", "x"));
  }

  /** desk-core sends only the id of an earlier question that is over: no row with an icon and no words. */
  @Test public void anEarlierQuestionWithoutItsTextHasNoRow () throws IOException {
    assertTrue(code(read(DIR.resolve("SusAsksController.kt"))).contains("if (q.isNotBlank()) rows += textBlock(R.id.btn_suslikAsksPrevious,"));
  }

  /**
   * Nothing he sends waits on a check (draft-check is gone: the owner's decision, 2026-12-21): Send of what Suslik
   * wrote, Edit and Add a sentence sign the decision and post it at once, as the polite no, the parts and a batch do.
   * There is no check request, no polling and no held screen; S8 (an unconfirmed phone gets only Confirm and Decline)
   * stays.
   */
  @Test public void sendWaitsOnNoCheck () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    assertTrue("the Send chip asks the card", asks.contains("if (c.cardSend(now()) != null)") && !asks.contains("sendableInOneTap("));
    String batch = asks.substring(asks.indexOf("class SusAsksBatchController"), asks.indexOf("class SusAskEditController"));
    assertTrue("a batch is the cards that go together", batch.contains("batch.filter { it.goesTogether(System.currentTimeMillis()) }"));
    for (Path p : screens()) {
      String c = code(read(p));
      assertFalse(p.getFileName() + " names a decision op itself (Circles.decideOp picks it)", c.contains("\"asks.decide"));
    }
    for (Path p : allKotlin()) {
      String c = code(read(p));
      for (String gone : new String[] {"/check\"", "\"draft.check\"", "checkOwn(", "pollCheck(", "afterCheck(", "SusAskHeldController", "confirmHeld", "checkFailed"})
        assertFalse(p.getFileName() + " still has " + gone, c.contains(gone));
    }
    String askCard = code(read(Paths.get("src/main/java/me/jagajaga/suslik/core/circles/AskCard.java")));
    for (String gone : new String[] {"verdict", "class Held", "checkSha", "\"check\"", "\"second\""})
      assertFalse("AskCard still has " + gone, askCard.contains(gone));
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    String own = base.substring(base.indexOf("protected fun sendOwn("), base.indexOf("protected fun signedChange("));
    assertTrue("his own words are one signed decision, posted at once", own.contains("signed(w(\"send\") ?: \"\", \"POST\", Circles.DECISIONS, card.ask(), read = read, stopped = idle,")
      && own.contains("{ it.decision(card, send) }") && !own.contains("needsServer"));
    String edit = asks.substring(asks.indexOf("class SusAskEditController"));
    String click = edit.substring(edit.indexOf("override fun onClick("), edit.indexOf("override fun load()"));
    assertTrue("Edit reads the card once more, then signs", click.indexOf("cardNow { same ->") >= 0
      && click.indexOf("if (!same || card.awaitsConfirm()) return@cardNow") > click.indexOf("cardNow { same ->")
      && click.indexOf("sendOwn(card, s, if (addSentence) SusCirclesStore.Read.SHEET else SusCirclesStore.Read.FITS) { navigateBack() }")
        > click.indexOf("if (!same || card.awaitsConfirm()) return@cardNow"));
    assertTrue("no Send for a phone not confirmed (S8)", click.contains("if (v.id != R.id.btn_suslikAskEditSend || sending || card.awaitsConfirm()) return"));
  }

  // feature: asks.list
  @Test public void thePreviewIsLabelledInHisLanguageNotATranslation () throws Exception {
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    String rows = base.substring(base.indexOf("fun answerRows("), base.indexOf("class Toggle"));
    assertTrue("what the asker sees is labelled so", rows.contains("w(\"askerWillSee\""));
    assertTrue("the preview is the answer in his language", rows.contains("w(\"label.inYourLanguage\")"));
    assertFalse("the preview is no translation", rows.contains("achineTranslation") || rows.contains("card.translation"));
    String foreign = base.substring(base.indexOf("fun foreign("));
    assertTrue("a question's translation is labelled as one", foreign.substring(0, foreign.indexOf("\n  }")).contains("w(\"label.machineTranslation\")"));
    for (Path p : screens()) assertFalse(p.getFileName() + " labels with card.translation", code(read(p)).contains("\"card.translation\""));
    for (String lang : new String[] {"en", "ru"}) for (String k : new String[] {"label.inYourLanguage", "label.machineTranslation"})
      assertTrue(lang + " desk-core words " + k, DemoCircles.coreWords().getJSONObject(lang).has(k));
  }

  // the demo answers every word a screen asks for: a key it lacks leaves that control out of the captures unseen
  @Test public void theDemoWordsEveryControl () throws Exception {
    org.json.JSONObject words = DemoCircles.words();
    Pattern key = Pattern.compile("(?<![.\\w])w\\(\"([a-z][A-Za-z0-9.]*)\"");
    List<String> missing = new ArrayList<>();
    for (Path p : screens()) {
      Matcher m = key.matcher(code(read(p)));
      // a key ending in "." is a prefix the screen completes from a state ("line.invite." + state): each state is checked below
      while (m.find()) if (!m.group(1).endsWith(".") && !words.has(m.group(1)) && !missing.contains(m.group(1))) missing.add(m.group(1));
    }
    for (String st : new String[] {"not_opened", "used", "awaiting_confirmation", "expired", "revoked"}) if (!words.has("line.invite." + st)) missing.add("line.invite." + st);
    // a counted word (wn) is read by its plural forms only
    Pattern counted = Pattern.compile("(?<![.\\w])wn\\(\"([a-z][A-Za-z0-9.]*)\"");
    for (Path p : screens()) {
      Matcher m = counted.matcher(code(read(p)));
      while (m.find()) for (String f : new String[] {"one", "other"}) if (!words.has(m.group(1) + "#" + f)) missing.add(m.group(1) + "#" + f);
    }
    // agreed, and kept here until desk-core sends it (PendingWordsTest): the screen falls back to that copy
    for (Path p : screens()) for (String k : new ArrayList<>(missing)) if (code(read(p)).contains("w(\"" + k + "\") ?: cw.get(\"" + k + "\")") && CircleWords.of("en").has(k)) missing.remove(k);
    assertTrue("the demo's words lack " + missing, missing.isEmpty());
  }

  // a count is put into a word only by Plural (its form, then {n}): no screen or engine code fills {n} itself
  @Test public void countsAreFilledOnlyByPlural () throws Exception {
    List<Path> files = new ArrayList<>(screens());
    try (Stream<Path> s = Files.list(java.nio.file.Paths.get("src/main/java/me/jagajaga/suslik/core/circles"))) {
      s.filter(p -> !p.getFileName().toString().equals("Plural.java")).forEach(files::add);
    }
    List<String> fills = new ArrayList<>();
    for (Path p : files) if (read(p).contains("\"{n}\"")) fills.add(p.getFileName().toString());
    assertEquals("{n} filled outside Plural", List.of(), fills);
  }

  // every app-local word a screen reads is in the vendored words.json
  @Test public void everyLocalWordIsVendored () throws Exception {
    java.util.Map<String, Object> langs = Dcbor.map(CircleWords.all().get("langs"), "langs");
    Pattern key = Pattern.compile("\\bcw\\.get\\(\"([a-z][A-Za-z0-9._]*)\"");
    List<String> missing = new ArrayList<>();
    for (Path p : screens()) {
      Matcher m = key.matcher(code(read(p)));
      while (m.find()) {
        String k = m.group(1);
        for (String lang : langs.keySet())
          if (!Dcbor.map(langs.get(lang), lang).containsKey(k) && !missing.contains(lang + ":" + k)) missing.add(lang + ":" + k);
      }
    }
    for (String lang : langs.keySet()) missing.removeIf(m -> m.startsWith(lang + ":") && CircleWords.of(lang).has(m.substring(lang.length() + 1)));
    assertTrue("neither words.json nor pending_words.json has " + missing, missing.isEmpty());
  }

  /**
   * The words the app has that the vendored file lacks, one line each with what to do: a word served in any language
   * ([served]: language → keys) or read by a screen ([screenKeys]) that the file ([vendored]: language → words) lacks,
   * and a [pending] fallback the file already has.
   */
  static List<String> findUnvendoredWords (java.util.Map<String, java.util.Map<String, Object>> vendored, java.util.Map<String, java.util.Set<String>> served,
                                           java.util.Set<String> screenKeys, java.util.Set<String> pending) {
    java.util.Set<String> left = new java.util.TreeSet<>();
    for (java.util.Map.Entry<String, java.util.Map<String, Object>> lang : vendored.entrySet()) {
      for (String k : served.getOrDefault(lang.getKey(), java.util.Collections.emptySet())) if (!lang.getValue().containsKey(k)) left.add(k);
      for (String k : screenKeys) if (!lang.getValue().containsKey(k)) left.add(k);
    }
    List<String> lines = new ArrayList<>();
    for (String k : left) lines.add(k + " is not in the vendored words.json yet: re-vendor once fd-core adds it, then delete the app's own copy");
    for (String k : new java.util.TreeSet<>(pending)) if (!left.contains(k)) lines.add(k + " is in the vendored words.json now: delete the app's own copy");
    return lines;
  }

  /** Fails with every line [findUnvendoredWords] found. */
  static void requireVendored (List<String> found) {
    assertTrue(String.join("\n", found), found.isEmpty());
  }

  // the local fallbacks are a bridge, not a place for words: the build is red while the app has any word the vendored
  // file lacks, however it got there (a fallback list or anything else)
  @Test public void noLocalFallbackWordsAreLeft () throws Exception {
    java.util.Map<String, Object> langs = Dcbor.map(CircleWords.all().get("langs"), "langs");
    java.util.Map<String, java.util.Map<String, Object>> vendored = new java.util.LinkedHashMap<>();
    java.util.Map<String, java.util.Set<String>> served = new java.util.LinkedHashMap<>();
    java.util.Map<String, Object> pending = Dcbor.map(CircleWords.pending().get("langs"), "langs");   // agreed, and gone once vendored (PendingWordsTest)
    for (String lang : langs.keySet()) {
      java.util.Map<String, Object> known = new java.util.HashMap<>(Dcbor.map(langs.get(lang), lang));
      known.putAll(Dcbor.map(pending.get(lang), lang));
      vendored.put(lang, known);
      served.put(lang, CircleWords.of(lang).keys());
    }
    java.util.Set<String> screenKeys = new java.util.TreeSet<>();
    Pattern key = Pattern.compile("\\bcw\\.get\\(\"([a-z][A-Za-z0-9._]*)\"");
    for (Path p : screens()) {
      Matcher m = key.matcher(code(read(p)));
      while (m.find()) screenKeys.add(m.group(1));
    }
    requireVendored(findUnvendoredWords(vendored, served, screenKeys, java.util.Collections.emptySet()));
  }

  // the guard above, on fixtures: it fails naming a missing word, asks to drop a vendored fallback, passes a clean set
  @Test public void theUnvendoredWordsGuardSeesWhatItBans () {
    java.util.Map<String, java.util.Map<String, Object>> file = new java.util.LinkedHashMap<>();
    file.put("en", new java.util.HashMap<>(java.util.Map.of("a.one", "One", "a.two", "Two")));
    file.put("ru", new java.util.HashMap<>(java.util.Map.of("a.one", "Один", "a.two", "Два")));
    java.util.Map<String, java.util.Set<String>> clean = java.util.Map.of("en", java.util.Set.of("a.one", "a.two"), "ru", java.util.Set.of("a.one", "a.two"));
    // (1) a word the file lacks, bridged by a fallback: fails, naming that key
    java.util.Map<String, java.util.Set<String>> bridged = java.util.Map.of("en", java.util.Set.of("a.one", "a.two", "b.new"), "ru", java.util.Set.of("a.one", "a.two", "b.new"));
    List<String> missing = findUnvendoredWords(file, bridged, java.util.Set.of("a.one", "b.new"), java.util.Set.of("b.new"));
    assertEquals(List.of("b.new is not in the vendored words.json yet: re-vendor once fd-core adds it, then delete the app's own copy"), missing);
    try {
      requireVendored(missing);
      throw new IllegalStateException("a missing word passed");
    } catch (AssertionError e) {
      assertTrue(e.getMessage(), e.getMessage().contains("b.new is not in the vendored words.json yet"));
    }
    // a word served (a fallback no screen reads yet) that the file lacks: fails too
    assertEquals(List.of("b.new is not in the vendored words.json yet: re-vendor once fd-core adds it, then delete the app's own copy"),
      findUnvendoredWords(file, bridged, java.util.Set.of("a.one"), java.util.Set.of()));
    // a screen reading a word the file lacks, with no fallback at all: fails too
    assertEquals(1, findUnvendoredWords(file, clean, java.util.Set.of("c.read"), java.util.Set.of()).size());
    // (2) a fallback the file already has: delete the app's own copy
    List<String> stale = findUnvendoredWords(file, clean, java.util.Set.of("a.one"), java.util.Set.of("a.two"));
    assertEquals(List.of("a.two is in the vendored words.json now: delete the app's own copy"), stale);
    try {
      requireVendored(stale);
      throw new IllegalStateException("a stale fallback passed");
    } catch (AssertionError e) {
      assertTrue(e.getMessage(), e.getMessage().contains("delete the app's own copy"));
    }
    // (3) clean: nothing
    assertEquals(List.of(), findUnvendoredWords(file, clean, java.util.Set.of("a.one", "a.two"), java.util.Set.of()));
    requireVendored(List.of());
  }

  // desk-core's words (the demo's answers) are jagajaga/suslik frontdesk/core_words.json at feat/circles-audit-key-rotation
  // with suslik#291's word changes (Questions, Pause all answers, Суслик), experimental's `urgent` (532528bc) and the
  // words suslik#298 added or changed for the circle editor (experimental 20451e40) and suslik#300's line.device.pending
  // (experimental 1526fff7), each as experimental has it, then the phone-confirm words (confirm.title, confirm.line.none,
  // confirm.button, sendNumber) and line.device.nonce_sent as experimental 1526fff7 has them, every word suslik#301 added
  // or changed (the apps' pending words, members.takeOut, the counted ago.* and setup.step; experimental 54ab7dc1), and
  // without the sheet words #249 dropped (presets, whatTheyCanAsk, whereFrom, tripLeadDays, quotesAuto: the last four
  // are the app's own now): re-vendor it with its sha256 here when fd-core changes them (with plural_vectors.json, PluralTest)
  static final String CORE_WORDS_SHA256 = "41f4e9569ffb4ac99cf67a3fdac82aeaf344194e8116950040f2fa6ff97ad820";

  // desk-core's language packs (the demo renders answers, previews, days and its own trip question with them) are
  // jagajaga/suslik frontdesk/lang/<lang>.json at fix/circles-core-decide-lock, byte for byte
  static final java.util.Map<String, String> LANG_PACK_SHA256 = java.util.Map.of(
    "en", "e7ac111a7174f4e49aad058d12a4e1b45ad5e428bf0f50de7a8c73f8ec4caef7",
    "ru", "5f4ba12ca0e1468224a6f4f0183e8b00c6f83a7bd209cf6838a1ce429e5163e6");

  @Test public void theLanguagePacksAreVendoredAsTheyAre () throws Exception {
    java.util.Set<String> found = new java.util.TreeSet<>();
    try (java.util.stream.Stream<java.nio.file.Path> s = Files.list(java.nio.file.Paths.get("src/main/resources/circles/lang"))) {
      s.forEach(f -> found.add(f.getFileName().toString().replace(".json", "")));
    }
    assertEquals("a pack for each language of core_words", new java.util.TreeSet<>(LANG_PACK_SHA256.keySet()), found);
    for (java.util.Map.Entry<String, String> e : LANG_PACK_SHA256.entrySet()) {
      assertEquals(e.getKey(), e.getValue(), Proto.hx(Files.readAllBytes(java.nio.file.Paths.get("src/main/resources/circles/lang/" + e.getKey() + ".json"))));
      assertTrue(e.getKey(), DemoCircles.coreWords().has(e.getKey()));
    }
  }

  // the words fd-core added in 89a42951 are asked for by key, with no fallback of the app's own
  @Test public void theCopiedClockAndApproverWordsAreTheServers () throws Exception {
    for (String lang : new String[] {"en", "ru"}) {
      org.json.JSONObject core = DemoCircles.coreWords().getJSONObject(lang);
      for (String k : new String[] {"asker.reinvite", "line.approver.provisional", "line.approver.suspended"}) assertTrue(lang + " " + k, core.has(k));
      for (String k : new String[] {"clock.ahead", "clock.behind"}) assertTrue(lang + " " + k, CircleWords.of(lang).get(k, "minutes", "3").contains("3"));
    }
    assertTrue(code(read(DIR.resolve("SusAskersController.kt"))).contains("w(\"asker.reinvite\")?.let { label -> options += DeviceAction("));
    String ap = code(read(DIR.resolve("SusApproversController.kt")));
    assertTrue(ap.contains("\"provisional\" -> \"line.approver.provisional\"") && ap.contains("\"suspended\" -> \"line.approver.suspended\"")
      && ap.contains("return if (st.until > 0) w(word, \"date\" to When.day(st.until / 1000)) else w(word)"));
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    assertTrue(base.contains("cw.get(\"clock.ahead\").orEmpty(), cw.get(\"clock.behind\").orEmpty()"));
    for (String f : new String[] {"SusAskersController.kt", "SusApproversController.kt", "SusCirclesBase.kt", "SusCirclesStore.kt"}) assertTrue(f, !read(DIR.resolve(f)).contains("PLACEHOLDER_"));
  }

  // a suspended device (a recovery is removing it) is refused anything but stop.all, asker.revoke and asker.suspend
  // before it signs, and offers no approve action
  @Test public void aSuspendedDeviceApprovesNothing () throws IOException {
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    String signed = store.substring(store.indexOf("fun signed("));
    int check = signed.indexOf("if (suspended(ctx) && !Circles.suspendedMaySign(a.op, a.leaves)) return refused(null)");
    assertTrue("refused before signing", check >= 0 && check < signed.indexOf("signAndSend(") && check < signed.indexOf("approve(c,"));
    assertTrue("kept from every approvers answer", store.contains("keepApprovers(c, JSONObject(it))") && code(read(DIR.resolve("SusApproversController.kt"))).contains("SusCirclesStore.keepApprovers(context(), a)"));
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    assertTrue("no card actions", asks.contains("if (mayApprove() && !queued && c.open()) actions(c)"));
    assertTrue("no Not right?", asks.contains("if (mayApprove()) said(\"found.notRight\")"));
    String ap = code(read(DIR.resolve("SusApproversController.kt")));
    int hide = ap.indexOf("if (!mayApprove()) return@buildList");
    assertTrue("no add, remove or recovery", hide >= 0 && hide < ap.indexOf("w(\"addDevice\")?.let { button(") && ap.contains("it.kind == \"hardware\" && mayApprove()"));
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    assertTrue("the clock refusal says how far off", base.contains("e.code == \"clock\" && e.serverTime > 0 -> UI.showToast(Circles.clockLine(e.serverTime, System.currentTimeMillis(),"));
  }

  // a removed phone offers nothing to approve, signs and keeps nothing, and says it was removed in his language
  @Test public void aRemovedDeviceApprovesNothing () throws IOException {
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    assertTrue(base.contains("fun mayApprove(): Boolean = !SusCirclesStore.suspended(context()) && !SusCirclesStore.removed(context())"));
    assertTrue("by its own log", store.contains("fun removed(c: Context): Boolean = deviceState(c) == CircleLog.DeviceState.REVOKED"));
    String signed = store.substring(store.indexOf("fun signed("), store.indexOf("private fun prepare("));
    int gate = signed.indexOf("if (removed(ctx)) return refused(null)");
    assertTrue("before anything is signed, sent or kept", gate >= 0 && gate < signed.indexOf("SusNet.online()") && gate < signed.indexOf("signAndSend(") && gate < signed.indexOf("approve(c,") && gate < signed.indexOf("box.add("));
    String again = store.substring(store.indexOf("fun resignQueued("), store.indexOf("fun sendAtOnce("));
    int dropped = again.indexOf("if (removed(ctx)) return@refresh box.drop(w, GatewayError(403, \"\", \"not_approver\"))");
    assertTrue("nor signed again", dropped >= 0 && dropped < again.indexOf("approve(c,"));
    assertTrue("no Decline on a card that failed", asks.contains("if (mayApprove()) decline()?.let { d -> rows +="));
    assertTrue("no Take back", asks.contains("if (mayApprove() && decided != null && Circles.undoable(decided)) (said(\"takeBack\") ?: w(\"undo\"))"));
    String dismiss = asks.substring(asks.indexOf("private fun decline(c: AskCard)"));
    int denies = dismiss.indexOf("if (!mayApprove()) return refusedWrite(null)");
    assertTrue("Deny has no signature to refuse it by", denies >= 0 && denies < dismiss.indexOf("?.add(w)"));
    String refused = base.substring(base.indexOf("fun refusedWrite("), base.indexOf("fun signed("));
    int says = refused.indexOf("Circles.notApprover(e) -> UI.showToast(SusCirclesStore.notApproverLine(context(), e), Toast.LENGTH_LONG)");
    assertTrue("his words, not the server's line", says >= 0 && says < refused.indexOf("PlainReason.of("));
    assertTrue(store.contains("else -> words.get(\"banner.revoked\")"));
    for (String way : new String[] {"unattended = object : Listener", "fun signContours("}) {
      String part = store.substring(store.indexOf(way));
      int own = part.indexOf("notApproverLine("), server = part.indexOf("PlainReason.of(");
      assertTrue(way, own >= 0 && own < server);
    }
  }

  // a removed device is still signed in: he is asked about it at once, and can tell the sign-ins apart
  @Test public void aRemovedDeviceIsOfferedToBeSignedOut () throws IOException {
    String ap = code(read(DIR.resolve("SusApproversController.kt")));
    String remove = ap.substring(ap.indexOf("private fun removeDevice("), ap.indexOf("private fun offerSignOut("));
    int here = remove.indexOf("val here = ap.key == SusApproverKey.keyId()");
    assertTrue("which device, before its key is gone", here >= 0 && here < remove.indexOf("approverChange("));
    assertTrue("once the removal is done", remove.contains("ap.key, done = { load(); offerSignOut(here) }, seen = seen) {"));
    String offer = ap.substring(ap.indexOf("private fun offerSignOut("), ap.indexOf("private fun keepDevice("));
    int own = offer.indexOf("if (here) {"), out = offer.indexOf("{ if (!SusDemo.isActive) tdlib.signOut() }"), list = offer.indexOf("SusCirclesStore.send(tdlib, \"GET\", \"/api/v1/devices\"");
    assertTrue("this phone signs out here, after he says so", own >= 0 && own < out && out < list
      && offer.contains("confirm(said(\"device.signOutHere\") ?: return, said(\"asker.sign_out\") ?: return, R.drawable.baseline_logout_24) { if (!SusDemo.isActive) tdlib.signOut() }\n      return\n"));
    assertTrue("nothing to ask when no other device is signed in", offer.contains("if (isDestroyed || !SignIns.others(json)) return@send"));
    assertTrue(offer.contains("showOptions(said(\"device.signOutRemoved\")") && offer.contains("if (id == R.id.btn_suslikDevices) navigateTo(SusDevicesController(context(), tdlib))"));
    assertTrue("Cancel in his language too", offer.contains("said(\"cancel\") ?: return@send"));
    for (String lang : new String[] {"en", "ru"}) for (String key : new String[] {"device.signOutHere", "device.signOutRemoved", "device.signOutChoose", "device.signOutHide", "asker.sign_out", "cancel"})
      assertFalse(lang + " " + key, CircleWords.of(lang).said(key) == null);
    String rows = code(read(DIR.resolve("../settings/SusAccountPages.kt")));
    assertTrue("every row says all that is known of its device", rows.contains("SignIns.name(d, str(SusStrings.UNNAMED_DEVICE))")
      && rows.contains("SignIns.line(d, str(SusStrings.THIS_DEVICE), str(SusStrings.ADDED), str(SusStrings.LAST_SEEN), When.nowSeconds(), When.local())"));
    assertTrue("its question and Cancel", rows.contains("confirm(str(SusStrings.SIGN_OUT_DEVICE), str(SusStrings.SIGN_OUT_OTHER), R.drawable.baseline_logout_24)")
      && code(read(DIR.resolve("../settings/SusList.kt"))).contains("arrayOf(action, str(SusStrings.CANCEL))"));
    // and on a Russian phone all of it reads in Russian
    String strings = read(DIR.resolve("../ui/SusStrings.java"));
    assertTrue(strings.contains("if (\"ru\".equals(java.util.Locale.getDefault().getLanguage())) {\n      String ru = RU.get(id);\n      if (ru != null) return ru;\n    }\n    return STRINGS[id];"));
    for (String id : new String[] {"DEVICES_SHORT", "THIS_DEVICE", "ADDED", "LAST_SEEN", "UNNAMED_DEVICE", "SIGN_OUT_DEVICE", "SIGN_OUT_OTHER", "CANCEL"})
      assertTrue(id, Pattern.compile("\n    RU\\.put\\(" + id + ", \"[А-Яа-яЁё][^\"]*\"\\);").matcher(strings).find());
  }

  // the device his recovery code removed is the lost one: asked about once the removal is in force, until he answers
  @Test public void aLostDeviceIsOfferedToBeSignedOut () throws IOException {
    String store = code(read(DIR.resolve("SusCirclesStore.kt"))), page = code(read(DIR.resolve("SusCirclesController.kt")));
    assertTrue("by the verified log", store.contains("return log(c)?.state()?.let { Chains.removedByRecovery(it, System.currentTimeMillis()) }.orEmpty().filter { it !in asked }"));
    assertTrue("none is asked about twice", store.contains("putString(\"sign_out_asked\", (asked + keys).filter { it.isNotEmpty() }.distinct().joinToString(\" \"))"));
    String offer = page.substring(page.indexOf("private fun MutableList<ListItem>.lostDevices("), page.indexOf("override fun onClick("));
    assertTrue("from a device that approves, when another is signed in", offer.contains("if (othersSignedIn && mayApprove()) SusCirclesStore.lostDevices(context()) else emptyList()"));
    assertTrue(offer.contains("val answered = { SusCirclesStore.signOutAsked(context(), lost); rebuild() }"));
    assertTrue("he goes to sign it out", offer.contains("said(\"device.signOutChoose\").orEmpty()) to { answered(); navigateTo(SusDevicesController(context(), tdlib)) }"));
    assertTrue("or hides it", offer.contains("said(\"device.signOutHide\").orEmpty()) to { answered() }"));
    assertTrue("the server is asked only when there is one", offer.contains("if (othersSignedIn || !mayApprove() || SusCirclesStore.lostDevices(context()).isEmpty()) return"));
    assertTrue(offer.contains("othersSignedIn = SignIns.others(json)"));
    int banners = page.indexOf("    banners()\n");
    assertTrue("on top", banners >= 0 && page.startsWith("    banners()\n    lostDevices(log)\n", banners));
  }

  // a device the recovery code is removing can be kept from a device that may say so, and from no other
  @Test public void aRemovalWithTheRecoveryCodeCanBeStopped () throws IOException {
    String ap = code(read(DIR.resolve("SusApproversController.kt")));
    assertTrue("only where the rules allow it", ap.contains("val keep = if (me != null && mayApprove()) Chains.stoppableRemoval(log.state(), ap.key, me, System.currentTimeMillis()) else null"));
    assertTrue(ap.contains("keep?.let { seq ->") && ap.contains("to { keepDevice(it, seq) }"));
    String fn = ap.substring(ap.indexOf("private fun keepDevice("), ap.indexOf("fun demoLoaded("));
    assertTrue("signed now, sent at once, made again for its retry", fn.contains("approverChange(title, \"recovery.cancel\", mapOf(\"seq\" to seq), \"POST\", Circles.RECOVERY + \"/cancel\", \"recovery\")") && fn.contains("AuditKeys.cancel(l, seq, agree,"));
    assertFalse("it sets no audit key, so none is kept", fn.contains("newAuditSeed("));
  }

  // an approver change (approver.*, recovery.*, component.*) never reaches circles-queue: every screen that signs one
  // says needsServer = true, and the store sends one at once (or refuses it) even if a screen forgets
  @Test public void anApproverChangeIsNeverQueued () throws IOException {
    List<String> queued = new ArrayList<>();
    int seen = 0;
    for (Path p : screens()) for (String call : calls(code(read(p)), "signedChange(")) {
      if (!call.contains("AuditKeys.") && !Pattern.compile("\"(approver|recovery|component)\\.").matcher(call).find()) continue;
      seen++;
      if (!call.contains("needsServer = true")) queued.add(p.getFileName() + ": " + call);
    }
    assertEquals("each carries wraps, so none is signed without them", 0, seen);
    String ap = code(read(DIR.resolve("SusApproversController.kt")));
    assertEquals("Add device, Remove device, Keep this device and Cancel recovery", 5, ap.split("approverChange\\(", -1).length - 1);
    String change = ap.substring(ap.indexOf("private fun approverChange("), ap.indexOf("private fun removeDevice("));
    assertTrue("all four at once, and wrapped anew for their retry", change.contains("needsServer = true, remake = remake,"));
    assertTrue("a device he was not shown is named, also in the first prompt", change.contains("Signing.Beside().devices(seen)")
      && ap.contains("shown = listed.mapTo(HashSet()) { it.key }") && ap.contains("val seen = shown\n") && ap.contains("{ removeDevice(ap, seen) }") && ap.contains("offerSignOut(here) }, seen = seen) {"));
    assertEquals("signed nowhere else", 1, ap.split(" signed\\(", -1).length - 1);
    // a seed only this device knows is kept before anything that names its public half is signed
    for (String fn : new String[] {"private fun removeDevice(", "R.id.btn_suslikApproversCancel -> {"}) {
      String one = ap.substring(ap.indexOf(fn));
      assertTrue(fn, one.indexOf("newAuditSeed()") > 0 && one.indexOf("newAuditSeed()") < one.indexOf("approverChange("));
    }
    assertTrue(ap.contains("Proto.random(32).also { SusCirclesStore.keepAuditSeed(context(), it) }"));
    String rotation = ap.substring(ap.indexOf("private fun send(r: Rotating)"));
    assertTrue("a new code's too", rotation.indexOf("keepAuditSeed(") > 0 && rotation.indexOf("keepAuditSeed(") < rotation.indexOf("sendAtOnce("));
    assertTrue("an approver change could be queued (pass needsServer = true):\n" + String.join("\n", queued), queued.isEmpty());
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    String signed = store.substring(store.indexOf("fun signed("), store.indexOf("private fun prepare("));
    int at = signed.indexOf("val atSend = needsServer || Circles.signedAtSend(a.op, a.leaves)");
    // offline it is refused before it is signed (no prompt for a change that cannot go), as the app's other actions are
    int pre = signed.indexOf("if (atSend && !me.jagajaga.suslik.cache.SusNet.online()) return refused(GatewayError(0, \"\", \"offline\"))");
    int now = signed.indexOf("if (atSend) return signAndSend(");
    assertTrue("refused offline before signing", at >= 0 && pre > at && pre < now);
    // and the refusal does not reload the page, which offline only adds the refresh capsule under the toast
    String refusedWrite = code(read(DIR.resolve("SusCirclesBase.kt")));
    refusedWrite = refusedWrite.substring(refusedWrite.indexOf("fun refusedWrite("), refusedWrite.indexOf("fun signed("));
    assertTrue("no reload after an offline refusal", refusedWrite.contains("Circles.unreachable(e.status, e.message) -> return needsServer()"));
    assertTrue("the store decides by the op too, before anything is kept", now < signed.indexOf("box.add(Circles.Write("));
    // what an older version left is dropped as it loads (OutboxTest, ApproverStateTest) and said once on screen
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    String banners = base.substring(base.indexOf("fun MutableList<ListItem>.banners()"));
    assertTrue("said once, in the answer's words", banners.contains("if (answer != null && SusCirclesStore.takeDroppedApprover(context()) > 0)")
      && banners.contains("listOfNotNull(w(\"result.refused\"), w(\"needsServer\")).joinToString(\"\\n\")"));
  }

  /** "Pause all answers" holds: every page of Asks and Circles says so on top, with the one button that ends it. */
  @Test public void aStopIsSaidAndLifted () throws IOException {
    String base = code(read(DIR.resolve("SusCirclesBase.kt"))), asks = code(read(DIR.resolve("SusAsksController.kt"))), store = code(read(DIR.resolve("SusCirclesStore.kt")));
    String banners = base.substring(base.indexOf("fun MutableList<ListItem>.banners()"));
    assertTrue(banners.indexOf("stopped()") >= 0 && banners.indexOf("stopped()") < banners.indexOf("narrowings()"));
    for (String f : new String[] {"SusAsksController.kt", "SusCirclesController.kt", "SusCircleController.kt", "SusAskersController.kt", "SusApproversController.kt"})
      assertTrue(f, code(read(DIR.resolve(f))).contains("banners()"));
    // a card of text and its chip, no icon: neither keeps an empty icon column
    String stopped = base.substring(base.indexOf("private fun MutableList<ListItem>.stopped()"), base.indexOf("protected fun resumeAnswers()"));
    assertTrue("the pause's card starts at its inset", stopped.contains("said(\"stop.detail\"), wide = true)") && stopped.contains("{ liftStops(it) }), wide = true))"));
    assertTrue("not while the stop itself is on its way", base.contains("w(\"liftStop\")?.takeIf { mayApprove() && SusCirclesStore.outbox(context())?.stopping() != true }"));
    assertTrue("several stops are one row, and one in force does not read as the button", base.contains("val list = box.rows(SusCirclesStore.log(context()))")
      && base.contains("val title = if (n.stop() == null) null else if (somewhere) said(\"stop.on\") else w(\"stopAll\")") && base.contains("title ?: oneLine(n.shown)"));
    assertTrue("at once or not at all, every stop", base.contains("save(title, Save.liftStops(log, direct) ?: return load(), needsServer = true, beside = Signing.Beside().stops(direct))"));
    assertTrue("no answer is signed meanwhile", store.contains("if ((a.op == Circles.DECIDE || a.op == Circles.DECIDE1) && stopHolds(ctx))"));
    assertTrue("pale, and deaf", asks.contains("SusChipsView.Chip(R.drawable.baseline_send_24, it, off = off, primary = true)") && asks.contains("SusChipsView.Chip(R.drawable.baseline_edit_24, it, off = off)"));
    assertTrue("nothing goes together from the tab", !asks.substring(0, asks.indexOf("class SusAsksBatchController(")).contains("SusAsksBatchController("));
    assertTrue(code(read(DIR.resolve("../ui/SusChipsView.kt"))).contains("takeIf { chips.getOrNull(it)?.off != true } ?: -1"));
  }

  /**
   * Circles settings as design 16 has it: times only from the time pickers (no free text to get right), Pause all answers
   * asked before it is signed, the recovery code made where the devices are, no dead Delivery row, and trips in Memory ▸ Travel.
   */
  // feature: circles.settings, circles.stop_all, circles.trips
  @Test public void circlesSettingsReadAsDesign16 () throws IOException {
    String page = code(read(DIR.resolve("SusCirclesController.kt"))), base = code(read(DIR.resolve("SusCirclesBase.kt")));
    String settings = page.substring(page.indexOf("override fun items()"), page.indexOf("class SusTripController("));
    assertFalse("no time is typed", settings.contains("Regex(") || settings.contains("ask(w(\"digestTimes\")") || settings.contains("ask(w(\"quietHours\")"));
    assertTrue("the summary's and quiet hours' rows open their sheets", settings.contains("R.id.btn_suslikCirclesDigest -> summary()") && settings.contains("R.id.btn_suslikCirclesQuiet -> quiet()"));
    String summary = settings.substring(settings.indexOf("private fun summary()"), settings.indexOf("private fun quiet()"));
    String quiet = settings.substring(settings.indexOf("private fun quiet()"), settings.indexOf("private fun setting("));
    for (String sheet : new String[] {summary, quiet}) assertTrue("a time comes from the picker", sheet.contains("pickTime("));
    assertTrue("never the same start and end", quiet.contains("if (to == from) end() else setting(\"quiet\", mapOf(\"from\" to from, \"to\" to to))"));
    assertTrue("and off is one tap", quiet.contains("setting(\"quiet\", null)"));
    assertTrue("the picker keeps the time as desk-core does, on the phone's clock", base.contains("done(me.jagajaga.suslik.core.circles.SettingsTimes.wire(h, m))") && base.contains("t[0], t[1], !UI.needAmPm())"));
    assertTrue("the page says them on the phone's clock", settings.contains("SettingsTimes.line(SettingsTimes.summary(s.optJSONObject(\"digest\")), When.local(), template(\"list.and\") ?: cw.template(\"list.and\") ?: return null)"));
    // "{a} and {b}" is filled by SettingsTimes: read whole, as said() gives nothing for a word with holes it leaves
    // (list.and is desk-core's since suslik#301, no longer the app's own)
    assertNull(CircleWords.of("en").said("list.and"));
    assertEquals("{a} and {b}", CircleWords.of("en").template("list.and"));
    assertEquals("{a} и {b}", CircleWords.of("ru").template("list.and"));
    // Pause all answers: asked first, and only then signed
    assertTrue(settings.contains("R.id.btn_suslikCirclesStopAll -> pause()") && settings.contains("R.id.btn_suslikCirclesResume -> resumeAnswers()"));
    String pause = settings.substring(settings.indexOf("private fun pause()"), settings.indexOf("private fun summary()"));
    assertTrue("asked first", pause.indexOf("confirm(ask, title,") >= 0 && pause.indexOf("confirm(ask, title,") < pause.indexOf("save(title, Save.change(Circles.stopAll(log), \"stop\"))"));
    assertEquals("signed nowhere else", 1, page.split("Circles.stopAll\\(", -1).length - 1);
    // the recovery code is the devices' page's New recovery code, the set-up's own code page (one place makes a code)
    assertTrue(settings.contains("R.id.btn_suslikCirclesApprovers, R.id.btn_suslikCirclesRecovery -> navigateTo(SusApproversController(context(), tdlib))"));
    assertFalse("no recovery page of its own", code(read(DIR.resolve("SusApproversController.kt"))).contains("recovery: Boolean"));
    // every group under its own heading, in the design's order (none of them a card standing untitled)
    int at = -1;
    for (String h : new String[] {"seeYou", "people", "tells", "calendars", "safety"}) {
      int k = settings.indexOf("said(\"settings." + h + "\")?.let { addHeader(it) }");
      assertTrue("a heading over " + h + ", after the one before it", k > at);
      at = k;
      for (String lang : new String[] {"en", "ru"}) assertNotNull(lang + " settings." + h, CircleWords.of(lang).said("settings." + h));
    }
    // no intro line: the server's text.settings names the old page's rows; the group headers say what each part is
    assertFalse("no old intro", settings.contains("line(settings, \"text\")"));
    // the dead rows are gone
    for (Path p : screens()) assertFalse(p.getFileName() + " shows Delivery, which takes no choice", code(read(p)).contains("w(\"delivery\")"));
    // trips are Memory ▸ Travel's
    assertFalse("no trips in settings", settings.contains("btn_suslikCirclesTrip"));
    String travel = code(read(DIR.resolve("SusTravelController.kt")));
    assertTrue(travel.contains("R.id.btn_suslikCirclesTrip -> (payload(v.tag as? ListItem) as? JSONObject)?.let { trip(it) }") && travel.contains("override fun load() = loadWithLog(Circles.SETTINGS)"));
    String memory = code(read(DIR.resolve("../memory/SusMemoryController.kt")));
    assertTrue("Memory opens Travel once circles is set up", memory.contains("if (me.jagajaga.suslik.circles.SusTravelController.shown(context()))")
      && memory.contains("R.id.btn_suslikMemoryTravel -> navigateTo(me.jagajaga.suslik.circles.SusTravelController(context(), tdlib))"));
  }

  /** What is on its way, refused or not sent (Outbox has the rules, OutboxTest): each with its own words, and its one button. */
  @Test public void whatIsNotDoneSaysSoWithItsButton () throws Exception {
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    String rows = base.substring(base.indexOf("fun MutableList<ListItem>.narrowings()"), base.indexOf("protected fun row("));
    assertTrue("a refusal is said where the page's tick would be", rows.contains("(w(\"narrow.server_refused\").takeIf { refused } ?: w(\"narrow.page\")).takeIf { n.page() == Outbox.Way.CONFIRMED }"));
    assertTrue("amber, never the green tick", rows.contains("refused && somewhere -> R.drawable.baseline_warning_24 to SusMemoryRows.AMBER")
      && rows.indexOf("refused && somewhere ->") < rows.indexOf("somewhere -> R.drawable.baseline_check_24 to SusMemoryRows.GREEN"));
    assertTrue("until he has read it", rows.contains("if (refused) w(\"done\")?.let {") && rows.contains("{ box.dismiss(n) }"));
    assertTrue("what waits can be discarded", rows.contains("box.held().flatMap { write ->") && rows.contains("said(\"queue.discard\")?.let {") && rows.contains("said(if (box.failing(write)) \"write.stuck\" else \"narrow.waiting\")") && rows.contains("{ discard(box, write) }"));
    assertTrue("and what it answered may be asked again", rows.contains("if (box.discard(write)) SusCirclesStore.askAgain(context(), write)"));
    assertTrue("expired, or taken back", rows.contains("said(if (e.expired) \"queue.expired\" else \"queue.taken_back\")"));
    assertTrue("the chips stand under their row", base.contains("addCard(rows) { it.viewType == ROW_CHIPS || it.viewType == ROW_TEXT }"));
    assertTrue("a change sent at once says why it failed", code(read(DIR.resolve("SusCirclesStore.kt"))).contains("atOnce(it, json != null, e)"));
  }

  // #140's client rules: a change sent at once gets one retry, never two (a 422 clock signed again at the server's time,
  // a 409 heads signed again at the heads it returned once the log is replayed); a queued one is never signed again for
  // its clock, but a 409 heads re-signs it once at the current heads; every recovery-key send takes the same path
  @Test public void aRefusedChangeIsSignedAgainOnceNeverTwice () throws IOException {
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    String once = store.substring(store.indexOf("private fun signAndSend("), store.indexOf("fun resignQueued("));
    assertTrue("a change sent at once asks for its retry with what it already tried", once.contains("when (Circles.retry(e, true, clockTried, headsTried, wrapsTried || s.remake == null)) {"));
    assertTrue("the clock retry signs at the server's time and spends it", once.contains(
      "Circles.Retry.CLOCK -> signAndSend(c, tdlib, s.again(s.a), n, serverClock(e!!, refusedAt), true, headsTried, wrapsTried)"));
    assertTrue("which goes on from its answer", store.contains("= { Circles.retryTs(e.serverTime, refusedAt, android.os.SystemClock.elapsedRealtime()) }"));
    assertTrue("the heads retry replays first, checks the heads against its own and spends it", once.contains("Circles.Retry.HEADS -> refresh(ctx, tdlib) {")
      && once.contains("it.verified() && Circles.headsAre(e!!.heads, Circles.heads(it))") && once.contains("Signing.again(s.a, now)")
      && once.contains("signAndSend(c, tdlib, s.again(it), n, clock, clockTried, true, wrapsTried) } ?: s.refused(e)"));
    assertTrue("wraps for other devices: the log and the keys read again, then spent", once.contains("s.remake!!.make(true, clock())")
      && once.contains("if (!ok) return@refresh s.refused(e)") && once.contains("signAndSend(c, tdlib, s.again(it), n, clock, clockTried, headsTried, true) } ?: s.refused(e)"));
    assertTrue("other lines than he read are shown again", store.contains("if (again.text() == a.text()) Read.ON_PAGE else Read.SHEET"));
    assertTrue("the asker page takes the envelope alone", once.contains("direct(narrowing, Circles.body(signed, null), s.a.text(), s.about)"));
    assertTrue("anything else is shown", once.contains("else -> s.refused(e)"));
    // a queued write: OutboxTest has its rules (never a clock retry, one heads retry); here, its new signature
    String resign = store.substring(store.indexOf("fun resignQueued("), store.indexOf("fun sendAtOnce("));
    assertTrue("signed again after a replay, over what core allows", resign.indexOf("refresh(ctx, tdlib) { ok ->") >= 0
      && resign.indexOf("refresh(ctx, tdlib) { ok ->") < resign.indexOf("Signing.again(w, l)") && resign.indexOf("Signing.again(w, l)") < resign.indexOf("approve("));
    assertTrue("what core refuses to sign again is dropped aloud", resign.contains("return@refresh box.drop(w, GatewayError(409, \"\", if (w.stale) \"stale\" else \"heads\"))"));
    assertTrue("what the log has already is not signed again", resign.contains("if (w.stale && w.alreadyIn(l)) return@refresh box.done(w)") && resign.indexOf("box.done(w)") < resign.indexOf("Signing.again(w, l)"));
    assertTrue("put off, it stays", resign.contains("{ box.putOff(w) }) { sig ->") && resign.contains("box.resigned(w, Circles.body(prepared!!.signed(sig), a.extra))"));
    String atOnce = store.substring(store.indexOf("fun sendAtOnce("), store.indexOf("fun signContours("));
    assertTrue("the recovery-key path: the same rule", atOnce.contains("when (Circles.retry(e, true, clockTried, headsTried || replay == null, wrapsTried || replay == null)) {")
      && atOnce.contains("again(serverClock(e!!, refusedAt), true, headsTried, wrapsTried)") && atOnce.contains("again(clock, clockTried, true, wrapsTried)")
      && atOnce.contains("if (ok) again(clock, clockTried, headsTried, true)"));
    String approvers = code(read(DIR.resolve("SusApproversController.kt"))), enrol = code(read(DIR.resolve("SusCirclesEnrolController.kt")));
    assertTrue("a rotation goes through it", approvers.contains("SusCirclesStore.sendAtOnce(tdlib, \"POST\", Circles.RECOVERY + \"/rotate\", body, r.signAt,"));
    // he has the new code before it is the one: nothing is signed while it is made and shown, only once he said he saved it
    String rotate = approvers.substring(approvers.indexOf("fun rotate("), approvers.indexOf("private fun send("));
    assertTrue(rotate.contains("Enrolment.rotation(") && rotate.contains("newCode = result.getOrNull()") && !rotate.contains("sendAtOnce(") && !rotate.contains("signAt(") && !rotate.replace("SusCirclesStore.send(", "").contains("send("));
    // sent only once he ticked "I saved it somewhere safe" under the code (as at set-up), never on a typed-back code
    assertTrue("only once he saved it", approvers.contains("R.id.btn_suslikApproversContinue -> newCode?.takeIf { it.saved }?.let { send(it) }")
      && approvers.contains("R.id.btn_suslikApproversSaved -> {\n        val r = newCode ?: return\n        r.saved = !r.saved"));
    // a new code reads as set-up's (one component): no "Write this code down" line, Copy and his tick
    assertTrue(approvers.contains("addRecoveryCode(R.id.btn_suslikApproversCode, R.id.btn_suslikApproversSaved, R.id.btn_suslikApproversContinue, Proto.groupedCode(r.made.material.typedCode()), r.saved,"));
    assertTrue(enrol.contains("addRecoveryCode(R.id.btn_suslikEnrolCode, R.id.btn_suslikEnrolSaved, R.id.btn_suslikEnrolContinue, code, savedIt)"));
    for (Path p : screens()) {
      String c = code(read(p));
      assertFalse(p.getFileName() + " has the old \"Write this code down\" line", c.contains("\"recoveryShown\""));
      if (!p.endsWith("SusCirclesBase.kt")) assertFalse(p.getFileName() + " builds its own recovery-code page", c.contains("addSavedRows(") || c.contains("said(\"recovery.clipboard\")"));
    }
    assertEquals("nowhere else", approvers.indexOf("send(it)"), approvers.lastIndexOf("send(it)"));
    assertFalse("nowhere else", approvers.contains("send(r)"));
    assertTrue("a recovered device's add goes through it", enrol.contains("SusCirclesStore.sendAtOnce(tdlib, \"POST\", Circles.APPROVERS, body, signAt, null, { null })"));
    for (String src : new String[] {approvers, enrol}) {
      assertFalse("no recovery-key change sent without its retry", src.contains("send(tdlib, \"POST\", Circles.RECOVERY + \"/rotate\", body,")
        || src.contains("send(tdlib, \"POST\", Circles.APPROVERS, body,"));
      assertFalse("each signature its own counter", src.contains("log.maxCounter(recId) + 1"));
    }
    // the server's own words for what it words itself, before any generic reason
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    String refused = base.substring(base.indexOf("fun refusedWrite("), base.indexOf("fun signed("));
    int words = refused.indexOf("Circles.refusalWords(e) != null -> UI.showToast(Circles.refusalWords(e), Toast.LENGTH_LONG)");
    assertTrue("the server's words first", words > 0 && words < refused.indexOf("e.code == \"clock\" && e.serverTime > 0") && words < refused.indexOf("PlainReason.of("));
    assertTrue("a screen re-signs what waits", base.contains("override fun resign(w: Circles.Write): Boolean {")
      && base.contains("SusCirclesStore.resignQueued(this, tdlib, w, answer?.optString(\"title\").orEmpty())"));
  }

  // before circles is set up its page is the state alone: the server refuses the rest, and that is no failed refresh
  // ("Couldn't update" stood under "not set up yet" when the phone still had the settings of an earlier run)
  @Test public void notSetUpIsNoFailedRefresh () throws IOException {
    String circles = code(read(DIR.resolve("SusCirclesController.kt")));
    assertTrue(circles.contains("override fun wanted(path: String): Boolean = path == Circles.STATE || path == Circles.GENESIS || state?.optString(\"genesis\") == \"done\""));
    String state = circles.substring(circles.indexOf("api(\"GET\", Circles.STATE)"), circles.indexOf("private fun loadSettings()"));
    assertTrue("what is shown already goes too", state.indexOf("state = o") >= 0 && state.indexOf("state = o") < state.indexOf("sync.dropUnwanted()"));
    String list = code(read(DIR.resolve("../settings/SusList.kt"))), sync = code(read(DIR.resolve("../cache/SusSync.kt")));
    assertTrue(list.contains("SusSync(this, syncName, ::wanted)"));
    assertTrue("with nothing saved neither", list.contains("if (!wanted(path)) sync.dropUnwanted()"));
    assertTrue(sync.contains("if (!wanted(key)) return dropUnwanted()"));
  }

  // the set-up's code is on his own terminal; "the code they read out" is another person's device
  @Test public void eachCodeIsNamedByWhereItIs () throws IOException {
    String enrol = code(read(DIR.resolve("SusCirclesEnrolController.kt")));
    assertFalse(enrol.contains("\"typeCode\""));
    assertTrue(enrol.contains("askCode(cw.said(\"genesis.typeCode\")"));
    assertEquals("Type the code from your terminal", CircleWords.of("en").said("genesis.typeCode"));
    assertEquals("Введите код из терминала", CircleWords.of("ru").said("genesis.typeCode"));
    // "Add a device": the code is on his own other device
    String devices = code(read(DIR.resolve("SusApproversController.kt")));
    assertFalse(devices.contains("\"typeCode\""));
    assertTrue(devices.contains("cw.said(\"device.typeCode\")?.let { it to { askCode(it)"));
    assertEquals("Type the code from the other device", CircleWords.of("en").said("device.typeCode"));
    assertEquals("Введите код с другого устройства", CircleWords.of("ru").said("device.typeCode"));
  }

  // a field kept over a rebuild takes its label from the words there are now: the phone's copy may be in his last language
  @Test public void aKeptFieldsLabelFollowsTheWords () throws IOException {
    String items = code(read(DIR.resolve("SusOwnerHomeController.kt")));
    items = items.substring(items.indexOf("override fun items()"), items.indexOf("private fun saveRow()"));
    int label = items.indexOf("name.setString(w(\"displayName\")");
    assertTrue(label >= 0 && label < items.indexOf("addCard(listOf(name))"));
  }

  // the banner and the approvers list come from what the phone holds (its pin, its kept log), never from a fetch:
  // an enrolled phone opened offline shows its list, never "set up circles first"
  @Test public void enrolmentIsThePhonesOwn () throws IOException {
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    assertTrue("decided from the pin and the kept log", store.contains("fun deviceState(c: Context): CircleLog.DeviceState = Circles.deviceState(pinned(c), log(c), SusApproverKey.keyId(), System.currentTimeMillis())"));
    assertTrue("a log not known yet has no banner", store.contains("CircleLog.DeviceState.APPROVER, CircleLog.DeviceState.UNKNOWN -> null"));
    String log = store.substring(store.indexOf("fun log(c: Context): CircleLog?"), store.indexOf("fun refresh(c: Context"));
    assertTrue("the log is the kept copy", log.contains("SusCache.read(LOG_KEY)") && !log.contains("send("));
    String ap = code(read(DIR.resolve("SusApproversController.kt")));
    String items = ap.substring(ap.indexOf("override fun items()"), ap.indexOf("override fun onClick("));
    assertTrue("the list is the kept log's", items.contains("val log = SusCirclesStore.log(context())") && items.contains("if (log?.verified() == true) {"));
    // a genesis is pinned only once something he holds has proved it: his own set-up's fingerprint, the pins QR or their mac, the recovery code
    String enrol = code(read(DIR.resolve("SusCirclesEnrolController.kt")));
    assertEquals("one pin for each proof", 4, enrol.split("SusCirclesStore\\.pin\\(", -1).length);
    // the chain takes a key once: a removed phone joins with a new one, by its own log, and keeps the audit keys it has
    assertTrue(store.contains("fun joiningKey(c: Context): String? = SusApproverKey.ensure(deviceState(c) == CircleLog.DeviceState.REVOKED)"));
    assertEquals("every way in asks for that key", 4, enrol.split("SusCirclesStore\\.joiningKey\\(context\\(\\)\\)", -1).length);
    for (Path p : screens()) if (!p.endsWith("SusCirclesStore.kt")) assertFalse(p.getFileName() + " makes a key itself", code(read(p)).contains("SusApproverKey.ensure("));
    String key = code(read(DIR.resolve("SusApproverKey.kt")));
    assertTrue(key.contains("if (removed && !SusDemo.isActive && runCatching { store().deleteEntry(ALIAS) }.isFailure) return null"));
    assertFalse("the audit keys are never dropped", key.contains("remove(\"audit_seeds\")"));
    assertTrue("a removed phone finds the way back in", code(read(DIR.resolve("SusCirclesController.kt"))).contains(
      "if (SusCirclesStore.deviceState(context()) in setOf(CircleLog.DeviceState.NOT_APPROVER, CircleLog.DeviceState.REVOKED)) w(\"addDevice\")"));
    String recover = enrol.substring(enrol.indexOf("private fun recover("));
    assertTrue("the code first, then the pin", recover.indexOf("Enrolment.joining(") > 0 && recover.indexOf("Enrolment.joining(") < recover.indexOf("SusCirclesStore.pin("));
    assertTrue("a device the chain has signs nothing", recover.contains("join.add?.let") && recover.contains("if (signAt == null) return@post joined()"));
    for (Path p : screens()) if (!p.endsWith("SusCirclesEnrolController.kt") && !p.endsWith("SusCirclesStore.kt"))
      assertFalse(p.getFileName() + " pins a genesis", code(read(p)).contains("SusCirclesStore.pin("));
    String approvers = code(read(DIR.resolve("SusApproversController.kt")));
    String add = approvers.substring(approvers.indexOf("private fun addCode("));
    assertTrue("a device the chain has gets its pins, after its mac was checked, and is not added again", add.indexOf("Enrolment.macOk(") < add.indexOf("if (Enrolment.onChain(log.state(), pub)) return@send added()")
      && add.indexOf("if (Enrolment.onChain(log.state(), pub)) return@send added()") < add.indexOf("\"approver.add\""));
    // before the set-up the server refuses all but the state (409 no_genesis), and a refusal covers the page with its button
    String circles = code(read(DIR.resolve("SusCirclesController.kt")));
    String load = circles.substring(circles.indexOf("override fun load()"), circles.indexOf("private fun loadSettings()"));
    assertEquals("the state, and the genesis (the one tap open or not) only once the state says it is not done", 3, load.split("api\\(", -1).length);
    assertTrue(load.contains("api(\"GET\", Circles.STATE)") && load.contains("o.optString(\"genesis\") == \"done\""));
    assertTrue(load.contains("} else if (o.optString(\"genesis\") != \"done\") api(\"GET\", Circles.GENESIS, cache = false) { g ->"));
  }

  // a device GET /askers flags as copied (copied_at) is red and offers Revoke (red) and Re-invite, nothing to confirm,
  // in the app's item-menu sheet headed by the device it acts on: its row's title and its state line
  @Test public void aCopiedDeviceOffersRevokeAndReinvite () throws IOException {
    String askers = code(read(DIR.resolve("SusAskersController.kt")));
    assertTrue("flagged by copied_at", askers.contains("d.has(\"copied_at\") && !d.isNull(\"copied_at\")"));
    assertTrue("red whatever its state", askers.contains("if (copied(d)) SusMemoryRows.RED else"));
    String dev = askers.substring(askers.indexOf("private fun device("), askers.indexOf("private fun copied("));
    String c = dev.substring(dev.indexOf("if (copied(d)) {"), dev.indexOf("} else {"));
    assertTrue("Revoke, red", c.contains("w(\"revoke\")?.let { label -> options += DeviceAction(R.id.btn_suslikDeviceRevoke, label, ViewController.OptionColor.RED, R.drawable.baseline_delete_24) { revokeDevice(log, label, asker, credSha) } }"));
    assertTrue("Re-invite", c.contains("w(\"asker.reinvite\")?.let { label -> options += DeviceAction(R.id.btn_suslikDeviceReinvite, label, ViewController.OptionColor.NORMAL, R.drawable.baseline_person_add_24) { invite(log) } }"));
    assertTrue("nothing else", c.split("options \\+=", -1).length == 3);
    assertTrue("headed by the row's title and its state line", dev.contains("val header = listOf(title, line(d, \"line\").orEmpty())") && dev.contains("showOptions(header, "));
    assertTrue("the colours are passed", dev.contains("options.map { it.color }.toIntArray()"));
    assertTrue("not a bare list", !dev.contains("choose("));
  }

  @Test public void theServerWordsAreVendoredAsTheyAre () throws Exception {
    byte[] b = Files.readAllBytes(java.nio.file.Paths.get("src/main/resources/circles/core_words.json"));
    assertEquals(CORE_WORDS_SHA256, Proto.hx(b));
    org.json.JSONObject en = DemoCircles.coreWords().getJSONObject("en"), ru = DemoCircles.coreWords().getJSONObject("ru");
    java.util.Set<String> missing = new java.util.TreeSet<>();
    // the same words in each language; a counted word ("<key>#<form>") with each of its language's forms
    java.util.Map<String, String[]> forms = java.util.Map.of("en", new String[] {"one", "other"}, "ru", new String[] {"one", "few", "many", "other"});
    java.util.Map<String, java.util.Set<String>> bare = new java.util.HashMap<>();
    for (String lang : forms.keySet()) {
      org.json.JSONObject w = DemoCircles.coreWords().getJSONObject(lang);
      assertEquals(lang + " words say their language", lang, w.optString("lang"));
      java.util.Set<String> keys = new java.util.TreeSet<>();
      for (java.util.Iterator<String> it = w.keys(); it.hasNext(); ) {
        String k = it.next();
        if (k.contains("#")) {
          String base = k.substring(0, k.indexOf('#'));
          keys.add(base);
          assertFalse(lang + ": a counted word has no bare key: " + base, w.has(base));
          for (String f : forms.get(lang)) if (!w.has(base + "#" + f)) missing.add(lang + ":" + base + "#" + f);
        } else keys.add(k);
      }
      bare.put(lang, keys);
    }
    for (String k : bare.get("en")) if (!bare.get("ru").contains(k)) missing.add("ru:" + k);
    for (String k : bare.get("ru")) if (!bare.get("en").contains(k)) missing.add("en:" + k);
    assertTrue("each language has every word: " + missing, missing.isEmpty());
  }

  // the side menu's Circles badge, the Questions tab's badge and the Asks page's line are one count (AsksCount), never two
  @Test public void theAsksBadgeAndLineAreOneCount () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    assertTrue("the count is AsksCount's, kept as the cards are verified", asks.contains("SusCirclesStore.keepAsksWaiting(context(), a, cards)"));
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    assertTrue("the badge is kept from AsksCount", store.contains("AsksCount.of("));
    String drawer = code(read(DIR.resolve("../ui/SusDrawer.kt")));
    assertTrue("the side menu's badge is the kept count", drawer.contains("R.id.btn_suslikCircles -> UI.getContext()?.let { me.jagajaga.suslik.circles.SusCirclesStore.asksWaiting(it) }"));
    // the menu is built once: Circles joins it when it opens, once circles is known here, right after Inbox
    String onShow = drawer.substring(drawer.indexOf("fun onShow("), drawer.indexOf("private fun refreshRows("));
    assertTrue("the menu syncs its Circles row as it opens", onShow.contains("syncCirclesRow(adapter)"));
    assertTrue("Circles goes in after Inbox", onShow.contains("adapter.indexOfViewById(R.id.btn_suslikInbox).takeIf { it >= 0 }?.let { adapter.addItem(it + 1, want) }"));
    String hub = code(read(DIR.resolve("SusCirclesHubController.kt")));
    assertTrue("the Questions tab's badge is the kept count", hub.contains("waiting.setCount(SusCirclesStore.asksWaiting(") && hub.contains("override fun tabCounter(tab: Int): Counter? = if (tab == Tab.QUESTIONS.ordinal) waiting else null"));
    for (Path p : screens()) {
      String c = code(read(p));
      assertFalse(p.getFileName() + " counts waiting asks itself", c.contains("\"line.asks\""));
    }
  }

  /**
   * Circles lives in the side menu (design 01, the README's (e)): the row is there on every server with circles, before
   * it is set up too, and opens the hub; the hub, its Questions tab and Circles settings carry the app's own names,
   * never a title the server sent; Settings ▸ Circles and the asks links go to the same hub.
   */
  @Test public void circlesIsInTheSideMenuUnderTheAppsOwnNames () throws IOException {
    String drawer = code(read(DIR.resolve("../ui/SusDrawer.kt")));
    String item = drawer.substring(drawer.indexOf("private fun circlesItem()"), drawer.indexOf("private fun item("));
    assertTrue("shown on a server with circles", item.contains("if (!me.jagajaga.suslik.circles.SusCirclesStore.present(c)) return null"));
    assertTrue("under the app's own name, nothing else gates it", item.contains("val title = me.jagajaga.suslik.circles.SusCirclesHubController.title() ?: return null")
      && item.split("return null", -1).length == 4);
    assertTrue("the row opens Circles", drawer.contains("R.id.btn_suslikCircles -> me.jagajaga.suslik.circles.SusCirclesHubController.open(context)"));
    String hub = code(read(DIR.resolve("SusCirclesHubController.kt")));
    // one condition (SusCirclesStore.joined) for the badge and for hub or set-up, one factory (page) for every way in
    assertTrue("the hub once this phone has joined circles, else the page that sets it up", hub.contains(
      "if (SusCirclesStore.joined(context)) SusCirclesHubController(context, tdlib, tab)\n      else SusCirclesController(context, tdlib, part = SusCirclesController.Part.CIRCLES)"));
    assertTrue("the side menu, links and notices go through it", hub.contains("SusDrawer.openSection(activity, page(activity, activity.currentTdlib(), tab))"));
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    assertTrue("joined is the pin", store.contains("fun joined(c: Context): Boolean = pinned(c) != null"));
    assertTrue("no badge for questions it could not open", store.contains("fun asksWaiting(c: Context): Int = if (joined(c)) prefs(c).getInt(\"asks_waiting\", 0) else 0")
      && store.contains("if (o.optString(\"genesis\") == \"done\" && joined(c))"));
    for (Path p : allKotlin()) if (!p.endsWith("SusCirclesHubController.kt"))
      assertFalse(p.getFileName() + " makes the hub itself, skipping the set-up choice (SusCirclesHubController.page)", code(read(p)).contains("SusCirclesHubController("));
    String setUp = code(read(DIR.resolve("SusCirclesController.kt")));
    // once the navigation that focused the page is over: one started inside onFocus crashed in its first frame
    assertTrue("set-up done, he lands on the hub", setUp.contains("if (part == Part.CIRCLES && parentOrSelf === this && SusCirclesStore.joined(context())) UI.post {\n      if (!isDestroyed && SusCirclesStore.joined(context())) SusCirclesHubController.replace(this)"));
    assertTrue("the hub's title is the app's", hub.contains("override fun getName(): CharSequence = title().orEmpty()"));
    assertTrue("its tabs are Questions and Circles", hub.contains("Tab.QUESTIONS -> SusAsksController(") && hub.contains("Tab.CIRCLES -> SusCirclesController(context(), tdlib, part = SusCirclesController.Part.CIRCLES)"));
    assertTrue("the gear opens Circles settings", hub.contains("navigateTo(SusCirclesController(context(), tdlib, part = SusCirclesController.Part.SETTINGS))"));
    for (String k : new String[] {"hub.title", "hub.questions", "hub.settings"}) assertTrue(k, hub.contains("cw.said(\"" + k + "\")"));
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    assertTrue("Questions is the app's name", asks.contains("override fun getName(): CharSequence = SusCirclesHubController.questions().orEmpty()"));
    String circles = code(read(DIR.resolve("SusCirclesController.kt")));
    assertTrue("Circles and Circles settings are the app's names", circles.contains("override fun getName(): CharSequence = (if (part == Part.CIRCLES) SusCirclesHubController.title()")
      && circles.contains("?: SusCirclesHubController.settingsTitle()).orEmpty()"));
    for (Path p : screens()) assertFalse(p.getFileName() + " keeps a server title for a menu or a tab", code(read(p)).matches("(?s).*\\b(asksTitle|keepAsksTitle|circlesTitle)\\(.*"));
    String links = code(read(DIR.resolve("../ui/SusLinks.kt")));
    assertTrue("suslik://asks opens the hub on Questions", links.contains("SusLink.Kind.ASKS -> me.jagajaga.suslik.circles.SusCirclesHubController.open(activity, me.jagajaga.suslik.circles.SusCirclesHubController.Tab.QUESTIONS)"));
    String settings = code(read(DIR.resolve("../settings/SusSettingsController.kt")));
    assertTrue("Settings ▸ Circles goes where the side menu does", settings.contains("R.id.btn_suslikCirclesSettings -> navigateTo(me.jagajaga.suslik.circles.SusCirclesHubController.page(context(), tdlib))"));
  }

  // the invite link's owner name (n): a field next to the link and its QR, which follow it in place; every link has it
  @Test public void theInviteNameSitsWithTheLinkAndReachesIt () throws IOException {
    String askers = code(read(DIR.resolve("SusAskersController.kt")));
    String person = askers.substring(askers.indexOf("class SusAskerController"));
    String card = person.substring(person.indexOf("link?.let { l ->"), person.indexOf("addCard(rows)"));
    assertTrue("the field sits over the link's card, worded by the server, its note right under it",
      card.replaceAll("\\s+", " ").contains("linkName.setString(label) addCard(listOf(linkName)) w(\"invite.name_note\")?.let { addNote(it) }") && card.contains("if (link != null) w(\"invite.name_label\")?.let { label ->"));
    assertTrue("the link row and the QR show the link with the name", card.contains("rows += linkRow(l)") && card.contains("qrRow(R.id.btn_suslikAskerQr, shown(l))"));
    assertTrue("the field starts with the owner's name", person.contains(".setStringValue(SusCirclesStore.inviteName(context))"));
    assertTrue("shown is the made link with the field's name", person.contains("Circles.withName(l, linkName.stringValue)"));
    assertTrue("the link row shows the link's start and copies the link with the name",
      person.contains("linkRow(l: String): ListItem = row(R.id.btn_suslikAskerLink, R.drawable.baseline_link_24, linkStart(l), w(\"link\"), SusMemoryRows.GREEN, shown(l))"));
    assertTrue("the row shows the host only (a longer token wraps on a phone)",
      read(DIR.resolve("SusAskersController.kt")).contains("fun linkStart(link: String): String = link.removePrefix(\"https://\").substringBefore(\"/#\") + \"/\\u2026\""));
    assertTrue("the field follows his display name until he types", person.contains("if (!nameEdited) linkName.setStringValue(SusCirclesStore.inviteName(context()))")
      && person.contains("if (text != SusCirclesStore.inviteName(context())) nameEdited = true"));
    String onText = person.substring(person.indexOf("override fun onText("), person.indexOf("private fun pickCircle("));
    assertTrue("an edit changes the link row and the QR in place", onText.contains("adapter.setItem(it, linkRow(l))") && onText.contains("adapter.setItem(it, qrRow(R.id.btn_suslikAskerQr, shown(l)))"));
    assertFalse("an edit rebuilds nothing (the field keeps its focus) and signs nothing", onText.contains("rebuild()") || onText.contains("load()") || onText.contains("signed("));
    assertTrue("a new invite's link has the name", person.contains("link = inv.link(h, log.pinned, linkName.stringValue)"));
    assertTrue("Re-invite everyone's links have it, unasked", askers.contains("val name = SusCirclesStore.inviteName(context())") && askers.contains("inv.link(h, log.pinned, name)"));
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    assertTrue("the prefill is InviteName's", store.contains("InviteName.prefill(log(c), ownerName(c))"));
    assertTrue("the cut is ICU's clusters", store.contains("InviteName.clusters = ") && store.contains("android.icu.text.BreakIterator.getCharacterInstance()"));
    String settings = code(read(DIR.resolve("SusCirclesController.kt")));
    assertTrue("the settings answer's owner name is kept", settings.contains("SusCirclesStore.keepOwnerName(context(), o.optJSONObject(\"owner_name\")?.optString(\"value\"))"));
  }

  // only core Signing makes what may be signed, with its lines: no screen signs a leaf, or asks for a fingerprint, itself
  @Test public void onlyWhatHasItsLinesIsSigned () throws IOException {
    for (Path p : screens()) {
      String c = code(read(p)), name = p.getFileName().toString();
      boolean store = name.equals("SusCirclesStore.kt");
      if (!store && !name.equals("SusApproverKey.kt")) assertFalse(name + " asks for a fingerprint itself", c.contains("SusApproverKey.sign("));
      assertFalse(name + " remembers or sends once with no button for it", c.contains("widenLeaf") || c.contains("substituteLeaf"));
      // the recovery key's two own changes (a rotation, a recovered device's add) have their own pages
      if (!store && !name.equals("SusApproversController.kt") && !name.equals("SusCirclesEnrolController.kt")) assertFalse(name + " prepares an envelope itself", c.contains("Circles.prepare("));
    }
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    assertTrue("the store takes only an approval", store.contains("what: String, a: Signing.Approved, method: String"));
    assertEquals("one place asks for the approver's fingerprint", 2, store.split("SusApproverKey\\.sign\\(", -1).length);
    assertEquals("one place makes the envelope, from the approval's own leaves", 2, store.split("Circles\\.prepare\\(", -1).length);
    assertTrue(store.contains("Circles.prepare(l, a.op, key, SusApproverKey.nextCounter(c, l.maxCounter(key)), a.leaves, tsMs)"));
    String approve = store.substring(store.indexOf("private fun approve("), store.indexOf("fun signed("));
    assertTrue("lines the prompt cannot hold stand on a sheet first", approve.contains("if (read == Read.SHEET || read == Read.FITS && !SusSignSheet.fits(a)) SusSignSheet.show(")
      && approve.contains("if (SusSignSheet.fits(a)) a.text() else \"\""));
    // no page shows these texts, so each is read on a sheet before the fingerprint
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    String other = asks.substring(asks.indexOf("private fun sendOther("), asks.indexOf("private fun clock("));
    assertTrue("the parts he can answer", other.contains("read = SusCirclesStore.Read.SHEET") && other.contains("sendOther(c, w(\"sendPartsICan\") ?: return, c.partial() ?: return)")
      && !other.contains("ON_PAGE"));
    assertTrue("his sentence under the draft", asks.contains("sendOwn(card, s, if (addSentence) SusCirclesStore.Read.SHEET else SusCirclesStore.Read.FITS)"));
    for (Path p : screens()) if (!p.endsWith("SusAsksController.kt") && !p.endsWith("SusCirclesStore.kt"))
      assertFalse(p.getFileName() + " says its page shows every line", code(read(p)).contains("Read.ON_PAGE"));
  }

  // Decline is quiet; while the server keeps the card declined, its one action is "Tell {person} no" (suslik#250)
  // feature: asks.list, asks.dismiss
  @Test public void aDeclinedCardOffersOnlyTellThemNo () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    assertTrue("a declined card is drawn as one", asks.contains("addCard(if (c.ok() && c.wasDeclined()) declinedRows(c, c.declined(now())) else cardRows(c))"));
    int from = asks.indexOf("private fun declinedRows("), to = asks.indexOf("\n  }\n", from);
    String rows = asks.substring(from, to);
    assertTrue("Tell them no is the card's polite no, while the server takes it", rows.contains("if (d != null && no != null && mayApprove() && !SusCirclesStore.waiting(context(), c.ask()))")
      && rows.contains("to { sendOther(c, label, no) }") && rows.contains("val no = c.refusal()"));
    assertEquals("nothing else acts on it", 2, rows.split("SusChipsView.Chip\\(", -1).length);
    String decline = asks.substring(asks.indexOf("private fun decline(c: AskCard)"), asks.indexOf("private fun undo("));
    assertTrue("Decline signs nothing", decline.contains("Circles.Write(\"POST\", Circles.DISMISS, body, c.ask(), \"\")") && !decline.contains("signed("));
  }

  // a card checked before the log verified says "checking", never "failed" (CardLoadingTest has the rule itself)
  // feature: asks.list
  @Test public void aCardNotCheckedYetSaysCheckingNotFailed () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    assertTrue("the list holds back cards not checked yet, and says so once", asks.contains("val unchecked = cards.filter { it.waitsForLog(SusCirclesStore.logFailure != null) }")
      && asks.contains("addCard(listOf(note(R.id.btn_suslikAsksCard, said(\"card.checking\").orEmpty())))") && asks.contains("if (c in unchecked) continue"));
    String preview = code(read(DIR.resolve("SusAskersController.kt")));
    int checking = preview.indexOf("if (c.waitsForLog(SusCirclesStore.logFailure != null))"), failed = preview.indexOf("cw.get(\"card.failed\")");
    assertTrue("the preview says checking before it could say failed", checking > 0 && checking < failed);
    String groups = read(Paths.get("src/main/java/me/jagajaga/suslik/core/circles/DigestGroups.java"));
    assertTrue("in no digest group", groups.contains("if (c.failure == AskCard.Failure.NO_LOG) continue;"));
  }

  // a fingerprint he cancelled says so, and leaves nothing marked sent, queued or still checking
  @Test public void aCancelledFingerprintIsSaidAndLeavesNothing () throws IOException {
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    String approve = store.substring(store.indexOf("private fun approve("), store.indexOf("fun signed("));
    assertTrue("a stopped prompt is said, then told", approve.replaceAll("\\s+", " ").contains("{ why -> sayStopped(ctx, why) stopped() }, done)"));
    assertTrue("a closed sheet too", approve.replaceAll("\\s+", " ").contains("{ sayStopped(ctx, SusApproverKey.Stop.CANCELLED) stopped() }, sign)"));
    assertTrue("both have words", store.contains("word(c, \"sign.keyGone\")") && store.contains("word(c, \"sign.cancelled\")"));
    String signed = store.substring(store.indexOf("fun signed("), store.indexOf("private fun prepare("));
    assertTrue("kept only once it is signed", signed.indexOf("box.add(") > signed.indexOf("{ sig ->"));
    String again = store.substring(store.indexOf("private fun signAndSend("), store.indexOf("fun resignQueued("));
    assertTrue("sent only once it is signed", again.indexOf("send(tdlib, s.method") > again.indexOf("{ sig ->") && again.indexOf("{ sig ->") > 0);
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    String edit = asks.substring(asks.indexOf("class SusAskEditController"));
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    assertTrue("Edit's Send waits for nothing once the card was read", edit.contains("sending = false") && !edit.contains("checking"));
    String own = base.substring(base.indexOf("protected fun sendOwn("), base.indexOf("protected fun signedChange("));
    assertTrue("his own words stop as he stops", own.contains("read = read, stopped = idle, done = {"));
  }

  // what waits is sent whatever is on screen: as the app starts, as he comes back to it, and as the network is back
  @Test public void whatWaitsIsSentWithNoScreenOpen () throws IOException {
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    String start = store.substring(store.indexOf("fun start("), store.indexOf("private var started"));
    assertTrue("coming back, and the network", start.contains("UI.addStateListener(foreground)") && start.contains("me.jagajaga.suslik.cache.SusNet.whenBack(::wake)"));
    assertTrue("as it starts", start.trim().endsWith("wake()\n  }"));
    assertTrue(store.contains("UI.StateListener { state -> if (state == UI.State.RESUMED) wake() }"));
    assertTrue("a cold start waits for its sign-in", start.contains("me.jagajaga.suslik.core.SusEngine.onEverySignIn { UI.post { outbox(app)?.signedIn() } }") && store.contains("UI.post { outbox(app)?.wake() }"));
    assertTrue("a sign-in is told by its login", store.contains("override fun signIn(): String? = if (current() != server) null else if (SusDemo.isActive) server else me.jagajaga.suslik.core.SusEngine.signIn()?.token"));
    assertTrue("signed out, the last server's queue still goes to the asker page", store.contains("val now = current() ?: return prefs(c).getString(\"outbox_server\", null)") && store.contains("val server = server(c) ?: return null"));
    assertTrue("the app calls it once", read(Paths.get("../app/src/main/java/org/thunderdog/challegram/MainActivity.java")).contains("SusCirclesStore.start("));
    assertTrue("kept in the app's files, synced, not in the trimmed page cache", store.contains("java.io.File(c.filesDir, \"circles-outbox-$server.json\")")
      && store.contains("android.util.AtomicFile(") && store.contains("file.finishWrite(out)") && !store.contains("SusCache.write(OLD_QUEUE_KEY"));
    // and the asker page gets it over TLS, from no redirect
    assertTrue("over TLS only", read(DIR.resolve("SusCirclesStore.kt")).contains(".url(\"https://$host${Circles.NARROW}\")"));
    assertTrue("nothing signed is sent on", store.contains("followRedirects(false)"));
    // a screen that opens is there to ask for a signature that waits
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    String focus = base.substring(base.indexOf("override fun onFocus("), base.indexOf("override fun onBlur("));
    assertTrue(focus.indexOf("SusCirclesStore.listener = this") > 0 && focus.indexOf("SusCirclesStore.listener = this") < focus.indexOf("outbox(context())?.wake()"));
  }

  // a recovery or device code gives the front desk away: no screenshot, no keyboard memory
  @Test public void aCodeIsKeptFromScreenshotsAndTheKeyboard () throws IOException {
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    String ask = base.substring(base.indexOf("protected fun askCode("), base.indexOf("protected open fun codeShown("));
    assertTrue("the field learns nothing", ask.contains("SusSecretsPage.secretField("));
    assertTrue("its dialog's own window", ask.contains("WindowManager.LayoutParams.FLAG_SECURE"));
    assertTrue("the page's window", base.contains("super.shouldDisallowScreenshots() || codeShown() &&"));
    for (String f : new String[] {"SusApproversController.kt", "SusCirclesEnrolController.kt"}) {
      String c = code(read(DIR.resolve(f)));
      assertTrue(f, c.contains("override fun codeShown(): Boolean ="));
      for (String call : calls(c, "ask(")) assertFalse(f + " asks for a code in a plain field: " + call, call.contains("Recovery.") || call.contains("Code"));
    }
  }

  // Undo is there for an answer not out yet, with or without a time; its line comes whole from Circles.decidedLine
  @Test public void undoNeedsNoTime () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    assertTrue(asks.contains("if (mayApprove() && decided != null && Circles.undoable(decided)) (said(\"takeBack\") ?: w(\"undo\"))") && asks.contains("c.answered() -> Circles.decidedLine(decided!!)"));
    for (Path p : screens()) assertFalse(p.getFileName() + " reads slot_at itself", code(read(p)).contains("slot_at"));
  }

  // a server line is shown through line() or Circles.filled, which show none with an unfilled {placeholder}
  static final Pattern RAW_LINE = Pattern.compile("(?:optString|getString)\\(\"(?:line|text|empty)\"");

  @Test public void noServerLineIsShownRaw () throws IOException {
    List<String> raw = new ArrayList<>();
    for (Path p : screens()) {
      String[] lines = code(read(p)).split("\n", -1);
      for (int i = 0; i < lines.length; i++) {
        boolean cast = lines[i].contains("[\"line\"] as? String") && !lines[i].contains("Circles.filled(");
        if (RAW_LINE.matcher(lines[i]).find() || cast) raw.add(p.getFileName() + ":" + (i + 1) + " " + lines[i].trim());
      }
    }
    assertTrue("shown with any {placeholder} it came with (use line()):\n" + String.join("\n", raw), raw.isEmpty());
    assertTrue("the scan sees one", RAW_LINE.matcher("text(a.optString(\"line\"))").find());
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    assertTrue("words are filled the same way", base.contains("return Circles.filled(template(key), *fill(args))") && base.contains("?.let { Circles.filled(it, *fill(args)) }"));
    List<String> templates = new ArrayList<>();
    for (Path p : screens()) for (String c : calls(code(read(p)), "template(")) if (!c.startsWith("(key")) templates.add(c);
    // device.passkey (Circles.deviceRow), and list.and, server's and app's: SettingsTimes.line fills its {a} and {b}
    assertEquals("a raw word is only for what fills it itself", List.of("(\"device.passkey\")", "(\"device.passkey\")", "(\"list.and\")", "(\"list.and\")"), templates);
  }

  /** Each call of [name] ("signedChange(") in [src]: its text from the parenthesis to the one that closes it. */
  static List<String> calls (String src, String name) {
    List<String> out = new ArrayList<>();
    for (int i = src.indexOf(name); i >= 0; i = src.indexOf(name, i + 1)) {
      if (i > 0 && Character.isJavaIdentifierPart(src.charAt(i - 1)) || src.substring(0, i).endsWith("fun ")) continue;
      int open = i + name.length() - 1, depth = 0, end = open;
      for (; end < src.length(); end++) {
        char ch = src.charAt(end);
        if (ch == '(') depth++;
        else if (ch == ')' && --depth == 0) break;
      }
      out.add(src.substring(open, Math.min(src.length(), end + 1)));
    }
    return out;
  }

  // a device row comes from Circles.deviceRow: its fingerprint never in the title
  @Test public void aDeviceRowIsTheOneFunctions () throws IOException {
    String askers = code(read(DIR.resolve("SusAskersController.kt")));
    assertTrue("the person page's device rows", askers.contains("Circles.deviceRow(template(\"device.passkey\")"));
    for (Path p : screens()) assertFalse(p.getFileName() + " shows a key hash itself", code(read(p)).contains("\"cred_sha256\").take("));
  }

  /** Once he answered, a card shows what he signed or says that this phone does not know it: nothing of the draft stands there as his answer. */
  // feature: asks.decide
  @Test public void anAnsweredCardShowsWhatHeSigned () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    String rows = asks.substring(asks.indexOf("private fun cardRows("), asks.indexOf("private fun actions(")).replaceAll("\\s+", " ");
    assertTrue("answered: on its way, or its decision waits here", rows.contains("val answered = c.answered() || SignedAnswers.deciding(c, waiting)")
      && rows.contains("val drafted = if (answered) mine?.drafted == true else true"));
    assertTrue("the draft, what he signed, or one plain line", rows.contains("if (!answered) rows += draftRows(c, person) else if (mine != null) rows += answerRows(mine, person, c)"
      + " else cw.said(\"answer.notHere\", \"device\", cw.said(if (UI.isTablet()) \"answer.onTablet\" else \"answer.onPhone\"))?.let { rows += note(R.id.btn_suslikAsksBody, it, payload = c) }"));
    assertTrue("the draft is what Suslik wrote, else the template's text", rows.contains("if (c.showsSuggestion(now())) return suggestionRows(c, c) val rows = ArrayList<ListItem>(answerRows(c, person, c))"));
    String[][] here = {{"en", "Answered. The text isn't on this phone.", "Answered. The text isn't on this tablet."}, {"ru", "Ответ дан. Текста нет на этом телефоне.", "Ответ дан. Текста нет на этом планшете."}};
    for (String[] l : here) {
      CircleWords w = CircleWords.of(l[0]);
      assertEquals(l[1], w.said("answer.notHere", "device", w.said("answer.onPhone")));
      assertEquals(l[2], w.said("answer.notHere", "device", w.said("answer.onTablet")));
    }
    for (String draft : new String[] {"if (drafted && c.readyCode in HELD_WHOLE", "if (drafted) warningRow(c, person)", "c.risks().filter { drafted && ",
      "if (drafted) c.widen()?.let"}) assertTrue("only with the draft: " + draft, rows.contains(draft));
    // what the template leaves out and where it was learned: only under the template (AskCard.showsTemplate), never
    // under the draft Suslik wrote that the card shows (review of suslik-mac #115)
    assertTrue("the template's own lines", rows.contains("val template = c.showsTemplate(answered, mine?.drafted == true, now())")
      && rows.contains("if (template) rows += leftOutRows(c, mine)") && rows.contains("if (template) (c.item[\"learned\"]"));
    // each of them stands there once: none is drawn a second time without its condition
    for (String once : new String[] {"answerRows(c,", "leftOutRows(", "warningRow(", "c.risks()", "c.widen()", "\"learned\""}) assertEquals(once, 2, rows.split(Pattern.quote(once), -1).length);
    assertFalse("the draft's text is drawn by answerRows alone", rows.contains("c.bodyText()") || rows.contains("c.preview()"));
    for (Path p : screens()) assertFalse(p.getFileName() + " offers the draft's days to a calendar", code(read(p)).contains("calendar.add") || code(read(p)).contains("CalendarContract"));
    String base = code(read(DIR.resolve("SusCirclesBase.kt"))).replaceAll("\\s+", " ");
    assertTrue("his text under the same label, with its own preview", base.contains("List<ListItem> = textRows(a.text, a.preview, person, payload)"));
    assertTrue("the parts he left out, not the draft's", base.contains("if (signed == null) it[\"status\"] != \"draft\" else signed.leftOut.contains(it[\"n\"] as? Long)"));
  }

  /** A notice about somebody's question has no Reply: what he types there goes to his own Suslik, never to the one who asked. */
  // feature: asks.list
  @Test public void aNoticeAboutAQuestionHasNoReply () throws IOException {
    String inbox = code(read(Paths.get("../app/src/main/java/me/jagajaga/suslik/inbox/SusInbox.kt")));
    assertTrue(inbox.contains("if (item.kind != \"asks\") b.addAction(SusNotificationActions.inboxReply(context, item.id, nid))"));
    assertEquals("the one place that offers it", 2, inbox.split("inboxReply\\(", -1).length);
  }

  /** The buttons of an open card go by what can be done, never by its reason: one this version does not know hides none. */
  // feature: asks.decide, asks.dismiss
  @Test public void anUnknownReasonHidesNoButton () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    String buttons = asks.substring(asks.indexOf("private fun actions("), asks.indexOf("private fun decline(): String?"));
    // only the reasons it knows add or swap a chip: a phone to confirm, a hold, a suspension
    String known = buttons.replace("c.readyCode == \"unconfirmed\" ->", "").replace("c.readyCode !in HELD_WHOLE && c.readyCode != \"hold\" ->", "")
      .replace("if (c.readyCode == \"suspended\")", "");
    assertFalse(known.contains("readyCode") || known.contains("reason"));
    assertTrue("Edit, always", buttons.contains("\n    (said(\"suggestion.edit\") ?: w(\"edit\"))?.let { add("));
    assertTrue("Decline, always", buttons.contains("\n    decline()?.let { add("));
    assertFalse("no More, no Later", asks.contains("w(\"more\")") || asks.contains("w(\"later\")") || asks.contains("private fun more("));
  }

  /** Several notices about questions fold into one line of ours, which opens Asks and goes with the last of them. */
  // feature: asks.list
  @Test public void noticesAboutQuestionsFoldIntoOneThatOpensAsks () throws IOException {
    String inbox = code(read(Paths.get("../app/src/main/java/me/jagajaga/suslik/inbox/SusInbox.kt"))).replaceAll("\\s+", " ");
    assertTrue("only they", inbox.contains("if (item.kind != \"asks\") b.addAction(SusNotificationActions.inboxReply(context, item.id, nid)) else b.setGroup(ASKS_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)"));
    assertTrue(inbox.contains("if (item.kind == \"asks\") nm.notify(NOTIFICATION_TAG, ASKS_SUMMARY, asksSummary(context))"));
    String line = inbox.substring(inbox.indexOf("private fun asksSummary("), inbox.indexOf("fun onArrived("));
    assertTrue("silent: the notices make the sound", line.contains(".setGroup(ASKS_GROUP).setGroupSummary(true).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)"));
    assertTrue("opens Asks, and the notices go with it", line.contains("SusLinks.intent(context, SusLink.asks(), SusEngine.signIn()?.id)") && line.contains(".setAutoCancel(true)"));
    assertTrue("never left alone", inbox.contains("if (nm.activeNotifications.none { it.notification.group == ASKS_GROUP && it.id != ASKS_SUMMARY && it.id != gone }) nm.cancel(NOTIFICATION_TAG, ASKS_SUMMARY)"));
  }

  /** The sheet read before the fingerprint: Cancel in his language, and a long action never under Cancel. */
  // feature: asks.decide
  @Test public void theSignSheetsButtonsReadInHisLanguageApart () throws IOException {
    assertTrue(code(read(DIR.resolve("SusSignSheet.kt"))).contains("cancel(c.context())?.let { b.setCancelStr(it) }"));
    String tgx = code(read(DIR.resolve("../../../../org/thunderdog/challegram/navigation/ViewController.java"))).replaceAll("\\s+", " ");
    assertTrue(tgx.contains("int room = getMeasuredWidth() - getPaddingLeft() - getPaddingRight() - cancel.getMeasuredWidth(); if (room > 0 && done.getMeasuredWidth() > room) { done.measure(MeasureSpec.makeMeasureSpec(room, MeasureSpec.EXACTLY),"));
  }

  /** The parts an answer leaves out: a row for each kind of question, its lines as core words them, each with its day. */
  // feature: asks.list
  @Test public void leftOutPartsAreOneRowForEachKind () throws IOException {
    String base = code(read(DIR.resolve("SusCirclesBase.kt"))).replaceAll("\\s+", " ");
    assertTrue(base.contains(".map { (title, lines) -> note(R.id.btn_suslikAsksPart, listOfNotNull(title, lines).joinToString(\"\\n\")) }"));
    for (Path p : screens()) assertFalse(p.getFileName() + " draws a row of its own for a part", code(read(p)).contains("cw.reason(p["));
  }

  /** A person on hold: the card says so and why in one line, and More releases it by the existing record, whichever way the card says it. */
  // feature: asks.release_hold
  @Test public void aHeldPersonsCardSaysWhyAndOffersTheRelease () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt"))).replaceAll("\\s+", " ");
    String base = code(read(DIR.resolve("SusCirclesBase.kt"))).replaceAll("\\s+", " ");
    assertTrue("the hold is said once, on top", base.contains("cw.leftOut(c.parts().filter { if (signed == null) it[\"status\"] != \"draft\" else signed.leftOut.contains(it[\"n\"] as? Long) }, c.readyCode == \"hold\", personName(c.person()))"));
    assertTrue("core says when, and the release is a chip of the card", asks.contains("if (c.holdToRelease()) w(\"releaseHold\")?.let { add(SusChipsView.Chip(R.drawable.baseline_undo_24, it) to { releaseHold(c) }) }"));
    assertFalse("core says when", asks.contains("== \"hold\" })"));
    assertTrue("the record it always was", asks.contains("save(w(\"releaseHold\") ?: \"\", Save.releaseHold(l, c.ask(), c.person()))"));
  }

  /** What the server says besides the cards is said on the page it belongs to: a person's other questions, their hold, a late job. */
  // feature: asks.list, people.asks_history, circles.settings
  @Test public void whatHoldsAnswersBackIsSaid () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt"))), person = code(read(DIR.resolve("SusAskersController.kt"))), page = code(read(DIR.resolve("SusCirclesController.kt")));
    assertTrue("their other questions open, as they came", asks.contains("R.id.btn_suslikAsksCollapsed -> ((payload(v.tag as? ListItem) as? JSONObject)?.opt(\"person\") as? String)?.let { navigateTo(SusAskerHistoryController(context(), tdlib, it)) }"));
    assertTrue("on hold, first on their page", person.contains("addCard(listOfNotNull(\n      if (me()?.optBoolean(\"held\") == true) cw.said(\"hold.line\")?.let { note("));
    String late = page.substring(page.indexOf("private fun MutableList<ListItem>.lateJobs("), page.indexOf("private var othersSignedIn"));
    assertTrue("only a late one, in the server's words, as text", late.contains(".filter { it.optString(\"state\") == \"late\" }") && late.contains("if (late.isEmpty()) return") && late.contains("textBlock(R.id.btn_suslikCirclesLate, null, it.optString(\"name\"), line(it, \"line\")"));
    assertTrue(page.contains("    lateJobs(st.optJSONArray(\"jobs\"))\n"));
  }

  /** Every way he answers keeps its text on this phone, once it is signed; the server's word that it took it is kept with or without a screen. */
  // feature: asks.decide
  @Test public void everyAnswerHeSignsIsKept () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt"))).replaceAll("\\s+", " ");
    String[] ways = asks.split("\"POST\", Circles\\.DECISIONS,", -1);
    assertEquals("Send, the sheet, the batch", 4, ways.length);
    String own = code(read(DIR.resolve("SusCirclesBase.kt"))).replaceAll("\\s+", " ");
    assertTrue("his own words (Edit, and what Suslik wrote)", own.contains("= signed(w(\"send\") ?: \"\", \"POST\", Circles.DECISIONS, card.ask(), read = read, stopped = idle, done = { json -> SusCirclesStore.keepSigned(context(), listOf(card), listOf(send)) sent(json) }) { it.decision(card, send) }"));
    assertTrue("what Suslik wrote, and Edit, go as his own words", asks.contains("sendOwn(c, send, SusCirclesStore.Read.ON_PAGE) { json -> decided(json, c, send) }")
      && asks.contains("sendOwn(card, s, if (addSentence) SusCirclesStore.Read.SHEET else SusCirclesStore.Read.FITS) { navigateBack() }"));
    for (int i = 1; i < ways.length; i++) {
      String done = ways[i].substring(ways[i].indexOf("done = {"), ways[i].indexOf("it.decision"));
      assertTrue(i + ": " + done, done.contains("SusCirclesStore.keepSigned(context(), ") || done.contains("decided(json, c, "));
    }
    assertTrue("Send signs cardSend's", asks.contains("val send = c.cardSend(now()) ?: return if (send.kind == \"owner\") sendOwn(c, send, SusCirclesStore.Read.ON_PAGE) { json -> decided(json, c, send) } else signed(w(\"send\") ?: \"\", \"POST\", Circles.DECISIONS, c.ask(), read = SusCirclesStore.Read.ON_PAGE, done = { json -> decided(json, c, send) }) { it.decision(c, send) }"));
    assertTrue("the sheet's own text", asks.contains("decided(json, c, send) }) { it.decision(c, send) }"));
    assertTrue("before the card is drawn again", asks.contains("private fun decided(json: String?, c: AskCard, send: AskCard.Send) { SusCirclesStore.keepSigned(context(), listOf(c), listOf(send))"));
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    String said = store.substring(store.indexOf("fun sayUnsent("), store.indexOf("private var own:"));
    assertTrue(said.contains("if (signedAnswers(c).answered(w, json)) keepSignedAnswers(c)"));
    assertTrue("with no screen", store.contains("starter?.let { sayUnsent(it, w, json) }"));
    assertTrue("on one", code(read(DIR.resolve("SusCirclesBase.kt"))).contains("SusCirclesStore.sayUnsent(context(), w, json)"));
    assertTrue("in the app's files, gone with the account", store.contains("java.io.File(c.filesDir, \"circles-signed-$server.json\")")
      && store.contains("server(c)?.let { ownFile(c, it).delete(); signedFile(c, it).delete() }") && store.split("answersSigned = null", -1).length == 3);
  }

  @Test public void theScanSeesWhatItBans () {
    assertFalse(ownWords("x.kt", "addNote(\"Nothing to check here.\")").isEmpty());
    assertFalse(ownWords("x.kt", "button(R.id.x, 0, \"Save\")").isEmpty());
    assertTrue(ownWords("x.kt", "w(\"sendReady\", \"n\" to n)").isEmpty());
    assertTrue(ownWords("x.kt", "joinToString(\" · \")").isEmpty());
    assertTrue(ownWords("x.kt", "// Send the ready ones").isEmpty());
    assertTrue(ownWords("x.kt", "KeyStore.getInstance(\"AndroidKeyStore\")").isEmpty());
    assertTrue(OWN_LOOK.matcher("val c = 0xFF22B3A0.toInt()").find());
  }

  /**
   * Every code or number a circles screen shows to write down, compare or pass on is a text block with the one Copy
   * chip in its card (copyRow, whose chip copies by itself): the recovery code and a device's one-time code as secrets
   * (sensitive, off the clipboard after a minute), the set-up's number as it is, also in Settings. No screen builds a
   * copy row or a clip of its own.
   */
  // feature: approvers.manage, approvers.recovery
  @Test public void eachShownCodeCanBeCopied () throws IOException {
    java.util.Map<String, String> rows = new java.util.LinkedHashMap<>();
    rows.put("SusCirclesEnrolController.kt:textBlock(R.id.btn_suslikEnrolDeviceCode, null, Proto.codeLines(code),", "copyRow(code, secret = true)");
    rows.put("SusCirclesEnrolController.kt:textBlock(R.id.btn_suslikEnrolFingerprint", "copyRow(fp, secret = false)");
    rows.put("SusCirclesController.kt:textBlock(R.id.btn_suslikCirclesSetUpNumber", "copyRow(n, secret = false)");
    for (java.util.Map.Entry<String, String> e : rows.entrySet()) {
      String file = e.getKey().substring(0, e.getKey().indexOf(':')), row = e.getKey().substring(file.length() + 1);
      String c = code(read(DIR.resolve(file)));
      int at = c.indexOf(row);
      assertTrue(file + " shows " + row, at >= 0);
      String card = calls(c.substring(c.lastIndexOf("addCard(", at)), "addCard(").get(0);
      assertTrue(file + ": the card of " + row.trim() + " has " + e.getValue() + ":\n" + card, card.contains(e.getValue()));
    }
    // the chip copies by itself: one action for every Copy, and no screen's click handler of its own for it
    String copyBase = code(read(DIR.resolve("SusCirclesBase.kt")));
    assertTrue(copyBase.contains("chipsRow(R.id.btn_suslikCirclesCopy, Chips(listOf(SusChipsView.Chip(R.drawable.baseline_content_copy_24, label) to { copy(text, secret, said) })))")
      && copyBase.contains("if (!SusCodeClip.copy(context(), text, secret)) return"));
    // what is shown is what is copied: the row's title and the copy are the same value
    String enrol = code(read(DIR.resolve("SusCirclesEnrolController.kt")));
    assertTrue(enrol.contains("val code = Proto.groupedCode(setUp.code().orEmpty())") && enrol.contains("val fp = Proto.shortFingerprint(setUp.fingerprint().orEmpty())"));
    // a recovery code (set-up's, a new one's) is the one code card: its characters as copied, drawn in rows with no lone
    // character, the Copy chip in the same card; the set-up number is the pin's own
    assertTrue(copyBase.contains("addCard(listOfNotNull(textBlock(id, label, Proto.codeLines(code), note, wide = true, style = SusTextBlock.Style.CODE), copyRow(code, secret, said)))"));
    assertTrue("both recovery codes through the one page", copyBase.contains("addCodeCard(codeId, said(\"recovery.label\"), code, said = cw.get(\"recoveryCopied\"))")
      && enrol.contains("addRecoveryCode(R.id.btn_suslikEnrolCode,") && code(read(DIR.resolve("SusApproversController.kt"))).contains("addRecoveryCode(R.id.btn_suslikApproversCode,"));
    assertTrue(code(read(DIR.resolve("SusCirclesController.kt"))).contains("SusCirclesStore.pinned(context())?.let { Proto.shortFingerprint(it) }?.let { n ->"));
    for (Path p : screens()) {
      String c = code(read(p)), f = p.getFileName().toString();
      if (!f.equals("SusCirclesBase.kt")) assertFalse(f + " builds a copy row of its own", c.contains("baseline_content_copy_24") || c.contains("btn_suslikCirclesCopy,"));
      if (!f.equals("SusCodeClip.kt")) assertFalse(f + " puts a clip of its own", c.contains("setPrimaryClip") || c.contains("ClipData"));
      assertFalse(f + " acts on the Copy chip's row itself", c.contains("R.id.btn_suslikCirclesCopy ->"));
    }
    String clip = code(read(DIR.resolve("SusCodeClip.kt")));
    assertTrue("a secret is marked sensitive", clip.contains("ClipDescription.EXTRA_IS_SENSITIVE") && clip.contains("if (secret &&"));
    assertTrue("taken off after the minute, only while it is still there", clip.contains("UI.post(check, CodeClip.CLEAR_AFTER_MS)") && clip.contains("if (!CodeClip.holds(now, text)) return"));
    assertEquals(60_000, CodeClip.CLEAR_AFTER_MS);
    for (String lang : new String[] {"en", "ru"}) for (String k : new String[] {"copy", "copied", "recoveryCopied"}) assertTrue(lang + ":" + k, CircleWords.of(lang).has(k));
    assertEquals("Copied. Paste it into your password manager.", CircleWords.of("en").get("recoveryCopied"));
  }

  /**
   * The one-tap set-up (designs 02, 05, 03, 06; the owner's decisions of 2026-12-17): offered only where the server takes
   * it, his tap the only trust, the recovery code never typed back (Copy, his tick, then Continue), each line of the save
   * true when it is drawn, and his name prefilled from where it came, said so, with no contacts permission.
   */
  // feature: approvers.manage, approvers.recovery
  @Test public void theOneTapSetUp () throws IOException {
    String circles = code(read(DIR.resolve("SusCirclesController.kt"))), enrol = code(read(DIR.resolve("SusCirclesEnrolController.kt")));
    String setUp = code(read(Paths.get("src/main/java/me/jagajaga/suslik/core/circles/SetUp.java")));
    // 02: only on SetUp.oneTap, with the server's own line on what the tap trusts before the tap
    assertTrue(circles.contains("if (oneTap()) start() else {") && circles.contains("private fun oneTap(): Boolean = genesis?.let { g -> SetUp.oneTap(g) } == true"));
    String start = circles.substring(circles.indexOf("private fun MutableList<ListItem>.start()"), circles.indexOf("private fun oneTap()"));
    assertTrue("the server's line, then the tap", start.indexOf("text(line(g, \"text\"))") > 0 && start.indexOf("text(line(g, \"text\"))") < start.indexOf("R.id.btn_suslikCirclesTurnOn"));
    assertTrue(circles.contains("R.id.btn_suslikCirclesTurnOn -> navigateTo(SusCirclesEnrolController(context(), tdlib, oneTap = true))"));
    // the tap trusts the keys once; keys that change after it ask him again (SetUp's TOFU step, its own page)
    assertTrue(enrol.contains("SetUp.Step.TOFU -> if (oneTap && !trustTaken) {\n        trustTaken = true\n        return fresh { setUp.trust() }"));
    assertTrue(enrol.contains("SetUp.Step.TOFU -> if (trustTaken && !busy) return false"));
    // the code's key at its real cost, but in the demo (whose emulator would take minutes over it)
    assertTrue(enrol.contains("keys({ if (SusDemo.isActive) me.jagajaga.suslik.core.circles.DemoCircles.setUpMaterial() else Enrolment.material() })"));
    for (Path p : screens()) if (!p.endsWith("SusCirclesEnrolController.kt")) assertFalse(p.getFileName() + " makes the demo's keys", code(read(p)).contains("setUpMaterial("));
    // while they are made: said, turning only while it runs
    assertTrue(enrol.contains("SetUp.Step.MAKING -> if (busy) {\n        said(\"setup.key.making\")"));
    // 05: never typed back, anywhere; Continue acts only once he ticked, and is plainly off until then
    assertFalse(setUp.contains("typedBack"));
    for (Path p : screens()) assertFalse(p.getFileName() + " has a code typed back", code(read(p)).contains("typedBack") || code(read(p)).contains("recoveryTypeBack"));
    assertTrue(enrol.contains("R.id.btn_suslikEnrolContinue -> if (savedIt && setUp.saved()) next()"));
    assertTrue(enrol.contains("R.id.btn_suslikEnrolSaved -> {\n        savedIt = !savedIt"));
    assertTrue(enrol.contains("addRecoveryCode(R.id.btn_suslikEnrolCode, R.id.btn_suslikEnrolSaved, R.id.btn_suslikEnrolContinue, code, savedIt)"));
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    assertTrue(base.contains("said(\"recovery.continue\")?.let { addCard(listOf(button(continueId, R.drawable.baseline_check_24, it, SusMemoryRows.GREEN, enabled = saved))) }"));
    // an off button is the one component: its own icon and text, both dimmed, on a dimmed tile (never an empty tile, the
    // review of #67's set-up screen); no screen dims one its own way
    assertTrue(base.contains("ListItem(ListItem.TYPE_SETTING, id, icon, label, false).setData(if (enabled) Tile(tile, payload) else Tile(OFF_TILE, payload, off = true))"));
    assertFalse("no off button is an empty tile", base.contains("suslik_blank_24"));
    String setting = code(read(Paths.get("../app/src/main/java/org/thunderdog/challegram/component/base/SettingView.java")));
    assertTrue("the off row's icon in the text colour at the text's alpha",
      setting.contains("Paint tilePaint = disabledAlpha != -1f && isEnabled.getFloatValue() < .5f ? PorterDuffPaint.get(ColorId.text, disabledAlpha) : PorterDuffPaint.get(ColorId.white, iconAlpha);")
      && setting.contains("Drawables.draw(c, icon, x, y, tile ? tilePaint :"));
    assertTrue("drawn off, and on again when recycled", base.contains("if (t?.off == true) {\n          view.setDisabledAlpha(OFF_TEXT_ALPHA)\n          view.setEnabled(false)")
      && base.contains("view.setDisabledAlpha(-1f)\n    view.setEnabled(true)"));
    for (Path p : screens()) if (!p.endsWith("SusCirclesBase.kt")) {
      String c = code(read(p));
      assertFalse(p.getFileName() + " dims a button its own way", c.contains("ColorId.textLight") || c.contains("ColorId.textPlaceholder") || c.contains("OFF_TILE")
        || c.contains("setDisabledAlpha(")
        || c.contains("else SusMemoryRows.GREY)"));
    }
    assertTrue(code(read(DIR.resolve("SusOwnerHomeController.kt"))).contains("button(R.id.btn_suslikOwnerSave, R.drawable.baseline_check_24, save, SusMemoryRows.GREEN, enabled = on)"));
    assertTrue("only the demo's capture ticks for him", enrol.contains("SetUp.Step.CODE -> if (demo == \"saving\") {\n        savedIt = true"));
    // 03: a line ticked only once it happened, turning only while the request or the server's reading is open
    String turning = enrol.substring(enrol.indexOf("private fun MutableList<ListItem>.turningRows()"), enrol.indexOf("override fun onClick("));
    assertTrue(turning.contains("val going = busy || setUp.step() == SetUp.Step.SENT") && turning.contains("val keyMade = SusApproverKey.keyId() != null"));
    assertTrue(turning.contains("step = if (keyMade) SusTextBlock.Step.DONE else SusTextBlock.Step.BUSY"));
    assertTrue(turning.contains("done -> said(\"setup.saved\")?.let { textBlock(R.id.btn_suslikEnrolStep, null, it, step = SusTextBlock.Step.DONE, number = 3) }")
      && turning.contains("going -> said(\"setup.saving\")?.let { textBlock(R.id.btn_suslikEnrolStep, null, it, said(\"setup.saving.note\"), step = SusTextBlock.Step.BUSY, number = 3) }")
      && turning.contains("step = SusTextBlock.Step.NOW, number = 3)"));
    assertTrue("Try again only when nothing is going", turning.contains("if (!going && !done) said(\"setup.tryAgain\")"));
    // 06: the name says where it came from only while it is that
    String home = code(read(DIR.resolve("SusOwnerHomeController.kt")));
    assertTrue(home.contains("from == From.SUSLIK && name.stringValue == filledFrom -> said(\"you.fromSuslik\")")
      && home.contains("from == From.CONTACTS && name.stringValue == filledFrom -> said(\"you.fromContacts\")") && home.contains("else -> said(\"you.typeIt\")"));
    assertTrue("the system's picker, no permission", home.contains("android.content.Intent(android.content.Intent.ACTION_PICK, android.provider.ContactsContract.Contacts.CONTENT_URI)"));
    String manifest = new String(java.nio.file.Files.readAllBytes(Paths.get("../app/src/main/AndroidManifest.xml")), java.nio.charset.StandardCharsets.UTF_8);
    assertTrue("the app reads no contacts", manifest.contains("<uses-permission android:name=\"android.permission.READ_CONTACTS\" tools:node=\"remove\" />"));
    // the set-up number in Settings, to compare with the server's whenever he likes
    assertTrue(circles.contains("textBlock(R.id.btn_suslikCirclesSetUpNumber, said(\"setupNumber\"), n, said(\"setupNumber.note\"), wide = true, style = SusTextBlock.Style.CODE)"));
  }

  /**
   * Tile rows still standing for text that does nothing, each until the PR that redraws its screen makes it a text
   * block or gives it its action (design §7: A3 the Questions tab, A4 Circles and people, A6 the set-up, A7 settings).
   * The list only shrinks: an id that gets its action, or is no longer drawn, must come off it.
   */
  static final java.util.Map<String, String> STATIC_TILE_ROWS_LEFT = new java.util.TreeMap<>();
  static {
    // the sheet read before the fingerprint (SusSignSheet) is Telegram X's own option sheet: its rows go with it
    STATIC_TILE_ROWS_LEFT.put("btn_suslikSignLine", "A3");
    for (String id : new String[] {"btn_suslikAskerHistoryItem", "btn_suslikContourName"}) STATIC_TILE_ROWS_LEFT.put(id, "A4");
    // the outbox's rows (what is on its way) stand on every circles page, with their chips: their own change
    STATIC_TILE_ROWS_LEFT.put("btn_suslikCirclesNarrow", "A7");
  }

  static final List<String> TILE_ROW_MAKERS = List.of("row", "button", "toggle", "SusMemoryRows\\.row");

  /**
   * The helpers that hand an Int they are given to a tile row as its id (foreign(id, …) drew one, whatever its
   * parameter is called): a row made through them is one too, and so is one made through a helper that calls them.
   */
  static List<String> tileRowMakers (String src) {
    List<String> out = new ArrayList<>(TILE_ROW_MAKERS);
    Pattern fun = Pattern.compile("(?m)^( *)(?:[a-z]+ )*fun (\\w+)\\(\\s*(\\w+): Int\\b");
    for (boolean more = true; more; ) {
      more = false;
      Matcher f = fun.matcher(src);
      while (f.find()) {
        if (out.contains(f.group(2))) continue;
        // its body: up to the next line written no deeper than the fun itself (its closing brace, or the next member)
        Matcher end = Pattern.compile("\n {0," + f.group(1).length() + "}\\S").matcher(src);
        String body = src.substring(f.end(), end.find(f.end()) ? end.start() : src.length());
        if (Pattern.compile("(?<![\\w.])(?:" + String.join("|", out) + ")\\(\\s*" + Pattern.quote(f.group(3)) + "\\s*,").matcher(body).find()) {
          out.add(f.group(2));
          more = true;
        }
      }
    }
    return out;
  }

  /** A tile row made with its id written out (R.id.x) or held in a name first (val x = R.id.x; row(x, …)). */
  static Pattern tileRow (List<String> makers) {
    return Pattern.compile("(?<![\\w.])(?:" + String.join("|", makers) + ")\\(\\s*(?:R\\.id\\.(\\w+)|(\\w+)\\s*,)");
  }

  static final Pattern ID_HELD = Pattern.compile("\\b(?:val|var) (\\w+)(?:\\s*:\\s*Int)?\\s*=\\s*R\\.id\\.(\\w+)\\b");

  /** The bodies of the screens' click handlers (override fun onClick(v: View) { … }), by their braces. */
  static String clickBodies (List<String> sources) {
    StringBuilder out = new StringBuilder();
    Pattern head = Pattern.compile("override fun onClick\\(\\w+: View\\)\\s*\\{");
    for (String c : sources) {
      Matcher m = head.matcher(c);
      while (m.find()) {
        int depth = 1, i = m.end();
        for (; i < c.length() && depth > 0; i++) {
          if (c.charAt(i) == '{') depth++;
          else if (c.charAt(i) == '}') depth--;
        }
        out.append(c, m.end(), i).append('\n');
      }
    }
    return out.toString();
  }

  /**
   * Whether a tap on [id] does something: a branch for it, or a test of the tapped view's id against it, inside a
   * click handler's body ([clicks]); the same words in any other `when` or test act on no tap.
   */
  static boolean acted (String clicks, String id) {
    String q = "R\\.id\\." + Pattern.quote(id) + "\\b";
    return Pattern.compile(q + "\\s*->|" + q + "\\s*,[^\\n]*->|[=!]=\\s*" + q + "|" + q + "\\s*[=!]=").matcher(clicks).find();
  }

  /** The tile rows the circles screens draw that no tap acts on, by id. */
  static java.util.Set<String> deadTileRows (List<String> sources, List<String> makers) {
    String clicks = clickBodies(sources);
    java.util.Set<String> dead = new java.util.TreeSet<>();
    Pattern rows = tileRow(makers);
    for (String c : sources) {
      java.util.Map<String, String> held = new java.util.HashMap<>();
      Matcher h = ID_HELD.matcher(c);
      while (h.find()) held.put(h.group(1), h.group(2));
      Matcher m = rows.matcher(c);
      while (m.find()) {
        String id = m.group(1) != null ? m.group(1) : held.get(m.group(2));
        if (id != null && !acted(clicks, id)) dead.add(id);
      }
    }
    return dead;
  }

  /**
   * Design rule R2 / R3 (docs: the owner's circles design, 2026-12-19): in the app a tile row reads as a button, so a
   * circles screen draws one only for an action, and shows text that does nothing only as the text block
   * (SusCirclesBase.textBlock, ui/SusTextBlock: a grey label over the text at the card's text column, no tap). Cards
   * and chips are the app's own (SusList's addCard, ui/SusChipsView with its one filled primary chip): no screen builds
   * a row, a card, a chip or a text of its own.
   */
  // feature: asks.list, circles.edit
  @Test public void tileRowsActAndTextIsAText () throws IOException {
    List<String> sources = new ArrayList<>();
    for (Path p : screens()) sources.add(code(read(p)));
    java.util.Set<String> dead = deadTileRows(sources, tileRowMakers(String.join("\n", sources)));
    java.util.Set<String> fresh = new java.util.TreeSet<>(dead);
    fresh.removeAll(STATIC_TILE_ROWS_LEFT.keySet());
    assertTrue("a tile row that no tap acts on (static text is a textBlock; an action needs its click):\n" + String.join("\n", fresh), fresh.isEmpty());
    java.util.Set<String> gone = new java.util.TreeSet<>(STATIC_TILE_ROWS_LEFT.keySet());
    gone.removeAll(dead);
    assertTrue("off the list of static tile rows left (it acts now, or is drawn no more):\n" + String.join("\n", gone), gone.isEmpty());

    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    for (Path p : screens()) {
      String c = code(read(p)), f = p.getFileName().toString();
      // rows, cards, chips and text come from the base's helpers only
      if (!f.equals("SusCirclesBase.kt")) {
        assertFalse(f + " builds a setting or info row of its own", c.matches("(?s).*ListItem\\.TYPE_(SETTING|RADIO_SETTING|INFO|INFO_MULTILINE|INFO_SETTING|VALUED_SETTING\\w*)\\b.*"));
        assertFalse(f + " makes its own chips or text block view", c.contains("SusChipsView(") || c.contains("SusTextBlock("));
        assertFalse(f + " opens or closes a card of its own", c.contains("TYPE_SHADOW_TOP") || c.contains("TYPE_SHADOW_BOTTOM"));
      }
      assertFalse(f + " draws for itself", c.matches("(?s).*(\\bonDraw\\(|\\bCanvas\\b|drawRoundRect|drawText\\(|:\\s*(android\\.view\\.)?View\\().*"));
      assertFalse(f + " shows text in a description row inside a card", c.matches("(?s).*\\bTYPE_DESCRIPTION\\b.*"));
    }
    assertTrue("the base's text block is the app's", base.contains("ListItem(ROW_TEXT, id).setData(Text(SusTextBlock.Block(label, text, note, labelTone, noteTone, step, number, quoted, wide, style, icon), payload))")
      && base.contains("SusTextBlock(context()).also {"));
    assertTrue("a block's text is at the card's text column, or its inset with no icon column", base.contains("SusTextBlock.Block(label, text, note, labelTone, noteTone, step, number, quoted, wide, style, icon)"));
    // someone else's words never read as the app speaking (design 07, §15.1): "{person} asks" over them, and the quote mark beside them
    assertTrue("a question is text, not a row, under whose words it is, quoted",
      base.contains("return textBlock(id, said(if (asked) \"card.asked\" else \"card.asks\", \"person\" to firstName(asker)), shown, lines, payload = payload, quoted = true)"));
    for (Path p : screens()) {
      Matcher q = Pattern.compile("(?<![\\w.])foreign\\(([^\\n]*)").matcher(code(read(p)));
      while (q.find()) if (!q.group(1).startsWith("id: Int")) assertTrue(p.getFileName() + " gives an asker's words with no asker: foreign(" + q.group(1),
        q.group(1).matches("R\\.id\\.\\w+, (person|personName\\([^)]*\\)\\)), .*"));
    }
    assertTrue("an answer is text under its label", base.contains("rows += textBlock(R.id.btn_suslikAsksBody, w(\"askerWillSee\", \"person\" to person), text, payload = payload)"));
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    assertTrue("Send is the card's primary chip", asks.contains("SusChipsView.Chip(R.drawable.baseline_send_24, it, off = off, primary = true)"));
    // Confirm it's {person} (and nothing after it), or Send (what Suslik wrote or the template, as cardSend has it): one on a card
    String chooser = asks.substring(asks.indexOf("private fun actions("), asks.indexOf("(said(\"suggestion.edit\")"));
    assertEquals("one primary chip on the asks card", 3, chooser.split("primary = true", -1).length);
    // a phone to confirm is a card of its own on top, with its own one primary chip (ConfirmPhoneScreensGuardTest), and
    // the cards that place someone in a circle have theirs (CircleSetsScreensGuardTest)
    String cards = asks.substring(0, asks.indexOf("private fun firstAsks(")) + asks.substring(asks.indexOf("private fun chooseCircles("), asks.indexOf("private fun toConfirm("))
      + asks.substring(asks.indexOf("fun demoScrollToHeld("));
    assertEquals("all of them in the when", chooser.split("primary = true", -1).length, cards.split("primary = true", -1).length);
    // Confirm it's {person} alone on a card from a phone not confirmed (its branch returns), else Send as cardSend has it
    int back = chooser.indexOf("return@buildList");
    assertEquals(2, chooser.substring(0, back).split("primary = true", -1).length);
    int send = chooser.indexOf("if (c.cardSend(now()) != null)");
    assertTrue(send > back && send < chooser.indexOf("primary = true", back));

    // the components themselves: static text with no tap, and the chips filling only one primary chip
    String block = code(read(DIR.resolve("../ui/SusTextBlock.kt")));
    assertTrue("the text block is not tappable", block.contains("isClickable = false") && !block.contains("setOnClickListener") && !block.contains("onTouchEvent"));
    assertTrue("at the card's text column", block.contains("const val TEXT_COLUMN = 73f"));
    // a code is drawn as written too: its groups are what he copies
    assertTrue("a quoted text has its quote mark, and is drawn as written", block.contains("if (b.quoted) drawMark(c, R.drawable.baseline_format_quote_close_24, textTop, rtl)")
      && block.contains("R.drawable.baseline_format_quote_close_24") && block.contains("if (b.quoted || style == Style.CODE) it else me.jagajaga.suslik.core.MemorySources.note(it)"));
    // an icon in a text block is the quote mark's grey mark in the icon column (no tile: it reads as no button), and an
    // invite's state has one, like the rows under it (review of #78: "Joined on …" left a hole in that column)
    assertTrue(block.contains("else if (b.icon != 0 && !b.wide) drawMark(c, b.icon, textTop, rtl)") && block.contains("Paints.getPorterDuffPaint(Theme.getColor(ColorId.textLight))"));
    assertTrue(code(read(DIR.resolve("SusAskersController.kt"))).contains("rows += textBlock(R.id.btn_suslikAskerInvite, null, inviteLine(inv), "));
    assertTrue(code(read(DIR.resolve("SusAskersController.kt"))).contains(", payload = inv, icon = icon)"));
    String chips = code(read(DIR.resolve("../ui/SusChipsView.kt")));
    assertTrue("only a row's first primary chip is filled", chips.contains("val firstPrimary = chips.indexOfFirst { it.primary }") && chips.contains("val primary = i == firstPrimary"));
    // a chip is a 48 dp target for a finger, and a button of its own for TalkBack
    // ChipTargetsTest: every chip in every wrapped row is a 48 dp target
    assertTrue("a chip's touch target is 48 dp", chips.contains("const val TOUCH = me.jagajaga.suslik.core.ChipTargets.TOUCH") && chips.contains("val hit = hitAt(e.x, e.y)")
      && chips.contains("private const val ROW_GAP = me.jagajaga.suslik.core.ChipTargets.ROW_GAP") && chips.contains("me.jagajaga.suslik.core.ChipTargets.hit(")
      && !chips.contains("bounds.indexOfFirst { it.contains(e.x, e.y) }"));
    assertTrue("each chip is a node TalkBack presses", chips.contains("ViewCompat.setAccessibilityDelegate(this, a11y)") && chips.contains("for (i in chips.indices) ids.add(i)")
      && chips.contains("node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)") && chips.contains("onChip?.invoke(id)") && chips.contains("a11y.invalidateRoot()")
      && chips.contains("override fun dispatchHoverEvent(event: MotionEvent): Boolean = a11y.dispatchHoverEvent(event)"));
  }

  @Test public void theTileRowScanSeesWhatItBans () {
    List<String> m = TILE_ROW_MAKERS;
    String click = "  override fun onClick(v: View) {\n    when (v.id) {\n      R.id.x -> go()\n    }\n  }\n";
    assertEquals(java.util.Set.of("x"), deadTileRows(List.of("rows += row(R.id.x, 0, t)"), m));
    assertTrue(deadTileRows(List.of("rows += row(R.id.x, 0, t)", click), m).isEmpty());
    assertTrue(deadTileRows(List.of("rows += button(R.id.x, 0, t)", "override fun onClick(v: View) {\n when (v.id) {\n R.id.y, R.id.x -> go()\n }\n}"), m).isEmpty());
    assertTrue(deadTileRows(List.of("rows += toggle(R.id.x, 0, t, g)", "override fun onClick(v: View) {\n if (v.id == R.id.x) go()\n}"), m).isEmpty());
    assertTrue(deadTileRows(List.of("rows += toggle(R.id.x, 0, t, g)", "override fun onClick(v: View) {\n if (v.id != R.id.x || busy) return\n go()\n}"), m).isEmpty());
    assertEquals(java.util.Set.of("xy"), deadTileRows(List.of("rows += row(R.id.xy, 0, t)", click), m));
    assertTrue("a text block is no tile row", deadTileRows(List.of("rows += textBlock(R.id.x, null, t)"), m).isEmpty());
    // (B) the same words anywhere but a click handler act on no tap
    assertEquals(java.util.Set.of("x"), deadTileRows(List.of("rows += row(R.id.x, 0, t)", "fun kind(i: Int) = when (i) {\n  R.id.x -> 1\n  else -> 0\n}\nval same = i == R.id.x"), m));
    assertEquals(java.util.Set.of("x"), deadTileRows(List.of("rows += row(R.id.x, 0, t)\n  override fun onClick(v: View) {\n    when (v.id) {\n      R.id.y -> go()\n    }\n  }\n  fun kind(i: Int) = when (i) {\n    R.id.x -> 1\n  }"), m));
    // (C) an id held in a name first is the same row
    assertEquals(java.util.Set.of("x"), deadTileRows(List.of("val dead = R.id.x\nrows += row(dead, 0, t)"), m));
    assertTrue(deadTileRows(List.of("val live: Int = R.id.x\nrows += row(live, 0, t)", click), m).isEmpty());
    // (E) a helper that draws its Int as a tile row makes one wherever it is called, whatever the Int is named
    String base = "  protected fun foreign(id: Int, text: String): ListItem {\n    return row(id, 0, text)\n  }\n  protected fun said(id: Int, text: String): ListItem {\n    return textBlock(id, null, text)\n  }\n"
      + "  private fun note(nid: Int, t: String) = row(nid, 0, t)\n  fun plain(n: Int, t: String) = textBlock(n, null, t)\n  fun again(k: Int) = note(k, \"\")\n";
    assertEquals(List.of("row", "button", "toggle", "SusMemoryRows\\.row", "foreign", "note", "again"), tileRowMakers(base));
    assertEquals(java.util.Set.of("q", "n", "a"), deadTileRows(List.of("rows += foreign(R.id.q, t)", "rows += said(R.id.s, t)", "rows += note(R.id.n, t)",
      "rows += plain(R.id.p, t)", "rows += again(R.id.a)"), tileRowMakers(base)));
  }
}

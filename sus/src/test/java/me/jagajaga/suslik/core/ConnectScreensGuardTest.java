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
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Settings ▸ Connections (app connect/), the rules for what passes through it, read from the sources (run from sus/,
 * as CI does): every page keeps the Secrets pages' protections (a typed token or password forgotten
 * in the background) by extending SusConnectPage; the bot token and the two-step password are secret fields, taken
 * out (and blanked) before the request that carries them; nothing logs a token, password, code or cookie; the
 * loopback listener is on 127.0.0.1 only and passes on a code only with its sign-in's state; links open only as https;
 * and nothing goes through the engine's generic Api call (a refusal there signs out).
 */
public class ConnectScreensGuardTest {
  private static final Path CONNECT = Paths.get("../app/src/main/java/me/jagajaga/suslik/connect");

  private static String read (Path p) {
    try {
      return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  private static List<Path> files () throws IOException {
    assertTrue("run from sus/: " + CONNECT.toAbsolutePath(), Files.isDirectory(CONNECT));
    try (Stream<Path> s = Files.list(CONNECT)) {
      return s.filter(p -> p.toString().endsWith(".kt")).sorted().collect(Collectors.toList());
    }
  }

  /** The body of `fun name(` up to the next function at the same indentation. */
  private static String function (String src, String name) {
    int at = src.indexOf("fun " + name + "(");
    assertTrue("no fun " + name, at >= 0);
    int end = src.length();
    for (String next : new String[] {"\n  fun ", "\n  override fun ", "\n  private fun ", "\n  protected fun ", "\n  /**"}) {
      int n = src.indexOf(next, at + 5);
      if (n > 0 && n < end) end = n;
    }
    return src.substring(at, end);
  }

  @Test public void everyPageKeepsTheSecretsProtections () throws IOException {
    Pattern cls = Pattern.compile("class (\\w+)\\([^)]*(?:\\([^)]*\\)[^)]*)*\\) *: *([\\w.<>]+)\\(");
    int pages = 0;
    for (Path p : files()) {
      Matcher m = cls.matcher(read(p));
      while (m.find()) {
        String name = m.group(1), base = m.group(2).replaceAll(".*\\.", "");
        if (name.equals("SusConnectPage")) {
          assertEquals("SusConnectPage extends SusSecretsPage", "SusSecretsPage", base);
          continue;
        }
        if (name.equals("SusGoogleWebSignIn")) continue; // a web page, guarded by scripts/check-native.sh section 6
        if (base.startsWith("ViewController") || base.equals("SusList") || base.startsWith("RecyclerViewController")) {
          throw new AssertionError(name + " (" + p.getFileName() + ") must extend SusConnectPage (typed values forgotten)");
        }
        if (base.equals("SusConnectPage")) pages++;
      }
    }
    assertTrue("found the pages", pages >= 2);
    assertFalse("the sign-in page also allows screenshots", read(CONNECT.resolve("SusGoogleWebSignIn.kt")).contains("FLAG_SECURE"));
  }

  @Test public void codexCopiesOnlyTheCurrentCodeThroughTheExpiringSensitiveClipboard () {
    String ai = read(CONNECT.resolve("SusAiAccount.kt"));
    assertTrue(ai.contains("action(R.id.btn_suslikAiCopy,"));
    assertTrue(ai.contains("R.id.btn_suslikAiCopy -> deviceCode?.let { code ->"));
    assertTrue(ai.contains("SusKeySheet.copy(context(), code, "));
    assertFalse(ai.contains("setPrimaryClip("));
  }

  @Test public void tokenAndPasswordAreSecretFieldsTakenBeforeSending () throws IOException {
    String src = read(CONNECT.resolve("SusConnections.kt"));
    assertTrue(src.contains("private val token = secretRow(R.id.edit_suslikConnectToken"));
    assertTrue(src.contains("private val password = secretRow(R.id.edit_suslikConnectPassword"));
    String bot = function(src, "bot");
    assertTrue("the token is taken (and blanked) before it is sent", bot.indexOf("takeTyped(token)") >= 0 && bot.indexOf("takeTyped(token)") < bot.indexOf("bot/login"));
    assertFalse("never read from the row", bot.contains("token.stringValue"));
    String pw = function(src, "sendPassword");
    assertTrue(pw.indexOf("takeTyped(password)") >= 0 && pw.indexOf("takeTyped(password)") < pw.indexOf("telegram/password"));
    assertFalse(pw.contains("password.stringValue"));
    assertTrue("editRow keeps the base's secret fields", function(src, "editRow").contains("super.editRow(item, edit)"));
  }

  @Test public void aConnectorsSecretsAndHisServersKeyAreTakenBeforeSending () {
    String src = read(CONNECT.resolve("SusConnectors.kt"));
    // A connector's form: a secret field is a registered secret row, read from the draft only, taken before the POST.
    assertTrue(src.contains("if (f.secret) secretRow("));
    String typed = function(src, "typed");
    assertTrue("a secret field is read from the draft, never the row", typed.contains("if (f.secret) draft.peek(fieldName(row))"));
    String connect = function(src, "connect");
    assertTrue("taken (and blanked) before it is sent", connect.contains("takeTyped(") && connect.indexOf("takeTyped(") < connect.indexOf("/more/"));
    assertTrue("the secrets sent are the taken ones", connect.contains("if (f.secret) secrets[row] else row.stringValue"));
    // His own MCP server: the value is a secret row, taken before the POST, never read from the row.
    assertTrue(src.contains("private val value = secretRow(R.id.edit_suslikCustomValue"));
    String add = function(src, "add");
    assertTrue(add.contains("takeTyped(value)") && add.indexOf("takeTyped(value)") < add.indexOf("/custom"));
    assertFalse("never read from the row", add.contains("value.stringValue"));
    // Every connector page and the setup step keep the Secrets pages' protections.
    for (String page : new String[] {"SusConnectorsController", "SusConnectorController", "SusCustomMcpController"}) {
      assertTrue(page + " is a SusConnectPage", Pattern.compile("class " + page + "\\([^)]*\\) : SusConnectPage\\(").matcher(src).find());
    }
    assertTrue(Pattern.compile("class SusSetupController\\([^)]*\\) : SusConnectPage\\(").matcher(read(CONNECT.resolve("SusSetup.kt"))).find());
  }

  @Test public void theConnectorFrameworksTokensAndApprovalsAreTakenBeforeSending () {
    String src = read(CONNECT.resolve("SusConnectors.kt"));
    // A connector's `token` way: a registered secret row, checked from the draft, taken (and blanked) before the POST.
    assertTrue(src.contains("secretRow(R.id.edit_suslikConnectorToken"));
    String token = function(src, "sendToken");
    assertTrue("taken before it is sent", token.contains("takeTyped(row)") && token.indexOf("takeTyped(row)") < token.indexOf("Connect.tokenPath("));
    assertFalse("never read from the row", token.contains("row.stringValue"));
    // The browser sign-in opens only the server's page, through openBrowser (https only, a Custom Tab).
    String oauth = function(src, "signInInBrowser");
    assertTrue(oauth.contains("Connect.oauthPath(") && oauth.contains("openBrowser(url)"));
    assertFalse("no other way out", oauth.contains("Intent("));
    // The approval sheet: a SusConnectPage; Approve is the signed connector.approve (as Secrets' changes), its token taken first.
    String approval = read(CONNECT.resolve("SusConnectorApproval.kt"));
    assertTrue(Pattern.compile("class SusConnectorApprovalController\\([^)]*\\) : SusConnectPage\\(").matcher(approval).find());
    assertTrue(approval.contains("secretRow(R.id.edit_suslikApprovalToken"));
    String approve = function(approval, "approve");
    assertTrue("signed, through the Secrets pages' one way", approve.contains("SusSecrets.send(this, \"connector.approve\""));
    assertTrue("the digest of what he read, the token's hash signed and the token beside it", approve.contains("Secrets.approveArgs(p.id, p.digest, token)") && approve.contains("secret = token"));
    assertFalse("the token is never one of the signed args", approve.contains("put(\"secret\""));
    assertTrue("the token taken before the change is built", approve.contains("takeTyped(row)") && approve.indexOf("takeTyped(row)") < approve.indexOf("SusSecrets.send("));
    assertFalse("never read from the row", approve.contains("row.stringValue"));
    // Turning his own connector on and deleting it are signed too; nothing here posts a change of its own.
    assertTrue(function(src, "turnOn").contains("SusSecrets.send(this, \"connector.on\""));
    assertTrue(function(src, "delete").contains("SusSecrets.send(this, \"connector.delete\""));
    for (String f : new String[] {src, approval}) assertFalse("signed changes go through SusSecrets.send only", f.contains("/api/v1/secrets/changes") || f.contains("Secrets.BASE"));
  }

  /**
   * One extension's sheet (SusExtensions.kt) keeps the connector sheet's rules: a SusConnectPage; secret fields read from
   * the draft and taken (blanked) before the request; the browser sign-in through openBrowser only; the embedded-web
   * page only through SusGoogleWebSignIn; a device link never opened by the page; the owner client's loopback bound to
   * its sign-in's state. And his own extensions (and an older server's) keep the old connector sheet, from a row, a
   * link and the sheet itself: Turn on is the signed connector.on with a digest the extension shape does not carry.
   */
  static List<String> extensionSheetProblems (String src, String links) {
    List<String> out = new ArrayList<>();
    if (!Pattern.compile("class SusExtensionSheetController\\([^)]*\\) : SusConnectPage\\(").matcher(src).find()) out.add("the sheet is not a SusConnectPage");
    if (!src.contains("secretRow(secretIds[secret++]")) out.add("a secret field is not a registered secret row");
    if (!function(src, "typed").contains("if (f.secret) draft.peek(fieldName(row))")) out.add("a secret field is read from the row");
    String values = function(src, "values");
    if (!(values.contains("takeTyped(") && values.contains("if (f.secret) secrets[row] else row.stringValue"))) out.add("secrets are not taken before sending");
    String fields = function(src, "sendFields");
    if (!(fields.indexOf("values(") >= 0 && fields.indexOf("values(") < fields.indexOf("\"/signin\""))) out.add("the fields are sent before they are taken");
    String input = function(src, "sendInput");
    if (!(input.contains("if (asked.secret)") && input.indexOf("takeTyped(row)") >= 0 && input.indexOf("takeTyped(row)") < input.indexOf("\"/signin/input\""))) out.add("a secret input is not taken first");
    if (!function(src, "signInInBrowser").contains("openBrowser(url)")) out.add("the browser sign-in has another way out");
    if (!function(src, "openWeb").contains("SusGoogleWebSignIn.Args.extension(url")) out.add("the in-app page is not the one web sign-in");
    if (!function(src, "guidedSignIn").contains("lb.expect(Connect.query(url, \"state\"))")) out.add("the loopback takes any answer");
    if (src.contains("Intent(")) out.add("an intent of its own");
    if (src.contains("openBrowser(l.link") || src.contains("openBrowser(link")) out.add("the device link goes to the browser");
    if (!function(src, "has").contains("ExtensionSheet.opensSheet(it, id)")) out.add("a row opens the sheet for his own or on an older server");
    if (!links.contains("if (!me.jagajaga.suslik.core.ExtensionSheet.opensSheet(")) out.add("a link opens the sheet for his own or on an older server");
    if (!src.contains("if (!ExtensionSheet.usesSheet(o, eid)") || !src.contains("return@load toOldSheet()")) out.add("the sheet stays for his own or on an older server");
    if (!fields.contains("ExtensionSheet.signinBody(w, values)") || fields.contains("\"values\"")) out.add("the typed fields are not sent as the server reads them");
    if (!part(src, "internal object KeysBlock ", "\n}").contains("if (b.way.steps.isNotEmpty()) rows.add(note(numbered(b.way.steps)))")) out.add("the keys block has no steps");
    String head = part(src, "MutableList<ListItem>.addHeaderSection(", "\n  }");
    if (!(head.contains("lastRun(e)?.let { r ->") && head.contains("\"Last run\"") && head.contains("r.line(moment(context(), r.at))")
      && head.contains("red = r.end.failed()") && head.contains("addCard(rows)"))) out.add("the last run is not drawn");
    String show = function(src, "show");
    if (!show.contains("run?.at, run?.ok, run?.message")) out.add("a new last run does not redraw the sheet");
    if (!show.contains("if (e != null && ExtensionSheet.endsBrowser(e)) browserUntil = 0L")) out.add("a poll ends the browser sign-in");
    if (!(head.contains("\n      browsing() -> \"Waiting for you") && head.contains("\n      browsing() -> Connect.Tone.MOVING"))) out.add("waiting for the browser needs a login");
    String answer = function(src, "answer");
    if (!answer.contains("\n    failure = if (way != null && ExtensionSheet.signInFailed(next)) next.detail.ifEmpty { \"It did not connect.\" } else null\n")) out.add("a state from before the answer stays as its failure");
    if (!answer.contains("\n      } else if (way == null) {\n        failed(r); reload()\n      } else {\n        failure = r.problem")) out.add("a refused change replaces the state");
    if (!head.contains("\n      sending == \"\" -> \"Waiting for your server to confirm the change…\"\n      sending != null ->")) out.add("a change says it connects");
    if (!function(src, "setMemory").contains("memoryGoing = null\n        failed(r); reload()\n")) out.add("a failed memory change is not checked at once");
    // the bundled catalogue's state: only before any answer, never after one without the service
    if (!src.contains("private var ext: Extensions.Extension? = ExtensionSheet.shown(SusConnect.known(context), SusConnect.extension(eid), eid)\n")) out.add("the sheet starts with a state no answer has");
    if (!function(src, "reload").contains("\n      if (sending == null) ext = o.extension(eid)\n")) out.add("a service the answer leaves out keeps its state");
    if (!function(src, "getName").contains("ext?.title ?: SusConnect.extension(eid)?.title ?: eid")) out.add("a service the answer leaves out has no name");
    // every other service: out of reach, then an older server, then not here, then Loading…, in today's words; a
    // read-only row that left says so first, and only after a reply on this visit
    if (!src.contains("add(note(if (left) notHereLine() else if (unreachable != null) reachLine() else if (older) olderLine()\n        else if (answered) notHereLine() else \"Loading…\"))")
      || !src.contains("  private fun notHereLine() = \"${getName()} isn't available as a separate service on this server. Check Settings ▸ Connections.\"\n")
      || !src.contains("  private fun reachLine(): String = ROW_OFFLINE\n")) {
      out.add("a service the answer leaves out is not said");
    }
    if (!src.contains("      val left = rowLeft && rowVisit.replied()\n      if (rowLeft && !left) add(note(rowVisit.text()))\n      if (!rowLeft || left || unreachable != null) add(note(if (left)")) {
      out.add("a read-only row that left is said from an old visit");
    }
    if (!(src.contains("internal fun known(): Boolean = answered || SusConnect.known(context())?.extension(eid) != null\n") && src.contains("\n    val known = known()\n"))) out.add("known is not one rule");
    String keys = part(src, "internal object KeysBlock ", "\n}");
    if (!keys.contains("if (s.known()) \"Not set yet\" else \"Not confirmed yet\"")) out.add("a key is said to be unset before it is known");
    if (!keys.contains(".apply { if (s.known()) setTextColorId(ColorId.textNegative) }")) out.add("a key is red before it is known");
    // a read-only row: spoken as it is drawn (description, state, text), and redrawn when its own words change
    String row = part(src, "internal object ExtensionRow ", "\n}");
    if (!row.contains("if (ExtensionSheet.readOnly(e)) e.title + \", \" + lines else e.title + \", \" + line.ifEmpty { e.blurb })")) out.add("a read-only row's description or text is not spoken");
    if (!row.contains("it.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it).on } + readOnlyText(it) }")) out.add("a read-only row's new words do not redraw the lists");
    if (!show.contains("e?.let { ExtensionRow.readOnlyText(it) })")) out.add("a read-only row's new words do not redraw its page");
    return out;
  }

  /** Icons and names may come from the bundled catalogue after an answer too (a server without extensions[] needs them). */
  static boolean bundledFallback (String connect) {
    return connect.contains("fun extension(id: String): me.jagajaga.suslik.core.Extensions.Extension? = overview?.extension(id) ?: bundledExtensions?.get(id)\n");
  }

  @Test public void iconsKeepTheBundledCatalogue () {
    String connect = read(CONNECT.resolve("SusConnect.kt"));
    assertTrue("SusConnect.extension falls back to the bundled catalogue", bundledFallback(connect));
    assertFalse("mutant: no fallback is caught", bundledFallback(connect.replace(" ?: bundledExtensions?.get(id)", "")));
  }

  /** [src] from [start] to the next [end]. */
  private static String part (String src, String start, String end) {
    int at = src.indexOf(start);
    assertTrue("no " + start, at >= 0);
    int to = src.indexOf(end, at);
    return src.substring(at, to < 0 ? src.length() : to);
  }

  private static String linksSource () {
    return read(Paths.get("../app/src/main/java/me/jagajaga/suslik/settings/SusSettingsLinks.kt"));
  }

  @Test public void theExtensionSheetTakesSecretsBeforeSendingAndOpensNothingItsOwnWay () {
    assertEquals(new ArrayList<String>(), extensionSheetProblems(read(CONNECT.resolve("SusExtensions.kt")), linksSource()));
  }

  /** The guard can fail: each rule, broken once in a copy of the sources, is reported. */
  @Test public void theExtensionSheetGuardCatchesEachBreak () {
    String src = read(CONNECT.resolve("SusExtensions.kt")), links = linksSource();
    String[][] breaks = {
      {"values", "takeTyped(*form", "draft.peek(*form"},
      {"has", "ExtensionSheet.opensSheet(it, id)", "it.extension(id) != null"},
      {"has's rule", "ExtensionSheet.opensSheet(it, id)", "ExtensionSheet.usesSheet(it, id)"},
      {"links", "if (!me.jagajaga.suslik.core.ExtensionSheet.opensSheet(", "if (false && !me.jagajaga.suslik.core.ExtensionSheet.opensSheet("},
      {"links' rule", "ExtensionSheet.opensSheet(", "ExtensionSheet.usesSheet("},
      {"sheet", "return@load toOldSheet()", "Unit"},
      {"intent", "  override fun destroy() {", "  fun open() = Intent(\"x\")\n  override fun destroy() {"},
      {"link", "if (l.link.isNotEmpty())", "openBrowser(l.link); if (l.link.isNotEmpty())"},
      {"body", "ExtensionSheet.signinBody(w, values)", "JSONObject().put(\"way\", w.wire).put(\"values\", values)"},
      {"key steps", "    if (b.way.steps.isNotEmpty()) rows.add(note(numbered(b.way.steps)))\n    rows.addCard(e.needs.map", "    rows.addCard(e.needs.map"},
      {"last run", "    lastRun(e)?.let { r ->", "    null?.let { r: Connect.Run ->"},
      {"last run's redraw", ", run?.at, run?.ok, run?.message", ""},
      {"browser", "ExtensionSheet.endsBrowser(e)", "e.login == null"},
      {"waiting", "browsing() -> \"Waiting for you", "browsing() && e.login != null -> \"Waiting for you"},
      {"waiting's tone", "      browsing() -> Connect.Tone.MOVING\n", ""},
      {"a change's failure", "if (way != null && ExtensionSheet.signInFailed(next))", "if (ExtensionSheet.signInFailed(next))"},
      {"a started sign-in's failure", "ExtensionSheet.signInFailed(next)", "next.state == Extensions.State.FAILED"},
      {"start", "ExtensionSheet.shown(SusConnect.known(context), SusConnect.extension(eid), eid)", "SusConnect.known(context)?.extension(eid) ?: SusConnect.extension(eid)"},
      {"left out", "if (sending == null) ext = o.extension(eid)", "if (sending == null) o.extension(eid)?.let { ext = it }"},
      {"unavailable", "else if (answered) notHereLine() ", ""},
      {"unavailable's words", "\"${getName()} isn't available as a separate service on this server. Check Settings ▸ Connections.\"", "\"Loading…\""},
      {"others out of reach", "reachLine(): String = ROW_OFFLINE", "reachLine(): String = offlineLine()"},
      {"others on an older server", "reachLine() else if (older) olderLine()", "reachLine()"},
      {"left, first", "if (left) notHereLine() else if (unreachable != null)", "if (unreachable != null)"},
      {"left on an old visit", "val left = rowLeft && rowVisit.replied()", "val left = rowLeft"},
      {"left, not confirmed", "      if (rowLeft && !left) add(note(rowVisit.text()))\n", ""},
      {"key's text", "if (s.known()) \"Not set yet\" else \"Not confirmed yet\"", "\"Not set yet\""},
      {"key's red", ".apply { if (s.known()) setTextColorId(ColorId.textNegative) }", ".setTextColorId(ColorId.textNegative)"},
      {"change's text", "      sending == \"\" -> \"Waiting for your server to confirm the change…\"\n", ""},
      {"refused change", "      } else if (way == null) {\n        failed(r); reload()\n", ""},
      {"refused memory change", "memoryGoing = null\n        failed(r); reload()", "memoryGoing = null\n        failed(r)"},
      {"read-only row's spoken text", "if (ExtensionSheet.readOnly(e)) e.title + \", \" + lines else ", ""},
      {"read-only row's redraw", "it.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it).on } + readOnlyText(it) }", "it.memory?.let { me.jagajaga.suslik.core.MemorySources.stateOf(it).on } }"},
      {"read-only page's redraw", ", e?.let { ExtensionRow.readOnlyText(it) })", ")"},
    };
    for (String[] b : breaks) {
      boolean inLinks = b[0].startsWith("links");
      String from = inLinks ? links : src;
      assertTrue(b[0] + ": the text to break is there", from.contains(b[1]));
      String broken = from.replace(b[1], b[2]);
      List<String> p = inLinks ? extensionSheetProblems(src, broken) : extensionSheetProblems(broken, links);
      assertFalse(b[0] + " broken is caught", p.isEmpty());
    }
  }

  /** The sources [rowVisitProblems] reads, by a short name. */
  private static java.util.Map<String, String> rowSources () {
    java.util.Map<String, String> out = new java.util.TreeMap<>();
    for (String f : new String[] {"SusConnect", "SusConnections", "SusConnectors", "SusExtensions"}) out.put(f, read(CONNECT.resolve(f + ".kt")));
    return out;
  }

  /**
   * A read-only row's state is shown only while this visit's last reply has it (ExtensionSheet.RowVisit), in both lists
   * and on its page: each takes the visit as a request starts, ends it when it or the app is left, and begins the next
   * one before the base asks again; each redraws when that changes. Every other row and caller stays as it was.
   */
  static List<String> rowVisitProblems (java.util.Map<String, String> s) {
    List<String> out = new ArrayList<>();
    String load = s.get("SusConnect"), list = part(s.get("SusConnections"), "class SusConnectionsController(", "\n}\n"),
      add = part(s.get("SusConnectors"), "class SusConnectorsController(", "\n}\n"), all = s.get("SusExtensions"),
      page = part(all, "class SusExtensionSheetController(", "\n}\n"), row = part(all, "internal object ExtensionRow ", "\n}\n");
    // each page's visit
    for (String[] p : new String[][] {{"Connections", list}, {"Add a service", add}, {"the page", page}}) {
      String c = p[1];
      if (!c.contains("  override fun reload() = reload(rowVisit.visit())\n") || !c.contains("private fun reload(visit: Int): Unit = SusConnect.load(")
        || !c.contains("rowVisit.answered(visit, o, p)\n")) out.add(p[0] + ": a reply is not of the visit its request started in");
      if (!c.contains("  override fun onFocus() {\n    rowVisit.back() // before the base asks again\n    super.onFocus()\n  }\n")) out.add(p[0] + ": focus asks before the new visit");
      if (!c.contains("  override fun onActivityResume() {\n    if (isFocused) rowVisit.back() // before the base asks again\n    super.onActivityResume()\n  }\n")) out.add(p[0] + ": resume asks before the new visit");
      if (!c.contains("    super.onBlur()\n    leaveRow")) out.add(p[0] + ": leaving the page does not end the visit");
      if (!c.contains("    super.onActivityPause()\n    leaveRow")) out.add(p[0] + ": leaving the app does not end the visit");
    }
    // each redraws when its visit changes, and on leaving only with a read-only row
    String leave = "    rowVisit.leave()\n    if (ExtensionRow.visited(overview?.extensions, rowVisit).isNotEmpty()) render(signature())\n";
    if (!list.contains(leave) || !add.contains(leave)) out.add("a list keeps the old state on screen when it is left");
    if (!page.contains("    rowVisit.leave()\n    if (rowLeft || ext?.let { ExtensionSheet.readOnly(it) } == true) show(poll = false)\n")) out.add("the page keeps the old state on screen when it is left");
    if (!list.contains("ExtensionRow.signature(o.extensions) + ExtensionRow.visited(o.extensions, rowVisit)\n")) out.add("Connections is not redrawn when its visit changes");
    if (!add.contains("ExtensionRow.signature(overview?.extensions)).joinToString(\"|\") + ExtensionRow.visited(overview?.extensions, rowVisit)\n")) out.add("Add a service is not redrawn when its visit changes");
    if (!function(page, "show").contains("e?.backup?.on, rowSignature(e), ") || !page.contains("    if (rowLeft) \"left\" + rowVisit.replied() + rowVisit.text() else e?.let { rowVisit.signature(it) }.orEmpty()\n")) out.add("the page is not redrawn when its visit changes");
    if (!function(page, "show").contains("    if (poll && unreachable == null) schedule(")) out.add("drawing without a poll schedules one");
    // the lists' rows: confirmed, "Not confirmed yet", or left out; every other row as before
    if (!list.contains("rowVisit, withMemory = true) }\n") || !list.contains("ExtensionRow.items(ExtensionSheet.inUse(") || !add.contains("ExtensionRow.items(extensions, rowVisit) + ")
      || list.contains("known = true") || add.contains("known = true")) out.add("a list draws a read-only row past its visit");
    if (!row.contains("list.filterNot { ExtensionSheet.readOnly(it) && visit.gone(it) }.map {\n"
      + "      if (!ExtensionSheet.readOnly(it) || visit.confirms(it)) item(it, known = true, withMemory = withMemory)\n"
      + "      else item(it, known = false, withMemory = withMemory, unconfirmed = visit.text())\n")) out.add("a row is confirmed or left out without its visit");
    if (!row.contains("ExtensionSheet.line(e, d.known, d.withMemory, st).ifEmpty { d.unconfirmed }")) out.add("an unconfirmed row is not drawn and spoken as such");
    if (!all.contains("  return toneTile(if (SusConnect.overview?.extension(id) != null && !ExtensionSheet.readOnly(e)) ExtensionSheet.tone(e) else Connect.Tone.OFF)\n")) out.add("a tile shows a read-only row's old state");
    // the page: only its header, without the last run, and nothing of the old state in it
    if (!page.contains("    if (unconfirmed(e)) {\n      addHeaderSection(e, known = false)\n      return@buildList\n    }\n    for (section in ")) out.add("an unconfirmed page shows its old details");
    if (!page.contains("Boolean = ExtensionSheet.readOnly(e) && !rowVisit.confirms(e)\n")) out.add("unconfirmed is not the visit's");
    if (!page.contains("Connect.Run? = if (unconfirmed(e)) null else ExtensionSheet.lastRun(")) out.add("an unconfirmed page shows its last run");
    if (!page.contains("    val tone = when {\n      unconfirmed(e) -> null\n") || !page.contains("    val line = when {\n      unconfirmed(e) -> rowVisit.text()\n")) out.add("an unconfirmed page shows its old status");
    if (!page.contains("toneTile(if (unconfirmed(it)) Connect.Tone.OFF else ExtensionSheet.tone(it))")) out.add("an unconfirmed page's tile shows its old state");
    // a row that left: the old state goes before anything else, also when the old sheet takes over
    String reload = function(page, "reload");
    String gone = "      if (o.extension(eid) != null) rowLeft = false\n"
      + "      else if (rowLeft || ext?.let { ExtensionSheet.readOnly(it) } == true) {\n        rowLeft = true\n        ext = null\n"
      + "        if (o.more?.get(eid) == null) {\n          answered = true\n          noteReach(null)\n          return@load show()\n        }\n"
      + "        show(poll = false)\n      }\n";
    if (!(reload.contains(gone) && reload.indexOf(gone) < reload.indexOf("toOldSheet()"))) out.add("a read-only row that left keeps its state");
    // out of reach: today's words for every other service, on its page and in Add a service
    if (!all.contains("internal const val ROW_OFFLINE = \"You're offline or your server is out of reach.\"\n") || !page.contains("if (unreachable != null) add(note(reachLine()))\n")) out.add("a read-only page says to connect it later");
    if (!add.contains("      is ExtensionItem -> if (confirmed) openMore(item)\n"
      + "        else if (unreachable != null && me.jagajaga.suslik.core.ExtensionSheet.readOnly(d.e)) UI.showToast(ROW_OFFLINE, Toast.LENGTH_LONG)\n"
      + "        else notYet()\n      else -> if (d is Connect.Connector && !confirmed) notYet() else openMore(item)\n")) out.add("a tap out of reach says to connect a read-only row, or another row's words changed");
    if (!s.get("SusConnections").contains("protected fun offlineLine(): String = \"You're offline or your server is out of reach. You can connect these later in Settings ▸ Connections.\"\n")) out.add("the shared offline line changed");
    // the loader: the server's own outcome only, once, before the failure that keeps the copy; nobody else hears it
    String body = function(load, "load"), call = "      reply?.invoke(o, r.problem)\n";
    if (!body.contains("reply: ((Connect.Overview?, Secrets.Problem?) -> Unit)? = null,\n")) out.add("reply is not optional");
    if (!(body.indexOf(call) > body.indexOf("SusCache.forget(Connect.PHONE_COPY)") && body.contains(call + "      if (o == null && shown != null")
      && body.indexOf("reply?.invoke") == body.lastIndexOf("reply?.invoke"))) out.add("reply is not called once, for the server's outcome only");
    if (!body.contains("{ load(c, sync, reply, then) }")) out.add("Retry forgets reply");
    if (!list.contains("SusConnect.load(context(), sync, reply = { o, p ->\n    if (!isDestroyed) {\n      rowVisit.answered(visit, o, p)\n      if (o == null && ExtensionRow.visited(overview?.extensions, rowVisit).isNotEmpty()) render(signature())\n    }\n  }) { o, p ->\n")) out.add("Connections' reply does more than it may");
    return out;
  }

  /** The other callers of SusConnect.load pass no reply: theirs is the context, at most the page's sync, then their callback. */
  static List<String> loadCallers (java.util.Map<String, String> sources) {
    List<String> out = new ArrayList<>();
    int plain = 0, reply = 0;
    for (java.util.Map.Entry<String, String> e : sources.entrySet()) {
      Matcher m = Pattern.compile("\\bSusConnect\\.load\\(([^\\n]*)").matcher(e.getValue());
      while (m.find()) {
        if (m.group(1).matches("(context\\(\\)|context|ctx|c)(, sync)?\\) \\{.*")) plain++;
        else if (e.getKey().endsWith("/connect/SusConnections.kt") && m.group(1).equals("context(), sync, reply = { o, p ->")) reply++;
        else out.add(e.getKey() + ": " + m.group());
      }
    }
    // 12, the two follows of an action to its outcome (a module's Run now, a Restart: SusFollow), Settings ▸ Backups,
    // its Where backups go form, and an add-on's sheet
    if (plain != 17 || reply != 1) out.add(plain + " plain callers and " + reply + " with a reply, not 17 and 1");
    return out;
  }

  @Test public void aReadOnlyRowsStateIsThisVisitsOnly () throws IOException {
    assertEquals(new ArrayList<String>(), rowVisitProblems(rowSources()));
    java.util.Map<String, String> all = new java.util.TreeMap<>();
    try (Stream<Path> w = Files.walk(Paths.get("../app/src/main/java/me/jagajaga/suslik"))) {
      for (Path p : w.filter(x -> x.toString().endsWith(".kt")).collect(Collectors.toList())) all.put(p.toString().replace('\\', '/'), read(p));
    }
    assertEquals(new ArrayList<String>(), loadCallers(all));
    for (String mutant : new String[] {"SusConnect.load(ctx, reply = { _, _ -> }) { _, _ -> }", "SusConnect.load(ctx, null, { _, _ -> }) { _, _ -> }"}) {
      java.util.Map<String, String> planted = new java.util.TreeMap<>(all);
      planted.put("connect/Planted.kt", mutant);
      assertEquals("another caller with a reply is caught", java.util.Collections.singletonList("connect/Planted.kt: " + mutant), loadCallers(planted));
    }
  }

  /** The guard can fail: each rule, broken once in a copy of its file, is reported. */
  @Test public void theRowVisitGuardCatchesEachBreak () {
    List<String[]> breaks = new ArrayList<>();
    // in each of the three pages
    for (String f : new String[] {"SusConnections", "SusConnectors", "SusExtensions"}) {
      breaks.add(new String[] {f, "reload(rowVisit.visit())", "reload(0)"});
      breaks.add(new String[] {f, "rowVisit.answered(visit, o, p)", "rowVisit.answered(rowVisit.visit(), o, p)"});
      breaks.add(new String[] {f, "    rowVisit.back() // before the base asks again\n    super.onFocus()", "    super.onFocus()\n    rowVisit.back()"});
      breaks.add(new String[] {f, "    if (isFocused) rowVisit.back() // before the base asks again\n    super.onActivityResume()", "    super.onActivityResume()\n    if (isFocused) rowVisit.back()"});
      breaks.add(new String[] {f, "    if (isFocused) rowVisit.back()", "    rowVisit.back()"});
      breaks.add(new String[] {f, "    super.onBlur()\n    leaveRow", "    super.onBlur()\n    // leaveRow"});
      breaks.add(new String[] {f, "    super.onActivityPause()\n    leaveRow", "    super.onActivityPause()\n    // leaveRow"});
      breaks.add(new String[] {f, "    rowVisit.leave()\n", ""});
    }
    String[][] one = {
      {"SusConnections", "if (ExtensionRow.visited(overview?.extensions, rowVisit).isNotEmpty()) render(signature())", ""},
      {"SusConnectors", "if (ExtensionRow.visited(overview?.extensions, rowVisit).isNotEmpty()) render(signature())", "render(signature())"},
      {"SusExtensions", "== true) show(poll = false)\n", "== true) show()\n"},
      {"SusConnections", " + ExtensionRow.visited(o.extensions, rowVisit)", ""},
      {"SusConnectors", ".joinToString(\"|\") + ExtensionRow.visited(overview?.extensions, rowVisit)", ".joinToString(\"|\")"},
      {"SusExtensions", "rowSignature(e), ", ""},
      {"SusExtensions", "if (rowLeft) \"left\" + rowVisit.replied() + rowVisit.text() else ", ""},
      {"SusExtensions", "if (poll && unreachable == null) schedule(", "if (unreachable == null) schedule("},
      {"SusConnections", "rowVisit, withMemory = true) }", "rowVisit, withMemory = true).map { it } + x.map { ExtensionRow.item(it, known = true) } }"},
      {"SusConnectors", "ExtensionRow.items(extensions, rowVisit) + ", "extensions.map { ExtensionRow.item(it, known = true) } + "},
      {"SusExtensions", "list.filterNot { ExtensionSheet.readOnly(it) && visit.gone(it) }", "list"},
      {"SusExtensions", "list.filterNot { ExtensionSheet.readOnly(it) && visit.gone(it) }", "list.filterNot { visit.gone(it) }"},
      {"SusExtensions", "if (!ExtensionSheet.readOnly(it) || visit.confirms(it)) item(", "if (true) item("},
      {"SusExtensions", ".ifEmpty { d.unconfirmed }", ""},
      {"SusExtensions", " && !ExtensionSheet.readOnly(e)) ExtensionSheet.tone(e)", ") ExtensionSheet.tone(e)"},
      {"SusExtensions", "      addHeaderSection(e, known = false)\n      return@buildList\n", "      addHeaderSection(e, known = false)\n"},
      {"SusExtensions", "ExtensionSheet.readOnly(e) && !rowVisit.confirms(e)", "!rowVisit.confirms(e)"},
      {"SusExtensions", "if (unconfirmed(e)) null else ExtensionSheet.lastRun(", "ExtensionSheet.lastRun("},
      {"SusExtensions", "      unconfirmed(e) -> null\n", ""},
      {"SusExtensions", "      unconfirmed(e) -> rowVisit.text()\n", ""},
      {"SusExtensions", "if (unconfirmed(it)) Connect.Tone.OFF else ", ""},
      {"SusExtensions", "        show(poll = false)\n      }\n", "      }\n"},
      {"SusExtensions", "          return@load show()\n", ""},
      {"SusExtensions", "      if (o.extension(eid) != null) rowLeft = false\n      else if", "      if"},
      {"SusExtensions", "        ext = null\n", ""},
      {"SusExtensions", "      else if (rowLeft || ext?.let { ExtensionSheet.readOnly(it) } == true) {", "      else if (true) {"},
      {"SusExtensions", "if (unreachable != null) add(note(reachLine()))", "if (unreachable != null) add(note(offlineLine()))"},
      {"SusConnectors", "unreachable != null && me.jagajaga.suslik.core.ExtensionSheet.readOnly(d.e)", "unreachable != null"},
      {"SusConnectors", "UI.showToast(ROW_OFFLINE, Toast.LENGTH_LONG)", "notYet()"},
      {"SusConnections", " You can connect these later in Settings ▸ Connections.\"", "\""},
      {"SusConnect", "-> Unit)? = null,", "-> Unit)?,"},
      {"SusConnect", "      reply?.invoke(o, r.problem)\n", ""},
      {"SusConnect", "      then(shown, null)\n", "      then(shown, null)\n      reply?.invoke(shown, null)\n"},
      {"SusConnect", "load(c, sync, reply, then)", "load(c, sync, null, then)"},
      {"SusConnections", "    if (!isDestroyed) {\n      rowVisit", "    run {\n      rowVisit"},
      {"SusConnections", "      if (o == null && ExtensionRow.visited(overview?.extensions, rowVisit).isNotEmpty()) render(signature())\n", "      if (o == null) render(signature())\n"},
      {"SusConnections", "      if (o == null && ExtensionRow.visited(overview?.extensions, rowVisit).isNotEmpty()) render(signature())\n", "      if (ExtensionRow.visited(overview?.extensions, rowVisit).isNotEmpty()) render(signature())\n"},
      {"SusConnections", "      if (o == null && ExtensionRow.visited(overview?.extensions, rowVisit).isNotEmpty()) render(signature())\n", ""},
    };
    breaks.addAll(java.util.Arrays.asList(one));
    for (String[] b : breaks) {
      java.util.Map<String, String> broken = rowSources();
      assertTrue(b[0] + ": the text to break is there: " + b[1], broken.get(b[0]).contains(b[1]));
      broken.put(b[0], broken.get(b[0]).replace(b[1], b[2]));
      assertFalse(b[0] + " broken is caught: " + b[1], rowVisitProblems(broken).isEmpty());
    }
  }

  /** The sources [servicePageProblems] reads, by a short name. */
  private static java.util.Map<String, String> servicePages () {
    java.util.Map<String, String> out = rowSources();
    for (String f : new String[] {"SusConnectorApproval", "SusSetup"}) out.put(f, read(CONNECT.resolve(f + ".kt")));
    return out;
  }

  /**
   * Fixed source text for the service pages, each rule with its own problem. reachRows keeps what can be connected
   * later, and setup and Add a service call it. ROW_OFFLINE is at each place checked here and on a tap (the new sheet's
   * is in [extensionSheetProblems]), and the Try again rows stay. Both service pages use the one keys note, which must
   * not have "by itself"; the old page has its keys heading, and a built-in connection's keys text counts its keys. The
   * link and code steps have the field, the secret note, then Send in its own card. It does not look for extra lines or
   * other false words, and does not run or draw a page: it shows neither behaviour nor layout.
   */
  static List<String> servicePageProblems (java.util.Map<String, String> s) {
    List<String> out = new ArrayList<>();
    String lists = s.get("SusConnections"), connectors = s.get("SusConnectors"), sheet = s.get("SusExtensions"), approval = s.get("SusConnectorApproval");
    String add = part(connectors, "class SusConnectorsController(", "\n}\n"), old = part(connectors, "class SusConnectorController(", "\n}\n"),
      own = part(connectors, "class SusCustomMcpController(", "\n}\n"), link = part(sheet, "internal object DeviceLinkBlock ", "\n}\n"),
      fields = part(sheet, "internal object FieldsBlock ", "\n}\n"), keys = part(sheet, "internal object KeysBlock ", "\n}\n");
    // out of reach
    if (!part(lists, "MutableList<ListItem>.reachRows(", "\n  }\n").contains("add(note(offlineLine()")) out.add("the lists do not say what can be done later");
    if (!s.get("SusSetup").contains("\n    reachRows(o, answered)\n")) out.add("setup does not say it is out of reach");
    if (!add.contains("\n    reachRows(o, answered)\n")) out.add("Add a service does not say it is out of reach");
    if (!old.contains("add(note(if (unreachable != null) ROW_OFFLINE else ")) out.add("the old sheet, not loaded: wrong offline text");
    if (!old.contains("\n    if (unreachable != null) add(note(ROW_OFFLINE))\n")) out.add("the old sheet: wrong offline text");
    if (!own.contains("\n    if (unreachable != null) add(note(ROW_OFFLINE))\n")) out.add("his own server: wrong offline text");
    if (!approval.contains("unreachable?.let { ROW_OFFLINE } ?: ")) out.add("the proposal, not loaded: wrong offline text");
    if (!approval.contains("\n    if (unreachable != null) add(note(ROW_OFFLINE)")) out.add("the proposal: wrong offline text");
    if (!lists.contains("protected fun explainOffline() = UI.showToast(ROW_OFFLINE, ")) out.add("a tap out of reach says to connect");
    String retry = "if (unreachable != null) addCard(listOf(action(R.id.btn_suslikConnectRetry, ";
    if (!old.contains(retry)) out.add("the old sheet lost Try again");
    if (!approval.contains(retry)) out.add("the proposal lost Try again");
    if (!sheet.contains(retry)) out.add("the sheet lost Try again");
    // keys
    if (Pattern.compile("KEYS_NOTE = \"[^\"]*by itself").matcher(sheet).find()) out.add("the keys note says something happens by itself");
    if (!keys.contains("rows.add(note(KEYS_NOTE))")) out.add("the sheet has its own keys note");
    if (!old.contains("add(note(KEYS_NOTE))")) out.add("the old sheet has its own keys note");
    if (!old.contains("add(header(\"Set a key\"))")) out.add("the old sheet's keys heading says how many are needed");
    if (!lists.contains("header(if (c.needs.size == 1) \"Set this key first\" else ")) out.add("the built-in keys heading does not count its keys");
    if (!lists.contains("Once ${if (c.needs.size == 1) \"it is\" else \"they are\"} set, ")) out.add("the built-in keys note does not count its keys");
    // the two sign-in steps
    int field = link.indexOf("rows.addCard(listOf(row))"), secret = link.indexOf("if (l.input?.secret == true) rows.add(note(SusExtensionSheetController.SECRET_NOTE))"),
      send = link.indexOf("rows.addCard(listOf(action(R.id.btn_suslikExtInputSend, ");
    if (!(field >= 0 && field < secret && secret < send)) out.add("the link step is not field, secret note, Send");
    String step = part(fields, "if (b.state == ExtensionSheet.BlockState.WAITING)", "return");
    field = step.indexOf("form.forEach { (f, row) -> rows.addCard(listOfNotNull(row, s.checkOf(f))) }");
    secret = step.indexOf("if (form.any { it.first.secret }) rows.add(note(SusExtensionSheetController.SECRET_NOTE))");
    send = step.indexOf("rows.addCard(listOf(action(R.id.btn_suslikExtLoginSend, ");
    if (!(field >= 0 && field < secret && secret < send)) out.add("the code step is not field, secret note, Send");
    return out;
  }

  @Test public void servicePagesSayOnlyWhatIsTrue () {
    assertEquals(new ArrayList<String>(), servicePageProblems(servicePages()));
  }

  /**
   * Each edit, made once in a copy of its file, is the one problem reported: wrong text or order that was there before,
   * or help or Try again taken away. It shows only that the guard notices that edit.
   */
  @Test public void theServicePageGuardNamesEachEdit () {
    String retry = "addCard(listOf(action(R.id.btn_suslikConnectRetry, R.drawable.baseline_refresh_24, \"Try again\")))\n      return@buildList";
    String linkSend = "action(R.id.btn_suslikExtInputSend, R.drawable.baseline_check_24, \"Send\")";
    String linkNote = "          if (l.input?.secret == true) rows.add(note(SusExtensionSheetController.SECRET_NOTE))\n";
    String codeNote = "        if (form.any { it.first.secret }) rows.add(note(SusExtensionSheetController.SECRET_NOTE))\n";
    String codeSend = "action(R.id.btn_suslikExtLoginSend, R.drawable.baseline_check_24, \"Send\")";
    String[][] breaks = {
      {"SusConnections", "add(note(offlineLine() + ", "add(note(ROW_OFFLINE + ", "the lists do not say what can be done later"},
      {"SusSetup", "    reachRows(o, answered)\n", "", "setup does not say it is out of reach"},
      {"SusConnectors", "    reachRows(o, answered)\n", "", "Add a service does not say it is out of reach"},
      {"SusConnectors", "if (unreachable != null) ROW_OFFLINE else ", "if (unreachable != null) offlineLine() else ", "the old sheet, not loaded: wrong offline text"},
      {"SusConnectors", "add(note(ROW_OFFLINE))\n    if (c.reads", "add(note(offlineLine()))\n    if (c.reads", "the old sheet: wrong offline text"},
      {"SusConnectors", "add(note(ROW_OFFLINE))\n    add(header(\"Server\"))", "add(note(offlineLine()))\n    add(header(\"Server\"))", "his own server: wrong offline text"},
      {"SusConnectorApproval", "unreachable?.let { ROW_OFFLINE }", "unreachable?.let { offlineLine() }", "the proposal, not loaded: wrong offline text"},
      {"SusConnectorApproval", "add(note(ROW_OFFLINE)", "add(note(offlineLine())", "the proposal: wrong offline text"},
      {"SusConnections", "UI.showToast(ROW_OFFLINE, ", "UI.showToast(\"You're offline: connect this once your server is back.\", ", "a tap out of reach says to connect"},
      {"SusConnectors", "      if (unreachable != null) " + retry, "      return@buildList", "the old sheet lost Try again"},
      {"SusConnectorApproval", "      if (unreachable != null) " + retry, "      return@buildList", "the proposal lost Try again"},
      {"SusExtensions", "      if (unreachable != null) " + retry, "      return@buildList", "the sheet lost Try again"},
      {"SusExtensions", "come back here to check the status.", "this page updates by itself.", "the keys note says something happens by itself"},
      {"SusExtensions", "rows.add(note(KEYS_NOTE))", "rows.add(note(\"Keys live in Settings ▸ Secrets. Once one is set, this connects by itself.\"))", "the sheet has its own keys note"},
      {"SusConnectors", "add(note(KEYS_NOTE))", "add(note(\"Keys live in Settings ▸ Secrets. Once it is set, this connects by itself.\"))", "the old sheet has its own keys note"},
      {"SusConnectors", "add(header(\"Set a key\"))", "add(header(\"Set this key first\"))", "the old sheet's keys heading says how many are needed"},
      {"SusConnections", "if (c.needs.size == 1) \"Set this key first\" else ", "", "the built-in keys heading does not count its keys"},
      {"SusConnections", "${if (c.needs.size == 1) \"it is\" else \"they are\"}", "they are", "the built-in keys note does not count its keys"},
      {"SusExtensions", "rows.addCard(listOf(row))\n" + linkNote + "          rows.addCard(listOf(" + linkSend + "))\n", "rows.addCard(listOf(row, " + linkSend + "))\n" + linkNote,
        "the link step is not field, secret note, Send"},
      {"SusExtensions", linkNote + "          rows.addCard(listOf(" + linkSend + "))\n", "          rows.addCard(listOf(" + linkSend + "))\n" + linkNote,
        "the link step is not field, secret note, Send"},
      {"SusExtensions", codeNote + "        rows.addCard(listOf(" + codeSend, "        rows.addCard(listOf(" + codeSend, "the code step is not field, secret note, Send"},
    };
    for (String[] b : breaks) {
      java.util.Map<String, String> broken = servicePages();
      String src = broken.get(b[0]);
      int at = src.indexOf(b[1]);
      assertTrue(b[3] + ": the text to break is there, once: " + b[1], at >= 0 && src.indexOf(b[1], at + 1) < 0);
      broken.put(b[0], src.replace(b[1], b[2]));
      assertEquals(java.util.Collections.singletonList(b[3]), servicePageProblems(broken));
    }
  }

  private static final Pattern OLD_SHEET = Pattern.compile("(?<!class )\\bSusConnectorController\\s*\\(|::\\s*SusConnectorController\\b");

  /** The four places that may open the old connector sheet, each with the line that does; all but toOldSheet ask the rule on it. */
  private static final String[][] OLD_SHEET_PLACES = {
    {"connect/SusConnections.kt", "    if (SusExtensionRouter.has(id)) SusExtensionRouter.open(this, id) else navigateTo(SusConnectorController(context(), tdlib, id))"},
    {"settings/SusSettingsLinks.kt", "        if (!me.jagajaga.suslik.core.ExtensionSheet.opensSheet(me.jagajaga.suslik.connect.SusConnect.known(activity), id)) me.jagajaga.suslik.connect.SusConnectorController(activity, tdlib, id)"},
    {"connect/SusExtensions.kt", "    navigateTo(SusConnectorController(context(), tdlib, eid))"},
    {"memory/SusSourceController.kt", "      if (SusExtensionRouter.has(it)) SusExtensionRouter.open(this, it) else navigateTo(SusConnectorController(context(), tdlib, it))"},
  };

  /** Lines that open the old connector sheet anywhere else, or without the rule; and places that no longer do. */
  static List<String> oldSheetProblems (java.util.Map<String, String> sources) {
    List<String> out = new ArrayList<>(), missing = new ArrayList<>();
    for (String[] p : OLD_SHEET_PLACES) missing.add(p[0]);
    for (java.util.Map.Entry<String, String> e : sources.entrySet()) {
      for (String line : e.getValue().split("\n")) {
        if (!OLD_SHEET.matcher(line).find()) continue;
        boolean allowed = false;
        for (String[] p : OLD_SHEET_PLACES) if (e.getKey().endsWith("/" + p[0]) && line.equals(p[1])) allowed = missing.remove(p[0]);
        if (!allowed) out.add(e.getKey() + ": " + line.trim());
      }
      if (e.getKey().endsWith("/connect/SusExtensions.kt") && !function(e.getValue(), "toOldSheet").contains(OLD_SHEET_PLACES[2][1])) out.add("toOldSheet does not open it");
      if (e.getKey().endsWith("/connect/SusConnections.kt") && !function(e.getValue(), "openConnector").contains(OLD_SHEET_PLACES[0][1])) out.add("openConnector does not open it");
    }
    out.addAll(missing);
    return out;
  }

  /** One sheet: the old connector sheet opens only where the server has no extension for it, from Memory's source page too. */
  @Test public void theOldConnectorSheetOpensOnlyThroughTheRule () throws IOException {
    java.util.Map<String, String> all = new java.util.TreeMap<>();
    try (Stream<Path> s = Files.walk(Paths.get("../app/src/main/java/me/jagajaga/suslik"))) {
      for (Path p : s.filter(x -> x.toString().endsWith(".kt") || x.toString().endsWith(".java")).collect(Collectors.toList())) {
        all.put(p.toString().replace('\\', '/'), read(p));
      }
    }
    assertEquals(new ArrayList<String>(), oldSheetProblems(all));
    // mutants: each place that asks the rule stops asking it
    for (int i : new int[] {0, 1, 3}) {
      String line = OLD_SHEET_PLACES[i][1];
      String unasked = i == 1 ? line.replace("if (!", "if (true || !") : line.substring(0, line.indexOf("if (")) + line.substring(line.indexOf("navigateTo("));
      java.util.Map<String, String> broken = new java.util.TreeMap<>(all);
      for (java.util.Map.Entry<String, String> e : broken.entrySet()) if (e.getKey().endsWith("/" + OLD_SHEET_PLACES[i][0])) e.setValue(e.getValue().replace(line, unasked));
      assertFalse(OLD_SHEET_PLACES[i][0] + " without the rule is caught", oldSheetProblems(broken).isEmpty());
    }
    // mutant: another page opens it, directly or by reference
    for (String open : new String[] {"navigateTo(SusConnectorController(context(), tdlib, id))", "val open = ::SusConnectorController"}) {
      java.util.Map<String, String> planted = new java.util.TreeMap<>(all);
      planted.put("connect/Planted.kt", open);
      assertEquals(java.util.Collections.singletonList("connect/Planted.kt: " + open), oldSheetProblems(planted));
    }
  }

  @Test public void connectorsAreSourcesOnMemoryThroughTheOneRowAndOneSwitch () {
    Path memory = Paths.get("../app/src/main/java/me/jagajaga/suslik/memory");
    String page = read(memory.resolve("SusMemoryController.kt"));
    String row = read(memory.resolve("SusMemoryImport.kt"));
    // the page builds a connector's row only through SusMemoryImport.connectorRow (a toggler row, like the history sources')
    assertTrue(page.contains("SusMemoryImport.connectorRow(") && page.contains("SusMemoryImport.bindConnector("));
    assertFalse("no row of its own on the page", page.contains("TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER"));
    assertTrue(row.contains("fun connectorRow(") && row.contains("TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER"));
    // the switch is the source's own (PUT /api/v1/memory/sources/cx-<id>), as the connector sheet's: never a route of its own
    String set = function(page, "setConnectorMemory");
    assertTrue(set.contains("MemorySources.setMemory(\"cx-\" + c.id, to)"));
    assertFalse(set.contains("/api/v1/connect"));
  }

  @Test public void theApprovalSheetKeepsEveryHostWhole () {
    String approval = read(CONNECT.resolve("SusConnectorApproval.kt"));
    assertTrue("every line of the summary goes through the one helper", function(approval, "part").contains("Connect.keepHosts("));
  }

  @Test public void googleHasOneWayInFromEveryPlace () throws IOException {
    // The setup step, the catalog and Settings ▸ Connections open a connection through openConnection, and Google through
    // openGoogleConnect, where its setup wizard plugs in: no page starts Google's sign-in its own way.
    // While Google is one of the legacy connections (not an id of the bundled catalogue) its wizard keeps this one
    // literal; once its migration puts it in the catalogue, ExtensionStandardGuardTest forbids the literal (G7).
    String base = read(CONNECT.resolve("SusConnections.kt"));
    if (!ExtensionStandardGuardTest.catalogueIds().contains("google")) {
      assertTrue(base.contains("if (c.id == \"google\") return openGoogleConnect(c)"));
    }
    assertTrue(base.contains("protected fun openGoogleConnect(c: Connect.Connection)"));
    int ways = 0;
    for (Path p : files()) {
      String s = read(p);
      if (!p.getFileName().toString().equals("SusConnections.kt")) {
        assertFalse(p.getFileName() + " opens Google's page its own way", s.contains("SusConnectionController(context(), tdlib, \"google\""));
      }
      Matcher m = Pattern.compile("openConnection\\(").matcher(s);
      while (m.find()) ways++;
    }
    assertTrue("Connections, the catalog and the setup step use it", ways >= 4);
  }

  /** A device link is shown, never opened, copied or linked by a tap: its row is plain text (a code entity copies itself). */
  static boolean deviceLinkTappable (String src) {
    for (String line : src.split("\n")) if (line.contains("btn_suslikExtLinkText") && line.contains("multi(") && line.contains("code =")) return true;
    return false;
  }

  @Test public void theDeviceLinkIsNotTappable () {
    String src = read(CONNECT.resolve("SusExtensions.kt"));
    assertTrue("the row is there", src.contains("btn_suslikExtLinkText"));
    assertFalse("the device link's row draws a code entity", deviceLinkTappable(src));
    assertFalse("no click branch opens or copies it", src.contains("R.id.btn_suslikExtLinkText ->"));
    assertTrue("mutant: a code entity is caught", deviceLinkTappable("multi(R.id.btn_suslikExtLinkText, 0, \"x\", l.link, code = l.link.length)"));
  }

  /** The app's Kotlin sources other than the shared check row's own file that build a "Format" row of their own. */
  static List<String> checkRowProblems (java.util.Map<String, String> sources) {
    List<String> out = new ArrayList<>();
    for (java.util.Map.Entry<String, String> e : sources.entrySet()) {
      if (e.getKey().endsWith("secure/SusSecretsPage.kt")) continue;
      if (e.getValue().contains("\"Format\"")) out.add(e.getKey());
    }
    return out;
  }

  /**
   * A field's check row is one shared row (SusSecretsPage.checkRow / bindCheckRow, whose hint wraps in full): no page
   * builds its own "Format" row, which would be the old one-line row that cut long hints short at 720 px.
   */
  @Test public void everyFieldsCheckIsTheSharedRow () throws IOException {
    java.util.Map<String, String> all = new java.util.TreeMap<>();
    try (Stream<Path> s = Files.walk(Paths.get("../app/src/main/java/me/jagajaga/suslik"))) {
      for (Path p : s.filter(x -> x.toString().endsWith(".kt")).collect(Collectors.toList())) all.put(p.toString().replace('\\', '/'), read(p));
    }
    assertTrue("the shared row is there", all.entrySet().stream().anyMatch(e -> e.getKey().endsWith("secure/SusSecretsPage.kt") && e.getValue().contains("fun checkRow(")));
    assertEquals("pages with their own Format row", new ArrayList<String>(), checkRowProblems(all));
    // mutant: a page that builds its own again is reported
    java.util.Map<String, String> planted = new java.util.TreeMap<>(all);
    planted.put("connect/Planted.kt", "val c = valued(R.id.x, R.drawable.baseline_info_24, \"Format\")");
    assertEquals(java.util.Collections.singletonList("connect/Planted.kt"), checkRowProblems(planted));
  }

  @Test public void nothingLogsAValue () throws IOException {
    Pattern log = Pattern.compile("(Log\\.[a-z]\\(|println\\(|printStackTrace)[^\\n]*");
    Pattern bad = Pattern.compile("\\$\\{?(typed|token|password|value|code|cookie|t\\b|r\\.value|redirect|body|text|url|l\\.url|login\\?\\.url)");
    List<String> hits = new ArrayList<>();
    for (Path p : files()) {
      Matcher m = log.matcher(read(p));
      while (m.find()) if (bad.matcher(m.group()).find()) hits.add(p.getFileName() + ": " + m.group().trim());
    }
    assertEquals("log lines with a value in them", new ArrayList<String>(), hits);
    for (String f : new String[] {"Connect.java", "DemoConnect.java"}) {
      String src = read(Paths.get("src/main/java/me/jagajaga/suslik/core").resolve(f));
      assertFalse(f + " logs nothing", src.contains("Log.") || src.contains("System.out") || src.contains("System.err") || src.contains("printStackTrace"));
    }
  }

  @Test public void theLoopbackListensOnThePhoneOnlyAndChecksTheState () {
    String src = read(CONNECT.resolve("SusLoopback.kt"));
    assertTrue("127.0.0.1 only, a port the system picks", src.contains("ServerSocket(0, 4, InetAddress.getByName(\"127.0.0.1\"))"));
    assertTrue("the request is read against the sign-in's state", src.contains("Connect.redirect(line, expected)"));
    assertTrue("only a code or Google's error ends it", src.contains("r.kind == Connect.Redirect.Kind.CODE || r.kind == Connect.Redirect.Kind.ERROR"));
    String page = read(CONNECT.resolve("SusConnections.kt"));
    assertTrue("the state comes from the sign-in's own Google link", page.contains("lb.expect(Connect.query(l.url, \"state\"))"));
  }

  @Test public void linksOpenOnlyAsHttps () throws IOException {
    String src = read(CONNECT.resolve("SusConnections.kt"));
    for (String f : new String[] {"openLink", "openTelegram"}) {
      String body = function(src, f);
      assertTrue(f + " checks Connect.openable first", body.contains("if (!Connect.openable(url)) return"));
    }
    // Telegram's login link: only tg://login?token=…, checked first; it is a secret, so no log line carries it.
    String tg = function(src, "openLoginLink");
    assertTrue("openLoginLink checks Connect.telegramLoginLink first", tg.contains("if (!Connect.telegramLoginLink(link)) return")
      && tg.indexOf("Connect.telegramLoginLink(link)") < tg.indexOf("Intent("));
    for (String line : tg.split("\n")) if (line.contains("Log.")) assertFalse("the link is never logged: " + line.trim(), line.contains("link"));
    for (Path p : files()) {
      String s = read(p);
      assertFalse(p.getFileName() + ": SusFunctions.Api signs out on a refusal", s.contains("SusFunctions"));
      if (!p.getFileName().toString().equals("SusGoogleWebSignIn.kt")) assertFalse(p.getFileName() + ": no web view here", s.contains("WebView("));
    }
  }

  @Test public void theWhatsappKeyIsReadOnlyOnPasteAndStaysOnTheClipboard () throws IOException {
    String src = read(CONNECT.resolve("SusConnections.kt"));
    String paste = function(src, "pasteKey");
    assertTrue("Paste the key reads the clipboard", paste.contains("clip.primaryClip"));
    assertTrue("checks it, then sends it", paste.indexOf("Connect.whatsappKey(text)") > 0
      && paste.indexOf("Connect.whatsappKey(text)") < paste.indexOf("SusSecrets.send(this, \"secret.set\""));
    assertEquals("only the button starts it", 1, count(src, "-> pasteKey()"));
    assertEquals("nothing else calls it", 2, count(src, "pasteKey()"));
    int reads = 0;
    for (Path p : files()) {
      String file = read(p);
      reads += count(file, ".primaryClip");
      assertFalse(p.getFileName() + " never clears the clipboard", file.contains("clearPrimaryClip"));
      assertFalse(p.getFileName() + " does not listen to the clipboard", file.contains("OnPrimaryClipChanged"));
    }
    assertEquals("the clipboard is read in one place", 1, reads);
  }

  private static int count (String src, String what) {
    int n = 0;
    for (int at = src.indexOf(what); at >= 0; at = src.indexOf(what, at + what.length())) n++;
    return n;
  }
}

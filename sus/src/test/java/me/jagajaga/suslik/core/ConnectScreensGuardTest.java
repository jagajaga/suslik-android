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
 * as CI does): every page keeps the Secrets pages' protections (no screenshots, a typed token or password forgotten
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
          throw new AssertionError(name + " (" + p.getFileName() + ") must extend SusConnectPage (no screenshots, typed values forgotten)");
        }
        if (base.equals("SusConnectPage")) pages++;
      }
    }
    assertTrue("found the pages", pages >= 2);
    String web = read(CONNECT.resolve("SusGoogleWebSignIn.kt"));
    assertTrue("the web sign-in cannot be captured either", web.contains("w.addFlags(WindowManager.LayoutParams.FLAG_SECURE)") && web.contains("secure(true)"));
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
    String base = read(CONNECT.resolve("SusConnections.kt"));
    assertTrue(base.contains("if (c.id == \"google\") return openGoogleConnect(c)"));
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

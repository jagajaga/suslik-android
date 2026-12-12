package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whatever he pastes, picks, drops or shares in goes into the composer, and his Send makes it and the text in the field
 * one message, one turn for the bot (owner: "images or anything I paste or add: send as a part of messages, plus text,
 * not separately"). Read from the sources (run from sus/, as CI does):
 *
 * <ul>
 * <li>the ways in (ui/SusPaste, ui/SusAttach, ui/SusShareIn) send nothing themselves: no Telegram X photo preview with a
 *     caption of its own, no send of pictures or files, no TdApi send; they only add rows to the composer
 *     (MessagesController.suslikAttachMore), after those already there;</li>
 * <li>the composer's Send with rows passes the field's text as their caption and groups them (sendFiles with
 *     needGroupMedia on, then AlbumPlan.merge): one message;</li>
 * <li>a share from another app into an existing chat opens that chat's composer (ShareController's tap with
 *     setSuslikOpenChat, set by MainController for every file or text share) instead of sending the comment and the
 *     files as messages of their own.</li>
 * </ul>
 *
 * The mutants at the end put each split back into the real source and expect the guard to say so.
 */
public class AttachInComposerGuardTest {
  static final Path JAVA = ComposerPickersGuardTest.JAVA;
  static final Path PASTE = JAVA.resolve("me/jagajaga/suslik/ui/SusPaste.kt");
  static final Path ATTACH = ComposerPickersGuardTest.ATTACH;
  static final Path SHARE_IN = JAVA.resolve("me/jagajaga/suslik/ui/SusShareIn.kt");
  static final Path MESSAGES = ComposerPickersGuardTest.MESSAGES;
  static final Path SHARE = JAVA.resolve("org/thunderdog/challegram/ui/ShareController.java");
  static final Path MAIN = JAVA.resolve("org/thunderdog/challegram/ui/MainController.java");

  static String read (Path p) {
    return ComposerPickersGuardTest.read(p);
  }

  static String code (String s) {
    return ComposerPickersGuardTest.code(s);
  }

  /** What sends on its own: Telegram X's photo preview and its send, the controller's file sends, a TdApi send. */
  static final Pattern SENDS = Pattern.compile(
    "\\bMediaViewController\\b|\\bsendPhotosAndVideosCompressed\\s*\\(|\\bsendFiles\\w*\\s*\\(|\\bsendMessage\\w*\\s*\\("
      + "|\\bclient\\s*\\(\\s*\\)\\s*\\.\\s*send\\s*\\(\\s*(TdApi\\.)?Send|\\bSendMessage(Album)?\\s*\\(|\\bsetFilesToAttach\\s*\\(");

  /** What the ways in break; empty when they keep the rule. */
  static List<String> waysInViolations (String paste, String attach, String shareIn) {
    List<String> out = new ArrayList<>();
    String[][] files = {{"SusPaste", paste}, {"SusAttach", attach}, {"SusShareIn", shareIn}};
    for (String[] f : files) {
      Matcher m = SENDS.matcher(code(f[1]));
      while (m.find()) out.add(f[0] + ": " + m.group());
    }
    if (!code(paste).contains(".suslikAttachMore(")) out.add("SusPaste: rows do not join the composer (suslikAttachMore)");
    if (!Pattern.compile("SusPaste\\.attachFiles\\(").matcher(code(attach)).find()) out.add("SusAttach: picks do not go to the composer (SusPaste.attachFiles)");
    if (!Pattern.compile("SusPaste\\.attachFiles\\(").matcher(code(shareIn)).find()) out.add("SusShareIn: shared files do not go to the composer (SusPaste.attachFiles)");
    return out;
  }

  /** The composer's Send with rows, from `} else if (hasAttachedFiles()) {` to the plain text send. */
  static String attachedSend (String messages) {
    String c = code(messages);
    Matcher m = Pattern.compile("private void send \\(TdApi\\.MessageSendOptions sendOptions, boolean applyMarkdown\\) \\{").matcher(c);
    if (!m.find()) return "";
    int from = c.indexOf("} else if (hasAttachedFiles()) {", m.end());
    int to = from < 0 ? -1 : c.indexOf("sendText(applyMarkdown, sendOptions)", from);
    return from < 0 || to < 0 ? "" : c.substring(from, to);
  }

  /** What the composer's Send and suslikAttachMore break; empty when they make one message. */
  static List<String> sendViolations (String messages) {
    List<String> out = new ArrayList<>();
    String send = attachedSend(messages);
    if (send.isEmpty()) {
      out.add("MessagesController: no Send for the composer's rows");
      return out;
    }
    if (!Pattern.compile("caption\\s*=\\s*inputView\\s*!=\\s*null\\s*\\?\\s*inputView\\.getOutputText\\(").matcher(send).find()) {
      out.add("MessagesController: the field's text is not the rows' caption");
    }
    Matcher files = Pattern.compile("sendFiles\\(sendButton,\\s*files,\\s*(\\w+),").matcher(send);
    if (!files.find() || !files.group(1).equals("true")) out.add("MessagesController: the rows are not sent grouped (sendFiles needGroupMedia)");
    if (!send.contains("AlbumPlan.merge(functions)")) out.add("MessagesController: the rows' sends are not merged into one (AlbumPlan.merge)");
    if (Pattern.compile("\\bsendText\\s*\\(|\\bsendMessageText\\b|InputMessageText\\s*\\(").matcher(send).find()) {
      out.add("MessagesController: the field's text is sent as a message of its own");
    }
    String c = code(messages);
    Matcher more = Pattern.compile("public void suslikAttachMore \\(List<InlineResult<\\?>> added\\) \\{(.*?)\\n  \\}", Pattern.DOTALL).matcher(c);
    if (!more.find()) {
      out.add("MessagesController: no suslikAttachMore");
    } else if (!more.group(1).contains("attachedFiles.getCurrentItems()")) {
      out.add("MessagesController: suslikAttachMore replaces the rows already in the composer");
    }
    return out;
  }

  /** What makes a share into an existing chat send by itself; empty when it opens the composer. */
  static List<String> shareViolations (String share, String main) {
    List<String> out = new ArrayList<>();
    Matcher tap = Pattern.compile("private boolean processSingleTap \\(TGFoundChat chat\\) \\{(.*?)\\n  \\}", Pattern.DOTALL).matcher(code(share));
    if (!tap.find() || !Pattern.compile("suslikOpenChat;\\s*if \\(openChat != null\\) \\{[^}]*openChat\\.runWithLong\\(chat\\.getAnyId\\(\\)\\);\\s*return true;").matcher(tap.group(1)).find()) {
      out.add("ShareController: a tap on a chat does not open its composer first (suslikOpenChat)");
    }
    if (!Pattern.compile("setSuslikOpenChat\\(chatId -> me\\.jagajaga\\.suslik\\.ui\\.SusShareIn\\.toChat\\(").matcher(code(main)).find()) {
      out.add("MainController: shares do not open the chosen chat's composer (setSuslikOpenChat)");
    }
    return out;
  }

  @Test
  public void theWaysInOnlyAddToTheComposer () {
    assertEquals(new ArrayList<String>(), waysInViolations(read(PASTE), read(ATTACH), read(SHARE_IN)));
  }

  @Test
  public void theComposersSendIsOneMessage () {
    assertEquals(new ArrayList<String>(), sendViolations(read(MESSAGES)));
  }

  @Test
  public void aShareIntoAChatGoesToItsComposer () {
    assertEquals(new ArrayList<String>(), shareViolations(read(SHARE), read(MAIN)));
  }

  // Mutants: each puts one way of splitting back into the real source; the guard must name it.

  private static void caught (List<String> violations, String what) {
    assertFalse("the guard missed: " + what, violations.isEmpty());
  }

  @Test
  public void mutantsOfTheWaysInFail () {
    String paste = read(PASTE), attach = read(ATTACH), shareIn = read(SHARE_IN);
    String[] sends = {
      "fun m(c: MessagesController) { MediaViewController(c.context(), c.tdlib()).open() }",
      "fun m(c: MessagesController) { c.sendPhotosAndVideosCompressed(arrayOf(), true, null, false, false, false, false) }",
      "fun m(c: MessagesController) { c.sendFiles(null, listOf(\"a\"), true, true, null) }",
      "fun m(c: MessagesController) { c.tdlib().client().send(TdApi.SendMessageAlbum(0, null, null, null, arrayOf()), null) }",
      "fun m(c: MessagesController) { c.setFilesToAttach(ArrayList(), false) }",
    };
    for (String s : sends) {
      caught(waysInViolations(paste + "\n" + s + "\n", attach, shareIn), "SusPaste + " + s);
      caught(waysInViolations(paste, attach + "\n" + s + "\n", shareIn), "SusAttach + " + s);
      caught(waysInViolations(paste, attach, shareIn + "\n" + s + "\n"), "SusShareIn + " + s);
    }
    caught(waysInViolations(paste.replace(".suslikAttachMore(", ".setFilesToAttach("), attach, shareIn), "SusPaste replacing the rows");
    caught(waysInViolations(paste, attach.replace("SusPaste.attachFiles(", "SusPaste.toString("), shareIn), "picks not into the composer");
    caught(waysInViolations(paste, attach, shareIn.replace("SusPaste.attachFiles(", "SusPaste.toString(")), "shares not into the composer");
  }

  @Test
  public void mutantsOfTheSendFail () {
    String messages = read(MESSAGES);
    caught(sendViolations(messages.replaceFirst("sendFiles\\(sendButton, files, true,", "sendFiles(sendButton, files, false,")), "the rows sent one by one");
    caught(sendViolations(messages.replace("AlbumPlan.merge(functions)", "new ArrayList<>(functions)")), "the rows' sends not merged");
    caught(sendViolations(messages.replaceFirst("final TdApi\\.FormattedText caption = inputView != null \\? inputView\\.getOutputText\\(applyMarkdown\\) : null;",
      "final TdApi.FormattedText caption = null; sendText(applyMarkdown, sendOptions);")), "the text sent apart from the rows");
    caught(sendViolations(messages.replace("if (hasAttachedFiles()) all.addAll(attachedFiles.getCurrentItems());", "")), "a paste replacing the rows");
  }

  @Test
  public void mutantsOfTheShareFail () {
    String share = read(SHARE), main = read(MAIN);
    caught(shareViolations(share.replace("openChat.runWithLong(chat.getAnyId());", ""), main), "the tap sending instead of opening");
    caught(shareViolations(share, main.replace("shareArgs.setSuslikOpenChat(", "shareArgs.toString(")), "no open-chat for shares");
  }
}

package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * One message is one bubble (owner: pictures and files sent with text "still separate" when the photo was a bubble of
 * its own and the PDF with the text a second one). The engine gives every part of a gateway message one album with the
 * pictures first (TdFactory.albumIds, mediaFirst: MultiFileTest, AttachPlanTest, AttachFlowTest); this reads the
 * sources (run from sus/, as CI does) for how Telegram X draws that album:
 *
 * <ul>
 * <li>TGMessage.wouldCombineWith asks the bubble (suslikJoins) before Telegram's rule that keeps photos, files and music
 *     apart;</li>
 * <li>a bubble that starts with pictures (TGMessageMedia) takes files, music and voice as rows under them, sizes the
 *     pictures as a thumbnail over the rows, draws the rows and puts the text under the rows;</li>
 * <li>a bubble of files (TGMessageFile) takes music and voice too.</li>
 * </ul>
 *
 * The emulator's attach-plus page checks the drawn result (demo-bubble-where: one bubble, a picture, a file row and the
 * text). The mutants at the end put the split back into the real source and expect the guard to say so.
 */
public class OneBubbleGuardTest {
  static final Path DATA = ComposerPickersGuardTest.JAVA.resolve("org/thunderdog/challegram/data");
  static final Path MESSAGE = DATA.resolve("TGMessage.java");
  static final Path MEDIA = DATA.resolve("TGMessageMedia.java");
  static final Path FILE = DATA.resolve("TGMessageFile.java");

  static String code (String s) {
    return ComposerPickersGuardTest.code(s);
  }

  /** The body of the first method named [name] in [source] (braces counted), or "". */
  static String method (String source, String name) {
    java.util.regex.Matcher m = Pattern.compile("\\b" + Pattern.quote(name) + "\\s*\\([^)]*\\)\\s*\\{").matcher(source);
    if (!m.find()) return "";
    int depth = 1, i = m.end();
    while (i < source.length() && depth > 0) {
      char ch = source.charAt(i++);
      if (ch == '{') depth++;
      else if (ch == '}') depth--;
    }
    return source.substring(m.end(), i - 1);
  }

  /** What breaks one message being one bubble; empty when the three keep it. */
  static List<String> violations (String message, String media, String file) {
    List<String> out = new ArrayList<>();
    String combine = method(code(message), "wouldCombineWith");
    int joins = combine.indexOf("if (suslikJoins(message))");
    int telegram = combine.indexOf("TD.getCombineMode(msg)");
    if (joins < 0 || telegram < 0 || joins > telegram || !combine.substring(joins).matches("(?s)if \\(suslikJoins\\(message\\)\\)\\s*\\{\\s*return true;.*")) {
      out.add("TGMessage.wouldCombineWith: Telegram's kinds decide before the bubble (suslikJoins)");
    }
    String m = code(media);
    if (!method(m, "suslikJoins").replaceAll("\\s+", " ").contains("return isAcceptedMessageContent(other.content) || suslikIsFile(other.content);")) {
      out.add("TGMessageMedia.suslikJoins: files are not taken into the pictures' bubble");
    }
    String isFile = method(m, "suslikIsFile");
    for (String kind : new String[] {"MessageDocument", "MessageAudio", "MessageVoiceNote"}) {
      if (!isFile.contains("TdApi." + kind + ".CONSTRUCTOR")) out.add("TGMessageMedia.suslikIsFile: no " + kind);
    }
    String combined = method(m, "onMessageCombinedWithOtherMessage");
    if (!Pattern.compile("(?s)if \\(suslikIsFile\\(otherMessage\\.content\\)\\).*suslikFiles\\.add\\(").matcher(combined).find()) {
      out.add("TGMessageMedia.onMessageCombinedWithOtherMessage: a file part is not a row of the bubble");
    }
    String build = method(m, "buildContent");
    if (!build.contains("if (!suslikFiles.isEmpty())") || !build.contains("SUSLIK_MIXED_WIDTH") || !build.contains("row.component.buildLayout(")) {
      out.add("TGMessageMedia.buildContent: the pictures are not a thumbnail over the rows");
    }
    String draw = method(m, "drawContent");
    if (!draw.contains(".component.draw(")) out.add("TGMessageMedia.drawContent: the rows are not drawn");
    if (!draw.contains("mosaicWrapper.getHeight() + suslikRowsHeight() + Screen.dp(TEXT_MARGIN)")) out.add("TGMessageMedia.drawContent: the text is not under the rows");
    if (!method(m, "getContentHeight").contains("suslikRowsHeight()")) out.add("TGMessageMedia.getContentHeight: the rows take no room");
    if (!method(m, "drawBubbleTimeOverContent").contains("suslikFiles.isEmpty()")) out.add("TGMessageMedia: the time is drawn over the last row");
    if (!method(code(file), "suslikJoins").contains("TGMessageMedia.suslikIsFile(other.content)")) {
      out.add("TGMessageFile.suslikJoins: music and voice are not rows of the files' bubble");
    }
    return out;
  }

  @Test
  public void oneMessageIsOneBubble () {
    assertEquals(new ArrayList<String>(), violations(read(MESSAGE), read(MEDIA), read(FILE)));
  }

  static String read (Path p) {
    return ComposerPickersGuardTest.read(p);
  }

  // --- Mutants: each puts a split back and the guard must see it ---

  private static String mutate (String source, String from, String to) {
    assertFalse("the mutant's anchor is gone: " + from, !source.contains(from));
    return source.replace(from, to);
  }

  @Test
  public void telegramsKindsDecidingAgainIsCaught () {
    String message = mutate(read(MESSAGE), "if (suslikJoins(message)) {\n      return true;\n    }\n", "");
    assertFalse(violations(message, read(MEDIA), read(FILE)).isEmpty());
  }

  @Test
  public void aPicturesBubbleRefusingFilesIsCaught () {
    String media = mutate(read(MEDIA), "return isAcceptedMessageContent(other.content) || suslikIsFile(other.content);", "return isAcceptedMessageContent(other.content);");
    assertFalse(violations(read(MESSAGE), media, read(FILE)).isEmpty());
  }

  @Test
  public void rowsNotDrawnIsCaught () {
    String media = mutate(read(MEDIA), "suslikFiles.get(i).component.draw(", "suslikFiles.get(i).component.getHeight(); if (false) suslikFiles.get(i).component.toString(");
    assertFalse(violations(read(MESSAGE), media, read(FILE)).isEmpty());
  }

  @Test
  public void fullWidthPicturesOverRowsAreCaught () {
    String media = mutate(read(MEDIA), "if (!suslikFiles.isEmpty()) {\n      // The pictures", "if (false) {\n      // The pictures");
    assertFalse(violations(read(MESSAGE), media, read(FILE)).isEmpty());
  }

  @Test
  public void textOverTheRowsIsCaught () {
    String media = mutate(read(MEDIA), "mosaicWrapper.getHeight() + suslikRowsHeight() + Screen.dp(TEXT_MARGIN)", "mosaicWrapper.getHeight() + Screen.dp(TEXT_MARGIN)");
    assertFalse(violations(read(MESSAGE), media, read(FILE)).isEmpty());
  }
}

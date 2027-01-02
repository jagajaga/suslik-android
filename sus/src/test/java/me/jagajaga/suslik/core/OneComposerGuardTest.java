package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One composer in every chat, and a clean recording screen (the review's L4 and the recording bugs). Read from the
 * sources (run from sus/):
 *
 * <ul>
 * <li>MessagesController always builds the one composer, a pill and a send square: no switch to another one (such a
 *     switch was decided once per chat screen from glass, theme and preview state, so some chats kept an old bar),
 *     and it takes its places (text, "+", mic, send) from GlassComposer alone;</li>
 * <li>the buttons' row is "+", mic and send, its views listed in full: no emoji button (the keyboard has its own),
 *     no camera and no "Use system camera" setting; nothing opens Telegram X's emoji panel, message options included
 *     (they hid the keyboard behind it);</li>
 * <li>recording hides the field's placeholder, lets the circle around the mic reach the screen's edge (its
 *     parents stop clipping it), and has no view-once button (the engine has no view-once).</li>
 * </ul>
 */
public class OneComposerGuardTest {
  static final Path TGX = UpstreamPromosGuardTest.TGX;
  static final String MESSAGES = UpstreamPromosGuardTest.code(TGX.resolve("ui/MessagesController.java"));
  static final String RECORDER = UpstreamPromosGuardTest.code(TGX.resolve("player/RecordAudioVideoController.java"));
  static final String INPUT = UpstreamPromosGuardTest.code(TGX.resolve("component/chat/InputView.java"));
  static final String THEME = UpstreamPromosGuardTest.code(TGX.resolve("ui/SettingsThemeController.java"));

  static int count (String haystack, String needle) {
    int n = 0;
    for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) n++;
    return n;
  }

  @Test
  public void everyChatGetsTheOneComposer () {
    assertFalse("no switch to another composer", MESSAGES.contains("suslikTwoLevel") || MESSAGES.contains("suslikGlassComposer"));
    assertEquals("the chat builds the composer once", 1, count(MESSAGES, "new me.jagajaga.suslik.ui.glass.GlassComposer()"));
    assertTrue("the field's room is the composer's", MESSAGES.contains("GlassComposer.apply(inputView);"));
    for (String place : new String[] {"PLUS_CENTER_DP", "MIC_CENTER_DP", "SEND_CENTER_DP"}) {
      assertTrue(place + " places its button", MESSAGES.contains("GlassComposer." + place));
    }
    assertTrue("the recording's mic is on the send square", RECORDER.contains("GlassComposer.SEND_CENTER_DP"));
    for (Path p : TelegramChannelsGuardTest.sources()) {
      String code = UpstreamPromosGuardTest.code(p);
      assertFalse(p + " builds another composer", Pattern.compile("new [\\w.]*GlassComposer\\((true|false)\\)").matcher(code).find());
    }
  }

  /** Picking Material, One UI or another theme restyles an open chat: what was measured once is measured again. */
  @Test
  public void anOpenChatFollowsTheLook () {
    String change = UpstreamPromosGuardTest.body(MESSAGES, "public void onThemeChanged (");
    for (String part : new String[] {"suslikResizeFloating(scrollToBottomButtonWrap", "suslikSetPlusIcon()", "headerCell.suslikRestyle()", "GlassComposer.restyle(replyBarView.getBackground())", "suslikCommentsTray.restyle()", "manager.rebuildLayouts()"}) {
      assertTrue("a change of look calls " + part, change.contains(part));
    }
  }

  @Test
  public void theRowIsPlusMicAndSend () {
    Matcher m = Pattern.compile("attachButtons\\.addView\\(([^)]*)\\)").matcher(MESSAGES);
    StringBuilder added = new StringBuilder();
    while (m.find()) added.append(m.group(1)).append(' ');
    // The whole row, so nothing joins it unseen. The first three are Telegram's own and stay hidden in Suslik's chats.
    assertEquals("the buttons before Send", "commandButton silentButton scheduleButton recordButton ", added.toString());
    assertFalse("no camera handled in a chat", MESSAGES.contains("R.id.btn_camera"));
    assertFalse("no Use system camera setting", THEME.contains("R.string.CameraUseSystem"));
  }

  /** No emoji button, and no other way to Telegram X's emoji panel: a chat never makes the panel's frame. */
  @Test
  public void aChatHasNoEmojiPanel () {
    assertFalse("no emoji button handled in a chat", MESSAGES.contains("R.id.msg_emoji"));
    assertFalse("a chat never makes the emoji panel", MESSAGES.contains("new KeyboardFrameLayout("));
    assertFalse("a chat never shows the emoji panel", MESSAGES.contains("setEmojiShown(true"));
    String open = UpstreamPromosGuardTest.body(MESSAGES, "private void prepareToShowMessageOptions (");
    assertTrue("message options hide the keyboard itself", open.contains("hideSoftwareKeyboard();"));
    String closed = UpstreamPromosGuardTest.body(MESSAGES, "private void onHideMessageOptions (");
    assertTrue("and bring it back", closed.contains("showKeyboard();"));
  }

  @Test
  public void recordingScreenIsClean () {
    String state = UpstreamPromosGuardTest.body(MESSAGES, "public void onRecordStateChanged (");
    assertTrue("recording hides the placeholder", state.contains("inputView.setPlaceholderHidden(isRecording"));
    String draw = UpstreamPromosGuardTest.body(INPUT, "protected void onDraw (");
    assertTrue("the placeholder's alpha follows that", draw.contains("(1f - placeholderHidden.getFloatValue())"));
    String apply = UpstreamPromosGuardTest.body(RECORDER, "private void suslikApplyComposer (");
    assertTrue("the circle's parents do not clip it", apply.contains("setClipChildren(false)"));
    assertFalse("no view-once", RECORDER.contains("MessageSelfDestructType") || RECORDER.contains("Disposable"));
    assertFalse("the view-once button is gone", Files.exists(TGX.resolve("player/RecordDisposableSwitchButton.java")));
  }
}

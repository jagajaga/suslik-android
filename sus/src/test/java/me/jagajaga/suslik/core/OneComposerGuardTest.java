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
 * <li>MessagesController always builds the two-level composer: no switch between it and Telegram X's one-line bar
 *     (that switch was decided once per chat screen from glass, theme and preview state, so some chats kept the
 *     old bar), and nothing in the app builds a one-level GlassComposer;</li>
 * <li>the buttons' row is "+", emoji, mic and send: no camera in it and no camera click handled, no "Use system
 *     camera" setting;</li>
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
  public void everyChatGetsTheTwoLevelComposer () {
    assertFalse("no switch to a one-line composer", MESSAGES.contains("suslikTwoLevel") || MESSAGES.contains("suslikGlassComposer"));
    assertEquals("the chat builds the two-level composer once", 1, count(MESSAGES, "new me.jagajaga.suslik.ui.glass.GlassComposer(true)"));
    assertTrue("its text gets the upper level", MESSAGES.contains("GlassComposer.applyTwoLevel(inputView);"));
    for (Path p : TelegramChannelsGuardTest.sources()) {
      String code = UpstreamPromosGuardTest.code(p);
      assertFalse(p + " builds a one-level composer", Pattern.compile("GlassComposer\\((false)?\\)").matcher(code).find());
    }
  }

  @Test
  public void theRowIsPlusEmojiMicAndSend () {
    Matcher m = Pattern.compile("attachButtons\\.addView\\((\\w+)\\)").matcher(MESSAGES);
    StringBuilder added = new StringBuilder();
    while (m.find()) added.append(m.group(1)).append(' ');
    String row = added.toString();
    assertTrue("the emoji button is in the row: " + row, row.contains("emojiButton "));
    assertTrue("the mic is in the row: " + row, row.contains("recordButton "));
    assertFalse("no camera in the row: " + row, row.contains("cameraButton"));
    assertFalse("no camera handled in a chat", MESSAGES.contains("R.id.btn_camera"));
    assertFalse("no Use system camera setting", THEME.contains("R.string.CameraUseSystem"));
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

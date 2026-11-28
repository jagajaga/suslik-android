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

/**
 * The composer attaches through the system's pickers and records voice only (owner, 2026-11-28). Read from the sources
 * (run from sus/, as CI does):
 *
 * <ul>
 * <li>the composer (MessagesController, its record button, ui/SusAttach) never names Telegram X's attach sheet
 *     (MediaLayout, its MediaBottom* pages, the media-replace picker), and its "+" opens SusAttach;</li>
 * <li>nothing in the composer or the recorder reaches Telegram X's round-video recorder: no round camera, no switch to
 *     video mode, no video message, and Telegram X's switch for it is off;</li>
 * <li>the app asks for no photo or video storage access (the system pickers need none) and keeps the microphone.</li>
 * </ul>
 *
 * The mutants at the end put each forbidden thing back into the real source and expect the guard to say so.
 */
public class ComposerPickersGuardTest {
  static final Path JAVA = Paths.get("../app/src/main/java");
  static final Path MESSAGES = JAVA.resolve("org/thunderdog/challegram/ui/MessagesController.java");
  static final Path RECORD_BUTTON = JAVA.resolve("org/thunderdog/challegram/component/chat/VoiceVideoButtonView.java");
  static final Path RECORDER = JAVA.resolve("org/thunderdog/challegram/player/RecordAudioVideoController.java");
  static final Path ROUND_VIDEO_RECORDER = JAVA.resolve("org/thunderdog/challegram/player/RoundVideoRecorder.java");
  static final Path CONFIG = JAVA.resolve("org/thunderdog/challegram/config/Config.java");
  static final Path ATTACH = JAVA.resolve("me/jagajaga/suslik/ui/SusAttach.kt");
  static final Path MANIFEST = Paths.get("../app/src/main/AndroidManifest.xml");

  static String read (Path p) {
    try {
      return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  /** The code without comments: a comment may name what it no longer uses. */
  static String code (String s) {
    s = s.replaceAll("(?s)/\\*.*?\\*/", "");
    return s.replaceAll("(?m)//.*$", "");
  }

  /**
   * Telegram X's attach sheet: the sheet, making its pages, the managers that open it. The file rows' data types that
   * live in its files page (MediaBottomFilesController.MusicEntry, createItem) are not the sheet.
   */
  static final Pattern ATTACH_SHEET = Pattern.compile(
    "\\bMediaLayout\\b|\\bMediaLayoutManager\\b|\\bnew\\s+MediaBottom\\w*|\\bnew\\s+MediaToReplacePickerManager\\s*\\(|\\bopenMediaView\\s*\\(");

  /** Telegram X's round-video recording: its recorder, its camera mode, the voice/video switch, the message itself. */
  static final Pattern ROUND_VIDEO = Pattern.compile(
    "\\bRoundVideoRecorder\\b|\\bMODE_ROUND_VIDEO\\b|\\bsetPreferVideoMode\\s*\\(|\\bInputMessageVideoNote\\b|\\bHoldToVideo\\b|\\bvideoIcon\\b|\\bsetInVideoMode\\s*\\(");

  /** What the composer's sources break; empty when they keep the rules. */
  static List<String> composerViolations (String messages, String recordButton, String attach) {
    List<String> out = new ArrayList<>();
    String[][] files = {{"MessagesController", messages}, {"VoiceVideoButtonView", recordButton}, {"SusAttach", attach}};
    for (String[] f : files) {
      String c = code(f[1]);
      for (Pattern p : new Pattern[] {ATTACH_SHEET, ROUND_VIDEO}) {
        Matcher m = p.matcher(c);
        while (m.find()) out.add(f[0] + ": " + m.group());
      }
    }
    String m = code(messages);
    if (Pattern.compile("mediaButton\\s*=\\s*new\\s+CameraAccessImageView").matcher(m).find()) {
      out.add("MessagesController: the \"+\" is a camera button again (a swipe up from it opens the camera)");
    }
    Matcher plus = Pattern.compile("viewId == R\\.id\\.msg_attach\\) \\{([^}]*)\\}").matcher(m);
    if (!plus.find() || !plus.group(1).contains("SusAttach.open(")) out.add("MessagesController: the \"+\" does not open SusAttach");
    String a = code(attach);
    for (String need : new String[] {"PickMultipleVisualMedia", "ACTION_OPEN_DOCUMENT"}) {
      if (!a.contains(need)) out.add("SusAttach: no " + need);
    }
    return out;
  }

  /**
   * What lets the recorder start a round video; empty when nothing does. Telegram X's round-video recorder itself is
   * gone: its class, the recorder's video mode, the video message it sent.
   */
  static List<String> recorderViolations (String recorder, String config) {
    List<String> out = new ArrayList<>();
    Matcher m = Pattern.compile("\\bMODE_ROUND_VIDEO\\b|\\btakeCameraOwnership\\s*\\(|\\bsetInVideoMode\\s*\\("
      + "|\\bRoundVideoRecorder\\b|\\bRECORD_MODE_VIDEO\\w*|\\bInputMessageVideoNote\\b").matcher(code(recorder));
    while (m.find()) out.add("RecordAudioVideoController: " + m.group());
    if (!Pattern.compile("ROUND_VIDEOS_RECORD_SUPPORTED\\s*=\\s*false\\s*;").matcher(code(config)).find()) {
      out.add("Config: ROUND_VIDEOS_RECORD_SUPPORTED is not false");
    }
    return out;
  }

  /** Storage access the app must not ask for, and the microphone it must keep. */
  static List<String> manifestViolations (String manifest) {
    List<String> out = new ArrayList<>();
    String m = manifest.replaceAll("(?s)<!--.*?-->", "");
    Matcher p = Pattern.compile("<uses-permission[^>]*android:name=\"android\\.permission\\.([A-Z_]+)\"[^>]*>").matcher(m);
    boolean mic = false;
    while (p.find()) {
      String name = p.group(1);
      boolean removed = p.group().contains("tools:node=\"remove\"");
      if (name.equals("RECORD_AUDIO") && !removed) mic = true;
      if ((name.equals("READ_MEDIA_IMAGES") || name.equals("READ_MEDIA_VIDEO") || name.equals("READ_MEDIA_VISUAL_USER_SELECTED")) && !removed) {
        out.add("manifest asks for " + name);
      }
      if (name.equals("READ_EXTERNAL_STORAGE")) {
        out.add("manifest names READ_EXTERNAL_STORAGE (Meeting Sync's own, up to Android 12, is the only one)");
      }
    }
    for (String gone : new String[] {"READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO"}) {
      if (!Pattern.compile("android\\.permission\\." + gone + "\"\\s+tools:node=\"remove\"").matcher(m).find()) {
        out.add("manifest does not remove " + gone + " (a library could bring it back)");
      }
    }
    if (!mic) out.add("manifest lost the microphone (RECORD_AUDIO)");
    return out;
  }

  @Test
  public void theComposerUsesTheSystemPickersOnly () {
    assertEquals(new ArrayList<String>(), composerViolations(read(MESSAGES), read(RECORD_BUTTON), read(ATTACH)));
  }

  @Test
  public void nothingCanStartARoundVideo () {
    assertEquals(new ArrayList<String>(), recorderViolations(read(RECORDER), read(CONFIG)));
    assertFalse("Telegram X's round-video recorder is back", Files.exists(ROUND_VIDEO_RECORDER));
  }

  @Test
  public void noPhotoOrVideoStorageAccessButTheMicrophone () {
    assertEquals(new ArrayList<String>(), manifestViolations(read(MANIFEST)));
  }

  // Mutants: each puts one forbidden thing back into the real source; the guard must name it.

  private static void caught (List<String> violations, String what) {
    assertFalse("the guard missed: " + what, violations.isEmpty());
  }

  @Test
  public void mutantsOfTheComposerFail () {
    String messages = read(MESSAGES), button = read(RECORD_BUTTON), attach = read(ATTACH);
    String end = "\n}\n";
    String[] composerMutants = {
      "  void m () { MediaLayout layout = new MediaLayout(this); layout.show(); }",
      "  void m () { new MediaBottomGalleryController(null); }",
      "  void m () { new MediaToReplacePickerManager(this).openMediaView(null, 0, null, false, this, null); }",
      "  void m () { openMediaView(false, false); }",
      "  void m () { Settings.instance().setPreferVideoMode(true); }",
      "  void m () { new RoundVideoRecorder(null, null, 0, 0); }",
      "  void m () { showBottomHint(R.string.HoldToVideo); }",
      "  void m () { tdlib.sendMessage(0, null, null, null, new TdApi.InputMessageVideoNote(null, null), null); }",
    };
    for (String mutant : composerMutants) {
      caught(composerViolations(messages.substring(0, messages.lastIndexOf('}')) + mutant + end, button, attach), "MessagesController + " + mutant);
      caught(composerViolations(messages, button.substring(0, button.lastIndexOf('}')) + mutant + end, attach), "VoiceVideoButtonView + " + mutant);
    }
    caught(composerViolations(messages, button, attach + "\nfun m() { MediaLayout(null).show() }\n"), "SusAttach opening the sheet");
    caught(composerViolations(messages.replaceFirst("mediaButton = new \\w+\\(", "mediaButton = new CameraAccessImageView("), button, attach),
      "the \"+\" as a camera button");
    caught(composerViolations(messages.replaceFirst("SusAttach\\.open\\(", "SusAttach.toString("), button, attach), "the \"+\" not opening SusAttach");
    caught(composerViolations(messages, button, attach.replace("PickMultipleVisualMedia", "PickSomethingElse")), "no system photo picker");
    caught(composerViolations(messages, button, attach.replace("ACTION_OPEN_DOCUMENT", "ACTION_GET_CONTENT")), "no document picker");
  }

  @Test
  public void mutantsOfTheRecorderFail () {
    String recorder = read(RECORDER), config = read(CONFIG);
    String body = recorder.substring(0, recorder.lastIndexOf('}'));
    caught(recorderViolations(body + "  void m () { context.takeCameraOwnership(new ViewController.CameraOpenOptions().mode(CameraController.MODE_ROUND_VIDEO)); }\n}\n", config),
      "the recorder opening the round camera");
    caught(recorderViolations(body + "  void m () { voiceVideoButtonView.setInVideoMode(true, true); }\n}\n", config), "the button switched to video");
    caught(recorderViolations(body + "  private static final int RECORD_MODE_VIDEO = 2;\n}\n", config), "the recorder's video mode back");
    caught(recorderViolations(body + "  void m (RoundVideoRecorder.Delegate d) { }\n}\n", config), "the round-video recorder back");
    caught(recorderViolations(body + "  void m () { tdlib.sendMessage(0, null, null, null, new TdApi.InputMessageVideoNote(null, null), null); }\n}\n", config),
      "the recorder sending a video message");
    caught(recorderViolations(recorder, config.replaceFirst("ROUND_VIDEOS_RECORD_SUPPORTED\\s*=\\s*false", "ROUND_VIDEOS_RECORD_SUPPORTED = true")),
      "Telegram X's switch back on");
  }

  @Test
  public void mutantsOfTheManifestFail () {
    String manifest = read(MANIFEST);
    int at = manifest.indexOf("<uses-permission");
    assertTrue(at > 0);
    String[] added = {
      "<uses-permission android:name=\"android.permission.READ_MEDIA_IMAGES\" />",
      "<uses-permission android:name=\"android.permission.READ_MEDIA_VIDEO\" />",
      "<uses-permission android:name=\"android.permission.READ_EXTERNAL_STORAGE\" />",
      "<uses-permission android:name=\"android.permission.READ_MEDIA_VISUAL_USER_SELECTED\" />",
    };
    for (String a : added) caught(manifestViolations(manifest.substring(0, at) + a + "\n  " + manifest.substring(at)), a);
    caught(manifestViolations(manifest.replaceAll("<uses-permission android:name=\"android\\.permission\\.RECORD_AUDIO\"\\s*/>", "")), "no microphone");
    caught(manifestViolations(manifest.replaceAll("android\\.permission\\.READ_MEDIA_IMAGES\"\\s+tools:node=\"remove\"", "android.permission.READ_MEDIA_AUDIO\"")),
      "READ_MEDIA_IMAGES no longer removed");
  }
}

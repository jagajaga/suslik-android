package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Method;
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
 * The owner's rule for the live meeting assistant (2026-11-20): "transcript only — no audio ever stored anywhere". Read
 * from the sources (run from sus/, as CI does):
 *
 * <ul>
 * <li>no live file writes anything to disk (no file streams, app folders, MediaStore, MediaRecorder);</li>
 * <li>the microphone (AudioRecord) is opened in one file only, SusLiveEars, whose sound goes nowhere but the pipe to the
 *     on-device recognizer (createPipe) and never to the network;</li>
 * <li>the recognizer's own sound buffers are dropped (onBufferReceived does nothing);</li>
 * <li>the gateway socket carries text only: LiveSession.Socket has send(String) and close() and nothing else, the
 *     OkHttp socket never names ByteString, and every frame passes LiveSession.textOnly on its way out.</li>
 * </ul>
 */
public class LiveNoAudioGuardTest {
  static final Path LIVE = Paths.get("../app/src/main/java/me/jagajaga/suslik/live");
  static final Path SUSLIK = Paths.get("../app/src/main/java/me/jagajaga/suslik");
  static final Path CORE = Paths.get("src/main/java/me/jagajaga/suslik/core");

  static String read (Path p) {
    try {
      return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  /** The code without comments and string contents (a comment may say "audio"). */
  static String code (Path p) {
    String s = read(p);
    s = s.replaceAll("(?s)/\\*.*?\\*/", "");
    s = s.replaceAll("(?m)//.*$", "");
    return s;
  }

  static List<Path> liveFiles () throws IOException {
    List<Path> out = new ArrayList<>();
    try (Stream<Path> s = Files.list(LIVE)) {
      out.addAll(s.filter(p -> p.toString().endsWith(".kt") || p.toString().endsWith(".java")).sorted().collect(Collectors.toList()));
    }
    for (String f : new String[] {"LiveSession.java", "LiveTranscript.java", "LiveText.java", "DemoLive.java"}) out.add(CORE.resolve(f));
    return out;
  }

  static final Pattern DISK = Pattern.compile(
    "FileOutputStream|FileWriter|RandomAccessFile|openFileOutput|Files\\.write|Files\\.newOutputStream|createTempFile|"
      + "MediaStore|cacheDir|filesDir|getCacheDir|getFilesDir|getExternalFilesDir|externalCacheDir|getExternalStorage|"
      + "MediaRecorder\\(|setOutputFile|MediaMuxer|ParcelFileDescriptor\\.open\\(|\\.wav\\b|\\.pcm\\b|\\.m4a\\b|\\.ogg\\b|SharedPreferences.*(pcm|chunk)");

  @Test
  public void liveCodeWritesNothingToDisk () throws IOException {
    List<Path> files = liveFiles();
    assertTrue("the live files are where this test looks: " + files, files.size() >= 9);
    for (Path f : files) {
      Matcher m = DISK.matcher(code(f));
      assertFalse(f + " writes to disk (" + (m.find() ? m.group() : "") + ")", DISK.matcher(code(f)).find());
    }
  }

  @Test
  public void theMicrophoneIsOpenedInOneFileAndFeedsOnlyThePipe () throws IOException {
    List<Path> withMic;
    try (Stream<Path> s = Files.walk(SUSLIK)) {
      withMic = s.filter(p -> p.toString().endsWith(".kt") || p.toString().endsWith(".java"))
        .filter(p -> code(p).matches("(?s).*\\bAudioRecord\\b.*")).collect(Collectors.toList());
    }
    assertEquals("AudioRecord only in SusLiveEars", java.util.Collections.singletonList(LIVE.resolve("SusLiveEars.kt")), withMic);
    String ears = code(LIVE.resolve("SusLiveEars.kt"));
    assertTrue("the pipe to the recognizer", ears.contains("ParcelFileDescriptor.createPipe()"));
    assertTrue("the write end of that pipe is the only sink", ears.contains("attach(pipe[1])"));
    assertTrue("sink is a pipe end, nothing else", ears.contains("private var sink: ParcelFileDescriptor?"));
    Matcher w = Pattern.compile("\\.write\\(").matcher(ears);
    int writes = 0;
    while (w.find()) writes++;
    assertEquals("one write: a chunk into the pipe", 1, writes);
    assertTrue(ears.contains("Os.write(to.fileDescriptor, chunk, off, chunk.size - off)"));
    for (String f : new String[] {"SusLiveEars.kt", "SusLiveQuestion.kt", "SusLiveLanguages.kt", "SusLiveService.kt", "SusLiveTile.kt"}) {
      String c = code(LIVE.resolve(f));
      assertFalse(f + " talks to the network", c.matches("(?s).*(okhttp3|java\\.net\\.|HttpURLConnection|SusFunctions\\.Api|LiveSession\\.Socket|\\.send\\().*"));
    }
  }

  @Test
  public void theRecognizersSoundBuffersAreDropped () throws IOException {
    Pattern buf = Pattern.compile("override fun onBufferReceived\\(buffer: ByteArray\\?\\) \\{([^}]*)\\}");
    int found = 0;
    for (Path f : liveFiles()) {
      Matcher m = buf.matcher(code(f));
      while (m.find()) {
        found++;
        assertEquals(f + ": onBufferReceived must do nothing", "", m.group(1).trim());
      }
    }
    assertTrue("every recognition listener is checked (ears, its stop, the question)", found >= 3);
  }

  @Test
  public void theSocketCarriesTextOnly () throws IOException {
    List<String> methods = new ArrayList<>();
    for (Method m : LiveSession.Socket.class.getDeclaredMethods()) {
      methods.add(m.getName() + java.util.Arrays.toString(m.getParameterTypes()));
    }
    java.util.Collections.sort(methods);
    assertEquals(java.util.Arrays.asList("close[]", "send[class java.lang.String]"), methods);
    String socket = code(LIVE.resolve("SusLiveSocket.kt"));
    assertFalse("the OkHttp socket sends bytes", socket.matches("(?s).*(ByteString|toByteString|okio\\.).*"));
    assertTrue(socket.contains("override fun send(text: String): Boolean = socket.send(text)"));
    String session = code(CORE.resolve("LiveSession.java"));
    Matcher send = Pattern.compile("(?s)private boolean send \\(JSONObject f\\) \\{(.*?)\\n  \\}").matcher(session);
    assertTrue(send.find());
    assertTrue("every frame is checked before it leaves", send.group(1).contains("textOnly(f);"));
    assertTrue(send.group(1).indexOf("textOnly(f);") < send.group(1).indexOf("s.send("));
    // The same field names the gateway refuses (suslik-gateway src/live.js AUDIO_KEY).
    assertEquals("audio|pcm|wav|sample|opus|m4a|mp3|aac|flac|caf|blob|bytes|buffer", LiveSession.AUDIO_KEY.pattern());
  }

  @Test
  public void onlyTheLiveSocketReachesTheGatewaysLiveRoute () throws IOException {
    List<Path> hits;
    try (Stream<Path> s = Files.walk(SUSLIK)) {
      hits = s.filter(p -> p.toString().endsWith(".kt") || p.toString().endsWith(".java"))
        .filter(p -> code(p).contains("/api/v1/live")).collect(Collectors.toList());
    }
    assertEquals(java.util.Collections.singletonList(LIVE.resolve("SusLiveSocket.kt")), hits);
  }
}

package me.jagajaga.suslik.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Where Telegram X decodes and caches message pictures, read from the sources (run from sus/, as CI does). The owner's
 * sent screenshots were empty bubbles five times (2026-11-02 … 11-22) because a photo alone in its bubble was decoded
 * at the file's full size and the image cache recycled it on the way in. These fail when someone puts either back.
 */
public class ImageBudgetGuardTest {
  static final Path APP = Paths.get("../app/src/main/java/org/thunderdog/challegram");

  static String code (Path p) {
    try {
      String s = new String(Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
      return s.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  /** The body of the method [name] (from its signature to the matching brace). */
  static String method (String code, String name) {
    Matcher m = Pattern.compile("\\b" + Pattern.quote(name) + "\\s*\\([^)]*\\)\\s*\\{").matcher(code);
    assertTrue("no method " + name, m.find());
    int depth = 0;
    for (int i = m.end() - 1; i < code.length(); i++) {
      char c = code.charAt(i);
      if (c == '{') depth++;
      if (c == '}' && --depth == 0) return code.substring(m.end(), i);
    }
    throw new AssertionError("unbalanced " + name);
  }

  @Test
  public void theCacheNeverTakesAPictureBiggerThanItself () {
    String put = method(code(APP.resolve("loader/ImageCache.java")), "putBitmap");
    int check = put.indexOf("ImageBudget.fitsCache(");
    int store = put.indexOf("memcache.put(");
    assertTrue("putBitmap must ask ImageBudget.fitsCache", check >= 0);
    assertTrue("memcache.put must come after the check", store > check);
    assertFalse("memcache.put twice", put.indexOf("memcache.put(", store + 1) >= 0);
  }

  @Test
  public void noPictureIsDecodedAtTheFilesFullSize () throws IOException {
    // setImageScaling(0) / setSize(0) on a message picture = decode the whole file (a 1440x3120 original = 18.0 MB).
    try (Stream<Path> files = Files.walk(APP.resolve("data"))) {
      files.filter(p -> p.toString().endsWith(".java")).forEach(p -> {
        String c = code(p);
        assertFalse(p + " decodes a picture at full size", c.contains("setImageScaling(0)"));
      });
    }
    String mosaic = code(APP.resolve("data/MosaicWrapper.java"));
    assertTrue("a photo alone in its bubble is scaled to its cell", mosaic.contains("suslikScaleToCell("));
    String wrapper = method(code(APP.resolve("data/MediaWrapper.java")), "suslikScaleToCell");
    assertTrue(wrapper.contains("ImageBudget.decodeLimit("));
  }

  @Test
  public void aRecycledPictureIsNeverShownAsLoaded () {
    String set = method(code(APP.resolve("loader/ImageReceiver.java")), "setBundleOrIgnore");
    assertTrue("a bitmap recycled on arrival is counted and dropped", set.contains("isRecycled()") && set.contains("imgRecycledOnArrival"));
  }
}

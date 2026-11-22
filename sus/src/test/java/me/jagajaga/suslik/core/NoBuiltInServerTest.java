package me.jagajaga.suslik.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The app ships with no server (owner, before the public release): a fresh install asks for one, and a signed-in app
 * talks only to the server of its saved session. Read from the sources (run from sus/, as CI does): Suslik's code never
 * takes a server from the build (BuildConfig.DOWNLOAD_URL is Telegram X's "download page" link, not a gateway), and
 * the sign-in screen's server field starts empty.
 */
public class NoBuiltInServerTest {
  private static final Path SUSLIK = Paths.get("../app/src/main/java/me/jagajaga/suslik");
  private static final Path LOGIN = SUSLIK.resolve("ui/SusLoginController.java");

  private static String read (Path p) {
    try {
      return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new AssertionError("cannot read " + p.toAbsolutePath(), e);
    }
  }

  @Test public void suslikCodeTakesNoServerFromTheBuild () throws IOException {
    assertTrue("run from sus/: " + SUSLIK.toAbsolutePath(), Files.isDirectory(SUSLIK));
    List<Path> files;
    try (Stream<Path> s = Files.walk(SUSLIK)) {
      files = s.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".kt")).collect(Collectors.toList());
    }
    Pattern built = Pattern.compile("BuildConfig\\.DOWNLOAD_URL|DEFAULT_SERVER");
    for (Path p : files) {
      assertFalse(p + " takes a server from the build", built.matcher(read(p)).find());
    }
  }

  @Test public void signInServerFieldStartsEmpty () {
    String src = read(LOGIN);
    int at = src.indexOf("R.id.edit_suslikServer, 0,");
    assertTrue("server field not found in " + LOGIN, at >= 0);
    String item = src.substring(at, src.indexOf(';', at));
    assertTrue("the server field must start empty: " + item, item.contains(".setStringValue(\"\")"));
  }
}

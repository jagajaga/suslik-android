package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The refresh component (sus Freshness, app cache/*) words nothing itself: every word it shows is in the resource
 * freshness/words.json, in English and Russian, and a Russian phone gets the Russian ones. Run from sus/, as CI does.
 */
// feature: cache.offline
public class FreshnessWordsTest {
  static final Path CORE = Paths.get("src/main/java/me/jagajaga/suslik/core/Freshness.java");
  static final Path CACHE = Paths.get("../app/src/main/java/me/jagajaga/suslik/cache");

  /**
   * Literals of the component that look like words but are never shown: a hash's name, the timeout matcher, the
   * engine's network messages it recognises, the accessibility hooks the emulator gate reads (they carry the shown,
   * translated words after them), and the capsule's log states.
   */
  static final Set<String> NOT_SHOWN = new HashSet<>(Arrays.asList(
    "SHA-256", "(?i)time(d)?\\\\s?out|after \\\\d+ ?ms",
    "network error", "unable to resolve", "failed to connect", "timed out", "no connection", "нет соединения",
    "sync · ", "sync problem · $message",
    "failed shown", "offline shown", "updating shown"));

  static String code (String src) {
    return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
  }

  /** A literal that reads as words on a screen: a sentence, a capitalised word, an ellipsis (a key such as "refused." is none). */
  static boolean looksShown (String t) {
    if (!t.matches("(?s).*\\p{L}.*")) return false;
    return t.contains(" ") || Character.isUpperCase(t.codePointAt(0)) || t.contains("…");
  }

  static List<String> ownWords (Path p) throws IOException {
    List<String> out = new ArrayList<>();
    String[] lines = code(new String(Files.readAllBytes(p), StandardCharsets.UTF_8)).split("\n", -1);
    Pattern lit = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
    for (int i = 0; i < lines.length; i++) {
      // the log and a broken build's exceptions are for whoever reads the log, not the screen
      if (lines[i].contains("Log.") || lines[i].contains("Exception(")) continue;
      Matcher m = lit.matcher(lines[i]);
      while (m.find()) {
        String t = m.group(1);
        if (looksShown(t) && !NOT_SHOWN.contains(t)) out.add(p.getFileName() + ":" + (i + 1) + " \"" + t + "\"");
      }
    }
    return out;
  }

  @Test public void theComponentWordsNothingItself () throws IOException {
    assertTrue("run from sus/: " + CACHE.toAbsolutePath(), Files.isDirectory(CACHE));
    List<Path> files = new ArrayList<>();
    files.add(CORE);
    try (Stream<Path> s = Files.list(CACHE)) {
      files.addAll(s.filter(p -> p.toString().endsWith(".kt")).sorted().collect(Collectors.toList()));
    }
    assertTrue(files.size() >= 5);
    List<String> found = new ArrayList<>();
    for (Path p : files) found.addAll(ownWords(p));
    assertTrue("the refresh component words something itself (put it in freshness/words.json, en and ru):\n" + String.join("\n", found), found.isEmpty());
  }

  static JSONObject langs () throws Exception {
    return new JSONObject(new String(Files.readAllBytes(Paths.get("src/main/resources/freshness/words.json")), StandardCharsets.UTF_8)).getJSONObject("langs");
  }

  static Set<String> keys (JSONObject o) {
    Set<String> out = new HashSet<>();
    for (Iterator<String> it = o.keys(); it.hasNext(); ) out.add(it.next());
    return out;
  }

  @Test public void englishAndRussianHaveEveryWord () throws Exception {
    JSONObject en = langs().getJSONObject("en"), ru = langs().getJSONObject("ru");
    Set<String> plain = new HashSet<>();
    for (String k : keys(en)) if (!k.contains("#")) plain.add(k);
    for (String k : keys(ru)) if (!k.contains("#")) plain.add(k);
    for (String k : plain) {
      assertTrue("en lacks " + k, en.has(k));
      assertTrue("ru lacks " + k, ru.has(k));
      if (!k.equals("lang") && !k.startsWith("refused.because") && !k.startsWith("refused.alone"))
        assertTrue("ru " + k + " is the English one", !en.getString(k).equals(ru.getString(k)));
    }
    for (String f : new String[] {"one", "other"}) assertTrue("en age.day#" + f, en.has("age.day#" + f));
    for (String f : new String[] {"one", "few", "many"}) assertTrue("ru age.day#" + f, ru.has("age.day#" + f));
  }

  static final long NOW = 1_800_000_000_000L;

  static <T> T in (Locale l, java.util.function.Supplier<T> f) {
    Locale was = Locale.getDefault();
    Locale.setDefault(l);
    try {
      return f.get();
    } finally {
      Locale.setDefault(was);
    }
  }

  static String off (long secondsAgo) {
    return Freshness.offline(NOW - secondsAgo * 1000L, NOW);
  }

  @Test public void aRussianPhoneGetsRussian () {
    Locale ru = new Locale("ru", "RU");
    assertEquals("Нет связи", in(ru, () -> Freshness.offline(0, NOW)));
    assertEquals("Нет связи · обновлено только что", in(ru, () -> off(20)));
    assertEquals("Нет связи · обновлено 5 мин назад", in(ru, () -> off(5 * 60)));
    assertEquals("Нет связи · обновлено 3 ч назад", in(ru, () -> off(3 * 3600)));
    assertEquals("Нет связи · обновлено 1 день назад", in(ru, () -> off(86400)));
    assertEquals("Нет связи · обновлено 2 дня назад", in(ru, () -> off(2 * 86400)));
    assertEquals("Нет связи · обновлено 5 дней назад", in(ru, () -> off(5 * 86400)));
    assertEquals("Нет связи · обновлено 21 день назад", in(ru, () -> off(21 * 86400)));
    assertEquals("Не удалось обновить", in(ru, Freshness::couldNotUpdate));
    assertEquals("Обновление…", in(ru, Freshness::updating));
    assertEquals("Повторить", in(ru, Freshness::retry));
    assertEquals("Попробовать снова", in(ru, Freshness::tryAgain));
    assertEquals("Вход не выполнен", in(ru, Freshness::notSignedIn));
    assertEquals("Нет связи. Эта страница ещё не сохранена на этом устройстве.", in(ru, () -> Freshness.nothingSaved(Freshness.Failure.OFFLINE, "")));
    assertEquals("Сервер не ответил за 15 с.", in(ru, () -> Freshness.nothingSaved(Freshness.Failure.TIMEOUT, "")));
    assertEquals("Не удалось связаться с сервером.", in(ru, () -> Freshness.nothingSaved(Freshness.Failure.UNREACHABLE, "")));
    assertEquals("Не удалось загрузить.", in(ru, () -> Freshness.nothingSaved(Freshness.Failure.SERVER, "")));
    assertEquals("Архив не изменён.", in(ru, () -> Freshness.refused("archived", null)));
    assertEquals("Входящие не изменены: нет прав", in(ru, () -> Freshness.refused("inbox:1", "нет прав")));
  }

  @Test public void anEnglishPhoneAndAnyOtherGetEnglish () {
    for (Locale l : new Locale[] {Locale.US, Locale.UK, new Locale("es", "ES"), Locale.ROOT}) {
      assertEquals(l.toString(), "Offline · updated 5 min ago", in(l, () -> off(5 * 60)));
      assertEquals(l.toString(), "Offline · updated 1 day ago", in(l, () -> off(86400)));
      assertEquals(l.toString(), "Offline · updated 12 days ago", in(l, () -> off(12 * 86400)));
      assertEquals(l.toString(), "Couldn't update", in(l, Freshness::couldNotUpdate));
      assertEquals(l.toString(), "The chat's name was not changed: no rights", in(l, () -> Freshness.refused("title", "no rights")));
      assertEquals(l.toString(), "The change was not saved.", in(l, () -> Freshness.refused("read", "")));
      assertEquals(l.toString(), "Not signed in", in(l, Freshness::notSignedIn));
    }
  }
}

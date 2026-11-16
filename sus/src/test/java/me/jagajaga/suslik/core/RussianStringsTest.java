package me.jagajaga.suslik.core;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Russian UI (i18n.ru): every Telegram X string has its Russian in values-ru (Telegram X's Russian pack, and Suslik's
 * own in strings_suslik.xml), or is listed in scripts/ru-english-only.txt with why it stays English. A string added
 * without either fails here, as does a listed one that has Russian after all.
 */
public class RussianStringsTest {
  private static final Path RES = Paths.get("..", "app", "src", "main", "res");
  private static final Pattern NAME = Pattern.compile("<string name=\"([^\"]+)\"");
  private static final Pattern PLACEHOLDER = Pattern.compile("%(\\d+\\$)?[sdf]");

  private static Set<String> names (Path file) throws IOException {
    Set<String> out = new LinkedHashSet<>();
    Matcher m = NAME.matcher(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    while (m.find()) out.add(m.group(1));
    return out;
  }

  private static java.util.Map<String, String> values (Path file) throws IOException {
    java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
    Matcher m = Pattern.compile("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", Pattern.DOTALL).matcher(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    while (m.find()) out.put(m.group(1), m.group(2));
    return out;
  }

  private static Set<String> placeholders (String s) {
    Set<String> out = new java.util.TreeSet<>();
    Matcher m = PLACEHOLDER.matcher(s);
    while (m.find()) out.add(m.group());
    return out;
  }

  @Test
  public void everyStringHasRussianOrSaysWhyNot () throws IOException {
    java.util.Map<String, String> en = values(RES.resolve("values/strings.xml"));
    java.util.Map<String, String> ru = values(RES.resolve("values-ru/strings.xml"));
    ru.putAll(values(RES.resolve("values-ru/strings_suslik.xml")));
    Set<String> english = new LinkedHashSet<>();
    for (String line : Files.readAllLines(Paths.get("..", "scripts", "ru-english-only.txt"), StandardCharsets.UTF_8)) {
      if (line.isEmpty() || line.startsWith("#")) continue;
      english.add(line.split("\\s+", 2)[0]);
    }
    List<String> missing = new ArrayList<>(), both = new ArrayList<>(), stale = new ArrayList<>(), broken = new ArrayList<>();
    for (String k : en.keySet()) {
      if (k.startsWith("language_")) continue; // the built-in pack's own settings: Lang counts plurals in English
      boolean has = ru.containsKey(k);
      if (!has && !english.contains(k)) missing.add(k);
      if (has && english.contains(k)) both.add(k);
      if (has && !placeholders(ru.get(k)).equals(placeholders(en.get(k)))) broken.add(k);
    }
    for (String k : english) if (!en.containsKey(k)) stale.add(k);
    // A plural's Russian _few / _many have no English of their own (Lang's generated.xml declares them empty).
    for (String k : ru.keySet()) if (!en.containsKey(k) && !isRussianForm(k, en)) stale.add(k);
    assertTrue("no Russian (add it to values-ru, or the key and why to scripts/ru-english-only.txt): " + missing, missing.isEmpty());
    assertTrue("listed as English-only but translated: " + both, both.isEmpty());
    assertTrue("not a string any more: " + stale, stale.isEmpty());
    assertTrue("Russian with other placeholders than the English (a crash at format time): " + broken, broken.isEmpty());
    assertTrue("values-ru lost the pack: " + ru.size(), ru.size() > 5000);
    assertTrue(names(RES.resolve("values-ru/strings.xml")).size() == values(RES.resolve("values-ru/strings.xml")).size());
  }

  private static boolean isRussianForm (String key, java.util.Map<String, String> en) {
    if (!key.endsWith("_few") && !key.endsWith("_many")) return false;
    String stem = key.substring(0, key.lastIndexOf('_'));
    return en.containsKey(stem + "_other") && en.containsKey(stem + "_one");
  }

  /**
   * Plurals count in Russian (1 чат, 2 чата, 5 чатов, 21 чат): Lang takes the rule from suslik_plural_code ("ru" in
   * values-ru) and needs a translated plural's four forms; one with only _one / _other counts in English, so a Russian
   * plural missing a form would read "2 чатов".
   */
  @Test
  public void aRussianPluralHasItsFourForms () throws IOException {
    java.util.Map<String, String> en = values(RES.resolve("values/strings.xml"));
    java.util.Map<String, String> ru = values(RES.resolve("values-ru/strings.xml"));
    java.util.Map<String, String> own = values(RES.resolve("values-ru/strings_suslik.xml"));
    assertTrue("English counts in English", "en".equals(en.get("suslik_plural_code")));
    assertTrue("Russian counts in Russian", "ru".equals(own.get("suslik_plural_code")));
    assertTrue("dates and weekdays are Russian", "ru-RU".equals(own.get("language_dateFormatLocale")));
    List<String> incomplete = new ArrayList<>(), broken = new ArrayList<>();
    int plurals = 0;
    for (String k : ru.keySet()) {
      if (!k.endsWith("_other") || !en.containsKey(k)) continue;
      String stem = k.substring(0, k.length() - "_other".length());
      if (!en.containsKey(stem + "_one")) continue; // a name that only ends like a plural
      if (!ru.containsKey(stem + "_one")) continue; // its _one stays English (ru-english-only.txt): it counts in English
      plurals++;
      for (String form : new String[] {"_one", "_few", "_many"}) {
        String v = ru.get(stem + form);
        if (v == null || v.trim().isEmpty()) incomplete.add(stem + form);
        else if (!placeholders(v).equals(placeholders(en.get(k)))) broken.add(stem + form);
      }
    }
    assertTrue("values-ru lost its plurals: " + plurals, plurals > 500);
    assertTrue("Russian plurals without a form (they would count in English): " + incomplete, incomplete.isEmpty());
    assertTrue("a plural form with other placeholders than the English: " + broken, broken.isEmpty());
    assertTrue("xChats", "%1$s чата".equals(ru.get("xChats_few")) && "%1$s чатов".equals(ru.get("xChats_many")) && "%1$s чат".equals(ru.get("xChats_one")));
  }
}

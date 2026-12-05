package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Clear cache says what can be lost: it can delete unsent voice messages and files, which may be the only copies.
 * Read from the sources (run from sus/, as CI does), without their comments:
 *
 * <ul>
 * <li>the question and the Storage page's hint, found by their constants (still 68 and 69), are exactly these texts,
 *     and there is one plain text on one line for every constant;</li>
 * <li>each is used once in all of app/src/main: the question as the question of the Clear cache row's confirm, the
 *     hint as a description row of the Storage page;</li>
 * <li>SusAppPages.kt clears the cache once, inside that confirm (braces matched).</li>
 * </ul>
 *
 * It does not prove that a text fits, what a screen reader says or what is deleted. Clearing still deletes unsent files.
 */
public class ClearCacheWordsGuardTest {
  static final Path MAIN = Paths.get("../app/src/main");
  static final String STRINGS = "java/me/jagajaga/suslik/ui/SusStrings.java";
  static final String PAGES = "java/me/jagajaga/suslik/settings/SusAppPages.kt";

  static final String QUESTION = "Delete the cached files on this device? This can include voice messages and files that haven't been sent. They may be the only copies, and this can't be undone. Other files can be downloaded again only if your server still has them.";
  static final String HINT = "Cached files on this device can include voice messages and files that haven't been sent, which may be the only copies. Clearing them can't be undone. It doesn't delete chats or message text, but other files deleted here can be downloaded again only if your server still has them.";

  static final String ROW = "add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, str(SusStrings.STORAGE_HINT), false))";
  static final String CONFIRM = "R.id.btn_suslikStorageWipe -> if (!clearing) confirm(str(SusStrings.STORAGE_CLEAR_CONFIRM), str(SusStrings.CLEAR_CACHE), R.drawable.baseline_delete_24) {";
  static final String PATH = "\"local:clear-cache\"";
  static final String CALL = "api(\"POST\", " + PATH + ")";

  // The problems' names.
  static final String PLAIN = "a text is not one plain string on one line";
  static final String NUMBERS = "the constants are not one number for each text";
  static final String QUESTION_NUMBER = "STORAGE_CLEAR_CONFIRM is not 68";
  static final String HINT_NUMBER = "STORAGE_HINT is not 69";
  static final String QUESTION_TEXT = "the question's text";
  static final String HINT_TEXT = "the hint's text";
  static final String QUESTION_USES = "the question is not used exactly once";
  static final String HINT_USES = "the hint is not used exactly once";
  static final String HINT_ROW = "the hint is not a description row of the Storage page";
  static final String ASKS = "the Clear cache row does not ask the question";
  static final String CALLS = "SusAppPages.kt does not clear the cache exactly once";
  static final String INSIDE = "the cache is cleared outside the confirm";

  /** A source, every character in its place: [code] has its comments blanked, [bare] its texts too (not the code in Kotlin's ${}). */
  static class Lexed {
    final String source;
    final boolean kotlin;
    final char[] noComments, noTexts;
    final String code, bare;
    int at;

    Lexed (String name, String source) {
      this.source = source;
      kotlin = name.endsWith(".kt");
      noComments = source.toCharArray();
      noTexts = source.toCharArray();
      readCode(false);
      code = new String(noComments);
      bare = new String(noTexts);
    }

    void blank (char[] out, int end) {
      for (int i = at; i < end; i++) if (out[i] != '\n') out[i] = ' ';
    }

    /** To the end, or to the } that closes a template. */
    void readCode (boolean template) {
      int depth = 0;
      while (at < source.length()) {
        char c = source.charAt(at);
        if (source.startsWith("//", at) || source.startsWith("/*", at)) {
          int end = commentEnd();
          blank(noComments, end);
          blank(noTexts, end);
          at = end;
        } else if (c == '"' || c == '\'') {
          readText();
        } else {
          if (template && c == '{') depth++;
          if (template && c == '}' && depth-- == 0) return;
          at++;
        }
      }
    }

    int commentEnd () {
      if (source.startsWith("//", at)) {
        int end = source.indexOf('\n', at);
        return end < 0 ? source.length() : end;
      }
      int depth = 1;
      for (int i = at + 2; i < source.length(); i++) {
        if (source.startsWith("*/", i)) {
          if (--depth == 0) return i + 2;
          i++;
        } else if (kotlin && source.startsWith("/*", i)) { // Kotlin's comments nest
          depth++;
          i++;
        }
      }
      throw new AssertionError("a comment does not end");
    }

    void readText () {
      boolean block = source.startsWith("\"\"\"", at);
      String quote = block ? "\"\"\"" : source.substring(at, at + 1);
      at += quote.length();
      while (at < source.length()) {
        if (source.startsWith(quote, at)) {
          at += quote.length();
          while (block && at < source.length() && source.charAt(at) == '"') at++; // Kotlin: a block may end with more quotes
          return;
        }
        if (kotlin && quote.charAt(0) == '"' && source.startsWith("${", at)) {
          blank(noTexts, at + 1);
          at += 2;
          readCode(true);
          at++;
          continue;
        }
        if (!block && source.charAt(at) == '\n') break;
        int end = Math.min(source.length(), at + (source.charAt(at) == '\\' && !(kotlin && block) ? 2 : 1));
        blank(noTexts, end);
        at = end;
      }
      throw new AssertionError("a text does not end");
    }
  }

  /** Where the block of [start] (once in [bare], from [from] to [to]) is, inside its braces; null when it isn't there once. */
  static int[] block (String bare, String start, int from, int to) {
    int found = bare.indexOf(start, from);
    if (found < 0 || found >= to) return null;
    int again = bare.indexOf(start, found + 1);
    if (again >= 0 && again < to) return null;
    int open = bare.indexOf('{', found), depth = 0;
    for (int i = open; i >= 0 && i < to; i++) {
      char c = bare.charAt(i);
      if (c == '{') depth++;
      else if (c == '}' && --depth == 0) return new int[] {open + 1, i};
    }
    return null;
  }

  static int count (String source, String word) {
    Matcher m = Pattern.compile("\\b" + word + "\\b").matcher(source);
    int n = 0;
    while (m.find()) n++;
    return n;
  }

  /** The text of a Java string's contents. */
  static String decode (String s) {
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c != '\\') {
        out.append(c);
        continue;
      }
      c = s.charAt(++i);
      if (c == 'u') {
        out.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
        i += 4;
      } else if (c == 'n') out.append('\n');
      else if (c == 't') out.append('\t');
      else if (c == '"' || c == '\'' || c == '\\') out.append(c);
      else throw new AssertionError("unknown escape \\" + c + " in " + s);
    }
    return out.toString();
  }

  static final Pattern TEXT = Pattern.compile("\\s*\"((?:[^\"\\\\]|\\\\.)*)\",\\s*");
  static final Pattern CONSTANT = Pattern.compile("\\s*(\\w+) = (\\d+)\\s*");

  static void checkTexts (List<String> out, Lexed strings) {
    int[] array = block(strings.bare, "private static final String[] STRINGS = {", 0, strings.bare.length());
    assertTrue("the texts were not found", array != null);
    List<String> texts = new ArrayList<>();
    boolean plain = true;
    for (String line : strings.code.substring(array[0], array[1]).split("\n")) {
      if (line.trim().isEmpty()) continue;
      Matcher m = TEXT.matcher(line);
      boolean ok = m.matches();
      plain &= ok;
      texts.add(ok ? decode(m.group(1)) : null);
    }
    if (!plain) out.add(PLAIN);

    String declaration = "public static final int\n";
    int start = strings.bare.indexOf(declaration);
    assertTrue("the constants were not found", start >= 0);
    Map<String, Integer> constants = new HashMap<>();
    boolean each = true;
    for (String one : strings.bare.substring(start + declaration.length(), strings.bare.indexOf(';', start)).split(",")) {
      Matcher m = CONSTANT.matcher(one);
      if (!m.matches() || constants.put(m.group(1), Integer.parseInt(m.group(2))) != null) each = false;
    }
    // All different, from 0 to the last text.
    each &= constants.size() == texts.size() && new HashSet<>(constants.values()).size() == texts.size();
    for (int n : constants.values()) each &= n < texts.size();
    if (!each) out.add(NUMBERS);

    Integer question = constants.get("STORAGE_CLEAR_CONFIRM"), hint = constants.get("STORAGE_HINT");
    if (question == null || question != 68) out.add(QUESTION_NUMBER);
    if (hint == null || hint != 69) out.add(HINT_NUMBER);
    if (question == null || question >= texts.size() || !QUESTION.equals(texts.get(question))) out.add(QUESTION_TEXT);
    if (hint == null || hint >= texts.size() || !HINT.equals(texts.get(hint))) out.add(HINT_TEXT);
  }

  static void checkUses (List<String> out, Map<String, Lexed> files) {
    int question = 0, hint = 0;
    for (Lexed f : files.values()) {
      question += count(f.bare, "STORAGE_CLEAR_CONFIRM");
      hint += count(f.bare, "STORAGE_HINT");
    }
    // Each is also named once where it is declared.
    Lexed strings = files.get(STRINGS);
    if (question != 2 || count(strings.bare, "STORAGE_CLEAR_CONFIRM") != 1) out.add(QUESTION_USES);
    if (hint != 2 || count(strings.bare, "STORAGE_HINT") != 1) out.add(HINT_USES);
  }

  /** The row is a statement of its own, after another row, directly in items(): no condition around it. */
  static boolean hintRow (String bare, int[] page) {
    int[] items = block(bare, "override fun items(): List<ListItem> = buildList {", page[0], page[1]);
    if (items == null) return false;
    String rows = bare.substring(items[0], items[1]);
    Matcher m = Pattern.compile("\n *add\\([^\n]*\\)\\s*\n *" + Pattern.quote(ROW) + " *\n").matcher(rows);
    if (!m.find()) return false;
    int depth = 0;
    for (char c : rows.substring(0, m.end()).toCharArray()) depth += c == '{' ? 1 : c == '}' ? -1 : 0;
    return depth == 0;
  }

  static void checkPage (List<String> out, Lexed pages) {
    int[] page = block(pages.bare, "class SusStorageController(", 0, pages.bare.length());
    assertTrue("the Storage page was not found", page != null);
    if (!hintRow(pages.bare, page)) out.add(HINT_ROW);

    int[] click = block(pages.bare, "override fun onClick(v: View) {", page[0], page[1]);
    int[] confirm = click == null ? null : block(pages.bare, CONFIRM, click[0], click[1]);
    // block() starts at the first brace after the start of CONFIRM: its own last one.
    if (confirm == null) out.add(ASKS);

    int calls = 0;
    boolean inside = true;
    for (int i = pages.code.indexOf(PATH); i >= 0; i = pages.code.indexOf(PATH, i + 1)) {
      calls++;
      int call = i - CALL.indexOf(PATH);
      inside &= call >= 0 && pages.code.startsWith(CALL, call) && pages.bare.startsWith("api(", call)
        && confirm != null && call >= confirm[0] && call < confirm[1];
    }
    if (calls != 1) out.add(CALLS);
    if (!inside) out.add(INSIDE);
  }

  static List<String> problems (Map<String, String> sources) {
    Map<String, Lexed> files = new TreeMap<>();
    for (Map.Entry<String, String> e : sources.entrySet()) files.put(e.getKey(), new Lexed(e.getKey(), e.getValue()));
    List<String> out = new ArrayList<>();
    checkTexts(out, files.get(STRINGS));
    checkUses(out, files);
    checkPage(out, files.get(PAGES));
    return out;
  }

  static Map<String, String> read;

  /** The two files, and every other source in app/src/main that names one of the two constants. */
  static synchronized Map<String, String> sources () {
    if (read == null) {
      List<Path> all;
      try (Stream<Path> s = Files.walk(MAIN)) {
        all = s.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".kt")).collect(Collectors.toList());
      } catch (IOException e) {
        throw new AssertionError("cannot list " + MAIN, e);
      }
      assertTrue("app sources found under " + MAIN + ": " + all.size(), all.size() > 100);
      Map<String, String> found = new TreeMap<>();
      for (Path p : all) {
        String name = MAIN.relativize(p).toString().replace('\\', '/');
        String source = LiveNoAudioGuardTest.read(p);
        if (name.equals(STRINGS) || name.equals(PAGES) || source.contains("STORAGE_CLEAR_CONFIRM") || source.contains("STORAGE_HINT")) {
          found.put(name, source);
        }
      }
      assertTrue("the two files were not found: " + found.keySet(), found.containsKey(STRINGS) && found.containsKey(PAGES));
      read = found;
    }
    return new TreeMap<>(read);
  }

  static List<String> only (String... names) {
    List<String> found = problems(sources());
    found.retainAll(List.of(names));
    return found;
  }

  // ---- the sources: the two text tests fail on the old texts, the rest pass on them too

  @Test
  public void theQuestionSaysWhatCanBeLost () {
    assertEquals(List.of(), only(QUESTION_TEXT));
  }

  @Test
  public void theHintSaysItToo () {
    assertEquals(List.of(), only(HINT_TEXT));
  }

  @Test
  public void theNumbersAndTextsMatch () {
    assertEquals(List.of(), only(PLAIN, NUMBERS, QUESTION_NUMBER, HINT_NUMBER));
  }

  @Test
  public void eachIsUsedOnceAndTheHintIsOnTheStoragePage () {
    assertEquals(List.of(), only(QUESTION_USES, HINT_USES, HINT_ROW));
  }

  @Test
  public void clearStillAsksFirst () {
    assertEquals(List.of(), only(ASKS, CALLS, INSIDE));
  }

  // ---- the mutants, on copies in memory

  static final String OLD_QUESTION = "Remove downloaded files from this device? They stay on your server and can be downloaded again.";
  static final String OLD_HINT = "Downloaded files and pictures kept on this device. Chats and messages live on your server and are not affected.";
  /** The first, rejected words. */
  static final String DRAFT_QUESTION = "Remove downloaded files, and recordings and files made for sending? This can include ones that haven't been sent. They may be the only copies, and this can't be undone. Downloads can be fetched again only if your server still has them.";
  static final String DRAFT_HINT = "Downloaded files, and recordings and files made for sending, kept on this device. Clear cache can delete ones that haven't been sent. It doesn't delete chats or messages, but an unsent message can lose its file.";

  static final String QUESTION_LINE = "    \"" + QUESTION + "\",\n";
  static final String HINT_LINE = "    \"" + HINT + "\",\n";
  static final String ROW_LINE = "    " + ROW + "\n";

  /** [from] (once in [source]) replaced by [to]. */
  static String change (String source, String from, String to) {
    int at = source.indexOf(from);
    assertTrue("missing: " + from, at >= 0);
    assertEquals("once: " + from, -1, source.indexOf(from, at + 1));
    String changed = source.substring(0, at) + to + source.substring(at + from.length());
    assertNotEquals(source, changed);
    return changed;
  }

  /** [source] as [file] must give exactly the [expected] problems (in their order), on sources that have none. */
  static void caught (String file, String source, String... expected) {
    Map<String, String> files = sources();
    assertEquals("the sources themselves", List.of(), problems(files));
    files.put(file, source);
    assertEquals(List.of(expected), problems(files));
  }

  static void caughtChange (String file, String from, String to, String... expected) {
    caught(file, change(sources().get(file), from, to), expected);
  }

  static void caughtQuestion (String text) {
    caughtChange(STRINGS, QUESTION_LINE, "    \"" + text + "\",\n", QUESTION_TEXT);
  }

  static void caughtHint (String text) {
    caughtChange(STRINGS, HINT_LINE, "    \"" + text + "\",\n", HINT_TEXT);
  }

  @Test
  public void mutantOldTexts () {
    caughtQuestion(OLD_QUESTION);
    caughtHint(OLD_HINT);
  }

  @Test
  public void mutantDraftTexts () {
    caughtQuestion(DRAFT_QUESTION);
    caughtHint(DRAFT_HINT);
  }

  @Test
  public void mutantEachSentenceDropped () {
    String[] question = QUESTION.split("(?<=[.?]) "), hint = HINT.split("(?<=[.?]) ");
    assertEquals(4, question.length);
    assertEquals(3, hint.length);
    for (int i = 0; i < question.length; i++) caughtQuestion(without(question, i));
    for (int i = 0; i < hint.length; i++) caughtHint(without(hint, i));
  }

  static String without (String[] sentences, int dropped) {
    List<String> kept = new ArrayList<>(List.of(sentences));
    kept.remove(dropped);
    return String.join(" ", kept);
  }

  @Test
  public void mutantFalsePromiseAdded () {
    caughtQuestion(QUESTION + " They stay on your server.");
    caughtHint(HINT + " They stay on your server.");
  }

  @Test
  public void mutantNotAffectedBackInTheHint () {
    caughtHint(HINT + " Chats and messages live on your server and are not affected.");
  }

  @Test
  public void mutantTextsSwapped () {
    caughtChange(STRINGS, QUESTION_LINE + HINT_LINE, HINT_LINE + QUESTION_LINE, QUESTION_TEXT, HINT_TEXT);
  }

  @Test
  public void mutantNumbersSwapped () {
    caughtChange(STRINGS, "STORAGE_CLEAR_CONFIRM = 68, STORAGE_HINT = 69,", "STORAGE_CLEAR_CONFIRM = 69, STORAGE_HINT = 68,",
      QUESTION_NUMBER, HINT_NUMBER, QUESTION_TEXT, HINT_TEXT);
  }

  @Test
  public void mutantNumbersAndTextsSwapped () {
    String swapped = change(sources().get(STRINGS), "STORAGE_CLEAR_CONFIRM = 68, STORAGE_HINT = 69,", "STORAGE_CLEAR_CONFIRM = 69, STORAGE_HINT = 68,");
    caught(STRINGS, change(swapped, QUESTION_LINE + HINT_LINE, HINT_LINE + QUESTION_LINE), QUESTION_NUMBER, HINT_NUMBER);
  }

  @Test
  public void mutantTextInsertedBefore () {
    caughtChange(STRINGS, QUESTION_LINE, "    \"Another text\",\n" + QUESTION_LINE, NUMBERS, QUESTION_TEXT, HINT_TEXT);
  }

  @Test
  public void mutantTextNotPlain () {
    caughtChange(STRINGS, HINT_LINE, "    \"Cached files\" + \" on this device\",\n", PLAIN, HINT_TEXT);
  }

  @Test
  public void mutantNumberUsedTwice () {
    caughtChange(STRINGS, "STORAGE_USED = 67,", "STORAGE_USED = 66,", NUMBERS);
  }

  @Test
  public void mutantCallMovedOutsideConfirm () {
    // The call stays below the confirm, in another row's branch: only the braces tell.
    caughtChange(PAGES, CONFIRM + "\n", CONFIRM + " }\n      R.id.btn_suslikStorageSize -> {\n", INSIDE);
  }

  @Test
  public void mutantSecondCall () {
    String second = "        " + CALL + " { }\n";
    caughtChange(PAGES, CONFIRM + "\n", CONFIRM + "\n" + second, CALLS);
    caughtChange(PAGES, "      R.id.btn_suslikAutoDl -> {\n        val modes", "      R.id.btn_suslikAutoDl -> {\n" + second + "        val modes",
      CALLS, INSIDE);
  }

  @Test
  public void mutantConfirmAsksAnotherText () {
    caughtChange(PAGES, "confirm(str(SusStrings.STORAGE_CLEAR_CONFIRM)", "confirm(str(SusStrings.STORAGE)", QUESTION_USES, ASKS, INSIDE);
  }

  @Test
  public void mutantConfirmCommentedOut () {
    String branch = "R.id.btn_suslikStorageWipe -> if (!clearing) ";
    String call = CONFIRM.substring(branch.length(), CONFIRM.length() - 2);
    caughtChange(PAGES, CONFIRM, branch + "/* " + call + " */ {", QUESTION_USES, ASKS, INSIDE);
    caughtChange(PAGES, CONFIRM, branch + "{ // " + call + " {", QUESTION_USES, ASKS, INSIDE);
    caughtChange(PAGES, CONFIRM, branch + "{\n        // " + CONFIRM, QUESTION_USES, ASKS, INSIDE);
  }

  @Test
  public void mutantHintRemoved () {
    caughtChange(PAGES, ROW_LINE, "", HINT_USES, HINT_ROW);
  }

  @Test
  public void mutantHintCommentedOut () {
    caughtChange(PAGES, ROW_LINE, "    // " + ROW + "\n", HINT_USES, HINT_ROW);
    caughtChange(PAGES, ROW_LINE, "    /*\n" + ROW_LINE + "    */\n", HINT_USES, HINT_ROW);
  }

  @Test
  public void mutantHintOnAnotherPage () {
    String other = "    add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, str(SusStrings.NOTIFY_SOUND_STYLE_HINT), false))\n";
    caught(PAGES, change(change(sources().get(PAGES), ROW_LINE, ""), other, other + ROW_LINE), HINT_ROW);
  }

  @Test
  public void mutantHintOnlySometimes () {
    caughtChange(PAGES, ROW_LINE, "    if (used > 0) {\n  " + ROW_LINE + "    }\n", HINT_ROW);
    caughtChange(PAGES, ROW_LINE, "    if (used > 0)\n  " + ROW_LINE, HINT_ROW);
    caughtChange(PAGES, ROW_LINE, "    if (used > 0)\n      // What can be lost.\n\n  " + ROW_LINE, HINT_ROW);
  }

  @Test
  public void commentOrBlankLineAboveTheHintIsNoProblem () {
    caughtChange(PAGES, ROW_LINE, "    // What can be lost.\n" + ROW_LINE);
    caughtChange(PAGES, ROW_LINE, "\n" + ROW_LINE);
  }

  @Test
  public void mutantUsedAgainInAnotherFile () {
    String file = "java/me/jagajaga/suslik/settings/Another.kt";
    caught(file, "fun another() = str(SusStrings.STORAGE_CLEAR_CONFIRM)\n", QUESTION_USES);
    caught(file, "fun another() = \"${str(SusStrings.STORAGE_HINT)}\"\n", HINT_USES);
  }
}

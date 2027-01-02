/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads the tags of a {@link Drawing} into a tree. Made for text a language model writes, which may be broken, hostile or
 * cut off in the middle (an answer being written), so this is not an XML parser: it never fails, resolves no names and
 * no addresses, and keeps what it can. A {@code <} or {@code &} that starts nothing is text; a closing tag closes
 * everything left open inside it; comments, document types and the insides of scripts and styles are dropped.
 *
 * <p>Limits: {@link #MAX_BYTES} of source and {@link #MAX_ELEMENTS}, where reading stops, and {@link #MAX_DEPTH}, below
 * which elements are dropped. What came before a limit stays.
 */
final class Markup {
  static final int MAX_BYTES = 100 * 1024, MAX_ELEMENTS = 1500, MAX_DEPTH = 24;
  private static final int MAX_ATTRIBUTES = 40;

  /** An element; names and attribute names are in lower case. */
  static final class Tag {
    final String name;
    final Map<String, String> attrs;
    /** {@link Tag}s and {@link String}s, decoded. */
    final List<Object> children = new ArrayList<>();
    /** False for an element the text ended in. */
    boolean closed;

    Tag (String name, Map<String, String> attrs) {
      this.name = name;
      this.attrs = attrs;
    }

    String get (String key) {
      return attrs.get(key);
    }

    /** All the text inside. */
    String text () {
      StringBuilder b = new StringBuilder();
      text(this, b);
      return b.toString();
    }

    private static void text (Tag t, StringBuilder b) {
      for (Object c : t.children) {
        if (c instanceof String) b.append((String) c);
        else if (((Tag) c).name.equals("br")) b.append('\n');
        else if (!((Tag) c).name.equals("title")) text((Tag) c, b);
      }
    }
  }

  /** Elements with nothing inside, closed or not ({@code <icon name="moon">} is as good as {@code <icon …/>}). */
  private static final Set<String> EMPTY = new HashSet<>(Arrays.asList("icon", "stop", "br", "hr", "img", "image", "use"));
  /** Elements that go with all that is in them. */
  private static final Set<String> DROPPED = new HashSet<>(Arrays.asList("script", "style", "symbol", "mask", "pattern", "filter", "desc", "metadata"));

  private final String s;
  private final int n;
  private int i;
  private int elements;
  private final List<Tag> stack = new ArrayList<>();

  private Markup (String s) {
    this.s = s;
    this.n = s.length();
  }

  /** The elements of {@code source} under one without a name. */
  static Tag read (String source) {
    Markup m = new Markup(cut(source));
    Tag root = new Tag("", new HashMap<>());
    m.stack.add(root);
    m.run();
    return root;
  }

  /** The start of {@code s} within {@link #MAX_BYTES} of UTF-8. */
  private static String cut (String s) {
    if (s.length() * 3L <= MAX_BYTES) return s;
    int bytes = 0;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      bytes += c < 0x80 ? 1 : c < 0x800 || Character.isSurrogate(c) ? 2 : 3;
      if (bytes > MAX_BYTES) return s.substring(0, i);
    }
    return s;
  }

  private Tag top () {
    return stack.get(stack.size() - 1);
  }

  private void run () {
    StringBuilder text = new StringBuilder();
    while (i < n) {
      char c = s.charAt(i);
      if (c != '<') {
        int to = c == '`' ? codeEnd() : i + 1;
        text.append(s, i, to);
        i = to;
        continue;
      }
      int skip = skipped();
      if (skip == n && i < n && !isTagAt(i)) {
        i = n; // a comment or document type the text ended in
        break;
      }
      if (skip > i) {
        i = skip;
        continue;
      }
      boolean closing = i + 1 < n && s.charAt(i + 1) == '/';
      if (i + 1 >= n || closing && i + 2 >= n) break; // whatever it is, it is not there yet
      if (!isTagAt(i)) {
        text.append(c);
        i++;
        continue;
      }
      int end = tagEnd(i);
      if (end == -1) break; // the tag is not complete
      if (end == -2) { // another tag starts inside it: this was no tag
        text.append(c);
        i++;
        continue;
      }
      flush(text);
      if (closing) close(s.substring(i + 2, end).trim().toLowerCase(Locale.ROOT));
      else if (!open(i + 1, end)) return;
      if (i <= end) i = end + 1;
    }
    flush(text);
  }

  /** The next end of a text, found once: the source may have a back quote at every other character. */
  private int textEnd = -1;

  /** In a text, {@code `a<b>`} is read as it stands: the end of the code that starts at {@link #i}, or just past the mark. */
  private int codeEnd () {
    if (!top().name.equals("text")) return i + 1;
    if (textEnd < i) {
      textEnd = s.indexOf("</text", i);
      if (textEnd < 0) textEnd = n;
    }
    int close = s.indexOf('`', i + 1);
    return close > 0 && close < textEnd ? close + 1 : i + 1;
  }

  private boolean isTagAt (int p) {
    int q = p + 1;
    if (q < n && s.charAt(q) == '/') q++;
    return q < n && isLetter(s.charAt(q));
  }

  private static boolean isLetter (char c) {
    return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
  }

  static boolean isSpace (char c) {
    return c == ' ' || c == '\n' || c == '\t' || c == '\r' || c == '\f';
  }

  /** The end of a comment, CDATA mark, instruction or document type at {@link #i}; {@link #i} when there is none. */
  private int skipped () {
    if (s.startsWith("<!--", i)) return after("-->", i + 4);
    if (s.startsWith("<![CDATA[", i)) return after("]]>", i + 9);
    if (s.startsWith("<?", i)) return after("?>", i + 2);
    if (!s.startsWith("<!", i)) return i;
    int end = s.indexOf('>', i), own = i;
    while (own < end && s.charAt(own) != '[') own++;
    if (own < end) { // with names of its own: all of them go
      int close = s.indexOf(']', own);
      return close < 0 ? n : after(">", close);
    }
    return end < 0 ? n : end + 1;
  }

  private int after (String mark, int from) {
    int e = s.indexOf(mark, from);
    return e < 0 ? n : e + mark.length();
  }

  /** The {@code >} of the tag at {@code p}; -1 when the text ends before it, -2 when another {@code <} comes first. */
  private int tagEnd (int p) {
    char quote = 0;
    int bare = -1;
    for (int k = p + 1; k < n; k++) {
      char c = s.charAt(k);
      if (quote != 0) {
        if (c == quote) quote = 0;
      } else if (c == '>') {
        return k;
      } else if (c == '<') {
        return -2;
      } else if (c == '"' || c == '\'') {
        // Only after "=": an apostrophe anywhere else is not a quote.
        int b = k - 1;
        while (b > p && isSpace(s.charAt(b))) b--;
        if (s.charAt(b) == '=') {
          quote = c;
          bare = k;
        }
      }
    }
    // A quote nobody closed: the tag ends at the first ">" after it, if there is one.
    if (quote != 0 && bare >= 0) {
      int e = s.indexOf('>', bare);
      if (e >= 0 && s.indexOf('<', e) >= 0) return e;
    }
    return -1;
  }

  private void flush (StringBuilder text) {
    if (text.length() == 0) return;
    top().children.add(decode(text.toString()));
    text.setLength(0);
  }

  /** False when there is no room for more elements. */
  private boolean open (int from, int end) {
    if (++elements > MAX_ELEMENTS) return false;
    int p = from;
    while (p < end && !isSpace(s.charAt(p)) && s.charAt(p) != '/') p++;
    String name = s.substring(from, p).toLowerCase(Locale.ROOT);
    if (name.startsWith("svg:")) name = name.substring(4);
    Map<String, String> attrs = new HashMap<>();
    boolean empty = attributes(p, end, attrs) || EMPTY.contains(name);
    if (DROPPED.contains(name)) {
      if (!empty) i = afterElement(name, end + 1);
      return true;
    }
    Tag t = new Tag(name, attrs);
    // The one on top without a name does not count.
    if (stack.size() <= MAX_DEPTH) top().children.add(t);
    if (empty) t.closed = true;
    else stack.add(t);
    return true;
  }

  /** Where {@code </name>} that ends the element ends; its inside is not read, and the same name may nest. */
  private int afterElement (String name, int from) {
    int depth = 1, p = from;
    boolean raw = name.equals("script") || name.equals("style");
    while (p < n) {
      p = s.indexOf('<', p);
      if (p < 0) return n;
      if (s.regionMatches(true, p + 1, "/" + name, 0, name.length() + 1)) {
        int e = s.indexOf('>', p);
        if (e < 0) return n;
        p = e + 1;
        if (--depth == 0) return p;
      } else {
        if (!raw && s.regionMatches(true, p + 1, name, 0, name.length())) {
          int e = s.indexOf('>', p);
          if (e > 0 && s.charAt(e - 1) != '/') depth++;
        }
        p++;
      }
    }
    return n;
  }

  /** Reads the attributes in [p, end); true when the tag closes itself. */
  private boolean attributes (int p, int end, Map<String, String> out) {
    boolean closes = false;
    while (p < end) {
      char c = s.charAt(p);
      if (isSpace(c) || c == '/') {
        if (c == '/') closes = true;
        p++;
        continue;
      }
      closes = false;
      int from = p;
      while (p < end && !isSpace(s.charAt(p)) && s.charAt(p) != '=' && s.charAt(p) != '/') p++;
      String key = s.substring(from, p).toLowerCase(Locale.ROOT);
      while (p < end && isSpace(s.charAt(p))) p++;
      if (p >= end || s.charAt(p) != '=') {
        if (p == from) p++;
        continue;
      }
      p++;
      while (p < end && isSpace(s.charAt(p))) p++;
      if (p >= end) break;
      char q = s.charAt(p);
      String value;
      if (q == '"' || q == '\'') {
        int e = s.indexOf(q, p + 1);
        if (e < 0 || e > end) e = end;
        value = s.substring(p + 1, e);
        p = e + 1;
      } else {
        int v = p;
        while (p < end && !isSpace(s.charAt(p)) && !(s.charAt(p) == '/' && p + 1 == end)) p++;
        value = s.substring(v, p);
      }
      if (!key.isEmpty() && out.size() < MAX_ATTRIBUTES && !out.containsKey(key)) out.put(key, decode(value).trim());
    }
    return closes;
  }

  private void close (String name) {
    if (name.startsWith("svg:")) name = name.substring(4);
    int at = stack.size() - 1;
    while (at > 0 && !stack.get(at).name.equals(name)) at--;
    if (at <= 0) return; // closes nothing that is open
    while (stack.size() > at) stack.remove(stack.size() - 1).closed = true;
  }

  /** The five names of XML and character numbers; any other name stays as it is written, so no text can define one. */
  static String decode (String t) {
    if (t.indexOf('&') < 0) return t;
    StringBuilder b = new StringBuilder(t.length());
    for (int k = 0; k < t.length(); k++) {
      char c = t.charAt(k);
      int e = c == '&' ? t.indexOf(';', k) : -1;
      String as = e < 0 || e - k > 10 ? null : entity(t.substring(k + 1, e));
      if (as == null) {
        b.append(c);
      } else {
        b.append(as);
        k = e;
      }
    }
    return b.toString();
  }

  private static String entity (String name) {
    switch (name) {
      case "amp": return "&";
      case "lt": return "<";
      case "gt": return ">";
      case "quot": return "\"";
      case "apos": return "'";
      default: break;
    }
    if (name.length() < 2 || name.charAt(0) != '#') return null;
    try {
      boolean hex = name.charAt(1) == 'x' || name.charAt(1) == 'X';
      int cp = hex ? Integer.parseInt(name.substring(2), 16) : Integer.parseInt(name.substring(1));
      if (cp < 32 || !Character.isValidCodePoint(cp) || cp >= 0xD800 && cp <= 0xDFFF) return "";
      return new String(Character.toChars(cp));
    } catch (NumberFormatException e) {
      return null;
    }
  }
}

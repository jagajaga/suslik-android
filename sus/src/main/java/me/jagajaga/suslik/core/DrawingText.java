/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The text of one {@code <text>} of a {@link Drawing}, measured once and broken into lines at any width. A word never
 * breaks, and a number stays with its unit ("22 750 ₽"); only a word longer than the whole drawing, an address mostly,
 * is cut, after a mark where there is one.
 */
final class DrawingText {
  static final float LINE_HEIGHT = 1.35f, PARAGRAPH_GAP = .5f;
  /** The narrowest column for a text of more than two lines. */
  static final float MIN_COLUMN = 120f;

  /** Letters in one look. */
  private static final class Piece {
    final String text;
    final DrawingLayout.Font font;
    final boolean code;
    final String link;
    float width;

    Piece (String text, DrawingLayout.Font font, boolean code, String link, float width) {
      this.text = text;
      this.font = font;
      this.code = code;
      this.link = link;
      this.width = width;
    }

    boolean looksLike (Piece p) {
      return font.equals(p.font) && code == p.code && (link == null ? p.link == null : link.equals(p.link));
    }
  }

  /** What does not break, and the space after it. */
  private static final class Word {
    final List<Piece> pieces = new ArrayList<>();
    float width, space;
  }

  private static final class Paragraph {
    final List<Word> words = new ArrayList<>();
    /** What stands left of it: a list's mark. */
    Word mark;
    float indent;
    /** Room above it, in lines. */
    float above;
    boolean rtl;
  }

  /** One drawn run of a line. */
  static final class Run {
    final String text;
    final DrawingLayout.Font font;
    final boolean code;
    final String link;
    final float x, width;

    Run (String text, DrawingLayout.Font font, boolean code, String link, float x, float width) {
      this.text = text;
      this.font = font;
      this.code = code;
      this.link = link;
      this.x = x;
      this.width = width;
    }
  }

  static final class Line {
    final List<Run> runs = new ArrayList<>();
    float top, width;
  }

  private final DrawingLayout.Measure measure;
  private final List<Paragraph> paragraphs = new ArrayList<>();
  private final int maxLines;
  final float lineHeight;
  private final DrawingLayout.Font font;
  /** The longest thing that does not break, and the longest line with no break at all. */
  final float longest, natural;
  /** The narrowest it stands well in. */
  final float min;

  DrawingText (TdApi.FormattedText t, float size, int weight, int maxLines, DrawingLayout.Measure measure) {
    this.measure = measure;
    this.maxLines = maxLines;
    this.font = new DrawingLayout.Font(size, weight == 0 ? 400 : weight, false, false);
    this.lineHeight = size * LINE_HEIGHT;
    read(t, size, weight);
    float l = 0, n = 0;
    for (Paragraph p : paragraphs) {
      float w = p.indent, space = 0;
      for (Word x : p.words) {
        l = Math.max(l, p.indent + x.width);
        w += space + x.width;
        space = x.space;
      }
      n = Math.max(n, w);
    }
    longest = l;
    natural = n;
    min = narrowest();
  }

  private float narrowest () {
    if (longest >= MIN_COLUMN || natural <= longest || lines(longest) <= 2) return longest;
    if (lines(MIN_COLUMN) > 2) return MIN_COLUMN;
    float lo = longest, hi = MIN_COLUMN;
    for (int i = 0; i < 5; i++) {
      float mid = (lo + hi) / 2;
      if (lines(mid) <= 2) hi = mid;
      else lo = mid;
    }
    return hi;
  }

  // ---------------------------------------------------------------------------------------------
  // Words

  private void read (TdApi.FormattedText t, float size, int weight) {
    String s = t.text;
    int n = s.length();
    int[] style = new int[n]; // 1 bold, 2 italic, 4 code
    String[] links = null;
    for (TdApi.TextEntity e : t.entities) {
      int flag = 0;
      String link = null;
      if (e.type instanceof TdApi.TextEntityTypeBold) flag = 1;
      else if (e.type instanceof TdApi.TextEntityTypeItalic) flag = 2;
      else if (Markdown.isCode(e.type)) flag = 4;
      else if (e.type instanceof TdApi.TextEntityTypeTextUrl) link = ((TdApi.TextEntityTypeTextUrl) e.type).url;
      else if (e.type instanceof TdApi.TextEntityTypeUrl) link = s.substring(e.offset, Math.min(n, e.offset + e.length));
      for (int i = Math.max(0, e.offset); i < Math.min(n, e.offset + e.length); i++) {
        style[i] |= flag;
        if (link != null) {
          if (links == null) links = new String[n];
          links[i] = link;
        }
      }
    }
    Matcher list = NUMBERED.matcher(s);
    numbered = list.find() && list.find();
    int from = 0, blank = 0;
    boolean first = true;
    while (from <= n) {
      int to = s.indexOf('\n', from);
      if (to < 0) to = n;
      if (s.substring(from, to).trim().isEmpty()) {
        blank++;
      } else {
        Paragraph p = paragraph(s, from, to, style, links, size, weight);
        p.above = first ? 0 : blank > 0 ? PARAGRAPH_GAP : p.mark != null ? .15f : 0;
        first = false;
        blank = 0;
        if (!p.words.isEmpty()) paragraphs.add(p);
      }
      from = to + 1;
    }
  }

  private Paragraph paragraph (String s, int from, int to, int[] style, String[] links, float size, int weight) {
    Paragraph p = new Paragraph();
    p.rtl = rtl(s, from, to);
    float deep = 0;
    while (from < to && (s.charAt(from) == '\u00A0' || Markup.isSpace(s.charAt(from)))) {
      deep += size * .3f;
      from++;
    }
    int mark = mark(s, from, to);
    p.indent = Math.min(deep, size * 6);
    if (mark > from) {
      p.mark = new Word();
      add(p.mark, s, from, mark - 1, style, links, size, weight);
      p.indent += Math.max(size * 1.15f, p.mark.width + size * .4f);
      from = mark;
    }
    int i = from;
    while (i < to) {
      while (i < to && breaks(s, i)) i++;
      if (i >= to) break;
      int e = i + 1;
      while (e < to && !(breaks(s, e) && !stays(s, from, e, to)) && !between(s, e)) e++;
      Word w = new Word();
      add(w, s, i, e, style, links, size, weight);
      if (e < to && breaks(s, e)) w.space = measure.width(" ", font(style[e] & 3, size, weight, false));
      p.words.add(w);
      i = e;
    }
    return p;
  }

  private static boolean rtl (String s, int from, int to) {
    for (int i = from; i < to; i++) {
      byte d = Character.getDirectionality(s.charAt(i));
      if (d == Character.DIRECTIONALITY_LEFT_TO_RIGHT) return false;
      if (d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) return true;
    }
    return false;
  }

  private static final Pattern NUMBERED = Pattern.compile("(?m)^[ \u00A0]*\\d{1,3}\\. ");
  /** A single "1." is how a heading starts, not a list. */
  private boolean numbered;

  /** Just past a list's mark and its space at {@code i}, as {@link Markdown} writes them; {@code i} when there is none. */
  private int mark (String s, int i, int to) {
    if (i + 1 < to && "•◦▪☐☑".indexOf(s.charAt(i)) >= 0 && s.charAt(i + 1) == ' ') return i + 2;
    if (!numbered) return i;
    int d = i;
    while (d < to && d - i < 3 && s.charAt(d) >= '0' && s.charAt(d) <= '9') d++;
    return d > i && d + 1 < to && s.charAt(d) == '.' && s.charAt(d + 1) == ' ' ? d + 2 : i;
  }

  private static boolean breaks (String s, int i) {
    char c = s.charAt(i);
    return Markup.isSpace(c) || c == '\u200B' || c >= '\u2000' && c <= '\u200A' && c != '\u2007' || c == '\u3000';
  }

  /** Chinese and Japanese break between any two characters, but not before a closing mark or after an opening one. */
  private static boolean between (String s, int i) {
    char a = s.charAt(i - 1), b = s.charAt(i);
    return (wide(a) || wide(b)) && "、。，．！？：；）」』】〉》”’ー…·,.!?:;)%".indexOf(b) < 0 && "（「『【〈《“‘(".indexOf(a) < 0;
  }

  private static boolean wide (char c) {
    return c >= '\u2E80' && c <= '\u9FFF' || c >= '\uF900' && c <= '\uFAFF' || c >= '\uFF00' && c <= '\uFFEF';
  }

  private static final Set<String> UNITS = new HashSet<>(Arrays.asList((
    "г кг мг мкг т л мл м см мм км нм м² м³ км² км/ч м/с ч мин сек с мс сут дн день дня дней час часа часов минут минуты минута секунд недель недели мес год года лет гг"
      + " руб коп тыс млн млрд трлн шт раз раза ккал кал кВт Вт кВт·ч В А Гц кГц МГц ГГц КБ МБ ГБ ТБ бит байт ст чел стр уд дБ атм мм² ат°C"
      + " g kg mg mcg µg t l ml L mL m cm mm km nm m² m³ km² km/h m/s h hr hrs min mins s sec secs ms ns d day days hour hours minutes seconds weeks months year years yr yrs"
      + " USD EUR RUB GBP CHF k K M B bn mn million billion thousand trillion pcs x kcal cal kW W kWh V A Hz kHz MHz GHz KB MB GB TB kbit Mbit bit bytes lb lbs oz ft in mi mph"
      + " am pm AM PM bpm dB px pt °C °F ° % ‰ ₽ € $ £ ¥ ₸ ₴").split(" ")));

  /** A space at {@code e} where the line must not break: inside a number, or between a number and its unit. */
  private static boolean stays (String s, int from, int e, int to) {
    if (e <= from || e + 1 >= to || s.charAt(e) != ' ') return false;
    char before = s.charAt(e - 1), after = s.charAt(e + 1);
    boolean digit = after >= '0' && after <= '9';
    if ((before == '№' || before == '§' || before == '~' || before == '≈') && digit) return true;
    if ("$€£¥₽".indexOf(before) >= 0 && digit && (e - 2 < from || breaks(s, e - 2))) return true;
    int b = e;
    while (b > from && !breaks(s, b - 1)) b--;
    if (!number(s, b, e)) return false;
    int t = e + 1;
    while (t < to && !breaks(s, t)) t++;
    int u = t;
    while (u > e + 1 && ".,;:!?)»”\"".indexOf(s.charAt(u - 1)) >= 0) u--;
    String next = s.substring(e + 1, u);
    if (UNITS.contains(next) || next.length() > 1 && "%₽€$£°".indexOf(next.charAt(0)) >= 0) return true;
    // 22 750: groups of three, the first of one to three.
    int digits = 0;
    while (digits < next.length() && next.charAt(digits) >= '0' && next.charAt(digits) <= '9') digits++;
    if (digits != 3 || next.length() > 3 && ".,".indexOf(next.charAt(3)) < 0) return false;
    int own = e - b;
    while (own > 0 && !(s.charAt(e - own) >= '0' && s.charAt(e - own) <= '9')) own--;
    return own >= 1 && own <= 3;
  }

  /** Whether [b, e) reads as a number: "3,8", "2–4", "~20", "−5". */
  private static boolean number (String s, int b, int e) {
    boolean digit = false;
    for (int i = b; i < e; i++) {
      char c = s.charAt(i);
      if (c >= '0' && c <= '9' || c == '½' || c == '¼' || c == '¾') digit = true;
      else if (".,-–—−+±~≈(<>≤≥/×$€£«\"".indexOf(c) < 0) return false;
    }
    return digit;
  }

  private static DrawingLayout.Font font (int style, float size, int weight, boolean code) {
    int w = (style & 1) != 0 ? Math.max(700, weight) : weight == 0 ? 400 : weight;
    return new DrawingLayout.Font(code ? size * .92f : size, w, (style & 2) != 0, code);
  }

  private void add (Word w, String s, int from, int to, int[] style, String[] links, float size, int weight) {
    int a = from;
    while (a < to) {
      int b = a + 1;
      while (b < to && style[b] == style[a] && (links == null || same(links[a], links[b]))) b++;
      boolean code = (style[a] & 4) != 0;
      DrawingLayout.Font f = font(style[a], size, weight, code);
      String text = s.substring(a, b).replace('\u00A0', ' ').replace('\u2011', '-');
      Piece p = new Piece(text, f, code, links == null ? null : links[a], measure.width(text, f));
      w.pieces.add(p);
      w.width += p.width;
      a = b;
    }
  }

  private static boolean same (String a, String b) {
    return a == null ? b == null : a.equals(b);
  }

  // ---------------------------------------------------------------------------------------------
  // Lines

  /** How many lines it takes at {@code width}. */
  int lines (float width) {
    int n = 0;
    for (Paragraph p : paragraphs) {
      float x = p.indent, space = 0;
      n++;
      boolean first = true;
      for (Word w : p.words) {
        if (!first && x + space + w.width > width + .01f) {
          n++;
          x = p.indent;
          space = 0;
        }
        x += space + w.width;
        space = w.space;
        first = false;
      }
      if (maxLines > 0 && n >= maxLines) return maxLines;
    }
    return n;
  }

  /** {@code align}: 0 at the start, 1 in the middle, 2 at the end. */
  List<Line> layout (float width, int align) {
    List<Line> out = new ArrayList<>();
    float y = 0;
    for (int k = 0; k < paragraphs.size(); k++) {
      Paragraph p = paragraphs.get(k);
      y += p.above * lineHeight;
      float room = Math.max(1, width - p.indent);
      List<Word> line = new ArrayList<>();
      float x = 0, space = 0;
      boolean top = true;
      List<Word> words = fitting(p.words, room);
      for (int i = 0; i <= words.size(); i++) {
        Word w = i < words.size() ? words.get(i) : null;
        if (w != null && (line.isEmpty() || x + space + w.width <= room + .01f)) {
          line.add(w);
          x += space + w.width;
          space = w.space;
          continue;
        }
        boolean last = maxLines > 0 && out.size() + 1 >= maxLines;
        if (last && (w != null || k < paragraphs.size() - 1)) shorten(line, room);
        out.add(line(p, line, top, width, align, y));
        y += lineHeight;
        if (last) return out;
        top = false;
        line = new ArrayList<>();
        x = space = 0;
        if (w != null) i--;
      }
    }
    return out;
  }

  float height (List<Line> lines) {
    return lines.isEmpty() ? 0 : lines.get(lines.size() - 1).top + lineHeight;
  }

  /** The words, those longer than {@code room} in parts that fit. */
  private List<Word> fitting (List<Word> words, float room) {
    boolean fits = true;
    for (Word w : words) fits &= w.width <= room + .01f;
    if (fits) return words;
    List<Word> out = new ArrayList<>();
    for (Word w : words) {
      if (w.width <= room + .01f) {
        out.add(w);
        continue;
      }
      Word part = new Word();
      for (Piece p : w.pieces) {
        String rest = p.text;
        while (!rest.isEmpty()) {
          int n = longestStart(rest, p.font, room - part.width);
          if (n < rest.length() && n > 0) {
            int mark = n;
            while (mark > 1 && "/-._?&=,–—".indexOf(rest.charAt(mark - 1)) < 0) mark--;
            if (mark > 1) n = mark;
          }
          if (n == 0 && part.pieces.isEmpty()) n = Character.charCount(rest.codePointAt(0));
          if (n > 0) {
            String t = rest.substring(0, n);
            Piece q = new Piece(t, p.font, p.code, p.link, measure.width(t, p.font));
            part.pieces.add(q);
            part.width += q.width;
            rest = rest.substring(n);
          }
          if (!rest.isEmpty()) {
            out.add(part);
            part = new Word();
          }
        }
      }
      part.space = w.space;
      if (!part.pieces.isEmpty()) out.add(part);
    }
    return out;
  }

  private int longestStart (String s, DrawingLayout.Font f, float room) {
    int lo = 0, hi = s.length();
    while (lo < hi) {
      int mid = (lo + hi + 1) / 2;
      if (measure.width(s.substring(0, mid), f) <= room) lo = mid;
      else hi = mid - 1;
    }
    if (lo > 0 && lo < s.length() && Character.isHighSurrogate(s.charAt(lo - 1))) lo--;
    return lo;
  }

  /** Ends the line with "…". */
  private void shorten (List<Word> line, float room) {
    if (line.isEmpty()) return;
    while (true) {
      Word w = line.get(line.size() - 1);
      Piece p = w.pieces.get(w.pieces.size() - 1);
      String base = p.text;
      while (base.length() > 1 && ",;:–—-".indexOf(base.charAt(base.length() - 1)) >= 0) base = base.substring(0, base.length() - 1);
      float other = 0, space = 0;
      for (Word x : line) {
        other += space + x.width;
        space = x.space;
      }
      other -= p.width;
      String t = base + "…";
      if (other + measure.width(t, p.font) > room && line.size() > 1) {
        line.remove(line.size() - 1);
        continue;
      }
      if (other + measure.width(t, p.font) > room) t = base.substring(0, longestStart(base, p.font, room - other - measure.width("…", p.font))) + "…";
      Word copy = new Word();
      copy.pieces.addAll(w.pieces.subList(0, w.pieces.size() - 1));
      Piece q = new Piece(t, p.font, p.code, p.link, measure.width(t, p.font));
      copy.pieces.add(q);
      copy.width = w.width - p.width + q.width;
      line.set(line.size() - 1, copy);
      return;
    }
  }

  private Line line (Paragraph p, List<Word> words, boolean first, float width, int align, float y) {
    Line l = new Line();
    l.top = y;
    List<Piece> pieces = new ArrayList<>();
    float total = 0;
    for (int i = 0; i < words.size(); i++) {
      Word w = words.get(i);
      float space = i + 1 < words.size() ? w.space : 0;
      total += w.width + space;
      for (int k = 0; k < w.pieces.size(); k++) {
        Piece q = w.pieces.get(k);
        boolean spaced = k == w.pieces.size() - 1 && space > 0;
        Piece before = pieces.isEmpty() ? null : pieces.get(pieces.size() - 1);
        float own = q.width + (spaced ? space : 0);
        String text = spaced ? q.text + " " : q.text;
        if (before != null && before.looksLike(q)) pieces.set(pieces.size() - 1, new Piece(before.text + text, q.font, q.code, q.link, before.width + own));
        else pieces.add(new Piece(text, q.font, q.code, q.link, own));
      }
    }
    l.width = p.indent + total;
    float room = width - p.indent, free = Math.max(0, room - total);
    int side = p.rtl ? 2 - align : align;
    float x = (p.rtl ? 0 : p.indent) + (side == 1 ? free / 2 : side == 2 ? free : 0);
    if (first && p.mark != null) {
      float end = p.rtl ? x + total + p.indent : x;
      float gap = Math.min(font.size * .4f, p.indent - p.mark.width);
      float mx = p.rtl ? x + total + gap : digit(p.mark) ? end - gap - p.mark.width : end - p.indent + Math.max(0, (font.size * .75f - p.mark.width) / 2) + Math.max(0, p.indent - font.size * 1.15f);
      for (Piece q : p.mark.pieces) {
        l.runs.add(new Run(q.text, q.font, false, null, mx, q.width));
        mx += q.width;
      }
    }
    if (p.rtl) {
      float right = x + total;
      for (Piece q : pieces) {
        right -= q.width;
        l.runs.add(new Run(q.text, q.font, q.code, q.link, right, q.width));
      }
    } else {
      for (Piece q : pieces) {
        l.runs.add(new Run(q.text, q.font, q.code, q.link, x, q.width));
        x += q.width;
      }
    }
    return l;
  }

  private static boolean digit (Word w) {
    return Character.isDigit(w.pieces.get(0).text.charAt(0));
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Message text with what Telegram's entities cannot say: headings, hairlines, tables, code blocks, details, check boxes,
 * {@link Drawing}s and source pills. It is a usual text with entities for everything that reads it (copy, search, replies,
 * previews, notifications, the chat list), where a drawing is its title in brackets and a table has a line per row; only
 * the chat's own layout looks at the marks. Whoever builds a new text from it simply has the plain one.
 */
public final class RichText extends TdApi.FormattedText {
  public enum Kind { HEADING, RULE, DRAWING, TABLE, CODE, DETAILS, CHECK, PILL }

  /** Where the cells of a table stand in its text. */
  public static final class Table {
    public final int columns;
    /** From the table's start: start and end of each cell, row by row, the header first. An empty cell is a no-break space. */
    private final int[] cells;
    /** Per column: -1 left, 0 centre, 1 right. */
    public final int[] aligns;
    /** As Markdown, for copying and the page of its own. */
    public final String markdown;

    Table (int columns, int[] cells, List<Integer> aligns, String markdown) {
      this.columns = columns;
      this.cells = cells;
      this.aligns = new int[columns];
      for (int i = 0; i < columns; i++) this.aligns[i] = Math.max(aligns.get(i), 1) - 2; // it says 0 for a column that does not say, 1 to 3 from the left
      this.markdown = markdown;
    }

    /** With the header. */
    public int rows () {
      return cells.length / 2 / columns;
    }

    public int start (int row, int column) {
      return cells[(row * columns + column) * 2];
    }

    public int end (int row, int column) {
      return cells[(row * columns + column) * 2 + 1];
    }

    boolean same (Table t) {
      return columns == t.columns && Arrays.equals(cells, t.cells) && Arrays.equals(aligns, t.aligns) && markdown.equals(t.markdown);
    }
  }

  /** What stands at [start, end) of the text. A drawing without a title has no text at all: start is end. */
  public static final class Mark {
    public final Kind kind;
    public final int start, end;
    private final As as;
    /** 1 to 3, of a heading. */
    public final int level;
    public final Drawing drawing;
    public final Table table;

    Mark (As as, int start, int end) {
      this.kind = as.kind;
      this.start = start;
      this.end = end;
      this.as = as;
      this.level = as.level;
      this.drawing = as.drawing;
      this.table = as.table;
    }

    /** Whether it takes whole lines. Details may have others of these within them. */
    public boolean isBlock () {
      return as.isBox() || kind == Kind.RULE;
    }

    /** What the code is written in, empty when it does not say. */
    public String language () {
      return as.language;
    }

    /** Whether a check box is ticked. */
    public boolean isDone () {
      return level == 1;
    }

    /** Where the one line of details that always shows ends. */
    public int summaryEnd () {
      return start + as.summary;
    }

    /** Whether details show what they hide from the start. */
    public boolean startsOpen () {
      return level == 1;
    }

    public Mark moved (int by) {
      return new Mark(as, start + by, end + by);
    }

    boolean same (Mark m) {
      // A drawing that is still being written is a new one each time it grows, one that is done is found again (Drawing.of).
      return kind == m.kind && start == m.start && end == m.end && level == m.level && drawing == m.drawing
        && as.summary == m.as.summary && as.language.equals(m.as.language) && (table == null || table.same(m.table));
    }
  }

  /** In the order of the text. */
  public final List<Mark> marks;

  RichText (String text, TdApi.TextEntity[] entities, List<Mark> marks) {
    super(text, entities);
    this.marks = Collections.unmodifiableList(marks);
  }

  public static List<Mark> marksOf (TdApi.FormattedText t) {
    return t instanceof RichText ? ((RichText) t).marks : Collections.<Mark>emptyList();
  }

  /** {@code text} with the marks {@code from} had, when its text goes on from that one's. */
  static TdApi.FormattedText carry (TdApi.FormattedText from, TdApi.FormattedText text) {
    List<Mark> marks = marksOf(from);
    return marks.isEmpty() || !text.text.startsWith(from.text) ? text : new RichText(text.text, text.entities, marks);
  }

  /** Whether two texts that are equal look equal too. A drawing may grow while its text stays. */
  public static boolean sameMarks (TdApi.FormattedText a, TdApi.FormattedText b) {
    List<Mark> x = marksOf(a), y = marksOf(b);
    if (x.size() != y.size()) return false;
    for (int i = 0; i < x.size(); i++) if (!x.get(i).same(y.get(i))) return false;
    return true;
  }

  /** {@code text} for a screen reader: a drawing says what it shows and every text in it, a table is read row by row. */
  public static String spoken (TdApi.FormattedText text) {
    StringBuilder b = new StringBuilder();
    int at = 0;
    for (Mark m : marksOf(text)) {
      if (m.kind != Kind.RULE && m.kind != Kind.DRAWING && m.kind != Kind.TABLE) continue;
      b.append(text.text, at, m.start);
      if (m.kind == Kind.DRAWING) {
        b.append(m.drawing.spoken());
        if (m.start == m.end) b.append('\n');
      } else if (m.kind == Kind.TABLE) {
        for (int r = 0; r < m.table.rows(); r++) {
          if (r > 0) b.append('\n');
          for (int c = 0; c < m.table.columns; c++) {
            if (c > 0) b.append(", ");
            b.append(text.text, m.start + m.table.start(r, c), m.start + m.table.end(r, c));
          }
        }
      }
      at = m.end;
    }
    return b.append(text.text, at, text.text.length()).toString().trim();
  }

  /** What copying [a, b) of {@code text} gives: a table that is all in it as Markdown, a drawing as its words, the rest as it reads. */
  public static String copy (TdApi.FormattedText text, int a, int b) {
    StringBuilder out = new StringBuilder();
    for (Mark m : marksOf(text)) {
      if (m.start < a || m.end > b) continue;
      if (m.kind == Kind.DRAWING) {
        String words = m.drawing.words();
        if (words.isEmpty()) continue;
        out.append(text.text, a, m.start).append(words);
        if (m.start == m.end && m.end < text.text.length()) out.append("\n\n"); // one without a title has no place in the text
      } else if (m.kind == Kind.TABLE) {
        out.append(text.text, a, m.start).append(m.table.markdown);
      } else {
        continue;
      }
      a = m.end;
    }
    return out.append(text.text, a, b).toString();
  }

  // ---------------------------------------------------------------------------------------------
  // Made by Markdown

  /** A mark while the text is still being put together: moves with it like any entity, and never leaves {@link Markdown}. */
  static final class As extends TdApi.TextEntityType {
    final Kind kind;
    final int level;
    final Drawing drawing;
    final Table table;
    final String language;
    /** How much of details is their summary. */
    final int summary;

    private As (Kind kind, int level, Drawing drawing, Table table, String language, int summary) {
      this.kind = kind;
      this.level = level;
      this.drawing = drawing;
      this.table = table;
      this.language = language;
      this.summary = summary;
    }

    As (Kind kind, int level) {
      this(kind, level, null, null, "", 0);
    }

    static As drawing (Drawing d) {
      return new As(Kind.DRAWING, 0, d, null, "", 0);
    }

    static As table (Table t) {
      return new As(Kind.TABLE, 0, null, t, "", 0);
    }

    static As code (String language) {
      return new As(Kind.CODE, 0, null, null, language, 0);
    }

    static As details (int summary, boolean startsOpen) {
      return new As(Kind.DETAILS, startsOpen ? 1 : 0, null, null, "", summary);
    }

    /** Whether it is drawn as a box of its own, with everything in it. */
    boolean isBox () {
      return kind == Kind.DRAWING || kind == Kind.TABLE || kind == Kind.CODE || kind == Kind.DETAILS;
    }

    @Override
    public int getConstructor () {
      return 0;
    }
  }

  /** What stands in the text for a drawing without a title until {@link #take}: an invisible character. */
  static final String PLACE = "\u2063";

  /**
   * Takes the marks out of {@code f}. One of whole lines that does not have its lines for itself (in a quote's quote)
   * stays the text it is. A drawing without a title leaves no text, and no second empty line where it was.
   */
  static List<Mark> take (Markdown.Frag f) {
    List<Mark> out = new ArrayList<>();
    List<TdApi.TextEntity> own = new ArrayList<>();
    for (int i = f.ents.size() - 1; i >= 0; i--) if (f.ents.get(i).type instanceof As) own.add(f.ents.remove(i));
    // From the end: what is taken out moves only what is done. Of two that start together the one within the other first.
    Collections.sort(own, (a, b) -> a.offset != b.offset ? Integer.compare(b.offset, a.offset) : Integer.compare(a.length, b.length));
    for (TdApi.TextEntity e : own) {
      As as = (As) e.type;
      int start = e.offset, end = e.offset + e.length;
      boolean whole = (start == 0 || f.sb.charAt(start - 1) == '\n') && (end == f.sb.length() || f.sb.charAt(end) == '\n');
      if (as.kind == Kind.DRAWING && f.sb.substring(start, end).equals(PLACE)) {
        int to = end, from = start;
        while (to < f.sb.length() && f.sb.charAt(to) == '\n') to++;
        if (to == f.sb.length()) while (from > 0 && f.sb.charAt(from - 1) == '\n') from--;
        int gone = to - from;
        f.delete(from, to);
        for (int i = 0; i < out.size(); i++) out.set(i, out.get(i).moved(-Math.min(gone, out.get(i).start - from)));
        end = start = from;
      }
      if (whole || as.kind == Kind.HEADING || as.kind == Kind.CHECK) out.add(0, new Mark(as, start, end));
    }
    return out;
  }
}

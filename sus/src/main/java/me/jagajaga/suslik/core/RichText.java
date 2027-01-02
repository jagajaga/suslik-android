/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Message text with what Telegram's entities cannot say: headings, hairlines, {@link Drawing}s and source pills. It is a
 * usual text with entities for everything that reads it (copy, search, replies, previews, notifications, the chat list),
 * where a drawing is its title in brackets; only the chat's own layout looks at the marks. Whoever builds a new text from
 * it simply has the plain one.
 */
public final class RichText extends TdApi.FormattedText {
  public enum Kind { HEADING, RULE, DRAWING, PILL }

  /** What stands at [start, end) of the text. A drawing without a title has no text at all: start is end. */
  public static final class Mark {
    public final Kind kind;
    public final int start, end;
    /** 1 to 3, of a heading. */
    public final int level;
    public final Drawing drawing;

    Mark (Kind kind, int start, int end, int level, Drawing drawing) {
      this.kind = kind;
      this.start = start;
      this.end = end;
      this.level = level;
      this.drawing = drawing;
    }

    /** Whether it takes whole lines. */
    public boolean isBlock () {
      return kind == Kind.DRAWING || kind == Kind.RULE;
    }

    Mark moved (int by) {
      return new Mark(kind, start + by, end + by, level, drawing);
    }

    boolean same (Mark m) {
      // A drawing that is still being written is a new one each time it grows, one that is done is found again (Drawing.of).
      return kind == m.kind && start == m.start && end == m.end && level == m.level && drawing == m.drawing;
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

  /** {@code text} for a screen reader: a drawing says what it shows and every text in it. */
  public static String spoken (TdApi.FormattedText text) {
    StringBuilder b = new StringBuilder();
    int at = 0;
    for (Mark m : marksOf(text)) {
      if (!m.isBlock()) continue;
      b.append(text.text, at, m.start);
      if (m.kind == Kind.DRAWING) {
        b.append(m.drawing.spoken());
        if (m.start == m.end) b.append('\n');
      }
      at = m.end;
    }
    return b.append(text.text, at, text.text.length()).toString().trim();
  }

  // ---------------------------------------------------------------------------------------------
  // Made by Markdown

  /** A mark while the text is still being put together: moves with it like any entity, and never leaves {@link Markdown}. */
  static final class As extends TdApi.TextEntityType {
    final Kind kind;
    final int level;
    final Drawing drawing;

    As (Kind kind, int level, Drawing drawing) {
      this.kind = kind;
      this.level = level;
      this.drawing = drawing;
    }

    @Override
    public int getConstructor () {
      return 0;
    }
  }

  /** What stands in the text for a drawing without a title until {@link #take}: an invisible character. */
  static final String PLACE = "\u2063";

  /**
   * Takes the marks out of {@code f}. A drawing or a rule that does not have its lines for itself (in a quote's quote)
   * stays the text it is. A drawing without a title leaves no text, and no second empty line where it was.
   */
  static List<Mark> take (Markdown.Frag f) {
    List<Mark> out = new ArrayList<>();
    List<TdApi.TextEntity> own = new ArrayList<>();
    for (int i = f.ents.size() - 1; i >= 0; i--) if (f.ents.get(i).type instanceof As) own.add(f.ents.remove(i));
    Collections.sort(own, (a, b) -> Integer.compare(b.offset, a.offset)); // from the end: what is taken out moves only what is done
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
      if (whole || as.kind == Kind.HEADING) out.add(0, new Mark(as.kind, start, end, as.level, as.drawing));
    }
    return out;
  }
}

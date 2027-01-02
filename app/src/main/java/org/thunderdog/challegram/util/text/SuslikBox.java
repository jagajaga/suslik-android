/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package org.thunderdog.challegram.util.text;

import android.graphics.Canvas;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.thunderdog.challegram.U;
import org.thunderdog.challegram.loader.ComplexReceiver;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.Views;

import java.util.ArrayList;
import java.util.List;

import me.jagajaga.suslik.core.RichText;
import me.jagajaga.suslik.core.SelectionLayout;
import me.jagajaga.suslik.core.TableWidths;
import me.jagajaga.suslik.ui.AnswerBox;
import me.jagajaga.suslik.ui.glass.Symbols;
import me.vkryl.android.ViewUtils;
import me.vkryl.android.util.ViewProvider;
import me.vkryl.core.BitwiseUtils;

/**
 * A table, a code block or details in an answer: one part of its {@link Text}, over all the characters it has there. What is
 * in it are texts of their own, each over some of the same characters, so links, selection and search work in them as
 * anywhere, and details may hold anything an answer may. This says what is where; how it looks is ui/AnswerBox.
 */
final class SuslikBox {
  private static final float SIDE_DP = 12f;
  private static final float CELL_TOP_DP = 10f, CELL_GAP_DP = 20f;
  /** A column of words is not narrower than this, one of sentences than this. */
  /** On a page of its own no column is wider than this: a line that long is hard to read. */
  private static final float WIDEST_DP = 320f;
  private static final float NARROW_DP = 64f, ROOMY_DP = 96f, WORD_DP = 150f;
  private static final float CODE_HEAD_DP = 38f, CODE_SCALE = .88f;
  private static final float SUMMARY_TOP_DP = 13f, CHEVRON_DP = 30f;
  private static final float BUTTON_DP = 40f, FOOT_DP = 44f;
  private static final float LABEL_SCALE = .84f;
  /** So wide that nothing wraps. */
  private static final int ONE_LINE = 1 << 20;

  /** A text in the box. */
  private static final class Piece {
    final Text text;
    final int x, y;
    /** Where it starts in the owner's text; -1 when it only says again what stands elsewhere. */
    final int from;
    /** Its first line, among the box's. */
    final int line;

    Piece (Text text, int x, int y, int from, int line) {
      this.text = text;
      this.x = x;
      this.y = y;
      this.from = from;
      this.line = line;
    }
  }

  private static final int TOGGLE = 1, COPY = 2, OPEN = 3;

  /** A place that does something when it is touched, with its [icon]. */
  private static final class Button {
    final int action, left, top, right, bottom;

    Button (int action, int left, int top, int right, int bottom) {
      this.action = action;
      this.left = left;
      this.top = top;
      this.right = right;
      this.bottom = bottom;
    }

    boolean has (int x, int y) {
      return x >= left && x < right && y >= top && y < bottom;
    }
  }

  private final Text owner;
  private final String in;
  final RichText.Mark mark;
  int width, height;
  private int lineCount;
  private final List<Piece> pieces = new ArrayList<>();
  private final List<Button> buttons = new ArrayList<>();
  /** Hairlines: left, right, y. */
  private final List<int[]> lines = new ArrayList<>();
  private boolean open;
  /** Characters no piece shows: where they start and end, and where they are felt to be (x, y, height). */
  private @Nullable int[] hidden;
  private boolean copied;

  SuslikBox (Text owner, String in, RichText.Mark mark, int width) {
    this.owner = owner;
    this.in = in;
    this.mark = mark;
    this.width = width;
    switch (mark.kind) {
      case TABLE: table(); break;
      case CODE: code(); break;
      case DETAILS: details(); break;
      default: throw new IllegalArgumentException(mark.kind.toString());
    }
  }

  /** How high the letters of {@code text} are: the space after its last line is not one around them. */
  private static int high (Text text) {
    return text.getHeight() - text.getLineSpacing();
  }

  private static int dp (float v) {
    return Screen.dp(v);
  }

  private Text text (int from, int to, int width, int flags, boolean letters) {
    final TextStyleProvider style = owner.suslikStyle();
    final Text.Builder b = new Text.Builder(in.substring(from, to), Math.max(1, width), letters ? style : scaled(style, CODE_SCALE), owner.suslikColors());
    final SuslikRich rich = owner.suslikRich;
    final List<RichText.Mark> marks = new ArrayList<>();
    if (letters) for (RichText.Mark m : rich.marks) if (m != mark && m.start >= from && m.end <= to) marks.add(m.moved(-from));
    int textFlags = (owner.suslikFlags() & ~(Text.FLAG_BIG_EMOJI | Text.FLAG_NEED_CLIP_TEXT_AREA)) | flags;
    if (!letters) textFlags = BitwiseUtils.setFlag(textFlags, Text.FLAG_SUSLIK_READING, false); // every empty line is a line
    b.textFlags(textFlags)
      .entities(slice(from, to, !letters), owner.suslikMedia())
      .suslikRich(new SuslikRich(marks, rich.details, rich.base + from, rich.depth + 1))
      .onClick(owner.suslikClicks())
      .viewProvider(owner.getViewProvider());
    return b.build();
  }

  private static TextStyleProvider scaled (TextStyleProvider style, float by) {
    return new TextStyleProvider(style.getTextPaintStorage()).setTextSize(style.getTextSize() * by).setAllowSp(style.isSpAllowed());
  }

  private @Nullable TextEntity[] slice (int from, int to, boolean code) {
    final TextEntity[] all = owner.getEntities();
    if (all == null) return null;
    final List<TextEntity> out = new ArrayList<>();
    for (TextEntity e : all) if (e.getEnd() > from && e.getStart() < to) out.add(e.suslikSlice(from, to, code, owner.suslikRich.depth + 1));
    return out.isEmpty() ? null : out.toArray(new TextEntity[0]);
  }

  // ---------------------------------------------------------------- tables

  private void table () {
    final RichText.Table t = mark.table;
    final int rows = t.rows(), columns = t.columns;
    final int side = dp(SIDE_DP), gap = dp(CELL_GAP_DP), pad = dp(CELL_TOP_DP);
    final Text[] cells = new Text[rows * columns];
    final int[] natural = new int[columns], word = new int[columns];
    for (int i = 0; i < cells.length; i++) {
      final int r = i / columns, c = i % columns;
      final int flags = t.aligns[c] > 0 ? Text.FLAG_ALIGN_RIGHT : t.aligns[c] == 0 ? Text.FLAG_ALIGN_CENTER : 0;
      cells[i] = text(mark.start + t.start(r, c), mark.start + t.end(r, c), ONE_LINE, flags, true);
      natural[c] = Math.max(natural[c], cells[i].getWidth() + 1);
      word[c] = Math.max(word[c], Math.min(dp(WORD_DP), longestWord(cells[i].getText(), r == 0)));
    }
    if (owner.suslikRich.wide) {
      int wanted = side * 2 + gap * (columns - 1);
      for (int w : natural) wanted += Math.min(w, dp(WIDEST_DP));
      width = Math.max(width, wanted);
    }
    final int room = width - side * 2 - gap * (columns - 1);
    final int[] widths = room <= 0 ? null : TableWidths.of(natural, word, room, dp(NARROW_DP), dp(ROOMY_DP));
    if (widths == null) {
      for (Text cell : cells) cell.performDestroy();
      stacked(t);
      return;
    }
    int y = 0;
    for (int r = 0; r < rows; r++) {
      if (r > 0) lines.add(new int[] {side, width - side, y});
      int x = side, tallest = 0, most = 1;
      for (int c = 0; c < columns; c++) {
        final Text cell = cells[r * columns + c];
        cell.changeMaxWidth(widths[c]);
        pieces.add(new Piece(cell, x, y + pad, mark.start + t.start(r, c), lineCount));
        tallest = Math.max(tallest, high(cell));
        most = Math.max(most, cell.getLineCount());
        x += widths[c] + gap;
      }
      lineCount += most;
      y += pad * 2 + tallest;
    }
    height = y;
  }

  private int longestWord (String text, boolean bold) {
    final TextPaint paint = bold ? owner.suslikStyle().getBoldPaint() : owner.suslikStyle().getTextPaint();
    float most = 0;
    for (String w : text.split("[\\s\u00a0]+")) most = Math.max(most, U.measureText(w, paint));
    return (int) Math.ceil(most) + 1;
  }

  /** Rows one under another: what a row is about, then each of its other columns with what the column is called. */
  private void stacked (RichText.Table t) {
    final int side = dp(SIDE_DP), pad = dp(CELL_TOP_DP), inner = width - side * 2, between = dp(3f);
    final Text[] names = new Text[t.columns];
    int nameWidth = 0;
    for (int c = 1; c < t.columns; c++) {
      names[c] = name(in.substring(mark.start + t.start(0, c), mark.start + t.end(0, c)), (int) (inner * .36f));
      nameWidth = Math.max(nameWidth, names[c].getWidth());
    }
    final int valueX = side + (nameWidth == 0 ? 0 : nameWidth + dp(12f));
    hidden = new int[] {mark.start, mark.start + t.end(0, t.columns - 1), side, pad, owner.getLineHeight()};
    int y = 0;
    for (int r = 1; r < t.rows(); r++) {
      if (r > 1) lines.add(new int[] {side, width - side, y});
      y += pad;
      for (int c = 0; c < t.columns; c++) {
        final int from = mark.start + t.start(r, c), to = mark.start + t.end(r, c);
        if (c > 0 && in.substring(from, to).equals("\u00a0")) continue;
        final int x = c == 0 ? side : valueX;
        final Text value = text(from, to, width - side - x, c == 0 ? Text.FLAG_ALL_BOLD : 0, true);
        int tall = value.getHeight();
        if (c > 0) {
          y += between;
          // On one baseline: the name is the smaller one.
          final int lower = Math.round((value.suslikAscent(null, owner.suslikStyle().getTextSizeInPixels()) - names[c].suslikAscent(null, owner.suslikStyle().getTextSizeInPixels() * LABEL_SCALE)));
          pieces.add(new Piece(names[c], side, y + lower, -1, 0));
          tall = Math.max(tall, names[c].getHeight() + lower);
        }
        pieces.add(new Piece(value, x, y, from, lineCount));
        lineCount += value.getLineCount();
        y += tall;
      }
      y += pad - owner.getLineSpacing();
    }
    lines.add(new int[] {side, width - side, y});
    buttons.add(new Button(OPEN, 0, y, width, y + dp(FOOT_DP)));
    height = y + dp(FOOT_DP);
  }

  private Text name (String said, int width) {
    final TextColorSet colors = owner.suslikColors();
    return new Text.Builder(said, width, scaled(owner.suslikStyle(), LABEL_SCALE), new TextColorSetOverride(colors) {
      @Override
      public int defaultTextColor () {
        return AnswerBox.muted(AnswerBox.ground(owner.suslikIsReading(), colors.defaultTextColor(), 1f));
      }
    }).textFlags(owner.suslikFlags() & ~Text.FLAG_BIG_EMOJI).viewProvider(owner.getViewProvider()).build();
  }

  // ---------------------------------------------------------------- code

  private void code () {
    final int side = dp(SIDE_DP), head = dp(CODE_HEAD_DP);
    final Text code = text(mark.start, mark.end, ONE_LINE, 0, false);
    final boolean cut = code.suslikCutLines(width - side * 2);
    pieces.add(new Piece(code, side, head, mark.start, 0));
    lineCount = code.getLineCount();
    height = head + high(code) + dp(13f);
    buttons.add(new Button(COPY, width - dp(BUTTON_DP), 0, width, head));
    if (cut) buttons.add(new Button(OPEN, width - dp(BUTTON_DP) * 2, 0, width - dp(BUTTON_DP), head));
  }

  // ---------------------------------------------------------------- details

  private int detailsAt () {
    return owner.suslikRich.base + mark.start;
  }

  private void details () {
    final int side = dp(SIDE_DP), pad = dp(SUMMARY_TOP_DP);
    final SuslikRich.Details state = owner.suslikRich.details;
    open = state == null || state.isOpen(detailsAt(), mark.startsOpen());
    final Text summary = text(mark.start, mark.summaryEnd(), width - side * 2 - (state == null ? 0 : dp(CHEVRON_DP)), 0, true);
    pieces.add(new Piece(summary, side, pad, mark.start, 0));
    lineCount = summary.getLineCount();
    height = pad * 2 + high(summary);
    if (state != null) buttons.add(new Button(TOGGLE, 0, 0, width, height));
    int from = mark.summaryEnd();
    while (from < mark.end && in.charAt(from) == '\n') from++;
    if (from >= mark.end) return;
    if (!open) {
      // Selecting over closed details takes what they hide: it is felt to be at the arrow.
      hidden = new int[] {mark.summaryEnd(), mark.end, width - side, pad, owner.getLineHeight()};
      return;
    }
    final Text body = text(from, mark.end, width - side * 2, 0, true);
    pieces.add(new Piece(body, side, height, from, lineCount));
    lineCount += body.getLineCount();
    height += high(body) + side;
  }

  // ---------------------------------------------------------------- drawing

  void draw (Canvas c, int x, int y, @Nullable TextColorSet colors, float alpha, @Nullable ComplexReceiver receiver) {
    final int depth = owner.suslikRich.depth;
    final AnswerBox.Ground g = AnswerBox.ground(owner.suslikIsReading(), owner.getTextColor(colors, null, false, false), alpha);
    AnswerBox.surface(c, g, x, y, x + width, y + height, depth);
    for (int[] l : lines) AnswerBox.hairline(c, g, x + l[0], x + l[1], y + l[2], depth);
    if (pressedButton != null) press(c, g, x, y, pressedButton);
    final float shown = mark.kind == RichText.Kind.DETAILS && owner.suslikRich.details != null ? owner.suslikRich.details.shown(detailsAt()) : 1f;
    for (int i = 0; i < pieces.size(); i++) {
      final Piece p = pieces.get(i);
      final boolean body = mark.kind == RichText.Kind.DETAILS && i == 1;
      p.text.draw(c, x + p.x, x + p.x + p.text.getMaxWidth(), 0, y + p.y, p.from < 0 ? null : colors, body ? alpha * shown : alpha, receiver);
    }
    for (Button b : buttons) button(c, g, x, y, b, shown);
    if (mark.kind == RichText.Kind.CODE) {
      final int left = buttons.get(buttons.size() - 1).left;
      AnswerBox.label(c, mark.language().isEmpty() ? "Code" : mark.language(), x + dp(SIDE_DP), y + dp(CODE_HEAD_DP) / 2f, left - dp(SIDE_DP), owner.suslikStyle().getTextSizeInPixels() * LABEL_SCALE, AnswerBox.muted(g));
    }
    if (shown < 1f) owner.suslikAgain();
  }

  private void press (Canvas c, AnswerBox.Ground g, int x, int y, Button b) {
    final int depth = owner.suslikRich.depth;
    if (b.action == TOGGLE && !open || b.action == TOGGLE && height == b.bottom) {
      AnswerBox.pressed(c, g, x, y, x + width, y + height, AnswerBox.radius(depth));
    } else if (b.action == TOGGLE || mark.kind == RichText.Kind.TABLE) { // a side of the box: only its own corners are round
      final int saved = Views.save(c);
      c.clipRect(x + b.left, y + b.top, x + b.right, y + b.bottom);
      AnswerBox.pressed(c, g, x, y, x + width, y + height, AnswerBox.radius(depth));
      Views.restore(c, saved);
    } else {
      final float cx = x + (b.left + b.right) / 2f, cy = y + (b.top + b.bottom) / 2f, r = dp(16f);
      AnswerBox.pressed(c, g, cx - r, cy - r, cx + r, cy + r, r);
    }
  }

  private void button (Canvas c, AnswerBox.Ground g, int x, int y, Button b, float shown) {
    final float cx = x + (b.left + b.right) / 2f, cy = y + (b.top + b.bottom) / 2f;
    switch (b.action) {
      case TOGGLE:
        AnswerBox.chevron(c, g, x + width - dp(SIDE_DP) - dp(9f), cy, open ? shown : 1f - shown);
        break;
      case COPY:
        AnswerBox.boxSymbol(c, copied ? Symbols.CHECK : Symbols.CONTENT_COPY, cx, cy, 18f, copied ? AnswerBox.accent(g) : AnswerBox.muted(g));
        break;
      case OPEN:
        if (mark.kind == RichText.Kind.TABLE) {
          AnswerBox.boxSymbol(c, Symbols.OPEN_IN_FULL, x + dp(SIDE_DP) + dp(8f), cy, 16f, AnswerBox.accent(g));
          AnswerBox.label(c, "Open table", x + dp(SIDE_DP) + dp(24f), cy, width, owner.suslikStyle().getTextSizeInPixels() * .92f, AnswerBox.accent(g));
        } else {
          AnswerBox.boxSymbol(c, Symbols.OPEN_IN_FULL, cx, cy, 17f, AnswerBox.muted(g));
        }
        break;
    }
  }

  // ---------------------------------------------------------------- touches

  private @Nullable Button pressedButton;
  private @Nullable Text pressedText;
  private int touchX, touchY;

  /** {@code x}, {@code y}: of the box in the view. */
  boolean onTouchEvent (View view, MotionEvent e, int x, int y, @Nullable Text.ClickCallback callback) {
    if (e.getAction() == MotionEvent.ACTION_DOWN) {
      cancelTouch();
      touchX = (int) e.getX();
      touchY = (int) e.getY();
      for (Piece p : pieces) {
        if (p.from >= 0 && p.text.onTouchEvent(view, e, callback)) {
          pressedText = p.text;
          return true;
        }
      }
      for (Button b : buttons) {
        if (b.has(touchX - x, touchY - y)) {
          pressedButton = b;
          owner.suslikAgain();
          return true;
        }
      }
      return false;
    }
    if (pressedText != null) {
      final Text text = pressedText;
      if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) pressedText = null;
      return text.onTouchEvent(view, e, callback);
    }
    if (pressedButton == null) return false;
    final boolean moved = Math.max(Math.abs(touchX - e.getX()), Math.abs(touchY - e.getY())) > Screen.getTouchSlop();
    if (e.getAction() == MotionEvent.ACTION_UP && !moved) {
      final Button b = pressedButton;
      cancelTouch();
      ViewUtils.onClick(view);
      act(view, b);
    } else if (moved || e.getAction() != MotionEvent.ACTION_MOVE) {
      cancelTouch();
    }
    return true;
  }

  void cancelTouch () {
    if (pressedText != null) pressedText.cancelTouch();
    pressedText = null;
    if (pressedButton != null) owner.suslikAgain();
    pressedButton = null;
  }

  /** A link's own menu; anywhere else the message does what it does for any long press. */
  boolean performLongPress (View view) {
    final Text text = pressedText;
    final boolean done = text != null && text.performLongPress(view);
    cancelTouch();
    return done;
  }

  private void act (View view, Button b) {
    switch (b.action) {
      case TOGGLE:
        owner.suslikRich.details.toggle(view, detailsAt(), mark.startsOpen());
        break;
      case COPY:
        AnswerBox.copy(in.substring(mark.start, mark.end));
        copied = true;
        owner.suslikAgain();
        view.postDelayed(() -> {
          copied = false;
          owner.suslikAgain();
        }, 1500);
        break;
      case OPEN:
        AnswerBox.open(view, mark.table != null ? "table" : "code", mark.table != null ? mark.table.markdown : in.substring(mark.start, mark.end));
        break;
    }
  }

  // ---------------------------------------------------------------- selection

  /** Adds what can be selected, in the order of the text. Returns the first line after it. */
  int addRuns (SelectionLayout layout, List<TextPart> runs, int x, int y, float dx, int base, int line) {
    final boolean before = hidden != null && mark.kind == RichText.Kind.TABLE;
    if (before) hiddenRun(layout, runs, x, y, dx, base, line);
    for (Piece p : pieces) if (p.from >= 0) p.text.suslikAddRuns(layout, runs, dx, base + p.from, line + p.line);
    if (hidden != null && !before) hiddenRun(layout, runs, x, y, dx, base, line + lineCount - 1);
    return line + lineCount;
  }

  private void hiddenRun (SelectionLayout layout, List<TextPart> runs, int x, int y, float dx, int base, int line) {
    runs.add(null);
    layout.addRun(base + hidden[0], base + hidden[1], line, x + hidden[2] + dx, y + hidden[3], y + hidden[3] + hidden[4], 0, true, false);
  }

  // ----------------------------------------------------------------

  void setViewProvider (@Nullable ViewProvider provider) {
    for (Piece p : pieces) p.text.setViewProvider(provider);
  }

  void performDestroy () {
    for (Piece p : pieces) p.text.performDestroy();
  }

  // For the demo's checks.

  @Nullable int[] pointForDemo (String word, int x, int y) {
    for (Button b : buttons) {
      final String name = b.action == TOGGLE ? "Details" : b.action == COPY ? "Copy" : mark.table != null ? "Open" : "Full";
      if (name.equals(word)) return new int[] {x + (b.left + b.right) / 2, y + (b.top + b.bottom) / 2};
    }
    for (Piece p : pieces) {
      final int[] at = p.from < 0 ? null : p.text.suslikPointForDemo(word);
      if (at != null) return at;
    }
    return null;
  }
}

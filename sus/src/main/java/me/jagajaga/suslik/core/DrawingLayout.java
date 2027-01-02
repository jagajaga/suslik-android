/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * A {@link Drawing} at one width: a flat list of things to paint, in units (dp), from the back to the front.
 *
 * <p>The bot's style is kept as it is; only what would make it unreadable is not. No word breaks and nothing sticks out:
 * a grid takes fewer columns, a row puts its last children under the others, and a given width gives way when a column's
 * longest word does not fit, or when a text of more than two lines would get less than {@link DrawingText#MIN_COLUMN}.
 * Each {@link Drawing.Node} therefore has a narrowest width ({@link #min}), known before anything is placed.
 */
public final class DrawingLayout {
  public static final class Font {
    public final float size;
    /** 400 to 800. */
    public final int weight;
    public final boolean italic, mono;

    public Font (float size, int weight, boolean italic, boolean mono) {
      this.size = size;
      this.weight = weight;
      this.italic = italic;
      this.mono = mono;
    }

    @Override
    public boolean equals (Object o) {
      if (!(o instanceof Font)) return false;
      Font f = (Font) o;
      return size == f.size && weight == f.weight && italic == f.italic && mono == f.mono;
    }

    @Override
    public int hashCode () {
      return Float.floatToIntBits(size) * 31 + weight * 4 + (italic ? 2 : 0) + (mono ? 1 : 0);
    }
  }

  /** The app's font, in units. */
  public interface Measure {
    float width (String text, Font font);

    /** From the top of the letters to the line they stand on, and from there to the lowest tail. */
    float ascent (Font font);

    float descent (Font font);
  }

  // ---------------------------------------------------------------------------------------------
  // What is painted

  public abstract static class Op {
    public float x, y, alpha = 1;
    /** The nearest filled box under it; null on the chat's own background. */
    public Panel on;
  }

  /** A box's ground and edge; the edge is inside. */
  public static final class Panel extends Op {
    public float width, height, radius, strokeWidth;
    public Svg.Color fill, stroke;
    /** Its corner is the look's own, less {@link #inset} when it lies in another such box; otherwise {@link #radius}. */
    public boolean card;
    public float inset;
    /** A small square with one icon on it: it has the shape the look gives its icons, a circle stays one. */
    public boolean tile;
    /** The icon on a tile. */
    public String icon;
  }

  /** One run of text; {@link #y} is the line it stands on. */
  public static final class Text extends Op {
    public String text;
    public Font font;
    public Svg.Color color;
    public float width;
    public boolean code;
    /** Where a tap goes; null for most. */
    public String link;
  }

  /** An icon or a picture: its units times {@link #scale}, shown within {@link #width} by {@link #height} only. */
  public static final class Picture extends Op {
    public Svg svg;
    public float scale, width, height;
    /** One for each of the picture's items. */
    public List<Svg.Fit> fit;
    /** What {@link Svg.Color#CURRENT} is. */
    public Svg.Color current;
    /** The icon's name; null for a free picture. */
    public String icon;
    /** An icon: whether the text beside it is bold. */
    public boolean bold;
  }

  public final float width, height;
  public final List<Op> ops;

  private final Measure measure;
  private final float textScale;
  private final Map<Drawing.Node, DrawingText> texts = new IdentityHashMap<>();
  private final Map<Drawing.Node, float[]> widths = new IdentityHashMap<>();
  private final List<Op> out = new ArrayList<>();

  /** {@code textScale}: the reader's own text size over the usual one; free pictures keep theirs, they are drawn as a whole. */
  public DrawingLayout (Drawing drawing, float width, float textScale, Measure measure) {
    this.measure = measure;
    this.textScale = textScale;
    this.width = Math.max(1, Math.min(width, Drawing.MAX_WIDTH));
    float h = 0;
    if (drawing.root != null) {
      Placed p = place(drawing.root, this.width);
      settle(p, p.height);
      h = Math.min(p.height, Drawing.MAX_HEIGHT);
      paint(p, 0, 0, 1, null, null, 0);
    }
    this.height = h;
    this.ops = Collections.unmodifiableList(out);
    texts.clear();
    widths.clear();
  }

  /** The link at a point, or null. */
  public String linkAt (float x, float y, float slop) {
    for (Op op : ops) {
      if (!(op instanceof Text) || ((Text) op).link == null) continue;
      Text t = (Text) op;
      if (x >= t.x - slop && x <= t.x + t.width + slop && y >= t.y - measure.ascent(t.font) - slop && y <= t.y + measure.descent(t.font) + slop) return t.link;
    }
    return null;
  }

  // ---------------------------------------------------------------------------------------------
  // Widths

  private DrawingText text (Drawing.Node n) {
    DrawingText t = texts.get(n);
    if (t == null) texts.put(n, t = new DrawingText(n.text, n.size * textScale, n.weight, n.lines, measure));
    return t;
  }

  private static float sides (Drawing.Node n) {
    return n.pad[1] + n.pad[3];
  }

  /** The narrowest a node stands well in, and how wide it would be with all the room there is. */
  private float[] widths (Drawing.Node n) {
    float[] w = widths.get(n);
    if (w == null) widths.put(n, w = measureWidths(n));
    return w;
  }

  private float min (Drawing.Node n) {
    return widths(n)[0];
  }

  private float natural (Drawing.Node n) {
    return widths(n)[1];
  }

  private float[] measureWidths (Drawing.Node n) {
    float min = 0, natural = 0;
    switch (n.kind) {
      case TEXT:
        min = text(n).min;
        natural = text(n).natural + .5f;
        break;
      case ICON:
        min = natural = iconSize(n);
        break;
      case SVG:
        natural = n.h.given && !n.h.part ? n.svg.width * n.h.value / n.svg.height : n.svg.width;
        min = Math.min(natural, 24);
        break;
      case ROW: {
        boolean rigid = true;
        float sum = 0;
        for (Drawing.Node c : n.children) {
          min = Math.max(min, min(c));
          sum += min(c);
          natural += natural(c);
          rigid &= c.grow == 0 && (natural(c) <= min(c) + 1 || c.w.given);
        }
        float gaps = n.gap * Math.max(0, n.children.size() - 1);
        // Small whole things flow onto the next line; a column beside an icon should not.
        if (!rigid) min = sum + gaps;
        natural += gaps;
        break;
      }
      case GRID: {
        for (Drawing.Node c : n.children) {
          min = Math.max(min, min(c));
          natural = Math.max(natural, natural(c));
        }
        int cols = Math.max(1, Math.min(n.cols, n.children.size()));
        natural = natural * cols + n.gap * (cols - 1);
        break;
      }
      default:
        for (Drawing.Node c : n.children) {
          min = Math.max(min, min(c));
          natural = Math.max(natural, natural(c));
        }
    }
    min += sides(n);
    natural += sides(n);
    if (n.w.given && !n.w.part) natural = Math.max(min, n.w.value);
    return new float[] {min, natural};
  }

  private float iconSize (Drawing.Node n) {
    return n.size * Math.max(1, Math.min(textScale, 1.5f));
  }

  /** The width a node takes where nothing stretches it. */
  private float own (Drawing.Node n, float room) {
    float w = n.w.given ? Math.max(n.w.of(room), Math.min(room, min(n))) : n.kind == Drawing.Kind.SVG && !n.h.given ? room : natural(n);
    return Math.min(w, room);
  }

  // ---------------------------------------------------------------------------------------------
  // Places

  private static final class Placed {
    final Drawing.Node node;
    float x, y, width, height;
    final List<Placed> children = new ArrayList<>();
    List<DrawingText.Line> lines;
    /** The lines of a row or a grid: the first child of each, and each one's height. */
    final List<Integer> starts = new ArrayList<>();
    final List<Float> heights = new ArrayList<>();
    /** The gap between those lines, and the width a grid's cell has. */
    float lineGap, cell;

    Placed (Drawing.Node node, float width) {
      this.node = node;
      this.width = width;
    }

    void line (int from) {
      float high = 0;
      for (int i = from; i < children.size(); i++) high = Math.max(high, children.get(i).height);
      starts.add(from);
      heights.add(high);
    }

    float linesHeight () {
      float sum = lineGap * Math.max(0, heights.size() - 1);
      for (float h : heights) sum += h;
      return sum;
    }

    int end (int line) {
      return line + 1 < starts.size() ? starts.get(line + 1) : children.size();
    }
  }

  /**
   * The first of two passes, each of which sees every node once however deep they nest: the widths, from the outside in,
   * and with them the height each node needs. {@link #settle} then gives out the heights and the places.
   */
  private Placed place (Drawing.Node n, float width) {
    Placed p = new Placed(n, width);
    float inner = Math.max(1, width - sides(n)), ends = n.pad[0] + n.pad[2], own = n.h.given && !n.h.part ? n.h.value : 0, content = 0;
    switch (n.kind) {
      case TEXT:
        p.lines = text(n).layout(inner, n.align == Drawing.Place.CENTER ? 1 : n.align == Drawing.Place.END ? 2 : 0);
        content = text(n).height(p.lines);
        break;
      case ICON:
        content = iconSize(n);
        break;
      case SVG:
        content = own > 0 ? own - ends : inner * n.svg.height / n.svg.width;
        content = Math.max(1, Math.min(content, Drawing.MAX_HEIGHT));
        own = 0;
        break;
      case ROW:
        row(p, inner);
        content = p.linesHeight();
        break;
      case GRID:
        grid(p, inner);
        content = p.linesHeight();
        break;
      case STACK:
        for (Drawing.Node c : n.children) {
          Placed q = place(c, n.align == Drawing.Place.STRETCH && !c.w.given ? inner : own(c, inner));
          content = Math.max(content, q.height);
          p.children.add(q);
        }
        break;
      default: {
        boolean stretch = n.align == Drawing.Place.AUTO || n.align == Drawing.Place.STRETCH;
        for (Drawing.Node c : n.children) {
          Placed q = place(c, stretch && !c.w.given && c.kind != Drawing.Kind.ICON ? inner : own(c, inner));
          content += q.height + (p.children.isEmpty() ? 0 : n.gap);
          p.children.add(q);
        }
      }
    }
    p.height = Math.min(Math.max(own, content + ends), Drawing.MAX_HEIGHT * 2);
    return p;
  }

  private static boolean fixed (Drawing.Node n) {
    return n.kind == Drawing.Kind.SVG || n.kind == Drawing.Kind.ICON;
  }

  /** The height of a child that is not stretched, in {@code room} its parent has. */
  private static float height (Placed q, float room) {
    return q.node.h.given && q.node.h.part && !fixed(q.node) ? Math.max(q.height, q.node.h.of(room)) : q.height;
  }

  private static float side (Drawing.Place align, float free) {
    return align == Drawing.Place.CENTER ? free / 2 : align == Drawing.Place.END ? free : 0;
  }

  /** Where the first goes and how much more the gap between them gets. */
  private static float[] spread (Drawing.Place justify, float free, int count) {
    if (free <= 0) return new float[] {0, 0};
    if (justify == Drawing.Place.BETWEEN) return new float[] {0, count > 1 ? free / (count - 1) : 0};
    return new float[] {side(justify, free), 0};
  }

  /** An icon or a picture may say itself where it stands. */
  private static Drawing.Place across (Placed q, Drawing.Place align) {
    return fixed(q.node) && q.node.align != Drawing.Place.AUTO ? q.node.align : align;
  }

  private void settle (Placed p, float height) {
    Drawing.Node n = p.node;
    p.height = height;
    if (p.children.isEmpty()) return;
    float inner = Math.max(1, p.width - sides(n)), room = Math.max(0, height - n.pad[0] - n.pad[2]);
    int count = p.children.size();
    if (n.kind == Drawing.Kind.STACK) {
      for (Placed q : p.children) {
        settle(q, n.justify == Drawing.Place.STRETCH && !fixed(q.node) ? room : height(q, room));
        q.x = side(n.align == Drawing.Place.AUTO ? Drawing.Place.CENTER : n.align, inner - q.width);
        q.y = side(n.justify == Drawing.Place.AUTO ? Drawing.Place.CENTER : n.justify, room - q.height);
      }
    } else if (n.kind == Drawing.Kind.COL) {
      float used = n.gap * (count - 1), grow = 0;
      for (Placed q : p.children) {
        used += height(q, room);
        if (!fixed(q.node)) grow += q.node.grow;
      }
      float free = Math.max(0, room - used);
      float[] s = spread(n.justify, grow > 0 ? 0 : free, count);
      float y = s[0];
      for (Placed q : p.children) {
        settle(q, height(q, room) + (grow > 0 && !fixed(q.node) ? free * q.node.grow / grow : 0)); // who grows takes what is left
        q.x = side(across(q, n.align), inner - q.width);
        q.y = y;
        y += q.height + n.gap + s[1];
      }
    } else {
      boolean grid = n.kind == Drawing.Kind.GRID;
      Drawing.Place align = n.align;
      if (align == Drawing.Place.AUTO) align = grid || columns(n) ? Drawing.Place.STRETCH : Drawing.Place.START; // columns side by side end together
      float y = 0;
      for (int k = 0; k < p.starts.size(); k++) {
        int from = p.starts.get(k), to = p.end(k);
        float high = p.starts.size() == 1 ? Math.max(room, p.heights.get(k)) : p.heights.get(k), used = n.gap * (to - from - 1);
        for (int i = from; i < to; i++) used += p.children.get(i).width;
        float[] s = spread(n.justify, grid ? 0 : inner - used, to - from);
        float x = s[0];
        for (int i = from; i < to; i++) {
          Placed q = p.children.get(i);
          boolean stretch = align == Drawing.Place.STRETCH && !fixed(q.node) && q.node.kind != Drawing.Kind.TEXT && (!q.node.h.given || !q.children.isEmpty());
          settle(q, stretch ? high : height(q, high));
          q.y = y + side(align, high - q.height);
          q.x = grid ? (i - from) * (p.cell + n.gap) + side(across(q, n.align), p.cell - q.width) : x;
          x += q.width + n.gap + s[1];
        }
        y += high + p.lineGap;
      }
    }
    for (Placed q : p.children) {
      q.x += n.pad[3];
      q.y += n.pad[0];
    }
  }

  private static boolean columns (Drawing.Node row) {
    for (Drawing.Node c : row.children) if (c.grow <= 0) return false;
    return row.children.size() > 1;
  }

  private void grid (Placed p, float inner) {
    Drawing.Node n = p.node;
    float need = 0;
    for (Drawing.Node c : n.children) need = Math.max(need, min(c));
    int cols = columns(n.cols, n.children.size(), need, n.gap, inner);
    p.cell = (inner - n.gap * (cols - 1)) / cols;
    // Still being written: a cell to come could mean fewer columns and move the others, unless any usual text has room.
    if (n.unfinished && cols > 1) {
      for (Drawing.Node c : n.children) if (cols < n.cols || usual(c) > p.cell + .01f) return;
    }
    p.lineGap = n.gap;
    for (int i = 0; i < n.children.size(); i++) {
      Drawing.Node c = n.children.get(i);
      p.children.add(place(c, c.kind == Drawing.Kind.ICON || c.w.given ? own(c, p.cell) : p.cell));
      if (i % cols == cols - 1 || i == n.children.size() - 1) p.line(i - i % cols);
    }
  }

  /** What {@code n} would need with a longer text in it. */
  private float usual (Drawing.Node n) {
    switch (n.kind) {
      case TEXT:
        return Math.max(min(n), DrawingText.MIN_COLUMN + sides(n));
      case COL: {
        float most = 0;
        for (Drawing.Node c : n.children) most = Math.max(most, usual(c));
        return Math.max(min(n), most + sides(n));
      }
      case ROW: {
        float sum = n.gap * Math.max(0, n.children.size() - 1);
        for (Drawing.Node c : n.children) sum += fixed(c) ? min(c) : usual(c);
        return Math.max(min(n), sum + sides(n));
      }
      default:
        return min(n);
    }
  }

  /** The most columns up to {@code cols} that are wide enough, without leaving one cell alone in its line where that can be. */
  static int columns (int cols, int count, float need, float gap, float inner) {
    int n = cols;
    while (n > 1 && (inner - gap * (n - 1)) / n + .01f < need) n--;
    if (n < cols && count % n == 1) {
      for (int k = n - 1; k > 1; k--) if (count % k == 0) return k;
    }
    return n;
  }

  private void row (Placed p, float inner) {
    Drawing.Node n = p.node;
    boolean small = true;
    float sum = -n.gap;
    for (Drawing.Node c : n.children) {
      small &= c.grow == 0 && !c.w.part && natural(c) <= inner * .6f;
      sum += n.gap + base(c, inner);
    }
    // Small things that do not fit in one line keep their width and go on in the next.
    boolean flow = small && sum > inner + .01f;
    p.lineGap = n.gap > 0 ? n.gap : 4;
    int from = 0;
    while (from < n.children.size()) {
      int to = from;
      float used = 0;
      while (to < n.children.size()) {
        Drawing.Node c = n.children.get(to);
        float w = flow ? Math.min(inner, natural(c)) : least(c);
        if (to > from && used + n.gap + w > inner + .01f) break;
        used += (to > from ? n.gap : 0) + w;
        to++;
      }
      line(p, from, to, inner);
      p.line(from);
      from = to;
    }
  }

  /** The least a child of a row can do with. */
  private float least (Drawing.Node c) {
    return Math.min(min(c), natural(c));
  }

  private float base (Drawing.Node c, float inner) {
    return c.w.given ? Math.max(least(c), Math.min(inner, c.w.of(inner))) : c.grow > 0 ? least(c) : Math.min(inner, natural(c));
  }

  /** The children [from, to) of a row in one line, each with its width. */
  private void line (Placed p, int from, int to, float inner) {
    Drawing.Node n = p.node;
    int count = to - from;
    float[] w = new float[count];
    float avail = inner - n.gap * (count - 1), fixed = 0, growing = 0, weights = 0;
    for (int i = 0; i < count; i++) {
      Drawing.Node c = n.children.get(from + i);
      w[i] = base(c, inner);
      if (c.grow > 0 && !c.w.given) {
        growing += w[i];
        weights += c.grow;
      } else {
        fixed += w[i];
      }
    }
    if (fixed + growing > avail) { // the widest give way first, none below what it needs
      float lo = 0, hi = inner;
      for (int k = 0; k < 24; k++) {
        float mid = (lo + hi) / 2, sum = 0;
        for (int i = 0; i < count; i++) sum += Math.min(w[i], Math.max(mid, least(n.children.get(from + i))));
        if (sum > avail) hi = mid;
        else lo = mid;
      }
      for (int i = 0; i < count; i++) w[i] = Math.min(w[i], Math.max(lo, least(n.children.get(from + i))));
    } else if (weights > 0) {
      // By weight, but none narrower than it can be.
      boolean[] held = new boolean[count];
      float left = avail - fixed;
      boolean again = true;
      while (again && weights > 0) {
        again = false;
        for (int i = 0; i < count; i++) {
          Drawing.Node c = n.children.get(from + i);
          if (c.grow <= 0 || c.w.given || held[i] || left * c.grow / weights >= least(c)) continue;
          held[i] = again = true;
          left -= w[i];
          weights -= c.grow;
          break;
        }
      }
      for (int i = 0; i < count; i++) {
        Drawing.Node c = n.children.get(from + i);
        if (c.grow > 0 && !c.w.given && !held[i]) w[i] = Math.max(w[i], left * c.grow / weights);
      }
    }
    for (int i = 0; i < count; i++) p.children.add(place(n.children.get(from + i), Math.max(1, Math.min(w[i], inner))));
  }

  // ---------------------------------------------------------------------------------------------
  // Painting

  /** {@code on}: the nearest filled box; {@code card}: the nearest one with the look's corner, {@code inset}: the paddings since its edge. */
  private void paint (Placed p, float x, float y, float alpha, Panel on, Panel card, float inset) {
    Drawing.Node n = p.node;
    float a = alpha * n.opacity;
    x += p.x;
    y += p.y;
    if (a <= 0) return;
    if (n.painted()) {
      Panel r = new Panel();
      r.x = x;
      r.y = y;
      r.alpha = a;
      r.width = p.width;
      r.height = p.height;
      r.radius = Math.min(n.radius, Math.min(p.width, p.height) / 2);
      r.fill = n.fill;
      r.stroke = n.stroke;
      r.on = on;
      float half = Math.min(p.width, p.height) / 2;
      boolean round = n.rounded && n.radius >= half - .01f;
      r.tile = n.fill != null && n.children.size() == 1 && n.children.get(0).kind == Drawing.Kind.ICON && !n.children.get(0).painted()
        && p.width <= TILE && Math.abs(p.width - p.height) < 1;
      if (r.tile) r.icon = n.children.get(0).icon;
      r.card = !round && !r.tile && (!n.rounded || n.radius >= 10 && n.radius <= 28);
      r.inset = card == null ? 0 : card.inset + inset;
      r.strokeWidth = Math.min(n.strokeWidth, Math.min(p.width, p.height) / 2);
      out.add(r);
      if (n.fill != null) on = r;
      if (r.card) {
        card = r;
        inset = 0;
      }
    }
    inset += Math.min(Math.min(n.pad[0], n.pad[2]), Math.min(n.pad[1], n.pad[3]));
    if (n.kind == Drawing.Kind.TEXT) {
      float free = Math.max(0, p.height - n.pad[0] - n.pad[2] - text(n).height(p.lines));
      float top = y + n.pad[0] + side(n.justify, free);
      for (DrawingText.Line l : p.lines) {
        float ascent = 0, descent = 0;
        for (DrawingText.Run r : l.runs) {
          ascent = Math.max(ascent, measure.ascent(r.font));
          descent = Math.max(descent, measure.descent(r.font));
        }
        float base = top + l.top + (text(n).lineHeight - ascent - descent) / 2 + ascent;
        for (DrawingText.Run r : l.runs) {
          Text t = new Text();
          t.x = x + n.pad[3] + r.x;
          t.y = base;
          t.alpha = a;
          t.text = r.text;
          t.font = r.font;
          t.width = r.width;
          t.code = r.code;
          t.link = r.link;
          t.on = on;
          t.color = r.link != null ? ACCENT : n.color;
          out.add(t);
        }
      }
    } else if (n.svg != null) {
      Picture q = new Picture();
      q.svg = n.svg;
      q.alpha = a;
      float w = p.width - sides(n), h = p.height - n.pad[0] - n.pad[2];
      if (n.kind == Drawing.Kind.ICON) h = w = Math.min(w, iconSize(n));
      q.scale = Math.min(w / n.svg.width, h / n.svg.height);
      q.width = n.svg.width * q.scale;
      q.height = n.svg.height * q.scale;
      q.x = x + n.pad[3] + (n.align == Drawing.Place.START ? 0 : n.align == Drawing.Place.END ? w - q.width : (w - q.width) / 2);
      q.y = y + n.pad[0] + (h - q.height) / 2;
      q.fit = n.svg.fit(measure);
      q.current = n.color;
      q.on = on;
      q.icon = n.icon;
      out.add(q);
    }
    for (Placed c : p.children) {
      int at = out.size();
      paint(c, x, y, a, on, card, inset);
      if (at == out.size()) continue;
      Op first = out.get(at);
      if (c.node.kind == Drawing.Kind.ICON) ((Picture) out.get(out.size() - 1)).bold = bold(n);
      if (n.kind == Drawing.Kind.STACK && first instanceof Panel && ((Panel) first).fill != null) on = (Panel) first; // the next one lies on it
    }
  }

  /** The largest square that is an icon's tile. */
  private static final float TILE = 48;

  /** Whether the first text beside an icon starts bold. */
  private static boolean bold (Drawing.Node parent) {
    for (Drawing.Node c : parent.children) {
      if (c.kind == Drawing.Kind.TEXT) {
        if (c.weight >= 600) return true;
        for (TdApi.TextEntity e : c.text.entities) if (e.offset == 0 && e.type instanceof TdApi.TextEntityTypeBold) return true;
        return false;
      }
      if (c.kind == Drawing.Kind.COL && !c.children.isEmpty()) return bold(c);
    }
    return false;
  }

  private static final Svg.Color ACCENT = Svg.color("accent");
}

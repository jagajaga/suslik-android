/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * An {@code <svg>} of a {@link Drawing}, read into a flat list of things to draw. It knows a short list of elements and
 * attributes and ignores everything else: nothing in it runs, and no address is ever followed. Numbers are finite and
 * within {@link #MAX_NUMBER}; what arrow heads, paths and dashes multiply to is limited too. Reading never throws.
 *
 * <p>Colours are names the app fills from its theme ({@link Color#token}), or RGB. Points are in the picture's units;
 * every {@link Item} has its own matrix, so the app only draws them in order.
 */
public final class Svg {
  static final float MAX_NUMBER = 1e6f;
  /** What markers may multiply the elements to, the points of all paths, and the dashes of one line and of all. */
  static final int MAX_ITEMS = 3000, MAX_SEGMENTS = 30000, MAX_DASHES = 2000, MAX_ALL_DASHES = 10000;
  static final int MAX_LINE = 1000, MAX_CLIPS = 4;

  /** Room between a line of text and the sides of the rect it stands in, and how far a line shrinks for it. */
  public static final float RECT_ROOM = 6f, MIN_SCALE = .75f;

  /** The names of colours: the theme's own, then the hues. */
  public static final List<String> TOKENS = Collections.unmodifiableList(Arrays.asList(
    "text", "muted", "border", "surface", "card", "bg", "accent",
    "red", "orange", "yellow", "green", "teal", "blue", "violet", "pink", "brown", "grey"));

  // ---------------------------------------------------------------------------------------------
  // What is drawn

  /** A theme colour ({@link #token} set) or an RGB one, {@link #alpha} opaque. */
  public static final class Color {
    public static final Color TEXT = new Color("text", 0, 1f);
    /** The colour of the icon the picture belongs to; the text's elsewhere. */
    public static final Color CURRENT = new Color("current", 0, 1f);
    public final String token;
    public final int rgb;
    public final float alpha;

    Color (String token, int rgb, float alpha) {
      this.token = token;
      this.rgb = rgb;
      this.alpha = alpha;
    }

    @Override
    public String toString () {
      String c = token != null ? token : String.format(Locale.ROOT, "#%06x", rgb);
      return alpha == 1f ? c : c + "/" + Math.round(alpha * 100);
    }
  }

  public static final class Stop {
    public final float offset;
    public final Color color;

    Stop (float offset, Color color) {
      this.offset = offset;
      this.color = color;
    }
  }

  /** A gradient from x1, y1 to x2, y2, or around x1, y1 within {@link #radius}; fractions of the shape's box unless {@link #userSpace}. */
  public static final class Gradient {
    public final float x1, y1, x2, y2, radius;
    public final boolean radial, userSpace;
    public final List<Stop> stops = new ArrayList<>();

    Gradient (float x1, float y1, float x2, float y2, float radius, boolean radial, boolean userSpace) {
      this.x1 = x1;
      this.y1 = y1;
      this.x2 = x2;
      this.y2 = y2;
      this.radius = radius;
      this.radial = radial;
      this.userSpace = userSpace;
    }
  }

  /** A colour or a gradient. Null where nothing is painted ({@code none}). */
  public static final class Ink {
    public final Color color;
    /** Set when the picture defines it; else {@link #color}. */
    public Gradient gradient;
    final String ref;

    Ink (Color color, String ref) {
      this.color = color;
      this.ref = ref;
    }
  }

  /** What is drawn shows only inside these shapes. */
  public static final class Clip {
    public final List<Shape> shapes;
    public final float[] m;

    Clip (List<Shape> shapes, float[] m) {
      this.shapes = shapes;
      this.m = m;
    }
  }

  public abstract static class Item {
    /** a b c d e f: x' = ax + cy + e, y' = bx + dy + f. */
    public final float[] m;
    /** All of them at once; empty for most. */
    public List<Clip> clips = Collections.emptyList();
    /** Names the item needs that came with no meaning: unknown, or not written yet. */
    boolean unresolved;

    Item (float[] m) {
      this.m = m;
    }

    abstract Item moved (float[] by);
  }

  public static final byte MOVE = 0, LINE = 1, CUBIC = 2, CLOSE = 3;
  public static final int BUTT = 0, MITER = 0, ROUND = 1, SQUARE = 2, BEVEL = 2;

  public static final class Shape extends Item {
    public byte[] ops;
    /** x, y for MOVE and LINE, three pairs for CUBIC. */
    public float[] points;
    public Ink fill, stroke;
    public float fillAlpha = 1f, strokeAlpha = 1f, strokeWidth = 1f;
    public float[] dash;
    public int cap, join;
    /** x, y, width, height, and the corners' rx, ry, of a {@code rect}; null for other shapes. */
    public float[] rect;
    String markerStart, markerMid, markerEnd;

    Shape (float[] m) {
      super(m);
    }

    @Override
    Item moved (float[] by) {
      Shape s = new Shape(multiply(by, m));
      s.ops = ops;
      s.points = points;
      s.fill = fill;
      s.stroke = stroke;
      s.fillAlpha = fillAlpha;
      s.strokeAlpha = strokeAlpha;
      s.strokeWidth = strokeWidth;
      s.dash = dash;
      s.cap = cap;
      s.join = join;
      return s;
    }
  }

  public static final int START = 0, MIDDLE = 1, END = 2;

  /** One line of text: everything up to the next own x. */
  public static final class Line extends Item {
    public float x, y;
    public int anchor;
    public final List<Run> runs = new ArrayList<>();

    Line (float[] m) {
      super(m);
    }

    @Override
    Item moved (float[] by) {
      Line l = new Line(multiply(by, m));
      l.x = x;
      l.y = y;
      l.anchor = anchor;
      l.runs.addAll(runs);
      return l;
    }

    public String text () {
      StringBuilder b = new StringBuilder();
      for (Run r : runs) b.append(r.text);
      return b.toString();
    }

    float size () {
      float s = 0;
      for (Run r : runs) s = Math.max(s, r.font.size);
      return s;
    }

    /** As wide as {@code measure} says its runs are, one after another. */
    public float width (DrawingLayout.Measure measure) {
      float w = 0;
      for (Run r : runs) w += r.dx + measure.width(r.text, r.font);
      return w;
    }
  }

  /** A stretch of a {@link Line} in one style, {@link #dx} after the one before it, its baseline {@link #dy} below the line's. */
  public static final class Run {
    public String text = "";
    public DrawingLayout.Font font;
    public float dx, dy, alpha = 1f;
    public Ink fill;
  }

  /** The {@code viewBox}; zero size when there is none, and then nothing is drawn. */
  public final float x, y, width, height;
  public final List<Item> items;

  private Svg (float[] box, List<Item> items) {
    this.x = box[0];
    this.y = box[1];
    this.width = box[2];
    this.height = box[3];
    this.items = Collections.unmodifiableList(items);
  }

  /**
   * {@code open}: the answer is still being written and ends inside this picture. What names something not written yet
   * (a gradient, an arrow head) is left out then, so that nothing changes its look once it is there.
   */
  static Svg read (Markup.Tag tag, boolean open) {
    Reader r = new Reader();
    try {
      r.run(tag, open);
    } catch (RuntimeException e) {
      r.items.clear(); // nothing known throws; a picture is never worth a crash
    }
    boolean shaped = r.box[2] > 0 && r.box[3] > 0;
    return new Svg(shaped ? r.box : new float[4], shaped ? r.items : new ArrayList<Item>());
  }

  /** The inside of a 24 by 24 line icon, drawn in {@link Color#CURRENT}. */
  static Svg icon (String inside) {
    Markup.Tag root = Markup.read("<svg viewBox='0 0 24 24' fill='none' stroke='currentColor' stroke-width='2' stroke-linecap='round' stroke-linejoin='round'>" + inside + "</svg>");
    return read((Markup.Tag) root.children.get(0), false);
  }

  // ---------------------------------------------------------------------------------------------
  // Text that stays inside

  /** How a line of text is drawn so that it stays inside: this much smaller, and moved this far to the right. */
  public static final class Fit {
    static final Fit NONE = new Fit(1f, 0f);
    public final float scale, shift;

    Fit (float scale, float shift) {
      this.scale = scale;
      this.shift = shift;
    }
  }

  /**
   * A line standing in a rect keeps {@link #RECT_ROOM} to its sides, down to {@link #MIN_SCALE}; a line that would leave
   * the picture shrinks the same way, then moves inwards, and only a line longer than the whole picture gets smaller still.
   */
  public List<Fit> fit (DrawingLayout.Measure measure) {
    List<Fit> out = new ArrayList<>(items.size());
    List<float[]> rects = new ArrayList<>();
    for (Item item : items) {
      float[] m = item.m;
      boolean straight = m[1] == 0 && m[2] == 0 && m[0] > 0 && m[3] > 0; // turned text stays as written
      if (item instanceof Shape) {
        float[] r = ((Shape) item).rect;
        if (r != null && straight) rects.add(new float[] {m[0] * r[0] + m[4], m[3] * r[1] + m[5], m[0] * r[2], m[3] * r[3]});
        out.add(Fit.NONE);
        continue;
      }
      Line line = (Line) item;
      float w = straight ? line.width(measure) * m[0] : 0;
      if (!(w > 0)) {
        out.add(Fit.NONE);
        continue;
      }
      float ax = m[0] * line.x + m[4], ay = m[3] * (line.y - line.size() * .3f) + m[5];
      float[] in = null;
      for (float[] r : rects) {
        boolean inside = ax >= r[0] && ax <= r[0] + r[2] && ay >= r[1] && ay <= r[1] + r[3];
        if (inside && (in == null || r[2] * r[3] <= in[2] * in[3])) in = r;
      }
      float scale = 1f;
      if (in != null) {
        float keep = Math.min(RECT_ROOM, in[2] * .18f); // a small box has less to give
        scale = Math.min(scale, room(line.anchor, ax, in[0] + keep, in[0] + in[2] - keep) / w);
      }
      scale = Math.max(MIN_SCALE, Math.min(scale, room(line.anchor, ax, x, x + width) / w));
      scale = Math.min(scale, width / w);
      float left = line.anchor == START ? ax : line.anchor == END ? ax - w * scale : ax - w * scale / 2f;
      float shift = left < x ? x - left : Math.min(0, x + width - (left + w * scale));
      out.add(scale == 1f && Math.abs(shift) < .01f ? Fit.NONE : new Fit(scale, shift / m[0]));
    }
    return out;
  }

  private static float room (int anchor, float at, float left, float right) {
    return anchor == START ? right - at : anchor == END ? at - left : 2f * Math.min(at - left, right - at);
  }

  // ---------------------------------------------------------------------------------------------
  // Reading

  private static final class Marker {
    final List<Item> items = new ArrayList<>();
    float refX, refY, width = 3, height = 3, angle;
    float[] box;
    boolean auto, reverse, userSpace;
  }

  /** What an element hands down to those inside it. */
  private static final class Style implements Cloneable {
    float[] m = {1, 0, 0, 1, 0, 0};
    Ink fill = new Ink(Color.TEXT, null), stroke;
    float opacity = 1, fillOpacity = 1, strokeOpacity = 1, strokeWidth = 1, fontSize = 16;
    float[] dash;
    int cap, join, anchor, weight = 400;
    boolean italic;
    /** Added to y, in font sizes. */
    float baseline;
    String markerStart, markerMid, markerEnd;
    /** Names of clip paths with the matrix they were named under. */
    List<Object[]> clips = Collections.emptyList();

    Style copy () {
      try {
        return (Style) clone();
      } catch (CloneNotSupportedException e) {
        throw new AssertionError(e);
      }
    }
  }

  /** A {@code text} element being read. */
  private static final class Texts {
    final List<Line> lines = new ArrayList<>();
    final Style style;
    float y, dx, dy;
    Line line;
    /** The last character so far, for spaces across runs. */
    boolean space = true;

    Texts (Style style) {
      this.style = style;
    }
  }

  private static final class Reader {
    float[] box = new float[4];
    int segments, dashes, runs;
    final List<Item> items = new ArrayList<>();
    final List<Ink> inks = new ArrayList<>();
    final Map<Item, List<Object[]>> clipped = new java.util.IdentityHashMap<>();
    final Map<String, Gradient> gradients = new HashMap<>();
    final Map<String, Marker> markers = new HashMap<>();
    final Map<String, List<Item>> clipPaths = new HashMap<>();

    void run (Markup.Tag svg, boolean open) {
      box = viewBox(svg.attrs);
      if (box[2] <= 0) return;
      Style st = style(new Style(), svg.attrs);
      inside(svg, st, items);
      resolve();
      if (open) {
        for (int i = items.size() - 1; i >= 0; i--) if (items.get(i).unresolved) items.remove(i);
      }
    }

    private void inside (Markup.Tag tag, Style st, List<Item> sink) {
      for (Object c : tag.children) {
        if (c instanceof Markup.Tag) element((Markup.Tag) c, st, sink);
      }
    }

    private void element (Markup.Tag t, Style up, List<Item> sink) {
      Map<String, String> a = t.attrs;
      Style st = style(up, a);
      switch (t.name) {
        case "title":
          break;
        case "defs":
          inside(t, st, null);
          break;
        case "svg":
          st.m = multiply(st.m, new float[] {1, 0, 0, 1, number(a, "x", 0, 0), number(a, "y", 1, 0)});
          inside(t, st, sink);
          break;
        case "text":
          if (sink != null && t.closed) text(t, st, sink);
          break;
        case "lineargradient":
        case "radialgradient":
          if (t.closed) gradient(t);
          break;
        case "marker":
          if (t.closed && a.get("id") != null && !markers.containsKey(a.get("id"))) marker(t);
          break;
        case "clippath":
          if (t.closed && a.get("id") != null && !clipPaths.containsKey(a.get("id"))) {
            List<Item> shapes = new ArrayList<>();
            Style own = new Style();
            if (a.get("transform") != null) own.m = transform(a.get("transform"));
            clipPaths.put(a.get("id"), shapes);
            inside(t, own, shapes);
          }
          break;
        case "rect":
        case "circle":
        case "ellipse":
        case "line":
        case "polyline":
        case "polygon":
        case "path":
          if (sink != null) shape(t.name, a, st, sink);
          inside(t, up, sink); // a shape nobody closed: what follows it is not its own
          break;
        default: // g, and what has no meaning here
          inside(t, st, sink);
      }
    }

    private void add (List<Item> sink, Item item, Style st) {
      for (float v : item.m) if (!(Math.abs(v) <= 1e9f)) return; // not finite, or nowhere near the picture
      if (sink.size() >= MAX_ITEMS) return;
      sink.add(item);
      if (!st.clips.isEmpty()) clipped.put(item, st.clips);
    }

    private void gradient (Markup.Tag t) {
      Map<String, String> a = t.attrs;
      String id = a.get("id");
      if (id == null || gradients.containsKey(id)) return;
      boolean radial = t.name.equals("radialgradient"), user = "userSpaceOnUse".equalsIgnoreCase(a.get("gradientunits"));
      Gradient g;
      if (radial) {
        float cx = part(a.get("cx"), .5f, user, 0), cy = part(a.get("cy"), .5f, user, 1);
        g = new Gradient(cx, cy, cx, cy, Math.max(0, part(a.get("r"), .5f, user, 2)), true, user);
      } else {
        g = new Gradient(part(a.get("x1"), 0, user, 0), part(a.get("y1"), 0, user, 1), part(a.get("x2"), 1, user, 0), part(a.get("y2"), 0, user, 1), 0, false, user);
      }
      for (Object c : t.children) {
        if (!(c instanceof Markup.Tag) || !((Markup.Tag) c).name.equals("stop") || g.stops.size() >= 32) continue;
        Markup.Tag s = (Markup.Tag) c;
        Color color = s.get("stop-color") == null ? Color.TEXT : color(s.get("stop-color"));
        if (color == null) color = new Color("text", 0, 0);
        float at = Math.max(0, Math.min(1, fraction(s.get("offset"), 0)));
        if (!g.stops.isEmpty()) at = Math.max(at, g.stops.get(g.stops.size() - 1).offset);
        g.stops.add(new Stop(at, new Color(color.token, color.rgb, color.alpha * unit(s.get("stop-opacity"), 1))));
      }
      if (!g.stops.isEmpty()) gradients.put(id, g);
    }

    /** A gradient's length: a part of the shape's box, or the picture's units. */
    private float part (String v, float or, boolean user, int axis) {
      if (!user) return fraction(v, or);
      float[] l = lengths(v == null ? or * 100 + "%" : v, axis, 16);
      return l.length > 0 ? l[0] : or;
    }

    private void marker (Markup.Tag t) {
      Map<String, String> a = t.attrs;
      Marker k = new Marker();
      k.width = number(a, "markerwidth", 0, 3);
      k.height = number(a, "markerheight", 1, 3);
      k.box = a.containsKey("viewbox") ? viewBox(a) : null;
      k.refX = ref(a.get("refx"), k.box == null ? 0 : k.box[0], k.box == null ? k.width : k.box[2]);
      k.refY = ref(a.get("refy"), k.box == null ? 0 : k.box[1], k.box == null ? k.height : k.box[3]);
      String orient = a.get("orient") == null ? "" : a.get("orient").trim();
      k.auto = orient.startsWith("auto");
      k.reverse = orient.equals("auto-start-reverse");
      k.angle = k.auto ? 0 : parse(orient, 0);
      k.userSpace = "userSpaceOnUse".equalsIgnoreCase(a.get("markerunits"));
      markers.put(a.get("id"), k);
      Style own = style(new Style(), a);
      own.markerStart = own.markerMid = own.markerEnd = null;
      inside(t, own, k.items);
    }

    private static float ref (String v, float from, float size) {
      if (v == null) return 0;
      if (v.equals("center")) return from + size / 2;
      if (v.equals("right") || v.equals("bottom")) return from + size;
      return parse(v, 0);
    }

    /** Everything that names something gets it. */
    private void resolve () {
      for (Ink ink : inks) ink.gradient = gradients.get(ink.ref);
      for (List<Item> shapes : clipPaths.values()) for (int i = shapes.size() - 1; i >= 0; i--) if (!(shapes.get(i) instanceof Shape)) shapes.remove(i);
      for (Map.Entry<Item, List<Object[]>> e : clipped.entrySet()) {
        List<Clip> clips = new ArrayList<>();
        for (Object[] c : e.getValue()) {
          List<Item> shapes = clipPaths.get((String) c[0]);
          if (shapes == null) {
            e.getKey().unresolved = true;
            continue;
          }
          List<Shape> only = new ArrayList<>();
          for (Item s : shapes) only.add((Shape) s);
          clips.add(new Clip(only, (float[]) c[1]));
        }
        e.getKey().clips = clips;
      }
      for (Item item : items) {
        if (item instanceof Shape) {
          Shape s = (Shape) item;
          item.unresolved |= missing(s.fill) || missing(s.stroke);
          for (String k : new String[] {s.markerStart, s.markerMid, s.markerEnd}) item.unresolved |= k != null && !markers.containsKey(k);
        } else {
          for (Run r : ((Line) item).runs) item.unresolved |= missing(r.fill);
        }
      }
      if (!markers.isEmpty()) addMarkers();
    }

    private static boolean missing (Ink ink) {
      return ink != null && ink.ref != null && ink.gradient == null;
    }

    // Text

    private void text (Markup.Tag t, Style st, List<Item> sink) {
      Texts x = new Texts(st);
      place(x, st, t.attrs, true);
      spans(t, x, st);
      for (Line l : x.lines) {
        Run last = l.runs.get(l.runs.size() - 1);
        int e = last.text.length();
        while (e > 0 && last.text.charAt(e - 1) == ' ') e--;
        last.text = last.text.substring(0, e);
        if (!l.text().trim().isEmpty()) add(sink, l, st);
      }
    }

    private void spans (Markup.Tag t, Texts x, Style st) {
      for (Object c : t.children) {
        if (c instanceof String) {
          chars((String) c, x, st);
        } else if (!((Markup.Tag) c).name.equals("title")) {
          Markup.Tag s = (Markup.Tag) c;
          Style own = style(st, s.attrs);
          own.m = st.m;
          place(x, own, s.attrs, false);
          spans(s, x, own);
        }
      }
    }

    private void chars (String s, Texts t, Style st) {
      StringBuilder b = new StringBuilder();
      int room = MAX_LINE - (t.line.runs.isEmpty() ? 0 : t.line.text().length());
      for (int k = 0; k < s.length() && b.length() < room; k++) {
        char c = s.charAt(k);
        boolean ws = Markup.isSpace(c) || Character.isISOControl(c);
        if (ws && t.space) continue;
        b.append(ws ? ' ' : c);
        t.space = ws;
      }
      if (b.length() > 0 && Character.isHighSurrogate(b.charAt(b.length() - 1))) b.setLength(b.length() - 1);
      if (b.length() == 0 || ++runs > MAX_ITEMS) return;
      Run r = new Run();
      r.text = b.toString();
      r.font = new DrawingLayout.Font(st.fontSize, st.weight, st.italic, false);
      r.fill = st.fill;
      r.alpha = st.fill == null ? 0 : st.opacity * st.fillOpacity;
      r.dx = t.dx;
      r.dy = t.y + t.dy + st.baseline * st.fontSize - t.line.y;
      t.dx = 0;
      if (t.line.runs.isEmpty()) {
        t.line.anchor = st.anchor;
        t.line.x += r.dx;
        r.dx = 0;
        t.lines.add(t.line);
      }
      t.line.runs.add(r);
    }

    /** A new x starts a new line; dx, dy and y move on from where the text is. */
    private void place (Texts t, Style st, Map<String, String> a, boolean first) {
      float[] xs = lengths(a.get("x"), 0, st.fontSize), ys = lengths(a.get("y"), 1, st.fontSize);
      float[] dx = lengths(a.get("dx"), 0, st.fontSize), dy = lengths(a.get("dy"), 1, st.fontSize);
      if (ys.length > 0) {
        t.y = ys[0];
        t.dy = 0;
      }
      if (dx.length > 0) t.dx += dx[0];
      if (dy.length > 0) t.dy += dy[0];
      if (first || xs.length > 0) {
        Line l = new Line(t.style.m);
        l.x = xs.length > 0 ? xs[0] : 0;
        l.y = t.y + t.dy;
        t.line = l;
        t.space = true;
      }
    }

    // Attributes

    private float[] viewBox (Map<String, String> a) {
      float[] v = numbers(a.get("viewbox"), 4);
      if (v.length == 4) return v[2] > 0 && v[3] > 0 ? v : new float[4];
      String w = a.containsKey("width") ? a.get("width") : a.get("w"), h = a.containsKey("height") ? a.get("height") : a.get("h");
      if (w == null || h == null || w.contains("%") || h.contains("%")) return new float[4];
      float fw = parse(w, 0), fh = parse(h, 0);
      return fw > 0 && fh > 0 ? new float[] {0, 0, fw, fh} : new float[4];
    }

    private Style style (Style up, Map<String, String> a) {
      Style s = up.copy();
      for (Map.Entry<String, String> e : a.entrySet()) {
        String v = e.getValue();
        if (v.equals("inherit")) continue;
        switch (e.getKey()) {
          case "transform": s.m = multiply(up.m, transform(v)); break;
          case "fill": s.fill = ink(v); break;
          case "stroke": s.stroke = ink(v); break;
          case "opacity": s.opacity = up.opacity * unit(v, 1); break;
          case "fill-opacity": s.fillOpacity = unit(v, up.fillOpacity); break;
          case "stroke-opacity": s.strokeOpacity = unit(v, up.strokeOpacity); break;
          case "stroke-width": s.strokeWidth = Math.max(0, parse(v, up.strokeWidth)); break;
          case "stroke-dasharray": s.dash = dash(v); break;
          case "stroke-linecap": s.cap = v.equals("round") ? ROUND : v.equals("square") ? SQUARE : BUTT; break;
          case "stroke-linejoin": s.join = v.equals("round") ? ROUND : v.equals("bevel") ? BEVEL : MITER; break;
          case "font-size": {
            float f = v.endsWith("%") ? up.fontSize * parse(v, 100) / 100f : v.endsWith("em") ? up.fontSize * parse(v, 1) : parse(v, up.fontSize);
            if (f > 0) s.fontSize = Math.min(f, 2000);
            break;
          }
          case "font-weight": s.weight = weight(v, up.weight); break;
          case "font-style": s.italic = v.equals("italic") || v.equals("oblique"); break;
          case "text-anchor": s.anchor = v.equals("middle") ? MIDDLE : v.equals("end") ? END : START; break;
          case "dominant-baseline":
            s.baseline = v.equals("middle") || v.equals("central") ? .35f : v.equals("hanging") || v.equals("text-before-edge") || v.equals("text-top") ? .75f
              : v.equals("text-after-edge") || v.equals("ideographic") || v.equals("text-bottom") ? -.22f : 0;
            break;
          case "marker-start": s.markerStart = reference(v); break;
          case "marker-mid": s.markerMid = reference(v); break;
          case "marker-end": s.markerEnd = reference(v); break;
          default: break;
        }
      }
      String clip = a.get("clip-path") == null ? null : reference(a.get("clip-path"));
      if (clip != null && s.clips.size() < MAX_CLIPS) {
        List<Object[]> clips = new ArrayList<>(s.clips);
        clips.add(new Object[] {clip, s.m});
        s.clips = clips;
      }
      return s;
    }

    private static float[] dash (String v) {
      float[] d = numbers(v, 16);
      float sum = 0;
      for (float f : d) {
        if (f < 0) return null;
        sum += f;
      }
      if (!(sum > 0)) return null;
      if (d.length % 2 == 0) return d;
      float[] twice = Arrays.copyOf(d, d.length * 2);
      System.arraycopy(d, 0, twice, d.length, d.length);
      return twice;
    }

    /** The name in {@code url(#name)}; any other address is null. */
    private static String reference (String v) {
      if (!v.startsWith("url(") || v.indexOf(')') < 0) return null;
      String in = v.substring(4, v.indexOf(')')).trim();
      if (in.length() > 1 && (in.charAt(0) == '"' || in.charAt(0) == '\'')) in = in.substring(1, in.length() - 1).trim();
      return in.length() > 1 && in.charAt(0) == '#' ? in.substring(1) : null;
    }

    /** Null for none. */
    private Ink ink (String v) {
      if (v.startsWith("url(")) {
        Ink k = new Ink(Color.TEXT, reference(v));
        if (k.ref != null) inks.add(k);
        return k;
      }
      Color c = color(v);
      return c == null ? null : new Ink(c, null);
    }

    /** An attribute's length; per cent of the picture's width (axis 0), height (1) or both (2). */
    private float number (Map<String, String> a, String key, int axis, float or) {
      float[] v = lengths(a.get(key), axis, 16);
      return v.length > 0 ? v[0] : or;
    }

    private float[] lengths (String v, int axis, float em) {
      if (v == null) return new float[0];
      String t = v.trim();
      int cut = 0;
      while (cut < t.length() && !Markup.isSpace(t.charAt(cut)) && t.charAt(cut) != ',') cut++;
      t = t.substring(0, cut);
      float f = parse(t, Float.NaN);
      if (Float.isNaN(f)) return new float[0];
      if (t.endsWith("%")) {
        float w = box[2], h = box[3];
        f = f / 100f * (axis == 0 ? w : axis == 1 ? h : (float) Math.sqrt((w * w + h * h) / 2));
      } else if (t.endsWith("em")) {
        f *= em;
      }
      return new float[] {bound(f)};
    }

    private static float[] transform (String v) {
      float[] m = {1, 0, 0, 1, 0, 0};
      int p = 0;
      for (int k = 0; k < 16; k++) {
        int open = v.indexOf('(', p), close = open < 0 ? -1 : v.indexOf(')', open);
        if (close < 0) break;
        String name = v.substring(p, open).replace(',', ' ').trim();
        float[] a = numbers(v.substring(open + 1, close), 6);
        p = close + 1;
        if (a.length == 0) continue;
        if (name.equals("translate")) {
          m = multiply(m, new float[] {1, 0, 0, 1, a[0], a.length > 1 ? a[1] : 0});
        } else if (name.equals("scale")) {
          m = multiply(m, new float[] {a[0], 0, 0, a.length > 1 ? a[1] : a[0], 0, 0});
        } else if (name.equals("rotate")) {
          float cx = a.length > 2 ? a[1] : 0, cy = a.length > 2 ? a[2] : 0;
          m = multiply(m, new float[] {1, 0, 0, 1, cx, cy});
          m = multiply(m, turn(a[0]));
          m = multiply(m, new float[] {1, 0, 0, 1, -cx, -cy});
        }
      }
      return m;
    }

    // Shapes

    private void shape (String name, Map<String, String> a, Style st, List<Item> sink) {
      Shape p = new Shape(st.m);
      Path path = new Path();
      switch (name) {
        case "rect": {
          float x = number(a, "x", 0, 0), y = number(a, "y", 1, 0), w = number(a, "width", 0, 0), h = number(a, "height", 1, 0);
          if (!(w > 0 && h > 0)) return;
          float rx = number(a, "rx", 0, -1), ry = number(a, "ry", 1, -1);
          if (rx < 0) rx = Math.max(0, ry);
          if (ry < 0) ry = rx;
          rx = Math.min(rx, w / 2);
          ry = Math.min(ry, h / 2);
          p.rect = new float[] {x, y, w, h, rx, ry};
          path.rect(x, y, w, h, rx, ry);
          break;
        }
        case "circle":
        case "ellipse": {
          float cx = number(a, "cx", 0, 0), cy = number(a, "cy", 1, 0);
          float rx = name.equals("circle") ? number(a, "r", 2, 0) : number(a, "rx", 0, 0);
          float ry = name.equals("circle") ? rx : number(a, "ry", 1, 0);
          if (!(rx > 0 && ry > 0)) return;
          path.ellipse(cx, cy, rx, ry);
          break;
        }
        case "line":
          path.move(number(a, "x1", 0, 0), number(a, "y1", 1, 0));
          path.line(number(a, "x2", 0, 0), number(a, "y2", 1, 0));
          break;
        case "polyline":
        case "polygon": {
          float[] v = numbers(a.get("points"), 2 * MAX_SEGMENTS);
          if (v.length < 4) return;
          path.move(v[0], v[1]);
          for (int k = 2; k + 1 < v.length; k += 2) path.line(v[k], v[k + 1]);
          if (name.equals("polygon")) path.close();
          break;
        }
        default:
          path.read(a.get("d") == null ? "" : a.get("d"));
      }
      if (path.count < 2 || segments + path.count > MAX_SEGMENTS) return;
      segments += path.count;
      p.ops = Arrays.copyOf(path.ops, path.count);
      p.points = Arrays.copyOf(path.points, path.used);
      p.fill = name.equals("line") ? null : st.fill;
      p.stroke = st.strokeWidth > 0 ? st.stroke : null;
      p.fillAlpha = st.opacity * st.fillOpacity;
      p.strokeAlpha = st.opacity * st.strokeOpacity;
      p.strokeWidth = st.strokeWidth;
      p.cap = st.cap;
      p.join = st.join;
      if (!name.equals("rect") && !name.equals("circle") && !name.equals("ellipse")) {
        p.markerStart = st.markerStart;
        p.markerMid = st.markerMid;
        p.markerEnd = st.markerEnd;
      }
      if (st.dash != null && p.stroke != null) {
        float period = 0;
        for (float d : st.dash) period += d;
        double count = path.length() / period * st.dash.length;
        if (count <= MAX_DASHES && dashes + count <= MAX_ALL_DASHES) {
          dashes += (int) count;
          p.dash = st.dash;
        }
      }
      // A rect nobody paints still frames its text.
      if (p.fill != null || p.stroke != null || p.markerStart != null || p.markerMid != null || p.markerEnd != null || p.rect != null) add(sink, p, st);
    }

    /** Arrow heads: each marker's shapes again at the points of each line that names it, right after that line. */
    private void addMarkers () {
      List<Item> out = new ArrayList<>(items.size());
      for (Item item : items) {
        if (out.size() < MAX_ITEMS) out.add(item);
        if (!(item instanceof Shape)) continue;
        Shape s = (Shape) item;
        if (s.markerStart == null && s.markerMid == null && s.markerEnd == null) continue;
        float[][] v = corners(s);
        for (int i = 0; i < v.length; i++) {
          String name = i == 0 ? s.markerStart : i == v.length - 1 ? s.markerEnd : s.markerMid;
          if (name != null) mark(s, markers.get(name), v[i], i == 0, out);
        }
      }
      items.clear();
      items.addAll(out);
    }

    /** The points a shape's line goes through: x, y and the direction there in degrees. */
    private static float[][] corners (Shape s) {
      List<float[]> out = new ArrayList<>(); // x, y, the way in dx dy, the way out dx dy
      float x = 0, y = 0, sx = 0, sy = 0;
      int p = 0;
      for (byte op : s.ops) {
        float fx = x, fy = y, inX, inY;
        if (op == CLOSE) {
          x = sx;
          y = sy;
          inX = x - fx;
          inY = y - fy;
          out.get(out.size() - 1)[4] = inX;
          out.get(out.size() - 1)[5] = inY;
        } else {
          int n = op == CUBIC ? 6 : 2;
          x = s.points[p + n - 2];
          y = s.points[p + n - 1];
          inX = x - fx;
          inY = y - fy;
          if (op == MOVE) {
            sx = x;
            sy = y;
            inX = inY = 0;
          } else {
            float[] from = out.get(out.size() - 1);
            from[4] = inX;
            from[5] = inY;
            if (op == CUBIC) {
              for (int k = 0; k < 4; k += 2) {
                float dx = s.points[p + k] - fx, dy = s.points[p + k + 1] - fy;
                if (dx != 0 || dy != 0) {
                  from[4] = dx;
                  from[5] = dy;
                  break;
                }
              }
              for (int k = 2; k >= 0; k -= 2) {
                float dx = x - s.points[p + k], dy = y - s.points[p + k + 1];
                if (dx != 0 || dy != 0) {
                  inX = dx;
                  inY = dy;
                  break;
                }
              }
            }
          }
          p += n;
        }
        out.add(new float[] {x, y, inX, inY, 0, 0});
      }
      float[][] v = new float[out.size()][];
      for (int i = 0; i < v.length; i++) {
        float[] c = out.get(i);
        double in = Math.hypot(c[2], c[3]), on = Math.hypot(c[4], c[5]);
        double dx = (in > 0 ? c[2] / in : 0) + (on > 0 ? c[4] / on : 0), dy = (in > 0 ? c[3] / in : 0) + (on > 0 ? c[5] / on : 0);
        v[i] = new float[] {c[0], c[1], (float) Math.toDegrees(Math.atan2(dy, dx))};
      }
      return v;
    }

    private static void mark (Shape s, Marker k, float[] at, boolean start, List<Item> out) {
      if (k == null || out.size() + k.items.size() > MAX_ITEMS) return;
      float[] m = multiply(s.m, new float[] {1, 0, 0, 1, at[0], at[1]});
      m = multiply(m, turn(k.auto ? at[2] + (start && k.reverse ? 180 : 0) : k.angle));
      float scale = k.userSpace ? 1 : s.strokeWidth;
      if (k.box != null && k.box[2] > 0) scale *= Math.min(k.width / k.box[2], k.height / k.box[3]);
      if (!(scale > 0)) return;
      m = multiply(m, new float[] {scale, 0, 0, scale, 0, 0});
      m = multiply(m, new float[] {1, 0, 0, 1, -k.refX, -k.refY});
      for (float v : m) if (!(Math.abs(v) <= 1e9f)) return;
      for (Item item : k.items) {
        Item copy = item.moved(m);
        copy.clips = s.clips;
        out.add(copy);
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Numbers, colours, matrices

  /** A length as a part of 1: "50%" and ".5" are both a half. */
  static float fraction (String v, float or) {
    float f = parse(v, Float.NaN);
    return Float.isNaN(f) ? or : v.endsWith("%") ? f / 100f : f;
  }

  static float unit (String v, float or) {
    return v == null ? or : Math.max(0, Math.min(1, fraction(v, or)));
  }

  static int weight (String v, int or) {
    if (v.startsWith("bold")) return 700;
    if (v.equals("normal")) return 400;
    return (int) Math.max(300, Math.min(800, parse(v, or)));
  }

  private static float bound (float f) {
    return Math.max(-MAX_NUMBER, Math.min(MAX_NUMBER, f));
  }

  /** The number {@code v} starts with (units after it are ignored); {@code or} when there is none or it is not finite. */
  static float parse (String v, float or) {
    if (v == null) return or;
    Numbers s = new Numbers(v);
    float f = s.next();
    return s.failed ? or : f;
  }

  static float[] numbers (String v, int max) {
    if (v == null) return new float[0];
    float[] out = new float[Math.min(max, v.length() / 2 + 1)];
    Numbers s = new Numbers(v);
    int n = 0;
    while (n < out.length) {
      float f = s.next();
      if (s.failed) break;
      out[n++] = f;
      s.unit();
    }
    return Arrays.copyOf(out, n);
  }

  /** Reads numbers as path data writes them: "1-2.5.5e1" is 1, -2.5, 5. */
  private static final class Numbers {
    final String s;
    int i;
    boolean failed;

    Numbers (String s) {
      this.s = s;
    }

    void space () {
      while (i < s.length() && (Markup.isSpace(s.charAt(i)) || s.charAt(i) == ',')) i++;
    }

    void unit () {
      while (i < s.length() && (Character.isLetter(s.charAt(i)) || s.charAt(i) == '%')) i++;
    }

    float next () {
      space();
      int from = i, n = s.length(), digits = 0;
      if (i < n && (s.charAt(i) == '-' || s.charAt(i) == '+')) i++;
      while (i < n && digit(s.charAt(i))) {
        i++;
        digits++;
      }
      if (i < n && s.charAt(i) == '.') {
        i++;
        while (i < n && digit(s.charAt(i))) {
          i++;
          digits++;
        }
      }
      if (digits == 0 || digits > 64) {
        failed = true;
        i = from;
        return 0;
      }
      if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
        int e = i + 1;
        if (e < n && (s.charAt(e) == '-' || s.charAt(e) == '+')) e++;
        int d = e;
        while (e < n && digit(s.charAt(e))) e++;
        if (e > d) i = e;
      }
      float f;
      try {
        f = Float.parseFloat(s.substring(from, i));
      } catch (NumberFormatException e) {
        f = Float.NaN;
      }
      if (Float.isNaN(f) || Float.isInfinite(f)) {
        failed = true;
        return 0;
      }
      return bound(f);
    }

    /** An arc's flag: one digit, which may touch the next number. */
    float flag () {
      space();
      if (i < s.length() && (s.charAt(i) == '0' || s.charAt(i) == '1')) return s.charAt(i++) - '0';
      failed = true;
      return 0;
    }

    private static boolean digit (char c) {
      return c >= '0' && c <= '9';
    }
  }

  private static final Map<String, Color> COLORS = new HashMap<>();

  static {
    for (String t : TOKENS) COLORS.put(t, new Color(t, 0, 1f));
    COLORS.put("gray", COLORS.get("grey"));
    COLORS.put("currentcolor", Color.CURRENT);
  }

  /**
   * A name of {@link #TOKENS} (also as {@code var(--name)}), {@code #rgb} or {@code #rrggbb}, each also with its percent of
   * opacity after a slash; null for none. Anything else is the text colour.
   */
  static Color color (String v) {
    String c = v.trim().toLowerCase(Locale.ROOT);
    float alpha = 1f;
    int slash = c.lastIndexOf('/');
    if (slash > 0) {
      alpha = Math.max(0, Math.min(1, parse(c.substring(slash + 1), 100) / 100f));
      c = c.substring(0, slash).trim();
    }
    if (c.equals("none") || c.equals("transparent")) return null;
    if (c.startsWith("var(")) {
      int e = c.indexOf(')'), comma = c.indexOf(',');
      String name = c.substring(4, e < 0 ? c.length() : comma > 0 && comma < e ? comma : e).trim();
      c = name.startsWith("--") ? name.substring(2) : "";
    }
    Color named = COLORS.get(c);
    if (named == null && c.startsWith("#") && (c.length() == 4 || c.length() == 7)) {
      int rgb = 0;
      boolean hex = true;
      for (int i = 1; i < c.length() && hex; i++) {
        int d = Character.digit(c.charAt(i), 16);
        hex = d >= 0;
        rgb = c.length() == 4 ? rgb << 8 | d * 17 : rgb << 4 | d;
      }
      if (hex) named = new Color(null, rgb & 0xFFFFFF, 1f);
    }
    if (named == null) named = Color.TEXT;
    return alpha == 1f ? named : new Color(named.token, named.rgb, alpha);
  }

  static float[] multiply (float[] a, float[] b) {
    return new float[] {
      a[0] * b[0] + a[2] * b[1], a[1] * b[0] + a[3] * b[1],
      a[0] * b[2] + a[2] * b[3], a[1] * b[2] + a[3] * b[3],
      a[0] * b[4] + a[2] * b[5] + a[4], a[1] * b[4] + a[3] * b[5] + a[5]
    };
  }

  private static float[] turn (float degrees) {
    double r = Math.toRadians(degrees);
    float cos = (float) Math.cos(r), sin = (float) Math.sin(r);
    return new float[] {cos, sin, -sin, cos, 0, 0};
  }

  // ---------------------------------------------------------------------------------------------
  // Paths

  private static final class Path {
    byte[] ops = new byte[16];
    float[] points = new float[32];
    int count, used;
    float x, y, startX, startY;

    private void op (byte op, float... p) {
      if (count > MAX_SEGMENTS) return;
      if (count == ops.length) ops = Arrays.copyOf(ops, count * 2);
      while (used + p.length > points.length) points = Arrays.copyOf(points, points.length * 2);
      ops[count++] = op;
      for (float v : p) points[used++] = bound(v == v ? v : 0);
      if (p.length > 0) {
        x = points[used - 2];
        y = points[used - 1];
      }
    }

    void move (float x, float y) {
      op(MOVE, x, y);
      startX = this.x;
      startY = this.y;
    }

    void line (float x, float y) {
      op(LINE, x, y);
    }

    void cubic (float x1, float y1, float x2, float y2, float x, float y) {
      op(CUBIC, x1, y1, x2, y2, x, y);
    }

    void quad (float cx, float cy, float ex, float ey) {
      cubic(x + (cx - x) * 2 / 3, y + (cy - y) * 2 / 3, ex + (cx - ex) * 2 / 3, ey + (cy - ey) * 2 / 3, ex, ey);
    }

    void close () {
      op(CLOSE);
      x = startX;
      y = startY;
    }

    private static final float K = .5522848f;

    void ellipse (float cx, float cy, float rx, float ry) {
      move(cx + rx, cy);
      cubic(cx + rx, cy + ry * K, cx + rx * K, cy + ry, cx, cy + ry);
      cubic(cx - rx * K, cy + ry, cx - rx, cy + ry * K, cx - rx, cy);
      cubic(cx - rx, cy - ry * K, cx - rx * K, cy - ry, cx, cy - ry);
      cubic(cx + rx * K, cy - ry, cx + rx, cy - ry * K, cx + rx, cy);
      close();
    }

    void rect (float l, float t, float w, float h, float rx, float ry) {
      float r = l + w, b = t + h;
      if (rx <= 0 || ry <= 0) {
        move(l, t);
        line(r, t);
        line(r, b);
        line(l, b);
        close();
        return;
      }
      float kx = rx * (1 - K), ky = ry * (1 - K);
      move(l + rx, t);
      line(r - rx, t);
      cubic(r - kx, t, r, t + ky, r, t + ry);
      line(r, b - ry);
      cubic(r, b - ky, r - kx, b, r - rx, b);
      line(l + rx, b);
      cubic(l + kx, b, l, b - ky, l, b - ry);
      line(l, t + ry);
      cubic(l, t + ky, l + kx, t, l + rx, t);
      close();
    }

    /** At least its length: the sides of the control polygon. */
    double length () {
      double sum = 0;
      for (int i = 2; i + 1 < used; i += 2) sum += Math.hypot(points[i] - points[i - 2], points[i + 1] - points[i - 1]);
      return sum * 1.5;
    }

    /** Path data up to the first thing that is not: what SVG draws of a broken path. */
    void read (String d) {
      Numbers s = new Numbers(d);
      char cmd = 0, prev = 0;
      float cx = 0, cy = 0; // the last control point, for S and T
      while (count <= MAX_SEGMENTS) {
        s.space();
        if (s.i >= d.length()) return;
        char c = d.charAt(s.i);
        if (Character.isLetter(c)) {
          if ("MmLlHhVvCcSsQqTtAaZz".indexOf(c) < 0) return;
          s.i++;
          cmd = c;
        } else if (cmd == 0 || cmd == 'Z' || cmd == 'z') {
          return;
        } else if (cmd == 'M') {
          cmd = 'L';
        } else if (cmd == 'm') {
          cmd = 'l';
        }
        if (count == 0 && cmd != 'M' && cmd != 'm') return;
        boolean rel = Character.isLowerCase(cmd);
        char up = Character.toUpperCase(cmd);
        if (count > 0 && up != 'M' && ops[count - 1] == CLOSE && up != 'Z') move(x, y); // goes on from where it closed
        float ox = rel ? x : 0, oy = rel ? y : 0;
        switch (up) {
          case 'M': {
            float a = s.next(), b = s.next();
            if (s.failed) return;
            move(ox + a, oy + b);
            break;
          }
          case 'L': {
            float a = s.next(), b = s.next();
            if (s.failed) return;
            line(ox + a, oy + b);
            break;
          }
          case 'H': {
            float a = s.next();
            if (s.failed) return;
            line(ox + a, y);
            break;
          }
          case 'V': {
            float a = s.next();
            if (s.failed) return;
            line(x, oy + a);
            break;
          }
          case 'C':
          case 'S': {
            boolean smooth = up == 'S';
            boolean after = prev == 'C' || prev == 'S';
            float x1 = smooth ? (after ? 2 * x - cx : x) : ox + s.next();
            float y1 = smooth ? (after ? 2 * y - cy : y) : oy + s.next();
            float x2 = ox + s.next(), y2 = oy + s.next(), ex = ox + s.next(), ey = oy + s.next();
            if (s.failed) return;
            cubic(x1, y1, x2, y2, ex, ey);
            cx = x2;
            cy = y2;
            break;
          }
          case 'Q':
          case 'T': {
            boolean smooth = up == 'T';
            boolean after = prev == 'Q' || prev == 'T';
            float x1 = smooth ? (after ? 2 * x - cx : x) : ox + s.next();
            float y1 = smooth ? (after ? 2 * y - cy : y) : oy + s.next();
            float ex = ox + s.next(), ey = oy + s.next();
            if (s.failed) return;
            quad(x1, y1, ex, ey);
            cx = x1;
            cy = y1;
            break;
          }
          case 'A': {
            float rx = s.next(), ry = s.next(), turn = s.next(), large = s.flag(), sweep = s.flag();
            float ex = ox + s.next(), ey = oy + s.next();
            if (s.failed) return;
            arc(Math.abs(rx), Math.abs(ry), turn, large != 0, sweep != 0, ex, ey);
            break;
          }
          default:
            close();
        }
        prev = up;
      }
    }

    /** SVG's arc as cubics (the implementation notes' conversion from its end points to its centre). */
    private void arc (double rx, double ry, double degrees, boolean large, boolean sweep, float ex, float ey) {
      if (ex == x && ey == y) return;
      if (rx == 0 || ry == 0) {
        line(ex, ey);
        return;
      }
      double phi = Math.toRadians(degrees % 360), cos = Math.cos(phi), sin = Math.sin(phi);
      double dx = (x - ex) / 2.0, dy = (y - ey) / 2.0;
      double x1 = cos * dx + sin * dy, y1 = -sin * dx + cos * dy;
      double over = x1 * x1 / (rx * rx) + y1 * y1 / (ry * ry);
      if (over > 1) {
        rx *= Math.sqrt(over);
        ry *= Math.sqrt(over);
      }
      double den = rx * rx * y1 * y1 + ry * ry * x1 * x1;
      double f = den == 0 ? 0 : Math.sqrt(Math.max(0, (rx * rx * ry * ry - den) / den)) * (large == sweep ? -1 : 1);
      double cx1 = f * rx * y1 / ry, cy1 = -f * ry * x1 / rx;
      double cx = cos * cx1 - sin * cy1 + (x + ex) / 2.0, cy = sin * cx1 + cos * cy1 + (y + ey) / 2.0;
      double from = Math.atan2((y1 - cy1) / ry, (x1 - cx1) / rx), to = Math.atan2((-y1 - cy1) / ry, (-x1 - cx1) / rx);
      double by = to - from;
      if (sweep && by < 0) by += 2 * Math.PI;
      if (!sweep && by > 0) by -= 2 * Math.PI;
      int parts = Math.max(1, (int) Math.ceil(Math.abs(by) / (Math.PI / 2) - 1e-6));
      double step = by / parts, k = 4.0 / 3 * Math.tan(step / 4);
      for (int i = 0; i < parts; i++) {
        double a = from + i * step, b = a + step;
        double ax = Math.cos(a), ay = Math.sin(a), bx = Math.cos(b), bym = Math.sin(b);
        double p1x = rx * (ax - k * ay), p1y = ry * (ay + k * ax), p2x = rx * (bx + k * bym), p2y = ry * (bym - k * bx);
        double p3x = rx * bx, p3y = ry * bym;
        boolean last = i == parts - 1;
        cubic((float) (cos * p1x - sin * p1y + cx), (float) (sin * p1x + cos * p1y + cy),
          (float) (cos * p2x - sin * p2y + cx), (float) (sin * p2x + cos * p2y + cy),
          last ? ex : (float) (cos * p3x - sin * p3y + cx), last ? ey : (float) (sin * p3x + cos * p3y + cy));
      }
    }
  }
}

/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A picture in a bot's answer (a fenced block with the language {@code svg}), read into a flat list of things to draw.
 * It is untrusted text, so nothing of it is ever handed to an XML parser, a web view or the network: this reader knows a
 * short list of elements and attributes and drops everything else with what is inside it (scripts, styles, links, images,
 * {@code use}, {@code foreignObject}, document types and the entities they define).
 *
 * <p>Limits: {@link #MAX_BYTES}, {@link #MAX_ELEMENTS}, {@link #MAX_DEPTH}, {@link #MAX_RATIO}; numbers are finite and
 * within {@link #MAX_NUMBER}. A picture past a limit is not {@link #drawable}; it still has its {@link #title}. Reading
 * never throws, whatever the input, also when it stops in the middle (an answer being written): what is complete so far
 * is there, each element once its tag has closed.
 *
 * <p>Colours are names the app fills from its theme ({@link Color#token}), or RGB. Points are in the picture's units;
 * every {@link Item} has its own matrix, so the app only draws them in order.
 */
public final class Svg {
  public static final int MAX_BYTES = 100 * 1024, MAX_ELEMENTS = 500, MAX_DEPTH = 20;
  /** Height over width, at most. */
  public static final float MAX_RATIO = 3f;
  static final float MAX_NUMBER = 1e6f;
  /** What markers may multiply the elements to, the points of all paths, and the dashes of one line and of all. */
  static final int MAX_ITEMS = 1000, MAX_SEGMENTS = 20000, MAX_DASHES = 2000, MAX_ALL_DASHES = 10000;
  static final int MAX_TITLE = 200, MAX_LINE = 1000;

  /** Room between a line of text and the sides of the rect it stands in, and how far a line shrinks for it. */
  public static final float RECT_ROOM = 8f, RECT_MIN_SCALE = .8f;

  /** The names of {@code var(--…)}. */
  public static final List<String> TOKENS = Collections.unmodifiableList(java.util.Arrays.asList(
    "text", "muted", "border", "surface", "accent", "ok", "warn", "danger", "bg"));

  // ---------------------------------------------------------------------------------------------
  // What is drawn

  /** A theme colour ({@link #token} set) or an opaque RGB one. */
  public static final class Color {
    public static final Color TEXT = new Color("text", 0);
    public final String token;
    public final int rgb;

    Color (String token, int rgb) {
      this.token = token;
      this.rgb = rgb;
    }

    @Override
    public String toString () {
      return token != null ? token : String.format(Locale.ROOT, "#%06x", rgb & 0xFFFFFF);
    }
  }

  public static final class Stop {
    public final float offset, alpha;
    public final Color color;

    Stop (float offset, Color color, float alpha) {
      this.offset = offset;
      this.color = color;
      this.alpha = alpha;
    }
  }

  /** A linear gradient; its ends are fractions of the shape's box unless {@link #userSpace}. */
  public static final class Gradient {
    public final float x1, y1, x2, y2;
    public final boolean userSpace;
    public final List<Stop> stops = new ArrayList<>();

    Gradient (float x1, float y1, float x2, float y2, boolean userSpace) {
      this.x1 = x1;
      this.y1 = y1;
      this.x2 = x2;
      this.y2 = y2;
      this.userSpace = userSpace;
    }
  }

  /** A colour or a gradient. Null where nothing is painted ({@code none}). */
  public static final class Ink {
    public Color color;
    /** Set when the picture defines it; else {@link #color}. */
    public Gradient gradient;
    final String ref;

    Ink (Color color, String ref) {
      this.color = color;
      this.ref = ref;
    }
  }

  public abstract static class Item {
    /** a b c d e f: x' = ax + cy + e, y' = bx + dy + f. */
    public final float[] m;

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
    String markerStart, markerEnd;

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
      s.rect = rect;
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
      for (Run r : runs) s = Math.max(s, r.size);
      return s;
    }
  }

  /** A stretch of a {@link Line} in one style, {@link #dx} after the one before it, its baseline {@link #dy} below the line's. */
  public static final class Run {
    public String text = "";
    public float size, dx, dy, alpha = 1f;
    public boolean bold, italic;
    public Ink fill;
  }

  /** The {@code viewBox}. Zero size when there is none (yet). */
  public final float x, y, width, height;
  /** The picture's {@code <title>}, on one line; empty when it has none. */
  public final String title;
  public final List<Item> items;
  /** Whether there is a picture to show: a known shape within the limits and, once the block is closed, something in it. */
  public final boolean drawable;

  private Svg (float[] box, String title, List<Item> items, boolean drawable) {
    this.x = box[0];
    this.y = box[1];
    this.width = box[2];
    this.height = box[3];
    this.title = title;
    this.items = Collections.unmodifiableList(items);
    this.drawable = drawable;
  }

  private static final int CACHED = 48;
  private static final Map<String, Svg> cache = new LinkedHashMap<String, Svg>(64, .75f, true) {
    @Override
    protected boolean removeEldestEntry (Map.Entry<String, Svg> eldest) {
      return size() > CACHED;
    }
  };

  /** {@link #parse} once for the same text: the same object again, so what the app prepared for it is found again. */
  public static Svg of (String source, boolean closed) {
    if (!closed || source.length() > MAX_BYTES) return parse(source, closed);
    synchronized (cache) {
      Svg s = cache.get(source);
      if (s == null) cache.put(source, s = parse(source, true));
      return s;
    }
  }

  /** Reads {@code source}; {@code closed} is false while the answer is still being written. Never throws, never null. */
  public static Svg parse (String source, boolean closed) {
    String s = source == null ? "" : source;
    boolean tooLong = s.length() > MAX_BYTES || utf8Length(s) > MAX_BYTES;
    Reader r = new Reader(tooLong ? s.substring(0, Math.min(s.length(), MAX_BYTES / 4)) : s);
    try {
      r.run();
    } catch (RuntimeException | StackOverflowError e) {
      r.failed = true; // nothing known throws; a picture is never worth a crash
    }
    float[] box = r.box != null ? r.box : new float[4];
    boolean shaped = box[2] > 0 && box[3] > 0 && box[3] <= box[2] * MAX_RATIO * 1.0001f;
    boolean drawable = shaped && !tooLong && !r.failed && (!closed || !r.items.isEmpty());
    return new Svg(box, r.title, drawable ? r.items : new ArrayList<>(), drawable);
  }

  private static int utf8Length (String s) {
    int n = 0;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      n += c < 0x80 ? 1 : c < 0x800 ? 2 : Character.isSurrogate(c) ? 2 : 3;
    }
    return n;
  }

  // ---------------------------------------------------------------------------------------------
  // Text that stays inside

  /** The width of a line of text in the picture's units, as the app's font draws it. */
  public interface Measure {
    float width (Line line);
  }

  /**
   * How much smaller each item's text is drawn: 1 for shapes and for text that fits. A line standing in a rect keeps
   * {@link #RECT_ROOM} to its sides, down to {@link #RECT_MIN_SCALE}; no line crosses the picture's edge.
   */
  public float[] fit (Measure measure) {
    float[] out = new float[items.size()];
    List<float[]> rects = new ArrayList<>();
    for (int i = 0; i < out.length; i++) {
      out[i] = 1f;
      Item item = items.get(i);
      float[] m = item.m;
      if (m[1] != 0 || m[2] != 0 || m[0] <= 0 || m[3] <= 0) continue; // turned text stays as written
      if (item instanceof Shape) {
        float[] r = ((Shape) item).rect;
        if (r != null) rects.add(new float[] {m[0] * r[0] + m[4], m[3] * r[1] + m[5], m[0] * r[2], m[3] * r[3]});
        continue;
      }
      Line line = (Line) item;
      float w = measure.width(line) * m[0];
      if (!(w > 0)) continue;
      float ax = m[0] * line.x + m[4], ay = m[3] * (line.y - line.size() * .3f) + m[5];
      float[] in = null;
      for (float[] r : rects) {
        boolean inside = ax >= r[0] && ax <= r[0] + r[2] && ay >= r[1] && ay <= r[1] + r[3];
        if (inside && (in == null || r[2] * r[3] <= in[2] * in[3])) in = r;
      }
      float scale = 1f;
      if (in != null) {
        float room = room(line.anchor, ax, in[0] + RECT_ROOM, in[0] + in[2] - RECT_ROOM);
        scale = Math.max(RECT_MIN_SCALE, Math.min(1f, room / w));
      }
      float edge = room(line.anchor, ax, x, x + width);
      if (edge > 0 && w * scale > edge) scale = edge / w;
      out[i] = scale;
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
    int cap, join, anchor;
    boolean bold, italic;
    /** Added to y, in font sizes. */
    float baseline;
    String markerStart, markerEnd;

    Style copy () {
      try {
        return (Style) clone();
      } catch (CloneNotSupportedException e) {
        throw new AssertionError(e);
      }
    }
  }

  private static final class Open {
    final String name;
    final Style style;
    /** Where shapes inside go; null: nowhere (defs, an element that is not on the list). */
    List<Item> sink;
    boolean skip;
    Marker marker;
    Gradient gradient;
    String id;
    Texts texts;
    StringBuilder title;

    Open (String name, Style style) {
      this.name = name;
      this.style = style;
    }
  }

  /** A {@code text} element being read. */
  private static final class Texts {
    final List<Line> lines = new ArrayList<>();
    final float[] m;
    float y, dx, dy;
    Line line;

    Texts (float[] m) {
      this.m = m;
    }
  }

  private static final class Reader {
    final String s;
    final int n;
    int i;
    float[] box;
    String title = "";
    boolean titled, failed;
    int elements, segments, dashes;
    final List<Item> items = new ArrayList<>();
    final List<Open> stack = new ArrayList<>();
    final List<Ink> inks = new ArrayList<>();
    final Map<String, Gradient> gradients = new HashMap<>();
    final Map<String, Marker> markers = new HashMap<>();

    Reader (String s) {
      this.s = s;
      this.n = s.length();
    }

    Open top () {
      return stack.isEmpty() ? null : stack.get(stack.size() - 1);
    }

    void run () {
      boolean ended = false;
      while (i < n && !failed && !ended) {
        int lt = s.indexOf('<', i);
        int to = lt < 0 ? n : lt;
        if (to > i) chars(s.substring(i, to));
        if (lt < 0) break;
        i = lt;
        if (s.startsWith("<!--", i)) {
          int e = s.indexOf("-->", i + 4);
          if (e < 0) break;
          i = e + 3;
        } else if (s.startsWith("<![CDATA[", i)) {
          int e = s.indexOf("]]>", i + 9);
          if (e < 0) break;
          i = e + 3;
        } else if (s.startsWith("<?", i)) {
          int e = s.indexOf("?>", i + 2);
          if (e < 0) break;
          i = e + 2;
        } else if (s.startsWith("<!", i)) {
          int e = s.indexOf('>', i), sub = s.indexOf('[', i);
          if (sub >= 0 && sub < e) { // a document type with its own entities: all of it goes
            int close = s.indexOf(']', sub);
            e = close < 0 ? -1 : s.indexOf('>', close);
          }
          if (e < 0) break;
          i = e + 1;
        } else if (s.startsWith("</", i)) {
          int e = s.indexOf('>', i);
          if (e < 0) break;
          String name = local(s.substring(i + 2, e).trim());
          i = e + 1;
          ended = close(name);
        } else if (i + 1 < n && isNameStart(s.charAt(i + 1))) {
          if (!open()) break; // the tag is not complete (yet)
        } else {
          if (i + 1 >= n) break;
          chars("<");
          i++;
        }
      }
      for (Ink ink : inks) ink.gradient = gradients.get(ink.ref);
      addMarkers();
    }

    private static boolean isNameStart (char c) {
      return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    private static boolean isSpace (char c) {
      return c == ' ' || c == '\n' || c == '\t' || c == '\r' || c == '\f';
    }

    private static String local (String name) {
      return name.startsWith("svg:") ? name.substring(4) : name;
    }

    /** Reads the start tag at {@link #i} and moves past it; false, unmoved, when it is not complete. */
    private boolean open () {
      int p = i + 1;
      while (p < n && !isSpace(s.charAt(p)) && s.charAt(p) != '>' && s.charAt(p) != '/') p++;
      String name = local(s.substring(i + 1, p));
      Map<String, String> attrs = new HashMap<>();
      boolean selfClosed = false;
      while (true) {
        while (p < n && (isSpace(s.charAt(p)) || s.charAt(p) == '/')) {
          selfClosed = s.charAt(p) == '/';
          p++;
        }
        if (p >= n) return false;
        if (s.charAt(p) == '>') {
          p++;
          break;
        }
        selfClosed = false;
        int from = p;
        while (p < n && !isSpace(s.charAt(p)) && s.charAt(p) != '=' && s.charAt(p) != '>' && s.charAt(p) != '/') p++;
        String key = s.substring(from, p);
        while (p < n && isSpace(s.charAt(p))) p++;
        if (p >= n) return false;
        if (s.charAt(p) != '=') {
          if (p == from) p++; // a stray character
          continue;
        }
        p++;
        while (p < n && isSpace(s.charAt(p))) p++;
        if (p >= n) return false;
        char q = s.charAt(p);
        String value;
        if (q == '"' || q == '\'') {
          int e = s.indexOf(q, p + 1);
          if (e < 0) return false;
          value = s.substring(p + 1, e);
          p = e + 1;
        } else {
          int v = p;
          while (p < n && !isSpace(s.charAt(p)) && s.charAt(p) != '>') p++;
          if (p >= n) return false;
          value = s.substring(v, p);
        }
        if (attrs.size() < 64 && !attrs.containsKey(key)) attrs.put(key, value);
      }
      i = p;
      if (++elements > MAX_ELEMENTS) {
        failed = true;
        return true;
      }
      if (!selfClosed && (name.equalsIgnoreCase("script") || name.equalsIgnoreCase("style"))) {
        // Raw text: what looks like a tag in it is not one.
        int e = s.toLowerCase(Locale.ROOT).indexOf("</" + name.toLowerCase(Locale.ROOT), i);
        i = e < 0 ? n : e;
      }
      element(name, attrs, selfClosed);
      return true;
    }

    private void element (String name, Map<String, String> a, boolean selfClosed) {
      Open up = top();
      if (up == null && !name.equals("svg")) {
        // Nothing counts outside the picture; its inside is skipped like any unknown element's.
        if (!selfClosed) push(skipped(name, new Style()));
        return;
      }
      Style st = style(up == null ? new Style() : up.style, a);
      Open o = new Open(name, st);
      if (up != null) {
        o.sink = up.sink;
        o.marker = up.marker;
      }
      if (up != null && up.skip) {
        o = skipped(name, st);
      } else if (up != null && up.texts != null && !name.equals("tspan")) {
        o = skipped(name, st);
      } else {
        switch (name) {
          case "svg":
            if (up == null) {
              box = viewBox(a);
              o.sink = items;
            } else {
              st.m = multiply(st.m, new float[] {1, 0, 0, 1, number(a, "x", 0, 0), number(a, "y", 1, 0)});
            }
            break;
          case "g":
            break;
          case "defs":
            o.sink = null;
            break;
          case "title":
            if (stack.size() == 1 && !titled) o.title = new StringBuilder();
            else o.skip = true;
            break;
          case "text":
            o.texts = new Texts(st.m);
            place(o.texts, st, a, true);
            break;
          case "tspan":
            if (up == null || up.texts == null) o.skip = true;
            else {
              o.texts = up.texts;
              place(o.texts, st, a, false);
            }
            break;
          case "linearGradient":
            o.gradient = new Gradient(fraction(a.get("x1"), 0), fraction(a.get("y1"), 0), fraction(a.get("x2"), 1), fraction(a.get("y2"), 0),
              "userSpaceOnUse".equals(a.get("gradientUnits")));
            o.id = a.get("id");
            break;
          case "stop":
            if (up != null && up.gradient != null && up.gradient.stops.size() < 32) {
              Ink ink = ink(a.containsKey("stop-color") ? a.get("stop-color") : "currentColor", null);
              float at = Math.max(0, Math.min(1, fraction(a.get("offset"), 0)));
              List<Stop> stops = up.gradient.stops;
              if (!stops.isEmpty()) at = Math.max(at, stops.get(stops.size() - 1).offset);
              stops.add(new Stop(at, ink == null ? Color.TEXT : ink.color, ink == null ? 0 : unit(a.get("stop-opacity"), 1)));
            }
            break;
          case "marker":
            if (up != null && up.marker == null) {
              Marker k = new Marker();
              k.refX = number(a, "refX", 0, 0);
              k.refY = number(a, "refY", 1, 0);
              k.width = number(a, "markerWidth", 0, 3);
              k.height = number(a, "markerHeight", 1, 3);
              k.box = a.containsKey("viewBox") ? viewBox(a) : null;
              String orient = a.get("orient") == null ? "" : a.get("orient").trim();
              k.auto = orient.startsWith("auto");
              k.reverse = orient.equals("auto-start-reverse");
              k.angle = k.auto ? 0 : parse(orient, 0);
              k.userSpace = "userSpaceOnUse".equals(a.get("markerUnits"));
              o.marker = k;
              o.sink = k.items;
              o.id = a.get("id");
              o.style.m = new float[] {1, 0, 0, 1, 0, 0};
              o.style.markerStart = o.style.markerEnd = null;
            } else {
              o.skip = true;
            }
            break;
          case "rect":
          case "circle":
          case "ellipse":
          case "line":
          case "polyline":
          case "polygon":
          case "path":
            if (o.sink != null) shape(name, a, st, o.sink);
            o.sink = null; // nothing is drawn inside a shape
            break;
          default:
            o.skip = true;
        }
      }
      if (selfClosed) {
        end(o);
      } else {
        push(o);
      }
    }

    private Open skipped (String name, Style st) {
      Open o = new Open(name, st);
      o.skip = true;
      return o;
    }

    private void push (Open o) {
      stack.add(o);
      if (stack.size() > MAX_DEPTH) failed = true;
    }

    /** True when the picture itself ended. */
    private boolean close (String name) {
      int at = stack.size() - 1;
      while (at >= 0 && !stack.get(at).name.equals(name)) at--;
      if (at < 0) return false; // closes nothing that is open
      while (stack.size() > at) end(stack.remove(stack.size() - 1));
      return stack.isEmpty() && name.equals("svg");
    }

    private void end (Open o) {
      if (o.title != null) {
        title = clean(o.title.toString(), MAX_TITLE);
        titled = true;
      } else if (o.name.equals("text") && o.texts != null && !o.skip) {
        if (o.sink == null) return;
        for (Line l : o.texts.lines) {
          Run last = l.runs.get(l.runs.size() - 1);
          last.text = trimEnd(last.text);
          if (!l.text().trim().isEmpty()) add(o.sink, l);
        }
      } else if (o.gradient != null && o.id != null && o.name.equals("linearGradient") && !o.gradient.stops.isEmpty()) {
        gradients.putIfAbsent(o.id, o.gradient);
      } else if (o.name.equals("marker") && o.marker != null && o.id != null && !o.skip) {
        markers.putIfAbsent(o.id, o.marker);
      }
    }

    private static String trimEnd (String t) {
      int e = t.length();
      while (e > 0 && t.charAt(e - 1) == ' ') e--;
      return t.substring(0, e);
    }

    private void add (List<Item> sink, Item item) {
      for (float v : item.m) if (!(Math.abs(v) <= 1e9f)) return; // not finite, or nowhere near the picture
      if (sink.size() >= MAX_ITEMS) failed = true;
      else sink.add(item);
    }

    // Text

    private void chars (String raw) {
      Open o = top();
      if (o == null || o.skip) return;
      if (o.title != null) {
        if (o.title.length() < 4 * MAX_TITLE) o.title.append(decode(raw));
        return;
      }
      if (o.texts == null) return;
      Texts t = o.texts;
      StringBuilder b = new StringBuilder();
      String d = decode(raw);
      String before = t.line == null ? "" : t.line.text();
      boolean space = before.isEmpty() || before.endsWith(" ");
      int room = MAX_LINE - before.length();
      for (int k = 0; k < d.length() && b.length() < room; k++) {
        char c = d.charAt(k);
        boolean ws = isSpace(c) || Character.isISOControl(c);
        if (ws && space) continue;
        b.append(ws ? ' ' : c);
        space = ws;
      }
      if (b.length() == 0) return;
      if (Character.isHighSurrogate(b.charAt(b.length() - 1))) b.setLength(b.length() - 1);
      Style st = o.style;
      Run r = new Run();
      r.text = b.toString();
      r.size = st.fontSize;
      r.bold = st.bold;
      r.italic = st.italic;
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
        Line l = new Line(t.m);
        l.x = xs.length > 0 ? xs[0] : 0;
        l.y = t.y + t.dy;
        t.line = l;
      }
    }

    private static String clean (String t, int max) {
      String c = t.replaceAll("[\\s\\p{Cntrl}]+", " ").trim();
      if (c.length() <= max) return c;
      int e = max - 1;
      if (Character.isHighSurrogate(c.charAt(e - 1))) e--;
      return c.substring(0, e).trim() + "…";
    }

    /** The five entities of XML and character numbers; a name defined by the text itself is dropped. */
    static String decode (String t) {
      if (t.indexOf('&') < 0) return t;
      StringBuilder b = new StringBuilder(t.length());
      for (int k = 0; k < t.length(); k++) {
        char c = t.charAt(k);
        int e = c == '&' ? t.indexOf(';', k) : -1;
        if (e < 0 || e - k > 12 || e == k + 1) {
          b.append(c);
          continue;
        }
        String name = t.substring(k + 1, e);
        if (!name.matches("#?[A-Za-z0-9]+")) {
          b.append(c);
          continue;
        }
        k = e;
        switch (name) {
          case "amp": b.append('&'); break;
          case "lt": b.append('<'); break;
          case "gt": b.append('>'); break;
          case "quot": b.append('"'); break;
          case "apos": b.append('\''); break;
          default:
            if (name.charAt(0) != '#') break;
            try {
              boolean hex = name.length() > 1 && (name.charAt(1) == 'x' || name.charAt(1) == 'X');
              int cp = hex ? Integer.parseInt(name.substring(2), 16) : Integer.parseInt(name.substring(1));
              if (cp >= 32 && Character.isValidCodePoint(cp) && !(cp >= 0xD800 && cp <= 0xDFFF)) b.appendCodePoint(cp);
            } catch (NumberFormatException ignored) { }
        }
      }
      return b.toString();
    }

    // Attributes

    private float[] viewBox (Map<String, String> a) {
      float[] v = numbers(a.get("viewBox"), 4);
      if (v.length == 4) return v[2] > 0 && v[3] > 0 ? v : new float[4];
      float w = parse(a.get("width"), 0), h = parse(a.get("height"), 0);
      boolean known = w > 0 && h > 0 && !a.get("width").contains("%") && !a.get("height").contains("%");
      return known ? new float[] {0, 0, w, h} : new float[4];
    }

    private Style style (Style up, Map<String, String> a) {
      Style s = up.copy();
      for (Map.Entry<String, String> e : a.entrySet()) {
        String v = e.getValue().trim();
        if (v.equals("inherit")) continue;
        switch (e.getKey()) {
          case "transform": s.m = multiply(up.m, transform(v)); break;
          case "fill": s.fill = ink(v, up.fill); break;
          case "stroke": s.stroke = ink(v, up.stroke); break;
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
          case "font-weight": s.bold = v.startsWith("bold") || parse(v, 400) >= 600; break;
          case "font-style": s.italic = v.equals("italic") || v.equals("oblique"); break;
          case "text-anchor": s.anchor = v.equals("middle") ? MIDDLE : v.equals("end") ? END : START; break;
          case "dominant-baseline":
            s.baseline = v.equals("middle") || v.equals("central") ? .35f : v.equals("hanging") || v.equals("text-before-edge") || v.equals("text-top") ? .75f
              : v.equals("text-after-edge") || v.equals("ideographic") || v.equals("text-bottom") ? -.22f : 0;
            break;
          case "marker-start": s.markerStart = reference(v); break;
          case "marker-end": s.markerEnd = reference(v); break;
          default: break;
        }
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
      float[] twice = new float[d.length * 2];
      System.arraycopy(d, 0, twice, 0, d.length);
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
    private Ink ink (String v, Ink up) {
      v = v.trim();
      if (v.equals("none") || v.equals("transparent")) return null;
      if (v.equals("inherit")) return up;
      if (v.startsWith("url(")) {
        Ink k = new Ink(Color.TEXT, reference(v));
        if (k.ref != null) inks.add(k);
        return k;
      }
      return new Ink(color(v), null);
    }

    /** A length as a part of 1: "50%" and ".5" are both a half. */
    private static float fraction (String v, float or) {
      if (v == null) return or;
      float f = parse(v, or);
      return v.trim().endsWith("%") ? f / 100f : f;
    }

    private static float unit (String v, float or) {
      return v == null ? or : Math.max(0, Math.min(1, fraction(v, or)));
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
      while (cut < t.length() && !isSpace(t.charAt(cut)) && t.charAt(cut) != ',') cut++;
      t = t.substring(0, cut);
      float f = parse(t, Float.NaN);
      if (Float.isNaN(f)) return new float[0];
      if (t.endsWith("%")) {
        float w = box == null ? 0 : box[2], h = box == null ? 0 : box[3];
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
      if (path.count < 2) return;
      segments += path.count;
      if (segments > MAX_SEGMENTS) {
        failed = true;
        return;
      }
      p.ops = java.util.Arrays.copyOf(path.ops, path.count);
      p.points = java.util.Arrays.copyOf(path.points, path.used);
      p.fill = name.equals("line") ? null : st.fill;
      p.stroke = st.strokeWidth > 0 ? st.stroke : null;
      p.fillAlpha = st.opacity * st.fillOpacity;
      p.strokeAlpha = st.opacity * st.strokeOpacity;
      p.strokeWidth = st.strokeWidth;
      p.cap = st.cap;
      p.join = st.join;
      p.markerStart = name.equals("rect") || name.equals("circle") || name.equals("ellipse") ? null : st.markerStart;
      p.markerEnd = name.equals("rect") || name.equals("circle") || name.equals("ellipse") ? null : st.markerEnd;
      if (st.dash != null && p.stroke != null) {
        float period = 0;
        for (float d : st.dash) period += d;
        double count = path.length() / period * st.dash.length;
        if (count <= MAX_DASHES && dashes + count <= MAX_ALL_DASHES) {
          dashes += (int) count;
          p.dash = st.dash;
        }
      }
      if (p.fill == null && p.stroke == null && p.markerStart == null && p.markerEnd == null) {
        if (p.rect == null) return; // an unpainted rect still frames its text
      }
      add(sink, p);
    }

    /** Arrow heads: each marker's shapes again at the end of each line that names it, right after that line. */
    private void addMarkers () {
      if (failed || markers.isEmpty()) return;
      List<Item> out = new ArrayList<>(items.size());
      for (Item item : items) {
        if (out.size() < MAX_ITEMS) out.add(item);
        if (!(item instanceof Shape)) continue;
        Shape s = (Shape) item;
        if (s.markerStart != null) mark(s, markers.get(s.markerStart), true, out);
        if (s.markerEnd != null) mark(s, markers.get(s.markerEnd), false, out);
      }
      items.clear();
      items.addAll(out);
    }

    private static void mark (Shape s, Marker k, boolean start, List<Item> out) {
      if (k == null || k.items.isEmpty() || out.size() + k.items.size() > MAX_ITEMS) return;
      float[] p = s.points;
      int n = p.length;
      float x = start ? p[0] : p[n - 2], y = start ? p[1] : p[n - 1], ox = x, oy = y;
      for (int i = start ? 2 : n - 4; i >= 0 && i + 1 < n && ox == x && oy == y; i += start ? 2 : -2) {
        ox = p[i];
        oy = p[i + 1];
      }
      double angle = k.angle;
      if (k.auto) {
        angle = Math.toDegrees(start ? Math.atan2(oy - y, ox - x) : Math.atan2(y - oy, x - ox));
        if (start && k.reverse) angle += 180;
      }
      float[] m = multiply(s.m, new float[] {1, 0, 0, 1, x, y});
      m = multiply(m, turn((float) angle));
      float scale = k.userSpace ? 1 : s.strokeWidth;
      if (k.box != null && k.box[2] > 0) scale *= Math.min(k.width / k.box[2], k.height / k.box[3]);
      if (!(scale > 0)) return;
      m = multiply(m, new float[] {scale, 0, 0, scale, 0, 0});
      m = multiply(m, new float[] {1, 0, 0, 1, -k.refX, -k.refY});
      for (float v : m) if (!(Math.abs(v) <= 1e9f)) return;
      for (Item item : k.items) out.add(item.moved(m));
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Numbers, colours, matrices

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
    return java.util.Arrays.copyOf(out, n);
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
      while (i < s.length() && (Reader.isSpace(s.charAt(i)) || s.charAt(i) == ',')) i++;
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

  private static final Map<String, Integer> NAMES = new HashMap<>();

  static {
    Object[] n = {"black", 0x000000, "white", 0xFFFFFF, "red", 0xFF0000, "green", 0x008000, "blue", 0x0000FF, "yellow", 0xFFFF00,
      "orange", 0xFFA500, "purple", 0x800080, "gray", 0x808080, "grey", 0x808080, "silver", 0xC0C0C0, "maroon", 0x800000,
      "navy", 0x000080, "teal", 0x008080, "olive", 0x808000, "lime", 0x00FF00, "aqua", 0x00FFFF, "cyan", 0x00FFFF,
      "fuchsia", 0xFF00FF, "magenta", 0xFF00FF, "pink", 0xFFC0CB, "brown", 0xA52A2A, "gold", 0xFFD700};
    for (int i = 0; i < n.length; i += 2) NAMES.put((String) n[i], (Integer) n[i + 1]);
  }

  /** A theme name, {@code #rgb}, {@code #rrggbb} or a basic name; anything else is the text colour. */
  static Color color (String v) {
    String c = v.trim();
    if (c.startsWith("var(") && c.endsWith(")")) {
      String name = c.substring(4, c.length() - 1).trim();
      int comma = name.indexOf(',');
      if (comma >= 0) name = name.substring(0, comma).trim();
      if (name.startsWith("--") && TOKENS.contains(name.substring(2))) return new Color(name.substring(2), 0);
      return Color.TEXT;
    }
    if (c.matches("#[0-9a-fA-F]{6}")) return new Color(null, Integer.parseInt(c.substring(1), 16));
    if (c.matches("#[0-9a-fA-F]{3}")) {
      int s = Integer.parseInt(c.substring(1), 16);
      return new Color(null, ((s >> 8) & 15) * 0x110000 + ((s >> 4) & 15) * 0x1100 + (s & 15) * 0x11);
    }
    Integer named = NAMES.get(c.toLowerCase(Locale.ROOT));
    return named != null ? new Color(null, named) : Color.TEXT;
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
      if (count == ops.length) ops = java.util.Arrays.copyOf(ops, count * 2);
      while (used + p.length > points.length) points = java.util.Arrays.copyOf(points, points.length * 2);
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

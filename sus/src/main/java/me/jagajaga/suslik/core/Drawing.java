/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A free drawing in an answer: a fenced block with the language {@code view} (or {@code svg}), made of boxes, text, icons
 * and {@link Svg}. There are no templates: the bot composes what suits the question, {@link DrawingLayout} keeps it
 * readable at any width, and the app draws the result natively.
 *
 * <p>It is untrusted text. Nothing of it runs and no address in it is followed except a link a person taps in a
 * {@code <text>}. Reading never throws; {@link Markup} sets the limits. Unknown elements are as if only their content was
 * there, unknown attributes as if absent.
 *
 * <p>Motion and taps inside a drawing will come later as more attributes and elements: an app that does not know them
 * shows the drawing at rest, because of the rule above.
 */
public final class Drawing {
  /** The widest a drawing gets, and the highest. */
  public static final float MAX_WIDTH = 700f, MAX_HEIGHT = 3000f;
  static final float TOP_GAP = 12f;
  static final int MAX_TITLE = 200, MAX_TEXT = 20000;

  enum Kind { COL, ROW, GRID, STACK, TEXT, ICON, SVG }

  enum Place { AUTO, START, CENTER, END, STRETCH, BETWEEN }

  /** A length: units, or a part of the room there is; absent when {@link #given} is false. */
  static final class Length {
    static final Length NONE = new Length(0, false, false);
    final float value;
    final boolean part, given;

    Length (float value, boolean part, boolean given) {
      this.value = value;
      this.part = part;
      this.given = given;
    }

    float of (float room) {
      return part ? value * room : value;
    }
  }

  static final class Node {
    final Kind kind;
    final List<Node> children = new ArrayList<>();
    Length w = Length.NONE, h = Length.NONE;
    /** Top, right, bottom, left. */
    float[] pad = new float[4];
    float grow, gap, radius, strokeWidth = 1, opacity = 1;
    /** The bot chose the corner itself. */
    boolean rounded;
    Svg.Color fill, stroke;
    Place align = Place.AUTO, justify = Place.AUTO;
    int cols = 1;
    /** More of it is still to come. */
    boolean unfinished;
    // A text or an icon.
    TdApi.FormattedText text;
    Svg.Color color = Svg.Color.TEXT;
    float size = 15;
    /** 0: as the Markdown says. */
    int weight;
    int lines;
    // An icon or a picture.
    Svg svg;
    /** An icon's name. */
    String icon;

    Node (Kind kind) {
      this.kind = kind;
    }

    boolean painted () {
      return fill != null || stroke != null;
    }
  }

  /** What the drawing shows, on one line; empty when the text does not say. */
  public final String title;
  /** A {@code COL} of everything; null when there is nothing to draw. */
  final Node root;
  private final String spoken;
  /** The names of its icons: a set of other icons stands in for them only when it has every one. */
  public final Set<String> icons;

  private Drawing (String title, Node root, String spoken, Set<String> icons) {
    this.icons = icons;
    this.title = title;
    this.root = root;
    this.spoken = spoken;
  }

  /** Whether there is anything to draw. */
  public boolean isEmpty () {
    return root == null;
  }

  /** For screen readers: the title, then every text in its order. */
  public String spoken () {
    return spoken;
  }

  /** A part of more lines than this stands on lines of its own, also beside others. */
  private static final int SHORT = 3;

  /**
   * Every text in it as it is read, for copying: what stands beside each other on one line ("5 · Tue · Call with Ann"), the
   * rest under each other. Empty when there is no text in it.
   */
  public String words () {
    List<String> out = new ArrayList<>();
    if (root != null) words(root, out);
    return String.join("\n", out);
  }

  private static void words (Node n, List<String> out) {
    if (n.text != null) {
      for (String s : n.text.text.split("\n")) if (!s.trim().isEmpty()) out.add(s.trim());
      return;
    }
    if (n.kind == Kind.SVG) {
      for (Svg.Item i : n.svg.items) if (i instanceof Svg.Line) {
        String s = ((Svg.Line) i).text().trim();
        if (!s.isEmpty()) out.add(s);
      }
      return;
    }
    final int beside = n.kind == Kind.ROW ? Math.max(1, n.children.size()) : n.kind == Kind.GRID ? n.cols : 1;
    for (int from = 0; from < n.children.size(); from += beside) {
      List<List<String>> parts = new ArrayList<>();
      boolean brief = true, single = true;
      int cards = 0;
      for (Node c : n.children.subList(from, Math.min(n.children.size(), from + beside))) {
        List<String> part = new ArrayList<>();
        words(c, part);
        brief &= part.size() <= SHORT;
        final boolean several = part.size() > 1 || part.size() == 1 && part.get(0).contains(" · ");
        single &= !several;
        if (several && c.painted()) cards++;
        if (!part.isEmpty()) parts.add(part);
      }
      // Cells and cards that say several things each are a line of their own; any other row is one thing.
      final boolean line = beside > 1 && brief && (n.kind == Kind.ROW ? cards < 2 : single);
      List<String> together = new ArrayList<>();
      for (List<String> part : parts) {
        if (line) together.addAll(part);
        else if (beside > 1 && (n.kind == Kind.GRID || cards > 1) && part.size() <= SHORT) out.add(String.join(" · ", part));
        else out.addAll(part);
      }
      if (!together.isEmpty()) out.add(String.join(" · ", together));
    }
  }

  /** Whether a fenced block with this info string is a drawing: {@code view}, or {@code svg} with a bare picture. */
  public static boolean isLanguage (String info) {
    String l = language(info);
    return l.equals("view") || l.equals("svg");
  }

  private static String language (String info) {
    String l = info.trim();
    for (int i = 0; i < l.length(); i++) if (Markup.isSpace(l.charAt(i)) || l.charAt(i) == '{') return l.substring(0, i).toLowerCase(java.util.Locale.ROOT);
    return l.toLowerCase(java.util.Locale.ROOT);
  }

  // ---------------------------------------------------------------------------------------------

  private static final int CACHED = 64;
  private static final Map<String, Drawing> cache = new LinkedHashMap<String, Drawing>(64, .75f, true) {
    @Override
    protected boolean removeEldestEntry (Map.Entry<String, Drawing> eldest) {
      return size() > CACHED;
    }
  };

  /** Lays a drawing out before anyone looks at it, on the thread that read it. */
  public interface Ahead {
    void read (Drawing drawing);
  }

  private static volatile Ahead ahead;

  public static void setAhead (Ahead ahead) {
    Drawing.ahead = ahead;
  }

  static void readAhead (Drawing drawing) {
    Ahead a = ahead;
    if (a != null && !drawing.isEmpty()) a.read(drawing);
  }

  /** {@link #read}, once for the same finished text: the same object again, so what was laid out for it is found again. */
  public static Drawing of (String source, boolean closed) {
    if (!closed) return read(source, false);
    synchronized (cache) {
      Drawing d = cache.get(source);
      if (d != null) return d;
    }
    Drawing d = read(source, true);
    synchronized (cache) {
      cache.put(source, d);
    }
    return d;
  }

  /**
   * Reads {@code source}; {@code closed} is false while the answer is still being written. Then it holds what is complete
   * and will stay where it is: a picture's shapes one by one in their box, a column's parts and the words of its last text
   * as they come, a grid's cells
   * too where its columns are sure to stay ({@link DrawingLayout}), but a row, a stack or anything centred only once it has
   * ended, because what is still to come moves it.
   */
  public static Drawing read (String source, boolean closed) {
    Markup.Tag tag = Markup.read(source == null ? "" : source);
    String title = title(tag);
    Reader r = new Reader(!closed);
    Node root = new Node(Kind.COL);
    root.gap = TOP_GAP;
    try {
      r.children(tag, root, true);
    } catch (RuntimeException e) {
      root.children.clear(); // nothing known throws; a drawing is never worth a crash
    }
    if (root.children.isEmpty() && closed && !title.isEmpty()) { // nothing of it can be shown but what it is about
      Node n = new Node(Kind.TEXT);
      n.text = new TdApi.FormattedText(title, new TdApi.TextEntity[0]);
      n.color = Svg.color("muted");
      root.children.add(n);
    }
    StringBuilder spoken = new StringBuilder(title);
    for (String t : r.texts) {
      if (spoken.length() > 0) spoken.append(spoken.charAt(spoken.length() - 1) == '.' ? " " : ". ");
      spoken.append(t);
    }
    return new Drawing(title, root.children.isEmpty() ? null : root, spoken.toString(), r.icons);
  }

  /** The first title of the drawing or of a picture in it. */
  private static String title (Markup.Tag t) {
    for (Object c : t.children) {
      if (!(c instanceof Markup.Tag)) continue;
      Markup.Tag k = (Markup.Tag) c;
      if (k.name.equals("title")) {
        if (!k.closed) continue;
        StringBuilder b = new StringBuilder();
        for (Object x : k.children) b.append(x instanceof String ? (String) x : ((Markup.Tag) x).text());
        String s = b.toString().replaceAll("[\\s\\p{Cntrl}]+", " ").trim();
        if (s.length() > MAX_TITLE) {
          int e = MAX_TITLE - 1;
          if (Character.isHighSurrogate(s.charAt(e - 1))) e--;
          s = s.substring(0, e).trim() + "…";
        }
        if (!s.isEmpty()) return s;
      } else if (!k.name.equals("text")) {
        String s = title(k);
        if (!s.isEmpty()) return s;
      }
    }
    return "";
  }

  private static final Set<String> KNOWN = new HashSet<>(Arrays.asList("col", "box", "row", "grid", "stack", "text", "icon", "svg"));

  private static final class Reader {
    /** The answer ends inside the drawing. */
    final boolean open;
    final List<String> texts = new ArrayList<>();
    final Set<String> icons = new HashSet<>();
    int letters;

    Reader (boolean open) {
      this.open = open;
    }

    /**
     * Adds what is in {@code t} to {@code into}. {@code still}: what is added later does not move what is here, so the
     * last child may be one that is still being written.
     */
    void children (Markup.Tag t, Node into, boolean still) {
      StringBuilder free = new StringBuilder();
      add(t, into, still, free);
      flush(free, into, !open || t.closed);
    }

    private void add (Markup.Tag t, Node into, boolean still, StringBuilder free) {
      for (Object c : t.children) {
        if (c instanceof String) {
          free.append((String) c);
          continue;
        }
        Markup.Tag k = (Markup.Tag) c;
        if (k.name.equals("title")) continue;
        if (k.name.equals("br")) {
          free.append('\n');
          continue;
        }
        if (!KNOWN.contains(k.name)) { // only what is in it counts
          add(k, into, still, free);
          continue;
        }
        flush(free, into, true);
        boolean unfinished = open && !k.closed;
        if (unfinished && !(still && (into.kind != Kind.GRID || steady(into)))) continue;
        Node n = node(k, unfinished);
        if (n != null) into.children.add(n);
      }
    }

    /** Whether what the cells hold stays at their top when the line they stand in gets higher. */
    private boolean steady (Node grid) {
      for (Node c : grid.children) {
        if (c.kind != Kind.COL && c.kind != Kind.TEXT || c.justify != Place.AUTO && c.justify != Place.START) return false;
        for (Node in : c.children) if (in.grow > 0) return false;
      }
      return true;
    }

    private void flush (StringBuilder free, Node into, boolean complete) {
      String s = free.toString();
      free.setLength(0);
      if (s.trim().isEmpty()) return;
      Node n = new Node(Kind.TEXT);
      if (text(n, s, !complete)) into.children.add(n);
    }

    private Node node (Markup.Tag t, boolean unfinished) {
      Node n;
      switch (t.name) {
        case "text": {
          n = new Node(Kind.TEXT);
          attributes(t, n);
          n.size = clamp(Svg.parse(t.get("size"), 15), 12, 44);
          n.weight = t.get("weight") == null ? 0 : Math.max(400, Svg.weight(t.get("weight"), 400));
          n.color = color(t.get("color"));
          n.lines = (int) clamp(Svg.parse(t.get("lines"), 0), 0, 1000);
          if (unfinished && n.align != Place.AUTO && n.align != Place.START && n.align != Place.STRETCH) return null;
          return text(n, t.text(), unfinished) ? n : null;
        }
        case "icon": {
          Svg icon = Lucide.icon(t.get("name"));
          if (icon == null) return null;
          n = new Node(Kind.ICON);
          attributes(t, n);
          n.size = clamp(Svg.parse(t.get("size"), 22), 8, 200);
          n.color = color(t.get("color"));
          n.svg = icon;
          n.icon = t.get("name").trim().toLowerCase(java.util.Locale.ROOT);
          icons.add(n.icon);
          return n;
        }
        case "svg": {
          n = new Node(Kind.SVG);
          attributes(t, n);
          // Its own fill and stroke are what its shapes start with, not a box's.
          n.fill = n.stroke = null;
          n.svg = Svg.read(t, unfinished);
          if (n.svg.width <= 0 || !unfinished && n.svg.items.isEmpty()) return null;
          for (Svg.Item i : n.svg.items) if (i instanceof Svg.Line) say(((Svg.Line) i).text());
          return n;
        }
        default:
          break;
      }
      n = new Node(t.name.equals("row") ? Kind.ROW : t.name.equals("grid") ? Kind.GRID : t.name.equals("stack") ? Kind.STACK : Kind.COL);
      attributes(t, n);
      n.cols = (int) clamp(Svg.parse(t.get("cols"), 2), 1, 12);
      boolean still = true;
      if (unfinished) {
        if (n.kind == Kind.ROW || n.kind == Kind.STACK) return null;
        if (n.justify != Place.AUTO && n.justify != Place.START) return null;
        // What is not at the start of its line moves as it grows.
        still = n.align != Place.CENTER && n.align != Place.END;
      }
      children(t, n, still);
      if (unfinished && n.children.isEmpty()) return null;
      n.unfinished = unfinished;
      // A box with nothing in it is a bar, a dot or a space.
      return !n.children.isEmpty() || n.w.given || n.h.given || n.painted() || n.grow > 0 ? n : null;
    }

    private void attributes (Markup.Tag t, Node n) {
      n.w = length(t.get("w"));
      n.h = length(t.get("h"));
      n.grow = clamp(Svg.parse(t.get("grow"), 0), 0, 100);
      n.gap = clamp(Svg.parse(t.get("gap"), 0), 0, 200);
      n.radius = clamp(Svg.parse(t.get("r"), 0), 0, 1000);
      n.rounded = !Float.isNaN(Svg.parse(t.get("r"), Float.NaN));
      n.opacity = Svg.unit(t.get("opacity"), 1);
      n.strokeWidth = clamp(Svg.parse(t.get("stroke-width"), 1), 0, 40);
      n.fill = t.get("fill") == null ? null : Svg.color(t.get("fill"));
      n.stroke = t.get("stroke") == null || n.strokeWidth == 0 ? null : Svg.color(t.get("stroke"));
      n.align = place(t.get("align"));
      n.justify = place(t.get("justify"));
      float[] p = Svg.numbers(t.get("pad"), 4);
      for (int i = 0; i < p.length; i++) p[i] = clamp(p[i], 0, 200);
      if (p.length == 1) n.pad = new float[] {p[0], p[0], p[0], p[0]};
      else if (p.length == 2 || p.length == 3) n.pad = new float[] {p[0], p[1], p.length == 3 ? p[2] : p[0], p[1]};
      else if (p.length == 4) n.pad = p;
    }

    private static Svg.Color color (String v) {
      Svg.Color c = v == null ? Svg.Color.TEXT : Svg.color(v);
      return c == null || c.token != null && c.token.equals("current") ? Svg.Color.TEXT : c;
    }

    private static Length length (String v) {
      float f = Svg.parse(v, Float.NaN);
      if (Float.isNaN(f) || f < 0) return Length.NONE;
      return v.endsWith("%") ? new Length(Math.min(1, f / 100f), true, true) : new Length(Math.min(f, MAX_HEIGHT), false, true);
    }

    private static Place place (String v) {
      if (v == null) return Place.AUTO;
      switch (v) {
        case "start": case "left": case "top": return Place.START;
        case "center": case "middle": return Place.CENTER;
        case "end": case "right": case "bottom": return Place.END;
        case "stretch": return Place.STRETCH;
        case "between": return Place.BETWEEN;
        default: return Place.AUTO;
      }
    }

    private void say (String t) {
      String s = t.replaceAll("\\s+", " ").trim();
      if (!s.isEmpty()) texts.add(s);
    }

    /** False when there is no text in it. */
    private boolean text (Node n, String source, boolean unfinished) {
      String s = unindent(source);
      if (unfinished) s = complete(s);
      if (s.length() > MAX_TEXT - letters) s = s.substring(0, Math.max(0, MAX_TEXT - letters));
      letters += s.length();
      if (s.trim().isEmpty()) return false;
      n.text = Markdown.parseText(s);
      if (n.text.text.trim().isEmpty()) return false;
      say(n.text.text);
      return true;
    }
  }

  static float clamp (float v, float min, float max) {
    return Math.max(min, Math.min(max, v));
  }

  /** Without the indentation the lines of a text have from where they stand in the source: in Markdown it means code. */
  static String unindent (String s) {
    String[] lines = s.split("\n", -1);
    int min = Integer.MAX_VALUE;
    for (int i = 1; i < lines.length; i++) {
      int k = 0;
      while (k < lines[i].length() && Markup.isSpace(lines[i].charAt(k))) k++;
      if (k < lines[i].length()) min = Math.min(min, k);
    }
    StringBuilder b = new StringBuilder(s.length());
    for (int i = 0; i < lines.length; i++) {
      String l = lines[i];
      int k = 0, most = i == 0 ? Integer.MAX_VALUE : min;
      while (k < l.length() && k < most && Markup.isSpace(l.charAt(k))) k++;
      if (i > 0) b.append('\n');
      b.append(l, k, l.length());
    }
    return b.toString().trim();
  }

  /** The whole words of a text that is still being written, with the style marks that are open closed. */
  static String complete (String s) {
    int e = s.length();
    // A number waits for the next word: with its unit it may go to the next line.
    do {
      while (e > 0 && !Markup.isSpace(s.charAt(e - 1))) e--;
      boolean lineEnds = false;
      while (e > 0 && Markup.isSpace(s.charAt(e - 1))) lineEnds |= s.charAt(--e) == '\n';
      if (lineEnds) break;
    } while (e > 0 && (s.charAt(e - 1) >= '0' && s.charAt(e - 1) <= '9' || "$€£¥₽№§~≈½¼¾".indexOf(s.charAt(e - 1)) >= 0));
    String t = s.substring(0, e);
    int link = t.lastIndexOf('[');
    if (link >= 0 && t.indexOf(')', link) < 0 && t.length() - link < 300) t = trimEnd(t.substring(0, link));
    int code = 0, bold = 0, italic = 0, lastItalic = -1;
    for (int i = 0; i < t.length(); i++) {
      char c = t.charAt(i);
      if (c == '`') code++;
      if (code % 2 != 0 || c != '*') continue;
      if (i + 1 < t.length() && t.charAt(i + 1) == '*') {
        bold++;
        i++;
      } else if (i + 1 < t.length() && !Markup.isSpace(t.charAt(i + 1)) || i > 0 && !Markup.isSpace(t.charAt(i - 1))) {
        italic++;
        lastItalic = i;
      }
    }
    if (code % 2 != 0) return t + '`';
    if (italic % 2 != 0) return (bold % 2 != 0 ? t + "**" : t).substring(0, lastItalic).trim();
    if (bold % 2 == 0) return t;
    return t.endsWith("**") ? t.substring(0, t.length() - 2).trim() : t + "**";
  }

  private static String trimEnd (String s) {
    int e = s.length();
    while (e > 0 && Markup.isSpace(s.charAt(e - 1))) e--;
    return s.substring(0, e);
  }
}

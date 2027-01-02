/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts Markdown (CommonMark + GFM, as LLMs and people write it) into TdApi text with entities
 * that Telegram X renders natively. Offsets are UTF-16 code units, which is what Java string
 * indices already are.
 *
 * <p>The parser follows the CommonMark block algorithm (containers, lazy continuation, tight and
 * loose lists) and the CommonMark delimiter-run algorithm for emphasis, so the produced entities
 * are always properly nested. Constructs Telegram has no native style for are rendered as:
 * <ul>
 *   <li>headings: bold; H1/H2 are followed by a blank line, H3..H6 by a single line break;</li>
 *   <li>thematic breaks: a line of {@link #RULE};</li>
 *   <li>lists: "• " (nested "◦ ", "▪ "), ordered "N. " counting from the start number, task items
 *       "☐ " / "☑ "; nested content is indented with non-breaking spaces;</li>
 *   <li>nested block quotes: Telegram cannot nest quotes, so the outer quote gets the entity and
 *       inner levels are marked with "│ ";</li>
 *   <li>tables: an aligned monospace block when the table fits {@link #monoColumns()} (the bubble's
 *       width in monospace characters, set by the app from its real layout); otherwise one block per
 *       row (the first cell as a bold title, then "Header: value" lines) and an "Open table" link to
 *       the whole table ({@link #viewLink}); cells are never wrapped inside a table, never truncated;
 *       the parsed data is available from {@link #tables(String)};</li>
 *   <li>code blocks: never soft-wrapped (that breaks their alignment); a line wider than
 *       {@link #monoColumns()} is cut with "…" and a "Full width" link opens the whole block;</li>
 *   <li>images: a link titled with the alt text;</li>
 *   <li>drawings (a fenced block of a {@link Drawing#isLanguage} language): the title in brackets.</li>
 * </ul>
 * The chat shows headings, rules, drawings and sources as what they are: {@link RichText} says where they stand.
 * Raw HTML is left as text, except {@code <br>} which becomes a line break.
 */
public final class Markdown {
  private Markdown () { }

  public static final int ALIGN_NONE = 0, ALIGN_LEFT = 1, ALIGN_CENTER = 2, ALIGN_RIGHT = 3;

  /** Visual separator for {@code ---}, {@code ***} and {@code ___}. */
  public static final String RULE = "——————————";

  /**
   * Monospace columns a rendered table aims to fit into (a phone-width bubble). Wider tables get
   * their widest columns word-wrapped, down to {@link #TABLE_MIN_COLUMN} per column.
   */
  public static final int TABLE_WIDTH = 36;
  public static final int TABLE_MIN_COLUMN = 6;

  /**
   * The bubble's text width in monospace characters, measured by the app (TGMessageText) at the
   * current chat font size; {@link #TABLE_WIDTH} until it reports one (2026-11-11: a 3-column table
   * wrapped into 5-line cells at a fixed 36 columns, "always поехавшие").
   */
  private static volatile int monoColumns = TABLE_WIDTH;

  public static int monoColumns () {
    return monoColumns;
  }

  /** Sets the width; true when it changed (held messages with tables or code then need rendering again). */
  public static boolean setMonoColumns (int columns) {
    int c = Math.max(16, Math.min(240, columns));
    if (c == monoColumns) return false;
    monoColumns = c;
    return true;
  }

  /** Text with something {@link #monoColumns()} decides how to show: a table or a code block. */
  public static boolean hasMonoBlocks (String source) {
    return source != null && (source.contains("```") || source.contains("~~~") || source.contains("|") || source.contains("\n    "));
  }

  /** The "Open table" / "Full width" link: suslik://view/table|code?d=base64url(UTF-8 text). */
  public static String viewLink (String kind, String text) {
    return "suslik://view/" + kind + "?d=" + java.util.Base64.getUrlEncoder().withoutPadding()
      .encodeToString(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  /** Decodes {@link #viewLink}'s payload; null when malformed. */
  public static String viewPayload (String d) {
    try {
      return new String(java.util.Base64.getUrlDecoder().decode(d), java.nio.charset.StandardCharsets.UTF_8);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  public static final String OPEN_TABLE = "⤢ Open table";
  public static final String FULL_WIDTH = "⤢ Full width";

  private static final String NBSP = "\u00A0";
  private static final String QUOTE_MARK = "│ ";

  /** A GFM pipe table; cells are plain text (inline markdown stripped). */
  public static final class Table {
    public final List<String> header;
    public final List<List<String>> rows;
    /** One of {@link #ALIGN_NONE}, {@link #ALIGN_LEFT}, {@link #ALIGN_CENTER}, {@link #ALIGN_RIGHT} per column. */
    public final List<Integer> alignments;

    public Table (List<String> header, List<List<String>> rows, List<Integer> alignments) {
      this.header = header;
      this.rows = rows;
      this.alignments = alignments;
    }
  }

  public static TdApi.FormattedText parse (String source) {
    return parse(source, false);
  }

  /**
   * {@code open}: the text is still being written. What its end will turn into is left out until it is there: the code of
   * a drawing, a fence that may start one, a link without its address.
   */
  public static TdApi.FormattedText parse (String source, boolean open) {
    return finish(render(source, true, open), null);
  }

  /** Text inside a {@link Drawing}: a fenced block in it is code, never a drawing in a drawing. */
  static TdApi.FormattedText parseText (String source) {
    return finish(render(source, false, false), null);
  }

  private static Frag render (String source) {
    return render(source, true, false);
  }

  private static Frag render (String source, boolean drawings, boolean open) {
    Parser parser = new Parser();
    Block doc = parser.parse(source == null ? "" : source);
    Renderer renderer = new Renderer(parser.refs, drawings);
    if (open) {
      Block last = doc;
      while (!last.children.isEmpty()) last = last.children.get(last.children.size() - 1);
      if (last.kind == K.PARA && !last.lines.isEmpty()) {
        String line = last.lines.get(last.lines.size() - 1);
        Matcher m = UNFINISHED.matcher(line);
        if (m.find()) last.lines.set(last.lines.size() - 1, line.substring(0, m.start()));
      }
      renderer.last = last;
    }
    return renderer.children(doc, false, 0);
  }

  /** The end of a line that is not what it will be: the start of a fence, or a link with no address yet. */
  private static final Pattern UNFINISHED = Pattern.compile("^`{1,2}$|!?\\[[^\\[\\]\n]{0,120}(?:\\](?:\\([^()\\s]*)?)?$");

  private static final Pattern FENCE_LINE = Pattern.compile("^ {0,3}(`{3,}|~{3,})[ \\t]*(.*)$");

  /**
   * {@code source} with each drawing as its title in brackets, or left out if it has none; everything else as it is
   * written. For where the Markdown itself is read: copy as Markdown, a Telegram copy, a quote.
   */
  public static String withoutDrawings (String source) {
    if (source == null || !source.contains("```") && !source.contains("~~~")) return source;
    StringBuilder out = new StringBuilder(source.length());
    StringBuilder body = null;
    String fence = null;
    boolean drawing = false;
    for (String line : source.split("\n", -1)) {
      Matcher m = FENCE_LINE.matcher(line);
      boolean mark = m.matches();
      if (fence == null && mark && !(m.group(1).charAt(0) == '`' && m.group(2).indexOf('`') >= 0)) {
        fence = m.group(1);
        drawing = Drawing.isLanguage(m.group(2));
        if (drawing) {
          body = new StringBuilder();
          continue;
        }
      } else if (fence != null && mark && m.group(2).trim().isEmpty() && m.group(1).startsWith(fence)) {
        fence = null;
        if (drawing) {
          out.append(place(Drawing.of(body.toString(), true))).append('\n');
          drawing = false;
          continue;
        }
      }
      (drawing ? body : out).append(line).append('\n');
    }
    if (drawing) out.append(place(Drawing.of(body.toString(), true))).append('\n');
    return out.substring(0, out.length() - 1).replaceAll("\n{3,}", "\n\n").trim();
  }

  private static String place (Drawing d) {
    return d.title.isEmpty() ? "" : "[" + d.title + "]";
  }

  /**
   * What copying [a, b) of the shown text of {@code source} gives: the text as written where the screen shows less
   * (2026-11-12): a code line cut with "…" copies whole, a table shown as stacked rows copies as its markdown table, the
   * "⤢ Full width" / "⤢ Open table" links copy as nothing. Falls back to the shown text when {@code shown} does not
   * start with what {@code source} renders to now (the width changed since).
   */
  public static String copyText (String source, String shown, int a, int b) {
    a = Math.max(0, Math.min(a, shown.length()));
    b = Math.max(a, Math.min(b, shown.length()));
    if (source == null) return shown.substring(a, b);
    List<CopyMark> marks = new ArrayList<>();
    TdApi.FormattedText t = finish(render(source), marks);
    // The shown text may go on past the source's (a card's title and text after a bot reply, CardText): copied as shown.
    if (!shown.startsWith(t.text)) return shown.substring(a, b);
    StringBuilder out = new StringBuilder();
    int pos = a;
    for (CopyMark m : marks) {
      if (m.end <= pos || m.start >= b) continue;
      if (m.start > pos) out.append(shown, pos, m.start);
      CopyAs c = m.as;
      if (c.whole) {
        out.append(c.source);
      } else {
        int from = Math.max(pos, m.start) - m.start;
        int to = b >= m.end - 1 ? c.source.length() : Math.min(c.source.length(), b - m.start); // through the "…": all of it
        if (to > from) out.append(c.source, from, to);
      }
      pos = Math.min(b, m.end);
    }
    if (pos < b) out.append(shown, pos, b);
    return out.toString();
  }

  /** A stretch of the shown text that copies as other text (see {@link #copyText}); never leaves this class. */
  static final class CopyAs extends TdApi.TextEntityType {
    final String source;
    /** Any part of it copies all of {@link #source}; otherwise the shown text is a cut start of it. */
    final boolean whole;

    CopyAs (String source, boolean whole) {
      this.source = source;
      this.whole = whole;
    }

    @Override
    public int getConstructor () {
      return 0;
    }
  }

  private static final class CopyMark {
    final int start, end;
    final CopyAs as;

    CopyMark (int start, int end, CopyAs as) {
      this.start = start;
      this.end = end;
      this.as = as;
    }
  }

  /** Every pipe table in {@code source}, in document order (including tables in quotes and lists). */
  public static List<Table> tables (String source) {
    Parser parser = new Parser();
    Block doc = parser.parse(source == null ? "" : source);
    List<Table> out = new ArrayList<>();
    collectTables(doc, parser.refs, out);
    return out;
  }

  private static void collectTables (Block b, Map<String, String[]> refs, List<Table> out) {
    if (b.kind == K.TABLE) {
      List<List<String>> rows = new ArrayList<>();
      for (List<String> r : b.rows) {
        rows.add(plainCells(r, refs));
      }
      out.add(new Table(plainCells(b.header, refs), rows, new ArrayList<>(b.aligns)));
    }
    for (Block c : b.children) {
      collectTables(c, refs, out);
    }
  }

  private static List<String> plainCells (List<String> cells, Map<String, String[]> refs) {
    List<String> out = new ArrayList<>(cells.size());
    for (String c : cells) {
      out.add(plain(c, refs));
    }
    return Collections.unmodifiableList(out);
  }

  /** Inline markdown of {@code s} reduced to its visible text, on one line. */
  static String plain (String s, Map<String, String[]> refs) {
    Frag f = new Inline(s, refs).run();
    return f.sb.toString().replace('\n', ' ').trim();
  }

  // ---------------------------------------------------------------------------------------------
  // Output fragments

  static final class Frag {
    final StringBuilder sb = new StringBuilder();
    final List<TdApi.TextEntity> ents = new ArrayList<>();

    int length () {
      return sb.length();
    }

    void add (int start, TdApi.TextEntityType type) {
      if (sb.length() > start) {
        ents.add(new TdApi.TextEntity(start, sb.length() - start, type));
      }
    }

    void append (Frag other) {
      int shift = sb.length();
      sb.append(other.sb);
      for (TdApi.TextEntity e : other.ents) {
        ents.add(new TdApi.TextEntity(e.offset + shift, e.length, e.type));
      }
    }

    /** Inserts {@code s} at {@code pos}: entities starting at or after it move, entities spanning it grow. */
    void insert (int pos, String s) {
      int n = s.length();
      sb.insert(pos, s);
      for (TdApi.TextEntity e : ents) {
        if (e.offset >= pos) {
          e.offset += n;
        } else if (e.offset + e.length > pos) {
          e.length += n;
        }
      }
    }

    /** Deletes [from, to), shrinking or dropping the entities it touches. */
    void delete (int from, int to) {
      int n = to - from;
      if (n <= 0) return;
      sb.delete(from, to);
      List<TdApi.TextEntity> kept = new ArrayList<>(ents.size());
      for (TdApi.TextEntity e : ents) {
        int s = map(e.offset, from, to);
        int end = map(e.offset + e.length, from, to);
        if (end > s) {
          e.offset = s;
          e.length = end - s;
          kept.add(e);
        }
      }
      ents.clear();
      ents.addAll(kept);
    }

    private static int map (int p, int from, int to) {
      if (p <= from) return p;
      if (p >= to) return p - (to - from);
      return from;
    }

    boolean inPre (int pos) {
      for (TdApi.TextEntity e : ents) {
        if (isCode(e.type) && e.offset <= pos && pos < e.offset + e.length) return true;
      }
      return false;
    }

    /** Whether a block entity (pre or quote) starts at {@code pos}. */
    boolean blockStartsAt (int pos) {
      for (TdApi.TextEntity e : ents) {
        if (e.offset == pos && isBlock(e.type)) return true;
      }
      return false;
    }

    /** Whether {@code pos} lies in a block entity (pre or quote), including its first character. */
    boolean inBlock (int pos) {
      for (TdApi.TextEntity e : ents) {
        if (isBlock(e.type) && e.offset <= pos && pos < e.offset + e.length) return true;
      }
      return false;
    }

    /**
     * Prefixes every non-empty line after the first with {@code rest}; lines inside code blocks and quotes, and
     * lines where a code block or quote begins are left alone (their box is the indentation).
     */
    void indentContinuation (String rest) {
      for (int p = sb.length() - 1; p > 0; p--) {
        if (sb.charAt(p - 1) == '\n' && sb.charAt(p) != '\n' && !inBlock(p)) {
          insert(p, rest);
        }
      }
    }
  }

  private static boolean isBlock (TdApi.TextEntityType t) {
    return isPre(t) || isQuote(t) || t instanceof RichText.As && ((RichText.As) t).kind == RichText.Kind.DRAWING;
  }

  static boolean isPre (TdApi.TextEntityType t) {
    return t instanceof TdApi.TextEntityTypePre || t instanceof TdApi.TextEntityTypePreCode;
  }

  static boolean isCode (TdApi.TextEntityType t) {
    return isPre(t) || t instanceof TdApi.TextEntityTypeCode;
  }

  static boolean isQuote (TdApi.TextEntityType t) {
    return t instanceof TdApi.TextEntityTypeBlockQuote || t instanceof TdApi.TextEntityTypeExpandableBlockQuote;
  }

  private static TdApi.FormattedText finish (Frag f, List<CopyMark> marks) {
    // Collapse 3+ consecutive line breaks (outside code) into one blank line.
    for (int i = f.sb.length() - 1; i >= 0; i--) {
      if (f.sb.charAt(i) != '\n') continue;
      int j = i;
      while (j > 0 && f.sb.charAt(j - 1) == '\n') j--;
      if (i - j + 1 >= 3) {
        boolean code = false;
        for (int k = j; k <= i && !code; k++) code = f.inPre(k);
        if (!code) f.delete(j + 2, i + 1);
      }
      i = j;
    }
    // Trim the whole text (entities are clipped).
    int end = f.sb.length();
    while (end > 0 && isTrim(f.sb.charAt(end - 1)) && !f.inPre(end - 1)) end--;
    f.delete(end, f.sb.length());
    int lead = 0;
    while (lead < f.sb.length() && isTrim(f.sb.charAt(lead)) && !f.inPre(lead)) lead++;
    f.delete(0, lead);
    List<RichText.Mark> rich = RichText.take(f);
    String text = f.sb.toString();
    List<TdApi.TextEntity> out = new ArrayList<>(f.ents.size());
    for (TdApi.TextEntity e : f.ents) {
      if (e.type instanceof CopyAs) {
        if (marks != null) marks.add(new CopyMark(e.offset, e.offset + e.length, (CopyAs) e.type));
      } else {
        out.add(e);
      }
    }
    if (marks != null) marks.sort((x, y) -> Integer.compare(x.start, y.start));
    addDetectedLinks(text, out);
    out.sort((a, b) -> a.offset != b.offset ? Integer.compare(a.offset, b.offset)
      : a.length != b.length ? Integer.compare(b.length, a.length) : Integer.compare(rank(a.type), rank(b.type)));
    for (TdApi.TextEntity e : out) if (isSource(text, e, out)) rich.add(new RichText.Mark(RichText.Kind.PILL, e.offset, e.offset + e.length, 0, null));
    if (rich.isEmpty()) return new TdApi.FormattedText(text, out.toArray(new TdApi.TextEntity[0]));
    rich.sort((a, b) -> Integer.compare(a.start, b.start));
    for (RichText.Mark m : rich) if (m.drawing != null) Drawing.readAhead(m.drawing);
    return new RichText(text, out.toArray(new TdApi.TextEntity[0]), rich);
  }

  /** The longest text of a link that is a source. */
  static final int MAX_SOURCE = 40;

  /**
   * Whether a link names where the sentence before it comes from: a web link after a sentence's end, maybe after other
   * such links, with nothing of the next sentence in it. "See the docs." is such an end, "see [the docs]" is not, and
   * neither is "Done. [The docs] say more".
   */
  private static boolean isSource (String text, TdApi.TextEntity e, List<TdApi.TextEntity> all) {
    if (!isWebLink(e) || e.length > MAX_SOURCE || text.substring(e.offset, e.offset + e.length).indexOf('\n') >= 0) return false;
    int a = e.offset, b = e.offset + e.length;
    for (boolean again = true; again; ) { // over the links side by side
      again = false;
      int p = a, q = b;
      while (p > 0 && text.charAt(p - 1) == ' ') p--;
      while (q < text.length() && text.charAt(q) == ' ') q++;
      for (TdApi.TextEntity o : all) {
        if (!isWebLink(o)) continue;
        if (p < a && o.offset + o.length == p) {
          a = o.offset;
          again = true;
        } else if (q > b && o.offset == q) {
          b = o.offset + o.length;
          again = true;
        }
      }
    }
    int p = a;
    while (p > 0 && text.charAt(p - 1) == ' ') p--;
    if (p == a) return false; // right after the last letter, or at the start of a line
    while (p > 0 && "»”\")’".indexOf(text.charAt(p - 1)) >= 0) p--;
    if (p == 0 || ".!?…".indexOf(text.charAt(p - 1)) < 0) return false;
    if (text.charAt(p - 1) == '.' && p > 1 && Character.isDigit(text.charAt(p - 2)) && (p < 3 || text.charAt(p - 3) == '\n' || Character.isDigit(text.charAt(p - 3)) && (p < 4 || text.charAt(p - 4) == '\n'))) return false; // "1. [a link]" of a list
    int q = b;
    while (q < text.length() && text.charAt(q) == ' ') q++;
    if (q == text.length() || text.charAt(q) == '\n') return true;
    return q > b && !Character.isLowerCase(text.codePointAt(q)) && Character.isLetterOrDigit(text.codePointAt(q));
  }

  private static boolean isWebLink (TdApi.TextEntity e) {
    return e.type instanceof TdApi.TextEntityTypeTextUrl && ((TdApi.TextEntityTypeTextUrl) e.type).url.regionMatches(true, 0, "https://", 0, 8);
  }

  /** Nesting order for entities covering the same span: blocks outside, links, then styles, code innermost. */
  private static int rank (TdApi.TextEntityType t) {
    if (isQuote(t)) return 0;
    if (isPre(t)) return 1;
    if (t instanceof TdApi.TextEntityTypeTextUrl || t instanceof TdApi.TextEntityTypeUrl || t instanceof TdApi.TextEntityTypeEmailAddress) return 2;
    if (t instanceof TdApi.TextEntityTypeBold) return 3;
    if (t instanceof TdApi.TextEntityTypeItalic) return 4;
    if (t instanceof TdApi.TextEntityTypeStrikethrough) return 5;
    if (t instanceof TdApi.TextEntityTypeCode) return 7;
    return 6;
  }

  private static boolean isTrim (char c) {
    return c == '\n' || c == ' ';
  }

  /** E-mail addresses and links the inline parser did not already mark, where they nest cleanly. */
  private static void addDetectedLinks (String text, List<TdApi.TextEntity> entities) {
    for (TdApi.TextEntity link : SyncFunctions.findEntities(text)) {
      int ls = link.offset, le = link.offset + link.length;
      boolean ok = true;
      for (TdApi.TextEntity e : entities) {
        int es = e.offset, ee = e.offset + e.length;
        if (le <= es || ee <= ls) continue; // disjoint
        boolean contains = es <= ls && le <= ee;
        boolean linkLike = isCode(e.type) || e.type instanceof TdApi.TextEntityTypeTextUrl
          || e.type instanceof TdApi.TextEntityTypeUrl || e.type instanceof TdApi.TextEntityTypeEmailAddress;
        if (!contains || linkLike) {
          ok = false;
          break;
        }
      }
      if (ok) entities.add(link);
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Block structure

  enum K { DOC, QUOTE, LIST, ITEM, PARA, HEADING, FENCED, INDENTED, HR, TABLE }

  static final class Block {
    final K kind;
    Block parent;
    final List<Block> children = new ArrayList<>();
    boolean open = true;
    boolean lastLineBlank;
    final List<String> lines = new ArrayList<>();
    // heading
    int level;
    // code
    String info = "";
    boolean fenceClosed;
    char fenceChar;
    int fenceLen;
    int fenceIndent;
    // lists
    boolean ordered;
    char marker;
    int start;
    int contentIndent;
    boolean loose;
    int startLine;
    // table
    List<String> header;
    List<Integer> aligns;
    final List<List<String>> rows = new ArrayList<>();

    Block (K kind) {
      this.kind = kind;
    }

    boolean isLeaf () {
      return kind == K.PARA || kind == K.HEADING || kind == K.FENCED || kind == K.INDENTED || kind == K.HR || kind == K.TABLE;
    }

    Block lastOpenChild () {
      if (children.isEmpty()) return null;
      Block last = children.get(children.size() - 1);
      return last.open ? last : null;
    }
  }

  private static final Pattern ATX = Pattern.compile("^(#{1,6})(?:[ \\t]+(.*?))?(?:[ \\t]+#+)?[ \\t]*$");
  private static final Pattern ATX_EMPTY_CLOSE = Pattern.compile("^#+$");
  private static final Pattern SETEXT = Pattern.compile("^(=+|-+)[ \\t]*$");
  private static final Pattern FENCE = Pattern.compile("^(`{3,}|~{3,})(.*)$");
  private static final Pattern ORDERED = Pattern.compile("^(\\d{1,9})([.)])(?=[ \\t]|$)");
  private static final Pattern REF_DEF = Pattern.compile("^\\[((?:[^\\]\\\\]|\\\\.){1,999})\\]:[ \\t]*<?([^\\s>]+)>?(?:[ \\t]+(?:\"([^\"]*)\"|'([^']*)'|\\(([^)]*)\\)))?[ \\t]*$");
  /** Deeper container nesting (quotes, lists) is kept as text, so hostile input cannot overflow the stack. */
  private static final int MAX_DEPTH = 32;
  private static final Pattern DELIM_CELL = Pattern.compile("^:?-+:?$");

  static final class Parser {
    final Block doc = new Block(K.DOC);
    final Map<String, String[]> refs = new HashMap<>();
    int lineNo;

    Block parse (String source) {
      String[] lines = source.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
      for (String line : lines) {
        addLine(expandTabs(line));
        lineNo++;
      }
      close(doc);
      return doc;
    }

    private static String expandTabs (String line) {
      if (line.indexOf('\t') < 0) return line;
      StringBuilder b = new StringBuilder(line.length() + 8);
      for (int i = 0; i < line.length(); i++) {
        char c = line.charAt(i);
        if (c == '\t') {
          do b.append(' '); while (b.length() % 4 != 0);
        } else {
          b.append(c);
        }
      }
      return b.toString();
    }

    private static int indentAt (String line, int pos) {
      int i = pos;
      while (i < line.length() && line.charAt(i) == ' ') i++;
      return i - pos;
    }

    private void addLine (String line) {
      int pos = 0;
      Block container = doc;
      boolean allMatched = true;
      while (true) {
        Block last = container.lastOpenChild();
        if (last == null) break;
        int ind = indentAt(line, pos);
        int nb = pos + ind;
        boolean blank = nb >= line.length();
        boolean matched;
        switch (last.kind) {
          case QUOTE:
            matched = !blank && ind <= 3 && line.charAt(nb) == '>';
            if (matched) {
              pos = nb + 1;
              if (pos < line.length() && line.charAt(pos) == ' ') pos++;
            }
            break;
          case LIST:
            matched = true;
            break;
          case ITEM:
            if (blank) {
              matched = !last.children.isEmpty();
            } else if (ind >= last.contentIndent) {
              matched = true;
              pos += last.contentIndent;
            } else {
              matched = false;
            }
            break;
          case FENCED:
            matched = true;
            break;
          case INDENTED:
            if (ind >= 4) {
              matched = true;
              pos += 4;
            } else {
              matched = blank;
            }
            break;
          case PARA:
            matched = !blank;
            break;
          case TABLE:
            matched = !blank && line.indexOf('|', pos) >= 0;
            break;
          default:
            matched = false;
        }
        if (!matched) {
          allMatched = false;
          break;
        }
        container = last;
        if (last.isLeaf()) break;
      }

      Block oldTip = tip();
      boolean lazyCandidate = !allMatched && oldTip.kind == K.PARA;

      if (container.kind == K.FENCED) {
        int ind = indentAt(line, pos);
        int nb = pos + ind;
        if (ind <= 3 && isClosingFence(line.substring(nb), container)) {
          container.fenceClosed = true;
          close(container);
        } else {
          int strip = Math.min(container.fenceIndent, ind);
          container.lines.add(line.substring(pos + strip));
        }
        markBlank(container, false);
        return;
      }
      if (container.kind == K.INDENTED) {
        container.lines.add(pos <= line.length() ? line.substring(Math.min(pos, line.length())) : "");
        markBlank(container, indentAt(line, pos) + pos >= line.length());
        return;
      }

      boolean opened = false;
      while (true) {
        int ind = indentAt(line, pos);
        int nb = pos + ind;
        if (nb >= line.length() || depth(container) >= MAX_DEPTH) break;
        boolean paraContext = container.kind == K.PARA || lazyCandidate && !opened;
        if (ind >= 4) {
          if (paraContext || container.kind == K.TABLE || insideList(container)) break;
          Block code = add(container, K.INDENTED);
          code.lines.add(line.substring(pos + 4));
          markBlank(code, false);
          return;
        }
        String rest = line.substring(nb);
        char c = rest.charAt(0);
        if (c == '>') {
          container = add(container, K.QUOTE);
          pos = nb + 1;
          if (pos < line.length() && line.charAt(pos) == ' ') pos++;
          opened = true;
          continue;
        }
        Matcher m;
        if (c == '#' && (m = ATX.matcher(rest)).matches()) {
          Block h = add(container, K.HEADING);
          h.level = m.group(1).length();
          String text = m.group(2) == null ? "" : m.group(2);
          if (ATX_EMPTY_CLOSE.matcher(text).matches()) text = "";
          h.lines.add(text);
          h.open = false;
          markBlank(h, false);
          return;
        }
        if ((c == '`' || c == '~') && (m = FENCE.matcher(rest)).matches()) {
          String info = m.group(2).trim();
          if (!(c == '`' && info.indexOf('`') >= 0)) {
            Block f = add(container, K.FENCED);
            f.fenceChar = c;
            f.fenceLen = m.group(1).length();
            f.fenceIndent = ind;
            f.info = unescape(info);
            markBlank(f, false);
            return;
          }
        }
        if (container.kind == K.PARA && (c == '=' || c == '-') && SETEXT.matcher(rest).matches()) {
          Block para = container;
          extractRefs(para);
          if (!para.lines.isEmpty()) {
            Block h = new Block(K.HEADING);
            h.level = c == '=' ? 1 : 2;
            h.lines.add(String.join("\n", para.lines));
            h.open = false;
            Block parent = para.parent;
            h.parent = parent;
            parent.children.set(parent.children.indexOf(para), h);
            markBlank(h, false);
            return;
          }
          para.parent.children.remove(para);
          container = para.parent;
        }
        if (container.kind == K.PARA && rest.indexOf('-') >= 0 && !container.lines.isEmpty()) {
          String headerLine = container.lines.get(container.lines.size() - 1);
          List<String> header = splitRow(headerLine);
          List<Integer> aligns = delimiterRow(rest, header.size());
          if (aligns != null && (headerLine.indexOf('|') >= 0 || rest.indexOf('|') >= 0)) {
            Block para = container;
            Block parent = para.parent;
            para.lines.remove(para.lines.size() - 1);
            if (para.lines.isEmpty()) {
              parent.children.remove(para);
            } else {
              close(para);
            }
            Block t = add(parent, K.TABLE);
            t.header = header;
            t.aligns = aligns;
            markBlank(t, false);
            return;
          }
        }
        if ((c == '*' || c == '-' || c == '_') && isRule(rest, c)) {
          Block hr = add(container, K.HR);
          hr.open = false;
          markBlank(hr, false);
          return;
        }
        // List items.
        boolean ordered = false;
        int markerLen = 0;
        int number = 0;
        char delim = 0;
        if ((c == '-' || c == '*' || c == '+') && (rest.length() == 1 || rest.charAt(1) == ' ')) {
          markerLen = 1;
          delim = c;
        } else if (c >= '0' && c <= '9' && (m = ORDERED.matcher(rest)).find()) {
          ordered = true;
          markerLen = m.end();
          number = Integer.parseInt(m.group(1));
          delim = m.group(2).charAt(0);
        }
        if (markerLen > 0) {
          String after = rest.substring(markerLen);
          boolean emptyItem = after.trim().isEmpty();
          if (container.kind == K.PARA && (emptyItem || (ordered && number != 1))) break;
          int spaces = indentAt(after, 0);
          if (emptyItem || spaces > 4) spaces = 1;
          int contentIndent = ind + markerLen + spaces;
          Block parent = container;
          if (parent.kind == K.PARA || parent.kind == K.TABLE) {
            close(parent);
            parent = parent.parent;
          }
          closeChildren(parent, true);
          Block list = parent.kind == K.LIST ? parent : parent.lastOpenChild();
          if (parent.kind == K.LIST && !(list.ordered == ordered && list.marker == delim)) {
            close(list);
            parent = list.parent;
            list = null;
          }
          if (list == null || list.kind != K.LIST || list.ordered != ordered || list.marker != delim) {
            list = add(parent, K.LIST);
            list.ordered = ordered;
            list.marker = delim;
            list.start = number;
          }
          Block item = add(list, K.ITEM);
          item.contentIndent = contentIndent;
          item.startLine = lineNo;
          pos = emptyItem ? line.length() : pos + contentIndent;
          container = item;
          opened = true;
          continue;
        }
        break;
      }

      int ind = indentAt(line, pos);
      boolean blank = pos + ind >= line.length();
      String rest = pos >= line.length() ? "" : line.substring(pos);
      if (!opened && lazyCandidate && !blank) {
        oldTip.lines.add(rest.trim().isEmpty() ? "" : stripLeading(rest));
        return;
      }
      if (container.kind == K.PARA) {
        container.lines.add(stripLeading(rest));
        markBlank(container, false);
      } else if (container.kind == K.TABLE) {
        container.rows.add(fit(splitRow(rest), container.header.size()));
        markBlank(container, false);
      } else if (blank) {
        closeChildren(container, false);
        markBlank(container, true);
        if (!container.children.isEmpty()) container.children.get(container.children.size() - 1).lastLineBlank = true;
      } else {
        Block para = add(container, K.PARA);
        para.lines.add(stripLeading(rest));
        markBlank(para, false);
      }
    }

    private void markBlank (Block b, boolean blank) {
      boolean value = blank && !(b.kind == K.QUOTE || b.kind == K.FENCED
        || (b.kind == K.ITEM && b.children.isEmpty() && b.startLine == lineNo));
      for (Block x = b; x != null; x = x.parent) {
        x.lastLineBlank = value;
      }
    }

    /** Three or more of the same {@code -*_}, optionally separated by spaces, and nothing else. */
    private static boolean isRule (String s, char c) {
      int count = 0;
      for (int k = 0; k < s.length(); k++) {
        char x = s.charAt(k);
        if (x == c) count++;
        else if (x != ' ' && x != '\t') return false;
      }
      return count >= 3;
    }

    private static int depth (Block b) {
      int d = 0;
      for (Block x = b; x != null; x = x.parent) d++;
      return d;
    }

    private static boolean insideList (Block b) {
      for (Block x = b; x != null; x = x.parent) {
        if (x.kind == K.ITEM) return true;
      }
      return false;
    }

    private static boolean isClosingFence (String s, Block f) {
      int n = 0;
      while (n < s.length() && s.charAt(n) == f.fenceChar) n++;
      return n >= f.fenceLen && s.substring(n).trim().isEmpty();
    }

    private Block tip () {
      Block b = doc;
      Block next;
      while ((next = b.lastOpenChild()) != null) b = next;
      return b;
    }

    /** Appends a new block to {@code container} (or the nearest ancestor that can hold it). */
    private Block add (Block container, K kind) {
      while (container.isLeaf() || (container.kind == K.LIST) != (kind == K.ITEM)) {
        close(container);
        container = container.parent;
      }
      closeChildren(container, false);
      Block b = new Block(kind);
      b.parent = container;
      b.startLine = lineNo;
      container.children.add(b);
      return b;
    }

    private void closeChildren (Block b, boolean keepList) {
      Block last = b.lastOpenChild();
      if (last != null && !(keepList && last.kind == K.LIST)) close(last);
    }

    private void close (Block b) {
      if (!b.open) return;
      Block last = b.lastOpenChild();
      if (last != null) close(last);
      b.open = false;
      switch (b.kind) {
        case PARA:
          extractRefs(b);
          if (b.lines.isEmpty() && b.parent != null) b.parent.children.remove(b);
          break;
        case INDENTED:
          while (!b.lines.isEmpty() && b.lines.get(b.lines.size() - 1).trim().isEmpty()) {
            b.lines.remove(b.lines.size() - 1);
          }
          break;
        case LIST:
          b.loose = isLoose(b);
          break;
        default:
          break;
      }
    }

    private static boolean endsWithBlank (Block b) {
      while (b != null) {
        if (b.lastLineBlank) return true;
        if (b.kind != K.LIST && b.kind != K.ITEM) return false;
        b = b.children.isEmpty() ? null : b.children.get(b.children.size() - 1);
      }
      return false;
    }

    private static boolean isLoose (Block list) {
      for (int i = 0; i < list.children.size(); i++) {
        Block item = list.children.get(i);
        boolean lastItem = i == list.children.size() - 1;
        if (!lastItem && endsWithBlank(item)) return true;
        for (int j = 0; j < item.children.size(); j++) {
          boolean lastChild = j == item.children.size() - 1;
          if ((!lastItem || !lastChild) && endsWithBlank(item.children.get(j))) return true;
        }
      }
      return false;
    }

    /** Link reference definitions at the start of a paragraph. */
    private void extractRefs (Block para) {
      while (!para.lines.isEmpty()) {
        Matcher m = REF_DEF.matcher(para.lines.get(0).trim());
        if (!m.matches()) break;
        String label = normalizeLabel(m.group(1));
        if (!refs.containsKey(label)) {
          String title = m.group(3) != null ? m.group(3) : m.group(4) != null ? m.group(4) : m.group(5);
          refs.put(label, new String[] {unescape(m.group(2)), title});
        }
        para.lines.remove(0);
      }
    }

    private static String stripLeading (String s) {
      int i = 0;
      while (i < s.length() && s.charAt(i) == ' ') i++;
      return s.substring(i);
    }
  }

  static String normalizeLabel (String label) {
    return label.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
  }

  static String unescape (String s) {
    if (s.indexOf('\\') < 0) return s;
    StringBuilder b = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '\\' && i + 1 < s.length() && isAsciiPunct(s.charAt(i + 1))) {
        b.append(s.charAt(++i));
      } else {
        b.append(c);
      }
    }
    return b.toString();
  }

  // ---------------------------------------------------------------------------------------------
  // Tables

  /** Cells of a pipe-table row: outer pipes dropped, split on unescaped {@code |}, {@code \|} kept as {@code |}. */
  static List<String> splitRow (String line) {
    String s = line.trim();
    List<String> cells = new ArrayList<>();
    StringBuilder cur = new StringBuilder();
    int start = s.startsWith("|") ? 1 : 0;
    int end = s.length();
    if (end > start && s.charAt(end - 1) == '|' && (end < 2 || s.charAt(end - 2) != '\\')) end--;
    for (int i = start; i < end; i++) {
      char c = s.charAt(i);
      if (c == '\\' && i + 1 < end && s.charAt(i + 1) == '|') {
        cur.append('|');
        i++;
      } else if (c == '|') {
        cells.add(cur.toString().trim());
        cur.setLength(0);
      } else {
        cur.append(c);
      }
    }
    cells.add(cur.toString().trim());
    return cells;
  }

  private static List<Integer> delimiterRow (String line, int columns) {
    List<String> cells = splitRow(line);
    if (cells.size() != columns) return null;
    List<Integer> aligns = new ArrayList<>(columns);
    for (String c : cells) {
      if (!DELIM_CELL.matcher(c).matches()) return null;
      boolean left = c.startsWith(":"), right = c.endsWith(":");
      aligns.add(left && right ? ALIGN_CENTER : right ? ALIGN_RIGHT : left ? ALIGN_LEFT : ALIGN_NONE);
    }
    return aligns;
  }

  private static List<String> fit (List<String> cells, int columns) {
    List<String> out = new ArrayList<>(cells.subList(0, Math.min(columns, cells.size())));
    while (out.size() < columns) out.add("");
    return out;
  }

  /**
   * How the app measures a line in monospace cells: its drawn width in pixels (box drawing from a fallback font,
   * emoji drawn as images) over the width of "0", rounded up. Without it {@link #width(String)} guesses from code
   * points, and on the phone a 41-column ASCII diagram with "▶" in it still wrapped (2026-11-12).
   */
  public interface MonoMeasure {
    int columns (String line);
  }

  private static volatile MonoMeasure monoMeasure;

  public static void setMonoMeasure (MonoMeasure measure) {
    monoMeasure = measure;
  }

  /** Display width in monospace cells: as the app measures it, else wide CJK/emoji count 2, combining marks and joiners 0. */
  public static int width (String s) {
    MonoMeasure m = monoMeasure;
    if (m != null && !s.isEmpty()) return m.columns(s);
    int w = 0;
    for (int i = 0; i < s.length(); ) {
      int cp = s.codePointAt(i);
      i += Character.charCount(cp);
      w += width(cp);
    }
    return w;
  }

  private static int width (int cp) {
    int type = Character.getType(cp);
    if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.FORMAT
      || (cp >= 0xFE00 && cp <= 0xFE0F)) {
      return 0;
    }
    if ((cp >= 0x1100 && cp <= 0x115F) || (cp >= 0x2E80 && cp <= 0xA4CF) || (cp >= 0xAC00 && cp <= 0xD7A3)
      || (cp >= 0xF900 && cp <= 0xFAFF) || (cp >= 0xFE30 && cp <= 0xFE4F) || (cp >= 0xFF00 && cp <= 0xFF60)
      || (cp >= 0xFFE0 && cp <= 0xFFE6) || (cp >= 0x1F300 && cp <= 0x1FAFF) || (cp >= 0x20000 && cp <= 0x3FFFD)) {
      return 2;
    }
    return 1;
  }

  /** The start of {@code s} no wider than {@code w} display columns. */
  static String clip (String s, int w) {
    MonoMeasure m = monoMeasure;
    if (m != null) {
      // The longest start (whole code points) the app measures as no wider than w.
      int lo = 0, hi = s.codePointCount(0, s.length());
      while (lo < hi) {
        int mid = (lo + hi + 1) >>> 1;
        if (m.columns(s.substring(0, s.offsetByCodePoints(0, mid))) <= w) lo = mid; else hi = mid - 1;
      }
      return s.substring(0, s.offsetByCodePoints(0, lo));
    }
    int used = 0;
    int i = 0;
    while (i < s.length()) {
      int cp = s.codePointAt(i);
      int cw = width(cp);
      if (used + cw > w) break;
      used += cw;
      i += Character.charCount(cp);
    }
    return s.substring(0, i);
  }

  /** Appends a line with a link to {@code url}. */
  static void link (Frag f, String label, String url) {
    f.sb.append('\n');
    int start = f.length();
    f.sb.append(label);
    f.ents.add(new TdApi.TextEntity(start, label.length(), new TdApi.TextEntityTypeTextUrl(url)));
  }

  /** Word-wraps {@code s} into lines no wider than {@code w}, splitting over-long words. */
  static List<String> wrap (String s, int w) {
    List<String> lines = new ArrayList<>();
    StringBuilder cur = new StringBuilder();
    int curW = 0;
    for (String word : s.split(" +")) {
      if (word.isEmpty()) continue;
      int ww = width(word);
      if (curW > 0 && curW + 1 + ww <= w) {
        cur.append(' ').append(word);
        curW += 1 + ww;
        continue;
      }
      if (curW > 0) {
        lines.add(cur.toString());
        cur.setLength(0);
        curW = 0;
      }
      for (int i = 0; i < word.length(); ) {
        int cp = word.codePointAt(i);
        int cw = width(cp);
        if (curW + cw > w && curW > 0) {
          lines.add(cur.toString());
          cur.setLength(0);
          curW = 0;
        }
        cur.appendCodePoint(cp);
        curW += cw;
        i += Character.charCount(cp);
      }
    }
    if (curW > 0 || lines.isEmpty()) lines.add(cur.toString());
    return lines;
  }

  private static String pad (String s, int w, int align) {
    int gap = Math.max(0, w - width(s));
    StringBuilder b = new StringBuilder();
    int left = align == ALIGN_RIGHT ? gap : align == ALIGN_CENTER ? gap / 2 : 0;
    for (int i = 0; i < left; i++) b.append(' ');
    b.append(s);
    for (int i = 0; i < gap - left; i++) b.append(' ');
    return b.toString();
  }

  /** A table's width with no cell wrapped: the widest cell of each column, two spaces between columns. */
  static int naturalWidth (List<String> header, List<List<String>> rows) {
    int cols = header.size();
    int total = 2 * (cols - 1);
    for (int c = 0; c < cols; c++) {
      int w = Math.max(1, width(header.get(c)));
      for (List<String> r : rows) w = Math.max(w, width(r.get(c)));
      total += w;
    }
    return total;
  }

  /** The table as aligned columns (two spaces apart), a rule under the header; nothing wrapped. */
  public static String renderAligned (List<String> header, List<List<String>> rows, List<Integer> aligns) {
    int cols = header.size();
    int[] widths = new int[cols];
    for (int c = 0; c < cols; c++) {
      widths[c] = Math.max(1, width(header.get(c)));
      for (List<String> r : rows) widths[c] = Math.max(widths[c], width(r.get(c)));
    }
    StringBuilder out = new StringBuilder();
    List<List<String>> all = new ArrayList<>();
    all.add(header);
    all.addAll(rows);
    for (int r = 0; r < all.size(); r++) {
      if (r == 1) {
        out.append('\n');
        for (int c = 0; c < cols; c++) {
          if (c > 0) out.append("  ");
          for (int k = 0; k < widths[c]; k++) out.append('─');
        }
      }
      if (out.length() > 0) out.append('\n');
      StringBuilder line = new StringBuilder();
      for (int c = 0; c < cols; c++) {
        if (c > 0) line.append("  ");
        line.append(pad(all.get(r).get(c), widths[c], r == 0 ? ALIGN_LEFT : aligns.get(c)));
      }
      int e = line.length();
      while (e > 0 && line.charAt(e - 1) == ' ') e--;
      out.append(line, 0, e);
    }
    return out.toString();
  }

  /** The GFM source of a table (what "Open table" shows and Copy keeps). */
  static String tableMarkdown (List<String> header, List<List<String>> rows, List<Integer> aligns) {
    StringBuilder b = new StringBuilder("| ").append(String.join(" | ", header)).append(" |\n|");
    for (int a : aligns) b.append(a == ALIGN_RIGHT ? " ---: |" : a == ALIGN_CENTER ? " :---: |" : " --- |");
    for (List<String> r : rows) b.append("\n| ").append(String.join(" | ", r)).append(" |");
    return b.toString();
  }

  static String renderTable (List<String> header, List<List<String>> rows, List<Integer> aligns) {
    int cols = header.size();
    int[] widths = new int[cols];
    List<List<String>> all = new ArrayList<>();
    all.add(header);
    all.addAll(rows);
    for (List<String> r : all) {
      for (int c = 0; c < cols; c++) widths[c] = Math.max(widths[c], Math.max(1, width(r.get(c))));
    }
    int sep = 3 * (cols - 1);
    while (true) {
      int total = sep;
      int widest = 0;
      for (int c = 0; c < cols; c++) {
        total += widths[c];
        if (widths[c] > widths[widest]) widest = c;
      }
      if (total <= TABLE_WIDTH || widths[widest] <= TABLE_MIN_COLUMN) break;
      widths[widest]--;
    }
    List<List<List<String>>> wrapped = new ArrayList<>();
    boolean multiLine = false;
    for (List<String> r : all) {
      List<List<String>> cells = new ArrayList<>();
      for (int c = 0; c < cols; c++) {
        List<String> w = wrap(r.get(c), widths[c]);
        multiLine |= w.size() > 1;
        cells.add(w);
      }
      wrapped.add(cells);
    }
    StringBuilder rule = new StringBuilder();
    for (int c = 0; c < cols; c++) {
      if (c > 0) rule.append("─┼─");
      for (int k = 0; k < widths[c]; k++) rule.append('─');
    }
    StringBuilder out = new StringBuilder();
    for (int r = 0; r < wrapped.size(); r++) {
      if (r == 1 || (r > 1 && multiLine)) out.append('\n').append(rule);
      List<List<String>> cells = wrapped.get(r);
      int height = 0;
      for (List<String> cell : cells) height = Math.max(height, cell.size());
      for (int l = 0; l < height; l++) {
        if (out.length() > 0) out.append('\n');
        StringBuilder line = new StringBuilder();
        for (int c = 0; c < cols; c++) {
          if (c > 0) line.append(" │ ");
          List<String> cell = cells.get(c);
          line.append(pad(l < cell.size() ? cell.get(l) : "", widths[c], aligns.get(c)));
        }
        int e = line.length();
        while (e > 0 && line.charAt(e - 1) == ' ') e--;
        out.append(line, 0, e);
      }
    }
    return out.toString();
  }

  // ---------------------------------------------------------------------------------------------
  // Rendering blocks

  private static final Pattern TASK = Pattern.compile("^\\[([ xX])\\](?:[ ]+|$)");

  static final class Renderer {
    final Map<String, String[]> refs;
    final boolean drawings;
    /** The block a text that is still being written ends in; null for a whole one. */
    Block last;
    int listDepth;

    Renderer (Map<String, String[]> refs, boolean drawings) {
      this.refs = refs;
      this.drawings = drawings;
    }

    private Frag drawing (Block b) {
      Frag f = new Frag();
      boolean open = b == last && !b.fenceClosed;
      List<String> lines = b.lines;
      // The fence that will end it is not a part of it either.
      if (open && !lines.isEmpty() && lines.get(lines.size() - 1).trim().matches("`{1,2}|~{1,2}")) lines = lines.subList(0, lines.size() - 1);
      Drawing d = Drawing.of(String.join("\n", lines), !open);
      if (d.isEmpty()) return f;
      f.sb.append(d.title.isEmpty() ? RichText.PLACE : place(d));
      f.add(0, new RichText.As(RichText.Kind.DRAWING, 0, d));
      return f;
    }

    Frag children (Block parent, boolean tight, int quoteDepth) {
      Frag out = new Frag();
      Block prev = null;
      for (Block c : parent.children) {
        Frag f = block(c, tight, quoteDepth);
        if (f.length() == 0) continue;
        if (prev != null) {
          // Telegram X draws code blocks and tables as plain monospace text (no box), so they get
          // a blank line around them like paragraphs, or they run into their neighbours.
          boolean quoteBox = (prev.kind == K.QUOTE || c.kind == K.QUOTE) && quoteDepth == 0; // quotes do get a box
          boolean single = tight || quoteBox || (prev.kind == K.HEADING && prev.level >= 3)
            || (prev.kind == K.LIST && c.kind == K.LIST && !prev.loose && !Parser.endsWithBlank(prev));
          out.sb.append(single ? "\n" : "\n\n");
        }
        out.append(f);
        prev = c;
      }
      return out;
    }

    private static boolean boxed (Block b, int quoteDepth) {
      return b.kind == K.FENCED || b.kind == K.INDENTED || b.kind == K.TABLE || (b.kind == K.QUOTE && quoteDepth == 0);
    }

    Frag block (Block b, boolean tight, int quoteDepth) {
      switch (b.kind) {
        case PARA:
          return inline(String.join("\n", b.lines).trim());
        case HEADING: {
          Frag f = inline(b.lines.get(0).trim());
          f.add(0, new TdApi.TextEntityTypeBold());
          if (b.level <= 3) f.add(0, new RichText.As(RichText.Kind.HEADING, b.level, null));
          return f;
        }
        case FENCED:
        case INDENTED: {
          if (b.kind == K.FENCED && drawings) {
            if (Drawing.isLanguage(b.info)) return drawing(b);
            String start = b.info.trim().toLowerCase(Locale.ROOT);
            if (b == last && !b.fenceClosed && b.lines.isEmpty() && ("view".startsWith(start) || "svg".startsWith(start))) return new Frag();
          }
          Frag f = new Frag();
          String body = String.join("\n", b.lines);
          String lang = b.info.isEmpty() ? "" : b.info.split("\\s+")[0];
          // Never soft-wrapped: a line wider than the bubble is cut with "…" and the whole block
          // opens full width (diagrams, aligned output and tables in code stay aligned).
          int cols = monoColumns();
          boolean cut = false;
          StringBuilder shown = new StringBuilder();
          String[] lines = body.split("\n", -1);
          List<TdApi.TextEntity> cutLines = new ArrayList<>();
          for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (i > 0) shown.append('\n');
            if (width(line) > cols) {
              int start = shown.length();
              shown.append(clip(line, cols - 1)).append('…');
              cutLines.add(new TdApi.TextEntity(start, shown.length() - start, new CopyAs(line, false))); // copies whole
              cut = true;
            } else {
              shown.append(line);
            }
          }
          f.sb.append(shown.length() == 0 ? " " : shown);
          f.add(0, lang.isEmpty() ? new TdApi.TextEntityTypePre() : new TdApi.TextEntityTypePreCode(lang));
          f.ents.addAll(cutLines);
          if (cut) {
            int at = f.length();
            link(f, FULL_WIDTH, viewLink("code", body));
            f.ents.add(new TdApi.TextEntity(at, f.length() - at, new CopyAs("", true))); // the link line copies as nothing
          }
          return f;
        }
        case HR: {
          Frag f = new Frag();
          f.sb.append(RULE);
          f.add(0, new RichText.As(RichText.Kind.RULE, 0, null));
          return f;
        }
        case TABLE: {
          List<String> header = new ArrayList<>();
          for (String c : b.header) header.add(plain(c, refs));
          List<List<String>> rows = new ArrayList<>();
          for (List<String> r : b.rows) {
            List<String> row = new ArrayList<>();
            for (String c : r) row.add(plain(c, refs));
            rows.add(row);
          }
          Frag f = new Frag();
          if (naturalWidth(header, rows) <= monoColumns()) {
            f.sb.append(renderAligned(header, rows, b.aligns));
            f.add(0, new TdApi.TextEntityTypePre());
            return f;
          }
          // Too wide for the bubble: one block per row, then the whole table on demand.
          for (List<String> r : rows) {
            if (f.length() > 0) f.sb.append("\n\n");
            int start = f.length();
            f.sb.append(r.get(0).isEmpty() ? "—" : r.get(0));
            f.ents.add(new TdApi.TextEntity(start, f.length() - start, new TdApi.TextEntityTypeBold()));
            for (int c = 1; c < header.size(); c++) {
              if (r.get(c).isEmpty()) continue;
              f.sb.append('\n');
              int h = f.length();
              f.sb.append(header.get(c).isEmpty() ? "·" : header.get(c)).append(": ");
              f.ents.add(new TdApi.TextEntity(h, f.length() - h, new TdApi.TextEntityTypeItalic()));
              f.sb.append(r.get(c));
            }
          }
          String markdown = tableMarkdown(header, rows, b.aligns);
          link(f, OPEN_TABLE, viewLink("table", markdown));
          f.ents.add(new TdApi.TextEntity(0, f.length(), new CopyAs(markdown, true))); // copies as the table it is
          return f;
        }
        case QUOTE: {
          Frag f = children(b, false, quoteDepth + 1);
          if (quoteDepth == 0) {
            f.add(0, new TdApi.TextEntityTypeBlockQuote());
          } else if (f.length() > 0) {
            for (int p = f.length() - 1; p >= 0; p--) {
              if ((p == 0 || f.sb.charAt(p - 1) == '\n') && !f.inPre(p)) {
                f.insert(p, QUOTE_MARK);
              }
            }
          }
          return f;
        }
        case LIST:
          return list(b, quoteDepth);
        default:
          return new Frag();
      }
    }

    private Frag list (Block list, int quoteDepth) {
      Frag out = new Frag();
      listDepth++;
      int number = list.start;
      for (Block item : list.children) {
        String box = null;
        if (!item.children.isEmpty() && item.children.get(0).kind == K.PARA) {
          Block para = item.children.get(0);
          Matcher m = TASK.matcher(para.lines.get(0));
          if (m.find()) {
            box = m.group(1).equals(" ") ? "☐ " : "☑ ";
            para.lines.set(0, para.lines.get(0).substring(m.end()));
          }
        }
        String marker;
        String indent;
        if (list.ordered) {
          marker = number + String.valueOf(list.marker) + " " + (box != null ? box : "");
          indent = NBSP + NBSP + NBSP;
          number++;
        } else {
          marker = box != null ? box : bullet(listDepth);
          indent = NBSP + NBSP;
        }
        Frag f = children(item, !list.loose, quoteDepth);
        f.indentContinuation(indent);
        Frag line = new Frag();
        if (f.length() == 0) {
          line.sb.append(marker.trim());
        } else if (f.blockStartsAt(0)) {
          line.sb.append(marker.trim()).append('\n');
          line.append(f);
        } else {
          line.sb.append(marker);
          line.append(f);
        }
        if (out.length() > 0) out.sb.append(list.loose ? "\n\n" : "\n");
        out.append(line);
      }
      listDepth--;
      return out;
    }

    private static String bullet (int depth) {
      switch ((depth - 1) % 3) {
        case 0: return "• ";
        case 1: return "◦ ";
        default: return "▪ ";
      }
    }

    Frag inline (String s) {
      return new Inline(s, refs).run();
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Inline parsing (CommonMark delimiter-run algorithm)

  static final class Node {
    String text;
    final TdApi.TextEntityType type;
    final List<Node> kids;

    Node (String text, TdApi.TextEntityType type) {
      this.text = text;
      this.type = type;
      this.kids = null;
    }

    Node (TdApi.TextEntityType type, List<Node> kids) {
      this.text = null;
      this.type = type;
      this.kids = kids;
    }
  }

  static final class Delim {
    final Node node;
    final char ch;
    final int origLen;
    int len;
    final boolean canOpen, canClose;

    Delim (Node node, char ch, int len, boolean canOpen, boolean canClose) {
      this.node = node;
      this.ch = ch;
      this.origLen = len;
      this.len = len;
      this.canOpen = canOpen;
      this.canClose = canClose;
    }
  }

  static final class Bracket {
    final Node node;
    final int delimBottom;
    final boolean image;
    final int textStart;
    boolean active = true;

    Bracket (Node node, int delimBottom, boolean image, int textStart) {
      this.node = node;
      this.delimBottom = delimBottom;
      this.image = image;
      this.textStart = textStart;
    }
  }

  private static final Pattern AUTOLINK = Pattern.compile("^<([A-Za-z][A-Za-z0-9+.\\-]{1,31}:[^<>\\x00-\\x20]*)>");
  private static final Pattern AUTOMAIL = Pattern.compile("^<([A-Za-z0-9.!#$%&'*+/=?^_`{|}~\\-]+@[A-Za-z0-9](?:[A-Za-z0-9\\-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9\\-]{0,61}[A-Za-z0-9])?)+)>");
  private static final Pattern BR = Pattern.compile("^<br\\s*/?>", Pattern.CASE_INSENSITIVE);
  private static final Pattern ENTITY = Pattern.compile("^&(?:#([0-9]{1,7})|#[xX]([0-9a-fA-F]{1,6})|([A-Za-z][A-Za-z0-9]{1,31}));");
  private static final Map<String, String> NAMED = new HashMap<>();

  static {
    String[] pairs = {"amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", "\u00A0",
      "mdash", "—", "ndash", "–", "hellip", "…", "laquo", "«", "raquo", "»", "copy", "©", "reg", "®",
      "trade", "™", "times", "×", "minus", "−", "larr", "←", "rarr", "→", "uarr", "↑", "darr", "↓",
      "deg", "°", "plusmn", "±", "middot", "·", "bull", "•", "euro", "€", "shy", "\u00AD", "ensp", "\u2002",
      "emsp", "\u2003", "thinsp", "\u2009", "le", "≤", "ge", "≥", "ne", "≠"};
    for (int i = 0; i < pairs.length; i += 2) NAMED.put(pairs[i], pairs[i + 1]);
  }

  static final class Inline {
    final String s;
    final Map<String, String[]> refs;
    final List<Node> nodes = new ArrayList<>();
    final List<Delim> delims = new ArrayList<>();
    final List<Bracket> brackets = new ArrayList<>();
    final StringBuilder buf = new StringBuilder();
    int i;

    Inline (String s, Map<String, String[]> refs) {
      this.s = s;
      this.refs = refs;
    }

    Frag run () {
      int n = s.length();
      while (i < n) {
        char c = s.charAt(i);
        switch (c) {
          case '\\':
            if (i + 1 < n && s.charAt(i + 1) == '\n') {
              lineBreak();
              i += 2;
            } else if (i + 1 < n && isAsciiPunct(s.charAt(i + 1))) {
              buf.append(s.charAt(i + 1));
              i += 2;
            } else {
              buf.append(c);
              i++;
            }
            break;
          case '`':
            codeSpan();
            break;
          case '*':
          case '_':
          case '~':
            delimiterRun(c);
            break;
          case '!':
            if (i + 1 < n && s.charAt(i + 1) == '[') {
              Node node = text("![");
              brackets.add(new Bracket(node, delims.size(), true, i + 2));
              i += 2;
            } else {
              buf.append(c);
              i++;
            }
            break;
          case '[': {
            Node node = text("[");
            brackets.add(new Bracket(node, delims.size(), false, i + 1));
            i++;
            break;
          }
          case ']':
            closeBracket();
            break;
          case '<':
            angle();
            break;
          case '&':
            entity();
            break;
          case '\n':
            lineBreak();
            i++;
            break;
          default:
            if (!(isUrlStart(c) && bareUrl())) {
              buf.append(c);
              i++;
            }
        }
      }
      flush();
      processEmphasis(0);
      Frag f = new Frag();
      flatten(nodes, f, false);
      return f;
    }

    private void flush () {
      if (buf.length() > 0) {
        nodes.add(new Node(buf.toString(), null));
        buf.setLength(0);
      }
    }

    private Node text (String t) {
      flush();
      Node node = new Node(t, null);
      nodes.add(node);
      return node;
    }

    private void leaf (String t, TdApi.TextEntityType type) {
      flush();
      nodes.add(new Node(t, type));
    }

    private void lineBreak () {
      int e = buf.length();
      while (e > 0 && buf.charAt(e - 1) == ' ') e--;
      buf.setLength(e);
      buf.append('\n');
      // Leading spaces of the next line are not content.
      int j = s.charAt(i) == '\\' ? i + 2 : i + 1;
      int k = j;
      while (k < s.length() && s.charAt(k) == ' ') k++;
      if (k > j) {
        // Skip them by advancing past; caller adds its own increment from i.
        i += k - j;
      }
    }

    private void codeSpan () {
      int n = s.length();
      int k = 0;
      while (i + k < n && s.charAt(i + k) == '`') k++;
      int j = i + k;
      while (j < n) {
        int open = s.indexOf('`', j);
        if (open < 0) break;
        int m = 0;
        while (open + m < n && s.charAt(open + m) == '`') m++;
        if (m == k) {
          String content = s.substring(i + k, open).replace('\n', ' ');
          if (content.length() >= 2 && content.charAt(0) == ' ' && content.charAt(content.length() - 1) == ' '
            && !content.trim().isEmpty()) {
            content = content.substring(1, content.length() - 1);
          }
          leaf(content, new TdApi.TextEntityTypeCode());
          i = open + m;
          return;
        }
        j = open + m;
      }
      buf.append(s, i, i + k);
      i += k;
    }

    private void delimiterRun (char c) {
      int n = s.length();
      int k = 0;
      while (i + k < n && s.charAt(i + k) == c) k++;
      int before = i == 0 ? '\n' : s.codePointBefore(i);
      int after = i + k >= n ? '\n' : s.codePointAt(i + k);
      boolean wsAfter = isWhitespace(after), wsBefore = isWhitespace(before);
      boolean pAfter = isPunct(after), pBefore = isPunct(before);
      boolean left = !wsAfter && (!pAfter || wsBefore || pBefore);
      boolean right = !wsBefore && (!pBefore || wsAfter || pAfter);
      if (c == '*' && pBefore && !wsAfter && !pAfter) {
        // Deviation from CommonMark: "**Note:**text" closes, as everyone writing it means.
        right = true;
      }
      boolean canOpen, canClose;
      if (c == '_') {
        canOpen = left && (!right || pBefore);
        canClose = right && (!left || pAfter);
      } else {
        canOpen = left;
        canClose = right;
      }
      // Arithmetic like 2*3*4 is not emphasis; nor is a run of tildes other than ~~.
      boolean literal = (c == '~' && k != 2) || (c == '*' && Character.isDigit(before) && Character.isDigit(after));
      Node node = text(s.substring(i, i + k));
      if (!literal && (canOpen || canClose)) {
        delims.add(new Delim(node, c, k, canOpen, canClose));
      }
      i += k;
    }

    private void closeBracket () {
      if (brackets.isEmpty()) {
        buf.append(']');
        i++;
        return;
      }
      Bracket op = brackets.get(brackets.size() - 1);
      if (!op.active) {
        brackets.remove(brackets.size() - 1);
        buf.append(']');
        i++;
        return;
      }
      String url = null;
      int end = -1;
      int after = i + 1;
      if (after < s.length() && s.charAt(after) == '(') {
        int[] endOut = new int[1];
        url = inlineDestination(after + 1, endOut);
        if (url != null) end = endOut[0];
      }
      if (url == null) {
        String label = null;
        int labelEnd = -1;
        if (after < s.length() && s.charAt(after) == '[') {
          int close = s.indexOf(']', after + 1);
          if (close > after) {
            String l = s.substring(after + 1, close);
            if (l.indexOf('[') < 0) {
              label = l.trim().isEmpty() ? s.substring(op.textStart, i) : l;
              labelEnd = close + 1;
            }
          }
        }
        if (label == null) {
          label = s.substring(op.textStart, i);
          labelEnd = after;
        }
        String[] def = refs.get(normalizeLabel(label));
        if (def != null) {
          url = def[0];
          end = labelEnd;
        }
      }
      brackets.remove(brackets.size() - 1);
      if (url == null) {
        buf.append(']');
        i++;
        return;
      }
      flush();
      processEmphasis(op.delimBottom);
      int idx = indexOf(op.node);
      List<Node> inner = new ArrayList<>(nodes.subList(idx + 1, nodes.size()));
      nodes.subList(idx, nodes.size()).clear();
      if (plainLength(inner) == 0) {
        inner.clear();
        inner.add(new Node(url, null));
      }
      if (url.isEmpty()) {
        nodes.addAll(inner);
      } else {
        nodes.add(new Node(new TdApi.TextEntityTypeTextUrl(url), inner));
      }
      if (!op.image) {
        for (Bracket b : brackets) {
          if (!b.image) b.active = false;
        }
      }
      i = end;
    }

    private int plainLength (List<Node> list) {
      int n = 0;
      for (Node node : list) {
        n += node.kids != null ? plainLength(node.kids) : node.text.trim().length();
      }
      return n;
    }

    /** Parses {@code dest "title")} starting just after {@code (}; returns the destination or null. */
    private String inlineDestination (int p, int[] endOut) {
      int n = s.length();
      p = skipSpace(p);
      String dest;
      if (p < n && s.charAt(p) == '<') {
        int close = p + 1;
        while (close < n && s.charAt(close) != '>' && s.charAt(close) != '\n' && s.charAt(close) != '<') {
          if (s.charAt(close) == '\\') close++;
          close++;
        }
        if (close >= n || s.charAt(close) != '>') return null;
        dest = s.substring(p + 1, close);
        p = close + 1;
      } else {
        int depth = 0;
        int q = p;
        while (q < n) {
          char c = s.charAt(q);
          if (c == '\\' && q + 1 < n && isAsciiPunct(s.charAt(q + 1))) {
            q += 2;
            continue;
          }
          if (c == '(') depth++;
          else if (c == ')') {
            if (depth == 0) break;
            depth--;
          } else if (c <= ' ') break;
          q++;
        }
        if (depth != 0) return null;
        dest = s.substring(p, q);
        p = q;
      }
      int beforeTitle = p;
      p = skipSpace(p);
      if (p < n && p > beforeTitle && (s.charAt(p) == '"' || s.charAt(p) == '\'' || s.charAt(p) == '(')) {
        char open = s.charAt(p);
        char close = open == '(' ? ')' : open;
        int q = p + 1;
        while (q < n && s.charAt(q) != close) {
          if (s.charAt(q) == '\\') q++;
          q++;
        }
        if (q >= n) return null;
        p = skipSpace(q + 1);
      }
      if (p >= n || s.charAt(p) != ')') return null;
      endOut[0] = p + 1;
      return unescape(dest);
    }

    private int skipSpace (int p) {
      boolean newline = false;
      while (p < s.length()) {
        char c = s.charAt(p);
        if (c == ' ') p++;
        else if (c == '\n' && !newline) {
          newline = true;
          p++;
        } else break;
      }
      return p;
    }

    private void angle () {
      String rest = s.substring(i);
      Matcher m;
      if ((m = AUTOLINK.matcher(rest)).find()) {
        leaf(m.group(1), new TdApi.TextEntityTypeUrl());
        i += m.end();
      } else if ((m = AUTOMAIL.matcher(rest.substring(0, Math.min(rest.length(), 320)))).find()) {
        leaf(m.group(1), new TdApi.TextEntityTypeEmailAddress());
        i += m.end();
      } else if ((m = BR.matcher(rest)).find()) {
        int e = buf.length();
        while (e > 0 && buf.charAt(e - 1) == ' ') e--;
        buf.setLength(e);
        buf.append('\n');
        i += m.end();
        while (i < s.length() && s.charAt(i) == ' ') i++;
      } else {
        buf.append('<');
        i++;
      }
    }

    private void entity () {
      Matcher m = ENTITY.matcher(s.substring(i, Math.min(s.length(), i + 40)));
      if (m.find()) {
        String value = null;
        try {
          if (m.group(1) != null) value = codePoint(Integer.parseInt(m.group(1)));
          else if (m.group(2) != null) value = codePoint(Integer.parseInt(m.group(2), 16));
          else value = NAMED.get(m.group(3));
        } catch (NumberFormatException ignored) { }
        if (value != null) {
          buf.append(value);
          i += m.end();
          return;
        }
      }
      buf.append('&');
      i++;
    }

    private static String codePoint (int cp) {
      if (cp == 0 || !Character.isValidCodePoint(cp) || (cp >= 0xD800 && cp <= 0xDFFF)) return "\uFFFD";
      return new String(Character.toChars(cp));
    }

    private static boolean isUrlStart (char c) {
      return c == 'h' || c == 'H' || c == 'w' || c == 'W';
    }

    /** GFM extended autolinks: http://, https://, www. */
    private boolean bareUrl () {
      if (i > 0) {
        char p = s.charAt(i - 1);
        if (!(Character.isWhitespace(p) || p == '*' || p == '_' || p == '~' || p == '(' || p == '"' || p == '\'' || p == '«')) return false;
      }
      String low = s.substring(i, Math.min(s.length(), i + 8)).toLowerCase(Locale.ROOT);
      int prefix = low.startsWith("https://") ? 8 : low.startsWith("http://") ? 7 : low.startsWith("www.") ? 4 : 0;
      if (prefix == 0) return false;
      int e = i + prefix;
      while (e < s.length() && !Character.isWhitespace(s.charAt(e)) && s.charAt(e) != '<'
        && !(s.charAt(e) == ']' && !brackets.isEmpty())) e++;
      // Trailing punctuation and unbalanced closing parentheses are not part of the link.
      while (e > i + prefix) {
        char c = s.charAt(e - 1);
        if ("?!.,:;*_~'\"»".indexOf(c) >= 0) {
          e--;
        } else if (c == ')') {
          int open = 0, close = 0;
          for (int k = i; k < e; k++) {
            if (s.charAt(k) == '(') open++;
            else if (s.charAt(k) == ')') close++;
          }
          if (close > open) e--;
          else break;
        } else {
          break;
        }
      }
      String url = s.substring(i, e);
      String host = url.substring(prefix);
      int slash = host.indexOf('/');
      String domain = slash >= 0 ? host.substring(0, slash) : host;
      if (domain.isEmpty() || (prefix == 4 && domain.indexOf('.') < 0) || domain.indexOf('_') >= 0) return false;
      leaf(url, new TdApi.TextEntityTypeUrl());
      i = e;
      return true;
    }

    private int indexOf (Node node) {
      for (int k = 0; k < nodes.size(); k++) {
        if (nodes.get(k) == node) return k;
      }
      return -1;
    }

    private void processEmphasis (int bottom) {
      int ci = bottom;
      while (ci < delims.size()) {
        Delim closer = delims.get(ci);
        if (!closer.canClose) {
          ci++;
          continue;
        }
        int oi = ci - 1;
        Delim opener = null;
        for (; oi >= bottom; oi--) {
          Delim o = delims.get(oi);
          if (o.ch != closer.ch || !o.canOpen) continue;
          if (closer.ch == '~') {
            if (o.len == 2 && closer.len == 2) {
              opener = o;
              break;
            }
            continue;
          }
          boolean multipleOf3 = (o.canClose || closer.canOpen) && (o.origLen + closer.origLen) % 3 == 0
            && !(o.origLen % 3 == 0 && closer.origLen % 3 == 0);
          if (!multipleOf3) {
            opener = o;
            break;
          }
        }
        if (opener == null) {
          if (!closer.canOpen) {
            delims.remove(ci);
          } else {
            ci++;
          }
          continue;
        }
        int use = closer.ch == '~' ? 2 : (opener.len >= 2 && closer.len >= 2 ? 2 : 1);
        TdApi.TextEntityType type = closer.ch == '~' ? new TdApi.TextEntityTypeStrikethrough()
          : use == 2 ? new TdApi.TextEntityTypeBold() : new TdApi.TextEntityTypeItalic();
        opener.len -= use;
        opener.node.text = opener.node.text.substring(use);
        closer.len -= use;
        closer.node.text = closer.node.text.substring(use);
        int a = indexOf(opener.node), b = indexOf(closer.node);
        List<Node> inner = new ArrayList<>(nodes.subList(a + 1, b));
        nodes.subList(a + 1, b).clear();
        nodes.add(a + 1, new Node(type, inner));
        delims.subList(oi + 1, ci).clear();
        ci = oi + 1;
        if (opener.len == 0) {
          delims.remove(oi);
          ci--;
        }
        if (closer.len == 0) {
          delims.remove(ci);
        }
      }
      delims.subList(bottom, delims.size()).clear();
    }

    private static void flatten (List<Node> list, Frag f, boolean inLink) {
      for (Node node : list) {
        int start = f.length();
        if (node.kids == null) {
          f.sb.append(node.text);
          boolean link = node.type instanceof TdApi.TextEntityTypeUrl || node.type instanceof TdApi.TextEntityTypeEmailAddress;
          if (node.type != null && !(inLink && link)) f.add(start, node.type);
        } else {
          boolean isLink = node.type instanceof TdApi.TextEntityTypeTextUrl;
          flatten(node.kids, f, inLink || isLink);
          if (!(inLink && isLink)) f.add(start, node.type);
        }
      }
    }
  }

  static boolean isAsciiPunct (char c) {
    return (c >= '!' && c <= '/') || (c >= ':' && c <= '@') || (c >= '[' && c <= '`') || (c >= '{' && c <= '~');
  }

  private static boolean isWhitespace (int cp) {
    return Character.isWhitespace(cp) || Character.isSpaceChar(cp);
  }

  private static boolean isPunct (int cp) {
    if (cp < 128) return isAsciiPunct((char) cp);
    switch (Character.getType(cp)) {
      case Character.CONNECTOR_PUNCTUATION:
      case Character.DASH_PUNCTUATION:
      case Character.START_PUNCTUATION:
      case Character.END_PUNCTUATION:
      case Character.INITIAL_QUOTE_PUNCTUATION:
      case Character.FINAL_QUOTE_PUNCTUATION:
      case Character.OTHER_PUNCTUATION:
      case Character.MATH_SYMBOL:
      case Character.CURRENCY_SYMBOL:
      case Character.MODIFIER_SYMBOL:
      case Character.OTHER_SYMBOL:
        return true;
      default:
        return false;
    }
  }
}

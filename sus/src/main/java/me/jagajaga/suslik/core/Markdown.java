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
 *   <li>tables: a line per row, its cells two spaces apart, the header bold (the app draws a real table over it); the
 *       parsed data is available from {@link #tables(String)};</li>
 *   <li>code blocks: as written;</li>
 *   <li>{@code <details>}: the summary in bold, then what it hides;</li>
 *   <li>images: a link titled with the alt text;</li>
 *   <li>drawings (a fenced block of a {@link Drawing#isLanguage} language): the title in brackets.</li>
 * </ul>
 * The chat shows headings, rules, drawings, tables, code, details, check boxes and sources as what they are:
 * {@link RichText} says where they stand. Raw HTML is left as text, except {@code <br>}, which becomes a line break, and
 * {@code <details>} with its {@code <summary>} at the start of a line.
 */
public final class Markdown {
  private Markdown () { }

  public static final int ALIGN_NONE = 0, ALIGN_LEFT = 1, ALIGN_CENTER = 2, ALIGN_RIGHT = 3;

  /** Visual separator for {@code ---}, {@code ***} and {@code ___}. */
  public static final String RULE = "——————————";

  /** The link to a whole table or code block on a page of its own: suslik://view/table|code?d=base64url(UTF-8 text). */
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
    return finish(render(source, true, open));
  }

  /** Text inside a {@link Drawing}: a fenced block in it is code, never a drawing in a drawing. */
  static TdApi.FormattedText parseText (String source) {
    return finish(render(source, false, false));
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
        holdTable(last.lines);
      }
      renderer.last = last;
    }
    return renderer.children(doc, false, 0);
  }

  /** The end of a line that is not what it will be: the start of a fence or of a tag, or a link with no address yet. */
  private static final Pattern UNFINISHED = Pattern.compile("^`{1,2}$|!?\\[[^\\[\\]\n]{0,120}(?:\\](?:\\([^()\\s]*)?)?$|" + tagStart("details", "summary"));

  /** The start of one of these tags at the end of a text, however little of it is there. */
  private static String tagStart (String... names) {
    StringBuilder b = new StringBuilder("</?(?:");
    for (int n = 0; n < names.length; n++) {
      if (n > 0) b.append('|');
      for (int i = 0; i < names[n].length(); i++) b.append(names[n].charAt(i)).append(i + 1 < names[n].length() ? "(?:" : "(?:\\s[^<>]*)?");
      for (int i = 1; i < names[n].length(); i++) b.append(")?");
    }
    return b.append(")?$").toString();
  }

  private static final Pattern TABLE_LINE = Pattern.compile("^\\|[\\s:|-]*$");

  /** A header without the line under it is not known for a table yet: it would show its pipes for a moment. */
  private static void holdTable (List<String> lines) {
    int n = lines.size();
    if (n > 1 && lines.get(n - 2).startsWith("|") && TABLE_LINE.matcher(lines.get(n - 1)).matches()) lines.subList(n - 2, n).clear();
    else if (lines.get(n - 1).startsWith("|")) lines.remove(n - 1);
    if (lines.isEmpty()) lines.add("");
  }

  private static final Pattern FENCE_LINE = Pattern.compile("^ {0,3}(`{3,}|~{3,})[ \\t]*(.*)$");

  /**
   * {@code source} without what only this app can show: each drawing is its words (its title in brackets if it has none),
   * and a {@code <details>} is its summary in bold with what it hides after it. Everything else is as it is written. For
   * where the Markdown itself is read: copy as Markdown, a Telegram copy, a quote.
   */
  public static String readable (String source) {
    if (source == null) return null;
    boolean details = false;
    if (DETAILS_HINT.matcher(source).find()) for (RichText.Mark m : RichText.marksOf(parse(source))) details |= m.kind == RichText.Kind.DETAILS;
    boolean fences = source.contains("```") || source.contains("~~~");
    if (!fences && !details) return source;
    StringBuilder out = new StringBuilder(source.length());
    StringBuilder body = null, plain = new StringBuilder();
    String fence = null;
    boolean drawing = false;
    for (String line : source.split("\n", -1)) {
      Matcher m = FENCE_LINE.matcher(line);
      boolean mark = m.matches();
      if (fence == null && mark && !(m.group(1).charAt(0) == '`' && m.group(2).indexOf('`') >= 0)) {
        fence = m.group(1);
        drawing = Drawing.isLanguage(m.group(2));
        out.append(details ? withoutTags(plain) : plain);
        plain.setLength(0);
        if (drawing) {
          body = new StringBuilder();
          continue;
        }
      } else if (fence != null && mark && m.group(2).trim().isEmpty() && m.group(1).startsWith(fence)) {
        fence = null;
        if (drawing) {
          out.append(written(Drawing.of(body.toString(), true))).append('\n');
          drawing = false;
        } else {
          out.append(line).append('\n');
        }
        continue;
      }
      (drawing ? body : fence != null ? out : plain).append(line).append('\n');
    }
    if (drawing) out.append(written(Drawing.of(body.toString(), true))).append('\n');
    out.append(details ? withoutTags(plain) : plain);
    return out.substring(0, out.length() - 1).replaceAll("\n{3,}", "\n\n").trim();
  }

  private static final Pattern DETAILS_HINT = Pattern.compile("<details", Pattern.CASE_INSENSITIVE);
  /** A code span, which stays; a whole summary; any other tag of the two. */
  private static final Pattern DETAILS_SOURCE = Pattern.compile("(`+)[^`\n]+\\1|<summary(?:\\s[^<>]*)?>([^`]*?)</summary>|</?(?:details|summary)(?:\\s[^<>]*)?>", Pattern.CASE_INSENSITIVE);

  private static String withoutTags (CharSequence text) {
    Matcher m = DETAILS_SOURCE.matcher(text);
    StringBuilder out = new StringBuilder(text.length());
    int at = 0;
    while (m.find()) {
      if (m.group(1) != null) continue;
      out.append(text, at, m.start());
      String summary = m.group(2) == null ? "" : summaryText(m.group(2)).replaceAll("\\*\\*|__", "").trim();
      out.append(summary.isEmpty() ? "\n\n" : "\n\n**" + summary + "**\n\n");
      at = m.end();
    }
    return out.append(text, at, text.length()).toString();
  }

  private static final Pattern BOLD_TAG = Pattern.compile("</?(?:b|strong)>", Pattern.CASE_INSENSITIVE);
  private static final Pattern ITALIC_TAG = Pattern.compile("</?(?:i|em)>", Pattern.CASE_INSENSITIVE);
  private static final Pattern CODE_TAG = Pattern.compile("<code>([^`<]+)</code>", Pattern.CASE_INSENSITIVE);
  private static final Pattern OTHER_TAG = Pattern.compile("</?(?:h[1-6]|p|span|div|u|small|big)(?:\\s[^<>]*)?>", Pattern.CASE_INSENSITIVE);

  /** A summary as Markdown on one line: bots write the letters in it as HTML. */
  private static String summaryText (String s) {
    if (s.indexOf('<') >= 0) {
      Matcher m = CODE_TAG.matcher(s);
      StringBuffer b = new StringBuffer();
      while (m.find()) m.appendReplacement(b, Matcher.quoteReplacement("`" + m.group(1).replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&") + "`"));
      s = m.appendTail(b).toString();
      s = OTHER_TAG.matcher(ITALIC_TAG.matcher(BOLD_TAG.matcher(s).replaceAll("**")).replaceAll("*")).replaceAll("");
    }
    return s.replaceAll("\\s+", " ").trim().replaceFirst("^#{1,6} ", "");
  }

  /** A drawing where it cannot be drawn: what it says, each line a paragraph's line of its own. */
  private static String written (Drawing d) {
    String words = d.words();
    return words.isEmpty() ? place(d) : words.replace("\n", "  \n");
  }

  private static String place (Drawing d) {
    return d.title.isEmpty() ? "" : "[" + d.title + "]";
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
    return isPre(t) || isQuote(t) || t instanceof RichText.As && ((RichText.As) t).isBox();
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

  private static TdApi.FormattedText finish (Frag f) {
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
    List<TdApi.TextEntity> out = new ArrayList<>(f.ents);
    addDetectedLinks(text, out);
    out.sort((a, b) -> a.offset != b.offset ? Integer.compare(a.offset, b.offset)
      : a.length != b.length ? Integer.compare(b.length, a.length) : Integer.compare(rank(a.type), rank(b.type)));
    for (TdApi.TextEntity e : out) if (isSource(text, e, out)) rich.add(new RichText.Mark(new RichText.As(RichText.Kind.PILL, 0), e.offset, e.offset + e.length));
    if (rich.isEmpty()) return new TdApi.FormattedText(text, out.toArray(new TdApi.TextEntity[0]));
    rich.sort((a, b) -> Integer.compare(a.start, b.start)); // details stay before what begins with them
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

  enum K { DOC, QUOTE, LIST, ITEM, PARA, HEADING, FENCED, INDENTED, HR, TABLE, DETAILS }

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
    // details
    /** The tag that opened it, with what stood between it and the text after it on its line. */
    String tag;
    /** What the summary says, null without one; and whether its end is still to come. */
    StringBuilder summary;
    boolean inSummary;
    boolean ended;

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
        for (String rest = expandTabs(line); rest != null; ) rest = addLine(rest);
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

    private static final Pattern SUMMARY_END = Pattern.compile("</summary(?:\\s[^<>]*)?>", Pattern.CASE_INSENSITIVE);
    /** A tag of {@code <details>}: "/" when it closes, its name. */
    private static final Pattern TAG = Pattern.compile("<(/?)(details|summary)(?:\\s[^<>]*)?>", Pattern.CASE_INSENSITIVE);

    /** The innermost {@code <details>} that is not closed yet, or null. */
    private Block openDetails () {
      for (Block b = tip(); b != null; b = b.parent) if (b.kind == K.DETAILS) return b;
      return null;
    }

    /**
     * The first tag in {@code s} that says something here, or null: one within a code span does not, nor does
     * {@code <details>} in the middle of a sentence (with the tag that closes it), nor any other without a
     * {@code <details>} around it.
     */
    private Matcher tag (String s) {
      if (s.indexOf('<') < 0) return null;
      Matcher m = TAG.matcher(s);
      int passed = 0;
      while (m.find()) {
        boolean closes = !m.group(1).isEmpty(), details = m.group(2).equalsIgnoreCase("details");
        if (inCode(s, m.start()) || m.start() > 0 && s.charAt(m.start() - 1) == '\\') continue;
        if (details && !closes && m.start() > 0) passed++;
        else if (details && closes && passed > 0) passed--;
        else if (details && !closes || openDetails() != null && passed == 0) return m;
      }
      return null;
    }

    private static boolean inCode (String s, int at) {
      for (int i = 0; i < at; ) {
        if (s.charAt(i) != '`') {
          i++;
          continue;
        }
        int n = 0;
        while (i + n < s.length() && s.charAt(i + n) == '`') n++;
        String run = s.substring(i, i + n);
        int end = s.indexOf(run, i + n);
        while (end >= 0 && end + n < s.length() && s.charAt(end + n) == '`') {
          while (end < s.length() && s.charAt(end) == '`') end++;
          end = s.indexOf(run, end);
        }
        if (end > at) return true;
        i = end < 0 ? i + n : end + n;
      }
      return false;
    }

    /** The start of a line up to {@code to} for more of the same line: still in its quotes and items, and no new item. */
    private static String again (String line, int to) {
      StringBuilder b = new StringBuilder(line.length());
      for (int i = 0; i < to; i++) b.append(line.charAt(i) == '>' ? '>' : ' ');
      return b.toString();
    }

    /** Returns what of the line is left to be read as a line of its own (after a tag), or null. */
    private String addLine (String line) {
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
          case DETAILS:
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
        return null;
      }
      if (container.kind == K.INDENTED) {
        container.lines.add(pos <= line.length() ? line.substring(Math.min(pos, line.length())) : "");
        markBlank(container, indentAt(line, pos) + pos >= line.length());
        return null;
      }

      if (container.kind == K.DETAILS && container.inSummary) {
        String said = pos < line.length() ? line.substring(pos) : "";
        Matcher end = SUMMARY_END.matcher(said);
        boolean ends = end.find();
        container.inSummary = !ends && !said.trim().isEmpty(); // an empty line ends one that was never closed
        container.summary.append(' ').append(said, 0, ends ? end.start() : said.length());
        markBlank(container, false);
        return ends && !said.substring(end.end()).trim().isEmpty() ? again(line, pos) + said.substring(end.end()).trim() : null;
      }

      boolean opened = false;
      while (true) {
        int ind = indentAt(line, pos);
        int nb = pos + ind;
        if (nb >= line.length() || depth(container) >= MAX_DEPTH) break;
        Matcher tag = ind < 4 || openDetails() != null && !insideList(container) ? tag(line.substring(nb)) : null;
        if (tag != null && tag.start() > 0) {
          String after = again(line, nb) + line.substring(nb + tag.start());
          addLine((opened ? again(line, nb) : line.substring(0, nb)) + line.substring(nb, nb + tag.start()));
          return after;
        }
        if (tag != null) {
          boolean closes = !tag.group(1).isEmpty();
          String after = line.substring(nb + tag.end());
          if (!tag.group(2).equalsIgnoreCase("details")) { // a summary counts at the start only; any other tag of one is dropped
            if (!closes && container.kind == K.DETAILS && container.summary == null && container.children.isEmpty()) {
              container.summary = new StringBuilder();
              container.inSummary = true;
            }
          } else if (closes) {
            Block d = openDetails();
            d.ended = true;
            d.inSummary = false;
            close(d);
            container = d.parent;
          } else {
            container = add(container, K.DETAILS);
            container.tag = tag.group() + (after.trim().isEmpty() ? "" : after.substring(0, indentAt(after, 0)));
          }
          markBlank(container, false);
          return after.trim().isEmpty() ? null : again(line, nb) + after.trim();
        }
        boolean paraContext = container.kind == K.PARA || lazyCandidate && !opened;
        if (ind >= 4) {
          if (paraContext || container.kind == K.TABLE || insideList(container)) break;
          Block code = add(container, K.INDENTED);
          code.lines.add(line.substring(pos + 4));
          markBlank(code, false);
          return null;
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
          return null;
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
            return null;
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
            return null;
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
            return null;
          }
        }
        if ((c == '*' || c == '-' || c == '_') && isRule(rest, c)) {
          Block hr = add(container, K.HR);
          hr.open = false;
          markBlank(hr, false);
          return null;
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
        return null;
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
      return null;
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

  /** The GFM source of a table (what its own page shows and Copy keeps). */
  static String tableMarkdown (List<String> header, List<List<String>> rows, List<Integer> aligns) {
    StringBuilder b = new StringBuilder(tableRow(header)).append("\n|");
    for (int a : aligns) b.append(a == ALIGN_RIGHT ? " ---: |" : a == ALIGN_CENTER ? " :---: |" : " --- |");
    for (List<String> r : rows) b.append('\n').append(tableRow(r));
    return b.toString();
  }

  private static String tableRow (List<String> cells) {
    StringBuilder b = new StringBuilder("|");
    for (String c : cells) b.append(' ').append(c.replace("|", "\\|")).append(" |");
    return b.toString();
  }

  // ---------------------------------------------------------------------------------------------
  // Rendering blocks

  /** A {@code <details>} that does not say what it is, as browsers call it. */
  static final String DETAILS = "Details";

  private static final Pattern TASK = Pattern.compile("^\\[([ xX])\\](?:[ ]+|$)");

  static final class Renderer {
    final Map<String, String[]> refs;
    final boolean drawings;
    /** The block a text that is still being written ends in; null for a whole one. */
    Block last;
    int listDepth, detailsDepth;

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
      // Within details it needs a place of its own in the text, or it could not be told whether it is in them or after them.
      f.sb.append(!d.title.isEmpty() ? place(d) : detailsDepth > 0 ? "[Drawing]" : RichText.PLACE);
      f.add(0, RichText.As.drawing(d));
      return f;
    }

    Frag children (Block parent, boolean tight, int quoteDepth) {
      Frag out = new Frag();
      Block prev = null;
      for (Block c : parent.children) {
        Frag f = block(c, tight, quoteDepth);
        if (f.length() == 0) continue;
        if (prev != null) {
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

    Frag block (Block b, boolean tight, int quoteDepth) {
      switch (b.kind) {
        case PARA:
          return inline(String.join("\n", b.lines).trim());
        case HEADING: {
          Frag f = inline(b.lines.get(0).trim());
          f.add(0, new TdApi.TextEntityTypeBold());
          if (b.level <= 3) f.add(0, new RichText.As(RichText.Kind.HEADING, b.level));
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
          String lang = b.info.isEmpty() ? "" : b.info.split("\\s+")[0];
          f.sb.append(String.join("\n", b.lines));
          if (f.length() == 0) f.sb.append(' ');
          f.add(0, lang.isEmpty() ? new TdApi.TextEntityTypePre() : new TdApi.TextEntityTypePreCode(lang));
          f.add(0, RichText.As.code(lang));
          return f;
        }
        case HR: {
          Frag f = new Frag();
          f.sb.append(RULE);
          f.add(0, new RichText.As(RichText.Kind.RULE, 0));
          return f;
        }
        case TABLE:
          return table(b);
        case DETAILS:
          return details(b, quoteDepth);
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

    private Frag table (Block b) {
      Frag f = new Frag();
      int columns = b.header.size();
      int[] cells = new int[(b.rows.size() + 1) * columns * 2];
      List<String> header = written(b.header);
      List<List<String>> rows = new ArrayList<>();
      for (List<String> r : b.rows) rows.add(written(r));
      int n = 0;
      for (int r = -1; r < b.rows.size(); r++) {
        if (r >= 0) f.sb.append('\n');
        for (int c = 0; c < columns; c++) {
          if (c > 0) f.sb.append("  ");
          Frag cell = cell((r < 0 ? b.header : b.rows.get(r)).get(c));
          if (r < 0) cell.add(0, new TdApi.TextEntityTypeBold());
          if (cell.length() == 0) cell.sb.append(NBSP); // not a space: the ends of a text lose theirs
          cells[n++] = f.length();
          f.append(cell);
          cells[n++] = f.length();
        }
      }
      f.add(0, RichText.As.table(new RichText.Table(columns, cells, b.aligns, tableMarkdown(header, rows, b.aligns))));
      return f;
    }

    /** {@code <details>} in a cell has no lines of its own: its summary, then what it hides. */
    private static final Pattern DETAILS_IN_CELL = Pattern.compile("<details[^<>]*>\\s*<summary[^<>]*>([^<]*)</summary>([^<]*)</details>", Pattern.CASE_INSENSITIVE);

    private static String noDetails (String cell) {
      return cell.indexOf('<') < 0 || cell.indexOf('`') >= 0 ? cell : DETAILS_IN_CELL.matcher(cell).replaceAll("$1: $2");
    }

    /** Cells for a table of their own: as they are written, unless they need what the rest of the text says of a link. */
    private List<String> written (List<String> cells) {
      List<String> out = new ArrayList<>();
      for (String c : refs.isEmpty() ? cells : plainCells(cells, refs)) out.add(noDetails(c));
      return out;
    }

    private Frag cell (String source) {
      Frag f = inline(noDetails(source));
      for (int i = f.length() - 1; i >= 0; i--) { // one line break at most between two lines, none at the ends
        char c = f.sb.charAt(i);
        if (c == '\n' && (i == 0 || i == f.length() - 1 || f.sb.charAt(i - 1) == '\n') || c == ' ' && (i == 0 || i == f.length() - 1)) f.delete(i, i + 1);
      }
      return f;
    }

    private Frag details (Block b, int quoteDepth) {
      boolean writing = last != null && !b.ended;
      detailsDepth++;
      Frag body = children(b, false, quoteDepth);
      detailsDepth--;
      if (b.summary == null && !b.ended && !writing) { // not a block: somebody speaks of the tag
        Frag f = new Frag();
        f.sb.append(b.tag);
        if (body.length() > 0 && b.tag.endsWith(">")) f.sb.append('\n');
        f.append(body);
        return f;
      }
      String said = b.summary == null ? "" : b.summary.toString();
      if (writing && b.inSummary) said = UNFINISHED.matcher(said).replaceFirst("").replaceFirst("</?[a-zA-Z][^<>]*$|</?$", "");
      Frag f = inline(summaryText(said));
      for (int i = f.length() - 1; i >= 0; i--) if (f.sb.charAt(i) == '\n') f.sb.setCharAt(i, ' ');
      if (f.sb.toString().trim().isEmpty()) {
        if (writing && body.length() == 0) return new Frag();
        f = new Frag();
        f.sb.append(DETAILS);
      }
      f.add(0, new TdApi.TextEntityTypeBold());
      int summary = f.length();
      if (body.length() > 0) {
        f.sb.append("\n\n");
        f.append(body);
      }
      // One that was never closed may hold the rest of the answer: it is open then.
      f.add(0, RichText.As.details(summary, !b.ended && !writing));
      return f;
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
        if (box != null) line.ents.add(new TdApi.TextEntity(marker.length() - box.length(), 1, new RichText.As(RichText.Kind.CHECK, box.charAt(0) == '☑' ? 1 : 0)));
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

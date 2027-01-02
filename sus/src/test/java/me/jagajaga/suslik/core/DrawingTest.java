package me.jagajaga.suslik.core;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** The free drawings of an answer: what is read, what is refused, and that they stay readable at every width. */
public class DrawingTest {
  static final String[] FIXTURES = {"borscht", "chord", "kant", "moon", "phen", "sort", "hike"};
  static final float[] WIDTHS = {280, 320, 360, 420, 700};

  /** About as wide as the app's font; every letter the same, so a test can count. */
  static final DrawingLayout.Measure MEASURE = new DrawingLayout.Measure() {
    @Override
    public float width (String text, DrawingLayout.Font font) {
      return text.length() * font.size * (font.mono ? .6f : font.weight >= 600 ? .55f : .52f);
    }

    @Override
    public float ascent (DrawingLayout.Font font) {
      return font.size * .93f;
    }

    @Override
    public float descent (DrawingLayout.Font font) {
      return font.size * .24f;
    }
  };

  static String fixture (String name) {
    try (InputStream in = DrawingTest.class.getResourceAsStream("/demo/drawings/" + name + ".md")) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] b = new byte[8192];
      for (int k; (k = in.read(b)) > 0; ) out.write(b, 0, k);
      return new String(out.toByteArray(), StandardCharsets.UTF_8);
    } catch (Exception e) {
      throw new AssertionError(name, e);
    }
  }

  static List<String> blocks (String markdown) {
    List<String> out = new ArrayList<>();
    Matcher m = Pattern.compile("```view\n(.*?)\n```", Pattern.DOTALL).matcher(markdown);
    while (m.find()) out.add(m.group(1));
    return out;
  }

  static List<String> allBlocks () {
    List<String> out = new ArrayList<>();
    for (String f : FIXTURES) out.addAll(blocks(fixture(f)));
    return out;
  }

  static DrawingLayout layout (String source, float width) {
    return new DrawingLayout(Drawing.read(source, true), width, 1f, MEASURE);
  }

  private static List<DrawingLayout.Text> texts (DrawingLayout l) {
    List<DrawingLayout.Text> out = new ArrayList<>();
    for (DrawingLayout.Op op : l.ops) if (op instanceof DrawingLayout.Text) out.add((DrawingLayout.Text) op);
    return out;
  }

  private static List<DrawingLayout.Panel> panels (DrawingLayout l) {
    List<DrawingLayout.Panel> out = new ArrayList<>();
    for (DrawingLayout.Op op : l.ops) if (op instanceof DrawingLayout.Panel) out.add((DrawingLayout.Panel) op);
    return out;
  }

  private static DrawingLayout.Picture picture (DrawingLayout l) {
    for (DrawingLayout.Op op : l.ops) if (op instanceof DrawingLayout.Picture) return (DrawingLayout.Picture) op;
    return null;
  }

  private static String shown (DrawingLayout l) {
    StringBuilder b = new StringBuilder();
    float y = Float.NaN;
    for (DrawingLayout.Text t : texts(l)) {
      if (b.length() > 0) b.append(t.y == y ? "" : "|");
      b.append(t.text);
      y = t.y;
    }
    return b.toString();
  }

  private static String box (DrawingLayout.Panel p) {
    return Math.round(p.x) + "," + Math.round(p.y) + " " + Math.round(p.width) + "x" + Math.round(p.height);
  }

  // ---------------------------------------------------------------------------------------------
  // Readable at every width

  /** Nothing sticks out, no word breaks, and no two things lie across each other. */
  static void check (String name, Drawing d, DrawingLayout l) {
    Set<String> words = new HashSet<>(Arrays.asList(d.spoken().replace('\u2011', '-').split("[\\s\u00A0]+")));
    List<DrawingLayout.Panel> boxes = new ArrayList<>();
    List<DrawingLayout.Text> lines = new ArrayList<>();
    for (DrawingLayout.Op op : l.ops) {
      float right, e = .6f;
      if (op instanceof DrawingLayout.Panel) {
        DrawingLayout.Panel p = (DrawingLayout.Panel) op;
        right = p.x + p.width;
        for (DrawingLayout.Panel o : boxes) {
          boolean apart = p.x >= o.x + o.width - e || o.x >= right - e || p.y >= o.y + o.height - e || o.y >= p.y + p.height - e;
          boolean inside = p.x >= o.x - e && right <= o.x + o.width + e && p.y >= o.y - e && p.y + p.height <= o.y + o.height + e;
          assertTrue(name + ": boxes cross: " + box(p) + " and " + box(o), apart || inside);
        }
        boxes.add(p);
      } else if (op instanceof DrawingLayout.Text) {
        DrawingLayout.Text t = (DrawingLayout.Text) op;
        right = t.x + MEASURE.width(t.text.trim(), t.font);
        for (String w : t.text.trim().split("[\\s\u00A0]+")) {
          boolean whole = false;
          for (String k : words) whole |= k.contains(w);
          assertTrue(name + ": a broken word: " + w, whole);
        }
        for (DrawingLayout.Text o : lines) {
          boolean apart = t.y - t.font.size * .7f >= o.y || o.y - o.font.size * .7f >= t.y || t.x >= o.x + o.width - e || o.x >= right - e;
          assertTrue(name + ": texts cross: " + t.text + " and " + o.text, apart);
        }
        // In its box, not only in the drawing.
        for (DrawingLayout.Panel p : boxes) {
          if (t.y > p.y && t.y < p.y + p.height && t.x > p.x && t.x < p.x + p.width) assertTrue(name + ": " + t.text + " leaves its box", right <= p.x + p.width + e && t.y + t.font.size * .2f <= p.y + p.height + e);
        }
        lines.add(t);
      } else {
        DrawingLayout.Picture p = (DrawingLayout.Picture) op;
        right = p.x + p.width;
        assertEquals(p.svg.items.size(), p.fit.size());
      }
      assertTrue(name + ": sticks out on the left", op.x >= -e);
      assertTrue(name + ": sticks out by " + (right - l.width), right <= l.width + e);
      assertTrue(name, op.y >= -e && op.y <= l.height + e);
    }
  }

  @Test
  public void everyFixtureStaysReadableAtEveryWidthAndTextSize () {
    int drawings = 0;
    for (String f : FIXTURES) {
      for (String source : blocks(fixture(f))) {
        drawings++;
        Drawing d = Drawing.read(source, true);
        assertFalse(f, d.isEmpty());
        assertFalse(f, d.title.isEmpty());
        for (float w : WIDTHS) {
          for (float scale : new float[] {.8f, 1f, 1.4f, 2f}) check(f + " at " + w + " x" + scale, d, new DrawingLayout(d, w, scale, MEASURE));
        }
      }
    }
    assertEquals(11, drawings);
  }

  @Test
  public void aGridTakesFewerColumnsUntilTheLongestWordFits () {
    String cell = "<text>Gesundheitsversorgung</text>"; // 21 letters: 164 units
    String grid = "<grid cols='4' gap='10'>" + cell + cell + cell + cell + "</grid>";
    assertEquals(1, columns(grid, 280));
    assertEquals(1, columns(grid, 320));
    assertEquals(2, columns(grid, 360));
    assertEquals(2, columns(grid, 420));
    assertEquals(4, columns(grid, 700));
  }

  @Test
  public void aGridTakesFewerColumnsWhenALongTextWouldGetLessThanItsLeast () {
    String cell = "<col pad='10' fill='card'><text>one two three four five six seven eight nine ten</text></col>";
    String grid = "<grid cols='3' gap='10'>" + cell + cell + cell + "</grid>";
    assertEquals(1, columns(grid, 280)); // 2 x 135, less the padding: under 120
    assertEquals(2, columns(grid, 320));
    assertEquals(2, columns(grid, 360));
    assertEquals(2, columns(grid, 420));
    assertEquals(3, columns(grid, 700));
    String two = "<grid cols='3' gap='10'><text>one two</text><text>one two</text><text>one two</text></grid>";
    assertEquals("two lines may be narrow", 3, columns(two, 280));
  }

  private static int columns (String source, float width) {
    Set<Integer> xs = new HashSet<>();
    for (DrawingLayout.Text t : texts(layout(source, width))) xs.add(Math.round(t.x));
    return xs.size();
  }

  @Test
  public void noCellIsLeftAloneWhenTheColumnsCanBeEven () {
    assertEquals(2, DrawingLayout.columns(4, 4, 100, 10, 340));
    assertEquals(4, DrawingLayout.columns(4, 4, 70, 10, 340));
    assertEquals(3, DrawingLayout.columns(4, 6, 100, 10, 340));
    assertEquals(1, DrawingLayout.columns(12, 5, 500, 10, 340));
  }

  @Test
  public void cellsOfOneLineAreEquallyHigh () {
    String g = "<grid cols='2' gap='8'><col pad='8' fill='card'><text>a</text></col><col pad='8' fill='card'><text>a b c d e f g h i j k l m n o p q r s t u v w x y z</text></col><col fill='card'><text>x</text></col></grid>";
    List<DrawingLayout.Panel> p = panels(layout(g, 320));
    assertEquals(p.get(0).height, p.get(1).height, .01f);
    assertTrue(p.get(2).height < p.get(0).height);
    // Columns side by side in a row end together too; other rows keep what they are.
    List<DrawingLayout.Panel> r = panels(layout("<row gap='8'><col grow='1' fill='card'><text>a</text></col><col grow='1' fill='card'><text>a<br/>b</text></col></row>", 320));
    assertEquals(r.get(0).height, r.get(1).height, .01f);
  }

  @Test
  public void aRowPutsItsLastChildrenUnderTheOthers () {
    String row = "<row gap='10'><col grow='1' fill='card'><text>Gesundheitsversorgung</text></col><col grow='1' fill='card'><text>Gesundheitsversorgung</text></col></row>";
    for (float w : new float[] {280, 320}) {
      List<DrawingLayout.Panel> p = panels(layout(row, w));
      assertEquals(p.get(0).x, p.get(1).x, .01f);
      assertTrue(p.get(1).y >= p.get(0).y + p.get(0).height + 9);
      assertEquals(w, p.get(1).width, .01f);
    }
    for (float w : new float[] {360, 420, 700}) {
      List<DrawingLayout.Panel> p = panels(layout(row, w));
      assertEquals(p.get(0).y, p.get(1).y, .01f);
      assertEquals((w - 10) / 2, p.get(1).width, .01f);
    }
  }

  @Test
  public void smallThingsFlowWholeOntoTheNextLine () {
    StringBuilder row = new StringBuilder("<row gap='8'>");
    for (int i = 0; i < 6; i++) row.append("<col pad='4 8' r='10' fill='blue/15'><text size='13'>in final place</text></col>");
    DrawingLayout l = layout(row + "</row>", 320);
    assertEquals("in final place|in final place|in final place", shown(l).replaceAll("placein", "place|in").replaceAll("(in final place\\|?){4}$", "in final place"));
    Set<Integer> ys = new HashSet<>();
    for (DrawingLayout.Panel p : panels(l)) ys.add(Math.round(p.y));
    assertEquals(3, ys.size());
  }

  @Test
  public void theWidestOfARowGivesWayFirst () {
    DrawingLayout l = layout("<row justify='between' gap='12'><text>The whole price with delivery to the door and the taxes</text><text weight='700'>22 750 ₽</text></row>", 280);
    assertTrue(shown(l), shown(l).endsWith("22 750 ₽"));
    DrawingLayout.Text price = texts(l).get(texts(l).size() - 1);
    assertEquals(280, price.x + price.width, 1);
  }

  @Test
  public void aWidthGivesWay () {
    List<DrawingLayout.Panel> p = panels(layout("<row gap='10'><box w='50%' fill='red' h='8'/><box w='50%' fill='blue' h='8'/></row>", 320));
    assertEquals("0,0 155x8", box(p.get(0)));
    assertEquals("165,0 155x8", box(p.get(1)));
    p = panels(layout("<box w='900' h='10' fill='red'/>", 320));
    assertEquals("0,0 320x10", box(p.get(0)));
    p = panels(layout("<col w='10' fill='red'><text>Gesundheit</text></col>", 320));
    assertEquals(78, p.get(0).width, 1);
  }

  @Test
  public void numbersStayWithTheirUnits () {
    for (String whole : new String[] {"22 750 ₽", "27,3 сут", "1 000 000", "15 min", "3.5 kg", "100 °C", "№ 7", "$ 40", "2–3 ч", "1 250,50 €"}) {
      String t = "<text>aaaa " + whole + " bbbb</text>";
      for (float w = 60; w < 200; w += 7) {
        String lines = "|" + shown(layout(t, w)) + "|";
        assertTrue(whole + " in " + lines, lines.replace("| ", "|").contains(whole) || w < whole.length() * 7.8f);
      }
    }
    assertEquals("In 1960|people|went", shown(layout("<text>In 1960 people went</text>", 70)).replace(" |", "|"));
  }

  @Test
  public void onlyAWordLongerThanTheDrawingIsCut () {
    String url = "example.org/a-very-long-address/that-goes-on/and-on/for-ever-and-ever/without-a-space";
    DrawingLayout l = layout("<text>" + url + "</text>", 280);
    StringBuilder all = new StringBuilder();
    for (DrawingLayout.Text t : texts(l)) {
      assertTrue(t.x + t.width <= 280.5f);
      all.append(t.text);
    }
    assertEquals(url, all.toString());
    assertTrue(texts(l).get(0).text.endsWith("/") || texts(l).get(0).text.endsWith("-"));
  }

  @Test
  public void linesAreCutWithDots () {
    DrawingLayout l = layout("<text lines='2'>one two three four five six seven eight nine ten eleven twelve</text>", 120);
    assertEquals(2, texts(l).size());
    assertTrue(shown(l), shown(l).endsWith("…"));
    assertFalse(shown(layout("<text lines='2'>one two</text>", 300)).contains("…"));
  }

  // ---------------------------------------------------------------------------------------------
  // Text in a picture

  @Test
  public void aPicturesTextShrinksToStayInItsRectAndInThePicture () {
    String svg = "<svg viewBox='0 0 300 100'><rect x='10' y='10' width='80' height='30'/><text x='50' y='30' font-size='16' text-anchor='middle'>";
    assertEquals(1f, picture(layout(svg + "okay</text></svg>", 300)).fit.get(1).scale, 0);
    Svg.Fit f = picture(layout(svg + "ninechars</text></svg>", 300)).fit.get(1); // 75 in 80 - 12
    assertEquals(68 / (9 * 16 * .52f), f.scale, .01f);
    assertEquals(.75f, picture(layout(svg + "fifteen letters</text></svg>", 300)).fit.get(1).scale, .001f);
    // The edge: first smaller, then inwards, and only as the last resort smaller still.
    f = picture(layout("<svg viewBox='0 0 300 100'><text x='250' y='50' font-size='16'>ninechars</text></svg>", 300)).fit.get(0);
    assertEquals(.75f, f.scale, .001f);
    assertEquals(-(250 + 75 * .75f - 300), f.shift, .3f);
    f = picture(layout("<svg viewBox='0 0 100 100'><text x='50' y='50' font-size='16' text-anchor='middle'>a text as long as two pictures</text></svg>", 300)).fit.get(0);
    assertTrue(f.scale < .75f);
  }

  // ---------------------------------------------------------------------------------------------
  // The language

  @Test
  public void boxesStandWhereTheySay () {
    assertEquals("0,0 100x20", box(panels(layout("<box w='100' h='20' fill='red'/>", 300)).get(0)));
    assertEquals("100,0 100x20", box(panels(layout("<col align='center'><box w='100' h='20' fill='red'/></col>", 300)).get(0)));
    assertEquals("200,0 100x20", box(panels(layout("<row justify='end'><box w='100' h='20' fill='red'/></row>", 300)).get(0)));
    List<DrawingLayout.Panel> p = panels(layout("<row justify='between'><box w='50' h='20' fill='red'/><box w='50' h='40' fill='red'/></row>", 300));
    assertEquals("250,0 50x40", box(p.get(1)));
    p = panels(layout("<row align='center'><box w='50' h='20' fill='red'/><box w='50' h='40' fill='red'/></row>", 300));
    assertEquals("0,10 50x20", box(p.get(0)));
    p = panels(layout("<stack><box w='100%' h='60' fill='card'/><box w='40' h='20' fill='red'/></stack>", 300));
    assertEquals("130,20 40x20", box(p.get(1)));
    p = panels(layout("<col h='100' justify='center' fill='card'><box h='20' fill='red'/></col>", 300));
    assertEquals("0,40 300x20", box(p.get(1)));
    p = panels(layout("<box h='5' fill='red'/><box h='5' fill='red'/>", 300));
    assertEquals("0,17 300x5", box(p.get(1)));
    p = panels(layout("<row><box grow='1' h='5' fill='red'/><box grow='3' h='5' fill='red'/></row>", 400));
    assertEquals("100,0 300x5", box(p.get(1)));
    p = panels(layout("<col pad='1 2 3 4' fill='card'><box h='5' fill='red'/></col>", 300));
    assertEquals("0,0 300x9", box(p.get(0)));
    assertEquals("4,1 294x5", box(p.get(1)));
  }

  @Test
  public void textIsMarkdown () {
    DrawingLayout l = layout("<text size='20' color='blue/50'>\n      **Bold** and [link](https://example.org) `a<b>`\n      - one\n      - two\n    </text>", 400);
    List<DrawingLayout.Text> t = texts(l);
    assertEquals("Bold", t.get(0).text.trim());
    assertTrue(t.get(0).font.weight >= 700);
    assertEquals("blue/50", t.get(0).color.toString());
    DrawingLayout.Text link = t.get(2);
    assertEquals("link", link.text.trim());
    assertEquals("https://example.org", link.link);
    assertEquals("https://example.org", l.linkAt(link.x + 5, link.y - 4, 0));
    assertNull(l.linkAt(link.x + 5, link.y + 60, 0));
    boolean code = false;
    for (DrawingLayout.Text x : t) code |= x.code && x.text.trim().equals("a<b>");
    assertTrue(shown(l), code);
    assertTrue(shown(l), shown(l).contains("•"));
    assertEquals(700, texts(layout("<text weight='700'>x</text>", 300)).get(0).font.weight);
    assertEquals(44, texts(layout("<text size='90'>x</text>", 300)).get(0).font.size, 0);
  }

  @Test
  public void aListHangsAndASingleNumberDoesNot () {
    List<DrawingLayout.Text> t = texts(layout("<text>1. one two three four five\n2. two</text>", 120));
    assertEquals("1.", t.get(0).text);
    assertTrue(t.get(1).x > 10);
    assertEquals("the second line under the first", t.get(1).x, t.get(2).x, .01f);
    t = texts(layout("<text>**1. One.** two three four five six</text>", 120));
    assertEquals(0, t.get(0).x, 0);
    assertEquals(0, t.get(t.size() - 1).x, 0);
  }

  @Test
  public void bareSignsAreText () {
    assertEquals("a < b & c > d; x<5", shown(layout("<text>a < b & c > d; x<5</text>", 400)));
    assertEquals("R&D &nope; <ok> \" '", shown(layout("<text>R&amp;D &nope; &lt;ok&gt; &quot; &apos;</text>", 400)));
  }

  @Test
  public void ofUnknownTagsOnlyTheContentCounts () {
    assertEquals("a b", shown(layout("<col><div class='x'><text>a <span>b</span></text></div></col>", 400)));
    assertEquals("free", shown(layout("<col>free</col>", 400)));
    assertEquals("one|two", shown(layout("<box>one</box><marquee><text>two</text></marquee>", 400)));
    assertEquals("after", shown(layout("<icon name='moon'><text>after</text>", 400)));
    assertEquals(400, layout("<col future='1' gap='x' pad='no'><text>a</text></col>", 400).width, 0);
  }

  @Test
  public void colours () {
    assertEquals("blue", Svg.color("blue").toString());
    assertEquals("blue/15", Svg.color("blue/15").toString());
    assertEquals("blue", Svg.color("var(--blue)").toString());
    assertEquals("blue/15", Svg.color("var(--blue)/15").toString());
    assertEquals("current", Svg.color("currentColor").toString());
    assertEquals("#ff8800", Svg.color("#f80").toString());
    assertEquals("#12ab9f", Svg.color("#12AB9F").toString());
    assertNull(Svg.color("none"));
    for (String bad : new String[] {"", "papayawhip", "rgb(1,2,3)", "url(https://example.org/a)", "#12", "#zzzzzz", "var(blue)", "javascript:x"}) assertEquals(bad, "text", Svg.color(bad).toString());
    for (String t : Svg.TOKENS) assertEquals(t, Svg.color(t).token);
  }

  @Test
  public void icons () {
    DrawingLayout l = layout("<row><icon name='moon' size='22' color='blue'/><icon name='no-such-icon'/><text>x</text></row>", 300);
    assertEquals(2, l.ops.size());
    assertEquals("blue", picture(l).current.toString());
    assertEquals(22, picture(l).width, .01f);
    assertEquals(22, texts(l).get(0).x, .01f);
    for (String n : new String[] {"circle-x", "bell-off", "accessibility", "arrow-down", "zoom-out"}) assertNotNull(n, Lucide.icon(n));
    assertNull(Lucide.icon("\":"));
    assertNull(Lucide.icon(""));
    assertNull(Lucide.icon(null));
  }

  @Test
  public void picturesDrawWhatTheContractNames () {
    String defs = "<defs><linearGradient id='g'><stop offset='0' stop-color='blue'/><stop offset='100%' stop-color='red' stop-opacity='.5'/></linearGradient>"
      + "<radialGradient id='r'><stop offset='0' stop-color='teal'/></radialGradient><clipPath id='c'><circle cx='5' cy='5' r='5'/></clipPath>"
      + "<marker id='m' viewBox='0 0 10 10' refX='5' refY='5' markerWidth='6' markerHeight='6' orient='auto'><path d='M0 0L10 5L0 10z'/></marker></defs>";
    DrawingLayout.Picture p = picture(layout("<svg viewBox='0 0 100 50'>" + defs + "<rect width='10' height='10' fill='url(#g)' clip-path='url(#c)'/><ellipse rx='4' ry='2' fill='url(#r)'/>"
      + "<polyline points='0 0 10 0 10 10' fill='none' stroke='blue' stroke-width='2' marker-start='url(#m)' marker-mid='url(#m)' marker-end='url(#m)'/>"
      + "<g transform='translate(5 5) rotate(90)'><text x='1' y='2'>a<tspan dy='3' font-weight='700'>b</tspan></text></g></svg>", 200));
    List<Svg.Item> i = p.svg.items;
    assertEquals(7, i.size());
    Svg.Shape rect = (Svg.Shape) i.get(0);
    assertEquals(2, rect.fill.gradient.stops.size());
    assertEquals("red/50", rect.fill.gradient.stops.get(1).color.toString());
    assertEquals(1, rect.clips.size());
    assertTrue(((Svg.Shape) i.get(1)).fill.gradient.radial);
    // The middle arrow head points half way between right and down.
    assertEquals(Math.cos(Math.toRadians(45)) * 1.2f, i.get(4).m[0], .01f);
    assertEquals("ab", ((Svg.Line) i.get(6)).text());
    assertEquals(3, ((Svg.Line) i.get(6)).runs.get(1).dy, .001f);
    assertEquals(2f, p.scale, 0);
  }

  @Test
  public void pathsOfEveryKind () {
    Svg.Shape s = (Svg.Shape) picture(layout("<svg viewBox='0 0 9 9'><path d='M1 1h2v2H1zm1-1c1 0 1 1 2 1S5 3 6 3q1 1 2 0t1 1A2 2 0 0110 9L1.5.5'/></svg>", 90)).svg.items.get(0);
    assertEquals(Svg.MOVE, s.ops[0]);
    assertEquals(Svg.CLOSE, s.ops[4]);
    for (float f : s.points) assertTrue(f >= -5 && f <= 15);
    assertEquals(.5f, s.points[s.points.length - 1], 0);
  }

  @Test
  public void theTitleAndWhatAScreenReaderSays () {
    Drawing d = Drawing.read("<title> Two \n words </title><col><text>**First.**</text><svg viewBox='0 0 9 9'><title>other</title><text>second</text></svg></col>", true);
    assertEquals("Two words", d.title);
    assertEquals("Two words. First. second", d.spoken());
    assertEquals("inside", Drawing.read("<svg viewBox='0 0 9 9'><title>inside</title><rect width='1' height='1'/></svg>", true).title);
    DrawingLayout l = layout("<title>nothing else</title><use href='#a'/>", 300);
    assertEquals("nothing else", shown(l));
    assertEquals("muted", texts(l).get(0).color.toString());
    assertTrue(Drawing.read("<title>nothing else</title>", false).isEmpty());
    assertSame(Drawing.of("<text>a</text>", true), Drawing.of("<text>a</text>", true));
  }

  @Test
  public void bothLanguagesAreDrawings () {
    for (String l : new String[] {"view", "svg", " View ", "view {x}", "SVG"}) assertTrue(l, Drawing.isLanguage(l));
    for (String l : new String[] {"", "viewer", "xml", "java", "vi"}) assertFalse(l, Drawing.isLanguage(l));
  }

  // ---------------------------------------------------------------------------------------------
  // Hostile and broken

  @Test
  public void nothingHostileGetsThrough () {
    assertEquals("ok", shown(layout("<script>alert('<text>x</text>')</script><style>text{fill:red}</style><text>ok</text>", 300)));
    assertEquals("&b;ok", shown(layout("<!DOCTYPE view [<!ENTITY a 'x'><!ENTITY b '&a;&a;&a;'>]><text>&b;ok</text>", 300)));
    assertEquals("ok", shown(layout("<?xml version='1.0'?><!-- <text>no</text> --><text onclick='x()'>ok</text>", 300)));
    DrawingLayout l = layout("<svg viewBox='0 0 9 9'><image href='https://example.org/a.png'/><use href='#a'/><foreignObject><rect width='2' height='2'/></foreignObject>"
      + "<a href='https://example.org'><rect width='1' height='1' fill='url(https://example.org/a)'/></a></svg>", 300);
    assertEquals(2, picture(l).svg.items.size());
    assertEquals("text", ((Svg.Shape) picture(l).svg.items.get(1)).fill.color.toString());
  }

  @Test
  public void brokenInputNeverFails () {
    for (String s : new String[] {"", "<", "<>", "</", "</>", "<text", "<text>", "</text>", "<col></row></col>", "<a<b<c", "<text a='>x</text>", "&#xFFFFFFFF;&#0;&#xD800;", "<svg/>", "<svg viewBox='a b c d'><rect/></svg>",
        "<svg viewBox='0 0 0 0'/>", "<svg viewBox='0 0 1e9 1'><rect width='1' height='1'/></svg>", "<grid cols='0'><text>a</text></grid>", "<grid cols='-3'/>", "<row><row><row></row>", "<text>\uD83D</text>",
        "<col w='NaN' h='Infinity' pad='1e99' gap='-5' r='NaN' grow='1e999'><text size='NaN'>a</text></col>", "<svg viewBox='0 0 9 9'><path d='M0 0 L1e38 NaN Q'/><circle r='1e30'/><rect width='NaN' height='1e999'/></svg>",
        "<svg viewBox='0 0 9 9'><g transform='scale(1e9) scale(1e9) scale(1e9) scale(1e9) scale(1e9)'><rect width='1' height='1'/></g></svg>", "<svg viewBox='0 0 9 9'><text>a</svg>"}) {
      for (boolean closed : new boolean[] {true, false}) {
        Drawing d = Drawing.read(s, closed);
        for (float w : new float[] {0, 1, 24, 280, 5000}) {
          DrawingLayout l = new DrawingLayout(d, w, 1, MEASURE);
          assertTrue(s, l.height >= 0 && l.height <= Drawing.MAX_HEIGHT && l.width <= Drawing.MAX_WIDTH);
          for (DrawingLayout.Op op : l.ops) assertTrue(s, Math.abs(op.x) < 1e9f && Math.abs(op.y) < 1e9f);
        }
      }
    }
    assertTrue(Drawing.read(null, true).isEmpty());
  }

  @Test
  public void theLimits () {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < 2000; i++) b.append("<box h='1' fill='red'/>");
    assertEquals(1500, layout(b.toString(), 300).ops.size());
    for (int deep : new int[] {23, 24, 30}) {
      StringBuilder n = new StringBuilder();
      for (int i = 1; i < deep; i++) n.append("<col>");
      n.append("<text>x</text>");
      for (int i = 1; i < deep; i++) n.append("</col>");
      assertEquals("nesting " + deep, deep <= 24 ? 1 : 0, layout(n + "<box/>", 300).ops.size());
    }
    String fits = "<text>in</text>", pad = new String(new char[100 * 1024 - fits.length() - 7]).replace('\0', 'x');
    assertEquals("in", shown(layout("<!--" + pad + "-->" + fits, 300)));
    assertEquals("", shown(layout("<!--" + pad + "xxxxxxxxxxxxxxx-->" + fits, 300)));
    assertEquals(3000, layout("<box h='2000' fill='red'/><box h='2000' fill='red'/>", 300).height, 0);
    assertEquals(3000, layout("<svg viewBox='0 0 1 1000'><rect width='1' height='9'/></svg>", 300).height, 0);
    StringBuilder path = new StringBuilder("<svg viewBox='0 0 9 9'><path d='M0 0");
    for (int i = 0; i < 33000; i++) path.append("h1");
    assertTrue(Drawing.read(path + "'/></svg>", true).isEmpty());
  }

  /** Each of these would take seconds or more if something in the reader or the layout were not linear. */
  @Test(timeout = 20000)
  public void hostileSizesAreQuick () {
    String[] units = {"<a ", "<!x>", "`<", "<mask>", "<text>`", "<grid>", "<row>", "<col h='100%'>", "&", "<text>1 2 3 4 </text>", "<svg viewBox='0 0 1 1'>", "**", "[", "<![", "<a x=\"", "<text>- "};
    for (String u : units) {
      StringBuilder b = new StringBuilder();
      while (b.length() < 100000) b.append(u);
      long start = System.nanoTime();
      for (boolean closed : new boolean[] {true, false}) new DrawingLayout(Drawing.read(b.toString(), closed), 320, 1, MEASURE);
      long ms = (System.nanoTime() - start) / 1000000;
      assertTrue(u + " took " + ms + " ms", ms < 1500);
    }
    // Every box stretches the one inside it.
    StringBuilder deep = new StringBuilder();
    for (int i = 0; i < 23; i++) deep.append(i % 2 == 0 ? "<grid cols='2'><text>a<br/>b</text>" : "<row><box grow='1'><text>a</text></box><col grow='1' h='100%'>");
    new DrawingLayout(Drawing.read(deep.toString(), true), 320, 1, MEASURE);
  }

  // ---------------------------------------------------------------------------------------------
  // While it is being written

  /** Cut at every character: never an error, never anything that is not in the whole, nothing that is there moves. */
  @Test
  public void whatIsDrawnStaysWhereItIsWhileTheRestIsWritten () {
    for (String source : allBlocks()) {
      for (float w : new float[] {320, 420}) {
        DrawingLayout whole = layout(source, w);
        float height = 0;
        int most = 0;
        for (int cut = 0; cut <= source.length(); cut++) {
          DrawingLayout l = new DrawingLayout(Drawing.read(source.substring(0, cut), false), w, 1, MEASURE);
          String at = source.substring(0, 40) + "… cut at " + cut + " in " + w;
          assertTrue(at + ": lower than before", l.height >= height - .01f);
          height = l.height;
          assertTrue(at + ": something went", l.ops.size() >= most - 1); // a style's end joins two runs
          most = Math.max(most, l.ops.size());
          for (DrawingLayout.Op op : l.ops) assertTrue(at + ": " + what(op) + " is not in the whole", stays(op, whole));
        }
        assertTrue(height > whole.height - 1);
      }
    }
  }

  private static String what (DrawingLayout.Op op) {
    return op instanceof DrawingLayout.Text ? "text " + ((DrawingLayout.Text) op).text : op instanceof DrawingLayout.Panel ? "box " + box((DrawingLayout.Panel) op) : "picture at " + op.y;
  }

  private static boolean stays (DrawingLayout.Op op, DrawingLayout whole) {
    for (DrawingLayout.Op o : whole.ops) {
      if (o.getClass() != op.getClass() || Math.abs(o.x - op.x) > .1f || Math.abs(o.y - op.y) > .1f) continue;
      if (op instanceof DrawingLayout.Text && ((DrawingLayout.Text) o).text.startsWith(((DrawingLayout.Text) op).text.trim())) return true;
      if (op instanceof DrawingLayout.Panel && Math.abs(((DrawingLayout.Panel) o).width - ((DrawingLayout.Panel) op).width) < .1f) return true;
      if (op instanceof DrawingLayout.Picture && ((DrawingLayout.Picture) o).height == ((DrawingLayout.Picture) op).height
        && ((DrawingLayout.Picture) o).svg.items.size() >= ((DrawingLayout.Picture) op).svg.items.size()) return true;
    }
    return false;
  }

  @Test
  public void aGridIsDrawnFromItsFirstCellWhereItsColumnsAreSure () {
    String two = "<grid cols='2' gap='10'><col pad='12' fill='card'><text>one two three four";
    DrawingLayout l = new DrawingLayout(Drawing.read(two, false), 340, 1, MEASURE);
    assertEquals("0,0 165", box(panels(l).get(0)).replaceAll("x.*", ""));
    assertEquals("one two three", shown(l).trim().replaceAll("\\s+", " "));
    // Three in the same room would each be narrow: a long word to come could make it two.
    assertEquals(0, new DrawingLayout(Drawing.read(two.replace("'2'", "'3'"), false), 340, 1, MEASURE).ops.size());
    // What stands in the middle of its cell would sink as the next cell grows.
    String centred = "<grid cols='2'><col justify='center'><text>a</text></col><col><text>one two three";
    assertEquals("a", shown(new DrawingLayout(Drawing.read(centred, false), 340, 1, MEASURE)).trim());
  }

  @Test
  public void everythingKnowsWhatItLiesOn () {
    List<DrawingLayout.Panel> p = panels(layout("<col><box h='9' fill='red/15'/><col pad='9' fill='card'><box h='9' fill='red/15'/></col><stack><box h='40' w='40' fill='blue'/><box h='9' w='9' fill='red/15'/></stack></col>", 300));
    StringBuilder b = new StringBuilder();
    for (DrawingLayout.Panel x : p) b.append(x.on == null ? '1' : '0');
    assertEquals("11010", b.toString());
    assertTrue(picture(layout("<svg viewBox='0 0 9 9'><rect width='9' height='9'/></svg>", 300)).on == null);
    assertFalse(picture(layout("<box fill='card'><svg viewBox='0 0 9 9'><rect width='9' height='9'/></svg></box>", 300)).on == null);
  }

  @Test
  public void cornersAreTheLooksUnlessTheBotChoseOtherwise () {
    List<DrawingLayout.Panel> p = panels(layout("<col fill='card' pad='12'><col r='14' pad='6' fill='blue/15'><box h='60' fill='red'/></col></col>"
      + "<box h='60' r='4' fill='red'/><box h='60' r='0' fill='red'/><box h='60' r='40' fill='red'/><box h='28' r='14' fill='red'/><box h='60' stroke='border'/>", 300));
    StringBuilder b = new StringBuilder();
    for (DrawingLayout.Panel x : p) b.append(x.card ? "card-" + Math.round(x.inset) : "r" + Math.round(x.radius)).append(' ');
    assertEquals("card-0 card-12 card-18 r4 r0 r30 r14 card-0 ", b.toString());
  }

  @Test
  public void aSmallSquareWithOneIconIsATile () {
    String icon = "<icon name='moon' color='blue'/>";
    for (String box : new String[] {"w='40' h='40' fill='blue/15'", "w='48' h='48' r='24' fill='blue'", "pad='8' r='12' fill='blue/15'"}) {
      DrawingLayout.Panel t = panels(layout("<row><box align='center' justify='center' " + box + ">" + icon + "</box></row>", 300)).get(0);
      assertTrue(box, t.tile);
      assertFalse(box, t.card);
      assertEquals("moon", t.icon);
    }
    for (String s : new String[] {"<box w='60' h='60' fill='blue'>" + icon + "</box>", "<box w='40' h='40' stroke='blue'>" + icon + "</box>", "<box w='40' h='40' fill='blue'><text>1</text></box>", "<box w='40' h='30' fill='blue'>" + icon + "</box>"})
      assertFalse(s, panels(layout("<row>" + s + "</row>", 300)).get(0).tile);
  }

  @Test
  public void anIconIsAsHeavyAsTheTextBesideIt () {
    assertTrue(picture(layout("<row><icon name='moon'/><text>**Moon** and</text></row>", 300)).bold);
    assertTrue(picture(layout("<row><icon name='moon'/><col><text weight='600'>Moon</text></col></row>", 300)).bold);
    assertFalse(picture(layout("<row><icon name='moon'/><text>a **moon**</text></row>", 300)).bold);
    assertEquals(new java.util.HashSet<>(java.util.Arrays.asList("moon", "sun")), Drawing.of("<icon name='Moon'/><icon name='sun'/><icon name='nothing-of-it'/>", true).icons);
  }

  @Test
  public void aPictureKeepsItsRoomFromItsFirstTag () {
    DrawingLayout l = new DrawingLayout(Drawing.read("<svg viewBox='0 0 300 100'><rect width='10' height='10'/><circle r='5", false), 300, 1, MEASURE);
    assertEquals(100, l.height, 0);
    assertEquals(1, picture(l).svg.items.size());
    // A colour that is not written yet would change under the eyes.
    assertEquals(0, picture(new DrawingLayout(Drawing.read("<svg viewBox='0 0 300 100'><rect width='10' height='10' fill='url(#g)'/>", false), 300, 1, MEASURE)).svg.items.size());
  }

  @Test
  public void aTextThatIsBeingWrittenShowsWholeWordsWithoutMarks () {
    assertEquals("a **bold**", Drawing.complete("a **bold wor"));
    assertEquals("a", Drawing.complete("a **bo"));
    assertEquals("a `b`", Drawing.complete("a `b c"));
    assertEquals("see", Drawing.complete("see [the page](https://exam"));
    assertEquals("a **b** c", Drawing.complete("a **b** c d"));
    assertEquals("2 * b", Drawing.complete("2 * b x"));
    assertEquals("about", Drawing.complete("about 20 mill"));
    assertEquals("about 20 million", Drawing.complete("about 20 million x"));
    assertEquals("it is", Drawing.complete("it is 22 750 r"));
    assertEquals("in 1960", Drawing.complete("in 1960\nx"));
  }
}

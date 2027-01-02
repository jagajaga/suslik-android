package me.jagajaga.suslik.core;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Pattern;

/**
 * One line between the rows of a settings card. Inside a Deep glass card the rows paint nothing and the translucent
 * card under them shows (GlassPages.tagRow); the separator row (TYPE_SEPARATOR, 1 dp tall around its 0.5 dp line) used
 * to paint the theme's opaque filling over its whole height, a pale band beside the line that read as a second line on
 * every settings page. Read from the sources (run from sus/):
 *
 * <ul>
 * <li>the card's separator row is a SeparatorView with its filling on;</li>
 * <li>GlassPages.tagRow marks a SeparatorView row of a card, as it marks the other rows' backgrounds;</li>
 * <li>SeparatorView skips that filling when it is so marked and the cards are drawn (unless a caller forced a colour),
 * and paints no other background.</li>
 * </ul>
 */
public class CardSeparatorGuardTest {
  static final Path HOLDER = UpstreamPromosGuardTest.TGX.resolve("ui/SettingHolder.java");
  static final Path SEPARATOR = UpstreamPromosGuardTest.TGX.resolve("widget/SeparatorView.java");
  static final Path PAGES = Paths.get("../app/src/main/java/me/jagajaga/suslik/ui/glass/GlassPages.kt");

  @Test
  public void theCardsSeparatorRowIsASeparatorViewWithItsFilling () {
    String code = UpstreamPromosGuardTest.code(HOLDER);
    int at = code.indexOf("case ListItem.TYPE_SEPARATOR: {\n        int height");
    assertTrue("SettingHolder builds TYPE_SEPARATOR rows", at >= 0);
    String row = code.substring(at, code.indexOf("return new SettingHolder(view);", at));
    assertTrue("the separator row is a SeparatorView", row.contains("new SeparatorView(context)"));
    assertTrue("with its filling on (what this guard is about)", row.contains("view.setUseFilling();"));
    assertTrue("and no background of its own", !row.contains("setBackground") && !row.contains("ViewSupport.setThemedBackground"));
  }

  @Test
  public void aCardMarksItsSeparatorRowsClear () {
    String code = UpstreamPromosGuardTest.code(PAGES);
    int at = code.indexOf("fun tagRow(view: View) {");
    assertTrue("GlassPages.tagRow marks a card's rows", at >= 0);
    String body = code.substring(at, code.indexOf("\n  }\n", at));
    assertTrue("tagRow marks a SeparatorView row clear, as it does the rows' backgrounds",
      Pattern.compile("\\n    if \\(view is org\\.thunderdog\\.challegram\\.widget\\.SeparatorView\\) \\{ view\\.suslikClear = true;").matcher(body).find());
    assertTrue("and hides it in a drawn card: the gap between two rows (or One UI's hairline) is the card's",
      body.contains("view.suslikClear = true; view.visibility = if (cardsOn()) View.INVISIBLE else View.VISIBLE }"));
  }

  @Test
  public void theSeparatorPaintsNoBandInsideGlassCards () {
    String code = UpstreamPromosGuardTest.code(SEPARATOR);
    String draw = code.substring(code.indexOf("protected void onDraw (Canvas c)"));
    draw = draw.substring(0, draw.indexOf("\n  }\n"));
    assertTrue("SeparatorView draws its filling only off a drawn Deep glass card",
      Pattern.compile("if \\(useFilling && \\(forcedFillingColor != 0 \\|\\| !suslikClear \\|\\| !me\\.jagajaga\\.suslik\\.ui\\.glass\\.GlassPages\\.cardsOn\\(\\)\\)\\) \\{\\s*c\\.drawColor\\(").matcher(draw).find());
    assertTrue("and paints no other background in its draw", draw.split("drawColor\\(|drawRect\\(0, 0", -1).length == 2);
    assertTrue("and no background drawable of its own", !code.contains("setBackground"));
  }
}

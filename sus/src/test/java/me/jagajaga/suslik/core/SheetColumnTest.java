/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The bottom sheets' width (SheetColumn, the app's SheetWidth): at most 720 dp and centred on a wide screen, the full
 * width on a phone; and every sheet the app shows in a popup is either capped or listed here with why it is not.
 */
// feature: look.glass
public class SheetColumnTest {
  static final Path APP = Paths.get("../app/src/main/java");

  @Test public void aWideScreensSheetIsAtMostTheColumn () {
    // 2560 x 1600 at 320 dpi (density 2), either way round: the 720 dp column (1440 px), not the 2,560 px band
    assertEquals(1440, SheetColumn.width(2560, 2f));
    assertEquals(1440, SheetColumn.width(1600, 2f));
    // a phone held sideways (2400 px at 420 dpi) is wide enough too
    assertEquals(1890, SheetColumn.width(2400, 2.625f));
  }

  @Test public void aPhonesSheetSpansTheScreen () {
    assertEquals(SheetColumn.FULL, SheetColumn.width(1080, 2.625f));
    assertEquals(SheetColumn.FULL, SheetColumn.width(720, 2f));
    assertEquals(SheetColumn.FULL, SheetColumn.width(1440, 3.5f));
    // the column and both glass margins must fit: 736 dp is still the full width, a pixel more is not
    assertEquals(SheetColumn.FULL, SheetColumn.width(1472, 2f));
    assertEquals(1440, SheetColumn.width(1473, 2f));
  }

  static String read (Path p) throws IOException {
    return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
  }

  @Test public void theMarginIsTheGlassSheets () throws IOException {
    assertTrue("SheetColumn.MARGIN_DP is Glass.SHEET_MARGIN_DP",
      read(APP.resolve("me/jagajaga/suslik/ui/glass/Glass.kt")).contains("const val SHEET_MARGIN_DP = " + (int) SheetColumn.MARGIN_DP + "f"));
  }

  /** Sheets shown in a popup that keep the full width, and why (a new one must be capped or added here). */
  static final Map<String, String> FULL_WIDTH = new LinkedHashMap<>();
  static {
    FULL_WIDTH.put("PreviewLayout.java", "an embedded media preview, as wide as its video");
    FULL_WIDTH.put("StickerSetWrap.java", "the sticker grid's columns come from the screen width");
    FULL_WIDTH.put("ChatFolderIconSelector.java", "its height is worked out from the screen width per icon column");
    FULL_WIDTH.put("BottomSheetViewController.java", "a full-screen pager the user drags up, not a card");
    FULL_WIDTH.put("ShareController.java", "a full-screen chat grid the user drags up, not a card");
    FULL_WIDTH.put("SusDraftVersions.kt", "already its own 560 dp card, centred");
  }

  @Test public void everySheetIsCappedOrListed () throws IOException {
    String popup = read(APP.resolve("org/thunderdog/challegram/widget/PopupLayout.java"));
    assertTrue("the popup fits a capped sheet before it measures",
      popup.contains("if (me.jagajaga.suslik.ui.glass.SheetWidth.capped(boundView)) {")
        && popup.contains("me.jagajaga.suslik.ui.glass.SheetWidth.fit(boundView, MeasureSpec.getSize(widthMeasureSpec));"));
    String options = read(APP.resolve("org/thunderdog/challegram/navigation/OptionsLayout.java"));
    assertTrue("every option sheet is capped", options.contains("me.jagajaga.suslik.ui.glass.SheetWidth.cap(this);"));
    assertTrue("its text is measured in the capped width", options.contains("SheetWidth.content(width)")
      && options.contains("textView.getCurrentHeight(me.jagajaga.suslik.ui.glass.SheetWidth.content("));
    String sheet = read(APP.resolve("me/jagajaga/suslik/ui/glass/SheetWidth.kt"));
    assertTrue("the sheet's width is SheetColumn's", sheet.contains("fun width(parentWidth: Int, density: Float): Int = SheetColumn.width(parentWidth, density)")
      && sheet.contains("val width = width(parentWidth, Screen.density())"));
    Set<String> callers = new TreeSet<>();
    List<Path> files;
    try (Stream<Path> s = Files.walk(APP)) {
      files = s.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".kt")).collect(Collectors.toList());
    }
    for (Path f : files) {
      String text = read(f);
      boolean shows = false;
      for (String line : text.split("\n")) {
        String t = line.trim();
        if (t.contains(".showSimplePopupView(") && !t.startsWith("//") && !t.startsWith("*") && !t.contains("*/")) shows = true;
      }
      if (!shows) continue;
      String name = f.getFileName().toString();
      callers.add(name);
      assertTrue(name + " shows a sheet in a popup: cap it (SheetWidth.cap) or list it in FULL_WIDTH with why",
        text.contains("SheetWidth.cap(") || FULL_WIDTH.containsKey(name));
    }
    for (String name : FULL_WIDTH.keySet()) assertTrue(name + " is listed but shows no sheet", callers.contains(name));
    assertTrue(callers.toString(), callers.size() >= 12);
  }
}

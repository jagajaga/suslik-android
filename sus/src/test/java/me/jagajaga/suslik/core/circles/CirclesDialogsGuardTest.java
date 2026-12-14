/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The circles and Connected Susliks screens (app/…/circles) open their dialogs only through the app's shared ones:
 * SusList's option sheet (choose, confirm, showOptions: the signing sheet), its pick sheets (pickOne, pickMany) and
 * SusCirclesBase's one input dialog (ask). None builds a sheet of its own (showSettings, a SettingsWrapBuilder, a
 * PopupLayout, an AlertDialog), and the pick sheets' drawn rows are described for TalkBack and the UI dump: each
 * option says its name as a radio button or check box, checked or not, and the question on top says itself.
 * Read from the sources (run from sus/).
 */
// feature: peers.pair, circles.edit
public class CirclesDialogsGuardTest {
  static final Path DIR = Paths.get("../app/src/main/java/me/jagajaga/suslik/circles");
  static final Path LIST = Paths.get("../app/src/main/java/me/jagajaga/suslik/settings/SusList.kt");

  static final String[] OWN_SHEETS = {"showSettings(", "SettingsWrapBuilder", "PopupLayout", "AlertDialog", "openAlert(", "openInputAlert("};

  static String read (Path p) throws IOException {
    return CirclesScreensGuardTest.code(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
  }

  static int count (String s, String what) {
    return s.split(java.util.regex.Pattern.quote(what), -1).length - 1;
  }

  @Test public void circlesScreensOpenOnlyTheSharedDialogs () throws IOException {
    List<String> bad = new ArrayList<>();
    int files = 0;
    try (Stream<Path> s = Files.list(DIR)) {
      for (Path p : (Iterable<Path>) s.sorted()::iterator) {
        if (!p.toString().endsWith(".kt") && !p.toString().endsWith(".java")) continue;
        files++;
        String c = read(p);
        String name = p.getFileName().toString();
        for (String own : OWN_SHEETS) {
          int n = count(c, own);
          // SusCirclesBase.ask is the one input dialog (Telegram X's, made glass by GlassDialogs)
          if (own.equals("openInputAlert(") && name.equals("SusCirclesBase.kt")) n -= 1;
          if (n > 0) bad.add(name + ": " + own);
        }
      }
    }
    assertTrue("the circles screens are there", files > 10);
    assertEquals("a circles screen builds its own dialog instead of SusList's choose/confirm/pickOne/pickMany or ask", List.of(), bad);
    assertEquals("SusCirclesBase.ask is its one input dialog", 1, count(read(DIR.resolve("SusCirclesBase.kt")), "openInputAlert("));
  }

  @Test public void thePickSheetsRowsAreDescribed () throws IOException {
    String l = read(LIST);
    for (String[] f : new String[][] {{"fun pickOne(", "radio = true"}, {"fun pickMany(", "radio = false"}}) {
      int at = l.indexOf(f[0]);
      assertTrue(f[0] + " is SusList's", at >= 0);
      String body = l.substring(at, l.indexOf("\n  }\n", at));
      assertTrue(f[0] + " describes each option row", body.contains(".setSettingProcessor { item, view, _ -> describeOption(view, item.string.toString(), " + f[1] + ") }"));
      assertTrue(f[0] + " describes its question", body.contains("describeHeader("));
    }
    int at = l.indexOf("private fun describeOption(");
    String d = l.substring(at, l.indexOf("\n  }\n", at));
    assertTrue("an option says its name", d.contains("view.contentDescription = label"));
    assertTrue("as a radio button or a check box", d.contains("android.widget.RadioButton::class.java") && d.contains("android.widget.CheckBox::class.java"));
    assertTrue("checked or not, from its mark", d.contains("info.isCheckable = true") && d.contains("is org.thunderdog.challegram.widget.RadioView -> mark.isChecked")
      && d.contains("is org.thunderdog.challegram.widget.CheckBoxView -> mark.isChecked"));
    at = l.indexOf("private fun describeHeader(");
    assertTrue("the question says itself", l.substring(at, l.indexOf("\n  }\n", at)).contains("view.contentDescription = title"));
  }

  @Test public void whoseSuslikIsPickedOnTheSharedSheet () throws IOException {
    String base = read(DIR.resolve("SusPeersBase.kt"));
    int at = base.indexOf("protected fun pickPerson(");
    assertTrue(base.substring(at, base.indexOf("\n  }\n", at)).contains("pickOne(s(SusStrings.PEER_PICK_PERSON), titles, -1)"));
  }
}

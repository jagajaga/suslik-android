package me.jagajaga.suslik.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * No calls in Suslik (owner, 2026-11-16): every place Telegram X offers a voice or video call asks SusCalls.offered()
 * (false) first. Fails when a call entry point is added, or an existing one loses its check: a call button, a "Call"
 * menu item, the Calls tab or its button, calls privacy, call notification settings.
 */
public class CallEntryPointsTest {
  private static final Path APP = Paths.get("..", "app", "src", "main", "java");
  private static final String GATE = "SusCalls.offered()";
  /** How many lines above an entry point its check may be. */
  private static final int REACH = 4;

  /** What offers a call: adding a call button or menu item, making the Calls tab, opening calls privacy. */
  private static final Pattern ENTRY = Pattern.compile(
    "addButton\\([^)]*R\\.id\\.menu_btn_call\\b"
      + "|ids\\.append\\(R\\.id\\.btn_(phone_call|messageCall|messageCallContact|telegram_call|calls)\\)"
      + "|new int\\[\\] ?\\{[^}]*R\\.id\\.btn_telegram_call"
      + "|new CallListController\\("
      + "|R\\.id\\.btn_float_call, R\\.drawable"
      + "|viewId == R\\.id\\.btn_calls\\b|id == R\\.id\\.btn_float_call\\b"
      + "|new ListItem\\([^)]*R\\.string\\.VoiceCalls"
      + "|new TdApi\\.UserPrivacySettingAllowCalls\\(\\)\\)"
      + "|privacySettings\\) \\{");

  @Test
  public void callsAreOfferedNowhere () {
    assertFalse(SusCalls.offered());
  }

  @Test
  public void everyCallEntryPointAsksFirst () throws IOException {
    List<String> open = new ArrayList<>();
    int checked = 0;
    try (Stream<Path> files = Files.walk(APP)) {
      for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".kt"))::iterator) {
        String name = f.getFileName().toString();
        // The call screens themselves (reachable only through an entry point) are not entry points.
        if (name.equals("CallController.java") || name.equals("CallListController.java") || name.equals("CallManager.java")) continue;
        List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
          if (!ENTRY.matcher(lines.get(i)).find()) continue;
          if (lines.get(i).contains("privacySettings) {") && !name.equals("SettingsPrivacyController.java")) continue;
          checked++;
          boolean gated = false;
          for (int k = Math.max(0, i - REACH); k <= Math.min(lines.size() - 1, i + (lines.get(i).contains("privacySettings) {") ? 1 : 0)); k++) {
            if (lines.get(k).contains(GATE)) gated = true;
          }
          if (!gated) open.add(APP.relativize(f) + ":" + (i + 1) + ": " + lines.get(i).trim());
        }
      }
    }
    assertTrue("call entry points without " + GATE + ":\n" + String.join("\n", open), open.isEmpty());
    // The ones known today: the profile button, phone/preview/message menus, Telegram call, the tab and its button,
    // the drawer, two notification sections, privacy (list and link).
    assertTrue("found only " + checked + " call entry points: the guard no longer sees them", checked >= 12);
  }
}

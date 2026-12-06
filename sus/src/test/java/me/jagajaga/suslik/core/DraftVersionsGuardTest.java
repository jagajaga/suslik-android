package me.jagajaga.suslik.core;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Two versions of a draft have one bar and one sheet (std drafts2 design, should-fix 10: no new strip above the
 * composer): the bar's line is drawn only by the comments tray's row, and the Compare sheet is opened only from that
 * row (and, with the owner's other answer to question 1, when the chat opens). Read from the sources (run from sus/).
 */
public class DraftVersionsGuardTest {
  private static final Path APP = Paths.get("../app/src/main/java");

  private static List<String> filesUsing (String token) throws IOException {
    assertTrue("run from sus/", Files.isDirectory(APP));
    List<String> out = new ArrayList<>();
    try (Stream<Path> s = Files.walk(APP)) {
      for (Path p : s.filter(f -> f.toString().endsWith(".kt") || f.toString().endsWith(".java")).sorted().collect(Collectors.toList())) {
        String code = LocalTimeGuardTest.code(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
        if (code.contains(token)) out.add(p.getFileName().toString());
      }
    }
    return out;
  }

  @Test public void theBarIsTheTraysRowAlone () throws IOException {
    assertEquals(List.of("SusCommentsTray.kt"), filesUsing("DraftVersions.barLine("));
    assertEquals(List.of("SusCommentsTray.kt"), filesUsing("DraftVersions.CHIP"));
  }

  @Test public void theSheetIsOpenedFromTheTrayOnly () throws IOException {
    assertEquals(List.of("SusCommentsTray.kt", "MessagesController.java"), filesUsing("SusDraftVersions.show("));
    assertEquals("one sheet", List.of("SusDraftVersions.kt"), filesUsing("ResolveDraftConflict("));
  }
}

package me.jagajaga.suslik.core;

import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.Test;

/**
 * Pressing Archive on the organiser's review never waits for the network (owner, 2.1.101: "When I press archive, it
 * must be async"): the review closes in archive() itself, not in the call's answer, and the chat list's line is shown
 * before the call goes. Reads the app's code (run from sus/, as CI does).
 */
public class OrganiserArchiveAtOnceTest {
  private static final Path UI = Paths.get("..", "app", "src", "main", "java", "me", "jagajaga", "suslik", "ui");

  private static String read (String file) throws IOException {
    Path p = UI.resolve(file);
    assertTrue("run from sus/: " + p.toAbsolutePath(), Files.isRegularFile(p));
    return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
  }

  /** The body of `fun name(`, its braces matched. */
  static String body (String src, String name) {
    int at = src.indexOf("fun " + name + "(");
    assertTrue("no fun " + name, at >= 0);
    int open = src.indexOf('{', at), depth = 0;
    for (int i = open; i < src.length(); i++) {
      char c = src.charAt(i);
      if (c == '{') depth++;
      else if (c == '}' && --depth == 0) return src.substring(open + 1, i);
    }
    throw new AssertionError("unbalanced fun " + name);
  }

  /** How deep in braces [needle] is within [body] (0: the function's own level), or -1 when it is not there. */
  static int depth (String body, String needle) {
    int at = body.indexOf(needle);
    if (at < 0) return -1;
    int d = 0;
    for (int i = 0; i < at; i++) {
      if (body.charAt(i) == '{') d++;
      else if (body.charAt(i) == '}') d--;
    }
    return d;
  }

  @Test
  public void theReviewClosesWithoutWaitingForTheServer () throws IOException {
    String archive = body(read("SusOrganiserController.kt"), "archive");
    int approve = archive.indexOf("SusChatOrganiser.approve(");
    assertTrue("archive() approves through SusChatOrganiser.approve", approve >= 0);
    assertTrue("the review closes in archive() itself, not in a callback that waits for the answer:\n" + archive,
      depth(archive, "navigateBack()") == 0);
    assertTrue("nothing in archive() waits for an answer (no callback)", depth(archive.substring(approve), "->") == -1);
  }

  @Test
  public void theLineShowsBeforeTheCallGoes () throws IOException {
    String approve = body(read("SusChatOrganiser.kt"), "approve");
    int shown = approve.indexOf("SusEngine.setOrganiser(shown)");
    int call = approve.indexOf("move(c, SusFunctions.OrganiserArchive(ids.toLongArray(), false, carryOn, SusOrganiser.APPROVE");
    assertTrue("the \"Archiving n chats…\" view is applied", shown >= 0 && approve.contains("SusOrganiser.approving("));
    assertTrue("before the call goes", call > shown);
    assertTrue("the chats it archives are the preview's minus the kept ones", approve.contains("SusOrganiser.archivingIds(before.offer(), exclude)"));
    assertTrue("a second press starts nothing", approve.indexOf("if (approving) return") >= 0 && approve.indexOf("if (approving) return") < call);
  }

  /** Undo after Archive brings the chats back on screen at once too (the engine's hold), not when the server answers. */
  @Test
  public void undoMovesTheChatsBackAtOnce () throws IOException {
    String undo = body(read("SusChatOrganiser.kt"), "undoJob");
    assertTrue(undo, undo.contains("SusFunctions.OrganiserArchive(LongArray(0), true, false, SusOrganiser.UNDO"));
    String retry = body(read("SusChatOrganiser.kt"), "retry");
    assertTrue("Try again carries the same approval on", retry.contains("approve(c, emptyList(), a.count, true)"));
  }
}

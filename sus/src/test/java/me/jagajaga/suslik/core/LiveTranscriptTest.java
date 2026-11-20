package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The live transcript's segmenting and the stitching across recognizer restarts (LiveTranscript). */
public class LiveTranscriptTest {
  private final List<LiveTranscript.Segment> out = new ArrayList<>();
  private final LiveTranscript t = new LiveTranscript("room", out::add);

  private List<String> texts () {
    List<String> l = new ArrayList<>();
    for (LiveTranscript.Segment s : out) l.add(s.text);
    return l;
  }

  @Test
  public void finalsCloseTogetherMergeAndGoOutAfterAPause () {
    t.fin("Let's start with the budget.", 1.0, 3.0, "en");
    t.fin("We have two million.", 3.8, 5.5, "en");
    t.tick(6.5);
    assertTrue("held while within 1.5 s", out.isEmpty());
    assertEquals("Let's start with the budget. We have two million.", t.heldText());
    t.tick(7.1);
    assertEquals(Arrays.asList("Let's start with the budget. We have two million."), texts());
    assertEquals(1.0, out.get(0).t0, 0.001);
    assertEquals(5.5, out.get(0).t1, 0.001);
    assertEquals("room", out.get(0).speaker);
    assertEquals("en", out.get(0).lang);
  }

  @Test
  public void aPauseLongerThanTheGapStartsANewSegment () {
    t.fin("First point.", 1, 2, "en");
    t.fin("Second point after a pause.", 4, 6, "en");
    t.finish(7);
    assertEquals(Arrays.asList("First point.", "Second point after a pause."), texts());
  }

  @Test
  public void mergedSegmentsStayUnder400Chars () {
    String sentence = "This sentence is about forty-five characters.";
    double at = 0;
    for (int i = 0; i < 20; i++) {
      t.fin(sentence, at, at + 2, "en");
      at += 2.5;
    }
    t.finish(at + 5);
    assertTrue(out.size() >= 3);
    for (LiveTranscript.Segment s : out) assertTrue(s.text.length() + " chars", s.text.length() <= LiveTranscript.MAX_CHARS);
    assertEquals(20 * sentence.length() + 19, String.join(" ", texts()).length());
    for (int i = 1; i < out.size(); i++) assertTrue("in order", out.get(i).t0 >= out.get(i - 1).t1 - 0.001);
  }

  @Test
  public void oneLongFinalIsSplitAtSentenceEnds () {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < 12; i++) b.append("Sentence number ").append(i).append(" goes on for a while here. ");
    t.fin(b.toString(), 0, 60, "en");
    t.finish(70);
    assertTrue(out.size() >= 2);
    for (LiveTranscript.Segment s : out) {
      assertTrue(s.text.length() <= LiveTranscript.MAX_CHARS);
      assertTrue("cut after a sentence: " + s.text, s.text.endsWith("."));
    }
    assertEquals(0, out.get(0).t0, 0.001);
    assertEquals(60, out.get(out.size() - 1).t1, 0.001);
    for (int i = 1; i < out.size(); i++) assertEquals("pieces meet", out.get(i - 1).t1, out.get(i).t0, 0.001);
  }

  @Test
  public void aLanguageChangeStartsANewSegment () {
    t.fin("Hello everyone.", 0, 1, "en");
    t.fin("Привет всем.", 1.2, 2, "ru");
    t.finish(5);
    assertEquals(Arrays.asList("Hello everyone.", "Привет всем."), texts());
    assertEquals("ru", out.get(1).lang);
  }

  @Test
  public void aRestartKeepsTheUnfinishedUtteranceAndDropsTheRepeatedWords () {
    t.fin("The pilot costs forty thousand.", 0, 3, "ru");
    t.partial("Payment is due in", 6);
    // The recognizer session ends mid-utterance; the next one gets the last second again and hears it whole.
    t.restarted(0);
    t.fin("due in December, upfront.", 6.2, 8, "ru");
    t.finish(12);
    assertEquals(Arrays.asList("The pilot costs forty thousand. Payment is due in December, upfront."), texts());
    assertEquals(1, t.restarts());
    assertEquals(0, t.gapSeconds(), 0.001);
  }

  @Test
  public void stitchingIgnoresCaseAndPunctuationAndNeedsARealOverlap () {
    List<String> before = Arrays.asList("we", "need", "the", "budget,");
    assertEquals("by Friday", LiveTranscript.stitch(before, "The Budget by Friday"));
    assertEquals("by Friday", LiveTranscript.stitch(before, "budget by Friday")); // one long word repeated
    assertEquals("at the plan", LiveTranscript.stitch(Arrays.asList("look", "at"), "at the plan"));
    // A short single word is not taken as an overlap (it is likely said again).
    assertEquals("a new idea", LiveTranscript.stitch(Arrays.asList("is", "a"), "a new idea"));
    assertEquals("nothing in common", LiveTranscript.stitch(before, "nothing in common"));
    assertEquals("", LiveTranscript.stitch(before, "the budget"));
  }

  @Test
  public void onlyTheFirstFinalAfterARestartIsStitched () {
    t.fin("we need the budget", 0, 2, "en");
    t.restarted(0.4);
    t.fin("the budget by Friday", 2.5, 4, "en");
    t.fin("the budget again", 4.2, 5, "en"); // said again on purpose: kept
    t.finish(9);
    assertEquals(Arrays.asList("we need the budget by Friday the budget again"), texts());
    assertEquals(0.4, t.gapSeconds(), 0.001);
  }

  @Test
  public void aRestartWithNothingPendingChangesNothing () {
    t.fin("one two three", 0, 1, "en");
    t.restarted(0);
    t.fin("four five six", 1.2, 2, "en");
    t.finish(4);
    assertEquals(Arrays.asList("one two three four five six"), texts());
  }

  @Test
  public void finishSendsTheHeldTextAndTheLastPartial () {
    t.fin("Thanks everyone.", 0, 1, "en");
    t.partial("See you on", 2);
    t.finish(3);
    assertEquals(Arrays.asList("Thanks everyone. See you on"), texts());
    assertEquals("", t.partialText());
  }

  @Test
  public void emptyAndBlankResultsAreDropped () {
    t.fin("  ", 0, 1, "en");
    t.fin(null, 1, 2, "en");
    t.finish(5);
    assertTrue(out.isEmpty());
  }

  @Test
  public void clockAndLineLabels () {
    assertEquals("00:05", LiveText.clock(5));
    assertEquals("12:34", LiveText.clock(754.9));
    assertEquals("1:02:05", LiveText.clock(3725));
    assertEquals("03:12", LiveText.label(192, "room", false));
    assertEquals("03:12 · Them", LiveText.label(192, "them", false));
    assertEquals("03:12 · Вы", LiveText.label(192, "me", true));
    assertEquals("$40k upfront for three months; then $12k a month.", LiveText.answerText("$40k upfront for three months [00:31]; then $12k a month [00:49]."));
  }
}

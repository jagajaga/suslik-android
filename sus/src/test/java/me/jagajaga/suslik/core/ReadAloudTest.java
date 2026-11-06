package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ReadAloudTest {
  private static final ReadAloud.Key A = new ReadAloud.Key(7, 12);
  private static final ReadAloud.Key B = new ReadAloud.Key(7, 15);

  @Test
  public void tapStartsThenPausesThenResumes () {
    ReadAloud r = new ReadAloud();
    assertEquals(ReadAloud.Action.START, r.tap(A, ReadAloud.Engine.ELEVEN, true));
    assertEquals(ReadAloud.Phase.LOADING, r.phaseOf(A));
    assertEquals(ReadAloud.Engine.ELEVEN, r.engine());
    r.playing(A);
    assertEquals(ReadAloud.Phase.PLAYING, r.phaseOf(A));
    assertEquals(ReadAloud.Action.PAUSE, r.tap(A, ReadAloud.Engine.ELEVEN, true));
    assertEquals(ReadAloud.Phase.PAUSED, r.phaseOf(A));
    assertEquals(ReadAloud.Action.RESUME, r.tap(A, ReadAloud.Engine.ELEVEN, true));
    assertEquals(ReadAloud.Phase.PLAYING, r.phaseOf(A));
    assertEquals(ReadAloud.Phase.IDLE, r.phaseOf(B));
  }

  @Test
  public void anotherAnswerStopsTheFirst () {
    ReadAloud r = new ReadAloud();
    r.tap(A, ReadAloud.Engine.ELEVEN, true);
    r.playing(A);
    assertEquals(ReadAloud.Action.STOP_AND_START, r.tap(B, ReadAloud.Engine.ELEVEN, true));
    assertEquals(ReadAloud.Phase.IDLE, r.phaseOf(A));
    assertEquals(ReadAloud.Phase.LOADING, r.phaseOf(B));
    // A's player reporting late changes nothing.
    r.playing(A);
    assertFalse(r.done(A));
    assertEquals(ReadAloud.Action.NONE, r.failed(A, ReadAloud.Engine.ELEVEN));
    assertEquals(ReadAloud.Phase.LOADING, r.phaseOf(B));
  }

  @Test
  public void longPressStopsAndATapWhileLoadingCancels () {
    ReadAloud r = new ReadAloud();
    r.tap(A, ReadAloud.Engine.ELEVEN, true);
    assertEquals(ReadAloud.Action.STOP, r.tap(A, ReadAloud.Engine.ELEVEN, true));
    assertEquals(ReadAloud.Phase.IDLE, r.phaseOf(A));
    r.tap(A, ReadAloud.Engine.ELEVEN, true);
    r.playing(A);
    r.tap(A, ReadAloud.Engine.ELEVEN, true); // paused
    assertEquals(ReadAloud.Action.NONE, r.stop(B));
    assertEquals(ReadAloud.Action.STOP, r.stop(A));
    assertEquals(ReadAloud.Phase.IDLE, r.phaseOf(A));
    assertEquals(ReadAloud.Action.NONE, r.stop(A));
  }

  @Test
  public void elevenFailingBeforeAudioFallsBackToThePhone () {
    ReadAloud r = new ReadAloud();
    r.tap(A, ReadAloud.Engine.ELEVEN, true);
    assertEquals(ReadAloud.Action.FALLBACK, r.failed(A, ReadAloud.Engine.ELEVEN));
    assertEquals(ReadAloud.Engine.PHONE, r.engine());
    assertEquals(ReadAloud.Phase.LOADING, r.phaseOf(A));
    r.playing(A);
    // The phone voice failing too: stop, no loop.
    assertEquals(ReadAloud.Action.STOP, r.failed(A, ReadAloud.Engine.PHONE));
    assertEquals(ReadAloud.Phase.IDLE, r.phaseOf(A));
  }

  @Test
  public void elevenFailingMidwayStops () {
    ReadAloud r = new ReadAloud();
    r.tap(A, ReadAloud.Engine.ELEVEN, true);
    r.playing(A);
    assertEquals(ReadAloud.Action.STOP, r.failed(A, ReadAloud.Engine.ELEVEN));
    assertEquals(ReadAloud.Phase.IDLE, r.phaseOf(A));
  }

  @Test
  public void offlineOrPhoneChosenUsesThePhoneVoice () {
    ReadAloud r = new ReadAloud();
    r.tap(A, ReadAloud.Engine.ELEVEN, false);
    assertEquals(ReadAloud.Engine.PHONE, r.engine());
    r.tap(B, ReadAloud.Engine.PHONE, true);
    assertEquals(ReadAloud.Engine.PHONE, r.engine());
    r.tap(A, ReadAloud.Engine.ELEVEN, true);
    assertEquals(ReadAloud.Engine.ELEVEN, r.engine());
  }

  @Test
  public void progressDoneAndInterruptions () {
    ReadAloud r = new ReadAloud();
    r.tap(A, ReadAloud.Engine.ELEVEN, true);
    r.playing(A);
    r.progress(A, 0.4f);
    assertEquals(0.4f, r.progress(), 1e-6);
    r.progress(A, 3f);
    assertEquals(1f, r.progress(), 1e-6);
    assertEquals(ReadAloud.Action.PAUSE, r.interrupted());
    assertEquals(ReadAloud.Phase.PAUSED, r.phaseOf(A));
    assertEquals(ReadAloud.Action.NONE, r.interrupted());
    assertTrue(r.done(A));
    assertEquals(ReadAloud.Phase.IDLE, r.phaseOf(A));
    assertEquals(0f, r.progress(), 1e-6);
    assertTrue(ReadAloud.isLimit("tts_day_limit"));
    assertFalse(ReadAloud.isLimit("tts_key"));
  }
}

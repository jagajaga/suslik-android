package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** When another device's draft may replace the composer's text: never while he is typing here (owner, 2026-11-18). */
public class ComposerSyncTest {
  @Test
  public void anUnfocusedComposerAlwaysShowsTheNewestDraft () {
    assertTrue(ComposerSync.mayReplace(false, 1_000, 1_100, false));
    assertTrue(ComposerSync.mayReplace(false, 1_000, 1_100, true));
  }

  @Test
  public void aFocusedComposerTypedInJustNowKeepsItsText () {
    assertFalse(ComposerSync.mayReplace(true, 10_000, 10_000 + ComposerSync.IDLE_MS - 1, false));
    assertFalse("a save still waiting is typing too", ComposerSync.mayReplace(true, 1, 1 + ComposerSync.IDLE_MS * 10, true));
  }

  @Test
  public void aFocusedComposerIdleForFiveSecondsShowsTheNewestDraft () {
    assertTrue(ComposerSync.mayReplace(true, 10_000, 10_000 + ComposerSync.IDLE_MS, false));
    assertTrue("focused but never typed in", ComposerSync.mayReplace(true, 0, 5, false));
  }

  private static TdApi.FormattedText ft (String text, TdApi.TextEntity... es) {
    return new TdApi.FormattedText(text, es);
  }

  private static TdApi.InputMessageReplyTo reply (long id, String quote) {
    return new TdApi.InputMessageReplyToMessage(id, quote == null ? null : new TdApi.InputTextQuote(ft(quote), 0), 0, null);
  }

  @Test
  public void theSameDraftIsTextEntitiesAndReply () {
    TdApi.TextEntity owen = new TdApi.TextEntity(4, 5, new TdApi.TextEntityTypeTextUrl("suslik://mention/person:p_1"));
    TdApi.TextEntity ann = new TdApi.TextEntity(4, 5, new TdApi.TextEntityTypeTextUrl("suslik://mention/person:p_2"));
    assertTrue(ComposerSync.sameDraft(ft("ask @Owen", owen), reply(1 << 20, "hi"), ft("ask @Owen", owen), reply(1 << 20, "hi")));
    assertTrue(ComposerSync.sameDraft(ft(""), null, null, null));
    assertFalse(ComposerSync.sameDraft(ft("ask @Owen", owen), null, ft("ask @Owen", ann), null));
    assertFalse(ComposerSync.sameDraft(ft("ask @Owen", owen), null, ft("ask @Owen"), null));
    assertFalse(ComposerSync.sameDraft(ft("a"), null, ft("b"), null));
    assertFalse(ComposerSync.sameDraft(ft("a"), reply(1 << 20, null), ft("a"), null));
    assertFalse(ComposerSync.sameDraft(ft("a"), reply(1 << 20, "x"), ft("a"), reply(1 << 20, "y")));
  }
}

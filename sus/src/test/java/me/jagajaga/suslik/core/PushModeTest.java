package me.jagajaga.suslik.core;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PushModeTest {
  @Test
  public void fcmOnlyWhenTheServerHasIt () {
    assertEquals(PushMode.Mode.BACKGROUND_FETCH, PushMode.choose(false, true));
    assertEquals(PushMode.Mode.FCM, PushMode.choose(true, true));
    assertEquals(PushMode.Mode.BACKGROUND_FETCH, PushMode.choose(true, false));
    assertEquals(PushMode.Mode.BACKGROUND_FETCH, PushMode.choose(false, false));
  }
}

package me.jagajaga.suslik.core;

import org.junit.Test;
import static org.junit.Assert.*;

public class PendingPairTest {
  @Test public void takesOnce () {
    SusPairLink l = SusPairLink.parse("suslik://pair?server=demo&code=DEMA2345");
    PendingPair.put(l);
    assertSame(l, PendingPair.take());
    assertNull(PendingPair.take());
  }

  @Test public void newerLinkWins () {
    PendingPair.put(SusPairLink.parse("suslik://pair?server=demo&code=DEMA2345"));
    PendingPair.put(SusPairLink.parse("https://203-0-113-7.sslip.io/pair?code=WRNG2345"));
    assertEquals("WRNG2345", PendingPair.take().code);
  }
}

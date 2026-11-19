package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Settings → Secrets → Payment card: the card form's checks (the host checks again, selfadmin/payments.py). */
public class CardCheckTest {
  // ---- the card form

  @Test public void cardNumbers () {
    assertTrue(CardCheck.numberOk("4242 4242 4242 4242"));
    assertFalse(CardCheck.numberOk("4242 4242 4242 4241"));         // one digit off
    assertFalse(CardCheck.numberOk("4242"));
    assertEquals("Visa", CardCheck.brand("4242"));
    assertEquals("Mastercard", CardCheck.brand("5555 5555"));
    assertEquals("Mastercard", CardCheck.brand("2223 0000"));
    assertEquals("Amex", CardCheck.brand("3782"));
    assertEquals("", CardCheck.brand("9"));
    assertEquals("4242 4242 4242 4242", CardCheck.format("4242424242424242"));
    assertEquals("3782 822463 10005", CardCheck.format("378282246310005"));
    assertEquals("4242 42", CardCheck.format("4242-42"));
  }

  @Test public void expiryAndCvc () {
    assertEquals("12/30", CardCheck.formatExp("1230"));
    assertEquals("1", CardCheck.formatExp("1"));
    assertTrue(CardCheck.expOk("11/26", 2026, 11));                 // this month still works
    assertFalse(CardCheck.expOk("10/26", 2026, 11));
    assertFalse(CardCheck.expOk("13/30", 2026, 11));
    assertFalse(CardCheck.expOk("12/99", 2026, 11));                // too far
    assertTrue(CardCheck.cvcOk("314", "4242424242424242"));
    assertFalse(CardCheck.cvcOk("3141", "4242424242424242"));
    assertTrue(CardCheck.cvcOk("3141", "378282246310005"));
    assertFalse(CardCheck.cvcOk("31a", "4242424242424242"));
    assertNull(CardCheck.problem("4242 4242 4242 4242", "12/30", "314", 2026, 11));
    assertEquals("number", CardCheck.problem("4242 4242 4242 4241", "12/30", "314", 2026, 11));
    assertEquals("exp", CardCheck.problem("4242 4242 4242 4242", "01/20", "314", 2026, 11));
    assertEquals("cvc", CardCheck.problem("4242 4242 4242 4242", "12/30", "31", 2026, 11));
    assertEquals("€200", CardCheck.money("200.00", "EUR"));
    assertEquals("€49.90", CardCheck.money("49.90", "EUR"));
    assertEquals("10 CHF", CardCheck.money("10.00", "CHF"));
  }
}

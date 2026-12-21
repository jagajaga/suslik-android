/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static me.jagajaga.suslik.core.circles.CirclesScreensGuardTest.DIR;
import static me.jagajaga.suslik.core.circles.CirclesScreensGuardTest.code;
import static me.jagajaga.suslik.core.circles.CirclesScreensGuardTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Confirm it's {person}" (design 13, the A5 screen; circles/SusConfirmPhoneController.kt) as the app draws it, read
 * from the sources (run from sus/): the numbers are core's and only core's, a wrong tap signs nothing, every place that
 * offers it opens this one screen with nothing typed, what says "a number is on that phone" is signed only with the
 * server there, and each of its words is in both languages.
 */
// feature: askers.confirm
public class ConfirmPhoneScreensGuardTest {
  static String screen () throws IOException {
    return code(read(DIR.resolve("SusConfirmPhoneController.kt")));
  }

  /** The body of the function [name] in [src]: from its head to the next function's. */
  static String fn (String src, String name) {
    int at = src.indexOf("fun " + name + "(");
    assertTrue("no fun " + name, at >= 0);
    int next = src.indexOf("\n  private fun ", at + 1), other = src.indexOf("\n  override fun ", at + 1), pub = src.indexOf("\n  fun ", at + 1);
    int end = src.length();
    for (int e : new int[] {next, other, pub}) if (e > 0 && e < end) end = e;
    return src.substring(at, end);
  }

  // the three numbers are ConfirmNumber.choices as they are, in their order, shown as core groups them, in one row of
  // three equal cells; the screen never picks, orders or makes a number of its own (opening it again shows the same three)
  @Test public void theNumbersAreCoresOwn () throws IOException {
    String s = screen();
    String steps = fn(s, "steps");
    assertTrue("the three from core, shown as core groups them", steps.replaceAll("\\s+", " ").contains(
      "Chips(ConfirmNumber.choices(p.credPub, p.asker, nonce).map { n -> SusChipsView.Chip(0, ConfirmNumber.shown(n)) to { tapped(p, nonce, n) } }, columns = ConfirmNumber.CHOICES)"));
    String shown = s.replace(fn(s, "demoTap"), "");
    assertEquals("one place shows numbers (and the demo's tap picks from the same three)", 1, shown.split("ConfirmNumber\\.choices\\(", -1).length - 1);
    for (String own : new String[] {"shuffle", "Random", "random(", "sorted", "reversed", "Proto.random", "confirmationCode"})
      assertFalse("the screen makes or orders numbers itself: " + own, s.contains(own));
    assertTrue("the nonce is the verified log's", s.contains("val nonce = ConfirmNumber.nonce(log, p)") && !s.contains("optString(\"nonce\")"));
    // the cells: Chips carries its columns to the one chips view, and a label alone stands in its cell's middle
    String base = code(read(DIR.resolve("SusCirclesBase.kt")));
    assertTrue(base.contains("protected class Chips(val chips: List<Pair<SusChipsView.Chip, () -> Unit>>, val wide: Boolean = false, val columns: Int = 0)")
      && base.contains("v.columns = c.columns"));
    String chips = code(read(DIR.resolve("../ui/SusChipsView.kt")));
    assertTrue(chips.contains("val textLeft = if (!iconed && columns > 0) r.centerX()"));
  }

  // a wrong tap signs nothing and is kept before anything else, so leaving and opening again gives no second try; only
  // the first tap on the three counts (they go at once, and a tap queued before the redraw finds the number tapped); the
  // missed step, and a number another device sent, offer a new number, and removing the phone is the one red row
  @Test public void aWrongTapSignsNothing () throws IOException {
    String s = screen();
    String tapped = fn(s, "tapped").replaceAll("\\s+", " ");
    assertTrue(tapped, tapped.contains("if (!ConfirmNumber.right(p.credPub, p.asker, nonce, digits)) { SusCirclesStore.missedOne(context(), nonce) rebuild() return }"));
    assertTrue("only the right one signs asker.confirm", tapped.indexOf("Save.confirmDevice(") > tapped.indexOf("return }"));
    int once = tapped.indexOf("tappedFor == nonce) return"), still = tapped.indexOf("if (stepOf(log, p) != ConfirmNumber.Step.CHOOSE || ConfirmNumber.nonce(log, p) != nonce) return"),
      marked = tapped.indexOf("tappedFor = nonce"), right = tapped.indexOf("ConfirmNumber.right(");
    assertTrue("a second tap, or a tap on three that are no longer offered, does nothing: " + tapped, once > 0 && still > once && marked > still && right > marked);
    assertTrue("the three go at his first tap", fn(s, "steps").contains("if (act && nonce != null && tappedFor == null) rows += chipsRow(R.id.btn_suslikConfirmNumbers"));
    String store = code(read(DIR.resolve("SusCirclesStore.kt")));
    assertTrue("kept at once", store.contains("prefs(c).edit().putString(keyed(\"confirm_missed\"), m.toString()).commit()"));
    String steps = fn(s, "steps");
    String missed = steps.substring(steps.indexOf("ConfirmNumber.Step.MISSED, ConfirmNumber.Step.ELSEWHERE ->"), steps.indexOf("ConfirmNumber.Step.CONFIRMED ->"));
    assertFalse("no numbers after a wrong tap", missed.contains("choices("));
    assertTrue(missed.contains("said(\"confirm.again\")") && missed.contains("to { send(p) }"));
    assertFalse("removing is the red row, not a chip of its own", missed.contains("remove"));
    String items = fn(s, "items");
    assertTrue("one red row wherever removing is offered", items.contains("if (mayApprove() && !busy && step != ConfirmNumber.Step.CONFIRMED) removeCard(")
      && s.split("R\\.id\\.btn_suslikConfirmNone", -1).length == 3 && s.contains("SusMemoryRows.RED, credSha)"));
    // the step is core's: a missed number is MISSED until a new one is signed, and the three are offered only on the
    // device whose key signed that number
    String core = code(read(java.nio.file.Paths.get("src/main/java/me/jagajaga/suslik/core/circles/ConfirmNumber.java")));
    assertTrue(core.contains("if (missed.has(nonce)) return Step.MISSED;")
      && core.contains("return me != null && r != null && nonce.equals(r.body().get(\"nonce\")) && me.equals(r.signer()) ? Step.CHOOSE : Step.ELSEWHERE;"));
    assertTrue("the screen asks with this device's key", s.contains("ConfirmNumber.step(log, p, SusCirclesStore.missed(context()), SusApproverKey.keyId())"));
  }

  // every "Confirm it's {person}" opens this screen: the to-do on top of Questions and a card from such a phone (each
  // sending the first number), and a phone's row on the person's page; nowhere is a code typed any more
  @Test public void everyConfirmOpensTheOneScreen () throws IOException {
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    String flat = asks.replaceAll("\\s+", " ");
    // the card's chips: keyed on core's AskCard.awaitsConfirm (the log's device check, ConfirmNumberTest's behaviour),
    // first in actions(), Confirm and Decline and nothing after them; never on the ready code
    String actions = fn(asks, "actions").replaceAll("\\s+", " ");
    String first = actions.substring(actions.indexOf("buildList {") + "buildList {".length(), actions.indexOf("return@buildList }") + "return@buildList }".length()).trim();
    assertEquals("val person = personName(c.person()) if (c.awaitsConfirm()) { said(\"confirm.button\", \"person\" to firstName(person))?.let { add(SusChipsView.Chip(R.drawable.baseline_check_24, it, primary = true) to { confirmPhone(c) }) } "
      + "decline()?.let { add(SusChipsView.Chip(R.drawable.baseline_close_24, it, off = c.ask() in checking) to { decline(c) }) } return@buildList }", first);
    assertFalse("no chip by the ready code \"unconfirmed\"", asks.contains("readyCode == \"unconfirmed\""));
    assertTrue("nor Send in Edit", flat.contains("if (!card.awaitsConfirm()) w(\"send\")?.let {") && flat.contains("if (v.id != R.id.btn_suslikAskEditSend || checking || card.awaitsConfirm()) return"));
    assertTrue("the to-do's chip", fn(asks, "toConfirm").contains("to { confirmPhone(p.asker, p.credSha, p.credPub) }"));
    assertTrue("both send the first number", flat.contains("navigateTo(SusConfirmPhoneController(context(), tdlib, asker, credSha, credPub, sendFirst = true))"));
    assertTrue("the to-dos come from to_confirm, checked by core", fn(asks, "toConfirm").contains("answer?.optJSONArray(\"to_confirm\")")
      && fn(asks, "toConfirm").contains("ConfirmNumber.phone(log, t.optString(\"asker\"), t.optString(\"cred_sha256\"), t.opt(\"cred_pub\") as? String)")
      && fn(asks, "toConfirm").contains("if (p.person != t.optString(\"person\")"));
    assertTrue("on top, before what Suslik found", flat.contains("for ((rows, _) in phones) { add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL)) addCard(rows) } found()"));
    String person = code(read(DIR.resolve("SusAskersController.kt")));
    assertTrue("a phone's row, by the log's state", person.contains("if (ConfirmNumber.logState(log, asker, credSha) in UNCONFIRMED) return confirmPhone(asker, credSha, credPub)")
      && person.contains("val st = ConfirmNumber.logState(log, d.optString(\"asker\"), d.optString(\"cred_sha256\"))")
      && !person.contains("optString(\"state\") in") && !person.contains("val st = d.optString(\"state\")")
      && person.contains("private val UNCONFIRMED = setOf(\"registered\", \"pending\", \"nonce_sent\")")
      && person.contains("navigateTo(SusConfirmPhoneController(context(), tdlib, asker, credSha, credPub))"));
    for (String gone : new String[] {"typeCode", "\"confirmDevice\"", "Proto.confirmationCode", "btn_suslikDeviceCode", "btn_suslikDeviceConfirm"})
      assertFalse("the person page still confirms by a typed code: " + gone, person.contains(gone) || asks.contains(gone));
    assertFalse("nothing typed on the screen", screen().contains("askCode(") || Pattern.compile("(?<![\\w.])ask\\(").matcher(screen()).find());
  }

  // an invite row looks the same wherever it is: the person-add icon on a green tile, here as on Circles and a person's page
  /**
   * The title asks "Confirm it's {person}" only while there is that to do: on a removed phone, or one whose key can't be
   * confirmed here (another invite's, or not the one named), it is their name alone (review of #79).
   */
  @Test public void theTitleAsksOnlyWhileThereIsSomethingToConfirm () throws IOException {
    String name = fn(screen(), "getName");
    assertTrue(name, name.contains("val confirmable = p != null && log != null && stepOf(log, p) != ConfirmNumber.Step.REMOVED"));
    assertTrue(name, name.contains("(if (confirmable) said(\"confirm.button\", \"person\" to firstName(personName(person))) else personName(person))"));
    assertEquals("the title's one confirm.button", 2, name.split("confirm\\.button", -1).length);
  }

  @Test public void reInviteIsTheInviteRow () throws IOException {
    for (String f : new String[] {"SusConfirmPhoneController.kt", "SusAskersController.kt", "SusCirclesController.kt"}) {
      Matcher m = Pattern.compile("R\\.drawable\\.baseline_person_add_24, [^\\n]*?SusMemoryRows\\.(\\w+)").matcher(code(read(DIR.resolve(f))));
      int rows = 0;
      while (m.find()) { rows++; assertEquals(f + ": " + m.group(), "GREEN", m.group(1)); }
      assertTrue(f + " has an invite row", rows > 0);
    }
  }

  // "a number is now on that phone" is said only once it is: the number and the confirm are signed with the server
  // there (never kept to go later), and the first number is sent only once the log is fresh, and only once
  @Test public void aNumberIsSaidOnlyOnceItIsThere () throws IOException {
    String s = screen();
    assertTrue(fn(s, "send").contains("Save.sendCode(log, p.asker, p.credSha, System.currentTimeMillis()), needsServer = true)"));
    assertTrue(fn(s, "tapped").contains("Save.confirmDevice(log, p.asker, p.credSha), needsServer = true,"));
    String first = fn(s, "sendFirstNumber");
    assertTrue(first.contains("if (sentFirst || !logFresh ||") && first.contains("!= ConfirmNumber.Step.SEND") && first.indexOf("sentFirst = true") < first.indexOf("send(p)"));
    assertTrue("the log is fresh only once it came", s.contains("override fun logCame() {\n    logFresh = true"));
    String sign = fn(s, "sign");
    assertTrue("the screen shows the log as it is after", sign.contains("SusCirclesStore.refresh(context(), tdlib)") && sign.contains("stopped = idle"));
  }

  // every word the screen and its to-do say: in English and Russian, from the server's words or pending_words.json,
  // never a sentence of the screen's own
  static boolean coreHas (String lang, String key) {
    try {
      return DemoCircles.coreWords().getJSONObject(lang).has(key);
    } catch (org.json.JSONException e) {
      throw new AssertionError(e);
    }
  }

  @Test public void everyWordIsInBothLanguages () throws IOException {
    StringBuilder all = new StringBuilder(screen());
    String asks = code(read(DIR.resolve("SusAsksController.kt")));
    all.append(fn(asks, "toConfirm")).append(fn(asks, "confirmPhone"));
    Matcher m = Pattern.compile("said\\(\"([a-z][A-Za-z0-9.]*)\"").matcher(all);
    int n = 0;
    while (m.find()) {
      n++;
      // the app's own, or desk-core's as vendored (the confirm words moved there; said() falls back to them)
      for (String lang : new String[] {"en", "ru"}) assertTrue(lang + ": " + m.group(1), CircleWords.of(lang).has(m.group(1)) || coreHas(lang, m.group(1)));
    }
    assertTrue("the screen's words are read through said()", n >= 20);
    // the words picked by the step
    for (String k : new String[] {"confirm.missed", "confirm.missed.note", "confirm.elsewhere", "confirm.elsewhere.note", "sendNumber"})
      for (String lang : new String[] {"en", "ru"}) assertNotNull(lang + ": " + k, CircleWords.of(lang).said(k));
    assertTrue(CirclesScreensGuardTest.ownWords("SusConfirmPhoneController.kt", read(DIR.resolve("SusConfirmPhoneController.kt"))).isEmpty());
    assertEquals("Confirm it's Ines", CircleWords.of("en").said("confirm.button", "person", "Ines"));
    assertEquals("Tap the same number here", CircleWords.of("en").said("confirm.tap"));
  }
}

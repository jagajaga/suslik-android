/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The Connected Susliks screens (app/…/circles/SusPeer*.kt; CirclesScreensGuardTest's rules cover them too): the safety
 * number shown is the one the app worked out after its checks, never the server's `groups`; who a peer belongs to is
 * the verified askers chain's, never an answer's `person`; a peer's answer is shown in the "someone else's words"
 * look; every write needs the server (never queued), sent as {signed, …}. Read from the sources (run from sus/).
 */
// feature: peers.verify, peers.pair, peers.ask, asks.outgoing, peers.revoke
public class PeersScreensGuardTest {
  static final Path DIR = Paths.get("../app/src/main/java/me/jagajaga/suslik/circles");

  static String code (String name) throws IOException {
    String src = new String(Files.readAllBytes(DIR.resolve(name)), StandardCharsets.UTF_8);
    return CirclesScreensGuardTest.code(src);
  }

  @Test public void theSafetyNumberIsTheAppsOwn () throws IOException {
    String peer = code("SusPeerController.kt");
    assertTrue("the number comes from Peers.checkSafety", peer.contains("Peers.checkSafety("));
    assertFalse("the server's groups are never read", peer.contains("\"groups\""));
    assertTrue("Matches signs only a checked number", peer.contains("safety?.takeIf { it.ok() }"));
  }

  @Test public void whoAPeerIsComesFromTheVerifiedChain () throws IOException {
    for (String f : new String[] {"SusPeersController.kt", "SusPeerController.kt", "SusPeersBase.kt"}) {
      String c = code(f);
      assertFalse(f + " reads an answer's person", c.contains("optString(\"person\")") || c.contains("opt(\"person\")"));
    }
    assertTrue(code("SusPeersBase.kt").contains("Peers.binding(log(), it)?.person"));
  }

  @Test public void aPeersAnswerIsSomeoneElsesWords () throws IOException {
    String c = code("SusPeerController.kt");
    int answer = c.indexOf("optString(\"answer\")");
    assertTrue(answer > 0);
    String after = c.substring(answer, c.indexOf("addCard(rows)", answer));
    assertTrue("the answer goes through AskText.foreign", after.contains("AskText.foreign(it)"));
    assertTrue("in the quote look of the fixed component", after.contains("baseline_format_quote_close_24"));
  }

  @Test public void everyWriteNeedsTheServerAndIsWrapped () throws IOException {
    String base = code("SusPeersBase.kt");
    assertTrue(base.contains("needsServer = true, wrapped = true"));
    for (String f : new String[] {"SusPeersController.kt", "SusPeerController.kt"}) {
      String c = code(f);
      assertFalse(f + " signs past write()", c.matches("(?s).*[^a-zA-Z]signed\\(.*"));
    }
  }

  @Test public void aPeerRowShowsItsAddressAndTheKeySitsByTheSafetyNumber () throws IOException {
    String list = code("SusPeersController.kt");
    String row = list.substring(list.indexOf("val rows = peers()"), list.indexOf("btn_suslikPeersPeer"));
    assertTrue("the address, as the Mac shows it", row.contains("peerHost(fp)"));
    assertFalse("no key on the list", list.contains("PEER_KEY"));
    assertFalse("the card above already asks whose it is", list.contains("PEERS_WHOSE_UNKNOWN"));
    assertTrue("an unnamed peer is named by its address", code("SusPeersBase.kt").contains("?: return peerHost(fp) ?:"));
    String peer = code("SusPeerController.kt");
    String safety = peer.substring(peer.indexOf("btn_suslikPeerSafety"), peer.indexOf("btn_suslikPeerShowQr"));
    assertTrue("the key beside the safety number", safety.contains("key"));
    String card = list.substring(list.indexOf("private fun cardRows"), list.indexOf("override fun onClick"));
    assertTrue("a new connected Suslik's card names its address", card.contains("if (kind == \"paired\") listOfNotNull(peerHost(peer), at)"));
    assertTrue("circles lists scroll clear of the gesture bar", code("SusCirclesBase.kt").contains("override val clearsNavigationBar = true"));
  }

  @Test public void aLinksInviteWaitsForThePageToSettle () throws IOException {
    String c = code("SusPeersController.kt");
    String pending = c.substring(c.indexOf("private fun tryPending"), c.indexOf("override fun onFocus"));
    assertTrue("a sheet shown while the stack is locked is dropped", pending.contains("!isFocused || isStackLocked"));
    assertTrue("tried again once the page is on screen", c.contains("override fun onFocus() {\n    super.onFocus()\n    tryPending()"));
  }

  @Test public void theRevocationIsKeptCheckedAndSentUnchangedBehindAConfirmation () throws IOException {
    String c = code("SusPeersController.kt");
    String keep = c.substring(c.indexOf("private fun keepRevocation"), c.indexOf("private fun revoke"));
    assertTrue("kept only after Peers.openRevocation's checks", keep.indexOf("Peers.openRevocation(") < keep.indexOf("keepRevocation(context(), notice)"));
    String revoke = c.substring(c.indexOf("private fun revoke"), c.indexOf("override fun load"));
    assertTrue("sending is behind a confirmation (with its switch: CirclesDialogsGuardTest)", revoke.indexOf("confirmWithSwitch(") >= 0 && revoke.indexOf("confirmWithSwitch(") < revoke.indexOf("sendRevocation("));
    String base = code("SusPeersBase.kt");
    String send = base.substring(base.indexOf("fun sendRevocation"), base.indexOf("fun server"));
    assertTrue("only to a peer's federation endpoint", send.contains("Peers.noticeUrl(it)"));
    assertTrue("the notice as kept, unchanged", send.contains("notice.toRequestBody(type)"));
    assertFalse("never through the gateway", send.contains("SusApi") || send.contains("api(") || send.contains("sessionServer"));
    assertTrue("sealed by the keystore beside the approver key", base.contains("SusApproverKey.keepSecret(c, \"revocation\""));
  }

  @Test public void aCountOfSusliksTakesItsPluralForm () throws IOException {
    String c = code("SusPeersController.kt");
    assertTrue("the kept revocation's count", c.contains("s(if (one(known)) SusStrings.REVOKE_HINT_ONE else SusStrings.REVOKE_HINT, known)"));
    assertTrue("the sent revocation's count", c.contains("s(if (one(endpoints.size)) SusStrings.REVOKE_SENT_ONE else SusStrings.REVOKE_SENT, sent, endpoints.size)"));
    assertTrue("by the one plural rule", code("SusPeersBase.kt").contains("me.jagajaga.suslik.core.circles.Plural.form(\"en\", n.toLong()) == \"one\""));
    String s = new String(Files.readAllBytes(Paths.get("../app/src/main/java/me/jagajaga/suslik/ui/SusStrings.java")), StandardCharsets.UTF_8);
    assertTrue("one Suslik, in words", s.contains("\"Kept on this phone. It goes straight to the one Suslik this phone knows. It closes every"));
    assertTrue("several Susliks", s.contains("\"Kept on this phone. It goes straight to the %d Susliks this phone knows. They close every"));
    assertFalse("never \"Susliks …: 3\"", s.contains("this phone knows: %d"));
  }
}

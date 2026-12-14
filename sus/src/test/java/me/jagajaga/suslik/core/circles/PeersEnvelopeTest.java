/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.SusException;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The envelopes the app signs for Suslik-to-Suslik pairing (docs/CIRCLES.md §10.4, the phase 4 contract): each op's
 * chain, obj, body and base_version, exactly; the request body ({signed, …fields}); and each write end to end against
 * the demo's desk-core stand-in (core DemoPeers over DemoCircles' chains, which verifies signatures, counters and base
 * versions like desk-core). Also who a peer belongs to, read from the verified askers chain, and its revocation.
 */
// feature: peers.pair, peers.verify, peers.remove, peers.ask, peers.rejoin, asks.outgoing
public class PeersEnvelopeTest {
  CircleLog log;
  String key;

  static Object call (String method, String path, String body) {
    return DemoCircles.answer(method, path, body);
  }

  static JSONObject get (String path) throws Exception {
    Object a = call("GET", path, null);
    if (a instanceof SusException) throw (SusException) a;
    return new JSONObject((String) a);
  }

  @Before public void world () throws Exception {
    DemoCircles.setState("ready");
    refresh();
    key = Proto.keyId(DemoCircles.devicePub());
  }

  void refresh () throws Exception {
    log = new CircleLog(DemoCircles.fingerprint());
    log.merge(get(Circles.LOGS));
  }

  /** Signs [leaves] as the demo phone and builds the request body the app sends. */
  String body (String op, List<Map<String, Object>> leaves, Map<String, Object> extra) {
    Proto.Prepared p = Circles.prepare(log, op, key, log.maxCounter(key) + 1, leaves);
    return Peers.requestBody(p.signed(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), p.message))), extra);
  }

  JSONObject ok (String method, String path, String body) throws Exception {
    Object a = call(method, path, body);
    if (a instanceof SusException) throw new AssertionError(path + ": " + ((SusException) a).getMessage() + " " + ((SusException) a).body);
    refresh();
    return new JSONObject((String) a);
  }

  static int refused (Object a) {
    assertTrue("refused: " + a, a instanceof SusException);
    return ((SusException) a).code;
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> body (Map<String, Object> leaf) {
    return (Map<String, Object>) leaf.get("body");
  }

  static void leaf (Map<String, Object> l, String chain, String op, String obj, long base, String... bodyKeys) {
    assertEquals("change", l.get("t"));
    assertEquals(op + " chain", chain, l.get("chain"));
    assertEquals(op, l.get("op"));
    assertEquals(op + " obj", obj, l.get("obj"));
    assertEquals(op + " base_version", base, l.get("base_version"));
    assertEquals(op + " body", new HashSet<>(Arrays.asList(bodyKeys)), body(l).keySet());
    assertTrue(((String) l.get("salt")).length() >= 22);
  }

  String fp (String name) {
    return Peers.fp(DemoPeers.root(name));
  }

  // ------------------------------------------------------------------------------------------ reading the chain

  @Test public void ourRootIsRootPinAndPeersAreBoundInTheAskersChain () {
    assertEquals(DemoPeers.selfFp(), Peers.selfFp(log));
    Map<String, Peers.Binding> b = Peers.bindings(log);
    assertEquals(DemoCircles.DANA, b.get(fp("dana")).person);
    assertEquals(DemoCircles.TOMAS, b.get(fp("tomas")).person);
    assertNull("a paired Suslik nobody said whose it is", b.get(fp("mira")));
    assertEquals(fp("dana"), Peers.peerOf(log, DemoCircles.DANA));
    assertNull(Peers.peerOf(log, DemoCircles.INES));
    assertNull("an unverified log names no binding", Peers.selfFp(new CircleLog(DemoCircles.fingerprint())));
  }

  @Test public void theServersPersonIsNeverTheSourceOfWhoAPeerIs () throws Exception {
    // the list's `person` is the server's view; the app reads Peers.bindings, which agrees here
    JSONArray peers = get(Peers.PEERS).getJSONArray("peers");
    for (int i = 0; i < peers.length(); i++) {
      JSONObject p = peers.getJSONObject(i);
      Peers.Binding b = Peers.binding(log, p.getString("fp"));
      assertEquals(b == null ? JSONObject.NULL : b.person, p.get("person"));
    }
  }

  // ------------------------------------------------------------------------------------------ each op

  @Test public void peerInvite () throws Exception {
    Map<String, Object> l = Peers.invite(log, null);
    String inv = (String) body(l).get("invite");
    assertTrue(inv, inv.matches("[0-9a-f]{32}"));
    leaf(l, "changes", "peer.invite", "invite:" + inv, 0, "invite");
    Map<String, Object> withPerson = Peers.invite(log, DemoCircles.DANA);
    assertEquals(DemoCircles.DANA, body(withPerson).get("person"));
    assertNotEquals("a new invite id each time", inv, body(withPerson).get("invite"));

    JSONObject a = ok("POST", Peers.INVITES, body("peer.invite", Arrays.asList(l), null));
    Peers.Invite own = Peers.checkOwnInvite(a.getString("code"), Dcbor.map(Dcbor.fromJsonValue(a.getJSONObject("payload")), "payload"), Peers.selfFp(log));
    assertEquals(Peers.selfFp(log), own.fp);
    assertTrue(Peers.link("alex-demo.example", own.code).endsWith("/peer#" + own.code));
    assertEquals("the invite is now in the changes chain", "peer.invite", log.state().latest("changes", "invite:" + inv).op());
  }

  @Test public void peerAcceptWithAskerPeerAndANewPerson () throws Exception {
    Peers.Invite inv = Peers.decode(DemoPeers.demoInviteCode());
    String person = Circles.newId("pe_"), asker = Peers.newAsker();
    assertTrue(asker.matches("as_[A-Z2-7]{8}"));
    Circles.Named n = Circles.personName(log, person, "Lea Brandt");
    List<Map<String, Object>> leaves = new ArrayList<>(Peers.accept(log, inv, person, asker));
    leaves.add(n.leaf);
    leaf(leaves.get(0), "changes", "peer.accept", "peer:" + inv.fp, 0, "group", "fp", "person");
    assertEquals(inv.group, body(leaves.get(0)).get("group"));
    assertEquals(inv.fp, body(leaves.get(0)).get("fp"));
    assertEquals(person, body(leaves.get(0)).get("person"));
    leaf(leaves.get(1), "askers", "asker.peer", asker, 0, "person", "root");
    assertEquals(inv.fp, body(leaves.get(1)).get("root"));
    assertEquals(person, body(leaves.get(1)).get("person"));

    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("code", inv.code);
    extra.put("content", Circles.m(n.hash, n.row));
    String req = body("peer.accept", leaves, extra);
    JSONObject r = new JSONObject(req);
    assertEquals("the envelope is `signed`, the code beside it", new HashSet<>(Arrays.asList("signed", "code")), r.keySet());
    assertTrue("the content row rides inside the envelope", r.getJSONObject("signed").has("content"));
    JSONObject a = ok("POST", Peers.ACCEPT, req);
    assertEquals(inv.fp, a.getString("peer"));
    assertFalse(a.getBoolean("verified"));
    assertEquals(person, Peers.binding(log, inv.fp).person);
    assertEquals("Lea Brandt", log.personName(person));
  }

  @Test public void anAcceptWhoseBindingNamesAnotherSusliksIsRefused () throws Exception {
    Peers.Invite inv = Peers.decode(DemoPeers.demoInviteCode());
    List<Map<String, Object>> leaves = new ArrayList<>();
    leaves.add(Peers.accept(log, inv, DemoCircles.INES, Peers.newAsker()).get(0));
    leaves.add(Peers.askerPeer(log, Peers.newAsker(), DemoCircles.INES, fp("tomas")));
    assertEquals(400, refused(call("POST", Peers.ACCEPT, body("peer.accept", leaves, Circles.m("code", inv.code)))));
  }

  @Test public void bindAPairedSuslik () throws Exception {
    String mira = fp("mira"), asker = Peers.newAsker();
    Map<String, Object> l = Peers.askerPeer(log, asker, DemoCircles.INES, mira);
    leaf(l, "askers", "asker.peer", asker, 0, "person", "root");
    ok("POST", Peers.bind(mira), body("asker.peer", Arrays.asList(l), null));
    assertEquals(DemoCircles.INES, Peers.binding(log, mira).person);
    JSONArray cards = get(Peers.CARDS).getJSONArray("cards");
    for (int i = 0; i < cards.length(); i++) assertNotEquals("the paired card went", "paired", cards.getJSONObject(i).getString("kind"));
    // a binding that names another Suslik than the route's
    assertEquals(400, refused(call("POST", Peers.bind(mira), body("asker.peer", Arrays.asList(Peers.askerPeer(log, Peers.newAsker(), DemoCircles.INES, fp("dana"))), null))));
  }

  @Test public void peerVerifyNamesBothFingerprintsTheAppChecked () throws Exception {
    String tomas = fp("tomas");
    Peers.Safety s = Peers.checkSafety(Dcbor.map(Dcbor.fromJsonValue(get(Peers.safety(tomas))), "safety"), Peers.selfFp(log), tomas);
    assertTrue(s.ok());
    assertEquals(Peers.safetyNumber(DemoPeers.SELF, DemoPeers.root("tomas")), s.groups);
    Map<String, Object> l = Peers.verifyLeaf(log, s);
    leaf(l, "changes", "peer.verify", "verify:" + tomas, 0, "peer", "fp_self", "fp_peer", "version");
    assertEquals(Circles.m("peer", tomas, "fp_self", Peers.selfFp(log), "fp_peer", tomas, "version", 1L), body(l));
    assertTrue(ok("POST", Peers.verify(tomas), body("peer.verify", Arrays.asList(l), null)).getBoolean("verified"));
    assertEquals(1L, log.version("changes", "verify:" + tomas));
    // signed again with the old base_version: stale
    Map<String, Object> stale = Proto.changeLeaf("changes", "peer.verify", "verify:" + tomas, 0, body(l));
    assertEquals(409, refused(call("POST", Peers.verify(tomas), body("peer.verify", Arrays.asList(stale), null))));
  }

  @Test public void removeAndBlockRevokesTheBindingInTheSameEnvelope () throws Exception {
    String dana = fp("dana");
    Peers.Binding b = Peers.binding(log, dana);
    List<Map<String, Object>> leaves = Peers.remove(log, dana, true);
    assertEquals(2, leaves.size());
    leaf(leaves.get(0), "changes", "peer.remove", "peer:" + dana, 0, "peer", "block");
    assertEquals(Circles.m("peer", dana, "block", true), body(leaves.get(0)));
    leaf(leaves.get(1), "askers", "asker.revoke", b.asker, log.version("askers", b.asker), "asker");
    assertEquals(Circles.m("asker", b.asker), body(leaves.get(1)));
    assertTrue(ok("DELETE", Peers.peer(dana), body("peer.remove", leaves, null)).getBoolean("removed"));
    assertNull("the binding is gone from the verified chain", Peers.binding(log, dana));
    assertNull(Peers.peerOf(log, DemoCircles.DANA));
    // an unbound Suslik is removed with peer.remove alone
    List<Map<String, Object>> mira = Peers.remove(log, fp("mira"), false);
    assertEquals(1, mira.size());
    assertEquals(false, body(mira.get(0)).get("block"));
  }

  @SuppressWarnings("unchecked")
  @Test public void peerAskBindsTheExactBodyAndIsNeverAppended () throws Exception {
    String tomas = fp("tomas");
    Peers.Ask a = Peers.ask(log, tomas, "Café on Friday?", true, "en");
    assertEquals("the text in NFC", "Café on Friday?", a.body.get("text"));
    assertEquals(Circles.m("text", "Café on Friday?", "owner_only", true, "lang", "en"), a.body);
    assertEquals(Proto.dhash(a.body), a.bodySha);
    leaf(a.leaf, "changes", "peer.ask", "ask:" + a.bodySha, 0, "peer", "type", "body_sha256");
    assertEquals(Circles.m("peer", tomas, "type", "ask", "body_sha256", a.bodySha), body(a.leaf));
    Peers.Ask noLang = Peers.ask(log, tomas, "Hi", false, null);
    assertEquals("lang only when it is set", Circles.m("text", "Hi", "owner_only", false), noLang.body);

    String heads = log.heads().get("changes");
    String req = body("peer.ask", Arrays.asList(a.leaf), a.extra());
    JSONObject r = new JSONObject(req);
    assertEquals(new HashSet<>(Arrays.asList("signed", "text", "owner_only", "lang")), r.keySet());
    JSONObject sent = ok("POST", Peers.asks(tomas), req);
    assertEquals("queued", sent.getString("state"));
    assertTrue(sent.getLong("send_at") > 0);
    assertEquals("an approval only: the chains did not change", heads, log.heads().get("changes"));
    JSONObject first = get(Peers.OUTGOING).getJSONArray("asks").getJSONObject(0);
    assertEquals(sent.getString("id"), first.getString("id"));
    assertEquals("Café on Friday?", first.getString("text"));

    // the approval is for exactly that body: another text, owner_only or lang is refused
    Peers.Ask b = Peers.ask(log, tomas, "Free on Friday?", false, "en");
    for (Map<String, Object> other : new Map[] {Circles.m("text", "Free on Saturday?", "owner_only", false, "lang", "en"),
      Circles.m("text", "Free on Friday?", "owner_only", true, "lang", "en"), Circles.m("text", "Free on Friday?", "owner_only", false)}) {
      assertEquals(400, refused(call("POST", Peers.asks(tomas), body("peer.ask", Arrays.asList(b.leaf), other))));
    }
    // to a Suslik nobody is bound to
    Peers.Ask unbound = Peers.ask(log, fp("mira"), "Hello?", false, "en");
    assertEquals(403, refused(call("POST", Peers.asks(fp("mira")), body("peer.ask", Arrays.asList(unbound.leaf), unbound.extra()))));
  }

  @Test public void rejoinAndAddAfterARestore () throws Exception {
    DemoPeers.restored();
    String group = DemoPeers.group("tomas");
    Map<String, Object> r = Peers.rejoin(log, group);
    leaf(r, "changes", "peer.rejoin", "rejoin:" + group, 0, "group");
    ok("POST", Peers.REJOIN, body("peer.rejoin", Arrays.asList(r), null));
    String hub = DemoPeers.group("dana"), tomas = fp("tomas");
    Map<String, Object> add = Peers.add(log, hub, tomas);
    leaf(add, "changes", "peer.add", "add:" + hub + ":" + tomas, 0, "group", "peer");
    assertEquals(Circles.m("group", hub, "peer", tomas), body(add));
    ok("POST", Peers.REJOIN_ACCEPT, body("peer.add", Arrays.asList(add), null));
    JSONArray cards = get(Peers.CARDS).getJSONArray("cards");
    for (int i = 0; i < cards.length(); i++) {
      assertNotEquals("restored", cards.getJSONObject(i).getString("kind"));
      assertNotEquals("rejoin", cards.getJSONObject(i).getString("kind"));
    }
  }

  @Test public void aForgedOrReplayedWriteIsRefused () throws Exception {
    Map<String, Object> l = Peers.invite(log, null);
    String req = body("peer.invite", Arrays.asList(l), null);
    JSONObject forged = new JSONObject(req);
    JSONObject leafJ = forged.getJSONObject("signed").getJSONArray("leaves").getJSONObject(0).getJSONObject("leaf");
    leafJ.getJSONObject("body").put("invite", "00000000000000000000000000000000");
    assertEquals(400, refused(call("POST", Peers.INVITES, forged.toString())));
    ok("POST", Peers.INVITES, req);
    assertEquals("the same counter twice", 409, refused(call("POST", Peers.INVITES, req)));
    assertEquals("an envelope not under `signed`", 400, refused(call("POST", Peers.INVITES, new JSONObject(req).getJSONObject("signed").toString())));
  }

  @Test public void cardsAndOutgoingAreShapedAsTheContractSays () throws Exception {
    JSONArray cards = get(Peers.CARDS).getJSONArray("cards");
    assertTrue(cards.length() > 0);
    for (int i = 0; i < cards.length(); i++) {
      JSONObject c = cards.getJSONObject(i);
      for (String k : new String[] {"id", "kind", "group", "peer", "at", "data"}) assertTrue(k, c.has(k));
    }
    String id = cards.getJSONObject(0).getString("id");
    ok("POST", Peers.dismiss(id), "{}");
    assertEquals(cards.length() - 1, get(Peers.CARDS).getJSONArray("cards").length());
    JSONArray asks = get(Peers.OUTGOING).getJSONArray("asks");
    for (int i = 0; i < asks.length(); i++) {
      JSONObject a = asks.getJSONObject(i);
      for (String k : new String[] {"id", "peer", "person", "sent_at", "send_at", "state", "answered_at", "text", "lang", "answer"}) assertTrue(k, a.has(k));
      assertTrue(Arrays.asList("queued", "waiting", "answered", "closed").contains(a.getString("state")));
    }
    assertNotNull(Peers.dismiss("paired-" + fp("mira")));
  }
}

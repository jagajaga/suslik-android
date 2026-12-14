/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import me.jagajaga.suslik.core.SusException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The offline demo's Connected Susliks (docs/CIRCLES.md §10.4, §14.1; the peer routes of desk-core's frontdesk/peers.py
 * and federation's answers behind them), over invented Susliks only: Dana's (verified), Tomas' (not yet), and one that
 * paired with the demo's invite and waits to be told whose it is. Their roots are invented 32-byte keys, so the app
 * works their safety numbers out exactly as for a real server. Every signed write is verified against the demo's
 * chains (DemoCircles) and appended, like desk-core; peer.ask is checked and never appended. suslik://settings/
 * demo-peers-restored shows the cards of a restored server (quarantined connections, a peer asking to rejoin).
 */
public final class DemoPeers {
  private DemoPeers () { }

  public static final String ENDPOINT = "https://alex-demo.example/federation/v1";

  static byte[] root (String name) {
    return Proto.sha256(("suslik-demo-peer:" + name).getBytes(StandardCharsets.UTF_8));
  }

  static String group (String name) {
    return Proto.b64u(Proto.sha256(("suslik-demo-group:" + name).getBytes(StandardCharsets.UTF_8)));
  }

  /** The demo's own root: a real Ed25519 key (from an invented seed), so its pre-signed revocation verifies. */
  private static final org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters SELF_KEY =
    new org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters(root("alex"), 0);
  static final byte[] SELF = SELF_KEY.generatePublicKey().getEncoded();
  public static String selfFp () {
    return Peers.fp(SELF);
  }

  static final class Peer {
    final String name, fp, endpoint, group;
    final byte[] root;
    boolean verified, blocked, hub;
    String state = "active";
    final long pairedAt;

    Peer (String name, String endpoint, long pairedAt) {
      this.name = name;
      this.root = root(name);
      this.fp = Peers.fp(root);
      this.endpoint = endpoint;
      this.group = group(name);
      this.pairedAt = pairedAt;
    }
  }

  private static final Map<String, Peer> peers = new LinkedHashMap<>();
  private static final List<JSONObject> cards = new ArrayList<>();
  private static final List<JSONObject> outgoing = new ArrayList<>();
  private static final Map<String, Peer> invites = new LinkedHashMap<>();
  private static int asked;

  static Peer peer (String name) {
    return peers.get(Peers.fp(root(name)));
  }

  /** The demo's peers from scratch (after DemoCircles' world): root.pin, two bound Susliks and one waiting for a person. */
  static synchronized void seed (boolean empty) throws Chains.ChainException {
    peers.clear();
    cards.clear();
    outgoing.clear();
    invites.clear();
    asked = 0;
    CircleLog log = DemoCircles.log();
    List<Map<String, Object>> leaves = new ArrayList<>();
    leaves.add(Circles.change(log, "askers", "root.pin", selfFp(), new LinkedHashMap<>()));
    if (!empty) {
      long now = System.currentTimeMillis() / 1000;
      Peer dana = new Peer("dana", "https://dana-kirsch.example/federation/v1", now - 41L * 86400);
      dana.verified = true;
      dana.hub = true;
      Peer tomas = new Peer("tomas", "https://vell.example/federation/v1", now - 3L * 86400);
      Peer mira = new Peer("mira", "https://mira-holt.example/federation/v1", now - 2L * 3600);
      for (Peer p : new Peer[] {dana, tomas, mira}) peers.put(p.fp, p);
      leaves.add(Peers.askerPeer(log, "as_danapeer", DemoCircles.DANA, dana.fp));
      leaves.add(Peers.askerPeer(log, "as_tomaspeer", DemoCircles.TOMAS, tomas.fp));
      try {
        cards.add(card("paired-" + mira.fp, "paired", mira.group, mira.fp, now - 2L * 3600, new JSONObject().put("peer", mira.fp)));
        cards.add(card("moved-" + dana.fp, "endpoint.moved", dana.group, dana.fp, now - 26L * 3600, new JSONObject()));
        long ms = System.currentTimeMillis();
        outgoing.add(ask("op_DEMO0001", dana.fp, DemoCircles.DANA, ms - 26L * 3600000, ms / 1000 - 26L * 3600, "answered", ms - 20L * 3600000,
          "Are you around Port Ostrin in the first week of March?", "Yes, from the 2nd. Let's meet on the 4th!"));
        outgoing.add(ask("op_DEMO0002", tomas.fp, DemoCircles.TOMAS, ms - 3L * 3600000, ms / 1000 - 3L * 3600, "waiting", 0,
          "Is the team offsite still on the 14th?", null));
        outgoing.add(ask("op_DEMO0003", dana.fp, DemoCircles.DANA, ms - 5L * 60000, ms / 1000 + 20L * 60, "queued", 0,
          "Do you know a good bookshop near your office?", null));
        outgoing.add(ask("op_DEMO0004", tomas.fp, DemoCircles.TOMAS, ms - 9L * 86400000, ms / 1000 - 9L * 86400, "closed", 0,
          "Can you send me the slides from Tuesday?", null));
      } catch (JSONException e) {
        throw new IllegalStateException(e);
      }
    }
    DemoCircles.sign(leaves, null);
  }

  /** A restored server (suslik://settings/demo-peers-restored): every group quarantined, and Tomas asks to rejoin Dana's group. */
  public static synchronized void restored () {
    long now = System.currentTimeMillis() / 1000;
    try {
      for (Peer p : peers.values()) if (!p.hub) p.state = "quarantined";
      cards.clear();
      cards.add(card("restore", "restored", null, null, now - 600, new JSONObject().put("groups", 2)));
      Peer tomas = peer("tomas");
      if (tomas != null) cards.add(card("rejoin-" + tomas.group, "rejoin", peer("dana").group, tomas.fp, now - 300, new JSONObject().put("old_leaf", 1)));
      cards.add(card("epoch-" + peer("dana").fp, "epoch_mismatch", peer("dana").group, peer("dana").fp, now - 200, new JSONObject()));
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  static JSONObject card (String id, String kind, String group, String peer, long at, JSONObject data) throws JSONException {
    return new JSONObject().put("id", id).put("kind", kind).put("group", group == null ? JSONObject.NULL : group)
      .put("peer", peer == null ? JSONObject.NULL : peer).put("at", at).put("data", data);
  }

  static JSONObject ask (String id, String peer, String person, long sentAt, long sendAt, String state, long answeredAt, String text, String answer) throws JSONException {
    return new JSONObject().put("id", id).put("peer", peer).put("person", person).put("sent_at", sentAt).put("send_at", sendAt).put("state", state)
      .put("answered_at", answeredAt > 0 ? answeredAt : JSONObject.NULL).put("text", text).put("lang", "en").put("answer", answer == null ? JSONObject.NULL : answer);
  }

  // ------------------------------------------------------------------------------------------ the routes

  static boolean ours (String p) {
    return p.equals(Peers.PEERS) || p.startsWith(Peers.PEERS + "/") || p.equals(Peers.OUTGOING);
  }

  static SusException error (int code, String detail, String c) {
    SusException e = new SusException(code, detail);
    try {
      e.body = new JSONObject().put("error", c).put("detail", detail).toString();
    } catch (JSONException ignored) { }
    return e;
  }

  static Map<String, Object> signed (JSONObject b) throws Chains.ChainException {
    Object s = b.opt("signed");
    if (!(s instanceof JSONObject)) throw new Chains.ChainException("bad_envelope");
    // {env, leaves, sig, content?}: a person.name's content row rides inside it
    return Dcbor.map(Dcbor.fromJsonValue(s), "signed");
  }

  /** The one leaf of [op] in a write, as frontdesk/peers.py's _one: exactly one, or the write is refused. */
  static Map<String, Object> one (List<Map<String, Object>> leaves, String op) throws Chains.ChainException {
    Map<String, Object> found = null;
    for (Map<String, Object> l : leaves) {
      if (op.equals(l.get("op"))) {
        if (found != null) throw new Chains.ChainException("bad_envelope");
        found = l;
      }
    }
    if (found == null) throw new Chains.ChainException("bad_envelope");
    return Dcbor.map(found.get("body"), "body");
  }

  static List<Map<String, Object>> leavesOf (Map<String, Object> wire, String... allowed) throws Chains.ChainException {
    List<Map<String, Object>> out = new ArrayList<>();
    java.util.Set<String> ok = new java.util.HashSet<>(java.util.Arrays.asList(allowed));
    for (Object o : Dcbor.list(wire.get("leaves"), "leaves")) {
      Map<String, Object> leaf = Dcbor.map(Dcbor.map(o, "a leaf").get("leaf"), "leaf");
      if (!ok.contains(leaf.get("op"))) throw new Chains.ChainException("bad_envelope");
      out.add(leaf);
    }
    return out;
  }

  /** The demo's pre-signed revocation, as fed-signer makes it: signed once by the root, kept, and posted unchanged. */
  static String notice () throws JSONException {
    Map<String, Object> signed = Circles.m("v", 1L, "kind", "revoked", "root", Proto.b64u(SELF), "fp", selfFp(), "ts", 1765000000000L);
    byte[] msg = Proto.concat(Proto.ascii(Peers.REVOCATION_LABEL), new byte[] {0}, Dcbor.encode(signed));
    org.bouncycastle.crypto.signers.Ed25519Signer s = new org.bouncycastle.crypto.signers.Ed25519Signer();
    s.init(true, SELF_KEY);
    s.update(msg, 0, msg.length);
    return new JSONObject().put("kind", "revoked").put("signed", Dcbor.toJson(signed)).put("sig", Proto.b64u(s.generateSignature())).toString();
  }

  /** POST /api/v1/peers/revocation: peer.revocation {agree_pub} checked (never appended), the notice wrapped to that key. */
  static Object revocation (JSONObject b) throws JSONException, Chains.ChainException {
    Map<String, Object> wire = signed(b);
    Map<String, Object> leaf = one(leavesOf(wire, "peer.revocation"), "peer.revocation");
    Object agree = leaf.get("agree_pub");
    if (!(agree instanceof String) || ((String) agree).length() != 87) {
      return error(400, "agree_pub is a P-256 key, SEC1 uncompressed, base64url", "bad_request");
    }
    DemoCircles.check(wire);
    String wrapped = Seal.sealP256((String) agree, Peers.REVOCATION_INFO, notice().getBytes(StandardCharsets.UTF_8));
    return new JSONObject().put("wrapped", wrapped).put("fp", selfFp()).toString();
  }

  static synchronized Object route (String method, String p, JSONObject b) throws JSONException, Chains.ChainException {
    if (p.equals(Peers.PEERS)) return list().toString();
    if (p.equals(Peers.OUTGOING)) {
      JSONArray a = new JSONArray();
      for (JSONObject o : outgoing) a.put(o);
      return new JSONObject().put("asks", a).toString();
    }
    if (p.equals(Peers.CARDS)) {
      JSONArray a = new JSONArray();
      for (JSONObject o : cards) a.put(o);
      return new JSONObject().put("cards", a).toString();
    }
    if (p.startsWith(Peers.CARDS + "/") && p.endsWith("/dismiss")) {
      String id = p.substring(Peers.CARDS.length() + 1, p.length() - "/dismiss".length());
      cards.removeIf(c -> id.equals(c.optString("id")));
      return "{}";
    }
    if (p.equals(Peers.INVITES)) return invite(b).toString();
    if (p.equals(Peers.REVOCATION)) return revocation(b);
    if (p.equals(Peers.ACCEPT)) return accept(b);
    if (p.equals(Peers.REJOIN)) {
      Map<String, Object> wire = signed(b);
      String group = Dcbor.str(one(leavesOf(wire, "peer.rejoin"), "peer.rejoin").get("group"), "group");
      DemoCircles.append(wire);
      for (Peer x : peers.values()) if (x.group.equals(group) || "quarantined".equals(x.state)) x.state = "rejoining";
      cards.removeIf(c -> "restored".equals(c.optString("kind")) || "quarantined".equals(c.optString("kind")));
      return new JSONObject().put("group", group).put("state", "rejoining").toString();
    }
    if (p.equals(Peers.REJOIN_ACCEPT)) {
      Map<String, Object> wire = signed(b);
      Map<String, Object> body = one(leavesOf(wire, "peer.add"), "peer.add");
      DemoCircles.append(wire);
      cards.removeIf(c -> "rejoin".equals(c.optString("kind")) && String.valueOf(body.get("peer")).equals(c.optString("peer")));
      return new JSONObject().put("group", body.get("group")).put("peer", body.get("peer")).toString();
    }
    // /api/v1/peers/:fp[/safety|/verify|/bind|/asks]
    String rest = p.substring(Peers.PEERS.length() + 1);
    int slash = rest.indexOf('/');
    String fp = slash < 0 ? rest : rest.substring(0, slash), what = slash < 0 ? "" : rest.substring(slash + 1);
    if (!Peers.isFp(fp)) return error(400, "not a Suslik's fingerprint", "bad_request");
    Peer peer = peers.get(fp);
    if (peer == null) return error(404, "no Suslik with that fingerprint is paired", "not_paired");
    switch (what) {
      case "safety":
        return new JSONObject().put("self", new JSONObject().put("fp", selfFp()).put("root", Proto.b64u(SELF)))
          .put("peer", new JSONObject().put("fp", peer.fp).put("root", Proto.b64u(peer.root))).put("version", 1).put("verified", peer.verified)
          .put("groups", new JSONArray(Peers.safetyNumber(SELF, peer.root))).toString();
      case "verify": {
        Map<String, Object> wire = signed(b);
        Map<String, Object> v = one(leavesOf(wire, "peer.verify"), "peer.verify");
        if (!fp.equals(v.get("peer")) || !fp.equals(v.get("fp_peer")) || !selfFp().equals(v.get("fp_self")) || !Long.valueOf(1).equals(v.get("version"))) {
          return error(400, "the verify names another Suslik", "bad_request");
        }
        DemoCircles.append(wire);
        peer.verified = true;
        return new JSONObject().put("peer", fp).put("verified", true).toString();
      }
      case "bind": {
        Map<String, Object> wire = signed(b);
        Map<String, Object> bound = one(leavesOf(wire, "asker.peer", "person.name"), "asker.peer");
        if (!fp.equals(bound.get("root"))) return error(400, "the binding names another Suslik", "bad_request");
        DemoCircles.append(wire);
        cards.removeIf(c -> ("paired-" + fp).equals(c.optString("id")));
        return new JSONObject().put("peer", fp).put("person", bound.get("person")).toString();
      }
      case "asks": {
        Map<String, Object> wire = signed(b);
        Map<String, Object> a = one(leavesOf(wire, "peer.ask"), "peer.ask");
        String text = b.optString("text");
        Object lang = b.opt("lang");
        Map<String, Object> frame = Circles.m("text", text, "owner_only", b.optBoolean("owner_only"));
        if (lang instanceof String) frame.put("lang", lang);
        if (!Peers.askable(text) || !a.equals(Circles.m("peer", fp, "type", "ask", "body_sha256", Proto.dhash(frame)))) {
          return error(400, "the approval is for another ask", "bad_request");
        }
        Peers.Binding bound = Peers.binding(DemoCircles.log(), fp);
        if (bound == null) return error(403, "that Suslik is not bound to a person, or was revoked", "not_bound");
        DemoCircles.check(wire);
        long ms = System.currentTimeMillis();
        String id = "op_DEMOASK" + (++asked);
        long sendAt = b.optBoolean("now") ? ms / 1000 : ms / 1000 + 15L * 60;
        outgoing.add(0, ask(id, fp, bound.person, ms, sendAt, "queued", 0, text, null));
        return new JSONObject().put("id", id).put("send_at", sendAt).put("state", "queued").toString();
      }
      case "": {
        if (!"DELETE".equals(method)) break;
        Map<String, Object> wire = signed(b);
        Map<String, Object> r = one(leavesOf(wire, "peer.remove", "asker.revoke"), "peer.remove");
        if (!fp.equals(r.get("peer"))) return error(400, "the remove names another Suslik", "bad_request");
        DemoCircles.append(wire);
        peers.remove(fp);
        for (Iterator<JSONObject> it = cards.iterator(); it.hasNext(); ) if (fp.equals(it.next().optString("peer"))) it.remove();
        return new JSONObject().put("removed", true).toString();
      }
      default:
        break;
    }
    return error(404, "Not found", "not_found");
  }

  static JSONObject list () throws JSONException {
    Map<String, Peers.Binding> bound = Peers.bindings(DemoCircles.log());
    JSONArray a = new JSONArray();
    for (Peer p : peers.values()) {
      Peers.Binding b = bound.get(p.fp);
      a.put(new JSONObject().put("fp", p.fp).put("endpoint", p.endpoint).put("verified", p.verified).put("blocked", p.blocked)
        .put("paired_at", p.pairedAt).put("group", p.group).put("hub", p.hub).put("state", p.state)
        .put("person", b == null ? JSONObject.NULL : b.person).put("asker", b == null ? JSONObject.NULL : b.asker));
    }
    return new JSONObject().put("self", new JSONObject().put("fp", selfFp()).put("endpoint", ENDPOINT)).put("peers", a);
  }

  static JSONObject invite (JSONObject b) throws JSONException, Chains.ChainException {
    Map<String, Object> wire = signed(b);
    one(leavesOf(wire, "peer.invite"), "peer.invite");
    DemoCircles.append(wire);
    Map<String, Object> payload = Circles.m("v", 1L, "endpoint", ENDPOINT, "group", Proto.b64u(Proto.random(32)), "token", Proto.b64u(Proto.random(16)),
      "fp", selfFp(), "suite", Peers.SUITE);
    String code = Proto.b64u(Dcbor.encode(payload));
    return new JSONObject().put("code", code).put("payload", Dcbor.toJson(payload)).put("expires", System.currentTimeMillis() / 1000 + 86400);
  }

  static Object accept (JSONObject b) throws JSONException, Chains.ChainException {
    Peers.Invite inv;
    try {
      inv = Peers.decode(b.optString("code"));
    } catch (Peers.InviteRefused e) {
      return error(e.failure == Peers.InviteFailure.SUITE ? 409 : 400,
        e.failure == Peers.InviteFailure.SUITE ? "this invite names another suite: update one of the apps" : "invite", "refused");
    }
    Map<String, Object> wire = signed(b);
    List<Map<String, Object>> leaves = leavesOf(wire, "peer.accept", "asker.peer", "person.name");
    Map<String, Object> acc = one(leaves, "peer.accept"), bound = one(leaves, "asker.peer");
    if (!inv.fp.equals(acc.get("fp")) || !inv.group.equals(acc.get("group")) || !String.valueOf(bound.get("root")).equals(acc.get("fp"))
      || !String.valueOf(bound.get("person")).equals(acc.get("person"))) {
      return error(400, "the binding names another Suslik or person than the accept", "bad_request");
    }
    if (inv.fp.equals(selfFp())) return error(400, "that is this Suslik's own invite", "bad_request");
    // the demo pairs only with its own invented invite (demoInviteCode): it has that Suslik's root, for the safety number
    if (!inv.fp.equals(Peers.fp(root("lea")))) return error(400, "the demo connects only to its own invented Suslik", "bad_request");
    DemoCircles.append(wire);
    Peer p = new Peer("lea", inv.endpoint, System.currentTimeMillis() / 1000);
    peers.put(p.fp, p);
    invites.put(inv.fp, p);
    return new JSONObject().put("peer", p.fp).put("group", p.group).put("verified", false).toString();
  }

  /** A demo invite to scan or open: an invented Suslik's (Mira's colleague, made up). */
  public static String demoInviteCode () {
    Map<String, Object> payload = Circles.m("v", 1L, "endpoint", "https://lea-brandt.example/federation/v1", "group", group("lea"),
      "token", Proto.b64u(java.util.Arrays.copyOf(root("lea-token"), 16)), "fp", Peers.fp(root("lea")), "suite", Peers.SUITE);
    return Proto.b64u(Dcbor.encode(payload));
  }
}

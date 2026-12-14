/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Circles phase 4 on the app's side: Suslik-to-Suslik pairing (docs/CIRCLES.md §9.2, §10.4, §14.1, §15). The peer
 * routes, the invite code, the safety number the app works out itself (federation/vectors/safety.json), who each peer
 * belongs to as the verified askers chain says, and the leaves of every signed write. Nothing a peer sends is read here
 * as an instruction: its fingerprint, group and endpoint are data to compare and to sign over, never to act on.
 */
public final class Peers {
  private Peers () { }

  public static final String PEERS = "/api/v1/peers";
  public static final String INVITES = PEERS + "/invites";
  public static final String ACCEPT = PEERS + "/accept";
  public static final String CARDS = PEERS + "/cards";
  public static final String REJOIN = PEERS + "/rejoin";
  public static final String REJOIN_ACCEPT = REJOIN + "/accept";
  public static final String OUTGOING = "/api/v1/asks/outgoing";
  public static final String REVOCATION = PEERS + "/revocation";
  /** Where a peer takes the pre-signed revocation, after its endpoint (which ends in /federation/v1). */
  public static final String NOTICE = "/notice";
  public static final String REVOCATION_INFO = "suslik-revocation-wrap-v1";
  static final String REVOCATION_LABEL = "suslik-revocation-v1";
  public static final int ENDPOINTS_MAX = 500;

  /** The MLS suite every invite must name (MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519 with X-Wing: 77). */
  public static final long SUITE = 77;
  /** The safety number's version (peer.verify's `version`, the safety QR's). */
  public static final long SAFETY_VERSION = 1;
  public static final int ITERATIONS = 5200;
  public static final int ASK_MAX = 1000;
  public static final int LANG_MAX = 35;
  static final byte[] SAFETY_LABEL = "suslik-safety-v1".getBytes(StandardCharsets.US_ASCII);
  public static final String SAFETY_QR_PREFIX = "suslik-safety:1:";

  private static final Pattern FP = Pattern.compile("[0-9a-f]{64}");
  private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{40,600}");
  private static final Pattern CARD_ID = Pattern.compile("[A-Za-z0-9_.:=-]{1,200}");

  public static boolean isFp (String s) {
    return s != null && FP.matcher(s).matches();
  }

  static String checkFp (String fp) {
    if (!isFp(fp)) throw new ProtoException("not a Suslik's fingerprint");
    return fp;
  }

  public static String peer (String fp) {
    return PEERS + "/" + checkFp(fp);
  }

  public static String safety (String fp) {
    return peer(fp) + "/safety";
  }

  public static String verify (String fp) {
    return peer(fp) + "/verify";
  }

  public static String bind (String fp) {
    return peer(fp) + "/bind";
  }

  public static String asks (String fp) {
    return peer(fp) + "/asks";
  }

  public static String dismiss (String card) {
    if (card == null || !CARD_ID.matcher(card).matches()) throw new ProtoException("not a card id");
    return CARDS + "/" + card + "/dismiss";
  }

  /**
   * A peer route's request body: {signed: the envelope (with its `content` rows, as phase 2's {env, leaves, sig,
   * content?}), and the route's own fields beside it (code, text, owner_only, lang)}. desk-core reads `signed`.
   */
  public static String requestBody (Map<String, Object> wire, Map<String, Object> extra) {
    Map<String, Object> signed = new LinkedHashMap<>(wire), b = new LinkedHashMap<>();
    b.put("signed", signed);
    if (extra != null) {
      for (Map.Entry<String, Object> e : extra.entrySet()) {
        if ("content".equals(e.getKey())) signed.put("content", e.getValue());
        else if (!"signed".equals(e.getKey())) b.put(e.getKey(), e.getValue());
      }
    }
    return Dcbor.toJson(b).toString();
  }

  // ------------------------------------------------------------------------------------------ fingerprints

  /** A Suslik's fingerprint: lowercase hex SHA-256 of its 32-byte Ed25519 root public key. */
  public static String fp (byte[] root) {
    if (root == null || root.length != 32) throw new ProtoException("a root key is 32 bytes");
    return Proto.hx(root);
  }

  /** The first 16 characters in groups of four: how a fingerprint is shown beside a name. */
  public static String shortFp (String fp) {
    if (!isFp(fp)) return "";
    return fp.substring(0, 4) + " " + fp.substring(4, 8) + " " + fp.substring(8, 12) + " " + fp.substring(12, 16);
  }

  // ------------------------------------------------------------------------------------------ the safety number

  /**
   * The safety number of two roots (§10.4): SHA-512 iterated 5,200 times over "suslik-safety-v1" ‖ the lower root ‖
   * the higher (sorted bytewise); the first 30 bytes as six 5-byte big-endian integers, each mod 10^10, each printed as
   * two groups of five digits. The same for both sides.
   */
  public static List<String> safetyNumber (byte[] rootA, byte[] rootB) {
    if (rootA == null || rootB == null || rootA.length != 32 || rootB.length != 32) throw new ProtoException("a root key is 32 bytes");
    boolean aFirst = compareUnsigned(rootA, rootB) <= 0;
    byte[] d = Proto.concat(SAFETY_LABEL, aFirst ? rootA : rootB, aFirst ? rootB : rootA);
    try {
      MessageDigest sha = MessageDigest.getInstance("SHA-512");
      for (int i = 0; i < ITERATIONS; i++) d = sha.digest(d);
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
    List<String> groups = new ArrayList<>(12);
    for (int c = 0; c < 6; c++) {
      long n = 0;
      for (int i = 0; i < 5; i++) n = (n << 8) | (d[c * 5 + i] & 0xffL);
      String ten = String.format(Locale.ROOT, "%010d", n % 10_000_000_000L);
      groups.add(ten.substring(0, 5));
      groups.add(ten.substring(5));
    }
    return Collections.unmodifiableList(groups);
  }

  static int compareUnsigned (byte[] a, byte[] b) {
    for (int i = 0; i < Math.min(a.length, b.length); i++) {
      int x = a[i] & 0xff, y = b[i] & 0xff;
      if (x != y) return x < y ? -1 : 1;
    }
    return Integer.compare(a.length, b.length);
  }

  /** The safety QR: suslik-safety:1:&lt;the lower fp&gt;:&lt;the higher&gt;, the two compared as strings. */
  public static String safetyQr (String fpA, String fpB) {
    checkFp(fpA);
    checkFp(fpB);
    boolean aFirst = fpA.compareTo(fpB) <= 0;
    return SAFETY_QR_PREFIX + (aFirst ? fpA : fpB) + ":" + (aFirst ? fpB : fpA);
  }

  /** What a scanned safety QR says about this pair. */
  public enum QrMatch { MATCH, OTHER_PAIR, NOT_SAFETY }

  public static QrMatch compareQr (String scanned, String selfFp, String peerFp) {
    String s = scanned == null ? "" : scanned.trim();
    if (!s.startsWith(SAFETY_QR_PREFIX)) return QrMatch.NOT_SAFETY;
    String[] p = s.substring(SAFETY_QR_PREFIX.length()).split(":", -1);
    if (p.length != 2 || !isFp(p[0]) || !isFp(p[1])) return QrMatch.NOT_SAFETY;
    return s.equals(safetyQr(selfFp, peerFp)) ? QrMatch.MATCH : QrMatch.OTHER_PAIR;
  }

  /** Why a safety answer is not shown. */
  public enum SafetyFailure {
    /** A root does not hash to the fingerprint beside it, or is not 32 bytes. */
    ROOT_MISMATCH,
    /** The server's own root is not the one root.pin pinned (or nothing is pinned yet). */
    NOT_PINNED,
    /** The answer is about another Suslik than the one asked for. */
    OTHER_PEER,
    /** A safety version this app does not know: update the app. */
    VERSION,
  }

  /** The safety number worked out here from both roots, after every check; never the server's `groups`. */
  public static final class Safety {
    public final String selfFp, peerFp;
    public final List<String> groups;
    public final boolean verified;
    public final SafetyFailure failure;

    Safety (String selfFp, String peerFp, List<String> groups, boolean verified, SafetyFailure failure) {
      this.selfFp = selfFp;
      this.peerFp = peerFp;
      this.groups = groups;
      this.verified = verified;
      this.failure = failure;
    }

    public boolean ok () {
      return failure == null;
    }

    public String qr () {
      return safetyQr(selfFp, peerFp);
    }

    /** The twelve groups as three lines of four, as both owners read them out. */
    public List<String> lines () {
      List<String> out = new ArrayList<>(3);
      for (int i = 0; i < groups.size(); i += 4) out.add(String.join(" ", groups.subList(i, Math.min(i + 4, groups.size()))));
      return out;
    }
  }

  static Safety refused (SafetyFailure f) {
    return new Safety(null, null, Collections.<String>emptyList(), false, f);
  }

  /**
   * Checks GET /api/v1/peers/:fp/safety ({self: {fp, root}, peer: {fp, root}, version, verified}) against [pinnedSelf]
   * (root.pin's obj in the verified askers chain) and [peerFp], and works the number out from the two roots.
   */
  public static Safety checkSafety (Map<String, Object> answer, String pinnedSelf, String peerFp) {
    try {
      Object v = answer.get("version");
      if (!(v instanceof Long) || (Long) v != SAFETY_VERSION) return refused(SafetyFailure.VERSION);
      Map<String, Object> self = Dcbor.map(answer.get("self"), "self"), peer = Dcbor.map(answer.get("peer"), "peer");
      String sfp = Dcbor.str(self.get("fp"), "fp"), pfp = Dcbor.str(peer.get("fp"), "fp");
      byte[] sroot = Proto.unb64u(Dcbor.str(self.get("root"), "root")), proot = Proto.unb64u(Dcbor.str(peer.get("root"), "root"));
      if (sroot.length != 32 || proot.length != 32 || !isFp(sfp) || !isFp(pfp) || !fp(sroot).equals(sfp) || !fp(proot).equals(pfp)) {
        return refused(SafetyFailure.ROOT_MISMATCH);
      }
      if (pinnedSelf == null || !pinnedSelf.equals(sfp)) return refused(SafetyFailure.NOT_PINNED);
      if (!pfp.equals(peerFp) || pfp.equals(sfp)) return refused(SafetyFailure.OTHER_PEER);
      return new Safety(sfp, pfp, safetyNumber(sroot, proot), Boolean.TRUE.equals(answer.get("verified")), null);
    } catch (ProtoException e) {
      return refused(SafetyFailure.ROOT_MISMATCH);
    }
  }

  // ------------------------------------------------------------------------------------------ the invite code

  /** Why an invite is refused. */
  public enum InviteFailure {
    /** Not an invite: cut off, mangled, or another kind of code. */
    BAD,
    /** An invite for another MLS suite: one of the apps needs an update. */
    SUITE,
    /** This Suslik's own invite. */
    SELF,
  }

  public static final class InviteRefused extends ProtoException {
    public final InviteFailure failure;

    InviteRefused (InviteFailure failure) {
      super("invite: " + failure.name().toLowerCase(Locale.ROOT));
      this.failure = failure;
    }
  }

  /** A decoded invite: {v: 1, endpoint, group (base64url, 32 bytes), token, fp, suite: 77}. */
  public static final class Invite {
    public final String code, endpoint, group, token, fp;

    Invite (String code, String endpoint, String group, String token, String fp) {
      this.code = code;
      this.endpoint = endpoint;
      this.group = group;
      this.token = token;
      this.fp = fp;
    }

    /** The other Suslik's address as a host, to show beside the fingerprint (never opened). */
    public String host () {
      String e = endpoint.substring("https://".length());
      int slash = e.indexOf('/');
      return slash < 0 ? e : e.substring(0, slash);
    }
  }

  /** Decodes an invite code (base64url, no padding, of the dCBOR payload); refuses another suite and anything odd. */
  public static Invite decode (String code) {
    if (code == null || !CODE.matcher(code).matches()) throw new InviteRefused(InviteFailure.BAD);
    Map<String, Object> p;
    try {
      p = Dcbor.map(Dcbor.decode(Proto.unb64u(code)), "invite");
    } catch (RuntimeException e) {
      throw new InviteRefused(InviteFailure.BAD);
    }
    if (p.containsKey("suite") && !Long.valueOf(SUITE).equals(p.get("suite"))) throw new InviteRefused(InviteFailure.SUITE);
    Object endpoint = p.get("endpoint"), group = p.get("group"), token = p.get("token"), fp = p.get("fp");
    if (!Long.valueOf(1).equals(p.get("v")) || !p.containsKey("suite") || p.size() != 6 || !(endpoint instanceof String)
      || !((String) endpoint).startsWith("https://") || ((String) endpoint).length() > 300 || !(fp instanceof String) || !isFp((String) fp)
      || !(group instanceof String) || !(token instanceof String)) {
      throw new InviteRefused(InviteFailure.BAD);
    }
    try {
      if (Proto.unb64u((String) group).length != 32 || Proto.unb64u((String) token).length != 16) throw new InviteRefused(InviteFailure.BAD);
    } catch (InviteRefused e) {
      throw e;
    } catch (ProtoException e) {
      throw new InviteRefused(InviteFailure.BAD);
    }
    return new Invite(code, (String) endpoint, (String) group, (String) token, (String) fp);
  }

  private static final Pattern LINK = Pattern.compile(
    "^(?:(?:suslik|suslik-exp)://peer/?|https://[A-Za-z0-9.-]+(?::\\d+)?(?:/[A-Za-z0-9._~-]+)*/peer/?)(?:\\?(?:[^#]*&)?c=([^&#]*)[^#]*)?(?:#(.*))?$",
    Pattern.CASE_INSENSITIVE);

  /**
   * The code in what was scanned or opened: suslik://peer#&lt;code&gt; (iPhone and Mac), suslik://peer?c=&lt;code&gt;
   * (Android, from the landing page's intent link, whose fragment is the intent's own), the same with suslik-exp:// for
   * Suslik Exp, the landing link https://&lt;server&gt;/peer#&lt;code&gt; a QR holds, or a bare code. Null when there is
   * none; whether it is an invite is [decode]'s to say.
   */
  public static String codeOf (String text) {
    if (text == null) return null;
    String t = text.trim();
    if (CODE.matcher(t).matches()) return t;
    Matcher m = LINK.matcher(t);
    if (!m.matches()) return null;
    String c = m.group(2) != null && !m.group(2).isEmpty() ? m.group(2) : m.group(1);
    return c != null && CODE.matcher(c).matches() ? c : null;
  }

  /** Whether [text] is a peer link at all (to route it here and nowhere else). */
  public static boolean isPeerLink (String text) {
    return text != null && LINK.matcher(text.trim()).matches();
  }

  /**
   * The QR and the link an invite is shown as: &lt;server&gt;/peer#&lt;code&gt;, [server] the gateway's https URL (or its
   * host); the code is in the fragment, which never reaches a server.
   */
  public static String link (String server, String code) {
    if (server == null || server.isEmpty() || server.contains("#") || server.contains("?") || server.startsWith("http://")) throw new ProtoException("not a server");
    if (code == null || !CODE.matcher(code).matches()) throw new ProtoException("not an invite code");
    String base = server.startsWith("https://") ? server : "https://" + server;
    while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
    return base + "/peer#" + code;
  }

  /**
   * POST /api/v1/peers/invites' answer checked before the QR is shown: the code is the payload, and its fp is this
   * Suslik's own (root.pin); otherwise the server would have this phone show another Suslik's invite.
   */
  public static Invite checkOwnInvite (String code, Map<String, Object> payload, String pinnedSelf) {
    Invite inv = decode(code);
    if (pinnedSelf == null || !pinnedSelf.equals(inv.fp)) throw new InviteRefused(InviteFailure.BAD);
    if (payload != null && (!inv.fp.equals(payload.get("fp")) || !inv.group.equals(payload.get("group")) || !inv.endpoint.equals(payload.get("endpoint")))) {
      throw new InviteRefused(InviteFailure.BAD);
    }
    return inv;
  }

  // ------------------------------------------------------------------------------------------ the verified log

  /** This Suslik's own fingerprint: root.pin's obj, newest first, in the verified askers chain; null before it. */
  public static String selfFp (CircleLog log) {
    if (log == null || !log.verified()) return null;
    Chains.Record r = log.state().latestOp("askers", "root.pin");
    return r != null && isFp(r.obj()) ? r.obj() : null;
  }

  /** Who a peer belongs to: the asker.peer binding (asker id, person), unless asker.revoke revoked it since. */
  public static final class Binding {
    public final String asker, person, root;

    Binding (String asker, String person, String root) {
      this.asker = asker;
      this.person = person;
      this.root = root;
    }
  }

  /** Every standing binding, by root fingerprint (the server's binding(), from this device's own replay). */
  public static Map<String, Binding> bindings (CircleLog log) {
    Map<String, Binding> out = new LinkedHashMap<>();
    if (log == null || !log.verified()) return out;
    for (Chains.Record r : log.state().records.get("askers")) {
      Map<String, Object> b = r.body();
      if ("asker.peer".equals(r.op()) && b.get("root") instanceof String && b.get("person") instanceof String) {
        out.put((String) b.get("root"), new Binding(r.obj(), (String) b.get("person"), (String) b.get("root")));
      } else if ("asker.revoke".equals(r.op())) {
        Object asker = b.get("asker");
        out.values().removeIf(x -> x.asker.equals(asker));
      }
    }
    return out;
  }

  public static Binding binding (CircleLog log, String fp) {
    return bindings(log).get(fp);
  }

  /** The peer bound to [person], newest binding first; null when none. */
  public static String peerOf (CircleLog log, String person) {
    String found = null;
    for (Binding b : bindings(log).values()) if (b.person.equals(person)) found = b.root;
    return found;
  }

  // ------------------------------------------------------------------------------------------ leaves

  static Map<String, Object> m (Object... kv) {
    return Circles.m(kv);
  }

  /** peer.invite {invite: 32 random hex chars, person?}, obj "invite:&lt;invite&gt;". */
  public static Map<String, Object> invite (CircleLog log, String person) {
    String inv = Proto.hex(Proto.random(16));
    Map<String, Object> body = m("invite", inv);
    if (person != null) body.put("person", person);
    return Circles.change(log, "changes", "peer.invite", "invite:" + inv, body);
  }

  /** A new asker id for a binding: "as_" and 8 base32 characters, new per binding. */
  public static String newAsker () {
    return Circles.newId("as_");
  }

  /** asker.peer (askers): {person, root: fp}, obj the asker id. */
  public static Map<String, Object> askerPeer (CircleLog log, String asker, String person, String fp) {
    return Circles.change(log, "askers", "asker.peer", asker, m("person", person, "root", checkFp(fp)));
  }

  /**
   * Accepting an invite: one envelope with peer.accept {group, fp, person} (obj "peer:&lt;fp&gt;") and asker.peer
   * {person, root: fp}; the caller adds person.name first for someone new.
   */
  public static List<Map<String, Object>> accept (CircleLog log, Invite inv, String person, String asker) {
    List<Map<String, Object>> out = new ArrayList<>();
    out.add(Circles.change(log, "changes", "peer.accept", "peer:" + inv.fp, m("group", inv.group, "fp", inv.fp, "person", person)));
    out.add(askerPeer(log, asker, person, inv.fp));
    return out;
  }

  /** peer.verify {peer, fp_self, fp_peer, version: 1}, obj "verify:&lt;peer&gt;": the owners compared safety numbers. */
  public static Map<String, Object> verifyLeaf (CircleLog log, Safety s) {
    if (s == null || !s.ok()) throw new ProtoException("only a checked safety number is verified");
    return Circles.change(log, "changes", "peer.verify", "verify:" + s.peerFp,
      m("peer", s.peerFp, "fp_self", s.selfFp, "fp_peer", s.peerFp, "version", SAFETY_VERSION));
  }

  /** Remove: peer.remove {peer, block} (obj "peer:&lt;fp&gt;") and, when it is bound, asker.revoke {asker} (askers). */
  public static List<Map<String, Object>> remove (CircleLog log, String fp, boolean block) {
    List<Map<String, Object>> out = new ArrayList<>();
    out.add(Circles.change(log, "changes", "peer.remove", "peer:" + checkFp(fp), m("peer", fp, "block", block)));
    Binding b = binding(log, fp);
    if (b != null) out.add(Circles.change(log, "askers", "asker.revoke", b.asker, m("asker", b.asker)));
    return out;
  }

  /** peer.rejoin {group}, obj "rejoin:&lt;group&gt;": rejoin one quarantined group after a restore. */
  public static Map<String, Object> rejoin (CircleLog log, String group) {
    checkGroup(group);
    return Circles.change(log, "changes", "peer.rejoin", "rejoin:" + group, m("group", group));
  }

  /** peer.add {group, peer}, obj "add:&lt;group&gt;:&lt;peer&gt;": the hub's owner lets a restored peer back in. */
  public static Map<String, Object> add (CircleLog log, String group, String peer) {
    checkGroup(group);
    return Circles.change(log, "changes", "peer.add", "add:" + group + ":" + checkFp(peer), m("group", group, "peer", peer));
  }

  static void checkGroup (String group) {
    if (group == null || Proto.unb64u(group).length != 32) throw new ProtoException("not a group id");
  }

  /** An ask to another Suslik: the body as sent, its hash, and the approval leaf over it. */
  public static final class Ask {
    public final Map<String, Object> body;
    public final String bodySha;
    public final Map<String, Object> leaf;

    Ask (Map<String, Object> body, String bodySha, Map<String, Object> leaf) {
      this.body = body;
      this.bodySha = bodySha;
      this.leaf = leaf;
    }

    /** The request body beside the envelope: {text, owner_only, lang?}. */
    public Map<String, Object> extra () {
      return new LinkedHashMap<>(body);
    }
  }

  /** Whether [text] can be asked: not blank, at most 1000 characters (code points, as the server counts). */
  public static boolean askable (String text) {
    if (text == null || text.trim().isEmpty()) return false;
    String t = Normalizer.normalize(text, Normalizer.Form.NFC);
    return t.codePointCount(0, t.length()) <= ASK_MAX;
  }

  /**
   * peer.ask {peer, type: "ask", body_sha256: dhash({text, owner_only, lang?})}, obj "ask:&lt;body_sha256&gt;": an
   * approval of exactly this body, never appended. The text is put in NFC first; lang only when it is set.
   */
  public static Ask ask (CircleLog log, String fp, String text, boolean ownerOnly, String lang) {
    checkFp(fp);
    if (!askable(text)) throw new ProtoException("an ask is 1 to 1000 characters");
    if (lang != null && (lang.isEmpty() || lang.length() > LANG_MAX)) lang = null;
    Map<String, Object> body = m("text", Normalizer.normalize(text, Normalizer.Form.NFC), "owner_only", ownerOnly);
    if (lang != null) body.put("lang", lang);
    String sha = Proto.dhash(body);
    Map<String, Object> leaf = Circles.change(log, "changes", "peer.ask", "ask:" + sha, m("peer", fp, "type", "ask", "body_sha256", sha));
    return new Ask(body, sha, leaf);
  }

  // ------------------------------------------------------------------------------------------ the pre-signed revocation

  /**
   * peer.revocation {agree_pub} (changes), obj "revocation:&lt;first 32 hex of sha256(agree_pub bytes)&gt;": this
   * device asks for its own copy of the pre-signed revocation, wrapped to its P-256 key-agreement key (SEC1
   * uncompressed, base64url, 87 characters). An approval only, never appended.
   */
  public static Map<String, Object> revocationLeaf (CircleLog log, String agreePub) {
    byte[] k = agreePub == null || agreePub.length() != 87 ? null : Proto.unb64u(agreePub);
    if (k == null || k.length != 65 || k[0] != 4) throw new ProtoException("agree_pub is a P-256 key, SEC1 uncompressed");
    Proto.loadPub(agreePub);
    return Circles.change(log, "changes", "peer.revocation", "revocation:" + Proto.hx(k).substring(0, 32), m("agree_pub", agreePub));
  }

  /**
   * Opens the answer's `wrapped` (HPKE, DHKEM(P-256), info "suslik-revocation-wrap-v1") with this device's
   * key-agreement key and checks what is inside before it is kept: the notice {kind: "revoked", signed: {v: 1, kind:
   * "revoked", root, fp, ts}, sig}, for this Suslik's own pinned root, signed by that root. Returns the notice exactly
   * as it came, to be posted unchanged; anything else throws.
   */
  public static String openRevocation (Seal.Agreement agree, String agreePub, String wrapped, String pinnedSelf) {
    if (pinnedSelf == null) throw new ProtoException("no pinned root to check the revocation against");
    String notice = new String(Seal.openP256(agree, agreePub, REVOCATION_INFO, wrapped), StandardCharsets.UTF_8);
    checkNotice(notice, pinnedSelf);
    return notice;
  }

  /** The checks of [openRevocation] on a notice already opened (also before posting a kept one). */
  public static void checkNotice (String notice, String pinnedSelf) {
    Map<String, Object> n = Dcbor.map(Dcbor.fromJson(notice), "the revocation");
    if (n.size() != 3 || !"revoked".equals(n.get("kind"))) throw new ProtoException("not a revocation notice");
    Map<String, Object> signed = Dcbor.map(n.get("signed"), "the revocation statement");
    byte[] root = Proto.unb64u(Dcbor.str(signed.get("root"), "root"));
    if (signed.size() != 5 || !Long.valueOf(1).equals(signed.get("v")) || !"revoked".equals(signed.get("kind"))
      || !(signed.get("ts") instanceof Long) || root.length != 32 || !fp(root).equals(signed.get("fp"))) {
      throw new ProtoException("not a revocation statement");
    }
    if (!fp(root).equals(pinnedSelf)) throw new ProtoException("the revocation is for another Suslik");
    byte[] sig = Proto.unb64u(Dcbor.str(n.get("sig"), "sig"));
    byte[] msg = Proto.concat(Proto.ascii(REVOCATION_LABEL), new byte[] {0}, Dcbor.encode(signed));
    org.bouncycastle.crypto.signers.Ed25519Signer v = new org.bouncycastle.crypto.signers.Ed25519Signer();
    v.init(false, new org.bouncycastle.crypto.params.Ed25519PublicKeyParameters(root, 0));
    v.update(msg, 0, msg.length);
    if (sig.length != 64 || !v.verifySignature(sig)) throw new ProtoException("the revocation's signature does not hold");
  }

  /**
   * Where the notice goes for a peer: its endpoint (https, ending in /federation/v1, as the peers list gives it) and
   * /notice; null for anything else, which is skipped rather than posted to.
   */
  public static String noticeUrl (String endpoint) {
    if (endpoint == null || !endpoint.startsWith("https://") || !endpoint.endsWith("/federation/v1")) return null;
    String host = endpoint.substring("https://".length());
    if (host.startsWith("/") || host.contains("?") || host.contains("#") || host.contains("@") || host.contains(" ")) return null;
    return endpoint + NOTICE;
  }

  /**
   * The address a peer's endpoint names, to show beside it ("fed.example.net"): the host of an https endpoint, or null
   * for anything else. Only ever shown, never followed.
   */
  public static String host (String endpoint) {
    if (endpoint == null || !endpoint.startsWith("https://")) return null;
    String host = endpoint.substring("https://".length());
    int slash = host.indexOf('/');
    if (slash >= 0) host = host.substring(0, slash);
    if (host.isEmpty() || host.length() > 253 || !host.matches("[A-Za-z0-9.:-]+")) return null;
    return host.toLowerCase(java.util.Locale.ROOT);
  }

  /** The peers' endpoints to keep beside the notice: [kept] and those in a peers list answer, each once. */
  public static List<String> endpoints (List<String> kept, Map<String, Object> peersAnswer) {
    java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
    if (kept != null) for (String e : kept) if (noticeUrl(e) != null) out.add(e);
    Object peers = peersAnswer == null ? null : peersAnswer.get("peers");
    if (peers instanceof List) {
      for (Object p : (List<?>) peers) {
        Object e = p instanceof Map ? ((Map<?, ?>) p).get("endpoint") : null;
        if (e instanceof String && noticeUrl((String) e) != null) out.add((String) e);
      }
    }
    List<String> list = new ArrayList<>(out);
    return list.size() > ENDPOINTS_MAX ? list.subList(list.size() - ENDPOINTS_MAX, list.size()) : list;
  }
}

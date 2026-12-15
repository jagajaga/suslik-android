/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The digest's calendar, trip, new-event and lapsed-mark questions (docs/CIRCLES.md §8.5, §15.2; suslik docs/API.md
 * GET /api/v1/asks/digest `questions`): signed by the component that made them (the day signer or desk-export, kind
 * `digest`) and sealed to the approver devices (purpose `digest`). desk-core relays them and cannot read them; the app
 * verifies the signature, checks that the signed item names these sealed bytes, opens the seal with its audit key and
 * shows the words inside it, which the sealing component wrote from the language pack.
 */
public final class Digest {
  private Digest () { }

  /**
   * The signed item {obj, sig, by} of a question ({v, k: "digest", id, kind, seq, sealed_sha256}), and its sealed text:
   * true only when both hold and its seq is above [lastSeq], the newest the app saw from that signer.
   */
  public static boolean verify (CircleLog log, Map<String, Object> item, String sealed, long lastSeq) {
    if (log == null || !log.verified() || item == null) return false;
    Object by = item.get("by");
    if (!"day-signer".equals(by) && !"desk-export".equals(by)) return false;
    String pub = AskCard.key(log.state(), (String) by);
    Map<String, Object> obj = AskCard.map(item.get("obj"));
    if (pub == null || !Proto.componentVerify(pub, (String) by, "digest", obj, AskCard.str(item, "sig"))) return false;
    if (!(obj.get("seq") instanceof Long) || (Long) obj.get("seq") <= lastSeq) return false;
    try {
      return Proto.hx(Proto.unb64u(sealed)).equals(obj.get("sealed_sha256"));
    } catch (ProtoException e) {
      return false;
    }
  }

  /**
   * The question inside the seal: dCBOR {v, kind, text, detail, answers: [{id, label, change: {chain, op, obj, body}}]}.
   * Throws when the audit key does not open it.
   */
  public static Map<String, Object> open (byte[] auditSeed, String sealed) {
    Map<String, Object> q = Dcbor.map(Dcbor.decode(Seal.open(auditSeed, "digest", sealed)), "a digest question");
    if (!Long.valueOf(Proto.VERSION).equals(q.get("v")) || !(q.get("text") instanceof String) || !(q.get("answers") instanceof java.util.List)) {
      throw new ProtoException("not a digest question");
    }
    return q;
  }

  /**
   * The question kinds desk-core's digest builds (desk_digest.py at e7800330): only these render from a server's answer.
   * A trip, a new event or a kind the app does not know renders nothing: no card, no chips, no dead button.
   */
  public static final Set<String> SERVER_KINDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList("calendar", "seen", "lapsed")));

  /** The demo's own trip question (core DemoCircles), shown only while the demo answers, never from a server. */
  public static final Set<String> DEMO_KINDS = Collections.unmodifiableSet(new HashSet<>(Collections.singletonList("trip")));

  /**
   * Whether an opened question is shown: its signed kind and its sealed kind agree, and desk-core builds it; the demo's
   * own kinds only when [demo] (the app's demo front desk answers, no server does).
   */
  public static boolean shown (Map<String, Object> obj, Map<String, Object> q, boolean demo) {
    Object kind = obj == null ? null : obj.get("kind");
    if (!(kind instanceof String) || !kind.equals(q.get("kind"))) return false;
    return SERVER_KINDS.contains(kind) || demo && DEMO_KINDS.contains(kind);
  }

  /** What tells the app the newest seq it saw from a signer. */
  public interface Seqs {
    long last (String signer);
  }

  /**
   * The digest's questions ({id, item, sealed}) the Asks screen shows, by id: each verified, opened with [auditSeed]
   * and of a kind it may show ([shown]); any other is left out whole.
   */
  public static Map<String, Map<String, Object>> openAll (CircleLog log, org.json.JSONArray questions, byte[] auditSeed, Seqs seqs, boolean demo) {
    Map<String, Map<String, Object>> out = new LinkedHashMap<>();
    if (questions == null) return out;
    for (int i = 0; i < questions.length(); i++) {
      org.json.JSONObject q = questions.optJSONObject(i);
      if (q == null) continue;
      try {
        Map<String, Object> item = Dcbor.map(Dcbor.fromJsonValue(q.getJSONObject("item")), "item");
        String sealed = q.getString("sealed");
        if (!(item.get("by") instanceof String) || !verify(log, item, sealed, seqs.last((String) item.get("by")))) continue;
        Map<String, Object> opened = open(auditSeed, sealed);
        if (!shown(AskCard.map(item.get("obj")), opened, demo)) continue;
        out.put(q.getString("id"), opened);
      } catch (Exception e) {
        // a question that does not check out (Android's JSONException is checked) is not shown
      }
    }
    return out;
  }

  /** The change leaf the chosen answer signs: exactly its `change`, at the base_version the app's log gives. */
  public static Map<String, Object> answerLeaf (CircleLog log, Map<String, Object> answer) {
    Map<String, Object> c = Dcbor.map(answer.get("change"), "an answer's change");
    String chain = Dcbor.str(c.get("chain"), "chain"), obj = Dcbor.str(c.get("obj"), "obj");
    return Proto.changeLeaf(chain, Dcbor.str(c.get("op"), "op"), obj, log.version(chain, obj), Dcbor.map(c.get("body"), "body"));
  }
}

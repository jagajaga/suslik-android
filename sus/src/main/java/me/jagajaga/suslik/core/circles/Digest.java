/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import java.util.Map;

/**
 * The digest's calendar, trip, new-event and lapsed-mark questions (docs/CIRCLES.md §8.5, §15.2; suslik docs/API.md
 * GET /api/v1/asks/digest `questions`): signed by the component that made them (the day signer or desk-export, kind
 * `digest`) and sealed to the approver devices (purpose `digest`). desk-core relays them and cannot read them; the app
 * verifies the signature, checks that the signed item names these sealed bytes, opens the seal with its audit key and
 * shows the words inside it, which the sealing component wrote from the language pack.
 */
public final class Digest {
  private Digest () { }

  /** The signed item {obj, sig, by} of a question, and its sealed text: true only when both hold. */
  public static boolean verify (CircleLog log, Map<String, Object> item, String sealed) {
    if (log == null || !log.verified() || item == null) return false;
    Object by = item.get("by");
    if (!"day-signer".equals(by) && !"desk-export".equals(by)) return false;
    String pub = AskCard.key(log.state(), (String) by);
    Map<String, Object> obj = AskCard.map(item.get("obj"));
    if (pub == null || !Proto.componentVerify(pub, (String) by, "digest", obj, AskCard.str(item, "sig"))) return false;
    try {
      return Proto.hx(Proto.unb64u(sealed)).equals(obj.get("sealed_sha256"));
    } catch (ProtoException e) {
      return false;
    }
  }

  /** The question inside the seal: dCBOR {text, answers: [{id, label}]}. Throws when the audit key does not open it. */
  public static Map<String, Object> open (byte[] auditSeed, String sealed) {
    return Dcbor.map(Dcbor.decode(Seal.open(auditSeed, "digest", sealed)), "a digest question");
  }
}

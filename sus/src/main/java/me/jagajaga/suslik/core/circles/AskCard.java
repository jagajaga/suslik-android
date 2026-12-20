/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One ask's card as the owner's app sees it (docs/CIRCLES.md §8.2–§8.4, §15.2; PROTOCOL.md §10; suslik docs/API.md
 * "Asks"). The app verifies every card and refuses one that fails: desk-core's signature (kind `card`) against the
 * genesis' desk-core key; the question's canonical ask against its asker assertion, under a credential the askers chain
 * accepts for that asker; the parse against desk-llm-proxy's key and the same ask; the flag statement against the day
 * signer's; the receipt against desk-gate's. It then works out "ready" itself from those signed inputs, whatever the
 * card's `ready` says, and builds the decision leaves from the exact card it verified.
 */
public final class AskCard {
  public static final Set<String> QUOTE_INTENTS = Proto.set("recommendation", "preference", "status");
  /** Intents whose answer tells something about days: each of those needs the day signer's statement ({@link #days}). */
  public static final Set<String> DAY_INTENTS = Proto.set("availability", "plans", "meeting_request", "whereabouts");

  /** What the day signer's signed statement says of the days a draft tells. */
  public enum Days {
    /** It tells no days (a quote, a polite no, his own words). */
    NONE,
    /** Nothing on them is hidden. */
    CLEAR,
    /** Something on them is: the draft goes alone, under its warning, signed `flagged: true`. */
    WARNED,
    /** No statement over all of them yet: the draft cannot be sent. */
    CHECKING,
    /** The statement has run out and a new one is on its way: the same. */
    CHECKED_AGAIN
  }

  /** Why a card is refused (shown as card.failed, never with the card's own words). */
  public enum Failure { NONE, UPDATE, CARD_SIGNATURE, QUESTION, ASSERTION, PARSE, FLAG, RECEIPT, NO_LOG }

  public final Map<String, Object> item;
  public final Map<String, Object> card;
  public final String cardSha;
  public Failure failure = Failure.NONE;
  public String failureDetail = "";
  /** The credential (its key hash) whose assertion carried the question. */
  public String credSha;
  public boolean ready;
  /** The app's ready code (words ready.&lt;code&gt;). */
  public String readyCode = "no_draft";
  public boolean receiptVerified, flagVerified, parseVerified, deviceConfirmed;
  /** The drafter's reply ({@link #suggestion}), read and verified with the card; null where there is none to show. */
  private Suggestion suggestion;

  private AskCard (Map<String, Object> item, Map<String, Object> card, String cardSha) {
    this.item = item;
    this.card = card;
    this.cardSha = cardSha;
  }

  public boolean ok () {
    return failure == Failure.NONE;
  }

  /**
   * Not checked yet: refused only because this phone's log has not verified, while nothing says it will not
   * ([logFailed] false: it is still loading, or the network is away). Such a card is "checking", never "failed": only a
   * refusal of the card itself, or a log that did not verify, is a failure.
   */
  public boolean waitsForLog (boolean logFailed) {
    return failure == Failure.NO_LOG && !logFailed;
  }

  /**
   * The open list's "declined just now" (suslik#250: {until, person, title, line, tell_no}): he declined it, quietly,
   * and until [until] the one thing it takes is "Tell {person} no". Null when it has none or its time is over.
   */
  public Map<String, Object> declined (long nowMs) {
    Map<String, Object> d = map(item.get("declined"));
    return d.get("until") instanceof Number && ((Number) d.get("until")).longValue() > nowMs ? d : null;
  }

  /** Declined, whether or not "Tell {person} no" is still open: it waits for nothing more from him. */
  public boolean wasDeclined () {
    return item.get("declined") instanceof Map;
  }

  // ------------------------------------------------------------------------------------------ fields

  public String id () {
    return str(card, "id");
  }

  public String ask () {
    return str(card, "ask");
  }

  public String person () {
    return str(card, "person");
  }

  public String asker () {
    return str(card, "asker");
  }

  public String circle () {
    return str(card, "circle");
  }

  public String state () {
    return str(card, "state");
  }

  public Map<String, Object> question () {
    return map(card.get("question"));
  }

  public Map<String, Object> askObj () {
    return map(question().get("ask"));
  }

  public String questionText () {
    return str(askObj(), "text");
  }

  public boolean ownerOnly () {
    return Boolean.TRUE.equals(askObj().get("owner_only"));
  }

  public Map<String, Object> body () {
    return map(card.get("body"));
  }

  public boolean hasBody () {
    return card.get("body") instanceof Map;
  }

  /**
   * Whether this card's last draft check came back held (the item's `check`, PROTOCOL.md §10): it is never ready, never
   * in a batch and never sent in one tap; only Edit's second step, after the held reason was shown, may confirm it.
   */
  public boolean held () {
    if (!(item.get("check") instanceof Map)) return false;
    Map<String, Object> check = map(item.get("check"));
    if (!(check.get("verdict") instanceof Map)) return false;
    Map<String, Object> v = map(check.get("verdict"));
    return v.get("obj") instanceof Map && "held".equals(map(v.get("obj")).get("class"));
  }

  /** Ready codes that hold a whole card, not a part (PROTOCOL.md 8.4): the card says why in a reason row. */
  public static final Set<String> HELD_WHOLE = Proto.set("suspended", "no_approval");

  /**
   * Whether the card shows what Suslik wrote (its ready suggestion) as its answer: whenever there is one, also on a card
   * waiting for its first standard answer (no_approval). The card has one text, Suslik's (the owner's decision on
   * automatic answers, 2026-12-19: what goes is Suslik's answer, never the template).
   */
  public boolean showsSuggestion (long nowMs) {
    return suggestion != null && suggestion.isReady();
  }

  /**
   * What the card's Send signs, or null when it has no Send: the answer the card shows is the answer signed, never
   * another. A card that shows a ready suggestion ({@link #showsSuggestion}) sends exactly its text as his own words
   * (kind owner, draft-checked before it is signed: {@link Send#check} is added then), or nothing while it is held, on
   * hold or its days are not checked; never the template underneath it. Any other card sends the template it shows
   * ({@link #sendableInOneTap}).
   */
  public Send cardSend (long nowMs) {
    if (awaitsConfirm()) return null;
    if (showsSuggestion(nowMs)) {
      if (!ok() || !open() || !daysChecked(nowMs) || "suspended".equals(readyCode) || "hold".equals(readyCode)) return null;
      Send s = new Send();
      s.kind = "owner";
      s.ownerText = suggestion.text;
      return s;
    }
    return sendableInOneTap(nowMs) ? new Send() : null;
  }

  /** What Edit's field starts with: the answer the card shows (what Suslik wrote, else the template's text), never an empty field while there is one. */
  public String editStart (long nowMs) {
    if (showsSuggestion(nowMs)) return suggestion.text;
    return hasBody() ? bodyText() : "";
  }

  /**
   * Whether this card may still go out automatically (phase 3) unless he answers first: open with a template body, not on
   * hold or waiting for its first standard answer (no_approval), every part a template intent whose automatic answers
   * its circle switched on ([log]'s autoOn). What goes is Suslik's draft, and only desk-core knows whether and when
   * ({@link #autoReleaseAt}); "may" is this app's own, wider reckoning, so a card that can not go is never said safe.
   * A held draft check is not this card's to judge: desk-core blocks a held check itself.
   */
  public boolean mayGoAutomatically (CircleLog log) {
    if (log == null || !ok() || !open() || !hasBody() || HELD_WHOLE.contains(readyCode) || "hold".equals(readyCode)) return false;
    if (parts().isEmpty()) return false;
    // on a list that shares nothing: nothing from any circle, so nothing goes by itself (sender.blocked_by)
    if (!log.blockedBy(person()).isEmpty()) return false;
    // circles are sets (suslik#265): an automatic answer goes through any one of their circles with every switch on
    for (String circle : log.circlesOf(person())) {
      boolean all = true;
      for (Map<String, Object> p : parts()) {
        String intent = str(p, "intent");
        all &= intent != null && DAY_INTENTS.contains(intent) && log.autoOn(circle, intent);
      }
      if (all) return true;
    }
    return false;
  }

  /**
   * When Suslik's draft goes by itself unless he answers first (ms), as desk-core says it (the item's `auto`, API.md:
   * `goes` true with its `release_at`), or null: nothing goes without him, or desk-core does not say.
   */
  public Long autoReleaseAt () {
    if (!ok() || !open() || !(item.get("auto") instanceof Map)) return null;
    Map<String, Object> a = map(item.get("auto"));
    return Boolean.TRUE.equals(a.get("goes")) && a.get("release_at") instanceof Long && (Long) a.get("release_at") > 0 ? (Long) a.get("release_at") : null;
  }

  /**
   * The release time the card says ("Goes automatically at {time} unless you answer first"): desk-core's
   * ({@link #autoReleaseAt}), never once he answered, on the server (the card is not open) or on this phone
   * ([decidedHere]: a decision of his on it waits to go).
   */
  public Long autoLineAt (boolean decidedHere) {
    return decidedHere ? null : autoReleaseAt();
  }

  /**
   * Whether the Questions tab says "Suslik wrote an answer to each question. Nothing goes out until you tap Send.":
   * only while every word is true (review of suslik-mac #115, which Android shared). There is an open question; every
   * card [shown] checked out and every open one shows an answer Suslik wrote; no circle has automatic answers switched
   * on (a question from it goes without a tap, also one that is not on the tab yet) and desk-core says of no card that it
   * goes; and nothing went automatically today ([wentToday]: the summary under the cards would say it did). Without a
   * verified log ([log] null) nothing is known of the switches, so it is not said.
   */
  public static boolean showsIntro (List<AskCard> shown, CircleLog log, long wentToday, long nowMs) {
    if (log == null || log.anyAutoOn() || wentToday > 0) return false;
    boolean anyOpen = false;
    for (AskCard c : shown) {
      if (!c.ok()) return false;
      if (!c.open()) continue;
      anyOpen = true;
      if (!c.showsSuggestion(nowMs) || c.autoReleaseAt() != null) return false;
    }
    return anyOpen;
  }

  /**
   * Whether the card's answer is the template's, so the lines about the template stand under it (the parts it leaves
   * out, where it was learned from): once he [answered], only when what he signed was the template ([signedTemplate]);
   * before, only while the card does not show what Suslik wrote. A shown draft is the one that goes, and those lines are
   * not about it.
   */
  public boolean showsTemplate (boolean answered, boolean signedTemplate, long nowMs) {
    return answered ? signedTemplate : !showsSuggestion(nowMs);
  }

  /**
   * Whether the phone that asked this is one the verified log has not confirmed ({@link #deviceConfirmed}), whatever
   * the ready code says: a first ask stops at "first_ask" before the device is looked at, and is from such a phone as
   * often as not. Nothing goes to it: no Send, no Edit, no parts, no polite no, no batch, and {@link #leaves} refuses
   * to sign one. The card offers "Confirm it's {person}" and Decline only.
   */
  public boolean awaitsConfirm () {
    return ok() && !"preview".equals(ask()) && !deviceConfirmed;
  }

  /** The Send chip: an open, verified card whose body answers every part, its days checked, and not held (nor its asker suspended, nor its phone unconfirmed). */
  public boolean sendableInOneTap (long nowMs) {
    if (!ok() || !open() || !hasBody() || held() || "suspended".equals(readyCode) || !daysChecked(nowMs) || awaitsConfirm()) return false;
    for (Map<String, Object> p : parts()) if (!"draft".equals(p.get("status"))) return false;
    return true;
  }

  public String bodyText () {
    return str(body(), "text");
  }

  public String preview () {
    return str(body(), "preview");
  }

  @SuppressWarnings("unchecked")
  public List<Map<String, Object>> parts () {
    List<Map<String, Object>> out = new ArrayList<>();
    if (card.get("parts") instanceof List) for (Object o : (List<Object>) card.get("parts")) if (o instanceof Map) out.add((Map<String, Object>) o);
    return out;
  }

  @SuppressWarnings("unchecked")
  public List<Map<String, Object>> risks () {
    List<Map<String, Object>> out = new ArrayList<>();
    if (card.get("risk") instanceof List) for (Object o : (List<Object>) card.get("risk")) if (o instanceof Map) out.add((Map<String, Object>) o);
    return out;
  }

  public Map<String, Object> widen () {
    return card.get("widen") instanceof Map ? map(card.get("widen")) : null;
  }

  /**
   * What the day signer says of the days this card's draft tells, at [nowMs]. Only its own statement counts, never
   * desk-core's `risk`: one that does not cover every told day, or has run out, is none.
   */
  public Days days (long nowMs) {
    String from = null, to = null;
    for (Map<String, Object> p : parts()) {
      Map<String, Object> r = map(p.get("range"));
      if (!"draft".equals(p.get("status")) || !DAY_INTENTS.contains(str(p, "intent")) || r.isEmpty()) continue;
      if (from == null || str(r, "from").compareTo(from) < 0) from = str(r, "from");
      if (to == null || str(r, "to").compareTo(to) > 0) to = str(r, "to");
    }
    if (from == null) return Days.NONE;
    Map<String, Object> f = statement();
    if (!flagVerified || from.isEmpty() || str(f, "from").isEmpty() || str(f, "from").compareTo(from) > 0 || str(f, "to").compareTo(to) < 0
      || !(f.get("flag") instanceof Boolean) || !(f.get("not_after") instanceof Long)) return Days.CHECKING;
    if ((Long) f.get("not_after") <= nowMs) return Days.CHECKED_AGAIN;
    return Boolean.TRUE.equals(f.get("flag")) ? Days.WARNED : Days.CLEAR;
  }

  /** Whether the draft's days allow it to be sent at all (alone, when they carry a warning). */
  public boolean daysChecked (long nowMs) {
    Days d = days(nowMs);
    return d != Days.CHECKING && d != Days.CHECKED_AGAIN;
  }

  /** When the statement this card stands on runs out, or 0 when none does: the page looks again then. */
  public long daysUntil (long nowMs) {
    Days d = days(nowMs);
    return d == Days.CLEAR || d == Days.WARNED ? (Long) statement().get("not_after") : 0;
  }

  /** The first and the last day the statement warns about, when it does. */
  public String[] warnedDays (long nowMs) {
    return days(nowMs) == Days.WARNED ? new String[] {str(statement(), "from"), str(statement(), "to")} : null;
  }

  private Map<String, Object> statement () {
    return map(map(card.get("flag")).get("obj"));
  }

  private boolean risk (String code) {
    for (Map<String, Object> r : risks()) if (code.equals(r.get("code"))) return true;
    return false;
  }

  /**
   * Whether he still has to answer: an open ask, also one whose answer he took back or that came back unsent
   * (`decided` says so, and the ask is open again). Only one on its way, waiting to go, or gone is answered.
   */
  public boolean open () {
    return "open".equals(state()) && !answered(item.get("decided"));
  }

  /**
   * Whether it may go in one batch ("Send N ready"): open, ready, its days still checked, its check not held. One whose
   * days carry a warning was never ready.
   */
  public boolean goesTogether (long nowMs) {
    return ok() && open() && ready && !held() && daysChecked(nowMs) && !awaitsConfirm();
  }

  /** Nobody read it: it came over budget or under a hold, and is read and drafted only once the owner lets it through. */
  private boolean heldUnread () {
    return parts().isEmpty() && ("hold".equals(str(card, "ready_reason")) || "over_budget".equals(str(card, "ready_reason")));
  }

  /** Whether "Release hold" lets this question through: its person is on hold, or it was never read for being over budget. */
  public boolean holdToRelease () {
    if (!open()) return false;
    if (heldUnread() || "hold".equals(str(card, "ready_reason"))) return true;
    for (Map<String, Object> p : parts()) if ("hold".equals(p.get("reason"))) return true;
    return false;
  }

  /** An answer is on its way, waits to go, or has gone. */
  public boolean answered () {
    return answered(item.get("decided"));
  }

  /**
   * Whether [other], the same ask's card drafted again, has what he read here: the same question from the same asker (the
   * ask's id alone is only what the server says it is), the same text in both languages, the same parts and the same warning. Then nothing he does needs a second look, and only what he signs names the newer card.
   */
  public boolean sameDraft (AskCard other, long nowMs) {
    return ok() && other.ok() && question().get("ask_sha256").equals(other.question().get("ask_sha256")) && to().equals(other.to())
      && hasBody() == other.hasBody() && (!hasBody() || bodyText().equals(other.bodyText()) && String.valueOf(preview()).equals(String.valueOf(other.preview())))
      && said(parts()).equals(said(other.parts())) && days(nowMs) == other.days(nowMs) && Arrays.equals(warnedDays(nowMs), other.warnedDays(nowMs));
  }

  private static List<Object> said (List<Map<String, Object>> parts) {
    List<Object> out = new ArrayList<>();
    for (Map<String, Object> p : parts) for (String k : new String[] {"n", "intent", "status", "reason", "range", "slot"}) out.add(p.get(k));
    return out;
  }

  static final Set<String> ANSWERED = Proto.set("queued", "undoing", "suspended", "sent");

  static boolean answered (Object decided) {
    return decided instanceof Map && ANSWERED.contains(str(map(decided), "state"));
  }

  /** The translations desk-llm-proxy signed (machine output, shown inside the "someone else's words" component). */
  @SuppressWarnings("unchecked")
  public List<Map<String, Object>> translations () {
    Object p = card.get("parse");
    if (!parseVerified || !(p instanceof Map)) return Collections.emptyList();
    Object t = map(map(p).get("obj")).get("translations");
    List<Map<String, Object>> out = new ArrayList<>();
    if (t instanceof List) for (Object o : (List<Object>) t) if (o instanceof Map) out.add((Map<String, Object>) o);
    return out;
  }

  /** "No AI reads this", as the asker chose: a card without a parse alone may only not be read yet. */
  public boolean noAi () {
    return ownerOnly();
  }

  static String str (Map<String, Object> m, String k) {
    Object v = m == null ? null : m.get(k);
    return v instanceof String ? (String) v : "";
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> map (Object o) {
    return o instanceof Map ? (Map<String, Object>) o : Collections.emptyMap();
  }

  // ------------------------------------------------------------------------------------------ verifying

  /** Where the app looks up what it needs to verify a card. */
  public interface Keys {
    /** The asker host (origin and RP ID of every assertion), or null when not known. */
    String askerHost ();

    /** The credential public keys the server says the asker has (GET /api/v1/askers devices[].cred_pub). */
    List<String> credPubs (String asker);
  }

  /**
   * Parses a CardItem (GET /api/v1/asks cards[]) and verifies it against [log] (the app's own replay). [today] is the
   * owner's day, YYYY-MM-DD, for "no part about today".
   */
  @SuppressWarnings("unchecked")
  public static AskCard verify (JSONObject itemJson, CircleLog log, Keys keys, long nowMs, String today) {
    Map<String, Object> item;
    try {
      item = Dcbor.map(Dcbor.fromJsonValue(itemJson), "a card item");
    } catch (ProtoException e) {
      AskCard bad = new AskCard(Collections.emptyMap(), Collections.emptyMap(), "");
      bad.failure = Failure.CARD_SIGNATURE;
      return bad;
    }
    Map<String, Object> signed = map(item.get("card"));
    Map<String, Object> card = map(signed.get("obj"));
    String sha = "";
    try {
      sha = Proto.dhash(card);
    } catch (ProtoException e) {
      // refused below
    }
    AskCard c = new AskCard(item, card, sha);
    c.check(signed, log, keys, nowMs);
    if (c.ok()) c.workOutReady(log, today, nowMs);
    return c;
  }

  /** A component's key the app pinned: from the genesis, or a later component.add it saw enrolled; never an unpinned one. */
  static String key (Chains.State st, String component) {
    return st.unpinnedComponents.contains(component) ? null : st.components.get(component);
  }

  private void fail (Failure f, String detail) {
    if (failure == Failure.NONE) {
      failure = f;
      failureDetail = detail;
    }
  }

  private void check (Map<String, Object> signed, CircleLog log, Keys keys, long nowMs) {
    if (log == null || !log.verified()) {
      fail(Failure.NO_LOG, "no verified log");
      return;
    }
    Chains.State st = log.state();
    if (!Long.valueOf(Proto.VERSION).equals(card.get("v")) || !"card".equals(card.get("k"))) {
      fail(card.get("v") instanceof Long && (Long) card.get("v") > Proto.VERSION ? Failure.UPDATE : Failure.CARD_SIGNATURE, "version");
      return;
    }
    String deskCore = key(st, "desk-core");
    if (deskCore == null || !"desk-core".equals(signed.get("by"))
      || !Proto.componentVerify(deskCore, "desk-core", "card", card, str(signed, "sig"))) {
      fail(Failure.CARD_SIGNATURE, "card");
      return;
    }
    String itemSha = str(item, "card_sha256");
    if (!itemSha.isEmpty() && !itemSha.equals(cardSha)) {
      fail(Failure.CARD_SIGNATURE, "card_sha256");
      return;
    }
    // the question: its canonical ask, under an assertion from a credential the askers chain accepts for this asker
    Map<String, Object> q = question();
    String askSha;
    try {
      askSha = Proto.askSha256(askObj());
    } catch (ProtoException e) {
      fail(Failure.QUESTION, "ask");
      return;
    }
    if (!askSha.equals(q.get("ask_sha256"))) {
      fail(Failure.QUESTION, "ask_sha256");
      return;
    }
    if (!"preview".equals(ask())) {
      CircleLog.Asker a = log.askers().get(asker());
      if (a == null || a.person == null || !a.person.equals(person())) {
        fail(Failure.ASSERTION, "asker");
        return;
      }
      String found = null;
      String why = "credential";
      for (String pub : keys.credPubs(asker())) {
        String h;
        try {
          h = Proto.credHash(pub);
        } catch (ProtoException e) {
          continue;
        }
        if (!a.accepts(h)) continue;
        try {
          Assertion.check(map(q.get("assertion")), askObj(), pub, keys.askerHost(), nowMs);
          found = h;
          break;
        } catch (Assertion.Refused r) {
          why = r.code;
        }
      }
      if (found == null) {
        fail(Failure.ASSERTION, why);
        return;
      }
      credSha = found;
      deviceConfirmed = a.confirmed(found);   // a suspension holds the answers, not the devices (PROTOCOL.md §8.4)
    }
    // the parse: desk-llm-proxy's, over this very ask
    if (card.get("parse") instanceof Map) {
      Map<String, Object> p = map(card.get("parse"));
      String proxy = key(st, "desk-llm-proxy");
      Map<String, Object> po = map(p.get("obj"));
      if (proxy == null || !"desk-llm-proxy".equals(p.get("by")) || !Proto.componentVerify(proxy, "desk-llm-proxy", "parse", po, str(p, "sig"))
        || !askSha.equals(po.get("ask_sha256"))) {
        fail(Failure.PARSE, "parse");
        return;
      }
      parseVerified = true;
    }
    suggestion = Suggestion.read(card.get("suggestion"), key(st, "desk-llm-proxy"), askSha, asker());
    if (card.get("flag") instanceof Map) {
      Map<String, Object> f = map(card.get("flag"));
      String signer = key(st, "day-signer");
      Map<String, Object> fo = map(f.get("obj"));
      if (signer == null || !"day-signer".equals(f.get("by")) || !Proto.componentVerify(signer, "day-signer", "flags", fo, str(f, "sig"))
        || !person().equals(fo.get("person"))) {
        fail(Failure.FLAG, "flag");
        return;
      }
      flagVerified = true;
    }
    if (item.get("receipt") instanceof Map) {
      Map<String, Object> r = map(item.get("receipt"));
      String gate = key(st, "desk-gate");
      Map<String, Object> ro = map(r.get("obj"));
      if (gate != null && "desk-gate".equals(r.get("by")) && Proto.componentVerify(gate, "desk-gate", "receipt", ro, str(r, "sig"))
        && person().equals(ro.get("person"))) {
        receiptVerified = true;
      }
    }
  }

  // ------------------------------------------------------------------------------------------ ready (§8.4, §15.2)

  @SuppressWarnings("unchecked")
  private void workOutReady (CircleLog log, String today, long nowMs) {
    ready = false;
    if (!open()) {
      readyCode = "no_draft";
      return;
    }
    // a suspended asker still asks, but its answers wait until the owner lifts it: held, the way a hold is
    if (suspended(log)) {
      readyCode = "suspended";
      return;
    }
    // a question that came while its person is on hold, or over budget, is never read: no part says it, only the card does
    if (heldUnread() || "hold".equals(str(card, "ready_reason"))) {
      readyCode = str(card, "ready_reason");
      return;
    }
    if (held()) {
      readyCode = "check_held";
      return;
    }
    if (ownerOnly()) {
      readyCode = "owner_only";
      return;
    }
    List<Map<String, Object>> parts = parts();
    for (Map<String, Object> p : parts) {
      String reason = str(p, "reason");
      if ("hold".equals(reason) || "suspended".equals(reason) || "over_budget".equals(reason) || "unconfirmed".equals(reason) || "stale".equals(reason)) {
        readyCode = reason;
        return;
      }
    }
    boolean allDraft = !parts.isEmpty() && hasBody() && "template".equals(body().get("kind"));
    for (Map<String, Object> p : parts) if (!"draft".equals(p.get("status"))) allDraft = false;
    if (card.get("parse") == null && ("unread".equals(str(card, "ready_reason")) || "unreadable".equals(str(card, "ready_reason")))) {
      // the model was out of reach: asked again by itself, or not any more
      readyCode = str(card, "ready_reason");
      return;
    }
    if (!allDraft) {
      readyCode = "no_draft";
      return;
    }
    // the parse: every part's range lies inside what desk-llm-proxy signed for this ask
    if (!parseVerified) {
      readyCode = "no_draft";
      return;
    }
    List<Object> parsed = Collections.emptyList();
    Object pp = map(map(map(card.get("parse")).get("obj")).get("parse")).get("asks");
    if (pp instanceof List) parsed = (List<Object>) pp;
    for (Map<String, Object> p : parts) {
      long n = p.get("n") instanceof Long ? (Long) p.get("n") : -1;   // 0-based (suslik docs/API.md)
      if (n < 0 || n >= parsed.size()) {
        readyCode = "no_draft";
        return;
      }
      Map<String, Object> asked = map(parsed.get((int) n));
      if (!str(asked, "intent").equals(str(p, "intent")) || !inside(map(p.get("range")), map(asked.get("range")))) {
        readyCode = "no_draft";
        return;
      }
    }
    switch (days(nowMs)) {
      case CHECKING: readyCode = "checking"; return;
      case CHECKED_AGAIN: readyCode = "checked_again"; return;
      case WARNED: readyCode = "blocking"; return;
      default: break;
    }
    for (Map<String, Object> p : parts) {
      Map<String, Object> r = map(p.get("range"));
      if ("today".equals(p.get("reason")) || (!r.isEmpty() && str(r, "from").compareTo(today) <= 0 && str(r, "to").compareTo(today) >= 0)) {
        readyCode = "today";
        return;
      }
    }
    if (!receiptVerified) {
      // no signed receipt says an answer of his ever reached her: the card's own risk says whether it is the first
      readyCode = risk("first_ask") ? "first_ask" : "blocking";
      return;
    }
    if (!deviceConfirmed) {
      readyCode = "unconfirmed";
      return;
    }
    boolean quotesAuto = false;
    for (String circle : log.circlesOf(person())) {
      Map<String, Object> policy = log.policyView(circle);
      quotesAuto |= policy != null && Boolean.TRUE.equals(policy.get("quotes_auto"));
    }
    for (Map<String, Object> p : parts) {
      if (QUOTE_INTENTS.contains(str(p, "intent")) && !quotesAuto) {
        readyCode = "quote";
        return;
      }
    }
    // desk-core's own proof store (no standard answer to this person approved yet): taken as given, since it can only
    // hold a card back, never make one ready
    if ("no_approval".equals(str(card, "ready_reason"))) {
      readyCode = "no_approval";
      return;
    }
    ready = true;
    readyCode = "ready";
  }

  /** Whether the log has this card's asker suspended (`asker.suspend` with `on: true`); a part held for it is a part's reason. */
  public boolean suspended (CircleLog log) {
    CircleLog.Asker a = log == null ? null : log.askers().get(asker());
    return a != null && a.suspended;
  }

  static boolean inside (Map<String, Object> r, Map<String, Object> outer) {
    if (r.isEmpty()) return true;
    if (outer.isEmpty()) return false;
    return str(r, "from").compareTo(str(outer, "from")) >= 0 && str(r, "to").compareTo(str(outer, "to")) <= 0;
  }

  /**
   * Whether he may tick this card into a batch although it is not ready: only when its first answered ask is the sole
   * reason and its template draft is unedited (§8.4).
   */
  public boolean mayTickFirst () {
    return ok() && "first_ask".equals(readyCode) && !awaitsConfirm();
  }

  /** A card whose days carry a warning is always signed alone (§8.4). */
  public boolean signsAlone (long nowMs) {
    return days(nowMs) == Days.WARNED;
  }

  // ------------------------------------------------------------------------------------------ the decision leaves

  /** hex(sha256(UTF-8 text)): a text leaf's sha256 for op draft.check, and quote.mark's fact hash. */
  public static String textSha (String text) {
    return Proto.hx(text.getBytes(StandardCharsets.UTF_8));
  }

  /** A body's or a preview's hash on the decision leaves: dhash({"text": T}) (jagajaga/suslik#126). */
  public static String bodySha (String text) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("text", text == null ? "" : text);
    return Proto.dhash(m);
  }

  /** The decision's `check`: dhash(verdict.obj). */
  public static String checkSha (Map<String, Object> verdictObj) {
    return Proto.dhash(verdictObj);
  }

  public Map<String, Object> to () {
    Map<String, Object> to = new LinkedHashMap<>();
    to.put("channel", card.get("channel") instanceof String ? card.get("channel") : "link");
    to.put("asker", asker());
    to.put("person", person());
    return to;
  }

  /**
   * The drafter's written reply for this question (PROTOCOL.md §10 `suggestion`, §9 Draft), or null: none written, or
   * one this app could not verify. A ready one is shown only when desk-llm-proxy's key signed it for this very ask and
   * asker, and its text and preview are canonical (§11) and within 1200 characters, as desk-core checks it again; it
   * leaves only as his own words ({@link Send#kind} owner, its draft check first), never as a draft.
   */
  public Suggestion suggestion () {
    return suggestion;
  }

  /**
   * Where a ready suggestion's facts come from, by the card's parts whose rows it tells (its `used`): one entry per
   * data part, in the order of the parts, each [part (calendar, free_busy, travel, own_parts), from, to] with the days the parts
   * cover (null for own words, or a part without days). A desk that lists no rows on its parts names the drafted
   * ones. Empty when it tells none: "Suslik wrote this".
   */
  public List<String[]> suggestionFrom () {
    List<String[]> out = new ArrayList<>();
    if (suggestion == null || !suggestion.isReady() || suggestion.used.isEmpty()) return out;
    boolean rowsListed = false;
    for (Map<String, Object> p : parts()) if (p.get("rows") instanceof List && !((List<?>) p.get("rows")).isEmpty()) rowsListed = true;
    Map<String, String[]> by = new LinkedHashMap<>();
    for (Map<String, Object> p : parts()) {
      boolean tells;
      if (rowsListed) {
        tells = false;
        if (p.get("rows") instanceof List) for (Object r : (List<?>) p.get("rows")) tells |= suggestion.used.contains(r);
      } else {
        tells = "draft".equals(p.get("status"));
      }
      String intent = str(p, "intent");
      // a calendar part at a free/busy precision tells only free or busy: said so ("your calendar, as free/busy")
      String precision = p.get("precision") instanceof String ? (String) p.get("precision") : "";
      String part = "whereabouts".equals(intent) ? "travel" : DAY_INTENTS.contains(intent) ? (precision.startsWith("free_busy") ? "free_busy" : "calendar")
        : QUOTE_INTENTS.contains(intent) ? "own_parts" : null;
      if (!tells || part == null) continue;
      Map<String, Object> r = map(p.get("range"));
      String from = r.isEmpty() || "own_parts".equals(part) ? null : str(r, "from"), to = from == null ? null : str(r, "to");
      String[] was = by.get(part);
      if (was == null) {
        by.put(part, new String[] {part, from, to});
      } else if (from != null) {
        if (was[1] == null || from.compareTo(was[1]) < 0) was[1] = from;
        if (was[2] == null || to.compareTo(was[2]) > 0) was[2] = to;
      }
    }
    out.addAll(by.values());
    return out;
  }

  /** Whether a new card shows the same reply as this one: an Edit begun from it still stands. */
  public boolean sameSuggestion (AskCard other) {
    Suggestion a = suggestion, b = other.suggestion;
    if (a == null || b == null) return a == b;
    return a.state.equals(b.state) && a.why.equals(b.why) && String.valueOf(a.text).equals(String.valueOf(b.text)) && String.valueOf(a.preview).equals(String.valueOf(b.preview));
  }

  /**
   * A suggestion as the card carries it: [state] drafting, ready or failed; [why] the failure's code (paused, no_ai,
   * changed, model, unsafe_text; "" otherwise). A ready one has its [kind] (answer, holding, decline), [text] in [lang],
   * [preview] in the owner's language or null, [used] the row ids it tells and [missing] the data parts (calendar,
   * travel, own_parts) it needed and this circle does not share.
   */
  public static final class Suggestion {
    public static final int MAX_TEXT = 1200;
    static final Set<String> STATES = Proto.set("drafting", "ready", "failed");
    static final Set<String> WHY = Proto.set("paused", "no_ai", "changed", "model", "unsafe_text");
    static final Set<String> KINDS = Proto.set("answer", "holding", "decline");
    public static final List<String> MISSING = Collections.unmodifiableList(Arrays.asList("calendar", "travel", "own_parts"));

    public final String state, why, kind, text, preview, lang;
    public final List<String> used, missing;

    private Suggestion (String state, String why, String kind, String text, String preview, String lang, List<String> used, List<String> missing) {
      this.state = state;
      this.why = why;
      this.kind = kind;
      this.text = text;
      this.preview = preview;
      this.lang = lang;
      this.used = used;
      this.missing = missing;
    }

    public boolean isReady () {
      return "ready".equals(state);
    }

    /** What the owner reads in his own language: the preview when the reply is in the asker's, else the text. */
    public String own () {
      return preview != null ? preview : text;
    }

    private static Suggestion failed (String why) {
      return new Suggestion("failed", why, null, null, null, null, Collections.emptyList(), Collections.emptyList());
    }

    /**
     * [o] read against desk-llm-proxy's key [proxy], the card's [askSha] and [asker]: null when it is not there or
     * does not read as one; a ready draft that does not verify is "failed" with why "model" (the card never shows
     * text the drafter did not sign for this ask).
     */
    static Suggestion read (Object o, String proxy, String askSha, String asker) {
      if (!(o instanceof Map)) return null;
      Map<String, Object> s = map(o);
      String state = str(s, "state");
      if (!STATES.contains(state)) return null;
      if ("drafting".equals(state)) return new Suggestion(state, "", null, null, null, null, Collections.emptyList(), Collections.emptyList());
      if ("failed".equals(state)) return failed(WHY.contains(str(s, "why")) ? str(s, "why") : "model");
      Map<String, Object> signed = map(s.get("signed"));
      Map<String, Object> d = map(signed.get("obj"));
      try {
        if (proxy == null || !"desk-llm-proxy".equals(signed.get("by")) || !Proto.componentVerify(proxy, "desk-llm-proxy", "draft", d, str(signed, "sig"))
          || !"draft".equals(d.get("k")) || !askSha.equals(d.get("ask_sha256")) || !asker.equals(d.get("asker"))) return failed("model");
      } catch (ProtoException e) {
        return failed("model");
      }
      if (d.get("kind") == null) return failed("unsafe_text".equals(d.get("why")) ? "unsafe_text" : "model");
      String kind = str(d, "kind"), text = str(d, "text"), lang = str(d, "lang");
      Object preview = d.get("preview");
      if (!KINDS.contains(kind) || !(d.get("lang") instanceof String) || text.isEmpty() || text.length() > MAX_TEXT || !Canonical.form(text).equals(text)
        || preview != null && (!(preview instanceof String) || ((String) preview).length() > MAX_TEXT || !Canonical.form((String) preview).equals(preview))) return failed("unsafe_text");
      List<String> used = new ArrayList<>(), missing = new ArrayList<>();
      if (d.get("used") instanceof List) for (Object u : (List<?>) d.get("used")) if (u instanceof String) used.add((String) u);
      if (d.get("missing") instanceof List) for (Object m : (List<?>) d.get("missing")) if (MISSING.contains(m)) missing.add((String) m);
      return new Suggestion(state, "", kind, text, (String) preview, lang, Collections.unmodifiableList(used), Collections.unmodifiableList(missing));
    }
  }

  /** What a send decides: the template as shown, or an owner-written body with its verdict, or a narrowing of parts. */
  public static final class Send {
    public String kind = "template";
    /** kind owner: the canonical body the server answered, and hex sha256(dCBOR(verdict obj)). */
    public String ownerText, check;
    /** A held verdict confirmed in a second step: set only by {@link #confirmHeld}, never in a batch. */
    private boolean second;

    public boolean second () {
      return second;
    }

    /**
     * The owner confirmed [held] after its screen showed him why it was held ({@link Held#shown}): this send's body is
     * the one that verdict checked, so it may go with `second: true`.
     */
    public void confirmHeld (Held held) {
      if (held == null || !held.wasShown()) throw new IllegalStateException("a held verdict is confirmed only after its reason was shown");
      if (!"held".equals(held.verdict.get("class"))) throw new IllegalStateException("only a held verdict needs a second step");
      if (check == null || !check.equals(checkSha(held.verdict))) throw new IllegalStateException("the confirmation is for another check");
      second = true;
    }
    /** "Send the parts I can answer" and Adjust: [{n, precision?, range?}], narrowing only. */
    public List<Object> parts;
    /** Remember / "Send at this precision once": the change leaf it carries (single card only). */
    public Map<String, Object> widenLeaf;
    /** "No AI reads this": the parse.substitute change leaf (single card only). */
    public Map<String, Object> substituteLeaf;
    /** The body and preview this send binds when they are not the card's (the partial body, the refusal). */
    public String text, preview;
    /**
     * "Add a sentence": the owner's canonical sentence alone (checked first, its verdict hash in [check]); the signed
     * body is the template body, a blank line, then the sentence, and so is the preview.
     */
    public String sentence;
  }

  /** The text a template body becomes with [sentence] added: the body, a blank line, the sentence. */
  public static String withSentence (String body, String sentence) {
    return body + "\n\n" + sentence;
  }

  /**
   * A decision's page leaf (PROTOCOL.md §3), exactly {t, salt, ask, ask_sha256, body_sha256, to, heads_approvers}: [ask]
   * names the card decided, so a gate cannot attach the owner's answer to a later identical ask from the same asker.
   */
  public static Map<String, Object> pageLeaf (String salt, String ask, Object askSha256, String bodySha256, Object to, String headsApprovers) {
    Map<String, Object> page = new LinkedHashMap<>();
    page.put("t", "decision.page");
    page.put("salt", salt);
    page.put("ask", ask);
    page.put("ask_sha256", askSha256);
    page.put("body_sha256", bodySha256);
    page.put("to", to);
    page.put("heads_approvers", headsApprovers);
    return page;
  }

  /** What [s] sends of this card, the very strings its leaves bind: the text the asker gets, and the owner's preview. */
  public String[] texts (Send s) {
    if ("owner".equals(s.kind)) return new String[] {s.ownerText, s.ownerText};
    String body = s.text != null ? s.text : bodyText(), preview = s.preview != null ? s.preview : preview();
    if (s.sentence == null) return new String[] {body, preview};
    return new String[] {withSentence(body, s.sentence), withSentence(preview, s.sentence)};
  }

  /** The asked parts [s] leaves unanswered: those without a draft when the card's own text goes, those [s] does not name in a partial send. */
  public List<Map<String, Object>> leftOut (Send s) {
    List<Map<String, Object>> out = new ArrayList<>();
    if ("owner".equals(s.kind)) return out;   // his own words answer what they answer
    if (s.parts == null) {
      for (Map<String, Object> p : parts()) if (!"draft".equals(p.get("status"))) out.add(p);
      return out;
    }
    Set<Object> sent = new HashSet<>();
    for (Object p : s.parts) sent.add(map(p).get("n"));
    for (Map<String, Object> p : parts()) if (!sent.remove(p.get("n"))) out.add(p);
    if (!sent.isEmpty()) throw new ProtoException("bad_adjust: a part this card does not have");
    return out;
  }

  /**
   * "Send the parts I can answer" from the item's `partial` ({parts: [{n, precision?, range?}], text, preview}), or null
   * when it does not read as one: the parts ride exactly as desk-core listed them.
   */
  public Send partial () {
    if (awaitsConfirm()) return null;
    Map<String, Object> p = map(item.get("partial"));
    if (!(p.get("text") instanceof String) || !(p.get("parts") instanceof List)) return null;
    Send s = new Send();
    s.parts = new ArrayList<>();
    for (Object o : (List<?>) p.get("parts")) {
      if (!(map(o).get("n") instanceof Long) || !Proto.set("n", "precision", "range").containsAll(map(o).keySet())) return null;
      s.parts.add(o);
    }
    if (s.parts.isEmpty()) return null;
    s.text = (String) p.get("text");
    s.preview = p.get("preview") instanceof String ? (String) p.get("preview") : s.text;
    return s;
  }

  /** "Polite no" from the item's `refusal` ({text, preview}), or null when there is none. */
  public Send refusal () {
    if (awaitsConfirm()) return null;
    Map<String, Object> r = map(item.get("refusal"));
    if (!(r.get("text") instanceof String)) return null;
    Send s = new Send();
    s.kind = "refusal";
    s.text = (String) r.get("text");
    s.preview = r.get("preview") instanceof String ? (String) r.get("preview") : s.text;
    return s;
  }

  /** The page leaf and the sender leaf of this card's decision (two leaves per decision). */
  public List<Map<String, Object>> leaves (Send s, String headsApprovers, long nowMs) {
    // nothing goes to a phone the log has not confirmed, by any path ({@link #awaitsConfirm})
    if (awaitsConfirm()) throw new ProtoException("unconfirmed: the phone that asked is not confirmed");
    // his own words and a polite no tell nothing of the draft's days
    Days days = "template".equals(s.kind) ? days(nowMs) : Days.NONE;
    if (days == Days.CHECKING || days == Days.CHECKED_AGAIN) throw new ProtoException("days_unchecked: nothing signed says these days may be told");
    String[] texts = texts(s);
    String bodyText = texts[0], previewText = texts[1];
    String bodySha = bodySha(bodyText);
    Map<String, Object> page = pageLeaf(Proto.salt(), ask(), question().get("ask_sha256"), bodySha, to(), headsApprovers);
    Map<String, Object> sender = new LinkedHashMap<>();
    sender.put("t", "decision.sender");
    sender.put("salt", Proto.salt());
    sender.put("ask", ask());
    sender.put("ask_sha256", question().get("ask_sha256"));
    sender.put("do", "send");
    sender.put("kind", s.kind);
    sender.put("card_sha256", cardSha);
    sender.put("to", to());
    sender.put("body_sha256", bodySha);
    sender.put("preview_sha256", bodySha(previewText));
    sender.put("page_leaf", Proto.hex(Proto.leafHash(page)));
    if ("owner".equals(s.kind) || s.check != null) {
      // an owner-written body, or "Add a sentence" (a template decision carrying its body and the check)
      Map<String, Object> b = new LinkedHashMap<>();
      b.put("text", "owner".equals(s.kind) ? s.ownerText : s.sentence != null ? s.sentence : bodyText);
      sender.put("body", b);
      sender.put("check", s.check);
      if (s.second) sender.put("second", true);
    }
    if (s.parts != null) sender.put("parts", s.parts);
    if (days == Days.WARNED) sender.put("flagged", true);
    if (s.widenLeaf != null) {
      checkWiden(s.widenLeaf);
      sender.put("widen", Proto.hex(Proto.leafHash(s.widenLeaf)));
    }
    List<Map<String, Object>> out = new ArrayList<>(Arrays.asList(page, sender));
    if (s.widenLeaf != null) out.add(s.widenLeaf);
    if (s.substituteLeaf != null) out.add(s.substituteLeaf);
    // a Remember is one widening, about this card: never a second one riding along
    int widens = 0;
    for (Map<String, Object> l : out) if (WIDEN_OP.equals(l.get("op"))) widens++;
    if (widens != (s.widenLeaf != null ? 1 : 0)) throw new ProtoException("wrong_widen: a decision carries " + widens + " widenings");
    return out;
  }

  static final String WIDEN_OP = "policy.widen";

  private static final Set<String> WIDEN_KEYS = Proto.set("person", "intent", "contour", "precision", "from_ask", "once", "void");

  /**
   * A Remember leaf may be signed with this card only when it is this card's: a release policy.widen whose person is the
   * card's person, whose from_ask is the card's ask, and whose obj names that person and what is widened. It widens an
   * intent (with its precision) or a contour (with none), never both and never neither (docs/CIRCLES.md §8.4), so one
   * line can say all of it.
   */
  public void checkWiden (Map<String, Object> leaf) {
    Map<String, Object> body = map(leaf.get("body"));
    String person = person();
    if (!WIDEN_OP.equals(leaf.get("op")) || !"release".equals(leaf.get("chain")) || person.isEmpty() || ask().isEmpty()
      || !person.equals(body.get("person")) || !ask().equals(body.get("from_ask"))) {
      throw new ProtoException("wrong_widen: the Remember is not this card's (" + body.get("person") + ", " + body.get("from_ask") + ")");
    }
    Object intent = body.get("intent"), contour = body.get("contour");
    if (!body.keySet().equals(WIDEN_KEYS) || "".equals(intent) || "".equals(contour) || (intent instanceof String) == (contour instanceof String)
      || !(intent == null || intent instanceof String) || !(contour == null || contour instanceof String)
      || (body.get("precision") instanceof String) != (intent instanceof String) || !(body.get("once") instanceof Boolean) || !Boolean.FALSE.equals(body.get("void"))) {
      throw new ProtoException("wrong_widen: a Remember is one intent at one precision, or one contour");
    }
    if (!("widen:" + person + ":" + (intent instanceof String ? intent : contour)).equals(leaf.get("obj"))) throw new ProtoException("wrong_widen: " + leaf.get("obj"));
  }

  /**
   * What a Remember shows him, read from the leaf he is about to sign (never from the card): its person, and its
   * intent or contour, precision and once; with the card's current precision ("was") beside it for the line.
   */
  public static Map<String, Object> widenShown (Map<String, Object> leaf, Map<String, Object> cardWiden) {
    Map<String, Object> body = map(leaf.get("body"));
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("person", body.get("person"));
    if (body.get("contour") instanceof String) out.put("contour", body.get("contour"));
    else out.put("intent", body.get("intent"));
    out.put("precision", body.get("precision"));
    out.put("once", body.get("once"));
    if (cardWiden != null) out.put("was", cardWiden.get("was"));
    return out;
  }

  /** The Remember change leaf for this card's structured `widen` ([once]: "Send at this precision once"). */
  public Map<String, Object> widenLeaf (CircleLog log, boolean once) {
    Map<String, Object> w = widen();
    if (w == null) return null;
    Object contour = w.get("contour");
    String obj = "widen:" + person() + ":" + (contour instanceof String ? contour : str(w, "intent"));
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("person", person());
    body.put("intent", contour instanceof String ? null : w.get("intent"));
    body.put("contour", contour instanceof String ? contour : null);
    body.put("precision", contour instanceof String ? null : w.get("precision"));
    body.put("from_ask", ask());
    body.put("once", once);
    body.put("void", false);
    return Proto.changeLeaf("release", "policy.widen", obj, log.version("release", obj), body);
  }

  /** Every ask id a list of verified cards covers, for checks that no decision is moved to another asker. */
  public static Set<String> asks (List<AskCard> cards) {
    Set<String> out = new HashSet<>();
    for (AskCard c : cards) out.add(c.ask());
    return out;
  }

  /** draft-check's signed verdict {obj, sig, by} about the body that hashes to [bodySha], under its pinned key; null otherwise. */
  public static Map<String, Object> verdict (CircleLog log, Map<String, Object> signed, String bodySha) {
    if (log == null || !log.verified() || signed == null || !"draft-check".equals(signed.get("by"))) return null;
    String pub = key(log.state(), "draft-check");
    Map<String, Object> obj = map(signed.get("obj"));
    if (pub == null || !bodySha.equals(obj.get("body_sha256")) || !Proto.componentVerify(pub, "draft-check", "verdict", obj, str(signed, "sig"))) return null;
    return obj;
  }

  /**
   * A held verdict and its opened detail (PROTOCOL.md §10: sealed to the audit key, purpose `verdict`): names it
   * found, the contours it touches, how many notes, and whether hidden events are involved. Its screen marks it
   * shown once the reason is on screen; only then can a send confirm it.
   */
  public static final class Held {
    public final Map<String, Object> verdict;
    /** The opened detail, or null when it does not open on this device (the screen then says only that it was held). */
    public final Map<String, Object> detail;
    private boolean shown;

    public Held (Map<String, Object> verdict, Map<String, Object> detail) {
      this.verdict = verdict;
      this.detail = detail;
    }

    /** Opens [verdict]'s sealed detail with the audit seeds; the detail is null when it does not open. */
    public static Held open (Map<String, Object> verdict, List<byte[]> auditSeeds) {
      Map<String, Object> d = null;
      if (verdict.get("detail") instanceof String) {
        try {
          d = Dcbor.map(Dcbor.decode(Seal.openAny(auditSeeds, "verdict", (String) verdict.get("detail"))), "a verdict's detail");
        } catch (RuntimeException e) {
          d = null;
        }
      }
      return new Held(verdict, d);
    }

    @SuppressWarnings("unchecked")
    public List<String> names () {
      return detail != null && detail.get("names") instanceof List ? strings((List<Object>) detail.get("names")) : Collections.emptyList();
    }

    @SuppressWarnings("unchecked")
    public List<String> contours () {
      return detail != null && detail.get("contours") instanceof List ? strings((List<Object>) detail.get("contours")) : Collections.emptyList();
    }

    public boolean hidden () {
      // draft-check counts them (frontdesk/draftcheck.py)
      return detail != null && (detail.get("hidden") instanceof Long && (Long) detail.get("hidden") > 0 || Boolean.TRUE.equals(detail.get("hidden")));
    }

    /** Whether there is a reason he can read here: without one nothing confirms it. */
    public boolean readable () {
      return !names().isEmpty() || !contours().isEmpty() || hidden();
    }

    private static List<String> strings (List<Object> l) {
      List<String> out = new ArrayList<>();
      for (Object o : l) if (o instanceof String) out.add((String) o);
      return out;
    }

    /** The held reason is on screen, when there is one to show. */
    public void shown () {
      shown = readable();
    }

    public boolean wasShown () {
      return shown;
    }
  }
}

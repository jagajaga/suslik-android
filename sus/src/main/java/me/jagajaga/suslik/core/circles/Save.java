/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import me.jagajaga.suslik.core.Contours;

/**
 * What one Save of a circles screen asks for: the route, the leaves in the order desk-core takes them (an envelope's op
 * is its first leaf's), and the content rows beside them. Made here and not in a screen, so the tests and the replay
 * against the real server post the very lists the app does. {@link Signing} then makes the lines he reads.
 */
public final class Save {
  public final String method, path, about;
  public final List<Map<String, Object>> leaves;
  /** hash → text of what the leaves name, kept in the log's content once it is signed. */
  public final Map<String, String> texts = new LinkedHashMap<>();
  private final Map<String, Object> content = new LinkedHashMap<>();

  private Save (String method, String path, String about, List<Map<String, Object>> leaves) {
    this.method = method;
    this.path = path;
    this.about = about;
    this.leaves = Collections.unmodifiableList(leaves);
  }

  @SafeVarargs
  private static Save of (String method, String path, String about, Map<String, Object>... leaves) {
    return new Save(method, path, about, Arrays.asList(leaves));
  }

  private Save named (Circles.Named n, String text) {
    return with(n.hash, n.row, text);
  }

  private Save with (String hash, Map<String, Object> row, String text) {
    content.put(hash, row);
    texts.put(hash, text);
    return this;
  }

  public String op () {
    return (String) leaves.get(0).get("op");
  }

  /** What goes beside the envelope: the content rows, or null. */
  public Map<String, Object> extra () {
    return content.isEmpty() ? null : Circles.m("content", content);
  }

  // ------------------------------------------------------------------------------------------ circles

  private static String circle (String id) {
    return Circles.TRUST_CIRCLES + "/" + id;
  }

  /** A new circle: its name and a policy that shares nothing yet (every kind Ask me, every part off). */
  public static Save newCircle (CircleLog log, String id, String name) {
    Circles.Named n = Circles.circleName(log, id, name, false);
    return of("POST", Circles.TRUST_CIRCLES, id, n.leaf, Circles.policy2(log, id, new Ticks.Choice(null, null))).named(n, name);
  }

  /**
   * The choice the circle form shows and saves: the log's read-back ([isNew]: nothing ticked), his changes over it.
   * Blocking as signed (marked, or an old form that shares nothing: either reads back marked) stays Blocked unless he
   * switches the marker off ([blockedEdit]: his switch, null while untouched), so a Save never drops a block he did
   * not lift. Marked Blocked it shares nothing, whatever is ticked (the marker beside a tick is refused); his ticks
   * come back if he unmarks it before saving. [levelEdits] kind → level, [partEdits] part → level or off.
   */
  public static Ticks.Choice formChoice (CircleLog log, String id, boolean isNew, Boolean blockedEdit, Map<String, Object> levelEdits, Map<String, Object> partEdits) {
    Ticks.Choice signed = isNew ? new Ticks.Choice(null, null) : log.ticks(id);
    if (blockedEdit != null ? blockedEdit : signed.blocked) return Ticks.effective(new Ticks.Choice(null, null, true), log.contours());
    Ticks.Choice c = new Ticks.Choice(signed.levels, signed.parts);
    c.levels.putAll(levelEdits);
    for (Map.Entry<String, Object> e : partEdits.entrySet()) {
      if (Ticks.on(e.getValue())) c.parts.put(e.getKey(), e.getValue());
      else c.parts.remove(e.getKey());
    }
    return Ticks.effective(c, log.contours());
  }

  /**
   * A kind's switch on the circle form tapped: the level it signs next. On (any level, as signed or switched): [Ticks.ASK],
   * which shares none of it. Off: [Ticks.kindOn], its most detailed enforced level, never "ask" while it has one.
   */
  public static Object kindSwitched (Ticks.Choice shown, String kind) {
    return Ticks.on(shown.levels.get(kind)) ? Ticks.ASK : Ticks.kindOn(kind);
  }

  /** Of [people], those a circle blocks (each gets nothing from any circle): a proposal leaves them out. */
  public static List<String> blocked (CircleLog log, List<String> people) {
    List<String> out = new ArrayList<>();
    for (String p : people) if (!log.blockedBy(p).isEmpty()) out.add(p);
    return out;
  }

  /**
   * "Tell me right away" as the circle form shows and saves it ([urgentEdit]: his switch, null while untouched). Off
   * while the choice is Blocked: none of a blocking circle's people is urgent (desk-core, PROTOCOL §4), so marking it
   * Blocked signs it off. Off, too, when the Save ends a block and he has not switched it on himself: one still on as
   * signed (a block from before this rule, or from another app) never comes back by itself with the block's end (S4).
   */
  public static boolean formUrgent (CircleLog log, String id, boolean isNew, Boolean urgentEdit, Ticks.Choice choice) {
    if (choice.blocked) return false;
    if (urgentEdit != null) return urgentEdit;
    return !isNew && log.circleUrgent(id) && !log.blocks(id);
  }

  /**
   * Whether the form's Save turns "Tell me right away" off where the form shows no switch for it: a circle Blocked on
   * screen that is signed with it on (by another app, or before rule S4). The form says so above Save, or Save would
   * stand there with nothing changed on screen (review of #81).
   */
  public static boolean turnsUrgentOffUnseen (CircleLog log, String id, boolean isNew, Boolean urgentEdit, Ticks.Choice choice) {
    return choice.blocked && !isNew && log.circleUrgent(id) && !formUrgent(log, id, false, urgentEdit, choice);
  }

  /**
   * The circle form's one Save (design 10): its name and "urgent" when either changed ([name] null: as signed), the
   * choice as policy.set2 when it differs from what the log reads back or was signed in the old form, and the people
   * when they changed ([people] null: as they are). A circle not made yet ([isNew]) is posted with its name and policy
   * at least. Null when nothing changed. Marked Blocked, "urgent" and every automatic-answer switch go off in the same
   * envelope; a Save that ends a block turns every switch still on off as well, so none answers by itself again
   * before he turns it on ([formUrgent] does the same for "urgent").
   */
  public static Save circleForm (CircleLog log, String id, boolean isNew, String name, boolean urgent, Ticks.Choice choice, List<String> people) {
    List<Map<String, Object>> l = new ArrayList<>();
    Circles.Named n = null;
    String signedName = log.circleName(id);
    urgent &= !choice.blocked;
    if (isNew || name != null && !name.equals(signedName) || urgent != log.circleUrgent(id)) {
      String nm = name != null ? name : signedName;
      if (nm == null || nm.trim().isEmpty()) throw new IllegalArgumentException("a circle is signed with its name");
      n = Circles.circleName(log, id, nm, urgent);
      l.add(n.leaf);
    }
    Ticks.Choice was = log.ticks(id);
    // saved in the old form and not as the registry would sign it: a Save signs it in the registry's form
    boolean policy = isNew || log.oldForm(id) || !Ticks.effective(choice, log.contours()).equals(Ticks.effective(was, log.contours()));
    if (policy) l.add(Circles.policy2(log, id, choice));
    if (people != null && !people.equals(log.members(id)) && !(isNew && people.isEmpty())) l.add(Circles.members(log, id, people));
    // a switch on for something the new policy no longer lets go is turned off with it: it would answer nothing. A
    // block's end turns off every switch still on (signed before the block, or by another app): automatic answers
    // never start again by themselves when a block ends
    boolean lifts = !isNew && log.blocks(id) && !choice.blocked;
    if (policy && !isNew) for (Map<String, Object> b : Ticks.autoBodies(id, choice, true)) {
      String intent = (String) b.get("intent");
      if (log.autoOn(id, intent) && (lifts || !Boolean.TRUE.equals(b.get("on")))) l.add(Circles.autoSwitch(log, id, intent, false));
    }
    if (l.isEmpty()) return null;
    Save s = new Save(isNew ? "POST" : "PATCH", isNew ? Circles.TRUST_CIRCLES : circle(id), id, l);
    return n == null ? s : s.named(n, textOf(n));
  }

  /**
   * The circle form's one Save (the owner's reset of 2026-12-23: a circle is its people and checkboxes over his facts):
   * its name and "urgent" when either changed ([name] null: as signed), policy.set3 when [choice] differs from what the
   * log reads back (an older form reads back as nothing ticked), the names of the topics it ticks that were never signed
   * (from [names], null: none here) with the contours.set that adds them, and the people when they changed ([people]
   * null: as they are). One fingerprint signs it all. Null when nothing changed.
   */
  public static Save circleFacts (CircleLog log, String id, boolean isNew, String name, boolean urgent, FactTicks choice, List<String> people, ContourNames names) {
    List<Map<String, Object>> l = new ArrayList<>();
    Circles.Named n = null;
    String signedName = log.circleName(id);
    urgent &= !choice.blocked;
    if (isNew || name != null && !name.equals(signedName) || urgent != log.circleUrgent(id)) {
      String nm = name != null ? name : signedName;
      if (nm == null || nm.trim().isEmpty()) throw new IllegalArgumentException("a circle is signed with its name");
      n = Circles.circleName(log, id, nm, urgent);
      l.add(n.leaf);
    }
    FactTicks.Signed f = null;
    if (isNew || !choice.equals(isNew ? FactTicks.none() : FactTicks.of(log, id))) {
      f = FactTicks.sign(log, id, choice);
      l.add(f.leaf);
    }
    // the topics it ticks under a name he never signed: their names in the same envelope, after the policy (an
    // envelope's op is its first leaf's), so one fingerprint gives them
    Map<Circles.Named, String> named = new LinkedHashMap<>();
    if (f != null && names != null) {
      List<ContourNames.Waiting> wait = names.unsignedOf(choice.parts);
      if (!wait.isEmpty()) l.addAll(names.leaves(wait, named));
    }
    if (people != null && !people.equals(log.members(id)) && !(isNew && people.isEmpty())) l.add(Circles.members(log, id, people));
    if (l.isEmpty()) return null;
    Save s = new Save(isNew ? "POST" : "PATCH", isNew ? Circles.TRUST_CIRCLES : circle(id), id, l);
    if (n != null) s.named(n, textOf(n));
    if (f != null) for (Map.Entry<String, Map<String, Object>> e : f.rows.entrySet()) s.with(e.getKey(), e.getValue(), f.texts.get(e.getKey()));
    for (Map.Entry<Circles.Named, String> e : named.entrySet()) s.named(e.getKey(), e.getValue());
    return s;
  }

  private static String textOf (Circles.Named n) {
    return (String) n.row.get("text");
  }

  /**
   * "Add this circle" on a circle Suslik proposes (jagajaga/suslik#273): one new circle, named [name], with exactly the
   * proposal's ticks (desk-core refuses others, 409 proposal_changed) and the [people] he keeps, in one envelope.
   * Someone a circle blocks is left out ({@link #blocked}; the card says so): desk-core refuses them, 409 blocked_member.
   */
  public static Save acceptProposal (CircleLog log, String proposal, String id, String name, Ticks.Choice ticks, List<String> people) {
    Circles.Named n = Circles.circleName(log, id, name, false);
    List<Map<String, Object>> l = new ArrayList<>();
    l.add(n.leaf);
    l.add(Circles.policy2(log, id, ticks));
    List<String> keep = people == null ? new ArrayList<>() : new ArrayList<>(people);
    keep.removeAll(blocked(log, keep));
    if (!keep.isEmpty()) l.add(Circles.members(log, id, keep));
    return new Save("POST", Circles.TRUST_CIRCLES + "/proposals/" + proposal + "/accept", id, l).named(n, name);
  }

  /**
   * A person in no circle, put in one or more ([circles]): each circle's list as it is, and this person
   * (POST /api/v1/circles/people/:id/place, jagajaga/suslik#259). Their waiting questions are drafted then.
   */
  public static Save place (CircleLog log, String person, List<String> circles) {
    if (circles.isEmpty()) throw new IllegalArgumentException("placed in no circle");
    if (!log.circlesOf(person).isEmpty()) throw new IllegalArgumentException(person + " is in a circle already");
    List<Map<String, Object>> l = new ArrayList<>();
    for (String c : new java.util.LinkedHashSet<>(circles)) l.add(Circles.members(log, c, with(log.members(c), person)));
    return new Save("POST", Circles.PEOPLE + "/" + person + "/place", person, l);
  }

  public static Save renameCircle (CircleLog log, String id, String name) {
    Circles.Named n = Circles.circleName(log, id, name, log.circleUrgent(id));
    return of("PATCH", circle(id), id, n.leaf).named(n, name);
  }

  /** "Urgent" switched, which signs the circle's name again: null while this phone has no signed name, a placeholder is never signed. */
  public static Save urgent (CircleLog log, String id, boolean on) {
    String name = log.circleName(id);
    if (name == null || name.isEmpty()) return null;
    Circles.Named n = Circles.circleName(log, id, name, on);
    return of("PATCH", circle(id), id, n.leaf).named(n, name);
  }

  public static Save policy (String id, Map<String, Object> leaf) {
    return of("PUT", circle(id) + "/policy", id, leaf);
  }

  /**
   * "Resume answers": every stop that holds, the asker page's own too ([direct], {@link Outbox#pageStops}), in one save.
   * Null when none does.
   */
  public static Save liftStops (CircleLog log, java.util.Collection<String> direct) {
    List<String> stops = log.stops(direct);
    return stops.isEmpty() ? null : new Save("POST", Circles.CHANGES, "stop", Circles.liftStops(log, stops));
  }

  /** The other circles each of [people] is in besides [id] (person → circles): they get what each of them allows. */
  public static Map<String, List<String>> alsoIn (CircleLog log, String id, List<String> people) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    for (String p : people) {
      List<String> others = new ArrayList<>(log.circlesOf(p));
      others.remove(id);
      if (!others.isEmpty()) out.put(p, others);
    }
    return out;
  }

  /**
   * A circle's list after its members sheet: [shown] the people the sheet lists, [was] the list on the form, [chosen]
   * the indexes into [shown] left ticked. Those kept, in the order they were, then those added. Someone on the list
   * whom the sheet does not show (no signed name here yet, say) stays on it: a list is never re-signed without a
   * person the editor did not show (rule S5).
   */
  public static List<String> picked (List<String> shown, List<String> was, java.util.Collection<Integer> chosen) {
    List<String> out = new ArrayList<>();
    for (String p : was) {
      int at = shown.indexOf(p);
      if (at < 0 || chosen.contains(at)) out.add(p);
    }
    for (int i : chosen) if (i >= 0 && i < shown.size() && !out.contains(shown.get(i))) out.add(shown.get(i));
    return out;
  }

  /** A circle's whole list. Someone may be on several circles' lists: circles are independent sets (suslik#265). */
  public static Save members (CircleLog log, String id, List<String> people) {
    return of("PUT", circle(id) + "/members", id, Circles.members(log, id, people));
  }

  public static Save auto (CircleLog log, String id, String intent, boolean on) {
    return of("PUT", circle(id) + "/auto", id, Circles.autoSwitch(log, id, intent, on));
  }

  public static Save deleteCircle (CircleLog log, String id) {
    return of("DELETE", circle(id), id, Circles.circleDelete(log, id));
  }

  // ------------------------------------------------------------------------------------------ people and their devices

  /** A new person, put in [circle] (null: in none). */
  public static Save newPerson (CircleLog log, String id, String name, String circle) {
    Circles.Named n = Circles.personName(log, id, name);
    List<Map<String, Object>> l = new ArrayList<>(Collections.singletonList(n.leaf));
    if (circle != null) l.add(Circles.members(log, circle, with(log.members(circle), id)));
    return new Save("POST", Circles.PEOPLE, id, l).named(n, name);
  }

  /**
   * [person] in exactly [circles] (none: in none): each list that changes, out or in, and every answer remembered for
   * them void when they join a circle (the person's page lists them first). Null when nothing changes.
   */
  public static Save personCircles (CircleLog log, String person, List<String> circles) {
    List<String> was = log.circlesOf(person);
    List<Map<String, Object>> l = new ArrayList<>();
    boolean joins = false;
    for (String c : log.circles()) {
      boolean in = was.contains(c), wants = circles.contains(c);
      if (in == wants) continue;
      List<String> list = new ArrayList<>(log.members(c));
      if (wants) {
        list.add(person);
        joins = true;
      } else list.removeIf(person::equals);
      l.add(Circles.members(log, c, list));
    }
    if (l.isEmpty()) return null;
    if (joins) for (Chains.Record r : log.widenings(person)) l.add(Circles.unwiden(log, r));
    return new Save("POST", Circles.CHANGES, person, l);
  }

  private static List<String> with (List<String> people, String person) {
    List<String> out = new ArrayList<>(people);
    if (!out.contains(person)) out.add(person);
    return out;
  }

  /** Every way [person] can ask, taken away; null when there is none. */
  public static Save removePerson (CircleLog log, String person) {
    List<Map<String, Object>> l = new ArrayList<>();
    String first = null;
    for (CircleLog.Asker a : log.askersOf(person)) {
      if (a.revoked) continue;
      if (first == null) first = a.id;
      l.add(Circles.revoke(log, a.id, null));
    }
    return first == null ? null : new Save("DELETE", Circles.ASKERS + "/" + first, person, l);
  }

  /** A new link for everyone who has one: person → its invite, in the order of the leaves. */
  public static Map<String, Circles.Invite> invites (CircleLog log, long expiresAtMs) {
    Map<String, Circles.Invite> out = new LinkedHashMap<>();
    for (String p : log.people()) if (!log.askersOf(p).isEmpty()) out.put(p, Circles.invite(log, p, expiresAtMs));
    return out;
  }

  public static Save reinviteAll (Map<String, Circles.Invite> invites) {
    List<Map<String, Object>> l = new ArrayList<>();
    for (Circles.Invite i : invites.values()) l.add(i.leaf);
    return new Save("POST", Circles.REINVITE_ALL, "", l);
  }

  public static Save invite (String person, Circles.Invite i) {
    return of("POST", Circles.INVITES, person, i.leaf);
  }

  /** "Confirm this device": its key recorded first, then the code it is to show. */
  public static Save sendCode (CircleLog log, String asker, String credSha, long nowMs) {
    return of("POST", Circles.ASKERS + "/" + asker + "/nonce", asker, Circles.pending(log, asker, credSha),
      Circles.nonce(log, asker, credSha, Proto.b64u(Proto.random(8)), nowMs, log.version("askers", asker) + 1));
  }

  public static Save confirmDevice (CircleLog log, String asker, String credSha) {
    return of("POST", Circles.ASKERS + "/" + asker + "/confirm", asker, Circles.confirm(log, asker, credSha));
  }

  public static Save removeDevice (CircleLog log, String asker, String credSha) {
    return of("DELETE", Circles.ASKERS + "/" + asker + "?device=" + credSha, asker, Circles.revoke(log, asker, credSha));
  }

  // ------------------------------------------------------------------------------------------ the front desk's own

  /** One change of the front desk's settings, its stop, or what is remembered. */
  public static Save change (Map<String, Object> leaf, String about) {
    return of("POST", Circles.CHANGES, about, leaf);
  }

  /** A sent answer taken back before its slot. */
  public static Save undo (CircleLog log, String ask) {
    return of("POST", Circles.ASKS + "/" + ask + "/undo", ask, Circles.undo(log, ask));
  }

  /** "Release the hold" from one held question: the person's answers go out again. */
  public static Save releaseHold (CircleLog log, String ask, String person) {
    return of("POST", Circles.ASKS + "/" + ask + "/release-hold", person, Circles.holdLift(log, person));
  }

  /** A trip with the content row of [text], or (null) as the log has it already. */
  public static Save trip (CircleLog log, String trip, String sha, String text, boolean deleted) {
    Map.Entry<String, Map<String, Object>> c = text == null ? null : CircleLog.newContent(text);
    Save s = of("POST", Circles.CHANGES, "trip:" + trip, Circles.tripConfirm(log, trip, c == null ? sha : c.getKey(), deleted));
    return c == null ? s : s.with(c.getKey(), c.getValue(), text);
  }

  /** "Not right?" under a trip Suslik found: his word on its days, so no circle is told of it ({@link Circles#notRight}). */
  public static Save notRight (CircleLog log, String trip, String from, String to, String country) {
    return of("POST", Circles.CHANGES, "trip:" + trip, Circles.notRight(log, trip, from, to, country));
  }

  /** The contours' names he confirmed, and the list when one of them joins it ({@link ContourNames}). */
  static Save contourNames (List<Map<String, Object>> leaves) {
    return new Save("POST", Circles.CHANGES, "contours", leaves);
  }

  /** His name, his home time zone, or the two together ({@link OwnerHome}). */
  static Save ownerHome (List<Map<String, Object>> leaves) {
    return new Save("POST", Circles.CHANGES, "owner", leaves);
  }

  Save text (Circles.Named n, String text) {
    return named(n, text);
  }

  /**
   * [contour]'s kind set to [kind] (a job, a hobby, personal life; null: none): the newest contours.set he signed, with
   * only that kind changed. Null when it is that already. It decides what Suslik proposes for the part and how much of
   * its facts a level lets Suslik read; the sheet shows it as a line of its own.
   */
  public static Save contourKind (CircleLog log, String contour, String kind) {
    Map<String, Map<String, Object>> had = log.contours();
    Map<String, Object> c = had.get(contour);
    if (c == null || Boolean.TRUE.equals(c.get("deleted"))) throw new IllegalArgumentException(contour + " is not one of his parts");
    if (kind != null && !Ticks.kinds("part").contains(kind)) throw new IllegalArgumentException("no part kind " + kind);
    if (java.util.Objects.equals(c.get("kind"), kind)) return null;
    List<Map<String, Object>> list = new ArrayList<>();
    for (Map<String, Object> x : had.values()) {
      Map<String, Object> row = new LinkedHashMap<>(x);
      if (contour.equals(x.get("id"))) {
        if (kind == null) row.remove("kind"); else row.put("kind", kind);
      }
      list.add(row);
    }
    return change(Circles.contoursSet(log, list), "contours");
  }

  /** contours.set as the Contours page has them, or null when the newest one he signed says the same. */
  public static Save contours (CircleLog log, List<Contours.Contour> page) {
    List<Map<String, Object>> list = new ArrayList<>();
    Map<String, Map<String, Object>> had = log.contours();
    for (Contours.Contour c : page) {
      Map<String, Object> row = ContourNames.row(c);
      // a part's kind (which levels it has in a circle) stays as signed: this list never changes it
      Object kind = had.containsKey(c.id) ? had.get(c.id).get("kind") : null;
      if (kind != null) row.put("kind", kind);
      list.add(row);
    }
    return list.equals(new ArrayList<>(log.contours().values())) ? null : change(Circles.contoursSet(log, list), "contours");
  }
}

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

  /** A new circle: its name and the empty policy it starts with. */
  public static Save newCircle (CircleLog log, String id, String name) {
    Circles.Named n = Circles.circleName(log, id, name, false);
    return of("POST", Circles.TRUST_CIRCLES, id, n.leaf, Circles.policy(log, id, Collections.emptyList(), Collections.emptyMap(), 3, false)).named(n, name);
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

  /** Those who are in another circle than [id]: a person is in one only, and moves on their own page ({@link #movePerson}). */
  public static Map<String, String> elsewhere (CircleLog log, String id) {
    Map<String, String> out = new LinkedHashMap<>();
    for (String p : log.people()) {
      String in = log.circleOf(p);
      if (in != null && !in.equals(id)) out.put(p, in);
    }
    return out;
  }

  /** A circle's list. Never with somebody of another circle: the senders would count them in two, and send nothing. */
  public static Save members (CircleLog log, String id, List<String> people) {
    for (String p : elsewhere(log, id).keySet()) if (people.contains(p)) throw new IllegalArgumentException(p + " is in another circle");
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
   * A person in another circle (null: in none): out of the old list, into the new one, and every answer remembered for
   * them void. Null when they are there already: two changes of one list at one version would be refused.
   */
  public static Save movePerson (CircleLog log, String person, String circle) {
    String old = log.circleOf(person);
    if (circle == null ? old == null : circle.equals(old)) return null;
    List<Map<String, Object>> l = new ArrayList<>();
    if (old != null) {
      List<String> left = new ArrayList<>(log.members(old));
      left.removeIf(person::equals);
      l.add(Circles.members(log, old, left));
    }
    if (circle != null) l.add(Circles.members(log, circle, with(log.members(circle), person)));
    for (Chains.Record r : log.widenings(person)) l.add(Circles.unwiden(log, r));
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

  /** contours.set as the Contours page has them, or null when the newest one he signed says the same. */
  public static Save contours (CircleLog log, List<Contours.Contour> page) {
    List<Map<String, Object>> list = new ArrayList<>();
    for (Contours.Contour c : page) list.add(ContourNames.row(c));
    return list.equals(new ArrayList<>(log.contours().values())) ? null : change(Circles.contoursSet(log, list), "contours");
  }
}

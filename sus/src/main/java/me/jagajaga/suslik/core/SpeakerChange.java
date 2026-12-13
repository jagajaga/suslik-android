/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * "Change…" on a meeting's speaker: who that speaker really is (the Mac's and the iPhone's SpeakerChange). The picker
 * offers the people found by a search, You, a new name, and Someone else / unknown; every choice is one request for this
 * speaker of this meeting (Meeting Sync's {@code POST /v1/recordings/<id>/speakers/<n>/name}), which relabels the
 * transcript, the summary's attributions and the talk time, and moves the voice's link to the person picked. It never
 * names the voice in all its meetings ({@code /v1/voices/<v>/name}) nor joins two voices ({@code /merge}): those fold
 * one name into another person's aliases, and a change of who spoke must add nobody's name to anyone. Swapping two
 * speakers is two changes, one per row. Pure: the app does the search, the drawing and the HTTP.
 */
public final class SpeakerChange {
  private SpeakerChange () { }

  /** Meeting Sync's limit on a name. */
  public static final int MAX_NAME = 80;

  public enum Kind { LIKELY, PERSON, ME, NEW_NAME, UNKNOWN }

  /** What the owner picked. */
  public static final class Choice {
    public final Kind kind;
    /** A person's id (a registry person "p_…", or a named voice); null for the others. */
    public final String id;
    /** The person's name, or the new name typed; null for You and unknown. */
    public final String name;

    private Choice (Kind kind, String id, String name) {
      this.kind = kind; this.id = id; this.name = name;
    }

    public static Choice person (String id, String name) { return new Choice(Kind.PERSON, id, name); }
    public static Choice me () { return new Choice(Kind.ME, null, null); }
    public static Choice newName (String name) { return new Choice(Kind.NEW_NAME, null, name); }
    public static Choice unknown () { return new Choice(Kind.UNKNOWN, null, null); }
  }

  /** The speaker being changed, as the meeting shows it. */
  public static final class Speaker {
    public final int speaker;
    public final String label;
    public final boolean owner, unnamed;
    /** Who the speaker is linked to now (a registry person or a voice id), or null. */
    public final String person;
    /** The transcript's guess for an unnamed speaker: name, registry id (may be null), confidence 0..1. */
    public String guessName, guessPersonId;
    public double guessConfidence = -1;

    public Speaker (int speaker, String label, boolean owner, boolean unnamed, String person) {
      this.speaker = speaker; this.label = label; this.owner = owner; this.unnamed = unnamed; this.person = person;
    }

    public Speaker guess (String name, String personId, double confidence) {
      guessName = name; guessPersonId = personId; guessConfidence = confidence;
      return this;
    }

    /** What the picker calls them: "You" for the owner. */
    public String name () { return owner ? "You" : label; }
  }

  /** One of your people from the search. */
  public static final class Person {
    public final String id, name;
    public final int meetings;

    public Person (String id, String name, int meetings) {
      this.id = id; this.name = name; this.meetings = meetings;
    }
  }

  /** One line of the picker. */
  public static final class Option {
    public final Kind kind;
    public final Choice choice;
    public final String title, subtitle;

    Option (Kind kind, Choice choice, String title, String subtitle) {
      this.kind = kind; this.choice = choice; this.title = title; this.subtitle = subtitle;
    }

    /** Under "Your people" / "Found" (the rest come after a rule). */
    public boolean people () { return kind == Kind.LIKELY || kind == Kind.PERSON || kind == Kind.NEW_NAME; }
  }

  /** The request for a choice: always this speaker of this meeting, never the voice everywhere. */
  public static final class Request {
    /** Under Meeting Sync ({@code /v1/recordings/<id>/speakers/<n>/name}). */
    public final String path;
    public final JSONObject body;
    /** The name sent ("me" for the owner, "" for unknown) and the registry person linked, or null. */
    public final String name, personId;

    Request (String path, JSONObject body, String name, String personId) {
      this.path = path; this.body = body; this.name = name; this.personId = personId;
    }
  }

  public static Request request (String recording, int speaker, Choice c) {
    String name, personId = null;
    switch (c.kind) {
      case LIKELY:
      case PERSON:
        name = clean(c.name);
        // Only a registry person is linked by id (Meeting Sync takes nothing else); a named voice is found by its name.
        if (c.id != null && c.id.startsWith("p_")) personId = c.id;
        break;
      case ME:
        name = "me";
        break;
      case NEW_NAME:
        name = clean(c.name);
        break;
      default:
        // Not who it says and nobody you can name: an empty name puts the speaker back to an unnamed voice.
        name = "";
        break;
    }
    JSONObject body = new JSONObject();
    try {
      body.put("name", name);
      if (personId != null) body.put("person_id", personId);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
    return new Request("/v1/recordings/" + segment(recording) + "/speakers/" + speaker + "/name", body, name, personId);
  }

  /** What the row says at once, while Meeting Sync works ("me" is shown as You by the rows). */
  public static String shownAs (Choice c, int speaker) {
    switch (c.kind) {
      case ME: return "me";
      case UNKNOWN: return "Speaker " + speaker;
      default: return clean(c.name);
    }
  }

  /**
   * The picker's lines for [s], with [found] from the people search for [query]: the transcript's guess first (an
   * unnamed speaker), the people found, a new person by the name typed, You, and Someone else / unknown. Who the
   * speaker already is is left out.
   */
  public static List<Option> options (Speaker s, String query, List<Person> found) {
    List<Option> out = new ArrayList<>();
    String typed = clean(query);
    String current = s.unnamed || s.owner ? null : lower(s.label);
    if (s.unnamed && s.guessName != null && typed.isEmpty()) {
      String sure = s.guessConfidence >= 0
        ? String.format(Locale.ROOT, "%d%% sure from the transcript", Math.round(s.guessConfidence * 100)) : null;
      out.add(new Option(Kind.LIKELY, Choice.person(s.guessPersonId != null ? s.guessPersonId : s.guessName, s.guessName), s.guessName, sure));
    }
    for (Person p : found == null ? Collections.<Person>emptyList() : found) {
      if (p.name == null || p.name.trim().isEmpty()) continue;
      if (lower(p.name).equals(current) || (s.person != null && s.person.equals(p.id))) continue;
      if (has(out, p.name)) continue;
      out.add(new Option(Kind.PERSON, Choice.person(p.id, p.name), p.name, p.meetings > 0 ? meetings(p.meetings) : null));
    }
    if (!typed.isEmpty() && !lower(typed).equals(current) && !foundByName(found, typed) && !has(out, typed)
      && !lower(typed).equals("me")) {
      // ("me" is how Meeting Sync is told the owner: You is the line for that.)
      out.add(new Option(Kind.NEW_NAME, Choice.newName(typed), "New person “" + typed + "”", "Not in your people yet"));
    }
    if (!s.owner) out.add(new Option(Kind.ME, Choice.me(), "You", "Your own voice"));
    if (!s.unnamed) {
      out.add(new Option(Kind.UNKNOWN, Choice.unknown(), "Someone else / unknown",
        "Not " + (s.owner ? "you" : s.label) + ", and nobody you can name"));
    }
    return out;
  }

  /** The first line the field's Enter picks: a person or the new name, never You or unknown. */
  public static Option first (List<Option> options) {
    for (Option o : options) if (o.people()) return o;
    return null;
  }

  /** "Who is Blake Ito?" / "Who is You?" reads wrong: the owner's row asks "Who is this?". */
  public static String question (Speaker s) {
    return s.owner ? "Who is this?" : "Who is " + s.label + "?";
  }

  /** The note under the list. */
  public static final String SCOPE = "Changes this meeting only: its transcript, summary and talk time.";

  /** The list's header: everyone before typing, what the search found after. */
  public static String header (String query) {
    return clean(query).isEmpty() ? "Your people" : "Found";
  }

  /** What the list says with no person in it (once the search answered). */
  public static String empty (String query) {
    return clean(query).isEmpty() ? "Type a name to find someone." : "Nobody found.";
  }

  public static String meetings (int n) {
    return n == 1 ? "1 meeting" : n + " meetings";
  }

  /** A name as it is sent: one space between words, at most 80 characters (Meeting Sync's limit). */
  public static String clean (String s) {
    if (s == null) return "";
    String one = s.trim().replaceAll("\\s+", " ");
    return one.length() > MAX_NAME ? one.substring(0, MAX_NAME).trim() : one;
  }

  private static boolean foundByName (List<Person> found, String name) {
    if (found == null) return false;
    for (Person p : found) if (p.name != null && p.name.equalsIgnoreCase(name)) return true;
    return false;
  }

  private static boolean has (List<Option> out, String title) {
    for (Option o : out) if (o.kind != Kind.NEW_NAME && o.title.equalsIgnoreCase(title)) return true;
    return false;
  }

  private static String lower (String s) { return s == null ? null : s.toLowerCase(Locale.ROOT); }

  private static String segment (String s) {
    try {
      return java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20");
    } catch (java.io.UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }
}

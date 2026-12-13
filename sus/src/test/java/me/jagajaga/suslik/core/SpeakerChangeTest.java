package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

// feature: meetings.speaker_change
/** "Change…" on a meeting's speaker: the picker's lines and the one request each choice makes. */
public class SpeakerChangeTest {
  private static final List<SpeakerChange.Person> PEOPLE = Arrays.asList(
    new SpeakerChange.Person("p_0a1b2c", "Jan Novak", 2),
    new SpeakerChange.Person("p_0d1e2f", "Blake Ito", 4),
    new SpeakerChange.Person("v_anna", "Anna Kovacs", 1));

  private static SpeakerChange.Speaker blake () {
    return new SpeakerChange.Speaker(2, "Blake Ito", false, false, "p_0d1e2f");
  }

  private static SpeakerChange.Speaker you () {
    return new SpeakerChange.Speaker(1, "You", true, false, "owner");
  }

  private static SpeakerChange.Speaker unnamed () {
    return new SpeakerChange.Speaker(3, "Speaker 3", false, true, "v_u3").guess("Lydia Haven", "p_aa11bb", 0.88);
  }

  private static List<String> titles (List<SpeakerChange.Option> o) {
    List<String> out = new ArrayList<>();
    for (SpeakerChange.Option x : o) out.add(x.title);
    return out;
  }

  private static SpeakerChange.Option kind (List<SpeakerChange.Option> o, SpeakerChange.Kind k) {
    for (SpeakerChange.Option x : o) if (x.kind == k) return x;
    return null;
  }

  // ---------------------------------------------------------------- the picker's lines

  @Test
  public void aNamedSpeakerGetsYourPeopleThenYouThenSomeoneElseOrUnknown () {
    List<SpeakerChange.Option> o = SpeakerChange.options(blake(), "", PEOPLE);
    // Blake is who it says now: not offered again.
    assertEquals(Arrays.asList("Jan Novak", "Anna Kovacs", "You", "Someone else / unknown"), titles(o));
    assertEquals("2 meetings", o.get(0).subtitle);
    assertEquals("1 meeting", o.get(1).subtitle);
    assertEquals("Not Blake Ito, and nobody you can name", kind(o, SpeakerChange.Kind.UNKNOWN).subtitle);
    assertEquals("Your own voice", kind(o, SpeakerChange.Kind.ME).subtitle);
    assertTrue(o.get(0).people());
    assertFalse(kind(o, SpeakerChange.Kind.ME).people());
    assertFalse(kind(o, SpeakerChange.Kind.UNKNOWN).people());
  }

  @Test
  public void theOwnersRowCanBeChangedToSomeoneElseOrUnknownButNotToYou () {
    List<SpeakerChange.Option> o = SpeakerChange.options(you(), "", PEOPLE);
    assertEquals(Arrays.asList("Jan Novak", "Blake Ito", "Anna Kovacs", "Someone else / unknown"), titles(o));
    assertNull(kind(o, SpeakerChange.Kind.ME));
    assertEquals("Not you, and nobody you can name", kind(o, SpeakerChange.Kind.UNKNOWN).subtitle);
    assertEquals("Who is this?", SpeakerChange.question(you()));
    assertEquals("Who is Blake Ito?", SpeakerChange.question(blake()));
  }

  @Test
  public void anUnnamedSpeakerStartsWithTheTranscriptsGuessAndHasNoUnknownLine () {
    List<SpeakerChange.Option> o = SpeakerChange.options(unnamed(), "", PEOPLE);
    assertEquals(SpeakerChange.Kind.LIKELY, o.get(0).kind);
    assertEquals("Lydia Haven", o.get(0).title);
    assertEquals("88% sure from the transcript", o.get(0).subtitle);
    assertNull(kind(o, SpeakerChange.Kind.UNKNOWN));
    assertEquals("You", o.get(o.size() - 1).title);
  }

  @Test
  public void typingANameOffersANewPersonUnlessSomeoneIsCalledThat () {
    List<SpeakerChange.Option> o = SpeakerChange.options(blake(), "  Mila   Stone ", Collections.<SpeakerChange.Person>emptyList());
    assertEquals(Arrays.asList("New person “Mila Stone”", "You", "Someone else / unknown"), titles(o));
    assertEquals("Mila Stone", o.get(0).choice.name);
    assertEquals("Not in your people yet", o.get(0).subtitle);
    assertEquals(SpeakerChange.Kind.NEW_NAME, SpeakerChange.first(o).kind);

    List<SpeakerChange.Option> same = SpeakerChange.options(blake(), "jan novak", PEOPLE.subList(0, 1));
    assertNull(kind(same, SpeakerChange.Kind.NEW_NAME));
    assertEquals("Jan Novak", SpeakerChange.first(same).title);
    // Typing who the speaker already is offers nothing new; "me" is the You line, not a person called me.
    assertNull(kind(SpeakerChange.options(blake(), "Blake Ito", Collections.<SpeakerChange.Person>emptyList()), SpeakerChange.Kind.NEW_NAME));
    assertNull(kind(SpeakerChange.options(blake(), "Me", Collections.<SpeakerChange.Person>emptyList()), SpeakerChange.Kind.NEW_NAME));
    // The guess is for the empty field only.
    assertNull(kind(SpeakerChange.options(unnamed(), "Jan", PEOPLE.subList(0, 1)), SpeakerChange.Kind.LIKELY));
  }

  @Test
  public void enterNeverPicksYouOrUnknown () {
    assertNull(SpeakerChange.first(SpeakerChange.options(blake(), "", Collections.<SpeakerChange.Person>emptyList())));
  }

  @Test
  public void theWords () {
    assertEquals("Your people", SpeakerChange.header(""));
    assertEquals("Found", SpeakerChange.header("Ja"));
    assertEquals("Type a name to find someone.", SpeakerChange.empty(" "));
    assertEquals("Nobody found.", SpeakerChange.empty("Zed"));
    assertEquals("Changes this meeting only: its transcript, summary and talk time.", SpeakerChange.SCOPE);
  }

  // ---------------------------------------------------------------- the request: this speaker only, no alias

  @Test
  public void everyChoiceNamesThisSpeakerOfThisMeetingOnly () {
    SpeakerChange.Choice[] all = {
      SpeakerChange.Choice.person("p_0a1b2c", "Jan Novak"), SpeakerChange.Choice.person("v_anna", "Anna Kovacs"),
      SpeakerChange.Choice.me(), SpeakerChange.Choice.newName("Mila Stone"), SpeakerChange.Choice.unknown()};
    for (SpeakerChange.Choice c : all) {
      SpeakerChange.Request r = SpeakerChange.request("demo meeting/1", 2, c);
      assertEquals("/v1/recordings/demo%20meeting%2F1/speakers/2/name", r.path);
      // Never the voice everywhere (/v1/voices/<v>/name) nor a merge: those add the name to someone's aliases.
      assertFalse(r.path, r.path.contains("/voices/"));
      assertFalse(r.path, r.path.contains("merge"));
      assertFalse(r.body.has("into"));
      assertFalse(r.body.has("voice"));
    }
  }

  @Test
  public void eachChoiceSendsItsName () {
    SpeakerChange.Request jan = SpeakerChange.request("m1", 2, SpeakerChange.Choice.person("p_0a1b2c", "Jan Novak"));
    assertEquals("Jan Novak", jan.body.getString("name"));
    assertEquals("p_0a1b2c", jan.body.getString("person_id"));

    // A named voice is not a registry person: found by its name, no id (Meeting Sync refuses any other id).
    SpeakerChange.Request anna = SpeakerChange.request("m1", 2, SpeakerChange.Choice.person("v_anna", "Anna Kovacs"));
    assertEquals("Anna Kovacs", anna.body.getString("name"));
    assertFalse(anna.body.has("person_id"));

    assertEquals("me", SpeakerChange.request("m1", 3, SpeakerChange.Choice.me()).body.getString("name"));
    SpeakerChange.Request mila = SpeakerChange.request("m1", 3, SpeakerChange.Choice.newName("  Mila \n Stone "));
    assertEquals("Mila Stone", mila.body.getString("name"));
    assertFalse(mila.body.has("person_id"));

    // Unknown: an empty name puts the speaker back to an unnamed voice.
    SpeakerChange.Request unknown = SpeakerChange.request("m1", 1, SpeakerChange.Choice.unknown());
    assertEquals("", unknown.body.getString("name"));
    assertFalse(unknown.body.has("person_id"));
    assertEquals(1, unknown.body.length());
  }

  @Test
  public void theRowShowsThePickAtOnce () {
    assertEquals("Jan Novak", SpeakerChange.shownAs(SpeakerChange.Choice.person("p_0a1b2c", "Jan Novak"), 2));
    assertEquals("me", SpeakerChange.shownAs(SpeakerChange.Choice.me(), 2));
    assertEquals("Speaker 2", SpeakerChange.shownAs(SpeakerChange.Choice.unknown(), 2));
  }

  @Test
  public void aNameIsCutToMeetingSyncsLimit () {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < 30; i++) b.append("Name ");
    String sent = SpeakerChange.request("m1", 2, SpeakerChange.Choice.newName(b.toString())).name;
    assertTrue(sent.length() <= SpeakerChange.MAX_NAME);
    assertEquals(sent.trim(), sent);
  }

  // ---------------------------------------------------------------- the picker on the phone

  private static String picker () throws IOException {
    for (UiSources.Source s : UiSources.sources()) if (s.path.equals("me/jagajaga/suslik/meetings/SusSpeakerChange.kt")) return s.code;
    throw new AssertionError("meetings/SusSpeakerChange.kt is gone");
  }

  @Test
  public void thePickerSendsOnlyThisSpeakersChange () throws IOException {
    String code = picker();
    // Its one request is SpeakerChange's, followed like any naming.
    assertTrue(code.contains("SpeakerChange.request(recording, s.speaker, choice)"));
    assertTrue(java.util.regex.Pattern.compile("SusNaming\\.start\\(\"name\", VoiceNaming\\.Asked\\.speaker\\([^\\n]*\\), r\\.path, r\\.body,")
      .matcher(code).find());
    // Never the voice's own naming (SusVoiceNaming, /v1/voices/<v>/name) nor a merge: no alias for anyone.
    for (String banned : new String[] {"/voices/", "merge", "SusVoiceNaming", "Asked.voice", "MeetingData.post("}) {
      assertFalse("SusSpeakerChange.kt must not use " + banned, code.contains(banned));
    }
  }
}

package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class PersonDossierTest {
  private static final String JSON = "{\"status\":\"ready\",\"name\":\"Owen H.\",\"updatedAt\":1794388692,"
    + "\"contacts\":[{\"kind\":\"phone\",\"value\":\"+16505550100\"},{\"kind\":\"telegram\",\"value\":\"555123\",\"label\":\"Owen H.\",\"ref\":{\"telegramChatId\":555123}}],"
    + "\"counts\":{\"meetings\":52,\"notes\":1,\"emails\":0,\"telegram\":0,\"chats\":3},"
    + "\"dossier\":{\"summary\":\" Owen is person A. \",\"sourceCount\":14,"
    + "\"facts\":[{\"text\":\"Fact 1\",\"sources\":[\"S3\",\"S7\"]},{\"text\":\"  \",\"sources\":[\"S1\"]}],"
    + "\"topics\":[{\"text\":\"Kestrel ads\",\"sources\":[\"S3\"]}],"
    + "\"threads\":[{\"text\":\"Thread 1\",\"who\":\"you\",\"sources\":[\"S9\",\"S1\"]},{\"text\":\"Intro to Halvorsen\",\"who\":\"them\",\"sources\":[\"S3\"]}],"
    + "\"lastContact\":{\"date\":\"2026-11-04\",\"kind\":\"meeting\",\"about\":\"Atlas project\",\"sources\":[\"S1\"]}},"
    + "\"sources\":[{\"id\":\"S1\",\"kind\":\"meeting\",\"title\":\"Проект Атлас\",\"date\":\"2026-11-04\",\"ref\":{\"meeting\":\"r1\"}},"
    + "{\"id\":\"S3\",\"kind\":\"meeting\",\"title\":\"Реклама Kestrel\",\"date\":\"2026-11-03\",\"ref\":{\"meeting\":\"r3\"}},"
    + "{\"id\":\"S7\",\"kind\":\"chat\",\"title\":\"Chat 1\",\"date\":\"2026-11-02\",\"ref\":{\"chat\":42,\"message\":7}}]}";

  @Test
  public void parsesTheDossier () {
    PersonDossier d = PersonDossier.parse(JSON);
    assertTrue(d.ready());
    assertEquals("Owen is person A.", d.summary);
    assertEquals(1, d.facts.size()); // a blank fact is dropped
    assertEquals("you", d.threads.get(0).who);
    assertEquals("them", d.threads.get(1).who);
    assertEquals("2026-11-04", d.lastContactDate);
    assertEquals(Integer.valueOf(52), d.counts.get("meetings"));
    assertEquals(555123L, d.contacts.get(1).telegramChatId);
    assertEquals(42L, d.sources.get("S7").chat);
  }

  @Test
  public void aThreadOpensItsFirstKnownSource () {
    PersonDossier d = PersonDossier.parse(JSON);
    // S9 is not among the sources sent (not cited by anything kept): the next one opens.
    assertEquals("r1", d.firstSource(d.threads.get(0)).meeting);
    assertEquals("4 Nov · Проект Атлас +1", d.sourceLine(d.threads.get(0), (s) -> s.equals("2026-11-04") ? "4 Nov" : s));
  }

  @Test
  public void strikingRemovesOnlyThatItem () {
    PersonDossier d = PersonDossier.parse(JSON);
    PersonDossier after = d.without(d.facts.get(0));
    assertTrue(after.facts.isEmpty());
    assertEquals(2, after.threads.size());
    assertEquals(1, d.facts.size()); // the original is untouched
  }

  @Test
  public void buildingAndBrokenAnswers () {
    PersonDossier b = PersonDossier.parse("{\"status\":\"building\",\"dossier\":null,\"sources\":[]}");
    assertTrue(b.building());
    assertFalse(b.hasContent());
    PersonDossier x = PersonDossier.parse("not json");
    assertEquals(PersonDossier.EMPTY, x.status);
    assertNull(x.lastContact);
  }

  @Test
  public void contactsTheRegistryAlreadyShowsAreNotRepeated () {
    PersonDossier d = PersonDossier.parse(JSON);
    assertEquals(1, PersonDossier.merge(d.contacts, Collections.singletonList(new String[] {"phone", "16505550100"})).size());
    assertEquals(2, PersonDossier.merge(d.contacts, Arrays.<String[]>asList()).size());
  }
}

package me.jagajaga.suslik.core;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;

/** One sign-in's id and whose account it is: derived, never saved separately, and never from the sign-in's name. */
public class SignInTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  private static final String SERVER = "https://suslik.example.org";

  @Test public void theIdIsTheSameForTheSameSignInAndNewForANewOne () {
    assertEquals(SignIn.id(SERVER, "tok-1"), SignIn.id(SERVER, "tok-1")); // after a restart: same server, same login
    assertNotEquals(SignIn.id(SERVER, "tok-1"), SignIn.id(SERVER, "tok-2")); // a new sign-in mints a new login
    assertNotEquals(SignIn.id(SERVER, "tok-1"), SignIn.id("https://other.example.org", "tok-1"));
    assertFalse(SignIn.id(SERVER, "tok-1").contains("tok-1"));
    assertNull(SignIn.id(SERVER, ""));
    assertNull(SignIn.id(null, "tok-1"));
  }

  @Test public void notificationRepliesUseTheSameId () {
    // Notifications shown before this change carry the old hash: it must be the very same value.
    assertEquals(SignIn.id(SERVER, "tok-1"), NotifyReply.signIn(SERVER, "tok-1"));
    assertEquals(NotifyReply.Decision.SEND, NotifyReply.decide(SignIn.id(SERVER, "tok-1"), SERVER, "tok-1"));
  }

  @Test public void theOwnerIsTheServersIdWithTheUserIdNotTheAddress () {
    String a = SignIn.owner("5e1f0c", "https://lan.example.org", "1");
    assertEquals(a, SignIn.owner("5e1f0c", "https://public.example.org", "1")); // another address, the same server
    assertNotEquals(a, SignIn.owner("5e1f0c", "https://lan.example.org", "2")); // another user
    assertNotEquals(a, SignIn.owner("77aa01", "https://lan.example.org", "1")); // another server
    assertNull(SignIn.owner("5e1f0c", SERVER, ""));
  }

  @Test public void aServerThatDoesNotNameItselfIsNamedByItsAddress () {
    String old = SignIn.owner("", SERVER, "1");
    assertEquals(old, SignIn.owner(null, SERVER, "1"));
    assertNotEquals(old, SignIn.owner("", "https://other.example.org", "1"));
    assertNotEquals(old, SignIn.owner("x", SERVER, "1")); // never mistaken for a server id
  }

  @Test public void theLabelSaysWhoAndWhere () {
    assertEquals("Ada on suslik.example.org", SignIn.ownerLabel(SERVER + "/", "Ada"));
    assertEquals("suslik.example.org:8443", SignIn.ownerLabel("https://suslik.example.org:8443/x", " "));
  }

  @Test public void aSignInIsReadAsOneWhole () {
    SignIn s = new SignIn(SERVER, "tok-1", "", null);
    assertEquals(SERVER, s.server);
    assertEquals("tok-1", s.token);
    assertEquals(SignIn.id(SERVER, "tok-1"), s.id);
    assertNull(s.owner); // not known until /me answers
    assertEquals("", s.ownerLabel);
  }

  @Test public void theSessionKeepsWhoseAccountItIs () throws IOException {
    File dir = tmp.newFolder();
    SessionStore store = new SessionStore(dir);
    SusModel.Session s = new SusModel.Session(SERVER, "tok-1", "Ada", "Bot");
    store.save(s);
    assertEquals("", store.load().owner); // saved before /me was read
    s.owner = SignIn.owner("5e1f0c", SERVER, "1");
    s.ownerLabel = "Ada on suslik.example.org";
    store.save(s);
    assertEquals(s.owner, store.load().owner);
    assertEquals("Ada on suslik.example.org", store.load().ownerLabel);
    assertEquals("tok-1", store.load().token);
  }
}

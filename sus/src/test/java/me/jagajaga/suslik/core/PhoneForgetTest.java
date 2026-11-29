package me.jagajaga.suslik.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

/** "Forget this phone": the phone's key goes only on the server's final yes to that very change. Invented values only. */
public class PhoneForgetTest {
  private static final String ID = "0123456789abcdef01234567", ACCOUNT = "https://one.example\nlogin-one", KEY = "key-one";

  private static PhoneForget asked () {
    PhoneForget f = new PhoneForget(ACCOUNT, KEY);
    f.sent(ID);
    return f;
  }

  private static Secrets.Change answer (String json) {
    return Secrets.change(new JSONObject(json));
  }

  private static Secrets.Change yes (String id) {
    return answer("{\"id\":\"" + id + "\",\"state\":\"done\",\"ok\":true,\"message\":\"This phone can no longer make changes.\"}");
  }

  @Test public void theFinalYesRemovesTheKey () {
    assertTrue(asked().removesKey(yes(ID), ACCOUNT, KEY));
  }

  @Test public void theFinalYesAfterWaitingRemovesTheKey () {
    PhoneForget f = asked();
    f.removesKey(answer("{\"id\":\"" + ID + "\",\"state\":\"waiting\"}"), ACCOUNT, KEY);
    assertTrue(f.removesKey(yes(ID), ACCOUNT, KEY));
  }

  @Test public void aWaitingAnswerKeepsTheKey () {
    assertFalse(asked().removesKey(answer("{\"id\":\"" + ID + "\",\"state\":\"waiting\"}"), ACCOUNT, KEY));
  }

  @Test public void anAnswerStillBeingAppliedKeepsTheKey () {
    for (String state : new String[] {"staged", "applying", "something-new"}) {
      assertFalse(state, asked().removesKey(answer("{\"id\":\"" + ID + "\",\"state\":\"done\",\"ok\":true,\"apply\":{\"state\":\"" + state + "\"}}"), ACCOUNT, KEY));
    }
  }

  @Test public void aRefusedLostOrMissingAnswerKeepsTheKey () {
    assertFalse("no answer", asked().removesKey(null, ACCOUNT, KEY));
    for (String code : new String[] {"", "lost", "stale", "mismatch", "replayed"}) {
      assertFalse(code, asked().removesKey(answer("{\"id\":\"" + ID + "\",\"state\":\"done\",\"ok\":false,\"code\":\"" + code + "\"}"), ACCOUNT, KEY));
    }
    for (String state : new String[] {"failed", "rejected"}) {
      assertFalse(state, asked().removesKey(answer("{\"id\":\"" + ID + "\",\"state\":\"done\",\"ok\":true,\"apply\":{\"state\":\"" + state + "\"}}"), ACCOUNT, KEY));
    }
  }

  @Test public void anAnswerToAnotherChangeKeepsTheKey () {
    assertFalse(asked().removesKey(yes("89abcdef0123456789abcdef"), ACCOUNT, KEY));
    assertFalse("no id", asked().removesKey(answer("{\"state\":\"done\",\"ok\":true}"), ACCOUNT, KEY));
    assertFalse("never sent", new PhoneForget(ACCOUNT, KEY).removesKey(answer("{\"state\":\"done\",\"ok\":true}"), ACCOUNT, KEY));
  }

  @Test public void anAnswerAfterTheSignInChangedKeepsTheKey () {
    assertFalse("another server", asked().removesKey(yes(ID), "https://two.example\nlogin-one", KEY));
    assertFalse("signed in again", asked().removesKey(yes(ID), "https://one.example\nlogin-two", KEY));
    assertFalse("signed out", asked().removesKey(yes(ID), null, KEY));
    PhoneForget signedOut = new PhoneForget(null, KEY);
    signedOut.sent(ID);
    assertFalse("asked while signed out", signedOut.removesKey(yes(ID), null, KEY));
  }

  @Test public void anAnswerAfterTheKeyChangedKeepsTheKey () {
    assertFalse("another key", asked().removesKey(yes(ID), ACCOUNT, "key-two"));
    assertFalse("the key cannot be read", asked().removesKey(yes(ID), ACCOUNT, null));
  }

  @Test public void onlyAClearRefusalMeansTheHostNeverGotIt () {
    for (int status : new int[] {400, 401, 403, 429}) assertTrue("" + status, PhoneForget.neverTaken(status));
    for (int status : new int[] {0, 200, 307, 408, 409, 500, 502, 504}) assertFalse("" + status, PhoneForget.neverTaken(status));
  }
}

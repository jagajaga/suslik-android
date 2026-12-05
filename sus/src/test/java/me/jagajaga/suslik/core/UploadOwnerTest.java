package me.jagajaga.suslik.core;

import me.jagajaga.meetingsync.UploadOwner;
import me.jagajaga.meetingsync.UploadOwner.Decision;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** meetingsync-core's UploadOwner: a queued recording goes only to the account it was queued under. */
public class UploadOwnerTest {
  private static final String ANN = "owner-ann", BOB = "owner-bob", S1 = "signin-1", S2 = "signin-2";

  @Test public void decisions () {
    // signed out, or the account not known yet: wait
    assertEquals(Decision.WAIT, UploadOwner.decide(ANN, S1, null, null, true));
    assertEquals(Decision.WAIT, UploadOwner.decide("", "", null, S1, true));
    // queued by an older app (nothing stamped): this account's, as before
    assertEquals(Decision.ADOPT, UploadOwner.decide("", "", ANN, S1, true));
    assertEquals(Decision.ADOPT, UploadOwner.decide(null, null, ANN, S1, true));
    // queued in this sign-in before its account was known: this account's
    assertEquals(Decision.ADOPT, UploadOwner.decide("", S1, ANN, S1, true));
    // queued in another sign-in whose account was never known: nobody can tell whose
    assertEquals(Decision.HOLD, UploadOwner.decide("", S1, ANN, S2, true));
    // its own account, also after signing in again (a new sign-in)
    assertEquals(Decision.UPLOAD, UploadOwner.decide(ANN, S1, ANN, S2, true));
    // another account's: kept, never sent
    assertEquals(Decision.HOLD, UploadOwner.decide(ANN, S1, BOB, S2, true));
    assertEquals(Decision.HOLD, UploadOwner.decide(ANN, S1, BOB, S1, true));
  }

  @Test public void withoutAccountsOnlyUnownedRecordingsGo () {
    // The demo: what was queued there goes there as before, but a real account's recording is never sent to it.
    assertEquals(Decision.UPLOAD, UploadOwner.decide("", "", null, null, false));
    assertEquals(Decision.HOLD, UploadOwner.decide(ANN, S1, null, null, false));
  }

  private static JSONObject entry (String owner, String signIn, String held) throws Exception {
    JSONObject e = new JSONObject().put("id", "f1").put(UploadOwner.OWNER, owner).put(UploadOwner.SIGN_IN, signIn).put(UploadOwner.LABEL, "Ann on a.example");
    if (held != null) e.put(UploadOwner.HELD, held);
    return e;
  }

  @Test public void writingAnEntryAgainKeepsWhoseItIs () throws Exception {
    JSONObject fresh = UploadOwner.stamp(new JSONObject().put("id", "f1"), entry(ANN, S1, UploadOwner.HELD_OTHER), BOB, S2, "Bob");
    assertEquals(ANN, fresh.getString(UploadOwner.OWNER));
    assertEquals(S1, fresh.getString(UploadOwner.SIGN_IN));
    assertEquals(UploadOwner.HELD_OTHER, fresh.getString(UploadOwner.HELD));
    // queued in a sign-in before its account was known: still that sign-in's
    JSONObject early = UploadOwner.stamp(new JSONObject(), entry("", S1, null), BOB, S2, "Bob");
    assertEquals("", early.getString(UploadOwner.OWNER));
    assertEquals(S1, early.getString(UploadOwner.SIGN_IN));
    // a new entry gets the current account
    JSONObject made = UploadOwner.stamp(new JSONObject(), null, BOB, S2, "Bob");
    assertEquals(BOB, made.getString(UploadOwner.OWNER));
    assertEquals(S2, made.getString(UploadOwner.SIGN_IN));
    assertEquals("", UploadOwner.held(made));
    // an older app's entry (nothing stamped) is stamped now
    assertEquals(BOB, UploadOwner.stamp(new JSONObject(), new JSONObject().put("id", "f1"), BOB, S2, "").getString(UploadOwner.OWNER));
  }

  @Test public void heldEntriesAreRequeuedOnlyForTheirAccountAndOnlyWhenAsked () throws Exception {
    JSONObject waiting = entry(ANN, S1, null);
    assertTrue(UploadOwner.mayRequeue(waiting, BOB, false)); // not held: as before (its worker decides)
    JSONObject held = entry(ANN, S1, UploadOwner.HELD_OTHER);
    assertFalse(UploadOwner.mayRequeue(held, ANN, false)); // after another upload, or the sweep: never (no loop)
    assertTrue(UploadOwner.mayRequeue(held, ANN, true)); // the app opened, or Ann's account became known
    assertFalse(UploadOwner.mayRequeue(held, BOB, true));
    assertFalse(UploadOwner.mayRequeue(held, null, true));
    assertFalse(UploadOwner.mayRequeue(entry("", S1, UploadOwner.HELD_OTHER), ANN, true)); // nobody's name: stays held
  }

  @Test public void aScanNeverQueuesAnotherAccountsHeldRecording () throws Exception {
    assertTrue(UploadOwner.scanMayQueue(null, BOB));
    assertTrue(UploadOwner.scanMayQueue(entry(ANN, S1, null), BOB)); // queued, not held: the worker decides
    assertFalse(UploadOwner.scanMayQueue(entry(ANN, S1, UploadOwner.HELD_REFUSED), BOB));
    assertTrue(UploadOwner.scanMayQueue(entry(ANN, S1, UploadOwner.HELD_REFUSED), ANN));
    assertFalse(UploadOwner.scanMayQueue(entry("", S1, UploadOwner.HELD_OTHER), ANN));
  }

  @Test public void anAccountSwitchIsRecordedOnceAndOnlyThen () {
    // the first scan after the update takes the account without asking
    assertArrayEquals(new String[] {ANN, "0"}, UploadOwner.afterScan("", 0, ANN, 1000));
    // the same account: nothing changes
    assertArrayEquals(new String[] {ANN, "0"}, UploadOwner.afterScan(ANN, 0, ANN, 2000));
    // not known (signed out): nothing changes
    assertArrayEquals(new String[] {ANN, "0"}, UploadOwner.afterScan(ANN, 0, null, 2000));
    // another account: the switch time
    assertArrayEquals(new String[] {BOB, "3000"}, UploadOwner.afterScan(ANN, 0, BOB, 3000));
    // later scans under it keep that time
    assertArrayEquals(new String[] {BOB, "3000"}, UploadOwner.afterScan(BOB, 3000, BOB, 4000));
  }

  @Test public void onlyFilesFromBeforeTheSwitchWait () {
    assertTrue(UploadOwner.keptBack(2999, 3000));
    assertFalse(UploadOwner.keptBack(3000, 3000));
    assertFalse(UploadOwner.keptBack(5000, 3000));
    assertFalse(UploadOwner.keptBack(1, 0)); // no switch
  }
}

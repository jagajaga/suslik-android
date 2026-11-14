package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.security.SecureRandom;
import java.util.Base64;

/** Settings → Secrets & payments: the card form's checks, the request the host verifies, the demo's server. */
public class SecureOpsTest {
  private static final String KEY = Base64.getEncoder().encodeToString(range(91));

  private static byte[] range (int n) {
    byte[] b = new byte[n];
    for (int i = 0; i < n; i++) b[i] = (byte) i;
    return b;
  }

  @Before public void fresh () { DemoSecure.reset(); }

  // ---- the card form

  @Test public void cardNumbers () {
    assertTrue(CardCheck.numberOk("4242 4242 4242 4242"));
    assertFalse(CardCheck.numberOk("4242 4242 4242 4241"));         // one digit off
    assertFalse(CardCheck.numberOk("4242"));
    assertEquals("Visa", CardCheck.brand("4242"));
    assertEquals("Mastercard", CardCheck.brand("5555 5555"));
    assertEquals("Mastercard", CardCheck.brand("2223 0000"));
    assertEquals("Amex", CardCheck.brand("3782"));
    assertEquals("", CardCheck.brand("9"));
    assertEquals("4242 4242 4242 4242", CardCheck.format("4242424242424242"));
    assertEquals("3782 822463 10005", CardCheck.format("378282246310005"));
    assertEquals("4242 42", CardCheck.format("4242-42"));
  }

  @Test public void expiryAndCvc () {
    assertEquals("12/30", CardCheck.formatExp("1230"));
    assertEquals("1", CardCheck.formatExp("1"));
    assertTrue(CardCheck.expOk("11/26", 2026, 11));                 // this month still works
    assertFalse(CardCheck.expOk("10/26", 2026, 11));
    assertFalse(CardCheck.expOk("13/30", 2026, 11));
    assertFalse(CardCheck.expOk("12/99", 2026, 11));                // too far
    assertTrue(CardCheck.cvcOk("314", "4242424242424242"));
    assertFalse(CardCheck.cvcOk("3141", "4242424242424242"));
    assertTrue(CardCheck.cvcOk("3141", "378282246310005"));
    assertFalse(CardCheck.cvcOk("31a", "4242424242424242"));
    assertNull(CardCheck.problem("4242 4242 4242 4242", "12/30", "314", 2026, 11));
    assertEquals("number", CardCheck.problem("4242 4242 4242 4241", "12/30", "314", 2026, 11));
    assertEquals("exp", CardCheck.problem("4242 4242 4242 4242", "01/20", "314", 2026, 11));
    assertEquals("cvc", CardCheck.problem("4242 4242 4242 4242", "12/30", "31", 2026, 11));
    assertEquals("€200", CardCheck.money("200.00", "EUR"));
    assertEquals("€49.90", CardCheck.money("49.90", "EUR"));
    assertEquals("10 CHF", CardCheck.money("10.00", "CHF"));
  }

  // ---- what the host verifies

  @Test public void theFingerprintIsTheHosts () {
    // python: hashlib.sha256(bytes(range(91))).hexdigest()[:16] (selfadmin/appops.py fingerprint)
    assertEquals("58d29459b2130a2e", SecureOps.fingerprint(range(91)));
    assertEquals("58d29459b2130a2e", SecureOps.fingerprint(KEY));
  }

  @Test public void aPayloadCarriesEverythingTheHostChecks () throws Exception {
    SecureRandom r = new SecureRandom();
    String id = SecureOps.newId(r), nonce = SecureOps.newNonce(r);
    assertTrue(id.matches("[a-f0-9]{20}"));
    assertTrue(nonce.matches("[A-Za-z0-9_-]{24}"));                  // host: [A-Za-z0-9_-]{16,64}
    String p = SecureOps.payload(id, "pay.limits", new JSONObject().put("monthly", "400"), 1794600000123L, nonce);
    JSONObject o = new JSONObject(p);
    assertEquals(id, o.getString("id"));
    assertEquals("pay.limits", o.getString("op"));
    assertEquals(1794600000123L, o.getLong("ts"));
    assertEquals("400", o.getJSONObject("args").getString("monthly"));
    JSONObject b = new JSONObject(SecureOps.body(p, KEY, "c2ln"));
    assertEquals(p, b.getString("payload"));                         // the signed text itself, not a re-encoding
    assertFalse(new JSONObject(SecureOps.body(p, KEY, null)).has("sig"));
  }

  @Test public void onlyWhatTakesPowerAwayIsUnsigned () {
    for (String op : new String[] {"device.enroll", "secret.set", "secret.clear", "google.unlink", "grant.revoke", "card.save",
      "card.delete", "pay.limits", "pay.on", "approval.approve", "device.forget"}) {
      assertTrue(op, SecureOps.needsSignature(op));
    }
    assertFalse(SecureOps.needsSignature("pay.off"));
    assertFalse(SecureOps.needsSignature("approval.deny"));
  }

  @Test public void attemptLines () throws Exception {
    assertEquals("€30 · shop.example.org", SecureOps.attempt(new JSONObject().put("amount", "30.00").put("currency", "EUR")
      .put("site", "https://shop.example.org")));
    assertEquals("settings", SecureOps.attempt(new JSONObject().put("event", "settings")));
  }

  // ---- the demo's server

  private static JSONObject send (String op, JSONObject args, boolean signed) throws Exception {
    String p = SecureOps.payload(SecureOps.newId(new SecureRandom()), op, args, System.currentTimeMillis(), "n0nce-n0nce-n0nce-1");
    return new JSONObject(DemoSecure.route("POST", "/api/v1/secure/ops", SecureOps.body(p, KEY, signed ? "c2ln" : null)));
  }

  private static JSONObject view () throws Exception {
    return new JSONObject(DemoSecure.route("GET", "/api/v1/secure", null));
  }

  @Test public void theDemoNeedsTheCodeThenTheSignature () throws Exception {
    assertFalse(SecureOps.enrolled(view(), SecureOps.fingerprint(KEY)));
    assertFalse(send("pay.limits", new JSONObject().put("monthly", "700"), true).getBoolean("ok"));    // not set up yet
    assertFalse(send("device.enroll", new JSONObject().put("code", "000000"), true).getBoolean("ok"));
    assertTrue(send("device.enroll", new JSONObject().put("code", DemoSecure.CODE).put("name", "Pixel"), true).getBoolean("ok"));
    assertTrue(SecureOps.enrolled(view(), SecureOps.fingerprint(KEY)));
    assertFalse(send("pay.limits", new JSONObject().put("monthly", "700"), false).getBoolean("ok"));   // unsigned
    assertTrue(send("pay.limits", new JSONObject().put("monthly", "700"), true).getBoolean("ok"));
    assertEquals("700.00", view().getJSONObject("payments").getJSONObject("limits").getString("monthly"));
    assertTrue(send("pay.off", new JSONObject(), false).getBoolean("ok"));
    assertFalse(view().getJSONObject("payments").getBoolean("enabled"));
  }

  @Test public void theDemoCardApprovalsAndSecrets () throws Exception {
    send("device.enroll", new JSONObject().put("code", DemoSecure.CODE), true);
    JSONObject card = new JSONObject().put("number", "5555 5555 5555 4444").put("exp", "1131").put("cvc", "987");
    assertTrue(send("card.save", new JSONObject().put("card", card), true).getBoolean("ok"));
    JSONObject shown = view().getJSONObject("payments").getJSONObject("card");
    assertEquals("Mastercard", shown.getString("brand"));
    assertEquals("4444", shown.getString("last4"));
    assertEquals("11/31", shown.getString("exp"));
    assertFalse(view().toString().contains("5555 5555") || view().toString().contains("987"));
    JSONArray pending = view().getJSONObject("selfadmin").getJSONArray("pending");
    assertEquals(2, pending.length());
    JSONObject first = pending.getJSONObject(0);
    assertTrue(first.getString("diff").contains("+Answer in the language of his last message:"));
    assertFalse(send("approval.approve", new JSONObject().put("id", first.getString("id")).put("digest", "x"), true).getBoolean("ok"));
    assertTrue(send("approval.approve", new JSONObject().put("id", first.getString("id")).put("digest", first.getString("digest")), true).getBoolean("ok"));
    JSONObject second = view().getJSONObject("selfadmin").getJSONArray("pending").getJSONObject(0);
    assertTrue(send("approval.deny", new JSONObject().put("id", second.getString("id")).put("digest", second.getString("digest")), false).getBoolean("ok"));
    assertEquals(0, view().getJSONObject("selfadmin").getJSONArray("pending").length());
    assertTrue(send("secret.set", new JSONObject().put("key", "DEEPSEEK_API_KEY").put("value", "sk-x"), true).getBoolean("ok"));
    assertFalse(view().toString().contains("sk-x"));
    assertTrue(send("card.delete", new JSONObject(), true).getBoolean("ok"));
    assertFalse(send("pay.on", new JSONObject(), true).getBoolean("ok"));
  }
}
